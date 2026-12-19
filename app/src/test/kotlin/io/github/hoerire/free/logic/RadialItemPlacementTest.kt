package io.github.hoerire.free.logic

import io.github.hoerire.free.gesture.CornerSide
import io.github.hoerire.free.gesture.RadialGeometry
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import org.junit.Assert.assertEquals
import org.junit.Test
import io.github.hoerire.free.logic.radial.RadialItemPose
import io.github.hoerire.free.logic.radial.RadialItemPlacement

class RadialItemPlacementTest {
    private val originX = 400f
    private val originY = 800f
    private val radius = 242f
    private val iconDiameter = 44f
    private val pixelsPerBaseDp = 1f
    private val overshootDp = 6f
    private val layout =
        RadialGeometry.layout(
            side = CornerSide.Right,
            width = originX,
            height = originY,
            radius = radius,
            itemCount = 5,
        )

    private fun place(
        itemIndex: Int = 2,
        radialProgress: Float = 1f,
        ringProgress: Float = 0f,
        fingerX: Float = 10f,
        fingerY: Float = 10f,
        dockX: Float = 10f,
        dockY: Float = 10f,
        interactive: Boolean = true,
        selectedPushPercent: Int = 0,
        selectionScalePercent: Int = 0,
        iconScale: Float = 1f,
        contentScale: Float = 1f,
    ): RadialItemPose {
        val item = layout.itemCenters[itemIndex]
        val deformation =
            RadialItemPlacement.deform(
                anchorOnLeft = false,
                originX = originX,
                originY = originY,
                radius = radius,
                iconDiameter = iconDiameter,
                pixelsPerBaseDp = pixelsPerBaseDp,
                radialProgress = radialProgress,
                horizontalOvershoot = 0f,
                horizontalOvershootDp = overshootDp,
                fingerX = fingerX,
                fingerY = fingerY,
                interactive = interactive,
            )
        return RadialItemPlacement.place(
            deformation = deformation,
            originX = originX,
            originY = originY,
            itemX = item.x,
            itemY = item.y,
            iconDiameter = iconDiameter,
            radialProgress = radialProgress,
            iconScale = iconScale,
            contentScale = contentScale,
            ringProgress = ringProgress,
            dockX = dockX,
            dockY = dockY,
            selectedPushPercent = selectedPushPercent,
            selectionScalePercent = selectionScalePercent,
        )
    }

    /** 拆分前写在绘制循环里的算式，作为等价性对照。 */
    private fun reference(
        itemIndex: Int,
        radialProgress: Float,
        ringProgress: Float,
        fingerX: Float,
        fingerY: Float,
        dockX: Float,
        dockY: Float,
        interactive: Boolean,
        selectedPushPercent: Int,
        selectionScalePercent: Int,
        iconScale: Float,
        contentScale: Float,
    ): FloatArray {
        val item = layout.itemCenters[itemIndex]
        val ring = radius.coerceAtLeast(1f)
        val fingerDx = fingerX - originX
        val fingerDy = fingerY - originY
        val fingerAngle = atan2(fingerDy, fingerDx)
        val proximity =
            if (interactive) {
                (1f - abs(hypot(fingerDx, fingerDy) / ring - 1f) / 0.75f).coerceIn(0f, 1f)
            } else {
                0f
            }
        val globalStretch = 1f + 0.04f * proximity
        val dockGate =
            if (interactive) {
                ((radialProgress - 0.85f) / 0.15f).coerceIn(0f, 1f)
            } else {
                0f
            }
        val localProgress = radialProgress.coerceIn(0f, 1f)
        val itemVectorX = item.x - originX
        val itemVectorY = item.y - originY
        val itemAngle = atan2(itemVectorY, itemVectorX)
        val facing = cos(itemAngle - fingerAngle).coerceAtLeast(0f)
        val rawStretch = globalStretch * (1f + 0.06f * facing * facing * proximity)
        val itemRadius = hypot(itemVectorX, itemVectorY).coerceAtLeast(1f)
        val extra = (rawStretch - 1f) * itemRadius
        val stretch = if (extra > 6f) 1f + 6f / itemRadius else rawStretch
        val unitX = itemVectorX / itemRadius
        val unitY = itemVectorY / itemRadius
        val dockFalloff = (1f - hypot(item.x - dockX, item.y - dockY) / (iconDiameter * 2.2f)).coerceIn(0f, 1f)
        val emphasis = maxOf(ringProgress, dockFalloff * dockFalloff)
        val dockLift = 8f * emphasis * dockGate
        val radialOffset = ringProgress * iconDiameter * selectedPushPercent / 100f + dockLift
        val centerX =
            originX + itemVectorX * localProgress * stretch +
                unitX * radialOffset * localProgress
        val centerY =
            originY + itemVectorY * localProgress * stretch +
                unitY * radialOffset * localProgress
        val scale = iconScale * contentScale * (1f + selectionScalePercent / 100f * ringProgress)
        return floatArrayOf(centerX, centerY, scale, iconDiameter * scale)
    }

    private fun assertSamePlacement(expected: FloatArray, actual: RadialItemPose) {
        assertEquals(expected[0], actual.centerX, 0f)
        assertEquals(expected[1], actual.centerY, 0f)
        assertEquals(expected[2], actual.scale, 0f)
        assertEquals(expected[3], actual.diameter, 0f)
    }

    @Test
    fun `与拆分前的内联算式逐位一致`() {
        val progresses = listOf(0f, 0.3f, 0.85f, 0.9f, 1f)
        val rings = listOf(0f, 0.4f, 1f)
        for (item in 0 until 5) {
            for (progress in progresses) {
                for (ring in rings) {
                    // 手指与 Dock 分别取格子附近、弧线上与远处三类位置。
                    val spots =
                        listOf(
                            layout.itemCenters[item],
                            layout.itemCenters[(item + 2) % 5],
                            io.github.hoerire.free.gesture.GesturePoint(20f, 780f),
                        )
                    for (finger in spots) {
                        for (dock in spots) {
                            for (interactive in listOf(true, false)) {
                                val expected =
                                    reference(
                                        itemIndex = item,
                                        radialProgress = progress,
                                        ringProgress = ring,
                                        fingerX = finger.x,
                                        fingerY = finger.y,
                                        dockX = dock.x,
                                        dockY = dock.y,
                                        interactive = interactive,
                                        selectedPushPercent = 5,
                                        selectionScalePercent = 20,
                                        iconScale = 0.95f,
                                        contentScale = 0.97f,
                                    )
                                val actual =
                                    place(
                                        itemIndex = item,
                                        radialProgress = progress,
                                        ringProgress = ring,
                                        fingerX = finger.x,
                                        fingerY = finger.y,
                                        dockX = dock.x,
                                        dockY = dock.y,
                                        interactive = interactive,
                                        selectedPushPercent = 5,
                                        selectionScalePercent = 20,
                                        iconScale = 0.95f,
                                        contentScale = 0.97f,
                                    )
                                assertSamePlacement(expected, actual)
                            }
                        }
                    }
                }
            }
        }
    }

    @Test
    fun `手指远离时图标落在扇形终态且不缩放`() {
        val item = layout.itemCenters[2]
        val placement = place()

        assertEquals(item.x, placement.centerX, 0f)
        assertEquals(item.y, placement.centerY, 0f)
        assertEquals(1f, placement.scale, 0f)
        assertEquals(iconDiameter, placement.diameter, 0f)
    }

    @Test
    fun `展开进度减半时图标落在原点与终点的中点`() {
        val item = layout.itemCenters[2]
        val placement = place(radialProgress = 0.5f)

        assertEquals(originX + (item.x - originX) * 0.5f, placement.centerX, 0.0001f)
        assertEquals(originY + (item.y - originY) * 0.5f, placement.centerY, 0.0001f)
    }

    @Test
    fun `手指压在弧线上时单格外扩不超过 6dp`() {
        val item = layout.itemCenters[2]
        val placement = place(fingerX = item.x, fingerY = item.y)

        val lifted = hypot(placement.centerX - originX, placement.centerY - originY)
        assertEquals(radius + RadialItemPlacement.STRETCH_MAX_DP * pixelsPerBaseDp, lifted, 0.001f)
    }

    @Test
    fun `更多面板模式与命中范围预览不参与形变`() {
        val item = layout.itemCenters[2]
        val placement =
            place(
                fingerX = item.x,
                fingerY = item.y,
                dockX = item.x,
                dockY = item.y,
                interactive = false,
            )

        assertEquals(item.x, placement.centerX, 0f)
        assertEquals(item.y, placement.centerY, 0f)
        assertEquals(1f, placement.scale, 0f)
    }

    @Test
    fun `Dock 隆起只在展开后段生效且只抬指针附近`() {
        val item = layout.itemCenters[2]
        val dockAway = place(radialProgress = 0.5f)
        val gated = place(radialProgress = 0.5f, dockX = item.x, dockY = item.y)
        val lifted = place(radialProgress = 1f, dockX = item.x, dockY = item.y)

        assertEquals(dockAway.centerX, gated.centerX, 0f)
        assertEquals(dockAway.centerY, gated.centerY, 0f)
        val unitX = (item.x - originX) / radius
        val unitY = (item.y - originY) / radius
        assertEquals(item.x + unitX * RadialItemPlacement.DOCK_LIFT_DP, lifted.centerX, 0.0001f)
        assertEquals(item.y + unitY * RadialItemPlacement.DOCK_LIFT_DP, lifted.centerY, 0.0001f)
    }

    @Test
    fun `选中格沿半径外顶并放大`() {
        val item = layout.itemCenters[2]
        val selected = place(ringProgress = 1f, selectedPushPercent = 5, selectionScalePercent = 20)

        // 展开到位后选中进度同时计入 Dock 隆起的强调量，外顶量与隆起量沿半径叠加。
        val unitX = (item.x - originX) / radius
        val unitY = (item.y - originY) / radius
        val offset = iconDiameter * 5 / 100f + RadialItemPlacement.DOCK_LIFT_DP * pixelsPerBaseDp
        assertEquals(item.x + unitX * offset, selected.centerX, 0.0001f)
        assertEquals(item.y + unitY * offset, selected.centerY, 0.0001f)
        assertEquals(1.2f, selected.scale, 0.0001f)
    }
}
