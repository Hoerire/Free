package io.github.hoerire.free.platform.coloros

import android.app.KeyguardManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ComponentCallbacks
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.Process
import android.os.RemoteException
import android.os.SystemClock
import android.os.UserManager
import android.provider.Settings
import android.util.Log
import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.hook.ModuleEnvironmentState
import io.github.hoerire.free.hook.ProcessConfiguration
import io.github.hoerire.free.window.AllAppsActionHandoff

/**
 * 「全部应用」面板的跨进程端点。
 *
 * 模块进程只会发交易码：图标、条目、执行对象全部留在侧边栏进程，协议里只有字符串和数字。
 * 放行要同时满足两层约束——发送方必须是 system_server，且每次请求都带本进程 UID 和一个
 * 有效期上限；任何一层单独成立都不够。
 */
internal class ColorOsAllAppsEndpoint(
    val service: Service,
    private val loader: ClassLoader,
    private val configuration: ProcessConfiguration,
    private val visualTarget: () -> ColorOsSidebarVisualTarget?,
    private val log: (Int, String, Throwable?) -> Unit,
) {
    /** 一次会话的推进顺序；只有 Loaded 能开窗，只有 OnScreen 能提交，其余状态收到对应交易码一律忽略。 */
    private enum class Phase { Loading, Loaded, Revealing, OnScreen, Live }

    private val main = Handler(Looper.getMainLooper())
    private val environment = ModuleEnvironmentState(configuration) { code, failure ->
        log(Log.WARN, code, failure)
    }
    private val channel = Messenger(Handler(Looper.getMainLooper(), ::receive))

    /** 每次 prepare 注册的监听/回调；finish 时按注册顺序成对撤销，避免漏掉一半。 */
    private val teardown = mutableListOf<() -> Unit>()

    private var session: Session? = null
    private var outcome: Pair<String, Int>? = null
    private var disposed = false
    private var lastFailureAt = -LOG_INTERVAL_MS

    private val pulse = Runnable { advance() }
    private val relist = Runnable { safely { session?.content?.refresh() } }

    private val settingsListener: (ModuleSettingsSnapshot) -> Unit = {
        // 关掉模块或环境不再允许时，已经打开的面板要立刻收：不能等下一次交互才处理。
        main.post { if (!environment.isGestureAllowed()) cancel() }
    }

    private val aliveWatcher = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) = cancel()
    }

    private val catalogWatcher = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            // 安装/卸载会连着来好几条广播，压成一个延迟刷新，免得列表在眼前抖几次。
            main.removeCallbacks(relist)
            main.postDelayed(relist, 300L)
        }
    }

    private val layoutWatcher = object : ComponentCallbacks {
        override fun onConfigurationChanged(newConfig: Configuration) = cancel()
        @Suppress("OVERRIDE_DEPRECATION") override fun onLowMemory() = Unit
    }

    val binder: IBinder get() = channel.binder

    init {
        environment.start(service)
        environment.observe { if (!environment.isGestureAllowed()) cancel() }
        configuration.observe(settingsListener)
        // 首帧之前先把「收藏 + 最近」算好，否则面板会先闪一下原厂列表。
        // 延后 2s 是等 ToolEntryHelper / ToolProxy 初始化完，工具类条目才不会缺。
        main.postDelayed({
            if (!disposed) FavoriteGroupInjector.prepareAsync(service, loader, force = true)
        }, 2_000L)
    }

    fun onUnbound(id: String?) {
        // 绑定断开：还没进入 Live 的会话一律中止；已提交的由面板自己走完退场。
        val current = session ?: return
        if (current.id != id || current.phase == Phase.Live) return
        finish(current, SidebarProtocol.ABORTED)
    }

    fun onNativeSidebarState(state: String?) {
        // 原生侧栏一旦转成显示状态，两套面板会同时叠在屏幕上，只能让模块窗口退场。
        if (state != "FLOAT_BAR_SHOWING") cancel()
    }

    fun onAdapterCreated(view: Any?, adapter: Any?) {
        val current = session ?: return
        if (adapter == null || current.content?.view !== view) return
        val content = current.content ?: return
        content.bindAdapter(adapter) { tool, execute ->
            safely { chooseEntry(current, tool, execute) }
        }
    }

    fun dispose() {
        if (disposed) return
        disposed = true
        cancel()
        main.removeCallbacksAndMessages(null)
        configuration.removeObserver(settingsListener)
        environment.close()
    }

    private fun receive(incoming: Message): Boolean {
        // 版本号与发送方 UID 都不对就静默丢弃：给陌生进程回错误码等于泄露内部状态。
        val trusted = !disposed && SidebarProtocol.isTrustedPeer(incoming.sendingUid, Process.SYSTEM_UID, incoming.arg1)
        if (!trusted) return true
        safely { route(incoming) }
        return true
    }

    private fun route(message: Message) {
        val data = message.peekData() ?: return
        val id = data.getString(SidebarProtocol.REQUEST_ID) ?: return
        if (!SidebarProtocol.isValidRequestId(id)) return
        if (data.getInt(SidebarProtocol.TARGET_UID, -1) != Process.myUid()) return
        val reply = message.replyTo ?: return
        when (message.what) {
            SidebarProtocol.BACKDROP_HIDDEN -> return releaseBackdrop(id, reply)
            SidebarProtocol.CANCEL -> if (abortMatching(id, reply)) return
        }
        // binder 重试会让同一条消息重复到达：有结果就原样重放，别把会话再推进一步。
        outcome?.takeIf { it.first == id }?.let { cached ->
            send(reply, id, cached.second)
            return
        }
        if (message.what == SidebarProtocol.PREPARE) {
            prepare(id, data.getLong(SidebarProtocol.DEADLINE), reply)
            return
        }
        val current = matching(id, reply) ?: return
        when (message.what) {
            SidebarProtocol.OPEN -> open(current, data.getLong(SidebarProtocol.DEADLINE))
            SidebarProtocol.CONFIRM -> confirm(current)
            else -> Unit
        }
    }

    private fun releaseBackdrop(id: String, reply: Messenger) {
        // system_server 已把面板背景收掉：这时才轮到真正的动作；
        // 会话已换人（迟到回执）就什么都不做。
        val current = matching(id, reply) ?: return
        val pending = current.deferredTool ?: return
        current.deferredTool = null
        main.removeCallbacks(current.toolWatchdog)
        if (environmentAllowed()) pending() else cancel()
    }

    private fun abortMatching(id: String, reply: Messenger): Boolean {
        val current = matching(id, reply) ?: return false
        finish(current, SidebarProtocol.CLEANED)
        return true
    }

    private fun matching(id: String, reply: Messenger): Session? =
        session?.takeIf { it.id == id && it.reply.binder == reply.binder }

    private fun open(current: Session, deadline: Long) {
        if (current.phase != Phase.Loaded) return
        val timestamp = SystemClock.uptimeMillis()
        val content = current.content
        // 四项都是前置条件：会话自己的期限、调用方给的期限、环境许可、原生侧栏确实已收起。
        val usable = timestamp < current.deadline &&
            SidebarProtocol.isValidDeadline(deadline, timestamp, SidebarProtocol.OPEN_TIMEOUT_MS) &&
            environmentAllowed() &&
            content?.sidebarHidden() == true
        if (!usable) {
            finish(current, SidebarProtocol.CLEANED)
            return
        }
        current.deadline = deadline
        current.phase = Phase.Revealing
        if (content == null) return
        val window = buildWindow(current, content)
        current.window = window
        window.show()
        schedule()
    }

    private fun buildWindow(current: Session, content: ColorOsAllAppsContent): ColorOsAllAppsWindow =
        ColorOsAllAppsWindow(
            service,
            content,
            onShown = { onWindowShown(current) },
            onClosed = { onWindowClosed(current) },
            onExitStarted = { onExitStarted(current) },
            beforeTool = { execute -> deferTool(current, execute) },
            onFailure = ::reportFailure,
        )

    private fun onWindowShown(current: Session) {
        // 入场动画走完才算 SHOWN；期间会话可能已被取消，用对象身份挡住迟到回调。
        if (session !== current || current.phase != Phase.Revealing) return
        current.phase = Phase.OnScreen
        send(current.reply, current.id, SidebarProtocol.SHOWN)
    }

    private fun onWindowClosed(current: Session) {
        val terminal = if (current.phase == Phase.Live || current.exitStarted) {
            SidebarProtocol.ABORTED
        } else {
            SidebarProtocol.CLEANED
        }
        finish(current, terminal)
    }

    private fun onExitStarted(current: Session) {
        current.exitStarted = true
        send(current.reply, current.id, SidebarProtocol.EXIT_STARTED)
    }

    private fun deferTool(current: Session, execute: () -> Unit) {
        // 取屏类工具必须等面板不可见：先请 system_server 收背景，回执到了再放行动作。
        if (session !== current) return
        current.deferredTool = execute
        main.postDelayed(current.toolWatchdog, SidebarProtocol.CLEANUP_TIMEOUT_MS)
        send(current.reply, current.id, SidebarProtocol.HIDE_BACKDROP)
    }

    private fun confirm(current: Session) {
        if (current.phase != Phase.OnScreen) return
        val live = SystemClock.uptimeMillis() < current.deadline &&
            environmentAllowed() &&
            current.window?.isShown() == true
        if (!live) {
            finish(current, SidebarProtocol.CLEANED)
            return
        }
        current.phase = Phase.Live
        main.removeCallbacks(pulse)
        outcome = current.id to SidebarProtocol.COMMITTED
        send(current.reply, current.id, SidebarProtocol.COMMITTED)
    }

    private fun chooseEntry(current: Session, tool: Boolean, execute: () -> Unit) {
        if (session !== current || current.phase != Phase.Live) return
        if (!environmentAllowed()) return
        val window = current.window ?: return
        if (!window.isShown()) return
        // 一次选择只允许执行一次：取屏类工具等隐藏，普通应用立即执行。
        when (current.handoff.select(tool)) {
            AllAppsActionHandoff.Action.Ignore -> Unit
            AllAppsActionHandoff.Action.ExecuteNow -> {
                execute()
                if (session === current) window.beginItemClick()
            }
            AllAppsActionHandoff.Action.ExecuteWhenHidden -> window.beginItemClick {
                if (session === current && environmentAllowed() && current.handoff.hidden()) execute()
            }
        }
    }

    private fun prepare(id: String, deadline: Long, reply: Messenger) {
        // 视觉目标要最先取：它可能还在解析，取不到就没有创建内容的依据。
        val target = visualTarget() ?: return reject(reply, id)
        if (session != null || !environmentAllowed()) return reject(reply, id)
        if (!SidebarProtocol.isValidDeadline(deadline, SystemClock.uptimeMillis(), SidebarProtocol.PREPARE_TIMEOUT_MS)) {
            return reject(reply, id)
        }
        val next = Session(id, deadline, reply)
        session = next
        arm(next)
        next.content = ColorOsAllAppsContent(loader, target)
        advance()
    }

    private fun reject(reply: Messenger, id: String) {
        send(reply, id, SidebarProtocol.ABORTED)
    }

    private fun arm(next: Session) {
        // 死亡通知先挂：模块进程被杀时面板不能留在屏幕上。
        next.reply.binder.linkToDeath(next.death, 0)
        next.deathHooked = true
        service.registerReceiver(aliveWatcher, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(SidebarProtocol.ACTION_USER_SWITCHED)
        }, Context.RECEIVER_NOT_EXPORTED)
        teardown.add { service.unregisterReceiver(aliveWatcher) }
        service.registerReceiver(catalogWatcher, IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addDataScheme("package")
        }, Context.RECEIVER_NOT_EXPORTED)
        teardown.add { service.unregisterReceiver(catalogWatcher) }
        service.registerComponentCallbacks(layoutWatcher)
        teardown.add { service.unregisterComponentCallbacks(layoutWatcher) }
    }

    private fun environmentAllowed(): Boolean {
        if (!environment.isGestureAllowed(refreshKeyguard = true)) return false
        if (service.getSystemService(UserManager::class.java)?.isUserForeground != true) return false
        if (service.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked != false) return false
        // 系统设置里的侧边栏总开关：关掉后进程还活着，但面板已经不可用。
        return Settings.Secure.getInt(service.contentResolver, EDGE_PANEL_KEY, -1) == 1
    }

    private fun advance(): Unit = safely {
        main.removeCallbacks(pulse)
        val current = session ?: return@safely
        when {
            !environmentAllowed() -> finish(current, SidebarProtocol.ABORTED)
            current.phase == Phase.Live -> Unit
            SystemClock.uptimeMillis() >= current.deadline -> finish(current, SidebarProtocol.CLEANED)
            else -> {
                promote(current)
                schedule()
            }
        }
    }

    /** 内容加载完成后把会话推到 Loaded 并回 READY；此时原生侧栏必须已经收起。 */
    private fun promote(current: Session) {
        if (current.phase != Phase.Loading) return
        val content = current.content ?: return
        if (!content.ready()) return
        if (!content.sidebarHidden()) {
            finish(current, SidebarProtocol.ABORTED)
            return
        }
        content.startLoading()
        current.phase = Phase.Loaded
        send(current.reply, current.id, SidebarProtocol.READY)
    }

    private fun schedule() {
        main.removeCallbacks(pulse)
        // 32ms ≈ 两帧：轮询等内容加载就绪，比一次长延迟更跟手，也不会把主线程压满。
        if (session != null) main.postDelayed(pulse, 32L)
    }

    private fun cancel() {
        session?.let { finish(it, SidebarProtocol.ABORTED) }
    }

    private fun finish(current: Session, result: Int) {
        if (session !== current) return
        session = null
        current.handoff.cancel()
        current.deferredTool = null
        main.removeCallbacks(current.toolWatchdog)
        main.removeCallbacks(pulse)
        main.removeCallbacks(relist)
        var clean = true
        fun attempt(action: () -> Unit) {
            try {
                action()
            } catch (caught: Exception) {
                clean = false
                reportFailure(caught)
            }
        }
        attempt { current.window?.dispose() ?: current.content?.close() }
        if (current.deathHooked) attempt { current.reply.binder.unlinkToDeath(current.death, 0) }
        while (teardown.isNotEmpty()) attempt(teardown.removeAt(0))
        // 已经发过 EXIT_STARTED 就不能再报「已清理」，否则调用方会以为面板根本没显示过；
        // 清理过程中有异常也一样按中止处理。
        val terminal = if (clean && !(current.exitStarted && result == SidebarProtocol.CLEANED)) {
            result
        } else {
            SidebarProtocol.ABORTED
        }
        outcome = current.id to terminal
        send(current.reply, current.id, terminal)
    }

    private fun send(reply: Messenger, id: String, what: Int) {
        val message = SidebarProtocol.message(what, id, 0, Process.myUid())
        try {
            reply.send(message)
        } catch (caught: RemoteException) {
            reportFailure(caught)
            val stale = session?.id == id
            if (stale) cancel()
        }
    }

    private inline fun safely(action: () -> Unit) {
        try {
            action()
        } catch (caught: Exception) {
            val current = session
            reportFailure(caught)
            if (current != null) finish(current, SidebarProtocol.CLEANED)
        }
    }

    private fun reportFailure(exception: Exception) {
        // 面板会在一帧内连环失败（模糊/反射都可能抛），5 秒内只留一条日志。
        val timestamp = SystemClock.uptimeMillis()
        if (timestamp - lastFailureAt < LOG_INTERVAL_MS) return
        lastFailureAt = timestamp
        log(Log.WARN, "ALL_APPS_SESSION_FAILED", exception)
    }

    private inner class Session(val id: String, var deadline: Long, val reply: Messenger) {
        var phase = Phase.Loading
        var exitStarted = false
        var deferredTool: (() -> Unit)? = null
        val toolWatchdog = Runnable { if (session === this) cancel() }
        val handoff = AllAppsActionHandoff()
        var content: ColorOsAllAppsContent? = null
        var window: ColorOsAllAppsWindow? = null
        var deathHooked = false
        val death = IBinder.DeathRecipient { main.post { if (session === this) cancel() } }
    }

    private companion object {
        const val EDGE_PANEL_KEY = "edge_panel_toggle"
        const val LOG_INTERVAL_MS = 5_000L
    }
}
