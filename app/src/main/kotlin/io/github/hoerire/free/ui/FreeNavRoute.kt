package io.github.hoerire.free.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import io.github.hoerire.free.ui.shell.FreeTab

/**
 * 应用内的页面路由标识。
 *
 * 每个路由带一个稳定的 [key]：返回栈保存和页面状态都用它，不依赖类名——
 * R8 会把结构相同的路由类合并成同一个类，`javaClass` 不再唯一。
 */
internal sealed interface AppRoute {
    /** 稳定标识：新增路由时必须唯一；改动会导致进程重建时旧的返回栈失效。 */
    val key: String

    object Settings : AppRoute { override val key = "settings" }

    object PinnedApps : AppRoute { override val key = "pinned_apps" }

    object Blacklist : AppRoute { override val key = "blacklist" }

    object BlacklistPicker : AppRoute { override val key = "blacklist_picker" }

    object ZoomOptions : AppRoute { override val key = "zoom_options" }

    object ZoomLaunchScenes : AppRoute { override val key = "zoom_launch_scenes" }

    /** 「灵动小窗」的排除列表：指定场景下这些应用保持系统原有打开方式，不被改写。 */
    object ZoomSceneExcluded : AppRoute { override val key = "zoom_scene_excluded" }

    object PanelHidden : AppRoute { override val key = "panel_hidden" }
    object PanelHiddenPicker : AppRoute { override val key = "panel_hidden_picker" }

    /** 滚动通知的「过滤列表」：名单内应用的通知不进滚动通知。 */
    object StatusScrollFilter : AppRoute { override val key = "status_scroll_filter" }
    object StatusScrollFilterPicker : AppRoute { override val key = "status_scroll_filter_picker" }

    /** 「自动贴边」名单：名单内的应用回到后台时自动收成贴边浮标。 */
    object AutoDock : AppRoute { override val key = "auto_dock" }
    object AutoDockPicker : AppRoute { override val key = "auto_dock_picker" }

    /** 「内容拖拽」名单：名单里的应用补通用拖拽白名单。 */
    object DragUnlock : AppRoute { override val key = "drag_unlock" }
    object DragUnlockPicker : AppRoute { override val key = "drag_unlock_picker" }

    object ZoomExcluded : AppRoute { override val key = "zoom_excluded" }

    object ZoomExcludedPicker : AppRoute { override val key = "zoom_excluded_picker" }

    object RadialSettings : AppRoute { override val key = "radial_settings" }

    /** 「流光特效」参数页：由「选中特效」页进入。 */
    object RadialShimmer : AppRoute { override val key = "radial_shimmer" }

    /** 「外观细节」页：命中范围 / 图标大小 / 菜单大小 / 背景遮罩。 */
    object RadialSize : AppRoute { override val key = "radial_size" }

    /** 「选中特效」二级页：光圈 / 流光特效 / 选中放大，流光特效的参数页再往里一层。 */
    object RadialEffect : AppRoute { override val key = "radial_effect" }

    /** 「手势交互」二级页：快速上滑 / 长按静音 / 关闭方式。 */
    object ZoomGesture : AppRoute { override val key = "zoom_gesture" }

    /** 「系统相关」标签根页：横条沉浸 / 内容拖拽 / 手势相关 / 更多面板 / 贴边浮标。 */
    object SystemEnhance : AppRoute { override val key = "system_enhance" }

    /** 「灵动通知」标签根页：气泡通知与滚动通知两个入口（滚动通知还带一层二级页）。 */
    object Notifications : AppRoute { override val key = "notifications" }

    object About : AppRoute { override val key = "about" }

    /** 关于页里的「开源许可」：展示随 APK 分发的许可文本。 */
    object Licenses : AppRoute { override val key = "licenses" }

    /** 关于页里的「更新记录」：已发布版本的变更。 */
    object Changelog : AppRoute { override val key = "changelog" }

}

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

/**
 * 页面之间的入口：二级页的压栈回调、弹出当前页的回调，以及标签根页返回箭头的落点。
 *
 * 二级页压在**当前标签**的栈上，由来源页面决定它属于哪个标签；
 * 入口不持有栈，只转调导航宿主的压栈回调。
 */
@Stable
internal class FreeNavEntries(
    /** 弹出当前标签栈的栈顶页；栈底的标签根页不弹出。 */
    val popBackStack: () -> Unit,
    /** 标签根页的返回箭头：根页没有上级，落点是「首页」标签。 */
    val backToHomeTab: () -> Unit,
    val navigateToAbout: () -> Unit,
    val navigateToLicenses: () -> Unit,
    val navigateToChangelog: () -> Unit,
    val navigateToPinnedApps: () -> Unit,
    val navigateToBlacklist: () -> Unit,
    val navigateToBlacklistPicker: () -> Unit,
    val navigateToRadialShimmer: () -> Unit,
    val navigateToRadialSize: () -> Unit,
    val navigateToRadialEffect: () -> Unit,
    val navigateToGesture: () -> Unit,
    val navigateToZoomLaunchScenes: () -> Unit,
    val navigateToZoomSceneExcluded: () -> Unit,
    val navigateToZoomExcluded: () -> Unit,
    val navigateToPanelHidden: () -> Unit,
    val navigateToPanelHiddenPicker: () -> Unit,
    val navigateToStatusScrollFilter: () -> Unit,
    val navigateToStatusScrollFilterPicker: () -> Unit,
    val navigateToAutoDock: () -> Unit,
    val navigateToAutoDockPicker: () -> Unit,
    val navigateToDragUnlock: () -> Unit,
    val navigateToDragUnlockPicker: () -> Unit,
    val navigateToZoomExcludedPicker: () -> Unit,
)

/**
 * 在组合期生成全部页面入口。
 *
 * 每个入口按 [pushRoute] 的实例保存：[pushRoute] 随当前标签与转场状态重建，入口随之重建，
 * 因此入口始终压在当前标签的栈上。整个入口组按三个输入 remember 缓存：输入不变时返回同一实例，
 * 页面容器据此跳过路由分发；输入变化时重建，回调保持本次组合的最新值。
 */
@Composable
internal fun rememberFreeNavEntries(
    pushRoute: (AppRoute) -> Unit,
    popBackStack: () -> Unit,
    selectTab: (FreeTab) -> Unit,
): FreeNavEntries {
    // 「关于」是首页的二级页：压首页栈，返回即回首页。
    val navigateToAbout: () -> Unit = remember(pushRoute) { { pushRoute(AppRoute.About) } }
    // 「开源许可」压在关于页之上：返回回到关于，再返回回首页。
    val navigateToLicenses: () -> Unit = remember(pushRoute) { { pushRoute(AppRoute.Licenses) } }
    // 「更新记录」与「开源许可」同级，同样压在关于页之上。
    val navigateToChangelog: () -> Unit = remember(pushRoute) { { pushRoute(AppRoute.Changelog) } }
    // 标签根页没有上级：页面自带的返回箭头指向「首页」标签。
    // 落点只体现在 onBack 这一个回调上，各页面的签名与回调参数保持不变。
    val backToHomeTab: () -> Unit = remember(selectTab) { { selectTab(FreeTab.Home) } }

    // 二级页压在**当前标签**的栈上，由来源页面决定它属于哪个标签。
    val navigateToPinnedApps: () -> Unit = remember(pushRoute) { { pushRoute(AppRoute.PinnedApps) } }
    val navigateToBlacklist: () -> Unit = remember(pushRoute) { { pushRoute(AppRoute.Blacklist) } }
    val navigateToBlacklistPicker: () -> Unit =
        remember(pushRoute) { { pushRoute(AppRoute.BlacklistPicker) } }
    val navigateToRadialShimmer: () -> Unit =
        remember(pushRoute) { { pushRoute(AppRoute.RadialShimmer) } }
    val navigateToRadialSize: () -> Unit =
        remember(pushRoute) { { pushRoute(AppRoute.RadialSize) } }
    val navigateToRadialEffect: () -> Unit =
        remember(pushRoute) { { pushRoute(AppRoute.RadialEffect) } }
    val navigateToGesture: () -> Unit = remember(pushRoute) { { pushRoute(AppRoute.ZoomGesture) } }
    val navigateToZoomLaunchScenes: () -> Unit =
        remember(pushRoute) { { pushRoute(AppRoute.ZoomLaunchScenes) } }
    val navigateToZoomSceneExcluded: () -> Unit =
        remember(pushRoute) { { pushRoute(AppRoute.ZoomSceneExcluded) } }
    val navigateToZoomExcluded: () -> Unit =
        remember(pushRoute) { { pushRoute(AppRoute.ZoomExcluded) } }
    val navigateToPanelHidden: () -> Unit =
        remember(pushRoute) { { pushRoute(AppRoute.PanelHidden) } }
    val navigateToPanelHiddenPicker: () -> Unit =
        remember(pushRoute) { { pushRoute(AppRoute.PanelHiddenPicker) } }
    val navigateToStatusScrollFilter: () -> Unit =
        remember(pushRoute) { { pushRoute(AppRoute.StatusScrollFilter) } }
    val navigateToStatusScrollFilterPicker: () -> Unit =
        remember(pushRoute) { { pushRoute(AppRoute.StatusScrollFilterPicker) } }
    val navigateToAutoDock: () -> Unit = remember(pushRoute) { { pushRoute(AppRoute.AutoDock) } }
    val navigateToAutoDockPicker: () -> Unit =
        remember(pushRoute) { { pushRoute(AppRoute.AutoDockPicker) } }
    val navigateToDragUnlock: () -> Unit =
        remember(pushRoute) { { pushRoute(AppRoute.DragUnlock) } }
    val navigateToDragUnlockPicker: () -> Unit =
        remember(pushRoute) { { pushRoute(AppRoute.DragUnlockPicker) } }
    val navigateToZoomExcludedPicker: () -> Unit =
        remember(pushRoute) { { pushRoute(AppRoute.ZoomExcludedPicker) } }
    return remember(pushRoute, popBackStack, selectTab) {
        FreeNavEntries(
            popBackStack = popBackStack,
            backToHomeTab = backToHomeTab,
            navigateToAbout = navigateToAbout,
            navigateToLicenses = navigateToLicenses,
            navigateToChangelog = navigateToChangelog,
            navigateToPinnedApps = navigateToPinnedApps,
            navigateToBlacklist = navigateToBlacklist,
            navigateToBlacklistPicker = navigateToBlacklistPicker,
            navigateToRadialShimmer = navigateToRadialShimmer,
            navigateToRadialSize = navigateToRadialSize,
            navigateToRadialEffect = navigateToRadialEffect,
            navigateToGesture = navigateToGesture,
            navigateToZoomLaunchScenes = navigateToZoomLaunchScenes,
            navigateToZoomSceneExcluded = navigateToZoomSceneExcluded,
            navigateToZoomExcluded = navigateToZoomExcluded,
            navigateToPanelHidden = navigateToPanelHidden,
            navigateToPanelHiddenPicker = navigateToPanelHiddenPicker,
            navigateToStatusScrollFilter = navigateToStatusScrollFilter,
            navigateToStatusScrollFilterPicker = navigateToStatusScrollFilterPicker,
            navigateToAutoDock = navigateToAutoDock,
            navigateToAutoDockPicker = navigateToAutoDockPicker,
            navigateToDragUnlock = navigateToDragUnlock,
            navigateToDragUnlockPicker = navigateToDragUnlockPicker,
            navigateToZoomExcludedPicker = navigateToZoomExcludedPicker,
        )
    }
}
