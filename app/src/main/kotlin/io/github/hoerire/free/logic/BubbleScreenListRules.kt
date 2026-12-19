package io.github.hoerire.free.logic

import io.github.hoerire.free.config.KnownPackages

/**
 * 气泡通知名单的列表规则：「添加应用」弹层的候选过滤与排序、分身序号、「应用范围」页应用名单分组的可操作条件。
 *
 * 规则只接收字段取值函数，不接收应用条目类型：条目类型带有图标位图，属于功能实现层，
 * logic/ 引用它会使依赖方向反转。
 */
internal object BubbleScreenListRules {
    /**
     * 主应用候选：剔除模块自身；关键字为空时全部保留，否则按名称或包名忽略大小写匹配；结果按名称排序。
     */
    fun <T> mainCandidates(
        apps: List<T>,
        query: String,
        pkg: (T) -> String,
        title: (T) -> String,
    ): List<T> =
        apps
            .filter { pkg(it) != KnownPackages.MODULE }
            .filter {
                query.isBlank() ||
                    title(it).contains(query, ignoreCase = true) ||
                    pkg(it).contains(query, ignoreCase = true)
            }
            .sortedBy(title)

    /** 分身候选：关键字为空时全部保留，否则按标签或包名忽略大小写匹配；结果先按标签、再按用户排序。 */
    fun <T> cloneCandidates(
        clones: List<T>,
        query: String,
        packageName: (T) -> String,
        label: (T) -> String,
        userId: (T) -> Int,
    ): List<T> =
        clones
            .filter {
                query.isBlank() ||
                    label(it).contains(query, ignoreCase = true) ||
                    packageName(it).contains(query, ignoreCase = true)
            }
            .sortedWith(compareBy(label, userId))

    /**
     * 分身序号：同一包名内按用户排序后从 1 编号，键为分身标识。
     *
     * 应用名单的分身角标与「添加应用」弹层的分身角标、分身名称都取这一序号，两处的编号因此一致。
     */
    fun <T> cloneIndexByKey(
        clones: List<T>,
        packageName: (T) -> String,
        userId: (T) -> Int,
        key: (T) -> String,
    ): Map<String, Int> =
        clones
            .groupBy(packageName)
            .flatMap { (_, group) ->
                group.sortedBy(userId).mapIndexed { index, clone ->
                    key(clone) to (index + 1)
                }
            }
            .toMap()

    /**
     * 「应用范围」页的应用名单分组是否可操作：设置可编辑，且「启用接管」已开启。
     *
     * 「启用接管」关闭时名单不参与任何判断，分组置灰，避免修改后不生效的添加与移除。
     * 置灰只拦住界面上的操作，不清除名单：重新开启后已保存的名单直接生效。
     * 同页的「免打扰」分组不受此条件约束：它关系到来电通知、即时建议等功能的避让，始终可操作。
     */
    fun appListGroupEditable(
        editable: Boolean,
        takeoverEnabled: Boolean,
    ): Boolean = editable && takeoverEnabled
}
