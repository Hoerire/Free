package io.github.hoerire.free.window

import io.github.hoerire.free.window.radial.AllAppsActionHandoff.Action
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.window.radial.AllAppsActionHandoff

/**
 * 「全部应用」面板的一次选择只执行一次：应用立即执行，取屏类要等面板隐藏，取消后不再补执行。
 */
class AllAppsActionHandoffTest {
    private fun handoff() = AllAppsActionHandoff()

    @Test
    fun `退场期间启动的应用不会在退场结束时重复启动`() {
        val session = handoff()
        assertEquals(Action.ExecuteNow, session.select(false))
        assertEquals("同一次选择只认第一条消息", Action.Ignore, session.select(false))
        assertFalse(session.hidden())
    }

    @Test
    fun `取屏工具等隐藏帧且只执行一次`() {
        val session = handoff()
        assertEquals(Action.ExecuteWhenHidden, session.select(true))
        assertEquals(Action.Ignore, session.select(true))
        assertTrue("隐藏帧到点才执行", session.hidden())
        assertFalse("隐藏帧只交付一次", session.hidden())
    }

    @Test
    fun `退场途中锁屏或切换用户会撤销待执行工具`() {
        val session = handoff()
        session.select(true)
        session.cancel()
        assertFalse(session.hidden())
        assertEquals(Action.Ignore, session.select(false))
    }
}
