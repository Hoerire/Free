package io.github.hoerire.free.logic

/** 气泡通知内容卡展开过程中某一进度的取值，由动效驱动写到视图、背景与窗口上。 */
internal data class NotificationPreviewEntranceFrame(
    /** 离锚点远的一边、近的一边与其余两边各自的位移进度（0–1）。 */
    val farProgress: Float,
    val nearProgress: Float,
    val secondaryProgress: Float,
    /** 当前面板的圆角半径（px）。 */
    val cornerRadiusPx: Float,
    /** 形状进度：0 为尖楔形，1 为完整面板。 */
    val shapeProgress: Float,
    val scaleX: Float,
    val scaleY: Float,
    /** 内容卡整体的不透明度。 */
    val alpha: Float,
    /** 子视图（文本）的不透明度。 */
    val childrenAlpha: Float,
)

/** 气泡通知内容卡收回过程中某一进度的取值。 */
internal data class NotificationPreviewCollapseFrame(
    val nearSuction: Float,
    val farSuction: Float,
    val secondarySuction: Float,
    /** 当前面板的圆角半径（px）。 */
    val cornerRadiusPx: Float,
    /** 形状进度：1 为完整面板，0 为尖楔形。 */
    val shapeProgress: Float,
    val scaleX: Float,
    val scaleY: Float,
    val alpha: Float,
    val childrenAlpha: Float,
)

/**
 * 气泡通知内容卡的进度曲线：展开与收回过程中，窗口各边的位移、圆角、形状、缩放与不透明度随进度的取值。
 *
 * 只做数值换算，不接触视图与 android.*：动效驱动把进度交给这里，再把结果写到视图上。
 * 曲线的分段点与幅度集中写成常量，调整动效时只改这一处。
 */
internal object NotificationPreviewMotion {
    // 展开曲线的分段点：远端、近端、其余两边先后到位，圆角随高度进度长成。
    private const val ENTRANCE_FAR_END = 0.72f
    private const val ENTRANCE_NEAR_START = 0.16f
    private const val ENTRANCE_NEAR_SPAN = 0.84f
    private const val ENTRANCE_SECONDARY_END = 0.86f
    private const val ENTRANCE_HEIGHT_END = 0.82f
    private const val ENTRANCE_SHAPE_END = 0.34f
    private const val ENTRANCE_ALPHA_END = 0.38f
    private const val ENTRANCE_CHILDREN_START = 0.2f
    private const val ENTRANCE_CHILDREN_SPAN = 0.58f

    /** 展开时的拉伸：横向鼓起、纵向收窄，进度走完前完成一个来回。 */
    private const val ENTRANCE_STRETCH_RATE = 1.12f
    private const val ENTRANCE_STRETCH_X = 0.045f
    private const val ENTRANCE_STRETCH_Y = 0.035f

    // 收回曲线的分段点：近端先吸向气泡，远端随后跟上。
    private const val COLLAPSE_NEAR_END = 0.60f
    private const val COLLAPSE_FAR_START = 0.16f
    private const val COLLAPSE_FAR_SPAN = 0.84f

    /** 圆角收回的指数：大于 1 时圆角在前半段保持得较久。 */
    private const val COLLAPSE_SHAPE_POWER = 1.12f
    private const val COLLAPSE_SHAPE_END = 0.32f

    /** 收回时的回弹：横向收窄、纵向拉长，幅度在一个正弦周期内先增后减。 */
    private const val COLLAPSE_RECOIL_RATE = 1.15f
    private const val COLLAPSE_RECOIL_X = 0.04f
    private const val COLLAPSE_RECOIL_Y = 0.05f
    private const val COLLAPSE_CHILDREN_FADE_END = 0.56f
    private const val COLLAPSE_ALPHA_START = 0.18f
    private const val COLLAPSE_ALPHA_SPAN = 0.82f

    /**
     * 展开到进度 [progress]（0–1）时的取值。
     *
     * [panelAlpha] 是内容卡最终的不透明度，[startRadiusPx] 是起始圆点的半径，
     * [panelRadiusPx] 是完整面板的圆角半径（已按屏幕密度换算）。
     */
    fun entranceFrame(
        progress: Float,
        panelAlpha: Float,
        startRadiusPx: Float,
        panelRadiusPx: Float,
    ): NotificationPreviewEntranceFrame {
        val heightProgress = easeOutCubic(unit(progress / ENTRANCE_HEIGHT_END))
        val stretch = Math.sin(Math.PI * Math.min(1f, progress * ENTRANCE_STRETCH_RATE)).toFloat()
        return NotificationPreviewEntranceFrame(
            farProgress = easeOutCubic(unit(progress / ENTRANCE_FAR_END)),
            nearProgress = easeOutCubic(unit((progress - ENTRANCE_NEAR_START) / ENTRANCE_NEAR_SPAN)),
            secondaryProgress = easeOutCubic(unit(progress / ENTRANCE_SECONDARY_END)),
            cornerRadiusPx = BubbleSurfaceCurves.lerp(startRadiusPx, panelRadiusPx, heightProgress),
            shapeProgress = unit(progress / ENTRANCE_SHAPE_END),
            scaleX = 1f + ENTRANCE_STRETCH_X * stretch,
            scaleY = 1f - ENTRANCE_STRETCH_Y * stretch,
            alpha = panelAlpha * unit(progress / ENTRANCE_ALPHA_END),
            childrenAlpha = unit((progress - ENTRANCE_CHILDREN_START) / ENTRANCE_CHILDREN_SPAN),
        )
    }

    /**
     * 收回到进度 [progress]（0–1）时的取值。
     *
     * [startRadiusPx]、[startAlpha] 与 [startChildrenAlpha] 是收回开始时的圆角与不透明度；
     * 收回可以从展开中途开始，因此起点不固定。
     */
    fun collapseFrame(
        progress: Float,
        startRadiusPx: Float,
        endRadiusPx: Float,
        startAlpha: Float,
        startChildrenAlpha: Float,
    ): NotificationPreviewCollapseFrame {
        val shape = Math.pow(progress.toDouble(), COLLAPSE_SHAPE_POWER.toDouble()).toFloat()
        val recoil = Math.sin(Math.PI * Math.min(1f, progress * COLLAPSE_RECOIL_RATE)).toFloat()
        return NotificationPreviewCollapseFrame(
            nearSuction = easeInOut(unit(progress / COLLAPSE_NEAR_END)),
            farSuction = easeInOut(unit((progress - COLLAPSE_FAR_START) / COLLAPSE_FAR_SPAN)),
            secondarySuction = easeInOut(progress),
            cornerRadiusPx = BubbleSurfaceCurves.lerp(startRadiusPx, endRadiusPx, shape),
            shapeProgress = 1f - unit(progress / COLLAPSE_SHAPE_END),
            scaleX = 1f - COLLAPSE_RECOIL_X * recoil,
            scaleY = 1f + COLLAPSE_RECOIL_Y * recoil,
            alpha = startAlpha * (1f - unit((progress - COLLAPSE_ALPHA_START) / COLLAPSE_ALPHA_SPAN)),
            childrenAlpha = startChildrenAlpha * (1f - unit(progress / COLLAPSE_CHILDREN_FADE_END)),
        )
    }

    /** 减速曲线：起步快、到位慢，展开用它，内容卡在接近落点时已经稳定。 */
    fun easeOutCubic(progress: Float): Float {
        val inverse = 1f - progress
        return 1f - inverse * inverse * inverse
    }

    /** 两端慢、中间快的曲线：收回时窗口先缓慢离开面板位置，中段加速，到位前减速。 */
    fun easeInOut(progress: Float): Float =
        if (progress < 0.5f) {
            4f * progress * progress * progress
        } else {
            1f - Math.pow((-2f * progress + 2f).toDouble(), 3.0).toFloat() / 2f
        }

    /** 夹取到 0–1：进度越过分段点后保持在该段的终点。 */
    private fun unit(value: Float): Float = BubbleSurfaceCurves.clamp(value, 0f, 1f)
}
