package io.github.hoerire.free.logic

/** 抬手时按位移识别出的甩动。 */
internal sealed interface BubbleSurfaceSwipe {
    /** 横向甩动：吸附到 [edge] 一侧，-1 为左，1 为右。 */
    data class ToEdge(val edge: Int) : BubbleSurfaceSwipe

    /** 纵向甩动：[up] 为 true 表示上滑。 */
    data class Vertical(val up: Boolean) : BubbleSurfaceSwipe
}

/**
 * 气泡触摸手势的分类：何时开始拖动、长按后的上滑是否展开、抬手属于甩动还是普通拖动。
 *
 * 只做阈值判定，不读取事件与窗口状态；位移以像素传入，dp 阈值按密度换算。
 */
internal object BubbleSurfaceGestureRules {
    /** 长按判定延时（毫秒）。 */
    const val LONG_PRESS_DELAY_MS = 450L

    /** 长按后转为展开排队所需的上滑位移（dp）。 */
    const val EXPAND_SWIPE_DP = 22f

    /** 展开上滑的纵向占比：纵向位移须超过横向位移的该倍数。 */
    private const val EXPAND_VERTICAL_RATIO = 1.15f

    /** 快速甩动判定：从按下到抬手的最大时长（毫秒）。 */
    const val FLICK_MAX_MS = 220L

    /** 快速甩动判定：纵向位移至少这么多 dp 才算甩动，而不是拖动。 */
    const val FLICK_MIN_DP = 80f

    /** 快速甩动的纵向占比：纵向位移须超过横向位移的该倍数。 */
    private const val FLICK_VERTICAL_RATIO = 1.25f

    /** 快速下甩收起：最短下滑行程与最低纵向速度（dp/秒），两者同时满足才收起。 */
    const val QUICK_DISMISS_MIN_DP = 40f
    const val QUICK_DISMISS_MIN_VELOCITY = 450f

    /** 下甩方向的宽容量：相比刻意的上甩与横甩更宽松，斜向甩动同样生效。 */
    const val QUICK_DISMISS_VERTICAL_RATIO = 1.15f

    /** 未拖动时抬手，位移任一方向超过该值（dp）才按甩动处理。 */
    const val SWIPE_THRESHOLD_DP = 38f

    /** 位移是否超过系统触摸阈值：超过即开始拖动。 */
    fun isDragStart(distanceX: Float, distanceY: Float, touchSlopPx: Int): Boolean =
        distanceX * distanceX + distanceY * distanceY > touchSlopPx * touchSlopPx

    /** 按下点是否落在气泡的圆形触摸区内；[touchRadiusPx] 为核心半径加点按余量。 */
    fun isInsideTouchRadius(dx: Float, dy: Float, touchRadiusPx: Float): Boolean =
        dx * dx + dy * dy <= touchRadiusPx * touchRadiusPx

    /** 长按成立后继续上滑：纵向位移超过阈值且明显偏纵向。 */
    fun isExpandSwipe(
        longPressHandled: Boolean,
        dragging: Boolean,
        distanceX: Float,
        distanceY: Float,
        density: Float,
    ): Boolean =
        longPressHandled && !dragging &&
            distanceY < -dpToPx(EXPAND_SWIPE_DP, density) &&
            Math.abs(distanceY) > Math.abs(distanceX) * EXPAND_VERTICAL_RATIO

    /**
     * 拖动抬手是否属于甩动。
     *
     * 属于甩动的有两种：时长、纵向距离与方向都满足阈值的快速纵向甩动；速度快但纵向位移不足
     * 快速甩动阈值的下甩。后者单设速度判据，仍要求明显向下且有一定行程。
     * 只有甩动才恢复拖动前的位置并派发上甩展开或下甩收起；普通拖动（包括慢速下拉）按落点收尾，不会误关气泡。
     */
    fun isReleaseSwipe(
        elapsedMs: Long,
        distanceX: Float,
        distanceY: Float,
        velocityY: Float,
        density: Float,
    ): Boolean =
        isFlick(elapsedMs, distanceX, distanceY, density) ||
            isQuickDown(distanceX, distanceY, velocityY, density)

    private fun isFlick(elapsedMs: Long, distanceX: Float, distanceY: Float, density: Float): Boolean =
        elapsedMs <= FLICK_MAX_MS &&
            Math.abs(distanceY) > dpToPx(FLICK_MIN_DP, density) &&
            Math.abs(distanceY) > Math.abs(distanceX) * FLICK_VERTICAL_RATIO

    private fun isQuickDown(
        distanceX: Float,
        distanceY: Float,
        velocityY: Float,
        density: Float,
    ): Boolean =
        distanceY > dpToPx(QUICK_DISMISS_MIN_DP, density) &&
            Math.abs(distanceY) > Math.abs(distanceX) * QUICK_DISMISS_VERTICAL_RATIO &&
            velocityY >= dpToPx(QUICK_DISMISS_MIN_VELOCITY, density).toFloat()

    /** 未拖动时抬手的甩动方向；两个方向的位移都不足 [SWIPE_THRESHOLD_DP] 时返回 null。 */
    fun swipeOf(distanceX: Float, distanceY: Float, density: Float): BubbleSurfaceSwipe? {
        val threshold = dpToPx(SWIPE_THRESHOLD_DP, density).toFloat()
        if (Math.abs(distanceX) < threshold && Math.abs(distanceY) < threshold) return null
        if (Math.abs(distanceX) > Math.abs(distanceY)) {
            return BubbleSurfaceSwipe.ToEdge(if (distanceX < 0f) -1 else 1)
        }
        return BubbleSurfaceSwipe.Vertical(up = distanceY < 0f)
    }

    private fun dpToPx(dp: Float, density: Float): Int = BubbleSurfaceGeometry.dpToPx(dp, density)
}
