package io.github.hoerire.free.logic.theme

/** 搜索占位相对列表内容起点的位移。只依赖本帧的列表几何，不累计手势或回弹距离。 */
internal object SearchHeaderRules {
    /**
     * Lazy 的 offset 不含 beforeContentPadding，首项索引还会跳过已进入该 padding 的条目。
     * 优先用仍可见的占位；大步越过/恢复到深处时直接吸顶。负位移表示前置场景卡还没滚完。
     */
    fun displacementPx(
        anchorIndex: Int,
        anchorOffsetPx: Int?,
        anchorHeightPx: Int,
        firstIndex: Int,
        firstOffsetPx: Int,
        viewportEndPx: Int,
        travelPx: Int,
    ): Int {
        val distance = when {
            anchorOffsetPx != null -> -anchorOffsetPx
            // 恢复首帧尚无 visibleItemsInfo 时，下一项的 offset 仍可精确还原最后一段行程。
            firstIndex == anchorIndex + 1 -> anchorHeightPx + firstOffsetPx
            firstIndex > anchorIndex -> travelPx
            firstIndex == anchorIndex -> firstOffsetPx
            else -> -viewportEndPx.coerceAtLeast(0) // 占位尚在视口下方
        }
        return distance.coerceAtMost(travelPx.coerceAtLeast(0))
    }

    /** 顶端下拉跟随列表；短列表向上回弹不能单独把全宽胶囊推到返回按钮上。 */
    fun fieldTopPx(expandedTopPx: Int, displacementPx: Int, bouncePx: Int): Int {
        val follow = if (displacementPx <= 0) bouncePx.coerceAtLeast(displacementPx) else 0
        return expandedTopPx - displacementPx + follow
    }

    fun progress(displacementPx: Int, travelPx: Int): Float =
        if (travelPx <= 0) 0f else (displacementPx.toFloat() / travelPx).coerceIn(0f, 1f)

    /** 胶囊进入标题文字所在区域前淡完；位移本身始终一比一跟手。 */
    fun titleAlpha(progress: Float): Float {
        val t = (1f - progress * 1.4f).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    /** 先让出返回按钮的空间，再逐渐减速到位。 */
    fun backInsetFraction(progress: Float): Float = progress * (2f - progress)
}
