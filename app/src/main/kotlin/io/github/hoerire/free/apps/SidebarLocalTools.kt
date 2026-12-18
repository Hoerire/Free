package io.github.hoerire.free.apps

import android.content.Context
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.os.Process
import android.os.UserHandle
import android.util.Log
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.toDrawable
import dalvik.system.DexClassLoader
import io.github.hoerire.free.config.PinnedTarget
import io.github.hoerire.free.platform.coloros.SidebarEntryProtocol
import io.github.hoerire.free.platform.coloros.ToolLaunchPolicy
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Modifier
import io.github.hoerire.free.config.KnownPackages

/**
 * 在本进程内直接加载侧边栏 APK 的 dex，读出工具 / 快捷方式 / 分身应用三类条目，
 * 并在本进程执行工具。
 *
 * 这里**没有任何跨进程调用**：不广播、不经过 system_server 转发、不 bindService。
 * App 进程和 system_server 各自 new 一份，各读各的。
 *
 * 依据：侧边栏靠助手类初始化工具 / 快捷方式 / 应用三组代理表，再通过各代理取数据；
 * 助手类、代理角色、入口字段与 Context 持有字段都由 SidebarAutoMap 从 APK dex 结构解析，
 * 不再写死类名或成员名。工具表读取前会把结构解析出的应用级 Context 静态字段指向侧边栏包的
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
     * 本模块不复制任何单工具的映射。
     */
    fun launch(alias: String, beforeLaunch: () -> Boolean): Boolean {
        Log.d(TAG, "SIDEBAR_LOCAL_LAUNCH_ENTER_" + alias)
        val instance = try {
            tool(alias)
        } catch (caught: Throwable) {
            Log.w(TAG, "SIDEBAR_LOCAL_LAUNCH_RESOLVE_FAILED_" + alias, unwrap(caught))
            null
        } ?: run {
            Log.w(TAG, "SIDEBAR_LOCAL_LAUNCH_NO_TOOL_" + alias, null)
            return false
        }
        Log.d(TAG, "SIDEBAR_LOCAL_TOOL_FOUND_" + alias + "_" + instance.javaClass.name)
        if (!beforeLaunch()) {
            Log.w(TAG, "SIDEBAR_LOCAL_GUARD_FALSE_" + alias, null)
            return false
        }
        return try {
            val auto = autoMap() ?: error("SIDEBAR_LOCAL_NO_AUTOMAP")
            val methodName = auto.handle ?: error("SIDEBAR_LOCAL_NO_HANDLE")
            val method = declaredMethod(instance.javaClass, methodName)
                ?: error("SIDEBAR_LOCAL_NO_HANDLE_METHOD")
            method.invoke(instance)
            Log.d(TAG, "SIDEBAR_LOCAL_LAUNCHED_" + alias)
            true
        } catch (caught: Throwable) {
            Log.w(TAG, "SIDEBAR_LOCAL_LAUNCH_FAILED_" + alias, unwrap(caught))
            // 工具自身 handle() 异常、没有产出 Intent 时，走统一冷启动常量的应用入口兜底。
            runCatching { fallbackColdStartApp(instance, alias) }
            false
        }
    }

    /**
     * 正常 handle() 失败后的统一冷启动兜底：解析工具声明的目标包并启动应用入口。
     * 方法名只是候选（不同 ROM 可能混淆），解析不到/包不存在时安静放弃，由调用方汇报失败。
     */
    private fun fallbackColdStartApp(instance: Any, alias: String) {
        val packageManager = try {
            context.packageManager
        } catch (_: Throwable) {
            return
        }
        val candidates = LinkedHashSet<String>()
        val entry = state?.entries?.firstOrNull { entry ->
            val target = entry.pinned as? PinnedTarget.Sidebar
            target?.kind == PinnedTarget.Kind.Tool && target.alias == alias
        }
        entry?.pkg?.takeIf { it.isNotBlank() }?.let(candidates::add)
        var type: Class<*>? = instance.javaClass
        while (type != null) {
            for (name in listOf("getValidPkg", "getPkgs")) {
                val method = type.declaredMethods.firstOrNull { m ->
                    m.name == name && m.parameterCount == 0
                } ?: continue
                method.isAccessible = true
                val value = runCatching { method.invoke(instance) }.getOrNull()
                when (value) {
                    is String -> if (value.isNotBlank()) candidates.add(value)
                    is Array<*> -> value.filterIsInstance<String>().forEach {
                        if (it.isNotBlank()) candidates.add(it)
                    }
                }
            }
            type = type.superclass
        }
        for (pkg in candidates) {
            if (pkg == ToolLaunchPolicy.SIDEBAR_PACKAGE || pkg == ToolLaunchPolicy.MODULE_PACKAGE) continue
            val installed =
                runCatching {
                    packageManager.getApplicationInfo(
                        pkg,
                        PackageManager.ApplicationInfoFlags.of(0),
                    )
                }.isSuccess
            if (!installed) continue
            if (io.github.hoerire.free.platform.coloros.ToolLaunchDispatcher
                    .coldStartApp(pkg, "tool_error_" + alias)
            ) {
                Log.i(TAG, "SIDEBAR_LOCAL_COLD_START_APP_" + pkg + "_" + alias)
                return
            }
        }
    }

    private fun tool(alias: String): Any? {
        // 必须先 load()：助手 init 会顺带创建工具助手单例并写入静态字段，
        // 还没读过目录的进程直接读静态字段会是 null。
        load()
        val loader = contextAndLoader()?.second ?: return null
        val auto = autoMap() ?: return null
        val methodName = auto.getToolByAlias ?: return null
        val helperName = auto.toolHelperClass?.let { panelClassName(it) } ?: return null
        val helperClass = loader.loadClass(helperName)
        val helper = helperInstance(helperClass, auto.toolSingletonField) ?: return null
        val method = declaredMethod(helperClass, methodName, String::class.java) ?: return null
        return runCatching { method.invoke(helper, alias) }.getOrNull()
    }

    private fun read(): State {
        val (packageContext, loader) = contextAndLoader() ?: run {
            Log.w(TAG, "SIDEBAR_LOCAL_CONTEXT_LOADER_FAILED_" + (lastError ?: "UNKNOWN"), null)
            return State(emptyList())
        }
        val beans = try {
            entryBeans(packageContext, loader)
        } catch (caught: Throwable) {
            lastError = "ENTRY_BEANS_FAILED"
            Log.w(TAG, "SIDEBAR_LOCAL_ENTRY_BEANS_FAILED", unwrap(caught))
            emptyList()
        }
        // 兜底路径单独包一层：该路径失败时不得再抛出，以免覆盖 entryBeans 的失败原因。
        val toolsOnly =
            if (beans.isEmpty()) {
                runCatching { toolsOnly(packageContext, loader) }
                    .onFailure {
                        Log.w(TAG, "SIDEBAR_LOCAL_TOOLS_ONLY_FAILED", unwrap(it))
                        if (lastError == null) lastError = "TOOLS_ONLY_FAILED"
                    }
                    .getOrDefault(emptyList())
            } else {
                emptyList()
            }
        val source = beans.ifEmpty { toolsOnly }
        val userId = Process.myUid() / USER_OFFSET
        val result = ArrayList<SelectableEntry>(source.size)
        val seen = HashSet<PinnedTarget>()
        for (bean in source) {
            try {
                val entry = entry(packageContext, loader, bean, userId) ?: continue
                if (seen.add(entry.pinned)) result.add(entry)
            } catch (caught: Throwable) {
                Log.w(TAG, "SIDEBAR_LOCAL_BEAN_FAILED", unwrap(caught))
            }
        }
        val built = State(result)
        synchronized(this) { state = built }
        lastError = if (result.isEmpty()) "EMPTY" else null
        val kinds = result.groupingBy { (it.pinned as PinnedTarget.Sidebar).kind }.eachCount()
        Log.d(TAG, "SIDEBAR_LOCAL_ENTRIES_" + result.size + "_" + kinds)
        return built
    }

    /**
     * 取 OEM 助手的单例：只认 SidebarAutoMap 解析出的静态单例字段。
     *
     * 新进程里助手类的静态单例字段可能是 null：优先调用结构解析出的静态工厂（写回单例字段），
     * 没有工厂且确认存在公开无参构造时构造后由 init 初始化。不写死工厂方法名，也不做
     * 通用反射兜底。
     */
    private fun helperInstance(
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

    /** 解析不到助手单例时，把类的真实方法/字段列出来（只报一次），方便按新 ROM 补适配。 */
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
        Log.w(TAG, detail)
        io.github.hoerire.free.log.ModuleLog.warn(detail, null)
    }

    /** 调 auto.init 解析出的 init(Context)；名字完全来自 SidebarAutoMap。 */
    private fun initHelper(
        cls: Class<*>,
        helper: Any,
        packageContext: Context,
        auto: SidebarAutoMapResult?,
    ) {
        val name = auto?.init
        if (name == null) {
            Log.w(TAG, "SIDEBAR_LOCAL_INIT_UNAVAILABLE_" + cls.simpleName, null)
            return
        }
        val method = declaredMethod(cls, name, Context::class.java)
        if (method == null) {
            Log.w(TAG, "SIDEBAR_LOCAL_INIT_METHOD_MISSING_" + cls.simpleName, null)
            return
        }
        runCatching { method.invoke(helper, packageContext) }
            .onFailure { Log.w(TAG, "SIDEBAR_LOCAL_INIT_FAILED_" + cls.simpleName, it) }
    }

    /** OEM 的完整目录：工具 + 快捷方式/应用 + 分身。始终走代理表路径。 */
    private fun entryBeans(packageContext: Context, loader: ClassLoader): List<Any> {
        val auto = autoMap() ?: return emptyList()
        seedApplicationContext(loader, packageContext, auto)
        val helperName = auto.helperClass?.let { panelClassName(it) } ?: return emptyList()
        val helperClass = loader.loadClass(helperName)
        val helper =
            helperInstance(
                cls = helperClass,
                singletonField = auto.helperSingletonField,
                factoryMethod = auto.helperSingletonFactory,
                allowNoArgConstructor = auto.helperNoArgConstructor,
                writeSingletonOnConstruct = true,
            ) ?: return emptyList()
        initHelper(helperClass, helper, packageContext, auto)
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
        val proxies =
            ((proxiesField?.get(helper) as? Collection<*>) ?: emptyList<Any>())
                .filterNotNull()
                .filter { proxy ->
                    val descriptor = "L" + proxy.javaClass.name.replace('.', '/') + ";"
                    descriptor == launcherDesc || descriptor == toolDesc || descriptor == shortcutDesc
                }
        reportOnce("PROXIES_" + proxies.size, "SIDEBAR_LOCAL_PROXIES_" + proxies.size)
        val beans = ArrayList<Any>()
        for (proxy in proxies) {
            val cls = proxy.javaClass
            // 目录只取结构解析出的三类代理：工具、快捷方式、应用/分身。其余代理（如用户布局代理）
            // 会重复携带工具/应用条目，混进来会让目录出现同别名重复项。
            val descriptor = "L" + cls.name.replace('.', '/') + ";"
            val isLauncher = descriptor == launcherDesc
            val isTool = descriptor == toolDesc
            val isShortcut = descriptor == shortcutDesc
            if (!isLauncher && !isTool && !isShortcut) {
                reportOnce("SKIP_PROXY_" + cls.simpleName, "SIDEBAR_LOCAL_SKIP_PROXY_" + cls.simpleName)
                continue
            }
            // 代理的 Context 字段为空时补上侧边栏包的 Context（按类型查找，不写死字段名）。
            runCatching {
                val ctxField = findFieldOfType(cls, Context::class.java)
                if (ctxField != null && ctxField.get(proxy) == null) ctxField.set(proxy, packageContext)
            }
            if (isLauncher) {
                val called = auto.launcherLoad?.let { callNoArgVoid(proxy, it) } ?: false
                reportOnce("LAUNCH_LOAD_" + called, "SIDEBAR_LOCAL_LAUNCHER_LOAD_" + called)
                if (called) runCatching { Thread.sleep(350L) }
            } else {
                // 排除 auto.clearLike 里的 clear/destroy 方法；auto.preload 为空时不猜。
                val destructive = auto.clearLike.toSet()
                val loadName = auto.preload?.takeIf { it !in destructive }
                if (loadName != null) callNoArgVoid(proxy, loadName)
            }
            val data = readProxyData(proxy, auto)
            reportOnce("PROXY_" + cls.simpleName + "_" + data.size, "SIDEBAR_LOCAL_DATA_" + cls.simpleName + "_" + data.size)
            for (item in data) if (isEntryBean(item, auto)) beans.add(item)
        }
        if (beans.isEmpty()) {
            // 再兜一层：直接调助手类上返回集合的静态方法（纯结构，无写死名字）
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

    private fun isEntryBean(item: Any?, auto: SidebarAutoMapResult): Boolean {
        if (item == null) return false
        val desc = auto.entryBeanClass ?: return false
        return panelClassName(desc) == item.javaClass.name
    }

    private fun readProxyData(proxy: Any, auto: SidebarAutoMapResult): List<Any> {
        val name = auto.dataAccessor ?: return emptyList()
        val method = declaredMethod(proxy.javaClass, name) ?: return emptyList()
        if (method.parameterCount != 0 || !Collection::class.java.isAssignableFrom(method.returnType)) {
            return emptyList()
        }
        val direct = runCatching { method.invoke(proxy) as? Collection<*> }.getOrNull()
        return direct?.filterNotNull().orEmpty()
    }

    private fun findFieldOfType(cls: Class<*>, want: Class<*>): java.lang.reflect.Field? {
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

    private fun findField(cls: Class<*>, name: String): java.lang.reflect.Field? {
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

    /** 按候选名字找无参 void 方法调用，返回是否真的调到了。 */
    private fun callNoArgVoid(target: Any, vararg names: String): Boolean {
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
    private fun declaredMethod(
        cls: Class<*>,
        name: String,
        vararg params: Class<*>,
    ): java.lang.reflect.Method? {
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

    private fun reportOnce(tag: String, code: String) {
        if (!reportedOnce.add(tag)) return
        io.github.hoerire.free.log.ModuleLog.warn(code, null)
    }

    /** 兜底：只读工具表（助手目录初始化失败时仍保留工具）。 */
    private fun toolsOnly(packageContext: Context, loader: ClassLoader): List<Any> {
        val auto = autoMap() ?: return emptyList()
        val toolName = auto.toolHelperClass?.let { panelClassName(it) } ?: return emptyList()
        val helperClass = loader.loadClass(toolName)
        val helper = helperInstance(helperClass, auto.toolSingletonField) ?: return emptyList()
        initHelper(helperClass, helper, packageContext, auto)
        val map =
            runCatching {
                findFieldOfType(helperClass, Map::class.java)?.get(helper) as? Map<*, *>
            }.getOrNull() ?: return emptyList()
        return map.values.filterNotNull()
    }

    /**
     * 读一条 EntryBean。
     *
     * 字段名只来自 SidebarAutoMap 按 Parcelable 字段读取顺序解析出的 entryFields；
     * 不保留任何 getter 分支或写死字段名。17 以 mutiUserId != 0 判定 cloned；
     * ColorOS 15 没有 mutiUserId 字段，退回读取 EntryBean 的 isCloned 布尔。
     */
    private fun entry(packageContext: Context, loader: ClassLoader, bean: Any, ownerUserId: Int): SelectableEntry? {
        val fields = autoMap() ?: return null
        val typeField = fields.entryField("type") ?: return null
        val categoryField = fields.entryField("category") ?: return null
        // 17 的 EntryBean 记录分身用户 id；ColorOS 15（15.5.7）只有一个 isCloned 布尔。
        val userIdField = fields.entryField("mutiUserId")
        val clonedField = fields.entryField("isCloned")
        if (userIdField == null && clonedField == null) return null
        val hiddenField = fields.entryField("isHidden") ?: return null
        val aliasField = fields.entryField("alias") ?: return null
        val pkgField = fields.entryField("pkg") ?: return null
        val labelField = fields.entryField("label") ?: return null
        val iconField = fields.entryField("iconRes") ?: return null
        val nativeType = fieldValue(bean, typeField) as? Int ?: return null
        val category = fieldValue(bean, categoryField) as? Int ?: return null
        val entryUserId = (userIdField?.let { fieldValue(bean, it) } as? Int) ?: 0
        val cloned =
            if (userIdField != null) {
                entryUserId != 0
            } else {
                (clonedField?.let { fieldValue(bean, it) } as? Boolean) == true
            }
        val hidden = (fieldValue(bean, hiddenField) as? Boolean) == true
        if (hidden) return null
        val kind = kindOf(nativeType, category, cloned, entryUserId, ownerUserId) ?: return null
        val aliasRaw = fieldValue(bean, aliasField) as? String
        val alias = aliasRaw?.takeIf { it.isNotBlank() } ?: return null
        val packageName = (fieldValue(bean, pkgField) as? String).orEmpty()
        val label =
            (fieldValue(bean, labelField) as? String)?.takeIf { it.isNotBlank() } ?: alias
        // 分身统一成 App 侧约定：alias=pkg#entryUserId、userId=entryUserId，
        // 与气泡分身目录产出同一 target，避免重复且不再按 ownerUserId=0 误启动主用户。
        val pinned =
            if (kind == PinnedTarget.Kind.CloneApp) {
                PinnedTarget.Sidebar(kind, packageName + "#" + entryUserId, entryUserId)
            } else {
                PinnedTarget.Sidebar(kind, alias, ownerUserId)
            }
        val cloneInfo = if (kind == PinnedTarget.Kind.CloneApp) cloneActivity(packageName, entryUserId) else null
        val iconRes = (fieldValue(bean, iconField) as? Int) ?: 0
        val icon = when (kind) {
            PinnedTarget.Kind.Tool -> drawableIcon(packageContext, iconRes)
            PinnedTarget.Kind.CloneApp -> cloneInfo?.let { launcherIcon(it) } ?: appIcon(packageContext, packageName).toIconBitmap()
            else -> shortcutIcon(loader, alias) ?: appIcon(packageContext, packageName).toIconBitmap()
        }
        return SelectableEntry(
            pinned = pinned,
            title = label.take(160),
            pkg = packageName.take(256),
            glyph = icon,
            overlay = cloneInfo?.let { cloneBadge(it) },
        )
    }

    /** 与原生侧边栏一致的条目类别判定。 */
    private fun kindOf(type: Int, category: Int, cloned: Boolean, entryUserId: Int, ownerUserId: Int): PinnedTarget.Kind? = when {
        type == 0 && !cloned -> PinnedTarget.Kind.Tool
        type == 1 && !cloned -> PinnedTarget.Kind.Shortcut
        type == 2 && !cloned && category == LAUNCHER_SHORTCUT_CATEGORY -> PinnedTarget.Kind.AppEntry
        type == 2 && cloned && category != LAUNCHER_SHORTCUT_CATEGORY &&
            entryUserId in 1..MAX_USER_ID && entryUserId != ownerUserId -> PinnedTarget.Kind.CloneApp

        else -> null
    }

    /** 助手类方法体引用的静态 Context 字段（由 SidebarAutoMap 结构解析给出类与字段名）。 */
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
        }.onFailure { Log.w(TAG, "SIDEBAR_LOCAL_APP_CONTEXT_FAILED", it) }
    }

    /** 侧边栏包的 Context + 能加载到它代码的类加载器；两条路都失败返回 null。 */
    private fun contextAndLoader(): Pair<Context, ClassLoader>? {
        // 必须复用同一个 ClassLoader：OEM 的工具表是静态单例，第二次调用如果拿到新的
        // ClassLoader（DexClassLoader 每次 new 都是新的一份类），静态单例会重新变成 null。
        cached?.let { return it }
        // 后台线程首次加载时触发一次 dex 自动解析；失败只留一行诊断。
        runCatching { SidebarAutoMap.resolve(context) }
        val helperName = autoMap()?.helperClass?.let { panelClassName(it) } ?: return null
        val built = buildContextAndLoader(helperName) ?: return null
        cached = built
        if (io.github.hoerire.free.settings.HookRuntimeFlag.active) {
            SidebarAppPlatformHook.install(built.first, built.second, autoMap())
        }
        return built
    }

    private fun autoMap(): SidebarAutoMapResult? =
        runCatching { SidebarAutoMap.resolve(context) }.getOrNull()


    @Volatile
    private var cached: Pair<Context, ClassLoader>? = null

    private fun buildContextAndLoader(helperName: String): Pair<Context, ClassLoader>? {
        // 首选：已安装包的 ClassLoader。多 dex 与 AOT 由系统处理；DexClassLoader 直接开 APK
        // 时通常只认 classes.dex，而这三张表都在 classes2。
        val withCode = runCatching {
            context.createPackageContext(SIDEBAR_PACKAGE, Context.CONTEXT_INCLUDE_CODE)
        }.getOrNull()
        if (withCode?.classLoader != null &&
            runCatching { withCode.classLoader.loadClass(helperName) }.isSuccess
        ) {
            return withCode to withCode.classLoader
        }
        // 兜底：自行打开 APK。父加载器用 boot，避免 OEM 的 kotlin/androidx 被本模块同名类遮蔽。
        val plain = runCatching {
            context.createPackageContext(SIDEBAR_PACKAGE, 0)
        }.getOrNull() ?: run {
            lastError = "NO_CONTEXT"
            return null
        }
        val apk = runCatching {
            context.packageManager
                .getApplicationInfo(SIDEBAR_PACKAGE, PackageManager.ApplicationInfoFlags.of(0))
                .sourceDir
        }.getOrNull() ?: run {
            lastError = "NO_PACKAGE"
            return null
        }
        val loader = runCatching {
            DexClassLoader(apk, null, null, ClassLoader.getSystemClassLoader())
        }.getOrNull() ?: run {
            lastError = "NO_LOADER"
            return null
        }
        return plain to loader
    }

    private fun drawableIcon(packageContext: Context, resId: Int): Bitmap {
        val drawable = if (resId != 0) {
            runCatching { packageContext.getDrawable(resId) }.getOrNull()
        } else null
        return (drawable ?: appIcon(packageContext, null)).toIconBitmap()
    }

    private fun appIcon(packageContext: Context, packageName: String?): Drawable {
        val drawable = packageName?.takeIf { it.isNotBlank() }?.let { name ->
            runCatching { context.packageManager.getApplicationIcon(name) }.getOrNull()
        }
        return drawable
            ?: runCatching { context.packageManager.getApplicationIcon(SIDEBAR_PACKAGE) }.getOrNull()
            ?: context.packageManager.defaultActivityIcon
    }

    /** 快捷方式图标：auto.getShortcut(alias) → auto.shortcutGetIcon / auto.shortcutIconField。 */
    private fun shortcutIcon(loader: ClassLoader, alias: String): Bitmap? {
        val bytes = runCatching {
            val auto = autoMap() ?: return@runCatching null
            val shortcutName = auto.getShortcut ?: return@runCatching null
            val shortcutHelperName = auto.shortcutHelperClass?.let { panelClassName(it) }
                ?: return@runCatching null
            val helperClass = loader.loadClass(shortcutHelperName)
            val helper =
                helperInstance(helperClass, auto.shortcutSingletonField)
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
        if (bytes.isEmpty() || bytes.size > MAX_ICON_BYTES) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val options = BitmapFactory.Options().apply {
            inSampleSize = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / inSampleSize > SidebarEntryProtocol.ICON_SIZE * 2) {
                inSampleSize *= 2
            }
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)?.toIconBitmap()
    }

    private fun cloneActivity(packageName: String, entryUserId: Int): LauncherActivityInfo? {
        if (packageName.isBlank() || entryUserId !in 1..MAX_USER_ID) return null
        return try {
            context.getSystemService(LauncherApps::class.java)
                ?.getActivityList(packageName, UserHandle.getUserHandleForUid(entryUserId * USER_OFFSET))
                ?.firstOrNull()
        } catch (_: RuntimeException) {
            null
        }
    }

    private fun launcherIcon(info: LauncherActivityInfo): Bitmap? = try {
        info.getIcon(context.resources.displayMetrics.densityDpi)?.toIconBitmap()
    } catch (_: RuntimeException) {
        null
    }

    /** 让系统在透明底图上绘制分身角标，位置与比例沿用系统徽标规则。 */
    private fun cloneBadge(info: LauncherActivityInfo): Bitmap? {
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

    private fun Drawable.toIconBitmap(): Bitmap = createBitmap(
        SidebarEntryProtocol.ICON_SIZE,
        SidebarEntryProtocol.ICON_SIZE,
        Bitmap.Config.ARGB_8888,
    ).also {
        setBounds(0, 0, it.width, it.height)
        draw(Canvas(it))
    }

    private fun Bitmap.toIconBitmap(): Bitmap = this

    private fun unwrap(throwable: Throwable): Throwable =
        if (throwable is InvocationTargetException) throwable.targetException ?: throwable
        else throwable

    /** 按字段名（含父类）读值：混淆 ROM 的字段名由 SidebarAutoMap 解析得到，语义见 [entry]。 */
    private fun fieldValue(bean: Any, name: String?): Any? =
        name?.let { n -> runCatching { findField(bean.javaClass, n)?.get(bean) }.getOrNull() }

    private companion object {
        const val TAG = "FreeSidebarLocal"
        const val SIDEBAR_PACKAGE = KnownPackages.SIDEBAR
        /** 已经报过「助手方法缺失」的类，避免每次刷新都刷一行。 */
        val reportedMissing = java.util.Collections.synchronizedSet(HashSet<String>())

        /** 已经打过一次日志的适配分支（避免每次刷新刷屏）。 */
        val reportedOnce = java.util.Collections.synchronizedSet(HashSet<String>())

        const val LAUNCHER_SHORTCUT_CATEGORY = 11
        const val MAX_USER_ID = 21_474
        const val USER_OFFSET = 100_000
        const val MAX_ICON_BYTES = 1_048_576
    }
}