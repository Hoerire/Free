package io.github.hoerire.free.logic

import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.config.PredictiveBackMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.radial.PredictiveBackDesktopTracker
import io.github.hoerire.free.logic.radial.PredictiveBackSwipeTracker

class PredictiveBackSwipeTrackerTest {
    private val density = 3f
    private val threshold = 50f * density

    private fun trackerAt(x: Float, y: Float, mode: PredictiveBackMode): PredictiveBackSwipeTracker =
        PredictiveBackSwipeTracker().apply {
            start(x, y, now = 0L, leftEdge = true, arm = true)
        }

    @Test
    fun `上滑按更短阈值命中切窗`() {
        val tracker = trackerAt(1000f, 1000f, PredictiveBackMode.ZoomUpMoreDown)
        val step = tracker.move(
            x = 1000f,
            y = 930f,
            now = 10L,
            mode = PredictiveBackMode.ZoomUpMoreDown,
            thresholdPx = threshold,
            density = density,
        )
        assertEquals(ModulePreferences.ACTION_PREDICTIVE_BACK_ZOOM, step.action)
        assertTrue(step.delta < 0f)
    }

    @Test
    fun `下拉经过采样与角度约束后命中更多面板`() {
        val mode = PredictiveBackMode.ZoomUpMoreDown
        val tracker = trackerAt(1000f, 1000f, mode)
        val first = tracker.move(1000f, 1100f, 60L, mode, threshold, density)
        assertNull(first.action)
        val second = tracker.move(1000f, 1200f, 70L, mode, threshold, density)
        assertEquals(ModulePreferences.ACTION_PREDICTIVE_BACK_MORE_PANEL, second.action)
    }

    @Test
    fun `下拉斜滑被角度约束拒绝`() {
        val mode = PredictiveBackMode.ZoomUpMoreDown
        val tracker = trackerAt(1000f, 1000f, mode)
        // 先拉出横向位移再斜向下，整段位移明显偏离竖直。
        val first = tracker.move(1300f, 1150f, 60L, mode, threshold, density)
        assertNull(first.action)
        val second = tracker.move(1350f, 1300f, 70L, mode, threshold, density)
        assertNull(second.action)
        assertTrue(second.angleRejected)
    }

    @Test
    fun `单向方案忽略未选中的方向`() {
        val mode = PredictiveBackMode.OnlyDownMore
        val tracker = trackerAt(1000f, 1000f, mode)
        val up = tracker.move(1000f, 800f, 10L, mode, threshold, density)
        assertNull(up.action)
        val sample = tracker.move(1000f, 1100f, 60L, mode, threshold, density)
        assertNull(sample.action)
        val down = tracker.move(1000f, 1200f, 70L, mode, threshold, density)
        assertEquals(ModulePreferences.ACTION_PREDICTIVE_BACK_MORE_PANEL, down.action)
    }

    @Test
    fun `跟随系统不产生动作`() {
        val mode = PredictiveBackMode.Disabled
        val tracker = trackerAt(1000f, 1000f, mode)
        val step = tracker.move(1000f, 800f, 10L, mode, threshold, density)
        assertNull(step.action)
    }

    @Test
    fun `桌面返回手势越过阈值当帧触发且后续移动与抬手不重复触发`() {
        val settings = ModuleSettingsSnapshot(
            enabled = true,
            predictiveBackMode = PredictiveBackMode.ZoomUpMoreDown,
            predictiveBackDesktop = true,
        )
        assertTrue(settings.predictiveBackDesktopEffective)
        val tracker = PredictiveBackDesktopTracker()
        tracker.begin(10f, 1000f, leftEdge = true)
        assertTrue(tracker.isActive)
        // 还没向内滑够：不跟踪、不触发。
        assertNull(tracker.move(20f, 800f, 10L, settings, density))
        assertFalse(tracker.isTriggered)
        // 向内滑够 16dp：转为跟踪，把当前位置当作手势起点。
        assertNull(tracker.move(60f, 1000f, 20L, settings, density))
        assertTrue(tracker.isTracking)
        // 越过阈值的那一帧直接返回动作：调用方立即执行，不等抬手。
        val trigger = tracker.move(60f, 900f, 30L, settings, density)
        assertEquals(ModulePreferences.ACTION_PREDICTIVE_BACK_ZOOM, trigger?.action)
        assertEquals(true, trigger?.leftEdge)
        assertEquals(60, trigger?.x?.toInt())
        assertEquals(900, trigger?.y?.toInt())
        assertTrue(tracker.isTriggered)
        assertFalse(tracker.isTracking)
        assertEquals(trigger, tracker.trigger)
        // 触发后的移动不再产生第二个动作，状态保持已触发。
        assertNull(tracker.move(60f, 950f, 40L, settings, density))
        assertNull(tracker.move(60f, 700f, 50L, settings, density))
        assertTrue(tracker.isTriggered)
        assertEquals(trigger, tracker.trigger)
        // 抬手只清理本次流（返回 true 表示本流命中过），不会再给出第二个待执行动作。
        assertTrue(tracker.end())
        assertNull(tracker.trigger)
        assertFalse(tracker.isTriggered)
        assertFalse(tracker.isActive)
        // 已抬手后再来的移动不会触发（新一次手势要从 begin 重新开始）。
        assertNull(tracker.move(60f, 1200f, 70L, settings, density))
        assertFalse(tracker.isTriggered)
    }

    @Test
    fun `越阈前取消或多指按下不再触发`() {
        val settings = ModuleSettingsSnapshot(
            enabled = true,
            predictiveBackMode = PredictiveBackMode.ZoomUpMoreDown,
            predictiveBackDesktop = true,
        )
        val tracker = PredictiveBackDesktopTracker()
        tracker.begin(10f, 1000f, leftEdge = true)
        assertNull(tracker.move(60f, 1000f, 20L, settings, density))
        assertTrue(tracker.isTracking)
        tracker.cancel()
        assertFalse(tracker.isActive)
        assertFalse(tracker.isTriggered)
        assertNull(tracker.trigger)
        // 取消后的后续移动不会补触发。
        assertNull(tracker.move(60f, 1200f, 70L, settings, density))
        assertFalse(tracker.isTriggered)
        assertFalse(tracker.end())
    }

    @Test
    fun `越阈触发后取消只清理且不再补触发`() {
        val settings = ModuleSettingsSnapshot(
            enabled = true,
            predictiveBackMode = PredictiveBackMode.ZoomUpMoreDown,
            predictiveBackDesktop = true,
        )
        val tracker = PredictiveBackDesktopTracker()
        tracker.begin(10f, 1000f, leftEdge = true)
        assertNull(tracker.move(60f, 1000f, 20L, settings, density))
        val trigger = tracker.move(60f, 1200f, 70L, settings, density)
        assertEquals(ModulePreferences.ACTION_PREDICTIVE_BACK_MORE_PANEL, trigger?.action)
        assertEquals(trigger, tracker.trigger)
        assertTrue(tracker.isTriggered)
        // 触发后多指按下 / 系统取消：动作已在命中当帧执行，这里只清理状态。
        tracker.cancel()
        assertNull(tracker.trigger)
        assertFalse(tracker.isTriggered)
        assertFalse(tracker.isActive)
        assertFalse(tracker.end())
        // 同一流被取消后继续来的移动也不会补触发。
        assertNull(tracker.move(60f, 1400f, 80L, settings, density))
        assertFalse(tracker.isTriggered)
    }

    @Test
    fun `右边缘内滑同样当帧触发`() {
        val settings = ModuleSettingsSnapshot(
            enabled = true,
            predictiveBackMode = PredictiveBackMode.ZoomDownMoreUp,
            predictiveBackDesktop = true,
        )
        val tracker = PredictiveBackDesktopTracker()
        tracker.begin(1070f, 1000f, leftEdge = false)
        assertNull(tracker.move(1020f, 1000f, 10L, settings, density))
        val trigger = tracker.move(1020f, 900f, 20L, settings, density)
        // 上滑对应「更多」。
        assertEquals(ModulePreferences.ACTION_PREDICTIVE_BACK_MORE_PANEL, trigger?.action)
        assertEquals(false, trigger?.leftEdge)
        assertTrue(tracker.isTriggered)
        assertTrue(tracker.end())
        assertNull(tracker.trigger)
    }

    @Test
    fun `候选未命中时抬手不消费事件`() {
        val tracker = PredictiveBackDesktopTracker()
        tracker.begin(10f, 1000f, leftEdge = true)
        assertFalse(tracker.end())
        assertFalse(tracker.isActive)
        assertFalse(tracker.isTriggered)
    }
}
