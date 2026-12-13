package io.github.hoerire.free.platform.coloros

import java.io.File
import java.io.InterruptedIOException
import java.security.MessageDigest

/**
 * APK 内容指纹：文件流的 SHA-256 前面挂上规则版本。
 *
 * 规则版本一变，旧缓存自然失效；中断（用户切走 / 进程回收）直接抛
 * [InterruptedIOException]，让调用方按取消处理而不是拿到半截哈希。
 */
internal object DexApkIdentity {
    private const val CHUNK_BYTES = 64 * 1024
    private const val CANCELLED = "DEX_APK_HASH_CANCELLED"
    private const val HEX = "0123456789abcdef"

    fun compute(apk: File, ruleVersion: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        apk.inputStream().buffered().use { stream ->
            val chunk = ByteArray(CHUNK_BYTES)
            while (true) {
                ensureNotCancelled()
                val read = stream.read(chunk)
                if (read < 0) break
                digest.update(chunk, 0, read)
            }
        }
        return ruleVersion + ":" + digest.digest().toHex()
    }

    private fun ensureNotCancelled() {
        if (Thread.currentThread().isInterrupted) throw InterruptedIOException(CANCELLED)
    }

    private fun ByteArray.toHex(): String {
        val text = StringBuilder(size * 2)
        for (byte in this) {
            val value = byte.toInt() and 0xFF
            text.append(HEX[value ushr 4]).append(HEX[value and 0x0F])
        }
        return text.toString()
    }
}
