package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.ticker.StatusScrollForeground

class StatusScrollForegroundTest {
    private val white = -1
    private val black = -0x1000000

    @Test
    fun clockColorWinsAndLaterSourcesAreNotRead() {
        var barReads = 0
        var nightReads = 0
        val color =
            StatusScrollForeground.resolve(
                clockColor = { 0xFF123456.toInt() },
                styleColor = white,
                statusBarIconColor = { barReads++; black },
                nightMode = { nightReads++; true },
            )
        assertEquals(0xFF123456.toInt(), color)
        assertEquals(0, barReads)
        assertEquals(0, nightReads)
    }

    @Test
    fun transparentClockColorFallsBackToLastSyncedStyle() {
        val color =
            StatusScrollForeground.resolve(
                clockColor = { 0x00123456 },
                styleColor = white,
                statusBarIconColor = { black },
                nightMode = { true },
            )
        assertEquals(white, color)
    }

    @Test
    fun statusBarIconColorIsReadOnlyWhenClockAndStyleAreMissing() {
        var barReads = 0
        val color =
            StatusScrollForeground.resolve(
                clockColor = { null },
                styleColor = StatusScrollForeground.UNSET,
                statusBarIconColor = { barReads++; 0xFFABCDEF.toInt() },
                nightMode = { true },
            )
        assertEquals(0xFFABCDEF.toInt(), color)
        assertEquals(1, barReads)
    }

    @Test
    fun nightModeIsOnlyAGuessWhenEverySourceIsMissing() {
        val day =
            StatusScrollForeground.resolve(
                clockColor = { null },
                styleColor = StatusScrollForeground.UNSET,
                statusBarIconColor = { StatusScrollForeground.UNSET },
                nightMode = { false },
            )
        val night =
            StatusScrollForeground.resolve(
                clockColor = { null },
                styleColor = StatusScrollForeground.UNSET,
                statusBarIconColor = { StatusScrollForeground.UNSET },
                nightMode = { true },
            )
        assertEquals(black, day)
        assertEquals(white, night)
    }

    @Test
    fun hasAlphaRejectsOnlyFullyTransparentColors() {
        assertFalse(StatusScrollForeground.hasAlpha(0x00FFFFFF))
        assertTrue(StatusScrollForeground.hasAlpha(0x01000000))
        assertTrue(StatusScrollForeground.hasAlpha(white))
    }
}
