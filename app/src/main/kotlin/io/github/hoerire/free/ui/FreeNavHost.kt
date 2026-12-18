package io.github.hoerire.free.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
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
import kotlin.math.abs

/**
 * 标签切换的过渡参数（只作用于一级标签之间的切换，不影响栈内二级页的 [PageStackHost] 转场）。
 */
private object TabSwitchSpec {
    /** 相邻标签点击切换的基础时长（毫秒）。 */
    const val BASE_MS = 260

    /** 每多跨一个标签增加的时长：跨多页时中间页也能看清，而不是一闪而过。 */
    const val PER_PAGE_MS = 55

    /** 跨多页切换的时长上限，避免从首页点到系统页等太久。 */
    const val MAX_MS = 420
}

/**
 * 把拖动进度（0..last 的连续小数页码）同步到 pager。
 *
 * 用 [PagerState.scrollToPage] 直接设置分数位置，而不是 animateScrollToPage：
 * 手指移动多少，页面就连续走多少，不会按区域一格一格重启整页缓动动画。
 * 松手后再由 [launchPagerAnimation] 做唯一一次落定动画。
 */
private suspend fun scrollPagerToProgress(pagerState: PagerState, position: Float) {
    val last = FreeTab.entries.lastIndex
    if (last <= 0) return
    val clamped = position.coerceIn(0f, last.toFloat())
    var page = clamped.toInt().coerceIn(0, last)
    var fraction = clamped - page
    // scrollToPage 要求分数偏移在 -0.5..0.5：超过半页就换成下一页的负偏移，保持连续。
    if (fraction > 0.5f && page < last) {
        page += 1
        fraction -= 1f
    }
    pagerState.scrollToPage(
        page = page,
        pageOffsetFraction = fraction.coerceIn(-0.5f, 0.5f),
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
private class TabScrubController {
    var generation = 0
    var pagerJob: Job? = null
    var scrubActive = false
    var scrubOrigin = -1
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

    /** 系统相关二级页：横条沉浸 / 内容拖拽 / 手势相关 / 更多面板 / 贴边浮标。 */
    object SystemEnhance : AppRoute { override val key = "system_enhance" }

    /** 灵动通知：气泡通知与滚动通知两个入口（滚动通知还带一层二级页）。 */
    object Notifications : AppRoute { override val key = "notifications" }

    object About : AppRoute { override val key = "about" }

    /** 关于页里的「开源许可」：展示随 APK 分发的许可文本。 */
    object Licenses : AppRoute { override val key = "licenses" }

    /** 关于页里的「更新记录」：已发布版本的变更。 */
    object Changelog : AppRoute { override val key = "changelog" }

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
    onPredictiveBackModeChange: (PredictiveBackMode) -> Unit,
    onPredictiveBackSwipeDistanceDpChange: (Int) -> Unit,
    onPredictiveBackTiltChange: (Boolean) -> Unit,
    onPredictiveBackDesktopChange: (Boolean) -> Unit,
    onZoomExcludedChange: (List<String>) -> Unit,
    onPanelHiddenChange: (List<String>) -> Unit,
    onPanelDataSourceChange: (PanelDataSource) -> Unit,
    // 桌面手势（系统相关 → 更多面板）：桌面上下滑打开「更多」面板。
    onDesktopSwipePanelChange: (Boolean) -> Unit,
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
    // 标签内容的可保存状态（滚动位置等）统一由外壳持有：pager 会把远处页面移出组合，
    // holder 留在外壳里，切回来时才能恢复各标签原来的滚动位置。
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
    // 若把“返回导致的切页”也入栈，就会在两个标签之间来回乒乓，永远回不到首页。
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
    // 点击底栏 / 返回切页时和 tabIndex 一起提前指向目标页，保持“选中色即时生效”。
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
            // 这里跳过，免得经过的中间页被记成多次切页。
            if (scrubController.scrubActive) return@collect
            // 点击切页与返回已经在切换那一刻写过 tabIndex；这里只剩「手指滑页」这一种。
            if (page != tabIndex) {
                pushTabHistory(tabIndex)
                tabIndex = page
            }
            // 落定后底栏选中态与当前页对齐（也兜住程序化动画被打断的情况）。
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
                // 固定时长的缓出动画：单页切换轻快，跨多页时按距离略延长但不拖沓。
                val distance = abs(target - pagerState.currentPage).coerceAtLeast(1)
                val durationMs =
                    (TabSwitchSpec.BASE_MS + TabSwitchSpec.PER_PAGE_MS * (distance - 1))
                        .coerceAtMost(TabSwitchSpec.MAX_MS)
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
    // 之前只在 settledPage 回写，选中色要等整段翻页动画跑完才变，看起来像“更新很慢”。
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
            // 选中蓝与页面状态仍按手指所在区域立刻切换；页面位置交给连续进度驱动，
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

    // 控制页的这三个入口指向一级标签：点击等同切标签；压进标签栈会与标签根页重复。
    val navigateToSystemEnhance: () -> Unit = remember(selectTab) { { selectTab(FreeTab.Enhance) } }
    val navigateToNotifications: () -> Unit = remember(selectTab) { { selectTab(FreeTab.Notifications) } }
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
                // 预组合左右相邻页：开始拖动/点击时邻页已经布局好，不会在手指下才临时组合出空白帧。
                beyondViewportPageCount = 1,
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
                // 标签过渡只交给 pager 做横向滑动，不再给页面叠加缩放/透明度。
                // 之前对每页做 0.96 缩小与 0.80 淡出，会让相邻两页各自的边缘向中心收缩，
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
                                optionsEnabled = state.systemSupported,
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
