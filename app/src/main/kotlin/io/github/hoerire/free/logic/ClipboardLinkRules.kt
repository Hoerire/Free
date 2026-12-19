package io.github.hoerire.free.logic

import java.util.Locale

/**
 * 链接判定：从剪贴板文本里取出 http(s) 链接或 app 深链，并给出气泡正文与域名。
 *
 * 分享文案会把链接裹在推广语里，因此按子串查找链接而不是要求整行匹配；
 * 整段文本只在没有任何 http(s) 链接时才当作 app 深链，先后顺序见 [ClipboardClassifyRules]。
 */
internal object ClipboardLinkRules {
    /** 链接建议正文（去掉 scheme 后）的最大长度：同域的不同分享链接靠路径区分，正文保留域名与路径，超过这个长度则截断，避免撑破气泡。 */
    private const val LINK_DISPLAY_MAX = 64

    private val HTTP_URL = Regex("(?i)https?://[^\\s<>\"'，。；、）】》〉」』]+")
    private val URL_TRAILING = Regex("[.,;:!?)\\]}>]+$")
    private val BARE_HOST = Regex(
        "(?i)^(?:[a-z0-9-]+\\.)+[a-z]{2,}(?::\\d{1,5})?(?:[/?#]\\S*)?$",
    )
    private val DEEP_LINK = Regex("^([a-zA-Z][a-zA-Z0-9+.-]*)://(\\S{3,})$")

    /** 去掉文本中全部 http(s) 链接后的文本：分享卡片里的地址与电话要在这份文本上扫描。 */
    fun stripUrls(text: String): String = HTTP_URL.replace(text, " ")

    /** 文本里的第一个 http(s) URL；分享文案会把链接裹在推广语里，因此按子串查找。 */
    fun firstUrl(text: String?): String? {
        if (text == null) return null
        val value = ClipboardTextRules.javaTrim(text)
        val found = HTTP_URL.find(value)
        if (found != null) return stripTrailingUrlPunctuation(found.value)
        if (BARE_HOST.matches(value)) {
            return "https://" + stripTrailingUrlPunctuation(value)
        }
        return null
    }

    /**
     * 文本里的每一条 http(s) 链接，按出现顺序、去掉重复。
     *
     * 复制聊天记录、收藏夹或分享合集时一次会有多条链接，每条各自成为一条建议，因此全部返回；
     * 没有链接时返回空列表（再由 [deepLink] 判断是不是 app 深链）。
     */
    fun allUrls(text: String): List<String> {
        val value = ClipboardTextRules.javaTrim(text)
        val found = mutableListOf<String>()
        for (match in HTTP_URL.findAll(value)) {
            val url = stripTrailingUrlPunctuation(match.value)
            if (url.isNotEmpty() && !found.contains(url)) found.add(url)
            if (found.size >= ClipboardKinds.MAX_RESULTS) break
        }
        if (found.isEmpty() && BARE_HOST.matches(value)) {
            found.add("https://" + stripTrailingUrlPunctuation(value))
        }
        return found
    }

    /**
     * 链接建议的气泡正文：去掉 scheme、保留域名与路径，过长截断。
     *
     * 多条链接同域时（三个微博分享链接）只有路径能区分它们，
     * 所以正文不能只写域名。
     */
    fun linkDisplay(url: String): String {
        var value = url
        val scheme = value.indexOf("://")
        if (scheme >= 0) value = value.substring(scheme + 3)
        return if (value.length <= LINK_DISPLAY_MAX) {
            value
        } else {
            value.substring(0, LINK_DISPLAY_MAX - 1) + "…"
        }
    }

    /** app 深链：整段文本是 `scheme://...` 形式且 scheme 不是 http / https，例如 `taobao://item/123`；不是时返回 null。 */
    fun deepLink(text: String?): String? {
        if (text == null) return null
        val value = ClipboardTextRules.javaTrim(text)
        val match = DEEP_LINK.matchEntire(value) ?: return null
        val scheme = match.groupValues[1].lowercase(Locale.ROOT)
        if (scheme == "http" || scheme == "https") return null
        return value
    }

    /** URL 的域名：转小写并去掉 scheme、端口、路径与查询串；为空时返回 null。 */
    fun hostOf(url: String?): String? {
        if (url == null) return null
        var value = ClipboardTextRules.javaTrim(url)
        val scheme = value.indexOf("://")
        if (scheme >= 0) value = value.substring(scheme + 3)
        val slash = value.indexOf('/')
        if (slash >= 0) value = value.substring(0, slash)
        val query = value.indexOf('?')
        if (query >= 0) value = value.substring(0, query)
        val fragment = value.indexOf('#')
        if (fragment >= 0) value = value.substring(0, fragment)
        val at = value.indexOf('@')
        if (at >= 0) value = value.substring(at + 1)
        val port = value.indexOf(':')
        if (port >= 0) value = value.substring(0, port)
        value = value.lowercase(Locale.ROOT)
        return if (value.isEmpty()) null else value
    }

    private fun stripTrailingUrlPunctuation(url: String): String {
        var value = URL_TRAILING.replace(url, "")
        while (value.endsWith(")") && count(value, '(') < count(value, ')')) {
            value = value.substring(0, value.length - 1)
        }
        return value
    }

    private fun count(value: String, target: Char): Int {
        var total = 0
        for (element in value) {
            if (element == target) total++
        }
        return total
    }
}
