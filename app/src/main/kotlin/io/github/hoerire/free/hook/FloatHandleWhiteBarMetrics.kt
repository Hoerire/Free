package io.github.hoerire.free.hook

import android.content.res.Resources
import io.github.hoerire.free.logic.FloatHandleBarGeometry
import io.github.hoerire.free.logic.FloatHandleWhiteBarGeometry

/**
 * 贴边白条在当前显示密度下的像素尺寸与收起位置。
 *
 * 显示参数每次读取时现取：在安装期固化，显示大小或分辨率变更后白条宽度与距边距离会偏移。
 * 白条宽度与距边距离的 dp 值以及收起位置的计算见 [FloatHandleBarGeometry]。
 */
internal class FloatHandleWhiteBarMetrics {
    private val density: Float get() = Resources.getSystem().displayMetrics.density

    /** 白条宽度（px）。 */
    val barWidthPx: Int get() = FloatHandleBarGeometry.barWidthPx(density)

    /** 白条到屏幕边缘的距离（px）。 */
    val edgePx: Int get() = FloatHandleBarGeometry.edgePx(density)

    /** 白条胶囊的圆角半径（px）。 */
    val cornerRadiusPx: Float get() = FloatHandleWhiteBarGeometry.cornerRadiusPx(barWidthPx)

    /**
     * 收起位置的 x（px）：白条距边 8dp，不沿用系统紧贴屏幕边缘的半隐藏位置。
     *
     * @param side 停靠侧：0 = 左侧，其余 = 右侧。
     * @param screenWidthPx 收起位置所用的屏幕宽度（px）。
     */
    fun restX(side: Int, screenWidthPx: Int): Int =
        FloatHandleBarGeometry.x(side, screenWidthPx, barWidthPx, edgePx)

    /** 收起位置的 x（px），用作容器的 translationX。 */
    fun restTranslationX(side: Int, screenWidthPx: Int): Float = restX(side, screenWidthPx).toFloat()
}
