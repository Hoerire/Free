package io.github.hoerire.free.window

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.content.Context
import android.content.res.Configuration
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.WindowInsets
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.AbstractComposeView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.config.RadialShimmer
import io.github.hoerire.free.gesture.CornerSide
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.logic.RadialExitMode
import io.github.hoerire.free.logic.RadialHitRules
import io.github.hoerire.free.logic.RadialReleaseTarget
import io.github.hoerire.free.platform.coloros.AppCatalogSnapshot
import io.github.hoerire.free.platform.coloros.RadialEntry
import io.github.hoerire.free.theme.CornerOverlayTheme
import androidx.lifecycle.LifecycleRegistry
import androidx.savedstate.SavedStateRegistryController
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.suspendCancellableCoroutine
import android.view.RoundedCorner
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap

@SuppressLint("ViewConstructor")
/**
 * 底角手势菜单浮层的 Compose 容器（运行在 system_server）。
 *
 * 职责：承载 Compose 内容与生命周期，把宿主的调用转成会话状态（[CornerRadialOverlayState]），并协调提交与收起。
 * 组合与动画在 [CornerRadialOverlayContent]，绘制在 [CornerRadialCanvas] 与 [CornerRadialItemPainter]，
 * 更多面板在 [CornerRadialMorePanel]，布局换算在 [CornerRadialLayoutResolver]，
 * 换算结果写入会话状态在 [CornerRadialOverlayLayout]；
 * 判断在 logic/RadialHitRules、logic/RadialSelectionTracker 与 logic/RadialEntryTiming。
 *
 * 提交时机（[dismissAnimated]）：松手当帧即回调 [Listener.onEntryCommitted]，
 * 不等收回动画；浮层随后自行淡出。取屏类工具由宿主
 * [removeOverlay][io.github.hoerire.free.platform.coloros.ColorOsFreeformOverlayHost]
 * 立即移除并通过两帧等待保证屏幕干净，因此不需要在此区分目标类型。
 *
 * 格数 = 应用数 + 1，最后一格固定是「更多」入口，不参与应用列表索引。
 */
internal class CornerRadialOverlayView(
    context: Context,
    private val listener: Listener,
    private val debug: (String) -> Unit = {},
) : AbstractComposeView(context), LifecycleOwner, SavedStateRegistryOwner, CornerRadialOverlayActions {
    interface Listener {
        fun onEntryCommitted(entry: RadialEntry)

        /**
         * 取消/超时的收起动画开始。
         *
         * 窗口级效果（背景模糊）跟着浮层一起淡出要用它：模糊挂在窗口上，宿主必须在退场
         * 动画的同一段时间里把它收掉，窗口移除时就不会出现"啪"一下的突变。
         */
        fun onBackdropExitStarted()

        /**
         * 入场动画真正开始（窗口已经把第一帧画出来）。
         *
         * 窗口级效果（背景模糊渐变）必须和它同一时刻起步：窗口还没参与合成时先跑动画，
         * 用户看到的就是"浮层一下子全展开、但从头到尾没有过渡"。
         */
        fun onEntryAnimationStarted(view: CornerRadialOverlayView)

        fun onMorePanelRequested()

        fun onDismissRequested()

        fun onCleanupFailed(throwable: Throwable)
    }

    private val lifecycleHost = CornerRadialOverlayLifecycle(this, this)
    private val state = CornerRadialOverlayState(debug)
    private val backdrop = CornerRadialBackdrop()
    private val firstFrame =
        CornerRadialFirstFrameGate(
            registerFrameCommit = { viewTreeObserver.registerFrameCommitCallback(it) },
            postDelayed = { action, delayMs -> postDelayed(action, delayMs) },
            removeCallbacks = { removeCallbacks(it) },
            shownAtUptime = { state.shownAtUptime },
            windowState = { "_shown_" + isShown + "_hw_" + isHardwareAccelerated + "_winvis_" + windowVisibility },
        )
    private val layoutResolver =
        CornerRadialLayoutResolver(
            radialInsets = { CornerRadialInsets.radial(appliedWindowInsets ?: rootWindowInsets) },
            systemIconSize = { cachedSystemIconSize },
            fontScale = { resources.configuration.fontScale },
        )
    private val itemPainter = CornerRadialItemPainter()
    private var appliedWindowInsets: WindowInsets? = null
    private val timeout = Runnable(::requestDismiss)

    override val lifecycle: Lifecycle
        get() = lifecycleHost.lifecycle

    override val savedStateRegistry: SavedStateRegistry
        get() = lifecycleHost.savedStateRegistry

    init {
        lifecycleHost.attachSavedState()
        setViewTreeLifecycleOwner(this)
        setViewTreeSavedStateRegistryOwner(this)
        lifecycleHost.onCreate()
        isFocusableInTouchMode = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    }

    fun setBackdropAlpha(alpha: Float) {
        state.backdropAlphaState.value = alpha.coerceIn(0f, 1f)
    }

    fun setHideMore(value: Boolean) {
        if (state.hideMore == value) return
        state.hideMore = value
        if (isAttachedToWindow) updateLayout()
    }

    fun updateRadialAppearance(next: AppCatalogSnapshot) {
        if (state.disposed || state.dismissing || state.panelModeState.value) return
        // 同批次应用只换图像：滑选途中既不能换目标，也不能重置入场动画。
        if (state.catalog.radialApps.map { it.target } != next.radialApps.map { it.target }) return
        state.radialImages.value = next.radialApps.map(::CornerRadialImage)
    }

    fun begin(
        side: CornerSide,
        catalog: AppCatalogSnapshot,
        x: Float,
        y: Float,
        hitRangeDp: Int = ModulePreferences.DEFAULT_RADIAL_HIT_RANGE_DP,
        iconSizeDp: Int = ModulePreferences.DEFAULT_RADIAL_ICON_SIZE_DP,
        radiusPercent: Int = ModulePreferences.DEFAULT_RADIAL_RADIUS_PERCENT,
        /** 展开/收回的动画时长（毫秒），由设置传入；背景效果的渐变也按它走。 */
        expandDurationMs: Int = ModulePreferences.DEFAULT_RADIAL_EXPAND_DURATION_MS,
        retractDurationMs: Int = ModulePreferences.DEFAULT_RADIAL_RETRACT_DURATION_MS,
        keepOpen: Boolean = false,
        hideMore: Boolean = ModulePreferences.DEFAULT_RADIAL_HIDE_MORE,
        shimmerEnabled: Boolean = ModulePreferences.DEFAULT_RADIAL_SHIMMER_ENABLED,
        shimmer: RadialShimmer = RadialShimmer(),
        /**
         * 只作为「更多」面板的背景层：不画菜单、不播入场动画、不挂菜单超时。
         *
         * 返回手势下拉跟底角菜单没有关系，不能借菜单的浮层来建面板；
         * 但面板仍需要一层窗口来承载退场与遮罩的让位，这一档就是那个空背景。
         */
        backdropOnly: Boolean = false,
    ) {
        check(!isAttachedToWindow) { "Overlay must be initialized before it is attached" }
        state.beginSession(
            side = side,
            catalog = catalog,
            x = x,
            y = y,
            hitRangeDp = hitRangeDp,
            iconSizeDp = iconSizeDp,
            radiusPercent = radiusPercent,
            expandDurationMs = expandDurationMs,
            retractDurationMs = retractDurationMs,
            keepOpen = keepOpen,
            hideMore = hideMore,
            shimmerEnabled = shimmerEnabled,
            shimmer = shimmer,
            backdropOnly = backdropOnly,
        )
        val (layoutWidth, layoutHeight) = resolvedLayoutSize()
        updateLayout(layoutWidth, layoutHeight, OverlaySafeInsets())
        removeCallbacks(timeout)
        // 面板背景由面板自己的状态机收场；菜单超时只属于手还没松开的菜单。
        if (!keepOpen && !backdropOnly) postDelayed(timeout, GESTURE_TIMEOUT_MS)
    }

    /**
     * 选中目标后的收拢动画：应用启动不等它，窗口移除推迟到动画播完。
     *
     * 时长取设置里的「收回时长」，取消路径也一样（两条路径的节奏一致）。
     * 取屏类工具要求屏幕立刻干净，协调器不会调用本方法（仍走立即移除）。
     */
    fun retractAnimated() {
        if (state.disposed || state.retracting.value) return
        when (state.exitMode) {
            RadialExitMode.Animated -> state.retracting.value = true
            RadialExitMode.ImmediateNoContent -> debug("SYSTEM_OVERLAY_RETRACT_IMMEDIATE_NO_CONTENT")
            RadialExitMode.ImmediateNoAnimation -> debug("SYSTEM_OVERLAY_RETRACT_IMMEDIATE_NO_ANIM")
        }
    }

    fun updateGesture(x: Float, y: Float): Int? {
        // 预览只展示：外部送进来的坐标一律不参与选格，避免出现选中光圈。
        if (state.previewModeState.value) return null
        state.latestX = x
        state.latestY = y
        state.fingerX.floatValue = x
        state.fingerY.floatValue = y
        if (state.panelModeState.value || state.dismissing) return state.selection.selectedIndex
        removeCallbacks(timeout)
        if (!state.keepOpen) postDelayed(timeout, GESTURE_TIMEOUT_MS)
        updateGestureFromLatestPoint()
        return state.selection.selectedIndex
    }

    /** 入场动画是否已经播完；没播完就抬手说明是误触，不该启动应用。 */
    fun isSettled(): Boolean = state.entrySettled

    /** 菜单显示时刻（uptimeMillis）；触摸窗口的静默窗口从这一刻起算。 */
    fun shownAtUptime(): Long = state.shownAtUptime

    /** 「保持挂起」：菜单停在屏幕上、等用户点选，而不是随抬手收起。 */
    fun isKeepOpen(): Boolean =
        RadialHitRules.isKeepOpen(state.keepOpen, state.panelModeState.value, state.dismissing)

    /**
     * 进入命中范围预览：菜单直接以展开终态常驻，等 [dismissPreview] 收起。
     *
     * 预览的生命周期由宿主掌控（拖动结束广播或预览超时），这里不挂手势超时；
     * 同时清掉任何残留的选中状态，保证拖动期间不会出现选中光圈。
     */
    fun showPreview(hitRadiusPx: Float) {
        if (state.disposed || state.dismissing) return
        state.previewModeState.value = true
        state.previewHitRadiusPxState.floatValue = hitRadiusPx.coerceAtLeast(0f)
        removeCallbacks(timeout)
        state.entrySettled = true
        state.selection.clearSelection()
        state.selectedIndexState.intValue = RadialHitRules.NO_SELECTION
    }

    /** 拖动中只更新命中半径并重绘，窗口与图标一概不重建。 */
    fun updatePreviewHitRadius(hitRadiusPx: Float) {
        if (state.disposed || !state.previewModeState.value || state.dismissing) return
        state.previewHitRadiusPxState.floatValue = hitRadiusPx.coerceAtLeast(0f)
        removeCallbacks(timeout)
    }

    /** 收起预览：与取消手势共用同一条收起动画，动画结束后由宿主移除窗口。 */
    fun dismissPreview() {
        if (state.disposed || !state.previewModeState.value) return
        dismissAnimated()
    }

    /** 当前是否为命中范围预览（含正在收起的预览）。 */
    fun isPreviewMode(): Boolean = state.previewModeState.value

    /** 预览是否已经进入收起动画：宿主据此决定是更新半径还是重建窗口。 */
    fun isPreviewDismissing(): Boolean =
        state.previewModeState.value && (state.dismissing || state.retracting.value)

    fun finishGesture() {
        val selection = state.selection.selectedIndex
        val apps = state.catalog.radialApps
        val selectionLabel = RadialHitRules.releaseLabel(selection, apps.size) { apps.getOrNull(it)?.label }
        debug(
            "SYSTEM_HIT_RELEASE_" + (selection ?: -1) + "_" + selectionLabel + "_HITRADIUS_" +
                RadialHitRules.tapEnterRadius(state.radialHitRangeDp, resources.displayMetrics.density).toInt() +
                "PX",
        )
        // 抬手即结束：保持挂起时入场放行之前的抬手只保留菜单，其余情况未选中时按是否保持挂起决定去留，选中则提交。
        commit(RadialHitRules.gestureReleaseTarget(selection, apps.size, state.keepOpen, state.entrySettled))
    }

    fun cancelGesture() = dismissAnimated()

    fun dismissAnimated() = dismissAnimated(entry = null)

    fun disposeOverlay(): Throwable? {
        if (state.disposed) return null
        state.disposed = true
        backdrop.cancelExit()
        // 入场动画若还挂在「等第一帧」上，随组合销毁一起放掉，不留一个不会再到来的挂起点。
        firstFrame.releaseWaiter()
        removeCallbacks(timeout)
        return lifecycleHost.dispose(releaseComposition = ::disposeComposition)
    }

    @Composable
    override fun Content() {
        CornerOverlayTheme {
            val metrics = state.metricsState.value
            val layout = state.layoutState.value
            if (metrics != null) {
                CornerRadialOverlayContent(
                    metrics = metrics,
                    layout = layout,
                    state = state,
                    listener = listener,
                    actions = this,
                    itemPainter = itemPainter,
                    hitDensity = { resources.displayMetrics.density },
                    windowDetail = { "_shown_" + isShown + "_winvis_" + windowVisibility },
                )
            }
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        // 帧率上限要等视图挂上窗口后才能设（API 35 起 View 自带这个 hint）。
        runCatching { setRequestedFrameRate(OVERLAY_MAX_FRAME_RATE) }
        if (!state.disposed) lifecycleHost.start()
        ModuleLog.debug("ANIM") {
            "ANIM_ATTACH_+" + (SystemClock.uptimeMillis() - state.shownAtUptime)
        }
        firstFrame.watch()
        post {
            if (!state.disposed && isAttachedToWindow) {
                performHapticFeedback(HapticFeedbackConstants.GESTURE_START)
            }
        }
    }

    override suspend fun awaitFirstCommittedFrame() = firstFrame.awaitFirstCommittedFrame()

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        ModuleLog.debug("ANIM") {
            "ANIM_WINDOW_VIS_" + visibility + "_+" + (SystemClock.uptimeMillis() - state.shownAtUptime)
        }
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        ModuleLog.debug("ANIM") {
            "ANIM_AGG_" + isVisible + "_+" + (SystemClock.uptimeMillis() - state.shownAtUptime)
        }
    }

    override fun onDetachedFromWindow() {
        val failure = disposeOverlay()
        super.onDetachedFromWindow()
        if (failure != null) listener.onCleanupFailed(failure)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (oldw == 0 || (oldw == w && oldh == h)) {
            updateLayout()
            return
        }
        requestDismiss()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        updateLayout()
    }

    override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
        appliedWindowInsets = insets
        val result = super.onApplyWindowInsets(insets)
        updateLayout()
        return result
    }

    override fun dispatchKeyEventPreIme(event: KeyEvent): Boolean =
        if (handleBack(event)) true else super.dispatchKeyEventPreIme(event)

    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        if (handleBack(event)) true else super.dispatchKeyEvent(event)

    /** 返回键只在更多面板模式下生效：抬键时请求收起。 */
    private fun handleBack(event: KeyEvent): Boolean {
        if (!state.panelModeState.value || event.keyCode != KeyEvent.KEYCODE_BACK) return false
        if (event.action == KeyEvent.ACTION_UP) requestDismiss()
        return true
    }

    private fun updateLayout() {
        if (width <= 0 || height <= 0 || state.disposed) return
        updateLayout(width, height, CornerRadialInsets.panel(appliedWindowInsets ?: rootWindowInsets))
    }

    /** 布局用的窗口尺寸；取法见 [CornerRadialOverlayLayout.resolveSize]。 */
    private fun resolvedLayoutSize(): Pair<Int, Int> =
        CornerRadialOverlayLayout.resolveSize(state, width, height) { resources.displayMetrics }

    private fun updateLayout(widthPx: Int, heightPx: Int, safeArea: OverlaySafeInsets) {
        CornerRadialOverlayLayout.update(
            state = state,
            layoutResolver = layoutResolver,
            widthPx = widthPx,
            heightPx = heightPx,
            safeArea = safeArea,
            density = { resources.displayMetrics.density },
            onLayoutApplied = {
                if (!state.panelModeState.value && !state.dismissing) updateGestureFromLatestPoint()
            },
        )
    }

    /**
     * 当前可用于命中判定的展开进度（0..1），与绘制共用 RadialEntryMotion 的半径曲线。
     * 何时取满半径、何时取 0 由 logic/RadialHitRules.hitProgress 决定；半径曲线只按需采样。
     */
    private fun currentRadialProgress(): Float =
        RadialHitRules.hitProgress(
            animationsEnabled = state.exitAnimationsEnabled,
            exiting = state.retracting.value || state.dismissing,
            radialProgress = {
                RadialEntryMotion.sample(state.entryProgress.value).radialProgress.coerceIn(0f, 1f)
            },
        )

    private fun updateGestureFromLatestPoint() {
        // 预览只展示，不参与选格，也不产生震动反馈。
        if (state.previewModeState.value) return
        val metrics = state.metricsState.value ?: return
        val selectionBefore = state.selection.selectedIndex
        state.selection.update(
            layout = state.layoutState.value,
            x = state.latestX,
            y = state.latestY,
            enterRadius = metrics.radial.selectionEnterRadius,
            keepRadius = metrics.radial.selectionKeepRadius,
            hitProgress = ::currentRadialProgress,
            entrySettled = state.entrySettled,
            labelOf = { state.catalog.radialApps.getOrNull(it)?.label },
            nowUptimeMs = { SystemClock.uptimeMillis() },
            onInwardCancel = {
                state.selectedIndexState.intValue = RadialHitRules.NO_SELECTION
                dismissAnimated()
            },
            tick = { performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) },
        )
        // 选中光圈的状态只在换格时写入。交给「更多」面板时选中格已清空而光圈状态保留，
        // 此后一次未命中的重判不得把光圈状态清成未选中，否则光圈会在交接淡出之前消退。
        val selectionAfter = state.selection.selectedIndex
        if (selectionAfter != selectionBefore) {
            state.selectedIndexState.intValue = selectionAfter ?: RadialHitRules.NO_SELECTION
        }
    }

    override fun onEntryAnimationStarted() {
        listener.onEntryAnimationStarted(this)
    }

    override fun showMorePanel() {
        if (state.dismissing || state.panelModeState.value) return
        // 光圈保留到交接淡出结束：这里只清空选中格，选中光圈的状态不动。
        state.selection.clearSelection()
        state.handoffEntryProgress.floatValue = state.entryProgress.value
        state.handoffLayoutState.value = state.layoutState.value
        state.handoffMetricsState.value = state.metricsState.value?.radial
        removeCallbacks(timeout)
        listener.onMorePanelRequested()
    }

    /** 当前是否处于内建「更多」面板模式。 */
    fun isPanelMode(): Boolean = state.panelModeState.value

    /**
     * 当前浮层是否在承载「更多」面板（原生面板的背景层或内建面板）。
     *
     * 宿主用它区分「菜单浮层」与「面板背景」：关闭底角手势、修改设置时只能收掉菜单，
     * 面板自己的状态机还没结束就不能把窗口拆掉。
     */
    fun isPanelHost(): Boolean = state.panelModeState.value || state.backdropOnlyState.value

    fun showBuiltInMorePanel() {
        if (state.disposed || !isAttachedToWindow) return
        state.backdropOnlyState.value = false
        state.panelModeState.value = true
        removeCallbacks(timeout)
        postDelayed(timeout, PANEL_TIMEOUT_MS)
        requestFocus()
    }

    fun retainBackdropForPanel() {
        // 面板一旦接管，菜单的自动收起超时就该停：原生面板开着超过这个时长时，
        // 超时会把背景窗口先收掉，面板还在，退场与遮罩让位就断了。
        removeCallbacks(timeout)
        backdrop.retain()
        state.backdropOnlyState.value = true
    }

    fun beginBackdropExit() {
        if (state.disposed || !state.backdropOnlyState.value) return
        backdrop.beginExit()
    }

    fun hideBackdropAfterFrame(onHidden: () -> Unit) {
        backdrop.cancelExit()
        if (state.disposed || !isAttachedToWindow) {
            onHidden()
            return
        }
        // 得等透明的那一帧真正提交，截图类工具才能动；只看状态变量变了不算数。
        when {
            isHardwareAccelerated -> viewTreeObserver.registerFrameCommitCallback { post { onHidden() } }
            else -> postOnAnimation { postOnAnimation { onHidden() } }
        }
        backdrop.hide()
        invalidate()
    }

    /**
     * 收起菜单。
     *
     * @param entry 不为空时先提交该格：协调器据此决定立即移除窗口，或调用 [retractAnimated] 播完缩回再移除。
     */
    override fun dismissAnimated(entry: RadialEntry?) {
        if (state.dismissing || state.disposed) return
        state.dismissing = true
        removeCallbacks(timeout)
        // 松手当帧就把目标交出去，不等收回动画：
        // 应用与快捷方式让浮层自己淡出；取屏类工具由宿主立刻 removeViewImmediate，
        // 再等两帧后屏幕已经是干净的，不必为动画多等一段收回时长。
        if (entry != null) {
            // 协调器在这里决定：取屏工具或动画关闭时立即移除；应用与快捷方式调 retractAnimated()
            // 播完缩回再移除（启动本身已经并行开始）。
            listener.onEntryCommitted(entry)
            if (state.disposed) return
            if (!state.retracting.value) completeRadialExit()
            return
        }
        when (state.exitMode) {
            RadialExitMode.Animated -> {
                // 取消：播原路缩回动画，播完由组合层通知宿主移除；先让宿主挂上模糊淡出。
                listener.onBackdropExitStarted()
                state.retracting.value = true
            }
            RadialExitMode.ImmediateNoContent -> {
                debug("SYSTEM_OVERLAY_DISMISS_IMMEDIATE_NO_CONTENT")
                completeRadialExit()
            }
            RadialExitMode.ImmediateNoAnimation -> {
                debug("SYSTEM_OVERLAY_DISMISS_IMMEDIATE_NO_ANIM")
                completeRadialExit()
            }
        }
    }

    /** 执行抬手或点选得到的动作；保持挂起时停掉手势超时，并清掉入场放行之前扫过的选中格。 */
    override fun commit(target: RadialReleaseTarget) {
        when (target) {
            RadialReleaseTarget.KeepOpen -> {
                // 带着选中格走到这里只会是入场放行之前的抬手（见 logic/RadialHitRules.gestureReleaseTarget）：
                // 那一格不是挑定的，选中格与光圈一并清掉，菜单不带选中地等用户点选；
                // 只停掉超时而留着选中格，光圈会一直亮在这一格上，像是已经替用户选好了。
                if (state.selection.selectedIndex != null) {
                    debug("SYSTEM_HIT_RELEASE_EARLY_KEEP_OPEN")
                    state.selection.clearSelection()
                    state.selectedIndexState.intValue = RadialHitRules.NO_SELECTION
                }
                removeCallbacks(timeout)
            }
            RadialReleaseTarget.Dismiss -> dismissAnimated()
            is RadialReleaseTarget.Commit -> dismissAnimated(state.catalog.radialApps[target.index])
            RadialReleaseTarget.MorePanel -> showMorePanel()
        }
    }

    override fun completeRadialExit() {
        if (state.dismissNotified || state.disposed) return
        // 收起只有一个出口：通知宿主移除窗口。
        // 选中目标的启动已在 dismissAnimated 里交给宿主。
        requestDismiss()
    }

    override fun resetPanelTimeout() {
        if (!state.panelModeState.value || state.disposed) return
        removeCallbacks(timeout)
        postDelayed(timeout, PANEL_TIMEOUT_MS)
    }

    override fun requestDismiss() {
        if (state.dismissNotified || state.disposed) return
        state.dismissNotified = true
        removeCallbacks(timeout)
        listener.onDismissRequested()
    }

    /** 系统大图标尺寸：布局每次都会问一次，取到后缓存，避免反复获取服务。 */
    private val cachedSystemIconSize: Float by lazy {
        try {
            context
                .getSystemService(ActivityManager::class.java)
                ?.launcherLargeIconSize
                ?.toFloat()
                ?: 0f
        } catch (_: RuntimeException) {
            0f
        }
    }

    private companion object {
        /**
         * 浮层请求的刷新率上限：流光每帧都在动，交给系统按内容猜会掉到 120 甚至 60；
         * 显式要 165Hz，165Hz 屏上的旋转轨迹才能跑满。
         */
        const val OVERLAY_MAX_FRAME_RATE = 165f

        const val GESTURE_TIMEOUT_MS = 5_000L
        const val PANEL_TIMEOUT_MS = 15_000L
    }
}

/**
 * 浮层的生命周期与状态保存注册表：Compose 的组合要求视图树里有 LifecycleOwner 与 SavedStateRegistryOwner。
 *
 * 清理按「停止、释放组合、销毁」的顺序执行。某一步抛出异常不中断后续步骤，
 * 全部异常汇总成一个返回给调用方。
 *
 * @param owner 视图；注册表以它作为生命周期与状态保存的持有者。
 */
internal class CornerRadialOverlayLifecycle(
    owner: LifecycleOwner,
    savedStateOwner: SavedStateRegistryOwner,
) {
    private val registry = LifecycleRegistry(owner)
    private val savedStateController = SavedStateRegistryController.create(savedStateOwner)

    val lifecycle: Lifecycle
        get() = registry

    val savedStateRegistry: SavedStateRegistry
        get() = savedStateController.savedStateRegistry

    /** 附上状态保存注册表并恢复空状态；在视图把自己登记为视图树的持有者之前调用。 */
    fun attachSavedState() {
        savedStateController.performAttach()
        savedStateController.performRestore(null)
    }

    /** 进入 CREATED；在视图把自己登记为视图树的持有者之后调用。 */
    fun onCreate() {
        registry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
    }

    /** 进入 STARTED；已经处于 STARTED 或更晚的状态时不重复迁移。 */
    fun start() {
        if (registry.currentState.isAtLeast(Lifecycle.State.STARTED)) return
        registry.handleLifecycleEvent(Lifecycle.Event.ON_START)
    }

    /**
     * 停止、释放组合并销毁。
     *
     * @param releaseComposition 释放 Compose 组合，由视图提供。
     */
    fun dispose(releaseComposition: () -> Unit): Throwable? {
        var failure: Throwable? = null
        fun attempt(step: () -> Unit) {
            try {
                step()
            } catch (caught: RuntimeException) {
                failure = mergeCleanupFailure(failure, caught)
            } catch (error: LinkageError) {
                failure = mergeCleanupFailure(failure, error)
            }
        }
        attempt {
            if (registry.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                registry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
            }
        }
        attempt(releaseComposition)
        attempt {
            if (registry.currentState != Lifecycle.State.DESTROYED) {
                registry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
            }
        }
        return failure
    }

    /** 合并清理过程中的异常：已有异常时把后来的异常挂为 suppressed。 */
    private fun mergeCleanupFailure(
        current: Throwable?,
        next: Throwable,
    ): Throwable =
        current?.also { previous -> previous.addSuppressed(next) } ?: next
}

/**
 * 等浮层的第一帧真正提交：入场动画以它为起点。
 *
 * 从应用返回桌面、收起键盘这类转场里，新加入的浮层窗口要等转场结束才参与合成。入场动画若从组合完成
 * 就开始计时，这段时间会被计入，浮层出现时已经展开完。窗口在转场里被挂着时 ViewRootImpl 不会绘制
 * （表面还没有效），所以帧提交回调恰好落在浮层真正出现在屏幕上的那一帧。
 *
 * @param shownAtUptime 浮层显示的时刻，只用于诊断日志。
 * @param windowState 窗口可见状态的描述，只用于诊断日志。
 */
internal class CornerRadialFirstFrameGate(
    private val registerFrameCommit: (Runnable) -> Unit,
    private val postDelayed: (Runnable, Long) -> Unit,
    private val removeCallbacks: (Runnable) -> Unit,
    private val shownAtUptime: () -> Long,
    private val windowState: () -> String,
) {
    /** 窗口真正把第一帧画进表面（并交给合成）的时刻；0 表示还没画出来。 */
    private var firstFrameCommittedAt = 0L

    /** 等第一帧画出来的协程；窗口还没参与合成时入场动画先挂在这里。 */
    private var waiter: CancellableContinuation<Unit>? = null

    /** 盯住第一帧提交；取不到回调（旧系统或非常规窗口）时，等待方由上限超时放行。 */
    fun watch() {
        try {
            registerFrameCommit(Runnable { onFirstFrameCommitted() })
        } catch (_: Throwable) {
            // 取不到帧提交回调时不做处理：等待方由 awaitFirstCommittedFrame 的上限超时放行。
        }
    }

    private fun onFirstFrameCommitted() {
        val timestamp = SystemClock.uptimeMillis()
        if (firstFrameCommittedAt == 0L) {
            firstFrameCommittedAt = timestamp
            ModuleLog.debug("ANIM") {
                "ANIM_FIRST_FRAME_COMMIT_+" + (timestamp - shownAtUptime()) + windowState()
            }
        }
        val pending = waiter
        waiter = null
        if (pending != null && pending.isActive) pending.resume(Unit)
    }

    /**
     * 挂到第一帧提交为止（最多等 [ENTRY_VISIBILITY_WAIT_CAP_MS]）。
     *
     * 用挂起而不是轮询：帧时钟在窗口不可见时可能被暂停，轮询会跟着停摆。
     */
    suspend fun awaitFirstCommittedFrame() {
        if (firstFrameCommittedAt != 0L) return
        suspendCancellableCoroutine<Unit> { continuation ->
            waiter = continuation
            val cap = Runnable {
                if (waiter === continuation) waiter = null
                ModuleLog.debug("ANIM") {
                    "ANIM_ENTRY_WAIT_TIMEOUT_+" + (SystemClock.uptimeMillis() - shownAtUptime())
                }
                if (continuation.isActive) continuation.resume(Unit)
            }
            postDelayed(cap, ENTRY_VISIBILITY_WAIT_CAP_MS)
            continuation.invokeOnCancellation {
                removeCallbacks(cap)
                if (waiter === continuation) waiter = null
            }
        }
    }

    /** 组合销毁时放掉挂起中的等待，不留一个不会再到来的挂起点。 */
    fun releaseWaiter() {
        waiter = null
    }

    private companion object {
        /** 等第一帧的上限（毫秒）：再久也不等，让动画起步也比把浮层冻在零进度好。 */
        const val ENTRY_VISIBILITY_WAIT_CAP_MS = 1200L
    }
}

/**
 * 浮层对系统让位的换算：菜单与面板各用一套口径。
 *
 * 菜单属于底角手势本身，系统手势保留区与屏幕圆角不是它的绘制边距，只避让实际的系统栏、缺口和键盘，
 * 正常竖屏下圆心落在物理侧边与导航栏顶边。面板是整页内容，还要避开系统手势保留区与屏幕圆角。
 */
internal object CornerRadialInsets {
    /** 菜单的让位；[source] 为空（窗口还没有任何 inset）时不让位。 */
    fun radial(source: WindowInsets?): OverlaySafeInsets {
        val insets =
            source?.getInsets(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime(),
            ) ?: return OverlaySafeInsets()
        return OverlaySafeInsets(
            left = insets.left.toFloat(),
            top = insets.top.toFloat(),
            right = insets.right.toFloat(),
            bottom = insets.bottom.toFloat(),
        )
    }

    /** 面板的让位：在菜单的让位之外加上系统手势保留区与屏幕圆角。 */
    fun panel(source: WindowInsets?): OverlaySafeInsets {
        val drawingInsets =
            source?.getInsets(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime(),
            ) ?: return OverlaySafeInsets()
        val gestureInsets =
            source.getInsets(
                WindowInsets.Type.systemGestures() or WindowInsets.Type.mandatorySystemGestures(),
            )
        fun radiusAt(position: Int): Int = source.getRoundedCorner(position)?.radius ?: 0
        val left = maxOf(drawingInsets.left, gestureInsets.left).toFloat()
        val top =
            maxOf(
                drawingInsets.top,
                gestureInsets.top,
                radiusAt(RoundedCorner.POSITION_TOP_LEFT),
                radiusAt(RoundedCorner.POSITION_TOP_RIGHT),
            ).toFloat()
        val right = maxOf(drawingInsets.right, gestureInsets.right).toFloat()
        val bottom =
            maxOf(
                drawingInsets.bottom,
                gestureInsets.bottom,
                radiusAt(RoundedCorner.POSITION_BOTTOM_LEFT),
                radiusAt(RoundedCorner.POSITION_BOTTOM_RIGHT),
            ).toFloat()
        return OverlaySafeInsets(left = left, top = top, right = right, bottom = bottom)
    }
}

/**
 * 菜单一格的绘制用位图：圆形图标、角标，以及这一格图形占外框的比例。
 *
 * 图标在绘制侧再裁一次圆：目录那份可能来自缓存或旧的塑形结果，这里保证交给 Canvas 的位图一定是圆的。
 */
internal class CornerRadialImage(entry: RadialEntry) {
    /**
     * 图标位图可能为空或全透明：裁圆与量内容占比都可能触发库内的参数校验失败。
     * 目录尚未就绪时不能让整个浮层随之失效，因此失败时回落到原始位图。
     */
    val icon: ImageBitmap =
        (runCatching { IconContentMetrics.circular(entry.icon) }.getOrNull() ?: entry.icon).asImageBitmap()
    val badge: ImageBitmap? = runCatching { entry.badge?.asImageBitmap() }.getOrNull()
    val badgeLeftOffsetFraction: Float = entry.badgeLeftOffsetFraction

    /** 这一格的图形占外框多大：「更多」圆盘据此对齐到同一视觉直径。 */
    val contentRatio: Float =
        if (entry.iconContentRatio > 0f) {
            entry.iconContentRatio
        } else {
            runCatching { IconContentMetrics.contentDiameterRatio(entry.icon) }.getOrDefault(1f)
        }
}
