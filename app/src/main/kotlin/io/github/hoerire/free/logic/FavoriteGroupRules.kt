package io.github.hoerire.free.logic


/**
 * 侧边栏 APK 默认收藏资源 coloros_ep_entry_user 的列表收集器。
 *
 * 资源由若干 list 组成，每个 list 含若干带 type 属性与文本的 item。本类只接收解析器事件并归一成条目规格，
 * 不依赖 Android；采用哪一份 list 由 [PanelFavoriteEntryPolicy.selectDefaultList] 决定。
 */
internal class FavoriteGroupDefaultListCollector {
    private val lists = LinkedHashMap<String, ArrayList<FavoriteItemSpec>>()
    private var listType: String? = null
    private var attrs: HashMap<String, String>? = null
    private var body = StringBuilder()

    /** 进入一个 list：其内条目归入该类型；未写 type 时归入空串键。 */
    fun onListStart(type: String) {
        listType = type
    }

    /** 进入一个 item：属性名统一转小写，与条目规格的属性取值方式一致。 */
    fun onItemStart(attributes: HashMap<String, String>) {
        attrs = attributes
        body = StringBuilder()
    }

    /** 只有位于 item 内的文本才作为条目正文。 */
    fun onText(text: String) {
        if (attrs != null) body.append(text)
    }

    /** 结束一个 item：属性与正文归一成条目规格，归入当前的 list。 */
    fun onItemEnd() {
        val map = attrs
        if (map != null) {
            val spec = PanelFavoriteEntryPolicy.specFromAttributes(map, body.toString())
            if (spec != null) {
                lists.getOrPut(listType ?: "") { ArrayList() }.add(spec)
            }
        }
        attrs = null
        body = StringBuilder()
    }

    fun onListEnd() {
        listType = null
    }

    /** 各 list 的类型键，按出现顺序。 */
    fun keys(): Set<String> = lists.keys

    /** 各 list 的类型键与条目数，用于日志。 */
    fun sizes(): Map<String, Int> = lists.mapValues { it.value.size }

    /** 采用的默认列表；所有 list 都为空时为 null。 */
    fun result(): List<FavoriteItemSpec>? = PanelFavoriteEntryPolicy.selectDefaultList(lists)
}

/**
 * 一个收藏顺序来源：条目规格、写入日志的来源名、是否要求工具条目完整。
 *
 * [strictToolCheck] 为 true 表示该来源是权威顺序：工具代理尚未初始化时造不出工具条目，
 * 不完整的结果不采用，否则收藏条目缺失且无标签；兜底来源按可用条目降级。
 */
internal data class FavoriteOrder(
    val specs: List<FavoriteItemSpec>,
    val source: String,
    val strictToolCheck: Boolean,
)

/** 一个收藏顺序来源构造条目后的结论。 */
internal enum class FavoriteBuildVerdict {
    /** 缺少工具条目且该来源要求完整：整次构造作废，不换下一个来源。 */
    REJECT,

    /** 一条都没有构造出来：换下一个来源。 */
    EMPTY,

    /** 有可用条目：采用该来源。 */
    ACCEPT,
}

internal object FavoriteGroupFavoriteOrder {

    /**
     * 按优先级排列的收藏顺序来源，三个来源各读取一次、顺序固定：
     * 1. 用户 XML（系统侧边栏编辑过收藏后写出的权威顺序）；
     * 2. 系统资源里的默认用户列表（ColorOS 15 未写过 XML 时，系统自身也回退到这份列表）；
     * 3. 模块自己的置顶项（系统资源也拿不到时的兜底）。
     */
    fun candidates(
        userXml: () -> List<FavoriteItemSpec>?,
        defaultResource: () -> List<FavoriteItemSpec>?,
        modulePinned: () -> List<FavoriteItemSpec>?,
    ): List<FavoriteOrder> {
        val out = ArrayList<FavoriteOrder>(3)
        userXml()?.let { out.add(FavoriteOrder(it, "userXml", strictToolCheck = true)) }
        defaultResource()?.let { out.add(FavoriteOrder(it, "defaultResource", strictToolCheck = false)) }
        modulePinned()?.let { out.add(FavoriteOrder(it, "modulePinned", strictToolCheck = false)) }
        return out
    }

    /**
     * 一个来源构造条目后的结论。
     *
     * 结论为 [FavoriteBuildVerdict.REJECT] 时整次构造作废，不换下一个来源：
     * 进程刚起时工具代理与工具助手尚未初始化，造不出工具类条目（只剩应用类），
     * 权威来源的结果不完整时不采用，否则收藏条目缺失且无标签。
     */
    fun verdict(missingTools: Int, builtCount: Int, strictToolCheck: Boolean): FavoriteBuildVerdict = when {
        missingTools > 0 && strictToolCheck -> FavoriteBuildVerdict.REJECT
        builtCount > 0 -> FavoriteBuildVerdict.ACCEPT
        else -> FavoriteBuildVerdict.EMPTY
    }
}

/**
 * 「更多」面板「最近」分组的一条引用：主用户或分身里的一个应用。
 *
 * 键必须是 包名#userId：分身与主应用包名相同，只按包名合并会让分身被主应用吞掉。
 */
internal data class RecentRef(
    val packageName: String,
    val userId: Int,
    val activity: String?,
) {
    val key: String get() = "$packageName#$userId"
}

/**
 * 「最近」引用的解析与合并。
 *
 * 引用有两路来源：system_server 推送的最近任务与 UsageStats 统计。ColorOS 不把游戏写进 UsageStats，
 * 分身也只有推送带得上 userId，所以推送排在前面，统计只补充推送里没有的键。
 */
internal object FavoriteGroupRecentRefs {

    /** 侧边栏宿主与系统框架自身的引用：不是可打开的应用，不进入「最近」。 */
    private const val SIDEBAR_HOST_KEY = "com.coloros.smartsidebar#0"
    private const val FRAMEWORK_KEY = "android#0"

    /**
     * 解析 system_server 推来的条目，三种形态：
     * 包名（主用户）、包名#userId（分身，activity 在构造条目时解析）、包名#userId#activity（分身，activity 由推送方给出）。
     * userId 不是正整数时按主用户处理。
     */
    fun parse(raw: String): RecentRef? {
        val parts = raw.split('#')
        val pkg = parts.firstOrNull()?.takeIf { it.isNotEmpty() } ?: return null
        if (parts.size >= 2) {
            val userId = parts[1].toIntOrNull()
            if (userId != null && userId > 0) {
                return RecentRef(pkg, userId, parts.getOrNull(2)?.takeIf { it.isNotEmpty() })
            }
        }
        return RecentRef(pkg, 0, null)
    }

    /**
     * 合并两路来源并按键去重，先出现的优先；随后剔除宿主自身与系统框架的引用。
     */
    fun merge(pushed: List<String>, usage: List<RecentRef>): List<RecentRef> {
        val ordered = LinkedHashMap<String, RecentRef>()
        pushed.forEach { raw ->
            parse(raw)?.let { ordered.putIfAbsent(it.key, it) }
        }
        usage.forEach { ref ->
            ordered.putIfAbsent(ref.key, ref)
        }
        ordered.remove(SIDEBAR_HOST_KEY)
        ordered.remove(FRAMEWORK_KEY)
        return ordered.values.toList()
    }
}

/** 落盘的一行描述：分组标题，或带所属分组的条目别名。 */
internal sealed class FavoriteRowLine {
    /** 分组标题：显示文本，以及落盘时条目的 viewType 枚举名（未记录为空串）。 */
    data class Title(val text: String, val viewType: String) : FavoriteRowLine()

    /**
     * 条目别名。[favorite] 为 true 表示属于收藏段：收藏段缺任何一条都会让面板缺图标，
     * 因此还原时构造失败即整份作废；最近段对应的应用可能已卸载，允许个别缺失。
     */
    data class Entry(val alias: String, val favorite: Boolean) : FavoriteRowLine()
}

/** 落盘行结果的解码结论：已过期（带过期时长）或有效（带逐行描述）。 */
internal sealed class FavoriteRowsDecode {
    data class Expired(val ageMs: Long) : FavoriteRowsDecode()
    data class Valid(val lines: List<FavoriteRowLine>) : FavoriteRowsDecode()
}

/**
 * 行结果的落盘格式：首行文件头，次行保存时间（毫秒），其余每行一条描述。
 *
 * 标题行记为 T、文本、viewType 枚举名三段；条目行记为 F 或 R 与 alias 两段，各段以制表符分隔。
 * 收藏段与最近段按标题文本切段：只有文本含「最近」的标题之后才是最近段，收藏段缺失时也不会记错分段。
 */
internal object FavoriteGroupRowCache {
    const val HEADER = "free-panel-rows-v1"

    /** 落盘结果的最长可用期（毫秒）：超过后不再拿它上屏，由后台重算覆盖。 */
    const val TTL_MS = 7L * 24 * 60 * 60 * 1000

    /** 还原结果的最少行数：少于该值说明缓存不完整，不采用。 */
    const val MIN_ROWS = 3

    /** 完整的落盘内容。 */
    fun fileContent(savedAt: Long, body: String): String = HEADER + "\n" + savedAt + "\n" + body

    /**
     * 解码落盘内容。文件头不符、行数不足或保存时间无法解析时返回 null；
     * 保存时间超出 [TTL_MS] 返回 [FavoriteRowsDecode.Expired]；无法识别的行跳过。
     */
    fun decode(lines: List<String>, now: Long): FavoriteRowsDecode? {
        if (lines.size < 3 || lines[0] != HEADER) return null
        val savedAt = lines[1].toLongOrNull() ?: return null
        val ageMs = now - savedAt
        if (ageMs > TTL_MS) return FavoriteRowsDecode.Expired(ageMs)
        val out = ArrayList<FavoriteRowLine>(lines.size - 2)
        for (index in 2 until lines.size) {
            val line = lines[index]
            val separator = line.indexOf('\t')
            if (separator <= 0) continue
            val value = line.substring(separator + 1)
            when (line.substring(0, separator)) {
                "T" -> {
                    val parts = value.split('\t')
                    val viewType = if (parts.size > 1) parts[1] else ""
                    out.add(FavoriteRowLine.Title(parts[0], viewType))
                }
                "F" -> out.add(FavoriteRowLine.Entry(value, favorite = true))
                "R" -> out.add(FavoriteRowLine.Entry(value, favorite = false))
            }
        }
        return FavoriteRowsDecode.Valid(out)
    }
}

/** 按行顺序生成落盘描述；条目所属的分段由它前面最近一次出现的标题决定。 */
internal class FavoriteRowsEncoder {
    private val lines = ArrayList<FavoriteRowLine>()
    private var favorite = true

    fun addTitle(text: String, viewType: String) {
        lines.add(FavoriteRowLine.Title(text, viewType))
        favorite = !FavoriteGroupTitles.startsRecent(text)
    }

    fun addEntry(alias: String) {
        lines.add(FavoriteRowLine.Entry(alias, favorite))
    }

    /** 除文件头与保存时间之外的正文。 */
    fun encode(): String =
        lines.joinToString("\n") { line ->
            when (line) {
                is FavoriteRowLine.Title -> "T\t" + line.text + "\t" + line.viewType
                is FavoriteRowLine.Entry -> (if (line.favorite) "F" else "R") + "\t" + line.alias
            }
        }
}

/**
 * 分组标题的显示文本。系统按标题文本划分分组，落盘与还原都以文本含「最近」识别最近段的起点。
 */
internal object FavoriteGroupTitles {
    const val FAVORITE = "收藏"
    const val RECENT = "最近"

    fun startsRecent(text: String): Boolean = text.contains(RECENT)
}

/** 按「面板过滤」名单剔除的结果：保留的条目与被剔除的条数。 */
internal class FavoriteRowsKept(
    val rows: List<Any?>,
    val dropped: Int,
)

/**
 * 面板行列表的纯判断：名单剔除、别名白名单、空分组清理、内容比对与分组标题改名。
 *
 * 行元素是宿主的对象，本对象不读取它：包名、别名、行类型都由调用方以函数传入，
 * 并且只在判断需要时才求值，宿主读取次数与调用方直接判断时一致。
 */
internal object FavoriteGroupRowRules {

    /**
     * 按「面板过滤」名单剔除应用条目。名单为空时原列表原样返回，并且不读取任何条目的包名。
     */
    fun dropHidden(
        items: List<Any?>,
        hidden: List<String>,
        packageName: (Any?) -> String?,
    ): FavoriteRowsKept {
        if (hidden.isEmpty()) return FavoriteRowsKept(items, 0)
        val out = ArrayList<Any?>(items.size)
        var dropped = 0
        for (item in items) {
            // 只有应用条目带包名；标题与工具取不到包名，一律保留。
            if (PanelListPolicy.isHidden(packageName(item), hidden)) {
                dropped++
                continue
            }
            out.add(item)
        }
        return FavoriteRowsKept(out, dropped)
    }

    /**
     * 按别名白名单保留条目，顺序跟随原列表；取不到别名的条目（分组标题、工具）一律保留。
     * 白名单为空时结果为空，并且不读取任何条目的别名。
     */
    fun keepByAlias(
        items: List<Any?>,
        allowed: List<String>,
        alias: (Any?) -> String?,
    ): List<Any?> {
        if (allowed.isEmpty()) return emptyList()
        val keep = allowed.toHashSet()
        return items.filter { item ->
            val name = alias(item) ?: return@filter true
            keep.contains(name)
        }
    }

    /** 去掉后面没有应用条目的分组标题：标题后面没有条目会多出一个可展开箭头。 */
    fun <T> dropEmptyTitles(
        rows: List<T>,
        isTitle: (T) -> Boolean,
        isApp: (T?) -> Boolean,
    ): List<T> {
        val cleaned = ArrayList<T>(rows.size)
        for (i in rows.indices) {
            val item = rows[i]
            if (isTitle(item)) {
                val next = rows.getOrNull(i + 1)
                if (next == null || !isApp(next)) continue
            }
            cleaned.add(item)
        }
        return cleaned
    }

    /** 两份列表逐项签名一致才算内容一致；遇到第一处不一致即停止比对。 */
    fun contentMatches(
        a: List<*>,
        b: List<*>,
        signature: (Any?) -> String,
    ): Boolean {
        if (a.size != b.size) return false
        for (i in a.indices) {
            if (signature(a[i]) != signature(b[i])) return false
        }
        return true
    }

    /**
     * 系统主面板的行数据是否可以整份采用：行数多于一行且带至少两个分组标题。
     * ColorOS 15 的全部应用列表没有分组标题行，采用它会让最近标题被当成收藏标题。
     */
    fun adoptsSystemRows(rowCount: Int, titleCount: Int): Boolean = rowCount > 1 && titleCount >= 2

    /**
     * 分组标题的改名计划（标题序号到文本）。有收藏段时前两个标题依次为「收藏」「最近」；
     * 没有收藏段时第一个标题就是「最近」。
     */
    fun titleRenames(hasFavoriteSection: Boolean): List<Pair<Int, String>> =
        if (hasFavoriteSection) {
            listOf(0 to FavoriteGroupTitles.FAVORITE, 1 to FavoriteGroupTitles.RECENT)
        } else {
            listOf(0 to FavoriteGroupTitles.RECENT)
        }
}

/**
 * 面板列表是否需要重排、重排后是否需要通知刷新的纯判断。
 *
 * 结论只取决于四项事实：当前内容是否与上次结果一致、条目计数是否与上次结果一致、
 * 这次是否改写了列表、改写后的内容是否与上次结果一致。
 */
internal object FavoriteGroupStaleCheck {

    /**
     * 条目计数是否与上次结果一致。没有上次结果或读不到计数时视为一致：
     * 读不到计数不能说明数据发生了变化。
     */
    fun countMatches(expected: Int?, actual: Int?): Boolean =
        expected == null || actual == null || actual == expected

    /** 数据已经是上次结果：内容一致且条目计数一致。 */
    fun isSettled(contentSame: Boolean, countOk: Boolean): Boolean = contentSame && countOk

    /**
     * 是否需要广播一次数据变更：本次改写了列表，或任一项不一致（含改写后仍与上次结果不一致）。
     */
    fun needsNotify(
        applied: Boolean,
        contentSame: Boolean,
        countOk: Boolean,
        afterSame: Boolean,
    ): Boolean = applied || !contentSame || !countOk || !afterSame
}

/** 这次重算从哪里取「最近」的用量统计：命中缓存、沿用过期缓存、现场查询。 */
internal enum class UsageCacheChoice { HIT, STALE, QUERY }

/** 聚合统计里的一条：包名、最后使用时间（毫秒）、前台总时长（毫秒）。 */
internal data class UsageStatRow(
    val packageName: String,
    val lastTimeUsed: Long,
    val totalTimeInForeground: Long,
)

/** 一份用量统计缓存：保存时间（毫秒）与有序引用。 */
internal data class UsageSnapshot(
    val savedAt: Long,
    val refs: List<RecentRef>,
)

/**
 * 「最近」用量统计的纯判断与缓存格式。
 *
 * 7 天窗口的单次查询是冷启动预计算的主要开销，结果分进程内与落盘两份缓存：
 * 有效期内直接复用，过期后先用旧结果上屏、重查交由后台执行，面板打开路径不等重查。
 */
internal object FavoriteGroupUsagePolicy {

    /** 落盘缓存的文件头：文件头不符即整份作废。 */
    const val CACHE_HEADER = "free-panel-usage-v1"

    /** 缓存有效期（毫秒）：期内直接复用，期外沿用旧结果并安排后台重查。 */
    const val CACHE_TTL_MS = 60_000L

    /** 前台事件合并出的应用数不足该值时，才补查聚合统计。 */
    private const val MIN_EVENT_APPS = 3

    /**
     * 已有缓存时这次重算的取值方式。
     *
     * 强制重查一律现场查询；缓存在有效期内直接命中；缓存已过期时沿用旧结果并把重查放到后台，
     * 因为面板打开路径不能等待一次完整查询。没有缓存时不适用本函数，由调用方现场查询。
     *
     * @param force 忽略缓存、强制重查。
     * @param cacheFresh 缓存的保存时间距本次重算是否在 [CACHE_TTL_MS] 之内。
     */
    fun choose(force: Boolean, cacheFresh: Boolean): UsageCacheChoice = when {
        force -> UsageCacheChoice.QUERY
        cacheFresh -> UsageCacheChoice.HIT
        else -> UsageCacheChoice.STALE
    }

    /**
     * 合并前台事件与聚合统计并按键去重，先出现的优先。
     *
     * 前台事件按发生时间倒序，得到真实的使用先后；聚合统计的最后使用时间按天聚合，
     * 排序会退化成近似字母序，所以只在前台事件合并结果不足 [MIN_EVENT_APPS] 项时才求值 [aggregated]。
     */
    fun order(
        eventHits: List<Pair<Long, RecentRef>>,
        aggregated: () -> List<UsageStatRow>,
    ): List<RecentRef> {
        val ordered = LinkedHashMap<String, RecentRef>()
        eventHits.sortedByDescending { it.first }.forEach { (_, ref) ->
            ordered.putIfAbsent(ref.key, ref)
        }
        if (ordered.size < MIN_EVENT_APPS) {
            aggregatedCandidates(aggregated()).forEach { ref ->
                ordered.putIfAbsent(ref.key, ref)
            }
        }
        return ordered.values.toList()
    }

    /** 聚合统计只保留近期确有前台使用记录的应用，按最后使用时间倒序。 */
    private fun aggregatedCandidates(stats: List<UsageStatRow>): List<RecentRef> =
        stats.asSequence()
            .filter { it.lastTimeUsed > 0 && it.totalTimeInForeground > 0 }
            .sortedByDescending { it.lastTimeUsed }
            .map { RecentRef(it.packageName, 0, null) }
            .toList()

    /** 落盘内容：文件头、保存时间、逐条 包名#userId#activity。 */
    fun encode(snapshot: UsageSnapshot): String {
        val lines = ArrayList<String>(snapshot.refs.size + 2)
        lines.add(CACHE_HEADER)
        lines.add(snapshot.savedAt.toString())
        for (ref in snapshot.refs) {
            lines.add(ref.packageName + "#" + ref.userId + "#" + (ref.activity ?: ""))
        }
        return lines.joinToString("\n")
    }

    /** 解析落盘内容；文件头不符、行数不足、保存时间无法解析或没有有效引用时返回 null。 */
    fun decode(lines: List<String>): UsageSnapshot? {
        if (lines.size < 3 || lines[0] != CACHE_HEADER) return null
        val savedAt = lines[1].toLongOrNull() ?: return null
        val refs = ArrayList<RecentRef>(lines.size - 2)
        for (index in 2 until lines.size) {
            FavoriteGroupRecentRefs.parse(lines[index])?.let { refs.add(it) }
        }
        if (refs.isEmpty()) return null
        return UsageSnapshot(savedAt, refs)
    }
}
