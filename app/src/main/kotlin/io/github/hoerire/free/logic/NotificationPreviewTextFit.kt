package io.github.hoerire.free.logic

/**
 * 气泡通知内容卡的文本截断判定：标题行的字号压缩与省略，以及标题行文案的拼接。
 *
 * 标题行放不下时先压缩字号，压缩到最小字号仍放不下才省略；一步到位地省略会让本可完整显示的标题被截断。
 * 正文不在这里处理：正文保持完整单行，溢出部分靠横向滚动显示，不截断。
 */
internal object NotificationPreviewTextFit {
    /** 标题行里发送者与应用名之间的分隔符。 */
    private const val TITLE_SEPARATOR = " \u00b7 "

    /** 按当前字号测得的文本是否放得下可用宽度；测得宽度为 0 视为放得下。 */
    fun fits(measuredWidthPx: Float, availableWidthPx: Int): Boolean =
        measuredWidthPx <= availableWidthPx.toFloat() || measuredWidthPx <= 0f

    /** 放不下时改用的字号（sp）：按可用宽度等比压缩，不低于最小字号 [minimumSp]。 */
    fun fittedSizeSp(preferredSp: Float, minimumSp: Float, availableWidthPx: Int, measuredWidthPx: Float): Float =
        Math.max(minimumSp, preferredSp * availableWidthPx / measuredWidthPx)

    /** 改用压缩字号后重新测得的宽度仍放不下：需要省略。 */
    fun needsEllipsis(measuredWidthPx: Float, availableWidthPx: Int): Boolean =
        measuredWidthPx > availableWidthPx.toFloat()

    /** 标题行文案：发送者与应用名都有时用分隔符连接，缺其一时只显示存在的一方。 */
    fun titleLine(sender: String?, appName: String?): String =
        when {
            sender.isNullOrEmpty() -> appName ?: ""
            appName.isNullOrEmpty() -> sender ?: ""
            else -> sender + TITLE_SEPARATOR + appName
        }
}
