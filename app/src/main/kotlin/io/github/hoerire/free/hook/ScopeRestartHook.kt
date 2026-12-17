package io.github.hoerire.free.hook

import android.app.BroadcastOptions
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import android.os.Process
import io.github.hoerire.free.config.ScopeRestartProtocol
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.logic.ScopeRestartPolicy

/**
 * 各作用域进程通用的自重启接收器（无 root，不涉及 system_server）。
 *
 * 安装后只接受模块应用 UID 的显式广播：
 * - PROBE：回执当前 PID；
 * - RESTART：模块启用时回执 accepted 并短暂延迟后结束自身进程，由系统/宿主重新拉起；
 *   模块总开关关闭时拒绝（accepted=false），不结束进程。
 */
internal class ScopeRestartHook(
    private val context: Context,
    private val isModuleEnabled: () -> Boolean,
) {
    private val handler = Handler(Looper.getMainLooper())

    private val receiver =
        object : BroadcastReceiver() {
            override fun onReceive(receiverContext: Context?, intent: Intent?) {
                val action = intent?.action ?: return
                if (
                    action != ScopeRestartProtocol.ACTION_PROBE &&
                        action != ScopeRestartProtocol.ACTION_RESTART
                ) {
                    return
                }
                val senderUid = runCatching { sentFromUid }.getOrNull() ?: -1
                val senderPackages =
                    runCatching {
                        context.packageManager.getPackagesForUid(senderUid)?.toList()
                    }.getOrNull()
                if (
                    !ScopeRestartPolicy.isTrustedSender(
                        senderUid,
                        senderPackages,
                        ScopeRestartProtocol.MODULE_PACKAGE,
                    )
                ) {
                    ModuleLog.info("SCOPE_RESTART_REJECTED_SENDER")
                    return
                }
                val requestId = intent.getLongExtra(ScopeRestartProtocol.EXTRA_REQUEST_ID, 0L)
                val restart = action == ScopeRestartProtocol.ACTION_RESTART
                val accepted = !restart || isModuleEnabled()
                sendAck(requestId, restart, accepted)
                if (!restart) return
                if (!accepted) {
                    ModuleLog.info("SCOPE_RESTART_REFUSED_DISABLED")
                    return
                }
                ModuleLog.info("SCOPE_RESTART_ACCEPTED_PID" + Process.myPid())
                handler.postDelayed(
                    { Process.killProcess(Process.myPid()) },
                    KILL_DELAY_MS,
                )
            }
        }

    fun install() {
        context.registerReceiver(
            receiver,
            IntentFilter().apply {
                addAction(ScopeRestartProtocol.ACTION_PROBE)
                addAction(ScopeRestartProtocol.ACTION_RESTART)
            },
            Context.RECEIVER_EXPORTED,
        )
        ModuleLog.info("SCOPE_RESTART_HOOK_INSTALLED")
    }

    private fun sendAck(requestId: Long, restart: Boolean, accepted: Boolean) {
        runCatching {
            val ack =
                Intent(ScopeRestartProtocol.ACTION_ACK)
                    .setPackage(ScopeRestartProtocol.MODULE_PACKAGE)
                    .addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                    .putExtra(ScopeRestartProtocol.EXTRA_REQUEST_ID, requestId)
                    .putExtra(
                        ScopeRestartProtocol.EXTRA_KIND,
                        if (restart) {
                            ScopeRestartProtocol.KIND_RESTART
                        } else {
                            ScopeRestartProtocol.KIND_PROBE
                        },
                    )
                    .putExtra(ScopeRestartProtocol.EXTRA_TARGET_PID, Process.myPid())
                    .putExtra(ScopeRestartProtocol.EXTRA_ACCEPTED, accepted)
            val options =
                BroadcastOptions.makeBasic()
                    .setShareIdentityEnabled(true)
                    .toBundle()
            context.sendBroadcast(ack, null, options)
        }
    }

    private companion object {
        const val KILL_DELAY_MS = 500L
    }
}
