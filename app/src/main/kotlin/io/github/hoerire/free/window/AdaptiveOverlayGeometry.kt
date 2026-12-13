package io.github.hoerire.free.window

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

internal data class OverlaySafeInsets(
    val left: Float = 0f,
    val top: Float = 0f,
    val right: Float = 0f,
    val bottom: Float = 0f,
)

internal data class OverlayBounds(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    val width: Float
        get() = right - left

    val height: Float
        get() = bottom - top
}

internal data class RadialVisualMetrics(
    val radius: Float,
    val plateDiameter: Float,
    val iconDiameter: Float,
    val selectionEnterRadius: Float,
    val selectionKeepRadius: Float,
    val itemPadding: Float,
    val pixelsPerBaseDp: Float,
)

internal data class PanelVisualMetrics(
    val bounds: OverlayBounds,
    val columns: Int,
    val cellHeight: Float,
    val iconDiameter: Float,
    val labelTextSize: Float,
    val labelTopOffset: Float,
    val contentHorizontalPadding: Float,
    val horizontalTextPadding: Float,
    val topPadding: Float,
    val cornerRadius: Float,
    val maxScroll: Float,
)

internal data class AdaptiveOverlayMetrics(
    val radial: RadialVisualMetrics,
    val panel: PanelVisualMetrics,
)

/**
 * 一次布局要同时喂饱两套完全不同的尺寸规则：
 * 扇形按屏幕比例缩放，面板则跟随系统图标尺度和文字的排版预算。
 * 两者只共享「短边」与底角锚点，所以这里把计算拆成扇、板和公共预算三段。
 */
internal object AdaptiveOverlayGeometry {
    fun calculate(
        width: Float,
        height: Float,
        safeInsets: OverlaySafeInsets,
        systemIconSize: Float,
        density: Float,
        radialItemCount: Int,
        radialHitRangeDp: Float? = null,
        radialIconSizeDp: Float? = null,
        radialRadiusPercent: Int? = null,
        radialInsets: OverlaySafeInsets = safeInsets,
        fontScale: Float,
        panelItemCount: Int,
        anchorOnLeft: Boolean,
    ): AdaptiveOverlayMetrics {
        require(width > 0f && height > 0f)

        val content = contentBox(width, height, safeInsets)
        val shortEdge = min(width, height)
        val plate = plateDiameter(shortEdge, systemIconSize)
        val referenceRadius = panelReferenceRadius(shortEdge, content.height, plate)
        val iconDp = radialIconSizeDp ?: RadialIconGeometry.BASE_ICON_DIAMETER_DP
        val radial =
            RadialIconGeometry.fit(
                width = width,
                height = height,
                density = density,
                safeInsets = radialInsets,
                itemCount = radialItemCount,
                hitRadiusDp = radialHitRangeDp,
                iconSizeDp = iconDp,
                radiusPercent = (radialRadiusPercent ?: 100).toFloat(),
            )
        return AdaptiveOverlayMetrics(
            radial = radial,
            panel =
                panelMetrics(
                    windowWidth = width,
                    windowHeight = height,
                    insets = safeInsets,
                    content = content,
                    plate = plate,
                    referenceRadius = referenceRadius,
                    iconSizeDp = iconDp,
                    fontScale = fontScale,
                    itemCount = panelItemCount,
                    anchorOnLeft = anchorOnLeft,
                ),
        )
    }

    /** 扣掉安全区后的可用区域；窗口比安全区还小时仍留 1px，避免后续预算除出 0。 */
    private data class ContentBox(val width: Float, val height: Float)

    private fun contentBox(width: Float, height: Float, insets: OverlaySafeInsets): ContentBox =
        ContentBox(
            width = max(width - insets.left - insets.right, 1f),
            height = max(height - insets.top - insets.bottom, 1f),
        )

    /** 底角圆的直径：先取系统图标，再夹到短边的一个很窄的区间里，保证大屏上不会夸张。 */
    private fun plateDiameter(shortEdge: Float, systemIconSize: Float): Float {
        val seed = systemIconSize.takeIf { it > 0f } ?: (shortEdge * FALLBACK_ICON_RATIO)
        return (seed * PLATE_TO_ICON_RATIO)
            .coerceIn(shortEdge * PLATE_MIN_SHORT_RATIO, shortEdge * PLATE_MAX_SHORT_RATIO)
    }

    /** 面板宽高的参考半径；至少离底角圆留出「一屏能放下」的距离。 */
    private fun panelReferenceRadius(shortEdge: Float, safeHeight: Float, plate: Float): Float {
        val byWidth = shortEdge * REFERENCE_WIDTH_RATIO
        val byHeight = safeHeight * REFERENCE_HEIGHT_RATIO
        return max(min(byWidth, byHeight), plate * MIN_PLATE_DISTANCE)
    }

    private fun panelMetrics(
        windowWidth: Float,
        windowHeight: Float,
        insets: OverlaySafeInsets,
        content: ContentBox,
        plate: Float,
        referenceRadius: Float,
        iconSizeDp: Float,
        fontScale: Float,
        itemCount: Int,
        anchorOnLeft: Boolean,
    ): PanelVisualMetrics {
        val margin = plate * OUTER_MARGIN_RATIO
        val requestedPadding = plate * CONTENT_PADDING_RATIO
        val labelSize = plate * LABEL_RATIO * fontScale.coerceAtLeast(0.1f)
        val textPadding = labelSize * LABEL_SIDE_PADDING_RATIO
        // 面板图标跟随「图标大小」同比缩放：扇内扇外共用一套尺寸，避免两处图标对不上。
        val iconScale = (iconSizeDp / RadialIconGeometry.BASE_ICON_DIAMETER_DP).coerceIn(0.7f, 1.4f)
        val iconDiameter = plate * PANEL_ICON_RATIO * iconScale
        val cellWidth = max(iconDiameter * ICON_CELL_RATIO, labelSize * LABEL_CELL_RATIO)

        // 宽度预算：屏宽与参考半径谁更紧就用谁，但不能窄到连一格都放不下。
        val availableWidth = max(content.width - margin * 2f, 1f)
        val widthBudget = min(availableWidth, max(cellWidth, referenceRadius * PANEL_WIDTH_RATIO))
        val contentPadding = min(requestedPadding, widthBudget * MAX_CONTENT_PADDING_RATIO)
        val fittingColumns =
            floor((widthBudget - contentPadding * 2f) / cellWidth).toInt().coerceAtLeast(1)
        val columns = min(itemCount.coerceAtLeast(1), fittingColumns)
        // 条目装得下一行时按自然宽度收边，装不下时铺满预算宽度。
        val naturalWidth = cellWidth * columns + contentPadding * 2f
        val panelWidth = if (itemCount > columns) widthBudget else min(widthBudget, naturalWidth)

        val labelGap = labelSize * LABEL_GAP_RATIO
        val labelLine = labelSize * LABEL_LINE_HEIGHT_RATIO
        val rowHeight = max(iconDiameter * ICON_ROW_RATIO, iconDiameter + labelLine + labelGap)
        val verticalPadding = rowHeight * VERTICAL_PADDING_RATIO
        val rows = ceil(itemCount / columns.toFloat()).toInt().coerceAtLeast(1)
        val naturalHeight = rows * rowHeight + verticalPadding * 2f
        val availableHeight = max(content.height - margin * 2f, 1f)
        // 高度预算至少保证一整行可见，剩余部分才交给参考半径。
        val minimumHeight = min(availableHeight, rowHeight + verticalPadding * 2f)
        val heightBudget =
            max(minimumHeight, min(availableHeight, referenceRadius * PANEL_HEIGHT_RATIO))
        val panelHeight = min(naturalHeight, heightBudget)

        val left =
            if (anchorOnLeft) {
                insets.left + margin
            } else {
                windowWidth - insets.right - margin - panelWidth
            }
        val bottom = windowHeight - insets.bottom - margin
        val box = OverlayBounds(left, bottom - panelHeight, left + panelWidth, bottom)
        val corner = min(plate * CORNER_RATIO, min(panelWidth, panelHeight) / 2f)
        return PanelVisualMetrics(
            bounds = box,
            columns = columns,
            cellHeight = rowHeight,
            iconDiameter = iconDiameter,
            labelTextSize = labelSize,
            labelTopOffset = iconDiameter / 2f + labelGap,
            contentHorizontalPadding = contentPadding,
            horizontalTextPadding = textPadding,
            topPadding = verticalPadding,
            cornerRadius = corner,
            maxScroll = (naturalHeight - panelHeight).coerceAtLeast(0f),
        )
    }

    private const val FALLBACK_ICON_RATIO = 0.13f
    private const val PLATE_TO_ICON_RATIO = 0.66f
    private const val PLATE_MIN_SHORT_RATIO = 0.07f
    private const val PLATE_MAX_SHORT_RATIO = 0.10f
    private const val REFERENCE_WIDTH_RATIO = 0.60f
    private const val REFERENCE_HEIGHT_RATIO = 0.34f
    private const val MIN_PLATE_DISTANCE = 4.8f
    private const val OUTER_MARGIN_RATIO = 0.55f
    private const val CONTENT_PADDING_RATIO = 0.40f
    private const val MAX_CONTENT_PADDING_RATIO = 0.16f
    private const val LABEL_RATIO = 0.34f
    private const val PANEL_ICON_RATIO = 1.07f
    private const val ICON_CELL_RATIO = 1.55f
    private const val LABEL_CELL_RATIO = 5.6f
    private const val PANEL_WIDTH_RATIO = 1.75f
    private const val LABEL_SIDE_PADDING_RATIO = 0.20f
    private const val LABEL_GAP_RATIO = 0.42f
    private const val LABEL_LINE_HEIGHT_RATIO = 1.15f
    private const val ICON_ROW_RATIO = 1.78f
    private const val VERTICAL_PADDING_RATIO = 0.18f
    private const val PANEL_HEIGHT_RATIO = 1.82f
    private const val CORNER_RATIO = 0.80f
}
