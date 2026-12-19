package io.github.hoerire.free.hook.launch

import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.hoerire.free.config.KnownPackages
import io.github.hoerire.free.runtime.ModuleEnvironmentState
import io.github.hoerire.free.runtime.ProcessConfiguration
import io.github.hoerire.free.hook.ZoomLaunchMoment
import io.github.hoerire.free.logic.ZoomLaunchInjectMemory
import io.github.hoerire.free.logic.ZoomLaunchInjectPolicy
import io.github.hoerire.free.logic.ZoomLaunchLog
import io.github.hoerire.free.logic.ZoomLaunchPreemptPolicy
import io.github.hoerire.free.logic.ZoomLaunchReason
import io.github.hoerire.free.logic.ZoomLaunchRequest
import io.github.hoerire.free.logic.ZoomLaunchRules
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.platform.coloros.OplusZoomWindow

/**
 * 在 ActivityStarter 执行启动前，将符合条件的请求改写为小窗启动。
 *
 * 仅安装于 system_server 进程。判定依据为 Intent 上的来源标记与控制中心的系统字段，
 * 不推断调用方身份。每个入口各有一个开关，关闭后该分支不做任何改动。
 *
 * 本类只负责挂钩、读取启动事实与执行判定结果；判定本身见 [ZoomLaunchPreemptPolicy]
 * 与 [ZoomLaunchInjectPolicy]。同一次启动先后经过两条路径：
 * - 抢占：改走系统 zoom 入口代发，命中后原启动不再执行；
 * - 补参数：抢占未命中时，在原启动的 ActivityOptions 中补入小窗参数。
 * 补参数只对主用户成立：分身/跨用户启动即使进入补参数判定，也改走系统 zoom 入口并按目标用户
 * 解析显式组件后代入，不能落回主用户。
 */
internal class ActivityStarterZoomInjector(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
    private val environment: ModuleEnvironmentState? = null,
    private val interAppTracker: InterAppLaunchTracker? = null,
) {
    private var installedHooks = 0
    private val preempting = ThreadLocal<Boolean>()
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())

    /** 上一次补参数注入的记录，供抢占路径识别「中转页二次发起同一目标」。 */
    private val memory = ZoomLaunchInjectMemory { SystemClock.uptimeMillis() }
    private val hostQueries = ZoomLaunchHostQueries(configuration, environment, interAppTracker)
    private val bubbleDemote = ZoomLaunchBubbleDemote(configuration)
    private val shadeCollapse = ZoomLaunchShadeCollapse(handler)

    fun install(classLoader: ClassLoader) {
        val starter =
            try {
                classLoader.loadClass(ACTIVITY_STARTER_CLASS)
            } catch (caught: ClassNotFoundException) {
                ModuleLog.warn("ZOOM_STARTER_UNAVAILABLE", caught)
                return
            } catch (caught: LinkageError) {
                ModuleLog.warn("ZOOM_STARTER_LINKAGE_FAILED", caught)
                return
            }
        val targets =
            starter.declaredMethods.filter { method ->
                method.name == "execute" || method.name == "executeRequest"
            }
        if (targets.isEmpty()) {
            ModuleLog.warn("ZOOM_STARTER_METHODS_MISSING")
            return
        }
        targets.forEach { method ->
            method.apply { isAccessible = true }
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.zoom.starter." + method.name + "." + method.parameterCount)
                .intercept { hookCall ->
                    // 总开关关闭时完全让行：不读配置、不改参数、不启动窗口，
                    // 保证与其他同时启用的模块互不干扰。
                    if (!configuration.snapshot.enabled) return@intercept hookCall.proceed()
                    runCatching { ZoomLaunchStarterAccess.trace(hookCall.thisObject, method.name) }
                    // 气泡通知启动前的「旧窗退迷你窗」必须在系统做小窗数量裁决之前完成。
                    runCatching { bubbleDemote.demote(hookCall.thisObject) }
                    val preempted =
                        runCatching { preemptWithZoomWindow(hookCall.thisObject, method.name) }
                            .onFailure { ModuleLog.warn("ZOOM_PREEMPT_FAILED", it) }
                            .getOrDefault(false)
                    if (preempted) {
                        0
                    } else {
                        val intercepted =
                            runCatching { inject(hookCall.thisObject) }
                                .onFailure { ModuleLog.warn("ZOOM_INJECT_FAILED", it) }
                                .getOrDefault(false)
                        if (intercepted) 0 else hookCall.proceed()
                    }
                }
            installedHooks++
        }
        io.github.hoerire.free.log.ModuleLog.info("ZOOM_STARTER_HOOK_INSTALLED_" + installedHooks, null)
    }

    /** 抢占路径：判定通过后改走系统 zoom 入口代发；返回是否已代发。 */
    private fun preemptWithZoomWindow(starter: Any?, stage: String): Boolean {
        if (starter == null) return false
        // 代发引出的新启动会再次进入 ActivityStarter；重入期间不再抢占，避免循环代发。
        if (preempting.get() == true) {
            ModuleLog.debug(TAG) { "ZOOM_SKIP_PREEMPT_REENTRANT_" + stage }
            return false
        }
        val settings = configuration.snapshot
        val launch = hostQueries.forLaunch(starter)
        val preempt =
            ZoomLaunchPreemptPolicy.eligible(
                stage = stage,
                settings = settings,
                request = { launch.facts },
                host = launch,
                memory = memory,
                log = ::emit,
            )
        if (!preempt.eligible) return false
        val intent = launch.intent
        val target = preempt.target
        if (intent == null || target == null) return false
        preempting.set(true)
        return try {
            val started = startZoomWindow(intent, target, launch.facts, launch.starterRequest, stage)
            if (started) {
                // 仅在代发成功后收起：失败时原启动照常执行，面板保持原样。
                shadeCollapse.collapseImmediately()
                ModuleLog.debug(TAG) { "ZOOM_PREEMPTED_" + target }
            } else {
                val currentUserId = ZoomLaunchStarterAccess.currentUserId()
                val targetUser = ZoomLaunchRules.zoomLaunchUser(launch.facts, currentUserId)
                if (targetUser != currentUserId) {
                    ModuleLog.debug(TAG) {
                        "ZOOM_CLONE_PREEMPT_FAILED_" + stage + "_u" + targetUser + "_tg" + target
                    }
                }
            }
            started
        } finally {
            preempting.set(false)
        }
    }

    /**
     * 改走系统 zoom 入口代发。
     *
     * 目标用户由 [ZoomLaunchRules.zoomLaunchUser] 按分身实例标记与请求用户决定；
     * 目标不是当前用户且 Intent 没有显式组件时，先按目标用户解析出显式组件再代发，
     * 避免 ColorOS 多应用服务把隐式启动改写回主用户。
     */
    private fun startZoomWindow(
        intent: Intent,
        targetPackage: String,
        facts: ZoomLaunchRequest,
        request: Any?,
        stage: String,
    ): Boolean {
        val currentUserId = ZoomLaunchStarterAccess.currentUserId()
        val targetUser = ZoomLaunchRules.zoomLaunchUser(facts, currentUserId)
        val launchIntent =
            if (ZoomLaunchRules.needsExplicitComponent(intent.component == null, targetUser, currentUserId)) {
                val component =
                    ZoomLaunchStarterAccess.resolveLaunchComponent(intent, targetPackage, targetUser, request)
                if (component == null) {
                    ModuleLog.debug(TAG) {
                        "ZOOM_CLONE_COMPONENT_MISS_" + stage + "_u" + targetUser + "_tg" + targetPackage
                    }
                    return false
                }
                ModuleLog.debug(TAG) {
                    "ZOOM_CLONE_COMPONENT_" + stage + "_u" + targetUser + "_" +
                        component.flattenToShortString()
                }
                Intent(intent).apply { this.component = component }
            } else {
                intent
            }
        return runCatching {
            // 必须在调用 startZoomWindow 之前记录时刻：复用已有任务时，系统在
            // startZoomWindow 内部同步执行 layoutLaunchBounds / setLaunchBounds，
            // 调用返回后再记录就错过布局阶段（日志显示该情形下的点击未被识别为新开窗口）。
            ZoomLaunchMoment.note()
            val started =
                OplusZoomWindow.start(
                    launchIntent,
                    zoomBundle(),
                    targetUser,
                    targetPackage,
                )
            if (!started) ZoomLaunchMoment.clear()
            started
        }.getOrElse {
            // 启动抛异常同样清除时间戳，避免随后无关布局被误判为新开窗口。
            ZoomLaunchMoment.clear()
            false
        }
    }

    private fun zoomBundle(): Bundle =
        ZoomLaunchSpec.bundle(null).apply {
            putInt(OplusZoomWindow.EXTRA_SPLASH_SCREEN_STYLE, 1)
            // 与 ColorOsFreeformLauncher.createLaunchOptions 同一口径：只允许一个小窗时
            // 不指定出场方向，把落点交给系统默认值，再由 CenterZoomWindowHook 按竖屏居中修正。
            //
            // 指定 14（右侧）会让系统的 calcLaunchBounds 以 flag=14 走「明确靠边」分支，
            // 居中钩子按 isSideFlag 主动跳过。通知中心 / 通知横幅点击走的正是这条
            // 抢占代发路径，窗口会固定偏右（日志显示该次点击没有 ZOOM_CENTER_APPLIED，
            // 其它入口都有）。多窗口模式保留靠右出场，避免窗口叠在一起。
            val settings = configuration.snapshot
            val singleWindowCentered =
                settings.zoomInteractionActive && settings.zoomMaxWindowCountEffective == 1
            if (!singleWindowCentered) {
                putInt(OplusZoomWindow.EXTRA_LAUNCH_SIDE, OplusZoomWindow.LAUNCH_SIDE_RIGHT)
            }
        }

    /**
     * 补参数路径：判定命中场景后，在原启动的 ActivityOptions 中写入小窗参数。
     *
     * 分身/跨用户启动改走系统 zoom 入口代发并返回 true（原启动不再继续）；
     * 主用户写入补参数或未命中时返回 false（调用方继续原启动）。
     */
    private fun inject(starter: Any?): Boolean {
        if (starter == null) return false
        if (preempting.get() == true) {
            ModuleLog.debug(TAG) { "ZOOM_SKIP_INJECT_REENTRANT" }
            return false
        }
        val launch = hostQueries.forLaunch(starter)
        val reason =
            ZoomLaunchInjectPolicy.reason(request = { launch.facts }, host = launch, log = ::emit)
                ?: return false
        val facts = launch.facts
        val intent = launch.intent ?: return false
        val currentUserId = ZoomLaunchStarterAccess.currentUserId()
        val targetUser = ZoomLaunchRules.zoomLaunchUser(facts, currentUserId)
        if (targetUser != currentUserId) {
            // 补参数的小窗启动参数只对主用户成立；分身启动改走系统 zoom 入口按目标用户代发，
            // 并先按目标用户解析显式组件，避免 MultiApp 把隐式启动改写回主用户。
            val original = launch.launchOptions()
            if (ZoomLaunchSpec.alreadyZoom(original)) {
                ModuleLog.debug(TAG) { "ZOOM_NATIVE_CHANNEL_" + reason.id }
                return false
            }
            val target =
                ZoomLaunchRules.launchTarget(facts) { launch.resolveImplicitTarget(targetUser) }
            if (target == null) {
                ModuleLog.debug(TAG) { "ZOOM_CLONE_TARGET_MISS_" + reason.id + "_u" + targetUser }
                return false
            }
            preempting.set(true)
            val started =
                try {
                    startZoomWindow(intent, target, facts, launch.starterRequest, "inject")
                } finally {
                    preempting.set(false)
                }
            if (!started) {
                ModuleLog.debug(TAG) { "ZOOM_CLONE_PREEMPT_FAILED_" + reason.id + "_u" + targetUser }
                return false
            }
            ModuleLog.debug(TAG) {
                "ZOOM_CLONE_PREEMPTED_" + reason.id + "_u" + targetUser + "_tg" + target
            }
            if (reason == ZoomLaunchReason.Notification) shadeCollapse.collapseImmediately()
            memory.record(
                target = intent.component?.packageName ?: intent.getPackage() ?: target,
                trampoline = intent.component?.className?.contains("Trampoline", ignoreCase = true) == true,
            )
            val callingPackage = facts.callingPackage
            if (reason == ZoomLaunchReason.InterApp && callingPackage != null) {
                interAppTracker?.record(callingPackage, target)
            }
            return true
        }
        intent.putExtra(ZoomLaunchSpec.EXTRA_APPLIED, 1)

        val original = launch.launchOptions()
        if (ZoomLaunchSpec.alreadyZoom(original)) {
            ModuleLog.debug(TAG) { "ZOOM_NATIVE_CHANNEL_" + reason.id }
            return false
        }
        val bundle = ZoomLaunchSpec.bundle(original)
        val callingPid = ZoomLaunchStarterAccess.callingPid(launch.starterRequest)
        val appliedByStarter =
            runCatching {
                ZoomLaunchStarterAccess.setActivityOptions(starter, bundle, callingPid, facts.callingUid)
            }.getOrDefault(false)
        if (!appliedByStarter) {
            runCatching { ZoomLaunchStarterAccess.writeOptions(starter, bundle) }
                .onFailure { ModuleLog.warn("ZOOM_OPTIONS_WRITE_FAILED", it) }
        }
        ModuleLog.debug(TAG) { "ZOOM_INJECTED_" + reason.id }
        // 记录本次注入的目标与时刻：目标应用若用中转页二次发起同一目标（Via 的 .Trampoline），
        // 第二次启动的 options 会被 reason:9 拒绝，届时据此抢占重发。
        memory.record(
            target = intent.component?.packageName ?: intent.getPackage(),
            trampoline = intent.component?.className?.contains("Trampoline", ignoreCase = true) == true,
        )
        if (reason == ZoomLaunchReason.Notification) shadeCollapse.collapseAfterInjection()
        // 记录本次跨应用跳转，供发起方回到前台时关闭目标小窗。
        val callingPackage = facts.callingPackage
        if (reason == ZoomLaunchReason.InterApp && callingPackage != null) {
            val destination = intent.component?.packageName ?: intent.getPackage()
            if (destination != null) interAppTracker?.record(callingPackage, destination)
        }
        return false
    }

    /** 按判定给出的级别输出日志：状态日志经 info（同一日志码只输出一次），其余为诊断日志。 */
    private fun emit(log: ZoomLaunchLog) {
        if (log.info) {
            ModuleLog.info(log.message())
        } else {
            ModuleLog.debug(TAG, log.message)
        }
    }

    private companion object {
        const val TAG = ModuleLog.TAG
        const val ACTIVITY_STARTER_CLASS = "com.android.server.wm.ActivityStarter"
    }
}
