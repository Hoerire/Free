package io.github.hoerire.free.hook

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.provider.DocumentsContract
import io.github.hoerire.free.config.KnownPackages
import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.log.ModuleLog
import java.io.File
import io.github.hoerire.free.runtime.FileUriLaunch
import io.github.hoerire.free.runtime.OemReflection

/**
 * system_server 侧代发 MT 路径跳转。
 *
 * SystemUI 直接发送 file:// Intent 会被 StrictMode 的 FileUriExposedException 拦截；
 * MT 仅在收到 file:// 时才跳转并高亮选中目标文件。system_server 进程不启用
 * 该应用级限制，由其代发可使 MT 定位并选中文件；失败时退回目录 tree URI。
 */
internal class MtPathLaunchRelay {
    private val handler = Handler(Looper.getMainLooper())

    fun install() {
        handler.post { register(0) }
    }

    private fun register(attempt: Int) {
        val context = OemReflection.systemContext()
        if (context == null) {
            if (attempt < MAX_REGISTER_ATTEMPTS) {
                handler.postDelayed({ register(attempt + 1) }, REGISTER_RETRY_MS)
            }
            return
        }
        val receiver =
            object : BroadcastReceiver() {
                override fun onReceive(receiverContext: Context?, intent: Intent?) {
                    if (intent?.action != ModulePreferences.ACTION_MT_OPEN_PATH) return
                    if (!isTrustedSender(context, this)) {
                        ModuleLog.info(
                            "MT_PATH_RELAY_UNTRUSTED_uid" +
                                runCatching { sentFromUid }.getOrDefault(Int.MIN_VALUE),
                        )
                        return
                    }
                    val packageName =
                        intent.getStringExtra(ModulePreferences.EXTRA_MT_PACKAGE)
                            ?.takeIf { it.isNotBlank() } ?: return
                    val path =
                        intent.getStringExtra(ModulePreferences.EXTRA_MT_FILE_PATH)
                            ?.takeIf { it.isNotBlank() } ?: return
                    handler.post { launch(context, packageName, path) }
                }
            }
        try {
            context.registerReceiver(
                receiver,
                IntentFilter(ModulePreferences.ACTION_MT_OPEN_PATH),
                Context.RECEIVER_EXPORTED,
            )
            ModuleLog.info("MT_PATH_RELAY_READY")
        } catch (error: Throwable) {
            ModuleLog.warn("MT_PATH_RELAY_REGISTER_FAILED", error)
        }
    }

    private fun isTrustedSender(context: Context, receiver: BroadcastReceiver): Boolean {
        val uid = runCatching { receiver.sentFromUid }.getOrNull() ?: return false
        if (uid == Process.SYSTEM_UID) return true
        val packages =
            runCatching { context.packageManager.getPackagesForUid(uid) }.getOrNull()
                ?: return false
        return packages.any { it == KnownPackages.SYSTEM_UI || it == KnownPackages.MODULE }
    }

    private fun launch(context: Context, packageName: String, path: String) {
        val file = File(path)
        val fileIntent =
            Intent(Intent.ACTION_VIEW).apply {
                setClassName(packageName, MT_MAIN_ACTIVITY)
                setData(Uri.fromFile(file))
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        if (tryStartFileUri(context, fileIntent, "file " + path)) return

        val directory = file.parentFile ?: file
        val directoryIntent =
            Intent(Intent.ACTION_VIEW).apply {
                setClassName(packageName, MT_MAIN_ACTIVITY)
                setData(directoryTreeUri(directory))
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        if (tryStart(context, directoryIntent, "dir " + directory.absolutePath)) return

        try {
            val launch = context.packageManager.getLaunchIntentForPackage(packageName) ?: return
            context.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (error: Throwable) {
            ModuleLog.warn("MT_PATH_RELAY_MAIN_FAILED", error)
        }
    }

    /** system_server 自身 startActivity(file://) 同样会被 StrictMode 拦截，交由 [FileUriLaunch] 绕开。 */
    private fun tryStartFileUri(context: Context, intent: Intent, label: String): Boolean =
        try {
            FileUriLaunch.start(context, intent)
            ModuleLog.info("MT_PATH_RELAY_OK_" + label)
            true
        } catch (error: Throwable) {
            ModuleLog.warn("MT_PATH_RELAY_FAILED_" + label, error)
            false
        }

    private fun tryStart(context: Context, intent: Intent, label: String): Boolean =
        try {
            context.startActivity(intent)
            ModuleLog.info("MT_PATH_RELAY_OK_" + label)
            true
        } catch (error: Throwable) {
            ModuleLog.warn("MT_PATH_RELAY_FAILED_" + label, error)
            false
        }

    private fun directoryTreeUri(directory: File): Uri {
        val root = runCatching { Environment.getExternalStorageDirectory() }.getOrNull()
        if (root != null) {
            val relative = runCatching { directory.relativeTo(root) }.getOrNull()
            if (relative != null && !relative.path.startsWith("..")) {
                val path = relative.invariantSeparatorsPath.ifEmpty { "." }
                return DocumentsContract.buildTreeDocumentUri(
                    EXTERNAL_STORAGE_AUTHORITY,
                    "primary:" + path,
                )
            }
        }
        return Uri.fromFile(directory)
    }

    private companion object {
        const val MT_MAIN_ACTIVITY = "bin.mt.plus.Main"
        const val EXTERNAL_STORAGE_AUTHORITY = "com.android.externalstorage.documents"
        const val REGISTER_RETRY_MS = 200L
        const val MAX_REGISTER_ATTEMPTS = 100
    }
}
