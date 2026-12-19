package io.github.hoerire.free.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import io.github.hoerire.free.R
import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.config.PanelDataSource
import io.github.hoerire.free.config.StatusTickerIconMode
import io.github.hoerire.free.config.PredictiveBackMode
import io.github.hoerire.free.config.StatusIconOption
import io.github.hoerire.free.framework.FrameworkConnectionState
import io.github.hoerire.free.platform.coloros.ColorOsPlatform
import io.github.hoerire.free.platform.coloros.ColorOsSupportPolicy
import io.github.hoerire.free.ui.component.ArrowPreference
import io.github.hoerire.free.ui.component.ListChoicePreference
import io.github.hoerire.free.ui.component.PreferenceIcon
import io.github.hoerire.free.ui.component.SettingsGroup
import io.github.hoerire.free.ui.component.SupportNoticeRow
import io.github.hoerire.free.ui.component.SwitchPreference
import io.github.hoerire.free.ui.shell.LocalFreeTabBarVisibility
import io.github.hoerire.free.ui.component.FreeIcons

/**
 * 系统相关。
 *
 * 总览页**只有一张卡片**：一功能一行，参数一律进二级页，否则页面长度会超出可浏览范围。
 * 状态图标二级页 `SystemEnhancePage.StatusIcons`：网速刷新位于该二级页，总览只留一行入口。
 * 贴边浮标那一组（不在「灵动小窗」页）同样收为一个入口，入口指向二级页
 * `SystemEnhancePage.FloatHandle`，**行序是用户定稿的**：自动贴边 → 贴边挂机 →
 * 贴边白条 → 透明程度 → 贴边数量（自动贴边在最上面）。
 * 这一组**不受小窗「启用交互」总闸管理**（只跟模块总开关走），所以用 `floatEnabled`，
 * 不是「灵动小窗」页那个 `sub = enabled && zoomInteractionEnabled`。
 *
 * 二级页走与顶层路由同一套滑动转场：graphicsLayer 平移，不重排页面、不产生输入阻断层。
 */
private enum class SystemEnhancePage {
    Overview,
    StatusIcons,
    /** 息屏锁屏：单色通知（息屏显示）、锁定标识与隐藏状态。 */
    LockScreen,
    HiddenIcons,
    PredictiveBack,
    FloatHandle,
    /** 更多面板：面板过滤与数据来源（系统相关下的二级页）。 */
    MorePanel,
}

@Composable
internal fun SystemEnhanceScreen(
    state: FrameworkConnectionState,
    /** 本页是否为当前顶层路由：只有为 true 时才接管返回键。 */
    active: Boolean,
    onBack: () -> Unit,
    onExternalHandleEnabledChange: (Boolean) -> Unit,
    onNavigateToDragUnlock: () -> Unit,
    onPredictiveBackModeChange: (PredictiveBackMode) -> Unit,
    onPredictiveBackSwipeDistanceDpChange: (Int) -> Unit,
    onPredictiveBackTiltChange: (Boolean) -> Unit,
    onPredictiveBackDesktopChange: (Boolean) -> Unit,
    onNavigateToPanelHidden: () -> Unit,
    // 更多面板的数据来源：系统原生 / 模块数据（默认模块数据）。
    onPanelDataSourceChange: (PanelDataSource) -> Unit,
    // 更多面板的桌面手势：桌面下快速上滑再折返下滑打开面板。
    onDesktopSwipePanelChange: (Boolean) -> Unit,
    // 贴边浮标整组属于本页（不在「灵动小窗」页）；它只跟模块总开关走，见下方 floatEnabled。
    onFloatKeepAliveChange: (Boolean) -> Unit,
    onFloatHandleWhiteBarChange: (Boolean) -> Unit,
    onFloatHandleWhiteBarAlphaChange: (Int) -> Unit,
    onFloatHandleMaxCountChange: (Int) -> Unit,
    onNavigateToAutoDock: () -> Unit,
    onNetSpeedRefreshChange: (Boolean) -> Unit,
    // 通知图标单色：跟随系统当前通知图标颜色，压掉应用自带的彩色。
    onNotificationIconStyleChange: (StatusTickerIconMode) -> Unit,
    // 息屏显示：息屏时钟下方通知图标的显示方式，与上面那条互不影响。
    onAodIconStyleChange: (StatusTickerIconMode) -> Unit,
    // 锁定标识：锁屏顶部的锁标识（上锁 / 解锁两种状态）都不显示。
    onHideLockIconChange: (Boolean) -> Unit,
    // 隐藏状态：锁屏页面下隐藏整条状态栏。
    onHideKeyguardStatusBarChange: (Boolean) -> Unit,
    // 隐藏图标：收起时隐藏选中的状态图标，下拉面板展开后恢复。
    onHiddenStatusIconsChange: (BubbleSettingsTransform) -> Unit,
) {
    val pageStack = remember { mutableStateListOf(SystemEnhancePage.Overview) }
    val transition = remember { RouteTransitionState(SystemEnhancePage.Overview) }
    val page = pageStack.last()
    // 标签页内部的二级页：栈里不再是根页时，悬浮底栏让位（顶层栈的二级页由外壳判断）。
    val tabBar = LocalFreeTabBarVisibility.current
    DisposableEffect(active, page, tabBar) {
        val immersive = active && page != SystemEnhancePage.Overview
        if (immersive && tabBar != null) {
            tabBar.pushImmersive()
            onDispose { tabBar.popImmersive() }
        } else {
            onDispose {}
        }
    }
    val navigateTo: (SystemEnhancePage) -> Unit = { target ->
        if (pageStack.last() != target) {
            pageStack.add(target)
            transition.switchTo(target, forward = true)
        }
    }
    // 逐级返回：栈里目前最多两层，但统一退回「上一页」而不是硬编码总览，后续加层级不用再改。
    val backOne: () -> Unit = {
        if (pageStack.size > 1) {
            pageStack.removeAt(pageStack.lastIndex)
            transition.switchTo(
                pageStack.lastOrNull() ?: SystemEnhancePage.Overview,
                forward = false,
            )
        }
    }
    val goBack: () -> Unit = { if (page == SystemEnhancePage.Overview) onBack() else backOne() }
    val colorOsSupport = remember { ColorOsPlatform.support }
    val predictiveBackUnsupported =
        ColorOsSupportPolicy.predictiveBackVersionUnsupported(colorOsSupport)
    val floatHandleWhiteBarUnsupported =
        ColorOsSupportPolicy.floatHandleWhiteBarVersionUnsupported(colorOsSupport)
    // 贴边全部逻辑只在 ColorOS 16+ 可用：日志显示 ColorOS 15 贴边不可用，整组置灰并提示版本不支持。
    val dockingUnsupported = ColorOsSupportPolicy.dockingVersionUnsupported(colorOsSupport)
    // 单色通知图标（状态栏 / AOD / 滚动通知）仅 ColorOS 17+ 可用。
    val monoIconSupported = ColorOsSupportPolicy.monoIconSupported(colorOsSupport)
    val enabled = state.settingsEditable && state.settings.enabled
    val monoIconEnabled =
        ColorOsSupportPolicy.monoIconControlsEnabled(enabled, colorOsSupport)
    // 网速刷新、锁定标识、隐藏状态的 SystemUI hook 只在 ColorOS 17+ 安装，
    // 页面按同一版本线置灰并提示版本不支持，避免低版本可开不生效。
    val systemUiEnhance17Supported = colorOsSupport.isColorOs17OrNewer
    val netSpeedRefreshEnabled = enabled && systemUiEnhance17Supported
    val lockScreenHideEnabled = enabled && systemUiEnhance17Supported
    // 「手势相关」页不单独设总开关，返回手势这一组直接跟模块总开关走。
    // 「返回手势」选「跟随系统」时，下方所有选项（方向提示、滑动距离、桌面支持）
    // 一起置灰，界面与行为同步停用；选任一接管方案后按各自开关恢复可用。
    // 返回手势只支持 ColorOS 17+：非 17（含非 ColorOS 与旧版 ColorOS）整组置灰并提示版本不支持。
    val predictiveBackEnabled =
        ColorOsSupportPolicy.predictiveBackControlsEnabled(enabled, colorOsSupport)
    val swipeSub =
        predictiveBackEnabled && state.settings.predictiveBackMode != PredictiveBackMode.Disabled
    // 贴边浮标整组**不受小窗「启用交互」总闸管理**（只跟模块总开关走，与其它系统相关项一致）：
    // 它管理的是窗口收起为贴边浮标后的生命周期与绘制；关闭「启用交互」不影响这组开关。
    val floatEnabled = enabled
    // 贴边整组（自动贴边 / 贴边挂机 / 贴边数量 + 入口）只在 ColorOS 16+ 可用。
    val floatDockEnabled =
        ColorOsSupportPolicy.dockingControlsEnabled(floatEnabled, colorOsSupport)
    // 贴边白条只支持 ColorOS 17+：在贴边组的基础上再要求 17。
    val whiteBarEnabled =
        ColorOsSupportPolicy.floatHandleWhiteBarControlsEnabled(floatEnabled, colorOsSupport)

    // 二级页在顶层路由之内：系统返回键必须先退出二级页，再退出本页。
    // **必须同时判 active**：本页在 PageStackHost 里常驻组合，若压了别的路由（如气泡通知），
    // 只判 page 会让这里的 BackHandler 抢走返回键——表现为「按返回没反应、再按直接回总览」。
    BackHandler(enabled = active && page != SystemEnhancePage.Overview) { backOne() }

    PageStackHost(
        stack = pageStack,
        state = transition,
        modifier = Modifier.fillMaxWidth(),
        stateKey = { route -> route.name },
    ) { current ->
        when (current) {
            SystemEnhancePage.Overview ->
                SettingsPage(
                    title = stringResource(R.string.system_enhance_title),
                    onBack = goBack,
                    showBack = false,
                ) {
                    // 总览页只有一张无标题大卡：不显示分组名，分组之间也不保留卡片间距，
                    // 否则六行之间会多出两段空白。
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
                            // 网速刷新收进这个二级页，总览只留一行入口。
                            ArrowPreference(
                                title = stringResource(R.string.status_icons_title),
                                summary = stringResource(R.string.status_icons_entry_summary),
                                onClick = { navigateTo(SystemEnhancePage.StatusIcons) },
                                enabled = enabled,
                                startAction = { PreferenceIcon(FreeIcons.SignalCellularAlt, enabled) },
                            )
                            // 息屏锁屏：单色通知、锁定标识、隐藏状态都只影响息屏/锁屏。
                            ArrowPreference(
                                title = stringResource(R.string.lock_screen_title),
                                summary = stringResource(R.string.lock_screen_entry_summary),
                                onClick = { navigateTo(SystemEnhancePage.LockScreen) },
                                enabled = enabled,
                                startAction = { PreferenceIcon(FreeIcons.Lock, enabled) },
                            )
                            // 这一组只跟模块总开关走，不受小窗「启用交互」总闸管理。
                            ArrowPreference(
                                title = stringResource(R.string.float_group_title),
                                summary =
                                    when {
                                        !colorOsSupport.isColorOs ->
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
                            // 更多面板：面板过滤与数据来源收进这个二级页，排在贴边浮标之后。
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
            SystemEnhancePage.StatusIcons ->
                SettingsPage(
                    title = stringResource(R.string.status_icons_title),
                    onBack = goBack,
                ) {
                    item(key = "statusIcons") {
                        SettingsGroup(modifier = Modifier.fillMaxWidth()) {
                            // 网速刷新（从总览页搬来）：每秒自己采样（只算物理网卡），
                            // 只改数值与刷新频率，不负责创建图标——原厂网速显示仍要用户自己打开。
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
                            // 通知图标单色：颜色直接复用系统当前通知图标 tint，不自己判壁纸。
                            // 通知样式：跟随系统 / 单色图标 / 跟随主题。
                            // 与「滚动通知 → 通知图标」取值相同、**设置独立**（各存各的键）。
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
                            // 隐藏图标：收起时隐藏选中图标，下拉面板展开后恢复。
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
            SystemEnhancePage.LockScreen ->
                SettingsPage(
                    title = stringResource(R.string.lock_screen_title),
                    onBack = goBack,
                ) {
                    item(key = "lockScreen") {
                        SettingsGroup(modifier = Modifier.fillMaxWidth()) {
                            // 单色通知：息屏显示（AOD）时钟下方那排通知图标。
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
                            // 锁定标识：锁屏页面顶部那个锁图标，上锁/解锁两种状态都不显示。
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
            SystemEnhancePage.HiddenIcons ->
                SettingsPage(
                    title = stringResource(R.string.hidden_icons_title),
                    onBack = goBack,
                ) {
                    item(key = "hiddenIcons") {
                        SettingsGroup(modifier = Modifier.fillMaxWidth()) {
                            // 「信号」打开时，WiFi / 制式 / 网络指示由它统一接管：
                            // 行变灰、显示为已隐藏，单独勾选不受影响（未开信号时照常可用）。
                            val signalOn =
                                state.settings.hiddenStatusIcons.contains(
                                    StatusIconOption.Signal.key,
                                )
                            StatusIconOption.entries.forEach { option ->
                                val implied =
                                    signalOn &&
                                        option != StatusIconOption.Signal &&
                                        option in StatusIconOption.SIGNAL_GROUP
                                SwitchPreference(
                                    checked =
                                        state.settings.hiddenStatusIcons.contains(option.key) ||
                                            implied,
                                    onCheckedChange = { hide ->
                                        // 勾选按 transform 内的最新名单计算：组合期捕获的旧名单在快速连续拨动时会丢更新。
                                        onHiddenStatusIconsChange { snapshot ->
                                            val next = snapshot.hiddenStatusIcons.toMutableList()
                                            if (hide) {
                                                if (!next.contains(option.key)) next.add(option.key)
                                            } else {
                                                next.remove(option.key)
                                            }
                                            snapshot.copy(hiddenStatusIcons = next.map { it.trim() }.distinct())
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
            SystemEnhancePage.FloatHandle ->
                SettingsPage(
                    title = stringResource(R.string.float_group_title),
                    onBack = goBack,
                ) {
                    item(key = "floatHandle") {
                        SettingsGroup(modifier = Modifier.fillMaxWidth()) {
                            // 贴边逻辑在 ColorOS 15 全部不可用：页内顶部提示，下面贴边项全部置灰。
                            if (dockingUnsupported) {
                                SupportNoticeRow(
                                    title = stringResource(R.string.version_unsupported_title),
                                    summary = stringResource(
                                        R.string.version_unsupported_coloros16_summary,
                                    ),
                                )
                            }
                            // 顺序按用户定稿：自动贴边在最上面，其后是贴边挂机、白条与数量。
                            // 自动贴边：名单非空即开启，名单进它自己的二级页维护；ColorOS 15 置灰。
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
                            // 贴边挂机：收起为贴边浮标后保持应用继续运行；ColorOS 15 置灰。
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
                            // 贴边数量：同时保留的贴边浮标个数；ColorOS 15 贴边不可用，一并置灰。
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
                    }
                }
            SystemEnhancePage.MorePanel ->
                SettingsPage(
                    title = stringResource(R.string.more_panel_title),
                    onBack = goBack,
                ) {
                    item(key = "morePanel") {
                        SettingsGroup(modifier = Modifier.fillMaxWidth()) {
                            // 桌面手势：桌面下快速上滑再折返下滑打开「更多」面板。
                            // 只跟模块总开关走，不受底角/返回手势开关影响。
                            SwitchPreference(
                                checked = state.settings.desktopSwipePanel,
                                onCheckedChange = onDesktopSwipePanelChange,
                                title = stringResource(R.string.desktop_swipe_title),
                                summary = stringResource(R.string.desktop_swipe_summary),
                                enabled = enabled,
                                startAction = { PreferenceIcon(FreeIcons.SwipeDown, enabled) },
                            )
                            // 面板过滤：从总览搬来并改名，配置不出现在「更多」面板里的应用。
                            ArrowPreference(
                                title = stringResource(R.string.panel_hidden_title),
                                summary = panelFilterSummary(state),
                                onClick = onNavigateToPanelHidden,
                                enabled = enabled,
                                startAction = {
                                    PreferenceIcon(FreeIcons.VisibilityOff, enabled)
                                },
                            )
                            // 数据来源：系统原生 / 模块数据，默认模块数据。
                            ListChoicePreference(
                                title = stringResource(R.string.panel_data_source_title),
                                icon = { PreferenceIcon(FreeIcons.Layers, enabled) },
                                selected = state.settings.panelDataSource,
                                values = PanelDataSource.entries,
                                valueText = { stringResource(panelDataSourceLabelRes(it)) },
                                onSelected = onPanelDataSourceChange,
                                enabled = enabled,
                                description = stringResource(R.string.panel_data_source_summary),
                            )
                        }
                    }
                }
            SystemEnhancePage.PredictiveBack ->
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
                        }
                    }
                }

        }
    }
}

/** 返回手势动作的文案资源：入口摘要与二级页共用一份映射。 */
private fun predictiveBackModeLabelRes(mode: PredictiveBackMode): Int =
    when (mode) {
        PredictiveBackMode.ZoomUpMoreDown -> R.string.predictive_back_mode_both
        PredictiveBackMode.ZoomDownMoreUp -> R.string.predictive_back_mode_more_up
        PredictiveBackMode.OnlyUpZoom -> R.string.predictive_back_mode_up_zoom
        PredictiveBackMode.OnlyUpMore -> R.string.predictive_back_mode_up_more
        PredictiveBackMode.OnlyDownZoom -> R.string.predictive_back_mode_down_zoom
        PredictiveBackMode.OnlyDownMore -> R.string.predictive_back_mode_down_more
        PredictiveBackMode.Disabled -> R.string.predictive_back_mode_off
    }

/** 内容拖拽入口：显示条数；未配置时为「关」。 */
@Composable
private fun dragUnlockSummary(state: FrameworkConnectionState): String {
    val count = state.settings.dragUnlockPackages.size
    return if (count == 0) {
        stringResource(R.string.drag_unlock_summary)
    } else {
        stringResource(R.string.drag_unlock_summary_active, count)
    }
}


/** 自动贴边入口：显示条数；未配置时为「关」。 */
@Composable
private fun autoDockSummary(state: FrameworkConnectionState): String {
    val count = state.settings.autoDockPackages.size
    return if (count == 0) stringResource(R.string.entry_off) else "$count 个应用"
}

@Composable
private fun panelFilterSummary(state: FrameworkConnectionState): String {
    val count = state.settings.panelHiddenPackages.size
    return if (count == 0) {
        stringResource(R.string.panel_filter_summary_none)
    } else {
        stringResource(R.string.panel_filter_summary_count, count)
    }
}


/** 更多面板入口：摘要直接显示当前数据来源。 */
@Composable
private fun morePanelSummary(state: FrameworkConnectionState): String =
    stringResource(
        R.string.more_panel_entry_summary,
        stringResource(panelDataSourceLabelRes(state.settings.panelDataSource)),
    )

/** 数据来源选项文案：入口摘要与二级页共用一份映射。 */
private fun panelDataSourceLabelRes(source: PanelDataSource): Int =
    when (source) {
        PanelDataSource.SystemNative -> R.string.panel_data_source_system
        PanelDataSource.ModuleData -> R.string.panel_data_source_module
    }

/** 隐藏图标入口：报已隐藏的个数。 */
@Composable
private fun hiddenIconsSummary(state: FrameworkConnectionState): String {
    val count = state.settings.hiddenStatusIcons.size
    return if (count == 0) {
        stringResource(R.string.hidden_icons_summary_off)
    } else {
        stringResource(R.string.hidden_icons_summary_on, count)
    }
}

/** 图标项 → 文案。枚举顺序与 ColorOS 自带「状态栏图标」页一致。 */
private fun StatusIconOption.titleRes(): Int =
    when (this) {
        StatusIconOption.StatusBar -> R.string.hidden_icon_statusbar
        StatusIconOption.Signal -> R.string.hidden_icon_signal
        StatusIconOption.NetworkActivity -> R.string.hidden_icon_activity
        StatusIconOption.NetworkType -> R.string.hidden_icon_type
        StatusIconOption.NetSpeed -> R.string.hidden_icon_netspeed
        StatusIconOption.Battery -> R.string.hidden_icon_battery
        StatusIconOption.Clock -> R.string.hidden_icon_clock
        StatusIconOption.Bluetooth -> R.string.hidden_icon_bluetooth
        StatusIconOption.Hd -> R.string.hidden_icon_hd
        StatusIconOption.Volume -> R.string.hidden_icon_volume
        StatusIconOption.Nfc -> R.string.hidden_icon_nfc
        StatusIconOption.Headset -> R.string.hidden_icon_headset
        StatusIconOption.Alarm -> R.string.hidden_icon_alarm
        StatusIconOption.Saver -> R.string.hidden_icon_saver
        StatusIconOption.Performance -> R.string.hidden_icon_performance
        StatusIconOption.Zen -> R.string.hidden_icon_zen
        StatusIconOption.Vpn -> R.string.hidden_icon_vpn
        StatusIconOption.Location -> R.string.hidden_icon_location
    }

/** 手势相关入口：报返回手势状态，桌面支持开启时在文案里标出，不在这里重复二级页说明。 */
@Composable
private fun gestureEnhanceSummary(state: FrameworkConnectionState): String {
    val back =
        if (state.settings.predictiveBackSwipeActive) {
            stringResource(R.string.entry_on)
        } else {
            stringResource(R.string.entry_off)
        }
    return if (state.settings.predictiveBackDesktopEffective) {
        stringResource(R.string.gesture_enhance_summary_desktop_back, back)
    } else {
        stringResource(R.string.gesture_enhance_summary, back)
    }
}
