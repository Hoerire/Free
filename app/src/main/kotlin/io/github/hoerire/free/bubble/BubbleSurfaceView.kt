package io.github.hoerire.free.bubble

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.DecelerateInterpolator
import io.github.hoerire.free.logic.BubbleSurfaceCurves
import io.github.hoerire.free.logic.BubbleSurfacePermits
import io.github.hoerire.free.log.ModuleLog

/**
 * 通知气泡的视图入口：对外提供展示、外观、停留与收起的调用，并把触摸与绘制转交给协作类。
 *
 * 绘制与图标、角标的过渡见 [BubbleSurfacePainter]，装饰动效见 [BubbleSurfaceMotion]，
 * 窗口位置迁移见 [BubbleSurfaceDocking]，触摸识别与拖动见 [BubbleSurfaceGesture]，
 * 窗口参数与屏幕范围见 [BubbleSurfaceWindow]。各协作类共用一份 [BubbleSurfaceState]；
 * 纯判断写在 logic/，本实现只按视图的生命周期把它们接线。
 */
@SuppressLint("ViewConstructor")
internal class BubbleSurfaceView(
    context: Context,
    private val visual: BubbleVisualConfig,
) : View(context) {

    private val state: BubbleSurfaceState
    private val mainHandler = Handler(Looper.getMainLooper())
    private val window: BubbleSurfaceWindow
    private val painter: BubbleSurfacePainter
    private val motion: BubbleSurfaceMotion
    private val docking: BubbleSurfaceDocking
    private val gesture: BubbleSurfaceGesture
    private val touchSlop: Int

    private var clickAction: (() -> Unit)? = null
    private var dismissingAction: (() -> Unit)? = null
    private var dismissedAction: (() -> Unit)? = null
    private var configurationChangedAction: (() -> Unit)? = null
    private var dismissValidator: (() -> Boolean)? = null

    private val timeoutAction = Runnable { handleTimeout() }

    private val attached: Boolean get() = state.attached
    private val dismissing: Boolean get() = state.dismissing
    private val bursting: Boolean get() = state.bursting
    private val dockedEdge: Int get() = state.dockedEdge
    private val timeoutDimmed: Boolean get() = state.timeoutDimmed

    init {
        state = BubbleSurfaceState(
            mainAnimationContinuous = visual.continuousMotion(),
            darkMode = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES,
        )

        val iconScale = clampIconPercent(visual.iconSizePercent()) / 100f
        val badgeSizeScale = BubbleBadgeGeometry.scaleForPercent(visual.badgeSizePercent())
        state.bubbleScale = clampBubblePercent(visual.bubbleSizePercent()) / 100f
        state.designSize = dp(BubbleGeometry.VIEW_DP)
        state.viewSize = BubbleGeometry.windowSizePx(state.designSize, state.bubbleScale)
        isClickable = true
        isFocusable = false
        contentDescription = "打开通知小窗"
        setLayerType(View.LAYER_TYPE_HARDWARE, null)

        touchSlop = ViewConfiguration.get(context).scaledTouchSlop
        val density: () -> Float = { resources.displayMetrics.density }
        window = BubbleSurfaceWindow(context, state, density)
        window.resolvePosition(visual)

        painter = BubbleSurfacePainter(this, state, density, iconScale, badgeSizeScale)
        motion = BubbleSurfaceMotion(this, state, mainHandler, density)
        docking = BubbleSurfaceDocking(
            view = this, state = state, window = window, motion = motion,
            mainHandler = mainHandler,
            enterTimeoutDim = { startTimeoutDim() },
            density = density,
        )
        gesture = BubbleSurfaceGesture(
            view = this, state = state, window = window, motion = motion, docking = docking,
            mainHandler = mainHandler, touchSlop = touchSlop, timeoutAction = timeoutAction,
            restoreFromTimeoutDim = { restoreFromTimeoutDim() },
            onDismissing = { beginDismissing() },
            removeImmediately = { removeImmediately() },
            density = density,
        )
    }

    private fun clampIconPercent(percent: Int): Int = Math.max(
        BubbleMetrics.MIN_ICON_SIZE_PERCENT,
        Math.min(BubbleMetrics.MAX_ICON_SIZE_PERCENT, percent),
    )

    private fun clampBubblePercent(percent: Int): Int = Math.max(
        BubbleMetrics.MIN_BUBBLE_SIZE_PERCENT,
        Math.min(BubbleMetrics.MAX_BUBBLE_SIZE_PERCENT, percent),
    )

    // ---- 外观 ----

    fun setIcon(icon: Drawable?) = painter.setIcon(icon)

    fun setIconAnimated(nextIcon: Drawable?) = painter.setIconAnimated(nextIcon)

    fun setAppBadge(nextIcon: Drawable?) = painter.setAppBadge(nextIcon)

    fun setStackCount(count: Int) = painter.setStackCount(count)

    /** 内容卡被吸收时的轻微回缩反馈。 */
    fun playPreviewAbsorb() {
        if (!attached || dismissing || bursting) return
        animate().cancel()
        motion.restoreVisibleAlpha()
        animate().scaleX(0.92f).scaleY(1.07f).setDuration(130L)
            .withEndAction {
                animate().scaleX(1f).scaleY(1f)
                    .setDuration(190L).start()
            }.start()
    }

    /**
     * 设置实时变化时同步外观：大小、图标大小与装饰动效。
     *
     * 滑条改动必须立即作用于当前气泡，不能等下一气泡才生效。
     * 大小变化必须连窗口一起改：绘制坐标系是固定的 designSize，缩放只体现在窗口边长上。
     */
    fun applyAppearance(bubblePercent: Int, iconPercent: Int, continuousMotion: Boolean) {
        painter.applyIconScale(clampIconPercent(iconPercent) / 100f)
        if (state.mainAnimationContinuous != continuousMotion) {
            state.mainAnimationContinuous = continuousMotion
            // 关掉常驻动效时把已经在跑的呼吸/色散收回去，避免停在半透明中间态。
            if (!continuousMotion) {
                motion.stopBreathingAnimation()
                motion.stopDockBreathing()
                motion.restoreVisibleAlpha()
            } else if (attached && !dismissing) {
                if (dockedEdge != 0) {
                    motion.startDockBreathing()
                } else if (!timeoutDimmed) {
                    motion.startBreathingAnimation()
                }
            }
        }
        window.resize(this, clampBubblePercent(bubblePercent) / 100f)
    }

    fun applyBadgeSizePercent(percent: Int) =
        painter.applyBadgeSizeScale(BubbleBadgeGeometry.scaleForPercent(percent))

    fun setStackExpanded(expanded: Boolean) {
        painter.animateStackBadge(expanded)
        // 展开的扇环占满屏幕，源气泡在此期间冻结：不做落地回弹、
        // 不做环绕装饰，也不自动收起。
        if (expanded) {
            motion.stopLandingAnimation()
            mainHandler.removeCallbacks(timeoutAction)
            return
        }
        mainHandler.removeCallbacks(timeoutAction)
        if (BubbleSurfacePermits.isFloatingActive(attached, dismissing, dockedEdge != 0)) {
            if (!state.landingSuppressed) motion.repeatLandingAfter(700L)
            if (BubbleSurfacePermits.hasPendingTimeout(state.timeoutSuspended, state.timeoutSeconds)) {
                mainHandler.postDelayed(timeoutAction, state.timeoutSeconds * 1000L)
            }
        }
    }

    // ---- 回调 ----

    fun setOnExpandGestureAction(action: (() -> Unit)?) = gesture.setOnExpandGestureAction(action)

    fun setOnClickAction(action: (() -> Unit)?) {
        clickAction = action
    }

    /**
     * 视图开始收起（到点/下甩到底/外部 dismiss）时回调，早于退场动画。
     *
     * 协调器据此进入 Dismissing：退场动画期间新到达的条目只入队，不更新将死窗口；
     * 没有这个起点信号，动画期间到达的新条目会被收起完成回调按队首误删。
     */
    fun setOnDismissingAction(action: (() -> Unit)?) {
        dismissingAction = action
    }

    fun setOnDismissedAction(action: (() -> Unit)?) {
        dismissedAction = action
    }

    fun setOnPositionChangedListener(listener: PositionListener?) = window.setOnPositionChangedListener(listener)

    fun setOnDragStartedAction(action: (() -> Unit)?) = gesture.setOnDragStartedAction(action)

    fun setOnBottomDismissAction(action: (() -> Unit)?) = gesture.setOnBottomDismissAction(action)

    fun setOnConfigurationChangedAction(action: (() -> Unit)?) {
        configurationChangedAction = action
    }

    fun setOnLayoutChangedAction(action: (() -> Unit)?) = docking.setOnLayoutChangedAction(action)

    fun setOnLongPressAction(action: (() -> Unit)?) = gesture.setOnLongPressAction(action)

    fun setAutoDismissValidator(validator: (() -> Boolean)?) {
        dismissValidator = validator
    }

    fun setOnSwipeListener(listener: SwipeListener?) = gesture.setOnSwipeListener(listener)

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // 旋转会改变窗口尺寸与系统栏内边距：按新方向重新解析落点，
        // 不要沿用旧边界。
        if (!attached || window.windowManager == null || dismissing) return
        val previousDock = dockedEdge
        mainHandler.postDelayed({
            if (!attached || dismissing) return@postDelayed
            try {
                window.resolvePosition(visual)
                                // 贴边是物理边缘的选择，方向切换时带给当前气泡；
                // 但不要在 SystemUI 的配置回调里写远端偏好——
                // 部分 ROM 上这会直接重启 SystemUI。
                if (previousDock != 0) {
                    state.dockState = state.dockState.withEdge(previousDock)
                    window.dockHorizontally()
                }
                window.updateLayout(this)
                if (dockedEdge != 0) motion.startDockBreathing()
                configurationChangedAction?.invoke()
            } catch (ignored: Throwable) {
                // SystemUI 重建显示上下文时，WindowMetrics 会短暂非法。
                // 此时保持现有窗口不动。
            }
        }, 80L)
    }

    // ---- 位置查询与落点 ----

    fun getWindowBounds(): Rect = window.getWindowBounds()

    /** 可见主体气泡的边界（不含浮层的透明内边距）。 */
    fun getCoreBounds(): Rect = window.getCoreBounds()

    /** 玻璃圆在屏幕坐标系里的边界，而不是请求的窗口原点。 */
    fun previewAnchorBounds(): Rect {
        if (!isLaidOut || !isAttachedToWindow) return getCoreBounds()
        val location = IntArray(2)
        getLocationOnScreen(location)
        val radius = dp(BubbleGeometry.CORE_RADIUS_DP) * state.bubbleScale
        val center = state.designSize * state.bubbleScale / 2f
        val circle = RectF(
            center - radius, center - radius,
            center + radius, center + radius,
        )
        // 上面拿到的屏幕原点已经包含 View 变换；
        // 这里只映射相对该原点的偏移，并带上缩放动画。
        val origin = floatArrayOf(0f, 0f)
        matrix.mapPoints(origin)
        matrix.mapRect(circle)
        circle.offset(location[0] - origin[0], location[1] - origin[1])
        return Rect(
            Math.round(circle.left), Math.round(circle.top),
            Math.round(circle.right), Math.round(circle.bottom),
        )
    }

    fun isDocked(): Boolean = dockedEdge != 0

    fun getDockEdge(): Int = dockedEdge

    fun isAttached(): Boolean = attached

    fun applyRuntimePosition(x: Int, y: Int, edge: Int) = window.applyRuntimePosition(x, y, edge)

    fun applyPersistedPosition(xPercent: Int, yPercent: Int, edge: Int) =
        window.applyPersistedPosition(xPercent, yPercent, edge)

    /**
     * 临时通知的设置：让气泡保持浮动、不吸附屏幕边缘。
     * 必须在窗口挂出之前调用也安全（协调器 showHead 会在 show() 之前配置气泡），
     * 否则 WindowManager.updateViewLayout 会抛异常、把 SystemUI 一起带走。
     */
    fun setDockingEnabled(enabled: Boolean) {
        state.dockingAllowed = enabled
        if (enabled || dockedEdge == 0) return
        state.dockState = state.dockState.withEdge(0)
        motion.stopDockBreathing()
        alpha = 1f
        window.releaseToScreen(this)
    }

    /** 从贴边状态弹回浮动位置；新消息到达时调用。 */
    fun popOut() = docking.popOut()

    // ---- 展示、停留与收起 ----

    fun show(
        timeoutSeconds: Int,
        dimOnTimeout: Boolean,
        dismissOnTimeout: Boolean,
        noticeOnly: Boolean = false,
    ): Boolean {
        val shown = window.attach(
            this,
            noticeOnly,
            Runnable { mainHandler.post(docking.imeAvoidanceAction) },
        )
        if (!shown) return false

        state.timeoutSeconds = timeoutSeconds
        state.dimOnTimeout = dimOnTimeout
        state.dismissOnTimeout = dismissOnTimeout
        state.dockState = state.dockState.undim().stopDrag()
        alpha = 0f
        scaleX = 1f
        scaleY = 1f
        translationY = 0f
        animate()
            .alpha(BubbleSurfaceCurves.restingAlpha(dockedEdge != 0))
            .setDuration(180L)
            .start()
        if (dockedEdge != 0) mainHandler.postDelayed({ motion.startDockBreathing() }, 190L)
        if (dockedEdge == 0 && !state.landingSuppressed) {
            motion.startBreathingAnimation()
        }
        val pendingTimeout = BubbleSurfacePermits.hasPendingTimeout(state.timeoutSuspended, timeoutSeconds)
        if (dockedEdge == 0 && pendingTimeout) {
            mainHandler.postDelayed(timeoutAction, timeoutSeconds * 1000L)
        }
        return true
    }

    fun getShowError(): Throwable? = state.shownError

    /** 内容卡展示期间暂停气泡停留计时，避免滚动到一半被到点收起。 */
    fun suspendTimeout() {
        state.timeoutSuspended = true
        mainHandler.removeCallbacks(timeoutAction)
    }

    /** 内容卡滚完或提前收回后恢复计时；只恢复一次，重复调用不会延长时长。 */
    fun resumeTimeout() {
        if (!state.timeoutSuspended) return
        state.timeoutSuspended = false
        mainHandler.removeCallbacks(timeoutAction)
        if (attached && !dismissing && dockedEdge == 0 && state.timeoutSeconds > 0) {
            mainHandler.postDelayed(timeoutAction, state.timeoutSeconds * 1000L)
        }
    }

    fun updateTimeout(
        seconds: Int,
        dimOnTimeout: Boolean,
        dismissOnTimeout: Boolean = false,
        noticeOnly: Boolean = false,
    ) {
        state.timeoutSeconds = Math.max(0, seconds)
        state.dimOnTimeout = dimOnTimeout
        state.dismissOnTimeout = dismissOnTimeout
        state.dockState = state.dockState.undim()
        if (state.noticeOnly != noticeOnly) {
            // 开关实时生效：切换时直接改窗口标志，不重建气泡。
            state.noticeOnly = noticeOnly
            window.applyNoticeOnlyFlag(this)
        }
        if (noticeOnly && dockedEdge != 0) {
            // 贴边气泡不计时，而只通知模式下既无法点击也无法拖动：先弹回浮动位置再计时。
            docking.popOut()
        }
        mainHandler.removeCallbacks(timeoutAction)
        // 恢复常态透明度（贴边与浮动都适用）：息屏期间入场动画可能没跑完，
        // 否则点亮后气泡会停在不可见状态。
        if (attached && !dismissing && !bursting) {
            animate().alpha(BubbleSurfaceCurves.restingAlpha(dockedEdge != 0))
                .setDuration(160L).start()
        }
        if (BubbleSurfacePermits.mayArmTimeout(
                attached, dismissing, dockedEdge != 0,
                state.timeoutSuspended, state.timeoutSeconds,
            )
        ) {
            mainHandler.postDelayed(timeoutAction, state.timeoutSeconds * 1000L)
        }
        val floatingActive = BubbleSurfacePermits.isFloatingActive(attached, dismissing, dockedEdge != 0)
        if (floatingActive && !timeoutDimmed) {
            motion.startBreathingAnimation()
        }
    }

    fun setLandingAnimationSuppressed(suppressed: Boolean) {
        state.landingSuppressed = suppressed
        if (suppressed) {
            animate().cancel()
            motion.stopBreathingAnimation()
            motion.stopLandingAnimation()
            motion.stopDockBreathing()
            motion.restoreVisibleAlpha()
        } else if (attached && !dismissing && dockedEdge != 0) {
            motion.startDockBreathing()
        } else if (attached && !dismissing && !timeoutDimmed) {
            motion.startBreathingAnimation()
        }
    }

    fun dismiss() {
        dismiss("requested")
    }

    fun playBurst(completion: (() -> Unit)?) {
        if (!attached || dismissing || bursting) {
            completion?.invoke()
            return
        }
        state.bursting = true
        gesture.clearPointer()
        mainHandler.removeCallbacks(timeoutAction)
        gesture.cancelLongPress()
        docking.cancelImeAvoidance()
        motion.stopBreathingAnimation()
        motion.stopLandingAnimation()
        animate().cancel()
        motion.startBurst {
            removeImmediately()
            completion?.invoke()
        }
    }

    /** 进入收起阶段：先通知协调器，退场动画才开始。 */
    private fun beginDismissing() {
        state.dismissing = true
        dismissingAction?.invoke()
    }

    private fun dismiss(reason: String) {
        if (!attached || dismissing || bursting) return
        ModuleLog.debug("BubbleNotify") { "气泡收起：$reason；超时=${state.timeoutSeconds}" }
        beginDismissing()
        mainHandler.removeCallbacks(timeoutAction)
        gesture.cancelLongPress()
        docking.cancelImeAvoidance()
        motion.stopBreathingAnimation()
        motion.stopLandingAnimation()
        motion.stopBurst()
        animate().cancel()
        animate()
            .alpha(0f)
            .scaleX(0.78f)
            .scaleY(0.78f)
            .translationY(dp(12f) * state.bubbleScale)
            .setDuration(220L)
            .setInterpolator(DecelerateInterpolator())
            .setListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    removeImmediately()
                }
            })
            .start()
    }

    fun removeImmediately() {
        mainHandler.removeCallbacks(timeoutAction)
        gesture.cancelLongPress()
        docking.cancelImeAvoidance()
        gesture.clearPointer()
        motion.stopBreathingAnimation()
        motion.stopLandingAnimation()
        motion.stopBurst()
        gesture.releaseVelocityTracker()
        animate().cancel()
        window.detach(this)
        val callback = dismissedAction
        dismissedAction = null
        callback?.invoke()
    }

    // ---- 到点处理 ----

    /** 原地变暗留置：只用于不可贴边时的兜底。 */
    private fun startTimeoutDim() {
        state.dockState = state.dockState.copy(dimmed = true)
        motion.stopBreathingAnimation()
        motion.stopLandingAnimation()
        motion.stopDockBreathing()
        animate().cancel()
        animate().alpha(BubbleSurfaceCurves.TIMEOUT_DIM_ALPHA).setDuration(360L)
            .setInterpolator(DecelerateInterpolator()).start()
    }

    private fun handleTimeout() {
        if (!attached || dismissing || state.timeoutSuspended) return
        val validator = dismissValidator
        if (validator != null) {
            try {
                if (!validator()) {
                    state.timeoutSeconds = 0
                    ModuleLog.debug("BubbleNotify") { "忽略到点检查：自动收起已关闭" }
                    return
                }
            } catch (error: Throwable) {
                ModuleLog.warn("BUBBLE_TIMEOUT_POLICY_FAILED", error)
                return
            }
        }
        if (state.timeoutSeconds <= 0) {
            ModuleLog.debug("BubbleNotify") { "忽略过期的到点检查：自动收起已关闭" }
            return
        }
        val steps =
            BubbleTimeoutPolicy.steps(
                dismissOnTimeout = state.dismissOnTimeout,
                noticeOnly = state.noticeOnly,
                dimOnTimeout = state.dimOnTimeout,
                dockingAllowed = state.dockingAllowed,
            )
        when (steps.firstOrNull()) {
            BubbleTimeoutStep.Dismiss -> {
                // 到点直接消失：不贴边、不变暗。只通知模式下必定走此路径——
                // 无法点击、无法拖动的贴边气泡会永久残留，且用户没有任何手段收回它。
                dismiss("timeout")
                return
            }
            BubbleTimeoutStep.Dock -> {
                // 变暗留置先贴边、贴边动画结束后再变暗；普通贴边收起只贴边。
                docking.collapseToEdge(dimAfterDock = steps.getOrNull(1) == BubbleTimeoutStep.Dim)
                return
            }
            BubbleTimeoutStep.Dim -> {
                startTimeoutDim()
                return
            }
            null -> return
        }
    }

    /** 浮动中的变暗留置在按下时撤销，并重新开始停留计时。 */
    private fun restoreFromTimeoutDim() {
        if (!timeoutDimmed || dockedEdge != 0) return
        state.dockState = state.dockState.undim()
        animate().cancel()
        animate().alpha(1f).setDuration(150L).start()
        if (BubbleSurfacePermits.hasPendingTimeout(state.timeoutSuspended, state.timeoutSeconds)) {
            mainHandler.removeCallbacks(timeoutAction)
            mainHandler.postDelayed(timeoutAction, state.timeoutSeconds * 1000L)
        }
    }

    // ---- 视图回调 ----

    override fun onTouchEvent(event: MotionEvent): Boolean = gesture.onTouchEvent(event)

    override fun performClick(): Boolean {
        super.performClick()
        // 点按反馈交给系统：VIRTUAL_KEY 的强度与开关都由系统的触感设置决定，
        // 用户关了「点按震动」这里就不会响，模块不另外加开关。
        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        val action = clickAction
        if (action != null && !dismissing) action.invoke()
        return true
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        painter.draw(canvas)
    }

    internal fun interface PositionListener {
        fun onPositionChanged(landscape: Boolean, x: Int, y: Int, dock: Int)
    }

    internal fun interface SwipeListener {
        /** 上滑为 true，下滑为 false。 */
        fun onSwipe(up: Boolean)
    }

    private fun dp(value: Float): Int =
        Math.round(value * resources.displayMetrics.density)
}

/**
 * 气泡视图各协作类共用的状态：所处阶段、位置事实与停留设置。
 *
 * 绘制、动效、贴边与手势都按同一组事实决定能否播放动效、是否计时。事实集中存放在一处，
 * 一方写回之后其余各方立即读到新值，各处的判定之间不会出现不一致。本类只保存事实，不含行为。
 */
internal class BubbleSurfaceState(
    /** 「循环动效」是否开启：开启时播放落地回弹循环与贴边呼吸等装饰动效。 */
    var mainAnimationContinuous: Boolean,

    /** 宿主当前是否为深色模式。 */
    val darkMode: Boolean,
) {
    /** 窗口是否已挂出。 */
    var attached = false

    /** 是否已开始收起：退场动画期间不接收交互。 */
    var dismissing = false

    /** 是否正在色散退场。 */
    var bursting = false

    /** 挂出或更新窗口失败时的异常，供协调器读取。 */
    var shownError: Throwable? = null

    /** 气泡窗口边长（像素）：设计窗口边长乘以气泡缩放。 */
    var viewSize = 0

    /** 气泡整体缩放（60–140%）；所有几何都在设计空间绘制后统一缩放。 */
    var bubbleScale = 0f

    /** 未缩放的 92dp 设计窗口边长（像素）；绘制始终在这个坐标系里进行。 */
    var designSize = 0

    /** 位置、贴边、变暗与拖动的统一状态机；dockedEdge、timeoutDimmed、dragging 是它的派生只读视图。 */
    var dockState = BubbleDockState()
    val dockedEdge: Int get() = dockState.edge
    val timeoutDimmed: Boolean get() = dockState.dimmed
    val dragging: Boolean get() = dockState.dragging

    /** 为 false 时气泡永不吸附屏幕边缘（即时建议的临时气泡 / 只通知模式）。 */
    var dockingAllowed = true

    /** 停留时长（秒）；0 表示一直停留。 */
    var timeoutSeconds = 0

    /** 内容卡展开/滚动期间挂起气泡自身的停留计时。 */
    var timeoutSuspended = false
    var dimOnTimeout = false
    var dismissOnTimeout = false

    /**
     * 只通知：整个气泡不接收触摸。
     *
     * 做法是把窗口标成 FLAG_NOT_TOUCHABLE —— 命中测试在 WMS 侧跳过该窗口，
     * 点按与拖动落到下层应用，气泡本体收不到任何 onTouchEvent。
     * 因此不能通过拦截触摸事件实现「忽略点击」，那样下层应用仍拿不到该手势。
     */
    var noticeOnly = false

    /** 内容卡展示期间要求气泡静止：不播放落地回弹、呼吸与贴边呼吸。 */
    var landingSuppressed = false

    /** 色散进度（0–1）：由动效驱动写入，绘制时读取。 */
    var burstProgress = 0f

    /** 是否正在避让输入法；[imeRestoreY] 为避让开始时的窗口纵坐标，输入法收起后回到该位置。 */
    var imeAvoiding = false
    var imeRestoreY = 0
}
