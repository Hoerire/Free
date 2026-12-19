package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.radial.RadialSlots

class RadialSlotsTest {
    @Test
    fun `格数含更多入口且隐藏后不计入`() {
        assertEquals(8, RadialSlots.count(7, hideMore = false))
        assertEquals(7, RadialSlots.count(7, hideMore = true))
        assertEquals(1, RadialSlots.count(0, hideMore = false))
        assertEquals(0, RadialSlots.count(0, hideMore = true))
    }

    @Test
    fun `空目录且隐藏更多入口时没有可画的格子但背景层除外`() {
        assertTrue(RadialSlots.isEmpty(0, backdropOnly = false))
        assertFalse(RadialSlots.isEmpty(0, backdropOnly = true))
        assertFalse(RadialSlots.isEmpty(1, backdropOnly = false))
    }

    @Test
    fun `空目录且隐藏更多入口时不允许呼出菜单`() {
        assertTrue(RadialSlots.hasMenuSlot(0, hideMore = false))
        assertTrue(RadialSlots.hasMenuSlot(1, hideMore = true))
        assertFalse(RadialSlots.hasMenuSlot(0, hideMore = true))
    }

    @Test
    fun `交给几何的格数夹在 1 到 8 之间`() {
        assertEquals(1, RadialSlots.fitted(0))
        assertEquals(5, RadialSlots.fitted(5))
        assertEquals(8, RadialSlots.fitted(12))
    }

    @Test
    fun `可用长度扣掉两侧让位且至少一像素`() {
        assertEquals(360f, RadialSlots.usableExtent(400, 20f, 20f), 0f)
        assertEquals(400f, RadialSlots.usableExtent(400, 0f, 0f), 0f)
        assertEquals(1f, RadialSlots.usableExtent(10, 8f, 8f), 0f)
    }
}
