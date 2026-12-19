package io.github.hoerire.free.hook

import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import io.github.hoerire.free.config.StatusTickerIconMode
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.logic.MonoIconLogic
import io.github.hoerire.free.platform.coloros.ColorOsPlatform
import io.github.libxposed.api.XposedModule
import io.github.hoerire.free.runtime.ProcessConfiguration

/**
 * 通知图标（"系统相关 → 状态图标 → 单色图标"）在 SystemUI 侧的安装入口。
 *
 * 把应用自带的彩色通知小图标压成系统当前的通知图标颜色。本类只负责安装顺序与对外入口，
 * 具体职责由协作类承担：
 * - [NotificationIconMonoHooks]：挂钩与参数转发；
 * - [NotificationIconMonoViewProcessor]：通知图标视图的替换、刷新与恢复；
 * - [NotificationIconMonoAodHook]：息屏显示图标行的接管；
 * - [NotificationIconMonoRenderer]：取图入口与图标来源选择；
 * - [NotificationIconMonoAppIconRenderer]：应用图标的按包名适配与形状提取；
 * - [NotificationIconMonoScope]：视图是否属于处理范围；
 * - [NotificationIconMonoState]：开关与替换台账。
 *
 * 取图规则：
 * 1. 普通应用只按包名从 PackageManager 取应用图标（不解析通知内容 / 通知 smallIcon），
 *    把其中的图案取出来，涂成状态栏自己的图标色；
 * 2. 系统 / Shell / 框架通知（见 [MonoIconLogic.usesNotificationIconSource]）的应用图标只是
 *    通用系统图标，不代表通知身份，改用通知自带的 smallIcon 走同一套单色提取链路；
 * 3. 已登记包名适配的包（手绘字形表、内置 logo 等）各走自己的链路。
 *
 * 滚动通知（状态栏文字滚动）在同一个 SystemUI 进程里通过 [shared] 复用 [renderMonoIcon]，
 * 但不依赖「通知图标」的开关：只共享取图实现，不共享开关。
 */
internal class NotificationIconMonoHook(
    module: XposedModule,
    private val configuration: ProcessConfiguration,
) {
    private val looper = Looper.getMainLooper()
    private val handler = Handler(looper)
    private val state = NotificationIconMonoState()
    private val scope = NotificationIconMonoScope(state)
    private val bitmaps = NotificationIconMonoBitmaps()
    private val extractor = NotificationIconMonoExtractor(state, bitmaps)
    private val appIcons = NotificationIconMonoAppIconRenderer(module, state, bitmaps, extractor)
    private val renderer = NotificationIconMonoRenderer(state, bitmaps, appIcons, extractor)
    private val views =
        NotificationIconMonoViewProcessor(looper, handler, state, scope, renderer, bitmaps)
    private val aod = NotificationIconMonoAodHook(module, handler, state, renderer, bitmaps)
    private val hooks = NotificationIconMonoHooks(module, looper, handler, state, scope, views)

    /** 状态栏最近一次下发的通知图标色；尚未下发时为 [io.github.hoerire.free.logic.MonoIconViewRules.COLOR_UNSET]。 */
    val lastStatusBarColor: Int
        get() = state.lastStatusBarColor

    fun install(classLoader: ClassLoader) {
        // 单色图标只在 ColorOS 17+ 生效：ColorOS 15/16 不挂任何单色 hook，通知保持系统默认图标。
        if (!ColorOsPlatform.isMonoIconSupported) {
            ModuleLog.info("NOTIFICATION_ICON_MONO_SKIPPED_UNSUPPORTED_ROM")
            return
        }
        shared = this
        val viewClass =
            runCatching {
                Class.forName("com.android.systemui.statusbar.StatusBarIconView", false, classLoader)
            }.getOrNull()
        if (viewClass == null) {
            ModuleLog.warn("MONO_ICON_NO_VIEW_CLASS")
            return
        }
        runCatching { hooks.hookDecorColor(viewClass) }.onFailure {
            ModuleLog.warn("MONO_ICON_DECOR_HOOK_FAILED", it)
        }
        runCatching { hooks.hookImageView(classLoader) }.onFailure {
            ModuleLog.warn("MONO_ICON_IMAGE_HOOK_FAILED", it)
        }
        // 通知绑定入口：ColorOS 17 的 StatusBarIconViewBinder 通过 setNotification 绑定
        // 通知对象，部分图标在挂进通知区之前就已 setImageDrawable；这里捕获通知并延迟补刷，
        // 同时保证 packageOf 能拿到通知的真实 packageName（不依赖 mSlot 格式）。
        runCatching { hooks.hookNotificationBind(viewClass) }.onFailure {
            ModuleLog.warn("MONO_ICON_BIND_HOOK_FAILED", it)
        }
        // 息屏显示（AOD）：AOD 内容挂在 NotificationShade 窗口里，视图作用域的判据都不命中；
        // 展示时定位图标行（VariUIEngine 的自定义 View）并挂钩。
        runCatching { aod.hookTreeProbe(classLoader) }.onFailure {
            ModuleLog.warn("MONO_ICON_AOD_TREE_HOOK_FAILED", it)
        }
        // 息屏显示不调用 setDecorColor，颜色写在 mIconColor 上，而且晚于绑图，补一次重绘。
        runCatching { hooks.hookIconColor(viewClass) }.onFailure {
            ModuleLog.warn("MONO_ICON_COLOR_HOOK_FAILED", it)
        }
        configuration.observe { snapshot ->
            views.setEnabled(snapshot.notificationIconStyleEffective == StatusTickerIconMode.Monochrome)
            // 息屏显示是独立的一项设置：默认跟随系统，选「单色图标」才接管 AOD 图标行。
            views.setAodEnabled(snapshot.aodIconStyleEffective == StatusTickerIconMode.Monochrome)
        }
        ModuleLog.info("MONO_ICON_INSTALLED_8_AOD")
    }

    /**
     * 单色图标的唯一渲染入口，参数与委托说明见 [NotificationIconMonoRenderer.renderMonoIcon]。
     * 滚动通知经 [shared] 调用它，与「通知图标」的开关无关。
     */
    fun renderMonoIcon(
        context: android.content.Context,
        source: Drawable?,
        pkg: String?,
        color: Int,
        canvas: Int,
        targetHeight: Int = 0,
        notification: Any? = null,
    ): Bitmap? =
        renderer.renderMonoIcon(
            context = context,
            source = source,
            pkg = pkg,
            color = color,
            canvas = canvas,
            targetHeight = targetHeight,
            notification = notification,
        )

    internal companion object {
        /**
         * 当前进程里的实例。
         *
         * 滚动通知（状态栏文字滚动）在同一个 SystemUI 进程里，需要复用这里的取图逻辑，
         * 但不能依赖「通知图标」的开关——所以只共享这份实现，不共享 enabled。
         */
        @Volatile
        var shared: NotificationIconMonoHook? = null
            private set
    }
}
