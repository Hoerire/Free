package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.ticker.StatusScrollMotion
import io.github.hoerire.free.logic.ticker.StatusScrollFrameStats

class StatusScrollMotionTest {
    @Test
    fun unfinishedLazyWidthNeverSettlesARound() {
        val settle =
            StatusScrollMotion.settle(
                advancedOffset = -5000f,
                totalWidth = null,
                completedRounds = 0,
                displayRounds = 1,
            )
        assertEquals(-5000f, settle.offset, 0f)
        assertEquals(0, settle.completedRounds)
        assertFalse(settle.finished)
    }

    @Test
    fun roundSettlesOnlyOnceTailPassesViewportEdge() {
        val before =
            StatusScrollMotion.settle(-999f, 1000f, completedRounds = 0, displayRounds = 2)
        assertEquals(-999f, before.offset, 0f)
        assertEquals(0, before.completedRounds)
        assertFalse(before.finished)

        val complete =
            StatusScrollMotion.settle(-1000f, 1000f, completedRounds = 0, displayRounds = 2)
        // 还要再滚一轮：位移回到起点。
        assertEquals(0f, complete.offset, 0f)
        assertEquals(1, complete.completedRounds)
        assertFalse(complete.finished)
    }

    @Test
    fun lastRoundIsFinishedWithoutRestarting() {
        val settle =
            StatusScrollMotion.settle(-1000f, 1000f, completedRounds = 1, displayRounds = 2)
        assertTrue(settle.finished)
        assertEquals(2, settle.completedRounds)
        assertEquals(-1000f, settle.offset, 0f)
    }

    @Test
    fun limitToCurrentRoundOnlyLowersTheRoundCount() {
        assertEquals(1, StatusScrollMotion.limitToCurrentRound(displayRounds = 3, completedRounds = 0))
        assertEquals(3, StatusScrollMotion.limitToCurrentRound(displayRounds = 5, completedRounds = 2))
        assertEquals(1, StatusScrollMotion.limitToCurrentRound(displayRounds = 1, completedRounds = 0))
    }

    @Test
    fun frameDiagnosticsUseTheirOwnThresholds() {
        assertFalse(StatusScrollMotion.isSlowFrame(29L))
        assertTrue(StatusScrollMotion.isSlowFrame(30L))
        assertFalse(StatusScrollMotion.isStall(80L))
        assertTrue(StatusScrollMotion.isStall(81L))
    }

    @Test
    fun frameStatsSummarizeOneScrollRound() {
        val stats = StatusScrollFrameStats()
        stats.record(16L)
        stats.record(20L)
        stats.record(21L)
        stats.record(100L)
        assertEquals(4, stats.count)
        assertEquals(39L, stats.averageMs())
        assertEquals(100L, stats.maxFrameMs)
        // 超过 20ms 的帧计入 over20，恰好 20ms 的不计。
        assertEquals(2, stats.overBudgetFrames)
        stats.reset()
        assertEquals(0, stats.count)
        assertEquals(0L, stats.maxFrameMs)
        assertEquals(0, stats.overBudgetFrames)
    }
}
