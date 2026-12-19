package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import io.github.hoerire.free.logic.sidebar.FavoriteGroupDefaultListCollector

class FavoriteGroupDefaultListTest {

    private fun attrs(vararg pairs: Pair<String, String>): HashMap<String, String> = HashMap(pairs.toMap())

    private fun item(collector: FavoriteGroupDefaultListCollector, type: String, body: String) {
        collector.onItemStart(attrs("type" to type))
        collector.onText(body)
        collector.onItemEnd()
    }

    @Test
    fun normalListIsPreferredOverTheOthers() {
        val collector = FavoriteGroupDefaultListCollector()
        collector.onListStart("exp")
        item(collector, "0", "exp_tool")
        collector.onListEnd()
        collector.onListStart("normal")
        item(collector, "0", "screen_shot")
        collector.onListEnd()
        assertEquals(listOf("screen_shot"), collector.result()?.map { it.alias })
        assertEquals(setOf("exp", "normal"), collector.keys())
        assertEquals(mapOf("exp" to 1, "normal" to 1), collector.sizes())
    }

    @Test
    fun firstNonEmptyListIsUsedWhenNormalIsMissing() {
        val collector = FavoriteGroupDefaultListCollector()
        collector.onListStart("exp")
        item(collector, "0", "a")
        item(collector, "0", "b")
        collector.onListEnd()
        collector.onListStart("light")
        item(collector, "0", "c")
        collector.onListEnd()
        assertEquals(listOf("a", "b"), collector.result()?.map { it.alias })
    }

    @Test
    fun textOutsideItemIsIgnored() {
        val collector = FavoriteGroupDefaultListCollector()
        collector.onListStart("normal")
        collector.onText("ignored")
        item(collector, "0", "screen_shot")
        collector.onListEnd()
        assertEquals("screen_shot", collector.result()?.single()?.alias)
    }

    @Test
    fun itemsOutsideAnyListGoToTheEmptyKey() {
        val collector = FavoriteGroupDefaultListCollector()
        item(collector, "0", "screen_shot")
        assertEquals(setOf(""), collector.keys())
        assertEquals("screen_shot", collector.result()?.single()?.alias)
    }

    @Test
    fun listTypeIsResetAfterTheListEnds() {
        val collector = FavoriteGroupDefaultListCollector()
        collector.onListStart("normal")
        collector.onListEnd()
        item(collector, "0", "screen_shot")
        assertEquals(setOf(""), collector.keys())
    }

    @Test
    fun itemsWithUnsupportedTypeAreDropped() {
        val collector = FavoriteGroupDefaultListCollector()
        item(collector, "7", "screen_shot")
        assertNull(collector.result())
    }
}
