package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.ticker.StatusScrollTextLayout
import io.github.hoerire.free.logic.ticker.StatusScrollWidthTable

class StatusScrollTextLayoutTest {
    @Test
    fun lazyMeasurementStartsAtTwoHundredFiftySixChars() {
        assertFalse(StatusScrollTextLayout.usesLazyWidth(255))
        assertTrue(StatusScrollTextLayout.usesLazyWidth(256))
    }

    @Test
    fun contentWidthDropsPaddingAndIconSlot() {
        assertEquals(474, StatusScrollTextLayout.contentWidth(500, 6, 20))
        // 扣除后不足 1 时取 1。
        assertEquals(1, StatusScrollTextLayout.contentWidth(10, 20, 5))
    }

    @Test
    fun baselineCentersGlyphsVertically() {
        assertEquals(23f, StatusScrollTextLayout.baselineY(40, -10f, 4f), 0.001f)
    }

    @Test
    fun surrogateSafeRangeKeepsPairsWhole() {
        val text = "a\uD83D\uDE00b"
        // 起点落在低代理上：向前并入它的高代理。
        assertEquals(1..3, StatusScrollTextLayout.surrogateSafeRange(text, 2, 4))
        // 末字符是高代理：向后并入它的低代理。
        assertEquals(0..2, StatusScrollTextLayout.surrogateSafeRange(text, 0, 2))
        // 边界已经落在代理对之外时不变。
        assertEquals(0..0, StatusScrollTextLayout.surrogateSafeRange(text, 0, 1))
        assertEquals(3..3, StatusScrollTextLayout.surrogateSafeRange(text, 3, 4))
    }

    @Test
    fun widthTableMeasuresChunkByChunkUntilCovered() {
        val table = StatusScrollWidthTable(600)
        // 至少量完第一块，才能判断「要不要滚」。
        assertEquals(256, table.pendingCountFor(0f))
        table.appendChunk(FloatArray(256) { 1f })
        assertEquals(256, table.indexed)
        assertEquals(256f, table.coveredWidth, 0f)
        assertEquals(0, table.pendingCountFor(100f))
        assertEquals(256, table.pendingCountFor(256.5f))
        table.appendChunk(FloatArray(256) { 1f })
        assertEquals(512, table.indexed)
        // 最后一块只量剩余的字符。
        assertEquals(88, table.pendingCountFor(10_000f))
        table.appendChunk(FloatArray(88) { 1f })
        assertTrue(table.isComplete)
        assertEquals(600f, table.coveredWidth, 0f)
        assertEquals(600f, table.widths()[600], 0f)
        assertEquals(0, table.pendingCountFor(Float.MAX_VALUE))
    }

    @Test
    fun widthTableSumsFractionalWidthsInOrder() {
        val table = StatusScrollWidthTable(3)
        table.appendChunk(floatArrayOf(0.5f, 0.25f))
        table.appendChunk(floatArrayOf(2f))
        assertEquals(0.75f, table.widths()[2], 0f)
        assertEquals(2.75f, table.coveredWidth, 0f)
    }

    @Test
    fun widthTableOfEmptyTextHasNothingToMeasure() {
        val table = StatusScrollWidthTable(0)
        assertEquals(0, table.pendingCountFor(1f))
        assertTrue(table.isComplete)
        assertEquals(0f, table.coveredWidth, 0f)
    }
}
