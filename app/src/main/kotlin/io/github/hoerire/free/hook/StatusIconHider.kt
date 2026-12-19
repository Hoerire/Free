package io.github.hoerire.free.hook

import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import io.github.hoerire.free.config.StatusIconOption
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.log.VerboseLog
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicBoolean
import io.github.hoerire.free.config.KnownPackages

/**
 * 隐藏图标：状态栏收起时隐藏选中的图标，通知面板一开始下拉就全部恢复。
 *
 * 实现分两类：
 * 1. **slot 图标**：`StatusBarIconView` 的 slot（蓝牙、闹钟、耳机、静音…），
 *    hook `setVisibleState`，宿主每次更新可见状态后按名单把视图设成 GONE；
 * 2. **独立视图**：实时网速是 `id/network_speed`，单独按 id 处理。
 *
 * 「下拉恢复」由 `ShadeExpansionStateManager.onPanelExpansionChanged` 的 fraction 驱动：
 * fraction > 0 即恢复被隐藏的视图，回到 0 再重新隐藏。
 *
 * 仅隐藏本模块主动修改过的视图；恢复时亦按宿主自身的 visibleState 判断，
 * 避免强制显示系统本不应显示的图标（例如未插耳机）。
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
     * （r23 实测手势下拉时 fraction 始终为 0），改用 `PanelExpansionInteractor`：
     * `isTracking()` 为 true 或 `isFullyCollapsed()` 为 false 即视为已下拉；
     * 手指刚开始移动即恢复显示，无需完整展开。
     */
    @Volatile
    private var shadeOpen = false

    // ColorOS 的「通知中心 / 控制中心」各自发布下拉比例，取两者的最大值。
    @Volatile
    private var notificationFraction = 0f

    @Volatile
    private var controlsFraction = 0f

    /** 是否已收到 Oplus 的下拉比例；未收到时采用安全默认（显示）。 */
    @Volatile
    private var hasFraction = false

    @Volatile
    private var expansionInteractor: Any? = null

    private var isTrackingMethod: java.lang.reflect.Method? = null
    private var isFullyCollapsedMethod: java.lang.reflect.Method? = null

    @Volatile
    private var rootView: View? = null

    private val handler = Handler(Looper.getMainLooper())

    /** 一次性视图树诊断：仅在首次 apply 后执行一次，用于确认图标的实际绘制者。 */
    private val treeDumped = AtomicBoolean()

    /**
     * 绘制层用的预计算表：视图 → 选项 key。
     *
     * [StatusIconVisibility] 在 drawChild / 镜像帧 dispatchDraw 中仅查询该表，
     * 不在绘制路径上执行反射；该表由此处的 200ms 扫描与 setVisibleState 回调填充。
     */
    private val drawKeys = Collections.synchronizedMap(WeakHashMap<View, String>())


    /** 本模块主动隐藏的视图；仅恢复这些，不改动宿主自身的隐藏逻辑。 */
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
     * 宿主重排（VPN/信号图标增减、制式文字变宽）后旧补位基准失效；
     * 签名变化时先还原补位、触发一次布局，下一拍按新宽度重算。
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
     * 在 VM getter 中读取：该读取发生在 Compose 组合内，会被记录为依赖；
     * apply() 写值即可触发重组，箭头才会随收起/下拉变化，而非停留在组合时的状态。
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
            val next = snapshot.hiddenStatusIconsEffective.toSet()
            val changed = next != hidden
            hidden = next
            // 勾选/取消/总开关变化立即生效：使绘制层将旧 display list 标脏，下一次绘制按新名单执行。
            if (changed || !snapshot.enabled) requestPresentationInvalidate()
            if (!snapshot.enabled) {
                // 总开关关闭：在主线程清掉遗留的空档补位。
                handler.post { runCatching { applyShifts() } }
            }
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
        // 绑定图标包装（Compose 信号格 / 非 Compose 的 WiFi 单图标）：按它自己的
        // setVisibleState 登记，不依赖 sweep 扫到哪个窗口。
        runCatching { hookBindableIconViews(classLoader) }
            .onFailure { ModuleLog.warn("HIDE_ICON_WRAPPER_FAILED", it) }
        // Compose 层 alpha 钩子已不再使用：其 graphicsLayer 在「取消隐藏」时不一定重组，
        // 易使制式文字/箭头永久停在 alpha=0；现改由 applyComposeAlpha 直接为
        // 包装内的 ComposeView 设置 View alpha（每 200ms 跟随 reveal，可可靠还原）。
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
     * 不 hook 构造器：通过其自身 getter 获取 `this` 更稳定（实现类由 Dagger 创建，
     * getter 在 UI 每次刷新时均被调用）。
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
     * 随下拉比例连续变化：收起时按比例淡出，下拉时按比例淡入，
     * 不再因状态翻转而整块突变。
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
     * 顺序至关重要：**面板交互对象最可信**，fraction 仅作连续动画补充。
     * r51~r53 实测：Oplus 的 fraction 回调可能停在 0（重启/通知中心不回调）；
     * 一旦 hasFraction 为 true 即仅信 fraction，会使图标「永久隐藏」、下拉也不恢复。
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
     * 除已套用 alpha 的容器外，还须将**所有已登记图标的父容器**一并标脏：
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

    /** 是否该隐藏某个选项：必须「选中 + 收起 + 非锁屏」。 */
    private fun shouldHide(key: String): Boolean = selected(key) && !shadeOpen && !isKeyguardLocked()

    /**
     * 网络制式（5G/4G 文字）：单独勾「网络制式」时把 getNetworkTypeTextInfo 置空（组合期兜底）。
     * 勾选「信号」时完全放行，整组隐藏由信号包装负责。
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
     * 追加一个 graphicsLayer；alpha 读取宿主侧 snapshot state，apply() 每 200ms 写入一次
     * drawReveal(NetworkType)。写入 snapshot state 会触发读取它的图层重放，
     * 无需整棵 Compose 重组，也不会出现「图层停住不恢复」。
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
     * 单独勾选「网络指示」时使其返回 false（宿主自身不再绘制箭头容器）。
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
                // 仅接管返回布尔的方法。CellularIconViewModel 的同名 getter 返回
                // kotlinx.coroutines.flow.Flow（已通过反编译核对），强行将返回值改为 false
                // 会在 LSPosed 桥接层抛 ClassCastException（Return value's type ...
                // does not match the hooked method），直接导致 SystemUI 崩溃。
                // 2026-12-06 的「重启框架后首次解锁二次锁屏」即由该崩溃引起：SystemUI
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
     * - 控制中心：`OplusSeparateNotificationAndQSExImpl.updateQSExpandFraction(F,F,Z)` 的参数 0
     *   （ColorOS 17 为 3 参；ColorOS 15/16 为 4 参 F,F,F,Z，按方法名 + 首参 Float 兼容两种）；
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
            // ColorOS 17 的方法签名是 (F,F,Z)，旧版是 (F,F,F,Z)。此前按固定 4 参 getMethod，
            // 在 17 上直接 NoSuchMethodException：控制中心比例从未上报，展开控制中心时
            // 主状态栏仍按收起态隐藏。改为按方法名 + 首参 Float 匹配全部重载。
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

    /** 记录某一侧的下拉比例；两边取最大值，任一 >0 即显示。 */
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
        if (hasFraction) {
            revealAnimator?.cancel()
            val target = shadeFraction.coerceIn(0f, 1f)
            // 比例未变则不标脏：展开后每帧重复 1.0 属常态。
            if (kotlin.math.abs(target - reveal) >= 0.001f) {
                reveal = target
                notifyPresentation()
            }
        }
        // 状态栏滚动条仅关注「面板是否展开」：fraction > 0 立即上报（手指开始移动即暂停），
        // 归零亦直接确认收起；interactor / 触摸兜底会在 apply 中再校正一次，
        // 避免 fraction 卡在非 0 时永不恢复。
        val expandedBefore = ShadePanelState.isExpanded
        ShadePanelState.onFraction(shadeFraction)
        // fraction 归零是「面板已收起」的可靠信号；不可仅等待 interactor/apply 采样，
        // 否则在没有隐藏图标时 apply 不执行，滚动条将永久处于暂停状态。
        if (shadeFraction <= SHADE_THRESHOLD) ShadePanelState.onExpanded(false)
        // apply() 逐帧执行正是掉帧来源：仅在展开状态翻转或彻底收起的那一拍重排；
        // 中间帧的图标淡入淡出由 reveal 逐帧推进。
        if (shadeFraction <= SHADE_THRESHOLD || !expandedBefore) postApply()
    }

    /**
     * 触摸兜底：只要在状态栏/通知栏窗口里开始向上抹动（下拉），马上视为「已下拉」。
     *
     * ColorOS 17 的手势下拉在 `PanelExpansionInteractor` 中不一定能立即读到；
     * 该通道保证「下拉即显示」，抬手 500ms 后再以真实面板状态校正一次。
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
                                    // 手指越过阈值即通知滚动条，不等 fraction / 200ms 采样。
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
                                        // 信号格这类图标的实际绘制者为外层 Compose 包装；
                                        // 此处按内层 dot 的 slot 一并登记包装层，
                                        // 不依赖 sweep 是否扫到当前窗口（否则偶发暴露）。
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
     * 绑定图标包装（Compose 信号格 / 非 Compose 的 WiFi 单图标）：它自己是容器的直接
     * 子视图，但内部 dotView 才有 slot。直接挂载包装层的 setVisibleState：任意窗口中的
     * 实例都会在绑定/更新时登记，不再依赖 sweepWindow 是否恰好扫到该窗口。
     *
     * WiFi 的非 Compose 包装（SingleBindableStatusBarIconView / ModernStatusBarWifiView）
     * 此前不在名单里：既不被 hookIconView（只挂老 StatusBarIconView）覆盖，也不被 sweep
     * 的通用 slot 分支回退到 dot，导致勾「信号」只隐藏蜂窝、漏掉 WiFi。
     */
    private fun hookBindableIconViews(classLoader: ClassLoader) {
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
                        roots[view.rootView] = true
                        rootView = view.rootView
                        // 先按子树 dotView 的 slot 归属；独立 WiFi 视图无 dot 时回退自身 getSlot。
                        val key = nestedSlotKey(view) ?: slotOf(view)?.let { matchKey(it) }
                        key?.let { registerDrawKey(view, it) }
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
     * 状态栏滚动条据此决定是否暂停：锁屏时状态栏本不应滚动，
     * 但锁屏状态不得污染面板状态，否则解锁后没有 apply 将永久暂停。
     */
    private fun isPanelExpanded(): Boolean {
        val interactor = expansionInteractor
        if (interactor != null) {
            val tracking =
                runCatching { isTrackingMethod?.invoke(interactor) as? Boolean }.getOrNull()
            val collapsed =
                runCatching { isFullyCollapsedMethod?.invoke(interactor) as? Boolean }.getOrNull()
            panelExpandedByInteractor(
                tracking,
                collapsed,
                hasFraction,
                shadeFraction,
                SHADE_THRESHOLD,
            )?.let { return it }
        }
        if (hasFraction) return shadeFraction > SHADE_THRESHOLD
        return shadeFraction > SHADE_THRESHOLD || shadeOpen
    }

    /**
     * 面板是否已下拉。
     *
     * 安全默认为「已下拉」：读不到状态时宁可显示，不可永久隐藏（r22~r25 的教训）。
     * 仅在明确取得 `isFullyCollapsed == true` 且不在锁屏上时才隐藏。
     */
    private fun isShadeOpen(): Boolean {
        if (isKeyguardLocked()) return true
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
            panelExpandedByInteractor(
                tracking,
                collapsed,
                hasFraction,
                shadeFraction,
                SHADE_THRESHOLD,
            )?.let { return it }
        }
        // 没有交互对象时才退回 Oplus 的下拉比例（它可能停在 0，不能当唯一依据）。
        if (hasFraction) return shadeFraction > SHADE_THRESHOLD
        if (shadeFraction > SHADE_THRESHOLD) return true
        return shadeOpen
    }

    /**
     * 容器 onLayout 之后按真实布局补位（见 shiftChildren）。
     *
     * 补位必须写入视图自身的 translationX：收起态状态栏由无缝镜像绘制，
     * 父容器 drawChild / canvas.translate 不进入镜像的 display list，修改后不可见。
     */
    private fun hookContainerLayout(group: android.view.ViewGroup) {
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
     * 不可直接保存 child.translationX：其可能已包含上一轮补位（宿主 layout 不重置
     * translationX），用作基准会逐轮翻倍。以 IconShiftBase 区分
     * 「本模块写入值」与「宿主写入值」。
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
     * 本模块的 updateStates hook 随即按新基准补位。等同于「下拉一次状态栏」的手工修复。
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
        ModuleLog.debug(ModuleLog.TAG) { builder.toString() }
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
        // 无隐藏图标且上一轮无补位：不修改 translationX，
        // 避免与宿主的图标入场动画争用属性。
        if (!isHidingAnything() && !shiftActive) return false
        val layoutSignature = groupSignature(group)
        if (layoutSignature != lastGroupSignature) {
            lastGroupSignature = layoutSignature
            logGroupLayout(group)
            // 宿主刚重排：先清零补位、由宿主通过 updateStates() 重算槽位，
            // 再按新槽位补位。直接还原到旧基准会使定位图标所在格计算错误
            // （实测：重启 SystemUI 后首次定位必现叠位）。
            resetHostSlots(group)
            return false
        }
        ensureBaseTranslations(group)
        val factor = if (isHidingAnything()) 1f - revealProgress() else 0f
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
        val holes = ArrayList<FloatArray>()
        if (factor > 0.01f) {
            for (index in 0 until group.childCount) {
                val child = group.getChildAt(index)
                if (child.visibility == View.GONE || child.width <= 0) continue
                // 动画中的格子位置仍为中间值，不可作为空档依据。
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
            // 宿主正在移动该格：本拍不写入，待其落位后下一拍按新基准补位。
            // 写入会使宿主动画中断在中途，位置停在旧槽位。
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
                // 宿主在 updateStates 中会对 translationX 启动 200ms 属性动画；
                // 动画的下一帧会将刚写入的补位覆盖回槽位，表现为「先空一格、
                // 稍后才收回」。写入补位前先取消该 X 动画，使补位保持。
                if (cancelTranslationXAnimation(child, group)) cancelled++
                child.translationX = target
                changed = true
            }
            // 记录「这一轮我们写了多少」：下一次 onLayout 靠它把宿主基准和自己的补位分开。
            appliedTargets[child] = target
        }
        if (changed) {
            // translationX 变化仅使子视图自身脏；无缝镜像帧读取父容器录制的
            // display list，因此此处显式标脏一次，保证下一帧按补位后的位置重录。
            group.invalidate()
            // reveal 动画期间 notifyPresentation() 每帧已标脏镜像帧，不再重复 post；
            // 动画结束后的补位变化（宿主动画覆盖后重补）需额外标脏一次。
            if (revealAnimator?.isRunning != true) scheduleShiftInvalidate()
        }
        val signature = "h" + holes.size + "_s" + (if (anyShift) 1 else 0) +
            "_c" + cancelled + "_r" + rebased + "_f" + (if (factor >= 0.999f) 1 else 0)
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
     * 仅识别「非本模块写入的值」：[appliedTargets] 记录上一轮写入的目标值；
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
        handler.post {
            shiftInvalidatePosted = false
            runCatching { requestPresentationInvalidate() }
        }
    }

    /** 一次性输出容器与子视图几何，用来核对补位基准（l=宿主 left，x=含 translationX）。 */
    private fun dumpShift(group: android.view.ViewGroup) {
        if (!VerboseLog.enabled) return
        val loc = IntArray(2)
        runCatching { group.getLocationOnScreen(loc) }
        // raw：绕过 ModuleLog.info 的 stableKey 去重（"_l0" 会使多个容器 key 冲突）；
        // 每个容器仅 dump 一次，不会刷屏。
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
            OemReflection.currentApplicationContext()
                ?.getSystemService(android.app.KeyguardManager::class.java)
                ?.isKeyguardLocked == true
        }.getOrDefault(false)

    private fun apply() {
        // 每个窗口均需处理，但**仅主状态栏**参与「收起/展开」判定。
        // 此前所有窗口共用 shadeOpen/reveal：面板窗口将 shadeOpen 置 true、
        // 主状态栏又置回 false，200ms 一轮反复翻转，导致所有被隐藏图标闪烁。
        val all = synchronized(roots) { ArrayList(roots.keys) }
        val mainRoot = all.firstOrNull { it.rootView.javaClass.name.contains("StatusBarWindowView") }
        applySerial++
        // 主状态栏每拍扫描；面板/控制中心/锁屏等二十余个窗口每 2 秒扫描一次即可。
        // 此前每 200ms 对全部窗口整树扫描（实测 60+ 次/秒），下拉动画期间明显掉帧。
        val sweepOthers = forceSweep || applySerial % 10 == 0
        if (sweepOthers) forceSweep = false
        if (mainRoot != null) runCatching { applyTo(mainRoot, true) }
        if (!sweepOthers) return
        for (root in all) {
            if (root === mainRoot) continue
            // 不存在于屏幕的窗口不扫描：下拉栏收起时其视图树有近两千个视图，
            // 每 2 秒整树扫描会恰好卡在滚动动画的某一帧（实测每两秒卡顿一次）。
            val view = root.rootView
            if (!view.isShown) continue
            if (!ShadePanelState.isExpanded && view.javaClass.name.contains("NotificationShade")) {
                continue
            }
            runCatching { applyTo(root, false) }
        }
    }

    private fun applyTo(root: View, mainBar: Boolean) {
        // 兜底：设置变化依赖 App 广播；广播丢失或进程未收到时，此处每 2 秒重读一次，
        // 避免「关闭开关后图标不恢复」需重启才生效。
        val nowMs = android.os.SystemClock.uptimeMillis()
        if (nowMs - lastConfigReload > CONFIG_RELOAD_FALLBACK_MS) {
            lastConfigReload = nowMs
            runCatching { configuration.forceReload() }
        }
        // 补位必须每拍执行：宿主在 onLayout 之外重算槽位、属性动画结束时均会将
        // translationX 覆盖回槽位；仅在 hook 成功时执行会使失败设备始终无法补位。
        if (mainBar) applyShifts()
        scheduleTreeDump(root.rootView)
        // 仅主状态栏更新全局展开状态；下拉/控制中心/锁屏头部一律按「展开」处理，
        // 既不参与隐藏，也不会反向修改主状态栏的 reveal。
        if (mainBar) {
            shadeOpen = isShadeOpen()
            // 周期采样是收起判定的兜底：须由 interactor 确认完全收起后才允许滚动条恢复。
            // 此处采用面板状态而非 shadeOpen；后者将锁屏也计入「展开」，
            // 锁屏解锁后若无 apply，会使滚动条永久停留在暂停状态。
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
            // 合并布局箭头：写入布尔 state，读取其 getter 会触发重组。
            // 整组「信号」由绘制层隐藏时固定写入 true（完全交给宿主），不随面板翻转：
            // 箭头容器宽度跟随该值（实测 86 ↔ 88 px）；面板每次展开/收起各改一次，
            // 图标容器就要多排一次版。收起时补位又被宿主对旧槽位的 200ms 动画阻挡，
            // 须待动画结束才补上，相邻图标表现为先停留原位、再一次性跳转。
            // 整组本身 alpha=0，箭头按宿主原生逻辑显示/隐藏即可，与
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
                    KnownPackages.SYSTEM_UI,
                )
            }.getOrDefault(0)
        if (speedId != 0) {
            val speed = runCatching { root.rootView.findViewById<View>(speedId) }.getOrNull()
            if (speed != null) {
                // 只登记；可见性交给绘制层，宿主自己的 setVisibleState 保持原样。
                registerDrawKey(speed, StatusIconOption.NetSpeed.key)
            }
        }
        // 可见性类隐藏仅由主状态栏窗口执行。
        // 此前每个窗口均执行：面板窗口的 applyTo(collapsed=false) 会还原同一批视图，
        // 主状态栏再隐藏，200ms 一轮反复翻转，电池/时钟宽度始终无法收回。
        if (mainBar) {
            // 整条状态栏：alpha 0（保留触摸，手势还能下拉）+ 把能单独控制的部件全部隐藏。
            hideByAlpha(root, "status_bar", StatusIconOption.StatusBar.key, collapsed)
            hideById(root, "notification_icon_area", StatusIconOption.StatusBar.key, collapsed)
            // 独立视图：时钟 / 电池（也可能走 slot，这里是 id 兜底）。
            // 采用真实可见性隐藏，宿主重排后自然收回空档（与系统自带的「时钟/电池不显示」一致）。
            hideClockVisibility(root, collapsed)
            hideByIdVisibility(root, "battery", StatusIconOption.Battery.key, collapsed)
        }
        // 直接扫描整个窗口：主状态栏、下拉镜像及重建的实例均不会遗漏。
        // 此前仅处理 setVisibleState 见过的实例，信号格（mobile/stacked_mobile）重建后未被捕获，
        // 表现为「信号无法隐藏/仅剩一个小点、空间也无法压缩」。
        sweepWindow(root)
        applyComposeAlpha()
        if (mainBar) applyTypeText(root, collapsed)
        // 每 200ms 每个窗口输出一行会使日志达到 60+ 行/秒（实测 5 分钟 1.9 万行），
        // 诊断模式开启时本身就会掉帧；因此仅在状态变化时输出。
        if (mainBar && reportedSlots.isNotEmpty() &&
            (hidden.size != lastApplyHiddenCount || collapsed != lastApplyCollapsed)
        ) {
            lastApplyHiddenCount = hidden.size
            lastApplyCollapsed = collapsed
            ModuleLog.debug(ModuleLog.TAG) { "HIDE_ICON_APPLY_n" + hidden.size + "_c" + collapsed }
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
            // 取消勾选时须将 alpha 设回 1，否则会停留在 0（表现为「关闭开关也无法恢复」）。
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
        // 一次性视图树诊断仅在诊断模式开启时调度。
        if (!VerboseLog.enabled) return
        if (!treeDumped.compareAndSet(false, true)) return
        handler.postDelayed(
            {
                runCatching {
                    if (!VerboseLog.enabled) return@runCatching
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
                    KnownPackages.SYSTEM_UI,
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
            // 通知小图标（NotificationIconContainer）归「单色图标」功能管理；
            // 隐藏图标的登记/补位不得涉及它们，否则会隐藏 DSH 等通知图标并留下空槽位。
            if (inNotificationIconArea(view)) continue
            val name = view.javaClass.name
            val key =
                when {
                    name.contains("StatClock") -> StatusIconOption.Clock.key
                    name.contains("NetworkSpeedView") -> StatusIconOption.NetSpeed.key
                    // 非 Compose 绑定包装（WiFi）：类名含「StatusBarIconView」子串，必须抢在
                    // 通用 slot 分支之前分流；自身 getSlot 取不到时回退子树 dotView 的 slot，
                    // 否则被通用分支遮蔽、永远登记不上（蜂窝 Compose 包装走下面的 Compose 分支）。
                    isBindableStatusIconWrapper(name) ->
                        slotOf(view)?.let { matchKey(it) } ?: nestedSlotKey(view)
                    name.contains("StatusBarIconView") ->
                        slotOf(view)?.let { matchKey(it) }
                    // 图标外层包装（StatIconView 等）本身无 slot，实际的 StatusBarIconView 位于内层。
                    // 容器布局使用包装层，因此必须将包装层一并归属到 slot：
                    // 否则既无法在绘制层隐藏（内层已隐藏），也不会计入补位宽度（r47 仍余一格空白的根因）。
                    name.contains("ComposeIconView") -> nestedSlotKey(view)
                    name.contains("StatIconView") ->
                        slotOf(view)?.let { matchKey(it) } ?: nestedSlotKey(view)
                    else -> null
                }
            if (key != null) {
                // 仅登记，不修改 visibility，使补位能取得真实宽度。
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
                root.rootView.resources.getIdentifier(idName, "id", KnownPackages.SYSTEM_UI)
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
     * 宿主对可见性变化会重新布局，隐藏项占用的宽度自然收回；
     * 同时仍登记绘制层，镜像帧（复用 display list）继续按 alpha 隐藏。
     * 仅还原本模块修改过的视图，宿主自身的 GONE（如系统设置中已关闭电池）不会被强制显示。
     */
    private fun hideByIdVisibility(root: View, idName: String, key: String, collapsed: Boolean) {
        val id =
            runCatching {
                root.rootView.resources.getIdentifier(idName, "id", KnownPackages.SYSTEM_UI)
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
     * 改按类名（StatClock / ClockTimeView）查找叶子视图，并以真实可见性隐藏。
     *
     * 绘制层仍会标脏/隐藏它（sweep 已登记），此处仅负责触发宿主重排、收回宽度。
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
        registerDrawKey(view, key)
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
        if (hidden.isEmpty() && !shiftActive) return
        handler.postDelayed(tick, TICK_INTERVAL_MS)
    }

    private val tick =
        object : Runnable {
            override fun run() {
                if (hidden.isEmpty() && !shiftActive) return
                // 先刷新「是否已下拉」再应用；手指刚开始移动亦立即显示。
                shadeOpen = isShadeOpen()
                runCatching { apply() }
                if (hidden.isEmpty() && !shiftActive) return
                handler.postDelayed(this, TICK_INTERVAL_MS)
            }
        }

    /** slot → 选项 key；ColorOS 的 slot 名不完全固定，用关键字匹配。 */
    private fun matchKey(slot: String): String? {
        // 通知小图标的 slot 为「包名/0x…」。包名中可能含 mobile（app.dsh.mobile、
        // com.tencent.mobileqq），会被误判为「信号」而隐藏，此为 DSH/QQ 图标消失的原因。
        if (slot.contains("/0x")) return null
        val name = slot.lowercase()
        fun any(vararg parts: String) = parts.any { name.contains(it) }
        return when {
            // mobile / stacked_mobile 都是蜂窝图标（信号格；大号制式时同一视图内绘制）。
            any("mobile") -> StatusIconOption.Signal.key
            // vowifi 是 Wi-Fi 通话，不应被 WiFi 匹配误伤。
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
        /**
         * 绑定图标包装类：Compose 变体（信号格）与非 Compose 变体（WiFi 单图标），
         * 含系统基类与 Oplus 子类。均继承 ModernStatusBarView，内部 dotView 才带 slot。
         */
        val BINDABLE_ICON_VIEW_CLASSES =
            listOf(
                "com.android.systemui.statusbar.pipeline.shared.ui.view" +
                    ".SingleBindableStatusBarComposeIconView",
                "com.oplus.systemui.statusbar.pipeline.shared.ui.view" +
                    ".OplusSingleBindableStatusBarComposeIconView",
                // 非 Compose 单图标包装：ColorOS 15/16/17 堆叠管线的 WiFi 走这里，
                // 既非老 StatusBarIconView 也不含 Compose，此前两条捕获链都漏掉它。
                "com.android.systemui.statusbar.pipeline.shared.ui.view" +
                    ".SingleBindableStatusBarIconView",
                // 个别配置改用独立 WiFi 视图（new_status_bar_wifi_group，同样继承 ModernStatusBarView）。
                "com.android.systemui.statusbar.pipeline.wifi.ui.view" +
                    ".ModernStatusBarWifiView",
                "com.oplus.systemui.statusbar.phone.signal.widget" +
                    ".OplusModernStatusBarWifiView",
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

/**
 * 非 Compose 的绑定图标包装（WiFi 等单图标）类名判定，供 [StatusIconHider] 的 sweep 分流。
 *
 * 这类视图继承 ModernStatusBarView（FrameLayout），自身不是 StatusBarIconView，但类名里
 * 含「StatusBarIconView」子串，会被 sweep 的通用 slot 分支抢先命中；而真正带 slot 的是其
 * 内部 dotView（StatusBarIconView）。因此必须用本判定把它们在通用 slot 分支**之前**分流到
 * 「自身 slot 失败再回退子树 dot」的绑定包装分支，否则 WiFi 永远登记不上、勾「信号」只隐藏
 * 蜂窝。蜂窝 Compose 包装类名不含「StatusBarIconView」（中间隔着 Compose），走 Compose 分支，
 * 不受本判定影响；老 StatusBarIconView / StatIconView 自身 getSlot 可用，亦不被本判定命中。
 *
 * 纯字符串逻辑，不触碰 View，便于 JVM 单测核对分支顺序。
 */
internal fun isBindableStatusIconWrapper(className: String): Boolean =
    className.contains("BindableStatusBarIconView") ||
        className.contains("ModernStatusBarWifiView")

/**
 * 从宿主类里找出控制中心下拉比例回调方法。
 *
 * ColorOS 17 为 `updateQSExpandFraction(float, float, boolean)`（3 参），
 * ColorOS 15/16 为 `updateQSExpandFraction(float, float, float, boolean)`（4 参）；
 * 按方法名 + 首参 Float 匹配全部重载，避免固定签名导致 17 上 NoSuchMethodException。
 */
internal fun findQsFractionMethods(type: Class<*>): List<java.lang.reflect.Method> =
    type.declaredMethods.filter {
        it.name == "updateQSExpandFraction" &&
            it.parameterCount >= 1 &&
            it.parameterTypes[0] == Float::class.javaPrimitiveType
    }

/**
 * 合并面板交互对象与 Oplus 下拉比例对「已展开」的判定。
 *
 * 分离式面板下交互对象（PanelExpansionInteractor）可能只反映通知中心，
 * 控制中心展开时 isFullyCollapsed 仍返回 true；此时只要 Oplus 比例大于阈值，
 * 也应视为已展开（安全方向：宁可显示，不可永久隐藏）。返回 null 表示交互对象
 * 未给出有效结论，调用方继续按比例兜底。
 */
internal fun panelExpandedByInteractor(
    tracking: Boolean?,
    fullyCollapsed: Boolean?,
    hasFraction: Boolean,
    fraction: Float,
    threshold: Float,
): Boolean? =
    when {
        tracking == true -> true
        fullyCollapsed != null ->
            !fullyCollapsed || (hasFraction && fraction > threshold)
        else -> null
    }
