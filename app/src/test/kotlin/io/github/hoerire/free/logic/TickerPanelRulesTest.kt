package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.ticker.TickerPanelRules
import io.github.hoerire.free.logic.ticker.TickerPanelSkipLatch

/** 面板展开期间滚动通知暂停规则的用例。 */
class TickerPanelRulesTest {

    @Test
    fun expandedPanelSuspendsInsteadOfRemoving() {
        assertEquals(
            TickerPanelRules.Dismissal.SUSPEND_FOR_PANEL,
            TickerPanelRules.dismissal(panelExpanded = true),
        )
    }

    @Test
    fun collapsedPanelRemovesImmediately() {
        assertEquals(
            TickerPanelRules.Dismissal.REMOVE_IMMEDIATELY,
            TickerPanelRules.dismissal(panelExpanded = false),
        )
    }

    @Test
    fun panelSkipIsLoggedOncePerExpansion() {
        val latch = TickerPanelSkipLatch()
        assertTrue(latch.claimPanelSkipLog())
        assertFalse(latch.claimPanelSkipLog())
        assertFalse(latch.claimPanelSkipLog())
    }

    @Test
    fun collapsingThePanelRestoresTheLogClaim() {
        val latch = TickerPanelSkipLatch()
        assertTrue(latch.claimPanelSkipLog())
        latch.onPanelCollapsed()
        assertTrue(latch.claimPanelSkipLog())
        assertFalse(latch.claimPanelSkipLog())
    }
}
