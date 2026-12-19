package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.icon.MonoIconGeometry

/**
 * 通知图标尺寸与缩放计算的纯逻辑回归：
 * 1. 包围盒按各自的 alpha 口径统计，墨迹长边与可见占比的判定边界；
 * 2. 等比铺满画布：按高度对齐、宽度不超过画布、图形居中；
 * 3. 状态栏通知图标的画布与目标高度随系统绘制尺寸和缩放系数换算，并限定在合法范围；
 * 4. 息屏显示的图标尺寸与下采样方案的口径。
 */
class MonoIconGeometryTest {

    @Test
    fun boundsRespectAlphaThresholds() {
        val width = 6
        val pixels = IntArray(width * width)
        pixels[2 * width + 3] = 0xFF000000.toInt()
        pixels[4 * width + 1] = 0xFF000000.toInt()
        pixels[0] = (25 shl 24) or 0x123456
        // alpha 为 24 的像素不算墨迹，alpha 为 25 的像素算
        pixels[1] = (24 shl 24)
        val ink = MonoIconGeometry.argbBounds(pixels, width, width, MonoIconGeometry.INK_ALPHA)
        assertNotNull(ink)
        assertEquals(0, ink!!.left)
        assertEquals(0, ink.top)
        assertEquals(3, ink.right)
        assertEquals(4, ink.bottom)
        assertEquals(4, ink.width)
        assertEquals(5, ink.height)
        assertNull(MonoIconGeometry.argbBounds(IntArray(4), 2, 2, MonoIconGeometry.INK_ALPHA))

        val mask = IntArray(width * width)
        mask[8] = 1
        mask[9] = 255
        val maskBounds = MonoIconGeometry.maskBounds(mask, width, width)
        assertNotNull(maskBounds)
        assertEquals(2, maskBounds!!.left)
        assertEquals(3, maskBounds.right)
        assertEquals(1, maskBounds.top)
        assertEquals(1, maskBounds.bottom)
        assertNull(MonoIconGeometry.maskBounds(IntArray(4), 2, 2))
    }

    @Test
    fun inkAndVisiblePercentUseTheirOwnThresholds() {
        val width = 10
        // 一条 alpha 为 25 的横线：对墨迹统计可见（> 24），长边占位图宽度 100%
        val line = IntArray(width * width)
        for (x in 2 until 8) line[5 * width + x] = (25 shl 24)
        assertEquals(6, MonoIconGeometry.inkMaxDimension(line, width, width))
        assertEquals(60, MonoIconGeometry.inkPercent(6, width))
        assertEquals(0, MonoIconGeometry.inkMaxDimension(IntArray(width * width), width, width))
        // 墨迹长边不足位图宽度的 35% 判定为没有抠出主体
        assertTrue(MonoIconGeometry.inkPercent(34, 100) < MonoIconGeometry.MIN_INK_PERCENT)
        assertFalse(MonoIconGeometry.inkPercent(35, 100) < MonoIconGeometry.MIN_INK_PERCENT)

        // 100 个像素里只有 1 个 alpha 为 9 的像素：可见占比 1%，算有可见墨迹
        val sparse = IntArray(100)
        sparse[0] = (9 shl 24)
        assertEquals(1, MonoIconGeometry.visiblePercent(sparse))
        assertTrue(MonoIconGeometry.hasVisiblePixels(sparse))
        assertTrue(MonoIconGeometry.hasAnyVisiblePixel(sparse))
        // alpha 为 8 的像素不计入可见
        val faint = IntArray(100)
        faint[0] = (8 shl 24)
        assertFalse(MonoIconGeometry.hasVisiblePixels(faint))
        assertFalse(MonoIconGeometry.hasAnyVisiblePixel(faint))
        assertFalse(MonoIconGeometry.hasVisiblePixels(IntArray(0)))
        assertEquals(0, MonoIconGeometry.visiblePercent(IntArray(0)))
    }

    @Test
    fun fitAlignsSquareGlyphToHeightAndCentersIt() {
        val plan = MonoIconGeometry.planFit(boxWidth = 50, boxHeight = 50, canvas = 100, targetHeight = 0)
        // 没有目标高度：按画布的 78% 自适应
        assertEquals(78f, plan.drawWidth, 0.001f)
        assertEquals(78f, plan.drawHeight, 0.001f)
        assertEquals(11f, plan.offsetX, 0.001f)
        assertEquals(11f, plan.offsetY, 0.001f)
    }

    @Test
    fun fitLimitsWideGlyphByCanvasWidth() {
        val plan = MonoIconGeometry.planFit(boxWidth = 200, boxHeight = 50, canvas = 100, targetHeight = 0)
        // 高度方向想放大到 78%，但宽度已顶到画布 100%，按宽度等比缩小
        assertEquals(100f, plan.drawWidth, 0.001f)
        assertEquals(25f, plan.drawHeight, 0.001f)
        assertEquals(0f, plan.offsetX, 0.001f)
        assertEquals(37.5f, plan.offsetY, 0.001f)
    }

    @Test
    fun fitUsesTargetHeightWhenGiven() {
        val plan = MonoIconGeometry.planFit(boxWidth = 100, boxHeight = 100, canvas = 100, targetHeight = 50)
        assertEquals(50f, plan.drawWidth, 0.001f)
        assertEquals(50f, plan.drawHeight, 0.001f)
        assertEquals(25f, plan.offsetX, 0.001f)
        assertEquals(25f, plan.offsetY, 0.001f)
    }

    @Test
    fun viewCanvasFollowsSystemDrawingSizeAndScale() {
        // 缩放系数为 1：画布等于系统的图标绘制尺寸
        assertEquals(70, MonoIconGeometry.viewCanvasPx(70, 1f))
        // 图标缩小到一半：画布放大一倍，落屏后仍是绘制尺寸
        assertEquals(140, MonoIconGeometry.viewCanvasPx(70, 0.5f))
        // 缩放系数过小或过大时按边界值参与换算，结果限定在 24..320
        assertEquals(320, MonoIconGeometry.viewCanvasPx(70, 0f))
        assertEquals(24, MonoIconGeometry.viewCanvasPx(70, 10f))
        assertEquals(24, MonoIconGeometry.viewCanvasPx(4, 1f))
    }

    @Test
    fun viewTargetHeightIsClampedToCanvas() {
        assertEquals(60, MonoIconGeometry.viewTargetHeightPx(70, 60))
        assertEquals(70, MonoIconGeometry.viewTargetHeightPx(200, 70))
        assertEquals(8, MonoIconGeometry.viewTargetHeightPx(4, 70))
    }

    @Test
    fun invalidIconScaleFallsBackToOne() {
        assertEquals(1f, MonoIconGeometry.validIconScale(null), 0f)
        assertEquals(1f, MonoIconGeometry.validIconScale(0.005f), 0f)
        assertEquals(1f, MonoIconGeometry.validIconScale(Float.NaN), 0f)
        assertEquals(1f, MonoIconGeometry.validIconScale(Float.POSITIVE_INFINITY), 0f)
        assertEquals(0.5f, MonoIconGeometry.validIconScale(0.5f), 0f)
    }

    @Test
    fun aodIconSizePrefersValidFieldThenDensityFallback() {
        // 字段缺失：按 16dp 与屏幕密度换算
        assertEquals(40, MonoIconGeometry.aodIconSizePx(2.5f, null))
        // 字段在 8..512 内：直接使用
        assertEquals(20, MonoIconGeometry.aodIconSizePx(2.5f, 20))
        // 字段越界：退回密度换算
        assertEquals(40, MonoIconGeometry.aodIconSizePx(2.5f, 4))
        assertEquals(40, MonoIconGeometry.aodIconSizePx(2.5f, 600))
        // 低密度下换算结果过小时抬到下限
        assertEquals(8, MonoIconGeometry.aodIconSizePx(0.1f, null))
    }

    @Test
    fun downsampleFiltersOnlyExactSupersampledSize() {
        // 恰好是「目标画布 × 3」：做方框下采样
        val boxed = MonoIconGeometry.planDownsample(width = 210, height = 210, targetCanvas = 70, factor = 3)
        assertTrue(boxed.boxFilter)
        assertEquals(70, boxed.width)
        assertEquals(70, boxed.height)
        // 已经是目标尺寸、尺寸不匹配或倍数为 1：保持原尺寸
        val asIs = MonoIconGeometry.planDownsample(width = 70, height = 70, targetCanvas = 70, factor = 3)
        assertFalse(asIs.boxFilter)
        assertEquals(70, asIs.width)
        assertEquals(70, asIs.height)
        val mismatch = MonoIconGeometry.planDownsample(width = 100, height = 70, targetCanvas = 70, factor = 3)
        assertFalse(mismatch.boxFilter)
        assertEquals(100, mismatch.width)
        assertEquals(70, mismatch.height)
        val single = MonoIconGeometry.planDownsample(width = 70, height = 70, targetCanvas = 70, factor = 1)
        assertFalse(single.boxFilter)
    }
}
