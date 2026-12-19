package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.icon.MonoIconMaskShape

/**
 * alpha 掩码整形与形状判定的纯逻辑回归：
 * 1. 透明底图案直接沿用原始 alpha，不透明覆盖率达到上限时交给带底板链路；
 * 2. 填孔只填被轮廓围住的透明连通域（4 邻接），阈值与填充值可指定；
 * 3. 包围盒填充率相对墨迹自身的包围盒计算；
 * 4. 整块底板需要同时满足实心与铺满画布，带边距的实心图案不算；
 * 5. 负片提取只返回底板内部的透明挖空，外缘抗锯齿不参与。
 */
class MonoIconMaskShapeTest {

    private val opaque = 0xFF000000.toInt()
    private val clear = 0x00000000

    /** width×height 的像素数组：底色为 [background]，[ink] 位置的像素为 [inkColor]。 */
    private fun canvas(
        width: Int,
        height: Int,
        background: Int = clear,
        ink: Set<Pair<Int, Int>> = emptySet(),
        inkColor: Int = opaque,
    ): IntArray =
        IntArray(width * height) { index ->
            if (Pair(index % width, index / width) in ink) inkColor else background
        }

    /** 闭区间矩形内的全部坐标。 */
    private fun rect(x0: Int, y0: Int, x1: Int, y1: Int): Set<Pair<Int, Int>> =
        (y0..y1).flatMap { y -> (x0..x1).map { x -> x to y } }.toSet()

    private fun alphaOf(pixels: IntArray): IntArray = pixels.map { it ushr 24 }.toIntArray()

    @Test
    fun transparentGlyphKeepsRawAlpha() {
        // 5×5 的环：不透明 8 / 25，低于覆盖率上限
        val ring = rect(1, 1, 3, 3) - (2 to 2)
        val pixels = canvas(5, 5, ink = ring, inkColor = 0xFF112233.toInt())
        val mask = requireNotNull(MonoIconMaskShape.transparentGlyphMask(pixels, 5, 5))
        assertEquals(25, mask.size)
        assertEquals(255, mask[5 + 1])
        // 不填孔时中心保持透明
        assertEquals(0, mask[2 * 5 + 2])
        assertEquals(0, mask[0])
        val filled = requireNotNull(MonoIconMaskShape.transparentGlyphMask(pixels, 5, 5, fillHoles = true))
        assertEquals(255, filled[2 * 5 + 2])
        assertEquals(0, filled[0])
        // 输入不被修改
        assertEquals(0xFF112233.toInt(), pixels[5 + 1])
    }

    @Test
    fun transparentGlyphCoverageBoundaryIsSeventyPercent() {
        // 10×10：69 个不透明像素仍是透明底图案，70 个则交给带底板链路
        val sparse = (0 until 69).map { (it % 10) to (it / 10) }.toSet()
        assertNotNull(MonoIconMaskShape.transparentGlyphMask(canvas(10, 10, ink = sparse), 10, 10))
        val dense = (0 until 70).map { (it % 10) to (it / 10) }.toSet()
        assertNull(MonoIconMaskShape.transparentGlyphMask(canvas(10, 10, ink = dense), 10, 10))
        // alpha 249 不计入不透明覆盖率，但保留在掩码里
        val faint = requireNotNull(
            MonoIconMaskShape.transparentGlyphMask(canvas(10, 10, background = 0xF9FFFFFF.toInt()), 10, 10),
        )
        assertEquals(249, faint[0])
    }

    @Test
    fun transparentGlyphRejectsInvalidSizes() {
        assertNull(MonoIconMaskShape.transparentGlyphMask(IntArray(4), 0, 4))
        assertNull(MonoIconMaskShape.transparentGlyphMask(IntArray(4), 4, 0))
        assertNull(MonoIconMaskShape.transparentGlyphMask(IntArray(3), 2, 2))
        // 数组比画布大时只取前 width×height 个像素
        assertEquals(4, MonoIconMaskShape.transparentGlyphMask(IntArray(8), 2, 2)?.size)
    }

    @Test
    fun enclosedHolesAreFilledAndBorderConnectedOnesStay() {
        val sealed = intArrayOf(
            255, 255, 255,
            255, 0, 255,
            255, 255, 0,
        )
        assertSame(sealed, MonoIconMaskShape.fillEnclosedTransparent(sealed, 3, 3))
        // 中心孔的 4 个邻接都是墨迹：对角的透明像素不构成连通，照常填实
        assertEquals(255, sealed[4])
        // 位于画布边角的透明像素保持透明
        assertEquals(0, sealed[8])

        val leaking = intArrayOf(
            255, 255, 255,
            0, 0, 255,
            255, 255, 255,
        )
        MonoIconMaskShape.fillEnclosedTransparent(leaking, 3, 3)
        // 与画布边界连通的透明区域不填
        assertEquals(0, leaking[3])
        assertEquals(0, leaking[4])
        assertEquals(255, leaking[5])
    }

    @Test
    fun fillUsesGivenThresholdAndAlpha() {
        fun hole(): IntArray = intArrayOf(255, 255, 255, 255, 5, 255, 255, 255, 255)
        // 默认阈值 8：alpha 5 视为透明孔，填成 255
        assertEquals(255, MonoIconMaskShape.fillEnclosedTransparent(hole(), 3, 3)[4])
        // 阈值 4：alpha 5 算墨迹，不填
        assertEquals(5, MonoIconMaskShape.fillEnclosedTransparent(hole(), 3, 3, transparentThreshold = 4)[4])
        // 填充值可指定
        assertEquals(200, MonoIconMaskShape.fillEnclosedTransparent(hole(), 3, 3, fillAlpha = 200)[4])
    }

    @Test
    fun fillHandlesDegenerateAndUndersizedInputs() {
        val single = intArrayOf(0)
        assertSame(single, MonoIconMaskShape.fillEnclosedTransparent(single, 1, 1))
        assertEquals(0, single[0])
        // 单列的每个像素都在画布边界上：没有内部孔，透明像素保持透明
        val column = intArrayOf(255, 0, 255, 0, 255)
        assertSame(column, MonoIconMaskShape.fillEnclosedTransparent(column, 1, 5))
        assertEquals(0, column[1])
        assertEquals(0, column[3])
        // 尺寸不合法或数组不足时原样返回
        val untouched = intArrayOf(0, 0, 0)
        assertSame(untouched, MonoIconMaskShape.fillEnclosedTransparent(untouched, 0, 3))
        assertSame(untouched, MonoIconMaskShape.fillEnclosedTransparent(untouched, 2, 2))
        assertEquals(0, untouched[1])
    }

    @Test
    fun bboxFillPercentIsRelativeToInkBbox() {
        // 透明留白不计入：画布中间的 4×4 实心块填充率为 100
        val block = rect(3, 3, 6, 6)
        assertEquals(100, MonoIconMaskShape.bboxFillPercent(canvas(10, 10, ink = block), 10, 10))
        // 5×5 菱形：13 / 25
        val diamond = setOf(
            2 to 0,
            1 to 1, 2 to 1, 3 to 1,
            0 to 2, 1 to 2, 2 to 2, 3 to 2, 4 to 2,
            1 to 3, 2 to 3, 3 to 3,
            2 to 4,
        )
        assertEquals(52, MonoIconMaskShape.bboxFillPercent(canvas(5, 5, ink = diamond), 5, 5))
        assertEquals(0, MonoIconMaskShape.bboxFillPercent(canvas(5, 5), 5, 5))
        assertEquals(0, MonoIconMaskShape.bboxFillPercent(IntArray(3), 2, 2))
        assertEquals(0, MonoIconMaskShape.bboxFillPercent(IntArray(4), 0, 4))
    }

    @Test
    fun fillPercentHonoursAlphaThreshold() {
        // alpha 150 的像素：默认阈值 8 下可见，阈值 150 下不可见
        val faint = canvas(4, 4, background = 0x96FFFFFF.toInt())
        assertEquals(100, MonoIconMaskShape.bboxFillPercent(faint, 4, 4))
        assertEquals(0, MonoIconMaskShape.bboxFillPercent(faint, 4, 4, alphaThreshold = 150))
        assertEquals(100, MonoIconMaskShape.bboxFillPercent(faint, 4, 4, alphaThreshold = 149))
    }

    @Test
    fun solidGlyphDependsOnBboxFillThreshold() {
        val block = canvas(10, 10, ink = rect(3, 3, 6, 6))
        assertTrue(MonoIconMaskShape.isSolidGlyph(block, 10, 10))
        val diamond = canvas(5, 5, ink = setOf(2 to 0, 2 to 4, 0 to 2, 4 to 2, 2 to 2, 1 to 1, 3 to 1, 1 to 3, 3 to 3))
        assertEquals(36, MonoIconMaskShape.bboxFillPercent(diamond, 5, 5))
        assertFalse(MonoIconMaskShape.isSolidGlyph(diamond, 5, 5))
        assertTrue(MonoIconMaskShape.isSolidGlyph(diamond, 5, 5, thresholdPercent = 36))
        assertFalse(MonoIconMaskShape.isSolidGlyph(diamond, 5, 5, thresholdPercent = 37))
        val faint = canvas(10, 10, ink = rect(3, 3, 6, 6), inkColor = 0x96FFFFFF.toInt())
        assertTrue(MonoIconMaskShape.isSolidGlyph(faint, 10, 10))
        assertFalse(MonoIconMaskShape.isSolidGlyph(faint, 10, 10, alphaThreshold = 150))
    }

    @Test
    fun circleIsSolidAndCountsAsBackdropPlate() {
        // 20×20 的实心圆：填充率约 78.5%，高于实心阈值
        val circle = (0 until 20).flatMap { y ->
            (0 until 20).map { x -> x to y }.filter { (x, y) ->
                val dx = x + 0.5 - 10.0
                val dy = y + 0.5 - 10.0
                dx * dx + dy * dy <= 100.0
            }
        }.toSet()
        val pixels = canvas(20, 20, ink = circle)
        val fill = MonoIconMaskShape.bboxFillPercent(pixels, 20, 20)
        assertTrue("fill=" + fill, fill in 77..80)
        assertTrue(MonoIconMaskShape.isSolidGlyph(pixels, 20, 20))
        assertTrue(MonoIconMaskShape.isBackdropPlateMask(alphaOf(pixels), 20, 20))
        assertTrue(MonoIconMaskShape.isBackdropPlatePixels(pixels, 20, 20))
    }

    @Test
    fun backdropPlateNeedsBothSolidityAndCanvasSpan() {
        assertTrue(MonoIconMaskShape.isBackdropPlateMask(IntArray(100) { 255 }, 10, 10))
        // 实心但带边距：跨度 60% < 80%，是前景图案而不是底板
        val margin = canvas(10, 10, ink = rect(2, 2, 7, 7))
        assertTrue(MonoIconMaskShape.isSolidGlyph(margin, 10, 10))
        assertFalse(MonoIconMaskShape.isBackdropPlateMask(alphaOf(margin), 10, 10))
        // 跨度正好 80%：按边界值放行；阈值提高到 90% 则拦下
        val wide = canvas(10, 10, ink = rect(1, 1, 8, 8))
        assertTrue(MonoIconMaskShape.isBackdropPlateMask(alphaOf(wide), 10, 10))
        assertFalse(MonoIconMaskShape.isBackdropPlateMask(alphaOf(wide), 10, 10, minSpanPercent = 90))
        // 铺满画布但不实心（棋盘格）：不是底板
        val checker = (0 until 100).map { (it % 10) to (it / 10) }.filter { (x, y) -> (x + y) % 2 == 0 }.toSet()
        assertFalse(MonoIconMaskShape.isBackdropPlateMask(alphaOf(canvas(10, 10, ink = checker)), 10, 10))
        // 高度铺满、宽度只有 70% 的竖长图案
        val tall = canvas(10, 10, ink = rect(2, 0, 8, 9))
        assertTrue(MonoIconMaskShape.isSolidGlyph(tall, 10, 10))
        assertFalse(MonoIconMaskShape.isBackdropPlateMask(alphaOf(tall), 10, 10))
        assertFalse(MonoIconMaskShape.isBackdropPlateMask(IntArray(50), 10, 10))
        assertFalse(MonoIconMaskShape.isBackdropPlateMask(IntArray(50), 0, 5))
    }

    @Test
    fun backdropPlatePixelVersionReadsAlphaOnly() {
        // RGB 与判定无关：透明像素即使带颜色也不可见
        assertFalse(MonoIconMaskShape.isBackdropPlatePixels(IntArray(100) { 0x00FF0000 }, 10, 10))
        val faint = IntArray(100) { 0x0AFF0000 }
        assertTrue(MonoIconMaskShape.isBackdropPlatePixels(faint, 10, 10))
        assertFalse(MonoIconMaskShape.isBackdropPlatePixels(faint, 10, 10, alphaThreshold = 10))
        assertEquals(
            MonoIconMaskShape.isBackdropPlateMask(alphaOf(faint), 10, 10),
            MonoIconMaskShape.isBackdropPlatePixels(faint, 10, 10),
        )
        assertFalse(MonoIconMaskShape.isBackdropPlatePixels(IntArray(50), 10, 10))
        assertFalse(MonoIconMaskShape.isBackdropPlatePixels(IntArray(50), 0, 5))
    }

    @Test
    fun negativePlateReturnsTheCutOutGlyph() {
        // 10×10 不透明底板，中间 4×4 透明挖空
        val plate = canvas(10, 10, background = opaque, ink = rect(3, 3, 6, 6), inkColor = clear)
        val glyph = requireNotNull(MonoIconMaskShape.extractNegativePlateGlyph(alphaOf(plate), 10, 10))
        assertEquals(16, glyph.count { it != 0 })
        assertEquals(255, glyph[4 * 10 + 4])
        // 底板与挖空以外的位置都是 0
        assertEquals(0, glyph[0])
        assertEquals(0, glyph[4 * 10 + 2])
        // 输入不被修改
        assertEquals(0, plate[4 * 10 + 4])
    }

    @Test
    fun negativePlateInvertsPartialAlphaInsideThePlate() {
        val alpha = IntArray(100) { 255 }
        for (y in 3..6) for (x in 3..6) alpha[y * 10 + x] = 0
        // 挖空边缘的半透明像素：255 - 100 = 155
        alpha[4 * 10 + 4] = 100
        val glyph = requireNotNull(MonoIconMaskShape.extractNegativePlateGlyph(alpha, 10, 10))
        assertEquals(155, glyph[4 * 10 + 4])
        assertEquals(255, glyph[4 * 10 + 5])
        assertEquals(16, glyph.count { it != 0 })
    }

    @Test
    fun negativePlateIgnoresAntialiasedOuterEdge() {
        // 20×20：外圈 alpha 100 的抗锯齿边缘与画布边界连通，不会被反转成描边
        val alpha = IntArray(400) { index ->
            val x = index % 20
            val y = index / 20
            when {
                x == 0 || x == 19 || y == 0 || y == 19 -> 100
                x in 8..11 && y in 8..11 -> 0
                else -> 255
            }
        }
        val glyph = requireNotNull(MonoIconMaskShape.extractNegativePlateGlyph(alpha, 20, 20))
        assertEquals(16, glyph.count { it != 0 })
        assertEquals(255, glyph[8 * 20 + 8])
        // 外圈与底板都不输出
        assertEquals(0, glyph[0])
        assertEquals(0, glyph[20 + 1])
        assertEquals(0, glyph[3 * 20 + 3])
    }

    @Test
    fun negativePlateRejectsPlatesWithoutEnoughHoles() {
        val solid = IntArray(100) { 255 }
        assertNull(MonoIconMaskShape.extractNegativePlateGlyph(solid, 10, 10))
        // 1 个透明像素：占包围盒 1%，低于 2%
        val pin = solid.copyOf().also { it[44] = 0 }
        assertNull(MonoIconMaskShape.extractNegativePlateGlyph(pin, 10, 10))
        // 2 个透明像素：2%，达到下限
        val two = pin.copyOf().also { it[45] = 0 }
        assertEquals(2, requireNotNull(MonoIconMaskShape.extractNegativePlateGlyph(two, 10, 10)).count { it != 0 })
    }

    @Test
    fun negativePlateRejectsNarrowPlateAndWideSoftEdge() {
        // 底板只占 8 / 10 宽：跨度 80% < 90%
        val narrow = IntArray(100) { index -> if (index % 10 < 8) 255 else 0 }
        assertNull(MonoIconMaskShape.extractNegativePlateGlyph(narrow, 10, 10))
        // 不透明边框围住的透明区域按负片处理：返回的就是 6×6 的挖空部分
        val frame = IntArray(100) { index ->
            val x = index % 10
            val y = index / 10
            if (x < 2 || x > 7 || y < 2 || y > 7) 255 else 0
        }
        assertEquals(36, requireNotNull(MonoIconMaskShape.extractNegativePlateGlyph(frame, 10, 10)).count { it != 0 })
        // 3 像素宽的半透明边带与边界连通：其余内部区域只占 49%，够不上实心底板率
        val soft = IntArray(400) { index ->
            val x = index % 20
            val y = index / 20
            when {
                x < 3 || x > 16 || y < 3 || y > 16 -> 100
                x in 8..11 && y in 8..11 -> 0
                else -> 255
            }
        }
        assertNull(MonoIconMaskShape.extractNegativePlateGlyph(soft, 20, 20))
        // 全透明、数组不足、尺寸不合法
        assertNull(MonoIconMaskShape.extractNegativePlateGlyph(IntArray(100), 10, 10))
        assertNull(MonoIconMaskShape.extractNegativePlateGlyph(IntArray(50), 10, 10))
        assertNull(MonoIconMaskShape.extractNegativePlateGlyph(IntArray(50), 0, 5))
    }

    @Test
    fun maskThresholdsKeepTheirValues() {
        assertEquals(255, MonoIconMaskShape.HOLE_FILL_ALPHA)
        assertEquals(70, MonoIconMaskShape.GLYPH_COVERAGE_PERCENT)
        assertEquals(76, MonoIconMaskShape.SOLID_GLYPH_PERCENT)
        assertEquals(80, MonoIconMaskShape.BACKDROP_PLATE_MIN_SPAN_PERCENT)
        assertEquals(90, MonoIconMaskShape.NEGATIVE_PLATE_MIN_SPAN_PERCENT)
        assertEquals(2, MonoIconMaskShape.NEGATIVE_PLATE_MIN_HOLE_PERCENT)
    }
}
