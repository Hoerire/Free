package io.github.hoerire.free.window

import android.os.SystemClock
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import io.github.hoerire.free.gesture.CornerSide
import io.github.hoerire.free.gesture.RadialGeometry
import io.github.hoerire.free.gesture.RadialLayout
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.log.VerboseLog
import io.github.hoerire.free.logic.RadialEntryTiming
import io.github.hoerire.free.logic.RadialHitRules
import io.github.hoerire.free.logic.RadialReleaseTarget
import io.github.hoerire.free.platform.coloros.RadialEntry
import kotlin.math.PI
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.config.PinnedTarget
import io.github.hoerire.free.config.RadialShimmer
import io.github.hoerire.free.gesture.GesturePoint
import io.github.hoerire.free.logic.RadialBackdropCurve
import io.github.hoerire.free.logic.RadialExitMode
import io.github.hoerire.free.logic.RadialExitPolicy
import io.github.hoerire.free.logic.RadialMorePlateScale
import io.github.hoerire.free.logic.RadialSelectionTracker
import io.github.hoerire.free.platform.coloros.AppCatalogSnapshot
import kotlin.math.roundToInt
import android.util.DisplayMetrics
import io.github.hoerire.free.logic.RadialSlots

/** 组合层向视图发起的动作：提交与收起、打开更多面板、等待首帧。 */
internal interface CornerRadialOverlayActions {
    /** 挂起到浮层的第一帧提交为止（有等待上限）。 */
    suspend fun awaitFirstCommittedFrame()

    /** 入场动画即将起播；窗口级效果要与它同一时刻起步。 */
    fun onEntryAnimationStarted()

    /** 收起菜单；[entry] 不为空时先提交该格。 */
    fun dismissAnimated(entry: RadialEntry?)

    /** 执行抬手或点选得到的动作。 */
    fun commit(target: RadialReleaseTarget)

    fun showMorePanel()

    /** 收起动画结束或系统关闭动画时收场：通知宿主移除窗口。 */
    fun completeRadialExit()

    fun requestDismiss()

    fun resetPanelTimeout()
}

/**
 * 浮层的组合内容：驱动入场、收起、选中光圈与面板展开四条动画，
 * 并叠放菜单画布、保持挂起的点选层与更多面板。
 *
 * 动画时长跟系统的「动画时长缩放」走：缩放为 0 时直接跳到终态，缩放大于 1 时同比例拉长，
 * 避免模块动画比系统窗口动画先结束。
 */
@Composable
internal fun CornerRadialOverlayContent(
    metrics: AdaptiveOverlayMetrics,
    layout: RadialLayout,
    state: CornerRadialOverlayState,
    listener: CornerRadialOverlayView.Listener,
    actions: CornerRadialOverlayActions,
    itemPainter: CornerRadialItemPainter,
    /** 屏幕密度，只在接受点选时读取。 */
    hitDensity: () -> Float,
    /** 窗口可见状态的描述，只用于诊断日志。 */
    windowDetail: () -> String,
) {
    val panelProgress = remember { Animatable(0f) }
    val panelContentProgress = remember { Animatable(0f) }
    val radialHandoffProgress = remember { Animatable(0f) }

    val panelInputEnabled = remember { mutableStateOf(false) }
    val itemRings =
        remember(layout.itemCenters.size) {
            List(layout.itemCenters.size) { Animatable(0f) }
        }
    val motionScale = remember { SystemMotion.durationScale() }
    val animationsEnabled = remember { SystemMotion.animationsRunning(motionScale) }
    // Dock 隆起的圆心跟随手指：手指给出目标，弹簧追过去。
    // 阻尼比小于 1 会带一点过冲，指针扫过时图标先过冲再回落。
    val dockX by
        animateFloatAsState(
            targetValue = state.fingerX.floatValue,
            animationSpec = spring(dampingRatio = DOCK_DAMPING_RATIO, stiffness = DOCK_STIFFNESS),
            label = "dockX",
        )
    val dockY by
        animateFloatAsState(
            targetValue = state.fingerY.floatValue,
            animationSpec = spring(dampingRatio = DOCK_DAMPING_RATIO, stiffness = DOCK_STIFFNESS),
            label = "dockY",
        )
    DisposableEffect(Unit) {
        state.contentComposed = true
        onDispose { state.contentComposed = false }
    }
    SideEffect { state.exitAnimationsEnabled = animationsEnabled }
    // 诊断（诊断模式）：入场动画是否可用。
    remember(animationsEnabled, motionScale) {
        ModuleLog.debug("ANIM") { "SYSTEM_ANIM_ENTRY_enabled_" + animationsEnabled + "_scale_" + motionScale }
    }

    CornerRadialEntryAnimation(state, animationsEnabled, motionScale, actions, windowDetail)
    CornerRadialRetractAnimation(state, animationsEnabled, motionScale, actions)
    CornerRadialSelectionRings(state.selectedIndexState.intValue, itemRings, animationsEnabled)
    CornerRadialPanelReveal(
        panelMode = state.panelModeState.value,
        panelProgress = panelProgress,
        panelContentProgress = panelContentProgress,
        radialHandoffProgress = radialHandoffProgress,
        panelInputEnabled = panelInputEnabled,
        animationsEnabled = animationsEnabled,
    )

    Box(modifier = Modifier.fillMaxSize()) {
        val panelMode = state.panelModeState.value
        val radialLayout = if (panelMode) state.handoffLayoutState.value else layout
        val radialMetrics =
            if (panelMode) {
                state.handoffMetricsState.value ?: metrics.radial
            } else {
                metrics.radial
            }
        CornerRadialCanvas(
            state = state,
            metrics = radialMetrics,
            layout = radialLayout,
            panelProgress = panelProgress,
            radialHandoffProgress = radialHandoffProgress,
            itemRings = itemRings,
            dockX = dockX,
            dockY = dockY,
            animationsEnabled = animationsEnabled,
            itemPainter = itemPainter,
        )
        if (state.keepOpen && !panelMode) {
            // 保持显示期间窗口可触摸：点中条目直接提交，点空白处收起。
            CornerRadialKeepOpenInput(state = state, layout = radialLayout, hitDensity = hitDensity, actions = actions)
        }
        if (panelMode) {
            CornerRadialPanelInput(onTouch = actions::requestDismiss)
            CornerRadialMorePanel(
                metrics = metrics.panel,
                panelProgress = panelProgress,
                contentProgress = panelContentProgress,
                inputEnabled = panelInputEnabled.value,
                animationsEnabled = animationsEnabled,
                anchorOnLeft = state.side == CornerSide.Left,
                entries = state.catalog.panelApps,
                images = state.panelImages,
                onEntryCommitted = listener::onEntryCommitted,
                onTouch = actions::resetPanelTimeout,
            )
        }
    }
}

/**
 * 入场动画：预览与从更多面板返回时直接给终态；其余情况等首帧提交后，按 logic/RadialEntryTiming
 * 的时间预算从起播进度线性推进到 1。
 *
 * 误触判定在展开进度走过六成时放行，不等整段动画。
 */
@Composable
private fun CornerRadialEntryAnimation(
    state: CornerRadialOverlayState,
    animationsEnabled: Boolean,
    motionScale: Float,
    actions: CornerRadialOverlayActions,
    windowDetail: () -> String,
) {
    LaunchedEffect(state.panelModeState.value, state.backdropOnlyState.value, state.previewModeState.value) {
        // 预览是静态参照，直接给展开终态：拖动时不可能等入场动画。
        if (state.previewModeState.value) {
            state.entryProgress.snapTo(1f)
            state.entrySettled = true
            return@LaunchedEffect
        }
        if (state.panelModeState.value || state.backdropOnlyState.value) return@LaunchedEffect
        // 从更多面板返回菜单：入场已经播过（那时窗口已经可见），直接给终态，否则会多播一次展开。
        if (state.entryAnimationPlayed) {
            state.entryProgress.snapTo(1f)
            state.entrySettled = true
            return@LaunchedEffect
        }
        state.entryAnimationPlayed = true
        if (!animationsEnabled) {
            state.entryProgress.snapTo(1f)
        } else {
            // 先等窗口真的画出第一帧：从应用返回桌面、收起键盘这类转场里，浮层窗口要等转场结束才参与合成，
            // 动画在那之前跑完，浮层出现时已经全展开。
            actions.awaitFirstCommittedFrame()
            val total = SystemMotion.scaledMillis(state.expandDurationMs.toLong(), motionScale)
            val lateBy =
                (SystemClock.uptimeMillis() - state.shownAtUptime)
                    .toInt()
                    .coerceAtLeast(0)
            val plan = RadialEntryTiming.plan(lateByMs = lateBy, totalMs = total)
            ModuleLog.debug("ANIM") {
                "ANIM_ENTRY_START_late_" + lateBy + "_compensated_" + plan.compensatedMs +
                    "_total_" + total
            }
            actions.onEntryAnimationStarted()
            if (state.disposed) return@LaunchedEffect
            state.entryProgress.snapTo(plan.startProgress)
            // 误触判定在展开进度走过六成时放行：入场曲线为了软回弹而放慢，
            // 等整段动画播完（默认 380ms，可在设置里调）会把快速轻扫大面积判成误触。
            coroutineScope {
                launch {
                    delay(plan.settleDelayMs)
                    state.entrySettled = true
                }
                if (VerboseLog.enabled) launch { sampleEntryProgress(state, windowDetail) }
                state.entryProgress.animateTo(
                    targetValue = 1f,
                    animationSpec =
                        tween(
                            durationMillis = plan.remainingMs,
                            easing = LinearEasing,
                        ),
                )
            }
            ModuleLog.debug("ANIM") {
                "ANIM_ENTRY_DONE_+" +
                    (SystemClock.uptimeMillis() - state.shownAtUptime)
            }
        }
        // 入场动画结束事件：抬手判定只读这个标志，不做任何时间计算。
        state.entrySettled = true
    }
}

/** 诊断（诊断模式）：入场动画每帧的进度与实际时刻，用来判断动画是否被转场吃掉。 */
private suspend fun sampleEntryProgress(state: CornerRadialOverlayState, windowDetail: () -> String) {
    var ticks = 0
    while (ticks++ < PROGRESS_PROBE_SAMPLES) {
        delay(PROGRESS_PROBE_INTERVAL_MS)
        val progress = state.entryProgress.value
        ModuleLog.debug("ANIM") {
            "ANIM_ENTRY_PROGRESS_p" + (progress * 100).toInt() +
                "_+" + (SystemClock.uptimeMillis() - state.shownAtUptime) +
                windowDetail() + "_retract_" + state.retracting.value
        }
        if (progress >= 1f || state.retracting.value) return
    }
}

/**
 * 收起：把入场进度线性退回 0，配合 RadialEntryMotion 的曲线即倒放展开，图标沿各自的轨迹缩回底角；
 * 结束后才通知宿主移除窗口。
 */
@Composable
private fun CornerRadialRetractAnimation(
    state: CornerRadialOverlayState,
    animationsEnabled: Boolean,
    motionScale: Float,
    actions: CornerRadialOverlayActions,
) {
    LaunchedEffect(state.retracting.value) {
        if (!state.retracting.value) return@LaunchedEffect
        if (animationsEnabled) {
            // 取消与选中后收起共用设置里那一个「收回时长」：两条路径的节奏一致。
            val durationMillis = state.retractDurationMs.toLong()
            // 入场曲线在进度接近 1 时是平的（末段回弹收敛），进度线性反向播放时头一两百毫秒图标几乎不动；
            // 先把进度让过这段平尾，后面每一帧才有明显位移。
            RadialEntryTiming.retractStartProgress(state.entryProgress.value)?.let { state.entryProgress.snapTo(it) }
            state.entryProgress.animateTo(
                targetValue = 0f,
                animationSpec =
                    tween(
                        durationMillis = SystemMotion.scaledMillis(durationMillis, motionScale).toInt(),
                        easing = LinearEasing,
                    ),
            )
        } else {
            state.entryProgress.snapTo(0f)
        }
        actions.completeRadialExit()
    }
}

/** 选中光圈：每一格的进度向目标值过渡，光圈粗细、外发光与选中放大共用同一条曲线。 */
@Composable
private fun CornerRadialSelectionRings(
    selectedIndex: Int,
    itemRings: List<Animatable<Float, *>>,
    animationsEnabled: Boolean,
) {
    LaunchedEffect(selectedIndex, itemRings) {
        val selected = selectedIndex
        coroutineScope {
            itemRings.forEachIndexed { index, ring ->
                launch {
                    val target = if (index == selected) 1f else 0f
                    if (!animationsEnabled) {
                        ring.snapTo(target)
                    } else {
                        ring.animateTo(
                            targetValue = target,
                            animationSpec =
                                tween(
                                    RadialEntryMotion.SELECTION_DURATION_MILLIS.toInt(),
                                    easing = { RadialEntryMotion.selectionProgress(it) },
                                ),
                        )
                    }
                }
            }
        }
    }
}

/** 更多面板的展开：面板从触发角长开，菜单交接淡出，内容延迟淡入；内容动画结束后才接受输入。 */
@Composable
private fun CornerRadialPanelReveal(
    panelMode: Boolean,
    panelProgress: Animatable<Float, *>,
    panelContentProgress: Animatable<Float, *>,
    radialHandoffProgress: Animatable<Float, *>,
    panelInputEnabled: MutableState<Boolean>,
    animationsEnabled: Boolean,
) {
    LaunchedEffect(panelMode) {
        if (!panelMode) return@LaunchedEffect
        panelInputEnabled.value = false
        if (!animationsEnabled) {
            radialHandoffProgress.snapTo(1f)
            panelProgress.snapTo(1f)
            panelContentProgress.snapTo(1f)
            panelInputEnabled.value = true
        } else {
            coroutineScope {
                launch {
                    radialHandoffProgress.animateTo(
                        targetValue = 1f,
                        animationSpec =
                            tween(
                                durationMillis = RadialHandoffMotion.DURATION_MILLIS.toInt(),
                                easing = LinearEasing,
                            ),
                    )
                }
                launch {
                    panelProgress.animateTo(
                        targetValue = 1f,
                        animationSpec =
                            spring(
                                dampingRatio = PANEL_EXPAND_DAMPING,
                                stiffness = PANEL_EXPAND_STIFFNESS,
                                visibilityThreshold = PANEL_VISIBILITY_THRESHOLD,
                            ),
                    )
                }
                launch {
                    panelContentProgress.animateTo(
                        targetValue = 1f,
                        animationSpec =
                            tween(
                                durationMillis = PANEL_CONTENT_FADE_MILLIS,
                                delayMillis = PANEL_CONTENT_DELAY_MILLIS,
                                easing = LinearOutSlowInEasing,
                            ),
                    )
                    panelInputEnabled.value = true
                }
            }
        }
    }
}

/**
 * 保持挂起期间的点选层：点中条目直接提交，点空白处收起。
 *
 * 呼出后的静默窗口内收到的点击一律忽略：呼出手势松手时系统会把这次抬手补成一个 tap，
 * 落点在底角附近，会命中最近的格子并立刻打开小窗。静默窗口规则与触摸窗口路径共用
 * logic/RadialHitRules；这里没有事件时间戳，按处理时刻相对菜单显示时刻判定。
 */
@Composable
private fun CornerRadialKeepOpenInput(
    state: CornerRadialOverlayState,
    layout: RadialLayout,
    hitDensity: () -> Float,
    actions: CornerRadialOverlayActions,
) {
    Box(
        modifier =
            Modifier
                .fillMaxSize()
                .pointerInput(layout, state.catalog, state.radialHitRangeDp) {
                    detectTapGestures { offset ->
                        if (RadialHitRules.isTapInGraceAt(SystemClock.uptimeMillis(), state.shownAtUptime)) {
                            return@detectTapGestures
                        }
                        val index =
                            RadialGeometry.selection(
                                layout = layout,
                                x = offset.x,
                                y = offset.y,
                                previous = null,
                                enterRadius = RadialHitRules.tapEnterRadius(state.radialHitRangeDp, hitDensity()),
                                keepRadius = 0f,
                            )
                        actions.commit(
                            RadialHitRules.releaseTarget(index, state.catalog.radialApps.size, keepOpen = false),
                        )
                    }
                },
    )
}

/** 更多面板之外区域的触摸层：按下即请求收起。 */
@Composable
private fun CornerRadialPanelInput(onTouch: () -> Unit) {
    Box(
        modifier =
            Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        onTouch()
                    }
                },
    )
}

/** 入场进度诊断采样：间隔与次数上限（约 1.4 秒，够覆盖任何展开时长）。 */
private const val PROGRESS_PROBE_INTERVAL_MS = 48L
private const val PROGRESS_PROBE_SAMPLES = 30

/** Dock 隆起弹簧的阻尼比与刚度。 */
private const val DOCK_DAMPING_RATIO = 0.55f
private const val DOCK_STIFFNESS = 520f

private const val PANEL_EXPAND_DAMPING = 0.9f
private const val PANEL_EXPAND_RESPONSE_SECONDS = 0.3f

/**
 * 面板展开弹簧的刚度：响应时长 response 对应的角频率为 ω = 2π / response，刚度取 ω²。
 * 系统进程内不引入 UI 库，阻尼比与响应时长在此换算为 Compose 原生 spring 的参数。
 */
private val PANEL_EXPAND_STIFFNESS =
    (2.0 * PI / PANEL_EXPAND_RESPONSE_SECONDS).let { omega -> (omega * omega).toFloat() }
private const val PANEL_VISIBILITY_THRESHOLD = 0.0001f
private const val PANEL_CONTENT_DELAY_MILLIS = 45
private const val PANEL_CONTENT_FADE_MILLIS = 180

/**
 * 底角手势菜单浮层的会话状态：视图、动画、绘制与命中判定共用同一份。
 *
 * Compose 状态供组合与绘制阶段读取；普通字段只在主线程读写。字段之间不互相初始化，
 * 每次呼出由 [beginSession] 复位。
 *
 * @param debug 诊断日志出口，只传给选中格跟踪。
 */
internal class CornerRadialOverlayState(debug: (String) -> Unit) {
    /** 最近一次成功布局所用的窗口尺寸（像素）。 */
    var lastLayoutWidthPx = 0
    var lastLayoutHeightPx = 0

    /** 菜单与面板的尺寸参数；null 表示当前没有任何可画的格子。 */
    val metricsState = mutableStateOf<AdaptiveOverlayMetrics?>(null)

    /** 菜单的扇形布局。 */
    val layoutState = mutableStateOf(EMPTY_LAYOUT)

    /** 内建「更多」面板模式：浮层只画面板，菜单按交接淡出。 */
    val panelModeState = mutableStateOf(false)

    /**
     * 只作「更多」面板的背景层：不画菜单、不播入场动画、不挂菜单超时。
     *
     * 返回手势下拉与底角菜单无关，不能借菜单的浮层来建面板；面板仍需要一层窗口来承载退场与遮罩的让位。
     */
    val backdropOnlyState = mutableStateOf(false)

    /**
     * 命中范围预览：拖动设置页滑条时的「仅展示」模式。
     *
     * 不接触摸、不参与选格，只把菜单按展开终态常驻在底部角落，并在每格图标外面画出命中半径；
     * 生命周期由宿主在拖动结束或超时时结束。
     */
    val previewModeState = mutableStateOf(false)
    val previewHitRadiusPxState = mutableFloatStateOf(0f)

    /** 遮罩浓度（0..1），由设置注入；0 表示完全透明。 */
    val backdropAlphaState = mutableStateOf(RadialBackdropCurve.BACKDROP_ALPHA)

    /** 入场进度（0..1）：入场正向推进，收起沿同一条进度退回。 */
    val entryProgress = Animatable(0f)

    /** 本次呼出的入场动画是否已经开始过；从更多面板返回菜单时不重播。 */
    var entryAnimationPlayed = false

    /** 入场动画是否已经放行提交；没播完就抬手属于误触，不启动应用。 */
    @Volatile var entrySettled = false

    /** 面板接管时冻结的展开进度，以及交接期间绘制菜单所用的布局与尺寸。 */
    val handoffEntryProgress = mutableFloatStateOf(0f)
    val handoffLayoutState = mutableStateOf(EMPTY_LAYOUT)
    val handoffMetricsState = mutableStateOf<RadialVisualMetrics?>(null)

    var catalog = AppCatalogSnapshot()

    /** 菜单各格的绘制用位图。 */
    val radialImages = mutableStateOf<List<CornerRadialImage>>(emptyList())

    /** 更多面板各条目的图标，按固定项索引。 */
    var panelImages: Map<PinnedTarget, ImageBitmap> = emptyMap()

    var side = CornerSide.Right
    var radialHitRangeDp = ModulePreferences.DEFAULT_RADIAL_HIT_RANGE_DP
    var radialIconSizeDp = ModulePreferences.DEFAULT_RADIAL_ICON_SIZE_DP

    /** 菜单半径百分比：左右两侧共用，随每次呼出由设置注入。 */
    var radialRadiusPercent = ModulePreferences.DEFAULT_RADIAL_RADIUS_PERCENT

    /** 展开、收回时长（毫秒）：由设置的「展开时长」「收回时长」传入。 */
    var expandDurationMs = ModulePreferences.DEFAULT_RADIAL_EXPAND_DURATION_MS
    var retractDurationMs = ModulePreferences.DEFAULT_RADIAL_RETRACT_DURATION_MS

    /** 流光特效：常亮光圈、星头与运动轨迹（动态），独立于选中光圈。 */
    var shimmerEnabled = ModulePreferences.DEFAULT_RADIAL_SHIMMER_ENABLED

    /** 选中流光的可调参数，随每次呼出由设置注入。 */
    var shimmer = RadialShimmer()

    /** 浮层显示时刻（uptimeMillis）：呼出手势的抬手会作为 tap 落到触摸窗口，静默窗口从这一刻起算。 */
    var shownAtUptime = 0L

    /** 「保持挂起」：松手后保留浮层等用户点选；入场放行之前松手时即使扫过格子也不提交。 */
    var keepOpen = false

    /** 隐藏「更多」入口：圆盘只保留应用格。 */
    var hideMore = false

    /** 手指的最新位置：命中判定读取。 */
    var latestX = 0f
    var latestY = 0f

    /**
     * 手指当前位置（绘制阶段读取）。
     *
     * 用 Compose 状态而不是普通字段：MOVE 每帧都更新，Canvas 直接读它，只在绘制阶段失效重绘，
     * 不触发整棵树重组；菜单的跟随距离拉伸由它驱动。
     */
    val fingerX = mutableFloatStateOf(0f)
    val fingerY = mutableFloatStateOf(0f)

    /** 选中格的跟踪：换格、回拉取消与逐格震动的判定。 */
    val selection = RadialSelectionTracker(debug)

    /** 选中格的 Compose 状态，驱动选中光圈动画；没有选中格时为 [RadialHitRules.NO_SELECTION]。 */
    val selectedIndexState = mutableIntStateOf(RadialHitRules.NO_SELECTION)

    /** 收起请求已发出：此后不再接受选格。 */
    var dismissing = false

    /** 已通知宿主移除窗口；收起只有一个出口，不能重复通知。 */
    var dismissNotified = false

    /**
     * 收起动画进行中。
     *
     * 取消手势时沿入场轨迹缩回底角，动画结束后通知宿主移除窗口。
     * 选中目标时先交付启动请求；普通应用与动画并行的，取屏工具需要先移除浮层。
     */
    val retracting = mutableStateOf(false)

    /** 系统动画开关的缓存（组合里写入），供非组合上下文的收起判定读取。 */
    var exitAnimationsEnabled = true

    /** 组合内容是否已经挂载：未挂载时退场动画与完成回调都不存在。 */
    var contentComposed = false

    var disposed = false

    /** 当前收起按内容与系统动画状态走哪条收场路径；判断见 [RadialExitPolicy]。 */
    val exitMode: RadialExitMode
        get() =
            RadialExitPolicy.exitMode(
                hasDrawableContent = metricsState.value != null,
                contentComposed = contentComposed,
                animationsEnabled = exitAnimationsEnabled,
            )

    /**
     * 开始一次新的呼出：写入本次的设置与目录，并把会话状态逐项复位。
     *
     * 设置值按各自的取值范围夹紧。保持挂起不改变命中判定：滑动选格与点选统一使用「命中范围」的设定值。
     *
     * @param backdropOnly 只作为更多面板的背景层。
     */
    fun beginSession(
        side: CornerSide,
        catalog: AppCatalogSnapshot,
        x: Float,
        y: Float,
        hitRangeDp: Int,
        iconSizeDp: Int,
        radiusPercent: Int,
        expandDurationMs: Int,
        retractDurationMs: Int,
        keepOpen: Boolean,
        hideMore: Boolean,
        shimmerEnabled: Boolean,
        shimmer: RadialShimmer,
        backdropOnly: Boolean,
    ) {
        this.keepOpen = keepOpen
        this.hideMore = hideMore
        this.shimmerEnabled = shimmerEnabled
        this.shimmer = shimmer
        this.side = side
        radialHitRangeDp = ModulePreferences.coerceRadialHitRangeDp(hitRangeDp)
        radialIconSizeDp = ModulePreferences.coerceRadialIconSizeDp(iconSizeDp)
        radialRadiusPercent = ModulePreferences.coerceRadialRadiusPercent(radiusPercent)
        this.expandDurationMs = ModulePreferences.coerceRadialExpandDurationMs(expandDurationMs)
        this.retractDurationMs = ModulePreferences.coerceRadialRetractDurationMs(retractDurationMs)
        shownAtUptime = SystemClock.uptimeMillis()
        entrySettled = false
        entryAnimationPlayed = false
        this.catalog = catalog
        latestX = x
        latestY = y
        fingerX.floatValue = x
        fingerY.floatValue = y
        radialImages.value = catalog.radialApps.map(::CornerRadialImage)
        // 诊断：「更多」圆盘这次按图标内容占比画到多少（主题图标带内边距时会小于 100）。
        ModuleLog.debug(ModuleLog.TAG) {
            "RADIAL_MORE_PLATE_PCT_" +
                (RadialMorePlateScale.of(radialImages.value.map { it.contentRatio }) * 100f).roundToInt()
        }
        panelImages = catalog.panelApps.associate { entry -> entry.target to entry.icon.asImageBitmap() }
        selection.reset()
        selectedIndexState.intValue = RadialHitRules.NO_SELECTION
        handoffEntryProgress.floatValue = 0f
        handoffLayoutState.value = EMPTY_LAYOUT
        handoffMetricsState.value = null
        panelModeState.value = false
        backdropOnlyState.value = backdropOnly
        previewModeState.value = false
        previewHitRadiusPxState.floatValue = 0f
        dismissing = false
        dismissNotified = false
        retracting.value = false
        contentComposed = false
    }

    companion object {
        /** 还没有布局时的占位：没有格子，半径为 0。 */
        val EMPTY_LAYOUT =
            RadialLayout(
                side = CornerSide.Right,
                origin = GesturePoint(0f, 0f),
                radius = 0f,
                itemCenters = emptyList(),
            )
    }
}

/**
 * 底角手势菜单浮层的布局发布：定下布局用的窗口尺寸，并把换算结果写入会话状态。
 *
 * 尺寸换算在 [CornerRadialLayoutResolver]；这里只做它与视图之间的衔接：
 * - [resolveSize] 依次取当前视图尺寸、上次成功布局的尺寸、屏幕尺寸，作为布局用的窗口尺寸；
 * - [update] 先判断有没有可画的格子，再调用换算，把尺寸参数与扇形布局写入 [CornerRadialOverlayState]。
 *
 * 视图侧的数据（屏幕尺寸、显示密度）一律经 lambda 传入，只在确实需要时读取：
 * 没有可画的格子时不取显示密度，前两级尺寸可用时不取屏幕尺寸。
 */
internal object CornerRadialOverlayLayout {

    /**
     * 布局用的窗口尺寸：优先取当前视图尺寸，其次取上次成功布局的尺寸，最后回落到屏幕尺寸。
     *
     * @param width 视图当前的宽度（像素），尚未布局时为 0。
     * @param height 视图当前的高度（像素），尚未布局时为 0。
     * @param metrics 屏幕尺寸的读取；视图尺寸与上次成功布局的尺寸都不可用时才读取。
     */
    fun resolveSize(
        state: CornerRadialOverlayState,
        width: Int,
        height: Int,
        metrics: () -> DisplayMetrics,
    ): Pair<Int, Int> {
        if (width > 0 && height > 0) return width to height
        if (state.lastLayoutWidthPx > 0 && state.lastLayoutHeightPx > 0) {
            return state.lastLayoutWidthPx to state.lastLayoutHeightPx
        }
        val displayMetrics = metrics()
        val fallbackWidth = if (displayMetrics.widthPixels > 0) displayMetrics.widthPixels else 0
        val fallbackHeight = if (displayMetrics.heightPixels > 0) displayMetrics.heightPixels else 0
        return fallbackWidth to fallbackHeight
    }

    /**
     * 按窗口尺寸重算布局，并把尺寸参数与扇形布局写入会话状态。
     *
     * @param density 显示密度的读取；确定有可画的格子之后才读取。
     * @param onLayoutApplied 布局写入会话状态之后调用，更多面板模式与收起途中不调用；
     * 视图在其中按手指的最新位置重判选中格。
     */
    fun update(
        state: CornerRadialOverlayState,
        layoutResolver: CornerRadialLayoutResolver,
        widthPx: Int,
        heightPx: Int,
        safeArea: OverlaySafeInsets,
        density: () -> Float,
        onLayoutApplied: () -> Unit,
    ) {
        if (state.disposed) return
        val rawRadialSlots = RadialSlots.count(state.catalog.radialApps.size, state.hideMore)
        // 目录为空且隐藏了「更多」入口时没有任何可画的格子，不再往下算：
        // RadialIconGeometry.fit 的参数校验只接受 1..8 格。
        if (RadialSlots.isEmpty(rawRadialSlots, state.backdropOnlyState.value)) {
            state.metricsState.value = null
            state.layoutState.value = CornerRadialOverlayState.EMPTY_LAYOUT
            return
        }
        val density = density()
        if (widthPx <= 0 || heightPx <= 0 || !density.isFinite() || density <= 0f) return
        // 背景层只需要一个合法的格数；几何最多支持 8 格，超出时截到 8。
        val placed =
            layoutResolver.resolve(
                widthPx,
                heightPx,
                safeArea,
                density,
                CornerRadialLayoutRequest(
                    side = state.side,
                    radialSlots = RadialSlots.fitted(rawRadialSlots),
                    hitRangeDp = state.radialHitRangeDp,
                    iconSizeDp = state.radialIconSizeDp,
                    radiusPercent = state.radialRadiusPercent,
                    panelItemCount = state.catalog.panelApps.size,
                ),
            )
        state.lastLayoutWidthPx = widthPx
        state.lastLayoutHeightPx = heightPx
        state.metricsState.value = placed.metrics
        state.layoutState.value = placed.layout
        if (!state.panelModeState.value && !state.dismissing) onLayoutApplied()
    }
}

/** 一次布局的输入：呼出时由设置、所在侧与目录决定。 */
internal data class CornerRadialLayoutRequest(
    val side: CornerSide,
    /** 交给几何计算的格数，已夹在 1..[RadialSlots.MAX_RADIAL_SLOTS]。 */
    val radialSlots: Int,
    val hitRangeDp: Int,
    val iconSizeDp: Int,
    val radiusPercent: Int,
    val panelItemCount: Int,
)

/** 一次布局的结果：菜单与面板的尺寸参数，以及菜单的扇形布局。 */
internal data class CornerRadialLayoutResult(
    val metrics: AdaptiveOverlayMetrics,
    val layout: RadialLayout,
)

/**
 * 布局换算：按窗口尺寸、密度与让位算出菜单与面板的尺寸参数，以及菜单的扇形布局。
 *
 * 尺寸计算在 AdaptiveOverlayGeometry 与 gesture/RadialGeometry；这里只按需读取宿主数据并组装结果。
 * 宿主数据一律经 lambda 传入，读到无效的尺寸或密度时不读取。
 */
internal class CornerRadialLayoutResolver(
    private val radialInsets: () -> OverlaySafeInsets,
    private val systemIconSize: () -> Float,
    private val fontScale: () -> Float,
) {
    /**
     * @param safeArea 面板的让位；菜单的让位由 [radialInsets] 另行读取。
     */
    fun resolve(
        widthPx: Int,
        heightPx: Int,
        safeArea: OverlaySafeInsets,
        density: Float,
        request: CornerRadialLayoutRequest,
    ): CornerRadialLayoutResult {
        val radialInsets = radialInsets()
        val safeWidth = RadialSlots.usableExtent(widthPx, radialInsets.left, radialInsets.right)
        val safeHeight = RadialSlots.usableExtent(heightPx, radialInsets.top, radialInsets.bottom)
        val metrics =
            AdaptiveOverlayGeometry.calculate(
                width = widthPx.toFloat(),
                height = heightPx.toFloat(),
                safeInsets = safeArea,
                systemIconSize = systemIconSize(),
                density = density,
                radialItemCount = request.radialSlots,
                radialHitRangeDp = request.hitRangeDp.toFloat(),
                radialIconSizeDp = request.iconSizeDp.toFloat(),
                radialRadiusPercent = request.radiusPercent,
                radialInsets = radialInsets,
                fontScale = fontScale(),
                panelItemCount = request.panelItemCount,
                anchorOnLeft = request.side == CornerSide.Left,
            )
        return CornerRadialLayoutResult(
            metrics = metrics,
            layout =
                RadialGeometry.layout(
                    side = request.side,
                    width = safeWidth,
                    height = safeHeight,
                    offsetX = radialInsets.left,
                    offsetY = radialInsets.top,
                    radius = metrics.radial.radius,
                    itemCount = request.radialSlots,
                ),
        )
    }
}
