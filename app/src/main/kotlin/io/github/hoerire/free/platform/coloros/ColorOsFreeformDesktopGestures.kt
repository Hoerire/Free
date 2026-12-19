package io.github.hoerire.free.platform.coloros

import android.content.Context
import android.os.Handler
import android.util.Log
import android.view.MotionEvent
import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.runtime.ModuleEnvironmentState
import io.github.hoerire.free.logic.DesktopSwipePanelPolicy
import io.github.hoerire.free.logic.DesktopSwipePanelTracker
import io.github.hoerire.free.logic.PredictiveBackDesktopTracker
import io.github.hoerire.free.logic.PredictiveBackDesktopTrigger
/**
 * 桌面手势识别：桌面前台时的返回手势（「返回手势 → 桌面支持」）与「上下滑动」打开「更多」面板。
 *
 * 两条识别都只在 system_server 的输入监视器线程上运行，全程只观察、不抢流；
 * 是否抢流由监视线程上的事件分发（ColorOsFreeformMonitorDispatch）按返回值决定。
 * 起手门禁在 logic/（DesktopSwipePanelPolicy），动作执行前的校验与执行交给「更多」面板、
 * 形态切换与协调器。
 *
 * @param environment 环境监视器；用来读取前台应用是否为桌面。
 * @param overlayPresent 屏幕上是否已有菜单浮层；已有浮层时不开始跟踪。
 * @param inCornerZone 按下是否落在底角手势的热区内（可外扩 margin 倍）；热区内的流归底角手势。
 * @param releaseCornerStream 这条流归桌面返回手势：通知监视线程上的事件分发放弃它的角区归属。
 * @param performAction 执行返回手势动作：打开「更多」面板或切换焦点应用的形态。
 * @param currentSettings 协调器的设置快照；每次读取都取最新值。
 */
internal class ColorOsFreeformDesktopGestures(
    private val context: Context,
    private val handler: Handler,
    private val environment: ModuleEnvironmentState,
    private val gate: ColorOsFreeformEnvironmentGate,
    private val logger: (priority: Int, code: String, throwable: Throwable?) -> Unit,
    private val debug: (String) -> Unit,
    private val morePanel: ColorOsFreeformMorePanel,
    private val formSwitcher: ColorOsFreeformFormSwitcher,
    private val currentSettings: () -> ModuleSettingsSnapshot,
    private val overlayPresent: () -> Boolean,
    private val inCornerZone: (event: MotionEvent, margin: Float) -> Boolean,
    private val releaseCornerStream: () -> Unit,
    private val performAction: (action: String, sideLeft: Boolean, x: Float, y: Float, requireNoOverlay: Boolean) -> Unit,
) {
    /** 设置快照与协调器共用：每次读取都取最新值。 */
    private val lastSettings: ModuleSettingsSnapshot get() = currentSettings()
    /** 桌面返回手势：只在「返回手势 → 桌面支持」开启且桌面在前台时介入。 */
    internal val desktopBackTracker = PredictiveBackDesktopTracker()

    /** 桌面「上下滑动」打开「更多」面板的识别器（仅 monitor 线程读写）。 */
    internal val desktopSwipeTracker = DesktopSwipePanelTracker()

    /**
     * 当前这条指针流已由桌面返回手势接手（仅 monitor 线程读写）。
     *
     * 与 [PredictiveBackDesktopTracker.isActive] 的区别：即使中途命中被拒、多指取消等
     * 让 tracker 回到 Idle，这条流的后续 MOVE/UP 仍按桌面临界处理，不再进入角区逻辑与抢流。
     */
    internal var desktopBackStream = false

    /**
     * 桌面返回手势（「返回手势 → 桌面支持」）：桌面/启动器前台没有返回目标，系统不会开始
     * 返回手势，所以这里在 system_server 的输入监视器上补上边缘内滑识别，并复用与应用内
     * 相同的方向判定（[PredictiveBackDesktopTracker] / [PredictiveBackSwipeTracker]）。
     *
     * 桌面路径全程只观察、不抢流、不注入取消：SystemUI 的原生侧滑预览需要继续收到事件，
     * 由系统照常维持与收起。手指越过方向/距离阈值的那一帧就做前置校验并立即执行动作
     * （与手势内越过阈值即触发一致）；同一流的后续 MOVE/UP 只维持归属与清理，不会重复执行。
     * ACTION_CANCEL 与多指按下会结束跟踪：未命中的流不再补触发，已执行的动作不回滚。
     */
    internal fun handleDesktopBackSwipe(event: MotionEvent) {
        val settings = lastSettings
        if (!ColorOsPlatform.isColorOs17OrNewer || !settings.predictiveBackDesktopEffective) {
            if (desktopBackTracker.isActive) desktopBackTracker.cancel()
            return
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                desktopBackTracker.cancel()
                if (!canStartDesktopBack(event)) return
                val metrics = context.resources.displayMetrics
                val width = metrics.widthPixels.toFloat()
                val edgeZone = PredictiveBackDesktopTracker.EDGE_ZONE_DP * metrics.density
                val left = event.rawX <= edgeZone
                val right = event.rawX >= width - edgeZone
                if (!left && !right) return
                val leftEdge = if (left && right) event.rawX < width / 2f else left
                // 这条流归桌面返回手势，避免中途被取消后继续按旧角区流复制事件。
                releaseCornerStream()
                desktopBackTracker.begin(event.rawX, event.rawY, leftEdge)
                debug(
                    "DESKTOP_BACK_SWIPE_PENDING_" + (if (leftEdge) "L" else "R") +
                        "_x" + event.rawX.toInt() + "_y" + event.rawY.toInt(),
                )
            }
            MotionEvent.ACTION_MOVE -> {
                if (!desktopBackTracker.isActive) return
                // 已命中并执行过：继续放行给 SystemUI 驱动原生预览，不再重复判定。
                if (desktopBackTracker.isTriggered) return
                val metrics = context.resources.displayMetrics
                val trigger =
                    desktopBackTracker.move(
                        x = event.rawX,
                        y = event.rawY,
                        now = android.os.SystemClock.uptimeMillis(),
                        snapshot = settings,
                        density = metrics.density,
                    )
                if (trigger == null) return
                val isMorePanel =
                    trigger.action == ModulePreferences.ACTION_PREDICTIVE_BACK_MORE_PANEL
                val label = if (isMorePanel) "MORE_PANEL" else "ZOOM"
                debug("DESKTOP_BACK_SWIPE_" + label)
                // 命中当帧先确认动作确实能执行：被环境/前景/目标形态拦下时取消跟踪，
                // 不执行动作；这条流仍归桌面路径，后续继续放行给系统、不再落到底角或抢流。
                val blocked = desktopBackActionBlockReason(trigger.action)
                if (blocked != null) {
                    debug("DESKTOP_BACK_SWIPE_REJECTED_" + label + "_" + blocked)
                    desktopBackTracker.cancel()
                    releaseCornerStream()
                    return
                }
                debug("DESKTOP_BACK_SWIPE_ACCEPT_" + label)
                // 与手势内一致：越过阈值就立刻执行，不再等 ACTION_UP（不等松手）。
                // 不抢流、不注入取消，原生预览由系统照常维持到松手；后续 MOVE/UP 不再触发。
                executeDesktopBackTrigger(trigger)
            }
            MotionEvent.ACTION_UP -> {
                debugDesktopBackNoAction(settings)
                val fired = desktopBackTracker.end()
                if (fired) {
                    // 动作已在命中当帧执行；抬手只结束本次流，绝不再执行一遍。
                    debug("DESKTOP_BACK_SWIPE_UP_AFTER_FIRE")
                } else if (desktopBackStream) {
                    debug("DESKTOP_BACK_SWIPE_UP_NO_ACTION")
                }
            }
            MotionEvent.ACTION_CANCEL -> {
                debugDesktopBackNoAction(settings)
                if (desktopBackTracker.isTriggered) {
                    debug("DESKTOP_BACK_SWIPE_CANCEL_AFTER_FIRE")
                } else if (desktopBackTracker.isActive) {
                    debug("DESKTOP_BACK_SWIPE_CANCEL")
                }
                desktopBackTracker.cancel()
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                // 多指按下：尚未命中则放弃跟踪，避免后续松手误触发；
                // 已命中并执行过则保持已触发状态到抬手，不撤回动作也不重复执行。
                if (!desktopBackTracker.isTriggered) {
                    if (desktopBackTracker.isActive) debug("DESKTOP_BACK_SWIPE_POINTER_CANCEL")
                    desktopBackTracker.cancel()
                }
            }
            else -> Unit
        }
    }

    /**
     * 命中当帧立即执行桌面返回动作（与手势内越过阈值即触发一致）。
     * 执行前重新做一遍前置校验，避免命中与执行之间状态变化导致误动作。
     */
    private fun executeDesktopBackTrigger(trigger: PredictiveBackDesktopTrigger) {
        val isMorePanel =
            trigger.action == ModulePreferences.ACTION_PREDICTIVE_BACK_MORE_PANEL
        val label = if (isMorePanel) "MORE_PANEL" else "ZOOM"
        val blocked = desktopBackActionBlockReason(trigger.action)
        if (blocked != null) {
            debug("DESKTOP_BACK_SWIPE_FIRE_REJECTED_" + label + "_" + blocked)
            return
        }
        debug("DESKTOP_BACK_SWIPE_FIRE_" + label)
        performAction(
            trigger.action,
            trigger.leftEdge,
            trigger.x,
            trigger.y,
            isMorePanel,
        )
    }

    /** 跟踪过但没命中动作：记录方向与当前模式，便于区分原因。 */
    private fun debugDesktopBackNoAction(settings: ModuleSettingsSnapshot) {
        if (!desktopBackTracker.isTracking) return
        // 跟踪过但没命中动作：把方向与当前模式记下来，便于区分"方向未绑定动作"
        // （例如仅下拉方案里的上滑）与"位移不够/角度被拒"。
        val delta = desktopBackTracker.lastDelta
        debug(
            "DESKTOP_BACK_SWIPE_NO_ACTION_" + (if (delta <= 0f) "UP" else "DOWN") +
                "_dy" + delta.toInt() +
                "_mode" + settings.predictiveBackMode.name,
        )
    }

    /** 桌面返回手势命中后，动作真正执行前的前置条件；返回 null 表示可以执行。 */
    private fun desktopBackActionBlockReason(action: String): String? =
        when (action) {
            ModulePreferences.ACTION_PREDICTIVE_BACK_MORE_PANEL ->
                morePanel.morePanelBlockReason(requireNoOverlay = true)
            ModulePreferences.ACTION_PREDICTIVE_BACK_ZOOM -> formSwitcher.zoomToggleBlockReason()
            else -> "UNKNOWN_ACTION"
        }

    /** 桌面返回手势的起手资格：桌面前台 + 手势环境允许 + 单指触屏 + 避开底角热区。 */
    private fun canStartDesktopBack(event: MotionEvent): Boolean {
        val reason = desktopBackStartBlockReason(event)
        if (reason != null) {
            debug("DESKTOP_BACK_SWIPE_START_REJECT_" + reason)
            return false
        }
        return true
    }

    private fun desktopBackStartBlockReason(event: MotionEvent): String? {
        if (overlayPresent()) return "OVERLAY_PRESENT"
        gate.blockReason()?.let { return "ENV_" + it }
        if (environment.foregroundPackageName() !in ColorOsFreeformFormSwitcher.LAUNCHER_PACKAGES) return "NOT_LAUNCHER"
        if (!event.isFromSource(android.view.InputDevice.SOURCE_TOUCHSCREEN)) return "NOT_TOUCHSCREEN"
        if (event.pointerCount != 1 || event.getToolType(0) != MotionEvent.TOOL_TYPE_FINGER) {
            return "NOT_SINGLE_FINGER"
        }
        // 起手落在底角热区里的流仍归底角手势，不参与桌面返回手势。
        if (inCornerZone(event, CORNER_BLOCK_MARGIN)) return "CORNER_ZONE"
        return null
    }

    /**
     * 桌面「上下滑动」：快速上滑再折返下滑 → 打开「更多」面板。
     *
     * 在 system_server 的 InputMonitor 上判定（桌面自己的输入入口收不到真实触摸），
     * 只在桌面前台、单指、整段 ≤ [DesktopSwipePanelTracker.FAST_MS] 且两段都够长时接管；
     * 命中后返回 true，由监视器执行 pilferPointers，桌面收到 CANCEL、不会停在半开抽屉。
     * 优先级：桌面返回手势接手的流由调用方提前放行，不会进入这里；起手在底角热区内的流
     * 整条不参与；命中当帧先校验「更多」面板前置条件，被拦下时不抢流，把指针流还给桌面。
     */
    internal fun handleDesktopVSwipe(event: MotionEvent): Boolean {
        val settings = lastSettings
        if (!settings.desktopSwipePanelEffective) {
            desktopSwipeTracker.reset()
            return false
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                desktopSwipeTracker.reset()
                val reason = desktopSwipeStartBlockReason(event)
                if (reason != null) {
                    debug("DESKTOP_SWIPE_PANEL_START_REJECT_" + reason)
                    return false
                }
                desktopSwipeTracker.begin(event.rawY, android.os.SystemClock.uptimeMillis())
                return false
            }
            MotionEvent.ACTION_MOVE -> {
                // 已命中：持续返回 true 保持抢流直到抬手/取消，不重复执行动作。
                if (desktopSwipeTracker.isTriggered) return true
                if (!desktopSwipeTracker.isTracking) return false
                val density = context.resources.displayMetrics.density
                val triggered =
                    desktopSwipeTracker.move(
                        event.rawY,
                        android.os.SystemClock.uptimeMillis(),
                        density,
                    )
                if (!triggered) return false
                val blocked = morePanel.morePanelBlockReason(requireNoOverlay = true)
                if (blocked != null) {
                    debug("DESKTOP_SWIPE_PANEL_REJECT_" + blocked)
                    desktopSwipeTracker.cancel()
                    return false
                }
                val width = context.resources.displayMetrics.widthPixels
                val leftSide = event.rawX < width / 2f
                logger(Log.INFO, "DESKTOP_SWIPE_PANEL_TRIGGER", null)
                handler.post {
                    morePanel.openMorePanelFromGesture(
                        leftSide,
                        event.rawX,
                        event.rawY,
                        requireNoOverlay = true,
                    )
                }
                return true
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                // 多指按下：未命中则放弃跟踪，避免后续误触发；已命中则维持抢流到抬手。
                if (desktopSwipeTracker.isTriggered) return true
                desktopSwipeTracker.cancel()
                return false
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> return desktopSwipeTracker.end()
            else -> return desktopSwipeTracker.isTriggered
        }
    }

    /** 桌面手势的起手资格：开关 + 环境门禁 + 桌面前台 + 单指触屏 + 避开底角热区。 */
    private fun desktopSwipeStartBlockReason(event: MotionEvent): String? =
        DesktopSwipePanelPolicy.startBlockReason(
            switchActive = lastSettings.desktopSwipePanelEffective,
            overlayPresent = overlayPresent(),
            environmentBlockReason = gate.blockReason(),
            foregroundInLauncher = environment.foregroundPackageName() in ColorOsFreeformFormSwitcher.LAUNCHER_PACKAGES,
            fromTouchscreen = event.isFromSource(android.view.InputDevice.SOURCE_TOUCHSCREEN),
            singleFinger =
                event.pointerCount == 1 &&
                    event.getToolType(0) == MotionEvent.TOOL_TYPE_FINGER,
            inCornerZone = inCornerZone(event, CORNER_BLOCK_MARGIN),
        )

    private companion object {
        /** 桌面手势 / 桌面返回手势的角区禁区倍数：底角热区半径 × 这个值。 */
        const val CORNER_BLOCK_MARGIN = 1.6f
    }
}
