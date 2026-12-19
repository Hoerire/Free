package io.github.hoerire.free.hook

import android.annotation.SuppressLint
import android.graphics.Rect
import android.graphics.Region
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import io.github.hoerire.free.logic.OutsideTapCloseModePolicy
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.log.VerboseLog
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.hoerire.free.runtime.ProcessConfiguration
import io.github.hoerire.free.runtime.ModuleEnvironmentState
import io.github.hoerire.free.runtime.OemReflection

/** 关闭后暂缓改写触摸区：这段空档留给宿主重排剩余贴边浮标。 */
private const val REGION_SETTLE_MS = 900L

/** 反射失败的日志最小间隔，避免热路径刷屏。 */
private const val FAILURE_LOG_GAP_MS = 10_000L

/** 小窗创建后重新触发触摸区计算的时刻。 */
private val REGION_REFRESH_DELAYS = longArrayOf(500L, 1000L, 1600L, 2600L)

/**
 * 「关闭小窗」的 hook 安装器：窗外点击关闭与底部横条关闭。
 *
 * 两组挂钩各自独立安装：任意一组搭不上（类不存在、方法签名变了）只影响它自己，
 * 其余照常工作。所有反射目标都是 system_server 内部实现，因此每个入口都走
 * 「找不到就降级、找到了才装」的路径，而不是让整个安装过程一起失败。
 * 「自动收窗」的退场入口挂钩由 [OutsideTapCloseExitHook] 单独安装，不在这里的安装范围内。
 */
@SuppressLint("PrivateApi")
internal class OutsideTapCloseHookInstaller(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
    private val environment: ModuleEnvironmentState,
) {
    /** 失败日志节流：同一个反射失败会在热路径上反复触发。 */
    private val failures = OutsideTapCloseFailureLog()

    /** 上一次真正执行关闭的时刻。 */
    @Volatile
    private var closeFiredAt = 0L

    /** 最近一次 addFlexibleTask 的任务号与时刻（诊断用）。 */
    @Volatile
    private var lastAddedTaskId = -1

    @Volatile
    private var lastAddedAt = 0L

    fun install(classLoader: ClassLoader) {
        try {
            val entries = OutsideTapCloseSystemEntries.load(classLoader)
            val runtime =
                OutsideTapCloseRuntime(
                    members = OutsideTapCloseMembers.from(entries),
                    onFailure = failures::log,
                    environmentActive = ::environmentActive,
                )
            outsideTapSettingsSource = { configuration.snapshot }
            installCaptionTouchHook(entries, runtime)
            installProtectedRegionHook(entries, runtime)
            installCaptionRefreshHook(entries, runtime)
            configuration.observe(runtime::onSettingsChanged)
            environment.observe { runtime.onSettingsChanged(configuration.snapshot) }
            installPointerHook(entries, runtime)
            ModuleLog.info("OUTSIDE_TAP_INPUT_REGION_HOOK_INSTALLED")
        } catch (caught: ReflectiveOperationException) {
            ModuleLog.warn("OUTSIDE_TAP_TARGET_UNAVAILABLE", caught)
        } catch (caught: LinkageError) {
            ModuleLog.warn("OUTSIDE_TAP_TARGET_LINKAGE_FAILED", caught)
        }
        // 「收成贴边浮标改关闭」单独安装：它的失败不能连累窗外关闭。
        runCatching { OutsideTapCloseExitHook(module, configuration).install(classLoader) }
            .onFailure { failure ->
                ModuleLog.warn(
                    "ZOOM_REPLACE_TO_CLOSE_FAILED_" + failure.javaClass.simpleName + "_" + failure.message,
                    failure,
                )
            }
    }

    /**
     * 环境闸门：锁屏、息屏以及前台应用在排除列表内时都不参与。
     *
     * 这几种状态下没有需要关闭的小窗，触摸还可能穿透到下层界面。
     * 横屏与游戏模式不在排除范围内：「关闭小窗」只处理已打开的小窗，不涉及呼出手势。
     */
    private fun environmentActive(): Boolean =
        OutsideTapCloseModePolicy.environmentAllowed(
            moduleActive = environment.isModuleActive(refreshKeyguard = true),
            foregroundExcluded = environment.isForegroundExcluded(),
        )

    // ---- 底部横条关闭 ----

    /**
     * 挂在 FlexibleCaptionView 自己的触摸分发上，宿主自己的关闭逻辑也从这里进。
     *
     * 不能改挂 View#onTouchEvent：那是所有控件共用的方法，等于给整机每个 View
     * 的触摸分发插一层，system_server 会被拖垮。
     */
    private fun installCaptionTouchHook(entries: OutsideTapCloseSystemEntries, runtime: OutsideTapCloseRuntime) {
        runCatching {
            val dispatch = entries.captionClass.requireOutsideTapMethod("dispatchTouchEvent", MotionEvent::class.java)
            module
                .hook(dispatch)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.system.bottom_close_caption_touch")
                .intercept { hookCall ->
                    val caption = hookCall.thisObject
                    val event = hookCall.getArg(0) as? MotionEvent
                    if (caption != null && event != null) {
                        runCatching { runtime.handleCaptionTouch(caption, event) }
                    }
                    hookCall.proceed()
                }
            ModuleLog.info("BOTTOM_CLOSE_TOUCH_HOOK_INSTALLED")
        }.onFailure { failure -> failures.log("BOTTOM_CLOSE_TOUCH_HOOK_FAILED", failure) }
    }

    // ---- 窗外点击关闭 ----

    /**
     * 改写窗口的触摸区：把「窗口之外、显示区之内的区域」并进触摸区，
     * 这样点在窗外的事件也会先送到标题输入层，模块才有机会判定要不要关窗。
     */
    private fun installProtectedRegionHook(
        entries: OutsideTapCloseSystemEntries,
        runtime: OutsideTapCloseRuntime,
    ) {
        module
            .hook(entries.regionEntry)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId("free.system.outside_tap_input_region")
            .intercept { hookCall ->
                val caption = hookCall.thisObject ?: return@intercept hookCall.proceed()
                val incoming = hookCall.getArg(0) as? Region ?: return@intercept hookCall.proceed()
                // 刚关过窗口时宿主正在重排剩余贴边浮标；此刻再改触摸区会把重排放大成闪烁。
                if (SystemClock.uptimeMillis() - closeFiredAt < REGION_SETTLE_MS) {
                    return@intercept hookCall.proceed()
                }
                runtime.rememberIncoming(caption, incoming)
                val plan =
                    try {
                        runtime.planRegion(caption, incoming, configuration.snapshot)
                    } catch (caught: ReflectiveOperationException) {
                        runtime.dropProtection(caption)
                        failures.log("OUTSIDE_TAP_REGION_REFLECTION_FAILED", caught)
                        null
                    } catch (caught: RuntimeException) {
                        runtime.dropProtection(caption)
                        failures.log("OUTSIDE_TAP_REGION_FAILED", caught)
                        null
                    }
                if (plan == null) return@intercept hookCall.proceed()
                val result = hookCall.proceed(arrayOf(plan.region))
                runtime.confirmProtected(caption, plan.task)
                result
            }
    }

    /**
     * 小窗刚创建时窗口还是全屏尺寸，算不出窗外区域；等动画走完再触发一次计算。
     *
     * 顺带记下刚创建的任务：驱逐排序要保证它不会被宿主从尾部踢掉，
     * 否则会出现「新窗开出来立刻被自己关掉」。
     */
    private fun installCaptionRefreshHook(
        entries: OutsideTapCloseSystemEntries,
        runtime: OutsideTapCloseRuntime,
    ) {
        runCatching {
            val addTask = entries.controllerClass.requireOutsideTapMethod("addFlexibleTask", entries.taskClass)
            val scheduler = Handler(Looper.getMainLooper())
            module
                .hook(addTask)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.system.caption_region_refresh")
                .intercept { hookCall ->
                    val proceeded = hookCall.proceed()
                    val controller = hookCall.thisObject
                    val added = hookCall.getArg(0)
                    if (controller != null && added != null) {
                        rememberFreshTask(added)
                        REGION_REFRESH_DELAYS.forEach { delay ->
                            scheduler.postDelayed(
                                { runCatching { runtime.refreshCaptionRegion(controller, added) } },
                                delay,
                            )
                        }
                    }
                    proceeded
                }
        }.onFailure { failure -> failures.log("OUTSIDE_TAP_REFRESH_HOOK_FAILED", failure) }
    }

    /**
     * 记下刚创建的小窗任务。
     *
     * 驱逐排序要保证新窗口不会被宿主从尾部踢掉；同时把加入时的 bounds 打成一行日志——
     * 复用小窗任务时不走 calcLaunchBounds，这行是「窗口最终摆在哪」的唯一现场证据。
     */
    private fun rememberFreshTask(task: Any) {
        lastAddedTaskId = OutsideTapCloseTaskAccess.taskIdOf(task)
        lastAddedAt = SystemClock.uptimeMillis()
        if (!VerboseLog.enabled) return
        val bounds = OemReflection.callNoArg(task, "getBounds") as? Rect
        ModuleLog.debug {
            "ZOOM_ADD_task" + lastAddedTaskId + "_" + (OutsideTapCloseTaskAccess.packageOfTask(task) ?: "-") +
                "_" + (bounds?.flattenToString() ?: "-")
        }
    }

    /** 全局指针监听：窗外短点击的判定入口。 */
    private fun installPointerHook(entries: OutsideTapCloseSystemEntries, runtime: OutsideTapCloseRuntime) {
        module
            .hook(entries.pointerEntry)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId("free.system.outside_tap_close")
            .intercept { hookCall ->
                val listener = hookCall.thisObject
                val event = hookCall.getArg(0) as? MotionEvent
                val candidate = tapStep(runtime, listener, event)
                val proceeded = hookCall.proceed()
                if (listener != null && candidate != null) {
                    fireOutsideClose(runtime, listener, candidate)
                }
                proceeded
            }
    }

    /** 把这次指针事件交给手势状态机；返回「该关哪个任务」，不关时为 null。 */
    private fun tapStep(runtime: OutsideTapCloseRuntime, listener: Any?, event: MotionEvent?): Any? {
        if (listener == null || event == null) return null
        return try {
            runtime.handleBeforePointer(listener, event, configuration.snapshot)
        } catch (caught: ReflectiveOperationException) {
            runtime.interrupt(listener)
            failures.log("OUTSIDE_TAP_RUNTIME_REFLECTION_FAILED", caught)
            null
        } catch (caught: RuntimeException) {
            runtime.interrupt(listener)
            failures.log("OUTSIDE_TAP_RUNTIME_FAILED", caught)
            null
        }
    }

    /**
     * 执行一次关闭。
     *
     * 一次窗外点击会连续投递多个 pointer 事件；逐个关闭会表现为屏幕连续闪烁，
     * 所以用一个短窗口把同一串事件压成一次。
     */
    private fun fireOutsideClose(runtime: OutsideTapCloseRuntime, listener: Any, task: Any) {
        val timestamp = SystemClock.uptimeMillis()
        if (timestamp - closeFiredAt < OUTSIDE_TAP_CLOSE_REPEAT_WINDOW_MS) return
        closeFiredAt = timestamp
        if (VerboseLog.enabled) ModuleLog.debug { "OUTSIDE_TAP_CLOSE_FIRED" }
        try {
            runtime.handleOutsideTapClose(listener, task)
        } catch (caught: ReflectiveOperationException) {
            failures.log("OUTSIDE_TAP_CLOSE_REFLECTION_FAILED", caught)
        } catch (caught: RuntimeException) {
            failures.log("OUTSIDE_TAP_CLOSE_FAILED", caught)
        }
    }
}

/**
 * 失败日志节流：同一个反射失败会在热路径上反复触发，按固定间隔只输出一条。
 */
private class OutsideTapCloseFailureLog {
    /** 上一条失败日志的时间；初值取负，保证第一条一定打得出来。 */
    @Volatile
    private var lastAt = -FAILURE_LOG_GAP_MS

    fun log(code: String, throwable: Throwable) {
        val timestamp = SystemClock.uptimeMillis()
        if (timestamp - lastAt < FAILURE_LOG_GAP_MS) return
        lastAt = timestamp
        ModuleLog.warn(code, throwable)
    }
}
