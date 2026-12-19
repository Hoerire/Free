package io.github.hoerire.free.window

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.window.radial.RadialExitMotion

class RadialExitMotionTest {
    private fun frame(progress: Float) = RadialExitMotion.sample(progress)

    @Test
    fun `内容比遮罩先退场且缩放只收一档`() {
        val begin = frame(0f)
        val half = frame(0.5f)
        val finish = frame(1f)

        assertEquals(1f, begin.contentAlpha, 0f)
        assertEquals(1f, begin.scrimAlpha, 0f)
        assertEquals(1f, begin.contentScale, 0f)
        assertTrue("内容必须比遮罩先淡出", half.contentAlpha < half.scrimAlpha)
        assertTrue(half.contentScale in 0.94f..1f)
        assertEquals(0f, finish.contentAlpha, 0f)
        assertEquals(0f, finish.scrimAlpha, 0f)
        assertEquals(0.94f, finish.contentScale, 0.0001f)
    }

    @Test
    fun `两端越界的进度夹到首尾帧`() {
        assertEquals(frame(0f), frame(-1f))
        assertEquals(frame(1f), frame(2f))
    }
}
