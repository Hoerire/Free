// 合并自：AutoDockHook、PendingAutoDock

package io.github.hoerire.free.hook

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.logic.AutoDockPolicy
import io.github.hoerire.free.platform.coloros.ColorOsAutoDock
import io.github.hoerire.free.platform.coloros.ColorOsPlatform
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.hoerire.free.runtime.ProcessConfiguration
import io.github.hoerire.free.runtime.OemReflection
import java.util.concurrent.ConcurrentHashMap

/**
 * 「自动贴边」：名单里的应用**全屏**时只要**回到后台**，就自动收成贴边浮标继续运行。
 *
 * 入口是前台观察钩子（`ActivityTaskManagerService#setLastResumedActivityUncheckLocked`）：
 * 名单内的应用不再是前台、且新前台为另一个真实界面（桌面、最近任务、其它应用均计入）
 * 时接管，不要求终点必须是桌面。
 *
 * 流程性的临时界面（权限弹窗、分享面板、文件选择、应用锁、锁屏）不算回到后台，
 * 见 [AutoDockPolicy]。因此此处自行记录「上一个真实前台」：临时界面不覆盖它；
 * 临时界面结束后回到原应用则不发生动作，若切换到别处则在那一刻判定。
 *
 * 小窗 / 分屏 / 画中画覆盖上来属于同一类「不算真实前台」：目标应用仍全屏在其下，
 * 可见且未回到后台。这类前台同样不覆盖真实前台；待其被拉成全屏时
 * （转场结束、焦点任务已是全屏），由 [promoteFlexibleForeground] 补判一次。
 *
 * **收窗必须等待切换转场结束**：新前台 resume 发生在转场刚开始时（日志显示回桌面
 * 约 900ms）。若此刻即 addFloatHandle + exitFlexibleTask，应用会在转场动画
 * 播完前缩成贴边浮标，观感突兀。因此此处仅记录 pending，由
 * `WindowOrganizerController#finishTransition` 在转场实际结束后执行；
 * 转场钩子缺失或迟迟未触发时以超时兜底，保证功能不会整体失效。
 *
 * pending 按包名排队：连续切换时多个名单应用可先后回到后台，各自均需收窗；
 * 后一次触发不得覆盖前一次。目标在收窗前又回到前台则取消对应条目。
 *
 * 不用 `startHomeActivity` / `ActivityStarter` 的 HOME intent 入口：那一刻
 * 焦点任务表已是 `?|f0v0z0`，找不到需收窗的任务，日志为 `AUTO_DOCK_HOME_NO_FOCUS_*`。
 */
internal class AutoDockHook(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
) {
    private val handler = Handler(Looper.getMainLooper())

    @Volatile private var executor: ColorOsAutoDock? = null

    /** 最近一次前台（包名 + 任务号，含临时界面）：收窗前确认目标确实已不在前台。 */
    private data class CurrentForeground(val packageName: String, val taskId: Int)

    /**
     * 分身与主应用共用包名，仅任务号可区分「主应用 ↔ 分身」切换；
     * 收窗前判断「目标是否又回到前台」同样依赖它，否则会误取消 pending。
     * 前台观察（binder 线程）写、收窗判定（主线程）读，与 lastReal 同口径
     * 合并为单一 volatile 不可变引用，避免读到错配的组合。
     */
    @Volatile private var currentForeground: CurrentForeground? = null

    /** 上一个真实前台（包名 + 任务号）：临时界面不覆盖它，判定「谁回到后台」以它为准。 */
    private data class RealForeground(val packageName: String, val taskId: Int)

    /**
     * 主应用与分身共用包名，仅任务号可区分实例、精确命中收窗目标。
     * 前台观察（binder 线程）与转场补判（主线程）并发读写，包名与任务号
     * 分开存会读到错配的组合，合并为单一 volatile 不可变引用。
     */
    @Volatile private var lastReal: RealForeground? = null

    /**
     * 自从上一次真实前台以来，是否见过小窗 / 分屏 / 画中画前台。
     *
     * 这类前台不算真实前台（其下的全屏应用仍可见），但被拉成全屏时无前台切换
     * 事件可等待，只能由 onTransitionFinished 补判，见 [promoteFlexibleForeground]。
     */
    @Volatile private var flexibleForegroundSeen = false

    /** 一条待执行的收窗：挂起时刻 + 代次（防旧触发在新触发后仍然收窗）+ 目标任务号。 */
    private data class Pending(val at: Long, val generation: Long, val taskId: Int)

    private val pendingLock = Any()

    /** 等待切换转场结束再收的任务，按包名排队；同一包只保留最新一条。 */
    private val pending = LinkedHashMap<String, Pending>()

    private var generationCounter = 0L

    private val pendingTimeout = Runnable { onTransitionTimeout() }

    /** 控制器在 `systemReady` 之后才有实例，由 SystemServerHookInstaller 回填。 */
    fun attach(controller: Any) {
        if (!ColorOsPlatform.isAutoDockSupported) return
        if (executor != null) return
        val ready = ColorOsAutoDock(controller) { code, error -> logDeferred(code, error) }
        executor = ready
        runCatching { ready.logApiState() }
            .onFailure { ModuleLog.warn("AUTO_DOCK_API_CHECK_THROWN", it as? RuntimeException) }
    }

    /**
     * 观察窗口转场结束：`WindowOrganizerController#finishTransition` 是 Shell 播完
     * 切换动画后回调 system_server 的入口。此处仅执行一次判断并 post，
     * 不跨进程，不涉及锁内逻辑。
     */
    fun install(classLoader: ClassLoader) {
        // 自动贴边只在 ColorOS 16+ 可用：ColorOS 15 不可用（日志显示），旧名单配置也不接线。
        if (!ColorOsPlatform.isAutoDockSupported) {
            ModuleLog.info("AUTO_DOCK_SKIPPED_UNSUPPORTED_ROM")
            return
        }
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
                    // 有 pending（正常收窗）或见过小窗前台（转全屏补判）时排队；
                    // proceed 已释放 WMS 锁。
                    if (hasPending() || flexibleForegroundSeen) {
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
        // 版本不支持时不记录、不挂起、不收窗，避免旧名单配置仍生效。
        if (!ColorOsPlatform.isAutoDockSupported) return
        // 转场期间偶发 null 包名：不要用它覆盖前台判断，否则会误判/误取消 pending。
        val newForeground = packageName ?: return
        val newTaskId = taskIdOf(record)
        currentForeground = CurrentForeground(newForeground, newTaskId)
        if (AutoDockPolicy.isTransientForeground(newForeground)) return
        // 小窗 / 分屏 / 画中画覆盖不算真实前台：其下的全屏应用仍可见，
        // 未回到后台。这类前台不覆盖 lastReal，待其被拉成全屏时补判。
        if (isAutoDockActive() && isFlexibleForeground(record)) {
            flexibleForegroundSeen = true
            return
        }
        flexibleForegroundSeen = false

        // 目标在收窗前又回到前台：它已经不在后台了，这次不收。
        cancelPending(newForeground, newTaskId, "returned_foreground")

        val previousEntry = lastReal
        val previous = previousEntry?.packageName
        val previousTaskId = previousEntry?.taskId ?: 0
        // 分身与主应用共用包名：包名相同但任务号不同，依然是一次真实切换。
        val sameInstance = isSameInstance(previous, previousTaskId, newForeground, newTaskId)
        lastReal = RealForeground(newForeground, newTaskId)
        if (previous == null || sameInstance) return
        // 分身场景包名相同，日志带上任务号才看得出是哪一次切换。
        val switchLabel =
            if (previous == newForeground) {
                previous + "#" + previousTaskId + "->" + newForeground + "#" + newTaskId
            } else {
                previous + "_to_" + newForeground
            }

        val snapshot = configuration.snapshot
        if (!AutoDockPolicy.shouldDock(
                snapshot.enabled,
                snapshot.autoDockPackages,
                previous,
                newForeground,
                sameInstance = sameInstance,
            )
        ) {
            return
        }
        // 用户刚关闭的小窗同样会使其它应用/桌面成为前台；该情况属于关窗而非回到后台，
        // 否则会在关窗后重新挂载贴边浮标（残留的贴边浮标）。
        if (TaskCloseGuard.closingPackage(previous)) {
            ModuleLog.info("AUTO_DOCK_SKIP_RECENT_CLOSE_" + previous)
            return
        }
        // 切换发生的一刻目标任务仍为原方向；稍晚系统就可能将显示转回。
        // 因此先记录方向，收窗时用其补 appOrientation（否则横屏游戏点开贴边浮标会变为竖屏小窗）。
        runCatching { executor?.rememberOrientation(previous) }
            .onFailure { ModuleLog.warn("AUTO_DOCK_ORIENT_RECORD_FAILED", it) }

        synchronized(pendingLock) {
            pending[previous] = Pending(SystemClock.uptimeMillis(), ++generationCounter, previousTaskId)
        }
        // 转场中目标应用会先被暂停/停止；贴边浮标须等转场结束才创建，先挂标记交由保活守卫拦截。
        PendingAutoDock.arm(previous)
        scheduleTimeout()
        ModuleLog.info("AUTO_DOCK_WAIT_TRANSITION_" + switchLabel)
    }

    /** 转场实际结束：先补判「小窗转全屏」，再处理已不在前台的 pending。 */
    private fun onTransitionFinished() {
        promoteFlexibleForeground()
        val ready =
            synchronized(pendingLock) {
                pending.entries
                    .filter { (target, entry) -> !isForegroundInstance(target, entry.taskId) }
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
     * 小窗转全屏补判。
     *
     * 全屏应用 A 被小窗 B 覆盖时，B 成为前台但 A 并未回到后台（A 仍全屏在其下），
     * 收窗入口因此跳过；此后用户将 B 拉成全屏时焦点始终在 B 上，无前台切换事件可等。
     * 只能在此补一次判断：转场结束时焦点任务已是全屏且不是记录中的真实前台，
     * 说明 A 此刻才真正被覆盖，对其执行一次收窗。
     */
    private fun promoteFlexibleForeground() {
        if (!ColorOsPlatform.isAutoDockSupported) return
        if (!flexibleForegroundSeen) return
        val focused = executor?.fullscreenFocusedTask() ?: return
        val previousEntry = lastReal ?: return
        val previous = previousEntry.packageName
        val (packageName, taskId) = focused
        // 分身与主应用包名相同：任务号一样才算「焦点仍是同一个应用」。
        if (isSameInstance(previous, previousEntry.taskId, packageName, taskId)) {
            flexibleForegroundSeen = false
            return
        }
        val snapshot = configuration.snapshot
        if (!snapshot.enabled || snapshot.autoDockPackages.isEmpty()) return
        val previousTaskId = previousEntry.taskId
        lastReal = RealForeground(packageName, taskId)
        flexibleForegroundSeen = false
        if (!AutoDockPolicy.shouldDock(
                snapshot.enabled,
                snapshot.autoDockPackages,
                previous,
                packageName,
                // 走到这里说明焦点已经是另一个任务实例（分身场景包名也会相同）。
                sameInstance = false,
            )
        ) {
            return
        }
        // 用户刚关闭的小窗使焦点落回全屏应用：该情况属于关窗，而非回到后台。
        if (TaskCloseGuard.closingPackage(previous)) {
            ModuleLog.info("AUTO_DOCK_SKIP_RECENT_CLOSE_" + previous)
            return
        }
        synchronized(pendingLock) {
            pending[previous] =
                Pending(SystemClock.uptimeMillis(), ++generationCounter, previousTaskId)
        }
        PendingAutoDock.arm(previous)
        scheduleTimeout()
        ModuleLog.info(
            "AUTO_DOCK_FLEXIBLE_FULLSCREEN_" + previous + "#" + previousTaskId +
                "->" + packageName + "#" + taskId,
        )
    }

    /**
     * 前后台是不是**同一个任务实例**。
     *
     * 分身与主应用共用包名，仅按包名判断会将「主应用 ↔ 分身」视为未切换，
     * 两个微信互相覆盖时自动贴边即失效。任务号取不到时退回按包名比较。
     */
    private fun isSameInstance(
        previousPackage: String?,
        previousTaskId: Int,
        newPackage: String,
        newTaskId: Int,
    ): Boolean {
        if (previousPackage != newPackage) return false
        return isSameTask(previousTaskId, newTaskId)
    }

    /** 两次记录的任务号是否指同一实例；任一侧取不到（<=0）时按同一实例处理。 */
    private fun isSameTask(expected: Int, actual: Int): Boolean =
        expected <= 0 || actual <= 0 || expected == actual

    /** 这个包名 + 任务号是不是此刻的前台（分身按任务号区分）。 */
    private fun isForegroundInstance(packageName: String, taskId: Int): Boolean {
        val current = currentForeground
        if (current != null && current.packageName == packageName && isSameTask(current.taskId, taskId)) {
            return true
        }
        val real = lastReal
        return real != null && real.packageName == packageName && isSameTask(real.taskId, taskId)
    }

    /** 自动贴边是否在生效（关闭时不额外做任何任务扫描）。 */
    private fun isAutoDockActive(): Boolean {
        if (!ColorOsPlatform.isAutoDockSupported) return false
        val snapshot = configuration.snapshot
        return snapshot.enabled && snapshot.autoDockPackages.isNotEmpty()
    }

    /** 新前台是不是小窗 / 分屏 / 画中画形态：这类前台不算真实前台。 */
    private fun isFlexibleForeground(record: Any?): Boolean {
        val taskId = taskIdOf(record)
        if (taskId <= 0) return false
        return runCatching { executor?.isFlexibleTask(taskId) == true }.getOrDefault(false)
    }

    /**
     * 兜底：某些机型/场景下 finishTransition 无回调（或钩子未安装）。
     * 等待足够久后目标仍在后台才收窗，避免将「转场尚未结束」误判为结束。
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
        return claimed.filter { (target, entry) ->
            val stillBackground = !isForegroundInstance(target, entry.taskId)
            if (!stillBackground) PendingAutoDock.clear(target)
            stillBackground
        }
    }

    private fun executeDockAndClear(packageName: String, entry: Pending) {
        var docked = false
        try {
            docked = executeDock(packageName, entry.taskId)
        } finally {
            if (docked && configuration.snapshot.floatKeepAliveEffective) {
                // 收窗后贴边浮标列表可能尚未更新，保活守卫先依靠标记多拦截一段时间；
                // 贴边浮标确认后转为按贴边浮标列表判定，标记过期自然失效。
                PendingAutoDock.arm(packageName, POST_DOCK_KEEP_MS)
            } else {
                // 被跳过或执行失败时未真正收窗，不得续期，否则保活会误拦未收窗的后台应用。
                PendingAutoDock.clear(packageName)
            }
        }
    }

    /** 执行收窗，返回是否真正发起（版本不支持 / 开关或名单变化 / 执行器未就绪均为 false）。 */
    private fun executeDock(packageName: String, taskId: Int): Boolean {
        if (!ColorOsPlatform.isAutoDockSupported) return false
        val snapshot = configuration.snapshot
        if (!snapshot.enabled || packageName !in snapshot.autoDockPackages) return false
        val ready = executor
        if (ready == null) {
            if (notReady.compareAndSet(false, true)) ModuleLog.warn("AUTO_DOCK_NOT_READY", null)
            return false
        }
        return runCatching { ready.dockInBackground(packageName, taskId) }
            .onFailure { ModuleLog.warn("AUTO_DOCK_THROWN", it as? RuntimeException) }
            .isSuccess
    }

    private fun cancelPending(packageName: String, taskId: Int, reason: String) {
        // 回到前台即清除保活标记：收窗后延长的标记若不清除，保活守卫会把已回到前台的
        // 应用仍视为贴边浮标，拒绝提升可见性，返回即为黑屏。
        PendingAutoDock.clear(packageName)
        val cancelled =
            synchronized(pendingLock) {
                val entry = pending[packageName]
                // 分身与主应用共用一个包名：只有任务号对得上，才是「它自己回到了前台」。
                if (entry == null || !isSameTask(entry.taskId, taskId)) {
                    null
                } else {
                    pending.remove(packageName)
                }
            }
        if (cancelled == null) return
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

        /** 收窗后保活标记的延长窗口：覆盖贴边浮标列表跟上之前的停止/可见性收尾。 */
        const val POST_DOCK_KEEP_MS = 15_000L

        /** 「还没就绪」只报一次，避免开机阶段刷屏。 */
        val notReady = java.util.concurrent.atomic.AtomicBoolean(false)
    }
}


/**
 * 「自动贴边」收窗前后的短暂标记。
 *
 * 背景：名单应用回到后台时，目标应用在**被收成贴边浮标之前**即已完成切换转场的
 * 可见性收尾（pause / stop / makeInvisible）。贴边浮标须等转场结束才创建，此时
 * [FloatKeepAliveHook] 的「按贴边浮标列表保活」尚无法识别该应用，而它已经停止——
 * 这是「自动贴边收走的应用不挂机、手动拖到边缘才挂机」的根因。
 *
 * 判定收窗时预先挂上包名，保活守卫据此拦下本次转场的暂停/停止；
 * 收窗结束后清除，之后的任务状态与手动贴边一致。
 *
 * 连续切换时多个名单应用可先后回到后台并同时待收，因此标记按包名各记一份。
 */
internal object PendingAutoDock {

    /** 覆盖切换转场（日志显示回桌面约 900ms）、收尾延迟与创建贴边浮标的余量。 */
    private const val WINDOW_MS = 4_000L

    private val untilByPackage = ConcurrentHashMap<String, Long>()

    /** 标记「该包名即将被自动收窗」。 */
    fun arm(pkg: String, windowMs: Long = WINDOW_MS) {
        untilByPackage[pkg] = SystemClock.uptimeMillis() + windowMs
    }

    /** 在收窗结束或本次触发取消时清除。 */
    fun clear(pkg: String) {
        untilByPackage.remove(pkg)
    }

    fun matches(pkg: String?): Boolean {
        if (pkg == null) return false
        val until = untilByPackage[pkg] ?: return false
        if (SystemClock.uptimeMillis() <= until) return true
        untilByPackage.remove(pkg, until)
        return false
    }
}
