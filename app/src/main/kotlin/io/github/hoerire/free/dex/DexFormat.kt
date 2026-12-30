package io.github.hoerire.free.dex

import java.io.ByteArrayOutputStream
import java.io.IOException

/**
 * 单个 APK/ZIP 最多读取的 dex 数量。
 *
 * 本机 ColorOS 系统 APK 实测最大为 OplusCamera 的 36 个 dex（classes*.dex，共约 89MB），
 * 这里留出余量；超过上限的异常包明确失败，避免静默漏读后面的 dex。
 */
internal const val DEX_MAX_FILES = 64

/**
 * 单个 APK/ZIP 允许读入的 dex 总字节数上限，防止异常包占用过多内存。
 *
 * 本机系统 APK 实测最大为 Browser 的 21 个 dex、合计 150,060,148 B，
 * 256MB 上限覆盖该规模并留出约 100MB 余量。
 */
internal const val DEX_MAX_BYTES = 256L * 1024 * 1024

internal const val DEX_HEADER_SIZE = 0x70
internal const val DEX_ENDIAN_CONSTANT = 0x12345678L
internal const val DEX_NO_INDEX = 0xffffffffL
internal const val DEX_MAX_STRINGS = 2_000_000L
internal const val DEX_MAX_ITEMS = 2_000_000L
internal const val DEX_MAX_CLASS_DEFS = 1_000_000L

/** dex 解析失败；按原因码上报，由调用方对单个 dex 降级跳过。 */
internal class DexFormatException(val reason: String) : IOException(reason)

/** dex 描述符与 Java 类型名互转。 */
internal object DexDescriptors {
    private val PRIMITIVE_NAMES =
        mapOf(
            'V' to "void",
            'Z' to "boolean",
            'B' to "byte",
            'S' to "short",
            'C' to "char",
            'I' to "int",
            'J' to "long",
            'F' to "float",
            'D' to "double",
        )

    private val PRIMITIVE_DESCRIPTORS = PRIMITIVE_NAMES.entries.associate { (key, value) -> value to key.toString() }

    fun typeName(descriptor: String): String {
        if (descriptor.isEmpty()) throw IllegalArgumentException("empty type descriptor")
        if (descriptor[0] == '[') return typeName(descriptor.substring(1)) + "[]"
        if (descriptor.length == 1) {
            return PRIMITIVE_NAMES[descriptor[0]]
                ?: throw IllegalArgumentException("bad primitive descriptor: " + descriptor)
        }
        require(descriptor[0] == 'L' && descriptor[descriptor.length - 1] == ';') {
            "bad type descriptor: " + descriptor
        }
        return descriptor.substring(1, descriptor.length - 1).replace('/', '.')
    }

    fun descriptor(typeName: String): String {
        if (typeName.isEmpty()) throw IllegalArgumentException("empty type name")
        PRIMITIVE_DESCRIPTORS[typeName]?.let { return it }
        if (typeName.endsWith("[]")) return "[" + descriptor(typeName.substring(0, typeName.length - 2))
        if (typeName[0] == '[' || (typeName[0] == 'L' && typeName[typeName.length - 1] == ';')) {
            return typeName
        }
        return "L" + typeName.replace('.', '/') + ";"
    }

    /** 查询条件既接受 Java 类型名也接受描述符，统一规整为描述符后比较。 */
    fun normalizeTypeDescriptor(value: String): String {
        if (value.length == 1 && value[0] in PRIMITIVE_NAMES) return value
        if (value.startsWith("[")) return value
        if (value.startsWith("L") && value.endsWith(";")) return value
        return descriptor(value)
    }

    fun classDescriptor(nameOrDescriptor: String): String {
        if (nameOrDescriptor.startsWith("L") && nameOrDescriptor.endsWith(";")) return nameOrDescriptor
        return "L" + nameOrDescriptor.replace('.', '/') + ";"
    }

    fun methodDescriptor(
        ownerDescriptor: String,
        name: String,
        paramDescriptors: List<String>,
        returnDescriptor: String,
    ): String = buildString(48) {
        append(ownerDescriptor).append("->").append(name).append('(')
        for (parameter in paramDescriptors) append(parameter)
        append(')').append(returnDescriptor)
    }

    fun fieldDescriptor(ownerDescriptor: String, name: String, typeDescriptor: String): String =
        ownerDescriptor + "->" + name + ":" + typeDescriptor

    /** 从 start 开始读出一个完整类型描述符，返回结束下标（不含）；格式错误抛异常。 */
    fun readTypeDescriptor(descriptor: String, start: Int): Int {
        var index = start
        while (index < descriptor.length && descriptor[index] == '[') index++
        if (index >= descriptor.length) throw IllegalArgumentException("bad descriptor: " + descriptor)
        if (descriptor[index] == 'L') {
            val end = descriptor.indexOf(';', index + 1)
            if (end < 0) throw IllegalArgumentException("bad descriptor: " + descriptor)
            return end + 1
        }
        if (descriptor[index] !in PRIMITIVE_NAMES) throw IllegalArgumentException("bad descriptor: " + descriptor)
        return index + 1
    }

    fun parseMethodDescriptor(descriptor: String): ParsedMethodDescriptor? {
        val arrow = descriptor.indexOf("->")
        if (arrow <= 0) return null
        val open = descriptor.indexOf('(', arrow + 2)
        val close = descriptor.indexOf(')', open + 1)
        if (open < 0 || close < 0 || close + 1 >= descriptor.length) return null
        val owner = descriptor.substring(0, arrow)
        val name = descriptor.substring(arrow + 2, open)
        if (name.isEmpty()) return null
        return try {
            val paramDescriptors = ArrayList<String>(4)
            var index = open + 1
            while (index < close) {
                val end = readTypeDescriptor(descriptor, index)
                if (end > close) return null
                paramDescriptors.add(descriptor.substring(index, end))
                index = end
            }
            if (index != close) return null
            val paramTypeNames = paramDescriptors.map { typeName(it) }
            val ownerName = typeName(owner)
            val returnEnd = readTypeDescriptor(descriptor, close + 1)
            if (returnEnd != descriptor.length) return null
            val returnDescriptor = descriptor.substring(close + 1)
            val returnTypeName = typeName(returnDescriptor)
            ParsedMethodDescriptor(
                className = ownerName,
                ownerDescriptor = owner,
                name = name,
                paramTypeNames = paramTypeNames,
                returnTypeName = returnTypeName,
                paramDescriptors = paramDescriptors,
                returnDescriptor = returnDescriptor,
                descriptor = descriptor,
            )
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    fun parseFieldDescriptor(descriptor: String): ParsedFieldDescriptor? {
        val arrow = descriptor.indexOf("->")
        if (arrow <= 0) return null
        val colon = descriptor.indexOf(':', arrow + 2)
        if (colon < 0 || colon + 1 >= descriptor.length) return null
        return try {
            val owner = descriptor.substring(0, arrow)
            val name = descriptor.substring(arrow + 2, colon)
            if (name.isEmpty()) return null
            val type = descriptor.substring(colon + 1)
            val end = readTypeDescriptor(type, 0)
            if (end != type.length) return null
            ParsedFieldDescriptor(
                className = typeName(owner),
                ownerDescriptor = owner,
                name = name,
                typeName = typeName(type),
                typeDescriptor = type,
                descriptor = descriptor,
            )
        } catch (_: IllegalArgumentException) {
            null
        }
    }
}

internal class ParsedMethodDescriptor(
    val className: String,
    val ownerDescriptor: String,
    val name: String,
    val paramTypeNames: List<String>,
    val returnTypeName: String,
    val paramDescriptors: List<String>,
    val returnDescriptor: String,
    val descriptor: String,
)

internal class ParsedFieldDescriptor(
    val className: String,
    val ownerDescriptor: String,
    val name: String,
    val typeName: String,
    val typeDescriptor: String,
    val descriptor: String,
)

/** dex 字符串使用 MUTF-8；必须保留 UTF-16 代理项按三字节编码的形态，不能用普通 UTF-8 解码。 */
internal object Mutf8 {
    fun encode(value: String): ByteArray {
        val out = ByteArrayOutputStream(value.length + 8)
        for (element in value) {
            val code = element.code
            when {
                code == 0 -> {
                    out.write(0xc0)
                    out.write(0x80)
                }
                code <= 0x7f -> out.write(code)
                code <= 0x7ff -> {
                    out.write(0xc0 or (code ushr 6))
                    out.write(0x80 or (code and 0x3f))
                }
                else -> {
                    out.write(0xe0 or (code ushr 12))
                    out.write(0x80 or ((code ushr 6) and 0x3f))
                    out.write(0x80 or (code and 0x3f))
                }
            }
        }
        return out.toByteArray()
    }

    fun decode(data: ByteArray, start: Int, limit: Int): DecodedString {
        var index = start
        val builder = StringBuilder(16)
        while (true) {
            if (index >= limit) throw DexFormatException("BAD_STRING_END")
            val first = data[index++].toInt() and 0xff
            if (first == 0) return DecodedString(builder.toString(), index)
            when {
                first and 0x80 == 0 -> builder.append(first.toChar())
                first and 0xe0 == 0xc0 -> {
                    if (index >= limit) throw DexFormatException("BAD_STRING_MUTF8")
                    val second = data[index++].toInt() and 0xff
                    if (second and 0xc0 != 0x80) throw DexFormatException("BAD_STRING_MUTF8")
                    builder.append((((first and 0x1f) shl 6) or (second and 0x3f)).toChar())
                }
                first and 0xf0 == 0xe0 -> {
                    if (index + 1 >= limit) throw DexFormatException("BAD_STRING_MUTF8")
                    val second = data[index++].toInt() and 0xff
                    val third = data[index++].toInt() and 0xff
                    if (second and 0xc0 != 0x80 || third and 0xc0 != 0x80) {
                        throw DexFormatException("BAD_STRING_MUTF8")
                    }
                    builder.append(
                        (((first and 0x0f) shl 12) or ((second and 0x3f) shl 6) or (third and 0x3f)).toChar(),
                    )
                }
                else -> throw DexFormatException("BAD_STRING_MUTF8")
            }
        }
    }

    class DecodedString(val value: String, val next: Int)
}

/** Dalvik 指令宽度（以 16-bit code unit 计，不包含内联 payload）与操作码名称。 */
internal object DexOpcodes {
    val WIDTH: IntArray =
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

    val NAMES: Array<String?> = arrayOfNulls<String>(256).also { names ->
        fun put(op: Int, name: String) {
            names[op] = name
        }
        put(0x00, "nop")
        put(0x01, "move")
        put(0x02, "move/from16")
        put(0x03, "move/16")
        put(0x04, "move-wide")
        put(0x05, "move-wide/from16")
        put(0x06, "move-wide/16")
        put(0x07, "move-object")
        put(0x08, "move-object/from16")
        put(0x09, "move-object/16")
        put(0x0a, "move-result")
        put(0x0b, "move-result-wide")
        put(0x0c, "move-result-object")
        put(0x0d, "move-exception")
        put(0x0e, "return-void")
        put(0x0f, "return")
        put(0x10, "return-wide")
        put(0x11, "return-object")
        put(0x12, "const/4")
        put(0x13, "const/16")
        put(0x14, "const")
        put(0x15, "const/high16")
        put(0x16, "const-wide/16")
        put(0x17, "const-wide/32")
        put(0x18, "const-wide")
        put(0x19, "const-wide/high16")
        put(0x1a, "const-string")
        put(0x1b, "const-string/jumbo")
        put(0x1c, "const-class")
        put(0x1d, "monitor-enter")
        put(0x1e, "monitor-exit")
        put(0x1f, "check-cast")
        put(0x20, "instance-of")
        put(0x21, "array-length")
        put(0x22, "new-instance")
        put(0x23, "new-array")
        put(0x24, "filled-new-array")
        put(0x25, "filled-new-array/range")
        put(0x26, "fill-array-data")
        put(0x27, "throw")
        put(0x28, "goto")
        put(0x29, "goto/16")
        put(0x2a, "goto/32")
        put(0x2b, "packed-switch")
        put(0x2c, "sparse-switch")
        put(0x2d, "cmpl-float")
        put(0x2e, "cmpg-float")
        put(0x2f, "cmpl-double")
        put(0x30, "cmpg-double")
        put(0x31, "cmp-long")
        put(0x32, "if-eq")
        put(0x33, "if-ne")
        put(0x34, "if-lt")
        put(0x35, "if-ge")
        put(0x36, "if-gt")
        put(0x37, "if-le")
        put(0x38, "if-eqz")
        put(0x39, "if-nez")
        put(0x3a, "if-ltz")
        put(0x3b, "if-gez")
        put(0x3c, "if-gtz")
        put(0x3d, "if-lez")
        val arrayNames =
            arrayOf(
                "aget", "aget-wide", "aget-object", "aget-boolean", "aget-byte", "aget-char", "aget-short",
                "aput", "aput-wide", "aput-object", "aput-boolean", "aput-byte", "aput-char", "aput-short",
                "iget", "iget-wide", "iget-object", "iget-boolean", "iget-byte", "iget-char", "iget-short",
                "iput", "iput-wide", "iput-object", "iput-boolean", "iput-byte", "iput-char", "iput-short",
                "sget", "sget-wide", "sget-object", "sget-boolean", "sget-byte", "sget-char", "sget-short",
                "sput", "sput-wide", "sput-object", "sput-boolean", "sput-byte", "sput-char", "sput-short",
                "invoke-virtual", "invoke-super", "invoke-direct", "invoke-static", "invoke-interface",
            )
        arrayNames.forEachIndexed { index, name -> put(0x44 + index, name) }
        put(0x73, "unused-73")
        for (op in 0x74..0x78) put(op, arrayNames[0x6e - 0x44 + (op - 0x74)] + "/range")
        put(0x79, "unused-79")
        put(0x7a, "unused-7a")
        val unaryAndBinary =
            arrayOf(
                "neg-int", "not-int", "neg-long", "not-long", "neg-float", "neg-double",
                "int-to-long", "int-to-float", "int-to-double", "long-to-int", "long-to-float",
                "long-to-double", "float-to-int", "float-to-long", "float-to-double", "double-to-int",
                "double-to-long", "double-to-float", "int-to-byte", "int-to-char", "int-to-short",
                "add-int", "sub-int", "mul-int", "div-int", "rem-int", "and-int", "or-int", "xor-int",
                "shl-int", "shr-int", "ushr-int",
                "add-long", "sub-long", "mul-long", "div-long", "rem-long", "and-long", "or-long",
                "xor-long", "shl-long", "shr-long", "ushr-long",
                "add-float", "sub-float", "mul-float", "div-float", "rem-float",
                "add-double", "sub-double", "mul-double", "div-double", "rem-double",
                "add-int/2addr", "sub-int/2addr", "mul-int/2addr", "div-int/2addr", "rem-int/2addr",
                "and-int/2addr", "or-int/2addr", "xor-int/2addr", "shl-int/2addr", "shr-int/2addr",
                "ushr-int/2addr",
                "add-long/2addr", "sub-long/2addr", "mul-long/2addr", "div-long/2addr", "rem-long/2addr",
                "and-long/2addr", "or-long/2addr", "xor-long/2addr", "shl-long/2addr", "shr-long/2addr",
                "ushr-long/2addr",
                "add-float/2addr", "sub-float/2addr", "mul-float/2addr", "div-float/2addr", "rem-float/2addr",
                "add-double/2addr", "sub-double/2addr", "mul-double/2addr", "div-double/2addr", "rem-double/2addr",
            )
        unaryAndBinary.forEachIndexed { index, name -> put(0x7b + index, name) }
        val lit =
            arrayOf(
                "add-int/lit16", "rsub-int", "mul-int/lit16", "div-int/lit16", "rem-int/lit16",
                "and-int/lit16", "or-int/lit16", "xor-int/lit16",
                "add-int/lit8", "rsub-int/lit8", "mul-int/lit8", "div-int/lit8", "rem-int/lit8",
                "and-int/lit8", "or-int/lit8", "xor-int/lit8", "shl-int/lit8", "shr-int/lit8", "ushr-int/lit8",
            )
        lit.forEachIndexed { index, name -> put(0xd0 + index, name) }
        put(0xfa, "invoke-polymorphic")
        put(0xfb, "invoke-polymorphic/range")
        put(0xfc, "invoke-custom")
        put(0xfd, "invoke-custom/range")
        put(0xfe, "const-method-handle")
        put(0xff, "const-method-type")
    }

    fun name(op: Int): String? = if (op in 0..255) NAMES[op] else null

    fun branchName(op: Int): String? = if (op in 0x32..0x3d) NAMES[op] else null
}
