package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.icon.MonoIconGlyphMask

/**
 * 区域生长去底的纯逻辑回归：
 * 1. 透明底图案直接沿用原始 alpha；
 * 2. 带底板的图标只保留被底板围住的图案：底板清透明，与底板同色的内部孔打透明，
 *    底板上的孤立杂点当碎点清掉；
 * 3. 填孔只填被图案围住的孔，已清掉的碎点不会被填回；
 * 4. 抠不出足够墨迹时返回 null，由调用方走后续候选；
 * 5. 底板调色板按覆盖 95% 取色；色差与覆盖率的口径。
 */
class MonoIconGlyphMaskTest {

    private val size = 12
    private val plate = 0xFFFF4040.toInt()
    private val ink = 0xFF2040FF.toInt()

    /** size×size 的红色底板，中间 4×4 蓝色图案；[overrides] 为「横坐标、纵坐标、颜色」。 */
    private fun plateWithGlyph(vararg overrides: Triple<Int, Int, Int>): IntArray {
        val pixels = IntArray(size * size) { plate }
        for (y in 4..7) {
            for (x in 4..7) {
                pixels[y * size + x] = ink
            }
        }
        for ((x, y, color) in overrides) {
            pixels[y * size + x] = color
        }
        return pixels
    }

    @Test
    fun transparentGlyphKeepsRawAlpha() {
        val width = 4
        val height = 4
        val pixels = IntArray(width * height)
        pixels[0] = 0xFF000000.toInt()
        pixels[5] = 0x80000000.toInt()
        pixels[15] = 0xFF112233.toInt()
        val mask = MonoIconGlyphMask.glyphMask(pixels, width, height)
        assertNotNull(mask)
        assertEquals(255, mask!![0])
        assertEquals(128, mask[5])
        assertEquals(255, mask[15])
        assertEquals(0, mask[1])
        assertEquals(0, mask[14])
    }

    @Test
    fun plateIsRemovedAndEnclosedGlyphIsKept() {
        // (5,5) 换回底板色：被图案围住的孔；(2,9) 是底板上的孤立杂点。
        val pixels = plateWithGlyph(Triple(5, 5, plate), Triple(2, 9, 0xFF20FF40.toInt()))
        val mask = MonoIconGlyphMask.glyphMask(pixels, size, size)
        assertNotNull(mask)
        var kept = 0
        for (y in 4..7) {
            for (x in 4..7) {
                val value = mask!![y * size + x]
                if (x == 5 && y == 5) {
                    // 与底板同色的内部孔：打透明
                    assertEquals(0, value)
                } else {
                    assertEquals(255, value)
                    kept++
                }
            }
        }
        assertEquals(15, kept)
        // 底板与碎点全部透明
        assertEquals(0, mask!![9 * size + 2])
        assertEquals(0, mask[0])
        assertEquals(0, mask[size * size - 1])
    }

    @Test
    fun fillHolesOnlyFillsHoleEnclosedByGlyph() {
        val pixels = plateWithGlyph(Triple(5, 5, plate), Triple(2, 9, 0xFF20FF40.toInt()))
        val mask = MonoIconGlyphMask.glyphMask(pixels, size, size, fillHoles = true)
        assertNotNull(mask)
        // 被图案围住的孔填实
        assertEquals(255, mask!![5 * size + 5])
        // 已清掉的碎点与画布边缘连通，保持透明
        assertEquals(0, mask[9 * size + 2])
        assertEquals(0, mask[0])
    }

    @Test
    fun returnsNullWhenNothingIsExtracted() {
        val plateOnly = IntArray(size * size) { plate }
        assertNull(MonoIconGlyphMask.glyphMask(plateOnly, size, size))
        assertNull(MonoIconGlyphMask.glyphMask(plateOnly, 0, size))
    }

    @Test
    fun paletteCoversBackgroundUpToNinetyFivePercent() {
        val colorA = 0xFF102030.toInt()
        val colorB = 0xFF200000.toInt()
        fun background(countA: Int, countB: Int): Pair<IntArray, BooleanArray> {
            val pixels = IntArray(countA + countB) { index -> if (index < countA) colorA else colorB }
            return pixels to BooleanArray(countA + countB) { true }
        }
        // 占 95% 的主色已经达标，不再取次要颜色
        val (enough, enoughFlags) = background(95, 5)
        assertEquals(listOf(colorA), MonoIconGlyphMask.backgroundPalette(enough, enoughFlags))
        // 主色只占 94% 时要继续取次要颜色
        val (short, shortFlags) = background(94, 6)
        assertEquals(listOf(colorA, colorB), MonoIconGlyphMask.backgroundPalette(short, shortFlags))
        // 没有背景像素时没有调色板
        assertTrue(MonoIconGlyphMask.backgroundPalette(short, BooleanArray(100)).isEmpty())
    }

    @Test
    fun colorDistanceIsLargestChannelDifference() {
        assertEquals(0, MonoIconGlyphMask.colorDistance(0xFF101010.toInt(), 0xFF101010.toInt()))
        assertEquals(255, MonoIconGlyphMask.colorDistance(0xFFFF0000.toInt(), 0xFF0000FF.toInt()))
        assertEquals(16, MonoIconGlyphMask.colorDistance(0xFF102030.toInt(), 0xFF203040.toInt()))
    }

    @Test
    fun coveragePercentCountsFullyOpaquePixelsOnly() {
        assertEquals(0, MonoIconGlyphMask.coveragePercent(IntArray(0)))
        val pixels = IntArray(10)
        for (index in 0 until 5) pixels[index] = 0xFF000000.toInt()
        for (index in 5 until 10) pixels[index] = 0xF9000000.toInt()
        assertEquals(50, MonoIconGlyphMask.coveragePercent(pixels))
    }
}
