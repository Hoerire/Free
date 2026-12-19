package io.github.hoerire.free.logic

/**
 * 通知 key 的去重窗口：同一条通知在窗口期内重复到达时，窗口期内的后续到达不再处理。
 *
 * 每个 key 的最近到达时刻都记在表里；表超过 [MAX_TRACKED_KEYS] 条时清理 [STALE_AFTER_MS] 之前的记录，
 * 通知密集到达时表不会无限增长。
 *
 * @param now 单调时钟的当前时刻（毫秒）；由调用方注入，判定本身不依赖时钟来源。
 */
internal class BubbleDuplicateWindow(private val now: () -> Long) {
    private val seen = LinkedHashMap<String, Long>()

    /** 这条通知的 key 是否在 [DUPLICATE_WINDOW_MS] 内到达过；无论结论如何，本次到达都会被记录。 */
    fun isDuplicate(key: String?): Boolean {
        if (key == null) return false
        val time = now()
        val last = seen.put(key, time)
        if (seen.size > MAX_TRACKED_KEYS) {
            seen.entries.removeAll { time - it.value > STALE_AFTER_MS }
        }
        return last != null && time - last < DUPLICATE_WINDOW_MS
    }

    private companion object {
        /** 判定重复的时间窗口（毫秒）。 */
        const val DUPLICATE_WINDOW_MS = 1_200L
        /** 超过该条数后清理过期记录。 */
        const val MAX_TRACKED_KEYS = 64
        /** 早于该时长的记录视为过期。 */
        const val STALE_AFTER_MS = 30_000L
    }
}
