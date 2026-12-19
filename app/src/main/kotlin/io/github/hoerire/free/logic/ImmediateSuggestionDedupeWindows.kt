package io.github.hoerire.free.logic

/**
 * 「文件保存」建议的去重窗口：同一路径在 [DEDUPE_WINDOW_MS] 内再次到达时不再弹出。
 *
 * 每个通过去重的路径都会被记录，记录先于其后的条件（MT管理器是否安装）判断：
 * 没有安装 MT管理器时的到达同样占用窗口，随后同一路径的到达按重复处理。
 *
 * @param now 单调时钟的当前时刻（毫秒）；由调用方注入，判定本身不依赖时钟来源。
 */
internal class ImmediateSuggestionFileSaveDedupe(private val now: () -> Long) {
    private var lastPath: String? = null
    private var lastAcceptedAt = 0L

    /** 这条路径是否可以弹出；可以弹出时记录路径与时刻，判为重复时不改动记录。 */
    fun accepts(path: String): Boolean {
        val time = now()
        if (path == lastPath && time - lastAcceptedAt < DEDUPE_WINDOW_MS) return false
        lastPath = path
        lastAcceptedAt = time
        return true
    }

    private companion object {
        /** 同一路径重复到达仍判为重复的时间窗（毫秒）。 */
        const val DEDUPE_WINDOW_MS = 2_500L
    }
}

/**
 * 「复制内容」建议的整批去重窗口：system_server 广播与本进程监听两条来路共用。
 *
 * 同一批结果在 [DEDUPE_WINDOW_MS] 内再次到达时判为重复。只有 [markShown] 刷新窗口，
 * 判为重复的到达不延长窗口。
 *
 * @param now 单调时钟的当前时刻（毫秒）；由调用方注入，判定本身不依赖时钟来源。
 */
internal class ImmediateSuggestionClipboardDedupe(private val now: () -> Long) {
    private var lastSignature: String? = null
    private var lastShownAt = 0L

    /**
     * 这一批是不是刚刚已经弹过。
     * 空签名不参与去重；时钟只在签名与上一批相同时读取。
     */
    fun isDuplicate(signature: String): Boolean =
        signature.isNotEmpty() &&
            signature == lastSignature &&
            now() - lastShownAt < DEDUPE_WINDOW_MS

    /** 记录这一批已经弹出，从此刻起计算去重窗口。 */
    fun markShown(signature: String) {
        lastSignature = signature
        lastShownAt = now()
    }

    private companion object {
        /** 同一批结果重复到达仍判为重复的时间窗（毫秒）。 */
        const val DEDUPE_WINDOW_MS = 2_500L
    }
}
