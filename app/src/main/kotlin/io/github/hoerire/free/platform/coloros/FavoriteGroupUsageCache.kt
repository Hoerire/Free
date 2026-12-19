package io.github.hoerire.free.platform.coloros

import android.os.Handler
import io.github.hoerire.free.logic.FavoriteGroupUsagePolicy
import io.github.hoerire.free.logic.RecentRef
import io.github.hoerire.free.logic.UsageCacheChoice
import io.github.hoerire.free.logic.UsageSnapshot
import io.github.hoerire.free.logic.UsageStatRow

/**
 * 「最近」组的统计窗口（毫秒）。
 *
 * 取 7 天：覆盖一周内使用过的应用。该窗口同时用于事件流与兜底的 queryUsageStats 统计，保证两条路径口径一致。
 * 7 天窗口的单次查询耗时在数百毫秒量级，只在后台预计算里执行（15 秒 TTL 缓存），不阻塞面板打开。
 */
private const val RECENT_WINDOW_MS = 7L * 24 * 60 * 60 * 1000

/** 后台补查的延迟（毫秒）：先让面板把已有列表画出来，不和首帧抢 CPU。 */
private const val USAGE_REFRESH_DELAY_MS = 600L

/** 用量统计落盘文件名。 */
private const val USAGE_CACHE_FILE = "free_panel_usage_v1.txt"

/**
 * 「最近」用量统计的缓存与查询：进程内与落盘各存一份缓存，缓存过期后由后台补查。
 *
 * 缓存的取舍规则在 logic/FavoriteGroupUsagePolicy；本类只负责读写缓存文件、调用 UsageStatsManager
 * 与安排后台重查。落盘缓存过期后仍先用旧结果上屏，真正的重查交给后台预计算，打开面板的路径不等它。
 *
 * @param mainHandler 后台补查经它延时投递到主线程。
 * @param refresh 请求一次忽略缓存的后台重算。
 * @param cacheFiles 落盘缓存文件。
 * @param log 排障日志；受「诊断模式」控制。
 */
internal class FavoriteGroupUsageCache(
    private val mainHandler: Handler,
    private val refresh: (android.content.Context) -> Unit,
    private val cacheFiles: FavoriteGroupCacheFiles,
    private val log: (Throwable?, () -> String) -> Unit,
) {
    private fun d(throwable: Throwable? = null, message: () -> String) = log(throwable, message)

    /** 用量统计缓存：上一次查到的有序「最近」引用，进程内与落盘各一份。 */
    @Volatile
    private var usageRefs: List<RecentRef>? = null
    @Volatile
    private var usageRefsAt = 0L
    @Volatile
    private var usageCacheLoaded = false
    @Volatile
    private var usageRefreshPending = false
    private val usageLock = Any()

    /** 落盘缓存是否已经读过（读到与否都只读一次）。 */
    val cacheLoaded: Boolean get() = usageCacheLoaded

    /**
     * 用量统计缓存：进程内 → 落盘 → 现场查询。
     *
     * 现场查询是 7 天窗口，日志显示单次耗时 180–320ms，是冷启动 [prepareAsync] 的主要开销。
     * 有缓存就先用缓存：过期时先用旧结果上屏，重查交给 [requestUsageRefresh] 在后台执行。
     * 完全没有缓存（首次运行或刚清除数据）时就地查一次，否则首屏会缺「最近」分组。
     */
    fun cachedRecentRefs(
        manager: android.app.usage.UsageStatsManager,
        context: android.content.Context,
        end: Long,
        force: Boolean,
    ): List<RecentRef> {
        val cached = ensureUsageCacheLoaded(context)
        if (cached != null) {
            when (FavoriteGroupUsagePolicy.choose(
                force,
                cacheFresh = end - usageRefsAt < FavoriteGroupUsagePolicy.CACHE_TTL_MS,
            )) {
                UsageCacheChoice.HIT -> {
                    d { "usage cache hit age=" + (end - usageRefsAt) + "ms" }
                    return cached
                }
                UsageCacheChoice.STALE -> {
                    // 先用旧结果上屏，重查交给后台；主线程在缓存过期分支不查 UsageStats。
                    d { "usage cache stale age=" + (end - usageRefsAt) + "ms refresh=background" }
                    requestUsageRefresh(context)
                    return cached
                }
                UsageCacheChoice.QUERY -> Unit
            }
        }
        val queried = queryRecentRefs(manager, end)
        if (queried.isNotEmpty()) {
            storeUsageCache(context, queried, end)
            return queried
        }
        // 查询失败或确实没有记录：只推进时间戳，避免每次重算都再排一次后台重查；旧结果继续用。
        usageRefsAt = end
        return usageRefs ?: emptyList()
    }

    /** 进程内快照没有时从落盘读一次；读不到返回 null（由调用方决定现场查）。 */
    fun ensureUsageCacheLoaded(context: android.content.Context): List<RecentRef>? {
        usageRefs?.let { return it }
        if (usageCacheLoaded) return usageRefs
        synchronized(usageLock) {
            if (usageCacheLoaded) return usageRefs
            usageCacheLoaded = true
            val file = cacheFiles.cacheFile(context, USAGE_CACHE_FILE) ?: return null
            return try {
                if (!file.exists()) return null
                val snapshot = FavoriteGroupUsagePolicy.decode(file.readLines()) ?: return null
                val refs = snapshot.refs
                usageRefs = refs
                usageRefsAt = snapshot.savedAt
                d { "usage cache loaded=" + refs.size + " age=" + (System.currentTimeMillis() - snapshot.savedAt) + "ms" }
                refs
            } catch (t: Throwable) {
                d(t) { "usage cache read fail" }
                null
            }
        }
    }

    private fun storeUsageCache(context: android.content.Context, refs: List<RecentRef>, at: Long) {
        usageRefs = refs
        usageRefsAt = at
        val file = cacheFiles.cacheFile(context, USAGE_CACHE_FILE) ?: return
        cacheFiles.writeAtomically(file, FavoriteGroupUsagePolicy.encode(UsageSnapshot(at, refs)))
    }

    /** 后台补一次用量统计：不阻塞当前这次打开，算完会原地覆盖列表。 */
    private fun requestUsageRefresh(context: android.content.Context) {
        if (usageRefreshPending) return
        usageRefreshPending = true
        mainHandler.postDelayed({
            usageRefreshPending = false
            refresh(context)
        }, USAGE_REFRESH_DELAY_MS)
    }

    /**
     * 现场查 UsageStats（7 天窗口）：先按「切到前台」事件排真实先后，
     * 合并结果不足三项时再用聚合统计补充。只在后台线程调用。
     */
    private fun queryRecentRefs(
        manager: android.app.usage.UsageStatsManager,
        end: Long,
    ): List<RecentRef> {
        val hits = ArrayList<Pair<Long, RecentRef>>()
        try {
            val events = manager.queryEvents(end - RECENT_WINDOW_MS, end)
            val event = android.app.usage.UsageEvents.Event()
            while (events.hasNextEvent()) {
                events.getNextEvent(event)
                if (event.eventType == android.app.usage.UsageEvents.Event.MOVE_TO_FOREGROUND) {
                    val pkg = event.packageName ?: continue
                    hits.add(event.timeStamp to RecentRef(pkg, 0, null))
                }
            }
        } catch (t: Throwable) {
            d(t) { "recent: queryEvents fail" }
            // 遍历中途失败时整次事件查询作废：不完整的事件序会给出失真的使用先后，
            // 最近条目改由后面的聚合统计补齐。
            hits.clear()
        }
        // 合并结果不足三项时补充聚合统计；按最近使用时间排序，保留已有优先级。
        return FavoriteGroupUsagePolicy.order(hits) {
            val stats = try {
                manager.queryUsageStats(
                    android.app.usage.UsageStatsManager.INTERVAL_DAILY,
                    end - RECENT_WINDOW_MS,
                    end,
                )
            } catch (t: Throwable) {
                null
            } ?: emptyList()
            stats.map { stat ->
                UsageStatRow(stat.packageName, stat.lastTimeUsed, stat.totalTimeInForeground)
            }
        }
    }
}
