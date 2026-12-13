package io.github.hoerire.free.hook

import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.view.ViewParent
import android.widget.ImageView
import io.github.hoerire.free.config.StatusTickerIconMode
import io.github.hoerire.free.log.ModuleLog
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import java.util.Collections
import java.util.WeakHashMap

/**
 * 单色通知图标（"系统增强 → 状态图标 → 单色图标"）。
 *
 * 只做一件事：把应用图标里的**图案**取出来，涂成状态栏自己的图标色。
 *
 * 1. 透明底的线稿/剪影（覆盖率 < 70%）→ 原样保留 alpha；
 * 2. 带底板的（ColorOS 会把应用图标画成圆角方块）→ 从包围盒四边向内区域生长，
 *    把底板、渐变、柔光阴影一起吃掉；图案边缘是硬跳变，生长停下来；
 * 3. 剩下的像素里，与底板调色板色差 ≤ 40 的视为"孔"（企鹅的肚子和眼睛、气泡高光），
 *    打透明——这样图案保留内部结构，而不是糊成一团实心；
 * 4. 再按连通块清掉贴边碎点；所有图形铺进同一块固定画布、统一上色，落屏尺寸一致；
 * 5. 真取不出图案（照片/复杂底）→ 画一个统一的气泡占位。
 */
internal class NotificationIconMonoHook(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
) {
    internal companion object {
        /**
         * 强制走黑白灰的应用：这些图标的主体抠不干净，抠出来会丢细节（美团的袋鼠就是
         * 典型——只剩一个轮廓，看着像老鼠），所以不做抠图/重绘，直接用原图标本体渲染。
         */
        val FORCE_GRAYSCALE_PACKAGES: Set<String> = setOf("com.sankuai.meituan")

        /**
         * 通知自带的 smallIcon 是「整块不透明图形」的应用：这类图抠不出主体，灰度兜底只会得到
         * 一个实心方块（豆包就是这样）。直接改用自适应图标的前景层——那是应用自己画的图案，
         * 周围留白干净，取出来就是可辨认的字形。
         */
        val FORCE_FOREGROUND_PACKAGES: Set<String> = emptySet()

        /**
         * 通知小图标本身已经是"带细节的剪影"的应用。
         *
         * 这类包名直接给原图上色，不做背景分割与字形简化。
         *
         * 京东曾经在这里（它的小狗走抠图只剩头形、五官全丢），但它的推送小图标各版本
         * 不统一（狗头 / 「JD」字），已改为手绘字形（见 NotificationIconOverrides）。
         * 手绘字形在主链路里更早命中，这里再登记同一个包名不会有任何效果。
         */
        val DETAIL_ICON_PACKAGES: Set<String> = emptySet()

        /** 位图渲染的超采样倍数：出图放大 N 倍，交给系统缩回，边缘更锐。 */
        const val SUPERSAMPLE = 3

        /**
         * 当前进程里的实例。
         *
         * 滚动通知（状态栏文字滚动）在同一个 SystemUI 进程里，需要复用这里的取图逻辑，
         * 但不能依赖「单色通知」的开关——所以只共享这份实现，不共享 enabled。
         */
        @Volatile
        var shared: NotificationIconMonoHook? = null
            private set

        /**
         * 高度上限的兜底值：正常会直接量状态栏时钟数字的高度来对齐
         * （见 targetHeightPx），量不到时才用这个比例。
         */
        const val HEIGHT_FILL = 0.78f

        /** 覆盖率低于它 → 图标本身是线稿/剪影，直接用 alpha。 */
        const val GLYPH_COVERAGE = 70

        /** 区域生长步进容差：吃掉渐变底板和柔光阴影。 */
        const val GROW_TOLERANCE = 20

        /** 区域生长可继续的最低 alpha。 */
        const val GROW_MIN_ALPHA = 100

        /** 小于包围盒这个比例的连通块当碎点扔掉。 */
        const val SPECK_FRACTION = 0.004f

        /** 与底板调色板色差小于它 → 当成"孔"打透明。 */
        const val HOLE_DISTANCE = 40

        /**
         * 颜色兜底顺序：息屏显示的图标颜色只落在这些字段上。
         *
         * mIconColor 是系统最后一次给图标设的 tint，最接近实际绘制颜色；
         * 其余三个分别是静态底板色、装饰色、底板色，按这个顺序退。
         */
        private val COLOR_FIELDS = arrayOf("mIconColor", "mDrawableColor", "mDecorColor", "mStaticDrawableColor")

        /** 息屏显示（AOD）通知图标行：VariUIEngine 里自己 onDraw 位图的自定义 View。 */
        private const val EG_NOTIFICATION_VIEW = "com.oplus.egview.widget.NotificationView"
    }

    /**
     * 状态栏最近一次下发的通知图标色（`StatusBarIconView.setDecorColor`）。
     *
     * 滚动通知的单色图标没有自己的 ImageView，时钟又可能被藏起来/被 SystemUI 换掉，
     * 需要一条和状态栏图标**完全同源**的前景色兜底——按 uiMode 猜会黑图标配深色背景。
     * 只记状态栏链路；AOD 的 setIconColor / setStaticDrawableColor 不算。
     */
    @Volatile
    var lastStatusBarColor: Int = Int.MIN_VALUE
        private set

    private val mainLooper = Looper.getMainLooper()
    private val mainHandler = Handler(mainLooper)

    @Volatile
    private var enabled = false

    /**
     * 息屏显示（AOD）是否接管。
     *
     * 与 [enabled] **完全独立**：状态栏可以「跟随系统」，息屏显示仍单独选「单色图标」；
     * 反之亦然。两者共用同一套取图实现，只是开关各走各的键。
     */
    @Volatile
    private var aodEnabled = false

    private class Replacement(val source: Drawable, val color: Int, val drawable: BitmapDrawable)

    private val replacements = WeakHashMap<ImageView, Replacement>()
    private val lastColors = WeakHashMap<ImageView, Int>()
    private val notificationIcons = WeakHashMap<ImageView, Boolean>()
    private val keyguardSeen = Collections.synchronizedSet(HashSet<String>())

    /** 已挂钩的 AOD 图标行类（由插件 APK 的 ClassLoader 加载，按类名去重）。 */
    private val egHooked = Collections.synchronizedSet(HashSet<String>())
    private val reported = Collections.synchronizedSet(HashSet<String>())

    private var drawingSize = -1
    /** 本次 onView 的目标字形高度（画布像素）；0 = 用 [HEIGHT_FILL] 兜底。 */
    private var targetHeight = 0
    private var scaleField: java.lang.reflect.Field? = null
    private var scaleFieldResolved = false

    fun install(classLoader: ClassLoader) {
        shared = this
        val viewClass =
            runCatching {
                Class.forName("com.android.systemui.statusbar.StatusBarIconView", false, classLoader)
            }.getOrNull()
        if (viewClass == null) {
            ModuleLog.warn("MONO_ICON_NO_VIEW_CLASS")
            return
        }
        runCatching { hookDecorColor(viewClass) }.onFailure {
            ModuleLog.warn("MONO_ICON_DECOR_HOOK_FAILED", it)
        }
        runCatching { hookImageView(classLoader) }.onFailure {
            ModuleLog.warn("MONO_ICON_IMAGE_HOOK_FAILED", it)
        }
        // 息屏显示（AOD）：AOD 内容挂在 NotificationShade 窗口里，既有判据都认不出来；
        // 展示时定位图标行（VariUIEngine 的自定义 View）并挂钩。
        runCatching { hookAodTreeProbe(classLoader) }.onFailure {
            ModuleLog.warn("MONO_ICON_AOD_TREE_HOOK_FAILED", it)
        }
        // AOD 不调用 setDecorColor，颜色写在 mIconColor 上，而且晚于绑图，补一次重绘。
        runCatching { hookIconColor(viewClass) }.onFailure {
            ModuleLog.warn("MONO_ICON_COLOR_HOOK_FAILED", it)
        }
        configuration.observe { snapshot ->
            setEnabled(snapshot.notificationIconStyleEffective == StatusTickerIconMode.Monochrome)
            // 息屏显示是独立的一项设置：默认跟随系统，选「单色图标」才接管 AOD 图标行。
            setAodEnabled(snapshot.aodIconStyleEffective == StatusTickerIconMode.Monochrome)
        }
        ModuleLog.info("MONO_ICON_INSTALLED_8_AOD")
    }

    private fun hookDecorColor(viewClass: Class<*>) {
        val method = viewClass.getDeclaredMethod("setDecorColor", Int::class.javaPrimitiveType)
        method.apply { isAccessible = true }
        module
            .hook(method)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId("free.systemui.mono_icon.decor")
            .intercept { hookCall ->
                val proceeded = hookCall.proceed()
                val view = hookCall.thisObject as? ImageView
                val color = hookCall.args.getOrNull(0) as? Int
                if (view != null && color != null) {
                    if (Looper.myLooper() === mainLooper) {
                        onDecorColor(view, color)
                    } else {
                        mainHandler.post { onDecorColor(view, color) }
                    }
                }
                proceeded
            }
    }

    private fun hookImageView(classLoader: ClassLoader) {
        val imageViewClass =
            runCatching { Class.forName("android.widget.ImageView", false, classLoader) }.getOrNull()
                ?: return
        runCatching {
            val method = imageViewClass.getDeclaredMethod("setColorFilter", ColorFilter::class.java)
            method.apply { isAccessible = true }
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.systemui.mono_icon.color_filter")
                .intercept { hookCall ->
                    val view = hookCall.thisObject as? ImageView
                    if (enabled && view != null && isNotificationIcon(view) &&
                        replacements[view] != null && !isKeyguardIcon(view)
                    ) {
                        hookCall.proceed(arrayOf<Any?>(null))
                    } else {
                        hookCall.proceed()
                    }
                }
        }.onFailure { ModuleLog.warn("MONO_ICON_FILTER_HOOK_FAILED", it) }
        runCatching {
            val method =
                imageViewClass.getDeclaredMethod("setImageTintList", ColorStateList::class.java)
            method.apply { isAccessible = true }
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.systemui.mono_icon.tint")
                .intercept { hookCall ->
                    val view = hookCall.thisObject as? ImageView
                    if (enabled && view != null && isNotificationIcon(view) &&
                        replacements[view] != null && !isKeyguardIcon(view)
                    ) {
                        hookCall.proceed(arrayOf<Any?>(null))
                    } else {
                        hookCall.proceed()
                    }
                }
        }.onFailure { ModuleLog.warn("MONO_ICON_TINT_HOOK_FAILED", it) }
        runCatching {
            val method =
                imageViewClass.getDeclaredMethod(
                    "setImageDrawable",
                    Drawable::class.java,
                )
            method.apply { isAccessible = true }
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.systemui.mono_icon.drawable")
                .intercept { hookCall ->
                    val proceeded = hookCall.proceed()
                    val view = hookCall.thisObject as? ImageView
                    if (enabled && view != null && isNotificationIcon(view)) {
                        if (Looper.myLooper() === mainLooper) onView(view) else mainHandler.post { onView(view) }
                    }
                    proceeded
                }
        }.onFailure { ModuleLog.warn("MONO_ICON_DRAWABLE_HOOK_FAILED", it) }
    }

    /**
     * AOD 展示时定位图标行并挂钩。
     *
     * 息屏内容挂在 NotificationShade 窗口的子树里，根视图既不是 StatusBarWindowView
     * 也不是 KeyguardRootView，所以「通知图标」的既有判据完全不命中；而且图标行不是
     * ImageView 列表，而是 VariUIEngine 的 NotificationView 自己 onDraw 位图。
     * 它的类由插件 APK 的 ClassLoader 加载，只有一个实例在手才能拿到 Class，
     * 所以在 AOD 根布局创建后延迟几次遍历，找到就挂上。
     */
    private fun hookAodTreeProbe(classLoader: ClassLoader) {
        val controller =
            OemReflection.loadOrNull(
                classLoader,
                "com.oplus.systemui.aod.controller.BaseAodClockLayoutController",
            ) ?: return
        val method = OemReflection.findMethodByArity(controller, "createAndInitRootView", 0)
            ?: return
        module
            .hook(method)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId("free.systemui.mono_icon.aod_tree")
            .intercept { hookCall ->
                val proceeded = hookCall.proceed()
                val target = hookCall.thisObject
                // 不论当前是否选了「单色图标」都要把钩子装上：用户可能在本次开机后
                // 才把息屏显示改成单色，而 AOD 根布局通常只创建一次，晚了就再也装不上。
                // 转换本身由 aodEnabled 把关，所以这里只负责定位与挂钩。
                for (delay in longArrayOf(250L, 700L, 1400L, 2500L, 4000L)) {
                    mainHandler.postDelayed({ probeAodTree(target) }, delay)
                }
                proceeded
            }
    }

    private fun probeAodTree(controller: Any?) {
        if (controller == null) return
        val root = OemReflection.callNoArg(controller, "getRootLayout") as? View ?: return
        if (!root.isAttachedToWindow) return
        findEgNotificationView(root, 0)
    }

    /** 在 AOD 子树里找 VariUIEngine 的 NotificationView；找到就挂一次钩。 */
    private fun findEgNotificationView(view: View, depth: Int) {
        if (depth > 24) return
        if (view.javaClass.name == EG_NOTIFICATION_VIEW) {
            hookEgNotificationView(view)
            return
        }
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) {
                findEgNotificationView(view.getChildAt(index), depth + 1)
            }
        }
    }

    /**
     * 接管 AOD 图标行的两条取图路径。
     *
     * 1. [getPackageDrawable]：状态栏通知 → 应用图标 → 圆角位图，直接把返回值换成单色；
     * 2. [updateNotificationView]：包名 + 原图（锁屏/批量数据路径），换掉 mIconMap 里的值。
     * 两条都写进同一个 mIconMap，onDraw 只认这个 map，所以换完就落屏。
     */
    private fun hookEgNotificationView(view: View) {
        val type = view.javaClass
        if (!egHooked.add(type.name)) return
        ModuleLog.debug("Free") { "MONO_ICON_AOD_EG_HOOK " + type.name }
        runCatching {
            val method =
                OemReflection.findMethod(
                    type,
                    "getPackageDrawable",
                    List::class.java,
                    String::class.java,
                    android.service.notification.StatusBarNotification::class.java,
                ) ?: throw NoSuchMethodException("getPackageDrawable")
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.systemui.mono_icon.eg_package")
                .intercept { hookCall ->
                    val proceeded = hookCall.proceed()
                    val host = hookCall.thisObject as? View
                    val pkg = hookCall.args.getOrNull(1) as? String
                    val source = proceeded as? Drawable
                    if (aodEnabled && host != null && pkg != null && source != null &&
                        !aodIconRowFull(host)
                    ) {
                        val mono = runCatching { monoAodDrawable(host, pkg, source) }.getOrNull()
                        if (mono != null) return@intercept mono
                    }
                    proceeded
                }
        }.onFailure { ModuleLog.warn("MONO_ICON_EG_PACKAGE_HOOK_FAILED", it) }
        runCatching {
            val method =
                OemReflection.findMethod(
                    type,
                    "updateNotificationView",
                    String::class.java,
                    Drawable::class.java,
                ) ?: throw NoSuchMethodException("updateNotificationView")
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.systemui.mono_icon.eg_update")
                .intercept { hookCall ->
                    val proceeded = hookCall.proceed()
                    val host = hookCall.thisObject as? View
                    val pkg = hookCall.args.getOrNull(0) as? String
                    val source = hookCall.args.getOrNull(1) as? Drawable
                    if (aodEnabled && host != null && pkg != null && source != null &&
                        !aodIconRowFull(host)
                    ) {
                        runCatching { replaceEgIcon(host, pkg, source) }
                    }
                    proceeded
                }
        }.onFailure { ModuleLog.warn("MONO_ICON_EG_UPDATE_HOOK_FAILED", it) }
    }

    /** 图标行最多 6 个，第 6 个起系统画的是「…」，不转换。 */
    private fun aodIconRowFull(host: View): Boolean {
        val shown =
            OemReflection.readField(host, "mHasShowNotificationList") as? Collection<*> ?: return false
        return shown.size >= 6
    }

    private fun replaceEgIcon(host: View, pkg: String, source: Drawable) {
        val map = OemReflection.readField(host, "mIconMap") as? MutableMap<Any?, Any?> ?: return
        val mono = monoAodDrawable(host, pkg, source) ?: return
        map[pkg] = mono
        host.postInvalidate()
        if (diagSeen.add("aod:" + pkg)) {
            ModuleLog.debug("Free") { "MONO_ICON_AOD_ICON pkg=" + pkg + " src=update" }
        }
    }

    /**
     * 一条通知的图标 → 单色 Drawable。
     *
     * 尺寸取 NotificationView 自己的 mIconSize（dp_16 对应的像素），颜色取它的
     * 「更多」文字色（AOD 前景色，通常纯白）。取图完全复用状态栏/滚动通知那一套。
     */
    private fun monoAodDrawable(host: View, pkg: String, source: Drawable): Drawable? {
        val size =
            (OemReflection.readField(host, "mIconSize") as? Int)?.takeIf { it in 8..512 }
                ?: source.intrinsicWidth.takeIf { it in 8..512 }
                ?: return null
        val color =
            (OemReflection.readField(host, "mMoreTextPaint") as? Paint)?.color
                ?.takeIf { Color.alpha(it) != 0 }
                ?: Color.WHITE
        val bitmap = renderMonoIcon(host.context, source, pkg, color, size) ?: return null
        if (diagSeen.add("aod:" + pkg)) {
            ModuleLog.debug("Free") {
                "MONO_ICON_AOD_ICON pkg=" + pkg +
                    " size=" + size +
                    " color=" + Integer.toHexString(color) +
                    " ink=" + inkMaxDimension(bitmap) * 100 / bitmap.width + "%"
            }
        }
        return SizedBitmapDrawable(host.resources, bitmap, bitmap.width, bitmap.height)
    }

    /**
     * 息屏显示的颜色来源补丁。
     *
     * 状态栏由系统调 setDecorColor 直接给颜色；AOD 不给，只把颜色写进 mIconColor
     * （而且往往在绑图之后），所以这里把新的颜色记下来再重绘一次。
     * 只对钥匙屏/AOD 根下的图标生效，状态栏链路保持原来「只认 setDecorColor」的语义。
     */
    private fun hookIconColor(viewClass: Class<*>) {
        runCatching {
            val method =
                OemReflection.findMethod(
                    viewClass,
                    "setIconColor",
                    Int::class.javaPrimitiveType!!,
                    Boolean::class.javaPrimitiveType!!,
                ) ?: throw NoSuchMethodException("setIconColor")
            method.apply { isAccessible = true }
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.systemui.mono_icon.icon_color")
                .intercept { hookCall ->
                    val proceeded = hookCall.proceed()
                    val view = hookCall.thisObject as? ImageView
                    val color = hookCall.args.getOrNull(0) as? Int
                    if (enabled && view != null && color != null && isKeyguardIcon(view)) {
                        val run = Runnable { onDecorColor(view, color) }
                        if (Looper.myLooper() === mainLooper) run.run() else mainHandler.post(run)
                    }
                    proceeded
                }
        }.onFailure { ModuleLog.warn("MONO_ICON_ICON_COLOR_HOOK_FAILED", it) }
        runCatching {
            val method =
                OemReflection.findMethod(
                    viewClass,
                    "setStaticDrawableColor",
                    Int::class.javaPrimitiveType!!,
                ) ?: throw NoSuchMethodException("setStaticDrawableColor")
            method.apply { isAccessible = true }
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.systemui.mono_icon.static_color")
                .intercept { hookCall ->
                    val proceeded = hookCall.proceed()
                    val view = hookCall.thisObject as? ImageView
                    val color = hookCall.args.getOrNull(0) as? Int
                    if (enabled && view != null && color != null && isKeyguardIcon(view)) {
                        val run = Runnable { onDecorColor(view, color) }
                        if (Looper.myLooper() === mainLooper) run.run() else mainHandler.post(run)
                    }
                    proceeded
                }
        }.onFailure { ModuleLog.warn("MONO_ICON_STATIC_COLOR_HOOK_FAILED", it) }
    }

    /** 息屏显示开关：只影响 AOD 图标行，下次息屏重建图标时生效。 */
    private fun setAodEnabled(next: Boolean) {
        if (next == aodEnabled) return
        aodEnabled = next
        ModuleLog.info(if (next) "MONO_ICON_AOD_ON" else "MONO_ICON_AOD_OFF")
    }

    private fun setEnabled(next: Boolean) {
        if (next == enabled) return
        enabled = next
        val action =
            Runnable {
                if (enabled) {
                    for (view in ArrayList(lastColors.keys)) onView(view)
                } else {
                    for ((view, state) in ArrayList(replacements.entries)) {
                        runCatching {
                            if (view.drawable === state.drawable) view.setImageDrawable(state.source)
                        }
                    }
                    replacements.clear()
                    report("MONO_ICON_RESTORE")
                }
            }
        if (Looper.myLooper() === mainLooper) action.run() else mainHandler.post(action)
    }

    /**
     * **单色图标**的唯一入口：把一张应用图标 / 通知小图标做成单色字形。
     *
     * 滚动通知、状态栏通知、息屏显示（AOD）三个表面都走这一条（状态栏那条在
     * [onView] 里复用同一批内部实现：自适应前景层 → 手绘字形 → 四角底色分割 →
     * 区域生长 → 照片式 stencil → 兜底气泡）。
     * 以后改取图/上色只改这里，不要再在各个表面各写一份。
     *
     * @param pkg 应用包名：用来取自适应图标前景层与手绘字形；可为空。
     * @param color 目标颜色（状态栏 tint / 滚动条前景色 / AOD 前景色）。
     * @param canvas 画布边长（各表面自己的图标槽尺寸）。
     */
    fun renderMonoIcon(
        context: android.content.Context,
        source: Drawable,
        pkg: String?,
        color: Int,
        canvas: Int,
    ): Bitmap? {
        if (canvas <= 0) return null
        val width = source.intrinsicWidth.takeIf { it in 1..512 } ?: canvas
        val height = source.intrinsicHeight.takeIf { it in 1..512 } ?: canvas
        var pixels = renderDrawable(source, context.resources, width, height) ?: return null
        var useWidth = width
        var useHeight = height
        // 指定包名：不做任何抠图/重绘，直接用原图标的模板出黑白灰（细节全保留）。
        if (pkg != null && pkg in FORCE_GRAYSCALE_PACKAGES) {
            return runCatching { grayscale(pixels, useWidth, useHeight, canvas, color) }.getOrNull()
        }
        var layerPixels: IntArray? = null
        // 整块底板的图标优先用系统自适应图标的前景层（应用自己画的图案）。
        val wantsForeground = pkg != null && pkg in FORCE_FOREGROUND_PACKAGES
        if ((coveragePercent(pixels) >= GLYPH_COVERAGE && pkg != null) || wantsForeground) {
            val layer =
                runCatching { adaptiveLayer(context, pkg) }.getOrNull()
            if (layer != null) {
                val rendered = runCatching { renderLayer(layer, canvas) }.getOrNull()
                layerPixels = rendered
                if (rendered != null && coveragePercent(rendered) < GLYPH_COVERAGE) {
                    pixels = rendered
                    useWidth = canvas
                    useHeight = canvas
                }
            }
        }
        // 包名级的手绘字形（短信、一加社区、CC、软件更新）；没有 tag/channel，只按包名匹配。
        val override = NotificationIconOverrides.pathFor(pkg, null, null, null)
        if (override != null) {
            val drawn =
                runCatching { NotificationIconOverrides.render(override, color, canvas, 0) }
                    .getOrNull()
            if (drawn != null && hasVisiblePixels(drawn)) return drawn
        }
        var bitmap: Bitmap? = null
        if (coveragePercent(pixels) >= GLYPH_COVERAGE) {
            bitmap =
                runCatching { flatBackgroundMask(pixels, useWidth, useHeight) }.getOrNull()
                    ?.let { mask ->
                        runCatching { paint(mask, useWidth, useHeight, color, canvas) }.getOrNull()
                    }
                    ?.takeIf { hasVisiblePixels(it) }
        }
        if (bitmap == null) {
            bitmap =
                runCatching { glyph(pixels, useWidth, useHeight, color, canvas) }.getOrNull()
        }
        if (bitmap != null && isSolidBlock(bitmap)) bitmap = null
        if (bitmap == null || !hasVisiblePixels(bitmap)) {
            // 自适应前景层永远是 canvas×canvas，不能拿它配原图的宽高去跑 stencil。
            val layer = layerPixels
            val stencilled =
                if (layer != null) {
                    runCatching { stencil(layer, canvas, canvas, color, canvas) }.getOrNull()
                } else if (useWidth > 0) {
                    runCatching { stencil(pixels, useWidth, useHeight, color, canvas) }.getOrNull()
                } else {
                    null
                }
            if (stencilled != null && hasVisiblePixels(stencilled) && !isSolidBlock(stencilled)) {
                bitmap = stencilled
            }
        }
        if (bitmap == null || !hasVisiblePixels(bitmap)) {
            // 抠不出主体：直接把原图标做成黑白灰，不再画统一气泡（用户 2026-12-12 定）。
            bitmap = runCatching { grayscale(pixels, useWidth, useHeight, canvas, color) }.getOrNull()
        }
        if (bitmap == null || !hasVisiblePixels(bitmap)) {
            bitmap = runCatching { bubble(color, canvas) }.getOrNull()
        }
        if (bitmap != null && inkMaxDimension(bitmap) * 100 / bitmap.width < 35) {
            bitmap =
                runCatching { grayscale(pixels, useWidth, useHeight, canvas, color) }.getOrNull()
                    ?: runCatching { bubble(color, canvas) }.getOrNull()
        }
        return bitmap
    }

    /**
     * 只取应用自适应图标的前景层出图。
     *
     * 用于「通知 smallIcon 是不可拆的整块图形」的应用：前景层是应用提供的图案本身，
     * 拿来直接走字形提取即可，不参与底板分割与照片式兜底。
     */
    /**
     * 白名单应用专用：先从图标里取「亮色图案」，取不到再退回前景层字形。
     *
     * ColorOS 会给 getApplicationIcon 套一层自己的处理，返回的 AdaptiveIconDrawable 前景层
     * 可能已经是「整块实底 + 亮色图案」的合成图（豆包就是这样）。这时直接取 alpha 会得到一个
     * 实心方块；按亮度二分出亮部，才能把图案本身抠出来。
     */
    private fun forcedIconGlyph(view: ImageView, pkg: String, color: Int, canvas: Int): Bitmap? {
        val layer = adaptiveLayer(view, pkg) ?: return null
        val rendered = runCatching { renderLayer(layer, canvas) }.getOrNull() ?: return null
        val bright = runCatching { brightGlyph(rendered, canvas, color) }.getOrNull()
        if (bright != null) return bright
        return foregroundGlyph(view, pkg, color, canvas)
    }

    /**
     * 实底图标里取亮色图案：按亮度分布取中点做二分，只保留亮部 alpha。
     *
     * 只用于黑名单里的「合成图」场景；普通图标一律走原来的字形提取，避免误伤。
     */
    private fun brightGlyph(pixels: IntArray, canvas: Int, color: Int): Bitmap? {
        var min = 255
        var max = 0
        var visible = 0
        for (pixel in pixels) {
            if ((pixel ushr 24) <= 8) continue
            visible++
            val luma = lumaOf(pixel)
            if (luma < min) min = luma
            if (luma > max) max = luma
        }
        if (visible * 100 / pixels.size.coerceAtLeast(1) < 30) return null
        if (max - min < 60) return null
        val threshold = (min + max) / 2
        val mask = IntArray(pixels.size)
        var ink = 0
        for (index in pixels.indices) {
            val pixel = pixels[index]
            val alpha = pixel ushr 24
            if (alpha <= 8) continue
            if (lumaOf(pixel) < threshold) continue
            mask[index] = alpha
            ink++
        }
        if (ink * 100 / pixels.size < 4) return null
        if (ink * 100 / pixels.size > 60) return null
        val painted = paint(mask, canvas, canvas, color, canvas) ?: return null
        return painted.takeIf { hasVisiblePixels(it) && !isSolidBlock(it) }
    }

    private fun lumaOf(pixel: Int): Int =
        (((pixel shr 16) and 0xFF) * 299 + ((pixel shr 8) and 0xFF) * 587 + (pixel and 0xFF) * 114) / 1000

    private fun foregroundGlyph(view: ImageView, pkg: String, color: Int, canvas: Int): Bitmap? {
        val layer = adaptiveLayer(view, pkg) ?: return null
        val rendered = runCatching { renderLayer(layer, canvas) }.getOrNull() ?: return null
        if (coveragePercent(rendered) >= 92) return null
        val drawn = runCatching { glyph(rendered, canvas, canvas, color, canvas) }.getOrNull()
        return drawn?.takeIf { hasVisiblePixels(it) && !isSolidBlock(it) }
    }

    /** 不带 ImageView 的 [render]：用给定的资源解析 drawable 并画到像素数组。 */
    private fun renderDrawable(
        source: Drawable,
        resources: android.content.res.Resources,
        width: Int,
        height: Int,
    ): IntArray? {
        val probe =
            runCatching { source.constantState?.newDrawable(resources)?.mutate() }.getOrNull()
                ?: return null
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val targetCanvas = Canvas(bitmap)
        val oldBounds = probe.copyBounds()
        try {
            probe.setTintList(null)
            probe.setTintMode(null)
            probe.setColorFilter(null)
            probe.setBounds(0, 0, width, height)
            probe.draw(targetCanvas)
        } finally {
            probe.bounds = oldBounds
        }
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        bitmap.recycle()
        return pixels
    }

    /** 与 [adaptiveLayer] 同一套，但不依赖 ImageView（滚动通知没有 ImageView）。 */
    private fun adaptiveLayer(context: android.content.Context, pkg: String): Drawable? {
        if (adaptiveCache.containsKey(pkg)) return adaptiveCache[pkg]
        val layer =
            runCatching {
                val icon = context.packageManager.getApplicationIcon(pkg)
                if (icon is AdaptiveIconDrawable) icon.monochrome ?: icon.foreground else null
            }.getOrNull()
        adaptiveCache[pkg] = layer
        return layer
    }

    private fun onDecorColor(view: ImageView, color: Int) {
        if (Color.alpha(color) == 0) return
        lastColors[view] = color
        if (!isKeyguardIcon(view)) lastStatusBarColor = color
        onView(view)
    }

    private fun onView(view: ImageView) {
        if (!enabled || !isNotificationIcon(view)) return
        val current = view.drawable ?: return
        val color = colorOf(view) ?: return
        lastColors[view] = color
        val previous = replacements[view]
        val source = if (previous != null && current === previous.drawable) previous.source else current
        if (previous != null && current === previous.drawable && previous.color == color) return
        // 2× 超采样：按视图尺寸的两倍出图，系统再缩回实际大小，边缘不会糊。
        val baseCanvas = targetCanvas(view)
        val canvas = baseCanvas * SUPERSAMPLE
        targetHeight = targetHeightPx(view, baseCanvas) * SUPERSAMPLE
        var width = 0
        var height = 0
        var pixels: IntArray? = null
        var layerPixels: IntArray? = null
        val intrinsic = bitmapSize(view, source)
        width = intrinsic.first
        height = intrinsic.second
        pixels = runCatching { render(view, source, width, height) }.getOrNull()
        // 指定包名：跳过 smallIcon / 前景层这些「剪影」链路（它们只取 alpha，眼睛鼻子会没），
        // 直接用原图标本体出黑白灰，保留全部细节。
        val forcedPkg = packageOf(view)
        if (pixels != null && forcedPkg != null && forcedPkg in FORCE_FOREGROUND_PACKAGES) {
            val forced = runCatching { forcedIconGlyph(view, forcedPkg, color, canvas) }.getOrNull()
            if (forced != null) {
                replace(view, source, color, forced)
                report("MONO_ICON_FORCED_FOREGROUND")
                return
            }
        }
        if (pixels != null && forcedPkg != null && forcedPkg in FORCE_GRAYSCALE_PACKAGES) {
            // 优先用应用自己的彩色图标（五官细节都在）；通知自带的小图往往是纯白剪影，
            // 拿它做灰度等于没有细节。
            val iconPixels =
                runCatching {
                    renderLayer(view.context.packageManager.getApplicationIcon(forcedPkg), canvas)
                }.getOrNull()
            val gray =
                if (iconPixels != null) {
                    runCatching { grayscale(iconPixels, canvas, canvas, canvas, color) }.getOrNull()
                } else {
                    runCatching { grayscale(pixels, width, height, canvas, color) }.getOrNull()
                }
            if (gray != null && hasVisiblePixels(gray)) {
                replace(view, source, color, gray)
                report("MONO_ICON_GRAYSCALE")
                return
            }
        }
        // 京东：通知小图标本身就是带五官的小狗剪影，走任何"抠图/简化"都会把它抹成一块。
        // 这里直接原样上色，保留原始细节；小图标缺失或是实心块时才继续走下面的通用链路。
        val detailPkg = packageOf(view)
        if (detailPkg != null && detailPkg in DETAIL_ICON_PACKAGES) {
            val detail = runCatching { smallIconBitmap(view, canvas, color) }.getOrNull()
            if (detail != null && hasVisiblePixels(detail) && !isSolidBlock(detail)) {
                replace(view, source, color, detail)
                report("MONO_ICON_DETAIL")
                return
            }
        }
        // 应用图标（整块底板）优先用系统给的自适应图标前景层：那是应用自己提供的图案，
        // 比从像素里猜底板/图案可靠得多（酷狗概念版、微信这类）。
        if (pixels != null) {
            if (coveragePercent(pixels) >= 70) {
                // 第三方应用最靠谱的来源：通知自带的 smallIcon。App 本来就是按"状态栏单色"
                // 画的那张图，比从应用图标里猜底板/图案强得多；只在系统那张图是"整块底板"
                // （覆盖率 ≥70%，就是这次取图失败的情形）时才顶上去，其余情况保持原链路。
                val small = runCatching { smallIconBitmap(view, canvas, color) }.getOrNull()
                if (small != null && hasVisiblePixels(small) && !isSolidBlock(small)) {
                    replace(view, source, color, small)
                    report("MONO_ICON_SMALLICON")
                    if (diagSeen.add(diagKey(view, packageOf(view) ?: "?"))) {
                        ModuleLog.debug("Free") {
                            "MONO_ICON_SRC pkg=" + packageOf(view) +
                                " src=smallIcon ink=" + inkMaxDimension(small) * 100 / small.width + "%"
                        }
                    }
                    return
                }
                val layer = packageOf(view)?.let { adaptiveLayer(view, it) }
                if (layer != null) {
                    val rendered = runCatching { renderLayer(layer, canvas) }.getOrNull()
                    layerPixels = rendered
                    // 前景层必须是"图案本身"（周围透明）才直接当图形用；整层不透明的
                    // 多半是照片式头像/铺满图（豆包那种），留着给"照片式"兜底。
                    if (rendered != null && coveragePercent(rendered) < 70) {
                        pixels = rendered
                        width = canvas
                        height = canvas
                    }
                }
            }
        }
        // 个别通知的手绘字形优先（短信、未接来电）。
        val notification = notificationOf(view)
        val pkg = notificationString(notification, "getPackageName")
        val category = notificationString(notificationInner(notification), "getCategory")
        val tag = notificationString(notification, "getTag")
        val channel = notificationString(notificationInner(notification), "getChannelId")
        // 通知里带的包名偶尔和应用本身不一致（美团外卖：通知包名是美团、图标包名是外卖），
        // 所以再用图标视图的包名兜一次，否则手绘字形命中不了。
        val override =
            NotificationIconOverrides.pathFor(pkg, category, tag, channel)
                ?: packageOf(view)?.let {
                    NotificationIconOverrides.pathFor(it, category, tag, channel)
                }
        if (override != null) {
            val drawn =
                runCatching {
                    NotificationIconOverrides.render(override, color, canvas, targetHeight)
                }.getOrNull()
            if (drawn != null && hasVisiblePixels(drawn)) {
                replace(view, source, color, drawn)
                report("MONO_ICON_OVERRIDE")
                // 手绘字形在这里就返回了，补一条带包名的来源日志，方便确认命中的是哪个应用。
                val overridePkg = pkg ?: "?"
                if (diagSeen.add(diagKey(view, overridePkg))) {
                    ModuleLog.debug("Free") {
                        "MONO_ICON_SRC pkg=" + overridePkg +
                            " src=override canvas=" + canvas +
                            " ink=" + inkMaxDimension(drawn) * 100 / drawn.width + "%"
                    }
                }
                return
            }
        }
        var bitmap: Bitmap? = null
        if (pixels != null) {
            // 白底"底板 + 图案"的图标先整体分割；判定不通过再走原来的区域生长。
            val flat =
                if (coveragePercent(pixels) >= GLYPH_COVERAGE) {
                    runCatching { flatBackgroundMask(pixels, width, height) }.getOrNull()
                        ?.let { mask -> runCatching { paint(mask, width, height, color, canvas) }.getOrNull() }
                        ?.takeIf { hasVisiblePixels(it) }
                } else {
                    null
                }
            bitmap = flat ?: runCatching { glyph(pixels, width, height, color, canvas) }.getOrNull()
        }
        // 实心方块（抠图把整块底板留下了）没有信息量，改走"照片式"。
        if (bitmap != null && isSolidBlock(bitmap)) {
            bitmap = null
            report("MONO_ICON_SOLID")
        }
        if (bitmap == null || !hasVisiblePixels(bitmap)) {
            // 照片式：按亮度映射 alpha（人像类图标只能这样保留住长相）。
            val photo = layerPixels ?: pixels
            if (photo != null && width > 0) {
                val stencilled =
                    runCatching { stencil(photo, width, height, color, canvas) }.getOrNull()
                if (stencilled != null && hasVisiblePixels(stencilled) && !isSolidBlock(stencilled)) {
                    bitmap = stencilled
                    report("MONO_ICON_STENCIL")
                }
            }
        }
        if (bitmap == null || !hasVisiblePixels(bitmap)) {
            bitmap = runCatching { bubble(color, canvas) }.getOrNull() ?: return
            report("MONO_ICON_FALLBACK")
        } else {
            report("MONO_ICON_GLYPH")
        }
        // 墨迹只占画布一小块（< 35%）说明取出来的图形没信息量，换兜底气泡。
        if (inkMaxDimension(bitmap) * 100 / bitmap.width < 35) {
            val fallback = runCatching { bubble(color, canvas) }.getOrNull() ?: return
            report("MONO_ICON_TOO_SMALL")
            bitmap = fallback
        }
        replace(view, source, color, bitmap)
        val diagPkg = packageOf(view) ?: "?"
        if (diagSeen.add(diagKey(view, diagPkg))) {
            ModuleLog.debug("Free") {
                "MONO_ICON_SRC pkg=" + diagPkg +
                    " root=" + view.rootView.javaClass.simpleName +
                    " src=" + source.javaClass.simpleName +
                    " canvas=" + canvas +
                    " ink=" + inkMaxDimension(bitmap) * 100 / bitmap.width + "%"
            }
        }
    }

    private val diagSeen = Collections.synchronizedSet(HashSet<String>())

    /**
     * 诊断日志的去重键。
     *
     * 同一个包在状态栏和息屏显示各出一条，避免状态栏先记过之后 AOD 这条再也看不到；
     * 排查「AOD 没变」时首先要确认的正是 AOD 究竟有没有走到这里。
     */
    private fun diagKey(view: ImageView, pkg: String): String =
        (if (isKeyguardIcon(view)) "kg:" else "sb:") + pkg

    /**
     * 通知自带的 smallIcon → 目标颜色剪影。
     *
     * smallIcon 本来就是给状态栏用的单色小图（App 侧按规范画的），所以只取 alpha 上色，
     * 不走任何"抠底板"的启发式。取不到（旧通知没有 smallIcon、加载失败）返回 null，
     * 调用方继续原链路，不影响既有行为。
     */
    private fun smallIconBitmap(view: ImageView, canvas: Int, color: Int): Bitmap? {
        // notificationOf() 给的是 StatusBarStatusNotification，smallIcon 在内层 Notification 上。
        val sbn = notificationOf(view) ?: return null
        val inner = notificationInner(sbn) ?: return null
        val icon =
            runCatching {
                inner.javaClass.getMethod("getSmallIcon").invoke(inner)
            }.getOrNull() ?: return null
        val drawable =
            runCatching {
                icon.javaClass
                    .getMethod("loadDrawable", android.content.Context::class.java)
                    .invoke(icon, view.context) as? Drawable
            }.getOrNull() ?: return null
        val pixels = renderLayer(drawable, canvas) ?: return null
        val mask = IntArray(canvas * canvas)
        var ink = 0
        for (i in mask.indices) {
            val alpha = pixels[i] ushr 24
            mask[i] = alpha
            if (alpha > 16) ink++
        }
        // 空图或几乎铺满画布（整块方块）都没有信息量，交回原链路。
        if (ink < canvas * canvas * 2 / 100 || ink > canvas * canvas * 70 / 100) return null
        return paint(mask, canvas, canvas, color, canvas)
    }

    /** 墨迹包围盒的长边（alpha > 24 才算）。 */
    private fun inkMaxDimension(bitmap: Bitmap): Int {
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        var left = bitmap.width
        var top = bitmap.height
        var right = -1
        var bottom = -1
        for (y in 0 until bitmap.height) {
            for (x in 0 until bitmap.width) {
                if ((pixels[y * bitmap.width + x] ushr 24) > 24) {
                    if (x < left) left = x
                    if (x > right) right = x
                    if (y < top) top = y
                    if (y > bottom) bottom = y
                }
            }
        }
        if (right < left) return 0
        return maxOf(right - left + 1, bottom - top + 1)
    }

    /** 照片式：去掉近白底板后按亮度映射 alpha，人像/照片类图标靠它保住长相。 */
    private fun stencil(
        pixels: IntArray,
        width: Int,
        height: Int,
        color: Int,
        canvas: Int,
    ): Bitmap? {
        val out = IntArray(pixels.size)
        val colorAlpha = Color.alpha(color)
        val rgb = color and 0x00FFFFFF
        var kept = 0
        for (index in pixels.indices) {
            val pixel = pixels[index]
            val alpha = pixel ushr 24
            if (alpha <= 8) continue
            val r = (pixel shr 16) and 0xFF
            val g = (pixel shr 8) and 0xFF
            val b = pixel and 0xFF
            // 接近纯白 → 视为底板
            if (minOf(255 - r, 255 - g, 255 - b) < 28) continue
            val luma = (r * 299 + g * 587 + b * 114) / 1000
            val shaped = (((255 - luma) * 1.15f).toInt()).coerceIn(20, 255)
            val outAlpha = shaped * alpha / 255
            if (outAlpha <= 8) continue
            out[index] = ((outAlpha * colorAlpha / 255) shl 24) or rgb
            kept++
        }
        if (kept * 100 / pixels.size < 3) return null
        val source = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        source.setPixels(out, 0, width, 0, 0, width, height)
        return fit(source, canvas)
    }

    /** 位移到画布后仍然近乎实心（覆盖率很高）→ 判定为无效图形。 */
    private fun isSolidBlock(bitmap: Bitmap): Boolean {
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        var visible = 0
        for (pixel in pixels) if ((pixel ushr 24) > 8) visible++
        return visible * 100 / pixels.size.coerceAtLeast(1) >= 80
    }

    /**
     * 取出图案的 alpha 并上色。
     *
     * 透明底 → 直接用 alpha；整块底板 → 从包围盒四边向内区域生长把底板吃掉，
     * 再把与底板同色的"孔"打透明，最后清碎点。
     */
    private fun glyphMask(pixels: IntArray, width: Int, height: Int): IntArray? {
        val total = width * height
        var opaque = 0
        for (pixel in pixels) if ((pixel ushr 24) >= 250) opaque++
        if (opaque * 100 / total < GLYPH_COVERAGE) {
            return IntArray(total) { pixels[it] ushr 24 }
        }
        var left = width
        var top = height
        var right = -1
        var bottom = -1
        for (y in 0 until height) {
            for (x in 0 until width) {
                if ((pixels[y * width + x] ushr 24) >= 8) {
                    if (x < left) left = x
                    if (x > right) right = x
                    if (y < top) top = y
                    if (y > bottom) bottom = y
                }
            }
        }
        if (right < left || bottom < top) return null
        val background = BooleanArray(total)
        val queue = IntArray(total)
        var head = 0
        var tail = 0
        fun seed(x: Int, y: Int) {
            if (x < left || x > right || y < top || y > bottom) return
            val index = y * width + x
            if (background[index]) return
            if ((pixels[index] ushr 24) < GROW_MIN_ALPHA) return
            background[index] = true
            queue[tail++] = index
        }
        for (x in left..right) {
            seed(x, top)
            seed(x, bottom)
        }
        for (y in top..bottom) {
            seed(left, y)
            seed(right, y)
        }
        if (tail == 0) return null
        while (head < tail) {
            val index = queue[head++]
            val x = index % width
            val y = index / width
            val current = pixels[index]
            for (direction in 0 until 4) {
                val nx = x + if (direction == 0) -1 else if (direction == 1) 1 else 0
                val ny = y + if (direction == 2) -1 else if (direction == 3) 1 else 0
                if (nx < left || nx > right || ny < top || ny > bottom) continue
                val next = ny * width + nx
                if (background[next]) continue
                val neighbour = pixels[next]
                if ((neighbour ushr 24) < GROW_MIN_ALPHA) continue
                if (colorDistance(current, neighbour) > GROW_TOLERANCE) continue
                background[next] = true
                queue[tail++] = next
            }
        }
        val palette = backgroundPalette(pixels, background)
        val mask = IntArray(total)
        for (index in 0 until total) {
            if (background[index]) continue
            val pixel = pixels[index]
            if ((pixel ushr 24) <= 8) continue
            var distance = Int.MAX_VALUE
            for (color in palette) {
                val d = colorDistance(pixel, color)
                if (d < distance) distance = d
            }
            if (distance <= HOLE_DISTANCE) continue
            mask[index] = pixel ushr 24
        }
        // 碎点清理
        // 碎点阈值按包围盒面积算，不能写死像素数：2K/高 DPI 机型的画布更大，
        // 固定 24px 会把本该保留的小笔画也当碎点删掉。
        val minSize = maxOf(4, ((right - left + 1) * (bottom - top + 1) * SPECK_FRACTION).toInt())
        val seen = BooleanArray(total)
        val stack = IntArray(total)
        val cells = IntArray(total)
        var ink = 0
        for (index in 0 until total) {
            if (seen[index] || mask[index] <= 8) continue
            var count = 0
            var sp = 0
            stack[sp++] = index
            seen[index] = true
            while (sp > 0) {
                val current = stack[--sp]
                cells[count++] = current
                val x = current % width
                val y = current / width
                for (direction in 0 until 4) {
                    val nx = x + if (direction == 0) -1 else if (direction == 1) 1 else 0
                    val ny = y + if (direction == 2) -1 else if (direction == 3) 1 else 0
                    if (nx < 0 || nx >= width || ny < 0 || ny >= height) continue
                    val next = ny * width + nx
                    if (seen[next] || mask[next] <= 8) continue
                    seen[next] = true
                    stack[sp++] = next
                }
            }
            if (count < minSize) {
                for (i in 0 until count) mask[cells[i]] = 0
            } else {
                ink += count
            }
        }
        if (ink * 100 / total < 2) return null
        return mask
    }

    /**
     * 白底应用图标：ColorOS 常把图标做成"浅色圆角底板 + 彩色图案"（美团就是白底黄袋鼠）。
     * 区域生长对高亮底板不稳，容易把图案边缘一起吃成"鱼形"；这里先取四角底色，
     * 把与底色接近的像素整体去掉，剩下的图案直接上色。
     *
     * 只处理"四角接近纯白"的图标：深色底板、照片式图标不受影响，仍走原链路。
     */
    private fun flatBackgroundMask(pixels: IntArray, width: Int, height: Int): IntArray? {
        if (coveragePercent(pixels) < GLYPH_COVERAGE) return null
        val limit = minOf(width, height) * 20 / 100
        val samples = IntArray(4)
        for (corner in 0 until 4) {
            val stepX = if (corner == 0 || corner == 2) 1 else -1
            val stepY = if (corner == 0 || corner == 1) 1 else -1
            val originX = if (stepX > 0) 0 else width - 1
            val originY = if (stepY > 0) 0 else height - 1
            var found = 0
            var distance = 0
            while (distance <= limit) {
                val x = originX + stepX * distance
                val y = originY + stepY * distance
                val pixel = pixels[y * width + x]
                if ((pixel ushr 24) >= 200) {
                    found = pixel
                    break
                }
                distance++
            }
            if (found == 0) return null
            samples[corner] = found
        }
        val base = samples[0]
        for (index in 1 until samples.size) {
            if (colorDistance(samples[index], base) > 24) return null
        }
        // 只认浅色/白色底板：深色底板的图案化处理交给原来的区域生长。
        val r = (base shr 16) and 0xFF
        val g = (base shr 8) and 0xFF
        val b = base and 0xFF
        if ((r * 299 + g * 587 + b * 114) / 1000 < 235) return null
        val mask = IntArray(pixels.size)
        var ink = 0
        for (index in pixels.indices) {
            val pixel = pixels[index]
            val alpha = pixel ushr 24
            if (alpha <= 8) continue
            if (colorDistance(pixel, base) <= 26) continue
            mask[index] = alpha
            ink++
        }
        if (ink * 100 / pixels.size < 8) return null
        return mask
    }

    /** 生长出来的背景区域的调色板（覆盖 95% 像素），用来判断哪些是"孔"。 */
    private fun backgroundPalette(pixels: IntArray, background: BooleanArray): List<Int> {
        val counts = IntArray(512)
        val sumR = LongArray(512)
        val sumG = LongArray(512)
        val sumB = LongArray(512)
        var total = 0
        for (index in pixels.indices) {
            if (!background[index]) continue
            val pixel = pixels[index]
            val r = (pixel shr 16) and 0xFF
            val g = (pixel shr 8) and 0xFF
            val b = pixel and 0xFF
            val key = ((r shr 5) shl 6) or ((g shr 5) shl 3) or (b shr 5)
            counts[key]++
            sumR[key] += r.toLong()
            sumG[key] += g.toLong()
            sumB[key] += b.toLong()
            total++
        }
        if (total == 0) return emptyList()
        val colors = ArrayList<Int>()
        var accumulated = 0
        for (key in (0 until 512).sortedByDescending { counts[it] }) {
            val count = counts[key]
            if (count == 0) break
            colors.add(
                (0xFF shl 24) or
                    ((sumR[key] / count).toInt() shl 16) or
                    ((sumG[key] / count).toInt() shl 8) or
                    (sumB[key] / count).toInt(),
            )
            accumulated += count
            if (accumulated * 100 / total >= 95) break
        }
        return colors
    }

    private fun glyph(
        pixels: IntArray,
        width: Int,
        height: Int,
        color: Int,
        canvas: Int,
    ): Bitmap? {
        val mask = glyphMask(pixels, width, height) ?: return null
        return paint(mask, width, height, color, canvas)
    }

    private fun paint(mask: IntArray, width: Int, height: Int, color: Int, canvas: Int): Bitmap? {
        var left = width
        var top = height
        var right = -1
        var bottom = -1
        for (y in 0 until height) {
            for (x in 0 until width) {
                if (mask[y * width + x] > 8) {
                    if (x < left) left = x
                    if (x > right) right = x
                    if (y < top) top = y
                    if (y > bottom) bottom = y
                }
            }
        }
        if (right < left || bottom < top) return null
        val colorAlpha = Color.alpha(color)
        val rgb = color and 0x00FFFFFF
        val out = IntArray(mask.size)
        for (index in mask.indices) {
            val alpha = mask[index]
            if (alpha <= 8) continue
            out[index] = ((alpha * colorAlpha / 255) shl 24) or rgb
        }
        val source = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        source.setPixels(out, 0, width, 0, 0, width, height)
        return fit(source, canvas)
    }

    /** 等比铺满固定画布：所有图标落屏大小一致。 */
    private fun fit(source: Bitmap, canvas: Int): Bitmap? {
        val width = source.width
        val height = source.height
        val pixels = IntArray(width * height)
        source.getPixels(pixels, 0, width, 0, 0, width, height)
        var left = width
        var top = height
        var right = -1
        var bottom = -1
        for (y in 0 until height) {
            for (x in 0 until width) {
                if ((pixels[y * width + x] ushr 24) > 8) {
                    if (x < left) left = x
                    if (x > right) right = x
                    if (y < top) top = y
                    if (y > bottom) bottom = y
                }
            }
        }
        if (right < left || bottom < top) {
            source.recycle()
            return null
        }
        val boxW = right - left + 1
        val boxH = bottom - top + 1
        val target = if (targetHeight > 0) targetHeight.toFloat() else canvas * HEIGHT_FILL
        // 统一按高度对齐；宽度放到画布 100%，宽图形也能尽量顶到同一高度。
        val scale = minOf(target / boxH, canvas.toFloat() / boxW)
        val drawW = (boxW * scale).toInt().coerceIn(1, canvas)
        val drawH = (boxH * scale).toInt().coerceIn(1, canvas)
        val offsetX = (canvas - drawW) / 2
        val offsetY = (canvas - drawH) / 2
        val out = Bitmap.createBitmap(canvas, canvas, Bitmap.Config.ARGB_8888)
        Canvas(out).drawBitmap(
            source,
            Rect(left, top, right + 1, bottom + 1),
            Rect(offsetX, offsetY, offsetX + drawW, offsetY + drawH),
            Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG),
        )
        source.recycle()
        return out
    }

    /**
     * 兜底：把原图标转成黑白灰三阶，保留原图长相。
     *
     * 用户 2026-12-12 定：抠不到主体的图标（照片式 launcher 图）不要一个个适配，
     * 直接用原图标做黑白灰。亮度换灰阶、保留 alpha；以中灰为轴拉高对比（1.55），
     * 暗部压黑、亮部提亮，否则整块发灰在状态栏里看不清；
     * 状态栏是浅色（目标色为深色）时整体反相，保证在浅底状态栏也能看清。
     */
    private fun grayscale(
        pixels: IntArray,
        width: Int,
        height: Int,
        canvas: Int,
        color: Int,
    ): Bitmap? {
        if (width <= 0 || height <= 0) return null
        val targetLuma =
            (((color shr 16) and 0xFF) * 299 + ((color shr 8) and 0xFF) * 587 + (color and 0xFF) * 114) /
                1000
        val invert = targetLuma < 128
        val out = IntArray(pixels.size)
        var visible = 0
        for (index in pixels.indices) {
            val pixel = pixels[index]
            val alpha = pixel ushr 24
            if (alpha <= 8) continue
            val r = (pixel shr 16) and 0xFF
            val g = (pixel shr 8) and 0xFF
            val b = pixel and 0xFF
            val luma = (r * 299 + g * 587 + b * 114) / 1000
            // 加深：以中灰为轴拉对比，暗部压到黑、亮部提亮，避免整块发灰看不清
            var shaped = ((luma - 128) * 1.55f + 128f).toInt().coerceIn(0, 255)
            if (invert) shaped = 255 - shaped
            val value = shaped
            out[index] = (alpha shl 24) or (value shl 16) or (value shl 8) or value
            visible++
        }
        if (visible * 100 / pixels.size < 2) return null
        val source = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        source.setPixels(out, 0, width, 0, 0, width, height)
        return fit(source, canvas)
    }

    /** 统一占位图形：一个气泡（圆形 + 左下小尾巴）。 */
    private fun bubble(color: Int, canvas: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(canvas, canvas, Bitmap.Config.ARGB_8888)
        val path = Path()
        val centerX = canvas * 0.53f
        val centerY = canvas * 0.44f
        val radius = canvas * 0.40f
        path.addCircle(centerX, centerY, radius, Path.Direction.CW)
        val tail = Path()
        tail.moveTo(centerX - radius * 0.62f, centerY + radius * 0.62f)
        tail.lineTo(centerX - radius * 1.05f, centerY + radius * 1.22f)
        tail.lineTo(centerX - radius * 0.10f, centerY + radius * 0.92f)
        tail.close()
        path.op(tail, Path.Op.UNION)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = color
        Canvas(bitmap).drawPath(path, paint)
        return bitmap
    }

    private fun replace(view: ImageView, source: Drawable, color: Int, bitmap: Bitmap) {
        val replacement = SizedBitmapDrawable(view.resources, bitmap, bitmap.width, bitmap.height)
        replacements[view] = Replacement(source, color, replacement)
        view.imageTintList = null
        view.colorFilter = null
        view.setImageDrawable(replacement)
    }

    private fun targetCanvas(view: ImageView): Int {
        val drawn = drawingSizePx(view)
        val scale = iconScale(view)
        return (drawn / scale.coerceIn(0.05f, 4f)).toInt().coerceIn(24, 320)
    }

    private fun drawingSizePx(view: ImageView): Int {
        if (drawingSize > 0) return drawingSize
        val value =
            runCatching {
                val resources = view.resources
                val id =
                    resources.getIdentifier(
                        "status_bar_icon_drawing_size",
                        "dimen",
                        "com.android.systemui",
                    )
                if (id == 0) 0 else resources.getDimensionPixelSize(id)
            }.getOrDefault(0)
        if (value > 0) drawingSize = value
        return if (value > 0) value else 48
    }

    /**
     * 目标字形高度（画布像素）：直接用系统自己的 status_bar_icon_drawing_size。
     *
     * 系统就是按这个尺寸画通知图标的，它本身已经和时钟对齐；我们只是不额外放大
     * （之前按画布 92% 铺满会把它再放大一截），换分辨率/密度时跟着系统一起缩放。
     */
    private fun targetHeightPx(view: ImageView, canvas: Int): Int =
        drawingSizePx(view).coerceIn(8, canvas)

    private fun iconScale(view: ImageView): Float {
        if (!scaleFieldResolved) {
            scaleFieldResolved = true
            var type: Class<*>? = view.javaClass
            while (type != null && type != View::class.java) {
                val field = runCatching { type.getDeclaredField("mIconScale") }.getOrNull()
                if (field != null) {
                    field.apply { isAccessible = true }
                    scaleField = field
                    break
                }
                type = type.superclass
            }
        }
        val value = runCatching { scaleField?.getFloat(view) }.getOrNull()
        return value?.takeIf { it > 0.01f && it.isFinite() } ?: 1f
    }

    private fun bitmapSize(view: ImageView, source: Drawable): Pair<Int, Int> {
        val width = source.intrinsicWidth.takeIf { it in 1..512 }
            ?: view.width.takeIf { it in 1..512 }
            ?: 96
        val height = source.intrinsicHeight.takeIf { it in 1..512 }
            ?: view.height.takeIf { it in 1..512 }
            ?: 96
        return width to height
    }

    private fun render(view: ImageView, source: Drawable, width: Int, height: Int): IntArray? {
        val probe =
            runCatching { source.constantState?.newDrawable(view.resources)?.mutate() }
                .getOrNull() ?: return null
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val oldBounds = probe.copyBounds()
        try {
            probe.setTintList(null)
            probe.setTintMode(null)
            probe.setColorFilter(null)
            probe.setBounds(0, 0, width, height)
            probe.draw(canvas)
        } finally {
            probe.bounds = oldBounds
        }
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        bitmap.recycle()
        return pixels
    }

    private fun hasVisiblePixels(bitmap: Bitmap): Boolean {
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        var visible = 0
        for (pixel in pixels) if ((pixel ushr 24) > 8) visible++
        return visible * 100 / pixels.size.coerceAtLeast(1) >= 1
    }

    private fun colorDistance(a: Int, b: Int): Int =
        maxOf(
            kotlin.math.abs(((a shr 16) and 0xFF) - ((b shr 16) and 0xFF)),
            kotlin.math.abs(((a shr 8) and 0xFF) - ((b shr 8) and 0xFF)),
            kotlin.math.abs((a and 0xFF) - (b and 0xFF)),
        )

    private fun coveragePercent(pixels: IntArray): Int {
        if (pixels.isEmpty()) return 0
        var opaque = 0
        for (pixel in pixels) if ((pixel ushr 24) >= 250) opaque++
        return opaque * 100 / pixels.size
    }

    private val adaptiveCache = HashMap<String, Drawable?>()

    /** 应用的自适应图标：有 Android 13 单色层就用单色层，否则用前景层（图案本身）。 */
    private fun adaptiveLayer(view: ImageView, pkg: String): Drawable? {
        if (adaptiveCache.containsKey(pkg)) return adaptiveCache[pkg]
        val layer =
            runCatching {
                val icon = view.context.packageManager.getApplicationIcon(pkg)
                if (icon is AdaptiveIconDrawable) icon.monochrome ?: icon.foreground else null
            }.getOrNull()
        adaptiveCache[pkg] = layer
        return layer
    }

    /** 直接画一个 drawable（不改它的 tint，只在绘制期间临时设 bounds）。 */
    private fun renderLayer(drawable: Drawable, size: Int): IntArray? {
        if (size <= 0) return null
        return runCatching {
            val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val oldBounds = drawable.copyBounds()
            try {
                drawable.setBounds(0, 0, size, size)
                drawable.draw(canvas)
            } finally {
                drawable.bounds = oldBounds
            }
            val pixels = IntArray(size * size)
            bitmap.getPixels(pixels, 0, size, 0, 0, size, size)
            bitmap.recycle()
            pixels
        }.getOrNull()
    }

    /** StatusBarIconView 上的 StatusBarNotification（可能为 null）。 */
    private fun notificationOf(view: View): Any? {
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

    /** StatusBarNotification → Notification。 */
    private fun notificationInner(notification: Any?): Any? =
        runCatching {
            notification?.javaClass?.getMethod("getNotification")?.invoke(notification)
        }.getOrNull()

    private fun notificationString(target: Any?, method: String): String? =
        runCatching {
            target?.javaClass?.getMethod(method)?.invoke(target) as? String
        }.getOrNull()?.takeIf { it.isNotEmpty() }

    /** 通知包名：先取 StatusBarNotification，再退回 mSlot 前缀。 */
    private fun packageOf(view: View): String? {
        notificationString(notificationOf(view), "getPackageName")?.let { return it }
        var type: Class<*>? = view.javaClass
        while (type != null && type != View::class.java) {
            val field = runCatching { type.getDeclaredField("mSlot") }.getOrNull()
            if (field != null) {
                field.apply { isAccessible = true }
                val slot = runCatching { field.get(view) as? String }.getOrNull()
                if (!slot.isNullOrEmpty()) return slot.substringBefore('|').takeIf { it.isNotEmpty() }
            }
            type = type.superclass
        }
        return null
    }

    private fun isNotificationIcon(view: ImageView): Boolean {
        if (notificationIcons[view] == true) return true
        var parent: ViewParent? = view.parent
        var inArea = false
        var depth = 0
        while (parent is View && depth < 16) {
            val candidate = parent
            if (candidate is ViewGroup &&
                candidate.javaClass.name.contains("NotificationIconContainer")
            ) {
                inArea = true
            }
            if (candidate.id != View.NO_ID) {
                val name =
                    runCatching { candidate.resources.getResourceEntryName(candidate.id) }
                        .getOrNull()
                if (name == "notificationIcons" || name == "notification_icon_area") {
                    inArea = true
                }
            }
            parent = candidate.parent
            depth++
        }
        // 状态栏：必须在通知图标区里且挂在状态栏窗口下（原判据，保持不变）。
        // 息屏显示（AOD）：图标挂在 KeyguardRootView 下，容器名可能是厂商自己的，
        // 只认「钥匙屏根 + StatusBarIconView」——钥匙屏里只有通知图标是这个类。
        val matched =
            if (isKeyguardIcon(view)) {
                inArea || view.javaClass.name.contains("StatusBarIconView")
            } else {
                inArea && view.rootView.javaClass.name.contains("StatusBarWindowView")
            }
        if (!matched) {
            diagnoseKeyguardIcon(view)
            return false
        }
        notificationIcons[view] = true
        return true
    }

    /**
     * 钥匙屏 / 息屏显示的根视图。
     *
     * AOD 没有状态栏窗口，图标树挂在 KeyguardRootView 下；厂商也可能换成 AOD 自己的容器，
     * 所以按名字同时认这两类根。未挂载的视图 rootView 是它自己，这里返回 false，
     * 由 [hookAttachment] 在挂载后再判一次。
     */
    private fun isKeyguardIcon(view: View): Boolean {
        val name = view.rootView.javaClass.name
        return name.contains("KeyguardRootView") ||
            name.contains("KeyguardView") ||
            name.contains("KeyguardScene") ||
            name.lowercase().contains("aod")
    }

    /**
     * 当前图标该用的颜色。
     *
     * 状态栏由系统通过 setDecorColor 给（[lastColors]）；息屏显示不给，颜色落在
     * StatusBarIconView 的 mIconColor 上（doze 时是白色）。字段都读不到、但确实是
     * 钥匙屏图标时用纯白：AOD 本来就是黑底浅色字。
     */
    private fun colorOf(view: ImageView): Int? {
        lastColors[view]?.let { return it }
        for (name in COLOR_FIELDS) {
            val value = OemReflection.readField(view, name) as? Int ?: continue
            if (Color.alpha(value) != 0) return value
        }
        return if (isKeyguardIcon(view)) Color.WHITE else null
    }

    /**
     * 诊断：钥匙屏下没能认成通知图标的 ImageView，首次出现时记下类名与父链。
     *
     * 只写一次；AOD 每一帧都会走绘制，不做去重会把日志刷爆。
     */
    private fun diagnoseKeyguardIcon(view: ImageView) {
        if (view.drawable == null || !isKeyguardIcon(view)) return
        val chain = StringBuilder(view.javaClass.name)
        var parent: ViewParent? = view.parent
        var depth = 0
        while (parent is View && depth < 6) {
            chain.append(" < ").append(parent.javaClass.name)
            parent = parent.parent
            depth++
        }
        if (keyguardSeen.add(chain.toString())) {
            ModuleLog.debug("Free") { "MONO_ICON_KG_VIEW " + chain }
        }
    }

    private class SizedBitmapDrawable(
        res: android.content.res.Resources,
        bitmap: Bitmap,
        private val fixedWidth: Int,
        private val fixedHeight: Int,
    ) : BitmapDrawable(res, bitmap) {
        override fun getIntrinsicWidth(): Int = fixedWidth

        override fun getIntrinsicHeight(): Int = fixedHeight
    }

    private fun report(code: String) {
        if (reported.add(code)) ModuleLog.debug("Free") { code }
    }
}