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
 * 「自动贴边」：名单里的应用**全屏**时只要**回到后台**，就自动收成贴边浮标继续运行。
 *
 * 入口是前台观察钩子（`ActivityTaskManagerService#setLastResumedActivityUncheckLocked`）：
 * 名单里的应用不再是前台、新前台是另一个真实界面（桌面、最近任务、别的应用都算）
 * 就接管，不再要求终点必须是桌面。
 *
 * 流程性的临时界面（权限弹窗、分享面板、文件选择、应用锁、锁屏）不算回到后台，
 * 见 [AutoDockPolicy]。这里因此自己记「上一个真实前台」：临时界面不覆盖它，
 * 临时界面结束后回到原应用什么都不发生，去了别处则在那一刻判定。
 *
 * **收窗必须等切换转场结束**：新前台 resume 发生在转场刚开始的时候（回桌面实测
 * 约 900ms）。如果这一刻就 addFloatHandle + exitFlexibleTask，应用会在转场动画
 * 还没播完时缩成浮标，观感很突兀。所以这里只记 pending，由
 * `WindowOrganizerController#finishTransition` 在转场真正结束后再执行；
 * 转场钩子缺失或迟迟不来时，用超时兜底，保证功能不会整个失效。
 *
 * pending 按包名排队：连续切换时几个名单应用可以先后回到后台，各自都要收，
 * 不能让后一次触发把前一次冲掉。目标在收窗前又回到前台则取消它那一条。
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

    /** 最近一次前台包名（含临时界面）：收窗前确认目标确实已经不在前台。 */
    @Volatile private var currentForeground: String? = null

    /** 上一个真实前台包名：临时界面不覆盖它，判定「谁回到后台」以它为准。 */
    @Volatile private var lastRealForeground: String? = null

    /**
     * 上一个真实前台所在的任务号。
     *
     * 主应用与分身共用同一个包名，只按包名找任务会收到「先找到的那一个」；
     * 记下前台那一刻的任务号，收窗时就能精确命中真正退回后台的那个实例。
     */
    @Volatile private var lastRealForegroundTaskId: Int = 0

    /** 一条待执行的收窗：挂起时刻 + 代次（防旧触发在新触发后仍然收窗）+ 目标任务号。 */
    private data class Pending(val at: Long, val generation: Long, val taskId: Int)

    private val pendingLock = Any()

    /** 等待切换转场结束再收的任务，按包名排队；同一包只保留最新一条。 */
    private val pending = LinkedHashMap<String, Pending>()

    private var generationCounter = 0L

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
     * 切换动画后回调 system_server 的入口。这里只做一次判断 + post，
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
                    if (hasPending()) {
                        handler.postDelayed({ onTransitionFinished() }, POST_FINISH_SETTLE_MS)
                    }
                    proceeded
                }
            ModuleLog.install("AUTO_DOCK_TRANSITION_HOOK_INSTALLED")
        }.onFailure { ModuleLog.warn("AUTO_DOCK_TRANSITION_HOOK_FAILED", it) }
    }

    /**
     * 前台切换：名单里的应用被另一个真实界面盖住（回到后台）时，先挂起，
     * 等切换转场结束再收。临时界面不判定、也不覆盖上一个真实前台。
     */
    fun onForeground(record: Any?, packageName: String?) {
        // 转场期间偶发 null 包名：不要用它覆盖前台判断，否则会误判/误取消 pending。
        val newForeground = packageName ?: return
        currentForeground = newForeground
        if (AutoDockPolicy.isTransientForeground(newForeground)) return

        // 目标在收窗前又回到前台：它已经不在后台了，这次不收。
        cancelPending(newForeground, "returned_foreground")

        val previous = lastRealForeground
        val previousTaskId = lastRealForegroundTaskId
        lastRealForeground = newForeground
        lastRealForegroundTaskId = taskIdOf(record)
        if (previous == null || previous == newForeground) return

        val snapshot = configuration.snapshot
        if (!AutoDockPolicy.shouldDock(
                snapshot.enabled,
                snapshot.autoDockPackages,
                previous,
                newForeground,
            )
        ) {
            return
        }
        // 刚被用户关掉的小窗也会让别的应用/桌面成为前台：那是关窗，不是回到后台，
        // 否则会在关窗后重新挂一个浮标（残留浮标）。
        if (TaskCloseGuard.closingPackage(previous)) {
            ModuleLog.info("AUTO_DOCK_SKIP_RECENT_CLOSE_" + previous)
            return
        }
        // 切换刚发生的这一刻，目标任务还是原来的方向；再晚一步系统就可能把显示转回去了。
        // 先记下方向，收窗时用它补 appOrientation（否则横屏游戏点开浮标会变成竖屏小窗）。
        runCatching { executor?.rememberOrientation(previous) }
            .onFailure { ModuleLog.warn("AUTO_DOCK_ORIENT_RECORD_FAILED", it) }

        synchronized(pendingLock) {
            pending[previous] = Pending(SystemClock.uptimeMillis(), ++generationCounter, previousTaskId)
        }
        // 转场里目标应用会先被暂停/停止；浮标要等转场结束才建，先挂上标记让保活守卫兜住。
        PendingAutoDock.arm(previous)
        scheduleTimeout()
        ModuleLog.info("AUTO_DOCK_WAIT_TRANSITION_" + previous + "_to_" + newForeground)
    }

    /** 转场真正结束：把已经不在前台的 pending 收掉，再等一帧让转场清理完。 */
    private fun onTransitionFinished() {
        val ready =
            synchronized(pendingLock) {
                pending.entries
                    .filter { (target, _) -> target != currentForeground }
                    .associate { (target, entry) -> target to entry }
            }
        if (ready.isEmpty()) return
        ModuleLog.info("AUTO_DOCK_TRANSITION_FINISHED_" + ready.keys.joinToString(","))
        handler.postDelayed(
            {
                // 这一帧里目标可能又回到前台（或被重新挂起）：按代次对账后再收。
                claimPending(ready).forEach { (target, entry) -> executeDockAndClear(target, entry) }
            },
            POST_FINISH_SETTLE_MS,
        )
    }

    /**
     * 兜底：某些机型/场景下 finishTransition 没有回调（或钩子没装上）。
     * 等得足够久后目标仍在后台才收，避免把「转场还没结束」误当成结束。
     */
    private fun onTransitionTimeout() {
        val now = SystemClock.uptimeMillis()
        val expired =
            synchronized(pendingLock) {
                pending.entries
                    .filter { (_, entry) -> now - entry.at >= TRANSITION_TIMEOUT_MS }
                    .associate { (target, entry) -> target to entry }
            }
        if (expired.isNotEmpty()) {
            ModuleLog.info("AUTO_DOCK_TRANSITION_TIMEOUT_" + expired.keys.joinToString(","))
            claimPending(expired).forEach { (target, entry) -> executeDockAndClear(target, entry) }
        }
        scheduleTimeout()
    }

    /** 按代次认领 pending：已被取消或被新触发覆盖的条目不再执行。 */
    private fun claimPending(expected: Map<String, Pending>): List<Pair<String, Pending>> {
        val claimed =
            synchronized(pendingLock) {
                expected.mapNotNull { (target, expectedEntry) ->
                    val entry = pending[target]
                    if (entry == null || entry.generation != expectedEntry.generation) {
                        null
                    } else {
                        pending.remove(target)
                        target to entry
                    }
                }
            }
        scheduleTimeout()
        // 认领后、执行前目标又回到前台的，直接放弃（它已经不在后台）。
        return claimed.filter { (target, _) ->
            val stillBackground = target != currentForeground && target != lastRealForeground
            if (!stillBackground) PendingAutoDock.clear(target)
            stillBackground
        }
    }

    private fun executeDockAndClear(packageName: String, entry: Pending) {
        try {
            executeDock(packageName, entry.taskId)
        } finally {
            if (configuration.snapshot.floatKeepAliveEffective) {
                // 收窗后浮标列表可能还没跟上，保活守卫先靠标记多兜一会儿；
                // 浮标确认后走浮标列表判定，标记过期自然失效。
                PendingAutoDock.arm(packageName, POST_DOCK_KEEP_MS)
            } else {
                PendingAutoDock.clear(packageName)
            }
        }
    }

    private fun executeDock(packageName: String, taskId: Int) {
        val snapshot = configuration.snapshot
        if (!snapshot.enabled || packageName !in snapshot.autoDockPackages) return
        val ready = executor
        if (ready == null) {
            if (notReady.compareAndSet(false, true)) ModuleLog.warn("AUTO_DOCK_NOT_READY", null)
            return
        }
        runCatching { ready.dockInBackground(packageName, taskId) }
            .onFailure { ModuleLog.warn("AUTO_DOCK_THROWN", it as? RuntimeException) }
    }

    private fun cancelPending(packageName: String, reason: String) {
        // 回到前台就清保活标记：收窗后延长的标记若不清，保活守卫会把已回前台的
        // 应用仍当浮标，拒绝抬可见性，回来就是黑屏。
        PendingAutoDock.clear(packageName)
        val removed = synchronized(pendingLock) { pending.remove(packageName) != null }
        if (!removed) return
        scheduleTimeout()
        ModuleLog.info("AUTO_DOCK_CANCEL_" + reason + "_" + packageName)
    }

    private fun hasPending(): Boolean = synchronized(pendingLock) { pending.isNotEmpty() }

    /** 超时兜底按最早一条 pending 的到期时刻排；没有 pending 就撤掉。 */
    private fun scheduleTimeout() {
        handler.removeCallbacks(pendingTimeout)
        val earliestAt = synchronized(pendingLock) { pending.values.minOfOrNull { it.at } } ?: return
        val delay =
            (earliestAt + TRANSITION_TIMEOUT_MS - SystemClock.uptimeMillis()).coerceAtLeast(0L)
        handler.postDelayed(pendingTimeout, delay)
    }

    /** ActivityRecord 所在任务号：取不到时返回 0，退回到按包名匹配。 */
    private fun taskIdOf(record: Any?): Int {
        if (record == null) return 0
        val task =
            OemReflection.readField(record, "task")
                ?: OemReflection.readField(record, "mTask")
                ?: return 0
        return (OemReflection.readField(task, "mTaskId") as? Int)
            ?: (OemReflection.readField(task, "taskId") as? Int)
            ?: 0
    }

    private fun logDeferred(code: String, error: Throwable? = null) {
        handler.post { ModuleLog.warn(code, error) }
    }

    private companion object {
        const val WINDOW_ORGANIZER_CONTROLLER = "com.android.server.wm.WindowOrganizerController"

        /** 转场 finish 回调后等这么久，让切换的收尾动画与 surface 清理先跑完。 */
        const val POST_FINISH_SETTLE_MS = 60L

        /** finishTransition 迟迟不来时的兜底：足够覆盖常见转场时长，又不会拖太久。 */
        const val TRANSITION_TIMEOUT_MS = 2000L

        /** 收窗后保活标记的延长窗口：覆盖浮标列表跟上之前的停止/可见性收尾。 */
        const val POST_DOCK_KEEP_MS = 15_000L

        /** 「还没就绪」只报一次，避免开机阶段刷屏。 */
        val notReady = java.util.concurrent.atomic.AtomicBoolean(false)
    }
}
