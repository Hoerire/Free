package io.github.hoerire.free.logic

import io.github.hoerire.free.logic.sidebar.SidebarToolIconRules.MAX_ICON_BYTES
import io.github.hoerire.free.logic.sidebar.SidebarToolIconRules.isDecodableSize
import io.github.hoerire.free.logic.sidebar.SidebarToolIconRules.sampleSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 快捷方式图标解码前的判断：字节上限与采样比例。 */
class SidebarToolIconRulesTest {
    @Test
    fun onlyNonEmptyBytesUpToTheLimitAreDecoded() {
        assertFalse(isDecodableSize(0))
        assertTrue(isDecodableSize(1))
        assertTrue(isDecodableSize(MAX_ICON_BYTES))
        assertFalse(isDecodableSize(MAX_ICON_BYTES + 1))
        assertEquals(1_048_576, MAX_ICON_BYTES)
    }

    @Test
    fun sampleSizeHalvesUntilTheLongEdgeFits() {
        assertEquals(1, sampleSize(width = 192, height = 192, maxEdge = 192))
        assertEquals(1, sampleSize(width = 100, height = 0, maxEdge = 192))
        assertEquals(2, sampleSize(width = 193, height = 10, maxEdge = 192))
        assertEquals(8, sampleSize(width = 1000, height = 100, maxEdge = 192))
        assertEquals(32, sampleSize(width = 3840, height = 2160, maxEdge = 192))
    }
}
