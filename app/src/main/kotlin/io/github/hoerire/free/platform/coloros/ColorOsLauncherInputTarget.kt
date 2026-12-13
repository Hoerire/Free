package io.github.hoerire.free.platform.coloros

import android.annotation.SuppressLint
import android.content.Context
import android.view.InputEvent
import java.io.File
import java.io.IOException
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import org.luckypray.dexkit.DexKitBridge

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

        /** 缓存命中要用得上才算数：签名校验不过只报一行，接着走 DexKit 查询。 */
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

        private fun querySymbols(apk: File): LauncherDexQuery.Symbols {
            DexKitNative.ensureLoaded()
            return DexKitBridge.create(apk.path).use { bridge ->
                bridge.setThreadNum(1)
                LauncherDexQuery.find(bridge)
            }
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
