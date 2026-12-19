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
import io.github.hoerire.free.logic.MonoIconViewRules
import java.util.Collections
import java.util.WeakHashMap
import android.view.ViewParent
import io.github.hoerire.free.logic.NotificationIconScope
import android.content.Context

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
 * 滚动通知（状态栏文字滚动）在同一个 SystemUI 进程里经 [NotificationIconMonoBridge] 复用
 * [renderMonoIcon]，但不依赖「通知图标」的开关：只共享取图实现，不共享开关。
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

    /** 状态栏最近一次下发的通知图标色；尚未下发时为 [io.github.hoerire.free.logic.MonoIconViewRules.COLOR_UNSET]。 */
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
     * 滚动通知经 [NotificationIconMonoBridge] 调用它，与「通知图标」的开关无关。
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

    /** 状态栏「通知图标」开关的当前取值。 */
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
