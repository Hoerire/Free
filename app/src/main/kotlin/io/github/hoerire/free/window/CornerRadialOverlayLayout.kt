package io.github.hoerire.free.window

import android.util.DisplayMetrics
import io.github.hoerire.free.logic.RadialSlots

/**
 * 底角手势菜单浮层的布局发布：定下布局用的窗口尺寸，并把换算结果写入会话状态。
 *
 * 尺寸换算在 [CornerRadialLayoutResolver]；这里只做它与视图之间的衔接：
 * - [resolveSize] 依次取当前视图尺寸、上次成功布局的尺寸、屏幕尺寸，作为布局用的窗口尺寸；
 * - [update] 先判断有没有可画的格子，再调用换算，把尺寸参数与扇形布局写入 [CornerRadialOverlayState]。
 *
 * 视图侧的数据（屏幕尺寸、显示密度）一律经 lambda 传入，只在确实需要时读取：
 * 没有可画的格子时不取显示密度，前两级尺寸可用时不取屏幕尺寸。
 */
internal object CornerRadialOverlayLayout {

    /**
     * 布局用的窗口尺寸：优先取当前视图尺寸，其次取上次成功布局的尺寸，最后回落到屏幕尺寸。
     *
     * @param width 视图当前的宽度（像素），尚未布局时为 0。
     * @param height 视图当前的高度（像素），尚未布局时为 0。
     * @param metrics 屏幕尺寸的读取；视图尺寸与上次成功布局的尺寸都不可用时才读取。
     */
    fun resolveSize(
        state: CornerRadialOverlayState,
        width: Int,
        height: Int,
        metrics: () -> DisplayMetrics,
    ): Pair<Int, Int> {
        if (width > 0 && height > 0) return width to height
        if (state.lastLayoutWidthPx > 0 && state.lastLayoutHeightPx > 0) {
            return state.lastLayoutWidthPx to state.lastLayoutHeightPx
        }
        val displayMetrics = metrics()
        val fallbackWidth = if (displayMetrics.widthPixels > 0) displayMetrics.widthPixels else 0
        val fallbackHeight = if (displayMetrics.heightPixels > 0) displayMetrics.heightPixels else 0
        return fallbackWidth to fallbackHeight
    }

    /**
     * 按窗口尺寸重算布局，并把尺寸参数与扇形布局写入会话状态。
     *
     * @param density 显示密度的读取；确定有可画的格子之后才读取。
     * @param onLayoutApplied 布局写入会话状态之后调用，更多面板模式与收起途中不调用；
     * 视图在其中按手指的最新位置重判选中格。
     */
    fun update(
        state: CornerRadialOverlayState,
        layoutResolver: CornerRadialLayoutResolver,
        widthPx: Int,
        heightPx: Int,
        safeArea: OverlaySafeInsets,
        density: () -> Float,
        onLayoutApplied: () -> Unit,
    ) {
        if (state.disposed) return
        val rawRadialSlots = RadialSlots.count(state.catalog.radialApps.size, state.hideMore)
        // 目录为空且隐藏了「更多」入口时没有任何可画的格子，不再往下算：
        // RadialIconGeometry.fit 的参数校验只接受 1..8 格。
        if (RadialSlots.isEmpty(rawRadialSlots, state.backdropOnlyState.value)) {
            state.metricsState.value = null
            state.layoutState.value = CornerRadialOverlayState.EMPTY_LAYOUT
            return
        }
        val density = density()
        if (widthPx <= 0 || heightPx <= 0 || !density.isFinite() || density <= 0f) return
        // 背景层只需要一个合法的格数；几何最多支持 8 格，超出时截到 8。
        val placed =
            layoutResolver.resolve(
                widthPx,
                heightPx,
                safeArea,
                density,
                CornerRadialLayoutRequest(
                    side = state.side,
                    radialSlots = RadialSlots.fitted(rawRadialSlots),
                    hitRangeDp = state.radialHitRangeDp,
                    iconSizeDp = state.radialIconSizeDp,
                    radiusPercent = state.radialRadiusPercent,
                    panelItemCount = state.catalog.panelApps.size,
                ),
            )
        state.lastLayoutWidthPx = widthPx
        state.lastLayoutHeightPx = heightPx
        state.metricsState.value = placed.metrics
        state.layoutState.value = placed.layout
        if (!state.panelModeState.value && !state.dismissing) onLayoutApplied()
    }
}
