package io.github.hoerire.free.gesture

import io.github.hoerire.free.config.OutsideTapCloseMode
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OutsideTapGestureEngineTest {
    private val task = Any()
    private val longPressMs = 500L
    private val touchSlopPx = 8f
    private val doubleTapSlopPx = 40f

    private fun engine(mode: OutsideTapCloseMode) =
        OutsideTapGestureEngine().apply { updateMode(mode) }

    private fun press(
        engine: OutsideTapGestureEngine,
        target: Any? = null,
        x: Float = 0f,
        y: Float = 0f,
        downAt: Long = 0L,
        captured: Boolean = true,
        pointerId: Int = 1,
    ) = engine.begin(target ?: task, pointerId, x, y, downAt, captured)

    private fun release(
        engine: OutsideTapGestureEngine,
        target: Any? = null,
        x: Float = 0f,
        y: Float = 0f,
        eventAt: Long = 10L,
        pointerId: Int = 1,
        pairWindow: Long = DEFAULT_PAIR_WINDOW,
    ) = engine.finish(
        target ?: task,
        pointerId,
        x,
        y,
        eventAt,
        longPressMs,
        touchSlopPx,
        pairWindow,
        doubleTapSlopPx,
    )

    @Test
    fun `单点模式下捕获成功的短点击会关闭`() {
        val engine = engine(OutsideTapCloseMode.SingleTap)
        press(engine, x = 100f, y = 200f, downAt = 10L)
        assertTrue(release(engine, x = 102f, y = 202f, eventAt = 100L))
    }

    @Test
    fun `没有拿到手势所有权时不进入跟踪也不关闭`() {
        val engine = engine(OutsideTapCloseMode.SingleTap)
        press(engine, captured = false)

        assertFalse(engine.isTracking)
        assertFalse(release(engine))
    }

    @Test
    fun `位移或中断立即结束跟踪`() {
        val engine = engine(OutsideTapCloseMode.SingleTap)
        press(engine)
        assertTrue(engine.isTracking)
        engine.move(task, 1, 1, 20f, 0f, touchSlopPx)
        assertFalse(engine.isTracking)

        press(engine, downAt = 10L)
        assertTrue(engine.isTracking)
        engine.interrupt()
        assertFalse(engine.isTracking)
    }

    @Test
    fun `双击模式只在邻近的第二次点击时关闭`() {
        val engine = engine(OutsideTapCloseMode.DoubleTap)
        press(engine, x = 100f, y = 200f, downAt = 10L)
        assertFalse(release(engine, x = 100f, y = 200f, eventAt = 50L))

        press(engine, x = 110f, y = 205f, downAt = 100L)
        assertTrue(release(engine, x = 110f, y = 205f, eventAt = 130L))
    }

    @Test
    fun `超过双击间隔的第二次点击重新计对`() {
        val engine = engine(OutsideTapCloseMode.DoubleTap)
        press(engine, downAt = 0L)
        assertFalse(release(engine, eventAt = 10L, pairWindow = 100L))

        press(engine, downAt = 200L)
        assertFalse(release(engine, eventAt = 210L, pairWindow = 100L))
    }

    @Test
    fun `距离过远或中途取消都不会凑成双击`() {
        val engine = engine(OutsideTapCloseMode.DoubleTap)
        press(engine)
        assertFalse(release(engine, eventAt = 10L))

        press(engine, x = 100f, y = 100f, downAt = 20L)
        assertFalse(release(engine, x = 100f, y = 100f, eventAt = 30L))

        press(engine, x = 100f, y = 100f, downAt = 40L)
        engine.interrupt()
        assertFalse(release(engine, x = 100f, y = 100f, eventAt = 50L))
    }

    @Test
    fun `多指位移与长按都不算关闭`() {
        val moved = engine(OutsideTapCloseMode.SingleTap)
        press(moved)
        moved.move(task, 1, 1, 20f, 0f, touchSlopPx)
        assertFalse(release(moved, x = 20f, eventAt = 50L))

        val multi = engine(OutsideTapCloseMode.SingleTap)
        press(multi)
        multi.move(task, 1, 2, 0f, 0f, touchSlopPx)
        assertFalse(release(multi, eventAt = 50L))

        val held = engine(OutsideTapCloseMode.SingleTap)
        press(held)
        assertFalse(release(held, eventAt = 501L))
    }

    @Test
    fun `任务切换或模式变化会清掉待配对的第一击`() {
        val engine = engine(OutsideTapCloseMode.DoubleTap)
        press(engine)
        assertFalse(release(engine, eventAt = 10L))

        val otherTask = Any()
        press(engine, target = otherTask, downAt = 20L)
        assertFalse(release(engine, target = otherTask, eventAt = 30L))

        engine.updateMode(OutsideTapCloseMode.SingleTap)
        engine.updateMode(OutsideTapCloseMode.DoubleTap)
        press(engine, target = otherTask, downAt = 40L)
        assertFalse(release(engine, target = otherTask, eventAt = 50L))
    }

    private companion object {
        const val DEFAULT_PAIR_WINDOW = 300L
    }
}
