package io.github.hoerire.free.bubble

import kotlin.math.floor

/**
 * 滚动文字的位图切片。
 *
 * 整条文字预渲染成若干片，每片不超过 [TILE_PX] 宽：滚动时每帧只对可见的那一两片
 * 做绘制，超长通知也不会退回逐帧的字形排版——那正是超长文本偶发卡顿的来源。
 *
 * 纯数学，不碰 Bitmap/Canvas，切法与可见范围可以在 JVM 单测里直接验证。
 */
internal object TextRasterTiles {
    /** 单片宽度：1024px 的内存与纹理开销都很小，一屏最多画两三片。 */
    const val TILE_PX = 1024

    /**
     * 最多切这么多片（约 24k px，一千多个汉字）。
     *
     * 更长的通知退回逐帧绘制：那种长度极少见，为它常驻几十 MB 位图不值得。
     */
    const val MAX_TILES = 24

    /** 整条文字要预渲染的总宽度（含左右各一个像素的余量）。 */
    fun rasterWidth(textWidth: Float): Int =
        if (textWidth <= 0f) 0 else (textWidth + 2f).toInt().coerceAtLeast(1)

    /** 整条文字切成几片；超过上限返回 0（调用方退回逐帧绘制）。 */
    fun tileCount(textWidth: Float): Int {
        val total = rasterWidth(textWidth)
        if (total <= 0 || total > TILE_PX * MAX_TILES) return 0
        return (total + TILE_PX - 1) / TILE_PX
    }

    /** 第 [index] 片的宽度（最后一片可能更窄）。 */
    fun tileWidth(textWidth: Float, index: Int): Int {
        if (index < 0) return 0
        return (rasterWidth(textWidth) - index * TILE_PX).coerceIn(0, TILE_PX)
    }

    /**
     * 与可视区 [viewLeft, viewRight) 相交的切片下标范围。
     *
     * [baseX] 是第 0 片的左缘（文字起点 + 当前滚动位移）。
     * 返回空范围表示这一帧没有任何一片需要画。
     */
    fun visibleTiles(baseX: Float, viewLeft: Float, viewRight: Float, count: Int): IntRange {
        if (count <= 0 || viewRight <= viewLeft) return IntRange.EMPTY
        val rasterRight = baseX + count * TILE_PX
        if (rasterRight <= viewLeft || baseX >= viewRight) return IntRange.EMPTY
        val first = floor((viewLeft - baseX) / TILE_PX).toInt().coerceIn(0, count - 1)
        val last = ((viewRight - baseX) / TILE_PX).toInt().coerceIn(0, count - 1)
        if (last < first) return IntRange.EMPTY
        return first..last
    }
}
