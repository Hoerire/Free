package io.github.hoerire.free.apps

import io.github.hoerire.free.logic.PanelAutoMapCode
import io.github.hoerire.free.logic.PanelAutoMapRules
import io.github.hoerire.free.logic.PanelDexClass
import io.github.hoerire.free.logic.PanelDexMethodInfo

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

