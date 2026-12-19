package io.github.hoerire.free.logic

/**
 * 菜单浮层的几何判定：底部手势区的高度，以及按下位置是否落在菜单区域内。
 */
internal object FreeformOverlayGeometry {
    /** 在系统导航栏高度之上再留的余量（dp），用来盖住系统实际判定的吸附边界。 */
    const val GESTURE_INSET_MARGIN_DP = 4

    /** 读不到系统导航栏高度时的兜底值（dp）。 */
    const val BOTTOM_GESTURE_INSET_DP = 40f

    /**
     * 底部手势区的高度（像素）。
     *
     * 保持挂起的浮层要把这一条让给系统，否则从底部上滑会被窗口拦截。
     * 优先采用系统导航栏高度（手势导航下就是那条手势区），取不到时使用兜底值。
     *
     * @param systemNavigationBarHeightPx 系统的 navigation_bar_height；读不到时传 0。
     */
    fun bottomGestureInsetPx(systemNavigationBarHeightPx: Int, density: Float): Int =
        if (systemNavigationBarHeightPx > 0) {
            systemNavigationBarHeightPx + (GESTURE_INSET_MARGIN_DP * density).toInt()
        } else {
            (BOTTOM_GESTURE_INSET_DP * density).toInt()
        }

    /**
     * 按下位置是否落在菜单区域内。
     *
     * 菜单区域由触摸窗口处理点选与点空白关闭，监视器看到这一区域内的按下时不重复处理。
     * 底部手势区不属于菜单区域：从底部上滑是离开当前界面，挂起的菜单必须随之收起。
     *
     * @param y 按下位置的屏幕 y 坐标。
     * @param gestureInsetPx 底部手势区高度，见 [bottomGestureInsetPx]。
     * @param menuHeightFraction 菜单区域占屏幕高度的比例。
     */
    fun inMenuRegion(
        y: Float,
        displayHeightPx: Float,
        gestureInsetPx: Float,
        menuHeightFraction: Float,
    ): Boolean {
        val menuTop = displayHeightPx - gestureInsetPx - displayHeightPx * menuHeightFraction
        return y >= menuTop && y < displayHeightPx - gestureInsetPx
    }
}
