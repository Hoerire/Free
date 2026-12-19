package io.github.hoerire.free.logic

import io.github.hoerire.free.logic.window.FloatHandleWhiteBarAction.Apply
import io.github.hoerire.free.logic.window.FloatHandleWhiteBarAction.None
import io.github.hoerire.free.logic.window.FloatHandleWhiteBarAction.Restore
import io.github.hoerire.free.logic.window.FloatHandleWhiteBarRules.MODE_FREE
import io.github.hoerire.free.logic.window.FloatHandleWhiteBarRules.MODE_FULL
import io.github.hoerire.free.logic.window.FloatHandleWhiteBarRules.MODE_HALF
import io.github.hoerire.free.logic.window.FloatHandleWhiteBarRules.MODE_NONE
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.window.FloatHandleWhiteBarRules

class FloatHandleWhiteBarRulesTest {

    @Test
    fun activeNeedsSupportedRomAndSwitchOn() {
        assertTrue(FloatHandleWhiteBarRules.active(supported = true, settingOn = { true }))
        assertFalse(FloatHandleWhiteBarRules.active(supported = true, settingOn = { false }))
        assertFalse(FloatHandleWhiteBarRules.active(supported = false, settingOn = { true }))
    }

    @Test
    fun unsupportedRomSkipsSettingRead() {
        var reads = 0
        assertFalse(FloatHandleWhiteBarRules.active(supported = false, settingOn = { reads++; true }))
        assertEquals(0, reads)
    }

    @Test
    fun systemModeValuesMatchHost() {
        assertEquals(8, MODE_NONE)
        assertEquals(2, MODE_FULL)
        assertEquals(4, MODE_HALF)
        assertEquals(16, MODE_FREE)
    }

    @Test
    fun onlyHalfHiddenModeIsCollapsed() {
        assertTrue(FloatHandleWhiteBarRules.isHalfHidden(MODE_HALF))
        assertFalse(FloatHandleWhiteBarRules.isHalfHidden(MODE_FULL))
        assertFalse(FloatHandleWhiteBarRules.isHalfHidden(MODE_FREE))
        assertFalse(FloatHandleWhiteBarRules.isHalfHidden(null))
    }

    @Test
    fun settleLeavesDraggingViewToSystem() {
        assertEquals(None, FloatHandleWhiteBarRules.settle(active = true, dragging = true, mode = MODE_HALF))
        assertEquals(None, FloatHandleWhiteBarRules.settle(active = false, dragging = true, mode = MODE_FULL))
    }

    @Test
    fun settleRestoresAndForgetsWhenInactive() {
        assertEquals(
            Restore(MODE_HALF, clear = true),
            FloatHandleWhiteBarRules.settle(active = false, dragging = false, mode = MODE_HALF),
        )
        assertEquals(
            Restore(MODE_FULL, clear = true),
            FloatHandleWhiteBarRules.settle(active = false, dragging = false, mode = MODE_FULL),
        )
    }

    @Test
    fun settleAppliesBarAndRepositionsWhenCollapsed() {
        assertEquals(Apply(reposition = true), FloatHandleWhiteBarRules.settle(active = true, dragging = false, mode = MODE_HALF))
    }

    @Test
    fun settleRestoresNativeLookInOtherModes() {
        for (mode in listOf(MODE_FULL, MODE_FREE, MODE_NONE)) {
            assertEquals(Restore(mode, clear = false), FloatHandleWhiteBarRules.settle(active = true, dragging = false, mode = mode))
        }
    }

    @Test
    fun expandingRestoresNativeLookBeforeAnimation() {
        val decision = FloatHandleWhiteBarRules.beforeAnimateToMode(toMode = MODE_FULL, dragging = { error("拖动状态不应读取") })
        assertEquals(Restore(MODE_FULL, clear = false), decision)
    }

    @Test
    fun collapsingAppliesBarWithoutReposition() {
        assertEquals(Apply(reposition = false), FloatHandleWhiteBarRules.beforeAnimateToMode(toMode = MODE_HALF, dragging = { false }))
    }

    @Test
    fun collapsingWhileDraggingIsLeftToSystem() {
        assertEquals(None, FloatHandleWhiteBarRules.beforeAnimateToMode(toMode = MODE_HALF, dragging = { true }))
    }

    @Test
    fun animatingToOtherModesDoesNothing() {
        assertEquals(None, FloatHandleWhiteBarRules.beforeAnimateToMode(toMode = MODE_FREE, dragging = { error("拖动状态不应读取") }))
        assertEquals(None, FloatHandleWhiteBarRules.beforeAnimateToMode(toMode = MODE_NONE, dragging = { error("拖动状态不应读取") }))
    }

    @Test
    fun optionRefreshAppliesBarWhenCollapsedAndIdle() {
        assertEquals(Apply(reposition = true), FloatHandleWhiteBarRules.afterOptionRefreshed(dragging = { false }, mode = { MODE_HALF }))
    }

    @Test
    fun optionRefreshSkipsDraggingViewWithoutReadingMode() {
        var modeReads = 0
        val decision = FloatHandleWhiteBarRules.afterOptionRefreshed(dragging = { true }, mode = { modeReads++; MODE_HALF })
        assertEquals(None, decision)
        assertEquals(0, modeReads)
    }

    @Test
    fun optionRefreshSkipsViewThatIsNotCollapsed() {
        assertEquals(None, FloatHandleWhiteBarRules.afterOptionRefreshed(dragging = { false }, mode = { MODE_FULL }))
    }

    @Test
    fun switchingOffRestoresEvenWhileDragging() {
        var dragReads = 0
        val decision =
            FloatHandleWhiteBarRules.onSettingChanged(active = false, mode = MODE_HALF, dragging = { dragReads++; true })
        assertEquals(Restore(MODE_HALF, clear = true), decision)
        assertEquals(0, dragReads)
    }

    @Test
    fun switchingOnAppliesBarToCollapsedView() {
        assertEquals(
            Apply(reposition = true),
            FloatHandleWhiteBarRules.onSettingChanged(active = true, mode = MODE_HALF, dragging = { false }),
        )
    }

    @Test
    fun switchingOnSkipsDraggingOrExpandedView() {
        assertEquals(None, FloatHandleWhiteBarRules.onSettingChanged(active = true, mode = MODE_HALF, dragging = { true }))
        var dragReads = 0
        assertEquals(None, FloatHandleWhiteBarRules.onSettingChanged(active = true, mode = MODE_FULL, dragging = { dragReads++; false }))
        assertEquals(0, dragReads)
    }

    @Test
    fun verticalScrollNeedsNonZeroDyAtLeastAsLargeAsDx() {
        assertTrue(FloatHandleWhiteBarRules.isVerticalScroll(dx = 0f, dy = 10f))
        assertTrue(FloatHandleWhiteBarRules.isVerticalScroll(dx = 10f, dy = 10f))
        assertTrue(FloatHandleWhiteBarRules.isVerticalScroll(dx = -3f, dy = -10f))
        assertFalse(FloatHandleWhiteBarRules.isVerticalScroll(dx = 10f, dy = 0f))
        assertFalse(FloatHandleWhiteBarRules.isVerticalScroll(dx = 0f, dy = 0f))
        assertFalse(FloatHandleWhiteBarRules.isVerticalScroll(dx = 5f, dy = -3f))
    }

    @Test
    fun scrollStartIsWrittenOnlyWhenNotAlreadyScrolling() {
        assertTrue(FloatHandleWhiteBarRules.needsScrollStart(null))
        assertTrue(FloatHandleWhiteBarRules.needsScrollStart(0))
        assertFalse(FloatHandleWhiteBarRules.needsScrollStart(1))
        assertTrue(FloatHandleWhiteBarRules.needsScrollStart(2))
    }
}
