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
