package io.github.hoerire.free.runtime

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.Drawable

/**
 * 通知图标单色渲染在 SystemUI 进程内的桥接点。
 *
 * 单色渲染由 hook/NotificationIconMonoHook 安装后在这里登记；滚动通知（bubble/）与状态栏
 * 通知图标同处 SystemUI 进程，经本对象取用同一条渲染链路与状态栏图标色，不反向引用 hook/。
 * 未登记（未安装或 ROM 不支持）时调用方取到 null，保持原有回退。
 */
internal interface NotificationIconMonoAccess {
    /** 状态栏最近一次下发的通知图标色；尚未下发时为 MonoIconViewRules.COLOR_UNSET。 */
    val lastStatusBarColor: Int

    /** 单色图标的唯一渲染入口，参数与委托说明见 NotificationIconMonoRenderer.renderMonoIcon。 */
    fun renderMonoIcon(
        context: Context,
        source: Drawable?,
        pkg: String?,
        color: Int,
        canvas: Int,
        targetHeight: Int = 0,
        notification: Any? = null,
    ): Bitmap?
}

internal object NotificationIconMonoBridge {
    /** 已安装的单色图标入口；未安装或安装跳过时为 null。 */
    @Volatile
    var access: NotificationIconMonoAccess? = null
        private set

    fun register(access: NotificationIconMonoAccess) {
        this.access = access
    }
}
