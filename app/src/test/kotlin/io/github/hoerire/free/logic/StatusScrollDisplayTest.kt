package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.ticker.StatusScrollDisplay

class StatusScrollDisplayTest {
    @Test
    fun panelBlocksDisplayWhenSuspendedOrExpanded() {
        assertFalse(StatusScrollDisplay.isPanelBlocked(suspended = false, panelExpanded = false))
        assertTrue(StatusScrollDisplay.isPanelBlocked(suspended = true, panelExpanded = false))
        assertTrue(StatusScrollDisplay.isPanelBlocked(suspended = false, panelExpanded = true))
    }

    @Test
    fun scrollRunsOnlyWithTextOutsideThePanel() {
        assertEquals(
            StatusScrollDisplay.Start.RUN,
            StatusScrollDisplay.startVerdict(hasText = true, textEmpty = false, panelBlocked = false, textNeedsScroll = { true }),
        )
        assertEquals(
            StatusScrollDisplay.Start.STOP_WITH_DWELL,
            StatusScrollDisplay.startVerdict(hasText = true, textEmpty = false, panelBlocked = false, textNeedsScroll = { false }),
        )
        assertEquals(
            StatusScrollDisplay.Start.STOP,
            StatusScrollDisplay.startVerdict(hasText = true, textEmpty = false, panelBlocked = true, textNeedsScroll = { true }),
        )
        assertEquals(
            StatusScrollDisplay.Start.STOP,
            StatusScrollDisplay.startVerdict(hasText = false, textEmpty = false, panelBlocked = false, textNeedsScroll = { true }),
        )
        assertEquals(
            StatusScrollDisplay.Start.STOP,
            StatusScrollDisplay.startVerdict(hasText = true, textEmpty = true, panelBlocked = false, textNeedsScroll = { true }),
        )
    }

    @Test
    fun hostStateIsNotReadWhenThereIsNothingToScroll() {
        var scrollChecks = 0
        val verdict =
            StatusScrollDisplay.startVerdict(
                hasText = true,
                textEmpty = false,
                panelBlocked = true,
                textNeedsScroll = { scrollChecks++; true },
            )
        assertEquals(StatusScrollDisplay.Start.STOP, verdict)
        // 被面板挡住时不读取流体云等宿主状态。
        assertEquals(0, scrollChecks)
    }

    @Test
    fun abortedStartStillDwellsForShortText() {
        assertTrue(StatusScrollDisplay.needsShortDwellAfterStart(scrollActive = false, hasText = true))
        assertFalse(StatusScrollDisplay.needsShortDwellAfterStart(scrollActive = true, hasText = true))
        assertFalse(StatusScrollDisplay.needsShortDwellAfterStart(scrollActive = false, hasText = false))
    }

    @Test
    fun hiddenPeersAreRestoredOnlyWhileIdleOutsideThePanel() {
        assertTrue(
            StatusScrollDisplay.shouldRestoreHiddenPeers(hasText = false, panelSuspended = false, panelExpanded = false, hasHiddenPeers = true),
        )
        assertFalse(
            StatusScrollDisplay.shouldRestoreHiddenPeers(hasText = true, panelSuspended = false, panelExpanded = false, hasHiddenPeers = true),
        )
        assertFalse(
            StatusScrollDisplay.shouldRestoreHiddenPeers(hasText = false, panelSuspended = true, panelExpanded = false, hasHiddenPeers = true),
        )
        assertFalse(
            StatusScrollDisplay.shouldRestoreHiddenPeers(hasText = false, panelSuspended = false, panelExpanded = true, hasHiddenPeers = true),
        )
        assertFalse(
            StatusScrollDisplay.shouldRestoreHiddenPeers(hasText = false, panelSuspended = false, panelExpanded = false, hasHiddenPeers = false),
        )
    }
}
