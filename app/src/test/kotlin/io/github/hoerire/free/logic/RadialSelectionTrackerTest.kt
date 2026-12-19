package io.github.hoerire.free.logic

import io.github.hoerire.free.gesture.CornerSide
import io.github.hoerire.free.gesture.RadialGeometry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.radial.RadialSelectionTracker

/**
 * 选中跟踪的输出有三类：选中格、日志码、震动次数。
 * 三者都依赖读取时机，所以每一项都断言「有没有发生」而不是只看最终选中格。
 */
class RadialSelectionTrackerTest {
    private val logs = mutableListOf<String>()
    private var now = 1_000L
    private var ticks = 0
    private var cancels = 0
    private val tracker = RadialSelectionTracker(debug = { logs += it })
    private val layout =
        RadialGeometry.layout(
            side = CornerSide.Right,
            width = 400f,
            height = 800f,
            radius = 100f,
            itemCount = 3,
        )
    private val enterRadius = 50f

    private fun moveTo(x: Float, y: Float, settled: Boolean = true, progress: Float = 1f) =
        tracker.update(
            layout = layout,
            x = x,
            y = y,
            enterRadius = enterRadius,
            keepRadius = 0f,
            hitProgress = { progress },
            entrySettled = settled,
            labelOf = { if (it == 1) "日历" else null },
            nowUptimeMs = { now },
            onInwardCancel = { cancels++ },
            tick = { ticks++ },
        )

    private fun moveToCell(index: Int, settled: Boolean = true, progress: Float = 1f) {
        val center = layout.itemCenters[index]
        moveTo(center.x, center.y, settled, progress)
    }

    @Test
    fun `落在格子附近时选中并输出进入日志`() {
        moveToCell(1)

        assertEquals(1, tracker.selectedIndex)
        assertEquals(listOf("SYSTEM_HIT_ENTER_1_日历_DIST_0_ENTER_PX_50"), logs)
        assertEquals(1, ticks)
    }

    @Test
    fun `停在同一格不重复输出日志也不重复震动`() {
        moveToCell(1)
        val center = layout.itemCenters[1]
        moveTo(center.x + 1f, center.y)

        assertEquals(1, logs.size)
        assertEquals(1, ticks)
    }

    @Test
    fun `离开全部格子时清空选中并输出离开日志`() {
        moveToCell(1)
        val center = layout.itemCenters[1]
        val unitX = (center.x - layout.origin.x) / layout.radius
        val unitY = (center.y - layout.origin.y) / layout.radius
        moveTo(layout.origin.x + unitX * 160f, layout.origin.y + unitY * 160f)

        assertNull(tracker.selectedIndex)
        assertEquals("SYSTEM_HIT_LEAVE", logs.last())
        assertEquals(1, ticks)
    }

    @Test
    fun `入场未放行时换格不震动`() {
        moveToCell(0, settled = false)

        assertEquals(0, tracker.selectedIndex)
        assertEquals(0, ticks)
        assertTrue(logs.contains("SYSTEM_HIT_TICK_GATED_OPENING"))
    }

    @Test
    fun `震动按最小间隔节流`() {
        moveToCell(0)
        now += 79
        moveToCell(1)
        assertEquals(1, ticks)
        now += 1
        moveToCell(2)
        assertEquals(2, ticks)
    }

    @Test
    fun `到过外圈后回拉停留满时长则取消并清空选中`() {
        moveToCell(1)
        moveTo(390f, 790f)
        now += 180
        moveTo(390f, 790f)

        assertEquals(1, cancels)
        assertNull(tracker.selectedIndex)
        assertEquals("SYSTEM_HIT_CANCEL_INWARD", logs.last())
        assertEquals(1, ticks)
    }

    @Test
    fun `展开进度为零时命中圈收在底角不选格`() {
        moveToCell(1, progress = 0f)

        assertNull(tracker.selectedIndex)
        assertTrue(logs.isEmpty())
    }

    @Test
    fun `重置后回到未选中并重新开始回拉跟踪`() {
        moveToCell(1)
        tracker.reset()
        moveTo(390f, 790f)
        now += 1_000
        moveTo(390f, 790f)

        assertNull(tracker.selectedIndex)
        assertEquals(0, cancels)
    }

    @Test
    fun `空布局不产生任何输出`() {
        val empty =
            RadialGeometry.layout(
                side = CornerSide.Left,
                width = 400f,
                height = 800f,
                radius = 100f,
                itemCount = 0,
            )
        tracker.update(
            layout = empty,
            x = 10f,
            y = 790f,
            enterRadius = enterRadius,
            keepRadius = 0f,
            hitProgress = { 1f },
            entrySettled = true,
            labelOf = { null },
            nowUptimeMs = { now },
            onInwardCancel = { cancels++ },
            tick = { ticks++ },
        )

        assertNull(tracker.selectedIndex)
        assertTrue(logs.isEmpty())
        assertEquals(0, ticks)
    }
}
