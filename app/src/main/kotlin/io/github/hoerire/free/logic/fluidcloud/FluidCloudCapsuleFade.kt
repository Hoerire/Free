package io.github.hoerire.free.logic.fluidcloud

import io.github.hoerire.free.logic.ticker.StatusScrollEdgeFade
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * 灵动通知胶囊滚动时的文字渐隐规则：两遍绘制各自在哪些横坐标区间、以多宽的渐隐遮罩覆盖。
 *
 * 渐隐宽度沿用滚动通知（[StatusScrollEdgeFade]），只在实际向左滚动（scrollX > 0）时生效，静止不加遮罩：
 * - 文字视图左缘（第一遍）与右缘（第二遍）沿用滚动通知的端头渐隐：文字滚出/还有余量伸出边界时淡出；
 * - 挖孔左侧（第一遍右端）与挖孔右侧（第二遍左端）的整字裁剪边会沿字形边界逐帧跳动一个最大字宽，
 *   因此渐隐带在洞缘留出一段全透明平台罩住跳动，再向外用渐隐宽度过渡到不透明。
 *   挖孔左右两侧的占位（平台 + 渐隐带）合计固定为 [HOLE_TOTAL_PX] 像素，每侧各占一半；
 *   渐隐带超出每侧占位的部分被压缩到占位内，不留透明平台。
 *
 * 纯几何，不依赖 android.*，可在 JVM 单测中直接验证。
 */
internal object FluidCloudCapsuleFade {
    /** 渐隐宽度（dp），与滚动通知共用同一个参数。 */
    const val EDGE_FADE_DP = StatusScrollEdgeFade.EDGE_FADE_DP

    /** 挖孔左右两侧留给渐隐的总占位（像素），左右各占一半。 */
    const val HOLE_TOTAL_PX = 38f

    /** 挖孔每一侧的占位（像素）：总占位的一半。 */
    val HOLE_SIDE_PX: Float
        get() = HOLE_TOTAL_PX / 2f

    /**
     * 洞缘渐隐带的宽度：不超过每侧占位，占位不够时渐隐带随之收窄。
     *
     * @param fade 滚动通知的渐隐带宽（像素）。
     */
    fun holeFade(fade: Float): Float =
        fade.coerceIn(0f, HOLE_SIDE_PX)

    /** 渐变色标：位置 0..1（相对渐变区间），透明度 0..1。 */
    data class AlphaStop(val position: Float, val alpha: Float)

    /**
     * 一段可见文字上的渐隐遮罩：在 [drawLeft, drawRight] 内绘制，透明度沿
     * [gradientLeft, gradientRight] 变化。
     *
     * 左端：若 [leftFade] > 0，在 [gradientLeft, gradientLeft + leftPlateau] 保持全透明，
     * 再用 [leftFade] 过渡到不透明；否则左端不透明。右端同理：[rightPlateau] 全透明平台紧贴
     * [gradientRight]，[rightFade] 过渡到不透明。
     */
    data class Mask(
        val drawLeft: Float,
        val drawRight: Float,
        val gradientLeft: Float,
        val gradientRight: Float,
        val leftPlateau: Float,
        val leftFade: Float,
        val rightPlateau: Float,
        val rightFade: Float,
    ) {
        val gradientWidth: Float
            get() = gradientRight - gradientLeft

        val isEmpty: Boolean
            get() =
                drawRight <= drawLeft || gradientWidth <= 0f || (leftFade <= 0f && rightFade <= 0f)

        /** 供 LinearGradient 使用的透明度断点（位置升序、严格递增、范围 0..1）。 */
        fun alphaStops(): List<AlphaStop> {
            val width = gradientWidth
            if (width <= 0f || isEmpty) return emptyList()
            var leftZero = if (leftFade > 0f) max(leftPlateau, 0f) else 0f
            var leftRamp = if (leftFade > 0f) max(leftFade, 0f) else 0f
            var rightZero = if (rightFade > 0f) max(rightPlateau, 0f) else 0f
            var rightRamp = if (rightFade > 0f) max(rightFade, 0f) else 0f
            if (leftRamp <= 0f && rightRamp <= 0f) return emptyList()
            val total = leftZero + leftRamp + rightZero + rightRamp
            if (total > width) {
                val scale = width / total
                leftZero *= scale
                leftRamp *= scale
                rightZero *= scale
                rightRamp *= scale
            }
            val raw = ArrayList<AlphaStop>(6)
            if (leftRamp > 0f) {
                raw.add(AlphaStop(0f, 0f))
                if (leftZero > 0f) raw.add(AlphaStop(leftZero / width, 0f))
                raw.add(AlphaStop((leftZero + leftRamp) / width, 1f))
            } else {
                raw.add(AlphaStop(0f, 1f))
            }
            if (rightRamp > 0f) {
                raw.add(AlphaStop((width - rightZero - rightRamp) / width, 1f))
                if (rightZero > 0f) raw.add(AlphaStop((width - rightZero) / width, 0f))
                raw.add(AlphaStop(1f, 0f))
            } else {
                raw.add(AlphaStop(1f, 1f))
            }
            raw.sortBy { it.position }
            val stops = ArrayList<AlphaStop>(raw.size)
            for (stop in raw) {
                val last = stops.lastOrNull()
                if (last != null && abs(last.position - stop.position) < 1e-5f) {
                    if (stop.alpha < last.alpha) stops[stops.size - 1] = AlphaStop(last.position, stop.alpha)
                    continue
                }
                stops.add(stop)
            }
            return stops
        }
    }

    /** 两遍绘制各自的渐隐遮罩；某一遍没有需要渐隐的文字时为 null。两遍都不需要时 [masks] 返回 null。 */
    data class Masks(val first: Mask?, val second: Mask?)

    /**
     * 两遍绘制的渐隐遮罩；不滚动（[scrollX] 不大于 0）或两遍都无渐隐时返回 null。
     *
     * @param viewLeft 文字视图左缘（页面坐标）。
     * @param viewWidth 文字视图宽度。
     * @param compoundPaddingLeft 文字视图左内边距，正文从这里开始。
     * @param lineWidth 整行文字宽度。
     * @param scrollX 文字当前向左滚动的距离。
     * @param threshold 分段阈值（挖孔左缘附近，未滚动文字坐标里的页面横坐标）。
     * @param holeRight 挖孔右缘（页面坐标）。
     * @param shift 第二遍内容的右移距离（像素），与绘制时的实际右移量一致。
     * @param keptRight 第一遍的裁剪右缘（字形边界）。
     * @param movedLeft 第二遍的裁剪左缘（字形边界；没有右侧内容时为 +∞）。
     * @param rootWidth 页面根布局宽度。
     * @param maxFade 最大渐隐宽度（像素）。
     * @param maxGlyph 行内相邻字形边界的最大间距（像素）；保留参数，洞缘占位已改为固定像素。
     */
    fun masks(
        viewLeft: Float,
        viewWidth: Float,
        compoundPaddingLeft: Float,
        lineWidth: Float,
        scrollX: Float,
        threshold: Float,
        holeRight: Float,
        keptRight: Float,
        movedLeft: Float,
        shift: Float,
        rootWidth: Float,
        maxFade: Float,
        maxGlyph: Float,
    ): Masks? {
        if (scrollX <= 0f || viewWidth <= 0f || lineWidth <= 0f || rootWidth <= 0f || maxFade <= 0f) return null
        val viewRight = viewLeft + viewWidth
        val contentLeft = viewLeft + compoundPaddingLeft - scrollX
        val first =
            firstMask(
                viewLeft,
                viewRight,
                contentLeft,
                lineWidth,
                threshold,
                keptRight,
                rootWidth,
                maxFade,
                maxGlyph,
            )
        val second =
            secondMask(
                viewLeft,
                viewRight,
                contentLeft,
                lineWidth,
                threshold,
                // 第二遍从「阈值 + 右移量」处开始画，挖孔右缘的遮罩起点与它对齐。
                holeRight = threshold + shift,
                movedLeft,
                shift,
                rootWidth,
                maxFade,
                maxGlyph,
            )
        if (first == null && second == null) return null
        return Masks(first, second)
    }

    private fun firstMask(
        viewLeft: Float,
        viewRight: Float,
        contentLeft: Float,
        lineWidth: Float,
        threshold: Float,
        keptRight: Float,
        rootWidth: Float,
        maxFade: Float,
        maxGlyph: Float,
    ): Mask? {
        val drawLeft = max(viewLeft, 0f)
        val effectiveViewRight = min(viewRight, rootWidth)
        val visibleRight = min(min(keptRight, effectiveViewRight), rootWidth)
        if (visibleRight <= drawLeft) return null
        if (threshold < effectiveViewRight) {
            // 挖孔切在文字视图内：第一遍右端是逐帧跳动的字形裁剪边，用洞缘平台 + 渐隐带罩住。
            if (threshold <= drawLeft) return null
            val leftFade = if (contentLeft < drawLeft) maxFade else 0f
            val drawRight = min(visibleRight, threshold)
            if (drawRight <= drawLeft) return null
            return Mask(
                drawLeft = drawLeft,
                drawRight = drawRight,
                gradientLeft = drawLeft,
                gradientRight = threshold,
                leftPlateau = 0f,
                leftFade = leftFade,
                rightPlateau = 0f,
                rightFade = holeFade(maxFade),
            ).takeUnless { it.isEmpty }
        }
        // 文字视图整个在分段线左边：第一遍右端是文字视图右缘/页面右缘，按滚动通知的端头规则渐隐。
        val gradientRight = effectiveViewRight
        if (gradientRight <= drawLeft) return null
        val widths =
            StatusScrollEdgeFade.widths(
                needsScroll = true,
                fullWidth = lineWidth,
                offsetX = contentLeft - drawLeft,
                clipWidth = gradientRight - drawLeft,
                maxFade = maxFade,
            ) ?: return null
        val drawRight = min(visibleRight, gradientRight)
        if (drawRight <= drawLeft) return null
        return Mask(
            drawLeft = drawLeft,
            drawRight = drawRight,
            gradientLeft = drawLeft,
            gradientRight = gradientRight,
            leftPlateau = 0f,
            leftFade = widths.left,
            rightPlateau = 0f,
            rightFade = widths.right,
        ).takeUnless { it.isEmpty }
    }

    private fun secondMask(
        viewLeft: Float,
        viewRight: Float,
        contentLeft: Float,
        lineWidth: Float,
        threshold: Float,
        holeRight: Float,
        movedLeft: Float,
        shift: Float,
        rootWidth: Float,
        maxFade: Float,
        maxGlyph: Float,
    ): Mask? {
        if (!movedLeft.isFinite()) return null
        val shiftedViewLeft = viewLeft + shift
        val shiftedViewRight = viewRight + shift
        val drawLeft = max(max(movedLeft, shiftedViewLeft), 0f)
        val drawRight = min(shiftedViewRight, rootWidth)
        if (drawRight <= drawLeft) return null
        val holeEdge = shiftedViewLeft <= holeRight
        val gradientLeft: Float
        val leftPlateau: Float
        val leftFade: Float
        if (holeEdge) {
            // 挖孔右缘切在右移后的文字视图内：左端是逐帧跳动的字形裁剪边，用洞缘平台 + 渐隐带罩住。
            gradientLeft = holeRight
            leftPlateau = 0f
            leftFade = holeFade(maxFade)
        } else {
            gradientLeft = shiftedViewLeft
            leftPlateau = 0f
            leftFade = if (contentLeft + shift < gradientLeft) maxFade else 0f
        }
        if (gradientLeft >= drawRight) return null
        val widths =
            StatusScrollEdgeFade.widths(
                needsScroll = true,
                fullWidth = lineWidth,
                offsetX = contentLeft + shift - gradientLeft,
                clipWidth = drawRight - gradientLeft,
                maxFade = maxFade,
            )
        return Mask(
            drawLeft = drawLeft,
            drawRight = drawRight,
            gradientLeft = gradientLeft,
            gradientRight = drawRight,
            leftPlateau = leftPlateau,
            leftFade = leftFade,
            rightPlateau = 0f,
            rightFade = widths?.right ?: 0f,
        ).takeUnless { it.isEmpty }
    }
}
