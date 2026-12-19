package io.github.hoerire.free.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import io.github.hoerire.free.R
import io.github.hoerire.free.framework.FrameworkConnectionState
import io.github.hoerire.free.ui.component.ArrowPreference
import io.github.hoerire.free.ui.component.FreeIcons
import io.github.hoerire.free.ui.component.PreferenceIcon
import io.github.hoerire.free.ui.component.SettingsGroup
import io.github.hoerire.free.ui.component.SwitchPreference

/**
 * 系统相关的总览页：只有一张无标题卡片，每个功能一行，参数一律放进二级页。
 *
 * 页面长度随行数增长，参数留在总览会超出可浏览范围，因此各行只放开关或入口；
 * 可用性门禁取自扩展接收者 [SystemEnhanceGates]。
 */
@Composable
internal fun SystemEnhanceGates.SystemEnhanceOverviewPage(
    state: FrameworkConnectionState,
    goBack: () -> Unit,
    navigateTo: (SystemEnhancePage) -> Unit,
    onExternalHandleEnabledChange: (Boolean) -> Unit,
    onNavigateToDragUnlock: () -> Unit,
) {
    SettingsPage(
        title = stringResource(R.string.system_enhance_title),
        onBack = goBack,
        showBack = false,
    ) {
        // 总览页只有一张无标题大卡：不显示分组名，行与行之间也不保留卡片间距，
        // 否则同一张卡片内会多出空白。
        item(key = "overview") {
            SettingsGroup(modifier = Modifier.fillMaxWidth()) {
                SwitchPreference(
                    checked = state.settings.externalHandleEnabled,
                    onCheckedChange = onExternalHandleEnabledChange,
                    title = stringResource(R.string.external_handle_title),
                    summary = stringResource(R.string.external_handle_summary),
                    enabled = enabled,
                    startAction = { PreferenceIcon(FreeIcons.NavBarImmersive, enabled) },
                )
                ArrowPreference(
                    title = stringResource(R.string.predictive_back_title),
                    summary =
                        if (predictiveBackUnsupported) {
                            stringResource(R.string.version_unsupported_title)
                        } else {
                            gestureEnhanceSummary(state)
                        },
                    onClick = { navigateTo(SystemEnhancePage.PredictiveBack) },
                    enabled = enabled,
                    startAction = { PreferenceIcon(FreeIcons.PredictiveBack, enabled) },
                )
                // 内容拖拽：按应用开启，默认关闭。参数（生效应用名单）在二级页。
                ArrowPreference(
                    title = stringResource(R.string.drag_unlock_title),
                    summary = dragUnlockSummary(state),
                    onClick = onNavigateToDragUnlock,
                    enabled = enabled,
                    startAction = { PreferenceIcon(FreeIcons.LockOpen, enabled) },
                )
                // 网速刷新的开关在「状态图标」二级页，总览只保留该二级页的入口。
                ArrowPreference(
                    title = stringResource(R.string.status_icons_title),
                    summary = stringResource(R.string.status_icons_entry_summary),
                    onClick = { navigateTo(SystemEnhancePage.StatusIcons) },
                    enabled = enabled,
                    startAction = { PreferenceIcon(FreeIcons.SignalCellularAlt, enabled) },
                )
                // 息屏锁屏：息屏通知、锁定标识、隐藏状态，都只作用于息屏与锁屏。
                ArrowPreference(
                    title = stringResource(R.string.lock_screen_title),
                    summary = stringResource(R.string.lock_screen_entry_summary),
                    onClick = { navigateTo(SystemEnhancePage.LockScreen) },
                    enabled = enabled,
                    startAction = { PreferenceIcon(FreeIcons.Lock, enabled) },
                )
                // 贴边浮标整组只跟模块总开关走，不受小窗「启用交互」总闸管理。
                ArrowPreference(
                    title = stringResource(R.string.float_group_title),
                    summary =
                        when {
                            systemUnsupported ->
                                stringResource(R.string.system_unsupported_title)
                            dockingUnsupported ->
                                stringResource(R.string.version_unsupported_title)
                            else -> stringResource(R.string.float_entry_summary)
                        },
                    onClick = { navigateTo(SystemEnhancePage.FloatHandle) },
                    enabled = floatDockEnabled,
                    startAction = {
                        PreferenceIcon(FreeIcons.PictureInPicture, floatDockEnabled)
                    },
                )
                // 更多面板的二级页承载面板过滤与数据来源，入口排在贴边浮标之后。
                ArrowPreference(
                    title = stringResource(R.string.more_panel_title),
                    summary = morePanelSummary(state),
                    onClick = { navigateTo(SystemEnhancePage.MorePanel) },
                    enabled = enabled,
                    startAction = {
                        PreferenceIcon(FreeIcons.Widgets, enabled)
                    },
                )
            }
        }
    }
}

