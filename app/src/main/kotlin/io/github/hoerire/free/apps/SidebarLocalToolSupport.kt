package io.github.hoerire.free.apps

import android.content.Context
import io.github.hoerire.free.apps.SidebarLocalToolReflection.declaredMethod
import io.github.hoerire.free.apps.SidebarLocalToolReflection.findField
import io.github.hoerire.free.log.ModuleLog
import java.lang.reflect.Modifier
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.os.UserHandle
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.toDrawable
import io.github.hoerire.free.config.KnownPackages
import io.github.hoerire.free.logic.SidebarToolIconRules
import io.github.hoerire.free.logic.SidebarToolUserIds
import io.github.hoerire.free.platform.coloros.SidebarEntryProtocol
import android.content.pm.PackageManager
import io.github.hoerire.free.config.PinnedTarget
import io.github.hoerire.free.logic.SidebarToolLaunchRules
import io.github.hoerire.free.platform.coloros.ToolLaunchDispatcher
import java.lang.reflect.Field
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method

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
