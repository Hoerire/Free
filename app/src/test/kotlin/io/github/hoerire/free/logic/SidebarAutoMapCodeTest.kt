package io.github.hoerire.free.logic

import io.github.hoerire.free.logic.SidebarAutoMapDexFixture.Clazz
import io.github.hoerire.free.logic.SidebarAutoMapDexFixture.Method
import io.github.hoerire.free.logic.SidebarAutoMapDexFixture.LIST
import io.github.hoerire.free.logic.SidebarAutoMapDexFixture.OBJECT
import io.github.hoerire.free.logic.SidebarAutoMapDexFixture.PUBLIC
import io.github.hoerire.free.logic.SidebarAutoMapDexFixture.STATIC
import io.github.hoerire.free.logic.SidebarAutoMapDexFixture.STRING
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.sidebar.SidebarAutoMapCode
import io.github.hoerire.free.logic.sidebar.SidebarAutoMapDex
import io.github.hoerire.free.logic.sidebar.SidebarDexClass

/** 侧边栏入口解析的方法体解码。 */
class SidebarAutoMapCodeTest {
    private val format = SidebarAutoMapDexFixture.format()

    /** 按夹具声明一个类并解码，返回它的类定义。 */
    private fun parse(declare: SidebarAutoMapDexFixture.Builder.() -> Unit): SidebarDexClass {
        val dex = SidebarAutoMapDexFixture.Builder().apply { declare() }.build()
        return SidebarAutoMapDex.parse(dex).classDefs.single()
    }

    @Test
    fun `方法体解出字段访问、调用、实例化与字符串常量`() {
        val owner = "Ltest/Body;"
        val cls = parse {
            classes += Clazz(
                owner,
                OBJECT,
                staticFields = listOf(STRING to "S_FIELD"),
                instanceFields = listOf(STRING to "iField"),
                virtualMethods = listOf(
                    Method(
                        "run",
                        insns = intArrayOf(
                            0x54, field(owner, STRING, "iField"),
                            0x5b, field(owner, STRING, "iField"),
                            0x60, field(owner, STRING, "S_FIELD"),
                            0x69, field(owner, STRING, "S_FIELD"),
                            0x22, type("Ltest/New;"),
                            0x6e, method(LIST, Method("add", listOf(OBJECT), "Z")), 0,
                            0x71, method(owner, Method("helper", listOf(STRING), "V", STATIC or PUBLIC)), 0,
                            0x1a, str("short"),
                            0x1b, str("jumbo"), 0,
                        ),
                    ),
                    Method("helper", listOf(STRING), "V", STATIC or PUBLIC),
                ),
            )
        }
        val run = cls.data()!!.methods.first { it.name == "run" }
        val body = SidebarAutoMapCode.decodeBody(cls, run, format)
        assertEquals(
            listOf(false to true, false to false, true to true, true to false),
            body.fields.map { it.isStatic to it.read },
        )
        assertEquals(listOf("iField", "iField", "S_FIELD", "S_FIELD"), body.fields.map { it.name })
        assertEquals(listOf(owner, owner, owner, owner), body.fields.map { it.owner })
        assertEquals(listOf(STRING, STRING, STRING, STRING), body.fields.map { it.type })
        assertEquals(listOf("add" to LIST, "helper" to owner), body.calls.map { it.name to it.owner })
        assertEquals(listOf(listOf(OBJECT), listOf(STRING)), body.calls.map { it.params })
        assertEquals(listOf("Ltest/New;"), body.news)
        assertEquals(listOf("short", "jumbo"), body.constStrings)
        assertFalse(body.isEmpty)
    }

    @Test
    fun `payload 按自身结构跳过并在截断处停止`() {
        val owner = "Ltest/Payload;"
        val cls = parse {
            val a = str("a")
            val b = str("b")
            classes += Clazz(
                owner,
                OBJECT,
                virtualMethods = listOf(
                    Method(
                        "all",
                        insns = intArrayOf(
                            0x1a, a,
                            0x0100, 0x0001, 0, 0, 0, 0,
                            0x0200, 0x0001, 0, 0, 0, 0, 0, 0,
                            0x0300, 0x0004, 0x0001, 0x0000, 0, 0,
                            0x1a, b,
                        ),
                    ),
                    Method("truncated", insns = intArrayOf(0x1a, a, 0x0100)),
                ),
            )
        }
        val methods = cls.data()!!.methods
        fun body(name: String) = SidebarAutoMapCode.decodeBody(cls, methods.first { it.name == name }, format).constStrings
        // packed-switch、sparse-switch、fill-array-data 三种 payload 的数据单元不被当作指令读取。
        assertEquals(listOf("a", "b"), body("all"))
        assertEquals(listOf("a"), body("truncated"))
    }

    @Test
    fun `没有 code item 的方法返回空证据`() {
        val owner = "Ltest/Plain;"
        val cls = parse { classes += Clazz(owner, OBJECT, virtualMethods = listOf(Method("noop"))) }
        val body = SidebarAutoMapCode.decodeBody(cls, cls.data()!!.methods.single(), format)
        assertTrue(body.isEmpty)
    }

    @Test
    fun `只把 new-instance 记作实例化证据`() {
        val owner = "Ltest/Arrays;"
        val cls = parse {
            classes += Clazz(owner, OBJECT, virtualMethods = listOf(Method("make", insns = intArrayOf(0x23, type("Ltest/New;")))))
        }
        val body = SidebarAutoMapCode.decodeBody(cls, cls.data()!!.methods.single(), format)
        // 与「更多」面板的指令解码不同：new-array（0x23）不是实例化证据。
        assertTrue(body.news.isEmpty())
        assertTrue(body.isEmpty)
    }
}
