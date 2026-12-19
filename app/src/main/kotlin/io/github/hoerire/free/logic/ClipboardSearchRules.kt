package io.github.hoerire.free.logic

/**
 * 普通文字搜索判定：剪贴板文本是一个词或一小段话时，给出「用浏览器搜索」的建议。
 *
 * 至少含一个字母或汉字才产生建议，纯数字、标点、emoji 不产生建议；
 * 较长、无空格且不含汉字的单个片段更像口令、密钥或哈希，同样不产生建议。
 */
internal object ClipboardSearchRules {
    /** 普通文字搜索的最大长度：更长的文本不像一个词或一小段话，不作为搜索建议。 */
    private const val SEARCH_MAX_CHARS = 120

    /** 至少含一个字母或汉字才作为搜索建议；纯数字、标点、emoji 不产生建议。 */
    private val SEARCHABLE = Regex("[A-Za-z\\u4e00-\\u9fa5]")

    /** 折叠连续空白（含全角空格），多行文本压成一行再搜。 */
    private val SEARCH_WHITESPACE = Regex("[\\s\\u3000]+")

    /** 搜索词，即折叠空白后的文本；不满足搜索条件时返回 null。 */
    fun searchQuery(text: String?): String? {
        if (text == null) return null
        val normalized = SEARCH_WHITESPACE.replace(text, " ").trim()
        // 单字同样允许搜索：过滤条件只有空串与超长。
        if (normalized.isEmpty() || normalized.length > SEARCH_MAX_CHARS) return null
        if (!SEARCHABLE.containsMatchIn(normalized)) return null
        // 较长、无空格且不含汉字的单个片段更像口令、密钥或哈希，不作为搜索建议。
        if (normalized.length > 40 && !normalized.contains(' ') &&
            !ClipboardTextRules.HAS_CJK.containsMatchIn(normalized)
        ) {
            return null
        }
        return normalized
    }
}
