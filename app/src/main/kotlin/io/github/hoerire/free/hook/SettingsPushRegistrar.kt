package io.github.hoerire.free.hook

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.config.ScopeRestartProtocol
import io.github.hoerire.free.config.SettingsBridge
import io.github.hoerire.free.log.ModuleLog
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import io.github.hoerire.free.runtime.ProcessConfiguration

/**
 * 设置快照的跨进程推送接收器：每个作用域进程只装一份。
 *
 * 三个原先各自实现、各自出现问题的点，统一收于此类：
 * - **注册时机**：接收器改用 applicationContext，并由 [ScopeRestartInstaller] 在
 *   `Instrumentation.callApplicationOnCreate` 中调用，保证进程早期即可安装——
 *   侧边栏的 `:edgepanel` 等既走不到 install()、也不 bind 服务的子进程因此也能收到推送。
 * - **置位顺序**：仅在注册成功时置位；注册抛异常的进程仍保留下次机会，不会一次性锁死。
 * - **发送方校验**：此前所有接收器均为 EXPORTED 且不校验发送方，任意应用发送一条携带
 *   `settings_map` 的广播即可改写这些进程的内存配置。注册时要求发送方持有模块签名级
 *   权限 [PUSH_PERMISSION]，由系统在投递前校验，不依赖 `sentFromUid`；若模块未持有
 *   该权限则退回无权限注册，仍由 [isTrustedSender] 按模块 UID 校验，读不到 UID 时
 *   保持放行（不因无法取得身份而丢弃真实推送）。
 */
internal object SettingsPushRegistrar {
    private val installed = AtomicBoolean(false)

    /**
     * 注册失败 WARN 的一次性去重标记，键为 tag+日志码。
     *
     * 永久失败时调用方的重试循环（如 system_server 的 2s→15s 退避）每轮都会触发同一
     * WARN，不去重约每天刷上万行。每 tag 首次保留 WARN 供诊断，后续重复静默。
     * 必须按 tag 而非进程级共享：侧边栏/桌面/媒体进程同装 SCOPE 与自身 tag
     * （见 ModuleMain 的作用域安装），共享标记会让 SCOPE 先失败吞掉自身 tag 的首次 WARN。
     */
    private val warnedOnce = ConcurrentHashMap<String, AtomicBoolean>()

    /** 同一 tag+日志码只 warn 一次；注册/重试/权限校验逻辑不受影响。 */
    private fun warnOnce(code: String, throwable: Throwable?) {
        if (warnedOnce.getOrPut(code) { AtomicBoolean(false) }.compareAndSet(false, true)) {
            ModuleLog.warn(code, throwable)
        }
    }

    /** 本进程是否已经装好接收器（供需要重试拿 Context 的调用方判断）。 */
    val isRegistered: Boolean get() = installed.get()

    /**
     * 安装一次。传入 null 或不合适的 Context 时不做任何操作，调用方可稍后重试。
     *
     * @param tag 日志前缀，用于区分由哪个作用域注册成功。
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
            val registered = registerPushReceiver(host, receiver, tag)
            if (!registered) {
                warnOnce(tag + "_SETTINGS_SYNC_FAILED", null)
                return
            }
            installed.set(true)
            // 注册成功前遗漏的推送不会重放：补读一次磁盘，将内存快照更新至最新。
            runCatching { configuration.forceReload() }
            ModuleLog.info(tag + "_SETTINGS_SYNC_REGISTERED")
        }
    }

    /**
     * 优先以模块签名级权限限制发送方：系统在投递时校验发送方是否持有该权限，
     * 任意第三方应用因此无法靠伪造广播写入内存快照，也不受 `sentFromUid` 取不到的影响。
     * 模块未授予该权限或 ROM 不接受带权限的动态注册时，退回原注册方式保持兼容。
     */
    private fun registerPushReceiver(
        host: Context,
        receiver: BroadcastReceiver,
        tag: String,
    ): Boolean {
        val filter = IntentFilter(ModulePreferences.ACTION_PINNED_TARGETS_CHANGED)
        if (senderPermissionGranted(host)) {
            val restricted =
                runCatching {
                    host.registerReceiver(
                        receiver,
                        filter,
                        PUSH_PERMISSION,
                        null,
                        Context.RECEIVER_EXPORTED,
                    )
                }
            if (restricted.isSuccess) return true
            warnOnce(tag + "_SETTINGS_SYNC_PERMISSION_FALLBACK", restricted.exceptionOrNull())
        }
        return runCatching {
            host.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
        }.isSuccess
    }

    /** 模块应用是否已持有清单中声明的签名级推送权限。 */
    private fun senderPermissionGranted(host: Context): Boolean =
        runCatching {
            host.packageManager.checkPermission(
                PUSH_PERMISSION,
                ScopeRestartProtocol.MODULE_PACKAGE,
            ) == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)

    /**
     * 权限层之外的第二道校验：只拒绝**明确来自其它应用**的推送。
     *
     * 实测在 SystemUI / 媒体存储 / 侧边栏等进程中，`sentFromUid` 与 UID→包名解析
     * 经常不可用（返回 -1 或空）；严格校验会连同模块应用自身的推送一并拒绝，
     * 表现为「所有开关不再实时」。因此判定口径为：能确认身份且非模块应用才拒绝，
     * 读不到身份一律放行——功能正确性优先于该层纵深防御。
     */
    private fun isTrustedSender(host: Context, senderUid: Int?): Boolean {
        val uid = senderUid ?: return true
        if (uid <= 0) return true
        val packages =
            runCatching { host.packageManager.getPackagesForUid(uid)?.toList() }.getOrNull()
        if (packages.isNullOrEmpty()) return true
        return packages.any { it == ScopeRestartProtocol.MODULE_PACKAGE }
    }

    /** 清单中定义的模块签名级权限（protectionLevel="signature"）。 */
    private const val PUSH_PERMISSION =
        ScopeRestartProtocol.MODULE_PACKAGE + ".permission.REQUEST_ENTRY_CATALOG"
}
