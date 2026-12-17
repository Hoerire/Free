package io.github.hoerire.free.bubble

/**
 * 音乐播放器通知识别与常驻滚动去重（纯逻辑，可单测）。
 *
 * 状态栏滚动对常驻通知默认“同一条 key 只滚一次”，避免前台服务/下载等每秒刷新
 * 反复滚动；音乐播放器是例外：切歌时同一条通知 key 会更新标题/歌手，需要允许
 * 每首新歌再滚一次，而同曲的播放进度/状态刷新不能重复触发。
 */
internal object MusicNotificationPolicy {
    private val KNOWN_MUSIC_PACKAGES: Set<String> =
        setOf(
            "com.netease.cloudmusic",
            "com.tencent.qqmusic",
            "com.kugou.android",
            "cn.kuwo.player",
            "com.luna.music",
            "com.ximalaya.ting.android",
            "com.apple.android.music",
            "com.spotify.music",
            "com.google.android.apps.youtube.music",
            "com.heytap.music",
            "com.oppo.music",
            "com.miui.player",
            "com.huawei.music",
            "com.samsung.android.music",
            "com.amazon.mp3",
            "com.soundcloud.android",
            "com.deezer.android",
            "com.pandora.android",
        )

    /**
     * 按系统通知语义优先识别音乐播放器通知：
     * 1. category=transport（MediaStyle 标准类别）；
     * 2. extras 带 mediaSession token（Notification.EXTRA_MEDIA_SESSION）；
     * 3. extras 模板为 MediaStyle；
     * 4. 包名兜底（主流音乐 App 包名/包名关键词）。
     */
    fun isMusic(
        packageName: String?,
        category: String?,
        template: String?,
        hasMediaSession: Boolean,
    ): Boolean {
        if (category?.equals("transport", ignoreCase = true) == true) return true
        if (hasMediaSession) return true
        if (!template.isNullOrEmpty() && template.contains("MediaStyle", ignoreCase = true)) {
            return true
        }
        val pkg = packageName?.trim()?.lowercase().orEmpty()
        if (pkg.isEmpty()) return false
        if (pkg in KNOWN_MUSIC_PACKAGES) return true
        return pkg.contains("music") ||
            pkg.contains("kugou") ||
            pkg.contains("kuwo") ||
            pkg.contains("ximalaya") ||
            pkg.contains("qingting")
    }
}

/**
 * 常驻/音乐通知的滚动准入控制。
 *
 * - 普通通知：总是允许（不参与去重）；
 * - 常驻非音乐通知：同一 key 只允许第一次；
 * - 音乐通知（无论是否标记常驻）：同 key 第一次允许；之后只有内容指纹变化
 *   （切歌）才再允许一次，同曲的重复/进度刷新一律跳过。
 */
internal class StatusTickerRepeatGate(
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
) {
    private data class Record(val music: Boolean, val contentKey: String)

    private val records = LinkedHashMap<String, Record>()
    private val capacity = maxEntries.coerceAtLeast(1)

    @Synchronized
    fun allow(
        key: String,
        persistent: Boolean,
        music: Boolean,
        contentKey: String,
    ): Boolean {
        if (!persistent && !music) return true
        val previous = records[key]
        if (previous == null) {
            remember(key, Record(music, if (music) contentKey else ""))
            return true
        }
        if (!music) return false
        if (previous.music && previous.contentKey == contentKey) return false
        remember(key, Record(true, contentKey))
        return true
    }

    @Synchronized
    fun clear() {
        records.clear()
    }

    private fun remember(key: String, record: Record) {
        records.remove(key)
        records[key] = record
        while (records.size > capacity) {
            val oldest = records.keys.firstOrNull() ?: break
            records.remove(oldest)
        }
    }

    companion object {
        const val DEFAULT_MAX_ENTRIES = 128
    }
}
