package io.github.hoerire.free.logic

/**
 * 「更多」面板条目点击的纯逻辑：判断被点的一行是否与宿主列表对齐，以及点中当前前台应用时是否改为切换为普通小窗。
 *
 * 宿主的点击实现按索引读取 currentDataList。收藏与最近由模块侧重排后，适配器里的一行与宿主列表
 * 同一索引的条目未必是同一个对象，按索引分发会打开错误的条目，因此先判断是否对齐，不对齐时按 alias 回查。
 */
internal object AllAppsClickPolicy {
    /** EntryBean 的 type 为此值的条目是工具（例如扫一扫、付款码），不在系统的应用表里。 */
    const val TOOL_TYPE = 0

    /**
     * 适配器第 [index] 行是否就是宿主列表第 [index] 个条目（同一个对象）。
     * 索引、条目或列表任一缺失，或索引超出列表范围，都不算对齐。
     */
    fun isRowAligned(index: Int?, item: Any?, list: List<*>?): Boolean =
        index != null && item != null && list != null && index in list.indices && list[index] === item

    /**
     * 点击最终要处理的条目：对齐时就是被点的那一行，不对齐时按 alias 在宿主列表里回查，查不到为 null。
     *
     * @param sameAlias 判断宿主列表里的条目是否带有该 alias；只在不对齐且被点的行有 alias 时逐条调用。
     */
    fun clickedRow(
        aligned: Boolean,
        item: Any?,
        alias: String?,
        list: List<*>?,
        sameAlias: (Any?, String) -> Boolean,
    ): Any? =
        when {
            aligned -> item
            alias != null -> list?.firstOrNull { sameAlias(it, alias) }
            else -> null
        }

    /**
     * 被点的条目是否就是当前前台应用（包名与用户都相同）。
     * 同包名的分身与主应用只差用户，不比较用户会把点分身当成点当前应用。
     *
     * @param focusedPackage 前台应用的包名；只在条目不是工具且有包名时读取。
     * @param focusedUserId 前台应用所在的用户；只在包名相同之后读取。
     */
    fun isFocusedApp(
        isTool: Boolean,
        entry: AllAppsLabelKey,
        focusedPackage: () -> String?,
        focusedUserId: () -> Int,
    ): Boolean =
        !isTool && entry.packageName != null && entry.packageName == focusedPackage() && entry.userId == focusedUserId()
}

/**
 * 条目标签键（宿主 labels 的 key 字段）解析出的包名与用户。
 *
 * 分身与系统原生条目的键形如 `包名#activity#userId`，末段是用户编号；
 * 键不足三段或末段不是数字时按主用户处理。
 *
 * @param packageName 键的首段；首段为空或键没有内容时为 null。
 * @param userId 用户编号，主用户为 0。
 */
internal data class AllAppsLabelKey(val packageName: String?, val userId: Int) {
    companion object {
        private const val SEGMENT_SEPARATOR = '#'
        private const val MAIN_USER_ID = 0

        /** 含用户编号的键的段数：不足三段的键没有用户段。 */
        private const val SEGMENTS_WITH_USER = 3

        /** 解析标签键；键为 null 时包名为 null、用户为主用户。 */
        fun parse(key: Any?): AllAppsLabelKey {
            val segments = key?.toString()?.split(SEGMENT_SEPARATOR).orEmpty()
            return AllAppsLabelKey(
                packageName = segments.firstOrNull()?.takeIf { it.isNotEmpty() },
                userId = if (segments.size >= SEGMENTS_WITH_USER) segments.last().toIntOrNull() ?: MAIN_USER_ID else MAIN_USER_ID,
            )
        }
    }
}
