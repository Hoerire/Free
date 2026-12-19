package io.github.hoerire.free.bubble

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import io.github.hoerire.free.logic.BubbleSurfaceCurves
import io.github.hoerire.free.logic.BubbleSurfaceDragLanding
import io.github.hoerire.free.logic.BubbleSurfaceGeometry
import io.github.hoerire.free.logic.BubbleSurfaceGestureRules
import io.github.hoerire.free.logic.BubbleSurfaceLandingFrame
import io.github.hoerire.free.logic.BubbleSurfacePermits
import io.github.hoerire.free.logic.BubbleSurfaceSwipe
import io.github.hoerire.free.logic.BubbleSurfaceWindowRange
import io.github.hoerire.free.log.ModuleLog

/** 承载在通屏浮层里的通知气泡，落地动画柔和。 */
@SuppressLint("ViewConstructor")
internal class BubbleSurfaceView(
    context: Context,
    private val visual: BubbleVisualConfig,
) : View(context) {

    private val windowManager: WindowManager? = context.getSystemService(WindowManager::class.java)
    /** 玻璃壳体：与展开列表共用同一份绘制实现。 */
    private val glass = BubbleGlass(context)
    private val params: WindowManager.LayoutParams
    private val mainHandler = Handler(Looper.getMainLooper())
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
    private var mainAnimationContinuous: Boolean
    private val darkMode: Boolean

    private var notificationIcon: Drawable? = null

    /** 气泡内通知图标的半径缩放（1.0 对应 20dp）。 */
    private var iconScale = 1f

    /** 角标缩放（1.0 对应 16dp；应用角标边长与未读数量徽标外径共用这一缩放）。 */
    private var badgeSizeScale = 1f
    private var clickAction: (() -> Unit)? = null
    private var dismissingAction: (() -> Unit)? = null
    private var dismissedAction: (() -> Unit)? = null
    private var dragStartedAction: (() -> Unit)? = null
    private var bottomDismissAction: (() -> Unit)? = null
    private var configurationChangedAction: (() -> Unit)? = null
    private var layoutChangedAction: (() -> Unit)? = null
    private var longPressCallback: (() -> Unit)? = null
    private var expandGestureAction: (() -> Unit)? = null
    private var longPressHandled = false
    private var dismissValidator: (() -> Boolean)? = null
    private var positionListener: PositionListener? = null
    private var swipeListener: SwipeListener? = null
    private var landingAnimator: ValueAnimator? = null
    private var breathingAnimator: ValueAnimator? = null
    private var burstAnimator: ValueAnimator? = null
    private var dockAnimator: ValueAnimator? = null
    private var dockBreathAnimator: ValueAnimator? = null
    private var imeAnimator: ValueAnimator? = null
    private var imeTargetY = Int.MIN_VALUE
    private var badgeAnimator: ValueAnimator? = null
    private var iconAnimator: ValueAnimator? = null
    private var attached = false
    private var dismissing = false
    private var bursting = false
    private var shownError: Throwable? = null
    private var viewSize = 0

    /** 气泡整体缩放（60–140%）；所有几何都在设计空间绘制后统一缩放。 */
    private var bubbleScale = 0f

    /** 未缩放的 92dp 设计窗口；绘制始终在这个坐标系里进行。 */
    private val designSize: Int
    private val touchSlop: Int
    private var screenWidth = 0
    /** 最近一次浮动位置；贴边是临时状态，弹回时用它。 */
    private var floatingX = 0
    private var floatingY = 0
    private var visibleLeft = 0
    private var visibleRight = 0
    private var safeTop = 0
    private var safeBottom = 0
    /** 位置/停靠/变暗/拖动统一状态机；旧的 dockedEdge / timeoutDimmed / dragging 均为派生只读视图。 */
    private var dockState = BubbleDockState()
    private val dockedEdge: Int get() = dockState.edge
    private val timeoutDimmed: Boolean get() = dockState.dimmed
    private val dragging: Boolean get() = dockState.dragging

    /** 为 false 时气泡永不吸附屏幕边缘（即时建议的临时气泡 / 只通知）。 */
    private var dockingAllowed = true
    private var timeoutSeconds = 0
    /** 内容卡展开/滚动期间挂起气泡自身的停留计时。 */
    private var timeoutSuspended = false
    private var dimOnTimeout = false
    private var dismissOnTimeout = false
    /**
     * 只通知：整个气泡不接收触摸。
     *
     * 做法是把窗口标成 FLAG_NOT_TOUCHABLE —— 命中测试在 WMS 侧跳过该窗口，
     * 点按与拖动落到下层应用，气泡本体收不到任何 onTouchEvent。
     * 因此不能通过拦截触摸事件实现「忽略点击」，那样下层应用仍拿不到该手势。
     */
    private var noticeOnly = false
    private var landingSuppressed = false
    private var landscape = false
    private var pointerDown = false
    /** 本次拖动开始的时刻：抬手时用于区分「快速甩动」与「正常拖动」。 */
    private var dragStartedAt = 0L

    /** 拖动期间的速度采样：只用来判断「快速下甩收起」，不参与位置计算。 */
    private var velocityTracker: VelocityTracker? = null
    private var lastVelocityY = 0f
    private var downRawX = 0f
    private var downRawY = 0f
    private var burstProgress = 0f
    private var landingFrameProgress = -1f
    private var badgeScale = 1f
    private var iconTransition = 1f
    private var stackedCount = 0
    private var appBadgeIcon: Drawable? = null
    private var appBadgeScale = 0f
    private var appBadgeAnimator: ValueAnimator? = null
    private var imeAvoiding = false
    private var imeRestoreY = 0
    private var outgoingIcon: Drawable? = null
    private var incomingIcon: Drawable? = null

    private var downWindowX = 0
    private var downWindowY = 0

    private val timeoutAction = Runnable { handleTimeout() }
    private val longPressAction = Runnable { handleLongPress() }
    private val repeatLandingAction = Runnable { startLandingAnimation() }
    private val imeAvoidanceAction = Runnable { updateImeAvoidance() }

    init {
        mainAnimationContinuous = visual.continuousMotion()
        darkMode = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

        iconScale = clampIconPercent(visual.iconSizePercent()) / 100f
        badgeSizeScale = BubbleBadgeGeometry.scaleForPercent(visual.badgeSizePercent())
        bubbleScale = clampBubblePercent(visual.bubbleSizePercent()) / 100f
        designSize = dp(BubbleGeometry.VIEW_DP)
        viewSize = BubbleGeometry.windowSizePx(designSize, bubbleScale)
        isClickable = true
        isFocusable = false
        contentDescription = "打开通知小窗"
        setLayerType(View.LAYER_TYPE_HARDWARE, null)

        touchSlop = ViewConfiguration.get(context).scaledTouchSlop
        params = WindowManager.LayoutParams(
            viewSize,
            viewSize,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT,
        )
        params.gravity = Gravity.TOP or Gravity.LEFT
        params.setFitInsetsTypes(0)
        params.layoutInDisplayCutoutMode =
            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        // 标题带气泡缩放：system_server 的触摸区钩子据此把窗口裁剪成可见圆形。
        params.setTitle("Bubble notification#" + bubbleScale)
        resolvePosition(visual)

        val badgeColors = BubbleStackBadgePalette.colors(darkMode)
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
        appBadgePaint.color = if (darkMode) {
            Color.argb(235, 12, 20, 27)
        } else {
            Color.argb(220, 34, 48, 60)
        }
        appBadgeRingPaint.style = Paint.Style.STROKE
        appBadgeRingPaint.strokeWidth = dp(0.85f).toFloat()
        appBadgeRingPaint.color = if (darkMode) {
            Color.argb(230, 18, 24, 30)
        } else {
            Color.argb(235, 255, 255, 255)
        }
    }

    fun setIcon(icon: Drawable?) {
        iconAnimator?.cancel()
        outgoingIcon = null
        incomingIcon = null
        iconTransition = 1f
        notificationIcon = icon
        invalidate()
    }

    private fun clampIconPercent(percent: Int): Int = Math.max(
        BubbleMetrics.MIN_ICON_SIZE_PERCENT,
        Math.min(BubbleMetrics.MAX_ICON_SIZE_PERCENT, percent),
    )

    private fun clampBubblePercent(percent: Int): Int = Math.max(
        BubbleMetrics.MIN_BUBBLE_SIZE_PERCENT,
        Math.min(BubbleMetrics.MAX_BUBBLE_SIZE_PERCENT, percent),
    )

    fun setIconAnimated(nextIcon: Drawable?) {
        if (nextIcon == null) return
        if (notificationIcon == null || !attached) {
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
            invalidate()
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
                invalidate()
            }
        })
        iconAnimator = animator
        animator.start()
    }

    fun setAppBadge(nextIcon: Drawable?) {
        appBadgeAnimator?.cancel()
        appBadgeIcon = nextIcon
        // 已有角标时直接满尺寸显示（不重播缩放动画）；首次出现/移除才做过渡。
        if (nextIcon != null && appBadgeScale > 0.999f) {
            appBadgeScale = 1f
            invalidate()
            return
        }
        val start = appBadgeScale
        val animator = ValueAnimator.ofFloat(start, if (nextIcon == null) 0f else 1f)
        animator.duration = 220L
        animator.interpolator = DecelerateInterpolator(1.5f)
        animator.addUpdateListener { a ->
            appBadgeScale = a.animatedValue as Float
            invalidate()
        }
        appBadgeAnimator = animator
        animator.start()
    }

    /** 内容卡被吸收时的轻微回缩反馈。 */
    fun playPreviewAbsorb() {
        if (!attached || dismissing || bursting) return
        animate().cancel()
        restoreVisibleAlpha()
        animate().scaleX(0.92f).scaleY(1.07f).setDuration(130L)
            .withEndAction {
                animate().scaleX(1f).scaleY(1f)
                    .setDuration(190L).start()
            }.start()
    }

    private fun restoreVisibleAlpha() {
        if (!timeoutDimmed) {
            alpha = BubbleSurfaceCurves.restingAlpha(dockedEdge != 0)
        }
    }

    fun setStackCount(count: Int) {
        stackedCount = Math.max(0, count)
        invalidate()
    }

    /**
     * 设置实时变化时同步外观：大小、图标大小与装饰动效。
     *
     * 滑条改动必须立即作用于当前气泡，不能等下一气泡才生效。
     * 大小变化必须连窗口一起改：绘制坐标系是固定的 designSize，缩放只体现在窗口边长上。
     */
    fun applyAppearance(bubblePercent: Int, iconPercent: Int, continuousMotion: Boolean) {
        val nextIcon = clampIconPercent(iconPercent) / 100f
        if (nextIcon != iconScale) {
            iconScale = nextIcon
            invalidate()
        }
        if (mainAnimationContinuous != continuousMotion) {
            mainAnimationContinuous = continuousMotion
            // 关掉常驻动效时把已经在跑的呼吸/色散收回去，避免停在半透明中间态。
            if (!continuousMotion) {
                stopBreathingAnimation()
                stopDockBreathing()
                restoreVisibleAlpha()
            } else if (attached && !dismissing) {
                if (dockedEdge != 0) startDockBreathing() else if (!timeoutDimmed) startBreathingAnimation()
            }
        }
        val nextScale = clampBubblePercent(bubblePercent) / 100f
        if (nextScale == bubbleScale) return
        val previousSize = viewSize
        bubbleScale = nextScale
        viewSize = BubbleGeometry.windowSizePx(designSize, bubbleScale)
        val delta = BubbleSurfaceGeometry.centeredResizeOffset(previousSize, viewSize)
        // 以中心为锚缩放：位置不动会使气泡视觉上向右下角扩张。
        params.x += delta
        params.y += delta
        params.width = viewSize
        params.height = viewSize
        params.setTitle("Bubble notification#" + bubbleScale)
        if (attached && !dismissing) {
            try {
                windowManager!!.updateViewLayout(this, params)
            } catch (error: Throwable) {
                ModuleLog.warn("BUBBLE_RESIZE_FAILED", error)
            }
        }
        requestLayout()
        invalidate()
    }

    /** 设置实时变化时同步「角标大小」，未读数量徽标与应用角标立即重绘。 */
    fun applyBadgeSizePercent(percent: Int) {
        val next = BubbleBadgeGeometry.scaleForPercent(percent)
        if (next == badgeSizeScale) return
        badgeSizeScale = next
        invalidate()
    }

    fun setStackExpanded(expanded: Boolean) {
        badgeAnimator?.cancel()
        val start = badgeScale
        val animator = ValueAnimator.ofFloat(0f, 1f)
        animator.duration = if (expanded) 190L else 240L
        animator.addUpdateListener { a ->
            val progress = a.animatedValue as Float
            badgeScale = BubbleSurfaceCurves.stackBadgeScale(start, expanded, progress)
            invalidate()
        }
        badgeAnimator = animator
        animator.start()
        // 展开的扇环占满屏幕，源气泡在此期间冻结：不做落地回弹、
        // 不做环绕装饰，也不自动收起。
        if (expanded) {
            stopLandingAnimation()
            mainHandler.removeCallbacks(timeoutAction)
            return
        }
        mainHandler.removeCallbacks(timeoutAction)
        if (BubbleSurfacePermits.isFloatingActive(attached, dismissing, dockedEdge != 0)) {
            if (!landingSuppressed) mainHandler.postDelayed(repeatLandingAction, 700L)
            if (BubbleSurfacePermits.hasPendingTimeout(timeoutSuspended, timeoutSeconds)) {
                mainHandler.postDelayed(timeoutAction, timeoutSeconds * 1000L)
            }
        }
    }

    fun setOnExpandGestureAction(action: (() -> Unit)?) {
        expandGestureAction = action
    }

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

    fun setOnPositionChangedListener(listener: PositionListener?) {
        positionListener = listener
    }

    fun setOnDragStartedAction(action: (() -> Unit)?) {
        dragStartedAction = action
    }

    fun setOnBottomDismissAction(action: (() -> Unit)?) {
        bottomDismissAction = action
    }

    fun setOnConfigurationChangedAction(action: (() -> Unit)?) {
        configurationChangedAction = action
    }

    fun setOnLayoutChangedAction(action: (() -> Unit)?) {
        layoutChangedAction = action
    }

    fun setOnLongPressAction(action: (() -> Unit)?) {
        longPressCallback = action
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // 旋转会改变窗口尺寸与系统栏内边距：按新方向重新解析落点，
        // 不要沿用旧边界。
        if (!attached || windowManager == null || dismissing) return
        val previousDock = dockedEdge
        mainHandler.postDelayed({
            if (!attached || dismissing) return@postDelayed
            try {
                resolvePosition(visual)
                                // 贴边是物理边缘的选择，方向切换时带给当前气泡；
                // 但不要在 SystemUI 的配置回调里写远端偏好——
                // 部分 ROM 上这会直接重启 SystemUI。
                if (previousDock != 0) {
                    dockState = dockState.withEdge(previousDock)
                    params.x = BubbleGeometry.dockWindowX(dockedEdge, viewSize, screenWidth)
                }
                updateWindowLayout()
                if (dockedEdge != 0) startDockBreathing()
                configurationChangedAction?.invoke()
            } catch (ignored: Throwable) {
                // SystemUI 重建显示上下文时，WindowMetrics 会短暂非法。
                // 此时保持现有窗口不动。
            }
        }, 80L)
    }

    fun setAutoDismissValidator(validator: (() -> Boolean)?) {
        dismissValidator = validator
    }

    fun setOnSwipeListener(listener: SwipeListener?) {
        swipeListener = listener
    }

    fun getWindowBounds(): Rect {
        val logicalY = if (imeAvoiding) imeRestoreY else params.y
        return Rect(params.x, logicalY, params.x + viewSize, logicalY + viewSize)
    }

    /** 可见主体气泡的边界（不含浮层的透明内边距）。 */
    fun getCoreBounds(): Rect {
        val radius = Math.round(dp(BubbleGeometry.CORE_RADIUS_DP) * bubbleScale)
        val centerX = params.x + viewSize / 2
        val centerY = params.y + viewSize / 2
        return Rect(centerX - radius, centerY - radius, centerX + radius, centerY + radius)
    }

    /** 玻璃圆在屏幕坐标系里的边界，而不是请求的窗口原点。 */
    fun previewAnchorBounds(): Rect {
        if (!isLaidOut || !isAttachedToWindow) return getCoreBounds()
        val location = IntArray(2)
        getLocationOnScreen(location)
        val radius = dp(BubbleGeometry.CORE_RADIUS_DP) * bubbleScale
        val center = designSize * bubbleScale / 2f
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

    fun applyRuntimePosition(x: Int, y: Int, edge: Int) {
        params.x = x
        params.y = y
        dockState = dockState.shown(edge)
        if (dockedEdge == 0) {
            floatingX = x
            floatingY = y
        }
    }

    /** 在浮层挂出之前应用已保存的落点。 */
    fun applyPersistedPosition(xPercent: Int, yPercent: Int, edge: Int) {
        val horizontalRange = BubbleSurfaceGeometry.rangeLength(visibleLeft, visibleRight)
        val verticalRange = BubbleSurfaceGeometry.rangeLength(safeTop, safeBottom)
        dockState = dockState.shown(edge)
        params.x = BubbleSurfaceGeometry.clampedPercentOrigin(visibleLeft, horizontalRange, xPercent)
        params.y = BubbleSurfaceGeometry.clampedPercentOrigin(safeTop, verticalRange, yPercent)
        if (dockedEdge != 0) {
            params.x = BubbleGeometry.dockWindowX(dockedEdge, viewSize, screenWidth)
        }
        if (dockedEdge == 0) {
            floatingX = params.x
            floatingY = params.y
        }
    }

    /** 按当前窗口尺寸重算可拖动范围，不移动气泡。 */
    private fun refreshSafeBounds() {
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
            windowSize = viewSize,
            density = resources.displayMetrics.density,
        )
        screenWidth = bounds.width()
        visibleLeft = range.visibleLeft
        visibleRight = range.visibleRight
        safeTop = range.safeTop
        safeBottom = range.safeBottom
    }

    fun show(
        timeoutSeconds: Int,
        dimOnTimeout: Boolean,
        dismissOnTimeout: Boolean,
        noticeOnly: Boolean = false,
    ): Boolean {
        val wm = windowManager
        if (attached || wm == null) return false
        this.noticeOnly = noticeOnly
        applyNoticeOnlyFlag()
        try {
            wm.addView(this, params)
            attached = true
            mainHandler.post(imeAvoidanceAction)
        } catch (error: Throwable) {
            shownError = error
            return false
        }

        this.timeoutSeconds = timeoutSeconds
        this.dimOnTimeout = dimOnTimeout
        this.dismissOnTimeout = dismissOnTimeout
        dockState = dockState.undim().stopDrag()
        alpha = 0f
        scaleX = 1f
        scaleY = 1f
        translationY = 0f
        animate()
            .alpha(BubbleSurfaceCurves.restingAlpha(dockedEdge != 0))
            .setDuration(180L)
            .start()
        if (dockedEdge != 0) mainHandler.postDelayed({ startDockBreathing() }, 190L)
        if (dockedEdge == 0 && !landingSuppressed) {
            startBreathingAnimation()
        }
        if (dockedEdge == 0 && BubbleSurfacePermits.hasPendingTimeout(timeoutSuspended, timeoutSeconds)) {
            mainHandler.postDelayed(timeoutAction, timeoutSeconds * 1000L)
        }
        return true
    }

    fun getShowError(): Throwable? = shownError

    /** 内容卡展示期间暂停气泡停留计时，避免滚动到一半被到点收起。 */
    fun suspendTimeout() {
        timeoutSuspended = true
        mainHandler.removeCallbacks(timeoutAction)
    }

    /** 内容卡滚完或提前收回后恢复计时；只恢复一次，重复调用不会延长时长。 */
    fun resumeTimeout() {
        if (!timeoutSuspended) return
        timeoutSuspended = false
        mainHandler.removeCallbacks(timeoutAction)
        if (attached && !dismissing && dockedEdge == 0 && timeoutSeconds > 0) {
            mainHandler.postDelayed(timeoutAction, timeoutSeconds * 1000L)
        }
    }

    fun updateTimeout(
        seconds: Int,
        dimOnTimeout: Boolean,
        dismissOnTimeout: Boolean = false,
        noticeOnly: Boolean = false,
    ) {
        timeoutSeconds = Math.max(0, seconds)
        this.dimOnTimeout = dimOnTimeout
        this.dismissOnTimeout = dismissOnTimeout
        dockState = dockState.undim()
        if (this.noticeOnly != noticeOnly) {
            // 开关实时生效：切换时直接改窗口标志，不重建气泡。
            this.noticeOnly = noticeOnly
            applyNoticeOnlyFlag()
        }
        if (noticeOnly && dockedEdge != 0) {
            // 贴边气泡不计时，而只通知模式下既无法点击也无法拖动：先弹回浮动位置再计时。
            popOut()
        }
        mainHandler.removeCallbacks(timeoutAction)
        // 恢复常态透明度（贴边与浮动都适用）：息屏期间入场动画可能没跑完，
        // 否则点亮后气泡会停在不可见状态。
        if (attached && !dismissing && !bursting) {
            animate().alpha(BubbleSurfaceCurves.restingAlpha(dockedEdge != 0)).setDuration(160L).start()
        }
        if (BubbleSurfacePermits.mayArmTimeout(
                attached, dismissing, dockedEdge != 0, timeoutSuspended, timeoutSeconds,
            )
        ) {
            mainHandler.postDelayed(timeoutAction, timeoutSeconds * 1000L)
        }
        if (BubbleSurfacePermits.isFloatingActive(attached, dismissing, dockedEdge != 0) && !timeoutDimmed) {
            startBreathingAnimation()
        }
    }

    fun setLandingAnimationSuppressed(suppressed: Boolean) {
        landingSuppressed = suppressed
        if (suppressed) {
            animate().cancel()
            stopBreathingAnimation()
            stopLandingAnimation()
            stopDockBreathing()
            restoreVisibleAlpha()
        } else if (attached && !dismissing && dockedEdge != 0) {
            startDockBreathing()
        } else if (attached && !dismissing && !timeoutDimmed) {
            startBreathingAnimation()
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
        bursting = true
        pointerDown = false
        mainHandler.removeCallbacks(timeoutAction)
        mainHandler.removeCallbacks(longPressAction)
        mainHandler.removeCallbacks(imeAvoidanceAction)
        stopBreathingAnimation()
        stopLandingAnimation()
        animate().cancel()
        burstProgress = 0f
        val animator = ValueAnimator.ofFloat(0f, 1f)
        animator.duration = 430L
        animator.addUpdateListener { a ->
            burstProgress = a.animatedValue as Float
            invalidate()
        }
        animator.addListener(object : AnimatorListenerAdapter() {
            private var canceled = false

            override fun onAnimationCancel(animation: Animator) {
                canceled = true
            }

            override fun onAnimationEnd(animation: Animator) {
                burstAnimator = null
                if (canceled) return
                removeImmediately()
                completion?.invoke()
            }
        })
        burstAnimator = animator
        animator.start()
    }

    private fun dismiss(reason: String) {
        if (!attached || dismissing || bursting) return
        ModuleLog.debug("BubbleNotify") { "气泡收起：$reason；超时=$timeoutSeconds" }
        dismissing = true
        dismissingAction?.invoke()
        mainHandler.removeCallbacks(timeoutAction)
        mainHandler.removeCallbacks(longPressAction)
        mainHandler.removeCallbacks(imeAvoidanceAction)
        stopBreathingAnimation()
        stopLandingAnimation()
        burstAnimator?.cancel()
        burstAnimator = null
        animate().cancel()
        animate()
            .alpha(0f)
            .scaleX(0.78f)
            .scaleY(0.78f)
            .translationY(dp(12f) * bubbleScale)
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
        mainHandler.removeCallbacks(longPressAction)
        mainHandler.removeCallbacks(imeAvoidanceAction)
        pointerDown = false
        stopBreathingAnimation()
        stopLandingAnimation()
        burstAnimator?.cancel()
        burstAnimator = null
        releaseVelocityTracker()
        animate().cancel()
        if (attached) {
            try {
                windowManager!!.removeViewImmediate(this)
            } catch (ignored: Throwable) {
            }
            attached = false
        }
        val callback = dismissedAction
        dismissedAction = null
        callback?.invoke()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (bursting) return true
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                restoreFromTimeoutDim()
                pointerDown = true
                dockState = dockState.stopDrag()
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
                        longPressHandled, dragging, distanceX, distanceY, resources.displayMetrics.density,
                    )
                ) {
                    // 长按后上滑：展开排队的气泡，而不是拖动该条目。
                    // 其它方向仍按拖动处理。
                    longPressHandled = false
                    pointerDown = false
                    mainHandler.removeCallbacks(longPressAction)
                    val expand = expandGestureAction
                    performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    expand?.invoke()
                    return true
                }
                if (!dragging &&
                    BubbleSurfaceGestureRules.isDragStart(distanceX, distanceY, touchSlop)
                ) {
                    // 移动超过触摸阈值即开始拖动：气泡遮挡内容时可立即移动，
                    // 不再要求先长按。长按仍是「展开排队」的入口（见 ACTION_UP）。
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
                    performClick()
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

    override fun performClick(): Boolean {
        super.performClick()
        // 点按反馈交给系统：`VIRTUAL_KEY` 的强度与开关都由系统的触感设置决定，
        // 用户关了「点按震动」这里就不会响，模块不另外加开关。
        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        val action = clickAction
        if (action != null && !dismissing) action.invoke()
        return true
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        // 全部在固定的 92dp 设计空间里布局、最后统一缩放一次，
        // 这样玻璃核心、通知图标、应用角标与装饰在任何气泡尺寸下都保持等比。
        // 窗口本身是 viewSize = designSize * bubbleScale。
        val cx = designSize / 2f
        val cy = designSize / 2f
        val mainAlpha = if (bursting) BubbleSurfaceCurves.burstAlpha(burstProgress) else 1f
        val mainScale = if (bursting) BubbleSurfaceCurves.burstScale(burstProgress) else 1f
        val outer = canvas.save()
        canvas.scale(bubbleScale, bubbleScale)
        val layer = canvas.saveLayerAlpha(
            0f, 0f, designSize.toFloat(), designSize.toFloat(),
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
        // 未读数量徽标保持原右上角位置（与应用角标分开、不重叠；贴边到左侧时水平镜像）；
        // 只把圆面外径统一到与应用角标边长同尺寸（16dp × 缩放）。
        val x = stackBadgeCenterX()
        val y = cy + dp(BubbleBadgeGeometry.STACK_CENTER_OFFSET_Y_DP)
        val label = if (stackedCount > 99) "99+" else stackedCount.toString()
        val metrics = BubbleBadgeGeometry.stackBadge(label.length, badgeSizeScale)
        val radius = dp(metrics.radiusDp).toFloat()
        val shadowOffsetY = dp(metrics.shadowOffsetYDp)
        val shadowRadius = radius + dp(metrics.shadowExtraRadiusDp)
        val checkpoint = canvas.save()
        canvas.scale(badgeScale, badgeScale, x, y)
        val badgeColors = BubbleStackBadgePalette.colors(darkMode)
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
        // 角标的圆心正好落在气泡边缘上，而不是浮在玻璃里。
        // 对角线偏移沿用历史上的取值并做归一化，
        // 使任何角标尺寸下都有一半露在圆外。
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

    private fun stackBadgeCenterX(): Float =
        // 设计空间坐标；整个画布在 onDraw 里按 bubbleScale 缩放。
        BubbleSurfaceGeometry.mirroredOffset(
            designSize / 2f,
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
        val fragmentProgress = BubbleSurfaceCurves.burstFragmentProgress(burstProgress)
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

    /**
     * 原地呼吸：持续播放动效的替代实现。
     *
     * 不再改变窗口位置或 translationY，只做 ±2% 的整体缩放，并驱动
     * landingFrameProgress 使背后小气泡/残影保持律动；既保持「持续」动效，
     * 又不会出现自上方掉落或上下位移的观感。
     */
    private fun startBreathingAnimation() {
        if (!BubbleSurfacePermits.mayBreathe(
                mainAnimationContinuous, attached, dismissing, landingSuppressed,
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
            scaleX = scale
            scaleY = scale
            invalidate()
        }
        breathingAnimator = animator
        animator.start()
    }

    private fun stopBreathingAnimation() {
        breathingAnimator?.cancel()
        breathingAnimator = null
        landingFrameProgress = -1f
        if (!dismissing && !bursting) {
            scaleX = 1f
            scaleY = 1f
        }
    }

    private fun startLandingAnimation() {
        // 落地回弹循环已由「原地呼吸」取代；布局刷新时仍可能调度到这里，直接忽略。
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
            invalidate()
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
                scaleX = 1f
                scaleY = 1f
                translationY = 0f
                if (!canceled && BubbleSurfacePermits.mayRepeatLanding(
                        mainAnimationContinuous, attached, dismissing, landingSuppressed,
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

    private fun applyBounceFrame(progress: Float, amplitude: Float) {
        val frame = BubbleBounce.frame(progress, amplitude, dp(1f) * bubbleScale)
        translationY = frame.translationY
        scaleX = frame.scaleX
        scaleY = frame.scaleY
    }

    private fun applyRestFrame() {
        translationY = 0f
        scaleX = 1f
        scaleY = 1f
    }

    private fun stopLandingAnimation() {
        breathingAnimator?.cancel()
        breathingAnimator = null
        mainHandler.removeCallbacks(repeatLandingAction)
        landingAnimator?.cancel()
        landingAnimator = null
        landingFrameProgress = -1f
        scaleX = 1f
        scaleY = 1f
        translationY = 0f
    }

    /** 到点收边：按气泡中心离哪侧更近，走贴边动画（与拖动松手共用方向与停靠公式）。 */
    private fun collapseToEdge(dimAfterDock: Boolean = false) {
        if (!attached || dismissing) return
        val centerX = params.x + viewSize / 2f
        animateToDock(BubbleGeometry.nearestDockEdge(centerX, screenWidth), dimAfterDock)
    }

    /** 原地变暗留置：只用于不可贴边时的兜底。 */
    private fun startTimeoutDim() {
        dockState = dockState.copy(dimmed = true)
        stopBreathingAnimation()
        stopLandingAnimation()
        stopDockBreathing()
        animate().cancel()
        animate().alpha(BubbleSurfaceCurves.TIMEOUT_DIM_ALPHA).setDuration(360L)
            .setInterpolator(DecelerateInterpolator()).start()
    }

    private fun handleTimeout() {
        if (!attached || dismissing || timeoutSuspended) return
        val validator = dismissValidator
        if (validator != null) {
            try {
                if (!validator()) {
                    timeoutSeconds = 0
                    ModuleLog.debug("BubbleNotify") { "忽略到点检查：自动收起已关闭" }
                    return
                }
            } catch (error: Throwable) {
                ModuleLog.warn("BUBBLE_TIMEOUT_POLICY_FAILED", error)
                return
            }
        }
        if (timeoutSeconds <= 0) {
            ModuleLog.debug("BubbleNotify") { "忽略过期的到点检查：自动收起已关闭" }
            return
        }
        val steps =
            BubbleTimeoutPolicy.steps(
                dismissOnTimeout = dismissOnTimeout,
                noticeOnly = noticeOnly,
                dimOnTimeout = dimOnTimeout,
                dockingAllowed = dockingAllowed,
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
                collapseToEdge(dimAfterDock = steps.getOrNull(1) == BubbleTimeoutStep.Dim)
                return
            }
            BubbleTimeoutStep.Dim -> {
                startTimeoutDim()
                return
            }
            null -> return
        }
    }

    private fun restoreFromTimeoutDim() {
        if (!timeoutDimmed || dockedEdge != 0) return
        dockState = dockState.undim()
        animate().cancel()
        animate().alpha(1f).setDuration(150L).start()
        if (BubbleSurfacePermits.hasPendingTimeout(timeoutSuspended, timeoutSeconds)) {
            mainHandler.removeCallbacks(timeoutAction)
            mainHandler.postDelayed(timeoutAction, timeoutSeconds * 1000L)
        }
    }

    private fun beginDrag() {
        if (!pointerDown || dismissing || !attached) return
        // 拖动从任意状态进入统一的 Dragging：清掉贴边与变暗，后续按浮动位置收尾。
        dockState = dockState.startDrag()
        dragStartedAt = SystemClock.uptimeMillis()
        // 拖动不再需要长按：指针一移动就进入拖动，抬手时不再追补「展开」动作。
        longPressHandled = false
        mainHandler.removeCallbacks(timeoutAction)
        stopBreathingAnimation()
        stopLandingAnimation()
        stopDockBreathing()
        alpha = 1f
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        dragStartedAction?.invoke()
        animate().cancel()
        animate().scaleX(1.08f).scaleY(1.08f).setDuration(140L).start()
    }

    private fun handleLongPress() {
        if (!pointerDown || dismissing || !attached) return
        val callback = longPressCallback
        if (callback != null) {
            longPressHandled = true
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            return
        }
        beginDrag()
    }

    private fun updateDrag(distanceX: Float, distanceY: Float) {
        params.x = BubbleSurfaceGeometry.dragX(downWindowX, distanceX, viewSize, screenWidth)
        params.y = BubbleSurfaceGeometry.dragY(downWindowY, distanceY, safeTop, safeBottom)
        try {
            windowManager!!.updateViewLayout(this, params)
        } catch (ignored: Throwable) {
        }
    }

    /**
     * 结束拖动。
     *
     * 只有快速纵向甩动（时长、距离和方向都满足阈值）才会恢复拖动前的位置并执行
     * 上甩展开或下甩收起。普通拖动——包括慢速下拉——一律按落点收尾，不再误关气泡。
     */
    private fun finishDrag(rawX: Float? = null, rawY: Float? = null) {
        dockState = dockState.stopDrag()
        val elapsed = SystemClock.uptimeMillis() - dragStartedAt
        if (rawX != null && rawY != null) {
            val distanceX = rawX - downRawX
            val distanceY = rawY - downRawY
            if (BubbleSurfaceGestureRules.isReleaseSwipe(
                    elapsed, distanceX, distanceY, lastVelocityY, resources.displayMetrics.density,
                )
            ) {
                params.x = downWindowX
                params.y = downWindowY
                updateWindowLayout()
                dispatchSwipe(distanceX, distanceY)
                return
            }
        }
        params.y = BubbleSurfaceGeometry.clampToInt(params.y, safeTop, safeBottom)
        val centerX = params.x + viewSize / 2f
        val snapDistance = dp(BubbleGeometry.DOCK_SNAP_DP).toFloat()
        val releaseEdge =
            BubbleGeometry.releaseDockEdge(centerX, screenWidth, snapDistance)
        when (val landing = BubbleSurfaceGeometry.dragLanding(
                params.y, releaseEdge, dockingAllowed,
                BubbleSurfaceGeometry.bottomDismissLimit(safeBottom, resources.displayMetrics.density),
            )
        ) {
            BubbleSurfaceDragLanding.DismissToBottom -> {
                dismissToBottom()
                return
            }
            is BubbleSurfaceDragLanding.Dock -> animateToDock(landing.edge)
            BubbleSurfaceDragLanding.StayFloating -> {
                // 关闭吸附（即时建议的「建议不贴边」）时，靠边松手也留在浮动位置并走浮动收尾
                // （夹到可见范围并记录落点）：交给 animateToDock 会在其内部提前返回，
                // 位置既未夹紧，也未通知协调器。
                stopDockBreathing()
                dockState = dockState.float()
                restoreVisibleAlpha()
                params.x = BubbleSurfaceGeometry.clampToInt(params.x, visibleLeft, visibleRight)
                updateWindowLayout()
                notifyPositionChanged()
            }
        }
        animate().cancel()
        animate()
            .alpha(BubbleSurfaceCurves.restingAlpha(dockedEdge != 0))
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(220L)
            .setInterpolator(DecelerateInterpolator())
            .start()
        if (dockedEdge == 0) {
            if (!landingSuppressed) {
                startBreathingAnimation()
            }
            if (BubbleSurfacePermits.hasPendingTimeout(timeoutSuspended, timeoutSeconds)) {
                mainHandler.postDelayed(timeoutAction, timeoutSeconds * 1000L)
            }
        }
    }

    private fun dismissToBottom() {
        if (!attached || dismissing) return
        dismissing = true
        // 先通知协调器记录被收起条目，再触发清队：动画期间入队的新条目不能被清掉。
        dismissingAction?.invoke()
        val action = bottomDismissAction
        if (action != null) action.invoke()
        mainHandler.removeCallbacks(timeoutAction)
        mainHandler.removeCallbacks(longPressAction)
        stopBreathingAnimation()
        stopLandingAnimation()
        stopDockBreathing()
        animate().cancel()
        animate().alpha(0f).scaleX(0.38f).scaleY(0.38f)
            .translationY(dp(76f) * bubbleScale).setDuration(260L)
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

    private fun releaseVelocityTracker() {
        velocityTracker?.recycle()
        velocityTracker = null
    }

    private fun dispatchSwipe(distanceX: Float, distanceY: Float): Boolean {
        when (val swipe = BubbleSurfaceGestureRules.swipeOf(distanceX, distanceY, resources.displayMetrics.density)) {
            null -> return false
            is BubbleSurfaceSwipe.ToEdge -> if (dockingAllowed) animateToDock(swipe.edge)
            is BubbleSurfaceSwipe.Vertical -> swipeListener?.onSwipe(swipe.up)
        }
        return true
    }

    /**
     * 按 [noticeOnly] 同步窗口的触摸标志。
     *
     * FLAG_NOT_TOUCHABLE 让 WMS 在命中测试里直接跳过这块窗口，事件落到下层应用；
     * 只加不减会留下「开着只通知、关掉后气泡点不动」的残留，所以两种状态都要显式写一遍。
     * 未挂出时只改字段，addView 时一次生效，避免对未 attach 的窗口调 updateViewLayout。
     */
    private fun applyNoticeOnlyFlag() {
        val wanted = WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        params.flags = if (noticeOnly) {
            params.flags or wanted
        } else {
            params.flags and wanted.inv()
        }
        if (!attached || dismissing) return
        try {
            windowManager!!.updateViewLayout(this, params)
        } catch (error: Throwable) {
            shownError = error
            ModuleLog.warn("BUBBLE_NOTICE_ONLY_FLAG_FAILED", error)
        }
    }

    /**
     * 临时通知的设置：让气泡保持浮动、不吸附屏幕边缘。
     * 必须在窗口挂出之前调用也安全（协调器 showHead 会在 show() 之前配置气泡），
     * 否则 WindowManager.updateViewLayout 会抛异常、把 SystemUI 一起带走。
     */
    fun setDockingEnabled(enabled: Boolean) {
        dockingAllowed = enabled
        if (enabled || dockedEdge == 0) return
        dockState = dockState.withEdge(0)
        stopDockBreathing()
        alpha = 1f
        params.x = BubbleSurfaceGeometry.clampToInt(
            params.x, 0, Math.max(0, screenWidth - viewSize),
        )
        if (!attached || dismissing) return
        try {
            windowManager!!.updateViewLayout(this, params)
        } catch (error: Throwable) {
            shownError = error
        }
    }

    /**
     * 从贴边状态弹回浮动位置。新消息到达时调用：贴边只是上一条气泡的临时收起状态，
     * 不应该让下一条消息继续半隐藏在边上。
     */
    fun popOut() {
        if (!attached || dockedEdge == 0 || dismissing) return
        dockState = dockState.float()
        stopBreathingAnimation()
        stopDockBreathing()
        dockAnimator?.cancel()
        dockAnimator = null
        val targetX = BubbleSurfaceGeometry.clampToInt(floatingX, visibleLeft, visibleRight)
        val targetY = BubbleSurfaceGeometry.clampToInt(floatingY, safeTop, safeBottom)
        val startX = params.x
        val startY = params.y
        val animator = ValueAnimator.ofFloat(0f, 1f)
        animator.duration = 220L
        animator.interpolator = DecelerateInterpolator()
        animator.addUpdateListener { a ->
            val progress = a.animatedValue as Float
            params.x = Math.round(BubbleSurfaceCurves.lerp(startX.toFloat(), targetX.toFloat(), progress))
            params.y = Math.round(BubbleSurfaceCurves.lerp(startY.toFloat(), targetY.toFloat(), progress))
            updateWindowLayout()
        }
        animator.addListener(object : AnimatorListenerAdapter() {
            private var canceled = false

            override fun onAnimationCancel(animation: Animator) {
                canceled = true
            }

            override fun onAnimationEnd(animation: Animator) {
                if (canceled) return
                notifyPositionChanged()
                startBreathingAnimation()
            }
        })
        dockAnimator = animator
        animator.start()
        animate().cancel()
        animate().alpha(1f).setDuration(180L).start()
    }

    private fun animateToDock(edge: Int, dimAfterDock: Boolean = false) {
        if (!attached || !dockingAllowed) return
        if (dockedEdge == 0) {
            floatingX = params.x
            floatingY = params.y
        }
        dockState = dockState.dock(edge)
        stopDockBreathing()
        val startX = params.x
        val targetX = BubbleGeometry.dockWindowX(dockedEdge, viewSize, screenWidth)
        dockAnimator?.cancel()
        val animator = ValueAnimator.ofInt(startX, targetX)
        animator.duration = 260L
        animator.interpolator = DecelerateInterpolator(1.7f)
        animator.addUpdateListener { a ->
            params.x = a.animatedValue as Int
            updateWindowLayout()
        }
        animator.addListener(object : AnimatorListenerAdapter() {
            private var canceled = false

            override fun onAnimationCancel(animation: Animator) {
                canceled = true
            }

            override fun onAnimationEnd(animation: Animator) {
                dockAnimator = null
                if (!canceled) {
                    notifyPositionChanged()
                    if (dimAfterDock) {
                        // 贴边完成后才进入变暗留置，不再启动贴边呼吸。
                        startTimeoutDim()
                    } else {
                        startDockBreathing()
                    }
                }
            }
        })
        animate().cancel()
        animate().alpha(BubbleSurfaceCurves.DOCKED_ALPHA).scaleX(1f).scaleY(1f).setDuration(180L).start()
        dockAnimator = animator
        animator.start()
    }

    private fun updateWindowLayout() {
        try {
            windowManager!!.updateViewLayout(this, params)
        } catch (ignored: Throwable) {
        }
    }

    private fun startDockBreathing() {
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
            val progress = animation.animatedValue as Float
            val frame = BubbleSurfaceCurves.dockBreathFrame(progress, timeoutDimmed)
            alpha = frame.alpha
            scaleX = frame.scaleX
            scaleY = frame.scaleY
        }
        dockBreathAnimator = animator
        animator.start()
    }

    private fun stopDockBreathing() {
        dockBreathAnimator?.cancel()
        dockBreathAnimator = null
        if (!dismissing) {
            scaleX = 1f
            scaleY = 1f
            if (dockedEdge == 0) {
                alpha = if (timeoutDimmed) BubbleSurfaceCurves.TIMEOUT_DIM_ALPHA else BubbleSurfaceCurves.FLOATING_ALPHA
            }
        }
    }

    private fun updateImeAvoidance() {
        val wm = windowManager
        if (!attached || wm == null) return
        if (dragging) {
            if (imeAvoiding) imeRestoreY = params.y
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
                resources.displayMetrics.density,
            )
            var targetY = params.y
            if (visible) {
                if (!imeAvoiding) {
                    imeAvoiding = true
                    imeRestoreY = params.y
                }
                val imeTop = bounds.bottom - ime.bottom
                targetY = BubbleSurfaceGeometry.imeAvoidY(
                    imeRestoreY, imeTop, viewSize, safeTop, resources.displayMetrics.density,
                )
            } else if (imeAvoiding) {
                targetY = imeRestoreY
            }
            animateImeTo(targetY, !visible && imeAvoiding)
        } catch (ignored: Throwable) {
        }
        // 可见性变化靠轮询，实际位移由 ValueAnimator 逐帧推进，
        // 避免过去 25fps 的阶梯感。
        if (attached) mainHandler.postDelayed(imeAvoidanceAction, 100L)
    }

    private fun animateImeTo(targetY: Int, restoring: Boolean) {
        val target = BubbleSurfaceGeometry.clampToInt(targetY, safeTop, safeBottom)
        val running = imeAnimator
        if (running != null && running.isRunning && imeTargetY == target) return
        if (params.y == target) {
            if (restoring) imeAvoiding = false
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
            updateWindowLayout()
            layoutChangedAction?.invoke()
        }
        animator.addListener(object : AnimatorListenerAdapter() {
            private var canceled = false

            override fun onAnimationCancel(animation: Animator) {
                canceled = true
            }

            override fun onAnimationEnd(animation: Animator) {
                if (!canceled && restoring && Math.abs(params.y - imeRestoreY) <= 2) {
                    params.y = imeRestoreY
                    imeAvoiding = false
                }
                if (imeAnimator === animation) imeAnimator = null
            }
        })
        imeAnimator = animator
        animator.start()
    }

    private fun notifyPositionChanged() {
        val percent = BubbleSurfaceGeometry.positionPercent(
            params.x, params.y,
            BubbleSurfaceWindowRange(visibleLeft, visibleRight, safeTop, safeBottom),
        )
        if (dockedEdge == 0) {
            floatingX = params.x
            floatingY = params.y
        }
        positionListener?.onPositionChanged(landscape, percent.x, percent.y, dockedEdge)
    }



    private fun isCoreTouch(event: MotionEvent): Boolean {
        val dx = event.x - width / 2f
        val dy = event.y - height / 2f
        val touchRadius = dp(BubbleGeometry.CORE_RADIUS_DP) * bubbleScale +
            dp(BubbleGeometry.TOUCH_SLOP_DP)
        return BubbleSurfaceGestureRules.isInsideTouchRadius(dx, dy, touchRadius)
    }

    private fun resolvePosition(config: BubbleVisualConfig) {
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
        dockState = dockState.shown(config.dockEdge(landscape))
        if (dockedEdge != 0) {
            params.x = BubbleGeometry.dockWindowX(dockedEdge, viewSize, screenWidth)
        }
        if (dockedEdge == 0) {
            floatingX = params.x
            floatingY = params.y
        }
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

    private companion object {
        /** 落地回弹/循环呼吸位移开关；关闭后气泡只在原地淡入。 */
        const val LANDING_BOUNCE_ENABLED = true
    }
}
