package io.github.hoerire.free.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Contrast
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.CropPortrait
import androidx.compose.material.icons.rounded.ElectricalServices
import androidx.compose.material.icons.rounded.Gesture
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.PictureInPicture
import androidx.compose.material.icons.rounded.SignalCellularAlt
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material.icons.rounded.SwipeDown
import androidx.compose.material.icons.rounded.SwipeRight
import androidx.compose.material.icons.rounded.UnfoldMore
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import io.github.hoerire.free.R
import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.config.StatusTickerIconMode
import io.github.hoerire.free.config.PredictiveBackMode
import io.github.hoerire.free.config.StatusIconOption
import io.github.hoerire.free.framework.FrameworkConnectionState
import io.github.hoerire.free.ui.component.ArrowPreference
import io.github.hoerire.free.ui.component.ListChoicePreference
import io.github.hoerire.free.ui.component.PreferenceIcon
import io.github.hoerire.free.ui.component.SettingsGroup
import io.github.hoerire.free.ui.component.SwitchPreference

/**
 * 系统相关。
 *
 * 总览页**只有一张卡片**：一功能一行，参数一律进二级页，否则页面很快长到没人愿意翻。
 * 状态图标二级页 `SystemEnhancePage.StatusIcons`：网速刷新从总览页搬来，总览只留一行入口。
 * （网络制式那组功能因「风格难统一」已整体移除，不再保留开关。）
 * 贴边浮标那一组（4.1.10 从「灵动小窗」搬来）同样收成一个入口，点进去是二级页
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
    /** 「手势相关」页下的「返回手势」二级页：模式 / 方向提示 / 滑动距离。 */
    BackGesture,
    FloatHandle,
}

@Composable
internal fun SystemEnhanceScreen(
    state: FrameworkConnectionState,
    /** 本页是否为当前顶层路由：只有为 true 时才接管返回键。 */
    active: Boolean,
    onBack: () -> Unit,
    onExternalHandleEnabledChange: (Boolean) -> Unit,
    onNavigateToDragUnlock: () -> Unit,
    onPredictiveBackEnabledChange: (Boolean) -> Unit,
    onPredictiveBackModeChange: (PredictiveBackMode) -> Unit,
    onPredictiveBackSwipeDistanceDpChange: (Int) -> Unit,
    onPredictiveBackTiltChange: (Boolean) -> Unit,
    onDesktopSwipePanelChange: (Boolean) -> Unit,
    onNavigateToPanelHidden: () -> Unit,
    // 贴边浮标整组从「灵动小窗」搬到这里；它只跟模块总开关走，见下方 floatEnabled。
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
    // 隐藏解锁：锁屏顶部的锁标识（上锁 / 解锁两种状态）都不显示。
    onHideLockIconChange: (Boolean) -> Unit,
    // 隐藏状态：锁屏页面下隐藏整条状态栏。
    onHideKeyguardStatusBarChange: (Boolean) -> Unit,
    // 隐藏图标：收起时隐藏选中的状态图标，下拉面板展开后恢复。
    onHiddenStatusIconsChange: (List<String>) -> Unit,
) {
    val pageStack = remember { mutableStateListOf(SystemEnhancePage.Overview) }
    val transition = remember { RouteTransitionState(SystemEnhancePage.Overview) }
    val page = pageStack.last()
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
    val enabled = state.settingsEditable && state.settings.enabled
    // 「手势相关」页：所有功能（含桌面手势与以后新增的）都跟最上面的「启用扩展」总闸走，
    // 界面与行为一起停。
    val gestureSub = enabled && state.settings.predictiveBackEnabled
    // 「返回手势」选关闭时只停这条链路：方向提示、滑动距离跟着灰，其余功能不受影响。
    val swipeSub = gestureSub && state.settings.predictiveBackMode != PredictiveBackMode.Disabled
    // 贴边浮标整组**不受小窗「启用交互」总闸管理**（只跟模块总开关走，与其它系统相关项一致）：
    // 它管的是窗口收成浮标之后怎么活、怎么画，关掉「启用交互」不影响这组开关。
    val floatEnabled = enabled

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
                ) {
                    // 总览页只有一张卡片：一功能一行，参数一律进二级页。
                    item(key = "overview") {
                        SettingsGroup(modifier = Modifier.fillMaxWidth()) {
                            SwitchPreference(
                                checked = state.settings.externalHandleEnabled,
                                onCheckedChange = onExternalHandleEnabledChange,
                                title = stringResource(R.string.external_handle_title),
                                summary = stringResource(R.string.external_handle_summary),
                                enabled = enabled,
                                startAction = { PreferenceIcon(Icons.Rounded.UnfoldMore, enabled) },
                            )

                            // 状态图标：紧跟「横条沉浸」（用户定稿的顺序）。
                            // 网速刷新与网络制式都收进这个二级页：总览页只保留一行入口，
                            // 参数与开关留在页内，避免总览继续变长。
                            ArrowPreference(
                                title = stringResource(R.string.status_icons_title),
                                summary = stringResource(R.string.status_icons_entry_summary),
                                onClick = { navigateTo(SystemEnhancePage.StatusIcons) },
                                enabled = enabled,
                                startAction = {
                                    PreferenceIcon(Icons.Rounded.SignalCellularAlt, enabled)
                                },
                            )

                            // 息屏锁屏：单色通知、锁定标识、隐藏状态都只影响息屏/锁屏，单独收一页。
                            ArrowPreference(
                                title = stringResource(R.string.lock_screen_title),
                                summary = stringResource(R.string.lock_screen_entry_summary),
                                onClick = { navigateTo(SystemEnhancePage.LockScreen) },
                                enabled = enabled,
                                startAction = { PreferenceIcon(Icons.Rounded.Lock, enabled) },
                            )

                            // 内容拖拽：按应用开启，默认关闭。全局补配置会让部分机型/应用
                            // 在 bind 阶段崩溃，所以参数（生效应用名单）放进二级页。
                            ArrowPreference(
                                title = stringResource(R.string.drag_unlock_title),
                                summary = dragUnlockSummary(state),
                                onClick = onNavigateToDragUnlock,
                                enabled = enabled,
                                startAction = { PreferenceIcon(Icons.Rounded.LockOpen, enabled) },
                            )

                            ArrowPreference(
                                title = stringResource(R.string.predictive_back_title),
                                summary = gestureEnhanceSummary(state),
                                onClick = { navigateTo(SystemEnhancePage.PredictiveBack) },
                                enabled = enabled,
                                startAction = { PreferenceIcon(Icons.Rounded.Gesture, enabled) },
                            )
                            // ---- 贴边浮标 ----
                            // 整组收进二级页（4.1.10 用户要求：总览页只留一行入口）。
                            // 这一组只跟模块总开关走，不受小窗「启用交互」总闸管理。
                            ArrowPreference(
                                title = stringResource(R.string.float_group_title),
                                summary = stringResource(R.string.float_entry_summary),
                                onClick = { navigateTo(SystemEnhancePage.FloatHandle) },
                                enabled = floatEnabled,
                                startAction = {
                                    PreferenceIcon(Icons.Rounded.PictureInPicture, floatEnabled)
                                },
                            )
                        }
                    }
                }
            SystemEnhancePage.StatusIcons ->
                SettingsPage(title = stringResource(R.string.status_icons_title), onBack = goBack) {
                    item(key = "statusIcons") {
                        SettingsGroup(modifier = Modifier.fillMaxWidth()) {
                            // 网速刷新（从总览页搬来）：每秒自己采样（只算物理网卡），
                            // 只改数值与刷新频率，不负责创建图标——原厂网速显示仍要用户自己打开。
                            SwitchPreference(
                                checked = state.settings.netSpeedRefresh,
                                onCheckedChange = onNetSpeedRefreshChange,
                                title = stringResource(R.string.net_speed_refresh_title),
                                summary = stringResource(R.string.net_speed_refresh_summary),
                                enabled = enabled,
                                startAction = { PreferenceIcon(Icons.Rounded.Speed, enabled) },
                            )
                            // 通知图标单色：颜色直接复用系统当前通知图标 tint，不自己判壁纸。
                            // 通知样式：跟随系统 / 单色图标 / 跟随主题。
                            // 与「滚动通知 → 通知图标」取值相同、**设置独立**（各存各的键）。
                            ListChoicePreference(
                                title = stringResource(R.string.mono_notification_icons_title),
                                icon = { PreferenceIcon(Icons.Rounded.Image, enabled) },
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
                                enabled = enabled,
                                description = stringResource(R.string.mono_notification_icons_summary),
                            )
                            // 隐藏图标：收起时隐藏选中图标，下拉面板展开后恢复。
                            ArrowPreference(
                                title = stringResource(R.string.hidden_icons_title),
                                summary = hiddenIconsSummary(state),
                                onClick = { navigateTo(SystemEnhancePage.HiddenIcons) },
                                enabled = enabled,
                                startAction = {
                                    PreferenceIcon(Icons.Rounded.VisibilityOff, enabled)
                                },
                            )
                        }
                    }
                }
            SystemEnhancePage.LockScreen ->
                SettingsPage(title = stringResource(R.string.lock_screen_title), onBack = goBack) {
                    item(key = "lockScreen") {
                        SettingsGroup(modifier = Modifier.fillMaxWidth()) {
                            // 单色通知：息屏显示（AOD）时钟下方那排通知图标。
                            ListChoicePreference(
                                title = stringResource(R.string.aod_icon_mono_title),
                                icon = { PreferenceIcon(Icons.Rounded.Contrast, enabled) },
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
                                enabled = enabled,
                                description = stringResource(R.string.aod_icon_mono_summary),
                            )
                            // 锁定标识：锁屏页面顶部那个锁图标，上锁/解锁两种状态都不显示。
                            SwitchPreference(
                                checked = state.settings.hideLockIcon,
                                onCheckedChange = onHideLockIconChange,
                                title = stringResource(R.string.hide_lock_icon_title),
                                summary = stringResource(R.string.hide_lock_icon_summary),
                                enabled = enabled,
                                startAction = { PreferenceIcon(Icons.Rounded.Lock, enabled) },
                            )
                            // 隐藏状态：锁屏页面下隐藏整条状态栏。
                            SwitchPreference(
                                checked = state.settings.hideKeyguardStatusBar,
                                onCheckedChange = onHideKeyguardStatusBarChange,
                                title = stringResource(R.string.hide_keyguard_statusbar_title),
                                summary = stringResource(R.string.hide_keyguard_statusbar_summary),
                                enabled = enabled,
                                startAction = {
                                    PreferenceIcon(Icons.Rounded.VisibilityOff, enabled)
                                },
                            )
                        }
                    }
                }
            SystemEnhancePage.HiddenIcons ->
                SettingsPage(title = stringResource(R.string.hidden_icons_title), onBack = goBack) {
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
                                        val next =
                                            state.settings.hiddenStatusIcons.toMutableList()
                                        if (hide) {
                                            if (!next.contains(option.key)) next.add(option.key)
                                        } else {
                                            next.remove(option.key)
                                        }
                                        onHiddenStatusIconsChange(next)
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
                SettingsPage(title = stringResource(R.string.float_group_title), onBack = goBack) {
                    item(key = "floatHandle") {
                        SettingsGroup(modifier = Modifier.fillMaxWidth()) {
                            // 顺序按用户定稿：自动贴边在最上面，其后是贴边挂机、白条与数量。
                            // 自动贴边：名单非空即开启，名单进它自己的二级页维护。
                            ArrowPreference(
                                title = stringResource(R.string.auto_dock_title),
                                summary = autoDockSummary(state),
                                onClick = onNavigateToAutoDock,
                                enabled = floatEnabled,
                                startAction = { PreferenceIcon(Icons.Rounded.SwipeRight, floatEnabled) },
                            )
                            // 贴边挂机：收成浮标后保持应用继续运行。
                            SwitchPreference(
                                checked = state.settings.floatKeepAlive,
                                onCheckedChange = onFloatKeepAliveChange,
                                title = stringResource(R.string.float_keep_alive_title),
                                summary = stringResource(R.string.float_keep_alive_summary),
                                enabled = floatEnabled,
                                startAction = {
                                    PreferenceIcon(Icons.Rounded.ElectricalServices, floatEnabled)
                                },
                            )
                            // 贴边白条：只换浮标收起态的外观，点开仍走系统逻辑。
                            SwitchPreference(
                                checked = state.settings.floatHandleWhiteBar,
                                onCheckedChange = onFloatHandleWhiteBarChange,
                                title = stringResource(R.string.float_handle_white_bar_title),
                                summary = stringResource(R.string.float_handle_white_bar_summary),
                                enabled = floatEnabled,
                                startAction = {
                                    PreferenceIcon(Icons.Rounded.CropPortrait, floatEnabled)
                                },
                            )
                            // 透明程度：与贴边白条绑定，白条关掉时没有可绘制的对象。
                            RemoteDpSliderPreference(
                                icon = Icons.Rounded.CropPortrait,
                                confirmedValue = state.settings.floatHandleWhiteBarAlpha,
                                isUpdating = state.isUpdating,
                                enabled = floatEnabled && state.settings.floatHandleWhiteBar,
                                title =
                                    stringResource(R.string.float_handle_white_bar_alpha_title),
                                summary =
                                    stringResource(R.string.float_handle_white_bar_alpha_summary),
                                minDp = ModulePreferences.MIN_FLOAT_HANDLE_WHITE_BAR_ALPHA,
                                maxDp = ModulePreferences.MAX_FLOAT_HANDLE_WHITE_BAR_ALPHA,
                                coerceDp = ModulePreferences::coerceFloatHandleWhiteBarAlpha,
                                onPreviewChange = {},
                                onCommit = onFloatHandleWhiteBarAlphaChange,
                                valueUnitRes = R.string.percent_value,
                            )
                            // 贴边数量：同时保留的浮标个数。
                            RemoteDpSliderPreference(
                                icon = Icons.Rounded.SwipeRight,
                                confirmedValue = state.settings.floatHandleMaxCount,
                                isUpdating = state.isUpdating,
                                enabled = floatEnabled,
                                title = stringResource(R.string.float_handle_max_title),
                                summary = stringResource(R.string.float_handle_max_summary),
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
            SystemEnhancePage.PredictiveBack ->
                SettingsPage(title = stringResource(R.string.predictive_back_title), onBack = goBack) {
                    item(key = "predictiveBack") {
                        SettingsGroup(modifier = Modifier.fillMaxWidth()) {
                            SwitchPreference(
                                checked = state.settings.predictiveBackEnabled,
                                onCheckedChange = onPredictiveBackEnabledChange,
                                title = stringResource(R.string.predictive_back_enable_title),
                                summary = stringResource(R.string.predictive_back_summary),
                                enabled = enabled,
                                startAction = { PreferenceIcon(Icons.Rounded.Gesture, enabled) },
                            )
                            // 返回手势：模式 / 方向提示 / 滑动距离收进二级页，本页只留一行入口。
                            ArrowPreference(
                                title = stringResource(R.string.predictive_back_mode_title),
                                summary = stringResource(
                                    predictiveBackModeLabelRes(state.settings.predictiveBackMode),
                                ),
                                onClick = { navigateTo(SystemEnhancePage.BackGesture) },
                                enabled = gestureSub,
                                startAction = { PreferenceIcon(Icons.Rounded.SwapVert, gestureSub) },
                            )
                            // 面板过滤：配置的是「更多」面板的列表，跟返回手势一起归到本页。
                            ArrowPreference(
                                title = stringResource(R.string.panel_hidden_title),
                                summary = panelHiddenSummary(state),
                                onClick = onNavigateToPanelHidden,
                                enabled = gestureSub,
                                startAction = {
                                    PreferenceIcon(Icons.Rounded.VisibilityOff, gestureSub)
                                },
                            )
                            // 桌面手势：本页的一项，跟最上面的「启用扩展」总闸走（界面与行为一起停）。
                            SwitchPreference(
                                checked = state.settings.desktopSwipePanel,
                                onCheckedChange = onDesktopSwipePanelChange,
                                title = stringResource(R.string.desktop_swipe_title),
                                summary = stringResource(R.string.desktop_swipe_summary),
                                enabled = gestureSub,
                                startAction = { PreferenceIcon(Icons.Rounded.SwipeDown, gestureSub) },
                            )
                        }
                    }
                }
            SystemEnhancePage.BackGesture ->
                SettingsPage(
                    title = stringResource(R.string.predictive_back_settings_title),
                    onBack = goBack,
                ) {
                    item(key = "backGesture") {
                        SettingsGroup(modifier = Modifier.fillMaxWidth()) {
                            // 返回手势：两个模式 + 关闭；只影响返回手势这一条链路。
                            ListChoicePreference(
                                title = stringResource(R.string.predictive_back_mode_title),
                                icon = { PreferenceIcon(Icons.Rounded.SwapVert, gestureSub) },
                                selected = state.settings.predictiveBackMode,
                                values = PredictiveBackMode.entries,
                                valueText = { stringResource(predictiveBackModeLabelRes(it)) },
                                onSelected = onPredictiveBackModeChange,
                                enabled = gestureSub,
                                description = stringResource(R.string.predictive_back_mode_summary),
                            )
                            // 方向提示：返回手势的可选绘制；「返回手势」选「关闭」时没有可提示的对象。
                            SwitchPreference(
                                checked = state.settings.predictiveBackTilt,
                                onCheckedChange = onPredictiveBackTiltChange,
                                title = stringResource(R.string.predictive_back_tilt_title),
                                summary = stringResource(R.string.predictive_back_tilt_summary),
                                enabled = gestureSub && swipeSub,
                                startAction = {
                                    PreferenceIcon(Icons.Rounded.SwapVert, gestureSub && swipeSub)
                                },
                            )
                            // 滑动距离只在返回手势开启时才有意义，关闭时置灰。
                            RemoteDpSliderPreference(
                                icon = Icons.Rounded.SwipeDown,
                                confirmedValue = state.settings.predictiveBackSwipeDistanceDp,
                                isUpdating = state.isUpdating,
                                enabled = gestureSub && swipeSub,
                                title = stringResource(R.string.predictive_back_swipe_distance_title),
                                summary = stringResource(R.string.predictive_back_swipe_distance_summary),
                                minDp = ModulePreferences.MIN_PREDICTIVE_BACK_SWIPE_DISTANCE_DP,
                                maxDp = ModulePreferences.MAX_PREDICTIVE_BACK_SWIPE_DISTANCE_DP,
                                coerceDp = ModulePreferences::coercePredictiveBackSwipeDistanceDp,
                                // 距离没有屏幕叠加预览，回调只为满足滑条接口。
                                onPreviewChange = {},
                                onCommit = onPredictiveBackSwipeDistanceDpChange,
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

/** 内容拖拽入口：报条数，没配就是「关」。 */
@Composable
private fun dragUnlockSummary(state: FrameworkConnectionState): String {
    val count = state.settings.dragUnlockPackages.size
    return if (count == 0) {
        stringResource(R.string.drag_unlock_summary)
    } else {
        stringResource(R.string.drag_unlock_summary_active, count)
    }
}


/** 自动贴边入口：报条数，没配就是「关」。 */
@Composable
private fun autoDockSummary(state: FrameworkConnectionState): String {
    val count = state.settings.autoDockPackages.size
    return if (count == 0) stringResource(R.string.entry_off) else "$count 个应用"
}

@Composable
private fun panelHiddenSummary(state: FrameworkConnectionState): String {
    val count = state.settings.panelHiddenPackages.size
    return if (count == 0) stringResource(R.string.entry_off) else "$count 个应用"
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

/** 手势相关入口：返回手势与桌面手势各报一个状态，不在这里重复二级页的说明。 */
@Composable
private fun gestureEnhanceSummary(state: FrameworkConnectionState): String =
    stringResource(
        R.string.gesture_enhance_summary,
        if (state.settings.predictiveBackSwipeActive) {
            stringResource(R.string.entry_on)
        } else {
            stringResource(R.string.entry_off)
        },
        if (state.settings.desktopSwipePanelEffective) {
            stringResource(R.string.entry_on)
        } else {
            stringResource(R.string.entry_off)
        },
    )
