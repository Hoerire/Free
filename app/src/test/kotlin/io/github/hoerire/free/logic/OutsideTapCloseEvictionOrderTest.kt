package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.window.OutsideTapCloseEvictionOrder

class OutsideTapCloseEvictionOrderTest {

    private class Item(val id: Int, val active: Long?, val mini: Boolean = false)

    private fun reorder(tasks: MutableList<Item>): Boolean =
        OutsideTapCloseEvictionOrder.reorderOldestLast(
            tasks,
            isMiniWindow = { it.mini },
            activeKey = { OutsideTapCloseEvictionOrder.activeKey(it.active) },
            taskId = { it.id },
        )

    private fun ids(tasks: List<Item>) = tasks.map { it.id }

    @Test
    fun `最近活跃时间越早越靠后`() {
        val oldest = Item(1, 100L)
        val newest = Item(2, 500L)
        val middle = Item(3, 300L)
        val tasks = mutableListOf(oldest, middle, newest)

        assertTrue(reorder(tasks))
        assertEquals(listOf(2, 3, 1), ids(tasks))
        assertSame(newest, tasks[0])
        assertSame(oldest, tasks[tasks.size - 1])
    }

    @Test
    fun `顺序已符合时不改动列表`() {
        val newest = Item(2, 500L)
        val oldest = Item(1, 100L)
        val tasks = mutableListOf(newest, oldest)
        assertFalse(reorder(tasks))
        assertSame(newest, tasks[0])
        assertSame(oldest, tasks[1])
    }

    @Test
    fun `迷你窗永远靠前`() {
        val mini = Item(1, 10L, mini = true)
        val normal = Item(2, 900L)
        val tasks = mutableListOf(normal, mini)
        assertTrue(reorder(tasks))
        assertEquals(listOf(mini, normal), tasks)
        assertFalse(reorder(tasks))
    }

    @Test
    fun `最近活跃时间取不到或为零按最新处理`() {
        for (missing in listOf(null, 0L, -5L)) {
            val fresh = Item(1, missing)
            val older = Item(2, 900L)
            val tasks = mutableListOf(older, fresh)
            assertTrue(reorder(tasks))
            assertEquals(listOf(fresh, older), tasks)
            assertFalse(reorder(tasks))
        }
    }

    @Test
    fun `最近活跃时间相同时按任务号降序`() {
        val tasks = mutableListOf(Item(1, 5L), Item(3, 5L), Item(2, 5L))
        assertTrue(reorder(tasks))
        assertEquals(listOf(3, 2, 1), ids(tasks))
    }

    @Test
    fun `不足两个任务时无需重排`() {
        assertFalse(reorder(mutableListOf()))
        val single = mutableListOf(Item(1, 1L))
        assertFalse(reorder(single))
        assertEquals(1, single.size)
    }

    @Test
    fun `最近活跃时间键只认正数`() {
        assertEquals(7L, OutsideTapCloseEvictionOrder.activeKey(7L))
        assertEquals(OutsideTapCloseEvictionOrder.NEWEST, OutsideTapCloseEvictionOrder.activeKey(null))
        assertEquals(OutsideTapCloseEvictionOrder.NEWEST, OutsideTapCloseEvictionOrder.activeKey(0L))
        assertEquals(OutsideTapCloseEvictionOrder.NEWEST, OutsideTapCloseEvictionOrder.activeKey(Long.MIN_VALUE))
        assertEquals(OutsideTapCloseEvictionOrder.NEWEST, OutsideTapCloseEvictionOrder.activeKey(Long.MAX_VALUE))
        assertEquals(Long.MAX_VALUE, OutsideTapCloseEvictionOrder.NEWEST)
    }
}
