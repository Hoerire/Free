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
    internal lateinit var launcherAppRepository: LauncherAppRepository
        private set

    internal lateinit var sidebarEntryRepository: SidebarEntryRepository
        private set

    internal lateinit var cloneCatalogRepository: CloneCatalogRepository
        private set

    internal lateinit var updateChecker: UpdateChecker
        private set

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
        sidebarEntryRepository = SidebarEntryRepository(this)
        launcherAppRepository = LauncherAppRepository(this).also { it.refresh() }
        cloneCatalogRepository = CloneCatalogRepository(this).also { it.refresh() }
        // 每次打开应用检查一次；不做后台任务，命中六小时缓存时不联网。
        updateChecker = UpdateChecker(this).also { it.checkOnLaunch() }
    }
}
