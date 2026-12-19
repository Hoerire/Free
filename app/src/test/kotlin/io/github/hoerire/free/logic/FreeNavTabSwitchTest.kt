package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.navigation.TabSwitchSpec

class FreeNavTabSwitchTest {

    @Test
    fun transitionParametersStayFixed() {
        assertEquals(260, TabSwitchSpec.BASE_MS)
        assertEquals(55, TabSwitchSpec.PER_PAGE_MS)
        assertEquals(420, TabSwitchSpec.MAX_MS)
    }

    @Test
    fun adjacentSwitchUsesBaseDuration() {
        assertEquals(260, TabSwitchSpec.durationMs(currentPage = 0, targetPage = 1))
        assertEquals(260, TabSwitchSpec.durationMs(currentPage = 4, targetPage = 3))
    }

    @Test
    fun eachExtraPageAddsOneStep() {
        assertEquals(315, TabSwitchSpec.durationMs(currentPage = 0, targetPage = 2))
        assertEquals(370, TabSwitchSpec.durationMs(currentPage = 1, targetPage = 4))
    }

    @Test
    fun longestSwitchIsCappedAtMaximum() {
        assertEquals(420, TabSwitchSpec.durationMs(currentPage = 0, targetPage = 4))
        assertEquals(420, TabSwitchSpec.durationMs(currentPage = 4, targetPage = 0))
    }

    @Test
    fun samePageCountsAsAdjacent() {
        assertEquals(260, TabSwitchSpec.durationMs(currentPage = 2, targetPage = 2))
    }

    @Test
    fun durationOnlyDependsOnPageDistance() {
        for (currentPage in 0..4) {
            for (targetPage in 0..4) {
                val duration = TabSwitchSpec.durationMs(currentPage = currentPage, targetPage = targetPage)
                assertTrue(duration in 260..420)
                assertEquals(
                    TabSwitchSpec.durationMs(currentPage = targetPage, targetPage = currentPage),
                    duration,
                )
            }
        }
    }
}
