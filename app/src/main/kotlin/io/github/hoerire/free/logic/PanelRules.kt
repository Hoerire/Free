package io.github.hoerire.free.logic

import io.github.hoerire.free.config.PinnedTarget

/**
 * 「更多」面板的兜底选择策略。
 *
 * 主通道（侧边栏 UI 进程内由模块接管内容窗口）失败时，只稳定落到模块内建的自绘面板：
 * - 不调用系统侧边栏的「功能视图」事务（0x0c/0x0b/0x0d）；它们不是「全部应用」面板，
 *   会和内建自绘面板交替/叠加显示，表现为来回切换；
 * - 一次失败后在短冷却期内继续使用内建面板，避免瞬时失败导致连续触发在原生/自绘间抖动；
 * - 原生面板再次成功显示时立即解除冷却。
 *
 * 只包含纯逻辑，方便在 JVM 单测里覆盖。
 */
internal class MorePanelFallbackPolicy(
    private val cooldownMs: Long = DEFAULT_COOLDOWN_MS,
) {
    private var builtInUntil = 0L

    /** 当前是否应跳过原生通道、直接显示内建自绘面板。 */
    fun preferBuiltIn(now: Long): Boolean = now < builtInUntil

    /** 本次会话最终落到内建自绘面板：开始/续期冷却。 */
    fun onFallbackToBuiltIn(now: Long) {
        if (cooldownMs > 0L) builtInUntil = now + cooldownMs
    }

    /** 原生内容窗口成功显示：立即解除冷却，下一次正常尝试原生。 */
    fun onNativeShown() {
        builtInUntil = 0L
    }

    fun reset() {
        builtInUntil = 0L
    }

    /** 原生能力判定结果：已就绪 / 仍异步解析（等待）/ 已确定不可用（回退）。 */
    enum class TargetState { Ready, Pending, Unavailable }

    /** 同一轮重试耗尽后的去向：从未成功过原生可回退自绘；原生已确认可用则放弃本次显示。 */
    enum class ExhaustedAction { BuiltInFallback, Abandon }

    companion object {
        const val DEFAULT_COOLDOWN_MS: Long = 20_000L

        fun targetState(targetAvailable: Boolean, resolutionPending: Boolean): TargetState =
            when {
                targetAvailable -> TargetState.Ready
                resolutionPending -> TargetState.Pending
                else -> TargetState.Unavailable
            }

        /**
         * 重试耗尽后的选择。
         *
         * 原生成功显示过一次就永久视为可用（直到侧栏/系统指纹变化）：后续即使瞬时失败
         * 也只放弃本次显示，绝不回退自绘面板；从未成功过才允许自绘兜底。
         */
        fun onRetriesExhausted(nativeConfirmed: Boolean): ExhaustedAction =
            if (nativeConfirmed) ExhaustedAction.Abandon else ExhaustedAction.BuiltInFallback

        /** 冷却期内的自绘粘滞只对“从未确认原生可用”的设备生效。 */
        fun canUseStickyBuiltIn(nativeConfirmed: Boolean, cooldownActive: Boolean): Boolean =
            !nativeConfirmed && cooldownActive
    }
}

/**
 * 「更多」面板原生通道已确认可用的持久状态。
 *
 * 一旦原生面板在用户设备上成功显示过一次，后续触发就只走原生通道；冷启动/进程重建
 * 造成的瞬时失败通过有限重试吸收，重试耗尽也不再回退内建自绘面板，避免原生与自绘
 * 来回切换。状态带「设备/系统 + 侧栏应用版本与更新时间」指纹：
 * - 侧栏应用更新或系统 OTA（指纹变化）后旧确认自动作废，重新探测一次；
 * - 从未成功过时仍允许首次兜底自绘面板作为旧版/不可用环境的兼容保障。
 *
 * 持久化读写由调用方注入，方便在 JVM 单测里验证跨实例（近似跨进程/重启）行为。
 */
internal class MorePanelNativeAvailability(
    private val load: () -> String?,
    private val save: (String) -> Unit,
) {
    /** 当前指纹是否已确认原生可用；指纹变化会清掉旧确认并返回 false 以便重新探测。 */
    fun isConfirmed(stamp: String): Boolean {
        val stored = runCatching { load() }.getOrNull().orEmpty()
        if (stored.isEmpty()) return false
        if (stored == stamp) return true
        runCatching { save("") }
        return false
    }

    /** 原生面板成功显示：记录当前指纹。 */
    fun confirm(stamp: String) {
        if (stamp.isEmpty()) return
        runCatching { save(stamp) }
    }

    fun reset() {
        runCatching { save("") }
    }
}

/**
 * 「更多」面板主通道的瞬时失败重试策略。
 *
 * 侧栏 UI 进程冷启动/重启时，第一次握手可能因为连接尚未就绪、进程正在重启或
 * 服务描述符暂不可用而很快失败；此时若立即落回内建自绘面板，下一次触发进程已热、
 * 又会成功，用户就会看到原生面板与自绘面板来回切换。这里在同一次触发内允许
 * 有限次数、带退避与总时限的重试，把这类瞬时失败吸收掉，只有确实不可用才回退
 * （从未成功过原生时）或放弃本次显示（原生已确认可用时不再回退自绘）。
 */
internal class MorePanelRetryPolicy(
    private val maxAttempts: Int = DEFAULT_MAX_ATTEMPTS,
    private val minRemainingMs: Long = DEFAULT_MIN_REMAINING_MS,
) {
    /** [attempt] 从 0 开始计数；返回是否还允许再发起下一次尝试。 */
    fun canRetry(attempt: Int, now: Long, overallDeadline: Long): Boolean {
        if (attempt + 1 >= maxAttempts) return false
        return overallDeadline - now >= minRemainingMs
    }

    /** 第 [attempt] 次失败后的退避时长，给侧栏冷启动留出启动/绑定时间。 */
    fun retryDelayMs(attempt: Int): Long {
        if (attempt <= 0) return 0L
        return RETRY_DELAYS_MS.getOrElse(attempt - 1) { RETRY_DELAYS_MS.last() }
    }

    companion object {
        const val DEFAULT_MAX_ATTEMPTS: Int = 3
        const val DEFAULT_MIN_REMAINING_MS: Long = 400L

        /** 第 1、2、3、4 次重试前的等待，累计不超过准备预算。 */
        val RETRY_DELAYS_MS: LongArray = longArrayOf(120L, 300L, 700L, 1200L)
    }
}

/**
 * 「更多」面板应用条目点击的纯逻辑分流。
 *
 * ColorOS 15（侧边栏 15.5.7）的 EntryBean 用布尔 isCloned 表示分身、没有 mutiUserId；
 * 该版本的宿主点击回调进入 PageRoutUtils.startNormalApp 后会尝试厂商 zoom 入口，失败时
 * 默认回调是空实现，不会退回普通 startActivity，普通应用点了只会收起面板。
 * 因此旧布局下普通应用/快捷方式由模块按 EntryBean 字段显式拉起，工具仍走工具通道，
 * 分身保留宿主点击；现代布局（17）全部保留宿主原生点击。
 */
internal object PanelEntryLaunchPolicy {
    /** 结构判定：旧 EntryBean 有 isCloned、没有 mutiUserId（不按版本号/SDK 判断）。 */
    fun usesLegacyEntryLayout(entryFields: Map<String, String>): Boolean =
        "isCloned" in entryFields && "mutiUserId" !in entryFields

    /** 是否由模块自己显式拉起（不走宿主点击回调）。 */
    fun shouldLaunchSelf(
        legacyLayout: Boolean,
        isTool: Boolean,
        isClone: Boolean,
        hasEntry: Boolean,
    ): Boolean = legacyLayout && !isTool && !isClone && hasEntry
}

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
     * 解析收藏条目 XML，只保留 type 为 null / 0 / 2 且 alias 有效的条目。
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
            specFromAttributes(attrs, body)?.let { out.add(it) }
        }
        return out
    }

    /**
     * 把单个 `<item>` 的属性与文本归一成 [FavoriteItemSpec]。
     *
     * 系统资源里的默认列表（ColorOS 15 的 `coloros_ep_entry_user`）是
     * `<item type="0">screen_shot</item>` / `<item type="2">pkg</item>` 这种
     * 只有 type + 文本的形态；用户 XML 则带 alias/pkg/act/clone 等属性。两种都走这里。
     */
    fun specFromAttributes(attributes: Map<String, String>, rawBody: String): FavoriteItemSpec? {
        val attrs = HashMap<String, String>(attributes.size)
        for ((key, value) in attributes) attrs.putIfAbsent(key.lowercase(), value)
        val rawType = attrs["type"]?.trim()
        val type: Int? =
            when (rawType) {
                null -> null
                "0" -> 0
                "2" -> 2
                else -> return null
            }
        val aliasAttr = attrs["alias"]?.trim().orEmpty()
        val bodyAlias = rawBody.trim()
        val alias =
            when {
                aliasAttr.isNotEmpty() -> aliasAttr
                looksLikeAlias(bodyAlias) -> bodyAlias
                else -> ""
            }
        if (!looksLikeAlias(alias)) return null
        val cloneRaw = firstAttr(attrs, "clone", "isclone")
        val clone =
            cloneRaw != null &&
                (cloneRaw.trim().equals("true", ignoreCase = true) || cloneRaw.trim() == "1")
        val mutiUserId =
            parsePositiveInt(firstAttr(attrs, "muti_user_id", "mutiuserid", "user_id", "userid"))
        return FavoriteItemSpec(
            alias = alias,
            type = type,
            clone = clone,
            mutiUserId = mutiUserId,
            pkg = firstAttr(attrs, "pkg", "package"),
            activity = firstAttr(attrs, "act", "activity"),
        )
    }

    /**
     * 从系统资源 XML 的多个 `<list type="normal|exp|light">` 里选一份默认列表。
     *
     * 优先 normal（标准版主题）；缺失时退回第一个非空列表，避免按版本号判断。
     */
    fun selectDefaultList(lists: Map<String, List<FavoriteItemSpec>>): List<FavoriteItemSpec>? {
        lists["normal"]?.takeIf { it.isNotEmpty() }?.let { return it }
        return lists.values.firstOrNull { it.isNotEmpty() }
    }

    /**
     * 模块自己的固定项（底角手势菜单的置顶列表）映射成收藏条目。
     *
     * 只在系统用户 XML 与默认资源都拿不到收藏时才作为兜底；快捷方式条目不在收藏区支持范围。
     */
    fun fromPinnedTargets(targets: List<PinnedTarget>): List<FavoriteItemSpec> {
        val out = ArrayList<FavoriteItemSpec>(targets.size)
        for (target in targets) {
            when (target) {
                is PinnedTarget.App -> out.add(
                    FavoriteItemSpec(
                        alias = target.packageName + "#" + target.className,
                        type = 2,
                        clone = false,
                        mutiUserId = 0,
                        pkg = target.packageName,
                        activity = target.className,
                    ),
                )
                is PinnedTarget.Sidebar -> {
                    val parsed = parseAlias(target.alias)
                    val pkg = validPart(parsed.pkg)
                    val userId = if (target.userId > 0) target.userId else parsed.userId
                    when (target.kind) {
                        PinnedTarget.Kind.Tool -> out.add(
                            FavoriteItemSpec(
                                alias = target.alias,
                                type = 0,
                                clone = false,
                                mutiUserId = 0,
                                pkg = null,
                                activity = null,
                            ),
                        )
                        PinnedTarget.Kind.AppEntry -> out.add(
                            FavoriteItemSpec(
                                alias = target.alias,
                                type = 2,
                                clone = userId > 0,
                                mutiUserId = userId,
                                pkg = pkg,
                                activity = parsed.activity,
                            ),
                        )
                        PinnedTarget.Kind.CloneApp -> out.add(
                            FavoriteItemSpec(
                                alias = target.alias,
                                type = 2,
                                clone = true,
                                mutiUserId = userId,
                                pkg = pkg,
                                activity = parsed.activity,
                            ),
                        )
                        PinnedTarget.Kind.Shortcut -> Unit
                    }
                }
            }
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

/**
 * 「更多」面板列表的两件纯逻辑：按「面板过滤」名单剔除应用、给「最近」去掉收藏区已有的条目。
 *
 * 这里写成纯函数而不散在 platform/coloros 的分组注入器里，
 * 是因为这里的判定只吃 alias / 包名这类字符串，可以在 JVM 单测里直接验证——
 * 面板本身的反射路径无法单测，可搬出的判定均搬出。
 *
 * **别名（alias）是主键**：面板里同一条目在两个分组里的别名一致，
 * 分身是 `包名#userId`，主应用是 `包名/Activity`，两者天然不同、不会互相误删。
 */
internal object PanelListPolicy {

    /**
     * 该条目是否要隐藏。
     *
     * @param packageName 条目所属包名（不能从 alias 推：主应用的 alias 是组件名）
     * @param hidden 隐藏名单（包名）
     */
    fun isHidden(packageName: String?, hidden: Collection<String>): Boolean =
        packageName != null && hidden.any { it == packageName }

    /**
     * 给「最近」去掉已在收藏区出现的条目。
     *
     * 只按别名比对：收藏区放的是用户自己挑的那几个条目，最近里同一个条目再出现一次
     * 就是重复。**菜单固定项不参与**——那是另一份配置，不该影响面板的「最近」。
     *
     * @param recent 最近分组的条目别名，保持原顺序
     * @param favorite 收藏分组的条目别名
     */
    fun dedupeRecent(recent: List<String>, favorite: Collection<String>): List<String> {
        if (favorite.isEmpty()) return recent
        val taken = favorite.toHashSet()
        return recent.filterNot { alias -> alias.isEmpty() || taken.contains(alias) }
    }
}
