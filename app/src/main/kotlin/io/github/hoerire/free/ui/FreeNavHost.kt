package io.github.hoerire.free.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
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
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import io.github.hoerire.free.config.StatusTickerIconMode
import io.github.hoerire.free.apps.SelectableEntry
import io.github.hoerire.free.config.OutsideTapCloseMode
import io.github.hoerire.free.config.PanelDataSource
import io.github.hoerire.free.config.PinnedTarget
import io.github.hoerire.free.config.PredictiveBackMode
import io.github.hoerire.free.config.RadialGroup
import io.github.hoerire.free.config.RadialGroupSide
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
import io.github.hoerire.free.logic.TabSwitchSpec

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
 * 该协程未走到位，退出的那一页就永远留在组合树里，视觉上已经透明（停留在设置页），
 * 但它的阻断层会拦截后续所有点击——表现为「返回后界面卡住、仅有输入事件、路由不变」。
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
    // 通知图标单色（系统相关 → 状态图标）。
    onNotificationIconStyleChange: (StatusTickerIconMode) -> Unit,
    // 息屏显示（系统相关 → 状态图标）：AOD 图标行的显示方式。
    onAodIconStyleChange: (StatusTickerIconMode) -> Unit,
    // 锁定标识（系统相关）：锁屏顶部的锁标识。
    onHideLockIconChange: (Boolean) -> Unit,
    // 隐藏状态（系统相关）：锁屏页面下隐藏整条状态栏。
    onHideKeyguardStatusBarChange: (Boolean) -> Unit,
    // 隐藏图标（系统相关 → 状态图标 → 隐藏图标）。
    onHiddenStatusIconsChange: (BubbleSettingsTransform) -> Unit,
    onLongPressMuteChange: (Boolean) -> Unit,
    onPredictiveBackModeChange: (PredictiveBackMode) -> Unit,
    onPredictiveBackSwipeDistanceDpChange: (Int) -> Unit,
    onPredictiveBackTiltChange: (Boolean) -> Unit,
    onPredictiveBackDesktopChange: (Boolean) -> Unit,
    onZoomExcludedChange: (BubbleSettingsTransform) -> Unit,
    onPanelHiddenChange: (BubbleSettingsTransform) -> Unit,
    onPanelDataSourceChange: (PanelDataSource) -> Unit,
    // 桌面手势（系统相关 → 更多面板）：桌面上下滑打开「更多」面板。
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
    updateFlow: kotlinx.coroutines.flow.StateFlow<UpdateState>,
    onCheckUpdate: () -> Unit,
    onDismissUpdate: (String) -> Unit,
) {
    // 五个一级标签各一条返回栈：栈底是标签根页，根页永不弹出。
    // 每条栈按路由 key 独立保存，旋转/进程重建后逐条恢复，互不影响。
    val homeStack = rememberFreeRouteStack(FreeTab.Home.root)
    val gestureStack = rememberFreeRouteStack(FreeTab.Gesture.root)
    val zoomStack = rememberFreeRouteStack(FreeTab.Zoom.root)
    val enhanceStack = rememberFreeRouteStack(FreeTab.Enhance.root)
    val notificationsStack = rememberFreeRouteStack(FreeTab.Notifications.root)

    // 当前标签存序号：枚举本身也能进 Bundle，但序号不依赖序列化细节，恢复更稳。
    var tabIndex by rememberSaveable { mutableIntStateOf(0) }
    val tab = FreeTab.of(tabIndex)
    // 标签内容的可保存状态（滚动位置等）统一由外壳持有：pager 会把远处页面移出组合，
    // holder 留在外壳里，切回来时才能恢复各标签离开时的滚动位置。
    val tabStates = rememberSaveableStateHolder()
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
    // 若把「返回导致的切页」也入栈，会在两个标签之间反复切换，无法回到首页。
    val tabHistory = remember { mutableStateListOf<Int>() }
    val pushTabHistory: (Int) -> Unit =
        remember(tabHistory) {
            { from ->
                if (tabHistory.size >= 8) tabHistory.removeAt(0)
                tabHistory.add(from)
            }
        }
    // 底栏选中色用的序号，与逻辑标签 tabIndex 分开：
    // 手指在底栏上滑动时跟随「手指所在标签区域」立即变化，不用等 settledPage；
    // 点击底栏 / 返回切页时和 tabIndex 一起提前指向目标页，保持「选中色即时生效」。
    var tabBarIndex by remember { mutableIntStateOf(tabIndex) }
    // 程序化翻页（点击 / 返回 / 底栏区域切换 / 松手落定）的目标页；-1 表示当前没有程序化翻页。
    // 程序化动画跨多页时会经过中间页，这段时间不能被 currentPage 带偏。
    var programmaticScrollTarget by remember { mutableIntStateOf(-1) }
    // 底栏拖动切换的会话状态（代数、驱动协程、拖动中标记、拖动起点标签）。
    val scrubController = remember { TabScrubController() }
    LaunchedEffect(pagerState) {
        launch {
            snapshotFlow { pagerState.currentPage }.collect { page ->
                // 拖动期间选中态由手指区域直接驱动，程序化翻页期间由目标驱动；
                // 其余时候（手指在内容区滑页）currentPage 实时跟选中色。
                if (programmaticScrollTarget == -1 && !scrubController.scrubActive) {
                    tabBarIndex = page
                }
            }
        }
        snapshotFlow { pagerState.settledPage }.collect { page ->
            // 底栏拖动/落定期间由拖动逻辑统一提交一次历史与 tabIndex；
            // 这里跳过，避免将经过的中间页记为多次切页。
            if (scrubController.scrubActive) return@collect
            // 点击切页与返回已经在切换那一刻写过 tabIndex；这里只剩「手指滑页」这一种。
            if (page != tabIndex) {
                pushTabHistory(tabIndex)
                tabIndex = page
            }
            // 落定后底栏选中态与当前页对齐（同时覆盖程序化动画被打断的情况）。
            tabBarIndex = page
        }
    }
    val pagerScope = rememberCoroutineScope()
    // 当前标签的最新值：切换用的 lambda 是 remember 住的，直接捕获 tabIndex 会一直读到旧值。
    val currentTabIndex by rememberUpdatedState(tabIndex)
    // 启动一次唯一的程序化翻页动画：先递增代数并取消旧协程，旧协程的 finally 因代数不匹配
    // 不再回写状态。点击、区域切换、松手落定都走这里，保证同一时间只有一个 pager 动画。
    val launchPagerAnimation: (Int) -> Unit =
        remember(pagerScope, pagerState) {
            { targetIndex ->
                val target = targetIndex.coerceIn(0, FreeTab.entries.lastIndex)
                scrubController.generation += 1
                val generation = scrubController.generation
                scrubController.pagerJob?.cancel()
                programmaticScrollTarget = target
                // 固定时长的缓出动画：单页切换用基础时长，跨多页时按页距延长，最长不超过上限。
                val durationMs =
                    TabSwitchSpec.durationMs(
                        currentPage = pagerState.currentPage,
                        targetPage = target,
                    )
                val job =
                    pagerScope.launch {
                        try {
                            pagerState.animateScrollToPage(
                                page = target,
                                animationSpec =
                                    tween(
                                        durationMillis = durationMs,
                                        easing = FastOutSlowInEasing,
                                    ),
                            )
                        } finally {
                            // 连续点击 / 切换打断时旧协程可能晚一步收尾：
                            // 只有代数与目标都还是本次的，才清理回写。
                            if (
                                scrubController.generation == generation &&
                                    programmaticScrollTarget == target
                            ) {
                                programmaticScrollTarget = -1
                                tabBarIndex = pagerState.currentPage
                            }
                        }
                    }
                scrubController.pagerJob = job
            }
        }
    // 切标签：**先**把 tabIndex 写成目标页（底栏配色、页面状态立刻跟上），再让 pager 播动画。
    // 只在 settledPage 回写的话，选中色需等整段翻页动画结束才变化，表现为「更新很慢」。
    // recordHistory=false 是返回键路径：那条路自己出栈，不该再记一笔。
    val switchTab: (FreeTab, Boolean) -> Unit =
        remember(pagerScope, pagerState, pushTabHistory, launchPagerAnimation) {
            { target, recordHistory ->
                val from = currentTabIndex
                if (target.ordinal != from) {
                    if (recordHistory) pushTabHistory(from)
                    tabIndex = target.ordinal
                    tabBarIndex = target.ordinal
                    // 新的切页会打断正在进行的底栏拖动或上一次切页动画。
                    scrubController.driveJob?.cancel()
                    scrubController.driveJob = null
                    scrubController.progressChannel?.close()
                    scrubController.progressChannel = null
                    scrubController.scrubActive = false
                    scrubController.scrubOrigin = -1
                    launchPagerAnimation(target.ordinal)
                }
            }
        }
    // 点底栏滚到对应页；滑动切页由 pager 自己处理，currentPage 跟选中色、settledPage 回写 tabIndex。
    val selectTab: (FreeTab) -> Unit = remember(switchTab) { { target -> switchTab(target, true) } }
    // 在悬浮底栏上横向拖动：按「手指所在标签区域」绝对映射切换，而不是累积位移滚动 pager。
    // 进入不同区域时立刻更新选中态；页面位置不按区域整页跳，而是由手指 x 映射出的连续
    // 页面进度直接驱动（scrollToPage 分数位置），跟手平滑；松手时再平滑落定到手指最后
    // 所在区域，并按「起点 -> 最终落点」只记一次返回历史。
    // 回调每次重组新建即可：FreeTabBar 内部用 rememberUpdatedState 保证读到最新值。
    val onTabScrubStart: () -> Unit = {
        val origin = tabIndex.coerceIn(0, FreeTab.entries.lastIndex)
        scrubController.generation += 1
        scrubController.pagerJob?.cancel()
        scrubController.pagerJob = null
        // 兜底取消上一次拖动的连续驱动（正常已在松手时停掉）。
        scrubController.driveJob?.cancel()
        scrubController.driveJob = null
        scrubController.progressChannel?.close()
        scrubController.scrubActive = true
        scrubController.scrubOrigin = origin
        // 进入拖动：取消程序化目标，选中态由手指区域直接驱动，并立即与逻辑标签对齐。
        programmaticScrollTarget = -1
        tabBarIndex = origin
        val channel = Channel<Float>(capacity = Channel.CONFLATED)
        scrubController.progressChannel = channel
        scrubController.driveJob = pagerScope.launch {
            for (position in channel) {
                scrollPagerToProgress(pagerState, position)
            }
        }
    }
    // pager 是否还需要朝 target 动一次：已经在朝同一目标动画，或已停在该页且没有位移/惯性时不重复启动。
    val pagerNeedsMoveTo: (Int) -> Boolean = { target ->
        when {
            programmaticScrollTarget == target -> false
            programmaticScrollTarget != -1 -> true
            pagerState.currentPage != target -> true
            pagerState.currentPageOffsetFraction != 0f -> true
            pagerState.isScrollInProgress -> true
            else -> false
        }
    }
    // 手指进入某个标签区域：只有区域序号变化才会调用这里。
    val onTabScrubTarget: (Int) -> Unit = { rawTarget ->
        if (scrubController.scrubActive) {
            val target = rawTarget.coerceIn(0, FreeTab.entries.lastIndex)
            // 底栏选中色与页面状态仍按手指所在区域立刻切换；页面位置交给连续进度驱动，
            // 这里不再启动整页动画，避免每跨一个区域就重播一次缓动过场。
            if (target != tabIndex) {
                tabIndex = target
            }
            tabBarIndex = target
        }
    }
    // 手指在底栏上连续移动时上报页面进度（0..last 的小数）：直接驱动 pager 的分数位置。
    val onTabScrubProgress: (Float) -> Unit = { rawPosition ->
        if (scrubController.scrubActive) {
            val last = FreeTab.entries.lastIndex.toFloat()
            scrubController.progressChannel?.trySend(rawPosition.coerceIn(0f, last))
        }
    }
    // 松手 / 手势取消：最终选中态停在手指最后所在的区域；历史只在这里记一次。
    val onTabScrubEnd: (Int) -> Unit = { rawTarget ->
        if (scrubController.scrubActive) {
            val target = rawTarget.coerceIn(0, FreeTab.entries.lastIndex)
            // 先停掉拖动期的连续驱动，再由唯一一次落定动画从当前分数位置平滑收尾。
            scrubController.driveJob?.cancel()
            scrubController.driveJob = null
            scrubController.progressChannel?.close()
            scrubController.progressChannel = null
            val current = tabIndex
            if (target != current) {
                tabIndex = target
                tabBarIndex = target
                launchPagerAnimation(target)
            } else if (pagerNeedsMoveTo(target)) {
                tabBarIndex = target
                launchPagerAnimation(target)
            }
            val origin = scrubController.scrubOrigin
            scrubController.scrubOrigin = -1
            // 与点击切标签一致：只在最终落点不同于起点时入栈一次，中间经过的标签不记历史。
            if (origin >= 0 && target != origin) pushTabHistory(origin)
            tabIndex = target
            tabBarIndex = target
            scrubController.scrubActive = false
        }
    }

    // 「关于」是首页的二级页：压首页栈，返回即回首页。
    val navigateToAbout: () -> Unit = remember(pushRoute) { { pushRoute(AppRoute.About) } }
    // 「开源许可」压在关于页之上：返回回到关于，再返回回首页。
    val navigateToLicenses: () -> Unit = remember(pushRoute) { { pushRoute(AppRoute.Licenses) } }
    // 「更新记录」与「开源许可」同级，同样压在关于页之上。
    val navigateToChangelog: () -> Unit = remember(pushRoute) { { pushRoute(AppRoute.Changelog) } }
    // 标签根页没有上级：页面自带的返回箭头指向「首页」；系统返回键在栈底交给系统处理。
    // 只改 onBack 的落点，各页面的签名与回调参数保持不变。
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

    val route = stack.lastOrNull() ?: tab.root
    // 设置页可能以小窗形式显示，此时生命周期不一定是 RESUMED：状态直接跟随组合收集，
    // 避免界面永远停在初始值。
    val state = stateFlow.collectAsState().value
    // 诊断开关的独立门禁：仓库只在框架服务可用且必需作用域齐全时接受该开关的写入
    // （见 diagnosticModeUnlock / canChangeSettings）；缺任一条件时置灰，避免点击被静默丢弃。
    val verboseLogEditable =
        state.systemSupported &&
            state.serviceAvailable &&
            state.missingScopes.isEmpty() &&
            !state.isRequestingScope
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

    // 滚动收起：列表向上滚动时收起悬浮底栏，避免遮挡当前阅读内容；
    // 往回滚或回到列表顶部时再出现。换标签、换页后一律恢复显示，
    // 新页面不继承上一页的滚动状态。
    val tabBarVisibility = remember { FreeTabBarVisibility() }
    LaunchedEffect(tab, route) { tabBarVisibility.show() }

    // 底栏是浮层：内容铺满整屏并从其下方穿过，页面自行留出底部空白，避免最后一行被遮挡。
    CompositionLocalProvider(LocalFreeTabBarVisibility provides tabBarVisibility) {
        Box(modifier = Modifier.fillMaxSize()) {
            HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxSize(),
                // 预组合左右相邻页：开始拖动/点击时邻页已经布局好，不会在手指下才临时组合出空白帧。
                beyondViewportPageCount = 1,
            ) { page ->
                val pageTab = FreeTab.entries[page]
                // 每个标签各自处理「弹二级页」：条件与它自己的栈绑定，不会误判到别的标签。
                val pageStack = stacks[page]
                val pageTransition = transitions[page]
                BackHandler(enabled = page == pagerState.currentPage && pageStack.size > 1) {
                    pageStack.removeLastOrNull()
                    pageTransition.switchTo(
                        pageStack.lastOrNull() ?: pageTab.root,
                        forward = false,
                    )
                }
                // 标签过渡只交给 pager 做横向滑动，不给页面叠加缩放/透明度。
                // 对每页做 0.96 缩小与 0.80 淡出会让相邻两页各自的边缘向中心收缩，
                // 拖动时在页间露出一条透出窗口底色的竖缝/灰线；纯位移时两页边缘始终贴合，
                // 手指跟手、无空白帧，也不需要额外的绘制层。
                val pageTransitionModifier = Modifier.fillMaxSize()
                FreeTabContent(tab = pageTab, states = tabStates, modifier = pageTransitionModifier) {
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
                                onRequestScopes = onRequestScopes,
                                onNavigateToBlacklist = navigateToBlacklist,
                                onNavigateToAbout = navigateToAbout,
                            )
                        AppRoute.About ->
                            AboutScreen(
                                update = update,
                                verboseLogEnabled = state.settings.verboseLogEnabled,
                                optionsEnabled = state.systemSupported,
                                verboseLogEditable = verboseLogEditable,
                                onBack = popBackStack,
                                onVerboseLogChange = onVerboseLogChange,
                                onCheckUpdate = onCheckUpdate,
                                onDismissUpdate = onDismissUpdate,
                                onNavigateToLicenses = navigateToLicenses,
                                onNavigateToChangelog = navigateToChangelog,
                            )
                        AppRoute.Licenses ->
                            LicensesScreen(onBack = popBackStack)
                        AppRoute.Changelog ->
                            ChangelogScreen(onBack = popBackStack)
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
                                onPredictiveBackModeChange = onPredictiveBackModeChange,
                                onPredictiveBackSwipeDistanceDpChange = onPredictiveBackSwipeDistanceDpChange,
                                onPredictiveBackTiltChange = onPredictiveBackTiltChange,
                                onPredictiveBackDesktopChange = onPredictiveBackDesktopChange,
                                onNavigateToPanelHidden = navigateToPanelHidden,
                                onPanelDataSourceChange = onPanelDataSourceChange,
                                onDesktopSwipePanelChange = onDesktopSwipePanelChange,
                                // 贴边浮标整组属于本页（不在「灵动小窗」页），回调与路由一并接续。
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
                                onRefreshClones = onRefreshClones,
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
                FreeTabBar(
                    selected = FreeTab.of(tabBarIndex),
                    onSelect = selectTab,
                    onScrubStart = onTabScrubStart,
                    onScrubTarget = onTabScrubTarget,
                    onScrubProgress = onTabScrubProgress,
                    onScrubEnd = onTabScrubEnd,
                )
            }
        }
    }
}
