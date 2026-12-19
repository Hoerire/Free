package io.github.hoerire.free.bubble.surface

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
import io.github.hoerire.free.logic.bubble.BubbleSurfaceCurves
import io.github.hoerire.free.logic.bubble.BubbleSurfacePermits
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.bubble.coordinator.BubbleVisualConfig
import io.github.hoerire.free.bubble.coordinator.BubbleMetrics
import io.github.hoerire.free.bubble.coordinator.BubbleDockState
import io.github.hoerire.free.bubble.coordinator.BubbleTimeoutStep
import io.github.hoerire.free.bubble.coordinator.BubbleTimeoutPolicy
import android.animation.ValueAnimator
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import io.github.hoerire.free.logic.bubble.BubbleSurfaceGeometry
import android.view.animation.LinearInterpolator
import io.github.hoerire.free.logic.bubble.BubbleSurfaceLandingFrame
import android.graphics.SweepGradient
import android.graphics.Bitmap
import java.util.WeakHashMap
import android.content.res.Resources
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.WindowInsets
import android.view.WindowManager
import io.github.hoerire.free.logic.bubble.BubbleSurfaceWindowRange
import android.os.SystemClock
import android.view.VelocityTracker
import io.github.hoerire.free.logic.bubble.BubbleSurfaceDragLanding
import io.github.hoerire.free.logic.bubble.BubbleSurfaceGestureRules
import io.github.hoerire.free.logic.bubble.BubbleSurfaceSwipe
import android.view.animation.PathInterpolator
import io.github.hoerire.free.bubble.coordinator.BubbleStackAppearance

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

/**
 * 气泡的绘制，以及通知图标与角标的过渡：玻璃壳体、通知图标、未读数量徽标、应用角标与色散碎片。
 *
 * 全部在未缩放的 92dp 设计空间里布局，入口处按气泡缩放统一缩放一次，玻璃核心、通知图标、
 * 应用角标与装饰在任何气泡尺寸下才保持等比。图标与角标的过渡由本类自己的 ValueAnimator 驱动，
 * 每推进一帧只触发重绘，不改写视图的透明度与缩放。
 *
 * @param view 被绘制的宿主视图；过渡动画通过它触发重绘。
 * @param density 像素密度读取口；换算 dp 尺寸时按需读取。
 * @param iconScale 通知图标的半径缩放（1.0 对应 20dp）。
 * @param badgeSizeScale 角标缩放（1.0 对应 16dp；应用角标边长与未读数量徽标外径共用这一缩放）。
 */
internal class BubbleSurfacePainter(
    private val view: View,
    private val state: BubbleSurfaceState,
    private val density: () -> Float,
    private var iconScale: Float,
    private var badgeSizeScale: Float,
) {
    /** 玻璃壳体：与展开列表共用同一份绘制实现。 */
    private val glass = BubbleGlass(view.context)
    private val burstPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val badgeShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val badgeCorePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val badgeRingPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val badgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val badgeTextOutlinePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val appBadgePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val appBadgeRingPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val iconBounds = Rect()
    private val iconClip = Path()
    private val coreClip = Path()

    private var notificationIcon: Drawable? = null

    /** 图标切换的出场与入场图标；两者都非空时处于切换过渡中。 */
    private var outgoingIcon: Drawable? = null
    private var incomingIcon: Drawable? = null

    /** 图标切换进度：0 为只有旧图标，1 为切换完成。 */
    private var iconTransition = 1f
    private var iconAnimator: ValueAnimator? = null

    /** 未读数量徽标在展开列表期间的缩放：展开时缩到 0，收起时回到 1。 */
    private var badgeScale = 1f
    private var badgeAnimator: ValueAnimator? = null
    private var stackedCount = 0

    private var appBadgeIcon: Drawable? = null

    /** 应用角标的出现进度：0 为不显示，1 为满尺寸。 */
    private var appBadgeScale = 0f
    private var appBadgeAnimator: ValueAnimator? = null

    private val bursting: Boolean get() = state.bursting
    private val dockedEdge: Int get() = state.dockedEdge

    init {
        val badgeColors = BubbleStackBadgePalette.colors(state.darkMode)
        badgeRingPaint.style = Paint.Style.STROKE
        badgeRingPaint.strokeWidth = dp(1f).toFloat()
        badgeRingPaint.color = badgeColors.ring
        badgeTextPaint.textAlign = Paint.Align.CENTER
        badgeTextPaint.typeface = Typeface.create("sans-serif", Typeface.BOLD)
        // 圆面始终是浅色渐变，文字必须保持深色；跟随深色模式切浅色会变成白字白底。
        badgeTextPaint.color = badgeColors.text
        badgeTextOutlinePaint.textAlign = Paint.Align.CENTER
        badgeTextOutlinePaint.typeface = Typeface.create("sans-serif", Typeface.BOLD)
        badgeTextOutlinePaint.style = Paint.Style.STROKE
        badgeTextOutlinePaint.strokeWidth = dp(1.4f).toFloat()
        badgeTextOutlinePaint.color = badgeColors.textOutline
        appBadgePaint.color = if (state.darkMode) {
            Color.argb(235, 12, 20, 27)
        } else {
            Color.argb(220, 34, 48, 60)
        }
        appBadgeRingPaint.style = Paint.Style.STROKE
        appBadgeRingPaint.strokeWidth = dp(0.85f).toFloat()
        appBadgeRingPaint.color = if (state.darkMode) {
            Color.argb(230, 18, 24, 30)
        } else {
            Color.argb(235, 255, 255, 255)
        }
    }

    /** 直接替换通知图标，取消进行中的切换过渡。 */
    fun setIcon(icon: Drawable?) {
        iconAnimator?.cancel()
        outgoingIcon = null
        incomingIcon = null
        iconTransition = 1f
        notificationIcon = icon
        view.invalidate()
    }

    /** 换成新的通知图标并播放交叉过渡；还没有图标或尚未挂出时直接替换。 */
    fun setIconAnimated(nextIcon: Drawable?) {
        if (nextIcon == null) return
        if (notificationIcon == null || !state.attached) {
            setIcon(nextIcon)
            return
        }
        iconAnimator?.cancel()
        outgoingIcon = notificationIcon
        incomingIcon = nextIcon
        iconTransition = 0f
        val animator = ValueAnimator.ofFloat(0f, 1f)
        animator.duration = 320L
        animator.interpolator = DecelerateInterpolator(1.35f)
        animator.addUpdateListener { a ->
            iconTransition = a.animatedValue as Float
            view.invalidate()
        }
        animator.addListener(object : AnimatorListenerAdapter() {
            private var canceled = false

            override fun onAnimationCancel(animation: Animator) {
                canceled = true
            }

            override fun onAnimationEnd(animation: Animator) {
                if (!canceled) notificationIcon = nextIcon
                outgoingIcon = null
                incomingIcon = null
                iconTransition = 1f
                iconAnimator = null
                view.invalidate()
            }
        })
        iconAnimator = animator
        animator.start()
    }

    /** 设置实时变化时同步通知图标的大小。 */
    fun applyIconScale(nextIcon: Float) {
        if (nextIcon != iconScale) {
            iconScale = nextIcon
            view.invalidate()
        }
    }

    /** 更换应用角标；已有角标时直接满尺寸显示（不重播缩放动画），首次出现或移除才做过渡。 */
    fun setAppBadge(nextIcon: Drawable?) {
        appBadgeAnimator?.cancel()
        appBadgeIcon = nextIcon
        if (nextIcon != null && appBadgeScale > 0.999f) {
            appBadgeScale = 1f
            view.invalidate()
            return
        }
        val start = appBadgeScale
        val animator = ValueAnimator.ofFloat(start, if (nextIcon == null) 0f else 1f)
        animator.duration = 220L
        animator.interpolator = DecelerateInterpolator(1.5f)
        animator.addUpdateListener { a ->
            appBadgeScale = a.animatedValue as Float
            view.invalidate()
        }
        appBadgeAnimator = animator
        animator.start()
    }

    /** 设置实时变化时同步「角标大小」，未读数量徽标与应用角标立即重绘。 */
    fun applyBadgeSizeScale(next: Float) {
        if (next == badgeSizeScale) return
        badgeSizeScale = next
        view.invalidate()
    }

    /** 未读数量徽标显示的条目数；不大于零时不绘制徽标。 */
    fun setStackCount(count: Int) {
        stackedCount = Math.max(0, count)
        view.invalidate()
    }

    /** 未读数量徽标的展开与收起过渡：展开时缩到 0，收起时回到 1。 */
    fun animateStackBadge(expanded: Boolean) {
        badgeAnimator?.cancel()
        val start = badgeScale
        val animator = ValueAnimator.ofFloat(0f, 1f)
        animator.duration = if (expanded) 190L else 240L
        animator.addUpdateListener { a ->
            badgeScale = BubbleSurfaceCurves.stackBadgeScale(start, expanded, a.animatedValue as Float)
            view.invalidate()
        }
        badgeAnimator = animator
        animator.start()
    }

    /** 在设计空间里画出整个气泡；调用方已完成视图自身的绘制。 */
    fun draw(canvas: Canvas) {
        // 全部在未缩放的 92dp 设计空间里布局，最后按气泡缩放统一缩放一次，
        // 玻璃核心、通知图标、应用角标与装饰在任何气泡尺寸下才保持等比。
        // 窗口边长为 designSize × bubbleScale。
        val cx = state.designSize / 2f
        val cy = state.designSize / 2f
        val mainAlpha = if (bursting) BubbleSurfaceCurves.burstAlpha(state.burstProgress) else 1f
        val mainScale = if (bursting) BubbleSurfaceCurves.burstScale(state.burstProgress) else 1f
        val outer = canvas.save()
        canvas.scale(state.bubbleScale, state.bubbleScale)
        val layer = canvas.saveLayerAlpha(
            0f, 0f, state.designSize.toFloat(), state.designSize.toFloat(),
            Math.round(mainAlpha * 255f),
        )
        canvas.scale(mainScale, mainScale, cx, cy)
        drawMainBubble(canvas, cx, cy)
        canvas.restoreToCount(layer)
        drawStackBadge(canvas, cx, cy)
        drawAppBadge(canvas, cx, cy)
        if (bursting) drawBurstFragments(canvas, cx, cy)
        canvas.restoreToCount(outer)
    }

    private fun drawStackBadge(canvas: Canvas, cx: Float, cy: Float) {
        if (stackedCount <= 0 || badgeScale <= 0.001f) return
        // 未读数量徽标固定在右上角，与应用角标分开、互不重叠；圆面外径与应用角标边长
        // 同为 16dp × 缩放。贴边到右侧时水平镜像，徽标留在屏幕内侧。
        val x = stackBadgeCenterX()
        val y = cy + dp(BubbleBadgeGeometry.STACK_CENTER_OFFSET_Y_DP)
        val label = if (stackedCount > 99) "99+" else stackedCount.toString()
        val metrics = BubbleBadgeGeometry.stackBadge(label.length, badgeSizeScale)
        val radius = dp(metrics.radiusDp).toFloat()
        val shadowOffsetY = dp(metrics.shadowOffsetYDp)
        val shadowRadius = radius + dp(metrics.shadowExtraRadiusDp)
        val checkpoint = canvas.save()
        canvas.scale(badgeScale, badgeScale, x, y)
        val badgeColors = BubbleStackBadgePalette.colors(state.darkMode)
        badgeShadowPaint.shader = RadialGradient(
            x, y + shadowOffsetY, shadowRadius,
            badgeColors.shadow, Color.TRANSPARENT, Shader.TileMode.CLAMP,
        )
        badgeCorePaint.shader = RadialGradient(
            x - dp(metrics.highlightOffsetXDp), y - dp(metrics.highlightOffsetYDp),
            radius * metrics.highlightRadiusFactor,
            badgeColors.coreInner, badgeColors.coreOuter,
            Shader.TileMode.CLAMP,
        )
        badgeRingPaint.strokeWidth = dp(metrics.ringStrokeDp).toFloat()
        canvas.drawCircle(x, y + shadowOffsetY, shadowRadius, badgeShadowPaint)
        canvas.drawCircle(x, y, radius, badgeCorePaint)
        canvas.drawCircle(x, y, radius - dp(metrics.ringInsetDp), badgeRingPaint)
        val textSize = dp(metrics.textSizeDp).toFloat()
        badgeTextPaint.textSize = textSize
        badgeTextOutlinePaint.textSize = textSize
        badgeTextOutlinePaint.strokeWidth = dp(metrics.textOutlineStrokeDp).toFloat()
        val baseline = y - (badgeTextPaint.ascent() + badgeTextPaint.descent()) / 2f
        canvas.drawText(label, x, baseline, badgeTextOutlinePaint)
        canvas.drawText(label, x, baseline, badgeTextPaint)
        canvas.restoreToCount(checkpoint)
    }

    private fun drawAppBadge(canvas: Canvas, cx: Float, cy: Float) {
        val badge = appBadgeIcon
        if (badge == null || appBadgeScale <= 0.001f) return
        val size = dp(BubbleBadgeGeometry.appBadgeSizeDp(badgeSizeScale))
        val half = size / 2f
        // 角标的圆心落在玻璃圆的边缘上，而不是浮在玻璃里：沿固定偏移的方向归一化后
        // 按核心半径取点，任何角标尺寸下角标都有一半露在圆外。
        val rim = dp(BubbleGeometry.CORE_RADIUS_DP).toFloat()
        val direction = BubbleSurfaceGeometry.badgeDirection(
            BubbleGeometry.BADGE_CENTER_X_DP,
            BubbleGeometry.BADGE_CENTER_Y_DP,
        )
        val x = BubbleSurfaceGeometry.mirroredOffset(cx, rim * direction.x, dockedEdge > 0)
        val y = cy + rim * direction.y
        canvas.save()
        canvas.scale(appBadgeScale, appBadgeScale, x, y)
        // 角标原样绘制：这张图是「应用图标 + 分身/主应用角标」的合成位图，
        // 裁圆会把分身角标切掉，也会影响主应用/分身的区分。
        setBadgeBounds(badge, x - half, y - half, x + half, y + half)
        badge.alpha = 255
        badge.draw(canvas)
        canvas.restore()
    }

    /** 把图片按原比例放进角标方块。 */
    private fun setBadgeBounds(
        drawable: Drawable,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
    ) {
        val bounds = BubbleSurfaceGeometry.fittedBounds(
            drawable.intrinsicWidth, drawable.intrinsicHeight, left, top, right, bottom,
        )
        iconBounds.set(bounds.left, bounds.top, bounds.right, bounds.bottom)
        drawable.bounds = iconBounds
    }

    /** 未读数量徽标的圆心横坐标。 */
    private fun stackBadgeCenterX(): Float =
        // 设计空间坐标；整个画布在 onDraw 里按 bubbleScale 缩放。
        BubbleSurfaceGeometry.mirroredOffset(
            state.designSize / 2f,
            dp(BubbleBadgeGeometry.STACK_CENTER_OFFSET_DP).toFloat(),
            dockedEdge > 0,
        )

    private fun drawMainBubble(canvas: Canvas, cx: Float, cy: Float) {
        val coreRadius = dp(BubbleGeometry.CORE_RADIUS_DP).toFloat()
        // 壳体与展开列表共用同一份绘制：玻璃核心、描边、磨砂折射、边缘色散。
        glass.drawShell(canvas, cx, cy, coreRadius)

        // 图标可能被配置得比玻璃核心更大（最高 150%）；裁剪到核心范围，
        // 满幅图标就不会画到边缘之外。
        val iconSave = canvas.save()
        coreClip.reset()
        coreClip.addCircle(cx, cy, coreRadius - dp(0.6f), Path.Direction.CW)
        canvas.clipPath(coreClip)
        drawIcon(canvas, cx, cy)
        canvas.restoreToCount(iconSave)

        glass.drawHighlight(canvas, cx, cy, coreRadius)
    }

    private fun drawBurstFragments(canvas: Canvas, cx: Float, cy: Float) {
        val fragmentProgress = BubbleSurfaceCurves.burstFragmentProgress(state.burstProgress)
        val alpha = BubbleSurfaceCurves.burstFragmentAlpha(fragmentProgress)
        for (index in 0 until BubbleSurfaceCurves.BURST_FRAGMENT_COUNT) {
            val angle = BubbleSurfaceCurves.burstFragmentAngleRadians(index)
            val distance = dp(BubbleSurfaceCurves.burstFragmentDistanceDp(fragmentProgress, index))
                .toFloat()
            val x = cx + distance * Math.cos(angle).toFloat()
            val y = cy + distance * Math.sin(angle).toFloat()
            burstPaint.color = Color.argb(alpha, 236, 248, 255)
            canvas.drawCircle(
                x, y, dp(BubbleSurfaceCurves.burstFragmentRadiusDp(index)).toFloat(), burstPaint,
            )
        }
    }

    private fun drawIcon(canvas: Canvas, cx: Float, cy: Float) {
        val radius = dp(BubbleGeometry.ICON_RADIUS_DP) * iconScale
        if (incomingIcon == null || outgoingIcon == null) {
            val icon = notificationIcon
            if (icon != null) {
                BubbleIconRenderer.draw(canvas, icon, cx, cy, radius, iconClip)
            }
            return
        }
        val crossfade = BubbleSurfaceCurves.iconCrossfade(iconTransition)
        drawTransitionIcon(
            canvas, outgoingIcon, cx, cy, radius,
            crossfade.outgoingAlpha, crossfade.outgoingScale,
        )
        drawTransitionIcon(
            canvas, incomingIcon, cx, cy, radius,
            crossfade.incomingAlpha, crossfade.incomingScale,
        )
    }

    private fun drawTransitionIcon(
        canvas: Canvas,
        drawable: Drawable?,
        cx: Float,
        cy: Float,
        radius: Float,
        alpha: Float,
        scale: Float,
    ) {
        if (drawable == null || alpha <= 0.001f) return
        val layer = canvas.saveLayerAlpha(
            cx - radius, cy - radius,
            cx + radius, cy + radius, Math.round(alpha * 255f),
        )
        canvas.scale(scale, scale, cx, cy)
        BubbleIconRenderer.draw(canvas, drawable, cx, cy, radius, iconClip)
        canvas.restoreToCount(layer)
    }

    private fun dp(value: Float): Int = BubbleSurfaceGeometry.dpToPx(value, density())
}

/**
 * 气泡装饰动效的驱动：落地回弹循环、原地呼吸、贴边呼吸与色散退场。
 *
 * 每种动效能否启动由 logic/BubbleSurfacePermits 按共享状态判定，本类只负责启动与停止，
 * 并把进度换算（logic/BubbleSurfaceCurves）的结果写到视图的不透明度与缩放上。
 * 落地回弹开启时，原地呼吸让位给回弹循环，两者共用 [repeatLandingAction] 的调度。
 *
 * @param density 像素密度读取口；回弹位移按 dp 换算时按需读取。
 */
internal class BubbleSurfaceMotion(
    private val view: View,
    private val state: BubbleSurfaceState,
    private val mainHandler: Handler,
    private val density: () -> Float,
) {
    private var landingAnimator: ValueAnimator? = null
    private var breathingAnimator: ValueAnimator? = null
    private var burstAnimator: ValueAnimator? = null
    private var dockBreathAnimator: ValueAnimator? = null

    /** 落地回弹的循环进度（0–1）；未播放时为 -1。 */
    private var landingFrameProgress = -1f

    private val repeatLandingAction = Runnable { startLandingAnimation() }

    private val attached: Boolean get() = state.attached
    private val dismissing: Boolean get() = state.dismissing
    private val bursting: Boolean get() = state.bursting
    private val dockedEdge: Int get() = state.dockedEdge
    private val timeoutDimmed: Boolean get() = state.timeoutDimmed
    private val dragging: Boolean get() = state.dragging
    private val landingSuppressed: Boolean get() = state.landingSuppressed

    /**
     * 原地呼吸：「循环动效」开启且气泡处于浮动、未变暗的状态时持续播放。
     *
     * 只做 ±2% 的整体缩放，不改窗口位置或 translationY，因此不会出现自上方掉落或上下位移的观感。
     * 落地回弹开启时改由回弹循环提供动效：停掉呼吸并把回弹的下一轮排进队列。
     */
    fun startBreathingAnimation() {
        if (!BubbleSurfacePermits.mayBreathe(
                state.mainAnimationContinuous, attached, dismissing, landingSuppressed,
                dockedEdge != 0, timeoutDimmed, dragging, bursting,
            )
        ) {
            return
        }
        // 上下位移形变由落地回弹循环驱动；呼吸环在循环期间让位。
        if (LANDING_BOUNCE_ENABLED) {
            stopBreathingAnimation()
            mainHandler.removeCallbacks(repeatLandingAction)
            mainHandler.postDelayed(repeatLandingAction, 700L)
            return
        }
        if (breathingAnimator != null) return
        val animator = ValueAnimator.ofFloat(0f, BubbleSurfaceCurves.breathingPhaseRange())
        animator.duration = BubbleSurfaceCurves.BREATHING_PERIOD_MS
        animator.repeatCount = ValueAnimator.INFINITE
        animator.interpolator = LinearInterpolator()
        animator.addUpdateListener { a ->
            val phase = a.animatedValue as Float
            landingFrameProgress = BubbleSurfaceCurves.breathingFrameProgress(phase)
            val scale = BubbleSurfaceCurves.breathingScale(phase)
            view.scaleX = scale
            view.scaleY = scale
            view.invalidate()
        }
        breathingAnimator = animator
        animator.start()
    }

    fun stopBreathingAnimation() {
        breathingAnimator?.cancel()
        breathingAnimator = null
        landingFrameProgress = -1f
        if (!dismissing && !bursting) {
            view.scaleX = 1f
            view.scaleY = 1f
        }
    }

    /**
     * 落地回弹开关关闭时不播放：布局刷新仍可能调度到这里，直接返回。
     * 开启时按「主回弹、静止、余震、静止」的顺序把每一帧写到视图上。
     */
    private fun startLandingAnimation() {
        if (!LANDING_BOUNCE_ENABLED) return
        stopLandingAnimation()
        if (!BubbleSurfacePermits.isMotionAllowed(attached, dismissing, landingSuppressed) ||
            dockedEdge != 0
        ) {
            return
        }
        val animator = ValueAnimator.ofFloat(0f, 1f)
        animator.duration = 1480L
        animator.addUpdateListener { a ->
            val progress = a.animatedValue as Float
            landingFrameProgress = progress
            view.invalidate()
            when (val frame = BubbleSurfaceCurves.landingFrame(progress)) {
                is BubbleSurfaceLandingFrame.Bounce -> applyBounceFrame(frame.progress, frame.amplitude)
                else -> applyRestFrame()
            }
        }
        animator.addListener(object : AnimatorListenerAdapter() {
            private var canceled = false

            override fun onAnimationCancel(animation: Animator) {
                canceled = true
            }

            override fun onAnimationEnd(animation: Animator) {
                landingAnimator = null
                landingFrameProgress = -1f
                view.scaleX = 1f
                view.scaleY = 1f
                view.translationY = 0f
                if (!canceled && BubbleSurfacePermits.mayRepeatLanding(
                        state.mainAnimationContinuous, attached, dismissing, landingSuppressed,
                        dockedEdge != 0, timeoutDimmed,
                    )
                ) {
                    mainHandler.postDelayed(repeatLandingAction, 2600L)
                }
            }
        })
        landingAnimator = animator
        animator.start()
    }

    /** 回弹的一帧：位移按像素换算（已含气泡缩放），形变幅度随 [amplitude] 衰减。 */
    private fun applyBounceFrame(progress: Float, amplitude: Float) {
        val frame = BubbleBounce.frame(progress, amplitude, dp(1f) * state.bubbleScale)
        view.translationY = frame.translationY
        view.scaleX = frame.scaleX
        view.scaleY = frame.scaleY
    }

    private fun applyRestFrame() {
        view.translationY = 0f
        view.scaleX = 1f
        view.scaleY = 1f
    }

    /** 停止回弹循环与原地呼吸，并把视图复位；收起、拖动与内容卡展示前调用。 */
    fun stopLandingAnimation() {
        breathingAnimator?.cancel()
        breathingAnimator = null
        mainHandler.removeCallbacks(repeatLandingAction)
        landingAnimator?.cancel()
        landingAnimator = null
        landingFrameProgress = -1f
        view.scaleX = 1f
        view.scaleY = 1f
        view.translationY = 0f
    }

    /** 延迟 [delayMs] 后播放下一轮落地回弹；展开列表收起后调用。 */
    fun repeatLandingAfter(delayMs: Long) {
        mainHandler.postDelayed(repeatLandingAction, delayMs)
    }

    /** 恢复常态透明度（浮动与贴边各自的取值）；变暗留置期间保持变暗。 */
    fun restoreVisibleAlpha() {
        if (!timeoutDimmed) {
            view.alpha = BubbleSurfaceCurves.restingAlpha(dockedEdge != 0)
        }
    }

    /**
     * 色散退场：进度写入共享状态供绘制读取。
     *
     * @param onFinished 正常播完（未被取消）时执行；被取消时不执行。
     */
    fun startBurst(onFinished: () -> Unit) {
        state.burstProgress = 0f
        val animator = ValueAnimator.ofFloat(0f, 1f)
        animator.duration = 430L
        animator.addUpdateListener { a ->
            state.burstProgress = a.animatedValue as Float
            view.invalidate()
        }
        animator.addListener(object : AnimatorListenerAdapter() {
            private var canceled = false

            override fun onAnimationCancel(animation: Animator) {
                canceled = true
            }

            override fun onAnimationEnd(animation: Animator) {
                burstAnimator = null
                if (canceled) return
                onFinished()
            }
        })
        burstAnimator = animator
        animator.start()
    }

    /** 取消色散；取消后不会再触发完成动作。 */
    fun stopBurst() {
        burstAnimator?.cancel()
        burstAnimator = null
    }

    /** 贴边呼吸：贴边期间透明度与缩放缓慢起伏；变暗留置时以变暗后的透明度为基准。 */
    fun startDockBreathing() {
        stopBreathingAnimation()
        if (!BubbleSurfacePermits.isMotionAllowed(attached, dismissing, landingSuppressed) ||
            dockedEdge == 0
        ) {
            return
        }
        if (dockBreathAnimator != null) return
        val animator = ValueAnimator.ofFloat(0f, 1f)
        animator.duration = 2600L
        animator.repeatCount = ValueAnimator.INFINITE
        animator.repeatMode = ValueAnimator.REVERSE
        animator.interpolator = LinearInterpolator()
        animator.addUpdateListener { animation ->
            if (!attached || dockedEdge == 0 || dismissing) return@addUpdateListener
            val frame = BubbleSurfaceCurves.dockBreathFrame(
                animation.animatedValue as Float,
                timeoutDimmed,
            )
            view.alpha = frame.alpha
            view.scaleX = frame.scaleX
            view.scaleY = frame.scaleY
        }
        dockBreathAnimator = animator
        animator.start()
    }

    fun stopDockBreathing() {
        dockBreathAnimator?.cancel()
        dockBreathAnimator = null
        if (!dismissing) {
            view.scaleX = 1f
            view.scaleY = 1f
            if (dockedEdge == 0) {
                view.alpha = if (timeoutDimmed) {
                    BubbleSurfaceCurves.TIMEOUT_DIM_ALPHA
                } else {
                    BubbleSurfaceCurves.FLOATING_ALPHA
                }
            }
        }
    }

    private fun dp(value: Float): Int = BubbleSurfaceGeometry.dpToPx(value, density())

    private companion object {
        /** 落地回弹/循环呼吸位移开关；关闭后气泡只在原地淡入。 */
        const val LANDING_BOUNCE_ENABLED = true
    }
}

/**
 * 玻璃气泡的壳体绘制。
 *
 * 主气泡（[BubbleSurfaceView]）与展开后的堆叠行（[BubbleStackOverlay]）共用该实现，
 * 展开列表中的每个气泡随「气泡大小 / 深色模式」变化，而非另一种扁平圆形。
 *
 * 所有几何都以 [BubbleGeometry.CORE_RADIUS_DP] 的设计半径为单位、画在以 (0,0) 为中心的
 * 坐标系里；调用方给出实际半径，内部整体等比缩放，因此任何尺寸下比例都与主气泡一致。
 */
internal class BubbleGlass(context: Context) {
    private val density = context.resources.displayMetrics.density
    private val darkMode = (context.resources.configuration.uiMode and
        Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    private val coreRadius = dp(BubbleGeometry.CORE_RADIUS_DP)

    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val corePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val highlightPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val refractionPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    // 静态色散描边用来近似玻璃色散：既不采样浮层背后的画面，也不跑实时模糊效果。
    private val dispersionPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val clip = Path()
    private val highlightArc = RectF()

    private val shadowGradient = RadialGradient(
        0f,
        dp(3f).toFloat(),
        (coreRadius + dp(7f)).toFloat(),
        if (darkMode) Color.argb(105, 0, 0, 0) else Color.argb(76, 0, 0, 0),
        Color.TRANSPARENT,
        Shader.TileMode.CLAMP,
    )

    private val coreGradient = RadialGradient(
        -dp(7f).toFloat(),
        -dp(8f).toFloat(),
        coreRadius * 1.35f,
        if (darkMode) Color.argb(125, 133, 171, 194) else Color.argb(122, 255, 255, 255),
        if (darkMode) Color.argb(90, 45, 65, 79) else Color.argb(68, 226, 234, 242),
        Shader.TileMode.CLAMP,
    )

    private val refractionGradient = RadialGradient(
        -dp(9f).toFloat(),
        -dp(11f).toFloat(),
        coreRadius * 1.28f,
        Color.argb(66, 255, 255, 255),
        Color.argb(18, 176, 216, 238),
        Shader.TileMode.CLAMP,
    )

    private val glassEdgeGradient = SweepGradient(
        0f,
        0f,
        intArrayOf(
            Color.argb(if (darkMode) 110 else 135, 255, 255, 255),
            Color.argb(if (darkMode) 72 else 92, 170, 220, 242),
            Color.argb(if (darkMode) 58 else 78, 225, 192, 220),
            Color.argb(if (darkMode) 110 else 135, 255, 255, 255),
        ),
        null,
    )

    init {
        ringPaint.style = Paint.Style.STROKE
        ringPaint.strokeWidth = dp(1.5f).toFloat()
        ringPaint.color = if (darkMode) {
            Color.argb(190, 154, 193, 214)
        } else {
            Color.argb(185, 224, 244, 255)
        }
        highlightPaint.style = Paint.Style.STROKE
        highlightPaint.strokeWidth = dp(1.2f).toFloat()
        highlightPaint.strokeCap = Paint.Cap.ROUND
        highlightArc.set(
            (-coreRadius + dp(4f)).toFloat(),
            (-coreRadius + dp(4f)).toFloat(),
            (coreRadius - dp(4f)).toFloat(),
            (coreRadius - dp(4f)).toFloat(),
        )
    }

    /**
     * 壳体：阴影、半透明玻璃核心、描边与磨砂折射。
     *
     * 图标画在 [drawShell] 与 [drawHighlight] 之间，让边缘高光压在图标之上。
     */
    fun drawShell(canvas: Canvas, cx: Float, cy: Float, radius: Float) {
        if (radius <= 0f) return
        val checkpoint = canvas.save()
        canvas.translate(cx, cy)
        val scale = radius / coreRadius
        canvas.scale(scale, scale)

        shadowPaint.shader = shadowGradient
        canvas.drawCircle(0f, dp(3f).toFloat(), (coreRadius + dp(7f)).toFloat(), shadowPaint)

        // 半透明玻璃核心：径向渐变让气泡保持通透。
        corePaint.shader = coreGradient
        canvas.drawCircle(0f, 0f, coreRadius.toFloat(), corePaint)
        canvas.drawCircle(0f, 0f, (coreRadius - dp(1f)).toFloat(), ringPaint)

        drawRefraction(canvas)
        canvas.restoreToCount(checkpoint)
    }

    /** 左上边缘的高光弧；画在图标之后，使气泡呈现玻璃质感。 */
    fun drawHighlight(canvas: Canvas, cx: Float, cy: Float, radius: Float) {
        if (radius <= 0f) return
        val checkpoint = canvas.save()
        canvas.translate(cx, cy)
        val scale = radius / coreRadius
        canvas.scale(scale, scale)
        highlightPaint.color = Color.argb(145, 255, 255, 255)
        canvas.drawArc(highlightArc, 205f, 74f, false, highlightPaint)
        canvas.restoreToCount(checkpoint)
    }

    /** 画在半透明核心之上的磨砂折射与边缘色散。 */
    private fun drawRefraction(canvas: Canvas) {
        val radius = coreRadius.toFloat()
        val checkpoint = canvas.save()
        clip.reset()
        clip.addCircle(0f, 0f, radius - dp(2f), Path.Direction.CW)
        canvas.clipPath(clip)
        val bulge = 1.13f
        canvas.translate(-dp(3.2f).toFloat(), -dp(2.4f).toFloat())
        canvas.scale(bulge, 0.91f, 0f, 0f)
        refractionPaint.shader = refractionGradient
        canvas.drawCircle(0f, 0f, radius, refractionPaint)
        refractionPaint.style = Paint.Style.STROKE
        refractionPaint.strokeWidth = dp(3.2f).toFloat()
        refractionPaint.shader = null
        refractionPaint.color = Color.argb(34, 255, 255, 255)
        canvas.drawOval(
            -radius * 0.78f, -radius * 0.68f,
            radius * 0.82f, radius * 0.72f, refractionPaint,
        )
        refractionPaint.style = Paint.Style.FILL
        dispersionPaint.style = Paint.Style.STROKE
        dispersionPaint.strokeCap = Paint.Cap.ROUND
        dispersionPaint.isAntiAlias = true
        dispersionPaint.shader = glassEdgeGradient
        dispersionPaint.color = Color.WHITE
        dispersionPaint.strokeWidth = dp(1.15f).toFloat()
        canvas.drawCircle(0f, 0f, radius - dp(0.7f), dispersionPaint)
        dispersionPaint.shader = null
        canvas.restoreToCount(checkpoint)
    }

    private fun dp(value: Float): Int = Math.round(value * density)
}

/** 通过玻璃透镜（轻微凸起）绘制通知图标。 */
internal object BubbleIconRenderer {
    private const val MESH = 8
    private val PAINT = Paint(
        Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG,
    )
    private val CACHE = WeakHashMap<Drawable, MutableMap<Int, Bitmap>>()

    fun draw(
        canvas: Canvas,
        drawable: Drawable?,
        centerX: Float,
        centerY: Float,
        radius: Float,
        clip: Path,
    ) {
        if (drawable == null || radius <= 0f) return
        val size = maxOf(2, Math.round(radius * 2f))
        val bitmap = bitmapFor(drawable, size)
        val vertices = FloatArray((MESH + 1) * (MESH + 1) * 2)
        var offset = 0
        for (row in 0..MESH) {
            val ny = row * 2f / MESH - 1f
            for (column in 0..MESH) {
                val nx = column * 2f / MESH - 1f
                val distanceSquared = minOf(1f, nx * nx + ny * ny)
                val horizontalLens = 1f + 0.22f * (1f - distanceSquared)
                val verticalLens = 1f + 0.16f * (1f - distanceSquared)
                val centerBias = 1f - distanceSquared
                vertices[offset] = centerX + radius * nx * horizontalLens -
                    radius * 0.055f * centerBias
                offset += 1
                vertices[offset] = centerY + radius * ny * verticalLens -
                    radius * 0.035f * centerBias
                offset += 1
            }
        }

        clip.reset()
        clip.addCircle(centerX, centerY, radius, Path.Direction.CW)
        val checkpoint = canvas.save()
        canvas.clipPath(clip)
        canvas.drawBitmapMesh(bitmap, MESH, MESH, vertices, 0, null, 0, PAINT)
        canvas.restoreToCount(checkpoint)
    }

    @Synchronized
    private fun bitmapFor(drawable: Drawable, size: Int): Bitmap {
        val sizes = CACHE.getOrPut(drawable) { HashMap() }
        val cached = sizes[size]
        if (cached != null && !cached.isRecycled) return cached
        // 原样绘制通知中的图标：形状与通知中心显示一致。
        // 无头像时所用应用图标本身为圆角方形；不额外放大，也不改形。
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawable.setBounds(0, 0, size, size)
        drawable.draw(canvas)
        sizes[size] = bitmap
        return bitmap
    }

}

/**
 * 气泡窗口的参数、屏幕可取范围与位置读写。
 *
 * 窗口边长、贴边横坐标与可拖动范围只在这里读写。各协作类通过 [params] 调整位置，
 * 再经 [updateLayout] 提交；提交失败的异常在本地收口，不会外抛到宿主。
 * 落点与范围的换算见 logic/BubbleSurfaceGeometry。
 *
 * @param density 像素密度读取口；换算 dp 尺寸时按需读取。
 */
internal class BubbleSurfaceWindow(
    context: Context,
    private val state: BubbleSurfaceState,
    private val density: () -> Float,
) {
    private val resources: Resources = context.resources

    /** 宿主的窗口服务；取不到时窗口无法挂出，输入法避让也随之跳过。 */
    val windowManager: WindowManager? = context.getSystemService(WindowManager::class.java)

    /** 窗口布局参数。位置字段由各协作类按需读写，改动后须经 [updateLayout] 提交。 */
    val params: WindowManager.LayoutParams = WindowManager.LayoutParams(
        state.viewSize,
        state.viewSize,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
        PixelFormat.TRANSLUCENT,
    )

    /** 屏幕宽度（像素）。 */
    var screenWidth = 0
        private set

    /** 最近一次浮动位置；贴边是临时状态，弹回时用它。 */
    var floatingX = 0
        private set
    var floatingY = 0
        private set

    /** 窗口左上角的可取范围（像素）：横向为 visibleLeft 至 visibleRight，纵向为 safeTop 至 safeBottom。 */
    var visibleLeft = 0
        private set
    var visibleRight = 0
        private set
    var safeTop = 0
        private set
    var safeBottom = 0
        private set

    /** 当前是否为横屏。 */
    var landscape = false
        private set

    private var positionListener: BubbleSurfaceView.PositionListener? = null

    init {
        params.gravity = Gravity.TOP or Gravity.LEFT
        params.setFitInsetsTypes(0)
        params.layoutInDisplayCutoutMode =
            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        applyTitle()
    }

    /** 窗口标题带气泡缩放：system_server 的触摸区钩子据此把窗口裁剪成可见圆形。 */
    private fun applyTitle() {
        params.setTitle("Bubble notification#" + state.bubbleScale)
    }

    /** 按当前窗口尺寸重算可拖动范围，不移动气泡。 */
    fun refreshSafeBounds() {
        val bounds = windowManager!!.currentWindowMetrics.bounds
        val insets = windowManager!!.currentWindowMetrics.windowInsets
        val bars = insets.getInsetsIgnoringVisibility(
            WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout(),
        )
        val range = BubbleSurfaceGeometry.windowRange(
            displayWidth = bounds.width(),
            displayHeight = bounds.height(),
            insetLeft = bars.left,
            insetRight = bars.right,
            insetTop = bars.top,
            insetBottom = bars.bottom,
            windowSize = state.viewSize,
            density = density(),
        )
        screenWidth = bounds.width()
        visibleLeft = range.visibleLeft
        visibleRight = range.visibleRight
        safeTop = range.safeTop
        safeBottom = range.safeBottom
    }

    /** 当前可取范围。 */
    fun range(): BubbleSurfaceWindowRange =
        BubbleSurfaceWindowRange(visibleLeft, visibleRight, safeTop, safeBottom)

    /** 按设置的落点解析窗口位置；贴边的落点改用贴边横坐标。 */
    fun resolvePosition(config: BubbleVisualConfig) {
        refreshSafeBounds()

        landscape = resources.configuration.orientation ==
            Configuration.ORIENTATION_LANDSCAPE
        val horizontalRange = BubbleSurfaceGeometry.rangeLength(visibleLeft, visibleRight)
        val verticalRange = BubbleSurfaceGeometry.rangeLength(safeTop, safeBottom)
        params.x = BubbleSurfaceGeometry.percentOrigin(
            visibleLeft, horizontalRange, config.positionX(landscape),
        )
        params.y = BubbleSurfaceGeometry.percentOrigin(
            safeTop, verticalRange, config.positionY(landscape),
        )
        state.dockState = state.dockState.shown(config.dockEdge(landscape))
        if (state.dockedEdge != 0) dockHorizontally()
        rememberFloatingPosition()
    }

    /** 贴边的横坐标只由贴边方向决定，直接按方向重算。 */
    fun dockHorizontally() {
        params.x = BubbleGeometry.dockWindowX(state.dockedEdge, state.viewSize, screenWidth)
    }

    /** 在浮层挂出之前应用运行时记录的落点（像素）。 */
    fun applyRuntimePosition(x: Int, y: Int, edge: Int) {
        params.x = x
        params.y = y
        state.dockState = state.dockState.shown(edge)
        rememberFloatingPosition()
    }

    /** 在浮层挂出之前应用已保存的落点。 */
    fun applyPersistedPosition(xPercent: Int, yPercent: Int, edge: Int) {
        val horizontalRange = BubbleSurfaceGeometry.rangeLength(visibleLeft, visibleRight)
        val verticalRange = BubbleSurfaceGeometry.rangeLength(safeTop, safeBottom)
        state.dockState = state.dockState.shown(edge)
        params.x = BubbleSurfaceGeometry.clampedPercentOrigin(
            visibleLeft, horizontalRange, xPercent,
        )
        params.y = BubbleSurfaceGeometry.clampedPercentOrigin(safeTop, verticalRange, yPercent)
        if (state.dockedEdge != 0) dockHorizontally()
        rememberFloatingPosition()
    }

    /** 浮动时把当前位置记为最近一次浮动位置；贴边位置不记录。 */
    fun rememberFloatingPosition() {
        if (state.dockedEdge == 0) {
            floatingX = params.x
            floatingY = params.y
        }
    }

    /**
     * 把视图挂到窗口上。
     *
     * @param noticeOnly 是否只通知：决定窗口是否接收触摸。
     * @param onAttached 挂出成功后立即执行的动作。
     * @return 是否挂出成功；失败原因保存在 [BubbleSurfaceState.shownError]。
     */
    fun attach(view: View, noticeOnly: Boolean, onAttached: Runnable): Boolean {
        val wm = windowManager
        if (state.attached || wm == null) return false
        state.noticeOnly = noticeOnly
        applyNoticeOnlyFlag(view)
        try {
            wm.addView(view, params)
            state.attached = true
            onAttached.run()
        } catch (error: Throwable) {
            state.shownError = error
            return false
        }
        return true
    }

    /** 立即摘下窗口；未挂出时不做任何事。 */
    fun detach(view: View) {
        if (!state.attached) return
        try {
            windowManager!!.removeViewImmediate(view)
        } catch (ignored: Throwable) {
        }
        state.attached = false
    }

    /** 提交当前的 [params]；宿主拒绝这次布局时保持原位置。 */
    fun updateLayout(view: View) {
        try {
            windowManager!!.updateViewLayout(view, params)
        } catch (ignored: Throwable) {
        }
    }

    /**
     * 按 [BubbleSurfaceState.noticeOnly] 同步窗口的触摸标志。
     *
     * FLAG_NOT_TOUCHABLE 让 WMS 在命中测试里直接跳过这块窗口，事件落到下层应用；
     * 只加不减会留下「开着只通知、关掉后气泡点不动」的残留，所以两种状态都要显式写一遍。
     * 未挂出时只改字段，addView 时一次生效，避免对未 attach 的窗口调 updateViewLayout。
     */
    fun applyNoticeOnlyFlag(view: View) {
        val wanted = WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        params.flags = if (state.noticeOnly) {
            params.flags or wanted
        } else {
            params.flags and wanted.inv()
        }
        if (!state.attached || state.dismissing) return
        try {
            windowManager!!.updateViewLayout(view, params)
        } catch (error: Throwable) {
            state.shownError = error
            ModuleLog.warn("BUBBLE_NOTICE_ONLY_FLAG_FAILED", error)
        }
    }

    /**
     * 以中心为锚缩放窗口。
     *
     * 绘制坐标系是固定的设计空间，缩放只体现在窗口边长上；位置不动会使气泡视觉上向右下角扩张，
     * 因此窗口原点随边长变化量的一半偏移。
     */
    fun resize(view: View, nextScale: Float) {
        if (nextScale == state.bubbleScale) return
        val previousSize = state.viewSize
        state.bubbleScale = nextScale
        state.viewSize = BubbleGeometry.windowSizePx(state.designSize, state.bubbleScale)
        val delta = BubbleSurfaceGeometry.centeredResizeOffset(previousSize, state.viewSize)
        params.x += delta
        params.y += delta
        params.width = state.viewSize
        params.height = state.viewSize
        applyTitle()
        if (state.attached && !state.dismissing) {
            try {
                windowManager!!.updateViewLayout(view, params)
            } catch (error: Throwable) {
                ModuleLog.warn("BUBBLE_RESIZE_FAILED", error)
            }
        }
        view.requestLayout()
        view.invalidate()
    }

    /** 取消贴边后把窗口横坐标收口到屏幕内并提交；宿主拒绝时记录异常。 */
    fun releaseToScreen(view: View) {
        params.x = BubbleSurfaceGeometry.clampToInt(
            params.x, 0, Math.max(0, screenWidth - state.viewSize),
        )
        if (!state.attached || state.dismissing) return
        try {
            windowManager!!.updateViewLayout(view, params)
        } catch (error: Throwable) {
            state.shownError = error
        }
    }

    fun setOnPositionChangedListener(listener: BubbleSurfaceView.PositionListener?) {
        positionListener = listener
    }

    /** 向协调器上报当前位置的百分比；只有浮动位置才更新最近一次浮动坐标。 */
    fun notifyPositionChanged() {
        val percent = BubbleSurfaceGeometry.positionPercent(params.x, params.y, range())
        rememberFloatingPosition()
        positionListener?.onPositionChanged(landscape, percent.x, percent.y, state.dockedEdge)
    }

    /** 气泡窗口的逻辑边界：避让输入法期间报告避让前的位置。 */
    fun getWindowBounds(): Rect {
        val logicalY = if (state.imeAvoiding) state.imeRestoreY else params.y
        return Rect(
            params.x, logicalY,
            params.x + state.viewSize, logicalY + state.viewSize,
        )
    }

    /** 可见主体气泡的边界（不含浮层的透明内边距）。 */
    fun getCoreBounds(): Rect {
        val radius = Math.round(dp(BubbleGeometry.CORE_RADIUS_DP) * state.bubbleScale)
        val centerX = params.x + state.viewSize / 2
        val centerY = params.y + state.viewSize / 2
        return Rect(
            centerX - radius, centerY - radius,
            centerX + radius, centerY + radius,
        )
    }

    private fun dp(value: Float): Int = BubbleSurfaceGeometry.dpToPx(value, density())
}

/**
 * 气泡窗口的位置迁移：贴边、从贴边弹回浮动位置、避让输入法与到点收边。
 *
 * 迁移都用 ValueAnimator 逐帧改写窗口横纵坐标并提交布局；迁移结束才通知协调器位置变化，
 * 贴边动画结束时按需进入变暗留置。横纵坐标的收口与目标位置换算见 logic/BubbleSurfaceGeometry。
 *
 * @param enterTimeoutDim 贴边动画结束后的变暗留置入口；变暗留置属于视图的到点流程，因此交回视图执行。
 * @param density 像素密度读取口；换算 dp 阈值时按需读取。
 */
internal class BubbleSurfaceDocking(
    private val view: View,
    private val state: BubbleSurfaceState,
    private val window: BubbleSurfaceWindow,
    private val motion: BubbleSurfaceMotion,
    private val mainHandler: Handler,
    private val enterTimeoutDim: () -> Unit,
    private val density: () -> Float,
) {
    private var dockAnimator: ValueAnimator? = null
    private var imeAnimator: ValueAnimator? = null
    private var imeTargetY = Int.MIN_VALUE
    private var layoutChangedAction: (() -> Unit)? = null

    /** 输入法避让的轮询动作：每次检查后按固定间隔重新排入队列。 */
    val imeAvoidanceAction = Runnable { updateImeAvoidance() }

    private val attached: Boolean get() = state.attached
    private val dismissing: Boolean get() = state.dismissing
    private val dockedEdge: Int get() = state.dockedEdge
    private val dragging: Boolean get() = state.dragging
    private val imeAvoiding: Boolean get() = state.imeAvoiding
    private val params get() = window.params

    /** 停止输入法避让的轮询；视图收起或色散前调用。 */
    fun cancelImeAvoidance() {
        mainHandler.removeCallbacks(imeAvoidanceAction)
    }

    /**
     * 从贴边状态弹回浮动位置。新消息到达时调用：贴边只是上一条气泡的临时收起状态，
     * 不应该让下一条消息继续半隐藏在边上。
     */
    fun popOut() {
        if (!attached || dockedEdge == 0 || dismissing) return
        state.dockState = state.dockState.float()
        motion.stopBreathingAnimation()
        motion.stopDockBreathing()
        dockAnimator?.cancel()
        dockAnimator = null
        val targetX = BubbleSurfaceGeometry.clampToInt(
            window.floatingX, window.visibleLeft, window.visibleRight,
        )
        val targetY = BubbleSurfaceGeometry.clampToInt(window.floatingY, window.safeTop, window.safeBottom)
        val startX = params.x
        val startY = params.y
        val animator = ValueAnimator.ofFloat(0f, 1f)
        animator.duration = 220L
        animator.interpolator = DecelerateInterpolator()
        animator.addUpdateListener { a ->
            val progress = a.animatedValue as Float
            params.x = Math.round(BubbleSurfaceCurves.lerp(startX.toFloat(), targetX.toFloat(), progress))
            params.y = Math.round(BubbleSurfaceCurves.lerp(startY.toFloat(), targetY.toFloat(), progress))
            window.updateLayout(view)
        }
        animator.addListener(object : AnimatorListenerAdapter() {
            private var canceled = false

            override fun onAnimationCancel(animation: Animator) {
                canceled = true
            }

            override fun onAnimationEnd(animation: Animator) {
                if (canceled) return
                window.notifyPositionChanged()
                motion.startBreathingAnimation()
            }
        })
        dockAnimator = animator
        animator.start()
        view.animate().cancel()
        view.animate().alpha(1f).setDuration(180L).start()
    }

    /** 贴边到 [edge]（-1 左，1 右）；[dimAfterDock] 为 true 时贴边动画结束后进入变暗留置。 */
    fun animateToDock(edge: Int, dimAfterDock: Boolean = false) {
        if (!attached || !state.dockingAllowed) return
        if (dockedEdge == 0) {
            window.rememberFloatingPosition()
        }
        state.dockState = state.dockState.dock(edge)
        motion.stopDockBreathing()
        val startX = params.x
        val targetX = BubbleGeometry.dockWindowX(dockedEdge, state.viewSize, window.screenWidth)
        dockAnimator?.cancel()
        val animator = ValueAnimator.ofInt(startX, targetX)
        animator.duration = 260L
        animator.interpolator = DecelerateInterpolator(1.7f)
        animator.addUpdateListener { a ->
            params.x = a.animatedValue as Int
            window.updateLayout(view)
        }
        animator.addListener(object : AnimatorListenerAdapter() {
            private var canceled = false

            override fun onAnimationCancel(animation: Animator) {
                canceled = true
            }

            override fun onAnimationEnd(animation: Animator) {
                dockAnimator = null
                if (!canceled) {
                    window.notifyPositionChanged()
                    if (dimAfterDock) {
                        // 贴边完成后才进入变暗留置，不启动贴边呼吸。
                        enterTimeoutDim()
                    } else {
                        motion.startDockBreathing()
                    }
                }
            }
        })
        view.animate().cancel()
        view.animate()
            .alpha(BubbleSurfaceCurves.DOCKED_ALPHA).scaleX(1f).scaleY(1f).setDuration(180L).start()
        dockAnimator = animator
        animator.start()
    }

    /** 到点收边：按气泡中心离哪侧更近，走贴边动画（与拖动松手共用方向与停靠公式）。 */
    fun collapseToEdge(dimAfterDock: Boolean = false) {
        if (!attached || dismissing) return
        val centerX = params.x + state.viewSize / 2f
        animateToDock(BubbleGeometry.nearestDockEdge(centerX, window.screenWidth), dimAfterDock)
    }

    /**
     * 检查输入法是否弹出并迁移窗口：弹出时上移到面板之上，收起后回到避让前的位置。
     *
     * 拖动期间不处理，只维持轮询；未挂出时停止轮询。
     */
    private fun updateImeAvoidance() {
        val wm = window.windowManager
        if (!attached || wm == null) return
        if (dragging) {
            if (imeAvoiding) state.imeRestoreY = params.y
            mainHandler.postDelayed(imeAvoidanceAction, 100L)
            return
        }
        try {
            val metrics = wm.currentWindowMetrics
            val bounds = metrics.bounds
            val windowInsets = metrics.windowInsets
            val ime = windowInsets.getInsets(WindowInsets.Type.ime())
            val visible = BubbleSurfaceGeometry.isImeVisible(
                windowInsets.isVisible(WindowInsets.Type.ime()),
                ime.bottom,
                density(),
            )
            var targetY = params.y
            if (visible) {
                if (!imeAvoiding) {
                    state.imeAvoiding = true
                    state.imeRestoreY = params.y
                }
                val imeTop = bounds.bottom - ime.bottom
                targetY = BubbleSurfaceGeometry.imeAvoidY(
                    state.imeRestoreY, imeTop, state.viewSize, window.safeTop, density(),
                )
            } else if (imeAvoiding) {
                targetY = state.imeRestoreY
            }
            animateImeTo(targetY, !visible && imeAvoiding)
        } catch (ignored: Throwable) {
        }
        // 可见性变化靠轮询，实际位移由 ValueAnimator 逐帧推进，轮询间隔的阶梯感才不会体现在位移上。
        if (attached) mainHandler.postDelayed(imeAvoidanceAction, 100L)
    }

    /**
     * 把窗口纵坐标动画迁移到 [targetY]。
     *
     * @param restoring 为 true 表示输入法已收起、正在回到避让前的位置；到位后清除避让状态。
     */
    private fun animateImeTo(targetY: Int, restoring: Boolean) {
        val target = BubbleSurfaceGeometry.clampToInt(targetY, window.safeTop, window.safeBottom)
        val running = imeAnimator
        if (running != null && running.isRunning && imeTargetY == target) return
        if (params.y == target) {
            if (restoring) state.imeAvoiding = false
            return
        }
        imeAnimator?.cancel()
        val startY = params.y
        imeTargetY = target
        val animator = ValueAnimator.ofInt(startY, target)
        animator.duration = if (restoring) 230L else 180L
        animator.interpolator = DecelerateInterpolator(1.35f)
        animator.addUpdateListener { animation ->
            if (!attached) return@addUpdateListener
            params.y = animation.animatedValue as Int
            window.updateLayout(view)
            layoutChangedAction?.invoke()
        }
        animator.addListener(object : AnimatorListenerAdapter() {
            private var canceled = false

            override fun onAnimationCancel(animation: Animator) {
                canceled = true
            }

            override fun onAnimationEnd(animation: Animator) {
                if (!canceled && restoring && Math.abs(params.y - state.imeRestoreY) <= 2) {
                    params.y = state.imeRestoreY
                    state.imeAvoiding = false
                }
                if (imeAnimator === animation) imeAnimator = null
            }
        })
        imeAnimator = animator
        animator.start()
    }

    /** 位置迁移的每一帧都会通知：内容卡据此跟随气泡重新锚定。 */
    fun setOnLayoutChangedAction(action: (() -> Unit)?) {
        layoutChangedAction = action
    }
}

/**
 * 气泡的触摸识别与拖动：长按、长按后上滑、拖动，以及抬手时的甩动分类与落点收尾。
 *
 * 识别过程只改写本类的指针状态。按下时撤销变暗留置、开始收起、摘下窗口这三步属于视图的
 * 收起流程与停留计时，经构造时传入的动作交回视图执行。阈值判定见 logic/BubbleSurfaceGestureRules，
 * 落点换算见 logic/BubbleSurfaceGeometry。
 *
 * @param touchSlop 系统的触摸阈值（像素）：位移超过它才开始拖动。
 * @param timeoutAction 视图的到点动作：拖动开始时取消，按浮动落点收尾后重新排队。
 * @param restoreFromTimeoutDim 按下时执行：撤销变暗留置。
 * @param onDismissing 开始收起时执行：先于退场动画通知协调器。
 * @param removeImmediately 摘下窗口并回调收起完成。
 * @param density 像素密度读取口；换算 dp 阈值时按需读取。
 */
internal class BubbleSurfaceGesture(
    private val view: View,
    private val state: BubbleSurfaceState,
    private val window: BubbleSurfaceWindow,
    private val motion: BubbleSurfaceMotion,
    private val docking: BubbleSurfaceDocking,
    private val mainHandler: Handler,
    private val touchSlop: Int,
    private val timeoutAction: Runnable,
    private val restoreFromTimeoutDim: () -> Unit,
    private val onDismissing: () -> Unit,
    private val removeImmediately: () -> Unit,
    private val density: () -> Float,
) {
    private var dragStartedAction: (() -> Unit)? = null
    private var bottomDismissAction: (() -> Unit)? = null
    private var longPressCallback: (() -> Unit)? = null
    private var expandGestureAction: (() -> Unit)? = null
    private var swipeListener: BubbleSurfaceView.SwipeListener? = null

    /** 长按已经成立：抬手时触发「展开」，上滑时转为展开手势。 */
    private var longPressHandled = false
    private var pointerDown = false

    /** 本次拖动开始的时刻：抬手时用于区分「快速甩动」与「正常拖动」。 */
    private var dragStartedAt = 0L

    /** 拖动期间的速度采样：只用来判断「快速下甩收起」，不参与位置计算。 */
    private var velocityTracker: VelocityTracker? = null
    private var lastVelocityY = 0f
    private var downRawX = 0f
    private var downRawY = 0f

    /** 按下时的窗口位置：甩动收尾时回到这里。 */
    private var downWindowX = 0
    private var downWindowY = 0

    private val longPressAction = Runnable { handleLongPress() }

    private val attached: Boolean get() = state.attached
    private val dismissing: Boolean get() = state.dismissing
    private val bursting: Boolean get() = state.bursting
    private val dockedEdge: Int get() = state.dockedEdge
    private val dragging: Boolean get() = state.dragging
    private val timeoutDimmed: Boolean get() = state.timeoutDimmed
    private val params get() = window.params

    fun onTouchEvent(event: MotionEvent): Boolean {
        if (bursting) return true
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                restoreFromTimeoutDim()
                pointerDown = true
                state.dockState = state.dockState.stopDrag()
                longPressHandled = false
                downRawX = event.rawX
                downRawY = event.rawY
                downWindowX = params.x
                downWindowY = params.y
                releaseVelocityTracker()
                velocityTracker = VelocityTracker.obtain().also { it.addMovement(event) }
                lastVelocityY = 0f
                mainHandler.postDelayed(longPressAction, BubbleSurfaceGestureRules.LONG_PRESS_DELAY_MS)
            }
            MotionEvent.ACTION_MOVE -> {
                velocityTracker?.addMovement(event)
                val distanceX = event.rawX - downRawX
                val distanceY = event.rawY - downRawY
                if (BubbleSurfaceGestureRules.isExpandSwipe(
                        longPressHandled, dragging, distanceX, distanceY, density(),
                    )
                ) {
                    // 长按后上滑：展开排队的气泡，而不是拖动该条目。
                    // 其它方向仍按拖动处理。
                    longPressHandled = false
                    pointerDown = false
                    mainHandler.removeCallbacks(longPressAction)
                    val expand = expandGestureAction
                    view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    expand?.invoke()
                    return true
                }
                if (!dragging &&
                    BubbleSurfaceGestureRules.isDragStart(distanceX, distanceY, touchSlop)
                ) {
                    // 移动超过触摸阈值即开始拖动：气泡遮挡内容时无需长按即可移开。
                    // 长按仍是「展开排队」的入口（见 ACTION_UP）。
                    mainHandler.removeCallbacks(longPressAction)
                    beginDrag()
                }
                if (dragging) updateDrag(distanceX, distanceY)
            }
            MotionEvent.ACTION_UP -> {
                mainHandler.removeCallbacks(longPressAction)
                pointerDown = false
                lastVelocityY = sampleVelocityY(event)
                releaseVelocityTracker()
                if (dragging) {
                    finishDrag(event.rawX, event.rawY)
                } else if (longPressHandled) {
                    longPressHandled = false
                    val longPress = longPressCallback
                    if (longPress != null && !dismissing) longPress.invoke()
                    return true
                } else if (dispatchSwipe(event.rawX - downRawX, event.rawY - downRawY)) {
                    return true
                } else if (isCoreTouch(event)) {
                    view.performClick()
                }
            }
            MotionEvent.ACTION_CANCEL -> {
                mainHandler.removeCallbacks(longPressAction)
                pointerDown = false
                releaseVelocityTracker()
                if (dragging) finishDrag()
            }
            else -> return true
        }
        return true
    }

    /** 开始拖动：清掉贴边与变暗，停掉装饰动效，并以放大的视觉反馈提示已进入拖动。 */
    private fun beginDrag() {
        if (!pointerDown || dismissing || !attached) return
        // 拖动从任意状态进入统一的 Dragging：清掉贴边与变暗，后续按浮动位置收尾。
        state.dockState = state.dockState.startDrag()
        dragStartedAt = SystemClock.uptimeMillis()
        // 拖动由移动触发而非长按：进入拖动后清除长按标记，抬手时不会补发「展开」动作。
        longPressHandled = false
        mainHandler.removeCallbacks(timeoutAction)
        motion.stopBreathingAnimation()
        motion.stopLandingAnimation()
        motion.stopDockBreathing()
        view.alpha = 1f
        view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        dragStartedAction?.invoke()
        view.animate().cancel()
        view.animate().scaleX(1.08f).scaleY(1.08f).setDuration(140L).start()
    }

    /** 长按到时：设有展开回调时标记长按成立并震动；没有回调时长按即开始拖动。 */
    private fun handleLongPress() {
        if (!pointerDown || dismissing || !attached) return
        val callback = longPressCallback
        if (callback != null) {
            longPressHandled = true
            view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            return
        }
        beginDrag()
    }

    /** 拖动中让窗口跟随指针：横向允许移出至多半个窗口，纵向限制在可取范围内。 */
    private fun updateDrag(distanceX: Float, distanceY: Float) {
        params.x = BubbleSurfaceGeometry.dragX(
            downWindowX, distanceX, state.viewSize, window.screenWidth,
        )
        params.y = BubbleSurfaceGeometry.dragY(downWindowY, distanceY, window.safeTop, window.safeBottom)
        window.updateLayout(view)
    }

    /**
     * 结束拖动。
     *
     * 只有快速纵向甩动（时长、距离和方向都满足阈值）才会恢复拖动前的位置并执行
     * 上甩展开或下甩收起。普通拖动（包括慢速下拉）一律按落点收尾，避免误关气泡。
     */
    private fun finishDrag(rawX: Float? = null, rawY: Float? = null) {
        state.dockState = state.dockState.stopDrag()
        val elapsed = SystemClock.uptimeMillis() - dragStartedAt
        if (rawX != null && rawY != null) {
            val distanceX = rawX - downRawX
            val distanceY = rawY - downRawY
            if (BubbleSurfaceGestureRules.isReleaseSwipe(
                    elapsed, distanceX, distanceY, lastVelocityY, density(),
                )
            ) {
                params.x = downWindowX
                params.y = downWindowY
                window.updateLayout(view)
                dispatchSwipe(distanceX, distanceY)
                return
            }
        }
        params.y = BubbleSurfaceGeometry.clampToInt(params.y, window.safeTop, window.safeBottom)
        val centerX = params.x + state.viewSize / 2f
        val snapDistance = dp(BubbleGeometry.DOCK_SNAP_DP).toFloat()
        val releaseEdge =
            BubbleGeometry.releaseDockEdge(centerX, window.screenWidth, snapDistance)
        when (val landing = BubbleSurfaceGeometry.dragLanding(
                params.y, releaseEdge, state.dockingAllowed,
                BubbleSurfaceGeometry.bottomDismissLimit(window.safeBottom, density()),
            )
        ) {
            BubbleSurfaceDragLanding.DismissToBottom -> {
                dismissToBottom()
                return
            }
            is BubbleSurfaceDragLanding.Dock -> docking.animateToDock(landing.edge)
            BubbleSurfaceDragLanding.StayFloating -> {
                // 关闭吸附（即时建议的「建议不贴边」）时，靠边松手也留在浮动位置并走浮动收尾
                // （夹到可见范围并记录落点）：交给 animateToDock 会在其内部提前返回，
                // 位置既未夹紧，也未通知协调器。
                motion.stopDockBreathing()
                state.dockState = state.dockState.float()
                motion.restoreVisibleAlpha()
                params.x = BubbleSurfaceGeometry.clampToInt(
                    params.x, window.visibleLeft, window.visibleRight,
                )
                window.updateLayout(view)
                window.notifyPositionChanged()
            }
        }
        view.animate().cancel()
        view.animate()
            .alpha(BubbleSurfaceCurves.restingAlpha(dockedEdge != 0))
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(220L)
            .setInterpolator(DecelerateInterpolator())
            .start()
        if (dockedEdge == 0) {
            if (!state.landingSuppressed) {
                motion.startBreathingAnimation()
            }
            if (BubbleSurfacePermits.hasPendingTimeout(state.timeoutSuspended, state.timeoutSeconds)) {
                mainHandler.postDelayed(timeoutAction, state.timeoutSeconds * 1000L)
            }
        }
    }

    /** 拖到屏幕下缘后收起：先通知协调器，再缩小下坠淡出。 */
    private fun dismissToBottom() {
        if (!attached || dismissing) return
        // 先通知协调器记录被收起条目，再触发清队：动画期间入队的新条目不能被清掉。
        onDismissing()
        bottomDismissAction?.invoke()
        mainHandler.removeCallbacks(timeoutAction)
        mainHandler.removeCallbacks(longPressAction)
        motion.stopBreathingAnimation()
        motion.stopLandingAnimation()
        motion.stopDockBreathing()
        view.animate().cancel()
        view.animate().alpha(0f).scaleX(0.38f).scaleY(0.38f)
            .translationY(dp(76f) * state.bubbleScale).setDuration(260L)
            .setInterpolator(DecelerateInterpolator(1.6f))
            .setListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    removeImmediately()
                }
            }).start()
    }

    /** 抬手时的纵向速度（px/s）；没有采样到时返回 0，退回距离判据。 */
    private fun sampleVelocityY(event: MotionEvent): Float {
        val tracker = velocityTracker ?: return 0f
        tracker.addMovement(event)
        tracker.computeCurrentVelocity(1000)
        return tracker.yVelocity
    }

    internal fun releaseVelocityTracker() {
        velocityTracker?.recycle()
        velocityTracker = null
    }

    /** 未拖动时抬手，位移按甩动处理；返回 false 表示位移不足以构成甩动。 */
    private fun dispatchSwipe(distanceX: Float, distanceY: Float): Boolean {
        when (val swipe = BubbleSurfaceGestureRules.swipeOf(distanceX, distanceY, density())) {
            null -> return false
            is BubbleSurfaceSwipe.ToEdge -> {
                if (state.dockingAllowed) docking.animateToDock(swipe.edge)
            }
            is BubbleSurfaceSwipe.Vertical -> swipeListener?.onSwipe(swipe.up)
        }
        return true
    }

    /** 按下点是否落在气泡的圆形触摸区（核心半径加点按余量）内。 */
    private fun isCoreTouch(event: MotionEvent): Boolean {
        val dx = event.x - view.width / 2f
        val dy = event.y - view.height / 2f
        val touchRadius = dp(BubbleGeometry.CORE_RADIUS_DP) * state.bubbleScale +
            dp(BubbleGeometry.TOUCH_SLOP_DP)
        return BubbleSurfaceGestureRules.isInsideTouchRadius(dx, dy, touchRadius)
    }

    // ---- 视图在收起、色散时调用的清理 ----

    /** 视图收起或色散开始时调用：清除按下标志，之后到达的抬手不触发点击。 */
    fun clearPointer() {
        pointerDown = false
    }

    /** 取消排队中的长按判定。 */
    fun cancelLongPress() {
        mainHandler.removeCallbacks(longPressAction)
    }

    // ---- 回调 ----

    fun setOnLongPressAction(action: (() -> Unit)?) {
        longPressCallback = action
    }

    fun setOnExpandGestureAction(action: (() -> Unit)?) {
        expandGestureAction = action
    }

    fun setOnDragStartedAction(action: (() -> Unit)?) {
        dragStartedAction = action
    }

    fun setOnBottomDismissAction(action: (() -> Unit)?) {
        bottomDismissAction = action
    }

    fun setOnSwipeListener(listener: BubbleSurfaceView.SwipeListener?) {
        swipeListener = listener
    }

    private fun dp(value: Float): Int = BubbleSurfaceGeometry.dpToPx(value, density())
}

/**
 * 系统原生气泡展开样式。
 *
 * 对齐平台气泡栈的行为：主气泡后折叠的那一叠在**其自身位置**展开成一行
 * （不足时折成两行），动效按 Material 错峰节奏推进。玻璃壳体、图标、角标
 * 与「跳动」曲线全部取自当前气泡设置，展开后的每个气泡与屏幕上的气泡一致。
 * 点击某个条目打开对应通知/建议，点击其它位置收回；一段时间无操作也会自动收回。
 */
@SuppressLint("ViewConstructor")
internal class BubbleStackOverlay(
    context: Context,
    icons: List<Drawable>,
    badges: List<Drawable?>,
    private val appearance: BubbleStackAppearance,
    anchor: Rect,
    opacity: Float,
    private val clickListener: (Int) -> Unit,
    private val collapsedListener: (BubbleStackOverlay) -> Unit,
) : View(context) {
    private val handler = Handler(Looper.getMainLooper())
    private val icons: ArrayList<Drawable> = ArrayList(icons)

    /** 应用角标，与 [icons] 一一对应；没有角标的条目放 null。 */
    private val badges: ArrayList<Drawable?> = ArrayList(badges)

    /** 玻璃壳体：与主气泡共用同一份绘制。 */
    private val glass = BubbleGlass(context)

    private val pressPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val clip = Path()

    private val anchorX: Float
    private val anchorY: Float
    private val mainRadius: Float
    private val mainOpacity: Float

    private val windowManager: WindowManager? =
        context.getSystemService(WindowManager::class.java)
    private val params = WindowManager.LayoutParams(
        WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        setTitle("Bubble notification row")
    }

    private val idleCollapseAction = Runnable { dismiss() }
    private val insetPollAction = Runnable { updateInsetAvoidance() }
    private val bounceRestartAction = Runnable { startBounce() }

    private val bounceAnimator: ValueAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = BOUNCE_DURATION_MS
        interpolator = LinearInterpolator()
        addUpdateListener { value ->
            bounceProgress = value.animatedValue as Float
            if (attached) invalidate()
        }
        addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                bounceProgress = -1f
                if (attached && !collapsing) {
                    handler.postDelayed(bounceRestartAction, BOUNCE_PAUSE_MS)
                }
            }
        })
    }

    private var animator: ValueAnimator? = null
    private var progress = 0f

    /** 当前「跳动」进度（0–1）；-1 表示静止（未开启动效，或两次跳动之间）。 */
    private var bounceProgress = -1f
    private var imeBottomInset = 0
    private var navigationBottomInset = 0
    private var statusTopInset = 0
    private var attached = false
    private var collapsing = false
    /**
     * 某个条目已被打开：直接从该排移除。
     *
     * 被打开的条目理应消失；保留并变暗会被误认为未处理。其余条目重新排位，
     * 该排继续保留，用户仍可继续点击下一个条目。
     */
    fun removeItem(index: Int) {
        if (index < 0 || index >= icons.size) return
        icons.removeAt(index)
        if (index < badges.size) badges.removeAt(index)
        pressedIndex = -1
        invalidate()
    }

    private var pressedIndex = -1
    private var downX = 0f
    private var downY = 0f

    init {
        anchorX = anchor.centerX().toFloat()
        anchorY = anchor.centerY().toFloat()
        mainRadius = maxOf(dp(18f).toFloat(), minOf(anchor.width(), anchor.height()) / 2f)
        mainOpacity = maxOf(0.35f, minOf(1f, opacity))
        pressPaint.setStyle(Paint.Style.FILL)
        pressPaint.setColor(Color.argb(40, 255, 255, 255))
    }

    fun show(): Boolean {
        val manager = windowManager
        if (icons.isEmpty() || manager == null) return false
        try {
            manager.addView(this, params)
            attached = true
        } catch (ignored: Throwable) {
            return false
        }
        animateTo(1f, ENTER_DURATION_MS)
        armIdleCollapse()
        updateInsetAvoidance()
        // 展开时先固定位置，就位后再开始「跳动」。
        if (appearance.animate) handler.postDelayed(bounceRestartAction, ENTER_DURATION_MS)
        return true
    }

    /** 将该行收回气泡堆（被替换时同样走此路径）。 */
    fun dismiss() {
        handler.removeCallbacks(idleCollapseAction)
        if (!attached || collapsing) return
        collapsing = true
        pressedIndex = -1
        stopBounce()
        animator?.cancel()
        val anim = ValueAnimator.ofFloat(progress, 0f)
        animator = anim
        anim.duration = EXIT_DURATION_MS
        anim.interpolator = MATERIAL_ACCELERATE
        anim.addUpdateListener { value ->
            progress = value.animatedValue as Float
            invalidate()
        }
        anim.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                removeImmediately()
            }
        })
        anim.start()
    }

    private fun animateTo(target: Float, duration: Long) {
        animator?.cancel()
        val anim = ValueAnimator.ofFloat(progress, target)
        animator = anim
        anim.duration = duration
        anim.interpolator = if (target > progress) MATERIAL_DECELERATE else MATERIAL_ACCELERATE
        anim.addUpdateListener { value ->
            progress = value.animatedValue as Float
            invalidate()
        }
        anim.start()
    }

    private fun removeImmediately() {
        handler.removeCallbacksAndMessages(null)
        if (!attached) return
        // 先落下 attached 再停动画：cancel 会回调 onAnimationEnd，那里靠它判断不再重排。
        attached = false
        stopBounce()
        try {
            windowManager!!.removeViewImmediate(this)
        } catch (ignored: Throwable) {
        }
        collapsedListener(this)
    }

    /**
     * 键盘（输入法）和导航条所占的高度：展开的一排会被夹在状态栏与它们之间，
     * 键盘弹出时必须整体上移，否则会被输入法挡住。
     */
    private fun updateInsetAvoidance() {
        if (!attached) return
        try {
            val metrics = windowManager!!.currentWindowMetrics
            val insets = metrics.windowInsets
            val ime = insets.getInsets(WindowInsets.Type.ime()).bottom
            val imeVisible = insets.isVisible(WindowInsets.Type.ime()) && ime > dp(48f)
            val navigation = insets.getInsets(WindowInsets.Type.navigationBars()).bottom
            val status = insets.getInsets(WindowInsets.Type.statusBars()).top
            val changed = (if (imeVisible) ime else 0) != imeBottomInset ||
                navigation != navigationBottomInset ||
                status != statusTopInset
            imeBottomInset = if (imeVisible) ime else 0
            navigationBottomInset = navigation
            statusTopInset = status
            if (changed) invalidate()
        } catch (ignored: Throwable) {
        }
        handler.postDelayed(insetPollAction, 120L)
    }

    private fun armIdleCollapse() {
        handler.removeCallbacks(idleCollapseAction)
        handler.postDelayed(idleCollapseAction, IDLE_COLLAPSE_MS)
    }

    protected override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val p = smooth(progress)
        // 这一行接手时，源气泡淡出。
        drawSource(canvas, p)
        for (index in icons.size - 1 downTo 0) {
            drawItem(canvas, index)
        }
    }

    private fun drawSource(canvas: Canvas, p: Float) {
        val alpha = Math.round(255f * mainOpacity * (1f - p))
        if (alpha <= 4) return
        val radius = mainRadius * (1f - 0.16f * p)
        val span = radius + dp(10f)
        val layer = canvas.saveLayerAlpha(
            anchorX - span, anchorY - span, anchorX + span, anchorY + span, alpha,
        )
        glass.drawShell(canvas, anchorX, anchorY, radius)
        glass.drawHighlight(canvas, anchorX, anchorY, radius)
        canvas.restoreToCount(layer)
    }

    private fun drawItem(canvas: Canvas, index: Int) {
        val p = itemProgress(index)
        if (p <= 0.001f) return
        val radius = lerp(mainRadius, bubbleRadius(), p)
        val x = lerp(anchorX, slotX(index), elastic(p))
        val bounce = bounceFrame(index)
        val y = lerp(anchorY, slotY(index), elastic(p)) + (bounce?.translationY ?: 0f)
        val pressed = index == pressedIndex
        val layer = canvas.saveLayerAlpha(
            0f,
            0f,
            width.toFloat(),
            height.toFloat(),
            Math.round(255f * minOf(1f, p * 1.4f)),
        )
        val checkpoint = canvas.save()
        val pressScale = if (pressed) 0.94f else 1f
        canvas.scale(
            pressScale * (bounce?.scaleX ?: 1f),
            pressScale * (bounce?.scaleY ?: 1f),
            x,
            y,
        )

        glass.drawShell(canvas, x, y, radius)
        if (pressed) canvas.drawCircle(x, y, radius, pressPaint)
        val icon: Drawable? = icons[index]
        if (icon != null) {
            BubbleIconRenderer.draw(canvas, icon, x, y, iconRadius(radius), clip)
        }
        glass.drawHighlight(canvas, x, y, radius)
        badges.getOrNull(index)?.let { badge -> drawBadge(canvas, badge, x, y, radius) }
        canvas.restoreToCount(checkpoint)
        canvas.restoreToCount(layer)
    }

    /** 展开条目的半径：跟随「气泡大小」设置。 */
    private fun bubbleRadius(): Float =
        dp(BubbleGeometry.CORE_RADIUS_DP) * appearance.bubbleScale

    /** 图标半径：与主气泡同一比例（20/29），再跟随「图标大小」设置。 */
    private fun iconRadius(radius: Float): Float =
        radius * (BubbleGeometry.ICON_RADIUS_DP / BubbleGeometry.CORE_RADIUS_DP) *
            appearance.iconScale

    /**
     * 该条目在「跳动」周期内的形变；未开启常驻动效或处于两次跳动之间时返回 null。
     *
     * 各条目错开相位，一排气泡才像主气泡那样依次弹动，而非同时跳动。
     */
    private fun bounceFrame(index: Int): BubbleBounce.Frame? {
        if (!appearance.animate || bounceProgress < 0f) return null
        val phase = (bounceProgress + index * BOUNCE_STAGGER) % 1f
        return BubbleBounce.frame(phase, 1f, dp(1f) * appearance.bubbleScale)
    }

    private fun startBounce() {
        if (!appearance.animate || !attached || collapsing) return
        handler.removeCallbacks(bounceRestartAction)
        bounceAnimator.start()
    }

    private fun stopBounce() {
        handler.removeCallbacks(bounceRestartAction)
        bounceAnimator.cancel()
        bounceProgress = -1f
    }

    /**
     * 应用角标：与主气泡（BubbleSurfaceView）使用同一套几何，
     * 圆心落在玻璃圆边缘上，一半露在外面。
     *
     * 展开条目的每个气泡都绘制角标，用户才能辨认条目来源应用。
     */
    private fun drawBadge(canvas: Canvas, badge: Drawable, x: Float, y: Float, radius: Float) {
        val size = dp(BubbleBadgeGeometry.appBadgeSizeDp(appearance.badgeScale)) *
            (radius / dp(BubbleGeometry.CORE_RADIUS_DP))
        if (size <= 0.5f) return
        val length = Math.hypot(
            BubbleGeometry.BADGE_CENTER_X_DP.toDouble(),
            BubbleGeometry.BADGE_CENTER_Y_DP.toDouble(),
        ).toFloat()
        val centerX = x + radius * (BubbleGeometry.BADGE_CENTER_X_DP / length)
        val centerY = y + radius * (BubbleGeometry.BADGE_CENTER_Y_DP / length)
        // 与主气泡一样按原比例放进方块：角标图可能是「应用图标 + 分身角标」的合成图，
        // 直接拉成正方形会把它压变形。
        val intrinsicWidth = badge.intrinsicWidth
        val intrinsicHeight = badge.intrinsicHeight
        if (intrinsicWidth <= 0 || intrinsicHeight <= 0) {
            badge.setBounds(
                Math.round(centerX - size / 2f),
                Math.round(centerY - size / 2f),
                Math.round(centerX + size / 2f),
                Math.round(centerY + size / 2f),
            )
        } else {
            val fit = Math.min(size / intrinsicWidth, size / intrinsicHeight)
            val width = intrinsicWidth * fit
            val height = intrinsicHeight * fit
            badge.setBounds(
                Math.round(centerX - width / 2f),
                Math.round(centerY - height / 2f),
                Math.round(centerX + width / 2f),
                Math.round(centerY + height / 2f),
            )
        }
        badge.alpha = 255
        badge.draw(canvas)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!attached || collapsing) return true
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                pressedIndex = hitIndex(event.x, event.y)
                armIdleCollapse()
                invalidate()
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (Math.abs(event.x - downX) > dp(12f) ||
                    Math.abs(event.y - downY) > dp(12f)
                ) {
                    if (pressedIndex >= 0) {
                        pressedIndex = -1
                        invalidate()
                    }
                }
                armIdleCollapse()
                return true
            }

            MotionEvent.ACTION_UP -> {
                val hit = hitIndex(event.x, event.y)
                val sameTarget = hit >= 0 && hit == pressedIndex
                pressedIndex = -1
                invalidate()
                if (sameTarget) {
                    // 与主气泡一致：点中条目时触发系统点按反馈，强度与开关跟随系统触感设置。
                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    clickListener(hit)
                    // 选中条目不会收起整排：用户仍可继续点击下一条目（收起动画本身会掉帧）。
                    armIdleCollapse()
                    return true
                }
                dismiss()
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                pressedIndex = -1
                invalidate()
                return true
            }

            else -> return true
        }
    }

    private fun hitIndex(x: Float, y: Float): Int {
        if (progress < 0.85f) return -1
        val radius = bubbleRadius() + dp(4f)
        for (index in 0 until icons.size) {
            val dx = x - slotX(index)
            val dy = y - slotY(index)
            if (dx * dx + dy * dy <= radius * radius) return index
        }
        return -1
    }

    /** 错峰的条目进度：该行从源气泡开始逐个展开。 */
    private fun itemProgress(index: Int): Float {
        val delay = minOf(0.42f, 0.05f + index * 0.05f)
        val value = maxOf(0f, minOf(1f, (progress - delay) / (1f - delay)))
        return smooth(value)
    }

    /** 相邻条目的间距：随气泡等比缩放，放大气泡时不会重叠。 */
    private fun gap(): Float = dp(GAP_DP) * appearance.bubbleScale

    /** 每一格的步长（气泡直径 + 间距）。 */
    private fun slotStep(): Float = bubbleRadius() * 2f + gap()

    /** 每行条目数：与平台气泡行一致最多 5 个，窄屏按宽度减少。 */
    private fun perRow(): Int {
        val fit = ((width - dp(20f)) / slotStep()).toInt()
        return maxOf(1, minOf(MAX_PER_ROW, fit))
    }

    /** 一共几行（条目多于一行容量时才换行）。 */
    private fun rowCount(): Int {
        val per = perRow()
        return maxOf(1, (icons.size + per - 1) / per)
    }

    /**
     * 原地展开的横向位置：整行以源气泡横坐标居中；
     * 气泡贴近屏幕边缘时整行平移，保证每个条目完整留在屏幕内。
     */
    private fun slotX(index: Int): Float {
        val per = perRow()
        val row = index / per
        val column = index % per
        val inRow = minOf(per, icons.size - row * per)
        val size = bubbleRadius() * 2f
        val rowWidth = inRow * size + (inRow - 1) * gap()
        var left = anchorX - rowWidth / 2f
        if (width > 0) {
            val margin = dp(10f).toFloat()
            if (left < margin) left = margin
            val maxLeft = width - margin - rowWidth
            if (left > maxLeft) left = maxLeft
        }
        return left + size / 2f + column * slotStep()
    }

    /**
     * 原地展开的纵向位置：整块以源气泡的纵坐标为中心上下居中，
     * 再整体夹进状态栏与导航栏（键盘弹起时是键盘）之间，
     * 贴边气泡才不会把该排挤出屏幕。
     */
    private fun slotY(index: Int): Float {
        val per = perRow()
        val rows = rowCount()
        val row = index / per
        val size = bubbleRadius() * 2f
        val rowGap = dp(ROW_GAP_DP) * appearance.bubbleScale
        val blockHeight = rows * size + (rows - 1) * rowGap
        val screenHeight = if (height > 0) height.toFloat() else fallbackHeight()
        val minTop = statusTopInset.toFloat() + dp(8f)
        val maxBottom =
            screenHeight - maxOf(navigationBottomInset, imeBottomInset) - dp(8f)
        var top = anchorY - blockHeight / 2f
        if (top < minTop) top = minTop
        if (top + blockHeight > maxBottom) top = maxBottom - blockHeight
        return top + size / 2f + row * (size + rowGap)
    }

    private fun fallbackHeight(): Float {
        return try {
            windowManager!!.currentWindowMetrics.bounds.height().toFloat()
        } catch (ignored: Throwable) {
            dp(800f).toFloat()
        }
    }

    private fun elastic(value: Float): Float {
        if (value <= 0f || value >= 1f) return value
        val recoil = 0.07f * Math.sin(Math.PI * value).toFloat() *
            Math.sin(Math.PI * 2.2f * value).toFloat()
        return maxOf(0f, minOf(1f, value + recoil))
    }

    private fun smooth(value: Float): Float {
        val t = maxOf(0f, minOf(1f, value))
        return t * t * (3f - 2f * t)
    }

    private fun lerp(start: Float, end: Float, fraction: Float): Float {
        return start + (end - start) * fraction
    }

    private fun dp(value: Float): Int {
        return Math.round(value * resources.displayMetrics.density)
    }

    companion object {
        /** 同一行相邻两颗的间距。 */
        private const val GAP_DP = 10f

        /** 折行时上下两行的间距。 */
        private const val ROW_GAP_DP = 12f

        private const val MAX_PER_ROW = 5
        private const val ENTER_DURATION_MS = 400L
        private const val EXIT_DURATION_MS = 260L

        /** 一跳的时长与两跳之间的停顿：与主气泡的落地回弹节奏一致。 */
        private const val BOUNCE_DURATION_MS = 1_480L
        private const val BOUNCE_PAUSE_MS = 2_600L

        /** 相邻条目的相位差：一排气泡交替跳动，而非同时弹动。 */
        private const val BOUNCE_STAGGER = 0.06f

        /** 这么久没有操作就把这一行收回气泡堆。 */
        private const val IDLE_COLLAPSE_MS = 4_200L
        private val MATERIAL_DECELERATE =
            PathInterpolator(0.05f, 0.70f, 0.10f, 1.00f)
        private val MATERIAL_ACCELERATE =
            PathInterpolator(0.30f, 0.00f, 0.80f, 0.15f)
    }
}

/**
 * 「落地回弹」的形变曲线。
 *
 * 主气泡与展开后的堆叠行共用同一条曲线：同一进度下的位移、横向/纵向形变完全一致，
 * 展开列表中的每个气泡跳动时才与屏幕上的气泡同步。
 */
internal object BubbleBounce {
    /** 一帧的形变：[translationY] 为像素位移，[scaleX]/[scaleY] 为整体缩放。 */
    data class Frame(val translationY: Float, val scaleX: Float, val scaleY: Float)

    /**
     * @param progress 0–1 的一个回弹周期
     * @param amplitude 1 = 完整幅度，0.68 = 落地后的余震
     * @param pxPerDp 1dp 对应多少像素（已含气泡缩放），位移按它换算
     */
    fun frame(progress: Float, amplitude: Float, pxPerDp: Float): Frame {
        if (progress < RISE_END) {
            val local = smooth(progress / RISE_END)
            return Frame(
                lerp(0f, 0.8f * pxPerDp * amplitude, local),
                lerp(1f, deform(1.035f, amplitude), local),
                lerp(1f, deform(0.965f, amplitude), local),
            )
        }
        if (progress < LIFT_END) {
            val local = smooth((progress - RISE_END) / (LIFT_END - RISE_END))
            return Frame(
                lerp(0.8f * pxPerDp * amplitude, -4f * pxPerDp * amplitude, local),
                lerp(deform(1.035f, amplitude), deform(0.975f, amplitude), local),
                lerp(deform(0.965f, amplitude), deform(1.04f, amplitude), local),
            )
        }
        if (progress < FALL_END) {
            val local = smooth((progress - LIFT_END) / (FALL_END - LIFT_END))
            return Frame(
                lerp(-4f * pxPerDp * amplitude, 2f * pxPerDp * amplitude, local),
                lerp(deform(0.975f, amplitude), deform(1.075f, amplitude), local),
                lerp(deform(1.04f, amplitude), deform(0.92f, amplitude), local),
            )
        }
        if (progress < SETTLE_END) {
            val local = smooth((progress - FALL_END) / (SETTLE_END - FALL_END))
            return Frame(
                lerp(2f * pxPerDp * amplitude, -0.8f * pxPerDp * amplitude, local),
                lerp(deform(1.075f, amplitude), deform(0.99f, amplitude), local),
                lerp(deform(0.92f, amplitude), deform(1.015f, amplitude), local),
            )
        }
        val local = smooth((progress - SETTLE_END) / (1f - SETTLE_END))
        return Frame(
            lerp(-0.8f * pxPerDp * amplitude, 0f, local),
            lerp(deform(0.99f, amplitude), 1f, local),
            lerp(deform(1.015f, amplitude), 1f, local),
        )
    }

    /** 一个回弹周期的五个相位分界：起身、抬起、落下、回弹、静止。 */
    private const val RISE_END = 0.16f
    private const val LIFT_END = 0.46f
    private const val FALL_END = 0.72f
    private const val SETTLE_END = 0.88f

    private fun deform(target: Float, amplitude: Float): Float =
        1f + (target - 1f) * amplitude

    private fun lerp(start: Float, end: Float, progress: Float): Float =
        start + (end - start) * progress

    private fun smooth(progress: Float): Float {
        val value = if (progress < 0f) 0f else if (progress > 1f) 1f else progress
        return value * value * (3f - 2f * value)
    }
}

/**
 * 气泡未读数量徽标（右上角数字圆标）的配色与统一入口。
 *
 * 徽标圆面固定是浅色高光渐变（白 → 浅蓝），所以数字必须始终保持深色。
 * 数字颜色不随系统深色模式切换：切换后深色模式下会成为白字白底，
 * 部分机型上整枚徽标近似透明，数字不可见。
 * 徽标压在气泡边缘、背后可能是任意壁纸，底色不随深色模式变暗；
 * 亮/暗主题统一用浅底深字，既保留当前亮色机型的正常效果，也保证跨主题清晰。
 */
internal object BubbleStackBadgePalette {
    data class Colors(
        val shadow: Int,
        val coreInner: Int,
        val coreOuter: Int,
        val ring: Int,
        val text: Int,
        val textOutline: Int,
    )

    // ARGB 常量直接写出，便于在纯 JVM 单测里校验对比度与不透明度。
    private val STANDARD = Colors(
        shadow = 0x46000000,
        coreInner = 0xF5FFFFFF.toInt(),
        coreOuter = 0xDCD4EBF7.toInt(),
        ring = 0xD7FFFFFF.toInt(),
        text = 0xFF25303A.toInt(),
        textOutline = 0xE1FFFFFF.toInt(),
    )

    /** 亮/暗主题共用同一组配色：浅底深字在任何主题下都清晰。 */
    @Suppress("UNUSED_PARAMETER")
    fun colors(nightMode: Boolean): Colors = STANDARD
}

/**
 * 气泡各类角标的统一几何缩放。
 *
 * 「角标大小」滑条（50–180，100 为原始尺寸）同时驱动：
 * - 未读数量徽标（气泡右上角数字圆标）：半径、阴影、高光、描边、字号与文字描边全部等比缩放；
 * - 应用角标（气泡边缘的应用/分身角标、展开列表里的角标）：边长等比缩放。
 *
 * 两种角标以**同一个基准尺寸**对齐：未读数量徽标圆面的外径 = 应用角标边长 = 16dp × 缩放
 * （半径 8dp × 缩放）。历史版本里未读徽标半径是 12dp（外径 24dp），比 16dp 的应用角标
 * 大一半，用户反馈「两个角标为什么要不一样大小」。现在 50–180% 全程两者同径。
 *
 * 只统一大小，不移动位置：应用角标仍在玻璃圆边缘（[BubbleGeometry.BADGE_CENTER_X_DP] /
 * [BubbleGeometry.BADGE_CENTER_Y_DP]），未读数量徽标仍在右上角（[STACK_CENTER_OFFSET_DP] /
 * [STACK_CENTER_OFFSET_Y_DP]，贴边时水平镜像），两者分开显示、互不重叠；
 * 阴影/高光/描边/字号等装饰仍按原比例随滑条缩放。
 */
internal object BubbleBadgeGeometry {
    const val MIN_PERCENT = BubbleMetrics.MIN_BADGE_SIZE_PERCENT
    const val MAX_PERCENT = BubbleMetrics.MAX_BADGE_SIZE_PERCENT

    /** 两种角标共用的基准外径（dp）：应用角标边长 = 未读徽标圆面直径。 */
    const val BADGE_DIAMETER_DP = BubbleGeometry.BADGE_BASE_DP

    /** 未读数量徽标的原始半径（dp）：外径与 [BADGE_DIAMETER_DP] 对齐，即 16dp / 2。 */
    const val STACK_RADIUS_DP = BADGE_DIAMETER_DP / 2f

    /**
     * 未读数量徽标圆心相对气泡中心的水平/垂直锚点偏移（dp），不随大小缩放。
     *
     * 保持历史位置：右上角（右偏 +22dp、上偏 -22dp，贴边到屏幕左侧时水平镜像），
     * 与玻璃圆边缘 (13.5, 14.5)dp 上的应用角标分开，两者不重叠、也不混为一体。
     * 统一的是「大小」（外径 = 应用角标边长），不是位置。
     */
    const val STACK_CENTER_OFFSET_DP = 22f
    const val STACK_CENTER_OFFSET_Y_DP = -22f

    const val STACK_SHADOW_OFFSET_Y_DP = 1.5f
    const val STACK_SHADOW_EXTRA_RADIUS_DP = 4f
    const val STACK_HIGHLIGHT_OFFSET_X_DP = 3f
    const val STACK_HIGHLIGHT_OFFSET_Y_DP = 4f
    const val STACK_HIGHLIGHT_RADIUS_FACTOR = 1.45f
    const val STACK_RING_INSET_DP = 0.8f
    const val STACK_RING_STROKE_DP = 1f
    const val STACK_TEXT_OUTLINE_STROKE_DP = 1.4f
    const val STACK_TEXT_SINGLE_DIGIT_DP = 10f
    const val STACK_TEXT_DOUBLE_DIGIT_DP = 9f
    const val STACK_TEXT_LONG_DP = 8f

    /**
     * 截断到 3 位小数的「每 1dp 半径」装饰长度：1.5/12 = 0.125、4/12 = 0.333、3/12 = 0.25。
     * 圆面缩到统一半径后，阴影/高光仍按历史比例跟随半径（× 当前半径 × 滑条缩放）。
     */
    private const val STACK_SHADOW_OFFSET_PER_RADIUS = 0.125f
    private const val STACK_SHADOW_EXTRA_PER_RADIUS = 0.333f
    private const val STACK_HIGHLIGHT_OFFSET_PER_RADIUS = 0.25f

    /**
     * 未读数量徽标缩放后的各绘制尺寸（dp）。
     *
     * 除 [highlightRadiusFactor] 外全部随滑条等比缩放；描边/内边距等小尺寸也一起缩放，
     * 避免大角标配细描边或小角标配粗描边。
     */
    data class StackBadgeGeometry(
        val radiusDp: Float,
        val shadowOffsetYDp: Float,
        val shadowExtraRadiusDp: Float,
        val highlightOffsetXDp: Float,
        val highlightOffsetYDp: Float,
        val highlightRadiusFactor: Float,
        val ringInsetDp: Float,
        val ringStrokeDp: Float,
        val textOutlineStrokeDp: Float,
        val textSizeDp: Float,
    )

    fun clampPercent(percent: Int): Int = percent.coerceIn(MIN_PERCENT, MAX_PERCENT)

    /** 滑条百分比 → 缩放系数（0.5–1.8），同时完成范围 clamp。 */
    fun scaleForPercent(percent: Int): Float = clampPercent(percent) / 100f

    /** 已有缩放系数（可能来自旧配置）也被收口到同一范围；NaN 退回原始尺寸。 */
    fun clampScale(scale: Float): Float {
        if (scale.isNaN()) return 1f
        return scale.coerceIn(MIN_PERCENT / 100f, MAX_PERCENT / 100f)
    }

    /** 应用角标边长（dp）：原始 16dp × 缩放。 */
    fun appBadgeSizeDp(scale: Float): Float =
        BADGE_DIAMETER_DP * clampScale(scale)

    /** 未读数量徽标圆面外径（dp）：与 [appBadgeSizeDp] 完全相同口径 —— 两角标同径。 */
    fun stackBadgeDiameterDp(scale: Float): Float = appBadgeSizeDp(scale)

    /** 未读数量徽标字号（dp）：按位数取原始字号后再等比缩放。 */
    fun stackTextSizeDp(labelLength: Int, scale: Float): Float {
        val base = when {
            labelLength >= 3 -> STACK_TEXT_LONG_DP
            labelLength == 2 -> STACK_TEXT_DOUBLE_DIGIT_DP
            else -> STACK_TEXT_SINGLE_DIGIT_DP
        }
        return base * clampScale(scale)
    }

    fun stackBadge(labelLength: Int, scale: Float): StackBadgeGeometry {
        val safeScale = clampScale(scale)
        return StackBadgeGeometry(
            // 圆面半径与应用角标边长同口径：外径 = appBadgeSizeDp(scale)。
            radiusDp = STACK_RADIUS_DP * safeScale,
            shadowOffsetYDp = STACK_RADIUS_DP * STACK_SHADOW_OFFSET_PER_RADIUS * safeScale,
            shadowExtraRadiusDp = STACK_RADIUS_DP * STACK_SHADOW_EXTRA_PER_RADIUS * safeScale,
            highlightOffsetXDp = STACK_RADIUS_DP * STACK_HIGHLIGHT_OFFSET_PER_RADIUS * safeScale,
            highlightOffsetYDp = STACK_RADIUS_DP * STACK_HIGHLIGHT_OFFSET_PER_RADIUS * safeScale,
            highlightRadiusFactor = STACK_HIGHLIGHT_RADIUS_FACTOR,
            ringInsetDp = STACK_RING_INSET_DP * safeScale,
            ringStrokeDp = STACK_RING_STROKE_DP * safeScale,
            textOutlineStrokeDp = STACK_TEXT_OUTLINE_STROKE_DP * safeScale,
            textSizeDp = stackTextSizeDp(labelLength, safeScale),
        )
    }
}

/**
 * 气泡的静态几何基准（dp）。
 *
 * 主气泡、展开列表与角标都按这一套比例绘制：任意尺寸下只按同一半径比例缩放，
 * 展开后的每个气泡才与屏幕上的气泡完全一致。
 */
internal object BubbleGeometry {
    /** 未缩放的设计窗口边长。 */
    const val VIEW_DP = 92f

    /** 玻璃核心半径。 */
    const val CORE_RADIUS_DP = 29f

    /** 通知图标半径（再乘「图标大小」设置）。 */
    const val ICON_RADIUS_DP = 20f

    /** 应用角标边长（再乘「角标大小」设置）。 */
    const val BADGE_BASE_DP = 16f

    /** 角标圆心相对气泡中心的偏移：落在玻璃圆边缘上，一半露在外面。 */
    const val BADGE_CENTER_X_DP = 13.5f
    const val BADGE_CENTER_Y_DP = 14.5f

    /** 气泡窗口圆形触摸区的点按余量。 */
    const val TOUCH_SLOP_DP = 8f

    /** 拖动松手时距离边缘多少 dp 以内自动吸附贴边。 */
    const val DOCK_SNAP_DP = 52f

    /**
     * 气泡窗口边长（像素）。
     *
     * 绘制在 92dp 设计空间里完成，再按气泡缩放统一缩放；窗口必须同步缩放，
     * 气泡圆心才会落在窗口中心。若窗口固定 92dp，缩放小于 100% 时圆心会偏向
     * 左上角，贴边到「窗口一半」就会把气泡藏掉 2/3 而不是一半。
     */
    fun windowSizePx(designSizePx: Int, scale: Float): Int {
        val safeScale = if (scale > 0f) scale else 1f
        return Math.round(designSizePx * safeScale)
    }

    /**
     * 贴边时窗口左上角的 x 坐标：窗口中心正好落在屏幕物理边缘，
     * 因此气泡恰好只露出靠屏幕内侧的一半。
     */
    fun dockWindowX(edge: Int, windowSizePx: Int, screenWidthPx: Int): Int =
        when {
            edge < 0 -> -windowSizePx / 2
            edge > 0 -> screenWidthPx - windowSizePx / 2
            else -> 0
        }

    /**
     * 按气泡中心横坐标选择最近的物理边缘：-1 左，1 右。
     *
     * 自动贴边（到点收起/变暗留置）与手动拖动松手吸附都走这一个方向判定。
     */
    fun nearestDockEdge(centerX: Float, screenWidthPx: Int): Int =
        if (centerX < screenWidthPx / 2f) -1 else 1

    /** 拖动松手时若在边缘吸附范围内则返回对应方向，否则返回 null（保持浮动）。 */
    fun releaseDockEdge(
        centerX: Float,
        screenWidthPx: Int,
        snapDistancePx: Float,
    ): Int? =
        when {
            centerX <= snapDistancePx -> -1
            centerX >= screenWidthPx - snapDistancePx -> 1
            else -> null
        }

    /**
     * 贴边后气泡核心露在屏幕内的宽度占整个核心直径的比例。
     *
     * 窗口中心落在屏幕边缘时该值恒为 0.5（与气泡缩放无关）；用于单测校验
     * 自动贴边与手动贴边最终都只隐藏一半。
     */
    fun dockVisibleFraction(
        edge: Int,
        windowSizePx: Int,
        screenWidthPx: Int,
        coreRadiusPx: Float,
    ): Float {
        if (edge == 0 || coreRadiusPx <= 0f) return 1f
        val windowLeft = dockWindowX(edge, windowSizePx, screenWidthPx).toFloat()
        val centerX = windowLeft + windowSizePx / 2f
        val left = Math.max(0f, centerX - coreRadiusPx)
        val right = Math.min(screenWidthPx.toFloat(), centerX + coreRadiusPx)
        return Math.max(0f, right - left) / (coreRadiusPx * 2f)
    }

    /** 气泡圆形触摸区半径（像素）：可见核心半径加固定 8dp 点按余量。 */
    fun touchRadiusPx(windowSizePx: Float, scale: Float): Float {
        if (windowSizePx <= 0f) return 0f
        val safeScale = scale.coerceIn(0.5f, 1.5f)
        val density = windowSizePx / (VIEW_DP * safeScale)
        return density * (CORE_RADIUS_DP * safeScale + TOUCH_SLOP_DP)
    }
}
