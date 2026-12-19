package io.github.hoerire.free.hook

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.os.Handler
import android.view.View
import io.github.hoerire.free.logic.FloatHandleWhiteBarFadeRules
import io.github.hoerire.free.log.ModuleLog
import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 贴边白条的空闲淡出：白条出现后保持不透明 [FloatHandleWhiteBarFadeRules.FADE_DELAY_MS]，
 * 再用 [FloatHandleWhiteBarFadeRules.FADE_DURATION_MS] 淡到「透明程度」设置值。
 *
 * 是否淡出、淡出的起止值由 logic/FloatHandleWhiteBarFadeRules 决定；本实现只负责排期、动画与取消。
 * 任务投递到视图自身的 Handler，在贴边浮标视图所在的 system_server 的 android.ui 线程上执行；
 * 经主线程访问贴边浮标视图会终止 system_server。
 *
 * @param host 贴边浮标视图的宿主状态读取。
 * @param active 贴边白条当前是否生效；淡出执行时才读取。
 * @param restAlpha 「透明程度」设置值对应的 alpha；淡出执行时才读取。
 */
internal class FloatHandleWhiteBarFade(
    private val host: FloatHandleWhiteBarHost,
    private val active: () -> Boolean,
    private val restAlpha: () -> Float,
) {
    /** 每个视图的「空闲变淡」任务：重新收起或重新套白条时取消，并重新计时。 */
    private val fades = WeakHashMap<Any, PendingFade>()

    /** 正在执行的变淡动画：展开或拖动时要立即取消，避免与系统的透明度动画争夺同一个值。 */
    private val fadeAnimators = WeakHashMap<Any, ValueAnimator>()

    private val fadeFailedLogged = AtomicBoolean(false)

    /**
     * 排期一次空闲淡出：先取消该视图已有的任务与动画，再保持不透明
     * [FloatHandleWhiteBarFadeRules.FADE_DELAY_MS] 后开始淡出。
     *
     * 期间重新收起或重新套白条会重新计时；展开或关闭设置由 [cancelFade] 立即取消。
     * 视图取不到 Handler 时不排期。
     */
    fun scheduleFade(view: Any) {
        cancelFade(view)
        // 必须使用视图自身的 Handler：贴边浮标视图位于 android.ui 线程，主线程访问会导致 system_server 崩溃。
        val uiHandler = (view as? View)?.handler ?: return
        val runnable = Runnable {
            // 这段代码在 system_server 的 android.ui 线程上直接运行，任何异常都会终止 system_server；
            // 线程已经正确仍然捕获一层，失败只输出诊断码，不升级为崩溃。
            runCatching { fadeNow(view) }.onFailure {
                if (fadeFailedLogged.compareAndSet(false, true)) {
                    ModuleLog.warn("FLOAT_WHITE_BAR_FADE_FAILED", it)
                }
            }
        }
        fades[view] = PendingFade(uiHandler, runnable)
        runCatching { uiHandler.postDelayed(runnable, FloatHandleWhiteBarFadeRules.FADE_DELAY_MS) }
    }

    /** 立即取消该视图的空闲淡出任务与正在执行的变淡动画。 */
    fun cancelFade(view: Any) {
        fades.remove(view)?.let { it.handler.removeCallbacks(it.runnable) }
        fadeAnimators.remove(view)?.let { runCatching { it.cancel() } }
    }

    private fun fadeNow(view: Any) {
        fades.remove(view)
        val allowed = FloatHandleWhiteBarFadeRules.shouldFade(
            active = active(),
            dragging = { host.isDragging(view) },
            mode = { host.currentMode(view) },
        )
        if (!allowed) return
        val container = host.containerOf(view) as? View ?: return
        if (!container.isAttachedToWindow) return
        val range =
            FloatHandleWhiteBarFadeRules.range(from = container.transitionAlpha, restAlpha = restAlpha())
                ?: return
        val animator =
            ValueAnimator.ofFloat(range.from, range.to).apply {
                duration = FloatHandleWhiteBarFadeRules.FADE_DURATION_MS
                addUpdateListener { animation ->
                    runCatching {
                        container.transitionAlpha = animation.animatedValue as Float
                    }
                }
                addListener(
                    object : AnimatorListenerAdapter() {
                        override fun onAnimationEnd(animation: Animator) {
                            if (fadeAnimators[view] === animation) fadeAnimators.remove(view)
                        }
                    },
                )
            }
        fadeAnimators[view] = animator
        animator.start()
    }

    /** 一次待执行的变淡任务，绑定到视图所在的线程。 */
    private class PendingFade(val handler: Handler, val runnable: Runnable)
}
