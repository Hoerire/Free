package io.github.hoerire.free.platform.coloros

import android.os.Handler

/** 预计算结果的有效期（毫秒）：期内再次请求预计算直接复用已有结果。 */
private const val PREPARE_TTL_MS = 15_000L

/**
 * 行数据的后台预计算队列：单线程执行器按提交顺序计算「收藏 + 最近」，结果写入共享的预计算状态。
 *
 * 预计算在后台线程读取侧边栏顺序 XML 与 UsageStats；面板已打开时，算完的结果经主线程回写一次。
 * 同一时刻只允许一次预计算：计算进行中时新到的请求直接丢弃，强制请求也一样。
 *
 * @param prepared 预计算结果。
 * @param recents system_server 推送的最近任务；首次请求预计算时注册接收器。
 * @param panelSource 面板结构解析结果的来源。
 * @param cache 行结果的落盘与还原；冷启动先用落盘结果。
 * @param usage 用量统计缓存；预热时先读进内存。
 * @param builder 行列表的构造。
 * @param writer 算完后就地回写。
 * @param mainHandler 回写经它投递到主线程。
 * @param log 排障日志；受「诊断模式」控制。
 */
internal class FavoriteGroupPrepareQueue(
    private val prepared: FavoriteGroupPreparedState,
    private val recents: FavoriteGroupRecentsSync,
    private val panelSource: FavoriteGroupPanelSource,
    private val cache: FavoriteGroupRowsCache,
    private val usage: FavoriteGroupUsageCache,
    private val builder: FavoriteGroupRowBuilder,
    private val writer: FavoriteGroupAdapterWriter,
    private val mainHandler: Handler,
    private val log: (Throwable?, () -> String) -> Unit,
) {
    private fun d(throwable: Throwable? = null, message: () -> String) = log(throwable, message)

    private val reflect = FavoriteGroupPanelReflection

    private val executor = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread(r, "Free-PanelPrepare").apply { isDaemon = true }
    }

    /** 在后台把「收藏 + 最近」算好；主线程后续只做内存替换。 */
    fun prepareAsync(
        context: android.content.Context? = null,
        loader: ClassLoader? = null,
        force: Boolean = false,
        /** 忽略用量统计缓存，强制重查一次（缓存过期后的后台刷新走这条）。 */
        forceUsage: Boolean = false,
    ) {
        recents.ensureRecentsReceiver(context)
        if (prepared.running) {
            d { "prepareAsync: busy, skip (force=" + force + ")" }
            return
        }
        if (!force && prepared.rows != null && System.currentTimeMillis() - prepared.at < PREPARE_TTL_MS) {
            d { "prepareAsync: cache hit age=" + (System.currentTimeMillis() - prepared.at) + "ms" }
            return
        }
        d { "prepareAsync: start force=" + force + " prepared=" + (prepared.rows?.size ?: -1) }
        prepared.running = true
        val requestedAt = System.currentTimeMillis()
        executor.execute {
            try {
                val ctx = context ?: reflect.appContext()
                val cl = loader
                    ?: writer.lastGoodRows?.firstOrNull { it != null }?.javaClass?.classLoader
                    ?: return@execute
                val panel = panelSource.resolvePanel(ctx, allowResolve = true)
                if (panel == null) {
                    d { "prepareAsync: panel automap unavailable" }
                    return@execute
                }
                // 冷启动先把上次落盘的结果顶上：这一份不读 XML、不查 UsageStats，面板打开时能立刻有列表，
                // 随后算完的新结果会原地覆盖。
                if (prepared.rows == null) {
                    cache.ensureRestoredRows(cl, ctx, panel)?.let { cachedRows ->
                        // 复制一份：落盘还原结果要跨多次打开复用，不能被 adapter 的原地改写污染。
                        prepared.rows = ArrayList(cachedRows)
                        // 按正常预计算记时：打开面板期间的 prepareAsync(force=false) 由此命中 TTL 缓存，
                        // 不会为同一份列表在后台重算多次；本次的强制重算紧随其后，仍会覆盖它。
                        prepared.at = System.currentTimeMillis()
                        publishPrepared(ctx)
                        d { "prepareAsync: restored size=" + cachedRows.size +
                                " cost=" + (System.currentTimeMillis() - requestedAt) + "ms" }
                    }
                }
                val rows = builder.buildRows(cl, ctx, panel, forceUsage)
                if (rows != null) {
                    prepared.rows = rows
                    prepared.at = System.currentTimeMillis()
                    // 落盘在 buildRows 内部完成：只有那里知道实际采用的收藏来源。
                    d { "prepareAsync done size=" + rows.size +
                            " cost=" + (System.currentTimeMillis() - requestedAt) + "ms" }
                    publishPrepared(ctx)
                } else {
                    d { "prepareAsync: buildRows 返回 null" }
                }
            } catch (t: Throwable) {
                d(t) { "prepareAsync fail" }
            } finally {
                prepared.running = false
            }
        }
    }

    /**
     * 进程刚起来时先还原落盘的行结果（后台线程）。
     *
     * 预热已经把进程拉起来的情况下，打开面板时预计算结果已经就绪，主线程只做原地写入。
     * 任何失败都不上报：打开面板时仍按当前列表现场重排。
     */
    fun warmFromCache(context: android.content.Context?, loader: ClassLoader?) {
        val ctx = context ?: return
        val cl = loader ?: return
        if (cache.restoredRows != null && usage.cacheLoaded) return
        executor.execute {
            // 用量缓存也在还原阶段先读进内存：否则第一次构造「最近」条目时会在主线程上读一次盘。
            usage.ensureUsageCacheLoaded(ctx)
            val panel = panelSource.resolvePanel(ctx, allowResolve = true) ?: return@execute
            cache.ensureRestoredRows(cl, ctx, panel)
        }
    }

    /** 把算好的结果原地回写；面板已打开时由已绑定的面板内容决定是否可见并统一 notify。 */
    private fun publishPrepared(ctx: android.content.Context?) {
        val adapter = writer.appliedAdapter() ?: return
        mainHandler.post {
            val changed = writer.apply(adapter, ctx, notify = false)
            if (changed) writer.notifyApplied(adapter, ctx)
        }
    }
}
