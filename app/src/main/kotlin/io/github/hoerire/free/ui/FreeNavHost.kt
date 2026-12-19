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
import io.github.hoerire.free.ui.shell.FreeTabBarVisibility
import io.github.hoerire.free.ui.shell.FreeTabContent
import io.github.hoerire.free.ui.shell.LocalFreeTabBarVisibility
import io.github.hoerire.free.ui.shell.rememberFreeRouteStack
import io.github.hoerire.free.update.UpdateState
import androidx.compose.runtime.mutableStateListOf
import io.github.hoerire.free.logic.TabSwitchSpec
import androidx.compose.animation.core.Animatable
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.zIndex
import androidx.compose.runtime.mutableStateOf
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import io.github.hoerire.free.ui.shell.FreeTabBar
import androidx.compose.foundation.pager.PagerState
import kotlinx.coroutines.Job
import io.github.hoerire.free.logic.TabScrubRules

/**
 * 底部五个标签的外壳（首页、底角、小窗、通知、系统）：每个标签一条独立返回栈，内容仍由 [PageStackHost] 渲染。
 *
 * 标签栈底是标签根页，根页永远不弹出；返回键只弹当前标签栈里的二级页。栈在根页时返回键退回上一个访问过的
 * 标签，停在首页且没有标签历史时交给系统处理。切标签只换显示，五条栈原样保留。
 *
 * 不使用第三方导航组件：这类组件的过场会为每条 entry 挂一层全屏
 * `pointerInput` 输入阻断，条件是
 * `blockInputDuringTransition && !isSettled && targetScene != transition.targetState`，
 * 而 settled 由内部 `SeekableTransitionState` 的 animateTo 协程推动。从二级页返回时
 * 该协程未走到位，退出的那一页就永远留在组合树里，视觉上已经透明（画面停留在上级页），
 * 但它的阻断层会拦截后续所有点击——表现为「返回后界面卡住、仅有输入事件、路由不变」。
 * 按路由直接切页、转场交给 [PageStackHost] 用 graphicsLayer 实现，则没有可拖动的转场状态机、
 * 没有残留组合、没有输入阻断，也不逐帧重排页面。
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
    // 桌面手势（系统相关 → 手势相关）：桌面上下滑打开「更多」面板。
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
    // 每条栈按根路由 key 显式保存（不随调用位置变化），旋转/进程重建后逐条恢复，互不影响。
    val homeStack = rememberFreeRouteStack(FreeTab.Home.root)
    val gestureStack = rememberFreeRouteStack(FreeTab.Gesture.root)
    val zoomStack = rememberFreeRouteStack(FreeTab.Zoom.root)
    val enhanceStack = rememberFreeRouteStack(FreeTab.Enhance.root)
    val notificationsStack = rememberFreeRouteStack(FreeTab.Notifications.root)

    // 当前标签存序号：枚举本身也能进 Bundle，但序号不依赖序列化细节，恢复更稳。
    // 显式保存键不随源码位置变化，界面文件拆分或宿主改写后当前标签仍能恢复；
    // 带下划线前缀，不与自动生成的位置键（三十六进制）重名，且在本保存域内唯一。
    var tabIndex by rememberSaveable(key = "nav_tab_index") { mutableIntStateOf(0) }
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

    val entries =
        rememberFreeNavEntries(
            pushRoute = pushRoute,
            popBackStack = popBackStack,
            selectTab = selectTab,
        )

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
    // 各路由页面共用的数据与回调：按全部字段 remember 缓存，内容不变时保持同一实例，页面容器据此跳过分发；
    // 任一字段（包括回调）变化都会重建，页面读到的始终是本次组合的最新值，不会捕获旧回调。
    val routeContent =
        rememberFreeNavRouteContentParams(
            state = state,
            update = update,
            activeRoute = route,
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
                    // 每一页常驻组合，按路由 key 区分状态；返回时上级页的滚动位置天然保留。
                    stateKey = { keyedRoute -> keyedRoute.key },
                ) { pageRoute ->
                    FreeNavRouteContent(
                        route = pageRoute,
                        params = routeContent,
                        entries = entries,
                    )
                }
            }
            }
            FreeNavTabBarOverlay(
                visible =
                    stack.size == 1 &&
                        !tabBarVisibility.hidden &&
                        !tabBarVisibility.immersive,
                selected = FreeTab.of(tabBarIndex),
                onSelect = selectTab,
                onScrubStart = onTabScrubStart,
                onScrubTarget = onTabScrubTarget,
                onScrubProgress = onTabScrubProgress,
                onScrubEnd = onTabScrubEnd,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
    }
}

/**
 * 页面栈的渲染与转场，一处实现、顶层路由与二级页共用。
 *
 * 关键点：**栈里的每一页都常驻组合**，只做压栈/弹栈，不销毁页面。
 * 滚动位置、列表状态这些随组合存活，返回时不需要「保存/恢复」，
 * 也就不存在恢复失败导致的「回到顶部」；动画期间上级页早已渲染好，直接露出来。
 *
 * 动画只动两页：
 * - 推入：新页从右侧滑入，被覆盖的那一页按 [PageTransitionSpec.PARALLAX_RATIO] 轻微左移；
 * - 返回：被弹出的页向右滑出，上级页原地不动。
 */
@Composable
internal fun <T> PageStackHost(
    stack: List<T>,
    state: RouteTransitionState<T>,
    modifier: Modifier = Modifier,
    stateKey: (T) -> Any,
    content: @Composable (T) -> Unit,
) {
    val pageStates = rememberSaveableStateHolder()
    // key 用 generation：切页当帧就换成从 0 起步的新 Animatable，
    // 不会出现「先画在终点、下一帧又跳回起点」的闪动。
    val progress =
        remember(state.generation) {
            Animatable(if (state.leaving == null) 1f else 0f)
        }
    LaunchedEffect(state.generation) {
        if (state.leaving != null) {
            progress.animateTo(1f, tween(PageTransitionSpec.SLIDE_MS))
            state.leaving = null
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        stack.forEachIndexed { index, page ->
            val top = index == stack.lastIndex
            // 推入时，退场的是栈内上一页：直接令其轻微左移即可，无需另行绘制一层。
            val leavingInPlace = state.leaving != null && page == state.leaving && !top
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .zIndex(index.toFloat())
                        .graphicsLayer {
                            val p = progress.value
                            translationX =
                                when {
                                    top && state.forward -> size.width * (1f - p)
                                    leavingInPlace && state.forward ->
                                        -size.width * PageTransitionSpec.PARALLAX_RATIO * p
                                    else -> 0f
                                }
                        },
            ) {
                pageStates.SaveableStateProvider(stateKey(page)) { content(page) }
            }
        }
        // 返回时，被弹出栈的页已经不在 stack 里：单独渲染在最上层做退场动画。
        state.leaving?.takeIf { leaving -> !stack.contains(leaving) }?.let { leaving ->
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .zIndex(stack.size + 1f)
                        .graphicsLayer {
                            translationX = size.width * progress.value
                        },
            ) {
                pageStates.SaveableStateProvider(stateKey(leaving)) { content(leaving) }
            }
        }
    }
}

/**
 * 页面转场的统一参数。
 *
 * 所有页面（顶层路由与二级页）都读这一份：调整转场只需改这里，无需逐页修改。
 */
internal object PageTransitionSpec {
    /** 滑动转场时长（毫秒）。纯时间动画：被打断仅重新开始，退出页不会留在组合树上。 */
    const val SLIDE_MS = 300

    /** 退场页与目标页的视差比例：目标页只退到屏幕外的 1/3 处。 */
    const val PARALLAX_RATIO = 1f / 3f
}

/**
 * 页面转场状态：当前页 + 正在退场的上一页 + 方向。
 *
 * 只由导航动作（[switchTo]）写，不依赖组合期的推断，所以切页那一帧就能拿到
 * 「新页 + 旧页」的正确组合，不会先闪一下再开始动画。
 */
internal class RouteTransitionState<T>(initial: T) {
    /** 当前显示的页。 */
    var displayed by mutableStateOf(initial)
        private set

    /** 正在退场的页；`null` 表示没有进行中的转场。 */
    var leaving by mutableStateOf<T?>(null)

    /** true = 进入（新页从右侧盖入）；false = 返回（当前页整页向右滑出）。 */
    var forward by mutableStateOf(true)
        private set

    /** 每次切换自增，作为动画的 key。 */
    var generation by mutableIntStateOf(0)
        private set

    fun switchTo(target: T, forward: Boolean) {
        if (target == displayed) return
        leaving = displayed
        this.forward = forward
        displayed = target
        generation++
    }
}

/**
 * 悬浮底栏及其进出场：底栏只在标签根页出现，二级页占满整屏，回到标签根页再放出来。
 *
 * 显示条件由导航宿主算出（当前栈停在标签根页，且底栏未被页面滚动收起、未处于沉浸隐藏）；
 * 这里只按 [visible] 播放进出场：淡入淡出加纵向位移。
 */
@Composable
internal fun FreeNavTabBarOverlay(
    visible: Boolean,
    selected: FreeTab,
    onSelect: (FreeTab) -> Unit,
    onScrubStart: () -> Unit,
    onScrubTarget: (Int) -> Unit,
    onScrubProgress: (Float) -> Unit,
    onScrubEnd: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn() + slideInVertically { it },
        exit = fadeOut() + slideOutVertically { it },
        modifier = modifier,
    ) {
        FreeTabBar(
            selected = selected,
            onSelect = onSelect,
            onScrubStart = onScrubStart,
            onScrubTarget = onScrubTarget,
            onScrubProgress = onScrubProgress,
            onScrubEnd = onScrubEnd,
        )
    }
}

/**
 * 把拖动进度（0..last 的连续小数页码）同步到 pager。
 *
 * 用 [PagerState.scrollToPage] 直接设置分数位置，而不是 animateScrollToPage：
 * 手指移动距离与页面位移一一对应，不会按区域逐个重启整页缓动动画。
 * 松手后由导航宿主里唯一的落定动画收尾。
 */
internal suspend fun scrollPagerToProgress(pagerState: PagerState, position: Float) {
    val last = FreeTab.entries.lastIndex
    if (last <= 0) return
    val target = TabScrubRules.position(progress = position, lastPage = last)
    pagerState.scrollToPage(
        page = target.page,
        pageOffsetFraction = target.offsetFraction,
    )
}

/**
 * 底栏拖动切换的会话状态。
 *
 * 同一时间只允许一个 pager 驱动协程（单次切页 / 区域切换 / 松手落定共用同一个动画入口）：
 * 新操作会递增 [generation] 并取消 [pagerJob]，旧协程发现代数不匹配就不再回写状态。
 * [scrubActive] 在拖动开始到松手提交之间为 true，期间 settledPage 收集器不记历史、
 * 不改 tabIndex；区域切换只更新选中态，页面位置由 [progressChannel] + [driveJob]
 * 按手指连续进度直接驱动（合流通道只保留最新进度，不会积压滞后）。
 * 历史等松手后按「起点 -> 落点」记一次。
 * [scrubOrigin] 是本次拖动开始时的逻辑标签序号，用来在松手时只记一次返回历史。
 */
internal class TabScrubController {
    var generation = 0
    var pagerJob: Job? = null
    var scrubActive = false
    var scrubOrigin = -1
    var progressChannel: Channel<Float>? = null
    var driveJob: Job? = null
}
