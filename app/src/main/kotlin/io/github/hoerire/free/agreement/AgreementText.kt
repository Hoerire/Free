package io.github.hoerire.free.agreement

/** 协议正文的一个排版块。 */
internal data class AgreementBlock(
    /** true 表示章节标题（原始文本中以 `## ` 开头）。 */
    val heading: Boolean,
    val text: String,
)

/**
 * 把随 APK 分发的纯文本协议解析成可逐块排版的段落。
 *
 * 段落之间用空行分隔；以 `## ` 开头的一段视为章节标题，其余按正文排版。
 * 把长文本拆成多块交给 Compose，既方便区分标题层级，也避免整篇协议成为单个超高文本节点。
 */
internal object AgreementText {
    private val BLANK_LINE = Regex("\\n\\s*\\n")

    fun parse(raw: String): List<AgreementBlock> =
        raw.replace("\r\n", "\n")
            .replace('\r', '\n')
            .split(BLANK_LINE)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map { block ->
                if (block.startsWith("## ")) {
                    AgreementBlock(heading = true, text = block.removePrefix("## ").trim())
                } else {
                    AgreementBlock(heading = false, text = block)
                }
            }
}
