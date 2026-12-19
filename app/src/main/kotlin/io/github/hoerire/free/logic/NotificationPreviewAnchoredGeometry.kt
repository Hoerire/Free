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
