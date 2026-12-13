package io.github.hoerire.free.window

/** 全部应用面板的摆放：横向贴着触发侧，纵向按机型姿态（竖屏/大竖屏/横屏/半折叠）给不同锚点。 */
internal object AllAppsPanelGeometry {
    enum class Mode { Portrait, LargePortrait, Landscape, Tabletop }
    data class Bounds(val left: Int, val top: Int, val width: Int, val height: Int)
    data class Dimensions(
        val maxWidth: Int,
        val maxHeight: Int,
        val portraitHeight: Int,
        val minMargin: Int,
        val maxMargin: Int,
        val gap: Int,
    )

    fun calculate(
        width: Int,
        height: Int,
        dimensions: Dimensions,
        mode: Mode,
        leftSide: Boolean,
        insetLeft: Int = 0,
        insetTop: Int = 0,
        insetRight: Int = 0,
        insetBottom: Int = 0,
    ): Bounds {
        val usableWidth = atLeastOne(width - insetLeft - insetRight)
        val usableHeight = atLeastOne(height - insetTop - insetBottom)
        val panelWidth = atLeastOne(minOf(usableWidth, dimensions.maxWidth, width - 2 * dimensions.minMargin))
        val anchorTop = anchorTop(dimensions, mode, height)
        val anchoredHeight = anchoredHeight(dimensions, mode, height, anchorTop)
        val top = anchorTop.coerceIn(insetTop, maxOf(insetTop, height - insetBottom - 1))
        // 先用「屏幕剩余高度」和「安全区可用高度」双重收口，再兜底到 1，避免负值传到窗口层。
        val panelHeight = atLeastOne(
            minOf(anchoredHeight, usableHeight, height - insetBottom - top),
        )
        val desiredLeft = if (leftSide) dimensions.gap else width - dimensions.gap - panelWidth
        val left = desiredLeft.coerceIn(insetLeft, maxOf(insetLeft, width - insetRight - panelWidth))
        return Bounds(left, top, panelWidth, panelHeight)
    }

    private fun anchorTop(dimensions: Dimensions, mode: Mode, height: Int): Int {
        val raw = when (mode) {
            Mode.Portrait -> (height - minOf(dimensions.maxHeight, dimensions.portraitHeight)) / 2
            Mode.LargePortrait -> dimensions.maxMargin
            Mode.Landscape -> dimensions.minMargin
            Mode.Tabletop -> height / 2 + dimensions.minMargin
        }
        return if (raw < 0) 0 else raw
    }

    private fun anchoredHeight(dimensions: Dimensions, mode: Mode, height: Int, top: Int): Int =
        when (mode) {
            Mode.Portrait -> minOf(dimensions.maxHeight, dimensions.portraitHeight)
            Mode.LargePortrait -> minOf(dimensions.maxHeight, height - 2 * dimensions.maxMargin)
            else -> height - top - dimensions.minMargin
        }

    private fun atLeastOne(value: Int): Int = if (value > 0) value else 1
}
