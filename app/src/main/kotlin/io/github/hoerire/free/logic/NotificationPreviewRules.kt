// 通知预览：锚定几何、尺寸度量、动效、定位、文本适配、时序与规则。

package io.github.hoerire.free.logic

/** 展开、收回过程中某一进度对应的窗口位置与大小（像素）。 */
internal data class NotificationPreviewWindowFrame(
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int,
)

/** 楔形裁剪的三角形，三个顶点依次相连（像素）。 */
internal data class NotificationPreviewTriangle(
    val x1: Float,
    val y1: Float,
    val x2: Float,
    val y2: Float,
    val x3: Float,
    val y3: Float,
)

/**
 * 气泡通知内容卡贴着气泡展开、收回时的几何换算：窗口边界随进度在锚点与落点之间变化，
 * 以及靠气泡一侧由尖楔形过渡成完整面板所用的裁剪三角形。
 *
 * 离气泡远的一边、近的一边与其余两边的进度各不相同：远端先动、近端后动，内容卡看起来是从气泡里被拉出来，
 * 而不是整块面板平移。
 */
internal object NotificationPreviewAnchoredGeometry {
    /** 形状进度达到该值即视为完整面板，不再裁剪。 */
    private const val MORPH_DONE = 0.999f

    /**
     * 某一进度下的窗口位置与大小。
     *
     * [releasing] 为 true 表示展开：四条边从锚点（[anchorX]，[anchorY]）伸向 [target]；
     * 为 false 表示收回：四条边从 [target] 收回锚点。离锚点所在一侧最远的边用 [farProgress]，
     * 离它最近的边用 [nearProgress]，其余两边用 [secondaryProgress]；窗口至少保留 1 像素。
     */
    fun windowFrame(
        anchorX: Int,
        anchorY: Int,
        anchorSide: Int,
        target: NotificationPreviewBounds,
        farProgress: Float,
        nearProgress: Float,
        secondaryProgress: Float,
        releasing: Boolean,
    ): NotificationPreviewWindowFrame {
        val from: NotificationPreviewBounds
        val to: NotificationPreviewBounds
        if (releasing) {
            from = NotificationPreviewBounds(anchorX, anchorY, anchorX, anchorY)
            to = target
        } else {
            from = target
            to = NotificationPreviewBounds(anchorX, anchorY, anchorX, anchorY)
        }
        val left = lerp(from.left, to.left, edgeProgress(anchorSide, NotificationPreviewPlacement.SIDE_LEFT, farProgress, nearProgress, secondaryProgress))
        val right = lerp(from.right, to.right, edgeProgress(anchorSide, NotificationPreviewPlacement.SIDE_RIGHT, farProgress, nearProgress, secondaryProgress))
        val top = lerp(from.top, to.top, edgeProgress(anchorSide, NotificationPreviewPlacement.SIDE_ABOVE, farProgress, nearProgress, secondaryProgress))
        val bottom = lerp(from.bottom, to.bottom, edgeProgress(anchorSide, NotificationPreviewPlacement.SIDE_BELOW, farProgress, nearProgress, secondaryProgress))
        return NotificationPreviewWindowFrame(
            x = Math.min(left, right),
            y = Math.min(top, bottom),
            width = Math.max(1, Math.abs(right - left)),
            height = Math.max(1, Math.abs(bottom - top)),
        )
    }

    /**
     * [edgeSide] 这一条边使用的进度：锚点在这一侧时用 [farProgress]，在正对的一侧时用 [nearProgress]，
     * 锚点在上下方向时左右两条边、锚点在左右方向时上下两条边都用 [secondaryProgress]。
     */
    private fun edgeProgress(
        anchorSide: Int,
        edgeSide: Int,
        farProgress: Float,
        nearProgress: Float,
        secondaryProgress: Float,
    ): Float =
        when (anchorSide) {
            edgeSide -> farProgress
            oppositeOf(edgeSide) -> nearProgress
            else -> secondaryProgress
        }

    /** 与 [side] 正对的一侧。 */
    private fun oppositeOf(side: Int): Int =
        when (side) {
            NotificationPreviewPlacement.SIDE_LEFT -> NotificationPreviewPlacement.SIDE_RIGHT
            NotificationPreviewPlacement.SIDE_RIGHT -> NotificationPreviewPlacement.SIDE_LEFT
            NotificationPreviewPlacement.SIDE_ABOVE -> NotificationPreviewPlacement.SIDE_BELOW
            else -> NotificationPreviewPlacement.SIDE_ABOVE
        }

    private fun lerp(start: Int, end: Int, progress: Float): Int =
        Math.round(start + (end - start) * progress)

    /**
     * 楔形裁剪的三角形：以靠气泡一侧的整条边为底，顶点指向内容卡内部，顶点随 [shapeProgress] 向该侧退回。
     * 返回 null 表示不需要裁剪：形状过渡已经完成，或视图尺寸尚不可用。
     */
    fun morphTriangle(
        width: Int,
        height: Int,
        shapeProgress: Float,
        anchorSide: Int,
    ): NotificationPreviewTriangle? {
        if (shapeProgress >= MORPH_DONE || width <= 1 || height <= 1) return null
        val halfW = width * 0.5f * shapeProgress
        val halfH = height * 0.5f * shapeProgress
        val cx = width * 0.5f
        val cy = height * 0.5f
        val w = width.toFloat()
        val h = height.toFloat()
        return when (anchorSide) {
            NotificationPreviewPlacement.SIDE_LEFT ->
                NotificationPreviewTriangle(0f, 0f, 0f, h, w - halfH, cy)
            NotificationPreviewPlacement.SIDE_RIGHT ->
                NotificationPreviewTriangle(w, 0f, w, h, halfH, cy)
            NotificationPreviewPlacement.SIDE_ABOVE ->
                NotificationPreviewTriangle(0f, 0f, w, 0f, cx, h - halfW)
            else ->
                NotificationPreviewTriangle(0f, h, cx, halfW, w, h)
        }
    }
}

/**
 * 气泡通知内容卡的布局与尺寸换算：不透明度收口、文本可用宽度、高度不足时的字号缩放比例、
 * 纵向内边距与按内容自适应的宽度。
 *
 * 只做整数与浮点换算，不接触 TextView 与 android.*：文本的测量由 bubble/NotificationPreviewContent
 * 完成，像素值交给这里得出结论，再由它写回视图。单位为 dp 的基准在这里定义，换算成像素由调用方按屏幕密度完成。
 */
internal object NotificationPreviewMetrics {
    /** 内容卡左右内边距（dp）。 */
    const val HORIZONTAL_PADDING_DP = 10f

    /** 内容卡上下内边距（dp）；面板高度不足时按剩余高度缩小，最小为 0。 */
    const val VERTICAL_PADDING_DP = 7f

    /** 内容卡的阴影高度（dp）。 */
    const val ELEVATION_DP = 8f

    /** 内容卡从气泡展开时的起始边长（dp），也是收回动画结束时的边长。 */
    const val START_SIZE_DP = 6f

    /** 内容卡静止时的圆角半径（dp）；面板更矮时取面板高度的一半。 */
    const val PANEL_RADIUS_DP = 18f

    /** 窗口布局参数的初始边长（dp）；展示时被起始边长覆盖。 */
    const val WINDOW_START_SIZE_DP = 54f

    /** 文本可用宽度在两侧内边距之外再预留的宽度（dp）。 */
    const val TEXT_WIDTH_RESERVE_DP = 2f

    /** 自适应宽度在文本之外追加的宽度（dp）。 */
    const val AUTO_WIDTH_EXTRA_DP = 8f

    /** 自适应宽度的下限（dp）。 */
    const val MIN_AUTO_WIDTH_DP = 180f

    /** 自适应宽度的上限（dp）。 */
    const val MAX_AUTO_WIDTH_DP = 360f

    /** 标题行与正文行之间的间距（dp）。 */
    const val TEXT_GAP_DP = 2f

    /** 内容区的最小高度（dp）：面板比它更矮时按它计算字号缩放比例。 */
    const val MIN_INNER_HEIGHT_DP = 18f

    /** 内容区相对面板高度扣掉的合计留白（dp）。 */
    const val INNER_HEIGHT_INSET_DP = 4f

    /** 高度不足时字号的最小缩放比例；低于它文字不可读，剩余高度不再靠缩小字号腾出。 */
    const val MIN_TEXT_SCALE = 0.78f

    /** 标题行的字号（sp）。 */
    const val APP_TEXT_SP = 10f

    /** 正文行的字号（sp）。 */
    const val BODY_TEXT_SP = 13f

    /** 内容卡不透明度的下限与上限（百分比）。 */
    const val MIN_ALPHA_PERCENT = 35
    const val MAX_ALPHA_PERCENT = 100

    /** 叠加层不透明度的上限（百分比），下限为 0。 */
    const val MAX_OVERLAY_ALPHA_PERCENT = 70

    /** 内容卡的整体不透明度（0–1）：越界的百分比按取值范围收口。 */
    fun panelAlpha(alphaPercent: Int): Float =
        alphaPercent.coerceIn(MIN_ALPHA_PERCENT, MAX_ALPHA_PERCENT) / 100f

    /** 叠加层不透明度（百分比）：越界的值收口到 0–[MAX_OVERLAY_ALPHA_PERCENT]。 */
    fun overlayAlphaPercent(percent: Int): Int =
        percent.coerceIn(0, MAX_OVERLAY_ALPHA_PERCENT)

    /** 叠加层颜色的不透明通道（0–255）：按百分比折算。 */
    fun overlayAlpha(percent: Int): Int =
        Math.round(255f * percent / 100f)

    /** 文本可用宽度（px）：至少为 1，首帧宽度为零时不会把文本压到最小字号。 */
    fun availableTextWidthPx(panelWidthPx: Int, horizontalPaddingPx: Int, reservePx: Int): Int =
        Math.max(1, panelWidthPx - horizontalPaddingPx * 2 - reservePx)

    /**
     * 面板高度放不下两行文本时的字号缩放比例；放得下时返回 null。
     *
     * 比例不低于 [MIN_TEXT_SCALE]：面板高度由落点求解按气泡高度定下，继续缩小字号只会让文字不可读，
     * 因此比例触底后改由裁切承担，面板尺寸与落点保持不变。
     */
    fun textScaleForHeight(
        appHeightPx: Int,
        contentHeightPx: Int,
        panelHeightPx: Int,
        gapPx: Int,
        minInnerHeightPx: Int,
        innerInsetPx: Int,
    ): Float? {
        val innerHeight = Math.max(minInnerHeightPx, panelHeightPx - innerInsetPx)
        val needed = appHeightPx + gapPx + contentHeightPx
        if (needed <= innerHeight) return null
        return Math.max(MIN_TEXT_SCALE, innerHeight.toFloat() / needed)
    }

    /** 上下内边距（px）：剩余高度平分给上下两侧，不超过 [maxPaddingPx]，不为负。 */
    fun verticalPaddingPx(
        panelHeightPx: Int,
        appHeightPx: Int,
        contentHeightPx: Int,
        gapPx: Int,
        maxPaddingPx: Int,
    ): Int =
        Math.max(0, Math.min(maxPaddingPx, (panelHeightPx - appHeightPx - gapPx - contentHeightPx) / 2))

    /** 按内容自适应的宽度（px）：最宽的一行文本、两侧内边距与追加宽度之和，再收口到上下限。 */
    fun autoWidthPx(
        widestTextPx: Int,
        horizontalPaddingPx: Int,
        extraPx: Int,
        minWidthPx: Int,
        maxWidthPx: Int,
    ): Int =
        (widestTextPx + horizontalPaddingPx * 2 + extraPx).coerceIn(minWidthPx, maxWidthPx)
}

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

/** 气泡通知内容卡的整数像素边界，与 android.graphics.Rect 的 left / top / right / bottom 同义。 */
internal data class NotificationPreviewBounds(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
) {
    val width: Int get() = right - left

    val height: Int get() = bottom - top

    /** 水平中心；取整方式与 android.graphics.Rect.centerX() 相同，落点才与锚点坐标对齐。 */
    val centerX: Int get() = left + ((right - left) shr 1)

    val isEmpty: Boolean get() = left >= right || top >= bottom

    /** [other] 整体落在本边界之内。 */
    fun contains(other: NotificationPreviewBounds): Boolean =
        left <= other.left && top <= other.top && right >= other.right && bottom >= other.bottom

    /** [other] 与本边界有重叠区域。 */
    fun intersects(other: NotificationPreviewBounds): Boolean =
        left < other.right && other.left < right && top < other.bottom && other.top < bottom
}

/** 气泡通知内容卡的一个落点：窗口边界与靠气泡的一侧。 */
internal data class NotificationPreviewLanding(
    val bounds: NotificationPreviewBounds,
    /** 取值为 NotificationPreviewPlacement 的 SIDE_LEFT / SIDE_RIGHT / SIDE_ABOVE / SIDE_BELOW。 */
    val side: Int,
)

/**
 * 气泡通知内容卡落点的求解：可显示区域、候选一侧的顺序与逐个候选的校验。
 *
 * 只取完整候选，不把内容卡夹进可显示区域：夹取会抹掉内容卡与气泡的对齐关系，也会吃掉内容卡与
 * 屏幕边缘的间隙。一侧放不下就换下一侧，四侧都放不下返回 null。
 *
 * 输入输出一律为像素。窗口度量、流体云边界与文本期望宽度属于宿主读取，经 lambda 传入并按需求值：
 * 气泡边界为空时不读任何宿主状态；可显示区域无效时不查流体云、不量文本。
 */
internal object NotificationPreviewPlacement {
    /** 内容卡落在气泡左侧。 */
    const val SIDE_LEFT = 0

    /** 内容卡落在气泡右侧。 */
    const val SIDE_RIGHT = 1

    /** 内容卡落在气泡上方。 */
    const val SIDE_ABOVE = 2

    /** 内容卡落在气泡下方。 */
    const val SIDE_BELOW = 3

    /** 内容卡与系统栏、刘海、输入法之间的留白（dp）。 */
    const val SCREEN_MARGIN_DP = 10f

    /** 内容卡的最小宽度（dp）：一侧的可用宽度小于它时换下一侧。 */
    const val MIN_WIDTH_DP = 80f

    /** 内容卡与气泡的间距等于气泡高度除以该值。 */
    private const val ANCHOR_GAP_DIVISOR = 4f

    /** 偏好位置：自动时优先落在气泡朝向屏幕内侧的一侧。 */
    enum class Preference { AUTO, ABOVE, BELOW }

    /**
     * 可显示区域：屏幕范围扣除系统栏、刘海、输入法与四周留白。
     * [bottomInsetPx] 取系统栏下沿与输入法高度中较大者，输入法弹出时内容卡跟着上移。
     */
    fun safeArea(
        screen: NotificationPreviewBounds,
        barLeftPx: Int,
        barTopPx: Int,
        barRightPx: Int,
        bottomInsetPx: Int,
        marginPx: Int,
    ): NotificationPreviewBounds =
        NotificationPreviewBounds(
            left = screen.left + barLeftPx + marginPx,
            top = screen.top + barTopPx + marginPx,
            right = screen.right - barRightPx - marginPx,
            bottom = screen.bottom - bottomInsetPx - marginPx,
        )

    /**
     * 求内容卡的落点；四侧都放不下时返回 null。
     *
     * [safeArea]、[fluidCloud] 与 [desiredWidthPx] 是宿主读取，只在需要时求值：气泡边界为空时不求值，
     * 可显示区域无效时只求值 [safeArea]；其余情况下三者各求值一次，四个候选共用同一份结果。
     */
    fun resolve(
        anchor: NotificationPreviewBounds,
        preference: Preference,
        minimumWidthPx: Int,
        safeArea: () -> NotificationPreviewBounds?,
        fluidCloud: () -> NotificationPreviewBounds?,
        desiredWidthPx: () -> Int,
    ): NotificationPreviewLanding? {
        if (anchor.isEmpty) return null
        val safe = safeArea() ?: return null
        if (safe.isEmpty) return null
        val height = anchor.height
        val gap = Math.round(height / ANCHOR_GAP_DIVISOR)
        // 气泡偏左时内容卡向右展开（朝屏幕内侧），偏右时向左展开；另一侧留作后备。
        val inward = if (anchor.centerX < safe.centerX) SIDE_RIGHT else SIDE_LEFT
        val outward = if (inward == SIDE_RIGHT) SIDE_LEFT else SIDE_RIGHT
        val order = when (preference) {
            Preference.ABOVE -> intArrayOf(SIDE_ABOVE, SIDE_BELOW, inward, outward)
            Preference.BELOW -> intArrayOf(SIDE_BELOW, SIDE_ABOVE, inward, outward)
            Preference.AUTO -> intArrayOf(inward, outward, SIDE_ABOVE, SIDE_BELOW)
        }
        val cloud = fluidCloud()
        val desiredWidth = desiredWidthPx()
        for (side in order) {
            val sideBySide = side == SIDE_LEFT || side == SIDE_RIGHT
            val y: Int
            val room: Int
            if (sideBySide) {
                // 并排时内容卡顶边与气泡顶边对齐，可用宽度取气泡到可显示区域边缘的距离。
                y = anchor.top
                room = if (side == SIDE_RIGHT) {
                    safe.right - anchor.right - gap
                } else {
                    anchor.left - gap - safe.left
                }
            } else {
                y = if (side == SIDE_ABOVE) anchor.top - gap - height else anchor.bottom + gap
                room = safe.width
            }
            if (room < minimumWidthPx || y < safe.top || y + height > safe.bottom) continue
            val width = Math.min(desiredWidth, room)
            val x = if (side == SIDE_RIGHT) {
                anchor.right + gap
            } else if (side == SIDE_LEFT) {
                anchor.left - gap - width
            } else {
                // 上下两侧以气泡为中心；宽度超过可显示区域时贴边。
                (anchor.centerX - width / 2).coerceIn(safe.left, safe.right - width)
            }
            val bounds = NotificationPreviewBounds(x, y, x + width, y + height)
            if (!safe.contains(bounds) || (cloud != null && bounds.intersects(cloud))) continue
            return NotificationPreviewLanding(bounds, side)
        }
        return null
    }
}

/**
 * 气泡通知内容卡展开、收回与正文滚动的条件。
 *
 * 只按传入的状态给出结论，不读视图与宿主：状态由视图入口在调用点取好再传入，这里因此可以在 JVM 单测中直接验证。
 * [attached] 指窗口仍挂在窗口管理器上，[dismissing] 指收回已经开始，[dwellScheduled] 指停留计时已经排期。
 */
internal object NotificationPreviewRules {
    /** 可以展开：同一张内容卡只挂载一次，且窗口管理器可用。 */
    fun canShow(attached: Boolean, windowAvailable: Boolean): Boolean =
        !attached && windowAvailable

    /** 可以接收新的气泡边界：未挂载或正在收回的内容卡不再跟随气泡。 */
    fun acceptsAnchor(attached: Boolean, dismissing: Boolean): Boolean =
        attached && !dismissing

    /** 气泡边界变化后要重算落点；展开动画进行中不重算，由动画把窗口送达最终边界。 */
    fun shouldRefreshPlacement(anchorChanged: Boolean, entranceRunning: Boolean): Boolean =
        anchorChanged && !entranceRunning

    /** 锚点轮询继续排期：收回开始后轮询自行结束，不再排期。 */
    fun shouldPollAnchor(attached: Boolean, dismissing: Boolean): Boolean =
        attached && !dismissing

    /** 可以排期停留：每张内容卡只排期一次，未挂载或正在收回时不排期。 */
    fun canScheduleDwell(dwellScheduled: Boolean, attached: Boolean, dismissing: Boolean): Boolean =
        !dwellScheduled && attached && !dismissing

    /** 停留到期是否收回：通话类内容卡常驻，等通知自己消失。 */
    fun dismissesAfterDwell(keepAlive: Boolean): Boolean = !keepAlive

    /** 可以开始收回：未挂载或已在收回中的内容卡不做处理。 */
    fun canDismiss(attached: Boolean, dismissing: Boolean): Boolean =
        attached && !dismissing

    /** 正文可以推进一帧：未在滚动、停留已排期或内容卡不可用时都不推进。 */
    fun canScroll(scrolling: Boolean, attached: Boolean, dismissing: Boolean, dwellScheduled: Boolean): Boolean =
        scrolling && attached && !dismissing && !dwellScheduled

    /** 正文的最大横向滚动量（px）：文本宽度减视口宽度，滚到这里正文尾部正好贴住右沿。 */
    fun scrollRangePx(textWidthPx: Float, viewportPx: Int): Float =
        textWidthPx - viewportPx

    /**
     * 推进一帧后的位移：内容卡可见时才经 [advance] 推进，不可见时位移保持不动。
     * [advance] 只在可见时调用，时间与速度的读取因此不会在不可见时发生。
     */
    fun advanceScroll(offset: Float, visible: Boolean, advance: () -> Float): Float =
        if (visible) advance() else offset

    /** 整条正文已经滚完一遍。 */
    fun isScrollFinished(offset: Float, scrollRangePx: Float): Boolean =
        offset <= -scrollRangePx
}

/**
 * 气泡通知内容卡的文本截断判定：标题行的字号压缩与省略，以及标题行文案的拼接。
 *
 * 标题行放不下时先压缩字号，压缩到最小字号仍放不下才省略；一步到位地省略会让本可完整显示的标题被截断。
 * 正文不在这里处理：正文保持完整单行，溢出部分靠横向滚动显示，不截断。
 */
internal object NotificationPreviewTextFit {
    /** 标题行里发送者与应用名之间的分隔符。 */
    private const val TITLE_SEPARATOR = " \u00b7 "

    /** 按当前字号测得的文本是否放得下可用宽度；测得宽度为 0 视为放得下。 */
    fun fits(measuredWidthPx: Float, availableWidthPx: Int): Boolean =
        measuredWidthPx <= availableWidthPx.toFloat() || measuredWidthPx <= 0f

    /** 放不下时改用的字号（sp）：按可用宽度等比压缩，不低于最小字号 [minimumSp]。 */
    fun fittedSizeSp(preferredSp: Float, minimumSp: Float, availableWidthPx: Int, measuredWidthPx: Float): Float =
        Math.max(minimumSp, preferredSp * availableWidthPx / measuredWidthPx)

    /** 改用压缩字号后重新测得的宽度仍放不下：需要省略。 */
    fun needsEllipsis(measuredWidthPx: Float, availableWidthPx: Int): Boolean =
        measuredWidthPx > availableWidthPx.toFloat()

    /** 标题行文案：发送者与应用名都有时用分隔符连接，缺其一时只显示存在的一方。 */
    fun titleLine(sender: String?, appName: String?): String =
        when {
            sender.isNullOrEmpty() -> appName ?: ""
            appName.isNullOrEmpty() -> sender ?: ""
            else -> sender + TITLE_SEPARATOR + appName
        }
}

/**
 * 气泡通知内容卡的时长基准（毫秒）：展开与收回的动画时长、停留时长、锚点轮询的首次延迟与间隔。
 *
 * 短正文停 [DWELL_MS] 后收回；超宽正文滚完一遍后再停 [DWELL_MS]。停留从内容确定之时开始计时，
 * 展开动画的时长不计入。
 */
internal object NotificationPreviewTiming {
    /** 从气泡展开成完整面板的动画时长。 */
    const val ENTRANCE_DURATION_MS = 330L

    /** 从完整面板收回到气泡的动画时长。 */
    const val COLLAPSE_DURATION_MS = 270L

    /** 内容确定（短正文无需滚动，或超宽正文滚完一遍）之后的停留时长。 */
    const val DWELL_MS = 3_000L

    /** 展开开始后隔多久做第一次锚点轮询；展开动画在此之前结束，轮询接手落点的刷新。 */
    const val ANCHOR_POLL_FIRST_DELAY_MS = 320L

    /** 锚点轮询的间隔。 */
    const val ANCHOR_POLL_INTERVAL_MS = 360L
}
