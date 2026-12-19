package io.github.hoerire.free.bubble

import android.content.Context
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.service.notification.StatusBarNotification
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import io.github.hoerire.free.config.KnownPackages
import io.github.hoerire.free.config.StatusTickerIconMode
import io.github.hoerire.free.logic.TickerAdmission
import io.github.hoerire.free.logic.TickerAdmission.Verdict
import io.github.hoerire.free.logic.TickerHandoff
import io.github.hoerire.free.logic.TickerHandoff.Finished
import io.github.hoerire.free.logic.TickerHandoff.Located
import io.github.hoerire.free.logic.TickerHandoff.Stop
import io.github.hoerire.free.logic.TickerPanelRules
import io.github.hoerire.free.logic.TickerPanelSkipLatch
import io.github.hoerire.free.logic.TickerRoundGuard
import io.github.hoerire.free.logic.TickerScanPolicy
import io.github.hoerire.free.platform.coloros.ColorOsPlatform
import io.github.hoerire.free.platform.coloros.ColorOsSupportPolicy
import io.github.hoerire.free.runtime.OemReflection
import io.github.hoerire.free.runtime.ShadePanelState
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 滚动通知的编排：决定一条通知何时进入滚动、何时排队、何时收回。
 *
 * 与气泡通知共用同一条通知管线，但不共用白名单：滚动通知默认对全部应用生效，
 * 某个应用没有开启气泡通知时，状态栏上仍能看到它的通知摘要；不参与的应用由滚动通知的过滤列表指定。
 *
 * 分工：
 * - 准入与轮换的判定在 logic/TickerAdmission 与 logic/TickerHandoff；
 * - 状态栏容器的定位由 [StatusTickerHostLocator] 负责，挂钩由 [StatusTickerHooks] 安装；
 * - 通知字段的读取在 [StatusTickerNotificationReader]，图标样式的生效值来自 [StatusTickerIconModeResolver]；
 * - 显示由 [StatusTickerOverlaySession] 转交给 [StatusScrollOverlay] 及其协作类完成。
 */
internal class StatusTickerController(
    private val context: Context,
    private val module: XposedModule,
    private val settings: () -> BubbleSettings,
    private val logger: (code: String, throwable: Throwable?) -> Unit,
) {
    private val handler = Handler(Looper.getMainLooper())

    /** 正在滚动的通知身份；一轮结束或被停止时清空。 */
    private var tickingIdentity: BubbleIdentity? = null
    private val tickingKey: String? get() = tickingIdentity?.notificationKey

    /** 排队中的那一条：当前一轮结束后接续，或状态栏容器定位后显示。 */
    private var pending: StatusTickerItem? = null

    /** 内容卡展示期间，同应用同用户的滚动通知与排队项都让位给内容卡。 */
    private val previewGate = PreviewTickerGate()

    /**
     * 常驻与音乐通知的重复控制：常驻的非音乐通知同一个 key 只滚一次；
     * 音乐通知按曲目内容指纹判定，换曲目后可以再滚一次，同一曲目的进度刷新不重复滚动。
     */
    private val repeatGate = StatusTickerRepeatGate()

    /** 上一次生效的图标样式：设置变更时据此判断是否需要即时刷新滚动通知的图标。 */
    private var lastIconMode: StatusTickerIconMode? = null

    /** 面板展开期间跳过滚动的诊断码记录资格，规则见 logic/TickerPanelSkipLatch。 */
    private val panelSkipLatch = TickerPanelSkipLatch()

    private val panelListener: (Boolean) -> Unit = { expanded -> onPanelExpansion(expanded) }

    private val display = StatusTickerOverlaySession(context, logger)
    private val hostLocator = StatusTickerHostLocator(context, handler, logger, ::onHostLocated)
    private val notifications = StatusTickerNotificationReader(context)
    private val iconModes = StatusTickerIconModeResolver(logger)
    private val hooks =
        StatusTickerHooks(
            module = module,
            handler = handler,
            logger = logger,
            onCandidateView = { view -> hostLocator.locate(view) },
            onNotificationOpened = ::stopFor,
        )

    fun install(classLoader: ClassLoader) {
        // 面板一展开即停止：既避免与面板动画争用帧，也避免收起后先前的滚动通知覆盖时钟。
        ShadePanelState.addListener(panelListener)
        runCatching { hooks.installFragmentHooks(classLoader) }
            .onFailure { logger("STATUS_TICKER_FRAGMENT_HOOK_FAILED", it) }
        runCatching { hooks.installViewHooks(classLoader) }
            .onFailure { logger("STATUS_TICKER_VIEW_HOOK_FAILED", it) }
        runCatching { hooks.installWindowHooks(classLoader) }
            .onFailure { logger("STATUS_TICKER_WINDOW_HOOK_FAILED", it) }
        runCatching { hooks.installClickHook(classLoader) }
            .onFailure { logger("STATUS_TICKER_CLICK_HOOK_FAILED", it) }
        if (settings().statusScrollActive) hostLocator.ensureScanner()
    }

    fun onPosted(sbn: StatusBarNotification, payload: BubblePayload) {
        val config = settings()
        val accepted =
            when (val verdict = TickerAdmission.screen(
                scrollActive = config.statusScrollActive,
                panelExpanded = { ShadePanelState.isExpanded },
                packageName = { sbn.packageName },
                identity = { BubbleIdentity(it, sbn.userId, sbn.key) },
                excludedKey = { candidate ->
                    candidate.whitelistKey.takeUnless { config.statusScrollAccepts(candidate) }
                },
                previewBlocks = { previewGate.blocks(it) },
                text = { StatusTickerText.compose(payload.title, payload.body) },
            )) {
                Verdict.Inactive -> return
                Verdict.PanelExpanded -> {
                    // 面板展开期间到达的通知一律不滚；同一次展开只记录一行诊断码，避免逐条输出。
                    if (panelSkipLatch.claimPanelSkipLog()) {
                        logger("STATUS_TICKER_SKIP_PANEL", null)
                    }
                    return
                }
                Verdict.NoPackage -> return
                is Verdict.Excluded -> {
                    logger("STATUS_TICKER_SKIP_EXCLUDED_" + verdict.whitelistKey, null)
                    return
                }
                Verdict.PreviewBlocked -> return
                Verdict.BlankText -> return
                is Verdict.Accepted -> verdict
            }
        val identity = accepted.identity
        val music = notifications.isMusic(sbn)
        val persistent = notifications.isPersistent(sbn)
        // 常驻与不可清除的通知（加速器、下载等）每秒刷新进度，滚完一轮又一轮；同一条常驻通知只滚一次。
        // 音乐播放器例外：换曲目时同一条通知 key 更新标题与正文，按曲目内容指纹允许再滚一次，
        // 同一曲目的进度与状态刷新仍然跳过。
        if (TickerAdmission.needsRepeatGate(persistent, music)) {
            val mark = TickerAdmission.repeatKey(sbn.key, identity.packageName, sbn.id)
            val contentKey = TickerAdmission.musicContentKey(music, payload.title, payload.body)
            if (!repeatGate.allow(mark, persistent, music, contentKey)) {
                logger("STATUS_TICKER_SKIP_PERSISTENT_REPEAT", null)
                return
            }
        }
        // 与状态栏的通知图标同源：优先用通知自带的 smallIcon，取不到才退回 payload.icon。
        val icon = notifications.smallIconOf(sbn) ?: payload.icon
        val item =
            StatusTickerItem(
                identity,
                accepted.text,
                icon,
                config.statusScrollRounds,
                config.statusScrollSpeed,
                iconModes.effective(config),
                config.statusTickerDwellSeconds,
                sbn,
            )
        // 同一条通知的更新不打断；正在滚另一条时排队，让当前这一轮先走完。
        if (display.isShowing) {
            if (
                TickerAdmission.whileShowing(sbn.key, tickingKey, music) ==
                TickerAdmission.WhileShowing.DROP
            ) {
                return
            }
            pending = item
            display.finishCurrentRoundSoon()
            return
        }
        val target = hostLocator.host
        if (target == null) {
            // 状态栏容器尚未定位：先排队，定位后由 onHostLocated 接续。
            pending = item
            hostLocator.ensureScanner()
            return
        }
        show(target, item)
    }

    /** 设置关闭或模块关闭时立刻收回滚动通知，正在显示的那一条也一起停止。 */
    fun applySettings(config: BubbleSettings) {
        val iconMode = iconModes.effective(config)
        val iconModeChanged = lastIconMode != iconMode
        lastIconMode = iconMode
        if (!config.statusScrollActive) {
            hostLocator.cancelScan()
            removeAll()
            return
        }
        if (iconModeChanged) {
            // 图标样式切换要即时生效：排队项换成新模式，当前滚动通知立即按新样式重新取图标。
            pending = pending?.copy(iconMode = iconMode)
            display.updateIconMode(iconMode)
        }
        if (hostLocator.host == null) {
            hostLocator.ensureScanner()
        }
    }

    /** 清空当前一轮与排队项，并收回正在显示的滚动通知。 */
    fun removeAll() {
        tickingIdentity = null
        pending = null
        display.dismissNow()
    }

    /**
     * 用户已经查看或打开某条通知：立刻停止它的滚动通知。
     *
     * 只匹配同一个通知 key，正在滚动的是其它通知时不受影响。key 为 null 时不做任何清理：
     * 调用方取不到 key 时让滚动通知自然结束，避免误停其它通知。
     * 排队项同样只处理同 key 的那一条：其它 key 的排队通知在当前一轮停止后接续滚动，不被一并丢弃。
     */
    fun stopFor(key: String?) {
        when (val stop = TickerHandoff.onStop(key, tickingKey, { pending }, { it.key })) {
            Stop.None -> return
            is Stop.StopTicking -> {
                tickingIdentity = null
                pending = null
                display.dismissNow()
                val next =
                    stop.next
                        ?: run {
                            // 没有可接续的排队项：尚未执行的容器扫描一并取消。
                            hostLocator.cancelScan()
                            return
                        }
                val host = hostLocator.host
                if (host != null) {
                    show(host, next)
                } else {
                    // 状态栏容器尚未定位：保留这一条排队并继续扫描，定位后由 onHostLocated 接续。
                    pending = next
                    // 作废当前一轮迟到的结束回调：它会先消费排队项，再因容器未定位而返回，丢掉这一条。
                    display.invalidateRound()
                    hostLocator.ensureScanner()
                }
            }
            Stop.ClearPending -> pending = null
        }
    }

    /** 内容卡开始展示：同应用、同用户的滚动通知与排队项都让位给内容卡。 */
    fun beginPreview(owner: Any, identity: BubbleIdentity) {
        previewGate.begin(owner, identity)
        if (pending?.identity?.let(previewGate::blocks) == true) pending = null
        if (tickingIdentity?.let(previewGate::blocks) == true) {
            tickingIdentity = null
            display.dismissNow()
        }
    }

    fun endPreview(owner: Any) {
        previewGate.end(owner)
    }

    /**
     * 面板（通知中心 / 控制中心）开始展开或已经收起。
     *
     * 展开时当前这一轮彻底结束：排队项、身份和滚动通知一起清掉。
     * 收起后不做任何恢复：旧文案不重新出现，新通知等待下一次 [onPosted]。
     */
    private fun onPanelExpansion(expanded: Boolean) {
        if (expanded) {
            val active = display.isShowing || pending != null
            // 第一帧同步停止绘制：清理消息还没执行时也不画。
            display.suspendDrawing()
            handler.post {
                if (!ShadePanelState.isExpanded) return@post
                pending = null
                tickingIdentity = null
                display.suspendForPanel()
            }
            if (active) logger("STATUS_TICKER_PANEL_SUSPENDED", null)
        } else {
            panelSkipLatch.onPanelCollapsed()
            handler.post {
                if (!ShadePanelState.isExpanded) return@post
                display.resumeAfterPanel()
            }
        }
    }

    /** 开始一轮滚动；面板展开期间或内容卡正在展示同一身份的通知时不开始。 */
    private fun show(host: ViewGroup, item: StatusTickerItem) {
        if (ShadePanelState.isExpanded) return
        if (previewGate.blocks(item.identity)) return
        display.startRound(host, item, ::onFinished)
        tickingIdentity = item.identity
    }

    /** 一轮滚动结束：当前一轮的身份清空，排队的那一条接续显示。 */
    private fun onFinished(round: Int) {
        when (
            val finished =
                TickerHandoff.onRoundFinished(
                    roundIsCurrent = display.isCurrentRound(round),
                    panelExpanded = { ShadePanelState.isExpanded },
                    pending = { pending },
                )
        ) {
            Finished.Stale -> return
            Finished.DropQueued -> {
                tickingIdentity = null
                pending = null
            }
            Finished.Idle -> tickingIdentity = null
            is Finished.ShowQueued -> {
                tickingIdentity = null
                pending = null
                val host = hostLocator.host ?: return
                show(host, finished.item)
            }
        }
    }

    /** 状态栏容器定位完成：有排队项就先显示它，没有就把浮层挂到容器上。 */
    private fun onHostLocated(host: ViewGroup) {
        when (val located = TickerHandoff.onHostLocated(ShadePanelState.isExpanded, pending)) {
            Located.DropQueued -> {
                // 面板展开期间不挂载；收起后新到达的通知会重新进入滚动。
                pending = null
            }
            is Located.ShowQueued -> {
                pending = null
                show(host, located.item)
            }
            Located.AttachOverlay -> display.attachTo(host)
        }
    }
}

/**
 * 滚动通知的挂钩：报出状态栏容器的候选视图，并在通知被点开时通知编排方停止对应的滚动。
 *
 * 四组挂钩各自独立安装，由 StatusTickerController 逐组捕获异常，一组失败不影响其余各组。
 * 候选视图一律经主线程 Handler 投递一次再处理：Fragment 回调（onCreateView、onViewCreated）拿到的视图
 * 在回调返回之后才接入视图树，在挂钩回调内同步解析容器取不到完整的层级。
 *
 * 类查找经 OemReflection.loadOrNull，与按名称加载的语义相同。方法查找只看目标类自身声明的方法，
 * 不用 OemReflection.findMethod：后者沿继承链查找，目标类没有覆写时会挂到父类的方法上，挂钩对象随之改变。
 * 系统界面进程的状态栏类名不取 runtime/OemClasses.kt：该处收录的是 system_server 侧的厂商类。
 */
internal class StatusTickerHooks(
    private val module: XposedModule,
    private val handler: Handler,
    private val logger: (code: String, throwable: Throwable?) -> Unit,
    private val onCandidateView: (view: View) -> Unit,
    private val onNotificationOpened: (key: String) -> Unit,
) {
    /**
     * 状态栏 Fragment 的两个回调：onViewCreated 为主；ColorOS 的部分版本只走 onCreateView，
     * 没有 onViewCreated 回调，因此同时挂钩 onCreateView 的返回值。
     */
    fun installFragmentHooks(classLoader: ClassLoader) {
        var hooked = false
        for (name in FRAGMENT_CLASSES) {
            val cls = OemReflection.loadOrNull(classLoader, name) ?: continue
            for (method in cls.declaredMethods) {
                val types = method.parameterTypes
                if (method.name != "onViewCreated" || types.isEmpty() ||
                    !View::class.java.isAssignableFrom(types[0])
                ) {
                    continue
                }
                method.apply { isAccessible = true }
                module
                    .hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .setId("free.bubble.statusbar.fragment." + name)
                    .intercept { hookCall ->
                        val proceeded = hookCall.proceed()
                        (hookCall.args?.firstOrNull() as? View)?.let { view ->
                            handler.post { onCandidateView(view) }
                        }
                        proceeded
                    }
                hooked = true
                break
            }
            if (hooked) break
        }
        for (name in FRAGMENT_CLASSES) {
            val cls = OemReflection.loadOrNull(classLoader, name) ?: continue
            val method =
                cls.declaredMethods.firstOrNull {
                    it.name == "onCreateView" && View::class.java.isAssignableFrom(it.returnType)
                } ?: continue
            method.apply { isAccessible = true }
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.bubble.statusbar.createview." + name)
                .intercept { hookCall ->
                    val proceeded = hookCall.proceed()
                    (proceeded as? View)?.let { view -> handler.post { onCandidateView(view) } }
                    proceeded
                }
            break
        }
    }

    /** 状态栏视图填充完成：把视图自身作为候选视图报出。 */
    fun installViewHooks(classLoader: ClassLoader) {
        for (name in STATUS_BAR_VIEW_CLASSES) {
            val cls = OemReflection.loadOrNull(classLoader, name) ?: continue
            val method = runCatching { cls.getDeclaredMethod("onFinishInflate") }.getOrNull()
                ?: continue
            method.apply { isAccessible = true }
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.bubble.statusbar.inflate." + name)
                .intercept { hookCall ->
                    val proceeded = hookCall.proceed()
                    (hookCall.thisObject as? View)?.let { view ->
                        handler.post { onCandidateView(view) }
                    }
                    proceeded
                }
        }
    }

    /** 状态栏窗口视图挂到窗口：把视图自身作为候选视图报出。 */
    fun installWindowHooks(classLoader: ClassLoader) {
        for (name in WINDOW_CLASSES) {
            val cls = OemReflection.loadOrNull(classLoader, name) ?: continue
            val method =
                cls.declaredMethods.firstOrNull {
                    it.name == "onAttachedToWindow" && it.parameterCount == 0
                } ?: continue
            method.apply { isAccessible = true }
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.bubble.statusbar.window." + name)
                .intercept { hookCall ->
                    val proceeded = hookCall.proceed()
                    (hookCall.thisObject as? View)?.let { view ->
                        handler.post { onCandidateView(view) }
                    }
                    proceeded
                }
        }
    }

    /**
     * 点开通知时停止这条通知的滚动。
     *
     * 气泡通知关闭、只开启滚动通知时，点开通知横幅走的是系统界面的 NotificationClicker；
     * 通知如果不自动清除，点开后不会被移除，只依赖移除事件停不下滚动。
     *
     * 系统自带的 NotificationClicker 与厂商的 OplusNotificationClicker 各有一个，命中哪个取决于系统版本；
     * 两个都挂钩。同一个点击因此触发两次停止请求，第二次找不到对应的滚动通知，没有副作用。
     */
    fun installClickHook(classLoader: ClassLoader) {
        val classes =
            listOf(
                "com.android.systemui.statusbar.notification.NotificationClicker",
                "com.oplus.systemui.statusbar.notification.OplusNotificationClicker",
            )
        var installed = 0
        for (name in classes) {
            val type = OemReflection.loadOrNull(classLoader, name) ?: continue
            val method =
                runCatching {
                    type.getDeclaredMethod("onClick", View::class.java).apply { isAccessible = true }
                }.getOrNull() ?: continue
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.status_ticker.click." + installed)
                .intercept { hookCall ->
                    runCatching {
                        val key = notificationKeyOf(hookCall.getArg(0))
                        if (key != null) onNotificationOpened(key)
                    }
                    hookCall.proceed()
                }
            installed++
        }
        if (installed == 0) logger("STATUS_TICKER_CLICK_HOOK_MISSING", null)
    }

    /** 点击目标对应的通知 key：先取通知条目的 getKey，取不到再读条目内 StatusBarNotification 的 key。 */
    private fun notificationKeyOf(row: Any?): String? {
        val entry = OemReflection.readField(row, "mEntry") ?: return null
        val direct = OemReflection.callNoArg(entry, "getKey") as? String
        if (direct != null) return direct
        val sbn = OemReflection.readField(entry, "mSbn") ?: return null
        return OemReflection.readField(sbn, "key") as? String
    }

    private companion object {
        val FRAGMENT_CLASSES =
            listOf(
                "com.android.systemui.statusbar.phone.fragment.CollapsedStatusBarFragment",
                "com.oplus.systemui.statusbar.phone.fragment.CollapsedStatusBarFragment",
                "com.oplus.systemui.statusbar.phone.fragment.CollapsedStatusBarFragmentEx",
                "com.oplus.systemui.statusbar.phone.fragment.CollapsedStatusBarFragmentExImpl",
            )

        val STATUS_BAR_VIEW_CLASSES =
            listOf(
                "com.android.systemui.statusbar.phone.PhoneStatusBarView",
                "com.oplus.systemui.statusbar.phone.PhoneStatusBarView",
                "com.oplus.systemui.statusbar.phone.OplusPhoneStatusBarView",
                "com.oplus.systemui.statusbar.phone.OplusPhoneStatusBarViewExImpl",
            )

        val WINDOW_CLASSES =
            listOf(
                "com.android.systemui.statusbar.window.StatusBarWindowView",
                "com.oplus.systemui.statusbar.window.StatusBarWindowView",
                "com.oplus.systemui.statusbar.phone.OplusStatusBarWindowView",
            )
    }
}

/**
 * 滚动通知的状态栏容器定位：把挂钩或扫描取得的候选视图解析成状态栏容器。
 *
 * 候选视图有两个来源：[StatusTickerHooks] 报来的是主要来源；[ensureScanner] 发起的定时扫描用于
 * 挂钩尚未报来候选视图的时段，重试次数由 logic/TickerScanPolicy 限定。
 *
 * 窗口根视图经 WindowManagerGlobal 的公开方法取得，该类用 `Class.forName` 加载：
 * 它是框架公开类，不属于厂商私有成员，不走 runtime/OemReflection 的私有成员查找。
 */
internal class StatusTickerHostLocator(
    private val context: Context,
    private val handler: Handler,
    private val logger: (code: String, throwable: Throwable?) -> Unit,
    private val onLocated: (host: ViewGroup) -> Unit,
) {
    /** 已经解析出的状态栏容器；尚未定位时为 null。 */
    var host: ViewGroup? = null
        private set

    private var scannerAttempts = 0
    private val scanAction = Runnable { scanRoots() }

    /** 需要容器而尚未定位时发起扫描；每次发起都从第一次开始计重试次数。 */
    fun ensureScanner() {
        if (host != null) return
        scannerAttempts = 0
        handler.removeCallbacks(scanAction)
        handler.post(scanAction)
    }

    /** 滚动通知关闭时停止扫描。 */
    fun cancelScan() {
        handler.removeCallbacks(scanAction)
    }

    /** 取得一个候选视图：解析出状态栏容器后登记，并交给 [onLocated]。 */
    fun locate(candidate: View) {
        val host = runCatching { resolveHost(candidate) }.getOrNull() ?: return
        this.host = host
        onLocated(host)
    }

    /**
     * 从候选视图解析状态栏容器，依次取第一个可用的：
     * 状态栏内容区 → 左侧分组 → 时钟视图的父容器 → 候选视图自身。
     */
    private fun resolveHost(view: View): ViewGroup? {
        val candidate = (view as? ViewGroup) ?: return null
        val startId = systemUiResourceId("status_bar_start_side_content", "id")
        val contentId = systemUiResourceId("status_bar_contents", "id")
        val start = startId.takeIf { it != 0 }?.let { candidate.findViewById<View>(it) }
        val content = contentId.takeIf { it != 0 }?.let { candidate.findViewById<View>(it) }
        // 左侧分组（start-side）的宽度随时钟与通知图标的显隐而变化，滚动通知挂在它上面会随之伸缩；
        // 浮层同样受宿主边界裁剪。因此优先使用完整的状态栏内容区：右界固定为屏幕顶部正中间，
        // 不避让胶囊、挖孔与图标。首次 inflate 尚未测量时也保留这一选择，尺寸由后续布局补齐。
        val contentGroup =
            content as? ViewGroup
                ?: contentId.takeIf { it != 0 }
                    ?.let { candidate.rootView.findViewById<View>(it) as? ViewGroup }
        if (contentGroup != null) return contentGroup
        if (start is ViewGroup) return start
        // 资源名被系统改掉时，按时钟视图反查它的父容器。
        val clock = findClockView(candidate)
        return clock?.parent as? ViewGroup ?: candidate
    }

    /** 时钟视图：类名为 ClockView 的视图，或 tag、资源名为 clock 的文本视图。 */
    private fun findClockView(view: View): View? {
        runCatching {
            if (view.javaClass.simpleName == "ClockView") return view
        }
        if (view is TextView) {
            if (view.tag == "clock") return view
            val id = view.id
            if (id != View.NO_ID) {
                runCatching {
                    if (context.resources.getResourceEntryName(id) == "clock") return view
                }
            }
        }
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) {
                findClockView(view.getChildAt(index))?.let { return it }
            }
        }
        return null
    }

    /** 扫描全部窗口根视图；仍未定位且重试次数未用完时，按固定间隔再排一次。 */
    private fun scanRoots() {
        if (host != null) return
        runCatching {
            val global = Class.forName("android.view.WindowManagerGlobal")
            val instance = global.getMethod("getInstance").invoke(null) ?: return
            val views = global.getMethod("getWindowViews").invoke(instance)
            val list = views as? List<*> ?: return
            for (item in list) {
                val windowRoot = item as? View ?: continue
                locate(findStatusBarContents(windowRoot) ?: windowRoot)
            }
        }
            .onFailure { logger("STATUS_TICKER_SCAN_FAILED", it) }
        if (TickerScanPolicy.shouldRetry(host != null, scannerAttempts)) {
            scannerAttempts++
            handler.postDelayed(scanAction, TickerScanPolicy.SCAN_INTERVAL_MS)
        }
    }

    /** 视图子树中资源名为 status_bar_contents 的视图。 */
    private fun findStatusBarContents(view: View): View? {
        val id = systemUiResourceId("status_bar_contents", "id")
        if (id != 0) {
            runCatching { view.findViewById<View>(id) }.getOrNull()?.let { return it }
        }
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) {
                findStatusBarContents(view.getChildAt(index))?.let { return it }
            }
        }
        return null
    }

    private fun systemUiResourceId(name: String, type: String): Int =
        runCatching {
            context.resources.getIdentifier(name, type, KnownPackages.SYSTEM_UI)
        }.getOrDefault(0)
}

/**
 * 滚动通知图标样式的生效值：单色图标只在 ColorOS 17 及以上生效。
 *
 * ColorOS 15 / 16 上即使设置为单色图标，也按「跟随系统」绘制原始通知图标，
 * 不进入单色取图、手绘与游戏资源的查找。
 * 设置值被回退时只记录一次诊断码：每条通知到达都会取一次生效值，逐次记录会重复输出同一条诊断。
 */
internal class StatusTickerIconModeResolver(
    private val logger: (code: String, throwable: Throwable?) -> Unit,
) {
    private val monoIconSkipLogged = AtomicBoolean(false)

    /** 当前系统上实际生效的图标样式。 */
    fun effective(config: BubbleSettings): StatusTickerIconMode {
        val effective =
            ColorOsSupportPolicy.effectiveTickerIconMode(
                config.notificationIconStyle,
                ColorOsPlatform.support,
            )
        if (effective != config.notificationIconStyle &&
            monoIconSkipLogged.compareAndSet(false, true)
        ) {
            logger("STATUS_TICKER_ICON_MONO_SKIPPED_UNSUPPORTED_ROM", null)
        }
        return effective
    }
}

/**
 * 滚动通知对宿主通知的读取：通知自带的图标、常驻标志与音乐特征。
 *
 * 读取结果以 Drawable、布尔值交给调用方；是否算常驻通知由 logic/TickerAdmission 判定。
 * 系统界面进程内读取通知的 extras 可能抛出异常，取不到的值一律按「没有」处理，不影响普通通知。
 */
internal class StatusTickerNotificationReader(private val context: Context) {

    /**
     * 通知自带的 smallIcon：与状态栏的通知图标同源。
     *
     * 优先在通知所属包的上下文里加载资源图标，避免宿主主题错配；取不到返回 null。
     */
    fun smallIconOf(sbn: StatusBarNotification): Drawable? =
        runCatching {
            val notification = sbn.notification ?: return@runCatching null
            val icon = notification.smallIcon ?: return@runCatching null
            val packageName = sbn.packageName?.takeIf { it.isNotEmpty() }
            val packageContext =
                packageName?.let { pkg ->
                    runCatching { context.createPackageContext(pkg, 0) }.getOrNull()
                } ?: context
            icon.loadDrawable(packageContext)
        }.getOrNull()

    /**
     * 常驻通知：ONGOING、NO_CLEAR（ColorOS 的「不可清除」）、前台服务三种都算。
     *
     * 只识别 ONGOING 会漏掉前台服务通知；这类通知同样每秒刷新进度。
     */
    fun isPersistent(sbn: StatusBarNotification): Boolean =
        TickerAdmission.isPersistent(
            isOngoing = sbn.isOngoing,
            flags = { sbn.notification?.flags ?: 0 },
        )

    /**
     * 音乐播放器通知的识别：系统语义优先，包名兜底。
     *
     * 系统界面进程内能取到的 Notification 字段有 category=transport、extras 中的 MediaStyle 模板
     * 与 mediaSession token。识别不出时返回 false，不影响普通通知。
     */
    fun isMusic(sbn: StatusBarNotification): Boolean {
        val notification = sbn.notification ?: return false
        val extras = runCatching { notification.extras }.getOrNull()
        val template = runCatching { extras?.getString("android.template") }.getOrNull()
        val hasMediaSession =
            runCatching { extras?.containsKey("android.mediaSession") == true }.getOrDefault(false)
        val category = runCatching { notification.category }.getOrNull()
        return MusicNotificationPolicy.isMusic(
            packageName = sbn.packageName,
            category = category,
            template = template,
            hasMediaSession = hasMediaSession,
        )
    }
}

/**
 * 滚动通知的显示会话：持有 [StatusScrollOverlay] 与轮次令牌，把展示、收回与面板暂停转交给浮层。
 *
 * 轮次令牌只在本类发放与校验。浮层的结束回调异步到达，回调只带着所属轮次的令牌交回编排方，
 * 编排方用 [isCurrentRound] 对照后决定是否采纳。
 *
 * 浮层的调用一律用 runCatching 包住：滚动通知与气泡通知共用同一条通知管线，
 * 浮层调用抛出的异常如果上抛，同一条通知的气泡处理会随之中断。
 */
internal class StatusTickerOverlaySession(
    private val context: Context,
    private val logger: (code: String, throwable: Throwable?) -> Unit,
) {
    private var overlay: StatusScrollOverlay? = null
    private val roundGuard = TickerRoundGuard()

    /** 当前是否有滚动通知在显示。 */
    val isShowing: Boolean get() = overlay?.isShowing() == true

    /**
     * 开始一轮滚动：登记结束回调，再挂到容器上并显示。
     *
     * 结束回调按轮次令牌绑定：浮层在收场时才异步投递结束回调，投递的是登记时的那一个。
     * 停掉旧一轮并接续新一轮之后，旧一轮迟到的回调不得改动新一轮的身份，也不得消费排队项；
     * 否则停止操作不生效，同一条通知的去重与内容卡的互斥都会失效。
     *
     * @param onFinished 收到结束回调所属的轮次令牌。
     */
    fun startRound(host: ViewGroup, item: StatusTickerItem, onFinished: (round: Int) -> Unit) {
        val view = overlay ?: StatusScrollOverlay(context).also { created -> overlay = created }
        val round = roundGuard.newRound()
        view.setFinishedAction { onFinished(round) }
        runCatching { view.attachTo(host) }
            .onFailure { logger("STATUS_TICKER_ATTACH_FAILED", it) }
        // 应用身份由左侧固定的图标表示，文字只含标题与正文。图标样式跟随「通知图标」的设置：
        // 单色样式沿用通知图标的取图方式，即使该开关处于关闭状态也照此取图。
        runCatching {
            view.show(
                text = item.text,
                icon = item.icon,
                rounds = item.rounds,
                speedPxPerSecond = item.speed,
                iconMode = item.iconMode,
                pkg = item.identity.packageName,
                dwellSeconds = item.dwellSeconds,
                notification = item.notification,
            )
        }
            .onFailure { logger("STATUS_TICKER_SHOW_FAILED", it) }
    }

    /** [round] 是否仍是当前一轮；已经停止的旧一轮迟到的结束回调据此被拒绝。 */
    fun isCurrentRound(round: Int): Boolean = roundGuard.isCurrent(round)

    /** 作废当前一轮的结束回调，但不开始新一轮：排队项要保留到状态栏容器定位之后。 */
    fun invalidateRound() {
        roundGuard.invalidate()
    }

    /** 状态栏容器已定位而当前没有排队项：先把浮层挂到容器上。 */
    fun attachTo(host: ViewGroup) {
        runCatching { overlay?.attachTo(host) }
    }

    /** 排队的下一条已经到达：当前这一轮滚完后立即收场。 */
    fun finishCurrentRoundSoon() {
        runCatching { overlay?.finishCurrentRoundSoon() }
    }

    /** 图标样式变更：当前滚动通知按新样式重新取图标。 */
    fun updateIconMode(mode: StatusTickerIconMode) {
        runCatching { overlay?.updateIconMode(mode) }
    }

    /** 面板展开的第一帧就同步停止绘制：清理消息还没执行时也不画。 */
    fun suspendDrawing() {
        runCatching { overlay?.setPanelSuspended(true) }
    }

    /** 面板开始展开：立刻结束当前一轮，被隐藏的时钟与图标留到面板收起时恢复。 */
    fun suspendForPanel() {
        runCatching { overlay?.suspendForPanel() }
    }

    /** 面板收起：把被隐藏的时钟与图标还给宿主；已经停止的滚动通知不重新出现。 */
    fun resumeAfterPanel() {
        runCatching { overlay?.resumeAfterPanel() }
    }

    /** 收回当前的滚动通知：面板展开期间只挂起，平时立即移除。方式由 logic/TickerPanelRules 决定。 */
    fun dismissNow() {
        when (TickerPanelRules.dismissal(ShadePanelState.isExpanded)) {
            TickerPanelRules.Dismissal.SUSPEND_FOR_PANEL -> suspendForPanel()
            TickerPanelRules.Dismissal.REMOVE_IMMEDIATELY ->
                runCatching { overlay?.removeImmediately(force = true) }
        }
    }
}
