package io.github.hoerire.free.bubble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.bubble.surface.BubbleBadgeGeometry
import io.github.hoerire.free.bubble.surface.BubbleGeometry

class BubbleBadgeGeometryTest {
    @Test
    fun percentIsClampedToSliderRange() {
        assertEquals(50, BubbleBadgeGeometry.clampPercent(0))
        assertEquals(50, BubbleBadgeGeometry.clampPercent(-20))
        assertEquals(50, BubbleBadgeGeometry.clampPercent(49))
        assertEquals(50, BubbleBadgeGeometry.clampPercent(50))
        assertEquals(100, BubbleBadgeGeometry.clampPercent(100))
        assertEquals(180, BubbleBadgeGeometry.clampPercent(180))
        assertEquals(180, BubbleBadgeGeometry.clampPercent(181))
        assertEquals(180, BubbleBadgeGeometry.clampPercent(999))
    }

    @Test
    fun scaleIsClampedToSliderRange() {
        assertEquals(0.5f, BubbleBadgeGeometry.scaleForPercent(0), 1e-6f)
        assertEquals(1.8f, BubbleBadgeGeometry.scaleForPercent(999), 1e-6f)
        assertEquals(1f, BubbleBadgeGeometry.scaleForPercent(100), 1e-6f)
        assertEquals(0.5f, BubbleBadgeGeometry.clampScale(0.1f), 1e-6f)
        assertEquals(1.8f, BubbleBadgeGeometry.clampScale(5f), 1e-6f)
        assertEquals(1f, BubbleBadgeGeometry.clampScale(Float.NaN), 1e-6f)
    }

    @Test
    fun defaultRadiusMatchesAppBadgeDiameter() {
        val single = BubbleBadgeGeometry.stackBadge(labelLength = 1, scale = 1f)
        // 统一口径：未读数量徽标圆面外径 = 应用角标边长 = 16dp（半径 8dp）。
        assertEquals(8f, single.radiusDp, 1e-6f)
        assertEquals(8f, BubbleBadgeGeometry.STACK_RADIUS_DP, 1e-6f)
        assertEquals(16f, BubbleBadgeGeometry.BADGE_DIAMETER_DP, 1e-6f)
        // 阴影/高光按历史比例（1.5/12、4/12、3/12）随统一半径收缩。
        assertEquals(1f, single.shadowOffsetYDp, 1e-5f)
        assertEquals(2.664f, single.shadowExtraRadiusDp, 1e-5f)
        assertEquals(2f, single.highlightOffsetXDp, 1e-5f)
        assertEquals(2f, single.highlightOffsetYDp, 1e-5f)
        assertEquals(1.45f, single.highlightRadiusFactor, 1e-6f)
        assertEquals(0.8f, single.ringInsetDp, 1e-6f)
        assertEquals(1f, single.ringStrokeDp, 1e-6f)
        assertEquals(1.4f, single.textOutlineStrokeDp, 1e-6f)
        assertEquals(10f, single.textSizeDp, 1e-6f)

        assertEquals(9f, BubbleBadgeGeometry.stackBadge(2, 1f).textSizeDp, 1e-6f)
        assertEquals(8f, BubbleBadgeGeometry.stackBadge(3, 1f).textSizeDp, 1e-6f)
        assertEquals(8f, BubbleBadgeGeometry.stackBadge(4, 1f).textSizeDp, 1e-6f)
        assertEquals(16f, BubbleBadgeGeometry.appBadgeSizeDp(1f), 1e-6f)
        // 未读徽标保持历史右上角位置（右偏 +22dp、上偏 -22dp），不与应用角标重叠；只统一大小。
        assertEquals(22f, BubbleBadgeGeometry.STACK_CENTER_OFFSET_DP, 1e-6f)
        assertEquals(-22f, BubbleBadgeGeometry.STACK_CENTER_OFFSET_Y_DP, 1e-6f)
        // 与应用角标锚点（13.5, 14.5）分开：两圆心距离远大于半径和，不混在一起。
        val dx = BubbleBadgeGeometry.STACK_CENTER_OFFSET_DP - BubbleGeometry.BADGE_CENTER_X_DP
        val dy = BubbleBadgeGeometry.STACK_CENTER_OFFSET_Y_DP - BubbleGeometry.BADGE_CENTER_Y_DP
        assertTrue(
            "未读徽标与应用角标不能重叠",
            Math.hypot(dx.toDouble(), dy.toDouble()) >
                (BubbleBadgeGeometry.STACK_RADIUS_DP + BubbleBadgeGeometry.BADGE_DIAMETER_DP / 2f),
        )
    }

    @Test
    fun stackBadgeDiameterEqualsAppBadgeSizeAcrossSliderRange() {
        // 「角标大小」整个 50–180% 范围内，未读数量徽标圆面外径与应用角标边长逐档一致。
        for (percent in 50..180) {
            val scale = BubbleBadgeGeometry.scaleForPercent(percent)
            val stack = BubbleBadgeGeometry.stackBadge(labelLength = 1, scale = scale)
            val app = BubbleBadgeGeometry.appBadgeSizeDp(scale)
            assertEquals("$percent% 未读徽标外径应等于应用角标边长", app, stack.radiusDp * 2f, 1e-5f)
            assertEquals(app, BubbleBadgeGeometry.stackBadgeDiameterDp(scale), 1e-5f)
            assertEquals(16f * scale, app, 1e-5f)
            assertEquals(8f * scale, stack.radiusDp, 1e-5f)
        }
    }

    @Test
    fun sliderScalesEveryStackBadgeElementProportionally() {
        val base = BubbleBadgeGeometry.stackBadge(labelLength = 1, scale = 1f)
        for (percent in listOf(50, 75, 100, 125, 150, 180)) {
            val scale = percent / 100f
            val g = BubbleBadgeGeometry.stackBadge(labelLength = 1, scale = scale)
            assertEquals(8f * scale, g.radiusDp, 1e-5f)
            assertEquals(1f * scale, g.shadowOffsetYDp, 1e-5f)
            assertEquals(2.664f * scale, g.shadowExtraRadiusDp, 1e-5f)
            assertEquals(2f * scale, g.highlightOffsetXDp, 1e-5f)
            assertEquals(2f * scale, g.highlightOffsetYDp, 1e-5f)
            assertEquals(base.highlightRadiusFactor, g.highlightRadiusFactor, 1e-5f)
            assertEquals(0.8f * scale, g.ringInsetDp, 1e-5f)
            assertEquals(1f * scale, g.ringStrokeDp, 1e-5f)
            assertEquals(1.4f * scale, g.textOutlineStrokeDp, 1e-5f)
            assertEquals(10f * scale, g.textSizeDp, 1e-5f)
            // 每一项都按同一比例缩放，不存在仍停在旧常量的元素。
            assertEquals(base.radiusDp * scale, g.radiusDp, 1e-5f)
            assertEquals(BubbleBadgeGeometry.stackBadge(2, scale).textSizeDp, 9f * scale, 1e-5f)
            assertEquals(BubbleBadgeGeometry.stackBadge(3, scale).textSizeDp, 8f * scale, 1e-5f)
            // 装饰比例不随滑条变化：阴影/高光始终占圆面同比例。
            assertEquals(g.radiusDp * 0.125f, g.shadowOffsetYDp, 1e-5f)
            assertEquals(g.radiusDp * 0.333f, g.shadowExtraRadiusDp, 1e-5f)
            assertEquals(g.radiusDp * 0.25f, g.highlightOffsetXDp, 1e-5f)
        }
    }

    @Test
    fun sliderScalesAppBadgeDiameterProportionally() {
        for (percent in listOf(50, 75, 100, 125, 150, 180)) {
            val scale = BubbleBadgeGeometry.scaleForPercent(percent)
            assertEquals(16f * scale, BubbleBadgeGeometry.appBadgeSizeDp(scale), 1e-5f)
        }
        assertTrue(
            BubbleBadgeGeometry.appBadgeSizeDp(1.8f) >
                BubbleBadgeGeometry.appBadgeSizeDp(1f),
        )
        assertTrue(
            BubbleBadgeGeometry.appBadgeSizeDp(0.5f) <
                BubbleBadgeGeometry.appBadgeSizeDp(1f),
        )
    }

    @Test
    fun outOfRangeScaleClampsInGeometry() {
        val min = BubbleBadgeGeometry.stackBadge(1, 0.01f)
        val max = BubbleBadgeGeometry.stackBadge(1, 9f)
        assertEquals(8f * 0.5f, min.radiusDp, 1e-5f)
        assertEquals(8f * 1.8f, max.radiusDp, 1e-5f)
        assertEquals(10f * 1.8f, max.textSizeDp, 1e-5f)
        assertEquals(16f * 0.5f, BubbleBadgeGeometry.appBadgeSizeDp(0.01f), 1e-5f)
        assertEquals(16f * 1.8f, BubbleBadgeGeometry.appBadgeSizeDp(9f), 1e-5f)
        assertNotEquals(min.radiusDp, max.radiusDp)
    }
}
