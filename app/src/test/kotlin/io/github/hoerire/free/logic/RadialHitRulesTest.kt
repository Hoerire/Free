package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RadialHitRulesTest {
    @Test
    fun `抬手时未选中按是否保持挂起决定去留`() {
        assertEquals(RadialReleaseTarget.KeepOpen, RadialHitRules.releaseTarget(null, 3, keepOpen = true))
        assertEquals(RadialReleaseTarget.Dismiss, RadialHitRules.releaseTarget(null, 3, keepOpen = false))
    }

    @Test
    fun `应用格提交且最后一格打开更多面板`() {
        assertEquals(RadialReleaseTarget.Commit(0), RadialHitRules.releaseTarget(0, 3, keepOpen = true))
        assertEquals(RadialReleaseTarget.Commit(2), RadialHitRules.releaseTarget(2, 3, keepOpen = false))
        assertEquals(RadialReleaseTarget.MorePanel, RadialHitRules.releaseTarget(3, 3, keepOpen = false))
    }

    @Test
    fun `抬手日志的名称只在选中应用格时读取`() {
        var reads = 0
        val label: (Int) -> String? = {
            reads++
            if (it == 1) "日历" else null
        }

        assertEquals("NONE", RadialHitRules.releaseLabel(null, 3, label))
        assertEquals("MORE_PANEL", RadialHitRules.releaseLabel(3, 3, label))
        assertEquals(0, reads)
        assertEquals("日历", RadialHitRules.releaseLabel(1, 3, label))
        assertEquals("APP_0", RadialHitRules.releaseLabel(0, 3, label))
        assertEquals(2, reads)
    }

    @Test
    fun `面板模式与收起途中不算保持挂起`() {
        assertTrue(RadialHitRules.isKeepOpen(true, panelMode = false, dismissing = false))
        assertFalse(RadialHitRules.isKeepOpen(false, panelMode = false, dismissing = false))
        assertFalse(RadialHitRules.isKeepOpen(true, panelMode = true, dismissing = false))
        assertFalse(RadialHitRules.isKeepOpen(true, panelMode = false, dismissing = true))
    }

    @Test
    fun `呼出后 180 毫秒内的点击被忽略`() {
        assertTrue(RadialHitRules.isTapInGrace(179))
        assertFalse(RadialHitRules.isTapInGrace(180))
        assertFalse(RadialHitRules.isTapInGrace(1000))
    }

    @Test
    fun `点选命中半径按屏幕 dp 直算`() {
        assertEquals(350f, RadialHitRules.tapEnterRadius(100, 3.5f), 0f)
    }

    @Test
    fun `逐格震动按 80 毫秒节流`() {
        assertFalse(RadialHitRules.isTickDue(1000, 1079))
        assertTrue(RadialHitRules.isTickDue(1000, 1080))
    }

    @Test
    fun `命中进度只在动画开启且未收起时读取半径曲线`() {
        var reads = 0
        val curve: () -> Float = {
            reads++
            0.42f
        }

        assertEquals(
            1f,
            RadialHitRules.hitProgress(animationsEnabled = false, exiting = false, radialProgress = curve),
            0f,
        )
        assertEquals(
            0f,
            RadialHitRules.hitProgress(animationsEnabled = true, exiting = true, radialProgress = curve),
            0f,
        )
        assertEquals(0, reads)
        assertEquals(
            0.42f,
            RadialHitRules.hitProgress(animationsEnabled = true, exiting = false, radialProgress = curve),
            0f,
        )
        assertEquals(1, reads)
    }
}
