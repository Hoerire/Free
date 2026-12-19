package io.github.hoerire.free.apps

import io.github.hoerire.free.logic.PanelDexBody
import io.github.hoerire.free.logic.PanelDexClass
import io.github.hoerire.free.logic.PanelDexMethodInfo

/** 各规则组共用的宿主类定位结果；成员名与规则代码里的类名一致。 */
internal class PanelAutoMapCoreClasses(
    val allPanelCls: PanelDexClass?,
    val adapterCls: PanelDexClass?,
    val searchCls: PanelDexClass?,
    val routerCls: PanelDexClass?,
    val vdhCls: PanelDexClass?,
    val mainCls: PanelDexClass?,
    val userCls: PanelDexClass?,
    val dataCls: PanelDexClass?,
    val titleCls: PanelDexClass?,
    val entryCls: PanelDexClass?,
    val itemCls: PanelDexClass?,
    val sizeCls: PanelDexClass?,
    val imageCls: PanelDexClass?,
    val toolProxyCls: PanelDexClass?,
    val launcherProxyCls: PanelDexClass?,
    val userListAdapterCls: PanelDexClass?,
    val out: PanelClasses,
)

/**
 * 更多面板的侧边栏 dex 解析的类定位规则。
 *
 * 定位只看结构证据：类路径后缀、方法签名、方法体里的字段读写与方法调用、继承关系。
 * 候选不唯一时不产出结果：结构上无法区分的两个类里任选一个，后续反射会落到错误的类上。
 */
internal class PanelAutoMapCoreRules(private val graph: PanelAutoMapClassGraph) {
    /** 按类路径后缀与结构证据定位全部宿主类；EntryBean 与代理类找不到时对应成员为空。 */
    fun resolveCoreClasses(): PanelAutoMapCoreClasses {
        val allPanelCls = graph.findSuffix("/panelview/edgepanel/allpanel/AllAppPanelView;")
        val adapterCls = graph.findSuffix("/panelview/edgepanel/allpanel/AllAppRecyclerAdapter;")
        val searchCls = graph.findSuffix("/panelview/edgepanel/utils/SearchHelper;")
        val routerCls = graph.findSuffix("/data/viewdatahandlers/AllAppDataHandlerImpl;")
        val vdhCls = graph.findSuffix("/data/viewdatahandlers/ViewDataHandlerImpl;")
        val mainCls = graph.findSuffix("/edgepanel/PanelMainView;")
        val userCls = graph.findSuffix("/edgepanel/mainpanel/UserPanelView;")
        val dataCls = graph.findSuffix("/edgepanel/data/AppLabelData;")
        val titleCls = graph.findSuffix("/panelview/edgepanel/data/TitleLabelData;")
        val entryMatch = findEntryBeanClass()
        val entryCls = entryMatch?.first
        val itemCls = entryCls?.superName?.let { graph.cls(it) }
        val sizeCls = graph.findSuffix("/panelview/edgepanel/utils/MainPanelSizeHelper;")
        val imageCls = graph.findSuffix("/data/viewdatahandlers/ImageDataHandleImpl;")
        val proxyClasses = entryCls?.let { findProxyClasses(it.name) }
        val toolProxyCls = proxyClasses?.first
        val launcherProxyCls = proxyClasses?.second
        val userListAdapterCls = graph.findSuffix("/edgepanel/mainpanel/UserListAdapter;")
        val classesOut =
            PanelClasses(
                allPanel = allPanelCls?.name,
                searchHelper = searchCls?.name,
                viewDataHandler = vdhCls?.name,
                panelMain = mainCls?.name,
                userPanel = userCls?.name,
                appLabelData = dataCls?.name,
                titleLabelData = titleCls?.name,
                entryBean = entryCls?.name,
                toolProxy = toolProxyCls?.name,
                launcherProxy = launcherProxyCls?.name,
                userListAdapter = userListAdapterCls?.name,
            )
        return PanelAutoMapCoreClasses(
            allPanelCls,
            adapterCls,
            searchCls,
            routerCls,
            vdhCls,
            mainCls,
            userCls,
            dataCls,
            titleCls,
            entryCls,
            itemCls,
            sizeCls,
            imageCls,
            toolProxyCls,
            launcherProxyCls,
            userListAdapterCls,
            classesOut,
        )
    }

    fun findEntryBeanClass(): Pair<PanelDexClass, DexAutoMapConstants.ParcelSchema>? {
        val found = ArrayList<Pair<PanelDexClass, DexAutoMapConstants.ParcelSchema>>()
        for (candidate in graph.classes.values) {
            val data = runCatching { candidate.data() }.getOrNull() ?: continue
            val hierarchyNames = graph.hierarchy(candidate).map { it.name }.toSet()
            for (m in data.methods) {
                if (m.isStatic || m.isAbstract || graph.isCtor(m.name)) continue
                if (m.params != listOf("Landroid/os/Parcel;", "I") || m.ret != "V" || m.codeOff <= 0) continue
                val reads = runCatching { graph.rawBody(candidate, m) }.getOrNull()?.fields?.filter { access ->
                    access.read && !access.isStatic && access.owner in hierarchyNames
                } ?: continue
                val schema = DexAutoMapConstants.parcelSchemaFor(reads.map { access -> access.type })
                if (schema != null) {
                    found.add(candidate to schema)
                    break
                }
            }
        }
        return found.distinctBy { it.first.name }.singleOrNull()
    }

    fun findProxyClasses(entryDesc: String): Triple<PanelDexClass?, PanelDexClass?, PanelDexClass?> {
        val tool = ArrayList<PanelDexClass>()
        val launcher = ArrayList<PanelDexClass>()
        val shortcut = ArrayList<PanelDexClass>()
        for (candidate in graph.classes.values) {
            val data = runCatching { candidate.data() }.getOrNull() ?: continue
            if (data.fields.none { it.isStatic && it.type == candidate.name }) continue
            for (m in data.methods) {
                if (m.isStatic || m.isAbstract || graph.isCtor(m.name) || m.codeOff <= 0 || m.ret != entryDesc) continue
                val p = m.params
                if (p.size == 1 && p[0] == DESC_STRING && candidate !in tool) {
                    tool.add(candidate)
                } else if (p.size == 3 && p.count { it == DESC_STRING } == 2 &&
                    (p.count { it == "I" } == 1 || p.count { it == "Z" } == 1) && candidate !in launcher
                ) {
                    launcher.add(candidate)
                } else if (p.size == 2 && p[0] == DESC_STRING && p[1] == "Z" && candidate !in shortcut) {
                    shortcut.add(candidate)
                }
            }
        }
        return Triple(tool.singleOrNull(), launcher.singleOrNull(), shortcut.singleOrNull())
    }

    fun findToolHelperClass(): PanelDexClass? {
        val children = HashMap<String, MutableList<PanelDexClass>>()
        for (candidate in graph.classes.values) {
            val superName = candidate.superName ?: continue
            children.getOrPut(superName) { ArrayList() }.add(candidate)
        }
        val countCache = HashMap<String, Int>()
        fun descendantCount(name: String): Int =
            countCache.getOrPut(name) {
                var count = 0
                val seen = HashSet<String>()
                val queue = java.util.ArrayDeque<PanelDexClass>()
                children[name]?.let { queue.addAll(it) }
                while (queue.isNotEmpty()) {
                    val next = queue.removeFirst()
                    if (seen.add(next.name)) {
                        count++
                        children[next.name]?.let { queue.addAll(it) }
                    }
                }
                count
            }
        val childrenCache = HashMap<String, List<PanelDexClass>>()
        val found = ArrayList<PanelDexClass>()
        for (candidate in graph.classes.values) {
            val data = runCatching { candidate.data() }.getOrNull() ?: continue
            if (data.fields.none { it.isStatic && it.type == candidate.name }) continue
            for (m in data.methods) {
                if (m.isStatic || m.isAbstract || graph.isCtor(m.name)) continue
                if (m.params != listOf(DESC_STRING) || !m.ret.startsWith("L") || !m.ret.endsWith(";")) continue
                val target = graph.cls(m.ret) ?: continue
                val targetData = runCatching { target.data() }.getOrNull() ?: continue
                if (targetData.fields.none { !it.isStatic && it.type == DESC_CONTEXT }) continue
                if (descendantCount(target.name) < 8) continue
                val subs =
                    childrenCache.getOrPut(target.name) {
                        val out = ArrayList<PanelDexClass>()
                        val seen = HashSet<String>()
                        val queue = java.util.ArrayDeque<PanelDexClass>()
                        children[target.name]?.let { queue.addAll(it) }
                        while (queue.isNotEmpty()) {
                            val next = queue.removeFirst()
                            if (seen.add(next.name)) {
                                out.add(next)
                                children[next.name]?.let { queue.addAll(it) }
                            }
                        }
                        out
                    }
                var best = 0
                for (declared in targetData.methods) {
                    if (declared.isStatic || graph.isCtor(declared.name) || declared.params.isNotEmpty() || declared.ret != "V") continue
                    var count = 0
                    for (sub in subs) {
                        val subData = runCatching { sub.data() }.getOrNull() ?: continue
                        if (subData.methods.any { over ->
                                !over.isStatic && !over.isAbstract && !graph.isCtor(over.name) &&
                                    over.name == declared.name && over.params.isEmpty() && over.ret == "V" && over.codeOff > 0
                            }
                        ) count++
                    }
                    if (count > best) best = count
                }
                if (best < 8) continue
                if (candidate !in found) found.add(candidate)
            }
        }
        return found.distinctBy { it.name }.singleOrNull()
    }

    fun resolveLauncherLoad(launcher: PanelDexClass): PanelDexMethodInfo? {
        val proxy =
            graph.hierarchy(launcher).firstOrNull { c ->
                graph.fields(c).any { !it.isStatic && graph.isCollectionType(it.type) }
            } ?: return null
        val dataField = graph.fields(proxy).firstOrNull { !it.isStatic && graph.isCollectionType(it.type) }?.name ?: return null
        val launcherData = runCatching { launcher.data() }.getOrNull() ?: return null
        val clearCalls = setOf("clear", "remove", "removeAll", "retainAll", "removeIf")
        val mutateCalls = clearCalls + setOf("add", "addAll")
        fun readsData(body: PanelDexBody): Boolean =
            body.fields.any { it.owner == proxy.name && it.name == dataField && it.read }
        fun mutates(body: PanelDexBody): Boolean =
            body.calls.any { call -> graph.isCollectionType(call.owner) && call.name in mutateCalls }
        val candidates =
            launcherData.methods.filter { m ->
                if (m.isStatic || m.isAbstract || graph.isCtor(m.name)) return@filter false
                if (m.params.isNotEmpty() || m.ret != "V" || m.codeOff <= 0) return@filter false
                val body = runCatching { graph.rawBody(launcher, m) }.getOrDefault(PanelDexBody())
                if (!readsData(body)) return@filter false
                val touchesData = body.fields.any { f -> f.owner == proxy.name && f.name == dataField }
                if (touchesData && body.calls.any { call ->
                        graph.isCollectionType(call.owner) && call.name in clearCalls
                    } && body.fields.any { f -> !f.read && f.owner == proxy.name && f.name == dataField }
                ) return@filter false
                val writesLoaderFlag =
                    body.fields.any { f -> !f.read && f.isStatic && f.owner == launcher.name && f.type == "Z" }
                if (!writesLoaderFlag) return@filter false
                if (mutates(body)) return@filter true
                body.calls.any { call ->
                    if (call.owner != launcher.name) return@any false
                    val callee = launcherData.methods.firstOrNull { cm ->
                        cm.name == call.name && cm.params == call.params && cm.ret == call.ret
                    } ?: return@any false
                    if (callee.codeOff <= 0) return@any false
                    val calleeBody = runCatching { graph.rawBody(launcher, callee) }.getOrNull() ?: return@any false
                    readsData(calleeBody) && mutates(calleeBody)
                }
            }
        return candidates.singleOrNull()
    }
}

