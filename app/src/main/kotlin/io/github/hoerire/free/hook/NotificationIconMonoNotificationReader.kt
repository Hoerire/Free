package io.github.hoerire.free.hook

import android.content.Context
import android.graphics.drawable.Drawable
import android.view.View

/**
 * 通知对象（StatusBarNotification / Notification）与图标视图的反射读取。
 *
 * 读取范围只有单色化需要的字段：包名、通知自带的 smallIcon、手绘字形表识别特例所需的
 * category / tag / channel，以及图标视图里绑定的通知对象。不读取通知正文与标题。
 * 反射取值用于兼容不同 Android 版本与厂商实现；任一步失败返回 null，由调用方决定降级。
 */
internal object NotificationIconMonoNotificationReader {

    /**
     * 图标视图上绑定的 StatusBarNotification（可能为 null）。
     *
     * 沿视图类的继承链查找类型为 StatusBarNotification 的字段并取值。
     */
    fun of(view: View): Any? {
        var type: Class<*>? = view.javaClass
        while (type != null && type != View::class.java) {
            for (field in runCatching { type.declaredFields }.getOrDefault(emptyArray())) {
                if (field.type.name == "android.service.notification.StatusBarNotification") {
                    field.apply { isAccessible = true }
                    val value = runCatching { field.get(view) }.getOrNull()
                    if (value != null) return value
                }
            }
            type = type.superclass
        }
        return null
    }

    /** 反射调用无参方法取非空字符串；对象为空、方法不存在或结果为空串时返回 null。 */
    fun string(target: Any?, method: String): String? =
        runCatching {
            target?.javaClass?.getMethod(method)?.invoke(target) as? String
        }.getOrNull()?.takeIf { it.isNotEmpty() }

    /**
     * 从 StatusBarNotification 解析通知自带的 smallIcon drawable（状态栏 / 滚动通知 /
     * 息屏显示的系统 / Shell / 框架通知路径共用）。取不到返回 null，调用方保留原图标。
     */
    fun smallIconDrawable(context: Context, sbn: Any?): Drawable? =
        runCatching {
            val notification =
                sbn?.javaClass?.getMethod("getNotification")?.invoke(sbn)
                    ?: return@runCatching null
            val icon =
                notification.javaClass.getMethod("getSmallIcon")?.invoke(notification)
                    as? android.graphics.drawable.Icon ?: return@runCatching null
            // 与滚动通知一致：优先在通知所属包自己的上下文里加载资源图标，
            // 避免宿主（SystemUI）上下文解析到错误的主题 / 资源。
            val packageName =
                runCatching {
                    sbn.javaClass.getMethod("getPackageName").invoke(sbn) as? String
                }.getOrNull()?.takeIf { it.isNotEmpty() }
            val packageContext =
                packageName?.let { pkg ->
                    runCatching { context.createPackageContext(pkg, 0) }.getOrNull()
                } ?: context
            icon.loadDrawable(packageContext)
        }.getOrNull()

    /**
     * 从 StatusBarNotification 取通知 override 识别用的 category / tag / channel。
     *
     * 只供 [NotificationIconOverrides.pathFor] 判断未接来电 / 软件更新特例，不读取通知正文、
     * 标题或 smallIcon。反射取值以兼容不同 Android 版本与厂商实现；拿不到的字段为 null。
     */
    fun overrideMeta(notification: Any?): Triple<String?, String?, String?> {
        if (notification == null) return Triple(null, null, null)
        val tag = string(notification, "getTag")
        val inner =
            runCatching {
                notification.javaClass.getMethod("getNotification").invoke(notification)
            }.getOrNull()
        val category =
            runCatching {
                inner?.javaClass?.getField("category")?.get(inner) as? String
            }.getOrNull()?.takeIf { it.isNotEmpty() }
        val channel = string(inner, "getChannelId")
        return Triple(category, tag, channel)
    }
}
