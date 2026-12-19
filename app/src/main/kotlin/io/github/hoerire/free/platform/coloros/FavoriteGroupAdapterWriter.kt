package io.github.hoerire.free.platform.coloros

import io.github.hoerire.free.apps.PanelAutoMapResult
import io.github.hoerire.free.logic.FavoriteGroupRowRules
import io.github.hoerire.free.logic.FavoriteGroupStaleCheck

/**
 * 适配器列表的原地改写：把算好的行列表写回面板适配器的数据字段，并统一处理数据变更通知。
 *
 * 改写不更换列表对象：清空并填充原列表，需要可见时才显式 notify 一次，避免重建与掉帧；
 * 适配器的数据观察者会在系统重灌原厂数据时再次调用 [apply] 覆盖回来。
 * 是否需要重排、重排后是否需要通知的判断在 logic/FavoriteGroupStaleCheck。
 *
 * @param panelSource 面板结构解析结果的来源。
 * @param prepared 后台预计算结果。
 * @param cache 落盘还原结果；冷启动时先用它上屏。
 * @param builder 没有预计算结果时按当前列表现场重排。
 * @param filter 按「面板过滤」名单筛选行。
 * @param settings 模块设置；「系统原生」数据源的过滤名单读自该入口。
 * @param log 排障日志；受「诊断模式」控制。
 */
internal class FavoriteGroupAdapterWriter(
    private val panelSource: FavoriteGroupPanelSource,
    private val prepared: FavoriteGroupPreparedState,
    private val cache: FavoriteGroupRowsCache,
    private val builder: FavoriteGroupRowBuilder,
    private val filter: FavoriteGroupRowFilter,
    private val settings: FavoriteGroupSettingsSource,
    private val log: (Throwable?, () -> String) -> Unit,
) {
    private fun d(throwable: Throwable? = null, message: () -> String) = log(throwable, message)

    private val access = FavoriteGroupRowAccess
    private val reflect = FavoriteGroupPanelReflection

    /** 每个 adapter 第一次注入前的原始列表；后续注入都以它为基准。 */
    private val originals = java.util.WeakHashMap<Any, List<*>>()

    /** 最近一次成功重排的结果：重排失败时沿用该结果，不回退为系统原始列表。 */
    @Volatile
    private var lastGood: List<Any?>? = null

    /** 正在由本类广播数据变更；自身触发的 hook 通过 [isNotifying] 去重。 */
    @Volatile
    private var notifying = false

    /** 最近一次注入过的 adapter，用于「算完就地回写」。 */
    private var appliedAdapter: java.lang.ref.WeakReference<Any>? = null

    @Volatile
    private var applyObserverToken: Any? = null
    @Volatile
    private var applyObserver: ((Any) -> Unit)? = null

    /** 最近一次成功重排的结果；尚未成功时为 null。 */
    val lastGoodRows: List<Any?>? get() = lastGood

    /** 最近一次注入过的 adapter；尚未注入或已被回收时为 null。 */
    fun appliedAdapter(): Any? = appliedAdapter?.get()

    /** 算完就地回写后的通知：有观察者时由它决定是否与何时 notify，否则直接 notify。 */
    fun notifyApplied(adapter: Any, context: android.content.Context?) {
        val observer = applyObserver
        if (observer != null) {
            runCatching { observer(adapter) }
                .onFailure { d(it) { "prepareAsync: observer callback fail" } }
        } else {
            notifyAdapter(adapter, context)
        }
    }

    fun isNotifying(): Boolean = notifying

    /** 原地改写后广播一次数据变更；自身触发的 hook 通过 [notifying] 去重。 */
    fun notifyAdapter(adapter: Any, context: android.content.Context? = null): Boolean {
        if (notifying) return false
        val panel = panelSource.resolvePanel(context, allowResolve = false) ?: return false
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
                reflect.invokeMethod(adapter, adapter.javaClass, symbol)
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
            val resolved = panelSource.resolvePanel(context, allowResolve = false)
            if (resolved == null) {
                d { "apply: panel automap unavailable" }
                return false
            }
            val panel: PanelAutoMapResult = resolved
            val dataField = panel.adapter.dataField
            val field = dataField?.let { reflect.findFieldByName(adapter.javaClass, it.name) }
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
            val cleaned = prepared.rows
                ?: restoredRowsFor(panel)
                ?: builder.reorder(original, adapter, context, panel)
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
                    " source=" + (if (prepared.rows != null) "prepared" else "reorder/lastGood") +
                    " notify=" + notify + " cost=" + (System.currentTimeMillis() - startedAt) + "ms" }
            return true
        } catch (t: Throwable) {
            d(t) { "apply fail" }
            return false
        }
    }

    /**
     * 冷启动时的落盘结果：只在预计算结果还是空的时候生效。
     *
     * 只读内存：读盘与反射构造条目全部由后台预热完成，而列表改写在面板打开的关键路径上执行，
     * 在改写路径上等待后台还原会抵销预计算省下的时间。尚未还原好时返回 null，退回按当前列表现场重排：
     * 结果相同，只是这一屏多一次重排。
     */
    private fun restoredRowsFor(panel: PanelAutoMapResult): List<Any?>? {
        val rows = cache.restoredRows ?: return null
        // 每次都给一份新列表：apply 的兜底路径会将 cleaned 直接写入 adapter 字段，
        // 若与常驻的 restored 共用同一个对象，适配器后续的增删会污染缓存。
        val visible = ArrayList(filter.dropHidden(rows, panel))
        prepared.rows = visible
        prepared.at = System.currentTimeMillis()
        d { "apply: 冷启动用落盘结果 size=" + visible.size }
        return visible
    }

    /**
     * 廉价校验：列表长度、条目内容、标题或 adapter.itemCount 任一不一致就重新写入并请求 notify。
     * 返回 true 表示数据被改写或 adapter 计数不一致，调用方应在可见时广播一次。
     */
    fun applyIfStale(adapter: Any, context: android.content.Context? = null): Boolean {
        try {
            val panel = panelSource.resolvePanel(context, allowResolve = false) ?: return false
            val field = panel.adapter.dataField?.let { reflect.findFieldByName(adapter.javaClass, it.name) } ?: return false
            @Suppress("UNCHECKED_CAST")
            val current = field.get(adapter) as? List<*> ?: return false
            val good = lastGood
            val itemCount = access.adapterItemCount(adapter)
            // 内容比对只在已有上次结果时执行；没有上次结果时视为不一致，必须重排一次。
            val contentSame = good != null && contentMatches(current, good, panel)
            val countOk = FavoriteGroupStaleCheck.countMatches(good?.size, itemCount)
            if (FavoriteGroupStaleCheck.isSettled(contentSame, countOk)) {
                d { "stale check: 未变化（size=" + current.size + " count=" + itemCount + "），跳过重排" }
                return false
            }
            val applied = apply(adapter, context)
            val after = runCatching { field.get(adapter) as? List<*> }.getOrNull()
            val afterSame = good != null && after != null && contentMatches(after, good, panel)
            val needNotify = FavoriteGroupStaleCheck.needsNotify(applied, contentSame, countOk, afterSame)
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
            val panel = panelSource.resolvePanel(context, allowResolve = false) ?: return false
            val hidden = settings.hiddenPackages()
            if (hidden.isEmpty()) return false
            val field = panel.adapter.dataField?.let { reflect.findFieldByName(adapter.javaClass, it.name) } ?: return false
            @Suppress("UNCHECKED_CAST")
            val current = field.get(adapter) as? List<*> ?: return false
            val filtered = filter.dropHidden(current, panel)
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

    private fun contentMatches(a: List<*>, b: List<*>, panel: PanelAutoMapResult): Boolean =
        FavoriteGroupRowRules.contentMatches(a, b) { access.itemSignature(it, panel) }
}
