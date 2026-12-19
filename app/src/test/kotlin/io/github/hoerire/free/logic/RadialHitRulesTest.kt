package io.github.hoerire.free.logic

import io.github.hoerire.free.gesture.CornerSide
import io.github.hoerire.free.gesture.RadialGeometry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.radial.RadialReleaseTarget
import io.github.hoerire.free.logic.radial.RadialTouchRegionAction
import io.github.hoerire.free.logic.radial.RadialHitRules
import io.github.hoerire.free.logic.radial.RadialSelectionTracker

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
    fun `保持挂起时入场放行之前的抬手不提交扫过的格子`() {
        assertEquals(
            RadialReleaseTarget.KeepOpen,
            RadialHitRules.gestureReleaseTarget(0, 3, keepOpen = true, entrySettled = false),
        )
        assertEquals(
            RadialReleaseTarget.KeepOpen,
            RadialHitRules.gestureReleaseTarget(2, 3, keepOpen = true, entrySettled = false),
        )
        assertEquals(
            RadialReleaseTarget.KeepOpen,
            RadialHitRules.gestureReleaseTarget(3, 3, keepOpen = true, entrySettled = false),
        )
    }

    @Test
    fun `保持挂起时入场放行之后的抬手照常提交`() {
        assertEquals(
            RadialReleaseTarget.Commit(0),
            RadialHitRules.gestureReleaseTarget(0, 3, keepOpen = true, entrySettled = true),
        )
        assertEquals(
            RadialReleaseTarget.MorePanel,
            RadialHitRules.gestureReleaseTarget(3, 3, keepOpen = true, entrySettled = true),
        )
        assertEquals(
            RadialReleaseTarget.KeepOpen,
            RadialHitRules.gestureReleaseTarget(null, 3, keepOpen = true, entrySettled = true),
        )
        assertEquals(
            RadialReleaseTarget.KeepOpen,
            RadialHitRules.gestureReleaseTarget(null, 3, keepOpen = true, entrySettled = false),
        )
    }

    @Test
    fun `保持挂起关闭时入场是否放行都不改变抬手处置`() {
        for (entrySettled in listOf(false, true)) {
            assertEquals(
                RadialReleaseTarget.Commit(0),
                RadialHitRules.gestureReleaseTarget(0, 3, keepOpen = false, entrySettled = entrySettled),
            )
            assertEquals(
                RadialReleaseTarget.MorePanel,
                RadialHitRules.gestureReleaseTarget(3, 3, keepOpen = false, entrySettled = entrySettled),
            )
            assertEquals(
                RadialReleaseTarget.Dismiss,
                RadialHitRules.gestureReleaseTarget(null, 3, keepOpen = false, entrySettled = entrySettled),
            )
        }
    }

    @Test
    fun `快速滑动在入场放行之前扫过的格子不随抬手提交`() {
        val layout =
            RadialGeometry.layout(
                side = CornerSide.Right,
                width = 400f,
                height = 800f,
                radius = 100f,
                itemCount = 4,
            )
        val tracker = RadialSelectionTracker(debug = {})
        // 快速一划：菜单只展开三成，图标还挤在底角，手指从挤在一起的图标上扫过。
        val swept = layout.itemCenters[0]
        tracker.update(
            layout = layout,
            x = layout.origin.x + (swept.x - layout.origin.x) * SWEPT_PROGRESS,
            y = layout.origin.y + (swept.y - layout.origin.y) * SWEPT_PROGRESS,
            enterRadius = 50f,
            keepRadius = 0f,
            hitProgress = { SWEPT_PROGRESS },
            entrySettled = false,
            labelOf = { null },
            nowUptimeMs = { 0L },
            onInwardCancel = {},
            tick = {},
        )

        // 入场未放行时选中格照样被记下，抬手处置拿到的正是这一格。
        assertEquals(0, tracker.selectedIndex)
        assertEquals(
            RadialReleaseTarget.KeepOpen,
            RadialHitRules.gestureReleaseTarget(
                tracker.selectedIndex,
                appCount = 3,
                keepOpen = true,
                entrySettled = false,
            ),
        )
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
    fun `静默窗口按事件时间相对菜单显示时刻判定`() {
        // 触摸窗口晚于菜单显示才挂上，系统补成的 tap 可能保留更早的事件时间戳，差值为负同样在窗口内。
        assertTrue(RadialHitRules.isTapInGraceAt(999, 1000))
        assertTrue(RadialHitRules.isTapInGraceAt(1000, 1000))
        assertTrue(RadialHitRules.isTapInGraceAt(1179, 1000))
        assertFalse(RadialHitRules.isTapInGraceAt(1180, 1000))
        assertFalse(RadialHitRules.isTapInGraceAt(2000, 1000))
    }

    @Test
    fun `触摸窗口入场放行前的抬手按保持挂起决定保留还是取消`() {
        for (inGrace in listOf(false, true)) {
            var reads = 0
            val selection: () -> Int? = {
                reads++
                0
            }
            assertEquals(
                RadialTouchRegionAction.KeepOpenEarly,
                RadialHitRules.touchRegionReleaseAction(
                    keepOpen = true,
                    entrySettled = false,
                    inGrace = inGrace,
                    selection = selection,
                ),
            )
            assertEquals(
                RadialTouchRegionAction.CancelEarly,
                RadialHitRules.touchRegionReleaseAction(
                    keepOpen = false,
                    entrySettled = false,
                    inGrace = inGrace,
                    selection = selection,
                ),
            )
            // 入场未放行时选中格一律不参与处置，也不应触发浮层的命中更新。
            assertEquals(0, reads)
        }
    }

    @Test
    fun `触摸窗口静默窗口内的抬手被忽略且不读取选中格`() {
        for (keepOpen in listOf(false, true)) {
            var reads = 0
            val selection: () -> Int? = {
                reads++
                2
            }
            assertEquals(
                RadialTouchRegionAction.IgnoreGrace,
                RadialHitRules.touchRegionReleaseAction(
                    keepOpen = keepOpen,
                    entrySettled = true,
                    inGrace = true,
                    selection = selection,
                ),
            )
            assertEquals(0, reads)
        }
    }

    @Test
    fun `触摸窗口放行后的点选按是否选中决定关闭空白或提交`() {
        var reads = 0
        val app: () -> Int? = {
            reads++
            0
        }
        assertEquals(
            RadialTouchRegionAction.Release,
            RadialHitRules.touchRegionReleaseAction(
                keepOpen = true,
                entrySettled = true,
                inGrace = false,
                selection = app,
            ),
        )
        assertEquals(1, reads)
        assertEquals(
            RadialTouchRegionAction.Release,
            RadialHitRules.touchRegionReleaseAction(
                keepOpen = false,
                entrySettled = true,
                inGrace = false,
                selection = { 3 },
            ),
        )
        var blankReads = 0
        val blank: () -> Int? = {
            blankReads++
            null
        }
        assertEquals(
            RadialTouchRegionAction.CloseBlank,
            RadialHitRules.touchRegionReleaseAction(
                keepOpen = true,
                entrySettled = true,
                inGrace = false,
                selection = blank,
            ),
        )
        assertEquals(
            RadialTouchRegionAction.CloseBlank,
            RadialHitRules.touchRegionReleaseAction(
                keepOpen = false,
                entrySettled = true,
                inGrace = false,
                selection = blank,
            ),
        )
        assertEquals(2, blankReads)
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

    /** 快速滑动测试里的展开进度：图标还挤在底角。 */
    private companion object {
        const val SWEPT_PROGRESS = 0.3f
    }
}
