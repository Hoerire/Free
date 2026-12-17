package io.github.hoerire.free.framework

import android.app.BroadcastOptions
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import io.github.hoerire.free.config.ScopeRestartProtocol
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.logic.ScopeRestartPolicy

/**
 * 模块应用侧的重启所有作用域客户端。
 *
 * - 探测 / 重启请求：显式广播发给各作用域包，附带 share identity 让目标进程校验发送者 UID；
 * - 回执接收：动态注册的导出接收器，只接受当前作用域包对应 UID 的回执；
 * - SystemUI 兜底：模块更新后 SystemUI 主进程可能还没有新版接收器，
 *   此时启动 SystemUI 导出的辅助 Activity（独立子进程加载新版模块）代发同 UID 重启广播；
 *   旧版桌面无 hook 时也由同一辅助进程直接停止桌面进程，由系统自动重新拉起。
 */
internal class ScopeRestartClient(private val context: Context) {
    internal data class Ack(
        val packageName: String,
        val requestId: Long,
        val kind: String,
        val pid: Int,
        val accepted: Boolean,
    )

    private var listener: ((Ack) -> Unit)? = null
    private var allowedPackages: () -> Set<String> = { emptySet() }
    private var registered = false

    private val receiver =
        object : BroadcastReceiver() {
            override fun onReceive(receiverContext: Context?, intent: Intent?) {
                if (intent?.action != ScopeRestartProtocol.ACTION_ACK) return
                val senderUid = runCatching { sentFromUid }.getOrNull() ?: -1
                val senderPackages =
                    runCatching {
                        context.packageManager.getPackagesForUid(senderUid)?.toList()
                    }.getOrNull()
                val allowed = allowedPackages()
                val senderPackage =
                    senderPackages?.firstOrNull { pkg ->
                        pkg in allowed &&
                            ScopeRestartPolicy.isTrustedSender(senderUid, senderPackages, pkg)
                    } ?: return
                val kind = intent.getStringExtra(ScopeRestartProtocol.EXTRA_KIND) ?: return
                val ack =
                    Ack(
                        packageName = senderPackage,
                        requestId =
                            intent.getLongExtra(ScopeRestartProtocol.EXTRA_REQUEST_ID, 0L),
                        kind = kind,
                        pid = intent.getIntExtra(ScopeRestartProtocol.EXTRA_TARGET_PID, -1),
                        accepted =
                            intent.getBooleanExtra(ScopeRestartProtocol.EXTRA_ACCEPTED, false),
                    )
                listener?.invoke(ack)
            }
        }

    fun register(allowed: () -> Set<String>, onAck: (Ack) -> Unit): Boolean {
        allowedPackages = allowed
        listener = onAck
        if (registered) return true
        registered =
            runCatching {
                context.registerReceiver(
                    receiver,
                    IntentFilter(ScopeRestartProtocol.ACTION_ACK),
                    Context.RECEIVER_EXPORTED,
                )
                true
            }.getOrDefault(false)
        if (!registered) listener = null
        return registered
    }

    fun unregister() {
        listener = null
        if (!registered) return
        registered = false
        runCatching { context.unregisterReceiver(receiver) }
    }

    fun probe(packageName: String, requestId: Long): Boolean =
        send(ScopeRestartProtocol.ACTION_PROBE, packageName, requestId)

    fun requestRestart(packageName: String, requestId: Long): Boolean =
        send(ScopeRestartProtocol.ACTION_RESTART, packageName, requestId)

    /** 启动 SystemUI 辅助 Activity，让新拉起的 SystemUI 子进程用新版模块代码重启 SystemUI 主进程。 */
    fun startSystemUiHelper(): Boolean =
        startHelper { putExtra(ScopeRestartProtocol.EXTRA_SYSTEM_UI_HELPER, true) }

    /** 启动 SystemUI 辅助 Activity，让新拉起的 SystemUI 子进程强制重启旧版桌面并重新拉起桌面进程。 */
    fun startLauncherHelper(packageName: String): Boolean =
        startHelper {
            putExtra(ScopeRestartProtocol.EXTRA_HELPER_TARGET_PACKAGE, packageName)
        }

    private fun startHelper(configure: Intent.() -> Unit): Boolean {
        val component =
            resolveHelperActivity()
                ?: run {
                    ModuleLog.warn("SYSTEM_UI_HELPER_ACTIVITY_UNAVAILABLE")
                    return false
                }
        return runCatching {
                val intent =
                    Intent(ScopeRestartProtocol.ACTION_SYSTEM_UI_HELPER)
                        .setComponent(component)
                        .addFlags(
                            Intent.FLAG_ACTIVITY_NEW_TASK or
                                Intent.FLAG_ACTIVITY_NO_ANIMATION or
                                Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS,
                        )
                        .apply(configure)
                context.startActivity(intent)
            }
            .onSuccess {
                ModuleLog.debug(ModuleLog.TAG) {
                    "SYSTEM_UI_HELPER_STARTED_" + component.className
                }
            }
            .onFailure {
                ModuleLog.warn("SYSTEM_UI_HELPER_START_FAILED_" + component.className, it)
            }
            .isSuccess
    }

    /**
     * 找一个当前真正可启动的 SystemUI 辅助 Activity：
     * 必须是导出、已启用、无权限要求、且运行在 SystemUI 独立子进程里的组件；
     * 主进程组件不会加载未运行的新模块（主进程还是旧代码），不能作为辅助入口。
     */
    private fun resolveHelperActivity(): ComponentName? {
        val pm = context.packageManager
        for (className in ScopeRestartProtocol.SYSTEM_UI_HELPER_ACTIVITIES) {
            val component =
                ComponentName(ScopeRestartProtocol.SYSTEM_UI_PACKAGE, className)
            val info =
                runCatching { pm.getActivityInfo(component, 0) }.getOrNull() ?: continue
            if (!info.exported || !info.enabled) continue
            if (!info.permission.isNullOrEmpty()) continue
            val processName = info.processName
            if (
                processName.isNullOrBlank() ||
                    processName == ScopeRestartProtocol.SYSTEM_UI_PACKAGE
            ) {
                continue
            }
            val probe =
                Intent(ScopeRestartProtocol.ACTION_SYSTEM_UI_HELPER)
                    .setComponent(component)
            if (pm.resolveActivity(probe, 0) == null) continue
            return component
        }
        return null
    }

    private fun send(action: String, packageName: String, requestId: Long): Boolean =
        runCatching {
            val intent =
                Intent(action)
                    .setPackage(packageName)
                    .addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                    .putExtra(ScopeRestartProtocol.EXTRA_REQUEST_ID, requestId)
            val options =
                BroadcastOptions.makeBasic()
                    .setShareIdentityEnabled(true)
                    .toBundle()
            context.sendBroadcast(intent, null, options)
            true
        }.getOrDefault(false)
}
