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
