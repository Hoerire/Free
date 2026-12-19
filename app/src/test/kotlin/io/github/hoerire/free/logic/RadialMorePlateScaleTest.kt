package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Test
import io.github.hoerire.free.logic.radial.RadialMorePlateScale

class RadialMorePlateScaleTest {
    @Test
    fun `没有可用的占比时圆盘按满径画`() {
        assertEquals(1f, RadialMorePlateScale.of(emptyList()), 0f)
        assertEquals(1f, RadialMorePlateScale.of(listOf(0f, -1f)), 0f)
    }

    @Test
    fun `占比取中位数而不是平均值`() {
        assertEquals(0.8f, RadialMorePlateScale.of(listOf(0.2f, 0.8f, 1f)), 0f)
        assertEquals(0.8f, RadialMorePlateScale.of(listOf(0.7f, 0.8f)), 0.0001f)
    }

    @Test
    fun `占比过小时不低于下限`() {
        assertEquals(RadialMorePlateScale.MIN_SCALE, RadialMorePlateScale.of(listOf(0.3f)), 0f)
        assertEquals(1f, RadialMorePlateScale.of(listOf(1.5f)), 0f)
    }
}
