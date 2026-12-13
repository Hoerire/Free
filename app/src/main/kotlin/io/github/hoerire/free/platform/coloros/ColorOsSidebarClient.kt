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
import io.github.hoerire.free.window.MorePanelSession
import java.lang.reflect.InvocationTargetException
import java.util.UUID
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

private typealias OpenGate = () -> Boolean
private typealias ResultSink = (ColorOsSidebarClient.Outcome) -> Unit
private typealias ExitEvent = () -> Unit
private typealias BackdropSink = (() -> Unit) -> Unit
private typealias CloseEvent = () -> Unit

/**
 * system_server 侧的原生侧边栏握手客户端。
 *
 * 一次只允许存在一个进行中的会话；绑定、包查询和 Binder 发送全部串行化到同一条有界
 * 工作队列，避免 system_server 主线程被远端调用拖住。原生侧确认失败时宁可退回系统
 * 自带面板，也不在这里凭空造一个没有内容句柄的窗口。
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
    private var live: Attempt? = null
    private val responder = Messenger(Handler(handler.looper, ::onReply))
    private var lastLoggedFailureAt = -FAILURE_LOG_INTERVAL_MS

    /** 还在准备/握手阶段、尚未交给系统窗口的会话。 */
    val isPending: Boolean get() = live?.committed == false

    /**
     * 让系统自己弹出原生侧边栏主面板（「最近文件/文件袋」就在那里）。
     *
     * 走的是已验证的 [NativeSidebarPanel]：绑 `EDGE_PANEL_UI_SERVICE` 后按交易码弹出。
     * 侧边栏进程自己绑同一个服务做同样的事会失败（实测 transact 抛异常），所以这条只能从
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
            MorePanelSession.Effect.Fallback -> fallbackToNative(attempt)
            MorePanelSession.Effect.Shown -> handOff(attempt)
            MorePanelSession.Effect.Abandon -> closeAttempt(attempt, Outcome.Abandoned)
        }
    }

    /** 已确认显示：保留绑定与监听，等面板关闭再统一收尾。 */
    private fun handOff(attempt: Attempt) {
        // 窗口活着就保持服务绑定，否则原生常驻端一 stopService，UIService 就没了。
        attempt.committed = true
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
            // 反射目标抛 Error 说明 system_server 自身出了问题，必须原样上抛，不能吞掉。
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

    /** 原生通路不可用时让系统弹自己的面板；成功与否都以 Fallback 结束。 */
    private fun fallbackToNative(attempt: Attempt) {
        val opened = nativePanel.open { if (live === attempt) closeAttempt(attempt, Outcome.Fallback) else Unit }
        if (!opened) closeAttempt(attempt, Outcome.Fallback)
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

    private inner class Attempt(
        val handshake: MorePanelSession,
        var beforeOpen: OpenGate?,
        var result: ResultSink?,
        var exitStarted: ExitEvent?,
        var hideBackdrop: BackdropSink?,
        var closed: CloseEvent?,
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
                handler.post { fallbackToNative(this@Attempt) }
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

    private companion object {
        const val EDGE_PANEL_TOGGLE = "edge_panel_toggle"
        const val FAILURE_LOG_INTERVAL_MS = 5_000L
        val SERVICE_COMPONENT = ComponentName(ColorOsSidebarTarget.PACKAGE_NAME, ColorOsSidebarTarget.SERVICE_CLASS)
    }
}
