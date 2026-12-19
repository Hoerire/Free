package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.sidebar.MorePanelFallbackPolicy
import io.github.hoerire.free.logic.sidebar.MorePanelNativeAvailability

class MorePanelFallbackPolicyTest {

    @Test
    fun `主通道失败后的冷却期内稳定使用内建自绘面板`() {
        val policy = MorePanelFallbackPolicy(cooldownMs = 20_000L)
        assertFalse(policy.preferBuiltIn(1_000L))

        policy.onFallbackToBuiltIn(1_000L)

        assertTrue(policy.preferBuiltIn(1_000L))
        assertTrue(policy.preferBuiltIn(20_999L))
        assertFalse(policy.preferBuiltIn(21_000L))
        assertFalse(policy.preferBuiltIn(60_000L))
    }

    @Test
    fun `原生面板成功显示后立即解除冷却`() {
        val policy = MorePanelFallbackPolicy(cooldownMs = 20_000L)
        policy.onFallbackToBuiltIn(5_000L)
        assertTrue(policy.preferBuiltIn(6_000L))

        policy.onNativeShown()

        assertFalse(policy.preferBuiltIn(6_000L))
        assertFalse(policy.preferBuiltIn(5_000L))
    }

    @Test
    fun `冷却期内再次失败会从当前时刻续期`() {
        val policy = MorePanelFallbackPolicy(cooldownMs = 10_000L)
        policy.onFallbackToBuiltIn(1_000L)
        assertTrue(policy.preferBuiltIn(9_000L))

        policy.onFallbackToBuiltIn(9_000L)

        assertTrue(policy.preferBuiltIn(18_999L))
        assertFalse(policy.preferBuiltIn(19_000L))
    }

    @Test
    fun `重置会清除冷却`() {
        val policy = MorePanelFallbackPolicy(cooldownMs = 20_000L)
        policy.onFallbackToBuiltIn(1_000L)
        assertTrue(policy.preferBuiltIn(2_000L))

        policy.reset()

        assertFalse(policy.preferBuiltIn(2_000L))
    }

    @Test
    fun `关闭冷却时不阻止下一次尝试原生`() {
        val policy = MorePanelFallbackPolicy(cooldownMs = 0L)
        policy.onFallbackToBuiltIn(1_000L)
        assertFalse(policy.preferBuiltIn(1_000L))
        assertFalse(policy.preferBuiltIn(2_000L))
    }

    @Test
    fun `原生已确认可用后重试耗尽也不回退自绘`() {
        // 模拟：原生成功一次并持久化确认，之后即使接连瞬时失败，重试耗尽也只能放弃本次显示。
        val storage = HashMap<String, String>()
        val availability = MorePanelNativeAvailability(
            load = { storage["stamp"] },
            save = { storage["stamp"] = it },
        )
        availability.confirm("stamp-a")
        assertTrue(availability.isConfirmed("stamp-a"))
        assertEquals(
            MorePanelFallbackPolicy.ExhaustedAction.Abandon,
            MorePanelFallbackPolicy.onRetriesExhausted(nativeConfirmed = true),
        )
        // 从未成功过原生的设备才允许回退自绘兜底。
        assertEquals(
            MorePanelFallbackPolicy.ExhaustedAction.BuiltInFallback,
            MorePanelFallbackPolicy.onRetriesExhausted(nativeConfirmed = false),
        )
    }

    @Test
    fun `原生已确认可用时忽略旧冷却不再显示自绘`() {
        assertFalse(MorePanelFallbackPolicy.canUseStickyBuiltIn(nativeConfirmed = true, cooldownActive = true))
        assertTrue(MorePanelFallbackPolicy.canUseStickyBuiltIn(nativeConfirmed = false, cooldownActive = true))
        assertFalse(MorePanelFallbackPolicy.canUseStickyBuiltIn(nativeConfirmed = false, cooldownActive = false))
    }

    @Test
    fun `视觉目标解析未结束时等待而不是直接回退`() {
        assertEquals(
            MorePanelFallbackPolicy.TargetState.Ready,
            MorePanelFallbackPolicy.targetState(targetAvailable = true, resolutionPending = false),
        )
        assertEquals(
            MorePanelFallbackPolicy.TargetState.Pending,
            MorePanelFallbackPolicy.targetState(targetAvailable = false, resolutionPending = true),
        )
        assertEquals(
            MorePanelFallbackPolicy.TargetState.Unavailable,
            MorePanelFallbackPolicy.targetState(targetAvailable = false, resolutionPending = false),
        )
    }
}
