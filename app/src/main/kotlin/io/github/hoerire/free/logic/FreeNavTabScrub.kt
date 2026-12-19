package io.github.hoerire.free.logic

/** 底栏拖动进度换算出的翻页器位置：整页序号加页内偏移。 */
internal data class TabScrubPosition(
    val page: Int,
    val offsetFraction: Float,
)

/**
 * 底栏拖动切换的位置换算：把手指对应的连续页码换算成整页序号与页内偏移，界面层据此直接写入翻页器。
 *
 * 换算不依赖界面状态，放在纯逻辑层以便在 JVM 单测中固定取值。
 */
internal object TabScrubRules {
    /**
     * 连续页码对应的翻页器位置。
     *
     * 页内偏移限定在 -0.5..0.5，这是 scrollToPage 对分数偏移的要求；换算只改变位置的写法，
     * 换算前后的位置保持一致。
     *
     * @param progress 手指对应的连续页码，超出首尾页的部分按首尾页截断。
     * @param lastPage 最后一页的序号。
     */
    fun position(progress: Float, lastPage: Int): TabScrubPosition {
        val clamped = progress.coerceIn(0f, lastPage.toFloat())
        var page = clamped.toInt().coerceIn(0, lastPage)
        var fraction = clamped - page
        // scrollToPage 要求分数偏移在 -0.5..0.5：超过半页就换成下一页的负偏移，保持连续。
        if (fraction > 0.5f && page < lastPage) {
            page += 1
            fraction -= 1f
        }
        return TabScrubPosition(page = page, offsetFraction = fraction.coerceIn(-0.5f, 0.5f))
    }
}
