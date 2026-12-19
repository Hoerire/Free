package io.github.hoerire.free.platform.coloros

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.view.View
import io.github.hoerire.free.config.KnownPackages
import io.github.hoerire.free.log.ModuleLog
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.Properties
import org.luckypray.dexkit.DexKitBridge
import org.luckypray.dexkit.result.FieldUsingType
import org.luckypray.dexkit.result.MethodData
import org.luckypray.dexkit.wrap.DexField
import org.luckypray.dexkit.wrap.DexMethod

/** 这里只校验系统包身份与组件权限；能不能用还要看宿主接口与 DexKit 查询结果。 */
internal object ColorOsSidebarTarget {
    const val PACKAGE_NAME = KnownPackages.SIDEBAR
    const val PROCESS_NAME = ColorOsSidebarTargetPolicy.PROCESS_NAME
    const val SERVICE_CLASS = "com.oplus.smartsidebar.panelview.edgepanel.UIService"
    const val BIND_ACTION = "io.github.hoerire.free.action.BIND_ALL_APPS_V1"
    const val REQUIRED_PERMISSION = ColorOsSidebarTargetPolicy.REQUIRED_PERMISSION
    const val PROVIDER_AUTHORITY = "com.coloros.sidebar"
    const val PREPARE_METHOD = "bindServiceForTransferDock"

    /**
     * 侧边栏应用的 uid；不可用时返回 null。
     *
     * 这里只校验"是不是那个应用、有没有那套权限"，**不要求
     * 判据 provider.applicationInfo.uid == service.applicationInfo.uid**。
     * 原因：ColorOS 侧边栏可能同时存在系统预装版（/product/app/SmartSideBar）与
     * 更新版（/data/app/...）两条 Package 记录，getServiceInfo 与 resolveContentProvider
     * 会各自命中不同实例，uid 必然对不上，于是整条链路被判成"不可用"，
     * 表现为重启后侧边栏目录失效。
     *
     * 同包名的 Provider 只能由该包声明，去掉 uid 比较不会放宽到"别的应用能冒充"。
     *
     * 组件准入交给 [ColorOsSidebarTargetPolicy]：ColorOS 15 侧边栏 UIService 是
     * exported=false（17 才是 true），但它是系统包、受 OPPO_COMPONENT_SAFE 权限保护且
     * 固定在 :ui 进程；system_server（uid 1000）显式绑定非导出组件会被框架直接放行，
     * 因此不因 exported=false 拒绝。真正绑定失败仍由 [ColorOsSidebarClient] 重试并回退。
     */
    fun supportedUid(context: Context): Int? {
        val manager = context.packageManager
        return try {
            // 新系统上这个重载对已存在的组件也会抛 NameNotFound，而绑定本身是成功的；
            // 取不到组件信息时按包级信息继续校验，否则 uid 为空会让整条请求被跳过。
            val service = runCatching {
                manager.getServiceInfo(
                    ComponentName(PACKAGE_NAME, SERVICE_CLASS),
                    PackageManager.ComponentInfoFlags.of(0),
                )
            }.getOrNull()
            val app = service?.applicationInfo
                ?: manager.getApplicationInfo(PACKAGE_NAME, PackageManager.ApplicationInfoFlags.of(0))
            val provider =
                manager.resolveContentProvider(
                    PROVIDER_AUTHORITY,
                    PackageManager.ComponentInfoFlags.of(0),
                )
            if (provider != null &&
                (
                    provider.packageName != PACKAGE_NAME ||
                        provider.name != "com.coloros.edgepanel.api.SideBarProvider" ||
                        !provider.enabled ||
                        !provider.exported ||
                        provider.readPermission != "com.coloros.sidebar.permission.data" ||
                        provider.writePermission != "com.coloros.sidebar.permission.data"
                )
            ) {
                ModuleLog.warn("SIDEBAR_PROVIDER_REJECT_" + provider.packageName + "_" + provider.name)
                return null
            }
            val systemFlags = ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP
            val decision =
                ColorOsSidebarTargetPolicy.evaluate(
                    app =
                        ColorOsSidebarTargetPolicy.AppFacts(
                            enabled = app.enabled,
                            systemApp = app.flags and systemFlags != 0,
                            suspended = app.flags and ApplicationInfo.FLAG_SUSPENDED != 0,
                            flags = app.flags,
                        ),
                    service =
                        service?.let {
                            ColorOsSidebarTargetPolicy.ServiceFacts(
                                enabled = it.enabled,
                                exported = it.exported,
                                permission = it.permission,
                                processName = it.processName,
                            )
                        },
                )
            if (!decision.allowed) {
                ModuleLog.warn(decision.warnCode ?: "SIDEBAR_TARGET_REJECTED")
                return null
            }
            decision.infoCode?.let { ModuleLog.info(it) }
            app.uid
        } catch (caught: PackageManager.NameNotFoundException) {
            ModuleLog.warn("SIDEBAR_PACKAGE_MISSING", caught)
            null
        } catch (caught: RuntimeException) {
            ModuleLog.warn("SIDEBAR_TARGET_FAILED", caught)
            null
        }
    }
}

/**
 * ColorOS 侧边栏目标组件的准入策略（纯逻辑，便于 JVM 单测）。
 *
 * [ColorOsSidebarTarget] 负责读取包/组件信息与 Provider 校验，这里只判断系统包身份、
 * 启用状态、组件权限与进程是否满足绑定前提。
 *
 * ColorOS 15（侧边栏 15.5.x）的 UIService 是 exported=false，ColorOS 17 才是
 * exported=true。模块从 system_server（uid 1000）显式绑定组件，Android 的
 * ActivityManager.checkComponentPermission 对 system/root uid 直接放行非导出组件
 * （canAccessUnexportedComponents），所以不要求 UIService 导出。非导出分支仍必须同时
 * 满足系统应用、OPPO_COMPONENT_SAFE 权限和固定的 :ui 进程，不向任意应用放宽。
 */
internal object ColorOsSidebarTargetPolicy {
    const val PROCESS_NAME = KnownPackages.SIDEBAR + ":ui"
    const val REQUIRED_PERMISSION = "oppo.permission.OPPO_COMPONENT_SAFE"

    data class AppFacts(
        val enabled: Boolean,
        val systemApp: Boolean,
        val suspended: Boolean,
        val flags: Int,
    )

    data class ServiceFacts(
        val enabled: Boolean,
        val exported: Boolean,
        val permission: String?,
        val processName: String?,
    )

    data class Decision(
        val allowed: Boolean,
        val warnCode: String? = null,
        val infoCode: String? = null,
    )

    fun evaluate(app: AppFacts, service: ServiceFacts?): Decision {
        if (!app.systemApp) return Decision(false, "SIDEBAR_NOT_SYSTEM_APP_" + app.flags)
        if (!app.enabled) return Decision(false, "SIDEBAR_APP_DISABLED")
        if (service != null && !service.enabled) return Decision(false, "SIDEBAR_SERVICE_DISABLED")
        if (app.suspended) return Decision(false, "SIDEBAR_SUSPENDED")
        if (service != null && (
                service.permission != REQUIRED_PERMISSION ||
                    service.processName != PROCESS_NAME
            )
        ) {
            return Decision(
                false,
                "SIDEBAR_SERVICE_MISMATCH_" + service.permission + "_" + service.processName,
            )
        }
        if (service != null && !service.exported) {
            // 真实组件：系统应用 + 权限受保护 + 固定进程；记录一次放行，避免把
            // exported=false 误读成侧边栏被禁用。
            return Decision(true, infoCode = "SIDEBAR_SERVICE_UNEXPORTED_ALLOWED")
        }
        return Decision(true)
    }
}

/**
 * 侧边栏视觉链路的成员绑定结果。
 *
 * 只保留**已校验过签名**的成员；宿主单例与模糊实例等到真正创建内容时再在主线程取，
 * 避免把任何系统实例长期挂在模块侧。
 */
internal data class ColorOsSidebarVisualTarget(
    val resource: Field,
    val landscape: Method,
    val portrait: Method,
    val hover: Method,
    val panelGap: Method,
    val shadow: Shadow?,
    val unit: Field,
    val blur: Blur?,
) {
    data class Shadow(val setup: Method, val update: Method)
    data class Blur(
        val attach: Attach,
        val update: Method,
        val close: Method,
    ) {
        /** attach 的调用描述：静态桥把管理器实例当首参传，实例方法则作为 receiver。 */
        data class Attach(
            val method: Method,
            val static: Boolean,
            val arguments: List<Argument>,
        )
        sealed class Argument {
            object Manager : Argument()
            object View : Argument()
            data class Constant(val value: Any?) : Argument()
        }
    }

    companion object {
        private const val CANCELLED = "SIDEBAR_DEX_CANCELLED"

        fun resolve(
            loader: ClassLoader,
            apk: File,
            cache: File,
            report: (String, Throwable?) -> Unit,
        ): ColorOsSidebarVisualTarget {
            val identity = DexApkIdentity.compute(apk, SidebarDexQuery.RULE_VERSION)
            ensureActive()
            // Java 反射失败时描述符仍可能落到 DexKit 的 native 回退上，顺序不能反。
            DexKitNative.ensureLoaded()
            val cacheHit = readCache(cache, identity, report)
            if (cacheHit != null) {
                val bound = bindQuietly(loader, cacheHit, report)
                if (bound != null) {
                    report("SIDEBAR_DEX_CACHE_HIT", null)
                    return bound
                }
            }
            // 只有缓存不可用时才打开 bridge；use 负责释放，桌面进程的同名 apk.path 不是同一实例。
            @SuppressLint("DuplicateCreateDexKit")
            val symbols = DexKitBridge.create(apk.path).use { bridge ->
                bridge.setThreadNum(1)
                SidebarDexQuery.find(bridge, report)
            }
            ensureActive()
            val target = bind(loader, symbols)
            ensureActive()
            writeCache(cache, identity, symbols, report)
            report("SIDEBAR_DEX_RESOLVED", null)
            return target
        }

        private fun readCache(cache: File, identity: String, report: (String, Throwable?) -> Unit): Map<String, String>? =
            try {
                SidebarSymbolCache.read(cache, identity)
            } catch (failure: IOException) {
                report("SIDEBAR_DEX_CACHE_READ_FAILED", failure)
                null
            }

        private fun writeCache(
            cache: File,
            identity: String,
            symbols: Map<String, String>,
            report: (String, Throwable?) -> Unit,
        ) {
            try {
                SidebarSymbolCache.write(cache, identity, symbols)
            } catch (failure: IOException) {
                report("SIDEBAR_DEX_CACHE_WRITE_FAILED", failure)
            }
        }

        /** 缓存命中的绑定失败只记一笔，随后照常走一次完整解析。 */
        private fun bindQuietly(loader: ClassLoader, symbols: Map<String, String>, report: (String, Throwable?) -> Unit): ColorOsSidebarVisualTarget? =
            try {
                bind(loader, symbols)
            } catch (failure: ReflectiveOperationException) {
                report("SIDEBAR_DEX_CACHE_REJECTED", failure)
                null
            } catch (failure: IllegalArgumentException) {
                report("SIDEBAR_DEX_CACHE_REJECTED", failure)
                null
            }

        private fun bind(loader: ClassLoader, symbols: Map<String, String>): ColorOsSidebarVisualTarget {
            val resource = staticField(loader, symbols.getValue("resource"))
            // 方向/悬停谓词可能是实例方法或静态方法；反射调用时静态方法会忽略 receiver。
            val landscape = member(loader, symbols.getValue("landscape"), static = null, java.lang.Boolean.TYPE)
            val portrait = member(loader, symbols.getValue("portrait"), static = null, java.lang.Boolean.TYPE)
            val hover = member(loader, symbols.getValue("hover"), static = null, java.lang.Boolean.TYPE, java.lang.Boolean.TYPE)
            require(landscape.declaringClass == resource.type && portrait.declaringClass == resource.type && hover.declaringClass == resource.type) {
                "SIDEBAR_DEX_VISUAL_CLASS_MISMATCH"
            }
            val panelGap = member(loader, symbols.getValue("panelGap"), static = true, java.lang.Integer.TYPE)

            val shadow = shadowOf(loader, symbols)
            val unit = staticField(loader, symbols.getValue("unit"))
            require(unit.type == unit.declaringClass) { "SIDEBAR_DEX_UNIT_CLASS_MISMATCH" }

            val blurKind = symbols.getValue("blurKind")
            if (blurKind == "unavailable") {
                return ColorOsSidebarVisualTarget(resource, landscape, portrait, hover, panelGap, shadow, unit, null)
            }
            return ColorOsSidebarVisualTarget(
                resource,
                landscape,
                portrait,
                hover,
                panelGap,
                shadow,
                unit,
                blurOf(loader, symbols, blurKind),
            )
        }

        private fun shadowOf(loader: ClassLoader, symbols: Map<String, String>): Shadow? =
            when (symbols.getValue("shadowKind")) {
                "available" -> {
                    val setup = member(loader, symbols.getValue("shadowSetup"), static = true, Void.TYPE, View::class.java)
                    val update = member(
                        loader, symbols.getValue("shadowUpdate"), static = true, Void.TYPE, View::class.java, java.lang.Float.TYPE,
                    )
                    require(setup.declaringClass == update.declaringClass) { "SIDEBAR_DEX_SHADOW_CLASS_MISMATCH" }
                    Shadow(setup, update)
                }
                "unavailable" -> null
                else -> throw IllegalArgumentException("SIDEBAR_DEX_SHADOW_KIND_INVALID")
            }

        private fun blurOf(loader: ClassLoader, symbols: Map<String, String>, kind: String): Blur {
            if (kind != "platform" && kind != "platform-default") {
                throw IllegalArgumentException("SIDEBAR_DEX_BLUR_KIND_INVALID")
            }
            val attach = attachOf(loader, symbols.getValue("blurAttach"), kind)
            val owner = attach.method.declaringClass
            val update = member(loader, symbols.getValue("blurUpdate"), static = false, Void.TYPE, java.lang.Float.TYPE)
            val close = member(loader, symbols.getValue("blurClose"), static = false, Void.TYPE)
            require(update.declaringClass == owner && close.declaringClass == owner) {
                "SIDEBAR_DEX_BLUR_CLASS_MISMATCH"
            }
            owner.getDeclaredConstructor()
            return Blur(attach, update, close)
        }

        private fun attachOf(loader: ClassLoader, descriptor: String, kind: String): Blur.Attach {
            val method = DexMethod(descriptor).getMethodInstance(loader).apply { isAccessible = true }
            require(method.returnType == java.lang.Boolean.TYPE) { "SIDEBAR_DEX_BLUR_ATTACH_RETURN_MISMATCH" }
            val owner = method.declaringClass
            val parameters = method.parameterTypes
            val isStatic = Modifier.isStatic(method.modifiers)
            if (kind == "platform") {
                require(!isStatic) { "SIDEBAR_DEX_BLUR_ATTACH_STATIC_MISMATCH" }
                val shape3 =
                    parameters.contentEquals(
                        arrayOf<Class<*>>(View::class.java, java.lang.Boolean.TYPE, java.lang.Boolean.TYPE),
                    )
                val shape4 =
                    parameters.contentEquals(
                        arrayOf<Class<*>>(View::class.java, java.lang.Boolean.TYPE, java.lang.Boolean.TYPE, java.lang.Integer.TYPE),
                    )
                require(shape3 || shape4) { "SIDEBAR_DEX_BLUR_ATTACH_SHAPE_MISMATCH" }
                val arguments =
                    if (shape4) {
                        listOf(Blur.Argument.View, Blur.Argument.Constant(true), Blur.Argument.Constant(true), Blur.Argument.Constant(0))
                    } else {
                        listOf(Blur.Argument.View, Blur.Argument.Constant(true), Blur.Argument.Constant(true))
                    }
                return Blur.Attach(method, static = false, arguments = arguments)
            }
            require(kind == "platform-default" && isStatic) { "SIDEBAR_DEX_BLUR_BRIDGE_MISMATCH" }
            val oldDefaultsBridge =
                parameters.contentEquals(
                    arrayOf<Class<*>>(
                        owner, View::class.java, java.lang.Boolean.TYPE, java.lang.Boolean.TYPE,
                        java.lang.Integer.TYPE, java.lang.Integer.TYPE, Any::class.java,
                    ),
                )
            val staticBridge =
                parameters.contentEquals(
                    arrayOf<Class<*>>(
                        owner, View::class.java, java.lang.Boolean.TYPE, java.lang.Integer.TYPE, java.lang.Integer.TYPE,
                    ),
                )
            return when {
                oldDefaultsBridge -> {
                    require(method.isSynthetic) { "SIDEBAR_DEX_BLUR_BRIDGE_MISSING" }
                    // Kotlin 默认参数桥（mask 保留默认背景色）：mask 8，其余布尔显式传 true。
                    Blur.Attach(
                        method,
                        static = true,
                        arguments = listOf(
                            Blur.Argument.Manager, Blur.Argument.View,
                            Blur.Argument.Constant(true), Blur.Argument.Constant(true),
                            Blur.Argument.Constant(0), Blur.Argument.Constant(8), Blur.Argument.Constant(null),
                        ),
                    )
                }
                staticBridge -> {
                    // 新版静态桥 (owner,View,Z,color,mask)：mask 4 让第二布尔默认 true，color=0。
                    Blur.Attach(
                        method,
                        static = true,
                        arguments = listOf(
                            Blur.Argument.Manager, Blur.Argument.View,
                            Blur.Argument.Constant(true), Blur.Argument.Constant(0), Blur.Argument.Constant(4),
                        ),
                    )
                }
                else -> throw IllegalArgumentException("SIDEBAR_DEX_BLUR_BRIDGE_MISMATCH")
            }
        }

        private fun staticField(loader: ClassLoader, descriptor: String): Field =
            DexField(descriptor).getFieldInstance(loader).apply {
                require(Modifier.isStatic(modifiers)) { "SIDEBAR_DEX_FIELD_NOT_STATIC" }
                isAccessible = true
            }

        private fun member(
            loader: ClassLoader,
            descriptor: String,
            static: Boolean?,
            result: Class<*>,
            vararg parameters: Class<*>,
        ): Method =
            DexMethod(descriptor).getMethodInstance(loader).apply {
                if (static != null) require(Modifier.isStatic(modifiers) == static) { "SIDEBAR_DEX_METHOD_STATIC_MISMATCH" }
                require(returnType == result) { "SIDEBAR_DEX_METHOD_RETURN_MISMATCH" }
                require(parameterTypes.contentEquals(parameters)) { "SIDEBAR_DEX_METHOD_PARAMETER_MISMATCH" }
                isAccessible = true
            }

        private fun ensureActive() {
            if (Thread.currentThread().isInterrupted) throw InterruptedIOException(CANCELLED)
        }
    }
}

/**
 * 侧边栏符号定位。
 *
 * 宿主类名随版本漂移，唯一可靠的锚点是结构：面板间距读取方法读三个 panel_gap_* 资源字段，
 * 它调用的两个方向谓词共享同一组无参布尔子调用且首分支极性相反，谓词所属类又读着一个
 * 静态资源字段；阴影按 (View,float) 静态更新方法 + 同类 setup 配对定位；模糊按
 * "applyTo: blur not supported" 标记定位类，再按行为找 update/close。这里只按结构判定，
 * 不按 SDK 版本或混淆名挑类。任何一步不唯一就抛出带错误码的异常，由上层决定是否
 * 退回缓存或降级为「无阴影 / 无模糊」。
 *
 * 产出的键与描述符格式是持久化契约，见 [SidebarSymbolCache]。
 */
internal object SidebarDexQuery {
    const val RULE_VERSION = "sidebar-v3-dexkit-2.3.0"

    /** 类路径在 4 个目标 APK 保留；方法本身按三个资源字段读取的结构形状定位。 */
    private const val SIZE_HELPER = "com.oplus.smartsidebar.panelview.edgepanel.utils.MainPanelSizeHelper"

    private const val VIEW = "android.view.View"
    private const val BOOLEAN = "boolean"
    private const val FLOAT = "float"
    private const val INT = "int"
    private const val VOID = "void"
    private const val JAVA_STRING = "java.lang.String"
    private const val SET_ELEVATION = "Landroid/view/View;->setElevation(F)V"
    private const val HOVER_MARK = "isHoverMode : is fold state,not the hover move"
    private const val BLUR_APPLY_MARK = "applyTo: blur not supported"
    private const val CANCELLED = "SIDEBAR_DEX_CANCELLED"

    private const val KIND_KEY_SHADOW = "shadowKind"
    private const val KIND_KEY_BLUR = "blurKind"
    private const val KIND_AVAILABLE = "available"
    private const val KIND_UNAVAILABLE = "unavailable"
    private const val KIND_PLATFORM = "platform"
    private const val KIND_PLATFORM_DEFAULTS = "platform-default"
    private const val SYNTHETIC_FLAG = 0x1000

    /** 面板间距方法直接读取的三个资源字段。 */
    private val GAP_RESOURCE_FIELDS =
        setOf("panel_gap_horizontal", "panel_gap_small_screen", "panel_gap_middle_screen")

    /** 旧式平台模糊实例 attach 的两种形态：是否带 int（默认背景色）。 */
    private val PLATFORM_ATTACH_SIGNATURES =
        listOf(
            listOf(VIEW, BOOLEAN, BOOLEAN),
            listOf(VIEW, BOOLEAN, BOOLEAN, INT),
        )

    @JvmOverloads
    fun find(bridge: DexKitBridge, report: (String, Throwable?) -> Unit = { _, _ -> }): Map<String, String> {
        val symbols = LinkedHashMap<String, String>()
        val orientation = resolveOrientation(bridge)
        symbols["resource"] = orientation.resource
        symbols["landscape"] = orientation.landscape
        symbols["portrait"] = orientation.portrait
        symbols["hover"] = orientation.hover
        symbols["panelGap"] = orientation.panelGap
        ensureActive()
        symbols.putAll(
            collectOrDegrade(
                reportCode = "SIDEBAR_DEX_SHADOW_UNAVAILABLE",
                kindKey = KIND_KEY_SHADOW,
                report = report,
                resolve = { findShadow(bridge) },
            ),
        )
        symbols.putAll(findUnitInstance(bridge))
        ensureActive()
        symbols.putAll(
            collectOrDegrade(
                reportCode = "SIDEBAR_DEX_BLUR_UNAVAILABLE",
                kindKey = KIND_KEY_BLUR,
                report = report,
                resolve = { findBlur(bridge) },
            ),
        )
        ensureActive()
        return symbols
    }

    /** 方向谓词与资源字段同源：三者必须确认来自同一个类，否则跨类组合出的描述符不可用。 */
    private fun resolveOrientation(bridge: DexKitBridge): Orientation {
        val gap = panelGapReader(bridge)
        val predicates = gap.invokes
            .filter { invoked -> invoked.paramCount == 0 && invoked.returnTypeName == BOOLEAN }
            .distinctBy { invoked -> invoked.descriptor }
        require(predicates.size == 2) { "SIDEBAR_DEX_ORIENTATION_NOT_UNIQUE" }
        val landscape = orientationPredicate(predicates, "if-nez", "SIDEBAR_DEX_LANDSCAPE_NOT_UNIQUE")
        val portrait = orientationPredicate(predicates, "if-eqz", "SIDEBAR_DEX_PORTRAIT_NOT_UNIQUE")
        require(landscape.className == portrait.className) { "SIDEBAR_DEX_ORIENTATION_OWNER_MISMATCH" }
        requireTwinCallees(landscape, portrait)
        val owner = checkNotNull(landscape.declaredClass)
        val hover = owner.methods.findMethod {
            matcher {
                paramTypes(BOOLEAN)
                returnType = BOOLEAN
                usingEqStrings(HOVER_MARK, "ResourceUtil")
            }
        }.singleOrNull() ?: throw NoSuchMethodException("SIDEBAR_DEX_HOVER_NOT_UNIQUE")
        val resource = gap.usingFields
            .filter { reading -> reading.usingType == FieldUsingType.Read }
            .map { reading -> reading.field }
            .distinctBy { reading -> reading.descriptor }
            .singleOrNull { field -> field.typeName == owner.name && Modifier.isStatic(field.modifiers) }
            ?: throw NoSuchFieldException("SIDEBAR_DEX_RESOURCE_OWNER_NOT_UNIQUE")
        return Orientation(
            resource = resource.descriptor,
            landscape = landscape.descriptor,
            portrait = portrait.descriptor,
            hover = hover.descriptor,
            panelGap = gap.descriptor,
        )
    }

    /** 面板间距读取：静态无参返回 int，且方法体读取三个 panel_gap_* 资源字段；不按方法名挑。 */
    private fun panelGapReader(bridge: DexKitBridge): MethodData {
        val helper = bridge.getClassData(SIZE_HELPER)
            ?: throw NoSuchMethodException("SIDEBAR_DEX_GAP_CLASS_MISSING")
        val candidates = helper.methods.filter { method ->
            Modifier.isStatic(method.modifiers) &&
                method.paramCount == 0 &&
                method.returnTypeName == INT &&
                GAP_RESOURCE_FIELDS.all { name ->
                    method.usingFields.any { reading ->
                        reading.usingType == FieldUsingType.Read && fieldName(reading.field.descriptor) == name
                    }
                }
        }
        return candidates.singleOrNull()
            ?: throw NoSuchMethodException("SIDEBAR_DEX_GAP_NOT_UNIQUE: candidates=" + candidates.size)
    }

    private fun fieldName(descriptor: String): String =
        descriptor.substringAfter("->").substringBefore(":")

    /**
     * 方向谓词：全部子调用都是无参布尔方法，条件分支只出现 if-nez/if-nez；
     * 仅首个条件分支区分横竖屏（横屏 if-nez 继续，竖屏首个 if-eqz 跳转）。
     * 不依赖 invoke-virtual/invoke-static 或中间的字段读取指令。
     */
    private fun orientationPredicate(predicates: List<MethodData>, branch: String, errorCode: String): MethodData =
        predicates.singleOrNull { predicate ->
            val branches = predicate.opNames.filter { opcode -> opcode.startsWith("if-") }
            val calls = predicate.invokes
            calls.isNotEmpty() &&
                calls.size >= 2 &&
                calls.all { invoked -> invoked.paramCount == 0 && invoked.returnTypeName == BOOLEAN } &&
                branches.isNotEmpty() &&
                branches.first() == branch &&
                branches.all { opcode -> opcode == "if-nez" || opcode == "if-eqz" } &&
                branches.drop(1).all { opcode -> opcode == "if-nez" }
        } ?: throw NoSuchMethodException(errorCode)

    /** 两个方向谓词必须调用同一组无参布尔依赖。 */
    private fun requireTwinCallees(landscape: MethodData, portrait: MethodData) {
        val callees = landscape.invokes.map { invoked -> invoked.descriptor }.toSet()
        require(callees.size >= 2 && callees == portrait.invokes.map { invoked -> invoked.descriptor }.toSet()) {
            "SIDEBAR_DEX_ORIENTATION_DEPENDENCIES_MISMATCH"
        }
    }

    /**
     * Unit 单例：不假设类在 kotlin 包（部分宿主把 Unit 随 R8/OEM 一起搬到别的包），
     * 只按结构定位——无参实例 toString():String 引用固定串 "kotlin.Unit"，
     * 且所属类恰有一个同类型的静态字段。字段与类名都不写死。
     */
    private fun findUnitInstance(bridge: DexKitBridge): Map<String, String> {
        ensureActive()
        val methods = bridge.findMethod {
            matcher {
                name = "toString"
                paramTypes()
                returnType = JAVA_STRING
                usingEqStrings("kotlin.Unit")
            }
        }.filter { method ->
            !Modifier.isStatic(method.modifiers) &&
                method.paramCount == 0 &&
                method.returnTypeName == JAVA_STRING
        }
        ensureActive()
        val classes = methods.mapNotNull { method -> method.declaredClass }.distinctBy { holder -> holder.name }
        if (classes.isEmpty()) throw NoSuchMethodException("SIDEBAR_DEX_UNIT_MISSING")
        val instances = classes.mapNotNull { holder ->
            val instance = holder.fields
                .filter { field -> Modifier.isStatic(field.modifiers) && field.typeName == holder.name }
                .singleOrNull() ?: return@mapNotNull null
            instance.descriptor
        }
        if (instances.isEmpty()) throw NoSuchFieldException("SIDEBAR_DEX_UNIT_INSTANCE_MISSING")
        val instance = instances.singleOrNull()
            ?: throw NoSuchMethodException("SIDEBAR_DEX_UNIT_NOT_UNIQUE: candidates=" + instances.size)
        return mapOf("unit" to instance)
    }

    private fun collectOrDegrade(
        reportCode: String,
        kindKey: String,
        report: (String, Throwable?) -> Unit,
        resolve: () -> Map<String, String>,
    ): Map<String, String> =
        try {
            resolve()
        } catch (failure: ReflectiveOperationException) {
            report(reportCode, failure)
            mapOf(kindKey to KIND_UNAVAILABLE)
        } catch (failure: IllegalArgumentException) {
            report(reportCode, failure)
            mapOf(kindKey to KIND_UNAVAILABLE)
        }

    /**
     * 阴影：全局找静态 (View,float) 且触碰 elevation（直接或同类一层委托）的更新方法；
     * 它所在类还必须有一个静态 (View) 的 setup，setup 体内调用同类静态方法；
     * 唯一配对才接受。
     */
    private fun findShadow(bridge: DexKitBridge): Map<String, String> {
        val updates = bridge.findMethod {
            matcher {
                paramTypes(VIEW, FLOAT)
                returnType = VOID
            }
        }.filter { call ->
            Modifier.isStatic(call.modifiers) &&
                call.returnTypeName == VOID &&
                call.paramTypeNames == listOf(VIEW, FLOAT) &&
                call.touchesElevation()
        }
        val pairs = ArrayList<Pair<MethodData, MethodData>>()
        for (update in updates) {
            val holder = update.declaredClass ?: continue
            for (candidate in holder.methods) {
                if (!Modifier.isStatic(candidate.modifiers)) continue
                if (candidate.paramTypeNames != listOf(VIEW) || candidate.returnTypeName != VOID) continue
                if (candidate.invokes.none { invoked -> invoked.className == update.className }) continue
                pairs.add(update to candidate)
            }
        }
        val pair = pairs.singleOrNull()
            ?: throw NoSuchMethodException("SIDEBAR_DEX_SHADOW_NOT_UNIQUE: candidates=" + pairs.size)
        return mapOf(
            "shadowKind" to KIND_AVAILABLE,
            "shadowSetup" to pair.second.descriptor,
            "shadowUpdate" to pair.first.descriptor,
        )
    }

    /**
     * 阴影更新有两条路径：自己调 setElevation，或把参数打包成同类里的三参方法再转发。
     * 只沿这一层实际调用检查，避免把无关的 View 工具方法吸进来。
     */
    private fun MethodData.touchesElevation(): Boolean =
        invokes.any { invoked -> invoked.descriptor == SET_ELEVATION } ||
            invokes.any { delegate -> delegate.isElevationRelayOf(this) }

    private fun MethodData.isElevationRelayOf(owner: MethodData): Boolean =
        className == owner.className &&
            Modifier.isStatic(modifiers) &&
            returnTypeName == VOID &&
            paramCount == 3 &&
            paramTypeNames[0] == VIEW &&
            paramTypeNames[1].startsWith(owner.className + "$") &&
            paramTypeNames.last() == FLOAT &&
            invokes.any { relayed -> relayed.descriptor == SET_ELEVATION }

    /**
     * 模糊：含 "applyTo: blur not supported" 日志标记的类即平台模糊助手；
     * attach 支持旧实例 r(View,Z,Z[,I])（有 Kotlin synthetic 默认桥时优先用桥）
     * 和新版静态 e(owner,View,Z,I,I)，update/close 按行为（invalidate / release 串）定位。
     */
    private fun findBlur(bridge: DexKitBridge): Map<String, String> {
        val attach = bridge.findMethod {
            matcher {
                returnType = BOOLEAN
                usingEqStrings(BLUR_APPLY_MARK)
            }
        }.filter { candidate -> isPlatformAttach(candidate) }.unique("BLUR_ATTACH")
        val owner = attach.declaredClass
            ?: throw NoSuchMethodException("SIDEBAR_DEX_BLUR_OWNER_MISSING")
        val update = owner.methods.findMethod {
            matcher {
                paramTypes(FLOAT)
                returnType = VOID
                addInvoke("Landroid/view/View;->invalidate()V")
            }
        }.unique("BLUR_UPDATE")
        val close = owner.methods.findMethod {
            matcher {
                paramTypes()
                returnType = VOID
                usingEqStrings("SidebarPlatformBlur", "release")
            }
        }.unique("BLUR_CLOSE")
        require(!Modifier.isStatic(update.modifiers) && !Modifier.isStatic(close.modifiers)) {
            "SIDEBAR_DEX_BLUR_UPDATE_INSTANCE_MISMATCH"
        }
        val staticAttach = Modifier.isStatic(attach.modifiers)
        val withDefaults =
            if (!staticAttach && attach.paramCount == 4) {
                owner.methods
                    .filter { candidate -> isDefaultsBridge(candidate, owner.name, attach) }
                    .unique("BLUR_ATTACH_DEFAULTS")
            } else {
                null
            }
        val bridgeAttach = staticAttach || withDefaults != null
        val attachDescriptor =
            when {
                staticAttach -> attach.descriptor
                withDefaults != null -> withDefaults.descriptor
                else -> attach.descriptor
            }
        return mapOf(
            "blurKind" to if (bridgeAttach) KIND_PLATFORM_DEFAULTS else KIND_PLATFORM,
            "blurAttach" to attachDescriptor,
            "blurUpdate" to update.descriptor,
            "blurClose" to close.descriptor,
        )
    }

    /** Kotlin 默认参数桥：静态、synthetic、最后一项 Any?（mask 保留默认背景色）。 */
    private fun isDefaultsBridge(candidate: MethodData, ownerName: String, attach: MethodData): Boolean =
        Modifier.isStatic(candidate.modifiers) &&
            (candidate.modifiers and SYNTHETIC_FLAG) != 0 &&
            candidate.returnTypeName == BOOLEAN &&
            candidate.paramTypeNames == listOf(ownerName, VIEW, BOOLEAN, BOOLEAN, INT, INT, "java.lang.Object") &&
            candidate.invokes.any { invoked -> invoked.descriptor == attach.descriptor }

    /** 实例 attach 只接受已核对的 View+布尔(+背景色) 形态；新版静态桥接受 owner+View+Z+I+I。 */
    private fun isPlatformAttach(method: MethodData): Boolean {
        if (method.returnTypeName != BOOLEAN || BLUR_APPLY_MARK !in method.usingStrings) return false
        val ownerName = method.className
        return if (Modifier.isStatic(method.modifiers)) {
            method.paramTypeNames == listOf(ownerName, VIEW, BOOLEAN, INT, INT) ||
                method.paramTypeNames == listOf(ownerName, VIEW, BOOLEAN, BOOLEAN, INT, INT, "java.lang.Object")
        } else {
            method.paramTypeNames in PLATFORM_ATTACH_SIGNATURES
        }
    }

    private fun ensureActive() {
        if (Thread.currentThread().isInterrupted) throw InterruptedIOException(CANCELLED)
    }

    /** 已校准过的四个描述符；顺序与写入缓存的顺序一致。 */
    private class Orientation(
        val resource: String,
        val landscape: String,
        val portrait: String,
        val hover: String,
        val panelGap: String,
    )

    private fun List<MethodData>.unique(code: String): MethodData =
        singleOrNull() ?: throw NoSuchMethodException("SIDEBAR_DEX_${code}_NOT_UNIQUE: candidates=$size")
}

/**
 * 侧边栏符号表缓存。
 *
 * 缓存里存的是 DexKit 成员描述符；读回来之前必须逐项校验，否则格式错误会在
 * DexKit 解析阶段变成 Error。键集合也按 kind 精确匹配：多一个少一个都当损坏。
 */
internal object SidebarSymbolCache {
    private const val MAX_BYTES = 16_384L
    private const val IDENTITY_KEY = "identity"
    private const val SHADOW_KIND = "shadowKind"
    private const val BLUR_KIND = "blurKind"

    private val alwaysKeys =
        setOf("resource", "landscape", "portrait", "hover", "panelGap", "unit", SHADOW_KIND, BLUR_KIND)

    /** kind → 该 kind 额外要求的键；表里没有的 kind 一律视为损坏。 */
    private val shadowVariants =
        mapOf(
            "available" to setOf("shadowSetup", "shadowUpdate"),
            "unavailable" to emptySet(),
        )
    private val blurVariants =
        mapOf(
            "platform" to setOf("blurAttach", "blurUpdate", "blurClose"),
            "platform-default" to setOf("blurAttach", "blurUpdate", "blurClose"),
            "unavailable" to emptySet(),
        )

    /** 只有这两个键指向字段，其余都是方法。 */
    private val fieldKeys = setOf("resource", "unit")

    private const val OBJECT_TYPE = "L[A-Za-z0-9_/$]+;"
    private const val TYPE = "\\[*(?:[ZBCSIJFD]|$OBJECT_TYPE)"
    private val fieldFormat = Regex("$OBJECT_TYPE->[A-Za-z0-9_$]+:$TYPE")
    private val methodFormat = Regex("$OBJECT_TYPE->[A-Za-z0-9_$]+\\((?:$TYPE)*\\)(?:V|$TYPE)")

    fun read(file: File, identity: String): Map<String, String>? {
        if (!file.isFile || file.length() > MAX_BYTES) return null
        val properties = Properties()
        try {
            file.inputStream().use(properties::load)
        } catch (_: IllegalArgumentException) {
            return null
        }
        if (properties.remove(IDENTITY_KEY) != identity) return null
        val symbols = properties.stringPropertyNames().associateWith(properties::getProperty)
        val expected = requiredKeys(symbols) ?: return null
        if (symbols.keys != expected) return null
        val valid = symbols.all { (key, value) -> isKindKey(key) || matchesFormat(key, value) }
        return if (valid) symbols else null
    }

    fun write(file: File, identity: String, symbols: Map<String, String>) {
        val directory = checkNotNull(file.parentFile)
        if (!directory.isDirectory && !directory.mkdirs()) {
            throw IOException("SIDEBAR_CACHE_DIRECTORY_FAILED")
        }
        val temporary = File.createTempFile("sidebar-", ".tmp", directory)
        try {
            val properties = Properties()
            properties.putAll(symbols)
            properties.setProperty(IDENTITY_KEY, identity)
            temporary.outputStream().use { properties.store(it, null) }
            if (!temporary.renameTo(file)) throw IOException("SIDEBAR_CACHE_RENAME_FAILED")
        } finally {
            if (temporary.exists() && !temporary.delete()) {
                throw IOException("SIDEBAR_CACHE_CLEANUP_FAILED")
            }
        }
    }

    private fun requiredKeys(symbols: Map<String, String>): Set<String>? {
        val shadow = shadowVariants[symbols[SHADOW_KIND]] ?: return null
        val blur = blurVariants[symbols[BLUR_KIND]] ?: return null
        return alwaysKeys + shadow + blur
    }

    private fun isKindKey(key: String): Boolean = key == SHADOW_KIND || key == BLUR_KIND

    private fun matchesFormat(key: String, value: String): Boolean =
        (if (key in fieldKeys) fieldFormat else methodFormat).matches(value)
}
