package io.github.hoerire.free.platform.coloros

import java.io.File
import java.io.IOException
import java.util.Properties

/**
 * 侧边栏符号表缓存。
 *
 * 缓存里存的是 DexKit 成员描述符；读回来之前必须逐项校验，否则格式错误会在
 * DexKit 解析阶段变成 Error。键集合也按 kind 精确匹配：多一个少一个都当损坏。
 */
internal object SidebarSymbolCache {
    private const val MAX_BYTES = 16_384L
    private const val IDENTITY_KEY = "identity"
    private const val SHADOW_KIND = "shadowKind"
    private const val BLUR_KIND = "blurKind"

    private val alwaysKeys =
        setOf("resource", "landscape", "portrait", "hover", "unit", SHADOW_KIND, BLUR_KIND)

    /** kind → 该 kind 额外要求的键；表里没有的 kind 一律视为损坏。 */
    private val shadowVariants =
        mapOf(
            "available" to setOf("shadowSetup", "shadowUpdate"),
            "unavailable" to emptySet(),
        )
    private val blurVariants =
        mapOf(
            "platform" to setOf("blurAttach", "blurUpdate", "blurClose"),
            "platform-default" to setOf("blurAttach", "blurUpdate", "blurClose"),
            "legacy" to setOf("blurAttach", "blurUpdate", "blurSupports"),
            "unavailable" to emptySet(),
        )

    /** 只有这两个键指向字段，其余都是方法。 */
    private val fieldKeys = setOf("resource", "unit")

    private const val OBJECT_TYPE = "L[A-Za-z0-9_/$]+;"
    private const val TYPE = "\\[*(?:[ZBCSIJFD]|$OBJECT_TYPE)"
    private val fieldFormat = Regex("$OBJECT_TYPE->[A-Za-z0-9_$]+:$TYPE")
    private val methodFormat = Regex("$OBJECT_TYPE->[A-Za-z0-9_$]+\\((?:$TYPE)*\\)(?:V|$TYPE)")

    fun read(file: File, identity: String): Map<String, String>? {
        if (!file.isFile || file.length() > MAX_BYTES) return null
        val properties = Properties()
        try {
            file.inputStream().use(properties::load)
        } catch (_: IllegalArgumentException) {
            return null
        }
        if (properties.remove(IDENTITY_KEY) != identity) return null
        val symbols = properties.stringPropertyNames().associateWith(properties::getProperty)
        val expected = requiredKeys(symbols) ?: return null
        if (symbols.keys != expected) return null
        val valid = symbols.all { (key, value) -> isKindKey(key) || matchesFormat(key, value) }
        return if (valid) symbols else null
    }

    fun write(file: File, identity: String, symbols: Map<String, String>) {
        val directory = checkNotNull(file.parentFile)
        if (!directory.isDirectory && !directory.mkdirs()) {
            throw IOException("SIDEBAR_CACHE_DIRECTORY_FAILED")
        }
        val temporary = File.createTempFile("sidebar-", ".tmp", directory)
        try {
            val properties = Properties()
            properties.putAll(symbols)
            properties.setProperty(IDENTITY_KEY, identity)
            temporary.outputStream().use { properties.store(it, null) }
            if (!temporary.renameTo(file)) throw IOException("SIDEBAR_CACHE_RENAME_FAILED")
        } finally {
            if (temporary.exists() && !temporary.delete()) {
                throw IOException("SIDEBAR_CACHE_CLEANUP_FAILED")
            }
        }
    }

    private fun requiredKeys(symbols: Map<String, String>): Set<String>? {
        val shadow = shadowVariants[symbols[SHADOW_KIND]] ?: return null
        val blur = blurVariants[symbols[BLUR_KIND]] ?: return null
        return alwaysKeys + shadow + blur
    }

    private fun isKindKey(key: String): Boolean = key == SHADOW_KIND || key == BLUR_KIND

    private fun matchesFormat(key: String, value: String): Boolean =
        (if (key in fieldKeys) fieldFormat else methodFormat).matches(value)
}
