package io.github.hoerire.free.bubble.ticker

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
import io.github.hoerire.free.logic.icon.NotificationGlyphSource
import io.github.hoerire.free.logic.ticker.TickerAdmission
import io.github.hoerire.free.logic.ticker.TickerAdmission.Verdict
import io.github.hoerire.free.logic.ticker.TickerHandoff
import io.github.hoerire.free.logic.ticker.TickerHandoff.Arrival
import io.github.hoerire.free.logic.ticker.TickerHandoff.Finished
import io.github.hoerire.free.logic.ticker.TickerHandoff.Located
import io.github.hoerire.free.logic.ticker.TickerHandoff.Stop
import io.github.hoerire.free.logic.ticker.TickerPanelRules
import io.github.hoerire.free.logic.ticker.TickerPanelSkipLatch
import io.github.hoerire.free.logic.ticker.TickerRoundGuard
import io.github.hoerire.free.logic.ticker.TickerScanPolicy
import io.github.hoerire.free.platform.coloros.core.ColorOsPlatform
import io.github.hoerire.free.platform.coloros.core.ColorOsSupportPolicy
import io.github.hoerire.free.runtime.OemReflection
import io.github.hoerire.free.runtime.ShadePanelState
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import java.util.concurrent.atomic.AtomicBoolean
import io.github.hoerire.free.bubble.coordinator.BubblePayload
import io.github.hoerire.free.bubble.coordinator.BubbleSettings
import io.github.hoerire.free.bubble.coordinator.BubbleIdentity
import io.github.hoerire.free.bubble.preview.PreviewTickerGate
import kotlin.math.floor
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Path
import android.graphics.RectF
import android.os.PowerManager
import android.os.SystemClock
import android.view.Gravity
import android.view.ViewTreeObserver
import android.widget.LinearLayout
import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.logic.ticker.StatusScrollDisplay
import io.github.hoerire.free.logic.ticker.StatusScrollDwell
import io.github.hoerire.free.logic.ticker.StatusScrollForeground
import io.github.hoerire.free.logic.ticker.StatusScrollGeometry
import io.github.hoerire.free.runtime.NotificationIconMonoBridge
import android.content.res.Resources
import android.graphics.Paint
import android.graphics.Typeface
import android.text.TextPaint
import io.github.hoerire.free.logic.ticker.StatusScrollTextLayout
import kotlin.math.ceil
import io.github.hoerire.free.bubble.preview.FluidCloudDetector
import android.content.res.Configuration
import android.graphics.LinearGradient
import android.graphics.Shader
import android.util.TypedValue
import android.view.Choreographer
import io.github.hoerire.free.logic.ticker.StatusScrollEdgeFade
import io.github.hoerire.free.logic.ticker.StatusScrollFrameStats
import io.github.hoerire.free.logic.ticker.StatusScrollMotion
import io.github.hoerire.free.logic.ticker.StatusScrollWidthTable
import java.util.Locale

/**
 * 滚动通知的编排：决定一条通知何时进入滚动、何时被新消息挤下、何时收回。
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

    /**
     * 正在滚动那一条整理后的文字：同一条通知的更新到达时，据此判断内容是否变化。
     * 与 [tickingIdentity] 同时写入、同时清空。
     */
    private var tickingText: String? = null

    /** 等待状态栏容器定位的那一条：定位后显示。 */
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
        // 顺序由 logic/icon/NotificationGlyphSource 决定（流体云胶囊共用同一入口），这里只负责加载。
        val icon =
            NotificationGlyphSource.pick<Drawable>(
                smallIcon = { notifications.smallIconOf(sbn) },
                fallbackIcon = { payload.icon },
            ).icon
        // 长消息只滚一遍、短消息只停留设定的时长：滚动通知不再读取「滚动轮数」。
        val item =
            StatusTickerItem(
                identity,
                accepted.text,
                icon,
                config.statusScrollSpeed,
                iconModes.effective(config),
                config.statusTickerDwellSeconds,
                sbn,
            )
        // 新消息优先：新通知到达时立即撤下正在显示的那一条，再显示新消息。
        // 同一条通知的更新只认文字：内容变了立即换成新内容，内容没变（例如只更新了时间或进度）不打断当前这一轮。
        if (display.isShowing) {
            val textChanged = tickingText != accepted.text
            when (TickerHandoff.onNewArrivalWhileShowing(sbn.key, tickingKey, music, textChanged, item)) {
                Arrival.KeepCurrent -> return
                is Arrival.Preempt -> {
                    display.invalidateRound()
                    display.dismissNow()
                    tickingIdentity = null
                    tickingText = null
                    pending = null
                    ModuleLog.debug("BubbleNotify") { "STATUS_TICKER_PREEMPTED" }
                }
            }
        }
        val target = hostLocator.host
        if (target == null) {
            // 状态栏容器尚未定位：先留着，定位后由 onHostLocated 显示。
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
        tickingText = null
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
                tickingText = null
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
            tickingText = null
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
                tickingText = null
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
        tickingText = item.text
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
                tickingText = null
                pending = null
            }
            Finished.Idle -> {
                tickingIdentity = null
                tickingText = null
            }
            is Finished.ShowQueued -> {
                tickingIdentity = null
                tickingText = null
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
 * 系统界面进程的状态栏类名不取 runtime/Runtime.kt：该处收录的是 system_server 侧的厂商类。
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
     * 旧一轮被停止或被新消息挤下之后，它迟到的回调不得改动新一轮的身份，也不得消费排队项；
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

    /** 作废当前一轮的结束回调，但不开始新一轮。 */
    fun invalidateRound() {
        roundGuard.invalidate()
    }

    /** 状态栏容器已定位而当前没有排队项：先把浮层挂到容器上。 */
    fun attachTo(host: ViewGroup) {
        runCatching { overlay?.attachTo(host) }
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

/**
 * 一条等待显示或正在滚动的通知：身份、文案、图标与显示参数。
 *
 * 等待状态栏容器定位期间各项原样保留，显示时与到达时一致；设置变更时只替换图标样式这一项。
 */
internal data class StatusTickerItem(
    val identity: BubbleIdentity,
    val text: String,
    val icon: Drawable?,
    val speed: Int,
    val iconMode: StatusTickerIconMode,
    val dwellSeconds: Int,
    val notification: StatusBarNotification?,
) {
    val key: String? get() = identity.notificationKey
}

/** 屏幕中点到状态栏宿主的坐标换算，不依赖摄像头挖孔或左侧图标组宽度。 */
internal object StatusTickerBounds {
    fun rightBoundary(screenLeft: Int, screenWidth: Int, hostLeft: Int): Int =
        Math.max(0, screenLeft + Math.max(0, screenWidth) / 2 - hostLeft)

    /** 两个屏幕坐标矩形是否相交（无效矩形一律视为不相交）。 */
    fun overlaps(
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
        otherLeft: Int,
        otherTop: Int,
        otherRight: Int,
        otherBottom: Int,
    ): Boolean {
        if (right <= left || bottom <= top || otherRight <= otherLeft || otherBottom <= otherTop) {
            return false
        }
        return left < otherRight && otherLeft < right && top < otherBottom && otherTop < bottom
    }

    /**
     * 流体云是否真的盖住短消息「文字实际绘制区域」。
     *
     * 滚动通知视口一直延伸到屏幕中点（用于长消息滚动），但短消息是左对齐静态显示的：
     * 文字只占 [tickerScreenLeft + textStartOffset, + textWidth] 这一小段。
     * 流体云胶囊即使落在视口右侧空白区、没有碰到任何文字，也不该强制短消息滚动。
     *
     * @param tickerScreenLeft 滚动通知（overlay）屏幕左坐标
     * @param tickerScreenTop 滚动通知屏幕顶坐标
     * @param tickerScreenHeight 滚动通知行高
     * @param textStartOffset 文字起点相对滚动通知左沿的偏移（含 ticker 左内边距与图标槽）
     * @param textWidth 文字绘制宽度（paint measureText 的结果，不含内边距）
     */
    fun coversShortText(
        tickerScreenLeft: Int,
        tickerScreenTop: Int,
        tickerScreenHeight: Int,
        textStartOffset: Int,
        textWidth: Float,
        cloudLeft: Int,
        cloudTop: Int,
        cloudRight: Int,
        cloudBottom: Int,
    ): Boolean {
        if (textWidth <= 0f || tickerScreenHeight <= 0) return false
        val left = tickerScreenLeft + textStartOffset
        val right = left + kotlin.math.ceil(textWidth.toDouble()).toInt()
        return overlaps(
            left,
            tickerScreenTop,
            right,
            tickerScreenTop + tickerScreenHeight,
            cloudLeft,
            cloudTop,
            cloudRight,
            cloudBottom,
        )
    }
}

/**
 * 滚动通知的文案拼装（纯函数，可单测）。
 *
 * 应用身份由滚动通知左侧的图标表达，文字只含标题与正文。
 * 标题在前、正文在后，中间用半角冒号加空格隔开（"陈晨: 888"），一眼能分清谁是发送者、哪句是消息。
 * 微信多条通知的形式为：
 *   title = "陈晨"，text = "[6条]陈晨: 888"
 * 开头的「[6条]」是未读条数，只表示数量而不是内容，显示出来很影响观感，一律去掉；正文中重复的发送者也不再显示。
 * 标题末尾的计数后缀（"陈晨 [3条]"）同样去掉。
 */
internal object StatusTickerText {

    /** 计数标记：[5条] / (5条) / （5条），可以出现在开头或末尾。 */
    private val COUNT_MARKER = Regex("[\\[(（]\\s*\\d+\\s*条\\s*[\\])）]")

    fun compose(title: String, body: String): String {
        val cleanTitle = stripCountMarker(title).trim()
        val cleanBody = stripRepeatedTitle(cleanTitle, body.trim())
        if (cleanTitle.isEmpty()) return cleanBody
        if (cleanBody.isEmpty()) return cleanTitle
        // 与灵动通知胶囊同一写法：发送者与消息之间一律用半角冒号加空格。
        return cleanTitle + ": " + cleanBody
    }

    /**
     * 去掉正文中的计数标记与开头重复的会话名（"无渡 [5条] 8888" → "8888"）。
     *
     * 仅当「名字 + 分隔符 + 仍有内容」时剥离，避免整段正文被去掉。
     * 标题带计数后缀（"无渡 [3条]"）时，还会拿标题的第一个词当候选。
     */
    fun stripRepeatedTitle(title: String, body: String): String {
        if (body.isEmpty()) return body
        val titleCandidates = titleCandidates(title)
        val text = stripCountMarker(body)
        for (candidate in titleCandidates) {
            if (text.length <= candidate.length) continue
            if (!text.startsWith(candidate)) continue
            val rest = text.substring(candidate.length).trimStart()
            if (rest.isEmpty()) continue
            if (rest[0] !in SEPARATORS) continue
            val stripped = stripCountMarker(rest.substring(1)).trimStart()
            if (stripped.isNotEmpty()) return stripped
        }
        return text.trim()
    }

    /** 去掉文字里的计数标记（"无渡 [3条]" → "无渡"，"[5条]无渡" → "无渡"），并折叠多出来的空白。 */
    fun stripCountMarker(text: String): String = COUNT_MARKER.replace(text, " ").replace(BLANKS, " ").trim()

    /** 标题本身，以及去掉计数后缀后的第一个词（群聊时标题形如「群名: 发送者 [3条]」）。 */
    private fun titleCandidates(title: String): List<String> =
        buildList {
            add(stripCountMarker(title))
            add(
                stripCountMarker(title)
                    .substringBefore(' ')
                    .substringBefore('·')
                    .substringBefore('：')
                    .substringBefore(':')
                    .trim(),
            )
        }.filter { it.isNotEmpty() }.distinct().sortedByDescending { it.length }

    /** 连续空白。 */
    private val BLANKS = Regex("\\s+")

    private val SEPARATORS = charArrayOf(':', '：', '·', '-', '—', '，', ',')
}

/**
 * 音乐播放器通知识别与常驻滚动去重（纯逻辑，可单测）。
 *
 * 滚动通知对常驻通知默认“同一条 key 只滚一次”，避免前台服务/下载等每秒刷新
 * 反复滚动；音乐播放器是例外：切歌时同一条通知 key 会更新标题/歌手，需要允许
 * 每首新歌再滚一次，而同曲的播放进度/状态刷新不能重复触发。
 */
internal object MusicNotificationPolicy {
    private val KNOWN_MUSIC_PACKAGES: Set<String> =
        setOf(
            "com.netease.cloudmusic",
            "com.tencent.qqmusic",
            "com.kugou.android",
            "cn.kuwo.player",
            "com.luna.music",
            "com.ximalaya.ting.android",
            "com.apple.android.music",
            "com.spotify.music",
            "com.google.android.apps.youtube.music",
            "com.heytap.music",
            "com.oppo.music",
            "com.miui.player",
            "com.huawei.music",
            "com.samsung.android.music",
            "com.amazon.mp3",
            "com.soundcloud.android",
            "com.deezer.android",
            "com.pandora.android",
        )

    /**
     * 按系统通知语义优先识别音乐播放器通知：
     * 1. category=transport（MediaStyle 标准类别）；
     * 2. extras 带 mediaSession token（Notification.EXTRA_MEDIA_SESSION）；
     * 3. extras 模板为 MediaStyle；
     * 4. 包名兜底（主流音乐 App 包名/包名关键词）。
     */
    fun isMusic(
        packageName: String?,
        category: String?,
        template: String?,
        hasMediaSession: Boolean,
    ): Boolean {
        if (category?.equals("transport", ignoreCase = true) == true) return true
        if (hasMediaSession) return true
        if (!template.isNullOrEmpty() && template.contains("MediaStyle", ignoreCase = true)) {
            return true
        }
        val pkg = packageName?.trim()?.lowercase().orEmpty()
        if (pkg.isEmpty()) return false
        if (pkg in KNOWN_MUSIC_PACKAGES) return true
        return pkg.contains("music") ||
            pkg.contains("kugou") ||
            pkg.contains("kuwo") ||
            pkg.contains("ximalaya") ||
            pkg.contains("qingting")
    }
}

/**
 * 常驻/音乐通知的滚动准入控制。
 *
 * - 普通通知：总是允许（不参与去重）；
 * - 常驻非音乐通知：同一 key 只允许第一次；
 * - 音乐通知（无论是否标记常驻）：同 key 第一次允许；之后只有内容指纹变化
 *   （切歌）才再允许一次，同曲的重复/进度刷新一律跳过。
 */
internal class StatusTickerRepeatGate(
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
) {
    private data class Record(val music: Boolean, val contentKey: String)

    private val records = LinkedHashMap<String, Record>()
    private val capacity = maxEntries.coerceAtLeast(1)

    @Synchronized
    fun allow(
        key: String,
        persistent: Boolean,
        music: Boolean,
        contentKey: String,
    ): Boolean {
        if (!persistent && !music) return true
        val previous = records[key]
        if (previous == null) {
            remember(key, Record(music, if (music) contentKey else ""))
            return true
        }
        if (!music) return false
        if (previous.music && previous.contentKey == contentKey) return false
        remember(key, Record(true, contentKey))
        return true
    }

    @Synchronized
    fun clear() {
        records.clear()
    }

    private fun remember(key: String, record: Record) {
        records.remove(key)
        records[key] = record
        while (records.size > capacity) {
            val oldest = records.keys.firstOrNull() ?: break
            records.remove(oldest)
        }
    }

    companion object {
        const val DEFAULT_MAX_ENTRIES = 128
    }
}

/**
 * 状态栏横向滚动通知的纯数值逻辑：文本宽度、位移推进与轮次收场判定。
 *
 * 这里刻意不涉及 `android.graphics.*` 与任何 View，只做浮点数的输入输出，
 * 这样速度换算和边界夹取可以在 JVM 单测里直接验证；真正的绘制与动画留在
 * `StatusScrollOverlay`。
 *
 * 坐标约定：位移 `0` 表示文本左缘贴着可视区左沿（一进场就铺满可见），
 * 向左滚动时位移为负，`-textWidth` 表示文本右缘刚好滑出可视区左沿。
 */
internal object HorizontalTickerMotion {
    /** 只有文本真的比可视区宽才滚；等宽或更短时保持静态左对齐。 */
    fun shouldScroll(textWidth: Float, contentWidth: Float): Boolean =
        shouldScroll(textWidth, contentWidth, fluidCloudCovers = false)

    /**
     * 带流体云遮挡的滚动判定。
     *
     * 正常短消息仍按屏幕中点（可视宽度）判断：够短就不滚，保持静态左对齐。
     * 但流体云胶囊盖住滚动区域时，短消息也必须滚动，否则文字会被胶囊遮住。
     */
    fun shouldScroll(
        textWidth: Float,
        contentWidth: Float,
        fluidCloudCovers: Boolean,
    ): Boolean {
        if (contentWidth <= 0f || textWidth <= 0f) return false
        return fluidCloudCovers || textWidth > contentWidth
    }

    /**
     * 一帧里推进的位移：从 `0`（铺满可见）向 `-textWidth`（整条滑出）推进，
     * 速度恒定为 [pxPerSecond]，与文本长度无关。
     *
     * 返回值只会前进不会后退；越过终点后停在终点，由调用方判定轮次。
     */
    fun advanceOffset(
        offset: Float,
        elapsedMs: Long,
        pxPerSecond: Float,
        textWidth: Float,
    ): Float {
        val end = -Math.max(0f, textWidth)
        val step = if (elapsedMs <= 0L) 0f else pxPerSecond * (elapsedMs / 1000f)
        val next = offset - step
        if (next <= end) return end
        return Math.min(0f, next)
    }

    /**
     * 单帧最多推进这么多毫秒。
     *
     * 主线程被拖慢时（通知刷新、状态栏重建、转场），真实帧间隔会突然变成 100ms 以上。
     * 按真实间隔「补帧」会一次性补齐积压的位移，视觉跳变更明显；
     * 因此超过预算的部分直接丢弃。
     */
    const val MAX_STEP_MS = 50L

    /** 一帧实际用来推进的时长：真实间隔超过预算时只按预算走。 */
    fun stepBudgetMs(elapsedMs: Long): Long =
        if (elapsedMs <= 0L) 0L else Math.min(elapsedMs, MAX_STEP_MS)

    /** 把位移夹在「起点 0」与「终点 `-textWidth`」之间。 */
    fun clampOffset(offset: Float, textWidth: Float): Float {
        if (textWidth <= 0f) return 0f
        return Math.max(-textWidth, Math.min(0f, offset))
    }

    /** 一轮滚完后是否该收场：[completedRounds] 达到 [displayRounds] 即结束。 */
    fun isFinished(completedRounds: Int, displayRounds: Int): Boolean {
        return completedRounds >= displayRounds
    }

    /** 两端渐隐的最大宽度：不超过可视宽度的 1/2，窄屏上也不会整条变淡。 */
    fun maxEdgeFade(contentWidth: Float, requested: Float): Float {
        if (contentWidth <= 0f || requested <= 0f) return 0f
        return Math.min(requested, contentWidth / 2f)
    }

    /**
     * 左端渐隐宽度：文本已经滚出去多少（`-offset`），最多 [maxFade]。
     *
     * 起点 `offset = 0` 时为 0：首个字符出现时不应带渐隐；
     * 文字向左滚动时边缘渐隐才逐步显现（10dp 在默认速度下约 0.4s 达到满宽），
     * 不会出现「刚进场就有一块发白」的突兀感。
     */
    fun leftFadeWidth(offset: Float, contentWidth: Float, maxFade: Float): Float {
        val cap = maxEdgeFade(contentWidth, maxFade)
        if (cap <= 0f) return 0f
        return Math.min(cap, Math.max(0f, -offset))
    }

    /**
     * 右端渐隐宽度：还有多少文本伸出可视区右侧，最多 [maxFade]。
     *
     * 滚到末尾时这一项自然收窄到 0，最后一段文字不会在右缘提前变淡。
     */
    fun rightFadeWidth(
        offset: Float,
        contentWidth: Float,
        textWidth: Float,
        maxFade: Float,
    ): Float {
        val cap = maxEdgeFade(contentWidth, maxFade)
        if (cap <= 0f) return 0f
        val beyond = textWidth + offset - contentWidth
        return Math.min(cap, Math.max(0f, beyond))
    }

    /**
     * 渐隐遮罩的四个颜色位置（0..1，相对可视宽度）。
     *
     * 依次是：可视区左沿、左端渐隐结束、右端渐隐开始、可视区右沿。
     * 两段渐隐重叠时各让一半，保证位置单调，LinearGradient 不会报错。
     */
    fun fadeStopOffsets(contentWidth: Float, leftFade: Float, rightFade: Float): FloatArray {
        if (contentWidth <= 0f) return floatArrayOf(0f, 0f, 1f, 1f)
        val left = (leftFade / contentWidth).coerceIn(0f, 0.5f)
        val right = (1f - rightFade / contentWidth).coerceIn(0.5f, 1f)
        return floatArrayOf(0f, left, right, 1f)
    }
}

/**
 * 滚动文字的位图切片。
 *
 * 整条文字预渲染成若干片，每片不超过 [TILE_PX] 宽：滚动时每帧只绘制可见的切片，
 * 超长通知无需退回逐帧字形排版——后者是超长文本偶发卡顿的来源。
 *
 * 纯数学，不碰 Bitmap/Canvas，切法与可见范围可以在 JVM 单测里直接验证。
 */
internal object TextRasterTiles {
    /** 单片宽度：1024px 的内存与纹理开销都很小，一屏最多画两三片。 */
    const val TILE_PX = 1024

    /**
     * 最多切这么多片（约 24k px，一千多个汉字）。
     *
     * 更长的通知退回逐帧绘制：该长度极少见，无需为其常驻几十 MB 位图。
     */
    const val MAX_TILES = 24

    /** 整条文字要预渲染的总宽度（含左右各一个像素的余量）。 */
    fun rasterWidth(textWidth: Float): Int =
        if (textWidth <= 0f) 0 else (textWidth + 2f).toInt().coerceAtLeast(1)

    /** 整条文字切成几片；超过上限返回 0（调用方退回逐帧绘制）。 */
    fun tileCount(textWidth: Float): Int {
        val total = rasterWidth(textWidth)
        if (total <= 0 || total > TILE_PX * MAX_TILES) return 0
        return (total + TILE_PX - 1) / TILE_PX
    }

    /** 第 [index] 片的宽度（最后一片可能更窄）。 */
    fun tileWidth(textWidth: Float, index: Int): Int {
        if (index < 0) return 0
        return (rasterWidth(textWidth) - index * TILE_PX).coerceIn(0, TILE_PX)
    }

    /**
     * 与可视区 [viewLeft, viewRight) 相交的切片下标范围。
     *
     * [baseX] 是第 0 片的左缘（文字起点 + 当前滚动位移）。
     * 返回空范围表示这一帧没有任何一片需要画。
     */
    fun visibleTiles(baseX: Float, viewLeft: Float, viewRight: Float, count: Int): IntRange {
        if (count <= 0 || viewRight <= viewLeft) return IntRange.EMPTY
        val rasterRight = baseX + count * TILE_PX
        if (rasterRight <= viewLeft || baseX >= viewRight) return IntRange.EMPTY
        val first = floor((viewLeft - baseX) / TILE_PX).toInt().coerceIn(0, count - 1)
        val last = ((viewRight - baseX) / TILE_PX).toInt().coerceIn(0, count - 1)
        if (last < first) return IntRange.EMPTY
        return first..last
    }
}

/**
 * 超长滚动文字的可见字符范围。
 *
 * 位图切片数量有上限（见 TextRasterTiles）；更长的通知不再整条逐帧排版，
 * 只把与可视区相交的字符交给画布：每帧成本与文本总长无关。
 *
 * 纯数学：输入是每个字符左缘的累计宽度（widths[0] = 0，widths[n] = 文本总宽），
 * 输出是 [start, end) 下标区间，可以在 JVM 单测里直接验证。
 */
internal object TickerTextRange {
    /** 与可视区 [fromX, toX) 相交的字符范围；[widths] 整条都有效。 */
    fun visible(widths: FloatArray, fromX: Float, toX: Float): IntRange =
        visible(widths, widths.size - 1, fromX, toX)

    /**
     * 只在前 [count] 个字符有效时求可见范围（超长文本的宽度表是懒测量的，
     * 数组容量可能大于已经量过的那一段）。
     */
    fun visible(widths: FloatArray, count: Int, fromX: Float, toX: Float): IntRange {
        val available = widths.size - 1
        if (available <= 0) return IntRange.EMPTY
        val total = count.coerceIn(0, available)
        if (total <= 0 || toX <= fromX) return IntRange.EMPTY
        if (fromX >= widths[total]) return IntRange.EMPTY
        // 第一个左缘 > fromX 的字符，前一个（可能为 0）就是起点。
        var lo = 0
        var hi = total
        while (lo < hi) {
            val mid = (lo + hi) / 2
            if (widths[mid] > fromX) hi = mid else lo = mid + 1
        }
        val start = (lo - 1).coerceIn(0, total - 1)
        // 第一个左缘 >= toX 的字符：它之前的字符都还有一部分在可视区里。
        lo = 0
        hi = total
        while (lo < hi) {
            val mid = (lo + hi) / 2
            if (widths[mid] >= toX) hi = mid else lo = mid + 1
        }
        val end = lo.coerceIn(start + 1, total)
        return start until end
    }
}

/** 面板收起回调丢失时的兜底复查间隔（毫秒）。 */
private const val PANEL_RESTORE_CHECK_INTERVAL_MS = 1_000L

/** 容器右端内边距（dp）：超出的文字由它裁剪，不画到摄像头挖孔与系统图标上。 */
private const val CONTAINER_END_PADDING_DP = 5f
private const val TICKER_START_PADDING_DP = 2f
private const val TICKER_END_PADDING_DP = 4f

/**
 * 融入状态栏的滚动通知组件。
 *
 * 不创建独立浮层，而是直接以子视图插入状态栏通知区，并替换时钟位置：
 * 使用状态栏时钟本身的字体与颜色，并随时钟随状态栏着色联动变化。
 *
 * 本类是滚动通知的容器与显示会话：接收显示、收起、面板暂停与结束回调，
 * 维护「时钟可见 ⇔ 滚动通知不可见」，并把通知内容交给各协作类：
 * - 绘制与文本测量：[StatusScrollTickerView]；
 * - 位移推进、滚完判定与文本宽度：[StatusScrollDriver]；
 * - 宿主挂载、重排、保活，以及时钟、邻居与行几何：[StatusScrollHostAnchor]；
 * - 图标位图：[StatusScrollIconSlot]。
 *
 * 显示条件、停留时长、几何与前景色的判断在 logic/ 的 StatusScroll* 中；
 * 各协作类经 lambda 按需读取这里的显示状态。
 */
internal class StatusScrollOverlay(context: Context) : LinearLayout(context) {
    private val handler = Handler(Looper.getMainLooper())
    private val ticker: StatusScrollTickerView =
        StatusScrollTickerView(
            context = context,
            isPanelBlocked = { panelBlocked },
            isScrollActive = { driver.isActive },
        )
    private var hasText = false

    /**
     * 面板（通知中心/控制中心）展开期间为 true。
     *
     * 收到比例回调时同步置位：即使清理还没跑到，面板动画的第一帧也不再画滚动通知。
     */
    @Volatile
    private var panelSuspended = false

    /** 面板展开或滚动被暂停期间为 true：不绘制、不起帧、不重排。 */
    private val panelBlocked: Boolean
        get() = StatusScrollDisplay.isPanelBlocked(panelSuspended, ShadePanelState.isExpanded)

    private val icons: StatusScrollIconSlot =
        StatusScrollIconSlot(
            context = context,
            foreground = { clock.foreground() },
            clockColor = { clock.current?.currentTextColor ?: 0 },
            nightMode = { clock.isNightMode() },
            onBitmap = { ticker.icon = it },
        )

    private val driver: StatusScrollDriver =
        StatusScrollDriver(
            handler = handler,
            ticker = ticker,
            hasText = { hasText },
            textEmpty = { fullText.isEmpty() },
            panelBlocked = { panelBlocked },
            textNeedsScroll = { shouldTickerScroll() },
            contentWidth = { anchor.contentWidth },
            viewportWidth = { anchor.viewportWidth },
            onShortDwell = { scheduleShortDwell() },
            onPassFinished = { removeImmediately(force = true) },
        )

    /** 向宿主挂载器提供的显示会话；通知内容与面板暂停状态只由本容器读写。 */
    private val session: StatusScrollSession = object : StatusScrollSession {
        override val hasText: Boolean get() = this@StatusScrollOverlay.hasText

        override val panelBlocked: Boolean get() = this@StatusScrollOverlay.panelBlocked

        override val scrollActive: Boolean get() = driver.isActive

        override val dwellSeconds: Int get() = (dwellMillis / 1000L).toInt()

        override fun currentContent(): StatusScrollContent =
            StatusScrollContent(
                text = fullText,
                icon = icons.source(),
                speedPxPerSecond = driver.pxPerSecond.toInt(),
            )

        override fun showPendingIfAny() {
            val pending = pendingShow ?: return
            pendingShow = null
            this@StatusScrollOverlay.show(
                pending.text,
                pending.icon.drawable,
                iconMode = pending.icon.mode,
                pkg = pending.icon.pkg,
                dwellSeconds = (dwellMillis / 1000L).toInt(),
                notification = pending.icon.notification,
            )
        }

        override fun show(content: StatusScrollContent, dwellSeconds: Int) {
            this@StatusScrollOverlay.show(
                content.text,
                content.icon.drawable,
                content.speedPxPerSecond,
                content.icon.mode,
                content.icon.pkg,
                dwellSeconds,
                content.icon.notification,
            )
        }

        override fun suspendForPanel() = this@StatusScrollOverlay.suspendForPanel()

        override fun clearDisplay(restorePeerViews: Boolean) =
            this@StatusScrollOverlay.clearDisplay(restorePeerViews)

        override fun takeFinishedAction(): (() -> Unit)? {
            val callback = finishedAction
            finishedAction = null
            return callback
        }

        override fun restoreFinishedAction(action: (() -> Unit)?) {
            finishedAction = action
        }

        override fun detachForReattach() = detachOverlay()

        override fun onViewportChanged() {
            driver.remeasure()
            driver.startOrContinueScroll()
        }

        override fun registerExclusivityListener() =
            this@StatusScrollOverlay.registerExclusivityListener()
    }

    private val anchor: StatusScrollHostAnchor =
        StatusScrollHostAnchor(
            handler = handler,
            overlay = this,
            ticker = ticker,
            session = session,
            isStyleSyncNeeded = { hasText && !panelBlocked },
            onIconRefresh = { icons.refreshTinted() },
            onStyleApplied = { onClockStyleApplied() },
        )

    /** 滚动通知这一行的几何换算。 */
    private val geometry: StatusScrollHostGeometry get() = anchor.geometry

    /** 状态栏时钟的定位与样式跟随。 */
    private val clock: StatusScrollClockTracker get() = anchor.clock

    /** 状态栏邻居的隐藏与恢复。 */
    private val peers: StatusScrollPeerHider get() = anchor.peers

    /** 宿主还没定位时排队的那一条：只保存文案与图标来源，挂载后以默认滚动速度与当前停留时长显示。 */
    private var pendingShow: PendingShow? = null

    /** 短消息停留时长（毫秒）：长通知滚完即收，不看这个值。 */
    private var dwellMillis = StatusScrollDwell.DEFAULT_MS

    private var fullText = ""
    private var shownAt = 0L
    private var finishedAction: (() -> Unit)? = null
    private var exclusivityRegistered = false

    private val removeAction = Runnable { removeImmediately() }

    /** 停留时长到了再起滚（长消息先静止显示「停留时长」，再向左滚一遍）；面板暂停与清理时要能取消（见 [scheduleScrollStart]）。 */
    private val scrollStartAction = Runnable {
        driver.startOrContinueScroll()
        if (StatusScrollDisplay.needsShortDwellAfterStart(driver.isActive, hasText)) {
            // 起滚前判过「要滚」，到这里又滚不了（可视宽度在淡入期间变了）：
            // 补上短通知的停留与移除，否则这一条会一直驻留状态栏。
            handler.removeCallbacks(removeAction)
            handler.postDelayed(removeAction, dwellMillis)
        }
    }

    private val panelCleanupAction = Runnable {
        if (ShadePanelState.isExpanded) suspendForPanel()
    }

    /**
     * 每一帧状态栏绘制前复核一次「时钟可见 ⇔ 滚动通知不可见」，规则见
     * [StatusScrollPeerHider.enforceBeforeDraw]。面板一展开，先把滚动通知置为不画，
     * 再在主线程空闲时做完整清理。
     */
    private val exclusivityListener = ViewTreeObserver.OnPreDrawListener {
        peers.enforceBeforeDraw(
            showing = hasText,
            panelSuspended = panelSuspended,
            panelExpanded = ShadePanelState.isExpanded,
            host = { anchor.host },
            onPanelExpanding = {
                setPanelSuspended(true)
                handler.removeCallbacks(panelCleanupAction)
                handler.post(panelCleanupAction)
            },
        )
        true
    }

    /** 面板收起回调丢失时的兜底：不能让时钟永远停在被隐藏的状态。 */
    private val panelRestoreCheck: Runnable = Runnable {
        if (!panelSuspended) return@Runnable
        if (ShadePanelState.isExpanded) {
            handler.postDelayed(panelRestoreCheck, PANEL_RESTORE_CHECK_INTERVAL_MS)
        } else {
            resumeAfterPanel()
        }
    }

    private val metricsAction = Runnable {
        if (panelBlocked) return@Runnable
        driver.remeasure()
        driver.startOrContinueScroll()
    }

    init {
        orientation = LinearLayout.HORIZONTAL
        setGravity(Gravity.CENTER_VERTICAL)
        val pad = resources.statusScrollDp(CONTAINER_END_PADDING_DP)
        // 起点对齐时钟左沿：左侧不留内边距，文字只靠 ticker 自己的 2dp 留白。
        setPadding(0, 0, pad, 0)
        setClipToPadding(true)
        // 横向滚动靠位移把整条文字移出容器，超出的部分由本容器的
        // 内边距裁剪挡住，避免画到摄像头挖孔与系统图标上。
        setClipChildren(true)
        setBackgroundColor(Color.TRANSPARENT)
        visibility = View.VISIBLE
        alpha = 0f

        ticker.paint.textSize = clock.defaultTextSize()
        ticker.paint.color = Color.WHITE
        ticker.setPadding(
            resources.statusScrollDp(TICKER_START_PADDING_DP),
            0,
            resources.statusScrollDp(TICKER_END_PADDING_DP),
            0,
        )
        addView(
            ticker,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT,
            ),
        )
    }

    /** 把组件插入状态栏容器，定位到状态栏时钟所在位置。 */
    fun attachTo(parent: android.view.ViewGroup) {
        anchor.attach(parent)
    }

    /**
     * 宿主重排（打字、旋屏、SystemUI 重建、挖孔避让变化）后同步可视宽度。
     *
     * 保活循环在滚动期间不做周期性重排（否则逐帧位移会出现顿挫），
     * 几何变化由此处补算，滚动进度不丢失。
     */
    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        if (!anchor.syncContentWidth(r - l)) return
        if (!hasText) return
        handler.removeCallbacks(metricsAction)
        post(metricsAction)
    }

    /**
     * 图标样式切换（跟随系统 ⇄ 单色）：立刻按新样式重出当前图标，排队项同步换样式。
     * 颜色/字体没变时 preDraw 不会触发重绘，所以这里必须主动重算一次位图。
     */
    fun updateIconMode(mode: StatusTickerIconMode) {
        pendingShow = pendingShow?.let { it.copy(icon = it.icon.copy(mode = mode)) }
        icons.updateMode(mode, hasText)
    }

    /**
     * 显示一条滚动通知。
     *
     * 文字不超过可用宽度（时钟位置到屏幕中点）的短消息不滚动：静止显示「停留时长」
     * [dwellSeconds] 后收起。超过可用宽度的长消息先静止显示「停留时长」，再从开头向左滚一遍，
     * 滚完立即收起：不重复滚动，也不在末尾停留。
     */
    fun show(
        text: String,
        icon: Drawable? = null,
        speedPxPerSecond: Int = ModulePreferences.DEFAULT_STATUS_SCROLL_SPEED,
        /** 通知图标：跟随系统 / 单色图标。 */
        iconMode: StatusTickerIconMode = StatusTickerIconMode.FollowSystem,
        /** 图标所属包名：单色取图要用它找自适应图标的前景层。 */
        pkg: String? = null,
        /** 短消息停留时长（秒）：只在不滚动时生效。 */
        dwellSeconds: Int = ModulePreferences.DEFAULT_STATUS_TICKER_DWELL_SECONDS,
        /** 图标来源通知（StatusBarNotification）：单色渲染优先从它解析 smallIcon。 */
        notification: StatusBarNotification? = null,
    ) {
        // 面板展开时绝不启动：通知可能在面板里刚被阅读过，收起后不应依据旧状态重新出现。
        if (ShadePanelState.isExpanded) {
            ModuleLog.debug("BubbleNotify") { "STATUS_TICKER_SUPPRESSED_PANEL" }
            return
        }
        anchor.cancelPendingRestart()
        panelSuspended = false
        anchor.resetKeepAlive()
        val currentHost = anchor.host
        if (currentHost == null) {
            val source = StatusScrollIconSlot.Source(icon, iconMode, pkg, notification)
            pendingShow = PendingShow(text, source)
            return
        }
        if (!anchor.isAttached) anchor.attach(currentHost)
        // 面板恰好在这一帧展开时，挂载会拒绝；此时不继续布置。
        if (!anchor.isAttached) return
        handler.removeCallbacks(panelRestoreCheck)
        // 左侧图标（不滚）先换好，后面的可视宽度计算要把它的槽位扣掉。
        icons.bind(icon, iconMode, pkg, notification)
        dwellMillis = StatusScrollDwell.shortDwellMillis(dwellSeconds)
        // 分辨率/密度/宿主尺寸可能在两条滚动之间变过：每次显示都按当前几何重排一次，
        // 不能沿用上一条留下的位置与高度（改分辨率后时钟位置和状态栏高度都会变）。
        anchor.applyTickerBounds()
        visibility = View.VISIBLE
        animate().cancel()
        alpha = 1f
        shownAt = SystemClock.uptimeMillis()
        driver.begin(speedPxPerSecond)
        geometry.captureClockGeometry()
        peers.hide(currentHost, verify = true)
        clock.copyClockStyle()
        fullText = text
        driver.stop()
        ticker.text = text
        hasText = true
        driver.remeasure()
        // 一进场就铺满可见：位移从 0 开始，不做「从右缘滑入」，
        // 否则开头那段会留一大片空白。
        ticker.offsetX = 0f
        driver.resetOffset()
        ticker.alpha = 0f
        ticker.animate().alpha(1f).setDuration(StatusScrollDwell.FADE_IN_MS).start()
        handler.removeCallbacks(removeAction)
        // 起滚等淡入结束：挂载、隐藏邻居、首帧按需测量都落在淡入这段时间里。
        val longText = driver.widerThanViewport()
        val fluidCovered = !longText && fluidCoveredByCloud()
        val contentWidth = anchor.contentWidth.toFloat()
        if (HorizontalTickerMotion.shouldScroll(driver.measuredTextWidth, contentWidth, fluidCovered)) {
            if (fluidCovered) {
                ModuleLog.debug("BubbleNotify") {
                    "STATUS_TICKER_FLUID_CLOUD_FORCE_SCROLL textW=" + driver.measuredTextWidth.toInt() +
                        " contentW=" + contentWidth
                }
            }
            scheduleScrollStart()
        } else {
            // 短通知没有滚动结束回调，需要单独安排可见时长和移除。
            scheduleShortDwell()
        }
        anchor.scheduleKeepAlive()
    }

    fun setFinishedAction(action: (() -> Unit)?) {
        finishedAction = action
    }

    fun isShowing(): Boolean {
        return hasText
    }

    fun removeImmediately(force: Boolean = false) {
        val elapsed = SystemClock.uptimeMillis() - shownAt
        val defer =
            StatusScrollDwell.shouldDeferRemoval(
                force = force,
                hasText = hasText,
                elapsedMs = elapsed,
                screenInteractive = { isScreenInteractive() },
            )
        if (defer) {
            // 推迟滚动通知首帧遇到 SystemUI/状态栏重建而误走的公共清理；
            // 真正息屏时的清理仍会执行，因为那时显示已经不可交互。
            handler.removeCallbacks(removeAction)
            handler.postDelayed(removeAction, StatusScrollDwell.deferredDelayMs(elapsed))
            anchor.scheduleKeepAlive()
            ModuleLog.debug("BubbleNotify") { "状态滚动提前移除已推迟" }
            return
        }
        anchor.cancelPendingRestart()
        // 保持透明宿主挂载：否则 ColorOS 会重建左侧状态栏分组，
        // 让时钟与图标的显隐和这里抢时序。
        clearDisplay(restorePeerViews = true)
        val callback = finishedAction
        if (callback != null) handler.post { callback() }
    }

    /** 面板展开的第一帧就同步置位：清理消息还没跑到时，onDraw 也不会再画。 */
    fun setPanelSuspended(suspended: Boolean) {
        panelSuspended = suspended
        if (!suspended) return
        // 进场 alpha 动画没跑完时会被属性动画重新拉回 1：先取消再清零。
        ticker.animate().cancel()
        alpha = 0f
        ticker.alpha = 0f
        ticker.invalidate()
    }

    /**
     * 面板（通知中心/控制中心）开始展开：立刻结束本轮滚动。
     *
     * 不恢复时钟/图标：面板展开期间状态栏自行处理它们，立即写回可见性会冲突；
     * 收起时由 [resumeAfterPanel] 统一还给宿主。
     */
    fun suspendForPanel() {
        panelSuspended = true
        handler.removeCallbacks(scrollStartAction)
        anchor.cancelPendingRestart()
        clearDisplay(restorePeerViews = false)
        // 收起回调若因为 SystemUI 重建/监听丢失没到，至少不让时钟永远被藏着。
        handler.removeCallbacks(panelRestoreCheck)
        handler.postDelayed(panelRestoreCheck, PANEL_RESTORE_CHECK_INTERVAL_MS)
    }

    /**
     * 面板收起：只恢复邻居，绝不让旧滚动重新出现。
     *
     * 新通知必须重新走 show()（且要等面板彻底收起），这样才不会出现
     * 「收起后滚动通知压在时钟上」。
     */
    fun resumeAfterPanel() {
        // 收起回调可能比新的一条滚动更晚到：此时滚动通知已经重新开始，
        // 不能被这条迟到的恢复清掉。
        if (!panelSuspended && hasText) return
        panelSuspended = false
        anchor.cancelPendingRestart()
        clearDisplay(restorePeerViews = true)
    }

    private fun clearDisplay(restorePeerViews: Boolean) {
        handler.removeCallbacks(removeAction)
        handler.removeCallbacks(scrollStartAction)
        anchor.releaseKeepAlive()
        handler.removeCallbacks(panelRestoreCheck)
        hasText = false
        // 先把滚动通知藏掉，再恢复时钟：任何一帧都不能出现两者同时可见。
        animate().cancel()
        ticker.animate().cancel()
        alpha = 0f
        ticker.alpha = 0f
        driver.stop()
        ticker.offsetX = 0f
        ticker.text = ""
        ticker.icon = null
        icons.clear()
        fullText = ""
        driver.resetMeasuredWidth()
        driver.resetOffset()
        shownAt = 0L
        if (restorePeerViews) peers.restore()
    }

    /** 换到新的宿主之前撤下旧的挂载关系；被隐藏的邻居一并恢复。 */
    private fun detachOverlay() {
        handler.removeCallbacks(panelRestoreCheck)
        anchor.releaseHostListeners()
        unregisterExclusivityListener()
        clock.unregisterStyleListener()
        peers.restore()
        anchor.removeFromHost()
    }

    private fun registerExclusivityListener() {
        if (exclusivityRegistered) return
        runCatching {
            viewTreeObserver.addOnPreDrawListener(exclusivityListener)
            exclusivityRegistered = true
        }
    }

    private fun unregisterExclusivityListener() {
        if (!exclusivityRegistered) return
        exclusivityRegistered = false
        runCatching { viewTreeObserver.removeOnPreDrawListener(exclusivityListener) }
    }

    private fun isScreenInteractive(): Boolean {
        return try {
            val power = context.getSystemService(PowerManager::class.java)
            power == null || power.isInteractive
        } catch (ignored: Throwable) {
            true
        }
    }

    /**
     * 长消息先静止显示「停留时长」，再起滚：淡入结束后再等够 [dwellMillis]。
     * 停留期间文字保持左对齐静止（开头一段可见），到点后从开头向左滚一遍，滚完立即收起。
     */
    private fun scheduleScrollStart() {
        handler.removeCallbacks(scrollStartAction)
        handler.postDelayed(scrollStartAction, StatusScrollDwell.SCROLL_START_DELAY_MS + dwellMillis)
    }

    /** 短文本不滚动时只停留 [dwellMillis] 就收起。 */
    private fun scheduleShortDwell() {
        handler.removeCallbacks(removeAction)
        handler.postDelayed(removeAction, dwellMillis)
    }

    /** 文本超出可视宽度，或被流体云胶囊盖住时滚动；否则保持左对齐静态显示。 */
    private fun shouldTickerScroll(): Boolean =
        driver.widerThanViewport() ||
            HorizontalTickerMotion.shouldScroll(
                driver.measuredTextWidth,
                anchor.contentWidth.toFloat(),
                fluidCoveredByCloud(),
            )

    /**
     * 流体云是否盖住短消息文字，判定见 [StatusScrollHostGeometry.fluidCloudCoversShortText]。
     * 只在起滚判定/重排时调用，不在逐帧路径里做 WindowManagerGlobal 扫描。
     */
    private fun fluidCoveredByCloud(): Boolean {
        val currentHost = anchor.host ?: return false
        return geometry.fluidCloudCoversShortText(
            parent = currentHost,
            attached = anchor.isAttached,
            exclude = this,
            textWidth = { ticker.textWidth },
            textRect = {
                val hostLocation = IntArray(2)
                currentHost.getLocationOnScreen(hostLocation)
                StatusScrollTextRect(
                    screenLeft = hostLocation[0] + left,
                    screenTop = hostLocation[1] + top,
                    height = anchor.viewportHeight,
                    textStartOffset = ticker.paddingLeft + ticker.iconSlot(),
                )
            },
        )
    }

    /**
     * 时钟样式变化并已写入画笔之后：字号/字体变了，文本宽度要重新量；
     * 滚动上限也要跟着重算，否则按旧字号量出来的宽度偏小，尾巴会被提前截断。
     */
    private fun onClockStyleApplied() {
        ticker.refreshWidth()
        driver.remeasure()
    }

    /** 宿主还没定位时排队的通知：文案与图标来源。 */
    private data class PendingShow(
        val text: String,
        val icon: StatusScrollIconSlot.Source,
    )
}

/**
 * 滚动期间状态栏邻居（时钟、通知图标组）的隐藏与恢复。
 *
 * 邻居直接原地隐藏，不做上移/回位动画：位移动画的回位依赖属性动画，被 SystemUI 重建、
 * 属性动画取消或宿主重排打断时，位移会停在负值，表现为「时间停留在上方，直到下一次滚动才恢复」。
 * 只修改可见性则布局位置不变、恢复是同步的，不存在动画中途被打断的中间状态。
 * 用 INVISIBLE 而不是 GONE：保留时钟/通知区占位，避免状态栏重排后滚动通知锚点漂移。
 */
internal class StatusScrollPeerHider(
    /** 滚动通知本身：查找通知图标组时跳过它。 */
    private val overlay: View,
    private val clock: StatusScrollClockTracker,
) {
    /** 滚动期间被临时隐藏的邻居及其原始可见性。 */
    private val hiddenPeers = ArrayList<HiddenPeer>()

    /** 通知图标组缓存，避免保活时反复扫整棵状态栏。 */
    private var notificationIconsView: View? = null

    /** 是否还有邻居处于隐藏状态。 */
    val hasHiddenPeers: Boolean get() = hiddenPeers.isNotEmpty()

    /**
     * 把当前可见的时钟与通知图标组藏起来。
     *
     * @param verify 为 true 时忽略缓存、在当前视图树里重新定位时钟与图标组，覆盖被 SystemUI 换掉的实例。
     */
    fun hide(parent: ViewGroup, verify: Boolean = false) {
        val clockView = clock.refreshBinding(parent, verify)
        // 时钟只要又被 SystemUI 点亮，就重新藏回去：这是「时钟可见 ⇔ 滚动通知不可见」
        // 的兜底，不依赖隐藏动作只发生在显示通知的那一刻。
        if (clockView != null && isPeerVisible(clockView)) hidePeerInPlace(clockView)
        val icons = findNotificationIcons(parent, verify)
        if (icons != null && icons !== overlay && icons !== clockView && isPeerVisible(icons)) {
            hidePeerInPlace(icons)
        }
    }

    /**
     * 每一帧状态栏绘制前复核一次「时钟可见 ⇔ 滚动通知不可见」。
     *
     * 不依赖隐藏动作只发生在显示通知的那一刻：SystemUI 收起面板/重建状态栏时
     * 会把时钟重新点亮，这里当帧就把它藏回去。
     *
     * @param showing 滚动通知是否正在显示。
     * @param host 宿主容器；只在滚动通知显示时读取。
     * @param onPanelExpanding 面板正在展开时回调：先停止绘制，再做完整清理。
     */
    fun enforceBeforeDraw(
        showing: Boolean,
        panelSuspended: Boolean,
        panelExpanded: Boolean,
        host: () -> ViewGroup?,
        onPanelExpanding: () -> Unit,
    ) {
        if (!showing) {
            // 反向约束：滚动通知没在显示时，时钟/图标不能被留在隐藏状态，
            // 否则就是「状态栏空白」。面板暂停期间例外（收起时统一恢复）。
            val restore =
                StatusScrollDisplay.shouldRestoreHiddenPeers(
                    hasText = showing,
                    panelSuspended = panelSuspended,
                    panelExpanded = panelExpanded,
                    hasHiddenPeers = hasHiddenPeers,
                )
            if (restore) restore()
            return
        }
        val currentHost = host() ?: return
        if (panelExpanded) {
            onPanelExpanding()
            return
        }
        hide(currentHost)
    }

    /** 把隐藏的邻居恢复到隐藏前的可见性；恢复是同步的。 */
    fun restore() {
        if (hiddenPeers.isEmpty()) return
        for (peer in hiddenPeers) {
            val view = peer.view
            view.animate().cancel()
            view.translationY = 0f
            // 隐藏期间可能有 SystemUI 自己的淡入淡出；恢复时直接给满 alpha，
            // 保证时钟/通知区回来就是完整可见，不依赖被打断的动画继续跑。
            view.alpha = 1f
            view.visibility = peer.visibility
        }
        hiddenPeers.clear()
    }

    private fun isPeerVisible(view: View): Boolean =
        StatusScrollGeometry.isPeerVisible(
            visible = view.visibility == View.VISIBLE,
            alpha = view.alpha,
        )

    private fun isPeerHidden(view: View): Boolean = hiddenPeers.any { it.view === view }

    private fun hidePeerInPlace(view: View) {
        // 同一个视图被 SystemUI 重新点亮时，不能重复记录原始状态（会记成隐藏后的值）。
        if (!isPeerHidden(view)) hiddenPeers.add(HiddenPeer(view, view.visibility))
        view.animate().cancel()
        // 复位位移：残留的上移会让时钟显示成「卡在上面」。
        view.translationY = 0f
        view.alpha = 0f
        view.visibility = View.INVISIBLE
    }

    private class HiddenPeer(val view: View, val visibility: Int)

    private fun findNotificationIcons(view: View?, verify: Boolean = false): View? {
        if (verify) notificationIconsView = null
        val cached = notificationIconsView
        if (cached != null && cached.parent != null) return cached
        notificationIconsView = null
        val found = searchNotificationIcons(view)
        if (found != null) notificationIconsView = found
        return found
    }

    /** 按 id 名查找通知图标组：命中 notificationIcons 或含 notification_icon_area 的视图。 */
    private fun searchNotificationIcons(view: View?): View? {
        if (view == null || view === overlay || view === clock.current) return null
        try {
            if (view.id != View.NO_ID) {
                val idName = view.resources.getResourceEntryName(view.id)
                if (idName == "notificationIcons" ||
                    idName.contains("notification_icon_area")
                ) {
                    return view
                }
            }
        } catch (ignored: Throwable) {
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                val found = searchNotificationIcons(view.getChildAt(i))
                if (found != null) return found
            }
        }
        return null
    }
}

/** 图标位图的最终栅格分辨率（像素）：绘制时再缩到行高。 */
private const val ICON_RASTER_PX = 72

/**
 * 滚动通知左侧的图标位：保存当前图标与样式，并产出要交给滚动通知绘制的位图。
 *
 * 单色模式经 [NotificationIconMonoBridge] 复用 NotificationIconMonoHook.renderMonoIcon，
 * 与状态栏通知图标共用同一条渲染链路（应用图标唯一来源、包名适配、方块拦截、
 * 3× 超采样加预乘下采样，再栅格化到 [ICON_RASTER_PX]）。
 * 单色取图与「通知图标」的开关无关：那边关掉，这里照样出单色；图标槽的栅格尺寸、
 * 前景色与布局仍由滚动通知自己决定。
 * 「跟随系统」直接栅格化通知自带图标，保持样式开关的语义不变。
 *
 * @param foreground 文字与单色图标共用的前景色。
 * @param clockColor 诊断日志用的时钟文字色。
 * @param nightMode 诊断日志用的系统夜间模式。
 * @param onBitmap 位图产出后交回滚动通知；没有图标时收到 null。
 */
internal class StatusScrollIconSlot(
    private val context: Context,
    private val foreground: () -> Int,
    private val clockColor: () -> Int,
    private val nightMode: () -> Boolean,
    private val onBitmap: (Bitmap?) -> Unit,
) {
    /** 当前图标及其来源。 */
    data class Source(
        val drawable: Drawable?,
        val mode: StatusTickerIconMode,
        /** 图标所属包名：单色取图要用它找自适应图标的前景层。 */
        val pkg: String?,
        /** 图标来源通知：单色渲染优先从它解析 smallIcon。 */
        val notification: StatusBarNotification?,
    )

    private var drawable: Drawable? = null

    /** 这条图标的样式：跟随系统 / 单色 / 跟随主题（后两者都走「通知图标」的取图）。 */
    private var mode: StatusTickerIconMode = StatusTickerIconMode.FollowSystem
    private var pkg: String? = null
    private var notification: StatusBarNotification? = null

    /** 当前位图用的上色；换色后必须重新出图（[StatusScrollForeground.UNSET] 表示未上色）。 */
    private var tint = StatusScrollForeground.UNSET

    /** 当前图标与来源。 */
    fun source(): Source = Source(drawable, mode, pkg, notification)

    /** 换上通知自带的图标；没有图标时滚动通知不画图标。 */
    fun bind(
        icon: Drawable?,
        iconMode: StatusTickerIconMode,
        pkg: String?,
        notification: StatusBarNotification?,
    ) {
        drawable = icon
        mode = iconMode
        this.pkg = pkg
        this.notification = notification
        onBitmap(icon?.let { bitmapForIcon(it, iconMode, pkg, notification) })
    }

    /** 清空当前图标与通知来源；样式与包名保留。 */
    fun clear() {
        drawable = null
        notification = null
        tint = StatusScrollForeground.UNSET
    }

    /**
     * 单色图标按当前前景色重新上色；颜色未变时不重出位图。
     *
     * 状态栏每帧都会走一次 preDraw，每次都重出位图会明显吃掉滚动帧率，
     * 因此记住当前位图用的颜色，相同就不重出。
     */
    fun refreshTinted() {
        if (mode == StatusTickerIconMode.FollowSystem) return
        val source = drawable ?: return
        if (foreground() == tint) return
        onBitmap(bitmapForIcon(source, mode, pkg, notification))
    }

    /**
     * 图标样式切换（跟随系统 ⇄ 单色）：立刻按新样式重出当前图标。
     *
     * 颜色与字体没变时 preDraw 不会触发重出位图，因此这里必须主动重算一次。
     */
    fun updateMode(iconMode: StatusTickerIconMode, hasText: Boolean) {
        if (mode == iconMode) return
        mode = iconMode
        tint = StatusScrollForeground.UNSET
        if (!hasText) return
        val source = drawable ?: return
        onBitmap(bitmapForIcon(source, iconMode, pkg, notification))
    }

    /**
     * 图标 → 位图。取图失败（例如宿主里没有单色渲染器）就退回原图，
     * 不让滚动通知因为一个图标空掉。
     */
    private fun bitmapForIcon(
        source: Drawable,
        iconMode: StatusTickerIconMode,
        pkg: String?,
        notification: StatusBarNotification?,
    ): Bitmap {
        // 是否走单色由同源规则决定（流体云胶囊共用）；渲染器是否可用仍在这里确认。
        if (NotificationGlyphSource.wantsMonochrome(iconMode, ColorOsPlatform.isMonoIconSupported)) {
            val tint = foreground()
            val renderer = NotificationIconMonoBridge.access
            if (renderer != null) {
                val rendered =
                    runCatching {
                        renderer.renderMonoIcon(
                            context,
                            source,
                            pkg,
                            tint,
                            ICON_RASTER_PX,
                            notification = notification,
                        )
                    }.getOrNull()
                if (rendered != null) {
                    this.tint = tint
                    ModuleLog.debug("BubbleNotify") {
                        "STATUS_TICKER_ICON pkg=" + pkg +
                            " tint=#" + Integer.toHexString(tint) +
                            " clock=#" + Integer.toHexString(clockColor()) +
                            " bar=#" + Integer.toHexString(
                            NotificationIconMonoBridge.access
                                ?.lastStatusBarColor ?: 0,
                        ) +
                            " night=" + nightMode()
                    }
                    return rendered
                }
            }
        }
        // 退回原图（没有单色上色可言）：记成无效色，前景色一变就再试一次单色取图。
        tint = StatusScrollForeground.UNSET
        return rasterizeIcon(source)
    }

    /** 通知图标 → 小位图（按最长边等比铺满，绘制时再按行高缩放）。 */
    private fun rasterizeIcon(source: Drawable): Bitmap {
        val size = ICON_RASTER_PX
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val oldBounds = source.copyBounds()
        val fit =
            StatusScrollGeometry.fitIcon(
                intrinsicWidth = source.intrinsicWidth,
                intrinsicHeight = source.intrinsicHeight,
                size = size,
            )
        // 「跟随系统」得到的是应用自身的方形图标：状态栏中的方角块过于突兀，
        // 按自适应图标的圆角比例裁剪。单色剪影本身透明，裁剪后不变。
        val clip = Path()
        clip.addRoundRect(
            RectF(
                fit.left.toFloat(),
                fit.top.toFloat(),
                (fit.left + fit.width).toFloat(),
                (fit.top + fit.height).toFloat(),
            ),
            fit.cornerRadius,
            fit.cornerRadius,
            Path.Direction.CW,
        )
        val checkpoint = canvas.save()
        runCatching {
            canvas.clipPath(clip)
            source.setBounds(fit.left, fit.top, fit.left + fit.width, fit.top + fit.height)
            source.draw(canvas)
        }
        canvas.restoreToCount(checkpoint)
        source.bounds = oldBounds
        return bitmap
    }
}

/** 旋转/宿主尺寸变化后，等布局动画落定再重开滚动通知（毫秒）。 */
private const val HOST_RELAYOUT_RESTART_MS = 320L

/** 保活间隔（毫秒）。 */
private const val KEEP_ALIVE_INTERVAL_MS = 180L

/** 每隔这么多拍保活做一次完整核对：重新定位时钟与通知图标组，覆盖被 SystemUI 换掉的实例。 */
private const val KEEP_ALIVE_FULL_VERIFY_TICKS = 4

/** 挂载后补布局的延时（毫秒）：SystemUI 可能晚一帧才量完状态栏宿主，届时用真实宿主边界再布局一次。 */
private val RELAYOUT_SETTLE_DELAYS_MS = longArrayOf(90L, 260L)

/** 一条滚动通知的显示参数；宿主尺寸变化后重启滚动通知时原样再交给显示会话。 */
internal data class StatusScrollContent(
    val text: String,
    val icon: StatusScrollIconSlot.Source,
    val speedPxPerSecond: Int,
)

/**
 * 滚动通知的显示会话：宿主挂载器经此接口读写「当前显示的是什么」。
 *
 * 挂载、重排与保活由 [StatusScrollHostAnchor] 负责，它不持有通知内容；
 * 通知内容、面板暂停与收场都在实现这一接口的滚动通知容器里。
 */
internal interface StatusScrollSession {
    /** 当前是否有一条通知在显示。 */
    val hasText: Boolean

    /** 面板（通知中心/控制中心）展开或滚动被暂停期间为 true。 */
    val panelBlocked: Boolean

    /** 滚动是否正在进行：进行中不做周期性重排。 */
    val scrollActive: Boolean

    /** 正在显示这一条所用的停留时长（秒）。 */
    val dwellSeconds: Int

    /** 正在显示这一条的显示参数；只在 [hasText] 为 true 时读取。 */
    fun currentContent(): StatusScrollContent

    /** 挂载完成后显示宿主未定位时排队的那一条；没有排队项时不做任何事。 */
    fun showPendingIfAny()

    /** 宿主尺寸变化后按原显示参数重新显示这一条。 */
    fun show(content: StatusScrollContent, dwellSeconds: Int)

    /** 面板开始展开：立刻结束本轮滚动，被隐藏的邻居留到收起时恢复。 */
    fun suspendForPanel()

    /** 收起当前显示；[restorePeerViews] 为 true 时同时恢复被隐藏的邻居。 */
    fun clearDisplay(restorePeerViews: Boolean)

    /** 取出结束回调：重启期间不触发，重启后经 [restoreFinishedAction] 交回。 */
    fun takeFinishedAction(): (() -> Unit)?

    /** 把取出的结束回调交回；宿主尺寸变化后重启之前调用。 */
    fun restoreFinishedAction(action: (() -> Unit)?)

    /** 换到新的宿主之前撤下旧的挂载关系。 */
    fun detachForReattach()

    /** 可视宽度变化后：按新边界重算文本宽度并在原进度上继续滚动。 */
    fun onViewportChanged()

    /** 挂载完成后注册「时钟可见 ⇔ 滚动通知不可见」的逐帧复核。 */
    fun registerExclusivityListener()
}

/**
 * 把滚动通知挂到状态栏宿主上并维持它的位置：挂载、按时钟几何重排、周期保活、宿主尺寸变化后重启。
 *
 * 滚动通知不建独立窗口，而是加入宿主的 ViewGroupOverlay，画在时钟与图标子视图之上。
 * 宿主与时钟实例都可能被 SystemUI 重建：保活循环只在滚动通知真的掉出宿主时补挂，
 * 其余时间只核对邻居与时钟，不做周期性重排。位置与尺寸由 [StatusScrollHostGeometry] 换算。
 *
 * 时钟、邻居与行几何这三样都依附在宿主上，由本类创建并持有。
 *
 * @param overlay 滚动通知容器本身。
 * @param session 当前显示会话；挂载器只经它读写通知内容与显示状态。
 * @param isStyleSyncNeeded 每帧绘制前是否需要同步时钟样式，见 [StatusScrollClockTracker]。
 * @param onIconRefresh 单色图标可能需要按当前前景色重新上色时回调。
 * @param onStyleApplied 时钟样式变化并已写入画笔后回调。
 */
internal class StatusScrollHostAnchor(
    private val handler: Handler,
    private val overlay: ViewGroup,
    private val ticker: StatusScrollTickerView,
    private val session: StatusScrollSession,
    isStyleSyncNeeded: () -> Boolean,
    onIconRefresh: () -> Unit,
    onStyleApplied: () -> Unit,
) {
    /** 滚动通知这一行的几何换算。 */
    val geometry: StatusScrollHostGeometry =
        StatusScrollHostGeometry(
            resources = overlay.resources,
            host = { host },
            clock = { clock.current },
        )

    /** 状态栏时钟的定位与样式跟随。 */
    val clock: StatusScrollClockTracker =
        StatusScrollClockTracker(
            resources = overlay.resources,
            paint = ticker.paint,
            isStyleSyncNeeded = isStyleSyncNeeded,
            onIconRefresh = onIconRefresh,
            onStyleApplied = onStyleApplied,
        )

    /** 状态栏邻居的隐藏与恢复。 */
    val peers: StatusScrollPeerHider = StatusScrollPeerHider(overlay = overlay, clock = clock)

    /** 滚动通知所在的宿主容器。 */
    var host: ViewGroup? = null
        private set

    /** 滚动通知是否已加入宿主的 overlay。 */
    var isAttached = false
        private set

    /** 文字的可视宽度。 */
    var contentWidth = 0
        private set

    /** 滚动通知的视口尺寸（像素），即滚动通知容器自身的尺寸。 */
    var viewportWidth = 1
        private set
    var viewportHeight = 1
        private set

    /** 保活计数：每隔几拍完整重找一次时钟/图标，以覆盖被 SystemUI 换掉的实例。 */
    private var keepAliveTicks = 0

    /** 宿主尺寸监听：旋转/分辨率变化时重排（滚动中旋转会沿用旧宽度，右半截被裁）。 */
    private var hostLayoutOwner: View? = null
    private var hostLayoutListener: View.OnLayoutChangeListener? = null
    private var lastHostWidth = 0
    private var lastHostHeight = 0

    /** 宿主几何变化后的延迟重启；面板展开与收起时必须能取消。 */
    private var hostRestart: Runnable? = null

    /** attach 后的补布局；面板期间跳过，避免和面板动画抢帧。 */
    private val relayoutAction = Runnable {
        if (!isAttached || session.panelBlocked) return@Runnable
        relayout()
    }

    private val overlayKeepAliveAction = Runnable { keepOverlayAlive() }

    /**
     * 把滚动通知插入状态栏容器，定位到状态栏时钟所在位置。
     *
     * 面板展开期间不挂载：此时状态栏本身在动画，挂载与隐藏邻居只会和它抢帧；
     * 收起后不会凭旧状态重现，新通知会经显示会话重新挂载。
     */
    fun attach(parent: ViewGroup) {
        if (ShadePanelState.isExpanded) {
            if (session.hasText) session.suspendForPanel()
            return
        }
        var discoveredClock: View? = clock.find(parent)
        if (discoveredClock !is TextView) {
            // 被测量的 status_bar_contents / start-side 宿主可能是时钟的兄弟节点，
            // 需要遍历整个 SystemUI 装饰树才能拿到时钟真实的纵向位置。
            val root = parent.rootView
            if (root is ViewGroup && root !== parent) {
                discoveredClock = clock.find(root)
            }
        }
        val clockView = discoveredClock as? TextView
        if (clockView != null) {
            clock.adopt(clockView)
        }
        if (host === parent && isAttached) return
        session.detachForReattach()
        host = parent
        geometry.captureClockGeometry()
        installHostLayoutListener(parent)
        // 时钟可能在宿主之外（status_bar_contents 的兄弟节点）：用刚找到的实例绑定，
        // 不在 parent 子树里再找一次。
        if (clockView != null) clock.bind(clockView) else clock.bindWithin(parent)
        // 画在时钟与图标子视图之上，但不参与 ColorOS 容器的测量与子视图顺序规则。
        parent.overlay.add(overlay)
        isAttached = true
        val bounds = geometry.rowBounds(parent)
        ModuleLog.debug("BubbleNotify") {
            "STATUS_TICKER_ATTACH host=" + parent.javaClass.simpleName +
                " h=" + parent.height + " mh=" + parent.measuredHeight +
                " sbh=" + geometry.statusBarHeight() +
                " clockH=" + (clockView?.height ?: -1) +
                " clockTop=" + geometry.clockOffsetInHost(true) +
                " tickerH=" + bounds.height + " top=" + bounds.top +
                " l=" + bounds.left + " r=" + bounds.right
        }
        // 短消息阈值以「文字起点到屏幕正中」为准：尾部右侧留白不算可视宽度，
        // 否则刚好半屏的消息会被误判成超长而滚动。
        contentWidth = bounds.contentWidth(ticker.paddingLeft, ticker.iconSlot())
        ticker.visibility = View.VISIBLE
        applyLayout(bounds)
        overlay.visibility = View.VISIBLE
        if (!session.hasText) overlay.alpha = 0f
        session.showPendingIfAny()
        session.registerExclusivityListener()
        overlay.post(relayoutAction)
        for (delayMs in RELAYOUT_SETTLE_DELAYS_MS) {
            overlay.postDelayed(relayoutAction, delayMs)
        }
        if (session.hasText) {
            // 淡入动画可能在撤下时被取消，alpha 停在 0：重挂后先补满，
            // 否则邻居被藏了起来、滚动通知却画不出来，状态栏就是一片空白。
            ticker.animate().cancel()
            ticker.alpha = 1f
            // 重新挂到新的状态栏宿主后，旧时钟引用可能已经失效：立刻按新树
            // 重新隐藏邻居，不等下一次保活核对；那段时间正是
            // 「时钟和滚动通知叠在一起」的可见窗口。
            peers.hide(parent, verify = true)
            clock.copyClockStyle()
            scheduleKeepAlive()
        }
    }

    /** 安排下一次保活；只在已挂载且有通知显示时进行。 */
    fun scheduleKeepAlive() {
        handler.removeCallbacks(overlayKeepAliveAction)
        if (isAttached && session.hasText) {
            handler.postDelayed(overlayKeepAliveAction, KEEP_ALIVE_INTERVAL_MS)
        }
    }

    /** 新的一条开始显示时把保活计数归零。 */
    fun resetKeepAlive() {
        keepAliveTicks = 0
    }

    private fun keepOverlayAlive() {
        val currentHost = host
        if (!isAttached || !session.hasText || currentHost == null) return
        if (ShadePanelState.isExpanded) {
            // 面板动画期间不碰宿主视图树：结束本轮，收起后也不会复活。
            session.suspendForPanel()
            return
        }
        try {
            // 只在真的掉出宿主 overlay 时补挂：周期性 remove+add 会让整条状态栏
            // 反复重绘，是滚动掉帧的主要来源。
            if (overlay.parent == null) currentHost.overlay.add(overlay)
            if (overlay.parent == null) {
                // 挂不回宿主就画不出来：先把时钟/图标还回去，不能留一条空白状态栏。
                session.clearDisplay(restorePeerViews = true)
                return
            }
            // 滚动中可能有新的通知图标插入、时钟也可能被 SystemUI 换实例。
            // 缓存失效会自动重找；每 4 拍（约 720ms）再做一次完整核对，
            // 既不漏掉换实例，也避免每拍扫树带来的周期性卡顿。
            keepAliveTicks++
            val fullVerify = keepAliveTicks % KEEP_ALIVE_FULL_VERIFY_TICKS == 0
            peers.hide(currentHost, verify = fullVerify)
            // 滚动进行中不做周期性重排；静态显示也只在几何真的变化时重排，
            // 避免每 180ms 一次 measure/layout。
            if (!session.scrollActive) relayoutIfGeometryChanged()
        } catch (ignored: Throwable) {
        }
        scheduleKeepAlive()
    }

    /** 按当前时钟与宿主几何重排滚动通知；返回 false 表示宿主还没量好。 */
    fun applyTickerBounds(): Boolean {
        if (!isAttached) return false
        val currentHost = host ?: return false
        val current = clock.current
        if (current == null || current.parent == null) {
            val found = clock.find(currentHost)
            if (found is TextView) clock.bindWithin(currentHost)
        }
        if (currentHost.measuredWidth <= 0) return false
        geometry.captureClockGeometry()
        val bounds = geometry.rowBounds(currentHost)
        contentWidth = bounds.contentWidth(ticker.paddingLeft, ticker.iconSlot())
        // 几何没变就不 measure/layout：滚动期间只走路位移，
        // 面板动画期间也不会因为无关的保活调用触发重排。
        if (bounds.matches(overlay.left, overlay.top, viewportWidth, viewportHeight)) {
            return true
        }
        ModuleLog.debug("BubbleNotify") {
            "STATUS_TICKER_BOUNDS l=" + bounds.left + " r=" + bounds.right + " w=" + bounds.width +
                " t=" + bounds.top + " h=" + bounds.height + " cw=" + contentWidth +
                " clockTop=" + geometry.clockTop + " clockH=" + geometry.clockHeight +
                " hostW=" + currentHost.width
        }
        applyLayout(bounds)
        return true
    }

    private fun relayout() {
        if (!isAttached) return
        val currentHost = host ?: return
        // 折叠状态下的状态栏层级可能先暴露宿主、后挂上它的时钟子视图：
        // 一旦出现就重新绑定，不必等手动刷新状态栏。
        val current = clock.current
        if (current == null || current.parent == null) {
            val found = clock.find(currentHost)
            if (found is TextView) clock.bindWithin(currentHost)
        }
        if (!applyTickerBounds()) return
        if (session.hasText) {
            peers.hide(currentHost)
            clock.copyClockStyle()
            session.onViewportChanged()
        }
    }

    /**
     * 只在几何真的变化时重排。
     *
     * 保活循环若每 180ms 无条件重排，滚动通知静止不动也会触发一次 measure/layout 与邻居遍历，
     * 和面板、滚动动画争用主线程。
     */
    private fun relayoutIfGeometryChanged() {
        if (!isAttached) return
        val currentHost = host ?: return
        if (currentHost.measuredWidth <= 0) return
        geometry.captureClockGeometry()
        val bounds = geometry.rowBounds(currentHost)
        if (bounds.matches(overlay.left, overlay.top, viewportWidth, viewportHeight)) return
        relayout()
    }

    /**
     * 滚动通知被宿主重新摆放后同步可视宽度；返回 true 表示可视宽度变了。
     *
     * 宿主 ViewGroupOverlay 的布局坐标可能不同于按时钟计算的位置：这里只同步可视宽度，
     * 位置由 [applyLayout] 负责。不在布局回调里再调用 layout() 或修改 LayoutParams，
     * 以免触发宿主重排到 (0,0)。
     */
    fun syncContentWidth(laidOutWidth: Int): Boolean {
        val newContentWidth =
            StatusScrollTextLayout.contentWidth(laidOutWidth, ticker.paddingLeft, ticker.iconSlot())
        if (newContentWidth == contentWidth) return false
        contentWidth = newContentWidth
        return true
    }

    /** 统一测量与布局：记录视口尺寸，再按精确尺寸摆放。 */
    private fun applyLayout(bounds: StatusScrollRowBounds) {
        viewportWidth = Math.max(1, bounds.width)
        viewportHeight = Math.max(1, bounds.height)
        overlay.measure(
            View.MeasureSpec.makeMeasureSpec(viewportWidth, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(viewportHeight, View.MeasureSpec.EXACTLY),
        )
        overlay.layout(
            bounds.left,
            bounds.top,
            bounds.left + viewportWidth,
            bounds.top + viewportHeight,
        )
    }

    private fun installHostLayoutListener(view: View) {
        if (hostLayoutOwner === view) return
        removeHostLayoutListener()
        lastHostWidth = view.width
        lastHostHeight = view.height
        val listener =
            View.OnLayoutChangeListener { _, l, t, r, b, _, _, _, _ ->
                val w = r - l
                val h = b - t
                val minWidthChange =
                    overlay.resources.statusScrollDp(StatusScrollGeometry.HOST_WIDTH_CHANGE_DP)
                val minHeightChange =
                    overlay.resources.statusScrollDp(StatusScrollGeometry.HOST_HEIGHT_CHANGE_DP)
                val changed =
                    StatusScrollGeometry.hostGeometryChanged(
                        width = w,
                        height = h,
                        lastWidth = lastHostWidth,
                        lastHeight = lastHostHeight,
                        minWidthChange = minWidthChange,
                        minHeightChange = minHeightChange,
                    )
                lastHostWidth = w
                lastHostHeight = h
                if (changed) onHostGeometryChanged()
            }
        hostLayoutOwner = view
        hostLayoutListener = listener
        view.addOnLayoutChangeListener(listener)
    }

    private fun removeHostLayoutListener() {
        val owner = hostLayoutOwner
        val listener = hostLayoutListener
        if (owner != null && listener != null) {
            runCatching { owner.removeOnLayoutChangeListener(listener) }
        }
        hostLayoutOwner = null
        hostLayoutListener = null
    }

    /**
     * 宿主宽高变了（旋转/分辨率）：滚动通知还按旧方向的宽度画，右侧会被屏幕边缘裁掉。
     * 时钟此刻处于隐藏状态、量不到新位置，所以先收起、等宿主完成布局，再按新几何重开这一条。
     */
    private fun onHostGeometryChanged() {
        if (!session.hasText) return
        if (ShadePanelState.isExpanded) {
            // 面板展开时宿主经常跟着重建：这时重启滚动只会和面板动画抢帧，
            // 而且收起后会出现「按旧方向绘制的滚动通知压在时钟上」。
            session.suspendForPanel()
            return
        }
        val content = session.currentContent()
        val callback = session.takeFinishedAction()
        cancelPendingRestart()
        session.clearDisplay(restorePeerViews = true)
        session.restoreFinishedAction(callback)
        val restart = Runnable {
            hostRestart = null
            if (!session.hasText && !ShadePanelState.isExpanded) {
                runCatching { session.show(content, session.dwellSeconds) }
            }
        }
        hostRestart = restart
        handler.postDelayed(restart, HOST_RELAYOUT_RESTART_MS)
    }

    /** 取消宿主几何变化后的延迟重启。 */
    fun cancelPendingRestart() {
        val restart = hostRestart ?: return
        hostRestart = null
        handler.removeCallbacks(restart)
    }

    /** 停止保活：收起当前显示时调用。 */
    fun releaseKeepAlive() {
        handler.removeCallbacks(overlayKeepAliveAction)
    }

    /** 停止保活并撤下宿主尺寸监听与延迟重启；滚动通知仍留在宿主上。 */
    fun releaseHostListeners() {
        handler.removeCallbacks(overlayKeepAliveAction)
        cancelPendingRestart()
        removeHostLayoutListener()
    }

    /** 把滚动通知从宿主的 overlay 中移除。 */
    fun removeFromHost() {
        val currentHost = host
        if (currentHost != null && isAttached) {
            try {
                currentHost.overlay.remove(overlay)
            } catch (ignored: Throwable) {
            }
        }
        isAttached = false
    }
}

/** dp 换算为像素；滚动通知的各协作类共用同一套密度换算。 */
internal fun Resources.statusScrollDp(value: Float): Int =
    Math.round(value * displayMetrics.density)

/** 滚动通知在宿主内的位置与尺寸（宿主坐标）。 */
internal data class StatusScrollRowBounds(
    val left: Int,
    val top: Int,
    val right: Int,
    val width: Int,
    val height: Int,
) {
    /** 与滚动通知当前摆放的位置和尺寸完全一致。 */
    fun matches(currentLeft: Int, currentTop: Int, currentWidth: Int, currentHeight: Int): Boolean =
        left == currentLeft && top == currentTop && width == currentWidth &&
            height == currentHeight

    /** 文字的可视宽度：扣掉滚动通知视图的左内边距与图标槽。 */
    fun contentWidth(paddingLeft: Int, iconSlot: Int): Int =
        StatusScrollTextLayout.contentWidth(width, paddingLeft, iconSlot)
}

/** 滚动通知文字段在屏幕上的位置。 */
internal data class StatusScrollTextRect(
    val screenLeft: Int,
    val screenTop: Int,
    val height: Int,
    /** 文字起点相对滚动通知左沿的偏移（含滚动通知视图的左内边距与图标槽）。 */
    val textStartOffset: Int,
)

/**
 * 滚动通知这一行的几何：按时钟在宿主内的位置换算滚动通知的高度、纵向落点与右界。
 *
 * 滚动通知要和时钟同高同中心，而不是和宿主容器中心对齐。显示滚动通知时时钟会被藏起来，
 * 因此时钟的纵向几何必须在隐藏邻居之前采样并记住。
 *
 * @param host 滚动通知所在的宿主容器。
 * @param clock 当前采信的状态栏时钟。
 */
internal class StatusScrollHostGeometry(
    private val resources: Resources,
    private val host: () -> ViewGroup?,
    private val clock: () -> TextView?,
) {
    /** 时钟最后一次可见时的纵向位置（宿主坐标）；尚未采到时为 -1。 */
    private var clockTopPx = -1
    private var clockHeightPx = 0

    /** 已采到的时钟纵向位置（宿主坐标）；尚未采到时为 -1。 */
    val clockTop: Int get() = clockTopPx

    /** 已采到的时钟高度；尚未采到时为 0。 */
    val clockHeight: Int get() = clockHeightPx

    /**
     * 记住时钟的纵向位置与高度；必须在隐藏邻居之前调用。
     *
     * 只采信完全可见的时钟：隐藏期间的位移与透明度不代表静止位置，按它们算出的落点会偏。
     */
    fun captureClockGeometry() {
        val clockView = clock() ?: return
        val capturable =
            StatusScrollGeometry.isClockCapturable(
                visible = clockView.visibility == View.VISIBLE,
                translationY = clockView.translationY,
                alpha = clockView.alpha,
                height = clockView.height,
            )
        if (!capturable) return
        clockTopPx = clockOffsetInHost(vertical = true)
        clockHeightPx = clockView.height
    }

    /** 时钟相对宿主的偏移（最小为 0）；[vertical] 为 true 时取纵向。 */
    fun clockOffsetInHost(vertical: Boolean): Int {
        val clockView = clock() ?: return 0
        val currentHost = host() ?: return 0
        try {
            val clockLocation = IntArray(2)
            val parentLocation = IntArray(2)
            clockView.getLocationInWindow(clockLocation)
            currentHost.getLocationInWindow(parentLocation)
            return Math.max(
                0,
                if (vertical) {
                    clockLocation[1] - parentLocation[1]
                } else {
                    clockLocation[0] - parentLocation[0]
                },
            )
        } catch (ignored: Throwable) {
            return if (vertical) clockView.top else clockView.left
        }
    }

    /** 滚动通知这一行的高度。 */
    fun rowHeight(): Int {
        val minRow = resources.statusScrollDp(StatusScrollGeometry.MIN_ROW_HEIGHT_DP)
        // 优先用时钟高度：滚动通知要和时钟同高同中心，而不是和宿主容器中心对齐。
        if (clockHeightPx > 0) {
            return StatusScrollGeometry.rowHeightForClock(
                clockHeight = clockHeightPx,
                statusBarHeight = statusBarHeight(),
                minRow = minRow,
            )
        }
        val currentHost = host()
        var hostHeight = currentHost?.height ?: 0
        if (hostHeight <= 0 && currentHost != null) hostHeight = currentHost.measuredHeight
        val clockViewHeight = clock()?.height ?: 0
        return StatusScrollGeometry.rowHeightForHost(
            hostHeight = hostHeight,
            clockViewHeight = clockViewHeight,
            statusBarHeight = statusBarHeight(),
            minRow = minRow,
        )
    }

    /** 滚动通知这一行的纵向落点。 */
    fun centeredTop(height: Int): Int {
        // 与时钟中心对齐：top + height/2 == clockTop + clockHeight/2。
        if (clockTopPx >= 0 && clockHeightPx > 0) {
            val aligned = clockTopPx + (clockHeightPx - height) / 2
            if (aligned >= 0) return aligned
        }
        val currentHost = host()
        var hostHeight = currentHost?.height ?: 0
        if (hostHeight <= 0 && currentHost != null) hostHeight = currentHost.measuredHeight
        return StatusScrollGeometry.centeredTop(
            height = height,
            clockTop = clockTopPx,
            clockHeight = clockHeightPx,
            hostHeight = hostHeight,
            centerBias = resources.statusScrollDp(HOST_CENTER_BIAS_DP),
        )
    }

    /** 右界固定为屏幕顶部中点，再换算到完整状态栏宿主坐标。 */
    fun rightBoundary(parent: ViewGroup): Int {
        val root = parent.rootView
        val rootLocation = IntArray(2)
        val hostLocation = IntArray(2)
        root.getLocationOnScreen(rootLocation)
        parent.getLocationOnScreen(hostLocation)
        val screenWidth = root.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
        return StatusTickerBounds.rightBoundary(
            screenLeft = rootLocation[0],
            screenWidth = screenWidth,
            hostLeft = hostLocation[0],
        )
    }

    /** 按当前时钟与宿主几何算出滚动通知的位置与尺寸。 */
    fun rowBounds(parent: ViewGroup): StatusScrollRowBounds {
        val left = clockOffsetInHost(vertical = false)
        val height = rowHeight()
        val top = centeredTop(height)
        val right = rightBoundary(parent)
        return StatusScrollRowBounds(left, top, right, Math.max(1, right - left), height)
    }

    /** 状态栏高度（像素）；系统没有给出该尺寸资源时按 24dp 计。 */
    fun statusBarHeight(): Int {
        val id = resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id == 0) {
            resources.statusScrollDp(FALLBACK_STATUS_BAR_HEIGHT_DP)
        } else {
            resources.getDimensionPixelSize(id)
        }
    }

    /**
     * 流体云（胶囊/实时活动）当前是否真的盖住短消息文字区域。
     *
     * 只看同一条状态栏窗口里的真实可见胶囊，并且只和短消息静态文字实际绘制区域
     * （左对齐的图标/文字段）比较：滚动通知视口右半延伸到屏幕中点的空白区不算，
     * 所以胶囊在视口右侧但没碰到文字时，短消息仍保持按长度自适应、不滚动。
     *
     * @param attached 滚动通知是否已挂到宿主上。
     * @param exclude 流体云检测要跳过的视图（滚动通知自身）。
     * @param textWidth 短消息文字的绘制宽度；只在确实存在流体云时读取。
     * @param textRect 文字段的屏幕位置；只在确实存在流体云且文字有宽度时读取。
     */
    fun fluidCloudCoversShortText(
        parent: ViewGroup,
        attached: Boolean,
        exclude: View,
        textWidth: () -> Float,
        textRect: () -> StatusScrollTextRect,
    ): Boolean {
        if (!attached) return false
        val cloud =
            runCatching {
                FluidCloudDetector.find(
                    resources,
                    exclude = exclude,
                    windowRoot = parent.rootView,
                )
            }.getOrNull() ?: return false
        val width = textWidth()
        if (width <= 0f) return false
        val rect = textRect()
        val covered =
            StatusTickerBounds.coversShortText(
                tickerScreenLeft = rect.screenLeft,
                tickerScreenTop = rect.screenTop,
                tickerScreenHeight = rect.height,
                textStartOffset = rect.textStartOffset,
                textWidth = width,
                cloudLeft = cloud.left,
                cloudTop = cloud.top,
                cloudRight = cloud.right,
                cloudBottom = cloud.bottom,
            )
        if (covered) {
            val textLeft = rect.screenLeft + rect.textStartOffset
            ModuleLog.debug("BubbleNotify") {
                "STATUS_TICKER_FLUID_CLOUD_OVERLAP textL=" + textLeft +
                    " textR=" + (textLeft + ceil(width.toDouble()).toInt()) +
                    " top=" + rect.screenTop +
                    " bottom=" + (rect.screenTop + rect.height) +
                    " cloud=" + cloud.left + "," + cloud.top + "," +
                    cloud.right + "," + cloud.bottom
            }
        }
        return covered
    }

    private companion object {
        /** 在宿主内居中时相对正中的下移量（dp），也是宿主完成布局前的落点。 */
        const val HOST_CENTER_BIAS_DP = 4f

        const val FALLBACK_STATUS_BAR_HEIGHT_DP = 24f
    }
}

/**
 * 滚动通知静态显示时文字的位图切片缓存。
 *
 * 不滚动的短通知每帧只对可见的一两片做 drawBitmap，不逐帧走字形排版。
 * 位图用到才生成：整条文本一次铺满二十多张位图会在主线程上造成一次可见停顿。
 * 文本、字号、颜色、高度、字体任一变化都会使缓存失效，旧位图随之回收。
 */
internal class StatusScrollTextTiles {
    private var tiles: Array<Bitmap?> = emptyArray()
    private var rasterSource: String = ""
    private var rasterTextSize = -1f
    private var rasterColor = 0
    private var rasterHeight = -1
    private var rasterTypeface: Typeface? = null

    /** 切片槽位的数量。 */
    val count: Int get() = tiles.size

    /** 第 [index] 片已经生成的位图；尚未生成或下标越界时为 null。 */
    fun tileAt(index: Int): Bitmap? = tiles.getOrNull(index)

    /**
     * 准备切片槽位（不分配位图）；返回 false 表示这一帧不走切片。
     *
     * 懒测量的长通知只画可视段，不走切片：整条预渲染要在首帧一次铺二十多张位图，
     * 正是起滚瞬间卡顿的来源。
     */
    fun prepare(
        lazyWidths: Boolean,
        text: String,
        paint: TextPaint,
        height: Int,
        textWidth: Float,
    ): Boolean {
        if (lazyWidths) {
            if (tiles.isNotEmpty()) recycle()
            return false
        }
        val valid =
            tiles.isNotEmpty() && rasterSource == text &&
                rasterTextSize == paint.textSize && rasterColor == paint.color &&
                rasterHeight == height && rasterTypeface === paint.typeface
        if (valid) return true
        recycle()
        if (text.isEmpty() || height <= 0 || textWidth <= 0f) return false
        val count = TextRasterTiles.tileCount(textWidth)
        if (count <= 0) return false
        tiles = arrayOfNulls(count)
        rasterSource = text
        rasterTextSize = paint.textSize
        rasterColor = paint.color
        rasterHeight = height
        rasterTypeface = paint.typeface
        return true
    }

    /**
     * 取第 [index] 片：用到才生成，之后复用。
     *
     * 位图分配失败时返回 null，滚动通知据此退回逐帧绘制文字，保证文字不消失。
     */
    fun obtain(index: Int, text: String, textWidth: Float, height: Int, paint: TextPaint): Bitmap? {
        tiles.getOrNull(index)?.let { return it }
        if (index < 0 || index >= tiles.size) return null
        val width = TextRasterTiles.tileWidth(textWidth, index)
        if (width <= 0) return null
        val started = SystemClock.uptimeMillis()
        val bmp =
            runCatching { Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888) }
                .getOrNull()
                ?: return null
        val rasterPaint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = paint.color
                textSize = paint.textSize
                typeface = paint.typeface
            }
        val metrics = rasterPaint.fontMetrics
        val canvas = Canvas(bmp)
        canvas.translate(-(index * TextRasterTiles.TILE_PX).toFloat(), 0f)
        canvas.drawText(
            text,
            1f,
            StatusScrollTextLayout.baselineY(height, metrics.ascent, metrics.descent),
            rasterPaint,
        )
        tiles[index] = bmp
        ModuleLog.debug("BubbleNotify") {
            "STATUS_TICKER_RASTER_TILE_" + index +
                "_" + (SystemClock.uptimeMillis() - started) + "ms"
        }
        return bmp
    }

    private fun recycle() {
        for (tile in tiles) tile?.let { runCatching { it.recycle() } }
        tiles = emptyArray()
    }
}

/**
 * 滚动通知的动画驱动：按 vsync 逐帧推进位移，长消息从开头滚到末尾后通知容器收场。
 *
 * 长消息只滚一遍：位移从 0 推进到「文本右缘越过可视区左沿」即算滚完，随即回调 [onPassFinished]；
 * 不回到起点重复滚动，也不在末尾停留，「滚动轮数」不再参与滚动通知。
 *
 * 本类只持有位移、速度、帧统计与整条文本的测量宽度；测量宽度同时是起滚判定的输入
 * 与诊断日志的字段。是否需要滚动、面板期间是否禁止起帧都由容器判定，经构造参数按需读取；
 * 位移推进与滚完判定的规则分别是 HorizontalTickerMotion 与 logic/ 的 StatusScrollMotion。
 * 帧回调与延时都落在 [handler] 所在的主线程。
 *
 * @param ticker 被驱动的滚动通知视图。
 * @param hasText 容器当前是否有一条通知在显示。
 * @param textEmpty 当前文案是否为空；没有文字在显示时不读取。
 * @param panelBlocked 面板（通知中心/控制中心）展开或滚动被暂停期间为 true；没有文字或文案为空时不读取。
 * @param textNeedsScroll 文本是否超出可视宽度或被流体云胶囊盖住；只在可以起滚时读取。
 * @param contentWidth 文字的可视宽度。
 * @param viewportWidth 滚动通知的视口宽度：决定懒测量的宽度表要补到哪里。
 * @param onShortDwell 短消息不滚动时安排停留与移除。
 * @param onPassFinished 这一遍从开头滚到了末尾：容器立即收回。
 */
internal class StatusScrollDriver(
    private val handler: Handler,
    private val ticker: StatusScrollTickerView,
    private val hasText: () -> Boolean,
    private val textEmpty: () -> Boolean,
    private val panelBlocked: () -> Boolean,
    private val textNeedsScroll: () -> Boolean,
    private val contentWidth: () -> Int,
    private val viewportWidth: () -> Int,
    private val onShortDwell: () -> Unit,
    private val onPassFinished: () -> Unit,
) {
    /** 滚动位移：0 表示文本左缘贴着可视区左沿，负值是已经向左滚出的距离。 */
    private var scrollOffset = 0f
    private var scrollActive = false
    private var scrollPxPerSecond = ModulePreferences.DEFAULT_STATUS_SCROLL_SPEED.toFloat()
    private var lastScrollStepAt = 0L

    /** 本轮滚动的帧间隔统计：用来确认卡顿是滚动通知自己绘制慢，还是宿主主线程被别处占住。 */
    private val frameStats = StatusScrollFrameStats()

    private var measuredWidth = 0f

    private val scrollFrame = Choreographer.FrameCallback { stepScroll() }

    /** 滚动动画是否正在进行。 */
    val isActive: Boolean get() = scrollActive

    /** 滚动速度（像素/秒）。 */
    val pxPerSecond: Float get() = scrollPxPerSecond

    /** 整条文本的测量宽度（含滚动通知视图的左右留白）；没有文字时为 0。 */
    val measuredTextWidth: Float get() = measuredWidth

    /**
     * 按当前可视宽度重算整条文本的测量宽度，并把已有位移夹回合法区间。
     *
     * 可视宽度变了（打字、旋屏、挖孔避让、SystemUI 重建）时都要调用：
     * 滚动要接着走，而不是被打回起点。
     */
    fun remeasure() {
        if (!hasText() || textEmpty()) return
        // 文本宽度以 paint 的测量值为准，并带上滚动通知视图自身的左右留白：
        // 这个值同时是「滚动距离」和「滚动通知视图的布局宽度」，两者必须一致，
        // 否则要么末尾断字，要么滚过头留白。
        // 不经过 TextView 的测量，就不会被上一条通知的宽度带偏。
        measuredWidth = if (contentWidth() <= 0) {
            0f
        } else {
            ticker.textWidth + ticker.paddingLeft + ticker.paddingRight
        }
        clampToLimit()
    }

    /** 文本是否比可视区宽；被流体云胶囊盖住的情况不在这里判断。 */
    fun widerThanViewport(): Boolean =
        HorizontalTickerMotion.shouldScroll(measuredWidth, contentWidth().toFloat())

    /** 新的一条开始显示：速度按设置定义收口。 */
    fun begin(speedPxPerSecond: Int) {
        scrollPxPerSecond = ModulePreferences.coerceStatusScrollSpeed(speedPxPerSecond).toFloat()
    }

    /**
     * 整条文本的测量宽度清零；收起当前显示时调用。
     *
     * 测量宽度描述的是正在显示的那一条通知：收起后没有文字在显示，这个宽度不能继续保留。
     */
    fun resetMeasuredWidth() {
        measuredWidth = 0f
    }

    /** 位移回到起点。 */
    fun resetOffset() {
        scrollOffset = 0f
    }

    /**
     * 把位移夹回合法区间，并同步到滚动通知视图。
     *
     * 懒测量模式下整条宽度还没量完时不能拿「已量的前缀」当终点（会把长通知提前判成滚完），
     * 此时终点按「未知」处理。
     */
    fun clampToLimit() {
        if (!scrollActive) return
        scrollOffset = HorizontalTickerMotion.clampOffset(scrollOffset, scrollLimitWidth())
        ticker.offsetX = scrollOffset
    }

    /** 文本超出可视宽度才滚；短文本保持左对齐静态显示（流体云遮挡时除外）。 */
    fun startOrContinueScroll() {
        val verdict =
            StatusScrollDisplay.startVerdict(
                hasText = hasText(),
                textEmpty = textEmpty(),
                panelBlocked = panelBlocked(),
                textNeedsScroll = textNeedsScroll,
            )
        when (verdict) {
            StatusScrollDisplay.Start.RUN -> beginFrames()
            StatusScrollDisplay.Start.STOP_WITH_DWELL -> {
                stop()
                ticker.offsetX = 0f
                onShortDwell()
            }
            StatusScrollDisplay.Start.STOP -> stop()
        }
    }

    /** 开始或继续逐帧推进：位移从滚动通知视图当前的位置接着走。 */
    private fun beginFrames() {
        if (!scrollActive) {
            scrollActive = true
            ModuleLog.debug("BubbleNotify") {
                "STATUS_TICKER_SCROLL_START textW=" + measuredWidth.toInt() +
                    " contentW=" + contentWidth() + " px/s=" + scrollPxPerSecond
            }
            // 进场即滚：停留会看起来像掉了一帧。
            scrollOffset = HorizontalTickerMotion.clampOffset(ticker.offsetX, scrollLimitWidth())
            lastScrollStepAt = SystemClock.uptimeMillis()
            frameStats.reset()
        }
        scrollOffset = HorizontalTickerMotion.clampOffset(scrollOffset, scrollLimitWidth())
        ticker.offsetX = scrollOffset
        scheduleScrollStep(0L)
    }

    /** 停止逐帧推进，并输出本轮的帧统计。 */
    fun stop() {
        scrollActive = false
        Choreographer.getInstance().removeFrameCallback(scrollFrame)
        logScrollFrameStats()
    }

    /**
     * 本轮滚动的帧间隔统计（诊断模式开启时输出）。
     *
     * 用来区分「滚动通知自己画得慢」和「宿主主线程被别处占住」：
     * 平均值与最大值都接近 vsync 间隔时，卡顿不在滚动链路里。
     */
    private fun logScrollFrameStats() {
        val count = frameStats.count
        if (count <= 0) return
        ModuleLog.debug("BubbleNotify") {
            "STATUS_TICKER_FRAME_STATS_n" + count + "_avg" + frameStats.averageMs() +
                "_max" + frameStats.maxFrameMs + "_over20_" + frameStats.overBudgetFrames
        }
        frameStats.reset()
    }

    /** 位移能走到多远：整条宽度还没量完时为「未知」。 */
    private fun scrollLimitWidth(): Float = ticker.totalWidth() ?: Float.MAX_VALUE

    /** 逐帧回调对齐 vsync：比 postDelayed(16) 少一次唤醒抖动。 */
    private fun scheduleScrollStep(delayMs: Long) {
        val choreographer = Choreographer.getInstance()
        choreographer.removeFrameCallback(scrollFrame)
        if (!scrollActive) return
        if (panelBlocked()) {
            scrollActive = false
            return
        }
        if (delayMs > 0L) {
            handler.postDelayed(
                { if (scrollActive) choreographer.postFrameCallback(scrollFrame) },
                delayMs,
            )
        } else {
            choreographer.postFrameCallback(scrollFrame)
        }
    }

    private fun stepScroll() {
        if (!hasText() || !scrollActive) return
        if (panelBlocked()) {
            stop()
            return
        }
        val timestamp = SystemClock.uptimeMillis()
        val elapsed = Math.max(1L, timestamp - lastScrollStepAt)
        lastScrollStepAt = timestamp
        frameStats.record(elapsed)
        // 记下每一次明显的停顿：和别的周期任务（例如网速刷新）对时间戳就能定位来源。
        if (StatusScrollMotion.isSlowFrame(elapsed)) {
            ModuleLog.debug("BubbleNotify") { "STATUS_TICKER_SLOW_FRAME_" + elapsed }
        }
        // 卡顿后不追帧：按固定帧预算推进。真实间隔超过预算时宁可整体慢一点，
        // 也不在恢复的第一帧一次性推进积压的位移（跳变比慢一帧更明显）。
        if (StatusScrollMotion.isStall(elapsed)) {
            ModuleLog.debug("BubbleNotify") {
                "STATUS_TICKER_SCROLL_STALL_" + elapsed + "ms_drop" +
                    (elapsed - HorizontalTickerMotion.MAX_STEP_MS)
            }
        }
        // 懒测量模式下整条宽度可能还没量完：此时不能拿前缀宽度当终点（会提前判成「滚完」）。
        // 先把宽度表补到可视区右缘，量完了才拿总宽做终点；还没量完就按「未知」推进，不提前收场。
        // 只有懒测量（还没量完）的长通知才需要补表：短通知已经整条量好。
        if (ticker.totalWidth() == null) {
            ticker.prepareWidthsUpTo(-scrollOffset + viewportWidth().toFloat())
        }
        val totalWidth = ticker.totalWidth()
        val advanced =
            HorizontalTickerMotion.advanceOffset(
                offset = scrollOffset,
                elapsedMs = HorizontalTickerMotion.stepBudgetMs(elapsed),
                pxPerSecond = scrollPxPerSecond,
                textWidth = totalWidth ?: Float.MAX_VALUE,
            )
        val settlement =
            StatusScrollMotion.settle(advancedOffset = advanced, totalWidth = totalWidth)
        if (settlement.finished) {
            // 这一遍已经从开头滚到末尾、文本全部滚出可视区：立即收回，
            // 不在末尾停留，也不再回到起点滚一遍。
            // 「停留时长」只服务不滚动的短消息；滚动完再停，状态栏只剩左边一个孤立图标。
            onPassFinished()
            return
        }
        scrollOffset = settlement.offset
        ticker.offsetX = scrollOffset
        scheduleScrollStep(0L)
    }
}

/**
 * 滚动通知的纯文本视图：自己算基线、自己裁可视区，不经过 TextView 的排版。
 *
 * TextView 在宽度被父级反复改动时会把 Layout 建在旧宽度上，出现换行、文字被顶到顶部、
 * 只显示一截；因此直接 drawText：基线固定垂直居中，横向位移由 [offsetX] 控制，几何完全可控。
 *
 * 本类只做测量与绘制。是否正在滚动、面板期间是否禁止绘制都不在这里判断，
 * 分别经 [isScrollActive] 与 [isPanelBlocked] 向容器读取。
 *
 * @param isPanelBlocked 面板（通知中心/控制中心）展开或滚动被暂停时为 true：这一帧不绘制。
 * @param isScrollActive 滚动动画是否正在进行：进行中一律走文字绘制路径。
 */
/** 图标与文字之间的间距（dp）。 */
private const val ICON_TEXT_GAP_DP = 4f

internal class StatusScrollTickerView(
    context: Context,
    private val isPanelBlocked: () -> Boolean,
    private val isScrollActive: () -> Boolean,
) : View(context) {
    val paint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    var text: String = ""
        set(value) {
            field = value
            refreshWidth()
            invalidate()
        }
    var textWidth: Float = 0f
        private set

    /** 左侧固定图标（通知图标），不参与滚动。 */
    var icon: Bitmap? = null
        set(value) {
            field = value
            invalidate()
        }

    private val iconPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)

    // 逐帧 onDraw 里不新建 FontMetrics / RectF：持续产生的临时对象在 165Hz 滚动长文本时
    // 会偶尔触发一次 GC，视觉表现为短暂卡顿。
    private val iconDst = RectF()
    private var baselineY = Float.NaN
    private var baselineHeight = -1
    private var baselineTextSize = -1f

    /** 静态显示时的文字位图切片；滚动中不使用。 */
    private val tiles = StatusScrollTextTiles()

    // 懒测量的宽度表：位图切片放不下的超长文本只画与视口相交的那一段字符，每帧成本与总长无关。
    private var widthTable: StatusScrollWidthTable? = null
    private var widthSource: String = ""
    private var widthTextSize = -1f
    private var widthTypeface: Typeface? = null

    /** 这条文本是否走懒测量：长通知不整条 measureText。 */
    private var lazyWidths = false

    /** 图标占用的横向宽度（图标 + 与文字的间距）；没有图标时为 0。 */
    fun iconSlot(): Int = if (icon == null) 0 else iconSize() + dp(ICON_TEXT_GAP_DP)

    /** 图标与时钟字号同高（paint.textSize 由时钟样式同步过来）。 */
    private fun iconSize(): Int = paint.textSize.toInt().coerceAtLeast(1)
    var offsetX: Float = 0f
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    fun refreshWidth() {
        if (text.isEmpty()) {
            textWidth = 0f
            lazyWidths = false
            resetWidthIndex()
            return
        }
        val lazy = StatusScrollTextLayout.usesLazyWidth(text.length)
        // 宽度只由「文本 + 字号 + 字体」决定：状态栏的着色在换应用/面板动画时每帧都会变，
        // 着色变化不该重建宽度表，每帧重新量 256 字比整条量一次的开销更大。
        val sameShape = lazy == lazyWidths && widthSource == text &&
            widthTextSize == paint.textSize && widthTypeface === paint.typeface
        if (sameShape) return
        // 长通知不整条 measureText：那一趟字形排版在主线程上是几毫秒到十几毫秒，
        // 正好压在挂载滚动通知、隐藏邻居的同一帧上，因此改为按需测量（见 ensureWidthsCovering）。
        lazyWidths = lazy
        resetWidthIndex()
        if (lazyWidths) {
            primeWidths()
        } else {
            textWidth = paint.measureText(text)
        }
        // 这里不主动清缓存：切片与宽度表各自按「文本 + 字号 + 颜色 + 字体」校验，
        // 状态栏每秒十几次的样式回调会把它们清掉再重建一遍（超长文本尤其明显）。
        // 真正变化时下次绘制会命中校验失败并自行回收重建。
    }

    /** 丢掉懒测量的宽度表（文本/字号/字体变化时）。 */
    private fun resetWidthIndex() {
        if (widthTable != null) {
            // 只在「已有缓存却被判失效」时留痕：能直接看出是文本、字号还是字体变了。
            ModuleLog.debug("BubbleNotify") {
                "STATUS_TICKER_WIDE_INVALID_src" + (widthSource == text) +
                    "_sz" + (widthTextSize == paint.textSize) +
                    "_tf" + (widthTypeface === paint.typeface)
            }
        }
        widthTable = null
        widthSource = text
        widthTextSize = paint.textSize
        widthTypeface = paint.typeface
    }

    /** 先量一小块：让 [textWidth] 立刻有个可用的前缀宽度（判断要不要滚就够了）。 */
    private fun primeWidths() {
        val table = ensureWidthsCovering(0f) ?: return
        textWidth = table.coveredWidth
        ModuleLog.debug("BubbleNotify") {
            "STATUS_TICKER_WIDE_TEXT_" + text.length + "chars_indexed_" + table.indexed
        }
    }

    /**
     * 把累计宽度表补齐到能覆盖文本坐标 [x] 为止。
     *
     * 只在主线程绘制或推进时调用；每块最多 [StatusScrollTextLayout.WIDTH_CHUNK] 个字，
     * 单帧成本有上限，与文本总长无关。文本为空时返回 null。
     */
    private fun ensureWidthsCovering(x: Float): StatusScrollWidthTable? {
        if (text.isEmpty()) return null
        val table = currentOrNewWidthTable()
        // 至少量完第一块：判定「要不要滚」和首帧绘制都需要一个前缀宽度。
        while (true) {
            val need = table.pendingCountFor(x)
            if (need <= 0) break
            val chunk = FloatArray(need)
            paint.getTextWidths(text, table.indexed, table.indexed + need, chunk)
            table.appendChunk(chunk)
        }
        return table
    }

    /** 取当前宽度表；文本/字号/字体变了就换一张新的（稍后按需补齐）。 */
    private fun currentOrNewWidthTable(): StatusScrollWidthTable {
        val existing = widthTable
        if (existing != null && widthSource == text && widthTextSize == paint.textSize &&
            widthTypeface === paint.typeface
        ) {
            return existing
        }
        resetWidthIndex()
        val fresh = StatusScrollWidthTable(text.length)
        widthTable = fresh
        return fresh
    }

    /**
     * 整条文本的总宽度；懒测量模式下还没量完时返回 null。
     *
     * 滚动到末尾的判定用得到它：没量完就不能断定「已经滚到底」。
     */
    fun totalWidth(): Float? {
        if (!lazyWidths) return textWidth
        val table = widthTable ?: return null
        if (!table.isComplete) return null
        return table.coveredWidth
    }

    /**
     * 把懒测量的宽度表补齐到文本坐标 [textX]。
     *
     * 滚动推进方也要能补：否则窗口不重绘（息屏、状态栏不刷新）时宽度表不前进，
     * 「滚到底」就永远判不出来。
     */
    fun prepareWidthsUpTo(textX: Float) {
        ensureWidthsCovering(textX)
    }

    /** 渐隐遮罩缓存：只在宽度/两端渐隐宽度/文字颜色变化时重建。 */
    private var fadeShader: Shader? = null
    private var fadeSignature: StatusScrollEdgeFade.Signature? = null

    override fun onDraw(canvas: Canvas) {
        // 面板展开的那一帧起就不再画：清理动作可能排到下一个主线程消息，
        // 这里覆盖「两帧之间滚动通知覆盖在面板/时钟上」的窗口。
        if (isPanelBlocked()) return
        val slot = iconSlot()
        icon?.let { bitmap ->
            val size = iconSize()
            val top = (height - size) / 2f
            iconDst.set(paddingLeft.toFloat(), top, paddingLeft + size.toFloat(), top + size)
            canvas.drawBitmap(bitmap, null, iconDst, iconPaint)
        }
        if (text.isEmpty()) return
        val textLeft = paddingLeft + slot
        // 滚动中一律走文字路径：位图切片的 drawBitmap 不吃 Paint 的 shader，
        // 两端渐隐会变成硬切。文字路径每帧只画可见的十几个字，成本一样可控；
        // 切片留给不滚动的静态显示（那时不需要渐隐）。
        val scrolling = isScrollActive() || offsetX != 0f
        val tiled = !scrolling && tiles.prepare(lazyWidths, text, paint, height, textWidth)
        canvas.save()
        canvas.clipRect(
            textLeft.toFloat(),
            0f,
            width.toFloat(),
            height.toFloat(),
        )
        // 两端渐隐只加在文字本身：文字从右缘淡入、向左缘淡出，
        // 到边界时不再被硬切。
        val shader = edgeFadeShader()
        if (shader != null) paint.shader = shader
        if (tiled) {
            // 只画与可视区相交的那一两片：整条文字再长，每帧的绘制量也不变。
            val baseX = textLeft + offsetX
            val visible =
                TextRasterTiles.visibleTiles(
                    baseX,
                    textLeft.toFloat(),
                    width.toFloat(),
                    tiles.count,
                )
            if (!visible.isEmpty()) {
                var ready = true
                for (index in visible) {
                    if (tiles.obtain(index, text, textWidth, height, paint) == null) {
                        ready = false
                        break
                    }
                }
                if (ready) {
                    for (index in visible) {
                        canvas.drawBitmap(
                            tiles.tileAt(index)!!,
                            baseX + index * TextRasterTiles.TILE_PX,
                            0f,
                            paint,
                        )
                    }
                } else {
                    drawDirectText(canvas, textLeft)
                }
            }
        } else {
            drawWideText(canvas, textLeft)
        }
        if (shader != null) paint.shader = null
        canvas.restore()
    }

    /**
     * 只把与视口相交的字符交给画布，每帧成本与文本总长无关。
     *
     * 整条逐帧 drawText 会执行整段字形排版，33k px 的通知即由此出现「顿一下」。
     * 宽度表由 [ensureWidthsCovering] 按需补齐：起滚那一帧只量可视区需要的部分。
     */
    private fun drawWideText(canvas: Canvas, textLeft: Int) {
        val viewLeft = -offsetX
        val viewRight = viewLeft + (width - textLeft)
        val table = ensureWidthsCovering(viewRight)
        if (table == null || table.indexed <= 0) {
            drawDirectText(canvas, textLeft)
            return
        }
        updateBaseline()
        val range = TickerTextRange.visible(table.widths(), table.indexed, viewLeft, viewRight)
        if (range.isEmpty()) return
        // 不得从 emoji 等代理对中间切分：切开后绘制为半个字形。
        val safe = StatusScrollTextLayout.surrogateSafeRange(text, range.first, range.last + 1)
        canvas.drawText(
            text,
            safe.first,
            safe.last + 1,
            textLeft + offsetX + table.widths()[safe.first],
            baselineY,
            paint,
        )
    }

    private fun updateBaseline() {
        if (baselineHeight != height || baselineTextSize != paint.textSize) {
            val metrics = paint.fontMetrics
            baselineY = StatusScrollTextLayout.baselineY(height, metrics.ascent, metrics.descent)
            baselineHeight = height
            baselineTextSize = paint.textSize
        }
    }

    /** 逐帧绘制整条文字；位图切片取不到时用它兜底，保证文字不消失。 */
    private fun drawDirectText(canvas: Canvas, textLeft: Int) {
        updateBaseline()
        canvas.drawText(text, textLeft + offsetX, baselineY, paint)
    }

    /**
     * 两端渐隐遮罩：只在文字真的比可视区宽（也就是要滚）时才生效，
     * 不滚的短通知保持原样，左对齐地整条显示。
     *
     * 用 paint 的 shader 而不是 saveLayer + DST_IN：省掉每帧一层离屏。
     * 逐帧滚动是状态栏内的常驻动画，额外离屏层的开销不可接受。
     * 渐隐宽度的取值规则见 [StatusScrollEdgeFade]（有 JVM 单测）：
     * 左端随「已经滚出去多少」出现，右端随「还剩多少伸出右界」收回去，
     * 所以进场第一帧左端不淡、滚到最后一段右端也不淡。
     */
    private fun edgeFadeShader(): Shader? {
        val left = (paddingLeft + iconSlot()).toFloat()
        val right = width.toFloat()
        val clipWidth = right - left
        if (clipWidth <= 0f) return null
        // 懒测量的长通知：整条宽度还没量完时按「后面还有字」处理，
        // 否则右端渐隐会在滚到已量前缀之外时突然消失，右缘变成硬切。
        val fullWidth = totalWidth() ?: Float.MAX_VALUE
        val maxFade = resources.statusScrollDp(StatusScrollEdgeFade.EDGE_FADE_DP).toFloat()
        // 渐隐宽度不跟着位移连续变化：只要「已经滚出一段 / 右边还有余量」就取最大值。
        // Shader 因此只会在滚动开始与结束时各重建一次，逐帧不再分配。
        val widths =
            StatusScrollEdgeFade.widths(
                needsScroll = HorizontalTickerMotion.shouldScroll(fullWidth, clipWidth),
                fullWidth = fullWidth,
                offsetX = offsetX,
                clipWidth = clipWidth,
                maxFade = maxFade,
            )
            ?: return null
        val color = paint.color
        val signature = StatusScrollEdgeFade.Signature(width, widths.left, widths.right, color)
        // 按容差复用 Shader：严格相等会因渐隐宽度的微小差异频繁重建。
        // 容差在视觉上不可感知，重建只发生在渐隐状态实际变化时。
        if (StatusScrollEdgeFade.canReuseShader(fadeSignature, signature)) {
            val cached = fadeShader
            if (cached != null) return cached
        }
        // 同色透明：渐隐只改透明度，不改文字颜色（时钟颜色变化时会重建）。
        val clear = color and 0x00FFFFFF
        val colors = intArrayOf(
            if (widths.left > 0f) clear else color,
            color,
            color,
            if (widths.right > 0f) clear else color,
        )
        val shader = LinearGradient(
            left,
            0f,
            right,
            0f,
            colors,
            HorizontalTickerMotion.fadeStopOffsets(clipWidth, widths.left, widths.right),
            Shader.TileMode.CLAMP,
        )
        fadeShader = shader
        fadeSignature = signature
        return shader
    }

    private fun dp(value: Float): Int = resources.statusScrollDp(value)
}

/**
 * 状态栏时钟的定位与样式跟随：滚动通知使用时钟本身的字体与颜色，并随时钟的着色联动变化。
 *
 * 本类持有当前时钟实例，只在同一个实例上挂一次 preDraw 监听，并把时钟的颜色、字号、字体
 * 同步到滚动通知的画笔；样式值没有变化时不重设画笔，避免逐帧 measureText。
 * 前景色的取色顺序在这里统一给出，文字与单色图标共用。
 *
 * @param paint 滚动通知的文字画笔（与时钟同色、同字体）。
 * @param isStyleSyncNeeded 每帧绘制前是否需要同步样式：只在滚动通知显示且未被面板暂停时为 true。
 * @param onIconRefresh 单色图标可能需要按当前前景色重新上色时回调。
 * @param onStyleApplied 样式确实变化并已写入画笔后回调：文本宽度与滚动上限需要重算。
 */
internal class StatusScrollClockTracker(
    private val resources: Resources,
    private val paint: TextPaint,
    private val isStyleSyncNeeded: () -> Boolean,
    private val onIconRefresh: () -> Unit,
    private val onStyleApplied: () -> Unit,
) {
    /** 当前采信的时钟。 */
    var current: TextView? = null
        private set

    /** 已挂 preDraw 监听的时钟；同一个实例只挂一次。 */
    private var styledClock: TextView? = null

    /** 时钟着色/字号缓存：状态栏每帧 preDraw 都同步样式，值没变时不该重排文字。 */
    private var styleColor = StatusScrollForeground.UNSET
    private var styleSize = -1f
    private var styleTypeface: Typeface? = null

    /** 时钟颜色/字号只在变化时才同步，避免逐帧 measureText。 */
    private val clockPreDrawListener = ViewTreeObserver.OnPreDrawListener {
        if (isStyleSyncNeeded()) copyClockStyle()
        true
    }

    /** 把 [clockView] 记为当前时钟；挂 preDraw 监听由 [bind] 负责。 */
    fun adopt(clockView: TextView) {
        current = clockView
    }

    /**
     * 绑定时钟视图（同一个实例只挂一次 preDraw）。
     *
     * 每次挂载或重排都 addOnPreDrawListener 会在同一个时钟上叠多个监听器
     * （SystemUI 每重建一次多一个），每个都做一次 measureText。
     */
    fun bind(found: TextView) {
        current = found
        if (styledClock === found) return
        unregisterStyleListener()
        styledClock = found
        runCatching { found.viewTreeObserver.addOnPreDrawListener(clockPreDrawListener) }
    }

    /** 在 [root] 里重新查找时钟并绑定。 */
    fun bindWithin(root: ViewGroup) {
        val found = find(root)
        if (found is TextView) bind(found)
    }

    fun unregisterStyleListener() {
        val clockView = styledClock ?: return
        styledClock = null
        runCatching {
            clockView.viewTreeObserver.removeOnPreDrawListener(clockPreDrawListener)
        }
    }

    /**
     * 取当前真正在状态栏里的时钟。
     *
     * 缓存引用可能指向 SystemUI 重建前的旧视图：把旧时钟藏起来而新时钟照常显示，
     * 会出现「时钟和滚动通知叠在一起」。因此缓存的时钟不可见或要求核实时，按当前树重新定位。
     */
    fun refreshBinding(parent: ViewGroup, verify: Boolean = false): TextView? {
        val cached = current
        val needSearch =
            verify || cached == null || cached.parent == null ||
                cached.visibility == View.VISIBLE
        if (!needSearch) return cached
        var found = find(parent)
        if (found !is TextView) {
            val root = parent.rootView
            if (root is ViewGroup && root !== parent) found = find(root)
        }
        if (found is TextView) {
            bind(found)
            return found
        }
        return cached
    }

    /** 从状态栏时钟复制字体与颜色；找不到时钟时退回到状态栏前景色。 */
    fun copyClockStyle() {
        // 每帧都会走这里：先用开销最低的属性比较过滤绝大多数调用，
        // 避免逐帧去解析主题前景色。时钟样式真正变化时再走完整路径。
        val quickClock = current
        if (quickClock != null) {
            val quickColor = quickClock.currentTextColor
            val rawSize = quickClock.textSize
            val quickSize = if (rawSize > 0f) clampTextSize(rawSize) else styleSize
            if (StatusScrollForeground.hasAlpha(quickColor) &&
                quickColor == styleColor &&
                quickSize == styleSize &&
                quickClock.typeface === styleTypeface
            ) {
                onIconRefresh()
                return
            }
        }
        var color = statusForeground()
        var size = defaultTextSize()
        var face = paint.typeface
        val clockView = current
        if (clockView != null) {
            color = clockView.currentTextColor
            val clockSize = clockView.textSize
            if (clockSize > 0f) {
                size = clampTextSize(clockSize)
            }
            face = clockView.typeface
        }
        if (!StatusScrollForeground.hasAlpha(color)) color = statusForeground()
        // 单色图标跟着状态栏文字色走：图标和文字必须同源同色，否则会出现
        // 「文字变白、图标还是黑的」。这一步放在样式早退之前：颜色没变也可能
        // 刚换上一条通知（图标还没按当前颜色出过图）。
        onIconRefresh()
        // 状态栏每帧都会走这个 preDraw；值没变就不重设 paint、也不 measureText。
        if (color == styleColor && size == styleSize && face === styleTypeface) return
        styleColor = color
        styleSize = size
        styleTypeface = face
        paint.color = color
        paint.textSize = size
        paint.typeface = face
        onStyleApplied()
    }

    /**
     * 状态栏此刻真正在用的前景色（文字与单色图标共用这一条来源）。
     *
     * 不能只看夜间模式：状态栏明暗由当前窗口与壁纸决定，与系统夜间模式不一定同步，
     * 只按夜间模式取色会出现「文字为白色、滚动通知图标仍为黑色」。
     */
    fun foreground(): Int =
        StatusScrollForeground.resolve(
            clockColor = { current?.currentTextColor },
            styleColor = styleColor,
            statusBarIconColor = {
                NotificationIconMonoBridge.access?.lastStatusBarColor ?: StatusScrollForeground.UNSET
            },
            nightMode = { isNightMode() },
        )

    fun isNightMode(): Boolean =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    /** 最后的兜底：时钟和状态栏图标色都拿不到时，按系统夜间模式推测。 */
    private fun statusForeground(): Int = StatusScrollForeground.nightGuess(isNightMode())

    private fun clampTextSize(size: Float): Float =
        StatusScrollGeometry.clampTextSize(
            size = size,
            minSize = resources.statusScrollDp(StatusScrollGeometry.MIN_CLOCK_TEXT_SIZE_DP).toFloat(),
            maxSize = resources.statusScrollDp(StatusScrollGeometry.MAX_CLOCK_TEXT_SIZE_DP).toFloat(),
        )

    /** 时钟取不到时滚动通知使用的默认字号（像素）；容器的初始画笔也用它。 */
    fun defaultTextSize(): Float =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_SP,
            DEFAULT_TEXT_SIZE_SP,
            resources.displayMetrics,
        )

    /**
     * 在 [root] 的视图树里查找状态栏时钟。
     *
     * 依次按 id（android 与宿主包名下的 status_bar_clock、clock、status_bar_elapsed_time）、
     * 类名、资源名查找；都找不到时返回 null。
     */
    fun find(root: ViewGroup): View? {
        var clockId = resources.getIdentifier("status_bar_clock", "id", "android")
        if (clockId == 0) {
            clockId = resources.getIdentifier("clock", "id", KnownPackages.SYSTEM_UI)
        }
        if (clockId == 0) {
            clockId = resources.getIdentifier("status_bar_clock", "id", KnownPackages.SYSTEM_UI)
        }
        if (clockId == 0) {
            clockId = resources.getIdentifier("status_bar_elapsed_time", "id", "android")
        }
        if (clockId != 0) {
            val match = root.findViewById<View>(clockId)
            if (match is TextView) return match
        }
        val byClass = findClockByClass(root)
        return byClass ?: findClockByResourceName(root)
    }

    private fun findClockByClass(view: View): View? {
        if (view is TextView) {
            val name = view.javaClass.name
            if (name.endsWith("Clock") || name.contains(".ClockController")) return view
        }
        if (view !is ViewGroup) return null
        for (i in 0 until view.childCount) {
            val found = findClockByClass(view.getChildAt(i))
            if (found != null) return found
        }
        return null
    }

    private fun findClockByResourceName(view: View?): View? {
        if (view == null) return null
        try {
            if (view.id != View.NO_ID) {
                val name = view.resources.getResourceEntryName(view.id)
                if (name != null && name.lowercase(Locale.ROOT).contains("clock") &&
                    view is TextView
                ) {
                    return view
                }
            }
        } catch (ignored: Throwable) {
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                val found = findClockByResourceName(view.getChildAt(i))
                if (found != null) return found
            }
        }
        return null
    }

    private companion object {
        /** 时钟取不到时滚动通知使用的默认字号（sp）。 */
        const val DEFAULT_TEXT_SIZE_SP = 11f
    }
}
