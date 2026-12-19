package io.github.hoerire.free.apps

/**
 * 菜单与面板的取项规则。
 *
 * 两条链路共用一个「身份」函数：底角手势菜单按用户排好的钉住顺序去重后截断；
 * 面板先排最近使用、再接全量列表，最后剔除被排除的条目。
 */
internal object AppSelectionPolicy {
    fun <T> radialItems(
        availablePins: List<T>, identity: (T) -> Any, limit: Int,
    ): List<T> =
        availablePins.distinctBy(identity).take(limit)

    fun <T> panelItems(
        recent: List<T>, all: List<T>, excluded: Set<Any>, identity: (T) -> Any,
    ): List<T> {
        val merged = recent + all
        return merged.distinctBy(identity).filterNot { entry -> identity(entry) in excluded }
    }
}
