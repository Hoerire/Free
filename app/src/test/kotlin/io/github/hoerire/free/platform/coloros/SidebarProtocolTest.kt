package io.github.hoerire.free.platform.coloros

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.platform.coloros.sidebar.SidebarProtocol

class SidebarProtocolTest {
    @Test
    fun `只信任目标 uid 与当前协议版本`() {
        assertTrue(SidebarProtocol.isTrustedPeer(1000, 1000, 1))
        val untrusted = listOf(
            Triple(10226, 1000, 1),
            Triple(0, 1000, 1),
            Triple(1000, 1000, 2),
            Triple(-1, -1, 1),
        )
        untrusted.forEach { (sendingUid, expectedUid, version) ->
            val label = "sending=$sendingUid expected=$expectedUid version=$version"
            assertFalse(label, SidebarProtocol.isTrustedPeer(sendingUid, expectedUid, version))
        }
    }

    @Test
    fun `截止时间必须是有限且不超过上限的未来值`() {
        val now = 100L
        val lifetime = 2_000L
        assertTrue(SidebarProtocol.isValidDeadline(2_100L, now, lifetime))
        listOf(100L, 2_101L, Long.MAX_VALUE, Long.MIN_VALUE).forEach { deadline ->
            assertFalse("deadline=$deadline", SidebarProtocol.isValidDeadline(deadline, now, lifetime))
        }
    }

    @Test
    fun `请求 id 必须是规范写法的有界 uuid`() {
        assertTrue(SidebarProtocol.isValidRequestId("017500b2-fc2a-4403-aa28-196cfc137a68"))
        listOf("1-1-1-1-1", "x".repeat(36), "x".repeat(10_000)).forEach { id ->
            assertFalse("长度 ${id.length} 的 id 不该通过", SidebarProtocol.isValidRequestId(id))
        }
    }
}
