package io.github.hoerire.free.window

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.window.radial.AllAppsPanelMotion

class AllAppsPanelMotionTest {
    @Test
    fun `退场同一中心收缩且透明度先归零`() {
        assertEquals(AllAppsPanelMotion.Frame(1f, 1f), AllAppsPanelMotion.exit(0f))
        val early = AllAppsPanelMotion.exit(0.15f)
        assertEquals(0.1790f, early.alpha, 0.001f)
        assertEquals(0.5227f, early.scale, 0.001f)
        // 透明度要走得比缩放快，否则会看到面板缩成一个实心块再消失。
        assertTrue(early.alpha < (early.scale - 0.3f) / 0.7f)
    }

    @Test
    fun `退场单调收敛且到清理时限前已不可见`() {
        val frames = (0..1_000).map { AllAppsPanelMotion.exit(it / 1_000f) }
        frames.zipWithNext().forEach { (previous, current) ->
            assertTrue(current.alpha <= previous.alpha)
            assertTrue(current.scale <= previous.scale)
            assertTrue(current.scale >= 0.3f)
        }
        assertTrue(AllAppsPanelMotion.exit(0.5f).alpha < AllAppsPanelMotion.EXIT_ALPHA_THRESHOLD)
    }

    @Test
    fun `入场从全透明九折开始并单调收敛到满格`() {
        // 底板与内容共用 alpha：首帧完全透明；缩放只从 90% 起，避免成窄条。
        assertEquals(AllAppsPanelMotion.Frame(0f, 0.9f), AllAppsPanelMotion.enter(0f))
        val frames = (0..1_000).map { AllAppsPanelMotion.enter(it / 1_000f) }
        frames.zipWithNext().forEach { (previous, current) ->
            assertTrue(current.alpha >= previous.alpha && current.alpha <= 1f)
            assertTrue(current.scale >= previous.scale && current.scale <= 1f)
        }
        assertTrue(frames.last().scale > 0.999f)
    }
}
