package io.github.hoerire.free.ui.navigation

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
import io.github.hoerire.free.apps.repository.SelectableEntry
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
import io.github.hoerire.free.logic.navigation.TabSwitchSpec
import io.github.hoerire.free.logic.navigation.TopLevelBackRules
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
import io.github.hoerire.free.logic.navigation.TabScrubRules
import io.github.hoerire.free.ui.screen.notification.BubbleSettingsTransform
import androidx.compose.runtime.Stable
import io.github.hoerire.free.ui.screen.system.AboutScreen
import io.github.hoerire.free.ui.screen.system.ControlScreen
import io.github.hoerire.free.ui.screen.system.BlacklistScreen
import io.github.hoerire.free.ui.screen.system.ZoomExcludedScreen
import io.github.hoerire.free.ui.screen.system.BlacklistPickerScreen
import io.github.hoerire.free.ui.screen.system.ZoomExcludedPickerScreen
import io.github.hoerire.free.ui.screen.system.PanelHiddenScreen
import io.github.hoerire.free.ui.screen.system.PanelHiddenPickerScreen
import io.github.hoerire.free.ui.screen.system.AutoDockScreen
import io.github.hoerire.free.ui.screen.system.AutoDockPickerScreen
import io.github.hoerire.free.ui.screen.system.DragUnlockScreen
import io.github.hoerire.free.ui.screen.system.DragUnlockPickerScreen
import io.github.hoerire.free.ui.screen.system.GestureScreen
import io.github.hoerire.free.ui.screen.notification.StatusScrollScreen
import io.github.hoerire.free.ui.screen.notification.BubbleNotificationScreen
import io.github.hoerire.free.ui.screen.notification.StatusScrollFilterScreen
import io.github.hoerire.free.ui.screen.notification.StatusScrollFilterPickerScreen
import io.github.hoerire.free.ui.screen.radial.PinnedAppsScreen
import io.github.hoerire.free.ui.screen.radial.RadialEffectScreen
import io.github.hoerire.free.ui.screen.radial.RadialRangeScreen
import io.github.hoerire.free.ui.screen.radial.RadialSceneBlockScreen
import io.github.hoerire.free.ui.screen.radial.RadialSettingsScreen
import io.github.hoerire.free.ui.screen.radial.RadialShimmerScreen
import io.github.hoerire.free.ui.screen.radial.RadialSizeScreen
import io.github.hoerire.free.ui.screen.system.SystemEnhanceScreen
import io.github.hoerire.free.ui.screen.system.SystemEnhanceStatusIconsScreen
import io.github.hoerire.free.ui.screen.system.SystemEnhanceLockScreenScreen
import io.github.hoerire.free.ui.screen.system.SystemEnhanceHiddenIconsScreen
import io.github.hoerire.free.ui.screen.zoom.ZoomLaunchScenesScreen
import io.github.hoerire.free.ui.screen.zoom.ZoomOptionsScreen
import io.github.hoerire.free.ui.screen.zoom.ZoomSceneExcludedScreen
import io.github.hoerire.free.apps.repository.SidebarCatalogState
import io.github.hoerire.free.bubble.clone.CloneApp
import io.github.hoerire.free.ui.screen.system.ChangelogScreen
import io.github.hoerire.free.ui.screen.system.LicensesScreen
import androidx.compose.foundation.lazy.LazyListScope
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.TileService
import io.github.hoerire.free.MainActivity

/**
 * 底部四个标签的外壳（首页、底角、小窗、系统）：每个标签一条独立返回栈，内容仍由 [PageStackHost] 渲染。
 *
 * 标签栈底是标签根页，根页永远不弹出；返回键只弹当前标签栈里的二级页。栈在根页且没有页内二级页时，
 * 系统返回回到桌面（应用不退出，见 [TopLevelBackRules]）。切标签只换显示，四条栈原样保留。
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
    clonesFlow: kotlinx.coroutines.flow.StateFlow<List<io.github.hoerire.free.bubble.clone.CloneApp>>,
    onRefreshClones: () -> Unit,
    sidebarCatalogFlow: kotlinx.coroutines.flow.StateFlow<io.github.hoerire.free.apps.repository.SidebarCatalogState>,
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
    // 通知图标单色（系统相关 → 通知图标）。
    onNotificationIconStyleChange: (StatusTickerIconMode) -> Unit,
    // 息屏显示（系统相关 → 息屏锁屏）：AOD 图标行的显示方式。
    onAodIconStyleChange: (StatusTickerIconMode) -> Unit,
    // 锁定标识（系统相关）：锁屏顶部的锁标识。
    onHideLockIconChange: (Boolean) -> Unit,
    // 隐藏状态（系统相关）：锁屏页面下隐藏整条状态栏。
    onHideKeyguardStatusBarChange: (Boolean) -> Unit,
    // 隐藏图标（系统相关 → 通知图标 → 隐藏图标）。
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
    // 流体云通知开关（系统相关 → 通知中心）：与滚动通知互斥，写入层只改自己的开关。
    onFluidCloudEnabledChange: (Boolean) -> Unit,
    onAutoDockPackagesChange: (BubbleSettingsTransform) -> Unit,
    onZoomLandscapeSideChange: (io.github.hoerire.free.config.LandscapeZoomSide) -> Unit,
    updateFlow: kotlinx.coroutines.flow.StateFlow<UpdateState>,
    onCheckUpdate: () -> Unit,
    onDismissUpdate: (String) -> Unit,
    /** 四个顶层导航页的根节点收到系统返回时回到桌面（不退出应用）。 */
    onBackToHome: () -> Unit,
) {
    // 四个一级标签各一条返回栈：栈底是标签根页，根页永不弹出。
    // 每条栈按根路由 key 显式保存（不随调用位置变化），旋转/进程重建后逐条恢复，互不影响。
    val homeStack = rememberFreeRouteStack(FreeTab.Home.root)
    val gestureStack = rememberFreeRouteStack(FreeTab.Gesture.root)
    val zoomStack = rememberFreeRouteStack(FreeTab.Zoom.root)
    val enhanceStack = rememberFreeRouteStack(FreeTab.Enhance.root)

    // 当前标签存序号：枚举本身也能进 Bundle，但序号不依赖序列化细节，恢复更稳。
    // 显式保存键不随源码位置变化，界面文件拆分或宿主改写后当前标签仍能恢复；
    // 带下划线前缀，不与自动生成的位置键（三十六进制）重名，且在本保存域内唯一。
    var tabIndex by rememberSaveable(key = "nav_tab_index") { mutableIntStateOf(0) }
    val tab = FreeTab.of(tabIndex)
    // 标签内容的可保存状态（滚动位置等）统一由外壳持有：pager 会把远处页面移出组合，
    // holder 留在外壳里，切回来时才能恢复各标签离开时的滚动位置。
    val tabStates = rememberSaveableStateHolder()
    // 每条标签各自持有栈与转场：pager 会同时组合相邻页，必须按页取自己那一份。
    val stacks = listOf(homeStack, gestureStack, zoomStack, enhanceStack)
    val transitions =
        listOf(
            remember { RouteTransitionState(FreeTab.Home.root) },
            remember { RouteTransitionState(FreeTab.Gesture.root) },
            remember { RouteTransitionState(FreeTab.Zoom.root) },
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
    // 底栏选中色用的序号，与逻辑标签 tabIndex 分开：
    // 手指在底栏上滑动时跟随「手指所在标签区域」立即变化，不用等 settledPage；
    // 点击底栏切页时和 tabIndex 一起提前指向目标页，保持「选中色即时生效」。
    var tabBarIndex by remember { mutableIntStateOf(tabIndex) }
    // 程序化翻页（点击 / 底栏区域切换 / 松手落定）的目标页；-1 表示当前没有程序化翻页。
    // 程序化动画跨多页时会经过中间页，这段时间不能被 currentPage 带偏。
    var programmaticScrollTarget by remember { mutableIntStateOf(-1) }
    // 底栏拖动切换的会话状态（代数、驱动协程、拖动中标记）。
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
            // 底栏拖动/落定期间由拖动逻辑统一提交一次 tabIndex，这里跳过，避免中间页误改当前标签。
            if (scrubController.scrubActive) return@collect
            // 点击切页已经在切换那一刻写过 tabIndex；这里只剩「手指滑页」这一种。
            if (page != tabIndex) {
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
    // 点底栏滚到对应页；滑动切页由 pager 自己处理，currentPage 跟选中色、settledPage 回写 tabIndex。
    val selectTab: (FreeTab) -> Unit =
        remember(pagerScope, pagerState, launchPagerAnimation) {
            { target ->
                val from = currentTabIndex
                if (target.ordinal != from) {
                    tabIndex = target.ordinal
                    tabBarIndex = target.ordinal
                    // 新的切页会打断正在进行的底栏拖动或上一次切页动画。
                    scrubController.driveJob?.cancel()
                    scrubController.driveJob = null
                    scrubController.progressChannel?.close()
                    scrubController.progressChannel = null
                    scrubController.scrubActive = false
                    launchPagerAnimation(target.ordinal)
                }
            }
        }
    // 在悬浮底栏上横向拖动：按「手指所在标签区域」绝对映射切换，而不是累积位移滚动 pager。
    // 进入不同区域时立刻更新选中态；页面位置不按区域整页跳，而是由手指 x 映射出的连续
    // 页面进度直接驱动（scrollToPage 分数位置），跟手平滑；松手时再平滑落定到手指最后所在区域。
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
    // 松手 / 手势取消：最终选中态停在手指最后所在的区域。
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

    // 系统返回键：停在四个顶层导航页的根页（当前标签没有压入二级页面）时回到桌面，不退出应用。
    // 进入二级页面后由标签返回栈的 BackHandler（以及页内二级页各自的 BackHandler）接管，仍逐级返回。
    val backToHome =
        TopLevelBackRules.onSystemBack(tab.ordinal, stack.size) ==
            TopLevelBackRules.Action.BACK_TO_HOME
    BackHandler(enabled = backToHome) { onBackToHome() }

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
            onFluidCloudEnabledChange = onFluidCloudEnabledChange,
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
                BackHandler(
                    enabled =
                        page == pagerState.currentPage &&
                            TopLevelBackRules.hasSecondaryPage(pageStack.size),
                ) {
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
 * [scrubActive] 在拖动开始到松手提交之间为 true，期间 settledPage 收集器不改 tabIndex；
 * 区域切换只更新选中态，页面位置由 [progressChannel] + [driveJob]
 * 按手指连续进度直接驱动（合流通道只保留最新进度，不会积压滞后）。
 */
internal class TabScrubController {
    var generation = 0
    var pagerJob: Job? = null
    var scrubActive = false
    var progressChannel: Channel<Float>? = null
    var driveJob: Job? = null
}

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

    /** 「通知中心」的「过滤列表」：名单内应用的通知既不滚动也不显示胶囊（两种显示方式共用）。 */
    object StatusScrollFilter : AppRoute { override val key = "status_scroll_filter" }
    object StatusScrollFilterPicker : AppRoute { override val key = "status_scroll_filter_picker" }

    /** 「通知中心」的「通知图标」：网速刷新、图标样式与隐藏图标入口（返回回通知中心）。 */
    object StatusIcons : AppRoute { override val key = "status_icons" }

    /** 「通知图标」的「隐藏图标」：隐藏状态栏图标名单（返回回通知图标）。 */
    object HiddenIcons : AppRoute { override val key = "hidden_icons" }

    /** 「通知中心」的「息屏锁屏」：息屏通知、锁定标识与隐藏状态（返回回通知中心）。 */
    object LockScreen : AppRoute { override val key = "lock_screen" }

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

    /** 「识别范围」页：触发范围 / 命中范围。 */
    object RadialRange : AppRoute { override val key = "radial_range" }

    /** 「场景屏蔽」页：横屏模式 / 游戏模式 / 拉起键盘。 */
    object RadialSceneBlock : AppRoute { override val key = "radial_scene_block" }

    /** 「外观细节」页：图标大小 / 菜单大小 / 背景遮罩 / 时长 / 选中特效。 */
    object RadialSize : AppRoute { override val key = "radial_size" }

    /** 「选中特效」二级页：光圈 / 流光特效 / 选中放大，流光特效的参数页再往里一层。 */
    object RadialEffect : AppRoute { override val key = "radial_effect" }

    /** 「小窗手势」二级页：快速上滑 / 长按静音 / 关闭方式。 */
    object ZoomGesture : AppRoute { override val key = "zoom_gesture" }

    /** 「系统相关」标签根页：横条沉浸 / 手势相关 / 内容拖拽 / 贴边浮标 / 更多面板 / 通知中心。 */
    object SystemEnhance : AppRoute { override val key = "system_enhance" }

    /**
     * 「通知中心」二级页：通知图标与息屏锁屏入口、滚动通知与流体云通知两个互斥开关、气泡通知入口、
     * 停留时长、滚动速度、过滤列表。
     */
    object StatusScrollNotification : AppRoute { override val key = "status_scroll_notification" }

    /** 「气泡通知」二级页：应用范围、外观、停留、内容浮层与即时建议入口。 */
    object BubbleNotification : AppRoute { override val key = "bubble_notification" }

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
        onRadialInteractionEnabledChange = params.onRadialInteractionEnabledChange,
        onRadialKeepOpenChange = params.onRadialKeepOpenChange,
        onRadialHideMoreChange = params.onRadialHideMoreChange,
        onNavigateToPinnedApps = entries.navigateToPinnedApps,
        onNavigateToRadialRange = entries.navigateToRadialRange,
        onNavigateToRadialSceneBlock = entries.navigateToRadialSceneBlock,
        onNavigateToRadialSize = entries.navigateToRadialSize,
    )
}

@Composable
internal fun RadialRangeRoutePage(params: FreeNavRouteContentParams, entries: FreeNavEntries) {
    RadialRangeScreen(
        state = params.state,
        active = params.activeRoute == AppRoute.RadialRange,
        onBack = entries.popBackStack,
        onCornerTriggerRangeChange = params.onCornerTriggerRangeChange,
        onRadialHitRangeChange = params.onRadialHitRangeChange,
    )
}

@Composable
internal fun RadialSceneBlockRoutePage(params: FreeNavRouteContentParams, entries: FreeNavEntries) {
    RadialSceneBlockScreen(
        state = params.state,
        active = params.activeRoute == AppRoute.RadialSceneBlock,
        onBack = entries.popBackStack,
        onPauseInLandscapeChange = params.onPauseInLandscapeChange,
        onPauseInGameModeChange = params.onPauseInGameModeChange,
        onPauseInKeyboardChange = params.onPauseInKeyboardChange,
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
internal fun StatusScrollNotificationRoutePage(params: FreeNavRouteContentParams, entries: FreeNavEntries) {
    StatusScrollScreen(
        state = params.state,
        active = params.activeRoute == AppRoute.StatusScrollNotification,
        onBack = entries.popBackStack,
        onStatusScrollEnabledChange = params.onStatusScrollEnabledChange,
        onFluidCloudEnabledChange = params.onFluidCloudEnabledChange,
        onStatusScrollRoundsChange = params.onStatusScrollRoundsChange,
        onStatusScrollSpeedChange = params.onStatusScrollSpeedChange,
        // 停留时长滑块经统一写入口提交下一份快照（与滚动轮数、滚动速度各自的入口互不影响）。
        onBubbleSettingsChange = params.onBubbleSettingsChange,
        onNavigateToStatusScrollFilter = entries.navigateToStatusScrollFilter,
        onNavigateToBubbleNotification = entries.navigateToBubbleNotification,
        onNavigateToStatusIcons = entries.navigateToStatusIcons,
        onNavigateToLockScreen = entries.navigateToLockScreen,
    )
}

@Composable
internal fun StatusIconsRoutePage(params: FreeNavRouteContentParams, entries: FreeNavEntries) {
    SystemEnhanceStatusIconsScreen(
        state = params.state,
        onBack = entries.popBackStack,
        onNavigateToHiddenIcons = entries.navigateToHiddenIcons,
        onNetSpeedRefreshChange = params.onNetSpeedRefreshChange,
        onNotificationIconStyleChange = params.onNotificationIconStyleChange,
    )
}

@Composable
internal fun HiddenIconsRoutePage(params: FreeNavRouteContentParams, entries: FreeNavEntries) {
    SystemEnhanceHiddenIconsScreen(
        state = params.state,
        onBack = entries.popBackStack,
        onHiddenStatusIconsChange = params.onHiddenStatusIconsChange,
    )
}

@Composable
internal fun LockScreenRoutePage(params: FreeNavRouteContentParams, entries: FreeNavEntries) {
    SystemEnhanceLockScreenScreen(
        state = params.state,
        onBack = entries.popBackStack,
        onAodIconStyleChange = params.onAodIconStyleChange,
        onHideLockIconChange = params.onHideLockIconChange,
        onHideKeyguardStatusBarChange = params.onHideKeyguardStatusBarChange,
    )
}

@Composable
internal fun BubbleNotificationRoutePage(params: FreeNavRouteContentParams, entries: FreeNavEntries) {
    BubbleNotificationScreen(
        state = params.state,
        active = params.activeRoute == AppRoute.BubbleNotification,
        onBack = entries.popBackStack,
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
        onNavigateToStatusScrollNotification = entries.navigateToStatusScrollNotification,
    )
}

@Composable
internal fun RadialEffectRoutePage(params: FreeNavRouteContentParams, entries: FreeNavEntries) {
    RadialEffectScreen(
        state = params.state,
        active = params.activeRoute == AppRoute.RadialEffect,
        onBack = entries.popBackStack,
        onRadialShimmerChange = params.onRadialShimmerChange,
        onNavigateToRadialShimmer = entries.navigateToRadialShimmer,
    )
}

@Composable
internal fun RadialShimmerRoutePage(params: FreeNavRouteContentParams, entries: FreeNavEntries) {
    RadialShimmerScreen(
        state = params.state,
        active = params.activeRoute == AppRoute.RadialShimmer,
        onBack = entries.popBackStack,
        onRadialShimmerEnabledChange = params.onRadialShimmerEnabledChange,
        onRadialShimmerChange = params.onRadialShimmerChange,
    )
}

@Composable
internal fun RadialSizeRoutePage(params: FreeNavRouteContentParams, entries: FreeNavEntries) {
    RadialSizeScreen(
        state = params.state,
        active = params.activeRoute == AppRoute.RadialSize,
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
        active = params.activeRoute == AppRoute.PinnedApps,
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
    val navigateToRadialRange: () -> Unit,
    val navigateToRadialSceneBlock: () -> Unit,
    val navigateToRadialSize: () -> Unit,
    val navigateToRadialEffect: () -> Unit,
    val navigateToGesture: () -> Unit,
    val navigateToZoomLaunchScenes: () -> Unit,
    val navigateToZoomSceneExcluded: () -> Unit,
    val navigateToZoomExcluded: () -> Unit,
    val navigateToPanelHidden: () -> Unit,
    val navigateToPanelHiddenPicker: () -> Unit,
    val navigateToStatusScrollNotification: () -> Unit,
    val navigateToBubbleNotification: () -> Unit,
    val navigateToStatusScrollFilter: () -> Unit,
    val navigateToStatusScrollFilterPicker: () -> Unit,
    val navigateToStatusIcons: () -> Unit,
    val navigateToLockScreen: () -> Unit,
    val navigateToHiddenIcons: () -> Unit,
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
    val navigateToRadialRange: () -> Unit =
        remember(pushRoute) { { pushRoute(AppRoute.RadialRange) } }
    val navigateToRadialSceneBlock: () -> Unit =
        remember(pushRoute) { { pushRoute(AppRoute.RadialSceneBlock) } }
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
    val navigateToStatusScrollNotification: () -> Unit =
        remember(pushRoute) { { pushRoute(AppRoute.StatusScrollNotification) } }
    val navigateToBubbleNotification: () -> Unit =
        remember(pushRoute) { { pushRoute(AppRoute.BubbleNotification) } }
    val navigateToStatusScrollFilter: () -> Unit =
        remember(pushRoute) { { pushRoute(AppRoute.StatusScrollFilter) } }
    val navigateToStatusScrollFilterPicker: () -> Unit =
        remember(pushRoute) { { pushRoute(AppRoute.StatusScrollFilterPicker) } }
    val navigateToStatusIcons: () -> Unit =
        remember(pushRoute) { { pushRoute(AppRoute.StatusIcons) } }
    val navigateToLockScreen: () -> Unit =
        remember(pushRoute) { { pushRoute(AppRoute.LockScreen) } }
    val navigateToHiddenIcons: () -> Unit =
        remember(pushRoute) { { pushRoute(AppRoute.HiddenIcons) } }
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
            navigateToRadialRange = navigateToRadialRange,
            navigateToRadialSceneBlock = navigateToRadialSceneBlock,
            navigateToRadialSize = navigateToRadialSize,
            navigateToRadialEffect = navigateToRadialEffect,
            navigateToGesture = navigateToGesture,
            navigateToZoomLaunchScenes = navigateToZoomLaunchScenes,
            navigateToZoomSceneExcluded = navigateToZoomSceneExcluded,
            navigateToZoomExcluded = navigateToZoomExcluded,
            navigateToPanelHidden = navigateToPanelHidden,
            navigateToPanelHiddenPicker = navigateToPanelHiddenPicker,
            navigateToStatusScrollNotification = navigateToStatusScrollNotification,
            navigateToBubbleNotification = navigateToBubbleNotification,
            navigateToStatusScrollFilter = navigateToStatusScrollFilter,
            navigateToStatusScrollFilterPicker = navigateToStatusScrollFilterPicker,
            navigateToStatusIcons = navigateToStatusIcons,
            navigateToLockScreen = navigateToLockScreen,
            navigateToHiddenIcons = navigateToHiddenIcons,
            navigateToAutoDock = navigateToAutoDock,
            navigateToAutoDockPicker = navigateToAutoDockPicker,
            navigateToDragUnlock = navigateToDragUnlock,
            navigateToDragUnlockPicker = navigateToDragUnlockPicker,
            navigateToZoomExcludedPicker = navigateToZoomExcludedPicker,
        )
    }
}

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
    val onFluidCloudEnabledChange: (Boolean) -> Unit,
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
    onFluidCloudEnabledChange: (Boolean) -> Unit,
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
        onFluidCloudEnabledChange,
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
            onFluidCloudEnabledChange = onFluidCloudEnabledChange,
            onAutoDockPackagesChange = onAutoDockPackagesChange,
            onZoomLandscapeSideChange = onZoomLandscapeSideChange,
            onCheckUpdate = onCheckUpdate,
            onDismissUpdate = onDismissUpdate,
        )
    }

/**
 * 路由到页面的分发：每条路由只在这里登记一次，页面内容在各路由的页面函数中装配。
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
        AppRoute.StatusScrollNotification -> StatusScrollNotificationRoutePage(params, entries)
        AppRoute.StatusIcons -> StatusIconsRoutePage(params, entries)
        AppRoute.HiddenIcons -> HiddenIconsRoutePage(params, entries)
        AppRoute.LockScreen -> LockScreenRoutePage(params, entries)
        AppRoute.BubbleNotification -> BubbleNotificationRoutePage(params, entries)
        AppRoute.SystemEnhance -> SystemEnhanceRoutePage(params, entries)
        AppRoute.RadialEffect -> RadialEffectRoutePage(params, entries)
        AppRoute.RadialShimmer -> RadialShimmerRoutePage(params, entries)
        AppRoute.RadialRange -> RadialRangeRoutePage(params, entries)
        AppRoute.RadialSceneBlock -> RadialSceneBlockRoutePage(params, entries)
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

/**
 * 二级设置页的统一骨架。
 *
 * 顶栏、安全区与列表间距由自研页面骨架统一定义，各页面只提供标题与条目内容，
 * 避免每个页面各自复写一遍内边距计算，改动时只需改这一处。
 */
@Composable
internal fun SettingsPage(
    title: String,
    onBack: () -> Unit,
    showBack: Boolean = true,
    subtitle: String? = null,
    content: LazyListScope.() -> Unit,
) {
    io.github.hoerire.free.ui.component.SettingsPage(
        title = title,
        onBack = onBack,
        showBack = showBack,
        subtitle = subtitle,
        content = content,
    )
}

/**
 * 控制中心里的「Free 设置」磁贴。
 *
 * 隐藏桌面图标时禁用的是唯一带 LAUNCHER 的组件，LSPosed 管理器按桌面入口解析模块设置，
 * 因此会一起消失；这个磁贴不依赖桌面组件，是隐藏状态下稳定的设置入口（用户需自己添加一次）。
 */
class SettingsTileService : TileService() {
    override fun onClick() {
        val intent =
            Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pending =
                PendingIntent.getActivity(
                    this,
                    0,
                    intent,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
            startActivityAndCollapse(pending)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }
}
