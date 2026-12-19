package io.github.hoerire.free.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import io.github.hoerire.free.ui.shell.FreeTab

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
