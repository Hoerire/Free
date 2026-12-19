package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.bubble.NotificationPreviewRules
import io.github.hoerire.free.logic.bubble.NotificationPreviewTiming

/** 内容卡展开、收回与正文滚动的条件。 */
class NotificationPreviewRulesTest {
    @Test
    fun contentCardIsShownOnlyOnceAndOnlyWithAWindowManager() {
        assertTrue(NotificationPreviewRules.canShow(attached = false, windowAvailable = true))
        assertFalse(NotificationPreviewRules.canShow(attached = true, windowAvailable = true))
        assertFalse(NotificationPreviewRules.canShow(attached = false, windowAvailable = false))
    }

    @Test
    fun anchorIsAcceptedOnlyWhileAttachedAndNotDismissing() {
        assertTrue(NotificationPreviewRules.acceptsAnchor(attached = true, dismissing = false))
        assertFalse(NotificationPreviewRules.acceptsAnchor(attached = false, dismissing = false))
        assertFalse(NotificationPreviewRules.acceptsAnchor(attached = true, dismissing = true))
    }

    @Test
    fun placementIsRefreshedOnlyWhenAnchorMovedAfterEntrance() {
        assertTrue(NotificationPreviewRules.shouldRefreshPlacement(anchorChanged = true, entranceRunning = false))
        assertFalse(NotificationPreviewRules.shouldRefreshPlacement(anchorChanged = false, entranceRunning = false))
        assertFalse(NotificationPreviewRules.shouldRefreshPlacement(anchorChanged = true, entranceRunning = true))
    }

    @Test
    fun anchorPollingStopsOnceDismissingStarts() {
        assertTrue(NotificationPreviewRules.shouldPollAnchor(attached = true, dismissing = false))
        assertFalse(NotificationPreviewRules.shouldPollAnchor(attached = false, dismissing = false))
        assertFalse(NotificationPreviewRules.shouldPollAnchor(attached = true, dismissing = true))
    }

    @Test
    fun dwellIsScheduledOnlyOncePerContentCard() {
        assertTrue(
            NotificationPreviewRules.canScheduleDwell(
                dwellScheduled = false, attached = true, dismissing = false,
            ),
        )
        assertFalse(
            NotificationPreviewRules.canScheduleDwell(
                dwellScheduled = true, attached = true, dismissing = false,
            ),
        )
        assertFalse(
            NotificationPreviewRules.canScheduleDwell(
                dwellScheduled = false, attached = false, dismissing = false,
            ),
        )
        assertFalse(
            NotificationPreviewRules.canScheduleDwell(
                dwellScheduled = false, attached = true, dismissing = true,
            ),
        )
    }

    @Test
    fun callContentCardStaysAfterContentSettles() {
        assertFalse(NotificationPreviewRules.dismissesAfterDwell(keepAlive = true))
        assertTrue(NotificationPreviewRules.dismissesAfterDwell(keepAlive = false))
    }

    @Test
    fun dismissIsIgnoredWhenNotAttachedOrAlreadyDismissing() {
        assertTrue(NotificationPreviewRules.canDismiss(attached = true, dismissing = false))
        assertFalse(NotificationPreviewRules.canDismiss(attached = false, dismissing = false))
        assertFalse(NotificationPreviewRules.canDismiss(attached = true, dismissing = true))
    }

    @Test
    fun scrollNeedsEveryGateOpen() {
        assertTrue(
            NotificationPreviewRules.canScroll(scrolling = true, attached = true, dismissing = false, dwellScheduled = false),
        )
        assertFalse(
            NotificationPreviewRules.canScroll(scrolling = false, attached = true, dismissing = false, dwellScheduled = false),
        )
        assertFalse(
            NotificationPreviewRules.canScroll(scrolling = true, attached = false, dismissing = false, dwellScheduled = false),
        )
        assertFalse(
            NotificationPreviewRules.canScroll(scrolling = true, attached = true, dismissing = true, dwellScheduled = false),
        )
        assertFalse(
            NotificationPreviewRules.canScroll(scrolling = true, attached = true, dismissing = false, dwellScheduled = true),
        )
    }

    @Test
    fun scrollRangeIsTextWidthMinusViewport() {
        assertEquals(120f, NotificationPreviewRules.scrollRangePx(320f, 200), 0f)
    }

    @Test
    fun invisibleContentCardKeepsItsOffsetWithoutAdvancing() {
        var advances = 0
        val offset = NotificationPreviewRules.advanceScroll(offset = -40f, visible = false) { advances++; -60f }
        assertEquals(-40f, offset, 0f)
        assertEquals(0, advances)
    }

    @Test
    fun visibleContentCardAdvances() {
        val offset = NotificationPreviewRules.advanceScroll(offset = -40f, visible = true) { -60f }
        assertEquals(-60f, offset, 0f)
    }

    @Test
    fun scrollFinishesAtTheEndOfTheText() {
        assertTrue(NotificationPreviewRules.isScrollFinished(offset = -120f, scrollRangePx = 120f))
        assertFalse(NotificationPreviewRules.isScrollFinished(offset = -119.9f, scrollRangePx = 120f))
    }

    @Test
    fun durationsStayAsDelivered() {
        assertEquals(330L, NotificationPreviewTiming.ENTRANCE_DURATION_MS)
        assertEquals(270L, NotificationPreviewTiming.COLLAPSE_DURATION_MS)
        assertEquals(3_000L, NotificationPreviewTiming.DWELL_MS)
        assertEquals(320L, NotificationPreviewTiming.ANCHOR_POLL_FIRST_DELAY_MS)
        assertEquals(360L, NotificationPreviewTiming.ANCHOR_POLL_INTERVAL_MS)
    }
}
