package io.github.hoerire.free.bubble

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.view.ViewGroup
import io.github.hoerire.free.logic.BubbleSurfaceGeometry
import io.github.hoerire.free.logic.NotificationPreviewAnchoredGeometry
import io.github.hoerire.free.logic.NotificationPreviewBounds
import io.github.hoerire.free.logic.NotificationPreviewMetrics
import io.github.hoerire.free.logic.NotificationPreviewMotion
import io.github.hoerire.free.logic.NotificationPreviewTiming

/**
 * 气泡通知内容卡的动效驱动：展开与收回两段动画，把 logic/NotificationPreviewMotion 算出的每一帧
 * 写到视图、背景与窗口布局参数上。
 *
 * 窗口边界在锚点与落点之间插值（见 logic/NotificationPreviewAnchoredGeometry），每一帧重排一次窗口。
 * 两段动画都在主线程逐帧回调；结束时的后续动作经回调交给视图入口，由它按挂载与收回状态决定是否执行。
 *
 * @param owner 内容卡的视图；不透明度、缩放与子视图的不透明度写在它上面。
 * @param panelAlpha 内容卡静止时的不透明度，展开动画的不透明度以它为终点。
 * @param onEntranceEnded 展开动画结束时回调；动画被取消时同样回调，是否继续由视图入口按收回状态判断。
 * @param onCollapseEnded 收回动画结束时回调，此时窗口边界已经收拢到锚点。
 */
internal class NotificationPreviewAnimator(
    private val owner: ViewGroup,
    private val window: NotificationPreviewWindow,
    private val painter: NotificationPreviewPainter,
    private val anchor: NotificationPreviewAnchor,
    private val panelAlpha: Float,
    private val onEntranceEnded: () -> Unit,
    private val onCollapseEnded: () -> Unit,
) {
    private var entranceAnimator: ValueAnimator? = null
    private var collapseAnimator: ValueAnimator? = null

    /** 展开动画进行中；此时落点刷新不重排窗口，由动画把窗口送达最终边界。 */
    val isEntranceRunning: Boolean get() = entranceAnimator != null

    /** 展开到 [target]：窗口从锚点处边长为 [startSizePx] 的圆点长成完整面板。 */
    fun startEntrance(target: NotificationPreviewBounds, startSizePx: Int) {
        val entrance = ValueAnimator.ofFloat(0f, 1f)
        entrance.duration = NotificationPreviewTiming.ENTRANCE_DURATION_MS
        entranceAnimator = entrance
        entrance.addUpdateListener { animator ->
            val progress = animator.animatedValue as Float
            val frame = NotificationPreviewMotion.entranceFrame(
                progress,
                panelAlpha,
                startSizePx / 2f,
                dp(NotificationPreviewMetrics.PANEL_RADIUS_DP).toFloat(),
            )
            applyAnchoredRect(
                target, frame.farProgress, frame.nearProgress, frame.secondaryProgress, releasing = true,
            )
            painter.cornerRadius = frame.cornerRadiusPx
            painter.shapeProgress = frame.shapeProgress
            owner.scaleX = frame.scaleX
            owner.scaleY = frame.scaleY
            owner.alpha = frame.alpha
            window.params.alpha = 1f
            setChildrenAlpha(frame.childrenAlpha)
            window.updateLayout(owner)
        }
        entrance.addListener(
            object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    entranceAnimator = null
                    onEntranceEnded()
                }
            },
        )
        entrance.start()
    }

    /** 收回到锚点：从当前的窗口边界、圆角与不透明度开始，收拢成一个圆点。 */
    fun startCollapse() {
        val startChildrenAlpha = if (owner.childCount == 0) 1f else owner.getChildAt(0).alpha
        val startAlpha = owner.alpha
        val startBounds = NotificationPreviewBounds(
            window.params.x, window.params.y,
            window.params.x + window.params.width, window.params.y + window.params.height,
        )
        val startRadius = painter.cornerRadius

        val collapse = ValueAnimator.ofFloat(0f, 1f)
        collapse.duration = NotificationPreviewTiming.COLLAPSE_DURATION_MS
        collapseAnimator = collapse
        collapse.addUpdateListener { animator ->
            val progress = animator.animatedValue as Float
            val frame = NotificationPreviewMotion.collapseFrame(
                progress,
                startRadius,
                dp(NotificationPreviewMetrics.START_SIZE_DP) / 2f,
                startAlpha,
                startChildrenAlpha,
            )
            applyAnchoredRect(
                startBounds, frame.farSuction, frame.nearSuction, frame.secondarySuction, releasing = false,
            )
            painter.cornerRadius = frame.cornerRadiusPx
            painter.shapeProgress = frame.shapeProgress
            owner.scaleX = frame.scaleX
            owner.scaleY = frame.scaleY
            setChildrenAlpha(frame.childrenAlpha)
            owner.alpha = frame.alpha
            window.updateLayout(owner)
        }
        collapse.addListener(
            object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    owner.scaleX = 1f
                    owner.scaleY = 1f
                    onCollapseEnded()
                }
            },
        )
        collapse.start()
    }

    /** 结束展开动画。结束回调照常触发；收回开始后调用它，回调按收回状态直接返回。 */
    fun cancelEntrance() {
        entranceAnimator?.cancel()
    }

    /** 放弃两段动画且不触发结束回调；窗口随后立即卸载，不需要动画把窗口送达任何边界。 */
    fun abandon() {
        val entrance = entranceAnimator
        if (entrance != null) {
            entrance.removeAllListeners()
            entrance.cancel()
            entranceAnimator = null
        }
        val collapse = collapseAnimator
        if (collapse != null) {
            collapse.removeAllListeners()
            collapse.cancel()
            collapseAnimator = null
        }
    }

    /** 设置全部子视图（文本）的不透明度；文本比面板更晚出现，因此与视图自身的不透明度分开驱动。 */
    fun setChildrenAlpha(alpha: Float) {
        for (i in 0 until owner.childCount) {
            val child = owner.getChildAt(i)
            child.alpha = alpha
        }
    }

    /** 按锚点与目标边界之间的插值改写窗口的位置与大小。 */
    private fun applyAnchoredRect(
        target: NotificationPreviewBounds,
        farProgress: Float,
        nearProgress: Float,
        secondaryProgress: Float,
        releasing: Boolean,
    ) {
        val frame = NotificationPreviewAnchoredGeometry.windowFrame(
            anchorX = anchor.x,
            anchorY = anchor.y,
            anchorSide = anchor.side,
            target = target,
            farProgress = farProgress,
            nearProgress = nearProgress,
            secondaryProgress = secondaryProgress,
            releasing = releasing,
        )
        window.params.x = frame.x
        window.params.y = frame.y
        window.params.width = frame.width
        window.params.height = frame.height
    }

    private fun dp(value: Float): Int =
        BubbleSurfaceGeometry.dpToPx(value, owner.resources.displayMetrics.density)
}
