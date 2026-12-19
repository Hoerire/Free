package io.github.hoerire.free.platform.coloros

import io.github.hoerire.free.config.ModuleSettingsSnapshot

/**
 * 「更多」面板收藏分组注入的入口与编排：把系统「全部应用」面板的列表改成「收藏 + 最近」两组。
 *
 * 判断在 logic/FavoriteGroup*；本对象只持有各协作者的进程内唯一实例，并把外部调用转交给它们：
 * 1. [prepareAsync] 由 FavoriteGroupPrepareQueue 在后台线程构造行数据（读侧边栏顺序 XML 与 UsageStats 最近记录），
 *    结果存放在 FavoriteGroupPreparedState；
 * 2. [apply] 由 FavoriteGroupAdapterWriter 在主线程把结果原地写进适配器的列表字段（不换对象、默认不 notify）；
 * 3. 适配器的数据观察者会在系统重灌原厂数据时再次调用 [apply] 覆盖回来。
 *
 * 数据契约：行元素是从侧边栏 dex 反射构造的原生 bean，顺序即最终展示顺序；
 * 列表字段必须是可变 List，否则退化为字段赋值加 notifyDataSetChanged。
 *
 * 各协作者都是进程内唯一实例，状态、锁与线程模型不因拆分而改变。
 */
internal object FavoriteGroupInjector {
    private const val TAG = "FFFAV"

    /** 排障日志由设置里的「诊断模式」实时控制；关闭时消息构造一并跳过。 */
    private fun d(throwable: Throwable? = null, message: () -> String) {
        io.github.hoerire.free.log.ModuleLog.debug(TAG, throwable, message)
    }

    private val log: (Throwable?, () -> String) -> Unit = { throwable, message -> d(throwable, message) }

    /** 后台算完的结果与后台补查都经它投递到主线程。 */
    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())

    private val panelSource = FavoriteGroupPanelSource()
    private val settings = FavoriteGroupSettingsSource()
    private val prepared = FavoriteGroupPreparedState()
    private val cacheFiles = FavoriteGroupCacheFiles(log)
    private val rowFactory = FavoriteGroupRowFactory(log)
    private val recentsSync = FavoriteGroupRecentsSync({ context -> prepareAsync(context, force = true) }, log)
    private val usageCache = FavoriteGroupUsageCache(
        mainHandler,
        { context -> prepareAsync(context, force = true, forceUsage = true) },
        cacheFiles,
        log,
    )
    private val rowsCache = FavoriteGroupRowsCache(rowFactory, cacheFiles, log)
    private val rowFilter = FavoriteGroupRowFilter(settings, log)
    private val rowBuilder = FavoriteGroupRowBuilder(
        rowFactory,
        usageCache,
        recentsSync,
        rowFilter,
        settings,
        rowsCache,
        log,
    )
    private val writer = FavoriteGroupAdapterWriter(
        panelSource,
        prepared,
        rowsCache,
        rowBuilder,
        rowFilter,
        settings,
        log,
    )
    private val queue = FavoriteGroupPrepareQueue(
        prepared,
        recentsSync,
        panelSource,
        rowsCache,
        usageCache,
        rowBuilder,
        writer,
        mainHandler,
        log,
    )

    /** 在后台把「收藏 + 最近」算好；主线程后续只做内存替换。 */
    fun prepareAsync(
        context: android.content.Context? = null,
        loader: ClassLoader? = null,
        force: Boolean = false,
        /** 忽略用量统计缓存，强制重查一次（缓存过期后的后台刷新走这条）。 */
        forceUsage: Boolean = false,
    ) {
        queue.prepareAsync(context, loader, force, forceUsage)
    }

    /** 进程刚起来时先还原落盘的行结果（后台线程）。 */
    fun warmFromCache(context: android.content.Context?, loader: ClassLoader?) {
        queue.warmFromCache(context, loader)
    }

    fun isNotifying(): Boolean = writer.isNotifying()

    /** 原地改写后广播一次数据变更；自身触发的 hook 通过 [isNotifying] 去重。 */
    fun notifyAdapter(adapter: Any, context: android.content.Context? = null): Boolean =
        writer.notifyAdapter(adapter, context)

    /** 面板内容注册的回写观察者：后台算完写入 adapter 后由它决定是否与何时 notify。 */
    fun bindApplyObserver(token: Any, observer: (Any) -> Unit) {
        writer.bindApplyObserver(token, observer)
    }

    fun clearApplyObserver(token: Any) {
        writer.clearApplyObserver(token)
    }

    fun apply(
        adapter: Any,
        context: android.content.Context? = null,
        notify: Boolean = false,
    ): Boolean = writer.apply(adapter, context, notify)

    /**
     * 廉价校验：列表长度、条目内容、标题或 adapter.itemCount 任一不一致就重新写入并请求 notify。
     * 返回 true 表示数据被改写或 adapter 计数不一致，调用方应在可见时广播一次。
     */
    fun applyIfStale(adapter: Any, context: android.content.Context? = null): Boolean =
        writer.applyIfStale(adapter, context)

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
    ): Boolean = writer.applyHiddenFilter(adapter, context, notify)

    /**
     * 绑定设置来源。
     *
     * 侧边栏进程里由 [io.github.hoerire.free.hook.SidebarHookInstaller] 传进来；
     * 读的是同一个 [io.github.hoerire.free.runtime.ProcessConfiguration] 快照，
     * 因此改设置后不需要重开面板（广播会让快照重读）。
     */
    fun bindSettings(provider: () -> ModuleSettingsSnapshot) {
        settings.bind(provider)
    }
}
