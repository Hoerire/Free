package io.github.hoerire.free.logic

/** 落地回弹在某一进度对应的帧：静止，或一段幅度为 [amplitude] 的形变。 */
internal sealed interface BubbleSurfaceLandingFrame {
    data object Rest : BubbleSurfaceLandingFrame

    /** [progress] 为该段形变内的进度（0–1）；[amplitude] 为 1 表示完整幅度，0.68 表示落地后的余震。 */
    data class Bounce(val progress: Float, val amplitude: Float) : BubbleSurfaceLandingFrame
}

/** 图标切换在某一进度下，出场与入场图标各自的不透明度与缩放。 */
internal data class BubbleSurfaceIconCrossfade(
    val outgoingAlpha: Float,
    val outgoingScale: Float,
    val incomingAlpha: Float,
    val incomingScale: Float,
)

/** 贴边呼吸在某一进度下视图的不透明度与缩放。 */
internal data class BubbleSurfaceDockBreathFrame(
    val alpha: Float,
    val scaleX: Float,
    val scaleY: Float,
)

/**
 * 气泡动效的进度换算：缓动曲线，以及色散、呼吸、落地回弹、图标与未读数量徽标过渡在各进度下的取值。
 *
 * 只做数值换算，不接触视图：驱动动效的一方把进度交给这里，再把结果写到视图的不透明度与缩放上。
 */
internal object BubbleSurfaceCurves {
    /** 浮动状态下的不透明度。 */
    const val FLOATING_ALPHA = 1f

    /** 贴边状态下的不透明度。 */
    const val DOCKED_ALPHA = 0.5f

    /** 变暗留置的不透明度。 */
    const val TIMEOUT_DIM_ALPHA = 0.35f

    /** 色散碎片的数量：按 30° 均分一圈。 */
    const val BURST_FRAGMENT_COUNT = 12

    /** 原地呼吸一个周期的时长（毫秒）。 */
    const val BREATHING_PERIOD_MS = 4200L

    /** 色散时气泡主体开始淡出的进度。 */
    private const val BURST_FADE_START = 0.18f

    /** 淡出跨越的进度长度：0.18 起淡出，0.80 淡尽。 */
    private const val BURST_FADE_SPAN = 0.62f

    /** 色散时气泡主体的鼓起幅度。 */
    private const val BURST_SCALE_AMOUNT = 0.18f

    /** 鼓起回落的进度终点。 */
    private const val BURST_SCALE_END = 0.7f

    /** 碎片开始出现的进度。 */
    private const val BURST_FRAGMENT_START = 0.12f

    /** 碎片飞行跨越的进度长度：0.12 出现，1.0 飞尽。 */
    private const val BURST_FRAGMENT_SPAN = 0.88f

    /** 碎片的不透明度上限（0–255）。 */
    private const val BURST_FRAGMENT_ALPHA = 210f

    private const val BURST_FRAGMENT_ANGLE_STEP_DEG = 30f

    /** 序号为奇数的碎片额外偏转的角度。 */
    private const val BURST_FRAGMENT_ANGLE_STAGGER_DEG = 8f

    private const val BURST_FRAGMENT_BASE_DISTANCE_DP = 18f

    private const val BURST_FRAGMENT_TRAVEL_DP = 24f

    private const val BURST_FRAGMENT_DISTANCE_STEP_DP = 2f

    private const val BURST_FRAGMENT_BASE_RADIUS_DP = 1.8f

    /** 原地呼吸的缩放幅度（正负各 2%）。 */
    private const val BREATHING_SCALE_AMOUNT = 0.02f

    private const val DOCK_BREATH_ALPHA_SWING = 0.15f

    private const val DOCK_BREATH_SCALE_AMOUNT = 0.055f

    private const val DOCK_BREATH_STRETCH = 0.018f

    /** 落地回弹的主回弹段终点。 */
    private const val LANDING_MAIN_END = 0.45f

    /** 余震段的起点、跨度与幅度。 */
    private const val LANDING_ECHO_START = 0.52f
    private const val LANDING_ECHO_SPAN = 0.39f
    private const val LANDING_ECHO_END = 0.91f
    private const val LANDING_ECHO_AMPLITUDE = 0.68f

    /** 图标切换过程中两张图标缩放的最小值。 */
    private const val ICON_TRANSITION_MIN_SCALE = 0.78f

    /** 未读数量徽标在展开、收起过渡中允许的最大缩放。 */
    private const val STACK_BADGE_MAX_SCALE = 1.18f

    fun clamp(value: Float, min: Float, max: Float): Float =
        Math.max(min, Math.min(max, value))

    fun lerp(start: Float, end: Float, progress: Float): Float =
        start + (end - start) * progress

    /** 两端速度为零的插值。 */
    fun smooth(progress: Float): Float {
        val value = clamp(progress, 0f, 1f)
        return value * value * (3f - 2f * value)
    }

    /** 先向反方向回拉再到位的缓动：未读数量徽标展开时使用。 */
    fun backIn(value: Float): Float {
        val tension = 1.35f
        return value * value * ((tension + 1f) * value - tension)
    }

    /** 越过终值后回落的缓动：未读数量徽标收起时使用。 */
    fun backOut(value: Float): Float {
        val tension = 1.55f
        val shifted = value - 1f
        return 1f + shifted * shifted * ((tension + 1f) * shifted + tension)
    }

    /** 常态不透明度：浮动为 1，贴边为 0.5。 */
    fun restingAlpha(docked: Boolean): Float =
        if (docked) DOCKED_ALPHA else FLOATING_ALPHA

    /** 色散时气泡主体的不透明度。 */
    fun burstAlpha(progress: Float): Float =
        clamp(1f - Math.max(0f, progress - BURST_FADE_START) / BURST_FADE_SPAN, 0f, 1f)

    /** 色散时气泡主体的缩放：先鼓起，进度到 0.7 时回落。 */
    fun burstScale(progress: Float): Float =
        1f + BURST_SCALE_AMOUNT *
            Math.sin(Math.PI * Math.min(1f, progress / BURST_SCALE_END).toDouble()).toFloat()

    /** 碎片的飞行进度（0–1）。 */
    fun burstFragmentProgress(progress: Float): Float =
        clamp((progress - BURST_FRAGMENT_START) / BURST_FRAGMENT_SPAN, 0f, 1f)

    /** 碎片的不透明度（0–255），随飞行进度线性淡出。 */
    fun burstFragmentAlpha(fragmentProgress: Float): Int =
        Math.round(BURST_FRAGMENT_ALPHA * (1f - fragmentProgress))

    /** 第 [index] 个碎片的方向（弧度）：按 30° 均分一圈，序号为奇数的碎片再偏转 8°。 */
    fun burstFragmentAngleRadians(index: Int): Double =
        Math.toRadians(
            (index * BURST_FRAGMENT_ANGLE_STEP_DEG +
                (index % 2) * BURST_FRAGMENT_ANGLE_STAGGER_DEG).toDouble(),
        )

    /** 第 [index] 个碎片离气泡中心的距离（dp），随飞行进度外扩。 */
    fun burstFragmentDistanceDp(fragmentProgress: Float, index: Int): Float =
        BURST_FRAGMENT_BASE_DISTANCE_DP + BURST_FRAGMENT_TRAVEL_DP * fragmentProgress +
            index % 3 * BURST_FRAGMENT_DISTANCE_STEP_DP

    /** 第 [index] 个碎片的半径（dp）。 */
    fun burstFragmentRadiusDp(index: Int): Float =
        BURST_FRAGMENT_BASE_RADIUS_DP + index % 3

    /** 原地呼吸一个完整周期的相位终点（弧度）。 */
    fun breathingPhaseRange(): Float = (Math.PI * 2.0).toFloat()

    /** 呼吸相位对应的循环进度（0–1）。 */
    fun breathingFrameProgress(phase: Float): Float =
        (phase / breathingPhaseRange()) % 1f

    /** 呼吸相位对应的整体缩放。 */
    fun breathingScale(phase: Float): Float =
        1f + BREATHING_SCALE_AMOUNT * Math.sin(phase.toDouble()).toFloat()

    /** 贴边呼吸在 [progress] 处的一帧；[dimmed] 为 true 时以变暗留置的不透明度为基准。 */
    fun dockBreathFrame(progress: Float, dimmed: Boolean): BubbleSurfaceDockBreathFrame {
        val wave = Math.sin(progress * Math.PI).toFloat()
        val baseAlpha = if (dimmed) TIMEOUT_DIM_ALPHA else DOCKED_ALPHA
        val scale = 1f - wave * DOCK_BREATH_SCALE_AMOUNT
        return BubbleSurfaceDockBreathFrame(
            alpha = baseAlpha - wave * DOCK_BREATH_ALPHA_SWING,
            scaleX = scale,
            scaleY = scale + wave * DOCK_BREATH_STRETCH,
        )
    }

    /**
     * 落地回弹在 [progress] 处的帧。
     *
     * 一个周期依次为：主回弹（0–0.45）、静止、余震（0.52–0.91，幅度 0.68）、静止。
     */
    fun landingFrame(progress: Float): BubbleSurfaceLandingFrame = when {
        progress < LANDING_MAIN_END ->
            BubbleSurfaceLandingFrame.Bounce(progress / LANDING_MAIN_END, 1f)
        progress < LANDING_ECHO_START -> BubbleSurfaceLandingFrame.Rest
        progress < LANDING_ECHO_END ->
            BubbleSurfaceLandingFrame.Bounce(
                (progress - LANDING_ECHO_START) / LANDING_ECHO_SPAN,
                LANDING_ECHO_AMPLITUDE,
            )
        else -> BubbleSurfaceLandingFrame.Rest
    }

    /** 图标切换在 [progress] 处的交叉淡化：出场图标缩小淡出，入场图标放大淡入。 */
    fun iconCrossfade(progress: Float): BubbleSurfaceIconCrossfade {
        val eased = smooth(progress)
        return BubbleSurfaceIconCrossfade(
            outgoingAlpha = 1f - eased,
            outgoingScale = lerp(1f, ICON_TRANSITION_MIN_SCALE, eased),
            incomingAlpha = eased,
            incomingScale = lerp(ICON_TRANSITION_MIN_SCALE, 1f, eased),
        )
    }

    /**
     * 未读数量徽标在展开、收起过渡中某一进度下的缩放。
     *
     * @param start 过渡开始时的缩放。
     * @param expanded 为 true 表示展开（徽标缩到 0），为 false 表示收起（徽标回到 1）。
     */
    fun stackBadgeScale(start: Float, expanded: Boolean, progress: Float): Float {
        val curve = if (expanded) backIn(progress) else backOut(progress)
        return clamp(lerp(start, if (expanded) 0f else 1f, curve), 0f, STACK_BADGE_MAX_SCALE)
    }
}
