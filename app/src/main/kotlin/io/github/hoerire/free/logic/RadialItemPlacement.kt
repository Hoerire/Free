package io.github.hoerire.free.logic

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot

/**
 * 一帧内整圈共用的形变参数：只取决于手指位置与展开进度，与具体是哪一格无关。
 */
internal class RadialRingDeformation(
    /** 入场过冲在水平方向上的位移（像素），可以为负。 */
    val horizontalOvershootPx: Float,
    /** 手指相对菜单原点的角度（弧度）。 */
    val fingerAngleRadians: Float,
    /** 手指贴近圆弧的程度（0..1）：落在弧线上为 1，走向圆心或滑出圆环时收敛到 0。 */
    val proximity: Float,
    /** 整圈共用的外扩比例。 */
    val globalStretch: Float,
    /** Dock 隆起的影响半径（像素）：指针正下方最高，隔一两格基本不再抬。 */
    val dockInfluencePx: Float,
    /** Dock 隆起的闸门（0..1）：展开进度不足 [RadialItemPlacement.DOCK_GATE_START_PROGRESS] 时为 0。 */
    val dockGate: Float,
    val pixelsPerBaseDp: Float,
    /** 单格外扩量的硬上限（像素）。 */
    val maxStretchPx: Float,
)

/** 一格的落位结果：圆心、画布矩阵缩放比例与缩放后的直径。 */
internal data class RadialItemPose(
    val centerX: Float,
    val centerY: Float,
    /** 画布矩阵缩放的比例。 */
    val scale: Float,
    /** 缩放后的图标直径（像素）。 */
    val diameter: Float,
)

/**
 * 菜单图标的落位：按展开进度把每一格从底角铺到扇形终态，并叠加手指带来的拉伸、Dock 隆起与选中外顶。
 *
 * 所有格共用同一条展开进度，不做错峰：错峰会拉开图标间距，视觉上连成一串残影。
 * 缩放不并入绘制尺寸而交给画布矩阵：drawImage 的目标尺寸是整数像素，尺寸逐帧变化会让图标在整数之间跳动。
 */
internal object RadialItemPlacement {
    /** Dock 隆起的影响半径（以图标直径为单位）。 */
    const val DOCK_REACH = 2.2f

    /** Dock 隆起的最大外移量（dp）：只抬指针附近，弧的两端保持不动。 */
    const val DOCK_LIFT_DP = 8f

    /** Dock 隆起开始的展开进度；展开到这里之后指针靠近才会抬起图标。 */
    const val DOCK_GATE_START_PROGRESS = 0.85f

    private const val DOCK_GATE_PROGRESS_SPAN = 0.15f

    /** 拉伸：手指贴近弧线时，整圈最多外扩的比例。 */
    const val STRETCH_GLOBAL = 0.04f

    /** 拉伸：正对手指的那一格再额外外推的比例，形成被拉起的斜向拖拽感。 */
    const val STRETCH_DIRECTIONAL = 0.06f

    /** 拉伸的生效窗口：手指到原点的距离偏离半径超过这个比例后完全不拉伸。 */
    const val STRETCH_FALLOFF = 0.75f

    /**
     * 外扩量的硬上限（dp）。
     *
     * 外扩会把图标推离手指，手指就得追着往外伸，幅度大了难以操作；单格外扩不超过这个值，
     * 保留呼吸与被拉起的观感，同时不改变手指真正要伸多远才够得着。
     */
    const val STRETCH_MAX_DP = 6f

    /**
     * 计算一帧内整圈共用的形变参数。
     *
     * @param interactive 菜单是否参与手指形变；更多面板模式与命中范围预览不参与，形变归零。
     */
    fun deform(
        anchorOnLeft: Boolean,
        originX: Float,
        originY: Float,
        radius: Float,
        iconDiameter: Float,
        pixelsPerBaseDp: Float,
        radialProgress: Float,
        horizontalOvershoot: Float,
        horizontalOvershootDp: Float,
        fingerX: Float,
        fingerY: Float,
        interactive: Boolean,
    ): RadialRingDeformation {
        val direction = if (anchorOnLeft) 1f else -1f
        val overshoot = direction * horizontalOvershootDp * pixelsPerBaseDp * horizontalOvershoot
        // 拉伸强度只看手指离圆弧有多近：手指正好落在弧线上时最大，走向圆心或滑出圆环都会平滑收敛。
        val ring = radius.coerceAtLeast(1f)
        val fingerDx = fingerX - originX
        val fingerDy = fingerY - originY
        val fingerDistance = hypot(fingerDx, fingerDy)
        val fingerAngle = atan2(fingerDy, fingerDx)
        val proximity =
            if (!interactive) {
                0f
            } else {
                (1f - abs(fingerDistance / ring - 1f) / STRETCH_FALLOFF).coerceIn(0f, 1f)
            }
        val globalStretch = 1f + STRETCH_GLOBAL * proximity
        // Dock 隆起：以手指（弹簧平滑后的位置）为圆心，越近的图标抬得越高。
        val dockInfluence = iconDiameter * DOCK_REACH
        val dockGate =
            if (!interactive) {
                0f
            } else {
                ((radialProgress - DOCK_GATE_START_PROGRESS) / DOCK_GATE_PROGRESS_SPAN).coerceIn(0f, 1f)
            }
        return RadialRingDeformation(
            horizontalOvershootPx = overshoot,
            fingerAngleRadians = fingerAngle,
            proximity = proximity,
            globalStretch = globalStretch,
            dockInfluencePx = dockInfluence,
            dockGate = dockGate,
            pixelsPerBaseDp = pixelsPerBaseDp,
            maxStretchPx = STRETCH_MAX_DP * pixelsPerBaseDp,
        )
    }

    /**
     * 计算一格的落位。
     *
     * @param ringProgress 这一格的选中进度（0..1）。
     * @param dockX Dock 圆心的横坐标（弹簧平滑后的手指位置）。
     * @param dockY Dock 圆心的纵坐标。
     */
    fun place(
        deformation: RadialRingDeformation,
        originX: Float,
        originY: Float,
        itemX: Float,
        itemY: Float,
        iconDiameter: Float,
        radialProgress: Float,
        iconScale: Float,
        contentScale: Float,
        ringProgress: Float,
        dockX: Float,
        dockY: Float,
        selectedPushPercent: Int,
        selectionScalePercent: Int,
    ): RadialItemPose {
        val localProgress = radialProgress.coerceIn(0f, 1f)
        // 拉伸：整圈按贴近程度外扩，正对手指的那一格再额外外推，
        // 观感上是手指拉起一角，而不是整块等比放大。
        val itemVectorX = itemX - originX
        val itemVectorY = itemY - originY
        val itemAngle = atan2(itemVectorY, itemVectorX)
        val facing = cos(itemAngle - deformation.fingerAngleRadians).coerceAtLeast(0f)
        val rawStretch =
            deformation.globalStretch * (1f + STRETCH_DIRECTIONAL * facing * facing * deformation.proximity)
        // 按硬上限收敛：外扩量为（外扩比例 - 1）乘以该格半径，不得超过上限。
        val itemRadius = hypot(itemVectorX, itemVectorY).coerceAtLeast(1f)
        val extra = (rawStretch - 1f) * itemRadius
        val stretch =
            if (extra > deformation.maxStretchPx) {
                1f + deformation.maxStretchPx / itemRadius
            } else {
                rawStretch
            }
        val unitX = itemVectorX / itemRadius
        val unitY = itemVectorY / itemRadius
        // Dock 隆起：只按指针距离做衰减，弧的两端保持不动。
        val dockDistance = hypot(itemX - dockX, itemY - dockY)
        val dockFalloff = (1f - dockDistance / deformation.dockInfluencePx).coerceIn(0f, 1f)
        val emphasis = maxOf(ringProgress, dockFalloff * dockFalloff)
        val dockLift = DOCK_LIFT_DP * deformation.pixelsPerBaseDp * emphasis * deformation.dockGate
        // 选中项沿半径向外顶：比例由「选中外顶」设置控制，只有选中的那一格。
        val selectedPush = ringProgress * iconDiameter * selectedPushPercent / 100f
        val radialOffset = selectedPush + dockLift
        val centerX =
            originX + itemVectorX * localProgress * stretch +
                unitX * radialOffset * localProgress + deformation.horizontalOvershootPx * localProgress
        val centerY =
            originY + itemVectorY * localProgress * stretch +
                unitY * radialOffset * localProgress
        // 选中放大：只作用于被选中的那一格，邻格不放大。
        val emphasisScale = 1f + selectionScalePercent / 100f * ringProgress
        val scale = iconScale * contentScale * emphasisScale
        return RadialItemPose(
            centerX = centerX,
            centerY = centerY,
            scale = scale,
            diameter = iconDiameter * scale,
        )
    }
}
