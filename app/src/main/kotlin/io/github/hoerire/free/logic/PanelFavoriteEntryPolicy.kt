package io.github.hoerire.free.logic

/**
 * 「更多」面板收藏区条目的纯逻辑：解析系统 `coloros_ep_entry_user.xml` 里的收藏条目属性，
 * 并把 alias / clone / muti_user_id 归一成可构造面板条目的目标。
 *
 * 系统原生分身条目的 alias 是 `包名#Activity#userId`（三段），而侧边栏设置里可能存在
 * `包名#userId` 这样的旧别名；收藏副本的 XML 条目还额外带 clone / muti_user_id / pkg / act。
 * 这里只做字符串与属性判定，不依赖 Android，方便在 JVM 单测里覆盖。
 */
internal data class FavoriteItemSpec(
    val alias: String,
    val type: Int?,
    val clone: Boolean,
    val mutiUserId: Int,
    val pkg: String?,
    val activity: String?,
)

internal data class ParsedAlias(
    val pkg: String,
    val activity: String?,
    val userId: Int,
    val hasSeparator: Boolean,
)

internal data class FavoriteTarget(
    val alias: String,
    val isTool: Boolean,
    val pkg: String?,
    val activity: String?,
    val userId: Int,
    val requestedClone: Boolean,
)

internal object PanelFavoriteEntryPolicy {

    private val ITEM_TAG = Regex("<item\\b([^>]*)>", RegexOption.IGNORE_CASE)
    private val ATTR = Regex("([A-Za-z_][A-Za-z0-9_.:-]*)\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)')")

    /**
     * 解析收藏条目 XML，只保留旧逻辑认可的 type（null / 0 / 2）且 alias 有效的条目。
     * 支持属性乱序、单双引号、属性等号两侧空白、自闭合标签；alias 缺失或为空时
     * 用 <item> 文本 trim 兜底（仅当文本看起来像 alias）。
     */
    fun parseUserXml(text: String): List<FavoriteItemSpec> {
        val out = ArrayList<FavoriteItemSpec>()
        for (match in ITEM_TAG.findAll(text)) {
            val rawAttrs = match.groupValues[1]
            val selfClosing = rawAttrs.trimEnd().endsWith("/")
            val attrsText = if (selfClosing) rawAttrs.trimEnd().dropLast(1) else rawAttrs
            val body =
                if (selfClosing) {
                    ""
                } else {
                    val start = match.range.last + 1
                    val close = text.indexOf("</item>", start)
                    if (close >= 0) decodeXml(text.substring(start, close)) else ""
                }
            val attrs = HashMap<String, String>()
            for (m in ATTR.findAll(attrsText)) {
                val name = m.groupValues[1].lowercase()
                val value = decodeXml(m.groupValues[2].ifEmpty { m.groupValues[3] })
                attrs.putIfAbsent(name, value)
            }
            val rawType = attrs["type"]?.trim()
            val type: Int? =
                when (rawType) {
                    null -> null
                    "0" -> 0
                    "2" -> 2
                    else -> continue
                }
            val aliasAttr = attrs["alias"]?.trim().orEmpty()
            val bodyAlias = body.trim()
            val alias =
                when {
                    aliasAttr.isNotEmpty() -> aliasAttr
                    looksLikeAlias(bodyAlias) -> bodyAlias
                    else -> ""
                }
            if (!looksLikeAlias(alias)) continue
            val cloneRaw = firstAttr(attrs, "clone", "isclone")
            val clone =
                cloneRaw != null &&
                    (cloneRaw.trim().equals("true", ignoreCase = true) || cloneRaw.trim() == "1")
            val mutiUserId =
                parsePositiveInt(firstAttr(attrs, "muti_user_id", "mutiuserid", "user_id", "userid"))
            out.add(
                FavoriteItemSpec(
                    alias = alias,
                    type = type,
                    clone = clone,
                    mutiUserId = mutiUserId,
                    pkg = firstAttr(attrs, "pkg", "package"),
                    activity = firstAttr(attrs, "act", "activity"),
                ),
            )
        }
        return out
    }

    /**
     * 解析面板 alias：
     * - 无 `#`：工具，pkg 即 alias；
     * - `pkg#x`：x 为纯数字 > 0 时是 userId，否则是 activity；
     * - `pkg#a#b`：a 是 userId 时语义为 `pkg#userId#activity`；
     *   b 是 userId 时是原生的 `pkg#activity#userId`；否则 activity=a；
     * - 超过三段时尽量按前两段 / 末段的数字安全解析，不抛异常。
     */
    fun parseAlias(alias: String): ParsedAlias {
        if (!alias.contains('#')) return ParsedAlias(alias, null, 0, false)
        val parts = alias.split('#')
        val pkg = parts.firstOrNull().orEmpty()
        if (parts.size == 2) {
            val x = parts[1]
            val uid = positiveUserId(x)
            return if (uid > 0) {
                ParsedAlias(pkg, null, uid, true)
            } else {
                ParsedAlias(pkg, x.takeIf { it.isNotEmpty() }, 0, true)
            }
        }
        if (parts.size == 3) {
            val a = parts[1]
            val b = parts[2]
            val aUid = positiveUserId(a)
            if (aUid > 0) {
                return ParsedAlias(pkg, b.takeIf { it.isNotEmpty() }, aUid, true)
            }
            val bUid = positiveUserId(b)
            if (bUid > 0) {
                return ParsedAlias(pkg, a.takeIf { it.isNotEmpty() }, bUid, true)
            }
            return ParsedAlias(pkg, a.takeIf { it.isNotEmpty() }, 0, true)
        }
        val a = parts[1]
        val aUid = positiveUserId(a)
        if (aUid > 0) {
            val activity = parts.subList(2, parts.size).joinToString("#").takeIf { it.isNotEmpty() }
            return ParsedAlias(pkg, activity, aUid, true)
        }
        val last = parts.last()
        val lastUid = positiveUserId(last)
        if (lastUid > 0) {
            val activity = parts.subList(1, parts.size - 1).joinToString("#").takeIf { it.isNotEmpty() }
            return ParsedAlias(pkg, activity, lastUid, true)
        }
        return ParsedAlias(pkg, a.takeIf { it.isNotEmpty() }, 0, true)
    }

    /**
     * 把 XML 条目解析成可直接构造的目标。
     * 属性优先于 alias 推断，但 userId 取 spec.mutiUserId（>0）或 alias 解析值。
     */
    fun resolve(spec: FavoriteItemSpec): FavoriteTarget? {
        val parsed = parseAlias(spec.alias)
        val specPkg = validPart(spec.pkg)
        val parsedPkg = validPart(parsed.pkg)
        if (spec.type == 0 || (spec.type == null && !parsed.hasSeparator)) {
            return FavoriteTarget(
                alias = spec.alias,
                isTool = true,
                pkg = specPkg ?: parsedPkg,
                activity = parsed.activity,
                userId = 0,
                requestedClone = false,
            )
        }
        val pkg = specPkg ?: parsedPkg ?: return null
        val userId = if (spec.mutiUserId > 0) spec.mutiUserId else parsed.userId
        var activity = validPart(spec.activity) ?: parsed.activity
        // 防御：纯数字的 userId 绝不能被当成 activity。
        if (activity != null && userId > 0 && activity == userId.toString() && activity.all { it.isDigit() }) {
            activity = null
        }
        val requestedClone = spec.clone || userId > 0
        return FavoriteTarget(
            alias = spec.alias,
            isTool = false,
            pkg = pkg,
            activity = activity,
            userId = userId,
            requestedClone = requestedClone,
        )
    }

    /** 系统原生分身 alias 是 `pkg#activity#userId`；缺 activity 时退回占位 `pkg#userId`。 */
    fun canonicalAlias(pkg: String, activity: String?, userId: Int): String {
        if (userId > 0) {
            return if (!activity.isNullOrEmpty()) "$pkg#$activity#$userId" else "$pkg#$userId"
        }
        return if (activity.isNullOrEmpty()) pkg else "$pkg#$activity"
    }

    private fun firstAttr(attrs: Map<String, String>, vararg names: String): String? {
        for (name in names) {
            attrs[name]?.let { return it }
        }
        return null
    }

    private fun validPart(value: String?): String? {
        if (value == null) return null
        val trimmed = value.trim()
        return trimmed.takeIf { it.isNotEmpty() && it != "null" }
    }

    private fun parsePositiveInt(raw: String?): Int {
        if (raw == null) return 0
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || !trimmed.all { it.isDigit() }) return 0
        val value = trimmed.toIntOrNull() ?: return 0
        return if (value > 0) value else 0
    }

    private fun positiveUserId(part: String): Int {
        if (part.isEmpty() || !part.all { it.isDigit() }) return 0
        val value = part.toIntOrNull() ?: return 0
        return if (value > 0) value else 0
    }

    private fun looksLikeAlias(value: String): Boolean {
        if (value.isEmpty() || value.length > 512) return false
        if (value.startsWith("#")) return false
        return value.none { it.isWhitespace() || it == '<' || it == '>' || it == '"' || it == '\'' }
    }

    private fun decodeXml(value: String): String {
        if (!value.contains('&')) return value
        var out = value
        val numeric = Regex("&#([xX]?[0-9A-Fa-f]+);")
        out = numeric.replace(out) { m ->
            val raw = m.groupValues[1]
            val code =
                if (raw.startsWith("x") || raw.startsWith("X")) {
                    raw.substring(1).toIntOrNull(16)
                } else {
                    raw.toIntOrNull()
                }
            if (code != null && code > 0) String(Character.toChars(code)) else m.value
        }
        return out
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&amp;", "&")
    }
}
