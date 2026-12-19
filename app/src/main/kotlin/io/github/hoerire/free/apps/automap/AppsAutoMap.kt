package io.github.hoerire.free.apps.automap

import android.util.Log
import io.github.hoerire.free.logic.sidebar.PanelAutoMapDex
import io.github.hoerire.free.logic.sidebar.PanelAutoMapDexFormat
import io.github.hoerire.free.logic.sidebar.AutoMapException
import io.github.hoerire.free.logic.sidebar.PanelDexClass
import java.io.File
import java.io.ByteArrayOutputStream
import java.util.zip.ZipFile
import io.github.hoerire.free.logic.sidebar.PanelAutoMapRules
import io.github.hoerire.free.logic.sidebar.PanelAutoMapCode
import io.github.hoerire.free.logic.sidebar.PanelDexBody
import io.github.hoerire.free.logic.sidebar.PanelDexFieldInfo
import io.github.hoerire.free.logic.sidebar.PanelDexInsn
import io.github.hoerire.free.logic.sidebar.PanelDexMethodInfo
import java.util.IdentityHashMap
import android.content.Context
import android.content.pm.PackageManager
import io.github.hoerire.free.config.KnownPackages
import io.github.hoerire.free.logic.sidebar.SidebarAutoMapDex
import io.github.hoerire.free.logic.sidebar.SidebarAutoMapDexFormat
import io.github.hoerire.free.logic.sidebar.SidebarAutoMapStructure
import io.github.hoerire.free.logic.sidebar.SidebarDexClass
import io.github.hoerire.free.logic.sidebar.SidebarStructure
import io.github.hoerire.free.logic.sidebar.SidebarAutoMapCode
import io.github.hoerire.free.logic.sidebar.SidebarDexBody
import io.github.hoerire.free.logic.sidebar.SidebarDexMethodInfo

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
                } catch (caught: AutoMapException) {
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
            throw AutoMapException(lastError?.let { it.javaClass.simpleName.ifBlank { "NO_DEX" } } ?: "NO_DEX")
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

/**
 * 「更多」面板（[PanelAutoMap]）与侧边栏（[SidebarAutoMap]）的 APK/dex 结构解析共用常量表。
 *
 * 两边解析的是同一套 dex 格式与侧边栏 EntryBean Parcel 结构，分别复制则调整时需改多处；
 * 统一收口到这里，调整上限、描述符或字段语义时只需改一处（纯 JVM，可在单测中校验）。
 */
internal object DexAutoMapConstants {
    /** 单个 APK 允许读入的全部 dex 字节上限。 */
    const val MAX_DEX_BYTES = 128 * 1024 * 1024

    /** 每个 APK 最多读取的 classes*.dex 数量。 */
    const val MAX_DEX_FILES = 32

    const val DESC_CONTEXT = "Landroid/content/Context;"
    const val DESC_STRING = "Ljava/lang/String;"
    const val DESC_OBJECT = "Ljava/lang/Object;"

    /** classes.dex / classes2.dex … 的入口名模式与排序。 */
    val DEX_ENTRY = Regex("^classes\\d*\\.dex$")

    fun dexOrder(name: String): Int =
        if (name == "classes.dex") {
            1
        } else {
            name.removePrefix("classes").removeSuffix(".dex").toIntOrNull() ?: Int.MAX_VALUE
        }

    val COLLECTION_TYPES: Set<String> =
        setOf(
            "Ljava/util/List;",
            "Ljava/util/Collection;",
            "Ljava/util/concurrent/CopyOnWriteArrayList;",
            "Ljava/util/ArrayList;",
        )

    /** 侧边栏 EntryBean Parcelable 字段的语义顺序（下标与 PARCEL_TYPES 一一对应）。 */
    val PARCEL_SEMANTICS: List<String> =
        listOf(
            "alias",
            "label",
            "iconRes",
            "lottieAsset",
            "lottieNight",
            "lottieScale",
            "type",
            "pkg",
            "activity",
            "recommendOrder",
            "category",
            "isZoomWindow",
            "isHidden",
            "mutiUserId",
            "isZoomCloneEnable",
            "intentString",
            "lastVisibleTimeMs",
        )

    /** EntryBean Parcelable 17 个字段的类型描述符，与 PARCEL_SEMANTICS 对齐。 */
    val PARCEL_TYPES: List<String> =
        listOf(
            "Ljava/lang/String;",
            "Ljava/lang/String;",
            "I",
            "Ljava/lang/String;",
            "Ljava/lang/String;",
            "F",
            "I",
            "Ljava/lang/String;",
            "Ljava/lang/String;",
            "J",
            "I",
            "Z",
            "Z",
            "I",
            "Z",
            "Ljava/lang/String;",
            "J",
        )

    /**
     * ColorOS 15（侧边栏 15.5.7 实证）的 EntryBean Parcel 字段顺序。
     * ItemBean 多一个 mIconLink；EntryBean 用布尔 mIsCloned 代替 mutiUserId /
     * isZoomCloneEnable / lastVisibleTimeMs，并多出 mExtraData；mIsCloned 在
     * writeToParcel 里按两个位置各写一次。
     */
    val LEGACY_PARCEL_SEMANTICS: List<String> =
        listOf(
            "alias",
            "label",
            "iconRes",
            "iconLink",
            "lottieAsset",
            "lottieNight",
            "lottieScale",
            "type",
            "pkg",
            "activity",
            "isCloned",
            "recommendOrder",
            "category",
            "isZoomWindow",
            "isHidden",
            "isZoomCloneEnable",
            "extraData",
            "intentString",
        )

    /** ColorOS 15 EntryBean Parcelable 18 次读取的类型序列，与 LEGACY_PARCEL_SEMANTICS 对齐。 */
    val LEGACY_PARCEL_TYPES: List<String> =
        listOf(
            "Ljava/lang/String;",
            "Ljava/lang/String;",
            "I",
            "Ljava/lang/String;",
            "Ljava/lang/String;",
            "Ljava/lang/String;",
            "F",
            "I",
            "Ljava/lang/String;",
            "Ljava/lang/String;",
            "Z",
            "J",
            "I",
            "Z",
            "Z",
            "Z",
            "Ljava/lang/String;",
            "Ljava/lang/String;",
        )

    class ParcelSchema(val semantics: List<String>, val types: List<String>)

    /** 已知的 EntryBean writeToParcel 字段读取形态；按完整类型序列匹配，不依赖版本号。 */
    val PARCEL_SCHEMAS: List<ParcelSchema> =
        listOf(
            ParcelSchema(PARCEL_SEMANTICS, PARCEL_TYPES),
            ParcelSchema(LEGACY_PARCEL_SEMANTICS, LEGACY_PARCEL_TYPES),
        )

    fun parcelSchemaFor(types: List<String>): ParcelSchema? =
        PARCEL_SCHEMAS.firstOrNull { schema -> schema.types == types }

    /**
     * 每条 Dalvik 指令占用的 16-bit code unit 数（不包含内联的 switch / array payload）。
     * 共享只读表：调用方不得修改。
     */
    val INSN_WIDTH: IntArray =
        IntArray(256) { 1 }.also { width ->
            intArrayOf(
                0x02, 0x05, 0x08, 0x13, 0x15, 0x16, 0x19, 0x1a, 0x1c, 0x1f,
                0x20, 0x22, 0x23, 0x29, 0x2d, 0x2e, 0x2f, 0x30, 0x31,
            ).forEach { width[it] = 2 }
            for (op in 0x32..0x3d) width[op] = 2
            for (op in 0x44..0x6d) width[op] = 2
            for (op in 0xd0..0xe2) width[op] = 2
            for (op in 0x6e..0x72) width[op] = 3
            for (op in 0x74..0x78) width[op] = 3
            intArrayOf(0x03, 0x06, 0x09, 0x14, 0x17, 0x1b, 0x24, 0x25, 0x26, 0x2a, 0x2b, 0x2c)
                .forEach { width[it] = 3 }
            width[0x18] = 5
            width[0xfa] = 4
            width[0xfb] = 4
            width[0xfc] = 3
            width[0xfd] = 3
            width[0xfe] = 2
            width[0xff] = 2
        }
}

/**
 * 更多面板的侧边栏 dex 解析的 APK 读取：按 classes.dex、classes2.dex … 的顺序从侧边栏 APK 取出 dex 字节。
 *
 * 读取设上限：最多读取 MAX_DEX_FILES 个 dex，单个 APK 的 dex 总字节数超过 MAX_DEX_BYTES 时以
 * DEX_TOO_LARGE 结束本次解析，异常 APK 不会无界占用侧边栏进程的内存。
 */
internal object PanelAutoMapDexSource {
    private const val MAX_DEX_BYTES = DexAutoMapConstants.MAX_DEX_BYTES
    private const val MAX_DEX_FILES = DexAutoMapConstants.MAX_DEX_FILES

    fun readEntries(path: String): List<ByteArray> {
        val result = ArrayList<ByteArray>()
        ZipFile(File(path)).use { zip ->
            val entries =
                zip.entries().asSequence()
                    .filter { entry -> !entry.isDirectory && DexAutoMapConstants.DEX_ENTRY.matches(entry.name) }
                    .sortedBy { entry -> DexAutoMapConstants.dexOrder(entry.name) }
                    .take(MAX_DEX_FILES)
                    .toList()
            for (entry in entries) {
                zip.getInputStream(entry).use { input ->
                    val output = ByteArrayOutputStream(entry.size.coerceAtLeast(0L).coerceAtMost(8L * 1024 * 1024).toInt())
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        total += read
                        if (total > MAX_DEX_BYTES) throw AutoMapException("DEX_TOO_LARGE")
                        output.write(buffer, 0, read)
                    }
                    result.add(output.toByteArray())
                }
            }
        }
        return result
    }
}

/**
 * 「更多」面板（AllAppPanelView / SearchHelper / AllAppRecyclerAdapter / AllAppDataHandlerImpl）
 * 的结构化 dex 解析结果。
 *
 * 所有成员名都只由类路径 + 签名 + 字段类型 + 字节码/常量证据推导，不按业务方法名兜底。
 */
internal data class PanelSymbol(
val owner: String,
val name: String,
val params: List<String>,
val ret: String,
val isStatic: Boolean,
)

internal data class PanelField(
val owner: String,
val name: String,
val type: String,
val isStatic: Boolean,
)

internal data class PanelClasses(
val allPanel: String? = null,
val searchHelper: String? = null,
val viewDataHandler: String? = null,
val panelMain: String? = null,
val userPanel: String? = null,
val appLabelData: String? = null,
val titleLabelData: String? = null,
val entryBean: String? = null,
val toolProxy: String? = null,
val launcherProxy: String? = null,
val userListAdapter: String? = null,
)

internal data class PanelConstruction(
/** 直接构造（存在 <init>(Context) 时可用，否则为 null）。 */
val directCtor: PanelSymbol? = null,
/** 宿主内含 new-instance AllAppPanelView 的方法（现代布局为 startEnter…，ColorOS 15 为 UserPanelView.v0）。 */
val hostFactory: PanelSymbol? = null,
/** 宿主工厂方法所在类上可用的 View 构造（脱离窗口的 UserPanelView 实例；现代布局为 (Context)，ColorOS 15 为 (Context, int)）。 */
val hostCtor: PanelSymbol? = null,
/** 宿主 UserPanelView 上的 AllAppPanelView 字段。 */
val hostAllPanelField: PanelField? = null,
/** 宿主 UserPanelView 上的 AllAppPanelView getter。 */
val hostAllPanelGetter: PanelSymbol? = null,
/** 宿主 v0/内联创建后延迟自动展示原生全部应用面板时读取的 UserPanelView 布尔守卫字段。 */
val hostShowGuardField: PanelField? = null,
)

internal data class PanelViewApi(
val allAppAdapter: PanelSymbol? = null,
val searchHelper: PanelSymbol? = null,
val showAllPanel: PanelSymbol? = null,
val cancelSearch: PanelSymbol? = null,
)

internal data class SearchApi(
val currentDataList: PanelSymbol? = null,
val currentDataListDelegateField: PanelField? = null,
val appDataHandlerGetter: PanelSymbol? = null,
val appDataHandlerDelegateField: PanelField? = null,
val loadData: PanelSymbol? = null,
val stopLoadData: PanelSymbol? = null,
val searchStateGetter: PanelSymbol? = null,
val searchStateField: PanelField? = null,
val consumerField: PanelField? = null,
)

internal data class AdapterApi(
val dataField: PanelField? = null,
val itemClickField: PanelField? = null,
val observerClass: String? = null,
val observerOnChanged: String? = null,
val observerOnItemRangeInserted: String? = null,
/** RecyclerView.Adapter 超类链上的 notifyDataSetChanged / notifyItemRangeInserted / registerAdapterDataObserver（框架契约名保留）。 */
val notifyDataSetChanged: PanelSymbol? = null,
val notifyItemRangeInserted: PanelSymbol? = null,
val registerAdapterDataObserver: PanelSymbol? = null,
/** RecyclerView.Adapter 超类链上全部框架数据通知方法（notifyDataSetChanged / notifyItemChanged / notifyItemRemoved / notifyItemMoved / notifyItemRange* 等）。 */
val notifyMethods: List<PanelSymbol> = emptyList(),
)

internal data class DataHandlerApi(
val subscribe: PanelSymbol? = null,
val clickDispatch: PanelSymbol? = null,
val disposableField: PanelField? = null,
)

internal data class ViewDataHandlerApi(
val singletonField: PanelField? = null,
val panelMainField: PanelField? = null,
val panelMainGetter: PanelSymbol? = null,
val residentField: PanelField? = null,
val residentGetter: PanelSymbol? = null,
val showPanel: PanelSymbol? = null,
val stateType: String? = null,
/** 宿主重建 PanelMainView 的方法（含 new-instance 面板主视图并写回静态字段）。 */
val panelMainBuilder: PanelSymbol? = null,
)

internal data class MainPanelApi(
val stateGetter: PanelSymbol? = null,
val panelGetter: PanelSymbol? = null,
val isLeftGetter: PanelSymbol? = null,
val stateType: String? = null,
val stateCandidates: List<String> = emptyList(),
/** 宿主创建/显示 AllAppPanelView 时切到的面板显示状态（从 UserPanelView 相关方法体唯一解析）。 */
val allAppsState: String? = null,
)

internal data class UserPanelApi(
val bgColorGetter: PanelSymbol? = null,
val recentFilesMethod: PanelSymbol? = null,
)

internal data class LabelApi(
val entryBeanField: PanelField? = null,
val entryBeanGetter: PanelSymbol? = null,
val keyField: PanelField? = null,
val textField: PanelField? = null,
val viewTypeField: PanelField? = null,
val setViewType: PanelSymbol? = null,
val titleCtor: PanelSymbol? = null,
val appLabelCtorEntry: PanelSymbol? = null,
val entryFiveArgCtor: PanelSymbol? = null,
/** EntryBean 5 参构造按位置解析出的语义（alias/pkg/activity/type/mutiUserId 的排列）。 */
val entryFiveArgCtorParams: List<String> = emptyList(),
val clickTypeField: PanelField? = null,
/** Parcelable writeToParcel 解析出的语义字段名（alias/label/pkg/... → 实际字段名）。 */
val entryFields: Map<String, String> = emptyMap(),
)

internal data class ToolProxyApi(
val singletonField: PanelField? = null,
val getInstance: PanelSymbol? = null,
val initInstance: PanelSymbol? = null,
val getBean: PanelSymbol? = null,
/** 按需加载：按工具助手类引用结构唯一解析的方法。 */
val loadIfNeeded: PanelSymbol? = null,
)

internal data class LauncherProxyApi(
val singletonField: PanelField? = null,
val loadAllIfNeeded: PanelSymbol? = null,
val findInCache: PanelSymbol? = null,
val createAndAdd: PanelSymbol? = null,
/** 按参数位置的语义（pkg/activity/userId），由 find/create 字节码比较推导。 */
val findParams: List<String> = emptyList(),
val createParams: List<String> = emptyList(),
)

internal data class UserListAdapterApi(
val dataField: PanelField? = null,
)

internal data class PanelAutoMapResult(
val classes: PanelClasses = PanelClasses(),
val construction: PanelConstruction = PanelConstruction(),
val panel: PanelViewApi = PanelViewApi(),
val search: SearchApi = SearchApi(),
val adapter: AdapterApi = AdapterApi(),
val dataHandler: DataHandlerApi = DataHandlerApi(),
val viewDataHandler: ViewDataHandlerApi = ViewDataHandlerApi(),
val mainPanel: MainPanelApi = MainPanelApi(),
val userPanel: UserPanelApi = UserPanelApi(),
val labels: LabelApi = LabelApi(),
val toolProxy: ToolProxyApi = ToolProxyApi(),
val launcherProxy: LauncherProxyApi = LauncherProxyApi(),
val userListAdapter: UserListAdapterApi = UserListAdapterApi(),
) {
fun summary(): String =
    buildString {
        append("c=")
            .append(if (construction.directCtor != null) "direct" else if (construction.hostFactory != null) "host" else "-")
        append(";a=").append(panel.allAppAdapter?.name ?: "-")
        append(";s=").append(panel.searchHelper?.name ?: "-")
        append(";l=").append(search.currentDataList?.name ?: "-")
        append(";d=").append(adapter.dataField?.name ?: "-")
        append(";k=").append(adapter.itemClickField?.name ?: "-")
        append(";o=").append(adapter.observerClass ?: "-")
        append(";n=").append(adapter.notifyMethods.size)
        append(";g=").append(construction.hostShowGuardField?.name ?: "-")
        append(";c=").append(dataHandler.clickDispatch?.name ?: "-")
        append(";t=").append(labels.clickTypeField?.name ?: "-")
    }.take(220)
}

/** 反射用的描述符换算；判断在 logic/PanelAutoMapRules，本函数保留 apps 包内的既有入口名。 */
internal fun panelClassName(descriptor: String?): String? = PanelAutoMapRules.classNameOf(descriptor)

/** 规则按参数与返回类型匹配宿主方法时使用的 dex 描述符；与侧边栏入口解析共用的三项取自 DexAutoMapConstants。 */
internal const val DESC_CONTEXT = DexAutoMapConstants.DESC_CONTEXT
internal const val DESC_STRING = DexAutoMapConstants.DESC_STRING
internal const val DESC_OBJECT = DexAutoMapConstants.DESC_OBJECT
internal const val DESC_VIEW_GROUP = "Landroid/view/ViewGroup;"
internal const val DESC_LIST = "Ljava/util/List;"
internal const val DESC_CHAR_SEQUENCE = "Ljava/lang/CharSequence;"
internal const val DESC_KEY_EVENT = "Landroid/view/KeyEvent;"
internal const val DESC_Z = "Z"

/**
 * 更多面板的侧边栏 dex 解析的类图：按类名取类、沿继承链取字段与方法，并缓存方法体与指令流。
 *
 * 各规则组共用同一份缓存，同一方法的方法体与指令流只解码一次。类数据越界时字段与方法按空列表处理，
 * 单个畸形类不影响其余类的规则。
 */
internal class PanelAutoMapClassGraph(
    val classes: LinkedHashMap<String, PanelDexClass>,
    val format: PanelAutoMapDexFormat,
    private val warn: (String, Throwable?) -> Unit,
) {
    private val bodyCache = IdentityHashMap<PanelDexMethodInfo, PanelDexBody>()
    private val insnCache = IdentityHashMap<PanelDexMethodInfo, List<PanelDexInsn>>()

    fun cls(name: String?): PanelDexClass? = if (name == null) null else classes[name]

    fun fields(c: PanelDexClass?): List<PanelDexFieldInfo> =
        runCatching { c?.data()?.fields }.getOrNull().orEmpty()

    fun methods(c: PanelDexClass?): List<PanelDexMethodInfo> =
        runCatching { c?.data()?.methods }.getOrNull().orEmpty()

    fun findSuffix(suffix: String): PanelDexClass? =
        classes.values.firstOrNull { it.name.endsWith(suffix) }

    fun hierarchy(c: PanelDexClass?): List<PanelDexClass> {
        val out = ArrayList<PanelDexClass>()
        var cur = c
        var guard = 0
        while (cur != null && guard++ < 64) {
            out.add(cur)
            cur = cur.superName?.let { classes[it] }
        }
        return out
    }

    fun isSubclass(candidate: PanelDexClass, ancestor: String): Boolean =
        hierarchy(candidate).any { it.name == ancestor }

    fun findMethodExact(c: PanelDexClass?, name: String, params: List<String>? = null, ret: String? = null): PanelDexMethodInfo? {
        if (c == null) return null
        return methods(c).firstOrNull { m ->
            m.name == name &&
                (params == null || m.params == params) &&
                (ret == null || m.ret == ret)
        }
    }

    fun isLazyType(type: String): Boolean {
        val c = classes[type] ?: return false
        return methods(c).any { it.name == "getValue" && it.params.isEmpty() }
    }

    fun isFuncInterface(type: String, arity: Int): Boolean {
        val c = classes[type] ?: return false
        val m = methods(c).firstOrNull { it.name == "invoke" && it.params.size == arity } ?: return false
        return m.ret == DESC_OBJECT || m.ret == "V" || m.ret == "Ljava/lang/Boolean;"
    }

    fun body(cls: PanelDexClass, m: PanelDexMethodInfo): PanelDexBody {
        bodyCache[m]?.let { return it }
        val decoded = PanelAutoMapCode.decodeBody(cls, m, format)
        bodyCache[m] = decoded
        return decoded
    }

    fun rawBody(cls: PanelDexClass, m: PanelDexMethodInfo): PanelDexBody =
        PanelAutoMapCode.decodeBody(cls, m, format)

    fun insns(cls: PanelDexClass, m: PanelDexMethodInfo): List<PanelDexInsn> {
        insnCache[m]?.let { return it }
        val decoded = PanelAutoMapCode.decodeInsns(cls, m, format)
        insnCache[m] = decoded
        return decoded
    }

    /** 规则内的日志出口：日志码由入口统一输出，规则不直接依赖 android.util.Log。 */
    fun logWarn(message: String, throwable: Throwable? = null) = warn(message, throwable)

    fun symbol(owner: PanelDexClass, m: PanelDexMethodInfo): PanelSymbol =
        PanelSymbol(owner.name, m.name, m.params, m.ret, m.isStatic)

    fun fieldSymbol(owner: PanelDexClass, f: PanelDexFieldInfo): PanelField =
        PanelField(owner.name, f.name, f.type, f.isStatic)

    /** 集合类型判断需要 dex 格式常量，经类图转调 logic/PanelAutoMapRules。 */
    fun isCollectionType(type: String): Boolean = PanelAutoMapRules.isCollectionType(type, format)

    fun isCtor(name: String): Boolean = PanelAutoMapRules.isCtor(name)
}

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

/**
 * 侧边栏 APK 的运行时自动解析入口（纯 Kotlin 解析 dex，不依赖 Android / DexKit）。
 *
 * 新 ROM 上 SmartSideBar 被 R8 混淆，而且同一版本号在不同设备上的混淆名都可能不同，
 * 所以不能只靠写死的短名。本对象读取已安装 APK 的 classes*.dex，按结构特征与字节码特征产出
 * 语义映射（方法名 / 字段名），供反射调用使用，结果见 [SidebarAutoMapResult]。
 *
 * 解码与结构推断在 logic/SidebarAutoMap*，APK 读取、类图缓存与各组定位规则在 apps/SidebarAutoMap*，
 * 本对象只负责入口、缓存、失败状态与编排。结果按进程缓存；解析失败记录一行诊断并返回 null，
 * 调用方按能力缺失降级。
 */
internal object SidebarAutoMap {
    private const val TAG = "FreeSidebarAutoMap"
    private const val SIDEBAR_PACKAGE = KnownPackages.SIDEBAR

    /** dex 格式常量：指令宽度表、描述符与集合类型和「更多」面板解析共用，统一取自 DexAutoMapConstants。 */
    private val format =
        SidebarAutoMapDexFormat(
            insnWidth = DexAutoMapConstants.INSN_WIDTH,
            stringDescriptor = DexAutoMapConstants.DESC_STRING,
            objectDescriptor = DexAutoMapConstants.DESC_OBJECT,
            contextDescriptor = DexAutoMapConstants.DESC_CONTEXT,
            collectionTypes = DexAutoMapConstants.COLLECTION_TYPES,
            parcelSemanticsFor = { types -> DexAutoMapConstants.parcelSchemaFor(types)?.semantics },
        )

    @Volatile
    private var cached: SidebarAutoMapResult? = null

    @Volatile
    private var failed = false

    private val lock = Any()

    /** 供调用方获取需要扫描的 APK 路径（base + split）。 */
    @Suppress("DEPRECATION")
    fun apkPaths(context: Context): List<String> {
        val pm = context.packageManager ?: return emptyList()
        val info =
            runCatching { pm.getApplicationInfo(SIDEBAR_PACKAGE, 0) }.getOrNull()
                ?: runCatching {
                    pm.getApplicationInfo(SIDEBAR_PACKAGE, PackageManager.ApplicationInfoFlags.of(0))
                }.getOrNull()
                ?: return emptyList()
        val paths = ArrayList<String>(1 + (info.splitSourceDirs?.size ?: 0))
        info.sourceDir?.takeIf { it.isNotBlank() }?.let(paths::add)
        info.splitSourceDirs?.forEach { split -> split?.takeIf { it.isNotBlank() }?.let(paths::add) }
        return paths.distinct()
    }

    /** 解析入口。成功结果按进程缓存；失败只诊断一次并返回 null。 */
    fun resolve(context: Context): SidebarAutoMapResult? {
        cached?.let { return it }
        val paths = runCatching { apkPaths(context) }.getOrElse { emptyList() }
        return resolvePaths(paths)
    }

    /** 已经拿到 APK 路径时直接解析（侧边栏进程里 applicationInfo 自带 sourceDir/splitSourceDirs）。 */
    fun resolvePaths(paths: List<String>): SidebarAutoMapResult? {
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
                } catch (caught: SidebarAutoMapDex.AutoMapException) {
                    logWarn("SIDEBAR_AUTOMAP_PARSE_FAILED_" + caught.reason, caught)
                    null.also { pendingReason = caught.reason }
                } catch (caught: Throwable) {
                    logWarn("SIDEBAR_AUTOMAP_PARSE_FAILED", caught)
                    null.also { pendingReason = caught.javaClass.simpleName.ifBlank { "EXCEPTION" } }
                }
            if (result == null) {
                fail(pendingReason ?: "UNKNOWN")
                return null
            }
            cached = result
            val code = "SIDEBAR_AUTOMAP_OK_" + result.summary()
            logInfo(code)
            moduleWarn(code)
            return result
        }
    }

    /** 已解析结果（供「更多」面板注入器等复用，不触发重新解析）。 */
    fun cachedResult(): SidebarAutoMapResult? = cached

    @Volatile
    private var pendingReason: String? = null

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
        val clean = reason.take(96)
        val code = "SIDEBAR_AUTOMAP_FAILED_" + clean
        logWarn(code)
        moduleWarn(code)
    }

    private fun parseApks(paths: List<String>): SidebarAutoMapResult? {
        val classes = LinkedHashMap<String, SidebarDexClass>(4096)
        var lastError: Throwable? = null
        for (path in paths) {
            val dexBytesList =
                try {
                    SidebarAutoMapDexSource.readDexEntries(path)
                } catch (caught: Throwable) {
                    lastError = caught
                    logWarn("SIDEBAR_AUTOMAP_APK_FAILED_" + File(path).name, caught)
                    emptyList()
                }
            for (bytes in dexBytesList) {
                try {
                    val dex = SidebarAutoMapDex.parse(bytes)
                    for (def in dex.classDefs) {
                        if (!classes.containsKey(def.name)) classes[def.name] = def
                    }
                } catch (caught: Throwable) {
                    lastError = caught
                    logWarn("SIDEBAR_AUTOMAP_DEX_FAILED", caught)
                }
            }
        }
        if (classes.isEmpty()) {
            throw SidebarAutoMapDex.AutoMapException(lastError?.let { it.javaClass.simpleName.ifBlank { "NO_DEX" } } ?: "NO_DEX")
        }
        val structure = SidebarAutoMapStructure.resolve(classes, format) ?: throw SidebarAutoMapDex.AutoMapException("NO_HELPER")
        val base = SidebarAutoMapClassGraph(classes, format, ::logWarn).buildResult(structure)
        val panel = runCatching { PanelAutoMap.resolvePaths(paths) }.getOrNull()
        return base.copy(
            panel = panel,
            panelStateCandidates = panel?.mainPanel?.stateCandidates.orEmpty(),
        )
    }

    /**
     * 定位规则的编排：按固定顺序执行各组规则并组装 [SidebarAutoMapResult]。
     * 顺序即 SIDEBAR_AUTOMAP_RULE_* 日志的输出先后；目录代理的定位结果供启动器的加载方法使用，
     * 因此目录代理规则先于启动器规则执行。
     */
    private fun SidebarAutoMapClassGraph.buildResult(structure: SidebarStructure): SidebarAutoMapResult {
        val helperRules = SidebarAutoMapHelperRules(this)
        val proxyRules = SidebarAutoMapProxyRules(this)
        val toolRules = SidebarAutoMapToolRules(this)
        val shortcutRules = SidebarAutoMapShortcutRules(this)
        val helper = helperRules.resolveHelper(structure)
        val dataProxy = proxyRules.resolveDataProxy(structure)
        val launcherLoad = proxyRules.resolveLauncherLoad(structure, dataProxy)
        val entryFields = helperRules.resolveEntryFields(structure)
        val toolHelper = toolRules.resolveToolHelper(structure)
        val absTool = toolRules.resolveAbsTool(structure)
        val shortcutHelper = shortcutRules.resolveShortcutHelper(structure)
        val shortcut = shortcutRules.resolveShortcut(structure)

        return SidebarAutoMapResult(
            helperClass = structure.helper.name,
            init = helper.init,
            proxiesField = helper.proxiesField,
            initProxies = helper.initProxies,
            helperSingletonField = helper.helperSingletonField,
            helperSingletonFactory = helper.helperSingletonFactory,
            helperNoArgConstructor = helper.helperNoArgConstructor,
            dataAccessor = dataProxy.dataAccessor,
            preload = dataProxy.preload,
            clearLike = dataProxy.clearLike,
            launcherLoad = launcherLoad,
            entryFields = entryFields,
            getToolByAlias = toolHelper.getToolByAlias,
            toolSingletonField = toolHelper.toolSingletonField,
            handle = absTool.handle,
            handleCounts = absTool.handleCounts,
            getShortcut = shortcutHelper.getShortcut,
            shortcutSingletonField = shortcutHelper.shortcutSingletonField,
            shortcutIconField = shortcut.shortcutIconField,
            shortcutGetIcon = shortcut.shortcutGetIcon,
            appPlatformLaunch = structure.appPlatformLaunch,
            absToolContextField = absTool.absToolContextField,
            toolHelperClass = toolHelper.toolHelperClass,
            toolSingletonFactory = toolHelper.toolSingletonFactory,
            shortcutHelperClass = structure.shortcutHelper?.name,
            entryBeanClass = structure.entry?.bean?.name,
            launcherProxyClass = structure.launcherProxy?.name,
            toolProxyClass = structure.toolProxy?.name,
            shortcutProxyClass = structure.shortcutProxy?.name,
            appPlatformClass = structure.appPlatformClass,
            screenIdentifyToolClass = absTool.screenIdentifyToolClass,
            appContextClass = structure.appContextClass,
            appContextField = structure.appContextField,
        )
    }
}

/**
 * 侧边栏 APK 的运行时自动解析结果：语义名到宿主成员名（方法名 / 字段名）的映射，供反射调用使用。
 *
 * 成员名全部来自已安装 APK 的 dex 结构证据与字节码证据（见 [SidebarAutoMap]）。为 null 的项表示证据不足，
 * 调用方按能力缺失降级；按写死的短名兜底会在宿主升级后指向错误的成员。
 */
internal data class SidebarAutoMapResult(
    val helperClass: String? = null,
    val init: String? = null,
    val proxiesField: String? = null,
    val initProxies: String? = null,
    val helperSingletonField: String? = null,
    /** 旧 ROM 的静态单例工厂（结构解析：无参、返回助手自身、写单例字段并 new 自身）。 */
    val helperSingletonFactory: String? = null,
    /** 助手类是否有公开无参构造（宿主 17.13 起没有静态工厂，只能构造后调用 init）。 */
    val helperNoArgConstructor: Boolean = false,
    val dataAccessor: String? = null,
    val preload: String? = null,
    val clearLike: List<String> = emptyList(),
    val launcherLoad: String? = null,
    /** 语义名（alias/label/iconRes/type/pkg/category/mutiUserId/isHidden/...）→ 实际字段名。 */
    val entryFields: Map<String, String> = emptyMap(),
    val getToolByAlias: String? = null,
    val toolSingletonField: String? = null,
    val handle: String? = null,
    /** 形如 "k=26" 的覆盖计数摘要，按次数降序，仅用于诊断。 */
    val handleCounts: List<String> = emptyList(),
    val getShortcut: String? = null,
    val shortcutSingletonField: String? = null,
    val shortcutIconField: String? = null,
    val shortcutGetIcon: String? = null,
    val panelStateCandidates: List<String> = emptyList(),
    val appPlatformLaunch: String? = null,
    /** 工具基类的 Context 实例字段（按字段类型定位，不依赖字段名）。 */
    val absToolContextField: String? = null,
    /** 工具助手类描述符（结构解析，供面板工具入口加载）。 */
    val toolHelperClass: String? = null,
    /** 工具助手的静态无参工厂（读取 toolSingletonField 并返回自身，无则 null）。 */
    val toolSingletonFactory: String? = null,
    /** 快捷方式助手类描述符（结构解析，供快捷方式图标读取）。 */
    val shortcutHelperClass: String? = null,
    /** EntryBean 类描述符（由 Parcelable 读写结构与字段类型序列定位）。 */
    val entryBeanClass: String? = null,
    /** 三个目录代理类描述符（由 DataProxy 子类的方法签名结构定位）。 */
    val launcherProxyClass: String? = null,
    val toolProxyClass: String? = null,
    val shortcutProxyClass: String? = null,
    /** 平台启动工具类与静态 (Intent)V 启动方法（按调用形状结构定位）。 */
    val appPlatformClass: String? = null,
    /** 识屏工具类（AbsTool 子类中处理体含识屏协议串的唯一子类）。 */
    val screenIdentifyToolClass: String? = null,
    /** 助手使用的应用级 Context 静态字段（由助手类方法体引用结构定位）。 */
    val appContextClass: String? = null,
    val appContextField: String? = null,
    /** 「更多」面板内容的完整结构映射。 */
    val panel: PanelAutoMapResult? = null,
) {
    fun entryField(semantic: String): String? = entryFields[semantic]

    fun summary(): String {
        val fields = entryFields
        return buildString {
            append("i=").append(initProxies ?: "-")
            append(";x=").append(proxiesField ?: "-")
            append(";d=").append(dataAccessor ?: "-")
            append(";p=").append(preload ?: "-")
            append(";l=").append(launcherLoad ?: "-")
            append(";t=").append(getToolByAlias ?: "-")
            append(";h=").append(handle ?: "-")
            handleCounts.firstOrNull()?.let { first ->
                val count = first.substringAfter("=", "")
                if (count.isNotEmpty()) append(":").append(count)
            }
            append(";s=").append(getShortcut ?: "-")
            append(";c=").append(shortcutIconField ?: shortcutGetIcon ?: "-")
            append(";S=").append(panelStateCandidates.firstOrNull() ?: "-")
            append(";a=").append(appPlatformLaunch ?: "-")
            append(";f=")
                .append(fields["alias"] ?: "-").append("/")
                .append(fields["label"] ?: "-").append("/")
                .append(fields["iconRes"] ?: "-").append("/")
                .append(fields["type"] ?: "-").append("/")
                .append(fields["pkg"] ?: "-").append("/")
                .append(fields["category"] ?: "-").append("/")
                .append(fields["mutiUserId"] ?: "-").append("/")
                .append(fields["isHidden"] ?: "-")
            append(";P=").append(panel?.summary() ?: "-")
        }.take(360)
    }
}

/**
 * 侧边栏 APK 的 dex 读取：按 classes.dex、classes2.dex … 的顺序从侧边栏 APK 取出 dex 字节。
 *
 * 读取设上限：最多读取 MAX_DEX_FILES 个 dex，单个 APK 的 dex 总字节数超过 MAX_DEX_BYTES 时以
 * DEX_TOO_LARGE 结束本次读取。不设上限时，异常 APK 会无界占用侧边栏进程的内存。
 */
internal object SidebarAutoMapDexSource {
    private const val MAX_DEX_BYTES = DexAutoMapConstants.MAX_DEX_BYTES
    private const val MAX_DEX_FILES = DexAutoMapConstants.MAX_DEX_FILES

    /** 读取一个 APK 里全部 dex 的字节；APK 打不开或条目读取失败时抛出异常，由调用方记录诊断。 */
    fun readDexEntries(path: String): List<ByteArray> {
        val result = ArrayList<ByteArray>()
        ZipFile(File(path)).use { zip ->
            val entries =
                zip.entries().asSequence()
                    .filter { entry ->
                        !entry.isDirectory && DexAutoMapConstants.DEX_ENTRY.matches(entry.name)
                    }
                    .sortedBy { entry -> DexAutoMapConstants.dexOrder(entry.name) }
                    .take(MAX_DEX_FILES)
                    .toList()
            for (entry in entries) {
                zip.getInputStream(entry).use { input ->
                    val output = ByteArrayOutputStream(entry.size.coerceAtLeast(0L).coerceAtMost(8L * 1024 * 1024).toInt())
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        total += read
                        if (total > MAX_DEX_BYTES) throw SidebarAutoMapDex.AutoMapException("DEX_TOO_LARGE")
                        output.write(buffer, 0, read)
                    }
                    result.add(output.toByteArray())
                }
            }
        }
        return result
    }
}

/** 识屏工具的处理方法体里出现的协议串；只有它出现在字节码常量里的工具类才被认作识屏工具。 */
internal const val SCREEN_IDENTIFY_MARK = "full_screen_ocr"

/** 集合写入/清空调用（结构判定，不依赖方法名或日志串）。 */
internal val MUTATING_COLLECTION_CALLS =
    setOf("add", "addAll", "clear", "remove", "removeAll", "retainAll", "removeIf")
internal val CLEARING_COLLECTION_CALLS =
    setOf("clear", "remove", "removeAll", "retainAll", "removeIf")

/**
 * 侧边栏 APK 的类图：一次解析期间全部类定义的访问入口，并缓存已解码的方法体。
 *
 * 各组定位规则共用同一份缓存，同一个方法的方法体只解码一次。解码失败不写入缓存：
 * 调用方每次仍取得同一场异常并按各自的规则降级，规则看到的证据与不缓存时一致。
 * 类图只在一次解析内使用，不跨线程共享。
 */
internal class SidebarAutoMapClassGraph(
    val classes: LinkedHashMap<String, SidebarDexClass>,
    val format: SidebarAutoMapDexFormat,
    private val warn: (String, Throwable?) -> Unit,
) {
    private val bodyCache = IdentityHashMap<SidebarDexMethodInfo, SidebarDexBody>()

    /** 解码一个方法的 code item；越界时抛出异常，由调用方决定跳过还是按空证据处理。 */
    fun decodeBody(cls: SidebarDexClass, method: SidebarDexMethodInfo): SidebarDexBody {
        bodyCache[method]?.let { return it }
        val decoded = SidebarAutoMapCode.decodeBody(cls, method, format)
        bodyCache[method] = decoded
        return decoded
    }

    fun isCollectionType(type: String): Boolean = SidebarAutoMapStructure.isCollectionType(type, format)

    fun isCtor(name: String): Boolean = SidebarAutoMapStructure.isCtor(name)

    fun isSubclass(candidate: SidebarDexClass, ancestor: String): Boolean =
        SidebarAutoMapStructure.isSubclass(candidate, ancestor, classes)

    /** 规则内的日志出口：日志码由入口统一输出，规则不直接依赖 android.util.Log。 */
    fun logWarn(message: String, throwable: Throwable? = null) = warn(message, throwable)
}

/** 助手类成员的定位结果；为 null 的项表示该项证据不足。 */
internal class SidebarHelperApi(
    val init: String?,
    val proxiesField: String?,
    val initProxies: String?,
    val helperSingletonField: String?,
    val helperSingletonFactory: String?,
    val helperNoArgConstructor: Boolean,
)

/**
 * 助手类与入口字段的定位规则。
 *
 * 每组规则在独立的 runCatching 里执行：出错只记录该组的 SIDEBAR_AUTOMAP_RULE_* 日志并保留已定位的部分，
 * 其余规则照常执行；一组出错就放弃整个结果会让其余可用的能力一并缺失。
 */
internal class SidebarAutoMapHelperRules(private val graph: SidebarAutoMapClassGraph) {
    /**
     * 按签名与字节码定位助手类的成员：init(Context)、代理集合字段、初始化代理的方法、静态单例字段与单例工厂。
     * 单例工厂只认 new 自身并写单例字段的静态方法，不按方法名猜测。宿主 17.13 起没有静态工厂，
     * 因此同时记录是否存在公开无参构造，调用方据此在构造与静态工厂之间选择。
     */
    fun resolveHelper(structure: SidebarStructure): SidebarHelperApi {
        val helper = structure.helper
        var initName: String? = null
        var proxiesField: String? = null
        var initProxies: String? = null
        var helperSingletonField: String? = null
        var helperSingletonFactory: String? = null
        var helperNoArgConstructor = false
        runCatching {
            val data = helper.data() ?: return@runCatching
            helperNoArgConstructor =
                data.methods.any { m ->
                    m.name == "<init>" && !m.isStatic && !m.isAbstract && m.params.isEmpty() &&
                        (m.flags and 0x1) != 0
                }
            initName =
                data.methods.firstOrNull { m ->
                    !m.isStatic && !m.isAbstract && !graph.isCtor(m.name) && m.params.size == 1 &&
                        m.params[0] == "Landroid/content/Context;" && m.ret == "V"
                }?.name
            val proxyField = data.fields.firstOrNull { !it.isStatic && graph.isCollectionType(it.type) }
            proxiesField = proxyField?.name
            helperSingletonField =
                data.fields.firstOrNull { it.isStatic && it.type == helper.name }?.name
            if (helperSingletonField != null) {
                helperSingletonFactory =
                    data.methods.firstOrNull { m ->
                        m.isStatic && !m.isAbstract && !graph.isCtor(m.name) && m.params.isEmpty() &&
                            m.ret == helper.name &&
                            runCatching {
                                val body = graph.decodeBody(helper, m)
                                body.news.any { it == helper.name } &&
                                    body.fields.any { access ->
                                        !access.read && access.isStatic && access.name == helperSingletonField
                                    }
                            }.getOrDefault(false)
                    }?.name
            }
            if (proxyField != null) {
                initProxies =
                    data.methods.firstOrNull { m ->
                        !m.isStatic && !m.isAbstract && !graph.isCtor(m.name) &&
                            m.params.isEmpty() && m.ret == "V" &&
                            runCatching {
                                val body = graph.decodeBody(helper, m)
                                body.fields.any {
                                    it.read && !it.isStatic && it.name == proxyField.name
                                } && body.calls.any { it.name == "add" }
                            }.getOrDefault(false)
                    }?.name
            }
        }.onFailure { graph.logWarn("SIDEBAR_AUTOMAP_RULE_HELPER_FAILED", it) }
        return SidebarHelperApi(
            initName,
            proxiesField,
            initProxies,
            helperSingletonField,
            helperSingletonFactory,
            helperNoArgConstructor,
        )
    }

    /** 语义名到入口字段名的映射：按 writeToParcel 的字段读取顺序与已知语义顺序逐项对应；出错时返回空表。 */
    fun resolveEntryFields(structure: SidebarStructure): Map<String, String> {
        var entryFields: Map<String, String> = emptyMap()
        runCatching {
            val entry = structure.entry ?: return@runCatching
            val mapped = LinkedHashMap<String, String>(entry.semantics.size)
            for (index in entry.semantics.indices) mapped[entry.semantics[index]] = entry.reads[index].name
            entryFields = mapped
        }.onFailure { graph.logWarn("SIDEBAR_AUTOMAP_RULE_ENTRY_FAILED", it) }
        return entryFields
    }
}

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

/** 快捷方式助手类的定位结果；为 null 的项表示该项证据不足。 */
internal class SidebarShortcutHelperApi(
    val getShortcut: String?,
    val shortcutSingletonField: String?,
)

/** 快捷方式类的定位结果；为 null 的项表示该项证据不足。 */
internal class SidebarShortcutApi(
    val shortcutIconField: String?,
    val shortcutGetIcon: String?,
)

/**
 * 快捷方式助手类与快捷方式类的定位规则。
 *
 * 每组规则在独立的 runCatching 里执行：出错只记录该组的 SIDEBAR_AUTOMAP_RULE_* 日志并保留已定位的部分，
 * 其余规则照常执行；一组出错就放弃整个结果会让其余可用的能力一并缺失。
 */
internal class SidebarAutoMapShortcutRules(private val graph: SidebarAutoMapClassGraph) {
    /** 定位快捷方式助手类的按标识取快捷方式方法与静态单例字段。 */
    fun resolveShortcutHelper(structure: SidebarStructure): SidebarShortcutHelperApi {
        var getShortcut: String? = null
        var shortcutSingletonField: String? = null
        runCatching {
            val shortcutHelper = structure.shortcutHelper ?: return@runCatching
            val shortcutDesc = structure.shortcut?.name
            val helperData = shortcutHelper.data() ?: return@runCatching
            getShortcut =
                helperData.methods.firstOrNull { m ->
                    !m.isStatic && !m.isAbstract && !graph.isCtor(m.name) && m.params.size == 1 &&
                        m.params[0] == DexAutoMapConstants.DESC_STRING && (shortcutDesc == null || m.ret == shortcutDesc)
                }?.name
            shortcutSingletonField =
                helperData.fields.firstOrNull { it.isStatic && it.type == shortcutHelper.name }?.name
        }.onFailure { graph.logWarn("SIDEBAR_AUTOMAP_RULE_SHORTCUT_HELPER_FAILED", it) }
        return SidebarShortcutHelperApi(getShortcut, shortcutSingletonField)
    }

    /** 定位快捷方式类里唯一的 byte[] 实例字段与无参的取图标方法。 */
    fun resolveShortcut(structure: SidebarStructure): SidebarShortcutApi {
        var shortcutIconField: String? = null
        var shortcutGetIcon: String? = null
        runCatching {
            val shortcut = structure.shortcut ?: return@runCatching
            val data = shortcut.data() ?: return@runCatching
            val byteFields = data.fields.filter { !it.isStatic && it.type == "[B" }
            shortcutIconField = byteFields.singleOrNull()?.name
            shortcutGetIcon =
                data.methods.firstOrNull { m ->
                    !m.isStatic && !m.isAbstract && !graph.isCtor(m.name) &&
                        m.params.isEmpty() && m.ret == "[B"
                }?.name
        }.onFailure { graph.logWarn("SIDEBAR_AUTOMAP_RULE_SHORTCUT_FAILED", it) }
        return SidebarShortcutApi(shortcutIconField, shortcutGetIcon)
    }
}

/** 工具助手类的定位结果；为 null 的项表示该项证据不足。 */
internal class SidebarToolHelperApi(
    val getToolByAlias: String?,
    val toolSingletonField: String?,
    val toolHelperClass: String?,
    val toolSingletonFactory: String?,
)

/** 工具基类的定位结果；为 null 的项表示该项证据不足。 */
internal class SidebarAbsToolApi(
    val handle: String?,
    val handleCounts: List<String>,
    val absToolContextField: String?,
    val screenIdentifyToolClass: String?,
)

/**
 * 工具助手类与工具基类的定位规则。
 *
 * 每组规则在独立的 runCatching 里执行：出错只记录该组的 SIDEBAR_AUTOMAP_RULE_* 日志并保留已定位的部分，
 * 其余规则照常执行；一组出错就放弃整个结果会让其余可用的能力一并缺失。
 */
internal class SidebarAutoMapToolRules(private val graph: SidebarAutoMapClassGraph) {
    /**
     * 定位工具助手类的按别名取工具方法、静态单例字段与单例工厂。
     * 工厂只认读取静态单例字段的静态无参方法；其中优先取 new 自身的，其次写单例字段的，最后取第一个。
     */
    fun resolveToolHelper(structure: SidebarStructure): SidebarToolHelperApi {
        var getToolByAlias: String? = null
        var toolSingletonField: String? = null
        var toolHelperClass: String? = null
        var toolSingletonFactory: String? = null
        runCatching {
            val helperClass = structure.toolHelper ?: return@runCatching
            val data = helperClass.data() ?: return@runCatching
            val absToolDesc = structure.absTool?.name
            toolHelperClass = helperClass.name
            getToolByAlias =
                data.methods.firstOrNull { m ->
                    !m.isStatic && !m.isAbstract && !graph.isCtor(m.name) && m.params.size == 1 &&
                        m.params[0] == "Ljava/lang/String;" &&
                        (absToolDesc == null || m.ret == absToolDesc)
                }?.name
            toolSingletonField =
                data.fields.firstOrNull { it.isStatic && it.type == helperClass.name }?.name
            val singletonName = toolSingletonField
            if (singletonName != null) {
                val candidates =
                    data.methods.filter { m ->
                        m.isStatic && !m.isAbstract && !graph.isCtor(m.name) && m.params.isEmpty() &&
                            m.ret == helperClass.name &&
                            runCatching {
                                graph.decodeBody(helperClass, m).fields.any { access ->
                                    access.read && access.isStatic &&
                                        access.owner == helperClass.name && access.name == singletonName
                                }
                            }.getOrDefault(false)
                    }
                val creating =
                    candidates.firstOrNull { m ->
                        runCatching { graph.decodeBody(helperClass, m).news.any { it == helperClass.name } }
                            .getOrDefault(false)
                    }
                val writing =
                    candidates.firstOrNull { m ->
                        runCatching {
                            graph.decodeBody(helperClass, m).fields.any { access ->
                                !access.read && access.isStatic &&
                                    access.owner == helperClass.name && access.name == singletonName
                            }
                        }.getOrDefault(false)
                    }
                toolSingletonFactory = (creating ?: writing ?: candidates.firstOrNull())?.name
            }
        }.onFailure { graph.logWarn("SIDEBAR_AUTOMAP_RULE_TOOL_FAILED", it) }
        return SidebarToolHelperApi(getToolByAlias, toolSingletonField, toolHelperClass, toolSingletonFactory)
    }

    /**
     * 定位工具基类的 Context 字段与点击处理方法，并给出诊断用的覆盖计数。
     *
     * - 点击处理方法：基类声明的无参 void 方法里，被最多子类覆盖且唯一领先的那个；并列时不下结论。
     * - 识屏工具类：处理方法的实现体里含识屏协议串的唯一子类。
     */
    fun resolveAbsTool(structure: SidebarStructure): SidebarAbsToolApi {
        var handle: String? = null
        var handleCounts: List<String> = emptyList()
        var absToolContextField: String? = null
        var screenIdentifyToolClass: String? = null
        runCatching {
            val absTool = structure.absTool ?: return@runCatching
            val absData = absTool.data() ?: return@runCatching
            absToolContextField =
                absData.fields.firstOrNull { !it.isStatic && it.type == DexAutoMapConstants.DESC_CONTEXT }?.name
            val subclasses =
                graph.classes.values.filter { candidate ->
                    candidate.name != absTool.name && graph.isSubclass(candidate, absTool.name)
                }
            val counts = HashMap<String, Int>()
            for (candidate in subclasses) {
                val data = runCatching { candidate.data() }.getOrNull() ?: continue
                val names = HashSet<String>()
                for (m in data.methods) {
                    if (!m.isStatic && !m.isAbstract && !graph.isCtor(m.name) &&
                        m.params.isEmpty() && m.ret == "V"
                    ) {
                        names.add(m.name)
                    }
                }
                for (name in names) counts[name] = (counts[name] ?: 0) + 1
            }
            val declared =
                absData.methods.filter { m ->
                    !m.isStatic && !graph.isCtor(m.name) && m.params.isEmpty() && m.ret == "V"
                }.filter { m ->
                    val body = runCatching { graph.decodeBody(absTool, m) }.getOrDefault(SidebarDexBody())
                    if (body.calls.any { call ->
                            graph.isCollectionType(call.owner) && call.name in CLEARING_COLLECTION_CALLS
                        }
                    ) return@filter false
                    if (body.fields.any { f -> !f.isStatic && !f.read && graph.isCollectionType(f.type) }) return@filter false
                    true
                }.map { it.name }.distinct()
            val ranked =
                declared.filter { (counts[it] ?: 0) > 0 }
                    .sortedByDescending { counts[it] ?: 0 }
                    .map { it to (counts[it] ?: 0) }
            val top = ranked.firstOrNull()
            handle =
                if (top != null && ranked.count { it.second == top.second } == 1) top.first else null
            handleCounts = ranked.take(6).map { (name, count) -> name + "=" + count }
            if (handle != null) {
                val handleMethod = handle
                val identify =
                    subclasses.filter { candidate ->
                        val data = runCatching { candidate.data() }.getOrNull() ?: return@filter false
                        val override = data.methods.firstOrNull { m ->
                            !m.isStatic && !m.isAbstract && !graph.isCtor(m.name) && m.name == handleMethod &&
                                m.params.isEmpty() && m.ret == "V" && m.codeOff > 0
                        } ?: return@filter false
                        val body = runCatching { graph.decodeBody(candidate, override) }.getOrNull() ?: return@filter false
                        body.constStrings.any { it.contains(SCREEN_IDENTIFY_MARK) }
                    }.map { it.name }.distinct()
                screenIdentifyToolClass = identify.singleOrNull()
            }
        }.onFailure { graph.logWarn("SIDEBAR_AUTOMAP_RULE_ABSTOOL_FAILED", it) }
        return SidebarAbsToolApi(handle, handleCounts, absToolContextField, screenIdentifyToolClass)
    }
}
