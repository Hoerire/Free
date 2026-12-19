package io.github.hoerire.free.platform.coloros

import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Message
import android.os.SystemClock
import android.util.Log
import io.github.hoerire.free.logic.MorePanelFallbackPolicy
import io.github.hoerire.free.logic.MorePanelRetryPolicy
import io.github.hoerire.free.logic.SidebarClientReplyRules
import io.github.hoerire.free.logic.SidebarClientRetryRules
import io.github.hoerire.free.window.MorePanelSession
import java.util.UUID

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
