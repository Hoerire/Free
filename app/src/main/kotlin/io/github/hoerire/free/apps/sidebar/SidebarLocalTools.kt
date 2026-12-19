package io.github.hoerire.free.apps.sidebar

import android.content.Context
import android.os.Process
import android.util.Log
import io.github.hoerire.free.apps.sidebar.SidebarLocalToolReflection.unwrap
import io.github.hoerire.free.config.PinnedTarget
import io.github.hoerire.free.logic.sidebar.SidebarToolUserIds
import io.github.hoerire.free.apps.sidebar.SidebarLocalToolReflection.callNoArgVoid
import io.github.hoerire.free.apps.sidebar.SidebarLocalToolReflection.declaredMethod
import io.github.hoerire.free.apps.sidebar.SidebarLocalToolReflection.findField
import io.github.hoerire.free.apps.sidebar.SidebarLocalToolReflection.findFieldOfType
import io.github.hoerire.free.logic.sidebar.SidebarToolCatalogRules
import io.github.hoerire.free.logic.sidebar.SidebarToolCatalogRules.isCatalogProxy
import io.github.hoerire.free.logic.sidebar.SidebarToolCatalogRules.preloadNameOf
import io.github.hoerire.free.logic.sidebar.SidebarToolCatalogRules.proxyKindOf
import io.github.hoerire.free.logic.sidebar.SidebarToolProxyKind
import java.lang.reflect.Modifier
import io.github.hoerire.free.apps.sidebar.SidebarLocalToolReflection.fieldValue
import io.github.hoerire.free.logic.sidebar.SidebarToolEntryRules
import android.content.pm.PackageManager
import dalvik.system.DexClassLoader
import io.github.hoerire.free.config.KnownPackages
import io.github.hoerire.free.settings.HookRuntimeFlag
import io.github.hoerire.free.apps.repository.SelectableEntry
import io.github.hoerire.free.apps.repository.SidebarAppPlatformHook
import io.github.hoerire.free.apps.automap.panelClassName
import io.github.hoerire.free.apps.automap.SidebarAutoMap
import io.github.hoerire.free.apps.automap.SidebarAutoMapResult
import io.github.hoerire.free.log.ModuleLog
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.os.UserHandle
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.toDrawable
import io.github.hoerire.free.logic.sidebar.SidebarToolIconRules
import io.github.hoerire.free.platform.coloros.sidebar.SidebarEntryProtocol
import io.github.hoerire.free.logic.sidebar.SidebarToolLaunchRules
import io.github.hoerire.free.platform.coloros.sidebar.ToolLaunchDispatcher
import java.lang.reflect.Field
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method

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

/**
 * 宿主助手类单例的获取与初始化；目录助手、工具助手、快捷方式助手都经这里取单例并调用 init(Context)。
 *
 * 成员名只认 SidebarAutoMap 的结构解析结果，不按写死的名字或通用反射兜底查找：宿主升级后写死的名字会指向
 * 别的成员。
 *
 * @param warn 输出日志码；带异常时一并给出。
 * @param logText 输出不带异常的诊断文本。助手缺失的诊断文本可能很长，生产环境用不带异常的两参日志调用，
 *   避免三参调用在文本末尾多拼一个换行；未指定时沿用 [warn]。
 */
internal class SidebarLocalToolHelpers(
    private val warn: (code: String, throwable: Throwable?) -> Unit,
    private val logText: (text: String) -> Unit = { warn(it, null) },
) {
    /**
     * 取助手类的单例，依次尝试：读结构解析出的静态单例字段 → 调用结构解析出的静态工厂 →
     * 在 [allowNoArgConstructor] 为 true（宿主确认有公开无参构造）时构造实例，
     * [writeSingletonOnConstruct] 为 true 时再把构造的实例写回静态单例字段。
     *
     * 新进程里静态单例字段可能为 null，只读字段会让目录读取整体失败，因此保留后两步。
     * 三步都取不到时返回 null，并输出该类的成员签名。
     */
    fun helperInstance(
        cls: Class<*>,
        singletonField: String?,
        factoryMethod: String? = null,
        allowNoArgConstructor: Boolean = false,
        writeSingletonOnConstruct: Boolean = false,
    ): Any? {
        if (singletonField != null) {
            val field = findField(cls, singletonField)
            val value =
                if (field != null && Modifier.isStatic(field.modifiers)) {
                    runCatching { field.get(null) }.getOrNull()
                } else {
                    null
                }
            if (value != null && cls.isInstance(value)) return value
        }
        if (factoryMethod != null) {
            val method = declaredMethod(cls, factoryMethod)
            val candidate = runCatching { method?.invoke(null) }.getOrNull()
            if (candidate != null && cls.isInstance(candidate)) return candidate
        }
        if (allowNoArgConstructor) {
            val candidate =
                runCatching {
                    cls.getDeclaredConstructor().apply { isAccessible = true }.newInstance()
                }.getOrNull()
            if (candidate != null && cls.isInstance(candidate)) {
                if (writeSingletonOnConstruct && singletonField != null) {
                    runCatching {
                        findField(cls, singletonField)
                            ?.takeIf { Modifier.isStatic(it.modifiers) }
                            ?.set(null, candidate)
                    }
                }
                return candidate
            }
        }
        reportHelperMissing(cls)
        return null
    }

    /** 调用结构解析出的 init(Context) 初始化助手；方法名只来自 SidebarAutoMap，缺失或调用失败时只记录日志码。 */
    fun initHelper(
        cls: Class<*>,
        helper: Any,
        packageContext: Context,
        auto: SidebarAutoMapResult?,
    ) {
        val name = auto?.init
        if (name == null) {
            warn("SIDEBAR_LOCAL_INIT_UNAVAILABLE_" + cls.simpleName, null)
            return
        }
        val method = declaredMethod(cls, name, Context::class.java)
        if (method == null) {
            warn("SIDEBAR_LOCAL_INIT_METHOD_MISSING_" + cls.simpleName, null)
            return
        }
        runCatching { method.invoke(helper, packageContext) }
            .onFailure { warn("SIDEBAR_LOCAL_INIT_FAILED_" + cls.simpleName, it) }
    }

    /**
     * 取不到助手单例时输出该类的静态方法、静态字段与构造签名，供按新 ROM 补适配。
     * 每个类只输出一次：目录每次刷新都会重新取单例，重复输出会淹没其它日志码。
     */
    private fun reportHelperMissing(cls: Class<*>) {
        val key = cls.name
        if (!reportedMissing.add(key)) return
        val methods = cls.declaredMethods
            .filter { Modifier.isStatic(it.modifiers) }
            .joinToString(";") { m -> m.name + "(" + m.parameterTypes.joinToString(",") { t -> t.simpleName } + ")=" + m.returnType.simpleName }
        val fields = cls.declaredFields
            .filter { Modifier.isStatic(it.modifiers) }
            .joinToString(";") { f -> f.name + ":" + f.type.simpleName }
        val ctors = cls.declaredConstructors
            .joinToString(";") { c -> "(" + c.parameterTypes.joinToString(",") { t -> t.simpleName } + ")" }
        val detail = "SIDEBAR_HELPER_MISSING_" + cls.simpleName + "_static_methods[" + methods + "]_static_fields[" + fields + "]_ctors[" + ctors + "]"
        logText(detail)
        ModuleLog.warn(detail, null)
    }

    private companion object {
        /** 已经输出过「助手单例缺失」的类；进程内共用，避免每次刷新目录都重复输出。 */
        val reportedMissing = java.util.Collections.synchronizedSet(HashSet<String>())
    }
}

/**
 * 目录条目的图标：工具取侧边栏包内的资源图标，分身取启动器图标与系统绘制的分身角标，
 * 其余条目取宿主快捷方式助手给出的图标字节，取不到时退回应用图标。
 *
 * @param context 当前进程的 Context，用来取应用图标、启动器服务与系统徽标。
 * @param helpers 宿主助手类的单例获取与初始化；读取快捷方式图标时使用。
 * @param autoMap 侧边栏 APK 的结构解析结果；只在读取快捷方式图标时取值。
 */
internal class SidebarLocalToolIcons(
    private val context: Context,
    private val helpers: SidebarLocalToolHelpers,
    private val autoMap: () -> SidebarAutoMapResult?,
) {
    /** 工具图标：资源 id 为 0 或取不到资源时退回侧边栏应用图标。 */
    fun toolIcon(packageContext: Context, resId: Int): Bitmap {
        val drawable = if (resId != 0) {
            runCatching { packageContext.getDrawable(resId) }.getOrNull()
        } else null
        return (drawable ?: appIcon(packageContext, null)).toIconBitmap()
    }

    /** 应用图标：按包名取；包名为空或取不到时依次退回侧边栏应用图标、系统默认活动图标。 */
    fun appIcon(packageContext: Context, packageName: String?): Drawable {
        val drawable = packageName?.takeIf { it.isNotBlank() }?.let { name ->
            runCatching { context.packageManager.getApplicationIcon(name) }.getOrNull()
        }
        return drawable
            ?: runCatching { context.packageManager.getApplicationIcon(KnownPackages.SIDEBAR) }.getOrNull()
            ?: context.packageManager.defaultActivityIcon
    }

    /** 应用图标的位图形式，尺寸为 ICON_SIZE。 */
    fun appIconBitmap(packageContext: Context, packageName: String): Bitmap =
        appIcon(packageContext, packageName).toIconBitmap()

    /**
     * 快捷方式图标：auto.getShortcut(alias) 取到快捷方式对象后，先读 auto.shortcutGetIcon 对应的方法，
     * 再读 auto.shortcutIconField 对应的字段，得到图标字节。
     * 任一步取不到、字节为空或超过上限、解不出尺寸时返回 null，由调用方退回应用图标。
     */
    fun shortcutIcon(loader: ClassLoader, alias: String): Bitmap? {
        val bytes = runCatching {
            val auto = autoMap() ?: return@runCatching null
            val shortcutName = auto.getShortcut ?: return@runCatching null
            val shortcutHelperName = auto.shortcutHelperClass?.let { panelClassName(it) }
                ?: return@runCatching null
            val helperClass = loader.loadClass(shortcutHelperName)
            val helper =
                helpers.helperInstance(helperClass, auto.shortcutSingletonField)
                    ?: return@runCatching null
            val method =
                declaredMethod(helperClass, shortcutName, String::class.java)
                    ?: return@runCatching null
            val instance = runCatching { method.invoke(helper, alias) }.getOrNull()
                ?: return@runCatching null
            var iconBytes: ByteArray? = null
            val getterName = auto.shortcutGetIcon
            if (getterName != null) {
                val getter = declaredMethod(instance.javaClass, getterName)
                if (getter != null && getter.parameterCount == 0 &&
                    getter.returnType == ByteArray::class.java
                ) {
                    iconBytes = runCatching { getter.invoke(instance) as? ByteArray }.getOrNull()
                }
            }
            if (iconBytes == null) {
                val fieldName = auto.shortcutIconField
                if (fieldName != null) {
                    iconBytes = runCatching {
                        findField(instance.javaClass, fieldName)?.get(instance) as? ByteArray
                    }.getOrNull()
                }
            }
            iconBytes
        }.getOrNull() ?: return null
        if (!SidebarToolIconRules.isDecodableSize(bytes.size)) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val options = BitmapFactory.Options().apply {
            inSampleSize =
                SidebarToolIconRules.sampleSize(
                    bounds.outWidth,
                    bounds.outHeight,
                    SidebarEntryProtocol.ICON_SIZE * 2,
                )
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)?.toIconBitmap()
    }

    /** 分身应用的启动入口：在分身用户里按包名解析到的第一个启动 Activity；包名为空或用户 id 无效时返回 null。 */
    fun cloneActivity(packageName: String, entryUserId: Int): LauncherActivityInfo? {
        if (packageName.isBlank() || !SidebarToolUserIds.isCloneUserId(entryUserId)) return null
        return try {
            context.getSystemService(LauncherApps::class.java)
                ?.getActivityList(
                    packageName,
                    UserHandle.getUserHandleForUid(SidebarToolUserIds.uidOfUserId(entryUserId)),
                )
                ?.firstOrNull()
        } catch (_: RuntimeException) {
            null
        }
    }

    fun launcherIcon(info: LauncherActivityInfo): Bitmap? = try {
        info.getIcon(context.resources.displayMetrics.densityDpi)?.toIconBitmap()
    } catch (_: RuntimeException) {
        null
    }

    /** 让系统在透明底图上绘制分身角标，位置与比例沿用系统徽标规则。 */
    fun cloneBadge(info: LauncherActivityInfo): Bitmap? {
        val size = SidebarEntryProtocol.ICON_SIZE
        val blank = createBitmap(size, size, Bitmap.Config.ARGB_8888).toDrawable(context.resources)
        val badged = try {
            context.packageManager.getUserBadgedIcon(blank, info.user)
        } catch (_: RuntimeException) {
            return null
        }
        if (badged === blank) return null
        return badged.toIconBitmap().takeIf { bitmap ->
            IntArray(size * size)
                .also { bitmap.getPixels(it, 0, size, 0, 0, size, size) }
                .any { it ushr 24 != 0 }
        }
    }

    /** 把图标绘制到 ICON_SIZE 见方的位图上。 */
    private fun Drawable.toIconBitmap(): Bitmap = createBitmap(
        SidebarEntryProtocol.ICON_SIZE,
        SidebarEntryProtocol.ICON_SIZE,
        Bitmap.Config.ARGB_8888,
    ).also {
        setBounds(0, 0, it.width, it.height)
        draw(Canvas(it))
    }

    private fun Bitmap.toIconBitmap(): Bitmap = this
}

/**
 * 工具的解析、调用与失败兜底：按别名从宿主工具表取出工具实例并调用其处理方法；处理失败时读出工具声明的
 * 目标包，按顺序尝试冷启动应用入口。
 *
 * 与原生侧边栏一致，处理方法里的启动逻辑（Intent / 厂商 API）原样保留，模块侧不复制任何单工具的映射。
 *
 * @param context 当前进程的 Context，用来查询包是否安装。
 * @param environment 宿主代码的加载环境。
 * @param helpers 宿主助手类的单例获取与初始化。
 * @param entries 当前已加载的目录；冷启动兜底从这里取工具条目的包名，目录未加载时为 null。
 * @param ensureLoaded 解析工具前先执行：读取目录时助手初始化会创建工具助手单例，未读过目录的进程里该单例为 null。
 * @param info 输出 INFO 级日志码。
 */
internal class SidebarLocalToolLauncher(
    private val context: Context,
    private val environment: SidebarLocalToolEnvironment,
    private val helpers: SidebarLocalToolHelpers,
    private val entries: () -> List<SelectableEntry>?,
    private val ensureLoaded: () -> Unit,
    private val info: (code: String) -> Unit,
) {
    /** 按别名取工具实例；加载环境、结构解析结果或任一成员缺失时返回 null。 */
    fun tool(alias: String): Any? {
        // 必须先 load()：助手 init 会顺带创建工具助手单例并写入静态字段，
        // 还没读过目录的进程直接读静态字段会是 null。
        ensureLoaded()
        val loader = environment.contextAndLoader()?.second ?: return null
        val auto = environment.autoMap() ?: return null
        val methodName = auto.getToolByAlias ?: return null
        val helperName = auto.toolHelperClass?.let { panelClassName(it) } ?: return null
        val helperClass = loader.loadClass(helperName)
        val helper = helpers.helperInstance(helperClass, auto.toolSingletonField) ?: return null
        val method = declaredMethod(helperClass, methodName, String::class.java) ?: return null
        return runCatching { method.invoke(helper, alias) }.getOrNull()
    }

    /**
     * 调用工具的处理方法，方法名取结构解析结果。
     * 结构解析结果或方法缺失时抛出原因码为 SIDEBAR_LOCAL_* 的异常，由调用方记入启动失败日志。
     */
    fun handle(instance: Any) {
        val auto = environment.autoMap() ?: error("SIDEBAR_LOCAL_NO_AUTOMAP")
        val methodName = auto.handle ?: error("SIDEBAR_LOCAL_NO_HANDLE")
        val method = declaredMethod(instance.javaClass, methodName)
            ?: error("SIDEBAR_LOCAL_NO_HANDLE_METHOD")
        method.invoke(instance)
    }

    /**
     * 工具处理方法失败后的冷启动兜底：读出工具声明的目标包并启动应用入口。
     *
     * 方法名只是候选（不同 ROM 可能混淆）；取不到目标包或目标未安装时不启动，由调用方汇报失败。
     */
    fun fallbackColdStartApp(instance: Any, alias: String) {
        val packageManager = try {
            context.packageManager
        } catch (_: Throwable) {
            return
        }
        val candidates = LinkedHashSet<String>()
        val entry = entries()?.firstOrNull { entry ->
            val target = entry.pinned as? PinnedTarget.Sidebar
            target?.kind == PinnedTarget.Kind.Tool && target.alias == alias
        }
        entry?.pkg?.takeIf { it.isNotBlank() }?.let(candidates::add)
        var type: Class<*>? = instance.javaClass
        while (type != null) {
            for (name in SidebarToolLaunchRules.PACKAGE_GETTER_NAMES) {
                val method = type.declaredMethods.firstOrNull { m ->
                    m.name == name && m.parameterCount == 0
                } ?: continue
                method.isAccessible = true
                val value = runCatching { method.invoke(instance) }.getOrNull()
                SidebarToolLaunchRules.addDeclaredPackages(candidates, value)
            }
            type = type.superclass
        }
        val launched =
            SidebarToolLaunchRules.coldStart(
                candidates,
                isInstalled = { pkg ->
                    runCatching {
                        packageManager.getApplicationInfo(
                            pkg,
                            PackageManager.ApplicationInfoFlags.of(0),
                        )
                    }.isSuccess
                },
                launch = { pkg ->
                    ToolLaunchDispatcher.coldStartApp(pkg, "tool_error_" + alias)
                },
            )
        if (launched != null) info("SIDEBAR_LOCAL_COLD_START_APP_" + launched + "_" + alias)
    }
}

/**
 * 侧边栏本地工具共用的反射访问：沿类层级查找字段与方法、按候选名调用无参 void 方法、剥掉反射的包装异常。
 *
 * 查找不并入 runtime/OemReflection。依据：OemReflection 按「类名#成员名」缓存查找结果，而加载环境的兜底路径
 * 每次新建的 DexClassLoader 都会产出一套同名的新类，缓存命中会把另一套类的成员用到当前实例上，读取结果
 * 随进程内类加载器的数量变化；OemReflection.findMethod 在类层级里找不到时还会退回接口上声明的公开方法
 * （如默认方法），与这里只认类层级内声明成员的取值方式不同。
 *
 * 查不到时返回 null，由调用方降级或记录日志码。
 */
internal object SidebarLocalToolReflection {
    /**
     * 在类层级里找第一个类型兼容的非静态实例字段（含父类，不含 Object）。
     * 按类型而不是按字段名定位：代理的 Context 字段名随宿主版本变化，字段类型不变。
     */
    fun findFieldOfType(cls: Class<*>, want: Class<*>): Field? {
        var t: Class<*>? = cls
        while (t != null && t != Any::class.java) {
            for (field in t.declaredFields) {
                if (Modifier.isStatic(field.modifiers)) continue
                if (want.isAssignableFrom(field.type)) {
                    field.isAccessible = true
                    return field
                }
            }
            t = t.superclass
        }
        return null
    }

    /** 按字段名沿类层级查找（含父类，不含 Object）；找不到返回 null，由调用方降级。 */
    fun findField(cls: Class<*>, name: String): Field? {
        var t: Class<*>? = cls
        while (t != null && t != Any::class.java) {
            val found = runCatching { t!!.getDeclaredField(name) }.getOrNull()
            if (found != null) {
                found.isAccessible = true
                return found
            }
            t = t.superclass
        }
        return null
    }

    /** 按候选名字找公开的无参 void 方法调用，返回是否真的调到了。 */
    fun callNoArgVoid(target: Any, vararg names: String): Boolean {
        for (name in names) {
            val method =
                target.javaClass.methods.firstOrNull {
                    it.name == name && it.parameterCount == 0 && it.returnType == Void.TYPE
                } ?: continue
            val ok = runCatching { method.invoke(target) }.isSuccess
            if (ok) return true
        }
        return false
    }

    /** 按名字与参数类型在类层级里找方法；参数类型按精确匹配。 */
    fun declaredMethod(
        cls: Class<*>,
        name: String,
        vararg params: Class<*>,
    ): Method? {
        var t: Class<*>? = cls
        while (t != null && t != Any::class.java) {
            val method =
                t.declaredMethods.firstOrNull { m ->
                    m.name == name && m.parameterCount == params.size &&
                        params.indices.all { i -> m.parameterTypes[i] == params[i] }
                }
            if (method != null) {
                method.isAccessible = true
                return method
            }
            t = t.superclass
        }
        return null
    }

    /**
     * 按字段名读值（含父类）；字段名为 null 或读取失败时返回 null。
     * 字段名由 SidebarAutoMap 解析得到，各字段的语义见 SidebarToolEntryRules 的条目整理。
     */
    fun fieldValue(bean: Any, name: String?): Any? =
        name?.let { n -> runCatching { findField(bean.javaClass, n)?.get(bean) }.getOrNull() }

    /** 反射调用抛出的 InvocationTargetException 改为其目标异常，日志里直接显示宿主代码的异常。 */
    fun unwrap(throwable: Throwable): Throwable =
        if (throwable is InvocationTargetException) throwable.targetException ?: throwable
        else throwable
}
