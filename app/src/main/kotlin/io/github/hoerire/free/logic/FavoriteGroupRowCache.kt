package io.github.hoerire.free.logic

/** 落盘的一行描述：分组标题，或带所属分组的条目别名。 */
internal sealed class FavoriteRowLine {
    /** 分组标题：显示文本，以及落盘时条目的 viewType 枚举名（未记录为空串）。 */
    data class Title(val text: String, val viewType: String) : FavoriteRowLine()

    /**
     * 条目别名。[favorite] 为 true 表示属于收藏段：收藏段缺任何一条都会让面板缺图标，
     * 因此还原时构造失败即整份作废；最近段对应的应用可能已卸载，允许个别缺失。
     */
    data class Entry(val alias: String, val favorite: Boolean) : FavoriteRowLine()
}

/** 落盘行结果的解码结论：已过期（带过期时长）或有效（带逐行描述）。 */
internal sealed class FavoriteRowsDecode {
    data class Expired(val ageMs: Long) : FavoriteRowsDecode()
    data class Valid(val lines: List<FavoriteRowLine>) : FavoriteRowsDecode()
}

/**
 * 行结果的落盘格式：首行文件头，次行保存时间（毫秒），其余每行一条描述。
 *
 * 标题行记为 T、文本、viewType 枚举名三段；条目行记为 F 或 R 与 alias 两段，各段以制表符分隔。
 * 收藏段与最近段按标题文本切段：只有文本含「最近」的标题之后才是最近段，收藏段缺失时也不会记错分段。
 */
internal object FavoriteGroupRowCache {
    const val HEADER = "free-panel-rows-v1"

    /** 落盘结果的最长可用期（毫秒）：超过后不再拿它上屏，由后台重算覆盖。 */
    const val TTL_MS = 7L * 24 * 60 * 60 * 1000

    /** 还原结果的最少行数：少于该值说明缓存不完整，不采用。 */
    const val MIN_ROWS = 3

    /** 完整的落盘内容。 */
    fun fileContent(savedAt: Long, body: String): String = HEADER + "\n" + savedAt + "\n" + body

    /**
     * 解码落盘内容。文件头不符、行数不足或保存时间无法解析时返回 null；
     * 保存时间超出 [TTL_MS] 返回 [FavoriteRowsDecode.Expired]；无法识别的行跳过。
     */
    fun decode(lines: List<String>, now: Long): FavoriteRowsDecode? {
        if (lines.size < 3 || lines[0] != HEADER) return null
        val savedAt = lines[1].toLongOrNull() ?: return null
        val ageMs = now - savedAt
        if (ageMs > TTL_MS) return FavoriteRowsDecode.Expired(ageMs)
        val out = ArrayList<FavoriteRowLine>(lines.size - 2)
        for (index in 2 until lines.size) {
            val line = lines[index]
            val separator = line.indexOf('\t')
            if (separator <= 0) continue
            val value = line.substring(separator + 1)
            when (line.substring(0, separator)) {
                "T" -> {
                    val parts = value.split('\t')
                    val viewType = if (parts.size > 1) parts[1] else ""
                    out.add(FavoriteRowLine.Title(parts[0], viewType))
                }
                "F" -> out.add(FavoriteRowLine.Entry(value, favorite = true))
                "R" -> out.add(FavoriteRowLine.Entry(value, favorite = false))
            }
        }
        return FavoriteRowsDecode.Valid(out)
    }
}

/** 按行顺序生成落盘描述；条目所属的分段由它前面最近一次出现的标题决定。 */
internal class FavoriteRowsEncoder {
    private val lines = ArrayList<FavoriteRowLine>()
    private var favorite = true

    fun addTitle(text: String, viewType: String) {
        lines.add(FavoriteRowLine.Title(text, viewType))
        favorite = !FavoriteGroupTitles.startsRecent(text)
    }

    fun addEntry(alias: String) {
        lines.add(FavoriteRowLine.Entry(alias, favorite))
    }

    /** 除文件头与保存时间之外的正文。 */
    fun encode(): String =
        lines.joinToString("\n") { line ->
            when (line) {
                is FavoriteRowLine.Title -> "T\t" + line.text + "\t" + line.viewType
                is FavoriteRowLine.Entry -> (if (line.favorite) "F" else "R") + "\t" + line.alias
            }
        }
}
