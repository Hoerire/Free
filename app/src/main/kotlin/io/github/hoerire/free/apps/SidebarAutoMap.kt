package io.github.hoerire.free.apps

import android.content.Context
import android.content.pm.PackageManager
import android.util.Log
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.zip.ZipFile

/**
 * 侧边栏 APK 的运行时自动解析（纯 Kotlin 解析 dex，不依赖 Android / DexKit）。
 *
 * 新 ROM 上 SmartSideBar 被 R8 混淆，而且同一版本号在不同设备上的混淆名都可能不同，
 * 所以不能只靠写死的短名。这里直接读已安装 APK 的 classes*.dex：
 * 结构特征 + 字节码特征 → 语义映射（方法名 / 字段名），供反射调用使用。
 *
 * 只解析目标类以及 AbsTool 子类的签名；只有需要判定行为的目标方法才解码字节码。
 * 结果按进程缓存；解析失败记录一行诊断并返回 null，调用方按能力缺失降级。
 */
internal data class SidebarAutoMapResult(
    val helperClass: String? = null,
    val init: String? = null,
    val proxiesField: String? = null,
    val initProxies: String? = null,
    val helperSingletonField: String? = null,
    /** 旧 ROM 的静态单例工厂（结构解析：无参、返回助手自身、写单例字段并 new 自身）。 */
    val helperSingletonFactory: String? = null,
    /** 助手类是否有公开无参构造（17.13 不再有静态工厂，只能构造后 init）。 */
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

internal object SidebarAutoMap {
    private const val TAG = "FreeSidebarAutoMap"
    private const val SIDEBAR_PACKAGE = "com.coloros.smartsidebar"
    private const val MAX_DEX_BYTES = 128 * 1024 * 1024
    private const val MAX_DEX_FILES = 32

    private const val DESC_CONTEXT = "Landroid/content/Context;"
    private const val DESC_PARCEL = "Landroid/os/Parcel;"
    private const val DESC_STRING = "Ljava/lang/String;"
    private const val DESC_INTENT = "Landroid/content/Intent;"
    private const val DESC_OBJECT_TYPE = "Ljava/lang/Object;"
    private const val SCREEN_IDENTIFY_MARK = "full_screen_ocr"

    /** 集合写入/清空调用（结构判定，不依赖方法名或日志串）。 */
    private val MUTATING_COLLECTION_CALLS =
        setOf("add", "addAll", "clear", "remove", "removeAll", "retainAll", "removeIf")
    private val CLEARING_COLLECTION_CALLS =
        setOf("clear", "remove", "removeAll", "retainAll", "removeIf")

    private val COLLECTION_TYPES =
        setOf(
            "Ljava/util/List;",
            "Ljava/util/Collection;",
            "Ljava/util/concurrent/CopyOnWriteArrayList;",
            "Ljava/util/ArrayList;",
        )

    private val PARCEL_SEMANTICS =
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

    private val PARCEL_TYPES =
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

    /** 每条 Dalvik 指令占用的 16-bit code unit 数（不包含内联的 switch / array payload）。 */
    private val INSN_WIDTH: IntArray = IntArray(256) { 1 }.also { width ->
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
                } catch (caught: AutoMapException) {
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
        val classDefs: List<DexClass>,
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

    private class FieldInfo(
        val name: String,
        val type: String,
        val isStatic: Boolean,
    )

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

    private class DexClass(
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
    ) {
        val isEmpty: Boolean
            get() = fields.isEmpty() && calls.isEmpty() && news.isEmpty() && constStrings.isEmpty()
    }

    private fun parseApks(paths: List<String>): SidebarAutoMapResult? {
        val classes = LinkedHashMap<String, DexClass>(4096)
        var lastError: Throwable? = null
        for (path in paths) {
            val dexBytesList =
                try {
                    readDexEntries(path)
                } catch (caught: Throwable) {
                    lastError = caught
                    logWarn("SIDEBAR_AUTOMAP_APK_FAILED_" + File(path).name, caught)
                    emptyList()
                }
            for (bytes in dexBytesList) {
                try {
                    val dex = parseDex(bytes)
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
            throw AutoMapException(lastError?.let { it.javaClass.simpleName.ifBlank { "NO_DEX" } } ?: "NO_DEX")
        }
        val structure = resolveStructure(classes) ?: throw AutoMapException("NO_HELPER")
        val base = buildResult(classes, structure)
        val panel = runCatching { PanelAutoMap.resolvePaths(paths) }.getOrNull()
        return base.copy(
            panel = panel,
            panelStateCandidates = panel?.mainPanel?.stateCandidates.orEmpty(),
        )
    }

    private fun readDexEntries(path: String): List<ByteArray> {
        val result = ArrayList<ByteArray>()
        ZipFile(File(path)).use { zip ->
            val entries =
                zip.entries().asSequence()
                    .filter { entry ->
                        !entry.isDirectory && DEX_ENTRY.matches(entry.name)
                    }
                    .sortedBy { entry -> dexOrder(entry.name) }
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

    private fun dexOrder(name: String): Int =
        if (name == "classes.dex") 1 else name.removePrefix("classes").removeSuffix(".dex").toIntOrNull() ?: Int.MAX_VALUE

    private fun parseDex(data: ByteArray): Dex {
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
        val classDefs = ArrayList<DexClass>(classDefsSize.toInt())
        // 先建 Dex（classDefs 反向引用），字段在下面填充。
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
            classDefs = classDefs,
        )
        for (index in 0 until classDefsSize.toInt()) {
            val itemOff = classDefsOff.toInt() + index * 32
            val classIndex = u32(itemOff).toInt()
            if (classIndex < 0 || classIndex >= types.size) throw AutoMapException("BAD_CLASS_DEF")
            val superIndex = u32(itemOff + 8)
            val superName =
                if (superIndex == 0xffffffffL) null
                else types.getOrNull(superIndex.toInt()) ?: throw AutoMapException("BAD_SUPER")
            val classDataOff = u32(itemOff + 24)
            classDefs.add(DexClass(types[classIndex], superName, dex, classDataOff))
        }
        return dex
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

    private fun findSuffix(classes: Map<String, DexClass>, suffix: String): DexClass? =
        classes.values.firstOrNull { it.name.endsWith(suffix) }

    private fun isCtor(name: String): Boolean = name == "<init>" || name == "<clinit>"

    private fun decodeBody(cls: DexClass, method: MethodInfo): Body {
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
            // switch / fill-array-data payload：不是可执行指令，按 payload 结构跳过。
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
                    val count =
                        (dex.u32(insnsOff + (u + 2) * 2) and 0xffffffffL)
                    val units = ((width.toLong() * count + 1L) / 2L)
                    if (units < 0 || units > Int.MAX_VALUE) break
                    u += 4 + units.toInt()
                }
                continue
            }
            val op = unit and 0xff
            when {
                op in 0x52..0x58 || op in 0x59..0x5f -> {
                    if (u + 1 >= size) break
                    val field = dex.field(dex.u16(insnsOff + (u + 1) * 2))
                    if (field != null) {
                        fields.add(
                            FieldAccess(
                                read = op <= 0x58,
                                isStatic = false,
                                owner = field.owner,
                                name = field.name,
                                type = field.type,
                            ),
                        )
                    }
                }

                op in 0x60..0x66 || op in 0x67..0x6d -> {
                    if (u + 1 >= size) break
                    val field = dex.field(dex.u16(insnsOff + (u + 1) * 2))
                    if (field != null) {
                        fields.add(
                            FieldAccess(
                                read = op <= 0x66,
                                isStatic = true,
                                owner = field.owner,
                                name = field.name,
                                type = field.type,
                            ),
                        )
                    }
                }

                op in 0x6e..0x72 || op in 0x74..0x78 -> {
                    if (u + 1 >= size) break
                    val methodRef = dex.method(dex.u16(insnsOff + (u + 1) * 2))
                    if (methodRef != null) calls.add(methodRef)
                }

                op == 0x22 -> {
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

    private class EntryStructure(
        val bean: DexClass,
        val item: DexClass?,
        val reads: List<FieldAccess>,
    )

    private class Structure(
        val helper: DexClass,
        val dataProxy: DexClass,
        val entry: EntryStructure?,
        val launcherProxy: DexClass?,
        val toolProxy: DexClass?,
        val shortcutProxy: DexClass?,
        val toolHelper: DexClass?,
        val absTool: DexClass?,
        val shortcutHelper: DexClass?,
        val shortcut: DexClass?,
        val appPlatformClass: String?,
        val appPlatformLaunch: String?,
        val appContextClass: String?,
        val appContextField: String?,
    )

    private fun resolveStructure(classes: LinkedHashMap<String, DexClass>): Structure? {
        val helperPair = findHelperAndDataProxy(classes) ?: return null
        val helper = helperPair.first
        val dataProxy = helperPair.second
        val entry = findEntryStructure(classes)
        val toolPair = findToolHelperAndAbsTool(classes)
        val shortcutPair = findShortcutHelperAndShortcut(classes)
        val appPlatform = findAppPlatform(classes)
        val appContext = findAppContextField(classes, helper)
        val proxySubs =
            classes.values.filter { c -> c.name != dataProxy.name && isSubclass(c, dataProxy.name, classes) }
        val entryName = entry?.bean?.name
        val toolProxy =
            entryName?.let { name ->
                proxyMatching(proxySubs) { m ->
                    m.params == listOf(DESC_STRING) && m.ret == name
                }
            }
        val launcherProxy =
            entryName?.let { name ->
                proxyMatching(proxySubs) { m ->
                    m.params.size == 3 &&
                        m.params.count { it == DESC_STRING } == 2 &&
                        m.params.count { it == "I" } == 1 &&
                        m.ret == name
                }
            }
        val shortcutProxy =
            entryName?.let { name ->
                proxyMatching(proxySubs) { m ->
                    m.params == listOf(DESC_STRING, "Z") && m.ret == name
                }
            }
        return Structure(
            helper = helper,
            dataProxy = dataProxy,
            entry = entry,
            launcherProxy = launcherProxy,
            toolProxy = toolProxy,
            shortcutProxy = shortcutProxy,
            toolHelper = toolPair?.first,
            absTool = toolPair?.second,
            shortcutHelper = shortcutPair?.first,
            shortcut = shortcutPair?.second,
            appPlatformClass = appPlatform?.first,
            appPlatformLaunch = appPlatform?.second,
            appContextClass = appContext?.first,
            appContextField = appContext?.second,
        )
    }

    private fun proxyMatching(subclasses: List<DexClass>, predicate: (MethodInfo) -> Boolean): DexClass? =
        subclasses.filter { c ->
            val data = runCatching { c.data() }.getOrNull() ?: return@filter false
            data.methods.any { m ->
                !m.isStatic && !m.isAbstract && !isCtor(m.name) && m.codeOff > 0 && predicate(m)
            }
        }.singleOrNull()

    /** 助手类根：静态自身单例 + 实例集合字段 + init(Context)，且引用多个共享同一集合型父类的 Proxy 子类。 */
    private fun findHelperAndDataProxy(classes: LinkedHashMap<String, DexClass>): Pair<DexClass, DexClass>? {
        val resolved = ArrayList<Pair<DexClass, DexClass>>()
        for (candidate in classes.values) {
            val data = runCatching { candidate.data() }.getOrNull() ?: continue
            if (data.fields.none { it.isStatic && it.type == candidate.name }) continue
            if (data.fields.none { !it.isStatic && isCollectionType(it.type) }) continue
            if (data.methods.none { m ->
                    !m.isStatic && !m.isAbstract && !isCtor(m.name) && m.params.size == 1 &&
                        m.params[0] == DESC_CONTEXT && m.ret == "V"
                }
            ) continue
            val refs = HashSet<String>()
            for (m in data.methods) {
                if (m.codeOff <= 0 || m.isAbstract) continue
                val body = runCatching { decodeBody(candidate, m) }.getOrNull() ?: continue
                body.fields.forEach { f -> refs.add(f.owner) }
                body.calls.forEach { call -> refs.add(call.owner) }
                body.news.forEach { type -> refs.add(type) }
            }
            val groups = HashMap<String, LinkedHashSet<String>>()
            for (ref in refs) {
                val rc = classes[ref] ?: continue
                val superName = rc.superName ?: continue
                if (superName == DESC_OBJECT_TYPE || !classes.containsKey(superName)) continue
                groups.getOrPut(superName) { LinkedHashSet() }.add(ref)
            }
            val proxySupers =
                groups.filter { (superName, members) ->
                    members.size >= 2 &&
                        runCatching {
                            classes[superName]?.data()?.fields?.any { !it.isStatic && isCollectionType(it.type) } == true
                        }.getOrDefault(false)
                }
            if (proxySupers.size != 1) continue
            val superName = proxySupers.keys.first()
            val proxy = classes[superName] ?: continue
            resolved.add(candidate to proxy)
        }
        return resolved.distinctBy { it.first.name + "->" + it.second.name }.singleOrNull()
    }

    /** EntryBean：Parcelable 写方法 (Parcel,I)V 按固定字段类型序列读取 17 个实例字段的唯一类。 */
    private fun findEntryStructure(classes: LinkedHashMap<String, DexClass>): EntryStructure? {
        val found = ArrayList<EntryStructure>()
        for (candidate in classes.values) {
            val data = runCatching { candidate.data() }.getOrNull() ?: continue
            val hierarchy = HashSet<String>()
            var cur: DexClass? = candidate
            var guard = 0
            while (cur != null && guard++ < 64) {
                hierarchy.add(cur.name)
                cur = cur.superName?.let { classes[it] }
            }
            for (m in data.methods) {
                if (m.isStatic || m.isAbstract || isCtor(m.name)) continue
                if (m.params != listOf(DESC_PARCEL, "I") || m.ret != "V" || m.codeOff <= 0) continue
                val reads =
                    runCatching { decodeBody(candidate, m) }.getOrNull()?.fields?.filter { access ->
                        access.read && !access.isStatic && access.owner in hierarchy
                    } ?: continue
                if (reads.size == PARCEL_SEMANTICS.size &&
                    reads.indices.all { index -> reads[index].type == PARCEL_TYPES[index] }
                ) {
                    val item = candidate.superName?.let { classes[it] }
                    found.add(EntryStructure(candidate, item, reads))
                }
            }
        }
        return found.distinctBy { it.bean.name }.singleOrNull()
    }

    /** 工具助手 + 工具基类：静态单例助手返回的 (String)→X，X 是多个工具类的公共父类且存在高频被覆盖的无参 void 方法。 */
    private fun findToolHelperAndAbsTool(classes: LinkedHashMap<String, DexClass>): Pair<DexClass, DexClass>? {
        val children = HashMap<String, MutableList<DexClass>>()
        for (c in classes.values) {
            val superName = c.superName ?: continue
            children.getOrPut(superName) { ArrayList() }.add(c)
        }
        val descendantCache = HashMap<String, List<DexClass>>()
        fun descendants(name: String): List<DexClass> =
            descendantCache.getOrPut(name) {
                val out = ArrayList<DexClass>()
                val seen = HashSet<String>()
                val queue = java.util.ArrayDeque<DexClass>()
                children[name]?.let { queue.addAll(it) }
                while (queue.isNotEmpty()) {
                    val next = queue.removeFirst()
                    if (seen.add(next.name)) {
                        out.add(next)
                        children[next.name]?.let { queue.addAll(it) }
                    }
                }
                out
            }
        val found = ArrayList<Pair<DexClass, DexClass>>()
        for (candidate in classes.values) {
            val data = runCatching { candidate.data() }.getOrNull() ?: continue
            if (data.fields.none { it.isStatic && it.type == candidate.name }) continue
            for (m in data.methods) {
                if (m.isStatic || m.isAbstract || isCtor(m.name)) continue
                if (m.params != listOf(DESC_STRING) || !m.ret.startsWith("L") || !m.ret.endsWith(";")) continue
                val abs = classes[m.ret] ?: continue
                val absData = runCatching { abs.data() }.getOrNull() ?: continue
                if (absData.fields.none { !it.isStatic && it.type == DESC_CONTEXT }) continue
                val subs = descendants(abs.name)
                if (subs.size < 8) continue
                var best = 0
                for (declared in absData.methods) {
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
                if (best >= 8) found.add(candidate to abs)
            }
        }
        return found.distinctBy { it.first.name + "->" + it.second.name }.singleOrNull()
    }

    /** 快捷方式助手 + 快捷方式模型：静态单例助手的 (String)→X，X 只有唯一的 byte[] 实例字段和 Intent 字段。 */
    private fun findShortcutHelperAndShortcut(classes: LinkedHashMap<String, DexClass>): Pair<DexClass, DexClass>? {
        val found = ArrayList<Pair<DexClass, DexClass>>()
        for (candidate in classes.values) {
            val data = runCatching { candidate.data() }.getOrNull() ?: continue
            if (data.fields.none { it.isStatic && it.type == candidate.name }) continue
            for (m in data.methods) {
                if (m.isStatic || m.isAbstract || isCtor(m.name)) continue
                if (m.params != listOf(DESC_STRING) || !m.ret.startsWith("L")) continue
                val shortcut = classes[m.ret] ?: continue
                val shortcutData = runCatching { shortcut.data() }.getOrNull() ?: continue
                val byteFields = shortcutData.fields.filter { !it.isStatic && it.type == "[B" }
                val intentFields = shortcutData.fields.filter { !it.isStatic && it.type == DESC_INTENT }
                if (byteFields.size == 1 && intentFields.isNotEmpty()) found.add(candidate to shortcut)
            }
        }
        return found.distinctBy { it.first.name + "->" + it.second.name }.singleOrNull()
    }

    /** 平台启动入口：静态 (Intent)V 且体内调用其它类的 Intent 参数方法（startActivity 等）。 */
    private fun findAppPlatform(classes: LinkedHashMap<String, DexClass>): Pair<String, String>? {
        val found = ArrayList<Pair<String, String>>()
        for (candidate in classes.values) {
            val data = runCatching { candidate.data() }.getOrNull() ?: continue
            for (m in data.methods) {
                if (!m.isStatic || m.isAbstract || isCtor(m.name) || m.codeOff <= 0) continue
                if (m.params != listOf(DESC_INTENT) || m.ret != "V") continue
                val body = runCatching { decodeBody(candidate, m) }.getOrNull() ?: continue
                if (body.calls.any { call -> call.owner != candidate.name && call.params.contains(DESC_INTENT) }) {
                    found.add(candidate.name to m.name)
                }
            }
        }
        return found.distinct().singleOrNull()
    }

    /** 助手类方法体引用的静态 Context 字段（唯一 owner+field）。 */
    private fun findAppContextField(
        classes: LinkedHashMap<String, DexClass>,
        helper: DexClass,
    ): Pair<String, String>? {
        val data = runCatching { helper.data() }.getOrNull() ?: return null
        val refs = LinkedHashSet<String>()
        for (m in data.methods) {
            if (m.codeOff <= 0 || m.isAbstract) continue
            val body = runCatching { decodeBody(helper, m) }.getOrNull() ?: continue
            for (f in body.fields) {
                if (f.isStatic && f.type == DESC_CONTEXT) refs.add(f.owner + "\u0000" + f.name)
            }
        }
        if (refs.size != 1) return null
        val parts = refs.first().split("\u0000", limit = 2)
        if (parts.size != 2) return null
        if (!classes.containsKey(parts[0])) return null
        return parts[0] to parts[1]
    }

    private fun buildResult(classes: LinkedHashMap<String, DexClass>, structure: Structure): SidebarAutoMapResult {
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
                    !m.isStatic && !m.isAbstract && !isCtor(m.name) && m.params.size == 1 &&
                        m.params[0] == "Landroid/content/Context;" && m.ret == "V"
                }?.name
            val proxyField = data.fields.firstOrNull { !it.isStatic && isCollectionType(it.type) }
            proxiesField = proxyField?.name
            helperSingletonField =
                data.fields.firstOrNull { it.isStatic && it.type == helper.name }?.name
            if (helperSingletonField != null) {
                helperSingletonFactory =
                    data.methods.firstOrNull { m ->
                        m.isStatic && !m.isAbstract && !isCtor(m.name) && m.params.isEmpty() &&
                            m.ret == helper.name &&
                            runCatching {
                                val body = decodeBody(helper, m)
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
                        !m.isStatic && !m.isAbstract && !isCtor(m.name) &&
                            m.params.isEmpty() && m.ret == "V" &&
                            runCatching {
                                val body = decodeBody(helper, m)
                                body.fields.any {
                                    it.read && !it.isStatic && it.name == proxyField.name
                                } && body.calls.any { it.name == "add" }
                            }.getOrDefault(false)
                    }?.name
            }
        }.onFailure { logWarn("SIDEBAR_AUTOMAP_RULE_HELPER_FAILED", it) }

        var dataField: String? = null
        var dataAccessor: String? = null
        var preload: String? = null
        var clearLike: List<String> = emptyList()
        runCatching {
            val proxy = structure.dataProxy
            val data = proxy.data() ?: return@runCatching
            val collectionField = data.fields.firstOrNull { !it.isStatic && isCollectionType(it.type) }?.name
            dataField = collectionField
            dataAccessor =
                data.methods.firstOrNull { m ->
                    !m.isStatic && !m.isAbstract && !isCtor(m.name) && m.params.isEmpty() &&
                        isCollectionType(m.ret)
                }?.name
            if (collectionField == null) return@runCatching
            val fieldName = collectionField
            val voidNoArg =
                data.methods.filter { m ->
                    !m.isStatic && !isCtor(m.name) && m.params.isEmpty() && m.ret == "V"
                }
            val concrete = voidNoArg.filter { !it.isAbstract && it.codeOff > 0 }
            val bodies = HashMap<String, Body>()
            for (m in concrete) {
                bodies[m.name] =
                    runCatching { decodeBody(proxy, m) }.getOrDefault(Body())
            }
            fun touchesData(body: Body): Boolean =
                body.fields.any { it.owner == proxy.name && it.name == fieldName }
            fun isClearOrDestroy(body: Body): Boolean {
                if (!touchesData(body)) return false
                if (body.fields.any { f ->
                        !f.read && !f.isStatic && f.owner == proxy.name && f.name == fieldName
                    }
                ) return true
                return body.calls.any { call ->
                    isCollectionType(call.owner) && call.name in CLEARING_COLLECTION_CALLS
                }
            }
            fun isPrintOrDump(body: Body): Boolean =
                body.calls.any { call ->
                    call.name == "forEach" || call.name == "iterator" ||
                        call.name == "stream" || call.name == "parallelStream"
                } && body.fields.any { field ->
                    field.read && !field.isStatic && field.name == fieldName
                }
            clearLike =
                concrete.filter { m -> isClearOrDestroy(bodies[m.name] ?: Body()) }
                    .map { it.name }.distinct()
            val clearSet = clearLike.toSet()
            val concretePreload =
                concrete.firstOrNull { m ->
                    val body = bodies[m.name] ?: Body()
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
                                classes.values.filter { candidate ->
                                    candidate.name != proxy.name && isSubclass(candidate, proxy.name, classes)
                                }
                            val overrideCounts = HashMap<String, Int>()
                            for (name in abstractCandidates) {
                                var count = 0
                                for (subclass in subclasses) {
                                    val subData = runCatching { subclass.data() }.getOrNull() ?: continue
                                    val override = subData.methods.firstOrNull { m ->
                                        m.name == name && !m.isStatic && !m.isAbstract && !isCtor(m.name) &&
                                            m.params.isEmpty() && m.ret == "V" && m.codeOff > 0
                                    } ?: continue
                                    val body = runCatching { decodeBody(subclass, override) }.getOrNull() ?: continue
                                    val touchesData = body.fields.any { it.owner == proxy.name && it.name == fieldName }
                                    val mutates = body.calls.any { call ->
                                        isCollectionType(call.owner) && call.name in MUTATING_COLLECTION_CALLS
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
        }.onFailure { logWarn("SIDEBAR_AUTOMAP_RULE_DATAPROXY_FAILED", it) }

        var launcherLoad: String? = null
        runCatching {
            val launcher = structure.launcherProxy ?: return@runCatching
            val data = launcher.data() ?: return@runCatching
            val proxyName = structure.dataProxy.name
            val fieldName = dataField ?: return@runCatching
            val clearSet = clearLike.toSet()
            val preloadName = preload
            fun readsData(body: Body): Boolean =
                body.fields.any { it.owner == proxyName && it.name == fieldName && it.read }
            fun mutatesCollection(body: Body): Boolean =
                body.calls.any { call -> isCollectionType(call.owner) && call.name in MUTATING_COLLECTION_CALLS }
            val candidates =
                data.methods.filter { m ->
                    if (m.isStatic || m.isAbstract || isCtor(m.name)) return@filter false
                    if (m.params.isNotEmpty() || m.ret != "V" || m.codeOff <= 0) return@filter false
                    if (m.name in clearSet || m.name == preloadName) return@filter false
                    val body = runCatching { decodeBody(launcher, m) }.getOrDefault(Body())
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
                        val calleeBody = runCatching { decodeBody(launcher, callee) }.getOrNull() ?: return@any false
                        readsData(calleeBody) && mutatesCollection(calleeBody)
                    }
                }
            launcherLoad = candidates.singleOrNull()?.name
        }.onFailure { logWarn("SIDEBAR_AUTOMAP_RULE_LAUNCHER_FAILED", it) }

        var entryFields: Map<String, String> = emptyMap()
        runCatching {
            val entry = structure.entry ?: return@runCatching
            val mapped = LinkedHashMap<String, String>(PARCEL_SEMANTICS.size)
            for (index in PARCEL_SEMANTICS.indices) mapped[PARCEL_SEMANTICS[index]] = entry.reads[index].name
            entryFields = mapped
        }.onFailure { logWarn("SIDEBAR_AUTOMAP_RULE_ENTRY_FAILED", it) }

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
                    !m.isStatic && !m.isAbstract && !isCtor(m.name) && m.params.size == 1 &&
                        m.params[0] == "Ljava/lang/String;" &&
                        (absToolDesc == null || m.ret == absToolDesc)
                }?.name
            toolSingletonField =
                data.fields.firstOrNull { it.isStatic && it.type == helperClass.name }?.name
            val singletonName = toolSingletonField
            if (singletonName != null) {
                val candidates =
                    data.methods.filter { m ->
                        m.isStatic && !m.isAbstract && !isCtor(m.name) && m.params.isEmpty() &&
                            m.ret == helperClass.name &&
                            runCatching {
                                decodeBody(helperClass, m).fields.any { access ->
                                    access.read && access.isStatic &&
                                        access.owner == helperClass.name && access.name == singletonName
                                }
                            }.getOrDefault(false)
                    }
                val creating =
                    candidates.firstOrNull { m ->
                        runCatching { decodeBody(helperClass, m).news.any { it == helperClass.name } }
                            .getOrDefault(false)
                    }
                val writing =
                    candidates.firstOrNull { m ->
                        runCatching {
                            decodeBody(helperClass, m).fields.any { access ->
                                !access.read && access.isStatic &&
                                    access.owner == helperClass.name && access.name == singletonName
                            }
                        }.getOrDefault(false)
                    }
                toolSingletonFactory = (creating ?: writing ?: candidates.firstOrNull())?.name
            }
        }.onFailure { logWarn("SIDEBAR_AUTOMAP_RULE_TOOL_FAILED", it) }

        var handle: String? = null
        var handleCounts: List<String> = emptyList()
        var absToolContextField: String? = null
        var screenIdentifyToolClass: String? = null
        runCatching {
            val absTool = structure.absTool ?: return@runCatching
            val absData = absTool.data() ?: return@runCatching
            absToolContextField =
                absData.fields.firstOrNull { !it.isStatic && it.type == DESC_CONTEXT }?.name
            val subclasses =
                classes.values.filter { candidate ->
                    candidate.name != absTool.name && isSubclass(candidate, absTool.name, classes)
                }
            val counts = HashMap<String, Int>()
            for (candidate in subclasses) {
                val data = runCatching { candidate.data() }.getOrNull() ?: continue
                val names = HashSet<String>()
                for (m in data.methods) {
                    if (!m.isStatic && !m.isAbstract && !isCtor(m.name) &&
                        m.params.isEmpty() && m.ret == "V"
                    ) {
                        names.add(m.name)
                    }
                }
                for (name in names) counts[name] = (counts[name] ?: 0) + 1
            }
            val declared =
                absData.methods.filter { m ->
                    !m.isStatic && !isCtor(m.name) && m.params.isEmpty() && m.ret == "V"
                }.filter { m ->
                    val body = runCatching { decodeBody(absTool, m) }.getOrDefault(Body())
                    if (body.calls.any { call ->
                            isCollectionType(call.owner) && call.name in CLEARING_COLLECTION_CALLS
                        }
                    ) return@filter false
                    if (body.fields.any { f -> !f.isStatic && !f.read && isCollectionType(f.type) }) return@filter false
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
                            !m.isStatic && !m.isAbstract && !isCtor(m.name) && m.name == handleMethod &&
                                m.params.isEmpty() && m.ret == "V" && m.codeOff > 0
                        } ?: return@filter false
                        val body = runCatching { decodeBody(candidate, override) }.getOrNull() ?: return@filter false
                        body.constStrings.any { it.contains(SCREEN_IDENTIFY_MARK) }
                    }.map { it.name }.distinct()
                screenIdentifyToolClass = identify.singleOrNull()
            }
        }.onFailure { logWarn("SIDEBAR_AUTOMAP_RULE_ABSTOOL_FAILED", it) }

        var getShortcut: String? = null
        var shortcutSingletonField: String? = null
        var shortcutIconField: String? = null
        var shortcutGetIcon: String? = null
        runCatching {
            val shortcutHelper = structure.shortcutHelper ?: return@runCatching
            val shortcutDesc = structure.shortcut?.name
            val helperData = shortcutHelper.data() ?: return@runCatching
            getShortcut =
                helperData.methods.firstOrNull { m ->
                    !m.isStatic && !m.isAbstract && !isCtor(m.name) && m.params.size == 1 &&
                        m.params[0] == DESC_STRING && (shortcutDesc == null || m.ret == shortcutDesc)
                }?.name
            shortcutSingletonField =
                helperData.fields.firstOrNull { it.isStatic && it.type == shortcutHelper.name }?.name
        }.onFailure { logWarn("SIDEBAR_AUTOMAP_RULE_SHORTCUT_HELPER_FAILED", it) }
        runCatching {
            val shortcut = structure.shortcut ?: return@runCatching
            val data = shortcut.data() ?: return@runCatching
            val byteFields = data.fields.filter { !it.isStatic && it.type == "[B" }
            shortcutIconField = byteFields.singleOrNull()?.name
            shortcutGetIcon =
                data.methods.firstOrNull { m ->
                    !m.isStatic && !m.isAbstract && !isCtor(m.name) &&
                        m.params.isEmpty() && m.ret == "[B"
                }?.name
        }.onFailure { logWarn("SIDEBAR_AUTOMAP_RULE_SHORTCUT_FAILED", it) }

        val appPlatformClass = structure.appPlatformClass
        val appPlatformLaunch = structure.appPlatformLaunch
        val shortcutHelperClass = structure.shortcutHelper?.name
        val entryBeanClass = structure.entry?.bean?.name
        val appContextClass = structure.appContextClass
        val appContextField = structure.appContextField

        return SidebarAutoMapResult(
            helperClass = helper.name,
            init = initName,
            proxiesField = proxiesField,
            initProxies = initProxies,
            helperSingletonField = helperSingletonField,
            helperSingletonFactory = helperSingletonFactory,
            helperNoArgConstructor = helperNoArgConstructor,
            dataAccessor = dataAccessor,
            preload = preload,
            clearLike = clearLike,
            launcherLoad = launcherLoad,
            entryFields = entryFields,
            getToolByAlias = getToolByAlias,
            toolSingletonField = toolSingletonField,
            handle = handle,
            handleCounts = handleCounts,
            getShortcut = getShortcut,
            shortcutSingletonField = shortcutSingletonField,
            shortcutIconField = shortcutIconField,
            shortcutGetIcon = shortcutGetIcon,
            appPlatformLaunch = appPlatformLaunch,
            absToolContextField = absToolContextField,
            toolHelperClass = toolHelperClass,
            toolSingletonFactory = toolSingletonFactory,
            shortcutHelperClass = shortcutHelperClass,
            entryBeanClass = entryBeanClass,
            launcherProxyClass = structure.launcherProxy?.name,
            toolProxyClass = structure.toolProxy?.name,
            shortcutProxyClass = structure.shortcutProxy?.name,
            appPlatformClass = appPlatformClass,
            screenIdentifyToolClass = screenIdentifyToolClass,
            appContextClass = appContextClass,
            appContextField = appContextField,
        )
    }

    private fun isSubclass(candidate: DexClass, ancestor: String, classes: Map<String, DexClass>): Boolean {
        var current = candidate.superName
        var guard = 0
        while (current != null && guard++ < 64) {
            if (current == ancestor) return true
            current = classes[current]?.superName
        }
        return false
    }

    private val DEX_ENTRY = Regex("^classes\\d*\\.dex$")
}
