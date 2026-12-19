package io.github.hoerire.free.logic

/**
 * 状态图标补位的几何计算（纯数值）。
 *
 * 容器采用固定槽位，图标隐藏后其槽位仍然占宽。补位把位于格子右侧的空档宽度累加到该格子的
 * 位移上，叠加在宿主给出的基准 translationX 之上；被隐藏的格子自身不补位。
 */
internal object StatusIconShiftGeometry {
    /** 一个空档：被隐藏格子的基准 translationX 与宽度。 */
    class Hole(val base: Float, val width: Float)

    /**
     * [base] 这一格应补的位移：基准位置在 [base] 右侧的空档宽度之和。
     * [isSelected] 为 true（该格自身被隐藏）时为 0。
     */
    fun shiftFor(base: Float, isSelected: Boolean, holes: List<Hole>): Float {
        if (isSelected) return 0f
        var shift = 0f
        for (hole in holes) {
            if (hole.base > base) shift += hole.width
        }
        return shift
    }
}
