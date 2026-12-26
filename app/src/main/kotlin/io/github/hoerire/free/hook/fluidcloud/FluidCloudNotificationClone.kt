package io.github.hoerire.free.hook.fluidcloud

import android.app.Notification
import android.graphics.drawable.Icon
import android.os.Bundle
import android.os.Parcel
import android.service.notification.StatusBarNotification
import io.github.hoerire.free.logic.fluidcloud.FluidCloudCapsuleText

/**
 * 通知副本：喂给原生解析器的 [StatusBarNotification] 必须与通知栏里的原对象分开。
 *
 * 原生模型（扁平化 `r8.ix0` / legacy `notification.origin.d`）的 `getExtras()` 从
 * `notification.extras["oplus_small_icon"]`（一个 [Icon]）
 * 读取胶囊左侧图标，取不到才退回通知自带的 smallIcon。我们把图标放进**副本**的 extras，
 * 原通知对象不受影响，通知栏图标也不会被改写。
 *
 * [StatusBarNotification.clone] 是浅拷贝（Notification 与 extras 仍是同一对象），所以这里经
 * Parcel 往返做深拷贝：与跨进程传递同一条路径，overrideGroupKey、instanceId 等字段一并保留。
 *
 * 胶囊文字也只写在副本上：原生胶囊的右组只读 android.title，正文从不显示。这里把标题（发送者）与
 * 正文整理成一行（[FluidCloudCapsuleText]），写入副本的 android.shortCriticalText（原生胶囊优先显示它）。
 * 发送者与正文合在一行：胶囊里图标与文字连续排列，
 * 由 [FluidCloudCapsuleLayoutHook] 把这一行排成「图标 + 整行文字」。
 */
internal object FluidCloudNotificationClone {
    /** ColorOS 原生解析器读取胶囊图标的 extras 键（插件 dex 内已核实存在）。 */
    const val EXTRA_SMALL_ICON = "oplus_small_icon"

    /**
     * 原生胶囊优先显示的短文本所在的 extras 键（本机 framework：Notification.getShortCriticalText()
     * 读的就是它）。
     */
    const val EXTRA_SHORT_CRITICAL_TEXT = "android.shortCriticalText"

    /**
     * 深拷贝一条通知，在副本的 extras 里放入胶囊图标与胶囊文字。
     *
     * 任一步失败都返回 null，由调用方跳过这一条（原通知保持原样）；不向宿主抛异常。
     * 胶囊文字整理失败不影响副本本身，只是这一条按原生方式显示。
     *
     * @param monochromeIcon 图标是否为模块生成的单色字形（透明底 + 单色字形）；随文字一起登记到
     *   [FluidCloudCapsuleLayoutHook.publish]，供布局钩子决定图标要不要套状态栏前景色滤镜。
     */
    fun withCapsuleIcon(
        sbn: StatusBarNotification,
        icon: Icon?,
        monochromeIcon: Boolean = false,
    ): StatusBarNotification? =
        runCatching {
            val parcel = Parcel.obtain()
            try {
                sbn.writeToParcel(parcel, 0)
                parcel.setDataPosition(0)
                val copy = StatusBarNotification(parcel)
                val notification = copy.notification
                if (notification != null) {
                    val extras = notification.extras ?: Bundle().also { notification.extras = it }
                    if (icon != null) {
                        extras.putParcelable(EXTRA_SMALL_ICON, icon)
                    }
                    runCatching { writeCapsuleText(sbn.key, extras, monochromeIcon) }
                }
                copy
            } finally {
                parcel.recycle()
            }
        }.getOrNull()

    /**
     * 把整理好的胶囊文字写进副本。
     *
     * 发送者与正文总是合成一行。不截断、不加省略号，放不下的文字交给跑马灯滚动。
     */
    private fun writeCapsuleText(key: String?, extras: Bundle, monochromeIcon: Boolean) {
        if (key == null) return
        val text = capsuleTextOf(extras)
        val published =
            if (text == null) {
                null
            } else {
                // 登记表只用来识别本模块发布的胶囊；不设发送者，布局钩子把图标与整行文字排成连续的一行。
                FluidCloudCapsuleText.CapsuleText(sender = null, body = text.joined)
            }
        FluidCloudCapsuleLayoutHook.publish(key, published, monochromeIcon)
        if (published != null) extras.putString(EXTRA_SHORT_CRITICAL_TEXT, published.body)
    }

    /**
     * 一条通知对应的胶囊文字；原生另有安排时返回 null，不改动它：
     * 带实时计时的通知（胶囊显示计时），以及应用自己已经指定了短文本的通知。
     */
    private fun capsuleTextOf(extras: Bundle): FluidCloudCapsuleText.CapsuleText? =
        runCatching {
            val appOwnsCompactText = !extras.getString(EXTRA_SHORT_CRITICAL_TEXT).isNullOrBlank()
            if (extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER) || appOwnsCompactText) {
                null
            } else {
                FluidCloudCapsuleText.compose(
                    title = extras.getCharSequence(Notification.EXTRA_TITLE),
                    text = extras.getCharSequence(Notification.EXTRA_TEXT),
                )
            }
        }.getOrNull()
}
