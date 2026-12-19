package io.github.hoerire.free.logic

/**
 * 剪贴板文本共用的字符判定与规整：行分隔、汉字 / 数字判定、裁剪与截断。
 *
 * 电话、链接、地址、搜索各条规则引用同一处定义，保证各类别看到的是同一份文本。
 */
internal object ClipboardTextRules {
    /** 含汉字。 */
    val HAS_CJK = Regex("[\\u4e00-\\u9fa5]")

    /** 含数字。 */
    val HAS_DIGIT = Regex("\\d")

    /** 地点卡片扫描用的行分隔符。 */
    val LINE_BREAK = Regex("[\\r\\n]+")

    /** 文本含其中任意一个词时为真。 */
    fun containsAny(value: String, words: Array<String>): Boolean {
        for (word in words) {
            if (value.contains(word)) return true
        }
        return false
    }

    /**
     * 与 Java `String.trim()` 相同的裁剪：只去掉 <= ' ' 的字符。
     *
     * Kotlin 的 trim() 还会去掉中文分享文本里常见的全角空格 U+3000 等 Unicode 空白，
     * 改变电话 / URL / 地址正则看到的内容，因此各类别统一使用这一处裁剪。
     */
    fun javaTrim(value: String): String = value.trim { it <= ' ' }

    /** 超过 [max] 个字符时截取前 [max] 个字符。 */
    fun shorten(value: String, max: Int): String {
        return if (value.length <= max) value else value.substring(0, max)
    }
}
