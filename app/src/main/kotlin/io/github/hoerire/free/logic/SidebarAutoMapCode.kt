package io.github.hoerire.free.logic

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
