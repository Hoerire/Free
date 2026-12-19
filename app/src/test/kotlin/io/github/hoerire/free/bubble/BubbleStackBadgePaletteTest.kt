package io.github.hoerire.free.bubble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import io.github.hoerire.free.bubble.surface.BubbleStackBadgePalette

class BubbleStackBadgePaletteTest {
    @Test
    fun badgeTextStaysDarkInLightAndDarkThemes() {
        val light = BubbleStackBadgePalette.colors(nightMode = false)
        val dark = BubbleStackBadgePalette.colors(nightMode = true)
        // 徽标圆面固定为浅色；两种主题必须使用同一深色文字，否则深色模式会白字白底。
        assertEquals(light, dark)
        assertEquals(0xFF, (light.text ushr 24) and 0xFF)
        assertTrue("文字必须是不透明深色", luminance(light.text) < 0.1)
    }

    @Test
    fun badgeTextContrastIsReadableOverEverySurfaceColor() {
        val colors = BubbleStackBadgePalette.colors(nightMode = true)
        // 圆面底色带透明，分别叠在最暗（纯黑）与最亮（纯白）背景上验证对比度。
        for (background in listOf(0xFF000000.toInt(), 0xFFFFFFFF.toInt())) {
            for (surface in listOf(colors.coreInner, colors.coreOuter)) {
                val composited = compositeOver(surface, background)
                val ratio = contrastRatio(colors.text, composited)
                assertTrue(
                    "文字对比度不足: bg=" + Integer.toHexString(background) +
                        " surface=" + Integer.toHexString(surface) +
                        " ratio=" + ratio,
                    ratio >= 4.5,
                )
            }
        }
    }

    @Test
    fun badgeSurfaceAndRingAreNotTransparent() {
        val colors = BubbleStackBadgePalette.colors(nightMode = false)
        assertTrue("圆面内圈 alpha 不足", alpha(colors.coreInner) >= 0xC8)
        assertTrue("圆面外圈 alpha 不足", alpha(colors.coreOuter) >= 0xC8)
        assertTrue("描边 alpha 不足", alpha(colors.ring) >= 0xC8)
    }

    private fun alpha(argb: Int): Int = (argb ushr 24) and 0xFF

    private fun compositeOver(argb: Int, background: Int): Int {
        val a = alpha(argb) / 255f
        val r = Math.round(channel(argb, 16) * a + channel(background, 16) * (1f - a))
        val g = Math.round(channel(argb, 8) * a + channel(background, 8) * (1f - a))
        val b = Math.round(channel(argb, 0) * a + channel(background, 0) * (1f - a))
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    private fun channel(argb: Int, shift: Int): Int = (argb ushr shift) and 0xFF

    private fun contrastRatio(first: Int, second: Int): Float {
        val a = luminance(first)
        val b = luminance(second)
        return (max(a, b) + 0.05f) / (min(a, b) + 0.05f)
    }

    private fun luminance(argb: Int): Float {
        fun linear(value: Int): Float {
            val c = value / 255f
            return if (c <= 0.03928f) c / 12.92f else ((c + 0.055f) / 1.055f).pow(2.4f)
        }
        return 0.2126f * linear(channel(argb, 16)) +
            0.7152f * linear(channel(argb, 8)) +
            0.0722f * linear(channel(argb, 0))
    }
}
