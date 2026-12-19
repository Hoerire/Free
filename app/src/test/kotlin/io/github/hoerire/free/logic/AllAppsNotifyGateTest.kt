package io.github.hoerire.free.logic

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.sidebar.AllAppsNotifyGate

/** 适配器刷新请求的合并状态。 */
class AllAppsNotifyGateTest {
    @Test
    fun `首次请求需要投递 刷新执行前的其余请求只记录`() {
        val gate = AllAppsNotifyGate()
        assertTrue(gate.request())
        assertFalse(gate.request())
        assertFalse(gate.request())
        assertTrue(gate.pending)
        assertTrue(gate.posting)
    }

    @Test
    fun `刷新开始执行后的请求可以再次投递 一次刷新消费全部请求`() {
        val gate = AllAppsNotifyGate()
        gate.request()
        gate.request()
        gate.beginFlush()
        assertFalse(gate.posting)
        assertTrue(gate.pending)
        gate.consume()
        assertFalse(gate.pending)
        assertTrue("上一轮刷新已结束，新请求重新投递", gate.request())
    }

    @Test
    fun `刷新没有执行时待处理请求保留 下一次请求重新投递`() {
        val gate = AllAppsNotifyGate()
        gate.request()
        gate.beginFlush()
        assertTrue("没有调用 consume，请求仍在", gate.pending)
        assertFalse(gate.posting)
        assertTrue("上一轮刷新没有执行，新的请求重新投递", gate.request())
        assertTrue(gate.posting)
    }

    @Test
    fun `面板关闭时丢弃未执行的刷新请求`() {
        val gate = AllAppsNotifyGate()
        gate.request()
        gate.reset()
        assertFalse(gate.pending)
        assertFalse(gate.posting)
        assertTrue(gate.request())
    }
}
