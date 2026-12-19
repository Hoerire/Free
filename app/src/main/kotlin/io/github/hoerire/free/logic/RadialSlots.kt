package io.github.hoerire.free.logic

/**
 * 菜单的格数与可用区域：格数决定扇形布局，可用区域决定圆心落点。
 *
 * 「更多」入口固定占最后一格，不参与应用列表索引；隐藏「更多」入口后只剩应用格。
 */
internal object RadialSlots {
    /** 几何最多支持的格数：应用格加上「更多」入口。 */
    const val MAX_RADIAL_SLOTS = 8

    /** 含「更多」入口的格数；隐藏「更多」入口时不计入。 */
    fun count(appCount: Int, hideMore: Boolean): Int = appCount + if (hideMore) 0 else 1

    /** 是否没有任何可画的格子；只作背景层的浮层不需要格子。 */
    fun isEmpty(slotCount: Int, backdropOnly: Boolean): Boolean = slotCount <= 0 && !backdropOnly

    /**
     * 菜单浮层是否有可画的格子：没有时不得创建菜单窗口与全屏触摸层。
     *
     * 应用格为 0 且隐藏「更多」入口时为 0 格；此时若建窗，Compose 不组合内容、收场回调不会到来，
     * 透明触摸层会拦住整机输入。0 格的背景层由 [isEmpty] 单独放行。
     */
    fun hasMenuSlot(appCount: Int, hideMore: Boolean): Boolean = count(appCount, hideMore) > 0

    /**
     * 交给几何计算的格数：至少 1 格、至多 [MAX_RADIAL_SLOTS]。
     *
     * 空目录的 0 格会让 RadialIconGeometry.fit 的参数校验失败，超过上限则超出几何的支持范围。
     */
    fun fitted(slotCount: Int): Int = slotCount.coerceIn(1, MAX_RADIAL_SLOTS)

    /** 扣掉两侧让位之后的可用长度（像素）；不足 1 像素时按 1 像素计，避免后续预算除出 0。 */
    fun usableExtent(totalPx: Int, leading: Float, trailing: Float): Float =
        (totalPx - leading - trailing).coerceAtLeast(1f)
}
