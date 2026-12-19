package io.github.hoerire.free.apps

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

