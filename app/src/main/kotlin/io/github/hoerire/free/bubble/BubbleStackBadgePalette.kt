package io.github.hoerire.free.bubble

/**
 * 气泡未读数量徽标（右上角数字圆标）的配色与统一入口。
 *
 * 徽标圆面固定是浅色高光渐变（白 → 浅蓝），所以数字必须始终保持深色。
 * 之前数字颜色跟随系统深色模式切成近白色，深色模式下就是白字白底，
 * 在部分机型上整枚徽标看起来像透明、数字完全看不见。
 * 徽标压在气泡边缘、背后可能是任意壁纸，底色不随深色模式变暗；
 * 亮/暗主题统一用浅底深字，既保留当前亮色机型的正常效果，也保证跨主题清晰。
 */
internal object BubbleStackBadgePalette {
    data class Colors(
        val shadow: Int,
        val coreInner: Int,
        val coreOuter: Int,
        val ring: Int,
        val text: Int,
        val textOutline: Int,
    )

    // ARGB 常量直接写出，便于在纯 JVM 单测里校验对比度与不透明度。
    private val STANDARD = Colors(
        shadow = 0x46000000,
        coreInner = 0xF5FFFFFF.toInt(),
        coreOuter = 0xDCD4EBF7.toInt(),
        ring = 0xD7FFFFFF.toInt(),
        text = 0xFF25303A.toInt(),
        textOutline = 0xE1FFFFFF.toInt(),
    )

    /** 亮/暗主题共用同一组配色：浅底深字在任何主题下都清晰。 */
    @Suppress("UNUSED_PARAMETER")
    fun colors(nightMode: Boolean): Colors = STANDARD
}
