package io.github.hoerire.free.logic

/**
 * 「更多」面板分组标题改写的纯逻辑：决定按屏幕纵坐标排序后的标题各段是否改写、是否停止重试。
 *
 * 数据层的标题在某些布局里不直接渲染（横屏尤其明显），宿主原生的两段标题文本都是「工具」；
 * 使用模块数据源时前两段分别是固定条目与最近条目，因此第一段改写为「收藏」、第二段改写为「最近」，
 * 第三段是宿主原生工具组，保持「工具」。
 */
internal object AllAppsGroupTitles {
    /** 会被识别为分组标题的原生文案；文本命中这些值的标题 View 才参与改写。 */
    val HOST_TITLE_LABELS: Set<String> = hashSetOf("工具", "应用", "收藏", "最近")

    /** 第一段标题改写后的文案。 */
    const val PINNED_TITLE = "收藏"

    /** 第二段标题改写后的文案。 */
    const val RECENT_TITLE = "最近"

    /** 一次改写的结论。 */
    data class Plan(
        /** 第一段标题是否需要改写为「收藏」。 */
        val renameFirstToPinned: Boolean,
        /** 第二段标题是否需要改写为「最近」。 */
        val renameSecondToRecent: Boolean,
        /** 两段标题是否都已到位；为 true 后调用方停止重试。 */
        val done: Boolean,
    )

    /**
     * 按屏幕纵坐标排好序的标题文案决定本次改写；没有标题时不改写，返回 null。
     *
     * - 只找到「最近」一段（没有固定条目）时保持原样并停止重试：把唯一的标题改成「收藏」会让最近分组顶着错误的标题。
     * - 找到第二段后停止重试：滚动会回收标题行，继续按新的纵坐标改写会改到其它分组。
     *
     * @param texts 各段标题的当前文案，按屏幕纵坐标升序；除单段「最近」的识别外，比较时不去除首尾空白。
     */
    fun plan(texts: List<String?>): Plan? {
        if (texts.isEmpty()) return null
        if (texts.size == SINGLE_TITLE_COUNT && texts[0]?.trim() == RECENT_TITLE) {
            return Plan(renameFirstToPinned = false, renameSecondToRecent = false, done = true)
        }
        return Plan(
            renameFirstToPinned = texts[0] != PINNED_TITLE,
            renameSecondToRecent = texts.size > SINGLE_TITLE_COUNT && texts[1] != RECENT_TITLE,
            done = texts.size > SINGLE_TITLE_COUNT,
        )
    }

    /** 只有一段标题时的段数。 */
    private const val SINGLE_TITLE_COUNT = 1
}
