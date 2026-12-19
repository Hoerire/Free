package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.icon.NotificationIconOverrideGlyphData
import io.github.hoerire.free.logic.icon.NotificationIconPackages

/** 通知图标字形数据表：描摹数据与包名表一致，手写轮廓的坐标成对且落在 24 网格内。 */
class NotificationIconOverrideGlyphDataTest {

    @Test
    fun tracedGlyphsMatchThePackageTable() {
        assertEquals(NotificationIconPackages.TRACED_PACKAGES, NotificationIconOverrideGlyphData.TRACED_GLYPHS.keys)
        for ((pkg, data) in NotificationIconOverrideGlyphData.TRACED_GLYPHS) {
            assertTrue("描摹数据为空：" + pkg, data.isNotBlank())
        }
    }

    @Test
    fun contourTablesHoldCoordinatePairsInsideTheGrid() {
        // 轮廓表按 x,y 交替存放；长度为奇数时末尾的孤立坐标不会进入 Path
        assertContours(NotificationIconOverrideGlyphData.CC_CONTOURS, expectedContours = 2)
        assertContours(NotificationIconOverrideGlyphData.TAOBAO_CONTOURS, expectedContours = 4)
    }

    private fun assertContours(contours: Array<FloatArray>, expectedContours: Int) {
        assertEquals(expectedContours, contours.size)
        for (contour in contours) {
            assertEquals("轮廓坐标应成对", 0, contour.size % 2)
            assertTrue("每条轮廓至少 3 个点", contour.size >= 6)
            var index = 0
            while (index + 1 < contour.size) {
                val x = contour[index]
                val y = contour[index + 1]
                assertTrue("x 超出 24 网格：" + x, x in 0f..24f)
                assertTrue("y 超出 24 网格：" + y, y in 0f..24f)
                index += 2
            }
        }
    }
}
