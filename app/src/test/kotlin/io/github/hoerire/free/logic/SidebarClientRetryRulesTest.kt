package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import io.github.hoerire.free.logic.sidebar.MorePanelRetryPolicy
import io.github.hoerire.free.logic.sidebar.SidebarClientRetryRules

class SidebarClientRetryRulesTest {
    private val prepareTimeoutMs = 700L
    private val overallDeadline = 8_000L
    private val policy = MorePanelRetryPolicy(maxAttempts = 3, minRemainingMs = 400L)

    @Test
    fun `首次失败后安排第一次重试`() {
        val retry = SidebarClientRetryRules.next(retries = 0, now = 1_000L, overallDeadline = overallDeadline, prepareTimeoutMs = prepareTimeoutMs, policy = policy)

        assertEquals(SidebarClientRetryRules.Retry(attempt = 1, deadline = 1_700L, delayMs = 120L), retry)
    }

    @Test
    fun `重试的截止时刻不超过总时限`() {
        val retry = SidebarClientRetryRules.next(retries = 1, now = 7_500L, overallDeadline = overallDeadline, prepareTimeoutMs = prepareTimeoutMs, policy = policy)

        assertEquals(SidebarClientRetryRules.Retry(attempt = 2, deadline = 8_000L, delayMs = 300L), retry)
    }

    @Test
    fun `重试次数耗尽后不再安排`() {
        assertNull(SidebarClientRetryRules.next(retries = 2, now = 1_000L, overallDeadline = overallDeadline, prepareTimeoutMs = prepareTimeoutMs, policy = policy))
    }

    @Test
    fun `总时限剩余不足时不再安排`() {
        assertNull(SidebarClientRetryRules.next(retries = 0, now = 7_700L, overallDeadline = overallDeadline, prepareTimeoutMs = prepareTimeoutMs, policy = policy))
    }

    @Test
    fun `原生已确认可用时沿用放宽后的重试次数`() {
        val confirmed = MorePanelRetryPolicy(maxAttempts = 5)

        val retry = SidebarClientRetryRules.next(retries = 2, now = 1_000L, overallDeadline = overallDeadline, prepareTimeoutMs = prepareTimeoutMs, policy = confirmed)

        assertEquals(SidebarClientRetryRules.Retry(attempt = 3, deadline = 1_700L, delayMs = 700L), retry)
    }

    @Test
    fun `重试日志码带序号与等待时长`() {
        assertEquals(
            "SIDEBAR_FALLBACK_RETRY_1_120ms",
            SidebarClientRetryRules.retryCode(SidebarClientRetryRules.Retry(attempt = 1, deadline = 1_700L, delayMs = 120L)),
        )
    }
}
