package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.radial.FREEFORM_SENDER_UID_UNRESOLVED
import io.github.hoerire.free.logic.radial.FreeformSenderGate

class FreeformSenderGateTest {
    private val systemUid = 1000
    private val moduleUid = 10500

    @Test
    fun negativeUidIsNeverTrusted() {
        assertFalse(FreeformSenderGate.isTrusted(-1, systemUid, { moduleUid }, FREEFORM_SENDER_UID_UNRESOLVED)!!)
    }

    @Test
    fun systemAndModuleAreAlwaysTrusted() {
        assertTrue(FreeformSenderGate.isTrusted(systemUid, systemUid, { moduleUid }, -1)!!)
        assertTrue(FreeformSenderGate.isTrusted(moduleUid, systemUid, { moduleUid }, -1)!!)
    }

    @Test
    fun unresolvedTargetAsksTheCallerToResolve() {
        assertNull(FreeformSenderGate.isTrusted(10530, systemUid, { moduleUid }, FREEFORM_SENDER_UID_UNRESOLVED))
    }

    @Test
    fun resolvedTargetUidDecidesAndFailedResolutionRejectsEveryone() {
        assertTrue(FreeformSenderGate.isTrusted(10530, systemUid, { moduleUid }, 10530)!!)
        assertFalse(FreeformSenderGate.isTrusted(10531, systemUid, { moduleUid }, 10530)!!)
        // 解析失败缓存为 -1：与负数 uid 的判定互不影响，这里一律拒绝。
        assertFalse(FreeformSenderGate.isTrusted(10530, systemUid, { moduleUid }, -1)!!)
    }

    @Test
    fun moduleUidIsQueriedOnlyWhenTheSenderMightBeTheModule() {
        // 查询模块自身的 uid 要访问 PackageManager，广播每次到达都会经过本判定。
        var queries = 0
        val moduleUid = { queries++; 10500 }
        assertFalse(FreeformSenderGate.isTrusted(-1, systemUid, moduleUid, FREEFORM_SENDER_UID_UNRESOLVED)!!)
        assertTrue(FreeformSenderGate.isTrusted(systemUid, systemUid, moduleUid, FREEFORM_SENDER_UID_UNRESOLVED)!!)
        assertEquals(0, queries)
        // 模块自身始终可信，即使目标应用的 uid 缓存已解析为其它值。
        assertTrue(FreeformSenderGate.isTrusted(10500, systemUid, moduleUid, 10530)!!)
        assertEquals(1, queries)
        // 其余发起方按目标应用的 uid 缓存判定。
        assertFalse(FreeformSenderGate.isTrusted(10531, systemUid, moduleUid, 10530)!!)
        assertEquals(2, queries)
    }

    @Test
    fun unresolvedSentinelIsDistinctFromFailure() {
        assertEquals(-2, FREEFORM_SENDER_UID_UNRESOLVED)
    }
}
