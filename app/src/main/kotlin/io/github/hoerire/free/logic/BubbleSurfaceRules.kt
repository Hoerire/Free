// 气泡浮层：曲线动效、几何计算、手势判定与权限规则。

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

/** 拖动松手后的去向。 */
internal sealed interface BubbleSurfaceDragLanding {
    /** 窗口已落到屏幕下缘的收起带内：气泡向下收起。 */
    data object DismissToBottom : BubbleSurfaceDragLanding

    /** 吸附到 [edge] 一侧：-1 为左，1 为右。 */
    data class Dock(val edge: Int) : BubbleSurfaceDragLanding

    /** 留在浮动位置。 */
    data object StayFloating : BubbleSurfaceDragLanding
}

/** 图片按原比例放进方框后的像素边界。 */
internal data class BubbleSurfacePixelBounds(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
)

/** 窗口左上角在屏幕上的可取范围（像素，闭区间）。 */
internal data class BubbleSurfaceWindowRange(
    val visibleLeft: Int,
    val visibleRight: Int,
    val safeTop: Int,
    val safeBottom: Int,
)

/** 窗口位置换算出的百分比落点，供持久化。 */
internal data class BubbleSurfacePositionPercent(val x: Int, val y: Int)

/** 应用角标圆心相对气泡中心的单位方向。 */
internal data class BubbleSurfaceBadgeDirection(val x: Float, val y: Float)

/**
 * 气泡的几何换算：窗口落点、可取范围、拖动与输入法避让的位置，以及角标与图片的边界。
 *
 * 输入输出一律为像素；dp 阈值经 [dpToPx] 按密度换算，换算点与调用方一致，结果才与绘制尺寸对齐。
 */
internal object BubbleSurfaceGeometry {
    /** 窗口与屏幕左右、上侧的最小留白（dp）。 */
    const val SCREEN_MARGIN_DP = 8f

    /** 窗口与屏幕下侧的最小留白（dp）。 */
    const val SCREEN_BOTTOM_MARGIN_DP = 12f

    /** 屏幕下缘收起带的高度（dp）：窗口纵坐标进入 safeBottom 以上这一段即收起。 */
    const val BOTTOM_DISMISS_BAND_DP = 52f

    /** 避让输入法时窗口与面板上沿的间距（dp）。 */
    const val IME_GAP_DP = 12f

    /** 输入法面板高度超过该值（dp）才视为已弹出。 */
    const val IME_VISIBLE_MIN_DP = 48f

    private const val PERCENT_MAX = 100f

    /** dp 换算为像素，四舍五入。 */
    fun dpToPx(dp: Float, density: Float): Int = Math.round(dp * density)

    /**
     * 窗口左上角的可取范围：扣除系统栏、刘海与四周留白。
     *
     * 横向两端各留 [SCREEN_MARGIN_DP]，下侧留 [SCREEN_BOTTOM_MARGIN_DP]，气泡整体因此不会被系统栏或屏幕下缘遮住。
     */
    fun windowRange(
        displayWidth: Int,
        displayHeight: Int,
        insetLeft: Int,
        insetRight: Int,
        insetTop: Int,
        insetBottom: Int,
        windowSize: Int,
        density: Float,
    ): BubbleSurfaceWindowRange {
        val margin = dpToPx(SCREEN_MARGIN_DP, density)
        return BubbleSurfaceWindowRange(
            visibleLeft = insetLeft + margin,
            visibleRight = displayWidth - insetRight - windowSize - margin,
            safeTop = insetTop + margin,
            safeBottom = displayHeight - insetBottom - windowSize -
                dpToPx(SCREEN_BOTTOM_MARGIN_DP, density),
        )
    }

    /** 落点范围长度：右端不小于左端时取两端之差，否则为 0。 */
    fun rangeLength(start: Int, end: Int): Int = Math.max(0, end - start)

    /** 按百分比换算窗口原点：范围起点加偏移，百分比不设限。 */
    fun percentOrigin(rangeStart: Int, range: Int, percent: Int): Int =
        rangeStart + Math.round(range * percent / 100f)

    /** 按已保存的百分比换算窗口原点：百分比先收口到 0–100，越界的旧值不会把气泡放到范围之外。 */
    fun clampedPercentOrigin(rangeStart: Int, range: Int, percent: Int): Int =
        rangeStart + Math.round(range * clampPercent(percent) / 100f)

    private fun clampPercent(percent: Int): Float =
        BubbleSurfaceCurves.clamp(percent.toFloat(), 0f, PERCENT_MAX)

    /** 窗口位置对应的百分比落点：横坐标先收口到可取范围，纵坐标按原值换算。 */
    fun positionPercent(windowX: Int, windowY: Int, range: BubbleSurfaceWindowRange): BubbleSurfacePositionPercent {
        val rangeX = Math.max(1f, (range.visibleRight - range.visibleLeft).toFloat())
        val rangeY = Math.max(1f, (range.safeBottom - range.safeTop).toFloat())
        val clampedX = BubbleSurfaceCurves.clamp(
            windowX.toFloat(),
            range.visibleLeft.toFloat(),
            range.visibleRight.toFloat(),
        )
        return BubbleSurfacePositionPercent(
            x = Math.round((clampedX - range.visibleLeft) / rangeX * 100f),
            y = Math.round((windowY - range.safeTop) / rangeY * 100f),
        )
    }

    /** 收口到闭区间后取整：窗口坐标落回可取范围。 */
    fun clampToInt(value: Int, min: Int, max: Int): Int =
        Math.round(BubbleSurfaceCurves.clamp(value.toFloat(), min.toFloat(), max.toFloat()))

    /** 拖动中的窗口横坐标：最多移出屏幕半个窗口，窗口中心不超出屏幕。 */
    fun dragX(downWindowX: Int, distanceX: Float, windowSize: Int, screenWidth: Int): Int =
        Math.round(
            BubbleSurfaceCurves.clamp(
                downWindowX + distanceX,
                -windowSize / 2f,
                screenWidth - windowSize / 2f,
            ),
        )

    /** 拖动中的窗口纵坐标：限制在可取范围内。 */
    fun dragY(downWindowY: Int, distanceY: Float, safeTop: Int, safeBottom: Int): Int =
        Math.round(
            BubbleSurfaceCurves.clamp(downWindowY + distanceY, safeTop.toFloat(), safeBottom.toFloat()),
        )

    /** 以中心为锚缩放时窗口原点的偏移：边长变化量的一半。 */
    fun centeredResizeOffset(previousSize: Int, nextSize: Int): Int = (nextSize - previousSize) / 2

    /** 收起带的上界：窗口纵坐标不小于该值即判定为拖到屏幕下缘。 */
    fun bottomDismissLimit(safeBottom: Int, density: Float): Int =
        safeBottom - dpToPx(BOTTOM_DISMISS_BAND_DP, density)

    /**
     * 拖动松手后的去向。
     *
     * 收起带的判定先于贴边：窗口同时落在收起带与吸附范围内时按向下收起处理。
     * [releaseEdge] 为按吸附距离算出的边缘，为 null 表示离两侧都远；关闭吸附时即使靠边也留在浮动位置。
     */
    fun dragLanding(
        windowY: Int,
        releaseEdge: Int?,
        dockingAllowed: Boolean,
        bottomDismissLimit: Int,
    ): BubbleSurfaceDragLanding = when {
        windowY >= bottomDismissLimit -> BubbleSurfaceDragLanding.DismissToBottom
        releaseEdge != null && dockingAllowed -> BubbleSurfaceDragLanding.Dock(releaseEdge)
        else -> BubbleSurfaceDragLanding.StayFloating
    }

    /** 输入法面板是否算已弹出：系统报告可见，且高度超过 [IME_VISIBLE_MIN_DP]。 */
    fun isImeVisible(reportedVisible: Boolean, imeInsetBottom: Int, density: Float): Boolean =
        reportedVisible && imeInsetBottom > dpToPx(IME_VISIBLE_MIN_DP, density)

    /** 避让输入法时的窗口纵坐标：不低于面板上沿之上留出间距的位置，且不超出可取范围上界。 */
    fun imeAvoidY(restoreY: Int, imeTop: Int, windowSize: Int, safeTop: Int, density: Float): Int =
        Math.max(safeTop, Math.min(restoreY, imeTop - windowSize - dpToPx(IME_GAP_DP, density)))

    /** 应用角标圆心的方向：把偏移量 [offsetXDp]、[offsetYDp] 归一化为单位向量。 */
    fun badgeDirection(offsetXDp: Float, offsetYDp: Float): BubbleSurfaceBadgeDirection {
        val length = Math.hypot(offsetXDp.toDouble(), offsetYDp.toDouble()).toFloat()
        return BubbleSurfaceBadgeDirection(x = offsetXDp / length, y = offsetYDp / length)
    }

    /** 偏移量在贴边到右侧时取反：角标镜像到靠屏幕内侧的一边，不被屏幕边缘裁掉。 */
    fun mirroredOffset(base: Float, offset: Float, dockedRight: Boolean): Float =
        if (dockedRight) base - offset else base + offset

    /**
     * 图片按原比例放进方框后的边界。
     *
     * 取宽、高两个缩放比例中较小的一个，图片才不会被拉伸；没有固有尺寸的图片直接填满方框。
     */
    fun fittedBounds(
        intrinsicWidth: Int,
        intrinsicHeight: Int,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
    ): BubbleSurfacePixelBounds {
        if (intrinsicWidth <= 0 || intrinsicHeight <= 0) {
            return BubbleSurfacePixelBounds(
                left = Math.round(left),
                top = Math.round(top),
                right = Math.round(right),
                bottom = Math.round(bottom),
            )
        }
        val boxWidth = right - left
        val boxHeight = bottom - top
        val scale = Math.min(boxWidth / intrinsicWidth, boxHeight / intrinsicHeight)
        val drawWidth = intrinsicWidth * scale
        val drawHeight = intrinsicHeight * scale
        val centerX = (left + right) / 2f
        val centerY = (top + bottom) / 2f
        return BubbleSurfacePixelBounds(
            left = Math.round(centerX - drawWidth / 2f),
            top = Math.round(centerY - drawHeight / 2f),
            right = Math.round(centerX + drawWidth / 2f),
            bottom = Math.round(centerY + drawHeight / 2f),
        )
    }
}

/** 抬手时按位移识别出的甩动。 */
internal sealed interface BubbleSurfaceSwipe {
    /** 横向甩动：吸附到 [edge] 一侧，-1 为左，1 为右。 */
    data class ToEdge(val edge: Int) : BubbleSurfaceSwipe

    /** 纵向甩动：[up] 为 true 表示上滑。 */
    data class Vertical(val up: Boolean) : BubbleSurfaceSwipe
}

/**
 * 气泡触摸手势的分类：何时开始拖动、长按后的上滑是否展开、抬手属于甩动还是普通拖动。
 *
 * 只做阈值判定，不读取事件与窗口状态；位移以像素传入，dp 阈值按密度换算。
 */
internal object BubbleSurfaceGestureRules {
    /** 长按判定延时（毫秒）。 */
    const val LONG_PRESS_DELAY_MS = 450L

    /** 长按后转为展开排队所需的上滑位移（dp）。 */
    const val EXPAND_SWIPE_DP = 22f

    /** 展开上滑的纵向占比：纵向位移须超过横向位移的该倍数。 */
    private const val EXPAND_VERTICAL_RATIO = 1.15f

    /** 快速甩动判定：从按下到抬手的最大时长（毫秒）。 */
    const val FLICK_MAX_MS = 220L

    /** 快速甩动判定：纵向位移至少这么多 dp 才算甩动，而不是拖动。 */
    const val FLICK_MIN_DP = 80f

    /** 快速甩动的纵向占比：纵向位移须超过横向位移的该倍数。 */
    private const val FLICK_VERTICAL_RATIO = 1.25f

    /** 快速下甩收起：最短下滑行程与最低纵向速度（dp/秒），两者同时满足才收起。 */
    const val QUICK_DISMISS_MIN_DP = 40f
    const val QUICK_DISMISS_MIN_VELOCITY = 450f

    /** 下甩方向的宽容量：相比刻意的上甩与横甩更宽松，斜向甩动同样生效。 */
    const val QUICK_DISMISS_VERTICAL_RATIO = 1.15f

    /** 未拖动时抬手，位移任一方向超过该值（dp）才按甩动处理。 */
    const val SWIPE_THRESHOLD_DP = 38f

    /** 位移是否超过系统触摸阈值：超过即开始拖动。 */
    fun isDragStart(distanceX: Float, distanceY: Float, touchSlopPx: Int): Boolean =
        distanceX * distanceX + distanceY * distanceY > touchSlopPx * touchSlopPx

    /** 按下点是否落在气泡的圆形触摸区内；[touchRadiusPx] 为核心半径加点按余量。 */
    fun isInsideTouchRadius(dx: Float, dy: Float, touchRadiusPx: Float): Boolean =
        dx * dx + dy * dy <= touchRadiusPx * touchRadiusPx

    /** 长按成立后继续上滑：纵向位移超过阈值且明显偏纵向。 */
    fun isExpandSwipe(
        longPressHandled: Boolean,
        dragging: Boolean,
        distanceX: Float,
        distanceY: Float,
        density: Float,
    ): Boolean =
        longPressHandled && !dragging &&
            distanceY < -dpToPx(EXPAND_SWIPE_DP, density) &&
            Math.abs(distanceY) > Math.abs(distanceX) * EXPAND_VERTICAL_RATIO

    /**
     * 拖动抬手是否属于甩动。
     *
     * 属于甩动的有两种：时长、纵向距离与方向都满足阈值的快速纵向甩动；速度快但纵向位移不足
     * 快速甩动阈值的下甩。后者单设速度判据，仍要求明显向下且有一定行程。
     * 只有甩动才恢复拖动前的位置并派发上甩展开或下甩收起；普通拖动（包括慢速下拉）按落点收尾，不会误关气泡。
     */
    fun isReleaseSwipe(
        elapsedMs: Long,
        distanceX: Float,
        distanceY: Float,
        velocityY: Float,
        density: Float,
    ): Boolean =
        isFlick(elapsedMs, distanceX, distanceY, density) ||
            isQuickDown(distanceX, distanceY, velocityY, density)

    private fun isFlick(elapsedMs: Long, distanceX: Float, distanceY: Float, density: Float): Boolean =
        elapsedMs <= FLICK_MAX_MS &&
            Math.abs(distanceY) > dpToPx(FLICK_MIN_DP, density) &&
            Math.abs(distanceY) > Math.abs(distanceX) * FLICK_VERTICAL_RATIO

    private fun isQuickDown(
        distanceX: Float,
        distanceY: Float,
        velocityY: Float,
        density: Float,
    ): Boolean =
        distanceY > dpToPx(QUICK_DISMISS_MIN_DP, density) &&
            Math.abs(distanceY) > Math.abs(distanceX) * QUICK_DISMISS_VERTICAL_RATIO &&
            velocityY >= dpToPx(QUICK_DISMISS_MIN_VELOCITY, density).toFloat()

    /** 未拖动时抬手的甩动方向；两个方向的位移都不足 [SWIPE_THRESHOLD_DP] 时返回 null。 */
    fun swipeOf(distanceX: Float, distanceY: Float, density: Float): BubbleSurfaceSwipe? {
        val threshold = dpToPx(SWIPE_THRESHOLD_DP, density).toFloat()
        if (Math.abs(distanceX) < threshold && Math.abs(distanceY) < threshold) return null
        if (Math.abs(distanceX) > Math.abs(distanceY)) {
            return BubbleSurfaceSwipe.ToEdge(if (distanceX < 0f) -1 else 1)
        }
        return BubbleSurfaceSwipe.Vertical(up = distanceY < 0f)
    }

    private fun dpToPx(dp: Float, density: Float): Int = BubbleSurfaceGeometry.dpToPx(dp, density)
}

/**
 * 气泡在当前状态下允许执行的动作：是否启动停留计时，是否播放常驻动效。
 *
 * 判定只依赖传入的状态事实，不读取视图与窗口；调用方按判定结果启动或停止动效，
 * 收起途中或内容卡展示期间的动效才不会改写视图的透明度与缩放。
 */
internal object BubbleSurfacePermits {
    /** 停留计时是否有效：未被内容卡挂起，且停留时长大于零。 */
    fun hasPendingTimeout(timeoutSuspended: Boolean, timeoutSeconds: Int): Boolean =
        !timeoutSuspended && timeoutSeconds > 0

    /** 气泡是否处于可计时的浮动状态：已挂出、未在收起且未贴边。贴边气泡不计时。 */
    fun isFloatingActive(attached: Boolean, dismissing: Boolean, docked: Boolean): Boolean =
        attached && !dismissing && !docked

    /** 是否启动停留计时：处于可计时的浮动状态，且停留计时有效。 */
    fun mayArmTimeout(
        attached: Boolean,
        dismissing: Boolean,
        docked: Boolean,
        timeoutSuspended: Boolean,
        timeoutSeconds: Int,
    ): Boolean =
        isFloatingActive(attached, dismissing, docked) &&
            hasPendingTimeout(timeoutSuspended, timeoutSeconds)

    /** 视图是否允许播放动效：已挂出、未在收起、未被内容卡要求静止。 */
    fun isMotionAllowed(attached: Boolean, dismissing: Boolean, landingSuppressed: Boolean): Boolean =
        attached && !dismissing && !landingSuppressed

    /** 原地呼吸能否播放：「循环动效」开启，且处于未贴边、未变暗、未拖动、未色散的浮动状态。 */
    fun mayBreathe(
        continuousMotion: Boolean,
        attached: Boolean,
        dismissing: Boolean,
        landingSuppressed: Boolean,
        docked: Boolean,
        dimmed: Boolean,
        dragging: Boolean,
        bursting: Boolean,
    ): Boolean =
        continuousMotion &&
            isMotionAllowed(attached, dismissing, landingSuppressed) &&
            !docked && !dimmed && !dragging && !bursting

    /** 落地回弹结束后是否接着安排下一轮：条件与原地呼吸相同，但不看拖动与色散。 */
    fun mayRepeatLanding(
        continuousMotion: Boolean,
        attached: Boolean,
        dismissing: Boolean,
        landingSuppressed: Boolean,
        docked: Boolean,
        dimmed: Boolean,
    ): Boolean =
        continuousMotion &&
            isMotionAllowed(attached, dismissing, landingSuppressed) &&
            !docked && !dimmed
}
