package io.github.hoerire.free.logic

import io.github.hoerire.free.logic.icon.StatusIconShiftGeometry.Hole
import org.junit.Assert.assertEquals
import org.junit.Test
import io.github.hoerire.free.logic.icon.StatusIconShiftGeometry

/**
 * 状态图标补位的几何回归：位于空档左侧的格子右移，位移为它右侧全部空档的宽度之和，
 * 空档右侧的格子与被隐藏的格子不动。
 */
class StatusIconShiftGeometryTest {

    private fun shift(
        base: Float,
        isSelected: Boolean = false,
        holes: List<Hole> = emptyList(),
    ): Float = StatusIconShiftGeometry.shiftFor(base, isSelected, holes)

    @Test
    fun `没有空档时不位移`() {
        assertEquals(0f, shift(120f), 0f)
    }

    @Test
    fun `空档左侧的格子补上空档宽度`() {
        // 基准 40 的网速被隐藏：基准 0 的图标右移 40，补上网速留下的空档。
        val holes = listOf(Hole(base = 40f, width = 40f))
        assertEquals(40f, shift(0f, holes = holes), 0f)
        assertEquals(40f, shift(39f, holes = holes), 0f)
    }

    @Test
    fun `空档右侧的格子不位移`() {
        val holes = listOf(Hole(base = 40f, width = 40f))
        assertEquals(0f, shift(90f, holes = holes), 0f)
    }

    @Test
    fun `与空档同一基准的格子不位移`() {
        // 比较使用严格大于：基准与空档相同的格子视为空档右侧。
        val holes = listOf(Hole(base = 90f, width = 60f))
        assertEquals(0f, shift(90f, holes = holes), 0f)
    }

    @Test
    fun `右侧多个空档的宽度累加`() {
        val holes = listOf(
            Hole(base = 40f, width = 40f),
            Hole(base = 100f, width = 60f),
        )
        assertEquals(100f, shift(0f, holes = holes), 0f)
        assertEquals(60f, shift(60f, holes = holes), 0f)
        assertEquals(0f, shift(150f, holes = holes), 0f)
    }

    @Test
    fun `被隐藏的格子自身不补位`() {
        // 该格右侧虽有空档，但它自身也在被隐藏之列，不写入位移。
        val holes = listOf(
            Hole(base = 60f, width = 50f),
            Hole(base = 110f, width = 30f),
        )
        assertEquals(0f, shift(60f, isSelected = true, holes = holes), 0f)
    }

    @Test
    fun `整排图标按各自基准补位`() {
        // 依次为 时钟(基准 0) 网速(60，隐藏) 蓝牙(110，隐藏) 电池(140)。
        val holes = listOf(
            Hole(base = 60f, width = 50f),
            Hole(base = 110f, width = 30f),
        )
        assertEquals(80f, shift(0f, holes = holes), 0f)
        assertEquals(0f, shift(140f, holes = holes), 0f)
    }
}
