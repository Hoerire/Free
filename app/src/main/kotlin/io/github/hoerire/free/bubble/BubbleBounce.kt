package io.github.hoerire.free.bubble

/**
 * 「落地回弹」的形变曲线。
 *
 * 主气泡与展开后的堆叠行共用同一条曲线：同一进度下的位移、横向/纵向形变完全一致，
 * 展开列表中的每个气泡跳动时才与屏幕上的气泡同步。
 */
internal object BubbleBounce {
    /** 一帧的形变：[translationY] 为像素位移，[scaleX]/[scaleY] 为整体缩放。 */
    data class Frame(val translationY: Float, val scaleX: Float, val scaleY: Float)

    /**
     * @param progress 0–1 的一个回弹周期
     * @param amplitude 1 = 完整幅度，0.68 = 落地后的余震
     * @param pxPerDp 1dp 对应多少像素（已含气泡缩放），位移按它换算
     */
    fun frame(progress: Float, amplitude: Float, pxPerDp: Float): Frame {
        if (progress < RISE_END) {
            val local = smooth(progress / RISE_END)
            return Frame(
                lerp(0f, 0.8f * pxPerDp * amplitude, local),
                lerp(1f, deform(1.035f, amplitude), local),
                lerp(1f, deform(0.965f, amplitude), local),
            )
        }
        if (progress < LIFT_END) {
            val local = smooth((progress - RISE_END) / (LIFT_END - RISE_END))
            return Frame(
                lerp(0.8f * pxPerDp * amplitude, -4f * pxPerDp * amplitude, local),
                lerp(deform(1.035f, amplitude), deform(0.975f, amplitude), local),
                lerp(deform(0.965f, amplitude), deform(1.04f, amplitude), local),
            )
        }
        if (progress < FALL_END) {
            val local = smooth((progress - LIFT_END) / (FALL_END - LIFT_END))
            return Frame(
                lerp(-4f * pxPerDp * amplitude, 2f * pxPerDp * amplitude, local),
                lerp(deform(0.975f, amplitude), deform(1.075f, amplitude), local),
                lerp(deform(1.04f, amplitude), deform(0.92f, amplitude), local),
            )
        }
        if (progress < SETTLE_END) {
            val local = smooth((progress - FALL_END) / (SETTLE_END - FALL_END))
            return Frame(
                lerp(2f * pxPerDp * amplitude, -0.8f * pxPerDp * amplitude, local),
                lerp(deform(1.075f, amplitude), deform(0.99f, amplitude), local),
                lerp(deform(0.92f, amplitude), deform(1.015f, amplitude), local),
            )
        }
        val local = smooth((progress - SETTLE_END) / (1f - SETTLE_END))
        return Frame(
            lerp(-0.8f * pxPerDp * amplitude, 0f, local),
            lerp(deform(0.99f, amplitude), 1f, local),
            lerp(deform(1.015f, amplitude), 1f, local),
        )
    }

    /** 一个回弹周期的五个相位分界：起身、抬起、落下、回弹、静止。 */
    private const val RISE_END = 0.16f
    private const val LIFT_END = 0.46f
    private const val FALL_END = 0.72f
    private const val SETTLE_END = 0.88f

    private fun deform(target: Float, amplitude: Float): Float =
        1f + (target - 1f) * amplitude

    private fun lerp(start: Float, end: Float, progress: Float): Float =
        start + (end - start) * progress

    private fun smooth(progress: Float): Float {
        val value = if (progress < 0f) 0f else if (progress > 1f) 1f else progress
        return value * value * (3f - 2f * value)
    }
}
