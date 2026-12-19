package io.github.hoerire.free.logic

/**
 * 宿主「全部」视图按全屏规格测量一次后，内层卡片矩形的纯逻辑判定。
 *
 * ColorOS 15 的 AllAppPanelView 是一层全屏覆盖容器：onMeasure 忽略父约束、按全屏尺寸测量自己，
 * onLayout 再把内层 COUICardView 摆到按全屏算出的 (marginStart, marginTop)。
 * 内层卡片不铺满容器（有偏移或尺寸更小）时必须把它的矩形交给窗口对齐，直接放进模块卡片会按全屏坐标偏移或裁切；
 * 内容视图直接铺满容器（ColorOS 17）时不需要对齐，保持原路径。
 */
internal object AllAppsHostPanelProbe {
    /** 全屏容器的测量尺寸与内层卡片在容器内的矩形。 */
    data class InnerCard(
        val hostWidth: Int,
        val hostHeight: Int,
        val left: Int,
        val top: Int,
        val width: Int,
        val height: Int,
    )

    /** 宽高都大于 0 才是可用的尺寸。 */
    fun hasSize(width: Int, height: Int): Boolean = width > 0 && height > 0

    /**
     * 内层卡片不铺满全屏容器时返回它的矩形；铺满容器或尺寸无效时返回 null。
     * 尺寸不合法说明这次测量没有产出可用布局，不能交给窗口对齐。
     */
    fun innerCard(
        hostWidth: Int,
        hostHeight: Int,
        left: Int,
        top: Int,
        width: Int,
        height: Int,
    ): InnerCard? {
        if (!hasSize(hostWidth, hostHeight)) return null
        if (!hasSize(width, height)) return null
        if (left == 0 && top == 0 && width == hostWidth && height == hostHeight) return null
        return InnerCard(hostWidth, hostHeight, left, top, width, height)
    }

    /**
     * 全屏容器的直接子视图里代表内层卡片的那一个的索引。
     *
     * 优先取卡片类型的子视图；没有卡片类型的子视图时，只有恰好一个子视图才取它，
     * 子视图不唯一时无法确定该取哪一个，返回 null。
     *
     * @param isCard 按索引判断直接子视图是否为卡片类型；找到第一个命中后不再调用。
     */
    fun directChildIndex(childCount: Int, isCard: (Int) -> Boolean): Int? {
        for (index in 0 until childCount) {
            if (isCard(index)) return index
        }
        return if (childCount == ONLY_CHILD_COUNT) FIRST_CHILD_INDEX else null
    }

    private const val ONLY_CHILD_COUNT = 1
    private const val FIRST_CHILD_INDEX = 0
}
