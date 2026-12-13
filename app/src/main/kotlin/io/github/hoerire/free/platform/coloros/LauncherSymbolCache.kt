package io.github.hoerire.free.platform.coloros

import java.io.File
import java.io.IOException

/**
 * 桌面符号的落盘缓存。
 *
 * 缓存内容绑定两个前提：APK 内容（[DexApkIdentity]）与查询规则版本。任一变化都会让旧文件失效，
 * 因此只存符号名，不存任何反射对象。I/O 由调用方放到后台线程执行。
 */
internal object LauncherSymbolCache {
    private const val MAX_FILE_BYTES = 4096L
    private const val FIELD_COUNT = 6
    private val symbolName = Regex("[A-Za-z_$][A-Za-z0-9_$.]*")

    fun identity(apk: File): String = DexApkIdentity.compute(apk, LauncherDexQuery.RULE_VERSION)

    fun read(file: File, identity: String): LauncherDexQuery.Symbols? {
        if (!file.isFile || file.length() > MAX_FILE_BYTES) return null
        val rows = file.readLines()
        if (rows.size != FIELD_COUNT) return null
        if (rows[0] != identity) return null
        val fields = rows.subList(1, FIELD_COUNT)
        if (fields.any { !symbolName.matches(it) }) return null
        return LauncherDexQuery.Symbols(fields[0], fields[1], fields[2], fields[3], fields[4])
    }

    fun write(file: File, identity: String, symbols: LauncherDexQuery.Symbols) {
        val directory = file.parentFile ?: throw IOException("LAUNCHER_CACHE_DIRECTORY_MISSING")
        if (!directory.isDirectory && !directory.mkdirs()) {
            throw IOException("LAUNCHER_CACHE_DIRECTORY_FAILED")
        }
        // 先写临时文件再改名：中途失败不会留下半截缓存。
        val staging = File.createTempFile("launcher-", ".tmp", directory)
        try {
            staging.writeText(encode(identity, symbols).joinToString("\n"))
            if (!staging.renameTo(file)) throw IOException("LAUNCHER_CACHE_RENAME_FAILED")
        } finally {
            if (staging.exists() && !staging.delete()) throw IOException("LAUNCHER_CACHE_CLEANUP_FAILED")
        }
    }

    /** 行序即落盘格式：首行身份，其后依次是 className、inputMethod、monitorField、wrapperClass、pilferMethod。 */
    private fun encode(identity: String, symbols: LauncherDexQuery.Symbols): List<String> =
        listOf(
            identity,
            symbols.className,
            symbols.inputMethod,
            symbols.monitorField,
            symbols.wrapperClass,
            symbols.pilferMethod,
        )
}
