package io.github.hoerire.free.platform.coloros

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.os.IBinder
import android.os.Messenger
import android.os.SystemClock
import io.github.hoerire.free.window.MorePanelSession
import java.util.concurrent.atomic.AtomicBoolean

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
