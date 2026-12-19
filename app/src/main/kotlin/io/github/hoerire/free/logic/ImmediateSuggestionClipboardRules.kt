package io.github.hoerire.free.logic

import java.util.Locale

/**
 * 一条剪贴板分类结果里参与判定的部分。
 *
 * @param kind 类目编号，取值与剪贴板分类器的类目常量一致。
 * @param value 规整后的载荷文本。
 */
internal data class ImmediateSuggestionClipItem(val kind: Int, val value: String)

/**
 * 「复制内容」建议的纯判定：整批签名、建议编号、正文与标题的取值、链接打开目标的优先级。
 *
 * 类目的稳定标签由分类器提供，经 [kindTag] 传入；本对象不读取剪贴板，也不查询应用。
 */
internal object ImmediateSuggestionClipboardRules {
    /**
     * 一批剪贴板结果的去重签名：值非空的结果按「类目=文本」以分号连接。
     *
     * system_server 广播与本进程监听拿到的是同一份文本、同一个分类器，整批签名一定一致；
     * 只看第一条会把「一次复制多条链接」判错。
     */
    fun signatureOf(items: List<ImmediateSuggestionClipItem>): String =
        items.asSequence()
            .filter { it.value.isNotEmpty() }
            .joinToString(separator = SIGNATURE_SEPARATOR) { it.kind.toString() + "=" + it.value }

    /**
     * 每条结果的建议 id。
     *
     * 同一个类目在一批里出现多次时（多个链接）按出现顺序编号，各占一个队列位，
     * 不会在气泡队列中相互覆盖；只出现一次的类目不加编号。
     *
     * @param kindTag 类目的稳定标签。
     */
    fun suggestionIds(
        items: List<ImmediateSuggestionClipItem>,
        kindTag: (Int) -> String,
    ): List<String> {
        val totals = HashMap<Int, Int>()
        for (item in items) totals[item.kind] = (totals[item.kind] ?: 0) + 1
        val seen = HashMap<Int, Int>()
        return items.map { item ->
            val number = (seen[item.kind] ?: 0) + 1
            seen[item.kind] = number
            val base = ImmediateSuggestionTypes.CLIPBOARD + ":" + kindTag(item.kind)
            if ((totals[item.kind] ?: 1) > 1) base + ":" + number else base
        }
    }

    /** 搜索类目的气泡正文：超过 [SEARCH_BODY_MAX_CHARS] 个字符时截断并加省略号。 */
    fun searchBody(query: String): String =
        if (query.length <= SEARCH_BODY_MAX_CHARS) {
            query
        } else {
            query.substring(0, SEARCH_BODY_MAX_CHARS) + SEARCH_BODY_ELLIPSIS
        }

    /**
     * 链接类目的气泡正文：优先用原始复制文本，其次域名，最后用链接本身。
     *
     * 正文要带上路径：一次复制多条同域链接时只有路径能把它们区分开，仅写域名会生成多条相同建议。
     *
     * @param display 原始复制文本（已截短）。
     * @param hostName 链接的域名。
     * @param value 链接本身。
     */
    fun linkBody(display: String, hostName: String?, value: String): String =
        display.takeIf { it.isNotEmpty() }
            ?: hostName?.takeIf { it.isNotEmpty() }
            ?: value

    /** 用指定应用打开的气泡标题。 */
    fun openAppTitle(label: CharSequence): String =
        OPEN_TITLE_PREFIX + label + OPEN_TITLE_SUFFIX

    /**
     * 认不出具体应用时链接的气泡标题：有浏览器就写明用哪个浏览器打开，没有则按类目给出通用标题。
     *
     * @param shopping 是否为购物链接。
     * @param browserLabel 浏览器的应用名；返回 null 表示没有可指名的浏览器。
     */
    fun browserFallbackTitle(shopping: Boolean, browserLabel: () -> CharSequence?): String =
        browserLabel()?.let { openAppTitle(it) }
            ?: if (shopping) SHOPPING_LINK_TITLE else LINK_TITLE

    /**
     * 网页分享域名对应的应用注册域名（`applink.<host>`）。
     * 国内分享短链多是网页域名，应用只在自己的 applink 域名上注册了入口。
     * 没有域名或已经带前缀时返回 null。
     */
    fun appLinkHost(host: String?): String? {
        if (host == null || host.startsWith(APP_LINK_PREFIX)) return null
        return APP_LINK_PREFIX + host
    }

    /**
     * 包名是否为浏览器：按包名判断。
     *
     * 包名判断只是「浏览器」分类查询的补充，不能代替分类查询：国内浏览器（Via、夸克、UC 等）的
     * 包名不一定带 browser 字样，只按包名判断会漏掉它们。
     */
    fun isBrowserPackageName(packageName: String): Boolean {
        val normalized = packageName.lowercase(Locale.ROOT)
        return normalized.contains("browser") || normalized.contains("chrome") ||
            normalized.contains("edge") || normalized.contains("firefox") ||
            normalized.contains("opera") || normalized.contains("quark") ||
            normalized == "mark.via" || normalized.contains("ucmobile") ||
            normalized.contains("sogou") || normalized.contains("baidu.searchbox") ||
            normalized.contains("qihoo") || normalized.contains("vivo.browser") ||
            normalized.contains("mi.globalbrowser") || normalized.contains("miui.browser")
    }

    /**
     * 一条链接优先由哪个目标打开：三层依次判断，前一层没有结果才轮到后一层。
     *
     * 1. 归属应用能处理原链接；
     * 2. 归属应用能处理改写成 applink 域名后的链接；
     * 3. 系统列出的第一个非浏览器应用。
     *
     * 归属应用未安装时跳过前两层。三层都没有结果时返回 null，由调用方退回浏览器。
     *
     * @param appPackage 分类器给出的归属应用包名，可能为空。
     * @param isInstalled 应用是否已安装。
     * @param resolveInApp 在归属应用内解析原链接。
     * @param resolveAppLinkInApp 在归属应用内解析改写成 applink 域名后的链接。
     * @param firstNonBrowser 系统列出的第一个非浏览器应用。
     */
    fun <T> linkTarget(
        appPackage: String?,
        isInstalled: (String) -> Boolean,
        resolveInApp: (String) -> T?,
        resolveAppLinkInApp: (String) -> T?,
        firstNonBrowser: () -> T?,
    ): T? {
        if (appPackage != null && isInstalled(appPackage)) {
            resolveInApp(appPackage)?.let { return it }
            resolveAppLinkInApp(appPackage)?.let { return it }
        }
        return firstNonBrowser()
    }

    private const val SIGNATURE_SEPARATOR = ";"

    /** 搜索类目气泡正文的最大长度（字符数）。 */
    private const val SEARCH_BODY_MAX_CHARS = 40

    /** 搜索类目正文截断后的省略号。 */
    private const val SEARCH_BODY_ELLIPSIS = "…"

    private const val OPEN_TITLE_PREFIX = "用"
    private const val OPEN_TITLE_SUFFIX = "打开"
    private const val SHOPPING_LINK_TITLE = "打开购物链接"
    private const val LINK_TITLE = "打开链接"
    private const val APP_LINK_PREFIX = "applink."
}
