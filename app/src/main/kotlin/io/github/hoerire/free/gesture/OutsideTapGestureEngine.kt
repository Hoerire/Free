package io.github.hoerire.free.gesture

import io.github.hoerire.free.config.OutsideTapCloseMode

/**
 * 窗外短点击分类器：不引用 Android / Hook 类型，纯状态机，便于单测。
 *
 * 事件流只回答两个问题——这一下算不算「按下后没动、时间够短」的点击；
 * 当前模式要求几下点击才关窗。多指、移出 touchSlop、长按、上滑一律判否，
 * 且判否时必须清掉上一次点击的配对记录，否则会白送一次双击。
 */
internal class OutsideTapGestureEngine {
    private var mode = OutsideTapCloseMode.Disabled

    /** 已按下、尚未抬手的那一下。 */
    private var down: Tap? = null

    /** 双击模式下等待配对的上一拍；只由 DoubleTap 分支写入。 */
    private var last: Tap? = null

    val isTracking: Boolean
        get() = down != null

    fun updateMode(nextMode: OutsideTapCloseMode) {
        if (mode == nextMode) return
        mode = nextMode
        clear()
    }

    fun begin(
        task: Any,
        pointerId: Int,
        x: Float,
        y: Float,
        eventTime: Long,
        captured: Boolean,
    ) {
        down = null
        // 交互关闭或事件被别处吞掉时，这一下不属于窗外手势序列，配对也不能跨过去。
        if (mode == OutsideTapCloseMode.Disabled || !captured) {
            last = null
            return
        }
        // 换了窗口：上一拍的点击不能再算作同一个双击对。
        if (last?.task !== task) last = null
        down = Tap(task, pointerId, x, y, eventTime)
    }

    fun move(
        task: Any,
        pointerId: Int,
        pointers: Int,
        x: Float,
        y: Float,
        slop: Float,
    ) {
        val current = down ?: return
        val sameSequence = current.task === task && current.pointerId == pointerId && pointers == 1
        if (!sameSequence || isBeyondSlop(x - current.x, y - current.y, slop)) {
            interrupt()
        }
    }

    fun finish(
        task: Any,
        pointerId: Int,
        x: Float,
        y: Float,
        eventTime: Long,
        longPressMs: Long,
        slop: Float,
        doubleTapTimeout: Long,
        doubleTapSlop: Float,
    ): Boolean {
        val current = down
        down = null
        if (current == null) {
            last = null
            return false
        }
        val elapsed = eventTime - current.eventTime
        if (current.task !== task || current.pointerId != pointerId || elapsed < 0 || elapsed > longPressMs) {
            last = null
            return false
        }
        // 向上位移超阈值即按上滑处理：底部手柄上滑变迷你窗是速度触发、位移极小，
        // 单靠 touchSlop 拦不住，否则这一下会被当成"点窗外"把窗口关掉。
        if (isBeyondSlop(x - current.x, y - current.y, slop) ||
            current.y - y > slop * UPWARD_GUARD_RATIO
        ) {
            last = null
            return false
        }
        return when (mode) {
            OutsideTapCloseMode.DoubleTap ->
                confirmDoubleTap(current.task, pointerId, x, y, eventTime, doubleTapTimeout, doubleTapSlop)
            OutsideTapCloseMode.SingleTap -> {
                last = null
                true
            }
            // 底部关闭只认小窗自己的横条，窗外点击一律不关。
            OutsideTapCloseMode.BottomTap -> {
                last = null
                false
            }
            OutsideTapCloseMode.Disabled -> false
        }
    }

    fun interrupt() {
        clear()
    }

    fun reset() {
        clear()
    }

    private fun clear() {
        down = null
        last = null
    }

    private fun confirmDoubleTap(
        task: Any,
        pointerId: Int,
        x: Float,
        y: Float,
        eventTime: Long,
        doubleTapTimeout: Long,
        doubleTapSlop: Float,
    ): Boolean {
        val previous = last
        if (previous != null && pairsWith(previous, task, x, y, eventTime, doubleTapTimeout, doubleTapSlop)) {
            last = null
            return true
        }
        last = Tap(task, pointerId, x, y, eventTime)
        return false
    }

    /** 第二拍必须同窗、不早于第一拍、在超时与容差之内。 */
    private fun pairsWith(
        previous: Tap,
        task: Any,
        x: Float,
        y: Float,
        eventTime: Long,
        doubleTapTimeout: Long,
        doubleTapSlop: Float,
    ): Boolean {
        if (previous.task !== task || eventTime < previous.eventTime) return false
        if (eventTime - previous.eventTime > doubleTapTimeout) return false
        val dx = previous.x - x
        val dy = previous.y - y
        return dx * dx + dy * dy <= doubleTapSlop * doubleTapSlop
    }

    private fun isBeyondSlop(dx: Float, dy: Float, touchSlop: Float): Boolean =
        dx * dx + dy * dy > touchSlop * touchSlop

    /** 一次按下记录；[last] 复用同一结构，配对只看坐标与时间。 */
    private class Tap(
        val task: Any,
        val pointerId: Int,
        val x: Float,
        val y: Float,
        val eventTime: Long,
    )

    private companion object {
        /** 上滑保护系数：向上超过 touchSlop 的这个比例即判为上滑。 */
        const val UPWARD_GUARD_RATIO = 0.5f
    }
}
