package io.github.hoerire.free.platform.coloros.freeform

import android.os.Handler
import android.os.SystemClock
import android.util.Log
import io.github.hoerire.free.config.GestureBarTapAction
import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.logic.window.FreeformCycleStep
import io.github.hoerire.free.logic.window.GestureBarForm
import io.github.hoerire.free.logic.window.GestureBarRules
import io.github.hoerire.free.platform.coloros.core.ColorOsPlatform
import io.github.hoerire.free.runtime.ModuleEnvironmentState

/**
 * 「手势横条·轻击」的 system_server 执行器：SystemUI 识别到底部横条轻击后经广播转到这里，
 * 在 system_server 主线程执行。
 *
 * 门禁：手势横条仅支持 ColorOS 17+（自由浮窗与贴边浮标动作都只在 17+ 可用）；另需模块总开关与单选项、
 * 亮屏解锁、非桌面、非系统面板/关键界面、输入法未显示、模块浮层未打开、排除列表；
 * 不满足时只记调试码，保持系统原状。选择「跟随系统」不做任何动作
 * （调试码 GESTURE_BAR_TAP_SKIP_FOLLOW_SYSTEM）。
 *
 * 过渡态：底部横条触摸落在桌面/最近任务的「上滑」手势输入监视区，ACTION_DOWN 后系统会短暂
 * 把桌面/最近任务任务前置（startExistingRecents），ACTION_UP 后约十余毫秒才把应用任务还原。
 * SystemUI 在 UP 时直接广播，故这里可能先读到桌面：对 [GestureBarRules.serverRetryDelay]
 * 认定的过渡态拒绝（桌面/无焦点任务/非全屏/系统面板/形态过渡）在 300ms 内每 60ms 重新读取
 * 权威任务树复判，超时才按最终拒绝记调试码；模块/选项/环境/关键界面/IME/模块浮层/排除列表
 * 等稳定拒绝立即生效。每次广播递增代次并取消旧复判，避免重复执行。
 *
 * 执行分工：
 * - 跟随系统：不执行任何动作；
 * - 自由浮窗：按当前焦点应用形态推进（[GestureBarForm] / [FreeformCycleStep]）：
 *   全屏 → 自由浮窗（[ColorOsFreeformWindowActions.switchFocusedFullscreenToZoom]）→
 *   迷你窗（[ColorOsFreeformWindowActions.switchTaskToMini]）→
 *   贴边浮标（[ColorOsFreeformWindowActions.dockFocusedMiniTask]）。
 *   每次转换按 60ms 巡检任务树确认真实形态，单阶段最多等待 [GestureBarRules.FREEFORM_CYCLE_TIMEOUT_MS]；
 *   必须等 WMS TransitionController 无收集/播放/等待/排队/收尾转场、FlexibleTaskController
 *   的 switch/全屏切换动画标志与任务转场标记清零、FlexibleTaskAnimationMonitor 动画场景
 *   移除、zoomState/bounds/可见性连续多帧稳定，才确认完成；
 *   发起下一步前同样要求连续无转场/无动画稳定确认（不叠加两次转场）与步骤节奏间隔。
 *   不要求用户停手等待静默：连续轻击照常累计排队（最多
 *   [GestureBarRules.FREEFORM_CYCLE_MAX_QUEUED_TAPS] 次；新轻击不重置当前步骤的稳定/无动画
 *   确认计数，也不会推迟完成或发起下一步），当前转换确认完成后继续推进下一步；
 *   仅在贴边完成或超过上限时安全忽略（BUSY_DROP/BUSY 日志）；
 *   请求发出后超时从请求时刻重新计时，避免排队/等待动画消耗预算导致无谓失败。
 *   形态判定一律读当前焦点任务树，不靠模块内部状态猜测，焦点切走/任务消失/设置变更即安全放弃。
 * - 贴边浮标：不在应用全屏时直接收窗，而是经 [startHomeThenDock] 先请求回到桌面（系统回桌面动画），
 *   等转场完成/超时兜底后再由贴边收窗执行器收成贴边浮标（规则见 GestureBarDockRules）。
 *
 * 循环日志统一用 ModuleLog.infoRepeatable（可重复、便于真机验证）：
 * GESTURE_BAR_FREEFORM_CYCLE_<步骤>_TRY/REQUEST/WAIT_ANIM/WAIT_SETTLE/WAIT_GAP/OK/FAILED_<原因>，
 * SKIP_ALREADY_DOCKED / SKIP_UNSUPPORTED_FORM / SKIP_TRANSITION，ABORT_<原因>，
 * QUEUED_nN / BUSY / QUEUED_RUN 等；WAIT_ANIM 的 _REQ_/_DONE_ 后缀标明发起前/确认前等待原因。
 *
 * 不持 WMS 锁；所有反射/系统调用异常由下层捕获，失败不触发。
 *
 * @param handler 主线程 Handler（与协调器共用），用于过渡态短暂复判与循环巡检。
 * @param taskReader 焦点显示的任务树读取。
 * @param windowActions 小窗系统入口执行。
 * @param gate 手势环境门禁（只读系统窗口/输入法状态）。
 * @param environment 环境监视器（模块/亮屏解锁/系统页面判定）。
 * @param currentSettings 协调器设置快照；每次读取最新值。
 * @param modulePanelOpen 模块自己的浮层/面板是否正在显示。
 * @param startHomeThenDock 先回桌面、转场后再收成贴边浮标；返回是否已发起回桌面请求。
 */
internal class GestureBarActionHandler(
    private val handler: Handler,
    private val logger: (priority: Int, code: String, throwable: Throwable?) -> Unit,
    private val debug: (String) -> Unit,
    private val taskReader: ColorOsFreeformTaskReader,
    private val windowActions: ColorOsFreeformWindowActions,
    private val gate: ColorOsFreeformEnvironmentGate,
    private val environment: ModuleEnvironmentState,
    private val currentSettings: () -> ModuleSettingsSnapshot,
    private val modulePanelOpen: () -> Boolean,
    private val startHomeThenDock: (packageName: String, taskId: Int, userId: Int?) -> Boolean,
) {
    /** 一次已发起、等待系统任务树确认的自由浮窗循环转换。 */
    private data class CyclePending(
        val packageName: String,
        val userId: Int,
        val taskId: Int,
        val targetForm: GestureBarForm,
        val step: FreeformCycleStep,
        val startedAt: Long,
        var lastInvokeAt: Long,
        var attempts: Int,
        /** 形态到达目标、系统动画/转场信号空闲后，连续稳定确认的次数。 */
        var stableCount: Int = 0,
        /** 连续稳定确认对应的任务签名（形态 + zoomState + 可见性 + bounds）。 */
        var stableSignature: String? = null,
        /** 目标形态/贴边态与任务签名连续保持稳定的起点；0 表示尚未完成首次观测。 */
        var targetStableSince: Long = 0L,
        /** 与 [targetStableSince] 对应的任务签名。 */
        var targetStableSignature: String? = null,
        /** 本次等待稳定已记过 WAIT_SETTLE 日志，避免每 60ms 重复刷。 */
        var settleWaitLogged: Boolean = false,
        /** 本步最早可发起/确认的时间：全屏→小窗最短稳定等待，或上一步完成后的节奏间隔。 */
        var notBefore: Long = 0L,
        /** 形态到达目标后最早可确认完成的时间（全屏→自由浮窗/switchState 最短稳定等待）。 */
        var minCompleteAt: Long = 0L,
        /** 本次等待节奏间隔已记过 WAIT_GAP 日志。 */
        var gapWaitLogged: Boolean = false,
        /** 发起下一步前连续无动画确认（无转场/无动画场景/无切换标记/任务签名不变）计数。 */
        var requestQuietCount: Int = 0,
        /** 发起下一步前连续无动画确认对应的任务签名。 */
        var requestQuietSignature: String? = null,
        /** 发起阶段/完成阶段已记过 WAIT_ANIM 原因日志，避免每 60ms 刷屏。 */
        var requestAnimWaitLogged: Boolean = false,
        var completeAnimWaitLogged: Boolean = false,
    )

    /** 广播代次：新广播到来时使旧的复判 Runnable 失效。 */
    private var generation = 0L

    /** 当前等待中的过渡态复判 Runnable；新广播/直接通过时取消。 */
    private var pendingRetry: Runnable? = null

    /** 正在等待系统确认的循环转换；主线程读写。 */
    private var cyclePending: CyclePending? = null

    /** 转换进行中排队的轻击次数（按次数在转换完成后依次推进下一步）。 */
    private var cycleQueuedTaps = 0

    /** 循环巡检代次：放弃/成功/新循环递增，使旧 Runnable 失效。 */
    private var cycleToken = 0L

    /** 当前等待中的循环巡检 Runnable。 */
    private var cyclePoll: Runnable? = null

    /** 上一次循环步骤确认完成的主线程时刻（毫秒），用于下一步节奏间隔。 */
    private var lastStepCompletedAt = 0L

    /** 上一次被接受触发的主线程时刻（毫秒）：动作冷却门禁，防重复广播。 */
    private var lastTriggerAt = 0L

    /** 主线程入口：广播接收器已投递到主线程。 */
    fun onGestureBarTap() {
        if (!ColorOsPlatform.isColorOs17OrNewer) {
            if (cyclePending != null) abortCycle("UNSUPPORTED_ROM")
            debug("GESTURE_BAR_TAP_SKIP_UNSUPPORTED_ROM")
            return
        }
        val settings = currentSettings()
        val now = SystemClock.uptimeMillis()
        val pending = cyclePending
        val waitingGate = pendingRetry != null
        if ((pending != null || waitingGate) &&
            settings.enabled &&
            settings.gestureBarTapAction == GestureBarTapAction.Freeform
        ) {
            // 转换或过渡态复判进行中：按次数排队，等系统形态确认/门禁通过后继续推进；
            // 超过上限安全忽略。这里不套用新会话冷却：四态循环的快速连点排队是既有交互。
            if (cycleQueuedTaps < GestureBarRules.FREEFORM_CYCLE_MAX_QUEUED_TAPS) {
                cycleQueuedTaps++
                if (pending != null) {
                    ModuleLog.infoRepeatable(
                        "GESTURE_BAR_FREEFORM_CYCLE_QUEUED_" + pending.packageName +
                            "_task" + pending.taskId + "_n" + cycleQueuedTaps,
                    )
                } else {
                    ModuleLog.infoRepeatable(
                        "GESTURE_BAR_FREEFORM_CYCLE_QUEUED_RETRY_n" + cycleQueuedTaps,
                    )
                }
            } else {
                if (pending != null) {
                    ModuleLog.infoRepeatable(
                        "GESTURE_BAR_FREEFORM_CYCLE_BUSY_" + pending.packageName +
                            "_task" + pending.taskId,
                    )
                } else {
                    ModuleLog.infoRepeatable("GESTURE_BAR_FREEFORM_CYCLE_BUSY_RETRY")
                }
            }
            return
        }
        if (pending != null) {
            abortCycle("SETTINGS_CHANGED")
        }
        val cooldownMs = GestureBarRules.triggerCooldownMs(settings.gestureBarTapAction)
        if (cooldownMs > 0L && lastTriggerAt != 0L && now - lastTriggerAt < cooldownMs) {
            debug("GESTURE_BAR_TAP_SKIP_SERVER_COOLDOWN")
            return
        }
        lastTriggerAt = now
        // 无进行中的循环转换时，旧的排队计数不再有效（例如上一步以 SKIP/失败收尾）。
        cycleQueuedTaps = 0
        pendingRetry?.let(handler::removeCallbacks)
        pendingRetry = null
        val token = ++generation
        attempt(token, now)
    }

    /**
     * 按当前任务树执行一次门禁；过渡态拒绝按 [GestureBarRules.serverRetryDelay] 延迟重试。
     *
     * 每次尝试都重新读取任务树（不跨尝试复用缓存），确保拿到还原后的真实焦点任务。
     */
    private fun attempt(token: Long, startedAt: Long) {
        if (token != generation) return
        if (!ColorOsPlatform.isColorOs17OrNewer) return
        val settings = currentSettings()
        if (settings.gestureBarTapAction != GestureBarTapAction.Freeform) cycleQueuedTaps = 0
        // 手势横条（含轻击动作「贴边浮标」）仅支持 ColorOS 17+。
        val freeformSupported = ColorOsPlatform.isGestureFeaturesSupported
        val dockSupported = ColorOsPlatform.isGestureFeaturesSupported
        var tasksCache: List<Any>? = null
        var tasksLoaded = false
        fun tasks(): List<Any>? {
            if (!tasksLoaded) {
                tasksLoaded = true
                tasksCache = taskReader.tasksOfFocusedDisplay()
            }
            return tasksCache
        }
        fun focusedTask(): Any? =
            tasks()?.firstOrNull { taskReader.isTaskFocused(it) && taskReader.isTaskVisible(it) }
        fun currentTask(): Any? = resolveCurrentTask(tasks(), focusedTask())

        var formCache: GestureBarForm? = null
        fun formOf(task: Any, packageName: String): GestureBarForm {
            formCache?.let { return it }
            val result = classifyForm(task, packageName, requireFocused = false)
            formCache = result
            return result
        }

        val reject =
            GestureBarRules.serverReject(
                moduleEnabled = settings.enabled,
                action = settings.gestureBarTapAction,
                freeformSupported = freeformSupported,
                dockSupported = dockSupported,
                environmentActive = { environment.isModuleActive(refreshKeyguard = true) },
                systemPanelForeground = { environment.isSystemPanelForeground() },
                criticalForeground = {
                    val focusedPackage = gate.focusedWindowPackage()
                    val topPackage = gate.topRunningPackage()
                    gate.isCriticalSystemUiForeground() ||
                        (focusedPackage != null && focusedPackage in GestureBarRules.CRITICAL_PACKAGES) ||
                        (topPackage != null && topPackage in GestureBarRules.CRITICAL_PACKAGES)
                },
                imeVisible = { gate.isInputMethodVisible() },
                inputMethodActive = { gate.isInputMethodActive() },
                systemTransition = {
                    gate.isSystemTransitioning() ||
                        windowActions.isSwitchToZoomAnimating() ||
                        windowActions.isFlexibleSwitchAnimating() ||
                        windowActions.isFullToFlexibleAnimating() ||
                        currentTask()?.let {
                            windowActions.activeFlexibleAnimationScene(it)
                        } != null
                },
                modulePanelOpen = modulePanelOpen,
                foregroundPackage = {
                    currentTask()?.let(taskReader::packageOfTask) ?: gate.topRunningPackage()
                },
                launcherPackages = GestureBarRules.LAUNCHER_PACKAGES,
                blacklisted = { packageName ->
                    settings.isBlacklisted(packageName) ||
                        settings.isBlacklisted(gate.focusedWindowPackage())
                },
                focusedForm = { packageName ->
                    val task = currentTask()
                    if (task == null) GestureBarForm.UNSUPPORTED else formOf(task, packageName)
                },
            )
        if (reject != null) {
            if (scheduleRetry(token, startedAt, reject)) return
            if (settings.gestureBarTapAction == GestureBarTapAction.Freeform) {
                val elapsed = SystemClock.uptimeMillis() - startedAt
                val delay = GestureBarRules.freeformCycleWaitDelay(reject, elapsed)
                if (delay != null) {
                    debug(
                        "GESTURE_BAR_TAP_WAIT_TRANSITION_" +
                            reject.noopCode.removePrefix("GESTURE_BAR_TAP_SKIP_") +
                            "_ms" + elapsed,
                    )
                    val retry = Runnable {
                        pendingRetry = null
                        attempt(token, startedAt)
                    }
                    pendingRetry = retry
                    handler.postDelayed(retry, delay)
                    return
                }
            }
            if (settings.gestureBarTapAction == GestureBarTapAction.Freeform) {
                val pkg = currentTask()?.let(taskReader::packageOfTask) ?: "unknown"
                if (reject == GestureBarRules.Reject.TRANSITIONING) {
                    ModuleLog.infoRepeatable(
                        "GESTURE_BAR_FREEFORM_CYCLE_SKIP_TRANSITION_" + pkg,
                    )
                }
                dropQueuedAfterSkip(pkg, 0)
            }
            debug(reject.noopCode)
            return
        }
        val focused = currentTask()
        val packageName = focused?.let(taskReader::packageOfTask)
        if (focused == null || packageName == null) {
            if (scheduleRetry(token, startedAt, GestureBarRules.Reject.NO_FOCUSED_TASK)) return
            debug(GestureBarRules.Reject.NO_FOCUSED_TASK.noopCode)
            return
        }
        val userId = taskReader.userIdOf(focused)
        val form = formCache ?: formOf(focused, packageName)
        val elapsed = SystemClock.uptimeMillis() - startedAt
        if (elapsed >= GestureBarRules.SERVER_SETTLE_RETRY_MS) {
            debug("GESTURE_BAR_TAP_SETTLED_AFTER_TRANSITION_ms" + elapsed)
        }
        when (settings.gestureBarTapAction) {
            GestureBarTapAction.FollowSystem ->
                debug(GestureBarRules.Reject.FOLLOW_SYSTEM.noopCode)
            GestureBarTapAction.Freeform ->
                executeFreeformCycle(
                    form = form,
                    focused = focused,
                    packageName = packageName,
                    userId = userId,
                    tasks = tasks(),
                    zoomExcluded = settings.isZoomLaunchExcluded(packageName),
                )
            GestureBarTapAction.Dock -> {
                val targetTask =
                    taskReader.findFocusedFullscreenTaskOf(tasks(), packageName, userId) ?: run {
                        if (scheduleRetry(token, startedAt, GestureBarRules.Reject.NOT_FULLSCREEN)) return
                        debug(GestureBarRules.Reject.NOT_FULLSCREEN.noopCode)
                        return
                    }
                val taskId = taskReader.taskIdOf(targetTask)
                // 此刻目标仍是横屏/竖屏前台：先记下方向，回桌面转场后系统可能已把显示转回竖屏，
                // 收窗与点开浮标时按它修正 appOrientation，横屏应用才能按横屏重算 bounds。
                runCatching {
                    io.github.hoerire.free.hook.float.FloatOpenOrientationRuntime
                        .rememberDockOrientation(targetTask, packageName, taskId)
                }
                requestDockAfterHome(packageName, taskId, userId)
            }
        }
    }

    /**
     * 过渡态拒绝时安排一次短延迟复判；返回 true 表示已安排。
     *
     * 同一代次只保留一条待执行复判；超时或稳定拒绝返回 false，由调用方记最终调试码。
     */
    private fun scheduleRetry(
        token: Long,
        startedAt: Long,
        reject: GestureBarRules.Reject,
    ): Boolean {
        val elapsed = SystemClock.uptimeMillis() - startedAt
        val delay = GestureBarRules.serverRetryDelay(reject, elapsed) ?: return false
        debug(
            "GESTURE_BAR_TAP_WAIT_TRANSITION_" +
                reject.noopCode.removePrefix("GESTURE_BAR_TAP_SKIP_") +
                "_ms" + elapsed,
        )
        val retry = Runnable {
            pendingRetry = null
            attempt(token, startedAt)
        }
        pendingRetry = retry
        handler.postDelayed(retry, delay)
        return true
    }

    /**
     * 当前应用任务：优先焦点可见任务；若焦点是桌面或为空（手势横条触摸触发的 transient recents
     * 会把桌面前置，且系统不会把焦点还原到自由浮窗/迷你窗），退回到屏幕上最上层的可见
     * 自由浮窗/迷你窗任务。找不到时返回原焦点任务（桌面仍会被门禁按 LAUNCHER 拒绝）。
     */
    private fun resolveCurrentTask(tasks: List<Any>?, focused: Any?): Any? {
        val focusedPackage = focused?.let(taskReader::packageOfTask)
        if (focused != null &&
            focusedPackage != null &&
            focusedPackage !in GestureBarRules.LAUNCHER_PACKAGES
        ) {
            return focused
        }
        val top = windowActions.topFlexibleTask()
        if (top != null && taskReader.isTaskVisible(top)) {
            val topPackage = taskReader.packageOfTask(top)
            val topState = taskReader.flexZoomStateOf(top)
            if (topPackage != null &&
                topPackage !in GestureBarRules.LAUNCHER_PACKAGES &&
                topPackage !in GestureBarRules.CRITICAL_PACKAGES &&
                (topState == ColorOsFlexibleWindowState.ORDINARY ||
                    topState == ColorOsFlexibleWindowState.MINI) &&
                (tasks == null || tasks.any { it === top })
            ) {
                debug(
                    "GESTURE_BAR_TARGET_FLEX_" + topPackage + "_task" + taskReader.taskIdOf(top) +
                        "_focused" + (focusedPackage ?: "none"),
                )
                return top
            }
        }
        val fallback =
            tasks?.firstOrNull { task ->
                val pkg = taskReader.packageOfTask(task)
                if (pkg == null ||
                    pkg in GestureBarRules.LAUNCHER_PACKAGES ||
                    pkg in GestureBarRules.CRITICAL_PACKAGES ||
                    !taskReader.isTaskVisible(task) ||
                    !taskReader.isFlexibleScenario(task)
                ) {
                    return@firstOrNull false
                }
                val state = taskReader.flexZoomStateOf(task)
                state == ColorOsFlexibleWindowState.ORDINARY ||
                    state == ColorOsFlexibleWindowState.MINI
            }
        if (fallback != null) {
            debug(
                "GESTURE_BAR_TARGET_FLEX_SCAN_" + taskReader.packageOfTask(fallback) +
                    "_task" + taskReader.taskIdOf(fallback) +
                    "_focused" + (focusedPackage ?: "none"),
            )
            return fallback
        }
        return focused
    }

    /**
     * 任务 → 规则层形态；所有判据都读宿主任务树当前值。
     *
     * @param requireFocused 是否把宿主焦点状态作为硬条件；已解析出的当前目标
     *   （含 transient 桌面抢占时的可见浮动窗）传 false，仍保留可见性/分屏/画中画判定。
     */
    private fun classifyForm(
        task: Any,
        packageName: String,
        requireFocused: Boolean = true,
    ): GestureBarForm {
        if (taskReader.packageOfTask(task) != packageName) return GestureBarForm.UNSUPPORTED
        val zoomState = taskReader.flexZoomStateOf(task)
        val flexibleScenario = taskReader.isFlexibleScenario(task)
        val fillsScreen =
            if (zoomState == ColorOsFlexibleWindowState.ORDINARY) taskReader.fillsScreen(task) else false
        val windowingMode = taskReader.windowingModeOf(task)
        val floating = windowActions.isTaskInFloatHandleList(taskReader.taskIdOf(task))
        return GestureBarRules.focusedForm(
            zoomState = zoomState,
            flexibleScenario = flexibleScenario,
            fillsScreen = fillsScreen,
            windowingMode = windowingMode,
            inFloatHandleList = floating,
            focused = if (requireFocused) taskReader.isTaskFocused(task) else true,
            visible = taskReader.isTaskVisible(task),
        )
    }

    /** 自由浮窗动作：按当前形态选择下一步，命中「禁用浮窗」名单时不改写。 */
    private fun executeFreeformCycle(
        form: GestureBarForm,
        focused: Any,
        packageName: String,
        userId: Int,
        tasks: List<Any>?,
        zoomExcluded: Boolean,
    ) {
        if (zoomExcluded) {
            debug("GESTURE_BAR_TAP_SKIP_ZOOM_EXCLUDED_" + packageName)
            return
        }
        val taskId = taskReader.taskIdOf(focused)
        when (GestureBarRules.freeformCycleStep(form)) {
            FreeformCycleStep.FULL_TO_FREEFORM ->
                startFullToFreeform(packageName, userId, taskId, tasks)
            FreeformCycleStep.FREEFORM_TO_MINI ->
                startFreeformToMini(packageName, userId, taskId)
            FreeformCycleStep.MINI_TO_DOCK ->
                startMiniToDock(packageName, userId, taskId)
            FreeformCycleStep.SKIP_ALREADY_DOCKED -> {
                ModuleLog.infoRepeatable(
                    "GESTURE_BAR_FREEFORM_CYCLE_SKIP_ALREADY_DOCKED_" + packageName +
                        "_task" + taskId,
                )
                dropQueuedAfterSkip(packageName, taskId)
            }
            FreeformCycleStep.SKIP_UNSUPPORTED_FORM -> {
                ModuleLog.infoRepeatable(
                    "GESTURE_BAR_FREEFORM_CYCLE_SKIP_UNSUPPORTED_FORM_" + packageName +
                        "_task" + taskId +
                        "_zoom" + taskReader.flexZoomStateOf(focused) +
                        "_win" + taskReader.windowingModeOf(focused),
                )
                dropQueuedAfterSkip(packageName, taskId)
            }
            FreeformCycleStep.SKIP_TRANSITIONING -> {
                ModuleLog.infoRepeatable(
                    "GESTURE_BAR_FREEFORM_CYCLE_SKIP_TRANSITION_" + packageName + "_task" + taskId,
                )
                dropQueuedAfterSkip(packageName, taskId)
            }
        }
    }

    /** SKIP 收尾时清掉上一步遗留的排队轻击，避免下一次新轻击误用旧计数。 */
    private fun dropQueuedAfterSkip(packageName: String, taskId: Int) {
        if (cyclePending != null || cycleQueuedTaps <= 0) return
        val dropped = cycleQueuedTaps
        cycleQueuedTaps = 0
        ModuleLog.infoRepeatable(
            "GESTURE_BAR_FREEFORM_CYCLE_BUSY_DROP_" + packageName +
                "_task" + taskId + "_n" + dropped,
        )
    }

    /** 第一步：全屏 → 自由浮窗（沿用原有系统就地切换入口）。 */
    private fun startFullToFreeform(
        packageName: String,
        userId: Int,
        taskId: Int,
        tasks: List<Any>?,
    ) {
        ModuleLog.infoRepeatable(
            "GESTURE_BAR_FREEFORM_CYCLE_FULL_TO_FREEFORM_TRY_" + packageName + "_task" + taskId,
        )
        debug("GESTURE_BAR_TAP_FREEFORM_TRY_" + packageName)
        val now = SystemClock.uptimeMillis()
        if (!windowActions.switchFocusedFullscreenToZoom(tasks, packageName, userId)) {
            ModuleLog.infoRepeatable(
                "GESTURE_BAR_FREEFORM_CYCLE_FULL_TO_FREEFORM_FAILED_" + packageName +
                    "_task" + taskId,
            )
            logger(Log.WARN, "GESTURE_BAR_TAP_FREEFORM_FAILED_" + packageName, null)
            dropQueuedAfterSkip(packageName, taskId)
            return
        }
        beginCycle(
            CyclePending(
                packageName = packageName,
                userId = userId,
                taskId = taskId,
                targetForm = GestureBarForm.FREEFORM,
                step = FreeformCycleStep.FULL_TO_FREEFORM,
                startedAt = now,
                lastInvokeAt = now,
                attempts = 1,
                minCompleteAt = now + GestureBarRules.FREEFORM_CYCLE_FULL_SETTLE_MS,
            ),
        )
    }

    /**
     * 第二步：自由浮窗 → 迷你窗（只请求一次系统 switchState(task, 2)）。
     *
     * 系统入口由后续巡检在「节奏间隔 + 无转场/无浮窗动画场景/无切换标记 + 连续稳定确认」
     * 全部满足后才发出；请求后只等系统动画真正结束（FlexibleTaskAnimationMonitor 场景移除、
     * switch 动画标志与 1024 转场标记清零、zoomState/bounds 连续稳定）再确认完成；
     * 连续轻击只排队、不重置计数，也不会因用户继续点击而无法满足。
     */
    private fun startFreeformToMini(
        packageName: String,
        userId: Int,
        taskId: Int,
    ) {
        ModuleLog.infoRepeatable(
            "GESTURE_BAR_FREEFORM_CYCLE_FREEFORM_TO_MINI_TRY_" + packageName + "_task" + taskId,
        )
        val now = SystemClock.uptimeMillis()
        val pending =
            CyclePending(
                packageName = packageName,
                userId = userId,
                taskId = taskId,
                targetForm = GestureBarForm.MINI,
                step = FreeformCycleStep.FREEFORM_TO_MINI,
                startedAt = now,
                lastInvokeAt = 0L,
                attempts = 0,
                notBefore = maxOf(now, lastStepCompletedAt + GestureBarRules.FREEFORM_CYCLE_STEP_GAP_MS),
            )
        beginCycle(pending)
    }

    /**
     * 只请求一次系统 switchState(task, 2) 并记 REQUEST 日志；返回调用是否被宿主接受。
     *
     * 不再在等待动画期间补发：首次请求后等 switchState 动画自然结束（zoomState=2 且
     * 切换动画标志结束），只有超时才记 FAILED，避免重复 switchState 造成迷你窗闪一下。
     */
    private fun invokeMiniSwitch(pending: CyclePending, task: Any): Boolean {
        pending.attempts++
        pending.lastInvokeAt = SystemClock.uptimeMillis()
        val accepted = windowActions.switchTaskToMini(task)
        if (!accepted) {
            return false
        }
        pending.minCompleteAt =
            pending.lastInvokeAt + GestureBarRules.FREEFORM_CYCLE_MINI_SETTLE_MS
        ModuleLog.infoRepeatable(
            "GESTURE_BAR_FREEFORM_CYCLE_FREEFORM_TO_MINI_REQUEST_" + pending.packageName +
                "_task" + pending.taskId + "_n" + pending.attempts,
        )
        return true
    }

    /** 只请求一次系统贴边入口并记 REQUEST 日志；返回是否已发起。 */
    private fun invokeMiniDock(pending: CyclePending, task: Any): Boolean {
        pending.attempts++
        pending.lastInvokeAt = SystemClock.uptimeMillis()
        if (!windowActions.dockFocusedMiniTask(task)) {
            return false
        }
        pending.minCompleteAt =
            pending.lastInvokeAt + GestureBarRules.FREEFORM_CYCLE_DOCK_SETTLE_MS
        ModuleLog.infoRepeatable(
            "GESTURE_BAR_FREEFORM_CYCLE_MINI_TO_DOCK_REQUEST_" + pending.packageName +
                "_task" + pending.taskId + "_n" + pending.attempts,
        )
        return true
    }

    /**
     * 当前系统窗口过程动画/转场是否真正结束；返回 null 表示空闲，否则返回首个忙原因。
     *
     * 组合多路可靠信号（任一为忙都继续等待，不再用固定毫秒/保护窗口提前绕过）：
     * - WMS TransitionController：收集/活动/收尾/播放/等待/排队转场及 isPlaying/isCollecting；
     *   全屏→自由浮窗的 1106 转场由 Shell 播放，finishTransition 后才从 playing 移除；
     * - FlexibleTaskController：switchState 迷你切换动画、全屏↔浮窗动画、split/menu 切换动画；
     * - FlexibleTaskAnimationMonitor：本任务已注册动画场景（switchState 在请求时登记
     *   flexible_task_mini_switch_state#taskId，动画结束/取消回调里移除；贴边最小化登记
     *   flexible_task_start_click_toggle_handle_info_anim_inner#taskId）；只查本任务，
     *   避免其它浮窗的全局场景误报卡住本次循环；
     * - FlexibleInfoManager.isSwitchStating 与任务自定义转场标记 1024（切迷你中）。
     */
    private fun animationBusyReason(task: Any): String? {
        val transition = gate.systemTransitionBusyReason()
        if (transition.isNotEmpty()) return "WMS_" + transition
        if (windowActions.isSwitchToZoomAnimating()) return "SWITCH_TO_ZOOM"
        if (windowActions.isFlexibleSwitchAnimating()) return "SWITCH_ANIM"
        if (windowActions.isFullToFlexibleAnimating()) return "FULL_TO_FLEX"
        val scene = windowActions.activeFlexibleAnimationScene(task)
        if (scene != null) return "SCENE_" + scene
        if (windowActions.isFlexibleSwitchStating(task)) return "SWITCH_STATING"
        if (windowActions.hasFlexibleTransitionFlag(task, 1024)) return "FLAG_1024"
        return null
    }

    /** 任务签名：形态 + zoomState + 可见性 + bounds；连续多帧不变才算窗口位置/缩放稳定。 */
    private fun taskSignature(task: Any, packageName: String): String {
        val form = classifyForm(task, packageName, requireFocused = false)
        val bounds = taskReader.boundsOf(task)
        val boundsText =
            if (bounds == null) {
                "?"
            } else {
                bounds.left.toString() + "," + bounds.top + "," +
                    bounds.width() + "x" + bounds.height()
            }
        return form.name + "_z" + taskReader.flexZoomStateOf(task) + "_v" +
            (if (taskReader.isTaskVisible(task)) 1 else 0) + "_b" + boundsText
    }

    private fun resetStable(pending: CyclePending) {
        pending.stableCount = 0
        pending.stableSignature = null
    }

    private fun resetRequestQuiet(pending: CyclePending) {
        pending.requestQuietCount = 0
        pending.requestQuietSignature = null
    }

    /**
     * 记录目标形态/贴边态的签名稳定起点；返回签名是否已连续稳定至少
     * [GestureBarRules.FREEFORM_CYCLE_TIMEOUT_STABLE_MS]（仅用于超时兜底）。
     */
    private fun targetFormStable(pending: CyclePending, signature: String, now: Long): Boolean {
        if (pending.targetStableSignature != signature) {
            pending.targetStableSignature = signature
            pending.targetStableSince = now
            return false
        }
        return GestureBarRules.freeformCycleTimeoutFallbackReady(now, pending.targetStableSince)
    }

    /**
     * 到达目标形态后的超时处理：未超时返回 false；超时且目标签名稳定则确认完成，
     * 否则按 [failReason] 复位失败。返回 true 表示已收尾，调用方无需再安排巡检。
     */
    private fun timeoutAsCompletion(
        pending: CyclePending,
        elapsed: Long,
        now: Long,
        stable: Boolean,
        phase: String,
        failReason: String,
    ): Boolean {
        if (!GestureBarRules.freeformCycleTimedOut(
                now,
                pending.startedAt,
                pending.attempts,
                pending.lastInvokeAt,
            )
        ) {
            return false
        }
        if (stable) {
            ModuleLog.infoRepeatable(
                "GESTURE_BAR_FREEFORM_CYCLE_" + pending.step.logName + "_TIMEOUT_FALLBACK_" +
                    pending.packageName + "_task" + pending.taskId + "_" + phase,
            )
            finishCycleSuccess(pending, elapsed)
        } else {
            failCycle(pending, failReason)
        }
        return true
    }

    /**
     * 发起下一步前的超时处理：未超时返回 false；超时且目标签名稳定则仍只发出一次请求
     * （[invoke] 返回是否被宿主接受），否则失败复位。返回 true 表示已处理完，无需再巡检。
     */
    private fun timeoutAsRequest(
        token: Long,
        pending: CyclePending,
        now: Long,
        stable: Boolean,
        failReason: String,
        invoke: () -> Boolean,
    ): Boolean {
        if (!GestureBarRules.freeformCycleTimedOut(
                now,
                pending.startedAt,
                pending.attempts,
                pending.lastInvokeAt,
            )
        ) {
            return false
        }
        if (!stable) {
            failCycle(pending, failReason)
            return true
        }
        ModuleLog.infoRepeatable(
            "GESTURE_BAR_FREEFORM_CYCLE_" + pending.step.logName + "_TIMEOUT_FALLBACK_REQUEST_" +
                pending.packageName + "_task" + pending.taskId,
        )
        if (!invoke()) {
            failCycle(
                pending,
                if (pending.step == FreeformCycleStep.FREEFORM_TO_MINI) "SWITCH_API" else "API",
            )
            return true
        }
        scheduleCyclePoll(token, GestureBarRules.FREEFORM_CYCLE_POLL_INTERVAL_MS)
        return true
    }

    /** 等待系统动画/转场稳定：每个转换只记一次可重复日志。 */
    private fun logWaitSettle(pending: CyclePending) {
        if (pending.settleWaitLogged) return
        pending.settleWaitLogged = true
        ModuleLog.infoRepeatable(
            "GESTURE_BAR_FREEFORM_CYCLE_" + pending.step.logName + "_WAIT_SETTLE_" +
                pending.packageName + "_task" + pending.taskId,
        )
    }

    /** 记录等待动画/转场/窗口稳定的具体原因（发起阶段 REQ / 完成阶段 DONE 各记一次）。 */
    private fun logWaitAnim(pending: CyclePending, phase: String, reason: String) {
        if (phase == "REQ") {
            if (pending.requestAnimWaitLogged) return
            pending.requestAnimWaitLogged = true
        } else {
            if (pending.completeAnimWaitLogged) return
            pending.completeAnimWaitLogged = true
        }
        ModuleLog.infoRepeatable(
            "GESTURE_BAR_FREEFORM_CYCLE_" + pending.step.logName + "_WAIT_ANIM_" +
                pending.packageName + "_task" + pending.taskId + "_" + phase + "_" + reason,
        )
    }

    /** 等待上一步完成后的节奏间隔：每个转换只记一次可重复日志。 */
    private fun logWaitGap(pending: CyclePending) {
        if (pending.gapWaitLogged) return
        pending.gapWaitLogged = true
        ModuleLog.infoRepeatable(
            "GESTURE_BAR_FREEFORM_CYCLE_" + pending.step.logName + "_WAIT_GAP_" +
                pending.packageName + "_task" + pending.taskId,
        )
    }

    /**
     * 第三步：迷你窗 → 贴边浮标（只请求一次系统贴边策略）。
     *
     * 与自由浮窗→迷你窗一致：先等节奏间隔 + 连续无动画稳定确认后才发起；请求后等贴边最小化
     * 动画场景移除、转场空闲、贴边列表/隐藏态与 bounds 连续稳定才确认完成。
     */
    private fun startMiniToDock(
        packageName: String,
        userId: Int,
        taskId: Int,
    ) {
        ModuleLog.infoRepeatable(
            "GESTURE_BAR_FREEFORM_CYCLE_MINI_TO_DOCK_TRY_" + packageName + "_task" + taskId,
        )
        val now = SystemClock.uptimeMillis()
        val pending =
            CyclePending(
                packageName = packageName,
                userId = userId,
                taskId = taskId,
                targetForm = GestureBarForm.DOCKED,
                step = FreeformCycleStep.MINI_TO_DOCK,
                startedAt = now,
                lastInvokeAt = 0L,
                attempts = 0,
                notBefore = maxOf(now, lastStepCompletedAt + GestureBarRules.FREEFORM_CYCLE_STEP_GAP_MS),
            )
        beginCycle(pending)
    }

    private fun beginCycle(pending: CyclePending) {
        cyclePending = pending
        val token = ++cycleToken
        scheduleCyclePoll(token, GestureBarRules.FREEFORM_CYCLE_POLL_INTERVAL_MS)
    }

    private fun scheduleCyclePoll(token: Long, delayMs: Long) {
        cyclePoll?.let(handler::removeCallbacks)
        val runnable =
            Runnable {
                cyclePoll = null
                if (token == cycleToken) pollCycle(token)
            }
        cyclePoll = runnable
        handler.postDelayed(runnable, delayMs)
    }

    private fun pollCycle(token: Long) {
        if (token != cycleToken) return
        val pending = cyclePending ?: return
        val settings = currentSettings()
        if (!settings.enabled || settings.gestureBarTapAction != GestureBarTapAction.Freeform) {
            abortCycle("SETTINGS_CHANGED")
            return
        }
        if (pending.targetForm == GestureBarForm.DOCKED) {
            pollDock(token, pending)
        } else {
            pollWindowForm(token, pending)
        }
    }

    /**
     * 等待自由浮窗/迷你窗转换完成：按任务号+包名+用户找到目标任务，形态到达目标才算成功。
     *
     * 不要求宿主焦点仍在该任务：手势横条轻击触发的 transient 桌面可能占着焦点，
     * 但屏幕上的自由浮窗/迷你窗仍是本次目标；任务消失或形态跳到其它分支才失败/放弃。
     */
    private fun pollWindowForm(token: Long, pending: CyclePending) {
        val now = SystemClock.uptimeMillis()
        val elapsed = now - pending.startedAt
        val tasks = taskReader.tasksOfFocusedDisplay()
        if (tasks == null) {
            waitOrTimeout(token, pending)
            return
        }
        val target =
            tasks.firstOrNull {
                taskReader.taskIdOf(it) == pending.taskId &&
                    taskReader.packageOfTask(it) == pending.packageName &&
                    taskReader.userIdOf(it) == pending.userId
            }
        if (target == null) {
            failCycle(pending, "TASK_GONE")
            return
        }
        val form = classifyForm(target, pending.packageName, requireFocused = false)
        val signature = taskSignature(target, pending.packageName)
        if (form == pending.targetForm) {
            // 目标形态已出现：先等最短稳定窗口，再等所有系统动画/转场信号真正结束，
            // 最后要求任务签名连续多帧稳定才确认完成（不要求用户停手/静默）。
            // 若忙信号超时但目标签名早已稳定（例如连续轻击触发的瞬态焦点转场），
            // 超时兜底直接确认成功，避免已完成的切换被误判失败并丢弃排队轻击。
            resetRequestQuiet(pending)
            val targetStable = targetFormStable(pending, signature, now)
            if (now < pending.minCompleteAt) {
                resetStable(pending)
                logWaitSettle(pending)
                if (!timeoutAsCompletion(pending, elapsed, now, targetStable, "DONE", "TIMEOUT")) {
                    scheduleCyclePoll(token, GestureBarRules.FREEFORM_CYCLE_POLL_INTERVAL_MS)
                }
                return
            }
            val busy = animationBusyReason(target)
            if (busy != null) {
                resetStable(pending)
                logWaitAnim(pending, "DONE", busy)
                logWaitSettle(pending)
                if (!timeoutAsCompletion(pending, elapsed, now, targetStable, "DONE", "TIMEOUT")) {
                    scheduleCyclePoll(token, GestureBarRules.FREEFORM_CYCLE_POLL_INTERVAL_MS)
                }
                return
            }
            if (pending.stableSignature != signature) {
                pending.stableSignature = signature
                pending.stableCount = 0
            }
            pending.stableCount++
            if (GestureBarRules.freeformCycleCompleteReady(
                    now,
                    pending.minCompleteAt,
                    pending.stableCount,
                )
            ) {
                finishCycleSuccess(pending, elapsed)
            } else if (timeoutAsCompletion(
                    pending,
                    elapsed,
                    now,
                    targetStable,
                    "STABLE",
                    "TIMEOUT_STABLE",
                )
            ) {
                // 超时已由兜底完成或失败复位，避免巡检无限自转、后续轻击全部被 BUSY 丢弃。
            } else {
                scheduleCyclePoll(token, GestureBarRules.FREEFORM_CYCLE_POLL_INTERVAL_MS)
            }
            return
        }
        resetStable(pending)
        if (pending.targetForm == GestureBarForm.MINI && form == GestureBarForm.FREEFORM) {
            if (pending.attempts == 0) {
                val targetStable =
                    targetFormStable(pending, signature, now) && now >= pending.notBefore
                if (timeoutAsRequest(token, pending, now, targetStable, "TIMEOUT") {
                        invokeMiniSwitch(pending, target)
                    }
                ) {
                    return
                }
                if (now < pending.notBefore) {
                    resetRequestQuiet(pending)
                    logWaitGap(pending)
                    scheduleCyclePoll(token, GestureBarRules.FREEFORM_CYCLE_POLL_INTERVAL_MS)
                    return
                }
                val busy = animationBusyReason(target)
                if (busy != null) {
                    resetRequestQuiet(pending)
                    logWaitAnim(pending, "REQ", busy)
                    logWaitSettle(pending)
                    scheduleCyclePoll(token, GestureBarRules.FREEFORM_CYCLE_POLL_INTERVAL_MS)
                    return
                }
                if (pending.requestQuietSignature != signature) {
                    pending.requestQuietSignature = signature
                    pending.requestQuietCount = 0
                }
                pending.requestQuietCount++
                if (GestureBarRules.freeformCycleRequestReady(
                        now,
                        pending.notBefore,
                        pending.requestQuietCount,
                    )
                ) {
                    if (!invokeMiniSwitch(pending, target)) {
                        failCycle(pending, "SWITCH_API")
                        return
                    }
                }
                scheduleCyclePoll(token, GestureBarRules.FREEFORM_CYCLE_POLL_INTERVAL_MS)
                return
            }
            // 已发出一次 switchState：只等系统动画自然结束（场景移除/标志清零/形态变化），
            // 不重复请求，避免迷你窗闪一下；超时安全保持当前形态。
            waitOrTimeout(token, pending)
            return
        }
        if (pending.targetForm == GestureBarForm.FREEFORM && form == GestureBarForm.FULLSCREEN) {
            waitOrTimeout(token, pending)
            return
        }
        if (form == GestureBarForm.TRANSITIONING || form == GestureBarForm.UNSUPPORTED) {
            waitOrTimeout(token, pending)
            return
        }
        failCycle(pending, "FORM_" + form.name)
    }

    /**
     * 等待迷你窗收成贴边浮标：以贴边列表 + 系统退出到浮标态（zoomState=4）或窗口隐藏为准。
     *
     * 不能用「失去焦点」单独作为完成判据：手势横条轻击触发的 transient 桌面可能让任务
     * 一开始就不在焦点上；后台挂机也可能保留可见性，因此同时接受 zoomState=4。
     */
    private fun pollDock(token: Long, pending: CyclePending) {
        val now = SystemClock.uptimeMillis()
        val elapsed = now - pending.startedAt
        val tasks = taskReader.tasksOfFocusedDisplay()
        if (tasks == null) {
            waitOrTimeout(token, pending)
            return
        }
        val target =
            tasks.firstOrNull {
                taskReader.taskIdOf(it) == pending.taskId &&
                    taskReader.packageOfTask(it) == pending.packageName &&
                    taskReader.userIdOf(it) == pending.userId
            }
        if (target == null) {
            failCycle(pending, "TASK_GONE")
            return
        }
        val floating = windowActions.isTaskInFloatHandleList(pending.taskId)
        val zoomState = taskReader.flexZoomStateOf(target)
        val visible = taskReader.isTaskVisible(target)
        val focused = taskReader.isTaskFocused(target)
        val docked =
            (floating == true &&
                (zoomState == ColorOsFlexibleWindowState.EXIT_TO_FLOAT || !visible)) ||
                (floating == null &&
                    !visible &&
                    zoomState != ColorOsFlexibleWindowState.MINI &&
                    zoomState != ColorOsFlexibleWindowState.ORDINARY)
        if (docked) {
            // 贴边最小化动画：至少等满最短稳定窗口，再等动画场景移除/转场空闲且
            // 贴边态与 bounds 连续多帧稳定（不要求用户停手/静默）才确认 OK。
            // 忙信号超时但贴边态签名早已稳定时按超时兜底确认完成。
            resetRequestQuiet(pending)
            val signature = taskSignature(target, pending.packageName)
            val targetStable = targetFormStable(pending, signature, now)
            if (now < pending.minCompleteAt) {
                resetStable(pending)
                logWaitSettle(pending)
                if (!timeoutAsCompletion(pending, elapsed, now, targetStable, "DOCKED", "TIMEOUT_docked")) {
                    scheduleCyclePoll(token, GestureBarRules.FREEFORM_CYCLE_POLL_INTERVAL_MS)
                }
                return
            }
            val busy = animationBusyReason(target)
            if (busy != null) {
                resetStable(pending)
                logWaitAnim(pending, "DONE", busy)
                logWaitSettle(pending)
                if (!timeoutAsCompletion(pending, elapsed, now, targetStable, "DOCKED", "TIMEOUT_docked")) {
                    scheduleCyclePoll(token, GestureBarRules.FREEFORM_CYCLE_POLL_INTERVAL_MS)
                }
                return
            }
            if (pending.stableSignature != signature) {
                pending.stableSignature = signature
                pending.stableCount = 0
            }
            pending.stableCount++
            if (GestureBarRules.freeformCycleCompleteReady(
                    now,
                    pending.minCompleteAt,
                    pending.stableCount,
                )
            ) {
                finishCycleSuccess(pending, elapsed)
            } else if (timeoutAsCompletion(
                    pending,
                    elapsed,
                    now,
                    targetStable,
                    "DOCKED_STABLE",
                    "TIMEOUT_docked_stable",
                )
            ) {
                // 超时已由兜底完成或失败复位。
            } else {
                scheduleCyclePoll(token, GestureBarRules.FREEFORM_CYCLE_POLL_INTERVAL_MS)
            }
            return
        }
        resetStable(pending)
        if (pending.attempts > 0 &&
            GestureBarRules.freeformCycleTimedOut(now, pending.startedAt, pending.attempts, pending.lastInvokeAt)
        ) {
            failCycle(
                pending,
                "TIMEOUT_floating" + floating + "_zoom" + zoomState +
                    "_focused" + focused + "_visible" + visible,
            )
            return
        }
        if (pending.attempts == 0) {
            if (now < pending.notBefore) {
                resetRequestQuiet(pending)
                logWaitGap(pending)
                if (GestureBarRules.freeformCycleTimedOut(
                        now,
                        pending.startedAt,
                        pending.attempts,
                        pending.lastInvokeAt,
                    )
                ) {
                    failCycle(pending, "TIMEOUT")
                } else {
                    scheduleCyclePoll(token, GestureBarRules.FREEFORM_CYCLE_POLL_INTERVAL_MS)
                }
                return
            }
            val form = classifyForm(target, pending.packageName, requireFocused = false)
            if (form == GestureBarForm.FULLSCREEN || form == GestureBarForm.FREEFORM) {
                failCycle(pending, "FORM_" + form.name)
                return
            }
            if (form != GestureBarForm.MINI) {
                resetRequestQuiet(pending)
                if (GestureBarRules.freeformCycleTimedOut(
                        now,
                        pending.startedAt,
                        pending.attempts,
                        pending.lastInvokeAt,
                    )
                ) {
                    failCycle(pending, "TIMEOUT")
                } else {
                    scheduleCyclePoll(token, GestureBarRules.FREEFORM_CYCLE_POLL_INTERVAL_MS)
                }
                return
            }
            val signature = taskSignature(target, pending.packageName)
            val targetStable =
                targetFormStable(pending, signature, now) && now >= pending.notBefore
            if (timeoutAsRequest(token, pending, now, targetStable, "TIMEOUT") {
                    invokeMiniDock(pending, target)
                }
            ) {
                return
            }
            val busy = animationBusyReason(target)
            if (busy != null) {
                resetRequestQuiet(pending)
                logWaitAnim(pending, "REQ", busy)
                logWaitSettle(pending)
                scheduleCyclePoll(token, GestureBarRules.FREEFORM_CYCLE_POLL_INTERVAL_MS)
                return
            }
            if (pending.requestQuietSignature != signature) {
                pending.requestQuietSignature = signature
                pending.requestQuietCount = 0
            }
            pending.requestQuietCount++
            if (GestureBarRules.freeformCycleRequestReady(
                    now,
                    pending.notBefore,
                    pending.requestQuietCount,
                )
            ) {
                if (!invokeMiniDock(pending, target)) {
                    failCycle(pending, "API")
                    return
                }
            }
            scheduleCyclePoll(token, GestureBarRules.FREEFORM_CYCLE_POLL_INTERVAL_MS)
            return
        }
        if (floating != true) {
            val form = classifyForm(target, pending.packageName, requireFocused = false)
            if (form == GestureBarForm.FULLSCREEN || form == GestureBarForm.FREEFORM) {
                failCycle(pending, "FORM_" + form.name)
                return
            }
        }
        scheduleCyclePoll(token, GestureBarRules.FREEFORM_CYCLE_POLL_INTERVAL_MS)
    }

    private fun waitOrTimeout(token: Long, pending: CyclePending) {
        val now = SystemClock.uptimeMillis()
        if (GestureBarRules.freeformCycleTimedOut(
                now,
                pending.startedAt,
                pending.attempts,
                pending.lastInvokeAt,
            )
        ) {
            failCycle(pending, "TIMEOUT")
        } else {
            scheduleCyclePoll(token, GestureBarRules.FREEFORM_CYCLE_POLL_INTERVAL_MS)
        }
    }

    /** 一次循环转换确认完成；若有排队的轻击，继续按当前形态推进下一步。 */
    private fun finishCycleSuccess(pending: CyclePending, elapsed: Long) {
        if (cyclePending !== pending) return
        cyclePending = null
        cycleToken++
        cyclePoll?.let(handler::removeCallbacks)
        cyclePoll = null
        ModuleLog.infoRepeatable(
            "GESTURE_BAR_FREEFORM_CYCLE_" + pending.step.logName + "_OK_" +
                pending.packageName + "_task" + pending.taskId + "_ms" + elapsed,
        )
        if (pending.step == FreeformCycleStep.FULL_TO_FREEFORM) {
            logger(Log.INFO, "GESTURE_BAR_TAP_FREEFORM_OK_" + pending.packageName, null)
        }
        lastStepCompletedAt = SystemClock.uptimeMillis()
        if (pending.targetForm == GestureBarForm.DOCKED) {
            if (cycleQueuedTaps > 0) {
                ModuleLog.infoRepeatable(
                    "GESTURE_BAR_FREEFORM_CYCLE_BUSY_DROP_" + pending.packageName +
                        "_task" + pending.taskId + "_n" + cycleQueuedTaps,
                )
                cycleQueuedTaps = 0
            }
            return
        }
        if (cycleQueuedTaps <= 0) return
        cycleQueuedTaps--
        ModuleLog.infoRepeatable(
            "GESTURE_BAR_FREEFORM_CYCLE_QUEUED_RUN_" + pending.packageName +
                "_task" + pending.taskId + "_q" + cycleQueuedTaps,
        )
        val tasks = taskReader.tasksOfFocusedDisplay()
        val focused = tasks?.firstOrNull { taskReader.isTaskFocused(it) && taskReader.isTaskVisible(it) }
        val target = resolveCurrentTask(tasks, focused)
        val packageName = target?.let(taskReader::packageOfTask)
        if (tasks == null ||
            target == null ||
            packageName != pending.packageName ||
            taskReader.userIdOf(target) != pending.userId ||
            (pending.taskId > 0 && taskReader.taskIdOf(target) != pending.taskId)
        ) {
            val dropped = cycleQueuedTaps
            cycleQueuedTaps = 0
            ModuleLog.infoRepeatable(
                "GESTURE_BAR_FREEFORM_CYCLE_ABORT_FOCUS_CHANGED_" + pending.packageName +
                    "_task" + pending.taskId + "_q" + dropped,
            )
            return
        }
        val form = classifyForm(target, packageName, requireFocused = false)
        executeFreeformCycle(
            form = form,
            focused = target,
            packageName = packageName,
            userId = taskReader.userIdOf(target),
            tasks = tasks,
            zoomExcluded = currentSettings().isZoomLaunchExcluded(packageName),
        )
    }

    /** 循环转换失败：记可重复日志并清空排队；不执行其它动作，任务停在当前形态。 */
    private fun failCycle(pending: CyclePending, reason: String) {
        if (cyclePending !== pending) return
        cyclePending = null
        cycleToken++
        cyclePoll?.let(handler::removeCallbacks)
        cyclePoll = null
        val dropped = cycleQueuedTaps
        cycleQueuedTaps = 0
        ModuleLog.infoRepeatable(
            "GESTURE_BAR_FREEFORM_CYCLE_" + pending.step.logName + "_FAILED_" +
                pending.packageName + "_task" + pending.taskId + "_" + reason +
                (if (dropped > 0) "_q" + dropped else ""),
        )
        if (pending.step == FreeformCycleStep.FULL_TO_FREEFORM) {
            logger(Log.WARN, "GESTURE_BAR_TAP_FREEFORM_FAILED_" + pending.packageName, null)
        }
    }

    /** 安全放弃循环转换（焦点切走、任务消失、设置变更）；保持系统当前形态。 */
    private fun abortCycle(reason: String) {
        val pending = cyclePending ?: return
        cyclePending = null
        cycleToken++
        cyclePoll?.let(handler::removeCallbacks)
        cyclePoll = null
        val dropped = cycleQueuedTaps
        cycleQueuedTaps = 0
        ModuleLog.infoRepeatable(
            "GESTURE_BAR_FREEFORM_CYCLE_ABORT_" + reason + "_" +
                pending.packageName + "_task" + pending.taskId +
                (if (dropped > 0) "_q" + dropped else ""),
        )
    }

    /** 贴边浮标：交给贴边收窗执行器先回桌面、转场结束后再收窗。 */
    private fun requestDockAfterHome(packageName: String, taskId: Int, userId: Int) {
        if (taskId <= 0) {
            logger(Log.WARN, "GESTURE_BAR_TAP_DOCK_FAILED_NO_TASK_ID_" + packageName, null)
            return
        }
        debug(
            "GESTURE_BAR_TAP_DOCK_REQUEST_" + packageName + "_task" + taskId + "_u" + userId,
        )
        if (!startHomeThenDock(packageName, taskId, userId)) {
            debug("GESTURE_BAR_TAP_DOCK_NOT_SCHEDULED_" + packageName)
        }
    }
}
