package io.github.hoerire.free.apps

import android.util.Log
import io.github.hoerire.free.logic.PanelAutoMapCode
import io.github.hoerire.free.logic.PanelAutoMapDex
import io.github.hoerire.free.logic.PanelAutoMapDexFormat
import io.github.hoerire.free.logic.PanelAutoMapException
import io.github.hoerire.free.logic.PanelAutoMapRules
import io.github.hoerire.free.logic.PanelDexBody
import io.github.hoerire.free.logic.PanelDexClass
import io.github.hoerire.free.logic.PanelDexFieldInfo
import io.github.hoerire.free.logic.PanelDexInsn
import io.github.hoerire.free.logic.PanelDexMethodInfo
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.IdentityHashMap
import java.util.zip.ZipFile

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

internal object PanelAutoMap {
    private const val TAG = "FreePanelAutoMap"
    private const val MAX_DEX_BYTES = DexAutoMapConstants.MAX_DEX_BYTES
    private const val MAX_DEX_FILES = DexAutoMapConstants.MAX_DEX_FILES

    private const val DESC_CONTEXT = DexAutoMapConstants.DESC_CONTEXT
    private const val DESC_VIEW_GROUP = "Landroid/view/ViewGroup;"
    private const val DESC_LIST = "Ljava/util/List;"
    private const val DESC_STRING = DexAutoMapConstants.DESC_STRING
    private const val DESC_CHAR_SEQUENCE = "Ljava/lang/CharSequence;"
    private const val DESC_KEY_EVENT = "Landroid/view/KeyEvent;"
    private const val DESC_OBJECT = DexAutoMapConstants.DESC_OBJECT
    private const val DESC_Z = "Z"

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
                    readDexEntries(path)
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
        return Analyzer(classes).build()
    }

    private fun readDexEntries(path: String): List<ByteArray> {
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
                        if (total > MAX_DEX_BYTES) throw PanelAutoMapException("DEX_TOO_LARGE")
                        output.write(buffer, 0, read)
                    }
                    result.add(output.toByteArray())
                }
            }
        }
        return result
    }

    /** 更多面板的侧边栏 dex 解析的规则执行器：按类图定位成员并组装 [PanelAutoMapResult]。 */
    private class Analyzer(val classes: LinkedHashMap<String, PanelDexClass>) {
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

        private fun isCollectionType(type: String): Boolean = PanelAutoMapRules.isCollectionType(type, format)

        private fun isCtor(name: String): Boolean = PanelAutoMapRules.isCtor(name)

        fun symbol(owner: PanelDexClass, m: PanelDexMethodInfo): PanelSymbol =
            PanelSymbol(owner.name, m.name, m.params, m.ret, m.isStatic)

        fun fieldSymbol(owner: PanelDexClass, f: PanelDexFieldInfo): PanelField =
            PanelField(owner.name, f.name, f.type, f.isStatic)

        private class CallbackMapping(val adapterField: String, val holderClass: String, val holderField: String)

        /** EntryBean 5 参构造的参数语义；推断在 logic/PanelAutoMapRules。 */
        private fun resolveEntryCtorParams(entryCls: PanelDexClass, entryFields: Map<String, String>): List<String> =
            PanelAutoMapRules.entryCtorParams(
                entryMethods = methods(entryCls),
                entryFields = entryFields,
                format = format,
                readParamOrigins = { m -> PanelAutoMapCode.paramOrigins(entryCls, m) },
                readHierarchyNames = { hierarchy(entryCls).map { it.name }.toSet() },
                readInsns = { m -> insns(entryCls, m) },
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
                format = format,
                entryHierarchy = { hierarchy(entryCls) },
                methods = { c -> methods(c) },
                body = { c, gm -> body(c, gm) },
                readParamOrigins = { PanelAutoMapCode.paramOrigins(launcher, m) },
                readInsns = { insns(launcher, m) },
            )
        }

        fun findEntryBeanClass(): Pair<PanelDexClass, DexAutoMapConstants.ParcelSchema>? {
            val found = ArrayList<Pair<PanelDexClass, DexAutoMapConstants.ParcelSchema>>()
            for (candidate in classes.values) {
                val data = runCatching { candidate.data() }.getOrNull() ?: continue
                val hierarchyNames = hierarchy(candidate).map { it.name }.toSet()
                for (m in data.methods) {
                    if (m.isStatic || m.isAbstract || isCtor(m.name)) continue
                    if (m.params != listOf("Landroid/os/Parcel;", "I") || m.ret != "V" || m.codeOff <= 0) continue
                    val reads = runCatching { rawBody(candidate, m) }.getOrNull()?.fields?.filter { access ->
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
            for (candidate in classes.values) {
                val data = runCatching { candidate.data() }.getOrNull() ?: continue
                if (data.fields.none { it.isStatic && it.type == candidate.name }) continue
                for (m in data.methods) {
                    if (m.isStatic || m.isAbstract || isCtor(m.name) || m.codeOff <= 0 || m.ret != entryDesc) continue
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
            for (candidate in classes.values) {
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
            for (candidate in classes.values) {
                val data = runCatching { candidate.data() }.getOrNull() ?: continue
                if (data.fields.none { it.isStatic && it.type == candidate.name }) continue
                for (m in data.methods) {
                    if (m.isStatic || m.isAbstract || isCtor(m.name)) continue
                    if (m.params != listOf(DESC_STRING) || !m.ret.startsWith("L") || !m.ret.endsWith(";")) continue
                    val target = cls(m.ret) ?: continue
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
                        if (declared.isStatic || isCtor(declared.name) || declared.params.isNotEmpty() || declared.ret != "V") continue
                        var count = 0
                        for (sub in subs) {
                            val subData = runCatching { sub.data() }.getOrNull() ?: continue
                            if (subData.methods.any { over ->
                                    !over.isStatic && !over.isAbstract && !isCtor(over.name) &&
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
                hierarchy(launcher).firstOrNull { c ->
                    fields(c).any { !it.isStatic && isCollectionType(it.type) }
                } ?: return null
            val dataField = fields(proxy).firstOrNull { !it.isStatic && isCollectionType(it.type) }?.name ?: return null
            val launcherData = runCatching { launcher.data() }.getOrNull() ?: return null
            val clearCalls = setOf("clear", "remove", "removeAll", "retainAll", "removeIf")
            val mutateCalls = clearCalls + setOf("add", "addAll")
            fun readsData(body: PanelDexBody): Boolean =
                body.fields.any { it.owner == proxy.name && it.name == dataField && it.read }
            fun mutates(body: PanelDexBody): Boolean =
                body.calls.any { call -> isCollectionType(call.owner) && call.name in mutateCalls }
            val candidates =
                launcherData.methods.filter { m ->
                    if (m.isStatic || m.isAbstract || isCtor(m.name)) return@filter false
                    if (m.params.isNotEmpty() || m.ret != "V" || m.codeOff <= 0) return@filter false
                    val body = runCatching { rawBody(launcher, m) }.getOrDefault(PanelDexBody())
                    if (!readsData(body)) return@filter false
                    val touchesData = body.fields.any { f -> f.owner == proxy.name && f.name == dataField }
                    if (touchesData && body.calls.any { call ->
                            isCollectionType(call.owner) && call.name in clearCalls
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
                        val calleeBody = runCatching { rawBody(launcher, callee) }.getOrNull() ?: return@any false
                        readsData(calleeBody) && mutates(calleeBody)
                    }
                }
            return candidates.singleOrNull()
        }

        fun build(): PanelAutoMapResult {
            val allPanelCls = findSuffix("/panelview/edgepanel/allpanel/AllAppPanelView;")
            val adapterCls = findSuffix("/panelview/edgepanel/allpanel/AllAppRecyclerAdapter;")
            val searchCls = findSuffix("/panelview/edgepanel/utils/SearchHelper;")
            val routerCls = findSuffix("/data/viewdatahandlers/AllAppDataHandlerImpl;")
            val vdhCls = findSuffix("/data/viewdatahandlers/ViewDataHandlerImpl;")
            val mainCls = findSuffix("/edgepanel/PanelMainView;")
            val userCls = findSuffix("/edgepanel/mainpanel/UserPanelView;")
            val dataCls = findSuffix("/edgepanel/data/AppLabelData;")
            val titleCls = findSuffix("/panelview/edgepanel/data/TitleLabelData;")
            val entryMatch = findEntryBeanClass()
            val entryCls = entryMatch?.first
            val itemCls = entryCls?.superName?.let { cls(it) }
            val sizeCls = findSuffix("/panelview/edgepanel/utils/MainPanelSizeHelper;")
            val imageCls = findSuffix("/data/viewdatahandlers/ImageDataHandleImpl;")
            val proxyClasses = entryCls?.let { findProxyClasses(it.name) }
            val toolProxyCls = proxyClasses?.first
            val launcherProxyCls = proxyClasses?.second
            val userListAdapterCls = findSuffix("/edgepanel/mainpanel/UserListAdapter;")
            val keyEventDesc = DESC_KEY_EVENT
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

            // ---- entry fields (Parcelable writeToParcel read order) ----
            var entryFieldMap: Map<String, String> = emptyMap()
            runCatching {
                val ec = entryCls ?: return@runCatching
                val data = ec.data() ?: return@runCatching
                val wtp =
                    data.methods.firstOrNull { m ->
                        !m.isStatic && !m.isAbstract && !isCtor(m.name) && m.ret == "V" &&
                            m.params == listOf("Landroid/os/Parcel;", "I") && m.codeOff > 0
                    } ?: return@runCatching
                val hierarchyNames = hierarchy(ec).map { it.name }.toSet()
                val reads =
                    body(ec, wtp).fields.filter { access ->
                        access.read && !access.isStatic && access.owner in hierarchyNames
                    }
                val schema = DexAutoMapConstants.parcelSchemaFor(reads.map { access -> access.type })
                if (schema != null) {
                    val mapped = LinkedHashMap<String, String>(schema.semantics.size)
                    for (index in schema.semantics.indices) mapped[schema.semantics[index]] = reads[index].name
                    entryFieldMap = mapped
                }
            }.onFailure { logWarn("PANEL_AUTOMAP_RULE_ENTRY_FAILED", it) }

            // ---- data handler ----
            val routerDisposableField =
                routerCls?.let { rc ->
                    val all =
                        fields(rc).filter { f ->
                            !f.isStatic &&
                                classes[f.type]?.let { tc ->
                                    methods(tc).any { it.name == "dispose" && it.params.isEmpty() }
                                } == true
                        }
                    val f = all.singleOrNull()
                    if (f == null) null else fieldSymbol(rc, f)
                }
            val routerSubscribe =
                routerCls?.let { rc ->
                    val disposableName = routerDisposableField?.name
                    val disposableType = routerDisposableField?.type
                    val cands =
                        methods(rc).filter { m ->
                            if (m.isStatic || m.codeOff <= 0 || m.params.size != 1 || m.ret != "V") return@filter false
                            if (disposableName == null) return@filter false
                            val b = body(rc, m)
                            val writesDisposable = b.fields.any { f ->
                                !f.read && !f.isStatic && f.owner == rc.name && f.name == disposableName
                            }
                            // ColorOS 15 的退订方法也带 1 个参数并写回 mDisposable=null，按 dispose 调用排除。
                            val disposes = disposableType != null && b.calls.any { call ->
                                call.owner == disposableType && call.name == "dispose" && call.params.isEmpty()
                            }
                            writesDisposable && b.calls.isNotEmpty() && !disposes
                        }
                    if (cands.size == 1) symbol(rc, cands[0]) else null
                }
            val routerUnsubscribe =
                routerCls?.let { rc ->
                    val cands =
                        methods(rc).filter { m ->
                            !m.isStatic && m.params.size <= 1 && m.ret == "V" && m.codeOff > 0 &&
                                body(rc, m).calls.any { it.name == "dispose" && it.params.isEmpty() }
                        }
                    if (cands.size == 1) symbol(rc, cands[0]) else null
                }
            val clickDispatch =
                routerCls?.let { rc ->
                    val labelDesc = dataCls?.name ?: return@let null
                    val cands =
                        methods(rc).filter { m ->
                            !m.isStatic && m.params.size == 2 && m.params[0] == labelDesc &&
                                m.params[1] == DESC_Z && m.ret == "V"
                        }
                    if (cands.size == 1) symbol(rc, cands[0]) else null
                }
            val dataHandlerOut =
                DataHandlerApi(
                    subscribe = routerSubscribe,
                    clickDispatch = clickDispatch,
                    disposableField = routerDisposableField,
                )

            // ---- AllAppPanelView methods ----
            val getAllAppAdapter =
                allPanelCls?.let { ac ->
                    val adapterDesc = adapterCls?.name
                    val zeroArg =
                        methods(ac).filter { m ->
                            !m.isStatic && m.params.isEmpty() &&
                                (adapterDesc == null || m.ret == adapterDesc)
                        }
                    val direct = zeroArg.singleOrNull()
                    // ColorOS 15 没有零参 getAllAppAdapter；适配器由带 List/View 参数的唯一工厂方法创建。
                    val factory =
                        if (direct == null && adapterDesc != null) {
                            methods(ac).filter { m ->
                                !m.isStatic && !m.isAbstract && m.codeOff > 0 && m.params.isNotEmpty() &&
                                    m.ret == adapterDesc
                            }.singleOrNull()
                        } else {
                            null
                        }
                    (direct ?: factory)?.let { symbol(ac, it) }
                }
            val getSearchHelper =
                allPanelCls?.let { ac ->
                    val searchDesc = searchCls?.name
                    val cands =
                        methods(ac).filter { m ->
                            !m.isStatic && m.params.isEmpty() &&
                                (searchDesc == null || m.ret == searchDesc)
                        }
                    if (cands.size == 1) symbol(ac, cands[0]) else null
                }
            val directCtors =
                allPanelCls?.let { ac ->
                    methods(ac).filter { m ->
                        m.name == "<init>" && m.codeOff > 0 && m.params.contains(DESC_CONTEXT)
                    }
                }.orEmpty()
            val directCtorMethod =
                directCtors.firstOrNull { it.params.size == 1 && it.params[0] == DESC_CONTEXT }
                    ?: directCtors.firstOrNull { it.params.size == 2 && it.params[0] == DESC_CONTEXT }
            val directCtor = if (allPanelCls != null && directCtorMethod != null) symbol(allPanelCls, directCtorMethod) else null
            val showAllPanel =
                allPanelCls?.let { ac ->
                    val imageName = imageCls?.name
                    val cands =
                        methods(ac).filter { m ->
                            !m.isStatic && m.params.size == 1 && m.params[0] == DESC_Z && m.ret == "V" &&
                                m.codeOff > 0 &&
                                body(ac, m).calls.any { call ->
                                    imageName != null && call.owner == imageName
                                }
                        }
                    if (cands.size == 1) symbol(ac, cands[0]) else null
                }
            // ---- SearchHelper ----
            val searchViewField =
                searchCls?.let { sc ->
                    val cands = fields(sc).filter { f -> !f.isStatic && f.type.endsWith("/COUISearchBar;") }
                    cands.singleOrNull()?.let { fieldSymbol(sc, it) }
                }
            val cancelSearch =
                allPanelCls?.let { ac ->
                    val searchDesc = searchCls?.name
                    val searchBarType = searchViewField?.type
                    if (searchDesc == null || searchBarType == null) {
                        null
                    } else {
                        val cands =
                            methods(ac).filter { m ->
                                if (m.codeOff <= 0 || isCtor(m.name)) return@filter false
                                val b = body(ac, m)
                                b.fields.any { f -> f.read && f.owner == ac.name && f.type == searchDesc } &&
                                    b.calls.any { call -> call.owner == searchBarType }
                            }
                        if (cands.size == 1) symbol(ac, cands[0]) else null
                    }
                }
            val currentDataList =
                allPanelCls?.let { ac ->
                    val getter = getAllAppAdapter?.let { sym ->
                        findMethodExact(ac, sym.name, sym.params, sym.ret)
                    }
                    if (getter != null && searchCls != null) {
                        val names = body(ac, getter).calls.filter { call ->
                            call.owner == searchCls.name && call.params.isEmpty() &&
                                call.ret == DESC_LIST && !call.name.startsWith("<")
                        }.map { it.name }.distinct()
                        if (names.size == 1) {
                            methods(searchCls).firstOrNull { m ->
                                m.name == names[0] && m.params.isEmpty() && m.ret == DESC_LIST
                            }?.let { symbol(searchCls, it) }
                        } else null
                    } else null
                } ?: searchCls?.let { sc ->
                    // ColorOS 15 的适配器工厂从参数收 List，不再有「面板 getter 调 SearchHelper」的链路。
                    // 回退：找被本类 clear/addAll 灌入数据的那个无参 List getter（原始全量列表）。
                    val listGetters =
                        methods(sc).filter { m ->
                            !m.isStatic && !m.isAbstract && !isCtor(m.name) && m.params.isEmpty() &&
                                m.ret == DESC_LIST && m.codeOff > 0
                        }
                    val getterNames = listGetters.map { it.name }.toSet()
                    val filled = LinkedHashSet<String>()
                    for (m in methods(sc)) {
                        if (m.codeOff <= 0) continue
                        val calls = body(sc, m).calls
                        // 只有 addAll 才是真正灌入数据的方法；只 clear 的是切换搜索结果/清空视图。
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
                        listGetters.firstOrNull { it.name == name }?.let { symbol(sc, it) }
                    }
                }
            val currentDataListDelegateField =
                searchCls?.let { sc ->
                    currentDataList?.let { sym ->
                        val m = findMethodExact(sc, sym.name, sym.params, sym.ret) ?: return@let null
                        val f = body(sc, m).fields.firstOrNull { x ->
                            x.read && x.owner == sc.name && isLazyType(x.type)
                        }
                        if (f == null) null else fields(sc).firstOrNull { it.name == f.name && !it.isStatic }?.let { fieldSymbol(sc, it) }
                    }
                }
            val getAppDataHandler =
                searchCls?.let { sc ->
                    val routerDesc = routerCls?.name
                    methods(sc).firstOrNull { m ->
                        !m.isStatic && m.params.isEmpty() && !isCtor(m.name) &&
                            (routerDesc == null || m.ret == routerDesc)
                    }?.let { symbol(sc, it) }
                }
            var appDataHandlerDelegateField: PanelField? = null
            if (getAppDataHandler != null && searchCls != null) {
                val m = findMethodExact(searchCls, getAppDataHandler.name, getAppDataHandler.params, getAppDataHandler.ret)
                if (m != null) {
                    val f = body(searchCls, m).fields.firstOrNull { x ->
                        x.read && x.owner == searchCls.name && isLazyType(x.type)
                    }
                    if (f != null) {
                        appDataHandlerDelegateField =
                            fields(searchCls).firstOrNull { it.name == f.name && !it.isStatic }?.let { fieldSymbol(searchCls, it) }
                    }
                }
            }
            val loadData =
                searchCls?.let { sc ->
                    if (routerSubscribe == null) null else {
                        val subscribeSymbol = routerSubscribe
                        val routerDesc = routerCls?.name
                        val cands =
                            methods(sc).filter { m ->
                                !m.isStatic && m.params.isEmpty() && m.ret == "V" && m.codeOff > 0 &&
                                    body(sc, m).calls.any { call ->
                                        call.owner == routerDesc && call.name == subscribeSymbol.name &&
                                            call.params.size == subscribeSymbol.params.size
                                    }
                            }
                        if (cands.size == 1) symbol(sc, cands[0]) else null
                    }
                }
            val stopLoadData =
                searchCls?.let { sc ->
                    if (routerUnsubscribe == null) null else {
                        val unsubscribeSymbol = routerUnsubscribe
                        val routerDesc = routerCls?.name
                        val cands =
                            methods(sc).filter { m ->
                                !m.isStatic && m.params.isEmpty() && m.ret == "V" && m.codeOff > 0 &&
                                    body(sc, m).calls.any { call ->
                                        call.owner == routerDesc && call.name == unsubscribeSymbol.name
                                    }
                            }
                        if (cands.size == 1) symbol(sc, cands[0]) else null
                    }
                }
            val consumerField =
                searchCls?.let { sc ->
                    val subscribe = routerSubscribe ?: return@let null
                    val paramType = subscribe.params.firstOrNull() ?: return@let null
                    if (paramType == DESC_OBJECT) null
                    else {
                        val cands = fields(sc).filter { f -> !f.isStatic && f.type == paramType }
                        if (cands.size == 1) fieldSymbol(sc, cands[0]) else null
                    }
                }

            // ---- Adapter ----
            val adapterDataField =
                adapterCls?.let { ac ->
                    val cands = fields(ac).filter { f -> !f.isStatic && f.type == DESC_LIST }
                    if (cands.size == 1) {
                        fieldSymbol(ac, cands[0])
                    } else {
                        val getItemCount = methods(ac).firstOrNull { it.name == "getItemCount" && it.params.isEmpty() }
                        val readNames =
                            getItemCount?.let { body(ac, it).fields.filter { f -> f.read && f.owner == ac.name }.map { it.name } }.orEmpty()
                        cands.firstOrNull { it.name in readNames }?.let { fieldSymbol(ac, it) }
                    }
                }
            val onCreateVH =
                adapterCls?.let { ac ->
                    val cands =
                        methods(ac).filter { m ->
                            !m.isStatic && m.params.size == 2 && m.params[0] == DESC_VIEW_GROUP &&
                                m.params[1] == "I" && m.codeOff > 0 && m.ret != "V"
                        }
                    // ColorOS 15 同时保留 bridge(返回基类) 与真实实现(返回具体 Holder)，排除 synthetic/bridge。
                    cands.filter { m -> (m.flags and 0x1040) == 0 }.singleOrNull() ?: cands.singleOrNull()
                }
            var itemClickField: PanelField? = null
            runCatching {
                val ac = adapterCls ?: return@runCatching
                val creating = onCreateVH ?: return@runCatching
                if (adapterDataField == null) return@runCatching
                val cbFields = fields(ac).filter { !it.isStatic && isFuncInterface(it.type, 2) }.map { it.name }.toSet()
                val adapterFieldType = fields(ac).associate { it.name to it.type }

                fun typeMatches(af: String, holderOwner: String, holderField: String): Boolean {
                    val hf = fields(cls(holderOwner)).firstOrNull { it.name == holderField } ?: return false
                    return hf.type == adapterFieldType[af]
                }

                val mappings = ArrayList<CallbackMapping>()
                val regMap = HashMap<Int, String>()
                for (it in insns(ac, creating)) {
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
                        val oc = cls(ref.owner)
                        if (oc != null) {
                            val callee = methods(oc).firstOrNull { x ->
                                x.name == ref.name && x.params == ref.params && x.ret == ref.ret
                            }
                            if (callee != null) {
                                val calleeBody = body(oc, callee)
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

                // 区分 itemClick：holder 中调用 Function2 且返回 V 的方法。
                val holderClickFields = HashMap<String, String?>()
                for (m in mappings.map { it.holderClass }.distinct()) {
                    val hc = cls(m) ?: continue
                    var clickField: String? = null
                    for (hm in methods(hc)) {
                        if (hm.codeOff <= 0) continue
                        val hb = body(hc, hm)
                        if (!hb.calls.any { x -> x.name == "invoke" && x.params.size == 2 }) continue
                        val hf = hb.fields.firstOrNull { x ->
                            x.read && x.owner == hc.name && isFuncInterface(x.type, 2)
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
                    name?.let { n -> fields(ac).firstOrNull { it.name == n && !it.isStatic }?.let { fieldSymbol(ac, it) } }
                itemClickField = findAdapterField(clickAdapterField)
            }.onFailure { logWarn("PANEL_AUTOMAP_RULE_ADAPTER_CALLBACKS_FAILED", it) }

            val observerInfo =
                adapterCls?.let { ac ->
                    val chain = hierarchy(ac).drop(1)
                    val registerM = chain.asSequence().mapNotNull { c ->
                        methods(c).firstOrNull { m -> m.name == "registerAdapterDataObserver" && m.params.size == 1 && m.ret == "V" }
                    }.firstOrNull()
                    val observerDesc = registerM?.params?.firstOrNull()
                    val notifyCls = chain.firstOrNull { c ->
                        methods(c).any { m -> m.name == "notifyDataSetChanged" && m.params.isEmpty() && m.ret == "V" }
                    }
                    fun resolveObserverTarget(notifyName: String): String? {
                        if (observerDesc == null || notifyCls == null) return null
                        val startM =
                            methods(notifyCls).firstOrNull { m -> m.name == notifyName && m.params.size == 2 && m.ret == "V" }
                                ?: methods(notifyCls).firstOrNull { m -> m.name == notifyName && m.params.isEmpty() && m.ret == "V" }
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
                            val b = body(nodeClass, nodeMethod)
                            for (call in b.calls) {
                                if (call.owner == observerDesc) return call.name
                                if (call.owner.startsWith("Ljava/")) continue
                                val tc = cls(call.owner) ?: continue
                                val tm = methods(tc).firstOrNull { x ->
                                    x.name == call.name && x.params == call.params && x.ret == call.ret
                                } ?: continue
                                if (tm.codeOff > 0) queue.add(Triple(tc, tm, nodeDepth + 1))
                            }
                        }
                        return null
                    }
                    Triple(observerDesc, resolveObserverTarget("notifyDataSetChanged"), resolveObserverTarget("notifyItemRangeInserted"))
                }
            val adapterSuperChain = adapterCls?.let { hierarchy(it).drop(1) }.orEmpty()
            var notifyOwner: PanelDexClass? = null
            var notifyInfo: PanelDexMethodInfo? = null
            var registerOwner: PanelDexClass? = null
            var registerInfo: PanelDexMethodInfo? = null
            var rangeOwner: PanelDexClass? = null
            var rangeInfo: PanelDexMethodInfo? = null
            for (chainCls in adapterSuperChain) {
                if (notifyInfo == null) {
                    val m = methods(chainCls).firstOrNull { it.name == "notifyDataSetChanged" && it.params.isEmpty() && it.ret == "V" }
                    if (m != null) {
                        notifyOwner = chainCls
                        notifyInfo = m
                    }
                }
                if (rangeInfo == null) {
                    val m = methods(chainCls).firstOrNull { m ->
                        m.name == "notifyItemRangeInserted" && m.params.size == 2 &&
                            m.params[0] == "I" && m.params[1] == "I" && m.ret == "V"
                    }
                    if (m != null) {
                        rangeOwner = chainCls
                        rangeInfo = m
                    }
                }
                if (registerInfo == null) {
                    val m = methods(chainCls).firstOrNull { it.name == "registerAdapterDataObserver" && it.params.size == 1 && it.ret == "V" }
                    if (m != null) {
                        registerOwner = chainCls
                        registerInfo = m
                    }
                }
            }
            val notifyMethodSymbols = ArrayList<PanelSymbol>()
            val seenNotify = HashSet<String>()
            for (chainCls in adapterSuperChain) {
                for (m in methods(chainCls)) {
                    if (m.isStatic || m.isAbstract || isCtor(m.name)) continue
                    if (!m.name.startsWith("notify") || m.ret != "V" || m.codeOff <= 0) continue
                    val sym = symbol(chainCls, m)
                    val key = sym.owner + "#" + sym.name + sym.params.joinToString(",")
                    if (seenNotify.add(key)) notifyMethodSymbols.add(sym)
                }
            }
            val notifySymbol = if (notifyOwner != null && notifyInfo != null) symbol(notifyOwner, notifyInfo) else null
            val rangeSymbol = if (rangeOwner != null && rangeInfo != null) symbol(rangeOwner, rangeInfo) else null
            val registerSymbol = if (registerOwner != null && registerInfo != null) symbol(registerOwner, registerInfo) else null
            val adapterOut =
                AdapterApi(
                    dataField = adapterDataField,
                    itemClickField = itemClickField,
                    observerClass = observerInfo?.first,
                    observerOnChanged = observerInfo?.second,
                    observerOnItemRangeInserted = observerInfo?.third,
                    notifyDataSetChanged = notifySymbol,
                    notifyItemRangeInserted = rangeSymbol,
                    registerAdapterDataObserver = registerSymbol,
                    notifyMethods = notifyMethodSymbols,
                )

            // ---- global scan（一次遍历所有具体方法）----
            val newAllCandidates = ArrayList<Pair<PanelDexClass, PanelDexMethodInfo>>()
            val subscribeCallerFields = LinkedHashSet<String>()
            val searchName = searchCls?.name
            val allPanelName = allPanelCls?.name
            val routerName = routerCls?.name
            val subParams = routerSubscribe?.params
            val subName = routerSubscribe?.name
            for (cls in classes.values) {
                val data = runCatching { cls.data() }.getOrNull() ?: continue
                for (m in data.methods) {
                    if (m.codeOff <= 0) continue
                    val b = runCatching { rawBody(cls, m) }.getOrNull() ?: continue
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
                                f.read && f.owner == searchName && isLazyType(f.type)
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
                        val b = body(c, m)
                        searchDesc != null && b.calls.any { call ->
                            call.owner == searchDesc && call.name == "<init>" &&
                                call.params.size == 1 && call.params[0] == DESC_Z
                        } && b.fields.any { it.read && it.name == "layout_all_app" }
                    } ?: newAllCandidates.firstOrNull { (c, m) ->
                        val b = body(c, m)
                        searchDesc != null && b.calls.any { call ->
                            call.owner == searchDesc && call.name == "<init>" &&
                                call.params.size == 1 && call.params[0] == DESC_Z
                        }
                    } ?: newAllCandidates.firstOrNull()
                } else null
            if (appDataHandlerDelegateField == null && searchCls != null) {
                val fname = subscribeCallerFields.firstOrNull()
                val f = fname?.let { n -> fields(searchCls).firstOrNull { it.name == n && !it.isStatic } }
                if (f != null) appDataHandlerDelegateField = fieldSymbol(searchCls, f)
            }
            val hostFactory =
                newAllSite?.let { (c, m) -> symbol(c, m) }
            val hostCtor =
                newAllSite?.first?.let { hostCls ->
                    val ctors =
                        methods(hostCls).filter { m ->
                            m.name == "<init>" && m.codeOff > 0 && m.params.contains(DESC_CONTEXT)
                        }
                    val picked =
                        ctors.firstOrNull { it.params.size == 2 && it.params[0] == DESC_CONTEXT && it.params[1] == "I" }
                            ?: ctors.firstOrNull { it.params.size == 1 && it.params[0] == DESC_CONTEXT }
                            ?: ctors.firstOrNull { it.params.size == 2 && it.params[0] == DESC_CONTEXT }
                    picked?.let { symbol(hostCls, it) }
                }

            // ---- PanelMainView ----
            var mainStateType: String? = null
            var mainStateFieldName: String? = null
            var mainStateGetter: PanelSymbol? = null
            var mainPanelGetter: PanelSymbol? = null
            var mainIsLeftGetter: PanelSymbol? = null
            var mainStateCandidates: List<String> = emptyList()
            var mainAllAppsState: String? = null
            if (mainCls != null) {
                val mainMethods = methods(mainCls)
                val keyDispatch =
                    mainMethods.firstOrNull { m -> m.codeOff > 0 && m.params.contains(keyEventDesc) }
                if (keyDispatch != null) {
                    val kb = body(mainCls, keyDispatch)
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
                                body(mainCls, m).fields.any { f ->
                                    f.read && f.owner == mainCls.name && f.name == mainStateFieldName
                                }
                        }?.let { symbol(mainCls, it) }
                }
                if (mainStateGetter == null && mainStateType != null) {
                    mainStateGetter =
                        mainMethods.firstOrNull { m ->
                            !m.isStatic && m.params.isEmpty() && m.ret == mainStateType
                        }?.let { symbol(mainCls, it) }
                }
                val userDesc = userCls?.name
                mainPanelGetter =
                    mainMethods.firstOrNull { m ->
                        !m.isStatic && m.params.isEmpty() && m.codeOff > 0 &&
                            (userDesc == null || m.ret == userDesc) &&
                            body(mainCls, m).fields.any { f -> f.read && f.owner == mainCls.name }
                    }?.let { symbol(mainCls, it) }
                if (newAllSite != null) {
                    val sb = body(newAllSite.first, newAllSite.second)
                    val call = sb.calls.firstOrNull { c ->
                        c.owner == mainCls.name && c.params.isEmpty() && c.ret == DESC_Z
                    }
                    if (call != null) {
                        mainIsLeftGetter =
                            mainMethods.firstOrNull { m ->
                                m.name == call.name && m.params.isEmpty() && m.ret == DESC_Z
                            }?.let { symbol(mainCls, it) }
                    }
                }
                val stateTypeNow = mainStateType
                if (stateTypeNow != null && userCls != null && allPanelCls != null) {
                    runCatching {
                        val stateNames = LinkedHashSet<String>()
                        for (m in methods(userCls)) {
                            if (m.codeOff <= 0) continue
                            val b = body(userCls, m)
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
                    }.onFailure { logWarn("PANEL_AUTOMAP_HOST_STATE_FAILED", it) }
                }
                if (mainAllAppsState == null && stateTypeNow != null && newAllSite != null) {
                    runCatching {
                        val siteBody = body(newAllSite.first, newAllSite.second)
                        val names =
                            siteBody.fields
                                .filter { f -> f.read && f.type == stateTypeNow }
                                .map { it.name }
                                .distinct()
                        if (names.size == 1) mainAllAppsState = names[0]
                    }.onFailure { logWarn("PANEL_AUTOMAP_HOST_STATE_FAILED", it) }
                }
                if (stateTypeNow != null) {
                    val all =
                        mainMethods.filter { m ->
                            !m.isStatic && !m.isAbstract && !isCtor(m.name) && m.params.size == 1 &&
                                m.params[0] == stateTypeNow && m.ret == "V"
                        }
                    val complex =
                        all.filter { m ->
                            runCatching { body(mainCls, m).fields.size > 1 }.getOrDefault(false)
                        }
                    val accessors = all.filter { it !in complex }
                    mainStateCandidates = (complex + accessors).map { it.name }.distinct()
                }
            }

            // ---- ViewDataHandlerImpl ----
            var vdhSingletonField: PanelField? = null
            var vdhPanelMainField: PanelField? = null
            var vdhPanelMainGetter: PanelSymbol? = null
            var vdhResidentField: PanelField? = null
            var vdhResidentGetter: PanelSymbol? = null
            var vdhShowPanel: PanelSymbol? = null
            var vdhStateType: String? = null
            var vdhPanelMainBuilder: PanelSymbol? = null
            if (vdhCls != null) {
                val vdhMethods = methods(vdhCls)
                val vdhFields = fields(vdhCls)
                vdhSingletonField =
                    vdhFields.firstOrNull { it.isStatic && it.type == vdhCls.name }
                        ?.let { fieldSymbol(vdhCls, it) }
                val mainDesc = mainCls?.name
                vdhPanelMainField =
                    vdhFields.firstOrNull { it.isStatic && mainDesc != null && it.type == mainDesc }
                        ?.let { fieldSymbol(vdhCls, it) }
                vdhPanelMainGetter =
                    vdhMethods.firstOrNull { m ->
                        !m.isStatic && m.params.isEmpty() && mainDesc != null && m.ret == mainDesc
                    }?.let { symbol(vdhCls, it) }
                val residentDesc =
                    vdhFields.firstOrNull { it.isStatic && it.type.endsWith("/IResidentProcessHandler;") }?.type
                        ?: classes.values.firstOrNull { it.name.endsWith("/IResidentProcessHandler;") }?.name
                if (residentDesc != null) {
                    vdhResidentField =
                        vdhFields.firstOrNull { it.isStatic && it.type == residentDesc }
                            ?.let { fieldSymbol(vdhCls, it) }
                    vdhResidentGetter =
                        vdhMethods.firstOrNull { m ->
                            !m.isStatic && m.params.isEmpty() && m.ret == residentDesc
                        }?.let { symbol(vdhCls, it) }
                }
                val stateParam = vdhMethods.firstOrNull { m ->
                    m.codeOff > 0 && m.ret == "Z" && m.params.size == 10 &&
                        m.params[0] == DESC_Z && m.params[1].endsWith("/SingleStateType;") &&
                        m.params[2] == "Ljava/lang/Float;" && m.params[3] == "Landroid/graphics/Rect;" &&
                        m.params[4] == "Ljava/lang/Integer;" && m.params[5] == "Ljava/lang/Float;" &&
                        m.params[6] == "Ljava/lang/Integer;" && m.params[7] == "Ljava/lang/Float;" &&
                        m.params[8] == "J" && m.params[9] == DESC_Z
                }?.let { m -> vdhStateType = m.params[1]; m }
                vdhShowPanel = stateParam?.let { symbol(vdhCls, it) }
                if (mainDesc != null) {
                    val panelFieldName = vdhPanelMainField?.name
                    val builders =
                        vdhMethods.filter { m ->
                            m.codeOff > 0 && m.params.isEmpty() && m.ret == "V" &&
                                runCatching {
                                    val b = body(vdhCls, m)
                                    b.news.any { it == mainDesc } &&
                                        (panelFieldName == null || b.fields.any { f ->
                                            !f.read && f.owner == vdhCls.name && f.name == panelFieldName
                                        })
                                }.getOrDefault(false)
                        }
                    vdhPanelMainBuilder = builders.singleOrNull()?.let { symbol(vdhCls, it) }
                }
            }

            // ---- UserPanelView ----
            var userBgColorGetter: PanelSymbol? = null
            var userRecentFiles: PanelSymbol? = null
            var userAllPanelField: PanelField? = null
            var userAllPanelGetter: PanelSymbol? = null
            if (userCls != null) {
                val userMethods = methods(userCls)
                val userSimpleInt = HashSet<String>()
                for (m in userMethods) {
                    if (m.isStatic || !m.params.isEmpty() || m.ret != "I" || m.codeOff <= 0) continue
                    val b = body(userCls, m)
                    if (b.fields.size == 1) {
                        val f = b.fields[0]
                        if (f.read && !f.isStatic && f.owner == userCls.name && f.type == "I" && b.calls.isEmpty()) {
                            userSimpleInt.add(m.name)
                        }
                    }
                }
                if (mainCls != null && sizeCls != null) {
                    for (mm in methods(mainCls)) {
                        if (mm.isStatic || mm.codeOff <= 0) continue
                        val b = body(mainCls, mm)
                        if (!b.calls.any { it.owner == sizeCls.name }) continue
                        val hits =
                            b.calls.filter { it.owner == userCls.name && it.name in userSimpleInt }
                                .map { it.name }.distinct()
                        if (hits.size == 1) {
                            userBgColorGetter =
                                userMethods.firstOrNull { it.name == hits[0] }?.let { symbol(userCls, it) }
                            break
                        }
                    }
                }
                userRecentFiles =
                    userMethods.firstOrNull { m ->
                        !m.isStatic && m.params.size == 1 && m.params[0] == DESC_Z && m.ret == "V" &&
                            m.codeOff > 0 && body(userCls, m).constStrings.any { s ->
                                s.contains("enterRecentPanel") || s.contains("onRecentFileClick")
                            }
                    }?.let { symbol(userCls, it) }
                val allDesc = allPanelCls?.name
                if (allDesc != null) {
                    userAllPanelField =
                        fields(userCls).firstOrNull { it.type == allDesc }?.let { fieldSymbol(userCls, it) }
                    userAllPanelGetter =
                        userMethods.firstOrNull { m ->
                            !m.isStatic && m.params.isEmpty() && m.ret == allDesc
                        }?.let { symbol(userCls, it) }
                }
            }

            // ---- Beans ----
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
                        fields(dataCls).firstOrNull { it.type == entryDesc }
                            ?.let { fieldSymbol(dataCls, it) }
                    labelEntryGetter =
                        methods(dataCls).firstOrNull { m ->
                            !m.isStatic && m.params.isEmpty() && m.ret == entryDesc
                        }?.let { symbol(dataCls, it) }
                    appLabelCtor =
                        methods(dataCls).firstOrNull { m ->
                            m.name == "<init>" && m.params.size == 1 && m.params[0] == entryDesc
                        }?.let { symbol(dataCls, it) }
                }
            }
            if (titleCls != null) {
                titleTextField =
                    fields(titleCls).firstOrNull { it.type == DESC_CHAR_SEQUENCE }?.let { fieldSymbol(titleCls, it) }
                titleKeyField =
                    fields(titleCls).firstOrNull { it.type == DESC_STRING }?.let { fieldSymbol(titleCls, it) }
                titleViewTypeField =
                    fields(titleCls).firstOrNull { it.type.endsWith("/ViewType;") }?.let { fieldSymbol(titleCls, it) }
                val vt = titleViewTypeField
                if (vt != null) {
                    val cands =
                        methods(titleCls).filter { m ->
                            !m.isStatic && m.params.size == 1 && m.params[0] == vt.type && m.ret == "V" &&
                                m.codeOff > 0 && body(titleCls, m).fields.any { f ->
                                    !f.read && f.owner == titleCls.name && f.name == vt.name
                                }
                        }
                    if (cands.size == 1) titleSetViewType = symbol(titleCls, cands[0])
                }
                titleCtor =
                    methods(titleCls).firstOrNull { m ->
                        m.name == "<init>" && m.params.size == 2 &&
                            m.params[0] == DESC_CHAR_SEQUENCE && m.params[1] == DESC_STRING && m.ret == "V"
                    }?.let { symbol(titleCls, it) }
            }
            if (entryCls != null) {
                val cands =
                    methods(entryCls).filter { m ->
                        if (m.name != "<init>" || m.params.size != 5) return@filter false
                        val sorted = m.params.sorted().joinToString(",")
                        val modern =
                            listOf("I", "I", DESC_STRING, DESC_STRING, DESC_STRING).sorted().joinToString(",")
                        val legacy =
                            listOf("I", "Z", DESC_STRING, DESC_STRING, DESC_STRING).sorted().joinToString(",")
                        sorted == modern || sorted == legacy
                    }
                entryCtor5 = cands.firstOrNull()?.let { symbol(entryCls, it) }
            }
            var clickTypeField: PanelField? = null
            if (itemCls != null && entryFieldMap.isNotEmpty()) {
                val iconName = entryFieldMap["iconRes"]
                val typeName = entryFieldMap["type"]
                if (iconName != null && typeName != null) {
                    val ints = fields(itemCls).filter { !it.isStatic && it.type == "I" }.map { it.name }
                    val rest = ints.filter { it != iconName && it != typeName }
                    if (rest.size == 1) {
                        fields(itemCls).firstOrNull { it.name == rest[0] && !it.isStatic }
                            ?.let { clickTypeField = fieldSymbol(itemCls, it) }
                    }
                }
            }

            val entryFiveArgCtorParams =
                if (entryCls != null && entryFieldMap.isNotEmpty()) {
                    resolveEntryCtorParams(entryCls, entryFieldMap)
                } else {
                    emptyList()
                }
            // ---- 工具代理（单例 / 按别名取条目 / 按需加载）----
            var toolProxyOut = ToolProxyApi()
            if (toolProxyCls != null && entryCls != null) {
                val tCls: PanelDexClass = toolProxyCls
                val eCls: PanelDexClass = entryCls
                val toolFields = fields(tCls)
                val singleton = toolFields.firstOrNull { it.isStatic && it.type == tCls.name }
                val singletonName = singleton?.name
                fun readsSingleton(m: PanelDexMethodInfo): Boolean =
                    singletonName != null && body(tCls, m).fields.any { f ->
                        f.read && f.isStatic && f.owner == tCls.name && f.name == singletonName
                    }
                fun writesSingleton(m: PanelDexMethodInfo): Boolean =
                    singletonName != null && body(tCls, m).fields.any { f ->
                        !f.read && f.isStatic && f.owner == tCls.name && f.name == singletonName
                    }
                val getInstance =
                    methods(tCls).firstOrNull { m ->
                        m.isStatic && !m.isAbstract && m.codeOff > 0 && m.params.isEmpty() &&
                            m.ret == tCls.name && readsSingleton(m) &&
                            !body(tCls, m).news.contains(tCls.name)
                    }
                val initInstance =
                    methods(tCls).firstOrNull { m ->
                        m.isStatic && !m.isAbstract && m.codeOff > 0 && m.params.isEmpty() &&
                            m.ret == tCls.name &&
                            body(tCls, m).news.contains(tCls.name) &&
                            (singletonName == null || writesSingleton(m))
                    }
                val getBeanCands =
                    methods(tCls).filter { m ->
                        !m.isStatic && !m.isAbstract && m.codeOff > 0 && m.params.size == 1 &&
                            m.params[0] == DESC_STRING && m.ret == eCls.name
                    }
                val getBean = getBeanCands.singleOrNull()
                val helperName = findToolHelperClass()?.name
                val loadCands = ArrayList<PanelDexMethodInfo>()
                if (helperName != null) {
                    val helper: String = helperName
                    for (m in methods(tCls)) {
                        if (m.isStatic || m.isAbstract || m.codeOff <= 0) continue
                        if (!m.params.isEmpty() || m.ret != "V") continue
                        val b = body(tCls, m)
                        if (b.calls.any { it.owner == helper } || b.fields.any { it.owner == helper }) {
                            loadCands.add(m)
                        }
                    }
                }
                toolProxyOut =
                    ToolProxyApi(
                        singletonField = singleton?.let { fieldSymbol(tCls, it) },
                        getInstance = getInstance?.let { symbol(tCls, it) },
                        initInstance = initInstance?.let { symbol(tCls, it) },
                        getBean = getBean?.let { symbol(tCls, it) },
                        loadIfNeeded = loadCands.singleOrNull()?.let { symbol(tCls, it) },
                    )
            }

            // ---- LauncherAppProxy（单例 / 加载 / find / create）----
            var launcherProxyOut = LauncherProxyApi()
            if (launcherProxyCls != null && entryCls != null) {
                val lCls: PanelDexClass = launcherProxyCls
                val eCls: PanelDexClass = entryCls
                val singleton = fields(lCls).firstOrNull { it.isStatic && it.type == lCls.name }
                val launcherLoad = resolveLauncherLoad(lCls)
                val loadCands = listOfNotNull(launcherLoad)
                val threeArg =
                    methods(lCls).filter { m ->
                        !m.isStatic && !m.isAbstract && m.codeOff > 0 && m.ret == eCls.name &&
                            m.params.size == 3 &&
                            m.params.count { it == DESC_STRING } == 2 &&
                            (m.params.count { it == "I" } == 1 || m.params.count { it == "Z" } == 1)
                    }
                val createCands =
                    threeArg.filter { m ->
                        // 创建路径会调用返回 EntryBean 的工厂方法；查找路径只扫描继承集合。
                        body(lCls, m).calls.any { it.ret == eCls.name }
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
                        singletonField = singleton?.let { fieldSymbol(lCls, it) },
                        loadAllIfNeeded = loadCands.singleOrNull()?.let { symbol(lCls, it) },
                        findInCache = findCache?.let { symbol(lCls, it) },
                        createAndAdd = createAdd?.let { symbol(lCls, it) },
                        findParams = findParams,
                        createParams = createParams,
                    )
            }

            // ---- UserListAdapter（主面板行数据 List 字段）----
            var userListAdapterOut = UserListAdapterApi()
            if (userListAdapterCls != null) {
                val uCls: PanelDexClass = userListAdapterCls
                val listCands =
                    fields(uCls).filter { f -> !f.isStatic && f.type == DESC_LIST }
                val getItemCount =
                    methods(uCls).firstOrNull { m ->
                        m.name == "getItemCount" && m.params.isEmpty() && m.ret == "I" && m.codeOff > 0
                    }
                val readNames =
                    if (getItemCount != null) {
                        body(uCls, getItemCount).fields.filter { f ->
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
                        dataField = picked?.let { fieldSymbol(uCls, it) },
                    )
            }

            val hostShowGuardField =
                try {
                    val site = newAllSite
                    val hostCls = userCls
                    if (site == null || hostCls == null) {
                        null
                    } else {
                        val siteBody = body(site.first, site.second)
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
                                val c = cls(newName) ?: continue
                                val run =
                                    methods(c).firstOrNull { m ->
                                        !m.isStatic && !m.isAbstract && m.name == "run" &&
                                            m.params.isEmpty() && m.ret == "V" && m.codeOff > 0
                                    } ?: continue
                                val rb = body(c, run)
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
                                fields(hostCls).firstOrNull { f ->
                                    !f.isStatic && f.name == hits.first() && f.type == "Z"
                                }
                            if (info != null) fieldSymbol(hostCls, info) else null
                        } else {
                            null
                        }
                    }
                } catch (caught: Throwable) {
                    logWarn("PANEL_AUTOMAP_HOST_SHOW_GUARD_FAILED", caught)
                    null
                }
            val constructionOut =
                PanelConstruction(
                    directCtor = directCtor,
                    hostFactory = hostFactory,
                    hostCtor = hostCtor,
                    hostAllPanelField = userAllPanelField,
                    hostAllPanelGetter = userAllPanelGetter,
                    hostShowGuardField = hostShowGuardField,
                )
            val panelOut =
                PanelViewApi(
                    allAppAdapter = getAllAppAdapter,
                    searchHelper = getSearchHelper,
                    showAllPanel = showAllPanel,
                    cancelSearch = cancelSearch,
                )
            val searchOut =
                SearchApi(
                    currentDataList = currentDataList,
                    currentDataListDelegateField = currentDataListDelegateField,
                    appDataHandlerGetter = getAppDataHandler,
                    appDataHandlerDelegateField = appDataHandlerDelegateField,
                    loadData = loadData,
                    stopLoadData = stopLoadData,
                    searchStateGetter = null,
                    searchStateField = null,
                    consumerField = consumerField,
                )
            // searchState 依赖 PanelMainView key dispatch，重新在下方补上。
            var searchStateGetter: PanelSymbol? = null
            var searchStateField: PanelField? = null
            if (searchCls != null && mainCls != null) {
                val keyDispatch =
                    methods(mainCls).firstOrNull { m -> m.codeOff > 0 && m.params.contains(keyEventDesc) }
                if (keyDispatch != null) {
                    val kb = body(mainCls, keyDispatch)
                    val call =
                        kb.calls.firstOrNull { c ->
                            c.owner == searchCls.name && c.params.isEmpty() && c.ret == DESC_Z && !c.name.startsWith("<")
                        }
                    if (call != null) {
                        val getter =
                            methods(searchCls).firstOrNull { m ->
                                m.name == call.name && m.params.isEmpty() && m.ret == DESC_Z
                            }
                        if (getter != null) {
                            searchStateGetter = symbol(searchCls, getter)
                            val f = body(searchCls, getter).fields.firstOrNull { x ->
                                x.read && x.owner == searchCls.name && x.type == DESC_Z
                            }
                            if (f != null) {
                                searchStateField =
                                    fields(searchCls).firstOrNull { it.name == f.name && !it.isStatic }
                                        ?.let { fieldSymbol(searchCls, it) }
                            }
                        }
                    }
                    if (searchStateField == null) {
                        val f = kb.fields.firstOrNull { x ->
                            x.read && x.owner == searchCls.name && x.type == DESC_Z
                        }
                        if (f != null) {
                            searchStateField =
                                fields(searchCls).firstOrNull { it.name == f.name && !it.isStatic }
                                    ?.let { fieldSymbol(searchCls, it) }
                        }
                    }
                }
            }
            val finalSearchOut = searchOut.copy(searchStateGetter = searchStateGetter, searchStateField = searchStateField)
            return PanelAutoMapResult(
                classes = classesOut,
                construction = constructionOut,
                panel = panelOut,
                search = finalSearchOut,
                adapter = adapterOut,
                dataHandler = dataHandlerOut,
                viewDataHandler =
                    ViewDataHandlerApi(
                        singletonField = vdhSingletonField,
                        panelMainField = vdhPanelMainField,
                        panelMainGetter = vdhPanelMainGetter,
                        residentField = vdhResidentField,
                        residentGetter = vdhResidentGetter,
                        showPanel = vdhShowPanel,
                        stateType = vdhStateType,
                        panelMainBuilder = vdhPanelMainBuilder,
                    ),
                mainPanel =
                    MainPanelApi(
                        stateGetter = mainStateGetter,
                        panelGetter = mainPanelGetter,
                        isLeftGetter = mainIsLeftGetter,
                        stateType = mainStateType,
                        stateCandidates = mainStateCandidates,
                        allAppsState = mainAllAppsState,
                    ),
                userPanel =
                    UserPanelApi(
                        bgColorGetter = userBgColorGetter,
                        recentFilesMethod = userRecentFiles,
                    ),
                labels =
                    LabelApi(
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
                    ),
                toolProxy = toolProxyOut,
                launcherProxy = launcherProxyOut,
                userListAdapter = userListAdapterOut,
            )
        }
    }
}
