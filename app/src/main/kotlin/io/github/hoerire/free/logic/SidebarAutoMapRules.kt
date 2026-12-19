package io.github.hoerire.free.logic

import java.nio.charset.StandardCharsets
import io.github.hoerire.free.logic.SidebarAutoMapDex.AutoMapException

/** 一次字段访问：读或写、是否静态，以及字段的所属类、名称与类型。 */
internal class SidebarDexFieldAccess(
    val read: Boolean,
    val isStatic: Boolean,
    val owner: String,
    val name: String,
    val type: String,
)

/** 方法体证据；四类证据都为空时 [isEmpty] 为 true。 */
internal class SidebarDexBody(
    val fields: List<SidebarDexFieldAccess> = emptyList(),
    val calls: List<SidebarDexMethodRef> = emptyList(),
    val news: List<String> = emptyList(),
    val constStrings: List<String> = emptyList(),
) {
    val isEmpty: Boolean
        get() = fields.isEmpty() && calls.isEmpty() && news.isEmpty() && constStrings.isEmpty()
}

/**
 * 侧边栏 APK 的 dex 解码：code item 解码。
 *
 * 从方法体里解出规则需要的四类证据：字段访问、方法调用、new-instance 的类型与字符串常量。
 * 解码在操作码宽度非正或 payload 越界处停止，返回已解出的部分，单个畸形方法体不结束整个解析。
 * 指令宽度表经 [SidebarAutoMapDexFormat] 传入；本实现与「更多」面板的指令解码相互独立，
 * 只把 new-instance（0x22）记作实例化证据，共用解码会让两处提取到的证据不一致。
 */
internal object SidebarAutoMapCode {
    /** 解码一个方法的 code item；没有 code item 或偏移越界时返回空证据。 */
    fun decodeBody(cls: SidebarDexClass, method: SidebarDexMethodInfo, format: SidebarAutoMapDexFormat): SidebarDexBody {
        val codeOff = method.codeOff
        if (codeOff <= 0 || codeOff > 0x7fffffffL) return SidebarDexBody()
        val off = codeOff.toInt()
        val dex = cls.dex
        val dataSize = dex.data.size
        if (off + 16 > dataSize) return SidebarDexBody()
        val insnsSize = dex.u32(off + 12)
        if (insnsSize <= 0) return SidebarDexBody()
        val insnsOff = off + 16
        if (insnsSize > (dataSize - insnsOff).toLong() / 2L) return SidebarDexBody()
        val size = insnsSize.toInt()
        val fields = ArrayList<SidebarDexFieldAccess>()
        val calls = ArrayList<SidebarDexMethodRef>()
        val news = ArrayList<String>()
        val constStrings = ArrayList<String>()
        var u = 0
        while (u < size) {
            val unit = dex.u16(insnsOff + u * 2)
            // switch / fill-array-data 的 payload 不是可执行指令，按 payload 结构跳过；
            // 当作操作码读取会把 payload 里的数据误解成字段访问或方法调用。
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
                            SidebarDexFieldAccess(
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
                            SidebarDexFieldAccess(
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
            val width = format.insnWidth[op]
            if (width <= 0) break
            u += width
        }
        return SidebarDexBody(fields, calls, news, constStrings)
    }
}

/**
 * dex 格式常量与查表函数，由调用方提供。
 *
 * 指令宽度表、描述符与集合类型表和「更多」面板的解析共用一份，存放在 apps/ 一侧；下层不依赖上层，
 * 因此经构造参数传入，不复制常量。EntryBean 的 Parcel 字段语义表同样存放在 apps/ 一侧，以查表函数传入。
 */
internal class SidebarAutoMapDexFormat(
    /** 每条 Dalvik 指令占用的 16-bit code unit 数，下标为操作码；只读。 */
    val insnWidth: IntArray,
    /** java.lang.String 的描述符。 */
    val stringDescriptor: String,
    /** java.lang.Object 的描述符。 */
    val objectDescriptor: String,
    /** android.content.Context 的描述符。 */
    val contextDescriptor: String,
    /** 已知集合类型的描述符。 */
    val collectionTypes: Set<String>,
    /** 按 writeToParcel 读取到的字段类型序列查出 EntryBean 的语义名序列；没有已知形态时返回 null。 */
    val parcelSemanticsFor: (List<String>) -> List<String>?,
)

/**
 * 侧边栏 APK 的 dex 解码：dex 模型与表解码。
 *
 * 只按 dex 格式读出字符串、类型、原型、字段、方法与类定义；偏移或数量越界一律以
 * [AutoMapException] 的原因码结束，由调用方决定降级与日志。
 * 类数据（字段与方法表）延迟到首次访问时解码，规则未触及的类不产生解码开销。
 *
 * 本实现与「更多」面板的解码器（[PanelAutoMapDex]）是两份独立的实现，不合并、不互相复用：
 * 共用一份时，一侧调整越界判定或表读取会同时改变两处定位到的宿主成员，挂钩随之指向错误的成员。
 */
internal object SidebarAutoMapDex {
    /**
     * dex 解析失败时携带原因码的异常。
     *
     * 类名会进入失败原因码：类表为空时调用方以 simpleName 作为原因码
     * （形如 SIDEBAR_AUTOMAP_PARSE_FAILED_AutoMapException），因此类名保持为 AutoMapException，不随所在文件命名。
     * 本包内已有「更多」面板解码器的同名顶层类，两个解码器不共用异常类型，
     * 否则一侧的越界判定会经同一条 catch 分支改变另一侧的失败原因码；
     * 所以本实现的异常嵌套在解码器内；嵌套类的 simpleName 与顶层类相同，原因码不变。
     */
    class AutoMapException(val reason: String) : Exception(reason)

    /** 解析 dex 头与各表并建立类定义；任一表越界即以原因码结束整个 dex 的解析。 */
    fun parse(data: ByteArray): SidebarDex {
        if (data.size < 112) throw AutoMapException("BAD_DEX")
        if (data[0] != 'd'.code.toByte() || data[1] != 'e'.code.toByte() ||
            data[2] != 'x'.code.toByte() || data[3] != '\n'.code.toByte()
        ) throw AutoMapException("BAD_MAGIC")
        return Bytes(data).readTables()
    }

    /** dex 头与各表的只读访问：偏移与长度越界一律以 BAD_BOUNDS 或 BAD_<表名> 结束。 */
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

        /** 读出各表并建立类定义；任一表越界即以原因码结束整个 dex 的解析。 */
        fun readTables(): SidebarDex {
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
            val classDefs = ArrayList<SidebarDexClass>(classDefsSize.toInt())
            // classDefs 反向引用 SidebarDex，因此先建 SidebarDex，再逐项填充类定义列表。
            val dex = SidebarDex(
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
                classDefs.add(SidebarDexClass(types[classIndex], superName, dex, classDataOff))
            }
            return dex
        }
    }

    /** 解码类的字段与方法表；下标差值、访问标志与 code 偏移按 LEB128 读取，越界即以原因码结束。 */
    fun parseClassData(dex: SidebarDex, classDataOff: Int): SidebarDexClassData {
        if (classDataOff < 0 || classDataOff >= dex.data.size) throw AutoMapException("BAD_CLASS_DATA")
        val cursor = SidebarDexCursor(dex.data, classDataOff, dex.data.size)
        val staticFields = cursor.uleb()
        val instanceFields = cursor.uleb()
        val directMethods = cursor.uleb()
        val virtualMethods = cursor.uleb()
        if (staticFields > 1_000_000 || instanceFields > 1_000_000 ||
            directMethods > 1_000_000 || virtualMethods > 1_000_000
        ) throw AutoMapException("BAD_CLASS_DATA_COUNTS")
        val fields = ArrayList<SidebarDexFieldInfo>(staticFields + instanceFields)
        fun readFields(count: Int, isStatic: Boolean) {
            var index = 0
            repeat(count) {
                index += cursor.uleb()
                cursor.uleb() // 访问标志：规则不读取，但必须消费以推进游标。
                val ref = dex.field(index) ?: throw AutoMapException("BAD_FIELD_REF")
                fields.add(SidebarDexFieldInfo(ref.name, ref.type, isStatic))
            }
        }
        readFields(staticFields, true)
        readFields(instanceFields, false)
        val methods = ArrayList<SidebarDexMethodInfo>(directMethods + virtualMethods)
        fun readMethods(count: Int) {
            var index = 0
            repeat(count) {
                index += cursor.uleb()
                val flags = cursor.uleb()
                val codeOff = cursor.uleb().toLong() and 0xffffffffL
                val ref = dex.method(index) ?: throw AutoMapException("BAD_METHOD_REF")
                methods.add(
                    SidebarDexMethodInfo(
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
        return SidebarDexClassData(fields, methods)
    }
}

/** dex 类数据段的游标：按 LEB128 读取无符号整数，越界以 BAD_DEX / BAD_ULEB 结束。 */
internal class SidebarDexCursor(val data: ByteArray, var pos: Int, val limit: Int) {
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
internal class SidebarDex(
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
    val classDefs: List<SidebarDexClass>,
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

    fun field(index: Int): SidebarDexFieldRef? {
        if (index < 0 || index >= fieldClassIdx.size) return null
        val owner = type(fieldClassIdx[index]) ?: return null
        val fieldType = type(fieldTypeIdx[index]) ?: return null
        val name = string(fieldNameIdx[index]) ?: return null
        return SidebarDexFieldRef(owner, fieldType, name)
    }

    fun method(index: Int): SidebarDexMethodRef? {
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
        return SidebarDexMethodRef(owner, name, params, ret)
    }
}

/** 字段引用的所属类、类型与名称。 */
internal class SidebarDexFieldRef(val owner: String, val type: String, val name: String)

internal class SidebarDexMethodRef(
    val owner: String,
    val name: String,
    val params: List<String>,
    val ret: String,
)

internal class SidebarDexFieldInfo(
    val name: String,
    val type: String,
    val isStatic: Boolean,
)

internal class SidebarDexMethodInfo(
    val name: String,
    val params: List<String>,
    val ret: String,
    val isStatic: Boolean,
    val flags: Int,
    val codeOff: Long,
) {
    val isAbstract: Boolean get() = (flags and 0x400) != 0
}

internal class SidebarDexClassData(val fields: List<SidebarDexFieldInfo>, val methods: List<SidebarDexMethodInfo>)

/** 类定义；字段与方法表在首次访问 [data] 时解码，之后复用同一份结果。 */
internal class SidebarDexClass(
    val name: String,
    val superName: String?,
    val dex: SidebarDex,
    private val classDataOff: Long,
) {
    private var loaded = false
    private var classData: SidebarDexClassData? = null

    fun data(): SidebarDexClassData? {
        if (!loaded) {
            loaded = true
            classData =
                if (classDataOff > 0 && classDataOff <= Int.MAX_VALUE.toLong()) {
                    SidebarAutoMapDex.parseClassData(dex, classDataOff.toInt())
                } else {
                    SidebarDexClassData(emptyList(), emptyList())
                }
        }
        return classData
    }
}

/**
 * 侧边栏 APK 的结构推断：按结构证据从类图里定位侧边栏宿主的类与成员，不依赖混淆后的类名。
 *
 * 每组定位都要求命中唯一，命中多个或零个时返回 null，由调用方按能力缺失降级：
 * 取第一个命中会把反射调用指向错误的宿主成员。
 * 方法体只在需要字节码证据的定位里解码，解码失败按该候选不匹配处理，不结束整个解析。
 */
internal object SidebarAutoMapStructure {
    /** 只在侧边栏入口解析里使用的描述符。 */
    private const val DESC_PARCEL = "Landroid/os/Parcel;"
    private const val DESC_INTENT = "Landroid/content/Intent;"

    /** 集合类型：已知集合描述符，或 java.util / java.util.concurrent / android.util 下按后缀识别的集合。 */
    fun isCollectionType(type: String, format: SidebarAutoMapDexFormat): Boolean {
        if (type in format.collectionTypes) return true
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

    /** 按类名后缀取类图里的第一个类；没有时返回 null。 */
    fun findSuffix(classes: Map<String, SidebarDexClass>, suffix: String): SidebarDexClass? =
        classes.values.firstOrNull { it.name.endsWith(suffix) }

    /** 构造方法与类初始化方法的名字；按行为定位成员时一律排除这两类方法。 */
    fun isCtor(name: String): Boolean = name == "<init>" || name == "<clinit>"

    /** 沿父类链判断候选类是否继承自指定祖先；继承链最多向上走 64 层，环状类定义不会导致死循环。 */
    fun isSubclass(candidate: SidebarDexClass, ancestor: String, classes: Map<String, SidebarDexClass>): Boolean {
        var current = candidate.superName
        var guard = 0
        while (current != null && guard++ < 64) {
            if (current == ancestor) return true
            current = classes[current]?.superName
        }
        return false
    }

    fun resolve(classes: LinkedHashMap<String, SidebarDexClass>, format: SidebarAutoMapDexFormat): SidebarStructure? {
        val helperPair = findHelperAndDataProxy(classes, format) ?: return null
        val helper = helperPair.first
        val dataProxy = helperPair.second
        val entry = findEntryStructure(classes, format)
        val toolPair = findToolHelperAndAbsTool(classes, format)
        val shortcutPair = findShortcutHelperAndShortcut(classes, format)
        val appPlatform = findAppPlatform(classes, format)
        val appContext = findAppContextField(classes, helper, format)
        val proxySubs =
            classes.values.filter { c -> c.name != dataProxy.name && isSubclass(c, dataProxy.name, classes) }
        val entryName = entry?.bean?.name
        val toolProxy =
            entryName?.let { name ->
                proxyMatching(proxySubs) { m ->
                    m.params == listOf(format.stringDescriptor) && m.ret == name
                }
            }
        val launcherProxy =
            entryName?.let { name ->
                proxyMatching(proxySubs) { m ->
                    // 17：查询/创建带 (String, String, int userId)；ColorOS 15：第三参为 boolean isCloned。
                    m.params.size == 3 &&
                        m.params.count { it == format.stringDescriptor } == 2 &&
                        (m.params.count { it == "I" } == 1 || m.params.count { it == "Z" } == 1) &&
                        m.ret == name
                }
            }
        val shortcutProxy =
            entryName?.let { name ->
                proxyMatching(proxySubs) { m ->
                    m.params == listOf(format.stringDescriptor, "Z") && m.ret == name
                }
            }
        return SidebarStructure(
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

    private fun proxyMatching(subclasses: List<SidebarDexClass>, predicate: (SidebarDexMethodInfo) -> Boolean): SidebarDexClass? =
        subclasses.filter { c ->
            val data = runCatching { c.data() }.getOrNull() ?: return@filter false
            data.methods.any { m ->
                !m.isStatic && !m.isAbstract && !isCtor(m.name) && m.codeOff > 0 && predicate(m)
            }
        }.singleOrNull()

    /** 助手类根：静态自身单例 + 实例集合字段 + init(Context)，且引用多个共享同一集合型父类的 Proxy 子类。 */
    fun findHelperAndDataProxy(classes: LinkedHashMap<String, SidebarDexClass>, format: SidebarAutoMapDexFormat): Pair<SidebarDexClass, SidebarDexClass>? {
        val resolved = ArrayList<Pair<SidebarDexClass, SidebarDexClass>>()
        for (candidate in classes.values) {
            val data = runCatching { candidate.data() }.getOrNull() ?: continue
            if (data.fields.none { it.isStatic && it.type == candidate.name }) continue
            if (data.fields.none { !it.isStatic && isCollectionType(it.type, format) }) continue
            if (data.methods.none { m ->
                    !m.isStatic && !m.isAbstract && !isCtor(m.name) && m.params.size == 1 &&
                        m.params[0] == format.contextDescriptor && m.ret == "V"
                }
            ) continue
            val refs = HashSet<String>()
            for (m in data.methods) {
                if (m.codeOff <= 0 || m.isAbstract) continue
                val body = runCatching { SidebarAutoMapCode.decodeBody(candidate, m, format) }.getOrNull() ?: continue
                body.fields.forEach { f -> refs.add(f.owner) }
                body.calls.forEach { call -> refs.add(call.owner) }
                body.news.forEach { type -> refs.add(type) }
            }
            val groups = HashMap<String, LinkedHashSet<String>>()
            for (ref in refs) {
                val rc = classes[ref] ?: continue
                val superName = rc.superName ?: continue
                if (superName == format.objectDescriptor || !classes.containsKey(superName)) continue
                groups.getOrPut(superName) { LinkedHashSet() }.add(ref)
            }
            val proxySupers =
                groups.filter { (superName, members) ->
                    members.size >= 2 &&
                        runCatching {
                            classes[superName]?.data()?.fields?.any { !it.isStatic && isCollectionType(it.type, format) } == true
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
    fun findEntryStructure(classes: LinkedHashMap<String, SidebarDexClass>, format: SidebarAutoMapDexFormat): SidebarEntryStructure? {
        val found = ArrayList<SidebarEntryStructure>()
        for (candidate in classes.values) {
            val data = runCatching { candidate.data() }.getOrNull() ?: continue
            val hierarchy = HashSet<String>()
            var cur: SidebarDexClass? = candidate
            var guard = 0
            while (cur != null && guard++ < 64) {
                hierarchy.add(cur.name)
                cur = cur.superName?.let { classes[it] }
            }
            for (m in data.methods) {
                if (m.isStatic || m.isAbstract || isCtor(m.name)) continue
                if (m.params != listOf(DESC_PARCEL, "I") || m.ret != "V" || m.codeOff <= 0) continue
                val reads =
                    runCatching { SidebarAutoMapCode.decodeBody(candidate, m, format) }.getOrNull()?.fields?.filter { access ->
                        access.read && !access.isStatic && access.owner in hierarchy
                    } ?: continue
                val semantics = format.parcelSemanticsFor(reads.map { access -> access.type })
                if (semantics != null) {
                    val item = candidate.superName?.let { classes[it] }
                    found.add(SidebarEntryStructure(candidate, item, reads, semantics))
                }
            }
        }
        return found.distinctBy { it.bean.name }.singleOrNull()
    }

    /** 工具助手 + 工具基类：静态单例助手返回的 (String)→X，X 是多个工具类的公共父类且存在高频被覆盖的无参 void 方法。 */
    fun findToolHelperAndAbsTool(classes: LinkedHashMap<String, SidebarDexClass>, format: SidebarAutoMapDexFormat): Pair<SidebarDexClass, SidebarDexClass>? {
        val children = HashMap<String, MutableList<SidebarDexClass>>()
        for (c in classes.values) {
            val superName = c.superName ?: continue
            children.getOrPut(superName) { ArrayList() }.add(c)
        }
        val descendantCache = HashMap<String, List<SidebarDexClass>>()
        fun descendants(name: String): List<SidebarDexClass> =
            descendantCache.getOrPut(name) {
                val out = ArrayList<SidebarDexClass>()
                val seen = HashSet<String>()
                val queue = java.util.ArrayDeque<SidebarDexClass>()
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
        val found = ArrayList<Pair<SidebarDexClass, SidebarDexClass>>()
        for (candidate in classes.values) {
            val data = runCatching { candidate.data() }.getOrNull() ?: continue
            if (data.fields.none { it.isStatic && it.type == candidate.name }) continue
            for (m in data.methods) {
                if (m.isStatic || m.isAbstract || isCtor(m.name)) continue
                if (m.params != listOf(format.stringDescriptor) || !m.ret.startsWith("L") || !m.ret.endsWith(";")) continue
                val abs = classes[m.ret] ?: continue
                val absData = runCatching { abs.data() }.getOrNull() ?: continue
                if (absData.fields.none { !it.isStatic && it.type == format.contextDescriptor }) continue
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
    fun findShortcutHelperAndShortcut(classes: LinkedHashMap<String, SidebarDexClass>, format: SidebarAutoMapDexFormat): Pair<SidebarDexClass, SidebarDexClass>? {
        val found = ArrayList<Pair<SidebarDexClass, SidebarDexClass>>()
        for (candidate in classes.values) {
            val data = runCatching { candidate.data() }.getOrNull() ?: continue
            if (data.fields.none { it.isStatic && it.type == candidate.name }) continue
            for (m in data.methods) {
                if (m.isStatic || m.isAbstract || isCtor(m.name)) continue
                if (m.params != listOf(format.stringDescriptor) || !m.ret.startsWith("L")) continue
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
    fun findAppPlatform(classes: LinkedHashMap<String, SidebarDexClass>, format: SidebarAutoMapDexFormat): Pair<String, String>? {
        val found = ArrayList<Pair<String, String>>()
        for (candidate in classes.values) {
            val data = runCatching { candidate.data() }.getOrNull() ?: continue
            for (m in data.methods) {
                if (!m.isStatic || m.isAbstract || isCtor(m.name) || m.codeOff <= 0) continue
                if (m.params != listOf(DESC_INTENT) || m.ret != "V") continue
                val body = runCatching { SidebarAutoMapCode.decodeBody(candidate, m, format) }.getOrNull() ?: continue
                if (body.calls.any { call -> call.owner != candidate.name && call.params.contains(DESC_INTENT) }) {
                    found.add(candidate.name to m.name)
                }
            }
        }
        return found.distinct().singleOrNull()
    }

    /** 助手类方法体引用的静态 Context 字段（唯一 owner+field）。 */
    private fun findAppContextField(
        classes: LinkedHashMap<String, SidebarDexClass>,
        helper: SidebarDexClass,
        format: SidebarAutoMapDexFormat,
    ): Pair<String, String>? {
        val data = runCatching { helper.data() }.getOrNull() ?: return null
        val refs = LinkedHashSet<String>()
        for (m in data.methods) {
            if (m.codeOff <= 0 || m.isAbstract) continue
            val body = runCatching { SidebarAutoMapCode.decodeBody(helper, m, format) }.getOrNull() ?: continue
            for (f in body.fields) {
                if (f.isStatic && f.type == format.contextDescriptor) refs.add(f.owner + "\u0000" + f.name)
            }
        }
        if (refs.size != 1) return null
        val parts = refs.first().split("\u0000", limit = 2)
        if (parts.size != 2) return null
        if (!classes.containsKey(parts[0])) return null
        return parts[0] to parts[1]
    }
}

internal class SidebarEntryStructure(
    val bean: SidebarDexClass,
    val item: SidebarDexClass?,
    val reads: List<SidebarDexFieldAccess>,
    val semantics: List<String>,
)

internal class SidebarStructure(
    val helper: SidebarDexClass,
    val dataProxy: SidebarDexClass,
    val entry: SidebarEntryStructure?,
    val launcherProxy: SidebarDexClass?,
    val toolProxy: SidebarDexClass?,
    val shortcutProxy: SidebarDexClass?,
    val toolHelper: SidebarDexClass?,
    val absTool: SidebarDexClass?,
    val shortcutHelper: SidebarDexClass?,
    val shortcut: SidebarDexClass?,
    val appPlatformClass: String?,
    val appPlatformLaunch: String?,
    val appContextClass: String?,
    val appContextField: String?,
)
