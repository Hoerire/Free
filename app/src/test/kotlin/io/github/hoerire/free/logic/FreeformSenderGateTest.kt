package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FreeformSenderGateTest {
    private val systemUid = 1000
    private val moduleUid = 10500

    @Test
    fun negativeUidIsNeverTrusted() {
        assertFalse(FreeformSenderGate.isTrusted(-1, systemUid, moduleUid, FREEFORM_SENDER_UID_UNRESOLVED)!!)
    }

    @Test
    fun systemAndModuleAreAlwaysTrusted() {
        assertTrue(FreeformSenderGate.isTrusted(systemUid, systemUid, moduleUid, -1)!!)
        assertTrue(FreeformSenderGate.isTrusted(moduleUid, systemUid, moduleUid, -1)!!)
    }

    @Test
    fun unresolvedTargetAsksTheCallerToResolve() {
        assertNull(FreeformSenderGate.isTrusted(10530, systemUid, moduleUid, FREEFORM_SENDER_UID_UNRESOLVED))
    }

    @Test
    fun resolvedTargetUidDecidesAndFailedResolutionRejectsEveryone() {
        assertTrue(FreeformSenderGate.isTrusted(10530, systemUid, moduleUid, 10530)!!)
        assertFalse(FreeformSenderGate.isTrusted(10531, systemUid, moduleUid, 10530)!!)
        // 解析失败缓存为 -1：与负数 uid 的判定互不影响，这里一律拒绝。
        assertFalse(FreeformSenderGate.isTrusted(10530, systemUid, moduleUid, -1)!!)
    }

    @Test
    fun unresolvedSentinelIsDistinctFromFailure() {
        assertEquals(-2, FREEFORM_SENDER_UID_UNRESOLVED)
    }
}
