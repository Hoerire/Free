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
        /**
         * 宿主没有 all_app_panel_height_small_portrait（ColorOS 15）时，竖屏高度按
         * min(maxHeight, 屏幕高度 * ratio) 计算；宿主直接给出 portraitHeight 时为 null。
         */
        val portraitHeightRatio: Float? = null,
    )

    /**
     * 宿主「全部」视图自身就是一个全屏覆盖容器时（ColorOS 15 的 AllAppPanelView），
     * 它会在内部按全屏坐标摆放真正的卡片子视图。这里记录测量得到的内层卡片矩形，
     * 用来让模块卡片与内层卡片逐像素对齐，而不是把全屏容器直接塞进卡片。
     */
    data class HostPanel(
        val hostWidth: Int,
        val hostHeight: Int,
        val offsetLeft: Int,
        val offsetTop: Int,
        val panelWidth: Int,
        val panelHeight: Int,
        val panelTop: Int,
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
        val anchoredHeight = anchoredHeight(dimensions, mode, height)
        val top = anchorTop.coerceIn(insetTop, maxOf(insetTop, height - insetBottom - 1))
        // 先用「屏幕剩余高度」和「安全区可用高度」双重收口，再兜底到 1，避免负值传到窗口层。
        val panelHeight = atLeastOne(
            minOf(anchoredHeight, usableHeight, height - insetBottom - top),
        )
        val desiredLeft = if (leftSide) dimensions.gap else width - dimensions.gap - panelWidth
        val left = desiredLeft.coerceIn(insetLeft, maxOf(insetLeft, width - insetRight - panelWidth))
        return Bounds(left, top, panelWidth, panelHeight)
    }

    /**
     * 全屏覆盖容器（ColorOS 15）的卡片摆放：尺寸必须与宿主内层卡片完全一致，
     * 否则嵌套的全屏容器会按自己的全屏坐标绘制，造成偏移/裁切；位置沿用模块的
     * 触发侧与安全区约束，纵向用宿主算出的 panelTop（已在屏幕内垂直居中）。
     */
    fun placeHostPanel(
        host: HostPanel,
        screenWidth: Int,
        screenHeight: Int,
        gap: Int,
        leftSide: Boolean,
        insetLeft: Int = 0,
        insetTop: Int = 0,
        insetRight: Int = 0,
        insetBottom: Int = 0,
    ): Bounds {
        val width = atLeastOne(host.panelWidth)
        val height = atLeastOne(host.panelHeight)
        val maxLeft = maxOf(0, screenWidth - width)
        val minLeft = minOf(maxOf(0, insetLeft), maxLeft)
        val safeMaxLeft = maxOf(0, screenWidth - maxOf(0, insetRight) - width)
        val upperLeft = if (safeMaxLeft >= minLeft) safeMaxLeft else maxLeft
        val desiredLeft = if (leftSide) gap else screenWidth - gap - width
        val left = desiredLeft.coerceIn(minLeft, maxOf(minLeft, minOf(maxLeft, upperLeft)))
        val maxTop = maxOf(0, screenHeight - maxOf(0, insetBottom) - height)
        val minTop = minOf(maxOf(0, insetTop), maxTop)
        val desiredTop = if (host.panelTop < 0) 0 else host.panelTop
        val top = desiredTop.coerceIn(minTop, maxTop)
        return Bounds(left, top, width, height)
    }

    private fun anchorTop(dimensions: Dimensions, mode: Mode, height: Int): Int {
        val raw = when (mode) {
            Mode.Portrait -> (height - portraitHeight(dimensions, height)) / 2
            Mode.LargePortrait -> dimensions.maxMargin
            Mode.Landscape -> dimensions.minMargin
            Mode.Tabletop -> height / 2 + dimensions.minMargin
        }
        return if (raw < 0) 0 else raw
    }

    private fun anchoredHeight(dimensions: Dimensions, mode: Mode, height: Int): Int =
        when (mode) {
            Mode.Portrait -> portraitHeight(dimensions, height)
            Mode.LargePortrait -> minOf(dimensions.maxHeight, height - 2 * dimensions.maxMargin)
            else -> height - anchorTop(dimensions, mode, height) - dimensions.minMargin
        }

    private fun portraitHeight(dimensions: Dimensions, height: Int): Int {
        val ratio = dimensions.portraitHeightRatio
        val desired = if (ratio != null && ratio.isFinite() && ratio > 0f) {
            minOf(dimensions.maxHeight, (height * ratio).toInt())
        } else {
            minOf(dimensions.maxHeight, dimensions.portraitHeight)
        }
        return atLeastOne(desired)
    }

    private fun atLeastOne(value: Int): Int = if (value > 0) value else 1
}
