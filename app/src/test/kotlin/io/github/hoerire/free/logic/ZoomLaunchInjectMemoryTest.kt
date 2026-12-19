package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.window.ZoomLaunchRules
import io.github.hoerire.free.logic.window.ZoomLaunchInjectMemory

/** 上一次注入的记录与「中转页二次发起同一目标」的时间窗判定。 */
class ZoomLaunchInjectMemoryTest {
    private var uptime = 1_000L
    private val memory = ZoomLaunchInjectMemory { uptime }
    private val view = "android.intent.action.VIEW"

    @Test
    fun `尚未注入过时不成立`() {
        assertFalse(memory.isTrampolineRelay("mark.via", view, "mark.via"))
        assertEquals(0L, memory.lastInjectAt)
    }

    @Test
    fun `记录后距上一次注入的毫秒数随时钟递增`() {
        memory.record(target = "mark.via", trampoline = true)
        assertEquals(0L, memory.millisSinceLastInject())

        uptime += 1_500L
        assertEquals(1_500L, memory.millisSinceLastInject())
        assertEquals("mark.via", memory.lastInjectTarget)
        assertTrue(memory.lastInjectTrampoline)
    }

    @Test
    fun `中转页二次发起同一目标：发起方、action、目标、中转页四项同时成立`() {
        memory.record(target = "mark.via", trampoline = true)
        assertTrue(memory.isTrampolineRelay("mark.via", view, "mark.via"))

        // 发起方不是目标自己：属于授权或回传链路。
        assertFalse(memory.isTrampolineRelay("com.example.other", view, "mark.via"))
        assertFalse(memory.isTrampolineRelay(null, view, "mark.via"))
        // action 不是 VIEW。
        assertFalse(memory.isTrampolineRelay("mark.via", "android.intent.action.MAIN", "mark.via"))
        // 目标与上一次注入不同。
        assertFalse(memory.isTrampolineRelay("com.example.other", view, "com.example.other"))
        // 上一次注入不是经中转页启动。
        memory.record(target = "com.example.app", trampoline = false)
        assertFalse(memory.isTrampolineRelay("com.example.app", view, "com.example.app"))
    }

    @Test
    fun `距上一次注入达到时间窗后不再视为同一次点击的后续启动`() {
        memory.record(target = "mark.via", trampoline = true)

        uptime = 1_000L + ZoomLaunchRules.TRAMPOLINE_WINDOW_MS - 1L
        assertTrue(memory.isTrampolineRelay("mark.via", view, "mark.via"))

        uptime = 1_000L + ZoomLaunchRules.TRAMPOLINE_WINDOW_MS
        assertFalse(memory.isTrampolineRelay("mark.via", view, "mark.via"))
    }
}
