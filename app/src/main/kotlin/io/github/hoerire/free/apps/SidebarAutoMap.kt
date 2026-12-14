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
 * 结果按进程缓存；解析失败记录一行诊断并返回 null，调用方继续走原有兜底。
 */
internal data class SidebarAutoMapResult(
    val helperClass: String? = null,
    val init: String? = null,
    val proxiesField: String? = null,
    val initProxies: String? = null,
    val helperSingletonField: String? = null,
    val dataField: String? = null,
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
        }.take(200)
    }
}

internal object SidebarAutoMap {
    private const val TAG = "FreeSidebarAutoMap"
    private const val SIDEBAR_PACKAGE = "com.coloros.smartsidebar"
    private const val MAX_DEX_BYTES = 128 * 1024 * 1024
    private const val MAX_DEX_FILES = 32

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
    fun resolve(context: Context, apkPaths: List<String>? = null): SidebarAutoMapResult? {
        cached?.let { return it }
        val paths =
            apkPaths?.takeIf { it.isNotEmpty() }
                ?: runCatching { apkPaths(context) }.getOrElse { emptyList() }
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

        fun skipUleb() {
            while (true) {
                val b = u8()
                if (b and 0x80 == 0) return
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
        val flags: Int,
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
        val helper =
            findSuffix(classes, "/entrybeans/EntryBeanHelper;")
                ?: throw AutoMapException("NO_HELPER")
        return buildResult(classes, helper)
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
                val flags = cursor.uleb()
                val ref = dex.field(index) ?: throw AutoMapException("BAD_FIELD_REF")
                fields.add(FieldInfo(ref.name, ref.type, isStatic, flags))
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

    private fun buildResult(classes: LinkedHashMap<String, DexClass>, helper: DexClass): SidebarAutoMapResult {
        var initName: String? = null
        var proxiesField: String? = null
        var initProxies: String? = null
        var helperSingletonField: String? = null
        runCatching {
            val data = helper.data() ?: return@runCatching
            initName =
                data.methods.firstOrNull { m ->
                    !m.isStatic && !m.isAbstract && !isCtor(m.name) && m.params.size == 1 &&
                        m.params[0] == "Landroid/content/Context;" && m.ret == "V"
                }?.name
            val proxyField = data.fields.firstOrNull { !it.isStatic && isCollectionType(it.type) }
            proxiesField = proxyField?.name
            helperSingletonField =
                data.fields.firstOrNull { it.isStatic && it.type == helper.name }?.name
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
            val proxy = findSuffix(classes, "/entrybeans/proxies/DataProxy;")
            val data = proxy?.data() ?: return@runCatching
            dataField = data.fields.firstOrNull { !it.isStatic && isCollectionType(it.type) }?.name
            dataAccessor =
                data.methods.firstOrNull { m ->
                    !m.isStatic && !m.isAbstract && !isCtor(m.name) && m.params.isEmpty() &&
                        isCollectionType(m.ret)
                }?.name
            val voidNoArg =
                data.methods.filter { m ->
                    !m.isStatic && !isCtor(m.name) && m.params.isEmpty() && m.ret == "V"
                }
            val concrete = voidNoArg.filter { !it.isAbstract && it.codeOff > 0 }
            val bodies = HashMap<String, Body>()
            for (m in concrete) {
                bodies[m.name] =
                    runCatching { decodeBody(proxy!!, m) }.getOrDefault(Body())
            }
            val destructiveNames = setOf("destroy", "clear", "release", "close")
            val destructiveCalls =
                setOf("clear", "remove", "removeAll", "retainAll", "destroy", "release", "close")
            fun isClearOrDestroy(m: MethodInfo, body: Body): Boolean {
                val lower = m.name.lowercase()
                if (lower in destructiveNames || lower.contains("destroy")) return true
                if (body.calls.any { call ->
                        call.name.lowercase() in destructiveCalls ||
                            call.name.contains("destroy", ignoreCase = true)
                    }
                ) return true
                return body.constStrings.any { it.contains("destroy", ignoreCase = true) }
            }
            fun isPrintOrDump(body: Body): Boolean =
                body.calls.any { call ->
                    call.name == "forEach" || call.name == "iterator" ||
                        call.name == "stream" || call.name == "parallelStream"
                } && body.fields.any { field ->
                    field.read && !field.isStatic && field.name == dataField
                }
            clearLike =
                concrete.filter { m -> isClearOrDestroy(m, bodies[m.name] ?: Body()) }
                    .map { it.name }.distinct()
            val clearSet = clearLike.toSet()
            val concretePreload =
                concrete.firstOrNull { m ->
                    val body = bodies[m.name] ?: Body()
                    m.name != dataAccessor && m.name !in clearSet &&
                        !body.isEmpty && !isClearOrDestroy(m, body) && !isPrintOrDump(body)
                }
            preload = concretePreload?.name
            if (preload == null) {
                // 17.13.0 等版本：preload 变成抽象方法，由各 Proxy 子类覆盖并打印 "preload" 日志。
                val abstractCandidates =
                    voidNoArg.filter { it.isAbstract || it.codeOff == 0L }
                        .map { it.name }.distinct()
                if (abstractCandidates.isNotEmpty()) {
                    val subclasses =
                        classes.values.filter { candidate ->
                            candidate.name != proxy!!.name && isSubclass(candidate, proxy.name, classes)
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
                            if (body.constStrings.any { it.contains("preload", ignoreCase = true) }) count++
                        }
                        if (count > 0) overrideCounts[name] = count
                    }
                    preload =
                        abstractCandidates.filter { (overrideCounts[it] ?: 0) > 0 }
                            .sortedByDescending { overrideCounts[it] ?: 0 }
                            .firstOrNull()
                }
            }
        }.onFailure { logWarn("SIDEBAR_AUTOMAP_RULE_DATAPROXY_FAILED", it) }

        var launcherLoad: String? = null
        runCatching {
            val launcher = findSuffix(classes, "/entrybeans/proxies/LauncherAppProxy;")
            val data = launcher?.data() ?: return@runCatching
            val concrete =
                data.methods.filter { m ->
                    !m.isStatic && !m.isAbstract && !isCtor(m.name) &&
                        m.params.isEmpty() && m.ret == "V" && m.codeOff > 0
                }
            val matched = ArrayList<Pair<MethodInfo, Body>>()
            for (m in concrete) {
                val body = runCatching { decodeBody(launcher!!, m) }.getOrDefault(Body())
                val callsLoadAll = body.calls.any { it.name == "loadAllLauncherActivityInfos" }
                val refsSynthetic =
                    body.news.any { it.contains("\$loadAll") } ||
                        body.calls.any { call ->
                            call.owner.contains("\$loadAll") || call.ret.contains("\$loadAll") ||
                                call.params.any { it.contains("\$loadAll") }
                        } ||
                        body.fields.any { field ->
                            field.owner.contains("\$loadAll") || field.type.contains("\$loadAll")
                        }
                val dataSizeLog =
                    body.fields.any { it.read && !it.isStatic && it.name == dataField } &&
                        body.calls.any { it.name == "size" } &&
                        body.constStrings.any { it.contains("loadAllLauncherActivityInfos") }
                if (callsLoadAll || refsSynthetic || dataSizeLog) matched.add(m to body)
            }
            val callPreferred =
                matched.firstOrNull { (_, body) ->
                    body.calls.any { it.name == "loadAllLauncherActivityInfos" }
                }
            launcherLoad = (callPreferred ?: matched.firstOrNull())?.first?.name
        }.onFailure { logWarn("SIDEBAR_AUTOMAP_RULE_LAUNCHER_FAILED", it) }

        var entryFields: Map<String, String> = emptyMap()
        runCatching {
            val bean = findSuffix(classes, "/entrybeans/models/beans/EntryBean;")
            val data = bean?.data() ?: return@runCatching
            val writeToParcel =
                data.methods.firstOrNull { it.name == "writeToParcel" }
                    ?: data.methods.firstOrNull { m ->
                        !m.isStatic && !m.isAbstract && !isCtor(m.name) && m.ret == "V" &&
                            m.params.size == 2 && m.params[0] == "Landroid/os/Parcel;"
                    }
                    ?: return@runCatching
            val reads =
                decodeBody(bean!!, writeToParcel).fields.filter { access ->
                    access.read && !access.isStatic &&
                        (access.owner.endsWith("/ItemBean;") || access.owner.endsWith("/EntryBean;"))
                }
            if (reads.size == PARCEL_SEMANTICS.size &&
                reads.indices.all { index -> reads[index].type == PARCEL_TYPES[index] }
            ) {
                val mapped = LinkedHashMap<String, String>(PARCEL_SEMANTICS.size)
                for (index in PARCEL_SEMANTICS.indices) mapped[PARCEL_SEMANTICS[index]] = reads[index].name
                entryFields = mapped
            }
        }.onFailure { logWarn("SIDEBAR_AUTOMAP_RULE_ENTRY_FAILED", it) }

        var getToolByAlias: String? = null
        var toolSingletonField: String? = null
        runCatching {
            val toolHelper = findSuffix(classes, "/entrybeans/ToolEntryHelper;")
            val data = toolHelper?.data() ?: return@runCatching
            getToolByAlias =
                data.methods.firstOrNull { m ->
                    !m.isStatic && !m.isAbstract && !isCtor(m.name) && m.params.size == 1 &&
                        m.params[0] == "Ljava/lang/String;" && m.ret.endsWith("/AbsTool;")
                }?.name
            toolSingletonField =
                data.fields.firstOrNull { it.isStatic && it.type == toolHelper!!.name }?.name
        }.onFailure { logWarn("SIDEBAR_AUTOMAP_RULE_TOOL_FAILED", it) }

        var handle: String? = null
        var handleCounts: List<String> = emptyList()
        runCatching {
            val absTool = findSuffix(classes, "/models/tools/AbsTool;")
            val absData = absTool?.data() ?: return@runCatching
            val counts = HashMap<String, Int>()
            for (candidate in classes.values) {
                if (candidate.name == absTool!!.name) continue
                if (!isSubclass(candidate, absTool!!.name, classes)) continue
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
            val destroyLike = Regex("(?i)(destroy|release|close|clear|remove)")
            val declared =
                absData.methods.filter { m ->
                    !m.isStatic && !isCtor(m.name) && m.params.isEmpty() && m.ret == "V"
                }.filter { m ->
                    if (destroyLike.containsMatchIn(m.name)) return@filter false
                    val body = runCatching { decodeBody(absTool!!, m) }.getOrDefault(Body())
                    if (body.constStrings.any { destroyLike.containsMatchIn(it) }) return@filter false
                    if (body.calls.any { destroyLike.containsMatchIn(it.name) }) return@filter false
                    true
                }.map { it.name }.distinct()
            val ranked =
                declared.filter { (counts[it] ?: 0) > 0 }
                    .sortedByDescending { counts[it] ?: 0 }
                    .map { it to (counts[it] ?: 0) }
            handle = ranked.firstOrNull()?.first
            handleCounts = ranked.take(6).map { (name, count) -> name + "=" + count }
        }.onFailure { logWarn("SIDEBAR_AUTOMAP_RULE_ABSTOOL_FAILED", it) }

        var getShortcut: String? = null
        var shortcutSingletonField: String? = null
        var shortcutIconField: String? = null
        var shortcutGetIcon: String? = null
        runCatching {
            val shortcutHelper = findSuffix(classes, "/entrybeans/ShortcutEntryHelper;")
            val helperData = shortcutHelper?.data()
            getShortcut =
                helperData?.methods?.firstOrNull { m ->
                    !m.isStatic && !m.isAbstract && !isCtor(m.name) && m.params.size == 1 &&
                        m.params[0] == "Ljava/lang/String;" && m.ret.endsWith("/Shortcut;")
                }?.name
            shortcutSingletonField =
                helperData?.fields?.firstOrNull { it.isStatic && it.type == shortcutHelper!!.name }?.name
        }.onFailure { logWarn("SIDEBAR_AUTOMAP_RULE_SHORTCUT_HELPER_FAILED", it) }
        runCatching {
            val shortcut = findSuffix(classes, "/models/shortcuts/Shortcut;")
            val data = shortcut?.data() ?: return@runCatching
            val byteFields = data.fields.filter { !it.isStatic && it.type == "[B" }
            shortcutIconField = byteFields.singleOrNull()?.name
            shortcutGetIcon =
                data.methods.firstOrNull { m ->
                    !m.isStatic && !m.isAbstract && !isCtor(m.name) &&
                        m.params.isEmpty() && m.ret == "[B"
                }?.name
        }.onFailure { logWarn("SIDEBAR_AUTOMAP_RULE_SHORTCUT_FAILED", it) }

        var panelStateCandidates: List<String> = emptyList()
        runCatching {
            val panel = findSuffix(classes, "/edgepanel/PanelMainView;")
            val data = panel?.data() ?: return@runCatching
            val all =
                data.methods.filter { m ->
                    !m.isStatic && !m.isAbstract && !isCtor(m.name) && m.params.size == 1 &&
                        m.params[0].endsWith("\$State;") && m.ret == "V"
                }.map { it.name }.distinct()
            val primary = all.filter { !it.startsWith("get") && !it.startsWith("set") }
            val secondary = all.filter { it.startsWith("get") || it.startsWith("set") }
            panelStateCandidates = primary + secondary
        }.onFailure { logWarn("SIDEBAR_AUTOMAP_RULE_PANEL_FAILED", it) }

        var appPlatformLaunch: String? = null
        runCatching {
            val platform = findSuffix(classes, "/utils/AppPlatformUtils;")
            val data = platform?.data() ?: return@runCatching
            val matches =
                data.methods.filter { m ->
                    m.isStatic && !m.isAbstract && !isCtor(m.name) && m.params.size == 1 &&
                        m.params[0] == "Landroid/content/Intent;" && m.ret == "V"
                }
            appPlatformLaunch = matches.singleOrNull()?.name
        }.onFailure { logWarn("SIDEBAR_AUTOMAP_RULE_PLATFORM_FAILED", it) }

        return SidebarAutoMapResult(
            helperClass = helper.name,
            init = initName,
            proxiesField = proxiesField,
            initProxies = initProxies,
            helperSingletonField = helperSingletonField,
            dataField = dataField,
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
            panelStateCandidates = panelStateCandidates,
            appPlatformLaunch = appPlatformLaunch,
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
