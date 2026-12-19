package io.github.hoerire.free.bubble

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.os.Handler
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.animation.DecelerateInterpolator
import io.github.hoerire.free.logic.BubbleSurfaceCurves
import io.github.hoerire.free.logic.BubbleSurfaceDragLanding
import io.github.hoerire.free.logic.BubbleSurfaceGeometry
import io.github.hoerire.free.logic.BubbleSurfaceGestureRules
import io.github.hoerire.free.logic.BubbleSurfacePermits
import io.github.hoerire.free.logic.BubbleSurfaceSwipe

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
