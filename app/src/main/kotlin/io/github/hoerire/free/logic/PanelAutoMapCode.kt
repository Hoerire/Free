package io.github.hoerire.free.logic

/**
 * 更多面板的侧边栏 dex 解析：code item 解码。
 *
 * 从方法体里解出规则需要的四类证据：字段访问、方法调用、new-instance 的类型与字符串常量；
 * 另提供逐条指令的寄存器视图与「参数寄存器 → 参数下标」的来源表，供参数语义推断使用。
 *
 * 解码在操作码宽度非正或 payload 越界处停止，返回已解出的部分。
 * 指令宽度表经 [PanelAutoMapDexFormat] 传入，与侧边栏入口解析共用同一张表。
 */
internal class PanelDexFieldAccess(
    val read: Boolean,
    val isStatic: Boolean,
    val owner: String,
    val name: String,
    val type: String,
)

internal class PanelDexBody(
    val fields: List<PanelDexFieldAccess> = emptyList(),
    val calls: List<PanelDexMethodRef> = emptyList(),
    val news: List<String> = emptyList(),
    val constStrings: List<String> = emptyList(),
)

internal class PanelDexInsn(
    val op: Int,
    val dst: Int? = null,
    val srcReg: Int? = null,
    val field: PanelDexFieldRef? = null,
    val ref: PanelDexMethodRef? = null,
    val argRegs: List<Int>? = null,
)

internal object PanelAutoMapCode {
    /** 参数寄存器 → 参数下标（this 记为 -1）；寄存器宽度按 J/D 占 2 个处理。 */
    fun paramOrigins(cls: PanelDexClass, m: PanelDexMethodInfo): Map<Int, Int> {
        if (m.codeOff <= 0 || m.codeOff > Int.MAX_VALUE.toLong()) return emptyMap()
        val off = m.codeOff.toInt()
        val regs = try {
            cls.dex.u16(off)
        } catch (_: Throwable) {
            return emptyMap()
        }
        val ins = try {
            cls.dex.u16(off + 2)
        } catch (_: Throwable) {
            return emptyMap()
        }
        if (regs <= 0 || ins < 0 || regs < ins) return emptyMap()
        val out = LinkedHashMap<Int, Int>()
        var r = regs - ins
        if (!m.isStatic) {
            if (r >= regs) return emptyMap()
            out[r] = -1
            r += 1
        }
        for (index in m.params.indices) {
            if (r >= regs) return emptyMap()
            out[r] = index
            val param = m.params[index]
            r += if (param == "J" || param == "D") 2 else 1
        }
        return out
    }

    fun decodeBody(cls: PanelDexClass, method: PanelDexMethodInfo, format: PanelAutoMapDexFormat): PanelDexBody {
        val codeOff = method.codeOff
        if (codeOff <= 0 || codeOff > 0x7fffffffL) return PanelDexBody()
        val off = codeOff.toInt()
        val dex = cls.dex
        val dataSize = dex.data.size
        if (off + 16 > dataSize) return PanelDexBody()
        val insnsSize = dex.u32(off + 12)
        if (insnsSize <= 0) return PanelDexBody()
        val insnsOff = off + 16
        if (insnsSize > (dataSize - insnsOff).toLong() / 2L) return PanelDexBody()
        val size = insnsSize.toInt()
        val fields = ArrayList<PanelDexFieldAccess>()
        val calls = ArrayList<PanelDexMethodRef>()
        val news = ArrayList<String>()
        val constStrings = ArrayList<String>()
        var u = 0
        while (u < size) {
            val unit = dex.u16(insnsOff + u * 2)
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
                    val count = dex.u32(insnsOff + (u + 2) * 2) and 0xffffffffL
                    val units = (width.toLong() * count + 1L) / 2L
                    if (units < 0 || units > Int.MAX_VALUE) break
                    u += 4 + units.toInt()
                }
                continue
            }
            val op = unit and 0xff
            when {
                op in 0x52..0x5f -> {
                    if (u + 1 >= size) break
                    val field = dex.field(dex.u16(insnsOff + (u + 1) * 2))
                    if (field != null) {
                        fields.add(PanelDexFieldAccess(op <= 0x58, false, field.owner, field.name, field.type))
                    }
                }
                op in 0x60..0x6d -> {
                    if (u + 1 >= size) break
                    val field = dex.field(dex.u16(insnsOff + (u + 1) * 2))
                    if (field != null) {
                        fields.add(PanelDexFieldAccess(op <= 0x66, true, field.owner, field.name, field.type))
                    }
                }
                op in 0x6e..0x72 || op in 0x74..0x78 -> {
                    if (u + 1 >= size) break
                    val methodRef = dex.method(dex.u16(insnsOff + (u + 1) * 2))
                    if (methodRef != null) calls.add(methodRef)
                }
                op == 0x22 || op == 0x23 -> {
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
        return PanelDexBody(fields, calls, news, constStrings)
    }

    fun decodeInsns(
        cls: PanelDexClass,
        method: PanelDexMethodInfo,
        format: PanelAutoMapDexFormat,
    ): List<PanelDexInsn> {
        val codeOff = method.codeOff
        if (codeOff <= 0 || codeOff > 0x7fffffffL) return emptyList()
        val off = codeOff.toInt()
        val dex = cls.dex
        val dataSize = dex.data.size
        if (off + 16 > dataSize) return emptyList()
        val insnsSize = dex.u32(off + 12)
        if (insnsSize <= 0) return emptyList()
        val insnsOff = off + 16
        if (insnsSize > (dataSize - insnsOff).toLong() / 2L) return emptyList()
        val size = insnsSize.toInt()
        val out = ArrayList<PanelDexInsn>()
        var u = 0
        while (u < size) {
            val unit = dex.u16(insnsOff + u * 2)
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
                    val count = dex.u32(insnsOff + (u + 2) * 2) and 0xffffffffL
                    val units = (width.toLong() * count + 1L) / 2L
                    if (units < 0 || units > Int.MAX_VALUE) break
                    u += 4 + units.toInt()
                }
                continue
            }
            val op = unit and 0xff
            val a8 = (unit ushr 8) and 0xff
            val a4 = (unit ushr 8) and 0xf
            val b4 = (unit ushr 12) and 0xf
            var dst: Int? = null
            var srcReg: Int? = null
            var field: PanelDexFieldRef? = null
            var ref: PanelDexMethodRef? = null
            var args: List<Int>? = null
            when {
                op == 0x1a -> if (u + 1 < size) dst = a8
                op == 0x1b -> if (u + 2 < size) dst = a8
                op == 0x1c -> if (u + 1 < size) dst = a8
                op == 0x20 || op == 0x23 -> if (u + 1 < size) dst = a4
                op == 0x22 -> if (u + 1 < size) dst = a8
                op in 0x52..0x6d -> if (u + 1 < size) {
                    field = dex.field(dex.u16(insnsOff + (u + 1) * 2))
                    dst = a4
                    srcReg = b4
                }
                op in 0x6e..0x72 -> if (u + 2 < size) {
                    ref = dex.method(dex.u16(insnsOff + (u + 1) * 2))
                    val count = b4
                    val u2 = dex.u16(insnsOff + (u + 2) * 2)
                    val all = listOf(u2 and 0xf, (u2 ushr 4) and 0xf, (u2 ushr 8) and 0xf, (u2 ushr 12) and 0xf, a4)
                    args = all.take(count.coerceIn(0, 5))
                }
                op in 0x74..0x78 -> if (u + 2 < size) {
                    ref = dex.method(dex.u16(insnsOff + (u + 1) * 2))
                    val count = a8
                    val start = dex.u16(insnsOff + (u + 2) * 2)
                    args = (0 until count).map { start + it }
                }
                op == 0x12 -> dst = a4
                op == 0x13 -> if (u + 1 < size) dst = a8
                op == 0x14 -> if (u + 1 < size) dst = a8
                op == 0x0a || op == 0x0b || op == 0x0c || op == 0x0d -> dst = a8
                op == 0x01 || op == 0x04 || op == 0x07 -> {
                    dst = a4
                    srcReg = b4
                }
                op == 0x02 || op == 0x05 || op == 0x08 -> if (u + 1 < size) {
                    dst = a8
                    srcReg = dex.u16(insnsOff + (u + 1) * 2) and 0xff
                }
            }
            out.add(PanelDexInsn(op, dst, srcReg, field, ref, args))
            val width = format.insnWidth[op]
            if (width <= 0) break
            u += width
        }
        return out
    }
}
