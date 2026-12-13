package io.github.hoerire.free.gesture

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

internal data class GesturePoint(
    val x: Float,
    val y: Float,
)

internal data class RadialLayout(
    val side: CornerSide, val origin: GesturePoint,
    val radius: Float, val itemCenters: List<GesturePoint>,
)

internal object RadialGeometry {
    /** 菜单张开的总角度。图标半径的间距也按它反推（见 `RadialIconGeometry`）。 */
    internal const val SPAN_DEGREES = 84f

    /** 圆弧两端各让出的角度（布局用）。 */
    internal const val SAFE_DEGREES = 3f

    fun layout(
        side: CornerSide,
        width: Float,
        height: Float,
        radius: Float,
        itemCount: Int,
        offsetX: Float = 0f,
        offsetY: Float = 0f,
    ): RadialLayout {
        val pivot =
            GesturePoint(
                x = offsetX + if (side == CornerSide.Left) 0f else width,
                y = offsetY + height,
            )
        if (itemCount <= 0) return RadialLayout(side, pivot, radius, emptyList())
        val sector = SPAN_DEGREES / itemCount
        val centers =
            (0 until itemCount).map { index ->
                // 离角落最近的 0 号槽留给“更多”；应用则按列表顺序由外向内排，
                // 因此列表第一个应用使用最外侧的槽位，避免设置页与菜单视觉顺序相反。
                val slot = itemCount - 1 - index
                val degrees = slotDegrees(side, slot + 0.5f, sector)
                val radians = degrees * PI.toFloat() / 180f
                GesturePoint(
                    x = pivot.x + cos(radians) * radius,
                    y = pivot.y + sin(radians) * radius,
                )
            }
        return RadialLayout(side, pivot, radius, centers)
    }

    /**
     * 命中判定。
     *
     * [progress] 是展开进度（0..1）：图标按它从角落铺开，命中圈必须跟着同比例缩，
     * 否则展开途中图标还挤在底角、命中圈却已经是满半径，快速轻扫会在"一坨"上误选。
     * 传 1 表示已经展开完毕（保持挂起后的点选就走这条）。
     */
    fun selection(
        layout: RadialLayout,
        x: Float,
        y: Float,
        previous: Int?,
        enterRadius: Float, keepRadius: Float,
        progress: Float = 1f,
    ): Int? {
        val ring = layout.radius
        if (ring <= 0f) return null
        // 整条几何（半径、进入半径、保持半径）按同一比例缩放：手指相对圆心的位置不变，
        // 命中圈始终贴在画出来的图标上。
        val grow = progress.coerceIn(0f, 1f)
        if (grow <= 0f) return null
        val centers = drawnCenters(layout, grow)
        if (keepsPrevious(centers, previous, keepRadius, grow, x, y)) return previous
        // 命中范围以「屏幕直角（菜单原点）」为基准：离原点的距离落在圆弧半径 ±enter 的环带内
        // 就算命中，再按角度取最近的那一格。不能按图标圆心判距离，那样手指必须先精确滑到
        // 某个图标附近才响应，圈看起来很大、实际却要越过圈才选中。
        val offRing = hypot(x - layout.origin.x, y - layout.origin.y) - ring * grow
        if (abs(offRing) > enterRadius * grow) return null
        return nearestCell(centers, x, y)
    }

    private fun slotDegrees(side: CornerSide, position: Float, sector: Float): Float =
        if (side == CornerSide.Left) {
            -SAFE_DEGREES - position * sector
        } else {
            -180f + SAFE_DEGREES + position * sector
        }

    /** 展开途中图标还在往角落收：坐标按同一比例从原点缩放出来。 */
    private fun drawnCenters(layout: RadialLayout, grow: Float): List<GesturePoint> {
        if (grow >= 1f) return layout.itemCenters
        val pivot = layout.origin
        return layout.itemCenters.map { cell ->
            GesturePoint(
                x = pivot.x + (cell.x - pivot.x) * grow,
                y = pivot.y + (cell.y - pivot.y) * grow,
            )
        }
    }

    /** 保持圈内不换格：keepRadius <= 0 表示没有保持圈，立刻按最近距离判定。 */
    private fun keepsPrevious(
        centers: List<GesturePoint>,
        previous: Int?,
        keepRadius: Float,
        grow: Float,
        x: Float,
        y: Float,
    ): Boolean {
        if (previous == null || keepRadius <= 0f) return false
        if (previous !in centers.indices) return false
        val cell = centers[previous]
        return hypot(x - cell.x, y - cell.y) <= keepRadius * grow
    }

    private fun nearestCell(centers: List<GesturePoint>, x: Float, y: Float): Int? =
        centers.indices.minByOrNull { index ->
            val cell = centers[index]
            hypot(x - cell.x, y - cell.y)
        }
}
