package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.icon.MonoIconCandidates
import io.github.hoerire.free.logic.icon.MonoIconCandidate
import io.github.hoerire.free.logic.icon.MonoIconLogic

/**
 * 图标候选选择顺序的纯逻辑回归：线稿候选只在允许时出现；白底分割与任意底色分割
 * 只在图标带底板（覆盖率达到 70%）时出现；负片、区域生长、亮度映射始终在列且顺序固定。
 */
class MonoIconCandidatesTest {

    private val plateInk = MonoIconCandidate.PLATE_INK
    private val negative = MonoIconCandidate.NEGATIVE_PLATE
    private val flatLight = MonoIconCandidate.FLAT_LIGHT_BASE
    private val glyph = MonoIconCandidate.GLYPH
    private val flatAny = MonoIconCandidate.FLAT_ANY_BASE
    private val stencil = MonoIconCandidate.STENCIL

    @Test
    fun fullOrderForPlateIconWithPlateInkAllowed() {
        assertEquals(
            listOf(plateInk, negative, flatLight, glyph, flatAny, stencil),
            MonoIconCandidates.defaultOrder(coveragePercent = 100, plateInkAllowed = true),
        )
    }

    @Test
    fun plateInkIsSkippedWhenNotAllowed() {
        assertEquals(
            listOf(negative, flatLight, glyph, flatAny, stencil),
            MonoIconCandidates.defaultOrder(coveragePercent = 100, plateInkAllowed = false),
        )
    }

    @Test
    fun flatCandidatesNeedGlyphCoverage() {
        // 覆盖率低于 70%：图标是透明底图案，不做底板分割
        assertEquals(
            listOf(negative, glyph, stencil),
            MonoIconCandidates.defaultOrder(coveragePercent = 69, plateInkAllowed = false),
        )
        // 覆盖率恰为 70% 即视为带底板
        assertEquals(
            listOf(negative, flatLight, glyph, flatAny, stencil),
            MonoIconCandidates.defaultOrder(coveragePercent = 70, plateInkAllowed = false),
        )
    }

    @Test
    fun negativeAndStencilKeepTheirPositions() {
        val order = MonoIconCandidates.defaultOrder(coveragePercent = 100, plateInkAllowed = true)
        // 负片必须先于两种底板分割与区域生长，否则整块底板会被当成图案
        assertTrue(order.indexOf(negative) < order.indexOf(flatLight))
        assertTrue(order.indexOf(negative) < order.indexOf(glyph))
        // 任意底色分割排在区域生长之后、亮度映射之前
        assertTrue(order.indexOf(glyph) < order.indexOf(flatAny))
        assertTrue(order.indexOf(flatAny) < order.indexOf(stencil))
    }

    @Test
    fun onlyMeituanIsForcedToGrayscale() {
        assertEquals(setOf(MonoIconLogic.MEITUAN_PACKAGE), MonoIconCandidates.FORCE_GRAYSCALE_PACKAGES)
        assertFalse(MonoIconLogic.QQ_PACKAGE in MonoIconCandidates.FORCE_GRAYSCALE_PACKAGES)
    }
}
