package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.sidebar.AllAppsMutationGate

/** 适配器数据变化通知的合并状态。 */
class AllAppsMutationGateTest {
    @Test
    fun `首次通知需要投递 等待期间的其余通知只更新来源`() {
        val gate = AllAppsMutationGate()
        assertTrue(gate.offer("NOTIFY"))
        assertFalse(gate.offer("OBS_onChanged"))
        assertFalse(gate.offer("OBS_onItemRangeInserted"))
        assertTrue(gate.pending)
        assertEquals("OBS_onItemRangeInserted", gate.source)
    }

    @Test
    fun `处理开始时清除等待标志并返回最近一次通知的来源`() {
        val gate = AllAppsMutationGate()
        gate.offer("NOTIFY")
        gate.offer("OBS_onChanged")
        assertEquals("OBS_onChanged", gate.take())
        assertFalse(gate.pending)
        assertTrue("处理期间到达的通知重新投递", gate.offer("NOTIFY"))
    }

    @Test
    fun `还没有任何通知时来源为默认值`() {
        val gate = AllAppsMutationGate()
        assertEquals("NOTIFY", gate.source)
        assertEquals("NOTIFY", gate.take())
    }

    @Test
    fun `面板关闭时丢弃未处理的数据变化`() {
        val gate = AllAppsMutationGate()
        gate.offer("OBS_onChanged")
        gate.reset()
        assertFalse(gate.pending)
        assertTrue(gate.offer("NOTIFY"))
    }
}
