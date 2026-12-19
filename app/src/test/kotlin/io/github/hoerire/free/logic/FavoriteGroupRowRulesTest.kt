package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.sidebar.FavoriteGroupTitles
import io.github.hoerire.free.logic.sidebar.FavoriteGroupRowRules

class FavoriteGroupRowRulesTest {

    private class Row(val alias: String?, val pkg: String?, val title: Boolean = false, val app: Boolean = true)

    private val rows = listOf(Row("a", "com.a"), Row("b", "com.b"), Row(null, null, title = true))

    @Test
    fun emptyHiddenListReturnsSameInstanceWithoutReadingPackages() {
        var reads = 0
        val kept = FavoriteGroupRowRules.dropHidden(rows, emptyList()) { reads++; (it as Row?)?.pkg }
        assertSame(rows, kept.rows)
        assertEquals(0, reads)
        assertEquals(0, kept.dropped)
    }

    @Test
    fun hiddenPackagesAreDroppedAndCounted() {
        val kept = FavoriteGroupRowRules.dropHidden(rows, listOf("com.b")) { (it as Row?)?.pkg }
        assertEquals(listOf("a", null), kept.rows.map { (it as Row?)?.alias })
        assertEquals(1, kept.dropped)
    }

    @Test
    fun rowsWithoutPackageAreKept() {
        val titleOnly = listOf(Row(null, null, title = true))
        val kept = FavoriteGroupRowRules.dropHidden(titleOnly, listOf("com.b")) { (it as Row?)?.pkg }
        assertEquals(1, kept.rows.size)
    }

    @Test
    fun emptyWhitelistDropsEverythingWithoutReadingAliases() {
        var reads = 0
        val kept = FavoriteGroupRowRules.keepByAlias(rows, emptyList()) { reads++; (it as Row?)?.alias }
        assertTrue(kept.isEmpty())
        assertEquals(0, reads)
    }

    @Test
    fun whitelistKeepsOriginalOrderAndRowsWithoutAlias() {
        val kept = FavoriteGroupRowRules.keepByAlias(rows, listOf("a", "b")) { (it as Row?)?.alias }
        assertEquals(listOf("a", "b", null), kept.map { (it as Row?)?.alias })
        val narrower = FavoriteGroupRowRules.keepByAlias(rows, listOf("a")) { (it as Row?)?.alias }
        assertEquals(listOf("a", null), narrower.map { (it as Row?)?.alias })
    }

    @Test
    fun titlesWithoutFollowingAppRowAreDropped() {
        val drop = { items: List<Row> ->
            FavoriteGroupRowRules.dropEmptyTitles(items, isTitle = { it.title }, isApp = { it?.app == true })
        }
        val title = Row(null, null, title = true, app = false)
        val tool = Row("tool", null, app = false)
        val app = Row("a", "com.a")
        assertEquals(listOf(title, app), drop(listOf(title, title, app)))
        assertEquals(listOf(title, app), drop(listOf(title, app)))
        assertEquals(listOf(tool), drop(listOf(title, tool)))
        assertTrue(drop(listOf(title)).isEmpty())
        assertTrue(drop(listOf(title, title)).isEmpty())
        assertEquals(listOf(app, title, app), drop(listOf(app, title, app)))
    }

    @Test
    fun contentComparisonStopsAtFirstDifference() {
        var signatures = 0
        val signature: (Any?) -> String = { signatures++; it.toString() }
        assertFalse(FavoriteGroupRowRules.contentMatches(listOf("a", "b", "c"), listOf("a", "x", "c"), signature))
        // 前两项各比对一次（4 次读取），第二项不等即返回，第三项不再读取。
        assertEquals(4, signatures)
        assertFalse(FavoriteGroupRowRules.contentMatches(listOf("a"), listOf("a", "b"), signature))
        // 长度不等时不读取任何签名。
        assertEquals(4, signatures)
        assertTrue(FavoriteGroupRowRules.contentMatches(listOf("a", "b"), listOf("a", "b"), signature))
        assertEquals(8, signatures)
    }

    @Test
    fun systemRowsNeedMoreThanOneRowAndTwoTitles() {
        assertTrue(FavoriteGroupRowRules.adoptsSystemRows(rowCount = 2, titleCount = 2))
        assertTrue(FavoriteGroupRowRules.adoptsSystemRows(rowCount = 6, titleCount = 3))
        assertFalse(FavoriteGroupRowRules.adoptsSystemRows(rowCount = 1, titleCount = 2))
        assertFalse(FavoriteGroupRowRules.adoptsSystemRows(rowCount = 6, titleCount = 1))
        assertFalse(FavoriteGroupRowRules.adoptsSystemRows(rowCount = 6, titleCount = 0))
    }

    @Test
    fun titleRenamesDependOnWhetherAFavoriteSectionExists() {
        assertEquals(
            listOf(0 to "收藏", 1 to "最近"),
            FavoriteGroupRowRules.titleRenames(hasFavoriteSection = true),
        )
        assertEquals(listOf(0 to "最近"), FavoriteGroupRowRules.titleRenames(hasFavoriteSection = false))
    }

    @Test
    fun recentSectionIsDetectedFromTitleText() {
        assertTrue(FavoriteGroupTitles.startsRecent("最近"))
        assertTrue(FavoriteGroupTitles.startsRecent("我的最近"))
        assertFalse(FavoriteGroupTitles.startsRecent(FavoriteGroupTitles.FAVORITE))
    }
}
