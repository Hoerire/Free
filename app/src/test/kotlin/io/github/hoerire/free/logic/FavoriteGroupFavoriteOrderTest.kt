package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Test
import io.github.hoerire.free.logic.sidebar.FavoriteBuildVerdict
import io.github.hoerire.free.logic.sidebar.FavoriteGroupFavoriteOrder
import io.github.hoerire.free.logic.sidebar.FavoriteItemSpec

class FavoriteGroupFavoriteOrderTest {

    private fun spec(alias: String) = FavoriteItemSpec(alias, 2, false, 0, null, null)

    @Test
    fun sourcesAreReadOnceEachInPriorityOrder() {
        val calls = ArrayList<String>()
        val orders = FavoriteGroupFavoriteOrder.candidates(
            userXml = { calls.add("userXml"); listOf(spec("a")) },
            defaultResource = { calls.add("defaultResource"); listOf(spec("b")) },
            modulePinned = { calls.add("modulePinned"); listOf(spec("c")) },
        )
        assertEquals(listOf("userXml", "defaultResource", "modulePinned"), calls)
        assertEquals(listOf("userXml", "defaultResource", "modulePinned"), orders.map { it.source })
        assertEquals(listOf(true, false, false), orders.map { it.strictToolCheck })
        assertEquals(listOf("a", "b", "c"), orders.map { it.specs.single().alias })
    }

    @Test
    fun missingSourcesAreLeftOut() {
        val orders = FavoriteGroupFavoriteOrder.candidates(
            userXml = { null },
            defaultResource = { null },
            modulePinned = { listOf(spec("c")) },
        )
        assertEquals(listOf("modulePinned"), orders.map { it.source })
    }

    @Test
    fun incompleteToolsRejectOnlyTheStrictSource() {
        assertEquals(FavoriteBuildVerdict.REJECT, FavoriteGroupFavoriteOrder.verdict(missingTools = 1, builtCount = 3, strictToolCheck = true))
        assertEquals(FavoriteBuildVerdict.ACCEPT, FavoriteGroupFavoriteOrder.verdict(missingTools = 1, builtCount = 3, strictToolCheck = false))
    }

    @Test
    fun nothingBuiltMovesToTheNextSource() {
        assertEquals(FavoriteBuildVerdict.EMPTY, FavoriteGroupFavoriteOrder.verdict(missingTools = 2, builtCount = 0, strictToolCheck = false))
        assertEquals(FavoriteBuildVerdict.EMPTY, FavoriteGroupFavoriteOrder.verdict(missingTools = 0, builtCount = 0, strictToolCheck = true))
    }

    @Test
    fun completeBuildIsAccepted() {
        assertEquals(FavoriteBuildVerdict.ACCEPT, FavoriteGroupFavoriteOrder.verdict(missingTools = 0, builtCount = 2, strictToolCheck = true))
    }
}
