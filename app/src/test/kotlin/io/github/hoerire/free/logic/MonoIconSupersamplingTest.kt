package io.github.hoerire.free.logic

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import io.github.hoerire.free.logic.icon.MonoIconSupersampling
import io.github.hoerire.free.logic.icon.MonoIconLogic

/**
 * 超采样参数与预乘下采样的纯逻辑回归：
 * 1. 表面参数按画布尺寸做下限与上限约束，默认超采样 3 倍；
 * 2. 下采样按 factor×factor 方框取平均：alpha 取均值，RGB 取预乘后的均值；
 * 3. 完全透明的像素不参与 RGB 平均，避免暗边；
 * 4. 尺寸或倍数不满足时原样返回输入数组。
 */
class MonoIconSupersamplingTest {

    private val black = 0xFF000000.toInt()
    private val white = 0xFFFFFFFF.toInt()

    @Test
    fun surfacePlanUsesSupersampleByDefault() {
        assertEquals(3, MonoIconSupersampling.SUPERSAMPLE)
        val statusBar = MonoIconSupersampling.planMonoIconSurface(70, 52)
        assertEquals(MonoIconLogic.MonoIconSurface(70, 52), statusBar)
        assertEquals(210, statusBar.renderCanvasPx)
        assertEquals(156, statusBar.renderTargetHeightPx)
        val scroll = MonoIconSupersampling.planMonoIconSurface(72)
        assertEquals(0, scroll.targetHeightPx)
        assertEquals(216, scroll.renderCanvasPx)
        assertEquals(0, scroll.renderTargetHeightPx)
    }

    @Test
    fun surfacePlanClampsCanvasAndTarget() {
        assertEquals(
            MonoIconLogic.MonoIconSurface(1, 1, 3),
            MonoIconSupersampling.planMonoIconSurface(0, 100),
        )
        assertEquals(
            MonoIconLogic.MonoIconSurface(1, 0, 3),
            MonoIconSupersampling.planMonoIconSurface(-5),
        )
        assertEquals(
            MonoIconLogic.MonoIconSurface(50, 50, 3),
            MonoIconSupersampling.planMonoIconSurface(50, 80),
        )
        assertEquals(
            MonoIconLogic.MonoIconSurface(50, 0, 3),
            MonoIconSupersampling.planMonoIconSurface(50, -3),
        )
        assertEquals(
            MonoIconLogic.MonoIconSurface(50, 20, 4),
            MonoIconSupersampling.planMonoIconSurface(50, 20, supersample = 4),
        )
        assertEquals(
            MonoIconLogic.MonoIconSurface(50, 20, 1),
            MonoIconSupersampling.planMonoIconSurface(50, 20, supersample = 0),
        )
    }

    @Test
    fun downsampleReturnsInputWhenNotApplicable() {
        val pixels = IntArray(9) { red() }
        assertSame(pixels, MonoIconSupersampling.downsamplePremultiplied(pixels, 3, 3, 1))
        assertSame(pixels, MonoIconSupersampling.downsamplePremultiplied(pixels, 3, 3, 0))
        assertSame(pixels, MonoIconSupersampling.downsamplePremultiplied(pixels, 0, 3, 3))
        assertSame(pixels, MonoIconSupersampling.downsamplePremultiplied(pixels, 3, -1, 3))
        // 数组不足 4×3
        assertSame(pixels, MonoIconSupersampling.downsamplePremultiplied(pixels, 4, 3, 3))
        // 4 不能被 3 整除
        assertSame(pixels, MonoIconSupersampling.downsamplePremultiplied(pixels, 4, 2, 3))
    }

    @Test
    fun downsampleAveragesOpaqueBlocks() {
        assertArrayEquals(
            intArrayOf(red()),
            MonoIconSupersampling.downsamplePremultiplied(IntArray(9) { red() }, 3, 3, 3),
        )
        // 4 个白 + 5 个黑：RGB 均值 255 × 4 / 9 = 113
        val mixed = IntArray(9) { index -> if (index < 4) white else black }
        assertArrayEquals(
            intArrayOf(0xFF717171.toInt()),
            MonoIconSupersampling.downsamplePremultiplied(mixed, 3, 3, 3),
        )
        // 半透明红：alpha 均值 128，RGB 仍为纯红
        val half = IntArray(9) { 0x80FF0000.toInt() }
        assertArrayEquals(
            intArrayOf(0x80FF0000.toInt()),
            MonoIconSupersampling.downsamplePremultiplied(half, 3, 3, 3),
        )
    }

    @Test
    fun downsampleSkipsFullyTransparentPixels() {
        // 1 个不透明白 + 8 个透明：alpha 255 / 9 = 28，RGB 仍为白
        val single = IntArray(9).also { it[4] = white }
        assertArrayEquals(
            intArrayOf(0x1CFFFFFF),
            MonoIconSupersampling.downsamplePremultiplied(single, 3, 3, 3),
        )
        // 透明像素自带的 RGB 不参与平均，不会混入蓝色
        val dirty = IntArray(9) { 0x000000FF }.also { it[4] = red() }
        assertArrayEquals(
            intArrayOf(0x1CFF0000),
            MonoIconSupersampling.downsamplePremultiplied(dirty, 3, 3, 3),
        )
        // 1 个白 + 1 个黑 + 7 个透明：alpha 510 / 9 = 56，RGB 255 × 255 / 510 = 127
        val two = IntArray(9).also {
            it[0] = white
            it[1] = black
        }
        assertArrayEquals(
            intArrayOf(0x387F7F7F),
            MonoIconSupersampling.downsamplePremultiplied(two, 3, 3, 3),
        )
        // 整块全透明时输出 0
        assertArrayEquals(
            intArrayOf(0),
            MonoIconSupersampling.downsamplePremultiplied(IntArray(9), 3, 3, 3),
        )
    }

    @Test
    fun downsampleHandlesFactorTwo() {
        // 4×2 → 2×1：左块全白，右块全黑
        val pixels = intArrayOf(white, white, black, black, white, white, black, black)
        assertArrayEquals(
            intArrayOf(white, black),
            MonoIconSupersampling.downsamplePremultiplied(pixels, 4, 2, 2),
        )
    }

    private fun red(): Int = 0xFFFF0000.toInt()
}
