package io.github.hoerire.free.platform.coloros

import android.annotation.SuppressLint
import android.view.View
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import org.luckypray.dexkit.DexKitBridge
import org.luckypray.dexkit.wrap.DexField
import org.luckypray.dexkit.wrap.DexMethod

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
    val shadow: Shadow?,
    val unit: Field,
    val blur: Blur?,
) {
    data class Shadow(val setup: Method, val update: Method)
    data class Blur(
        val platform: Boolean,
        val defaultAttach: Boolean,
        val attach: Method,
        val update: Method,
        val close: Method?,
        val supports: Method?,
    )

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
            val landscape = member(loader, symbols.getValue("landscape"), static = false, java.lang.Boolean.TYPE)
            val portrait = member(loader, symbols.getValue("portrait"), static = false, java.lang.Boolean.TYPE)
            val hover = member(loader, symbols.getValue("hover"), static = false, java.lang.Boolean.TYPE, java.lang.Boolean.TYPE)
            require(landscape.declaringClass == resource.type && portrait.declaringClass == resource.type && hover.declaringClass == resource.type) {
                "SIDEBAR_DEX_VISUAL_CLASS_MISMATCH"
            }

            val shadow = shadowOf(loader, symbols)
            val unit = staticField(loader, symbols.getValue("unit"))
            require(unit.type == unit.declaringClass) { "SIDEBAR_DEX_UNIT_CLASS_MISMATCH" }

            val blurKind = symbols.getValue("blurKind")
            if (blurKind == "unavailable") {
                return ColorOsSidebarVisualTarget(resource, landscape, portrait, hover, shadow, unit, null)
            }
            return ColorOsSidebarVisualTarget(
                resource,
                landscape,
                portrait,
                hover,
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
            val platform = when (kind) {
                "platform", "platform-default" -> true
                "legacy" -> false
                else -> throw IllegalArgumentException("SIDEBAR_DEX_BLUR_KIND_INVALID")
            }
            val defaultAttach = kind == "platform-default"
            val attach = attachOf(loader, symbols, platform, defaultAttach)
            val update = if (platform) {
                member(loader, symbols.getValue("blurUpdate"), static = false, Void.TYPE, java.lang.Float.TYPE)
            } else {
                member(
                    loader, symbols.getValue("blurUpdate"), static = true, Void.TYPE,
                    View::class.java, attach.returnType, java.lang.Float.TYPE,
                )
            }
            val close = if (platform) member(loader, symbols.getValue("blurClose"), static = false, Void.TYPE) else null
            val supports = if (platform) null else member(loader, symbols.getValue("blurSupports"), static = true, java.lang.Boolean.TYPE)
            require(listOfNotNull(update, close, supports).all { it.declaringClass == attach.declaringClass }) {
                "SIDEBAR_DEX_BLUR_CLASS_MISMATCH"
            }
            if (platform) attach.declaringClass.getDeclaredConstructor()
            return Blur(platform, defaultAttach, attach, update, close, supports)
        }

        private fun attachOf(loader: ClassLoader, symbols: Map<String, String>, platform: Boolean, defaultAttach: Boolean): Method =
            if (defaultAttach) {
                // Kotlin 默认参数桥：最后一项 Any? 由宿主签名解析，mask 8 保留默认背景色。
                val owner = loader.loadClass(DexMethod(symbols.getValue("blurAttach")).className)
                member(
                    loader, symbols.getValue("blurAttach"), static = true, java.lang.Boolean.TYPE,
                    owner, View::class.java, java.lang.Boolean.TYPE, java.lang.Boolean.TYPE, java.lang.Integer.TYPE, java.lang.Integer.TYPE, Any::class.java,
                ).also { require(it.isSynthetic) { "SIDEBAR_DEX_BLUR_BRIDGE_MISSING" } }
            } else {
                val result = if (platform) java.lang.Boolean.TYPE else loader.loadClass("com.oplus.view.ViewRootManager")
                member(loader, symbols.getValue("blurAttach"), static = !platform, result, View::class.java, java.lang.Boolean.TYPE, java.lang.Boolean.TYPE)
            }

        private fun staticField(loader: ClassLoader, descriptor: String): Field =
            DexField(descriptor).getFieldInstance(loader).apply {
                require(Modifier.isStatic(modifiers)) { "SIDEBAR_DEX_FIELD_NOT_STATIC" }
                isAccessible = true
            }

        private fun member(
            loader: ClassLoader,
            descriptor: String,
            static: Boolean,
            result: Class<*>,
            vararg parameters: Class<*>,
        ): Method =
            DexMethod(descriptor).getMethodInstance(loader).apply {
                require(Modifier.isStatic(modifiers) == static) { "SIDEBAR_DEX_METHOD_STATIC_MISMATCH" }
                require(returnType == result) { "SIDEBAR_DEX_METHOD_RETURN_MISMATCH" }
                require(parameterTypes.contentEquals(parameters)) { "SIDEBAR_DEX_METHOD_PARAMETER_MISMATCH" }
                isAccessible = true
            }

        private fun ensureActive() {
            if (Thread.currentThread().isInterrupted) throw InterruptedIOException(CANCELLED)
        }
    }
}
