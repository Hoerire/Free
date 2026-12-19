package io.github.hoerire.free.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import io.github.hoerire.free.config.PanelDataSource
import io.github.hoerire.free.config.StatusTickerIconMode
import io.github.hoerire.free.config.PredictiveBackMode
import io.github.hoerire.free.framework.FrameworkConnectionState
import io.github.hoerire.free.platform.coloros.ColorOsPlatform
import io.github.hoerire.free.platform.coloros.ColorOsSupport
import io.github.hoerire.free.platform.coloros.ColorOsSupportPolicy
import io.github.hoerire.free.ui.shell.LocalFreeTabBarVisibility
import androidx.compose.ui.res.stringResource
import io.github.hoerire.free.R
import io.github.hoerire.free.ui.component.ArrowPreference
import io.github.hoerire.free.ui.component.FreeIcons
import io.github.hoerire.free.ui.component.PreferenceIcon
import io.github.hoerire.free.ui.component.SettingsGroup
import io.github.hoerire.free.ui.component.SwitchPreference
import io.github.hoerire.free.ui.component.ListChoicePreference
import io.github.hoerire.free.config.StatusIconOption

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
 *
 * 各页的卡片与入口摘要分别在同包的 `SystemEnhanceScreen.kt` 与 `SystemEnhancePages.kt`；
 * 可用性门禁集中为 [SystemEnhanceGates]，在入口计算一次后下发。
 */
internal enum class SystemEnhancePage {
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
    // 手势相关的桌面手势：桌面下快速上滑再折返下滑打开面板。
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
    // 门禁只由连接状态与系统版本推出：按这两个输入 remember 缓存，内容不变时保持同一实例，
    // 页面容器的路由分发据此跳过；输入变化时重建，门禁不会停在旧值上。
    val gates = remember(state, colorOsSupport) { systemEnhanceGates(state, colorOsSupport) }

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
        gates.SystemEnhanceRouteContent(
            page = current,
            state = state,
            goBack = goBack,
            navigateTo = navigateTo,
            onExternalHandleEnabledChange = onExternalHandleEnabledChange,
            onNavigateToDragUnlock = onNavigateToDragUnlock,
            onPredictiveBackModeChange = onPredictiveBackModeChange,
            onPredictiveBackSwipeDistanceDpChange = onPredictiveBackSwipeDistanceDpChange,
            onPredictiveBackTiltChange = onPredictiveBackTiltChange,
            onPredictiveBackDesktopChange = onPredictiveBackDesktopChange,
            onNavigateToPanelHidden = onNavigateToPanelHidden,
            onPanelDataSourceChange = onPanelDataSourceChange,
            onDesktopSwipePanelChange = onDesktopSwipePanelChange,
            onFloatKeepAliveChange = onFloatKeepAliveChange,
            onFloatHandleWhiteBarChange = onFloatHandleWhiteBarChange,
            onFloatHandleWhiteBarAlphaChange = onFloatHandleWhiteBarAlphaChange,
            onFloatHandleMaxCountChange = onFloatHandleMaxCountChange,
            onNavigateToAutoDock = onNavigateToAutoDock,
            onNetSpeedRefreshChange = onNetSpeedRefreshChange,
            onNotificationIconStyleChange = onNotificationIconStyleChange,
            onAodIconStyleChange = onAodIconStyleChange,
            onHideLockIconChange = onHideLockIconChange,
            onHideKeyguardStatusBarChange = onHideKeyguardStatusBarChange,
            onHiddenStatusIconsChange = onHiddenStatusIconsChange,
        )
    }
}

/**
 * 系统相关各页共用的可用性门禁：全部由模块总开关与 ColorOS 版本推出，版本判断取自 [ColorOsSupportPolicy]。
 *
 * 门禁在入口组合时计算一次再下发，原因有两条：
 * - 同一门禁被多页共用（例如 [enabled]），逐页各算一份会在版本线调整时漏改；
 * - 各页 composable 以本类为扩展接收者，页内沿用门禁的同名字段，搬移的函数体不必改写。
 *
 * 入口按连接状态与系统支持 remember 缓存本实例；字段都没变时保持同一实例（[Stable]），
 * 页面容器因此可以跳过路由分发。
 */
@Stable
internal class SystemEnhanceGates(
    /** 模块总开关已开且设置可写。 */
    val enabled: Boolean,
    /** 返回手势「版本不支持」：非 ColorOS 17（含非 ColorOS 与 ColorOS 15/16）。 */
    val predictiveBackUnsupported: Boolean,
    /** 非 ColorOS：总览的贴边浮标入口提示「系统不支持」，而不是「版本不支持」。 */
    val systemUnsupported: Boolean,
    /** 贴边「版本不支持」：ColorOS 15 与非 ColorOS。 */
    val dockingUnsupported: Boolean,
    /** 单色通知图标（状态栏 / AOD / 滚动通知）仅 ColorOS 17+ 可用。 */
    val monoIconSupported: Boolean,
    /** 单色图标控件可用：模块总开关成立且 ColorOS 17+。 */
    val monoIconEnabled: Boolean,
    /** ColorOS 17+：网速刷新、锁定标识、隐藏状态的 SystemUI hook 只在这一版本线安装。 */
    val systemUiEnhance17Supported: Boolean,
    /** 网速刷新开关可用：模块总开关成立且 ColorOS 17+。 */
    val netSpeedRefreshEnabled: Boolean,
    /** 锁定标识、隐藏状态开关可用：模块总开关成立且 ColorOS 17+。 */
    val lockScreenHideEnabled: Boolean,
    /** 返回手势各控件可用：模块总开关成立且 ColorOS 17+。 */
    val predictiveBackEnabled: Boolean,
    /** 方向提示、滑动距离、桌面支持可用：返回手势已接管，未选「跟随系统」。 */
    val swipeSub: Boolean,
    /** 自动贴边、贴边挂机、贴边数量控件可用：模块总开关成立且 ColorOS 16+。 */
    val floatDockEnabled: Boolean,
    /** 贴边白条「版本不支持」：非 ColorOS 17（含非 ColorOS 与 ColorOS 15/16）。 */
    val floatHandleWhiteBarUnsupported: Boolean,
    /** 贴边白条开关可用：模块总开关成立且 ColorOS 17+。 */
    val whiteBarEnabled: Boolean,
)

/**
 * 按当前连接状态与系统版本推出各页门禁。
 *
 * 只做纯计算、不持有状态，每次组合重新计算：门禁随设置与系统版本即时更新，
 * 不引入额外的状态持有者。
 */
private fun systemEnhanceGates(
    state: FrameworkConnectionState,
    colorOsSupport: ColorOsSupport,
): SystemEnhanceGates {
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
    return SystemEnhanceGates(
        enabled = enabled,
        predictiveBackUnsupported = predictiveBackUnsupported,
        systemUnsupported = !colorOsSupport.isColorOs,
        dockingUnsupported = dockingUnsupported,
        monoIconSupported = monoIconSupported,
        monoIconEnabled = monoIconEnabled,
        systemUiEnhance17Supported = systemUiEnhance17Supported,
        netSpeedRefreshEnabled = netSpeedRefreshEnabled,
        lockScreenHideEnabled = lockScreenHideEnabled,
        predictiveBackEnabled = predictiveBackEnabled,
        swipeSub = swipeSub,
        floatDockEnabled = floatDockEnabled,
        floatHandleWhiteBarUnsupported = floatHandleWhiteBarUnsupported,
        whiteBarEnabled = whiteBarEnabled,
    )
}

/**
 * 路由到页面的分发，分支顺序与 [SystemEnhancePage] 的声明顺序一致。
 *
 * 页面 composable 以 [SystemEnhanceGates] 为扩展接收者，
 * 因此这里只转发状态、返回、页内导航与各页自己的回调。
 */
@Composable
private fun SystemEnhanceGates.SystemEnhanceRouteContent(
    page: SystemEnhancePage,
    state: FrameworkConnectionState,
    goBack: () -> Unit,
    navigateTo: (SystemEnhancePage) -> Unit,
    onExternalHandleEnabledChange: (Boolean) -> Unit,
    onNavigateToDragUnlock: () -> Unit,
    onPredictiveBackModeChange: (PredictiveBackMode) -> Unit,
    onPredictiveBackSwipeDistanceDpChange: (Int) -> Unit,
    onPredictiveBackTiltChange: (Boolean) -> Unit,
    onPredictiveBackDesktopChange: (Boolean) -> Unit,
    onNavigateToPanelHidden: () -> Unit,
    onPanelDataSourceChange: (PanelDataSource) -> Unit,
    onDesktopSwipePanelChange: (Boolean) -> Unit,
    onFloatKeepAliveChange: (Boolean) -> Unit,
    onFloatHandleWhiteBarChange: (Boolean) -> Unit,
    onFloatHandleWhiteBarAlphaChange: (Int) -> Unit,
    onFloatHandleMaxCountChange: (Int) -> Unit,
    onNavigateToAutoDock: () -> Unit,
    onNetSpeedRefreshChange: (Boolean) -> Unit,
    onNotificationIconStyleChange: (StatusTickerIconMode) -> Unit,
    onAodIconStyleChange: (StatusTickerIconMode) -> Unit,
    onHideLockIconChange: (Boolean) -> Unit,
    onHideKeyguardStatusBarChange: (Boolean) -> Unit,
    onHiddenStatusIconsChange: (BubbleSettingsTransform) -> Unit,
) {
    when (page) {
        SystemEnhancePage.Overview ->
            SystemEnhanceOverviewPage(
                state = state,
                goBack = goBack,
                navigateTo = navigateTo,
                onExternalHandleEnabledChange = onExternalHandleEnabledChange,
                onNavigateToDragUnlock = onNavigateToDragUnlock,
            )
        SystemEnhancePage.StatusIcons ->
            SystemEnhanceStatusIconsPage(
                state = state,
                goBack = goBack,
                navigateTo = navigateTo,
                onNetSpeedRefreshChange = onNetSpeedRefreshChange,
                onNotificationIconStyleChange = onNotificationIconStyleChange,
            )
        SystemEnhancePage.LockScreen ->
            SystemEnhanceLockScreenPage(
                state = state,
                goBack = goBack,
                onAodIconStyleChange = onAodIconStyleChange,
                onHideLockIconChange = onHideLockIconChange,
                onHideKeyguardStatusBarChange = onHideKeyguardStatusBarChange,
            )
        SystemEnhancePage.HiddenIcons ->
            SystemEnhanceHiddenIconsPage(
                state = state,
                goBack = goBack,
                onHiddenStatusIconsChange = onHiddenStatusIconsChange,
            )
        SystemEnhancePage.FloatHandle ->
            SystemEnhanceFloatHandlePage(
                state = state,
                goBack = goBack,
                onNavigateToAutoDock = onNavigateToAutoDock,
                onFloatKeepAliveChange = onFloatKeepAliveChange,
                onFloatHandleWhiteBarChange = onFloatHandleWhiteBarChange,
                onFloatHandleWhiteBarAlphaChange = onFloatHandleWhiteBarAlphaChange,
                onFloatHandleMaxCountChange = onFloatHandleMaxCountChange,
            )
        SystemEnhancePage.MorePanel ->
            SystemEnhanceMorePanelPage(
                state = state,
                goBack = goBack,
                onNavigateToPanelHidden = onNavigateToPanelHidden,
                onPanelDataSourceChange = onPanelDataSourceChange,
            )
        SystemEnhancePage.PredictiveBack ->
            SystemEnhancePredictiveBackPage(
                state = state,
                goBack = goBack,
                onPredictiveBackModeChange = onPredictiveBackModeChange,
                onPredictiveBackSwipeDistanceDpChange = onPredictiveBackSwipeDistanceDpChange,
                onPredictiveBackTiltChange = onPredictiveBackTiltChange,
                onPredictiveBackDesktopChange = onPredictiveBackDesktopChange,
                onDesktopSwipePanelChange = onDesktopSwipePanelChange,
            )
    }
}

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
                    summary = gestureEnhanceSummary(state, predictiveBackUnsupported),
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

/**
 * 更多面板二级页：面板过滤、数据来源同处一张卡片。
 *
 * 可用性门禁取自扩展接收者 [SystemEnhanceGates]。
 */
@Composable
internal fun SystemEnhanceGates.SystemEnhanceMorePanelPage(
    state: FrameworkConnectionState,
    goBack: () -> Unit,
    onNavigateToPanelHidden: () -> Unit,
    onPanelDataSourceChange: (PanelDataSource) -> Unit,
) {
    SettingsPage(
        title = stringResource(R.string.more_panel_title),
        onBack = goBack,
    ) {
        item(key = "morePanel") {
            SettingsGroup(modifier = Modifier.fillMaxWidth()) {
                // 面板过滤：配置不出现在更多面板里的应用。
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
}

/** 返回手势动作的文案资源：按 [PredictiveBackMode] 取设置界面文案。 */
internal fun predictiveBackModeLabelRes(mode: PredictiveBackMode): Int =
    when (mode) {
        PredictiveBackMode.ZoomUpMoreDown -> R.string.predictive_back_mode_both
        PredictiveBackMode.ZoomDownMoreUp -> R.string.predictive_back_mode_more_up
        PredictiveBackMode.OnlyUpZoom -> R.string.predictive_back_mode_up_zoom
        PredictiveBackMode.OnlyUpMore -> R.string.predictive_back_mode_up_more
        PredictiveBackMode.OnlyDownZoom -> R.string.predictive_back_mode_down_zoom
        PredictiveBackMode.OnlyDownMore -> R.string.predictive_back_mode_down_more
        PredictiveBackMode.Disabled -> R.string.predictive_back_mode_off
    }

/** 内容拖拽入口摘要：已配置时显示生效的应用数，未配置时显示功能说明。 */
@Composable
internal fun dragUnlockSummary(state: FrameworkConnectionState): String {
    val count = state.settings.dragUnlockPackages.size
    return if (count == 0) {
        stringResource(R.string.drag_unlock_summary)
    } else {
        stringResource(R.string.drag_unlock_summary_active, count)
    }
}

/** 自动贴边入口：显示条数；未配置时为「关」。 */
@Composable
internal fun autoDockSummary(state: FrameworkConnectionState): String {
    val count = state.settings.autoDockPackages.size
    return if (count == 0) stringResource(R.string.entry_off) else "$count 个应用"
}

/** 面板过滤入口摘要：显示已过滤的应用数，未过滤应用时显示未过滤文案。 */
@Composable
internal fun panelFilterSummary(state: FrameworkConnectionState): String {
    val count = state.settings.panelHiddenPackages.size
    return if (count == 0) {
        stringResource(R.string.panel_filter_summary_none)
    } else {
        stringResource(R.string.panel_filter_summary_count, count)
    }
}

/** 更多面板入口：摘要直接显示当前数据来源。 */
@Composable
internal fun morePanelSummary(state: FrameworkConnectionState): String =
    stringResource(
        R.string.more_panel_entry_summary,
        stringResource(panelDataSourceLabelRes(state.settings.panelDataSource)),
    )

/** 数据来源选项文案：入口摘要与二级页共用一份映射。 */
internal fun panelDataSourceLabelRes(source: PanelDataSource): Int =
    when (source) {
        PanelDataSource.SystemNative -> R.string.panel_data_source_system
        PanelDataSource.ModuleData -> R.string.panel_data_source_module
    }

/** 隐藏图标入口摘要：显示已隐藏的图标个数，一个图标都未隐藏时显示说明文案。 */
@Composable
internal fun hiddenIconsSummary(state: FrameworkConnectionState): String {
    val count = state.settings.hiddenStatusIcons.size
    return if (count == 0) {
        stringResource(R.string.hidden_icons_summary_off)
    } else {
        stringResource(R.string.hidden_icons_summary_on, count)
    }
}

/** 图标项 → 文案。枚举顺序与 ColorOS 自带「状态栏图标」页一致。 */
internal fun StatusIconOption.titleRes(): Int =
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

/**
 * 手势相关入口摘要：返回手势与桌面手势的开、关状态依次列出，桌面支持生效时在返回手势后标出；
 * 二级页的说明不在此重复。
 *
 * 桌面手势只跟模块总开关走，不受返回手势的版本门禁约束，所以返回手势「版本不支持」时
 * 仍报出它的状态；此时只显示「版本不支持」会让入口显得整页不可用。
 *
 * @param predictiveBackUnsupported 返回手势在当前系统版本上不可用。
 */
@Composable
internal fun gestureEnhanceSummary(
    state: FrameworkConnectionState,
    predictiveBackUnsupported: Boolean,
): String {
    val backState = entryState(state.settings.predictiveBackSwipeActive)
    val back =
        when {
            predictiveBackUnsupported -> stringResource(R.string.version_unsupported_title)
            state.settings.predictiveBackDesktopEffective ->
                stringResource(R.string.gesture_enhance_summary_desktop_back, backState)
            else -> stringResource(R.string.gesture_enhance_summary, backState)
        }
    return stringResource(
        R.string.gesture_enhance_entry_summary,
        back,
        entryState(state.settings.desktopSwipePanelEffective),
    )
}

/** 入口摘要里的开关状态文案：「开」或「关」。 */
@Composable
private fun entryState(active: Boolean): String =
    stringResource(if (active) R.string.entry_on else R.string.entry_off)
