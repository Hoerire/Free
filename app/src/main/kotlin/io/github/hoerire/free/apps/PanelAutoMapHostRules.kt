package io.github.hoerire.free.apps

import io.github.hoerire.free.logic.PanelDexClass
import io.github.hoerire.free.logic.PanelDexMethodInfo

/**
 * 更多面板的侧边栏 dex 解析的宿主方法规则：定位宿主内创建全部应用面板视图的方法及其所在类的构造，
 * 并找出创建后延迟自动展示原生面板所依赖的守卫字段。
 */
internal class PanelAutoMapHostRules(private val graph: PanelAutoMapClassGraph) {

    /** 宿主侧的创建位置与构造；委托字段为全局扫描后补齐的结果。 */
    internal class HostSites(
        val newAllSite: Pair<PanelDexClass, PanelDexMethodInfo>?,
        val hostFactory: PanelSymbol?,
        val hostCtor: PanelSymbol?,
        val appDataHandlerDelegateField: PanelField?,
    )

    fun resolveHostSites(
        core: PanelAutoMapCoreClasses,
        searchDelegateField: PanelField?,
        routerSubscribe: PanelSymbol?,
    ): HostSites {
        val allPanelCls = core.allPanelCls
        val searchCls = core.searchCls
        val routerCls = core.routerCls
        var appDataHandlerDelegateField = searchDelegateField
        val newAllCandidates = ArrayList<Pair<PanelDexClass, PanelDexMethodInfo>>()
        val subscribeCallerFields = LinkedHashSet<String>()
        val searchName = searchCls?.name
        val allPanelName = allPanelCls?.name
        val routerName = routerCls?.name
        val subParams = routerSubscribe?.params
        val subName = routerSubscribe?.name
        for (cls in graph.classes.values) {
            val data = runCatching { cls.data() }.getOrNull() ?: continue
            for (m in data.methods) {
                if (m.codeOff <= 0) continue
                val b = runCatching { graph.rawBody(cls, m) }.getOrNull() ?: continue
                if (allPanelName != null && b.news.any { it == allPanelName }) {
                    newAllCandidates.add(cls to m)
                }
                if (routerName != null && subName != null && subParams != null && searchName != null) {
                    val callsSubscribe =
                        b.calls.any { call ->
                            call.owner == routerName && call.name == subName && call.params.size == subParams.size
                        }
                    if (callsSubscribe) {
                        b.fields.filter { f ->
                            f.read && f.owner == searchName && graph.isLazyType(f.type)
                        }.forEach { subscribeCallerFields.add(it.name) }
                    }
                }
            }
        }
        val newAllSite: Pair<PanelDexClass, PanelDexMethodInfo>? =
            if (newAllCandidates.size == 1) {
                newAllCandidates[0]
            } else if (newAllCandidates.size > 1) {
                val searchDesc = searchName
                newAllCandidates.firstOrNull { (c, m) ->
                    val b = graph.body(c, m)
                    searchDesc != null && b.calls.any { call ->
                        call.owner == searchDesc && call.name == "<init>" &&
                            call.params.size == 1 && call.params[0] == DESC_Z
                    } && b.fields.any { it.read && it.name == "layout_all_app" }
                } ?: newAllCandidates.firstOrNull { (c, m) ->
                    val b = graph.body(c, m)
                    searchDesc != null && b.calls.any { call ->
                        call.owner == searchDesc && call.name == "<init>" &&
                            call.params.size == 1 && call.params[0] == DESC_Z
                    }
                } ?: newAllCandidates.firstOrNull()
            } else null
        if (appDataHandlerDelegateField == null && searchCls != null) {
            val fname = subscribeCallerFields.firstOrNull()
            val f = fname?.let { n -> graph.fields(searchCls).firstOrNull { it.name == n && !it.isStatic } }
            if (f != null) appDataHandlerDelegateField = graph.fieldSymbol(searchCls, f)
        }
        val hostFactory =
            newAllSite?.let { (c, m) -> graph.symbol(c, m) }
        val hostCtor =
            newAllSite?.first?.let { hostCls ->
                val ctors =
                    graph.methods(hostCls).filter { m ->
                        m.name == "<init>" && m.codeOff > 0 && m.params.contains(DESC_CONTEXT)
                    }
                val picked =
                    ctors.firstOrNull { it.params.size == 2 && it.params[0] == DESC_CONTEXT && it.params[1] == "I" }
                        ?: ctors.firstOrNull { it.params.size == 1 && it.params[0] == DESC_CONTEXT }
                        ?: ctors.firstOrNull { it.params.size == 2 && it.params[0] == DESC_CONTEXT }
                picked?.let { graph.symbol(hostCls, it) }
            }
        return HostSites(newAllSite, hostFactory, hostCtor, appDataHandlerDelegateField)
    }

    /** 守卫字段：宿主创建方法写入、且该方法所新建类型的 run() 再读取的宿主布尔字段，唯一命中时才产出。 */
    fun resolveShowGuard(
        core: PanelAutoMapCoreClasses,
        newAllSite: Pair<PanelDexClass, PanelDexMethodInfo>?,
    ): PanelField? =
        try {
            val userCls = core.userCls
                val site = newAllSite
                val hostCls = userCls
                if (site == null || hostCls == null) {
                    null
                } else {
                    val siteBody = graph.body(site.first, site.second)
                    val writtenBools =
                        siteBody.fields
                            .filter { f ->
                                !f.read && !f.isStatic && f.owner == hostCls.name && f.type == "Z"
                            }
                            .map { it.name }
                            .toSet()
                    val readBools = LinkedHashSet<String>()
                    if (writtenBools.isNotEmpty()) {
                        for (newName in siteBody.news.distinct()) {
                            val c = graph.cls(newName) ?: continue
                            val run =
                                graph.methods(c).firstOrNull { m ->
                                    !m.isStatic && !m.isAbstract && m.name == "run" &&
                                        m.params.isEmpty() && m.ret == "V" && m.codeOff > 0
                                } ?: continue
                            val rb = graph.body(c, run)
                            val touchesHost =
                                rb.fields.any { it.owner == hostCls.name } ||
                                    rb.calls.any { it.owner == hostCls.name }
                            if (!touchesHost) continue
                            rb.fields
                                .filter { f ->
                                    f.read && !f.isStatic && f.owner == hostCls.name && f.type == "Z"
                                }
                                .forEach { f -> readBools.add(f.name) }
                        }
                    }
                    val hits = writtenBools.intersect(readBools)
                    if (hits.size == 1) {
                        val info =
                            graph.fields(hostCls).firstOrNull { f ->
                                !f.isStatic && f.name == hits.first() && f.type == "Z"
                            }
                        if (info != null) graph.fieldSymbol(hostCls, info) else null
                    } else {
                        null
                    }
                }
        } catch (caught: Throwable) {
            graph.logWarn("PANEL_AUTOMAP_HOST_SHOW_GUARD_FAILED", caught)
            null
        }
}

