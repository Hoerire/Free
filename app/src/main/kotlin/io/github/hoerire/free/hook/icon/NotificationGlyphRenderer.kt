package io.github.hoerire.free.hook.icon

import android.app.Notification
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.graphics.drawable.Icon
import android.service.notification.StatusBarNotification
import io.github.hoerire.free.bubble.coordinator.BubblePayloadFactory
import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.config.StatusTickerIconMode
import io.github.hoerire.free.logic.icon.NotificationGlyphSource
import io.github.hoerire.free.logic.icon.NotificationGlyphSource.Origin
import io.github.hoerire.free.logic.ticker.StatusScrollGeometry
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.platform.coloros.core.ColorOsPlatform
import io.github.hoerire.free.runtime.NotificationIconMonoBridge
import java.util.concurrent.ConcurrentHashMap

/**
 * 流体云胶囊左侧图标的同源入口：按滚动通知同一套规则取图，产出厂商胶囊解析器能读的 [Icon]。
 *
 * 厂商胶囊模型（插件 r8.ix0）优先读通知 extras 里的 `oplus_small_icon`（Icon），没有才用
 * notification.getSmallIcon()。钩子层把本入口的返回值放进该键即可；解析、模板与裁切仍由插件完成。
 *
 * 取图与出图规则都在 [NotificationGlyphSource]（与滚动通知共用），这里只做加载与产出：
 * 1. 通知自带的 smallIcon 优先（先在通知所属包的上下文里试加载，确认可用），取不到才退回气泡
 *    payload 的图标（头像 → 通知小图标 → 应用图标，与滚动通知的备用图标完全一致）；
 * 2. 跟随系统：smallIcon 直接交出系统原生的 Icon（插件按自己的方式加载、裁切，不栅格化以免掉分辨率），
 *    备用图标才按滚动通知的圆角比例栅格化成位图；
 * 3. 单色：经 [NotificationIconMonoBridge] 复用滚动通知同一条单色渲染链路出位图，再
 *    Icon.createWithBitmap；单色渲染器缺席或没出图时退回第 2 条，不让胶囊图标空掉。
 *
 * 不看流体云自己的开关：是否渲染由钩子层决定，样式只跟随快照里的「通知图标 → 图标样式」。
 * 任何失败都返回 null 并记 [CODE_FAILED]，调用方保留厂商原生图标即可。
 */
internal object NotificationGlyphRenderer {

    /** 通知没有 smallIcon 且备用图标也取不到：没有图标可交。 */
    const val CODE_NONE = "FLUID_CLOUD_GLYPH_NONE"

    /** 单色取图失败（渲染器没登记或返回 null），已退回原图。 */
    const val CODE_MONO_FALLBACK = "FLUID_CLOUD_GLYPH_MONO_FALLBACK"

    /** 取图过程抛异常，已返回 null。 */
    const val CODE_FAILED = "FLUID_CLOUD_GLYPH_FAILED"

    /** 已记录过取图失败的应用包名：同一应用只告警一次，进度类通知的刷新风暴不至于刷屏。 */
    private val failedPackages = ConcurrentHashMap.newKeySet<String>()

    /**
     * 渲染胶囊图标；单色颜色默认为白色。
     *
     * 流体云胶囊的底色是深色（浅色与深色模式下都是），单色字形若沿用状态栏图标色会在胶囊上发黑、看不清，
     * 因此胶囊固定用白色字形；胶囊底色若随主题变化，改调带 monoTint 的重载。
     *
     * @return 交给 extras["oplus_small_icon"] 的 Icon；没有任何可用图标或出错时为 null。
     */
    fun render(
        context: Context,
        sbn: StatusBarNotification,
        snapshot: ModuleSettingsSnapshot,
    ): Icon? = render(context, sbn, snapshot, Color.WHITE)

    /**
     * 同 [render]，但单色颜色由调用方指定。
     *
     * 胶囊底色与状态栏不同色时（例如深色胶囊配白色字形），钩子层按实际前景色传入即可，
     * 取图与回退顺序不变。
     */
    fun render(
        context: Context,
        sbn: StatusBarNotification,
        snapshot: ModuleSettingsSnapshot,
        monoTint: Int,
    ): Icon? =
        runCatching {
            build(
                context = context,
                sbn = sbn,
                configuredMode = snapshot.notificationIconStyleEffective,
                monoTint = monoTint,
            )
        }.getOrElse { caught ->
            val key = sbn.packageName?.takeIf { it.isNotEmpty() } ?: "?"
            if (failedPackages.add(key)) ModuleLog.warn(CODE_FAILED, caught)
            null
        }

    private fun build(
        context: Context,
        sbn: StatusBarNotification,
        configuredMode: StatusTickerIconMode,
        monoTint: Int,
    ): Icon? {
        // 通知对象或图标都取不到按「没有图标」处理，不算失败。
        val notification =
            sbn.notification ?: run {
                ModuleLog.info(CODE_NONE)
                return null
            }
        val monoSupported = ColorOsPlatform.isMonoIconSupported
        val canvas = canvasPx(context)
        val picked =
            NotificationGlyphSource.pick<Drawable>(
                smallIcon = { NotificationIconMonoNotificationReader.smallIconDrawable(context, sbn) },
                fallbackIcon = { fallbackIcon(context, sbn) },
            )
        val source = picked.icon ?: run {
            ModuleLog.info(CODE_NONE)
            return null
        }
        val mode = NotificationGlyphSource.effectiveMode(configuredMode, monoSupported)
        val renderer = NotificationIconMonoBridge.access
        if (NotificationGlyphSource.wantsMonochrome(mode, monoSupported) && renderer != null) {
            val mono =
                runCatching {
                    renderer.renderMonoIcon(
                        context = context,
                        source = source,
                        pkg = sbn.packageName,
                        color = monoTint,
                        canvas = canvas,
                        notification = sbn,
                    )
                }.getOrNull()
            if (mono != null) return Icon.createWithBitmap(mono)
            ModuleLog.info(CODE_MONO_FALLBACK)
        }
        return originalIcon(notification, picked, canvas)
    }

    /** 备用图标：与滚动通知同源的气泡 payload.icon（头像 → 通知小图标 → 应用图标）。 */
    private fun fallbackIcon(context: Context, sbn: StatusBarNotification): Drawable? =
        runCatching { BubblePayloadFactory(context).build(sbn).icon }.getOrNull()

    /**
     * 跟随系统（或单色回退）时的图标。
     *
     * smallIcon 交出系统原生的 [Icon]：刚才已确认它能加载，插件用自己的上下文再加载一次即可，
     * 不栅格化以免掉分辨率，也与厂商原生胶囊读到的 notification.getSmallIcon() 完全一致。
     * 备用图标没有现成的 Icon，按滚动通知的圆角比例栅格化成位图。
     */
    private fun originalIcon(
        notification: Notification,
        picked: NotificationGlyphSource.Picked<Drawable>,
        canvas: Int,
    ): Icon? {
        if (picked.origin == Origin.SMALL_ICON) return notification.smallIcon
        val drawable = picked.icon ?: return null
        return Icon.createWithBitmap(rasterize(drawable, canvas))
    }

    private fun canvasPx(context: Context): Int =
        NotificationGlyphSource.capsuleRasterPx(context.resources.displayMetrics.density)

    /** 备用图标 → 方形位图（按最长边等比铺满，并按自适应图标的圆角比例裁切），与滚动通知同一几何。 */
    private fun rasterize(source: Drawable, size: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val oldBounds = source.copyBounds()
        val fit =
            StatusScrollGeometry.fitIcon(
                intrinsicWidth = source.intrinsicWidth,
                intrinsicHeight = source.intrinsicHeight,
                size = size,
            )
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
