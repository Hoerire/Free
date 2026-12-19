package io.github.hoerire.free.logic

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.icon.MonoIconMaskShape
import io.github.hoerire.free.logic.icon.MonoIconSupersampling
import io.github.hoerire.free.logic.icon.MonoIconLogic
import io.github.hoerire.free.logic.icon.MonoIconPackageRules
import io.github.hoerire.free.logic.icon.MonoIconPixelMath
import io.github.hoerire.free.logic.icon.MonoIconTintRules

/**
 * 取图入口的转发回归：
 * 1. 入口的常量与各实现对象的常量取值一致；
 * 2. 入口的属性直接返回实现对象的同一个实例；
 * 3. 入口函数与实现函数的返回一致，原地修改的函数返回同一个数组；
 * 4. 入口对外的函数名集合保持不变。
 */
class MonoIconLogicEntryTest {

    private val black = 0xFF000000.toInt()
    private val white = 0xFFFFFFFF.toInt()

    @Test
    fun constantsForwardToTheirOwners() {
        assertEquals(MonoIconPixelMath.TRANSPARENT_ALPHA, MonoIconLogic.TRANSPARENT_ALPHA)
        assertEquals(MonoIconPixelMath.LIGHT_TARGET_LUMA, MonoIconLogic.LIGHT_TARGET_LUMA)
        assertEquals(MonoIconMaskShape.HOLE_FILL_ALPHA, MonoIconLogic.HOLE_FILL_ALPHA)
        assertEquals(MonoIconMaskShape.GLYPH_COVERAGE_PERCENT, MonoIconLogic.GLYPH_COVERAGE_PERCENT)
        assertEquals(MonoIconMaskShape.SOLID_GLYPH_PERCENT, MonoIconLogic.SOLID_GLYPH_PERCENT)
        assertEquals(
            MonoIconMaskShape.BACKDROP_PLATE_MIN_SPAN_PERCENT,
            MonoIconLogic.BACKDROP_PLATE_MIN_SPAN_PERCENT,
        )
        assertEquals(
            MonoIconMaskShape.NEGATIVE_PLATE_MIN_SPAN_PERCENT,
            MonoIconLogic.NEGATIVE_PLATE_MIN_SPAN_PERCENT,
        )
        assertEquals(
            MonoIconMaskShape.NEGATIVE_PLATE_MIN_HOLE_PERCENT,
            MonoIconLogic.NEGATIVE_PLATE_MIN_HOLE_PERCENT,
        )
        assertEquals(MonoIconTintRules.GRAYSCALE_DARK_FLOOR, MonoIconLogic.GRAYSCALE_DARK_FLOOR)
        assertEquals(MonoIconSupersampling.SUPERSAMPLE, MonoIconLogic.SUPERSAMPLE)
        assertEquals(MonoIconPackageRules.QQ_PACKAGE, MonoIconLogic.QQ_PACKAGE)
        assertEquals(MonoIconPackageRules.DOUBAO_PACKAGE, MonoIconLogic.DOUBAO_PACKAGE)
        assertEquals(MonoIconPackageRules.FANQIE_PACKAGE, MonoIconLogic.FANQIE_PACKAGE)
        assertEquals(MonoIconPackageRules.MEITUAN_PACKAGE, MonoIconLogic.MEITUAN_PACKAGE)
        assertEquals(MonoIconPackageRules.DOUBAO_LOGO_RESOURCE, MonoIconLogic.DOUBAO_LOGO_RESOURCE)
        assertEquals(MonoIconPackageRules.ANDROID_PACKAGE, MonoIconLogic.ANDROID_PACKAGE)
        assertEquals(MonoIconPackageRules.SHELL_PACKAGE, MonoIconLogic.SHELL_PACKAGE)
        assertEquals(MonoIconPackageRules.SYSTEMUI_PACKAGE, MonoIconLogic.SYSTEMUI_PACKAGE)
    }

    @Test
    fun packageTablesAreTheSameInstances() {
        assertSame(MonoIconPackageRules.PROVIDED_LOGO_RESOURCES, MonoIconLogic.PROVIDED_LOGO_RESOURCES)
        assertSame(MonoIconPackageRules.GAME_LOGO_PACKAGES, MonoIconLogic.GAME_LOGO_PACKAGES)
        assertSame(MonoIconPackageRules.HAND_DRAWN_PACKAGES, MonoIconLogic.HAND_DRAWN_PACKAGES)
        assertSame(MonoIconPackageRules.ADAPTED_PACKAGES, MonoIconLogic.ADAPTED_PACKAGES)
    }

    @Test
    fun functionsMatchTheirImplementations() {
        assertEquals(MonoIconPixelMath.lumaOf(white), MonoIconLogic.lumaOf(white))
        assertEquals(MonoIconPixelMath.targetLuma(black), MonoIconLogic.targetLuma(black))
        assertEquals(MonoIconPixelMath.isLightTarget(white), MonoIconLogic.isLightTarget(white))
        assertEquals(
            MonoIconTintRules.grayscaleValue(100, white),
            MonoIconLogic.grayscaleValue(100, white),
        )
        assertEquals(
            MonoIconPackageRules.shouldFillEnclosedHoles(white, MonoIconPackageRules.QQ_PACKAGE),
            MonoIconLogic.shouldFillEnclosedHoles(white, MonoIconLogic.QQ_PACKAGE),
        )
        assertTrue(MonoIconLogic.allowsPlateInkExtraction("com.example.app"))
        assertTrue(MonoIconLogic.usesNotificationIconSource("android", isSystemPackage = false))
        assertTrue(MonoIconLogic.usesProvidedGameLogo("com.tencent.lolm"))
        assertEquals("honor_of_kings_notification_logo", MonoIconLogic.gameLogoResourceName("com.tencent.tmgp.sgame"))
        // 原地修改的函数返回同一个数组
        val mask = intArrayOf(255, 255, 255, 255, 0, 255, 255, 255, 255)
        assertSame(mask, MonoIconLogic.fillEnclosedTransparent(mask, 3, 3))
        assertEquals(255, mask[4])
        assertSame(mask, MonoIconLogic.downsamplePremultiplied(mask, 3, 1, 1))
        assertArrayEquals(
            MonoIconTintRules.tintMask(mask, 0x80FF0000.toInt()),
            MonoIconLogic.tintMask(mask, 0x80FF0000.toInt()),
        )
        assertEquals(
            MonoIconSupersampling.planMonoIconSurface(70, 52),
            MonoIconLogic.planMonoIconSurface(70, 52),
        )
        // bboxFillPercent 读的是 ARGB 像素的高 8 位
        assertEquals(100, MonoIconLogic.bboxFillPercent(IntArray(4) { white }, 2, 2))
        assertTrue(MonoIconLogic.isBackdropPlatePixels(IntArray(100) { white }, 10, 10))
        assertNull(MonoIconLogic.extractStencilMask(IntArray(4), 2, 2))
        assertNull(MonoIconLogic.extractNegativePlateGlyph(IntArray(4), 2, 2))
        assertNull(MonoIconLogic.doubaoDetailMask(IntArray(4), 2, 2, white))
        assertNull(MonoIconLogic.extractPlateInkMask(IntArray(4), 2, 2))
        assertNull(MonoIconLogic.extractFlatBackgroundMask(IntArray(4), 2, 2))
        // 全透明输入属于透明底图案：返回等长的零掩码
        assertEquals(4, MonoIconLogic.transparentGlyphMask(IntArray(4), 2, 2)?.size)
    }

    @Test
    fun entryKeepsItsPublicFunctionSet() {
        val names = MonoIconLogic::class.java.declaredMethods
            .filterNot { it.isSynthetic }
            .map { it.name }
            .filterNot { it.startsWith("get") && it.length > 3 && it[3].isUpperCase() }
            .toSet()
        assertEquals(
            setOf(
                "lumaOf",
                "targetLuma",
                "isLightTarget",
                "isAlwaysSolidSilhouette",
                "usesProvidedDoubaoLogo",
                "usesProvidedGameLogo",
                "gameLogoResourceName",
                "usesOriginalAppIconSilhouette",
                "shouldFillEnclosedHoles",
                "transparentGlyphMask",
                "grayscaleAlphaMask",
                "tintMask",
                "allowsPlateInkExtraction",
                "usesNotificationIconSource",
                "grayscaleValue",
                "fillEnclosedTransparent",
                "doubaoDetailMask",
                "extractPlateInkMask",
                "extractFlatBackgroundMask",
                "extractStencilMask",
                "planMonoIconSurface",
                "bboxFillPercent",
                "isSolidGlyph",
                "isBackdropPlateMask",
                "isBackdropPlatePixels",
                "extractNegativePlateGlyph",
                "downsamplePremultiplied",
            ),
            names,
        )
    }
}
