package io.github.hoerire.free.window

import io.github.hoerire.free.gesture.CornerSide
import io.github.hoerire.free.gesture.GesturePoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.window.radial.OverlaySafeInsets
import io.github.hoerire.free.window.radial.CornerRadialLayoutRequest
import io.github.hoerire.free.window.radial.CornerRadialLayoutResolver

/**
 * 布局换算只做两件事：把宿主数据交给几何计算，再把结果原样交回。
 * 两套让位口径不能混用：菜单只让系统栏，面板还要让手势区与圆角。
 */
class CornerRadialLayoutResolverTest {
    private var fontReads = 0
    private val resolver =
        CornerRadialLayoutResolver(
            radialInsets = { OverlaySafeInsets(left = 10f, top = 20f, right = 30f, bottom = 40f) },
            systemIconSize = { 60f },
            fontScale = {
                fontReads++
                1.5f
            },
        )
    private val panelSafeArea = OverlaySafeInsets(left = 0f, top = 100f, right = 0f, bottom = 120f)

    private fun request(side: CornerSide = CornerSide.Left) =
        CornerRadialLayoutRequest(
            side = side,
            radialSlots = 5,
            hitRangeDp = 100,
            iconSizeDp = 44,
            radiusPercent = 100,
            panelItemCount = 6,
        )

    @Test
    fun `菜单的扇形按菜单自己的让位布局`() {
        val result =
            resolver.resolve(
                widthPx = 1080,
                heightPx = 2400,
                safeArea = panelSafeArea,
                density = 3f,
                request = request(),
            )

        // 左侧菜单的圆心在左侧让位之后、底部让位之上。
        assertEquals(GesturePoint(10f, 2360f), result.layout.origin)
        assertEquals(5, result.layout.itemCenters.size)
        assertTrue(result.layout.itemCenters.all { it.x >= 10f && it.y <= 2360f })
    }

    @Test
    fun `右侧菜单的圆心落在右侧让位之前`() {
        val result =
            resolver.resolve(
                widthPx = 1080,
                heightPx = 2400,
                safeArea = panelSafeArea,
                density = 3f,
                request = request(side = CornerSide.Right),
            )

        assertEquals(1050f, result.layout.origin.x, 0f)
        assertEquals(CornerSide.Right, result.layout.side)
    }

    @Test
    fun `设置值原样交给几何计算`() {
        val result =
            resolver.resolve(
                widthPx = 1080,
                heightPx = 2400,
                safeArea = panelSafeArea,
                density = 3f,
                request = request(),
            )

        assertEquals(300f, result.metrics.radial.selectionEnterRadius, 0.001f)
        assertEquals(1, fontReads)
    }

    @Test
    fun `面板按整页让位计算且不超出窗口`() {
        val result =
            resolver.resolve(
                widthPx = 1080,
                heightPx = 2400,
                safeArea = panelSafeArea,
                density = 3f,
                request = request(),
            )

        val bounds = result.metrics.panel.bounds
        assertTrue(bounds.left >= 0f)
        assertTrue(bounds.right <= 1080f)
        assertTrue(bounds.bottom <= 2400f - 120f + 0.001f)
    }
}
