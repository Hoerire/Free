package io.github.hoerire.free.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import io.github.hoerire.free.R
import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.framework.FrameworkConnectionState
import io.github.hoerire.free.ui.component.ArrowPreference
import io.github.hoerire.free.ui.component.FreeIcons
import io.github.hoerire.free.ui.component.PreferenceIcon
import io.github.hoerire.free.ui.component.SettingsGroup
import io.github.hoerire.free.ui.component.SupportNoticeRow
import io.github.hoerire.free.ui.component.SwitchPreference

/**
 * 贴边浮标二级页：页内顶部按需显示版本提示，其后依次是自动贴边、贴边挂机、贴边白条、透明程度、贴边数量。
 *
 * 行序是用户定稿的，不得调整；贴边整组只跟模块总开关走，不受小窗「启用交互」总闸管理。
 * 可用性门禁取自扩展接收者 [SystemEnhanceGates]。
 */
@Composable
internal fun SystemEnhanceGates.SystemEnhanceFloatHandlePage(
    state: FrameworkConnectionState,
    goBack: () -> Unit,
    onNavigateToAutoDock: () -> Unit,
    onFloatKeepAliveChange: (Boolean) -> Unit,
    onFloatHandleWhiteBarChange: (Boolean) -> Unit,
    onFloatHandleWhiteBarAlphaChange: (Int) -> Unit,
    onFloatHandleMaxCountChange: (Int) -> Unit,
) {
    SettingsPage(
        title = stringResource(R.string.float_group_title),
        onBack = goBack,
    ) {
        item(key = "floatHandle") {
            SettingsGroup(modifier = Modifier.fillMaxWidth()) {
                // 贴边在 ColorOS 15 与非 ColorOS 上全部不可用（仅 ColorOS 16+ 支持）：
                // 页内顶部提示，下面的贴边项全部置灰。
                if (dockingUnsupported) {
                    SupportNoticeRow(
                        title = stringResource(R.string.version_unsupported_title),
                        summary = stringResource(
                            R.string.version_unsupported_coloros16_summary,
                        ),
                    )
                }
                DockBehaviorRows(
                    state = state,
                    onNavigateToAutoDock = onNavigateToAutoDock,
                    onFloatKeepAliveChange = onFloatKeepAliveChange,
                )
                FloatHandleDisplayRows(
                    state = state,
                    onFloatHandleWhiteBarChange = onFloatHandleWhiteBarChange,
                    onFloatHandleWhiteBarAlphaChange = onFloatHandleWhiteBarAlphaChange,
                    onFloatHandleMaxCountChange = onFloatHandleMaxCountChange,
                )
            }
        }
    }
}

/**
 * 贴边行为两行：自动贴边、贴边挂机。
 *
 * 两行受 ColorOS 16+ 门禁控制，与受 ColorOS 17+ 门禁控制的贴边白条分属不同版本线；
 * 卡片内容分两个函数声明，否则页面函数超过单函数 120 行的上限。
 */
@Composable
private fun SystemEnhanceGates.DockBehaviorRows(
    state: FrameworkConnectionState,
    onNavigateToAutoDock: () -> Unit,
    onFloatKeepAliveChange: (Boolean) -> Unit,
) {
        // 自动贴边：名单非空即开启，名单在它自己的二级页维护；贴边不支持时置灰。
        ArrowPreference(
            title = stringResource(R.string.auto_dock_title),
            summary =
                if (dockingUnsupported) {
                    stringResource(
                        R.string.version_unsupported_coloros16_row_summary,
                    )
                } else {
                    autoDockSummary(state)
                },
            onClick = onNavigateToAutoDock,
            enabled = floatDockEnabled,
            startAction = {
                PreferenceIcon(FreeIcons.SwipeRight, floatDockEnabled)
            },
        )
        // 贴边挂机：应用收起为贴边浮标后保持继续运行；贴边不支持时置灰。
        SwitchPreference(
            checked = state.settings.floatKeepAlive,
            onCheckedChange = onFloatKeepAliveChange,
            title = stringResource(R.string.float_keep_alive_title),
            summary =
                if (dockingUnsupported) {
                    stringResource(
                        R.string.version_unsupported_coloros16_row_summary,
                    )
                } else {
                    stringResource(R.string.float_keep_alive_summary)
                },
            enabled = floatDockEnabled,
            startAction = {
                PreferenceIcon(FreeIcons.ElectricalServices, floatDockEnabled)
            },
        )
}

/** 贴边浮标的显示参数三行：贴边白条、透明程度、贴边数量。 */
@Composable
private fun SystemEnhanceGates.FloatHandleDisplayRows(
    state: FrameworkConnectionState,
    onFloatHandleWhiteBarChange: (Boolean) -> Unit,
    onFloatHandleWhiteBarAlphaChange: (Int) -> Unit,
    onFloatHandleMaxCountChange: (Int) -> Unit,
) {
        // 贴边白条：仅改变贴边浮标收起态的外观，点开仍走系统逻辑。
        // 仅 ColorOS 17+ 可用，其它情况提示版本不支持并置灰。
        SwitchPreference(
            checked = state.settings.floatHandleWhiteBar,
            onCheckedChange = onFloatHandleWhiteBarChange,
            title = stringResource(R.string.float_handle_white_bar_title),
            summary =
                if (floatHandleWhiteBarUnsupported) {
                    stringResource(R.string.version_unsupported_row_summary)
                } else {
                    stringResource(R.string.float_handle_white_bar_summary)
                },
            enabled = whiteBarEnabled,
            startAction = {
                PreferenceIcon(FreeIcons.CropPortrait, whiteBarEnabled)
            },
        )
        // 透明程度：与贴边白条绑定，白条关掉时没有可绘制的对象；版本不支持时一并置灰。
        RemoteDpSliderPreference(
            icon = FreeIcons.CropPortrait,
            confirmedValue = state.settings.floatHandleWhiteBarAlpha,
            isUpdating = state.isUpdating,
            enabled = whiteBarEnabled && state.settings.floatHandleWhiteBar,
            title =
                stringResource(R.string.float_handle_white_bar_alpha_title),
            summary =
                if (floatHandleWhiteBarUnsupported) {
                    stringResource(R.string.version_unsupported_row_summary)
                } else {
                    stringResource(R.string.float_handle_white_bar_alpha_summary)
                },
            minDp = ModulePreferences.MIN_FLOAT_HANDLE_WHITE_BAR_ALPHA,
            maxDp = ModulePreferences.MAX_FLOAT_HANDLE_WHITE_BAR_ALPHA,
            coerceDp = ModulePreferences::coerceFloatHandleWhiteBarAlpha,
            onPreviewChange = {},
            onCommit = onFloatHandleWhiteBarAlphaChange,
            valueUnitRes = R.string.percent_value,
        )
        // 贴边数量：同时保留的贴边浮标个数；贴边不支持时一并置灰。
        RemoteDpSliderPreference(
            icon = FreeIcons.SwipeRight,
            confirmedValue = state.settings.floatHandleMaxCount,
            isUpdating = state.isUpdating,
            enabled = floatDockEnabled,
            title = stringResource(R.string.float_handle_max_title),
            summary =
                if (dockingUnsupported) {
                    stringResource(
                        R.string.version_unsupported_coloros16_row_summary,
                    )
                } else {
                    stringResource(R.string.float_handle_max_summary)
                },
            minDp = ModulePreferences.MIN_FLOAT_HANDLE_MAX_COUNT,
            maxDp = ModulePreferences.MAX_FLOAT_HANDLE_MAX_COUNT,
            coerceDp = ModulePreferences::coerceFloatHandleMaxCount,
            onPreviewChange = {},
            onCommit = onFloatHandleMaxCountChange,
            showDpUnit = false,
        )
}

