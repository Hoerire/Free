package io.github.hoerire.free.bubble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 超长文字的可见字符范围：只画与视口相交的那一段。 */
class TickerTextRangeTest {
    // 4 个字符，每个 10px：左缘 0 / 10 / 20 / 30，总宽 40。
    private val widths = floatArrayOf(0f, 10f, 20f, 30f, 40f)

    @Test
    fun coversCharactersInsideViewport() {
        assertEquals(0..2, TickerTextRange.visible(widths, 0f, 25f))
        assertEquals(1..3, TickerTextRange.visible(widths, 15f, 35f))
    }

    @Test
    fun partialCharacterAtEdgeStaysVisible() {
        // 视口只压住第 2 个字符的右半：它仍要画出来（由画布裁掉超出部分）。
        assertEquals(2..2, TickerTextRange.visible(widths, 21f, 29f))
    }

    @Test
    fun scrolledPastTextIsEmpty() {
        assertTrue(TickerTextRange.visible(widths, 100f, 200f).isEmpty())
        assertTrue(TickerTextRange.visible(widths, 40f, 60f).isEmpty())
    }

    @Test
    fun wholeTextVisibleWhenViewportCoversIt() {
        assertEquals(0..3, TickerTextRange.visible(widths, -50f, 1000f))
    }

    @Test
    fun degenerateInputIsEmpty() {
        assertTrue(TickerTextRange.visible(FloatArray(0), 0f, 10f).isEmpty())
        assertTrue(TickerTextRange.visible(floatArrayOf(0f), 0f, 10f).isEmpty())
        assertTrue(TickerTextRange.visible(widths, 20f, 20f).isEmpty())
    }
}
