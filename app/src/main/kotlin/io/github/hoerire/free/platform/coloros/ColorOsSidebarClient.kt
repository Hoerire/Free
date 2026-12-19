package io.github.hoerire.free.platform.coloros

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.content.BroadcastReceiver
import android.content.ComponentCallbacks
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.ServiceConnection
import android.content.res.Configuration
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Message
import android.os.Messenger
import android.os.RemoteException
import android.os.SystemClock
import android.os.UserHandle
import android.os.UserManager
import android.provider.Settings
import android.util.Log
import android.view.Display
import io.github.hoerire.free.logic.MorePanelFallbackPolicy
import io.github.hoerire.free.logic.MorePanelNativeAvailability
import io.github.hoerire.free.logic.MorePanelRetryPolicy
import io.github.hoerire.free.window.MorePanelSession
import java.lang.reflect.InvocationTargetException
import java.util.UUID
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import io.github.hoerire.free.config.ColorOsSystemSettings

private typealias OpenGate = () -> Boolean
private typealias ResultSink = (ColorOsSidebarClient.Outcome) -> Unit
private typealias ExitEvent = () -> Unit
private typealias BackdropSink = (() -> Unit) -> Unit
private typealias CloseEvent = () -> Unit

/**
 * system_server 侧的原生侧边栏握手客户端。
 *
 * 一次只允许存在一个进行中的会话；绑定、包查询和 Binder 发送全部串行化到同一条有界
 * 工作队列，避免 system_server 主线程被远端调用拖住。原生侧确认失败时稳定退回模块
 * 内建自绘面板：不再发送系统侧边栏的功能视图事务，避免两套面板交替显示。
 */
@SuppressLint("PrivateApi")
internal class ColorOsSidebarClient(
    private val context: Context,
    private val handler: Handler,
    private val log: (Int, String, Throwable?) -> Unit,
) {
    private val nativePanel = NativeSidebarPanel(context, handler, log)

    enum class Outcome { Shown, Fallback, Abandoned }

    /** 单线程 + 4 格队列：并发提交直接判失败，不做无界堆积。 */
    private val serialExecutor =
        ThreadPoolExecutor(
            1, 1, 10L, TimeUnit.SECONDS, ArrayBlockingQueue(4),
            { task -> Thread(task, "Free-Sidebar") },
            ThreadPoolExecutor.AbortPolicy(),
        ).apply { allowCoreThreadTimeOut(true) }

    private val displayManager = context.getSystemService(DisplayManager::class.java)
    private val retryPolicy = MorePanelRetryPolicy()
    // 已经成功显示过原生面板后给更多重试次数/退避，让 :ui 进程重建期间的瞬时失败被吸收掉。
    private val confirmedRetryPolicy = MorePanelRetryPolicy(maxAttempts = CONFIRMED_MAX_ATTEMPTS)
    private val nativeAvailability = MorePanelNativeAvailability(
        load = { readNativeStamp() },
        save = { writeNativeStamp(it) },
    )
    private var live: Attempt? = null
    private val responder = Messenger(Handler(handler.looper, ::onReply))
    private var lastLoggedFailureAt = -FAILURE_LOG_INTERVAL_MS
    /** 常驻绑定：只负责让 :ui 进程一直活着，不参与 [live] 会话状态机。 */
    @Volatile
    private var keepAlive: KeepAlive? = null
    private var keepAlivePending = false
    @Volatile
    private var keepAliveEnabled = false

    /** 还在准备/握手阶段、尚未交给系统窗口的会话。 */
    val isPending: Boolean get() = live?.committed == false

    /**
     * 让系统自己弹出原生侧边栏主面板（「最近文件/文件袋」就在那里）。
     *
     * 走的是已验证的 [NativeSidebarPanel]：绑 `EDGE_PANEL_UI_SERVICE` 后按交易码弹出。
     * 侧边栏进程自己绑同一个服务做同样的事会失败（日志显示 transact 抛异常），所以这条只能从
     * system_server 发起。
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
    ): Boolean {
        if (live != null) return false
        val deadline = SystemClock.uptimeMillis() + SidebarProtocol.PREPARE_TIMEOUT_MS
        val attempt = Attempt(
            MorePanelSession(UUID.randomUUID().toString(), deadline),
            beforeOpen, onResult, onExitStarted, onHideBackdrop, onClosed,
            retries = 0,
            overallDeadline = deadline,
        )
        live = attempt
        return try {
            attempt.observe()
            armDeadline(attempt)
            dispatchOnWorker(attempt) { armHandshake(attempt) }
            true
        } catch (caught: RuntimeException) {
            warnThrottled("SIDEBAR_BIND_FAILED", caught)
            advance(attempt, attempt.handshake.cleaned(attempt.handshake.id))
            true
        }
    }

    /** 面板会话是否还活着（已提交且未结束）。 */
    fun isPanelActive(): Boolean = live?.committed == true

    /**
     * 当前设备/系统侧栏指纹下，原生「更多」面板是否曾成功显示过。
     *
     * 一旦为 true，后续触发不再回退内建自绘面板；侧栏更新或系统 OTA 改变指纹后
     * 会自动作废旧确认，重新进入探测阶段。
     */
    fun isNativeConfirmed(): Boolean = nativeAvailability.isConfirmed(sidebarStamp())

    /**
     * 常驻绑定侧边栏 UI 服务，让 :ui 进程一直活着。
     *
     * 冷启动一次「更多」面板要 2.2–2.4s（进程启动 + 模块安装 + dex 解析），热进程只要 0.85s；
     * 系统会在面板关掉后很快杀掉 :ui 进程，于是每次打开都要重付一遍冷启动。这里用一条
     * BIND_AUTO_CREATE 常驻连接把进程按住，断开后自动重绑；只绑定、不发任何面板交易，
     * 也不占用 [live] 会话位。模块停用、用户不在前台或侧边栏总开关关着时解绑。
     */
    fun syncKeepAlive(enabled: Boolean) {
        keepAliveEnabled = enabled
        if (!enabled) {
            releaseKeepAlive()
            return
        }
        if (keepAlive != null || keepAlivePending) return
        keepAlivePending = true
        try {
            serialExecutor.execute { armKeepAlive() }
        } catch (caught: RejectedExecutionException) {
            keepAlivePending = false
        }
    }

    private fun armKeepAlive() {
        keepAlivePending = false
        if (keepAlive != null) return
        val scoped =
            try {
                createUserScopedContext()
            } catch (caught: RuntimeException) {
                scheduleKeepAliveRetry()
                return
            }
        if (scoped.getSystemService(UserManager::class.java)?.isUserForeground != true) {
            scheduleKeepAliveRetry()
            return
        }
        val uid = ColorOsSidebarTarget.supportedUid(scoped)
        if (uid == null) {
            scheduleKeepAliveRetry()
            return
        }
        val toggle =
            runCatching {
                Settings.Secure.getInt(scoped.contentResolver, EDGE_PANEL_TOGGLE, -1)
            }.getOrDefault(-1)
        if (toggle != 1) {
            scheduleKeepAliveRetry()
            return
        }
        val binding = KeepAlive(scoped)
        keepAlive = binding
        log(Log.DEBUG, "SIDEBAR_KEEPALIVE_START_UID" + uid, null)
        val intent =
            Intent(ColorOsSidebarTarget.BIND_ACTION)
                .setComponent(SERVICE_COMPONENT)
                .setIdentifier(KEEPALIVE_ID_PREFIX + UUID.randomUUID())
        val accepted =
            try {
                scoped.bindService(
                    intent,
                    // BIND_IMPORTANT 把 :ui 的进程优先级抬到「可感知」一档，
                    // 否则面板一关系统就把它当后台进程杀掉，常驻绑定形同虚设。
                    Context.BIND_AUTO_CREATE or Context.BIND_IMPORTANT,
                    { task -> handler.post(task) },
                    binding.connection,
                )
            } catch (caught: RuntimeException) {
                false
            }
        binding.bound.set(accepted)
        if (!accepted) {
            log(Log.DEBUG, "SIDEBAR_KEEPALIVE_BIND_REJECTED", null)
            releaseKeepAlive(binding)
        }
    }

    /** 起不来（用户不在前台、总开关关着、身份没解析出来）时晚点再试，不无限空转。 */
    private fun scheduleKeepAliveRetry() {
        if (!keepAliveEnabled || keepAlive != null) return
        handler.removeCallbacks(keepAliveRetry)
        handler.postDelayed(keepAliveRetry, KEEPALIVE_RETRY_MS)
    }

    private val keepAliveRetry =
        Runnable {
            if (!keepAliveEnabled || keepAlive != null || keepAlivePending) return@Runnable
            keepAlivePending = true
            runCatching { serialExecutor.execute { armKeepAlive() } }
        }

    /** :ui 被系统杀掉后自动重绑，下一次打开仍然是热进程。 */
    private fun scheduleKeepAliveRebind(binding: KeepAlive) {
        if (keepAlive !== binding) return
        keepAlive = null
        if (!binding.bound.compareAndSet(true, false)) return
        handler.postDelayed(
            {
                if (keepAlive != null || keepAlivePending) return@postDelayed
                keepAlivePending = true
                runCatching { serialExecutor.execute { armKeepAlive() } }
            },
            KEEPALIVE_REBIND_MS,
        )
    }

    private fun releaseKeepAlive(binding: KeepAlive? = keepAlive) {
        if (binding == null || keepAlive !== binding) return
        keepAlive = null
        if (!binding.bound.compareAndSet(true, false)) return
        val scoped = binding.scopedContext
        try {
            serialExecutor.execute { runCatching { scoped.unbindService(binding.connection) } }
        } catch (caught: RejectedExecutionException) {
            runCatching { scoped.unbindService(binding.connection) }
        }
        log(Log.DEBUG, "SIDEBAR_KEEPALIVE_RELEASED", null)
    }

    fun cancel() {
        val attempt = live ?: return
        if (!attempt.committed) {
            advance(attempt, attempt.handshake.cancel(allowFallback = false))
            return
        }
        if (attempt.finishing) return
        attempt.finishing = true
        attempt.handshake.deadline = SystemClock.uptimeMillis() + SidebarProtocol.CLEANUP_TIMEOUT_MS
        transmit(attempt, SidebarProtocol.CANCEL)
        armDeadline(attempt)
    }

    /**
     * 先取当前用户的 Context，再校验侧边栏身份与开关，最后才发起绑定。
     *
     * 反射链顺序是固定的：先 getCurrentUser，再 UserHandle.of，最后 createContextAsUser；
     * 换成别的入口在部分 ColorOS 版本上会拿到 system 用户而不是前台用户。
     */
    private fun armHandshake(attempt: Attempt) {
        val scoped = createUserScopedContext()
        attempt.userScopedContext = scoped
        val uid = ColorOsSidebarTarget.supportedUid(scoped)
        if (scoped.getSystemService(UserManager::class.java)?.isUserForeground != true) {
            handler.post { advance(attempt, attempt.handshake.abort(attempt.handshake.id)) }
            return
        }
        val toggle = Settings.Secure.getInt(scoped.contentResolver, EDGE_PANEL_TOGGLE, -1)
        if (uid == null || toggle != 1) {
            // 这两条必须留痕：静默回退到内建面板时，无法区分包不可用与侧边栏被关。
            log(Log.WARN, "SIDEBAR_PREP_SKIP_TOGGLE" + toggle + "_UID" + (uid ?: -1), null)
            handler.post { advance(attempt, attempt.handshake.cleaned(attempt.handshake.id)) }
            return
        }
        attempt.targetUid = uid
        if (attempt.expired()) return
        // 让常驻端按 NONE 任务绑定 UI 并注册数据回调；单独创建 UIService 不会完成这次握手。
        val provider = scoped.contentResolver.acquireUnstableContentProviderClient(ColorOsSidebarTarget.PROVIDER_AUTHORITY)
            ?: throw IllegalStateException("SIDEBAR_PREPARE_PROVIDER_UNAVAILABLE")
        provider.use { it.call(ColorOsSidebarTarget.PREPARE_METHOD, null, null) }
        if (attempt.expired()) return
        val intent = Intent(ColorOsSidebarTarget.BIND_ACTION)
            .setComponent(SERVICE_COMPONENT)
            .setIdentifier(attempt.handshake.id)
        val accepted = scoped.bindService(intent, Context.BIND_AUTO_CREATE, { task -> handler.post(task) }, attempt.serviceConnection)
        attempt.serviceBound.set(accepted)
        handler.post {
            if (!attempt.alive.get()) {
                releaseService(attempt)
            } else if (!accepted) {
                // bindService 立刻返回 false：组件不可见、权限不足或已被占用，都走这里。
                log(Log.WARN, "SIDEBAR_BIND_REJECTED", null)
                advance(attempt, attempt.handshake.cleaned(attempt.handshake.id))
            }
        }
    }

    private fun createUserScopedContext(): Context {
        val currentUserId = ActivityManager::class.java.getMethod("getCurrentUser").invoke(null) as Int
        val handle = UserHandle::class.java.getMethod("of", Int::class.javaPrimitiveType).invoke(null, currentUserId) as UserHandle
        return Context::class.java
            .getMethod("createContextAsUser", UserHandle::class.java, Int::class.javaPrimitiveType)
            .invoke(context, handle, 0) as Context
    }

    private fun onReply(message: Message): Boolean {
        val attempt = live ?: return true
        if (!SidebarProtocol.isTrustedPeer(message.sendingUid, attempt.targetUid, message.arg1)) return true
        return try {
            handleReply(attempt, message)
            true
        } catch (caught: RuntimeException) {
            warnThrottled("SIDEBAR_REPLY_INVALID", caught)
            advance(attempt, attempt.handshake.cancel(allowFallback = true))
            true
        }
    }

    /**
     * 先处理需要直接触发回调/收尾的消息，其余交给 [MorePanelSession] 折算成 Effect。
     *
     * 所有路径都要求 request id 与当前会话一致；不一致的消息既不回执也不改变状态。
     */
    private fun handleReply(attempt: Attempt, message: Message) {
        val id = message.peekData()?.getString(SidebarProtocol.REQUEST_ID) ?: return
        if (id == attempt.handshake.id) {
            when (message.what) {
                SidebarProtocol.EXIT_STARTED -> {
                    attempt.exitStarted?.invoke()
                    return
                }
                SidebarProtocol.HIDE_BACKDROP -> {
                    if (attempt.committed) {
                        attempt.hideBackdrop?.invoke {
                            if (live === attempt && !attempt.finishing) transmit(attempt, SidebarProtocol.BACKDROP_HIDDEN)
                        }
                        return
                    }
                }
                SidebarProtocol.CLEANED, SidebarProtocol.ABORTED -> {
                    if (attempt.committed) {
                        closeAttempt(attempt, Outcome.Abandoned)
                        return
                    }
                }
            }
        }
        val timestamp = SystemClock.uptimeMillis()
        val effect = when (message.what) {
            SidebarProtocol.READY -> attempt.handshake.ready(id, timestamp, timestamp + SidebarProtocol.OPEN_TIMEOUT_MS)
            SidebarProtocol.SHOWN -> attempt.handshake.shown(id, timestamp)
            SidebarProtocol.COMMITTED -> attempt.handshake.committed(id)
            SidebarProtocol.CLEANED -> attempt.handshake.cleaned(id)
            SidebarProtocol.ABORTED -> attempt.handshake.abort(id)
            else -> MorePanelSession.Effect.None
        }
        advance(attempt, effect)
    }

    /** Effect 是会话唯一的推进入口；所有收尾动作都从这里分流。 */
    private fun advance(attempt: Attempt, effect: MorePanelSession.Effect) {
        if (live !== attempt) return
        when (effect) {
            MorePanelSession.Effect.None -> Unit
            MorePanelSession.Effect.Open -> {
                if (attempt.beforeOpen?.invoke() == true) {
                    transmit(attempt, SidebarProtocol.OPEN)
                    armDeadline(attempt)
                } else {
                    // beforeOpen 拒绝时不允许再回退原生面板：调用方已经在拆自己的过渡层。
                    advance(attempt, attempt.handshake.cancel(allowFallback = false))
                }
            }
            MorePanelSession.Effect.Confirm -> transmit(attempt, SidebarProtocol.CONFIRM)
            MorePanelSession.Effect.Cancel -> requestCleanup(attempt)
            // 主通道失败：先在同一次触发内重试瞬时失败（侧栏 UI 进程冷启动/重启时常见），
            // 只有确实不可用才稳定交给模块内建自绘面板。不要在这里触发 NativeSidebarPanel 的
            // 功能视图事务（0x0c/0x0b/0x0d）——那不是「全部应用」面板，且会与自绘面板
            // 叠加/交替显示；系统侧边栏事务只保留给 openNativePanel()（最近文件）使用。
            MorePanelSession.Effect.Fallback -> onFallback(attempt)
            MorePanelSession.Effect.Shown -> handOff(attempt)
            MorePanelSession.Effect.Abandon -> closeAttempt(attempt, Outcome.Abandoned)
        }
    }

    /**
     * 主通道 Fallback 的统一出口：先把冷启动/进程重启造成的瞬时失败在同一次触发内重试，
     * 重试次数或总时限耗尽后才真正回退内建自绘面板。
     *
     * 重试沿用同一个用户回调，且在旧会话彻底收尾（解绑旧连接、清回调）后立刻接管 live，
     * 中间不留可被新触发插入的空档。
     */
    private fun onFallback(attempt: Attempt) {
        if (live !== attempt) return
        val now = SystemClock.uptimeMillis()
        val confirmed = isNativeConfirmed()
        val policy = if (confirmed) confirmedRetryPolicy else retryPolicy
        if (policy.canRetry(attempt.retries, now, attempt.overallDeadline)) {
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
            closeAttempt(attempt, Outcome.Fallback)
            val nextRetry = attempt.retries + 1
            val deadline = minOf(now + SidebarProtocol.PREPARE_TIMEOUT_MS, attempt.overallDeadline)
            val next = Attempt(
                MorePanelSession(UUID.randomUUID().toString(), deadline),
                beforeOpen, result, exitStarted, hideBackdrop, closed,
                retries = nextRetry,
                overallDeadline = attempt.overallDeadline,
            )
            live = next
            val delay = policy.retryDelayMs(nextRetry)
            log(Log.DEBUG, "SIDEBAR_FALLBACK_RETRY_" + nextRetry + "_" + delay + "ms", null)
            try {
                next.observe()
                armDeadline(next)
                if (delay <= 0L) {
                    dispatchOnWorker(next) { armHandshake(next) }
                } else {
                    handler.postDelayed(
                        { if (live === next) dispatchOnWorker(next) { armHandshake(next) } },
                        delay,
                    )
                }
            } catch (caught: RuntimeException) {
                warnThrottled("SIDEBAR_BIND_FAILED", caught)
                advance(next, next.handshake.cleaned(next.handshake.id))
            }
            return
        }
        when (MorePanelFallbackPolicy.onRetriesExhausted(confirmed)) {
            MorePanelFallbackPolicy.ExhaustedAction.Abandon -> {
                // 原生已确认可用：重试耗尽也只放弃本次显示，绝不回退自绘面板（避免来回切换）。
                log(Log.WARN, "SIDEBAR_NATIVE_CONFIRMED_NO_FALLBACK", null)
                closeAttempt(attempt, Outcome.Abandoned)
            }
            MorePanelFallbackPolicy.ExhaustedAction.BuiltInFallback ->
                closeAttempt(attempt, Outcome.Fallback)
        }
    }

    /** 已确认显示：保留绑定与监听，等面板关闭再统一收尾。 */
    private fun handOff(attempt: Attempt) {
        // 窗口存活即保持服务绑定，否则原生常驻端执行 stopService 后 UIService 会停止。
        attempt.committed = true
        // 原生面板确认显示：持久记录当前设备/侧栏指纹，后续不再回退自绘面板。
        nativeAvailability.confirm(sidebarStamp())
        log(Log.INFO, "SIDEBAR_NATIVE_CONFIRMED", null)
        handler.removeCallbacks(attempt.deadlineTask)
        val result = attempt.result
        attempt.beforeOpen = null
        attempt.result = null
        quietly("SIDEBAR_RESULT_HANDLING_FAILED") { result?.invoke(Outcome.Shown) }
    }

    private fun requestCleanup(attempt: Attempt) {
        transmit(attempt, SidebarProtocol.CANCEL)
        attempt.handshake.deadline = SystemClock.uptimeMillis() + SidebarProtocol.CLEANUP_TIMEOUT_MS
        armDeadline(attempt)
    }

    private fun transmit(attempt: Attempt, what: Int) {
        val endpoint = attempt.endpoint ?: return
        val deadline = attempt.handshake.deadline
        dispatchOnWorker(attempt) {
            if (attempt.alive.get()) {
                endpoint.send(SidebarProtocol.message(what, attempt.handshake.id, deadline, attempt.targetUid, responder))
            }
        }
    }

    private fun armDeadline(attempt: Attempt) {
        handler.removeCallbacks(attempt.deadlineTask)
        handler.postAtTime(attempt.deadlineTask, attempt.handshake.deadline)
    }

    /**
     * 工作队列的统一入口：任务提交失败和任务内异常都折算成同一种传输故障，
     * 这样调用方永远不必自己判断"这次是排队失败还是远端失败"。
     */
    private fun dispatchOnWorker(attempt: Attempt, block: () -> Unit) {
        try {
            serialExecutor.execute {
                if (!attempt.alive.get()) return@execute
                guardTransport(attempt, block)
            }
        } catch (caught: RejectedExecutionException) {
            onTransportFault(attempt, caught)
        }
    }

    private fun guardTransport(attempt: Attempt, block: () -> Unit) {
        try {
            block()
        } catch (caught: ReflectiveOperationException) {
            // 反射目标抛出 Error 说明 system_server 自身异常，必须原样上抛，不得捕获后丢弃。
            val cause = (caught as? InvocationTargetException)?.cause
            if (cause is Error) throw cause
            onTransportFault(attempt, caught)
        } catch (caught: RemoteException) {
            onTransportFault(attempt, caught)
        } catch (caught: RuntimeException) {
            onTransportFault(attempt, caught)
        }
    }

    private fun onTransportFault(attempt: Attempt, exception: Exception) {
        handler.post {
            if (live !== attempt) return@post
            warnThrottled("SIDEBAR_TRANSPORT_FAILED", exception)
            if (attempt.committed) {
                closeAttempt(attempt, Outcome.Abandoned)
            } else {
                advance(attempt, attempt.handshake.cancel(allowFallback = true))
            }
        }
    }

    private fun closeAttempt(attempt: Attempt, outcome: Outcome) {
        if (live !== attempt) return
        live = null
        attempt.alive.set(false)
        val result = attempt.result
        val closed = if (attempt.committed) attempt.closed else null
        attempt.clearCallbacks()
        handler.removeCallbacks(attempt.deadlineTask)
        attempt.stopObserving()
        quietly("SIDEBAR_DEATH_LISTENER_REMOVE_FAILED") {
            attempt.endpoint?.binder?.unlinkToDeath(attempt.binderDeath, 0)
        }
        attempt.endpoint = null
        releaseService(attempt)
        quietly("SIDEBAR_RESULT_HANDLING_FAILED") { result?.invoke(outcome) }
        quietly("SIDEBAR_CLOSE_HANDLING_FAILED") { closed?.invoke() }
    }

    private fun releaseService(attempt: Attempt) {
        val scoped = attempt.userScopedContext ?: return
        if (!attempt.serviceBound.compareAndSet(true, false)) return
        try {
            serialExecutor.execute {
                try {
                    scoped.unbindService(attempt.serviceConnection)
                } catch (caught: RuntimeException) {
                    handler.post { warnThrottled("SIDEBAR_UNBIND_FAILED", caught) }
                }
            }
        } catch (caught: RejectedExecutionException) {
            // 队列满时仍需释放已建立的连接；unbind 不等待远端返回，可以直接在当前线程做。
            quietly("SIDEBAR_UNBIND_FAILED") { scoped.unbindService(attempt.serviceConnection) }
            warnThrottled("SIDEBAR_UNBIND_QUEUE_FULL", caught)
        }
    }

    private fun quietly(code: String, action: () -> Unit) {
        try {
            action()
        } catch (caught: RuntimeException) {
            warnThrottled(code, caught)
        }
    }

    /** 失败日志本身也可能被高频触发，5 秒内只保留第一条。 */
    private fun warnThrottled(code: String, exception: Exception? = null) {
        val timestamp = SystemClock.uptimeMillis()
        if (timestamp - lastLoggedFailureAt < FAILURE_LOG_INTERVAL_MS) return
        lastLoggedFailureAt = timestamp
        log(Log.WARN, code, exception)
    }

    /** 一次常驻绑定：只把 :ui 进程按住，不做任何面板交易。 */
    private inner class KeepAlive(val scopedContext: Context) {
        val bound = AtomicBoolean(false)
        val connection =
            object : ServiceConnection {
                override fun onServiceConnected(name: ComponentName, service: IBinder) {
                    log(Log.DEBUG, "SIDEBAR_KEEPALIVE_BOUND", null)
                }

                override fun onServiceDisconnected(name: ComponentName) {
                    scheduleKeepAliveRebind(this@KeepAlive)
                }

                override fun onBindingDied(name: ComponentName) {
                    scheduleKeepAliveRebind(this@KeepAlive)
                }

                override fun onNullBinding(name: ComponentName) = Unit
            }
    }

    private inner class Attempt(
        val handshake: MorePanelSession,
        var beforeOpen: OpenGate?,
        var result: ResultSink?,
        var exitStarted: ExitEvent?,
        var hideBackdrop: BackdropSink?,
        var closed: CloseEvent?,
        val retries: Int = 0,
        val overallDeadline: Long = handshake.deadline,
    ) : ComponentCallbacks, DisplayManager.DisplayListener {
        val alive = AtomicBoolean(true)
        val serviceBound = AtomicBoolean(false)
        @Volatile var userScopedContext: Context? = null
        @Volatile var targetUid = -1
        var endpoint: Messenger? = null
        var committed = false
        var finishing = false
        private var watchingBroadcasts = false
        private var watchingComponents = false
        private var watchingDisplay = false
        private val rotationAtWatch = displayManager.getDisplay(Display.DEFAULT_DISPLAY)?.rotation

        val deadlineTask = Runnable { onDeadline() }
        val binderDeath = IBinder.DeathRecipient { onBinderDeath() }

        private val broadcastReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) = invalidate()
        }

        val serviceConnection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, service: IBinder) {
                if (live !== this@Attempt) return
                if (name != SERVICE_COMPONENT) {
                    log(Log.WARN, "SIDEBAR_COMPONENT_MISMATCH_" + name.flattenToShortString(), null)
                    advance(this@Attempt, handshake.cleaned(handshake.id))
                    return
                }
                dispatchOnWorker(this@Attempt) { attachService(service) }
            }

            override fun onServiceDisconnected(name: ComponentName) = serviceLost()

            override fun onBindingDied(name: ComponentName) = serviceLost()

            override fun onNullBinding(name: ComponentName) {
                if (live === this@Attempt) advance(this@Attempt, handshake.cleaned(handshake.id))
            }
        }

        private fun attachService(service: IBinder) {
            if (service.interfaceDescriptor != SidebarProtocol.DESCRIPTOR) {
                log(
                    Log.WARN,
                    "SIDEBAR_DESCRIPTOR_MISMATCH_" + service.interfaceDescriptor +
                        "_WANT_" + SidebarProtocol.DESCRIPTOR,
                    null,
                )
                handler.post {
                    // 服务返回的不是模块侧的 Messenger（旧版/未装桥）：直接走会话状态机
                    // 清理并回退内建面板，不触发系统功能视图。
                    advance(this@Attempt, handshake.cancel(allowFallback = true))
                }
                return
            }
            service.linkToDeath(binderDeath, 0)
            handler.post { publishEndpoint(service) }
        }

        private fun publishEndpoint(service: IBinder) {
            if (live !== this@Attempt) {
                service.unlinkToDeath(binderDeath, 0)
                return
            }
            endpoint = Messenger(service)
            transmit(this@Attempt, SidebarProtocol.PREPARE)
        }

        private fun serviceLost() {
            if (live !== this@Attempt) return
            if (committed) {
                closeAttempt(this@Attempt, Outcome.Abandoned)
            } else {
                advance(this@Attempt, handshake.cancel(allowFallback = true))
            }
        }

        private fun onDeadline() {
            if (live !== this@Attempt) return
            if (committed) {
                warnThrottled("SIDEBAR_CLEANUP_TIMEOUT")
                closeAttempt(this@Attempt, Outcome.Abandoned)
                return
            }
            warnThrottled(deadlineCode())
            advance(this@Attempt, handshake.timeout())
        }

        private fun deadlineCode(): String = when (handshake.phase) {
            MorePanelSession.Phase.Preparing -> "SIDEBAR_PREPARE_TIMEOUT"
            MorePanelSession.Phase.Cancelling -> "SIDEBAR_CLEANUP_TIMEOUT"
            else -> "SIDEBAR_OPEN_TIMEOUT"
        }

        private fun onBinderDeath() {
            handler.post {
                // 侧栏进程一死，Messenger 的 Binder 就断了；窗口由系统负责回收。
                if (live !== this@Attempt) return@post
                if (committed) closeAttempt(this@Attempt, Outcome.Abandoned)
                else advance(this@Attempt, handshake.cleaned(handshake.id))
            }
        }

        fun observe() {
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

        fun stopObserving() {
            if (watchingBroadcasts) {
                watchingBroadcasts = false
                quietly("SIDEBAR_RECEIVER_REMOVE_FAILED") { context.unregisterReceiver(broadcastReceiver) }
            }
            if (watchingComponents) {
                watchingComponents = false
                quietly("SIDEBAR_CONFIGURATION_LISTENER_REMOVE_FAILED") { context.unregisterComponentCallbacks(this) }
            }
            if (watchingDisplay) {
                watchingDisplay = false
                quietly("SIDEBAR_DISPLAY_LISTENER_REMOVE_FAILED") { displayManager.unregisterDisplayListener(this) }
            }
        }

        fun expired(): Boolean = !alive.get() || SystemClock.uptimeMillis() >= handshake.deadline

        fun clearCallbacks() {
            beforeOpen = null
            result = null
            exitStarted = null
            hideBackdrop = null
            closed = null
        }

        private fun invalidate() {
            if (live === this@Attempt) cancel()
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

    /** 当前设备/系统与侧栏应用指纹：侧栏更新或系统 OTA 后旧原生确认自动作废。 */
    private fun sidebarStamp(): String {
        val info = runCatching {
            context.packageManager.getPackageInfo(ColorOsSidebarTarget.PACKAGE_NAME, 0)
        }.getOrNull()
        val version = info?.longVersionCode ?: -1L
        val updated = info?.lastUpdateTime ?: -1L
        return Build.VERSION.SDK_INT.toString() +
            "|" + Build.DISPLAY +
            "|" + version +
            "|" + updated
    }

    private fun readNativeStamp(): String? =
        runCatching {
            Settings.Secure.getString(context.contentResolver, NATIVE_CONFIRMED_KEY)
        }.getOrNull()

    private fun writeNativeStamp(stamp: String) {
        runCatching {
            Settings.Secure.putString(context.contentResolver, NATIVE_CONFIRMED_KEY, stamp)
        }
    }

    private companion object {
        const val EDGE_PANEL_TOGGLE = ColorOsSystemSettings.EDGE_PANEL_TOGGLE
        const val FAILURE_LOG_INTERVAL_MS = 5_000L
        const val CONFIRMED_MAX_ATTEMPTS = 5
        /** :ui 被系统杀掉后多久重绑常驻连接（越短，用户遇到冷启动的概率越低）。 */
        const val KEEPALIVE_REBIND_MS = 300L
        /** 常驻绑定起不来时的重试间隔（用户不在前台、总开关关着等）。 */
        const val KEEPALIVE_RETRY_MS = 30_000L
        const val KEEPALIVE_ID_PREFIX = "keepalive-"
        const val NATIVE_CONFIRMED_KEY = "free_more_panel_native_confirmed_v1"
        val SERVICE_COMPONENT = ComponentName(ColorOsSidebarTarget.PACKAGE_NAME, ColorOsSidebarTarget.SERVICE_CLASS)
    }
}
