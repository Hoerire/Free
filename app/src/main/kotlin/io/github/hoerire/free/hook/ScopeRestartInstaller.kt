package io.github.hoerire.free.hook

import android.content.Context
import io.github.hoerire.free.log.ModuleLog
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 在任意作用域进程里安装 [ScopeRestartHook]。
 *
 * 从 onPackageReady 挂 Instrumentation.callApplicationOnCreate：无论 Application 子类
 * 是否调用 super.onCreate，都能在应用启动早期拿到 Context 并注册接收器。
 * 主 SystemUI 由 SystemUiHookInstaller 安装，本安装器不重复注册。
 */
internal class ScopeRestartInstaller(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
) {
    private val bound = AtomicBoolean(false)

    fun install(classLoader: ClassLoader) {
        try {
            val instrumentation = classLoader.loadClass("android.app.Instrumentation")
            val method =
                instrumentation.getDeclaredMethod(
                    "callApplicationOnCreate",
                    android.app.Application::class.java,
                )
            method.isAccessible = true
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.scope_restart.owner")
                .intercept { hookCall ->
                    val application = hookCall.getArg(0) as? Context
                    if (application != null && bound.compareAndSet(false, true)) {
                        runCatching {
                            ScopeRestartHook(
                                application.applicationContext ?: application,
                            ) { configuration.snapshot.enabled }.install()
                        }.onFailure {
                            ModuleLog.warn("SCOPE_RESTART_INSTALL_FAILED", it)
                        }
                    }
                    hookCall.proceed()
                }
        } catch (caught: ReflectiveOperationException) {
            ModuleLog.warn("SCOPE_RESTART_INSTALLER_UNAVAILABLE", caught)
        } catch (caught: LinkageError) {
            ModuleLog.warn("SCOPE_RESTART_INSTALLER_LINKAGE_FAILED", caught)
        }
    }
}
