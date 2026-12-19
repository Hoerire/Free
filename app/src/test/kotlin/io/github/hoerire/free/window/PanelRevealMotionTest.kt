package io.github.hoerire.free.window

import org.junit.Assert.assertEquals
import org.junit.Test
import io.github.hoerire.free.window.radial.PanelRevealMotion

class PanelRevealMotionTest {
    @Test
    fun `形状从种子尺寸长满容器`() {
        val container = 800f
        val seed = 120f
        assertEquals(seed, PanelRevealMotion.extent(container, seed, 0f), 0f)
        assertEquals((container + seed) / 2f, PanelRevealMotion.extent(container, seed, 0.5f), 0f)
        assertEquals(container, PanelRevealMotion.extent(container, seed, 1f), 0f)
    }

    @Test
    fun `偏移量把展开区域贴到请求的底部角落`() {
        assertEquals("left", 0f, PanelRevealMotion.horizontalOffset(800f, 460f, anchorOnLeft = true), 0f)
        assertEquals("right", 340f, PanelRevealMotion.horizontalOffset(800f, 460f, anchorOnLeft = false), 0f)
        assertEquals("vertical", 540f, PanelRevealMotion.verticalOffset(1_200f, 660f), 0f)
    }

    @Test
    fun `越界进度与超大种子都不会越过容器`() {
        assertEquals("below", 100f, PanelRevealMotion.extent(100f, 200f, -1f), 0f)
        assertEquals("above", 100f, PanelRevealMotion.extent(100f, 20f, 2f), 0f)
    }
}
