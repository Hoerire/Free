package io.github.hoerire.free.bubble.surface

import java.lang.reflect.Modifier
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.bubble.surface.BubbleBadgeGeometry
import io.github.hoerire.free.bubble.surface.BubbleBounce
import io.github.hoerire.free.bubble.surface.BubbleGeometry
import io.github.hoerire.free.bubble.surface.BubbleStackBadgePalette
import io.github.hoerire.free.bubble.surface.BubbleSurfaceView

// ==== 来源：bubble/BubbleBadgeGeometryTest.kt ====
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

// ==== 来源：bubble/BubbleBounceTest.kt ====
/** 「跳动」曲线：起止都在静止位，抬起/压扁方向正确，幅度随参数收缩。 */
class BubbleBounceTest {
    /** 1dp 对应的像素（含气泡缩放）。 */
    private val unit = 2.75f

    @Test
    fun startsAndEndsAtRest() {
        val start = BubbleBounce.frame(0f, 1f, unit)
        assertEquals(0f, start.translationY, 0.001f)
        assertEquals(1f, start.scaleX, 0.001f)
        assertEquals(1f, start.scaleY, 0.001f)

        val end = BubbleBounce.frame(1f, 1f, unit)
        assertEquals(0f, end.translationY, 0.001f)
        assertEquals(1f, end.scaleX, 0.001f)
        assertEquals(1f, end.scaleY, 0.001f)
    }

    @Test
    fun risesThenSquashes() {
        // 抬起最高点：向上、拉长、变细。
        val peak = BubbleBounce.frame(0.46f, 1f, unit)
        assertTrue(peak.translationY < 0f)
        assertTrue(peak.scaleY > 1f)
        assertTrue(peak.scaleX < 1f)

        // 落地：向下、压扁、变宽。
        val squash = BubbleBounce.frame(0.72f, 1f, unit)
        assertTrue(squash.translationY > 0f)
        assertTrue(squash.scaleY < 1f)
        assertTrue(squash.scaleX > 1f)
    }

    @Test
    fun reducedAmplitudeShrinksDeformation() {
        val full = BubbleBounce.frame(0.72f, 1f, unit)
        val echo = BubbleBounce.frame(0.72f, 0.68f, unit)
        assertTrue(echo.translationY < full.translationY)
        assertTrue(echo.scaleX < full.scaleX)
        assertTrue(echo.scaleY > full.scaleY)
    }

    @Test
    fun curveStaysContinuousAcrossPhases() {
        val boundaries = floatArrayOf(0.16f, 0.46f, 0.72f, 0.88f)
        for (boundary in boundaries) {
            val left = BubbleBounce.frame(boundary - 0.0005f, 1f, unit)
            val right = BubbleBounce.frame(boundary + 0.0005f, 1f, unit)
            assertEquals(left.translationY, right.translationY, 0.05f)
            assertEquals(left.scaleX, right.scaleX, 0.001f)
            assertEquals(left.scaleY, right.scaleY, 0.001f)
        }
    }

    @Test
    fun scalesStayPositiveForWholeCycle() {
        var progress = 0f
        while (progress <= 1f) {
            val frame = BubbleBounce.frame(progress, 1f, unit)
            assertTrue(frame.scaleX > 0f)
            assertTrue(frame.scaleY > 0f)
            progress += 0.01f
        }
    }
}

// ==== 来源：bubble/BubbleStackBadgePaletteTest.kt ====
class BubbleStackBadgePaletteTest {
    @Test
    fun badgeTextStaysDarkInLightAndDarkThemes() {
        val light = BubbleStackBadgePalette.colors(nightMode = false)
        val dark = BubbleStackBadgePalette.colors(nightMode = true)
        // 徽标圆面固定为浅色；两种主题必须使用同一深色文字，否则深色模式会白字白底。
        assertEquals(light, dark)
        assertEquals(0xFF, (light.text ushr 24) and 0xFF)
        assertTrue("文字必须是不透明深色", luminance(light.text) < 0.1)
    }

    @Test
    fun badgeTextContrastIsReadableOverEverySurfaceColor() {
        val colors = BubbleStackBadgePalette.colors(nightMode = true)
        // 圆面底色带透明，分别叠在最暗（纯黑）与最亮（纯白）背景上验证对比度。
        for (background in listOf(0xFF000000.toInt(), 0xFFFFFFFF.toInt())) {
            for (surface in listOf(colors.coreInner, colors.coreOuter)) {
                val composited = compositeOver(surface, background)
                val ratio = contrastRatio(colors.text, composited)
                assertTrue(
                    "文字对比度不足: bg=" + Integer.toHexString(background) +
                        " surface=" + Integer.toHexString(surface) +
                        " ratio=" + ratio,
                    ratio >= 4.5,
                )
            }
        }
    }

    @Test
    fun badgeSurfaceAndRingAreNotTransparent() {
        val colors = BubbleStackBadgePalette.colors(nightMode = false)
        assertTrue("圆面内圈 alpha 不足", alpha(colors.coreInner) >= 0xC8)
        assertTrue("圆面外圈 alpha 不足", alpha(colors.coreOuter) >= 0xC8)
        assertTrue("描边 alpha 不足", alpha(colors.ring) >= 0xC8)
    }

    private fun alpha(argb: Int): Int = (argb ushr 24) and 0xFF

    private fun compositeOver(argb: Int, background: Int): Int {
        val a = alpha(argb) / 255f
        val r = Math.round(channel(argb, 16) * a + channel(background, 16) * (1f - a))
        val g = Math.round(channel(argb, 8) * a + channel(background, 8) * (1f - a))
        val b = Math.round(channel(argb, 0) * a + channel(background, 0) * (1f - a))
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    private fun channel(argb: Int, shift: Int): Int = (argb ushr shift) and 0xFF

    private fun contrastRatio(first: Int, second: Int): Float {
        val a = luminance(first)
        val b = luminance(second)
        return (max(a, b) + 0.05f) / (min(a, b) + 0.05f)
    }

    private fun luminance(argb: Int): Float {
        fun linear(value: Int): Float {
            val c = value / 255f
            return if (c <= 0.03928f) c / 12.92f else ((c + 0.055f) / 1.055f).pow(2.4f)
        }
        return 0.2126f * linear(channel(argb, 16)) +
            0.7152f * linear(channel(argb, 8)) +
            0.0722f * linear(channel(argb, 0))
    }
}

// ==== 来源：bubble/BubbleSurfaceApiTest.kt ====
/**
 * 气泡视图对外入口的回归清单。
 *
 * 协调器与窗口宿主直接调用这些方法与回调接口，拆分协作类时入口的名称、参数与返回类型必须保持不变。
 * 清单只含公开入口；onDraw、onConfigurationChanged 等受保护的视图回调由框架调用，不在清单内。
 */
class BubbleSurfaceApiTest {

    @Test
    fun publicEntryPointsStayUnchanged() {
        val actual = BubbleSurfaceView::class.java.declaredMethods
            .filter { Modifier.isPublic(it.modifiers) && !it.isSynthetic && !Modifier.isStatic(it.modifiers) }
            .map { method ->
                val parameters = method.parameterTypes.joinToString(",") { type -> simpleName(type) }
                method.name + "(" + parameters + "):" + simpleName(method.returnType)
            }
            .toSet()
        assertEquals(EXPECTED_ENTRY_POINTS, actual)
    }

    @Test
    fun constructorKeepsItsTwoParameters() {
        val constructors = BubbleSurfaceView::class.java.declaredConstructors
        assertEquals(1, constructors.size)
        assertEquals(
            listOf("Context", "BubbleVisualConfig"),
            constructors.single().parameterTypes.map { type -> simpleName(type) },
        )
    }

    @Test
    fun listenersKeepTheirSingleCallback() {
        assertEquals(
            "onPositionChanged(boolean,int,int,int)",
            signature(BubbleSurfaceView.PositionListener::class.java),
        )
        assertEquals("onSwipe(boolean)", signature(BubbleSurfaceView.SwipeListener::class.java))
    }

    private fun signature(type: Class<*>): String {
        val callback = type.declaredMethods.single { Modifier.isAbstract(it.modifiers) && !it.isSynthetic }
        return callback.name + "(" + callback.parameterTypes.joinToString(",") { it.simpleName } + ")"
    }

    private fun simpleName(type: Class<*>): String =
        type.name.substringAfterLast('.').replace("BubbleSurfaceView$", "")

    private companion object {
        val EXPECTED_ENTRY_POINTS = setOf(
            "setIcon(Drawable):void",
            "setIconAnimated(Drawable):void",
            "setAppBadge(Drawable):void",
            "playPreviewAbsorb():void",
            "setStackCount(int):void",
            "applyAppearance(int,int,boolean):void",
            "applyBadgeSizePercent(int):void",
            "setStackExpanded(boolean):void",
            "setOnExpandGestureAction(Function0):void",
            "setOnClickAction(Function0):void",
            "setOnDismissingAction(Function0):void",
            "setOnDismissedAction(Function0):void",
            "setOnPositionChangedListener(PositionListener):void",
            "setOnDragStartedAction(Function0):void",
            "setOnBottomDismissAction(Function0):void",
            "setOnConfigurationChangedAction(Function0):void",
            "setOnLayoutChangedAction(Function0):void",
            "setOnLongPressAction(Function0):void",
            "setAutoDismissValidator(Function0):void",
            "setOnSwipeListener(SwipeListener):void",
            "getWindowBounds():Rect",
            "getCoreBounds():Rect",
            "previewAnchorBounds():Rect",
            "isDocked():boolean",
            "getDockEdge():int",
            "isAttached():boolean",
            "applyRuntimePosition(int,int,int):void",
            "applyPersistedPosition(int,int,int):void",
            "show(int,boolean,boolean,boolean):boolean",
            "getShowError():Throwable",
            "suspendTimeout():void",
            "resumeTimeout():void",
            "updateTimeout(int,boolean,boolean,boolean):void",
            "setLandingAnimationSuppressed(boolean):void",
            "dismiss():void",
            "playBurst(Function0):void",
            "removeImmediately():void",
            "onTouchEvent(MotionEvent):boolean",
            "performClick():boolean",
            "setDockingEnabled(boolean):void",
            "popOut():void",
        )
    }
}
