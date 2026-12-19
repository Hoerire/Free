package io.github.hoerire.free.apps

import io.github.hoerire.free.logic.PanelDexBody
import io.github.hoerire.free.logic.PanelDexClass
import io.github.hoerire.free.logic.PanelDexMethodInfo
import io.github.hoerire.free.logic.PanelAutoMapCode
import io.github.hoerire.free.logic.PanelAutoMapRules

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

/**
 * 更多面板的侧边栏 dex 解析的条目规则：EntryBean 的字段语义与 5 参构造的参数语义，
 * 以及工具代理、启动器代理与用户列表适配器的成员。
 */
internal class PanelAutoMapEntryRules(
    private val graph: PanelAutoMapClassGraph,
    private val coreRules: PanelAutoMapCoreRules,
) {
    /** EntryBean 字段语义 → 字段名：按 writeToParcel 的字段读取顺序对应已知的 Parcel 形态。 */
    fun resolveEntryFields(core: PanelAutoMapCoreClasses): Map<String, String> {
        val entryCls = core.entryCls
        var entryFieldMap: Map<String, String> = emptyMap()
        runCatching {
            val ec = entryCls ?: return@runCatching
            val data = ec.data() ?: return@runCatching
            val wtp =
                data.methods.firstOrNull { m ->
                    !m.isStatic && !m.isAbstract && !graph.isCtor(m.name) && m.ret == "V" &&
                        m.params == listOf("Landroid/os/Parcel;", "I") && m.codeOff > 0
                } ?: return@runCatching
            val hierarchyNames = graph.hierarchy(ec).map { it.name }.toSet()
            val reads =
                graph.body(ec, wtp).fields.filter { access ->
                    access.read && !access.isStatic && access.owner in hierarchyNames
                }
            val schema = DexAutoMapConstants.parcelSchemaFor(reads.map { access -> access.type })
            if (schema != null) {
                val mapped = LinkedHashMap<String, String>(schema.semantics.size)
                for (index in schema.semantics.indices) mapped[schema.semantics[index]] = reads[index].name
                entryFieldMap = mapped
            }
        }.onFailure { graph.logWarn("PANEL_AUTOMAP_RULE_ENTRY_FAILED", it) }
        return entryFieldMap
    }

    /** 应用标签、标题与 EntryBean 的成员。 */
    fun resolveLabels(core: PanelAutoMapCoreClasses, entryFieldMap: Map<String, String>): LabelApi {
        val dataCls = core.dataCls
        val titleCls = core.titleCls
        val entryCls = core.entryCls
        val itemCls = core.itemCls
        var labelEntryField: PanelField? = null
        var labelEntryGetter: PanelSymbol? = null
        var titleKeyField: PanelField? = null
        var titleTextField: PanelField? = null
        var titleViewTypeField: PanelField? = null
        var titleSetViewType: PanelSymbol? = null
        var titleCtor: PanelSymbol? = null
        var appLabelCtor: PanelSymbol? = null
        var entryCtor5: PanelSymbol? = null
        if (dataCls != null) {
            val entryDesc = entryCls?.name
            if (entryDesc != null) {
                labelEntryField =
                    graph.fields(dataCls).firstOrNull { it.type == entryDesc }
                        ?.let { graph.fieldSymbol(dataCls, it) }
                labelEntryGetter =
                    graph.methods(dataCls).firstOrNull { m ->
                        !m.isStatic && m.params.isEmpty() && m.ret == entryDesc
                    }?.let { graph.symbol(dataCls, it) }
                appLabelCtor =
                    graph.methods(dataCls).firstOrNull { m ->
                        m.name == "<init>" && m.params.size == 1 && m.params[0] == entryDesc
                    }?.let { graph.symbol(dataCls, it) }
            }
        }
        if (titleCls != null) {
            titleTextField =
                graph.fields(titleCls).firstOrNull { it.type == DESC_CHAR_SEQUENCE }?.let { graph.fieldSymbol(titleCls, it) }
            titleKeyField =
                graph.fields(titleCls).firstOrNull { it.type == DESC_STRING }?.let { graph.fieldSymbol(titleCls, it) }
            titleViewTypeField =
                graph.fields(titleCls).firstOrNull { it.type.endsWith("/ViewType;") }?.let { graph.fieldSymbol(titleCls, it) }
            val vt = titleViewTypeField
            if (vt != null) {
                val cands =
                    graph.methods(titleCls).filter { m ->
                        !m.isStatic && m.params.size == 1 && m.params[0] == vt.type && m.ret == "V" &&
                            m.codeOff > 0 && graph.body(titleCls, m).fields.any { f ->
                                !f.read && f.owner == titleCls.name && f.name == vt.name
                            }
                    }
                if (cands.size == 1) titleSetViewType = graph.symbol(titleCls, cands[0])
            }
            titleCtor =
                graph.methods(titleCls).firstOrNull { m ->
                    m.name == "<init>" && m.params.size == 2 &&
                        m.params[0] == DESC_CHAR_SEQUENCE && m.params[1] == DESC_STRING && m.ret == "V"
                }?.let { graph.symbol(titleCls, it) }
        }
        if (entryCls != null) {
                val cands =
                    graph.methods(entryCls).filter { m -> PanelAutoMapRules.hasEntryBeanCtorShape(m, graph.format) }
                entryCtor5 = cands.firstOrNull()?.let { graph.symbol(entryCls, it) }
        }
        var clickTypeField: PanelField? = null
        if (itemCls != null && entryFieldMap.isNotEmpty()) {
            val iconName = entryFieldMap["iconRes"]
            val typeName = entryFieldMap["type"]
            if (iconName != null && typeName != null) {
                val ints = graph.fields(itemCls).filter { !it.isStatic && it.type == "I" }.map { it.name }
                val rest = ints.filter { it != iconName && it != typeName }
                if (rest.size == 1) {
                    graph.fields(itemCls).firstOrNull { it.name == rest[0] && !it.isStatic }
                        ?.let { clickTypeField = graph.fieldSymbol(itemCls, it) }
                }
            }
        }
        val entryFiveArgCtorParams =
            if (entryCls != null && entryFieldMap.isNotEmpty()) {
                resolveEntryCtorParams(entryCls, entryFieldMap)
            } else {
                emptyList()
            }
        return LabelApi(
            entryBeanField = labelEntryField,
            entryBeanGetter = labelEntryGetter,
            keyField = titleKeyField,
            textField = titleTextField,
            viewTypeField = titleViewTypeField,
            setViewType = titleSetViewType,
            titleCtor = titleCtor,
            appLabelCtorEntry = appLabelCtor,
            entryFiveArgCtor = entryCtor5,
            entryFiveArgCtorParams = entryFiveArgCtorParams,
            clickTypeField = clickTypeField,
            entryFields = entryFieldMap,
        )
    }

    fun resolveToolProxy(core: PanelAutoMapCoreClasses): ToolProxyApi {
        val entryCls = core.entryCls
        val toolProxyCls = core.toolProxyCls
        var toolProxyOut = ToolProxyApi()
        if (toolProxyCls != null && entryCls != null) {
            val tCls: PanelDexClass = toolProxyCls
            val eCls: PanelDexClass = entryCls
            val toolFields = graph.fields(tCls)
            val singleton = toolFields.firstOrNull { it.isStatic && it.type == tCls.name }
            val singletonName = singleton?.name
            fun readsSingleton(m: PanelDexMethodInfo): Boolean =
                singletonName != null && graph.body(tCls, m).fields.any { f ->
                    f.read && f.isStatic && f.owner == tCls.name && f.name == singletonName
                }
            fun writesSingleton(m: PanelDexMethodInfo): Boolean =
                singletonName != null && graph.body(tCls, m).fields.any { f ->
                    !f.read && f.isStatic && f.owner == tCls.name && f.name == singletonName
                }
            val getInstance =
                graph.methods(tCls).firstOrNull { m ->
                    m.isStatic && !m.isAbstract && m.codeOff > 0 && m.params.isEmpty() &&
                        m.ret == tCls.name && readsSingleton(m) &&
                        !graph.body(tCls, m).news.contains(tCls.name)
                }
            val initInstance =
                graph.methods(tCls).firstOrNull { m ->
                    m.isStatic && !m.isAbstract && m.codeOff > 0 && m.params.isEmpty() &&
                        m.ret == tCls.name &&
                        graph.body(tCls, m).news.contains(tCls.name) &&
                        (singletonName == null || writesSingleton(m))
                }
            val getBeanCands =
                graph.methods(tCls).filter { m ->
                    !m.isStatic && !m.isAbstract && m.codeOff > 0 && m.params.size == 1 &&
                        m.params[0] == DESC_STRING && m.ret == eCls.name
                }
            val getBean = getBeanCands.singleOrNull()
            val helperName = coreRules.findToolHelperClass()?.name
            val loadCands = ArrayList<PanelDexMethodInfo>()
            if (helperName != null) {
                val helper: String = helperName
                for (m in graph.methods(tCls)) {
                    if (m.isStatic || m.isAbstract || m.codeOff <= 0) continue
                    if (!m.params.isEmpty() || m.ret != "V") continue
                    val b = graph.body(tCls, m)
                    if (b.calls.any { it.owner == helper } || b.fields.any { it.owner == helper }) {
                        loadCands.add(m)
                    }
                }
            }
            toolProxyOut =
                ToolProxyApi(
                    singletonField = singleton?.let { graph.fieldSymbol(tCls, it) },
                    getInstance = getInstance?.let { graph.symbol(tCls, it) },
                    initInstance = initInstance?.let { graph.symbol(tCls, it) },
                    getBean = getBean?.let { graph.symbol(tCls, it) },
                    loadIfNeeded = loadCands.singleOrNull()?.let { graph.symbol(tCls, it) },
                )
        }
        return toolProxyOut
    }

    fun resolveLauncherProxy(core: PanelAutoMapCoreClasses, entryFieldMap: Map<String, String>): LauncherProxyApi {
        val entryCls = core.entryCls
        val launcherProxyCls = core.launcherProxyCls
        var launcherProxyOut = LauncherProxyApi()
        if (launcherProxyCls != null && entryCls != null) {
            val lCls: PanelDexClass = launcherProxyCls
            val eCls: PanelDexClass = entryCls
            val singleton = graph.fields(lCls).firstOrNull { it.isStatic && it.type == lCls.name }
            val launcherLoad = coreRules.resolveLauncherLoad(lCls)
            val loadCands = listOfNotNull(launcherLoad)
            val threeArg =
                graph.methods(lCls).filter { m ->
                    !m.isStatic && !m.isAbstract && m.codeOff > 0 && m.ret == eCls.name &&
                        m.params.size == 3 &&
                        m.params.count { it == DESC_STRING } == 2 &&
                        (m.params.count { it == "I" } == 1 || m.params.count { it == "Z" } == 1)
                }
            val createCands =
                threeArg.filter { m ->
                    // 创建路径会调用返回 EntryBean 的工厂方法；查找路径只扫描继承集合。
                    graph.body(lCls, m).calls.any { it.ret == eCls.name }
                }
            val createAdd = createCands.singleOrNull()
            val findCache = threeArg.filter { it !== createAdd }.singleOrNull()
            val findParams =
                resolveLauncherParams(lCls, findCache, eCls, entryFieldMap)
            var createParams =
                resolveLauncherParams(lCls, createAdd, eCls, entryFieldMap)
            if (createParams.isEmpty() && findParams.size == 3 &&
                createAdd != null && findCache != null && createAdd.params == findCache.params
            ) {
                createParams = findParams
            }
            launcherProxyOut =
                LauncherProxyApi(
                    singletonField = singleton?.let { graph.fieldSymbol(lCls, it) },
                    loadAllIfNeeded = loadCands.singleOrNull()?.let { graph.symbol(lCls, it) },
                    findInCache = findCache?.let { graph.symbol(lCls, it) },
                    createAndAdd = createAdd?.let { graph.symbol(lCls, it) },
                    findParams = findParams,
                    createParams = createParams,
                )
        }
        return launcherProxyOut
    }

    fun resolveUserListAdapter(core: PanelAutoMapCoreClasses): UserListAdapterApi {
        val userListAdapterCls = core.userListAdapterCls
        var userListAdapterOut = UserListAdapterApi()
        if (userListAdapterCls != null) {
            val uCls: PanelDexClass = userListAdapterCls
            val listCands =
                graph.fields(uCls).filter { f -> !f.isStatic && f.type == DESC_LIST }
            val getItemCount =
                graph.methods(uCls).firstOrNull { m ->
                    m.name == "getItemCount" && m.params.isEmpty() && m.ret == "I" && m.codeOff > 0
                }
            val readNames =
                if (getItemCount != null) {
                    graph.body(uCls, getItemCount).fields.filter { f ->
                        f.read && !f.isStatic && f.owner == uCls.name && f.type == DESC_LIST
                    }.map { it.name }.toSet()
                } else {
                    emptySet()
                }
            val picked =
                if (readNames.size == 1) {
                    listCands.firstOrNull { it.name == readNames.first() }
                } else {
                    listCands.singleOrNull()
                }
            userListAdapterOut =
                UserListAdapterApi(
                    dataField = picked?.let { graph.fieldSymbol(uCls, it) },
                )
        }
        return userListAdapterOut
    }

    /** EntryBean 5 参构造的参数语义；推断在 logic/PanelAutoMapRules。 */
    private fun resolveEntryCtorParams(entryCls: PanelDexClass, entryFields: Map<String, String>): List<String> =
        PanelAutoMapRules.entryCtorParams(
            entryMethods = graph.methods(entryCls),
            entryFields = entryFields,
            format = graph.format,
            readParamOrigins = { m -> PanelAutoMapCode.paramOrigins(entryCls, m) },
            readHierarchyNames = { graph.hierarchy(entryCls).map { it.name }.toSet() },
            readInsns = { m -> graph.insns(entryCls, m) },
        )

    /** LauncherAppProxy 查找 / 创建方法的参数语义；推断在 logic/PanelAutoMapRules。 */
    private fun resolveLauncherParams(
        launcher: PanelDexClass,
        m: PanelDexMethodInfo?,
        entryCls: PanelDexClass?,
        entryFields: Map<String, String>,
    ): List<String> {
        if (m == null || entryCls == null || entryFields.isEmpty()) return emptyList()
        return PanelAutoMapRules.launcherParams(
            m = m,
            entryFields = entryFields,
            format = graph.format,
            entryHierarchy = { graph.hierarchy(entryCls) },
            methods = { c -> graph.methods(c) },
            body = { c, gm -> graph.body(c, gm) },
            readParamOrigins = { PanelAutoMapCode.paramOrigins(launcher, m) },
            readInsns = { graph.insns(launcher, m) },
        )
    }
}

/**
 * 更多面板的侧边栏 dex 解析的状态与持有关系规则：面板主视图（PanelMainView）的状态类型与切换方法、
 * 视图数据处理器（ViewDataHandlerImpl）对主视图的持有与重建、用户面板视图（UserPanelView）的成员，
 * 以及搜索助手的搜索状态。
 */
internal class PanelAutoMapStateRules(private val graph: PanelAutoMapClassGraph) {

    /** 用户面板视图成员；全部应用面板视图的字段与读取方法用于宿主构造信息。 */
    internal class UserPanel(
        val bgColorGetter: PanelSymbol?,
        val recentFilesMethod: PanelSymbol?,
        val allPanelField: PanelField?,
        val allPanelGetter: PanelSymbol?,
    )

    /** 搜索助手的搜索状态读取方法与字段。 */
    internal class SearchState(val getter: PanelSymbol?, val field: PanelField?)

    fun resolveMainPanel(core: PanelAutoMapCoreClasses, newAllSite: Pair<PanelDexClass, PanelDexMethodInfo>?): MainPanelApi {
        val allPanelCls = core.allPanelCls
        val userCls = core.userCls
        val mainCls = core.mainCls
        var mainPanelGetter: PanelSymbol? = null
        var mainIsLeftGetter: PanelSymbol? = null
        var mainStateCandidates: List<String> = emptyList()
        var mainAllAppsState: String? = null
        if (mainCls != null) {
            val mainMethods = graph.methods(mainCls)
            val (mainStateType, mainStateGetter) = resolveMainState(mainCls, mainMethods)
            val userDesc = userCls?.name
            mainPanelGetter =
                mainMethods.firstOrNull { m ->
                    !m.isStatic && m.params.isEmpty() && m.codeOff > 0 &&
                        (userDesc == null || m.ret == userDesc) &&
                        graph.body(mainCls, m).fields.any { f -> f.read && f.owner == mainCls.name }
                }?.let { graph.symbol(mainCls, it) }
            if (newAllSite != null) {
                val sb = graph.body(newAllSite.first, newAllSite.second)
                val call = sb.calls.firstOrNull { c ->
                    c.owner == mainCls.name && c.params.isEmpty() && c.ret == DESC_Z
                }
                if (call != null) {
                    mainIsLeftGetter =
                        mainMethods.firstOrNull { m ->
                            m.name == call.name && m.params.isEmpty() && m.ret == DESC_Z
                        }?.let { graph.symbol(mainCls, it) }
                }
            }
            val stateTypeNow = mainStateType
            if (stateTypeNow != null && userCls != null && allPanelCls != null) {
                runCatching {
                    val stateNames = LinkedHashSet<String>()
                    for (m in graph.methods(userCls)) {
                        if (m.codeOff <= 0) continue
                        val b = graph.body(userCls, m)
                        val readStates =
                            b.fields
                                .filter { f -> f.read && (f.type == stateTypeNow || f.owner == stateTypeNow) }
                                .map { it.name }
                                .distinct()
                        if (readStates.size != 1) continue
                        val touchesAllPanel =
                            b.fields.any { f -> f.type == allPanelCls.name } ||
                                b.news.any { it == allPanelCls.name } ||
                                b.calls.any { c -> c.owner == allPanelCls.name }
                        val callsStateSetter =
                            b.calls.any { c ->
                                c.owner == mainCls.name && c.params.size == 1 &&
                                    c.params[0] == stateTypeNow && c.ret == "V"
                            }
                        if (touchesAllPanel && callsStateSetter) stateNames.add(readStates[0])
                    }
                    if (stateNames.size == 1) mainAllAppsState = stateNames.first()
                }.onFailure { graph.logWarn("PANEL_AUTOMAP_HOST_STATE_FAILED", it) }
            }
            if (mainAllAppsState == null && stateTypeNow != null && newAllSite != null) {
                runCatching {
                    val siteBody = graph.body(newAllSite.first, newAllSite.second)
                    val names =
                        siteBody.fields
                            .filter { f -> f.read && f.type == stateTypeNow }
                            .map { it.name }
                            .distinct()
                    if (names.size == 1) mainAllAppsState = names[0]
                }.onFailure { graph.logWarn("PANEL_AUTOMAP_HOST_STATE_FAILED", it) }
            }
            if (stateTypeNow != null) {
                val all =
                    mainMethods.filter { m ->
                        !m.isStatic && !m.isAbstract && !graph.isCtor(m.name) && m.params.size == 1 &&
                            m.params[0] == stateTypeNow && m.ret == "V"
                    }
                val complex =
                    all.filter { m ->
                        runCatching { graph.body(mainCls, m).fields.size > 1 }.getOrDefault(false)
                    }
                val accessors = all.filter { it !in complex }
                mainStateCandidates = (complex + accessors).map { it.name }.distinct()
            }
            return MainPanelApi(
                stateGetter = mainStateGetter,
                panelGetter = mainPanelGetter,
                isLeftGetter = mainIsLeftGetter,
                stateType = mainStateType,
                stateCandidates = mainStateCandidates,
                allAppsState = mainAllAppsState,
            )
        }
        return MainPanelApi()
    }

    /** 面板状态类型与读取它的方法：状态类型取按键分发方法里读取的、类型名以 $State 结尾的字段，取不到时取返回该类型的零参方法；读取方法优先取方法体读取该字段的方法。 */
    private fun resolveMainState(mainCls: PanelDexClass, mainMethods: List<PanelDexMethodInfo>): Pair<String?, PanelSymbol?> {
        var mainStateType: String? = null
        var mainStateFieldName: String? = null
        var mainStateGetter: PanelSymbol? = null
        val keyEventDesc = DESC_KEY_EVENT
            val keyDispatch =
                mainMethods.firstOrNull { m -> m.codeOff > 0 && m.params.contains(keyEventDesc) }
            if (keyDispatch != null) {
                val kb = graph.body(mainCls, keyDispatch)
                val sf = kb.fields.firstOrNull { f ->
                    f.read && f.owner == mainCls.name && f.type.endsWith("\$State;")
                }
                if (sf != null) {
                    mainStateFieldName = sf.name
                    mainStateType = sf.type
                }
            }
            if (mainStateType == null) {
                mainStateType =
                    mainMethods.firstOrNull { m ->
                        !m.isStatic && m.params.isEmpty() && m.ret.endsWith("\$State;")
                    }?.ret
            }
            if (mainStateFieldName != null) {
                mainStateGetter =
                    mainMethods.firstOrNull { m ->
                        !m.isStatic && m.params.isEmpty() && m.ret == mainStateType && m.codeOff > 0 &&
                            graph.body(mainCls, m).fields.any { f ->
                                f.read && f.owner == mainCls.name && f.name == mainStateFieldName
                            }
                    }?.let { graph.symbol(mainCls, it) }
            }
            if (mainStateGetter == null && mainStateType != null) {
                mainStateGetter =
                    mainMethods.firstOrNull { m ->
                        !m.isStatic && m.params.isEmpty() && m.ret == mainStateType
                    }?.let { graph.symbol(mainCls, it) }
            }
        return mainStateType to mainStateGetter
    }

    fun resolveViewDataHandler(core: PanelAutoMapCoreClasses): ViewDataHandlerApi {
        val vdhCls = core.vdhCls
        val mainCls = core.mainCls
        var vdhSingletonField: PanelField? = null
        var vdhPanelMainField: PanelField? = null
        var vdhPanelMainGetter: PanelSymbol? = null
        var vdhResidentField: PanelField? = null
        var vdhResidentGetter: PanelSymbol? = null
        var vdhShowPanel: PanelSymbol? = null
        var vdhStateType: String? = null
        var vdhPanelMainBuilder: PanelSymbol? = null
        if (vdhCls != null) {
            val vdhMethods = graph.methods(vdhCls)
            val vdhFields = graph.fields(vdhCls)
            vdhSingletonField =
                vdhFields.firstOrNull { it.isStatic && it.type == vdhCls.name }
                    ?.let { graph.fieldSymbol(vdhCls, it) }
            val mainDesc = mainCls?.name
            vdhPanelMainField =
                vdhFields.firstOrNull { it.isStatic && mainDesc != null && it.type == mainDesc }
                    ?.let { graph.fieldSymbol(vdhCls, it) }
            vdhPanelMainGetter =
                vdhMethods.firstOrNull { m ->
                    !m.isStatic && m.params.isEmpty() && mainDesc != null && m.ret == mainDesc
                }?.let { graph.symbol(vdhCls, it) }
            val residentDesc =
                vdhFields.firstOrNull { it.isStatic && it.type.endsWith("/IResidentProcessHandler;") }?.type
                    ?: graph.classes.values.firstOrNull { it.name.endsWith("/IResidentProcessHandler;") }?.name
            if (residentDesc != null) {
                vdhResidentField =
                    vdhFields.firstOrNull { it.isStatic && it.type == residentDesc }
                        ?.let { graph.fieldSymbol(vdhCls, it) }
                vdhResidentGetter =
                    vdhMethods.firstOrNull { m ->
                        !m.isStatic && m.params.isEmpty() && m.ret == residentDesc
                    }?.let { graph.symbol(vdhCls, it) }
            }
            val stateParam = vdhMethods.firstOrNull { m ->
                m.codeOff > 0 && m.ret == "Z" && m.params.size == 10 &&
                    m.params[0] == DESC_Z && m.params[1].endsWith("/SingleStateType;") &&
                    m.params[2] == "Ljava/lang/Float;" && m.params[3] == "Landroid/graphics/Rect;" &&
                    m.params[4] == "Ljava/lang/Integer;" && m.params[5] == "Ljava/lang/Float;" &&
                    m.params[6] == "Ljava/lang/Integer;" && m.params[7] == "Ljava/lang/Float;" &&
                    m.params[8] == "J" && m.params[9] == DESC_Z
            }?.let { m -> vdhStateType = m.params[1]; m }
            vdhShowPanel = stateParam?.let { graph.symbol(vdhCls, it) }
            if (mainDesc != null) {
                val panelFieldName = vdhPanelMainField?.name
                val builders =
                    vdhMethods.filter { m ->
                        m.codeOff > 0 && m.params.isEmpty() && m.ret == "V" &&
                            runCatching {
                                val b = graph.body(vdhCls, m)
                                b.news.any { it == mainDesc } &&
                                    (panelFieldName == null || b.fields.any { f ->
                                        !f.read && f.owner == vdhCls.name && f.name == panelFieldName
                                    })
                            }.getOrDefault(false)
                    }
                vdhPanelMainBuilder = builders.singleOrNull()?.let { graph.symbol(vdhCls, it) }
            }
        }
        return ViewDataHandlerApi(
            singletonField = vdhSingletonField,
            panelMainField = vdhPanelMainField,
            panelMainGetter = vdhPanelMainGetter,
            residentField = vdhResidentField,
            residentGetter = vdhResidentGetter,
            showPanel = vdhShowPanel,
            stateType = vdhStateType,
            panelMainBuilder = vdhPanelMainBuilder,
        )
    }

    fun resolveUserPanel(core: PanelAutoMapCoreClasses): UserPanel {
        val allPanelCls = core.allPanelCls
        val mainCls = core.mainCls
        val userCls = core.userCls
        val sizeCls = core.sizeCls
        var userBgColorGetter: PanelSymbol? = null
        var userRecentFiles: PanelSymbol? = null
        var userAllPanelField: PanelField? = null
        var userAllPanelGetter: PanelSymbol? = null
        if (userCls != null) {
            val userMethods = graph.methods(userCls)
            val userSimpleInt = HashSet<String>()
            for (m in userMethods) {
                if (m.isStatic || !m.params.isEmpty() || m.ret != "I" || m.codeOff <= 0) continue
                val b = graph.body(userCls, m)
                if (b.fields.size == 1) {
                    val f = b.fields[0]
                    if (f.read && !f.isStatic && f.owner == userCls.name && f.type == "I" && b.calls.isEmpty()) {
                        userSimpleInt.add(m.name)
                    }
                }
            }
            if (mainCls != null && sizeCls != null) {
                for (mm in graph.methods(mainCls)) {
                    if (mm.isStatic || mm.codeOff <= 0) continue
                    val b = graph.body(mainCls, mm)
                    if (!b.calls.any { it.owner == sizeCls.name }) continue
                    val hits =
                        b.calls.filter { it.owner == userCls.name && it.name in userSimpleInt }
                            .map { it.name }.distinct()
                    if (hits.size == 1) {
                        userBgColorGetter =
                            userMethods.firstOrNull { it.name == hits[0] }?.let { graph.symbol(userCls, it) }
                        break
                    }
                }
            }
            userRecentFiles =
                userMethods.firstOrNull { m ->
                    !m.isStatic && m.params.size == 1 && m.params[0] == DESC_Z && m.ret == "V" &&
                        m.codeOff > 0 && graph.body(userCls, m).constStrings.any { s ->
                            s.contains("enterRecentPanel") || s.contains("onRecentFileClick")
                        }
                }?.let { graph.symbol(userCls, it) }
            val allDesc = allPanelCls?.name
            if (allDesc != null) {
                userAllPanelField =
                    graph.fields(userCls).firstOrNull { it.type == allDesc }?.let { graph.fieldSymbol(userCls, it) }
                userAllPanelGetter =
                    userMethods.firstOrNull { m ->
                        !m.isStatic && m.params.isEmpty() && m.ret == allDesc
                    }?.let { graph.symbol(userCls, it) }
            }
        }
        return UserPanel(userBgColorGetter, userRecentFiles, userAllPanelField, userAllPanelGetter)
    }

    /** 搜索状态依赖面板主视图的按键分发方法，单独解析后并入搜索助手成员。 */
    fun resolveSearchState(core: PanelAutoMapCoreClasses): SearchState {
        val searchCls = core.searchCls
        val mainCls = core.mainCls
        val keyEventDesc = DESC_KEY_EVENT
        var searchStateGetter: PanelSymbol? = null
        var searchStateField: PanelField? = null
        if (searchCls != null && mainCls != null) {
            val keyDispatch =
                graph.methods(mainCls).firstOrNull { m -> m.codeOff > 0 && m.params.contains(keyEventDesc) }
            if (keyDispatch != null) {
                val kb = graph.body(mainCls, keyDispatch)
                val call =
                    kb.calls.firstOrNull { c ->
                        c.owner == searchCls.name && c.params.isEmpty() && c.ret == DESC_Z && !c.name.startsWith("<")
                    }
                if (call != null) {
                    val getter =
                        graph.methods(searchCls).firstOrNull { m ->
                            m.name == call.name && m.params.isEmpty() && m.ret == DESC_Z
                        }
                    if (getter != null) {
                        searchStateGetter = graph.symbol(searchCls, getter)
                        val f = graph.body(searchCls, getter).fields.firstOrNull { x ->
                            x.read && x.owner == searchCls.name && x.type == DESC_Z
                        }
                        if (f != null) {
                            searchStateField =
                                graph.fields(searchCls).firstOrNull { it.name == f.name && !it.isStatic }
                                    ?.let { graph.fieldSymbol(searchCls, it) }
                        }
                    }
                }
                if (searchStateField == null) {
                    val f = kb.fields.firstOrNull { x ->
                        x.read && x.owner == searchCls.name && x.type == DESC_Z
                    }
                    if (f != null) {
                        searchStateField =
                            graph.fields(searchCls).firstOrNull { it.name == f.name && !it.isStatic }
                                ?.let { graph.fieldSymbol(searchCls, it) }
                    }
                }
            }
        }
        return SearchState(searchStateGetter, searchStateField)
    }
}
