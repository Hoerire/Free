package io.github.hoerire.free.framework

import io.github.hoerire.free.config.ModuleSettingsSnapshot
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 「诊断模式」对写入门禁的放宽：只放开"必须有已注入进程"，其余条件照旧。 */
class FrameworkConnectionStateTest {
    private fun state(
        status: FrameworkConnectionStatus = FrameworkConnectionStatus.Waiting,
        diagnostic: Boolean = false,
        serviceAvailable: Boolean = true,
        scopes: Set<String> = FrameworkConnectionState.REQUIRED_SCOPES,
        updating: Boolean = false,
    ) = FrameworkConnectionState(
        status = status,
        serviceAvailable = serviceAvailable,
        settings = ModuleSettingsSnapshot(verboseLogEnabled = diagnostic),
        grantedScopes = scopes,
        isUpdating = updating,
    )

    @Test
    fun waitingWithoutDiagnosticKeepsSettingsLocked() {
        val state = state()
        assertFalse(state.settingsEditable)
        assertFalse(state.canChangeSettings)
    }

    @Test
    fun waitingWithDiagnosticAllowsWriting() {
        val state = state(diagnostic = true)
        assertTrue(state.settingsEditable)
        assertTrue(state.canChangeSettings)
    }

    @Test
    fun diagnosticStillRequiresEveryScope() {
        val state = state(diagnostic = true, scopes = emptySet())
        assertFalse(state.settingsEditable)
        assertFalse(state.canChangeSettings)
    }

    @Test
    fun diagnosticStillRequiresFrameworkService() {
        val state = state(diagnostic = true, serviceAvailable = false)
        assertFalse(state.settingsEditable)
        assertFalse(state.canChangeSettings)
    }

    @Test
    fun connectedWorksWithoutDiagnostic() {
        val state = state(status = FrameworkConnectionStatus.Connected)
        assertTrue(state.settingsEditable)
        assertTrue(state.canChangeSettings)
    }

    @Test
    fun diagnosticIsNotASubstituteForAConnectedProcessWhenUpdating() {
        val state = state(diagnostic = true, updating = true)
        // 写入期间照旧挡住新写入，但控件可用性不跟着抖。
        assertFalse(state.canChangeSettings)
        assertTrue(state.settingsEditable)
    }
}
