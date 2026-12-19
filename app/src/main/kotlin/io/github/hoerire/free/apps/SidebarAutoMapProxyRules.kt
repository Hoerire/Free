package io.github.hoerire.free.apps

import io.github.hoerire.free.logic.SidebarDexBody
import io.github.hoerire.free.logic.SidebarStructure

/** 代理基类的定位结果；为 null 的项表示该项证据不足。 */
internal class SidebarDataProxyApi(
    val dataField: String?,
    val dataAccessor: String?,
    val preload: String?,
    val clearLike: List<String>,
)

/**
 * 代理基类与目录代理的定位规则。
 *
 * 每组规则在独立的 runCatching 里执行：出错只记录该组的 SIDEBAR_AUTOMAP_RULE_* 日志并保留已定位的部分，
 * 其余规则照常执行；一组出错就放弃整个结果会让其余可用的能力一并缺失。
 */
internal class SidebarAutoMapProxyRules(private val graph: SidebarAutoMapClassGraph) {
    /**
     * 定位代理基类的数据集合字段、集合访问方法、预加载方法与清空类方法。
     *
     * - 清空类方法：方法体写数据集合字段，或对集合类型调用清空类方法。
     * - 预加载方法：排除集合访问方法后，第一个方法体非空、既不清空也不遍历（forEach / iterator / stream）的有体方法。
     * - 没有这样的方法时改取唯一的抽象无参 void 方法；抽象方法不止一个时，取被子类实现最多且唯一领先的那个。
     */
    fun resolveDataProxy(structure: SidebarStructure): SidebarDataProxyApi {
        var dataField: String? = null
        var dataAccessor: String? = null
        var preload: String? = null
        var clearLike: List<String> = emptyList()
        runCatching {
            val proxy = structure.dataProxy
            val data = proxy.data() ?: return@runCatching
            val collectionField = data.fields.firstOrNull { !it.isStatic && graph.isCollectionType(it.type) }?.name
            dataField = collectionField
            dataAccessor =
                data.methods.firstOrNull { m ->
                    !m.isStatic && !m.isAbstract && !graph.isCtor(m.name) && m.params.isEmpty() &&
                        graph.isCollectionType(m.ret)
                }?.name
            if (collectionField == null) return@runCatching
            val fieldName = collectionField
            val voidNoArg =
                data.methods.filter { m ->
                    !m.isStatic && !graph.isCtor(m.name) && m.params.isEmpty() && m.ret == "V"
                }
            val concrete = voidNoArg.filter { !it.isAbstract && it.codeOff > 0 }
            val bodies = HashMap<String, SidebarDexBody>()
            for (m in concrete) {
                bodies[m.name] =
                    runCatching { graph.decodeBody(proxy, m) }.getOrDefault(SidebarDexBody())
            }
            fun touchesData(body: SidebarDexBody): Boolean =
                body.fields.any { it.owner == proxy.name && it.name == fieldName }
            fun isClearOrDestroy(body: SidebarDexBody): Boolean {
                if (!touchesData(body)) return false
                if (body.fields.any { f ->
                        !f.read && !f.isStatic && f.owner == proxy.name && f.name == fieldName
                    }
                ) return true
                return body.calls.any { call ->
                    graph.isCollectionType(call.owner) && call.name in CLEARING_COLLECTION_CALLS
                }
            }
            fun isPrintOrDump(body: SidebarDexBody): Boolean =
                body.calls.any { call ->
                    call.name == "forEach" || call.name == "iterator" ||
                        call.name == "stream" || call.name == "parallelStream"
                } && body.fields.any { field ->
                    field.read && !field.isStatic && field.name == fieldName
                }
            clearLike =
                concrete.filter { m -> isClearOrDestroy(bodies[m.name] ?: SidebarDexBody()) }
                    .map { it.name }.distinct()
            val clearSet = clearLike.toSet()
            val concretePreload =
                concrete.firstOrNull { m ->
                    val body = bodies[m.name] ?: SidebarDexBody()
                    m.name != dataAccessor && m.name !in clearSet &&
                        !body.isEmpty && !isClearOrDestroy(body) && !isPrintOrDump(body)
                }
            preload = concretePreload?.name
            if (preload == null) {
                val abstractCandidates =
                    voidNoArg.filter { it.isAbstract || it.codeOff == 0L }
                        .map { it.name }.distinct()
                preload =
                    when {
                        abstractCandidates.size == 1 -> abstractCandidates[0]
                        abstractCandidates.isNotEmpty() -> {
                            val subclasses =
                                graph.classes.values.filter { candidate ->
                                    candidate.name != proxy.name && graph.isSubclass(candidate, proxy.name)
                                }
                            val overrideCounts = HashMap<String, Int>()
                            for (name in abstractCandidates) {
                                var count = 0
                                for (subclass in subclasses) {
                                    val subData = runCatching { subclass.data() }.getOrNull() ?: continue
                                    val override = subData.methods.firstOrNull { m ->
                                        m.name == name && !m.isStatic && !m.isAbstract && !graph.isCtor(m.name) &&
                                            m.params.isEmpty() && m.ret == "V" && m.codeOff > 0
                                    } ?: continue
                                    val body = runCatching { graph.decodeBody(subclass, override) }.getOrNull() ?: continue
                                    val touchesData = body.fields.any { it.owner == proxy.name && it.name == fieldName }
                                    val mutates = body.calls.any { call ->
                                        graph.isCollectionType(call.owner) && call.name in MUTATING_COLLECTION_CALLS
                                    }
                                    if (touchesData || mutates) count++
                                }
                                if (count > 0) overrideCounts[name] = count
                            }
                            val ranked =
                                abstractCandidates.filter { (overrideCounts[it] ?: 0) > 0 }
                                    .sortedByDescending { overrideCounts[it] ?: 0 }
                            val top = ranked.firstOrNull()
                            if (top != null && ranked.count { (overrideCounts[it] ?: 0) == (overrideCounts[top] ?: 0) } == 1) {
                                top
                            } else {
                                null
                            }
                        }
                        else -> null
                    }
            }
        }.onFailure { graph.logWarn("SIDEBAR_AUTOMAP_RULE_DATAPROXY_FAILED", it) }
        return SidebarDataProxyApi(dataField, dataAccessor, preload, clearLike)
    }

    /**
     * 定位目录代理里读取数据集合并写入加载标志的无参 void 方法：方法体直接修改集合，
     * 或者调用同类里同时读取数据集合与修改集合的方法。清空类方法与预加载方法不作为候选。
     */
    fun resolveLauncherLoad(structure: SidebarStructure, dataProxy: SidebarDataProxyApi): String? {
        val dataField = dataProxy.dataField
        val clearLike = dataProxy.clearLike
        val preload = dataProxy.preload
        var launcherLoad: String? = null
        runCatching {
            val launcher = structure.launcherProxy ?: return@runCatching
            val data = launcher.data() ?: return@runCatching
            val proxyName = structure.dataProxy.name
            val fieldName = dataField ?: return@runCatching
            val clearSet = clearLike.toSet()
            val preloadName = preload
            fun readsData(body: SidebarDexBody): Boolean =
                body.fields.any { it.owner == proxyName && it.name == fieldName && it.read }
            fun mutatesCollection(body: SidebarDexBody): Boolean =
                body.calls.any { call -> graph.isCollectionType(call.owner) && call.name in MUTATING_COLLECTION_CALLS }
            val candidates =
                data.methods.filter { m ->
                    if (m.isStatic || m.isAbstract || graph.isCtor(m.name)) return@filter false
                    if (m.params.isNotEmpty() || m.ret != "V" || m.codeOff <= 0) return@filter false
                    if (m.name in clearSet || m.name == preloadName) return@filter false
                    val body = runCatching { graph.decodeBody(launcher, m) }.getOrDefault(SidebarDexBody())
                    if (!readsData(body)) return@filter false
                    val writesLoaderFlag =
                        body.fields.any { f -> !f.read && f.isStatic && f.owner == launcher.name && f.type == "Z" }
                    if (!writesLoaderFlag) return@filter false
                    if (mutatesCollection(body)) return@filter true
                    body.calls.any { call ->
                        if (call.owner != launcher.name) return@any false
                        val callee = data.methods.firstOrNull { cm ->
                            cm.name == call.name && cm.params == call.params && cm.ret == call.ret
                        } ?: return@any false
                        if (callee.codeOff <= 0) return@any false
                        val calleeBody = runCatching { graph.decodeBody(launcher, callee) }.getOrNull() ?: return@any false
                        readsData(calleeBody) && mutatesCollection(calleeBody)
                    }
                }
            launcherLoad = candidates.singleOrNull()?.name
        }.onFailure { graph.logWarn("SIDEBAR_AUTOMAP_RULE_LAUNCHER_FAILED", it) }
        return launcherLoad
    }
}
