package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.ticker.TickerScanPolicy

/** 状态栏容器定位重试规则的用例。 */
class TickerScanPolicyTest {

    @Test
    fun locatedHostEndsTheScan() {
        assertFalse(TickerScanPolicy.shouldRetry(hostLocated = true, attempts = 0))
    }

    @Test
    fun missingHostIsRetriedUntilAttemptsRunOut() {
        assertTrue(TickerScanPolicy.shouldRetry(hostLocated = false, attempts = 0))
        assertTrue(TickerScanPolicy.shouldRetry(hostLocated = false, attempts = 59))
        assertFalse(TickerScanPolicy.shouldRetry(hostLocated = false, attempts = 60))
    }

    @Test
    fun timingConstantsAreUnchanged() {
        assertEquals(500L, TickerScanPolicy.SCAN_INTERVAL_MS)
        assertEquals(60, TickerScanPolicy.MAX_SCAN_ATTEMPTS)
    }
}
