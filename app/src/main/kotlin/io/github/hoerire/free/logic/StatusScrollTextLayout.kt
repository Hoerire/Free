package io.github.hoerire.free.logic

/**
 * 滚动通知的文本测量规则：懒测量的启用条件、文字可视宽度、基线位置与代理对边界。
 *
 * 字形宽度只能由视图层的 Paint 测量；这里只接收测量结果并做下标与累加运算，
 * 不依赖 android.*，可在 JVM 单测中直接验证。
 */
internal object StatusScrollTextLayout {
    /** 量字符宽度的分块大小：一次交给系统一整块，避免逐字调用。 */
    const val WIDTH_CHUNK = 256

    /**
     * 超过这么多字的通知改为懒测量：不整条 measureText，也不整条铺位图切片。
     *
     * 短通知整条测量只要几十微秒，懒测量反而多一层索引；长通知每多量一次都是
     * 主线程上的字形排版，越长越明显。
     */
    const val LAZY_WIDTH_MIN_CHARS = 256

    /** 这条文本是否走懒测量。 */
    fun usesLazyWidth(textLength: Int): Boolean = textLength >= LAZY_WIDTH_MIN_CHARS

    /** 文字的可视宽度：滚动通知宽度扣掉滚动通知视图的左内边距与图标槽，最小为 1。 */
    fun contentWidth(viewWidth: Int, paddingLeft: Int, iconSlot: Int): Int =
        Math.max(1, viewWidth - paddingLeft - iconSlot)

    /**
     * 文字基线的纵坐标：字形在行高内垂直居中。
     *
     * 绘制不经过 TextView 的排版，基线只能由行高与字体度量直接算出。
     */
    fun baselineY(heightPx: Int, ascent: Float, descent: Float): Float =
        heightPx / 2f - (ascent + descent) / 2f

    /**
     * 把可见字符范围 [start, end) 扩到代理对边界。
     *
     * 从 emoji 等代理对中间切开会绘制出半个字形：起点落在低代理上时向前并入一个字符，
     * 末字符是高代理时向后并入一个字符。
     */
    fun surrogateSafeRange(text: String, start: Int, end: Int): IntRange {
        var safeStart = start
        var safeEnd = end
        if (safeStart > 0 && Character.isLowSurrogate(text[safeStart])) safeStart--
        if (safeEnd < text.length && Character.isHighSurrogate(text[safeEnd - 1])) safeEnd++
        return safeStart until safeEnd
    }
}

/**
 * 懒测量的累计宽度表：下标 i 处是前 i 个字符的宽度之和，[coveredWidth] 是已量前缀的宽度。
 *
 * 宽度表按需扩展：起滚那一帧只量可视区需要的头一段，其余随滚动逐块补齐，
 * 单帧成本有上限，与文本总长无关。整条量完会让宽度表与挂载滚动通知、隐藏邻居落在同一帧，
 * 是起滚瞬间卡顿的来源（日志显示 1027 字的通知约 33k px）。
 */
internal class StatusScrollWidthTable(private val textLength: Int) {
    private var table = FloatArray(minOf(textLength + 1, StatusScrollTextLayout.WIDTH_CHUNK + 1))

    /** 已经量过的字符数；有效下标是 0..indexed。 */
    var indexed = 0
        private set

    /** 整条文本是否已经量完。 */
    val isComplete: Boolean get() = indexed >= textLength

    /** 已量前缀的宽度。 */
    val coveredWidth: Float get() = table[indexed]

    /** 累计宽度数组；有效下标是 0..indexed。 */
    fun widths(): FloatArray = table

    /**
     * 覆盖到文本坐标 [x] 还需要量的字符数，0 表示已经覆盖。
     *
     * 至少量完第一块：判定「要不要滚」和首帧绘制都需要一个前缀宽度。
     */
    fun pendingCountFor(x: Float): Int {
        val covered = indexed != 0 && (indexed >= textLength || table[indexed] >= x)
        if (covered) return 0
        return minOf(StatusScrollTextLayout.WIDTH_CHUNK, textLength - indexed)
    }

    /** 追加一段量得的逐字宽度，并累加进宽度表。 */
    fun appendChunk(chunk: FloatArray) {
        val count = chunk.size
        if (table.size < indexed + count + 1) {
            table = table.copyOf(maxOf(table.size * 2, indexed + count + 1))
        }
        var total = table[indexed]
        for (offset in 0 until count) {
            total += chunk[offset]
            table[indexed + offset + 1] = total
        }
        indexed += count
    }
}
