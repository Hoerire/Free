package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.radial.RadialExitMode
import io.github.hoerire.free.logic.radial.RadialExitPolicy
import io.github.hoerire.free.logic.radial.RadialExitFallbackTracker

class RadialExitPolicyTest {
    @Test
    fun `没有可画内容或内容尚未组合时立即收场`() {
        assertEquals(
            RadialExitMode.ImmediateNoContent,
            RadialExitPolicy.exitMode(
                hasDrawableContent = false,
                contentComposed = true,
                animationsEnabled = true,
            ),
        )
        assertEquals(
            RadialExitMode.ImmediateNoContent,
            RadialExitPolicy.exitMode(
                hasDrawableContent = true,
                contentComposed = false,
                animationsEnabled = true,
            ),
        )
    }

    @Test
    fun `内容已组合时按系统动画开关决定是否播退场动画`() {
        assertEquals(
            RadialExitMode.Animated,
            RadialExitPolicy.exitMode(
                hasDrawableContent = true,
                contentComposed = true,
                animationsEnabled = true,
            ),
        )
        assertEquals(
            RadialExitMode.ImmediateNoAnimation,
            RadialExitPolicy.exitMode(
                hasDrawableContent = true,
                contentComposed = true,
                animationsEnabled = false,
            ),
        )
    }

    @Test
    fun `退场兜底等待时长按系统动画缩放换算并加余量`() {
        assertEquals(500L + RadialExitPolicy.FALLBACK_MARGIN_MS, RadialExitPolicy.fallbackDelayMs(500, 1f))
        assertEquals(250L + RadialExitPolicy.FALLBACK_MARGIN_MS, RadialExitPolicy.fallbackDelayMs(500, 0.5f))
        assertEquals(1L + RadialExitPolicy.FALLBACK_MARGIN_MS, RadialExitPolicy.fallbackDelayMs(0, 1f))
    }

    @Test
    fun `动画缩放无效时退场兜底按原始时长计算`() {
        assertEquals(500L + RadialExitPolicy.FALLBACK_MARGIN_MS, RadialExitPolicy.fallbackDelayMs(500, 0f))
        assertEquals(500L + RadialExitPolicy.FALLBACK_MARGIN_MS, RadialExitPolicy.fallbackDelayMs(500, -1f))
        assertEquals(500L + RadialExitPolicy.FALLBACK_MARGIN_MS, RadialExitPolicy.fallbackDelayMs(500, Float.NaN))
    }

    @Test
    fun `退场兜底令牌只允许当前且浮层仍在的到点回调触发一次`() {
        val tracker = RadialExitFallbackTracker()
        val first = tracker.arm()
        assertTrue(tracker.isCurrent(first, overlayStillPresent = true))
        // 同一次布置只触发一次。
        assertFalse(tracker.isCurrent(first, overlayStillPresent = true))
    }

    @Test
    fun `浮层移除或重新布置后旧退场兜底令牌失效`() {
        val tracker = RadialExitFallbackTracker()
        val first = tracker.arm()
        tracker.cancel()
        assertFalse(tracker.isCurrent(first, overlayStillPresent = true))

        val second = tracker.arm()
        val third = tracker.arm()
        assertNotEquals(second, third)
        assertFalse(tracker.isCurrent(second, overlayStillPresent = true))
        assertTrue(tracker.isCurrent(third, overlayStillPresent = true))
    }

    @Test
    fun `目标浮层已不在时退场兜底令牌不触发`() {
        val tracker = RadialExitFallbackTracker()
        val token = tracker.arm()
        assertFalse(tracker.isCurrent(token, overlayStillPresent = false))
    }
}
