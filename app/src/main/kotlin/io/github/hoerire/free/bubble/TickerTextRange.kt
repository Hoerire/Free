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
    /** 与可视区 [fromX, toX) 相交的字符范围；没有可见字符时返回空范围。 */
    fun visible(widths: FloatArray, fromX: Float, toX: Float): IntRange {
        val count = widths.size - 1
        if (count <= 0 || toX <= fromX) return IntRange.EMPTY
        if (fromX >= widths[count]) return IntRange.EMPTY
        // 第一个左缘 > fromX 的字符，前一个（可能为 0）就是起点。
        var lo = 0
        var hi = count
        while (lo < hi) {
            val mid = (lo + hi) / 2
            if (widths[mid] > fromX) hi = mid else lo = mid + 1
        }
        val start = (lo - 1).coerceIn(0, count - 1)
        // 第一个左缘 >= toX 的字符：它之前的字符都还有一部分在可视区里。
        lo = 0
        hi = count
        while (lo < hi) {
            val mid = (lo + hi) / 2
            if (widths[mid] >= toX) hi = mid else lo = mid + 1
        }
        val end = lo.coerceIn(start + 1, count)
        return start until end
    }
}
