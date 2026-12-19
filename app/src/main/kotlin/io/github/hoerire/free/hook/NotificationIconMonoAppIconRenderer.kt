package io.github.hoerire.free.hook

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import io.github.hoerire.free.R
import io.github.hoerire.free.logic.MonoIconCandidates
import io.github.hoerire.free.logic.MonoIconGeometry
import io.github.hoerire.free.logic.MonoIconLogic
import io.github.hoerire.free.logic.NotificationIconPackages
import io.github.hoerire.free.log.ModuleLog
import io.github.libxposed.api.XposedModule

/**
 * 应用图标的单色渲染链路：按包名选择专用候选，都没有产出时做通用形状提取。
 *
 * 1. 只从应用自己的 icon 资源取应用图标并完整渲染到像素：优先直接读
 *    PackageManager.getResourcesForApplication(appInfo).getDrawable(appInfo.icon)，绕过 ColorOS
 *    UX 图标的明暗主题层；读不到再退回 PackageManager.getApplicationIcon(pkg)。
 *    通知自带的 smallIcon 不参与取图，亮 / 暗模式使用同一份原始图层；
 * 2. 按包名选择专用候选：
 *    - 豆包 com.larus.nova：优先直接渲染内置的用户提供 logo（doubao_notification_logo，
 *      原样保留白底 / 脸部 / 黑发 / 灰围巾与透明背景，不上 tint）；资源不可用时回退头像细节
 *      单色（doubaoDetailMask）再走通用链路；
 *    - 王者荣耀 com.tencent.tmgp.sgame / 穿越火线 com.tencent.tmgp.cf /
 *      和平精英 com.tencent.tmgp.pubgmhd（及另一包名 com.tencent.tmgp.pubgm）/
 *      火影忍者 com.tencent.KiHan / QQ飞车 com.tencent.tmgp.speedmobile /
 *      使命召唤 com.tencent.tmgp.cod / 地下城与勇士 com.tencent.tmgp.dnf /
 *      金铲铲之战 com.tencent.jkchess / 英雄联盟手游 com.tencent.lolm：优先把内置的
 *      用户提供透明底墨迹 logo 的 alpha 当掩码，按当前 tint 上色并适配画布；资源不可用时
 *      回退到通用应用图标链路；
 *    - 美团 com.sankuai.meituan：对应用图标做黑白灰，不做抠图 / 剪影；
 *    - 手绘 / 描摹字形包名特例（NotificationIconOverrides）：按 pkg 匹配，另把通知的
 *      category / tag / channel 交给 [NotificationIconOverrides.pathFor] 识别未接来电 /
 *      软件更新特例（不读通知正文 / smallIcon），命中即直接渲染字形；
 *    - QQ com.tencent.mobileqq：亮 / 暗页面都填内部孔，实心企鹅剪影；
 *    - 番茄 com.dragon.read：恒不填孔、跳过线稿提取、按专用亮度映射转灰度；
 *    - 其它（含微信 / Tiger）：默认算法（允许线稿提取，extractFlatBackgroundMask /
 *      glyph / stencil / grayscale 兜底）；所有应用形状提取均与目标色无关，亮 / 暗只换 tint；
 * 3. 只有包名为空、应用图标取不到或渲染失败时才使用统一占位气泡。
 */
internal class NotificationIconMonoAppIconRenderer(
    private val module: XposedModule,
    private val state: NotificationIconMonoState,
    private val bitmaps: NotificationIconMonoBitmaps,
    private val extractor: NotificationIconMonoExtractor,
) {
    /**
     * 应用图标唯一来源的单色渲染。
     *
     * @param notification 可选的 StatusBarNotification：只取 category / tag / channel 供
     *   [NotificationIconOverrides.pathFor] 识别未接来电 / 软件更新，不解析通知内容或 smallIcon。
     */
    fun renderAppIconMono(
        context: Context,
        pkg: String?,
        color: Int,
        canvas: Int,
        targetHeight: Int = 0,
        notification: Any? = null,
    ): Bitmap? {
        if (canvas <= 0) return null
        if (pkg.isNullOrEmpty()) {
            state.report("MONO_ICON_FALLBACK")
            return bitmaps.bubble(color, canvas)
        }
        // 豆包：优先使用内置的用户提供 logo。原图已把外部白底处理成透明，圆内白底 / 白色
        // 脸部是不透明设计的一部分，所以这里只做等比缩放居中，不 tint、不去白、不重裁、不填孔，
        // 亮色与暗色页面都原样保留白 / 黑 / 灰像素及 alpha。资源不可用时继续走下面的提取链路。
        if (MonoIconLogic.usesProvidedDoubaoLogo(pkg)) {
            val logo =
                runCatching {
                    providedDoubaoLogo(context, canvas, targetHeight)
                }.getOrNull()
            if (logo != null) {
                state.report("MONO_ICON_DOUBAO_LOGO")
                return logo
            }
            state.report("MONO_ICON_DOUBAO_LOGO_FALLBACK")
        }
        // 九款游戏（王者荣耀 / 穿越火线 / 和平精英 / 火影忍者 / QQ飞车 / 使命召唤 /
        // 地下城与勇士 / 金铲铲之战 / 英雄联盟手游）：优先使用内置的用户提供 logo。
        // PNG 是透明底黑色墨迹，
        // 这里只取 alpha 作为掩码，由 paint 按当前 tint 重新上色并适配画布：亮色页面传入深
        // tint、暗色页面传入浅 tint，均跟随 color；不填孔、不反相、不去白、不做灰度，
        // 也不保留原图黑色。资源不可用时继续走下面的通用应用图标链路。
        if (MonoIconLogic.usesProvidedGameLogo(pkg)) {
            val logo =
                runCatching {
                    providedGameLogo(context, pkg, color, canvas, targetHeight)
                }.getOrNull()
            if (logo != null) {
                state.report("MONO_ICON_GAME_LOGO pkg=" + pkg + " src=providedLogo")
                return logo
            }
            state.report("MONO_ICON_GAME_LOGO_FALLBACK pkg=" + pkg)
        }
        // 优先直接读应用自己的 icon 资源，绕过 ColorOS UX 图标的明暗主题层（RectangleStyle 等在暗色
        // 模式下会把背景换成深色渐变、前景换成 rec_night 等主题前景，系统改版后同一个应用在亮 / 暗
        // 下拿到的 Drawable 结构完全不同）。取不到时再退回 PackageManager.getApplicationIcon。
        val icon =
            loadRawApplicationIcon(context, pkg)
                ?: runCatching { context.packageManager.getApplicationIcon(pkg) }.getOrNull()
        if (icon == null) {
            state.report("MONO_ICON_FALLBACK")
            return bitmaps.bubble(color, canvas)
        }
        val pixels = bitmaps.renderAppIconDrawablePixels(context, icon, canvas)
        if (pixels == null) {
            state.report("MONO_ICON_FALLBACK")
            return bitmaps.bubble(color, canvas)
        }
        return renderAppIconPixels(context, icon, pixels, pkg, color, canvas, targetHeight, notification)
    }

    /**
     * 已渲染成像素的应用图标：先走按包名登记的专用候选（豆包头像细节 / 美团黑白灰 /
     * 手绘与描摹字形），都没有产出时再做通用形状提取。
     *
     * @param notification 可选的 StatusBarNotification：只取 category / tag / channel 供
     *   [NotificationIconOverrides.pathFor] 识别未接来电 / 软件更新，不解析通知内容或 smallIcon。
     */
    private fun renderAppIconPixels(
        context: Context,
        icon: Drawable,
        pixels: IntArray,
        pkg: String,
        color: Int,
        canvas: Int,
        targetHeight: Int,
        notification: Any?,
    ): Bitmap? {
        // 豆包：不用手绘字形，统一从原应用图标生成保留头像细节的单色图标（亮 / 暗页面用同一
        // 套明暗公式，只跟随传入的 tint 颜色）；取不到合适主体时再走默认链路。
        if (MonoIconLogic.usesOriginalAppIconSilhouette(pkg)) {
            val avatar =
                runCatching {
                    doubaoAvatar(context, icon, pixels, color, canvas, targetHeight)
                }.getOrNull()
            if (avatar != null && bitmaps.hasVisiblePixels(avatar)) {
                state.report("MONO_ICON_DOUBAO_AVATAR")
                return avatar
            }
        }
        // 美团：强制走黑白灰，不做抠图 / 剪影；亮度映射见 MonoIconLogic.grayscaleValue。
        if (pkg in MonoIconCandidates.FORCE_GRAYSCALE_PACKAGES) {
            val gray =
                runCatching {
                    bitmaps.grayscale(pixels, canvas, canvas, canvas, color, pkg, targetHeight)
                }.getOrNull()
            if (gray != null && bitmaps.hasVisiblePixels(gray)) {
                state.report("MONO_ICON_GRAYSCALE")
                return gray
            }
        }
        // 按包名匹配的通知图标手绘 / 描摹字形；另从通知取 category / tag / channel 供
        // 未接来电 / 软件更新特例识别，不读通知正文与 smallIcon。
        val (category, tag, channel) = NotificationIconMonoNotificationReader.overrideMeta(notification)
        val override = NotificationIconOverrides.pathFor(pkg, category, tag, channel)
        if (override != null) {
            val drawn =
                runCatching {
                    // A 方案光学标定：仅 Nano 的实心字形缩到约 85%（与描边邻图标光学齐平），
                    // 其它包保持满盒。状态栏 / 滚动通知 / 息屏显示共用此调用点，因子一致。
                    NotificationIconOverrides.render(
                        override,
                        color,
                        canvas,
                        targetHeight,
                        opticalScale =
                            if (pkg == NotificationIconPackages.NANO_PACKAGE) NotificationIconOverrides.NANO_OPTICAL_SCALE else 1f,
                    )
                }.getOrNull()
            if (drawn != null && bitmaps.hasVisiblePixels(drawn)) {
                state.report("MONO_ICON_OVERRIDE")
                return drawn
            }
        }
        return extractAppIconShape(context, icon, pixels, pkg, color, canvas, targetHeight)
    }

    /**
     * 通用形状提取，只来自同一份应用图标。
     *
     * 候选顺序：应用图标的 monochrome 层 → 完整图标（默认候选顺序）→ 自适应图标的
     * monochrome / foreground 层 → 原图标黑白灰 → 统一气泡。所有分支的形状提取都与目标色
     * 无关，亮 / 暗只换上色 tint。
     */
    private fun extractAppIconShape(
        context: Context,
        icon: Drawable,
        pixels: IntArray,
        pkg: String,
        color: Int,
        canvas: Int,
        targetHeight: Int,
    ): Bitmap? {
        val fillHoles = MonoIconLogic.shouldFillEnclosedHoles(color, pkg)
        val plateInkAllowed = MonoIconLogic.allowsPlateInkExtraction(pkg)
        val adaptive = icon as? AdaptiveIconDrawable
        if (state.reported.add("MONO_ICON_KIND_" + pkg)) {
            ModuleLog.debug(ModuleLog.TAG) {
                "MONO_ICON_KIND pkg=" + pkg +
                    " drawable=" + icon.javaClass.name +
                    " mono=" + (adaptive?.monochrome != null)
            }
        }
        var bitmap: Bitmap? = null
        val monoLayerPixels =
            adaptive?.monochrome?.let { layer ->
                runCatching { bitmaps.renderAppIconDrawablePixels(context, layer, canvas) }.getOrNull()
            }
        if (monoLayerPixels != null) {
            val monoMask =
                IntArray(canvas * canvas) { index -> (monoLayerPixels[index] ushr 24) and 0xFF }
            if (fillHoles) MonoIconLogic.fillEnclosedTransparent(monoMask, canvas, canvas)
            if (!MonoIconLogic.isBackdropPlateMask(monoMask, canvas, canvas)) {
                val monoPainted =
                    runCatching {
                        bitmaps.paint(monoMask, canvas, canvas, color, canvas, targetHeight)
                    }.getOrNull()
                if (monoPainted != null && bitmaps.hasVisiblePixels(monoPainted)) {
                    bitmap = monoPainted
                }
            }
        }
        if (bitmap == null) {
            bitmap = extractor.extractDefaultMono(pixels, canvas, color, fillHoles, plateInkAllowed, targetHeight)
        }
        if (bitmap == null) {
            // 完整图标的底板是渐变 / 图标包样式时，区域生长 / 白底分割可能整块失败；
            // 改用同一应用图标的 monochrome / foreground 透明底图案层再试，仍只来自应用图标。
            val layers = adaptiveLayerPixels(context, icon, canvas)
            for (layerPixels in layers) {
                val extracted =
                    extractor.extractDefaultMono(
                        layerPixels,
                        canvas,
                        color,
                        fillHoles,
                        plateInkAllowed,
                        targetHeight,
                    )
                if (extracted != null && bitmaps.hasVisiblePixels(extracted)) {
                    bitmap = extracted
                    break
                }
            }
        }
        if (bitmap == null || !bitmaps.hasVisiblePixels(bitmap)) {
            // 抠不出主体：用应用图标本身做黑白灰（仍只来自应用图标），不退回通知图标。
            // 但整块底板转灰度就是实心方块（或整块灰块），必须拦掉，宁可用统一气泡。
            bitmap = fallbackGrayscale(pixels, canvas, color, pkg, targetHeight)
        }
        if (bitmap != null && bitmap.width > 0 &&
            bitmaps.inkPercent(bitmap) < MonoIconGeometry.MIN_INK_PERCENT
        ) {
            val gray = fallbackGrayscale(pixels, canvas, color, pkg, targetHeight)
            bitmap = gray ?: runCatching { bitmaps.bubble(color, canvas) }.getOrNull()
            if (bitmap == null) return null
        }
        if (bitmap == null || !bitmaps.hasVisiblePixels(bitmap)) {
            bitmap = runCatching { bitmaps.bubble(color, canvas) }.getOrNull() ?: return null
            state.report("MONO_ICON_FALLBACK")
        } else {
            state.report("MONO_ICON_GLYPH")
        }
        return bitmap
    }

    /**
     * 豆包内置的用户提供 logo（res/drawable-nodpi/doubao_notification_logo.webp）。
     *
     * 从模块 APK 自己的 Resources 解码，保留原始 ARGB（圆内白底 / 白色脸部 / 黑发 / 灰围巾与
     * 外部透明背景），不经目标 tint、不做任何颜色 / alpha 改写；只按 fit 的规则等比缩放
     * 居中到目标画布。解码出的位图是本次新建的私有副本（不是资源缓存或共享 Drawable 的
     * Bitmap），因此交给 fit 回收是安全的。
     */
    private fun providedDoubaoLogo(
        context: Context,
        canvas: Int,
        targetHeight: Int,
    ): Bitmap? {
        if (canvas <= 0) return null
        val resources =
            runCatching {
                val info = module.getModuleApplicationInfo()
                context.packageManager.getResourcesForApplication(info)
            }.getOrNull() ?: return null
        val options =
            BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.ARGB_8888
                // drawable-nodpi 也不需要按屏幕密度缩放，保持原图像素。
                inScaled = false
            }
        val decoded =
            runCatching {
                BitmapFactory.decodeResource(
                    resources,
                    R.drawable.doubao_notification_logo,
                    options,
                )
            }.getOrNull() ?: return null
        val fitted = runCatching { bitmaps.fit(decoded, canvas, targetHeight) }.getOrNull()
        if (fitted == null || !bitmaps.hasVisiblePixels(fitted)) {
            if (fitted != null) fitted.recycle()
            return null
        }
        return fitted
    }

    /**
     * 王者荣耀 / 穿越火线 / 和平精英 / 火影忍者 / QQ飞车 / 使命召唤 / 地下城与勇士 /
     * 金铲铲之战 / 英雄联盟手游内置的用户提供 logo（res/drawable-nodpi/<name>.webp）。
     *
     * 1. 像 [providedDoubaoLogo] 一样从模块 APK 自己的 Resources 解码，得到本次私有的
     *    ARGB_8888 Bitmap，原始像素密度不缩放（inScaled = false）；
     * 2. 与豆包保留原色不同，游戏 logo 是透明底黑色墨迹：这里只取 alpha 通道作为墨迹掩码，
     *    完全忽略 RGB（不保留原图黑色、不带出白底）；
     * 3. 交给 paint 用当前目标 color 上色并按目标高度 / 画布等比适配：亮色页面
     *    传入深色 tint、暗色页面传入浅色 tint，均跟随调用方颜色；不填孔、不反相、不去白、
     *    不做灰度，完整保留 alpha 细节；
     * 4. 解码出的私有位图在渲染结束后回收；paint 自己创建 / 回收临时位图，不触碰资源缓存
     *    或任何共享 Drawable 状态。
     *
     * 资源解码失败、没有可见墨迹或渲染失败时返回 null，调用方记录日志并回退到通用应用图标链路。
     */
    private fun providedGameLogo(
        context: Context,
        pkg: String,
        color: Int,
        canvas: Int,
        targetHeight: Int,
    ): Bitmap? {
        if (canvas <= 0) return null
        // 包名 → 资源名来自 MonoIconLogic.PROVIDED_LOGO_RESOURCES；新增游戏只改那张表 + 放 webp，
        // 这里按资源名从模块 APK 的资源表解析 drawable id，不需要维护 when / R.drawable 映射。
        val resourceName = MonoIconLogic.gameLogoResourceName(pkg) ?: return null
        val moduleInfo = runCatching { module.getModuleApplicationInfo() }.getOrNull() ?: return null
        val resources =
            runCatching {
                context.packageManager.getResourcesForApplication(moduleInfo)
            }.getOrNull() ?: return null
        val drawableId =
            runCatching {
                resources.getIdentifier(resourceName, "drawable", moduleInfo.packageName)
            }.getOrDefault(0)
        if (drawableId == 0) {
            ModuleLog.debug(ModuleLog.TAG) {
                "MONO_ICON_GAME_LOGO_RESOURCE_MISSING pkg=" + pkg + " res=" + resourceName
            }
            return null
        }
        val options =
            BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.ARGB_8888
                // drawable-nodpi 不需要按屏幕密度缩放，保持原图像素。
                inScaled = false
            }
        val decoded =
            runCatching {
                BitmapFactory.decodeResource(resources, drawableId, options)
            }.getOrNull() ?: return null
        return try {
            val width = decoded.width
            val height = decoded.height
            if (width <= 0 || height <= 0) {
                null
            } else {
                val pixels = IntArray(width * height)
                decoded.getPixels(pixels, 0, width, 0, 0, width, height)
                // 只取 alpha 作为掩码：透明背景 / 内部空白为 0，黑色墨迹按原 alpha 保留细节。
                val mask = IntArray(pixels.size) { index -> pixels[index] ushr 24 }
                val painted = bitmaps.paint(mask, width, height, color, canvas, targetHeight)
                if (painted != null && bitmaps.hasVisiblePixels(painted)) {
                    painted
                } else {
                    painted?.recycle()
                    null
                }
            }
        } finally {
            decoded.recycle()
        }
    }

    /**
     * 直接读取应用清单 icon 资源（不经 ColorOS UX 图标样式 / 暗色主题包装），保证亮 / 暗模式拿到同一份
     * 原始图层。取不到（资源不可访问、icon 资源为 0 等）返回 null，由调用方回退 PackageManager。
     */
    private fun loadRawApplicationIcon(
        context: Context,
        pkg: String,
    ): Drawable? =
        runCatching {
            val packageManager = context.packageManager
            val appInfo = packageManager.getApplicationInfo(pkg, 0)
            if (appInfo.icon == 0) return@runCatching null
            val resources = packageManager.getResourcesForApplication(appInfo)
            resources.getDrawable(appInfo.icon, null)
        }.getOrNull()

    /**
     * 应用图标（AdaptiveIconDrawable）的单色层 / 前景层候选，仍来自同一份应用图标。
     *
     * 顺序：Android 13+ 主题单色层（monochrome）优先，其次前景层（foreground）。
     * 两者通常都是透明底图案；当完整应用图标是渐变 / 图标包底板、区域生长抠不掉时，
     * 用它们提取干净的单色图形。
     */
    private fun adaptiveLayerPixels(
        context: Context,
        icon: Drawable,
        canvas: Int,
    ): List<IntArray> {
        val adaptive = icon as? AdaptiveIconDrawable ?: return emptyList()
        val layers = ArrayList<IntArray>(2)
        adaptive.monochrome?.let { layer ->
            bitmaps.renderAppIconDrawablePixels(context, layer, canvas)?.let { layers.add(it) }
        }
        adaptive.foreground?.let { layer ->
            bitmaps.renderAppIconDrawablePixels(context, layer, canvas)?.let { layers.add(it) }
        }
        return layers
    }

    /**
     * 豆包原应用图标 → 保留头像细节的单色位图。
     *
     * 直接使用已经取好的应用图标（不经过通知 smallIcon）：先按
     * [MonoIconLogic.doubaoDetailMask] 去掉白底、按非白主体包围盒居中圆形裁剪，再按
     * 亮 / 暗页面公式生成 alpha 掩码，最后由 paint 用当前 tint 上色并适配画布。
     * 完整图标取不到合适主体时，再尝试同一份应用图标的自适应前景层；都失败返回 null
     * 交回默认链路。
     */
    private fun doubaoAvatar(
        context: Context,
        icon: Drawable,
        fullPixels: IntArray,
        color: Int,
        canvas: Int,
        targetHeight: Int,
    ): Bitmap? {
        if (canvas <= 0) return null
        val candidates = ArrayList<IntArray>(2)
        candidates.add(fullPixels)
        (icon as? AdaptiveIconDrawable)?.foreground?.let { foreground ->
            bitmaps.renderAppIconDrawablePixels(context, foreground, canvas)?.let { candidates.add(it) }
        }
        for (pixels in candidates) {
            val mask = MonoIconLogic.doubaoDetailMask(pixels, canvas, canvas, color) ?: continue
            if (MonoIconLogic.isBackdropPlateMask(mask, canvas, canvas)) continue
            val painted = bitmaps.paint(mask, canvas, canvas, color, canvas, targetHeight) ?: continue
            if (bitmaps.hasVisiblePixels(painted)) return painted
        }
        return null
    }

    /**
     * 通用灰度兜底：抠不出主体时把原应用图标转黑白灰。
     *
     * 原图标本身是铺满画布的整块底板（圆角方形 / 圆形）时，转灰度仍是整块方块 / 灰块，
     * 直接放弃（调用方会退回统一占位气泡）；带边距的实心前景图案不受影响。
     */
    private fun fallbackGrayscale(
        pixels: IntArray,
        canvas: Int,
        color: Int,
        pkg: String?,
        targetHeight: Int,
    ): Bitmap? {
        if (canvas <= 0) return null
        if (MonoIconLogic.isBackdropPlatePixels(pixels, canvas, canvas)) return null
        return runCatching {
            bitmaps.grayscale(pixels, canvas, canvas, canvas, color, pkg, targetHeight)
        }.getOrNull()
            ?.takeIf { bitmaps.hasVisiblePixels(it) }
    }
}
