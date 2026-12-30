package io.github.hoerire.free.dex

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReferenceArray

/** 类数据：字段与方法按 dex 原始顺序（静态/实例字段、直接/虚方法）紧凑存放。 */
internal class ClassDataInfo(
    val fieldIdx: IntArray,
    val fieldFlags: IntArray,
    val methodIdx: IntArray,
    val methodFlags: IntArray,
    val codeOff: IntArray,
) {
    companion object {
        val EMPTY = ClassDataInfo(IntArray(0), IntArray(0), IntArray(0), IntArray(0), IntArray(0))
    }
}

internal class DexClassDef(
    val classIdx: Int,
    val descriptor: String,
    val accessFlags: Int,
    val superIdx: Int,
    val classDataOff: Int,
) {
    private var dexRef: DexFile? = null

    val dex: DexFile
        get() = dexRef ?: throw IllegalStateException("DEX_CLASS_NOT_BOUND")

    internal fun bindDex(file: DexFile) {
        dexRef = file
    }

    val javaName: String by lazy { DexDescriptors.typeName(descriptor) }

    @Volatile private var dataLoaded = false
    private var data: ClassDataInfo = ClassDataInfo.EMPTY

    fun classData(): ClassDataInfo {
        if (dataLoaded) return data
        synchronized(this) {
            if (!dataLoaded) {
                data =
                    if (classDataOff == 0) {
                        ClassDataInfo.EMPTY
                    } else {
                        try {
                            dex.parseClassData(classDataOff)
                        } catch (_: DexFormatException) {
                            ClassDataInfo.EMPTY
                        } catch (_: IndexOutOfBoundsException) {
                            ClassDataInfo.EMPTY
                        }
                    }
                dataLoaded = true
            }
            return data
        }
    }
}

/** 一次方法体的字段访问证据。 */
internal class FieldUse(val fieldIdx: Int, val read: Boolean)

/** 方法体证据：字符串、调用、字段访问与分支指令名；仅对真正访问方法体的方法解码并缓存。 */
internal class MethodEvidence(
    val strings: List<String>,
    val invokes: IntArray,
    val fields: List<FieldUse>,
    val branches: List<String>,
) {
    companion object {
        val EMPTY = MethodEvidence(emptyList(), IntArray(0), emptyList(), emptyList())
    }
}

/** 已解析的 dex 文件：表结构只解析一次，类数据/字符串/方法体按需解码并缓存。 */
internal class DexFile private constructor(
    val data: ByteArray,
    val dexId: Int,
    val version: Int,
    private val limit: Int,
    private val stringOffsets: IntArray,
    private val typeStringIdx: IntArray,
    private val protoReturnTypeIdx: IntArray,
    private val protoParamsOff: IntArray,
    private val protoParamCount: IntArray,
    val fieldClassIdx: IntArray,
    val fieldTypeIdx: IntArray,
    val fieldNameIdx: IntArray,
    val methodClassIdx: IntArray,
    val methodProtoIdx: IntArray,
    val methodNameIdx: IntArray,
    val classDefs: List<DexClassDef>,
) {
    private val stringCache = AtomicReferenceArray<String?>(stringOffsets.size)
    private val typeCache = AtomicReferenceArray<String?>(typeStringIdx.size)
    private val stringIndexCache = ConcurrentHashMap<String, Int>()
    private val evidenceCache = ConcurrentHashMap<Int, MethodEvidence>()

    val stringCount: Int get() = stringOffsets.size
    val typeCount: Int get() = typeStringIdx.size
    val protoCount: Int get() = protoReturnTypeIdx.size
    val fieldCount: Int get() = fieldClassIdx.size
    val methodCount: Int get() = methodClassIdx.size

    fun string(index: Int): String {
        if (index < 0 || index >= stringOffsets.size) throw DexFormatException("BAD_STRING")
        stringCache.get(index)?.let { return it }
        val decoded = decodeStringAt(stringOffsets[index])
        stringCache.lazySet(index, decoded)
        return decoded
    }

    fun type(index: Int): String {
        if (index < 0 || index >= typeStringIdx.size) throw DexFormatException("BAD_TYPE")
        typeCache.get(index)?.let { return it }
        val decoded = string(typeStringIdx[index])
        typeCache.lazySet(index, decoded)
        return decoded
    }

    fun protoReturnTypeIdx(protoIdx: Int): Int {
        if (protoIdx < 0 || protoIdx >= protoReturnTypeIdx.size) throw DexFormatException("BAD_PROTO")
        return protoReturnTypeIdx[protoIdx]
    }

    fun protoReturnDescriptor(protoIdx: Int): String = type(protoReturnTypeIdx(protoIdx))

    fun protoParamCount(protoIdx: Int): Int {
        if (protoIdx < 0 || protoIdx >= protoParamCount.size) throw DexFormatException("BAD_PROTO")
        return protoParamCount[protoIdx]
    }

    fun protoParamTypeIdx(protoIdx: Int, paramIndex: Int): Int {
        if (protoIdx < 0 || protoIdx >= protoParamsOff.size) throw DexFormatException("BAD_PROTO")
        val count = protoParamCount[protoIdx]
        if (paramIndex < 0 || paramIndex >= count) throw DexFormatException("BAD_PROTO_PARAM")
        val offset = protoParamsOff[protoIdx]
        return u16(offset + 4 + paramIndex * 2)
    }

    fun protoParamDescriptors(protoIdx: Int): List<String> {
        val count = protoParamCount(protoIdx)
        if (count == 0) return emptyList()
        val result = ArrayList<String>(count)
        for (index in 0 until count) result.add(type(protoParamTypeIdx(protoIdx, index)))
        return result
    }

    fun protoParamTypeNames(protoIdx: Int): List<String> {
        val count = protoParamCount(protoIdx)
        if (count == 0) return emptyList()
        val result = ArrayList<String>(count)
        for (index in 0 until count) result.add(DexDescriptors.typeName(type(protoParamTypeIdx(protoIdx, index))))
        return result
    }

    fun fieldOwnerDescriptor(fieldIdx: Int): String {
        if (fieldIdx < 0 || fieldIdx >= fieldClassIdx.size) throw DexFormatException("BAD_FIELD")
        return type(fieldClassIdx[fieldIdx])
    }

    fun fieldTypeDescriptor(fieldIdx: Int): String {
        if (fieldIdx < 0 || fieldIdx >= fieldTypeIdx.size) throw DexFormatException("BAD_FIELD")
        return type(fieldTypeIdx[fieldIdx])
    }

    fun fieldName(fieldIdx: Int): String {
        if (fieldIdx < 0 || fieldIdx >= fieldNameIdx.size) throw DexFormatException("BAD_FIELD")
        return string(fieldNameIdx[fieldIdx])
    }

    fun fieldDescriptor(fieldIdx: Int): String =
        DexDescriptors.fieldDescriptor(fieldOwnerDescriptor(fieldIdx), fieldName(fieldIdx), fieldTypeDescriptor(fieldIdx))

    fun methodOwnerDescriptor(methodIdx: Int): String {
        if (methodIdx < 0 || methodIdx >= methodClassIdx.size) throw DexFormatException("BAD_METHOD")
        return type(methodClassIdx[methodIdx])
    }

    fun methodName(methodIdx: Int): String {
        if (methodIdx < 0 || methodIdx >= methodNameIdx.size) throw DexFormatException("BAD_METHOD")
        return string(methodNameIdx[methodIdx])
    }

    fun methodProtoIdx(methodIdx: Int): Int {
        if (methodIdx < 0 || methodIdx >= methodProtoIdx.size) throw DexFormatException("BAD_METHOD")
        return methodProtoIdx[methodIdx]
    }

    fun methodReturnDescriptor(methodIdx: Int): String =
        protoReturnDescriptor(methodProtoIdx(methodIdx))

    fun methodParamCount(methodIdx: Int): Int =
        protoParamCount(methodProtoIdx(methodIdx))

    fun methodParamDescriptors(methodIdx: Int): List<String> =
        protoParamDescriptors(methodProtoIdx(methodIdx))

    fun methodParamTypeNames(methodIdx: Int): List<String> =
        protoParamTypeNames(methodProtoIdx(methodIdx))

    fun methodReturnTypeName(methodIdx: Int): String =
        DexDescriptors.typeName(methodReturnDescriptor(methodIdx))

    fun methodDescriptor(methodIdx: Int): String =
        DexDescriptors.methodDescriptor(
            methodOwnerDescriptor(methodIdx),
            methodName(methodIdx),
            methodParamDescriptors(methodIdx),
            methodReturnDescriptor(methodIdx),
        )

    /** 在字符串池中按内容查找下标（按 MUTF-8 字节直接比对，不解码整个字符串池）；找不到返回 -1。 */
    fun findStringIndex(value: String): Int {
        stringIndexCache[value]?.let { return it }
        val target = Mutf8.encode(value)
        var found = -1
        for (index in stringOffsets.indices) {
            val offset = stringOffsets[index]
            var p = offset
            var bytes = 0
            while (true) {
                if (p >= limit) {
                    p = -1
                    break
                }
                val byte = data[p++].toInt() and 0xff
                if (byte and 0x80 == 0) break
                bytes++
                if (bytes > 4) {
                    p = -1
                    break
                }
            }
            if (p < 0 || p + target.size >= limit) continue
            if (data[p + target.size].toInt() != 0) continue
            var matches = true
            for (i in target.indices) {
                if (data[p + i] != target[i]) {
                    matches = false
                    break
                }
            }
            if (matches) {
                found = index
                break
            }
        }
        stringIndexCache[value] = found
        return found
    }

    fun evidence(codeOff: Int): MethodEvidence {
        if (codeOff <= 0) return MethodEvidence.EMPTY
        evidenceCache[codeOff]?.let { return it }
        val computed =
            try {
                decodeEvidence(codeOff)
            } catch (_: DexFormatException) {
                MethodEvidence.EMPTY
            } catch (_: IndexOutOfBoundsException) {
                MethodEvidence.EMPTY
            }
        return evidenceCache.putIfAbsent(codeOff, computed) ?: computed
    }

    /** 查询匹配的快速路径：一条指令扫描同时核对所需字符串与调用，不构建证据对象。 */
    fun methodMatchesBody(codeOff: Int, requiredStringIndexes: IntArray, requiredInvokeDescriptors: List<String>): Boolean {
        if (requiredStringIndexes.isEmpty() && requiredInvokeDescriptors.isEmpty()) return true
        if (codeOff <= 0) return false
        for (index in requiredStringIndexes) if (index < 0) return false
        val insns = codeItem(codeOff) ?: return false
        val start = insns.first
        val size = insns.second
        val foundStrings = BooleanArray(requiredStringIndexes.size)
        var remainingStrings = requiredStringIndexes.size
        val foundInvokes = BooleanArray(requiredInvokeDescriptors.size)
        var remainingInvokes = requiredInvokeDescriptors.size
        var u = 0
        while (u < size) {
            val unit = unitAt(start, u)
            if (unit == 0x0100 || unit == 0x0200 || unit == 0x0300) {
                u += payloadUnits(start, u, size, unit)
                if (u <= 0) break
                continue
            }
            val op = unit and 0xff
            when (op) {
                0x1a -> {
                    if (u + 1 < size && remainingStrings > 0) {
                        val stringIdx = unitAt(start, u + 1)
                        for (i in requiredStringIndexes.indices) {
                            if (!foundStrings[i] && requiredStringIndexes[i] == stringIdx) {
                                foundStrings[i] = true
                                remainingStrings--
                            }
                        }
                    }
                }
                0x1b -> {
                    if (u + 2 < size && remainingStrings > 0) {
                        val raw = u32(start + (u + 1) * 2)
                        if (raw in 0..Int.MAX_VALUE.toLong()) {
                            val stringIdx = raw.toInt()
                            for (i in requiredStringIndexes.indices) {
                                if (!foundStrings[i] && requiredStringIndexes[i] == stringIdx) {
                                    foundStrings[i] = true
                                    remainingStrings--
                                }
                            }
                        }
                    }
                }
                in 0x6e..0x72, in 0x74..0x78 -> {
                    if (u + 1 < size && remainingInvokes > 0) {
                        val methodIdx = unitAt(start, u + 1)
                        val descriptor = methodDescriptor(methodIdx)
                        for (i in requiredInvokeDescriptors.indices) {
                            if (!foundInvokes[i] && requiredInvokeDescriptors[i] == descriptor) {
                                foundInvokes[i] = true
                                remainingInvokes--
                            }
                        }
                    }
                }
            }
            if (remainingStrings == 0 && remainingInvokes == 0) return true
            val width = DexOpcodes.WIDTH[op]
            if (width <= 0) break
            u += width
        }
        return remainingStrings == 0 && remainingInvokes == 0
    }

    /** 方法体里全部可执行指令的操作码名称（按代码顺序，跳过 payload）。 */
    fun opNames(codeOff: Int): List<String> {
        if (codeOff <= 0) return emptyList()
        val insns = codeItem(codeOff) ?: return emptyList()
        val start = insns.first
        val size = insns.second
        val names = ArrayList<String>()
        var u = 0
        while (u < size) {
            val unit = unitAt(start, u)
            if (unit == 0x0100 || unit == 0x0200 || unit == 0x0300) {
                u += payloadUnits(start, u, size, unit)
                if (u <= 0) break
                continue
            }
            val op = unit and 0xff
            DexOpcodes.name(op)?.let(names::add)
            val width = DexOpcodes.WIDTH[op]
            if (width <= 0) break
            u += width
        }
        return names
    }

    fun opCodes(codeOff: Int): List<Int> {
        if (codeOff <= 0) return emptyList()
        val insns = codeItem(codeOff) ?: return emptyList()
        val start = insns.first
        val size = insns.second
        val codes = ArrayList<Int>()
        var u = 0
        while (u < size) {
            val unit = unitAt(start, u)
            if (unit == 0x0100 || unit == 0x0200 || unit == 0x0300) {
                u += payloadUnits(start, u, size, unit)
                if (u <= 0) break
                continue
            }
            val op = unit and 0xff
            codes.add(op)
            val width = DexOpcodes.WIDTH[op]
            if (width <= 0) break
            u += width
        }
        return codes
    }

    private fun decodeEvidence(codeOff: Int): MethodEvidence {
        val insns = codeItem(codeOff) ?: return MethodEvidence.EMPTY
        val start = insns.first
        val size = insns.second
        val strings = LinkedHashSet<String>()
        val invokes = ArrayList<Int>()
        val fields = ArrayList<FieldUse>()
        val branches = ArrayList<String>()
        var u = 0
        while (u < size) {
            val unit = unitAt(start, u)
            if (unit == 0x0100 || unit == 0x0200 || unit == 0x0300) {
                u += payloadUnits(start, u, size, unit)
                if (u <= 0) break
                continue
            }
            val op = unit and 0xff
            when {
                op in 0x52..0x58 || op in 0x59..0x5f -> {
                    if (u + 1 >= size) break
                    val fieldIdx = unitAt(start, u + 1)
                    if (fieldIdx in 0 until fieldCount) fields.add(FieldUse(fieldIdx, op <= 0x58))
                }
                op in 0x60..0x66 || op in 0x67..0x6d -> {
                    if (u + 1 >= size) break
                    val fieldIdx = unitAt(start, u + 1)
                    if (fieldIdx in 0 until fieldCount) fields.add(FieldUse(fieldIdx, op <= 0x66))
                }
                op in 0x6e..0x72 || op in 0x74..0x78 -> {
                    if (u + 1 >= size) break
                    val methodIdx = unitAt(start, u + 1)
                    if (methodIdx in 0 until methodCount) invokes.add(methodIdx)
                }
                op == 0x1a -> {
                    if (u + 1 >= size) break
                    val stringIdx = unitAt(start, u + 1)
                    if (stringIdx in 0 until stringCount) strings.add(string(stringIdx))
                }
                op == 0x1b -> {
                    if (u + 2 >= size) break
                    val raw = u32(start + (u + 1) * 2)
                    if (raw in 0..Int.MAX_VALUE.toLong()) {
                        val stringIdx = raw.toInt()
                        if (stringIdx in 0 until stringCount) strings.add(string(stringIdx))
                    }
                }
            }
            val branch = DexOpcodes.branchName(op)
            if (branch != null) branches.add(branch)
            val width = DexOpcodes.WIDTH[op]
            if (width <= 0) break
            u += width
        }
        return MethodEvidence(strings.toList(), invokes.toIntArray(), fields, branches)
    }

    /** 返回 (insnsStart, insnsSize)；无效 code item 返回 null。 */
    private fun codeItem(codeOff: Int): Pair<Int, Int>? {
        if (codeOff <= 0 || codeOff > limit - 16) return null
        val insnsSize = u32(codeOff + 12)
        if (insnsSize <= 0 || insnsSize > (limit - (codeOff + 16)).toLong() / 2L) return null
        if (insnsSize > Int.MAX_VALUE) return null
        return (codeOff + 16) to insnsSize.toInt()
    }

    private fun payloadUnits(start: Int, u: Int, size: Int, marker: Int): Int {
        return when (marker) {
            0x0100 -> {
                if (u + 1 >= size) Int.MIN_VALUE
                else 4 + unitAt(start, u + 1) * 2
            }
            0x0200 -> {
                if (u + 1 >= size) Int.MIN_VALUE
                else 2 + unitAt(start, u + 1) * 4
            }
            else -> {
                if (u + 3 >= size) {
                    Int.MIN_VALUE
                } else {
                    val width = unitAt(start, u + 1)
                    val count = u32(start + (u + 2) * 2)
                    if (width < 0 || count < 0 || count > Int.MAX_VALUE.toLong()) {
                        Int.MIN_VALUE
                    } else {
                        val units = (width.toLong() * count + 1L) / 2L
                        if (units < 0 || units > Int.MAX_VALUE.toLong()) Int.MIN_VALUE
                        else 4 + units.toInt()
                    }
                }
            }
        }
    }

    private fun decodeStringAt(offset: Int): String {
        if (offset < 0 || offset >= limit) throw DexFormatException("BAD_STRING_OFF")
        var p = offset
        var bytes = 0
        while (true) {
            if (p >= limit) throw DexFormatException("BAD_STRING_ULEB")
            val byte = data[p++].toInt() and 0xff
            if (byte and 0x80 == 0) break
            bytes++
            if (bytes > 4) throw DexFormatException("BAD_STRING_ULEB")
        }
        return Mutf8.decode(data, p, limit).value
    }

    private fun u16(offset: Int): Int {
        if (offset < 0 || offset + 2 > limit) throw DexFormatException("BAD_BOUNDS")
        return (data[offset].toInt() and 0xff) or ((data[offset + 1].toInt() and 0xff) shl 8)
    }

    private fun unitAt(start: Int, index: Int): Int = u16(start + index * 2)

    private fun u32(offset: Int): Long {
        if (offset < 0 || offset + 4 > limit) throw DexFormatException("BAD_BOUNDS")
        return (data[offset].toLong() and 0xffL) or
            ((data[offset + 1].toLong() and 0xffL) shl 8) or
            ((data[offset + 2].toLong() and 0xffL) shl 16) or
            ((data[offset + 3].toLong() and 0xffL) shl 24)
    }

    fun parseClassData(classDataOff: Int): ClassDataInfo {
        if (classDataOff <= 0 || classDataOff >= limit) throw DexFormatException("BAD_CLASS_DATA")
        val cursor = Cursor(classDataOff)
        val staticFields = cursor.uleb()
        val instanceFields = cursor.uleb()
        val directMethods = cursor.uleb()
        val virtualMethods = cursor.uleb()
        if (staticFields > 1_000_000 || instanceFields > 1_000_000 ||
            directMethods > 1_000_000 || virtualMethods > 1_000_000
        ) throw DexFormatException("BAD_CLASS_DATA_COUNTS")
        val fieldTotal = staticFields + instanceFields
        val methodTotal = directMethods + virtualMethods
        if (fieldTotal < 0 || methodTotal < 0 || fieldTotal > DEX_MAX_ITEMS.toInt() || methodTotal > DEX_MAX_ITEMS.toInt()) {
            throw DexFormatException("BAD_CLASS_DATA_COUNTS")
        }
        val fieldIdx = IntArray(fieldTotal)
        val fieldFlags = IntArray(fieldTotal)
        var fieldPos = 0
        fun readFields(count: Int) {
            var index = 0
            repeat(count) {
                index += cursor.uleb()
                val flags = cursor.uleb()
                if (index < 0 || index >= fieldCount) throw DexFormatException("BAD_FIELD_REF")
                fieldIdx[fieldPos] = index
                fieldFlags[fieldPos] = flags
                fieldPos++
            }
        }
        readFields(staticFields)
        readFields(instanceFields)
        val methodIdx = IntArray(methodTotal)
        val methodFlags = IntArray(methodTotal)
        val codeOff = IntArray(methodTotal)
        var methodPos = 0
        fun readMethods(count: Int) {
            var index = 0
            repeat(count) {
                index += cursor.uleb()
                val flags = cursor.uleb()
                val code = cursor.uleb()
                if (index < 0 || index >= methodCount) throw DexFormatException("BAD_METHOD_REF")
                methodIdx[methodPos] = index
                methodFlags[methodPos] = flags
                codeOff[methodPos] = code
                methodPos++
            }
        }
        readMethods(directMethods)
        readMethods(virtualMethods)
        return ClassDataInfo(fieldIdx, fieldFlags, methodIdx, methodFlags, codeOff)
    }

    private inner class Cursor(var pos: Int) {
        fun u8(): Int {
            if (pos < 0 || pos >= limit) throw DexFormatException("BAD_DEX")
            return data[pos++].toInt() and 0xff
        }

        fun uleb(): Int {
            var result = 0
            var shift = 0
            while (true) {
                val byte = u8()
                result = result or ((byte and 0x7f) shl shift)
                if (byte and 0x80 == 0) return result
                shift += 7
                if (shift > 28) throw DexFormatException("BAD_ULEB")
            }
        }
    }

    companion object {
        fun parse(data: ByteArray, dexId: Int): DexFile {
            if (data.size < DEX_HEADER_SIZE) throw DexFormatException("BAD_DEX")
            if (data[0] != 'd'.code.toByte() || data[1] != 'e'.code.toByte() ||
                data[2] != 'x'.code.toByte() || data[3] != '\n'.code.toByte() || data[7].toInt() != 0
            ) throw DexFormatException("BAD_MAGIC")
            var version = 0
            for (i in 4..6) {
                val digit = data[i].toInt() - '0'.code
                if (digit !in 0..9) throw DexFormatException("BAD_MAGIC")
                version = version * 10 + digit
            }
            if (version < 35 || version > 41) throw DexFormatException("UNSUPPORTED_DEX_VERSION_" + version)
            val reader = Reader(data)
            if (reader.u32(0x28) != DEX_ENDIAN_CONSTANT) throw DexFormatException("BAD_ENDIAN")
            val fileSize = reader.u32(0x20)
            if (fileSize < DEX_HEADER_SIZE || fileSize > data.size.toLong()) throw DexFormatException("BAD_FILE_SIZE")
            val limit = fileSize.toInt()
            val headerSize = reader.u32(0x24)
            if (headerSize < DEX_HEADER_SIZE || headerSize > fileSize) throw DexFormatException("BAD_HEADER_SIZE")
            reader.limit = limit

            val stringsSize = reader.u32(0x38)
            val stringsOff = reader.u32(0x3c)
            reader.checkRange(stringsOff, stringsSize, 4, "STRINGS")
            if (stringsSize > DEX_MAX_STRINGS) throw DexFormatException("TOO_MANY_STRINGS")
            val stringOffsets = IntArray(stringsSize.toInt()) { index ->
                val itemOff = reader.u32(stringsOff.toInt() + index * 4)
                if (itemOff < 0 || itemOff >= limit) throw DexFormatException("BAD_STRING_OFF")
                itemOff.toInt()
            }

            val typesSize = reader.u32(0x40)
            val typesOff = reader.u32(0x44)
            reader.checkRange(typesOff, typesSize, 4, "TYPES")
            if (typesSize > DEX_MAX_ITEMS) throw DexFormatException("TOO_MANY_TYPES")
            val typeStringIdx = IntArray(typesSize.toInt()) { index ->
                val stringIdx = reader.u32(typesOff.toInt() + index * 4)
                if (stringIdx < 0 || stringIdx >= stringsSize) throw DexFormatException("BAD_TYPE")
                stringIdx.toInt()
            }

            val protosSize = reader.u32(0x48)
            val protosOff = reader.u32(0x4c)
            reader.checkRange(protosOff, protosSize, 12, "PROTOS")
            if (protosSize > DEX_MAX_ITEMS) throw DexFormatException("TOO_MANY_PROTOS")
            val protoReturnTypeIdx = IntArray(protosSize.toInt())
            val protoParamsOff = IntArray(protosSize.toInt())
            val protoParamCount = IntArray(protosSize.toInt())
            for (index in 0 until protosSize.toInt()) {
                val itemOff = protosOff.toInt() + index * 12
                val shortyIdx = reader.u32(itemOff)
                if (shortyIdx < 0 || shortyIdx >= stringsSize) throw DexFormatException("BAD_PROTO_SHORTY")
                val returnIdx = reader.u32(itemOff + 4)
                if (returnIdx < 0 || returnIdx >= typesSize) throw DexFormatException("BAD_PROTO_RET")
                protoReturnTypeIdx[index] = returnIdx.toInt()
                val paramsOff = reader.u32(itemOff + 8)
                if (paramsOff == 0L) {
                    protoParamsOff[index] = 0
                    protoParamCount[index] = 0
                } else {
                    if (paramsOff < 0 || paramsOff > Int.MAX_VALUE) throw DexFormatException("BAD_PROTO_PARAM")
                    val p = paramsOff.toInt()
                    val count = reader.u32(p)
                    if (count < 0 || count > 65535L) throw DexFormatException("BAD_PROTO_PARAM")
                    reader.checkRange(p + 4L, count, 2, "PROTO_PARAM")
                    for (param in 0 until count.toInt()) {
                        val typeIdx = reader.u16(p + 4 + param * 2)
                        if (typeIdx >= typesSize) throw DexFormatException("BAD_PROTO_PARAM")
                    }
                    protoParamsOff[index] = p
                    protoParamCount[index] = count.toInt()
                }
            }

            val fieldsSize = reader.u32(0x50)
            val fieldsOff = reader.u32(0x54)
            reader.checkRange(fieldsOff, fieldsSize, 8, "FIELDS")
            if (fieldsSize > DEX_MAX_ITEMS) throw DexFormatException("TOO_MANY_FIELDS")
            val fieldClassIdx = IntArray(fieldsSize.toInt())
            val fieldTypeIdx = IntArray(fieldsSize.toInt())
            val fieldNameIdx = IntArray(fieldsSize.toInt())
            for (index in 0 until fieldsSize.toInt()) {
                val itemOff = fieldsOff.toInt() + index * 8
                val classIdx = reader.u16(itemOff)
                val typeIdx = reader.u16(itemOff + 2)
                val nameIdx = reader.u32(itemOff + 4)
                if (classIdx >= typesSize || typeIdx >= typesSize || nameIdx < 0 || nameIdx >= stringsSize) {
                    throw DexFormatException("BAD_FIELD")
                }
                fieldClassIdx[index] = classIdx
                fieldTypeIdx[index] = typeIdx
                fieldNameIdx[index] = nameIdx.toInt()
            }

            val methodsSize = reader.u32(0x58)
            val methodsOff = reader.u32(0x5c)
            reader.checkRange(methodsOff, methodsSize, 8, "METHODS")
            if (methodsSize > DEX_MAX_ITEMS) throw DexFormatException("TOO_MANY_METHODS")
            val methodClassIdx = IntArray(methodsSize.toInt())
            val methodProtoIdx = IntArray(methodsSize.toInt())
            val methodNameIdx = IntArray(methodsSize.toInt())
            for (index in 0 until methodsSize.toInt()) {
                val itemOff = methodsOff.toInt() + index * 8
                val classIdx = reader.u16(itemOff)
                val protoIdx = reader.u16(itemOff + 2)
                val nameIdx = reader.u32(itemOff + 4)
                if (classIdx >= typesSize || protoIdx >= protosSize || nameIdx < 0 || nameIdx >= stringsSize) {
                    throw DexFormatException("BAD_METHOD")
                }
                methodClassIdx[index] = classIdx
                methodProtoIdx[index] = protoIdx
                methodNameIdx[index] = nameIdx.toInt()
            }

            val classDefsSize = reader.u32(0x60)
            val classDefsOff = reader.u32(0x64)
            reader.checkRange(classDefsOff, classDefsSize, 32, "CLASS_DEFS")
            if (classDefsSize > DEX_MAX_CLASS_DEFS) throw DexFormatException("TOO_MANY_CLASS_DEFS")
            // 先构造 DexFile 的临时表解析对象，类定义的描述符需要类型表；先用独立辅助解码。
            fun decodeType(typeIdx: Int): String {
                val stringIdx = typeStringIdx[typeIdx]
                val offset = stringOffsets[stringIdx]
                var p = offset
                var bytes = 0
                while (true) {
                    if (p >= limit) throw DexFormatException("BAD_STRING_ULEB")
                    val byte = data[p++].toInt() and 0xff
                    if (byte and 0x80 == 0) break
                    bytes++
                    if (bytes > 4) throw DexFormatException("BAD_STRING_ULEB")
                }
                return Mutf8.decode(data, p, limit).value
            }
            val classDefs = ArrayList<DexClassDef>(classDefsSize.toInt())
            for (index in 0 until classDefsSize.toInt()) {
                val itemOff = classDefsOff.toInt() + index * 32
                val classIdx = reader.u32(itemOff)
                if (classIdx < 0 || classIdx >= typesSize) throw DexFormatException("BAD_CLASS_DEF")
                val accessFlags = reader.u32(itemOff + 4)
                val superIdx = reader.u32(itemOff + 8)
                if (superIdx != DEX_NO_INDEX && (superIdx < 0 || superIdx >= typesSize)) {
                    throw DexFormatException("BAD_SUPER")
                }
                val classDataOff = reader.u32(itemOff + 24)
                if (classDataOff > Int.MAX_VALUE) throw DexFormatException("BAD_CLASS_DATA_OFF")
                val def =
                    DexClassDef(
                        classIdx = classIdx.toInt(),
                        descriptor = decodeType(classIdx.toInt()),
                        accessFlags = accessFlags.toInt(),
                        superIdx = superIdx.toInt(),
                        classDataOff = classDataOff.toInt(),
                    )
                classDefs.add(def)
                if (classDataOff != 0L && classDataOff >= limit) throw DexFormatException("BAD_CLASS_DATA_OFF")
            }
            return DexFile(
                data = data,
                dexId = dexId,
                version = version,
                limit = limit,
                stringOffsets = stringOffsets,
                typeStringIdx = typeStringIdx,
                protoReturnTypeIdx = protoReturnTypeIdx,
                protoParamsOff = protoParamsOff,
                protoParamCount = protoParamCount,
                fieldClassIdx = fieldClassIdx,
                fieldTypeIdx = fieldTypeIdx,
                fieldNameIdx = fieldNameIdx,
                methodClassIdx = methodClassIdx,
                methodProtoIdx = methodProtoIdx,
                methodNameIdx = methodNameIdx,
                classDefs = classDefs,
            ).also { dex ->
                for (def in classDefs) def.bindDex(dex)
            }
        }
    }

    private class Reader(val data: ByteArray) {
        var limit: Int = data.size

        fun checkRange(offset: Long, count: Long, unit: Long, label: String) {
            if (offset < 0 || count < 0 || unit <= 0) throw DexFormatException("BAD_" + label)
            val size = count * unit
            if (size < 0 || offset > limit.toLong() || size > limit.toLong() - offset) {
                throw DexFormatException("BAD_" + label)
            }
        }

        fun u16(offset: Int): Int {
            if (offset < 0 || offset + 2 > limit) throw DexFormatException("BAD_BOUNDS")
            return (data[offset].toInt() and 0xff) or ((data[offset + 1].toInt() and 0xff) shl 8)
        }

        fun u32(offset: Int): Long {
            if (offset < 0 || offset + 4 > limit) throw DexFormatException("BAD_BOUNDS")
            return (data[offset].toLong() and 0xffL) or
                ((data[offset + 1].toLong() and 0xffL) shl 8) or
                ((data[offset + 2].toLong() and 0xffL) shl 16) or
                ((data[offset + 3].toLong() and 0xffL) shl 24)
        }
    }
}
