package io.github.hoerire.free.platform.coloros

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import io.github.hoerire.free.apps.PanelAutoMapResult
import io.github.hoerire.free.apps.PanelSymbol
import io.github.hoerire.free.apps.SidebarAutoMap
import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.logic.FavoriteGroupUsagePolicy
import io.github.hoerire.free.logic.RecentRef
import io.github.hoerire.free.logic.UsageCacheChoice
import io.github.hoerire.free.logic.UsageSnapshot
import io.github.hoerire.free.logic.UsageStatRow
import io.github.hoerire.free.runtime.OemReflection
import java.io.File
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier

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

/**
 * 收藏分组注入的面板反射工具：按结构解析结果（[PanelSymbol] 的描述符）定位方法与构造，按字段名读写实例字段。
 *
 * 方法与构造按描述符比对而不按 Class 比对：参数类型属于侧边栏的类加载器，按 Class 定位会因加载器不符而失败。
 * 字段与方法查找都沿继承链最多 64 层，字段查找在 Any 之前停止。
 */
internal object FavoriteGroupPanelReflection {

    /** 侧边栏进程自己的 Application，用作 UsageStatsManager 的 context。 */
    fun appContext(): android.content.Context? = OemReflection.currentApplicationContext()

    fun findFieldByName(cls: Class<*>, name: String): Field? {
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

    fun readInstanceField(target: Any, name: String): Any? {
        val field = findFieldByName(target.javaClass, name) ?: return null
        return runCatching { field.get(target) }.getOrNull()
    }

    fun writeInstanceField(target: Any, name: String, value: Any?) {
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

    fun findCtor(cls: Class<*>, symbol: PanelSymbol?): java.lang.reflect.Constructor<*>? {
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

    fun invokeMethod(target: Any?, cls: Class<*>, symbol: PanelSymbol?, vararg args: Any?): Any? {
        if (symbol == null) return null
        val method = findMethodInHierarchy(cls, symbol) ?: return null
        val receiver = if (Modifier.isStatic(method.modifiers)) null else target
        return method.invoke(receiver, *args)
    }

}

/**
 * 面板结构解析结果的来源：进程内保存一份 PanelAutoMapResult，列表改写路径只读这份结果。
 *
 * 结构解析只在允许解析且带有 Context 时执行一次；主线程上的改写路径一律传 allowResolve = false，
 * 不会在改写列表时触发解析。
 */
internal class FavoriteGroupPanelSource {
    /** 最近一次取得的面板结构解析结果；取得后进程内一直复用。 */
    @Volatile
    private var latestPanel: PanelAutoMapResult? = null


    /**
     * 取面板结构解析结果。
     *
     * @param allowResolve 为 true 且 [context] 不为空时，进程内没有结果才执行一次结构解析。
     */
    fun resolvePanel(context: android.content.Context?, allowResolve: Boolean): PanelAutoMapResult? {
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
}

/**
 * 后台预计算结果的共享状态：预计算队列写入，列表改写读取；冷启动时也由落盘还原结果填充。
 *
 * 三个字段分别被后台线程与主线程读写，因此都是 volatile。
 */
internal class FavoriteGroupPreparedState {
    /** 后台预计算结果：主线程只做「把这份列表原地写进去」，不查 XML 与 UsageStats。 */
    @Volatile
    var rows: List<Any?>? = null

    /** 预计算结果的生成时间（毫秒），用于 TTL 判断。 */
    @Volatile
    var at = 0L

    /** 是否有一次预计算正在后台执行；同一时刻只允许一次。 */
    @Volatile
    var running = false
}

/**
 * 模块设置的读取入口：侧边栏进程安装钩子时由 SidebarHookInstaller 注入快照提供者。
 *
 * 读的是同一个 ProcessConfiguration 快照：修改设置后广播会让快照重读，因此不需要重开面板。
 * 未绑定提供者时（应用进程）各项读取返回空。
 */
internal class FavoriteGroupSettingsSource {
    @Volatile
    private var settings: (() -> ModuleSettingsSnapshot)? = null

    /** 绑定设置来源。 */
    fun bind(provider: () -> ModuleSettingsSnapshot) {
        settings = provider
    }

    /** 当前生效的「面板过滤」名单（来自模块设置）。 */
    fun hiddenPackages(): List<String> =
        settings?.invoke()?.panelHiddenPackages ?: emptyList()

    /** 当前设置快照；尚未绑定时为 null。 */
    fun snapshot(): ModuleSettingsSnapshot? = settings?.invoke()
}

/**
 * system_server 推送的最近任务包名的接收与保存。
 *
 * 侧边栏进程拿不到 getRecentTasks，由 system_server 经广播推送；每收到一次就请求一次强制重算。
 *
 * @param requestPrepare 请求一次强制重算。
 * @param log 排障日志；受「诊断模式」控制。
 */
internal class FavoriteGroupRecentsSync(
    private val requestPrepare: (Context) -> Unit,
    private val log: (Throwable?, () -> String) -> Unit,
) {
    private fun d(throwable: Throwable? = null, message: () -> String) = log(throwable, message)

    private val reflect = FavoriteGroupPanelReflection

    /** system_server 推来的最近任务包名（含被 UsageStats 漏掉的游戏）。 */
    @Volatile
    private var sidebarRecents: List<String> = emptyList()
    private var recentsReceiverRegistered = false

    /** 最近一次收到的包名；形如 包名 或 包名#userId#activity。 */
    fun recentPackages(): List<String> = sidebarRecents

    /** 侧边栏进程拿不到 getRecentTasks，由 system_server 推送补上。 */
    fun ensureRecentsReceiver(context: Context?) {
        if (recentsReceiverRegistered) return
        val ctx = context ?: reflect.appContext() ?: return
        recentsReceiverRegistered = true
        runCatching {
            ctx.registerReceiver(
                object : BroadcastReceiver() {
                    override fun onReceive(receiverContext: Context?, intent: Intent?) {
                        val packages = intent?.getStringArrayExtra(ModulePreferences.EXTRA_RECENT_PACKAGES) ?: return
                        sidebarRecents = packages.toList()
                        d { "recents sync size=" + packages.size + " " + packages.take(5) }
                        requestPrepare(receiverContext ?: ctx)
                    }
                },
                IntentFilter(ModulePreferences.ACTION_RECENTS_SYNC),
                Context.RECEIVER_EXPORTED,
            )
        }
    }
}

/**
 * 侧边栏进程内的落盘缓存文件：统一确定缓存目录并原子写入。
 *
 * 目录用侧边栏进程自己的 files/edge_panel（与收藏 XML 同级）。写不进去时返回 null，
 * 缓存自动退化成「不落盘」，不影响面板打开。
 *
 * @param log 排障日志；受「诊断模式」控制。
 */
internal class FavoriteGroupCacheFiles(
    private val log: (Throwable?, () -> String) -> Unit,
) {
    private fun d(throwable: Throwable? = null, message: () -> String) = log(throwable, message)

    /**
     * 落盘缓存目录。
     *
     * 用的是侧边栏进程自己的 files 目录（同一进程内运行，与收藏 XML 同级），
     * 写不进去时返回 null，缓存自动退化成「不落盘」，不影响面板打开。
     */
    fun cacheFile(context: android.content.Context?, name: String): File? = try {
        val files = context?.filesDir ?: return null
        val dir = File(files, "edge_panel")
        if (dir.isDirectory || dir.mkdirs()) File(dir, name) else null
    } catch (t: Throwable) {
        d(t) { "cache dir unavailable" }
        null
    }

    /** 先写临时文件再改名：进程被杀时不会留下半份缓存（Android 上 rename 是原子的）。 */
    fun writeAtomically(file: File, content: String) {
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
}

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
