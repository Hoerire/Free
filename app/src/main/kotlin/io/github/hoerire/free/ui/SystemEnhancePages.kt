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
import io.github.hoerire.free.config.StatusIconOption
import io.github.hoerire.free.logic.SystemEnhanceHiddenIcons
import io.github.hoerire.free.config.StatusTickerIconMode
import io.github.hoerire.free.ui.component.ListChoicePreference
import io.github.hoerire.free.config.PredictiveBackMode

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

/**
 * 隐藏图标二级页：每个图标项一行开关，名单经 [onHiddenStatusIconsChange] 以 transform 写回。
 *
 * 可用性门禁取自扩展接收者 [SystemEnhanceGates]。
 */
@Composable
internal fun SystemEnhanceGates.SystemEnhanceHiddenIconsPage(
    state: FrameworkConnectionState,
    goBack: () -> Unit,
    onHiddenStatusIconsChange: (BubbleSettingsTransform) -> Unit,
) {
    SettingsPage(
        title = stringResource(R.string.hidden_icons_title),
        onBack = goBack,
    ) {
        item(key = "hiddenIcons") {
            SettingsGroup(modifier = Modifier.fillMaxWidth()) {
                // 「信号」已隐藏时，WiFi / 制式 / 网络指示由它统一接管：
                // 对应行置灰并显示为已隐藏，已保存的单独勾选不改动（「信号」未隐藏时照常可用）。
                val signalOn =
                    state.settings.hiddenStatusIcons.contains(
                        StatusIconOption.Signal.key,
                    )
                StatusIconOption.entries.forEach { option ->
                    val implied = SystemEnhanceHiddenIcons.impliedBySignal(signalOn, option)
                    SwitchPreference(
                        checked =
                            state.settings.hiddenStatusIcons.contains(option.key) ||
                                implied,
                        onCheckedChange = { hide ->
                            // 勾选结果按 transform 收到的最新名单计算：若使用组合期捕获的旧名单，
                            // 快速连续拨动会丢失其中的更新。
                            onHiddenStatusIconsChange { snapshot ->
                                snapshot.copy(
                                    hiddenStatusIcons =
                                        SystemEnhanceHiddenIcons.toggled(
                                            snapshot.hiddenStatusIcons,
                                            option.key,
                                            hide,
                                        ),
                                )
                            }
                        },
                        title = stringResource(option.titleRes()),
                        summary =
                            when {
                                option == StatusIconOption.Signal ->
                                    stringResource(R.string.hidden_icon_signal_summary)
                                implied ->
                                    stringResource(R.string.hidden_icon_follows_signal)
                                else -> null
                            },
                        enabled = enabled && !implied,
                    )
                }
            }
        }
    }
}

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

/**
 * 手势相关二级页：返回手势、方向提示、滑动距离、桌面支持、桌面手势直接放在本页，不单开二级页。
 *
 * 可用性门禁取自扩展接收者 [SystemEnhanceGates]。
 */
@Composable
internal fun SystemEnhanceGates.SystemEnhancePredictiveBackPage(
    state: FrameworkConnectionState,
    goBack: () -> Unit,
    onPredictiveBackModeChange: (PredictiveBackMode) -> Unit,
    onPredictiveBackSwipeDistanceDpChange: (Int) -> Unit,
    onPredictiveBackTiltChange: (Boolean) -> Unit,
    onPredictiveBackDesktopChange: (Boolean) -> Unit,
    onDesktopSwipePanelChange: (Boolean) -> Unit,
) {
    SettingsPage(
        title = stringResource(R.string.predictive_back_title),
        onBack = goBack,
    ) {
        item(key = "predictiveBack") {
            SettingsGroup(modifier = Modifier.fillMaxWidth()) {
                // 返回手势只支持 ColorOS 17+：页内顶部明确提示，下面所有选项置灰不可操作。
                if (predictiveBackUnsupported) {
                    SupportNoticeRow(
                        title = stringResource(R.string.version_unsupported_title),
                        summary = stringResource(R.string.version_unsupported_summary),
                    )
                }
                // 返回手势：模式 / 方向提示 / 滑动距离直接放在本页，不单开二级页。
                ListChoicePreference(
                    title = stringResource(R.string.predictive_back_mode_title),
                    icon = {
                        PreferenceIcon(FreeIcons.PredictiveBack, predictiveBackEnabled)
                    },
                    selected = state.settings.predictiveBackMode,
                    values = PredictiveBackMode.entries,
                    valueText = { stringResource(predictiveBackModeLabelRes(it)) },
                    onSelected = onPredictiveBackModeChange,
                    enabled = predictiveBackEnabled,
                    description = stringResource(R.string.predictive_back_mode_summary),
                )
                // 方向提示：返回手势的可选绘制；「返回手势」选「跟随系统」时一并置灰。
                SwitchPreference(
                    checked = state.settings.predictiveBackTilt,
                    onCheckedChange = onPredictiveBackTiltChange,
                    title = stringResource(R.string.predictive_back_tilt_title),
                    summary = stringResource(R.string.predictive_back_tilt_summary),
                    enabled = swipeSub,
                    startAction = {
                        PreferenceIcon(FreeIcons.SwapVert, swipeSub)
                    },
                )
                // 滑动距离只在返回手势接管时才有意义，「跟随系统」时置灰。
                RemoteDpSliderPreference(
                    icon = FreeIcons.SwipeDown,
                    confirmedValue = state.settings.predictiveBackSwipeDistanceDp,
                    isUpdating = state.isUpdating,
                    enabled = swipeSub,
                    title = stringResource(R.string.predictive_back_swipe_distance_title),
                    summary = stringResource(R.string.predictive_back_swipe_distance_summary),
                    minDp = ModulePreferences.MIN_PREDICTIVE_BACK_SWIPE_DISTANCE_DP,
                    maxDp = ModulePreferences.MAX_PREDICTIVE_BACK_SWIPE_DISTANCE_DP,
                    coerceDp = ModulePreferences::coercePredictiveBackSwipeDistanceDp,
                    // 距离没有屏幕叠加预览，回调只为满足滑条接口。
                    onPreviewChange = {},
                    onCommit = onPredictiveBackSwipeDistanceDpChange,
                )
                // 桌面支持：桌面没有返回目标，系统不会开始返回手势；开启后由模块补上识别。
                // 「返回手势」跟随系统时同样置灰。
                SwitchPreference(
                    checked = state.settings.predictiveBackDesktop,
                    onCheckedChange = onPredictiveBackDesktopChange,
                    title = stringResource(R.string.predictive_back_desktop_title),
                    summary = stringResource(R.string.predictive_back_desktop_summary),
                    enabled = swipeSub,
                    startAction = {
                        PreferenceIcon(FreeIcons.Gesture, swipeSub)
                    },
                )
                // 桌面手势：桌面下快速上滑再折返下滑打开更多面板。
                // 只跟模块总开关走，不受底角手势、返回手势开关影响：虽排在「桌面支持」下方，
                // 但不用 swipeSub，返回手势选「跟随系统」或版本不支持时仍可开启。
                SwitchPreference(
                    checked = state.settings.desktopSwipePanel,
                    onCheckedChange = onDesktopSwipePanelChange,
                    title = stringResource(R.string.desktop_swipe_title),
                    summary = stringResource(R.string.desktop_swipe_summary),
                    enabled = enabled,
                    startAction = { PreferenceIcon(FreeIcons.SwipeDown, enabled) },
                )
            }
        }
    }
}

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
