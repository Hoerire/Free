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
}
