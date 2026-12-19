package io.github.hoerire.free.logic

import java.nio.charset.StandardCharsets

/**
 * 更多面板的侧边栏 dex 解析：dex 模型与表解码。
 *
 * 只按 dex 格式读出字符串、类型、原型、字段、方法与类定义；偏移或数量越界一律以
 * [AutoMapException] 的原因码结束，由调用方决定降级与日志。类数据（字段与方法表）
 * 延迟到首次访问时解码，规则未触及的类不产生解码开销。
 */

/** 解析失败的原因码；调用方据此拼出 PANEL_AUTOMAP_PARSE_FAILED_ 日志。 */
/**
 * dex 解析失败时携带原因码的异常。
 *
 * 类名会进入失败原因码：调用方以 simpleName 作为日志后缀（形如 PANEL_AUTOMAP_PARSE_FAILED_AutoMapException），
 * 因此类名保持为 AutoMapException，不随所在文件命名。
 */
internal class AutoMapException(val reason: String) : Exception(reason)

/**
 * dex 格式常量由调用方提供。
 *
 * 指令宽度表与描述符常量和侧边栏入口解析共用一份，存放在 apps/ 一侧；下层不依赖上层，
 * 因此经构造参数传入，不复制常量。
 */
internal class PanelAutoMapDexFormat(
    /** 每条 Dalvik 指令占用的 16-bit code unit 数，下标为操作码；只读。 */
    val insnWidth: IntArray,
    /** java.lang.String 的描述符。 */
    val stringDescriptor: String,
    /** java.lang.Object 的描述符。 */
    val objectDescriptor: String,
    /** 已知集合类型的描述符。 */
    val collectionTypes: Set<String>,
)

/** dex 类数据段的游标：按 LEB128 读取无符号整数，越界以 BAD_DEX / BAD_ULEB 结束。 */
internal class PanelDexCursor(val data: ByteArray, var pos: Int, val limit: Int) {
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

/** 一个 dex 文件的字符串、类型、原型、字段与方法表；按下标解析出字段与方法引用。 */
internal class PanelDex(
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

    fun field(index: Int): PanelDexFieldRef? {
        if (index < 0 || index >= fieldClassIdx.size) return null
        val owner = type(fieldClassIdx[index]) ?: return null
        val fieldType = type(fieldTypeIdx[index]) ?: return null
        val name = string(fieldNameIdx[index]) ?: return null
        return PanelDexFieldRef(owner, fieldType, name)
    }

    fun method(index: Int): PanelDexMethodRef? {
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
        return PanelDexMethodRef(owner, name, params, ret)
    }
}

internal class PanelDexFieldRef(val owner: String, val type: String, val name: String)

internal class PanelDexMethodRef(
    val owner: String,
    val name: String,
    val params: List<String>,
    val ret: String,
)

internal class PanelDexFieldInfo(val name: String, val type: String, val isStatic: Boolean)

internal class PanelDexMethodInfo(
    val name: String,
    val params: List<String>,
    val ret: String,
    val isStatic: Boolean,
    val flags: Int,
    val codeOff: Long,
) {
    val isAbstract: Boolean get() = (flags and 0x400) != 0
}

internal class PanelDexClassData(val fields: List<PanelDexFieldInfo>, val methods: List<PanelDexMethodInfo>)

/** 类定义；字段与方法表在首次访问 [data] 时解码。 */
internal class PanelDexClass(
    val name: String,
    val superName: String?,
    val dex: PanelDex,
    private val classDataOff: Long,
) {
    private var loaded = false
    private var classData: PanelDexClassData? = null

    fun data(): PanelDexClassData? {
        if (!loaded) {
            loaded = true
            classData =
                if (classDataOff > 0 && classDataOff <= Int.MAX_VALUE.toLong()) {
                    PanelAutoMapDex.parseClassData(dex, classDataOff.toInt())
                } else {
                    PanelDexClassData(emptyList(), emptyList())
                }
        }
        return classData
    }
}

internal object PanelAutoMapDex {
    fun parse(data: ByteArray): List<PanelDexClass> {
        if (data.size < 112) throw AutoMapException("BAD_DEX")
        if (data[0] != 'd'.code.toByte() || data[1] != 'e'.code.toByte() ||
            data[2] != 'x'.code.toByte() || data[3] != '\n'.code.toByte()
        ) throw AutoMapException("BAD_MAGIC")
        return Bytes(data).readTables()
    }

    /** dex 头与各表的只读访问；偏移与长度越界一律以 BAD_BOUNDS 或 BAD_<表名> 结束。 */
    private class Bytes(val data: ByteArray) {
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
    }

    /** 读出各表并建立类定义列表；任一表越界即结束整个 dex 的解析。 */
    private fun Bytes.readTables(): List<PanelDexClass> {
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
        val dex = PanelDex(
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
        val out = ArrayList<PanelDexClass>(classDefsSize.toInt())
        for (index in 0 until classDefsSize.toInt()) {
            val itemOff = classDefsOff.toInt() + index * 32
            val classIndex = u32(itemOff).toInt()
            if (classIndex < 0 || classIndex >= types.size) throw AutoMapException("BAD_CLASS_DEF")
            val superIndex = u32(itemOff + 8)
            val superName =
                if (superIndex == 0xffffffffL) null
                else types.getOrNull(superIndex.toInt()) ?: throw AutoMapException("BAD_SUPER")
            val classDataOff = u32(itemOff + 24)
            out.add(PanelDexClass(types[classIndex], superName, dex, classDataOff))
        }
        return out
    }

    fun parseClassData(dex: PanelDex, classDataOff: Int): PanelDexClassData {
        if (classDataOff < 0 || classDataOff >= dex.data.size) throw AutoMapException("BAD_CLASS_DATA")
        val cursor = PanelDexCursor(dex.data, classDataOff, dex.data.size)
        val staticFields = cursor.uleb()
        val instanceFields = cursor.uleb()
        val directMethods = cursor.uleb()
        val virtualMethods = cursor.uleb()
        if (staticFields > 1_000_000 || instanceFields > 1_000_000 ||
            directMethods > 1_000_000 || virtualMethods > 1_000_000
        ) throw AutoMapException("BAD_CLASS_DATA_COUNTS")
        val fields = ArrayList<PanelDexFieldInfo>(staticFields + instanceFields)
        fun readFields(count: Int, isStatic: Boolean) {
            var index = 0
            repeat(count) {
                index += cursor.uleb()
                cursor.uleb() // 访问标志：当前不使用，但必须消费以推进游标。
                val ref = dex.field(index) ?: throw AutoMapException("BAD_FIELD_REF")
                fields.add(PanelDexFieldInfo(ref.name, ref.type, isStatic))
            }
        }
        readFields(staticFields, true)
        readFields(instanceFields, false)
        val methods = ArrayList<PanelDexMethodInfo>(directMethods + virtualMethods)
        fun readMethods(count: Int) {
            var index = 0
            repeat(count) {
                index += cursor.uleb()
                val flags = cursor.uleb()
                val codeOff = cursor.uleb().toLong() and 0xffffffffL
                val ref = dex.method(index) ?: throw AutoMapException("BAD_METHOD_REF")
                methods.add(
                    PanelDexMethodInfo(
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
        return PanelDexClassData(fields, methods)
    }
}
