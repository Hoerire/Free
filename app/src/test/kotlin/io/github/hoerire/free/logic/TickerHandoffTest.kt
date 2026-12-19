package io.github.hoerire.free.logic

import io.github.hoerire.free.logic.ticker.TickerHandoff.Finished
import io.github.hoerire.free.logic.ticker.TickerHandoff.Located
import io.github.hoerire.free.logic.ticker.TickerHandoff.Stop
import org.junit.Assert.assertEquals
import org.junit.Test
import io.github.hoerire.free.logic.ticker.TickerHandoff

/** 滚动通知轮换规则的用例：停止、一轮结束与容器定位完成时，排队项如何接续。 */
class TickerHandoffTest {

    // ---- 停止某条通知 ----

    @Test
    fun stopWithoutKeyReadsNothing() {
        var pendingReads = 0
        val stop =
            TickerHandoff.onStop(
                key = null,
                tickingKey = "a",
                pending = { pendingReads++; "queued" },
                keyOf = { it },
            )
        assertEquals(Stop.None, stop)
        assertEquals(0, pendingReads)
    }

    @Test
    fun stoppingTickingKeyStopsTheRoundAndCarriesDifferentQueuedKey() {
        val stop = TickerHandoff.onStop(key = "a", tickingKey = "a", pending = { "b" }, keyOf = { it })
        assertEquals(Stop.StopTicking("b"), stop)
    }

    @Test
    fun stoppingTickingKeyDropsQueuedUpdateOfSameKey() {
        val stop = TickerHandoff.onStop(key = "a", tickingKey = "a", pending = { "a" }, keyOf = { it })
        assertEquals(Stop.StopTicking(null), stop)
    }

    @Test
    fun stoppingTickingKeyCarriesQueuedItemWithoutKey() {
        val stop = TickerHandoff.onStop(key = "a", tickingKey = "a", pending = { "no-key" }, keyOf = { null })
        assertEquals(Stop.StopTicking("no-key"), stop)
    }

    @Test
    fun stoppingTickingKeyWithEmptyQueueStopsOnlyTheRound() {
        val stop = TickerHandoff.onStop(key = "a", tickingKey = "a", pending = { null }, keyOf = { it })
        assertEquals(Stop.StopTicking(null), stop)
    }

    @Test
    fun stoppingQueuedKeyOnlyClearsTheQueue() {
        val stop = TickerHandoff.onStop(key = "b", tickingKey = "a", pending = { "b" }, keyOf = { it })
        assertEquals(Stop.ClearPending, stop)
    }

    @Test
    fun stoppingUnrelatedKeyDoesNothing() {
        val stop = TickerHandoff.onStop(key = "c", tickingKey = "a", pending = { "b" }, keyOf = { it })
        assertEquals(Stop.None, stop)
        val noQueue = TickerHandoff.onStop(key = "c", tickingKey = "a", pending = { null }, keyOf = { it })
        assertEquals(Stop.None, noQueue)
    }

    // ---- 一轮结束 ----

    @Test
    fun staleFinishIsRejectedWithoutReadingState() {
        var stateReads = 0
        val finished =
            TickerHandoff.onRoundFinished(
                roundIsCurrent = false,
                panelExpanded = { stateReads++; false },
                pending = { stateReads++; "queued" },
            )
        assertEquals(Finished.Stale, finished)
        assertEquals(0, stateReads)
    }

    @Test
    fun finishWhilePanelExpandedDropsTheQueueWithoutReadingIt() {
        var pendingReads = 0
        val finished =
            TickerHandoff.onRoundFinished(
                roundIsCurrent = true,
                panelExpanded = { true },
                pending = { pendingReads++; "queued" },
            )
        assertEquals(Finished.DropQueued, finished)
        assertEquals(0, pendingReads)
    }

    @Test
    fun finishWithoutQueueIsIdle() {
        val finished =
            TickerHandoff.onRoundFinished(roundIsCurrent = true, panelExpanded = { false }, pending = { null })
        assertEquals(Finished.Idle, finished)
    }

    @Test
    fun finishShowsTheQueuedItem() {
        val finished =
            TickerHandoff.onRoundFinished(
                roundIsCurrent = true,
                panelExpanded = { false },
                pending = { "queued" },
            )
        assertEquals(Finished.ShowQueued("queued"), finished)
    }

    // ---- 容器定位完成 ----

    @Test
    fun hostLocatedWhilePanelExpandedDropsTheQueue() {
        assertEquals(Located.DropQueued, TickerHandoff.onHostLocated(panelExpanded = true, pending = "queued"))
    }

    @Test
    fun hostLocatedShowsTheQueuedItemFirst() {
        assertEquals(Located.ShowQueued("queued"), TickerHandoff.onHostLocated(false, "queued"))
    }

    @Test
    fun hostLocatedWithoutQueueOnlyAttachesTheOverlay() {
        assertEquals(Located.AttachOverlay, TickerHandoff.onHostLocated(panelExpanded = false, pending = null))
    }
}
