package io.github.hoerire.free.bubble

import android.graphics.drawable.Drawable
import android.service.notification.StatusBarNotification
import io.github.hoerire.free.config.StatusTickerIconMode
import kotlin.math.floor

/**
 * 一条等待滚动或正在滚动的通知：身份、文案、图标与显示参数。
 *
 * 排队期间各项原样保留，接续显示时与到达时一致；设置变更时只替换图标样式这一项。
 */
internal data class StatusTickerItem(
    val identity: BubbleIdentity,
    val text: String,
    val icon: Drawable?,
    val rounds: Int,
    val speed: Int,
    val iconMode: StatusTickerIconMode,
    val dwellSeconds: Int,
    val notification: StatusBarNotification?,
) {
    val key: String? get() = identity.notificationKey
}

/** 屏幕中点到状态栏宿主的坐标换算，不依赖摄像头挖孔或左侧图标组宽度。 */
internal object StatusTickerBounds {
    fun rightBoundary(screenLeft: Int, screenWidth: Int, hostLeft: Int): Int =
        Math.max(0, screenLeft + Math.max(0, screenWidth) / 2 - hostLeft)

    /** 两个屏幕坐标矩形是否相交（无效矩形一律视为不相交）。 */
    fun overlaps(
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
        otherLeft: Int,
        otherTop: Int,
        otherRight: Int,
        otherBottom: Int,
    ): Boolean {
        if (right <= left || bottom <= top || otherRight <= otherLeft || otherBottom <= otherTop) {
            return false
        }
        return left < otherRight && otherLeft < right && top < otherBottom && otherTop < bottom
    }

    /**
     * 流体云是否真的盖住短消息「文字实际绘制区域」。
     *
     * 滚动通知视口一直延伸到屏幕中点（用于长消息滚动），但短消息是左对齐静态显示的：
     * 文字只占 [tickerScreenLeft + textStartOffset, + textWidth] 这一小段。
     * 流体云胶囊即使落在视口右侧空白区、没有碰到任何文字，也不该强制短消息滚动。
     *
     * @param tickerScreenLeft 滚动通知（overlay）屏幕左坐标
     * @param tickerScreenTop 滚动通知屏幕顶坐标
     * @param tickerScreenHeight 滚动通知行高
     * @param textStartOffset 文字起点相对滚动通知左沿的偏移（含 ticker 左内边距与图标槽）
     * @param textWidth 文字绘制宽度（paint measureText 的结果，不含内边距）
     */
    fun coversShortText(
        tickerScreenLeft: Int,
        tickerScreenTop: Int,
        tickerScreenHeight: Int,
        textStartOffset: Int,
        textWidth: Float,
        cloudLeft: Int,
        cloudTop: Int,
        cloudRight: Int,
        cloudBottom: Int,
    ): Boolean {
        if (textWidth <= 0f || tickerScreenHeight <= 0) return false
        val left = tickerScreenLeft + textStartOffset
        val right = left + kotlin.math.ceil(textWidth.toDouble()).toInt()
        return overlaps(
            left,
            tickerScreenTop,
            right,
            tickerScreenTop + tickerScreenHeight,
            cloudLeft,
            cloudTop,
            cloudRight,
            cloudBottom,
        )
    }
}

/**
 * 滚动通知的文案拼装（纯函数，可单测）。
 *
 * 应用身份由滚动通知左侧的图标表达，文字只含标题与正文；正文中重复标题时去掉该段。
 * 微信多条通知的形式为：
 *   title = "无渡"，text = "[5条]无渡: 8888"
 * 因此先去掉开头的「[5条]」计数标记，再处理重复的会话名。
 */
internal object StatusTickerText {

    /** 开头的计数标记：[5条] / (5条) / （5条）。 */
    private val COUNT_MARKER = Regex("^[\\[(（]\\s*\\d+\\s*条\\s*[\\])）]\\s*")

    fun compose(title: String, body: String): String {
        val cleanTitle = title.trim()
        val cleanBody = stripRepeatedTitle(cleanTitle, body.trim())
        return buildString {
            if (cleanTitle.isNotEmpty()) append(cleanTitle)
            if (cleanBody.isNotEmpty()) {
                if (isNotEmpty()) append(' ')
                append(cleanBody)
            }
        }
    }

    /**
     * 去掉正文开头重复的会话名；开头的计数标记会保留下来（"无渡 [5条] 8888"）。
     *
     * 仅当「名字 + 分隔符 + 仍有内容」时剥离，避免整段正文被去掉。
     * 标题带计数后缀（"无渡 [3条]"）时，还会拿标题的第一个词当候选。
     */
    fun stripRepeatedTitle(title: String, body: String): String {
        if (title.isEmpty() || body.isEmpty()) return body
        val marker = COUNT_MARKER.find(body)?.value?.trim().orEmpty()
        val rest = if (marker.isEmpty()) body else body.substring(marker.length).trimStart()
        val stripped = stripTitlePrefix(title, rest)
        return when {
            marker.isEmpty() -> stripped
            // 未剥离任何内容：原文原样返回，不在标记后插入空格
            stripped.length == rest.length -> body
            stripped.isEmpty() -> body
            else -> marker + " " + stripped
        }
    }

    private fun stripTitlePrefix(title: String, body: String): String {
        val candidates =
            buildList {
                add(title)
                add(
                    title.substringBefore(' ')
                        .substringBefore('·')
                        .substringBefore('：')
                        .substringBefore(':')
                        .trim(),
                )
            }.filter { it.isNotEmpty() }.distinct().sortedByDescending { it.length }
        for (candidate in candidates) {
            if (body.length <= candidate.length) continue
            if (!body.startsWith(candidate)) continue
            val rest = body.substring(candidate.length).trimStart()
            if (rest.isEmpty()) continue
            if (rest[0] !in SEPARATORS) continue
            val stripped = rest.substring(1).trimStart()
            if (stripped.isNotEmpty()) return stripped
        }
        return body
    }

    private val SEPARATORS = charArrayOf(':', '：', '·', '-', '—', '，', ',')
}

/**
 * 音乐播放器通知识别与常驻滚动去重（纯逻辑，可单测）。
 *
 * 滚动通知对常驻通知默认“同一条 key 只滚一次”，避免前台服务/下载等每秒刷新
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

/**
 * 状态栏横向滚动通知的纯数值逻辑：文本宽度、位移推进与轮次收场判定。
 *
 * 这里刻意不涉及 `android.graphics.*` 与任何 View，只做浮点数的输入输出，
 * 这样速度换算和边界夹取可以在 JVM 单测里直接验证；真正的绘制与动画留在
 * `StatusScrollOverlay`。
 *
 * 坐标约定：位移 `0` 表示文本左缘贴着可视区左沿（一进场就铺满可见），
 * 向左滚动时位移为负，`-textWidth` 表示文本右缘刚好滑出可视区左沿。
 */
internal object HorizontalTickerMotion {
    /** 只有文本真的比可视区宽才滚；等宽或更短时保持静态左对齐。 */
    fun shouldScroll(textWidth: Float, contentWidth: Float): Boolean =
        shouldScroll(textWidth, contentWidth, fluidCloudCovers = false)

    /**
     * 带流体云遮挡的滚动判定。
     *
     * 正常短消息仍按屏幕中点（可视宽度）判断：够短就不滚，保持静态左对齐。
     * 但流体云胶囊盖住滚动区域时，短消息也必须滚动，否则文字会被胶囊遮住。
     */
    fun shouldScroll(
        textWidth: Float,
        contentWidth: Float,
        fluidCloudCovers: Boolean,
    ): Boolean {
        if (contentWidth <= 0f || textWidth <= 0f) return false
        return fluidCloudCovers || textWidth > contentWidth
    }

    /**
     * 一帧里推进的位移：从 `0`（铺满可见）向 `-textWidth`（整条滑出）推进，
     * 速度恒定为 [pxPerSecond]，与文本长度无关。
     *
     * 返回值只会前进不会后退；越过终点后停在终点，由调用方判定轮次。
     */
    fun advanceOffset(
        offset: Float,
        elapsedMs: Long,
        pxPerSecond: Float,
        textWidth: Float,
    ): Float {
        val end = -Math.max(0f, textWidth)
        val step = if (elapsedMs <= 0L) 0f else pxPerSecond * (elapsedMs / 1000f)
        val next = offset - step
        if (next <= end) return end
        return Math.min(0f, next)
    }

    /**
     * 单帧最多推进这么多毫秒。
     *
     * 主线程被拖慢时（通知刷新、状态栏重建、转场），真实帧间隔会突然变成 100ms 以上。
     * 按真实间隔「补帧」会一次性补齐积压的位移，视觉跳变更明显；
     * 因此超过预算的部分直接丢弃。
     */
    const val MAX_STEP_MS = 50L

    /** 一帧实际用来推进的时长：真实间隔超过预算时只按预算走。 */
    fun stepBudgetMs(elapsedMs: Long): Long =
        if (elapsedMs <= 0L) 0L else Math.min(elapsedMs, MAX_STEP_MS)

    /** 把位移夹在「起点 0」与「终点 `-textWidth`」之间。 */
    fun clampOffset(offset: Float, textWidth: Float): Float {
        if (textWidth <= 0f) return 0f
        return Math.max(-textWidth, Math.min(0f, offset))
    }

    /** 一轮滚完后是否该收场：[completedRounds] 达到 [displayRounds] 即结束。 */
    fun isFinished(completedRounds: Int, displayRounds: Int): Boolean {
        return completedRounds >= displayRounds
    }

    /** 两端渐隐的最大宽度：不超过可视宽度的 1/2，窄屏上也不会整条变淡。 */
    fun maxEdgeFade(contentWidth: Float, requested: Float): Float {
        if (contentWidth <= 0f || requested <= 0f) return 0f
        return Math.min(requested, contentWidth / 2f)
    }

    /**
     * 左端渐隐宽度：文本已经滚出去多少（`-offset`），最多 [maxFade]。
     *
     * 起点 `offset = 0` 时为 0：首个字符出现时不应带渐隐；
     * 文字向左滚动时边缘渐隐才逐步显现（10dp 在默认速度下约 0.4s 达到满宽），
     * 不会出现「刚进场就有一块发白」的突兀感。
     */
    fun leftFadeWidth(offset: Float, contentWidth: Float, maxFade: Float): Float {
        val cap = maxEdgeFade(contentWidth, maxFade)
        if (cap <= 0f) return 0f
        return Math.min(cap, Math.max(0f, -offset))
    }

    /**
     * 右端渐隐宽度：还有多少文本伸出可视区右侧，最多 [maxFade]。
     *
     * 滚到末尾时这一项自然收窄到 0，最后一段文字不会在右缘提前变淡。
     */
    fun rightFadeWidth(
        offset: Float,
        contentWidth: Float,
        textWidth: Float,
        maxFade: Float,
    ): Float {
        val cap = maxEdgeFade(contentWidth, maxFade)
        if (cap <= 0f) return 0f
        val beyond = textWidth + offset - contentWidth
        return Math.min(cap, Math.max(0f, beyond))
    }

    /**
     * 渐隐遮罩的四个颜色位置（0..1，相对可视宽度）。
     *
     * 依次是：可视区左沿、左端渐隐结束、右端渐隐开始、可视区右沿。
     * 两段渐隐重叠时各让一半，保证位置单调，LinearGradient 不会报错。
     */
    fun fadeStopOffsets(contentWidth: Float, leftFade: Float, rightFade: Float): FloatArray {
        if (contentWidth <= 0f) return floatArrayOf(0f, 0f, 1f, 1f)
        val left = (leftFade / contentWidth).coerceIn(0f, 0.5f)
        val right = (1f - rightFade / contentWidth).coerceIn(0.5f, 1f)
        return floatArrayOf(0f, left, right, 1f)
    }
}

/**
 * 滚动文字的位图切片。
 *
 * 整条文字预渲染成若干片，每片不超过 [TILE_PX] 宽：滚动时每帧只绘制可见的切片，
 * 超长通知无需退回逐帧字形排版——后者是超长文本偶发卡顿的来源。
 *
 * 纯数学，不碰 Bitmap/Canvas，切法与可见范围可以在 JVM 单测里直接验证。
 */
internal object TextRasterTiles {
    /** 单片宽度：1024px 的内存与纹理开销都很小，一屏最多画两三片。 */
    const val TILE_PX = 1024

    /**
     * 最多切这么多片（约 24k px，一千多个汉字）。
     *
     * 更长的通知退回逐帧绘制：该长度极少见，无需为其常驻几十 MB 位图。
     */
    const val MAX_TILES = 24

    /** 整条文字要预渲染的总宽度（含左右各一个像素的余量）。 */
    fun rasterWidth(textWidth: Float): Int =
        if (textWidth <= 0f) 0 else (textWidth + 2f).toInt().coerceAtLeast(1)

    /** 整条文字切成几片；超过上限返回 0（调用方退回逐帧绘制）。 */
    fun tileCount(textWidth: Float): Int {
        val total = rasterWidth(textWidth)
        if (total <= 0 || total > TILE_PX * MAX_TILES) return 0
        return (total + TILE_PX - 1) / TILE_PX
    }

    /** 第 [index] 片的宽度（最后一片可能更窄）。 */
    fun tileWidth(textWidth: Float, index: Int): Int {
        if (index < 0) return 0
        return (rasterWidth(textWidth) - index * TILE_PX).coerceIn(0, TILE_PX)
    }

    /**
     * 与可视区 [viewLeft, viewRight) 相交的切片下标范围。
     *
     * [baseX] 是第 0 片的左缘（文字起点 + 当前滚动位移）。
     * 返回空范围表示这一帧没有任何一片需要画。
     */
    fun visibleTiles(baseX: Float, viewLeft: Float, viewRight: Float, count: Int): IntRange {
        if (count <= 0 || viewRight <= viewLeft) return IntRange.EMPTY
        val rasterRight = baseX + count * TILE_PX
        if (rasterRight <= viewLeft || baseX >= viewRight) return IntRange.EMPTY
        val first = floor((viewLeft - baseX) / TILE_PX).toInt().coerceIn(0, count - 1)
        val last = ((viewRight - baseX) / TILE_PX).toInt().coerceIn(0, count - 1)
        if (last < first) return IntRange.EMPTY
        return first..last
    }
}

/**
 * 超长滚动文字的可见字符范围。
 *
 * 位图切片数量有上限（见 TextRasterTiles）；更长的通知不再整条逐帧排版，
 * 只把与可视区相交的字符交给画布：每帧成本与文本总长无关。
 *
 * 纯数学：输入是每个字符左缘的累计宽度（widths[0] = 0，widths[n] = 文本总宽），
 * 输出是 [start, end) 下标区间，可以在 JVM 单测里直接验证。
 */
internal object TickerTextRange {
    /** 与可视区 [fromX, toX) 相交的字符范围；[widths] 整条都有效。 */
    fun visible(widths: FloatArray, fromX: Float, toX: Float): IntRange =
        visible(widths, widths.size - 1, fromX, toX)

    /**
     * 只在前 [count] 个字符有效时求可见范围（超长文本的宽度表是懒测量的，
     * 数组容量可能大于已经量过的那一段）。
     */
    fun visible(widths: FloatArray, count: Int, fromX: Float, toX: Float): IntRange {
        val available = widths.size - 1
        if (available <= 0) return IntRange.EMPTY
        val total = count.coerceIn(0, available)
        if (total <= 0 || toX <= fromX) return IntRange.EMPTY
        if (fromX >= widths[total]) return IntRange.EMPTY
        // 第一个左缘 > fromX 的字符，前一个（可能为 0）就是起点。
        var lo = 0
        var hi = total
        while (lo < hi) {
            val mid = (lo + hi) / 2
            if (widths[mid] > fromX) hi = mid else lo = mid + 1
        }
        val start = (lo - 1).coerceIn(0, total - 1)
        // 第一个左缘 >= toX 的字符：它之前的字符都还有一部分在可视区里。
        lo = 0
        hi = total
        while (lo < hi) {
            val mid = (lo + hi) / 2
            if (widths[mid] >= toX) hi = mid else lo = mid + 1
        }
        val end = lo.coerceIn(start + 1, total)
        return start until end
    }
}
