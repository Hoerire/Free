// ColorOS 桌面与 DEX 查询支撑：输入目标、符号/Dex 查询缓存、桌面重启与图标渲染。
package io.github.hoerire.free.platform.coloros.launcher

import android.annotation.SuppressLint
import android.content.Context
import android.view.InputEvent
import java.io.File
import java.io.IOException
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.io.InterruptedIOException
import io.github.hoerire.free.dex.DexBridge
import io.github.hoerire.free.dex.FieldUsingType
import android.app.ActivityManager
import android.content.Intent
import android.content.pm.PackageManager
import io.github.hoerire.free.logic.settings.ScopeRestartPolicy
import java.security.MessageDigest
import android.content.res.Resources
import android.graphics.Path
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.util.Log
import java.lang.reflect.InvocationTargetException
import kotlin.math.roundToInt

internal data class ColorOsLauncherInputTarget(
    val inputMethod: Method,
    val monitorField: Field,
    val pilferMethod: Method,
) {
    companion object {
        /**
         * 解析桌面输入入口。
         *
         * 只在桌面后台初始化阶段调用：缓存命中时完全不碰 native 库，缓存被否定后只重新查询一次。
         */
        fun resolve(
            loader: ClassLoader,
            apk: File,
            cache: File,
            report: (String, Throwable?) -> Unit,
        ): ColorOsLauncherInputTarget {
            val identity = LauncherSymbolCache.identity(apk)
            val cached = fromCache(loader, cache, identity, report)
            if (cached != null) return cached
            val symbols = querySymbols(apk)
            // 先绑定再落盘：绑定失败时不让一份不可用的符号留在缓存里。
            val target = bind(loader, symbols)
            persist(cache, identity, symbols, report)
            report("LAUNCHER_DEX_RESOLVED", null)
            return target
        }

        /** 缓存命中要用得上才算数：签名校验不过只报一行，接着走 DEX 查询。 */
        private fun fromCache(
            loader: ClassLoader,
            cache: File,
            identity: String,
            report: (String, Throwable?) -> Unit,
        ): ColorOsLauncherInputTarget? {
            val read = try {
                LauncherSymbolCache.read(cache, identity)
            } catch (failure: IOException) {
                report("LAUNCHER_DEX_CACHE_READ_FAILED", failure)
                null
            }
            val symbols = read ?: return null
            return try {
                bind(loader, symbols).also { report("LAUNCHER_DEX_CACHE_HIT", null) }
            } catch (failure: ReflectiveOperationException) {
                report("LAUNCHER_DEX_CACHE_REJECTED", failure)
                null
            } catch (failure: IllegalArgumentException) {
                report("LAUNCHER_DEX_CACHE_REJECTED", failure)
                null
            }
        }

        private fun querySymbols(apk: File): LauncherDexQuery.Symbols =
            DexBridge.create(apk.path).use { bridge ->
                bridge.setThreadNum(1)
                LauncherDexQuery.find(bridge)
            }

        private fun persist(
            cache: File,
            identity: String,
            symbols: LauncherDexQuery.Symbols,
            report: (String, Throwable?) -> Unit,
        ) {
            try {
                LauncherSymbolCache.write(cache, identity, symbols)
            } catch (failure: IOException) {
                report("LAUNCHER_DEX_CACHE_WRITE_FAILED", failure)
            }
        }

        // InputMonitor 是桌面持有的隐藏类型，字段与方法只能按签名验证；不通过就交给安装层回退。
        @SuppressLint("PrivateApi")
        private fun bind(loader: ClassLoader, symbols: LauncherDexQuery.Symbols): ColorOsLauncherInputTarget {
            val owner = loader.loadClass(symbols.className)
            require(Context::class.java.isAssignableFrom(owner)) { "launcher input owner is not a Context" }
            val dispatch = owner.getDeclaredMethod(symbols.inputMethod, InputEvent::class.java)
            require(dispatch.dispatchesVoidOnInstance()) { "input method signature mismatch" }
            val holder = owner.getDeclaredField(symbols.monitorField)
            require(!Modifier.isStatic(holder.modifiers)) { "monitor field must be an instance field" }
            require(holder.type.name == symbols.wrapperClass) { "monitor field type mismatch" }
            val monitors = holder.type.declaredFields.count {
                it.type.name == LauncherDexQuery.INPUT_MONITOR_CLASS && !Modifier.isStatic(it.modifiers)
            }
            require(monitors == 1) { "monitor holder must carry exactly one InputMonitor" }
            val pilfer = holder.type.getDeclaredMethod(symbols.pilferMethod)
            require(pilfer.dispatchesVoidOnInstance()) { "pilfer method signature mismatch" }
            dispatch.apply { isAccessible = true }
            holder.apply { isAccessible = true }
            pilfer.apply { isAccessible = true }
            return ColorOsLauncherInputTarget(dispatch, holder, pilfer)
        }

        private fun Method.dispatchesVoidOnInstance(): Boolean =
            returnType == Void.TYPE && !Modifier.isStatic(modifiers)
    }
}

/** 桌面输入适配的字节码证据；查询结果不持有查询桥或宿主对象。 */
internal object LauncherDexQuery {
    const val SERVICE_CLASS = "com.android.quickstep.OplusBaseTouchInteractionService"
    const val INPUT_MONITOR_CLASS = "android.view.InputMonitor"
    const val RULE_VERSION = "launcher-input-v2-dexquery-1"

    data class Symbols(
        val className: String = SERVICE_CLASS,
        val inputMethod: String,
        val monitorField: String,
        val wrapperClass: String,
        val pilferMethod: String,
    )

    fun find(bridge: DexBridge): Symbols {
        // 先按上游的固定类名找；找不到再按行为特征反查（ColorOS 17 的 OplusLauncher 被 R8 混淆，
        // 当前 ROM 上对应类是 Lq97;，类内仍保留 OplusBaseTouchInteractionService#onOverviewToggle 这样的日志字符串）。
        var serviceName = SERVICE_CLASS
        val service = bridge.getClassData(SERVICE_CLASS) ?: run {
            val probe = bridge.findMethod {
                matcher {
                    paramTypes("android.view.InputEvent")
                    returnType = "void"
                    usingEqStrings("Unknown event ", "onInputEvent(), mDeviceState user is not unlocked")
                }
            }.singleOrNull() ?: throw NoSuchMethodException("LAUNCHER_DEX_SERVICE_MISSING")
            (probe.declaredClass ?: throw NoSuchMethodException("LAUNCHER_DEX_SERVICE_MISSING")).also { serviceName = it.name }
        }
        val input = service.methods.findMethod {
            matcher {
                paramTypes("android.view.InputEvent")
                returnType = "void"
                usingEqStrings("Unknown event ", "onInputEvent(), mDeviceState user is not unlocked")
                addInvoke("Landroid/view/MotionEvent;->getActionMasked()I")
            }
        }.filter { !Modifier.isStatic(it.modifiers) }
            .singleOrNull() ?: throw NoSuchMethodException("LAUNCHER_DEX_INPUT_NOT_UNIQUE")

        // 从宿主字段类型向下定位真实抢占调用，排除同签名的空 pilferPointers 方法。
        val candidates = service.fields.filter { !Modifier.isStatic(it.modifiers) }.mapNotNull { owner ->
            if (Thread.currentThread().isInterrupted) throw InterruptedIOException("LAUNCHER_DEX_CANCELLED")
            val wrapper = owner.type
            val delegates = wrapper.fields.filter {
                it.typeName == INPUT_MONITOR_CLASS && !Modifier.isStatic(it.modifiers)
            }
            if (delegates.size != 1) return@mapNotNull null
            val delegate = delegates.single()
            val pilfer = wrapper.methods.findMethod {
                matcher {
                    paramTypes()
                    returnType = "void"
                    addInvoke("Landroid/view/InputMonitor;->pilferPointers()V")
                }
            }.filter { method ->
                !Modifier.isStatic(method.modifiers) && method.usingFields.any {
                    it.usingType == FieldUsingType.Read && it.field.descriptor == delegate.descriptor
                }
            }.singleOrNull() ?: return@mapNotNull null
            Symbols(serviceName, input.name, owner.name, owner.typeName, pilfer.name)
        }
        return candidates.singleOrNull()
            ?: throw NoSuchFieldException("LAUNCHER_DEX_MONITOR_NOT_UNIQUE")
    }
}

/**
 * 系统桌面（HOME/Launcher）重启辅助（无 root）。
 *
 * 模块更新后旧版桌面进程可能还没有新版 ScopeRestartHook（日志显示重启 SystemUI 不会自动重启桌面）。
 * 兜底路径：在 SystemUI 辅助进程（同 UID 10240，持有 MANAGE_ACTIVITY_TASKS）里调用
 * ActivityManager.stopPackageForUser 直接停止桌面包的所有进程（不设置 stopped 状态，不改组件），
 * 由系统自动重新拉起桌面进程并加载新版模块：
 * - ColorOS 17 的 AMS 中 stopAppForUser 仅要求 MANAGE_ACTIVITY_TASKS（SystemUI 已获授予）；
 * - SystemUI 自身的 LauncherProxyService 以 BIND_AUTO_CREATE 绑定桌面 TouchInteractionService，
 *   并对 onBindingDied 做 1s 退避重连，桌面进程退出后会由系统重新拉起（不切前台、不碰 system_server）。
 */
internal object LauncherRestartSupport {
    fun homePackages(context: Context): Set<String> =
        runCatching {
            val homeIntent =
                Intent(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_HOME) }
            context.packageManager
                .queryIntentActivities(homeIntent, PackageManager.MATCH_DEFAULT_ONLY)
                .mapNotNull { it.activityInfo?.packageName }
                .toSet()
        }.getOrDefault(emptySet())

    fun isHomePackage(context: Context, packageName: String): Boolean {
        val homes = homePackages(context)
        return packageName in homes ||
            ScopeRestartPolicy.isHomeOrLauncher(packageName, homes)
    }

    /**
     * 直接停止目标包的所有进程（不标记 forced-stopped，不改组件状态），
     * 让系统/持有绑定的 SystemUI 自动重新拉起它。
     */
    fun stopPackage(context: Context, packageName: String): Result<Unit> =
        runCatching {
            val activityManager =
                context.getSystemService(ActivityManager::class.java)
                    ?: throw IllegalStateException("ActivityManager unavailable")
            // ActivityManager.stopPackageForUser(String) 是 @hide API；
            // 辅助进程运行在 SystemUI 内，具备隐藏 API 访问能力与 MANAGE_ACTIVITY_TASKS 权限。
            val method =
                activityManager.javaClass.getMethod(
                    "stopPackageForUser",
                    String::class.java,
                )
            method.invoke(activityManager, packageName)
        }
}

/**
 * 桌面符号的落盘缓存。
 *
 * 缓存内容绑定两个前提：APK 内容（[DexApkIdentity]）与查询规则版本。任一变化都会让旧文件失效，
 * 因此只存符号名，不存任何反射对象。I/O 由调用方放到后台线程执行。
 */
internal object LauncherSymbolCache {
    private const val MAX_FILE_BYTES = 4096L
    private const val FIELD_COUNT = 6
    private val symbolName = Regex("[A-Za-z_$][A-Za-z0-9_$.]*")

    fun identity(apk: File): String = DexApkIdentity.compute(apk, LauncherDexQuery.RULE_VERSION)

    fun read(file: File, identity: String): LauncherDexQuery.Symbols? {
        if (!file.isFile || file.length() > MAX_FILE_BYTES) return null
        val rows = file.readLines()
        if (rows.size != FIELD_COUNT) return null
        if (rows[0] != identity) return null
        val fields = rows.subList(1, FIELD_COUNT)
        if (fields.any { !symbolName.matches(it) }) return null
        return LauncherDexQuery.Symbols(fields[0], fields[1], fields[2], fields[3], fields[4])
    }

    fun write(file: File, identity: String, symbols: LauncherDexQuery.Symbols) {
        val directory = file.parentFile ?: throw IOException("LAUNCHER_CACHE_DIRECTORY_MISSING")
        if (!directory.isDirectory && !directory.mkdirs()) {
            throw IOException("LAUNCHER_CACHE_DIRECTORY_FAILED")
        }
        // 先写临时文件再改名：中途失败不会留下半截缓存。
        val staging = File.createTempFile("launcher-", ".tmp", directory)
        try {
            staging.writeText(encode(identity, symbols).joinToString("\n"))
            if (!staging.renameTo(file)) throw IOException("LAUNCHER_CACHE_RENAME_FAILED")
        } finally {
            if (staging.exists() && !staging.delete()) throw IOException("LAUNCHER_CACHE_CLEANUP_FAILED")
        }
    }

    /** 行序即落盘格式：首行身份，其后依次是 className、inputMethod、monitorField、wrapperClass、pilferMethod。 */
    private fun encode(identity: String, symbols: LauncherDexQuery.Symbols): List<String> =
        listOf(
            identity,
            symbols.className,
            symbols.inputMethod,
            symbols.monitorField,
            symbols.wrapperClass,
            symbols.pilferMethod,
        )
}

/**
 * APK 内容指纹：文件流的 SHA-256 前面挂上规则版本。
 *
 * 规则版本一变，旧缓存自然失效；中断（用户切走 / 进程回收）直接抛
 * [InterruptedIOException]，让调用方按取消处理而不是拿到半截哈希。
 */
internal object DexApkIdentity {
    private const val CHUNK_BYTES = 64 * 1024
    private const val CANCELLED = "DEX_APK_HASH_CANCELLED"
    private const val HEX = "0123456789abcdef"

    fun compute(apk: File, ruleVersion: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        apk.inputStream().buffered().use { stream ->
            val chunk = ByteArray(CHUNK_BYTES)
            while (true) {
                ensureNotCancelled()
                val read = stream.read(chunk)
                if (read < 0) break
                digest.update(chunk, 0, read)
            }
        }
        return ruleVersion + ":" + digest.digest().toHex()
    }

    private fun ensureNotCancelled() {
        if (Thread.currentThread().isInterrupted) throw InterruptedIOException(CANCELLED)
    }

    private fun ByteArray.toHex(): String {
        val text = StringBuilder(size * 2)
        for (byte in this) {
            val value = byte.toInt() and 0xFF
            text.append(HEX[value ushr 4]).append(HEX[value and 0x0F])
        }
        return text.toString()
    }
}

/**
 * 桌面最近任务的卡片过滤器。
 *
 * 最近任务的卡片列表由桌面自己拼装，拼装时每条记录都会过一遍桌面内置的过滤器
 * （返回 true = 这张卡不显示）。这个类在不同 ROM 上被 R8 混淆成不同的短类名，
 * 所以按「参数形状」在桌面的 dex 里现找，而不是写死类名：
 * 形如 `(int, int, GroupedTaskInfo, ArrayList) -> boolean` 的方法；
 * 同形状可能命中多个混淆类，再用反射校验「同类里还有 (GroupedTaskInfo) -> boolean」来收窄。
 */
internal object RecentsFilterQuery {
    const val GROUPED_TASK_INFO = "com.android.wm.shell.shared.GroupedTaskInfo"

    data class Symbols(val className: String, val methodName: String)

    fun find(bridge: DexBridge): List<Symbols> =
        bridge.findMethod {
            matcher {
                paramTypes("int", "int", GROUPED_TASK_INFO, "java.util.ArrayList")
                returnType = "boolean"
            }
        }.mapNotNull { hit ->
            hit.declaredClass?.let { Symbols(it.name, hit.name) }
        }.distinct()

    /** 两条路径互斥：优先最终的 View 绑定，避免前置过滤污染可复用的模型列表。 */
    data class Target(val method: Method, val viewBinding: Boolean, val refresh: RecentsViewRefresh?)

    fun resolve(loader: ClassLoader, apk: File): Target = DexBridge.create(apk.path).use { bridge ->
        bridge.setThreadNum(1)
        val binding = runCatching {
            val view = loader.loadClass(RECENTS_VIEW)
            require(android.view.View::class.java.isAssignableFrom(view))
            view.declaredMethods.singleOrNull {
                it.name == "applyLoadPlan" && !Modifier.isStatic(it.modifiers) && !Modifier.isAbstract(it.modifiers) &&
                    it.returnType == Void.TYPE && it.parameterCount == 1 &&
                    (it.parameterTypes[0] == ArrayList::class.java || it.parameterTypes[0] == List::class.java)
            }
        }.getOrNull()
        if (binding != null) {
            val refresh = runCatching { RecentsViewRefresh.resolve(bridge, binding.declaringClass) }.getOrNull()
            return@use Target(binding.apply { isAccessible = true }, true, refresh)
        }
        val grouped = loader.loadClass(GROUPED_TASK_INFO)
        val candidates = find(bridge).mapNotNull { candidate ->
            runCatching {
                val owner = loader.loadClass(candidate.className)
                require(owner.declaredMethods.any {
                    it.parameterCount == 1 && it.parameterTypes[0] == grouped &&
                        it.returnType == Boolean::class.javaPrimitiveType
                })
                owner.getDeclaredMethod(
                    candidate.methodName, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType,
                    grouped, ArrayList::class.java,
                ).takeIf { it.returnType == Boolean::class.javaPrimitiveType && !Modifier.isAbstract(it.modifiers) }
            }.getOrNull()
        }
        val filter = candidates.singleOrNull() ?: throw NoSuchMethodException("LAUNCHER_RECENTS_FILTER_NOT_UNIQUE")
        Target(filter.apply { isAccessible = true }, false, null)
    }

    private const val RECENTS_VIEW = "com.android.quickstep.views.RecentsView"
}

/**
 * 把系统给的自适应图标重新塑形成圆形前景。
 *
 * 只在目录工作线程动 Drawable：形状、图层与缩放仍然交给 ColorOS 自己画，
 * 本类只把系统私有入口反射出来调用一次，失败就退回原图标，不自己画。
 */
internal class ColorOsRadialIconRenderer(
    private val resources: Resources,
    private val logger: (Int, String, Throwable?) -> Unit,
) {
    private var failureReported = false

    private val native: NativeAccess? by lazy {
        try {
            NativeAccess()
        } catch (failure: ReflectiveOperationException) {
            reportFailure(failure)
            null
        } catch (failure: RuntimeException) {
            reportFailure(failure)
            null
        } catch (failure: LinkageError) {
            reportFailure(failure)
            null
        }
    }

    fun shapedIcon(source: Drawable): Drawable {
        // 非自适应图标没有可重新塑形的图层，原样交还系统结果。
        if (source !is AdaptiveIconDrawable) return source
        val bridge = native ?: return source
        val state = source.constantState ?: return source
        return try {
            rebuild(source, state, bridge)
        } catch (failure: InvocationTargetException) {
            val cause = failure.targetException
            if (cause is Error) throw cause
            reportFailure(cause)
            source
        } catch (failure: ReflectiveOperationException) {
            reportFailure(failure)
            source
        } catch (failure: RuntimeException) {
            reportFailure(failure)
            source
        }
    }

    private fun rebuild(
        source: AdaptiveIconDrawable,
        state: Drawable.ConstantState,
        bridge: NativeAccess,
    ): Drawable {
        val originConfig = bridge.config.get(bridge.extension.get(source))
        val icon = state.newDrawable(resources).mutate() as AdaptiveIconDrawable
        val iconExtension = bridge.extension.get(icon)
        val maxSize = bridge.maxIconSize.invoke(null, resources) as Int
        check(maxSize > 0)
        // 前景缩放与是否平台图标都沿用系统配置，这里只负责把外框铺满绘制区。
        val foregroundScale = originConfig?.let { bridge.foregroundScale.invoke(it) as Float } ?: 1f
        val isPlatform = originConfig?.let { bridge.platform.invoke(it) as Boolean } ?: false
        val isAdaptive = originConfig?.let { bridge.adaptive.invoke(it) as Boolean } ?: true
        bridge.buildMethod.invoke(
            iconExtension,
            resources,
            maxSize,
            (maxSize * foregroundScale).roundToInt(),
            maskPath(),
            isPlatform,
            isAdaptive,
        )
        return icon
    }

    private fun maskPath(): Path {
        val radius = VIEWPORT / 2f
        return Path().apply {
            addRoundRect(0f, 0f, VIEWPORT, VIEWPORT, radius, radius, Path.Direction.CW)
        }
    }

    private fun reportFailure(cause: Throwable) {
        if (failureReported) return
        failureReported = true
        logger(Log.WARN, "RADIAL_NATIVE_ICON_SHAPE_UNAVAILABLE", cause)
    }

    // ColorOS 的图标配置没有公开 API；任何一步解析失败，shapedIcon 都会保留系统原图标。
    @SuppressLint("PrivateApi")
    private class NativeAccess {
        val extension: java.lang.reflect.Field = AdaptiveIconDrawable::class.java.getField("mIconDrawableExt")
        private val extensionType = Class.forName("android.graphics.drawable.AdaptiveIconDrawableExtImpl")
        val config = extensionType.getDeclaredField("mConfig").apply { isAccessible = true }
        private val configType = Class.forName("android.app.uxicons.CustomAdaptiveIconConfig")
        val foregroundScale = configType.getMethod("getForegroundScalePercent")
        val platform = configType.getMethod("getIsPlatformDrawable")
        val adaptive = configType.getMethod("getIsAdaptiveIconDrawable")
        val maxIconSize = Class.forName("com.oplus.util.UxScreenUtil").getMethod("getMaxIconSize", Resources::class.java)
        val buildParams = arrayOf<Class<*>>(
            Resources::class.java,
            Int::class.javaPrimitiveType!!,
            Int::class.javaPrimitiveType!!,
            Path::class.java,
            Boolean::class.javaPrimitiveType!!,
            Boolean::class.javaPrimitiveType!!,
        )
        val buildMethod = extensionType.getMethod("buildAdaptiveIconDrawable", *buildParams)
    }

    private companion object {
        /** 系统 mask 的 150 单位坐标系。 */
        const val VIEWPORT = 150f
    }
}
