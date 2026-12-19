package io.github.hoerire.free.logic

import io.github.hoerire.free.logic.sidebar.AllAppsEndpointPhase.Loading
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.sidebar.AllAppsEndpointPhase
import io.github.hoerire.free.logic.sidebar.AllAppsEndpointSessionRules

/** 更多面板会话的接纳与终结规则：新请求何时取代现有会话，会话结束时的终结结果与日志码。 */
class AllAppsEndpointSessionRulesTest {
    @Test
    fun `仍在 Loading 的会话即使未到期限也可以被新请求取代`() {
        assertTrue(AllAppsEndpointSessionRules.isStale(Loading, now = 0L, existingDeadline = Long.MAX_VALUE))
    }

    @Test
    fun `已到期限的会话可以被新请求取代`() {
        for (phase in AllAppsEndpointPhase.values()) {
            assertTrue(phase.name, AllAppsEndpointSessionRules.isStale(phase, now = 100L, existingDeadline = 100L))
        }
    }

    @Test
    fun `未到期限的 Loading 之外的会话不被取代`() {
        for (phase in AllAppsEndpointPhase.values()) {
            if (phase == Loading) continue
            assertFalse(phase.name, AllAppsEndpointSessionRules.isStale(phase, now = 99L, existingDeadline = 100L))
        }
    }

    @Test
    fun `已提交或已回复退场开始的会话在窗口关闭时按中止回复`() {
        assertTrue(AllAppsEndpointSessionRules.closesAsAborted(live = true, exitStarted = false))
        assertTrue(AllAppsEndpointSessionRules.closesAsAborted(live = false, exitStarted = true))
        assertFalse(AllAppsEndpointSessionRules.closesAsAborted(live = false, exitStarted = false))
    }

    @Test
    fun `清理正常时沿用请求的终结结果`() {
        assertTrue(AllAppsEndpointSessionRules.keepsResult(clean = true, exitStarted = false, requestedCleaned = true))
        assertTrue(AllAppsEndpointSessionRules.keepsResult(clean = true, exitStarted = true, requestedCleaned = false))
    }

    @Test
    fun `清理过程中有异常时一律改为中止`() {
        assertFalse(AllAppsEndpointSessionRules.keepsResult(clean = false, exitStarted = false, requestedCleaned = true))
        assertFalse(AllAppsEndpointSessionRules.keepsResult(clean = false, exitStarted = false, requestedCleaned = false))
    }

    @Test
    fun `已回复退场开始之后不再回复已清理`() {
        assertFalse(AllAppsEndpointSessionRules.keepsResult(clean = true, exitStarted = true, requestedCleaned = true))
    }

    @Test
    fun `侧栏未收起的日志码由主面板状态与期望状态组成`() {
        assertEquals("ALL_APPS_PROMOTE_STATE_UNSET_EXPECT_-", AllAppsEndpointSessionRules.sidebarPendingCode(null, null))
        assertEquals(
            "ALL_APPS_PROMOTE_STATE_SIDE_BAR_SHOWING_EXPECT_ALL_APP_DIALOG_SHOWING",
            AllAppsEndpointSessionRules.sidebarPendingCode("SIDE_BAR_SHOWING", "ALL_APP_DIALOG_SHOWING"),
        )
    }
}
