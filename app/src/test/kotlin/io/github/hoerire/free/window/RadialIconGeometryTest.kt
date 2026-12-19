package io.github.hoerire.free.window

import io.github.hoerire.free.gesture.CornerSide
import io.github.hoerire.free.gesture.RadialGeometry
import kotlin.math.hypot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.window.radial.OverlaySafeInsets
import io.github.hoerire.free.window.radial.RadialIconGeometry

class RadialIconGeometryTest {
    private fun radial(
        width: Float = 400f,
        height: Float = 890f,
        density: Float = 1f,
        insets: OverlaySafeInsets = OverlaySafeInsets(),
        count: Int = 7,
    ) = RadialIconGeometry.fit(width, height, density, insets, count)

    @Test
    fun `基准窗口的半径与图标尺寸不随条目数变化`() {
        (1..7).forEach { items ->
            val metrics = radial(count = items)
            assertEquals("itemCount=$items", 242f, metrics.radius, 0.001f)
            assertEquals("itemCount=$items", 44f, metrics.iconDiameter, 0.001f)
            assertEquals("底板与图标同径", metrics.iconDiameter, metrics.plateDiameter, 0f)
            assertEquals(3.25f, metrics.itemPadding, 0.001f)
            assertEquals(1f, metrics.pixelsPerBaseDp, 0.001f)
        }
    }

    @Test
    fun `窗口整体放大时半径图标与命中圈同倍率`() {
        val baseline = radial()
        listOf(0.4f, 0.8f, 1.5f, 2.1f).forEach { factor ->
            val scaled = radial(width = 400f * factor, height = 890f * factor)
            assertEquals(baseline.radius * factor, scaled.radius, 0.001f)
            assertEquals(baseline.iconDiameter * factor, scaled.iconDiameter, 0.001f)
            assertEquals(baseline.selectionEnterRadius * factor, scaled.selectionEnterRadius, 0.001f)
            assertEquals(baseline.selectionKeepRadius * factor, scaled.selectionKeepRadius, 0.001f)
        }
    }

    @Test
    fun `等价 dp 窗口在任意密度下得到同一套几何`() {
        val expected = radial()
        listOf(1f, 2.75f, 3f, 3.5f, 4f).forEach { density ->
            val actual = radial(width = 400f * density, height = 890f * density, density = density)
            assertEquals("density=$density", expected.radius, actual.radius / density, 0.001f)
            assertEquals("density=$density", expected.iconDiameter, actual.iconDiameter / density, 0.001f)
        }
        // 像素窗口不变、只改系统显示大小时，视觉占比必须一致。
        assertEquals(radial(density = 1f), radial(density = 2f))
    }

    @Test
    fun `旋转屏幕后短边尺度决定一切`() {
        assertEquals(radial(width = 400f, height = 890f), radial(width = 890f, height = 400f))
    }

    @Test
    fun `安全区收紧时几何等比缩小且与条目数无关`() {
        val insets = OverlaySafeInsets(left = 170f, right = 170f, top = 50f, bottom = 100f)
        val full = radial()
        val narrow = radial(insets = insets)

        assertTrue(narrow.radius < full.radius)
        assertEquals(242f / 44f, narrow.radius / narrow.iconDiameter, 0.001f)
        // 默认命中圈取 2.5 倍图标直径；保持圈为 0，离开圆心立刻换格。
        assertEquals(2.5f, narrow.selectionEnterRadius / narrow.iconDiameter, 0.001f)
        assertEquals(0f, narrow.selectionKeepRadius, 0.001f)
        (1..7).forEach { items ->
            assertEquals("itemCount=$items", narrow, radial(insets = insets, count = items))
        }
    }

    @Test
    fun `选中圈贴住安全区且相邻条目互不重叠`() {
        val windows = listOf(160f to 300f, 400f to 890f, 890f to 400f, 840f to 1100f)
        val variants = listOf(OverlaySafeInsets(), OverlaySafeInsets(30f, 70f, 90f, 120f))
        for ((width, height) in windows) {
            for (insets in variants) {
                for (items in 1..7) {
                    assertRingLayout(width, height, insets, items)
                }
            }
        }
    }

    private fun assertRingLayout(
        width: Float,
        height: Float,
        insets: OverlaySafeInsets,
        items: Int,
    ) {
        val metrics = radial(width = width, height = height, insets = insets, count = items)
        val iconRadius = metrics.iconDiameter / 2f
        val extent = iconRadius + metrics.itemPadding
        for (side in CornerSide.entries) {
            val layout = RadialGeometry.layout(
                side = side,
                width = width - insets.left - insets.right,
                height = height - insets.top - insets.bottom,
                radius = metrics.radius,
                itemCount = items,
                offsetX = insets.left,
                offsetY = insets.top,
            )
            layout.itemCenters.forEachIndexed { index, center ->
                assertTrue("$side/$items 左沿越界", center.x - extent >= insets.left - 0.001f)
                assertTrue("$side/$items 右沿越界", center.x + extent <= width - insets.right + 0.001f)
                assertTrue("$side/$items 上沿越界", center.y - extent >= insets.top - 0.001f)
                assertTrue("$side/$items 下沿越界", center.y + extent <= height - insets.bottom + 0.001f)
                layout.itemCenters.drop(index + 1).forEach { other ->
                    val gap = hypot(center.x - other.x, center.y - other.y)
                    assertTrue("$side/$items 第 $index 格重叠", gap >= extent + iconRadius)
                }
            }
        }
    }

    @Test
    fun `安全区被完全吃掉时退化为不可见几何`() {
        val metrics = radial(insets = OverlaySafeInsets(left = 400f))
        assertEquals(0f, metrics.radius, 0f)
        assertEquals(0f, metrics.iconDiameter, 0f)
    }
}
