package io.github.hoerire.free.logic

import io.github.hoerire.free.config.PinnedTarget

/** 「添加应用」弹层里的分组，顺序即界面上的顺序。 */
internal enum class PinnedAppsGroup { Tools, Shortcuts, ClonedApps, Apps }

/**
 * 「底角应用」页的列表规则：候选条目的筛选、搜索过滤与分组排序。
 *
 * 规则只接收字段取值函数，不接收应用条目类型：条目类型带有图标位图，属于功能实现层，
 * logic/ 引用它会使依赖方向反转。
 */
internal object PinnedAppsListRules {
    /**
     * 条目能否进入菜单。应用项必须带启动入口，侧边栏的工具、快捷入口与分身应用始终可以。
     *
     * 应用列表包含全部已安装应用（「排除列表」要按包名选到没有图标的组件），其中一部分没有启动入口
     * （例如系统服务），菜单无法启动它们；不拦截会出现点击后没有反应的菜单项。
     */
    fun hasLaunchEntry(target: PinnedTarget): Boolean =
        target !is PinnedTarget.App || target.className.isNotEmpty()

    /**
     * 「添加应用」弹层的候选：关键字为空白时原样返回输入列表，
     * 否则只保留名称或包名忽略大小写包含关键字的条目，顺序不变。
     */
    fun <T> candidates(
        entries: List<T>,
        query: String,
        pkg: (T) -> String,
        title: (T) -> String,
    ): List<T> =
        if (query.isBlank()) {
            entries
        } else {
            entries.filter {
                title(it).contains(query, ignoreCase = true) ||
                    pkg(it).contains(query, ignoreCase = true)
            }
        }

    /**
     * 候选分组：顺序固定为工具、快捷入口、分身应用、应用，空分组不出现。
     *
     * 每组内已添加的条目排在最前，已添加与未添加的条目各自保持原有相对顺序：
     * 弹层打开即可看到已添加的条目，不必向下翻找。
     * 不属于任何分组的条目（没有启动入口的应用项）不出现。
     *
     * @param selected 当前分组已添加的条目
     * @param target 取条目对应的固定项
     */
    fun <T> groups(
        candidates: List<T>,
        selected: Set<PinnedTarget>,
        target: (T) -> PinnedTarget,
    ): List<Pair<PinnedAppsGroup, List<T>>> =
        PinnedAppsGroup.entries
            .map { group ->
                group to
                    candidates
                        .filter { groupOf(target(it)) == group }
                        .sortedBy { target(it) !in selected }
            }
            .filter { it.second.isNotEmpty() }

    /** 固定项所属的分组；没有启动入口的应用项不属于任何分组。 */
    private fun groupOf(target: PinnedTarget): PinnedAppsGroup? =
        when (target) {
            is PinnedTarget.App ->
                if (target.className.isNotEmpty()) PinnedAppsGroup.Apps else null
            is PinnedTarget.Sidebar ->
                when (target.kind) {
                    PinnedTarget.Kind.Tool -> PinnedAppsGroup.Tools
                    PinnedTarget.Kind.Shortcut, PinnedTarget.Kind.AppEntry -> PinnedAppsGroup.Shortcuts
                    PinnedTarget.Kind.CloneApp -> PinnedAppsGroup.ClonedApps
                }
        }
}
