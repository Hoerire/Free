package io.github.hoerire.free.apps

import io.github.hoerire.free.logic.PanelDexClass
import io.github.hoerire.free.logic.PanelDexMethodInfo

/**
 * 更多面板的侧边栏 dex 解析的面板成员规则：数据分发器（AllAppDataHandlerImpl）、
 * 全部应用面板视图（AllAppPanelView）与搜索助手（SearchHelper）。
 *
 * 候选不唯一时不产出成员：结构上无法区分的两个方法里任选一个，挂钩会落到错误的方法上。
 */
internal class PanelAutoMapPanelRules(private val graph: PanelAutoMapClassGraph) {

    /** 数据分发器成员；订阅与退订方法另供搜索助手的加载入口规则使用。 */
    internal class DataHandler(
        val api: DataHandlerApi,
        val subscribe: PanelSymbol?,
        val unsubscribe: PanelSymbol?,
    )

    /** 搜索助手的取消搜索方法与数据列表来源。 */
    internal class SearchList(
        val cancelSearch: PanelSymbol?,
        val currentDataList: PanelSymbol?,
        val currentDataListDelegateField: PanelField?,
    )

    /** 搜索助手的加载与退订入口。 */
    internal class SearchLoading(
        val appDataHandlerGetter: PanelSymbol?,
        val appDataHandlerDelegateField: PanelField?,
        val loadData: PanelSymbol?,
        val stopLoadData: PanelSymbol?,
        val consumerField: PanelField?,
    )

    /** 全部应用面板视图的成员。 */
    internal class PanelView(
        val allAppAdapter: PanelSymbol?,
        val searchHelper: PanelSymbol?,
        val directCtor: PanelSymbol?,
        val showAllPanel: PanelSymbol?,
    )

    fun resolveDataHandler(core: PanelAutoMapCoreClasses): DataHandler {
        val routerCls = core.routerCls
        val dataCls = core.dataCls
        val routerDisposableField =
            routerCls?.let { rc ->
                val all =
                    graph.fields(rc).filter { f ->
                        !f.isStatic &&
                            graph.classes[f.type]?.let { tc ->
                                graph.methods(tc).any { it.name == "dispose" && it.params.isEmpty() }
                            } == true
                    }
                val f = all.singleOrNull()
                if (f == null) null else graph.fieldSymbol(rc, f)
            }
        val routerSubscribe =
            routerCls?.let { rc ->
                val disposableName = routerDisposableField?.name
                val disposableType = routerDisposableField?.type
                val cands =
                    graph.methods(rc).filter { m ->
                        if (m.isStatic || m.codeOff <= 0 || m.params.size != 1 || m.ret != "V") return@filter false
                        if (disposableName == null) return@filter false
                        val b = graph.body(rc, m)
                        val writesDisposable = b.fields.any { f ->
                            !f.read && !f.isStatic && f.owner == rc.name && f.name == disposableName
                        }
                        // ColorOS 15 的退订方法同样带 1 个参数并写回 mDisposable=null，因此按是否调用 dispose 排除。
                        val disposes = disposableType != null && b.calls.any { call ->
                            call.owner == disposableType && call.name == "dispose" && call.params.isEmpty()
                        }
                        writesDisposable && b.calls.isNotEmpty() && !disposes
                    }
                if (cands.size == 1) graph.symbol(rc, cands[0]) else null
            }
        val routerUnsubscribe =
            routerCls?.let { rc ->
                val cands =
                    graph.methods(rc).filter { m ->
                        !m.isStatic && m.params.size <= 1 && m.ret == "V" && m.codeOff > 0 &&
                            graph.body(rc, m).calls.any { it.name == "dispose" && it.params.isEmpty() }
                    }
                if (cands.size == 1) graph.symbol(rc, cands[0]) else null
            }
        val clickDispatch =
            routerCls?.let { rc ->
                val labelDesc = dataCls?.name ?: return@let null
                val cands =
                    graph.methods(rc).filter { m ->
                        !m.isStatic && m.params.size == 2 && m.params[0] == labelDesc &&
                            m.params[1] == DESC_Z && m.ret == "V"
                    }
                if (cands.size == 1) graph.symbol(rc, cands[0]) else null
            }
        val dataHandlerOut =
            DataHandlerApi(
                subscribe = routerSubscribe,
                clickDispatch = clickDispatch,
                disposableField = routerDisposableField,
            )
        return DataHandler(dataHandlerOut, routerSubscribe, routerUnsubscribe)
    }

    fun resolvePanelView(core: PanelAutoMapCoreClasses): PanelView {
        val allPanelCls = core.allPanelCls
        val adapterCls = core.adapterCls
        val searchCls = core.searchCls
        val imageCls = core.imageCls
        val getAllAppAdapter =
            allPanelCls?.let { ac ->
                val adapterDesc = adapterCls?.name
                val zeroArg =
                    graph.methods(ac).filter { m ->
                        !m.isStatic && m.params.isEmpty() &&
                            (adapterDesc == null || m.ret == adapterDesc)
                    }
                val direct = zeroArg.singleOrNull()
                // ColorOS 15 没有零参 getAllAppAdapter；适配器由带 List/View 参数的唯一工厂方法创建。
                val factory =
                    if (direct == null && adapterDesc != null) {
                        graph.methods(ac).filter { m ->
                            !m.isStatic && !m.isAbstract && m.codeOff > 0 && m.params.isNotEmpty() &&
                                m.ret == adapterDesc
                        }.singleOrNull()
                    } else {
                        null
                    }
                (direct ?: factory)?.let { graph.symbol(ac, it) }
            }
        val getSearchHelper =
            allPanelCls?.let { ac ->
                val searchDesc = searchCls?.name
                val cands =
                    graph.methods(ac).filter { m ->
                        !m.isStatic && m.params.isEmpty() &&
                            (searchDesc == null || m.ret == searchDesc)
                    }
                if (cands.size == 1) graph.symbol(ac, cands[0]) else null
            }
        val directCtors =
            allPanelCls?.let { ac ->
                graph.methods(ac).filter { m ->
                    m.name == "<init>" && m.codeOff > 0 && m.params.contains(DESC_CONTEXT)
                }
            }.orEmpty()
        val directCtorMethod =
            directCtors.firstOrNull { it.params.size == 1 && it.params[0] == DESC_CONTEXT }
                ?: directCtors.firstOrNull { it.params.size == 2 && it.params[0] == DESC_CONTEXT }
        val directCtor = if (allPanelCls != null && directCtorMethod != null) graph.symbol(allPanelCls, directCtorMethod) else null
        val showAllPanel =
            allPanelCls?.let { ac ->
                val imageName = imageCls?.name
                val cands =
                    graph.methods(ac).filter { m ->
                        !m.isStatic && m.params.size == 1 && m.params[0] == DESC_Z && m.ret == "V" &&
                            m.codeOff > 0 &&
                            graph.body(ac, m).calls.any { call ->
                                imageName != null && call.owner == imageName
                            }
                    }
                if (cands.size == 1) graph.symbol(ac, cands[0]) else null
            }
        return PanelView(getAllAppAdapter, getSearchHelper, directCtor, showAllPanel)
    }

    /**
     * 数据列表来源：面板的适配器获取方法所调用的、SearchHelper 上的无参 List getter；
     * 该方法不调用 SearchHelper 时（ColorOS 15），回退为被本类 addAll 写入数据的无参 List getter。
     */
    fun resolveSearchList(core: PanelAutoMapCoreClasses, getAllAppAdapter: PanelSymbol?): SearchList {
        val allPanelCls = core.allPanelCls
        val searchCls = core.searchCls
        val searchViewField =
            searchCls?.let { sc ->
                val cands = graph.fields(sc).filter { f -> !f.isStatic && f.type.endsWith("/COUISearchBar;") }
                cands.singleOrNull()?.let { graph.fieldSymbol(sc, it) }
            }
        val cancelSearch =
            allPanelCls?.let { ac ->
                val searchDesc = searchCls?.name
                val searchBarType = searchViewField?.type
                if (searchDesc == null || searchBarType == null) {
                    null
                } else {
                    val cands =
                        graph.methods(ac).filter { m ->
                            if (m.codeOff <= 0 || graph.isCtor(m.name)) return@filter false
                            val b = graph.body(ac, m)
                            b.fields.any { f -> f.read && f.owner == ac.name && f.type == searchDesc } &&
                                b.calls.any { call -> call.owner == searchBarType }
                        }
                    if (cands.size == 1) graph.symbol(ac, cands[0]) else null
                }
            }
        val currentDataList =
            allPanelCls?.let { ac ->
                val getter = getAllAppAdapter?.let { sym ->
                    graph.findMethodExact(ac, sym.name, sym.params, sym.ret)
                }
                if (getter != null && searchCls != null) {
                    val names = graph.body(ac, getter).calls.filter { call ->
                        call.owner == searchCls.name && call.params.isEmpty() &&
                            call.ret == DESC_LIST && !call.name.startsWith("<")
                    }.map { it.name }.distinct()
                    if (names.size == 1) {
                        graph.methods(searchCls).firstOrNull { m ->
                            m.name == names[0] && m.params.isEmpty() && m.ret == DESC_LIST
                        }?.let { graph.symbol(searchCls, it) }
                    } else null
                } else null
            } ?: searchCls?.let { sc ->
                // ColorOS 15 的适配器工厂从参数接收 List，面板的适配器获取方法不调用 SearchHelper；
                // 回退为被本类 addAll 写入数据的那个无参 List getter（原始全量列表）。
                val listGetters =
                    graph.methods(sc).filter { m ->
                        !m.isStatic && !m.isAbstract && !graph.isCtor(m.name) && m.params.isEmpty() &&
                            m.ret == DESC_LIST && m.codeOff > 0
                    }
                val getterNames = listGetters.map { it.name }.toSet()
                val filled = LinkedHashSet<String>()
                for (m in graph.methods(sc)) {
                    if (m.codeOff <= 0) continue
                    val calls = graph.body(sc, m).calls
                    // 只有 addAll 才写入数据；只调用 clear 的方法是在切换搜索结果或清空视图。
                    val mutates = calls.any { call ->
                        call.owner == DESC_LIST && call.name == "addAll"
                    }
                    if (!mutates) continue
                    calls.filter { call ->
                        call.owner == sc.name && call.params.isEmpty() && call.ret == DESC_LIST &&
                            call.name in getterNames
                    }.forEach { call -> filled.add(call.name) }
                }
                filled.singleOrNull()?.let { name ->
                    listGetters.firstOrNull { it.name == name }?.let { graph.symbol(sc, it) }
                }
            }
        val currentDataListDelegateField =
            searchCls?.let { sc ->
                currentDataList?.let { sym ->
                    val m = graph.findMethodExact(sc, sym.name, sym.params, sym.ret) ?: return@let null
                    val f = graph.body(sc, m).fields.firstOrNull { x ->
                        x.read && x.owner == sc.name && graph.isLazyType(x.type)
                    }
                    if (f == null) null else graph.fields(sc).firstOrNull { it.name == f.name && !it.isStatic }?.let { graph.fieldSymbol(sc, it) }
                }
            }
        return SearchList(cancelSearch, currentDataList, currentDataListDelegateField)
    }

    /** 加载与退订入口：调用数据分发器订阅 / 退订方法的零参方法。 */
    fun resolveSearchLoading(core: PanelAutoMapCoreClasses, dataHandler: DataHandler): SearchLoading {
        val searchCls = core.searchCls
        val routerCls = core.routerCls
        val routerSubscribe = dataHandler.subscribe
        val routerUnsubscribe = dataHandler.unsubscribe
        val getAppDataHandler =
            searchCls?.let { sc ->
                val routerDesc = routerCls?.name
                graph.methods(sc).firstOrNull { m ->
                    !m.isStatic && m.params.isEmpty() && !graph.isCtor(m.name) &&
                        (routerDesc == null || m.ret == routerDesc)
                }?.let { graph.symbol(sc, it) }
            }
        var appDataHandlerDelegateField: PanelField? = null
        if (getAppDataHandler != null && searchCls != null) {
            val m = graph.findMethodExact(searchCls, getAppDataHandler.name, getAppDataHandler.params, getAppDataHandler.ret)
            if (m != null) {
                val f = graph.body(searchCls, m).fields.firstOrNull { x ->
                    x.read && x.owner == searchCls.name && graph.isLazyType(x.type)
                }
                if (f != null) {
                    appDataHandlerDelegateField =
                        graph.fields(searchCls).firstOrNull { it.name == f.name && !it.isStatic }?.let { graph.fieldSymbol(searchCls, it) }
                }
            }
        }
        val loadData =
            searchCls?.let { sc ->
                if (routerSubscribe == null) null else {
                    val subscribeSymbol = routerSubscribe
                    val routerDesc = routerCls?.name
                    val cands =
                        graph.methods(sc).filter { m ->
                            !m.isStatic && m.params.isEmpty() && m.ret == "V" && m.codeOff > 0 &&
                                graph.body(sc, m).calls.any { call ->
                                    call.owner == routerDesc && call.name == subscribeSymbol.name &&
                                        call.params.size == subscribeSymbol.params.size
                                }
                        }
                    if (cands.size == 1) graph.symbol(sc, cands[0]) else null
                }
            }
        val stopLoadData =
            searchCls?.let { sc ->
                if (routerUnsubscribe == null) null else {
                    val unsubscribeSymbol = routerUnsubscribe
                    val routerDesc = routerCls?.name
                    val cands =
                        graph.methods(sc).filter { m ->
                            !m.isStatic && m.params.isEmpty() && m.ret == "V" && m.codeOff > 0 &&
                                graph.body(sc, m).calls.any { call ->
                                    call.owner == routerDesc && call.name == unsubscribeSymbol.name
                                }
                        }
                    if (cands.size == 1) graph.symbol(sc, cands[0]) else null
                }
            }
        val consumerField =
            searchCls?.let { sc ->
                val subscribe = routerSubscribe ?: return@let null
                val paramType = subscribe.params.firstOrNull() ?: return@let null
                if (paramType == DESC_OBJECT) null
                else {
                    val cands = graph.fields(sc).filter { f -> !f.isStatic && f.type == paramType }
                    if (cands.size == 1) graph.fieldSymbol(sc, cands[0]) else null
                }
            }
        return SearchLoading(getAppDataHandler, appDataHandlerDelegateField, loadData, stopLoadData, consumerField)
    }
}

/**
 * 更多面板的侧边栏 dex 解析的适配器规则（AllAppRecyclerAdapter 及其超类链）：
 * 数据字段、点击回调字段、观察者类型，以及 RecyclerView.Adapter 的数据通知方法。
 */
internal class PanelAutoMapAdapterRules(private val graph: PanelAutoMapClassGraph) {

    /** 适配器回调字段 → Holder 中同类型字段的对应关系。 */
    private class CallbackMapping(val adapterField: String, val holderClass: String, val holderField: String)

    /** 适配器的数据字段与创建 ViewHolder 的方法。 */
    private class AdapterData(val dataField: PanelField?, val onCreateVH: PanelDexMethodInfo?)

    /** 超类链上的数据通知方法。 */
    private class NotifySymbols(
        val notifyChanged: PanelSymbol?,
        val notifyRangeInserted: PanelSymbol?,
        val registerObserver: PanelSymbol?,
        val all: List<PanelSymbol>,
    )

    fun resolveAdapter(core: PanelAutoMapCoreClasses): AdapterApi {
        val data = resolveAdapterData(core)
        val itemClickField = resolveItemClickField(core, data.dataField, data.onCreateVH)
        val observerInfo = resolveObserver(core)
        val notify = resolveNotifySymbols(core)
        return AdapterApi(
            dataField = data.dataField,
            itemClickField = itemClickField,
            observerClass = observerInfo?.first,
            observerOnChanged = observerInfo?.second,
            observerOnItemRangeInserted = observerInfo?.third,
            notifyDataSetChanged = notify.notifyChanged,
            notifyItemRangeInserted = notify.notifyRangeInserted,
            registerAdapterDataObserver = notify.registerObserver,
            notifyMethods = notify.all,
        )
    }

    private fun resolveAdapterData(core: PanelAutoMapCoreClasses): AdapterData {
        val adapterCls = core.adapterCls
        val adapterDataField =
            adapterCls?.let { ac ->
                val cands = graph.fields(ac).filter { f -> !f.isStatic && f.type == DESC_LIST }
                if (cands.size == 1) {
                    graph.fieldSymbol(ac, cands[0])
                } else {
                    val getItemCount = graph.methods(ac).firstOrNull { it.name == "getItemCount" && it.params.isEmpty() }
                    val readNames =
                        getItemCount?.let { graph.body(ac, it).fields.filter { f -> f.read && f.owner == ac.name }.map { it.name } }.orEmpty()
                    cands.firstOrNull { it.name in readNames }?.let { graph.fieldSymbol(ac, it) }
                }
            }
        val onCreateVH =
            adapterCls?.let { ac ->
                val cands =
                    graph.methods(ac).filter { m ->
                        !m.isStatic && m.params.size == 2 && m.params[0] == DESC_VIEW_GROUP &&
                            m.params[1] == "I" && m.codeOff > 0 && m.ret != "V"
                    }
                // ColorOS 15 同时保留 bridge(返回基类) 与真实实现(返回具体 Holder)，排除 synthetic/bridge。
                cands.filter { m -> (m.flags and 0x1040) == 0 }.singleOrNull() ?: cands.singleOrNull()
            }
        return AdapterData(adapterDataField, onCreateVH)
    }

    /** 点击回调字段；取不到数据字段或创建方法时不产出。 */
    private fun resolveItemClickField(
        core: PanelAutoMapCoreClasses,
        adapterDataField: PanelField?,
        onCreateVH: PanelDexMethodInfo?,
    ): PanelField? {
        val adapterCls = core.adapterCls
        var itemClickField: PanelField? = null
        runCatching {
            val ac = adapterCls ?: return@runCatching
            val creating = onCreateVH ?: return@runCatching
            if (adapterDataField == null) return@runCatching
            val cbFields = graph.fields(ac).filter { !it.isStatic && graph.isFuncInterface(it.type, 2) }.map { it.name }.toSet()
            val adapterFieldType = graph.fields(ac).associate { it.name to it.type }

            fun typeMatches(af: String, holderOwner: String, holderField: String): Boolean {
                val hf = graph.fields(graph.cls(holderOwner)).firstOrNull { it.name == holderField } ?: return false
                return hf.type == adapterFieldType[af]
            }

            val mappings = ArrayList<CallbackMapping>()
            val regMap = HashMap<Int, String>()
            for (it in graph.insns(ac, creating)) {
                when (it.op) {
                    0x07, 0x01, 0x04, 0x02, 0x05, 0x08 -> {
                        val dst = it.dst
                        val src = it.srcReg
                        if (dst != null) {
                            if (src != null && regMap.containsKey(src)) regMap[dst] = regMap.getValue(src)
                            else regMap.remove(dst)
                        }
                    }
                }
                if (it.op in 0x0a..0x0d || it.op in 0x12..0x15) {
                    it.dst?.let { regMap.remove(it) }
                }
                val f = it.field
                val ref = it.ref
                if (f != null) {
                    val read = it.op <= 0x58 || it.op in 0x60..0x66
                    val isStatic = it.op >= 0x60
                    if (read && !isStatic) {
                        val dst = it.dst
                        if (dst != null) {
                            if (f.owner == ac.name && f.name in cbFields) regMap[dst] = f.name
                            else regMap.remove(dst)
                        }
                    } else if (!read && !isStatic) {
                        val af = it.dst?.let { regMap[it] }
                        if (af != null && af in cbFields && f.owner != ac.name && typeMatches(af, f.owner, f.name)) {
                            mappings.add(CallbackMapping(af, f.owner, f.name))
                        }
                    }
                } else if (ref != null && ref.owner != ac.name && ref.owner != DESC_OBJECT && it.argRegs != null) {
                    val oc = graph.cls(ref.owner)
                    if (oc != null) {
                        val callee = graph.methods(oc).firstOrNull { x ->
                            x.name == ref.name && x.params == ref.params && x.ret == ref.ret
                        }
                        if (callee != null) {
                            val calleeBody = graph.body(oc, callee)
                            for (i in 1 until it.argRegs.size) {
                                val af = regMap[it.argRegs[i]] ?: continue
                                if (af !in cbFields) continue
                                for (cf in calleeBody.fields) {
                                    if (!cf.read && !cf.isStatic && cf.owner == ref.owner &&
                                        typeMatches(af, ref.owner, cf.name)
                                    ) {
                                        mappings.add(CallbackMapping(af, ref.owner, cf.name))
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 点击回调的判别：Holder 中调用 Function2 且返回 V 的方法所读的回调字段即 itemClick。
            val holderClickFields = HashMap<String, String?>()
            for (m in mappings.map { it.holderClass }.distinct()) {
                val hc = graph.cls(m) ?: continue
                var clickField: String? = null
                for (hm in graph.methods(hc)) {
                    if (hm.codeOff <= 0) continue
                    val hb = graph.body(hc, hm)
                    if (!hb.calls.any { x -> x.name == "invoke" && x.params.size == 2 }) continue
                    val hf = hb.fields.firstOrNull { x ->
                        x.read && x.owner == hc.name && graph.isFuncInterface(x.type, 2)
                    } ?: continue
                    if (hm.ret == "V") clickField = hf.name
                }
                holderClickFields[hc.name] = clickField
            }
            fun pick(predicate: (CallbackMapping) -> Boolean): String? {
                val hit = mappings.filter(predicate)
                if (hit.isEmpty()) return null
                val names = hit.map { it.adapterField }.distinct()
                return if (names.size == 1) names[0] else null
            }
            val clickAdapterField =
                pick { mp ->
                    val click = holderClickFields[mp.holderClass] ?: return@pick false
                    mp.holderField == click
                }
            fun findAdapterField(name: String?): PanelField? =
                name?.let { n -> graph.fields(ac).firstOrNull { it.name == n && !it.isStatic }?.let { graph.fieldSymbol(ac, it) } }
            itemClickField = findAdapterField(clickAdapterField)
        }.onFailure { graph.logWarn("PANEL_AUTOMAP_RULE_ADAPTER_CALLBACKS_FAILED", it) }
        return itemClickField
    }

    /** 观察者回调：从 notifyDataSetChanged / notifyItemRangeInserted 出发沿调用链找到的、作用在观察者类型上的方法名。 */
    private fun resolveObserver(core: PanelAutoMapCoreClasses): Triple<String?, String?, String?>? {
        val adapterCls = core.adapterCls
        return adapterCls?.let { ac ->
            val chain = graph.hierarchy(ac).drop(1)
            val registerM = chain.asSequence().mapNotNull { c ->
                graph.methods(c).firstOrNull { m -> m.name == "registerAdapterDataObserver" && m.params.size == 1 && m.ret == "V" }
            }.firstOrNull()
            val observerDesc = registerM?.params?.firstOrNull()
            val notifyCls = chain.firstOrNull { c ->
                graph.methods(c).any { m -> m.name == "notifyDataSetChanged" && m.params.isEmpty() && m.ret == "V" }
            }
            fun resolveObserverTarget(notifyName: String): String? {
                if (observerDesc == null || notifyCls == null) return null
                val startM =
                    graph.methods(notifyCls).firstOrNull { m -> m.name == notifyName && m.params.size == 2 && m.ret == "V" }
                        ?: graph.methods(notifyCls).firstOrNull { m -> m.name == notifyName && m.params.isEmpty() && m.ret == "V" }
                        ?: return null
                val queue = java.util.ArrayDeque<Triple<PanelDexClass, PanelDexMethodInfo, Int>>()
                queue.add(Triple(notifyCls, startM, 0))
                val seen = HashSet<String>()
                while (queue.isNotEmpty()) {
                    val node = queue.removeFirst()
                    val nodeClass = node.first
                    val nodeMethod = node.second
                    val nodeDepth = node.third
                    if (nodeDepth > 4) continue
                    val key = nodeClass.name + "#" + nodeMethod.name + "(" + nodeMethod.params.joinToString(",") + ")" + nodeMethod.ret
                    if (!seen.add(key)) continue
                    val b = graph.body(nodeClass, nodeMethod)
                    for (call in b.calls) {
                        if (call.owner == observerDesc) return call.name
                        if (call.owner.startsWith("Ljava/")) continue
                        val tc = graph.cls(call.owner) ?: continue
                        val tm = graph.methods(tc).firstOrNull { x ->
                            x.name == call.name && x.params == call.params && x.ret == call.ret
                        } ?: continue
                        if (tm.codeOff > 0) queue.add(Triple(tc, tm, nodeDepth + 1))
                    }
                }
                return null
            }
            Triple(observerDesc, resolveObserverTarget("notifyDataSetChanged"), resolveObserverTarget("notifyItemRangeInserted"))
        }
    }

    private fun resolveNotifySymbols(core: PanelAutoMapCoreClasses): NotifySymbols {
        val adapterCls = core.adapterCls
        val adapterSuperChain = adapterCls?.let { graph.hierarchy(it).drop(1) }.orEmpty()
        var notifyOwner: PanelDexClass? = null
        var notifyInfo: PanelDexMethodInfo? = null
        var registerOwner: PanelDexClass? = null
        var registerInfo: PanelDexMethodInfo? = null
        var rangeOwner: PanelDexClass? = null
        var rangeInfo: PanelDexMethodInfo? = null
        for (chainCls in adapterSuperChain) {
            if (notifyInfo == null) {
                val m = graph.methods(chainCls).firstOrNull { it.name == "notifyDataSetChanged" && it.params.isEmpty() && it.ret == "V" }
                if (m != null) {
                    notifyOwner = chainCls
                    notifyInfo = m
                }
            }
            if (rangeInfo == null) {
                val m = graph.methods(chainCls).firstOrNull { m ->
                    m.name == "notifyItemRangeInserted" && m.params.size == 2 &&
                        m.params[0] == "I" && m.params[1] == "I" && m.ret == "V"
                }
                if (m != null) {
                    rangeOwner = chainCls
                    rangeInfo = m
                }
            }
            if (registerInfo == null) {
                val m = graph.methods(chainCls).firstOrNull { it.name == "registerAdapterDataObserver" && it.params.size == 1 && it.ret == "V" }
                if (m != null) {
                    registerOwner = chainCls
                    registerInfo = m
                }
            }
        }
        val notifyMethodSymbols = ArrayList<PanelSymbol>()
        val seenNotify = HashSet<String>()
        for (chainCls in adapterSuperChain) {
            for (m in graph.methods(chainCls)) {
                if (m.isStatic || m.isAbstract || graph.isCtor(m.name)) continue
                if (!m.name.startsWith("notify") || m.ret != "V" || m.codeOff <= 0) continue
                val sym = graph.symbol(chainCls, m)
                val key = sym.owner + "#" + sym.name + sym.params.joinToString(",")
                if (seenNotify.add(key)) notifyMethodSymbols.add(sym)
            }
        }
        val notifySymbol = if (notifyOwner != null && notifyInfo != null) graph.symbol(notifyOwner, notifyInfo) else null
        val rangeSymbol = if (rangeOwner != null && rangeInfo != null) graph.symbol(rangeOwner, rangeInfo) else null
        val registerSymbol = if (registerOwner != null && registerInfo != null) graph.symbol(registerOwner, registerInfo) else null
        return NotifySymbols(notifySymbol, rangeSymbol, registerSymbol, notifyMethodSymbols)
    }
}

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
