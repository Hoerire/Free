package io.github.hoerire.free.logic

/**
 * 桌面「上下滑动」打开「更多」面板的手势识别。
 *
 * 语义沿用旧版实现：单指在桌面上先快速上滑一段，再折返下滑一段，整段在
 * [FAST_MS] 内完成即命中；命中后由调用方在当帧执行动作并抢流，后续移动与抬手
 * 不再重复触发（[isTriggered] 保持到 [end]）。
 *
 * 纯状态机，不依赖 Android 的 MotionEvent，方便单测；坐标使用 rawY（屏幕坐标）。
 */
internal class DesktopSwipePanelTracker {
    private enum class Phase { Idle, WaitingUp, WaitingDown, Triggered }

    private var phase = Phase.Idle
    private var downY = 0f
    private var peakY = 0f
    private var startedAt = 0L

    /** 正在跟踪一段上滑/折返手势（尚未命中）。 */
    val isTracking: Boolean
        get() = phase == Phase.WaitingUp || phase == Phase.WaitingDown

    /** 本次流已命中：调用方应保持抢流直到抬手/取消，但不再重复执行动作。 */
    val isTriggered: Boolean
        get() = phase == Phase.Triggered

    /** 按下：从 [y] 开始跟踪，[now] 为本次手势起点时间。 */
    fun begin(y: Float, now: Long) {
        reset()
        phase = Phase.WaitingUp
        downY = y
        peakY = y
        startedAt = now
    }

    /**
     * 处理一次移动。
     *
     * 返回 true 表示本帧命中（上滑已满足且自最高点折返下滑够长），调用方应在当帧
     * 校验门禁并执行动作；命中后的后续移动返回 false，由 [isTriggered] 判断状态。
     * 超时（超过 [FAST_MS]）会放弃本次跟踪并回到 Idle。
     */
    fun move(y: Float, now: Long, density: Float): Boolean {
        if (phase != Phase.WaitingUp && phase != Phase.WaitingDown) return false
        if (now - startedAt > FAST_MS) {
            reset()
            return false
        }
        val unit = density.takeIf { it.isFinite() && it > 0f } ?: 1f
        if (y < peakY) peakY = y
        return when (phase) {
            Phase.WaitingUp -> {
                if (downY - y >= UP_DP * unit) phase = Phase.WaitingDown
                false
            }
            Phase.WaitingDown -> {
                if (y - peakY >= DOWN_DP * unit) {
                    phase = Phase.Triggered
                    true
                } else {
                    false
                }
            }
            else -> false
        }
    }

    /** 抬手/取消：返回 true 表示本次流已命中过动作；调用后状态清空（不重复触发）。 */
    fun end(): Boolean {
        val consumed = phase == Phase.Triggered
        reset()
        return consumed
    }

    /** 多指按下 / 门禁拒绝 / 设置关闭：放弃本次流，已执行的动作不回滚。 */
    fun cancel() {
        reset()
    }

    fun reset() {
        phase = Phase.Idle
        downY = 0f
        peakY = 0f
        startedAt = 0L
    }

    companion object {
        /** 上滑段最小行程（dp），与旧版实现一致。 */
        const val UP_DP = 24f

        /** 折返下滑段最小行程（dp），与旧版实现一致。 */
        const val DOWN_DP = 24f

        /** 整段手势必须在这个时间内完成（毫秒），与旧版实现一致。 */
        const val FAST_MS = 700L
    }
}
