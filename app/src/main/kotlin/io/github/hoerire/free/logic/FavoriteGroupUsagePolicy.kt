package io.github.hoerire.free.logic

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
