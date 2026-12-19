package io.github.hoerire.free.logic

import io.github.hoerire.free.logic.sidebar.SidebarClientBindGate.Handshake
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import io.github.hoerire.free.logic.sidebar.SidebarClientBindGate

class SidebarClientBindGateTest {
    private var toggleReads = 0
    private var uidReads = 0

    private val toggleOn = { toggleReads++; 1 }
    private val uid = { uidReads++; 10234 }

    @Test
    fun `握手时用户不在前台直接放弃且不读取总开关`() {
        val result = SidebarClientBindGate.handshake(uid = 10234, userForeground = false, toggle = toggleOn)

        assertSame(Handshake.UserNotForeground, result)
        assertEquals(0, toggleReads)
    }

    @Test
    fun `握手时侧边栏身份未解析出来按已清理结束`() {
        val result = SidebarClientBindGate.handshake(uid = null, userForeground = true, toggle = toggleOn)

        assertEquals(Handshake.Unavailable(toggle = 1, uid = null), result)
    }

    @Test
    fun `握手时总开关关闭按已清理结束`() {
        val result = SidebarClientBindGate.handshake(uid = 10234, userForeground = true, toggle = { 0 })

        assertEquals(Handshake.Unavailable(toggle = 0, uid = 10234), result)
    }

    @Test
    fun `握手时总开关读取失败也按关闭处理`() {
        val result = SidebarClientBindGate.handshake(uid = 10234, userForeground = true, toggle = { -1 })

        assertEquals(Handshake.Unavailable(toggle = -1, uid = 10234), result)
    }

    @Test
    fun `握手时身份与总开关都满足才继续绑定`() {
        val result = SidebarClientBindGate.handshake(uid = 10234, userForeground = true, toggle = toggleOn)

        assertEquals(Handshake.Ready(10234), result)
        assertEquals(1, toggleReads)
    }

    @Test
    fun `常驻绑定在用户不在前台时不解析身份也不读取总开关`() {
        assertNull(SidebarClientBindGate.keepAlive(userForeground = false, uid = uid, toggle = toggleOn))

        assertEquals(0, uidReads)
        assertEquals(0, toggleReads)
    }

    @Test
    fun `常驻绑定在身份未解析出来时不读取总开关`() {
        val result = SidebarClientBindGate.keepAlive(userForeground = true, uid = { null }, toggle = toggleOn)

        assertNull(result)
        assertEquals(0, toggleReads)
    }

    @Test
    fun `常驻绑定在总开关关闭时不绑定`() {
        val result = SidebarClientBindGate.keepAlive(userForeground = true, uid = uid, toggle = { 0 })

        assertNull(result)
        assertEquals(1, uidReads)
    }

    @Test
    fun `常驻绑定在环境满足时返回侧边栏身份`() {
        val result = SidebarClientBindGate.keepAlive(userForeground = true, uid = uid, toggle = toggleOn)

        assertEquals(10234, result)
        assertEquals(1, uidReads)
        assertEquals(1, toggleReads)
    }

    @Test
    fun `未解析出身份时日志码的 uid 写占位值`() {
        assertEquals("SIDEBAR_PREP_SKIP_TOGGLE0_UID-1", SidebarClientBindGate.unavailableCode(toggle = 0, uid = null))
        assertEquals(
            "SIDEBAR_PREP_SKIP_TOGGLE-1_UID10234",
            SidebarClientBindGate.unavailableCode(toggle = -1, uid = 10234),
        )
    }
}
