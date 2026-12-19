package io.github.hoerire.free.window

import io.github.hoerire.free.gesture.CornerSide
import io.github.hoerire.free.gesture.RadialGeometry
import io.github.hoerire.free.gesture.RadialLayout
import io.github.hoerire.free.logic.RadialSlots

/** 一次布局的输入：呼出时由设置、所在侧与目录决定。 */
internal data class CornerRadialLayoutRequest(
    val side: CornerSide,
    /** 交给几何计算的格数，已夹在 1..[RadialSlots.MAX_RADIAL_SLOTS]。 */
    val radialSlots: Int,
    val hitRangeDp: Int,
    val iconSizeDp: Int,
    val radiusPercent: Int,
    val panelItemCount: Int,
)

/** 一次布局的结果：菜单与面板的尺寸参数，以及菜单的扇形布局。 */
internal data class CornerRadialLayoutResult(
    val metrics: AdaptiveOverlayMetrics,
    val layout: RadialLayout,
)

/**
 * 布局换算：按窗口尺寸、密度与让位算出菜单与面板的尺寸参数，以及菜单的扇形布局。
 *
 * 尺寸计算在 AdaptiveOverlayGeometry 与 gesture/RadialGeometry；这里只按需读取宿主数据并组装结果。
 * 宿主数据一律经 lambda 传入，读到无效的尺寸或密度时不读取。
 */
internal class CornerRadialLayoutResolver(
    private val radialInsets: () -> OverlaySafeInsets,
    private val systemIconSize: () -> Float,
    private val fontScale: () -> Float,
) {
    /**
     * @param safeArea 面板的让位；菜单的让位由 [radialInsets] 另行读取。
     */
    fun resolve(
        widthPx: Int,
        heightPx: Int,
        safeArea: OverlaySafeInsets,
        density: Float,
        request: CornerRadialLayoutRequest,
    ): CornerRadialLayoutResult {
        val radialInsets = radialInsets()
        val safeWidth = RadialSlots.usableExtent(widthPx, radialInsets.left, radialInsets.right)
        val safeHeight = RadialSlots.usableExtent(heightPx, radialInsets.top, radialInsets.bottom)
        val metrics =
            AdaptiveOverlayGeometry.calculate(
                width = widthPx.toFloat(),
                height = heightPx.toFloat(),
                safeInsets = safeArea,
                systemIconSize = systemIconSize(),
                density = density,
                radialItemCount = request.radialSlots,
                radialHitRangeDp = request.hitRangeDp.toFloat(),
                radialIconSizeDp = request.iconSizeDp.toFloat(),
                radialRadiusPercent = request.radiusPercent,
                radialInsets = radialInsets,
                fontScale = fontScale(),
                panelItemCount = request.panelItemCount,
                anchorOnLeft = request.side == CornerSide.Left,
            )
        return CornerRadialLayoutResult(
            metrics = metrics,
            layout =
                RadialGeometry.layout(
                    side = request.side,
                    width = safeWidth,
                    height = safeHeight,
                    offsetX = radialInsets.left,
                    offsetY = radialInsets.top,
                    radius = metrics.radial.radius,
                    itemCount = request.radialSlots,
                ),
        )
    }
}
