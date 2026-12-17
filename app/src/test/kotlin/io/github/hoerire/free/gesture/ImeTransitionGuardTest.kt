package io.github.hoerire.free.gesture

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ImeTransitionGuardTest {
    private val keyboard = ScreenRect(0, 1800, 1272, 2800)
    private val tapOnKeyboard = 640 to 2300
    private val outsideAboveWindow = 100 to 300

    private fun guard(hold: Long = 500L, memory: Long = 1000L) =
        ImeTransitionGuard(transitionHoldMs = hold, regionMemoryMs = memory)

    @Test
    fun `输入法稳定后只拦截输入法区域内的点按`() {
        val guard = guard()
        guard.observe(0L, visible = true, region = keyboard)
        guard.observe(600L, visible = true, region = keyboard)

        assertTrue(guard.blocks(tapOnKeyboard.first, tapOnKeyboard.second, 600L))
        assertFalse(guard.blocks(outsideAboveWindow.first, outsideAboveWindow.second, 600L))
    }

    @Test
    fun `输入法首次出现后的过渡期内连窗外点也保守拦截`() {
        val guard = guard()
        guard.observe(0L, visible = true, region = keyboard)

        assertTrue(guard.blocks(outsideAboveWindow.first, outsideAboveWindow.second, 200L))
        assertTrue(guard.blocks(tapOnKeyboard.first, tapOnKeyboard.second, 499L))
        guard.observe(550L, visible = true, region = keyboard)
        assertFalse(guard.blocks(outsideAboveWindow.first, outsideAboveWindow.second, 550L))
    }

    @Test
    fun `输入法窗口短暂消失或触摸区为空时记住旧区域`() {
        val guard = guard()
        guard.observe(0L, visible = true, region = keyboard)
        guard.observe(600L, visible = true, region = keyboard)

        guard.observe(620L, visible = false, region = null)
        assertTrue(guard.blocks(tapOnKeyboard.first, tapOnKeyboard.second, 650L))
        assertTrue(guard.blocks(tapOnKeyboard.first, tapOnKeyboard.second, 1150L))
        assertFalse(guard.blocks(outsideAboveWindow.first, outsideAboveWindow.second, 1150L))
        assertFalse(guard.blocks(tapOnKeyboard.first, tapOnKeyboard.second, 1700L))
    }

    @Test
    fun `输入法几何变化会重新开始过渡期`() {
        val guard = guard()
        guard.observe(0L, visible = true, region = keyboard)
        guard.observe(600L, visible = true, region = keyboard)
        assertFalse(guard.blocks(outsideAboveWindow.first, outsideAboveWindow.second, 610L))

        val shorter = keyboard.copy(top = 2000)
        guard.observe(620L, visible = true, region = shorter)
        assertTrue(guard.blocks(outsideAboveWindow.first, outsideAboveWindow.second, 800L))
        assertTrue(guard.blocks(640, 2100, 800L))

        guard.observe(1200L, visible = true, region = shorter)
        assertFalse(guard.blocks(outsideAboveWindow.first, outsideAboveWindow.second, 1200L))
        assertFalse(guard.blocks(640, 1900, 1200L))
    }

    @Test
    fun `输入法可见但拿不到区域时整段保持保守`() {
        val guard = guard()
        guard.observe(0L, visible = true, region = null)
        assertTrue(guard.blocks(outsideAboveWindow.first, outsideAboveWindow.second, 400L))
        guard.observe(400L, visible = true, region = null)
        assertTrue(guard.blocks(outsideAboveWindow.first, outsideAboveWindow.second, 700L))
        guard.observe(800L, visible = false, region = null)
        assertFalse(guard.blocks(outsideAboveWindow.first, outsideAboveWindow.second, 1400L))
    }

    @Test
    fun `任务仍在输入法避让态时即使窗口信息缺失也保守拦截`() {
        val guard = guard()
        guard.observe(0L, visible = false, region = null, taskImeActive = true)
        assertTrue(guard.blocks(outsideAboveWindow.first, outsideAboveWindow.second, 200L))
        guard.observe(300L, visible = false, region = null, taskImeActive = true)
        assertTrue(guard.blocks(outsideAboveWindow.first, outsideAboveWindow.second, 500L))
        guard.observe(800L, visible = false, region = null, taskImeActive = false)
        assertFalse(guard.blocks(outsideAboveWindow.first, outsideAboveWindow.second, 1400L))
    }

    @Test
    fun `输入法收起后的过渡期结束即恢复窗外点击`() {
        val guard = guard()
        guard.observe(0L, visible = true, region = keyboard)
        guard.observe(600L, visible = true, region = keyboard)
        guard.observe(700L, visible = false, region = null)

        assertTrue(guard.blocks(outsideAboveWindow.first, outsideAboveWindow.second, 900L))
        guard.observe(1300L, visible = false, region = null)
        assertFalse(guard.blocks(outsideAboveWindow.first, outsideAboveWindow.second, 1300L))
    }

    @Test
    fun `记忆区域过期后不再对外提供`() {
        val guard = guard()
        guard.observe(0L, visible = true, region = keyboard)
        assertTrue(guard.rememberedRegion(900L) == keyboard)
        assertNull(guard.rememberedRegion(1001L))
    }
}
