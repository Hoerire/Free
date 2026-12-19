package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.radial.RadialBackdropCurve

class RadialBackdropCurveTest {
    @Test
    fun `曲线两端平缓且中点为一半`() {
        assertEquals(0f, RadialBackdropCurve.smoothStep(0f), 0f)
        assertEquals(0.5f, RadialBackdropCurve.smoothStep(0.5f), 0f)
        assertEquals(1f, RadialBackdropCurve.smoothStep(1f), 0f)
        assertTrue(RadialBackdropCurve.smoothStep(0.1f) < 0.1f)
        assertTrue(RadialBackdropCurve.smoothStep(0.9f) > 0.9f)
    }

    @Test
    fun `进度越界时夹到首尾`() {
        assertEquals(0f, RadialBackdropCurve.smoothStep(-1f), 0f)
        assertEquals(1f, RadialBackdropCurve.smoothStep(2f), 0f)
    }

    @Test
    fun `浓度是设置值乘以曲线`() {
        assertEquals(0f, RadialBackdropCurve.concentration(0.06f, 0f), 0f)
        assertEquals(0.06f, RadialBackdropCurve.concentration(0.06f, 1f), 0f)
        assertEquals(0.03f, RadialBackdropCurve.concentration(0.06f, 0.5f), 0.0001f)
        assertEquals(0f, RadialBackdropCurve.concentration(0f, 1f), 0f)
    }
}
