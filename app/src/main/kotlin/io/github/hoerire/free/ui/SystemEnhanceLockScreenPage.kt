package io.github.hoerire.free.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import io.github.hoerire.free.R
import io.github.hoerire.free.config.StatusTickerIconMode
import io.github.hoerire.free.framework.FrameworkConnectionState
import io.github.hoerire.free.ui.component.FreeIcons
import io.github.hoerire.free.ui.component.ListChoicePreference
import io.github.hoerire.free.ui.component.PreferenceIcon
import io.github.hoerire.free.ui.component.SettingsGroup
import io.github.hoerire.free.ui.component.SwitchPreference

/**
 * 息屏锁屏二级页：息屏通知、锁定标识、隐藏状态同处一张卡片，都只作用于息屏与锁屏。
 *
 * 可用性门禁取自扩展接收者 [SystemEnhanceGates]。
 */
@Composable
internal fun SystemEnhanceGates.SystemEnhanceLockScreenPage(
    state: FrameworkConnectionState,
    goBack: () -> Unit,
    onAodIconStyleChange: (StatusTickerIconMode) -> Unit,
    onHideLockIconChange: (Boolean) -> Unit,
    onHideKeyguardStatusBarChange: (Boolean) -> Unit,
) {
    SettingsPage(
        title = stringResource(R.string.lock_screen_title),
        onBack = goBack,
    ) {
        item(key = "lockScreen") {
            SettingsGroup(modifier = Modifier.fillMaxWidth()) {
                // 息屏通知：息屏显示（AOD）时钟下方一排通知图标的显示方式，
                // 与通知图标分别保存、互不影响。
                ListChoicePreference(
                    title = stringResource(R.string.aod_icon_mono_title),
                    icon = { PreferenceIcon(FreeIcons.Contrast, monoIconEnabled) },
                    selected = state.settings.aodIconStyle,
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
                    onSelected = onAodIconStyleChange,
                    enabled = monoIconEnabled,
                    description =
                        if (monoIconSupported) {
                            stringResource(R.string.aod_icon_mono_summary)
                        } else {
                            stringResource(R.string.version_unsupported_row_summary)
                        },
                )
                // 锁定标识：锁屏页面顶部的锁图标，上锁与解锁两种状态都不显示。
                // 仅 ColorOS 17+ 可用，其它版本提示版本不支持并置灰。
                SwitchPreference(
                    checked = state.settings.hideLockIcon,
                    onCheckedChange = onHideLockIconChange,
                    title = stringResource(R.string.hide_lock_icon_title),
                    summary =
                        if (systemUiEnhance17Supported) {
                            stringResource(R.string.hide_lock_icon_summary)
                        } else {
                            stringResource(R.string.version_unsupported_row_summary)
                        },
                    enabled = lockScreenHideEnabled,
                    startAction = {
                        PreferenceIcon(FreeIcons.Lock, lockScreenHideEnabled)
                    },
                )
                // 隐藏状态：锁屏页面下隐藏整条状态栏。
                // 仅 ColorOS 17+ 可用，其它版本提示版本不支持并置灰。
                SwitchPreference(
                    checked = state.settings.hideKeyguardStatusBar,
                    onCheckedChange = onHideKeyguardStatusBarChange,
                    title = stringResource(R.string.hide_keyguard_statusbar_title),
                    summary =
                        if (systemUiEnhance17Supported) {
                            stringResource(R.string.hide_keyguard_statusbar_summary)
                        } else {
                            stringResource(R.string.version_unsupported_row_summary)
                        },
                    enabled = lockScreenHideEnabled,
                    startAction = {
                        PreferenceIcon(
                            FreeIcons.VisibilityOff,
                            lockScreenHideEnabled,
                        )
                    },
                )
            }
        }
    }
}

