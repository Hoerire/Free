package io.github.hoerire.free.logic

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
