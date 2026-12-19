package io.github.hoerire.free.logic

import io.github.hoerire.free.apps.automap.DexAutoMapConstants
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.sidebar.PanelAutoMapCode
import io.github.hoerire.free.logic.sidebar.PanelAutoMapDexFormat
import io.github.hoerire.free.logic.sidebar.PanelDex
import io.github.hoerire.free.logic.sidebar.PanelDexMethodInfo
import io.github.hoerire.free.logic.sidebar.PanelDexClass

class PanelAutoMapCodeTest {
    private val s = "Ljava/lang/String;"
    private val owner = "Ltest/A;"
    private val format =
        PanelAutoMapDexFormat(DexAutoMapConstants.INSN_WIDTH, s, "Ljava/lang/Object;", emptySet())

    /**
     * 只含一个 code item 的 dex 映像：类型 0=String 1=Ltest/A; 2=I，
     * 字段 0=mName(String) 1=mCount(I)，方法 0=getName()String 1=cmp(String,String)I。
     */
    private class Image(insns: IntArray, registers: Int, ins: Int) {
        val data = ByteArray(128 + insns.size * 2 + 2)
        val dex =
            PanelDex(
                data,
                arrayOf("", "s", "mName", "mCount", "getName", "cmp"),
                arrayOf("Ljava/lang/String;", "Ltest/A;", "I"),
                intArrayOf(1, 1),
                intArrayOf(0, 2),
                intArrayOf(2, 3),
                intArrayOf(0, 2),
                arrayOf(intArrayOf(), intArrayOf(0, 0)),
                intArrayOf(1, 1),
                intArrayOf(0, 1),
                intArrayOf(4, 5),
            )
        val cls = PanelDexClass("Ltest/A;", null, dex, 0)

        init {
            u16(112, registers)
            u16(114, ins)
            u32(124, insns.size)
            insns.forEachIndexed { i, unit -> u16(128 + i * 2, unit) }
        }

        fun method(params: List<String> = emptyList(), isStatic: Boolean = false, codeOff: Long = 112): PanelDexMethodInfo =
            PanelDexMethodInfo("run", params, "V", isStatic, 0x1, codeOff)

        private fun u16(at: Int, v: Int) {
            data[at] = v.toByte()
            data[at + 1] = (v ushr 8).toByte()
        }

        private fun u32(at: Int, v: Int) {
            for (i in 0 until 4) data[at + i] = (v ushr (8 * i)).toByte()
        }
    }

    private fun fieldAccess(op: Int, dst: Int, src: Int, field: Int): IntArray =
        intArrayOf(op or (dst shl 8) or (src shl 12), field)

    private fun invoke(op: Int, count: Int, regs: List<Int>, method: Int): IntArray {
        val unit = regs.getOrElse(0) { 0 } or (regs.getOrElse(1) { 0 } shl 4) or
            (regs.getOrElse(2) { 0 } shl 8) or (regs.getOrElse(3) { 0 } shl 12)
        return intArrayOf(op or (count shl 12), method, unit)
    }

    @Test
    fun `参数寄存器来源按参数类型宽度计算且 this 记为 -1`() {
        val image = Image(IntArray(0), registers = 7, ins = 4)
        val wide = image.method(listOf(s, "J", "I"), isStatic = true)
        assertEquals(mapOf(3 to 0, 4 to 1, 6 to 2), PanelAutoMapCode.paramOrigins(image.cls, wide))
        val small = Image(IntArray(0), registers = 3, ins = 2)
        val instance = small.method(listOf(s), isStatic = false)
        assertEquals(mapOf(1 to -1, 2 to 0), PanelAutoMapCode.paramOrigins(small.cls, instance))
    }

    @Test
    fun `寄存器数小于参数数或没有方法体时来源表为空`() {
        val image = Image(IntArray(0), registers = 2, ins = 3)
        assertEquals(emptyMap<Int, Int>(), PanelAutoMapCode.paramOrigins(image.cls, image.method(listOf(s), isStatic = false)))
        assertEquals(emptyMap<Int, Int>(), PanelAutoMapCode.paramOrigins(image.cls, image.method(listOf(s), codeOff = 0)))
    }

    @Test
    fun `方法体解出字段访问、调用、new-instance 与字符串常量并跳过 payload`() {
        val packedSwitch = intArrayOf(0x0100, 0x0001, 0x0022, 0x0001, 0x0022, 0x0001)
        val sparseSwitch = intArrayOf(0x0200, 0x0001, 0x0022, 0x0001, 0x0022, 0x0001)
        val fillArray = intArrayOf(0x0300, 0x0004, 0x0001, 0x0000, 0x0022, 0x0000)
        val insns =
            fieldAccess(0x54, 0, 1, 0) + fieldAccess(0x59, 2, 1, 1) + fieldAccess(0x62, 0, 0, 0) +
                fieldAccess(0x69, 3, 0, 1) + invoke(0x6e, 2, listOf(1, 2), 0) +
                intArrayOf(0x22, 1) + packedSwitch + intArrayOf(0x1a, 1) + sparseSwitch + fillArray +
                intArrayOf(0x22 or (3 shl 8), 0)
        val image = Image(insns, registers = 6, ins = 2)
        val body = PanelAutoMapCode.decodeBody(image.cls, image.method(), format)
        assertEquals(listOf("mName", "mCount", "mName", "mCount"), body.fields.map { it.name })
        assertEquals(listOf(true, false, true, false), body.fields.map { it.read })
        assertEquals(listOf(false, false, true, true), body.fields.map { it.isStatic })
        assertEquals(listOf("getName"), body.calls.map { it.name })
        // payload 内刻意放置形似 new-instance 的单元：跳过偏移正确时不会多出类型。
        assertEquals(listOf(owner, s), body.news)
        assertEquals(listOf("s"), body.constStrings)
    }

    @Test
    fun `指令流解出寄存器、字段与方法引用`() {
        val insns =
            intArrayOf(0x01 or (1 shl 12), 0x02, 20, 0x12 or (2 shl 8), 0x1a or (3 shl 8), 1) +
                fieldAccess(0x54, 0, 1, 0) + invoke(0x71, 4, listOf(1, 2, 3, 0), 1) +
                intArrayOf(0x77 or (3 shl 8), 1, 2)
        val image = Image(insns, registers = 8, ins = 0)
        val out = PanelAutoMapCode.decodeInsns(image.cls, image.method(), format)
        assertEquals(7, out.size)
        assertEquals(0x01, out[0].op)
        assertEquals(0, out[0].dst)
        assertEquals(1, out[0].srcReg)
        assertEquals(0x02, out[1].op)
        assertEquals(20, out[1].srcReg)
        assertEquals(0x12, out[2].op)
        assertEquals(2, out[2].dst)
        assertEquals(0x1a, out[3].op)
        assertEquals(3, out[3].dst)
        assertEquals(0x54, out[4].op)
        assertEquals("mName", out[4].field!!.name)
        assertEquals(0, out[4].dst)
        assertEquals(1, out[4].srcReg)
        assertEquals("cmp", out[5].ref!!.name)
        assertEquals(listOf(1, 2, 3, 0), out[5].argRegs)
        assertEquals(0x77, out[6].op)
        assertEquals(listOf(2, 3, 4), out[6].argRegs)
    }

    @Test
    fun `操作码宽度非正时解码在该处停止`() {
        val widths = IntArray(256) { 1 }.also { it[0x1a] = 0 }
        val stopping = PanelAutoMapDexFormat(widths, s, "Ljava/lang/Object;", emptySet())
        val insns = intArrayOf(0x1a, 1, 0x22 or (3 shl 8), 0)
        val image = Image(insns, registers = 4, ins = 0)
        assertEquals(1, PanelAutoMapCode.decodeInsns(image.cls, image.method(), stopping).size)
        val body = PanelAutoMapCode.decodeBody(image.cls, image.method(), stopping)
        assertEquals(listOf("s"), body.constStrings)
        assertTrue(body.news.isEmpty())
    }

    @Test
    fun `没有方法体的方法解码结果为空`() {
        val image = Image(IntArray(0), registers = 1, ins = 0)
        assertTrue(PanelAutoMapCode.decodeInsns(image.cls, image.method(codeOff = 0), format).isEmpty())
        assertTrue(PanelAutoMapCode.decodeBody(image.cls, image.method(codeOff = 0), format).fields.isEmpty())
    }
}
