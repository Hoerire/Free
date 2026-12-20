package io.github.hoerire.free.logic.navigation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.navigation.TabScrubRules
import io.github.hoerire.free.logic.navigation.TabSwitchSpec

// ==== 来源：logic/FreeNavTabScrubTest.kt ====
class FreeNavTabScrubTest {
    private val lastPage = 4

    @Test
    fun integerProgressLandsOnPageStart() {
        for (page in 0..lastPage) {
            val position = TabScrubRules.position(progress = page.toFloat(), lastPage = lastPage)
            assertEquals(page, position.page)
            assertEquals(0f, position.offsetFraction, 0f)
        }
    }

    @Test
    fun progressBelowHalfPageKeepsPositiveOffset() {
        val position = TabScrubRules.position(progress = 2.25f, lastPage = lastPage)
        assertEquals(2, position.page)
        assertEquals(0.25f, position.offsetFraction, 0f)
    }

    @Test
    fun progressAboveHalfPageBecomesNegativeOffsetOfNextPage() {
        val position = TabScrubRules.position(progress = 2.75f, lastPage = lastPage)
        assertEquals(3, position.page)
        assertEquals(-0.25f, position.offsetFraction, 0f)
    }

    @Test
    fun halfPageStaysOnCurrentPage() {
        val position = TabScrubRules.position(progress = 2.5f, lastPage = lastPage)
        assertEquals(2, position.page)
        assertEquals(0.5f, position.offsetFraction, 0f)
    }

    @Test
    fun progressBeforeFirstPageLandsOnFirstPage() {
        val position = TabScrubRules.position(progress = -3f, lastPage = lastPage)
        assertEquals(0, position.page)
        assertEquals(0f, position.offsetFraction, 0f)
    }

    @Test
    fun progressAfterLastPageLandsOnLastPage() {
        val position = TabScrubRules.position(progress = 9f, lastPage = lastPage)
        assertEquals(lastPage, position.page)
        assertEquals(0f, position.offsetFraction, 0f)
    }

    @Test
    fun offsetStaysWithinHalfPageAndKeepsPositionContinuous() {
        var progress = 0f
        while (progress <= lastPage.toFloat()) {
            val position = TabScrubRules.position(progress = progress, lastPage = lastPage)
            assertTrue(position.offsetFraction in -0.5f..0.5f)
            assertEquals(progress, position.page + position.offsetFraction, 1e-4f)
            progress += 0.05f
        }
    }
}

// ==== 来源：logic/FreeNavTabSwitchTest.kt ====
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
