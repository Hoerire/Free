package io.github.hoerire.free.bubble

import android.content.Context
import android.graphics.drawable.Drawable
import android.service.notification.StatusBarNotification
import io.github.hoerire.free.logic.TickerAdmission

/**
 * 滚动通知对宿主通知的读取：通知自带的图标、常驻标志与音乐特征。
 *
 * 读取结果以 Drawable、布尔值交给调用方；是否算常驻通知由 logic/TickerAdmission 判定。
 * 系统界面进程内读取通知的 extras 可能抛出异常，取不到的值一律按「没有」处理，不影响普通通知。
 */
internal class StatusTickerNotificationReader(private val context: Context) {

    /**
     * 通知自带的 smallIcon：与状态栏的通知图标同源。
     *
     * 优先在通知所属包的上下文里加载资源图标，避免宿主主题错配；取不到返回 null。
     */
    fun smallIconOf(sbn: StatusBarNotification): Drawable? =
        runCatching {
            val notification = sbn.notification ?: return@runCatching null
            val icon = notification.smallIcon ?: return@runCatching null
            val packageName = sbn.packageName?.takeIf { it.isNotEmpty() }
            val packageContext =
                packageName?.let { pkg ->
                    runCatching { context.createPackageContext(pkg, 0) }.getOrNull()
                } ?: context
            icon.loadDrawable(packageContext)
        }.getOrNull()

    /**
     * 常驻通知：ONGOING、NO_CLEAR（ColorOS 的「不可清除」）、前台服务三种都算。
     *
     * 只识别 ONGOING 会漏掉前台服务通知；这类通知同样每秒刷新进度。
     */
    fun isPersistent(sbn: StatusBarNotification): Boolean =
        TickerAdmission.isPersistent(
            isOngoing = sbn.isOngoing,
            flags = { sbn.notification?.flags ?: 0 },
        )

    /**
     * 音乐播放器通知的识别：系统语义优先，包名兜底。
     *
     * 系统界面进程内能取到的 Notification 字段有 category=transport、extras 中的 MediaStyle 模板
     * 与 mediaSession token。识别不出时返回 false，不影响普通通知。
     */
    fun isMusic(sbn: StatusBarNotification): Boolean {
        val notification = sbn.notification ?: return false
        val extras = runCatching { notification.extras }.getOrNull()
        val template = runCatching { extras?.getString("android.template") }.getOrNull()
        val hasMediaSession =
            runCatching { extras?.containsKey("android.mediaSession") == true }.getOrDefault(false)
        val category = runCatching { notification.category }.getOrNull()
        return MusicNotificationPolicy.isMusic(
            packageName = sbn.packageName,
            category = category,
            template = template,
            hasMediaSession = hasMediaSession,
        )
    }
}
