package io.github.hoerire.free.window

import android.animation.ValueAnimator
import androidx.compose.runtime.mutableFloatStateOf

/**
 * 「更多」面板背景层的浓度时间线：原生面板退场时，背景在同一段时间里淡出。
 *
 * 背景效果挂在窗口上。不在面板退场的同一段时间里收掉，窗口移除时背景会突变。
 */
internal class CornerRadialBackdrop {
    /** 背景浓度（0..1）。 */
    private val alphaState = mutableFloatStateOf(1f)
    private var exitAnimator: ValueAnimator? = null

    /** 面板接管：背景浓度拉满。 */
    fun retain() {
        alphaState.floatValue = 1f
    }

    /** 背景退场：沿更多面板的退场曲线淡出，浓度降到阈值后归零并停止。 */
    fun beginExit() {
        exitAnimator?.cancel()
        if (!ValueAnimator.areAnimatorsEnabled()) {
            alphaState.floatValue = 0f
            return
        }
        exitAnimator =
            ValueAnimator.ofFloat(0f, 1f).apply {
                duration = EXIT_DURATION_MS
                addUpdateListener {
                    val alpha = AllAppsPanelMotion.exit(it.currentPlayTime / 1000f).alpha
                    if (alpha <= AllAppsPanelMotion.EXIT_ALPHA_THRESHOLD) {
                        alphaState.floatValue = 0f
                        cancel()
                    } else {
                        alphaState.floatValue = alpha
                    }
                }
                start()
            }
    }

    /** 停止退场动画并把背景浓度清零。 */
    fun hide() {
        cancelExit()
        alphaState.floatValue = 0f
    }

    /** 停止退场动画；正在淡出途中被重新接管或直接隐藏时调用。 */
    fun cancelExit() {
        exitAnimator?.cancel()
        exitAnimator = null
    }

    private companion object {
        /** 背景淡出的时长（毫秒）。 */
        const val EXIT_DURATION_MS = 500L
    }
}
