package io.github.hoerire.free.ui

import androidx.compose.runtime.Composable

/**
 * 各路由的页面装配：每条路由对应一个函数，把导航宿主下发的数据、回调与页面入口接到对应页面。
 * 页面的参数名与导航宿主的回调名保持一致，新增设置项时在对应路由的函数内接续。
 */

@Composable
internal fun SettingsRoutePage(params: FreeNavRouteContentParams, entries: FreeNavEntries) {
    ControlScreen(
        state = params.state,
        update = params.update,
        onDismissUpdate = params.onDismissUpdate,
        onModuleEnabledChange = params.onModuleEnabledChange,
        onRequestScopes = params.onRequestScopes,
        onNavigateToBlacklist = entries.navigateToBlacklist,
        onNavigateToAbout = entries.navigateToAbout,
    )
}

@Composable
internal fun AboutRoutePage(params: FreeNavRouteContentParams, entries: FreeNavEntries) {
    AboutScreen(
        update = params.update,
        verboseLogEnabled = params.state.settings.verboseLogEnabled,
        optionsEnabled = params.state.systemSupported,
        verboseLogEditable = params.verboseLogEditable,
        onBack = entries.popBackStack,
        onVerboseLogChange = params.onVerboseLogChange,
        onCheckUpdate = params.onCheckUpdate,
        onDismissUpdate = params.onDismissUpdate,
        onNavigateToLicenses = entries.navigateToLicenses,
        onNavigateToChangelog = entries.navigateToChangelog,
    )
}

@Composable
internal fun RadialSettingsRoutePage(params: FreeNavRouteContentParams, entries: FreeNavEntries) {
    RadialSettingsScreen(
        state = params.state,
        onBack = entries.backToHomeTab,
        onCornerSidesChange = params.onCornerSidesChange,
        onCornerTriggerRangeChange = params.onCornerTriggerRangeChange,
        onRadialHitRangeChange = params.onRadialHitRangeChange,
        onRadialInteractionEnabledChange = params.onRadialInteractionEnabledChange,
        onRadialKeepOpenChange = params.onRadialKeepOpenChange,
        onRadialHideMoreChange = params.onRadialHideMoreChange,
        onPauseInLandscapeChange = params.onPauseInLandscapeChange,
        onPauseInGameModeChange = params.onPauseInGameModeChange,
        onPauseInKeyboardChange = params.onPauseInKeyboardChange,
        onNavigateToPinnedApps = entries.navigateToPinnedApps,
        onNavigateToRadialSize = entries.navigateToRadialSize,
    )
}

@Composable
internal fun ZoomGestureRoutePage(params: FreeNavRouteContentParams, entries: FreeNavEntries) {
    GestureScreen(
        state = params.state,
        onBack = entries.popBackStack,
        onHandleSwipeUpToMiniEnabledChange = params.onHandleSwipeUpToMiniEnabledChange,
        onLongPressMuteChange = params.onLongPressMuteChange,
        onOutsideTapCloseModeChange = params.onOutsideTapCloseModeChange,
    )
}

@Composable
internal fun NotificationsRoutePage(params: FreeNavRouteContentParams, entries: FreeNavEntries) {
    NotificationsScreen(
        state = params.state,
        active = params.activeRoute == AppRoute.Notifications,
        onBack = entries.backToHomeTab,
        onStatusScrollEnabledChange = params.onStatusScrollEnabledChange,
        onStatusScrollRoundsChange = params.onStatusScrollRoundsChange,
        onStatusScrollSpeedChange = params.onStatusScrollSpeedChange,
        onNavigateToStatusScrollFilter = entries.navigateToStatusScrollFilter,
        apps = params.apps,
        clones = params.clones,
        onRefreshClones = params.onRefreshClones,
        onBubbleSettingsChange = params.onBubbleSettingsChange,
    )
}

@Composable
internal fun SystemEnhanceRoutePage(params: FreeNavRouteContentParams, entries: FreeNavEntries) {
    SystemEnhanceScreen(
        state = params.state,
        active = params.activeRoute == AppRoute.SystemEnhance,
        onBack = entries.backToHomeTab,
        onExternalHandleEnabledChange = params.onExternalHandleEnabledChange,
        onNavigateToDragUnlock = entries.navigateToDragUnlock,
        onPredictiveBackModeChange = params.onPredictiveBackModeChange,
        onPredictiveBackSwipeDistanceDpChange = params.onPredictiveBackSwipeDistanceDpChange,
        onPredictiveBackTiltChange = params.onPredictiveBackTiltChange,
        onPredictiveBackDesktopChange = params.onPredictiveBackDesktopChange,
        onNavigateToPanelHidden = entries.navigateToPanelHidden,
        onPanelDataSourceChange = params.onPanelDataSourceChange,
        onDesktopSwipePanelChange = params.onDesktopSwipePanelChange,
        // 贴边浮标整组属于本页（不在「灵动小窗」页），回调与路由一并接续。
        onFloatKeepAliveChange = params.onFloatKeepAliveChange,
        onFloatHandleWhiteBarChange = params.onFloatHandleWhiteBarChange,
        onFloatHandleWhiteBarAlphaChange = params.onFloatHandleWhiteBarAlphaChange,
        onFloatHandleMaxCountChange = params.onFloatHandleMaxCountChange,
        onNavigateToAutoDock = entries.navigateToAutoDock,
        onNetSpeedRefreshChange = params.onNetSpeedRefreshChange,
        onNotificationIconStyleChange = params.onNotificationIconStyleChange,
        onAodIconStyleChange = params.onAodIconStyleChange,
        onHideLockIconChange = params.onHideLockIconChange,
        onHideKeyguardStatusBarChange = params.onHideKeyguardStatusBarChange,
        onHiddenStatusIconsChange = params.onHiddenStatusIconsChange,
    )
}

@Composable
internal fun RadialEffectRoutePage(params: FreeNavRouteContentParams, entries: FreeNavEntries) {
    RadialEffectScreen(
        state = params.state,
        onBack = entries.popBackStack,
        onRadialShimmerChange = params.onRadialShimmerChange,
        onNavigateToRadialShimmer = entries.navigateToRadialShimmer,
    )
}

@Composable
internal fun RadialShimmerRoutePage(params: FreeNavRouteContentParams, entries: FreeNavEntries) {
    RadialShimmerScreen(
        state = params.state,
        onBack = entries.popBackStack,
        onRadialShimmerEnabledChange = params.onRadialShimmerEnabledChange,
        onRadialShimmerChange = params.onRadialShimmerChange,
    )
}

@Composable
internal fun RadialSizeRoutePage(params: FreeNavRouteContentParams, entries: FreeNavEntries) {
    RadialSizeScreen(
        state = params.state,
        onBack = entries.popBackStack,
        onRadialIconSizeChange = params.onRadialIconSizeChange,
        onRadialRadiusPercentChange = params.onRadialRadiusPercentChange,
        onBackdropLevelChange = params.onBackdropLevelChange,
        onRadialExpandDurationChange = params.onRadialExpandDurationChange,
        onRadialRetractDurationChange = params.onRadialRetractDurationChange,
        onNavigateToRadialEffect = entries.navigateToRadialEffect,
    )
}

@Composable
internal fun ZoomOptionsRoutePage(params: FreeNavRouteContentParams, entries: FreeNavEntries) {
    ZoomOptionsScreen(
        state = params.state,
        onBack = entries.backToHomeTab,
        onZoomInteractionEnabledChange = params.onZoomInteractionEnabledChange,
        onZoomAllowAnyAppChange = params.onZoomAllowAnyAppChange,
        onAutoCloseWindowChange = params.onAutoCloseWindowChange,
        onZoomMaxWindowCountChange = params.onZoomMaxWindowCountChange,
        onZoomLandscapeSideChange = params.onZoomLandscapeSideChange,
        onHideZoomInRecentsChange = params.onHideZoomInRecentsChange,
        onEdgeDragFullScreenChange = params.onEdgeDragFullScreenChange,
        onNavigateToZoomExcluded = entries.navigateToZoomExcluded,
        onNavigateToZoomLaunchScenes = entries.navigateToZoomLaunchScenes,
        onNavigateToGesture = entries.navigateToGesture,
    )
}

@Composable
internal fun ZoomLaunchScenesRoutePage(params: FreeNavRouteContentParams, entries: FreeNavEntries) {
    ZoomLaunchScenesScreen(
        state = params.state,
        onBack = entries.popBackStack,
        onZoomLaunchNoticeChange = params.onZoomLaunchNoticeChange,
        onZoomLaunchHeadsUpChange = params.onZoomLaunchHeadsUpChange,
        onZoomLaunchControlCenterChange = params.onZoomLaunchControlCenterChange,
        onZoomLaunchInterAppChange = params.onZoomLaunchInterAppChange,
        onZoomLaunchClipboardChange = params.onZoomLaunchClipboardChange,
        onNavigateToZoomSceneExcluded = entries.navigateToZoomSceneExcluded,
    )
}

@Composable
internal fun ZoomSceneExcludedRoutePage(
    params: FreeNavRouteContentParams,
    entries: FreeNavEntries,
) {
    ZoomSceneExcludedScreen(
        state = params.state,
        apps = params.apps,
        appsLoading = params.appsLoading,
        onBack = entries.popBackStack,
        onZoomSceneExcludedChange = params.onZoomSceneExcludedChange,
    )
}

@Composable
internal fun PanelHiddenRoutePage(params: FreeNavRouteContentParams, entries: FreeNavEntries) {
    PanelHiddenScreen(
        state = params.state,
        apps = params.apps,
        onBack = entries.popBackStack,
        onAddApps = entries.navigateToPanelHiddenPicker,
        onPanelHiddenChange = params.onPanelHiddenChange,
    )
}

@Composable
internal fun PanelHiddenPickerRoutePage(
    params: FreeNavRouteContentParams,
    entries: FreeNavEntries,
) {
    PanelHiddenPickerScreen(
        state = params.state,
        apps = params.apps,
        appsLoading = params.appsLoading,
        onBack = entries.popBackStack,
        onPanelHiddenChange = params.onPanelHiddenChange,
    )
}

@Composable
internal fun StatusScrollFilterRoutePage(
    params: FreeNavRouteContentParams,
    entries: FreeNavEntries,
) {
    StatusScrollFilterScreen(
        state = params.state,
        apps = params.apps,
        clones = params.clones,
        onRefreshClones = params.onRefreshClones,
        onBack = entries.popBackStack,
        onAddApps = entries.navigateToStatusScrollFilterPicker,
        onStatusScrollExcludedChange = params.onStatusScrollExcludedChange,
    )
}

@Composable
internal fun StatusScrollFilterPickerRoutePage(
    params: FreeNavRouteContentParams,
    entries: FreeNavEntries,
) {
    StatusScrollFilterPickerScreen(
        state = params.state,
        apps = params.apps,
        clones = params.clones,
        appsLoading = params.appsLoading,
        onRefreshClones = params.onRefreshClones,
        onBack = entries.popBackStack,
        onStatusScrollExcludedChange = params.onStatusScrollExcludedChange,
    )
}

@Composable
internal fun AutoDockRoutePage(params: FreeNavRouteContentParams, entries: FreeNavEntries) {
    AutoDockScreen(
        state = params.state,
        apps = params.apps,
        onBack = entries.popBackStack,
        onAddApps = entries.navigateToAutoDockPicker,
        onAutoDockPackagesChange = params.onAutoDockPackagesChange,
    )
}

@Composable
internal fun AutoDockPickerRoutePage(params: FreeNavRouteContentParams, entries: FreeNavEntries) {
    AutoDockPickerScreen(
        state = params.state,
        apps = params.apps,
        appsLoading = params.appsLoading,
        onBack = entries.popBackStack,
        onAutoDockPackagesChange = params.onAutoDockPackagesChange,
    )
}

@Composable
internal fun DragUnlockRoutePage(params: FreeNavRouteContentParams, entries: FreeNavEntries) {
    DragUnlockScreen(
        state = params.state,
        apps = params.apps,
        onBack = entries.popBackStack,
        onAddApps = entries.navigateToDragUnlockPicker,
        onDragUnlockPackagesChange = params.onDragUnlockPackagesChange,
    )
}

@Composable
internal fun DragUnlockPickerRoutePage(params: FreeNavRouteContentParams, entries: FreeNavEntries) {
    DragUnlockPickerScreen(
        state = params.state,
        apps = params.apps,
        appsLoading = params.appsLoading,
        onBack = entries.popBackStack,
        onDragUnlockPackagesChange = params.onDragUnlockPackagesChange,
    )
}

@Composable
internal fun ZoomExcludedRoutePage(params: FreeNavRouteContentParams, entries: FreeNavEntries) {
    ZoomExcludedScreen(
        state = params.state,
        apps = params.apps,
        onBack = entries.popBackStack,
        onAddApps = entries.navigateToZoomExcludedPicker,
        onZoomExcludedChange = params.onZoomExcludedChange,
    )
}

@Composable
internal fun ZoomExcludedPickerRoutePage(
    params: FreeNavRouteContentParams,
    entries: FreeNavEntries,
) {
    ZoomExcludedPickerScreen(
        state = params.state,
        apps = params.apps,
        appsLoading = params.appsLoading,
        onBack = entries.popBackStack,
        onZoomExcludedChange = params.onZoomExcludedChange,
    )
}

@Composable
internal fun BlacklistRoutePage(params: FreeNavRouteContentParams, entries: FreeNavEntries) {
    BlacklistScreen(
        state = params.state,
        apps = params.apps,
        onBack = entries.popBackStack,
        onAddApps = entries.navigateToBlacklistPicker,
        onBlacklistChange = params.onBlacklistChange,
    )
}

@Composable
internal fun BlacklistPickerRoutePage(params: FreeNavRouteContentParams, entries: FreeNavEntries) {
    BlacklistPickerScreen(
        state = params.state,
        apps = params.apps,
        appsLoading = params.appsLoading,
        onBack = entries.popBackStack,
        onBlacklistChange = params.onBlacklistChange,
    )
}

@Composable
internal fun PinnedAppsRoutePage(params: FreeNavRouteContentParams, entries: FreeNavEntries) {
    PinnedAppsScreen(
        state = params.state,
        apps = params.apps,
        sidebarCatalog = params.sidebarCatalog,
        clones = params.clones,
        onRefreshCatalog = params.onRefreshCatalog,
        onRefreshClones = params.onRefreshClones,
        onCancelCatalog = params.onCancelCatalog,
        onBack = entries.popBackStack,
        onPinnedTargetsChange = params.onPinnedTargetsChange,
        onSecondaryGroupSideChange = params.onSecondaryGroupSideChange,
    )
}
