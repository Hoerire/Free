package io.github.hoerire.free.platform.coloros

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import io.github.hoerire.free.apps.PanelAutoMapResult
import io.github.hoerire.free.apps.PanelSymbol
import io.github.hoerire.free.apps.SidebarAutoMap
import io.github.hoerire.free.apps.panelClassName
import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.runtime.OemReflection
import io.github.hoerire.free.logic.FavoriteItemSpec
import io.github.hoerire.free.logic.PanelFavoriteEntryPolicy
import java.io.File
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import org.xmlpull.v1.XmlPullParser

/**
 * 「更多」面板的收藏分组：把系统「全部应用」面板的列表改成「收藏 + 最近」两组。
 *
 * 面板数据来自系统侧边栏，条目本身都在适配器结构解析出的列表字段里（[Title, 工具…, Title, 应用…]）。
 * 这里按系统侧边栏的用户设置（coloros_ep_entry_user.xml）的顺序重排成收藏段；
 * 面板里没有的快捷入口用 ToolProxy 现造。
 *
 * 「最近」优先使用 system_server 推送的任务顺序，并结合 UsageStats 前台事件；
 * 合并结果不足三项时，再使用聚合统计补充。
 *
 * 工作方式：
 * 1. [prepareAsync] 在后台线程构造行数据（读侧边栏顺序 XML + UsageStats 最近记录），结果缓存在 [prepared]；
 * 2. [apply] 在主线程把结果**原地**写进适配器的列表字段（不换对象、默认不 notify），避免重建与掉帧；
 * 3. adapter 的数据观察者会在系统重灌原厂数据时再次调用 [apply] 覆盖回来；
 *
 * 数据契约：行元素是从侧边栏 dex 反射构造的原生 bean，顺序即最终展示顺序；
 * 列表字段必须是可变 List，否则退化为 field 赋值 + notifyDataSetChanged。
 */
internal object FavoriteGroupInjector {
    private const val TAG = "FFFAV"

    /** 排障日志由设置里的「诊断模式」实时控制；关闭时消息构造一并跳过。 */
    private fun d(throwable: Throwable? = null, message: () -> String) {
        io.github.hoerire.free.log.ModuleLog.debug(TAG, throwable, message)
    }
    /**
     * 「最近」组的统计窗口。
     *
     * 取 7 天：覆盖一周内使用过的应用。
     * 该窗口同时用于事件流与兜底的 `queryUsageStats` 统计，保证两条路径口径一致。
     * 7 天窗口单次查询约 170ms，只在后台 [prepareAsync] 里执行（15 秒 TTL 缓存），
     * 不阻塞面板打开。
     */
    private const val RECENT_WINDOW_MS = 7L * 24 * 60 * 60 * 1000
    private const val PREPARE_TTL_MS = 15_000L
    /**
     * 用量统计缓存：7 天窗口单次查询实测 180–320ms，是冷启动 [prepareAsync] 的大头。
     *
     * 进程内与落盘各存一份。TTL 内直接复用；过期后仍先用旧结果上屏，
     * 真正的重查交给后台 [prepareAsync]——打开面板的这条路径一律不等它。
     */
    private const val USAGE_CACHE_TTL_MS = 60_000L
    /** 后台补查的延迟：先让面板把已有列表画出来，不和首帧抢 CPU。 */
    private const val USAGE_REFRESH_DELAY_MS = 600L
    /** 行结果落盘：冷启动时先用上一次的顺序上屏，后台算完再原地覆盖。 */
    private const val ROWS_CACHE_FILE = "free_panel_rows_v1.txt"
    private const val USAGE_CACHE_FILE = "free_panel_usage_v1.txt"
    private const val ROWS_CACHE_HEADER = "free-panel-rows-v1"
    private const val USAGE_CACHE_HEADER = "free-panel-usage-v1"
    /** 落盘行结果的最长可用期：再旧就不再拿它上屏（后台刷新本来也会覆盖）。 */
    private const val ROWS_CACHE_TTL_MS = 7L * 24 * 60 * 60 * 1000
    /** 冷启动还原的最小重试间隔：工具代理未就绪时第一次会失败，隔一会儿再试，避免连着重建 78 个条目。 */
    private const val RESTORE_RETRY_INTERVAL_MS = 500L
    /**
     * 还原连续失败到这个次数就放弃（下一次进程重启再试）。
     *
     * 失败几乎只发生在进程刚起、工具代理还没初始化的时候：收藏里的工具条目造不出来就整份放弃。
     * 触发点只有后台的 [warmFromCache] / [prepareAsync]，[apply] 不参与重试，所以放宽一些不会拖慢主线程。
     */
    private const val MAX_RESTORE_FAILURES = 8
    private val XML = File("/data/user/0/com.coloros.smartsidebar/files/edge_panel/coloros_ep_entry_user.xml")

    @Volatile
    private var latestPanel: PanelAutoMapResult? = null
    private val toolLoadAttempted = java.util.concurrent.atomic.AtomicBoolean(false)

    private fun resolvePanel(context: android.content.Context?, allowResolve: Boolean): PanelAutoMapResult? {
        latestPanel?.let { return it }
        SidebarAutoMap.cachedResult()?.panel?.let { latestPanel = it; return it }
        if (allowResolve && context != null) {
            val ctx: android.content.Context = context
            val resolved = runCatching { SidebarAutoMap.resolve(ctx)?.panel }.getOrNull()
            if (resolved != null) {
                latestPanel = resolved
                return resolved
            }
        }
        return null
    }

    /** 每个 adapter 第一次注入前的原始列表；后续注入都以它为基准。 */
    private val originals = java.util.WeakHashMap<Any, List<*>>()

    /** 最近一次成功重排的结果：重排失败时沿用该结果，不回退为系统原始列表。 */
    @Volatile
    private var lastGood: List<Any?>? = null

    /** 后台预计算结果：主线程只做“把这份列表原地写进去”，不查 XML/UsageStats。 */
    @Volatile
    private var prepared: List<Any?>? = null
    /** system_server 推来的最近任务包名（含被 UsageStats 漏掉的游戏）。 */
    @Volatile
    private var sidebarRecents: List<String> = emptyList()
    private var recentsReceiverRegistered = false

    @Volatile
    private var preparing = false
    @Volatile
    private var preparedAt = 0L
    /** 落盘行结果的冷启动还原：只在 [prepared] 还是空的时候用它上屏。 */
    @Volatile
    private var restored: List<Any?>? = null
    /** 上次还原尝试的时间：失败后隔一段时间再试，成功或文件不存在则不再试。 */
    private var restoreAttemptedAt = 0L
    @Volatile
    private var restoreSettled = false
    private var restoreFailures = 0
    private val restoreLock = Any()
    /** 用量统计缓存：上一次查到的有序「最近」引用，进程内 + 落盘各一份。 */
    @Volatile
    private var usageRefs: List<RecentRef>? = null
    @Volatile
    private var usageRefsAt = 0L
    @Volatile
    private var usageCacheLoaded = false
    @Volatile
    private var usageRefreshPending = false
    private val usageLock = Any()
    /** 上一次落盘的行描述：内容没变就不再写盘（一次打开会重算好几次）。 */
    private var lastPersistedRows: String? = null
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
        ensureRecentsReceiver(context)
        if (preparing) {
            d { "prepareAsync: busy, skip (force=" + force + ")" }
            return
        }
        if (!force && prepared != null && System.currentTimeMillis() - preparedAt < PREPARE_TTL_MS) {
            d { "prepareAsync: cache hit age=" + (System.currentTimeMillis() - preparedAt) + "ms" }
            return
        }
        d { "prepareAsync: start force=" + force + " prepared=" + (prepared?.size ?: -1) }
        preparing = true
        val requestedAt = System.currentTimeMillis()
        executor.execute {
            try {
                val ctx = context ?: appContext()
                val cl = loader
                    ?: lastGood?.firstOrNull { it != null }?.javaClass?.classLoader
                    ?: return@execute
                val panel = resolvePanel(ctx, allowResolve = true)
                if (panel == null) {
                    d { "prepareAsync: panel automap unavailable" }
                    return@execute
                }
                // 冷启动先把上次落盘的结果顶上：这一份不读 XML、不查 UsageStats，
                // 面板打开时能立刻有列表，随后下面算完的新结果会原地覆盖。
                if (prepared == null) {
                    ensureRestoredRows(cl, ctx, panel)?.let { cachedRows ->
                        // 拷一份：restored 要跨多次打开复用，不能被 adapter 原地改写。
                        prepared = ArrayList(cachedRows)
                        // 按正常预计算记时：打开期间那几次 prepareAsync(force=false) 会命中 TTL 缓存，
                        // 不会为了同一份列表在后台重算 5 次；本次的强制重算紧随其后，仍会覆盖它。
                        preparedAt = System.currentTimeMillis()
                        publishPrepared(ctx)
                        d { "prepareAsync: restored size=" + cachedRows.size +
                                " cost=" + (System.currentTimeMillis() - requestedAt) + "ms" }
                    }
                }
                val rows = buildRows(cl, ctx, panel, forceUsage)
                if (rows != null) {
                    prepared = rows
                    preparedAt = System.currentTimeMillis()
                    // 落盘在 buildRows 内部完成（那里才知道用了哪个收藏来源）。
                    d { "prepareAsync done size=" + rows.size +
                            " cost=" + (System.currentTimeMillis() - requestedAt) + "ms" }
                    publishPrepared(ctx)
                } else {
                    d { "prepareAsync: buildRows 返回 null" }
                }
            } catch (t: Throwable) {
                d(t) { "prepareAsync fail" }
            } finally {
                preparing = false
            }
        }
    }

    /**
     * 进程刚起来时先还原落盘的行结果（后台线程）。
     *
     * 预热已经把进程拉起来的情况下，真正点「更多」时 [prepared] 已经是现成的，
     * 主线程只做原地写入。任何失败都静默：打开时仍走原来的现场重排。
     */
    fun warmFromCache(context: android.content.Context?, loader: ClassLoader?) {
        val ctx = context ?: return
        val cl = loader ?: return
        if (restored != null && usageCacheLoaded) return
        executor.execute {
            // 用量缓存也在这里先读进内存：否则第一次 recentItems 会在主线程上读一次盘。
            ensureUsageCacheLoaded(ctx)
            val panel = resolvePanel(ctx, allowResolve = true) ?: return@execute
            ensureRestoredRows(cl, ctx, panel)
        }
    }

    /** 把算好的结果原地回写；面板已打开时由已绑定的面板内容决定是否可见并统一 notify。 */
    private fun publishPrepared(ctx: android.content.Context?) {
        val adapter = appliedAdapter?.get() ?: return
        mainHandler.post {
            val changed = apply(adapter, ctx, notify = false)
            if (changed) {
                val observer = applyObserver
                if (observer != null) {
                    runCatching { observer(adapter) }
                        .onFailure { d(it) { "prepareAsync: observer callback fail" } }
                } else {
                    notifyAdapter(adapter, ctx)
                }
            }
        }
    }

    /**
     * 落盘缓存目录。
     *
     * 用的是侧边栏进程自己的 files 目录（同一进程内运行，与收藏 XML 同级），
     * 写不进去时返回 null，缓存自动退化成「不落盘」，不影响面板打开。
     */
    private fun cacheFile(context: android.content.Context?, name: String): File? = try {
        val files = context?.filesDir ?: return null
        val dir = File(files, "edge_panel")
        if (dir.isDirectory || dir.mkdirs()) File(dir, name) else null
    } catch (t: Throwable) {
        d(t) { "cache dir unavailable" }
        null
    }

    /** 先写临时文件再改名：进程被杀时不会留下半份缓存（Android 上 rename 是原子的）。 */
    private fun writeAtomically(file: File, content: String) {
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

    /**
     * 行结果落盘：只记「显示什么」（标题文本 + 条目 alias），不记宿主 bean 本身。
     *
     * 冷启动时按同一套反射重新造 bean，省掉读 XML 与查 UsageStats 这两段。
     * 收藏段必须整段还原成功才采用，最近段允许个别条目缺失（应用可能已卸载）。
     */
    private fun persistRows(
        context: android.content.Context?,
        panel: PanelAutoMapResult,
        rows: List<Any?>,
    ) {
        val file = cacheFile(context, ROWS_CACHE_FILE) ?: return
        val lines = ArrayList<String>(rows.size + 3)
        lines.add(ROWS_CACHE_HEADER)
        lines.add(System.currentTimeMillis().toString())
        // 收藏段与最近段分开记：还原时只有收藏段要求一条不差（工具条目缺失会掉图标），
        // 最近段允许个别条目缺失（应用卸载后 alias 无法再构造）。
        var section = "F"
        for (item in rows) {
            if (isTitleRow(item, panel)) {
                val text = titleTextOf(item, panel) ?: return
                // 按标题文本切段：只有「最近」后面才是最近段，缺收藏段时也不会记错。
                section = if (text.contains("最近")) "R" else "F"
                val type = panel.labels.viewTypeField?.let { field ->
                    (readInstanceField(item!!, field.name) as? Enum<*>)?.name
                }.orEmpty()
                lines.add("T\t" + text + "\t" + type)
            } else {
                val alias = aliasOf(item, panel) ?: return
                lines.add(section + "\t" + alias)
            }
        }
        val body = lines.subList(2, lines.size).joinToString("\n")
        if (body == lastPersistedRows) return
        lastPersistedRows = body
        writeAtomically(file, lines[0] + "\n" + lines[1] + "\n" + body)
        d { "rows cache saved=" + (lines.size - 2) }
    }

    /** 标题行的文本：优先 text 字段，取不到退回 key（两者都写着分组名）。 */
    private fun titleTextOf(item: Any?, panel: PanelAutoMapResult): String? {
        if (item == null) return null
        val name = panel.labels.textField?.name ?: panel.labels.keyField?.name ?: return null
        return (readInstanceField(item, name) as? String)?.takeIf { it.isNotEmpty() }
    }

    /**
     * 落盘行结果的还原入口：进程内只读一次盘，之后走内存。
     *
     * 只做反射构造（不读 XML、不查 UsageStats），所以主线程也能用；
     * 收藏段构造不出来（工具代理尚未初始化）时整份放弃，避免出现半份收藏。
     */
    private fun ensureRestoredRows(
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
            val file = cacheFile(context, ROWS_CACHE_FILE) ?: return null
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
                // 连续几次都造不出来就放弃：进程刚起时工具代理还没初始化，收藏里的工具条目
                // 会构造失败；等它初始化完再试一两次即可，不能无限重试。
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

    /** 按落盘的行描述重建列表；格式见 [persistRows]。 */
    private fun restoreRows(
        lines: List<String>,
        loader: ClassLoader,
        context: android.content.Context?,
        panel: PanelAutoMapResult,
    ): List<Any?>? {
        if (lines.size < 3 || lines[0] != ROWS_CACHE_HEADER) return null
        val savedAt = lines[1].toLongOrNull() ?: return null
        val age = System.currentTimeMillis() - savedAt
        if (age > ROWS_CACHE_TTL_MS) {
            d { "rows cache expired age=" + age + "ms" }
            return null
        }
        val out = ArrayList<Any?>(lines.size - 2)
        var sawTitle = false
        for (index in 2 until lines.size) {
            val line = lines[index]
            val separator = line.indexOf('\t')
            if (separator <= 0) continue
            when (line.substring(0, separator)) {
                "T" -> {
                    val parts = line.substring(separator + 1).split('\t')
                    val title = makeTitle(loader, null, parts[0], panel) ?: return null
                    if (parts.size > 1 && parts[1].isNotEmpty()) applyTitleViewType(title, parts[1], loader, panel)
                    out.add(title)
                    sawTitle = true
                }
                "F" -> {
                    // 收藏段：一条都不能少，否则面板会缺图标，宁可退回现场重排。
                    out.add(buildAliasItem(loader, context, line.substring(separator + 1), panel) ?: return null)
                }
                "R" -> {
                    // 最近段：允许个别条目缺失（应用已卸载、快捷入口失效）。
                    buildAliasItem(loader, context, line.substring(separator + 1), panel)?.let { out.add(it) }
                }
                else -> Unit
            }
        }
        if (!sawTitle || out.size < 3) return null
        return out
    }

    /** 还原标题行时把落盘记下的 viewType 写回去；没有就沿用 [makeTitle] 的兜底。 */
    private fun applyTitleViewType(item: Any, typeName: String, loader: ClassLoader, panel: PanelAutoMapResult) {
        val field = panel.labels.viewTypeField ?: return
        // PanelField.type 是 DEX 描述符，枚举常量要按描述符把类加载出来再取。
        val typeNameFull = panelClassName(field.type) ?: return
        val typeClass = runCatching { loader.loadClass(typeNameFull) }.getOrNull() ?: return
        val value = typeClass.enumConstants?.firstOrNull { (it as? Enum<*>)?.name == typeName } ?: return
        val setter = panel.labels.setViewType
        if (setter != null) {
            val applied = runCatching { invokeMethod(item, item.javaClass, setter, value); true }.getOrDefault(false)
            if (applied) return
        }
        writeInstanceField(item, field.name, value)
    }

    /** 侧边栏进程自己的 Application，用作 UsageStatsManager 的 context。 */
    private fun appContext(): android.content.Context? = OemReflection.currentApplicationContext()

    @Volatile
    private var notifying = false

    fun isNotifying(): Boolean = notifying

    /** 原地改写后广播一次数据变更；自身触发的 hook 通过 [notifying] 去重。 */
    fun notifyAdapter(adapter: Any, context: android.content.Context? = null): Boolean {
        if (notifying) return false
        val panel = resolvePanel(context, allowResolve = false) ?: return false
        val symbol = panel.adapter.notifyDataSetChanged
        val fallback =
            if (symbol == null) {
                adapter.javaClass.methods.firstOrNull { m ->
                    m.name == "notifyDataSetChanged" && m.parameterCount == 0
                }?.apply { isAccessible = true }
            } else {
                null
            }
        if (symbol == null && fallback == null) return false
        notifying = true
        try {
            if (symbol != null) {
                invokeMethod(adapter, adapter.javaClass, symbol)
            } else {
                fallback?.invoke(adapter)
            }
            d { "notify applied" }
            return true
        } catch (t: Throwable) {
            d(t) { "notify fail" }
            return false
        } finally {
            notifying = false
        }
    }

    /** 最近一次注入过的 adapter，用于“算完就地回写”。 */
    private var appliedAdapter: java.lang.ref.WeakReference<Any>? = null
    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())

    @Volatile
    private var applyObserverToken: Any? = null
    @Volatile
    private var applyObserver: ((Any) -> Unit)? = null

    /** 面板内容注册的回写观察者：后台算完写入 adapter 后由它决定是否/何时 notify。 */
    fun bindApplyObserver(token: Any, observer: (Any) -> Unit) {
        applyObserverToken = token
        applyObserver = observer
    }

    fun clearApplyObserver(token: Any) {
        if (applyObserverToken === token) {
            applyObserverToken = null
            applyObserver = null
        }
    }

    fun apply(
        adapter: Any,
        context: android.content.Context? = null,
        notify: Boolean = false,
    ): Boolean {
        val startedAt = System.currentTimeMillis()
        appliedAdapter = java.lang.ref.WeakReference(adapter)
        try {
            val resolved = resolvePanel(context, allowResolve = false)
            if (resolved == null) {
                d { "apply: panel automap unavailable" }
                return false
            }
            val panel: PanelAutoMapResult = resolved
            val dataField = panel.adapter.dataField
            val field = dataField?.let { findFieldByName(adapter.javaClass, it.name) }
            if (field == null) {
                d { "apply: adapter data field unavailable" }
                return false
            }
            @Suppress("UNCHECKED_CAST")
            val current = field.get(adapter) as? List<*> ?: return false
            val original =
                originals[adapter] ?: current.toList().also {
                    if (it.isNotEmpty()) originals[adapter] = it
                }
            // 用后台算好的结果；冷启动时先用上次落盘的结果，再退回按当前列表重排。
            val cleaned = prepared
                ?: restoredRowsFor(panel)
                ?: reorder(original, adapter, context, panel)
                ?: lastGood.also {
                    d { "apply: reorder 失败，回落上次结果 " + (it?.size ?: -1) }
                } ?: return false
            if (cleaned == current) {
                lastGood = cleaned
                d { "apply: 已是最新，跳过（size=" + current.size + "）" }
                return false
            }
            // 不换列表对象，原地改这份 ArrayList；需要可见时再显式 notify 一次。
            @Suppress("UNCHECKED_CAST")
            val mutable = current as? MutableList<Any?>
            if (mutable != null) {
                mutable.clear()
                mutable.addAll(cleaned)
                if (notify) notifyAdapter(adapter, context)
            } else {
                field.set(adapter, cleaned)
                if (notify) notifyAdapter(adapter, context)
            }
            lastGood = cleaned
            d { "in-place total=" + cleaned.size +
                    " sameList=" + (mutable != null) +
                    " source=" + (if (prepared != null) "prepared" else "reorder/lastGood") +
                    " notify=" + notify + " cost=" + (System.currentTimeMillis() - startedAt) + "ms" }
            return true
        } catch (t: Throwable) {
            d(t) { "apply fail" }
            return false
        }
    }

    /**
     * 冷启动时的落盘结果：只在 [prepared] 还是空的时候生效。
     *
     * **只读内存**：读盘 + 反射造条目全部由后台 [warmFromCache] 在 PREPARE 期间完成，
     * 这里不读盘、不等锁——[apply] 是在面板打开的关键路径上跑的，一旦在这里等后台还原，
     * 省下来的时间会原样还回去。还没还原好时返回 null，退回原来的现场重排
     * （正确性不变，只是这一屏慢）。
     */
    private fun restoredRowsFor(panel: PanelAutoMapResult): List<Any?>? {
        val rows = restored ?: return null
        // 每次都给一份新列表：apply 的兜底路径会将 cleaned 直接写入 adapter 字段，
        // 若与常驻的 restored 共用同一个对象，适配器后续的增删会污染缓存。
        val visible = ArrayList(dropHidden(rows, panel))
        prepared = visible
        preparedAt = System.currentTimeMillis()
        d { "apply: 冷启动用落盘结果 size=" + visible.size }
        return visible
    }

    /**
     * 廉价校验：列表长度、条目内容、标题或 adapter.itemCount 任一不一致就重新写入并请求 notify。
     * 返回 true 表示数据被改写或 adapter 计数不一致，调用方应在可见时广播一次。
     */
    fun applyIfStale(adapter: Any, context: android.content.Context? = null): Boolean {
        try {
            val panel = resolvePanel(context, allowResolve = false) ?: return false
            val field = panel.adapter.dataField?.let { findFieldByName(adapter.javaClass, it.name) } ?: return false
            @Suppress("UNCHECKED_CAST")
            val current = field.get(adapter) as? List<*> ?: return false
            val good = lastGood
            val itemCount = adapterItemCount(adapter)
            val contentSame = good != null && contentMatches(current, good, panel)
            val countOk = good == null || itemCount == null || itemCount == good.size
            if (good != null && contentSame && countOk) {
                d { "stale check: 未变化（size=" + current.size + " count=" + itemCount + "），跳过重排" }
                return false
            }
            val applied = apply(adapter, context)
            val after = runCatching { field.get(adapter) as? List<*> }.getOrNull()
            val afterSame = good != null && after != null && contentMatches(after, good, panel)
            val needNotify = applied || !contentSame || !countOk || !afterSame
            if (needNotify) {
                d { "stale check: changed size=" + current.size + " count=" + itemCount +
                        " applied=" + applied + " notify=" + needNotify }
            }
            return needNotify
        } catch (t: Throwable) {
            d(t) { "stale check fail" }
            return false
        }
    }

    /**
     * 「系统原生」数据源：不注入收藏/最近，只按「面板过滤」名单剔除原厂列表里的应用。
     *
     * 名单为空或本次没有可剔除项时不触碰系统列表；返回 true 表示原地改写了 adapter，
     * 调用方需要按可见性 requestNotify。
     */
    fun applyHiddenFilter(
        adapter: Any,
        context: android.content.Context? = null,
        notify: Boolean = false,
    ): Boolean {
        try {
            val panel = resolvePanel(context, allowResolve = false) ?: return false
            val hidden = hiddenPackages()
            if (hidden.isEmpty()) return false
            val field = panel.adapter.dataField?.let { findFieldByName(adapter.javaClass, it.name) } ?: return false
            @Suppress("UNCHECKED_CAST")
            val current = field.get(adapter) as? List<*> ?: return false
            val filtered = dropHidden(current, panel)
            if (filtered.size == current.size) return false
            @Suppress("UNCHECKED_CAST")
            val mutable = current as? MutableList<Any?>
            if (mutable != null) {
                mutable.clear()
                mutable.addAll(filtered)
                if (notify) notifyAdapter(adapter, context)
            } else {
                field.set(adapter, filtered)
                if (notify) notifyAdapter(adapter, context)
            }
            d { "system-native filter dropped=" + (current.size - filtered.size) }
            return true
        } catch (t: Throwable) {
            d(t) { "system-native filter fail" }
            return false
        }
    }

    private fun adapterItemCount(adapter: Any): Int? =
        runCatching { adapter.javaClass.getMethod("getItemCount").invoke(adapter) as? Int }.getOrNull()

    private fun contentMatches(a: List<*>, b: List<*>, panel: PanelAutoMapResult): Boolean {
        if (a.size != b.size) return false
        for (i in a.indices) {
            if (itemSignature(a[i], panel) != itemSignature(b[i], panel)) return false
        }
        return true
    }

    private fun itemSignature(item: Any?, panel: PanelAutoMapResult): String {
        if (item == null) return "null"
        if (isTitleRow(item, panel)) {
            val text = panel.labels.textField?.name?.let { readInstanceField(item, it) }?.toString()
                ?: panel.labels.keyField?.name?.let { readInstanceField(item, it) }?.toString()
                ?: "?"
            return "T:" + text
        }
        aliasOf(item, panel)?.let { return "A:" + it }
        return "C:" + item.javaClass.name
    }

    /** 侧边栏进程拿不到 getRecentTasks，由 system_server 推送补上。 */
    private fun ensureRecentsReceiver(context: Context?) {
        if (recentsReceiverRegistered) return
        val ctx = context ?: appContext() ?: return
        recentsReceiverRegistered = true
        runCatching {
            ctx.registerReceiver(
                object : BroadcastReceiver() {
                    override fun onReceive(receiverContext: Context?, intent: Intent?) {
                        val packages = intent?.getStringArrayExtra(ModulePreferences.EXTRA_RECENT_PACKAGES) ?: return
                        sidebarRecents = packages.toList()
                        d { "recents sync size=" + packages.size + " " + packages.take(5) }
                        prepareAsync(receiverContext ?: ctx, force = true)
                    }
                },
                IntentFilter(ModulePreferences.ACTION_RECENTS_SYNC),
                Context.RECEIVER_EXPORTED,
            )
        }
    }

    /**
     * 收藏顺序来源：用户 XML（权威）→ 系统默认资源（ColorOS 15 未生成 XML 时的实际默认收藏）
     * → 模块自己的置顶列表（最后兜底）。
     */
    private data class FavoriteOrder(
        val specs: List<FavoriteItemSpec>,
        val source: String,
        /**
         * 用户 XML 是权威顺序：工具代理尚未初始化时造不出工具条目的结果不采用，
         * 保留旧的「收藏不完整就不缓存」保护；资源/置顶兜底按可用条目降级。
         */
        val strictToolCheck: Boolean,
    )

    /**
     * 纯数据构造：只看用户设置 XML（或默认资源/置顶兜底）+ 最近使用，不依赖当前列表内容。
     * 在后台线程调用，主线程只负责把结果原地写进 adapter 的列表。
     */
    private fun buildRows(
        loader: ClassLoader,
        context: android.content.Context?,
        panel: PanelAutoMapResult,
        forceUsage: Boolean = false,
    ): List<Any?>? {
        var picked: List<Any?> = emptyList()
        var usedSource: String? = null
        for (candidate in favoriteOrders(context)) {
            // 稳定去重：重复 alias 不应被误判为「有条目构造失败」。
            val order = candidate.specs.distinctBy { it.alias }
            if (order.isEmpty()) continue
            val built = ArrayList<Any?>(order.size)
            var missing = 0
            var missingTools = 0
            for (spec in order) {
                val item = buildFavoriteItem(loader, context, spec, panel)
                if (item == null) {
                    missing++
                    if (PanelFavoriteEntryPolicy.resolve(spec)?.isTool == true) missingTools++
                    continue
                }
                built.add(item)
            }
            if (missing > 0) {
                d { "buildRows: source=" + candidate.source + " 缺失=" + missing + " 合计=" + order.size }
            }
            // 进程刚起时工具代理/工具助手还没初始化，会造不出工具类条目（只剩应用类），
            // 该结果不完整，采用会导致收藏条目缺失且无标签。
            if (missingTools > 0 && candidate.strictToolCheck) {
                d { "buildRows: 收藏工具不完整 source=" + candidate.source + " missing=" + missingTools }
                return null
            }
            val distinct = built.distinctBy { aliasOf(it, panel) }
            if (distinct.isNotEmpty()) {
                picked = distinct
                usedSource = candidate.source
                break
            }
        }
        val recent = recentItems(loader, context, panel, forceUsage)
        // 收藏区先按面板过滤名单剔除应用，再用它的别名去给「最近」去重：
        // 收藏里已经出现过的条目不该在最近里再出现一次。
        val favoriteRows = dropHidden(picked, panel)
        val favoriteAliases = favoriteRows.mapNotNull { aliasOf(it, panel) }
        val recentRows = dropHidden(recent, panel)
        val recentKept = keepByAlias(
            recentRows,
            io.github.hoerire.free.logic.PanelListPolicy.dedupeRecent(
                recentRows.mapNotNull { aliasOf(it, panel) },
                favoriteAliases,
            ),
            panel,
        )
        val out = ArrayList<Any?>(favoriteRows.size + recentKept.size + 2)
        if (favoriteRows.isNotEmpty()) {
            makeTitle(loader, null, "收藏", panel)?.let { out.add(it) }
            out.addAll(favoriteRows)
        }
        if (recentKept.isNotEmpty()) {
            makeTitle(loader, null, "最近", panel)?.let { out.add(it) }
            out.addAll(recentKept)
        }
        if (out.isEmpty()) {
            d { "buildRows: 收藏与最近均为空 source=" + usedSource }
            return null
        }
        // 行结果落盘：下次冷启动先用它上屏，不用再等 XML + UsageStats。
        persistRows(context, panel, out)
        d { "buildRows: source=" + usedSource + " 收藏=" + picked.size + " 最近=" + recent.size + " 合计=" + out.size }
        return out
    }

    /** 顺序来自用户设置；返回新列表，顺序无需变化时返回 null。 */
    private fun reorder(data: List<*>, source: Any, context: android.content.Context?, panel: PanelAutoMapResult): List<Any?>? {
        // 优先复用系统主面板 UserListAdapter 的行数据（结构解析出的数据字段），仅重命名两个分组标题。
        systemPanelRows(panel)?.let { rows ->
            val cleaned = normalize(dropHidden(rows, panel), panel)
            val titles = cleaned.filter { isTitleRow(it, panel) }
            d { "rows=" + cleaned.size + " titles=" + titles.size }
            // 主面板行数据里没有标题行（日志 titles=0，只有工具区条目和占位项），
            // 只有它确实带分组标题时才整份采用。
            if (cleaned.size > 1 && titles.size >= 2) {
                titles.getOrNull(0)?.let { setTitle(it, "收藏", panel) }
                titles.getOrNull(1)?.let { setTitle(it, "最近", panel) }
                return cleaned
            }
        }
        return reorderByUserXml(data, source, context, panel)
    }

    /** 去掉没有后续条目的空标题；其余原样保留。 */
    private fun normalize(rows: List<Any?>, panel: PanelAutoMapResult): List<Any?> {
        val cleaned = ArrayList<Any?>(rows.size)
        for (i in rows.indices) {
            val item = rows[i]
            if (isTitleRow(item, panel)) {
                val next = rows.getOrNull(i + 1)
                if (next == null || !isAppRow(next, panel)) continue
            }
            cleaned.add(item)
        }
        return cleaned
    }

    /** 系统主面板的数据：扫描所有窗口，找结构解析出的 UserListAdapter 数据字段。 */
    private fun systemPanelRows(panel: PanelAutoMapResult): List<Any?>? {
        try {
            val ulaDesc = panel.classes.userListAdapter
            if (ulaDesc == null) {
                d { "UserListAdapter class unavailable" }
                return null
            }
            val ulaName = panelClassName(ulaDesc) ?: return null
            val ulaData = panel.userListAdapter.dataField
            if (ulaData == null) {
                d { "UserListAdapter data field unavailable" }
                return null
            }
            val wmg = Class.forName("android.view.WindowManagerGlobal")
            val instance = wmg.getMethod("getInstance").invoke(null)
            val field = wmg.getDeclaredField("mViews").apply { isAccessible = true }
            val views = field.get(instance) as? List<*> ?: return null
            for (view in views) {
                if (view !is android.view.View) continue
                val adapter = findAdapter(view) ?: continue
                if (adapter.javaClass.name != ulaName) continue
                val rows = panelDataOf(adapter, ulaData.name)
                if (rows != null) {
                    d { "userListRows=" + rows.size }
                    return rows
                }
            }
            d { "UserListAdapter not found" }
            return null
        } catch (t: Throwable) {
            d(t) { "panel rows fail" }
            return null
        }
    }

    private fun findAdapter(view: android.view.View): Any? {
        if (view is android.view.ViewGroup) {
            for (i in 0 until view.childCount) {
                findAdapter(view.getChildAt(i))?.let { return it }
            }
        }
        return runCatching { view.javaClass.getMethod("getAdapter").invoke(view) }.getOrNull()
    }

    private fun panelDataOf(adapter: Any, dataFieldName: String): List<Any?>? {
        val field = findFieldByName(adapter.javaClass, dataFieldName) ?: return null
        @Suppress("UNCHECKED_CAST")
        return runCatching { field.get(adapter) as? List<Any?> }.getOrNull()
    }

    private fun reorderByUserXml(data: List<*>, source: Any, context: android.content.Context?, panel: PanelAutoMapResult): List<Any?>? {
        try {
            @Suppress("UNCHECKED_CAST")
            val items = data as List<Any?>
            val byAlias = HashMap<String, Any?>()
            for (item in items) {
                val alias = aliasOf(item, panel) ?: continue
                byAlias.putIfAbsent(alias, item)
            }
            // 列表对象本身是 java.util.ArrayList（boot loader），类加载器必须取条目自己的，
            // 否则加载 OEM 类会 ClassNotFoundException。
            val loader = items.firstOrNull { it != null }?.javaClass?.classLoader
                ?: source.javaClass.classLoader
            for (candidate in favoriteOrders(context)) {
                val order = candidate.specs.distinctBy { it.alias }
                if (order.isEmpty()) continue
                val picked = order.mapNotNull { spec ->
                    findExistingRow(byAlias, spec) ?: buildFavoriteItem(loader, context, spec, panel)
                }.distinctBy { aliasOf(it, panel) }
                if (picked.isEmpty()) {
                    d { "no match source=" + candidate.source + " order=" + order.size + " data=" + items.size }
                    continue
                }
                val groupTitles = items.filter { isTitleRow(it, panel) }
                val head = groupTitles.getOrNull(0)
                val second = groupTitles.getOrNull(1)
                // 收藏段按面板过滤名单剔除应用，并用它的别名给下面的「最近」去重（同 buildRows）。
                val favoriteRows = dropHidden(picked, panel)
                val favoriteAliases = favoriteRows.mapNotNull { aliasOf(it, panel) }
                // 最近打开：直接采用侧边栏基于使用情况访问权限统计出的名单。
                val recentItems = recentItems(loader, context, panel)
                d { "picked=" + picked.size + " recent=" + recentItems.size +
                    " second=" + (second != null) + " source=" + candidate.source }
                d { "recentAliases=" + recentItems.mapNotNull { aliasOf(it, panel) } }
                // ColorOS 15 的系统全部应用列表没有分组标题行（titles=0），这里自行造一个，
                // 否则最近标题会被后面的“第一标题改名为收藏”逻辑误当成收藏标题。
                val favoriteTitle = head ?: makeTitle(loader, null, "收藏", panel)
                val out = ArrayList<Any?>(picked.size + recentItems.size + 2)
                var favoriteTitleAdded = false
                if (favoriteRows.isNotEmpty()) {
                    favoriteTitle?.let {
                        out.add(it)
                        favoriteTitleAdded = true
                    }
                    out.addAll(favoriteRows)
                }
                // 最近：先按面板过滤名单剔除应用，再去掉收藏区已有的条目（菜单固定项不参与）。
                val recentVisible = dropHidden(recentItems, panel)
                val recentKept = keepByAlias(
                    recentVisible,
                    io.github.hoerire.free.logic.PanelListPolicy.dedupeRecent(
                        recentVisible.mapNotNull { aliasOf(it, panel) },
                        favoriteAliases,
                    ),
                    panel,
                )
                if (recentKept.isNotEmpty()) {
                    // 用和「收藏」完全相同的模板新建标题，保证这个头一定按标题布局渲染。
                    val recentTitle = makeTitle(loader, head ?: favoriteTitle, "最近", panel) ?: second
                    recentTitle?.let { out.add(it) }
                    out.addAll(recentKept)
                }
                // 标题后面没有条目会多出一个可展开箭头，空分组直接去掉。
                val cleaned = ArrayList<Any?>(out.size)
                for (i in out.indices) {
                    val item = out[i]
                    if (isTitleRow(item, panel)) {
                        val next = out.getOrNull(i + 1)
                        if (next == null || !isAppRow(next, panel)) continue
                    }
                    cleaned.add(item)
                }
                if (cleaned.isEmpty()) {
                    d { "reorderByUserXml: source=" + candidate.source + " 结果为空" }
                    continue
                }
                // 分组标题：收藏段与最近段。只有确实加入了收藏段时才把第一个标题改为「收藏」。
                val titles = cleaned.filter { isTitleRow(it, panel) }
                if (favoriteTitleAdded) {
                    titles.getOrNull(0)?.let { setTitle(it, "收藏", panel) }
                    titles.getOrNull(1)?.let { setTitle(it, "最近", panel) }
                } else {
                    titles.getOrNull(0)?.let { setTitle(it, "最近", panel) }
                }
                return cleaned
            }
            d { "reorderByUserXml: 无可用收藏来源 data=" + items.size }
            return null
        } catch (t: Throwable) {
            d(t) { "reorder fail" }
            return null
        }
    }

    /**
     * 用量统计缓存：进程内 → 落盘 → 现场查询。
     *
     * 现场查询是 7 天窗口（实测 180–320ms），是冷启动 [prepareAsync] 的大头。
     * 有缓存就立刻用缓存：过期也只是先用旧结果上屏，重查交给 [requestUsageRefresh]
     * 在后台做，这次打开不必等。完全没有缓存（首次运行/刚清数据）时保持原行为就地查一次，
     * 否则首屏会缺「最近」分组。
     */
    private fun cachedRecentRefs(
        manager: android.app.usage.UsageStatsManager,
        context: android.content.Context,
        end: Long,
        force: Boolean,
    ): List<RecentRef> {
        val cached = ensureUsageCacheLoaded(context)
        if (!force) {
            if (cached != null && end - usageRefsAt < USAGE_CACHE_TTL_MS) {
                d { "usage cache hit age=" + (end - usageRefsAt) + "ms" }
                return cached
            }
            // 只要手里还有一份旧结果就先上屏，重查交给后台；主线程在这里绝不查 UsageStats。
            // 没有任何缓存（首次运行/刚清过数据）时保持原行为：就地查一次，否则首屏会缺「最近」。
            if (cached != null) {
                d { "usage cache stale age=" + (end - usageRefsAt) + "ms refresh=background" }
                requestUsageRefresh(context)
                return cached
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
    private fun ensureUsageCacheLoaded(context: android.content.Context): List<RecentRef>? {
        usageRefs?.let { return it }
        if (usageCacheLoaded) return usageRefs
        synchronized(usageLock) {
            if (usageCacheLoaded) return usageRefs
            usageCacheLoaded = true
            val file = cacheFile(context, USAGE_CACHE_FILE) ?: return null
            return try {
                if (!file.exists()) return null
                val lines = file.readLines()
                if (lines.size < 3 || lines[0] != USAGE_CACHE_HEADER) return null
                val savedAt = lines[1].toLongOrNull() ?: return null
                val refs = ArrayList<RecentRef>(lines.size - 2)
                for (index in 2 until lines.size) {
                    parseRecentRef(lines[index])?.let { refs.add(it) }
                }
                if (refs.isEmpty()) return null
                usageRefs = refs
                usageRefsAt = savedAt
                d { "usage cache loaded=" + refs.size + " age=" + (System.currentTimeMillis() - savedAt) + "ms" }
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
        val file = cacheFile(context, USAGE_CACHE_FILE) ?: return
        val lines = ArrayList<String>(refs.size + 2)
        lines.add(USAGE_CACHE_HEADER)
        lines.add(at.toString())
        for (ref in refs) {
            lines.add(ref.packageName + "#" + ref.userId + "#" + (ref.activity ?: ""))
        }
        writeAtomically(file, lines.joinToString("\n"))
    }

    /** 后台补一次用量统计：不阻塞当前这次打开，算完会原地覆盖列表。 */
    private fun requestUsageRefresh(context: android.content.Context) {
        if (usageRefreshPending) return
        usageRefreshPending = true
        mainHandler.postDelayed({
            usageRefreshPending = false
            prepareAsync(context, force = true, forceUsage = true)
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
        val ordered = LinkedHashMap<String, RecentRef>()
        try {
            val events = manager.queryEvents(end - RECENT_WINDOW_MS, end)
            val event = android.app.usage.UsageEvents.Event()
            val hits = ArrayList<Pair<Long, RecentRef>>()
            while (events.hasNextEvent()) {
                events.getNextEvent(event)
                if (event.eventType == android.app.usage.UsageEvents.Event.MOVE_TO_FOREGROUND) {
                    val pkg = event.packageName ?: continue
                    hits.add(event.timeStamp to RecentRef(pkg, 0, null))
                }
            }
            hits.sortByDescending { it.first }
            hits.forEach { (_, ref) -> ordered.putIfAbsent(ref.key, ref) }
        } catch (t: Throwable) {
            d(t) { "recent: queryEvents fail" }
        }
        if (ordered.size < 3) {
            // 合并结果不足三项时补充聚合统计；按最近使用时间排序，保留已有优先级。
            val stats = try {
                manager.queryUsageStats(
                    android.app.usage.UsageStatsManager.INTERVAL_DAILY,
                    end - RECENT_WINDOW_MS,
                    end,
                )
            } catch (t: Throwable) {
                null
            } ?: emptyList()
            stats.asSequence()
                .filter { it.lastTimeUsed > 0 && it.totalTimeInForeground > 0 }
                .sortedByDescending { it.lastTimeUsed }
                .forEach { stat ->
                    val ref = RecentRef(stat.packageName, 0, null)
                    ordered.putIfAbsent(ref.key, ref)
                }
        }
        return ordered.values.toList()
    }

    /**
     * 「最近打开的应用」：侧边栏本身就是按「使用情况访问权限」统计的，
     * 这里直接用同一个 UsageStatsManager 查，按最后使用时间倒序，再映射成面板条目。
     *
     * 分身（u998 / u999）与主应用**包名相同**：UsageStats 的事件只带包名，分身在这一步
     * 就会和主应用合并。因此分身只能靠 system_server 推送的那一份（带 userId）补齐。
     */
    private fun recentItems(
        loader: ClassLoader,
        context: android.content.Context?,
        panel: PanelAutoMapResult,
        forceUsage: Boolean = false,
    ): List<Any?> {
        if (context == null) {
            d { "recent: no context" }
            return emptyList()
        }
        val manager = context.getSystemService(android.app.usage.UsageStatsManager::class.java)
        if (manager == null) {
            d { "recent: no UsageStatsManager" }
            return emptyList()
        }
        val end = System.currentTimeMillis()
        // 用「切到前台」事件排真实先后；queryUsageStats 的 lastTimeUsed 是按桶聚合的，排序会变成近似字母序。
        // 键是 `包名#userId`：主用户 0，分身是自己的 userId，不能并成一条。
        val ordered = LinkedHashMap<String, RecentRef>()
        // 先放 system_server 推来的最近任务：ColorOS 不把游戏写进 UsageStats，靠它补；
        // 分身也只有这条路带得上 userId。
        sidebarRecents.forEach { raw ->
            parseRecentRef(raw)?.let { ordered.putIfAbsent(it.key, it) }
        }
        // 用量统计走缓存（进程内 + 落盘）：过期后先用旧结果上屏，重查交给后台 prepareAsync。
        cachedRecentRefs(manager, context, end, forceUsage).forEach { ref ->
            ordered.putIfAbsent(ref.key, ref)
        }
        ordered.remove("com.coloros.smartsidebar#0")
        ordered.remove("android#0")
        d { "usage pkgs=" + ordered.size + " " + ordered.keys.take(12) }
        val self = context.packageName
        val picked = ordered.values.asSequence()
            .filterNot { it.packageName == self }
            .mapNotNull { ref -> buildRecentItem(loader, context, ref, panel) }
            .toList()
            // 分身与主应用的 alias 必须不同：分身的 alias 是 `包名#userId`，主应用是 `包名#activity`。
            .distinctBy { aliasOf(it, panel) }
        d { "recent built=" + picked.size + " " + picked.mapNotNull { aliasOf(it, panel) }.take(12) }
        return picked
    }

    /** 一条「最近」引用：主用户 `包名`，分身 `包名#userId`（可带 activity 提示）。 */
    private data class RecentRef(
        val packageName: String,
        val userId: Int,
        val activity: String?,
    ) {
        val key: String get() = "$packageName#$userId"
    }

    /**
     * 解析 system_server 推来的条目。
     *
     * 三种形态：`包名`（主用户）、`包名#userId`（分身，activity 自己解析）、
     * `包名#userId#activity`（分身，activity 由推送方给出）。
     */
    private fun parseRecentRef(raw: String): RecentRef? {
        val parts = raw.split('#')
        val pkg = parts.firstOrNull()?.takeIf { it.isNotEmpty() } ?: return null
        if (parts.size >= 2) {
            val userId = parts[1].toIntOrNull()
            if (userId != null && userId > 0) {
                return RecentRef(pkg, userId, parts.getOrNull(2)?.takeIf { it.isNotEmpty() })
            }
        }
        return RecentRef(pkg, 0, null)
    }

    private fun buildRecentItem(
        loader: ClassLoader,
        context: android.content.Context,
        ref: RecentRef,
        panel: PanelAutoMapResult,
    ): Any? {
        if (ref.userId > 0) return buildCloneItem(loader, context, ref, panel)
        val activity = activityOf(context, ref.packageName) ?: return null
        return buildAliasItem(loader, context, ref.packageName + "#" + activity, panel)
    }

    /**
     * 分身条目：必须带上 `mutiUserId`，否则点下去会落回主应用。
     *
     * 优先让系统的 LauncherAppProxy 现造 bean：那正是侧边栏「全部应用」里分身条目
     * 的来源（创建方法及其参数语义由 PanelAutoMap 结构解析），别名、缓存与点击路由
     * 都与原生一致。反射失败时才按 EntryBean 结构自行构造。
     */
    private fun buildCloneItem(
        loader: ClassLoader,
        context: android.content.Context,
        ref: RecentRef,
        panel: PanelAutoMapResult,
    ): Any? = buildCloneItem(loader, context, ref.packageName, ref.userId, ref.activity, panel)

    /** 分身条目：按 pkg / userId / activityHint 构造，activityHint 缺省时才查启动入口。 */
    private fun buildCloneItem(
        loader: ClassLoader,
        context: android.content.Context?,
        pkg: String,
        userId: Int,
        activityHint: String?,
        panel: PanelAutoMapResult,
    ): Any? {
        val activity = activityHint?.takeIf { it.isNotEmpty() && it != "null" }
            ?: context?.let { cloneActivityOf(it, pkg, userId) }
            ?: return null
        nativeCloneBean(loader, pkg, activity, userId, panel)?.let { return it }
        return buildAppItem(loader, context, pkg, activity, userId, panel)
    }

    /** 分身用户里该包的启动入口；拿不到返回 null。 */
    private fun cloneActivityOf(
        context: android.content.Context,
        pkg: String,
        userId: Int,
    ): String? = try {
        val user = android.os.UserHandle.getUserHandleForUid(userId * PER_USER_RANGE)
        val launcherApps = context.getSystemService(android.content.pm.LauncherApps::class.java)
        // 取第一个入口即可：分身与主应用组件名通常一致，点击路由按 mutiUserId 分用户。
        launcherApps
            ?.getActivityList(pkg, user)
            ?.firstOrNull()
            ?.componentName
            ?.className
    } catch (_: Throwable) {
        null
    }

    /** 让侧边栏自己的 `LauncherAppProxy` 产出分身 bean（与原生「全部应用」里的完全一致）。 */
    private fun nativeCloneBean(
        loader: ClassLoader,
        pkg: String,
        activity: String,
        userId: Int,
        panel: PanelAutoMapResult,
    ): Any? = try {
        val proxyDesc = panel.classes.launcherProxy ?: return null
        val proxyName = panelClassName(proxyDesc) ?: return null
        val proxyClass = loader.loadClass(proxyName)
        val api = panel.launcherProxy
        val singletonField = api.singletonField
        val proxy: Any? =
            singletonField?.let { sf ->
                runCatching { findFieldByName(proxyClass, sf.name)?.get(null) }.getOrNull()
            }
        if (proxy == null) {
            d { "nativeCloneBean: LauncherAppProxy singleton unavailable" }
            return null
        }
        val proxyObj: Any = proxy
        runCatching { invokeMethod(proxyObj, proxyClass, api.loadAllIfNeeded) }
        fun callClone(symbol: PanelSymbol?, roles: List<String>): Any? {
            if (symbol == null) return null
            val sym: PanelSymbol = symbol
            if (roles.size != sym.params.size) return null
            val argRoles = roles
            val values = mapOf<String, Any?>(
                "pkg" to pkg,
                "activity" to activity,
                "userId" to userId,
                "isCloned" to (userId != 0),
            )
            val args = ArrayList<Any?>(argRoles.size)
            for (role in argRoles) {
                val value = values[role] ?: return null
                args.add(value)
            }
            return runCatching { invokeMethod(proxyObj, proxyClass, sym, *args.toTypedArray()) }.getOrNull()
        }
        val bean =
            callClone(api.findInCache, api.findParams)
                ?: callClone(api.createAndAdd, api.createParams)
                ?: return null
        wrapAppLabelData(loader, bean, panel)
    } catch (t: Throwable) {
        d(t) { "nativeCloneBean fail " + pkg }
        null
    }

    /** 应用显示名。 */
    private fun labelOf(context: android.content.Context?, pkg: String): String? = try {
        val pm = context?.packageManager ?: return null
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    } catch (_: Throwable) {
        null
    }

    /** 系统启动器里该包的入口 Activity；拿不到返回 null。 */
    private fun activityOf(context: android.content.Context, pkg: String): String? = try {
        context.packageManager.getLaunchIntentForPackage(pkg)?.component?.className
    } catch (_: Throwable) {
        null
    }

    /** 按 alias 造条目：`pkg#activity` 是应用/快捷入口，`pkg#userId`/`pkg#activity#userId` 是分身，无 # 的是工具。 */
    private fun buildAliasItem(loader: ClassLoader, context: android.content.Context?, alias: String, panel: PanelAutoMapResult): Any? {
        val parsed = PanelFavoriteEntryPolicy.parseAlias(alias)
        if (parsed.hasSeparator && parsed.userId > 0) {
            val pkg = parsed.pkg.takeIf { it.isNotEmpty() && it != "null" }
            if (pkg == null) {
                d { "buildAliasItem: clone missing pkg alias=" + alias }
                return null
            }
            val hint = parsed.activity
            val item = buildCloneItem(loader, context, pkg, parsed.userId, hint, panel)
            if (item == null) {
                d { "buildAliasItem: clone fail alias=" + alias + " pkg=" + pkg + " userId=" + parsed.userId + " hint=" + hint }
            }
            return item
        }
        // 工具（无 #）与普通条目优先由系统 ToolProxy 解析（含标签、图标与点击路由），失败时再构造 EntryBean。
        buildItem(loader, alias, panel)?.let { return it }
        if (!parsed.hasSeparator) return null
        val pkg = parsed.pkg.takeIf { it.isNotEmpty() && it != "null" } ?: return null
        val activity = parsed.activity?.takeIf { it.isNotEmpty() && it != "null" } ?: return null
        return buildAppItem(loader, context, pkg, activity, 0, panel)
    }

    /**
     * 按收藏 XML 条目构造面板行：分身必须带 mutiUserId 与其 Activity，主应用保留 ToolProxy 优先。
     */
    private fun buildFavoriteItem(
        loader: ClassLoader,
        context: android.content.Context?,
        spec: FavoriteItemSpec,
        panel: PanelAutoMapResult,
    ): Any? {
        val target = try {
            PanelFavoriteEntryPolicy.resolve(spec)
        } catch (t: Throwable) {
            d(t) { "buildFavoriteItem: resolve fail alias=" + spec.alias }
            return null
        }
        if (target == null) {
            d { "buildFavoriteItem: resolve null alias=" + spec.alias + " type=" + spec.type }
            return null
        }
        if (target.isTool) {
            val tool = buildAliasItem(loader, context, target.alias, panel)
            if (tool == null) d { "buildFavoriteItem: tool fail alias=" + target.alias }
            return tool
        }
        val pkg = target.pkg?.takeIf { it.isNotEmpty() && it != "null" }
        if (pkg == null) {
            d { "buildFavoriteItem: no pkg alias=" + target.alias + " type=" + spec.type }
            return null
        }
        if (target.userId > 0) {
            val item = buildCloneItem(loader, context, pkg, target.userId, target.activity, panel)
            if (item == null) {
                d {
                    "buildFavoriteItem: clone fail alias=" + target.alias +
                        " pkg=" + pkg + " userId=" + target.userId + " hint=" + target.activity
                }
            }
            return item
        }
        // 主应用：先保留 ToolProxy 优先，失败再用解析出的 pkg/activity 构造 EntryBean。
        buildItem(loader, target.alias, panel)?.let { return it }
        val activity = target.activity?.takeIf { it.isNotEmpty() && it != "null" }
            ?: context?.let { activityOf(it, pkg) }
        if (activity == null) {
            d { "buildFavoriteItem: app missing activity alias=" + target.alias + " pkg=" + pkg }
            return null
        }
        val app = buildAppItem(loader, context, pkg, activity, 0, panel)
        if (app == null) d { "buildFavoriteItem: app fail alias=" + target.alias + " pkg=" + pkg }
        return app
    }

    /** 在系统现有行里按 XML alias 查找，找不到时再尝试原生三段 alias。 */
    private fun findExistingRow(byAlias: Map<String, Any?>, spec: FavoriteItemSpec): Any? {
        byAlias[spec.alias]?.let { return it }
        val target = try {
            PanelFavoriteEntryPolicy.resolve(spec)
        } catch (t: Throwable) {
            d(t) { "findExistingRow: resolve fail alias=" + spec.alias }
            return null
        } ?: return null
        if (target.isTool) return null
        val pkg = target.pkg?.takeIf { it.isNotEmpty() && it != "null" } ?: return null
        val canonical = PanelFavoriteEntryPolicy.canonicalAlias(pkg, target.activity, target.userId)
        if (canonical == spec.alias) return null
        return byAlias[canonical]
    }

    /**
     * 造一个应用条目：按结构解析出的 EntryBean 5 参构造（参数语义顺序）→ AppLabelData。
     *
     * `mutiUserId` 必须写对：0 是主用户，分身要写自己的 userId，否则点击会落回主应用。
     * 分身 alias 与系统原生一致，用 `包名#activity#userId`（ColorOsAllAppsContent 按三段解析 userId）；
     * 模块 PinnedTarget.Sidebar 的 `包名#userId` 是另一套 identity，不在这里改动。
     */
    private fun buildAppItem(
        loader: ClassLoader,
        context: android.content.Context?,
        pkg: String,
        activity: String,
        userId: Int = 0,
        panel: PanelAutoMapResult,
    ): Any? = try {
        val entryDesc = panel.classes.entryBean ?: throw IllegalStateException("EntryBean class unavailable")
        val entryName = panelClassName(entryDesc) ?: throw IllegalStateException("EntryBean class invalid")
        val beanCls = loader.loadClass(entryName)
        val ctorSym = panel.labels.entryFiveArgCtor
            ?: throw NoSuchMethodException("EntryBean 5 参构造未解析")
        val semantics = panel.labels.entryFiveArgCtorParams
        if (semantics.size != ctorSym.params.size) {
            throw IllegalStateException("EntryBean 5 参构造语义顺序未解析")
        }
        val ctor = findCtor(beanCls, ctorSym) ?: throw NoSuchMethodException("EntryBean 5 参构造未找到")
        val alias = PanelFavoriteEntryPolicy.canonicalAlias(pkg, activity, userId)
        val values = mapOf<String, Any?>(
            "alias" to alias,
            "pkg" to pkg,
            "activity" to activity,
            "type" to 2,
            "mutiUserId" to userId,
            "isCloned" to (userId != 0),
        )
        val args = semantics.map { role -> values[role] ?: throw IllegalStateException("未知构造参数语义 " + role) }
        val bean = ctor.newInstance(*args.toTypedArray())
        // 面板标签取自 ItemBean 的 label 字段（结构解析）；构造出的 bean 不含该字段，需单独写入。
        val label = labelOf(context, pkg)
        if (!label.isNullOrEmpty()) {
            val labelField = panel.labels.entryFields["label"]
            if (labelField != null) writeInstanceField(bean, labelField, label)
        }
        // 分身图标由系统画角标，主用户不画。侧边栏按 isCloned/mutiUserId 判断，构造时已带上。
        wrapAppLabelData(loader, bean, panel)
    } catch (t: Throwable) {
        d(t) { "buildAppItem fail " + pkg }
        null
    }

    /** 把 EntryBean 包成面板认识的 AppLabelData。 */
    private fun wrapAppLabelData(loader: ClassLoader, bean: Any, panel: PanelAutoMapResult): Any? = try {
        val dataDesc = panel.classes.appLabelData ?: return null
        val dataName = panelClassName(dataDesc) ?: return null
        val ald = loader.loadClass(dataName)
        val ctor =
            findCtor(ald, panel.labels.appLabelCtorEntry)
                ?: ald.declaredConstructors.firstOrNull {
                    it.parameterCount == 1 && it.parameterTypes[0].isInstance(bean)
                }?.apply { isAccessible = true }
        ctor?.newInstance(bean)
    } catch (t: Throwable) {
        d(t) { "wrapAppLabelData fail" }
        null
    }

    /**
     * 造一个和 [template] 同 viewType 的分组标题。
     * 系统按 viewType 字段选布局，复用普通条目枚举值会被当成普通图标；这里直接拷贝模板的
     * 枚举值，没有模板时回退到 4 个 APK 均保留的标题枚举常量。
     */
    private fun makeTitle(loader: ClassLoader, template: Any?, text: String, panel: PanelAutoMapResult): Any? = try {
        val titleDesc = panel.classes.titleLabelData ?: return null
        val titleName = panelClassName(titleDesc) ?: return null
        val cls = loader.loadClass(titleName)
        val ctor = findCtor(cls, panel.labels.titleCtor)
            ?: throw NoSuchMethodException("TitleLabelData 构造未解析")
        val item = ctor.newInstance(text, text)
        val vtField = panel.labels.viewTypeField
        val templateType =
            if (template != null && vtField != null) {
                readInstanceField(template, vtField.name)
            } else {
                null
            }
        val type = templateType ?: fallbackTitleViewType(loader, panel)
        if (type != null) {
            val viewType: Any = type
            val setter = panel.labels.setViewType
            val invoked =
                if (setter != null) {
                    runCatching { invokeMethod(item, cls, setter, viewType); true }.getOrDefault(false)
                } else {
                    false
                }
            if (!invoked && vtField != null) writeInstanceField(item, vtField.name, viewType)
        }
        d { "made title=" + text + " viewType=" + type }
        item
    } catch (t: Throwable) {
        d(t) { "make title fail" }
        null
    }

    private fun fallbackTitleViewType(loader: ClassLoader, panel: PanelAutoMapResult): Any? {
        val vtField = panel.labels.viewTypeField ?: return null
        val vtName = panelClassName(vtField.type) ?: return null
        val vtCls = runCatching { loader.loadClass(vtName) }.getOrNull() ?: return null
        return runCatching { vtCls.getField("ALL_APP_TABLE_TOOL").get(null) }.getOrNull()
    }

    /** 改写分组标题文本：只写结构解析出的 TitleLabelData text/key 字段。 */
    private fun setTitle(item: Any, text: String, panel: PanelAutoMapResult?) {
        try {
            if (panel == null) return
            val textField = panel.labels.textField?.name
            val keyField = panel.labels.keyField?.name
            if (textField != null) writeInstanceField(item, textField, text)
            if (keyField != null) writeInstanceField(item, keyField, text)
            d { "title -> " + text }
        } catch (t: Throwable) {
            d(t) { "set title fail" }
        }
    }

    /** 用系统 ToolProxy 取 EntryBean，再包成 AppLabelData。 */
    private fun buildItem(loader: ClassLoader, alias: String, panel: PanelAutoMapResult): Any? = try {
        val toolDesc = panel.classes.toolProxy
        if (toolDesc == null) {
            null
        } else {
            val toolName = panelClassName(toolDesc)
            if (toolName == null) {
                null
            } else {
                val proxyClass = loader.loadClass(toolName)
                val api = panel.toolProxy
                var instance: Any? = null
                val getInstance = api.getInstance
                if (getInstance != null) {
                    instance = runCatching { invokeMethod(null, proxyClass, getInstance) }.getOrNull()
                }
                if (instance == null) {
                    val singleton = api.singletonField
                    if (singleton != null) {
                        val sf = singleton
                        instance = runCatching { findFieldByName(proxyClass, sf.name)?.get(null) }.getOrNull()
                    }
                }
                if (instance == null) {
                    val init = api.initInstance
                    if (init != null) {
                        instance = runCatching { invokeMethod(null, proxyClass, init) }.getOrNull()
                        if (instance == null) {
                            val singleton = api.singletonField
                            if (singleton != null) {
                                val sf = singleton
                                instance = runCatching { findFieldByName(proxyClass, sf.name)?.get(null) }.getOrNull()
                            }
                        }
                    }
                }
                val inst = instance
                if (inst == null) {
                    null
                } else {
                    val getBean = api.getBean
                    var bean: Any? =
                        if (getBean != null) {
                            runCatching { invokeMethod(inst, proxyClass, getBean, alias) }.getOrNull()
                        } else {
                            null
                        }
                    // 仅在工具 alias（不含 #）首次未命中时尝试一次按需加载。
                    val load = api.loadIfNeeded
                    if (bean == null && getBean != null && load != null && alias.indexOf('#') < 0 &&
                        toolLoadAttempted.compareAndSet(false, true)
                    ) {
                        runCatching { invokeMethod(inst, proxyClass, load) }
                        bean = runCatching { invokeMethod(inst, proxyClass, getBean, alias) }.getOrNull()
                    }
                    if (bean == null) null else wrapAppLabelData(loader, bean, panel)
                }
            }
        }
    } catch (t: Throwable) {
        d(t) { "build fail " + alias }
        null
    }

    private fun entryBeanOf(item: Any?, panel: PanelAutoMapResult): Any? {
        if (item == null) return null
        val beanField = panel.labels.entryBeanField ?: return null
        val field = findFieldByName(item.javaClass, beanField.name) ?: return null
        return runCatching { field.get(item) }.getOrNull()
    }

    private fun aliasOf(item: Any?, panel: PanelAutoMapResult?): String? = try {
        if (panel == null) {
            null
        } else {
            val bean = entryBeanOf(item, panel) ?: return null
            val aliasField = panel.labels.entryFields["alias"] ?: return null
            readInstanceField(bean, aliasField) as? String
        }
    } catch (_: Throwable) {
        null
    }

    /**
     * 条目所属包名。
     *
     * 优先读 EntryBean 的 pkg 字段；取不到时退回 alias 前缀：
     * 主应用的 alias 是 包名#Activity，分身是 包名#Activity#userId（旧推送别名 包名#userId），都在第一个 # 之前。
     */
    private fun packageOf(item: Any?, panel: PanelAutoMapResult?): String? {
        val fromBean =
            try {
                val bean = if (panel != null) entryBeanOf(item, panel) else null
                val pkgField = panel?.labels?.entryFields?.get("pkg")
                if (bean != null && pkgField != null) {
                    readInstanceField(bean, pkgField) as? String
                } else {
                    null
                }
            } catch (_: Throwable) {
                null
            }
        if (!fromBean.isNullOrEmpty()) return fromBean
        return aliasOf(item, panel)?.substringBefore('#')?.takeIf { it.isNotEmpty() }
    }

    /** 快照提供者：侧边栏进程安装钩子时注入（[bindSettings]），应用进程没有也不影响。 */
    @Volatile
    private var settings: (() -> io.github.hoerire.free.config.ModuleSettingsSnapshot)? = null

    /**
     * 绑定设置来源。
     *
     * 侧边栏进程里由 [io.github.hoerire.free.hook.SidebarHookInstaller] 传进来；
     * 读的是同一个 [io.github.hoerire.free.runtime.ProcessConfiguration] 快照，
     * 因此改设置后不需要重开面板（广播会让快照重读）。
     */
    fun bindSettings(provider: () -> io.github.hoerire.free.config.ModuleSettingsSnapshot) {
        settings = provider
    }

    /** 当前生效的隐藏名单（来自模块设置）。 */
    private fun hiddenPackages(): List<String> =
        settings?.invoke()?.panelHiddenPackages ?: emptyList()

    /** 按允许的别名白名单保留条目，顺序跟随原列表。 */
    private fun keepByAlias(items: List<Any?>, allowed: List<String>, panel: PanelAutoMapResult): List<Any?> {
        if (allowed.isEmpty()) return emptyList()
        val keep = allowed.toHashSet()
        return items.filter { item ->
            val alias = aliasOf(item, panel) ?: return@filter true
            keep.contains(alias)
        }
    }

    /** 按面板过滤名单剔除应用；非应用条目（分组标题、工具）原样保留。 */
    private fun dropHidden(items: List<Any?>, panel: PanelAutoMapResult): List<Any?> {
        val hidden = hiddenPackages()
        if (hidden.isEmpty()) return items
        val out = ArrayList<Any?>(items.size)
        var dropped = 0
        for (item in items) {
            // 只有应用条目带包名；标题与工具取不到，上游返回 null 时一律保留。
            if (io.github.hoerire.free.logic.PanelListPolicy.isHidden(packageOf(item, panel), hidden)) {
                dropped++
                continue
            }
            out.add(item)
        }
        if (dropped > 0) d { "hidden dropped=" + dropped }
        return out
    }

    private fun isTitleRow(item: Any?, panel: PanelAutoMapResult): Boolean {
        if (item == null) return false
        val desc = panel.classes.titleLabelData ?: return false
        val name = panelClassName(desc) ?: return false
        return item.javaClass.name == name
    }

    private fun isAppRow(item: Any?, panel: PanelAutoMapResult): Boolean {
        if (item == null) return false
        val desc = panel.classes.appLabelData ?: return false
        val name = panelClassName(desc) ?: return false
        return item.javaClass.name == name
    }

    private fun findFieldByName(cls: Class<*>, name: String): Field? {
        var current: Class<*>? = cls
        var guard = 0
        while (current != null && current != Any::class.java && guard++ < 64) {
            val c = current
            val field = runCatching { c.getDeclaredField(name) }.getOrNull()
            if (field != null) {
                runCatching { field.isAccessible = true }
                return field
            }
            current = c.superclass
        }
        return null
    }

    private fun readInstanceField(target: Any, name: String): Any? {
        val field = findFieldByName(target.javaClass, name) ?: return null
        return runCatching { field.get(target) }.getOrNull()
    }

    private fun writeInstanceField(target: Any, name: String, value: Any?) {
        val field = findFieldByName(target.javaClass, name) ?: return
        runCatching { field.set(target, value) }
    }

    private fun descriptorOf(type: Class<*>): String = when {
        type.isPrimitive -> when (type.name) {
            "int" -> "I"
            "boolean" -> "Z"
            "long" -> "J"
            "float" -> "F"
            "double" -> "D"
            "short" -> "S"
            "byte" -> "B"
            "char" -> "C"
            "void" -> "V"
            else -> "V"
        }
        type.isArray -> "[" + descriptorOf(type.componentType!!)
        else -> "L" + type.name.replace('.', '/') + ";"
    }

    private fun findCtor(cls: Class<*>, symbol: PanelSymbol?): java.lang.reflect.Constructor<*>? {
        if (symbol == null) return null
        val sym: PanelSymbol = symbol
        val ctor =
            cls.declaredConstructors.firstOrNull { c ->
                c.parameterCount == sym.params.size &&
                    c.parameterTypes.indices.all { i -> descriptorOf(c.parameterTypes[i]) == sym.params[i] }
            } ?: return null
        runCatching { ctor.isAccessible = true }
        return ctor
    }

    private fun findMethodInHierarchy(cls: Class<*>, symbol: PanelSymbol): Method? {
        var current: Class<*>? = cls
        var guard = 0
        while (current != null && guard++ < 64) {
            val c = current
            val methods = runCatching { c.declaredMethods }.getOrNull()
            if (methods != null) {
                val found =
                    methods.firstOrNull { m ->
                        m.name == symbol.name && m.parameterCount == symbol.params.size &&
                            descriptorOf(m.returnType) == symbol.ret &&
                            m.parameterTypes.indices.all { i -> descriptorOf(m.parameterTypes[i]) == symbol.params[i] }
                    }
                if (found != null) {
                    runCatching { found.isAccessible = true }
                    return found
                }
            }
            current = c.superclass
        }
        return null
    }

    private fun invokeMethod(target: Any?, cls: Class<*>, symbol: PanelSymbol?, vararg args: Any?): Any? {
        if (symbol == null) return null
        val method = findMethodInHierarchy(cls, symbol) ?: return null
        val receiver = if (Modifier.isStatic(method.modifiers)) null else target
        return method.invoke(receiver, *args)
    }

    /**
     * 收藏顺序候选列表，按优先级：
     * 1. 用户 XML（系统侧边栏编辑过收藏后写出的权威顺序）；
     * 2. 系统资源里的默认用户列表（ColorOS 15 从未写过 XML 时，系统自身也回退到这里）；
     * 3. 模块自己的置顶项（系统资源也拿不到时的兜底）。
     */
    private fun favoriteOrders(context: android.content.Context?): List<FavoriteOrder> {
        val out = ArrayList<FavoriteOrder>(3)
        readUserXmlOrder(context)?.let { out.add(FavoriteOrder(it, "userXml", strictToolCheck = true)) }
        readDefaultResourceOrder(context)?.let { out.add(FavoriteOrder(it, "defaultResource", strictToolCheck = false)) }
        readPinnedOrder()?.let { out.add(FavoriteOrder(it, "modulePinned", strictToolCheck = false)) }
        return out
    }

    private fun userXmlFile(context: android.content.Context?): File =
        context?.filesDir?.let { File(it, "edge_panel/coloros_ep_entry_user.xml") } ?: XML

    /** 按文件里的先后顺序返回收藏条目属性（工具 0 / 应用与快捷入口 2），保留分身相关字段。 */
    private fun readUserXmlOrder(context: android.content.Context?): List<FavoriteItemSpec>? = try {
        val file = userXmlFile(context)
        if (!file.exists()) {
            d { "xml missing: " + file }
            null
        } else {
            val specs = PanelFavoriteEntryPolicy.parseUserXml(file.readText())
            if (specs.isEmpty()) {
                d { "xml empty: " + file }
                null
            } else {
                specs
            }
        }
    } catch (t: Throwable) {
        d(t) { "read xml fail" }
        null
    }

    /**
     * 读取侧边栏 APK 自带的默认 `coloros_ep_entry_user` 资源（ColorOS 15/17 都在，
     * 15 的默认收藏就是这份；`<list type="normal|exp|light">` 优先取 normal）。
     * 不按包名硬编码：用当前侧边栏上下文自己的 packageName 查资源。
     */
    private fun readDefaultResourceOrder(context: android.content.Context?): List<FavoriteItemSpec>? {
        val ctx = context ?: return null
        val res = ctx.resources
        val id = runCatching {
            res.getIdentifier("coloros_ep_entry_user", "xml", ctx.packageName)
        }.getOrDefault(0)
        if (id == 0) {
            d { "default xml resource unavailable package=" + ctx.packageName }
            return null
        }
        var opened: android.content.res.XmlResourceParser? = null
        return try {
            val parser = res.getXml(id)
            opened = parser
            val lists = LinkedHashMap<String, ArrayList<FavoriteItemSpec>>()
            var listType: String? = null
            var attrs: HashMap<String, String>? = null
            var body = StringBuilder()
            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                when (event) {
                    XmlPullParser.START_TAG -> {
                        when (parser.name?.lowercase().orEmpty()) {
                            "list" -> listType = parser.getAttributeValue(null, "type")?.lowercase().orEmpty()
                            "item" -> {
                                val map = HashMap<String, String>()
                                for (i in 0 until parser.attributeCount) {
                                    map[parser.getAttributeName(i).lowercase()] = parser.getAttributeValue(i)
                                }
                                attrs = map
                                body = StringBuilder()
                            }
                        }
                    }
                    XmlPullParser.TEXT -> {
                        if (attrs != null) body.append(parser.text.orEmpty())
                    }
                    XmlPullParser.END_TAG -> {
                        when (parser.name?.lowercase().orEmpty()) {
                            "item" -> {
                                val map = attrs
                                if (map != null) {
                                    val spec = PanelFavoriteEntryPolicy.specFromAttributes(map, body.toString())
                                    if (spec != null) {
                                        lists.getOrPut(listType ?: "") { ArrayList() }.add(spec)
                                    }
                                }
                                attrs = null
                                body = StringBuilder()
                            }
                            "list" -> listType = null
                        }
                    }
                }
                event = parser.next()
            }
            val chosen = PanelFavoriteEntryPolicy.selectDefaultList(lists)
            if (chosen == null) {
                d { "default xml resource empty keys=" + lists.keys }
                null
            } else {
                d { "default xml resource specs=" + chosen.size + " lists=" + lists.mapValues { it.value.size } }
                chosen
            }
        } catch (t: Throwable) {
            d(t) { "read default xml resource fail" }
            null
        } finally {
            runCatching { opened?.close() }
        }
    }

    /** 模块自己的置顶项映射成收藏条目（仅在系统用户 XML 与默认资源都不可用时兜底）。 */
    private fun readPinnedOrder(): List<FavoriteItemSpec>? {
        val snapshot = settings?.invoke() ?: return null
        val targets = snapshot.pinnedTargets + snapshot.alternatePinnedTargets
        if (targets.isEmpty()) return null
        val specs = PanelFavoriteEntryPolicy.fromPinnedTargets(targets)
        if (specs.isEmpty()) return null
        d { "pinned fallback targets=" + targets.size + " specs=" + specs.size }
        return specs
    }

    /** Android 每个用户占用的 uid 区间：`uid / 100000` 即 userId。 */
    private const val PER_USER_RANGE = 100_000
}
