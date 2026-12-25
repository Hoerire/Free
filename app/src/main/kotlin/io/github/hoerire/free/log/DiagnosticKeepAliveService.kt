package io.github.hoerire.free.log

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import io.github.hoerire.free.R

/**
 * 诊断模式运行期间的前台服务。
 *
 * 宿主进程的日志经广播交给应用进程落盘；应用进程退到后台后被系统冻结或结束时就收不到日志。
 * 诊断模式开启期间以最低打扰的常驻通知保持应用进程存活，日志得以持续落盘；
 * 诊断模式关闭即停止，平时不运行、不显示任何通知。
 */
internal class DiagnosticKeepAliveService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        startForegroundInternal()
        ModuleLog.infoOnce("DIAG_KEEPALIVE_ON")
        return START_STICKY
    }

    private fun startForegroundInternal() {
        ensureChannel(this)
        val notification: Notification =
            Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_log)
                .setContentTitle(getString(R.string.diagnostic_keep_alive_title))
                .setContentText(getString(R.string.diagnostic_keep_alive_text))
                .setOngoing(true)
                .setShowWhen(false)
                .setCategory(Notification.CATEGORY_SERVICE)
                .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    companion object {
        private const val CHANNEL_ID = "diagnostic_keep_alive"
        private const val NOTIFICATION_ID = 0x4652

        private const val ACTION_STOP = "io.github.hoerire.free.action.DIAGNOSTIC_KEEP_ALIVE_STOP"

        /** 通知渠道只建一次：最低重要级别，不发声、不弹横幅、不出现在锁屏。 */
        private fun ensureChannel(context: Context) {
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            if (manager.getNotificationChannel(CHANNEL_ID) != null) return
            val channel =
                NotificationChannel(
                    CHANNEL_ID,
                    context.getString(R.string.diagnostic_keep_alive_channel),
                    NotificationManager.IMPORTANCE_MIN,
                )
            channel.setShowBadge(false)
            channel.enableVibration(false)
            channel.setSound(null, null)
            channel.lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            runCatching { manager.createNotificationChannel(channel) }
        }

        /** 诊断模式开启时启动：已在运行时不重复启动。 */
        fun start(context: Context) {
            val appContext = context.applicationContext ?: context
            runCatching {
                    appContext.startForegroundService(
                        Intent(appContext, DiagnosticKeepAliveService::class.java)
                    )
                }
                .onFailure { ModuleLog.warn("DIAG_KEEPALIVE_START_FAILED", it) }
        }

        /** 诊断模式关闭时停止，常驻通知随之消失；未在运行时不做任何事。 */
        fun stop(context: Context) {
            val appContext = context.applicationContext ?: context
            runCatching {
                    appContext.stopService(Intent(appContext, DiagnosticKeepAliveService::class.java))
                }
                .onFailure { ModuleLog.warn("DIAG_KEEPALIVE_STOP_FAILED", it) }
        }
    }
}
