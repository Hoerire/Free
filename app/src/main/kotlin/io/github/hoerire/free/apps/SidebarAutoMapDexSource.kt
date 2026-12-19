package io.github.hoerire.free.apps

import io.github.hoerire.free.logic.SidebarAutoMapDex.AutoMapException
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipFile

/**
 * 侧边栏 APK 的 dex 读取：按 classes.dex、classes2.dex … 的顺序从侧边栏 APK 取出 dex 字节。
 *
 * 读取设上限：最多读取 MAX_DEX_FILES 个 dex，单个 APK 的 dex 总字节数超过 MAX_DEX_BYTES 时以
 * DEX_TOO_LARGE 结束本次读取。不设上限时，异常 APK 会无界占用侧边栏进程的内存。
 */
internal object SidebarAutoMapDexSource {
    private const val MAX_DEX_BYTES = DexAutoMapConstants.MAX_DEX_BYTES
    private const val MAX_DEX_FILES = DexAutoMapConstants.MAX_DEX_FILES

    /** 读取一个 APK 里全部 dex 的字节；APK 打不开或条目读取失败时抛出异常，由调用方记录诊断。 */
    fun readDexEntries(path: String): List<ByteArray> {
        val result = ArrayList<ByteArray>()
        ZipFile(File(path)).use { zip ->
            val entries =
                zip.entries().asSequence()
                    .filter { entry ->
                        !entry.isDirectory && DexAutoMapConstants.DEX_ENTRY.matches(entry.name)
                    }
                    .sortedBy { entry -> DexAutoMapConstants.dexOrder(entry.name) }
                    .take(MAX_DEX_FILES)
                    .toList()
            for (entry in entries) {
                zip.getInputStream(entry).use { input ->
                    val output = ByteArrayOutputStream(entry.size.coerceAtLeast(0L).coerceAtMost(8L * 1024 * 1024).toInt())
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        total += read
                        if (total > MAX_DEX_BYTES) throw AutoMapException("DEX_TOO_LARGE")
                        output.write(buffer, 0, read)
                    }
                    result.add(output.toByteArray())
                }
            }
        }
        return result
    }
}
