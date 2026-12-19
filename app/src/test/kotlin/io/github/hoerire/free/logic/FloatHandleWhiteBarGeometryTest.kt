package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import io.github.hoerire.free.logic.window.FloatHandleWhiteBarGeometry

class FloatHandleWhiteBarGeometryTest {

    @Test
    fun capsuleRadiusIsHalfTheBarWidth() {
        assertEquals(7f, FloatHandleWhiteBarGeometry.cornerRadiusPx(14), 0f)
        assertEquals(6.5f, FloatHandleWhiteBarGeometry.cornerRadiusPx(13), 0f)
        assertEquals(0.5f, FloatHandleWhiteBarGeometry.cornerRadiusPx(1), 0f)
    }

    @Test
    fun originalWidthPrefersPositiveLayoutWidth() {
        assertEquals(132, FloatHandleWhiteBarGeometry.originalWidthPx(132, { error("控制器宽度不应读取") }, 14))
    }

    @Test
    fun originalWidthFallsBackToControllerThenBarWidth() {
        assertEquals(120, FloatHandleWhiteBarGeometry.originalWidthPx(0, { 120 }, 14))
        assertEquals(120, FloatHandleWhiteBarGeometry.originalWidthPx(null, { 120 }, 14))
        assertEquals(14, FloatHandleWhiteBarGeometry.originalWidthPx(null, { null }, 14))
        assertEquals(14, FloatHandleWhiteBarGeometry.originalWidthPx(-4, { null }, 14))
    }

    @Test
    fun restoreWidthPrefersControllerOverRememberedWidth() {
        assertEquals(120, FloatHandleWhiteBarGeometry.restoreWidthPx(120, 132))
        assertEquals(132, FloatHandleWhiteBarGeometry.restoreWidthPx(null, 132))
        assertNull(FloatHandleWhiteBarGeometry.restoreWidthPx(null, null))
    }

    @Test
    fun widthIsWrittenOnlyWhenTargetIsPositiveAndDifferent() {
        assertEquals(14, FloatHandleWhiteBarGeometry.widthToWrite(132, 14))
        assertEquals(132, FloatHandleWhiteBarGeometry.widthToWrite(null, 132))
        assertNull(FloatHandleWhiteBarGeometry.widthToWrite(132, 132))
        assertNull(FloatHandleWhiteBarGeometry.widthToWrite(132, 0))
        assertNull(FloatHandleWhiteBarGeometry.widthToWrite(132, -4))
        assertNull(FloatHandleWhiteBarGeometry.widthToWrite(132, null))
    }

    @Test
    fun screenWidthPrefersPositiveControllerValue() {
        assertEquals(1272, FloatHandleWhiteBarGeometry.screenWidthPx(1272, { error("显示宽度不应读取") }))
    }

    @Test
    fun screenWidthFallsBackToPositiveDisplayWidth() {
        assertEquals(1272, FloatHandleWhiteBarGeometry.screenWidthPx(0, { 1272 }))
        assertEquals(1272, FloatHandleWhiteBarGeometry.screenWidthPx(null, { 1272 }))
        assertNull(FloatHandleWhiteBarGeometry.screenWidthPx(null, { 0 }))
        assertNull(FloatHandleWhiteBarGeometry.screenWidthPx(null, { null }))
    }
}
