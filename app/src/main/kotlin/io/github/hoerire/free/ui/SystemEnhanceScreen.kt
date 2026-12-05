package io.github.hoerire.free.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CropPortrait
import androidx.compose.material.icons.rounded.ElectricalServices
import androidx.compose.material.icons.rounded.Gesture
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.PictureInPicture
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
import io.github.hoerire.free.config.PredictiveBackMode
import io.github.hoerire.free.framework.FrameworkConnectionState
import io.github.hoerire.free.ui.component.ArrowPreference
import io.github.hoerire.free.ui.component.ListChoicePreference
import io.github.hoerire.free.ui.component.PreferenceIcon
import io.github.hoerire.free.ui.component.SettingsGroup
import io.github.hoerire.free.ui.component.SwitchPreference

/**
 * 系统增强。
 *
 * 总览页**只有一张卡片**：一功能一行，参数一律进二级页，否则页面很快长到没人愿意翻。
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
    PredictiveBack,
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
    // 手势增强页：所有功能（含以后新增的）都跟最上面的「启用扩展」总开关走，界面与行为一起停。
    val gestureSub = enabled && state.settings.predictiveBackEnabled
    // 「侧滑手势」选关闭时只停侧滑这一条链路：方向提示、滑动距离跟着灰，其余功能不受影响。
    val swipeSub = gestureSub && state.settings.predictiveBackMode != PredictiveBackMode.Disabled
    // 贴边浮标整组**不受小窗「启用交互」总闸管理**（只跟模块总开关走，与其它系统增强项一致）：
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

                            // 网速刷新：紧跟「横条沉浸」（用户定稿的顺序）。
                            // 每秒自己采样（只算物理网卡），只改数值与刷新频率，
                            // 不负责创建图标——原厂网速显示仍要用户自己打开。
                            SwitchPreference(
                                checked = state.settings.netSpeedRefresh,
                                onCheckedChange = onNetSpeedRefreshChange,
                                title = stringResource(R.string.net_speed_refresh_title),
                                summary = stringResource(R.string.net_speed_refresh_summary),
                                enabled = enabled,
                                startAction = { PreferenceIcon(Icons.Rounded.Speed, enabled) },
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
                            // 面板过滤：有列表要维护，按本页约定单开二级页。
                            ArrowPreference(
                                title = stringResource(R.string.panel_hidden_title),
                                summary = panelHiddenSummary(state),
                                onClick = onNavigateToPanelHidden,
                                enabled = enabled,
                                startAction = {
                                    PreferenceIcon(Icons.Rounded.VisibilityOff, enabled)
                                },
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
                            // 侧滑手势：两个模式 + 关闭；只影响侧滑这一条链路。
                            // 顺序是用户定稿的：紧跟在「启用扩展」下面，方向提示在它之后。
                            ListChoicePreference(
                                title = stringResource(R.string.predictive_back_mode_title),
                                icon = { PreferenceIcon(Icons.Rounded.SwapVert, gestureSub) },
                                selected = state.settings.predictiveBackMode,
                                values = PredictiveBackMode.entries,
                                valueText = {
                                    when (it) {
                                        PredictiveBackMode.ZoomUpMoreDown ->
                                            stringResource(R.string.predictive_back_mode_both)
                                        PredictiveBackMode.ZoomDownMoreUp ->
                                            stringResource(R.string.predictive_back_mode_more_up)
                                        PredictiveBackMode.Disabled ->
                                            stringResource(R.string.predictive_back_mode_off)
                                    }
                                },
                                onSelected = onPredictiveBackModeChange,
                                enabled = gestureSub,
                                description = stringResource(R.string.predictive_back_mode_summary),
                            )
                            // 方向提示：侧滑的可选绘制；侧滑选「关闭」时没有可提示的对象，跟滑动距离一起置灰。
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
                            // 滑动距离只在侧滑开启时才有意义，关闭时置灰。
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
                            // 桌面手势：本页所有功能都跟最上面的「启用扩展」走（含以后新增的），
                            // 界面与行为一起停，所以这里也用同一个总开关。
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

        }
    }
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

/** 手势增强入口：侧滑与桌面手势各报一个状态，不在这里重复二级页的说明。 */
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
