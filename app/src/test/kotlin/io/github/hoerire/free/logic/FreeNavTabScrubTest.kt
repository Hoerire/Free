package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.navigation.TabScrubRules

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
