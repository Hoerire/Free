package io.github.hoerire.free.logic

import io.github.hoerire.free.logic.window.FloatHandleWhiteBarRules.MODE_FREE
import io.github.hoerire.free.logic.window.FloatHandleWhiteBarRules.MODE_FULL
import io.github.hoerire.free.logic.window.FloatHandleWhiteBarRules.MODE_HALF
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.window.FloatHandleWhiteBarFadeRange
import io.github.hoerire.free.logic.window.FloatHandleWhiteBarFadeRules

class FloatHandleWhiteBarFadeRulesTest {

    @Test
    fun alphaTimingAndModeValuesStayFixed() {
        assertEquals(1.0f, FloatHandleWhiteBarFadeRules.ALPHA_OPAQUE)
        assertEquals(0.5f, FloatHandleWhiteBarFadeRules.ALPHA_HALF_MODE)
        assertEquals(2000L, FloatHandleWhiteBarFadeRules.FADE_DELAY_MS)
        assertEquals(350L, FloatHandleWhiteBarFadeRules.FADE_DURATION_MS)
    }

    @Test
    fun halfHiddenModeIsReportedOpaque() {
        assertEquals(FloatHandleWhiteBarFadeRules.ALPHA_OPAQUE, FloatHandleWhiteBarFadeRules.alphaByMode(MODE_HALF, 0.5f))
    }

    @Test
    fun otherModesKeepSystemAlpha() {
        val systemAlpha = Any()
        assertSame(systemAlpha, FloatHandleWhiteBarFadeRules.alphaByMode(MODE_FULL, systemAlpha))
        assertSame(systemAlpha, FloatHandleWhiteBarFadeRules.alphaByMode(MODE_FREE, systemAlpha))
        assertSame(systemAlpha, FloatHandleWhiteBarFadeRules.alphaByMode(null, systemAlpha))
    }

    @Test
    fun fadeRunsForIdleCollapsedViewWhileActive() {
        assertTrue(FloatHandleWhiteBarFadeRules.shouldFade(active = true, dragging = { false }, mode = { MODE_HALF }))
    }

    @Test
    fun inactiveSettingSkipsFadeWithoutReadingHost() {
        var reads = 0
        val fade = FloatHandleWhiteBarFadeRules.shouldFade(active = false, dragging = { reads++; false }, mode = { reads++; MODE_HALF })
        assertFalse(fade)
        assertEquals(0, reads)
    }

    @Test
    fun draggingSkipsFadeWithoutReadingMode() {
        var modeReads = 0
        val fade = FloatHandleWhiteBarFadeRules.shouldFade(active = true, dragging = { true }, mode = { modeReads++; MODE_HALF })
        assertFalse(fade)
        assertEquals(0, modeReads)
    }

    @Test
    fun viewOutsideHalfHiddenModeDoesNotFade() {
        assertFalse(FloatHandleWhiteBarFadeRules.shouldFade(active = true, dragging = { false }, mode = { MODE_FULL }))
    }

    @Test
    fun fadeGoesFromCurrentAlphaToRestAlpha() {
        assertEquals(FloatHandleWhiteBarFadeRange(from = 1.0f, to = 0.5f), FloatHandleWhiteBarFadeRules.range(from = 1.0f, restAlpha = 0.5f))
        assertEquals(FloatHandleWhiteBarFadeRange(from = 0.8f, to = 0f), FloatHandleWhiteBarFadeRules.range(from = 0.8f, restAlpha = 0f))
    }

    @Test
    fun noFadeWhenCurrentAlphaIsNotAboveRestAlpha() {
        assertNull(FloatHandleWhiteBarFadeRules.range(from = 0.5f, restAlpha = 0.5f))
        assertNull(FloatHandleWhiteBarFadeRules.range(from = 0.2f, restAlpha = 0.5f))
    }
}
