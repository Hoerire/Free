package io.github.hoerire.free.bubble

/**
 * 滚动通知的文案拼装（纯函数，可单测）。
 *
 * 应用身份由状态栏滚动条左侧的图标表达，文字只放标题和正文；正文里如果重复了
 * 标题则去掉那一段。微信多条通知的形状是：
 *   title = "无渡"，text = "[5条]无渡: 8888"
 * 所以先摘掉开头的「[5条]」计数标记，再处理重复的会话名。
 */
internal object StatusTickerText {

    /** 开头的计数标记：[5条] / (5条) / （5条）。 */
    private val COUNT_MARKER = Regex("^[\\[(（]\\s*\\d+\\s*条\\s*[\\])）]\\s*")

    fun compose(title: String, body: String): String {
        val cleanTitle = title.trim()
        val cleanBody = stripRepeatedTitle(cleanTitle, body.trim())
        return buildString {
            if (cleanTitle.isNotEmpty()) append(cleanTitle)
            if (cleanBody.isNotEmpty()) {
                if (isNotEmpty()) append(' ')
                append(cleanBody)
            }
        }
    }

    /**
     * 去掉正文开头重复的会话名；开头的计数标记会保留下来（"无渡 [5条] 8888"）。
     *
     * 只有「名字 + 分隔符 + 还有内容」时才剥，避免把正文整段吃掉。
     * 标题带计数后缀（"无渡 [3条]"）时，还会拿标题的第一个词当候选。
     */
    fun stripRepeatedTitle(title: String, body: String): String {
        if (title.isEmpty() || body.isEmpty()) return body
        val marker = COUNT_MARKER.find(body)?.value?.trim().orEmpty()
        val rest = if (marker.isEmpty()) body else body.substring(marker.length).trimStart()
        val stripped = stripTitlePrefix(title, rest)
        return when {
            marker.isEmpty() -> stripped
            // 没剥掉任何东西 → 原文原样返回，不要在标记后面插空格
            stripped.length == rest.length -> body
            stripped.isEmpty() -> body
            else -> marker + " " + stripped
        }
    }

    private fun stripTitlePrefix(title: String, body: String): String {
        val candidates =
            buildList {
                add(title)
                add(
                    title.substringBefore(' ')
                        .substringBefore('·')
                        .substringBefore('：')
                        .substringBefore(':')
                        .trim(),
                )
            }.filter { it.isNotEmpty() }.distinct().sortedByDescending { it.length }
        for (candidate in candidates) {
            if (body.length <= candidate.length) continue
            if (!body.startsWith(candidate)) continue
            val rest = body.substring(candidate.length).trimStart()
            if (rest.isEmpty()) continue
            if (rest[0] !in SEPARATORS) continue
            val stripped = rest.substring(1).trimStart()
            if (stripped.isNotEmpty()) return stripped
        }
        return body
    }

    private val SEPARATORS = charArrayOf(':', '：', '·', '-', '—', '，', ',')
}
