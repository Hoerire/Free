package io.github.hoerire.free.logic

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
