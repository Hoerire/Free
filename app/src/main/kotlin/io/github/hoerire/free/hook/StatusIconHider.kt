package io.github.hoerire.free.hook

import android.os.Handler
import android.os.Looper
import android.view.View
import io.github.hoerire.free.config.StatusIconOption
import io.github.hoerire.free.logic.StatusIconPanelPolicy
import io.github.hoerire.free.logic.StatusIconSelection
import io.github.hoerire.free.log.ModuleLog
import io.github.libxposed.api.XposedModule
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicBoolean
import io.github.hoerire.free.runtime.ProcessConfiguration
import io.github.hoerire.free.runtime.OemReflection
import io.github.hoerire.free.runtime.ShadePanelState
import android.view.MotionEvent
import io.github.libxposed.api.XposedInterface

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

    /** 非主状态栏窗口的扫描节流计数（每 10 拍扫描一次）。 */
    private var applySerial = 0

    /** 设置 / 窗口变化时强制下一拍扫描全部窗口。 */
    @Volatile
    private var forceSweep = true

    private val installed = AtomicBoolean()

    // 协作类在构造期建立：configuration.observe 会在 install() 内同步回调，届时它们必须已就绪。
    private val panel = StatusPanelExpansionHook(module, this)
    private val shift = StatusIconLayoutShift(module, this)
    private val registry = StatusIconWindowRegistry(module, this, shift)
    private val network = StatusIconNetworkHook(module, this)
    private val diagnostics = StatusIconTreeDiagnostics(handler)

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
        keyguardLocked = isKeyguardLocked()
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
        diagnostics.scheduleTreeDump(root.rootView)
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
            (hidden.size != lastApplyHiddenCount || collapsed != lastApplyCollapsed)
        ) {
            lastApplyHiddenCount = hidden.size
            lastApplyCollapsed = collapsed
            ModuleLog.debug(ModuleLog.TAG) { "HIDE_ICON_APPLY_n" + hidden.size + "_c" + collapsed }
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
