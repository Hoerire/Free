package io.github.hoerire.free.window

import android.view.RoundedCorner
import android.view.WindowInsets

/**
 * 浮层对系统让位的换算：菜单与面板各用一套口径。
 *
 * 菜单属于底角手势本身，系统手势保留区与屏幕圆角不是它的绘制边距，只避让实际的系统栏、缺口和键盘，
 * 正常竖屏下圆心落在物理侧边与导航栏顶边。面板是整页内容，还要避开系统手势保留区与屏幕圆角。
 */
internal object CornerRadialInsets {
    /** 菜单的让位；[source] 为空（窗口还没有任何 inset）时不让位。 */
    fun radial(source: WindowInsets?): OverlaySafeInsets {
        val insets =
            source?.getInsets(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime(),
            ) ?: return OverlaySafeInsets()
        return OverlaySafeInsets(
            left = insets.left.toFloat(),
            top = insets.top.toFloat(),
            right = insets.right.toFloat(),
            bottom = insets.bottom.toFloat(),
        )
    }

    /** 面板的让位：在菜单的让位之外加上系统手势保留区与屏幕圆角。 */
    fun panel(source: WindowInsets?): OverlaySafeInsets {
        val drawingInsets =
            source?.getInsets(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime(),
            ) ?: return OverlaySafeInsets()
        val gestureInsets =
            source.getInsets(
                WindowInsets.Type.systemGestures() or WindowInsets.Type.mandatorySystemGestures(),
            )
        fun radiusAt(position: Int): Int = source.getRoundedCorner(position)?.radius ?: 0
        val left = maxOf(drawingInsets.left, gestureInsets.left).toFloat()
        val top =
            maxOf(
                drawingInsets.top,
                gestureInsets.top,
                radiusAt(RoundedCorner.POSITION_TOP_LEFT),
                radiusAt(RoundedCorner.POSITION_TOP_RIGHT),
            ).toFloat()
        val right = maxOf(drawingInsets.right, gestureInsets.right).toFloat()
        val bottom =
            maxOf(
                drawingInsets.bottom,
                gestureInsets.bottom,
                radiusAt(RoundedCorner.POSITION_BOTTOM_LEFT),
                radiusAt(RoundedCorner.POSITION_BOTTOM_RIGHT),
            ).toFloat()
        return OverlaySafeInsets(left = left, top = top, right = right, bottom = bottom)
    }
}
