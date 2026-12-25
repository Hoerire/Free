package io.github.hoerire.free.log

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle

/**
 * 系统侧进程把日志交给应用进程落盘的第二个入口（ContentProvider 调用）。
 *
 * 诊断日志原本经显式广播送到 [LogIngestReceiver]；应用退到后台后，系统会对发给它的广播启用延迟投递
 * （ColorOS BroadcastQueue defer），日志在后台不再落盘。ContentProvider 调用是直接的 binder 调用，
 * 不受后台广播限制，系统侧优先走这里，失败再回退广播。
 * 只接受模块作用域进程（系统进程或模块作用域包）的调用，其它调用方直接拒绝。
 */
class LogIngestProvider : ContentProvider() {

    override fun onCreate(): Boolean = true

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? = null

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = 0

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        if (method != LogExportProtocol.METHOD_LOG_BATCH || extras == null) return null
        val context = context?.applicationContext ?: return null
        if (!LogIngestReceiver.isTrustedUid(context, Binder.getCallingUid())) return null
        // accepted 如实反映应用侧是否已接收：诊断模式尚未在应用进程生效（刚启动、配置未就绪）时
        // 返回 false，发送方保留队列稍后重试；此前一律返回 true 后再在 ingest 里丢弃，
        // 会把应用进程启动窗口内的首批日志（含一次性诊断行）当成已送达而丢失。
        val accepted = LogIngestReceiver.ingest(context, extras)
        return Bundle().apply { putBoolean(LogExportProtocol.KEY_ACCEPTED, accepted) }
    }
}
