package io.github.hoerire.free.dex

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipFile

/** 方法/字段查询条件（与既有查询调用的 matcher 写法兼容的最小子集）。 */
class DexMethodQuery internal constructor() {
    private var builder: DexMethodMatcher? = null

    fun matcher(block: DexMethodMatcher.() -> Unit) {
        builder = DexMethodMatcher().apply(block)
    }

    internal fun compile(): CompiledMethodMatcher = (builder ?: DexMethodMatcher()).compile()
}

class DexMethodMatcher {
    var name: String? = null
    var returnType: String? = null
    var paramCount: Int? = null
    private var params: List<String>? = null
    private val eqStrings = ArrayList<String>(2)
    private val invokeDescriptors = ArrayList<String>(2)

    fun paramTypes(vararg types: String) {
        params = types.toList()
    }

    fun usingEqStrings(vararg values: String) {
        for (value in values) eqStrings.add(value)
    }

    fun addInvoke(descriptor: String) {
        invokeDescriptors.add(descriptor)
    }

    internal fun compile(): CompiledMethodMatcher =
        CompiledMethodMatcher(
            name = name,
            returnTypeDesc = returnType?.let { DexDescriptors.normalizeTypeDescriptor(it) },
            paramTypeDescs = params?.map { DexDescriptors.normalizeTypeDescriptor(it) },
            paramCount = paramCount,
            eqStrings = eqStrings.toList(),
            invokeDescriptors = invokeDescriptors.toList(),
        )
}

internal class CompiledMethodMatcher(
    val name: String?,
    val returnTypeDesc: String?,
    val paramTypeDescs: List<String>?,
    val paramCount: Int?,
    val eqStrings: List<String>,
    val invokeDescriptors: List<String>,
) {
    val needsBody: Boolean get() = eqStrings.isNotEmpty() || invokeDescriptors.isNotEmpty()
}

/** 字段只读/写入标记。 */
enum class FieldUsingType {
    Read,
    Write,
}

class UsingFieldData(val field: FieldData, val usingType: FieldUsingType)

/** 已定义成员：直接持有类数据中的访问标志与 code 偏移，方法体按需解码。 */
internal class DexDefinedMethod(
    val dex: DexFile,
    val classDef: DexClassDef,
    val methodIdx: Int,
    val flags: Int,
    val codeOff: Int,
)

internal class DexDefinedField(
    val dex: DexFile,
    val classDef: DexClassDef,
    val fieldIdx: Int,
    val flags: Int,
)

/** 类定义视图；字段/方法列表首次访问时构造，类没有 class_data 时为空列表。 */
class ClassData internal constructor(
    private val bridge: DexBridge,
    internal val classDef: DexClassDef?,
    val name: String,
    val descriptor: String,
) {
    val methods: MethodDataList by lazy {
        val def = classDef ?: return@lazy MethodDataList(emptyList())
        val info = def.classData()
        val result = ArrayList<MethodData>(info.methodIdx.size)
        for (index in info.methodIdx.indices) {
            val methodIdx = info.methodIdx[index]
            result.add(
                bridge.methodData(
                    def.dex,
                    methodIdx,
                    DexDefinedMethod(def.dex, def, methodIdx, info.methodFlags[index], info.codeOff[index]),
                    definitionKnown = true,
                ),
            )
        }
        MethodDataList(result)
    }

    val fields: List<FieldData> by lazy {
        val def = classDef ?: return@lazy emptyList()
        val info = def.classData()
        val result = ArrayList<FieldData>(info.fieldIdx.size)
        for (index in info.fieldIdx.indices) {
            val fieldIdx = info.fieldIdx[index]
            result.add(
                bridge.fieldData(
                    def.dex,
                    fieldIdx,
                    DexDefinedField(def.dex, def, fieldIdx, info.fieldFlags[index]),
                ),
            )
        }
        result
    }
}

class MethodDataList internal constructor(
    private val items: List<MethodData>,
) : List<MethodData> by items {
    fun findMethod(block: DexMethodQuery.() -> Unit): MethodDataList {
        val compiled = DexMethodQuery().apply(block).compile()
        return MethodDataList(items.filter { it.matches(compiled) })
    }
}

class MethodData internal constructor(
    private val bridge: DexBridge,
    internal val dex: DexFile,
    internal val methodIdx: Int,
    private val knownDefinition: DexDefinedMethod?,
    private val definitionKnown: Boolean,
) {
    private val definitionLazy: Lazy<DexDefinedMethod?> =
        if (definitionKnown) {
            lazyOf(knownDefinition)
        } else {
            lazy { bridge.findDefinedMethod(descriptor) }
        }

    val descriptor: String by lazy { dex.methodDescriptor(methodIdx) }
    val name: String by lazy { dex.methodName(methodIdx) }
    val className: String by lazy { DexDescriptors.typeName(dex.methodOwnerDescriptor(methodIdx)) }
    val paramTypeNames: List<String> by lazy { dex.methodParamTypeNames(methodIdx) }
    val returnTypeName: String by lazy { dex.methodReturnTypeName(methodIdx) }
    val paramCount: Int get() = dex.methodParamCount(methodIdx)
    val modifiers: Int get() = definitionOrNull()?.flags ?: 0
    val accessFlags: Int get() = modifiers
    val isStatic: Boolean get() = (modifiers and 0x8) != 0
    val declaredClass: ClassData? get() = definitionOrNull()?.let { bridge.classData(it.classDef) }

    internal fun definitionOrNull(): DexDefinedMethod? = definitionLazy.value

    private fun evidenceDex(): DexFile = definitionOrNull()?.dex ?: dex

    private fun evidence(): MethodEvidence =
        definitionOrNull()?.let { def -> def.dex.evidence(def.codeOff) } ?: MethodEvidence.EMPTY

    val invokes: MethodDataList by lazy {
        val sourceDex = evidenceDex()
        val ids = evidence().invokes
        val result = ArrayList<MethodData>(ids.size)
        for (invokedIdx in ids) {
            result.add(bridge.methodData(sourceDex, invokedIdx, null, definitionKnown = false))
        }
        MethodDataList(result)
    }

    val usingFields: List<UsingFieldData> by lazy {
        val sourceDex = evidenceDex()
        val uses = evidence().fields
        val result = ArrayList<UsingFieldData>(uses.size)
        for (use in uses) {
            val field = bridge.fieldData(sourceDex, use.fieldIdx, null)
            result.add(
                UsingFieldData(
                    field,
                    if (use.read) FieldUsingType.Read else FieldUsingType.Write,
                ),
            )
        }
        result
    }

    val usingStrings: List<String> by lazy { evidence().strings }

    val opNames: List<String> by lazy {
        definitionOrNull()?.let { def -> def.dex.opNames(def.codeOff) } ?: emptyList()
    }

    val opCodes: List<Int> by lazy {
        definitionOrNull()?.let { def -> def.dex.opCodes(def.codeOff) } ?: emptyList()
    }

    internal fun matches(compiled: CompiledMethodMatcher): Boolean {
        if (compiled.name != null && compiled.name != name) return false
        val proto = dex.methodProtoIdx(methodIdx)
        if (compiled.returnTypeDesc != null && compiled.returnTypeDesc != dex.protoReturnDescriptor(proto)) return false
        val count = dex.protoParamCount(proto)
        if (compiled.paramCount != null && compiled.paramCount != count) return false
        val expectedParams = compiled.paramTypeDescs
        if (expectedParams != null) {
            if (expectedParams.size != count) return false
            for (index in expectedParams.indices) {
                if (expectedParams[index] != dex.type(dex.protoParamTypeIdx(proto, index))) return false
            }
        }
        if (compiled.needsBody) {
            val definition = definitionOrNull()
            val bodyDex = definition?.dex ?: dex
            val codeOff = definition?.codeOff ?: 0
            val stringIndexes = IntArray(compiled.eqStrings.size) { index -> bodyDex.findStringIndex(compiled.eqStrings[index]) }
            return bodyDex.methodMatchesBody(codeOff, stringIndexes, compiled.invokeDescriptors)
        }
        return true
    }

    override fun toString(): String = descriptor
}

class FieldData internal constructor(
    private val bridge: DexBridge,
    internal val dex: DexFile,
    internal val fieldIdx: Int,
    private val knownDefinition: DexDefinedField?,
    private val definitionKnown: Boolean,
) {
    private val definitionLazy: Lazy<DexDefinedField?> =
        if (definitionKnown) {
            lazyOf(knownDefinition)
        } else {
            lazy { bridge.findDefinedField(descriptor) }
        }

    val descriptor: String by lazy { dex.fieldDescriptor(fieldIdx) }
    val name: String by lazy { dex.fieldName(fieldIdx) }
    val typeName: String by lazy { DexDescriptors.typeName(dex.fieldTypeDescriptor(fieldIdx)) }
    val type: ClassData by lazy { bridge.classDataForDescriptor(dex.fieldTypeDescriptor(fieldIdx)) }
    val declaredClass: ClassData? get() = definitionLazy.value?.let { bridge.classData(it.classDef) }
    val modifiers: Int get() = definitionLazy.value?.flags ?: 0
    val accessFlags: Int get() = modifiers
    val isStatic: Boolean get() = (modifiers and 0x8) != 0

    override fun toString(): String = descriptor
}

/**
 * 纯 Kotlin 的 APK/DEX 查询桥。
 *
 * 只解析 dex 头与各张表；类数据、字符串、方法体证据全部按需解码并缓存。
 * 支持 APK/ZIP/JAR（classes*.dex 或 *.dex）与裸 dex 文件，多 dex 按序号读取；
 * 单个 dex 损坏或版本不支持时跳过，全部不可用时抛出 IOException。
 * 查询只读，同一实例可被多线程并发查询；close 后拒绝新查询并释放 dex 引用。
 */
class DexBridge private constructor(
    private val dexes: MutableList<DexFile>,
    private val classesByDescriptor: LinkedHashMap<String, DexClassDef>,
) : Closeable {
    private val classDataCache = ConcurrentHashMap<String, ClassData>()
    private val methodDataCache = ConcurrentHashMap<Long, MethodData>()
    private val fieldDataCache = ConcurrentHashMap<Long, FieldData>()
    private val definedMethodCache = ConcurrentHashMap<String, Any>()
    private val definedFieldCache = ConcurrentHashMap<String, Any>()
    private val missing = Any()

    @Volatile private var closed = false

    fun isValid(): Boolean = !closed

    /** 兼容既有调用：纯 Kotlin 实现不需要配置 native 线程数，保留方法避免调用点改动。 */
    @Suppress("UNUSED_PARAMETER")
    fun setThreadNum(threadNum: Int) {
        checkOpen()
    }

    fun getDexNum(): Int {
        checkOpen()
        return dexes.size
    }

    fun getClassData(className: String): ClassData? {
        checkOpen()
        val descriptor = runCatching { DexDescriptors.classDescriptor(className) }.getOrNull() ?: return null
        val def = classesByDescriptor[descriptor] ?: return null
        return classData(def)
    }

    fun findMethod(block: DexMethodQuery.() -> Unit): MethodDataList {
        checkOpen()
        val matcher = DexMethodQuery().apply(block).compile()
        val results = ArrayList<MethodData>()
        for (dex in dexes) {
            val stringIndexes =
                if (matcher.eqStrings.isEmpty()) {
                    null
                } else {
                    IntArray(matcher.eqStrings.size) { index -> dex.findStringIndex(matcher.eqStrings[index]) }
                }
            if (stringIndexes != null && stringIndexes.any { it < 0 }) continue
            val requiredStringIndexes = stringIndexes ?: IntArray(0)
            for (def in dex.classDefs) {
                if (classesByDescriptor[def.descriptor] !== def) continue
                val info = def.classData()
                for (position in info.methodIdx.indices) {
                    val methodIdx = info.methodIdx[position]
                    val proto = dex.methodProtoIdx(methodIdx)
                    if (matcher.name != null && matcher.name != dex.methodName(methodIdx)) continue
                    if (matcher.returnTypeDesc != null &&
                        matcher.returnTypeDesc != dex.protoReturnDescriptor(proto)
                    ) continue
                    val count = dex.protoParamCount(proto)
                    if (matcher.paramCount != null && matcher.paramCount != count) continue
                    val expectedParams = matcher.paramTypeDescs
                    if (expectedParams != null) {
                        if (expectedParams.size != count) continue
                        var paramsMatch = true
                        for (index in expectedParams.indices) {
                            if (expectedParams[index] != dex.type(dex.protoParamTypeIdx(proto, index))) {
                                paramsMatch = false
                                break
                            }
                        }
                        if (!paramsMatch) continue
                    }
                    if (matcher.needsBody) {
                        if (!dex.methodMatchesBody(info.codeOff[position], requiredStringIndexes, matcher.invokeDescriptors)) {
                            continue
                        }
                    }
                    results.add(
                        methodData(
                            dex,
                            methodIdx,
                            DexDefinedMethod(dex, def, methodIdx, info.methodFlags[position], info.codeOff[position]),
                            definitionKnown = true,
                        ),
                    )
                }
            }
        }
        return MethodDataList(results)
    }

    internal fun classData(classDef: DexClassDef): ClassData =
        classDataCache[classDef.descriptor] ?: run {
            val created = ClassData(this, classDef, classDef.javaName, classDef.descriptor)
            classDataCache.putIfAbsent(classDef.descriptor, created) ?: created
        }

    internal fun classDataForDescriptor(descriptor: String): ClassData {
        classDataCache[descriptor]?.let { return it }
        val def = classesByDescriptor[descriptor]
        val created =
            if (def != null) {
                ClassData(this, def, def.javaName, def.descriptor)
            } else {
                val name = runCatching { DexDescriptors.typeName(descriptor) }.getOrDefault(descriptor)
                ClassData(this, null, name, descriptor)
            }
        return classDataCache.putIfAbsent(descriptor, created) ?: created
    }

    internal fun methodData(
        dex: DexFile,
        methodIdx: Int,
        definition: DexDefinedMethod?,
        definitionKnown: Boolean,
    ): MethodData {
        val key = (dex.dexId.toLong() shl 32) or (methodIdx.toLong() and 0xffffffffL)
        methodDataCache[key]?.let { return it }
        val created = MethodData(this, dex, methodIdx, definition, definitionKnown)
        return methodDataCache.putIfAbsent(key, created) ?: created
    }

    internal fun fieldData(
        dex: DexFile,
        fieldIdx: Int,
        definition: DexDefinedField?,
    ): FieldData {
        val key = (dex.dexId.toLong() shl 32) or (fieldIdx.toLong() and 0xffffffffL)
        fieldDataCache[key]?.let { return it }
        val created = FieldData(this, dex, fieldIdx, definition, definition != null)
        return fieldDataCache.putIfAbsent(key, created) ?: created
    }

    internal fun findDefinedMethod(descriptor: String): DexDefinedMethod? {
        definedMethodCache[descriptor]?.let { return if (it === missing) null else it as DexDefinedMethod }
        val parsed = DexDescriptors.parseMethodDescriptor(descriptor)
        var found: DexDefinedMethod? = null
        if (parsed != null) {
            val classDef = classesByDescriptor[parsed.ownerDescriptor]
            if (classDef != null) {
                val dex = classDef.dex
                val info = classDef.classData()
                for (position in info.methodIdx.indices) {
                    val methodIdx = info.methodIdx[position]
                    if (dex.methodName(methodIdx) != parsed.name) continue
                    val proto = dex.methodProtoIdx(methodIdx)
                    if (dex.protoReturnDescriptor(proto) != parsed.returnDescriptor) continue
                    if (dex.protoParamCount(proto) != parsed.paramDescriptors.size) continue
                    var matches = true
                    for (index in parsed.paramDescriptors.indices) {
                        if (dex.type(dex.protoParamTypeIdx(proto, index)) != parsed.paramDescriptors[index]) {
                            matches = false
                            break
                        }
                    }
                    if (!matches) continue
                    found = DexDefinedMethod(dex, classDef, methodIdx, info.methodFlags[position], info.codeOff[position])
                    break
                }
            }
        }
        definedMethodCache.putIfAbsent(descriptor, found ?: missing)
        return found
    }

    internal fun findDefinedField(descriptor: String): DexDefinedField? {
        definedFieldCache[descriptor]?.let { return if (it === missing) null else it as DexDefinedField }
        val parsed = DexDescriptors.parseFieldDescriptor(descriptor)
        var found: DexDefinedField? = null
        if (parsed != null) {
            val classDef = classesByDescriptor[parsed.ownerDescriptor]
            if (classDef != null) {
                val dex = classDef.dex
                val info = classDef.classData()
                for (position in info.fieldIdx.indices) {
                    val fieldIdx = info.fieldIdx[position]
                    if (dex.fieldName(fieldIdx) != parsed.name) continue
                    if (dex.fieldTypeDescriptor(fieldIdx) != parsed.typeDescriptor) continue
                    found = DexDefinedField(dex, classDef, fieldIdx, info.fieldFlags[position])
                    break
                }
            }
        }
        definedFieldCache.putIfAbsent(descriptor, found ?: missing)
        return found
    }

    override fun close() {
        if (closed) return
        closed = true
        classesByDescriptor.clear()
        classDataCache.clear()
        methodDataCache.clear()
        fieldDataCache.clear()
        definedMethodCache.clear()
        definedFieldCache.clear()
        dexes.clear()
    }

    private fun checkOpen() {
        if (closed) throw IllegalStateException("DEX_BRIDGE_CLOSED")
    }

    companion object {
        private val DEX_ENTRY = Regex("^classes\\d*\\.dex$")

        private fun dexOrder(name: String): Int =
            if (name == "classes.dex") {
                1
            } else {
                name.removePrefix("classes").removeSuffix(".dex").toIntOrNull() ?: Int.MAX_VALUE
            }

        @JvmStatic
        fun create(apkPath: String): DexBridge = createWithLimits(apkPath, DEX_MAX_FILES, DEX_MAX_BYTES)

        /** 仅供测试覆盖上限行为；生产路径使用 [DEX_MAX_FILES] / [DEX_MAX_BYTES]。 */
        internal fun createWithLimits(apkPath: String, maxFiles: Int, maxBytes: Long): DexBridge {
            val file = File(apkPath)
            if (!file.isFile) throw FileNotFoundException(apkPath)
            val dexBytes = readDexBytes(file, maxFiles, maxBytes)
            if (dexBytes.isEmpty()) throw IOException("DEX_NO_ENTRIES")
            val dexes = ArrayList<DexFile>(dexBytes.size)
            var lastFailure: Throwable? = null
            for ((index, bytes) in dexBytes.withIndex()) {
                try {
                    dexes.add(DexFile.parse(bytes, index))
                } catch (failure: DexFormatException) {
                    lastFailure = failure
                } catch (failure: RuntimeException) {
                    lastFailure = failure
                }
            }
            if (dexes.isEmpty()) {
                throw IOException("DEX_PARSE_FAILED", lastFailure)
            }
            val classes = LinkedHashMap<String, DexClassDef>(4096)
            for (dex in dexes) {
                for (def in dex.classDefs) {
                    if (!classes.containsKey(def.descriptor)) classes[def.descriptor] = def
                }
            }
            return DexBridge(dexes, classes)
        }

        private fun readDexBytes(file: File, maxFiles: Int, maxBytes: Long): List<ByteArray> {
            val header = ByteArray(8)
            val headerRead = file.inputStream().use { stream -> readFully(stream, header) }
            if (headerRead >= 4 && header[0] == 'd'.code.toByte() && header[1] == 'e'.code.toByte() &&
                header[2] == 'x'.code.toByte() && header[3] == '\n'.code.toByte()
            ) {
                val length = file.length()
                if (length > Int.MAX_VALUE || length > maxBytes) throw IOException("DEX_TOO_LARGE")
                return listOf(file.readBytes())
            }
            return try {
                readZipDex(file, maxFiles, maxBytes)
            } catch (failure: IOException) {
                if (failure is FileNotFoundException ||
                    failure.message == "DEX_TOO_LARGE" ||
                    failure.message == "DEX_TOO_MANY"
                ) {
                    throw failure
                }
                throw IOException("DEX_CONTAINER_UNSUPPORTED", failure)
            }
        }

        private fun readFully(input: InputStream, buffer: ByteArray): Int {
            var offset = 0
            while (offset < buffer.size) {
                val read = input.read(buffer, offset, buffer.size - offset)
                if (read < 0) break
                offset += read
            }
            return offset
        }

        private fun readZipDex(file: File, maxFiles: Int, maxBytes: Long): List<ByteArray> {
            val result = ArrayList<ByteArray>()
            var totalBytes = 0L
            ZipFile(file).use { zip ->
                val all = zip.entries().asSequence().filter { entry -> !entry.isDirectory }.toList()
                var candidates =
                    all.filter { entry -> DEX_ENTRY.matches(entry.name) }
                        .sortedBy { entry -> dexOrder(entry.name) }
                if (candidates.isEmpty()) {
                    candidates = all.filter { entry -> entry.name.endsWith(".dex") }.sortedBy { entry -> entry.name }
                }
                if (candidates.isEmpty()) throw IOException("DEX_NO_ENTRIES")
                if (candidates.size > maxFiles) throw IOException("DEX_TOO_MANY")
                for (entry in candidates) {
                    val size = entry.size
                    if (size > maxBytes - totalBytes) throw IOException("DEX_TOO_LARGE")
                    val bytes =
                        zip.getInputStream(entry).use { input ->
                            readEntry(input, size, maxBytes - totalBytes)
                        }
                    totalBytes += bytes.size
                    if (totalBytes > maxBytes) throw IOException("DEX_TOO_LARGE")
                    result.add(bytes)
                }
            }
            return result
        }

        private fun readEntry(input: InputStream, size: Long, remaining: Long): ByteArray {
            if (size in 1..Int.MAX_VALUE.toLong() && size <= remaining) {
                val buffer = ByteArray(size.toInt())
                val read = readFully(input, buffer)
                if (read == buffer.size) return buffer
                val output = ByteArrayOutputStream((read + 1024).coerceAtLeast(1024))
                output.write(buffer, 0, read)
                val chunk = ByteArray(64 * 1024)
                var total = read.toLong()
                while (true) {
                    val count = input.read(chunk)
                    if (count <= 0) break
                    total += count
                    if (total > remaining) throw IOException("DEX_TOO_LARGE")
                    output.write(chunk, 0, count)
                }
                return output.toByteArray()
            }
            val output = ByteArrayOutputStream(minOf(size.coerceAtLeast(0L), 8L * 1024 * 1024).toInt())
            val buffer = ByteArray(64 * 1024)
            var total = 0L
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                total += read
                if (total > remaining) throw IOException("DEX_TOO_LARGE")
                output.write(buffer, 0, read)
            }
            return output.toByteArray()
        }
    }
}
