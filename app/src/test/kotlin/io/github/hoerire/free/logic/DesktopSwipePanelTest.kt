package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.radial.DesktopSwipePanelPolicy
import io.github.hoerire.free.logic.radial.DesktopSwipePanelTracker

class DesktopSwipePanelTest {
    private val density = 3f
    private val upPx = DesktopSwipePanelTracker.UP_DP * density
    private val downPx = DesktopSwipePanelTracker.DOWN_DP * density

    private fun trackerAt(y: Float = 1000f, now: Long = 0L): DesktopSwipePanelTracker =
        DesktopSwipePanelTracker().apply { begin(y, now) }

    private fun startBlocked(
        switchActive: Boolean = true,
        overlayPresent: Boolean = false,
        environmentBlockReason: String? = null,
        foregroundInLauncher: Boolean = true,
        fromTouchscreen: Boolean = true,
        singleFinger: Boolean = true,
        inCornerZone: Boolean = false,
    ): String? =
        DesktopSwipePanelPolicy.startBlockReason(
            switchActive = switchActive,
            overlayPresent = overlayPresent,
            environmentBlockReason = environmentBlockReason,
            foregroundInLauncher = foregroundInLauncher,
            fromTouchscreen = fromTouchscreen,
            singleFinger = singleFinger,
            inCornerZone = inCornerZone,
        )

    @Test
    fun `旧版判定参数保持 24dp 两段与 700ms 时限`() {
        assertEquals(24f, DesktopSwipePanelTracker.UP_DP)
        assertEquals(24f, DesktopSwipePanelTracker.DOWN_DP)
        assertEquals(700L, DesktopSwipePanelTracker.FAST_MS)
    }

    @Test
    fun `上滑再折返下滑当帧命中且后续移动与抬手不重复触发`() {
        val tracker = trackerAt()
        assertTrue(tracker.isTracking)
        // 上滑恰好达到 24dp：先进入等待折返，不触发。
        assertFalse(tracker.move(1000f - upPx, 100L, density))
        assertTrue(tracker.isTracking)
        assertFalse(tracker.isTriggered)
        // 从最高点折返下滑恰好 24dp：本帧命中。
        assertTrue(tracker.move(1000f, 200L, density))
        assertTrue(tracker.isTriggered)
        assertFalse(tracker.isTracking)
        // 命中后的后续移动不重复返回 true，状态保持已命中。
        assertFalse(tracker.move(1100f, 250L, density))
        assertFalse(tracker.move(800f, 260L, density))
        assertTrue(tracker.isTriggered)
        // 抬手只清理并返回「本流命中过」，不再给出第二个待执行动作。
        assertTrue(tracker.end())
        assertFalse(tracker.isTriggered)
        assertFalse(tracker.isTracking)
        assertFalse(tracker.move(1200f, 300L, density))
    }

    @Test
    fun `未先上滑或任一段行程不足不触发`() {
        // 只下滑：不算上滑再折返。
        val downwardOnly = trackerAt()
        assertFalse(downwardOnly.move(1100f, 50L, density))
        assertFalse(downwardOnly.move(1200f, 100L, density))
        assertFalse(downwardOnly.isTriggered)
        assertFalse(downwardOnly.end())

        // 上滑不足 24dp：即使下滑再多也不触发。
        val shortUp = trackerAt()
        assertFalse(shortUp.move(1000f - upPx + 1f, 50L, density))
        assertFalse(shortUp.move(1100f, 100L, density))
        assertFalse(shortUp.isTriggered)
        assertFalse(shortUp.end())

        // 上滑够、折返不足 24dp：保持在跟踪中，抬手不消费。
        val shortDown = trackerAt()
        assertFalse(shortDown.move(1000f - upPx, 50L, density))
        assertFalse(shortDown.move(1000f - upPx + downPx - 1f, 100L, density))
        assertTrue(shortDown.isTracking)
        assertFalse(shortDown.isTriggered)
        assertFalse(shortDown.end())
    }

    @Test
    fun `整段超过 700ms 放弃且边界值仍有效`() {
        val slow = trackerAt(now = 0L)
        assertFalse(slow.move(1000f - upPx, 100L, density))
        // 700ms 整段截止，超过则清零，后续折返不再触发。
        assertFalse(slow.move(1000f, 701L, density))
        assertFalse(slow.isTracking)
        assertFalse(slow.move(1000f, 710L, density))
        assertFalse(slow.isTriggered)
        assertFalse(slow.end())

        // 上滑阶段就超时：直接放弃。
        val slowUp = trackerAt(now = 0L)
        assertFalse(slowUp.move(1000f - upPx, 701L, density))
        assertFalse(slowUp.isTracking)
        assertFalse(slowUp.move(1000f, 710L, density))

        // 恰好 700ms 完成：仍算有效（旧判据是 > 700ms 才放弃）。
        val boundary = trackerAt(now = 0L)
        assertFalse(boundary.move(1000f - upPx, 100L, density))
        assertTrue(boundary.move(1000f, 700L, density))
        assertTrue(boundary.isTriggered)
    }

    @Test
    fun `最高点随继续上滑下移并据此计算折返距离`() {
        val tracker = trackerAt()
        assertFalse(tracker.move(950f, 50L, density)) // 上滑不足，最高点 950
        assertFalse(tracker.move(900f, 100L, density)) // 上滑达标，最高点 900
        assertFalse(tracker.move(880f, 150L, density)) // 继续上滑，最高点变为 880
        assertFalse(tracker.move(880f + downPx - 1f, 200L, density)) // 尚未够 24dp
        assertTrue(tracker.isTracking)
        assertTrue(tracker.move(880f + downPx, 250L, density)) // 从最高点 880 折返 24dp
        assertTrue(tracker.isTriggered)
    }

    @Test
    fun `取消与多指取消后不补触发`() {
        val tracker = trackerAt()
        assertFalse(tracker.move(1000f - upPx, 100L, density))
        tracker.cancel()
        assertFalse(tracker.isTracking)
        assertFalse(tracker.isTriggered)
        assertFalse(tracker.move(1000f, 200L, density))
        assertFalse(tracker.isTriggered)
        assertFalse(tracker.end())
    }

    @Test
    fun `起手门禁按优先级放行与拒绝`() {
        assertNull(startBlocked())
        assertEquals("SWITCH_OFF", startBlocked(switchActive = false, overlayPresent = true))
        assertEquals("OVERLAY_PRESENT", startBlocked(overlayPresent = true, environmentBlockReason = "KEYGUARD"))
        assertEquals("ENV_KEYGUARD", startBlocked(environmentBlockReason = "KEYGUARD", foregroundInLauncher = false))
        assertEquals("ENV_KEYBOARD_SHOWN", startBlocked(environmentBlockReason = "KEYBOARD_SHOWN"))
        assertEquals("NOT_LAUNCHER", startBlocked(foregroundInLauncher = false, fromTouchscreen = false))
        assertEquals("NOT_TOUCHSCREEN", startBlocked(fromTouchscreen = false, singleFinger = false))
        assertEquals("NOT_SINGLE_FINGER", startBlocked(singleFinger = false, inCornerZone = true))
        assertEquals("CORNER_ZONE", startBlocked(inCornerZone = true))
    }

    @Test
    fun `非有限密度回退为 1 仍按 dp 判定`() {
        val tracker = trackerAt()
        assertFalse(tracker.move(1000f - DesktopSwipePanelTracker.UP_DP, 100L, 0f))
        assertTrue(tracker.move(1000f, 200L, 0f))
    }
}
