package io.github.hoerire.free.bubble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.bubble.coordinator.BubbleDockState
import io.github.hoerire.free.bubble.coordinator.BubbleDockPolicy
import io.github.hoerire.free.bubble.coordinator.BubbleTimeoutStep
import io.github.hoerire.free.bubble.coordinator.BubbleTimeoutPolicy
import io.github.hoerire.free.bubble.surface.BubbleGeometry

class BubbleDockStateTest {
    @Test
    fun dockedBubbleKeepsHalfVisibleForEveryBubbleSize() {
        // 92dp 设计窗口在任一缩放比例下都必须同步缩放窗口；
        // 贴边把窗口中心放到屏幕边缘，核心圆恰好露出一半。
        val density = 3f
        val screenWidth = 1272
        val designSize = Math.round(BubbleGeometry.VIEW_DP * density)
        for (percent in listOf(60, 80, 100, 120, 140)) {
            val scale = percent / 100f
            val windowSize = BubbleGeometry.windowSizePx(designSize, scale)
            val coreRadius = BubbleGeometry.CORE_RADIUS_DP * density * scale
            assertEquals(Math.round(designSize * scale).toFloat(), windowSize.toFloat())
            for (edge in listOf(-1, 1)) {
                val fraction =
                    BubbleGeometry.dockVisibleFraction(edge, windowSize, screenWidth, coreRadius)
                assertEquals(
                    "scale=" + percent + " edge=" + edge,
                    0.5f,
                    fraction,
                    0.01f,
                )
            }
        }
        // 缩放小于 100% 时窗口不能再退回固定 92dp，否则圆心偏移会让贴边只露约 1/3。
        assertTrue(BubbleGeometry.windowSizePx(designSize, 0.8f) < designSize)
        assertTrue(BubbleGeometry.windowSizePx(designSize, 1.4f) > designSize)
    }

    @Test
    fun autoDockAndManualDockUseSameEdgeAndTargetPosition() {
        val screenWidth = 1272
        val windowSize = 276
        val snap = 156f
        // 靠左/靠右时，自动贴边的最近边判定与手动松手的吸附判定一致。
        for (centerX in listOf(40f, 300f, 636f, 1000f, 1240f)) {
            val autoEdge = BubbleGeometry.nearestDockEdge(centerX, screenWidth)
            val manualEdge = BubbleGeometry.releaseDockEdge(centerX, screenWidth, snap)
            if (manualEdge != null) assertEquals(autoEdge, manualEdge)
            val target =
                BubbleGeometry.dockWindowX(autoEdge, windowSize, screenWidth)
            val expected =
                if (autoEdge < 0) -windowSize / 2 else screenWidth - windowSize / 2
            assertEquals(expected, target)
        }
        assertNull(BubbleGeometry.releaseDockEdge(636f, screenWidth, snap))
        assertEquals(-1, BubbleGeometry.nearestDockEdge(635f, screenWidth))
        assertEquals(1, BubbleGeometry.nearestDockEdge(637f, screenWidth))
    }

    @Test
    fun manualDragThenTimeoutStillDocksAndThenDims() {
        // 手动拖动到中间松手 -> 回到 Floating；拖动不能禁用普通通知的贴边能力。
        var state = BubbleDockState().shown(0)
        state = state.startDrag()
        assertTrue(state.dragging)
        assertEquals(0, state.edge)
        assertFalse(state.dimmed)
        state = state.stopDrag().float()
        assertFalse(state.dragging)
        assertFalse(state.isDocked)

        val dockingAllowed =
            BubbleDockPolicy.dockingAllowed(
                noticeOnly = false,
                isSuggestion = false,
            )
        val steps =
            BubbleTimeoutPolicy.steps(
                dismissOnTimeout = false,
                noticeOnly = false,
                dimOnTimeout = true,
                dockingAllowed = dockingAllowed,
            )
        assertEquals(
            listOf(BubbleTimeoutStep.Dock, BubbleTimeoutStep.Dim),
            steps,
        )
        val edge = BubbleGeometry.nearestDockEdge(300f, 1272)
        state = state.dock(edge)
        assertTrue(state.isDocked)
        assertFalse(state.dimmed)
        state = state.dimAfterDock(edge)
        assertTrue(state.isDocked)
        assertTrue(state.dimmed)
        assertEquals(-1, state.edge)
    }

    @Test
    fun draggingDockedDimmedBubbleClearsDockAndDimState() {
        var state = BubbleDockState().dimAfterDock(1)
        assertTrue(state.isDocked)
        assertTrue(state.dimmed)
        state = state.startDrag()
        assertFalse(state.isDocked)
        assertFalse(state.dimmed)
        assertTrue(state.dragging)
        state = state.stopDrag().float()
        assertEquals(BubbleDockState(edge = 0, dimmed = false, dragging = false), state)
    }

    @Test
    fun dockDisabledFallsBackToDimInPlace() {
        val dockingAllowed =
            BubbleDockPolicy.dockingAllowed(noticeOnly = false, isSuggestion = true)
        assertFalse(dockingAllowed)
        assertEquals(
            listOf(BubbleTimeoutStep.Dim),
            BubbleTimeoutPolicy.steps(
                dismissOnTimeout = false,
                noticeOnly = false,
                dimOnTimeout = true,
                dockingAllowed = dockingAllowed,
            ),
        )
        val state = BubbleDockState().shown(0).dimInPlace()
        assertEquals(0, state.edge)
        assertTrue(state.dimmed)
    }

    @Test
    fun suggestionWithOwnTimeoutDismissesWithoutDocking() {
        // 即时建议有自己的停留时间（10s）且不参与贴边：到点必须直接消失，不能贴边滞留。
        val dockingAllowed =
            BubbleDockPolicy.dockingAllowed(noticeOnly = false, isSuggestion = true)
        assertEquals(
            listOf(BubbleTimeoutStep.Dismiss),
            BubbleTimeoutPolicy.steps(
                dismissOnTimeout = false,
                noticeOnly = false,
                dimOnTimeout = false,
                dockingAllowed = dockingAllowed,
            ),
        )
    }

    @Test
    fun itemPolicyDecidesDockingCapabilityFromCurrentItem() {
        assertTrue(BubbleDockPolicy.dockingAllowed(noticeOnly = false, isSuggestion = false))
        assertFalse(BubbleDockPolicy.dockingAllowed(noticeOnly = true, isSuggestion = false))
        assertFalse(BubbleDockPolicy.dockingAllowed(noticeOnly = false, isSuggestion = true))
        // 同一窗口从即时建议换成普通通知时能力必须恢复为 true（反之必须关闭）。
        assertTrue(BubbleDockPolicy.dockingAllowed(noticeOnly = false, isSuggestion = false))
        assertFalse(BubbleDockPolicy.dockingAllowed(noticeOnly = false, isSuggestion = true))
    }

    @Test
    fun allDockWindowXWritesUseSharedFormula() {
        val windowSize = 221
        val screenWidth = 1272
        assertEquals(-110, BubbleGeometry.dockWindowX(-1, windowSize, screenWidth))
        assertEquals(1272 - 110, BubbleGeometry.dockWindowX(1, windowSize, screenWidth))
        assertEquals(0, BubbleGeometry.dockWindowX(0, windowSize, screenWidth))
    }
}
