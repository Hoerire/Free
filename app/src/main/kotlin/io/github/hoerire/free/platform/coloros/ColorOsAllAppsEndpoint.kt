package io.github.hoerire.free.platform.coloros

import android.app.Service
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.Process
import android.os.RemoteException
import android.os.SystemClock
import android.util.Log
import io.github.hoerire.free.logic.AllAppsEndpointAdapterSchedule
import io.github.hoerire.free.logic.AllAppsEndpointGate
import io.github.hoerire.free.logic.AllAppsEndpointGate.Pulse
import io.github.hoerire.free.logic.AllAppsEndpointNativeState
import io.github.hoerire.free.logic.AllAppsEndpointPhase
import io.github.hoerire.free.logic.AllAppsEndpointSessionRules
import io.github.hoerire.free.logic.AllAppsMutationGate
import io.github.hoerire.free.runtime.ProcessConfiguration
import io.github.hoerire.free.window.AllAppsActionHandoff

/** 端点编排代码里对会话的简称；会话状态的定义见 ColorOsAllAppsEndpointSession。 */
private typealias Session = ColorOsAllAppsEndpointSession

/**
 * 「更多」面板的跨进程端点，也是侧边栏进程里模块面板会话的入口与编排。
 *
 * 模块进程只会发交易码：图标、条目、执行对象全部留在侧边栏进程，协议里只有字符串和数字。
 * 放行要同时满足两层约束——发送方必须是 system_server，且每次请求都带本进程 UID 和一个
 * 有效期上限；任何一层单独成立都不够。
 *
 * 本类只保留对外入口、交易码路由与会话推进（准备、开窗、提交、工具交接、终结）。
 * 适配器的定位与绑定、环境许可与生命周期监听、原生侧栏状态接入分别交给
 * ColorOsAllAppsEndpointAdapterBinding、ColorOsAllAppsEndpointEnvironment、ColorOsAllAppsEndpointNativeState；
 * 会话阶段与各处判定取自 logic/AllAppsEndpoint*。
 *
 * @param service 被模块绑定的侧边栏 Service。
 * @param loader 侧边栏进程的 ClassLoader。
 * @param configuration 本进程的配置快照来源。
 * @param visualTarget 读取侧边栏视觉链路的解析结果；只在为会话创建内容页时读取。
 * @param log 输出日志码。
 * @param auto 侧边栏 APK 的结构映射。
 */
internal class ColorOsAllAppsEndpoint(
    val service: Service,
    private val loader: ClassLoader,
    private val configuration: ProcessConfiguration,
    private val visualTarget: () -> ColorOsSidebarVisualTarget?,
    /** 异步解析尚未结束（既未成功也未确定失败）：PREPARE 可在此期间等待。 */
    private val visualTargetPending: () -> Boolean,
    private val log: (Int, String, Throwable?) -> Unit,
    private val auto: io.github.hoerire.free.apps.SidebarAutoMapResult? = null,
) {
    private val main = Handler(Looper.getMainLooper())
    private val environment =
        ColorOsAllAppsEndpointEnvironment(
            service,
            configuration,
            main,
            { session },
            ::cancel,
            { action -> safely(action) },
            log,
        )
    private val channel = Messenger(Handler(Looper.getMainLooper(), ::receive))
    private val nativeState =
        ColorOsAllAppsEndpointNativeState(
            { session },
            { disposed },
            { auto?.panel?.mainPanel?.allAppsState },
            log,
            ::cancel,
        )
    private val adapterBinding =
        ColorOsAllAppsEndpointAdapterBinding(
            main,
            { session },
            { disposed },
            log,
            { action -> safely(action) },
            ::chooseEntry,
        )

    private var session: Session? = null
    private var outcome: Pair<String, Int>? = null
    private var disposed = false
    private var lastFailureAt = -LOG_INTERVAL_MS

    private val pulse = Runnable { advance() }

    val binder: IBinder get() = channel.binder

    init {
        environment.start()
        // 进程一被拉起（含手势预热）就先还原上次落盘的行结果：不读 XML、不查 UsageStats，
        // 打开面板时主线程直接上屏；下面 2s 那次仍会重算并覆盖。
        if (configuration.snapshot.panelDataSource.usesModuleData) {
            FavoriteGroupInjector.warmFromCache(service, loader)
        }
        // 首帧之前先把「收藏 + 最近」算好，否则面板会先闪一下原厂列表。
        // 延后 2s 是等工具助手与工具代理初始化完，工具类条目才不会缺。
        main.postDelayed({
            // 只有模块数据源才需要预热收藏/最近；系统原生数据源不触碰原厂列表。
            if (!disposed && configuration.snapshot.panelDataSource.usesModuleData) {
                FavoriteGroupInjector.prepareAsync(service, loader, force = true)
            }
        }, 2_000L)
    }

    fun onUnbound(id: String?) {
        // 绑定断开：还没进入 Live 的会话一律中止；已提交的由面板自己走完退场。
        val current = session ?: return
        if (current.id != id || current.phase == AllAppsEndpointPhase.Live) return
        finish(current, SidebarProtocol.ABORTED)
    }

    /**
     * 是否拦截宿主对主面板状态的写入；条件与依据见 logic/AllAppsEndpointNativeState.shouldSuppress。
     * 判定为拦截时挂钩不执行原方法，宿主的原生面板窗口保持隐藏。
     */
    fun shouldSuppressNativeState(state: String?): Boolean = nativeState.shouldSuppress(state)

    fun onNativeStateSuppressed(state: String?) = nativeState.onSuppressed(state)

    fun onNativeSidebarState(state: String?) = nativeState.onNativeState(state)

    fun onAdapterDataChanged(adapter: Any?) = adapterBinding.onAdapterDataChanged(adapter)

    fun onAdapterCreated(view: Any?, adapter: Any?) = adapterBinding.onAdapterCreated(view, adapter)

    fun dispose() {
        if (disposed) return
        disposed = true
        cancel()
        main.removeCallbacksAndMessages(null)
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
        // binder 重试会使同一条消息重复到达：已有结果则原样重放，不得再推进会话。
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
        if (environment.allowed()) pending() else cancel()
    }

    private fun abortMatching(id: String, reply: Messenger): Boolean {
        val current = matching(id, reply) ?: return false
        finish(current, SidebarProtocol.CLEANED)
        return true
    }

    private fun matching(id: String, reply: Messenger): Session? =
        session?.takeIf { it.id == id && it.reply.binder == reply.binder }

    private fun open(current: Session, deadline: Long) {
        if (current.phase != AllAppsEndpointPhase.Loaded) return
        val timestamp = SystemClock.uptimeMillis()
        val content = current.content
        // 四项都是前置条件：会话自己的期限、调用方给的期限、环境许可、原生侧栏确实已收起。
        val usable =
            AllAppsEndpointGate.canOpen(
                sessionDeadline = current.deadline,
                now = timestamp,
                requestDeadlineValid = {
                    SidebarProtocol.isValidDeadline(deadline, timestamp, SidebarProtocol.OPEN_TIMEOUT_MS)
                },
                environmentAllowed = environment::allowed,
                sidebarHidden = { content?.sidebarHidden() == true },
            )
        if (!usable) {
            finish(current, SidebarProtocol.CLEANED)
            return
        }
        current.deadline = deadline
        current.phase = AllAppsEndpointPhase.Revealing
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
        if (session !== current || current.phase != AllAppsEndpointPhase.Revealing) return
        adapterBinding.bindOnWindowShown(current)
        current.phase = AllAppsEndpointPhase.OnScreen
        send(current.reply, current.id, SidebarProtocol.SHOWN)
    }

    private fun onWindowClosed(current: Session) {
        val live = current.phase == AllAppsEndpointPhase.Live
        val terminal =
            if (AllAppsEndpointSessionRules.closesAsAborted(live, current.exitStarted)) SidebarProtocol.ABORTED
            else SidebarProtocol.CLEANED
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
        if (current.phase != AllAppsEndpointPhase.OnScreen) return
        val live =
            AllAppsEndpointGate.canCommit(
                sessionDeadline = current.deadline,
                now = SystemClock.uptimeMillis(),
                environmentAllowed = environment::allowed,
                windowShown = { current.window?.isShown() == true },
            )
        if (!live) {
            finish(current, SidebarProtocol.CLEANED)
            return
        }
        current.phase = AllAppsEndpointPhase.Live
        main.removeCallbacks(pulse)
        outcome = current.id to SidebarProtocol.COMMITTED
        send(current.reply, current.id, SidebarProtocol.COMMITTED)
    }

    private fun chooseEntry(current: Session, tool: Boolean, execute: () -> Unit) {
        if (session !== current || current.phase != AllAppsEndpointPhase.Live) return
        if (!environment.allowed()) return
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
                if (session === current && environment.allowed() && current.handoff.hidden()) execute()
            }
        }
    }

    private fun prepare(id: String, deadline: Long, reply: Messenger) {
        if (!environment.allowed()) return reject(reply, id)
        val now = SystemClock.uptimeMillis()
        if (!SidebarProtocol.isValidDeadline(deadline, now, SidebarProtocol.PREPARE_TIMEOUT_MS)) {
            return reject(reply, id)
        }
        session?.let { existing ->
            if (existing.id == id) return
            // 上一轮超时的 Loading 会话（同一时间只允许一个）：先向旧调用方回 CLEANED，
            // 再接受新请求，避免迟到会话把下一次触发直接拒成 Abandoned。
            val stale = AllAppsEndpointSessionRules.isStale(existing.phase, now, existing.deadline)
            if (!stale) return reject(reply, id)
            finish(existing, SidebarProtocol.CLEANED)
        }
        // 视觉目标缺失时不在这里立刻回退：侧栏进程冷启动时视觉/模糊链路由后台异步解析，
        // 在 Loading 阶段由 promote() 在期限内轮询等待（就绪就走原生窗口，确定不可用再
        // CLEANED 回退），避免首次或偶发失败导致面板在原生与自绘之间来回切换。
        val next = Session(id, deadline, reply, main, ::abandon, ::retryBind)
        session = next
        arm(next)
        advance()
    }

    private fun reject(reply: Messenger, id: String) {
        send(reply, id, SidebarProtocol.ABORTED)
    }

    /** 看门狗超时或调用方进程死亡：本会话仍是当前会话时才中止。 */
    private fun abandon(current: Session) {
        if (session === current) cancel()
    }

    private fun retryBind(current: Session) {
        adapterBinding.bindFallback(current)
    }

    private fun arm(next: Session) {
        // 死亡通知先挂：模块进程被杀时面板不能留在屏幕上。
        next.reply.binder.linkToDeath(next.death, 0)
        next.deathHooked = true
        environment.arm()
    }

    private fun advance(): Unit = safely {
        main.removeCallbacks(pulse)
        val current = session ?: return@safely
        when (
            AllAppsEndpointGate.pulse(
                environmentAllowed = environment::allowed,
                live = { current.phase == AllAppsEndpointPhase.Live },
                expired = { SystemClock.uptimeMillis() >= current.deadline },
            )
        ) {
            Pulse.Abort -> finish(current, SidebarProtocol.ABORTED)
            Pulse.Hold -> Unit
            Pulse.Clean -> finish(current, SidebarProtocol.CLEANED)
            Pulse.Promote -> {
                promote(current)
                schedule()
            }
        }
    }

    /** 内容加载完成后把会话推到 Loaded 并回 READY；此时原生侧栏必须已经收起。 */
    private fun promote(current: Session) {
        if (current.phase != AllAppsEndpointPhase.Loading) return
        if (current.content == null) {
            val target = visualTarget()
            if (target == null) {
                // 解析仍未结束：保持 Loading，由 advance() 的脉冲继续轮询到期限；
                // 已确定不可用则回 CLEANED（客户端走内建面板兜底）。
                if (!visualTargetPending()) {
                    log(Log.WARN, "ALL_APPS_VISUAL_TARGET_UNAVAILABLE", null)
                    finish(current, SidebarProtocol.CLEANED)
                } else if (!current.waitedTargetLogged) {
                    current.waitedTargetLogged = true
                    log(Log.INFO, "ALL_APPS_WAIT_VISUAL_TARGET", null)
                }
                return
            }
            val created = ColorOsAllAppsContent(
                loader,
                target,
                auto,
                { configuration.snapshot.panelDataSource },
            )
            current.content = created
            created.existingAdapter()?.let { adapterBinding.bindAdapter(current, it) }
            if (current.boundAdapter == null) adapterBinding.bindFallback(current)
        }
        val content = current.content ?: return
        if (!content.ready()) return
        if (!content.sidebarHidden()) {
            // 侧栏可能正在收起/转场：只记录状态变化并在本次期限内继续等待，不在一帧上
            // 立刻判失败（时序抖动会让面板退回自绘、下次又走原生，形成来回切换）。
            val mainState = content.nativeStateName()
            val state = mainState ?: "UNSET"
            if (current.lastSidebarState != state) {
                current.lastSidebarState = state
                log(
                    Log.INFO,
                    AllAppsEndpointSessionRules.sidebarPendingCode(mainState, auto?.panel?.mainPanel?.allAppsState),
                    null,
                )
            }
            return
        }
        content.startLoading()
        current.phase = AllAppsEndpointPhase.Loaded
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
        main.removeCallbacks(current.bindRetry)
        main.removeCallbacks(pulse)
        environment.discardRelist()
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
        if (!environment.release(::reportFailure)) clean = false
        // 已经发过 EXIT_STARTED 就不能再报「已清理」，否则调用方会以为面板根本没显示过；
        // 清理过程中有异常也一样按中止处理。
        val terminal =
            if (AllAppsEndpointSessionRules.keepsResult(
                    clean = clean,
                    exitStarted = current.exitStarted,
                    requestedCleaned = result == SidebarProtocol.CLEANED,
                )
            ) {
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

    private companion object {
        const val LOG_INTERVAL_MS = 5_000L
    }
}

/**
 * 更多面板适配器的定位与绑定：把会话的内容页接到宿主面板 RecyclerView 实际挂载的适配器上。
 *
 * 宿主 getAllAppAdapter 是每次新建适配器的工厂，只有面板视图树里实际挂载的那一个值得绑定。
 * 会话的内容页创建、宿主创建适配器、面板窗口首帧三个时机先后不定，因此每个时机都重新核对实际挂载的适配器；
 * 适配器的创建晚于内容页就绪而错过创建通知时，按 logic/AllAppsEndpointAdapterSchedule 的间隔轮询补绑。
 *
 * 只在主线程执行；数据变化通知来自其它线程时投递到主线程。
 *
 * @param main 侧边栏进程的主线程 Handler。
 * @param session 读取当前会话；每次调用都取最新值。
 * @param disposed 端点是否已释放。
 * @param log 输出日志码。
 * @param safely 执行一个动作，抛出异常时记录日志并清理当前会话。
 * @param onEntryChosen 面板条目被点中后的处理；第一个实参为 true 表示执行第二个实参给出的动作之前必须先让面板不可见。
 */
internal class ColorOsAllAppsEndpointAdapterBinding(
    private val main: Handler,
    private val session: () -> ColorOsAllAppsEndpointSession?,
    private val disposed: () -> Boolean,
    private val log: (Int, String, Throwable?) -> Unit,
    private val safely: (() -> Unit) -> Unit,
    private val onEntryChosen: (ColorOsAllAppsEndpointSession, Boolean, () -> Unit) -> Unit,
) {
    /** 适配器通知方法的挂钩转发入口（观察者类是抽象类时用）。 */
    fun onAdapterDataChanged(adapter: Any?) {
        if (disposed() || adapter == null) return
        val current = session()
        val content = current?.content
        if (current == null || content == null) return
        val action = {
            safely {
                if (session() === current) content.onAdapterMutated(adapter, AllAppsMutationGate.DEFAULT_SOURCE)
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) action() else main.post(action)
    }

    /** 宿主创建适配器之后调用：确认它是面板视图树里挂载的适配器后再绑定。 */
    fun onAdapterCreated(view: Any?, adapter: Any?) {
        val current = session() ?: return
        if (adapter == null || current.content?.view !== view) return
        val content = current.content ?: return
        // 宿主 getAllAppAdapter 是每次新建适配器的工厂：等调用方同步 setAdapter 后，
        // 再确认它确实是面板 RecyclerView 上挂载的适配器，避免绑定到未显示的临时实例。
        main.post {
            if (session() !== current) return@post
            if (current.boundAdapter === adapter) return@post
            if (!content.isAdapterAttached(adapter)) return@post
            bindAdapter(current, adapter)
        }
    }

    /** 把适配器绑定到会话的内容页，条目点击经 [onEntryChosen] 转交会话。 */
    fun bindAdapter(current: ColorOsAllAppsEndpointSession, adapter: Any) {
        if (session() !== current || current.boundAdapter === adapter) return
        val content = current.content ?: return
        current.boundAdapter = adapter
        main.removeCallbacks(current.bindRetry)
        content.bindAdapter(adapter) { tool, execute ->
            safely { onEntryChosen(current, tool, execute) }
        }
    }

    /** 面板窗口真正显示后调用：以面板视图树里实际挂载的 RecyclerView 适配器为准再核对、绑定一次，
     * 确保 :ui 冷启动、重启或宿主重建适配器后的会话都绑定到可见适配器。 */
    fun bindOnWindowShown(current: ColorOsAllAppsEndpointSession) {
        val content = current.content
        val attached = runCatching { content?.existingAdapter() }.getOrNull()
        if (attached != null && attached !== current.boundAdapter) {
            bindAdapter(current, attached)
        }
        if (current.boundAdapter == null) {
            bindExistingAdapter(current)
            if (current.boundAdapter == null) {
                current.bindAttempt = 0
                main.postDelayed(current.bindRetry, SHOWN_BIND_RETRY_DELAY_MS)
            }
        } else {
            content?.onPanelShown()
        }
    }

    /** 主动通过 AllAppPanelView 的 adapter getter 取已存在的 adapter（含 :ui 进程重启后的会话）。 */
    private fun bindExistingAdapter(current: ColorOsAllAppsEndpointSession) {
        if (session() !== current || current.boundAdapter != null) return
        val content = current.content ?: return
        val adapter = runCatching { content.existingAdapter() }.getOrNull()
        if (adapter != null) bindAdapter(current, adapter)
    }

    /** 适配器创建可能晚于 prepare 且错过 hook：按递增间隔轮询 existingAdapter，直到绑定成功或次数用尽。 */
    fun bindFallback(current: ColorOsAllAppsEndpointSession) {
        if (session() !== current) return
        bindExistingAdapter(current)
        if (current.boundAdapter != null) return
        val attempt = current.bindAttempt
        val delayMs = AllAppsEndpointAdapterSchedule.fallbackDelayMs(attempt)
        if (delayMs == null) {
            log(
                Log.WARN,
                "ALL_APPS_BIND_FALLBACK_EXHAUSTED_PHASE_" + current.phase.name,
                null,
            )
            return
        }
        current.bindAttempt = attempt + 1
        main.postDelayed(current.bindRetry, delayMs)
    }

    private companion object {
        /** 窗口显示后仍未绑定适配器时，第一次补绑轮询的等待间隔。 */
        const val SHOWN_BIND_RETRY_DELAY_MS = 150L
    }
}

/**
 * 宿主原生侧栏状态变化的接入：判定是否拦截宿主对主面板状态的写入，并在原生面板确实显示时中止模块会话。
 *
 * 拦截与中止的条件、日志码的组成见 logic/AllAppsEndpointNativeState；本类只读取当前会话与主面板状态并输出日志。
 * 同一个状态名连续到达时只输出一次日志。
 *
 * @param session 读取当前会话；每次调用都取最新值。
 * @param disposed 端点是否已释放。
 * @param expectedState 读取结构解析给出的全部应用面板状态名。
 * @param log 输出日志码。
 * @param cancel 中止当前会话。
 */
internal class ColorOsAllAppsEndpointNativeState(
    private val session: () -> ColorOsAllAppsEndpointSession?,
    private val disposed: () -> Boolean,
    private val expectedState: () -> String?,
    private val log: (Int, String, Throwable?) -> Unit,
    private val cancel: () -> Unit,
) {
    private var lastNativeState: String? = null

    /** 是否拦截宿主对主面板状态的写入。 */
    fun shouldSuppress(state: String?): Boolean =
        AllAppsEndpointNativeState.shouldSuppress(
            state = state,
            sessionActive = !disposed() && session() != null,
            expected = expectedState,
        )

    /** 主面板状态的写入被拦截之后调用。 */
    fun onSuppressed(state: String?) {
        val current = session() ?: return
        log(
            Log.INFO,
            AllAppsEndpointNativeState.suppressedCode(state, current.phase, current.content?.nativeStateName()),
            null,
        )
    }

    /** 宿主主面板状态写入完成之后调用。 */
    fun onNativeState(state: String?) {
        val current = session()
        val expected = expectedState()
        val mainState = current?.content?.nativeStateName()
        val hostAttached = current?.content?.hostAttached() == true
        if (state != lastNativeState) {
            lastNativeState = state
            log(
                Log.INFO,
                AllAppsEndpointNativeState.observedCode(state, current?.phase, mainState, expected, hostAttached),
                null,
            )
        }
        if (current == null || state == null) return
        // 浮标显示：原生侧栏处于收起态。
        // 仍在等待能力/视图就绪（Loading）时，状态变化可能只是侧栏收起/转场的中间态：
        // 只记录，交给会话推进在期限内等待回到 FLOAT_BAR_SHOWING，不立刻中止会话。
        if (!AllAppsEndpointNativeState.cancelsSession(state, current.phase)) return
        // allAppsState 已在 hook 层被拦截（shouldSuppressNativeState）；仍到这里说明原生窗口真的
        // 显示了全部应用面板，不能当成隐藏态放行，也不让两套面板并存。
        log(
            Log.WARN,
            AllAppsEndpointNativeState.cancelCode(state, current.phase, mainState, expected, hostAttached),
            null,
        )
        cancel()
    }
}

/**
 * 更多面板的一次会话：从 PREPARE 被接受到终结之间，端点读写的全部状态。
 *
 * 只在主线程读写。会话里的延时动作与死亡通知都先确认「本会话仍是当前会话」才生效，
 * 迟到的看门狗或死亡通知因此不会中止之后的新会话。
 *
 * @param id 请求 id，回复时原样带回。
 * @param deadline 会话的期限（uptime 毫秒）；OPEN 时改为 OPEN 请求给出的期限。
 * @param reply 调用方的回复通道。
 * @param main 侧边栏进程的主线程 Handler；调用方的死亡通知在 Binder 线程到达，经它投递到主线程。
 * @param onAbandoned 本会话仍是当前会话时中止它；看门狗超时与调用方进程死亡时调用。
 * @param onBindRetry 为本会话再轮询一次已挂载的适配器。
 */
internal class ColorOsAllAppsEndpointSession(
    val id: String,
    var deadline: Long,
    val reply: Messenger,
    main: Handler,
    onAbandoned: (ColorOsAllAppsEndpointSession) -> Unit,
    onBindRetry: (ColorOsAllAppsEndpointSession) -> Unit,
) {
    var phase = AllAppsEndpointPhase.Loading
    var exitStarted = false

    /** 等面板背景收掉之后才执行的动作。 */
    var deferredTool: (() -> Unit)? = null

    /** 等待面板背景收掉的超时看门狗。 */
    val toolWatchdog = Runnable { onAbandoned(this) }

    /** 面板里的一次选择只允许执行一次的状态机。 */
    val handoff = AllAppsActionHandoff()

    var content: ColorOsAllAppsContent? = null

    /** 已绑定到内容页的宿主适配器。 */
    var boundAdapter: Any? = null

    var window: ColorOsAllAppsWindow? = null

    /** 已挂上调用方的死亡通知；终结时需要成对解除。 */
    var deathHooked = false

    /** 已安排的适配器补绑轮询次数。 */
    var bindAttempt = 0

    /** 是否已输出过等待视觉目标的日志；每次会话只输出一条。 */
    var waitedTargetLogged = false

    /** 上次记录的主面板状态名；状态变化时才输出日志。 */
    var lastSidebarState: String? = null

    val bindRetry = Runnable { onBindRetry(this) }

    /** 调用方进程的死亡通知；经主线程 Handler 投递后再中止会话。 */
    val death = IBinder.DeathRecipient { main.post { onAbandoned(this) } }
}
