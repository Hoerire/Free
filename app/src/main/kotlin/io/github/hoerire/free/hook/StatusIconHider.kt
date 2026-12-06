package io.github.hoerire.free.hook

import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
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
        // 网络制式文字（Compose）：只在没开「信号」、单独勾制式时置空。
        runCatching { hookNetworkType(classLoader) }
            .onFailure { ModuleLog.warn("HIDE_ICON_TYPE_FAILED", it) }
        // 网络指示（上/下活动箭头）：按资源名换透明图。
        runCatching { hookActivityDrawables() }
            .onFailure { ModuleLog.warn("HIDE_ICON_ACTIVITY_FAILED", it) }
        runCatching { hookIconView(classLoader) }
            .onFailure { ModuleLog.warn("HIDE_ICON_VIEW_FAILED", it) }
        // Compose 图标包装：按它自己的 setVisibleState 登记，不依赖 sweep 扫到哪个窗口。
        runCatching { hookComposeWrapper(classLoader) }
            .onFailure { ModuleLog.warn("HIDE_ICON_WRAPPER_FAILED", it) }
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
        method.isAccessible = true
        module
            .hook(method)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId("free.hide_icons.shade")
            .intercept { chain ->
                val result = chain.proceed()
                val fraction = chain.args?.getOrNull(0) as? Float
                if (fraction != null && !hasFraction) {
                    shadeFraction = fraction
                    shadeOpen = fraction > SHADE_THRESHOLD
                    postApply()
                }
                result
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
                method.isAccessible = true
                runCatching {
                    module
                        .hook(method)
                        .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                        .setId("free.hide_icons.expansion")
                        .intercept { chain ->
                            expansionInteractor = chain.thisObject
                            chain.proceed()
                        }
                }.onFailure { ModuleLog.warn("HIDE_ICON_EXPANSION_HOOK_FAILED", it) }
            }
        // 构造器也试一次（不同 ROM 上 getThisObject 语义不同，失败就靠 getter 兜底）。
        type.declaredConstructors.firstOrNull()?.let { constructor ->
            runCatching {
                constructor.isAccessible = true
                module
                    .hook(constructor)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .setId("free.hide_icons.expansion_ctor")
                    .intercept { chain ->
                        val result = chain.proceed()
                        (chain.thisObject ?: chain.args?.getOrNull(0))?.let {
                            if (it.javaClass == type) expansionInteractor = it
                        }
                        result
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

    /** 重新计算目标显现程度；keyguard / 是否有真实 fraction / 触摸兜底都在这里收口。 */
    private fun refreshReveal() {
        keyguardLocked = isKeyguardLocked()
        val target =
            when {
                keyguardLocked -> 1f
                hasFraction -> shadeFraction
                shadeOpen -> 1f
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
            notifyPresentation()
            return
        }
        val animator =
            android.animation.ValueAnimator.ofFloat(reveal, bounded).apply {
                duration = if (bounded < reveal) 180L else 120L
                addUpdateListener { animation ->
                    reveal = animation.animatedValue as Float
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
     * 网络制式（5G/4G 文字）。
     *
     * 只在**没开「信号」**、单独勾「网络制式」时把 getNetworkTypeTextInfo 置空；
     * 开了「信号」就完全放行——信号包装的整块 alpha 已经盖住制式文字。
     * 组合期置空没有可逆性：面板展开不会重新组合，文字会一直缺（r51 实测）。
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
        method.isAccessible = true
        var logged = false
        module
            .hook(method)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId("free.hide_icons.type")
            .intercept { chain ->
                val result = chain.proceed()
                val hide =
                    !selected(StatusIconOption.Signal.key) &&
                        shouldHide(StatusIconOption.NetworkType.key)
                if (result == null || !hide) {
                    result
                } else {
                    if (!logged) {
                        logged = true
                        ModuleLog.info("HIDE_ICON_TYPE_applied")
                    }
                    null
                }
            }
    }

    /**
     * 网络指示（上/下活动箭头）：宿主按资源名加载
     * `stat_signal_activity_inout_*` 这类图，收起时换成透明图即可，不影响信号格本身。
     */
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
            method.isAccessible = true
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.hide_icons.activity")
                .intercept { chain ->
                    // 勾了「信号」时整块由绘制层 alpha 隐藏：这里换透明图会被面板缓存，
                    // 下拉时箭头回不来（网络制式同理）。
                    if (selected(StatusIconOption.Signal.key)) {
                        return@intercept chain.proceed()
                    }
                    if (!shouldHide(StatusIconOption.NetworkActivity.key)) {
                        return@intercept chain.proceed()
                    }
                    val id = chain.args?.getOrNull(0) as? Int
                    if (id == null || id == 0) return@intercept chain.proceed()
                    val res = chain.thisObject as? android.content.res.Resources
                        ?: return@intercept chain.proceed()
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
                        chain.proceed()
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
                constructor.isAccessible = true
                module
                    .hook(constructor)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .setId("free.hide_icons.fraction_notification")
                    .intercept { chain ->
                        val result = chain.proceed()
                        val self = chain.thisObject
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
                        result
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
            method.isAccessible = true
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.hide_icons.fraction_controls")
                .intercept { chain ->
                    val result = chain.proceed()
                    (chain.args?.getOrNull(0) as? Float)?.let {
                        updateFraction(SOURCE_CONTROLS, it)
                    }
                    result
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
            method.isAccessible = true
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.hide_icons.fraction_keyguard")
                .intercept { chain ->
                    val result = chain.proceed()
                    (chain.args?.getOrNull(0) as? Float)?.let {
                        updateFraction(SOURCE_NOTIFICATION, it)
                    }
                    result
                }
        }.onFailure { ModuleLog.warn("HIDE_ICON_FRACTION_KEYGUARD_FAILED", it) }
    }

    /** 记录某一侧的下拉比例；两边取最大值，任一 >0 即显示。 */
    private fun updateFraction(source: Int, value: Float) {
        if (!value.isFinite()) return
        val bounded = value.coerceIn(0f, 1f)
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
            reveal = shadeFraction.coerceIn(0f, 1f)
            notifyPresentation()
        }
        postApply()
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
        method.isAccessible = true
        module
            .hook(method)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId("free.hide_icons.touch")
            .intercept { chain ->
                val event = chain.getArg(0) as? MotionEvent
                if (event != null) {
                    when (event.actionMasked) {
                        MotionEvent.ACTION_DOWN -> touchDownY = event.rawY
                        MotionEvent.ACTION_MOVE -> {
                            val down = touchDownY
                            if (down >= 0f && event.rawY - down > TOUCH_PULL_THRESHOLD_PX) {
                                if (!shadeOpen) {
                                    shadeOpen = true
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
                                    refreshReveal()
                                    postApply()
                                },
                                TOUCH_SETTLE_MS,
                            )
                        }
                    }
                }
                chain.proceed()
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
                method.isAccessible = true
                runCatching {
                    module
                        .hook(method)
                        .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                        .setId("free.hide_icons.slot")
                        .intercept { chain ->
                            val result = chain.proceed()
                            val view = chain.thisObject as? View
                            if (view != null) {
                                rootView = view.rootView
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
                            result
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
            method.isAccessible = true
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.hide_icons.wrapper")
                .intercept { chain ->
                    val result = chain.proceed()
                    val view = chain.thisObject as? View
                    if (view != null) {
                        nestedSlotKey(view)?.let { registerDrawKey(view, it) }
                    }
                    result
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
     * 面板是否已下拉。
     *
     * 安全默认是「已下拉」：读不到状态时宁可显示，也不能永久藏起来（r22~r25 的教训）。
     * 只有明确拿到 `isFullyCollapsed == true` 且不在锁屏上时才隐藏。
     */
    private fun isShadeOpen(): Boolean {
        if (isKeyguardLocked()) return true
        // ColorOS 自己的下拉比例最可信：任一侧 >0 就显示。
        if (hasFraction) return shadeFraction > SHADE_THRESHOLD
        val interactor = expansionInteractor
        if (interactor != null) {
            val tracking =
                runCatching { isTrackingMethod?.invoke(interactor) as? Boolean }.getOrNull()
            val collapsed =
                runCatching { isFullyCollapsedMethod?.invoke(interactor) as? Boolean }.getOrNull()
            if (tracking == true) return true
            if (collapsed != null) return !collapsed
        }
        if (shadeFraction > SHADE_THRESHOLD) return true
        // 状态未知：保持当前判断（默认为显示）。
        return shadeOpen || expansionInteractor == null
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
        val root = rootView ?: return
        scheduleTreeDump(root.rootView)
        shadeOpen = isShadeOpen()
        refreshReveal()
        val collapsed = !shadeOpen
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
        // 整条状态栏：alpha 0（保留触摸，手势还能下拉）+ 把能单独控制的部件全部隐藏。
        hideByAlpha(root, "status_bar", StatusIconOption.StatusBar.key, collapsed)
        hideById(root, "notification_icon_area", StatusIconOption.StatusBar.key, collapsed)
        // 独立视图：时钟 / 电池（也可能走 slot，这里是 id 兜底）。
        hideById(root, "clock", StatusIconOption.Clock.key, collapsed)
        hideById(root, "battery", StatusIconOption.Battery.key, collapsed)
        // 直接把整个窗口扫一遍：主状态栏、下拉镜像、重建出来的实例都不会漏。
        // 之前只处理 setVisibleState 见过的实例，信号格（mobile/stacked_mobile）在重建后没被捕获，
        // 表现为「信号藏不掉/只剩一个小点、空间也挤不掉」。
        sweepWindow(root)
        applyTypeText(root, collapsed)
        if (reportedSlots.isNotEmpty()) {
            ModuleLog.debug("Free") { "HIDE_ICON_APPLY_n" + hidden.size + "_c" + collapsed }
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


    /** 遍历窗口里的所有图标视图：StatusBarIconView / NetworkSpeedView / StatClock，按条件 GONE。 */
    private fun sweepWindow(root: View) {
        val window = root.rootView as? android.view.ViewGroup ?: return
        val queue = ArrayDeque<View>()
        queue.add(window)
        var visited = 0
        while (queue.isNotEmpty() && visited < 900) {
            val view = queue.removeFirst()
            visited++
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
        if (hidden.isEmpty()) return
        handler.postDelayed(tick, TICK_INTERVAL_MS)
    }

    private val tick =
        object : Runnable {
            override fun run() {
                if (hidden.isEmpty()) return
                // 先刷新「是否已下拉」，再套用；手指刚动一点也会立刻显示。
                shadeOpen = isShadeOpen()
                runCatching { apply() }
                handler.postDelayed(this, TICK_INTERVAL_MS)
            }
        }

    /** slot → 选项 key；ColorOS 的 slot 名不完全固定，用关键字匹配。 */
    private fun matchKey(slot: String): String? {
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
        const val SOURCE_NOTIFICATION = 0
        const val SOURCE_CONTROLS = 1

        /** 手指往下移动超过这个像素就认为在拉面板。 */
        const val TOUCH_PULL_THRESHOLD_PX = 12f

        /** 抬手后等面板落定再校正状态。 */
        const val TOUCH_SETTLE_MS = 500L
    }
}
