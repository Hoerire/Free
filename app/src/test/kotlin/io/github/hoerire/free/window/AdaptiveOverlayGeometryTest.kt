package io.github.hoerire.free.window

import io.github.hoerire.free.gesture.CornerSide
import io.github.hoerire.free.gesture.RadialGeometry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.window.radial.OverlaySafeInsets
import io.github.hoerire.free.window.radial.AdaptiveOverlayMetrics
import io.github.hoerire.free.window.radial.AdaptiveOverlayGeometry

class AdaptiveOverlayGeometryTest {
    private val phoneInsets = OverlaySafeInsets(left = 176f, top = 176f, right = 176f, bottom = 176f)

    @Test
    fun `菜单按实际系统栏收缩而面板保留更大的安全边距`() {
        val panelInsets = OverlaySafeInsets(left = 80f, top = 80f, right = 80f, bottom = 80f)
        val barInsets = OverlaySafeInsets(top = 40f, bottom = 24f)
        val metrics = AdaptiveOverlayGeometry.calculate(
            anchorOnLeft = true,
            panelItemCount = 40,
            fontScale = 1f,
            radialInsets = barInsets,
            radialItemCount = 7,
            density = 1f,
            systemIconSize = 64f,
            safeInsets = panelInsets,
            height = 890f,
            width = 400f,
        )
        assertEquals(242f, metrics.radial.radius, 0.001f)
        assertTrue(metrics.panel.bounds.left >= panelInsets.left)
        val layout = RadialGeometry.layout(
            CornerSide.Left,
            400f,
            890f - barInsets.top - barInsets.bottom,
            metrics.radial.radius,
            7,
            barInsets.left,
            barInsets.top,
        )
        assertEquals(0f, layout.origin.x, 0f)
        assertEquals(866f, layout.origin.y, 0f)
    }

    @Test
    fun `面板始终落在安全内容区里`() {
        val panel = phone(fontScale = 1f, itemCount = 40).panel
        val bounds = panel.bounds
        assertTrue("left", bounds.left >= phoneInsets.left)
        assertTrue("top", bounds.top >= phoneInsets.top)
        assertTrue("right", bounds.right <= PHONE_WIDTH - phoneInsets.right)
        assertTrue("bottom", bounds.bottom <= PHONE_HEIGHT - phoneInsets.bottom)
        assertTrue("columns", panel.columns > 0)
        assertTrue("maxScroll", panel.maxScroll > 0f)
    }

    @Test
    fun `大字号减少列数而不是撑出安全区`() {
        val normal = phone(fontScale = 1f, itemCount = 40).panel
        val large = phone(fontScale = 2f, itemCount = 40).panel
        assertTrue(large.columns <= normal.columns)
        assertTrue(large.labelTextSize > normal.labelTextSize)
        assertTrue(large.bounds.right <= PHONE_WIDTH - phoneInsets.right)
    }

    @Test
    fun `短清单不预留用不到的网格列`() {
        val short = phone(fontScale = 1f, itemCount = 2).panel
        val long = phone(fontScale = 1f, itemCount = 40).panel
        assertEquals(2, short.columns)
        assertTrue(short.bounds.width < long.bounds.width)
    }

    @Test
    fun `图标文字分离且文字内边距只作用于自己的格子`() {
        val panel = phone(fontScale = 1f, itemCount = 40).panel
        val cellWidth = (panel.bounds.width - panel.contentHorizontalPadding * 2) / panel.columns
        assertTrue("labelTop", panel.labelTopOffset > panel.iconDiameter / 2)
        assertTrue("cellHeight", panel.cellHeight > panel.iconDiameter + panel.labelTextSize)
        assertTrue("cellWidth", cellWidth - panel.horizontalTextPadding * 2 > panel.iconDiameter)
    }

    @Test
    fun `左右安全边距不参与手势弧的收缩`() {
        val edgeToEdge = AdaptiveOverlayGeometry.calculate(
            density = DENSITY,
            radialItemCount = 7,
            width = PHONE_WIDTH,
            height = PHONE_HEIGHT,
            safeInsets = OverlaySafeInsets(top = 176f, bottom = 176f),
            systemIconSize = PHONE_ICON,
            fontScale = 1f,
            panelItemCount = 40,
            anchorOnLeft = true,
        )
        val inset = phone(fontScale = 1f, itemCount = 40)
        assertEquals(edgeToEdge.radial.radius, inset.radial.radius, 0.001f)
        assertEquals(edgeToEdge.radial.plateDiameter, inset.radial.plateDiameter, 0.001f)
    }

    @Test
    fun `紧凑窗口下面板也不越出可用空间`() {
        val insets = OverlaySafeInsets(left = 40f, top = 40f, right = 40f, bottom = 40f)
        val panel = AdaptiveOverlayGeometry.calculate(
            anchorOnLeft = true,
            panelItemCount = 20,
            fontScale = 2f,
            systemIconSize = 120f,
            safeInsets = insets,
            height = 300f,
            width = 200f,
            radialItemCount = 7,
            density = DENSITY,
        ).panel
        assertTrue("left", panel.bounds.left >= insets.left)
        assertTrue("top", panel.bounds.top >= insets.top)
        assertTrue("right", panel.bounds.right <= 200f - insets.right)
        assertTrue("bottom", panel.bounds.bottom <= 300f - insets.bottom)
    }

    @Test
    fun `更宽的竖屏窗口按可用宽度增加列数`() {
        val narrow = phone(fontScale = 1f, itemCount = 60)
        val wide = AdaptiveOverlayGeometry.calculate(
            density = DENSITY,
            radialItemCount = 7,
            width = 2200f,
            height = 2800f,
            safeInsets = OverlaySafeInsets(left = 120f, top = 120f, right = 120f, bottom = 120f),
            systemIconSize = PHONE_ICON,
            fontScale = 1f,
            panelItemCount = 60,
            anchorOnLeft = true,
        )
        assertTrue(wide.panel.columns > narrow.panel.columns)
        assertTrue(wide.panel.bounds.right <= 2200f - 120f)
    }

    private fun phone(fontScale: Float, itemCount: Int): AdaptiveOverlayMetrics =
        AdaptiveOverlayGeometry.calculate(
            density = DENSITY,
            radialItemCount = 7,
            width = PHONE_WIDTH,
            height = PHONE_HEIGHT,
            safeInsets = phoneInsets,
            systemIconSize = PHONE_ICON,
            fontScale = fontScale,
            panelItemCount = itemCount,
            anchorOnLeft = false,
        )

    private companion object {
        const val PHONE_WIDTH = 1440f
        const val PHONE_HEIGHT = 3136f
        const val DENSITY = 3f
        const val PHONE_ICON = 192f
    }
}
