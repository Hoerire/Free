package io.github.hoerire.free.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.Stable
import io.github.hoerire.free.apps.SelectableEntry
import io.github.hoerire.free.apps.SidebarCatalogState
import io.github.hoerire.free.bubble.CloneApp
import io.github.hoerire.free.config.OutsideTapCloseMode
import io.github.hoerire.free.config.PanelDataSource
import io.github.hoerire.free.config.PinnedTarget
import io.github.hoerire.free.config.PredictiveBackMode
import io.github.hoerire.free.config.RadialGroup
import io.github.hoerire.free.config.RadialGroupSide
import io.github.hoerire.free.config.StatusTickerIconMode
import io.github.hoerire.free.framework.FrameworkConnectionState
import io.github.hoerire.free.update.UpdateState

/**
 * 路由内容页共用的数据与回调，由导航宿主在组合期组装后下发。
 *
 * 导航宿主按全部字段 remember 缓存本实例：字段都没变时返回同一实例，页面容器据此跳过路由分发；
 * 任一字段（包括回调）变化都会重建，页面读到的始终是本次组合的最新状态与回调，不会捕获旧回调。
 * 标注 [Stable] 让 Compose 把同一实例视为内容未变。
 */
@Stable
internal class FreeNavRouteContentParams(
    val state: FrameworkConnectionState,
    val update: UpdateState,
    /** 当前标签栈顶的路由：标签根页据它判断自己是否正在显示。 */
    val activeRoute: AppRoute,
    /** 「诊断模式」开关是否可写：框架服务可用且必需作用域齐全时为 true，否则页面置灰。 */
    val verboseLogEditable: Boolean,
    val apps: List<SelectableEntry>,
    val appsLoading: Boolean,
    val clones: List<CloneApp>,
    val sidebarCatalog: SidebarCatalogState,
    val onRefreshClones: () -> Unit,
    val onRefreshCatalog: () -> Unit,
    val onCancelCatalog: () -> Unit,
    val onModuleEnabledChange: (Boolean) -> Unit,
    val onCornerSidesChange: (Boolean, Boolean) -> Unit,
    val onCornerTriggerRangeChange: (Int) -> Unit,
    val onRadialHitRangeChange: (Int) -> Unit,
    val onRadialIconSizeChange: (Int) -> Unit,
    val onRadialExpandDurationChange: (Int) -> Unit,
    val onRadialRetractDurationChange: (Int) -> Unit,
    val onBackdropLevelChange: (Int) -> Unit,
    val onOutsideTapCloseModeChange: (OutsideTapCloseMode) -> Unit,
    val onHandleSwipeUpToMiniEnabledChange: (Boolean) -> Unit,
    val onExternalHandleEnabledChange: (Boolean) -> Unit,
    val onDragUnlockPackagesChange: (BubbleSettingsTransform) -> Unit,
    val onEdgeDragFullScreenChange: (Boolean) -> Unit,
    val onPauseInLandscapeChange: (Boolean) -> Unit,
    val onPauseInGameModeChange: (Boolean) -> Unit,
    val onPauseInKeyboardChange: (Boolean) -> Unit,
    val onVerboseLogChange: (Boolean) -> Unit,
    val onZoomMaxWindowCountChange: (Int) -> Unit,
    val onZoomAllowAnyAppChange: (Boolean) -> Unit,
    val onHideZoomInRecentsChange: (Boolean) -> Unit,
    val onZoomLaunchNoticeChange: (Boolean) -> Unit,
    val onZoomLaunchHeadsUpChange: (Boolean) -> Unit,
    val onZoomLaunchControlCenterChange: (Boolean) -> Unit,
    val onZoomLaunchInterAppChange: (Boolean) -> Unit,
    val onZoomLaunchClipboardChange: (Boolean) -> Unit,
    val onZoomSceneExcludedChange: (BubbleSettingsTransform) -> Unit,
    val onAutoCloseWindowChange: (Boolean) -> Unit,
    val onFloatKeepAliveChange: (Boolean) -> Unit,
    val onFloatHandleWhiteBarChange: (Boolean) -> Unit,
    val onFloatHandleWhiteBarAlphaChange: (Int) -> Unit,
    val onFloatHandleMaxCountChange: (Int) -> Unit,
    val onNetSpeedRefreshChange: (Boolean) -> Unit,
    val onNotificationIconStyleChange: (StatusTickerIconMode) -> Unit,
    val onAodIconStyleChange: (StatusTickerIconMode) -> Unit,
    val onHideLockIconChange: (Boolean) -> Unit,
    val onHideKeyguardStatusBarChange: (Boolean) -> Unit,
    val onHiddenStatusIconsChange: (BubbleSettingsTransform) -> Unit,
    val onLongPressMuteChange: (Boolean) -> Unit,
    val onPredictiveBackModeChange: (PredictiveBackMode) -> Unit,
    val onPredictiveBackSwipeDistanceDpChange: (Int) -> Unit,
    val onPredictiveBackTiltChange: (Boolean) -> Unit,
    val onPredictiveBackDesktopChange: (Boolean) -> Unit,
    val onZoomExcludedChange: (BubbleSettingsTransform) -> Unit,
    val onPanelHiddenChange: (BubbleSettingsTransform) -> Unit,
    val onPanelDataSourceChange: (PanelDataSource) -> Unit,
    val onDesktopSwipePanelChange: (Boolean) -> Unit,
    val onRadialInteractionEnabledChange: (Boolean) -> Unit,
    val onZoomInteractionEnabledChange: (Boolean) -> Unit,
    val onRadialKeepOpenChange: (Boolean) -> Unit,
    val onRadialHideMoreChange: (Boolean) -> Unit,
    val onSecondaryGroupSideChange: (RadialGroupSide) -> Unit,
    val onRadialShimmerEnabledChange: (Boolean) -> Unit,
    val onRadialShimmerChange: (BubbleSettingsTransform) -> Unit,
    val onRadialRadiusPercentChange: (Int) -> Unit,
    val onRequestScopes: () -> Unit,
    val onPinnedTargetsChange: (RadialGroup, List<PinnedTarget>) -> Unit,
    val onBlacklistChange: (BubbleSettingsTransform) -> Unit,
    val onBubbleSettingsChange: (BubbleSettingsTransform) -> Unit,
    val onStatusScrollEnabledChange: (Boolean) -> Unit,
    val onStatusScrollRoundsChange: (Int) -> Unit,
    val onStatusScrollSpeedChange: (Int) -> Unit,
    val onStatusScrollExcludedChange: (BubbleSettingsTransform) -> Unit,
    val onAutoDockPackagesChange: (BubbleSettingsTransform) -> Unit,
    val onZoomLandscapeSideChange: (io.github.hoerire.free.config.LandscapeZoomSide) -> Unit,
    val onCheckUpdate: () -> Unit,
    val onDismissUpdate: (String) -> Unit,
)

/**
 * 按全部字段 remember 缓存 [FreeNavRouteContentParams]：内容不变时返回同一实例，
 * 路由内容分发因此可以跳过；任一字段（包括回调）变化都会重建，页面始终拿到本次组合的最新值与回调。
 */
@Composable
internal fun rememberFreeNavRouteContentParams(
    state: FrameworkConnectionState,
    update: UpdateState,
    activeRoute: AppRoute,
    verboseLogEditable: Boolean,
    apps: List<SelectableEntry>,
    appsLoading: Boolean,
    clones: List<CloneApp>,
    sidebarCatalog: SidebarCatalogState,
    onRefreshClones: () -> Unit,
    onRefreshCatalog: () -> Unit,
    onCancelCatalog: () -> Unit,
    onModuleEnabledChange: (Boolean) -> Unit,
    onCornerSidesChange: (Boolean, Boolean) -> Unit,
    onCornerTriggerRangeChange: (Int) -> Unit,
    onRadialHitRangeChange: (Int) -> Unit,
    onRadialIconSizeChange: (Int) -> Unit,
    onRadialExpandDurationChange: (Int) -> Unit,
    onRadialRetractDurationChange: (Int) -> Unit,
    onBackdropLevelChange: (Int) -> Unit,
    onOutsideTapCloseModeChange: (OutsideTapCloseMode) -> Unit,
    onHandleSwipeUpToMiniEnabledChange: (Boolean) -> Unit,
    onExternalHandleEnabledChange: (Boolean) -> Unit,
    onDragUnlockPackagesChange: (BubbleSettingsTransform) -> Unit,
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
    onZoomSceneExcludedChange: (BubbleSettingsTransform) -> Unit,
    onAutoCloseWindowChange: (Boolean) -> Unit,
    onFloatKeepAliveChange: (Boolean) -> Unit,
    onFloatHandleWhiteBarChange: (Boolean) -> Unit,
    onFloatHandleWhiteBarAlphaChange: (Int) -> Unit,
    onFloatHandleMaxCountChange: (Int) -> Unit,
    onNetSpeedRefreshChange: (Boolean) -> Unit,
    onNotificationIconStyleChange: (StatusTickerIconMode) -> Unit,
    onAodIconStyleChange: (StatusTickerIconMode) -> Unit,
    onHideLockIconChange: (Boolean) -> Unit,
    onHideKeyguardStatusBarChange: (Boolean) -> Unit,
    onHiddenStatusIconsChange: (BubbleSettingsTransform) -> Unit,
    onLongPressMuteChange: (Boolean) -> Unit,
    onPredictiveBackModeChange: (PredictiveBackMode) -> Unit,
    onPredictiveBackSwipeDistanceDpChange: (Int) -> Unit,
    onPredictiveBackTiltChange: (Boolean) -> Unit,
    onPredictiveBackDesktopChange: (Boolean) -> Unit,
    onZoomExcludedChange: (BubbleSettingsTransform) -> Unit,
    onPanelHiddenChange: (BubbleSettingsTransform) -> Unit,
    onPanelDataSourceChange: (PanelDataSource) -> Unit,
    onDesktopSwipePanelChange: (Boolean) -> Unit,
    onRadialInteractionEnabledChange: (Boolean) -> Unit,
    onZoomInteractionEnabledChange: (Boolean) -> Unit,
    onRadialKeepOpenChange: (Boolean) -> Unit,
    onRadialHideMoreChange: (Boolean) -> Unit,
    onSecondaryGroupSideChange: (RadialGroupSide) -> Unit,
    onRadialShimmerEnabledChange: (Boolean) -> Unit,
    onRadialShimmerChange: (BubbleSettingsTransform) -> Unit,
    onRadialRadiusPercentChange: (Int) -> Unit,
    onRequestScopes: () -> Unit,
    onPinnedTargetsChange: (RadialGroup, List<PinnedTarget>) -> Unit,
    onBlacklistChange: (BubbleSettingsTransform) -> Unit,
    onBubbleSettingsChange: (BubbleSettingsTransform) -> Unit,
    onStatusScrollEnabledChange: (Boolean) -> Unit,
    onStatusScrollRoundsChange: (Int) -> Unit,
    onStatusScrollSpeedChange: (Int) -> Unit,
    onStatusScrollExcludedChange: (BubbleSettingsTransform) -> Unit,
    onAutoDockPackagesChange: (BubbleSettingsTransform) -> Unit,
    onZoomLandscapeSideChange: (io.github.hoerire.free.config.LandscapeZoomSide) -> Unit,
    onCheckUpdate: () -> Unit,
    onDismissUpdate: (String) -> Unit,
): FreeNavRouteContentParams =
    remember(
        state,
        update,
        activeRoute,
        verboseLogEditable,
        apps,
        appsLoading,
        clones,
        sidebarCatalog,
        onRefreshClones,
        onRefreshCatalog,
        onCancelCatalog,
        onModuleEnabledChange,
        onCornerSidesChange,
        onCornerTriggerRangeChange,
        onRadialHitRangeChange,
        onRadialIconSizeChange,
        onRadialExpandDurationChange,
        onRadialRetractDurationChange,
        onBackdropLevelChange,
        onOutsideTapCloseModeChange,
        onHandleSwipeUpToMiniEnabledChange,
        onExternalHandleEnabledChange,
        onDragUnlockPackagesChange,
        onEdgeDragFullScreenChange,
        onPauseInLandscapeChange,
        onPauseInGameModeChange,
        onPauseInKeyboardChange,
        onVerboseLogChange,
        onZoomMaxWindowCountChange,
        onZoomAllowAnyAppChange,
        onHideZoomInRecentsChange,
        onZoomLaunchNoticeChange,
        onZoomLaunchHeadsUpChange,
        onZoomLaunchControlCenterChange,
        onZoomLaunchInterAppChange,
        onZoomLaunchClipboardChange,
        onZoomSceneExcludedChange,
        onAutoCloseWindowChange,
        onFloatKeepAliveChange,
        onFloatHandleWhiteBarChange,
        onFloatHandleWhiteBarAlphaChange,
        onFloatHandleMaxCountChange,
        onNetSpeedRefreshChange,
        onNotificationIconStyleChange,
        onAodIconStyleChange,
        onHideLockIconChange,
        onHideKeyguardStatusBarChange,
        onHiddenStatusIconsChange,
        onLongPressMuteChange,
        onPredictiveBackModeChange,
        onPredictiveBackSwipeDistanceDpChange,
        onPredictiveBackTiltChange,
        onPredictiveBackDesktopChange,
        onZoomExcludedChange,
        onPanelHiddenChange,
        onPanelDataSourceChange,
        onDesktopSwipePanelChange,
        onRadialInteractionEnabledChange,
        onZoomInteractionEnabledChange,
        onRadialKeepOpenChange,
        onRadialHideMoreChange,
        onSecondaryGroupSideChange,
        onRadialShimmerEnabledChange,
        onRadialShimmerChange,
        onRadialRadiusPercentChange,
        onRequestScopes,
        onPinnedTargetsChange,
        onBlacklistChange,
        onBubbleSettingsChange,
        onStatusScrollEnabledChange,
        onStatusScrollRoundsChange,
        onStatusScrollSpeedChange,
        onStatusScrollExcludedChange,
        onAutoDockPackagesChange,
        onZoomLandscapeSideChange,
        onCheckUpdate,
        onDismissUpdate,
    ) {
        FreeNavRouteContentParams(
            state = state,
            update = update,
            activeRoute = activeRoute,
            verboseLogEditable = verboseLogEditable,
            apps = apps,
            appsLoading = appsLoading,
            clones = clones,
            sidebarCatalog = sidebarCatalog,
            onRefreshClones = onRefreshClones,
            onRefreshCatalog = onRefreshCatalog,
            onCancelCatalog = onCancelCatalog,
            onModuleEnabledChange = onModuleEnabledChange,
            onCornerSidesChange = onCornerSidesChange,
            onCornerTriggerRangeChange = onCornerTriggerRangeChange,
            onRadialHitRangeChange = onRadialHitRangeChange,
            onRadialIconSizeChange = onRadialIconSizeChange,
            onRadialExpandDurationChange = onRadialExpandDurationChange,
            onRadialRetractDurationChange = onRadialRetractDurationChange,
            onBackdropLevelChange = onBackdropLevelChange,
            onOutsideTapCloseModeChange = onOutsideTapCloseModeChange,
            onHandleSwipeUpToMiniEnabledChange = onHandleSwipeUpToMiniEnabledChange,
            onExternalHandleEnabledChange = onExternalHandleEnabledChange,
            onDragUnlockPackagesChange = onDragUnlockPackagesChange,
            onEdgeDragFullScreenChange = onEdgeDragFullScreenChange,
            onPauseInLandscapeChange = onPauseInLandscapeChange,
            onPauseInGameModeChange = onPauseInGameModeChange,
            onPauseInKeyboardChange = onPauseInKeyboardChange,
            onVerboseLogChange = onVerboseLogChange,
            onZoomMaxWindowCountChange = onZoomMaxWindowCountChange,
            onZoomAllowAnyAppChange = onZoomAllowAnyAppChange,
            onHideZoomInRecentsChange = onHideZoomInRecentsChange,
            onZoomLaunchNoticeChange = onZoomLaunchNoticeChange,
            onZoomLaunchHeadsUpChange = onZoomLaunchHeadsUpChange,
            onZoomLaunchControlCenterChange = onZoomLaunchControlCenterChange,
            onZoomLaunchInterAppChange = onZoomLaunchInterAppChange,
            onZoomLaunchClipboardChange = onZoomLaunchClipboardChange,
            onZoomSceneExcludedChange = onZoomSceneExcludedChange,
            onAutoCloseWindowChange = onAutoCloseWindowChange,
            onFloatKeepAliveChange = onFloatKeepAliveChange,
            onFloatHandleWhiteBarChange = onFloatHandleWhiteBarChange,
            onFloatHandleWhiteBarAlphaChange = onFloatHandleWhiteBarAlphaChange,
            onFloatHandleMaxCountChange = onFloatHandleMaxCountChange,
            onNetSpeedRefreshChange = onNetSpeedRefreshChange,
            onNotificationIconStyleChange = onNotificationIconStyleChange,
            onAodIconStyleChange = onAodIconStyleChange,
            onHideLockIconChange = onHideLockIconChange,
            onHideKeyguardStatusBarChange = onHideKeyguardStatusBarChange,
            onHiddenStatusIconsChange = onHiddenStatusIconsChange,
            onLongPressMuteChange = onLongPressMuteChange,
            onPredictiveBackModeChange = onPredictiveBackModeChange,
            onPredictiveBackSwipeDistanceDpChange = onPredictiveBackSwipeDistanceDpChange,
            onPredictiveBackTiltChange = onPredictiveBackTiltChange,
            onPredictiveBackDesktopChange = onPredictiveBackDesktopChange,
            onZoomExcludedChange = onZoomExcludedChange,
            onPanelHiddenChange = onPanelHiddenChange,
            onPanelDataSourceChange = onPanelDataSourceChange,
            onDesktopSwipePanelChange = onDesktopSwipePanelChange,
            onRadialInteractionEnabledChange = onRadialInteractionEnabledChange,
            onZoomInteractionEnabledChange = onZoomInteractionEnabledChange,
            onRadialKeepOpenChange = onRadialKeepOpenChange,
            onRadialHideMoreChange = onRadialHideMoreChange,
            onSecondaryGroupSideChange = onSecondaryGroupSideChange,
            onRadialShimmerEnabledChange = onRadialShimmerEnabledChange,
            onRadialShimmerChange = onRadialShimmerChange,
            onRadialRadiusPercentChange = onRadialRadiusPercentChange,
            onRequestScopes = onRequestScopes,
            onPinnedTargetsChange = onPinnedTargetsChange,
            onBlacklistChange = onBlacklistChange,
            onBubbleSettingsChange = onBubbleSettingsChange,
            onStatusScrollEnabledChange = onStatusScrollEnabledChange,
            onStatusScrollRoundsChange = onStatusScrollRoundsChange,
            onStatusScrollSpeedChange = onStatusScrollSpeedChange,
            onStatusScrollExcludedChange = onStatusScrollExcludedChange,
            onAutoDockPackagesChange = onAutoDockPackagesChange,
            onZoomLandscapeSideChange = onZoomLandscapeSideChange,
            onCheckUpdate = onCheckUpdate,
            onDismissUpdate = onDismissUpdate,
        )
    }

/**
 * 路由到页面的分发：每条路由只在这里登记一次，页面内容在各路由的页面函数（FreeNavRoutePages.kt）中装配。
 *
 * 分支不设 else：新增路由而未在此登记时编译不通过，不会出现没有内容的页面。
 */
@Composable
internal fun FreeNavRouteContent(
    route: AppRoute,
    params: FreeNavRouteContentParams,
    entries: FreeNavEntries,
) {
    when (route) {
        AppRoute.Settings -> SettingsRoutePage(params, entries)
        AppRoute.About -> AboutRoutePage(params, entries)
        AppRoute.Licenses ->
        LicensesScreen(onBack = entries.popBackStack)
        AppRoute.Changelog ->
        ChangelogScreen(onBack = entries.popBackStack)
        AppRoute.RadialSettings -> RadialSettingsRoutePage(params, entries)
        AppRoute.ZoomGesture -> ZoomGestureRoutePage(params, entries)
        AppRoute.Notifications -> NotificationsRoutePage(params, entries)
        AppRoute.SystemEnhance -> SystemEnhanceRoutePage(params, entries)
        AppRoute.RadialEffect -> RadialEffectRoutePage(params, entries)
        AppRoute.RadialShimmer -> RadialShimmerRoutePage(params, entries)
        AppRoute.RadialSize -> RadialSizeRoutePage(params, entries)
        AppRoute.ZoomOptions -> ZoomOptionsRoutePage(params, entries)
        AppRoute.ZoomLaunchScenes -> ZoomLaunchScenesRoutePage(params, entries)
        AppRoute.ZoomSceneExcluded -> ZoomSceneExcludedRoutePage(params, entries)
        AppRoute.PanelHidden -> PanelHiddenRoutePage(params, entries)
        AppRoute.PanelHiddenPicker -> PanelHiddenPickerRoutePage(params, entries)
        AppRoute.StatusScrollFilter -> StatusScrollFilterRoutePage(params, entries)
        AppRoute.StatusScrollFilterPicker -> StatusScrollFilterPickerRoutePage(params, entries)
        AppRoute.AutoDock -> AutoDockRoutePage(params, entries)
        AppRoute.AutoDockPicker -> AutoDockPickerRoutePage(params, entries)
        AppRoute.DragUnlock -> DragUnlockRoutePage(params, entries)
        AppRoute.DragUnlockPicker -> DragUnlockPickerRoutePage(params, entries)
        AppRoute.ZoomExcluded -> ZoomExcludedRoutePage(params, entries)
        AppRoute.ZoomExcludedPicker -> ZoomExcludedPickerRoutePage(params, entries)
        AppRoute.Blacklist -> BlacklistRoutePage(params, entries)
        AppRoute.BlacklistPicker -> BlacklistPickerRoutePage(params, entries)
        AppRoute.PinnedApps -> PinnedAppsRoutePage(params, entries)
    }
}