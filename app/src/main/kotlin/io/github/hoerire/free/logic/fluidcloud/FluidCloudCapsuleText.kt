package io.github.hoerire.free.logic.fluidcloud

// 流体云胶囊的文字：把通知的标题（发送者）与正文整理成原生胶囊「左组 / 右组」使用的两段文字。

/**
 * 流体云胶囊的文字整理（纯规则，不依赖 Android）。
 *
 * ColorOS 17 的原生胶囊把通知做成「左组 = 图标、右组 = 标题」，右组文字只取 android.title，
 * 正文（android.text）从不显示。这里把一条通知整理成两段：
 * - [CapsuleText.body]：右组文字，写入副本的 android.shortCriticalText（原生胶囊优先显示它）；
 * - [CapsuleText.sender]：紧跟在图标后面显示的发送者，由布局钩子写进左组自带的标题位；
 *   没有合适的发送者时为 null，此时右组显示的就是全部文字。
 *
 * 不截断、不加省略号：放不下的文字由模块自己的文字滚动钩子向左滚动。MessagingStyle 通知在本机 framework 上
 * 固定是「android.title = 发送者（群聊时为『群名: 发送者』）、android.text = 最新一条消息」，
 * 与这里的规则一致，不需要单独处理。
 */
internal object FluidCloudCapsuleText {
    /**
     * 一条通知对应的胶囊文字。
     *
     * @property sender 图标后面显示的发送者；为 null 表示这一条不需要左组文字。
     * @property body 右组显示的文字。
     */
    data class CapsuleText(val sender: String?, val body: String) {
        /** 发送者与正文合为一行的写法：左组放不下发送者时，两段都显示在右组。 */
        val joined: String
            get() = if (sender == null) body else sender + separatorFor(sender) + body
    }

    /**
     * 整理一条通知的标题与正文。
     *
     * - 只有一项时它就是全部文字，不设发送者；
     * - 两项相同，或正文已经以「标题 + 分隔符」开头时，只保留正文里的消息，标题仍是发送者
     *   （"陈晨: 888" → 发送者「陈晨」、正文「888」），与滚动通知的整理结果一致；
     * - 其余情况标题作为发送者、正文作为右组文字。
     *
     * 换行与连续空白折叠成一个空格（胶囊只有一行）。两项都为空时返回 null。
     */
    fun compose(title: CharSequence?, text: CharSequence?): CapsuleText? {
        // 未读条数（"[6条]陈晨: 888"）只是数量而不是内容，两种状态栏显示方式都不展示它。
        val cleanTitle = singleLine(title)?.let(::stripCount)
        val cleanText = singleLine(text)?.let(::stripCount)
        return when {
            cleanTitle == null && cleanText == null -> null
            cleanTitle == null -> CapsuleText(sender = null, body = cleanText.orEmpty())
            cleanText == null -> CapsuleText(sender = null, body = cleanTitle)
            cleanText == cleanTitle -> CapsuleText(sender = null, body = cleanText)
            else -> {
                // 正文以「发送者 + 冒号」开头时只取冒号后面的消息，发送者仍由标题提供。
                val message = messageAfterSender(cleanText, cleanTitle)
                CapsuleText(sender = cleanTitle, body = message ?: cleanText)
            }
        }
    }

    /**
     * 正文以「[sender] + 冒号」开头时，返回冒号后面的消息；不是这种形状时返回 null。
     *
     * 只认冒号（半角或全角）作为发送者与消息的分隔符；冒号后没有内容时也返回 null，保留整段正文。
     */
    private fun messageAfterSender(text: String, sender: String): String? {
        if (sender.isEmpty() || !text.startsWith(sender)) return null
        val index = sender.length
        if (index >= text.length || text[index] !in ":：") return null
        return text.substring(index + 1).trim().takeIf { it.isNotEmpty() }
    }

    /** 发送者与正文之间的分隔符：一律用半角冒号加空格，与滚动通知同一写法。 */
    private fun separatorFor(sender: String): String = ": "

    /** 折叠换行与连续空白，去掉首尾空白；没有内容时返回 null。 */
    private fun singleLine(text: CharSequence?): String? =
        text?.toString()
            ?.let { BLANKS.replace(it, " ") }
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

    /** 去掉文字里的未读条数标记（[5条] / (5条) / （5条）），并折叠因此多出来的空白。 */
    fun stripCount(text: String): String = COUNT.replace(text, " ").replace(BLANKS, " ").trim()

    /** 未读条数标记，可以出现在开头、末尾或名字后面。 */
    private val COUNT = Regex("[\\[(（]\\s*\\d+\\s*条\\s*[\\])）]")

    /** 换行、制表与各种空白字符（含不换行空格、行/段分隔符）。 */
    private val BLANKS = Regex("[\\s\\u0085\\u2028\\u2029\\u00A0]+")
}
