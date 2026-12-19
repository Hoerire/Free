package io.github.hoerire.free.logic

/**
 * 气泡通知内容卡的布局与尺寸换算：不透明度收口、文本可用宽度、高度不足时的字号缩放比例、
 * 纵向内边距与按内容自适应的宽度。
 *
 * 只做整数与浮点换算，不接触 TextView 与 android.*：文本的测量由 bubble/NotificationPreviewContent
 * 完成，像素值交给这里得出结论，再由它写回视图。单位为 dp 的基准在这里定义，换算成像素由调用方按屏幕密度完成。
 */
internal object NotificationPreviewMetrics {
    /** 内容卡左右内边距（dp）。 */
    const val HORIZONTAL_PADDING_DP = 10f

    /** 内容卡上下内边距（dp）；面板高度不足时按剩余高度缩小，最小为 0。 */
    const val VERTICAL_PADDING_DP = 7f

    /** 内容卡的阴影高度（dp）。 */
    const val ELEVATION_DP = 8f

    /** 内容卡从气泡展开时的起始边长（dp），也是收回动画结束时的边长。 */
    const val START_SIZE_DP = 6f

    /** 内容卡静止时的圆角半径（dp）；面板更矮时取面板高度的一半。 */
    const val PANEL_RADIUS_DP = 18f

    /** 窗口布局参数的初始边长（dp）；展示时被起始边长覆盖。 */
    const val WINDOW_START_SIZE_DP = 54f

    /** 文本可用宽度在两侧内边距之外再预留的宽度（dp）。 */
    const val TEXT_WIDTH_RESERVE_DP = 2f

    /** 自适应宽度在文本之外追加的宽度（dp）。 */
    const val AUTO_WIDTH_EXTRA_DP = 8f

    /** 自适应宽度的下限（dp）。 */
    const val MIN_AUTO_WIDTH_DP = 180f

    /** 自适应宽度的上限（dp）。 */
    const val MAX_AUTO_WIDTH_DP = 360f

    /** 标题行与正文行之间的间距（dp）。 */
    const val TEXT_GAP_DP = 2f

    /** 内容区的最小高度（dp）：面板比它更矮时按它计算字号缩放比例。 */
    const val MIN_INNER_HEIGHT_DP = 18f

    /** 内容区相对面板高度扣掉的合计留白（dp）。 */
    const val INNER_HEIGHT_INSET_DP = 4f

    /** 高度不足时字号的最小缩放比例；低于它文字不可读，剩余高度不再靠缩小字号腾出。 */
    const val MIN_TEXT_SCALE = 0.78f

    /** 标题行的字号（sp）。 */
    const val APP_TEXT_SP = 10f

    /** 正文行的字号（sp）。 */
    const val BODY_TEXT_SP = 13f

    /** 内容卡不透明度的下限与上限（百分比）。 */
    const val MIN_ALPHA_PERCENT = 35
    const val MAX_ALPHA_PERCENT = 100

    /** 叠加层不透明度的上限（百分比），下限为 0。 */
    const val MAX_OVERLAY_ALPHA_PERCENT = 70

    /** 内容卡的整体不透明度（0–1）：越界的百分比按取值范围收口。 */
    fun panelAlpha(alphaPercent: Int): Float =
        alphaPercent.coerceIn(MIN_ALPHA_PERCENT, MAX_ALPHA_PERCENT) / 100f

    /** 叠加层不透明度（百分比）：越界的值收口到 0–[MAX_OVERLAY_ALPHA_PERCENT]。 */
    fun overlayAlphaPercent(percent: Int): Int =
        percent.coerceIn(0, MAX_OVERLAY_ALPHA_PERCENT)

    /** 叠加层颜色的不透明通道（0–255）：按百分比折算。 */
    fun overlayAlpha(percent: Int): Int =
        Math.round(255f * percent / 100f)

    /** 文本可用宽度（px）：至少为 1，首帧宽度为零时不会把文本压到最小字号。 */
    fun availableTextWidthPx(panelWidthPx: Int, horizontalPaddingPx: Int, reservePx: Int): Int =
        Math.max(1, panelWidthPx - horizontalPaddingPx * 2 - reservePx)

    /**
     * 面板高度放不下两行文本时的字号缩放比例；放得下时返回 null。
     *
     * 比例不低于 [MIN_TEXT_SCALE]：面板高度由落点求解按气泡高度定下，继续缩小字号只会让文字不可读，
     * 因此比例触底后改由裁切承担，面板尺寸与落点保持不变。
     */
    fun textScaleForHeight(
        appHeightPx: Int,
        contentHeightPx: Int,
        panelHeightPx: Int,
        gapPx: Int,
        minInnerHeightPx: Int,
        innerInsetPx: Int,
    ): Float? {
        val innerHeight = Math.max(minInnerHeightPx, panelHeightPx - innerInsetPx)
        val needed = appHeightPx + gapPx + contentHeightPx
        if (needed <= innerHeight) return null
        return Math.max(MIN_TEXT_SCALE, innerHeight.toFloat() / needed)
    }

    /** 上下内边距（px）：剩余高度平分给上下两侧，不超过 [maxPaddingPx]，不为负。 */
    fun verticalPaddingPx(
        panelHeightPx: Int,
        appHeightPx: Int,
        contentHeightPx: Int,
        gapPx: Int,
        maxPaddingPx: Int,
    ): Int =
        Math.max(0, Math.min(maxPaddingPx, (panelHeightPx - appHeightPx - gapPx - contentHeightPx) / 2))

    /** 按内容自适应的宽度（px）：最宽的一行文本、两侧内边距与追加宽度之和，再收口到上下限。 */
    fun autoWidthPx(
        widestTextPx: Int,
        horizontalPaddingPx: Int,
        extraPx: Int,
        minWidthPx: Int,
        maxWidthPx: Int,
    ): Int =
        (widestTextPx + horizontalPaddingPx * 2 + extraPx).coerceIn(minWidthPx, maxWidthPx)
}
