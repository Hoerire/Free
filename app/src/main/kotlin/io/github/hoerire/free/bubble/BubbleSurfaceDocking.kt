package io.github.hoerire.free.bubble

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.os.Handler
import android.view.View
import android.view.WindowInsets
import android.view.animation.DecelerateInterpolator
import io.github.hoerire.free.logic.BubbleSurfaceCurves
import io.github.hoerire.free.logic.BubbleSurfaceGeometry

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
