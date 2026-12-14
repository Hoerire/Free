package io.github.hoerire.free.ui

import androidx.activity.compose.BackHandler
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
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
import io.github.hoerire.free.ui.shell.FreeTab
import io.github.hoerire.free.ui.shell.FreeTabBar
import io.github.hoerire.free.ui.shell.FreeTabBarVisibility
import io.github.hoerire.free.ui.shell.FreeTabContent
import io.github.hoerire.free.ui.shell.LocalFreeTabBarVisibility
import io.github.hoerire.free.ui.shell.rememberFreeRouteStack
import io.github.hoerire.free.update.UpdateState
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf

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

    /** 轻量打开的场景排除列表：指定场景下不改写这些应用。 */
    object ZoomSceneExcluded : AppRoute { override val key = "zoom_scene_excluded" }

    object PanelHidden : AppRoute { override val key = "panel_hidden" }
    object PanelHiddenPicker : AppRoute { override val key = "panel_hidden_picker" }

    /** 滚动通知的过滤列表：表内应用的通知不进状态栏滚动。 */
    object StatusScrollFilter : AppRoute { override val key = "status_scroll_filter" }
    object StatusScrollFilterPicker : AppRoute { override val key = "status_scroll_filter_picker" }

    /** 自动贴边：名单里的应用回到桌面时自动收成贴边浮标。 */
    object AutoDock : AppRoute { override val key = "auto_dock" }
    object AutoDockPicker : AppRoute { override val key = "auto_dock_picker" }

    /** 内容拖拽：名单里的应用补通用拖拽白名单。 */
    object DragUnlock : AppRoute { override val key = "drag_unlock" }
    object DragUnlockPicker : AppRoute { override val key = "drag_unlock_picker" }

    object ZoomExcluded : AppRoute { override val key = "zoom_excluded" }

    object ZoomExcludedPicker : AppRoute { override val key = "zoom_excluded_picker" }

    object RadialSettings : AppRoute { override val key = "radial_settings" }

    /** 选中光圈进去的流光参数页。 */
    object RadialShimmer : AppRoute { override val key = "radial_shimmer" }

    /** 外观参数页：命中范围 / 图标大小 / 菜单大小 / 背景遮罩。 */
    object RadialSize : AppRoute { override val key = "radial_size" }

    /** 选中特效二级页：光圈 / 流光 / 选中放大，流光参数再往里一层。 */
    object RadialEffect : AppRoute { override val key = "radial_effect" }

    /** 手势交互二级页：快速上滑 / 长按静音 / 关闭方式。 */
    object ZoomGesture : AppRoute { override val key = "zoom_gesture" }

    /** 系统相关二级页：横条沉浸 / 内容拖拽 / 手势相关 / 更多过滤 / 贴边浮标。 */
    object SystemEnhance : AppRoute { override val key = "system_enhance" }

    /** 灵动通知：气泡通知与滚动通知两个入口（滚动通知还带一层二级页）。 */
    object Notifications : AppRoute { override val key = "notifications" }

    object About : AppRoute { override val key = "about" }

    /** 关于页里的「开源许可」：展示随 APK 分发的许可文本。 */
    object Licenses : AppRoute { override val key = "licenses" }
}

/**
 * 底部四标签外壳：每个标签一条独立返回栈，内容仍由 [PageStackHost] 渲染。
 *
 * 标签栈底是标签根页（控制 / 增强 / 通知 / 关于），根页永远不弹出；返回键只弹当前
 * 标签栈里的二级页，弹到底交给系统处理。切标签只换显示，四条栈原样保留。
 *
 * **不要换回第三方导航组件。** 这类组件的过场会为每条 entry 挂一层全屏
 * `pointerInput` 输入阻断，条件是
 * `blockInputDuringTransition && !isSettled && targetScene != transition.targetState`，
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
    // 五个一级标签各一条返回栈：栈底是标签根页，根页永不弹出。
    // 每条栈独立保存（按类名），旋转/进程重建后逐条恢复，互不影响。
    val homeStack = rememberFreeRouteStack(FreeTab.Home.root)
    val gestureStack = rememberFreeRouteStack(FreeTab.Gesture.root)
    val zoomStack = rememberFreeRouteStack(FreeTab.Zoom.root)
    val enhanceStack = rememberFreeRouteStack(FreeTab.Enhance.root)
    val notificationsStack = rememberFreeRouteStack(FreeTab.Notifications.root)

    // 当前标签存序号：枚举本身也能进 Bundle，但序号不依赖序列化细节，恢复更稳。
    var tabIndex by rememberSaveable { mutableIntStateOf(0) }
    val tab = FreeTab.of(tabIndex)
    // 每条标签各自持有栈与转场：pager 会同时组合相邻页，必须按页取自己那一份。
    val stacks = listOf(homeStack, gestureStack, zoomStack, notificationsStack, enhanceStack)
    val transitions =
        listOf(
            remember { RouteTransitionState(FreeTab.Home.root) },
            remember { RouteTransitionState(FreeTab.Gesture.root) },
            remember { RouteTransitionState(FreeTab.Zoom.root) },
            remember { RouteTransitionState(FreeTab.Notifications.root) },
            remember { RouteTransitionState(FreeTab.Enhance.root) },
        )
    val stack = stacks[tabIndex]
    val transition = transitions[tabIndex]

    val pushRoute: (AppRoute) -> Unit =
        remember(tab, transition) {
            { target ->
                if (stack.lastOrNull() != target) {
                    stack.add(target)
                    transition.switchTo(target, forward = true)
                }
            }
        }

    val popBackStack: () -> Unit =
        remember(tab, transition) {
            {
                if (stack.size > 1) {
                    stack.removeLastOrNull()
                    transition.switchTo(stack.lastOrNull() ?: tab.root, forward = false)
                }
            }
        }

    // 切标签只换显示：任何一条栈都不动，也不清栈。
    val pagerState = rememberPagerState(initialPage = tabIndex) { FreeTab.entries.size }
    // 标签访问历史：只有用户主动切标签才入栈；返回是出栈。
    // 若把“返回导致的切页”也入栈，就会在两个标签之间来回乒乓，永远回不到首页。
    val tabHistory = remember { mutableStateListOf<Int>() }
    val pushTabHistory: (Int) -> Unit =
        remember(tabHistory) {
            { from ->
                if (tabHistory.size >= 8) tabHistory.removeAt(0)
                tabHistory.add(from)
            }
        }
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.settledPage }.collect { page ->
            // 点击切页与返回已经在切换那一刻写过 tabIndex；这里只剩「手指滑页」这一种。
            if (page != tabIndex) {
                pushTabHistory(tabIndex)
                tabIndex = page
            }
        }
    }
    val pagerScope = rememberCoroutineScope()
    // 当前标签的最新值：切换用的 lambda 是 remember 住的，直接捕获 tabIndex 会一直读到旧值。
    val currentTabIndex by rememberUpdatedState(tabIndex)
    // 切标签：**先**把 tabIndex 写成目标页（底栏配色、页面状态立刻跟上），再让 pager 播动画。
    // 之前只在 settledPage 回写，选中色要等整段翻页动画跑完才变，看起来像“更新很慢”。
    // recordHistory=false 是返回键路径：那条路自己出栈，不该再记一笔。
    val switchTab: (FreeTab, Boolean) -> Unit =
        remember(pagerScope, pagerState, pushTabHistory) {
            { target, recordHistory ->
                val from = currentTabIndex
                if (target.ordinal != from) {
                    if (recordHistory) pushTabHistory(from)
                    tabIndex = target.ordinal
                    pagerScope.launch { pagerState.animateScrollToPage(target.ordinal) }
                }
            }
        }
    // 点底栏滚到对应页；滑动切页由 pager 自己处理，settledPage 回写 tabIndex。
    val selectTab: (FreeTab) -> Unit = remember(switchTab) { { target -> switchTab(target, true) } }

    // 控制页的这三个入口指向一级标签：点击等同切标签；压进标签栈会与标签根页重复。
    val navigateToSystemEnhance: () -> Unit = remember(selectTab) { { selectTab(FreeTab.Enhance) } }
    val navigateToNotifications: () -> Unit = remember(selectTab) { { selectTab(FreeTab.Notifications) } }
    // 「关于」是首页的二级页：压首页栈，返回即回首页。
    val navigateToAbout: () -> Unit = remember(pushRoute) { { pushRoute(AppRoute.About) } }
    // 「开源许可」压在关于页之上：返回回到关于，再返回回首页。
    val navigateToLicenses: () -> Unit = remember(pushRoute) { { pushRoute(AppRoute.Licenses) } }
    // 标签根页没有上级：页面自带的返回箭头指向「首页」；系统返回键在栈底交给系统处理。
    // 只改 onBack 的落点，各页面的签名与回调参数保持不变。
    val backToHomeTab: () -> Unit = remember(selectTab) { { selectTab(FreeTab.Home) } }

    // 二级页压在**当前标签**的栈上，由来源页面决定它属于哪个标签。
    val navigateToPinnedApps: () -> Unit = remember(pushRoute) { { pushRoute(AppRoute.PinnedApps) } }
    val navigateToBlacklist: () -> Unit = remember(pushRoute) { { pushRoute(AppRoute.Blacklist) } }
    val navigateToBlacklistPicker: () -> Unit =
        remember(pushRoute) { { pushRoute(AppRoute.BlacklistPicker) } }
    // 手势是一级标签：从别处点进来等同切标签，压栈会与标签根页重复。
    val navigateToRadialSettings: () -> Unit =
        remember(selectTab) { { selectTab(FreeTab.Gesture) } }
    val navigateToRadialShimmer: () -> Unit =
        remember(pushRoute) { { pushRoute(AppRoute.RadialShimmer) } }
    val navigateToRadialSize: () -> Unit =
        remember(pushRoute) { { pushRoute(AppRoute.RadialSize) } }
    val navigateToRadialEffect: () -> Unit =
        remember(pushRoute) { { pushRoute(AppRoute.RadialEffect) } }
    val navigateToGesture: () -> Unit = remember(pushRoute) { { pushRoute(AppRoute.ZoomGesture) } }
    // 小窗是一级标签：从首页点进来等同切标签，压栈会与标签根页重复。
    val navigateToZoomOptions: () -> Unit = remember(selectTab) { { selectTab(FreeTab.Zoom) } }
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

    val route = stack.lastOrNull() ?: tab.root
    // 设置页可能以浮窗形式显示，此时生命周期不一定是 RESUMED：状态直接跟随组合收集，
    // 避免界面永远停在初始值。
    val state = stateFlow.collectAsState().value
    val apps = appsFlow.collectAsState().value
    val appsLoading = appsLoadingFlow.collectAsState().value
    val sidebarCatalog = sidebarCatalogFlow.collectAsState().value
    val clones = clonesFlow.collectAsState().value
    val update = updateFlow.collectAsState().value

    LaunchedEffect(tab, route, stack.size) {
        if (android.util.Log.isLoggable("Free", android.util.Log.INFO)) {
            android.util.Log.i(
                "Free",
                "APP_ROUTE_" + route.key + "_tab" + tab.name + "_size" + stack.size,
            )
        }
    }

    // 系统返回键（标签级）：只在栈底生效——退回上一个标签；停在首页则交给系统退出。
    // 二级页的返回由每一页自己的 BackHandler 接管（注册更晚，优先级更高）。
    BackHandler(enabled = stack.size <= 1 && (tab != FreeTab.Home || tabHistory.isNotEmpty())) {
        val target =
            tabHistory.removeLastOrNull()
                ?: FreeTab.Home.ordinal
        switchTab(FreeTab.entries[target], false)
    }

    // 滚动收起：列表往上滚时把悬浮底栏收起来，避免它盖住正在看的那一段内容；
    // 往回滚或回到列表顶部时再出现。换标签、换页后一律恢复显示，
    // 新页面不继承上一页的滚动状态。
    val tabBarVisibility = remember { FreeTabBarVisibility() }
    LaunchedEffect(tab, route) { tabBarVisibility.show() }

    // 底栏是浮层：内容铺满整屏从它下面穿过，页面自己留出底部空白避免最后一行被盖住。
    CompositionLocalProvider(LocalFreeTabBarVisibility provides tabBarVisibility) {
        Box(modifier = Modifier.fillMaxSize()) {
            HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxSize(),
            ) { page ->
                val pageTab = FreeTab.entries[page]
                // 每个标签各自处理“弹二级页”：条件与它自己的栈绑定，不会误判到别的标签。
                val pageStack = stacks[page]
                val pageTransition = transitions[page]
                BackHandler(enabled = page == pagerState.currentPage && pageStack.size > 1) {
                    pageStack.removeLastOrNull()
                    pageTransition.switchTo(
                        pageStack.lastOrNull() ?: pageTab.root,
                        forward = false,
                    )
                }
                FreeTabContent(tab = pageTab, modifier = Modifier.fillMaxSize()) {
                PageStackHost(
                    stack = stacks[page],
                    state = transitions[page],
                    modifier = Modifier.fillMaxSize(),
                    // 每一页常驻组合，按路由类名区分状态；返回时上级页的滚动位置天然保留。
                    stateKey = { keyedRoute -> keyedRoute.key },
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
                                onNavigateToLicenses = navigateToLicenses,
                            )
                        AppRoute.Licenses ->
                            LicensesScreen(onBack = popBackStack)
                        AppRoute.RadialSettings ->
                            RadialSettingsScreen(
                                state = state,
                                onBack = backToHomeTab,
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
                                onBack = backToHomeTab,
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
                                onBack = backToHomeTab,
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
                                onRadialShimmerChange = onRadialShimmerChange,
                                onNavigateToRadialShimmer = navigateToRadialShimmer,
                            )
                        AppRoute.RadialShimmer ->
                            RadialShimmerScreen(
                                state = state,
                                onBack = popBackStack,
                                onRadialShimmerEnabledChange = onRadialShimmerEnabledChange,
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
                                onNavigateToRadialEffect = navigateToRadialEffect,
                            )
                        AppRoute.ZoomOptions ->
                            ZoomOptionsScreen(
                                state = state,
                                onBack = backToHomeTab,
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
            }
            // 底栏只在标签根页出现：二级页占满整屏，回到标签根页再放出来。
            AnimatedVisibility(
                visible =
                    stack.size == 1 &&
                        !tabBarVisibility.hidden &&
                        !tabBarVisibility.immersive,
                enter = fadeIn() + slideInVertically { it },
                exit = fadeOut() + slideOutVertically { it },
                modifier = Modifier.align(Alignment.BottomCenter),
            ) {
                FreeTabBar(selected = tab, onSelect = selectTab)
            }
        }
    }
}
