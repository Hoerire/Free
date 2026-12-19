package io.github.hoerire.free.logic

import io.github.hoerire.free.logic.sidebar.AllAppsEndpointGate.Pulse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.sidebar.AllAppsEndpointGate

/** 更多面板会话准入判定的纯逻辑：开窗与提交的前置条件、脉冲的处置顺序与环境许可的组成。 */
class AllAppsEndpointGateTest {
    private val calls = ArrayList<String>()

    private fun trace(name: String, value: Boolean): Boolean {
        calls.add(name)
        return value
    }

    private fun open(
        sessionDeadline: Long = SESSION_DEADLINE_MS,
        now: Long = NOW_MS,
        requestDeadlineValid: Boolean = true,
        environmentAllowed: Boolean = true,
        sidebarHidden: Boolean = true,
    ): Boolean =
        AllAppsEndpointGate.canOpen(
            sessionDeadline = sessionDeadline,
            now = now,
            requestDeadlineValid = { trace("requestDeadline", requestDeadlineValid) },
            environmentAllowed = { trace("environment", environmentAllowed) },
            sidebarHidden = { trace("sidebar", sidebarHidden) },
        )

    private fun commit(
        sessionDeadline: Long = SESSION_DEADLINE_MS,
        now: Long = NOW_MS,
        environmentAllowed: Boolean = true,
        windowShown: Boolean = true,
    ): Boolean =
        AllAppsEndpointGate.canCommit(
            sessionDeadline = sessionDeadline,
            now = now,
            environmentAllowed = { trace("environment", environmentAllowed) },
            windowShown = { trace("window", windowShown) },
        )

    private fun pulse(environmentAllowed: Boolean = true, live: Boolean = false, expired: Boolean = false): Pulse =
        AllAppsEndpointGate.pulse(
            environmentAllowed = { trace("environment", environmentAllowed) },
            live = { trace("live", live) },
            expired = { trace("expired", expired) },
        )

    private fun environmentAllowed(
        gestureAllowed: Boolean = true,
        userForeground: Boolean = true,
        unlocked: Boolean = true,
        sidebarEnabled: Boolean = true,
    ): Boolean =
        AllAppsEndpointGate.environmentAllowed(
            gestureAllowed = { trace("gesture", gestureAllowed) },
            userForeground = { trace("user", userForeground) },
            unlocked = { trace("unlocked", unlocked) },
            sidebarEnabled = { trace("sidebar", sidebarEnabled) },
        )

    @Test
    fun `四项前置条件都成立才能开窗`() {
        assertTrue(open())
        assertEquals(listOf("requestDeadline", "environment", "sidebar"), calls)
    }

    @Test
    fun `会话已到期时不开窗 其余三项都不读取`() {
        assertFalse(open(now = SESSION_DEADLINE_MS))
        assertEquals(emptyList<String>(), calls)
    }

    @Test
    fun `会话期限未过才读取请求期限 请求期限无效时不读取环境与侧栏状态`() {
        assertTrue(open(now = SESSION_DEADLINE_MS - 1))
        assertEquals(listOf("requestDeadline", "environment", "sidebar"), calls)
        calls.clear()
        assertFalse(open(requestDeadlineValid = false))
        assertEquals(listOf("requestDeadline"), calls)
    }

    @Test
    fun `环境不允许时开窗被拒 且不读取侧栏状态`() {
        assertFalse(open(environmentAllowed = false))
        assertEquals(listOf("requestDeadline", "environment"), calls)
    }

    @Test
    fun `原生侧栏未收起时开窗被拒`() {
        assertFalse(open(sidebarHidden = false))
        assertEquals(listOf("requestDeadline", "environment", "sidebar"), calls)
    }

    @Test
    fun `提交要求会话未到期 环境允许且窗口在显示 读取保持短路`() {
        assertTrue(commit())
        assertEquals(listOf("environment", "window"), calls)
        calls.clear()
        assertFalse(commit(now = SESSION_DEADLINE_MS))
        assertEquals(emptyList<String>(), calls)
        calls.clear()
        assertFalse(commit(environmentAllowed = false))
        assertEquals(listOf("environment"), calls)
        calls.clear()
        assertFalse(commit(windowShown = false))
        assertEquals(listOf("environment", "window"), calls)
    }

    @Test
    fun `环境不允许时脉冲按中止处置 且不读取会话阶段与时钟`() {
        assertEquals(Pulse.Abort, pulse(environmentAllowed = false))
        assertEquals(listOf("environment"), calls)
    }

    @Test
    fun `已提交的会话不再推进 且不读取时钟`() {
        assertEquals(Pulse.Hold, pulse(live = true, expired = true))
        assertEquals(listOf("environment", "live"), calls)
    }

    @Test
    fun `会话超过期限时脉冲按已清理处置`() {
        assertEquals(Pulse.Clean, pulse(expired = true))
        assertEquals(listOf("environment", "live", "expired"), calls)
    }

    @Test
    fun `其余会话继续推进`() {
        assertEquals(Pulse.Promote, pulse())
        assertEquals(listOf("environment", "live", "expired"), calls)
    }

    @Test
    fun `环境许可由手势环境 前台用户 未锁屏与侧边栏开关依次组成`() {
        assertTrue(environmentAllowed())
        assertEquals(listOf("gesture", "user", "unlocked", "sidebar"), calls)
    }

    @Test
    fun `环境许可的前一项不成立时后一项不读取`() {
        assertFalse(environmentAllowed(gestureAllowed = false))
        assertEquals(listOf("gesture"), calls)
        calls.clear()
        assertFalse(environmentAllowed(userForeground = false))
        assertEquals(listOf("gesture", "user"), calls)
        calls.clear()
        assertFalse(environmentAllowed(unlocked = false))
        assertEquals(listOf("gesture", "user", "unlocked"), calls)
        calls.clear()
        assertFalse(environmentAllowed(sidebarEnabled = false))
        assertEquals(listOf("gesture", "user", "unlocked", "sidebar"), calls)
    }

    private companion object {
        const val NOW_MS = 1_000L
        const val SESSION_DEADLINE_MS = 2_000L
    }
}
