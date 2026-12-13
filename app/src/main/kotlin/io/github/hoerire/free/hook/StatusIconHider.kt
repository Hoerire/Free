package io.github.hoerire.free.hook

import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import io.github.hoerire.free.config.StatusIconOption
import io.github.hoerire.free.log.ModuleLog
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 隐藏图标：状态栏收起时隐藏选中的图标，通知面板一开始下拉就全部恢复。
 *
 * 实现分两类：
 * 1. **slot 图标**：`StatusBarIconView` 的 slot（蓝牙、闹钟、耳机、静音…），
 *    hook `setVisibleState`，宿主每次更新可见状态后按名单把视图设成 GONE；
 * 2. **独立视图**：实时网速是 `id/network_speed`，单独按 id 处理。
 *
 * 「下拉恢复」由 `ShadeExpansionStateManager.onPanelExpansionChanged` 的 fraction 驱动：
 * fraction > 0 就恢复被我们隐藏的视图，回到 0 再重新隐藏。
 *
 * 只隐藏我们主动改过的视图，恢复时也按宿主自身的 visibleState 判断，
 * 避免把系统本来就不该显示的图标（例如没插耳机）被迫显示出来。
 */
internal class StatusIconHider(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
) {
    @Volatile
    private var hidden: Set<String> = emptySet()

    @Volatile
    private var shadeFraction = 0f

    /**
     * 面板是否「已经在下拉/展开」。
     *
     * ColorOS 17 的手势下拉不走 `ShadeExpansionStateManager.onPanelExpansionChanged`
     * （r23 实测手势下拉时 fraction 一直是 0），改用 `PanelExpansionInteractor`：
     * `isTracking()` 为 true 或 `isFullyCollapsed()` 为 false 就视为已下拉，
     * 手指刚动一点就恢复显示，不需要完整展开。
     */
    @Volatile
    private var shadeOpen = false

    // ColorOS 的「通知中心 / 控制中心」各自发布下拉比例，取两者的最大值。
    @Volatile
    private var notificationFraction = 0f

    @Volatile
    private var controlsFraction = 0f

    /** 是否已经收到过 Oplus 的下拉比例；没收到时用安全默认（显示）。 */
    @Volatile
    private var hasFraction = false

    @Volatile
    private var expansionInteractor: Any? = null

    private var isTrackingMethod: java.lang.reflect.Method? = null
    private var isFullyCollapsedMethod: java.lang.reflect.Method? = null

    @Volatile
    private var rootView: View? = null

    private val handler = Handler(Looper.getMainLooper())

    /** 一次性视图树诊断：只在第一次 apply 后跑一遍，用来确认图标到底由谁画。 */
    private val treeDumped = AtomicBoolean()

    /**
     * 绘制层用的预计算表：视图 → 选项 key。
     *
     * [StatusIconVisibility] 在 drawChild / 镜像帧 dispatchDraw 里只查这张表，
     * 不在绘制路径上做反射；表由这里 200ms 的扫描和 setVisibleState 回调填充。
     */
    private val drawKeys = Collections.synchronizedMap(WeakHashMap<View, String>())


    /** 被我们主动隐藏的视图；只恢复这些，不碰宿主自己的隐藏逻辑。 */
    private val hiddenViews = Collections.synchronizedMap(WeakHashMap<View, Boolean>())

    /** 整条状态栏用 alpha 隐藏：保留触摸，避免下拉手势被一起藏没。 */
    private val alphaBackup = Collections.synchronizedMap(WeakHashMap<View, Float>())

    /**
     * 时钟 / 电池这类独立视图用真实可见性隐藏。
     *
     * 它们不在 StatusIconContainer 里，绘制层 alpha 不会让宿主重排，空档收不回去；
     * 系统自己的「时间显示 / 电池样式：不显示」就是改可见性，跟着它做才能一起收回宽度。
     * 绘制层登记保留：无缝镜像帧仍按 alpha 隐藏。
     */
    private val visibilityBackup = Collections.synchronizedMap(WeakHashMap<View, Int>())

    /** 已挂 onLayout 的容器 class；以及容器实例（reveal 变化时请求重排）。 */
    private val layoutHookedClasses = Collections.synchronizedSet(HashSet<String>())

    @Volatile
    private var layoutShiftHooked = false

    private val iconContainers = Collections.synchronizedMap(WeakHashMap<View, Boolean>())

    /** 视图 → 宿主布局基准 translationX（onLayout 时刷新）。 */
    private val baseTranslations = Collections.synchronizedMap(WeakHashMap<View, Float>())

    /**
     * 容器子视图签名（每个可见子视图的宽度）。
     *
     * 宿主重排（VPN/信号图标增减、制式文字变宽）后，旧的补位基准会失效；
     * 签名一变就先把补位还原、触发一次布局，下一拍按新宽度重算。
     */
    private var lastGroupSignature = ""

    /** 视图 → 上一轮我们写入的 translationX（用于识别宿主是否重置了位移）。 */
    private val appliedTargets = Collections.synchronizedMap(WeakHashMap<View, Float>())

    /** 每个容器打一次补位几何（核对基准有没有被自己的位移污染）。 */
    private val shiftDumped = Collections.synchronizedMap(WeakHashMap<ViewGroup, Boolean>())

    @Volatile
    private var shiftActive = false

    /** SystemUI 的 translationX ObjectAnimator tag；用于取消宿主动画，防止它覆盖补位。 */
    private var translationXTagResolved = false
    private var translationXTagId = 0
    private var shiftCancelLogged = false
    private var shiftApplySignature = ""
    private var shiftInvalidatePosted = false

    @Volatile
    private var lastConfigReload = 0L

    /** 上一次 HIDE_ICON_APPLY 日志的状态；避免每 200ms 刷一行。 */
    private var lastApplyHiddenCount = -1
    private var lastApplyCollapsed = false

    /** 非主状态栏窗口的扫描节流（每 10 拍一次）。 */
    private var applySerial = 0

    /** 设置/窗口变化时强制下一拍扫描全部窗口。 */
    @Volatile
    private var forceSweep = true

    /** 所有出现过图标的窗口根（主状态栏 / 下拉 / 控制中心 / 锁屏），逐个按窗口类型处理。 */
    private val roots = Collections.synchronizedMap(WeakHashMap<View, Boolean>())

    /** 制式文字的 Compose alpha 状态（snapshot state，写值会触发读取它的图层重放）。 */
    @Volatile
    private var typeAlphaState: Any? = null
    private var typeAlphaGet: java.lang.reflect.Method? = null
    private var typeAlphaSet: java.lang.reflect.Method? = null

    /**
     * 上下行箭头的可见性状态（snapshot state）。
     * 在 VM getter 里读它：这个读发生在 Compose 组合里，会被记录成依赖；
     * apply() 写值就能触发重组，箭头才会跟着收起/下拉变化，而不是停在组合那一刻。
     */
    @Volatile
    private var activityVisibleState: Any? = null
    private var activityVisibleGet: java.lang.reflect.Method? = null
    private var activityVisibleSet: java.lang.reflect.Method? = null



    internal fun layoutShiftActive(): Boolean = layoutShiftHooked

    private val reportedSlots = Collections.synchronizedSet(HashSet<String>())
    private val byIdReported = Collections.synchronizedSet(HashSet<String>())
    private val fractionHooked = AtomicBoolean()
    private val fractionFirst = java.util.Collections.synchronizedSet(HashSet<Int>())

    /** 本次触摸的起点（rawY）；`-1` 表示没有正在跟踪的下拉。 */
    @Volatile
    private var touchDownY = -1f
    private val installed = AtomicBoolean()

    fun install(classLoader: ClassLoader) {
        if (!installed.compareAndSet(false, true)) return
        configuration.observe { snapshot ->
            val next = snapshot.hiddenStatusIcons.toSet()
            val changed = next != hidden
            hidden = next
            // 勾选/取消立刻生效：让绘制层把旧 display list 标脏，下一次绘制按新名单来。
            if (changed) requestPresentationInvalidate()
            forceSweep = true
            postApply()
        }
        runCatching { hookShade(classLoader) }
            .onFailure { ModuleLog.warn("HIDE_ICON_SHADE_FAILED", it) }
        runCatching { hookPanelExpansion(classLoader) }
            .onFailure { ModuleLog.warn("HIDE_ICON_EXPANSION_FAILED", it) }
        runCatching { hookShadeTouch(classLoader) }
            .onFailure { ModuleLog.warn("HIDE_ICON_TOUCH_FAILED", it) }
        // ColorOS 真正的下拉进度入口（通知中心 / 控制中心 / 锁屏过渡）。
        runCatching { hookOplusFraction(classLoader) }
            .onFailure { ModuleLog.warn("HIDE_ICON_OPLUS_FRACTION_FAILED", it) }
        // 网络制式文字（Compose）：单独勾「网络制式」时置空（组合期兜底）。
        runCatching { hookNetworkType(classLoader) }
            .onFailure { ModuleLog.warn("HIDE_ICON_TYPE_FAILED", it) }
        // 网络指示（上/下活动箭头）：加载期换透明图（独立信号栏兜底）。
        runCatching { hookActivityDrawables() }
            .onFailure { ModuleLog.warn("HIDE_ICON_ACTIVITY_FAILED", it) }
        // 合并（堆叠）布局：制式文字/箭头由 Compose 绘制，需要 Compose 层可控 alpha / 状态。
        runCatching { hookComposeNetworkText(classLoader) }
            .onFailure { ModuleLog.warn("HIDE_ICON_COMPOSE_TYPE_FAILED", it) }
        runCatching { hookStackedActivity(classLoader) }
            .onFailure { ModuleLog.warn("HIDE_ICON_STACKED_ACTIVITY_FAILED", it) }
        runCatching { hookIconView(classLoader) }
            .onFailure { ModuleLog.warn("HIDE_ICON_VIEW_FAILED", it) }
        // Compose 图标包装：按它自己的 setVisibleState 登记，不依赖 sweep 扫到哪个窗口。
        runCatching { hookComposeWrapper(classLoader) }
            .onFailure { ModuleLog.warn("HIDE_ICON_WRAPPER_FAILED", it) }
        // Compose 层 alpha 钩子不再使用：它的 graphicsLayer 在「取消隐藏」时不一定会重组，
        // 容易把制式文字/箭头永久停在 alpha=0；现在改由 applyComposeAlpha 直接给
        // 包装里的 ComposeView 设 View alpha（每 200ms 跟随 reveal，能可靠还原）。
        postApply(700L)
        postApply(2500L)
        postApply(6000L)
    }

    private fun postApply(delay: Long = 0L) {
        handler.postDelayed(
            {
                runCatching { apply() }
                scheduleTick()
            },
            delay,
        )
    }

    /** 记录面板展开比例：>0 视为「已下拉」，全部恢复显示。 */
    private fun hookShade(classLoader: ClassLoader) {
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
                    shadeOpen = fraction > SHADE_THRESHOLD
                    ShadePanelState.onExpanded(shadeOpen)
                    postApply()
                }
                proceeded
            }
    }

    /**
     * 捕获 `PanelExpansionInteractorImpl` 实例，用 `isTracking/isFullyCollapsed` 判断下拉。
     *
     * 不 hook 构造器：拿它自己的 getter 兜住 `this` 更稳（实现类由 Dagger 创建，
     * getter 在 UI 每次刷新时都会被调用）。
     */
    private fun hookPanelExpansion(classLoader: ClassLoader) {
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
        // 构造器也试一次（不同 ROM 上 getThisObject 语义不同，失败就靠 getter 兜底）。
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
     * 某个图标是否被选中隐藏。
     *
     * 「状态栏（整条）」等于把下面所有项全选；「信号」合并整套网络连通性图标——
     * 数据网络（mobile / stacked_mobile）、WiFi、制式文字、上下行指示一起隐藏。
     * WiFi 已不再单独成项；制式/网络指示仍可单独勾选。
     */
    private fun selected(key: String): Boolean {
        if (hidden.contains(key) || hidden.contains(StatusIconOption.StatusBar.key)) return true
        return hidden.contains(StatusIconOption.Signal.key) && key in SIGNAL_GROUP_KEYS
    }

    /** 绘制层查询：这个视图属于哪个选项；没有登记返回 null（正常绘制）。 */
    internal fun drawKeyOf(view: View): String? = drawKeys[view]

    /** 登记「视图 → 选项 key」；新登记的视图要触发一次重录，否则首次绘制时补位可能没算到它。 */
    private fun registerDrawKey(view: View, key: String) {
        val previous = drawKeys[view]
        drawKeys[view] = key
        if (previous != key) requestPresentationInvalidate()
    }

    /** 当前有没有任何图标需要绘制层隐藏（名单非空且还没完全显现）。 */
    internal fun isHidingAnything(): Boolean = hidden.isNotEmpty() && reveal < 0.999f

    /**
     * 0 = 完全隐藏（收起），1 = 完全显示（下拉/锁屏）。
     *
     * 跟随下拉比例连续变化：收起时按比例淡出、下拉时按比例淡入，
     * 不再一翻状态就整块突然消失/出现。
     */
    @Volatile
    private var reveal = 0f

    /** 锁屏判断结果缓存；每 200ms 在 tick 里刷新一次，绘制路径不查 KeyguardManager。 */
    @Volatile
    private var keyguardLocked = false

    private var revealAnimator: android.animation.ValueAnimator? = null

    @Volatile
    private var presentationListener: (() -> Unit)? = null

    internal fun setPresentationListener(listener: () -> Unit) {
        presentationListener = listener
    }

    /** 绘制层读取：选中项按 reveal 淡入淡出，其它项始终 1。 */
    internal fun drawReveal(key: String): Float = if (selected(key)) reveal else 1f

    internal fun revealProgress(): Float = reveal

    internal fun selectedForHide(key: String): Boolean = selected(key)

    /**
     * 重新计算目标显现程度。
     *
     * 顺序很重要：**面板交互对象最可信**，fraction 只作连续动画的补充。
     * r51~r53 实测：Oplus 的 fraction 回调可能停在 0（重启/通知中心不回调），
     * 一旦 hasFraction 为 true 就只信 fraction，会让图标「永久隐藏」、下拉也不恢复。
     */
    private fun refreshReveal() {
        keyguardLocked = isKeyguardLocked()
        val target =
            when {
                keyguardLocked -> 1f
                shadeOpen -> 1f
                hasFraction -> shadeFraction
                else -> 0f
            }
        setReveal(target, animate = true)
    }

    private fun setReveal(target: Float, animate: Boolean) {
        if (!target.isFinite()) return
        val bounded = target.coerceIn(0f, 1f)
        if (kotlin.math.abs(bounded - reveal) < 0.001f) return
        revealAnimator?.cancel()
        if (!animate) {
            reveal = bounded
            if (layoutShiftHooked) runCatching { applyShifts() }
            notifyPresentation()
            return
        }
        val animator =
            android.animation.ValueAnimator.ofFloat(reveal, bounded).apply {
                duration = if (bounded < reveal) 180L else 120L
                addUpdateListener { animation ->
                    reveal = animation.animatedValue as Float
                    if (layoutShiftHooked) runCatching { applyShifts() }
                    notifyPresentation()
                }
            }
        revealAnimator = animator
        animator.start()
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
     * 除了已经套过 alpha 的容器，还要把**所有已登记图标的父容器**一起标脏：
     * 时钟/电池这类设置变化后第一次登记的图标，父容器还没进过绘制层名单，
     * 只通知已套 alpha 的容器会导致它们不实时生效（要等下一次自然重绘）。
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

    /** 是否该隐藏某个选项：必须「选中 + 收起 + 非锁屏」。 */
    private fun shouldHide(key: String): Boolean = selected(key) && !shadeOpen && !isKeyguardLocked()

    /**
     * 网络制式（5G/4G 文字）：单独勾「网络制式」时把 getNetworkTypeTextInfo 置空（组合期兜底）。
     * 勾了「信号」就完全放行——整组隐藏由信号包装负责。
     */
    private fun hookNetworkType(classLoader: ClassLoader) {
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
                    !selected(StatusIconOption.Signal.key) &&
                        shouldHide(StatusIconOption.NetworkType.key)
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

    /** 网络指示（上/下活动箭头）：加载期换透明图（组合/加载期兜底）。 */
    private fun hookActivityDrawables() {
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
                    if (selected(StatusIconOption.Signal.key)) {
                        return@intercept hookCall.proceed()
                    }
                    if (!shouldHide(StatusIconOption.NetworkActivity.key)) {
                        return@intercept hookCall.proceed()
                    }
                    val id = hookCall.args?.getOrNull(0) as? Int
                    if (id == null || id == 0) return@intercept hookCall.proceed()
                    val res = hookCall.thisObject as? android.content.res.Resources
                        ?: return@intercept hookCall.proceed()
                    val empty =
                        runCatching {
                            if (res.getResourcePackageName(id) != "com.android.systemui") {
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


    /** 在宿主侧创建 Compose snapshot state；返回 [state, getValue, setValue]。 */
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
     * 追加一个 graphicsLayer；alpha 读宿主侧 snapshot state，apply() 每 200ms 写一次
     * drawReveal(NetworkType)。写 snapshot state 会触发读取它的图层重放，
     * 不需要整棵 Compose 重组，也就不会出现「图层停住不恢复」。
     */
    private fun hookComposeNetworkText(classLoader: ClassLoader) {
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
                            it.name == "mutableStateOf" + '$' + "default" && it.parameterCount == 4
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
     * 单独勾「网络指示」时让它们返回 false（宿主自己就不画箭头容器）。
     */
    private fun hookStackedActivity(classLoader: ClassLoader) {
        // 布尔 snapshot state：在 getter 里读 → 组合期记录依赖；apply 写 → 触发重组。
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
                // 只接管返回布尔的方法。CellularIconViewModel 的同名 getter 返回
                // kotlinx.coroutines.flow.Flow（已用反编译核对），把返回值强改成 false
                // 会在 LSPosed 桥接层抛 ClassCastException（Return value's type ...
                // does not match the hooked method），直接把 SystemUI 打死。
                // 2026-12-06 的「重启框架后首次解锁二次锁屏」就是这条崩溃：SystemUI
                // 死亡 → KeyguardService 重启 → keyguard 重新显示。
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
     * ColorOS 17 的下拉进度（参考 ColorOS-Enhance 的 ShadeProgress / installSeamless 思路）。
     *
     * - 通知中心：`OplusPanelAnimationExImpl$PanelExpandedFraction` 构造时注册
     *   `PanelAnimationEx$ExpandedFractionChangeListener`，回调里拿 0..1；
     * - 控制中心：`OplusSeparateNotificationAndQSExImpl.updateQSExpandFraction(F,F,F,Z)` 的参数 0；
     * - 两者取最大值，任一 >0 就视为「已下拉 → 显示」。
     */
    private fun hookOplusFraction(classLoader: ClassLoader) {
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
            val method =
                separateType.getMethod(
                    "updateQSExpandFraction",
                    Float::class.javaPrimitiveType,
                    Float::class.javaPrimitiveType,
                    Float::class.javaPrimitiveType,
                    Boolean::class.javaPrimitiveType,
                )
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

    /** 记录某一侧的下拉比例；两边取最大值，任一 >0 即显示。 */
    private fun updateFraction(source: Int, value: Float) {
        if (!value.isFinite()) return
        val bounded = value.coerceIn(0f, 1f)
        val previous = if (source == SOURCE_CONTROLS) controlsFraction else notificationFraction
        // 逐帧回调里重复值是常态（展开后每帧都是 1.0）：直接返回，
        // 不要每帧跑一遍 apply() —— 那会扫窗口树，下拉动画期间明显掉帧。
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
        if (hasFraction) {
            revealAnimator?.cancel()
            val target = shadeFraction.coerceIn(0f, 1f)
            // 比例没变就不要标脏：展开后每帧重复 1.0 是常态。
            if (kotlin.math.abs(target - reveal) >= 0.001f) {
                reveal = target
                notifyPresentation()
            }
        }
        // 状态栏滚动条只关心「面板算不算展开」：fraction > 0 立刻上报（手指一动就暂停），
        // 归零也直接确认收起；interactor / 触摸兜底会在 apply 里再校正一次，
        // 避免 fraction 卡在非 0 时永远不恢复。
        val expandedBefore = ShadePanelState.isExpanded
        ShadePanelState.onFraction(shadeFraction)
        // fraction 归零是「面板已收起」的可靠信号；不能只等 interactor/apply 采样，
        // 否则没有隐藏图标时 apply 不跑，滚动条会永远处于暂停状态。
        if (shadeFraction <= SHADE_THRESHOLD) ShadePanelState.onExpanded(false)
        // apply() 逐帧跑就是掉帧本身：只在展开状态翻转或彻底收起的那一拍重排，
        // 中间帧的图标淡入淡出由 reveal 逐帧推进。
        if (shadeFraction <= SHADE_THRESHOLD || !expandedBefore) postApply()
    }

    /**
     * 触摸兜底：只要在状态栏/通知栏窗口里开始向上抹动（下拉），马上视为「已下拉」。
     *
     * ColorOS 17 的手势下拉在 `PanelExpansionInteractor` 里不一定能立刻读到，
     * 这条通道保证「一下拉就显示」；抬手 500ms 后再用真实面板状态校正一次。
     */
    private fun hookShadeTouch(classLoader: ClassLoader) {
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
                                    // 手指刚过阈值就通知滚动条：不等 fraction / 200ms 采样。
                                    ShadePanelState.onExpanded(true)
                                    if (!hasFraction) setReveal(1f, animate = true)
                                    postApply()
                                }
                            }
                        }
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                            touchDownY = -1f
                            handler.postDelayed(
                                {
                                    shadeOpen = isShadeOpen()
                                    ShadePanelState.onExpanded(isPanelExpanded())
                                    refreshReveal()
                                    postApply()
                                },
                                TOUCH_SETTLE_MS,
                            )
                        }
                    }
                }
                hookCall.proceed()
            }
    }

    /** 捕获每个状态图标视图的 slot，并在宿主动画/更新后重新套用隐藏。 */
    private fun hookIconView(classLoader: ClassLoader) {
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
                                roots[view.rootView] = true
                                val slot =
                                    runCatching { slotMethod?.invoke(view) as? String }
                                        .getOrNull()
                                if (slot != null) {
                                    matchKey(slot)?.let { key ->
                                        registerDrawKey(view, key)
                                        // 信号格这类图标真正绘制的是外层 Compose 包装；
                                        // 这里顺手按内层 dot 的 slot 把包装层也登记上，
                                        // 不依赖 sweep 是否扫到当前窗口（否则偶尔会露出来）。
                                        val parent = view.parent
                                        if (parent is View &&
                                            parent.javaClass.name.contains("ComposeIconView")
                                        ) {
                                            registerDrawKey(parent, key)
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
     * Compose 图标包装（信号格等）：它自己是容器的直接子视图，但内部 dot 才有 slot。
     * 直接挂包装层的 setVisibleState：任何窗口里的实例都会在绑定/更新时登记，
     * 不再依赖 sweepWindow 是否恰好扫到了那个窗口。
     */
    private fun hookComposeWrapper(classLoader: ClassLoader) {
        var hooked = 0
        for (name in COMPOSE_WRAPPER_CLASSES) {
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
                        roots[view.rootView] = true
                        rootView = view.rootView
                        nestedSlotKey(view)?.let { registerDrawKey(view, it) }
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
                slotOf(child)?.let { matchKey(it) }?.let { return it }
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
            ModuleLog.info("HIDE_ICON_SLOT_" + slot)
        }
    }

    /**
     * 只看下拉面板本身（不含锁屏）。
     *
     * 状态栏滚动条用它决定是否暂停：锁屏时状态栏本来就不该滚动，
     * 但锁屏状态不能污染面板状态，否则解锁后没有 apply 就永远暂停。
     */
    private fun isPanelExpanded(): Boolean {
        val interactor = expansionInteractor
        if (interactor != null) {
            val tracking =
                runCatching { isTrackingMethod?.invoke(interactor) as? Boolean }.getOrNull()
            val collapsed =
                runCatching { isFullyCollapsedMethod?.invoke(interactor) as? Boolean }.getOrNull()
            if (tracking == true) return true
            if (collapsed != null) return !collapsed
        }
        if (hasFraction) return shadeFraction > SHADE_THRESHOLD
        return shadeFraction > SHADE_THRESHOLD || shadeOpen
    }

    /**
     * 面板是否已下拉。
     *
     * 安全默认是「已下拉」：读不到状态时宁可显示，也不能永久藏起来（r22~r25 的教训）。
     * 只有明确拿到 `isFullyCollapsed == true` 且不在锁屏上时才隐藏。
     */
    private fun isShadeOpen(): Boolean {
        if (isKeyguardLocked()) return true
        // 面板交互对象最可信：手指拖动 / 展开都会反映在 isTracking / isFullyCollapsed 上。
        val interactor = expansionInteractor
        if (interactor != null) {
            val tracking =
                runCatching { isTrackingMethod?.invoke(interactor) as? Boolean }.getOrNull()
            val collapsed =
                runCatching { isFullyCollapsedMethod?.invoke(interactor) as? Boolean }.getOrNull()
            if (tracking == true) return true
            if (collapsed != null) return !collapsed
        }
        // 没有交互对象时才退回 Oplus 的下拉比例（它可能停在 0，不能当唯一依据）。
        if (hasFraction) return shadeFraction > SHADE_THRESHOLD
        if (shadeFraction > SHADE_THRESHOLD) return true
        return shadeOpen
    }

    /**
     * 容器 onLayout 之后按真实布局补位（见 shiftChildren）。
     *
     * 补位必须落在视图自己的 translationX 上：收起态状态栏由无缝镜像绘制，
     * 父容器 drawChild / canvas.translate 不进镜像的 display list，改了也看不出来。
     */
    private fun hookContainerLayout(group: android.view.ViewGroup) {
        val type = group.javaClass
        iconContainers[group] = true
        if (!layoutHookedClasses.add(type.name)) return
        installLayoutShiftHook(type)
        // ColorOS 的 StatusIconContainer 在 onLayout 之外也会调 updateStates() 重算
        // 图标槽位；只挂 onLayout 时，这条路径会把我们写进去的 translationX 重置回
        // 槽位，表现就是「隐藏网速后概率性留出一格宽度」。两个入口都补一次，幂等。
        installUpdateStatesShiftHook(type)
        ModuleLog.info("HIDE_ICON_SHIFT_HOOKS_" + (if (layoutShiftHooked) 1 else 0))
    }

    /** 主状态栏才补位：面板/控制中心的图标顺序不是简单的右对齐行（会把 HD 推到网速上）。 */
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
     * 不能直接存 child.translationX：它可能已经含了上一轮补位（宿主 layout 不重置
     * translationX），再拿来当基准会一轮一轮翻倍。用 IconShiftBase 区分
     * 「我们写的值」和「宿主自己写的值」。
     */
    private fun captureBaseTranslations(group: android.view.ViewGroup) {
        for (index in 0 until group.childCount) {
            val child = group.getChildAt(index)
            if (child.visibility == View.GONE) continue
            val current = child.translationX
            baseTranslations[child] =
                io.github.hoerire.free.logic.IconShiftBase.resolve(
                    current = current,
                    lastWritten = appliedTargets[child],
                    storedBase = baseTranslations[child],
                )
        }
    }

    /**
     * 容器第一次进入补位路径（或宿主重建子视图）时补齐缺失的基准。
     *
     * 只填空值，不覆盖 onLayout / updateStates 采到的基准：宿主会动 translationX 做
     * 入场动画，把动画中间值当成基准会让补位越算越偏。没有 hook 的设备则靠这里在
     * 第一次 apply 时拿到槽位值，至少还能补一次。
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
     * ColorOS 的 StatusIconContainer 用 translationX 当槽位，重排后旧值会留在
     * 子视图上；先清零再调一次 updateStates()，宿主会按当前图标集合重新分配槽位，
     * 我们的 updateStates hook 随即按新基准补位。等价于「下拉一次状态栏」的手工修复。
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

    /** 诊断：宿主重排时把容器几何打一行，定位叠位用（每次重排一行，量很小）。 */
    private fun logGroupLayout(group: android.view.ViewGroup) {
        val builder = StringBuilder("HIDE_ICON_LAYOUT_w").append(group.width)
            .append("_n").append(group.childCount)
        for (index in 0 until group.childCount) {
            val child = group.getChildAt(index)
            builder.append('|').append(index).append(':')
                .append(child.javaClass.simpleName).append(':')
                .append(child.visibility).append(':')
                .append(child.left).append(':')
                .append(child.translationX.toInt()).append(':')
                .append(child.width)
        }
        ModuleLog.debug("Free") { builder.toString() }
    }

    /**
     * 可见子视图的宽度签名：数量或任一宽度变化即视为宿主重排过。
     *
     * 容器宽度也要算进去：录屏/投放这类隐私指示出现时，宿主常常只把整排槽位整体
     * 挪一段、每个子视图的宽度一个不变（签名不变 → 不重算 → 网速被钉在旧位置，
     * 看着就像「跑到电池后面」）。容器宽度变了同样说明重排，必须重算。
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

    /** 把子视图的 translationX 还原到宿主基准，清掉「上一轮写入」记录。 */
    private fun restoreShiftToBase(group: android.view.ViewGroup) {
        for (index in 0 until group.childCount) {
            val child = group.getChildAt(index)
            val base = baseTranslations[child] ?: continue
            if (kotlin.math.abs(child.translationX - base) > 0.5f) {
                child.translationX = base
            }
            appliedTargets.remove(child)
        }
    }

    /** 补位：按基准位置 + 空档宽度重算，每次 apply 都跑，开关切换立刻生效/还原。 */
    private fun applyShiftsTo(group: android.view.ViewGroup): Boolean {
        // 没有要隐藏的图标、上一轮也没有补位：完全不动 translationX，
        // 避免和宿主自己的图标入场动画抢属性。
        if (!isHidingAnything() && !shiftActive) return false
        val layoutSignature = groupSignature(group)
        if (layoutSignature != lastGroupSignature) {
            lastGroupSignature = layoutSignature
            logGroupLayout(group)
            // 宿主刚重排过：把补位清零、让宿主用 updateStates() 重算槽位，
            // 再按新槽位补位。直接还原到旧基准会把定位图标这一格算错
            // （实测：重启 SystemUI 后首次定位必现叠位）。
            resetHostSlots(group)
            return false
        }
        ensureBaseTranslations(group)
        val factor = if (isHidingAnything()) 1f - revealProgress() else 0f
        var anyShift = false
        var changed = false
        var cancelled = 0
        if (group.width > 0 && group.childCount > 0 &&
            shiftDumped.put(group, true) == null
        ) {
            runCatching { dumpShift(group) }
        }
        // 宿主动过某一格（重排/入场动画）就以宿主为准，见 syncBaseWithHost。
        val rebased = syncBaseWithHost(group)
        val holes = ArrayList<FloatArray>()
        if (factor > 0.01f) {
            for (index in 0 until group.childCount) {
                val child = group.getChildAt(index)
                if (child.visibility == View.GONE || child.width <= 0) continue
                // 正在动画的一格位置还是中间值，不能拿它当空档。
                if (hostAnimating(child, group)) continue
                val key = drawKeys[child] ?: continue
                if (!selected(key)) continue
                val base = baseTranslations[child] ?: child.translationX
                holes.add(floatArrayOf(base, child.width.toFloat()))
            }
        }
        for (index in 0 until group.childCount) {
            val child = group.getChildAt(index)
            if (child.visibility == View.GONE) continue
            // 宿主正在挪这一格：这一拍不写，等它落位后下一拍按新基准补位。
            // 写进去会把宿主的动画取消在半途，位置就停在旧槽位上。
            if (hostAnimating(child, group)) continue
            val base = baseTranslations[child] ?: continue
            var shift = 0f
            if (holes.isNotEmpty()) {
                val key = drawKeys[child]
                if (key == null || !selected(key)) {
                    for (hole in holes) {
                        if (hole[0] > base) shift += hole[1]
                    }
                }
            }
            val target = base + shift * factor
            if (kotlin.math.abs(target - base) > 0.5f) anyShift = true
            if (kotlin.math.abs(child.translationX - target) > 0.5f) {
                // 宿主在 updateStates 里会对 translationX 起 200ms 的属性动画，
                // 动画的下一帧会把刚写进去的补位覆盖回槽位，表现为「先空一格、
                // 过一会儿才收回」。写补位前先取消这条 X 动画，让补位保持住。
                if (cancelTranslationXAnimation(child, group)) cancelled++
                child.translationX = target
                changed = true
            }
            // 记录「这一轮我们写了多少」：下一次 onLayout 靠它把宿主基准和自己的补位分开。
            appliedTargets[child] = target
        }
        if (changed) {
            // translationX 变化只会让子视图自己脏；无缝镜像帧读的是父容器录制的
            // display list，这里显式标脏一次，保证下一帧按补位后的位置重录。
            group.invalidate()
            // reveal 动画期间 notifyPresentation() 每帧已经会标脏镜像帧，别重复 post；
            // 动画结束后的补位变化（宿主动画覆盖后重补）需要额外标脏一次。
            if (revealAnimator?.isRunning != true) scheduleShiftInvalidate()
        }
        val signature = "h" + holes.size + "_s" + (if (anyShift) 1 else 0) +
            "_c" + cancelled + "_r" + rebased + "_f" + (if (factor >= 0.999f) 1 else 0)
        if (signature != shiftApplySignature) {
            shiftApplySignature = signature
            ModuleLog.debug("Free") {
                "HIDE_ICON_SHIFT_APPLY_" + signature + "_w" + group.width +
                    "_n" + group.childCount
            }
        }
        return anyShift
    }

    /**
     * 宿主自己写过 translationX 时，把它当成新基准。
     *
     * 只认「不是我们写的值」：[appliedTargets] 记的是上一轮我们写进去的目标，
     * 当前值与它差过半像素，说明这一格被宿主重排/动画挪过。继续用旧基准 + 补位
     * 写回去，等于把宿主的位移抹掉：录屏时隐私指示出现、整排槽位左移一段，
     * 网速就会被钉在旧位置上，看着像「跑到电池后面」，要等下一次重排才恢复。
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
                    "com.android.systemui",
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
        handler.post {
            shiftInvalidatePosted = false
            runCatching { requestPresentationInvalidate() }
        }
    }

    /** 一次性输出容器与子视图几何，用来核对补位基准（l=宿主 left，x=含 translationX）。 */
    private fun dumpShift(group: android.view.ViewGroup) {
        val loc = IntArray(2)
        runCatching { group.getLocationOnScreen(loc) }
        // raw：绕过 ModuleLog.info 的 stableKey 去重（"_l0" 会让多个容器撞 key），
        // 每个容器只 dump 一次，不会刷屏。
        ModuleLog.raw(
            android.util.Log.INFO,
            "HIDE_ICON_SHIFT_PARENT_w" + group.width + "_n" + group.childCount + "_" +
                group.javaClass.simpleName + "_l" + group.left +
                "_x" + group.x.toInt() +
                "_scr" + loc[0] + "," + loc[1],
            null,
        )
        for (index in 0 until group.childCount) {
            val child = group.getChildAt(index)
            ModuleLog.raw(
                android.util.Log.INFO,
                "HIDE_ICON_SHIFT_CHILD_" + index + "_" + child.javaClass.simpleName +
                    "_l" + child.left + "_x" + child.x.toInt() + "_w" + child.width +
                    "_tx" + child.translationX.toInt() +
                    "_b" + (baseTranslations[child] ?: -1f).toInt() +
                    "_v" + child.visibility + "_k" + (drawKeys[child] ?: "-"),
                null,
            )
        }
        val id = group.rootView.resources.getIdentifier("battery", "id", "com.android.systemui")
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

    private fun applyShifts() {
        var any = false
        for (container in synchronized(iconContainers) { ArrayList(iconContainers.keys) }) {
            val group = container as? android.view.ViewGroup ?: continue
            if (!group.rootView.javaClass.name.contains("StatusBarWindowView")) continue
            if (runCatching { applyShiftsTo(group) }.getOrDefault(false)) any = true
        }
        shiftActive = any
    }

    /** 锁屏上状态栏图标要照常显示，不参与隐藏。 */
    private fun isKeyguardLocked(): Boolean =
        runCatching {
            val app =
                Class.forName("android.app.ActivityThread")
                    .getMethod("currentApplication")
                    .invoke(null) as? android.app.Application
            app?.getSystemService(android.app.KeyguardManager::class.java)
                ?.isKeyguardLocked == true
        }.getOrDefault(false)

    private fun apply() {
        // 每个窗口都要处理，但**只有主状态栏**参与「收起/展开」判定。
        // 之前所有窗口共用 shadeOpen/reveal，面板窗口把 shadeOpen 置 true、
        // 主状态栏又置回 false，200ms 一轮来回翻，所有被隐藏的图标就一起闪烁。
        val all = synchronized(roots) { ArrayList(roots.keys) }
        val mainRoot = all.firstOrNull { it.rootView.javaClass.name.contains("StatusBarWindowView") }
        applySerial++
        // 主状态栏每拍都扫；面板/控制中心/锁屏等二十来个窗口每 2 秒扫一次即可。
        // 原来每 200ms 把所有窗口全树扫一遍（实测 60+ 次/秒），下拉动画期间会明显掉帧。
        val sweepOthers = forceSweep || applySerial % 10 == 0
        if (sweepOthers) forceSweep = false
        if (mainRoot != null) runCatching { applyTo(mainRoot, true) }
        if (!sweepOthers) return
        for (root in all) {
            if (root === mainRoot) continue
            // 屏幕上不存在的窗口不扫：下拉栏收起时它那棵树有近两千个视图，
            // 每 2 秒全树扫一遍会正好卡在滚动动画的某一帧上（实测每两秒顿一下）。
            val view = root.rootView
            if (!view.isShown) continue
            if (!ShadePanelState.isExpanded && view.javaClass.name.contains("NotificationShade")) {
                continue
            }
            runCatching { applyTo(root, false) }
        }
    }

    private fun applyTo(root: View, mainBar: Boolean) {
        // 兜底：设置变化依赖 App 广播，广播丢了/进程没收到时这里每 2 秒重读一次，
        // 避免「关掉开关后图标不恢复」要重启才能生效。
        val nowMs = android.os.SystemClock.uptimeMillis()
        if (nowMs - lastConfigReload > CONFIG_RELOAD_FALLBACK_MS) {
            lastConfigReload = nowMs
            runCatching { configuration.forceReload() }
        }
        // 补位必须每拍跑：宿主在 onLayout 之外重算槽位、属性动画结束后都会把
        // translationX 覆盖回槽位；只在 hook 成功时跑会让失败设备永远补不回去。
        if (mainBar) applyShifts()
        scheduleTreeDump(root.rootView)
        // 只有主状态栏更新全局展开状态；下拉/控制中心/锁屏头部一律按「展开」处理，
        // 既不参与隐藏，也不会反过来改主状态栏的 reveal。
        if (mainBar) {
            shadeOpen = isShadeOpen()
            // 周期采样是收起判定的兜底：interactor 确认完全收起后才允许滚动条恢复。
            // 这里用面板状态而不是 shadeOpen——后者把锁屏也算「展开」，
            // 锁屏解锁后没有 apply 的话会把滚动条永久卡在暂停。
            ShadePanelState.onExpanded(isPanelExpanded())
            refreshReveal()
            // 合并布局制式文字的 Compose alpha（写 snapshot state，图层会自行重放）。
            runCatching {
                val state = typeAlphaState
                val setter = typeAlphaSet
                if (state != null && setter != null) {
                    setter.invoke(state, drawReveal(StatusIconOption.NetworkType.key))
                }
            }
            // 合并布局箭头：写布尔 state，读取它的 getter 会触发重组。
            // 整组「信号」由绘制层隐藏时固定写 true（等于完全交给宿主），不跟着面板翻转：
            // 箭头容器宽度跟着这个值走（实测 86 ↔ 88 px），面板一展开/一收起各改一次，
            // 图标容器就要多排一次版；收起时补位又被宿主对旧槽位的 200ms 动画挡住，
            // 要等动画结束才补上，相邻图标就表现为先留在原位、再一次性跳过去。
            // 整组本来就 alpha=0，箭头按宿主原生逻辑显示/隐藏即可，和
            // hookActivityDrawables / hookNetworkType 的「整组隐藏时不细分处理」一致。
            runCatching {
                val state = activityVisibleState
                val setter = activityVisibleSet
                if (state != null && setter != null) {
                    val visible =
                        if (selected(StatusIconOption.Signal.key)) {
                            true
                        } else {
                            !shouldHide(StatusIconOption.NetworkActivity.key)
                        }
                    setter.invoke(state, visible)
                }
            }
        }
        val collapsed = mainBar && !shadeOpen
        // 独立视图：实时网速。
        val speedId =
            runCatching {
                root.rootView.resources.getIdentifier(
                    NET_SPEED_ID,
                    "id",
                    "com.android.systemui",
                )
            }.getOrDefault(0)
        if (speedId != 0) {
            val speed = runCatching { root.rootView.findViewById<View>(speedId) }.getOrNull()
            if (speed != null) {
                // 只登记；可见性交给绘制层，宿主自己的 setVisibleState 保持原样。
                registerDrawKey(speed, StatusIconOption.NetSpeed.key)
            }
        }
        // 可见性类的隐藏只由主状态栏窗口执行。
        // 之前每个窗口都跑：面板窗口的 applyTo(collapsed=false) 会把同一批视图还原，
        // 主状态栏再藏，200ms 一轮来回翻，电池/时钟的宽度就永远收不回去。
        if (mainBar) {
            // 整条状态栏：alpha 0（保留触摸，手势还能下拉）+ 把能单独控制的部件全部隐藏。
            hideByAlpha(root, "status_bar", StatusIconOption.StatusBar.key, collapsed)
            hideById(root, "notification_icon_area", StatusIconOption.StatusBar.key, collapsed)
            // 独立视图：时钟 / 电池（也可能走 slot，这里是 id 兜底）。
            // 用真实可见性隐藏，宿主重排后自然收回空档（与系统自带的「时钟/电池不显示」一致）。
            hideClockVisibility(root, collapsed)
            hideByIdVisibility(root, "battery", StatusIconOption.Battery.key, collapsed)
        }
        // 直接把整个窗口扫一遍：主状态栏、下拉镜像、重建出来的实例都不会漏。
        // 之前只处理 setVisibleState 见过的实例，信号格（mobile/stacked_mobile）在重建后没被捕获，
        // 表现为「信号藏不掉/只剩一个小点、空间也挤不掉」。
        sweepWindow(root)
        applyComposeAlpha()
        if (mainBar) applyTypeText(root, collapsed)
        // 每 200ms 每个窗口都打一行会把日志刷到 60+ 行/秒（实测 5 分钟 1.9 万行），
        // 诊断模式打开时本身就会掉帧；只在状态变化时打。
        if (mainBar && reportedSlots.isNotEmpty() &&
            (hidden.size != lastApplyHiddenCount || collapsed != lastApplyCollapsed)
        ) {
            lastApplyHiddenCount = hidden.size
            lastApplyCollapsed = collapsed
            ModuleLog.debug("Free") { "HIDE_ICON_APPLY_n" + hidden.size + "_c" + collapsed }
        }
    }

    /**
     * Compose 内容兜底：直接改「信号」包装里 ComposeView 的 alpha。
     *
     * drawChild 的 alpha 只对走 ViewGroup.drawChild 的子视图有效，Compose 内容走自己的
     * RenderNode，实测盖不住堆叠布局里的制式文字和活动箭头。改 ComposeView 这个真实
     * View 的 alpha 对整棵 Compose 内容生效；apply 每 200ms 跑一次，跟着 reveal 连续变化，
     * 不依赖 Compose 重组是否发生。
     */
    private fun applyComposeAlpha() {
        for (view in synchronized(drawKeys) { ArrayList(drawKeys.keys) }) {
            val key = drawKeys[view] ?: continue
            if (!view.javaClass.name.contains("ComposeIconView")) continue
            if (view !is android.view.ViewGroup) continue
            // 取消勾选时也要把 alpha 设回 1，否则会停在 0（「关掉开关也恢复不了」）。
            val reveal = drawReveal(key)
            for (index in 0 until view.childCount) {
                val child = view.getChildAt(index)
                if (!child.javaClass.name.contains("ComposeView")) continue
                if (child.alpha != reveal) child.alpha = reveal
            }
        }
    }

    /** 延迟 6 秒打一次状态栏视图树（只输出图标相关节点，最多 70 行）。 */
    private fun scheduleTreeDump(root: View) {
        if (!treeDumped.compareAndSet(false, true)) return
        handler.postDelayed(
            {
                runCatching {
                    val lines = ArrayList<String>()
                    walkTree(root, 0, lines, intArrayOf(0))
                    for (line in lines.take(70)) ModuleLog.info(line)
                    dumpIconArea(root)
                }
            },
            6000L,
        )
    }

    /**
     * 一次性把状态栏右侧图标区（StatusIconContainer）的两层子视图全部打出来：
     * 类名 / id / 可见性 / x / 宽 / TextView 文本，用来定位堆叠模式下制式文字和
     * 上下行指示器到底挂在哪个视图上。
     */
    private fun dumpIconArea(root: View) {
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
        ModuleLog.raw(android.util.Log.INFO, "HIDE_ICON_AREA_" + group.javaClass.simpleName + "_n" + group.childCount, null)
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
        val id =
            if (view.id != View.NO_ID) {
                runCatching { view.resources.getResourceEntryName(view.id) }.getOrNull()
            } else {
                null
            }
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
            val id =
                if (view.id != View.NO_ID) {
                    runCatching { view.resources.getResourceEntryName(view.id) }.getOrNull()
                } else {
                    null
                }
            out.add(
                "HIDE_ICON_TREE_" + depth + "_" + name + "_" + (id ?: "-") +
                    "_v" + view.visibility + "_" + (slot ?: "-"),
            )
        }
        if (view is android.view.ViewGroup) {
            for (index in 0 until view.childCount) {
                walkTree(view.getChildAt(index), depth + 1, out, visited)
            }
        }
    }

    /** View 路径（锁屏状态栏）的制式文字：`mobile_type_text` 直接 GONE。 */
    private fun applyTypeText(root: View, collapsed: Boolean) {
        val typeId =
            runCatching {
                root.rootView.resources.getIdentifier(
                    "mobile_type_text",
                    "id",
                    "com.android.systemui",
                )
            }.getOrDefault(0)
        if (typeId == 0) return
        val hide =
            collapsed &&
                selected(StatusIconOption.NetworkType.key) &&
                !isKeyguardLocked()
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

    /** 遍历窗口里的所有图标视图：StatusBarIconView / NetworkSpeedView / StatClock，按条件 GONE。 */
    private fun sweepWindow(root: View) {
        val window = root.rootView as? android.view.ViewGroup ?: return
        val queue = ArrayDeque<View>()
        queue.add(window)
        var visited = 0
        while (queue.isNotEmpty() && visited < 900) {
            val view = queue.removeFirst()
            visited++
            // 通知小图标（NotificationIconContainer）归「单色图标」功能管；
            // 隐藏图标的登记/补位不能碰它们，否则会把 DSH 这类通知图标藏掉并留下空槽位。
            if (inNotificationIconArea(view)) continue
            val name = view.javaClass.name
            val key =
                when {
                    name.contains("StatClock") -> StatusIconOption.Clock.key
                    name.contains("NetworkSpeedView") -> StatusIconOption.NetSpeed.key
                    name.contains("StatusBarIconView") ->
                        slotOf(view)?.let { matchKey(it) }
                    // 图标外层包装（StatIconView 等）本身没有 slot，真正的 StatusBarIconView 在里层。
                    // 容器布局用的是包装层，所以必须把包装层也归属到 slot：
                    // 否则它既躲不过绘制（内层已被隐藏）又不会被算进补位宽度（r47 还剩一格空白的根因）。
                    name.contains("ComposeIconView") -> nestedSlotKey(view)
                    name.contains("StatIconView") ->
                        slotOf(view)?.let { matchKey(it) } ?: nestedSlotKey(view)
                    name.contains("BindableStatusBarIconView") ->
                        slotOf(view)?.let { matchKey(it) } ?: nestedSlotKey(view)
                    else -> null
                }
            if (key != null) {
                // 只登记，不改 visibility，让补位拿得到真实宽度。
                registerDrawKey(view, key)
            }
            if (view is android.view.ViewGroup &&
                name.contains("StatusIconContainer")
            ) {
                runCatching { hookContainerLayout(view) }
            }
            if (view is android.view.ViewGroup) {
                for (index in 0 until view.childCount) queue.add(view.getChildAt(index))
            }
        }
    }

    /** 按资源 id 用 alpha 隐藏（整条状态栏）；恢复时还原宿主原本的 alpha。 */
    private fun hideByAlpha(root: View, idName: String, key: String, collapsed: Boolean) {
        val id =
            runCatching {
                root.rootView.resources.getIdentifier(idName, "id", "com.android.systemui")
            }.getOrDefault(0)
        if (id == 0) return
        val view = runCatching { root.rootView.findViewById<View>(id) }.getOrNull() ?: return
        if (collapsed && selected(key) && !isKeyguardLocked()) {
            if (!alphaBackup.containsKey(view)) alphaBackup[view] = view.alpha
            view.alpha = 0f
        } else {
            val previous = alphaBackup.remove(view) ?: return
            view.alpha = previous
        }
    }

    /**
     * 按资源 id 用真实可见性隐藏（时钟 / 电池）。
     *
     * 宿主对可见性变化会重新布局，隐藏项占的宽度自然被收回；
     * 同时仍登记绘制层，镜像帧（复用 display list）继续按 alpha 隐藏。
     * 只还原我们改过的视图，宿主自己的 GONE（例如系统设置里已关掉电池）不会被强行显示。
     */
    private fun hideByIdVisibility(root: View, idName: String, key: String, collapsed: Boolean) {
        val id =
            runCatching {
                root.rootView.resources.getIdentifier(idName, "id", "com.android.systemui")
            }.getOrDefault(0)
        if (id == 0) return
        val view = runCatching { root.rootView.findViewById<View>(id) }.getOrNull() ?: return
        registerDrawKey(view, key)
        val hide = collapsed && selected(key) && !isKeyguardLocked()
        if (hide) {
            if (!visibilityBackup.containsKey(view)) visibilityBackup[view] = view.visibility
            if (view.visibility != View.GONE) view.visibility = View.GONE
        } else {
            val previous = visibilityBackup.remove(view) ?: return
            if (view.visibility != previous) view.visibility = previous
        }
    }

    /**
     * 时钟：宿主没有稳定的资源 id（本机 `getIdentifier("clock")` 为 0），
     * 按类名（StatClock / ClockTimeView）找叶子视图，用真实可见性隐藏。
     *
     * 绘制层还是会把它标脏/隐藏（sweep 已登记），这里只负责让宿主重排、收回宽度。
     */
    private fun hideClockVisibility(root: View, collapsed: Boolean) {
        val window = root.rootView
        val hide = collapsed && selected(StatusIconOption.Clock.key) && !isKeyguardLocked()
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

    /** 按资源 id 登记一个独立视图；隐藏同样只走绘制层，不改宿主可见性。 */
    private fun hideById(root: View, idName: String, key: String, collapsed: Boolean) {
        val id =
            runCatching {
                root.rootView.resources.getIdentifier(idName, "id", "com.android.systemui")
            }.getOrDefault(0)
        if (id == 0) return
        val view = runCatching { root.rootView.findViewById<View>(id) }.getOrNull()
        if (byIdReported.add(idName)) {
            ModuleLog.raw(
                android.util.Log.INFO,
                "HIDE_ICON_BYID_" + idName + "_" + (view != null),
                null,
            )
        }
        if (view == null) return
        registerDrawKey(view, key)
    }

    /**
     * 收起状态下每 [TICK_INTERVAL_MS] 重新套用一次（200ms）。
     *
     * 实时网速、以及宿主自己会重设可见性的图标，只在「面板展开/设置变化」时处理会漏掉
     * 后续的宿主更新；这个循环仅在真的有图标要隐藏时运行，名单为空就自动停。
     */
    private fun scheduleTick() {
        handler.removeCallbacks(tick)
        // 名单空了但还有补位位移时要多跑几轮，把 translationX 还原回去。
        if (hidden.isEmpty() && !shiftActive) return
        handler.postDelayed(tick, TICK_INTERVAL_MS)
    }

    private val tick =
        object : Runnable {
            override fun run() {
                if (hidden.isEmpty() && !shiftActive) return
                // 先刷新「是否已下拉」，再套用；手指刚动一点也会立刻显示。
                shadeOpen = isShadeOpen()
                runCatching { apply() }
                if (hidden.isEmpty() && !shiftActive) return
                handler.postDelayed(this, TICK_INTERVAL_MS)
            }
        }

    /** slot → 选项 key；ColorOS 的 slot 名不完全固定，用关键字匹配。 */
    private fun matchKey(slot: String): String? {
        // 通知小图标的 slot 是「包名/0x…」。包名里可能带 mobile（app.dsh.mobile、
        // com.tencent.mobileqq），会被误判成「信号」隐藏掉——这就是 DSH/QQ 图标消失的原因。
        if (slot.contains("/0x")) return null
        val name = slot.lowercase()
        fun any(vararg parts: String) = parts.any { name.contains(it) }
        return when {
            // mobile / stacked_mobile 都是蜂窝图标（信号格；大号制式时同一视图内绘制）。
            any("mobile") -> StatusIconOption.Signal.key
            // vowifi 是 Wi-Fi 通话，不要被 WiFi 误伤。
            (name == "wifi" || (name.contains("wifi") && !name.contains("vowifi"))) ->
                WIFI_KEY
            any("blue", "bt_") -> StatusIconOption.Bluetooth.key
            any("hd", "volte", "ims") -> StatusIconOption.Hd.key
            any("nfc") -> StatusIconOption.Nfc.key
            any("headset", "headphone") -> StatusIconOption.Headset.key
            any("alarm") -> StatusIconOption.Alarm.key
            name == "clock" -> StatusIconOption.Clock.key
            any("battery") -> StatusIconOption.Battery.key
            any("saver", "powersave") -> StatusIconOption.Saver.key
            any("performance", "high_perf") -> StatusIconOption.Performance.key
            any("zen", "dnd") -> StatusIconOption.Zen.key
            any("vpn") -> StatusIconOption.Vpn.key
            any("location", "gps") -> StatusIconOption.Location.key
            any("volume", "mute", "speakerphone") -> StatusIconOption.Volume.key
            else -> null
        }
    }

    private companion object {
        /** Compose 图标包装类（含系统基类与 Oplus 子类）。 */
        val COMPOSE_WRAPPER_CLASSES =
            listOf(
                "com.android.systemui.statusbar.pipeline.shared.ui.view" +
                    ".SingleBindableStatusBarComposeIconView",
                "com.oplus.systemui.statusbar.pipeline.shared.ui.view" +
                    ".OplusSingleBindableStatusBarComposeIconView",
            )

        /** 「信号」一次覆盖的整套网络图标。 */
        val SIGNAL_GROUP_KEYS =
            setOf(
                StatusIconOption.Signal.key,
                WIFI_KEY,
                StatusIconOption.NetworkType.key,
                StatusIconOption.NetworkActivity.key,
            )

        /** WiFi 已不再单独占一个选项：始终随「信号」一起隐藏，这里只保留 slot 归属用的 key。 */
        const val WIFI_KEY = "wifi"

        const val NET_SPEED_ID = "network_speed"
        const val SHADE_THRESHOLD = 0.01f
        const val SLOT_PROBE_LIMIT = 40
        const val TICK_INTERVAL_MS = 200L

        /** 设置兜底重读间隔：正常情况下靠广播推送，丢广播才需要这么久补一次。 */
        const val CONFIG_RELOAD_FALLBACK_MS = 15_000L
        const val SOURCE_NOTIFICATION = 0
        const val SOURCE_CONTROLS = 1

        /** 手指往下移动超过这个像素就认为在拉面板。 */
        const val TOUCH_PULL_THRESHOLD_PX = 12f

        /** 抬手后等面板落定再校正状态。 */
        const val TOUCH_SETTLE_MS = 500L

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
                // 合并布局实际用的是 Oplus 的 VM 实现（NetworkTypeText/箭头都吃它）。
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
