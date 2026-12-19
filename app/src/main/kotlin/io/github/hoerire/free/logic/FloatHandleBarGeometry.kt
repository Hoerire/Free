package io.github.hoerire.free.logic

import kotlin.math.max
import kotlin.math.roundToInt

/**
 * 贴边白条的几何：只做纯数值换算，方便在 JVM 单测里覆盖横竖屏与左右两侧。
 *
 * 白条替代的是系统贴边浮标**收成半隐藏态**的外观。宽度与距边距离都是固定 dp：
 * 4dp 宽的胶囊、离屏幕边缘 8dp，不随图标尺寸或屏幕方向变化。
 */
object FloatHandleBarGeometry {

    /** 白条宽度（dp）：再宽就不像一条线了。 */
    const val WIDTH_DP = 4f

    /** 白条到屏幕边缘的距离（dp）。 */
    const val EDGE_DP = 8f

    /** 4dp 在指定密度下的像素宽度，至少 1px，避免低密度下被取整成 0。 */
    fun barWidthPx(density: Float): Int = max(1, (WIDTH_DP * density).roundToInt())

    /** 8dp 在指定密度下的像素距离；密度非法时退回 8px。 */
    fun edgePx(density: Float): Int =
        max(0, (EDGE_DP * (if (density > 0f) density else 1f)).roundToInt())

    /**
     * 白条容器的 translationX。
     *
     * @param side 0 = 左侧停靠，其它值 = 右侧停靠（系统只用 0/1）。
     * @param screenWidthPx 当前屏幕宽度（px）。
     */
    fun x(side: Int, screenWidthPx: Int, barWidthPx: Int, edgePx: Int): Int =
        if (side == 0) {
            edgePx
        } else {
            screenWidthPx - edgePx - barWidthPx
        }
}
