package io.github.hoerire.free.gesture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.atan2

/**
 * 底角扇形菜单的纯几何：槽位排布、左右镜像、命中圈与展开进度。
 *
 * 这些断言直接决定「手指落在哪一格」，改动前先想清楚会不会让用户点错应用。
 */
class RadialGeometryTest {
    private val tolerance = 0.001f

    private fun menu(
        width: Float = 1000f,
        height: Float = 2000f,
        radius: Float = 400f,
        slots: Int = 7,
        side: CornerSide = CornerSide.Left,
    ): RadialLayout = RadialGeometry.layout(side, width, height, radius, slots)

    /** 图标圆心相对菜单原点的极角（度）。 */
    private fun bearing(layout: RadialLayout, point: GesturePoint): Float =
        (atan2(point.y - layout.origin.y, point.x - layout.origin.x) * 180.0 / PI).toFloat()

    private fun hit(
        layout: RadialLayout,
        x: Float,
        y: Float,
        previous: Int?,
        enter: Float,
        keep: Float,
        progress: Float = 1f,
    ): Int? = RadialGeometry.selection(layout, x, y, previous, enter, keep, progress)

    @Test
    fun `半径为零时原点上不存在可命中项`() {
        val folded = menu(width = 400f, height = 890f, radius = 0f)
        assertNull(hit(folded, 0f, 890f, 0, 0f, 0f))
    }

    @Test
    fun `槽位角度由外侧向角落逐格收拢`() {
        val arc = menu(width = 400f, height = 890f, radius = 242f)
        val expected = floatArrayOf(-81f, -69f, -57f, -45f, -33f, -21f, -9f)
        val measured = arc.itemCenters.map { bearing(arc, it) }
        assertEquals("槽位数", expected.size, measured.size)
        for (slot in expected.indices) {
            assertEquals("第 $slot 格", expected[slot], measured[slot], tolerance)
        }
        val onlyMore = menu(width = 400f, height = 890f, radius = 242f, slots = 1)
        assertEquals(-45f, bearing(onlyMore, onlyMore.itemCenters.single()), tolerance)
    }

    @Test
    fun `左右两侧布局严格镜像`() {
        val left = menu(radius = 400f)
        val right = menu(radius = 400f, side = CornerSide.Right)
        assertEquals("两侧格数", left.itemCenters.size, right.itemCenters.size)
        for (slot in left.itemCenters.indices) {
            assertEquals(1000f, left.itemCenters[slot].x + right.itemCenters[slot].x, tolerance)
            assertEquals(left.itemCenters[slot].y, right.itemCenters[slot].y, tolerance)
        }
    }

    @Test
    fun `保持圈只护住当前格`() {
        val arc = menu(radius = 400f)
        val current = arc.itemCenters[2]
        val neighbor = arc.itemCenters[3]
        // 手指还在保持圈里：格位不变。
        assertEquals(2, hit(arc, current.x + 39f, current.y, 2, 30f, 42f))
        // 保持圈放大到盖住相邻格：即使手指已在邻格上也维持原格。
        assertEquals(2, hit(arc, neighbor.x, neighbor.y, 2, 30f, 100f))
        // 生产路径传 0（无保持圈）：按最近距离立即换格。
        assertEquals(3, hit(arc, neighbor.x, neighbor.y, 2, 30f, 0f))
    }

    @Test
    fun `收起进度下远处坐标不命中`() {
        val arc = menu(radius = 400f)
        val far = arc.itemCenters[3]
        // 展开进度 0：图标尚未铺开，目标格的终点位置不该被认领。
        assertNull(hit(arc, far.x, far.y, null, 120f, 0f, progress = 0f))
        // 进度偏低：命中圈还贴在原点附近，同样不认这个远处坐标。
        assertNull(hit(arc, far.x, far.y, null, 120f, 0f, progress = 0.35f))
    }

    @Test
    fun `命中圈随绘制进度同步缩放`() {
        val arc = menu(radius = 400f)
        val slot = 3
        val destination = arc.itemCenters[slot]
        val halfway = GesturePoint(
            x = arc.origin.x + (destination.x - arc.origin.x) * 0.5f,
            y = arc.origin.y + (destination.y - arc.origin.y) * 0.5f,
        )
        // 展开一半：命中的是「画到一半」的位置。
        assertEquals(slot, hit(arc, halfway.x, halfway.y, null, 120f, 0f, progress = 0.5f))
        // 同一时刻把手放到最终位置：图标还没走到那儿，不该命中。
        assertNull(hit(arc, destination.x, destination.y, null, 120f, 0f, progress = 0.5f))
        // 完全展开后，最终位置自然命中同一格。
        assertEquals(slot, hit(arc, destination.x, destination.y, null, 120f, 0f))
    }

    @Test
    fun `应用格留在屏幕内且更多格贴着底角`() {
        val screenWidth = 1000f
        val screenHeight = 2000f
        val left = menu(width = screenWidth, height = screenHeight, side = CornerSide.Left)
        val right = menu(width = screenWidth, height = screenHeight, side = CornerSide.Right)
        val leftApps = left.itemCenters.dropLast(1)
        val rightApps = right.itemCenters.dropLast(1)
        assertTrue("左侧应用格越出屏幕", leftApps.all { it.x > 0f })
        assertTrue("右侧应用格越出屏幕", rightApps.all { it.x < screenWidth })
        assertTrue("左侧更多格应比所有应用格更靠下", left.itemCenters.last().y > leftApps.maxOf { it.y })
        assertTrue("右侧更多格应比所有应用格更靠下", right.itemCenters.last().y > rightApps.maxOf { it.y })
    }
}
