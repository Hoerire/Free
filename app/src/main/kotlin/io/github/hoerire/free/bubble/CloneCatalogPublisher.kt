package io.github.hoerire.free.bubble

import android.app.BroadcastOptions
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Process
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * SystemUI 侧的分身目录发布器。
 *
 * 应用打开气泡设置页时发出一条 request；此处扫描当前所有分身用户，将结果定向发回模块应用。
 * 与 [CloneCatalogRepository] 共用一套协议，但请求/应答两端都在模块侧自己的进程里，
 * 不经过 system_server，因此无需整机重启：安装模块后重启一次 SystemUI 即生效。
 */
internal class CloneCatalogPublisher(
    private val context: Context,
    private val logger: (code: String, throwable: Throwable?) -> Unit,
) {
    private val started = AtomicBoolean(false)
    private val executor =
        Executors.newSingleThreadExecutor { task -> Thread(task, "Free-BubbleClones") }
    private val scanner = CloneCatalogScanner(context, logger)

    private val receiver =
        object : BroadcastReceiver() {
            override fun onReceive(receiverContext: Context?, intent: Intent?) {
                if (intent?.action != CloneCatalogProtocol.ACTION_REQUEST) return
                // 仅接受模块应用（目录请求发起方）或系统进程的 UID：requester_package 字符串
                // 可伪造，单靠它任意应用可触发分身扫描。
                val senderUid = runCatching { sentFromUid }.getOrNull() ?: -1
                if (!isTrustedRequestSender(senderUid)) {
                    logger("BUBBLE_CLONE_REQUEST_FOREIGN_SENDER_$senderUid", null)
                    return
                }
                if (intent.getStringExtra(CloneCatalogProtocol.EXTRA_REQUESTER_PACKAGE) !=
                    CloneCatalogProtocol.MODULE_PACKAGE
                ) {
                    return
                }
                requestPublish()
            }
        }

    fun start() {
        if (!started.compareAndSet(false, true)) return
        runCatching {
            context.registerReceiver(
                receiver,
                IntentFilter(CloneCatalogProtocol.ACTION_REQUEST),
                Context.RECEIVER_EXPORTED,
            )
        }.onFailure { logger("BUBBLE_CLONE_RECEIVER_FAILED", it) }
        requestPublish()
    }

    private fun requestPublish() {
        executor.execute {
            runCatching { publish(scanner.scan()) }
                .onFailure { logger("BUBBLE_CLONE_SCAN_FAILED", it) }
        }
    }

    /** 发送方校验：模块应用（CloneCatalogRepository.refresh 所在进程）或系统进程；以 UID 为准。 */
    private fun isTrustedRequestSender(senderUid: Int): Boolean {
        if (senderUid < 0) return false
        if (senderUid == Process.SYSTEM_UID) return true
        val packages =
            runCatching { context.packageManager.getPackagesForUid(senderUid) }.getOrNull()
                ?: return false
        return packages.any { it == CloneCatalogProtocol.MODULE_PACKAGE }
    }

    private fun publish(entries: List<CloneApp>) {
        val intent =
            Intent(CloneCatalogProtocol.ACTION_CATALOG)
                .setPackage(CloneCatalogProtocol.MODULE_PACKAGE)
                .putStringArrayListExtra(
                    CloneCatalogProtocol.EXTRA_ENTRIES,
                    CloneCatalogProtocol.encode(entries),
                )
        // 公开发送方 UID：模块应用接收端据此只接受 SystemUI 的目录应答。
        val options = BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle()
        context.sendBroadcast(intent, null, options)
        logger("BUBBLE_CLONE_CATALOG_" + entries.size, null)
    }
}
