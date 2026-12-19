package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.sidebar.AutoMapException
import io.github.hoerire.free.logic.sidebar.PanelDexCursor
import io.github.hoerire.free.logic.sidebar.PanelAutoMapDex

/** 合成 dex 夹具：按 dex 格式排布各表、类数据与 code item，供解码与规则的 JVM 测试使用，不依赖真机 APK。 */
internal object PanelAutoMapDexFixture {
    const val STRING = "Ljava/lang/String;"
    const val OBJECT = "Ljava/lang/Object;"
    const val PARCEL = "Landroid/os/Parcel;"

    class Method(
        val name: String,
        val params: List<String>,
        val ret: String,
        val flags: Int,
        val registers: Int = 0,
        val ins: Int = 0,
        /** 方法体的 16-bit 指令单元；为空表示没有 code item。 */
        val insns: IntArray = IntArray(0),
    )

    /** staticFields / instanceFields 的元素为（类型描述符, 字段名）。 */
    class Clazz(
        val name: String,
        val superName: String?,
        val staticFields: List<Pair<String, String>> = emptyList(),
        val instanceFields: List<Pair<String, String>> = emptyList(),
        val directMethods: List<Method> = emptyList(),
        val virtualMethods: List<Method> = emptyList(),
    )

    private data class MethodId(val owner: String, val name: String, val params: List<String>, val ret: String)

    /** 追加式缓冲，支持按偏移回写表头与表项。 */
    private class Buf {
        var data = ByteArray(4096)
        var size = 0

        fun u8(v: Int) {
            if (size + 1 > data.size) data = data.copyOf(data.size * 2)
            data[size++] = v.toByte()
        }

        fun u16(v: Int) { u8(v); u8(v ushr 8) }

        fun u32(v: Int) { u8(v); u8(v ushr 8); u8(v ushr 16); u8(v ushr 24) }

        fun uleb(v: Int) {
            var rest = v
            while (true) {
                val low = rest and 0x7f
                rest = rest ushr 7
                u8(if (rest == 0) low else low or 0x80)
                if (rest == 0) break
            }
        }

        fun u32At(at: Int, v: Int) {
            for (i in 0 until 4) data[at + i] = (v ushr (8 * i)).toByte()
        }

        fun align4() { while (size % 4 != 0) u8(0) }
    }

    class Builder {
        private val strings = mutableListOf("")
        private val types = mutableListOf<String>()
        private val protos = mutableListOf<List<String>>()
        private val fieldIds = mutableListOf<Triple<String, String, String>>()
        private val methodIds = mutableListOf<MethodId>()
        val classes = mutableListOf<Clazz>()

        private fun <T> intern(list: MutableList<T>, item: T): Int {
            val hit = list.indexOf(item)
            if (hit >= 0) return hit
            list.add(item)
            return list.size - 1
        }

        private fun typeIdx(descriptor: String): Int = types.indexOf(descriptor)

        private fun stringIdx(value: String): Int = strings.indexOf(value)

        private fun protoIdx(ret: String, params: List<String>): Int = protos.indexOf(listOf(ret) + params)

        private fun fieldIdx(owner: String, type: String, name: String): Int = fieldIds.indexOf(Triple(owner, type, name))

        private fun methodIdx(owner: String, method: Method): Int = methodIds.indexOf(MethodId(owner, method.name, method.params, method.ret))

        fun build(): ByteArray {
            // 先登记全部字符串、类型、原型、字段与方法，各表的下标由此确定。
            for (c in classes) {
                intern(types, c.name)
                c.superName?.let { intern(types, it) }
                (c.staticFields + c.instanceFields).forEach { (type, name) ->
                    intern(types, type)
                    intern(strings, name)
                    intern(fieldIds, Triple(c.name, type, name))
                }
                (c.directMethods + c.virtualMethods).forEach { m ->
                    intern(strings, m.name)
                    intern(types, m.ret)
                    m.params.forEach { intern(types, it) }
                    intern(protos, listOf(m.ret) + m.params)
                    intern(methodIds, MethodId(c.name, m.name, m.params, m.ret))
                }
            }
            // 类型表经字符串下标引用描述符，描述符本身也要登记为字符串。
            types.forEach { intern(strings, it) }
            val buf = Buf()
            "dex\n035\u0000".toByteArray().forEach { buf.u8(it.toInt()) }
            repeat(112 - 8) { buf.u8(0) }
            val stringOff = IntArray(strings.size)
            strings.forEachIndexed { i, s ->
                stringOff[i] = buf.size
                val bytes = s.toByteArray(Charsets.UTF_8)
                buf.uleb(bytes.size)
                bytes.forEach { buf.u8(it.toInt()) }
                buf.u8(0)
            }
            buf.u32At(56, strings.size)
            buf.u32At(60, buf.size)
            stringOff.forEach { buf.u32(it) }
            buf.u32At(64, types.size)
            buf.u32At(68, buf.size)
            types.forEach { buf.u32(stringIdx(it)) }
            buf.u32At(72, protos.size)
            val protoIdsOff = buf.size
            buf.u32At(76, protoIdsOff)
            repeat(protos.size * 12) { buf.u8(0) }
            protos.forEachIndexed { i, proto ->
                buf.u32At(protoIdsOff + i * 12 + 4, typeIdx(proto[0]))
                if (proto.size > 1) {
                    buf.u32At(protoIdsOff + i * 12 + 8, buf.size)
                    buf.u32(proto.size - 1)
                    proto.drop(1).forEach { buf.u16(typeIdx(it)) }
                }
            }
            buf.u32At(80, fieldIds.size)
            buf.u32At(84, buf.size)
            fieldIds.forEach { (owner, type, name) -> buf.u16(typeIdx(owner)); buf.u16(typeIdx(type)); buf.u32(stringIdx(name)) }
            buf.u32At(88, methodIds.size)
            buf.u32At(92, buf.size)
            methodIds.forEach { buf.u16(typeIdx(it.owner)); buf.u16(protoIdx(it.ret, it.params)); buf.u32(stringIdx(it.name)) }
            buf.u32At(96, classes.size)
            val classDefsOff = buf.size
            buf.u32At(100, classDefsOff)
            repeat(classes.size * 32) { buf.u8(0) }
            val codeRefs = mutableListOf<Pair<Int, Method>>()
            classes.forEachIndexed { i, c ->
                val def = classDefsOff + i * 32
                buf.u32At(def, typeIdx(c.name))
                buf.u32At(def + 8, c.superName?.let { typeIdx(it) } ?: -1)
                buf.u32At(def + 24, buf.size)
                buf.uleb(c.staticFields.size)
                buf.uleb(c.instanceFields.size)
                buf.uleb(c.directMethods.size)
                buf.uleb(c.virtualMethods.size)
                for (fields in listOf(c.staticFields, c.instanceFields)) {
                    var prev = 0
                    for ((type, name) in fields) {
                        val idx = fieldIdx(c.name, type, name)
                        buf.uleb(idx - prev)
                        prev = idx
                        buf.uleb(0x1)
                    }
                }
                for (methods in listOf(c.directMethods, c.virtualMethods)) {
                    var prev = 0
                    for (m in methods) {
                        val idx = methodIdx(c.name, m)
                        buf.uleb(idx - prev)
                        prev = idx
                        buf.uleb(m.flags)
                        if (m.insns.isEmpty()) {
                            buf.uleb(0)
                        } else {
                            // code 偏移先占 3 字节 uleb，code item 排好后回写。
                            codeRefs += buf.size to m
                            repeat(3) { buf.u8(0) }
                        }
                    }
                }
            }
            for ((at, m) in codeRefs) {
                buf.align4()
                val off = buf.size
                buf.data[at] = ((off and 0x7f) or 0x80).toByte()
                buf.data[at + 1] = (((off ushr 7) and 0x7f) or 0x80).toByte()
                buf.data[at + 2] = (off ushr 14).toByte()
                buf.u16(m.registers)
                buf.u16(m.ins)
                buf.u16(0)
                buf.u16(0)
                buf.u32(0)
                buf.u32(m.insns.size)
                m.insns.forEach { buf.u16(it) }
                if (m.insns.size % 2 == 1) buf.u16(0)
            }
            return buf.data.copyOf(buf.size)
        }
    }
}

class PanelAutoMapDexTest {
    private val s = PanelAutoMapDexFixture.STRING
    private val o = PanelAutoMapDexFixture.OBJECT
    private val parcel = PanelAutoMapDexFixture.PARCEL

    private fun reason(block: () -> Unit): String {
        try {
            block()
        } catch (caught: AutoMapException) {
            return caught.reason
        }
        throw AssertionError("expected AutoMapException")
    }

    private fun entryDex(): ByteArray =
        PanelAutoMapDexFixture.Builder().apply {
            classes += PanelAutoMapDexFixture.Clazz(
                "Ltest/Entry;",
                "Ltest/Base;",
                staticFields = listOf(o to "INSTANCE"),
                instanceFields = listOf(s to "mPkg", "I" to "mType"),
                directMethods = listOf(
                    PanelAutoMapDexFixture.Method("<init>", listOf(s), "V", flags = 0x10002, registers = 4, ins = 2, insns = intArrayOf(0x0000)),
                    PanelAutoMapDexFixture.Method("<clinit>", emptyList(), "V", flags = 0x10008),
                ),
                virtualMethods = listOf(
                    PanelAutoMapDexFixture.Method("getPkg", emptyList(), s, flags = 0x1, registers = 2, ins = 1, insns = intArrayOf(0x0054, 0x0000)),
                    PanelAutoMapDexFixture.Method("later", emptyList(), o, flags = 0x401),
                ),
            )
        }.build()

    private fun u32At(bytes: ByteArray, at: Int): Int =
        (bytes[at].toInt() and 0xff) or ((bytes[at + 1].toInt() and 0xff) shl 8) or
            ((bytes[at + 2].toInt() and 0xff) shl 16) or ((bytes[at + 3].toInt() and 0xff) shl 24)

    private fun u32(bytes: ByteArray, at: Int, v: Int) {
        for (i in 0 until 4) bytes[at + i] = (v ushr (8 * i)).toByte()
    }

    private fun u16(bytes: ByteArray, at: Int, v: Int) {
        bytes[at] = v.toByte()
        bytes[at + 1] = (v ushr 8).toByte()
    }

    @Test
    fun `解出类定义并在访问类数据时取得字段与方法表`() {
        val classes = PanelAutoMapDex.parse(entryDex())
        assertEquals(1, classes.size)
        val entry = classes[0]
        assertEquals("Ltest/Entry;", entry.name)
        assertEquals("Ltest/Base;", entry.superName)
        val data = entry.data()!!
        assertEquals(listOf("INSTANCE", "mPkg", "mType"), data.fields.map { it.name })
        assertEquals(listOf(true, false, false), data.fields.map { it.isStatic })
        assertEquals(listOf(o, s, "I"), data.fields.map { it.type })
        assertEquals(listOf("<init>", "<clinit>", "getPkg", "later"), data.methods.map { it.name })
        assertEquals(listOf(false, true, false, false), data.methods.map { it.isStatic })
        assertEquals(listOf(s), data.methods[0].params)
        assertEquals("V", data.methods[0].ret)
        assertTrue(data.methods[0].codeOff > 0)
        assertEquals(0L, data.methods[1].codeOff)
        assertFalse(data.methods[2].isAbstract)
        assertTrue(data.methods[3].isAbstract)
    }

    @Test
    fun `没有父类的类定义父类名为空`() {
        val dex = PanelAutoMapDexFixture.Builder().apply {
            classes += PanelAutoMapDexFixture.Clazz("Ltest/Root;", null)
        }.build()
        val root = PanelAutoMapDex.parse(dex).single()
        assertNull(root.superName)
        assertEquals(0, root.data()!!.fields.size)
        assertEquals(0, root.data()!!.methods.size)
    }

    @Test
    fun `文件过短或魔数不符时按原因码结束`() {
        assertEquals("BAD_DEX", reason { PanelAutoMapDex.parse(ByteArray(111)) })
        val badMagic = entryDex().also { it[3] = 'x'.code.toByte() }
        assertEquals("BAD_MAGIC", reason { PanelAutoMapDex.parse(badMagic) })
    }

    @Test
    fun `表偏移或下标越界时以对应表的原因码结束`() {
        val base = entryDex()
        assertEquals("BAD_STRINGS", reason { PanelAutoMapDex.parse(base.copyOf().also { u32(it, 60, 0x7ffffff0) }) })
        assertEquals("BAD_STRING_OFF", reason {
            PanelAutoMapDex.parse(base.copyOf().also { u32(it, u32At(it, 60) + 4, 0x7fffffff) })
        })
        assertEquals("BAD_TYPE", reason { PanelAutoMapDex.parse(base.copyOf().also { u32(it, u32At(it, 68), 99) }) })
        assertEquals("BAD_PROTO_RET", reason {
            PanelAutoMapDex.parse(base.copyOf().also { u32(it, u32At(it, 76) + 4, 99) })
        })
        assertEquals("BAD_FIELD", reason {
            PanelAutoMapDex.parse(base.copyOf().also { u16(it, u32At(it, 84) + 2, 99) })
        })
        assertEquals("BAD_METHOD", reason {
            PanelAutoMapDex.parse(base.copyOf().also { u16(it, u32At(it, 92) + 2, 99) })
        })
        assertEquals("BAD_CLASS_DEF", reason { PanelAutoMapDex.parse(base.copyOf().also { u32(it, u32At(it, 100), 9) }) })
        assertEquals("BAD_SUPER", reason { PanelAutoMapDex.parse(base.copyOf().also { u32(it, u32At(it, 100) + 8, 9) }) })
        assertEquals("BAD_CLASS_DATA", reason {
            PanelAutoMapDex.parse(base.copyOf().also { u32(it, u32At(it, 100) + 24, base.size + 8) })[0].data()
        })
    }

    @Test
    fun `游标按 LEB128 解码并在越界或溢出时结束`() {
        assertEquals(624485, PanelDexCursor(byteArrayOf(0xe5.toByte(), 0x8e.toByte(), 0x26), 0, 3).uleb())
        assertEquals(0, PanelDexCursor(byteArrayOf(0), 0, 1).uleb())
        assertEquals(1, PanelDexCursor(byteArrayOf(0x01), 0, 1).uleb())
        assertEquals("BAD_DEX", reason { PanelDexCursor(byteArrayOf(0x01), 0, 0).uleb() })
        assertEquals("BAD_ULEB", reason { PanelDexCursor(byteArrayOf(0x80.toByte(), 0x80.toByte(), 0x80.toByte(), 0x80.toByte(), 0x80.toByte()), 0, 5).uleb() })
    }
}
