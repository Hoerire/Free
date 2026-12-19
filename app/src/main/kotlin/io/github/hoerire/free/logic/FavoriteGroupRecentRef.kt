package io.github.hoerire.free.logic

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
     * 顺序与去重必须在剔除之前完成：被剔除的键不占位，也不会挤掉其它引用。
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
