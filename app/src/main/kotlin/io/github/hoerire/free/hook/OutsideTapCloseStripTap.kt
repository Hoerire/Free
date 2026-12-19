package io.github.hoerire.free.hook

import android.view.MotionEvent
import io.github.hoerire.free.config.OutsideTapCloseMode
import io.github.hoerire.free.logic.OutsideTapCloseBottomStrip
import io.github.hoerire.free.logic.OutsideTapCloseModePolicy
import io.github.hoerire.free.log.ModuleLog

/**
 * 底部横条点击：处理 FlexibleCaptionView 的触摸分发，识别「点小窗底部横条」并触发关闭。
 *
 * 只在档位为底部横条、窗口为普通小窗时跟踪按下状态。点击是否成立由
 * [OutsideTapCloseBottomStrip] 判定；上滑（变迷你窗）与长按必须放行，否则会拦截宿主自身的横条手势。
 */
internal class OutsideTapCloseStripTap(
    private val members: OutsideTapCloseMembers,
    private val host: OutsideTapCloseHostAccess,
    private val environmentActive: () -> Boolean,
    private val closer: OutsideTapCloseWindowCloser,
) {
    /** 底部横条的按下状态，只在 caption 的触摸分发里维护。 */
    private var stripTask: Any? = null
    private var stripDownX = 0f
    private var stripDownY = 0f
    private var stripDownAt = 0L

    fun handleCaptionTouch(caption: Any, event: MotionEvent) {
        val settings = outsideTapSettings() ?: return
        val mode =
            OutsideTapCloseModePolicy.activeMode(
                zoomInteractionActive = settings.zoomInteractionActive,
                environmentActive = { environmentActive() },
                configured = settings.outsideTapCloseMode,
            )
        if (mode != OutsideTapCloseMode.BottomTap) {
            stripTask = null
            return
        }
        val task = members.captionTask.get(caption) ?: return
        val controller = members.captionController.get(caption) ?: return
        if (!host.isOrdinaryZoom(controller, task)) {
            stripTask = null
            return
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> recordStripPress(task, event)
            MotionEvent.ACTION_UP -> finishStripPress(controller, task, caption, event)
            MotionEvent.ACTION_CANCEL -> stripTask = null
        }
    }

    private fun recordStripPress(task: Any, event: MotionEvent) {
        stripTask = task
        stripDownX = event.rawX
        stripDownY = event.rawY
        stripDownAt = event.eventTime
    }

    /** 抬手时按在同一个窗口的横条上、时长与位移都符合点击，才投递一次关闭。 */
    private fun finishStripPress(controller: Any, task: Any, caption: Any, event: MotionEvent) {
        val pressed = stripTask
        stripTask = null
        val tapped =
            OutsideTapCloseBottomStrip.isTap(
                sameWindow = pressed === task,
                heldMs = event.eventTime - stripDownAt,
                downX = stripDownX,
                downY = stripDownY,
                upX = event.rawX,
                upY = event.rawY,
                window = { host.visibleTaskBounds(controller, task)?.toScreenRect() },
                density = { host.densityOf(controller) },
            )
        if (!tapped) return
        ModuleLog.info("BOTTOM_CLOSE_TAP")
        closer.postClose(controller, task, caption)
    }
}
