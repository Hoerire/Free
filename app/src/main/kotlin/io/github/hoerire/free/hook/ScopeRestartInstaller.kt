package io.github.hoerire.free.hook

import android.content.Context
import android.os.Handler
import android.os.Looper
import io.github.hoerire.free.log.ModuleLog
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import java.util.concurrent.atomic.AtomicBoolean
import io.github.hoerire.free.runtime.ProcessConfiguration

/**
 * 在任意作用域进程里安装 [ScopeRestartHook]。
 *
 * 自 onPackageReady 挂载 Instrumentation.callApplicationOnCreate：无论 Application 子类
 * 是否调用 super.onCreate，均可在应用启动早期取得 Context 并注册接收器。
 * 主 SystemUI 由 SystemUiHookInstaller 安装；本安装器不重复注册。
 */
internal class ScopeRestartInstaller(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
) {
    private val handler = Handler(Looper.getMainLooper())
    private val restartBound = AtomicBoolean(false)
    private val retryRunning = AtomicBoolean(false)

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
                    if (application != null) {
                        val host = application.applicationContext ?: application
                        installScopeRestart(host)
                        // 设置推送亦在此安装：这是本进程最早取得 applicationContext 的时机，
                        // 且不依赖 bind Service / 首次触摸，子进程（如侧边栏 :edgepanel）同样覆盖。
                        installSettingsPush(host)
                        // 早期注册可能失败，而 callApplicationOnCreate 通常只触发一次；
                        // 未装好的项按 60 × 500ms 重试，避免一次性锁死到进程重启。
                        if (!restartBound.get() || !SettingsPushRegistrar.isRegistered) {
                            startRetry(host)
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

    /** 安装成功才置位；失败回退标记，保留重试机会。 */
    private fun installScopeRestart(host: Context) {
        if (!restartBound.compareAndSet(false, true)) return
        runCatching {
            ScopeRestartHook(host) { configuration.snapshot.enabled }.install()
        }.onFailure {
            restartBound.set(false)
            ModuleLog.warn("SCOPE_RESTART_INSTALL_FAILED", it)
        }
    }

    private fun installSettingsPush(host: Context) {
        if (SettingsPushRegistrar.isRegistered) return
        runCatching {
            SettingsPushRegistrar.install(host, configuration, "SCOPE")
        }.onFailure {
            ModuleLog.warn("SCOPE_SETTINGS_SYNC_FAILED", it)
        }
    }

    private fun startRetry(host: Context) {
        if (!retryRunning.compareAndSet(false, true)) return
        retry(host, 0)
    }

    /** 与 system_server / MediaProvider 同节奏：60 × 500ms，装好即停。 */
    private fun retry(host: Context, attempt: Int) {
        if (restartBound.get() && SettingsPushRegistrar.isRegistered) {
            retryRunning.set(false)
            return
        }
        if (attempt >= RETRY_TRIES) {
            retryRunning.set(false)
            ModuleLog.warn("SCOPE_RESTART_RETRY_EXHAUSTED", null)
            return
        }
        handler.postDelayed(
            {
                if (!restartBound.get()) installScopeRestart(host)
                installSettingsPush(host)
                retry(host, attempt + 1)
            },
            RETRY_INTERVAL_MS,
        )
    }

    private companion object {
        const val RETRY_TRIES = 60
        const val RETRY_INTERVAL_MS = 500L
    }
}
