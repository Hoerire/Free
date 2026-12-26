package io.github.hoerire.free.hook.icon

import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import io.github.hoerire.free.config.StatusTickerIconMode
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.logic.icon.MonoIconLogic
import io.github.hoerire.free.platform.coloros.core.ColorOsPlatform
import io.github.libxposed.api.XposedModule
import io.github.hoerire.free.runtime.NotificationIconMonoAccess
import io.github.hoerire.free.runtime.NotificationIconMonoBridge
import io.github.hoerire.free.runtime.ProcessConfiguration
import android.content.res.ColorStateList
import android.graphics.ColorFilter
import android.widget.ImageView
import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Method
import io.github.hoerire.free.runtime.OemReflection
import android.graphics.drawable.BitmapDrawable
import android.view.View
import io.github.hoerire.free.logic.icon.MonoIconViewRules
import java.util.Collections
import java.util.WeakHashMap
import android.view.ViewParent
import io.github.hoerire.free.logic.icon.NotificationIconScope
import android.content.Context
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import io.github.hoerire.free.logic.icon.MonoIconGeometry
import android.graphics.BitmapFactory
import android.graphics.drawable.AdaptiveIconDrawable
import io.github.hoerire.free.R
import io.github.hoerire.free.logic.icon.MonoIconCandidates
import io.github.hoerire.free.logic.icon.NotificationIconPackages
import io.github.hoerire.free.logic.icon.MonoIconCandidate
import io.github.hoerire.free.logic.icon.MonoIconGlyphMask
import io.github.hoerire.free.config.KnownPackages
import android.graphics.Color
import android.graphics.Paint
import android.view.ViewGroup
import android.content.res.Resources
import android.graphics.Canvas
import android.graphics.Path
import android.graphics.Rect
import io.github.hoerire.free.logic.icon.NotificationIconOverrideGlyphData
import io.github.hoerire.free.logic.icon.NotificationIconOverrideRules
import io.github.hoerire.free.logic.icon.NotificationIconOverrideSelection
import io.github.hoerire.free.logic.icon.NotificationIconOverrideTracedData
import android.graphics.RectF
import io.github.hoerire.free.logic.icon.NotificationIconOverrideGlyph
import io.github.hoerire.free.config.StatusIconOption
import io.github.hoerire.free.logic.icon.StatusIconPanelPolicy
import io.github.hoerire.free.logic.icon.StatusIconSelection
import java.util.concurrent.atomic.AtomicBoolean
import io.github.hoerire.free.runtime.ShadePanelState
import android.view.MotionEvent
import io.github.hoerire.free.log.VerboseLog
import java.util.IdentityHashMap
import io.github.hoerire.free.logic.icon.StatusIconSlotMatch
import io.github.hoerire.free.logic.icon.StatusIconSlotMatch.CaptureBranch
import io.github.hoerire.free.logic.icon.IconShiftBase
import io.github.hoerire.free.logic.icon.StatusIconShiftGeometry
import android.os.SystemClock
import io.github.hoerire.free.logic.icon.NetSpeedRules
import java.lang.reflect.Field

/**
 * 通知图标（「系统相关 → 通知图标 → 图标样式」）在 SystemUI 侧的安装入口。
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
 * 滚动通知（状态栏文字滚动）在同一个 SystemUI 进程里经 [NotificationIconMonoBridge] 复用
 * [renderMonoIcon]，但不依赖「图标样式」的开关：只共享取图实现，不共享开关。
 */
internal class NotificationIconMonoHook(
    module: XposedModule,
    private val configuration: ProcessConfiguration,
) : NotificationIconMonoAccess {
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

    /** 状态栏最近一次下发的通知图标色；尚未下发时为 [io.github.hoerire.free.logic.icon.MonoIconViewRules.COLOR_UNSET]。 */
    override val lastStatusBarColor: Int
        get() = state.lastStatusBarColor

    fun install(classLoader: ClassLoader) {
        // 单色图标只在 ColorOS 17+ 生效：ColorOS 15/16 不挂任何单色 hook，通知保持系统默认图标。
        if (!ColorOsPlatform.isMonoIconSupported) {
            ModuleLog.info("NOTIFICATION_ICON_MONO_SKIPPED_UNSUPPORTED_ROM")
            return
        }
        NotificationIconMonoBridge.register(this)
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
     * 滚动通知经 [NotificationIconMonoBridge] 调用它，与「图标样式」的开关无关。
     */
    override fun renderMonoIcon(
        context: android.content.Context,
        source: Drawable?,
        pkg: String?,
        color: Int,
        canvas: Int,
        targetHeight: Int,
        notification: Any?,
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
}

/**
 * 通知图标单色化在 SystemUI 里的挂钩：只注册钩子、转发参数，不做判断。
 *
 * 挂钩分组：
 * - StatusBarIconView.setDecorColor：状态栏图标色的来源，触发对应视图重新处理；
 * - ImageView 的 setColorFilter / setImageTintList：已替换的图标不接收系统的滤镜与 tint；
 * - ImageView 的 setImageDrawable / setImageResource：设图后触发处理；
 * - StatusBarIconView.setNotification：捕获通知对象并延迟补刷；
 * - StatusBarIconView 的 setIconColor / setStaticDrawableColor：息屏显示的图标色来源。
 *
 * 全部钩子以 PROTECTIVE 异常模式安装，单个钩子安装失败只记录对应的日志码。
 */
internal class NotificationIconMonoHooks(
    private val module: XposedModule,
    private val looper: Looper,
    private val handler: Handler,
    private val state: NotificationIconMonoState,
    private val scope: NotificationIconMonoScope,
    private val views: NotificationIconMonoViewProcessor,
) {
    /**
     * StatusBarIconView.setDecorColor(int)：复用系统算好的通知图标 tint。
     * 记下颜色并重新处理该视图；调用线程不是主线程时转到主线程执行。
     */
    fun hookDecorColor(viewClass: Class<*>) {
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
                    if (Looper.myLooper() === looper) {
                        views.onDecorColor(view, color)
                    } else {
                        handler.post { views.onDecorColor(view, color) }
                    }
                }
                proceeded
            }
    }

    /**
     * ImageView 的四个设图 / 着色入口。
     *
     * AnimatedImageView.setImageResource → ImageView.setImageResource 走私有
     * resolveUri/updateDrawable，不会经过 setImageDrawable；ColorOS 的
     * OplusStatusBarIconView.applyDynamicIcon 等路径用 setImageResource 设图。
     * 因此补挂 setImageResource，避免这类图标永远不触发 onView。
     */
    fun hookImageView(classLoader: ClassLoader) {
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
                    if (view != null && scope.isMonoEnabledFor(view) && scope.isNotificationIcon(view) &&
                        state.replacements[view] != null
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
                    if (view != null && scope.isMonoEnabledFor(view) && scope.isNotificationIcon(view) &&
                        state.replacements[view] != null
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
                    if (view != null) views.onImageChanged(view)
                    proceeded
                }
        }.onFailure { ModuleLog.warn("MONO_ICON_DRAWABLE_HOOK_FAILED", it) }
        runCatching {
            val method = imageViewClass.getDeclaredMethod("setImageResource", Int::class.javaPrimitiveType)
            method.apply { isAccessible = true }
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.systemui.mono_icon.resource")
                .intercept { hookCall ->
                    val proceeded = hookCall.proceed()
                    val view = hookCall.thisObject as? ImageView
                    if (view != null) views.onImageChanged(view)
                    proceeded
                }
        }.onFailure { ModuleLog.warn("MONO_ICON_RESOURCE_HOOK_FAILED", it) }
    }

    /**
     * 挂钩 StatusBarIconView.setNotification(StatusBarNotification[, CharSequence])。
     * ColorOS 17 的 StatusBarIconViewBinder 绑定通知时走这里；捕获通知对象后延迟一次
     * onView，覆盖 setNotification 早于挂载 / 早于单色开关生效的时序。
     */
    fun hookNotificationBind(viewClass: Class<*>) {
        val methods = findNotificationBindMethods(viewClass)
        if (methods.isEmpty()) {
            // 目标方法不存在（ROM 改签名 / 类名变化）：留诊断码，便于从用户日志定位漏覆盖。
            ModuleLog.warn("MONO_ICON_BIND_HOOK_NOT_FOUND")
        } else {
            ModuleLog.debug(ModuleLog.TAG) { "MONO_ICON_BIND_HOOK n=" + methods.size }
        }
        for ((index, method) in methods.withIndex()) {
            runCatching {
                method.apply { isAccessible = true }
                module
                    .hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .setId("free.systemui.mono_icon.bind_" + index)
                    .intercept { hookCall ->
                        val proceeded = hookCall.proceed()
                        val view = hookCall.thisObject as? ImageView
                        val sbn = hookCall.args.getOrNull(0)
                        if (view != null && sbn != null) {
                            state.boundNotifications[view] = sbn
                            state.candidateIcons.add(view)
                            view.post {
                                if (scope.isMonoEnabledFor(view) && scope.isNotificationIcon(view)) views.onView(view)
                            }
                        }
                        proceeded
                    }
            }.onFailure { ModuleLog.warn("MONO_ICON_BIND_HOOK_FAILED", it) }
        }
    }

    /**
     * 息屏显示的颜色来源补丁。
     *
     * 状态栏由系统调 setDecorColor 直接给颜色；息屏显示不给，只把颜色写进 mIconColor
     * （而且往往在绑图之后），所以这里把新的颜色记下来再重绘一次。
     * 只对锁屏 / 息屏显示根下的图标生效，状态栏链路保持「只认 setDecorColor」的语义。
     */
    fun hookIconColor(viewClass: Class<*>) {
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
                    if (state.aodEnabled && view != null && color != null && scope.isKeyguardIcon(view)) {
                        val run = Runnable { views.onDecorColor(view, color) }
                        if (Looper.myLooper() === looper) run.run() else handler.post(run)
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
                    if (state.aodEnabled && view != null && color != null && scope.isKeyguardIcon(view)) {
                        val run = Runnable { views.onDecorColor(view, color) }
                        if (Looper.myLooper() === looper) run.run() else handler.post(run)
                    }
                    proceeded
                }
        }.onFailure { ModuleLog.warn("MONO_ICON_STATIC_COLOR_HOOK_FAILED", it) }
    }
}

/**
 * StatusBarIconView.setNotification(StatusBarNotification[, CharSequence]) 的全部重载。
 *
 * 按方法名加首参类型定位：首参必须是 android.service.notification.StatusBarNotification，
 * 同名的其它重载不是通知绑定入口。目标类上没有这样的方法时返回空列表。
 */
internal fun findNotificationBindMethods(viewClass: Class<*>): List<Method> =
    runCatching {
        viewClass.declaredMethods.filter {
            it.name == "setNotification" &&
                it.parameterTypes.isNotEmpty() &&
                it.parameterTypes[0].name == "android.service.notification.StatusBarNotification"
        }
    }.getOrDefault(emptyList())

/**
 * 通知图标单色化的运行状态：两个开关、替换台账与诊断去重表。
 *
 * 只保存状态，不做判断。开关切换后的整体刷新与恢复由 [NotificationIconMonoViewProcessor]
 * 执行，视图是否属于处理范围由 [NotificationIconMonoScope] 判定，取图由
 * [NotificationIconMonoRenderer] 完成。
 *
 * 状态栏开关与息屏显示开关完全独立：状态栏可以「跟随系统」而息屏显示单独选「单色图标」，
 * 反之亦然；两者共用同一套取图实现，只是开关各走各的键。滚动通知（状态栏文字滚动）在同一个
 * SystemUI 进程里复用这套取图实现，但不依赖这两个开关。
 */
internal class NotificationIconMonoState {

    /**
     * 一次视图替换的台账：记录原图与替换后的 drawable，供开关关闭时恢复。
     */
    class Replacement(
        val source: Drawable,
        val color: Int,
        val drawable: BitmapDrawable,
        /**
         * 视图当前是否属于锁屏 / 息屏显示：两个开关各自独立恢复，不能串用；跨根迁移时随 onView 刷新。
         * 写入不经 map 锁，@Volatile 保证恢复快照读到的可见性。
         */
        @Volatile
        var keyguard: Boolean,
    )

    /** 状态栏「图标样式」开关的当前取值。 */
    @Volatile
    var enabled: Boolean = false
        internal set

    /**
     * 息屏显示是否接管。
     *
     * 与 [enabled] 完全独立：状态栏可以「跟随系统」，息屏显示仍单独选「单色图标」；反之亦然。
     * 两者共用同一套取图实现，只是开关各走各的键。
     */
    @Volatile
    var aodEnabled: Boolean = false
        internal set

    /**
     * 状态栏最近一次下发的通知图标色（StatusBarIconView.setDecorColor）。
     *
     * 滚动通知的单色图标没有自己的 ImageView，时钟又可能被藏起来 / 被 SystemUI 换掉，
     * 需要一条和状态栏图标完全同源的前景色兜底：按 uiMode 推测会得到黑图标配深色背景。
     * 只记录状态栏链路；息屏显示的 setIconColor / setStaticDrawableColor 不算。
     */
    @Volatile
    var lastStatusBarColor: Int = MonoIconViewRules.COLOR_UNSET
        internal set

    // 下面三张表会被 setColorFilter / setImageTintList / setImageDrawable 钩子在调用线程
    // 跨线程读写（调用线程不固定），统一同步包装；迭代处须持对应锁（见
    // NotificationIconMonoViewProcessor 的 refreshIcons / restoreReplacements）。
    val replacements: MutableMap<ImageView, Replacement> =
        Collections.synchronizedMap(WeakHashMap<ImageView, Replacement>())
    val lastColors: MutableMap<ImageView, Int> =
        Collections.synchronizedMap(WeakHashMap<ImageView, Int>())

    /** view → 命中时的根视图；根视图变化（如被挪进通知中心 / 展开面板）后缓存自动失效。 */
    val notificationIcons: MutableMap<ImageView, View> =
        Collections.synchronizedMap(WeakHashMap<ImageView, View>())

    /** 见过但还没 / 不需要替换的 StatusBarIconView 候选：开关打开时整体补刷，避免漏网。 */
    val candidateIcons: MutableSet<ImageView> =
        Collections.synchronizedSet(Collections.newSetFromMap(WeakHashMap<ImageView, Boolean>()))

    /** StatusBarIconView.setNotification 捕获到的通知对象：packageOf 的最可靠来源。 */
    val boundNotifications: MutableMap<View, Any> =
        Collections.synchronizedMap(WeakHashMap<View, Any>())

    /** 渲染来源与息屏显示图标的诊断去重表：同一个包在状态栏和息屏显示各记一次。 */
    val diagSeen: MutableSet<String> = Collections.synchronizedSet(HashSet<String>())

    /** 按日志码去重的表：同一个日志码在进程内只输出一次。 */
    val reported: MutableSet<String> = Collections.synchronizedSet(HashSet<String>())

    /** 输出一次性的诊断日志码；同一个日志码只输出一次。 */
    fun report(code: String) {
        if (reported.add(code)) ModuleLog.debug(ModuleLog.TAG) { code }
    }
}

/**
 * 视图是否属于通知图标单色化的处理范围：只读视图树并缓存判定结果，不替换图标。
 *
 * 类名 / 资源 id 名 / 通知 key 的规则在 [NotificationIconScope] 与 [MonoIconViewRules]；
 * 这里只负责沿视图树取参、按视图缓存结果，以及作用域未命中时的诊断日志。
 */
internal class NotificationIconMonoScope(private val state: NotificationIconMonoState) {

    /** 视图类是否属于 StatusBarIconView 系（StatusBarIconView / StatIconView 等子类，按类缓存）。 */
    private val statusBarIconViewClasses = java.util.concurrent.ConcurrentHashMap<Class<*>, Boolean>()

    /** 作用域未命中日志的去重表（只对 StatusBarIconView 系视图记录，避免刷屏）。 */
    private val scopeMissSeen = Collections.synchronizedSet(HashSet<String>())

    /** onView 提前返回原因的诊断去重表。 */
    private val skipSeen = Collections.synchronizedSet(HashSet<String>())

    /** 锁屏 / 息屏显示下未识别成通知图标的视图的诊断去重表。 */
    private val keyguardSeen = Collections.synchronizedSet(HashSet<String>())

    /** 视图类是否属于 StatusBarIconView 系：自身或各级父类的类名含 StatusBarIconView。 */
    fun isStatusBarIconView(view: View): Boolean =
        statusBarIconViewClasses.getOrPut(view.javaClass) {
            MonoIconViewRules.isStatusBarIconViewClass(statusBarIconHierarchy(view))
        }

    /** 视图自身及各级父类的类名，到 View / ImageView 之前为止。 */
    private fun statusBarIconHierarchy(view: View): List<String> {
        val names = ArrayList<String>()
        var type: Class<*>? = view.javaClass
        while (type != null && type != View::class.java && type != ImageView::class.java) {
            names.add(type.name)
            type = type.superclass
        }
        return names
    }

    /**
     * 视图是否是单色化要处理的通知图标。
     *
     * 判定规则在 [NotificationIconScope]：主状态栏只认 StatusBarWindowView 根下、不在
     * 通知中心 / 控制中心 / 锁屏面板父链里的通知图标；锁屏 / 息屏显示只认锁屏根下的
     * 通知区或 StatusBarIconView 系视图。命中后按根视图缓存：根视图变了（例如视图被挪进
     * 通知中心 / 展开面板）就重新判定，缓存不能放行过期的结果。
     */
    fun isNotificationIcon(view: ImageView): Boolean {
        val root = view.rootView
        if (state.notificationIcons[view] === root) return true
        val rootName = root?.javaClass?.name
        val keyguard = isKeyguardIcon(view)
        var parent: ViewParent? = view.parent
        var inArea = false
        val ancestorClasses = ArrayList<String>(8)
        val ancestorIds = ArrayList<String?>(8)
        var depth = 0
        while (parent is View && depth < MAX_ANCESTOR_DEPTH) {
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
        val barIcon = isStatusBarIconView(view)
        // 已绑定 StatusBarNotification 的 StatusBarIconView 系视图不依赖容器 id 名（覆盖新版本 /
        // 新容器 / 深层包装布局），但仍要求主状态栏根且父链不在面板 / 锁屏里（只改主状态栏）。
        val hasNotification =
            barIcon &&
                (state.boundNotifications[view] != null ||
                    NotificationIconMonoNotificationReader.of(view) != null)
        val matched =
            if (keyguard) {
                NotificationIconScope.isKeyguardNotification(inArea, view.javaClass.name)
            } else {
                NotificationIconScope.isMainStatusBarNotification(
                    rootClassName = rootName,
                    ancestorClassNames = ancestorClasses,
                    ancestorIds = ancestorIds,
                    selfClassName = view.javaClass.name,
                    hasNotification = hasNotification,
                    notificationIconView = barIcon,
                )
            }
        if (!matched) {
            diagnoseKeyguardIcon(view)
            diagnoseScopeMiss(view)
            return false
        }
        if (root != null) state.notificationIcons[view] = root
        return true
    }

    /**
     * 视图是否挂在锁屏 / 息屏显示的根下。
     *
     * 息屏显示没有状态栏窗口，图标树挂在 KeyguardRootView 下；厂商也可能换成息屏显示
     * 自己的容器，所以按名字同时认这几类根（规则见 [MonoIconViewRules.isKeyguardRoot]）。
     * 未挂载的视图 rootView 是它自己，这里返回 false，由挂载后的补判再处理。
     */
    fun isKeyguardIcon(view: View): Boolean =
        MonoIconViewRules.isKeyguardRoot(view.rootView.javaClass.name)

    /** 视图所属的单色开关：锁屏 / 息屏显示图标走 [NotificationIconMonoState.aodEnabled]，其余走状态栏开关。 */
    fun isMonoEnabledFor(view: View): Boolean =
        if (isKeyguardIcon(view)) state.aodEnabled else state.enabled

    /**
     * 通知所属应用包名：优先通知（StatusBarNotification）的 packageName，
     * 其次图标视图 mSlot 的包名前缀。
     */
    fun packageOf(view: View): String? {
        // 1) setNotification 钩子捕获的通知对象；2) 视图字段里的 StatusBarNotification。
        NotificationIconMonoNotificationReader.string(
            state.boundNotifications[view] ?: NotificationIconMonoNotificationReader.of(view),
            "getPackageName",
        )?.let { return it }

        // 3) 视图 mSlot 兜底：兼容 "pkg|..." 与通知 key "0|pkg|id|tag|user"（分身用户在末段）两种格式，
        //    只取第一段会把通知 key 解析成 "0"。
        var type: Class<*>? = view.javaClass
        while (type != null && type != View::class.java) {
            val field = runCatching { type.getDeclaredField("mSlot") }.getOrNull()
            if (field != null) {
                field.apply { isAccessible = true }
                val slot = runCatching { field.get(view) as? String }.getOrNull()
                NotificationIconScope.packageFromSlot(slot)?.let { return it }
            }
            type = type.superclass
        }
        return null
    }

    /** 作用域未命中日志：对 StatusBarIconView 系视图首次出现时记录根视图与父链。 */
    private fun diagnoseScopeMiss(view: View) {
        if (!isStatusBarIconView(view)) return
        val rootName = view.rootView?.javaClass?.name
        var parent: ViewParent? = view.parent
        val chain = StringBuilder()
        var depth = 0
        while (parent is View && depth < MAX_DIAGNOSTIC_CHAIN_DEPTH) {
            if (depth > 0) chain.append(" < ")
            chain.append(parent.javaClass.simpleName)
            val idName =
                if (parent.id != View.NO_ID) {
                    runCatching { parent.resources.getResourceEntryName(parent.id) }.getOrNull()
                } else {
                    null
                }
            if (!idName.isNullOrEmpty()) chain.append('#').append(idName)
            parent = parent.parent
            depth++
        }
        val key = "miss:" + rootName + ":" + view.javaClass.name + ":" + chain
        if (scopeMissSeen.add(key)) {
            ModuleLog.debug(ModuleLog.TAG) {
                "MONO_ICON_SCOPE_MISS self=" + view.javaClass.name +
                    " root=" + rootName +
                    " chain=" + chain
            }
        }
    }

    /** onView 提前返回原因的诊断：同一个原因、类名与根视图只记录一次。 */
    fun noteSkip(view: ImageView, reason: String) {
        val key = reason + ":" + view.javaClass.name + ":" + view.rootView?.javaClass?.name
        if (skipSeen.add(key)) {
            ModuleLog.debug(ModuleLog.TAG) {
                "MONO_ICON_SKIP reason=" + reason +
                    " self=" + view.javaClass.name +
                    " root=" + view.rootView?.javaClass?.name
            }
        }
    }

    /**
     * 诊断：锁屏 / 息屏显示下没能认成通知图标的 ImageView，首次出现时记下类名与父链。
     *
     * 只写一次：息屏显示每一帧都会走绘制，不去重会把日志刷爆。
     */
    private fun diagnoseKeyguardIcon(view: ImageView) {
        if (view.drawable == null || !isKeyguardIcon(view)) return
        val chain = StringBuilder(view.javaClass.name)
        var parent: ViewParent? = view.parent
        var depth = 0
        while (parent is View && depth < MAX_DIAGNOSTIC_CHAIN_DEPTH) {
            chain.append(" < ").append(parent.javaClass.name)
            parent = parent.parent
            depth++
        }
        if (keyguardSeen.add(chain.toString())) {
            ModuleLog.debug(ModuleLog.TAG) { "MONO_ICON_KG_VIEW " + chain }
        }
    }

    private companion object {
        /** 作用域判定时最多向上查看的父视图层数。 */
        const val MAX_ANCESTOR_DEPTH = 32

        /** 诊断日志里父链最多记录的层数。 */
        const val MAX_DIAGNOSTIC_CHAIN_DEPTH = 6
    }
}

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
        // 未接来电按通知元数据换成手绘听筒：ColorOS 的未接来电挂在系统包名下，单色来源是通知
        // 自带的彩色启动图标（浅绿听筒 + 绿渐变底），形状提取会失败；这个 override 对状态栏、
        // 灵动通知、滚动通知与息屏显示统一生效，不依赖包名表，也不受图标来源分支影响。
        val (overrideCategory, overrideTag, overrideChannel) =
            NotificationIconMonoNotificationReader.overrideMeta(notification)
        val missedCallSelection =
            NotificationIconOverrideRules.missedCallOverride(
                overrideCategory,
                overrideTag,
                overrideChannel,
            )
        val missedCallBitmap =
            if (missedCallSelection is NotificationIconOverrideSelection.HandDrawn) {
                runCatching {
                    NotificationIconOverrides.pathFor(
                        pkg,
                        overrideCategory,
                        overrideTag,
                        overrideChannel,
                    )
                }.getOrNull()?.let { path ->
                    val pathBitmap =
                        runCatching {
                            NotificationIconOverrides.render(
                                path = path,
                                color = color,
                                canvas = surface.renderCanvasPx,
                                targetHeight = surface.renderTargetHeightPx,
                            )
                        }.getOrNull()
                    pathBitmap?.takeIf { bitmaps.hasVisiblePixels(it) }
                }
            } else {
                null
            }
        if (missedCallBitmap != null) state.report("MONO_ICON_OVERRIDE")
        val rendered: Bitmap? =
            missedCallBitmap ?: if (useNotificationIcon) {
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
        // 彩色底板（纯色或渐变）+ 浅色图案的徽标式小图标：原有纯色底板规则不命中时，
        // 按三通道最小值单独提取浅色图案。
        extractor.extractLightInkMono(pixels, canvas, color, targetHeight)?.let { return it }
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
     * monochrome / foreground 层 → 彩色底板上的浅色标志 → 原图标黑白灰 → 统一气泡。所有分支的形状提取都与目标色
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
        if (bitmap == null) {
            // 彩色渐变底板 + 浅色标志的应用图标：完整图标与图案层均无法提取时，按三通道最小值
            // 单独提取浅色标志，排在黑白灰兜底之前。手绘 / 描摹字形在此之前已经返回，不受影响。
            bitmap = extractor.extractLightInkMono(pixels, canvas, color, targetHeight)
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

/**
 * 按默认候选顺序从像素里提取单色位图。
 *
 * 顺序由 [MonoIconCandidates.defaultOrder] 决定（线稿 → 负片 → 白底分割 → 区域生长 →
 * 任意底色分割 → 亮度映射）；每个候选都做「不是整块底板」校验，防止整块应用图标被当成
 * 单色图案返回。全部候选都没有产出时返回 null，由调用方决定兜底。
 */
internal class NotificationIconMonoExtractor(
    private val state: NotificationIconMonoState,
    private val bitmaps: NotificationIconMonoBitmaps,
) {
    fun extractDefaultMono(
        pixels: IntArray,
        canvas: Int,
        color: Int,
        fillHoles: Boolean,
        plateInkAllowed: Boolean,
        targetHeight: Int,
    ): Bitmap? {
        if (canvas <= 0) return null
        val coverage = MonoIconGlyphMask.coveragePercent(pixels)
        for (candidate in MonoIconCandidates.defaultOrder(coverage, plateInkAllowed)) {
            val bitmap = render(candidate, pixels, canvas, color, fillHoles, targetHeight) ?: continue
            return bitmap
        }
        return null
    }

    /**
     * 彩色底板 + 浅色图案的兜底：系统通知的徽标式小图标与应用图标共用，在 [extractDefaultMono]
     * 的候选都不命中之后调用。
     *
     * 按「三通道最小值」把浅色图案从彩色底板（纯色或渐变）里取出来，规则见
     * [MonoIconLogic.extractLightInkOnPlateMask]；取出来的仍是整块底板或没有墨迹时返回 null，
     * 调用方继续原有的兜底。
     */
    fun extractLightInkMono(
        pixels: IntArray,
        canvas: Int,
        color: Int,
        targetHeight: Int,
    ): Bitmap? {
        if (canvas <= 0) return null
        val mask =
            runCatching { MonoIconLogic.extractLightInkOnPlateMask(pixels, canvas, canvas) }
                .getOrNull()
                ?: return null
        if (MonoIconLogic.isBackdropPlateMask(mask, canvas, canvas)) return null
        return runCatching {
                bitmaps.paint(mask, canvas, canvas, color, canvas, targetHeight)
            }
            .getOrNull()
            ?.takeIf { bitmaps.hasVisiblePixels(it) }
    }
    /** 渲染单个候选；该候选不命中（不是这类图标、整块底板或没有可见墨迹）时返回 null。 */
    private fun render(
        candidate: MonoIconCandidate,
        pixels: IntArray,
        canvas: Int,
        color: Int,
        fillHoles: Boolean,
        targetHeight: Int,
    ): Bitmap? =
        when (candidate) {
            MonoIconCandidate.PLATE_INK ->
                runCatching {
                    bitmaps.plateInkBitmap(pixels, canvas, canvas, color, canvas, targetHeight)
                }.getOrNull()?.takeIf { bitmaps.hasVisiblePixels(it) }
            MonoIconCandidate.NEGATIVE_PLATE ->
                negativePlateBitmap(pixels, canvas, color, fillHoles, targetHeight)
            MonoIconCandidate.FLAT_LIGHT_BASE ->
                flatBackgroundBitmap(pixels, canvas, color, fillHoles, targetHeight, requireLightBase = true)
            MonoIconCandidate.GLYPH ->
                runCatching {
                    bitmaps.glyph(pixels, canvas, canvas, color, canvas, fillHoles, targetHeight)
                }.getOrNull()?.takeIf { bitmaps.hasVisiblePixels(it) }
            MonoIconCandidate.FLAT_ANY_BASE ->
                flatBackgroundBitmap(pixels, canvas, color, fillHoles, targetHeight, requireLightBase = false)
                    ?.also { state.report("MONO_ICON_THEME_FLAT") }
            MonoIconCandidate.STENCIL ->
                runCatching {
                    bitmaps.stencil(pixels, canvas, canvas, color, canvas, fillHoles, targetHeight)
                }.getOrNull()?.takeIf { bitmaps.hasVisiblePixels(it) }
                    ?.also { state.report("MONO_ICON_STENCIL") }
        }

    /**
     * 主题 / 图标包的负片图标：整块不透明底板 + 透明挖空图案（白底镂空音符 / 企鹅等）。
     * 取挖空图案的 alpha，按需填孔后上色；不是这类图标或没有可见墨迹时返回 null。
     */
    private fun negativePlateBitmap(
        pixels: IntArray,
        canvas: Int,
        color: Int,
        fillHoles: Boolean,
        targetHeight: Int,
    ): Bitmap? {
        val negativePlateGround =
            runCatching {
                MonoIconLogic.extractNegativePlateGlyph(
                    IntArray(canvas * canvas) { index -> (pixels[index] ushr 24) and 0xFF },
                    canvas,
                    canvas,
                )
            }.getOrNull()
                ?: return null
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
                bitmaps.paint(negativeMask, canvas, canvas, color, canvas, targetHeight)
            }.getOrNull()
        if (painted != null && bitmaps.hasVisiblePixels(painted)) {
            state.report("MONO_ICON_THEME_NEGATIVE")
            return painted
        }
        return null
    }

    /**
     * 整块底板去底：与白底分割同一套「四角取底色 → 去底」逻辑。
     *
     * @param requireLightBase 为 true 时只接受白底 / 浅色底；为 false 时允许任意底色，
     *   黑底白图案在这里被抽成白色图案。
     */
    private fun flatBackgroundBitmap(
        pixels: IntArray,
        canvas: Int,
        color: Int,
        fillHoles: Boolean,
        targetHeight: Int,
        requireLightBase: Boolean,
    ): Bitmap? {
        val flatMask =
            runCatching {
                MonoIconLogic.extractFlatBackgroundMask(
                    pixels,
                    canvas,
                    canvas,
                    fillHoles,
                    requireLightBase = requireLightBase,
                )
            }.getOrNull()
                ?: return null
        if (MonoIconLogic.isBackdropPlateMask(flatMask, canvas, canvas)) return null
        return runCatching {
            bitmaps.paint(flatMask, canvas, canvas, color, canvas, targetHeight)
        }.getOrNull()?.takeIf { bitmaps.hasVisiblePixels(it) }
    }
}

/**
 * 通知图标视图（ImageView）的替换：为命中作用域的视图渲染单色位图并换上，开关切换时
 * 整体刷新或恢复。状态栏通知图标与锁屏 / 息屏显示图标共用这一套处理。
 *
 * 只在主线程触碰视图树；视图是否属于处理范围由 [NotificationIconMonoScope] 判定，
 * 位图由 [NotificationIconMonoRenderer] 渲染。滚动通知与息屏显示图标行不经过这里。
 */
internal class NotificationIconMonoViewProcessor(
    private val looper: Looper,
    private val handler: Handler,
    private val state: NotificationIconMonoState,
    private val scope: NotificationIconMonoScope,
    private val renderer: NotificationIconMonoRenderer,
    private val bitmaps: NotificationIconMonoBitmaps,
) {
    private var drawingSize = -1
    private var scaleField: java.lang.reflect.Field? = null
    private var scaleFieldResolved = false

    /** 息屏显示开关：只影响锁屏 / 息屏显示图标，与状态栏开关互不连带。 */
    fun setAodEnabled(next: Boolean) {
        if (next == state.aodEnabled) return
        state.aodEnabled = next
        val action =
            Runnable {
                if (state.aodEnabled) {
                    refreshIcons()
                } else {
                    restoreReplacements(keyguard = true)
                }
            }
        if (Looper.myLooper() === looper) action.run() else handler.post(action)
        ModuleLog.info(if (next) "MONO_ICON_AOD_ON" else "MONO_ICON_AOD_OFF")
    }

    /** 状态栏开关：打开时整体补刷，关闭时只恢复状态栏名下的替换。 */
    fun setEnabled(next: Boolean) {
        if (next == state.enabled) return
        state.enabled = next
        val action =
            Runnable {
                if (state.enabled) {
                    refreshIcons()
                } else {
                    restoreReplacements(keyguard = false)
                    state.report("MONO_ICON_RESTORE")
                }
            }
        if (Looper.myLooper() === looper) action.run() else handler.post(action)
    }

    /** 重新处理当前记住的全部图标：onView 会按各自开关（状态栏 / 锁屏）自行筛选。 */
    private fun refreshIcons() {
        val views = ArrayList<ImageView>(state.lastColors.size + state.candidateIcons.size)
        // 同步包装的集合迭代期间可能被钩子线程写入，须持锁取快照。
        synchronized(state.lastColors) { views.addAll(state.lastColors.keys) }
        synchronized(state.candidateIcons) { views.addAll(state.candidateIcons) }
        for (view in views) onView(view)
    }

    /** 只恢复指定开关名下的替换，保留另一项设置的已替换图标。 */
    private fun restoreReplacements(keyguard: Boolean) {
        // 持锁取快照、锁外恢复（与 refreshIcons 同范式）：恢复触发的 setImageDrawable 钩子
        // 可能重入 onView 写回 replacements，而 WeakHashMap.put 会顺带清除 GC 陈旧项
        // （结构变更），边迭代边恢复会撞 CME 中断恢复。
        val ledger = state.replacements
        val pending = ArrayList<Pair<ImageView, NotificationIconMonoState.Replacement>>()
        synchronized(ledger) {
            for ((view, replacement) in ledger) {
                if (replacement.keyguard == keyguard) pending.add(view to replacement)
            }
        }
        for ((view, replacement) in pending) {
            runCatching {
                if (view.drawable === replacement.drawable) view.setImageDrawable(replacement.source)
            }
            // 只删除本次恢复的那条台账（值仍为同一实例才删）：重入 onView 若已写入新 Replacement
            // （归属漂移且目标 scope 仍开启），保留新台账，避免视图显单色却无台账、
            // tint 抑制失效至下次 onView。显式持锁 check-and-remove：两参 remove 可能
            // 退化为 get→remove 各自加锁，间隙被其它线程 put 新台账会误删。
            synchronized(ledger) {
                if (ledger[view] === replacement) ledger.remove(view)
            }
        }
    }

    /**
     * 状态栏图标色下发（StatusBarIconView.setDecorColor，或息屏显示的 setIconColor /
     * setStaticDrawableColor）后的处理：记下颜色并重新处理该视图。
     *
     * 只有挂在主状态栏根下的图标才更新 [NotificationIconMonoState.lastStatusBarColor]：
     * 滚动通知需要与状态栏图标完全同源的颜色，息屏显示的颜色不能混入。
     */
    fun onDecorColor(view: ImageView, color: Int) {
        if (!MonoIconViewRules.hasAlpha(color)) return
        state.lastColors[view] = color
        if (!scope.isKeyguardIcon(view) &&
            NotificationIconScope.isMainStatusBarRoot(view.rootView.javaClass.name)
        ) {
            state.lastStatusBarColor = color
        }
        onView(view)
    }

    /**
     * 图标设置后的统一入口（setImageDrawable / setImageResource 都走这里）。
     *
     * - 开关打开且作用域命中：立即 onView；
     * - 开关打开但当前未命中：对 StatusBarIconView 系视图在挂载后补一次（View.post 在
     *   未挂载时会排到 attach 之后），覆盖“先设图、后挂进通知区”的绑定顺序；
     * - 开关关闭：仍把 StatusBarIconView 系视图记入候选表，开关打开时整体补刷。
     */
    fun onImageChanged(view: ImageView) {
        val isBarIcon = scope.isStatusBarIconView(view)
        if (scope.isMonoEnabledFor(view)) {
            if (scope.isNotificationIcon(view)) {
                state.candidateIcons.add(view)
                if (Looper.myLooper() === looper) onView(view) else handler.post { onView(view) }
            } else if (isBarIcon) {
                scheduleAfterAttach(view)
            }
        } else if (isBarIcon) {
            state.candidateIcons.add(view)
        }
    }

    /** 挂载后再判一次作用域并替换（只在主线程安全地触碰视图树）。 */
    private fun scheduleAfterAttach(view: ImageView) {
        view.post {
            if (!scope.isMonoEnabledFor(view)) {
                state.candidateIcons.add(view)
                return@post
            }
            if (scope.isNotificationIcon(view)) {
                state.candidateIcons.add(view)
                onView(view)
            }
        }
    }

    /**
     * 为一个通知图标视图渲染并换上单色位图。
     *
     * 与滚动通知 / 息屏显示共用 renderMonoIcon：同一套应用图标来源、包名适配、
     * 超采样 + 预乘 alpha 方框下采样（视图画布按系统绘制尺寸，而不是把超采样位图
     * 直接交给系统做多次双线性缩小）。
     *
     * 只解析应用包名（通知的 packageName 优先，其次图标视图 mSlot 的包名）以及手绘字形表
     * 识别未接来电所需的 category / tag / channel（不读通知正文）；普通应用不读
     * smallIcon / 通知图标像素，系统 / Shell / 框架通知才用视图原始 drawable 作单色来源。
     */
    fun onView(view: ImageView) {
        if (!scope.isMonoEnabledFor(view) || !scope.isNotificationIcon(view)) return
        val current = view.drawable ?: run {
            scope.noteSkip(view, "no_drawable")
            return
        }
        val color = colorOf(view) ?: mainStatusBarFallbackColor(view) ?: run {
            scope.noteSkip(view, "no_color")
            return
        }
        state.lastColors[view] = color
        state.candidateIcons.add(view)
        val previous = state.replacements[view]
        val source = if (previous != null && current === previous.drawable) previous.source else current
        if (previous != null && current === previous.drawable && previous.color == color) {
            // 同色早退也要刷新锁屏归属：视图可能已跨根迁移（状态栏 ↔ 锁屏/息屏显示），
            // 归属停留在迁移前的根会让 restoreReplacements 按错误的开关恢复。
            previous.keyguard = scope.isKeyguardIcon(view)
            return
        }
        val baseCanvas = targetCanvas(view)
        val targetHeight = targetHeightPx(view, baseCanvas)
        val pkg = scope.packageOf(view)
        val useNotificationIcon =
            MonoIconLogic.usesNotificationIconSource(pkg, renderer.isSystemNotificationPackage(view.context, pkg))
        val bitmap =
            runCatching {
                renderer.renderMonoIcon(
                    view.context,
                    source,
                    pkg,
                    color,
                    baseCanvas,
                    targetHeight,
                    notification = state.boundNotifications[view] ?: NotificationIconMonoNotificationReader.of(view),
                )
            }.getOrNull() ?: run {
                scope.noteSkip(view, "render_null:" + (pkg ?: "?"))
                return
            }
        replace(view, source, color, bitmap)
        val diagPkg = pkg ?: "?"
        if (state.diagSeen.add(diagKey(view, diagPkg))) {
            ModuleLog.debug(ModuleLog.TAG) {
                "MONO_ICON_SRC pkg=" + diagPkg +
                    " root=" + view.rootView.javaClass.simpleName +
                    " src=" + (if (useNotificationIcon) "notificationIcon" else "appIcon") +
                    " canvas=" + (baseCanvas * MonoIconLogic.SUPERSAMPLE) +
                    " ink=" + bitmaps.inkPercent(bitmap) + "%"
            }
        }
    }

    /**
     * 诊断日志的去重键。
     *
     * 同一个包在状态栏和息屏显示各出一条，避免状态栏先记过之后息屏显示这条再也看不到；
     * 排查「息屏显示没变」时首先要确认的正是息屏显示究竟有没有走到这里。
     */
    private fun diagKey(view: ImageView, pkg: String): String =
        (if (scope.isKeyguardIcon(view)) "kg:" else "sb:") + pkg

    private fun replace(view: ImageView, source: Drawable, color: Int, bitmap: Bitmap) {
        val replacement =
            NotificationIconMonoBitmaps.SizedBitmapDrawable(view.resources, bitmap, bitmap.width, bitmap.height)
        state.replacements[view] =
            NotificationIconMonoState.Replacement(source, color, replacement, scope.isKeyguardIcon(view))
        view.imageTintList = null
        view.colorFilter = null
        view.setImageDrawable(replacement)
    }

    /** 状态栏通知图标的画布边长：系统的图标绘制尺寸除以图标缩放系数。 */
    private fun targetCanvas(view: ImageView): Int =
        MonoIconGeometry.viewCanvasPx(drawingSizePx(view), iconScale(view))

    /** 系统的状态栏图标绘制尺寸（status_bar_icon_drawing_size，像素），首次读取后缓存。 */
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
        return if (value > 0) value else MonoIconGeometry.DEFAULT_DRAWING_SIZE_PX
    }

    /**
     * 目标字形高度（画布像素）：直接用系统自己的 status_bar_icon_drawing_size。
     *
     * 系统就是按这个尺寸画通知图标的，它本身已经和时钟对齐；模块只是不额外放大
     * （按画布 92% 铺满会把它再放大一截），换分辨率 / 密度时跟着系统一起缩放。
     */
    private fun targetHeightPx(view: ImageView, canvas: Int): Int =
        MonoIconGeometry.viewTargetHeightPx(drawingSizePx(view), canvas)

    /** StatusBarIconView 的图标缩放系数（mIconScale）；字段不存在或取值无效时按 1 处理。 */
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
        return MonoIconGeometry.validIconScale(runCatching { scaleField?.getFloat(view) }.getOrNull())
    }

    /**
     * 当前图标该用的颜色。
     *
     * 状态栏由系统通过 setDecorColor 给（lastColors）；息屏显示不给，颜色落在
     * StatusBarIconView 的 mIconColor 上（doze 时是白色）。字段都读不到、但确实是
     * 锁屏 / 息屏显示图标时用纯白：息屏显示本来就是黑底浅色字。
     */
    private fun colorOf(view: ImageView): Int? {
        state.lastColors[view]?.let { return it }
        for (name in MonoIconViewRules.COLOR_FIELDS) {
            val value = OemReflection.readField(view, name) as? Int ?: continue
            if (MonoIconViewRules.hasAlpha(value)) return value
        }
        return if (scope.isKeyguardIcon(view)) android.graphics.Color.WHITE else null
    }

    /**
     * 主状态栏通知图标颜色兜底：个别图标只绑了图、还没收到 setDecorColor（或走的是
     * 未挂钩的颜色入口）时，使用最近一次主状态栏下发的图标色，保证仍能替换成单色。
     * 锁屏 / 息屏显示保持「只认自身字段 / 纯白」的语义，不借用状态栏颜色。
     */
    private fun mainStatusBarFallbackColor(view: View): Int? {
        if (scope.isKeyguardIcon(view)) return null
        if (!NotificationIconScope.isMainStatusBarRoot(view.rootView.javaClass.name)) return null
        val color = state.lastStatusBarColor
        return color.takeIf { MonoIconViewRules.hasStatusBarColor(it) }
    }
}

/**
 * 息屏显示（AOD）通知图标行的接管：定位图标行并挂钩它的两条取图路径。
 *
 * 息屏内容挂在 NotificationShade 窗口的子树里，根视图既不是 StatusBarWindowView
 * 也不是 KeyguardRootView，所以「通知图标」的视图作用域判定不命中；而且图标行不是
 * ImageView 列表，而是 VariUIEngine 的 NotificationView 自己 onDraw 位图。
 * 它的类由插件 APK 的 ClassLoader 加载，只有一个实例在手才能拿到 Class，
 * 所以在 AOD 根布局创建后延迟几次遍历，找到就挂上。
 *
 * 是否转换由 [NotificationIconMonoState.aodEnabled] 把关，与状态栏开关无关；
 * 取图复用 [NotificationIconMonoRenderer.renderMonoIcon]。
 */
internal class NotificationIconMonoAodHook(
    private val module: XposedModule,
    private val handler: Handler,
    private val state: NotificationIconMonoState,
    private val renderer: NotificationIconMonoRenderer,
    private val bitmaps: NotificationIconMonoBitmaps,
) {
    private companion object {
        /** 息屏显示（AOD）通知图标行：VariUIEngine 里自己 onDraw 位图的自定义 View。 */
        const val EG_NOTIFICATION_VIEW = "com.oplus.egview.widget.NotificationView"

        /** AOD 根布局创建后延迟探测图标行的时刻（毫秒）。 */
        val PROBE_DELAYS_MS = longArrayOf(250L, 700L, 1400L, 2500L, 4000L)

        /** AOD 子树里查找图标行的最大深度。 */
        const val MAX_PROBE_DEPTH = 24
    }

    /** 已挂钩的 AOD 图标行类（由插件 APK 的 ClassLoader 加载，按类名去重）。 */
    private val egHooked = Collections.synchronizedSet(HashSet<String>())

    /**
     * AOD 展示时定位图标行并挂钩。
     *
     * 不论当前是否选了「单色图标」都要把钩子装上：用户可能在本次开机后
     * 才把息屏显示改成单色，而 AOD 根布局通常只创建一次，晚了就再也装不上。
     * 转换本身由 aodEnabled 把关，所以这里只负责定位与挂钩。
     */
    fun hookTreeProbe(classLoader: ClassLoader) {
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
                for (delay in PROBE_DELAYS_MS) {
                    handler.postDelayed({ probeTree(target) }, delay)
                }
                proceeded
            }
    }

    private fun probeTree(controller: Any?) {
        if (controller == null) return
        val root = OemReflection.callNoArg(controller, "getRootLayout") as? View ?: return
        if (!root.isAttachedToWindow) return
        findEgNotificationView(root, 0)
    }

    /** 在 AOD 子树里找 VariUIEngine 的 NotificationView；找到就挂一次钩。 */
    private fun findEgNotificationView(view: View, depth: Int) {
        if (depth > MAX_PROBE_DEPTH) return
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
     * 1. getPackageDrawable：状态栏通知 → 应用图标 → 圆角位图，直接把返回值换成单色；
     * 2. updateNotificationView：包名 + 原图（锁屏 / 批量数据路径），换掉 mIconMap 里的值。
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
                    val sbn = hookCall.args.getOrNull(2)
                    val appSource = proceeded as? Drawable
                    if (state.aodEnabled && host != null && pkg != null && appSource != null &&
                        !aodIconRowFull(host)
                    ) {
                        // 系统 / Shell / 框架通知在这个入口拿到的是应用图标（通用系统图标），
                        // 改用 StatusBarNotification 自带的 smallIcon 作单色来源；这里没解析到时，
                        // monoAodDrawable / renderMonoIcon 会用同一个 SBN 再兜底解析一次。
                        val source =
                            if (MonoIconLogic.usesNotificationIconSource(
                                    pkg,
                                    renderer.isSystemNotificationPackage(host.context, pkg),
                                )
                            ) {
                                NotificationIconMonoNotificationReader.smallIconDrawable(host.context, sbn)
                            } else {
                                appSource
                            }
                        val mono =
                            runCatching { monoAodDrawable(host, pkg, source, sbn) }.getOrNull()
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
                    if (state.aodEnabled && host != null && pkg != null && source != null &&
                        !aodIconRowFull(host)
                    ) {
                        runCatching { replaceEgIcon(host, pkg, source, null) }
                    }
                    proceeded
                }
        }.onFailure { ModuleLog.warn("MONO_ICON_EG_UPDATE_HOOK_FAILED", it) }
    }

    /** 图标行最多 6 个，第 6 个起系统画的是「…」，不转换。 */
    private fun aodIconRowFull(host: View): Boolean {
        val shown =
            OemReflection.readField(host, "mHasShowNotificationList") as? Collection<*> ?: return false
        return MonoIconViewRules.isAodIconRowFull(shown.size)
    }

    private fun replaceEgIcon(host: View, pkg: String, source: Drawable?, notification: Any?) {
        val map = OemReflection.readField(host, "mIconMap") as? MutableMap<Any?, Any?> ?: return
        val mono = monoAodDrawable(host, pkg, source, notification) ?: return
        map[pkg] = mono
        host.postInvalidate()
        if (state.diagSeen.add("aod:" + pkg)) {
            ModuleLog.debug(ModuleLog.TAG) { "MONO_ICON_AOD_ICON pkg=" + pkg + " src=update" }
        }
    }

    /**
     * 一条通知的图标 → 单色 Drawable。
     *
     * 尺寸取 NotificationView 自己的 mIconSize（dp_16 对应的像素），颜色取它的
     * 「更多」文字色（AOD 前景色，通常纯白）。普通应用只按包名取应用图标；系统 / Shell /
     * 框架通知用 [source]（通知自带 smallIcon），取图完全复用状态栏 / 滚动通知那一套。
     */
    private fun monoAodDrawable(
        host: View,
        pkg: String,
        source: Drawable?,
        notification: Any? = null,
    ): Drawable? {
        val size =
            MonoIconGeometry.aodIconSizePx(
                density = host.resources.displayMetrics.density,
                fieldSize = (OemReflection.readField(host, "mIconSize") as? Int),
            )
        val color =
            (OemReflection.readField(host, "mMoreTextPaint") as? Paint)?.color
                ?.takeIf { MonoIconViewRules.hasAlpha(it) }
                ?: Color.WHITE
        val bitmap =
            renderer.renderMonoIcon(host.context, source, pkg, color, size, notification = notification)
                ?: return null
        if (state.diagSeen.add("aod:" + pkg)) {
            ModuleLog.debug(ModuleLog.TAG) {
                "MONO_ICON_AOD_ICON pkg=" + pkg +
                    " size=" + size +
                    " color=" + Integer.toHexString(color) +
                    " ink=" + bitmaps.inkPercent(bitmap) + "%"
            }
        }
        return NotificationIconMonoBitmaps.SizedBitmapDrawable(host.resources, bitmap, bitmap.width, bitmap.height)
    }
}

/**
 * 通知图标单色化的位图与 drawable 处理：drawable → 像素、alpha 掩码 → 单色位图、
 * 超采样位图 → 目标画布。
 *
 * 只做图形变换，不选择候选：候选顺序在 [NotificationIconMonoExtractor] 与
 * [NotificationIconMonoAppIconRenderer]，像素级判定在 logic/ 的 MonoIcon* 对象里。
 */
internal class NotificationIconMonoBitmaps {

    /**
     * 把一张 Drawable（完整应用图标 / 自适应前景层）渲染成 canvas×canvas 像素。
     *
     * 先用克隆件清掉 tint / colorFilter 绘制，保证拿到的是原始图案；克隆件画不出可见像素时
     * 直接绘制原图（绘制期间临时改 bounds）。
     */
    fun renderAppIconDrawablePixels(
        context: Context,
        drawable: Drawable,
        canvas: Int,
    ): IntArray? {
        val cloned =
            runCatching { renderDrawable(drawable, context.resources, canvas, canvas) }.getOrNull()
        if (cloned != null && MonoIconGeometry.hasAnyVisiblePixel(cloned)) return cloned
        return runCatching { renderLayer(drawable, canvas) }.getOrNull()
    }

    /** 把给定的 drawable 克隆后画到 width×height 像素数组（清掉 tint/colorFilter）。 */
    private fun renderDrawable(
        source: Drawable,
        resources: Resources,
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

    /**
     * 多色不透明底板前景 → 线稿位图。
     *
     * 只认 [MonoIconLogic.extractPlateInkMask] 判定命中的前景（浅色 / 有彩度的不透明底板 +
     * 深色线稿）；不命中返回 null，QQ / 豆包 / 番茄这类常规 alpha 剪影图标继续走后续候选。
     */
    fun plateInkBitmap(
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

    /** 区域生长去底后上色；掩码是整块底板或没有墨迹时返回 null。 */
    fun glyph(
        pixels: IntArray,
        width: Int,
        height: Int,
        color: Int,
        canvas: Int,
        fillHoles: Boolean = false,
        targetHeight: Int = 0,
    ): Bitmap? {
        val mask = MonoIconGlyphMask.glyphMask(pixels, width, height, fillHoles) ?: return null
        if (MonoIconLogic.isBackdropPlateMask(mask, width, height)) return null
        return paint(mask, width, height, color, canvas, targetHeight)
    }

    /**
     * 照片式：去掉近白底板后按亮度映射 alpha，人像 / 照片类图标靠它保住长相。
     *
     * 近白底板的判定在 [MonoIconLogic.extractStencilMask]；这里只负责填孔、
     * 整块底板校验、上色和缩放。
     */
    fun stencil(
        pixels: IntArray,
        width: Int,
        height: Int,
        color: Int,
        canvas: Int,
        fillHoles: Boolean = false,
        targetHeight: Int = 0,
    ): Bitmap? {
        // 近白底板的判定（只把三个通道都接近纯白的像素当底板，饱和亮色保留）在
        // MonoIconLogic；这里只负责填孔校验、上色和缩放。
        val inkMask = MonoIconLogic.extractStencilMask(pixels, width, height) ?: return null
        if (fillHoles) {
            // 需要实心剪影时：被线条包住的白色细节填实，外部白底（与边缘连通）保持透明。
            MonoIconLogic.fillEnclosedTransparent(inkMask, width, height)
        }
        // 整块底板（圆角方形 / 圆形、横纵铺满画布）转 alpha 后仍是整块图形，必须拦掉；
        // 普通实心图案（盾牌 / 圆徽标）在画布内留有边距，不应被误判为底板。
        if (MonoIconLogic.isBackdropPlateMask(inkMask, width, height)) return null
        val out = IntArray(inkMask.size)
        val colorAlpha = Color.alpha(color)
        val rgb = color and 0x00FFFFFF
        for (index in inkMask.indices) {
            val alpha = inkMask[index]
            if (alpha <= MonoIconLogic.TRANSPARENT_ALPHA) continue
            out[index] = ((alpha * colorAlpha / 255) shl 24) or rgb
        }
        val source = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        source.setPixels(out, 0, width, 0, 0, width, height)
        return fit(source, canvas, targetHeight)
    }

    /** 把 alpha 掩码按目标色上色，并把图形包围盒等比铺进固定画布；掩码没有墨迹时返回 null。 */
    fun paint(
        mask: IntArray,
        width: Int,
        height: Int,
        color: Int,
        canvas: Int,
        targetHeight: Int = 0,
    ): Bitmap? {
        // 没有墨迹的掩码不出图。
        if (MonoIconGeometry.maskBounds(mask, width, height) == null) return null
        // 统一上色：可见像素 RGB 恒为目标 tint（绝不出灰色 RGB），alpha 保留掩码细节。
        val out = MonoIconLogic.tintMask(mask, color)
        val source = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        source.setPixels(out, 0, width, 0, 0, width, height)
        return fit(source, canvas, targetHeight)
    }

    /**
     * 等比铺满固定画布：所有图标落屏大小一致。
     *
     * 图形整体没有可见像素时回收 [source] 并返回 null；缩放与居中的计算见
     * [MonoIconGeometry.planFit]。
     */
    fun fit(source: Bitmap, canvas: Int, targetHeight: Int = 0): Bitmap? {
        val width = source.width
        val height = source.height
        val pixels = IntArray(width * height)
        source.getPixels(pixels, 0, width, 0, 0, width, height)
        val bounds = MonoIconGeometry.argbBounds(pixels, width, height, alpha = 0)
        if (bounds == null) {
            source.recycle()
            return null
        }
        val plan = MonoIconGeometry.planFit(bounds.width, bounds.height, canvas, targetHeight)
        val out = Bitmap.createBitmap(canvas, canvas, Bitmap.Config.ARGB_8888)
        Canvas(out).drawBitmap(
            source,
            Rect(bounds.left, bounds.top, bounds.right + 1, bounds.bottom + 1),
            android.graphics.RectF(
                plan.offsetX,
                plan.offsetY,
                plan.offsetX + plan.drawWidth,
                plan.offsetY + plan.drawHeight,
            ),
            Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG),
        )
        source.recycle()
        return out
    }

    /**
     * 把原图标转成单色剪影（亮度映射成 alpha，统一用当前目标 tint 上色），
     * 保留原图长相且不输出灰阶外观：状态栏里所有通知图标都是同一种纯色风格。
     *
     * 抠不到主体的图标（照片式 launcher 图）不逐个适配，直接以中灰为轴拉高对比（1.55）
     * 后按亮度生成掩码：暗色页面（亮 tint）以亮度作 alpha，亮色页面（深 tint）取反作 alpha，
     * 与灰度相对背景的可见度一致；掩码映射见 [MonoIconLogic.grayscaleAlphaMask]。
     */
    fun grayscale(
        pixels: IntArray,
        width: Int,
        height: Int,
        canvas: Int,
        color: Int,
        pkg: String? = null,
        targetHeight: Int = 0,
    ): Bitmap? {
        if (width <= 0 || height <= 0) return null
        val mask = MonoIconLogic.grayscaleAlphaMask(pixels, color, pkg) ?: return null
        return paint(mask, width, height, color, canvas, targetHeight)
    }

    /** 统一占位图形：一个气泡（圆形 + 左下小尾巴）。 */
    fun bubble(color: Int, canvas: Int): Bitmap {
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
     * BitmapDrawable 再做一次密度 / 双线性缩放造成锯齿或发虚。状态栏、滚动通知、息屏显示共用。
     */
    fun downsampleToCanvas(
        source: Bitmap,
        targetCanvas: Int,
        factor: Int,
        resources: Resources,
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
        val plan = MonoIconGeometry.planDownsample(width, height, targetCanvas, factor)
        // 尺寸不匹配时 plan 不做方框下采样：renderMonoIcon 总是按 plan 输出 targetCanvas*factor，
        // 不匹配属于异常输入，保持原尺寸比缩放出错更安全。
        val outPixels: IntArray =
            if (plan.boxFilter) {
                MonoIconLogic.downsamplePremultiplied(pixels, width, height, factor)
            } else {
                pixels
            }
        val out = Bitmap.createBitmap(plan.width, plan.height, Bitmap.Config.ARGB_8888)
        out.setPixels(outPixels, 0, plan.width, 0, 0, plan.width, plan.height)
        out.density = resources.displayMetrics.densityDpi
        return out
    }

    /** 读取整张位图的 ARGB 像素。 */
    fun pixels(bitmap: Bitmap): IntArray {
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        return pixels
    }

    /** 位图上是否有得见图形：可见像素占比达到 [MonoIconGeometry.MIN_VISIBLE_PERCENT]。 */
    fun hasVisiblePixels(bitmap: Bitmap): Boolean = MonoIconGeometry.hasVisiblePixels(pixels(bitmap))

    /** 墨迹包围盒的长边占位图宽度的百分比（诊断日志用）。 */
    fun inkPercent(bitmap: Bitmap): Int =
        MonoIconGeometry.inkPercent(
            MonoIconGeometry.inkMaxDimension(pixels(bitmap), bitmap.width, bitmap.height),
            bitmap.width,
        )

    /**
     * 固有尺寸固定为位图尺寸的 BitmapDrawable。
     *
     * 显式开启滤波 / 抖动，并让 Bitmap 密度与目标屏幕一致，避免系统再按密度做一次
     * 额外缩放导致边缘发虚或锯齿。
     */
    class SizedBitmapDrawable(
        res: Resources,
        bitmap: Bitmap,
        private val fixedWidth: Int,
        private val fixedHeight: Int,
    ) : BitmapDrawable(res, bitmap) {
        init {
            isFilterBitmap = true
            bitmap.density = res.displayMetrics.densityDpi
            setTargetDensity(res.displayMetrics)
        }

        override fun getIntrinsicWidth(): Int = fixedWidth

        override fun getIntrinsicHeight(): Int = fixedHeight
    }
}

/**
 * 通知图标按包名替换字形的入口：按通知的包名与 category / tag / channel 选出手绘或描摹字形，
 * 并把字形绘制成位图；没有命中时交给自动链路。
 *
 * 选择规则（未接来电 → 手绘登记表 → 描摹数据表 → 软件更新）在 logic/NotificationIconOverrideRules，
 * 手绘字形的 Path 构造在 hook/NotificationIconOverrideGlyphPaths，位图化在
 * hook/NotificationIconOverrideRenderer。本对象的函数名与签名是对外约定，
 * 调用方为 [NotificationIconMonoAppIconRenderer]。
 *
 * 只有自动链路认不出来的应用才登记字形。美团这类「白底 + 彩色图案」的图标，自动链路的
 * 浅色底分割就能拿到完整剪影（见 io.github.hoerire.free.logic.icon.MonoIconLogic.extractFlatBackgroundMask），
 * 不按包名登记；其余未登记的应用一律走 [NotificationIconMonoAppIconRenderer] 的多层取图。
 */
internal object NotificationIconOverrides {
    /**
     * Nano 光学标定因子（A 方案）：描摹的「R」是实心粗体字形，按满盒高度对齐会比
     * 相邻带内边距的原生图标光学显大；仅把 Nano 的墨迹缩到 drawing box 的约 85%，
     * 与描边邻图标光学齐平。其它包传 opticalScale=1 保持满盒不变。
     */
    const val NANO_OPTICAL_SCALE = 0.85f

    /**
     * 按通知与包名选择手绘 / 描摹字形；没有命中返回 null。
     *
     * 未接来电、软件更新用通知元数据识别；调用方没有 StatusBarNotification 时传 null，
     * 此时只按 pkg 匹配包名表。
     *
     * @param pkg      通知所属应用包名
     * @param category 通知 category（未接来电 = missed_call）
     * @param tag      通知 tag（ColorOS 是 MissedCallNotifierImplExt）
     * @param channel  通知 channel id（ColorOS 是 contacts_missed_call_notification_channel_id）
     */
    fun pathFor(pkg: String?, category: String?, tag: String?, channel: String?): Path? =
        when (val selection = NotificationIconOverrideRules.select(pkg, category, tag, channel)) {
            is NotificationIconOverrideSelection.HandDrawn ->
                NotificationIconOverrideGlyphPaths.pathOf(selection.glyph)
            is NotificationIconOverrideSelection.Traced -> traced(selection.data)
            NotificationIconOverrideSelection.None -> null
        }

    /**
     * 该包名是否走描摹字形（EVEN_ODD 挖空）。
     *
     * 暗色页面下这类字形的内部孔会被 [render] 填实；手绘字形（用 Path.Op.DIFFERENCE
     * 表达眼睛 / 刻度等细节）不受影响，亮色页面仍按 EVEN_ODD 渲染。
     */
    fun isTracedGlyph(pkg: String?): Boolean = NotificationIconOverrideRules.isTracedGlyph(pkg)

    /** 供纯 JVM 单测校验描摹字形数据（只读字符串，不构造 [Path]）。 */
    internal fun tracedGlyphData(pkg: String?): String? =
        pkg?.let { NotificationIconOverrideGlyphData.TRACED_GLYPHS[it] }

    /**
     * 该包名是否在按包名登记的手绘 / 描摹 / 软件更新字形表里。
     *
     * 只查字符串集合，不构造 [Path]，也不看通知的 category / tag / channel，
     * 供纯 JVM 单测验证包名表，以及调用方按包名判断是否有 override。
     */
    fun hasPackageOverride(pkg: String?): Boolean =
        NotificationIconOverrideRules.hasPackageOverride(pkg)

    /** 把字形画进位图，缩放与填孔规则见 [NotificationIconOverrideRenderer.render]。 */
    fun render(
        path: Path,
        color: Int,
        canvas: Int,
        targetHeight: Int = 0,
        fillEnclosedHoles: Boolean = false,
        opticalScale: Float = 1f,
    ): Bitmap =
        NotificationIconOverrideRenderer.render(
            path,
            color,
            canvas,
            targetHeight,
            fillEnclosedHoles,
            opticalScale,
        )

    /**
     * 描摹数据串 → Path：每个环 moveTo 首点、lineTo 其余点后 close，填充规则 EVEN_ODD。
     * 数据串里没有任何成环的坐标时返回 null，调用方按「没有命中」继续走自动链路。
     */
    private fun traced(data: String): Path? {
        val loops = NotificationIconOverrideTracedData.loops(data)
        if (loops.isEmpty()) return null
        val path = Path()
        path.fillType = Path.FillType.EVEN_ODD
        for (points in loops) {
            path.moveTo(points.first().first, points.first().second)
            for (i in 1 until points.size) path.lineTo(points[i].first, points[i].second)
            path.close()
        }
        return path
    }
}

/**
 * 通知图标字形的位图化：把字形的 Path 按图形自身包围盒缩放、居中画到正方形位图，
 * 暗色页面下把 EVEN_ODD 挖出的内部孔填实。
 */
internal object NotificationIconOverrideRenderer {
    /** 高度兜底比例：正常由调用方按状态栏时钟数字的高度传入。 */
    private const val HEIGHT_FILL = 0.78f

    /**
     * 把字形画进画布：按**图形自身包围盒**高度对齐（高度由调用方传入，与状态栏时钟
     * 数字对齐，缺省时按 [HEIGHT_FILL] 兜底），宽度最多占满画布。
     * [opticalScale] 为光学标定因子：默认 1 保持满盒；Nano 传 NotificationIconOverrides.NANO_OPTICAL_SCALE
     * 把墨迹缩到约 85%，与带内边距的邻图标光学齐平（A 方案，仅 Nano）。
     */
    fun render(
        path: Path,
        color: Int,
        canvas: Int,
        targetHeight: Int = 0,
        fillEnclosedHoles: Boolean = false,
        opticalScale: Float = 1f,
    ): Bitmap {
        val bitmap = Bitmap.createBitmap(canvas, canvas, Bitmap.Config.ARGB_8888)
        val bounds = RectF()
        path.computeBounds(bounds, true)
        if (bounds.width() <= 0f || bounds.height() <= 0f) return bitmap
        val target = Canvas(bitmap)
        // 光学标定（A 方案）：高度对齐目标乘 opticalScale；默认 1 不变，仅 Nano 传 0.85。
        val heightPx = (if (targetHeight > 0) targetHeight.toFloat() else canvas * HEIGHT_FILL) * opticalScale
        // 手绘图形与自动链路同一规则：高度对齐，宽度最多占满画布。
        val scale =
            minOf(
                heightPx / bounds.height(),
                canvas.toFloat() / bounds.width(),
            )
        target.scale(scale, scale)
        target.translate(
            (canvas / scale - bounds.width()) / 2f - bounds.left,
            (canvas / scale - bounds.height()) / 2f - bounds.top,
        )
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = color
        target.drawPath(path, paint)
        if (!fillEnclosedHoles) return bitmap
        // 暗色页面：EVEN_ODD 挖空产生的内部孔填实，外部透明背景保持透明。
        val pixels = IntArray(canvas * canvas)
        bitmap.getPixels(pixels, 0, canvas, 0, 0, canvas, canvas)
        val mask = IntArray(canvas * canvas) { pixels[it] ushr 24 }
        MonoIconLogic.fillEnclosedTransparent(mask, canvas, canvas)
        val colorAlpha = (color ushr 24) and 0xFF
        val rgb = color and 0x00FFFFFF
        val out = IntArray(canvas * canvas)
        for (index in mask.indices) {
            val alpha = mask[index]
            if (alpha <= MonoIconLogic.TRANSPARENT_ALPHA) continue
            out[index] = ((alpha * colorAlpha / 255) shl 24) or rgb
        }
        val filled = Bitmap.createBitmap(canvas, canvas, Bitmap.Config.ARGB_8888)
        filled.setPixels(out, 0, canvas, 0, 0, canvas, canvas)
        bitmap.recycle()
        return filled
    }
}

/**
 * 通知图标手绘字形的 Path 构造：每种字形在 24×24 网格上拼成单色剪影，首次使用时构造并缓存。
 *
 * 包名与字形种类的对应关系见 logic/NotificationIconOverrideRules，手写轮廓的坐标见
 * [NotificationIconOverrideGlyphData]。本对象只把几何画成 Path，不做包名判断。
 *
 * 画法约定：
 * - 用 Path 的圆 / 圆角矩形 / 二次贝塞尔拼形，单色剪影；颜色只能靠挖空（`Path.Op.DIFFERENCE`）表达；
 * - 坐标系 y 向下，半圆不可裁反；
 * - 尺寸由 hook/NotificationIconOverrideRenderer 按状态栏时钟数字的高度对齐，字形坐标不必凑满 24。
 *
 * 新增字形的步骤：
 * 1. 量图：从应用的 APK 里解出 launcher 图（mipmap 里的 png / webp），量出各图元的外接框，
 *    再除以「图标边长 / 24」换成 24×24 网格坐标；
 * 2. 画字形：按上述画法约定在本对象加一个构造函数，并加一个对应的 `xxxPath` 缓存字段
 *    （写法同 [appStorePath]）；
 * 3. 登记：在 logic/NotificationIconOverrideRules 的登记表里加「包名集合 → 字形种类」。
 *
 * 字形先经 tmp/icongen/ 下的 Java 预览程序（`BagFinal*.java`，与本文件同一套几何）出预览图，
 * 确认形状后再进包。
 */
internal object NotificationIconOverrideGlyphPaths {
    private var chatPath: Path? = null
    private var phonePath: Path? = null
    private var oneplusCommunityPath: Path? = null
    private var ccPath: Path? = null
    private var softwareUpdatePath: Path? = null
    private var appStorePath: Path? = null
    private var clockPath: Path? = null
    private var taobaoPath: Path? = null
    private var galleryPath: Path? = null
    private var weatherPath: Path? = null
    private var baiduNetdiskPath: Path? = null
    private var securityPermissionPath: Path? = null

    /** 返回 [glyph] 对应的 Path；首次调用构造并缓存，之后的调用返回缓存实例。 */
    fun pathOf(glyph: NotificationIconOverrideGlyph): Path =
        when (glyph) {
            NotificationIconOverrideGlyph.CHAT -> chat()
            NotificationIconOverrideGlyph.PHONE -> phone()
            NotificationIconOverrideGlyph.ONEPLUS_COMMUNITY -> oneplusCommunity()
            NotificationIconOverrideGlyph.CC -> cc()
            NotificationIconOverrideGlyph.SOFTWARE_UPDATE -> softwareUpdate()
            NotificationIconOverrideGlyph.APP_STORE -> appStore()
            NotificationIconOverrideGlyph.CLOCK -> clock()
            NotificationIconOverrideGlyph.GALLERY -> gallery()
            NotificationIconOverrideGlyph.TAOBAO -> taobao()
            NotificationIconOverrideGlyph.BAIDU_NETDISK -> baiduNetdisk()
            NotificationIconOverrideGlyph.WEATHER -> weather()
            NotificationIconOverrideGlyph.SECURITY_PERMISSION -> securityPermission()
        }

    /** 短信：标准气泡，圆角矩形 + 左下尾巴，三个圆点挖空。 */
    private fun chat(): Path {
        chatPath?.let { return it }
        val path = Path()
        path.addRoundRect(RectF(2f, 3f, 22f, 17f), 4.5f, 4.5f, Path.Direction.CW)
        val tail = Path()
        tail.moveTo(6.5f, 16.5f)
        tail.lineTo(6.5f, 22f)
        tail.lineTo(11.5f, 16.5f)
        tail.close()
        path.op(tail, Path.Op.UNION)
        val dots = Path()
        dots.addCircle(8.2f, 9.8f, 1.45f, Path.Direction.CW)
        dots.addCircle(12f, 9.8f, 1.45f, Path.Direction.CW)
        dots.addCircle(15.8f, 9.8f, 1.45f, Path.Direction.CW)
        path.op(dots, Path.Op.DIFFERENCE)
        chatPath = path
        return path
    }

    /** 听筒（斜置）：上下两个圆角盖 + 中间弯柄，电话/未接来电通用。 */
    private fun phone(): Path {
        phonePath?.let { return it }
        val path = Path()
        path.moveTo(6.6f, 12.2f)
        path.cubicTo(4.9f, 9.9f, 4.6f, 7.1f, 5.7f, 5.7f)
        path.cubicTo(6.5f, 4.7f, 7.9f, 4.5f, 9.0f, 5.0f)
        path.lineTo(10.7f, 5.8f)
        path.cubicTo(11.7f, 6.2f, 12.1f, 7.4f, 11.7f, 8.4f)
        path.lineTo(11.0f, 10.1f)
        path.cubicTo(10.8f, 10.6f, 10.9f, 11.1f, 11.3f, 11.5f)
        path.cubicTo(12.2f, 12.4f, 13.2f, 13.1f, 14.3f, 13.6f)
        path.cubicTo(14.8f, 13.8f, 15.4f, 13.8f, 15.9f, 13.4f)
        path.lineTo(17.6f, 12.2f)
        path.cubicTo(18.5f, 11.6f, 19.7f, 11.8f, 20.4f, 12.6f)
        path.lineTo(21.4f, 13.9f)
        path.cubicTo(22.1f, 14.8f, 21.9f, 16.1f, 21.0f, 16.8f)
        path.cubicTo(19.7f, 17.8f, 18.1f, 18.2f, 16.4f, 18.1f)
        path.cubicTo(12.7f, 17.7f, 9.0f, 15.6f, 6.6f, 12.2f)
        path.close()
        phonePath = path
        return path
    }

    /**
     * CC 加速器：按 [NotificationIconOverrideGlyphData.CC_CONTOURS] 逐环连线，
     * 每条轮廓 moveTo 首点、lineTo 其余点后 close。
     */
    private fun cc(): Path {
        ccPath?.let { return it }
        val path = Path()
        for (contour in NotificationIconOverrideGlyphData.CC_CONTOURS) {
            path.moveTo(contour[0], contour[1])
            var i = 2
            while (i + 1 < contour.size) {
                path.lineTo(contour[i], contour[i + 1])
                i += 2
            }
            path.close()
        }
        ccPath = path
        return path
    }

    /**
     * 软件更新：直接画「17」两个数字。
     *
     * 原图标是「彩底 + 软件包图形」，自动取图在不同机型上结果差别很大：有的机型能抠出图案，
     * 有的只剩一团杂边，认不出是更新通知。本实现不做抠图，按通知本身的含义画版本数字，
     * 小尺寸下也能辨认。
     */
    private fun softwareUpdate(): Path {
        softwareUpdatePath?.let { return it }
        val path = Path()
        // 「1」：带旗的 1。旗在左上，竖笔 2.9 单位宽。
        path.moveTo(3.8f, 9.6f)
        path.lineTo(7.2f, 6.4f)
        path.lineTo(10.2f, 6.4f)
        path.lineTo(10.2f, 19.6f)
        path.lineTo(7.3f, 19.6f)
        path.lineTo(7.3f, 10.2f)
        path.close()
        // 「7」：横笔 + 向左下的斜笔，横笔与 1 之间留 1.6 单位间距。
        path.moveTo(11.8f, 6.4f)
        path.lineTo(21.0f, 6.4f)
        path.lineTo(17.2f, 19.6f)
        path.lineTo(14.2f, 19.6f)
        path.lineTo(17.4f, 9.3f)
        path.lineTo(11.8f, 9.3f)
        path.close()
        softwareUpdatePath = path
        return path
    }

    /**
     * 应用商店：照原图标画的手提袋，由上窄下宽的包身、细而宽的提手和四个应用格组成。
     *
     * 原图标是「绿底 + 拱形提手 + 2×2 四个圆角块」，通知图标走自动抠图只剩一圈碎边，
     * 因此把整只袋子重画。包身按原图标量取的比例（上沿 6.0–18.0、下沿 4.8–19.2、圆角 2.4），
     * 提手粗 0.96、跨 9.2，四个应用格用挖空表达（缩到 20px 时自然模糊，不影响袋子轮廓）。
     */
    private fun appStore(): Path {
        appStorePath?.let { return it }
        // 提手：细而宽的拱形，两端落在包口上沿。
        val path = archBand(7.4f, 10.4f, 12f, 1.2f, 16.6f, 10.4f, 0.48f)
        // 包身：上窄下宽，两侧带一点外扩，四角圆。
        val body = Path()
        body.moveTo(6.0f, 10.2f)
        body.lineTo(18.0f, 10.2f)
        body.quadTo(19.2f, 10.2f, 19.6f, 18.2f)
        body.quadTo(19.2f, 20.6f, 16.8f, 20.6f)
        body.lineTo(7.2f, 20.6f)
        body.quadTo(4.8f, 20.6f, 4.4f, 18.2f)
        body.quadTo(4.8f, 10.2f, 6.0f, 10.2f)
        body.close()
        path.op(body, Path.Op.UNION)
        // 四个应用格：与原图标同位置同尺寸，挖空。
        val cells = Path()
        for (cx in floatArrayOf(9.95f, 14.05f)) {
            for (cy in floatArrayOf(13.6f, 16.9f)) {
                cells.addRoundRect(
                    RectF(cx - 1.45f, cy - 1.45f, cx + 1.45f, cy + 1.45f),
                    1.15f,
                    1.15f,
                    Path.Direction.CW,
                )
            }
        }
        path.op(cells, Path.Op.DIFFERENCE)
        appStorePath = path
        return path
    }

    /**
     * 天气：云 + 后面的太阳。
     *
     * 参照原图标：太阳圆盘在云的右上角后面，只露出上半；云由三团 + 圆角底座并成。
     * 两者同色会糊成一团，因此先把云外扩 0.65 再从太阳里扣掉，留一条缝表示「云在太阳前面」。
     */
    private fun weather(): Path {
        weatherPath?.let { return it }
        val cloud = cloudShape(0f)
        val sun = Path()
        sun.addCircle(16.8f, 9.0f, 4.4f, Path.Direction.CW)
        sun.op(cloudShape(0.65f), Path.Op.DIFFERENCE)
        val path = Path()
        path.op(sun, Path.Op.UNION)
        path.op(cloud, Path.Op.UNION)
        weatherPath = path
        return path
    }

    /**
     * 安全隐私（权限管理）：照原图标重画的盾牌 + 钥匙孔。
     *
     * 原图标是蓝底上的细线白盾牌（线宽约 6/213px，换算到 24 网格只有约 1 格），
     * 自动提取后在状态栏 20 多像素下只剩 1px 细线，几乎不可见。本实现按原图比例保留
     * 盾牌外形和中间的圆环 + 竖柄钥匙孔，把线宽统一加粗到约 1.9 格（盾牌外框
     * 外 15.8 × 高 20.2；钥匙孔圆心 (12, 9.5)、外径 3.8 / 内径 1.9），小尺寸下也清楚。
     */
    private fun securityPermission(): Path {
        securityPermissionPath?.let { return it }
        val outer = Path()
        outer.moveTo(12f, 2f)
        outer.lineTo(19f, 3.6f)
        outer.quadTo(19.9f, 3.9f, 19.9f, 5.3f)
        outer.lineTo(19.9f, 14.6f)
        outer.cubicTo(19.9f, 17.2f, 17f, 19.6f, 13.2f, 21.6f)
        outer.quadTo(12f, 22.2f, 10.8f, 21.6f)
        outer.cubicTo(7f, 19.6f, 4.1f, 17.2f, 4.1f, 14.6f)
        outer.lineTo(4.1f, 5.3f)
        outer.quadTo(4.1f, 3.9f, 5f, 3.6f)
        outer.close()
        val inner = Path()
        inner.moveTo(12f, 3.95f)
        inner.lineTo(17.55f, 5.16f)
        inner.quadTo(18f, 5.5f, 18f, 6.2f)
        inner.lineTo(18f, 13.8f)
        inner.cubicTo(18f, 15.8f, 15.6f, 18f, 13.1f, 19.85f)
        inner.quadTo(12f, 20.45f, 10.9f, 19.85f)
        inner.cubicTo(8.4f, 18f, 6f, 15.8f, 6f, 13.8f)
        inner.lineTo(6f, 6.2f)
        inner.quadTo(6f, 5.5f, 6.45f, 5.16f)
        inner.close()
        val shield = Path()
        shield.op(outer, inner, Path.Op.DIFFERENCE)
        val ring = Path()
        ring.addCircle(12f, 9.5f, 3.8f, Path.Direction.CW)
        val hole = Path()
        hole.addCircle(12f, 9.5f, 1.9f, Path.Direction.CW)
        ring.op(hole, Path.Op.DIFFERENCE)
        val stem = Path()
        stem.addRoundRect(RectF(11.05f, 11.4f, 12.95f, 16.6f), 0.95f, 0.95f, Path.Direction.CW)
        ring.op(stem, Path.Op.UNION)
        shield.op(ring, Path.Op.UNION)
        securityPermissionPath = shield
        return shield
    }

    /** 云：三团椭圆 + 圆角底座；[inflate] 用于生成"云外扩一圈"的形状。 */
    private fun cloudShape(inflate: Float): Path {
        val d = inflate
        val path = Path()
        // 左下这一团必须和底板同一条底边（18.6）：多探 1 个单位会在云底留下一个
        // 小尖角，状态栏 24px 下就是"左下角多出来一点点"。
        path.addOval(RectF(4.4f - d, 11.6f - d, 11.4f + d, 18.6f + d), Path.Direction.CW)
        path.addOval(RectF(7.2f - d, 8.6f - d, 16.4f + d, 17.8f + d), Path.Direction.CW)
        path.addOval(RectF(12.2f - d, 8.9f - d, 21.2f + d, 17.9f + d), Path.Direction.CW)
        path.addRoundRect(
            RectF(4.6f - d, 14.0f - d, 19.6f + d, 18.6f + d),
            3.4f + d,
            3.4f + d,
            Path.Direction.CW,
        )
        return path
    }

    /**
     * 相册：相框 + 两座山 + 太阳。
     *
     * 系统通知的图标经状态栏包装后提取失败，因此直接画图形：圆角相框减去内框，留出约 2.4 单位宽的
     * 边框；框内两座山峰，右上角一个太阳。
     */
    private fun gallery(): Path {
        galleryPath?.let { return it }
        val path = Path()
        // 圆角相框：外框减去内框，留出约 2.4 单位宽的边框
        path.addRoundRect(RectF(2f, 3.5f, 22f, 20.5f), 3.2f, 3.2f, Path.Direction.CW)
        val inner = Path()
        inner.addRoundRect(RectF(4.6f, 6.1f, 19.4f, 17.9f), 1.2f, 1.2f, Path.Direction.CW)
        path.op(inner, Path.Op.DIFFERENCE)
        // 两座山峰
        val mountain1 = Path()
        mountain1.moveTo(5.4f, 17.2f)
        mountain1.lineTo(9.7f, 11.3f)
        mountain1.lineTo(13.3f, 17.2f)
        mountain1.close()
        path.op(mountain1, Path.Op.UNION)
        val mountain2 = Path()
        mountain2.moveTo(11.6f, 17.2f)
        mountain2.lineTo(14.9f, 12.8f)
        mountain2.lineTo(18.6f, 17.2f)
        mountain2.close()
        path.op(mountain2, Path.Op.UNION)
        // 右上太阳
        val sun = Path()
        sun.addCircle(16.4f, 9.2f, 1.35f, Path.Direction.CW)
        path.op(sun, Path.Op.UNION)
        galleryPath = path
        return path
    }

    /**
     * 百度网盘：三个环套在一起，右下那个留一道开口（原图标的主体）。
     *
     * 24×24 网格：三个等宽圆环（上、左下、右下）互相咬合；先用 Paint.getFillPath
     * 把描边转成实心轮廓，再从右下挖一道楔形缺口，对应原图标那个开口。
     */
    private fun baiduNetdisk(): Path {
        baiduNetdiskPath?.let { return it }
        val rings = Path()
        rings.addCircle(12.3f, 9.2f, 3.7f, Path.Direction.CW)
        rings.addCircle(7.7f, 14.4f, 3.1f, Path.Direction.CW)
        rings.addCircle(16.5f, 14.6f, 2.9f, Path.Direction.CW)
        val stroke = Paint()
        stroke.style = Paint.Style.STROKE
        stroke.strokeWidth = 2f
        stroke.strokeCap = Paint.Cap.ROUND
        stroke.strokeJoin = Paint.Join.ROUND
        val path = Path()
        stroke.getFillPath(rings, path)
        val gap = Path()
        gap.moveTo(15.2f, 19f)
        gap.lineTo(19.8f, 19f)
        gap.lineTo(18f, 14.6f)
        gap.close()
        path.op(gap, Path.Op.DIFFERENCE)
        baiduNetdiskPath = path
        return path
    }

    /**
     * 淘宝：「淘」字，按 [NotificationIconOverrideGlyphData.TAOBAO_CONTOURS] 逐环连线。
     * 原图标是橙底白「淘」+ 左上黄点，通知里解析不出来，因此直接描字形。
     */
    private fun taobao(): Path {
        taobaoPath?.let { return it }
        val path = Path()
        for (contour in NotificationIconOverrideGlyphData.TAOBAO_CONTOURS) {
            path.moveTo(contour[0], contour[1])
            var i = 2
            while (i + 1 < contour.size) {
                path.lineTo(contour[i], contour[i + 1])
                i += 2
            }
            path.close()
        }
        taobaoPath = path
        return path
    }

    /**
     * 时钟：表圈 + 12 个刻钟 + 时针 / 分针 + 中心点。
     *
     * 参照原图标（Clock.apk 的 ic_launcher_clock.png）：60 个分钟刻度在 24px 下会糊成一片，
     * 本实现保留 12 个刻钟，其中 3 / 6 / 9 / 12 四个正点刻度更长更粗；指针角度也照原图，
     * 时针指向左上（9 点略偏上），分针指向上偏右（约 1:50）。
     */
    private fun clock(): Path {
        clockPath?.let { return it }
        val ring = Path()
        ring.addCircle(12f, 12f, 9.4f, Path.Direction.CW)
        val inner = Path()
        // 表圈：外 9.4 / 内 8.1（粗 1.3）——原版 0.9 在 20px 下太细。
        inner.addCircle(12f, 12f, 8.1f, Path.Direction.CW)
        ring.op(inner, Path.Op.DIFFERENCE)
        for (i in 0 until 12) {
            val major = i % 3 == 0
            ring.op(
                tick(i * 30f, if (major) 7.85f else 7.75f, if (major) 6.3f else 6.8f, if (major) 1.15f else 0.85f),
                Path.Op.UNION,
            )
        }
        ring.op(hand(-4.9f, -1.1f, 1.7f), Path.Op.UNION)
        ring.op(hand(3.6f, -4.0f, 1.4f), Path.Op.UNION)
        val center = Path()
        center.addCircle(12f, 12f, 1.2f, Path.Direction.CW)
        ring.op(center, Path.Op.UNION)
        clockPath = ring
        return ring
    }

    /** 表盘上的一个刻钟：从半径 [r0] 到 [r1] 的粗线（圆头）。角度 0 = 12 点方向，顺时针。 */
    private fun tick(angleDeg: Float, r0: Float, r1: Float, width: Float): Path {
        val a = Math.toRadians(angleDeg.toDouble())
        val sin = kotlin.math.sin(a).toFloat()
        val cos = kotlin.math.cos(a).toFloat()
        val x0 = 12f + sin * r0
        val y0 = 12f - cos * r0
        val x1 = 12f + sin * r1
        val y1 = 12f - cos * r1
        val len = kotlin.math.hypot(x1 - x0, y1 - y0).takeIf { it > 0f } ?: 1f
        val nx = -(y1 - y0) / len * width / 2f
        val ny = (x1 - x0) / len * width / 2f
        val path = Path()
        path.moveTo(x0 - nx, y0 - ny)
        path.lineTo(x1 - nx, y1 - ny)
        path.lineTo(x1 + nx, y1 + ny)
        path.lineTo(x0 + nx, y0 + ny)
        path.close()
        path.addCircle(x0, y0, width / 2f, Path.Direction.CW)
        path.addCircle(x1, y1, width / 2f, Path.Direction.CW)
        return path
    }

    /** 从表心出发的指针：[dx]/[dy] 是尖端相对表心的偏移（24 网格），圆头。 */
    private fun hand(dx: Float, dy: Float, width: Float): Path {
        val len = kotlin.math.hypot(dx, dy).takeIf { it > 0f } ?: 1f
        val nx = -dy / len * width / 2f
        val ny = dx / len * width / 2f
        val path = Path()
        path.moveTo(12f - nx, 12f - ny)
        path.lineTo(12f + dx - nx, 12f + dy - ny)
        path.lineTo(12f + dx + nx, 12f + dy + ny)
        path.lineTo(12f + nx, 12f + ny)
        path.close()
        path.addCircle(12f + dx, 12f + dy, width / 2f, Path.Direction.CW)
        return path
    }

    /**
     * 把一条二次曲线描成等厚、圆头端点的填充带。
     *
     * Android 的 Path 只能填充、不能描边，因此沿曲线采样后按法线向两侧各偏 [half]，
     * 拼成闭合多边形，两端补圆。采样数取 24：24 网格下弦高误差远小于 0.1 单位，视觉上不可分辨。
     */
    private fun archBand(
        p0x: Float,
        p0y: Float,
        cx: Float,
        cy: Float,
        p2x: Float,
        p2y: Float,
        half: Float,
    ): Path {
        val steps = 24
        val xs = FloatArray(steps + 1)
        val ys = FloatArray(steps + 1)
        for (i in 0..steps) {
            val t = i.toFloat() / steps
            val m = 1f - t
            xs[i] = m * m * p0x + 2f * m * t * cx + t * t * p2x
            ys[i] = m * m * p0y + 2f * m * t * cy + t * t * p2y
        }
        fun offset(i: Int, sign: Float): FloatArray {
            val i0 = (i - 1).coerceAtLeast(0)
            val i1 = (i + 1).coerceAtMost(steps)
            val dx = xs[i1] - xs[i0]
            val dy = ys[i1] - ys[i0]
            val len = kotlin.math.hypot(dx, dy).takeIf { it > 0f } ?: 1f
            return floatArrayOf(xs[i] - dy / len * half * sign, ys[i] + dx / len * half * sign)
        }
        val path = Path()
        for (i in 0..steps) {
            val o = offset(i, 1f)
            if (i == 0) path.moveTo(o[0], o[1]) else path.lineTo(o[0], o[1])
        }
        for (i in steps downTo 0) {
            val o = offset(i, -1f)
            path.lineTo(o[0], o[1])
        }
        path.close()
        path.addCircle(xs[0], ys[0], half, Path.Direction.CW)
        path.addCircle(xs[steps], ys[steps], half, Path.Direction.CW)
        return path
    }

    /**
     * 一加社区：OnePlus 的「1+」标记。
     *
     * 原生图标是红底 + 白色 1，抠图只剩一个数字，和系统里的"数字角标"分不开；
     * 画成"带旗的 1 + 右上角上标加号"，既保留原图标里的 1，又带上品牌识别。
     */
    private fun oneplusCommunity(): Path {
        oneplusCommunityPath?.let { return it }
        val path = Path()
        path.moveTo(5.8f, 9.2f)
        path.lineTo(8.6f, 6.4f)
        path.lineTo(11.2f, 6.4f)
        path.lineTo(11.2f, 20.0f)
        path.lineTo(8.2f, 20.0f)
        path.lineTo(8.2f, 10.2f)
        path.close()
        val plus = Path()
        plus.addRect(RectF(16.55f, 6.3f, 18.3f, 10.9f), Path.Direction.CW)
        plus.addRect(RectF(15.7f, 7.75f, 19.15f, 9.45f), Path.Direction.CW)
        path.op(plus, Path.Op.UNION)
        oneplusCommunityPath = path
        return path
    }
}

/**
 * 隐藏图标：状态栏收起时隐藏选中的图标，通知中心、控制中心、锁屏时恢复。
 *
 * 本类是入口，持有各协作类共用的状态（选中名单、「视图 → 选项 key」登记表、显现程度），
 * 并驱动周期性的 apply 循环；钩子与视图操作按职责分给协作类：
 * - [StatusPanelExpansionHook]：下拉比例与面板状态，回答「面板是否已下拉」；
 * - [StatusIconWindowRegistry]：窗口扫描与登记，把各窗口里的图标视图归属到选项；
 * - [StatusIconLayoutShift]：补位，改写相邻图标的 translationX 以合上被隐藏图标留下的空档；
 * - [StatusIconNetworkHook]：网络制式与上下行箭头的钩子。
 *
 * 图标分两类：
 * 1. slot 图标：StatusBarIconView 的 slot（蓝牙、闹钟、耳机、静音…），按名单登记；
 * 2. 独立视图：实时网速是 id/network_speed，单独按 id 登记。
 *
 * 登记后的视图由绘制层 [StatusIconVisibility] 在收起时不绘制。时钟、电池这类不在
 * StatusIconContainer 中的独立视图另按真实可见性隐藏，见 [StatusIconWindowRegistry]。
 *
 * 显现程度（reveal）在 0（完全隐藏）到 1（完全显示）之间随面板状态连续变化：
 * 下拉时按比例淡入，收起时按比例淡出，锁屏时恒为 1；状态翻转时不会整块突变。
 *
 * 仅隐藏模块侧主动修改过的视图；恢复时亦按宿主自身的 visibleState 判断，
 * 避免强制显示系统本不应显示的图标（例如未插耳机）。
 */
internal class StatusIconHider(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
) {
    @Volatile
    private var hidden: Set<String> = emptySet()

    /** 主线程 Handler：apply 循环、标脏与延迟校正全部经由它投递。 */
    internal val handler = Handler(Looper.getMainLooper())

    /**
     * 绘制层用的预计算表：视图 → 选项 key。
     *
     * [StatusIconVisibility] 在 drawChild / 镜像帧 dispatchDraw 中仅查询该表，
     * 不在绘制路径上执行反射；该表由周期扫描与 setVisibleState 回调填充。
     */
    private val drawKeys = Collections.synchronizedMap(WeakHashMap<View, String>())

    /** 所有出现过图标的窗口根（主状态栏 / 通知中心 / 控制中心 / 锁屏），逐个按窗口类型处理。 */
    internal val roots = Collections.synchronizedMap(WeakHashMap<View, Boolean>())

    /** 0 = 完全隐藏（收起），1 = 完全显示（下拉 / 锁屏）。 */
    @Volatile
    private var reveal = 0f

    /** 锁屏判断结果缓存；每次 refreshReveal 刷新，绘制路径不查 KeyguardManager。 */
    @Volatile
    private var keyguardLocked = false

    private var revealAnimator: android.animation.ValueAnimator? = null

    @Volatile
    private var presentationListener: (() -> Unit)? = null

    @Volatile
    private var lastConfigReload = 0L

    /** 上一次 HIDE_ICON_APPLY 日志的状态；避免每 200ms 刷一行。 */
    private var lastApplyHiddenCount = -1
    private var lastApplyCollapsed = false
    private var lastApplyKeys: Set<String> = emptySet()

    /** 非主状态栏窗口的扫描节流计数（每 10 拍扫描一次）。 */
    private var applySerial = 0

    /** 设置 / 窗口变化时强制下一拍扫描全部窗口。 */
    @Volatile
    private var forceSweep = true

    private val installed = AtomicBoolean()

    /** 本轮诊断会话是否已输出过 HIDE_ICON_STATE 快照（首次 apply 且诊断已开时补一次）。 */
    private val stateLogged = AtomicBoolean(false)

    /** 解锁广播接收器是否已注册；注册尝试受 [unlockReceiverAttempted] 保护，保持幂等。 */
    @Volatile
    private var unlockReceiverRegistered = false
    private val unlockReceiverAttempted = AtomicBoolean()

    /** 最近一次解锁重置的 uptimeMillis；-1 表示尚未重置，用于同一次解锁的广播/采样去重。 */
    private var lastUnlockResetUptime = -1L

    /**
     * 解锁事件直达补位重置，不依赖 200ms 采样恰好采到锁屏态；
     * ACTION_USER_UNLOCKED 与 ACTION_USER_PRESENT 可能同时到达，由去重窗口合并。
     */
    private val unlockReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                when (intent?.action) {
                    Intent.ACTION_USER_PRESENT, Intent.ACTION_USER_UNLOCKED ->
                        handler.post {
                            keyguardLocked = false
                            triggerUnlockReset()
                        }
                }
            }
        }

    // 协作类在构造期建立：configuration.observe 会在 install() 内同步回调，届时它们必须已就绪。
    private val panel = StatusPanelExpansionHook(module, this)
    private val shift = StatusIconLayoutShift(module, this)
    private val registry = StatusIconWindowRegistry(module, this, shift)
    private val network = StatusIconNetworkHook(module, this)
    private val diagnostics = StatusIconTreeDiagnostics(handler, this)

    fun install(classLoader: ClassLoader) {
        if (!installed.compareAndSet(false, true)) return
        ensureUnlockReceiver()
        // 诊断模式重新开启：重置一次性视图树 dump 与状态快照标记，立刻扫一遍窗口
        // （HIDE_ICON_STATE 由 applyTo 在首次拿到已登记 slot 时补输出，保证每轮会话恰好一条）。
        VerboseLog.addListener { enabled ->
            if (enabled) {
                diagnostics.rearm()
                stateLogged.set(false)
                forceSweep = true
                handler.post {
                    runCatching { apply() }
                    scheduleTick()
                }
            }
        }
        // 一次性诊断行的兜底补发（每进程一次）：诊断开启 45 秒后若仍开启，重新允许
        // HIDE_ICON_STATE / APPLY 输出一次并重臂视图树 dump（TREE/AREA）。
        // 正常路径下首批日志已由镜像重试送达，这里只多一轮快照，不刷屏；用于覆盖极端丢批。
        handler.postDelayed(
            object : Runnable {
                override fun run() {
                    if (!VerboseLog.enabled) return
                    runCatching {
                        diagnostics.rearm()
                        stateLogged.set(false)
                        lastApplyHiddenCount = -1
                        lastApplyCollapsed = false
                        lastApplyKeys = emptySet()
                        forceSweep = true
                        apply()
                        scheduleTick()
                    }
                }
            },
            DIAG_REPLAY_DELAY_MS,
        )
        configuration.observe { snapshot ->
            val next = snapshot.hiddenStatusIconsEffective.toSet()
            val changed = next != hidden
            hidden = next
            // 勾选/取消/总开关变化立即生效：使绘制层将旧 display list 标脏，下一次绘制按新名单执行。
            if (changed || !snapshot.enabled) requestPresentationInvalidate()
            if (!snapshot.enabled) {
                // 总开关关闭：在主线程清掉遗留的空档补位。
                handler.post { runCatching { shift.applyShifts() } }
            }
            forceSweep = true
            postApply()
        }
        runCatching { panel.hookShade(classLoader) }
            .onFailure { ModuleLog.warn("HIDE_ICON_SHADE_FAILED", it) }
        runCatching { panel.hookPanelExpansion(classLoader) }
            .onFailure { ModuleLog.warn("HIDE_ICON_EXPANSION_FAILED", it) }
        runCatching { panel.hookShadeTouch(classLoader) }
            .onFailure { ModuleLog.warn("HIDE_ICON_TOUCH_FAILED", it) }
        // ColorOS 真正的下拉进度入口（通知中心 / 控制中心 / 锁屏过渡）。
        runCatching { panel.hookOplusFraction(classLoader) }
            .onFailure { ModuleLog.warn("HIDE_ICON_OPLUS_FRACTION_FAILED", it) }
        // 网络制式文字（Compose）：单独勾「网络制式」时置空（组合期兜底）。
        runCatching { network.hookNetworkType(classLoader) }
            .onFailure { ModuleLog.warn("HIDE_ICON_TYPE_FAILED", it) }
        // 网络指示（上/下活动箭头）：加载期换透明图（独立信号栏兜底）。
        runCatching { network.hookActivityDrawables() }
            .onFailure { ModuleLog.warn("HIDE_ICON_ACTIVITY_FAILED", it) }
        // 合并（堆叠）布局：制式文字/箭头由 Compose 绘制，需要 Compose 层可控 alpha / 状态。
        runCatching { network.hookComposeNetworkText(classLoader) }
            .onFailure { ModuleLog.warn("HIDE_ICON_COMPOSE_TYPE_FAILED", it) }
        runCatching { network.hookStackedActivity(classLoader) }
            .onFailure { ModuleLog.warn("HIDE_ICON_STACKED_ACTIVITY_FAILED", it) }
        runCatching { registry.hookIconView(classLoader) }
            .onFailure { ModuleLog.warn("HIDE_ICON_VIEW_FAILED", it) }
        // 绑定图标包装（Compose 信号格 / 非 Compose 的 WiFi 单图标）：按它自己的
        // setVisibleState 登记，不依赖扫描恰好走到哪个窗口。
        runCatching { registry.hookBindableIconViews(classLoader) }
            .onFailure { ModuleLog.warn("HIDE_ICON_WRAPPER_FAILED", it) }
        postApply(700L)
        postApply(2500L)
        postApply(6000L)
    }

    /** 在主线程延迟执行一次 apply，并续接周期循环。 */
    internal fun postApply(delay: Long = 0L) {
        handler.postDelayed(
            {
                runCatching { apply() }
                scheduleTick()
            },
            delay,
        )
    }

    /** 补位钩子是否已挂上；绘制层据此决定是否改走容器 translationX 补位。 */
    internal fun layoutShiftActive(): Boolean = shift.layoutShiftActive()

    /** 某个选项是否被选中隐藏；「状态栏」「信号」的整组规则见 [StatusIconSelection]。 */
    private fun selected(key: String): Boolean = StatusIconSelection.isSelected(hidden, key)

    /** 绘制层查询：这个视图属于哪个选项；没有登记返回 null（正常绘制）。 */
    internal fun drawKeyOf(view: View): String? = drawKeys[view]

    /** 已登记视图的快照；复制期间持有登记表的监视器，避免与登记并发修改。 */
    internal fun registeredDrawViews(): List<View> =
        synchronized(drawKeys) { ArrayList(drawKeys.keys) }

    /** 登记「视图 → 选项 key」；新登记的视图要触发一次重录，否则首次绘制时补位可能没算到它。 */
    internal fun registerDrawKey(view: View, key: String) {
        val previous = drawKeys[view]
        drawKeys[view] = key
        if (previous != key) requestPresentationInvalidate()
    }

    /** 当前有没有任何图标需要绘制层隐藏（名单非空且还没完全显现）。 */
    internal fun isHidingAnything(): Boolean = hidden.isNotEmpty() && reveal < 0.999f

    internal fun setPresentationListener(listener: () -> Unit) {
        presentationListener = listener
    }

    /** 绘制层读取：选中项按 reveal 淡入淡出，其它项始终 1。 */
    internal fun drawReveal(key: String): Float = if (selected(key)) reveal else 1f

    internal fun revealProgress(): Float = reveal

    internal fun selectedForHide(key: String): Boolean = selected(key)

    /** 显现动画是否正在进行：进行中时每帧已标脏镜像帧，补位不必再单独标脏。 */
    internal fun revealAnimating(): Boolean = revealAnimator?.isRunning == true

    /**
     * 重新计算目标显现程度。
     *
     * 顺序至关重要：面板交互对象最可信，下拉比例仅作连续动画补充。
     * 日志显示 Oplus 的比例回调可能停在 0（重启后、通知中心下拉时不回调）；
     * 收到过比例即只信比例，会使图标永久隐藏、下拉也不恢复。
     */
    internal fun refreshReveal() {
        ensureUnlockReceiver()
        val wasKeyguardLocked = keyguardLocked
        keyguardLocked = isKeyguardLocked()
        if (StatusIconPanelPolicy.isUnlockTransition(wasKeyguardLocked, keyguardLocked)) {
            triggerUnlockReset()
        }
        val target =
            StatusIconPanelPolicy.revealTarget(
                keyguardLocked = keyguardLocked,
                shadeOpen = panel.shadeOpen,
                hasFraction = panel.hasFraction,
                fraction = panel.shadeFraction,
            )
        setReveal(target, animate = true)
    }

    /** 是否该隐藏某个选项：必须「选中 + 收起 + 非锁屏」。 */
    internal fun shouldHide(key: String): Boolean =
        selected(key) && !panel.shadeOpen && !isKeyguardLocked()

    /** 把显现程度过渡到 [target]；[animate] 为 false 时直接写入。 */
    internal fun setReveal(target: Float, animate: Boolean) {
        val bounded = StatusIconPanelPolicy.revealChange(target, reveal) ?: return
        revealAnimator?.cancel()
        if (!animate) {
            reveal = bounded
            if (shift.layoutShiftActive()) runCatching { shift.applyShifts() }
            notifyPresentation()
            return
        }
        val animator =
            android.animation.ValueAnimator.ofFloat(reveal, bounded).apply {
                duration = if (bounded < reveal) 180L else 120L
                addUpdateListener { animation ->
                    reveal = animation.animatedValue as Float
                    if (shift.layoutShiftActive()) runCatching { shift.applyShifts() }
                    notifyPresentation()
                }
            }
        revealAnimator = animator
        animator.start()
    }

    /**
     * 下拉比例直接写入显现程度，不经动画：逐帧回调自带连续性。
     *
     * 比例未变则不标脏：展开后每帧重复 1.0 属常态，逐帧标脏会无谓地重录。
     */
    internal fun revealFollowsFraction() {
        revealAnimator?.cancel()
        val target = StatusIconPanelPolicy.revealChange(panel.shadeFraction, reveal)
        if (target != null) {
            reveal = target
            notifyPresentation()
        }
    }

    private fun notifyPresentation() {
        val listener = presentationListener ?: return
        if (Looper.myLooper() == Looper.getMainLooper()) {
            runCatching { listener() }
        } else {
            handler.post { runCatching { listener() } }
        }
    }

    /**
     * 立即让绘制层重录受影响的父容器（主线程）。
     *
     * 除已套用 alpha 的容器外，还须将所有已登记图标的父容器一并标脏：
     * 时钟/电池这类在设置变化后首次登记的图标，其父容器尚未进入绘制层名单；
     * 仅通知已套 alpha 的容器会导致其不实时生效（需等下一次自然重绘）。
     */
    internal fun requestPresentationInvalidate() {
        val listener = presentationListener
        val views = ArrayList(drawKeys.keys)
        handler.post {
            for (view in views) {
                runCatching {
                    view.invalidate()
                    (view.parent as? android.view.ViewGroup)?.invalidate()
                }
            }
            runCatching { listener?.invoke() }
        }
    }

    /** 注册解锁广播；幂等，失败只记日志，采样兜底路径仍生效。 */
    private fun ensureUnlockReceiver() {
        if (unlockReceiverRegistered) return
        val context = runCatching { OemReflection.currentApplicationContext() }.getOrNull() ?: return
        if (!unlockReceiverAttempted.compareAndSet(false, true)) return
        runCatching {
            context.registerReceiver(
                unlockReceiver,
                IntentFilter().apply {
                    addAction(Intent.ACTION_USER_PRESENT)
                    addAction(Intent.ACTION_USER_UNLOCKED)
                },
                Context.RECEIVER_NOT_EXPORTED,
            )
            unlockReceiverRegistered = true
        }.onFailure { ModuleLog.warn("HIDE_ICON_UNLOCK_RECEIVER_FAILED", it) }
    }

    /** 解锁重置统一入口：同一次解锁的广播与采样转换只重置一次。 */
    private fun triggerUnlockReset() {
        val now = SystemClock.uptimeMillis()
        if (!StatusIconPanelPolicy.shouldResetAfterUnlock(lastUnlockResetUptime, now)) return
        lastUnlockResetUptime = now
        shift.resetAfterUnlock()
    }

    /** 锁屏上状态栏图标要照常显示，不参与隐藏。 */
    internal fun isKeyguardLocked(): Boolean =
        runCatching {
            OemReflection.currentApplicationContext()
                ?.getSystemService(android.app.KeyguardManager::class.java)
                ?.isKeyguardLocked == true
        }.getOrDefault(false)

    private fun apply() {
        // 每个窗口均需处理，但仅主状态栏参与「收起/展开」判定。
        // 所有窗口共用 shadeOpen / reveal 会使状态互相覆盖：面板窗口将 shadeOpen 置 true、
        // 主状态栏又置回 false，200ms 一轮反复翻转，所有被隐藏图标随之闪烁。
        val all = synchronized(roots) { ArrayList(roots.keys) }
        val mainRoot = all.firstOrNull { it.rootView.javaClass.name.contains("StatusBarWindowView") }
        applySerial++
        // 主状态栏每拍扫描；面板/控制中心/锁屏等二十余个窗口每 2 秒扫描一次即可。
        // 每 200ms 对全部窗口整树扫描会达到每秒 60 次以上，下拉动画期间明显掉帧。
        val sweepOthers = forceSweep || applySerial % 10 == 0
        if (sweepOthers) forceSweep = false
        if (mainRoot != null) runCatching { applyTo(mainRoot, true) }
        if (!sweepOthers) return
        for (root in all) {
            if (root === mainRoot) continue
            // 不存在于屏幕的窗口不扫描：通知中心收起时其视图树有近两千个视图，
            // 每 2 秒整树扫描会卡在滚动动画的某一帧，表现为每两秒卡顿一次。
            val view = root.rootView
            if (!view.isShown) continue
            if (!ShadePanelState.isExpanded && view.javaClass.name.contains("NotificationShade")) {
                continue
            }
            runCatching { applyTo(root, false) }
        }
    }

    private fun applyTo(root: View, mainBar: Boolean) {
        // 兜底：设置变化依赖 App 广播；广播丢失或进程未收到时，此处按固定间隔重读一次，
        // 避免「关闭开关后图标不恢复」需重启才生效。
        val nowMs = android.os.SystemClock.uptimeMillis()
        if (nowMs - lastConfigReload > CONFIG_RELOAD_FALLBACK_MS) {
            lastConfigReload = nowMs
            runCatching { configuration.forceReload() }
        }
        // 补位必须每拍执行：宿主在 onLayout 之外重算槽位、属性动画结束时均会将
        // translationX 覆盖回槽位；仅在 hook 成功时执行会使失败设备始终无法补位。
        if (mainBar) shift.applyShifts()
        // 仅对主状态栏根调度视图树诊断：首个 applyTo 若落在其它窗口（锁屏/面板）会抓到没有图标的树。
        if (mainBar) diagnostics.scheduleTreeDump(root.rootView)
        // 仅主状态栏更新全局展开状态；通知中心/控制中心/锁屏头部一律按「展开」处理，
        // 既不参与隐藏，也不会反向修改主状态栏的 reveal。
        if (mainBar) {
            panel.shadeOpen = panel.isShadeOpen()
            // 周期采样是收起判定的兜底：须由面板交互对象确认完全收起后才允许滚动通知恢复。
            // 此处采用面板状态而非 shadeOpen；后者将锁屏也计入「展开」，
            // 锁屏解锁后若无 apply，会使滚动通知永久停留在暂停状态。
            ShadePanelState.onExpanded(panel.isPanelExpanded())
            refreshReveal()
            // 合并布局的制式文字 alpha 与上下行箭头可见性：写入 Compose snapshot state。
            network.applyComposeState()
        }
        val collapsed = mainBar && !panel.shadeOpen
        // 独立视图：实时网速。
        registry.registerNetSpeed(root)
        // 可见性类隐藏仅由主状态栏窗口执行。
        // 每个窗口都执行会互相抵消：面板窗口的 applyTo(collapsed=false) 还原同一批视图，
        // 主状态栏再隐藏，200ms 一轮反复翻转，电池/时钟宽度始终无法收回。
        if (mainBar) {
            // 整条状态栏：alpha 0（保留触摸，手势还能下拉）+ 把能单独控制的部件全部隐藏。
            registry.hideByAlpha(root, "status_bar", StatusIconOption.StatusBar.key, collapsed)
            registry.hideById(root, "notification_icon_area", StatusIconOption.StatusBar.key, collapsed)
            // 独立视图：时钟 / 电池（也可能走 slot，这里是 id 兜底）。
            // 采用真实可见性隐藏，宿主重排后自然收回空档（与系统自带的「时钟/电池不显示」一致）。
            registry.hideClockVisibility(root, collapsed)
            registry.hideByIdVisibility(root, "battery", StatusIconOption.Battery.key, collapsed)
        }
        // 直接扫描整个窗口：主状态栏、下拉镜像及重建的实例均不会遗漏。
        // 只处理 setVisibleState 见过的实例会漏掉重建后的信号格（mobile/stacked_mobile），
        // 表现为「信号无法隐藏/仅剩一个小点、空间也无法压缩」。
        registry.sweepWindow(root)
        registry.applyComposeAlpha()
        if (mainBar) registry.applyTypeText(root, collapsed)
        // 每 200ms 每个窗口输出一行会使日志达到 60+ 行/秒，诊断模式开启时本身就会掉帧；
        // 因此仅在状态变化时输出。
        if (mainBar && registry.hasReportedSlots() &&
            (hidden.size != lastApplyHiddenCount || collapsed != lastApplyCollapsed ||
                hidden != lastApplyKeys)
        ) {
            lastApplyHiddenCount = hidden.size
            lastApplyCollapsed = collapsed
            lastApplyKeys = hidden
            val keys = hidden.sorted().joinToString(",").ifEmpty { "-" }
            val rev = runCatching { configuration.snapshot.revision }.getOrDefault(0)
            val revealValue = (reveal * 100).toInt() / 100f
            ModuleLog.debug(ModuleLog.TAG) {
                "HIDE_ICON_APPLY_n" + hidden.size + "_c" + collapsed + "_k" + keys +
                    "_rev" + rev + "_rv" + revealValue
            }
        }
        // 进程启动时诊断模式已开（没有关→开切换，监听者不会触发）也要有一份状态快照：
        // 首次 apply 且已见到带 slot 的图标时输出一次 HIDE_ICON_STATE。
        if (mainBar && VerboseLog.enabled && registry.hasReportedSlots() &&
            stateLogged.compareAndSet(false, true)
        ) {
            runCatching { logStateSnapshot() }
        }
    }

    /**
     * 诊断状态快照：诊断模式开启时输出一次，列出隐藏名单、已登记绘制键数量、
     * 补位钩子与显现程度，避免「开启前的一次性日志已去重」导致现场空白。
     */
    private fun logStateSnapshot() {
        val keys = hidden.sorted().joinToString(",").ifEmpty { "-" }
        val shiftHooked = runCatching { shift.layoutShiftActive() }.getOrDefault(false)
        ModuleLog.debug(ModuleLog.TAG) {
            "HIDE_ICON_STATE_hidden_n" + hidden.size + "_k" + keys +
                "_drawKeys" + drawKeys.size +
                "_shift" + (if (shiftHooked) 1 else 0) +
                "_reveal" + ((reveal * 100).toInt() / 100f) +
                "_collapsed" + !panel.shadeOpen
        }
    }

    /**
     * 收起状态下每 [TICK_INTERVAL_MS] 重新套用一次（200ms）。
     *
     * 实时网速以及宿主会自行重设可见性的图标，仅在「面板展开/设置变化」时处理会遗漏
     * 后续宿主更新；该循环仅在确有图标需隐藏时运行，名单为空即自动停止。
     */
    private fun scheduleTick() {
        handler.removeCallbacks(tick)
        // 名单为空但仍有补位位移时多运行几轮，将 translationX 还原。
        if (hidden.isEmpty() && !shift.hasActiveShift()) return
        handler.postDelayed(tick, TICK_INTERVAL_MS)
    }

    private val tick =
        object : Runnable {
            override fun run() {
                if (hidden.isEmpty() && !shift.hasActiveShift()) return
                // 先刷新「是否已下拉」再应用；手指刚开始移动亦立即显示。
                panel.shadeOpen = panel.isShadeOpen()
                runCatching { apply() }
                if (hidden.isEmpty() && !shift.hasActiveShift()) return
                handler.postDelayed(this, TICK_INTERVAL_MS)
            }
        }

    private companion object {
        const val TICK_INTERVAL_MS = 200L

        /** 设置兜底重读间隔：正常情况下靠广播推送，丢广播才需要这么久补一次。 */
        const val CONFIG_RELOAD_FALLBACK_MS = 15_000L

        /** 一次性诊断行（STATE/APPLY/TREE/AREA）的兜底补发延迟：每进程一次，覆盖极端丢批。 */
        const val DIAG_REPLAY_DELAY_MS = 45_000L
    }
}

/**
 * 隐藏图标的下拉比例与面板状态：回答「通知中心 / 控制中心是否已下拉」。
 *
 * 四条通道共同接入：
 * 1. 面板交互对象（PanelExpansionInteractor）：手指拖动或面板未完全收起即为已下拉；
 * 2. Oplus 的下拉比例：通知中心、控制中心、锁屏过渡三处发布，取最大值；
 * 3. AOSP 的面板比例（ShadeExpansionStateManager）；
 * 4. 触摸兜底：手指在面板窗口向下移动即记为已下拉，抬手后按真实面板状态校正。
 *
 * 判定按可信度排序（见 [StatusIconPanelPolicy]），安全方向固定为「宁可显示，不可永久隐藏」：
 * 面板交互对象优先；收到过 Oplus 比例后只看比例，第 3、4 条仅在尚未收到 Oplus 比例时参与。
 * ColorOS 17 的手势下拉不一定走 AOSP 的比例回调（日志显示手势下拉时该比例始终为 0），
 * 因此不能只依赖第 3 条。
 */
internal class StatusPanelExpansionHook(
    private val module: XposedModule,
    private val owner: StatusIconHider,
) {
    /** 面板是否已经在下拉 / 展开；入口侧的显现程度与隐藏判定读取该值。 */
    @Volatile
    var shadeOpen = false
        internal set

    /** ColorOS 的通知中心与控制中心各自发布下拉比例，取两者的最大值。 */
    @Volatile
    var shadeFraction = 0f
        private set

    @Volatile
    private var notificationFraction = 0f

    @Volatile
    private var controlsFraction = 0f

    /** 是否已收到 Oplus 的下拉比例；未收到时不以比例作为显现依据。 */
    @Volatile
    var hasFraction = false
        private set

    @Volatile
    private var expansionInteractor: Any? = null

    private var isTrackingMethod: java.lang.reflect.Method? = null
    private var isFullyCollapsedMethod: java.lang.reflect.Method? = null

    private val fractionHooked = AtomicBoolean()
    private val fractionFirst = Collections.synchronizedSet(HashSet<Int>())

    /** 本次触摸的起点（rawY）；-1 表示没有正在跟踪的下拉。 */
    @Volatile
    private var touchDownY = -1f

    /** 记录 AOSP 的面板展开比例：超过阈值视为「已下拉」，全部恢复显示。 */
    internal fun hookShade(classLoader: ClassLoader) {
        val type =
            runCatching { classLoader.loadClass("com.android.systemui.shade.ShadeExpansionStateManager") }
                .getOrNull() ?: return
        val method = type.declaredMethods.firstOrNull { it.name == "onPanelExpansionChanged" } ?: return
        method.apply { isAccessible = true }
        module
            .hook(method)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId("free.hide_icons.shade")
            .intercept { hookCall ->
                val proceeded = hookCall.proceed()
                val fraction = hookCall.args?.getOrNull(0) as? Float
                if (fraction != null && !hasFraction) {
                    shadeFraction = fraction
                    shadeOpen = fraction > StatusIconPanelPolicy.SHADE_THRESHOLD
                    ShadePanelState.onExpanded(shadeOpen)
                    owner.postApply()
                }
                proceeded
            }
    }

    /**
     * 捕获 PanelExpansionInteractorImpl 实例，用 isTracking / isFullyCollapsed 判断下拉。
     *
     * 不 hook 构造器作为唯一来源：通过其自身 getter 获取实例更稳定（实现类由 Dagger 创建，
     * getter 在 UI 每次刷新时均被调用）。
     */
    internal fun hookPanelExpansion(classLoader: ClassLoader) {
        val type =
            runCatching {
                classLoader.loadClass(
                    "com.android.systemui.shade.domain.interactor.PanelExpansionInteractorImpl",
                )
            }.getOrNull() ?: return
        isTrackingMethod = runCatching { type.getMethod("isTracking") }.getOrNull()
        isFullyCollapsedMethod = runCatching { type.getMethod("isFullyCollapsed") }.getOrNull()
        // 所有无参 getter 都挂上：只要 UI 查过一次状态就能拿到实例。
        type.declaredMethods
            .filter { it.parameterCount == 0 && it.returnType != Void.TYPE }
            .forEach { method ->
                method.apply { isAccessible = true }
                runCatching {
                    module
                        .hook(method)
                        .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                        .setId("free.hide_icons.expansion")
                        .intercept { hookCall ->
                            expansionInteractor = hookCall.thisObject
                            hookCall.proceed()
                        }
                }.onFailure { ModuleLog.warn("HIDE_ICON_EXPANSION_HOOK_FAILED", it) }
            }
        // 构造器也挂一次（不同 ROM 上 getThisObject 语义不同，失败就靠 getter 兜底）。
        type.declaredConstructors.firstOrNull()?.let { constructor ->
            runCatching {
                constructor.apply { isAccessible = true }
                module
                    .hook(constructor)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .setId("free.hide_icons.expansion_ctor")
                    .intercept { hookCall ->
                        val proceeded = hookCall.proceed()
                        (hookCall.thisObject ?: hookCall.args?.getOrNull(0))?.let {
                            if (it.javaClass == type) expansionInteractor = it
                        }
                        proceeded
                    }
            }.onFailure { ModuleLog.warn("HIDE_ICON_EXPANSION_CTOR_FAILED", it) }
        }
    }

    /**
     * ColorOS 17 的下拉进度（参考 ColorOS-Enhance 的 ShadeProgress / installSeamless 思路，
     * 许可声明见 THIRD_PARTY_NOTICES.md）。
     *
     * - 通知中心：OplusPanelAnimationExImpl.PanelExpandedFraction 构造时注册
     *   PanelAnimationEx.ExpandedFractionChangeListener，回调里取 0..1；
     * - 控制中心：OplusSeparateNotificationAndQSExImpl.updateQSExpandFraction(F,F,Z) 的参数 0
     *   （ColorOS 17 为 3 参；ColorOS 15/16 为 4 参 F,F,F,Z，按方法名 + 首参 Float 兼容两种）；
     * - 两者取最大值，任一大于 0 就视为「已下拉 → 显示」。
     */
    internal fun hookOplusFraction(classLoader: ClassLoader) {
        // 1) 通知中心
        runCatching {
            val fractionType =
                classLoader.loadClass(
                    "com.oplus.systemui.panelanimation.OplusPanelAnimationExImpl" +
                        '$' +
                        "PanelExpandedFraction",
                )
            val callbackType =
                classLoader.loadClass(
                    "com.android.systemui.panelanimation.PanelAnimationEx" +
                        '$' +
                        "ExpandedFractionChangeListener",
                )
            val add = fractionType.getMethod("addCallback", callbackType)
            val readRaw = fractionType.getMethod("getRawFraction")
            val listener =
                java.lang.reflect.Proxy.newProxyInstance(
                    callbackType.classLoader,
                    arrayOf(callbackType),
                ) { _, method, args ->
                    if (method.name == "onFractionChanged" &&
                        args != null && args.size == 1 && args[0] is Float
                    ) {
                        updateFraction(SOURCE_NOTIFICATION, args[0] as Float)
                    }
                    null
                }
            fractionType.declaredConstructors.forEach { constructor ->
                constructor.apply { isAccessible = true }
                module
                    .hook(constructor)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .setId("free.hide_icons.fraction_notification")
                    .intercept { hookCall ->
                        val proceeded = hookCall.proceed()
                        val self = hookCall.thisObject
                        if (self != null) {
                            runCatching { add.invoke(self, listener) }
                            runCatching {
                                (readRaw.invoke(self) as? Float)?.let {
                                    updateFraction(SOURCE_NOTIFICATION, it)
                                }
                            }
                            if (fractionHooked.compareAndSet(false, true)) {
                                ModuleLog.info("HIDE_ICON_FRACTION_notification")
                            }
                        }
                        proceeded
                    }
            }
        }.onFailure { ModuleLog.warn("HIDE_ICON_FRACTION_NOTIFICATION_FAILED", it) }

        // 2) 控制中心
        runCatching {
            val separateType =
                classLoader.loadClass(
                    "com.oplus.systemui.separate.OplusSeparateNotificationAndQSExImpl",
                )
            // 不可按固定 4 参 getMethod 定位：ColorOS 17 的签名是 (F,F,Z)，固定签名会抛
            // NoSuchMethodException，控制中心比例因此不上报，展开控制中心时主状态栏仍按收起态隐藏。
            // 按方法名 + 首参 Float 匹配全部重载，两种版本都可挂上。
            val methods = findQsFractionMethods(separateType)
            methods.forEach { method ->
                method.apply { isAccessible = true }
                module
                    .hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .setId("free.hide_icons.fraction_controls")
                    .intercept { hookCall ->
                        val proceeded = hookCall.proceed()
                        (hookCall.args?.getOrNull(0) as? Float)?.let {
                            updateFraction(SOURCE_CONTROLS, it)
                        }
                        proceeded
                    }
            }
            if (methods.isEmpty()) {
                ModuleLog.warn("HIDE_ICON_FRACTION_CONTROLS_MISSING", null)
            } else {
                ModuleLog.info("HIDE_ICON_FRACTION_CONTROLS_HOOKED_" + methods.size)
            }
        }.onFailure { ModuleLog.warn("HIDE_ICON_FRACTION_CONTROLS_FAILED", it) }

        // 3) 锁屏下拉通知中心的过渡比例（只用于显示判断，锁屏本身已经强制显示）
        runCatching {
            val transitionType =
                classLoader.loadClass(
                    "com.oplus.systemui.notification.lockscreen.stack" +
                        ".OplusLockscreenShadeTransitionControllerExImpl",
                )
            val method = transitionType.getMethod("setRawFraction", Float::class.javaPrimitiveType)
            method.apply { isAccessible = true }
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.hide_icons.fraction_keyguard")
                .intercept { hookCall ->
                    val proceeded = hookCall.proceed()
                    (hookCall.args?.getOrNull(0) as? Float)?.let {
                        updateFraction(SOURCE_NOTIFICATION, it)
                    }
                    proceeded
                }
        }.onFailure { ModuleLog.warn("HIDE_ICON_FRACTION_KEYGUARD_FAILED", it) }
    }

    /** 记录某一侧的下拉比例；两边取最大值，任一大于 0 即显示。 */
    private fun updateFraction(source: Int, value: Float) {
        if (!value.isFinite()) return
        val bounded = value.coerceIn(0f, 1f)
        val previous = if (source == SOURCE_CONTROLS) controlsFraction else notificationFraction
        // 逐帧回调中重复值为常态（展开后每帧均为 1.0）：直接返回，
        // 不每帧执行 apply()，否则会扫描窗口树，下拉动画期间明显掉帧。
        if (hasFraction && bounded == previous) return
        if (source == SOURCE_CONTROLS) controlsFraction = bounded else notificationFraction = bounded
        shadeFraction = maxOf(notificationFraction, controlsFraction)
        hasFraction = true
        if (fractionFirst.add(source)) {
            ModuleLog.info(
                "HIDE_ICON_FRACTION_first_" +
                    (if (source == SOURCE_CONTROLS) "controls" else "notification") +
                    "_" + bounded,
            )
        }
        // 比例直接写入显现程度（不走动画，比例未变则不标脏）。
        owner.revealFollowsFraction()
        // 滚动通知只关注「面板是否展开」：比例大于 0 立即上报（手指开始移动即暂停），
        // 归零亦直接确认收起；面板交互对象 / 触摸兜底会在 apply 中再校正一次，
        // 避免比例卡在非 0 时永不恢复。
        val expandedBefore = ShadePanelState.isExpanded
        ShadePanelState.onFraction(shadeFraction)
        // 比例归零是「面板已收起」的可靠信号；不可仅等待面板交互对象 / apply 采样，
        // 否则在没有隐藏图标时 apply 不执行，滚动通知将永久处于暂停状态。
        if (shadeFraction <= StatusIconPanelPolicy.SHADE_THRESHOLD) ShadePanelState.onExpanded(false)
        // apply() 逐帧执行正是掉帧来源：仅在展开状态翻转或彻底收起的那一拍重排；
        // 中间帧的图标淡入淡出由 reveal 逐帧推进。
        if (shadeFraction <= StatusIconPanelPolicy.SHADE_THRESHOLD || !expandedBefore) {
            owner.postApply()
        }
    }

    /**
     * 触摸兜底：在面板窗口里手指向下移动超过阈值，即视为「已下拉」。
     *
     * ColorOS 17 的手势下拉不一定能立即从面板交互对象读到；该通道保证「下拉即显示」，
     * 抬手后延迟 [TOUCH_SETTLE_MS] 再以真实面板状态校正一次。
     */
    internal fun hookShadeTouch(classLoader: ClassLoader) {
        val type =
            runCatching { classLoader.loadClass("com.android.systemui.shade.NotificationShadeWindowView") }
                .getOrNull() ?: return
        val method =
            runCatching { type.getDeclaredMethod("onInterceptTouchEvent", MotionEvent::class.java) }
                .getOrNull() ?: return
        method.apply { isAccessible = true }
        module
            .hook(method)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId("free.hide_icons.touch")
            .intercept { hookCall ->
                val event = hookCall.getArg(0) as? MotionEvent
                if (event != null) {
                    when (event.actionMasked) {
                        MotionEvent.ACTION_DOWN -> touchDownY = event.rawY
                        MotionEvent.ACTION_MOVE -> {
                            val down = touchDownY
                            if (down >= 0f && event.rawY - down > TOUCH_PULL_THRESHOLD_PX) {
                                if (!shadeOpen) {
                                    shadeOpen = true
                                    // 手指越过阈值即上报展开，滚动通知立即暂停，不等比例 / 200ms 采样。
                                    ShadePanelState.onExpanded(true)
                                    if (!hasFraction) owner.setReveal(1f, animate = true)
                                    owner.postApply()
                                }
                            }
                        }
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                            touchDownY = -1f
                            owner.handler.postDelayed(
                                {
                                    shadeOpen = isShadeOpen()
                                    ShadePanelState.onExpanded(isPanelExpanded())
                                    owner.refreshReveal()
                                    owner.postApply()
                                },
                                TOUCH_SETTLE_MS,
                            )
                        }
                    }
                }
                hookCall.proceed()
            }
    }

    /**
     * 只看通知中心 / 控制中心本身（不含锁屏）。
     *
     * 滚动通知据此决定是否暂停：锁屏时状态栏本不应滚动，但锁屏状态不得计入面板状态，
     * 否则解锁后若没有 apply，滚动通知将永久暂停。
     */
    internal fun isPanelExpanded(): Boolean {
        val interactor = expansionInteractor
        if (interactor != null) {
            val tracking =
                runCatching { isTrackingMethod?.invoke(interactor) as? Boolean }.getOrNull()
            val collapsed =
                runCatching { isFullyCollapsedMethod?.invoke(interactor) as? Boolean }.getOrNull()
            StatusIconPanelPolicy.panelExpandedByInteractor(
                tracking,
                collapsed,
                hasFraction,
                shadeFraction,
                StatusIconPanelPolicy.SHADE_THRESHOLD,
            )?.let { return it }
        }
        return StatusIconPanelPolicy.expandedWithoutInteractor(
            hasFraction,
            shadeFraction,
            shadeOpen,
            StatusIconPanelPolicy.SHADE_THRESHOLD,
        )
    }

    /**
     * 面板是否已下拉。
     *
     * 安全默认为「已下拉」：读不到状态时宁可显示，不可永久隐藏。
     * 仅在明确取得 isFullyCollapsed == true 且不在锁屏上时才隐藏。
     */
    internal fun isShadeOpen(): Boolean {
        if (owner.isKeyguardLocked()) return true
        // 面板交互对象最可信：手指拖动 / 展开都会反映在 isTracking / isFullyCollapsed 上。
        // 但 ColorOS 17 的通知中心 / 控制中心是分离面板，交互对象只反映通知中心；
        // 控制中心展开时 isFullyCollapsed 仍为 true，必须与 Oplus 比例取并集，
        // 否则 collapsed 仍为 true，alpha/可见性隐藏不会恢复。
        val interactor = expansionInteractor
        if (interactor != null) {
            val tracking =
                runCatching { isTrackingMethod?.invoke(interactor) as? Boolean }.getOrNull()
            val collapsed =
                runCatching { isFullyCollapsedMethod?.invoke(interactor) as? Boolean }.getOrNull()
            StatusIconPanelPolicy.panelExpandedByInteractor(
                tracking,
                collapsed,
                hasFraction,
                shadeFraction,
                StatusIconPanelPolicy.SHADE_THRESHOLD,
            )?.let { return it }
        }
        // 面板交互对象没有结论时才退回 Oplus 的下拉比例（它可能停在 0，不能当唯一依据）。
        return StatusIconPanelPolicy.expandedWithoutInteractor(
            hasFraction,
            shadeFraction,
            shadeOpen,
            StatusIconPanelPolicy.SHADE_THRESHOLD,
        )
    }

    private companion object {
        const val SOURCE_NOTIFICATION = 0
        const val SOURCE_CONTROLS = 1

        /** 手指向下移动超过这个像素就认为在拉面板。 */
        const val TOUCH_PULL_THRESHOLD_PX = 12f

        /** 抬手后等面板落定再校正状态。 */
        const val TOUCH_SETTLE_MS = 500L
    }
}

/**
 * 从宿主类里找出控制中心下拉比例回调方法。
 *
 * ColorOS 17 为 updateQSExpandFraction(float, float, boolean)（3 参），
 * ColorOS 15/16 为 updateQSExpandFraction(float, float, float, boolean)（4 参）；
 * 按方法名 + 首参 Float 匹配全部重载。固定签名会在 ColorOS 17 上抛 NoSuchMethodException。
 */
internal fun findQsFractionMethods(type: Class<*>): List<java.lang.reflect.Method> =
    type.declaredMethods.filter {
        it.name == "updateQSExpandFraction" &&
            it.parameterCount >= 1 &&
            it.parameterTypes[0] == Float::class.javaPrimitiveType
    }

/**
 * 隐藏图标：绘制层。
 *
 * 逻辑仅一条：**收起态不绘制选中的图标；下拉、面板展开、锁屏时不接管。**
 * （收起/展开的判定在 [StatusIconHider.drawReveal]，此处仅查询结果。）
 *
 * 不在视图上设 GONE 的原因：ColorOS 17 的无缝镜像复用原视图的 display list；
 * 原视图 GONE 不影响镜像层，因此选择在绘制时不画。
 *
 * 状态翻转时标脏的原因：alpha=0 这一层被录进**父容器 display list**。
 * 下拉时虽已不接管，但面板会继续复用该旧录制，日志显示表现为「下拉也不显示」。
 * 因此仅在收起 ↔ 展开的瞬间执行一次 invalidate，使缓存按当前状态重录。
 *
 * 参考 ColorOS-Enhance（MIT, Copyright (c) 2026 Howard）的
 * `icons/StatusIconsModule.installSeamless` 中 drawChild + 镜像帧重录的写法，
 * 许可声明见 THIRD_PARTY_NOTICES.md。
 */
internal class StatusIconVisibility(
    private val module: XposedModule,
    private val state: StatusIconHider,
) {
    private val installed = AtomicBoolean()
    private val mainLooper = Looper.getMainLooper()
    private val reported = Collections.synchronizedSet(HashSet<String>())

    /** 套过 alpha=0 的父容器；状态翻转时统一标脏。 */
    private val groups = Collections.synchronizedMap(WeakHashMap<ViewGroup, Boolean>())

    /** 三个无缝镜像帧：翻转时一起标脏。 */
    private val mirrors = Collections.synchronizedMap(WeakHashMap<View, Boolean>())

    /** 镜像源视图 → 图标 key（按源视图缓存，避免每帧扫子树）。 */
    private val sourceKeys = Collections.synchronizedMap(WeakHashMap<View, String>())

    /** 每一帧、每个图标容器要补偿的位移（隐藏图标留下的空档）。 */
    private val frames = Collections.synchronizedMap(WeakHashMap<ViewGroup, Frame>())

    private val compactParents = Collections.synchronizedMap(WeakHashMap<ViewGroup, Boolean>())

    /** 每个容器打一次子视图几何（排查补位为什么没算到）。 */
    private val offsetDumped = Collections.synchronizedMap(WeakHashMap<ViewGroup, Boolean>())

    /** 每个已布局状态栏容器各抓一次子视图清单（含 slot），定位制式文字/指示器挂在哪。 */
    private val visibleContainerDumped =
        Collections.synchronizedMap(WeakHashMap<ViewGroup, Boolean>())

    private class Frame(val time: Long, val dx: IdentityHashMap<View, Float>)

    fun install(classLoader: ClassLoader) {
        if (!installed.compareAndSet(false, true)) return
        state.setPresentationListener { invalidatePresentation() }
        // 诊断模式重新开启：重置容器子视图清单的一次性 dump 标记，让 VISIBLE/AREA 能重新输出。
        VerboseLog.addListener { enabled ->
            if (enabled) visibleContainerDumped.clear()
        }
        runCatching { hookDrawChild() }
            .onFailure { ModuleLog.warn("HIDE_ICON_DRAW_CHILD_FAILED", it) }
        runCatching { hookMirrorFrames(classLoader) }
            .onFailure { ModuleLog.warn("HIDE_ICON_DRAW_MIRROR_FAILED", it) }
        ModuleLog.info("HIDE_ICON_DRAW_INSTALLED")
    }

    /**
     * 每个子视图绘制前查一次「视图 → 图标 key」的预计算表。
     * 命中且当前是收起态就包一层 alpha=0；否则原样放行（下拉/锁屏走的就是这条）。
     */
    private fun hookDrawChild() {
        val method =
            ViewGroup::class.java.getDeclaredMethod(
                "drawChild",
                Canvas::class.java,
                View::class.java,
                Long::class.javaPrimitiveType,
            )
        method.apply { isAccessible = true }
        module
            .hook(method)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId("free.hide_icons.draw_child")
            .intercept { hookCall ->
                if (Looper.myLooper() !== mainLooper) return@intercept hookCall.proceed()
                val child = hookCall.args?.getOrNull(1) as? View
                val key = child?.let { state.drawKeyOf(it) }
                val drawParent = hookCall.thisObject as? ViewGroup
                if (VerboseLog.enabled && child != null && key != null && drawParent != null &&
                    drawParent.width > 0 &&
                    drawParent.javaClass.name.contains("StatusIconContainer") &&
                    visibleContainerDumped.put(drawParent, true) == null
                ) {
                    dumpContainer(drawParent)
                }
                val reveal = key?.let { state.drawReveal(it) } ?: 1f
                if (key == null || reveal >= 0.999f) {
                    // 需要隐藏的不是它：按「隐藏图标留下的空档」为相邻图标补位（随 reveal 收放）。
                    val parent = hookCall.thisObject as? ViewGroup
                    val dx = if (parent != null && child != null) offsetFor(parent, child) else 0f
                    if (dx == 0f) return@intercept hookCall.proceed()
                    val shiftCanvas = hookCall.args?.getOrNull(0) as? Canvas
                        ?: return@intercept hookCall.proceed()
                    val shiftSave = shiftCanvas.save()
                    shiftCanvas.translate(dx, 0f)
                    try {
                        return@intercept hookCall.proceed()
                    } finally {
                        shiftCanvas.restoreToCount(shiftSave)
                    }
                }
                report("HIDE_ICON_DRAW_HIT_$key")
                (hookCall.thisObject as? ViewGroup)?.let { groups[it] = true }
                val canvas = hookCall.args?.getOrNull(0) as? Canvas
                    ?: return@intercept hookCall.proceed()
                val checkpoint = canvas.save()
                canvas.saveLayerAlpha(null as RectF?, Math.round(255f * reveal))
                try {
                    hookCall.proceed()
                } finally {
                    canvas.restoreToCount(checkpoint)
                }
            }
    }

    /**
     * 三个无缝镜像帧。
     *
     * 镜像帧直接绘制源视图（getMView），绕过源视图父容器的 drawChild，因此视图级隐藏对其无效。
     * 此处按**源视图子树**中唯一的已登记 slot 判断：收起态命中即整帧 alpha=0（下拉/锁屏时 gate=false，直接放行）。
     */
    private fun hookMirrorFrames(classLoader: ClassLoader) {
        for (name in MIRROR_FRAMES) {
            val type = runCatching { classLoader.loadClass(MIRROR_PACKAGE + name) }.getOrNull()
                ?: continue
            val dispatch = findMethod(type, "dispatchDraw", Canvas::class.java)
                ?: continue
            val sourceGetter = findMethod(type, "getMView")
            dispatch.apply { isAccessible = true }
            var logged = false
            module
                .hook(dispatch)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.hide_icons.mirror_$name")
                .intercept { hookCall ->
                    val frame = hookCall.thisObject as? View
                    if (frame == null || Looper.myLooper() !== mainLooper) {
                        return@intercept hookCall.proceed()
                    }
                    mirrors[frame] = true
                    val source = runCatching { sourceGetter?.invoke(frame) as? View }.getOrNull()
                    val key = sourceKey(source)
                    if (!logged) {
                        logged = true
                        ModuleLog.info(
                            "HIDE_ICON_MIRROR_" + name + "_" +
                                (source?.javaClass?.simpleName ?: "null") + "_" + (key ?: "none"),
                        )
                    }
                    val reveal = key?.let { state.drawReveal(it) } ?: 1f
                    if (key == null || reveal >= 0.999f) {
                        return@intercept hookCall.proceed()
                    }
                    val canvas = hookCall.args?.getOrNull(0) as? Canvas
                        ?: return@intercept hookCall.proceed()
                    val checkpoint = canvas.save()
                    canvas.saveLayerAlpha(null as RectF?, Math.round(255f * reveal))
                    try {
                        hookCall.proceed()
                    } finally {
                        canvas.restoreToCount(checkpoint)
                    }
                }
        }
    }

    /** 镜像源视图对应哪个图标：先看自身，再看子树里唯一的已登记 slot。 */
    private fun sourceKey(source: View?): String? {
        if (source == null) return null
        state.drawKeyOf(source)?.let { return it }
        sourceKeys[source]?.let { return it }
        val key = findSingleKey(source) ?: return null
        sourceKeys[source] = key
        return key
    }

    private fun findSingleKey(root: View): String? {
        var found: String? = null
        val queue = ArrayDeque<View>()
        queue.add(root)
        var visited = 0
        while (queue.isNotEmpty() && visited < 64) {
            val view = queue.removeFirst()
            visited++
            val key = state.drawKeyOf(view)
            if (key != null) {
                if (found == null) {
                    found = key
                } else if (found != key) {
                    // 一帧里混了多个图标，不能整帧隐藏。
                    return null
                }
            }
            if (view is ViewGroup) {
                for (index in 0 until view.childCount) queue.add(view.getChildAt(index))
            }
        }
        return found
    }

    private fun findMethod(type: Class<*>, name: String, vararg params: Class<*>): Method? {
        var current: Class<*>? = type
        while (current != null) {
            runCatching { current.getDeclaredMethod(name, *params) }
                .getOrNull()
                ?.let { return it }
            current = current.superclass
        }
        return null
    }

    /**
     * 隐藏图标留下的空档补偿。
     *
     * StatusIconContainer 采用固定槽位布局，图标 GONE 后其它图标不会自动回填（收起后
     * 网速与电池之间仍留有信号空档）。此处按「被隐藏单元格的宽度」将右侧图标右移补位，
     * 视觉上合上空档；展开时 gate=false，此处直接返回 0，不参与绘制。
     */
    private fun offsetFor(parent: ViewGroup, child: View): Float {
        // 新补位走容器 onLayout 的真实 translationX（镜像能吃到），这里不重复平移。
        if (state.layoutShiftActive()) return 0f
        if (!state.isHidingAnything() || !isCompactParent(parent)) return 0f
        val time = parent.drawingTime
        val cached = frames[parent]
        if (cached != null && cached.time == time) return cached.dx[child] ?: 0f
        val map = IdentityHashMap<View, Float>()
        val hidden = ArrayList<FloatArray>()
        // 补位随显现程度一起收放：完全收起时合上，下拉过程中逐步让回空间。
        val factor = 1f - state.revealProgress()
        for (index in 0 until parent.childCount) {
            val candidate = parent.getChildAt(index)
            // 仅统计实际占据空间的图标：宿主自行收起的槽位（GONE / 宽 0）已不占位，
            // 再次补位会导致重叠，此为「部分图标堆叠」的来源。
            if (candidate.visibility == View.GONE || candidate.width <= 0) continue
            val key = state.drawKeyOf(candidate) ?: continue
            if (!state.selectedForHide(key)) continue
            hidden.add(floatArrayOf(candidate.x, candidate.width.toFloat()))
        }
        if (hidden.isNotEmpty() && factor > 0.001f) {
            for (index in 0 until parent.childCount) {
                val candidate = parent.getChildAt(index)
                if (candidate.visibility == View.GONE || candidate.width <= 0) continue
                val key = state.drawKeyOf(candidate)
                if (key != null && state.selectedForHide(key)) continue
                var shift = 0f
                // 右对齐容器：当前位置右侧被隐藏的宽度，就是自己该往右补的位移。
                for (hole in hidden) {
                    if (hole[0] > candidate.x) shift += hole[1]
                }
                if (shift != 0f) map[candidate] = shift * factor
            }
        }
        if (VerboseLog.enabled && hidden.isNotEmpty() && offsetDumped.put(parent, true) == null) {
            ModuleLog.info(
                "HIDE_ICON_PARENT_" + parent.javaClass.simpleName + "_w" + parent.width +
                    "_l" + parent.left + "_n" + parent.childCount,
            )
            for (index in 0 until parent.childCount) {
                val candidate = parent.getChildAt(index)
                val key = state.drawKeyOf(candidate)
                ModuleLog.info(
                    "HIDE_ICON_OFFSET_" + index + "_" + candidate.javaClass.simpleName +
                        "_x" + candidate.x.toInt() + "_w" + candidate.width +
                        "_v" + candidate.visibility +
                        "_k" + (key ?: "-") +
                        (if (key != null && state.selectedForHide(key)) "_h" else "_v") +
                        "_dx" + (map[candidate] ?: 0f).toInt(),
                )
            }
        }
        frames[parent] = Frame(time, map)
        return map[child] ?: 0f
    }

    private fun isCompactParent(parent: ViewGroup): Boolean =
        compactParents.getOrPut(parent) {
            parent.javaClass.name.contains("StatusIconContainer")
        }

    /** 收起 ↔ 展开的瞬间调用：把已缓存的父容器和镜像帧标脏，下一帧按当前状态重录。 */
    private fun invalidatePresentation() {
        for (group in ArrayList(groups.keys)) {
            runCatching { group.invalidate() }
        }
        for (mirror in ArrayList(mirrors.keys)) {
            runCatching { mirror.invalidate() }
        }
        report("HIDE_ICON_DRAW_INVALIDATE")
    }

    private fun dumpContainer(container: ViewGroup) {
        if (!VerboseLog.enabled) return
        val chain = StringBuilder()
        var parent: ViewParent? = container.parent
        var depth = 0
        while (parent is View && depth < 3) {
            chain.append('/').append(parent.javaClass.simpleName)
            parent = parent.parent
            depth++
        }
        ModuleLog.raw(
            android.util.Log.INFO,
            "HIDE_ICON_VISIBLE_" + container.javaClass.simpleName + "_w" + container.width +
                "_n" + container.childCount +
                "_root" + container.rootView.javaClass.simpleName +
                "_up" + chain,
            null,
        )
        for (index in 0 until container.childCount) {
            val child = container.getChildAt(index)
            logVisibleView(child, index.toString() + "_")
            if (child is ViewGroup) {
                for (nested in 0 until child.childCount) {
                    logVisibleView(child.getChildAt(nested), index.toString() + "." + nested + "_")
                }
            }
        }
    }

    private fun logVisibleView(view: View, prefix: String) {
        val id =
            if (view.id != View.NO_ID) {
                runCatching { view.resources.getResourceEntryName(view.id) }.getOrNull()
            } else {
                null
            }
        val slot =
            runCatching { view.javaClass.getMethod("getSlot").invoke(view) as? String }
                .getOrNull()
        val text = (view as? android.widget.TextView)?.text?.toString()?.take(12)
        ModuleLog.raw(
            android.util.Log.INFO,
            "HIDE_ICON_VISIBLE_" + prefix + view.javaClass.simpleName + "_" + (id ?: "-") +
                "_s" + (slot ?: "-") + "_v" + view.visibility +
                "_x" + view.x.toInt() + "_w" + view.width +
                (if (text.isNullOrEmpty()) "" else "_t" + text),
            null,
        )
    }

    private fun report(code: String) {
        // raw：一次性集合已是闸门，不再叠加 info 的 stableKey 去重，避免诊断开启前触发过就消失。
        if (reported.add(code)) ModuleLog.raw(android.util.Log.INFO, code, null)
    }

    private companion object {
        const val MIRROR_PACKAGE = "com.oplus.systemui.seamless.widget."

        val MIRROR_FRAMES =
            listOf("StatusBarFakeFrame", "NotificationFakeFrame", "SystemIconFakeFrame")
    }
}

/**
 * 隐藏图标的窗口扫描与登记：维护「视图 → 选项 key」登记表，并处理不走绘制层的视图。
 *
 * 登记有两条来源，缺一不可：
 * - setVisibleState 回调：视图在任意窗口绑定 / 更新时即登记，不依赖扫描是否走到该窗口；
 * - 周期扫描：覆盖主状态栏、下拉镜像及重建的实例。
 *
 * 登记只记录归属，不修改 visibility，使补位能取得真实宽度；是否绘制由 [StatusIconVisibility]
 * 按显现程度决定。时钟、电池这类不在 StatusIconContainer 中的独立视图走另一条路：
 * 绘制层 alpha 不会触发宿主重排，空档无法收回，因此按真实可见性隐藏。
 */
internal class StatusIconWindowRegistry(
    private val module: XposedModule,
    private val owner: StatusIconHider,
    private val shift: StatusIconLayoutShift,
) {
    @Volatile
    private var rootView: View? = null

    /** 模块侧主动设为 GONE 的视图；仅恢复这些，不改动宿主自身的隐藏逻辑。 */
    private val hiddenViews = Collections.synchronizedMap(WeakHashMap<View, Boolean>())

    /** 整条状态栏用 alpha 隐藏：保留触摸，避免下拉手势被一起藏没。 */
    private val alphaBackup = Collections.synchronizedMap(WeakHashMap<View, Float>())

    /**
     * 时钟 / 电池这类独立视图用真实可见性隐藏。
     *
     * 它们不在 StatusIconContainer 中，绘制层 alpha 不会触发宿主重排，空档无法收回；
     * 系统自身的「时间显示 / 电池样式：不显示」即修改可见性，采用同样做法才能一并收回宽度。
     * 绘制层登记保留：无缝镜像帧仍按 alpha 隐藏。
     */
    private val visibilityBackup = Collections.synchronizedMap(WeakHashMap<View, Int>())

    private val reportedSlots = Collections.synchronizedSet(HashSet<String>())
    private val byIdReported = Collections.synchronizedSet(HashSet<String>())

    /** 是否已见到带 slot 的状态图标。 */
    fun hasReportedSlots(): Boolean = reportedSlots.isNotEmpty()

    /** 捕获每个状态图标视图的 slot：宿主每次更新可见状态后，把视图归属到选项并登记。 */
    internal fun hookIconView(classLoader: ClassLoader) {
        val type =
            runCatching { classLoader.loadClass("com.android.systemui.statusbar.StatusBarIconView") }
                .getOrNull() ?: return
        val slotMethod = runCatching { type.getMethod("getSlot") }.getOrNull()
        type.declaredMethods
            .filter { it.name == "setVisibleState" }
            .forEach { method ->
                method.apply { isAccessible = true }
                runCatching {
                    module
                        .hook(method)
                        .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                        .setId("free.hide_icons.slot")
                        .intercept { hookCall ->
                            val proceeded = hookCall.proceed()
                            val view = hookCall.thisObject as? View
                            if (view != null) {
                                rootView = view.rootView
                                owner.roots[view.rootView] = true
                                val slot =
                                    runCatching { slotMethod?.invoke(view) as? String }
                                        .getOrNull()
                                if (slot != null) {
                                    StatusIconSlotMatch.matchKey(slot)?.let { key ->
                                        owner.registerDrawKey(view, key)
                                        // 信号格这类图标的实际绘制者为外层 Compose 包装；
                                        // 此处按内层 dot 的 slot 一并登记包装层，
                                        // 不依赖扫描是否走到当前窗口（否则偶发暴露）。
                                        val parent = view.parent
                                        if (parent is View &&
                                            parent.javaClass.name.contains("ComposeIconView")
                                        ) {
                                            owner.registerDrawKey(parent, key)
                                        }
                                    }
                                    reportSlot(slot)
                                }
                            }
                            proceeded
                        }
                }.onFailure { ModuleLog.warn("HIDE_ICON_SLOT_HOOK_FAILED", it) }
            }
    }

    /**
     * 绑定图标包装（Compose 信号格 / 非 Compose 的 WiFi 单图标）：它自己是容器的直接
     * 子视图，但内部 dotView 才有 slot。直接挂包装层的 setVisibleState：任意窗口中的
     * 实例都会在绑定 / 更新时登记，不依赖扫描是否恰好走到该窗口。
     *
     * 名单必须包含 WiFi 的非 Compose 包装（SingleBindableStatusBarIconView /
     * ModernStatusBarWifiView）：它们不继承 StatusBarIconView，hookIconView 覆盖不到；
     * 漏掉时勾「信号」只隐藏蜂窝。
     */
    internal fun hookBindableIconViews(classLoader: ClassLoader) {
        var hooked = 0
        for (name in BINDABLE_ICON_VIEW_CLASSES) {
            val type = runCatching { classLoader.loadClass(name) }.getOrNull() ?: continue
            val method =
                runCatching {
                    type.getDeclaredMethod("setVisibleState", Int::class.javaPrimitiveType)
                }.getOrNull() ?: continue
            method.apply { isAccessible = true }
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.hide_icons.wrapper")
                .intercept { hookCall ->
                    val proceeded = hookCall.proceed()
                    val view = hookCall.thisObject as? View
                    if (view != null) {
                        owner.roots[view.rootView] = true
                        rootView = view.rootView
                        // 先按子树 dotView 的 slot 归属；独立 WiFi 视图无 dot 时回退自身 getSlot。
                        val key = nestedSlotKey(view)
                            ?: slotOf(view)?.let { StatusIconSlotMatch.matchKey(it) }
                        key?.let { owner.registerDrawKey(view, it) }
                    }
                    proceeded
                }
            hooked++
        }
        if (hooked > 0) ModuleLog.info("HIDE_ICON_WRAPPER_HOOKED_" + hooked)
    }

    /** Compose 图标包装：在子树里找一个带 slot 的 StatusBarIconView，返回它对应的 key。 */
    private fun nestedSlotKey(view: View): String? {
        if (view !is android.view.ViewGroup) return null
        val queue = ArrayDeque<View>()
        for (index in 0 until view.childCount) queue.add(view.getChildAt(index))
        var visited = 0
        while (queue.isNotEmpty() && visited < 12) {
            val child = queue.removeFirst()
            visited++
            if (child.javaClass.name.contains("StatusBarIconView")) {
                slotOf(child)?.let { StatusIconSlotMatch.matchKey(it) }?.let { return it }
            }
            if (child is android.view.ViewGroup && visited < 8) {
                for (index in 0 until child.childCount) queue.add(child.getChildAt(index))
            }
        }
        return null
    }

    /** 反射读 slot（StatusBarIconView / NetworkSpeedView 都有 getSlot()）。 */
    private fun slotOf(view: View): String? =
        runCatching {
            view.javaClass.getMethod("getSlot").invoke(view) as? String
        }.getOrNull()

    private fun reportSlot(slot: String) {
        if (reportedSlots.add(slot) && reportedSlots.size <= SLOT_PROBE_LIMIT) {
            // raw：同包不同 slot 只差包名后的十六进制，info 的 stableKey 会把它们并成一条。
            ModuleLog.raw(android.util.Log.INFO, "HIDE_ICON_SLOT_" + slot, null)
        }
    }

    /** 独立视图：实时网速。只登记；可见性交给绘制层，宿主自己的 setVisibleState 保持原样。 */
    fun registerNetSpeed(root: View) {
        val speedId =
            runCatching {
                root.rootView.resources.getIdentifier(
                    NET_SPEED_ID,
                    "id",
                    KnownPackages.SYSTEM_UI,
                )
            }.getOrDefault(0)
        if (speedId != 0) {
            val speed = runCatching { root.rootView.findViewById<View>(speedId) }.getOrNull()
            if (speed != null) {
                owner.registerDrawKey(speed, StatusIconOption.NetSpeed.key)
            }
        }
    }

    /**
     * 遍历窗口里的所有图标视图，按类名归属到选项并登记。
     *
     * 归属分支的顺序见 [StatusIconSlotMatch.captureBranch]；发现图标容器时交给补位挂钩。
     */
    fun sweepWindow(root: View) {
        val window = root.rootView as? android.view.ViewGroup ?: return
        val queue = ArrayDeque<View>()
        queue.add(window)
        var visited = 0
        while (queue.isNotEmpty() && visited < 900) {
            val view = queue.removeFirst()
            visited++
            // 通知小图标（NotificationIconContainer）归「通知图标」功能管理；
            // 隐藏图标的登记 / 补位不得涉及它们，否则会隐藏 DSH 等通知图标并留下空槽位。
            if (inNotificationIconArea(view)) continue
            val name = view.javaClass.name
            val key =
                when (StatusIconSlotMatch.captureBranch(name)) {
                    CaptureBranch.CLOCK -> StatusIconOption.Clock.key
                    CaptureBranch.NETWORK_SPEED -> StatusIconOption.NetSpeed.key
                    // 非 Compose 绑定包装（WiFi）：先于通用 slot 分流；自身 getSlot 取不到时
                    // 回退子树 dotView 的 slot，否则被通用分支遮蔽、登记不上。
                    CaptureBranch.BINDABLE_WRAPPER ->
                        slotOf(view)?.let { StatusIconSlotMatch.matchKey(it) } ?: nestedSlotKey(view)
                    CaptureBranch.SLOT_VIEW ->
                        slotOf(view)?.let { StatusIconSlotMatch.matchKey(it) }
                    CaptureBranch.COMPOSE_WRAPPER -> nestedSlotKey(view)
                    // 图标外层包装（StatIconView 等）本身无 slot，实际的 StatusBarIconView 位于内层。
                    // 容器布局使用包装层，因此必须将包装层一并归属到 slot：否则既无法在绘制层
                    // 隐藏（内层已隐藏），也不会计入补位宽度，被隐藏图标右侧会余出一格空白。
                    CaptureBranch.STAT_ICON_WRAPPER ->
                        slotOf(view)?.let { StatusIconSlotMatch.matchKey(it) } ?: nestedSlotKey(view)
                    CaptureBranch.NONE -> null
                }
            if (key != null) {
                // 仅登记，不修改 visibility，使补位能取得真实宽度。
                owner.registerDrawKey(view, key)
            }
            if (view is android.view.ViewGroup &&
                name.contains("StatusIconContainer")
            ) {
                runCatching { shift.hookContainerLayout(view) }
            }
            if (view is android.view.ViewGroup) {
                for (index in 0 until view.childCount) queue.add(view.getChildAt(index))
            }
        }
    }

    /**
     * 是否位于通知小图标区域：NotificationIconContainer 之内，或
     * notificationIcons / notification_icon_area 之下。
     */
    private fun inNotificationIconArea(view: View): Boolean {
        var parent: android.view.ViewParent? = view.parent
        var depth = 0
        while (parent is View && depth < 12) {
            val candidate = parent
            if (candidate is android.view.ViewGroup &&
                candidate.javaClass.name.contains("NotificationIconContainer")
            ) {
                return true
            }
            if (candidate.id != View.NO_ID) {
                val name =
                    runCatching { candidate.resources.getResourceEntryName(candidate.id) }
                        .getOrNull()
                if (name == "notificationIcons" || name == "notification_icon_area") {
                    return true
                }
            }
            parent = candidate.parent
            depth++
        }
        return false
    }

    /** 按资源 id 用 alpha 隐藏（整条状态栏）；恢复时还原宿主原本的 alpha。 */
    fun hideByAlpha(root: View, idName: String, key: String, collapsed: Boolean) {
        val id =
            runCatching {
                root.rootView.resources.getIdentifier(idName, "id", KnownPackages.SYSTEM_UI)
            }.getOrDefault(0)
        if (id == 0) return
        val view = runCatching { root.rootView.findViewById<View>(id) }.getOrNull() ?: return
        if (collapsed && owner.selectedForHide(key) && !owner.isKeyguardLocked()) {
            if (!alphaBackup.containsKey(view)) alphaBackup[view] = view.alpha
            view.alpha = 0f
        } else {
            val previous = alphaBackup.remove(view) ?: return
            view.alpha = previous
        }
    }

    /** 按资源 id 登记一个独立视图；隐藏同样只走绘制层，不改宿主可见性。 */
    fun hideById(root: View, idName: String, key: String, collapsed: Boolean) {
        val id =
            runCatching {
                root.rootView.resources.getIdentifier(idName, "id", KnownPackages.SYSTEM_UI)
            }.getOrDefault(0)
        if (id == 0) return
        val view = runCatching { root.rootView.findViewById<View>(id) }.getOrNull()
        if (VerboseLog.enabled && byIdReported.add(idName)) {
            ModuleLog.raw(
                android.util.Log.INFO,
                "HIDE_ICON_BYID_" + idName + "_" + (view != null),
                null,
            )
        }
        if (view == null) return
        owner.registerDrawKey(view, key)
    }

    /**
     * 按资源 id 用真实可见性隐藏（时钟 / 电池）。
     *
     * 宿主对可见性变化会重新布局，隐藏项占用的宽度自然收回；
     * 同时仍登记绘制层，镜像帧（复用 display list）继续按 alpha 隐藏。
     * 仅还原模块侧修改过的视图，宿主自身的 GONE（如系统设置中已关闭电池）不会被强制显示。
     */
    fun hideByIdVisibility(root: View, idName: String, key: String, collapsed: Boolean) {
        val id =
            runCatching {
                root.rootView.resources.getIdentifier(idName, "id", KnownPackages.SYSTEM_UI)
            }.getOrDefault(0)
        if (id == 0) return
        val view = runCatching { root.rootView.findViewById<View>(id) }.getOrNull() ?: return
        owner.registerDrawKey(view, key)
        val hide = collapsed && owner.selectedForHide(key) && !owner.isKeyguardLocked()
        if (hide) {
            if (!visibilityBackup.containsKey(view)) visibilityBackup[view] = view.visibility
            if (view.visibility != View.GONE) view.visibility = View.GONE
        } else {
            val previous = visibilityBackup.remove(view) ?: return
            if (view.visibility != previous) view.visibility = previous
        }
    }

    /**
     * 时钟：宿主没有稳定的资源 id（本机 getIdentifier("clock") 为 0），
     * 改按类名（StatClock / ClockTimeView）查找叶子视图，并以真实可见性隐藏。
     *
     * 绘制层仍会标脏 / 隐藏它（扫描时已登记），此处仅负责触发宿主重排、收回宽度。
     */
    fun hideClockVisibility(root: View, collapsed: Boolean) {
        val window = root.rootView
        val hide = collapsed && owner.selectedForHide(StatusIconOption.Clock.key) &&
            !owner.isKeyguardLocked()
        val queue = ArrayDeque<View>()
        queue.add(window)
        var visited = 0
        while (queue.isNotEmpty() && visited < 900) {
            val view = queue.removeFirst()
            visited++
            val name = view.javaClass.name
            val idName = idNameOf(view)
            val isClock =
                name.contains("StatClock") ||
                    name.contains("ClockTimeView") ||
                    (idName != null && idName.contains("clock") && !idName.contains("footer"))
            if (isClock) {
                if (hide) {
                    if (!visibilityBackup.containsKey(view)) visibilityBackup[view] = view.visibility
                    if (view.visibility != View.GONE) view.visibility = View.GONE
                } else {
                    val previous = visibilityBackup.remove(view) ?: continue
                    if (view.visibility != previous) view.visibility = previous
                }
            }
            if (view is android.view.ViewGroup) {
                for (index in 0 until view.childCount) queue.add(view.getChildAt(index))
            }
        }
    }

    /** 资源 id 名（时钟按类名查，电池按 id 查，两处都要用）。 */
    private fun idNameOf(view: View): String? =
        if (view.id == View.NO_ID) {
            null
        } else {
            runCatching { view.resources.getResourceEntryName(view.id) }.getOrNull()
        }

    /** View 路径（锁屏状态栏）的制式文字：mobile_type_text 直接 GONE。 */
    fun applyTypeText(root: View, collapsed: Boolean) {
        val typeId =
            runCatching {
                root.rootView.resources.getIdentifier(
                    "mobile_type_text",
                    "id",
                    KnownPackages.SYSTEM_UI,
                )
            }.getOrDefault(0)
        if (typeId == 0) return
        val hide =
            collapsed &&
                owner.selectedForHide(StatusIconOption.NetworkType.key) &&
                !owner.isKeyguardLocked()
        val queue = ArrayDeque<View>()
        queue.add(root.rootView)
        var visited = 0
        while (queue.isNotEmpty() && visited < 600) {
            val view = queue.removeFirst()
            visited++
            if (view.id == typeId) {
                if (hide) {
                    hiddenViews[view] = true
                    view.visibility = View.GONE
                } else if (hiddenViews.remove(view) != null) {
                    view.visibility = View.VISIBLE
                }
            }
            if (view is android.view.ViewGroup) {
                for (index in 0 until view.childCount) queue.add(view.getChildAt(index))
            }
        }
    }

    /**
     * Compose 内容兜底：直接改「信号」包装里 ComposeView 的 alpha。
     *
     * drawChild 的 alpha 只对走 ViewGroup.drawChild 的子视图有效，Compose 内容走自己的
     * RenderNode，覆盖不到堆叠布局里的制式文字和上下行箭头。改 ComposeView 这个真实
     * View 的 alpha 对整棵 Compose 内容生效；每 200ms 跟随 reveal 连续变化，
     * 不依赖 Compose 重组是否发生。
     */
    fun applyComposeAlpha() {
        for (view in owner.registeredDrawViews()) {
            val key = owner.drawKeyOf(view) ?: continue
            if (!view.javaClass.name.contains("ComposeIconView")) continue
            if (view !is android.view.ViewGroup) continue
            // 取消勾选时须将 alpha 设回 1，否则会停留在 0（表现为「关闭开关也无法恢复」）。
            val reveal = owner.drawReveal(key)
            for (index in 0 until view.childCount) {
                val child = view.getChildAt(index)
                if (!child.javaClass.name.contains("ComposeView")) continue
                if (child.alpha != reveal) child.alpha = reveal
            }
        }
    }

    private companion object {
        const val NET_SPEED_ID = "network_speed"
        const val SLOT_PROBE_LIMIT = 40

        /**
         * 绑定图标包装类：Compose 变体（信号格）与非 Compose 变体（WiFi、蜂窝单图标），
         * 含系统基类与 Oplus 子类。均继承 ModernStatusBarView，自身或内部 dotView 带 slot。
         * 类上没有 setVisibleState(int) 时 getDeclaredMethod 返回 null，直接跳过，不报错。
         */
        val BINDABLE_ICON_VIEW_CLASSES =
            listOf(
                "com.android.systemui.statusbar.pipeline.shared.ui.view" +
                    ".SingleBindableStatusBarComposeIconView",
                "com.oplus.systemui.statusbar.pipeline.shared.ui.view" +
                    ".OplusSingleBindableStatusBarComposeIconView",
                // 非 Compose 单图标包装：ColorOS 15/16/17 堆叠管线的 WiFi 走这里，
                // 既非老 StatusBarIconView 也不含 Compose：hookIconView 挂不到它，
                // 扫描的通用 slot 分支也不会回退到内层 dot。
                "com.android.systemui.statusbar.pipeline.shared.ui.view" +
                    ".SingleBindableStatusBarIconView",
                // 个别配置改用独立 WiFi 视图（new_status_bar_wifi_group，同样继承 ModernStatusBarView）。
                "com.android.systemui.statusbar.pipeline.wifi.ui.view" +
                    ".ModernStatusBarWifiView",
                "com.oplus.systemui.statusbar.phone.signal.widget" +
                    ".OplusModernStatusBarWifiView",
                // 蜂窝 Modern 组合视图（id/mobile_combo，slot=mobile）：ColorOS 17 主卡信号走这里，
                // 类名不含 StatusBarIconView / ComposeIconView，也不继承 StatusBarIconView；
                // 不登记时勾「信号」只隐藏内层 status_bar_dot，外层仍绘制信号格
                // （日志显示该视图绘制键为「-」、补位空档只有 WiFi）。
                // 系统基类 ModernStatusBarMobileView 与 Oplus 子类均声明了 setVisibleState(int) 桥接方法。
                "com.android.systemui.statusbar.pipeline.mobile.ui.view" +
                    ".ModernStatusBarMobileView",
                "com.oplus.systemui.statusbar.phone.signal.widget" +
                    ".OplusModernStatusBarMobileView",
            )
    }
}

/**
 * 隐藏图标的补位：合上被隐藏图标在状态栏图标容器里留下的空档。
 *
 * StatusIconContainer 采用固定槽位，图标隐藏后其它图标不会自动回填。补位写入子视图自身的
 * translationX：收起态状态栏由无缝镜像绘制，父容器 drawChild / canvas.translate 不进入镜像的
 * display list，修改后不可见。
 *
 * 只对主状态栏补位：通知中心 / 控制中心里的图标顺序不是简单的右对齐行，补位会把 HD 图标推到网速上。
 */
internal class StatusIconLayoutShift(
    private val module: XposedModule,
    private val owner: StatusIconHider,
) {
    /** 已挂布局钩子的容器 class。 */
    private val layoutHookedClasses = Collections.synchronizedSet(HashSet<String>())

    /** 容器布局 / 槽位重算钩子是否已挂上。 */
    @Volatile
    private var layoutShiftHooked = false

    private val iconContainers = Collections.synchronizedMap(WeakHashMap<View, Boolean>())

    /** 视图 → 宿主布局基准 translationX（onLayout 时刷新）。 */
    private val baseTranslations = Collections.synchronizedMap(WeakHashMap<View, Float>())

    /**
     * 容器子视图签名（容器宽度与每个可见子视图的宽度）。
     *
     * 宿主重排（VPN/信号图标增减、制式文字变宽）后旧补位基准失效；
     * 签名变化时先还原补位、触发一次布局，下一拍按新宽度重算。
     */
    private var lastGroupSignature = ""

    /** 视图 → 上一轮写入的 translationX（用于识别宿主是否重置了位移）。 */
    private val appliedTargets = Collections.synchronizedMap(WeakHashMap<View, Float>())

    /** 每个容器输出一次补位几何（核对基准有没有被自身的位移污染）。 */
    private val shiftDumped = Collections.synchronizedMap(WeakHashMap<android.view.ViewGroup, Boolean>())

    /** 当前是否有格子停在补位后的位置；名单清空后仍需再跑几轮把 translationX 还原。 */
    @Volatile
    private var shiftActive = false

    /** SystemUI 的 translationX ObjectAnimator tag；用于取消宿主动画，防止它覆盖补位。 */
    private var translationXTagResolved = false
    private var translationXTagId = 0
    private var shiftCancelLogged = false
    private var shiftApplySignature = ""
    private var shiftInvalidatePosted = false

    /** 补位钩子是否已挂上；入口侧与绘制层据此决定补位走容器 translationX。 */
    fun layoutShiftActive(): Boolean = layoutShiftHooked

    /** 当前是否有格子处于补位后的位置。 */
    fun hasActiveShift(): Boolean = shiftActive

    /**
     * 容器 onLayout 之后按真实布局补位（见 applyShiftsTo）。
     *
     * 补位必须写入视图自身的 translationX：收起态状态栏由无缝镜像绘制，
     * 父容器 drawChild / canvas.translate 不进入镜像的 display list，修改后不可见。
     */
    fun hookContainerLayout(group: android.view.ViewGroup) {
        val type = group.javaClass
        iconContainers[group] = true
        if (!layoutHookedClasses.add(type.name)) return
        installLayoutShiftHook(type)
        // ColorOS 的 StatusIconContainer 在 onLayout 之外也会调用 updateStates() 重算
        // 图标槽位；仅挂 onLayout 时，该路径会将写入的 translationX 重置回
        // 槽位，表现为「隐藏网速后偶发留出一格宽度」。两个入口均补一次，且幂等。
        installUpdateStatesShiftHook(type)
        ModuleLog.info("HIDE_ICON_SHIFT_HOOKS_" + (if (layoutShiftHooked) 1 else 0))
    }

    /** 主状态栏才补位：通知中心 / 控制中心的图标顺序不是简单的右对齐行（会把 HD 推到网速上）。 */
    private fun isMainStatusBar(container: android.view.ViewGroup): Boolean =
        runCatching {
            container.rootView.javaClass.name.contains("StatusBarWindowView")
        }.getOrDefault(false)

    private fun installLayoutShiftHook(type: Class<*>) {
        var search: Class<*>? = type
        var method: java.lang.reflect.Method? = null
        while (search != null && method == null) {
            method =
                runCatching {
                    search!!.getDeclaredMethod(
                        "onLayout",
                        Boolean::class.javaPrimitiveType,
                        Int::class.javaPrimitiveType,
                        Int::class.javaPrimitiveType,
                        Int::class.javaPrimitiveType,
                        Int::class.javaPrimitiveType,
                    )
                }.getOrNull()
            search = search.superclass
        }
        val onLayout = method
        if (onLayout == null) {
            ModuleLog.warn("HIDE_ICON_SHIFT_LAYOUT_MISSING")
            return
        }
        onLayout.apply { isAccessible = true }
        runCatching {
            module
                .hook(onLayout)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.hide_icons.container_layout." + type.simpleName)
                .intercept { hookCall ->
                    val proceeded = hookCall.proceed()
                    (hookCall.thisObject as? android.view.ViewGroup)?.let { container ->
                        if (isMainStatusBar(container)) {
                            runCatching {
                                captureBaseTranslations(container)
                                applyShiftsTo(container)
                            }
                        }
                    }
                    proceeded
                }
        }.onSuccess {
            layoutShiftHooked = true
            ModuleLog.debug { "HIDE_ICON_SHIFT_LAYOUT_OK" }
        }.onFailure { ModuleLog.warn("HIDE_ICON_SHIFT_LAYOUT_FAILED", it) }
    }

    /**
     * 宿主重算槽位（onLayout 之外也会调用）之后补位。
     *
     * 只 hook 声明的 updateStates(): StatusIconContainer 上是 public final，沿继承链兜底。
     */
    private fun installUpdateStatesShiftHook(type: Class<*>) {
        var search: Class<*>? = type
        var method: java.lang.reflect.Method? = null
        while (search != null && method == null) {
            method = runCatching { search!!.getDeclaredMethod("updateStates") }.getOrNull()
            search = search.superclass
        }
        val updateStates = method ?: return
        updateStates.apply { isAccessible = true }
        runCatching {
            module
                .hook(updateStates)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.hide_icons.container_states." + type.simpleName)
                .intercept { hookCall ->
                    val proceeded = hookCall.proceed()
                    (hookCall.thisObject as? android.view.ViewGroup)?.let { container ->
                        if (isMainStatusBar(container)) {
                            runCatching {
                                captureBaseTranslations(container)
                                applyShiftsTo(container)
                            }
                        }
                    }
                    proceeded
                }
        }.onSuccess {
            layoutShiftHooked = true
            ModuleLog.debug { "HIDE_ICON_SHIFT_STATES_OK" }
        }.onFailure { ModuleLog.warn("HIDE_ICON_SHIFT_STATES_FAILED", it) }
    }

    /**
     * 记录宿主布局给的基准 translationX（每次 onLayout 都刷新）。
     *
     * 不可直接保存 child.translationX：其可能已包含上一轮补位（宿主 layout 不重置
     * translationX），用作基准会逐轮翻倍。以 IconShiftBase 区分
     * 「模块侧写入值」与「宿主写入值」。
     */
    private fun captureBaseTranslations(group: android.view.ViewGroup) {
        for (index in 0 until group.childCount) {
            val child = group.getChildAt(index)
            if (child.visibility == View.GONE) continue
            val current = child.translationX
            baseTranslations[child] =
                IconShiftBase.resolve(
                    current = current,
                    lastWritten = appliedTargets[child],
                    storedBase = baseTranslations[child],
                )
        }
    }

    /**
     * 容器第一次进入补位路径（或宿主重建子视图）时补齐缺失的基准。
     *
     * 仅填充空值，不覆盖 onLayout / updateStates 采集的基准：宿主会修改 translationX 执行
     * 入场动画，将动画中间值当作基准会使补位偏差累积。未挂钩的设备依靠此处
     * 首次 apply 取得槽位值，至少可补一次。
     */
    private fun ensureBaseTranslations(group: android.view.ViewGroup) {
        for (index in 0 until group.childCount) {
            val child = group.getChildAt(index)
            if (child.visibility == View.GONE) continue
            if (baseTranslations.containsKey(child)) continue
            baseTranslations[child] = child.translationX
        }
    }

    /**
     * 清零补位并让宿主重算槽位。
     *
     * ColorOS 的 StatusIconContainer 以 translationX 表示槽位，重排后旧值会残留于
     * 子视图上；先清零再调用一次 updateStates()，宿主按当前图标集合重新分配槽位，
     * updateStates 钩子随即按新基准补位。等同于「下拉一次状态栏」的手工修复。
     */
    private fun resetHostSlots(group: android.view.ViewGroup) {
        for (index in 0 until group.childCount) {
            val child = group.getChildAt(index)
            child.translationX = 0f
            appliedTargets.remove(child)
        }
        runCatching {
            var type: Class<*>? = group.javaClass
            var method: java.lang.reflect.Method? = null
            while (type != null && method == null) {
                method = runCatching { type!!.getDeclaredMethod("updateStates") }.getOrNull()
                type = type.superclass
            }
            if (method != null) {
                method.apply { isAccessible = true }
                method.invoke(group)
            }
        }.onFailure { ModuleLog.warn("HIDE_ICON_SHIFT_RESET_FAILED", it) }
        group.requestLayout()
        (group.parent as? View)?.requestLayout()
    }

    /**
     * 解锁后宿主可能只改写槽位 translationX 而宽度签名不变：作废旧基准与补位记录，
     * 刷新签名并强制重算一次宿主槽位，随后重新采集基准。
     */
    fun resetAfterUnlock() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            owner.handler.post { runCatching { resetAfterUnlock() } }
            return
        }
        val groups =
            synchronized(iconContainers) {
                iconContainers.keys.filterIsInstance<android.view.ViewGroup>()
            }.filter { isMainStatusBar(it) }
        if (groups.isEmpty()) return
        synchronized(baseTranslations) { baseTranslations.clear() }
        synchronized(appliedTargets) { appliedTargets.clear() }
        for (group in groups) {
            lastGroupSignature = groupSignature(group)
            resetHostSlots(group)
            captureBaseTranslations(group)
        }
        ModuleLog.debug(ModuleLog.TAG) {
            "HIDE_ICON_SHIFT_UNLOCK_RESET_w" + groups.first().width +
                "_n" + groups.first().childCount
        }
    }

    /**
     * 诊断：宿主重排时把容器几何拆成摘要 + 每个可见子视图一行。
     *
     * 原来整行拼接会超过单行 600 字符上限被截断（19 个子视图里 15 个还是 GONE）；
     * 现在 GONE 只计数，可见子视图逐行输出，并带上各自的绘制键。
     */
    private fun logGroupLayout(group: android.view.ViewGroup) {
        var visible = 0
        var gone = 0
        val children = StringBuilder()
        for (index in 0 until group.childCount) {
            val child = group.getChildAt(index)
            if (child.visibility == View.GONE) {
                gone++
                continue
            }
            visible++
            children.append("HIDE_ICON_LAYOUT_C_").append(index).append('_')
                .append(child.javaClass.simpleName).append("_v").append(child.visibility)
                .append("_l").append(child.left)
                .append("_tx").append(child.translationX.toInt())
                .append("_w").append(child.width)
                .append("_k").append(owner.drawKeyOf(child) ?: "-")
                .append('\n')
        }
        ModuleLog.debug(ModuleLog.TAG) {
            "HIDE_ICON_LAYOUT_w" + group.width + "_n" + group.childCount +
                "_vis" + visible + "_gone" + gone
        }
        for (line in children.toString().split('\n')) {
            if (line.isNotEmpty()) ModuleLog.debug(ModuleLog.TAG) { line }
        }
    }

    /**
     * 可见子视图的宽度签名：数量或任一宽度变化即视为宿主重排过。
     *
     * 容器宽度亦须计入：录屏/投放等隐私指示出现时，宿主常将整排槽位整体
     * 平移、各子视图宽度不变（签名不变 → 不重算 → 网速固定在旧位置，
     * 表现为「跑到电池后面」）。容器宽度变化同样表明重排，必须重算。
     */
    private fun groupSignature(group: android.view.ViewGroup): String {
        val builder = StringBuilder("w").append(group.width).append('|')
        for (index in 0 until group.childCount) {
            val child = group.getChildAt(index)
            if (child.visibility == View.GONE) continue
            builder.append(child.width).append(',')
        }
        return builder.toString()
    }

    /** 补位：按基准位置 + 空档宽度重算，每次 apply 都跑，开关切换立刻生效/还原。 */
    private fun applyShiftsTo(group: android.view.ViewGroup): Boolean {
        // 无隐藏图标且上一轮无补位：不修改 translationX，
        // 避免与宿主的图标入场动画争用属性。
        if (!owner.isHidingAnything() && !shiftActive) return false
        val layoutSignature = groupSignature(group)
        if (layoutSignature != lastGroupSignature) {
            lastGroupSignature = layoutSignature
            logGroupLayout(group)
            // 宿主刚重排：先清零补位、由宿主通过 updateStates() 重算槽位，
            // 再按新槽位补位。直接还原到旧基准会使定位图标所在格计算错误
            // （日志显示：重启 SystemUI 后首次定位出现叠位）。
            resetHostSlots(group)
            return false
        }
        ensureBaseTranslations(group)
        val factor = if (owner.isHidingAnything()) 1f - owner.revealProgress() else 0f
        var anyShift = false
        var changed = false
        var cancelled = 0
        if (VerboseLog.enabled && group.width > 0 && group.childCount > 0 &&
            shiftDumped.put(group, true) == null
        ) {
            runCatching { dumpShift(group) }
        }
        // 宿主动过某一格（重排/入场动画）就以宿主为准，见 syncBaseWithHost。
        val rebased = syncBaseWithHost(group)
        val holes = ArrayList<StatusIconShiftGeometry.Hole>()
        val holeSummary = StringBuilder()
        if (factor > 0.01f) {
            for (index in 0 until group.childCount) {
                val child = group.getChildAt(index)
                if (child.visibility == View.GONE || child.width <= 0) continue
                // 动画中的格子位置仍为中间值，不可作为空档依据。
                if (hostAnimating(child, group)) continue
                val key = owner.drawKeyOf(child) ?: continue
                if (!owner.selectedForHide(key)) continue
                val base = baseTranslations[child] ?: child.translationX
                holes.add(StatusIconShiftGeometry.Hole(base, child.width.toFloat()))
                // 空档摘要（key:宽@基准），诊断里直接看出补位为谁让位。
                if (holeSummary.length < 160) {
                    if (holeSummary.isNotEmpty()) holeSummary.append(',')
                    holeSummary.append(key).append(':').append(child.width).append('@')
                        .append(base.toInt())
                }
            }
        }
        for (index in 0 until group.childCount) {
            val child = group.getChildAt(index)
            if (child.visibility == View.GONE) continue
            // 宿主正在移动该格：本拍不写入，待其落位后下一拍按新基准补位。
            // 写入会使宿主动画中断在中途，位置停在旧槽位。
            if (hostAnimating(child, group)) continue
            val base = baseTranslations[child] ?: continue
            var shift = 0f
            if (holes.isNotEmpty()) {
                // 被隐藏的格子自身不补位。
                val isSelected = owner.drawKeyOf(child)?.let { owner.selectedForHide(it) } == true
                shift = StatusIconShiftGeometry.shiftFor(base, isSelected, holes)
            }
            val target = base + shift * factor
            if (kotlin.math.abs(target - base) > 0.5f) anyShift = true
            if (kotlin.math.abs(child.translationX - target) > 0.5f) {
                // 宿主在 updateStates 中会对 translationX 启动 200ms 属性动画；
                // 动画的下一帧会将刚写入的补位覆盖回槽位，表现为「先空一格、
                // 稍后才收回」。写入补位前先取消该 X 动画，使补位保持。
                if (cancelTranslationXAnimation(child, group)) cancelled++
                child.translationX = target
                changed = true
            }
            // 记录「这一轮写入了多少」：下一次 onLayout 靠它把宿主基准和补位分开。
            appliedTargets[child] = target
        }
        if (changed) {
            // translationX 变化仅使子视图自身脏；无缝镜像帧读取父容器录制的
            // display list，因此此处显式标脏一次，保证下一帧按补位后的位置重录。
            group.invalidate()
            // reveal 动画期间 notifyPresentation() 每帧已标脏镜像帧，不重复 post；
            // 动画结束后的补位变化（宿主动画覆盖后重补）需额外标脏一次。
            if (!owner.revealAnimating()) scheduleShiftInvalidate()
        }
        val signature = "h" + holes.size + "_s" + (if (anyShift) 1 else 0) +
            "_c" + cancelled + "_r" + rebased + "_f" + (if (factor >= 0.999f) 1 else 0) +
            "_hl" + (if (holeSummary.isEmpty()) "-" else holeSummary.toString())
        if (signature != shiftApplySignature) {
            shiftApplySignature = signature
            ModuleLog.debug(ModuleLog.TAG) {
                "HIDE_ICON_SHIFT_APPLY_" + signature + "_w" + group.width +
                    "_n" + group.childCount
            }
        }
        return anyShift
    }

    /**
     * 宿主自己写过 translationX 时，把它当成新基准。
     *
     * 仅识别「非模块侧写入的值」：appliedTargets 记录上一轮写入的目标值；
     * 当前值与之相差超过半像素，说明该格已被宿主重排/动画移动。继续以旧基准 + 补位
     * 写入等于抹除宿主位移：录屏时隐私指示出现、整排槽位左移一段，
     * 网速会固定在旧位置，表现为「跑到电池后面」，须待下一次重排才恢复。
     *
     * @return 这一拍采纳了多少格宿主位移（诊断用，平时为 0）。
     */
    private fun syncBaseWithHost(group: android.view.ViewGroup): Int {
        var rebased = 0
        for (index in 0 until group.childCount) {
            val child = group.getChildAt(index)
            if (child.visibility == View.GONE) continue
            // 动画中的值是中间态，采纳了会停在半途（动画结束后没人再来纠正）。
            if (hostAnimating(child, group)) continue
            val current = child.translationX
            val written = appliedTargets[child]
            if (written == null) {
                // 没写过（复位后第一拍 / 动画刚结束）：当前值就是宿主槽位。
                val base = baseTranslations[child]
                if (base == null || kotlin.math.abs(current - base) > 0.5f) {
                    baseTranslations[child] = current
                    rebased++
                }
                continue
            }
            if (kotlin.math.abs(current - written) <= 0.5f) continue
            baseTranslations[child] = current
            appliedTargets.remove(child)
            rebased++
        }
        return rebased
    }

    /** 宿主正在对这一格做 translationX 动画：这一拍不写，等它落位。 */
    private fun hostAnimating(child: View, group: android.view.ViewGroup): Boolean {
        val tag = translationXAnimatorTag(group)
        if (tag == 0) return false
        val animator =
            runCatching { child.getTag(tag) as? android.animation.Animator }.getOrNull()
                ?: return false
        return runCatching { animator.isRunning }.getOrDefault(false)
    }

    /** 取 SystemUI 的 translation_x_animator_tag；取不到时不做任何事。 */
    private fun translationXAnimatorTag(group: android.view.ViewGroup): Int {
        if (!translationXTagResolved) {
            translationXTagResolved = true
            translationXTagId = runCatching {
                group.resources.getIdentifier(
                    "translation_x_animator_tag",
                    "id",
                    KnownPackages.SYSTEM_UI,
                )
            }.getOrDefault(0)
        }
        return translationXTagId
    }

    /** 取消宿主正在跑的 translationX 属性动画；返回是否真的取消了一条。 */
    private fun cancelTranslationXAnimation(
        view: View,
        group: android.view.ViewGroup,
    ): Boolean {
        val tag = translationXAnimatorTag(group)
        if (tag == 0) return false
        val animator = runCatching {
            view.getTag(tag) as? android.animation.Animator
        }.getOrNull() ?: return false
        val cancelled = runCatching {
            animator.cancel()
            true
        }.getOrDefault(false)
        if (cancelled && !shiftCancelLogged) {
            shiftCancelLogged = true
            ModuleLog.info("HIDE_ICON_SHIFT_CANCEL_X")
        }
        return cancelled
    }

    /** 补位变化后把镜像帧标脏一次；同一轮主线程循环内合并。 */
    private fun scheduleShiftInvalidate() {
        if (shiftInvalidatePosted) return
        shiftInvalidatePosted = true
        owner.handler.post {
            shiftInvalidatePosted = false
            runCatching { owner.requestPresentationInvalidate() }
        }
    }

    /** 一次性输出容器与子视图几何，用来核对补位基准（l=宿主 left，x=含 translationX）。 */
    private fun dumpShift(group: android.view.ViewGroup) {
        if (!VerboseLog.enabled) return
        val loc = IntArray(2)
        runCatching { group.getLocationOnScreen(loc) }
        // raw：绕过 ModuleLog.info 的 stableKey 去重（"_l0" 会使多个容器 key 冲突）；
        // 每个容器仅输出一次，不会刷屏。
        var visibleChildren = 0
        for (index in 0 until group.childCount) {
            if (group.getChildAt(index).visibility != View.GONE) visibleChildren++
        }
        ModuleLog.raw(
            android.util.Log.INFO,
            "HIDE_ICON_SHIFT_PARENT_w" + group.width + "_n" + group.childCount +
                "_vis" + visibleChildren + "_" +
                group.javaClass.simpleName + "_l" + group.left +
                "_x" + group.x.toInt() +
                "_scr" + loc[0] + "," + loc[1],
            null,
        )
        for (index in 0 until group.childCount) {
            val child = group.getChildAt(index)
            // GONE 子视图不参与布局与补位，不再逐行输出（原来 23 行里 15 行是 GONE）。
            if (child.visibility == View.GONE) continue
            ModuleLog.raw(
                android.util.Log.INFO,
                "HIDE_ICON_SHIFT_CHILD_" + index + "_" + child.javaClass.simpleName +
                    "_l" + child.left + "_x" + child.x.toInt() + "_w" + child.width +
                    "_tx" + child.translationX.toInt() +
                    "_b" + (baseTranslations[child] ?: -1f).toInt() +
                    "_v" + child.visibility + "_k" + (owner.drawKeyOf(child) ?: "-"),
                null,
            )
        }
        val id = group.rootView.resources.getIdentifier("battery", "id", KnownPackages.SYSTEM_UI)
        if (id != 0) {
            val battery = runCatching { group.rootView.findViewById<View>(id) }.getOrNull()
            if (battery != null) {
                val batteryLoc = IntArray(2)
                runCatching { battery.getLocationOnScreen(batteryLoc) }
                ModuleLog.raw(
                    android.util.Log.INFO,
                    "HIDE_ICON_SHIFT_BATTERY_l" + battery.left + "_x" + battery.x.toInt() +
                        "_w" + battery.width + "_scr" + batteryLoc[0] + "," + batteryLoc[1],
                    null,
                )
            }
        }
    }

    /** 对所有主状态栏图标容器补位；返回是否有格子停在补位后的位置。 */
    fun applyShifts() {
        var any = false
        for (container in synchronized(iconContainers) { ArrayList(iconContainers.keys) }) {
            val group = container as? android.view.ViewGroup ?: continue
            if (!group.rootView.javaClass.name.contains("StatusBarWindowView")) continue
            if (runCatching { applyShiftsTo(group) }.getOrDefault(false)) any = true
        }
        shiftActive = any
    }
}

/**
 * 隐藏图标的视图树诊断：仅在诊断模式开启时输出，用于确认图标的实际绘制者。
 *
 * 输出一次状态栏视图树与图标区两层子视图，每个进程只执行一次，不参与隐藏与补位。
 */
internal class StatusIconTreeDiagnostics(
    private val handler: Handler,
    private val owner: StatusIconHider,
) {
    /** 一次性视图树诊断：仅在首次调度后执行一次，用于确认图标的实际绘制者。 */
    private val treeDumped = AtomicBoolean()

    /** 本轮调度周期内已重试的次数：根未就绪或尚未遍历到匹配节点时有上限地重新排队。 */
    private var attempts = 0

    /** 诊断模式重新开启或需要重新输出：允许再调度一次（每次诊断会话一份）。 */
    fun rearm() {
        attempts = 0
        treeDumped.set(false)
    }

    /**
     * 延迟 6 秒输出一次状态栏视图树（只输出图标相关节点，最多 70 行），随后输出图标区两层子视图。
     *
     * 根未附着/未布局，或本次没有遍历到任何匹配节点（进程启动初期状态栏还没建好）时不消耗一次性标记：
     * 按 [StatusIconTreeDumpRules] 有上限地重新排队，避免启动期的 TREE/AREA 因一次空跑或丢批而永久缺失。
     */
    fun scheduleTreeDump(root: View) {
        // 一次性视图树诊断仅在诊断模式开启时调度。
        if (!VerboseLog.enabled) return
        if (!treeDumped.compareAndSet(false, true)) return
        attempts = 0
        handler.postDelayed(
            object : Runnable {
                override fun run() {
                    runCatching {
                        if (!VerboseLog.enabled) {
                            // 诊断关闭：让下次开启后还能重新调度。
                            rearm()
                            return@runCatching
                        }
                        val attached = root.isAttachedToWindow && root.width > 0
                        val lines = ArrayList<String>()
                        if (attached) walkTree(root, 0, lines, intArrayOf(0))
                        if (
                            io.github.hoerire.free.logic.icon.StatusIconTreeDumpRules.shouldRetry(
                                attached,
                                lines.size,
                                attempts,
                            )
                        ) {
                            attempts++
                            handler.postDelayed(this, TREE_DUMP_DELAY_MS)
                            return@runCatching
                        }
                        if (lines.isEmpty()) {
                            // 超过重试上限仍无匹配节点：放弃本轮，下次容器重建/诊断开启再试。
                            rearm()
                            return@runCatching
                        }
                        attempts = 0
                        // raw：绕过 ModuleLog.info 的 stableKey 去重（HIDE_ICON_TREE_ 会被截到
                        // 第一个数字之前，整棵树只留一行）。
                        for (line in lines.take(70)) ModuleLog.raw(android.util.Log.INFO, line, null)
                        dumpIconArea(root)
                    }
                }
            },
            TREE_DUMP_DELAY_MS,
        )
    }

    private companion object {
        const val TREE_DUMP_DELAY_MS = 6000L
    }

    /**
     * 一次性输出状态栏右侧图标区（StatusIconContainer）的两层子视图：
     * 类名 / id / 可见性 / x / 宽 / TextView 文本，用于定位堆叠模式下制式文字与
     * 上下行指示器的挂载视图。
     */
    private fun dumpIconArea(root: View) {
        if (!VerboseLog.enabled) return
        val queue = ArrayDeque<View>()
        queue.add(root)
        var container: View? = null
        var visited = 0
        while (queue.isNotEmpty() && visited < 800) {
            val view = queue.removeFirst()
            visited++
            if (view is android.view.ViewGroup &&
                view.javaClass.name.contains("StatusIconContainer")
            ) {
                container = view
                break
            }
            if (view is android.view.ViewGroup) {
                for (index in 0 until view.childCount) queue.add(view.getChildAt(index))
            }
        }
        val group = container as? android.view.ViewGroup ?: return
        ModuleLog.raw(
            android.util.Log.INFO,
            "HIDE_ICON_AREA_" + group.javaClass.simpleName + "_n" + group.childCount,
            null,
        )
        for (index in 0 until group.childCount) {
            val child = group.getChildAt(index)
            logAreaView(child, index.toString() + "_")
            if (child is android.view.ViewGroup) {
                for (nested in 0 until child.childCount) {
                    logAreaView(child.getChildAt(nested), index.toString() + "." + nested + "_")
                }
            }
        }
    }

    private fun logAreaView(view: View, prefix: String) {
        val id = idNameOf(view)
        val text = (view as? android.widget.TextView)?.text?.toString()?.take(12)
        ModuleLog.raw(
            android.util.Log.INFO,
            "HIDE_ICON_AREA_" + prefix + view.javaClass.simpleName + "_" + (id ?: "-") +
                "_v" + view.visibility + "_x" + view.x.toInt() + "_w" + view.width +
                (if (text.isNullOrEmpty()) "" else "_t" + text),
            null,
        )
    }

    private fun walkTree(view: View, depth: Int, out: MutableList<String>, visited: IntArray) {
        if (out.size >= 80 || visited[0] >= 600) return
        visited[0]++
        val name = view.javaClass.simpleName
        val slot =
            if (view.javaClass.name.contains("StatusBarIconView")) {
                runCatching { view.javaClass.getMethod("getSlot").invoke(view) as? String }
                    .getOrNull()
            } else {
                null
            }
        if (slot != null ||
            name.contains("Icon") ||
            name.contains("Clock") ||
            name.contains("Battery") ||
            name.contains("Mobile") ||
            name.contains("Signal") ||
            name.contains("FakeFrame") ||
            name.contains("Compose") ||
            name.contains("Speed")
        ) {
            // 附带归属分支与绘制键：NONE / k- 一眼可辨（蜂窝 Modern 外层未登记时为 NONE / -）。
            val branch = StatusIconSlotMatch.captureBranch(view.javaClass.name)
            val drawKey = owner.drawKeyOf(view) ?: "-"
            out.add(
                "HIDE_ICON_TREE_" + depth + "_" + name + "_" + (idNameOf(view) ?: "-") +
                    "_v" + view.visibility + "_" + (slot ?: "-") +
                    "_b" + branch.name + "_k" + drawKey,
            )
        }
        if (view is android.view.ViewGroup) {
            for (index in 0 until view.childCount) {
                walkTree(view.getChildAt(index), depth + 1, out, visited)
            }
        }
    }

    /** 资源 id 名；没有 id 或取不到名字时返回 null。 */
    private fun idNameOf(view: View): String? =
        if (view.id == View.NO_ID) {
            null
        } else {
            runCatching { view.resources.getResourceEntryName(view.id) }.getOrNull()
        }
}

/**
 * 隐藏图标中网络相关图标的宿主侧钩子：网络制式文字（Compose）与上下行箭头。
 *
 * - [hookNetworkType]、[hookActivityDrawables]、[hookStackedActivity] 在宿主生成内容时兜底：
 *   未勾「信号」而单独勾选「网络制式」「网络指示」时，让宿主自身不再产出对应内容；
 * - [hookComposeNetworkText] 建立制式文字的 alpha 状态，[applyComposeState] 每拍写入当前显现程度。
 */
internal class StatusIconNetworkHook(
    private val module: XposedModule,
    private val owner: StatusIconHider,
) {
    /** 制式文字的 Compose alpha 状态（snapshot state，写值会触发读取它的图层重放）。 */
    @Volatile
    private var typeAlphaState: Any? = null
    private var typeAlphaGet: java.lang.reflect.Method? = null
    private var typeAlphaSet: java.lang.reflect.Method? = null

    /**
     * 上下行箭头的可见性状态（snapshot state）。
     * 在 VM getter 中读取：该读取发生在 Compose 组合内，会被记录为依赖；
     * 写值即可触发重组，箭头才会随收起 / 下拉变化，而非停留在组合时的状态。
     */
    @Volatile
    private var activityVisibleState: Any? = null
    private var activityVisibleGet: java.lang.reflect.Method? = null
    private var activityVisibleSet: java.lang.reflect.Method? = null

    /**
     * 网络制式（5G/4G 文字）：单独勾「网络制式」时把 getNetworkTypeTextInfo 置空（组合期兜底）。
     * 勾选「信号」时完全放行，整组隐藏由信号包装负责。
     */
    internal fun hookNetworkType(classLoader: ClassLoader) {
        val type =
            runCatching {
                classLoader.loadClass(
                    "com.oplus.systemui.statusbar.pipeline.ui.viewmodel" +
                        ".OplusStackedMobileIconViewModelImpl",
                )
            }.getOrNull() ?: return
        val method = runCatching { type.getMethod("getNetworkTypeTextInfo") }.getOrNull() ?: return
        method.apply { isAccessible = true }
        var logged = false
        module
            .hook(method)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId("free.hide_icons.type")
            .intercept { hookCall ->
                val proceeded = hookCall.proceed()
                val hide =
                    !owner.selectedForHide(StatusIconOption.Signal.key) &&
                        owner.shouldHide(StatusIconOption.NetworkType.key)
                if (proceeded == null || !hide) {
                    proceeded
                } else {
                    if (!logged) {
                        logged = true
                        ModuleLog.info("HIDE_ICON_TYPE_applied")
                    }
                    null
                }
            }
    }

    /** 网络指示（上/下活动箭头）：加载期换透明图（组合 / 加载期兜底）。 */
    internal fun hookActivityDrawables() {
        val resources = android.content.res.Resources::class.java
        val targets =
            runCatching {
                listOf(
                    resources.getDeclaredMethod(
                        "getDrawableForDensity",
                        Int::class.javaPrimitiveType,
                        Int::class.javaPrimitiveType,
                        android.content.res.Resources.Theme::class.java,
                    ),
                    resources.getDeclaredMethod(
                        "getDrawable",
                        Int::class.javaPrimitiveType,
                        android.content.res.Resources.Theme::class.java,
                    ),
                )
            }.getOrNull() ?: return
        var logged = false
        for (method in targets) {
            method.apply { isAccessible = true }
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.hide_icons.activity")
                .intercept { hookCall ->
                    if (owner.selectedForHide(StatusIconOption.Signal.key)) {
                        return@intercept hookCall.proceed()
                    }
                    if (!owner.shouldHide(StatusIconOption.NetworkActivity.key)) {
                        return@intercept hookCall.proceed()
                    }
                    val id = hookCall.args?.getOrNull(0) as? Int
                    if (id == null || id == 0) return@intercept hookCall.proceed()
                    val res = hookCall.thisObject as? android.content.res.Resources
                        ?: return@intercept hookCall.proceed()
                    val empty =
                        runCatching {
                            if (res.getResourcePackageName(id) != KnownPackages.SYSTEM_UI) {
                                null
                            } else {
                                val name = res.getResourceEntryName(id)
                                if (name.contains("activity") && name.contains("inout")) {
                                    android.graphics.drawable.ColorDrawable(
                                        android.graphics.Color.TRANSPARENT,
                                    )
                                } else {
                                    null
                                }
                            }
                        }.getOrNull()
                    if (empty == null) {
                        hookCall.proceed()
                    } else {
                        if (!logged) {
                            logged = true
                            ModuleLog.info("HIDE_ICON_ACTIVITY_applied")
                        }
                        empty
                    }
                }
        }
    }

    /** 在宿主侧创建 Compose snapshot state；返回 [state, getValue, setValue]，任一环节缺失返回 null。 */
    private fun createHostState(classLoader: ClassLoader, initial: Any): Array<Any?>? {
        val runtime =
            runCatching { classLoader.loadClass("androidx.compose.runtime.SnapshotStateKt") }
                .getOrNull() ?: return null
        val mutableStateType =
            runCatching { classLoader.loadClass("androidx.compose.runtime.MutableState") }
                .getOrNull() ?: return null
        val state =
            runCatching {
                val direct =
                    runtime.methods.firstOrNull {
                        it.name == "mutableStateOf" && it.parameterCount == 2
                    }
                if (direct != null) {
                    val policy = runtime.getMethod("structuralEqualityPolicy").invoke(null)
                    direct.invoke(null, initial, policy)
                } else {
                    val withDefault =
                        runtime.methods.firstOrNull {
                            it.name == "mutableStateOf" + '$' + "default" &&
                                it.parameterCount == 4
                        } ?: return null
                    withDefault.invoke(null, initial, null, 2, null)
                }
            }.getOrNull() ?: return null
        val get = runCatching { mutableStateType.getMethod("getValue") }.getOrNull() ?: return null
        val set =
            runCatching { mutableStateType.getMethod("setValue", Any::class.java) }.getOrNull()
                ?: return null
        return arrayOf(state, get, set)
    }

    /**
     * 合并（堆叠）布局的制式文字。
     *
     * hook `NetworkTypeText` / `TigoFiveGNetworkTypeText` 的 Modifier 参数（下标 3），
     * 追加一个 graphicsLayer；alpha 读取宿主侧 snapshot state，每 200ms 写入一次
     * drawReveal(NetworkType)。写入 snapshot state 会触发读取它的图层重放，
     * 无需整棵 Compose 重组，也不会出现「图层停住不恢复」。
     */
    internal fun hookComposeNetworkText(classLoader: ClassLoader) {
        val modifierType =
            runCatching { classLoader.loadClass("androidx.compose.ui.Modifier") }.getOrNull()
                ?: return
        val runtime =
            runCatching { classLoader.loadClass("androidx.compose.runtime.SnapshotStateKt") }
                .getOrNull() ?: return
        val mutableStateType =
            runCatching { classLoader.loadClass("androidx.compose.runtime.MutableState") }
                .getOrNull() ?: return
        val state =
            runCatching {
                val direct =
                    runtime.methods.firstOrNull {
                        it.name == "mutableStateOf" && it.parameterCount == 2
                    }
                if (direct != null) {
                    val policy = runtime.getMethod("structuralEqualityPolicy").invoke(null)
                    direct.invoke(null, 1f, policy)
                } else {
                    val withDefault =
                        runtime.methods.firstOrNull {
                            it.name == "mutableStateOf" + '$' + "default" &&
                                it.parameterCount == 4
                        } ?: return
                    withDefault.invoke(null, 1f, null, 2, null)
                }
            }.getOrNull() ?: return
        val getValue =
            runCatching { mutableStateType.getMethod("getValue") }.getOrNull() ?: return
        val setValue =
            runCatching { mutableStateType.getMethod("setValue", Any::class.java) }
                .getOrNull() ?: return
        val gfxType =
            runCatching {
                classLoader.loadClass("androidx.compose.ui.graphics.GraphicsLayerModifierKt")
            }.getOrNull() ?: return
        val scopeType =
            runCatching {
                classLoader.loadClass("androidx.compose.ui.graphics.GraphicsLayerScope")
            }.getOrNull() ?: return
        val functionType =
            runCatching { classLoader.loadClass("kotlin.jvm.functions.Function1") }.getOrNull()
                ?: return
        val graphicsLayer =
            runCatching {
                gfxType.declaredMethods.firstOrNull { method ->
                    method.name == "graphicsLayer" && method.parameterCount == 2 &&
                        method.parameterTypes[0] == modifierType &&
                        method.parameterTypes[1] == functionType
                }
            }.getOrNull() ?: return
        val setAlpha =
            runCatching { scopeType.getMethod("setAlpha", Float::class.javaPrimitiveType) }
                .getOrNull() ?: return
        val block =
            java.lang.reflect.Proxy.newProxyInstance(
                functionType.classLoader,
                arrayOf(functionType),
            ) { proxy, method, args ->
                when (method.name) {
                    "invoke" -> {
                        val scope = args?.getOrNull(0)
                        if (scope != null) {
                            val alpha =
                                runCatching { getValue.invoke(state) as? Float }.getOrNull() ?: 1f
                            runCatching { setAlpha.invoke(scope, alpha) }
                        }
                        null
                    }
                    "getArity" -> 1
                    "hashCode" -> System.identityHashCode(proxy)
                    "equals" -> proxy === args?.getOrNull(0)
                    "toString" -> "FreeTypeAlpha"
                    else -> null
                }
            }
        graphicsLayer.apply { isAccessible = true }
        var installed = 0
        for (className in COMPOSE_TYPE_TEXT_CLASSES) {
            val type = runCatching { classLoader.loadClass(className) }.getOrNull() ?: continue
            for (method in type.declaredMethods) {
                if (!method.name.startsWith("NetworkTypeText") &&
                    !method.name.startsWith("TigoFiveGNetworkTypeText")
                ) continue
                val params = method.parameterTypes
                if (params.size <= 3 || params[3] != modifierType) continue
                method.apply { isAccessible = true }
                runCatching {
                    module
                        .hook(method)
                        .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                        .setId("free.hide_icons.compose_type")
                        .intercept { hookCall ->
                            val args = hookCall.args ?: return@intercept hookCall.proceed()
                            val original = args.getOrNull(3) ?: return@intercept hookCall.proceed()
                            val wrapped =
                                runCatching { graphicsLayer.invoke(null, original, block) }
                                    .getOrNull() ?: return@intercept hookCall.proceed()
                            val next = ArrayList<Any?>(args)
                            next[3] = wrapped
                            hookCall.proceed(next.toTypedArray())
                        }
                }.onSuccess { installed++ }
                    .onFailure { ModuleLog.warn("HIDE_ICON_COMPOSE_TYPE_HOOK_FAILED", it) }
            }
        }
        typeAlphaState = state
        typeAlphaGet = getValue
        typeAlphaSet = setValue
        if (installed > 0) ModuleLog.info("HIDE_ICON_COMPOSE_TYPE_HOOKED_" + installed)
    }

    /**
     * 合并布局的上下行箭头：可见性由 VM 的 activity*Visible 布尔控制，
     * 单独勾选「网络指示」时使其返回 false（宿主自身不再绘制箭头容器）。
     */
    internal fun hookStackedActivity(classLoader: ClassLoader) {
        // 布尔 snapshot state：在 getter 里读 → 组合期记录依赖；写值 → 触发重组。
        val created = createHostState(classLoader, true)
        if (created != null) {
            activityVisibleState = created[0]
            activityVisibleGet = created[1] as? java.lang.reflect.Method
            activityVisibleSet = created[2] as? java.lang.reflect.Method
        }
        var installed = 0
        for (className in STACKED_ACTIVITY_CLASSES) {
            val type = runCatching { classLoader.loadClass(className) }.getOrNull() ?: continue
            for (methodName in ACTIVITY_VISIBLE_METHODS) {
                val method = runCatching { type.getMethod(methodName) }.getOrNull() ?: continue
                // 仅接管返回布尔的方法。CellularIconViewModel 的同名 getter 返回
                // kotlinx.coroutines.flow.Flow（已通过反编译核对），强行将返回值改为 false
                // 会在 LSPosed 桥接层抛 ClassCastException（Return value's type ...
                // does not match the hooked method），直接导致宿主崩溃：
                // SystemUI 死亡后 KeyguardService 随之重启，keyguard 重新显示
                // （日志显示重启框架后首次解锁出现二次锁屏）。
                if (!isBooleanReturn(method)) {
                    ModuleLog.info(
                        "HIDE_ICON_STACKED_ACTIVITY_SKIP_" + type.simpleName + "_" +
                            methodName + "_" + method.returnType.simpleName,
                    )
                    continue
                }
                method.apply { isAccessible = true }
                runCatching {
                    module
                        .hook(method)
                        .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                        .setId("free.hide_icons.stacked_activity")
                        .intercept { hookCall ->
                            val real = hookCall.proceed()
                            val visible =
                                runCatching {
                                    activityVisibleGet?.invoke(activityVisibleState) as? Boolean
                                }.getOrNull() ?: true
                            if (visible) real else false
                        }
                }.onSuccess { installed++ }
                    .onFailure { ModuleLog.warn("HIDE_ICON_STACKED_ACTIVITY_HOOK_FAILED", it) }
            }
            // 合并布局真正画箭头的是 activityIndicatorIconResId 指向的图；置 0 让它画不出来。
            var searchClass: Class<*>? = type
            var foundIdMethod: java.lang.reflect.Method? = null
            while (searchClass != null && foundIdMethod == null) {
                foundIdMethod =
                    runCatching {
                        searchClass!!.declaredMethods.firstOrNull {
                            it.name == "getActivityIndicatorIconResId" && it.parameterCount == 0
                        }
                    }.getOrNull()
                searchClass = searchClass.superclass
            }
            val iconIdMethod = foundIdMethod
            if (iconIdMethod != null) {
                iconIdMethod.apply { isAccessible = true }
                runCatching {
                    module
                        .hook(iconIdMethod)
                        .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                        .setId("free.hide_icons.stacked_activity_id")
                        .intercept { hookCall ->
                            val visible =
                                runCatching {
                                    activityVisibleGet?.invoke(activityVisibleState) as? Boolean
                                }.getOrNull() ?: true
                            if (visible) hookCall.proceed() else 0
                        }
                }.onSuccess { installed++ }
                    .onFailure { ModuleLog.warn("HIDE_ICON_STACKED_ACTIVITY_ID_FAILED", it) }
            }
        }
        if (installed > 0) ModuleLog.info("HIDE_ICON_STACKED_ACTIVITY_HOOKED_" + installed)
    }

    /** 方法返回值是 boolean / Boolean 才允许接管（强塞其它类型会让宿主崩溃）。 */
    private fun isBooleanReturn(method: java.lang.reflect.Method): Boolean {
        val returnType = method.returnType
        return returnType == Boolean::class.javaPrimitiveType ||
            returnType == java.lang.Boolean::class.java
    }

    /**
     * 每拍把当前显现程度写入两个 snapshot state（仅主状态栏执行）。
     *
     * 整组「信号」被隐藏时箭头固定写入 true（完全交给宿主），不随面板翻转：
     * 箭头容器宽度跟随该值（日志显示为 86 与 88 px 两种宽度）；面板每次展开 / 收起各改一次，
     * 图标容器就要多排一次版。收起时补位又被宿主对旧槽位的 200ms 动画阻挡，
     * 须待动画结束才补上，相邻图标表现为先停留原位、再一次性跳转。
     * 整组本身 alpha=0，箭头按宿主原生逻辑显示 / 隐藏即可，
     * 与 hookActivityDrawables / hookNetworkType 的「整组隐藏时不细分处理」一致。
     */
    internal fun applyComposeState() {
        // 合并布局制式文字的 Compose alpha（写 snapshot state，图层会自行重放）。
        runCatching {
            val state = typeAlphaState
            val setter = typeAlphaSet
            if (state != null && setter != null) {
                setter.invoke(state, owner.drawReveal(StatusIconOption.NetworkType.key))
            }
        }
        // 合并布局箭头：写入布尔 state，读取其 getter 会触发重组。
        runCatching {
            val state = activityVisibleState
            val setter = activityVisibleSet
            if (state != null && setter != null) {
                val visible =
                    if (owner.selectedForHide(StatusIconOption.Signal.key)) {
                        true
                    } else {
                        !owner.shouldHide(StatusIconOption.NetworkActivity.key)
                    }
                setter.invoke(state, visible)
            }
        }
    }

    private companion object {
        /** 合并（堆叠）布局里绘制制式文字的 composable 所在类（Modifier 在第 4 个参数）。 */
        val COMPOSE_TYPE_TEXT_CLASSES =
            listOf(
                "com.android.systemui.statusbar.pipeline.shared.ui.composable" +
                    ".OplusStackedMobileIconLayoutStrategyKt",
                "com.android.systemui.statusbar.pipeline.shared.ui.composable" +
                    ".TigoFiveGStackedMobileIconLayoutStrategyKt",
            )

        /** 控制上下行箭头可见性的 VM 实现。 */
        val STACKED_ACTIVITY_CLASSES =
            listOf(
                "com.android.systemui.statusbar.pipeline.mobile.ui.viewmodel" +
                    ".StackedMobileIconViewModelImpl",
                "com.android.systemui.statusbar.pipeline.mobile.ui.viewmodel" +
                    ".CellularIconViewModel",
                // 合并布局实际用的是 Oplus 的 VM 实现（NetworkTypeText / 箭头都读取它）。
                "com.oplus.systemui.statusbar.pipeline.ui.viewmodel" +
                    ".OplusStackedMobileIconViewModelImpl",
            )

        val ACTIVITY_VISIBLE_METHODS =
            listOf(
                "getActivityContainerVisible",
                "getActivityInVisible",
                "getActivityOutVisible",
            )
    }
}

/**
 * 网速刷新（系统相关）。
 *
 * 原厂网速不准的根因是「仅缩短了重发间隔，未修改差分窗口」：分母忽大忽小，
 * 瞬时抖动被放大，日志显示 1.2 KB/s 会显示为 7.00。此处不修改原厂定时器，
 * 而是接管**数值来源与刷新频率**：
 *
 * 1. 每秒读取 `/proc/net/dev`，**仅累加物理出口网卡**，按真实时间差计算 B/s；
 * 2. hook `NetworkSpeedIconState.getSpeedText()` 返回模块侧的值（原厂返回的即为字节/秒，
 *    单位换算、KB/s ↔ MB/s、小数位、显隐均交由原厂）；
 * 3. 每秒反射调用一次 `NetworkSpeedView.applyNetworkState(mState)`，使显示跟随真实值
 *    （原厂 4 秒才刷新一次 TextView，计算再快也看不出来）。
 *
 * 约束（见 ColorOS-SignalStack 的 CONSTRAINTS.md，均为已遇到的问题）：
 * - **不能使用 TrafficStats**：走 VPN/代理时同一份流量经 `tun0` 与 `wlan0` 被计算两次，日志显示翻倍；
 *   SystemUI 读不到 `/sys/class/net`，只能依赖 `/proc/net/dev` + 名字前缀区分接口；
 * - 多实例表**不能按 isAttachedToWindow() 淘汰**：通知中心/锁屏的实例收起时本已 detach，
 *   删除后系统再次展开不会重新驱动它（表现为通知中心网速不动）；此处使用 WeakHashMap 交由 GC；
 * - 原厂以负值表示「隐藏」，此类返回值必须原样放行；
 * - 某些重新挂载路径会将宽度计算为 0，仅 requestLayout 不足，须将 LayoutParams.width 固定回见过的最大值；
 * - 不向 StatusIconContainer 插入 View，不修改 gravity/padding，仅修改数值与宽度。
 *
 * 本 hook 不创建图标：原厂网速显示仍要用户在系统设置里打开，否则没有 View 可驱动。
 */
internal class NetSpeedRefreshHook(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
) {

    private val handler = Handler(Looper.getMainLooper())

    /** 开关（含模块总开关）。关闭时 hook 原样放行、ticker 停止。只在主线程写。 */
    @Volatile
    private var enabled = false

    /** 当前速率（B/s）。getSpeedText 在其它线程被调用时也能读到。 */
    @Volatile
    private var speedBps = 0L

    private var lastRx = 0L
    private var lastTx = 0L
    private var lastSampleMs = 0L

    /** 出现过的网速格。弱引用即可：不按 attached 淘汰，见类注释。 */
    private val views = WeakHashMap<View, Boolean>()

    /** 见过的网速格最大宽度（px）：宽度被算成 0 时用它钉回去。 */
    private var maxCellWidth = 0

    /**
     * 被固定过宽度（LayoutParams.width）的视图 → 原始宽度。
     *
     * 固定宽度用于修复「重新挂载后宽度计算为 0」；但原厂将网速设为隐藏时宽度本为 0，
     * 此时再固定回最大值会使状态栏**无法收回该格**（右侧留下空白）。隐藏态必须
     * 撤销固定，由宿主重新布局收回空档。
     */
    private val pinnedWidths = WeakHashMap<View, Int>()

    /** mState 字段与 applyNetworkState 方法的反射缓存（按类缓存，一次查找反复使用）。 */
    private val stateFields = HashMap<Class<*>, Cached<Field>>()
    /** 键是**视图类**，值是该视图上的 applyNetworkState。 */
    private val applyMethods = HashMap<Class<*>, Cached<Method>>()

    /** 键是 state 类：copy()、speedText 字段、visible 字段。 */
    private val copyMethods = HashMap<Class<*>, Cached<Method>>()
    private val speedFields = HashMap<Class<*>, Cached<Field>>()
    private val visibleFields = HashMap<Class<*>, Cached<Field>>()

    private var applyFailureLogged = false

    /** 上一轮刷新的耗时（毫秒）：和滚动停顿对时间戳用。 */
    private var tickCostMs = 0L
    private var noViewLogged = false

    /** 诊断节流：上次输出 NET_SPEED_TICK 的布局签名与时刻（速度变化不再每秒刷一行）。 */
    private var lastTickLogSignature = ""
    private var lastTickLogAt = 0L

    private val tick =
        object : Runnable {
            override fun run() {
                if (!enabled) return
                val started = SystemClock.uptimeMillis()
                runCatching {
                    if (sample()) repaint()
                }.onFailure {
                    ModuleLog.warn("NET_SPEED_TICK_FAILED", it)
                }
                tickCostMs = SystemClock.uptimeMillis() - started
                handler.postDelayed(this, INTERVAL_MS)
            }
        }

    fun install(classLoader: ClassLoader) {
        val stateClass =
            runCatching {
                Class.forName(STATE_CLASS, false, classLoader)
            }.getOrNull()
        if (stateClass == null) {
            // 类没加载到不算失败：其它厂商/版本没有这个类，功能保持关闭即可。
            ModuleLog.warn("NET_SPEED_HOOK_NO_CLASS")
            return
        }
        val getSpeedText =
            runCatching { stateClass.getDeclaredMethod("getSpeedText") }.getOrNull()
        if (getSpeedText == null) {
            ModuleLog.warn("NET_SPEED_HOOK_NO_GET")
            return
        }
        runCatching {
            module
                .hook(getSpeedText)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.systemui.netspeed.value")
                .intercept { hookCall ->
                    val proceeded = hookCall.proceed()
                    // proceed() 可能被其它 hook 改成 null：拿不到原值就原样放行。
                    val originalValue = proceeded as? Long
                    if (!enabled || originalValue == null || originalValue < 0L) {
                        // 原厂负值表示隐藏（无网络/数据关闭），此类值不可覆盖。
                        proceeded
                    } else {
                        speedBps
                    }
                }
        }.onSuccess {
            ModuleLog.info("NET_SPEED_HOOK_INSTALLED_1")
        }.onFailure {
            ModuleLog.warn("NET_SPEED_HOOK_INSTALL_FAILED", it)
        }

        installApplyHook(classLoader)

        // 初始状态与后续变更都走同一个入口：快照里的 effective 已经包含模块总开关。
        configuration.observe { snapshot -> dispatchActive(snapshot.netSpeedRefreshEffective) }
    }

    /**
     * hook NetworkSpeedView.applyNetworkState(state)，把入参换成「带模块速率的新 state」。
     *
     * 必须更换对象的原因：原厂每次更新均 copy() 出新 state 再应用，
     * 对同一实例反复 apply 不产生可见变化（日志显示每秒均调用，画面仍为 4 秒一跳）。
     * 如此连原厂 4 秒一次的 apply 也会显示模块侧的值，不会出现两种数值互相覆盖。
     */
    private fun installApplyHook(classLoader: ClassLoader) {
        val viewClass =
            runCatching { Class.forName(VIEW_CLASS, false, classLoader) }.getOrNull()
        if (viewClass == null) {
            ModuleLog.warn("NET_SPEED_HOOK_NO_VIEW_CLASS")
            return
        }
        val method =
            runCatching {
                viewClass.declaredMethods.firstOrNull {
                    it.name == APPLY_METHOD && it.parameterCount == 1
                }
            }.getOrNull()
        if (method == null) {
            ModuleLog.warn("NET_SPEED_HOOK_NO_APPLY")
            return
        }
        runCatching {
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.systemui.netspeed.apply")
                .intercept { hookCall ->
                    // 原厂每 4 秒必对**真正在屏幕上的**实例调用 apply：
                    // 顺势登记该实例，比扫描 WindowManagerGlobal 可靠（日志显示扫到的均为影子实例）。
                    (hookCall.thisObject as? View)?.let { views[it] = true }
                    if (!enabled) return@intercept hookCall.proceed()
                    val state = hookCall.args?.getOrNull(0) ?: return@intercept hookCall.proceed()
                    val patched = patchedState(state) ?: return@intercept hookCall.proceed()
                    hookCall.proceed(arrayOf<Any?>(patched))
                }
        }.onSuccess {
            ModuleLog.info("NET_SPEED_APPLY_HOOK_INSTALLED_1")
        }.onFailure {
            ModuleLog.warn("NET_SPEED_APPLY_HOOK_FAILED", it)
        }
    }

    /**
     * 复制一份当前 state 并写入模块的速率；取不到就返回 null（原样放行）。
     *
     * 原厂以 visible=false / 负值表示隐藏，此类状态必须原样交由原厂处理，不得替换为模块侧的值。
     */
    private fun patchedState(state: Any): Any? =
        try {
            val stateClass = state.javaClass
            val visibleField =
                visibleFields.getOrPut(stateClass) {
                    Cached(findField(stateClass, VISIBLE_FIELD))
                }.value
            if (visibleField != null) {
                visibleField.apply { isAccessible = true }
                if (!visibleField.getBoolean(state)) return null
            }
            val speedField =
                speedFields.getOrPut(stateClass) {
                    Cached(findField(stateClass, SPEED_FIELD))
                }.value ?: return null
            speedField.apply { isAccessible = true }
            // 原厂负值表示隐藏（无网络/数据关闭），此类状态整份放行，不覆盖。
            if (speedField.getLong(state) < 0L) return null
            val copy =
                copyMethods.getOrPut(stateClass) {
                    Cached(findMethod(stateClass, COPY_METHOD, parameterCount = 0))
                }.value ?: return null
            copy.apply { isAccessible = true }
            val fresh = copy.invoke(state) ?: return null
            speedField.setLong(fresh, speedBps)
            fresh
        } catch (_: Throwable) {
            null
        }

    /** observe 可能来自任意线程（安装期在主线程，广播在接收线程），统一切回主线程。 */
    private fun dispatchActive(next: Boolean) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            setActive(next)
        } else {
            handler.post { setActive(next) }
        }
    }

    private fun setActive(next: Boolean) {
        if (next == enabled) return
        enabled = next
        handler.removeCallbacks(tick)
        if (!next) {
            // 关闭：立即停止覆盖，速度清零，还原固定过的宽度，由原厂 4 秒刷新重新接管。
            speedBps = 0L
            lastSampleMs = 0L
            restorePinnedWidths()
            return
        }
        // 开启：先建立基线（第一拍只记累计值），下一秒开始才有速率。
        lastSampleMs = 0L
        lastRx = 0L
        lastTx = 0L
        handler.post(tick)
    }

    // ==================== 采样 ====================

    /** @return 是否算出了新速率（建立基线的那一拍返回 false）。 */
    private fun sample(): Boolean {
        val timestamp = SystemClock.uptimeMillis()
        val bytes = readBytes()
        if (lastSampleMs == 0L) {
            lastRx = bytes[0]
            lastTx = bytes[1]
            lastSampleMs = timestamp
            speedBps = 0L
            return false
        }
        val elapsed = timestamp - lastSampleMs
        if (elapsed < MIN_SAMPLE_WINDOW_MS) return false
        var delta = (bytes[0] - lastRx) + (bytes[1] - lastTx)
        if (delta < 0L) delta = 0L // 计数器回绕按 0 处理
        speedBps = delta * 1000L / elapsed
        lastRx = bytes[0]
        lastTx = bytes[1]
        lastSampleMs = timestamp
        return true
    }

    /**
     * 读累计收发字节，只算物理出口接口。
     *
     * 不能使用 TrafficStats.getTotalRxBytes()：VPN/代理下同一份数据先经 tun0 再经 wlan0 被计算两次。
     * SystemUI 域读不到 /sys/class/net，只能按名字前缀判断。
     */
    private fun readBytes(): LongArray {
        var rx = 0L
        var tx = 0L
        runCatching {
            java.io.File(PROC_NET_DEV).bufferedReader().use { reader ->
                // 前两行是表头。
                reader.readLine()
                reader.readLine()
                while (true) {
                    val line = reader.readLine() ?: break
                    val colon = line.indexOf(':')
                    if (colon < 0) continue
                    val name = line.substring(0, colon).trim()
                    if (!NetSpeedRules.isPhysicalIface(name)) continue
                    val fields = line.substring(colon + 1).trim().split(WHITESPACE)
                    if (fields.size < 9) continue
                    rx += fields[0].toLongOrNull() ?: 0L
                    tx += fields[8].toLongOrNull() ?: 0L
                }
            }
        }
        return longArrayOf(rx, tx)
    }

    // ==================== 重绘 ====================

    private fun repaint() {
        scanViews(deep = false)
        var applied = applyAll()
        // 无可见实例 → 持有的均为旧实例：同一轮重新扫描并补一次，
        // 否则需等下一秒才显示，表现为「网速短暂消失」。
        if (visibleCount() == 0) {
            scanViews(deep = true)
            applied += applyAll()
        }
        if (applied == 0) {
            if (!noViewLogged) {
                noViewLogged = true
                // 不是错误：用户可能没在系统设置里打开网速显示（本功能不创建图标）。
                ModuleLog.debug(ModuleLog.TAG) { "NET_SPEED_NO_VIEW_n" + views.size }
            }
        } else {
            noViewLogged = false
        }
        // 布局相关字段变化或每 30 秒才输出一行：每秒 tick 的噪声（10 分钟数百行）会挤掉关键日志。
        val layoutSignature =
            "n" + views.size + "_a" + applied + "_sh" + visibleCount() +
                "_v" + views.keys.count { it.visibility == View.VISIBLE } +
                "_w" + maxCellWidth
        val now = android.os.SystemClock.uptimeMillis()
        if (layoutSignature != lastTickLogSignature || now - lastTickLogAt >= TICK_LOG_INTERVAL_MS) {
            lastTickLogSignature = layoutSignature
            lastTickLogAt = now
            ModuleLog.debug(ModuleLog.TAG) {
                "NET_SPEED_TICK_s" + speedBps + "_" + layoutSignature + "_ms" + tickCostMs
            }
        }
    }

    /**
     * 扫一遍所有窗口，登记网速格。
     *
     * [deep] 为 true 时额外按资源 id 名（含 network_speed）兜底：
     * 仅在「未找到任何可见实例」时启用，避免每秒对整棵视图树做资源名查找。
     */
    private fun scanViews(deep: Boolean) {
        val roots =
            runCatching {
                val global = Class.forName("android.view.WindowManagerGlobal")
                val instance = global.getMethod("getInstance").invoke(null)
                val windowViews =
                    global.getMethod("getWindowViews").invoke(instance) as? List<*>
                windowViews.orEmpty().filterIsInstance<View>()
            }.getOrDefault(emptyList())
        for (root in roots) collect(root, 0, deep)
    }

    private fun collect(view: View, depth: Int, deep: Boolean) {
        if (depth > MAX_SCAN_DEPTH) return
        if (isSpeedView(view, deep)) views[view] = true
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) {
                val child = view.getChildAt(index) ?: continue
                collect(child, depth + 1, deep)
            }
        }
    }

    private fun isSpeedView(view: View, deep: Boolean): Boolean {
        if (view.javaClass.simpleName == SPEED_VIEW_CLASS) return true
        if (!deep) return false
        val id = view.id
        if (id == View.NO_ID) return false
        return runCatching {
            view.resources.getResourceEntryName(id).contains(SPEED_VIEW_ID_NAME)
        }.getOrDefault(false)
    }

    /** 真正在屏幕上的实例数（通知中心/锁屏收起时是 detach 的，不算「可见」）。 */
    private fun visibleCount(): Int = views.keys.count { runCatching { it.isShown }.getOrDefault(false) }

    /** 对每个可见实例把当前状态重新 apply 一次，返回成功次数。 */
    private fun applyAll(): Int {
        var applied = 0
        // 快照遍历：apply.invoke 会走进被 hook 的 applyNetworkState 并把实例再 put 回 views，
        // 直接遍历活键集会撞 ConcurrentModificationException。
        for (view in ArrayList(views.keys)) {
            if (view.visibility != View.VISIBLE) continue
            try {
                val state = stateOf(view) ?: continue
                val apply = applyMethodOf(view.javaClass, state.javaClass) ?: continue
                apply.invoke(view, state)
                applied++
                pinWidth(view, state)
            } catch (throwable: Throwable) {
                if (!applyFailureLogged) {
                    applyFailureLogged = true
                    ModuleLog.warn("NET_SPEED_APPLY_FAILED", throwable)
                }
            }
        }
        return applied
    }

    /** 沿继承链找 mState（NetworkSpeedView 的当前状态对象）。 */
    private fun stateOf(view: View): Any? {
        val field =
            stateFields.getOrPut(view.javaClass) {
                Cached(findField(view.javaClass, STATE_FIELD))
            }.value ?: return null
        field.apply { isAccessible = true }
        return field.get(view)
    }

    /**
     * 找 applyNetworkState(state)。
     *
     * **必须沿视图类的继承链查找**（17.99.02 上声明在 NetworkSpeedView 自身），
     * 而非沿 state 类继承链：按 state 类查找会一路走到 Object，始终找不到。
     * 参数按实际 state 类型匹配（含子类）。
     */
    private fun applyMethodOf(viewClass: Class<*>, stateClass: Class<*>): Method? {
        val cached = applyMethods[viewClass]
        if (cached != null) {
            val value = cached.value
            if (value != null && value.parameterTypes[0].isAssignableFrom(stateClass)) return value
        }
        var found: Method? = null
        for (clazz in generateSequence(viewClass) { it.superclass }) {
            // declaredMethods：applyNetworkState 未必是 public，也不一定声明在当前类上。
            for (method in clazz.declaredMethods) {
                if (method.name != APPLY_METHOD || method.parameterCount != 1) continue
                if (!method.parameterTypes[0].isAssignableFrom(stateClass)) continue
                found = method
                break
            }
            if (found != null) break
        }
        found?.apply { isAccessible = true }
        applyMethods[viewClass] = Cached(found)
        return found
    }

    private fun findMethod(clazz: Class<*>, name: String, parameterCount: Int): Method? {
        for (current in generateSequence(clazz) { it.superclass }) {
            val method =
                runCatching {
                    current.declaredMethods.firstOrNull {
                        it.name == name && it.parameterCount == parameterCount
                    }
                }.getOrNull() ?: continue
            return method
        }
        return null
    }

    private fun findField(clazz: Class<*>, name: String): Field? {
        for (current in generateSequence(clazz) { it.superclass }) {
            val field =
                runCatching { current.getDeclaredField(name) }.getOrNull() ?: continue
            return field
        }
        return null
    }

    /**
     * 宽度归零的兜底：某些重新挂载路径不会重走 measure，宽度停留在 0。
     * 仅修改 LayoutParams.width（不改 gravity/padding），固定回见过的最大宽度。
     *
     * 仅在原厂显示网速时固定；原厂隐藏（visible=false / speedText<0）时还原宽度，
     * 否则隐藏后该格持续占用宽度，状态栏无法收回。
     */
    private fun pinWidth(view: View, state: Any) {
        if (!stateVisible(state) || stateSpeed(state) < 0L) {
            val original = pinnedWidths.remove(view) ?: return
            val params = view.layoutParams ?: return
            if (params.width == maxCellWidth) {
                params.width = original
                view.layoutParams = params
                ModuleLog.debug(ModuleLog.TAG) { "NET_SPEED_UNPIN_WIDTH_$original" }
            }
            return
        }
        val width = view.width
        if (width > maxCellWidth) maxCellWidth = width
        if (width != 0 || maxCellWidth <= 0) return
        val params = view.layoutParams ?: return
        if (params.width == maxCellWidth) return
        if (!pinnedWidths.containsKey(view)) pinnedWidths[view] = params.width
        params.width = maxCellWidth
        view.layoutParams = params
        ModuleLog.debug(ModuleLog.TAG) { "NET_SPEED_PIN_WIDTH_$maxCellWidth" }
    }

    /** 关闭网速刷新时把所有钉过的宽度还原（原厂会按自己的布局重新量）。 */
    private fun restorePinnedWidths() {
        if (pinnedWidths.isEmpty()) return
        for ((view, original) in pinnedWidths) {
            val params = view.layoutParams ?: continue
            if (params.width == maxCellWidth) {
                params.width = original
                view.layoutParams = params
            }
        }
        pinnedWidths.clear()
    }

    private fun stateVisible(state: Any): Boolean =
        try {
            val field =
                visibleFields.getOrPut(state.javaClass) {
                    Cached(findField(state.javaClass, VISIBLE_FIELD))
                }.value ?: return true
            field.apply { isAccessible = true }
            field.getBoolean(state)
        } catch (_: Throwable) {
            true
        }

    private fun stateSpeed(state: Any): Long =
        try {
            val field =
                speedFields.getOrPut(state.javaClass) {
                    Cached(findField(state.javaClass, SPEED_FIELD))
                }.value ?: return Long.MAX_VALUE
            field.apply { isAccessible = true }
            field.getLong(state)
        } catch (_: Throwable) {
            Long.MAX_VALUE
        }

    /** 反射缓存的空值标记：[HashMap] 里 null 值无法区分「没查过」与「查过没有」。 */
    private class Cached<T>(val value: T?)

    private companion object {
        const val INTERVAL_MS = 1000L
        const val TICK_LOG_INTERVAL_MS = 30_000L
        const val MIN_SAMPLE_WINDOW_MS = 200L
        const val PROC_NET_DEV = "/proc/net/dev"
        const val STATE_CLASS =
            "com.oplus.systemui.statusbar.phone.netspeed.NetworkSpeedIconState"
        const val SPEED_VIEW_CLASS = "NetworkSpeedView"
        const val SPEED_VIEW_ID_NAME = "network_speed"
        const val STATE_FIELD = "mState"
        const val SPEED_FIELD = "speedText"
        const val VISIBLE_FIELD = "visible"
        const val COPY_METHOD = "copy"
        const val VIEW_CLASS =
            "com.oplus.systemui.statusbar.phone.netspeed.widget.NetworkSpeedView"
        const val APPLY_METHOD = "applyNetworkState"
        const val MAX_SCAN_DEPTH = 12
        val WHITESPACE = Regex("\\s+")
    }
}

/**
 * 锁屏页隐藏整条状态栏。
 *
 * 锁屏顶部状态栏为 `KeyguardStatusBarView`（id=keyguard_header），**仅存在于锁屏**；
 * 普通应用界面的状态栏是另一个 `PhoneStatusBarView`，此处不作处理。
 * 因此无需判断「当前是否锁屏」，隐藏该类本身即可。
 *
 * 静态设置 INVISIBLE 会被系统覆盖：锁屏每次状态更新都会调用 `setVisibility(0)`。
 * 因此此处拦截 `View.setVisibility`：命中该类时，开启期间一律按 INVISIBLE 放行。
 * 关闭时将实例恢复为 VISIBLE，其后的调用不再改写。
 */
internal class KeyguardStatusBarHider(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
) {
    @Volatile
    private var enabled = false

    private val mainHandler = Handler(Looper.getMainLooper())
    private val views = Collections.newSetFromMap(WeakHashMap<View, Boolean>())
    private val reported = Collections.synchronizedSet(HashSet<String>())

    fun install(classLoader: ClassLoader) {
        val type = OemReflection.loadOrNull(classLoader, KEYGUARD_STATUS_BAR)
        if (type == null) {
            ModuleLog.debug(ModuleLog.TAG) { "KEYGUARD_STATUS_BAR_ABSENT" }
            return
        }
        for (constructor in type.declaredConstructors) {
            runCatching {
                constructor.apply { isAccessible = true }
                module
                    .hook(constructor)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .setId("free.systemui.hide_kgsb.init")
                    .intercept { hookCall ->
                        val proceeded = hookCall.proceed()
                        (hookCall.thisObject as? View)?.let(::remember)
                        proceeded
                    }
            }.onFailure { ModuleLog.warn("KGSB_INIT_HOOK_FAILED", it) }
        }
        runCatching {
            val viewClass = OemReflection.loadOrNull(classLoader, "android.view.View")
                ?: throw ClassNotFoundException("android.view.View")
            val method =
                OemReflection.findMethod(
                    viewClass,
                    "setVisibility",
                    Int::class.javaPrimitiveType!!,
                ) ?: throw NoSuchMethodException("setVisibility")
            method.apply { isAccessible = true }
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.systemui.hide_kgsb.visibility")
                .intercept { hookCall ->
                    val host = hookCall.thisObject as? View
                    if (enabled && isKeyguardBar(host)) {
                        return@intercept hookCall.proceed(arrayOf<Any?>(View.INVISIBLE))
                    }
                    hookCall.proceed()
                }
        }.onFailure { ModuleLog.warn("KGSB_VISIBILITY_HOOK_FAILED", it) }
        configuration.observe { setEnabled(it.hideKeyguardStatusBarEffective) }
        ModuleLog.info("KEYGUARD_STATUS_BAR_HIDER_INSTALLED")
    }

    private fun isKeyguardBar(view: View?): Boolean {
        if (view == null) return false
        if (views.contains(view)) return true
        val name = view.javaClass.name
        return name == KEYGUARD_STATUS_BAR || name.endsWith("KeyguardStatusBarView")
    }

    private fun remember(view: View) {
        views.add(view)
        if (reported.add(view.javaClass.name)) {
            ModuleLog.debug(ModuleLog.TAG) { "KGSB_VIEW_SEEN " + view.javaClass.name }
        }
        if (enabled) hide(view)
    }

    private fun hide(view: View) {
        if (view.visibility != View.INVISIBLE) view.visibility = View.INVISIBLE
    }

    private fun restore(view: View) {
        if (view.visibility == View.INVISIBLE) view.visibility = View.VISIBLE
    }

    private fun setEnabled(next: Boolean) {
        if (next == enabled) return
        enabled = next
        val action =
            Runnable {
                for (view in ArrayList(views)) {
                    if (enabled) hide(view) else restore(view)
                }
            }
        if (Looper.myLooper() === Looper.getMainLooper()) action.run() else mainHandler.post(action)
    }

    private companion object {
        const val KEYGUARD_STATUS_BAR =
            "com.android.systemui.statusbar.phone.KeyguardStatusBarView"
    }
}

/**
 * 锁定标识：隐藏锁屏页顶部的小锁（上锁 / 解锁两种状态）。
 *
 * 该小锁即 `OplusLockIconView`（id=lock_icon_view，挂于 NotificationShadeWindowView
 * 顶部居中），图案由子视图 `EffectiveAnimationView` 按 animated-selector 切换：
 * 0=已上锁、1=指纹、2=未上锁、**-1=不显示**（选择器里对应透明）。
 *
 * 不能依赖设置 INVISIBLE：`OplusLegacyLockIconViewController.updateVisibility$2()` 的顺序为
 * `updateIcon(0/2) → setContentDescription → setVisibility(0)`；后置处理会被其自身
 * 的 setVisibility(0) 覆盖，图标在每次状态切换后重新出现。
 *
 * 此处做法为**改写参数**：将 `updateIcon(type, aod)` 的 type 统一改为 -1，使系统
 * 进入「无图标」的透明分支。不改布局，不与可见性/alpha 竞争状态，语义安全。
 * 关闭功能时以记录的原始 type 再调用一次 updateIcon 恢复。
 */
internal class LockIconHider(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
) {
    @Volatile
    private var enabled = false

    /** 模块自身调用 updateIcon 写回期间为 true，钩子不记录类型、不覆盖原始状态。 */
    @Volatile
    private var internalWrite = false

    private val mainHandler = Handler(Looper.getMainLooper())
    private val views = Collections.newSetFromMap(WeakHashMap<View, Boolean>())
    private val lastType = WeakHashMap<View, Int>()
    private val lastAod = WeakHashMap<View, Boolean>()
    private val reported = Collections.synchronizedSet(HashSet<String>())

    fun install(classLoader: ClassLoader) {
        val type = OemReflection.loadOrNull(classLoader, LOCK_ICON_VIEW)
        if (type == null) {
            ModuleLog.debug(ModuleLog.TAG) { "LOCK_ICON_VIEW_ABSENT" }
            return
        }
        // 主方案：改写 updateIcon 的 type 参数。
        runCatching {
            val method =
                OemReflection.findMethod(
                    type,
                    "updateIcon",
                    Int::class.javaPrimitiveType!!,
                    Boolean::class.javaPrimitiveType!!,
                ) ?: throw NoSuchMethodException("updateIcon")
            method.apply { isAccessible = true }
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.systemui.lock_icon.update")
                .intercept { hookCall ->
                    val host = hookCall.thisObject as? View
                    val requested = hookCall.args.getOrNull(0) as? Int
                    val aod = hookCall.args.getOrNull(1) as? Boolean ?: false
                    if (host != null && requested != null) {
                        if (!internalWrite) {
                            // 记住系统真正想要的类型，关闭开关时用来恢复。
                            lastType[host] = requested
                            lastAod[host] = aod
                            remember(host)
                        }
                        if (enabled) {
                            return@intercept hookCall.proceed(arrayOf<Any?>(-1, aod))
                        }
                    }
                    hookCall.proceed()
                }
        }.onFailure { ModuleLog.warn("LOCK_ICON_UPDATE_HOOK_FAILED", it) }
        // 兜底：某些皮肤/版本会绕过 updateIcon 直接换图，这时把图案的 alpha 压到 0。
        runCatching {
            val method =
                OemReflection.findMethod(type, "setImageDrawable", Drawable::class.java)
                    ?: throw NoSuchMethodException("setImageDrawable")
            method.apply { isAccessible = true }
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.systemui.lock_icon.drawable")
                .intercept { hookCall ->
                    val proceeded = hookCall.proceed()
                    val host = hookCall.thisObject as? View
                    if (host != null) {
                        remember(host)
                        if (enabled) hideIcon(host)
                    }
                    proceeded
                }
        }.onFailure { ModuleLog.warn("LOCK_ICON_DRAWABLE_HOOK_FAILED", it) }
        configuration.observe { setEnabled(it.hideLockIconEffective) }
        ModuleLog.info("LOCK_ICON_HIDER_INSTALLED")
    }

    private fun remember(view: View) {
        views.add(view)
        if (reported.add(view.javaClass.name)) {
            ModuleLog.debug(ModuleLog.TAG) { "LOCK_ICON_VIEW_SEEN " + view.javaClass.name }
        }
    }

    /** 兜底路径：把锁图案本身透明掉；只改 alpha，不触发布局。 */
    private fun hideIcon(view: View, hidden: Boolean = true) {
        val action = Runnable {
            runCatching {
                (OemReflection.callNoArg(view, "getLockIcon") as? View)?.alpha =
                    if (hidden) 0f else 1f
            }
        }
        if (Looper.myLooper() === Looper.getMainLooper()) action.run() else mainHandler.post(action)
    }

    private fun setEnabled(next: Boolean) {
        if (next == enabled) return
        enabled = next
        // 立即按记住的类型重新调用一次：开启时走 -1，关闭时恢复系统原本的类型。
        val action =
            Runnable {
                for (view in ArrayList(views)) {
                    // alpha 恢复必须覆盖全量视图：只走 setImageDrawable 兜底的视图没有
                    // lastType 记录，按类型判空跳过会让关闭后 alpha=0 永久残留。
                    hideIcon(view, hidden = enabled)
                    val requested = lastType[view] ?: continue
                    val aod = lastAod[view] ?: false
                    runCatching {
                        internalWrite = true
                        try {
                            OemReflection.call(
                                view,
                                "updateIcon",
                                if (enabled) -1 else requested,
                                aod,
                            )
                        } finally {
                            internalWrite = false
                        }
                    }
                }
            }
        if (Looper.myLooper() === Looper.getMainLooper()) action.run() else mainHandler.post(action)
    }

    private companion object {
        const val LOCK_ICON_VIEW = "com.android.keyguard.OplusLockIconView"
    }
}
