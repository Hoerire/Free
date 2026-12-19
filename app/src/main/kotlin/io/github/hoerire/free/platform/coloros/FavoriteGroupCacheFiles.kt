package io.github.hoerire.free.platform.coloros

import java.io.File

/**
 * 侧边栏进程内的落盘缓存文件：统一确定缓存目录并原子写入。
 *
 * 目录用侧边栏进程自己的 files/edge_panel（与收藏 XML 同级）。写不进去时返回 null，
 * 缓存自动退化成「不落盘」，不影响面板打开。
 *
 * @param log 排障日志；受「诊断模式」控制。
 */
internal class FavoriteGroupCacheFiles(
    private val log: (Throwable?, () -> String) -> Unit,
) {
    private fun d(throwable: Throwable? = null, message: () -> String) = log(throwable, message)

    /**
     * 落盘缓存目录。
     *
     * 用的是侧边栏进程自己的 files 目录（同一进程内运行，与收藏 XML 同级），
     * 写不进去时返回 null，缓存自动退化成「不落盘」，不影响面板打开。
     */
    fun cacheFile(context: android.content.Context?, name: String): File? = try {
        val files = context?.filesDir ?: return null
        val dir = File(files, "edge_panel")
        if (dir.isDirectory || dir.mkdirs()) File(dir, name) else null
    } catch (t: Throwable) {
        d(t) { "cache dir unavailable" }
        null
    }

    /** 先写临时文件再改名：进程被杀时不会留下半份缓存（Android 上 rename 是原子的）。 */
    fun writeAtomically(file: File, content: String) {
        try {
            val temp = File(file.parentFile, file.name + ".tmp")
            temp.writeText(content)
            if (!temp.renameTo(file)) {
                file.delete()
                if (!temp.renameTo(file)) temp.delete()
            }
        } catch (t: Throwable) {
            d(t) { "cache write fail " + file.name }
        }
    }
}
