package io.github.hoerire.free.platform.coloros

import android.app.KeyguardManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ComponentCallbacks
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.os.Handler
import android.os.UserManager
import android.provider.Settings
import android.util.Log
import io.github.hoerire.free.config.ColorOsSystemSettings
import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.logic.AllAppsEndpointGate
import io.github.hoerire.free.runtime.ModuleEnvironmentState
import io.github.hoerire.free.runtime.ProcessConfiguration

/**
 * 更多面板端点的环境许可与生命周期监听。
 *
 * 环境许可由四项宿主读取组成（手势环境、前台用户、锁屏、侧边栏总开关），任一不成立面板即不可用。
 * 监听在环境失效时收回会话：熄屏、切换用户、屏幕配置变化与模块设置变化都会中止当前会话，
 * 应用安装与卸载只安排一次延迟的内容刷新。
 *
 * 只在主线程执行。
 *
 * @param service 被模块绑定的侧边栏 Service，用来取得系统服务与注册监听。
 * @param configuration 本进程的配置快照来源。
 * @param main 侧边栏进程的主线程 Handler。
 * @param session 读取当前会话；每次调用都取最新值。
 * @param cancel 中止当前会话。
 * @param safely 执行一个动作，抛出异常时记录日志并清理当前会话。
 * @param log 输出日志码。
 */
internal class ColorOsAllAppsEndpointEnvironment(
    private val service: Service,
    private val configuration: ProcessConfiguration,
    private val main: Handler,
    private val session: () -> ColorOsAllAppsEndpointSession?,
    private val cancel: () -> Unit,
    private val safely: (() -> Unit) -> Unit,
    log: (Int, String, Throwable?) -> Unit,
) {
    private val environment = ModuleEnvironmentState(configuration) { code, failure ->
        log(Log.WARN, code, failure)
    }

    /** 每次会话注册的监听；会话结束时按注册顺序成对撤销，避免漏掉一半。 */
    private val teardown = mutableListOf<() -> Unit>()

    private val relist = Runnable { safely { session()?.content?.refresh() } }

    private val settingsListener: (ModuleSettingsSnapshot) -> Unit = {
        // 关掉模块或环境不再允许时，已经打开的面板要立刻收：不能等下一次交互才处理。
        main.post { if (!environment.isGestureAllowed()) cancel() }
    }

    private val aliveWatcher = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) = cancel()
    }

    private val catalogWatcher = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            // 应用的安装与卸载会连续带来多条广播，合并成一次延迟刷新，避免列表反复抖动。
            main.removeCallbacks(relist)
            main.postDelayed(relist, RELIST_DELAY_MS)
        }
    }

    private val layoutWatcher = object : ComponentCallbacks {
        override fun onConfigurationChanged(newConfig: Configuration) = cancel()
        @Suppress("OVERRIDE_DEPRECATION") override fun onLowMemory() = Unit
    }

    /** 启动环境监控并订阅设置变化；端点构造时调用一次，先于任何会话。 */
    fun start() {
        environment.start(service)
        environment.observe { if (!environment.isGestureAllowed()) cancel() }
        configuration.observe(settingsListener)
    }

    /** 当前环境是否允许显示面板；四项条件的组成与读取顺序见 logic/AllAppsEndpointGate.environmentAllowed。 */
    fun allowed(): Boolean =
        AllAppsEndpointGate.environmentAllowed(
            gestureAllowed = { environment.isGestureAllowed(refreshKeyguard = true) },
            userForeground = { service.getSystemService(UserManager::class.java)?.isUserForeground == true },
            unlocked = { service.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == false },
            // 系统设置里的侧边栏总开关：关掉后进程还活着，但面板已经不可用。
            sidebarEnabled = { Settings.Secure.getInt(service.contentResolver, EDGE_PANEL_KEY, -1) == 1 },
        )

    /** 为一次新会话注册监听；调用方先挂好调用方的死亡通知，再调用本方法。 */
    fun arm() {
        service.registerReceiver(
            aliveWatcher,
            IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(SidebarProtocol.ACTION_USER_SWITCHED)
            },
            Context.RECEIVER_NOT_EXPORTED,
        )
        teardown.add { service.unregisterReceiver(aliveWatcher) }
        service.registerReceiver(
            catalogWatcher,
            IntentFilter().apply {
                addAction(Intent.ACTION_PACKAGE_ADDED)
                addAction(Intent.ACTION_PACKAGE_REMOVED)
                addAction(Intent.ACTION_PACKAGE_CHANGED)
                addDataScheme("package")
            },
            Context.RECEIVER_NOT_EXPORTED,
        )
        teardown.add { service.unregisterReceiver(catalogWatcher) }
        service.registerComponentCallbacks(layoutWatcher)
        teardown.add { service.unregisterComponentCallbacks(layoutWatcher) }
    }

    /**
     * 按注册顺序撤销 [arm] 登记的全部监听。
     * 每个撤销动作的异常单独交给 [onFailure]，一个动作失败不影响其余动作；返回是否全部成功。
     */
    fun release(onFailure: (Exception) -> Unit): Boolean {
        var clean = true
        while (teardown.isNotEmpty()) {
            try {
                teardown.removeAt(0)()
            } catch (caught: Exception) {
                clean = false
                onFailure(caught)
            }
        }
        return clean
    }

    /** 丢弃尚未执行的内容刷新。 */
    fun discardRelist() {
        main.removeCallbacks(relist)
    }

    /** 端点释放时停止订阅设置变化并关闭环境监控。 */
    fun close() {
        configuration.removeObserver(settingsListener)
        environment.close()
    }

    private companion object {
        const val EDGE_PANEL_KEY = ColorOsSystemSettings.EDGE_PANEL_TOGGLE

        /** 应用安装、卸载广播合并成一次内容刷新的延迟。 */
        const val RELIST_DELAY_MS = 300L
    }
}
