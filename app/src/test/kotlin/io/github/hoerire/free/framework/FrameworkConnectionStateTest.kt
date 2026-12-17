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
        systemSupported: Boolean = true,
    ) = FrameworkConnectionState(
        status = status,
        serviceAvailable = serviceAvailable,
        settings = ModuleSettingsSnapshot(verboseLogEnabled = diagnostic),
        grantedScopes = scopes,
        systemSupported = systemSupported,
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
    fun unsupportedSystemDisablesEverySettingEvenWhenConnected() {
        val state = state(status = FrameworkConnectionStatus.Connected, systemSupported = false)
        assertFalse("非 ColorOS 全部设置项置灰", state.settingsEditable)
        assertFalse("非 ColorOS 所有写入被拦下", state.canChangeSettings)
    }

    @Test
    fun unsupportedSystemAlsoBlocksScopeRequests() {
        val state =
            state(
                status = FrameworkConnectionStatus.Connected,
                scopes = emptySet(),
                systemSupported = false,
            )
        assertTrue("确实存在缺失作用域", state.missingScopes.isNotEmpty())
        assertFalse("非 ColorOS 作用域申请入口也禁用", state.canRequestScope)
        assertFalse(state.settingsEditable)
        assertFalse(state.canChangeSettings)
    }

    @Test
    fun unsupportedSystemCannotBeUnlockedByDiagnosticMode() {
        val state =
            state(
                status = FrameworkConnectionStatus.Waiting,
                diagnostic = true,
                systemSupported = false,
            )
        assertFalse("诊断模式不能绕过非 ColorOS 全局禁用", state.settingsEditable)
        assertFalse(state.canChangeSettings)
    }

    @Test
    fun supportedSystemKeepsSettingsEditable() {
        val state = state(status = FrameworkConnectionStatus.Connected, systemSupported = true)
        assertTrue("ColorOS 系统不全局禁用", state.settingsEditable)
        assertTrue(state.canChangeSettings)
        assertTrue(state.systemSupported)
    }

    @Test
    fun supportedSystemStillAllowsScopeRequest() {
        val state = state(status = FrameworkConnectionStatus.Connected, scopes = emptySet())
        assertTrue(state.canRequestScope)
    }

    @Test
    fun diagnosticIsNotASubstituteForAConnectedProcessWhenUpdating() {
        val state = state(diagnostic = true, updating = true)
        // 写入期间照旧挡住新写入，但控件可用性不跟着抖。
        assertFalse(state.canChangeSettings)
        assertTrue(state.settingsEditable)
    }
}
