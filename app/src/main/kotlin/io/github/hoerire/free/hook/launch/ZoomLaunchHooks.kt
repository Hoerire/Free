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
import android.content.ComponentName
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.os.UserHandle
import io.github.hoerire.free.config.CallNotificationGuard
import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.runtime.OemReflection
import io.github.hoerire.free.logic.SidebarToolUserIds
import io.github.hoerire.free.log.VerboseLog
import android.content.Context
import android.content.pm.ApplicationInfo
import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.logic.ZoomLaunchHost
import io.github.hoerire.free.logic.ZoomLaunchNoticeScene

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

/**
 * ActivityStarter 实例的反射访问：读取启动事实、读写启动参数。
 *
 * 只做字段与方法访问，不做判定。读取失败一律返回空值或 0，是否降级由判定与调用方决定。
 */
internal object ZoomLaunchStarterAccess {
    /** 控制中心启动应用时携带的字段。 */
    const val EXTRA_QUICK_SETTINGS = "start_from_systemui_qs"

    /** 分身实例的用户标记（与气泡通知启动链路一致）。 */
    private const val MULTI_APP_CACHED_USER_ID_EXTRA = OplusZoomWindow.EXTRA_CACHED_USER_ID

    private const val TAG = ModuleLog.TAG

    /** ActivityStarter.mRequest。 */
    fun request(starter: Any): Any? = OemReflection.readField(starter, "mRequest")

    /**
     * 本次启动的 Intent。
     *
     * 当前框架实现中，execute() 从 ActivityStarter.mIntent 取意图，
     * executeRequest() 从 ActivityStarter$Request.intent 取（该字段无 m 前缀）。
     */
    fun intent(starter: Any, request: Any?): Intent? =
        OemReflection.readField(starter, "mIntent") as? Intent
            ?: (request?.let { OemReflection.readField(it, "intent") } as? Intent)

    /** 发起方 uid：优先取 ActivityStarter.mCallingUid，取不到（为 0）时取 request.callingUid。 */
    fun callingUid(starter: Any, request: Any?): Int =
        intField(starter, "mCallingUid").takeIf { it > 0 }
            ?: request?.let { intField(it, "callingUid") }
            ?: 0

    /** request.callingPid；字段缺失为 0。 */
    fun callingPid(request: Any?): Int = request?.let { intField(it, "callingPid") } ?: 0

    /**
     * 把 Intent 与 ActivityStarter 上的事实整理为判定输入。
     *
     * 取不到 Intent 时只把 [ZoomLaunchRequest.hasIntent] 置为 false，其余字段保持默认值。
     */
    fun launchRequest(starter: Any, request: Any?, intent: Intent?): ZoomLaunchRequest {
        if (intent == null) return ZoomLaunchRequest(hasIntent = false)
        return ZoomLaunchRequest(
            action = intent.action,
            componentPackage = intent.component?.packageName,
            intentPackage = intent.getPackage(),
            hasData = intent.data != null,
            resolvedPackage =
                (request?.let { OemReflection.readField(it, "resolveInfo") } as? ResolveInfo)
                    ?.activityInfo?.packageName,
            callingPackage = request?.let { OemReflection.readField(it, "callingPackage") as? String },
            callingUid = callingUid(starter, request),
            realCallingUid = intField(starter, "mRealCallingUid"),
            requestRealUid = request?.let { intField(it, "realCallingUid") } ?: -1,
            launchUser = request?.let { OemReflection.readField(it, "userId") as? Int } ?: 0,
            cachedUserId =
                runCatching { intent.getIntExtra(MULTI_APP_CACHED_USER_ID_EXTRA, 0) }.getOrDefault(0),
            hasPendingIntent =
                request?.let { OemReflection.readField(it, "originatingPendingIntent") } != null,
            hasResultTo = request?.let { OemReflection.readField(it, "resultTo") } != null,
            markedFullscreen = intent.getBooleanExtra(ModulePreferences.EXTRA_SKIP_ZOOM, false),
            callActivity = CallNotificationGuard.isCallActivity(intent),
            controlCenterMarked = intent.getBooleanExtra(EXTRA_QUICK_SETTINGS, false),
            appliedMark = intent.getIntExtra(ZoomLaunchSpec.EXTRA_APPLIED, 0),
        )
    }

    /** 本次启动原始的 ActivityOptions；宿主未提供时为 null。 */
    fun optionsBundle(starter: Any, request: Any?): Bundle? {
        val options =
            OemReflection.readField(starter, "mOptions")
                ?: request?.let { OemReflection.readField(it, "activityOptions") }
                ?: return null
        return runCatching {
            val toBundle = options.javaClass.getMethod("toBundle")
            toBundle.apply { isAccessible = true }
            toBundle.invoke(options) as? Bundle
        }.getOrNull()
    }

    /** 经 setActivityOptions 写入启动参数；宿主没有该方法时返回 false，由调用方改写字段。 */
    fun setActivityOptions(starter: Any, bundle: Bundle, callingPid: Int, callingUid: Int): Boolean {
        val method =
            starter.javaClass.declaredMethods.firstOrNull { candidate ->
                candidate.name == "setActivityOptions" &&
                    candidate.parameterCount == 3 &&
                    candidate.parameterTypes[0] == Bundle::class.java
            } ?: return false
        method.apply { isAccessible = true }
        method.invoke(starter, bundle, callingPid, callingUid)
        return true
    }

    /** setActivityOptions 不可用时，将 ActivityOptions 直接写回 ActivityStarter。 */
    fun writeOptions(starter: Any, bundle: Bundle) {
        val fromBundle =
            Class.forName("android.app.ActivityOptions").getMethod("fromBundle", Bundle::class.java)
        fromBundle.apply { isAccessible = true }
        val options = fromBundle.invoke(null, bundle)
        var current: Class<*>? = starter.javaClass
        while (current != null) {
            try {
                val field = current.getDeclaredField("mOptions")
                field.apply { isAccessible = true }
                field.set(starter, options)
                return
            } catch (caught: NoSuchFieldException) {
                current = current.superclass
            }
        }
    }

    /** 当前用户 id（UserHandle.myUserId）；取不到按 0。 */
    fun currentUserId(): Int =
        runCatching {
            Class.forName("android.os.UserHandle").getMethod("myUserId").invoke(null) as? Int ?: 0
        }.getOrDefault(0)

    /**
     * 为跨用户（分身）的系统 zoom 代发解析显式组件。
     *
     * ColorOS 多应用服务会把不带显式组件的隐式启动改写回主用户，因此代发前必须按目标用户
     * 解析出组件。顺序：目标用户上下文里的 PackageManager（原始意图与限定目标包各查一次）→
     * ActivityStarter 已解析的 ResolveInfo → LauncherApps 的启动入口 → getLaunchIntentForPackage。
     * Intent 已有显式组件时原样返回；解析失败返回 null，由调用方放弃改走系统入口。
     */
    fun resolveLaunchComponent(
        intent: Intent,
        targetPackage: String?,
        userId: Int,
        request: Any?,
    ): ComponentName? {
        intent.component?.let { return it }
        val base = OemReflection.systemContext() ?: return null
        val user = UserHandle.getUserHandleForUid(SidebarToolUserIds.uidOfUserId(userId))
        val context =
            if (userId == 0) {
                base
            } else {
                OemReflection.contextAsUser(base, user)
            }
        if (context != null) {
            val packageManager = context.packageManager
            val probes = mutableListOf(Intent(intent))
            if (targetPackage != null && intent.getPackage() == null) {
                probes += Intent(intent).setPackage(targetPackage)
            }
            for (probe in probes) {
                val resolved =
                    runCatching {
                        packageManager.resolveActivity(probe, PackageManager.MATCH_DEFAULT_ONLY)
                    }.getOrNull()
                        ?: runCatching { packageManager.resolveActivity(probe, 0) }.getOrNull()
                val activity = resolved?.activityInfo
                if (activity != null && (targetPackage == null || activity.packageName == targetPackage)) {
                    return ComponentName(activity.packageName, activity.name)
                }
                val matches =
                    runCatching { packageManager.queryIntentActivities(probe, 0) }.getOrNull()
                val hit =
                    matches?.firstOrNull { candidate ->
                        val info = candidate.activityInfo
                        info != null && (targetPackage == null || info.packageName == targetPackage)
                    }
                val matched = hit?.activityInfo
                if (matched != null) return ComponentName(matched.packageName, matched.name)
            }
        }
        val resolvedInfo = request?.let { OemReflection.readField(it, "resolveInfo") } as? ResolveInfo
        resolvedInfo?.activityInfo?.let { activity ->
            if (targetPackage == null || activity.packageName == targetPackage) {
                return ComponentName(activity.packageName, activity.name)
            }
        }
        if (targetPackage != null) {
            val launcherApps = base.getSystemService(LauncherApps::class.java)
            runCatching {
                launcherApps?.getActivityList(targetPackage, user)?.firstOrNull()?.componentName
            }.getOrNull()?.let { return it }
            context?.let { userContext ->
                runCatching {
                    userContext.packageManager.getLaunchIntentForPackage(targetPackage)?.component
                }.getOrNull()?.let { return it }
            }
        }
        return null
    }

    /**
     * 气泡通知这次点开的目标「实例」：包名 + 用户。
     *
     * 主应用与分身包名相同，只比包名会把另一个实例的小窗留下，导致被系统当成超限关掉。
     */
    fun bubbleTargetIdentity(starter: Any?): Pair<String?, Int> {
        if (starter == null) return null to 0
        val request = request(starter)
        val intent = intent(starter, request) ?: return null to 0
        val packageName = intent.component?.packageName ?: intent.getPackage()
        val userId = runCatching {
            intent.getIntExtra(MULTI_APP_CACHED_USER_ID_EXTRA, 0)
        }.getOrDefault(0)
        return packageName to userId
    }

    /**
     * 启动来源探针：只读，不改写任何字段，仅在「诊断模式」开启时输出一行。
     *
     * 记录发起包、uid、解析出的目标、action、PendingIntent/resultTo/grants 标志与 intent flags，
     * 排障时据此判断某次启动是否应当被接管。
     */
    fun trace(starter: Any?, stage: String) {
        if (starter == null) return
        if (!VerboseLog.enabled) return
        val request = request(starter)
        val intent = intent(starter, request)
        val resolveInfo = request?.let { OemReflection.readField(it, "resolveInfo") } as? ResolveInfo
        val target =
            intent?.component?.packageName
                ?: resolveInfo?.activityInfo?.packageName
                ?: intent?.getPackage()
        val parts =
            listOf(
                "m=" + stage,
                "cp=" + (request?.let { OemReflection.readField(it, "callingPackage") } as? String).orEmpty(),
                "cu=" + intField(starter, "mCallingUid"),
                "ru=" + intField(starter, "mRealCallingUid"),
                "rr=" + (request?.let { intField(it, "realCallingUid") } ?: -1),
                "tg=" + target.orEmpty(),
                "ac=" + (intent?.let { it.action }.orEmpty()),
                "pi=" + (if (request?.let { OemReflection.readField(it, "originatingPendingIntent") } != null) 1 else 0),
                "rt=" + (if (request?.let { OemReflection.readField(it, "resultTo") } != null) 1 else 0),
                "gr=" + (if (request?.let { OemReflection.readField(it, "intentGrants") } != null) 1 else 0),
                "fl=" + (intent?.let { "0x" + Integer.toHexString(it.flags) }.orEmpty()),
                "cn=" + (intent?.component?.className ?: "-"),
            )
        ModuleLog.debug(TAG) { "ZOOM_TRACE " + parts.joinToString(" ") }
    }

    /** 沿父类链读取名为 [name] 的 int 字段；找不到时返回 0。 */
    fun intField(instance: Any, name: String): Int {
        var current: Class<*>? = instance.javaClass
        while (current != null) {
            try {
                val field = current.getDeclaredField(name)
                field.apply { isAccessible = true }
                return field.getInt(instance)
            } catch (caught: NoSuchFieldException) {
                current = current.superclass
            }
        }
        return 0
    }
}

/**
 * [ZoomLaunchHost] 的注入侧实现：读取环境状态、包管理与厂商记录。
 *
 * 只读状态，不做判定。实例与注入器同寿，持有系统界面 uid 与桌面 uid 两项缓存；
 * 每次启动经 [forLaunch] 得到绑定该次 ActivityStarter 的读取结果 [ZoomLaunchReadout]。
 */
internal class ZoomLaunchHostQueries(
    private val configuration: ProcessConfiguration,
    private val environment: ModuleEnvironmentState?,
    private val interAppTracker: InterAppLaunchTracker?,
) {
    private var cachedSystemUiUid: Int? = null

    /** 桌面的 uid；[ZoomLaunchRules.LAUNCHER_PACKAGES] 列出的包名都计入。 */
    private val launcherUids: Set<Int> by lazy {
        ZoomLaunchRules.LAUNCHER_PACKAGES.mapNotNull { pkg ->
            runCatching {
                systemContext()
                    ?.packageManager
                    ?.getApplicationInfo(pkg, 0)
                    ?.uid
            }.getOrNull()
        }.toSet()
    }

    /** 读取一次启动在 ActivityStarter 上的对象，并建立绑定这次启动的查询入口。 */
    fun forLaunch(starter: Any): ZoomLaunchReadout {
        val request = ZoomLaunchStarterAccess.request(starter)
        val intent = ZoomLaunchStarterAccess.intent(starter, request)
        return ZoomLaunchReadout(starter, request, intent)
    }

    private fun systemContext(): Context? = OemReflection.systemContext()

    /** 是否为非系统应用；无法判定时按系统应用处理，不改写。 */
    private fun isThirdPartyApplication(packageName: String): Boolean =
        runCatching {
            val info = systemContext()?.packageManager?.getApplicationInfo(packageName, 0)
            info != null && (info.flags and ApplicationInfo.FLAG_SYSTEM) == 0
        }.getOrDefault(false)

    /** 查询系统记录的「来自控制中心」包名。 */
    private fun fromControlCenter(packageName: String): Boolean =
        runCatching {
            val cls = Class.forName(OPLUS_LIST_MANAGER)
            val instance = cls.getMethod("getInstance").invoke(null)
            val method = cls.getMethod("isFromControlCenterPkg", String::class.java)
            method.invoke(instance, packageName) as? Boolean ?: false
        }.getOrDefault(false)

    private fun systemUiUid(): Int {
        cachedSystemUiUid?.let { return it }
        val uid = runCatching {
            systemContext()?.packageManager?.getApplicationInfo(SYSTEM_UI_PACKAGE, 0)?.uid ?: 0
        }.getOrDefault(0)
        cachedSystemUiUid = uid
        return uid
    }

    /** 由 uid 反查所属包名；一个 uid 对应多个包时取第一个。 */
    private fun owningPackageOf(uid: Int): String? =
        runCatching {
            if (uid <= 0) null
            else systemContext()?.packageManager?.getPackagesForUid(uid)?.firstOrNull()
        }.getOrNull()

    /**
     * 一次启动在 ActivityStarter 上读取到的对象与判定输入，同时是这次启动的 [ZoomLaunchHost]。
     *
     * 判定输入与启动参数都在首次需要时才读取：被前置门禁拦下的启动不读取 Intent 附加字段，
     * 与「关闭后该分支不做任何改动」的口径一致。
     */
    inner class ZoomLaunchReadout(
        private val starter: Any,
        /** ActivityStarter.mRequest。 */
        val starterRequest: Any?,
        /** 本次启动的 Intent；取不到时为 null。 */
        val intent: Intent?,
    ) : ZoomLaunchHost {
        val facts: ZoomLaunchRequest by lazy {
            ZoomLaunchStarterAccess.launchRequest(starter, starterRequest, intent)
        }

        private val optionsBundle: Bundle? by lazy {
            ZoomLaunchStarterAccess.optionsBundle(starter, starterRequest)
        }

        /** 本次启动原始的 ActivityOptions；宿主未提供时为 null。 */
        fun launchOptions(): Bundle? = optionsBundle

        override val settings: ModuleSettingsSnapshot
            get() = configuration.snapshot

        override fun currentUserId(): Int = ZoomLaunchStarterAccess.currentUserId()

        override fun systemUiUid(): Int = this@ZoomLaunchHostQueries.systemUiUid()

        // 环境状态不可用时的取值：名单类按未命中；锁屏状态取不到时不按锁屏拦截，
        // 否则环境状态暂不可用期间所有启动都会被当成本机仍锁定。
        override fun isDeviceUnlocked(): Boolean =
            environment == null || environment.isDeviceUnlocked(refreshKeyguard = true)

        override fun isForegroundExcluded(): Boolean = environment?.isForegroundExcluded() == true

        override fun isForegroundZoomExcluded(): Boolean =
            environment?.isForegroundZoomExcluded() == true

        override fun isZoomExcluded(packageName: String?): Boolean =
            environment?.isZoomExcluded(packageName) == true

        override fun isExcluded(packageName: String?): Boolean =
            environment?.isExcluded(packageName) == true

        override fun previousForeground(): String? = environment?.previousForeground()

        override fun isThirdPartyApplication(packageName: String): Boolean =
            this@ZoomLaunchHostQueries.isThirdPartyApplication(packageName)

        override fun resolveImplicitTarget(userId: Int): String? =
            runCatching {
                val launchIntent = intent ?: return@runCatching null
                // 系统已解析过时直接沿用（对应目标用户）：executeRequest 阶段可省一次解析，
                // 分身用户上下文不可用时也能拿到系统按该用户解析出的目标。
                val resolved =
                    starterRequest?.let { OemReflection.readField(it, "resolveInfo") } as? ResolveInfo
                resolved?.activityInfo?.packageName?.let { return@runCatching it }
                val base = systemContext() ?: return@runCatching null
                val context =
                    if (userId == 0) {
                        base
                    } else {
                        val user = UserHandle.getUserHandleForUid(SidebarToolUserIds.uidOfUserId(userId))
                        OemReflection.contextAsUser(base, user) ?: return@runCatching null
                    }
                context.packageManager.resolveActivity(launchIntent, 0)?.activityInfo?.packageName
            }.getOrNull()

        override fun launcherUids(): Set<Int> = this@ZoomLaunchHostQueries.launcherUids

        /**
         * 经系统分发服务转交的启动，返回其真实发起者；不属于该情形时返回 null。
         *
         * 分发服务自己不是发起方，只是替原应用把 Intent 交出去，发起方身份需回查 uid。
         */
        override fun pendingDispatchOwner(): String? {
            val callingPackage = facts.callingPackage
            if (callingPackage == null || callingPackage !in ZoomLaunchRules.PENDING_DISPATCH_PACKAGES) {
                return null
            }
            val owner =
                owningPackageOf(facts.realCallingUid)
                    ?: owningPackageOf(facts.requestRealUid)
                    ?: return null
            return owner.takeIf { this@ZoomLaunchHostQueries.isThirdPartyApplication(it) }
        }

        override fun isFromControlCenter(packageName: String): Boolean =
            fromControlCenter(packageName)

        override fun notificationScene(): ZoomLaunchNoticeScene =
            noticeSceneOf(
                ZoomLaunchSpec.consumeScene(
                    systemContext()?.contentResolver,
                    ZoomLaunchSpec.sceneLaunchId(intent),
                ),
            )

        override fun launchOptionsAlreadyZoom(): Boolean = ZoomLaunchSpec.alreadyZoom(optionsBundle)

        override fun consumeInterAppReturn(callingPackage: String?, target: String): Boolean =
            interAppTracker?.consumeIfReturning(callingPackage, target) == true
    }

    companion object {
        private const val SYSTEM_UI_PACKAGE = KnownPackages.SYSTEM_UI
        private const val OPLUS_LIST_MANAGER = "com.android.server.OplusListManagerImpl"

        /** 把系统界面发布的场景值换算为场景；未知或过期的值按 [ZoomLaunchNoticeScene.Unknown]。 */
        fun noticeSceneOf(rawScene: Int): ZoomLaunchNoticeScene =
            when (rawScene) {
                ZoomLaunchSpec.SCENE_HEADS_UP -> ZoomLaunchNoticeScene.HeadsUp
                ZoomLaunchSpec.SCENE_NOTICE -> ZoomLaunchNoticeScene.Notice
                else -> ZoomLaunchNoticeScene.Unknown
            }
    }
}
