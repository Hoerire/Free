package io.github.hoerire.free

import android.app.Application
import android.util.Log
import io.github.hoerire.free.apps.repository.LauncherAppRepository
import io.github.hoerire.free.bubble.clone.CloneCatalogRepository
import io.github.hoerire.free.apps.repository.SidebarEntryRepository
import io.github.hoerire.free.framework.FrameworkConnectionRepository
import io.github.hoerire.free.log.LogPolicy
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.log.ModuleLogStore
import io.github.hoerire.free.log.VerboseLog
import io.github.hoerire.free.update.UpdateChecker

class FreeApplication : Application() {
    internal lateinit var frameworkConnectionRepository: FrameworkConnectionRepository
        private set

    // 仅设置界面消费。日志接收器单独唤醒进程时不注册目录监听、不加载图标或检查更新。
    internal val launcherAppRepository by lazy { LauncherAppRepository(this) }
    internal val sidebarEntryRepository by lazy { SidebarEntryRepository(this) }
    internal val cloneCatalogRepository by lazy { CloneCatalogRepository(this) }
    internal val updateChecker by lazy { UpdateChecker(this) }

    override fun onCreate() {
        super.onCreate()
        // 应用进程自己的 ModuleLog 出口：始终保持 logcat 输出；
        // 仅诊断模式开启时写入本地日志文件，关闭时不保存任何日志。
        ModuleLog.attach { priority, code, throwable ->
            Log.println(priority, ModuleLog.TAG, code + (throwable?.let { " | " + it } ?: ""))
            if (LogPolicy.shouldStore(VerboseLog.enabled)) {
                ModuleLogStore.submitLocal(this, priority, code, throwable)
            }
        }
        frameworkConnectionRepository = FrameworkConnectionRepository(this).also { it.start() }
    }
}
