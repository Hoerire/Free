package io.github.hoerire.free.hook

import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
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
import io.github.hoerire.free.R
import io.github.hoerire.free.config.StatusTickerIconMode
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.logic.MonoIconLogic
import io.github.hoerire.free.logic.NotificationIconScope
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import java.util.Collections
import java.util.WeakHashMap
import io.github.hoerire.free.config.KnownPackages

/**
 * 单色通知图标（"系统相关 → 状态图标 → 单色图标"）。
 *
 * 只做一件事：按包名从 PackageManager 取**应用图标**（唯一来源，不解析通知内容 /
 * 通知 smallIcon / 群头像 / category / tag / channel），把其中的**图案**取出来，
 * 涂成状态栏自己的图标色。
 *
 * 1. 透明底的线稿/剪影（覆盖率 < 70%）→ 原样保留 alpha；
 * 2. 带底板的（ColorOS 会把应用图标画成圆角方块）→ 从包围盒四边向内区域生长，
 *    把底板、渐变、柔光阴影一起吃掉；图案边缘是硬跳变，生长停下来；
 * 3. 剩下的像素里，与底板调色板色差 ≤ 40 的视为"孔"（企鹅的肚子和眼睛、气泡高光），
 *    打透明——亮色页面（深色 tint）保持这套既有语义；暗色页面（亮色 tint）则反过来把
 *    被外轮廓包围的内部透明孔填实（只填不与画布边界连通的连通域），避免透出深色底变成
 *    "幽灵"，同时外部透明背景不变；
 * 4. 再按连通块清掉贴边碎点；所有图形铺进同一块固定画布、统一上色，落屏尺寸一致；
 * 5. 不透明彩色底板 + 深色线稿的自适应前景（Tiger Trade）走独立的线稿对比度提取分支；
 * 6. 真取不出图案（照片/复杂底）→ 仍用应用图标做黑白灰兜底；
 * 7. 只有包名为空或应用图标取不到/渲染失败 → 画一个统一的气泡占位。
 */
internal class NotificationIconMonoHook(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
) {
    internal companion object {
        /** 位图渲染的超采样倍数：与 [MonoIconLogic.SUPERSAMPLE] 共用，所有表面一致。 */
        const val SUPERSAMPLE = MonoIconLogic.SUPERSAMPLE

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

        /**
         * 强制走黑白灰的应用：这些图标的主体抠不干净，抠出来会丢细节（美团的袋鼠就是
         * 典型），所以不做抠图/重绘，直接用原应用图标做黑白灰。
         */
        val FORCE_GRAYSCALE_PACKAGES: Set<String> = setOf(MonoIconLogic.MEITUAN_PACKAGE)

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
    /** view → 命中时的根视图；根视图变化（如被挪进通知架/面板）后缓存自动失效。 */
    private val notificationIcons = WeakHashMap<ImageView, View>()
    private val keyguardSeen = Collections.synchronizedSet(HashSet<String>())

    /** 已挂钩的 AOD 图标行类（由插件 APK 的 ClassLoader 加载，按类名去重）。 */
    private val egHooked = Collections.synchronizedSet(HashSet<String>())
    private val reported = Collections.synchronizedSet(HashSet<String>())

    private var drawingSize = -1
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
        ModuleLog.debug(ModuleLog.TAG) { "MONO_ICON_AOD_EG_HOOK " + type.name }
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
                        val mono = runCatching { monoAodDrawable(host, pkg) }.getOrNull()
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
                        runCatching { replaceEgIcon(host, pkg) }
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

    private fun replaceEgIcon(host: View, pkg: String) {
        val map = OemReflection.readField(host, "mIconMap") as? MutableMap<Any?, Any?> ?: return
        val mono = monoAodDrawable(host, pkg) ?: return
        map[pkg] = mono
        host.postInvalidate()
        if (diagSeen.add("aod:" + pkg)) {
            ModuleLog.debug(ModuleLog.TAG) { "MONO_ICON_AOD_ICON pkg=" + pkg + " src=update" }
        }
    }

    /**
     * 一条通知的图标 → 单色 Drawable。
     *
     * 尺寸取 NotificationView 自己的 mIconSize（dp_16 对应的像素），颜色取它的
     * 「更多」文字色（AOD 前景色，通常纯白）。只按包名取应用图标，不再读取通知图标内容；
     * 取图完全复用状态栏/滚动通知那一套。
     */
    private fun monoAodDrawable(host: View, pkg: String): Drawable? {
        val fallbackSize = (16f * host.resources.displayMetrics.density).toInt().coerceIn(8, 512)
        val size =
            (OemReflection.readField(host, "mIconSize") as? Int)?.takeIf { it in 8..512 }
                ?: fallbackSize
        val color =
            (OemReflection.readField(host, "mMoreTextPaint") as? Paint)?.color
                ?.takeIf { Color.alpha(it) != 0 }
                ?: Color.WHITE
        val bitmap = renderMonoIcon(host.context, null, pkg, color, size) ?: return null
        if (diagSeen.add("aod:" + pkg)) {
            ModuleLog.debug(ModuleLog.TAG) {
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
     * 单色图标的唯一渲染入口：状态栏通知图标（[onView]）、滚动通知、AOD 全部走这里。
     *
     * 统一链路：
     * 1. 只按包名从 PackageManager 取应用图标（完全忽略通知自带的 source 图标内容），
     *    统一经过包名适配（QQ/豆包/番茄/美团/游戏/手绘描摹等）与 [renderAppIconMono]；
     * 2. 统一按 [MonoIconLogic.SUPERSAMPLE] 倍超采样出图，再用预乘 alpha 方框下采样
     *    回目标画布（各表面的 canvas 尺寸、targetHeight 与颜色由调用方决定）；
     *    方块拦截和抗锯齿/毛边修复因此同时覆盖状态栏与滚动通知；
     * 3. 包名为空或应用图标取不到时返回统一占位气泡。
     *
     * @param pkg 应用包名。
     * @param color 目标颜色（状态栏 tint / 滚动条前景色 / AOD 前景色）。
     * @param canvas 最终位图边长（各表面自己的图标槽栅格尺寸）。
     * @param targetHeight 最终位图里图形包围盒的目标高度；0 表示按 HEIGHT_FILL 自适应
     *   （滚动通知/AOD 保持原尺寸比例，状态栏传 drawing size）。
     */
    fun renderMonoIcon(
        context: android.content.Context,
        @Suppress("UNUSED_PARAMETER") source: Drawable?,
        pkg: String?,
        color: Int,
        canvas: Int,
        targetHeight: Int = 0,
    ): Bitmap? {
        if (canvas <= 0) return null
        val surface = MonoIconLogic.planMonoIconSurface(canvas, targetHeight)
        val rendered =
            renderAppIconMono(
                context = context,
                pkg = pkg,
                color = color,
                canvas = surface.renderCanvasPx,
                targetHeight = surface.renderTargetHeightPx,
            ) ?: return null
        val bitmap =
            downsampleToCanvas(
                source = rendered,
                targetCanvas = surface.canvasPx,
                factor = surface.factor,
                resources = context.resources,
            ) ?: return null
        val diagPkg = pkg?.takeIf { it.isNotEmpty() } ?: "?"
        if (diagSeen.add("render:" + diagPkg)) {
            ModuleLog.debug(ModuleLog.TAG) {
                "MONO_ICON_SRC pkg=" + diagPkg +
                    " src=appIcon canvas=" + canvas +
                    " ink=" + inkMaxDimension(bitmap) * 100 / bitmap.width + "%"
            }
        }
        return bitmap
    }

    /**
     * 默认应用图标的候选提取顺序：plateInk（Tiger）→ 四角白底分割 → 区域生长 glyph → stencil。
     * 每个候选都做「不是整块底板」校验，防止整块应用图标被当成单色图案返回。
     */
    private fun extractDefaultMono(
        pixels: IntArray,
        canvas: Int,
        color: Int,
        fillHoles: Boolean,
        plateInkAllowed: Boolean,
        targetHeight: Int,
    ): Bitmap? {
        if (canvas <= 0) return null
        if (plateInkAllowed) {
            val plateInk =
                runCatching {
                    plateInkBitmap(pixels, canvas, canvas, color, canvas, targetHeight)
                }.getOrNull()
            if (plateInk != null && hasVisiblePixels(plateInk)) {
                return plateInk
            }
        }
        // 主题/图标包的「负片」图标：整块不透明底板 + 透明挖空图案（白底镂空音符/企鹅等）。
        // 必须在 glyph/平底分割之前处理，否则会把整块底板当图案或由 stencil 产出反相图形。
        val negativePlateGround =
            runCatching {
                MonoIconLogic.extractNegativePlateGlyph(
                    IntArray(canvas * canvas) { index -> (pixels[index] ushr 24) and 0xFF },
                    canvas,
                    canvas,
                )
            }.getOrNull()
        if (negativePlateGround != null) {
            val negativeMask =
                if (fillHoles) {
                    MonoIconLogic.fillEnclosedTransparent(
                        negativePlateGround,
                        canvas,
                        canvas,
                    )
                } else {
                    negativePlateGround
                }
            val painted =
                runCatching {
                    paint(negativeMask, canvas, canvas, color, canvas, targetHeight)
                }.getOrNull()
            if (painted != null && hasVisiblePixels(painted)) {
                report("MONO_ICON_THEME_NEGATIVE")
                return painted
            }
        }
        if (coveragePercent(pixels) >= GLYPH_COVERAGE) {
            val flatMask =
                runCatching { flatBackgroundMask(pixels, canvas, canvas, fillHoles) }
                    .getOrNull()
            val flat =
                if (flatMask != null &&
                    !MonoIconLogic.isBackdropPlateMask(flatMask, canvas, canvas)
                ) {
                    runCatching {
                        paint(flatMask, canvas, canvas, color, canvas, targetHeight)
                    }.getOrNull()
                        ?.takeIf { hasVisiblePixels(it) }
                } else {
                    null
                }
            if (flat != null) return flat
        }
        val glyphBitmap =
            runCatching {
                glyph(pixels, canvas, canvas, color, canvas, fillHoles, targetHeight)
            }.getOrNull()
                ?.takeIf { hasVisiblePixels(it) }
        if (glyphBitmap != null) return glyphBitmap
        // 主题/图标包的深色或彩色整块底板：沿用同一套「四角取底色 → 去底」逻辑，但允许
        // 任意底色（不限白底）。放在 glyph 之后、stencil 之前，替代原先会反相明暗的 stencil：
        // 黑底白图案会被正确抽成白色图案，而不是「白色底板挖掉图案」。
        if (coveragePercent(pixels) >= GLYPH_COVERAGE) {
            val themeFlatMask =
                runCatching {
                    flatBackgroundMask(
                        pixels,
                        canvas,
                        canvas,
                        fillHoles,
                        requireLightBase = false,
                    )
                }.getOrNull()
            val themeFlat =
                if (themeFlatMask != null &&
                    !MonoIconLogic.isBackdropPlateMask(themeFlatMask, canvas, canvas)
                ) {
                    runCatching {
                        paint(themeFlatMask, canvas, canvas, color, canvas, targetHeight)
                    }.getOrNull()
                        ?.takeIf { hasVisiblePixels(it) }
                } else {
                    null
                }
            if (themeFlat != null) {
                report("MONO_ICON_THEME_FLAT")
                return themeFlat
            }
        }
        // 照片式：按亮度映射 alpha（人像类图标只能这样保留住长相）。
        val stencilled =
            runCatching {
                stencil(pixels, canvas, canvas, color, canvas, fillHoles, targetHeight)
            }.getOrNull()
                ?.takeIf { hasVisiblePixels(it) }
        if (stencilled != null) report("MONO_ICON_STENCIL")
        return stencilled
    }

    /**
     * 应用图标唯一来源的单色渲染链路。
     *
     * 1. 只从 PackageManager.getApplicationIcon(pkg) 取应用图标并完整渲染到像素
     *    （包含自适应图标的背景 + 前景，不再从通知 smallIcon / 通知图标取图）；
     * 2. 按包名策略处理：
     *    - 美团 com.sankuai.meituan：强制对应用图标做黑白灰（沿用 4.2 旧灰度映射），
     *      不做抠图/剪影；
     *    - 手绘 / 描摹字形包名特例（NotificationIconOverrides）：只按 pkg 匹配
     *      （不读通知 category / tag / channel），命中即直接渲染字形，不恢复
     *      旧的通知内容解析 / smallIcon / 旧抠图逻辑；
     *    - 豆包 com.larus.nova：优先直接渲染内置的用户提供 logo（doubao_notification_logo，
     *      原样保留白底/脸部/黑发/灰围巾与透明背景，不上 tint）；资源不可用时回退头像细节
     *      单色（doubaoDetailMask）再走默认链路；
     *    - 王者荣耀 com.tencent.tmgp.sgame / 穿越火线 com.tencent.tmgp.cf /
     *      和平精英 com.tencent.tmgp.pubgmhd（及旧包名 com.tencent.tmgp.pubgm）/
     *      火影忍者 com.tencent.KiHan / QQ飞车 com.tencent.tmgp.speedmobile /
     *      使命召唤 com.tencent.tmgp.cod / 地下城与勇士 com.tencent.tmgp.dnf /
     *      金铲铲之战 com.tencent.jkchess / 英雄联盟手游 com.tencent.lolm：优先把内置的
     *      用户提供透明底墨迹 logo 的 alpha 当掩码，按当前 tint 上色并适配画布；资源不可用时
     *      回退到下面的通用应用图标链路；
     *    - QQ com.tencent.mobileqq：亮/暗页面都填内部孔，实心企鹅剪影；
     *    - 番茄 com.dragon.read：恒不填孔、跳过 plateInk、旧灰度映射；
     *    - 其它（含微信 / Tiger）：默认算法（允许 plateInk 提取线稿，flatBackgroundMask /
     *      glyph / stencil / grayscale 兜底）；
     * 3. 只有包名为空、应用图标取不到或渲染失败时才使用统一占位气泡。
     */
    fun renderAppIconMono(
        context: android.content.Context,
        pkg: String?,
        color: Int,
        canvas: Int,
        targetHeight: Int = 0,
    ): Bitmap? {
        if (canvas <= 0) return null
        if (pkg.isNullOrEmpty()) {
            report("MONO_ICON_FALLBACK")
            return bubble(color, canvas)
        }
        // 豆包：优先使用内置的用户提供 logo。原图已把外部白底处理成透明，圆内白底/白色
        // 脸部是不透明设计的一部分，所以这里只做等比缩放居中，不 tint、不去白、不重裁、不填孔，
        // 亮色与暗色页面都原样保留白/黑/灰像素及 alpha。资源不可用时继续走下面的旧提取链路。
        if (MonoIconLogic.usesProvidedDoubaoLogo(pkg)) {
            val logo =
                runCatching {
                    providedDoubaoLogo(context, canvas, targetHeight)
                }.getOrNull()
            if (logo != null) {
                report("MONO_ICON_DOUBAO_LOGO")
                return logo
            }
            report("MONO_ICON_DOUBAO_LOGO_FALLBACK")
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
                report("MONO_ICON_GAME_LOGO pkg=" + pkg + " src=providedLogo")
                return logo
            }
            report("MONO_ICON_GAME_LOGO_FALLBACK pkg=" + pkg)
        }
        val icon = runCatching { context.packageManager.getApplicationIcon(pkg) }.getOrNull()
        if (icon == null) {
            report("MONO_ICON_FALLBACK")
            return bubble(color, canvas)
        }
        val pixels = renderAppIconDrawablePixels(context, icon, canvas)
        if (pixels == null) {
            report("MONO_ICON_FALLBACK")
            return bubble(color, canvas)
        }
        // 豆包：不用手绘字形，统一从原应用图标生成保留头像细节的单色图标（亮/暗页面用同一
        // 套明暗公式，只跟随传入的 tint 颜色）；取不到合适主体时再走默认链路。
        if (MonoIconLogic.usesOriginalAppIconSilhouette(pkg)) {
            val avatar =
                runCatching {
                    doubaoAvatar(context, icon, pixels, color, canvas, targetHeight)
                }.getOrNull()
            if (avatar != null && hasVisiblePixels(avatar)) {
                report("MONO_ICON_DOUBAO_AVATAR")
                return avatar
            }
        }
        // 美团：强制走黑白灰，不做抠图/剪影；沿用 4.2 旧灰度映射（见 grayscaleValue）。
        if (pkg in FORCE_GRAYSCALE_PACKAGES) {
            val gray =
                runCatching {
                    grayscale(pixels, canvas, canvas, canvas, color, pkg, targetHeight)
                }.getOrNull()
            if (gray != null && hasVisiblePixels(gray)) {
                report("MONO_ICON_GRAYSCALE")
                return gray
            }
        }
        // 按包名匹配的通知图标手绘 / 描摹字形（沿用 4.2 的包名特例，只按 pkg 匹配，
        // 不读通知 category / tag / channel，也不读通知自带的 smallIcon）。
        val override = NotificationIconOverrides.pathFor(pkg, null, null, null)
        if (override != null) {
            val drawn =
                runCatching {
                    NotificationIconOverrides.render(override, color, canvas, targetHeight)
                }.getOrNull()
            if (drawn != null && hasVisiblePixels(drawn)) {
                report("MONO_ICON_OVERRIDE")
                return drawn
            }
        }
        val fillHoles = MonoIconLogic.shouldFillEnclosedHoles(color, pkg)
        val plateInkAllowed = MonoIconLogic.allowsPlateInkExtraction(pkg)
        // Android 13+ 主题单色层（monochrome）：应用/主题提供的单色形态，优先于完整图标，
        // 避免第三方主题或图标包改掉完整图标背景（深色底板/负片/反相）后把整块底板当图案。
        // 仍按包名策略应用 QQ 填孔等规则，且仍只来自应用图标。
        var bitmap: Bitmap? = null
        val adaptive = icon as? AdaptiveIconDrawable
        val monoLayerPixels =
            adaptive?.monochrome?.let { layer ->
                runCatching { renderAppIconDrawablePixels(context, layer, canvas) }.getOrNull()
            }
        if (monoLayerPixels != null) {
            val monoMask =
                IntArray(canvas * canvas) { index -> (monoLayerPixels[index] ushr 24) and 0xFF }
            if (fillHoles) MonoIconLogic.fillEnclosedTransparent(monoMask, canvas, canvas)
            if (!MonoIconLogic.isBackdropPlateMask(monoMask, canvas, canvas)) {
                val monoPainted =
                    runCatching {
                        paint(monoMask, canvas, canvas, color, canvas, targetHeight)
                    }.getOrNull()
                if (monoPainted != null && hasVisiblePixels(monoPainted)) {
                    bitmap = monoPainted
                }
            }
        }
        // Tiger 这类「不透明彩色底板 + 深色线稿」的图标：先按对比度抽出线稿再上色，
        // 否则只取 alpha 会把整块圆盘涂成实心球。完整图标没命中时，再用同一份应用图标的
        // 自适应前景/单色层作为候选（仍不读通知内容）。
        if (bitmap == null) {
            bitmap = extractDefaultMono(pixels, canvas, color, fillHoles, plateInkAllowed, targetHeight)
        }
        if (bitmap == null) {
            // 完整图标的底板是渐变/图标包样式时，区域生长/白底分割可能整块失败；
            // 改用同一应用图标的 monochrome / foreground 透明底图案层再试，仍只来自应用图标。
            val layers = adaptiveLayerPixels(context, icon, canvas)
            for (layerPixels in layers) {
                val extracted =
                    extractDefaultMono(
                        layerPixels,
                        canvas,
                        color,
                        fillHoles,
                        plateInkAllowed,
                        targetHeight,
                    )
                if (extracted != null && hasVisiblePixels(extracted)) {
                    bitmap = extracted
                    break
                }
            }
        }
        if (bitmap == null || !hasVisiblePixels(bitmap)) {
            // 抠不出主体：用应用图标本身做黑白灰（仍只来自应用图标），不退回通知图标。
            // 但整块底板转灰度就是实心方块（或整块灰块），必须拦掉，宁可用统一气泡。
            bitmap = fallbackGrayscale(pixels, canvas, color, pkg, targetHeight)
        }
        if (bitmap != null && bitmap.width > 0 &&
            inkMaxDimension(bitmap) * 100 / bitmap.width < 35
        ) {
            val gray = fallbackGrayscale(pixels, canvas, color, pkg, targetHeight)
            bitmap = gray ?: runCatching { bubble(color, canvas) }.getOrNull()
            if (bitmap == null) return null
        }
        if (bitmap == null || !hasVisiblePixels(bitmap)) {
            bitmap = runCatching { bubble(color, canvas) }.getOrNull() ?: return null
            report("MONO_ICON_FALLBACK")
        } else {
            report("MONO_ICON_GLYPH")
        }
        return bitmap
    }

    /**
     * 豆包内置的用户提供 logo（res/drawable-nodpi/doubao_notification_logo.webp）。
     *
     * 从模块 APK 自己的 Resources 解码，保留原始 ARGB（圆内白底/白色脸部/黑发/灰围巾与
     * 外部透明背景），不经 target tint、不做任何颜色/alpha 改写；只按 [fit] 的规则等比缩放
     * 居中到目标画布。解码出的位图是本次新建的私有副本（不是资源缓存或共享 Drawable 的
     * Bitmap），因此交给 [fit] 回收是安全的。
     */
    private fun providedDoubaoLogo(
        context: android.content.Context,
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
        val fitted = runCatching { fit(decoded, canvas, targetHeight) }.getOrNull()
        if (fitted == null || !hasVisiblePixels(fitted)) {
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
     * 3. 交给 [paint] 用当前 target [color] 上色并按 [targetHeight]/画布等比适配：亮色页面
     *    传入深色 tint、暗色页面传入浅色 tint，均跟随调用方颜色；不填孔、不反相、不去白、
     *    不做灰度，完整保留 alpha 细节；
     * 4. 解码出的私有位图在渲染结束后回收；[paint] 自己创建/回收临时位图，不触碰资源缓存
     *    或任何共享 Drawable 状态。
     *
     * 资源解码失败、没有可见墨迹或渲染失败时返回 null，调用方记录日志并回退到通用应用图标链路。
     */
    private fun providedGameLogo(
        context: android.content.Context,
        pkg: String,
        color: Int,
        canvas: Int,
        targetHeight: Int,
    ): Bitmap? {
        if (canvas <= 0) return null
        // 包名 → 资源名来自 MonoIconLogic.PROVIDED_LOGO_RESOURCES；新增游戏只改那张表 + 放 webp，
        // 这里按资源名从模块 APK 的资源表解析 drawable id，不再维护 when / R.drawable 映射。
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
                // 只取 alpha 作为掩码：透明背景/内部空白为 0，黑色墨迹按原 alpha 保留细节。
                val mask = IntArray(pixels.size) { index -> pixels[index] ushr 24 }
                val painted = paint(mask, width, height, color, canvas, targetHeight)
                if (painted != null && hasVisiblePixels(painted)) {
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

    /** 把一张 Drawable（完整应用图标 / 自适应前景层）渲染成 canvas×canvas 像素。 */
    private fun renderAppIconDrawablePixels(
        context: android.content.Context,
        drawable: Drawable,
        canvas: Int,
    ): IntArray? {
        val cloned =
            runCatching { renderDrawable(drawable, context.resources, canvas, canvas) }.getOrNull()
        if (cloned != null && cloned.any { (it ushr 24) > 8 }) return cloned
        return runCatching { renderLayer(drawable, canvas) }.getOrNull()
    }

    /**
     * 应用图标（AdaptiveIconDrawable）的单色层 / 前景层候选，仍来自同一份应用图标。
     *
     * 顺序：Android 13+ 主题单色层（monochrome）优先，其次前景层（foreground）。
     * 两者通常都是透明底图案；当完整应用图标是渐变/图标包底板、区域生长抠不掉时，
     * 用它们提取干净的单色图形。
     */
    private fun adaptiveLayerPixels(
        context: android.content.Context,
        icon: Drawable,
        canvas: Int,
    ): List<IntArray> {
        val adaptive = icon as? AdaptiveIconDrawable ?: return emptyList()
        val layers = ArrayList<IntArray>(2)
        adaptive.monochrome?.let { layer ->
            renderAppIconDrawablePixels(context, layer, canvas)?.let { layers.add(it) }
        }
        adaptive.foreground?.let { layer ->
            renderAppIconDrawablePixels(context, layer, canvas)?.let { layers.add(it) }
        }
        return layers
    }

    /**
     * 豆包原应用图标 → 保留头像细节的单色位图。
     *
     * 直接使用 [renderAppIconMono] 已经取好的应用图标（不经过通知 smallIcon）：先按
     * [MonoIconLogic.doubaoDetailMask] 去掉白底、按非白主体包围盒居中圆形裁剪，再按
     * 亮/暗页面公式生成 alpha 掩码，最后由 [paint] 用当前 tint 上色并适配画布。
     * 完整图标取不到合适主体时，再尝试同一份应用图标的自适应前景层；都失败返回 null
     * 交回默认链路。
     */
    private fun doubaoAvatar(
        context: android.content.Context,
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
            renderAppIconDrawablePixels(context, foreground, canvas)?.let { candidates.add(it) }
        }
        for (pixels in candidates) {
            val mask = MonoIconLogic.doubaoDetailMask(pixels, canvas, canvas, color) ?: continue
            if (MonoIconLogic.isBackdropPlateMask(mask, canvas, canvas)) continue
            val painted = paint(mask, canvas, canvas, color, canvas, targetHeight) ?: continue
            if (hasVisiblePixels(painted)) return painted
        }
        return null
    }

    /** 把给定的 drawable 克隆后画到 width×height 像素数组（清掉 tint/colorFilter）。 */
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

    private fun onDecorColor(view: ImageView, color: Int) {
        if (Color.alpha(color) == 0) return
        lastColors[view] = color
        if (!isKeyguardIcon(view) &&
            NotificationIconScope.isMainStatusBarRoot(view.rootView.javaClass.name)
        ) {
            lastStatusBarColor = color
        }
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
        // 与滚动通知/AOD 共用 renderMonoIcon：同一套应用图标来源、包名适配、
        // 3× 超采样 + 预乘 alpha 方框下采样（视图画布 70px，而不是把 210px 位图
        // 直接交给系统做 4 倍双线性缩小）。
        val baseCanvas = targetCanvas(view)
        val targetHeight = targetHeightPx(view, baseCanvas)
        // 只解析应用包名（通知的 packageName 优先，其次图标视图 mSlot 的包名），
        // 不读 smallIcon / 通知图标像素 / category / tag / channel / override。
        val pkg = packageOf(view)
        val bitmap =
            runCatching {
                renderMonoIcon(view.context, null, pkg, color, baseCanvas, targetHeight)
            }.getOrNull() ?: return
        replace(view, source, color, bitmap)
        val diagPkg = pkg ?: "?"
        if (diagSeen.add(diagKey(view, diagPkg))) {
            ModuleLog.debug(ModuleLog.TAG) {
                "MONO_ICON_SRC pkg=" + diagPkg +
                    " root=" + view.rootView.javaClass.simpleName +
                    " src=appIcon" +
                    " canvas=" + (baseCanvas * SUPERSAMPLE) +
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
        fillHoles: Boolean = MonoIconLogic.isLightTarget(color),
        targetHeight: Int = 0,
    ): Bitmap? {
        val out = IntArray(pixels.size)
        val inkMask = IntArray(pixels.size)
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
            inkMask[index] = outAlpha
            out[index] = ((outAlpha * colorAlpha / 255) shl 24) or rgb
            kept++
        }
        if (kept * 100 / pixels.size < 3) return null
        if (fillHoles) {
            // 需要实心剪影时：被线条包住的白色细节填实，外部白底（与边缘连通）保持透明。
            MonoIconLogic.fillEnclosedTransparent(inkMask, width, height)
            for (index in inkMask.indices) {
                val alpha = inkMask[index]
                if (alpha <= MonoIconLogic.TRANSPARENT_ALPHA) {
                    out[index] = 0
                } else {
                    out[index] = ((alpha * colorAlpha / 255) shl 24) or rgb
                }
            }
        }
        // 整块底板（圆角方形/圆形、横纵铺满画布）转 alpha 后仍是整块图形，必须拦掉；
        // 普通实心图案（盾牌/圆徽标）在画布内留有边距，不应被误判为底板。
        if (MonoIconLogic.isBackdropPlateMask(inkMask, width, height)) return null
        val source = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        source.setPixels(out, 0, width, 0, 0, width, height)
        return fit(source, canvas, targetHeight)
    }

    /**
     * 通用灰度兜底：抠不出主体时把原应用图标转黑白灰。
     *
     * 原图标本身是铺满画布的整块底板（圆角方形/圆形）时，转灰度仍是整块方块/灰块，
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
            grayscale(pixels, canvas, canvas, canvas, color, pkg, targetHeight)
        }.getOrNull()
            ?.takeIf { hasVisiblePixels(it) }
    }

    /**
     * 取出图案的 alpha 并上色。
     *
     * 透明底 → 直接用 alpha；整块底板 → 从包围盒四边向内区域生长把底板吃掉，
     * 再把与底板同色的"孔"打透明，最后清碎点。
     */
    private fun glyphMask(
        pixels: IntArray,
        width: Int,
        height: Int,
        fillHoles: Boolean = false,
    ): IntArray? {
        val total = width * height
        var opaque = 0
        for (pixel in pixels) if ((pixel ushr 24) >= 250) opaque++
        if (opaque * 100 / total < GLYPH_COVERAGE) {
            val mask = IntArray(total) { pixels[it] ushr 24 }
            return if (fillHoles) {
                MonoIconLogic.fillEnclosedTransparent(mask, width, height)
            } else {
                mask
            }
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
        // 暗色页面：被外轮廓包住的细节孔（肚子/眼睛/白脸）要填实，外部透明背景保持透明。
        if (fillHoles) MonoIconLogic.fillEnclosedTransparent(mask, width, height)
        return mask
    }

    /**
     * 白底应用图标：ColorOS 常把图标做成"浅色圆角底板 + 彩色图案"（美团就是白底黄袋鼠）。
     * 区域生长对高亮底板不稳，容易把图案边缘一起吃成"鱼形"；这里先取四角底色，
     * 把与底色接近的像素整体去掉，剩下的图案直接上色。
     *
     * 只处理"四角接近纯白"的图标：深色底板、照片式图标不受影响，仍走原链路。
     */
    private fun flatBackgroundMask(
        pixels: IntArray,
        width: Int,
        height: Int,
        fillHoles: Boolean = false,
        requireLightBase: Boolean = true,
    ): IntArray? {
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
        // 默认只认浅色/白色底板；主题/图标包的深色或彩色底板走 requireLightBase=false 的
        // 通用去底（在白色底板和区域生长之后作为兜底，避免误伤普通图标）。
        if (requireLightBase) {
            val r = (base shr 16) and 0xFF
            val g = (base shr 8) and 0xFF
            val b = base and 0xFF
            if ((r * 299 + g * 587 + b * 114) / 1000 < 235) return null
        }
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
        // 暗色页面：白底被删掉后，被彩色图案包住的白色细节（白眼/肚子/内底）填回不透明；
        // 与画布边缘连通的白色底板仍是透明背景。
        if (fillHoles) MonoIconLogic.fillEnclosedTransparent(mask, width, height)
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

    /**
     * 多色不透明底板前景 → 线稿位图。
     *
     * 只认 [MonoIconLogic.extractPlateInkMask] 判定命中的前景（浅色/有彩度的不透明底板 +
     * 深色线稿）；不命中返回 null，QQ/豆包/番茄这类常规 alpha 剪影图标继续走原链路。
     */
    private fun plateInkBitmap(
        pixels: IntArray,
        width: Int,
        height: Int,
        color: Int,
        canvas: Int,
        targetHeight: Int = 0,
    ): Bitmap? {
        val mask = MonoIconLogic.extractPlateInkMask(pixels, width, height) ?: return null
        if (MonoIconLogic.isBackdropPlateMask(mask, width, height)) return null
        val painted = paint(mask, width, height, color, canvas, targetHeight) ?: return null
        return painted.takeIf { hasVisiblePixels(it) }
    }

    private fun glyph(
        pixels: IntArray,
        width: Int,
        height: Int,
        color: Int,
        canvas: Int,
        fillHoles: Boolean = MonoIconLogic.isLightTarget(color),
        targetHeight: Int = 0,
    ): Bitmap? {
        val mask = glyphMask(pixels, width, height, fillHoles) ?: return null
        if (MonoIconLogic.isBackdropPlateMask(mask, width, height)) return null
        return paint(mask, width, height, color, canvas, targetHeight)
    }

    private fun paint(
        mask: IntArray,
        width: Int,
        height: Int,
        color: Int,
        canvas: Int,
        targetHeight: Int = 0,
    ): Bitmap? {
        var left = width
        var top = height
        var right = -1
        var bottom = -1
        for (y in 0 until height) {
            for (x in 0 until width) {
                if (mask[y * width + x] > 0) {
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
            if (alpha <= 0) continue
            out[index] = ((alpha * colorAlpha / 255) shl 24) or rgb
        }
        val source = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        source.setPixels(out, 0, width, 0, 0, width, height)
        return fit(source, canvas, targetHeight)
    }

    /** 等比铺满固定画布：所有图标落屏大小一致。 */
    private fun fit(source: Bitmap, canvas: Int, targetHeight: Int = 0): Bitmap? {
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
                if ((pixels[y * width + x] ushr 24) > 0) {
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
        // 目标位置保留浮点，避免取整造成左右/上下 1px 偏移与边缘不对称。
        val drawW = (boxW * scale).coerceIn(1f, canvas.toFloat())
        val drawH = (boxH * scale).coerceIn(1f, canvas.toFloat())
        val offsetX = (canvas - drawW) / 2f
        val offsetY = (canvas - drawH) / 2f
        val out = Bitmap.createBitmap(canvas, canvas, Bitmap.Config.ARGB_8888)
        Canvas(out).drawBitmap(
            source,
            Rect(left, top, right + 1, bottom + 1),
            android.graphics.RectF(offsetX, offsetY, offsetX + drawW, offsetY + drawH),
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
        pkg: String? = null,
        targetHeight: Int = 0,
    ): Bitmap? {
        if (width <= 0 || height <= 0) return null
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
            // 加深：以中灰为轴拉高对比；亮/暗页面映射见 MonoIconLogic.grayscaleValue。
            // 亮色页面保持既有逐像素结果；暗色页面保证深色主体在亮色 tint 下可见。
            val value = MonoIconLogic.grayscaleValue(luma, color, pkg)
            out[index] = (alpha shl 24) or (value shl 16) or (value shl 8) or value
            visible++
        }
        if (visible * 100 / pixels.size < 2) return null
        val source = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        source.setPixels(out, 0, width, 0, 0, width, height)
        return fit(source, canvas, targetHeight)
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

    /**
     * 把超采样结果按整数倍做预乘 alpha 方框下采样，并把密度对齐到当前屏幕，避免
     * BitmapDrawable 再做一次密度/双线性缩放造成锯齿或发虚。状态栏、滚动通知、AOD 共用。
     */
    private fun downsampleToCanvas(
        source: Bitmap,
        targetCanvas: Int,
        factor: Int,
        resources: android.content.res.Resources,
    ): Bitmap? {
        val width = source.width
        val height = source.height
        if (width <= 0 || height <= 0) {
            source.recycle()
            return null
        }
        val pixels = IntArray(width * height)
        source.getPixels(pixels, 0, width, 0, 0, width, height)
        source.recycle()
        val outPixels: IntArray
        val outWidth: Int
        val outHeight: Int
        if (factor >= 2 && width == targetCanvas * factor && height == targetCanvas * factor) {
            outPixels = MonoIconLogic.downsamplePremultiplied(pixels, width, height, factor)
            outWidth = targetCanvas
            outHeight = targetCanvas
        } else if (width == targetCanvas && height == targetCanvas) {
            outPixels = pixels
            outWidth = width
            outHeight = height
        } else {
            // 理论上不会走到（renderMonoIcon 总是按 plan 输出 targetCanvas*factor）；
            // 兜底保持原尺寸，避免尺寸不匹配时崩掉。
            outPixels = pixels
            outWidth = width
            outHeight = height
        }
        val out = Bitmap.createBitmap(outWidth, outHeight, Bitmap.Config.ARGB_8888)
        out.setPixels(outPixels, 0, outWidth, 0, 0, outWidth, outHeight)
        out.density = resources.displayMetrics.densityDpi
        return out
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
                        KnownPackages.SYSTEM_UI,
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

    private fun notificationString(target: Any?, method: String): String? =
        runCatching {
            target?.javaClass?.getMethod(method)?.invoke(target) as? String
        }.getOrNull()?.takeIf { it.isNotEmpty() }

    /**
     * 通知所属应用包名：优先通知（StatusBarNotification）的 packageName，
     * 其次图标视图 mSlot 的包名前缀。
     */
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
        val root = view.rootView
        // 根视图变了（例如视图被挪进通知架/展开面板）就重新判定，不能让旧缓存放行。
        if (notificationIcons[view] === root) return true
        val rootName = root?.javaClass?.name
        val keyguard = isKeyguardIcon(view)
        var parent: ViewParent? = view.parent
        var inArea = false
        val ancestorClasses = ArrayList<String>(8)
        val ancestorIds = ArrayList<String?>(8)
        var depth = 0
        while (parent is View && depth < 16) {
            val candidate = parent
            val className = candidate.javaClass.name
            ancestorClasses.add(className)
            val idName =
                if (candidate.id != View.NO_ID) {
                    runCatching { candidate.resources.getResourceEntryName(candidate.id) }
                        .getOrNull()
                } else {
                    null
                }
            ancestorIds.add(idName)
            if (NotificationIconScope.isNotificationAreaId(idName)) {
                inArea = true
            }
            parent = candidate.parent
            depth++
        }
        // 主状态栏：必须挂在 StatusBarWindowView 根下、位于 notificationIcons /
        // notification_icon_area 子树内，且父链不能命中通知中心/控制中心/通知架/锁屏面板。
        // 息屏显示（AOD）：图标挂在 KeyguardRootView 下，容器名可能是厂商自己的，
        // 只认「钥匙屏根 + 通知区 / StatusBarIconView」——钥匙屏里只有通知图标是这个类。
        val matched =
            if (keyguard) {
                NotificationIconScope.isKeyguardNotification(inArea, view.javaClass.name)
            } else {
                NotificationIconScope.isMainStatusBarNotification(
                    rootClassName = rootName,
                    ancestorClassNames = ancestorClasses,
                    ancestorIds = ancestorIds,
                    selfClassName = view.javaClass.name,
                )
            }
        if (!matched) {
            diagnoseKeyguardIcon(view)
            return false
        }
        if (root != null) notificationIcons[view] = root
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
            ModuleLog.debug(ModuleLog.TAG) { "MONO_ICON_KG_VIEW " + chain }
        }
    }

    private class SizedBitmapDrawable(
        res: android.content.res.Resources,
        bitmap: Bitmap,
        private val fixedWidth: Int,
        private val fixedHeight: Int,
    ) : BitmapDrawable(res, bitmap) {
        init {
            // 显式开启滤波/抖动，并让 Bitmap 密度与目标屏幕一致，避免系统再按密度做一次
            // 额外缩放导致边缘发虚或锯齿。
            isFilterBitmap = true
            bitmap.density = res.displayMetrics.densityDpi
            setTargetDensity(res.displayMetrics)
        }

        override fun getIntrinsicWidth(): Int = fixedWidth

        override fun getIntrinsicHeight(): Int = fixedHeight
    }

    private fun report(code: String) {
        if (reported.add(code)) ModuleLog.debug(ModuleLog.TAG) { code }
    }
}