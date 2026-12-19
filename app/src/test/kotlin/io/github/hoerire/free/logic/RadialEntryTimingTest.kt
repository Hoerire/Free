package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import io.github.hoerire.free.logic.radial.RadialEntryTiming

/**
 * 入场时间预算只回答两件事：首帧迟到多少才放弃补偿，以及从哪个进度起播。
 * 补偿失效会让展开动画在窗口可见之前跑完。
 */
class RadialEntryTimingTest {
    @Test
    fun `首帧及时到达时扣掉迟到量`() {
        val plan = RadialEntryTiming.plan(lateByMs = 50, totalMs = 380)

        assertEquals(50, plan.compensatedMs)
        assertEquals(50f / 380f, plan.startProgress, 0f)
        assertEquals(330, plan.remainingMs)
        assertEquals(198L, plan.settleDelayMs)
    }

    @Test
    fun `迟到量不超过上限时按实际值扣除`() {
        assertEquals(120, RadialEntryTiming.plan(lateByMs = 120, totalMs = 380).compensatedMs)
    }

    @Test
    fun `迟到量超过上限时整段重播`() {
        val plan = RadialEntryTiming.plan(lateByMs = 121, totalMs = 380)

        assertEquals(0, plan.compensatedMs)
        assertEquals(0f, plan.startProgress, 0f)
        assertEquals(380, plan.remainingMs)
        assertEquals(228L, plan.settleDelayMs)
    }

    @Test
    fun `迟到量超过总时长时从终点起播且至少保留一毫秒`() {
        val plan = RadialEntryTiming.plan(lateByMs = 110, totalMs = 100)

        assertEquals(100, plan.compensatedMs)
        assertEquals(1f, plan.startProgress, 0f)
        assertEquals(1, plan.remainingMs)
        assertEquals(0L, plan.settleDelayMs)
    }

    @Test
    fun `放行等待按剩余时长的六成截断取整`() {
        assertEquals(228L, RadialEntryTiming.plan(lateByMs = 0, totalMs = 380).settleDelayMs)
        assertEquals(192L, RadialEntryTiming.plan(lateByMs = 0, totalMs = 321).settleDelayMs)
    }

    @Test
    fun `收起只在进度越过平尾时跳到起收点`() {
        assertEquals(
            RadialEntryTiming.RETRACT_START_PROGRESS,
            RadialEntryTiming.retractStartProgress(0.95f)!!,
            0f,
        )
        assertNull(RadialEntryTiming.retractStartProgress(RadialEntryTiming.RETRACT_START_PROGRESS))
        assertNull(RadialEntryTiming.retractStartProgress(0.5f))
    }
}
