package io.github.hoerire.free.log

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Process
import io.github.hoerire.free.FreeApplication

/**
 * 模块日志接收器：各 Hook 进程把 [ModuleLog] 日志经显式广播发到这里，
 * 由应用写入自己的私有目录，无需 root 也不需要读取 LSPosed 的受保护日志。
 *
 * 接收器在清单里导出，但只接受「共享身份」校验通过的模块作用域进程：
 * 发送端通过 BroadcastOptions.setShareIdentityEnabled(true) 公开自己的 UID，
 * 接收端按 UID 对应的包名校验（系统进程或模块作用域包）；
 * 其它应用发来的广播直接丢弃（且不计入日志，避免被灌满）。
 *
 * 诊断模式关闭时直接丢弃批次：即使切换瞬间还有在途广播，
 * 也不会继续构建条目、投递落盘任务或产生文件写入。
 */
class LogIngestReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != LogExportProtocol.ACTION_LOG_BATCH) return
        if (!LogPolicy.shouldStore(VerboseLog.enabled)) return
        if (!isTrustedSender(this, context)) return
        val texts = intent.getStringArrayListExtra(LogExportProtocol.EXTRA_TEXTS) ?: return
        val priorities = intent.getIntArrayExtra(LogExportProtocol.EXTRA_PRIORITIES) ?: return
        val timestamps = intent.getLongArrayExtra(LogExportProtocol.EXTRA_TIMESTAMPS) ?: return
        val count =
            minOf(
                texts.size,
                priorities.size,
                timestamps.size,
                LogExportProtocol.MAX_BATCH_LINES,
            )
        if (count <= 0) return
        val process =
            LogExportProtocol.sanitizeProcess(
                intent.getStringExtra(LogExportProtocol.EXTRA_PROCESS),
            )
        val pid = intent.getIntExtra(LogExportProtocol.EXTRA_PID, 0)
        val entries = ArrayList<ModuleLogStore.Entry>(count)
        for (index in 0 until count) {
            val text = texts[index] ?: continue
            if (text.isEmpty()) continue
            entries +=
                ModuleLogStore.Entry(
                    timestamps[index],
                    priorities[index],
                    process,
                    pid,
                    text,
                )
        }
        if (entries.isEmpty()) return
        val pending = goAsync()
        try {
            ModuleLogStore.submitRemoteBatch(context.applicationContext ?: context, entries) {
                runCatching { pending.finish() }
            }
        } catch (_: Throwable) {
            runCatching { pending.finish() }
        }
    }

    private fun isTrustedSender(receiver: BroadcastReceiver, context: Context): Boolean {
        // 以 UID 为准校验（共享身份由系统背书），避免伪造包名绕过。
        val senderUid = runCatching { receiver.sentFromUid }.getOrNull() ?: -1
        if (senderUid < 0) return false
        if (senderUid == Process.SYSTEM_UID) return true
        val packages =
            runCatching { context.packageManager.getPackagesForUid(senderUid) }.getOrNull()
                ?: return false
        val trusted = LogExportProtocol.trustedSenderPackages(scopePackages(context))
        return packages.any { it in trusted }
    }

    /** 框架探测到的已授权作用域包名（含当前已加载模块的运行作用域）；未绑定为空，由静态兜底覆盖已知作用域。 */
    private fun scopePackages(context: Context): Set<String> {
        val app = context.applicationContext as? FreeApplication ?: return emptySet()
        return runCatching {
                val state = app.frameworkConnectionRepository.state.value
                state.moduleScopes + state.runningScopePackages
            }
            .getOrDefault(emptySet())
    }
}
