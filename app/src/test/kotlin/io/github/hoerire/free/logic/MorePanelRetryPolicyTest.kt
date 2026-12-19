package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.sidebar.MorePanelRetryPolicy

class MorePanelRetryPolicyTest {

    @Test
    fun `瞬时失败在次数和总时限内允许重试`() {
        val policy = MorePanelRetryPolicy(maxAttempts = 3, minRemainingMs = 400L)
        val deadline = 10_000L
        assertTrue(policy.canRetry(attempt = 0, now = 1_000L, overallDeadline = deadline))
        assertTrue(policy.canRetry(attempt = 1, now = 5_000L, overallDeadline = deadline))
    }

    @Test
    fun `达到最大尝试次数后不再重试`() {
        val policy = MorePanelRetryPolicy(maxAttempts = 3, minRemainingMs = 400L)
        assertFalse(policy.canRetry(attempt = 2, now = 1_000L, overallDeadline = 10_000L))
        assertFalse(policy.canRetry(attempt = 3, now = 1_000L, overallDeadline = 10_000L))
    }

    @Test
    fun `剩余预算不足时不再重试`() {
        val policy = MorePanelRetryPolicy(maxAttempts = 3, minRemainingMs = 400L)
        assertFalse(policy.canRetry(attempt = 0, now = 9_700L, overallDeadline = 10_000L))
        assertTrue(policy.canRetry(attempt = 0, now = 9_600L, overallDeadline = 10_000L))
    }

    @Test
    fun `重试带退避且退避不超过准备预算`() {
        val policy = MorePanelRetryPolicy()
        assertEquals(0L, policy.retryDelayMs(0))
        assertEquals(120L, policy.retryDelayMs(1))
        assertEquals(300L, policy.retryDelayMs(2))
        assertEquals(700L, policy.retryDelayMs(3))
        assertEquals(1200L, policy.retryDelayMs(4))
        assertEquals(1200L, policy.retryDelayMs(9))
        assertTrue(policy.retryDelayMs(1) > 0L)
    }

    @Test
    fun `单次尝试配置时不重试`() {
        val policy = MorePanelRetryPolicy(maxAttempts = 1)
        assertFalse(policy.canRetry(attempt = 0, now = 1_000L, overallDeadline = 10_000L))
    }
}
