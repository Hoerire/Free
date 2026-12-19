package io.github.hoerire.free.apps

import io.github.hoerire.free.logic.PanelDexClass
import io.github.hoerire.free.logic.PanelDexMethodInfo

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

