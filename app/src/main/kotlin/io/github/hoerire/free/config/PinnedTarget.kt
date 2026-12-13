package io.github.hoerire.free.config

import java.util.Base64

/** 固定项只记身份、不存可执行 Intent；侧栏目标每次都要按该用户的实时目录重新解析。 */
internal sealed interface PinnedTarget {
    data class App(val packageName: String, val className: String) : PinnedTarget
    data class Sidebar(val kind: Kind, val alias: String, val userId: Int) : PinnedTarget
    enum class Kind { Tool, Shortcut, AppEntry, CloneApp }
}

/**
 * 固定项的落盘编解码。
 *
 * 线上格式是老版本就定下的契约（`标签|userId|Base64URL(alias)`，应用项 `A|包名/类名`），
 * 重写时只换实现，不动字节：解析一律做规范写法校验——解出来的值重新编码必须与原文逐字相同，
 * 否则当脏数据丢掉（前导零、多余填充、未知标签都在这一道被挡掉）。
 */
internal object PinnedTargetCodec {
    private const val MAX_TEXT = 16_384
    private const val MAX_PART = 1_024
    private const val MAX_USER_ID = 21_474
    private const val FIELD = '|'

    private val packageShape = Regex("[A-Za-z_][A-Za-z0-9_]*(\\.[A-Za-z_][A-Za-z0-9_]*)*")
    private val classShape = Regex("[A-Za-z_$][A-Za-z0-9_$]*(\\.[A-Za-z_$][A-Za-z0-9_$]*)*")
    private val urlEncoder = Base64.getUrlEncoder().withoutPadding()
    private val urlDecoder = Base64.getUrlDecoder()

    /** 标签 ⇄ Kind 只有这一张表：新增类型改这里，编码解码不会各写一份。 */
    private enum class Tag(val mark: String, val kind: PinnedTarget.Kind) {
        Tool("T", PinnedTarget.Kind.Tool),
        Shortcut("S", PinnedTarget.Kind.Shortcut),
        Entry("N", PinnedTarget.Kind.AppEntry),
        Clone("C", PinnedTarget.Kind.CloneApp);

        companion object {
            fun of(mark: String): Tag? = entries.firstOrNull { it.mark == mark }
            fun of(kind: PinnedTarget.Kind): Tag = entries.first { it.kind == kind }
        }
    }

    fun encode(target: PinnedTarget): String = when (target) {
        is PinnedTarget.App -> APP_MARK + FIELD + target.packageName + "/" + target.className
        is PinnedTarget.Sidebar ->
            buildString {
                append(Tag.of(target.kind).mark).append(FIELD)
                append(target.userId).append(FIELD)
                append(urlEncoder.encodeToString(target.alias.toByteArray(Charsets.UTF_8)))
            }
    }

    fun decode(value: String): PinnedTarget? {
        if (value.length > MAX_TEXT) return null
        val fields = value.split(FIELD)
        return when (fields.size) {
            2 -> if (fields[0] == APP_MARK) decodeApp(fields[1]) else null
            3 -> decodeSidebar(fields)
            else -> null
        }
    }

    fun decodeApp(value: String): PinnedTarget.App? {
        if (value.length > MAX_PART) return null
        val parts = value.split('/')
        if (parts.size != 2 || !packageShape.matches(parts[0])) return null
        val qualified = if (parts[1].isEmpty() || parts[1][0] != '.') parts[1] else parts[0] + parts[1]
        if (!classShape.matches(qualified)) return null
        return PinnedTarget.App(parts[0], qualified)
    }

    fun decodeList(value: String): List<PinnedTarget> {
        if (value.length > MAX_TEXT) return emptyList()
        return normalize(value.lines().mapNotNull(::decode))
    }

    fun decodeLegacy(value: String): List<PinnedTarget> {
        if (value.length > MAX_TEXT) return emptyList()
        return normalize(value.lines().map(String::trim).mapNotNull(::decodeApp))
    }

    /** 去重 + 规范化 + 截断；顺序按调用方给的保留。 */
    fun normalize(targets: List<PinnedTarget>): List<PinnedTarget> =
        targets.mapNotNull { decode(encode(it)) }.distinct().take(ModulePreferences.MAX_PINNED_APPS)

    fun encodeList(targets: List<PinnedTarget>): String =
        normalize(targets).joinToString("\n") { encode(it) }

    private fun decodeSidebar(fields: List<String>): PinnedTarget? {
        val kind = Tag.of(fields[0])?.kind ?: return null
        val userId = fields[1].toIntOrNull() ?: return null
        if (userId !in 0..MAX_USER_ID || fields[1] != userId.toString()) return null
        val alias = decodeAlias(fields[2]) ?: return null
        val target = PinnedTarget.Sidebar(kind, alias, userId)
        return target.takeIf { encode(it) == fields.joinToString(FIELD.toString()) }
    }

    private fun decodeAlias(text: String): String? {
        if (text.length > MAX_PART * 2) return null
        val raw = try {
            urlDecoder.decode(text)
        } catch (_: IllegalArgumentException) {
            return null
        }
        if (raw.size > MAX_PART) return null
        val alias = String(raw, Charsets.UTF_8)
        if (alias.isEmpty() || alias.length > MAX_PART) return null
        if (alias.any { it.isISOControl() }) return null
        return alias
    }

    private const val APP_MARK = "A"
}
