package io.github.hoerire.free.apps

import android.util.Log
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.IdentityHashMap
import java.util.zip.ZipFile

/**
 * 「更多」面板（AllAppPanelView / SearchHelper / AllAppRecyclerAdapter / AllAppDataHandlerImpl）
 * 的结构化 dex 解析结果。
 *
 * 所有成员名都只由类路径 + 签名 + 字段类型 + 字节码/常量证据推导，不按旧业务方法名兜底。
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
    /** 宿主里含 new-instance AllAppPanelView 的方法（旧 startEnter...，新 UserPanelView.v0）。 */
    val hostFactory: PanelSymbol? = null,
    /** 宿主工厂方法所在类上可用的 View 构造（脱离窗口的 UserPanelView 实例；旧(Context)，新(Context,int)）。 */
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

/** 反射用的描述符 → 类名（Lfoo/bar; → foo.bar）。非对象描述符原样返回斜杠替换结果。 */
internal fun panelClassName(descriptor: String?): String? {
    if (descriptor == null) return null
    if (descriptor.length >= 3 && descriptor.startsWith("L") && descriptor.endsWith(";")) {
        return descriptor.substring(1, descriptor.length - 1).replace('/', '.')
    }
    return descriptor.replace('/', '.')
}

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

    private val COLLECTION_TYPES = DexAutoMapConstants.COLLECTION_TYPES
    private val INSN_WIDTH = DexAutoMapConstants.INSN_WIDTH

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

    private class AutoMapException(val reason: String) : Exception(reason)

    private class Cursor(val data: ByteArray, var pos: Int, val limit: Int) {
        fun u8(): Int {
            if (pos < 0 || pos >= limit) throw AutoMapException("BAD_DEX")
            return data[pos++].toInt() and 0xff
        }

        fun uleb(): Int {
            var result = 0
            var shift = 0
            while (true) {
                val b = u8()
                result = result or ((b and 0x7f) shl shift)
                if (b and 0x80 == 0) return result
                shift += 7
                if (shift > 28) throw AutoMapException("BAD_ULEB")
            }
        }
    }

    private class Dex(
        val data: ByteArray,
        val strings: Array<String>,
        val types: Array<String>,
        val fieldClassIdx: IntArray,
        val fieldTypeIdx: IntArray,
        val fieldNameIdx: IntArray,
        val protoRetTypeIdx: IntArray,
        val protoParams: Array<IntArray>,
        val methodClassIdx: IntArray,
        val methodProtoIdx: IntArray,
        val methodNameIdx: IntArray,
    ) {
        fun u16(offset: Int): Int {
            if (offset < 0 || offset + 2 > data.size) throw AutoMapException("BAD_BOUNDS")
            val d = data
            return (d[offset].toInt() and 0xff) or ((d[offset + 1].toInt() and 0xff) shl 8)
        }

        fun u32(offset: Int): Long {
            if (offset < 0 || offset + 4 > data.size) throw AutoMapException("BAD_BOUNDS")
            val d = data
            return (d[offset].toLong() and 0xffL) or
                ((d[offset + 1].toLong() and 0xffL) shl 8) or
                ((d[offset + 2].toLong() and 0xffL) shl 16) or
                ((d[offset + 3].toLong() and 0xffL) shl 24)
        }

        fun string(index: Int): String? = strings.getOrNull(index)

        fun type(index: Int): String? = types.getOrNull(index)

        fun field(index: Int): FieldRef? {
            if (index < 0 || index >= fieldClassIdx.size) return null
            val owner = type(fieldClassIdx[index]) ?: return null
            val fieldType = type(fieldTypeIdx[index]) ?: return null
            val name = string(fieldNameIdx[index]) ?: return null
            return FieldRef(owner, fieldType, name)
        }

        fun method(index: Int): MethodRef? {
            if (index < 0 || index >= methodClassIdx.size) return null
            val owner = type(methodClassIdx[index]) ?: return null
            val protoIndex = methodProtoIdx[index]
            if (protoIndex < 0 || protoIndex >= protoRetTypeIdx.size) return null
            val ret = type(protoRetTypeIdx[protoIndex]) ?: return null
            val paramIndexes = protoParams.getOrNull(protoIndex) ?: return null
            val params = ArrayList<String>(paramIndexes.size)
            for (typeIndex in paramIndexes) {
                params.add(type(typeIndex) ?: return null)
            }
            val name = string(methodNameIdx[index]) ?: return null
            return MethodRef(owner, name, params, ret)
        }
    }

    private class FieldRef(val owner: String, val type: String, val name: String)

    private class MethodRef(
        val owner: String,
        val name: String,
        val params: List<String>,
        val ret: String,
    )

    private class FieldInfo(val name: String, val type: String, val isStatic: Boolean)

    private class MethodInfo(
        val name: String,
        val params: List<String>,
        val ret: String,
        val isStatic: Boolean,
        val flags: Int,
        val codeOff: Long,
    ) {
        val isAbstract: Boolean get() = (flags and 0x400) != 0
    }

    private class ClassData(val fields: List<FieldInfo>, val methods: List<MethodInfo>)

    private class DClass(
        val name: String,
        val superName: String?,
        val dex: Dex,
        private val classDataOff: Long,
    ) {
        private var loaded = false
        private var classData: ClassData? = null

        fun data(): ClassData? {
            if (!loaded) {
                loaded = true
                classData =
                    if (classDataOff > 0 && classDataOff <= Int.MAX_VALUE.toLong()) {
                        parseClassData(dex, classDataOff.toInt())
                    } else {
                        ClassData(emptyList(), emptyList())
                    }
            }
            return classData
        }
    }

    private class FieldAccess(
        val read: Boolean,
        val isStatic: Boolean,
        val owner: String,
        val name: String,
        val type: String,
    )

    private class Body(
        val fields: List<FieldAccess> = emptyList(),
        val calls: List<MethodRef> = emptyList(),
        val news: List<String> = emptyList(),
        val constStrings: List<String> = emptyList(),
    )

    private class Insn(
        val op: Int,
        val dst: Int? = null,
        val srcReg: Int? = null,
        val field: FieldRef? = null,
        val ref: MethodRef? = null,
        val argRegs: List<Int>? = null,
    )

    private fun parseApks(paths: List<String>): PanelAutoMapResult? {
        val classes = LinkedHashMap<String, DClass>(4096)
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
                    val dex = parseDex(bytes)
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
                        if (total > MAX_DEX_BYTES) throw AutoMapException("DEX_TOO_LARGE")
                        output.write(buffer, 0, read)
                    }
                    result.add(output.toByteArray())
                }
            }
        }
        return result
    }

    private fun parseDex(data: ByteArray): List<DClass> {
        if (data.size < 112) throw AutoMapException("BAD_DEX")
        if (data[0] != 'd'.code.toByte() || data[1] != 'e'.code.toByte() ||
            data[2] != 'x'.code.toByte() || data[3] != '\n'.code.toByte()
        ) throw AutoMapException("BAD_MAGIC")
        fun u32(offset: Int): Long {
            if (offset < 0 || offset + 4 > data.size) throw AutoMapException("BAD_BOUNDS")
            return (data[offset].toLong() and 0xffL) or
                ((data[offset + 1].toLong() and 0xffL) shl 8) or
                ((data[offset + 2].toLong() and 0xffL) shl 16) or
                ((data[offset + 3].toLong() and 0xffL) shl 24)
        }
        fun u16(offset: Int): Int {
            if (offset < 0 || offset + 2 > data.size) throw AutoMapException("BAD_BOUNDS")
            return (data[offset].toInt() and 0xff) or ((data[offset + 1].toInt() and 0xff) shl 8)
        }
        fun checkRange(offset: Long, count: Long, unit: Long, label: String) {
            if (offset < 0 || count < 0 || unit <= 0) throw AutoMapException("BAD_" + label)
            val size = count.toLong() * unit
            if (size < 0 || offset > data.size.toLong() || size > data.size.toLong() - offset) {
                throw AutoMapException("BAD_" + label)
            }
        }

        val stringsSize = u32(56)
        val stringsOff = u32(60)
        checkRange(stringsOff, stringsSize, 4, "STRINGS")
        if (stringsSize > 2_000_000L) throw AutoMapException("TOO_MANY_STRINGS")
        val strings = Array(stringsSize.toInt()) { index ->
            val itemOff = u32(stringsOff.toInt() + index * 4).toInt()
            if (itemOff < 0 || itemOff >= data.size) throw AutoMapException("BAD_STRING_OFF")
            var p = itemOff
            while (p < data.size && (data[p].toInt() and 0x80) != 0) p++
            if (p >= data.size) throw AutoMapException("BAD_STRING_ULEB")
            p++
            val start = p
            while (p < data.size && data[p].toInt() != 0) p++
            if (p >= data.size) throw AutoMapException("BAD_STRING_END")
            String(data, start, p - start, StandardCharsets.UTF_8)
        }

        val typesSize = u32(64)
        val typesOff = u32(68)
        checkRange(typesOff, typesSize, 4, "TYPES")
        val types = Array(typesSize.toInt()) { index ->
            val stringIndex = u32(typesOff.toInt() + index * 4).toInt()
            strings.getOrNull(stringIndex) ?: throw AutoMapException("BAD_TYPE")
        }

        val protosSize = u32(72)
        val protosOff = u32(76)
        checkRange(protosOff, protosSize, 12, "PROTOS")
        val protoRet = IntArray(protosSize.toInt())
        val protoParams = Array(protosSize.toInt()) { IntArray(0) }
        for (index in 0 until protosSize.toInt()) {
            val itemOff = protosOff.toInt() + index * 12
            val retType = u32(itemOff + 4).toInt()
            if (retType < 0 || retType >= types.size) throw AutoMapException("BAD_PROTO_RET")
            protoRet[index] = retType
            val parametersOff = u32(itemOff + 8)
            if (parametersOff != 0L) {
                if (parametersOff > Int.MAX_VALUE) throw AutoMapException("BAD_PROTO_PARAM")
                val p = parametersOff.toInt()
                val count = u32(p)
                if (count > 65535L) throw AutoMapException("BAD_PROTO_PARAM")
                checkRange(p + 4L, count, 2, "PROTO_PARAM")
                val params = IntArray(count.toInt()) { k ->
                    val typeIndex = u16(p + 4 + k * 2)
                    if (typeIndex < 0 || typeIndex >= types.size) throw AutoMapException("BAD_PROTO_PARAM")
                    typeIndex
                }
                protoParams[index] = params
            }
        }

        val fieldsSize = u32(80)
        val fieldsOff = u32(84)
        checkRange(fieldsOff, fieldsSize, 8, "FIELDS")
        val fieldClassIdx = IntArray(fieldsSize.toInt())
        val fieldTypeIdx = IntArray(fieldsSize.toInt())
        val fieldNameIdx = IntArray(fieldsSize.toInt())
        for (index in 0 until fieldsSize.toInt()) {
            val itemOff = fieldsOff.toInt() + index * 8
            fieldClassIdx[index] = u16(itemOff)
            fieldTypeIdx[index] = u16(itemOff + 2)
            fieldNameIdx[index] = u32(itemOff + 4).toInt()
            if (fieldClassIdx[index] >= types.size || fieldTypeIdx[index] >= types.size ||
                fieldNameIdx[index] >= strings.size
            ) throw AutoMapException("BAD_FIELD")
        }

        val methodsSize = u32(88)
        val methodsOff = u32(92)
        checkRange(methodsOff, methodsSize, 8, "METHODS")
        val methodClassIdx = IntArray(methodsSize.toInt())
        val methodProtoIdx = IntArray(methodsSize.toInt())
        val methodNameIdx = IntArray(methodsSize.toInt())
        for (index in 0 until methodsSize.toInt()) {
            val itemOff = methodsOff.toInt() + index * 8
            methodClassIdx[index] = u16(itemOff)
            methodProtoIdx[index] = u16(itemOff + 2)
            methodNameIdx[index] = u32(itemOff + 4).toInt()
            if (methodClassIdx[index] >= types.size || methodProtoIdx[index] >= protosSize ||
                methodNameIdx[index] >= strings.size
            ) throw AutoMapException("BAD_METHOD")
        }

        val classDefsSize = u32(96)
        val classDefsOff = u32(100)
        checkRange(classDefsOff, classDefsSize, 32, "CLASS_DEFS")
        val dex = Dex(
            data = data,
            strings = strings,
            types = types,
            fieldClassIdx = fieldClassIdx,
            fieldTypeIdx = fieldTypeIdx,
            fieldNameIdx = fieldNameIdx,
            protoRetTypeIdx = protoRet,
            protoParams = protoParams,
            methodClassIdx = methodClassIdx,
            methodProtoIdx = methodProtoIdx,
            methodNameIdx = methodNameIdx,
        )
        val out = ArrayList<DClass>(classDefsSize.toInt())
        for (index in 0 until classDefsSize.toInt()) {
            val itemOff = classDefsOff.toInt() + index * 32
            val classIndex = u32(itemOff).toInt()
            if (classIndex < 0 || classIndex >= types.size) throw AutoMapException("BAD_CLASS_DEF")
            val superIndex = u32(itemOff + 8)
            val superName =
                if (superIndex == 0xffffffffL) null
                else types.getOrNull(superIndex.toInt()) ?: throw AutoMapException("BAD_SUPER")
            val classDataOff = u32(itemOff + 24)
            out.add(DClass(types[classIndex], superName, dex, classDataOff))
        }
        return out
    }

    private fun parseClassData(dex: Dex, classDataOff: Int): ClassData {
        if (classDataOff < 0 || classDataOff >= dex.data.size) throw AutoMapException("BAD_CLASS_DATA")
        val cursor = Cursor(dex.data, classDataOff, dex.data.size)
        val staticFields = cursor.uleb()
        val instanceFields = cursor.uleb()
        val directMethods = cursor.uleb()
        val virtualMethods = cursor.uleb()
        if (staticFields > 1_000_000 || instanceFields > 1_000_000 ||
            directMethods > 1_000_000 || virtualMethods > 1_000_000
        ) throw AutoMapException("BAD_CLASS_DATA_COUNTS")
        val fields = ArrayList<FieldInfo>(staticFields + instanceFields)
        fun readFields(count: Int, isStatic: Boolean) {
            var index = 0
            repeat(count) {
                index += cursor.uleb()
                cursor.uleb() // 访问标志：当前不使用，但必须消费以推进游标。
                val ref = dex.field(index) ?: throw AutoMapException("BAD_FIELD_REF")
                fields.add(FieldInfo(ref.name, ref.type, isStatic))
            }
        }
        readFields(staticFields, true)
        readFields(instanceFields, false)
        val methods = ArrayList<MethodInfo>(directMethods + virtualMethods)
        fun readMethods(count: Int) {
            var index = 0
            repeat(count) {
                index += cursor.uleb()
                val flags = cursor.uleb()
                val codeOff = cursor.uleb().toLong() and 0xffffffffL
                val ref = dex.method(index) ?: throw AutoMapException("BAD_METHOD_REF")
                methods.add(
                    MethodInfo(
                        name = ref.name,
                        params = ref.params,
                        ret = ref.ret,
                        isStatic = (flags and 0x8) != 0,
                        flags = flags,
                        codeOff = codeOff,
                    ),
                )
            }
        }
        readMethods(directMethods)
        readMethods(virtualMethods)
        return ClassData(fields, methods)
    }

    private fun isCollectionType(type: String): Boolean {
        if (type in COLLECTION_TYPES) return true
        if (type.startsWith("Ljava/util/") &&
            (type.endsWith("List;") || type.endsWith("Collection;") || type.endsWith("Set;") ||
                type.endsWith("Queue;") || type.endsWith("Deque;"))
        ) return true
        if (type.startsWith("Ljava/util/concurrent/") &&
            (type.endsWith("List;") || type.endsWith("Set;") || type.endsWith("Queue;") ||
                type.contains("CopyOnWrite"))
        ) return true
        if (type.startsWith("Landroid/util/") &&
            (type.endsWith("ArrayList;") || type.endsWith("ArraySet;") || type.endsWith("SparseArray;"))
        ) return true
        return false
    }

    private fun isCtor(name: String): Boolean = name == "<init>" || name == "<clinit>"

    private class Analyzer(val classes: LinkedHashMap<String, DClass>) {
        private val bodyCache = IdentityHashMap<MethodInfo, Body>()
        private val insnCache = IdentityHashMap<MethodInfo, List<Insn>>()

        fun cls(name: String?): DClass? = if (name == null) null else classes[name]

        fun fields(c: DClass?): List<FieldInfo> =
            runCatching { c?.data()?.fields }.getOrNull().orEmpty()

        fun methods(c: DClass?): List<MethodInfo> =
            runCatching { c?.data()?.methods }.getOrNull().orEmpty()

        fun findSuffix(suffix: String): DClass? =
            classes.values.firstOrNull { it.name.endsWith(suffix) }

        fun hierarchy(c: DClass?): List<DClass> {
            val out = ArrayList<DClass>()
            var cur = c
            var guard = 0
            while (cur != null && guard++ < 64) {
                out.add(cur)
                cur = cur.superName?.let { classes[it] }
            }
            return out
        }

        fun isSubclass(candidate: DClass, ancestor: String): Boolean =
            hierarchy(candidate).any { it.name == ancestor }

        fun findMethodExact(c: DClass?, name: String, params: List<String>? = null, ret: String? = null): MethodInfo? {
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

        fun body(cls: DClass, m: MethodInfo): Body {
            bodyCache[m]?.let { return it }
            val decoded = decodeBody(cls, m)
            bodyCache[m] = decoded
            return decoded
        }

        fun rawBody(cls: DClass, m: MethodInfo): Body = decodeBody(cls, m)

        fun insns(cls: DClass, m: MethodInfo): List<Insn> {
            insnCache[m]?.let { return it }
            val decoded = decodeInsns(cls, m)
            insnCache[m] = decoded
            return decoded
        }

        private fun decodeBody(cls: DClass, method: MethodInfo): Body {
            val codeOff = method.codeOff
            if (codeOff <= 0 || codeOff > 0x7fffffffL) return Body()
            val off = codeOff.toInt()
            val dex = cls.dex
            val dataSize = dex.data.size
            if (off + 16 > dataSize) return Body()
            val insnsSize = dex.u32(off + 12)
            if (insnsSize <= 0) return Body()
            val insnsOff = off + 16
            if (insnsSize > (dataSize - insnsOff).toLong() / 2L) return Body()
            val size = insnsSize.toInt()
            val fields = ArrayList<FieldAccess>()
            val calls = ArrayList<MethodRef>()
            val news = ArrayList<String>()
            val constStrings = ArrayList<String>()
            var u = 0
            while (u < size) {
                val unit = dex.u16(insnsOff + u * 2)
                if (unit == 0x0100 || unit == 0x0200 || unit == 0x0300) {
                    if (unit == 0x0100) {
                        if (u + 1 >= size) break
                        val count = dex.u16(insnsOff + (u + 1) * 2)
                        u += 4 + count * 2
                    } else if (unit == 0x0200) {
                        if (u + 1 >= size) break
                        val count = dex.u16(insnsOff + (u + 1) * 2)
                        u += 2 + count * 4
                    } else {
                        if (u + 3 >= size) break
                        val width = dex.u16(insnsOff + (u + 1) * 2)
                        val count = dex.u32(insnsOff + (u + 2) * 2) and 0xffffffffL
                        val units = (width.toLong() * count + 1L) / 2L
                        if (units < 0 || units > Int.MAX_VALUE) break
                        u += 4 + units.toInt()
                    }
                    continue
                }
                val op = unit and 0xff
                when {
                    op in 0x52..0x5f -> {
                        if (u + 1 >= size) break
                        val field = dex.field(dex.u16(insnsOff + (u + 1) * 2))
                        if (field != null) {
                            fields.add(FieldAccess(op <= 0x58, false, field.owner, field.name, field.type))
                        }
                    }
                    op in 0x60..0x6d -> {
                        if (u + 1 >= size) break
                        val field = dex.field(dex.u16(insnsOff + (u + 1) * 2))
                        if (field != null) {
                            fields.add(FieldAccess(op <= 0x66, true, field.owner, field.name, field.type))
                        }
                    }
                    op in 0x6e..0x72 || op in 0x74..0x78 -> {
                        if (u + 1 >= size) break
                        val methodRef = dex.method(dex.u16(insnsOff + (u + 1) * 2))
                        if (methodRef != null) calls.add(methodRef)
                    }
                    op == 0x22 || op == 0x23 -> {
                        if (u + 1 >= size) break
                        val type = dex.type(dex.u16(insnsOff + (u + 1) * 2))
                        if (type != null) news.add(type)
                    }
                    op == 0x1a -> {
                        if (u + 1 >= size) break
                        dex.string(dex.u16(insnsOff + (u + 1) * 2))?.let(constStrings::add)
                    }
                    op == 0x1b -> {
                        if (u + 2 >= size) break
                        val index = dex.u32(insnsOff + (u + 1) * 2)
                        if (index in 0..Int.MAX_VALUE.toLong()) {
                            dex.string(index.toInt())?.let(constStrings::add)
                        }
                    }
                }
                val width = INSN_WIDTH[op]
                if (width <= 0) break
                u += width
            }
            return Body(fields, calls, news, constStrings)
        }

        private fun decodeInsns(cls: DClass, method: MethodInfo): List<Insn> {
            val codeOff = method.codeOff
            if (codeOff <= 0 || codeOff > 0x7fffffffL) return emptyList()
            val off = codeOff.toInt()
            val dex = cls.dex
            val dataSize = dex.data.size
            if (off + 16 > dataSize) return emptyList()
            val insnsSize = dex.u32(off + 12)
            if (insnsSize <= 0) return emptyList()
            val insnsOff = off + 16
            if (insnsSize > (dataSize - insnsOff).toLong() / 2L) return emptyList()
            val size = insnsSize.toInt()
            val out = ArrayList<Insn>()
            var u = 0
            while (u < size) {
                val unit = dex.u16(insnsOff + u * 2)
                if (unit == 0x0100 || unit == 0x0200 || unit == 0x0300) {
                    if (unit == 0x0100) {
                        if (u + 1 >= size) break
                        val count = dex.u16(insnsOff + (u + 1) * 2)
                        u += 4 + count * 2
                    } else if (unit == 0x0200) {
                        if (u + 1 >= size) break
                        val count = dex.u16(insnsOff + (u + 1) * 2)
                        u += 2 + count * 4
                    } else {
                        if (u + 3 >= size) break
                        val width = dex.u16(insnsOff + (u + 1) * 2)
                        val count = dex.u32(insnsOff + (u + 2) * 2) and 0xffffffffL
                        val units = (width.toLong() * count + 1L) / 2L
                        if (units < 0 || units > Int.MAX_VALUE) break
                        u += 4 + units.toInt()
                    }
                    continue
                }
                val op = unit and 0xff
                val a8 = (unit ushr 8) and 0xff
                val a4 = (unit ushr 8) and 0xf
                val b4 = (unit ushr 12) and 0xf
                var dst: Int? = null
                var srcReg: Int? = null
                var field: FieldRef? = null
                var ref: MethodRef? = null
                var args: List<Int>? = null
                when {
                    op == 0x1a -> if (u + 1 < size) dst = a8
                    op == 0x1b -> if (u + 2 < size) dst = a8
                    op == 0x1c -> if (u + 1 < size) dst = a8
                    op == 0x20 || op == 0x23 -> if (u + 1 < size) dst = a4
                    op == 0x22 -> if (u + 1 < size) dst = a8
                    op in 0x52..0x6d -> if (u + 1 < size) {
                        field = dex.field(dex.u16(insnsOff + (u + 1) * 2))
                        dst = a4
                        srcReg = b4
                    }
                    op in 0x6e..0x72 -> if (u + 2 < size) {
                        ref = dex.method(dex.u16(insnsOff + (u + 1) * 2))
                        val count = b4
                        val u2 = dex.u16(insnsOff + (u + 2) * 2)
                        val all = listOf(u2 and 0xf, (u2 ushr 4) and 0xf, (u2 ushr 8) and 0xf, (u2 ushr 12) and 0xf, a4)
                        args = all.take(count.coerceIn(0, 5))
                    }
                    op in 0x74..0x78 -> if (u + 2 < size) {
                        ref = dex.method(dex.u16(insnsOff + (u + 1) * 2))
                        val count = a8
                        val start = dex.u16(insnsOff + (u + 2) * 2)
                        args = (0 until count).map { start + it }
                    }
                    op == 0x12 -> dst = a4
                    op == 0x13 -> if (u + 1 < size) dst = a8
                    op == 0x14 -> if (u + 1 < size) dst = a8
                    op == 0x0a || op == 0x0b || op == 0x0c || op == 0x0d -> dst = a8
                    op == 0x01 || op == 0x04 || op == 0x07 -> {
                        dst = a4
                        srcReg = b4
                    }
                    op == 0x02 || op == 0x05 || op == 0x08 -> if (u + 1 < size) {
                        dst = a8
                        srcReg = dex.u16(insnsOff + (u + 1) * 2) and 0xff
                    }
                }
                out.add(Insn(op, dst, srcReg, field, ref, args))
                val width = INSN_WIDTH[op]
                if (width <= 0) break
                u += width
            }
            return out
        }

        fun symbol(owner: DClass, m: MethodInfo): PanelSymbol =
            PanelSymbol(owner.name, m.name, m.params, m.ret, m.isStatic)

        fun fieldSymbol(owner: DClass, f: FieldInfo): PanelField =
            PanelField(owner.name, f.name, f.type, f.isStatic)

        private class CallbackMapping(val adapterField: String, val holderClass: String, val holderField: String)

        /** 参数寄存器 → 参数下标（this 记为 -1）；寄存器宽度按 J/D 占 2 个处理。 */
        private fun paramOrigins(cls: DClass, m: MethodInfo): Map<Int, Int> {
            if (m.codeOff <= 0 || m.codeOff > Int.MAX_VALUE.toLong()) return emptyMap()
            val off = m.codeOff.toInt()
            val regs = try {
                cls.dex.u16(off)
            } catch (_: Throwable) {
                return emptyMap()
            }
            val ins = try {
                cls.dex.u16(off + 2)
            } catch (_: Throwable) {
                return emptyMap()
            }
            if (regs <= 0 || ins < 0 || regs < ins) return emptyMap()
            val out = LinkedHashMap<Int, Int>()
            var r = regs - ins
            if (!m.isStatic) {
                if (r >= regs) return emptyMap()
                out[r] = -1
                r += 1
            }
            for (index in m.params.indices) {
                if (r >= regs) return emptyMap()
                out[r] = index
                val param = m.params[index]
                r += if (param == "J" || param == "D") 2 else 1
            }
            return out
        }

        /**
         * EntryBean 5 参构造的参数语义顺序（alias/pkg/activity/type/mutiUserId）。
         * 通过 ctor 体内 iput 的参数来源 + 剩余 String 参数推出，不依赖参数顺序假设。
         */
        private fun resolveEntryCtorParams(entryCls: DClass, entryFields: Map<String, String>): List<String> {
            if (entryFields.isEmpty()) return emptyList()
            val cands = methods(entryCls).filter { m ->
                if (m.name != "<init>" || m.params.size != 5) return@filter false
                if (m.params.count { it == DESC_STRING } != 3) return@filter false
                // 17：3 String + 2 int（alias/pkg/activity/type/mutiUserId）；
                // ColorOS 15：3 String + int + boolean（最后一个参数写 mIsCloned）。
                (m.params.count { it == "I" } == 2) ||
                    (m.params.count { it == "I" } == 1 && m.params.count { it == "Z" } == 1)
            }
            if (cands.size != 1) return emptyList()
            val m = cands[0]
            if (m.codeOff <= 0) return emptyList()
            val legacyCloneCtor = m.params.count { it == "Z" } == 1
            val reverse = HashMap<String, String>(entryFields.size)
            // 旧版 Parcel 里同一个 mIsCloned 同时出现在 isCloned / isZoomCloneEnable 两个语义位，
            // 反向映射保留先出现的主语义。
            for ((semantic, fieldName) in entryFields) {
                if (fieldName !in reverse) reverse[fieldName] = semantic
            }
            val origins = paramOrigins(entryCls, m).toMutableMap()
            if (origins.isEmpty()) return emptyList()
            val assigned = arrayOfNulls<String>(m.params.size)
            val hierarchyNames = hierarchy(entryCls).map { it.name }.toSet()
            for (ins in insns(entryCls, m)) {
                val op = ins.op
                when {
                    op == 0x01 || op == 0x04 || op == 0x07 || op == 0x02 || op == 0x05 || op == 0x08 -> {
                        val dst = ins.dst
                        val src = ins.srcReg
                        if (dst != null) {
                            val origin = if (src != null) origins[src] else null
                            if (origin != null) origins[dst] = origin else origins.remove(dst)
                        }
                    }
                    op in 0x0a..0x0d || op in 0x12..0x15 || op == 0x1a || op == 0x1b ||
                        op == 0x1c || op == 0x1f || op == 0x20 || op == 0x22 || op == 0x23 -> {
                        ins.dst?.let { origins.remove(it) }
                    }
                    op in 0x59..0x5f || op in 0x67..0x6d -> {
                        val f = ins.field
                        val valueReg = ins.dst
                        if (f != null && valueReg != null && f.owner in hierarchyNames) {
                            val origin = origins[valueReg]
                            val semantic = reverse[f.name]
                            if (origin != null && origin in assigned.indices &&
                                semantic != null && semantic != "alias" && semantic != "label"
                            ) {
                                assigned[origin] = semantic
                            }
                        }
                    }
                    op in 0x52..0x58 || op in 0x60..0x66 -> {
                        ins.dst?.let { origins.remove(it) }
                    }
                }
            }
            val remainingStrings =
                m.params.indices.filter { assigned[it] == null && m.params[it] == DESC_STRING }
            if (remainingStrings.size == 1) assigned[remainingStrings[0]] = "alias"
            val list = ArrayList<String>(assigned.size)
            for (item in assigned) list.add(item ?: return emptyList())
            val required =
                if (legacyCloneCtor) {
                    setOf("alias", "pkg", "activity", "type", "isCloned")
                } else {
                    setOf("alias", "pkg", "activity", "type", "mutiUserId")
                }
            if (list.toSet().size != 5 || !list.containsAll(required)) return emptyList()
            return list
        }

        /**
         * LauncherAppProxy 的 find/create 三参方法（2 String + 1 int）的参数语义：
         * 唯一的 int 是 userId；通过 find 字节码里 EntryBean 的 pkg/activity 字段（或读取单字段的
         * 访问方法）与参数寄存器的比较推导两个 String 参数的顺序。
         */
        private fun resolveLauncherParams(
            launcher: DClass,
            m: MethodInfo?,
            entryCls: DClass?,
            entryFields: Map<String, String>,
        ): List<String> {
            if (m == null || entryCls == null || entryFields.isEmpty()) return emptyList()
            val params = m.params
            if (params.size != 3 || params.count { it == DESC_STRING } != 2 || m.codeOff <= 0) {
                return emptyList()
            }
            val discriminatorIndex =
                when {
                    params.count { it == "I" } == 1 && params.count { it == "Z" } == 0 -> params.indexOf("I")
                    params.count { it == "Z" } == 1 && params.count { it == "I" } == 0 -> params.indexOf("Z")
                    else -> return emptyList()
                }
            val discriminatorRole = if (params[discriminatorIndex] == "I") "userId" else "isCloned"
            val roles = arrayOfNulls<String>(params.size)
            roles[discriminatorIndex] = discriminatorRole
            val pkgField = entryFields["pkg"] ?: return emptyList()
            val activityField = entryFields["activity"] ?: return emptyList()
            val entryHierarchy = hierarchy(entryCls)
            val entryNames = entryHierarchy.map { it.name }.toSet()
            val accessorSemantic = HashMap<String, String>()
            for (ec in entryHierarchy) {
                for (gm in methods(ec)) {
                    if (gm.isStatic || gm.params.isNotEmpty() || gm.ret != DESC_STRING || gm.codeOff <= 0) continue
                    val reads = body(ec, gm).fields.filter { f ->
                        f.read && !f.isStatic && f.owner in entryNames
                    }
                    if (reads.size == 1) {
                        val fieldName = reads[0].name
                        if (fieldName == pkgField) {
                            accessorSemantic[ec.name + "#" + gm.name] = "pkg"
                        } else if (fieldName == activityField) {
                            accessorSemantic[ec.name + "#" + gm.name] = "activity"
                        }
                    }
                }
            }
            val origins = paramOrigins(launcher, m).toMutableMap()
            if (origins.isEmpty()) return emptyList()
            val paramRegs = origins.keys.toSet()
            fun clearOrigin(dst: Int?) {
                if (dst != null && dst !in paramRegs) origins.remove(dst)
            }
            val regSem = HashMap<Int, String>()
            var pendingResult: String? = null
            for (ins in insns(launcher, m)) {
                val op = ins.op
                when {
                    op == 0x01 || op == 0x04 || op == 0x07 || op == 0x02 || op == 0x05 || op == 0x08 -> {
                        val dst = ins.dst
                        val src = ins.srcReg
                        if (dst != null) {
                            val origin = if (src != null) origins[src] else null
                            if (origin != null) origins[dst] = origin else clearOrigin(dst)
                            val sem = if (src != null) regSem[src] else null
                            if (sem != null) regSem[dst] = sem else regSem.remove(dst)
                        }
                        pendingResult = null
                    }
                    op in 0x0a..0x0d -> {
                        val dst = ins.dst
                        if (dst != null) {
                            clearOrigin(dst)
                            val pending = pendingResult
                            if (pending != null) regSem[dst] = pending else regSem.remove(dst)
                        }
                        pendingResult = null
                    }
                    op in 0x12..0x15 || op == 0x1a || op == 0x1b || op == 0x1c || op == 0x1f ||
                        op == 0x20 || op == 0x22 || op == 0x23 -> {
                        ins.dst?.let {
                            clearOrigin(it)
                            regSem.remove(it)
                        }
                        pendingResult = null
                    }
                    ins.field != null -> {
                        val f = ins.field
                        val dst = ins.dst
                        if (f != null && dst != null) {
                            clearOrigin(dst)
                            val isRead = op in 0x52..0x58 || op in 0x60..0x66
                            val instanceRead = op in 0x52..0x58
                            var sem: String? = null
                            if (isRead && instanceRead && f.owner in entryNames) {
                                if (f.name == pkgField) sem = "pkg"
                                else if (f.name == activityField) sem = "activity"
                            }
                            if (sem != null) regSem[dst] = sem else regSem.remove(dst)
                        }
                        pendingResult = null
                    }
                    ins.ref != null -> {
                        val ref = ins.ref
                        val args = ins.argRegs
                        if (ref != null && args != null) {
                            for (i in args.indices) {
                                val sem = regSem[args[i]] ?: continue
                                if (sem != "pkg" && sem != "activity") continue
                                for (j in args.indices) {
                                    if (i == j) continue
                                    val origin = origins[args[j]] ?: continue
                                    if (origin < 0 || origin >= params.size) continue
                                    if (params[origin] != DESC_STRING) continue
                                    if (roles[origin] != null) continue
                                    if (sem == "pkg" && roles.contains("pkg")) continue
                                    if (sem == "activity" && roles.contains("activity")) continue
                                    roles[origin] = sem
                                }
                            }
                            val key = ref.owner + "#" + ref.name
                            pendingResult =
                                if (ref.params.isEmpty() && ref.ret == DESC_STRING &&
                                    accessorSemantic.containsKey(key)
                                ) {
                                    accessorSemantic[key]
                                } else {
                                    null
                                }
                        } else {
                            pendingResult = null
                        }
                    }
                    else -> pendingResult = null
                }
            }
            if (roles.any { it == null }) return emptyList()
            if (!roles.contains("pkg") || !roles.contains("activity") || !roles.contains(discriminatorRole)) {
                return emptyList()
            }
            val out = ArrayList<String>(roles.size)
            for (role in roles) out.add(role ?: return emptyList())
            return out
        }

        fun findEntryBeanClass(): Pair<DClass, DexAutoMapConstants.ParcelSchema>? {
            val found = ArrayList<Pair<DClass, DexAutoMapConstants.ParcelSchema>>()
            for (candidate in classes.values) {
                val data = runCatching { candidate.data() }.getOrNull() ?: continue
                val hierarchyNames = hierarchy(candidate).map { it.name }.toSet()
                for (m in data.methods) {
                    if (m.isStatic || m.isAbstract || isCtor(m.name)) continue
                    if (m.params != listOf("Landroid/os/Parcel;", "I") || m.ret != "V" || m.codeOff <= 0) continue
                    val reads = runCatching { decodeBody(candidate, m) }.getOrNull()?.fields?.filter { access ->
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

        fun findProxyClasses(entryDesc: String): Triple<DClass?, DClass?, DClass?> {
            val tool = ArrayList<DClass>()
            val launcher = ArrayList<DClass>()
            val shortcut = ArrayList<DClass>()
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

        fun findToolHelperClass(): DClass? {
            val children = HashMap<String, MutableList<DClass>>()
            for (candidate in classes.values) {
                val superName = candidate.superName ?: continue
                children.getOrPut(superName) { ArrayList() }.add(candidate)
            }
            val countCache = HashMap<String, Int>()
            fun descendantCount(name: String): Int =
                countCache.getOrPut(name) {
                    var count = 0
                    val seen = HashSet<String>()
                    val queue = java.util.ArrayDeque<DClass>()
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
            val childrenCache = HashMap<String, List<DClass>>()
            val found = ArrayList<DClass>()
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
                            val out = ArrayList<DClass>()
                            val seen = HashSet<String>()
                            val queue = java.util.ArrayDeque<DClass>()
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

        fun resolveLauncherLoad(launcher: DClass): MethodInfo? {
            val proxy =
                hierarchy(launcher).firstOrNull { c ->
                    fields(c).any { !it.isStatic && isCollectionType(it.type) }
                } ?: return null
            val dataField = fields(proxy).firstOrNull { !it.isStatic && isCollectionType(it.type) }?.name ?: return null
            val launcherData = runCatching { launcher.data() }.getOrNull() ?: return null
            val clearCalls = setOf("clear", "remove", "removeAll", "retainAll", "removeIf")
            val mutateCalls = clearCalls + setOf("add", "addAll")
            fun readsData(body: Body): Boolean =
                body.fields.any { it.owner == proxy.name && it.name == dataField && it.read }
            fun mutates(body: Body): Boolean =
                body.calls.any { call -> isCollectionType(call.owner) && call.name in mutateCalls }
            val candidates =
                launcherData.methods.filter { m ->
                    if (m.isStatic || m.isAbstract || isCtor(m.name)) return@filter false
                    if (m.params.isNotEmpty() || m.ret != "V" || m.codeOff <= 0) return@filter false
                    val body = runCatching { decodeBody(launcher, m) }.getOrDefault(Body())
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
                        val calleeBody = runCatching { decodeBody(launcher, callee) }.getOrNull() ?: return@any false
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
                        val queue = java.util.ArrayDeque<Triple<DClass, MethodInfo, Int>>()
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
            var notifyOwner: DClass? = null
            var notifyInfo: MethodInfo? = null
            var registerOwner: DClass? = null
            var registerInfo: MethodInfo? = null
            var rangeOwner: DClass? = null
            var rangeInfo: MethodInfo? = null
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
            val newAllCandidates = ArrayList<Pair<DClass, MethodInfo>>()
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
            val newAllSite: Pair<DClass, MethodInfo>? =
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
                val tCls: DClass = toolProxyCls
                val eCls: DClass = entryCls
                val toolFields = fields(tCls)
                val singleton = toolFields.firstOrNull { it.isStatic && it.type == tCls.name }
                val singletonName = singleton?.name
                fun readsSingleton(m: MethodInfo): Boolean =
                    singletonName != null && body(tCls, m).fields.any { f ->
                        f.read && f.isStatic && f.owner == tCls.name && f.name == singletonName
                    }
                fun writesSingleton(m: MethodInfo): Boolean =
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
                val loadCands = ArrayList<MethodInfo>()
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
                val lCls: DClass = launcherProxyCls
                val eCls: DClass = entryCls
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
                val uCls: DClass = userListAdapterCls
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
