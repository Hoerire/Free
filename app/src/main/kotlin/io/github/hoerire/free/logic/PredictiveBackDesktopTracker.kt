package io.github.hoerire.free.logic

import io.github.hoerire.free.config.ModuleSettingsSnapshot
import kotlin.math.max

/** 桌面返回手势识别命中后交给协调器执行的动作与位置。 */
internal data class PredictiveBackDesktopTrigger(
    val action: String,
    val leftEdge: Boolean,
    val x: Float,
    val y: Float,
)

/**
 * 系统桌面（启动器前台）上的返回手势识别。
 *
 * 应用内由系统先开始返回手势，[PredictiveBackSwipeTracker] 直接收到「开始」事件；
 * 桌面（home）没有返回目标，系统不会开始返回手势，所以这里补上前半段识别：
 *
 * 1. 起手贴近左右屏幕边缘 → Pending；
 * 2. 向内滑动达到起始距离 → Tracking，把当前位置当作手势起点交给共用 tracker；
 * 3. 后续上滑/下拉超过设定距离 → [move] 当帧直接返回动作，由调用方立即做前置校验并执行，
 *    与手势内「越过阈值即触发」的时机一致（不是等到松手才执行）。
 *
 * 全程不抢流、不注入取消：SystemUI 的原生侧滑预览需要继续收到事件，由系统照常维持与收起。
 * 命中后的后续移动与抬手只清理本次流，不会再次返回动作（不重复触发）。
 */
internal class PredictiveBackDesktopTracker {
    private enum class Phase { Idle, Pending, Tracking, Triggered }

    private var phase = Phase.Idle
    private var pendingLeftEdge = true
    private var pendingDownX = 0f
    private var pendingDownY = 0f
    private var firedTrigger: PredictiveBackDesktopTrigger? = null
    private val swipe = PredictiveBackSwipeTracker()

    /** 本次指针流是否已被桌面返回手势接管（等待内滑、跟踪中或已触发）。 */
    val isActive: Boolean
        get() = phase != Phase.Idle

    /** 内滑已达到起始距离、正在跟踪竖向位移（尚未触发动作）。 */
    val isTracking: Boolean
        get() = phase == Phase.Tracking

    /** 已命中动作：动作在命中当帧由调用方执行，其后不重复触发；抬手只清理。 */
    val isTriggered: Boolean
        get() = phase == Phase.Triggered

    /**
     * 本次流已命中的动作（用于诊断与去重）；未命中、已取消或已结束时为空。
     *
     * 动作已在 [move] 返回它的当帧交给调用方执行，抬手（[end]）时不要再次执行。
     */
    val trigger: PredictiveBackDesktopTrigger?
        get() = if (phase == Phase.Triggered) firedTrigger else null

    /** 当前手势发起的边缘：true 为左边缘。 */
    val leftEdge: Boolean
        get() = pendingLeftEdge

    /** 最近一次跟踪采样的竖向位移（负数=上滑，正数=下拉），供诊断与视觉反馈使用。 */
    var lastDelta: Float = 0f
        private set

    /** 起手落在边缘区：开始等待向内滑动；后续 move 才决定是否真的成为返回手势。 */
    fun begin(x: Float, y: Float, leftEdge: Boolean) {
        reset()
        phase = Phase.Pending
        pendingLeftEdge = leftEdge
        pendingDownX = x
        pendingDownY = y
    }

    /**
     * 处理一次移动：返回非空表示此刻命中动作，调用方应在当帧做前置校验并立即执行，
     * 同时继续放行事件（不抢流、不注入取消）；已触发后的后续移动返回 null，
     * 由 [isTriggered] / [trigger] 判断当前状态，不会重复触发。
     */
    fun move(
        x: Float,
        y: Float,
        now: Long,
        snapshot: ModuleSettingsSnapshot,
        density: Float,
    ): PredictiveBackDesktopTrigger? =
        when (phase) {
            Phase.Idle, Phase.Triggered -> null
            Phase.Pending -> {
                val inward = if (pendingLeftEdge) x - pendingDownX else pendingDownX - x
                if (inward >= activationDistancePx(density)) {
                    phase = Phase.Tracking
                    swipe.start(x, y, now, pendingLeftEdge, arm = true)
                }
                null
            }
            Phase.Tracking -> {
                val threshold =
                    snapshot.predictiveBackSwipeDistanceDpEffective * density
                val step =
                    swipe.move(
                        x = x,
                        y = y,
                        now = now,
                        mode = snapshot.predictiveBackMode,
                        thresholdPx = threshold,
                        density = density,
                    )
                lastDelta = step.delta
                val action = step.action
                if (action == null) {
                    null
                } else {
                    swipe.disarm()
                    phase = Phase.Triggered
                    val trigger = PredictiveBackDesktopTrigger(action, pendingLeftEdge, x, y)
                    firedTrigger = trigger
                    trigger
                }
            }
        }

    /**
     * 抬手/取消：返回 true 表示本次流已命中过动作。
     *
     * 动作已在命中当帧执行，这里只清理状态（不再执行一遍）；调用后 [trigger] 一并清空。
     */
    fun end(): Boolean {
        val consumed = phase == Phase.Triggered
        reset()
        return consumed
    }

    /** 多指按下 / 设置关闭 / 资格失效 / 前置校验拒绝：本次不再继续；已执行的动作不回滚。 */
    fun cancel() {
        reset()
    }

    fun reset() {
        phase = Phase.Idle
        swipe.reset()
        lastDelta = 0f
        pendingDownX = 0f
        pendingDownY = 0f
        firedTrigger = null
    }

    private fun activationDistancePx(density: Float): Float =
        max(MIN_ACTIVATE_DP * density, 1f)

    companion object {
        /** 边缘区宽度（dp）：起手落点在这个范围内才算候选。 */
        const val EDGE_ZONE_DP = 28f

        /** 边缘内滑的最小距离（dp）：达到后视为系统返回手势已经开始。 */
        const val MIN_ACTIVATE_DP = 16f
    }
}
