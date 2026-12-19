package io.github.hoerire.free.bubble

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.graphics.PixelFormat
import android.graphics.Rect
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import io.github.hoerire.free.logic.BubbleSurfaceGeometry
import io.github.hoerire.free.logic.BubbleSurfaceWindowRange
import io.github.hoerire.free.log.ModuleLog
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.os.Handler
import android.view.animation.DecelerateInterpolator
import io.github.hoerire.free.logic.BubbleSurfaceCurves
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import io.github.hoerire.free.logic.BubbleSurfaceDragLanding
import io.github.hoerire.free.logic.BubbleSurfaceGestureRules
import io.github.hoerire.free.logic.BubbleSurfacePermits
import io.github.hoerire.free.logic.BubbleSurfaceSwipe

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
