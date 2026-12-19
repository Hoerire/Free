package io.github.hoerire.free.logic

import kotlin.math.sin

/** 选中流光在一格上的几何：外发光、常亮光圈、星头的位置与粗细。 */
internal data class RadialShimmerFrame(
    /** 外发光的半径与不透明度（未乘选中进度）。 */
    val glowRadius: Float,
    val glowAlpha: Float,
    /** 常亮光圈与流星尾迹所在圆的半径（像素）。 */
    val arcRadius: Float,
    /** 光带宽度（像素）；星头与尾迹的粗细都由它换算。 */
    val arcWidth: Float,
    /** 常亮光圈的不透明度：已含呼吸起伏。 */
    val ringAlpha: Float,
    /** 常亮光圈的线宽（像素）。 */
    val ringStrokeWidth: Float,
    /** 尾迹与星头的不透明度（未按尾迹位置衰减）。 */
    val arcAlpha: Float,
    /** 星头的角度（度）。 */
    val headAngleDegrees: Float,
    val headX: Float,
    val headY: Float,
    /** 五角星的外接半径（像素）。 */
    val starRadius: Float,
    /** 星头外晕的半径与不透明度。 */
    val starGlowRadius: Float,
    val starGlowAlpha: Float,
)

/**
 * 选中流光的几何：由图标尺寸、流光参数与旋转相位算出光圈、尾迹与星头的位置和粗细。
 *
 * 光圈整圈常亮并随旋转做一次呼吸（角度连续，不会跳变）：只在头尾之间画一段时，光带转过去之后这一格就空了；
 * 常亮光圈让选中态表现为持续发光，尾迹是其中跑得最快的一段。
 */
internal object RadialShimmerGeometry {
    /** 呼吸的下限与幅度：光圈亮度随旋转相位在 0.78 到 1 之间起伏。 */
    private const val BREATH_FLOOR = 0.78f
    private const val BREATH_AMPLITUDE = 0.22f

    /** 常亮光圈的亮度与粗细（相对设置里的光带宽度）。 */
    const val METEOR_RING_ALPHA = 0.32f
    const val METEOR_RING_WIDTH_SCALE = 0.62f

    /** 光带与尾迹的最小线宽（像素）。 */
    const val METEOR_MIN_WIDTH_PX = 1.2f

    /** 星头：外接半径相对光带宽度的比例，以及外晕的倍数、亮度与最小半径。 */
    const val METEOR_STAR_RADIUS_SCALE = 0.40f
    const val METEOR_MIN_STAR_RADIUS_PX = 1.4f
    const val METEOR_STAR_GLOW_SCALE = 1.5f
    const val METEOR_STAR_GLOW_ALPHA = 0.55f

    /**
     * 算出一格在这一帧的流光几何。
     *
     * @param diameter 缩放后的图标直径（像素）。
     * @param scale 画布矩阵缩放比例；光带按它同比缩放。
     * @param ringProgress 这一格的选中进度（0..1）。
     * @param shimmerAngleDegrees 选中流光的旋转相位（度）。
     */
    fun frame(
        centerX: Float,
        centerY: Float,
        diameter: Float,
        scale: Float,
        itemPadding: Float,
        ringProgress: Float,
        contentAlpha: Float,
        shimmerAngleDegrees: Float,
        glowAlphaPercent: Int,
        glowRadiusPercent: Int,
        arcAlphaPercent: Int,
        arcWidthPercent: Int,
        arcGapPercent: Int,
    ): RadialShimmerFrame {
        val glowRadius = diameter * glowRadiusPercent / 100f
        val arcRadius = diameter / 2f + itemPadding * scale * arcGapPercent / 100f
        val arcWidth = itemPadding * scale * arcWidthPercent / 100f
        val ringAlpha = ringProgress * contentAlpha
        val arcAlpha = ringAlpha * arcAlphaPercent / 100f
        val breath =
            BREATH_FLOOR + BREATH_AMPLITUDE * sin(Math.toRadians(shimmerAngleDegrees.toDouble()).toFloat())
        val headAngle = shimmerAngleDegrees + RadialMeteorTail.SWEEP_DEGREES
        val radians = Math.toRadians(headAngle.toDouble())
        val headX = centerX + arcRadius * Math.cos(radians).toFloat()
        val headY = centerY + arcRadius * Math.sin(radians).toFloat()
        val starRadius =
            (arcWidth * METEOR_STAR_RADIUS_SCALE).coerceAtLeast(METEOR_MIN_STAR_RADIUS_PX)
        return RadialShimmerFrame(
            glowRadius = glowRadius,
            glowAlpha = glowAlphaPercent / 100f,
            arcRadius = arcRadius,
            arcWidth = arcWidth,
            ringAlpha = arcAlpha * METEOR_RING_ALPHA * breath,
            ringStrokeWidth = (arcWidth * METEOR_RING_WIDTH_SCALE).coerceAtLeast(METEOR_MIN_WIDTH_PX),
            arcAlpha = arcAlpha,
            headAngleDegrees = headAngle,
            headX = headX,
            headY = headY,
            starRadius = starRadius,
            starGlowRadius = starRadius * METEOR_STAR_GLOW_SCALE,
            starGlowAlpha = arcAlpha * METEOR_STAR_GLOW_ALPHA,
        )
    }
}

/**
 * 流星尾迹：从星头身后铺开的一段圆弧，越靠尾部越粗、越淡（亮度按二次衰减）。
 *
 * 尾迹按固定分段近似宽度与亮度的渐变。各段的位置与跨度是常量，线宽与不透明度随光带宽度和不透明度换算。
 */
internal object RadialMeteorTail {
    /** 尾迹扫过的角度与分段数。 */
    const val SWEEP_DEGREES = 220f
    const val SEGMENTS = 20

    private const val TAIL_MIN_WIDTH = 0.15f
    private const val SEGMENT_OVERLAP_DEGREES = 0.6f
    private const val HIDDEN_ALPHA = 0.01f

    /** 一段在整条尾迹上的位置：[far] 为远端比例，[tail] 为亮度衰减因子。 */
    private class Span(val far: Float, val tail: Float, val widthLoad: Float, val sweepAngle: Float)

    private val spans: List<Span> =
        (0 until SEGMENTS).map { step ->
            val near = step / SEGMENTS.toFloat()
            val far = (step + 1) / SEGMENTS.toFloat()
            Span(
                far = far,
                tail = 1f - near,
                widthLoad = TAIL_MIN_WIDTH + far,
                sweepAngle = SWEEP_DEGREES * (far - near) + SEGMENT_OVERLAP_DEGREES,
            )
        }

    /** 第 [step] 段的起始角度（度），自星头身后铺开。 */
    fun startAngle(headAngleDegrees: Float, step: Int): Float =
        headAngleDegrees - SWEEP_DEGREES * spans[step].far

    fun sweepAngle(step: Int): Float = spans[step].sweepAngle

    fun width(arcWidth: Float, step: Int): Float =
        (arcWidth * spans[step].widthLoad * 0.5f).coerceAtLeast(RadialShimmerGeometry.METEOR_MIN_WIDTH_PX)

    /** 第 [step] 段的不透明度。 */
    fun alpha(arcAlpha: Float, step: Int): Float {
        val tail = spans[step].tail
        return arcAlpha * tail * tail
    }

    /** 不透明度低到不可见时不画这一段。 */
    fun isHidden(alpha: Float): Boolean = alpha <= HIDDEN_ALPHA
}
