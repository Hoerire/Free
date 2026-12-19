package io.github.hoerire.free.logic

import io.github.hoerire.free.logic.MonoIconPackageRules.FANQIE_PACKAGE
import io.github.hoerire.free.logic.MonoIconPackageRules.MEITUAN_PACKAGE
import io.github.hoerire.free.logic.MonoIconPixelMath.TRANSPARENT_ALPHA
import io.github.hoerire.free.logic.MonoIconPixelMath.isLightTarget
import io.github.hoerire.free.logic.MonoIconPixelMath.lumaOf

/**
 * 通知图标的目标色上色与灰度映射（纯逻辑，不依赖 android.*，可在 JVM 单测验证）。
 *
 * 掩码只描述形状，颜色一律取自当前目标色：可见像素的 RGB 恒等于目标色的 RGB，不保留原图或
 * 灰度的 RGB，否则状态栏会出现灰色图标。灰度兜底只改变亮度到 alpha 的映射，不改变掩码形状。
 */
internal object MonoIconTintRules {
    /** 暗色页面的灰阶输出下限：保证浅色主体在深底上也不会消失。 */
    const val GRAYSCALE_DARK_FLOOR = 150

    /**
     * 灰度兜底的亮度映射：返回 0..255 的**明暗强度**（由 [grayscaleAlphaMask] 转成 alpha，
     * 再由调用方统一用目标 tint 上色；不作为灰色 RGB 直接输出）。
     *
     * - 亮色页面（深 tint，`targetLuma < 128`）：反相映射；
     * - 暗色页面（亮 tint，`targetLuma >= 128`）：仍以反相保证深色主体变亮，同时把整段
     *   输出抬到 [GRAYSCALE_DARK_FLOOR]..255，避免浅色笔画在深底上直接消失。
     * - 番茄小说与美团：固定映射（亮色页面反相、暗色页面原样），不参与暗色页面的抬亮；
     *   依据是这两个应用的灰度表现以已发布版本的输出为准。美团在调用方强制走灰度，
     *   不进入抠图/剪影/填孔链路。
     */
    fun grayscaleValue(sourceLuma: Int, targetColor: Int, pkg: String? = null): Int {
        val luma = sourceLuma.coerceIn(0, 255)
        val shaped = ((luma - 128) * 1.55f + 128f).toInt().coerceIn(0, 255)
        if (pkg == FANQIE_PACKAGE || pkg == MEITUAN_PACKAGE) {
            // 番茄小说 / 美团：保持固定映射（亮色页面反相、暗色页面原样），不受暗色抬亮影响。
            return if (isLightTarget(targetColor)) shaped else 255 - shaped
        }
        if (!isLightTarget(targetColor)) return 255 - shaped
        val inverted = 255 - shaped
        return (GRAYSCALE_DARK_FLOOR + inverted * (255 - GRAYSCALE_DARK_FLOOR) / 255)
            .coerceIn(0, 255)
    }

    /**
     * 灰度 / 照片式兜底的 **alpha 掩码**：亮度经 [grayscaleValue] 映射成强度，再乘源 alpha。
     *
     * 明暗表现与灰度输出一致：暗色页面（亮 tint，深色背景）强度直接作 alpha；
     * 亮色页面（深 tint，浅色背景）取反后作 alpha。灰度里"灰 RGB 相对背景的可见度"
     * 在这里即"目标 tint 的 alpha"，所有可见像素都由调用方用统一目标色上色（不输出灰色 RGB）。
     *
     * 可见像素不足 2% 返回 null；完全透明或纯色无对比的输入由调用方决定是否兜底。
     */
    fun grayscaleAlphaMask(
        pixels: IntArray,
        targetColor: Int,
        pkg: String? = null,
    ): IntArray? {
        val out = IntArray(pixels.size)
        var visible = 0
        val lightTarget = isLightTarget(targetColor)
        for (index in pixels.indices) {
            val pixel = pixels[index]
            val alpha = pixel ushr 24
            if (alpha <= TRANSPARENT_ALPHA) continue
            val value = grayscaleValue(lumaOf(pixel), targetColor, pkg)
            val strength = if (lightTarget) value else 255 - value
            val outAlpha = strength * alpha / 255
            if (outAlpha <= TRANSPARENT_ALPHA) continue
            out[index] = outAlpha
            visible++
        }
        if (visible * 100 / pixels.size.coerceAtLeast(1) < 2) return null
        return out
    }

    /**
     * 用统一目标色给 alpha 掩码上色：可见像素的 RGB 恒等于 `targetColor` 的 RGB，
     * 绝不保留原图 / 灰度的 RGB（避免状态栏出现灰蒙蒙的灰色图标）。
     */
    fun tintMask(mask: IntArray, color: Int): IntArray {
        val out = IntArray(mask.size)
        val targetAlpha = (color ushr 24) and 0xFF
        val rgb = color and 0x00FFFFFF
        for (index in mask.indices) {
            val alpha = mask[index]
            if (alpha <= 0) continue
            out[index] = ((alpha * targetAlpha / 255) shl 24) or rgb
        }
        return out
    }
}
