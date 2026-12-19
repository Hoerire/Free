package io.github.hoerire.free.logic

import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.radial.RadialInwardCancelTracker

class RadialInwardCancelTrackerTest {
    private var now = 1_000L
    private val tracker = RadialInwardCancelTracker()
    private val radius = 100f

    private fun update(distance: Float) = tracker.update(distance, radius) { now }

    @Test
    fun `未到过外圈时退回内圈不取消`() {
        assertFalse(update(40f))
        now += 1_000
        assertFalse(update(40f))
    }

    @Test
    fun `到过外圈后在回拉区停留满 180 毫秒才取消`() {
        assertFalse(update(80f))
        assertFalse(update(44f))
        now += 179
        assertFalse(update(30f))
        now += 1
        assertTrue(update(30f))
    }

    @Test
    fun `离开回拉区后停留计时清零`() {
        assertFalse(update(80f))
        assertFalse(update(40f))
        now += 100
        assertFalse(update(50f))
        now += 100
        assertFalse(update(40f))
        now += 180
        assertTrue(update(40f))
    }

    @Test
    fun `重置后需要重新到过外圈`() {
        assertFalse(update(80f))
        tracker.reset()
        assertFalse(update(40f))
        now += 1_000
        assertFalse(update(40f))
    }

    @Test
    fun `当前时刻只在回拉区内读取`() {
        var reads = 0
        val clock: () -> Long = {
            reads++
            5L
        }

        tracker.update(80f, radius, clock)
        tracker.update(46f, radius, clock)
        assertEquals(0, reads)
        tracker.update(44f, radius, clock)
        assertEquals(1, reads)
    }
}
