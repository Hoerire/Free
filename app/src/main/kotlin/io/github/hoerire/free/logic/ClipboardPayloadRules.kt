package io.github.hoerire.free.logic

/**
 * 剪贴板载荷的文本判定：哪些内容不参与分类，多个条目的文本如何合并成一份。
 *
 * system_server 的剪贴板钩子与 SystemUI 的即时建议监听共用这些判定，两条来路的结论一致。
 */
internal object ClipboardPayloadRules {
    /**
     * 文件 / 图片 / URI 的复制不属于可执行文本，不产生建议。
     *
     * 文件管理器、相册、下载管理器复制文件时 ClipData 里是 `content://` 或 `file://`，
     * `coerceToText` 多数情况下退化成 `/storage/emulated/0/...` 形式的路径，按这些前缀判定。
     */
    fun isFileOrUriPayload(text: String?): Boolean {
        val value = text?.trim().orEmpty()
        if (value.isEmpty()) return true
        return value.startsWith("/") ||
            value.startsWith("content://") ||
            value.startsWith("file://") ||
            value.startsWith("media://") ||
            value.startsWith("storage/")
    }

    /**
     * 各条目的文本合并成参与分类的文本。
     *
     * 多数应用把一次复制的内容放入一个条目，多段选中后批量复制的应用会给出多个条目；
     * 全部条目都要参与分类，只取第一个条目会漏掉其后条目里的链接。
     * 条目按原顺序以换行连接，重复的条目只保留第一个。
     *
     * @param itemCount 剪贴板的条目数。
     * @param partAt 读取指定条目的文本；按条目下标逐个调用，读取失败或没有文本时返回 null。
     */
    fun textOf(itemCount: Int, partAt: (Int) -> String?): String {
        if (itemCount == 0) return ""
        if (itemCount == 1) {
            return partAt(0)
                .orEmpty()
                .trim()
        }
        val parts = ArrayList<String>(itemCount)
        for (index in 0 until itemCount) {
            val part =
                partAt(index)
                    .orEmpty()
                    .trim()
            if (part.isNotEmpty() && !parts.contains(part)) parts.add(part)
        }
        return parts.joinToString("\n")
    }
}
