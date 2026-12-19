package io.github.hoerire.free.logic

/**
 * 通知图标像素的基础量（纯逻辑，不依赖 android.*，可在 JVM 单测验证）。
 *
 * 各取图算法共用的亮度、目标色明暗、色差与透明阈值集中在本对象，供掩码整形、墨迹提取与
 * 上色引用，同一个阈值只定义一次。
 */
internal object MonoIconPixelMath {
    /** `targetLuma` 达到该值即视为亮色目标（暗色状态栏/页面）。 */
    const val LIGHT_TARGET_LUMA = 128

    /** 与现有取图算法一致的"透明" alpha 阈值。 */
    const val TRANSPARENT_ALPHA = 8

    /** ARGB 像素的亮度（0..255）：RGB 按 299 / 587 / 114 加权，alpha 不参与。 */
    fun lumaOf(pixel: Int): Int =
        (((pixel shr 16) and 0xFF) * 299 +
            ((pixel shr 8) and 0xFF) * 587 +
            (pixel and 0xFF) * 114) / 1000

    /** 目标色的亮度，口径与 [lumaOf] 相同。 */
    fun targetLuma(color: Int): Int = lumaOf(color)

    /** 目标色是亮色（通常是暗色状态栏/暗色页面）。 */
    fun isLightTarget(color: Int): Boolean = targetLuma(color) >= LIGHT_TARGET_LUMA

    /** 两个 RGB 颜色的色差：三个通道差值的最大值；alpha 不参与比较。 */
    fun colorDistance(a: Int, b: Int): Int =
        maxOf(
            kotlin.math.abs(((a shr 16) and 0xFF) - ((b shr 16) and 0xFF)),
            kotlin.math.abs(((a shr 8) and 0xFF) - ((b shr 8) and 0xFF)),
            kotlin.math.abs((a and 0xFF) - (b and 0xFF)),
        )
}
