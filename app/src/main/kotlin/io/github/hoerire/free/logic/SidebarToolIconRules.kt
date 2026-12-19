package io.github.hoerire.free.logic

/**
 * 快捷方式图标解码前的纯判断：图标字节是否可解码、解码的采样比例。
 */
internal object SidebarToolIconRules {
    /** 图标字节数的上限；为空或超过上限的字节不解码。 */
    const val MAX_ICON_BYTES = 1_048_576

    /** 字节数在 1 到 [MAX_ICON_BYTES] 之间（含两端）才解码。 */
    fun isDecodableSize(byteCount: Int): Boolean = byteCount in 1..MAX_ICON_BYTES

    /**
     * 解码采样比例：长边超过 [maxEdge] 时按 2 的幂逐级缩小，直到缩小后的长边不超过 [maxEdge]。
     * 取 2 的幂与 BitmapFactory.inSampleSize 的语义一致。
     */
    fun sampleSize(width: Int, height: Int, maxEdge: Int): Int {
        var inSampleSize = 1
        while (maxOf(width, height) / inSampleSize > maxEdge) inSampleSize *= 2
        return inSampleSize
    }
}
