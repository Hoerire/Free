package io.github.hoerire.free.platform.coloros

import io.github.hoerire.free.window.radial.AllAppsPanelGeometry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.platform.coloros.sidebar.ColorOsPanelDimensions

/** 侧边栏全部面板尺寸的资源解析与宿主回退策略（ColorOS 17 原样读取 / 15 按屏幕比例回退）。 */
class ColorOsPanelDimensionsTest {
    private fun px(dp: Int, density: Float): Int = (dp * density + 0.5f).toInt()

    @Test
    fun `ColorOS 17 五个 dimen 齐全时原样读取且不产生回退诊断`() {
        val density = 2.75f
        val host = mapOf(
            ColorOsPanelDimensions.MAX_WIDTH to px(360, density),
            ColorOsPanelDimensions.MAX_HEIGHT to px(640, density),
            ColorOsPanelDimensions.PORTRAIT_HEIGHT to px(578, density),
            ColorOsPanelDimensions.MARGIN_MIN to px(16, density),
            ColorOsPanelDimensions.MARGIN_MAX to px(40, density),
        )

        val resolved = ColorOsPanelDimensions.resolve(host::get, density)

        assertEquals(host.getValue(ColorOsPanelDimensions.MAX_WIDTH), resolved.maxWidth)
        assertEquals(host.getValue(ColorOsPanelDimensions.MAX_HEIGHT), resolved.maxHeight)
        assertEquals(host.getValue(ColorOsPanelDimensions.PORTRAIT_HEIGHT), resolved.portraitHeight)
        assertEquals(host.getValue(ColorOsPanelDimensions.MARGIN_MIN), resolved.minMargin)
        assertEquals(host.getValue(ColorOsPanelDimensions.MARGIN_MAX), resolved.maxMargin)
        assertNull("17 直接给出竖屏高度，不启用 15 的屏幕比例公式", resolved.portraitHeightRatio)
        assertTrue(resolved.fallbacks.isEmpty())

        val geometry = resolved.toGeometry(px(12, density))
        val bounds = AllAppsPanelGeometry.calculate(
            1264, 2778, geometry, AllAppsPanelGeometry.Mode.Portrait, leftSide = true,
        )
        assertEquals("17 竖屏高度仍是 578dp", px(578, density), bounds.height)
        assertEquals((2778 - px(578, density)) / 2, bounds.top)
    }

    @Test
    fun `ColorOS 15 缺少 small_portrait 时竖屏高度取屏幕高度的六成并以 max_height 封顶`() {
        // 15.5.7 资源实测：max_width=365dp max_height=645dp margin_min=16dp margin_max=40dp，
        // 没有 all_app_panel_height_small_portrait。原厂 AllAppPanelView.initPanelSize 的普通竖屏
        // 分支：height = min(max_height, displayHeight * 0.6)，top = (displayHeight - height) / 2。
        val density = 3.5f
        val host = mapOf(
            ColorOsPanelDimensions.MAX_WIDTH to px(365, density),
            ColorOsPanelDimensions.MAX_HEIGHT to px(645, density),
            ColorOsPanelDimensions.MARGIN_MIN to px(16, density),
            ColorOsPanelDimensions.MARGIN_MAX to px(40, density),
        )

        val resolved = ColorOsPanelDimensions.resolve(host::get, density)

        assertEquals(px(365, density), resolved.maxWidth)
        assertEquals(px(645, density), resolved.maxHeight)
        assertEquals(px(16, density), resolved.minMargin)
        assertEquals(px(40, density), resolved.maxMargin)
        assertEquals(0.6f, resolved.portraitHeightRatio)
        assertEquals(listOf(ColorOsPanelDimensions.PORTRAIT_RATIO_FALLBACK), resolved.fallbacks)

        val geometry = resolved.toGeometry(px(12, density))
        // 1264x2778（313dp 宽小屏，真机 RMX5010 的典型值）：60% 屏幕高度小于 max_height。
        val small = AllAppsPanelGeometry.calculate(
            1264, 2778, geometry, AllAppsPanelGeometry.Mode.Portrait, leftSide = true,
        )
        val expectedHeight = minOf(px(645, density), (2778 * 0.6f).toInt())
        assertEquals(expectedHeight, small.height)
        assertEquals((2778 - expectedHeight) / 2, small.top)
        assertEquals("宽度仍是 min(max_width, 屏宽 - 2*margin_min)", 1264 - 2 * px(16, density), small.width)
        assertEquals("左侧触发贴左边 gap", px(12, density), small.left)

        // 更高的屏幕：60% 超过 max_height 时仍被 max_height 封顶并居中。
        val tall = AllAppsPanelGeometry.calculate(
            1264, 4000, geometry, AllAppsPanelGeometry.Mode.Portrait, leftSide = false,
        )
        assertEquals(px(645, density), tall.height)
        assertEquals((4000 - px(645, density)) / 2, tall.top)
        assertEquals("右侧触发镜像贴右边 gap", 1264 - px(12, density) - tall.width, tall.left)
    }

    @Test
    fun `15 竖屏遇到大底边安全区时高度收口到屏幕内不越界`() {
        val density = 3.5f
        val host = mapOf(
            ColorOsPanelDimensions.MAX_WIDTH to px(365, density),
            ColorOsPanelDimensions.MAX_HEIGHT to px(645, density),
            ColorOsPanelDimensions.MARGIN_MIN to px(16, density),
            ColorOsPanelDimensions.MARGIN_MAX to px(40, density),
        )
        val geometry = ColorOsPanelDimensions.resolve(host::get, density).toGeometry(px(12, density))

        val bounds = AllAppsPanelGeometry.calculate(
            1264, 2778, geometry, AllAppsPanelGeometry.Mode.Portrait, leftSide = true,
            insetLeft = 0, insetTop = 100, insetRight = 0, insetBottom = 1600,
        )

        assertTrue(bounds.top >= 100)
        assertTrue(bounds.top + bounds.height <= 2778 - 1600)
        assertTrue(bounds.height > 0)
    }

    @Test
    fun `主资源与同义资源都缺失时按 density 使用默认尺寸`() {
        val density = 3f
        val resolved = ColorOsPanelDimensions.resolve({ null }, density)

        assertEquals(px(360, density), resolved.maxWidth)
        assertEquals(px(640, density), resolved.maxHeight)
        assertEquals(px(578, density), resolved.portraitHeight)
        assertEquals(px(16, density), resolved.minMargin)
        assertEquals(px(40, density), resolved.maxMargin)
        assertNull("完全读不到宿主尺寸时不猜 15，沿用 17 参考默认高度", resolved.portraitHeightRatio)
        assertEquals(5, resolved.fallbacks.size)
        assertTrue(resolved.fallbacks.all { it.contains("_DEFAULT_") })
    }

    @Test
    fun `零值负值与非法 density 都不会产生非正尺寸`() {
        val resolved = ColorOsPanelDimensions.resolve({ -8 }, 0f)

        assertEquals(360, resolved.maxWidth)
        assertEquals(640, resolved.maxHeight)
        assertEquals(578, resolved.portraitHeight)
        assertEquals(16, resolved.minMargin)
        assertEquals(40, resolved.maxMargin)
        assertNull(resolved.portraitHeightRatio)
        assertTrue(resolved.fallbacks.all { it.contains("_DEFAULT_") })
    }

    @Test
    fun `几何结果保留 gap 且所有尺寸为正`() {
        val resolved = ColorOsPanelDimensions.resolve({ null }, 2f)
        val geometry = resolved.toGeometry(20)

        assertEquals(20, geometry.gap)
        assertTrue(geometry.maxWidth > 0 && geometry.maxHeight > 0 && geometry.portraitHeight > 0)
        assertTrue(geometry.minMargin > 0 && geometry.maxMargin > 0)
    }

    @Test
    fun `gap 优先宿主方法值 失败后依次回退宿主资源与默认值`() {
        assertEquals(33, ColorOsPanelDimensions.resolveGap(33, { 44 }, 2.75f).pixels)
        assertNull(ColorOsPanelDimensions.resolveGap(33, { 44 }, 2.75f).fallback)
        assertEquals(0, ColorOsPanelDimensions.resolveGap(0, { 44 }, 2.75f).pixels)

        val alias = ColorOsPanelDimensions.resolveGap(
            null,
            { name -> if (name == "panel_gap_small_screen") 44 else null },
            2.75f,
        )
        assertEquals(44, alias.pixels)
        assertEquals("PANEL_DIMEN_FALLBACK_panel_gap_ALIAS_panel_gap_small_screen_44", alias.fallback)

        val default = ColorOsPanelDimensions.resolveGap(null, { null }, 2f)
        assertEquals(px(12, 2f), default.pixels)
        assertEquals("PANEL_DIMEN_FALLBACK_panel_gap_DEFAULT_" + px(12, 2f), default.fallback)
    }
}
