package io.github.hoerire.free.bubble

import android.os.SystemClock
import android.view.Choreographer
import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.logic.NotificationPreviewRules

/**
 * 气泡通知内容卡的正文滚动逐帧读取的视图状态与结算回调。
 *
 * 状态由视图入口在取值时提供：滚动方只在需要时读取，视图入口不向滚动方暴露可写状态。
 */
internal interface NotificationPreviewScrollGate {
    /** 窗口仍挂在窗口管理器上。 */
    val attached: Boolean

    /** 收回已经开始。 */
    val dismissing: Boolean

    /** 停留计时已经排期；此后不再推进滚动。 */
    val dwellScheduled: Boolean

    /** 内容卡当前可见；不可见时位移保持不动，重新可见后接着滚动。 */
    val contentVisible: Boolean

    /** 短正文确认无需滚动，或超宽正文已滚完一遍。 */
    fun onContentSettled()
}

/**
 * 气泡通知内容卡的正文滚动：正文比视口宽时按固定速度横向滚动，滚完一遍后结算。
 *
 * 推进由 Choreographer 逐帧回调完成：回调里按经过的时间与速度算出位移，再把位移写到正文行上。
 * 是否继续滚动、位移何时到头的判断见 logic/NotificationPreviewRules；
 * 位移的推进算法与滚动通知共用 HorizontalTickerMotion。
 *
 * @param speedPxPerSecond 滚动速度（px/s），越界时按滚动通知速度设置的取值范围收口。
 * @param gate 视图入口提供的状态与结算回调。
 */
internal class NotificationPreviewScroller(
    private val content: NotificationPreviewContent,
    speedPxPerSecond: Int,
    private val gate: NotificationPreviewScrollGate,
) {
    private var contentScrollSpeed = ModulePreferences.coerceStatusScrollSpeed(speedPxPerSecond).toFloat()
    private var contentScrolling = false
    private var contentScrollOffset = 0f
    private var contentScrollStepAt = 0L
    private val contentScrollFrame = Choreographer.FrameCallback { step() }

    /** 是否处于滚动状态；处于滚动状态时每次布局完成都会重新排期一帧。 */
    val isScrolling: Boolean get() = contentScrolling

    /** 跟随滚动通知的速度设置更新滚动速度，单位为 px/s，不另设配置。 */
    fun setSpeed(speedPxPerSecond: Int) {
        contentScrollSpeed = ModulePreferences.coerceStatusScrollSpeed(speedPxPerSecond).toFloat()
        // 步进起点重新计时：滚动中改速度时，下一帧不按新速度补算旧速度下的时间。
        contentScrollStepAt = SystemClock.uptimeMillis()
    }

    /** 展开完成后开始滚动：进入滚动状态并排期第一帧。 */
    fun begin() {
        contentScrolling = true
        schedule()
    }

    /** 停止滚动并撤掉尚未执行的帧回调。 */
    fun stop() {
        contentScrolling = false
        Choreographer.getInstance().removeFrameCallback(contentScrollFrame)
    }

    /**
     * 排期下一帧。正文不需要滚动时直接结算：位移归零、退出滚动状态并通知停留计时。
     * 帧回调先撤销再判断状态，退出滚动状态后不会残留一次推进。
     */
    fun schedule() {
        val choreographer = Choreographer.getInstance()
        choreographer.removeFrameCallback(contentScrollFrame)
        if (!canStep()) return
        val viewport = content.viewportWidthPx()
        // 首帧可能尚未完成布局；onLayout 会带着真实宽度再次进来。
        if (!content.isLaidOut || viewport <= 0) return
        val textWidth = content.textWidthPx()
        if (!HorizontalTickerMotion.shouldScroll(textWidth, viewport.toFloat())) {
            contentScrollOffset = 0f
            content.scrollHorizontallyTo(0)
            contentScrolling = false
            gate.onContentSettled()
            return
        }
        contentScrollStepAt = SystemClock.uptimeMillis()
        choreographer.postFrameCallback(contentScrollFrame)
    }

    private fun step() {
        if (!canStep()) return
        val viewport = content.viewportWidthPx()
        if (!content.isLaidOut || viewport <= 0) return
        val textWidth = content.textWidthPx()
        if (!HorizontalTickerMotion.shouldScroll(textWidth, viewport.toFloat())) {
            contentScrollOffset = 0f
            content.scrollHorizontallyTo(0)
            stop()
            gate.onContentSettled()
            return
        }
        val timestamp = SystemClock.uptimeMillis()
        val elapsed = Math.max(0L, timestamp - contentScrollStepAt)
        contentScrollStepAt = timestamp
        // TextView 的最大横向滚动量是「文本宽 - 视口宽」；滚到这里正文尾部
        // 正好贴住右沿，也就是全部内容都看过一遍。
        val scrollRange = NotificationPreviewRules.scrollRangePx(textWidth, viewport)
        contentScrollOffset =
            NotificationPreviewRules.advanceScroll(contentScrollOffset, gate.contentVisible) {
                HorizontalTickerMotion.advanceOffset(
                    contentScrollOffset, elapsed, contentScrollSpeed, scrollRange,
                )
            }
        if (NotificationPreviewRules.isScrollFinished(contentScrollOffset, scrollRange)) {
            // 整条正文已经滚完一遍：留在末尾，停 3 秒再收回。
            content.scrollHorizontallyTo(Math.round(scrollRange))
            stop()
            gate.onContentSettled()
            return
        }
        content.scrollHorizontallyTo(Math.round(-contentScrollOffset))
        Choreographer.getInstance().postFrameCallback(contentScrollFrame)
    }

    /** 当前是否允许推进一帧；状态由视图入口在此时提供。 */
    private fun canStep(): Boolean =
        NotificationPreviewRules.canScroll(
            scrolling = contentScrolling,
            attached = gate.attached,
            dismissing = gate.dismissing,
            dwellScheduled = gate.dwellScheduled,
        )
}
