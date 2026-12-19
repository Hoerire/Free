package io.github.hoerire.free.ui

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import io.github.hoerire.free.R
import io.github.hoerire.free.framework.FrameworkConnectionIssue
import io.github.hoerire.free.framework.FrameworkConnectionState
import io.github.hoerire.free.framework.FrameworkConnectionStatus
import io.github.hoerire.free.theme.FreeText
import io.github.hoerire.free.theme.FreeUI
import io.github.hoerire.free.ui.component.ArrowPreference
import io.github.hoerire.free.ui.component.BasicComponent
import io.github.hoerire.free.ui.component.FreeIcons
import io.github.hoerire.free.ui.component.PreferenceIcon
import io.github.hoerire.free.ui.component.SwitchPreference

/** 模块总开关与框架连接状态：配置能否写入取决于这里的连接结果。 */
@Composable
internal fun RuntimeSettings(
    state: FrameworkConnectionState,
    waitingForConnection: Boolean,
    onModuleEnabledChange: (Boolean) -> Unit,
    onRequestScopes: () -> Unit,
) {
    val presentation = frameworkPresentation(state)
    // 写入配置期间不切换文案：isUpdating 只用于禁用交互。
    // 改用更短的文案会改变该行行数，整页高度随之跳动。
    val moduleSummary =
        when {
            // 诊断模式一开就报这条，不等下次更新/重启；连接状态不该影响这段文案。
            state.settings.verboseLogEnabled ->
                stringResource(R.string.module_enabled_summary_diagnostic)
            state.status == FrameworkConnectionStatus.Waiting && state.serviceAvailable ->
                stringResource(R.string.module_enabled_summary_process_waiting)
            !state.canChangeSettings && state.status != FrameworkConnectionStatus.Connected ->
                stringResource(R.string.module_enabled_summary_waiting)
            state.missingScopes.isNotEmpty() -> stringResource(R.string.module_enabled_summary_scope)
            state.settings.enabled -> stringResource(R.string.module_enabled_summary_on)
            else -> stringResource(R.string.module_enabled_summary_off)
        }
    // 等待连接（Waiting）时「启用模块」与「排除列表」一律强制置灰，诊断模式也不例外；
    // 诊断模式的临时编辑只适用于其它设置项（它们仍只由 settingsEditable 控制）。
    val moduleEditable = state.settingsEditable && !waitingForConnection
    // 作用域申请只依赖框架服务，等待注入进程时也必须可操作。
    val showScopeAction = state.serviceAvailable && state.missingScopes.isNotEmpty()
    SwitchPreference(
        checked = state.settings.enabled,
        onCheckedChange = onModuleEnabledChange,
        title = stringResource(R.string.module_enabled_title),
        summary = moduleSummary,
        enabled = moduleEditable,
        startAction = {
            PreferenceIcon(FreeIcons.PowerSettingsNew, moduleEditable)
        },
    )
    BasicComponent(
        title = stringResource(R.string.framework_service_title),
        summary = presentation.summary,
        onClick = null,
        enabled = !waitingForConnection,
        startAction = { PreferenceIcon(FreeIcons.Extension, enabled = !waitingForConnection) },
        endActions = {
            FreeText(
                text = presentation.label,
                color = if (waitingForConnection) {
                    FreeUI.colors.labelTertiary
                } else {
                    FreeUI.colors.labelSecondary
                },
                style = FreeUI.textStyles.bodyS,
            )
        },

    )
    AnimatedVisibility(visible = showScopeAction) {
        ArrowPreference(
            title = stringResource(R.string.scope_title),
            summary =
                if (state.isRequestingScope) stringResource(R.string.scope_requesting)
                else if (state.issue == FrameworkConnectionIssue.ScopeRequestFailed) {
                    stringResource(R.string.scope_request_failed)
                } else {
                    stringResource(
                        R.string.scope_missing,
                        state.missingScopes.joinToString(" · "),
                    )
                },
            onClick = onRequestScopes,
            enabled = state.canRequestScope,
            startAction = { PreferenceIcon(FreeIcons.AccountTree, state.canRequestScope) },
        )
    }
}

@Composable
private fun frameworkPresentation(state: FrameworkConnectionState): FrameworkPresentation =
    when (state.status) {
        FrameworkConnectionStatus.Waiting -> FrameworkPresentation(stringResource(R.string.framework_status_waiting), stringResource(R.string.framework_waiting_summary))
        FrameworkConnectionStatus.Connected -> {
            val unknown = stringResource(R.string.framework_unknown_value)
            FrameworkPresentation(
                stringResource(R.string.framework_status_connected),
                stringResource(
                    R.string.framework_connected_summary,
                    state.frameworkName ?: unknown,
                    state.frameworkVersion ?: unknown,
                    state.apiVersion?.toString() ?: unknown,
                ),
            )
        }
        FrameworkConnectionStatus.Incompatible -> FrameworkPresentation(stringResource(R.string.framework_status_incompatible), stringResource(state.issue.incompatibleSummary()))
        FrameworkConnectionStatus.Error -> FrameworkPresentation(stringResource(R.string.framework_status_error), stringResource(state.issue.errorSummary()))
    }

@StringRes
private fun FrameworkConnectionIssue?.incompatibleSummary(): Int =
    when (this) {
        FrameworkConnectionIssue.ServiceApiTooOld -> R.string.framework_api_too_old_summary
        FrameworkConnectionIssue.RemoteCapabilityMissing -> R.string.framework_remote_missing_summary
        FrameworkConnectionIssue.SystemCapabilityMissing -> R.string.framework_system_missing_summary
        FrameworkConnectionIssue.MultipleServices -> R.string.framework_multiple_services_summary
        else -> R.string.framework_connection_failed_summary
    }

@StringRes
private fun FrameworkConnectionIssue?.errorSummary(): Int =
    when (this) {
        FrameworkConnectionIssue.WriteFailed -> R.string.framework_write_failed_summary
        else -> R.string.framework_connection_failed_summary
    }

private data class FrameworkPresentation(val label: String, val summary: String)
