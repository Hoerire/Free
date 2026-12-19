package io.github.hoerire.free.apps

import android.util.Log
import io.github.hoerire.free.logic.PanelAutoMapDex
import io.github.hoerire.free.logic.PanelAutoMapDexFormat
import io.github.hoerire.free.logic.AutoMapException
import io.github.hoerire.free.logic.PanelDexClass
import java.io.File
import java.io.ByteArrayOutputStream
import java.util.zip.ZipFile
import io.github.hoerire.free.logic.PanelAutoMapRules
import io.github.hoerire.free.logic.PanelAutoMapCode
import io.github.hoerire.free.logic.PanelDexBody
import io.github.hoerire.free.logic.PanelDexFieldInfo
import io.github.hoerire.free.logic.PanelDexInsn
import io.github.hoerire.free.logic.PanelDexMethodInfo
import java.util.IdentityHashMap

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
