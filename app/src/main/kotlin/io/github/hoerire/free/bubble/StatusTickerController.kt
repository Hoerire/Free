package io.github.hoerire.free.bubble

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.service.notification.StatusBarNotification
import android.view.ViewGroup
import io.github.hoerire.free.config.StatusTickerIconMode
import io.github.hoerire.free.logic.TickerAdmission
import io.github.hoerire.free.logic.TickerAdmission.Verdict
import io.github.hoerire.free.logic.TickerHandoff
import io.github.hoerire.free.logic.TickerHandoff.Finished
import io.github.hoerire.free.logic.TickerHandoff.Located
import io.github.hoerire.free.logic.TickerHandoff.Stop
import io.github.hoerire.free.logic.TickerPanelSkipLatch
import io.github.hoerire.free.runtime.ShadePanelState
import io.github.libxposed.api.XposedModule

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
