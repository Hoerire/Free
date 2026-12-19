package io.github.hoerire.free.platform.coloros

import android.content.BroadcastReceiver
import android.content.ComponentCallbacks
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.ServiceConnection
import android.content.res.Configuration
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.IBinder
import android.os.Message
import android.os.Messenger
import android.os.SystemClock
import android.util.Log
import android.view.Display
import io.github.hoerire.free.logic.MorePanelFallbackPolicy
import io.github.hoerire.free.logic.MorePanelRetryPolicy
import io.github.hoerire.free.logic.SidebarClientReplyRules
import io.github.hoerire.free.logic.SidebarClientRetryRules
import io.github.hoerire.free.window.MorePanelSession
import java.util.UUID
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * system_server 侧的侧边栏客户端：模块与侧边栏应用之间的跨进程通道入口。
 *
 * 本类只保留入口与编排，同一时刻只允许一个进行中的更多面板会话。各部分由协作类承担：
 * - [ColorOsSidebarClientSessions]：会话状态机（回复处理、超时、重试与收尾）；
 * - [ColorOsSidebarClientAttempt]：一次尝试的会话内状态；
 * - [ColorOsSidebarClientHandshake]：会话的服务连接与握手；
 * - [ColorOsSidebarClientTransport]：会话消息的收发；
 * - [ColorOsSidebarClientObservers]：会话期间的环境监听；
 * - [ColorOsSidebarClientKeepAlive]：侧边栏 UI 服务的常驻绑定；
 * - [ColorOsSidebarClientWorker]：绑定、包查询和 Binder 发送共用的有界工作队列，
 *   system_server 主线程不执行远端调用。
 *
 * 原生侧确认失败时稳定退回模块内建自绘面板，不发送系统侧边栏的功能视图事务，避免两套面板交替显示。
 */
internal class ColorOsSidebarClient(
    private val context: Context,
    private val handler: Handler,
    private val log: (Int, String, Throwable?) -> Unit,
) {
    private val nativePanel = NativeSidebarPanel(context, handler, log)
    private val worker = ColorOsSidebarClientWorker()
    private val sessions = ColorOsSidebarClientSessions(context, handler, log, worker)
    private val keepAlive = ColorOsSidebarClientKeepAlive(context, handler, log, worker)

    enum class Outcome { Shown, Fallback, Abandoned }

    /** 还在准备/握手阶段、尚未交给系统窗口的会话。 */
    val isPending: Boolean get() = sessions.isPending

    /**
     * 让系统弹出原生侧边栏主面板（「最近文件/文件袋」位于其中）。
     *
     * 由 [NativeSidebarPanel] 绑定 `EDGE_PANEL_UI_SERVICE` 后按交易码弹出。侧边栏进程自己绑定同一个服务
     * 做同样的操作会失败（日志显示 transact 抛异常），因此这条路径只能从 system_server 发起。
     */
    fun openNativePanel(): Boolean =
        nativePanel.open { opened ->
            log(Log.INFO, "PANEL_NATIVE_SIDEBAR_OPEN_$opened", null)
        }

    fun open(
        onClosed: () -> Unit,
        beforeOpen: () -> Boolean,
        onResult: (Outcome) -> Unit,
        onExitStarted: () -> Unit,
        onHideBackdrop: (() -> Unit) -> Unit,
    ): Boolean =
        sessions.open(
            onClosed = onClosed,
            beforeOpen = beforeOpen,
            onResult = onResult,
            onExitStarted = onExitStarted,
            onHideBackdrop = onHideBackdrop,
        )

    /** 面板会话是否还活着（已提交且未结束）。 */
    fun isPanelActive(): Boolean = sessions.isPanelActive()

    /**
     * 当前指纹下，原生更多面板是否成功显示过。
     *
     * 为 true 时后续触发不回退内建自绘面板；侧边栏应用更新或系统 OTA 改变指纹后，
     * 旧确认自动作废，重新进入探测阶段。
     */
    fun isNativeConfirmed(): Boolean = sessions.isNativeConfirmed()

    /** 按模块开关同步侧边栏 UI 服务的常驻绑定；规则见 [ColorOsSidebarClientKeepAlive]。 */
    fun syncKeepAlive(enabled: Boolean) {
        keepAlive.syncKeepAlive(enabled)
    }

    fun cancel() {
        sessions.cancel()
    }
}

private typealias OpenGate = () -> Boolean
private typealias ResultSink = (ColorOsSidebarClient.Outcome) -> Unit
private typealias ExitEvent = () -> Unit
private typealias BackdropSink = (() -> Unit) -> Unit
private typealias CloseEvent = () -> Unit

/**
 * 更多面板的一次尝试：从握手到收尾期间的会话内状态。
 *
 * 一次触发在主通道瞬时失败时会重试，每次尝试各有一个请求 id、一条服务连接和一组环境监听；
 * 用户回调在尝试之间转交。本类只保存状态并上报事件，
 * 会话的推进与收尾由 [ColorOsSidebarClientSessions] 执行。
 */
internal class ColorOsSidebarClientAttempt(
    private val sessions: ColorOsSidebarClientSessions,
    val handshake: MorePanelSession,
    var beforeOpen: OpenGate?,
    var result: ResultSink?,
    var exitStarted: ExitEvent?,
    var hideBackdrop: BackdropSink?,
    var closed: CloseEvent?,
    val retries: Int = 0,
    val overallDeadline: Long = handshake.deadline,
) {
    val alive = AtomicBoolean(true)
    val serviceBound = AtomicBoolean(false)
    @Volatile
    var userScopedContext: Context? = null
    @Volatile
    var targetUid = -1
    var endpoint: Messenger? = null
    var committed = false
    var finishing = false

    /** 本次尝试期间的环境监听；息屏、切换用户、配置变化或默认显示屏被移除、旋转都会使本次尝试失效。 */
    val observers =
        ColorOsSidebarClientObservers(
            context = sessions.context,
            displayManager = sessions.displayManager,
            handler = sessions.handler,
            failures = sessions.failures,
            onInvalidate = { invalidate() },
        )

    val deadlineTask = Runnable { onDeadline() }
    val binderDeath = IBinder.DeathRecipient { onBinderDeath() }

    val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            sessions.handshake.onServiceConnected(this@ColorOsSidebarClientAttempt, name, service)
        }

        override fun onServiceDisconnected(name: ComponentName) = serviceLost()

        override fun onBindingDied(name: ComponentName) = serviceLost()

        override fun onNullBinding(name: ComponentName) {
            if (sessions.isLive(this@ColorOsSidebarClientAttempt)) {
                sessions.advance(this@ColorOsSidebarClientAttempt, handshake.cleaned(handshake.id))
            }
        }
    }

    /** 服务连接断开：已提交的面板无法继续显示，按放弃收尾；未提交时取消并允许回退。 */
    private fun serviceLost() {
        if (!sessions.isLive(this)) return
        if (committed) {
            sessions.closeAttempt(this, ColorOsSidebarClient.Outcome.Abandoned)
        } else {
            sessions.advance(this, handshake.cancel(allowFallback = true))
        }
    }

    private fun onDeadline() {
        if (!sessions.isLive(this)) return
        if (committed) {
            sessions.failures.warnThrottled("SIDEBAR_CLEANUP_TIMEOUT")
            sessions.closeAttempt(this, ColorOsSidebarClient.Outcome.Abandoned)
            return
        }
        sessions.failures.warnThrottled(deadlineCode())
        sessions.advance(this, handshake.timeout())
    }

    /** 截止时刻到达时的日志码，按会话所在阶段区分准备、清理与打开超时。 */
    private fun deadlineCode(): String = when (handshake.phase) {
        MorePanelSession.Phase.Preparing -> "SIDEBAR_PREPARE_TIMEOUT"
        MorePanelSession.Phase.Cancelling -> "SIDEBAR_CLEANUP_TIMEOUT"
        else -> "SIDEBAR_OPEN_TIMEOUT"
    }

    private fun onBinderDeath() {
        sessions.handler.post {
            // 侧边栏进程一结束，Messenger 的 Binder 就断开；窗口由系统负责回收。
            if (!sessions.isLive(this)) return@post
            if (committed) sessions.closeAttempt(this, ColorOsSidebarClient.Outcome.Abandoned)
            else sessions.advance(this, handshake.cleaned(handshake.id))
        }
    }

    /** 本次尝试是否已经结束或超过准备截止时刻。 */
    fun expired(): Boolean = !alive.get() || SystemClock.uptimeMillis() >= handshake.deadline

    fun clearCallbacks() {
        beforeOpen = null
        result = null
        exitStarted = null
        hideBackdrop = null
        closed = null
    }

    /** 环境变化：本次尝试仍在进行中时取消会话。 */
    private fun invalidate() {
        if (sessions.isLive(this)) sessions.cancel()
    }
}

/**
 * 侧边栏客户端的失败日志出口。
 *
 * 同一次故障会在握手、传输、解绑等多处各产生一条失败日志，高频触发时会淹没其它日志码，
 * 因此告警在 [FAILURE_LOG_INTERVAL_MS] 内只保留第一条。
 * 告警与收尾动作都在会话的 Handler 线程上执行，节流时刻不加同步。
 */
internal class ColorOsSidebarClientFailureLog(
    private val log: (Int, String, Throwable?) -> Unit,
) {
    private var lastLoggedFailureAt = -FAILURE_LOG_INTERVAL_MS

    /** 输出一条告警；与上一条告警的间隔不足 [FAILURE_LOG_INTERVAL_MS] 时丢弃。 */
    fun warnThrottled(code: String, exception: Exception? = null) {
        val timestamp = SystemClock.uptimeMillis()
        if (timestamp - lastLoggedFailureAt < FAILURE_LOG_INTERVAL_MS) return
        lastLoggedFailureAt = timestamp
        log(Log.WARN, code, exception)
    }

    /** 执行收尾动作；动作抛出 RuntimeException 时只记录日志码，收尾流程不中断。 */
    fun quietly(code: String, action: () -> Unit) {
        try {
            action()
        } catch (caught: RuntimeException) {
            warnThrottled(code, caught)
        }
    }

    private companion object {
        /** 两条失败告警之间的最小间隔。 */
        const val FAILURE_LOG_INTERVAL_MS = 5_000L
    }
}

/**
 * 更多面板会话期间的环境监听及其注销。
 *
 * 会话从准备到面板关闭期间，息屏、切换用户、配置变化、默认显示屏被移除或旋转都会让面板
 * 落在不再适用的显示环境里，因此这些事件一律使当前尝试失效（由调用方取消会话）。
 * 三项监听按广播、组件回调、显示监听的顺序注册，并逐项记录注册结果：
 * 注册中途抛出异常时，收尾只注销已经注册成功的项。
 */
internal class ColorOsSidebarClientObservers(
    private val context: Context,
    private val displayManager: DisplayManager,
    private val handler: Handler,
    private val failures: ColorOsSidebarClientFailureLog,
    private val onInvalidate: () -> Unit,
) : ComponentCallbacks, DisplayManager.DisplayListener {
    private var watchingBroadcasts = false
    private var watchingComponents = false
    private var watchingDisplay = false

    /** 开始监听时默认显示屏的旋转方向；之后的方向与之不同即视为环境变化。 */
    private val rotationAtWatch = displayManager.getDisplay(Display.DEFAULT_DISPLAY)?.rotation

    private val broadcastReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) = invalidate()
    }

    /** 注册广播（息屏、切换用户）、组件回调与显示监听；显示监听的回调经 Handler 执行。 */
    fun start() {
        context.registerReceiver(
            broadcastReceiver,
            IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(SidebarProtocol.ACTION_USER_SWITCHED)
            },
            Context.RECEIVER_NOT_EXPORTED,
        )
        watchingBroadcasts = true
        context.registerComponentCallbacks(this)
        watchingComponents = true
        displayManager.registerDisplayListener(this, handler)
        watchingDisplay = true
    }

    /** 注销已注册成功的监听；注销失败只记日志，不中断收尾。 */
    fun stop() {
        if (watchingBroadcasts) {
            watchingBroadcasts = false
            failures.quietly("SIDEBAR_RECEIVER_REMOVE_FAILED") { context.unregisterReceiver(broadcastReceiver) }
        }
        if (watchingComponents) {
            watchingComponents = false
            failures.quietly("SIDEBAR_CONFIGURATION_LISTENER_REMOVE_FAILED") { context.unregisterComponentCallbacks(this) }
        }
        if (watchingDisplay) {
            watchingDisplay = false
            failures.quietly("SIDEBAR_DISPLAY_LISTENER_REMOVE_FAILED") { displayManager.unregisterDisplayListener(this) }
        }
    }

    private fun invalidate() {
        onInvalidate()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        invalidate()
    }

    @Suppress("OVERRIDE_DEPRECATION")
    override fun onLowMemory() {
        Unit
    }

    override fun onDisplayAdded(displayId: Int) {
        // 新增显示不影响本次会话。
    }

    override fun onDisplayRemoved(displayId: Int) {
        if (displayId == Display.DEFAULT_DISPLAY) invalidate()
    }

    override fun onDisplayChanged(displayId: Int) {
        if (displayId != Display.DEFAULT_DISPLAY) return
        val currentRotation = displayManager.getDisplay(displayId)?.rotation
        if (currentRotation != rotationAtWatch) invalidate()
    }
}

/**
 * 更多面板会话的状态机：同一时刻只保留一个进行中的会话。
 *
 * 会话只经 [advance] 推进：回复、超时、传输故障和环境变化先折算成 Effect，再由这里分流到发送、
 * 重试、交接或收尾。主通道失败时先在同一次触发内重试瞬时失败，重试耗尽后才按
 * 「原生更多面板是否成功显示过」决定回退内建自绘面板还是放弃本次显示。
 */
internal class ColorOsSidebarClientSessions(
    val context: Context,
    val handler: Handler,
    private val log: (Int, String, Throwable?) -> Unit,
    worker: ColorOsSidebarClientWorker,
) {
    val displayManager = context.getSystemService(DisplayManager::class.java)
    private val retryPolicy = MorePanelRetryPolicy()
    // 已经成功显示过原生更多面板后放宽重试次数与退避，吸收 :ui 进程重建期间的瞬时失败。
    private val confirmedRetryPolicy = MorePanelRetryPolicy(maxAttempts = CONFIRMED_MAX_ATTEMPTS)
    private val nativeConfirmation = ColorOsSidebarClientNativeConfirmation(context)
    val failures = ColorOsSidebarClientFailureLog(log)

    /** 进行中的尝试；同一时刻最多一个。 */
    private var live: ColorOsSidebarClientAttempt? = null
    private val transport =
        ColorOsSidebarClientTransport(handler, worker, failures, ::onReply, ::onTransportFault)
    val handshake =
        ColorOsSidebarClientHandshake(context, handler, log, worker, failures, transport, this)

    /** 还在准备/握手阶段、尚未交给系统窗口的会话是否存在。 */
    val isPending: Boolean get() = live?.committed == false

    fun open(
        onClosed: () -> Unit,
        beforeOpen: () -> Boolean,
        onResult: (ColorOsSidebarClient.Outcome) -> Unit,
        onExitStarted: () -> Unit,
        onHideBackdrop: (() -> Unit) -> Unit,
    ): Boolean {
        if (live != null) return false
        val deadline = SystemClock.uptimeMillis() + SidebarProtocol.PREPARE_TIMEOUT_MS
        val attempt =
            ColorOsSidebarClientAttempt(
                this,
                MorePanelSession(UUID.randomUUID().toString(), deadline),
                beforeOpen, onResult, onExitStarted, onHideBackdrop, onClosed,
                retries = 0,
                overallDeadline = deadline,
            )
        live = attempt
        return try {
            attempt.observers.start()
            armDeadline(attempt)
            transport.dispatchOnWorker(attempt) { handshake.armHandshake(attempt) }
            true
        } catch (caught: RuntimeException) {
            failures.warnThrottled("SIDEBAR_BIND_FAILED", caught)
            advance(attempt, attempt.handshake.cleaned(attempt.handshake.id))
            true
        }
    }

    /** 面板会话是否还活着（已提交且未结束）。 */
    fun isPanelActive(): Boolean = live?.committed == true

    /** 当前指纹下原生更多面板是否成功显示过。 */
    fun isNativeConfirmed(): Boolean = nativeConfirmation.isConfirmed()

    fun cancel() {
        val attempt = live ?: return
        if (!attempt.committed) {
            advance(attempt, attempt.handshake.cancel(allowFallback = false))
            return
        }
        if (attempt.finishing) return
        attempt.finishing = true
        attempt.handshake.deadline = SystemClock.uptimeMillis() + SidebarProtocol.CLEANUP_TIMEOUT_MS
        transport.transmit(attempt, SidebarProtocol.CANCEL)
        armDeadline(attempt)
    }

    /** [attempt] 是否就是进行中的尝试。 */
    fun isLive(attempt: ColorOsSidebarClientAttempt): Boolean = live === attempt

    /** 侧边栏的回复入口：只接受目标 uid 发来的、版本匹配的消息。 */
    private fun onReply(message: Message): Boolean {
        val attempt = live ?: return true
        if (!SidebarProtocol.isTrustedPeer(message.sendingUid, attempt.targetUid, message.arg1)) return true
        return try {
            handleReply(attempt, message)
            true
        } catch (caught: RuntimeException) {
            failures.warnThrottled("SIDEBAR_REPLY_INVALID", caught)
            advance(attempt, attempt.handshake.cancel(allowFallback = true))
            true
        }
    }

    /**
     * 先处理需要直接触发回调/收尾的消息，其余交给 [MorePanelSession] 折算成 Effect。
     *
     * 分流规则在 [SidebarClientReplyRules]：请求 id 与当前尝试不一致的消息既不触发回调也不改变状态。
     */
    private fun handleReply(attempt: ColorOsSidebarClientAttempt, message: Message) {
        val id = message.peekData()?.getString(SidebarProtocol.REQUEST_ID) ?: return
        val kind = replyKind(message.what)
        val ownsRequest = id == attempt.handshake.id
        when (SidebarClientReplyRules.route(kind, ownsRequest, attempt.committed)) {
            SidebarClientReplyRules.Route.Fold -> Unit
            SidebarClientReplyRules.Route.ExitStarted -> {
                attempt.exitStarted?.invoke()
                return
            }
            SidebarClientReplyRules.Route.HideBackdrop -> {
                attempt.hideBackdrop?.invoke {
                    if (live === attempt && !attempt.finishing) {
                        transport.transmit(attempt, SidebarProtocol.BACKDROP_HIDDEN)
                    }
                }
                return
            }
            SidebarClientReplyRules.Route.CloseAbandoned -> {
                closeAttempt(attempt, ColorOsSidebarClient.Outcome.Abandoned)
                return
            }
        }
        val timestamp = SystemClock.uptimeMillis()
        val effect =
            when (kind) {
                SidebarClientReplyRules.Kind.Ready ->
                    attempt.handshake.ready(id, timestamp, timestamp + SidebarProtocol.OPEN_TIMEOUT_MS)
                SidebarClientReplyRules.Kind.Shown -> attempt.handshake.shown(id, timestamp)
                SidebarClientReplyRules.Kind.Committed -> attempt.handshake.committed(id)
                SidebarClientReplyRules.Kind.Cleaned -> attempt.handshake.cleaned(id)
                SidebarClientReplyRules.Kind.Aborted -> attempt.handshake.abort(id)
                else -> MorePanelSession.Effect.None
            }
        advance(attempt, effect)
    }

    /** 交易码到回复种类的对应；交易码是跨进程契约，数值只在 [SidebarProtocol] 定义。 */
    private fun replyKind(what: Int): SidebarClientReplyRules.Kind =
        when (what) {
            SidebarProtocol.READY -> SidebarClientReplyRules.Kind.Ready
            SidebarProtocol.SHOWN -> SidebarClientReplyRules.Kind.Shown
            SidebarProtocol.COMMITTED -> SidebarClientReplyRules.Kind.Committed
            SidebarProtocol.CLEANED -> SidebarClientReplyRules.Kind.Cleaned
            SidebarProtocol.ABORTED -> SidebarClientReplyRules.Kind.Aborted
            SidebarProtocol.EXIT_STARTED -> SidebarClientReplyRules.Kind.ExitStarted
            SidebarProtocol.HIDE_BACKDROP -> SidebarClientReplyRules.Kind.HideBackdrop
            else -> SidebarClientReplyRules.Kind.Other
        }

    /** Effect 是会话唯一的推进入口；所有收尾动作都从这里分流。 */
    fun advance(attempt: ColorOsSidebarClientAttempt, effect: MorePanelSession.Effect) {
        if (live !== attempt) return
        when (effect) {
            MorePanelSession.Effect.None -> Unit
            MorePanelSession.Effect.Open -> {
                if (attempt.beforeOpen?.invoke() == true) {
                    transport.transmit(attempt, SidebarProtocol.OPEN)
                    armDeadline(attempt)
                } else {
                    // beforeOpen 拒绝时不允许再回退原生面板：调用方已经在拆自己的过渡层。
                    advance(attempt, attempt.handshake.cancel(allowFallback = false))
                }
            }
            MorePanelSession.Effect.Confirm -> transport.transmit(attempt, SidebarProtocol.CONFIRM)
            MorePanelSession.Effect.Cancel -> requestCleanup(attempt)
            // 主通道失败：先在同一次触发内重试瞬时失败（侧边栏 UI 进程冷启动/重启时常见），
            // 只有确实不可用才稳定交给模块内建自绘面板。这里不触发 NativeSidebarPanel 的
            // 功能视图事务（0x0c/0x0b/0x0d）：那不是「全部应用」面板，会与自绘面板叠加或交替显示；
            // 系统侧边栏事务只用于 openNativePanel()（最近文件）。
            MorePanelSession.Effect.Fallback -> onFallback(attempt)
            MorePanelSession.Effect.Shown -> handOff(attempt)
            MorePanelSession.Effect.Abandon -> closeAttempt(attempt, ColorOsSidebarClient.Outcome.Abandoned)
        }
    }

    /**
     * 主通道 Fallback 的统一出口：先把冷启动/进程重启造成的瞬时失败在同一次触发内重试，
     * 重试次数或总时限耗尽后才真正回退内建自绘面板。
     *
     * 重试沿用同一次触发的用户回调，且在旧会话彻底收尾（解绑旧连接、清回调）后立刻接管 live，
     * 中间不留可被新触发插入的空档。
     */
    private fun onFallback(attempt: ColorOsSidebarClientAttempt) {
        if (live !== attempt) return
        val now = SystemClock.uptimeMillis()
        val confirmed = isNativeConfirmed()
        val policy = if (confirmed) confirmedRetryPolicy else retryPolicy
        val retry =
            SidebarClientRetryRules.next(
                retries = attempt.retries,
                now = now,
                overallDeadline = attempt.overallDeadline,
                prepareTimeoutMs = SidebarProtocol.PREPARE_TIMEOUT_MS,
                policy = policy,
            )
        if (retry != null) {
            retryInstead(attempt, retry)
            return
        }
        when (MorePanelFallbackPolicy.onRetriesExhausted(confirmed)) {
            MorePanelFallbackPolicy.ExhaustedAction.Abandon -> {
                // 原生已确认可用：重试耗尽也只放弃本次显示，不回退自绘面板，避免来回切换。
                log(Log.WARN, "SIDEBAR_NATIVE_CONFIRMED_NO_FALLBACK", null)
                closeAttempt(attempt, ColorOsSidebarClient.Outcome.Abandoned)
            }
            MorePanelFallbackPolicy.ExhaustedAction.BuiltInFallback ->
                closeAttempt(attempt, ColorOsSidebarClient.Outcome.Fallback)
        }
    }

    /** 结束当前尝试并以新的尝试接管：用户回调原样转交，新的尝试按 [retry] 的等待时长发起握手。 */
    private fun retryInstead(attempt: ColorOsSidebarClientAttempt, retry: SidebarClientRetryRules.Retry) {
        val beforeOpen = attempt.beforeOpen
        val result = attempt.result
        val exitStarted = attempt.exitStarted
        val hideBackdrop = attempt.hideBackdrop
        val closed = attempt.closed
        // 旧 attempt 收尾时不得再触发用户回调；回调转交给下一次尝试。
        attempt.beforeOpen = null
        attempt.result = null
        attempt.exitStarted = null
        attempt.hideBackdrop = null
        attempt.closed = null
        closeAttempt(attempt, ColorOsSidebarClient.Outcome.Fallback)
        val next =
            ColorOsSidebarClientAttempt(
                this,
                MorePanelSession(UUID.randomUUID().toString(), retry.deadline),
                beforeOpen, result, exitStarted, hideBackdrop, closed,
                retries = retry.attempt,
                overallDeadline = attempt.overallDeadline,
            )
        live = next
        log(Log.DEBUG, SidebarClientRetryRules.retryCode(retry), null)
        try {
            next.observers.start()
            armDeadline(next)
            if (retry.delayMs <= 0L) {
                transport.dispatchOnWorker(next) { handshake.armHandshake(next) }
            } else {
                handler.postDelayed(
                    { if (live === next) transport.dispatchOnWorker(next) { handshake.armHandshake(next) } },
                    retry.delayMs,
                )
            }
        } catch (caught: RuntimeException) {
            failures.warnThrottled("SIDEBAR_BIND_FAILED", caught)
            advance(next, next.handshake.cleaned(next.handshake.id))
        }
    }

    /** 已确认显示：保留绑定与监听，等面板关闭再统一收尾。 */
    private fun handOff(attempt: ColorOsSidebarClientAttempt) {
        // 窗口存活即保持服务绑定，否则原生常驻端执行 stopService 后 UIService 会停止。
        attempt.committed = true
        // 原生更多面板确认显示：持久记录当前指纹，之后的触发不回退内建自绘面板。
        nativeConfirmation.confirm()
        log(Log.INFO, "SIDEBAR_NATIVE_CONFIRMED", null)
        handler.removeCallbacks(attempt.deadlineTask)
        val result = attempt.result
        attempt.beforeOpen = null
        attempt.result = null
        failures.quietly("SIDEBAR_RESULT_HANDLING_FAILED") { result?.invoke(ColorOsSidebarClient.Outcome.Shown) }
    }

    private fun requestCleanup(attempt: ColorOsSidebarClientAttempt) {
        transport.transmit(attempt, SidebarProtocol.CANCEL)
        attempt.handshake.deadline = SystemClock.uptimeMillis() + SidebarProtocol.CLEANUP_TIMEOUT_MS
        armDeadline(attempt)
    }

    private fun armDeadline(attempt: ColorOsSidebarClientAttempt) {
        handler.removeCallbacks(attempt.deadlineTask)
        handler.postAtTime(attempt.deadlineTask, attempt.handshake.deadline)
    }

    /** 传输故障：已提交的面板按放弃收尾；未提交时取消，仍允许回退内建自绘面板。 */
    private fun onTransportFault(attempt: ColorOsSidebarClientAttempt, exception: Exception) {
        handler.post {
            if (live !== attempt) return@post
            failures.warnThrottled("SIDEBAR_TRANSPORT_FAILED", exception)
            if (attempt.committed) {
                closeAttempt(attempt, ColorOsSidebarClient.Outcome.Abandoned)
            } else {
                advance(attempt, attempt.handshake.cancel(allowFallback = true))
            }
        }
    }

    /** 结束一次尝试：注销监听与死亡回调、解绑服务，最后通知调用方结果。 */
    fun closeAttempt(attempt: ColorOsSidebarClientAttempt, outcome: ColorOsSidebarClient.Outcome) {
        if (live !== attempt) return
        live = null
        attempt.alive.set(false)
        val result = attempt.result
        val closed = if (attempt.committed) attempt.closed else null
        attempt.clearCallbacks()
        handler.removeCallbacks(attempt.deadlineTask)
        attempt.observers.stop()
        failures.quietly("SIDEBAR_DEATH_LISTENER_REMOVE_FAILED") {
            attempt.endpoint?.binder?.unlinkToDeath(attempt.binderDeath, 0)
        }
        attempt.endpoint = null
        handshake.releaseService(attempt)
        failures.quietly("SIDEBAR_RESULT_HANDLING_FAILED") { result?.invoke(outcome) }
        failures.quietly("SIDEBAR_CLOSE_HANDLING_FAILED") { closed?.invoke() }
    }

    private companion object {
        /** 原生更多面板已确认可用时的最大尝试次数。 */
        const val CONFIRMED_MAX_ATTEMPTS = 5
    }
}

/**
 * 侧边栏客户端共用的串行工作队列。
 *
 * 会话的绑定、解绑、Binder 发送与常驻绑定排在同一条队列上：system_server 主线程不执行远端调用，
 * 同一时刻只有一次跨进程操作在进行，两类绑定不会互相插队。
 *
 * 队列有界，排满时 [execute] 抛出 RejectedExecutionException：并发提交直接判失败，不做无界堆积。
 * 各调用方按场景决定降级方式：会话按传输故障收尾，常驻绑定等待下一次重试。
 */
internal class ColorOsSidebarClientWorker {
    private val executor =
        ThreadPoolExecutor(
            1, 1, 10L, TimeUnit.SECONDS, ArrayBlockingQueue(4),
            { task -> Thread(task, "Free-Sidebar") },
            ThreadPoolExecutor.AbortPolicy(),
        ).apply { allowCoreThreadTimeOut(true) }

    /** 排入一条任务；队列已满时抛出 RejectedExecutionException。 */
    fun execute(task: () -> Unit) {
        executor.execute(task)
    }
}
