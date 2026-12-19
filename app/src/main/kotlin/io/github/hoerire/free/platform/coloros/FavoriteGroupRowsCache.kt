package io.github.hoerire.free.platform.coloros

import io.github.hoerire.free.apps.PanelAutoMapResult
import io.github.hoerire.free.logic.FavoriteGroupRowCache
import io.github.hoerire.free.logic.FavoriteRowLine
import io.github.hoerire.free.logic.FavoriteRowsDecode
import io.github.hoerire.free.logic.FavoriteRowsEncoder

/** 行结果落盘文件名。 */
private const val ROWS_CACHE_FILE = "free_panel_rows_v1.txt"

/** 冷启动还原的最小重试间隔（毫秒）：工具代理未就绪时首次还原会失败，间隔后再试，避免连续重建整份条目。 */
private const val RESTORE_RETRY_INTERVAL_MS = 500L

/**
 * 还原连续失败到这个次数就放弃，下次进程重启再试。
 *
 * 失败几乎只发生在进程刚起、工具代理尚未初始化的时候：收藏里的工具条目构造不出来就整份放弃。
 * 触发点只有后台的预热与预计算，列表改写不参与重试，因此放宽次数不会拖慢主线程。
 */
private const val MAX_RESTORE_FAILURES = 8

/**
 * 行结果的落盘与还原：把「收藏 + 最近」的行描述写入侧边栏进程的缓存文件，冷启动时按描述重新构造行。
 *
 * 还原只做反射构造，不读 XML、不查 UsageStats，因此进程一被拉起就能在后台完成；
 * 打开面板时主线程只读内存中的还原结果。格式与分段规则在 logic/FavoriteGroupRowCache。
 *
 * @param factory 按标题文本与别名构造行元素。
 * @param cacheFiles 落盘缓存文件。
 * @param log 排障日志；受「诊断模式」控制。
 */
internal class FavoriteGroupRowsCache(
    private val factory: FavoriteGroupRowFactory,
    private val cacheFiles: FavoriteGroupCacheFiles,
    private val log: (Throwable?, () -> String) -> Unit,
) {
    private fun d(throwable: Throwable? = null, message: () -> String) = log(throwable, message)

    private val access = FavoriteGroupRowAccess
    private val reflect = FavoriteGroupPanelReflection

    /** 落盘行结果的冷启动还原：只在预计算结果还是空的时候用它上屏。 */
    @Volatile
    private var restored: List<Any?>? = null

    /** 上次还原尝试的时间：失败后隔一段时间再试，成功或文件不存在则不再试。 */
    private var restoreAttemptedAt = 0L
    @Volatile
    private var restoreSettled = false
    private var restoreFailures = 0
    private val restoreLock = Any()

    /** 上一次落盘的行描述：内容没变就不再写盘（一次打开会重算好几次）。 */
    private var lastPersistedRows: String? = null

    /** 已还原的行结果；尚未还原或已放弃时为 null。 */
    val restoredRows: List<Any?>? get() = restored

    /**
     * 行结果落盘：只记「显示什么」（标题文本 + 条目 alias），不记宿主 bean 本身。
     *
     * 冷启动时按同一套反射重新造 bean，可以省掉读 XML 与查 UsageStats 两段开销。
     * 任一行取不到标题文本或 alias 时整份不写：半份缓存会在还原时被当成完整结果。
     */
    fun persistRows(
        context: android.content.Context?,
        panel: PanelAutoMapResult,
        rows: List<Any?>,
    ) {
        val file = cacheFiles.cacheFile(context, ROWS_CACHE_FILE) ?: return
        val now = System.currentTimeMillis()
        val encoder = FavoriteRowsEncoder()
        for (item in rows) {
            if (access.isTitleRow(item, panel)) {
                val text = access.titleTextOf(item, panel) ?: return
                val type = panel.labels.viewTypeField?.let { field ->
                    (reflect.readInstanceField(item!!, field.name) as? Enum<*>)?.name
                }.orEmpty()
                encoder.addTitle(text, type)
            } else {
                encoder.addEntry(access.aliasOf(item, panel) ?: return)
            }
        }
        val body = encoder.encode()
        // 内容没变就不写盘：一次打开面板会重算好几次，写盘只落在内容变化的那一次。
        if (body == lastPersistedRows) return
        lastPersistedRows = body
        cacheFiles.writeAtomically(file, FavoriteGroupRowCache.fileContent(now, body))
        d { "rows cache saved=" + rows.size }
    }

    /**
     * 落盘行结果的还原入口：进程内只读一次盘，之后走内存。
     *
     * 只做反射构造（不读 XML、不查 UsageStats），所以主线程也能用；
     * 收藏段构造不出来（工具代理尚未初始化）时整份放弃，避免出现半份收藏。
     */
    fun ensureRestoredRows(
        loader: ClassLoader,
        context: android.content.Context?,
        panel: PanelAutoMapResult,
    ): List<Any?>? {
        restored?.let { return it }
        if (restoreSettled) return null
        synchronized(restoreLock) {
            restored?.let { return it }
            if (restoreSettled) return null
            val now = System.currentTimeMillis()
            if (now - restoreAttemptedAt < RESTORE_RETRY_INTERVAL_MS) return null
            restoreAttemptedAt = now
            val file = cacheFiles.cacheFile(context, ROWS_CACHE_FILE) ?: return null
            val rows = try {
                if (!file.exists()) {
                    // 没有缓存就彻底不再试：这台设备上从未成功落盘过。
                    restoreSettled = true
                    return null
                }
                restoreRows(file.readLines(), loader, context, panel)
            } catch (t: Throwable) {
                d(t) { "rows restore fail" }
                null
            }
            if (rows == null) {
                // 连续几次都构造不出来就放弃：进程刚起时工具代理尚未初始化，收藏里的工具条目
                // 会构造失败；间隔后再试，不能无限重试。
                restoreFailures++
                if (restoreFailures >= MAX_RESTORE_FAILURES) restoreSettled = true
                d { "rows restore 未采用，等下次重试 failures=" + restoreFailures }
                return null
            }
            restored = rows
            restoreSettled = true
            d { "rows restored=" + rows.size }
            return rows
        }
    }

    /** 按落盘的行描述重建列表；格式见 [FavoriteGroupRowCache]。 */
    private fun restoreRows(
        lines: List<String>,
        loader: ClassLoader,
        context: android.content.Context?,
        panel: PanelAutoMapResult,
    ): List<Any?>? {
        val cached = when (val decoded = FavoriteGroupRowCache.decode(lines, System.currentTimeMillis())) {
            null -> return null
            is FavoriteRowsDecode.Expired -> {
                d { "rows cache expired age=" + decoded.ageMs + "ms" }
                return null
            }
            is FavoriteRowsDecode.Valid -> decoded.lines
        }
        val out = ArrayList<Any?>(lines.size - 2)
        var sawTitle = false
        for (line in cached) {
            when (line) {
                is FavoriteRowLine.Title -> {
                    val title = factory.makeTitle(loader, null, line.text, panel) ?: return null
                    if (line.viewType.isNotEmpty()) factory.applyTitleViewType(title, line.viewType, loader, panel)
                    out.add(title)
                    sawTitle = true
                }
                is FavoriteRowLine.Entry -> {
                    val item = factory.buildAliasItem(loader, context, line.alias, panel)
                    // 收藏段一条都不能少，否则面板会缺图标，宁可退回现场重排；
                    // 最近段允许个别条目缺失（应用已卸载、快捷入口失效）。
                    if (item == null && line.favorite) return null
                    item?.let { out.add(it) }
                }
            }
        }
        if (!sawTitle || out.size < FavoriteGroupRowCache.MIN_ROWS) return null
        return out
    }
}
