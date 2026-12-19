package io.github.hoerire.free.bubble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.bubble.ticker.TextRasterTiles

/** 滚动文字的位图切片：片数、每片宽度与可见范围。 */
class TextRasterTilesTest {
    @Test
    fun shortTextUsesSingleTile() {
        assertEquals(1, TextRasterTiles.tileCount(600f))
        assertEquals(602, TextRasterTiles.tileWidth(600f, 0))
    }

    @Test
    fun longTextSplitsIntoTiles() {
        // 2002px → 两片：1024 + 978
        assertEquals(2, TextRasterTiles.tileCount(2000f))
        assertEquals(1024, TextRasterTiles.tileWidth(2000f, 0))
        assertEquals(978, TextRasterTiles.tileWidth(2000f, 1))
        assertEquals(0, TextRasterTiles.tileWidth(2000f, 2))
    }

    @Test
    fun veryLongTextFallsBackToDirectDraw() {
        val limit = TextRasterTiles.TILE_PX * TextRasterTiles.MAX_TILES
        assertEquals(TextRasterTiles.MAX_TILES, TextRasterTiles.tileCount((limit - 2).toFloat()))
        assertEquals(0, TextRasterTiles.tileCount((limit + 100).toFloat()))
    }

    @Test
    fun visibleRangeOnlyCoversViewport() {
        // 三片，文字起点在 0：视口 [0,500) 只看第 0 片。
        assertEquals(0..0, TextRasterTiles.visibleTiles(0f, 0f, 500f, 3))
        // 视口 [900,1500)：第 0 片尾巴与第 1 片均可见。
        assertEquals(0..1, TextRasterTiles.visibleTiles(0f, 900f, 1500f, 3))
        // 已经滚过一段：起点 -1800，视口 [0,600) 落在第 1、2 片上。
        assertEquals(1..2, TextRasterTiles.visibleTiles(-1800f, 0f, 600f, 3))
    }

    @Test
    fun nothingVisibleReturnsEmptyRange() {
        // 整条文字已经滚出左边。
        assertTrue(TextRasterTiles.visibleTiles(-5000f, 0f, 600f, 3).isEmpty())
        // 整条文字还在右边之外。
        assertTrue(TextRasterTiles.visibleTiles(5000f, 0f, 600f, 3).isEmpty())
        // 没有切片。
        assertTrue(TextRasterTiles.visibleTiles(0f, 0f, 600f, 0).isEmpty())
    }
}
