package io.github.hoerire.free.hook.icon

import android.app.Notification
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.Icon
import android.service.notification.StatusBarNotification
import io.github.hoerire.free.bubble.coordinator.BubblePayloadFactory
import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.config.StatusTickerIconMode
import io.github.hoerire.free.logic.icon.NotificationGlyphSource
import io.github.hoerire.free.logic.icon.NotificationGlyphSource.CapsuleGlyph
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
 * 1. 跟随系统（或 ROM 不支持单色）：与系统状态栏彩色通知图标同源——ColorOS 17 的
 *    `oplus_smallicon_use_app_icon=true` 表示状态栏显示彩色应用图标（此时 `oplus_small_icon` 常是
 *    应用前景/白色字形资源，不能用）；优先用应用本身的彩色图标（自适应图标自行合成背景+前景层，
 *    按系统状态栏同款约 22% 圆角方形裁切），只有未要求用应用图标、且 `oplus_small_icon` 确为完整
 *    彩色图标（不透明覆盖与彩度达标）时才用它，否则退备用图标（头像 → 通知小图标 → 应用图标）。
 *    不能把状态栏用的 notification.smallIcon（通常是纯白 alpha 蒙版）原样交给插件：插件 gv1.g 会把
 *    亮色/白色小图标配白色圆形底，纯白蒙版因此变成白底白点；也不能直接画 ColorOS 桌面形状图标
 *    （圆角约 29%，胶囊里像多边形）；
 * 2. 单色：先按小图标优先取图（先在通知所属包的上下文里试加载，取不到才退回备用图标），经
 *    [NotificationIconMonoBridge] 复用滚动通知同一条单色渲染链路出位图，再 Icon.createWithBitmap；
 *    单色渲染器缺席或没出图时**不回退彩色原图**：有来源图就用它的 alpha/对比轮廓染成单色字形，
 *    连来源图都没有就画中性单色占位字形（仍标 monochromeGlyph=true），保证单色模式始终是单色。
 * 3. 返回结果同时标明是否是模块生成的单色字形（[Rendered.monochromeGlyph]）：布局钩子只对单色字形
 *    套状态栏前景色滤镜，跟随系统的原色图标必须保留原色，否则会被 SRC_IN 压成实心圆点。
 *
 * 不看流体云自己的开关：是否渲染由钩子层决定，样式只跟随快照里的「通知图标 → 图标样式」。
 * 任何失败都返回 null 并记 [CODE_FAILED]，调用方保留厂商原生图标即可。
 */
internal object NotificationGlyphRenderer {

    /** 通知没有可用图标（或失败）：没有图标可交。 */
    const val CODE_NONE = "FLUID_CLOUD_GLYPH_NONE"

    /** 单色取图失败（渲染器没登记或返回 null），已改用单色兜底字形。 */
    const val CODE_MONO_FALLBACK = "FLUID_CLOUD_GLYPH_MONO_FALLBACK"

    /** 单色提取失败且没有任何来源图，已输出中性单色占位字形。 */
    const val CODE_MONO_PLACEHOLDER = "FLUID_CLOUD_GLYPH_MONO_PLACEHOLDER"

    /** 取图过程抛异常，已返回 null。 */
    const val CODE_FAILED = "FLUID_CLOUD_GLYPH_FAILED"

    /**
     * 渲染结果。
     *
     * @property icon 交给 extras["oplus_small_icon"] 的 Icon。
     * @property monochromeGlyph 图标是否为模块生成的单色字形（透明底 + 单色字形，可安全套前景色滤镜）；
     *   跟随系统出的原色图标为 false。
     */
    data class Rendered(
        val icon: Icon,
        val monochromeGlyph: Boolean,
    )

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
    ): Icon? = renderForCapsule(context, sbn, snapshot, monoTint)?.icon

    /**
     * 渲染胶囊图标并标出它是否是单色字形：布局钩子据此决定要不要套状态栏前景色滤镜
     * （只有单色字形才套，跟随系统的原色图标保留原色）。
     */
    fun renderForCapsule(
        context: Context,
        sbn: StatusBarNotification,
        snapshot: ModuleSettingsSnapshot,
        monoTint: Int = Color.WHITE,
    ): Rendered? =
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
    ): Rendered? {
        // 通知对象取不到按「没有图标」处理，不算失败。
        val notification =
            sbn.notification ?: run {
                ModuleLog.info(CODE_NONE)
                return null
            }
        val monoSupported = ColorOsPlatform.isMonoIconSupported
        val canvas = canvasPx(context)
        return when (NotificationGlyphSource.capsuleGlyph(configuredMode, monoSupported)) {
            CapsuleGlyph.ORIGINAL ->
                capsuleOriginalIcon(context, sbn, notification, canvas)
                    ?.let { Rendered(it, monochromeGlyph = false) }
            CapsuleGlyph.MONOCHROME ->
                monochromeIcon(context, sbn, configuredMode, monoSupported, monoTint, canvas)
        }
    }

    /**
     * 单色（配置为单色且 ROM 支持）时的图标。
     *
     * 取图顺序与滚动通知一致：通知自带的 smallIcon 优先（先在通知所属包上下文里试加载，确认可用），
     * 取不到才退回备用图标。经单色渲染器成功时直接用其结果；渲染器缺席或没出图时按
     * [NotificationGlyphSource.capsuleIconOutcome] 走单色兜底：有来源图就把它的 alpha/对比轮廓染成
     * 单色字形，完全没有来源图就画中性单色占位字形——两种情况都返回 monochromeGlyph=true，
     * 绝不在单色模式下回退彩色原图（[originalIcon] 只留给跟随系统/非单色路径）。
     */
    private fun monochromeIcon(
        context: Context,
        sbn: StatusBarNotification,
        configuredMode: StatusTickerIconMode,
        monoSupported: Boolean,
        monoTint: Int,
        canvas: Int,
    ): Rendered? {
        val picked =
            NotificationGlyphSource.pick<Drawable>(
                smallIcon = { NotificationIconMonoNotificationReader.smallIconDrawable(context, sbn) },
                fallbackIcon = { fallbackIcon(context, sbn) },
            )
        val source = picked.icon
        var mono: Bitmap? = null
        val renderer = NotificationIconMonoBridge.access
        if (source != null && renderer != null) {
            mono =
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
        }
        if (mono != null) return Rendered(Icon.createWithBitmap(mono), monochromeGlyph = true)
        ModuleLog.info(CODE_MONO_FALLBACK)
        val outcome =
            NotificationGlyphSource.capsuleIconOutcome(
                configuredMode = configuredMode,
                monoSupported = monoSupported,
                monoRendered = false,
                sourceAvailable = source != null,
            )
        val bitmap =
            if (outcome == NotificationGlyphSource.CapsuleIconOutcome.MONOCHROME_FALLBACK_SOURCE) {
                source?.let { monochromeFallbackBitmap(it, canvas, monoTint) }
            } else {
                null
            } ?: run {
                ModuleLog.info(CODE_MONO_PLACEHOLDER)
                placeholderMonochromeBitmap(canvas, monoTint)
            }
        return Rendered(Icon.createWithBitmap(bitmap), monochromeGlyph = true)
    }

    /**
     * 单色提取失败时的单色兜底：把来源图（通知小图标/备用图）转成单色字形位图。
     *
     * - 来源本身是透明底的单色蒙版（多数情况：白色/黑色小图标）→ 直接保留原 alpha 作为字形；
     * - 来源是不透明彩色底板图标 → 以边缘主色当底色，按与底色的色差提取图案轮廓；
     * - 都提不出可见轮廓时返回 null，由调用方改用中性单色占位。
     *
     * 结果以 [monoTint]（默认白色）上色、透明底，可交给布局钩子套前景色滤镜。
     */
    private fun monochromeFallbackBitmap(source: Drawable, size: Int, monoTint: Int): Bitmap? {
        if (size <= 0) return null
        val base = rasterize(source, size, cornerRatio = 0f)
        val pixels = IntArray(size * size)
        base.getPixels(pixels, 0, size, 0, 0, size, size)
        var opaque = 0
        var opaqueBrightness = 0.0
        var opaqueSaturation = 0.0
        for (pixel in pixels) {
            if (Color.alpha(pixel) <= 32) continue
            val r = Color.red(pixel)
            val g = Color.green(pixel)
            val b = Color.blue(pixel)
            val max = maxOf(r, g, b)
            val min = minOf(r, g, b)
            opaque++
            opaqueBrightness += (r * 299 + g * 587 + b * 114) / 255000.0
            opaqueSaturation += if (max == 0) 0.0 else (max - min) / max.toDouble()
        }
        if (opaque == 0) return null
        val brightness = opaqueBrightness / opaque
        val saturation = opaqueSaturation / opaque
        val looksLikeAlphaMask =
            saturation < 0.18 && (brightness > 0.55 || brightness < 0.30)
        // 边缘主色：连续取四条边上的不透明像素平均，作为彩色底板图标（应用图标/头像）的底色。
        var borderR = 0
        var borderG = 0
        var borderB = 0
        var borderCount = 0
        fun addBorder(x: Int, y: Int) {
            val pixel = pixels[y * size + x]
            if (Color.alpha(pixel) <= 32) return
            borderR += Color.red(pixel)
            borderG += Color.green(pixel)
            borderB += Color.blue(pixel)
            borderCount++
        }
        for (i in 0 until size) {
            addBorder(i, 0)
            addBorder(i, size - 1)
            addBorder(0, i)
            addBorder(size - 1, i)
        }
        val mask = IntArray(size * size)
        if (looksLikeAlphaMask || borderCount * 2 < (size * 4)) {
            for (i in pixels.indices) mask[i] = Color.alpha(pixels[i])
        } else {
            val bgR = borderR / borderCount
            val bgG = borderG / borderCount
            val bgB = borderB / borderCount
            for (i in pixels.indices) {
                val pixel = pixels[i]
                val alpha = Color.alpha(pixel)
                if (alpha <= 16) continue
                val distance =
                    maxOf(
                        kotlin.math.abs(Color.red(pixel) - bgR),
                        kotlin.math.abs(Color.green(pixel) - bgG),
                        kotlin.math.abs(Color.blue(pixel) - bgB),
                    )
                val ink = ((distance - 16) * 255 / 48).coerceIn(0, 255)
                mask[i] = ink * alpha / 255
            }
        }
        var visible = 0
        for (value in mask) if (value > 16) visible++
        if (visible == 0) return null
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val outPixels = IntArray(size * size)
        val tintAlpha = Color.alpha(monoTint)
        val tintR = Color.red(monoTint)
        val tintG = Color.green(monoTint)
        val tintB = Color.blue(monoTint)
        for (i in mask.indices) {
            val alpha = mask[i] * tintAlpha / 255
            outPixels[i] = if (alpha > 0) Color.argb(alpha, tintR, tintG, tintB) else 0
        }
        out.setPixels(outPixels, 0, size, 0, 0, size, size)
        return out
    }

    /** 单色模式完全没有来源图时的中性单色占位字形：圆角方形，透明底，[monoTint] 上色。 */
    private fun placeholderMonochromeBitmap(size: Int, monoTint: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(size.coerceAtLeast(1), size.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        val side = bitmap.width
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = monoTint
            style = Paint.Style.FILL
        }
        val inset = side * 0.18f
        canvas.drawRoundRect(
            RectF(inset, inset, side - inset, side - inset),
            side * 0.22f,
            side * 0.22f,
            paint,
        )
        return bitmap
    }

    /**
     * 跟随系统时的原图：与系统状态栏彩色通知图标一致。
     *
     * 1. `oplus_smallicon_use_app_icon=true`（WeChat/DSH 等）→ 系统要显示彩色应用图标，忽略
     *    `oplus_small_icon`（常是应用前景/单色字形资源，直接用会变成白/透明气泡）；取应用本身的
     *    彩色图标，自行合成自适应图标背景+前景层后按 22% 圆角方形裁切（避开 ColorOS 桌面 29% 形状）。
     * 2. 未要求用应用图标时，才检查 `oplus_small_icon` 是否确为完整彩色图标
     *    （[NotificationGlyphSource.canUseExtraCapsuleIcon]），不合格就同样回退应用图标/备用图标。
     * 3. 应用图标取不到时退备用图标（见 [NotificationGlyphSource.pickOriginalForCapsule]），
     *    最后才退回通知自带的 smallIcon，保持「至少有图」。
     */
    private fun capsuleOriginalIcon(
        context: Context,
        sbn: StatusBarNotification,
        notification: Notification,
        canvas: Int,
    ): Icon? {
        val useAppIcon =
            runCatching {
                notification.extras?.getBoolean(EXTRA_OPLUS_USE_APP_ICON, false) == true
            }.getOrDefault(false)
        val extraDrawable = if (useAppIcon) null else systemOriginalIcon(context, sbn, notification)
        if (extraDrawable != null) {
            val extraBitmap =
                rasterize(
                    extraDrawable,
                    canvas,
                    cornerRatio = NotificationGlyphSource.CAPSULE_ORIGINAL_CORNER_RATIO,
                )
            val stats = colorStats(extraBitmap)
            if (
                NotificationGlyphSource.canUseExtraCapsuleIcon(
                    useAppIconFlag = useAppIcon,
                    extraIconAvailable = true,
                    opaqueRatio = stats.opaqueRatio,
                    averageSaturation = stats.averageSaturation,
                )
            ) {
                return Icon.createWithBitmap(extraBitmap)
            }
        }
        val payload = lazy { runCatching { BubblePayloadFactory(context).build(sbn) }.getOrNull() }
        val picked =
            NotificationGlyphSource.pickOriginalForCapsule<Drawable>(
                systemIcon = { null },
                appIcon = { appIconDrawable(context, sbn) ?: payload.value?.appIcon },
                fallbackIcon = { payload.value?.icon },
            )
        val drawable = picked.icon
        if (drawable != null) {
            val bitmap =
                if (picked.origin == Origin.APP_ICON) {
                    rasterizeAppIcon(drawable, canvas)
                } else {
                    rasterize(
                        drawable,
                        canvas,
                        cornerRatio = NotificationGlyphSource.CAPSULE_ORIGINAL_CORNER_RATIO,
                    )
                }
            return Icon.createWithBitmap(bitmap)
        }
        val smallIcon = notification.smallIcon
        if (smallIcon == null) ModuleLog.info(CODE_NONE)
        return smallIcon
    }

    /** 应用本身的彩色图标（PackageManager 的原始图标，未套桌面形状）；取不到返回 null。 */
    private fun appIconDrawable(context: Context, sbn: StatusBarNotification): Drawable? =
        runCatching {
            val packageName = sbn.packageName?.takeIf { it.isNotEmpty() } ?: return@runCatching null
            context.packageManager.getApplicationInfo(packageName, 0).loadIcon(context.packageManager)
        }.getOrNull()

    /**
     * 应用图标 → 系统状态栏同款 22% 圆角方形位图。
     *
     * 自适应图标（AdaptiveIconDrawable）自己按 Android 规范合成背景层 + 前景层（两层各放大 1.5 倍、
     * 四周各外扩 25% 后裁掉），绕开 ColorOS 桌面图标内置的更大圆角形状；随后按 22% 圆角方形裁切。
     * 非自适应图标（PNG/矢量/旧式图标）等比铺满后同样按 22% 圆角方形裁切。
     */
    private fun rasterizeAppIcon(source: Drawable, size: Int): Bitmap {
        if (size <= 0) return Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        val fit =
            StatusScrollGeometry.fitIcon(
                intrinsicWidth = source.intrinsicWidth,
                intrinsicHeight = source.intrinsicHeight,
                size = size,
            )
        val raw = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(raw)
        var composedAdaptive = false
        if (source is AdaptiveIconDrawable) {
            val background = source.background
            val foreground = source.foreground
            if (background != null && foreground != null) {
                val inset = (size * ADAPTIVE_LAYER_EXTRA_INSET).toInt()
                val layerBounds = Rect(-inset, -inset, size + inset, size + inset)
                val ok =
                    runCatching {
                        background.bounds = layerBounds
                        background.draw(canvas)
                        foreground.bounds = layerBounds
                        foreground.draw(canvas)
                    }.isSuccess
                if (ok) {
                    composedAdaptive = true
                } else {
                    raw.eraseColor(Color.TRANSPARENT)
                }
            }
        }
        if (!composedAdaptive) {
            runCatching {
                source.setBounds(fit.left, fit.top, fit.left + fit.width, fit.top + fit.height)
                source.draw(canvas)
            }
        }
        val clipRect =
            if (composedAdaptive) {
                RectF(0f, 0f, size.toFloat(), size.toFloat())
            } else {
                RectF(
                    fit.left.toFloat(),
                    fit.top.toFloat(),
                    (fit.left + fit.width).toFloat(),
                    (fit.top + fit.height).toFloat(),
                )
            }
        val cornerRadius =
            minOf(clipRect.width(), clipRect.height()) *
                NotificationGlyphSource.CAPSULE_ORIGINAL_CORNER_RATIO
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val outCanvas = Canvas(out)
        val clip = Path()
        clip.addRoundRect(clipRect, cornerRadius, cornerRadius, Path.Direction.CW)
        val checkpoint = outCanvas.save()
        runCatching {
            outCanvas.clipPath(clip)
            outCanvas.drawBitmap(raw, 0f, 0f, null)
        }
        outCanvas.restoreToCount(checkpoint)
        return out
    }

    /** 位图的不透明覆盖率与平均饱和度：判定 oplus_small_icon 是否完整彩色图标用。 */
    private fun colorStats(bitmap: Bitmap): OpaqueColorStats {
        val width = bitmap.width
        val height = bitmap.height
        val total = width * height
        if (total <= 0) return OpaqueColorStats(0f, 0f)
        val pixels = IntArray(total)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        var opaque = 0
        var saturationSum = 0.0
        for (pixel in pixels) {
            if (Color.alpha(pixel) <= 32) continue
            val r = Color.red(pixel)
            val g = Color.green(pixel)
            val b = Color.blue(pixel)
            val max = maxOf(r, g, b)
            val min = minOf(r, g, b)
            opaque++
            saturationSum += if (max == 0) 0.0 else (max - min) / max.toDouble()
        }
        val opaqueRatio = opaque.toFloat() / total
        val averageSaturation = if (opaque == 0) 0.0 else saturationSum / opaque
        return OpaqueColorStats(opaqueRatio, averageSaturation.toFloat())
    }

    private data class OpaqueColorStats(
        val opaqueRatio: Float,
        val averageSaturation: Float,
    )

    /**
     * 通知 extras 里系统/应用提供的通知图标候选（oplus_small_icon）。
     *
     * 与厂商胶囊插件 ay0.b 读的键相同。注意 ColorOS 17 在 `oplus_smallicon_use_app_icon=true` 时
     * 这个资源常是应用的自适应前景/单色字形（微信、DSH 实测是白色字形），不能当完整彩色图标直接用；
     * 调用方只在未要求用应用图标且它通过 [NotificationGlyphSource.canUseExtraCapsuleIcon] 时才采用。
     * 这里用通知所属包的上下文加载后转成位图，避免插件把 VectorDrawable 整体染白。
     */
    private fun systemOriginalIcon(
        context: Context,
        sbn: StatusBarNotification,
        notification: Notification,
    ): Drawable? =
        runCatching {
            val extras = notification.extras ?: return@runCatching null
            @Suppress("DEPRECATION")
            val icon = extras.getParcelable(EXTRA_OPLUS_SMALL_ICON) as? Icon ?: return@runCatching null
            val packageName = sbn.packageName?.takeIf { it.isNotEmpty() }
            val packageContext =
                packageName?.let { pkg ->
                    runCatching { context.createPackageContext(pkg, 0) }.getOrNull()
                } ?: context
            icon.loadDrawable(packageContext)
        }.getOrNull()

    /** 备用图标：与滚动通知同源的气泡 payload.icon（头像 → 通知小图标 → 应用图标）。 */
    private fun fallbackIcon(context: Context, sbn: StatusBarNotification): Drawable? =
        runCatching { BubblePayloadFactory(context).build(sbn).icon }.getOrNull()

    private fun canvasPx(context: Context): Int =
        NotificationGlyphSource.capsuleRasterPx(context.resources.displayMetrics.density)

    /**
     * 图标 → 方形位图（按最长边等比铺满），并按 [cornerRatio] 裁成圆角方形。
     *
     * 默认圆角比例沿用滚动通知的 22%；胶囊跟随系统时显式传 [NotificationGlyphSource.CAPSULE_ORIGINAL_CORNER_RATIO]，
     * 与系统状态栏彩色通知图标同款圆角方形，避免桌面图标的更大圆角/多边形轮廓。
     */
    private fun rasterize(
        source: Drawable,
        size: Int,
        cornerRatio: Float = StatusScrollGeometry.ICON_CORNER_RATIO,
    ): Bitmap {
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val oldBounds = source.copyBounds()
        val fit =
            StatusScrollGeometry.fitIcon(
                intrinsicWidth = source.intrinsicWidth,
                intrinsicHeight = source.intrinsicHeight,
                size = size,
            )
        val cornerRadius = minOf(fit.width, fit.height) * cornerRatio
        val clip = Path()
        clip.addRoundRect(
            RectF(
                fit.left.toFloat(),
                fit.top.toFloat(),
                (fit.left + fit.width).toFloat(),
                (fit.top + fit.height).toFloat(),
            ),
            cornerRadius,
            cornerRadius,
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

    /** 通知 extras 里系统/应用提供的通知图标候选键（与 FluidCloudNotificationClone / 插件 ay0.b 同键）。 */
    private const val EXTRA_OPLUS_SMALL_ICON = "oplus_small_icon"

    /** ColorOS 17 标记：该通知在状态栏应使用彩色应用图标（此时 oplus_small_icon 往往是应用前景/字形）。 */
    private const val EXTRA_OPLUS_USE_APP_ICON = "oplus_smallicon_use_app_icon"

    /** AdaptiveIconDrawable 图层四周外扩比例（Android 规范：108dp 图层在 72dp 可视区外各留 25%）。 */
    private const val ADAPTIVE_LAYER_EXTRA_INSET = 0.25f

}
