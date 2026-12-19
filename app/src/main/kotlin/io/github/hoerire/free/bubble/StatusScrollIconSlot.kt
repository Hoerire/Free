package io.github.hoerire.free.bubble

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.service.notification.StatusBarNotification
import io.github.hoerire.free.config.StatusTickerIconMode
import io.github.hoerire.free.logic.StatusScrollForeground
import io.github.hoerire.free.logic.StatusScrollGeometry
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.platform.coloros.ColorOsPlatform
import io.github.hoerire.free.runtime.NotificationIconMonoBridge

/** 图标位图的最终栅格分辨率（像素）：绘制时再缩到行高。 */
private const val ICON_RASTER_PX = 72

/**
 * 滚动通知左侧的图标位：保存当前图标与样式，并产出要交给滚动通知绘制的位图。
 *
 * 单色模式经 [NotificationIconMonoBridge] 复用 NotificationIconMonoHook.renderMonoIcon，
 * 与状态栏通知图标共用同一条渲染链路（应用图标唯一来源、包名适配、方块拦截、
 * 3× 超采样加预乘下采样，再栅格化到 [ICON_RASTER_PX]）。
 * 单色取图与「通知图标」的开关无关：那边关掉，这里照样出单色；图标槽的栅格尺寸、
 * 前景色与布局仍由滚动通知自己决定。
 * 「跟随系统」直接栅格化通知自带图标，保持样式开关的语义不变。
 *
 * @param foreground 文字与单色图标共用的前景色。
 * @param clockColor 诊断日志用的时钟文字色。
 * @param nightMode 诊断日志用的系统夜间模式。
 * @param onBitmap 位图产出后交回滚动通知；没有图标时收到 null。
 */
internal class StatusScrollIconSlot(
    private val context: Context,
    private val foreground: () -> Int,
    private val clockColor: () -> Int,
    private val nightMode: () -> Boolean,
    private val onBitmap: (Bitmap?) -> Unit,
) {
    /** 当前图标及其来源。 */
    data class Source(
        val drawable: Drawable?,
        val mode: StatusTickerIconMode,
        /** 图标所属包名：单色取图要用它找自适应图标的前景层。 */
        val pkg: String?,
        /** 图标来源通知：单色渲染优先从它解析 smallIcon。 */
        val notification: StatusBarNotification?,
    )

    private var drawable: Drawable? = null

    /** 这条图标的样式：跟随系统 / 单色 / 跟随主题（后两者都走「通知图标」的取图）。 */
    private var mode: StatusTickerIconMode = StatusTickerIconMode.FollowSystem
    private var pkg: String? = null
    private var notification: StatusBarNotification? = null

    /** 当前位图用的上色；换色后必须重新出图（[StatusScrollForeground.UNSET] 表示未上色）。 */
    private var tint = StatusScrollForeground.UNSET

    /** 当前图标与来源。 */
    fun source(): Source = Source(drawable, mode, pkg, notification)

    /** 换上通知自带的图标；没有图标时滚动通知不画图标。 */
    fun bind(
        icon: Drawable?,
        iconMode: StatusTickerIconMode,
        pkg: String?,
        notification: StatusBarNotification?,
    ) {
        drawable = icon
        mode = iconMode
        this.pkg = pkg
        this.notification = notification
        onBitmap(icon?.let { bitmapForIcon(it, iconMode, pkg, notification) })
    }

    /** 清空当前图标与通知来源；样式与包名保留。 */
    fun clear() {
        drawable = null
        notification = null
        tint = StatusScrollForeground.UNSET
    }

    /**
     * 单色图标按当前前景色重新上色；颜色未变时不重出位图。
     *
     * 状态栏每帧都会走一次 preDraw，每次都重出位图会明显吃掉滚动帧率，
     * 因此记住当前位图用的颜色，相同就不重出。
     */
    fun refreshTinted() {
        if (mode == StatusTickerIconMode.FollowSystem) return
        val source = drawable ?: return
        if (foreground() == tint) return
        onBitmap(bitmapForIcon(source, mode, pkg, notification))
    }

    /**
     * 图标样式切换（跟随系统 ⇄ 单色）：立刻按新样式重出当前图标。
     *
     * 颜色与字体没变时 preDraw 不会触发重出位图，因此这里必须主动重算一次。
     */
    fun updateMode(iconMode: StatusTickerIconMode, hasText: Boolean) {
        if (mode == iconMode) return
        mode = iconMode
        tint = StatusScrollForeground.UNSET
        if (!hasText) return
        val source = drawable ?: return
        onBitmap(bitmapForIcon(source, iconMode, pkg, notification))
    }

    /**
     * 图标 → 位图。取图失败（例如宿主里没有单色渲染器）就退回原图，
     * 不让滚动通知因为一个图标空掉。
     */
    private fun bitmapForIcon(
        source: Drawable,
        iconMode: StatusTickerIconMode,
        pkg: String?,
        notification: StatusBarNotification?,
    ): Bitmap {
        if (iconMode != StatusTickerIconMode.FollowSystem &&
            ColorOsPlatform.isMonoIconSupported
        ) {
            val tint = foreground()
            val renderer = NotificationIconMonoBridge.access
            if (renderer != null) {
                val rendered =
                    runCatching {
                        renderer.renderMonoIcon(
                            context,
                            source,
                            pkg,
                            tint,
                            ICON_RASTER_PX,
                            notification = notification,
                        )
                    }.getOrNull()
                if (rendered != null) {
                    this.tint = tint
                    ModuleLog.debug("BubbleNotify") {
                        "STATUS_TICKER_ICON pkg=" + pkg +
                            " tint=#" + Integer.toHexString(tint) +
                            " clock=#" + Integer.toHexString(clockColor()) +
                            " bar=#" + Integer.toHexString(
                            NotificationIconMonoBridge.access
                                ?.lastStatusBarColor ?: 0,
                        ) +
                            " night=" + nightMode()
                    }
                    return rendered
                }
            }
        }
        // 退回原图（没有单色上色可言）：记成无效色，前景色一变就再试一次单色取图。
        tint = StatusScrollForeground.UNSET
        return rasterizeIcon(source)
    }

    /** 通知图标 → 小位图（按最长边等比铺满，绘制时再按行高缩放）。 */
    private fun rasterizeIcon(source: Drawable): Bitmap {
        val size = ICON_RASTER_PX
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val oldBounds = source.copyBounds()
        val fit =
            StatusScrollGeometry.fitIcon(
                intrinsicWidth = source.intrinsicWidth,
                intrinsicHeight = source.intrinsicHeight,
                size = size,
            )
        // 「跟随系统」得到的是应用自身的方形图标：状态栏中的方角块过于突兀，
        // 按自适应图标的圆角比例裁剪。单色剪影本身透明，裁剪后不变。
        val clip = Path()
        clip.addRoundRect(
            RectF(
                fit.left.toFloat(),
                fit.top.toFloat(),
                (fit.left + fit.width).toFloat(),
                (fit.top + fit.height).toFloat(),
            ),
            fit.cornerRadius,
            fit.cornerRadius,
            Path.Direction.CW,
        )
        val checkpoint = canvas.save()
        runCatching {
            canvas.clipPath(clip)
            source.setBounds(fit.left, fit.top, fit.left + fit.width, fit.top + fit.height)
            source.draw(canvas)
        }
        canvas.restoreToCount(checkpoint)
        source.bounds = oldBounds
        return bitmap
    }
}
