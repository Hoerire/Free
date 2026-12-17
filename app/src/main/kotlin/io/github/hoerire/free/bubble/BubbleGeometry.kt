package io.github.hoerire.free.bubble

/**
 * 气泡的静态几何基准（dp）。
 *
 * 主气泡、展开列表与角标都按这一套比例绘制：任何尺寸下只按同一个半径比例缩放，
 * 展开后的每一颗才会和屏幕上的那一颗一模一样。
 */
internal object BubbleGeometry {
    /** 未缩放的设计窗口边长。 */
    const val VIEW_DP = 92f

    /** 玻璃核心半径。 */
    const val CORE_RADIUS_DP = 29f

    /** 通知图标半径（再乘「图标大小」设置）。 */
    const val ICON_RADIUS_DP = 20f

    /** 应用角标边长（再乘「角标大小」设置）。 */
    const val BADGE_BASE_DP = 16f

    /** 角标圆心相对气泡中心的偏移：落在玻璃圆边缘上，一半露在外面。 */
    const val BADGE_CENTER_X_DP = 13.5f
    const val BADGE_CENTER_Y_DP = 14.5f

    /** 气泡窗口圆形触摸区的点按余量。 */
    const val TOUCH_SLOP_DP = 8f

    /** 拖动松手时距离边缘多少 dp 以内自动吸附贴边。 */
    const val DOCK_SNAP_DP = 52f

    /**
     * 气泡窗口边长（像素）。
     *
     * 绘制在 92dp 设计空间里完成，再按气泡缩放统一缩放；窗口必须同步缩放，
     * 气泡圆心才会落在窗口中心。若窗口固定 92dp，缩放小于 100% 时圆心会偏向
     * 左上角，贴边到「窗口一半」就会把气泡藏掉 2/3 而不是一半。
     */
    fun windowSizePx(designSizePx: Int, scale: Float): Int {
        val safeScale = if (scale > 0f) scale else 1f
        return Math.round(designSizePx * safeScale)
    }

    /**
     * 贴边时窗口左上角的 x 坐标：窗口中心正好落在屏幕物理边缘，
     * 因此气泡恰好只露出靠屏幕内侧的一半。
     */
    fun dockWindowX(edge: Int, windowSizePx: Int, screenWidthPx: Int): Int =
        when {
            edge < 0 -> -windowSizePx / 2
            edge > 0 -> screenWidthPx - windowSizePx / 2
            else -> 0
        }

    /**
     * 按气泡中心横坐标选择最近的物理边缘：-1 左，1 右。
     *
     * 自动贴边（到点收起/变暗留置）与手动拖动松手吸附都走这一个方向判定。
     */
    fun nearestDockEdge(centerX: Float, screenWidthPx: Int): Int =
        if (centerX < screenWidthPx / 2f) -1 else 1

    /** 拖动松手时若在边缘吸附范围内则返回对应方向，否则返回 null（保持浮动）。 */
    fun releaseDockEdge(
        centerX: Float,
        screenWidthPx: Int,
        snapDistancePx: Float,
    ): Int? =
        when {
            centerX <= snapDistancePx -> -1
            centerX >= screenWidthPx - snapDistancePx -> 1
            else -> null
        }

    /**
     * 贴边后气泡核心露在屏幕内的宽度占整个核心直径的比例。
     *
     * 窗口中心落在屏幕边缘时该值恒为 0.5（与气泡缩放无关）；用于单测校验
     * 自动贴边与手动贴边最终都只隐藏一半。
     */
    fun dockVisibleFraction(
        edge: Int,
        windowSizePx: Int,
        screenWidthPx: Int,
        coreRadiusPx: Float,
    ): Float {
        if (edge == 0 || coreRadiusPx <= 0f) return 1f
        val windowLeft = dockWindowX(edge, windowSizePx, screenWidthPx).toFloat()
        val centerX = windowLeft + windowSizePx / 2f
        val left = Math.max(0f, centerX - coreRadiusPx)
        val right = Math.min(screenWidthPx.toFloat(), centerX + coreRadiusPx)
        return Math.max(0f, right - left) / (coreRadiusPx * 2f)
    }

    /** 气泡圆形触摸区半径（像素）：可见核心半径加固定 8dp 点按余量。 */
    fun touchRadiusPx(windowSizePx: Float, scale: Float): Float {
        if (windowSizePx <= 0f) return 0f
        val safeScale = scale.coerceIn(0.5f, 1.5f)
        val density = windowSizePx / (VIEW_DP * safeScale)
        return density * (CORE_RADIUS_DP * safeScale + TOUCH_SLOP_DP)
    }
}
