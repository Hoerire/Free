package io.github.hoerire.free.hook

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.config.SettingsBridge
import io.github.hoerire.free.log.ModuleLog
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 设置快照的跨进程推送接收器：每个作用域进程只装一份。
 *
 * 三个曾经各自为政、各自出问题的点，统一收在这里：
 * - **注册时机**：接收器改用 applicationContext，并由 [ScopeRestartInstaller] 在
 *   `Instrumentation.callApplicationOnCreate` 里调用，保证进程早期就能装上——
 *   侧边栏的 `:edgepanel` 这类既走不到 install()、也不会 bind 服务的子进程因此也能收到推送。
 * - **置位顺序**：只有注册成功才置位；注册抛异常的进程下次还有机会，不会一次性锁死。
 * - **发送方校验**：以前所有接收器都是 EXPORTED 且不验发送方，任意应用发一条带
 *   `settings_map` 的广播就能改掉这些进程里的内存配置。这里按模块 UID 校验，
 *   读不到 UID 时保持放行（不因取不到身份而丢失真实推送）。
 */
internal object SettingsPushRegistrar {
    private val installed = AtomicBoolean(false)

    /** 本进程是否已经装好接收器（供需要重试拿 Context 的调用方判断）。 */
    val isRegistered: Boolean get() = installed.get()

    /**
     * 装一次。传 null 或不合适的 Context 时什么都不做，调用方可以在更晚的时机再试。
     *
     * @param tag 日志前缀，用于区分是哪个作用域注册成功的。
     */
    fun install(context: Context?, configuration: ProcessConfiguration, tag: String) {
        if (installed.get()) return
        val host = runCatching { context?.applicationContext ?: context }.getOrNull() ?: return
        synchronized(this) {
            if (installed.get()) return
            val receiver =
                object : BroadcastReceiver() {
                    override fun onReceive(receiverContext: Context?, intent: Intent?) {
                        if (intent?.action != ModulePreferences.ACTION_PINNED_TARGETS_CHANGED) return
                        // sentFromUid 是 BroadcastReceiver 上的方法（发送端已开 shareIdentity）。
                        val senderUid = runCatching { sentFromUid }.getOrNull()
                        if (!isTrustedSender(host, senderUid)) {
                            ModuleLog.info(tag + "_SETTINGS_REJECTED_SENDER")
                            return
                        }
                        val pushed =
                            SettingsBridge.readMap(intent.extras)?.let { map ->
                                runCatching { SettingsBridge.decode(map) }.getOrNull()
                            }
                        if (pushed != null) {
                            configuration.override(pushed)
                        } else {
                            configuration.forceReload()
                        }
                    }
                }
            val registered =
                runCatching {
                    host.registerReceiver(
                        receiver,
                        IntentFilter(ModulePreferences.ACTION_PINNED_TARGETS_CHANGED),
                        Context.RECEIVER_EXPORTED,
                    )
                }.isSuccess
            if (!registered) {
                ModuleLog.warn(tag + "_SETTINGS_SYNC_FAILED", null)
                return
            }
            installed.set(true)
            // 注册成功之前漏掉的推送不会重放：补读一次磁盘，把内存快照拉回最新。
            runCatching { configuration.forceReload() }
            ModuleLog.info(tag + "_SETTINGS_SYNC_REGISTERED")
        }
    }

    /**
     * 只拒绝**明确来自其它应用**的推送。
     *
     * 实测在 SystemUI / 媒体存储 / 侧边栏这些进程里，`sentFromUid` 与 UID→包名解析
     * 经常拿不到（返回 -1 或空），严格校验会把模块应用自己的推送一并拒掉，
     * 表现为「所有开关又不实时了」。因此这里的口径是：能确认身份且不是模块应用才拒，
     * 读不到身份一律放行——功能正确性优先于这条纵深防御。
     */
    private fun isTrustedSender(host: Context, senderUid: Int?): Boolean {
        val uid = senderUid ?: return true
        if (uid <= 0) return true
        val packages =
            runCatching { host.packageManager.getPackagesForUid(uid)?.toList() }.getOrNull()
        if (packages.isNullOrEmpty()) return true
        return packages.any {
            it == io.github.hoerire.free.config.ScopeRestartProtocol.MODULE_PACKAGE
        }
    }
}
