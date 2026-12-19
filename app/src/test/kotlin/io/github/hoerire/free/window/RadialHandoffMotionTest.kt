package io.github.hoerire.free.window

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.window.radial.RadialHandoffMotion

/**
 * 松手交接只做两件事：几何冻结、内容淡出。
 * 三条进度线各有含义，混用会让遮罩在面板已经铺开时往回掉。
 */
class RadialHandoffMotionTest {
    private fun frame(reveal: Float, handoff: Float = 0f, panel: Float = 0f) =
        RadialHandoffMotion.sample(reveal, handoff, panel)

    @Test
    fun `展开进度在交接全程保持冻结`() {
        val frozen = 0.82f
        listOf(0f, 0.35f, 0.75f, 1f).forEach { handoff ->
            val visual = frame(frozen, handoff)
            assertEquals("handoff=$handoff", frozen, visual.revealProgress, 0f)
        }
    }

    @Test
    fun `内容先淡出再收小且收尾停在九四折`() {
        val start = frame(0.82f, 0f)
        val middle = frame(0.82f, 0.5f, 0.6f)
        val end = frame(0.82f, 1f, 1f)

        assertEquals(1f, start.contentAlpha, 0f)
        assertEquals(1f, start.contentScale, 0f)
        assertTrue(middle.contentAlpha in 0f..1f)
        assertTrue(middle.contentAlpha < start.contentAlpha)
        assertTrue(middle.contentScale in 0.94f..1f)
        assertEquals(0f, end.contentAlpha, 0f)
        assertEquals(0.94f, end.contentScale, 0.0001f)
    }

    @Test
    fun `遮罩取冻结展开度与面板进度的较大者`() {
        val frozen = 0.78f
        val beforeTakeover = frame(frozen, 0.5f, 0.65f)
        val afterTakeover = frame(frozen, 0.8f, 0.9f)

        assertEquals(frozen, frame(frozen).scrimProgress, 0f)
        // 面板还没接上时遮罩必须留在菜单的浓度，不能出现一帧的闪跳。
        assertEquals(frozen, beforeTakeover.scrimProgress, 0f)
        assertEquals(0.9f, afterTakeover.scrimProgress, 0f)
    }

    @Test
    fun `外部进度越界一律夹紧`() {
        val below = frame(-1f, -1f, -1f)
        val above = frame(2f, 2f, 2f)

        assertEquals("below reveal", 0f, below.revealProgress, 0f)
        assertEquals("below scrim", 0f, below.scrimProgress, 0f)
        assertEquals("above reveal", 1f, above.revealProgress, 0f)
        assertEquals("above scrim", 1f, above.scrimProgress, 0f)
        assertEquals("above alpha", 0f, above.contentAlpha, 0f)
    }
}
