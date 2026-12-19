package io.github.hoerire.free.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import io.github.hoerire.free.R
import io.github.hoerire.free.config.StatusTickerIconMode
import io.github.hoerire.free.framework.FrameworkConnectionState
import io.github.hoerire.free.ui.component.ArrowPreference
import io.github.hoerire.free.ui.component.FreeIcons
import io.github.hoerire.free.ui.component.ListChoicePreference
import io.github.hoerire.free.ui.component.PreferenceIcon
import io.github.hoerire.free.ui.component.SettingsGroup
import io.github.hoerire.free.ui.component.SwitchPreference

/**
 * 状态图标二级页：网速刷新、通知图标、隐藏图标入口同处一张卡片。
 *
 * 隐藏图标的名单在其二级页维护，本页只保留入口；可用性门禁取自扩展接收者 [SystemEnhanceGates]。
 */
@Composable
internal fun SystemEnhanceGates.SystemEnhanceStatusIconsPage(
    state: FrameworkConnectionState,
    goBack: () -> Unit,
    navigateTo: (SystemEnhancePage) -> Unit,
    onNetSpeedRefreshChange: (Boolean) -> Unit,
    onNotificationIconStyleChange: (StatusTickerIconMode) -> Unit,
) {
    SettingsPage(
        title = stringResource(R.string.status_icons_title),
        onBack = goBack,
    ) {
        item(key = "statusIcons") {
            SettingsGroup(modifier = Modifier.fillMaxWidth()) {
                // 网速刷新：每秒自行采样（只统计物理网卡），只改数值与刷新频率，
                // 不负责创建图标——原厂网速显示仍要用户自行在系统设置里打开。
                // 仅在 ColorOS 17+ 可用：其它版本提示版本不支持并置灰。
                SwitchPreference(
                    checked = state.settings.netSpeedRefresh,
                    onCheckedChange = onNetSpeedRefreshChange,
                    title = stringResource(R.string.net_speed_refresh_title),
                    summary =
                        if (systemUiEnhance17Supported) {
                            stringResource(R.string.net_speed_refresh_summary)
                        } else {
                            stringResource(R.string.version_unsupported_row_summary)
                        },
                    enabled = netSpeedRefreshEnabled,
                    startAction = {
                        PreferenceIcon(FreeIcons.Speed, netSpeedRefreshEnabled)
                    },
                )
                // 通知图标：颜色直接复用系统当前通知图标的 tint，不自行判定壁纸。
                // 可选值为跟随系统 / 单色图标。
                // 与滚动通知的通知图标共用同一组取值，但设置相互独立
                // （各自保存到不同的偏好键）。
                ListChoicePreference(
                    title = stringResource(R.string.mono_notification_icons_title),
                    icon = { PreferenceIcon(FreeIcons.Image, monoIconEnabled) },
                    selected = state.settings.notificationIconStyle,
                    values = StatusTickerIconMode.entries,
                    valueText = {
                        stringResource(
                            when (it) {
                                StatusTickerIconMode.FollowSystem ->
                                    R.string.notification_icon_style_system
                                StatusTickerIconMode.Monochrome ->
                                    R.string.notification_icon_style_mono
                            },
                        )
                    },
                    onSelected = onNotificationIconStyleChange,
                    enabled = monoIconEnabled,
                    description =
                        if (monoIconSupported) {
                            stringResource(R.string.mono_notification_icons_summary)
                        } else {
                            stringResource(R.string.version_unsupported_row_summary)
                        },
                )
                // 隐藏图标：状态栏收起时隐藏选中的图标，面板展开后恢复显示；名单在二级页维护。
                ArrowPreference(
                    title = stringResource(R.string.hidden_icons_title),
                    summary = hiddenIconsSummary(state),
                    onClick = { navigateTo(SystemEnhancePage.HiddenIcons) },
                    enabled = enabled,
                    startAction = {
                        PreferenceIcon(FreeIcons.VisibilityOff, enabled)
                    },
                )
            }
        }
    }
}

