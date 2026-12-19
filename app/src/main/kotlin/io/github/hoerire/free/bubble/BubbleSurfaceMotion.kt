package io.github.hoerire.free.bubble

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.os.Handler
import android.view.View
import android.view.animation.LinearInterpolator
import io.github.hoerire.free.logic.BubbleSurfaceCurves
import io.github.hoerire.free.logic.BubbleSurfaceGeometry
import io.github.hoerire.free.logic.BubbleSurfaceLandingFrame
import io.github.hoerire.free.logic.BubbleSurfacePermits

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
