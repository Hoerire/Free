package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.icon.MonoIconPixelMath

/**
 * 像素基础量的纯逻辑回归：
 * 1. 亮度按 299 / 587 / 114 加权，alpha 不参与；
 * 2. 目标色明暗以亮度 128 为界；
 * 3. 色差取三个通道差值的最大值，alpha 不参与；
 * 4. 透明阈值与亮色目标界的取值。
 */
class MonoIconPixelMathTest {

    private val black = 0xFF000000.toInt()
    private val white = 0xFFFFFFFF.toInt()

    @Test
    fun lumaIsWeightedByChannelAndIgnoresAlpha() {
        assertEquals(0, MonoIconPixelMath.lumaOf(black))
        assertEquals(255, MonoIconPixelMath.lumaOf(white))
        assertEquals(76, MonoIconPixelMath.lumaOf(0xFFFF0000.toInt()))
        assertEquals(149, MonoIconPixelMath.lumaOf(0xFF00FF00.toInt()))
        assertEquals(29, MonoIconPixelMath.lumaOf(0xFF0000FF.toInt()))
        assertEquals(128, MonoIconPixelMath.lumaOf(0xFF808080.toInt()))
        // alpha 不参与：同一 RGB 的透明像素与不透明像素亮度相同
        assertEquals(
            MonoIconPixelMath.lumaOf(0xFF3366CC.toInt()),
            MonoIconPixelMath.lumaOf(0x003366CC),
        )
    }

    @Test
    fun targetLumaSharesLumaFormula() {
        assertEquals(
            MonoIconPixelMath.lumaOf(0xFF123456.toInt()),
            MonoIconPixelMath.targetLuma(0xFF123456.toInt()),
        )
        assertEquals(255, MonoIconPixelMath.targetLuma(white))
    }

    @Test
    fun lightTargetStartsAtLuma128() {
        assertFalse(MonoIconPixelMath.isLightTarget(0xFF7F7F7F.toInt()))
        assertTrue(MonoIconPixelMath.isLightTarget(0xFF808080.toInt()))
        assertFalse(MonoIconPixelMath.isLightTarget(black))
        assertTrue(MonoIconPixelMath.isLightTarget(white))
    }

    @Test
    fun colorDistanceIsLargestChannelDifference() {
        assertEquals(0, MonoIconPixelMath.colorDistance(white, white))
        assertEquals(255, MonoIconPixelMath.colorDistance(0xFFFF0000.toInt(), 0xFF0000FF.toInt()))
        assertEquals(16, MonoIconPixelMath.colorDistance(0xFF102030.toInt(), 0xFF203040.toInt()))
        assertEquals(200, MonoIconPixelMath.colorDistance(black, 0xFF00C800.toInt()))
        // alpha 不参与
        assertEquals(0, MonoIconPixelMath.colorDistance(0x00123456, 0xFF123456.toInt()))
    }

    @Test
    fun thresholdsKeepTheirValues() {
        assertEquals(128, MonoIconPixelMath.LIGHT_TARGET_LUMA)
        assertEquals(8, MonoIconPixelMath.TRANSPARENT_ALPHA)
    }
}
