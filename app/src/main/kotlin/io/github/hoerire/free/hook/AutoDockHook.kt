package io.github.hoerire.free.hook

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.logic.AutoDockPolicy
import io.github.hoerire.free.platform.coloros.ColorOsAutoDock
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule

/**
 * 「自动贴边」：名单里的应用**全屏**时**上滑返回桌面**，自动收成贴边浮标继续运行。
 *
 * 手势导航下没有 Home 键，上滑回桌面在系统里最终落成一次「桌面成为前台」。
 * 所以入口就是前台观察钩子（`ActivityTaskManagerService#setLastResumedActivityUncheckLocked`）：
 * 只有**新前台是桌面**、且上一个前台是名单里的应用时才接管——切到别的应用、锁屏、
 * 应用互跳（登录/授权/分享）的终点不是桌面，一律不触发。
 *
 * **收窗必须等上滑转场结束**：桌面成为前台发生在 recents/home 转场刚开始的时候
 * （实测 home resume 到转场 finish 约 900ms）。如果这一刻就 addFloatHandle + exitFlexibleTask，
 * 应用会在桌面还在放大/回弹时缩成浮标，观感很突兀。所以这里只记一个 pending，
 * 由 `WindowOrganizerController#finishTransition` 在转场真正结束后再执行；
 * 转场钩子缺失或迟迟不来时，用超时兜底，保证功能不会整个失效。
 *
 * 更早的入口（`startHomeActivity` / `ActivityStarter` 里的 HOME intent）试过：那一刻
 * 焦点任务表已经是 `?|f0v0z0`，找不到要收的任务，日志 `AUTO_DOCK_HOME_NO_FOCUS_*`。
 * 该入口已删除，不要再加回来。
 */
internal class AutoDockHook(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
) {
    private val handler = Handler(Looper.getMainLooper())

    @Volatile private var executor: ColorOsAutoDock? = null

    /** 最近一次前台包名：转场结束时用它确认用户仍停在桌面，没有被别的应用接管。 */
    @Volatile private var currentForeground: String? = null

    /** 等待「回桌面转场结束」再收的任务包名；非空即有一次待执行。 */
    @Volatile private var pendingPackage: String? = null

    @Volatile private var pendingAt = 0L

    /** 每次触发递增；转场结束后的延迟执行用它对账，避免旧任务在新触发后仍然收窗。 */
    @Volatile private var pendingGeneration = 0L

    private val pendingTimeout = Runnable { onTransitionTimeout() }

    /** 控制器在 `systemReady` 之后才有实例，由 SystemServerHookInstaller 回填。 */
    fun attach(controller: Any) {
        if (executor != null) return
        val ready = ColorOsAutoDock(controller) { code, error -> logDeferred(code, error) }
        executor = ready
        runCatching { ready.logApiState() }
            .onFailure { ModuleLog.warn("AUTO_DOCK_API_CHECK_THROWN", it as? RuntimeException) }
    }

    /**
     * 观察窗口转场结束：`WindowOrganizerController#finishTransition` 是 Shell 播完
     * recents/home 动画后回调 system_server 的入口。这里只做一次 volatile 判断 + post，
     * 不跨进程、不碰锁内逻辑。
     */
    fun install(classLoader: ClassLoader) {
        val type =
            runCatching { classLoader.loadClass(WINDOW_ORGANIZER_CONTROLLER) }.getOrNull()
        if (type == null) {
            ModuleLog.warn("AUTO_DOCK_NO_TRANSITION_CLASS", null)
            return
        }
        val method = OemReflection.findMethodByArity(type, "finishTransition", 2)
        if (method == null) {
            ModuleLog.warn("AUTO_DOCK_NO_TRANSITION_FINISH", null)
            return
        }
        runCatching {
            method.apply { isAccessible = true }
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.system.auto_dock.transition_finished")
                .intercept { hookCall ->
                    val proceeded = hookCall.proceed()
                    // 只在有 pending 时排队；proceed 已释放 WMS 锁。
                    if (pendingPackage != null) {
                        handler.postDelayed({ onHomeTransitionFinished() }, POST_FINISH_SETTLE_MS)
                    }
                    proceeded
                }
            ModuleLog.install("AUTO_DOCK_TRANSITION_HOOK_INSTALLED")
        }.onFailure { ModuleLog.warn("AUTO_DOCK_TRANSITION_HOOK_FAILED", it) }
    }

    /** 前台切换：新前台是桌面、上一个前台在名单里时，先挂起，等转场结束再收。 */
    fun onForeground(packageName: String?, previousPackage: String?) {
        // 转场期间偶发 null 包名：不要用它覆盖「当前是桌面」的判断，否则会误取消 pending。
        if (packageName != null) currentForeground = packageName
        val snapshot = configuration.snapshot
        if (!AutoDockPolicy.isHome(packageName)) {
            // 转场还没结束就离开了桌面（又打开别的应用/锁屏），这次不收了。
            if (packageName != null) cancelPending("left_home")
            return
        }
        if (!AutoDockPolicy.shouldDock(snapshot.enabled, snapshot.autoDockPackages, previousPackage)) {
            return
        }
        val target = previousPackage ?: return
        // 刚被用户关掉的小窗也会让桌面成为前台：那不是「上滑返回桌面」，
        // 否则会在关窗 0.6 秒后重新挂一个浮标（桌面残留）。
        if (TaskCloseGuard.closingPackage(target)) {
            ModuleLog.info("AUTO_DOCK_SKIP_RECENT_CLOSE_" + target)
            return
        }
        // 桌面刚成为前台的这一刻，目标任务还是横屏全屏；再晚一步系统就把显示转回竖屏了。
        // 先记下方向，收窗时用它补 appOrientation（否则横屏游戏点开浮标会变成竖屏小窗）。
        runCatching { executor?.rememberOrientation(target) }
            .onFailure { ModuleLog.warn("AUTO_DOCK_ORIENT_RECORD_FAILED", it) }
        pendingPackage = target
        // 转场里目标应用会先被暂停/停止；浮标要等转场结束才建，先挂上标记让保活守卫兜住。
        PendingAutoDock.arm(target)
        pendingAt = SystemClock.uptimeMillis()
        pendingGeneration++
        handler.removeCallbacks(pendingTimeout)
        handler.postDelayed(pendingTimeout, TRANSITION_TIMEOUT_MS)
        ModuleLog.info("AUTO_DOCK_WAIT_TRANSITION_" + target)
    }

    /** 转场真正结束：确认仍停在桌面后，再等一帧让转场清理完，然后收窗。 */
    private fun onHomeTransitionFinished() {
        val target = pendingPackage ?: return
        if (!AutoDockPolicy.isHome(currentForeground)) {
            cancelPending("not_home")
            return
        }
        val waited = SystemClock.uptimeMillis() - pendingAt
        if (waited > TRANSITION_TIMEOUT_MS) {
            cancelPending("late")
            return
        }
        pendingPackage = null
        handler.removeCallbacks(pendingTimeout)
        ModuleLog.info("AUTO_DOCK_TRANSITION_FINISHED_" + target + "_w" + waited)
        val generation = pendingGeneration
        handler.postDelayed(
            {
                if (generation != pendingGeneration) return@postDelayed
                if (!AutoDockPolicy.isHome(currentForeground)) return@postDelayed
                executeDock(target)
                PendingAutoDock.clear()
            },
            POST_FINISH_SETTLE_MS,
        )
    }

    /**
     * 兜底：某些机型/场景下 finishTransition 没有回调（或钩子没装上）。
     * 等得足够久后仍停在桌面才收，避免把「转场还没结束」误当成结束。
     */
    private fun onTransitionTimeout() {
        val target = pendingPackage ?: return
        if (!AutoDockPolicy.isHome(currentForeground)) {
            cancelPending("timeout_not_home")
            return
        }
        pendingPackage = null
        handler.removeCallbacks(pendingTimeout)
        ModuleLog.info("AUTO_DOCK_TRANSITION_TIMEOUT_" + target)
        executeDock(target)
        PendingAutoDock.clear()
    }

    private fun executeDock(packageName: String) {
        val snapshot = configuration.snapshot
        if (!snapshot.enabled || packageName !in snapshot.autoDockPackages) return
        val ready = executor
        if (ready == null) {
            if (notReady.compareAndSet(false, true)) ModuleLog.warn("AUTO_DOCK_NOT_READY", null)
            return
        }
        runCatching { ready.dockOnReturnHome(packageName) }
            .onFailure { ModuleLog.warn("AUTO_DOCK_THROWN", it as? RuntimeException) }
    }

    private fun cancelPending(reason: String) {
        if (pendingPackage == null) return
        pendingPackage = null
        handler.removeCallbacks(pendingTimeout)
        PendingAutoDock.clear()
        ModuleLog.info("AUTO_DOCK_CANCEL_" + reason)
    }

    private fun logDeferred(code: String, error: Throwable? = null) {
        handler.post { ModuleLog.warn(code, error) }
    }

    private companion object {
        const val WINDOW_ORGANIZER_CONTROLLER = "com.android.server.wm.WindowOrganizerController"

        /** 转场 finish 回调后等这么久，让 home/recents 的收尾动画与 surface 清理先跑完。 */
        const val POST_FINISH_SETTLE_MS = 60L

        /** finishTransition 迟迟不来时的兜底：足够覆盖常见转场时长，又不会拖太久。 */
        const val TRANSITION_TIMEOUT_MS = 2000L

        /** 「还没就绪」只报一次，避免开机阶段刷屏。 */
        val notReady = java.util.concurrent.atomic.AtomicBoolean(false)
    }
}
