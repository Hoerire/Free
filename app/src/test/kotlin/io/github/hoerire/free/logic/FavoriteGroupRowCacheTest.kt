package io.github.hoerire.free.logic

import io.github.hoerire.free.logic.sidebar.FavoriteRowLine.Entry
import io.github.hoerire.free.logic.sidebar.FavoriteRowLine.Title
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.sidebar.FavoriteRowsDecode
import io.github.hoerire.free.logic.sidebar.FavoriteGroupRowCache
import io.github.hoerire.free.logic.sidebar.FavoriteRowsEncoder

class FavoriteGroupRowCacheTest {

    private fun decode(vararg lines: String, now: Long = 2000L): FavoriteRowsDecode? =
        FavoriteGroupRowCache.decode(lines.toList(), now)

    @Test
    fun entriesBelongToTheSectionStartedByThePreviousTitle() {
        val encoder = FavoriteRowsEncoder()
        encoder.addTitle("收藏", "ALL_APP_TABLE_TOOL")
        encoder.addEntry("screen_shot")
        encoder.addEntry("com.a#com.a.Main")
        encoder.addTitle("最近", "")
        encoder.addEntry("com.b#com.b.Main")
        val body = encoder.encode()
        assertEquals(
            "T\t收藏\tALL_APP_TABLE_TOOL\nF\tscreen_shot\nF\tcom.a#com.a.Main\nT\t最近\t\nR\tcom.b#com.b.Main",
            body,
        )
        val decoded =
            decode(*FavoriteGroupRowCache.fileContent(1000L, body).split('\n').toTypedArray()) as FavoriteRowsDecode.Valid
        assertEquals(
            listOf(
                Title("收藏", "ALL_APP_TABLE_TOOL"),
                Entry("screen_shot", favorite = true),
                Entry("com.a#com.a.Main", favorite = true),
                Title("最近", ""),
                Entry("com.b#com.b.Main", favorite = false),
            ),
            decoded.lines,
        )
    }

    @Test
    fun entriesBeforeAnyTitleAreFavorites() {
        val encoder = FavoriteRowsEncoder()
        encoder.addEntry("screen_shot")
        val decoded =
            decode(*FavoriteGroupRowCache.fileContent(1000L, encoder.encode()).split('\n').toTypedArray()) as
                FavoriteRowsDecode.Valid
        assertEquals(listOf(Entry("screen_shot", favorite = true)), decoded.lines)
    }

    @Test
    fun fileContentPutsHeaderAndTimeFirst() {
        assertEquals("free-panel-rows-v1\n42\nF\ta", FavoriteGroupRowCache.fileContent(42L, "F\ta"))
    }

    @Test
    fun contentAtTheTtlBoundaryIsStillValid() {
        val savedAt = 1000L
        val decoded = decode("free-panel-rows-v1", savedAt.toString(), "F\ta", now = savedAt + FavoriteGroupRowCache.TTL_MS)
        assertTrue(decoded is FavoriteRowsDecode.Valid)
    }

    @Test
    fun expiredContentReportsItsAge() {
        val savedAt = 1000L
        val expiredAt = savedAt + FavoriteGroupRowCache.TTL_MS + 1
        val decoded = decode("free-panel-rows-v1", savedAt.toString(), "F\ta", now = expiredAt)
        assertEquals(FavoriteRowsDecode.Expired(expiredAt - savedAt), decoded)
    }

    @Test
    fun decodingRejectsForeignHeaderShortContentAndBrokenTime() {
        assertNull(decode("other", "1", "F\ta"))
        assertNull(decode("free-panel-rows-v1", "1"))
        assertNull(decode("free-panel-rows-v1", "x", "F\ta"))
    }

    @Test
    fun unrecognizedLinesAreSkipped() {
        val decoded = decode(
            "free-panel-rows-v1", "1000", "X\tfoo", "noTab", "\tmissingKind", "F\tcom.a",
        ) as FavoriteRowsDecode.Valid
        assertEquals(listOf(Entry("com.a", favorite = true)), decoded.lines)
    }

    @Test
    fun minimumRowCountIsThree() {
        assertEquals(3, FavoriteGroupRowCache.MIN_ROWS)
    }
}
