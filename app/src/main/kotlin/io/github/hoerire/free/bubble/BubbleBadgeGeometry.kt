package io.github.hoerire.free.bubble

/**
 * 气泡各类角标的统一几何缩放。
 *
 * 「角标大小」滑条（50–180，100 为原始尺寸）同时驱动：
 * - 未读数量徽标（气泡右上角数字圆标）：半径、阴影、高光、描边、字号与文字描边全部等比缩放；
 * - 应用角标（气泡边缘的应用/分身角标、展开列表里的角标）：边长等比缩放。
 *
 * 两种角标以**同一个基准尺寸**对齐：未读数量徽标圆面的外径 = 应用角标边长 = 16dp × 缩放
 * （半径 8dp × 缩放）。历史版本里未读徽标半径是 12dp（外径 24dp），比 16dp 的应用角标
 * 大一半，用户反馈「两个角标为什么要不一样大小」。现在 50–180% 全程两者同径。
 *
 * 只统一大小，不移动位置：应用角标仍在玻璃圆边缘（[BubbleGeometry.BADGE_CENTER_X_DP] /
 * [BubbleGeometry.BADGE_CENTER_Y_DP]），未读数量徽标仍在右上角（[STACK_CENTER_OFFSET_DP] /
 * [STACK_CENTER_OFFSET_Y_DP]，贴边时水平镜像），两者分开显示、互不重叠；
 * 阴影/高光/描边/字号等装饰仍按原比例随滑条缩放。
 */
internal object BubbleBadgeGeometry {
    const val MIN_PERCENT = BubbleMetrics.MIN_BADGE_SIZE_PERCENT
    const val MAX_PERCENT = BubbleMetrics.MAX_BADGE_SIZE_PERCENT

    /** 两种角标共用的基准外径（dp）：应用角标边长 = 未读徽标圆面直径。 */
    const val BADGE_DIAMETER_DP = BubbleGeometry.BADGE_BASE_DP

    /** 未读数量徽标的原始半径（dp）：外径与 [BADGE_DIAMETER_DP] 对齐，即 16dp / 2。 */
    const val STACK_RADIUS_DP = BADGE_DIAMETER_DP / 2f

    /**
     * 未读数量徽标圆心相对气泡中心的水平/垂直锚点偏移（dp），不随大小缩放。
     *
     * 保持历史位置：右上角（右偏 +22dp、上偏 -22dp，贴边到屏幕左侧时水平镜像），
     * 与玻璃圆边缘 (13.5, 14.5)dp 上的应用角标分开，两者不重叠、也不混为一体。
     * 统一的是「大小」（外径 = 应用角标边长），不是位置。
     */
    const val STACK_CENTER_OFFSET_DP = 22f
    const val STACK_CENTER_OFFSET_Y_DP = -22f

    const val STACK_SHADOW_OFFSET_Y_DP = 1.5f
    const val STACK_SHADOW_EXTRA_RADIUS_DP = 4f
    const val STACK_HIGHLIGHT_OFFSET_X_DP = 3f
    const val STACK_HIGHLIGHT_OFFSET_Y_DP = 4f
    const val STACK_HIGHLIGHT_RADIUS_FACTOR = 1.45f
    const val STACK_RING_INSET_DP = 0.8f
    const val STACK_RING_STROKE_DP = 1f
    const val STACK_TEXT_OUTLINE_STROKE_DP = 1.4f
    const val STACK_TEXT_SINGLE_DIGIT_DP = 10f
    const val STACK_TEXT_DOUBLE_DIGIT_DP = 9f
    const val STACK_TEXT_LONG_DP = 8f

    /**
     * 截断到 3 位小数的「每 1dp 半径」装饰长度：1.5/12 = 0.125、4/12 = 0.333、3/12 = 0.25。
     * 圆面缩到统一半径后，阴影/高光仍按历史比例跟随半径（× 当前半径 × 滑条缩放）。
     */
    private const val STACK_SHADOW_OFFSET_PER_RADIUS = 0.125f
    private const val STACK_SHADOW_EXTRA_PER_RADIUS = 0.333f
    private const val STACK_HIGHLIGHT_OFFSET_PER_RADIUS = 0.25f

    /**
     * 未读数量徽标缩放后的各绘制尺寸（dp）。
     *
     * 除 [highlightRadiusFactor] 外全部随滑条等比缩放；描边/内边距等小尺寸也一起缩放，
     * 避免大角标配细描边或小角标配粗描边。
     */
    data class StackBadgeGeometry(
        val radiusDp: Float,
        val shadowOffsetYDp: Float,
        val shadowExtraRadiusDp: Float,
        val highlightOffsetXDp: Float,
        val highlightOffsetYDp: Float,
        val highlightRadiusFactor: Float,
        val ringInsetDp: Float,
        val ringStrokeDp: Float,
        val textOutlineStrokeDp: Float,
        val textSizeDp: Float,
    )

    fun clampPercent(percent: Int): Int = percent.coerceIn(MIN_PERCENT, MAX_PERCENT)

    /** 滑条百分比 → 缩放系数（0.5–1.8），同时完成范围 clamp。 */
    fun scaleForPercent(percent: Int): Float = clampPercent(percent) / 100f

    /** 已有缩放系数（可能来自旧配置）也被收口到同一范围；NaN 退回原始尺寸。 */
    fun clampScale(scale: Float): Float {
        if (scale.isNaN()) return 1f
        return scale.coerceIn(MIN_PERCENT / 100f, MAX_PERCENT / 100f)
    }

    /** 应用角标边长（dp）：原始 16dp × 缩放。 */
    fun appBadgeSizeDp(scale: Float): Float =
        BADGE_DIAMETER_DP * clampScale(scale)

    /** 未读数量徽标圆面外径（dp）：与 [appBadgeSizeDp] 完全相同口径 —— 两角标同径。 */
    fun stackBadgeDiameterDp(scale: Float): Float = appBadgeSizeDp(scale)

    /** 未读数量徽标字号（dp）：按位数取原始字号后再等比缩放。 */
    fun stackTextSizeDp(labelLength: Int, scale: Float): Float {
        val base = when {
            labelLength >= 3 -> STACK_TEXT_LONG_DP
            labelLength == 2 -> STACK_TEXT_DOUBLE_DIGIT_DP
            else -> STACK_TEXT_SINGLE_DIGIT_DP
        }
        return base * clampScale(scale)
    }

    fun stackBadge(labelLength: Int, scale: Float): StackBadgeGeometry {
        val safeScale = clampScale(scale)
        return StackBadgeGeometry(
            // 圆面半径与应用角标边长同口径：外径 = appBadgeSizeDp(scale)。
            radiusDp = STACK_RADIUS_DP * safeScale,
            shadowOffsetYDp = STACK_RADIUS_DP * STACK_SHADOW_OFFSET_PER_RADIUS * safeScale,
            shadowExtraRadiusDp = STACK_RADIUS_DP * STACK_SHADOW_EXTRA_PER_RADIUS * safeScale,
            highlightOffsetXDp = STACK_RADIUS_DP * STACK_HIGHLIGHT_OFFSET_PER_RADIUS * safeScale,
            highlightOffsetYDp = STACK_RADIUS_DP * STACK_HIGHLIGHT_OFFSET_PER_RADIUS * safeScale,
            highlightRadiusFactor = STACK_HIGHLIGHT_RADIUS_FACTOR,
            ringInsetDp = STACK_RING_INSET_DP * safeScale,
            ringStrokeDp = STACK_RING_STROKE_DP * safeScale,
            textOutlineStrokeDp = STACK_TEXT_OUTLINE_STROKE_DP * safeScale,
            textSizeDp = stackTextSizeDp(labelLength, safeScale),
        )
    }
}
