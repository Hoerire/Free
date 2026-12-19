package io.github.hoerire.free.apps

import android.util.Log
import io.github.hoerire.free.logic.PanelAutoMapDex
import io.github.hoerire.free.logic.PanelAutoMapDexFormat
import io.github.hoerire.free.logic.PanelAutoMapException
import io.github.hoerire.free.logic.PanelDexClass
import java.io.File

/**
 * 更多面板的侧边栏 dex 解析的入口：解出侧边栏 APK 里「更多」面板相关类的成员，产出 [PanelAutoMapResult]。
 *
 * 结果按进程只解析一次并缓存，失败同样被记住：宿主 APK 缺失或损坏时，不在每次读取时重复解析。
 * 成员名全部来自结构证据（类路径、签名、字段类型、字节码与常量），不按业务方法名兜底；
 * 宿主升级后证据对不上时结果为空，而不是指向错误的成员。
 *
 * 解码与纯判断在 logic/PanelAutoMap*，规则按职责分布在 PanelAutoMap*Rules，本对象只负责入口、缓存与编排。
 */
internal object PanelAutoMap {
    private const val TAG = "FreePanelAutoMap"

    /** dex 格式常量：指令宽度表与描述符和侧边栏入口解析共用，统一取自 DexAutoMapConstants。 */
    private val format =
        PanelAutoMapDexFormat(
            insnWidth = DexAutoMapConstants.INSN_WIDTH,
            stringDescriptor = DexAutoMapConstants.DESC_STRING,
            objectDescriptor = DexAutoMapConstants.DESC_OBJECT,
            collectionTypes = DexAutoMapConstants.COLLECTION_TYPES,
        )

    @Volatile
    private var cached: PanelAutoMapResult? = null

    @Volatile
    private var failed = false

    private val lock = Any()

    @Volatile
    private var pendingReason: String? = null

    fun resolvePaths(paths: List<String>): PanelAutoMapResult? {
        cached?.let { return it }
        synchronized(lock) {
            cached?.let { return it }
            if (failed) return null
            val cleanPaths = paths.filter { it.isNotBlank() }.distinct()
            if (cleanPaths.isEmpty()) {
                fail("NO_APK")
                return null
            }
            val result =
                try {
                    parseApks(cleanPaths)
                } catch (caught: PanelAutoMapException) {
                    logWarn("PANEL_AUTOMAP_PARSE_FAILED_" + caught.reason, caught)
                    null.also { pendingReason = caught.reason }
                } catch (caught: Throwable) {
                    logWarn("PANEL_AUTOMAP_PARSE_FAILED", caught)
                    null.also { pendingReason = caught.javaClass.simpleName.ifBlank { "EXCEPTION" } }
                }
            if (result == null) {
                fail(pendingReason ?: "UNKNOWN")
                return null
            }
            cached = result
            val code = "PANEL_AUTOMAP_OK_" + result.summary()
            logInfo(code)
            moduleWarn(code)
            return result
        }
    }

    private fun logWarn(message: String, throwable: Throwable? = null) {
        runCatching { Log.w(TAG, message, throwable) }
    }

    private fun logInfo(message: String) {
        runCatching { Log.i(TAG, message) }
    }

    private fun moduleWarn(code: String) {
        runCatching { io.github.hoerire.free.log.ModuleLog.warn(code, null) }
    }

    private fun fail(reason: String) {
        failed = true
        val code = "PANEL_AUTOMAP_FAILED_" + reason.take(96)
        logWarn(code)
        moduleWarn(code)
    }

    private fun parseApks(paths: List<String>): PanelAutoMapResult? {
        val classes = LinkedHashMap<String, PanelDexClass>(4096)
        var lastError: Throwable? = null
        for (path in paths) {
            val dexBytesList =
                try {
                    PanelAutoMapDexSource.readEntries(path)
                } catch (caught: Throwable) {
                    lastError = caught
                    logWarn("PANEL_AUTOMAP_APK_FAILED_" + File(path).name, caught)
                    emptyList()
                }
            for (bytes in dexBytesList) {
                try {
                    val dex = PanelAutoMapDex.parse(bytes)
                    for (def in dex) {
                        if (!classes.containsKey(def.name)) classes[def.name] = def
                    }
                } catch (caught: Throwable) {
                    lastError = caught
                    logWarn("PANEL_AUTOMAP_DEX_FAILED", caught)
                }
            }
        }
        if (classes.isEmpty()) {
            throw PanelAutoMapException(lastError?.let { it.javaClass.simpleName.ifBlank { "NO_DEX" } } ?: "NO_DEX")
        }
        return PanelAutoMapClassGraph(classes, format, ::logWarn).buildResult()
    }

    /**
     * 更多面板的侧边栏 dex 解析的编排：按固定顺序执行各组规则并组装 [PanelAutoMapResult]。
     * 顺序即日志码的输出先后，调整顺序会改变 PANEL_AUTOMAP_RULE_* 与 PANEL_AUTOMAP_HOST_* 日志的次序。
     */
    private fun PanelAutoMapClassGraph.buildResult(): PanelAutoMapResult {
        val coreRules = PanelAutoMapCoreRules(this)
        val entryRules = PanelAutoMapEntryRules(this, coreRules)
        val panelRules = PanelAutoMapPanelRules(this)
        val adapterRules = PanelAutoMapAdapterRules(this)
        val hostRules = PanelAutoMapHostRules(this)
        val stateRules = PanelAutoMapStateRules(this)
        val core = coreRules.resolveCoreClasses()
        val classesOut = core.out
        val entryFieldMap = entryRules.resolveEntryFields(core)
        val dataHandler = panelRules.resolveDataHandler(core)
        val dataHandlerOut = dataHandler.api
        val panelView = panelRules.resolvePanelView(core)
        val searchList = panelRules.resolveSearchList(core, panelView.allAppAdapter)
        val searchLoading = panelRules.resolveSearchLoading(core, dataHandler)
        val adapterOut = adapterRules.resolveAdapter(core)
        val hostSites = hostRules.resolveHostSites(core, searchLoading.appDataHandlerDelegateField, dataHandler.subscribe)
        val mainPanel = stateRules.resolveMainPanel(core, hostSites.newAllSite)
        val viewDataHandler = stateRules.resolveViewDataHandler(core)
        val userPanel = stateRules.resolveUserPanel(core)
        val labels = entryRules.resolveLabels(core, entryFieldMap)
        val toolProxyOut = entryRules.resolveToolProxy(core)
        val launcherProxyOut = entryRules.resolveLauncherProxy(core, entryFieldMap)
        val userListAdapterOut = entryRules.resolveUserListAdapter(core)
        val hostShowGuardField = hostRules.resolveShowGuard(core, hostSites.newAllSite)
        val searchState = stateRules.resolveSearchState(core)
        val constructionOut =
            PanelConstruction(
                directCtor = panelView.directCtor,
                hostFactory = hostSites.hostFactory,
                hostCtor = hostSites.hostCtor,
                hostAllPanelField = userPanel.allPanelField,
                hostAllPanelGetter = userPanel.allPanelGetter,
                hostShowGuardField = hostShowGuardField,
            )
        val panelOut =
            PanelViewApi(
                allAppAdapter = panelView.allAppAdapter,
                searchHelper = panelView.searchHelper,
                showAllPanel = panelView.showAllPanel,
                cancelSearch = searchList.cancelSearch,
            )
        val searchOut =
            SearchApi(
                currentDataList = searchList.currentDataList,
                currentDataListDelegateField = searchList.currentDataListDelegateField,
                appDataHandlerGetter = searchLoading.appDataHandlerGetter,
                appDataHandlerDelegateField = hostSites.appDataHandlerDelegateField,
                loadData = searchLoading.loadData,
                stopLoadData = searchLoading.stopLoadData,
                searchStateGetter = null,
                searchStateField = null,
                consumerField = searchLoading.consumerField,
            )
        val finalSearchOut = searchOut.copy(searchStateGetter = searchState.getter, searchStateField = searchState.field)
        return PanelAutoMapResult(
            classes = classesOut,
            construction = constructionOut,
            panel = panelOut,
            search = finalSearchOut,
            adapter = adapterOut,
            dataHandler = dataHandlerOut,
            viewDataHandler = viewDataHandler,
            mainPanel = mainPanel,
            userPanel = UserPanelApi(bgColorGetter = userPanel.bgColorGetter, recentFilesMethod = userPanel.recentFilesMethod),
            labels = labels,
            toolProxy = toolProxyOut,
            launcherProxy = launcherProxyOut,
            userListAdapter = userListAdapterOut,
        )
    }
}

