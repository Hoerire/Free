package io.github.hoerire.free.logic

import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.radial.RadialShimmerFrame
import io.github.hoerire.free.logic.radial.RadialShimmerGeometry
import io.github.hoerire.free.logic.radial.RadialMeteorTail

class RadialShimmerGeometryTest {
    private fun frame(angle: Float, ring: Float = 0.6f, alpha: Float = 0.8f) =
        RadialShimmerGeometry.frame(
            centerX = 100f,
            centerY = 200f,
            diameter = 44f,
            scale = 1.1f,
            itemPadding = 3.25f,
            ringProgress = ring,
            contentAlpha = alpha,
            shimmerAngleDegrees = angle,
            glowAlphaPercent = 18,
            glowRadiusPercent = 85,
            arcAlphaPercent = 55,
            arcWidthPercent = 90,
            arcGapPercent = 55,
        )

    /** 拆分前写在绘制循环里的算式，作为等价性对照。 */
    private fun reference(angle: Float, ring: Float, alpha: Float): FloatArray {
        val arcRadius = 44f / 2f + 3.25f * 1.1f * 55 / 100f
        val arcWidth = 3.25f * 1.1f * 90 / 100f
        val ringAlpha = ring * alpha
        val arcAlpha = ringAlpha * 55 / 100f
        val breath = 0.78f + 0.22f * sin(Math.toRadians(angle.toDouble()).toFloat())
        val headAngle = angle + 220f
        val radians = Math.toRadians(headAngle.toDouble())
        val starRadius = (arcWidth * 0.40f).coerceAtLeast(1.4f)
        return floatArrayOf(
            44f * 85 / 100f,
            18 / 100f,
            arcRadius,
            arcWidth,
            arcAlpha * 0.32f * breath,
            (arcWidth * 0.62f).coerceAtLeast(1.2f),
            arcAlpha,
            headAngle,
            100f + arcRadius * Math.cos(radians).toFloat(),
            200f + arcRadius * Math.sin(radians).toFloat(),
            starRadius,
            starRadius * 1.5f,
            arcAlpha * 0.55f,
        )
    }

    private fun assertSameFrame(expected: FloatArray, actual: RadialShimmerFrame) {
        val fields =
            listOf(
                actual.glowRadius,
                actual.glowAlpha,
                actual.arcRadius,
                actual.arcWidth,
                actual.ringAlpha,
                actual.ringStrokeWidth,
                actual.arcAlpha,
                actual.headAngleDegrees,
                actual.headX,
                actual.headY,
                actual.starRadius,
                actual.starGlowRadius,
                actual.starGlowAlpha,
            )
        fields.forEachIndexed { index, value -> assertEquals(expected[index], value, 0f) }
    }

    @Test
    fun `与拆分前的内联算式逐位一致`() {
        listOf(0f, 37.5f, 180f, 359.9f, 720f).forEach { angle ->
            listOf(0.05f, 0.5f, 1f).forEach { ring ->
                listOf(0.3f, 1f).forEach { alpha ->
                    assertSameFrame(reference(angle, ring, alpha), frame(angle, ring, alpha))
                }
            }
        }
    }

    @Test
    fun `星头位于光圈上相位加 220 度的位置`() {
        val zero = frame(0f)

        assertEquals(220f, zero.headAngleDegrees, 0f)
        assertEquals(100f + zero.arcRadius * Math.cos(Math.toRadians(220.0)).toFloat(), zero.headX, 0f)
    }

    @Test
    fun `光圈亮度随相位呼吸且始终为正`() {
        val dimmest = frame(270f).ringAlpha
        val brightest = frame(90f).ringAlpha

        assertTrue(dimmest > 0f)
        assertEquals(1f / 0.56f, brightest / dimmest, 0.0001f)
    }

    @Test
    fun `尾迹自星头身后铺开 220 度且越靠尾部越粗越淡`() {
        val head = 220f
        assertEquals(head - RadialMeteorTail.SWEEP_DEGREES, RadialMeteorTail.startAngle(head, RadialMeteorTail.SEGMENTS - 1), 0f)
        assertEquals(head + 0.6f, RadialMeteorTail.startAngle(head, 0) + RadialMeteorTail.sweepAngle(0), 0.0001f)

        val arcAlpha = 0.3f
        assertEquals(arcAlpha, RadialMeteorTail.alpha(arcAlpha, 0), 0f)
        for (step in 0 until RadialMeteorTail.SEGMENTS) {
            val next = step + 1
            if (next == RadialMeteorTail.SEGMENTS) break
            assertTrue(RadialMeteorTail.width(8f, next) >= RadialMeteorTail.width(8f, step))
            assertTrue(RadialMeteorTail.alpha(arcAlpha, next) <= RadialMeteorTail.alpha(arcAlpha, step))
        }
    }

    @Test
    fun `线宽不低于下限且不透明度过低的尾段不画`() {
        assertEquals(RadialShimmerGeometry.METEOR_MIN_WIDTH_PX, RadialMeteorTail.width(0.5f, 0), 0f)
        assertTrue(RadialMeteorTail.isHidden(0.01f))
        assertFalse(RadialMeteorTail.isHidden(0.02f))
    }
}
