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
