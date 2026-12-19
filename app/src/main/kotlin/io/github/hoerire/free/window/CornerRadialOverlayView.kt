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
import io.github.hoerire.free.logic.RadialHitRules
import io.github.hoerire.free.logic.RadialReleaseTarget
import io.github.hoerire.free.logic.RadialSlots
import io.github.hoerire.free.platform.coloros.AppCatalogSnapshot
import io.github.hoerire.free.platform.coloros.RadialEntry
import io.github.hoerire.free.ui.theme.CornerOverlayTheme

@SuppressLint("ViewConstructor")
/**
 * 底角手势菜单浮层的 Compose 容器（运行在 system_server）。
 *
 * 职责：承载 Compose 内容与生命周期，把宿主的调用转成会话状态（[CornerRadialOverlayState]），并协调提交与收起。
 * 组合与动画在 [CornerRadialOverlayContent]，绘制在 [CornerRadialCanvas] 与 [CornerRadialItemPainter]，
 * 更多面板在 [CornerRadialMorePanel]，布局换算在 [CornerRadialLayoutResolver]；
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
        if (!state.exitAnimationsEnabled) return
        state.retracting.value = true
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
        // 抬手即结束：保持挂起模式下未选中时不收起，其余情况未选中则收起。
        commit(RadialHitRules.releaseTarget(selection, apps.size, state.keepOpen))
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

    /** 布局用的窗口尺寸：优先取当前视图尺寸，其次取上次成功布局的尺寸，最后回落到屏幕尺寸。 */
    private fun resolvedLayoutSize(): Pair<Int, Int> {
        if (width > 0 && height > 0) return width to height
        if (state.lastLayoutWidthPx > 0 && state.lastLayoutHeightPx > 0) {
            return state.lastLayoutWidthPx to state.lastLayoutHeightPx
        }
        val displayMetrics = resources.displayMetrics
        val fallbackWidth = if (displayMetrics.widthPixels > 0) displayMetrics.widthPixels else 0
        val fallbackHeight = if (displayMetrics.heightPixels > 0) displayMetrics.heightPixels else 0
        return fallbackWidth to fallbackHeight
    }

    private fun updateLayout(widthPx: Int, heightPx: Int, safeArea: OverlaySafeInsets) {
        if (state.disposed) return
        val rawRadialSlots = RadialSlots.count(state.catalog.radialApps.size, state.hideMore)
        // 目录为空且隐藏了「更多」入口时没有任何可画的格子，不再往下算：
        // RadialIconGeometry.fit 的参数校验只接受 1..8 格。
        if (RadialSlots.isEmpty(rawRadialSlots, state.backdropOnlyState.value)) {
            state.metricsState.value = null
            state.layoutState.value = CornerRadialOverlayState.EMPTY_LAYOUT
            return
        }
        val density = resources.displayMetrics.density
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
        if (!state.panelModeState.value && !state.dismissing) updateGestureFromLatestPoint()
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
        if (state.exitAnimationsEnabled) {
            // 取消：播一段原路缩回的动画，播完在组合层通知宿主移除窗口。
            // 先让宿主把窗口级效果（背景模糊）挂到同一条时间线上。
            listener.onBackdropExitStarted()
            state.retracting.value = true
            return
        }
        // 系统关闭动画：直接收场（窗口由宿主在回调里立刻移除）。
        completeRadialExit()
    }

    /** 执行抬手或点选得到的动作；保持挂起时未选中只停掉手势超时。 */
    override fun commit(target: RadialReleaseTarget) {
        when (target) {
            RadialReleaseTarget.KeepOpen -> removeCallbacks(timeout)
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
