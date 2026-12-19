package io.github.hoerire.free.logic

import io.github.hoerire.free.config.PinnedTarget
import org.junit.Assert.assertEquals
import org.junit.Test
import io.github.hoerire.free.logic.radial.PinnedAppsDragOrder

class PinnedAppsDragOrderTest {
    private val first = PinnedTarget.App("com.a", "com.a.Main")
    private val second = PinnedTarget.App("com.b", "com.b.Main")
    private val third = PinnedTarget.App("com.c", "com.c.Main")
    private val fourth = PinnedTarget.App("com.d", "com.d.Main")
    private val outside = PinnedTarget.App("com.z", "com.z.Main")
    private val order = listOf(first, second, third, fourth)
    private val rowHeight = 100f

    /** 偏移不超过半行时不换位，行不会在两行的交界处来回跳动。 */
    @Test
    fun offsetUpToHalfRowKeepsOrder() {
        val below = PinnedAppsDragOrder.move(order, first, 49f, rowHeight)
        assertEquals(order, below.order)
        assertEquals(49f, below.offset, 0f)

        val half = PinnedAppsDragOrder.move(order, first, 50f, rowHeight)
        assertEquals(order, half.order)
        assertEquals(50f, half.offset, 0f)
    }

    @Test
    fun downwardShiftConsumesOneRowHeightPerSwap() {
        val move = PinnedAppsDragOrder.move(order, first, 51f, rowHeight)

        assertEquals(listOf(second, first, third, fourth), move.order)
        assertEquals(-49f, move.offset, 0f)
    }

    @Test
    fun oneEventMaySwapSeveralRows() {
        val move = PinnedAppsDragOrder.move(order, first, 250f, rowHeight)

        assertEquals(listOf(second, third, first, fourth), move.order)
        assertEquals(50f, move.offset, 0f)
    }

    @Test
    fun upwardShiftConsumesOneRowHeightPerSwap() {
        val oneRow = PinnedAppsDragOrder.move(order, fourth, -51f, rowHeight)
        assertEquals(listOf(first, second, fourth, third), oneRow.order)
        assertEquals(49f, oneRow.offset, 0f)

        val twoRows = PinnedAppsDragOrder.move(order, fourth, -151f, rowHeight)
        assertEquals(listOf(first, fourth, second, third), twoRows.order)
        assertEquals(49f, twoRows.offset, 0f)
    }

    /** 被拖动的条目到列表边缘后不再换位，多出的偏移原样保留。 */
    @Test
    fun draggedEntryStopsAtTheListEdge() {
        val atBottom = PinnedAppsDragOrder.move(order, fourth, 900f, rowHeight)
        assertEquals(order, atBottom.order)
        assertEquals(900f, atBottom.offset, 0f)

        val atTop = PinnedAppsDragOrder.move(order, first, -900f, rowHeight)
        assertEquals(order, atTop.order)
        assertEquals(-900f, atTop.offset, 0f)

        val middle = PinnedAppsDragOrder.move(order, second, 900f, rowHeight)
        assertEquals(listOf(first, third, fourth, second), middle.order)
        assertEquals(700f, middle.offset, 0f)
    }

    @Test
    fun entryOutsideTheOrderLeavesItUnchanged() {
        val move = PinnedAppsDragOrder.move(order, outside, 900f, rowHeight)

        assertEquals(order, move.order)
        assertEquals(900f, move.offset, 0f)
    }

    @Test
    fun inputOrderIsNotModified() {
        PinnedAppsDragOrder.move(order, first, 250f, rowHeight)

        assertEquals(listOf(first, second, third, fourth), order)
    }
}
