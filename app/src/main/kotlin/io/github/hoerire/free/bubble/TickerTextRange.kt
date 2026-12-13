package io.github.hoerire.free.bubble

/**
 * 超长滚动文字的可见字符范围。
 *
 * 位图切片有张数上限（见 TextRasterTiles）；更长的通知不再整条逐帧排版，
 * 而是只把与可视区相交的那几十个字交给画布——每帧成本与文本总长无关。
 *
 * 纯数学：输入是每个字符左缘的累计宽度（widths[0] = 0，widths[n] = 文本总宽），
 * 输出是 [start, end) 下标区间，可以在 JVM 单测里直接验证。
 */
internal object TickerTextRange {
    /** 与可视区 [fromX, toX) 相交的字符范围；[widths] 整条都有效。 */
    fun visible(widths: FloatArray, fromX: Float, toX: Float): IntRange =
        visible(widths, widths.size - 1, fromX, toX)

    /**
     * 只在前 [count] 个字符有效时求可见范围（超长文本的宽度表是懒测量的，
     * 数组容量可能大于已经量过的那一段）。
     */
    fun visible(widths: FloatArray, count: Int, fromX: Float, toX: Float): IntRange {
        val available = widths.size - 1
        if (available <= 0) return IntRange.EMPTY
        val total = count.coerceIn(0, available)
        if (total <= 0 || toX <= fromX) return IntRange.EMPTY
        if (fromX >= widths[total]) return IntRange.EMPTY
        // 第一个左缘 > fromX 的字符，前一个（可能为 0）就是起点。
        var lo = 0
        var hi = total
        while (lo < hi) {
            val mid = (lo + hi) / 2
            if (widths[mid] > fromX) hi = mid else lo = mid + 1
        }
        val start = (lo - 1).coerceIn(0, total - 1)
        // 第一个左缘 >= toX 的字符：它之前的字符都还有一部分在可视区里。
        lo = 0
        hi = total
        while (lo < hi) {
            val mid = (lo + hi) / 2
            if (widths[mid] >= toX) hi = mid else lo = mid + 1
        }
        val end = lo.coerceIn(start + 1, total)
        return start until end
    }
}
