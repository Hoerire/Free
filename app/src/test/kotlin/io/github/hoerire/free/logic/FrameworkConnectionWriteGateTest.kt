package io.github.hoerire.free.logic

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.settings.FrameworkConnectionWriteGate

/** 写入门禁：普通门禁放行的写入不再计算诊断模式放行；诊断模式只放行「关 → 开」那一次。 */
class FrameworkConnectionWriteGateTest {
    private var unlockEvaluated = false

    private fun permits(ordinaryGate: Boolean, unlock: Boolean): Boolean {
        unlockEvaluated = false
        return FrameworkConnectionWriteGate.permits(ordinaryGate) {
            unlockEvaluated = true
            unlock
        }
    }

    private fun diagnosticUnlock(
        nextVerboseLogEnabled: Boolean = true,
        verboseLogEnabled: Boolean = false,
        serviceAvailable: Boolean = true,
        scopesAllGranted: Boolean = true,
        isUpdating: Boolean = false,
        isRequestingScope: Boolean = false,
        systemSupported: Boolean = true,
    ): Boolean =
        FrameworkConnectionWriteGate.diagnosticUnlock(
            nextVerboseLogEnabled,
            verboseLogEnabled,
            serviceAvailable,
            scopesAllGranted,
            isUpdating,
            isRequestingScope,
            systemSupported,
        )

    @Test
    fun ordinaryGatePermitsWithoutEvaluatingDiagnosticUnlock() {
        assertTrue(permits(ordinaryGate = true, unlock = false))
        assertFalse(unlockEvaluated)
    }

    @Test
    fun closedOrdinaryGateReliesOnDiagnosticUnlock() {
        assertTrue(permits(ordinaryGate = false, unlock = true))
        assertTrue(unlockEvaluated)
    }

    @Test
    fun closedOrdinaryGateWithoutDiagnosticUnlockRejectsTheWrite() {
        assertFalse(permits(ordinaryGate = false, unlock = false))
        assertTrue(unlockEvaluated)
    }

    @Test
    fun turningDiagnosticModeOnIsUnlockedWhileWaitingForInjection() {
        assertTrue(diagnosticUnlock())
    }

    @Test
    fun writeThatLeavesDiagnosticModeOffIsNotAnUnlock() {
        assertFalse(diagnosticUnlock(nextVerboseLogEnabled = false))
    }

    @Test
    fun diagnosticModeAlreadyOnIsNotAnUnlock() {
        assertFalse(diagnosticUnlock(verboseLogEnabled = true))
    }

    @Test
    fun missingFrameworkServiceBlocksTheUnlock() {
        assertFalse(diagnosticUnlock(serviceAvailable = false))
    }

    @Test
    fun missingScopeBlocksTheUnlock() {
        assertFalse(diagnosticUnlock(scopesAllGranted = false))
    }

    @Test
    fun writeInProgressBlocksTheUnlock() {
        assertFalse(diagnosticUnlock(isUpdating = true))
    }

    @Test
    fun pendingScopeReplyBlocksTheUnlock() {
        assertFalse(diagnosticUnlock(isRequestingScope = true))
    }

    @Test
    fun unsupportedSystemBlocksTheUnlock() {
        assertFalse(diagnosticUnlock(systemSupported = false))
    }
}
