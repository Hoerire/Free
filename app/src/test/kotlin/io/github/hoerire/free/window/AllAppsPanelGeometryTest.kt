package io.github.hoerire.free.window

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.window.radial.AllAppsPanelGeometry

class AllAppsPanelGeometryTest {
    private val dimensions = AllAppsPanelGeometry.Dimensions(
        maxWidth = 360,
        maxHeight = 640,
        portraitHeight = 578,
        minMargin = 16,
        maxMargin = 40,
        gap = 12,
    )

    private fun place(
        width: Int,
        height: Int,
        mode: AllAppsPanelGeometry.Mode,
        leftSide: Boolean,
        insets: IntArray = intArrayOf(0, 0, 0, 0),
    ) = AllAppsPanelGeometry.calculate(
        width, height, dimensions, mode, leftSide,
        insets[0], insets[1], insets[2], insets[3],
    )

    @Test
    fun `竖屏沿用原生尺寸并允许贴另一条边镜像`() {
        val left = place(411, 896, AllAppsPanelGeometry.Mode.Portrait, leftSide = true)
        val right = place(411, 896, AllAppsPanelGeometry.Mode.Portrait, leftSide = false)

        assertEquals(12, left.left)
        assertEquals(159, left.top)
        assertEquals(360, left.width)
        assertEquals(578, left.height)
        assertEquals("镜像只翻转水平位置", 411 - left.left - left.width, right.left)
        assertEquals(left.top, right.top)
    }

    @Test
    fun `键盘与挖孔只压缩可用区域不越出安全区`() {
        val insets = intArrayOf(25, 30, 0, 360)
        for (mode in AllAppsPanelGeometry.Mode.entries) {
            val bounds = place(411, 896, mode, leftSide = false, insets = insets)
            assertTrue("$mode 左沿越界", bounds.left >= 25)
            assertTrue("$mode 上沿越界", bounds.top >= 30)
            assertTrue("$mode 右沿越界", bounds.left + bounds.width <= 411)
            assertTrue("$mode 下沿越界", bounds.top + bounds.height <= 536)
        }
    }

    @Test
    fun `半折叠把内容整体压到屏幕下半部`() {
        val bounds = place(900, 700, AllAppsPanelGeometry.Mode.Tabletop, leftSide = true)
        assertEquals(366, bounds.top)
        assertEquals(318, bounds.height)
    }

    @Test
    fun `极小窗口也不会产生非正尺寸或负坐标`() {
        val bounds = place(20, 30, AllAppsPanelGeometry.Mode.Portrait, leftSide = true)
        assertTrue(bounds.width in 1..20)
        assertTrue(bounds.height in 1..30)
        assertTrue(bounds.left >= 0 && bounds.left + bounds.width <= 20)
        assertTrue(bounds.top >= 0 && bounds.top + bounds.height <= 30)
    }

    @Test
    fun `竖屏比例高度按屏幕六成计算并以 maxHeight 封顶`() {
        val ratioDimensions = dimensions.copy(portraitHeightRatio = 0.6f)
        val small = AllAppsPanelGeometry.calculate(
            1000, 1000, ratioDimensions, AllAppsPanelGeometry.Mode.Portrait, leftSide = true,
        )
        assertEquals(600, small.height)
        assertEquals(200, small.top)

        val capped = AllAppsPanelGeometry.calculate(
            1000, 5000, ratioDimensions, AllAppsPanelGeometry.Mode.Portrait, leftSide = true,
        )
        assertEquals(640, capped.height)
        assertEquals((5000 - 640) / 2, capped.top)
    }

    @Test
    fun `全屏宿主容器卡片尺寸与内层一致 并按触发侧与安全区摆放`() {
        val host = AllAppsPanelGeometry.HostPanel(
            hostWidth = 1264,
            hostHeight = 2778,
            offsetLeft = 56,
            offsetTop = 556,
            panelWidth = 1152,
            panelHeight = 1666,
            panelTop = 556,
        )
        val left = AllAppsPanelGeometry.placeHostPanel(
            host, 1264, 2778, gap = 42, leftSide = true,
        )
        assertEquals(42, left.left)
        assertEquals(556, left.top)
        assertEquals(1152, left.width)
        assertEquals(1666, left.height)

        val right = AllAppsPanelGeometry.placeHostPanel(
            host, 1264, 2778, gap = 42, leftSide = false,
        )
        assertEquals(1264 - 42 - 1152, right.left)
        assertEquals(left.top, right.top)
        assertEquals(left.width, right.width)
        assertEquals(left.height, right.height)

        val inset = AllAppsPanelGeometry.placeHostPanel(
            host, 1264, 2778, gap = 42, leftSide = true,
            insetLeft = 40, insetTop = 100, insetRight = 40, insetBottom = 600,
        )
        assertTrue(inset.left >= 40)
        assertTrue(inset.left + inset.width <= 1264 - 40)
        assertTrue(inset.top >= 100)
        assertTrue(inset.top + inset.height <= 2778 - 600)
    }
}
