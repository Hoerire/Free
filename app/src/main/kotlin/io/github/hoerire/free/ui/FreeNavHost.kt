package io.github.hoerire.free.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Modifier
import io.github.hoerire.free.config.StatusTickerIconMode
import io.github.hoerire.free.apps.SelectableEntry
import io.github.hoerire.free.config.OutsideTapCloseMode
import io.github.hoerire.free.config.PinnedTarget
import io.github.hoerire.free.config.PredictiveBackMode
import io.github.hoerire.free.config.RadialGroup
import io.github.hoerire.free.config.RadialGroupSide
import io.github.hoerire.free.config.RadialShimmer
import io.github.hoerire.free.config.ZoomScenario
import io.github.hoerire.free.framework.FrameworkConnectionState
import io.github.hoerire.free.update.UpdateState

/**
 * 应用内的页面路由标识。
 *
 * 路由由本文件的返回栈管理，listSaver 按类名保存和恢复，无需序列化路由对象。
 */
internal sealed interface AppRoute {
    object Settings : AppRoute

    object PinnedApps : AppRoute

    object Blacklist : AppRoute

    object BlacklistPicker : AppRoute

    object ZoomOptions : AppRoute

    object ZoomLaunchScenes : AppRoute

    /** 轻量打开的场景排除列表：指定场景下不改写这些应用。 */
    object ZoomSceneExcluded : AppRoute

    object PanelHidden : AppRoute
    object PanelHiddenPicker : AppRoute

    /** 滚动通知的过滤列表：表内应用的通知不进状态栏滚动。 */
    object StatusScrollFilter : AppRoute
    object StatusScrollFilterPicker : AppRoute

    /** 自动贴边：名单里的应用回到桌面时自动收成贴边浮标。 */
    object AutoDock : AppRoute
    object AutoDockPicker : AppRoute

    /** 内容拖拽：名单里的应用补通用拖拽白名单。 */
    object DragUnlock : AppRoute
    object DragUnlockPicker : AppRoute

    object ZoomExcluded : AppRoute

    object ZoomExcludedPicker : AppRoute

    object RadialSettings : AppRoute

    /** 选中光圈进去的流光参数页。 */
    object RadialShimmer : AppRoute

    /** 外观参数页：命中范围 / 图标大小 / 菜单大小 / 背景遮罩。 */
    object RadialSize : AppRoute

    /** 选中特效二级页：光圈 / 流光 / 选中放大，流光参数再往里一层。 */
    object RadialEffect : AppRoute

    /** 手势交互二级页：快速上滑 / 长按静音 / 关闭方式。 */
    object ZoomGesture : AppRoute

    /** 系统相关二级页：横条沉浸 / 内容拖拽 / 手势相关 / 面板过滤 / 贴边浮标。 */
    object SystemEnhance : AppRoute

    /** 灵动通知：气泡通知与滚动通知两个入口（滚动通知还带一层二级页）。 */
    object Notifications : AppRoute


    object About : AppRoute
}

/**
 * 设置界面与各级子页面。
 *
 * **不要换回第三方导航组件。** 这类组件的过场会为每条 entry 挂一层全屏
 * `pointerInput` 输入阻断，条件是
 * 触发条件是 `blockInputDuringTransition && !isSettled && targetScene != transition.targetState`，
 * 而 settled 由内部 `SeekableTransitionState` 的 animateTo 协程推动。从二级页返回时
 * 该协程没走到位，退出的那一页就永远留在组合树里，视觉上它已经透明（看起来停在设置页），
 * 但它的阻断层把后续所有点击都吞掉 —— 表现为「返回后界面卡住、只有输入事件、路由不变」。
 * 因此按路由直接切页，转场交给 [PageStackHost] 用 graphicsLayer 实现：
 * 没有可拖动的转场状态机、没有残留组合、没有输入阻断，也不逐帧重排页面。
 */
@Composable
internal fun FreeNavHost(
    stateFlow: kotlinx.coroutines.flow.StateFlow<FrameworkConnectionState>,
    appsFlow: kotlinx.coroutines.flow.StateFlow<List<SelectableEntry>>,
    appsLoadingFlow: kotlinx.coroutines.flow.StateFlow<Boolean>,
    clonesFlow: kotlinx.coroutines.flow.StateFlow<List<io.github.hoerire.free.bubble.CloneApp>>,
    onRefreshClones: () -> Unit,
    sidebarCatalogFlow: kotlinx.coroutines.flow.StateFlow<io.github.hoerire.free.apps.SidebarCatalogState>,
    onRefreshCatalog: () -> Unit,
    onCancelCatalog: () -> Unit,
    onModuleEnabledChange: (Boolean) -> Unit,
    onCornerSidesChange: (Boolean, Boolean) -> Unit,
    onCornerTriggerRangeChange: (Int) -> Unit,
    onRadialHitRangeChange: (Int) -> Unit,
    onRadialIconSizeChange: (Int) -> Unit,
    onRadialExpandDurationChange: (Int) -> Unit,
    onRadialRetractDurationChange: (Int) -> Unit,
    onRadialBreathingChange: (Boolean) -> Unit,
    onBackdropLevelChange: (Int) -> Unit,
    onOutsideTapCloseModeChange: (OutsideTapCloseMode) -> Unit,
    onHandleSwipeUpToMiniEnabledChange: (Boolean) -> Unit,
    onExternalHandleEnabledChange: (Boolean) -> Unit,
    onDragUnlockPackagesChange: (List<String>) -> Unit,
    onEdgeDragFullScreenChange: (Boolean) -> Unit,
    onPauseInLandscapeChange: (Boolean) -> Unit,
    onPauseInGameModeChange: (Boolean) -> Unit,
    onPauseInKeyboardChange: (Boolean) -> Unit,
    onVerboseLogChange: (Boolean) -> Unit,
    onZoomMaxWindowCountChange: (Int) -> Unit,
    onZoomAllowAnyAppChange: (Boolean) -> Unit,
    onHideZoomInRecentsChange: (Boolean) -> Unit,
    onZoomLaunchNoticeChange: (Boolean) -> Unit,
    onZoomLaunchHeadsUpChange: (Boolean) -> Unit,
    onZoomLaunchControlCenterChange: (Boolean) -> Unit,
    onZoomLaunchInterAppChange: (Boolean) -> Unit,
    onZoomLaunchClipboardChange: (Boolean) -> Unit,
    onZoomSceneExcludedChange: (ZoomScenario, List<String>) -> Unit,
    onAutoCloseWindowChange: (Boolean) -> Unit,
    onFloatKeepAliveChange: (Boolean) -> Unit,
    onFloatHandleWhiteBarChange: (Boolean) -> Unit,
    onFloatHandleWhiteBarAlphaChange: (Int) -> Unit,
    onFloatHandleMaxCountChange: (Int) -> Unit,
    onNetSpeedRefreshChange: (Boolean) -> Unit,
    // 通知图标单色（系统相关 → 状态图标）。
    onNotificationIconStyleChange: (StatusTickerIconMode) -> Unit,
    // 息屏显示（系统相关 → 状态图标）：AOD 图标行的显示方式。
    onAodIconStyleChange: (StatusTickerIconMode) -> Unit,
    // 隐藏解锁（系统相关）：锁屏顶部的锁标识。
    onHideLockIconChange: (Boolean) -> Unit,
    // 隐藏状态（系统相关）：锁屏页面下隐藏整条状态栏。
    onHideKeyguardStatusBarChange: (Boolean) -> Unit,
    // 隐藏图标（系统相关 → 状态图标 → 隐藏图标）。
    onHiddenStatusIconsChange: (List<String>) -> Unit,
    onLongPressMuteChange: (Boolean) -> Unit,
    onPredictiveBackEnabledChange: (Boolean) -> Unit,
    onPredictiveBackModeChange: (PredictiveBackMode) -> Unit,
    onPredictiveBackSwipeDistanceDpChange: (Int) -> Unit,
    onPredictiveBackTiltChange: (Boolean) -> Unit,
    onDesktopSwipePanelChange: (Boolean) -> Unit,
    onZoomExcludedChange: (List<String>) -> Unit,
    onPanelHiddenChange: (List<String>) -> Unit,
    onRadialInteractionEnabledChange: (Boolean) -> Unit,
    onZoomInteractionEnabledChange: (Boolean) -> Unit,
    onRadialKeepOpenChange: (Boolean) -> Unit,
    onRadialHideMoreChange: (Boolean) -> Unit,
    onSecondaryGroupSideChange: (RadialGroupSide) -> Unit,
    onRadialShimmerEnabledChange: (Boolean) -> Unit,
    onRadialShimmerChange: (RadialShimmer) -> Unit,
    onRadialRadiusPercentChange: (Int) -> Unit,
    onRequestScopes: () -> Unit,
    onPinnedTargetsChange: (RadialGroup, List<PinnedTarget>) -> Unit,
    onBlacklistChange: (List<String>) -> Unit,
    onBubbleSettingsChange: (BubbleSettingsTransform) -> Unit,
    onStatusScrollEnabledChange: (Boolean) -> Unit,
    onStatusScrollRoundsChange: (Int) -> Unit,
    onStatusScrollSpeedChange: (Int) -> Unit,
    onStatusScrollExcludedChange: (List<String>) -> Unit,
    onAutoDockPackagesChange: (List<String>) -> Unit,
    onZoomLandscapeSideChange: (io.github.hoerire.free.config.LandscapeZoomSide) -> Unit,
    updateFlow: kotlinx.coroutines.flow.StateFlow<UpdateState>,
    onCheckUpdate: () -> Unit,
    onDismissUpdate: (String) -> Unit,
) {
    // 返回栈按类名保存：路由对象不属于 Bundle 可存类型，直接交给 saveable 会在首帧抛异常。
    val backStack =
        rememberSaveable(saver = AppBackStackSaver) {
            mutableStateListOf<AppRoute>(AppRoute.Settings)
        }

    // 转场状态由导航动作直接驱动（不靠组合期推断），切页当帧就能开始动画。
    val transition = remember { RouteTransitionState(backStack.lastOrNull() ?: AppRoute.Settings) }

    val pushRoute: (AppRoute) -> Unit = remember(backStack, transition) {
        { target ->
            if (backStack.lastOrNull() != target) {
                backStack.add(target)
                transition.switchTo(target, forward = true)
            }
        }
    }

    val popBackStack: () -> Unit = remember(backStack, transition) {
        {
            if (backStack.size > 1) {
                backStack.removeLastOrNull()
                val target = backStack.lastOrNull() ?: AppRoute.Settings
                transition.switchTo(target, forward = false)
            }
        }
    }

    val navigateToPinnedApps: () -> Unit = remember(backStack) { { pushRoute(AppRoute.PinnedApps) } }
    val navigateToBlacklist: () -> Unit = remember(backStack) { { pushRoute(AppRoute.Blacklist) } }
    val navigateToBlacklistPicker: () -> Unit =
        remember(backStack) { { pushRoute(AppRoute.BlacklistPicker) } }
    val navigateToRadialSettings: () -> Unit =
        remember(backStack) { { pushRoute(AppRoute.RadialSettings) } }
    val navigateToRadialShimmer: () -> Unit =
        remember(backStack) { { pushRoute(AppRoute.RadialShimmer) } }
    val navigateToRadialSize: () -> Unit =
        remember(backStack) { { pushRoute(AppRoute.RadialSize) } }
    val navigateToRadialEffect: () -> Unit =
        remember(backStack) { { pushRoute(AppRoute.RadialEffect) } }
    val navigateToGesture: () -> Unit = remember(backStack) { { pushRoute(AppRoute.ZoomGesture) } }
    val navigateToSystemEnhance: () -> Unit =
        remember(backStack) { { pushRoute(AppRoute.SystemEnhance) } }
    val navigateToNotifications: () -> Unit =
        remember(backStack) { { pushRoute(AppRoute.Notifications) } }
    val navigateToAbout: () -> Unit = remember(backStack) { { pushRoute(AppRoute.About) } }
    val navigateToZoomOptions: () -> Unit =
        remember(backStack) { { pushRoute(AppRoute.ZoomOptions) } }
    val navigateToZoomLaunchScenes: () -> Unit =
        remember(backStack) { { pushRoute(AppRoute.ZoomLaunchScenes) } }
    val navigateToZoomSceneExcluded: () -> Unit =
        remember(backStack) { { pushRoute(AppRoute.ZoomSceneExcluded) } }
    val navigateToZoomExcluded: () -> Unit =
        remember(backStack) { { pushRoute(AppRoute.ZoomExcluded) } }
    val navigateToPanelHidden: () -> Unit =
        remember(backStack) { { pushRoute(AppRoute.PanelHidden) } }
    val navigateToPanelHiddenPicker: () -> Unit =
        remember(backStack) { { pushRoute(AppRoute.PanelHiddenPicker) } }
    val navigateToStatusScrollFilter: () -> Unit =
        remember(backStack) { { pushRoute(AppRoute.StatusScrollFilter) } }
    val navigateToStatusScrollFilterPicker: () -> Unit =
        remember(backStack) { { pushRoute(AppRoute.StatusScrollFilterPicker) } }
    val navigateToAutoDock: () -> Unit = remember(backStack) { { pushRoute(AppRoute.AutoDock) } }
    val navigateToAutoDockPicker: () -> Unit =
        remember(backStack) { { pushRoute(AppRoute.AutoDockPicker) } }
    val navigateToDragUnlock: () -> Unit =
        remember(backStack) { { pushRoute(AppRoute.DragUnlock) } }
    val navigateToDragUnlockPicker: () -> Unit =
        remember(backStack) { { pushRoute(AppRoute.DragUnlockPicker) } }
    val navigateToZoomExcludedPicker: () -> Unit =
        remember(backStack) { { pushRoute(AppRoute.ZoomExcludedPicker) } }

    val route = backStack.lastOrNull() ?: AppRoute.Settings
    // 设置页可能以浮窗形式显示，此时生命周期不一定是 RESUMED：状态直接跟随组合收集，
    // 避免界面永远停在初始值。
    val state = stateFlow.collectAsState().value
    val apps = appsFlow.collectAsState().value
    val appsLoading = appsLoadingFlow.collectAsState().value
    val sidebarCatalog = sidebarCatalogFlow.collectAsState().value
    val clones = clonesFlow.collectAsState().value
    val update = updateFlow.collectAsState().value

    LaunchedEffect(route) {
        if (android.util.Log.isLoggable("Free", android.util.Log.INFO)) {
            android.util.Log.i("Free", "APP_ROUTE_" + route.javaClass.simpleName + "_size" + backStack.size)
        }
    }

    // 转场只用 graphicsLayer 平移：不走布局、不做测量，也不会产生输入阻断层。
    // 系统返回键/返回手势由本实现接管，切页动画统一走 PageStackHost。
    BackHandler(enabled = backStack.size > 1, onBack = popBackStack)

    PageStackHost(
        stack = backStack,
        state = transition,
        modifier = Modifier.fillMaxSize(),
        // 每一页常驻组合，按路由类名区分状态；返回时上级页的滚动位置天然保留。
        stateKey = { route -> route.javaClass.simpleName },
    ) { pageRoute ->
        when (pageRoute) {
            AppRoute.Settings ->
                ControlScreen(
                    state = state,
                    update = update,
                    onDismissUpdate = onDismissUpdate,
                    onModuleEnabledChange = onModuleEnabledChange,
                    onCornerSidesChange = onCornerSidesChange,
                    onCornerTriggerRangeChange = onCornerTriggerRangeChange,
                    onRadialHitRangeChange = onRadialHitRangeChange,
                    onOutsideTapCloseModeChange = onOutsideTapCloseModeChange,
                    onHandleSwipeUpToMiniEnabledChange = onHandleSwipeUpToMiniEnabledChange,
                    onPauseInLandscapeChange = onPauseInLandscapeChange,
                    onPauseInGameModeChange = onPauseInGameModeChange,
                    onRequestScopes = onRequestScopes,
                    onNavigateToPinnedApps = navigateToPinnedApps,
                    onNavigateToRadialSettings = navigateToRadialSettings,
                    onNavigateToBlacklist = navigateToBlacklist,
                    onNavigateToZoomOptions = navigateToZoomOptions,
                    onNavigateToNotifications = navigateToNotifications,
                    onNavigateToSystemEnhance = navigateToSystemEnhance,
                    onNavigateToAbout = navigateToAbout,
                )
            AppRoute.About ->
                AboutScreen(
                    update = update,
                    verboseLogEnabled = state.settings.verboseLogEnabled,
                    onBack = popBackStack,
                    onVerboseLogChange = onVerboseLogChange,
                    onCheckUpdate = onCheckUpdate,
                    onDismissUpdate = onDismissUpdate,
                )
            AppRoute.RadialSettings ->
                RadialSettingsScreen(
                    state = state,
                    onBack = popBackStack,
                    onCornerSidesChange = onCornerSidesChange,
                    onCornerTriggerRangeChange = onCornerTriggerRangeChange,
                    onRadialHitRangeChange = onRadialHitRangeChange,
                    onRadialInteractionEnabledChange = onRadialInteractionEnabledChange,
                    onRadialKeepOpenChange = onRadialKeepOpenChange,
                    onRadialHideMoreChange = onRadialHideMoreChange,
                    onPauseInLandscapeChange = onPauseInLandscapeChange,
                    onPauseInGameModeChange = onPauseInGameModeChange,
                    onPauseInKeyboardChange = onPauseInKeyboardChange,
                    onNavigateToPinnedApps = navigateToPinnedApps,
                    onNavigateToRadialSize = navigateToRadialSize,
                )
            AppRoute.ZoomGesture ->
                GestureScreen(
                    state = state,
                    onBack = popBackStack,
                    onHandleSwipeUpToMiniEnabledChange = onHandleSwipeUpToMiniEnabledChange,
                    onLongPressMuteChange = onLongPressMuteChange,
                    onOutsideTapCloseModeChange = onOutsideTapCloseModeChange,
                )
            AppRoute.Notifications ->
                NotificationsScreen(
                    state = state,
                    active = route == AppRoute.Notifications,
                    onBack = popBackStack,
                    onStatusScrollEnabledChange = onStatusScrollEnabledChange,
                    onStatusScrollRoundsChange = onStatusScrollRoundsChange,
                    onStatusScrollSpeedChange = onStatusScrollSpeedChange,
                    onNavigateToStatusScrollFilter = navigateToStatusScrollFilter,
                    apps = apps,
                    clones = clones,
                    onRefreshClones = onRefreshClones,
                    onBubbleSettingsChange = onBubbleSettingsChange,
                )
            AppRoute.SystemEnhance ->
                SystemEnhanceScreen(
                    state = state,
                    active = route == AppRoute.SystemEnhance,
                    onBack = popBackStack,
                    onExternalHandleEnabledChange = onExternalHandleEnabledChange,
                    onNavigateToDragUnlock = navigateToDragUnlock,
                    onPredictiveBackEnabledChange = onPredictiveBackEnabledChange,
                    onPredictiveBackModeChange = onPredictiveBackModeChange,
                    onPredictiveBackSwipeDistanceDpChange = onPredictiveBackSwipeDistanceDpChange,
                    onPredictiveBackTiltChange = onPredictiveBackTiltChange,
                    onDesktopSwipePanelChange = onDesktopSwipePanelChange,
                    onNavigateToPanelHidden = navigateToPanelHidden,
                    // 贴边浮标整组已从「灵动小窗」搬进本页，回调与路由一并接过来。
                    onFloatKeepAliveChange = onFloatKeepAliveChange,
                    onFloatHandleWhiteBarChange = onFloatHandleWhiteBarChange,
                    onFloatHandleWhiteBarAlphaChange = onFloatHandleWhiteBarAlphaChange,
                    onFloatHandleMaxCountChange = onFloatHandleMaxCountChange,
                    onNavigateToAutoDock = navigateToAutoDock,
                    onNetSpeedRefreshChange = onNetSpeedRefreshChange,
                    onNotificationIconStyleChange = onNotificationIconStyleChange,
                    onAodIconStyleChange = onAodIconStyleChange,
                    onHideLockIconChange = onHideLockIconChange,
                    onHideKeyguardStatusBarChange = onHideKeyguardStatusBarChange,
                    onHiddenStatusIconsChange = onHiddenStatusIconsChange,
                )
            AppRoute.RadialEffect ->
                RadialEffectScreen(
                    state = state,
                    onBack = popBackStack,
                    onRadialShimmerEnabledChange = onRadialShimmerEnabledChange,
                    onRadialShimmerChange = onRadialShimmerChange,
                    onNavigateToRadialShimmer = navigateToRadialShimmer,
                )
            AppRoute.RadialShimmer ->
                RadialShimmerScreen(
                    state = state,
                    onBack = popBackStack,
                    onRadialShimmerChange = onRadialShimmerChange,
                )
            AppRoute.RadialSize ->
                RadialSizeScreen(
                    state = state,
                    onBack = popBackStack,
                    onRadialIconSizeChange = onRadialIconSizeChange,
                    onRadialRadiusPercentChange = onRadialRadiusPercentChange,
                    onBackdropLevelChange = onBackdropLevelChange,
                    onRadialExpandDurationChange = onRadialExpandDurationChange,
                    onRadialRetractDurationChange = onRadialRetractDurationChange,
                    onRadialBreathingChange = onRadialBreathingChange,
                    onNavigateToRadialEffect = navigateToRadialEffect,
                )
            AppRoute.ZoomOptions ->
                ZoomOptionsScreen(
                    state = state,
                    onBack = popBackStack,
                    onZoomInteractionEnabledChange = onZoomInteractionEnabledChange,
                    onZoomAllowAnyAppChange = onZoomAllowAnyAppChange,
                    onAutoCloseWindowChange = onAutoCloseWindowChange,
                    onZoomMaxWindowCountChange = onZoomMaxWindowCountChange,
                    onZoomLandscapeSideChange = onZoomLandscapeSideChange,
                    onHideZoomInRecentsChange = onHideZoomInRecentsChange,
                    onEdgeDragFullScreenChange = onEdgeDragFullScreenChange,
                    onNavigateToZoomExcluded = navigateToZoomExcluded,
                    onNavigateToZoomLaunchScenes = navigateToZoomLaunchScenes,
                    onNavigateToGesture = navigateToGesture,
                )
            AppRoute.ZoomLaunchScenes ->
                ZoomLaunchScenesScreen(
                    state = state,
                    onBack = popBackStack,
                    onZoomLaunchNoticeChange = onZoomLaunchNoticeChange,
                    onZoomLaunchHeadsUpChange = onZoomLaunchHeadsUpChange,
                    onZoomLaunchControlCenterChange = onZoomLaunchControlCenterChange,
                    onZoomLaunchInterAppChange = onZoomLaunchInterAppChange,
                    onZoomLaunchClipboardChange = onZoomLaunchClipboardChange,
                    onNavigateToZoomSceneExcluded = navigateToZoomSceneExcluded,
                )
            AppRoute.ZoomSceneExcluded ->
                ZoomSceneExcludedScreen(
                    state = state,
                    apps = apps,
                    appsLoading = appsLoading,
                    onBack = popBackStack,
                    onZoomSceneExcludedChange = onZoomSceneExcludedChange,
                )
            AppRoute.PanelHidden ->
                PanelHiddenScreen(
                    state = state,
                    apps = apps,
                    onBack = popBackStack,
                    onAddApps = navigateToPanelHiddenPicker,
                    onPanelHiddenChange = onPanelHiddenChange,
                )
            AppRoute.PanelHiddenPicker ->
                PanelHiddenPickerScreen(
                    state = state,
                    apps = apps,
                    appsLoading = appsLoading,
                    onBack = popBackStack,
                    onPanelHiddenChange = onPanelHiddenChange,
                )
            AppRoute.StatusScrollFilter ->
                StatusScrollFilterScreen(
                    state = state,
                    apps = apps,
                    clones = clones,
                    onRefreshClones = onRefreshClones,
                    onBack = popBackStack,
                    onAddApps = navigateToStatusScrollFilterPicker,
                    onStatusScrollExcludedChange = onStatusScrollExcludedChange,
                )
            AppRoute.StatusScrollFilterPicker ->
                StatusScrollFilterPickerScreen(
                    state = state,
                    apps = apps,
                    clones = clones,
                    appsLoading = appsLoading,
                    onRefreshClones = onRefreshClones,
                    onBack = popBackStack,
                    onStatusScrollExcludedChange = onStatusScrollExcludedChange,
                )
            AppRoute.AutoDock ->
                AutoDockScreen(
                    state = state,
                    apps = apps,
                    onBack = popBackStack,
                    onAddApps = navigateToAutoDockPicker,
                    onAutoDockPackagesChange = onAutoDockPackagesChange,
                )
            AppRoute.AutoDockPicker ->
                AutoDockPickerScreen(
                    state = state,
                    apps = apps,
                    appsLoading = appsLoading,
                    onBack = popBackStack,
                    onAutoDockPackagesChange = onAutoDockPackagesChange,
                )
            AppRoute.DragUnlock ->
                DragUnlockScreen(
                    state = state,
                    apps = apps,
                    onBack = popBackStack,
                    onAddApps = navigateToDragUnlockPicker,
                    onDragUnlockPackagesChange = onDragUnlockPackagesChange,
                )
            AppRoute.DragUnlockPicker ->
                DragUnlockPickerScreen(
                    state = state,
                    apps = apps,
                    appsLoading = appsLoading,
                    onBack = popBackStack,
                    onDragUnlockPackagesChange = onDragUnlockPackagesChange,
                )
            AppRoute.ZoomExcluded ->
                ZoomExcludedScreen(
                    state = state,
                    apps = apps,
                    onBack = popBackStack,
                    onAddApps = navigateToZoomExcludedPicker,
                    onZoomExcludedChange = onZoomExcludedChange,
                )
            AppRoute.ZoomExcludedPicker ->
                ZoomExcludedPickerScreen(
                    state = state,
                    apps = apps,
                    appsLoading = appsLoading,
                    onBack = popBackStack,
                    onZoomExcludedChange = onZoomExcludedChange,
                )
            AppRoute.Blacklist ->
                BlacklistScreen(
                    state = state,
                    apps = apps,
                    onBack = popBackStack,
                    onAddApps = navigateToBlacklistPicker,
                    onBlacklistChange = onBlacklistChange,
                )
            AppRoute.BlacklistPicker ->
                BlacklistPickerScreen(
                    state = state,
                    apps = apps,
                    appsLoading = appsLoading,
                    onBack = popBackStack,
                    onBlacklistChange = onBlacklistChange,
                )
            AppRoute.PinnedApps ->
                PinnedAppsScreen(
                    state = state,
                    apps = apps,
                    sidebarCatalog = sidebarCatalog,
                    clones = clones,
                    onRefreshCatalog = onRefreshCatalog,
                    onCancelCatalog = onCancelCatalog,
                    onBack = popBackStack,
                    onPinnedTargetsChange = onPinnedTargetsChange,
                    onSecondaryGroupSideChange = onSecondaryGroupSideChange,
                )
        }
    }
}

/** 返回栈的保存形式：类名列表，恢复时映射回路由对象。 */
private val AppBackStackSaver =
    listSaver<SnapshotStateList<AppRoute>, String>(
        save = { stack -> stack.map { route -> route.javaClass.name } },
        restore = { names ->
            mutableStateListOf(
                *names.mapNotNull(::routeOfName).ifEmpty { listOf(AppRoute.Settings) }.toTypedArray(),
            )
        },
    )

private fun routeOfName(name: String): AppRoute? =
    when (name) {
        AppRoute.Settings.javaClass.name -> AppRoute.Settings
        AppRoute.PinnedApps.javaClass.name -> AppRoute.PinnedApps
        AppRoute.Blacklist.javaClass.name -> AppRoute.Blacklist
        AppRoute.BlacklistPicker.javaClass.name -> AppRoute.BlacklistPicker
        AppRoute.ZoomOptions.javaClass.name -> AppRoute.ZoomOptions
        AppRoute.ZoomLaunchScenes.javaClass.name -> AppRoute.ZoomLaunchScenes
        AppRoute.ZoomSceneExcluded.javaClass.name -> AppRoute.ZoomSceneExcluded
            AppRoute.PanelHidden.javaClass.name -> AppRoute.PanelHidden
        AppRoute.PanelHiddenPicker.javaClass.name -> AppRoute.PanelHiddenPicker
        AppRoute.StatusScrollFilter.javaClass.name -> AppRoute.StatusScrollFilter
        AppRoute.StatusScrollFilterPicker.javaClass.name -> AppRoute.StatusScrollFilterPicker
        AppRoute.AutoDock.javaClass.name -> AppRoute.AutoDock
        AppRoute.AutoDockPicker.javaClass.name -> AppRoute.AutoDockPicker
        AppRoute.DragUnlock.javaClass.name -> AppRoute.DragUnlock
        AppRoute.DragUnlockPicker.javaClass.name -> AppRoute.DragUnlockPicker
    AppRoute.ZoomExcluded.javaClass.name -> AppRoute.ZoomExcluded
        AppRoute.ZoomExcludedPicker.javaClass.name -> AppRoute.ZoomExcludedPicker
        AppRoute.RadialSettings.javaClass.name -> AppRoute.RadialSettings
        AppRoute.RadialShimmer.javaClass.name -> AppRoute.RadialShimmer
        AppRoute.RadialSize.javaClass.name -> AppRoute.RadialSize
        AppRoute.RadialEffect.javaClass.name -> AppRoute.RadialEffect
        AppRoute.ZoomGesture.javaClass.name -> AppRoute.ZoomGesture
        AppRoute.SystemEnhance.javaClass.name -> AppRoute.SystemEnhance
        AppRoute.Notifications.javaClass.name -> AppRoute.Notifications
        AppRoute.About.javaClass.name -> AppRoute.About
        else -> null
    }
