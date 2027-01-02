package io.github.hoerire.free.platform.coloros.floatpanel

import android.util.Log
import android.view.Choreographer
import android.view.MotionEvent
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.logic.window.FloatPanelDragRules
import io.github.hoerire.free.logic.window.FloatPanelDragTracking
import io.github.hoerire.free.logic.window.FloatPanelEdgeBounds
import io.github.hoerire.free.window.radial.SystemMotion
import kotlin.math.abs

/** 拖动范围和停靠矩形必须来自同一次真实显示屏度量。 */
internal data class FloatPanelPlacement(
    val bounds: FloatPanelEdgeBounds,
    val screenWidth: Int,
    val screenHeight: Int,
    val density: Float,
) {
    val x = FloatPanelDragRules.Axis(bounds.left, bounds.width, screenWidth, density)
    val y = FloatPanelDragRules.Axis(bounds.top, bounds.height, screenHeight, density)
}

/**
 * 仅持有一个面板的手势和回弹状态。视图负责分发顺序、菜单门禁与滚动区命中；
 * 这里不持有窗口或任务，也不依赖预览层。所有入口及 Choreographer 回调都在主线程。
 */
internal class FloatPanelDragController(
    private val choreographer: Choreographer,
    private val touchSlop: Int,
    private val placement: () -> FloatPanelPlacement?,
    private val shouldStartPanelDrag: (Float, Float, Float, Float) -> Boolean,
    private val canAnimate: () -> Boolean,
    private val onOffsetChanged: (Float, Float) -> Unit,
) {
    private var dragOffsetX = 0f
    private var dragOffsetY = 0f
    private var dragVelocityX = 0f
    private var dragVelocityY = 0f
    private var dragActive = false
    private var dragAnimating = false
    private val dragTracking = FloatPanelDragTracking()
    private var dragDownX = 0f
    private var dragDownY = 0f
    private var dragRawDownX = 0f
    private var dragRawDownY = 0f
    private var dragAnchorX = 0f
    private var dragAnchorY = 0f
    private var dragBaseOffsetX = 0f
    private var dragBaseOffsetY = 0f
    private var dragLastMoveTimeMs = 0L
    private var dragLastFrameNanos = 0L
    private val dragFrameCallback =
        object : Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                if (!dragAnimating) return
                try {
                    stepDragSpring(frameTimeNanos)
                } catch (caught: Throwable) {
                    ModuleLog.raw(
                        Log.WARN,
                        "FLOAT_PANEL_DRAG_FRAME_ERR_" + caught.javaClass.simpleName,
                        caught,
                    )
                    stopDragSpring(reset = true)
                }
            }
        }

    fun intercept(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> beginDragTracking(ev)
            MotionEvent.ACTION_MOVE -> return dragActive || handleMove(ev, intercepting = true)
        }
        return false
    }

    fun touch(ev: MotionEvent) {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> beginDragTracking(ev)
            MotionEvent.ACTION_MOVE -> handleMove(ev, intercepting = false)
        }
    }

    private fun handleMove(ev: MotionEvent, intercepting: Boolean): Boolean {
        if (dragTracking.pointerId < 0 || dragTracking.childScrolling) return false
        val index = ev.findPointerIndex(dragTracking.pointerId)
        if (index < 0) return false
        val rawX = ev.getRawX(index)
        val rawY = ev.getRawY(index)
        if (dragActive) {
            updateDrag(rawX, rawY, ev.eventTime)
            return true
        }
        val dx = rawX - dragRawDownX
        val dy = rawY - dragRawDownY
        if (abs(dx) < touchSlop && abs(dy) < touchSlop) return false
        if (!shouldStartPanelDrag(dragDownX, dragDownY, dx, dy)) {
            // 只在子视图仍是事件目标时交还纵滚，终止权留给分发后的 finish。
            if (intercepting) dragTracking.yieldToChild()
            return false
        }
        startDragAt(rawX, rawY, ev.eventTime)
        return true
    }

    fun finish(liftedPointerId: Int? = null) {
        if (!dragTracking.finish(liftedPointerId)) return
        dragActive = false
        startDragSpringBack()
    }

    private fun beginDragTracking(ev: MotionEvent) {
        cancelDragSpringKeepOffset()
        dragTracking.begin(ev.getPointerId(0))
        dragDownX = ev.x
        dragDownY = ev.y
        dragRawDownX = ev.getRawX(0)
        dragRawDownY = ev.getRawY(0)
        dragAnchorX = dragRawDownX
        dragAnchorY = dragRawDownY
        dragBaseOffsetX = dragOffsetX
        dragBaseOffsetY = dragOffsetY
        dragVelocityX = 0f
        dragVelocityY = 0f
        dragLastMoveTimeMs = ev.eventTime
        dragActive = false
    }

    private fun startDragAt(x: Float, y: Float, eventTimeMs: Long) {
        cancelDragSpringKeepOffset()
        dragActive = true
        dragAnchorX = x
        dragAnchorY = y
        dragBaseOffsetX = dragOffsetX
        dragBaseOffsetY = dragOffsetY
        dragVelocityX = 0f
        dragVelocityY = 0f
        dragLastMoveTimeMs = eventTimeMs
    }

    private fun updateDrag(x: Float, y: Float, eventTimeMs: Long) {
        val limits = placement() ?: return
        val dtMs = eventTimeMs - dragLastMoveTimeMs
        val nextX = limits.x.move(dragBaseOffsetX, x - dragAnchorX, dragOffsetX, dragVelocityX, dtMs)
        val nextY = limits.y.move(dragBaseOffsetY, y - dragAnchorY, dragOffsetY, dragVelocityY, dtMs)
        dragVelocityX = nextX.velocity
        dragVelocityY = nextY.velocity
        dragLastMoveTimeMs = eventTimeMs
        applyDragOffset(nextX.position, nextY.position)
    }

    private fun hasDragOffset(): Boolean = dragOffsetX != 0f || dragOffsetY != 0f

    private fun applyDragOffset(x: Float, y: Float) {
        if (!x.isFinite() || !y.isFinite()) return
        if (x == dragOffsetX && y == dragOffsetY) return
        dragOffsetX = x
        dragOffsetY = y
        notifyDragOffset()
    }

    private fun notifyDragOffset() {
        onOffsetChanged(dragOffsetX, dragOffsetY)
    }

    fun resetDragOffset() {
        dragVelocityX = 0f
        dragVelocityY = 0f
        if (dragOffsetX == 0f && dragOffsetY == 0f) return
        dragOffsetX = 0f
        dragOffsetY = 0f
        notifyDragOffset()
    }

    private fun cancelDragSpringKeepOffset() {
        dragAnimating = false
        dragLastFrameNanos = 0L
        dragVelocityX = 0f
        dragVelocityY = 0f
        runCatching { choreographer.removeFrameCallback(dragFrameCallback) }
    }

    private fun stopDragSpring(reset: Boolean) {
        dragAnimating = false
        dragLastFrameNanos = 0L
        runCatching { choreographer.removeFrameCallback(dragFrameCallback) }
        if (reset) resetDragOffset()
    }

    fun cancel() {
        dragActive = false
        dragTracking.finish()
        stopDragSpring(reset = true)
    }

    private fun startDragSpringBack() {
        if (!canAnimate()) {
            stopDragSpring(reset = true)
            return
        }
        if (!hasDragOffset() && dragVelocityX == 0f && dragVelocityY == 0f) return
        val scale = SystemMotion.durationScale()
        if (!SystemMotion.animationsRunning(scale)) {
            stopDragSpring(reset = true)
            return
        }
        dragAnimating = true
        dragLastFrameNanos = 0L
        runCatching { choreographer.removeFrameCallback(dragFrameCallback) }
        runCatching { choreographer.postFrameCallback(dragFrameCallback) }
    }

    private fun stepDragSpring(frameTimeNanos: Long) {
        if (!dragAnimating) return
        if (!canAnimate()) {
            stopDragSpring(reset = true)
            return
        }
        val last = dragLastFrameNanos
        dragLastFrameNanos = frameTimeNanos
        val dtSeconds =
            if (last > 0L && frameTimeNanos > last) {
                ((frameTimeNanos - last) / 1_000_000_000f).coerceAtMost(FloatPanelDragRules.MAX_FRAME_SECONDS)
            } else {
                0f
            }
        if (dtSeconds > 0f) {
            val limits = placement() ?: return stopDragSpring(reset = true)
            val springX = limits.x.spring(dragOffsetX, dragVelocityX, dtSeconds)
            val springY = limits.y.spring(dragOffsetY, dragVelocityY, dtSeconds)
            dragVelocityX = springX.velocity
            dragVelocityY = springY.velocity
            applyDragOffset(springX.position, springY.position)
        }
        if (FloatPanelDragRules.isSettled(dragOffsetX, dragVelocityX) &&
            FloatPanelDragRules.isSettled(dragOffsetY, dragVelocityY)
        ) {
            stopDragSpring(reset = true)
        } else if (dragAnimating) {
            runCatching { choreographer.postFrameCallback(dragFrameCallback) }
        }
    }
}
