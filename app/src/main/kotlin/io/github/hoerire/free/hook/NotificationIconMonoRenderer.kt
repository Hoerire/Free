package io.github.hoerire.free.hook

import android.content.Context
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import io.github.hoerire.free.logic.MonoIconGeometry
import io.github.hoerire.free.logic.MonoIconLogic
import io.github.hoerire.free.logic.MonoIconViewRules
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.platform.coloros.ColorOsPlatform

/**
 * 通知图标单色化的统一渲染入口：状态栏通知图标、滚动通知、息屏显示全部走 [renderMonoIcon]。
 *
 * 入口只决定两件事：画布参数（各表面自己的图标槽尺寸与目标高度）和图标来源
 * （应用图标，还是系统 / Shell / 框架通知自带的小图标），最后按下采样回到目标画布。
 * 应用图标链路在 [NotificationIconMonoAppIconRenderer]，位图处理在 [NotificationIconMonoBitmaps]。
 */
internal class NotificationIconMonoRenderer(
    private val state: NotificationIconMonoState,
    private val bitmaps: NotificationIconMonoBitmaps,
    private val appIcons: NotificationIconMonoAppIconRenderer,
    private val extractor: NotificationIconMonoExtractor,
) {
    /**
     * 单色图标的唯一渲染入口：状态栏通知图标、滚动通知、息屏显示全部走这里。
     *
     * 统一链路：
     * 1. 普通应用只按包名从 PackageManager 取应用图标（忽略通知自带的 source 图标内容；
     *    手绘描摹表另按通知的 category / tag / channel 识别未接来电，不读通知正文），
     *    统一经过包名适配与 [NotificationIconMonoAppIconRenderer.renderAppIconMono]；
     *    系统 / Shell / 框架通知（[MonoIconLogic.usesNotificationIconSource]）改用通知
     *    自带的 smallIcon（优先从 StatusBarNotification 解析，失败再退回调用方传入的
     *    状态栏图标视图原图 / 滚动通知原图 / 息屏显示通知图标），走 [renderNotificationIconMono]；
     *    通知图标取不到或提取失败时返回 null，由调用方保留原图标，不退回错误的包名应用图标；
     * 2. 统一按 [MonoIconLogic.SUPERSAMPLE] 倍超采样出图，再用预乘 alpha 方框下采样
     *    回目标画布（各表面的 canvas 尺寸、targetHeight 与颜色由调用方决定）；
     *    方块拦截和抗锯齿 / 毛边修复因此同时覆盖状态栏与滚动通知；
     * 3. 普通应用包名为空或应用图标取不到时返回统一占位气泡。
     *
     * @param source 通知自带的原始图标（状态栏 / 滚动通知为原 smallIcon drawable，息屏显示为
     *   系统解析出的通知图标）；仅系统 / Shell / 框架通知会用到。
     * @param pkg 应用包名。
     * @param color 目标颜色（状态栏 tint / 滚动通知前景色 / 息屏显示前景色）。
     * @param canvas 最终位图边长（各表面自己的图标槽栅格尺寸）。
     * @param targetHeight 最终位图里图形包围盒的目标高度；0 表示按
     *   [MonoIconGeometry.HEIGHT_FILL] 自适应（滚动通知 / 息屏显示保持原尺寸比例，
     *   状态栏传系统的图标绘制尺寸）。
     * @param notification 可选的 StatusBarNotification（状态栏 / 息屏显示 / 滚动通知入口有就传）：
     *   系统 / Shell / 框架通知的 source 为 null 时用它兜底解析通知自带的 smallIcon；
     *   普通应用用它取 category / tag / channel 供手绘字形表识别未接来电。
     */
    fun renderMonoIcon(
        context: Context,
        source: Drawable?,
        pkg: String?,
        color: Int,
        canvas: Int,
        targetHeight: Int = 0,
        notification: Any? = null,
    ): Bitmap? {
        if (canvas <= 0) return null
        // 运行时兜底：ColorOS 15/16 上即使有调用到达渲染入口，也不做任何单色转换。
        if (!ColorOsPlatform.isMonoIconSupported) return null
        val surface = MonoIconLogic.planMonoIconSurface(canvas, targetHeight)
        val useNotificationIcon =
            MonoIconLogic.usesNotificationIconSource(pkg, isSystemNotificationPackage(context, pkg))
        val diagPkg = pkg?.takeIf { it.isNotEmpty() } ?: "?"
        val rendered: Bitmap? =
            if (useNotificationIcon) {
                val fromSource =
                    renderNotificationIconMono(
                        context = context,
                        source = source,
                        notification = notification,
                        pkg = pkg,
                        color = color,
                        canvas = surface.renderCanvasPx,
                        targetHeight = surface.renderTargetHeightPx,
                    )
                if (fromSource == null && state.reported.add("MONO_ICON_NOTIF_FALLBACK_" + diagPkg)) {
                    ModuleLog.debug(ModuleLog.TAG) {
                        "MONO_ICON_NOTIF_ICON_FALLBACK pkg=" + diagPkg +
                            " source=" + (source != null)
                    }
                }
                fromSource
            } else {
                appIcons.renderAppIconMono(
                    context = context,
                    pkg = pkg,
                    color = color,
                    canvas = surface.renderCanvasPx,
                    targetHeight = surface.renderTargetHeightPx,
                    notification = notification,
                )
            }
        if (rendered == null) return null
        val bitmap =
            bitmaps.downsampleToCanvas(
                source = rendered,
                targetCanvas = surface.canvasPx,
                factor = surface.factor,
                resources = context.resources,
            )
                ?: return null
        if (state.diagSeen.add("render:" + diagPkg)) {
            ModuleLog.debug(ModuleLog.TAG) {
                "MONO_ICON_SRC pkg=" + diagPkg +
                    " src=" + (if (useNotificationIcon) "notificationIcon" else "appIcon") +
                    " canvas=" + canvas +
                    " ink=" + bitmaps.inkPercent(bitmap) + "%"
            }
        }
        return bitmap
    }

    /**
     * 系统 / Shell / 框架通知的单色渲染：用通知自带的 smallIcon（保留 alpha / 图案），
     * 走与应用图标相同的形状提取（去底 / 负片 / 区域生长 / 线稿 / 灰度兜底），再按当前
     * tint 上色并适配画布与目标高度；不做亮 / 暗形状分支（由 [MonoIconLogic.shouldFillEnclosedHoles]
     * 的包名策略统一决定）。提取失败返回 null，由调用方保留原图标，绝不退回包名应用图标。
     */
    private fun renderNotificationIconMono(
        context: Context,
        source: Drawable?,
        notification: Any?,
        pkg: String?,
        color: Int,
        canvas: Int,
        targetHeight: Int,
    ): Bitmap? {
        if (canvas <= 0) return null
        // 系统通知统一优先用 StatusBarNotification 自带的 smallIcon（与滚动通知 / 息屏显示
        // 同一来源）：StatusBarIconView 的 view.drawable 可能是系统加工 / 替换后的图标
        // （带底板或主题包装），直接提取会失败，导致状态栏单色图标退回原图。
        // smallIcon 取不到或提取失败时再退回调用方传入的 source；都失败返回 null，
        // 由调用方保留原图标，不退回包名的通用应用图标。
        val smallIcon = NotificationIconMonoNotificationReader.smallIconDrawable(context, notification)
        if (smallIcon != null) {
            renderNotificationIconDrawable(
                context = context,
                drawable = smallIcon,
                pkg = pkg,
                color = color,
                canvas = canvas,
                targetHeight = targetHeight,
            )?.let { return it }
        }
        if (source == null || source === smallIcon) return null
        return renderNotificationIconDrawable(
            context = context,
            drawable = source,
            pkg = pkg,
            color = color,
            canvas = canvas,
            targetHeight = targetHeight,
        )
    }

    /** 把一张通知图标 drawable 按统一形状提取链路转成单色位图；提取失败返回 null。 */
    private fun renderNotificationIconDrawable(
        context: Context,
        drawable: Drawable,
        pkg: String?,
        color: Int,
        canvas: Int,
        targetHeight: Int,
    ): Bitmap? {
        val pixels = bitmaps.renderAppIconDrawablePixels(context, drawable, canvas) ?: return null
        if (!MonoIconGeometry.hasAnyVisiblePixel(pixels)) return null
        val fillHoles = MonoIconLogic.shouldFillEnclosedHoles(color, pkg)
        val plateInkAllowed = MonoIconLogic.allowsPlateInkExtraction(pkg)
        val extracted =
            extractor.extractDefaultMono(pixels, canvas, color, fillHoles, plateInkAllowed, targetHeight)
        if (extracted != null && bitmaps.hasVisiblePixels(extracted)) return extracted
        // 通知 smallIcon 按 Android 约定本就是单色掩码（透明底 + alpha 图案）：
        // 上面链路没命中时保留原始 alpha 上色；整块底板（实心方块 / 圆形底板）拒绝，
        // 避免把一个彩色方形通知图标画成实心方块。
        val alphaMask = IntArray(canvas * canvas) { index -> pixels[index] ushr 24 }
        if (fillHoles) MonoIconLogic.fillEnclosedTransparent(alphaMask, canvas, canvas)
        if (MonoIconLogic.isBackdropPlateMask(alphaMask, canvas, canvas)) return null
        return bitmaps.paint(alphaMask, canvas, canvas, color, canvas, targetHeight)
            ?.takeIf { bitmaps.hasVisiblePixels(it) }
    }

    /** 已判定的系统包缓存（包名 → 是否系统包）。 */
    private val systemPackages = java.util.concurrent.ConcurrentHashMap<String, Boolean>()

    /**
     * 通知包是否为系统 / Shell / 框架包：
     * - framework（android）、Shell、SystemUI 固定视为系统通知来源；
     * - 其它包按 PackageManager：FLAG_SYSTEM / FLAG_UPDATED_SYSTEM_APP，或系统 uid（< 10000）。
     * 判断失败按非系统包处理（第三方应用走应用图标唯一来源）。
     */
    fun isSystemNotificationPackage(context: Context, pkg: String?): Boolean {
        if (pkg.isNullOrEmpty()) return false
        if (pkg == MonoIconLogic.ANDROID_PACKAGE ||
            pkg == MonoIconLogic.SHELL_PACKAGE ||
            pkg == MonoIconLogic.SYSTEMUI_PACKAGE
        ) {
            return true
        }
        systemPackages[pkg]?.let { return it }
        val system =
            runCatching {
                val info = context.packageManager.getApplicationInfo(pkg, 0)
                MonoIconViewRules.isSystemSourceApp(
                    hasSystemFlag =
                        (info.flags and
                            (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0,
                    uid = info.uid,
                )
            }.getOrDefault(false)
        systemPackages[pkg] = system
        return system
    }
}
