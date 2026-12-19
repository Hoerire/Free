package io.github.hoerire.free.apps

import android.content.Context
import android.os.Process
import android.util.Log
import io.github.hoerire.free.apps.SidebarLocalToolReflection.unwrap
import io.github.hoerire.free.config.PinnedTarget
import io.github.hoerire.free.logic.SidebarToolUserIds
import io.github.hoerire.free.apps.SidebarLocalToolReflection.callNoArgVoid
import io.github.hoerire.free.apps.SidebarLocalToolReflection.declaredMethod
import io.github.hoerire.free.apps.SidebarLocalToolReflection.findField
import io.github.hoerire.free.apps.SidebarLocalToolReflection.findFieldOfType
import io.github.hoerire.free.logic.SidebarToolCatalogRules
import io.github.hoerire.free.logic.SidebarToolCatalogRules.isCatalogProxy
import io.github.hoerire.free.logic.SidebarToolCatalogRules.preloadNameOf
import io.github.hoerire.free.logic.SidebarToolCatalogRules.proxyKindOf
import io.github.hoerire.free.logic.SidebarToolProxyKind
import java.lang.reflect.Modifier
import io.github.hoerire.free.apps.SidebarLocalToolReflection.fieldValue
import io.github.hoerire.free.logic.SidebarToolEntryRules
import android.content.pm.PackageManager
import dalvik.system.DexClassLoader
import io.github.hoerire.free.config.KnownPackages
import io.github.hoerire.free.settings.HookRuntimeFlag

/**
 * 在本进程内直接加载侧边栏 APK 的 dex，读出工具 / 快捷方式 / 分身应用三类条目，
 * 并在本进程执行工具。
 *
 * 这里**没有任何跨进程调用**：不广播、不经过 system_server 转发、不 bindService。
 * App 进程和 system_server 各自 new 一份，各读各的。
 *
 * 本类只保留入口与编排：加载状态、失败原因与日志码的输出顺序。加载环境、目录读取、条目整理、图标与
 * 工具启动分别在 SidebarLocalTool* 协作类；条目类别、字段读取顺序与冷启动候选的判断在 logic/SidebarTool*。
 *
 * 依据：侧边栏靠助手类初始化工具 / 快捷方式 / 应用三组代理表，再通过各代理取数据；
 * 助手类、代理角色、入口字段与 Context 持有字段都由 SidebarAutoMap 从 APK dex 结构解析，
 * 不写死类名或成员名。工具表读取前会把结构解析出的应用级 Context 静态字段指向侧边栏包的
 * Context，之后的调用与侧边栏进程内完全一致。
 */
internal class SidebarLocalTools(private val context: Context) {
    init {
        // 应用进程启动即预热一次自动解析：目录页没打开时也要能在 logcat 里看到
        // SIDEBAR_AUTOMAP_OK / FAILED。解析结果按进程缓存，后续 load() 直接复用。
        // 作用域进程（有 ModuleRuntime.module）由 SidebarHookInstaller 带 APK 路径解析，
        // 这里不抢先，避免用不到位的 Context 先失败并被进程级 failed 缓存锁定。
        if (!io.github.hoerire.free.settings.HookRuntimeFlag.active) {
            Thread(
                Runnable { runCatching { SidebarAutoMap.resolve(context) } },
                "Free-SidebarAutoMap",
            ).apply { isDaemon = true }.start()
        }
    }

    private var state: State? = null

    /** 最近一次加载失败的原因（只为日志定位）。 */
    @Volatile
    var lastError: String? = null
        private set

    private val environment = SidebarLocalToolEnvironment(context) { lastError = it }
    private val helpers =
        SidebarLocalToolHelpers(
            warn = { code, throwable -> warn(code, throwable) },
            logText = { text -> Log.w(TAG, text) },
        )
    private val catalog = SidebarLocalToolCatalog(
        autoMap = environment::autoMap,
        helpers = helpers,
        warn = { code, throwable -> warn(code, throwable) },
    )
    private val icons = SidebarLocalToolIcons(context, helpers, environment::autoMap)
    private val entryBuilder = SidebarLocalToolEntries(environment::autoMap, icons)
    private val launcher =
        SidebarLocalToolLauncher(
            context,
            environment,
            helpers,
            entries = { state?.entries },
            ensureLoaded = { load() },
            info = { Log.i(TAG, it) },
        )

    private class State(val entries: List<SelectableEntry>)

    fun load(): List<SelectableEntry> = state?.entries ?: synchronized(this) {
        state?.entries ?: read().entries
    }

    fun invalidate() {
        synchronized(this) { state = null }
    }

    /**
     * 在**本进程**执行工具：解析出侧边栏自己的工具实例，直接调 auto.handle 解析出的方法。
     *
     * 与原生侧边栏一致，handle 里的启动逻辑（Intent / 厂商 API）原样保留，
     * 模块侧不复制任何单工具的映射。
     */
    fun launch(alias: String, beforeLaunch: () -> Boolean): Boolean {
        Log.d(TAG, "SIDEBAR_LOCAL_LAUNCH_ENTER_" + alias)
        val instance = try {
            launcher.tool(alias)
        } catch (caught: Throwable) {
            warn("SIDEBAR_LOCAL_LAUNCH_RESOLVE_FAILED_" + alias, unwrap(caught))
            null
        } ?: run {
            warn("SIDEBAR_LOCAL_LAUNCH_NO_TOOL_" + alias, null)
            return false
        }
        Log.d(TAG, "SIDEBAR_LOCAL_TOOL_FOUND_" + alias + "_" + instance.javaClass.name)
        if (!beforeLaunch()) {
            warn("SIDEBAR_LOCAL_GUARD_FALSE_" + alias, null)
            return false
        }
        return try {
            launcher.handle(instance)
            Log.d(TAG, "SIDEBAR_LOCAL_LAUNCHED_" + alias)
            true
        } catch (caught: Throwable) {
            warn("SIDEBAR_LOCAL_LAUNCH_FAILED_" + alias, unwrap(caught))
            // 工具自身 handle() 异常、没有产出 Intent 时，走统一冷启动常量的应用入口兜底。
            runCatching { launcher.fallbackColdStartApp(instance, alias) }
            false
        }
    }

    private fun read(): State {
        val (packageContext, loader) = environment.contextAndLoader() ?: run {
            warn("SIDEBAR_LOCAL_CONTEXT_LOADER_FAILED_" + (lastError ?: "UNKNOWN"), null)
            return State(emptyList())
        }
        val beans = try {
            catalog.entryBeans(packageContext, loader)
        } catch (caught: Throwable) {
            lastError = "ENTRY_BEANS_FAILED"
            warn("SIDEBAR_LOCAL_ENTRY_BEANS_FAILED", unwrap(caught))
            emptyList()
        }
        // 兜底路径单独包一层：该路径失败时不得再抛出，以免覆盖 entryBeans 的失败原因。
        val toolsOnly =
            if (beans.isEmpty()) {
                runCatching { catalog.toolsOnly(packageContext, loader) }
                    .onFailure {
                        warn("SIDEBAR_LOCAL_TOOLS_ONLY_FAILED", unwrap(it))
                        if (lastError == null) lastError = "TOOLS_ONLY_FAILED"
                    }
                    .getOrDefault(emptyList())
            } else {
                emptyList()
            }
        val source = beans.ifEmpty { toolsOnly }
        val ownerUserId = SidebarToolUserIds.userIdOfUid(Process.myUid())
        val result =
            entryBuilder.entries(source, packageContext, loader, ownerUserId) {
                warn("SIDEBAR_LOCAL_BEAN_FAILED", unwrap(it))
            }
        val built = State(result)
        synchronized(this) { state = built }
        lastError = if (result.isEmpty()) "EMPTY" else null
        val kinds = result.groupingBy { (it.pinned as PinnedTarget.Sidebar).kind }.eachCount()
        Log.d(TAG, "SIDEBAR_LOCAL_ENTRIES_" + result.size + "_" + kinds)
        return built
    }

    private fun warn(code: String, throwable: Throwable?) {
        Log.w(TAG, code, throwable)
    }

    private companion object {
        const val TAG = "FreeSidebarLocal"
    }
}

/**
 * 宿主目录的反射读取：经目录助手单例与三类目录代理取出目录条目对象（EntryBean）；目录助手不可用时退回只读工具表。
 *
 * 成员名只来自 SidebarAutoMap；代理归类、预加载方法名的取舍与目录条目对象的识别在 logic/SidebarToolCatalogRules。
 *
 * @param autoMap 侧边栏 APK 的结构解析结果；每次调用都取当前值。
 * @param helpers 宿主助手类的单例获取与初始化。
 * @param warn 输出日志码；带异常时一并给出。
 */
internal class SidebarLocalToolCatalog(
    private val autoMap: () -> SidebarAutoMapResult?,
    private val helpers: SidebarLocalToolHelpers,
    private val warn: (code: String, throwable: Throwable?) -> Unit,
) {
    /** 宿主的完整目录：工具、快捷方式 / 应用与分身，始终经代理表读取。 */
    fun entryBeans(packageContext: Context, loader: ClassLoader): List<Any> {
        val auto = autoMap() ?: return emptyList()
        seedApplicationContext(loader, packageContext, auto)
        val helperName = auto.helperClass?.let { panelClassName(it) } ?: return emptyList()
        val helperClass = loader.loadClass(helperName)
        val helper =
            helpers.helperInstance(
                cls = helperClass,
                singletonField = auto.helperSingletonField,
                factoryMethod = auto.helperSingletonFactory,
                allowNoArgConstructor = auto.helperNoArgConstructor,
                writeSingletonOnConstruct = true,
            ) ?: return emptyList()
        helpers.initHelper(helperClass, helper, packageContext, auto)
        return entryBeansObfuscated(helperClass, helper, packageContext, auto)
    }

    /**
     * 代理表目录读取。
     *
     * 助手单例 → auto.initProxies 把三类结构解析出的代理（应用 / 工具 / 快捷方式）加进
     * auto.proxiesField 列表 → 每个代理继承同一个数据代理基类，数据在 auto.dataAccessor
     * 返回的集合里。所有类名与方法名只来自 SidebarAutoMap。
     */
    private fun entryBeansObfuscated(
        helperClass: Class<*>,
        helper: Any,
        packageContext: Context,
        auto: SidebarAutoMapResult,
    ): List<Any> {
        reportOnce("OBFUSCATED_PATH_USED", "SIDEBAR_LOCAL_OBFUSCATED_PATH")
        val proxiesField =
            auto.proxiesField?.let { name ->
                findField(helper.javaClass, name)?.takeIf {
                    !Modifier.isStatic(it.modifiers) && Collection::class.java.isAssignableFrom(it.type)
                }
            }
        val before = (proxiesField?.get(helper) as? Collection<*>)?.size ?: 0
        if (before == 0) {
            auto.initProxies?.let { callNoArgVoid(helper, it) }
        }
        val launcherDesc = auto.launcherProxyClass
        val toolDesc = auto.toolProxyClass
        val shortcutDesc = auto.shortcutProxyClass
        // 目录只取结构解析出的三类代理：工具、快捷方式、应用/分身。其余代理（如用户布局代理）
        // 会重复携带工具/应用条目，混进来会让目录出现同别名重复项。
        val proxies =
            ((proxiesField?.get(helper) as? Collection<*>) ?: emptyList<Any>())
                .filterNotNull()
                .filter { proxy ->
                    isCatalogProxy(proxy.javaClass.name, launcherDesc, toolDesc, shortcutDesc)
                }
        reportOnce("PROXIES_" + proxies.size, "SIDEBAR_LOCAL_PROXIES_" + proxies.size)
        val beans = ArrayList<Any>()
        for (proxy in proxies) {
            val cls = proxy.javaClass
            val kind = proxyKindOf(cls.name, launcherDesc, toolDesc, shortcutDesc)
            if (kind == null) {
                reportOnce("SKIP_PROXY_" + cls.simpleName, "SIDEBAR_LOCAL_SKIP_PROXY_" + cls.simpleName)
                continue
            }
            // 代理的 Context 字段为空时补上侧边栏包的 Context（按类型查找，不写死字段名）。
            runCatching {
                val ctxField = findFieldOfType(cls, Context::class.java)
                if (ctxField != null && ctxField.get(proxy) == null) ctxField.set(proxy, packageContext)
            }
            if (kind == SidebarToolProxyKind.LAUNCHER) {
                val called = auto.launcherLoad?.let { callNoArgVoid(proxy, it) } ?: false
                reportOnce("LAUNCH_LOAD_" + called, "SIDEBAR_LOCAL_LAUNCHER_LOAD_" + called)
                if (called) runCatching { Thread.sleep(LAUNCHER_LOAD_WAIT_MS) }
            } else {
                val loadName = preloadNameOf(auto.preload, auto.clearLike)
                if (loadName != null) callNoArgVoid(proxy, loadName)
            }
            val data = readProxyData(proxy, auto)
            reportOnce(
                "PROXY_" + cls.simpleName + "_" + data.size,
                "SIDEBAR_LOCAL_DATA_" + cls.simpleName + "_" + data.size,
            )
            for (item in data) if (isEntryBean(item, auto)) beans.add(item)
        }
        if (beans.isEmpty()) {
            // 代理表没有产出时，改读助手类上「无参且返回集合」的静态方法：只按方法形状挑选，
            // 不写方法名，宿主升级后写死的名字会指向别的成员。
            for (method in helperClass.declaredMethods) {
                if (!Modifier.isStatic(method.modifiers) || method.parameterCount != 0) continue
                if (!Collection::class.java.isAssignableFrom(method.returnType)) continue
                val value = runCatching {
                    method.isAccessible = true
                    method.invoke(null) as? Collection<*>
                }.getOrNull() ?: continue
                for (item in value) {
                    if (isEntryBean(item, auto)) item?.let { beans.add(it) }
                }
            }
        }
        return beans
    }

    /** 代理是否为目录条目对象：对象所在类与结构解析出的 EntryBean 类同名。 */
    private fun isEntryBean(item: Any?, auto: SidebarAutoMapResult): Boolean {
        if (item == null) return false
        return SidebarToolCatalogRules.isEntryBean(item.javaClass.name, auto.entryBeanClass)
    }

    /** 读代理的数据集合：调用结构解析出的无参访问器；签名不符或调用失败时返回空集合。 */
    private fun readProxyData(proxy: Any, auto: SidebarAutoMapResult): List<Any> {
        val name = auto.dataAccessor ?: return emptyList()
        val method = declaredMethod(proxy.javaClass, name) ?: return emptyList()
        if (method.parameterCount != 0 || !Collection::class.java.isAssignableFrom(method.returnType)) {
            return emptyList()
        }
        val direct = runCatching { method.invoke(proxy) as? Collection<*> }.getOrNull()
        return direct?.filterNotNull().orEmpty()
    }

    /**
     * 把结构解析出的应用级 Context 静态字段指向侧边栏包的 Context。
     * 助手类的方法体引用这个字段；它为空时，其后的调用与侧边栏进程内的行为不一致。只在字段为空时写入。
     */
    private fun seedApplicationContext(
        loader: ClassLoader,
        packageContext: Context,
        auto: SidebarAutoMapResult,
    ) {
        val clsName = auto.appContextClass?.let { panelClassName(it) } ?: return
        val fieldName = auto.appContextField ?: return
        runCatching {
            val field = loader.loadClass(clsName).getDeclaredField(fieldName)
            field.apply { isAccessible = true }
            if (field.get(null) == null) field.set(null, packageContext)
        }.onFailure { warn("SIDEBAR_LOCAL_APP_CONTEXT_FAILED", it) }
    }

    /** 兜底：只读工具表（目录助手初始化失败时仍保留工具）。 */
    fun toolsOnly(packageContext: Context, loader: ClassLoader): List<Any> {
        val auto = autoMap() ?: return emptyList()
        val toolName = auto.toolHelperClass?.let { panelClassName(it) } ?: return emptyList()
        val helperClass = loader.loadClass(toolName)
        val helper = helpers.helperInstance(helperClass, auto.toolSingletonField) ?: return emptyList()
        helpers.initHelper(helperClass, helper, packageContext, auto)
        val map =
            runCatching {
                findFieldOfType(helperClass, Map::class.java)?.get(helper) as? Map<*, *>
            }.getOrNull() ?: return emptyList()
        return map.values.filterNotNull()
    }

    /** 同一分支的日志码只经 ModuleLog 输出一次，键为分支标签。 */
    private fun reportOnce(tag: String, code: String) {
        if (!reportedOnce.add(tag)) return
        io.github.hoerire.free.log.ModuleLog.warn(code, null)
    }

    private companion object {
        /** 已经输出过日志的适配分支，键为分支标签；进程内共用，避免每次刷新目录都重复输出。 */
        val reportedOnce = java.util.Collections.synchronizedSet(HashSet<String>())

        /** 启动器代理的加载方法调用成功后等待的时间，再读取它的数据。 */
        const val LAUNCHER_LOAD_WAIT_MS = 350L
    }
}

/**
 * 目录条目对象（EntryBean）→ 目录条目：字段按 SidebarToolEntryRules 的顺序读取并整理，再按类别取图标。
 *
 * @param autoMap 侧边栏 APK 的结构解析结果；每次整理都取当前值。
 * @param icons 目录条目的图标。
 */
internal class SidebarLocalToolEntries(
    private val autoMap: () -> SidebarAutoMapResult?,
    private val icons: SidebarLocalToolIcons,
) {
    /**
     * 把目录条目对象逐条整理为目录条目，固定项相同的条目只保留第一条。
     * 单条整理抛出异常时经 [onBeanFailed] 报告并跳过该条，其余条目照常整理。
     *
     * @param ownerUserId 读取目录的进程所属用户。
     */
    fun entries(
        beans: List<Any>,
        packageContext: Context,
        loader: ClassLoader,
        ownerUserId: Int,
        onBeanFailed: (Throwable) -> Unit,
    ): List<SelectableEntry> {
        val result = ArrayList<SelectableEntry>(beans.size)
        val seen = HashSet<PinnedTarget>()
        for (bean in beans) {
            try {
                val entry = entry(packageContext, loader, bean, ownerUserId) ?: continue
                if (seen.add(entry.pinned)) result.add(entry)
            } catch (caught: Throwable) {
                onBeanFailed(caught)
            }
        }
        return result
    }

    /**
     * 整理一条目录条目对象；返回 null 表示该条不进目录。
     * 图标按类别选取：工具取资源图标，分身取启动器图标（取不到时退回应用图标），
     * 快捷方式与应用入口取快捷方式图标（取不到时退回应用图标）。
     */
    fun entry(
        packageContext: Context,
        loader: ClassLoader,
        bean: Any,
        ownerUserId: Int,
    ): SelectableEntry? {
        val fields = autoMap() ?: return null
        val decoded =
            SidebarToolEntryRules.decode(fields.entryFields, ownerUserId) { name ->
                fieldValue(bean, name)
            } ?: return null
        val cloneInfo =
            if (decoded.kind == PinnedTarget.Kind.CloneApp) {
                icons.cloneActivity(decoded.packageName, decoded.entryUserId)
            } else {
                null
            }
        val icon = when (decoded.kind) {
            PinnedTarget.Kind.Tool -> icons.toolIcon(packageContext, decoded.iconRes)
            PinnedTarget.Kind.CloneApp ->
                cloneInfo?.let { icons.launcherIcon(it) }
                    ?: icons.appIconBitmap(packageContext, decoded.packageName)
            else ->
                icons.shortcutIcon(loader, decoded.alias)
                    ?: icons.appIconBitmap(packageContext, decoded.packageName)
        }
        return SelectableEntry(
            pinned = decoded.pinned,
            title = decoded.title,
            pkg = decoded.pkg,
            glyph = icon,
            overlay = cloneInfo?.let { icons.cloneBadge(it) },
        )
    }
}

/**
 * 宿主代码的加载环境：侧边栏包的 Context 与能加载其代码的 ClassLoader，以及侧边栏 APK 的结构解析结果。
 *
 * @param context 当前进程的 Context，用来创建侧边栏包的 Context。
 * @param reportError 环境建立失败时接收原因（NO_CONTEXT / NO_PACKAGE / NO_LOADER），由调用方记入日志码。
 */
internal class SidebarLocalToolEnvironment(
    private val context: Context,
    private val reportError: (String) -> Unit,
) {
    @Volatile
    private var cached: Pair<Context, ClassLoader>? = null

    /** 侧边栏 APK 的结构解析结果；解析失败时返回 null。 */
    fun autoMap(): SidebarAutoMapResult? =
        runCatching { SidebarAutoMap.resolve(context) }.getOrNull()

    /** 侧边栏包的 Context + 能加载到它代码的类加载器；两条路都失败返回 null。 */
    fun contextAndLoader(): Pair<Context, ClassLoader>? {
        // 必须复用同一个 ClassLoader：宿主的工具表是静态单例，第二次调用如果拿到新的
        // ClassLoader（DexClassLoader 每次 new 都是新的一份类），静态单例会重新变成 null。
        cached?.let { return it }
        // 后台线程首次加载时触发一次 dex 自动解析；失败只留一行诊断。
        runCatching { SidebarAutoMap.resolve(context) }
        val helperName = autoMap()?.helperClass?.let { panelClassName(it) } ?: return null
        val built = buildContextAndLoader(helperName) ?: return null
        cached = built
        if (HookRuntimeFlag.active) {
            SidebarAppPlatformHook.install(built.first, built.second, autoMap())
        }
        return built
    }

    private fun buildContextAndLoader(helperName: String): Pair<Context, ClassLoader>? {
        // 首选已安装包的 ClassLoader：多 dex 与 AOT 由系统处理。DexClassLoader 直接打开 APK 时通常只认
        // classes.dex，而目录用到的三张表都在 classes2 里。
        val withCode = runCatching {
            context.createPackageContext(KnownPackages.SIDEBAR, Context.CONTEXT_INCLUDE_CODE)
        }.getOrNull()
        if (withCode?.classLoader != null &&
            runCatching { withCode.classLoader.loadClass(helperName) }.isSuccess
        ) {
            return withCode to withCode.classLoader
        }
        // 兜底：自行打开 APK。父加载器用 boot，避免宿主的 kotlin/androidx 被模块侧同名类遮蔽。
        val plain = runCatching {
            context.createPackageContext(KnownPackages.SIDEBAR, 0)
        }.getOrNull() ?: run {
            reportError("NO_CONTEXT")
            return null
        }
        val apk = runCatching {
            context.packageManager
                .getApplicationInfo(KnownPackages.SIDEBAR, PackageManager.ApplicationInfoFlags.of(0))
                .sourceDir
        }.getOrNull() ?: run {
            reportError("NO_PACKAGE")
            return null
        }
        val loader = runCatching {
            DexClassLoader(apk, null, null, ClassLoader.getSystemClassLoader())
        }.getOrNull() ?: run {
            reportError("NO_LOADER")
            return null
        }
        return plain to loader
    }
}
