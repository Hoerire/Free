package io.github.hoerire.free.bubble

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.notification.StatusBarNotification
import android.util.Log
import android.view.View
import io.github.hoerire.free.config.CallNotificationGuard
import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.runtime.ProcessConfiguration
import io.github.hoerire.free.logic.BubbleDuplicateWindow
import io.github.hoerire.free.logic.BubblePostRules
import io.github.hoerire.free.logic.BubblePostVerdict
import io.github.hoerire.free.logic.BubbleTimeoutPlan
import io.github.hoerire.free.logic.BubbleTimeoutRules
import io.github.libxposed.api.XposedModule
import java.util.concurrent.atomic.AtomicBoolean
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.logic.BubbleInstallRetryRules
import io.github.hoerire.free.logic.BubbleLandingRules

/**
 * 气泡通知的协调器：入口与编排。
 *
 * 对外入口只有三个：[start] 装配各个部分，[onPosted] 与 [onRemoved] 接收宿主转来的通知事件。
 * 协调器持有各部分共享的状态（设置快照、队列、窗口引用、屏幕状态），并实现 [BubbleCoordinatorAccess]；
 * 具体行为按职责分给协作类，协作类之间不互相引用，需要其它部分的状态或动作时经
 * [BubbleCoordinatorAccess] 回到协调器：
 * - [BubbleCoordinatorInstaller]：安装通知管线与「接管横幅」；
 * - [BubbleCoordinatorHead]：队首气泡的状态机，气泡视图的事件接线在 [BubbleCoordinatorViewCallbacks]，
 *   落点在 [BubbleCoordinatorLanding]；
 * - [BubbleCoordinatorStack] 与 [BubbleCoordinatorPreview]：堆叠与内容卡；
 * - [BubbleCoordinatorSuggestions]：即时建议的接收与入队；
 * - [BubbleCoordinatorCallWatch] 与 [BubbleCoordinatorForegroundWatch]：来电挂断检测与前台应用轮询；
 * - [BubbleCoordinatorSettingsSync]：设置变更与游戏模式开关变化的同步。
 *
 * 协调器不操作 WindowManager，也不拼 Intent：窗口装卸由 [BubbleWindowHost] 负责，
 * 打开条目由 [BubbleLauncher] 负责。协作类在共享状态之后构造，构造阶段不回读协调器。
 */
internal class BubbleCoordinator(
    private val module: XposedModule,
    private val context: Context,
    private val configuration: ProcessConfiguration,
) : BubblePipeline.Sink, BubbleCoordinatorAccess {
    override val handler = Handler(Looper.getMainLooper())
    private val started = AtomicBoolean(false)
    override val queue = BubbleQueue()
    override val placement = BubblePlacementStore(context)
    override val windows = BubbleWindowHost(::log)
    override val environment = BubbleEnvironmentGate(context)
    override val payloads = BubblePayloadFactory(context)
    private val launcher = BubbleLauncher(context) { code, throwable -> log(code, throwable) }

    @Volatile
    private var settings: BubbleSettings = BubbleSettings.INACTIVE
    private var cloneCatalog: CloneCatalogPublisher? = null
    private var ticker: StatusTickerController? = null
    private var suggestions: ImmediateSuggestionController? = null
    private var screenSuspended = false
    private var screenInteractive = true
    private val recentKeys = BubbleDuplicateWindow(SystemClock::elapsedRealtime)

    // 协作类在共享状态之后构造；协作类的构造阶段不回读协调器。
    private val viewCallbacks = BubbleCoordinatorViewCallbacks(this)
    private val landing = BubbleCoordinatorLanding(context, this)
    private val head = BubbleCoordinatorHead(context, this, viewCallbacks, landing)
    private val stack = BubbleCoordinatorStack(context, this)
    private val preview = BubbleCoordinatorPreview(context, this)
    private val suggestionIntake = BubbleCoordinatorSuggestions(context, this)
    private val callWatch = BubbleCoordinatorCallWatch(context, this)
    private val foregroundWatch = BubbleCoordinatorForegroundWatch(this)
    private val settingsSync = BubbleCoordinatorSettingsSync(context, handler, this)
    private val installer =
        BubbleCoordinatorInstaller(module, context, handler, this, { settings }, ::log)

    private val displayReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(receiverContext: Context?, intent: Intent?) {
                when (intent?.action) {
                    Intent.ACTION_SCREEN_OFF -> handler.post { onScreenOff() }
                    Intent.ACTION_SCREEN_ON -> handler.post { onScreenOn() }
                    Intent.ACTION_USER_PRESENT -> handler.post { onScreenOn() }
                    Intent.ACTION_USER_UNLOCKED -> handler.post { onScreenOn() }
                    Intent.ACTION_CLOSE_SYSTEM_DIALOGS ->
                        handler.post { preview.dismissPreview(animated = true) }
                }
            }
        }

    /** 装配：读取设置、注册屏幕事件、安装挂钩并启动各控制器；只执行一次。 */
    fun start(classLoader: ClassLoader) {
        if (!started.compareAndSet(false, true)) return
        settings = BubbleSettings.from(configuration.snapshot)
        screenInteractive = environment.isScreenInteractive()
        registerDisplayReceiver()
        // 设置实时生效：快照一变就重新计算保留的条目，并把不再符合设置的气泡收回。
        configuration.observe { next -> handler.post { settingsSync.applySettings(next) } }
        installer.installPipeline(classLoader)
        installer.installHeadsUp(classLoader)
        // 滚动通知：与气泡通知共用通知管线，但不受「应用范围」名单约束，所有应用都参与。
        StatusTickerController(context, module, { settings }, ::log).also { controller ->
            ticker = controller
            controller.install(classLoader)
        }
        // 分身目录由 SystemUI 进程自己发布（本进程持有 MANAGE_USERS），不依赖 system_server。
        cloneCatalog = CloneCatalogPublisher(context, ::log).also { it.start() }
        // 屏幕翻译：翻译服务要求调用方持有 AI_APP，只有 SystemUI 这类系统应用能代为启动。
        TranslationRelay(context).start()
        // 即时建议：手电筒、耳机、应用安装由控制器自己监听；剪贴板由 system_server 广播。
        suggestions = ImmediateSuggestionController(context, suggestionIntake.host)
            .also { it.start() }
        suggestionIntake.registerClipboardReceiver()
        suggestionIntake.registerFileSaveReceiver()
        settingsSync.registerGameModeObserver()
        log(
            if (settings.active) "BUBBLE_COORDINATOR_READY" else "BUBBLE_COORDINATOR_IDLE",
            null,
        )
    }

    // ---- 通知事件 -----------------------------------------------------------

    override fun onPosted(sbn: StatusBarNotification) {
        runCatching {
            val packageName = sbn.packageName ?: return
            if (BubblePostRules.isIgnoredSource(packageName, context.packageName)) return
            val notification = sbn.notification ?: return
            // 「来电通知」是独立选项：气泡通知与滚动通知都关闭时仍然要接管来电。
            val isCall = CallNotificationGuard.isCallNotification(notification)
            val callTakeover = settings.takeoverFullscreen && isCall
            // 身份只在按「应用范围」判定或建条目时读取。
            val identity =
                lazy(LazyThreadSafetyMode.NONE) { BubbleIdentity(packageName, sbn.userId, sbn.key) }
            // 接管哪些通道由 BubblePostRules 判定：来电接管是否适用、免打扰两项宿主读取按需求值。
            val verdict =
                BubblePostRules.decide(
                    bubbleActive = settings.active,
                    tickerActive = settings.statusScrollActive,
                    callTakeover = callTakeover,
                    eligible =
                        BubblePostRules.isBubbleEligible(
                            isCall = isCall,
                            takeoverFullscreen = settings.takeoverFullscreen,
                            isGroupSummary =
                                (notification.flags and android.app.Notification.FLAG_GROUP_SUMMARY) != 0,
                            isOngoing =
                                (notification.flags and android.app.Notification.FLAG_ONGOING_EVENT) != 0,
                        ),
                    takeoverApplies = { CallNotificationGuard.shouldTakeOver(context, packageName) },
                    acceptsBubble = { settings.accepts(identity.value) },
                    suppressionReason = {
                        environment.suppressionReason(packageName, sbn.userId, settings)
                    },
                )
            val wantsBubble: Boolean
            val wantsTicker: Boolean
            when (verdict) {
                BubblePostVerdict.Drop -> return
                is BubblePostVerdict.Suppressed -> {
                    log("BUBBLE_SKIP_" + verdict.reason + "_" + packageName, null)
                    return
                }
                is BubblePostVerdict.Handle -> {
                    wantsBubble = verdict.wantsBubble
                    wantsTicker = verdict.wantsTicker
                }
            }
            if (wantsBubble && recentKeys.isDuplicate(sbn.key)) return
            val payload = payloads.build(sbn)
            // 先建条目再决定是否滚动：跳过滚动必须复用 showPreview 的同一套运行期门禁。
            val item =
                if (wantsBubble) {
                    BubbleItem(
                        identity = identity.value,
                        payload = payload,
                        contentIntent = notification.contentIntent,
                        isCall = isCall,
                    )
                } else {
                    null
                }
            // 只有内容卡确实会展示时才不滚动，避免滚动通知和内容卡都不出现；
            // 新通知到达时会先收回旧内容卡再评估新内容卡（updateShownItem），旧内容卡不构成 EXISTING。
            val skipTickerForCard =
                item != null &&
                    BubblePreviewPolicy.shouldSkipStatusScroll(
                        bubbleEligible = wantsBubble,
                        previewActive = settings.previewActiveFor(item.suggestionId != null),
                        isCall = item.isCall,
                        noticeOnly = noticeOnlyFor(item),
                        hasContent = item.payload.hasContent,
                        previewExists = false,
                        stackOpen = windows.stack != null,
                        deviceLocked = deviceLocked(),
                        previewConsumed = !item.previewEligible,
                    )
            if (wantsTicker && !skipTickerForCard) {
                ticker?.onPosted(sbn, payload)
            } else if (wantsTicker) {
                log("STATUS_TICKER_SKIP_PREVIEW_CARD", null)
            }
            if (item == null) return
            queue.add(item)
            if (item.isCall) {
                // 诊断：来电通知气泡用的是头像还是应用图标（决定图标的绘制方式）。
                log(
                    "BUBBLE_CALL_ICON_" + (if (item.payload.iconIsApp) "app" else "avatar") +
                        "_" + packageName,
                    null,
                )
                callWatch.scheduleCallPoll()
            }
            foregroundWatch.syncForegroundPolling()
            head.showOrUpdate(item)
        }.onFailure { log("BUBBLE_POSTED_FAILED", it) }
    }

    override fun onRemoved(sbn: StatusBarNotification, reason: Int) {
        runCatching {
            val key = sbn.key ?: return
            // 用户清除、划掉或打开这条通知后，滚动通知不应继续显示它的内容。
            // 停止必须发生在队列判断之前：气泡通知关闭、只开启滚动通知时，这条通知从未进入气泡队列，
            // 按「queue.remove 命中才停止」处理会让这类通知的滚动一直持续。
            ticker?.stopFor(key)
            // 通话气泡：任何移除原因都收回（微信的通话通知不按常规生命周期移除）。
            val existing = queue.snapshot().firstOrNull { it.notificationKey == key }
            if (existing?.isCall != true && !BubbleRemovalPolicy.shouldDrop(reason)) return
            val headBefore = queue.head
            val removed = queue.remove(key) ?: return
            if (headBefore?.notificationKey != key) {
                updateChildren()
                return
            }
            head.showNextHead()
            log("BUBBLE_REMOVED_" + removed.packageName, null)
        }.onFailure { log("BUBBLE_REMOVED_FAILED", it) }
    }

    // ---- 屏幕事件 -----------------------------------------------------------

    /** 息屏：收回内容卡与堆叠；开启「锁屏或息屏」免打扰时一并收回气泡，通话气泡保留。 */
    private fun onScreenOff() {
        screenSuspended = true
        screenInteractive = false
        preview.dismissPreview(animated = true)
        stack.dismissStack()
        if (settings.skipLocked) {
            // 开启免打扰时息屏即收回：锁屏上不应保留浮层，新消息也已在 onPosted 中跳过。
            // 通话例外：响铃中的来电不能被清除。
            head.dismissAll(keepCalls = true)
            return
        }
        windows.bubble?.let { bubble ->
            // 关闭免打扰时气泡留在原位，点亮屏幕即可看到：停止计时并恢复可见。
            bubble.setStackExpanded(false)
            bubble.visibility = View.VISIBLE
            bubble.updateTimeout(
                BubbleTimeoutRules.NO_TIMEOUT_SECONDS,
                false,
                noticeOnly = noticeOnlyFor(queue.head),
            )
        }
    }

    /** 亮屏、解锁或用户出现：恢复屏幕状态并重新读取设置，再由队首状态机同步窗口。 */
    private fun onScreenOn() {
        screenInteractive = environment.isScreenInteractive()
        screenSuspended = false
        settings = BubbleSettings.from(configuration.snapshot)
        head.onScreenOn()
    }

    private fun registerDisplayReceiver() {
        runCatching {
            context.registerReceiver(
                displayReceiver,
                IntentFilter().apply {
                    addAction(Intent.ACTION_SCREEN_OFF)
                    addAction(Intent.ACTION_SCREEN_ON)
                    addAction(Intent.ACTION_USER_PRESENT)
                    addAction(Intent.ACTION_USER_UNLOCKED)
                    addAction(Intent.ACTION_CLOSE_SYSTEM_DIALOGS)
                },
                Context.RECEIVER_NOT_EXPORTED,
            )
        }.onFailure { log("BUBBLE_DISPLAY_RECEIVER_FAILED", it) }
    }

    // ---- 共享的判定与动作 -----------------------------------------------------

    override fun log(code: String, throwable: Throwable?) {
        // 走 ModuleLog：关闭诊断模式时不再逐条输出；安装阶段的成功项并入汇总，
        // 失败项照常带项目名与异常输出。运行期的事件日志只在诊断模式打开时出现。
        io.github.hoerire.free.log.ModuleLog.forward(
            if (throwable == null) Log.INFO else Log.WARN,
            code,
            throwable,
        )
    }

    /**
     * 条目的停留参数。
     *
     * 气泡通知与即时建议使用「气泡停留」里的设置；通话类通知与常驻建议不参与停留计时。
     * 规则见 [BubbleTimeoutRules.timeoutFor]，锁屏状态在轮到锁屏判定时才读取。
     */
    override fun timeoutFor(item: BubbleItem?): BubbleTimeoutPlan =
        BubbleTimeoutRules.timeoutFor(
            isCall = item?.isCall == true,
            keepsUntilDismissed = item?.keepsUntilDismissed == true,
            noticeOnly = noticeOnlyFor(item),
            deviceLocked = { deviceLocked() },
            screenInteractive = screenInteractive,
            autoDismiss = settings.autoDismiss,
            timeoutSeconds = settings.timeoutSeconds,
            dimOnTimeout = settings.dimOnTimeout,
            dismissOnTimeout = settings.dismissOnTimeout,
        )

    /**
     * 「只通知」是否作用于该条目。
     *
     * 「只通知」只作用于真正的气泡通知，[BubbleItem.suggestionId] 非空即即时建议；
     * 通话气泡必须可点、可接，同样不参与。规则见 [BubbleTimeoutRules.noticeOnly]。
     */
    override fun noticeOnlyFor(item: BubbleItem?): Boolean =
        BubbleTimeoutRules.noticeOnly(
            noticeOnlySetting = settings.noticeOnly,
            isSuggestion = item?.suggestionId != null,
            isCall = item?.isCall == true,
        )

    /** 打开条目：即时建议直接执行动作，通知条目经启动器拉起应用。 */
    override fun runItemAction(item: BubbleItem) {
        val direct = item.directAction
        if (direct != null) {
            runCatching { direct.invoke() }
                .onFailure { log("BUBBLE_SUGGESTION_ACTION_FAILED", it) }
            return
        }
        // 即时建议没有 contentIntent，动作缺失时不得用来源包名去启动系统。
        if (item.suggestionId != null) return
        // 只负责拉起应用；通知中心里的通知保持原厂行为（不在这里清除）。
        launcher.open(item)
    }

    // ---- 供协作类使用的状态与动作 ----------------------------------------------

    override val currentSettings: BubbleSettings get() = settings
    override val statusTicker: StatusTickerController? get() = ticker
    override val suggestionController: ImmediateSuggestionController? get() = suggestions
    override val isScreenSuspended: Boolean get() = screenSuspended
    override val isScreenInteractive: Boolean get() = screenInteractive
    override val isDismissing: Boolean get() = head.isDismissing
    override val isTransitioning: Boolean get() = head.isTransitioning

    override fun replaceSettings(next: BubbleSettings): BubbleSettings {
        val previous = settings
        settings = next
        return previous
    }

    override fun deviceLocked(): Boolean = environment.isLocked()

    /** 角标只在中心显示头像时出现；中心已经是应用图标时不重复显示。 */
    override fun payloadBadge(item: BubbleItem): Drawable? =
        if (item.payload.showAppBadge) item.payload.appIcon else null

    override fun showOrUpdate(item: BubbleItem) = head.showOrUpdate(item)
    override fun showNextHead() = head.showNextHead()
    override fun promoteInPlace(bubble: BubbleSurfaceView, next: BubbleItem) =
        head.promoteInPlace(bubble, next)
    override fun activateHead(burst: Boolean) = head.activateHead(burst)
    override fun dismissHeadBySwipe() = head.dismissHeadBySwipe()
    override fun dismissForBottomDrop() = head.dismissForBottomDrop()
    override fun onBubbleDismissing(bubble: BubbleSurfaceView) = head.onBubbleDismissing(bubble)
    override fun onBubbleDismissed(bubble: BubbleSurfaceView) = head.onBubbleDismissed(bubble)
    override fun dismissAll(keepCalls: Boolean) = head.dismissAll(keepCalls)
    override fun dismissSuggestionKey(key: String) = head.dismissSuggestionKey(key)
    override fun endCallBubbles(reason: String) = head.endCallBubbles(reason)
    override fun clearShownItem() = head.clearShownItem()
    override fun rememberPosition(bubble: BubbleSurfaceView) = landing.rememberPosition(bubble)
    override fun forgetRuntimePosition() = landing.forgetRuntimePosition()
    override fun retireShownHeadIfReplaced(): Boolean = head.retireShownHeadIfReplaced()
    override fun refreshShownHeadForSettings(previous: BubbleSettings, updated: BubbleSettings) =
        head.refreshShownHeadForSettings(previous, updated)

    override fun updateChildren() = stack.updateChildren()
    override fun expandStack() = stack.expandStack()
    override fun dismissStack() = stack.dismissStack()
    override fun showPreview() = preview.showPreview()
    override fun dismissPreview(animated: Boolean) = preview.dismissPreview(animated)
    override fun syncForegroundPolling() = foregroundWatch.syncForegroundPolling()
}

/**
 * 协作类访问协调器的唯一入口：共享状态与队首动作。
 *
 * [BubbleCoordinator] 的各协作类之间不互相引用，需要其它部分的状态或动作时一律经本接口回到协调器，
 * 由协调器转交给对应的协作类。阶段位、退场中的窗口与正在展示的条目只在队首状态机
 * （[BubbleCoordinatorHead]）内改动：其它协作类只能读取结论（[isDismissing]、[isTransitioning]），
 * 或者通过动作触发状态转移。
 */
internal interface BubbleCoordinatorAccess {
    /** 主线程 Handler；协作类的延迟任务都经它投递。 */
    val handler: Handler

    /** 协调器的设置快照；每次读取都取最新值。 */
    val currentSettings: BubbleSettings

    val queue: BubbleQueue

    val windows: BubbleWindowHost

    val environment: BubbleEnvironmentGate

    val payloads: BubblePayloadFactory

    val placement: BubblePlacementStore

    /** 滚动通知的控制器；尚未安装时为 null。 */
    val statusTicker: StatusTickerController?

    /** 即时建议的控制器；尚未启动时为 null。 */
    val suggestionController: ImmediateSuggestionController?

    /** 屏幕是否处于息屏暂停状态。 */
    val isScreenSuspended: Boolean

    /** 屏幕是否处于可交互状态。 */
    val isScreenInteractive: Boolean

    /** 队首状态机是否处于退场阶段：退场期间不展示内容卡，也不更新气泡内容。 */
    val isDismissing: Boolean

    /** 是否有气泡窗口正在退场。 */
    val isTransitioning: Boolean

    fun log(code: String, throwable: Throwable?)

    /** 用 [next] 替换设置快照，返回替换前的设置。 */
    fun replaceSettings(next: BubbleSettings): BubbleSettings

    /** 设备是否处于锁屏状态。 */
    fun deviceLocked(): Boolean

    /** 「只通知」是否作用于该条目。 */
    fun noticeOnlyFor(item: BubbleItem?): Boolean

    /** 条目的停留参数。 */
    fun timeoutFor(item: BubbleItem?): BubbleTimeoutPlan

    /** 条目的应用角标；中心图标已经是应用图标时为 null。 */
    fun payloadBadge(item: BubbleItem): Drawable?

    /** 打开条目：即时建议直接执行动作，通知条目经启动器拉起应用。 */
    fun runItemAction(item: BubbleItem)

    // ---- 队首气泡 -------------------------------------------------------------------------

    /** 条目入队后的展示：没有气泡窗口时新建，已有气泡窗口时原地更新内容。 */
    fun showOrUpdate(item: BubbleItem)

    /** 队首已经被移除：按新队首同步气泡窗口。 */
    fun showNextHead()

    /** 队首离开后由下一条顶替：在当前气泡上原地更换内容。 */
    fun promoteInPlace(bubble: BubbleSurfaceView, next: BubbleItem)

    /** 点开队首。 */
    fun activateHead(burst: Boolean)

    /** 用户下甩划掉队首。 */
    fun dismissHeadBySwipe()

    /** 下甩到底：清空队列。 */
    fun dismissForBottomDrop()

    /** 视图开始自发收起。 */
    fun onBubbleDismissing(bubble: BubbleSurfaceView)

    /** 视图收起完成。 */
    fun onBubbleDismissed(bubble: BubbleSurfaceView)

    /** 收回全部气泡；[keepCalls] 为真时保留通话气泡。 */
    fun dismissAll(keepCalls: Boolean)

    /** 即时建议被控制器收回：按 key 移除条目。 */
    fun dismissSuggestionKey(key: String)

    /** 挂断：移除队列里的全部通话条目。 */
    fun endCallBubbles(reason: String)

    /** 队列已经为空：清掉正在展示的条目。 */
    fun clearShownItem()

    /** 记录气泡当前的浮动位置，作为下一条气泡的落点。 */
    fun rememberPosition(bubble: BubbleSurfaceView)

    /** 屏幕方向切换后旧方向的运行位置作废。 */
    fun forgetRuntimePosition()

    /** 设置变更后队首已经不是正在展示的条目时收起当前气泡；返回是否进入退场。 */
    fun retireShownHeadIfReplaced(): Boolean

    /** 设置变更后队首没有变化：当前气泡按新设置刷新。 */
    fun refreshShownHeadForSettings(previous: BubbleSettings, updated: BubbleSettings)

    // ---- 堆叠、内容卡与轮询 ---------------------------------------------------------------

    /** 堆叠里的气泡数量超过一个时，在气泡上显示堆叠计数。 */
    fun updateChildren()

    /** 展开堆叠。 */
    fun expandStack()

    /** 模块侧主动收起堆叠。 */
    fun dismissStack()

    /** 展示内容卡。 */
    fun showPreview()

    /** 收回内容卡。 */
    fun dismissPreview(animated: Boolean)

    /** 按队列里是否有通知气泡启动或停止前台轮询。 */
    fun syncForegroundPolling()
}

/**
 * 气泡通知挂钩的安装：通知管线与「接管横幅」。
 *
 * 两项按同一口径重试：插件类加载器可能晚于 Application.onCreate 就绪，类加载的瞬时失败若不重试，
 * 通知管线或通知横幅接管会静默缺失到进程重启。安装成功的项不重复安装；重试决策见
 * [BubbleInstallRetryRules]。
 *
 * @param module libxposed 模块实例，挂钩经它安装。
 * @param context 被注入进程（SystemUI）的上下文。
 * @param handler 主线程 Handler；重试经它投递。
 * @param sink 通知事件的接收方；通知管线把宿主回调投递到主线程后转交给它。
 * @param settings 协调器的设置快照；每次读取都取最新值。
 * @param log 日志出口。
 */
internal class BubbleCoordinatorInstaller(
    private val module: XposedModule,
    private val context: Context,
    private val handler: Handler,
    private val sink: BubblePipeline.Sink,
    private val settings: () -> BubbleSettings,
    private val log: (code: String, throwable: Throwable?) -> Unit,
) {
    private var pipelineInstalled = false
    private var pipelineAttempts = 0
    private var headsUpGate: BubbleHeadsUpGate? = null
    private var headsUpAttempts = 0

    /** 安装通知管线；一个挂钩都没有装上时重试，超过 [BubbleInstallRetryRules.MAX_RETRIES] 次后放弃。 */
    fun installPipeline(classLoader: ClassLoader) {
        if (pipelineInstalled) return
        val count = runCatching {
            BubblePipeline(module, handler, log).install(classLoader, sink)
        }.getOrDefault(0)
        val step = BubbleInstallRetryRules.next(count, pipelineAttempts)
        when (step.action) {
            BubbleInstallRetryRules.Action.INSTALLED -> pipelineInstalled = true
            BubbleInstallRetryRules.Action.GIVE_UP -> log("BUBBLE_PIPELINE_UNAVAILABLE", null)
            BubbleInstallRetryRules.Action.RETRY -> {
                pipelineAttempts = step.retries
                handler.postDelayed({ installPipeline(classLoader) }, step.delayMs)
            }
        }
    }

    /** 安装「接管横幅」；一个挂钩都没有装上时按 [installPipeline] 的口径重试。 */
    fun installHeadsUp(classLoader: ClassLoader) {
        if (headsUpGate != null) return
        val gate = BubbleHeadsUpGate(module, context, settings, log)
        val count = gate.install(classLoader)
        val step = BubbleInstallRetryRules.next(count, headsUpAttempts)
        when (step.action) {
            BubbleInstallRetryRules.Action.INSTALLED -> headsUpGate = gate
            BubbleInstallRetryRules.Action.GIVE_UP -> log("BUBBLE_HEADSUP_UNAVAILABLE", null)
            BubbleInstallRetryRules.Action.RETRY -> {
                headsUpAttempts = step.retries
                handler.postDelayed({ installHeadsUp(classLoader) }, step.delayMs)
            }
        }
    }
}

/**
 * 气泡视图的事件接线：把 [BubbleSurfaceView] 的点击、滑动、拖动、位置与屏幕方向变化
 * 接到队首状态机、堆叠与内容卡。
 *
 * 回调只在视图仍然是当前的气泡窗口时生效，已经被替换或卸下的旧视图不得再改动状态。
 * 视图自身的到点收起由 [BubbleSurfaceView] 执行，这里只提供到点校验与收起通知的接线。
 *
 * @param access 协调器提供的共享状态与动作入口。
 */
internal class BubbleCoordinatorViewCallbacks(private val access: BubbleCoordinatorAccess) {
    private val queue: BubbleQueue get() = access.queue
    private val windows: BubbleWindowHost get() = access.windows
    private val handler: Handler get() = access.handler
    private val settings: BubbleSettings get() = access.currentSettings
    private val placement: BubblePlacementStore get() = access.placement

    /** 挂上气泡视图的全部回调。 */
    fun wire(bubble: BubbleSurfaceView) {
        // 「只通知」模式下到点必须照常生效：该气泡既不接收触摸也无法拖动，一旦错过到点就再也无法收回，
        // 因此校验只看「屏幕是否可用」。这里按队首实时求值，设置中途切换也能跟上。
        bubble.setAutoDismissValidator {
            BubbleTimeoutRules.autoDismissAllowed(
                autoDismiss = settings.autoDismiss,
                headNoticeOnly = access.noticeOnlyFor(queue.head),
                screenSuspended = access.isScreenSuspended,
            )
        }
        bubble.setOnClickAction {
            if (windows.bubble !== bubble) return@setOnClickAction
            // 存在多个气泡时，点按先原地展开堆叠供用户选择；只有一个时直接打开。
            if (queue.size > 1) access.expandStack() else access.activateHead(burst = true)
        }
        bubble.setOnSwipeListener { up ->
            if (windows.bubble !== bubble) return@setOnSwipeListener
            if (up) {
                access.expandStack()
            } else {
                access.dismissHeadBySwipe()
            }
        }
        bubble.setOnLongPressAction {
            if (windows.bubble === bubble) access.expandStack()
        }
        bubble.setOnExpandGestureAction {
            if (windows.bubble === bubble) access.expandStack()
        }
        bubble.setOnDismissingAction { access.onBubbleDismissing(bubble) }
        bubble.setOnDismissedAction { access.onBubbleDismissed(bubble) }
        bubble.setOnPositionChangedListener { isLandscapeNow, x, y, dock ->
            // 只有浮动位置才作为下一条气泡的落点；贴边收起、拖到边缘不覆盖它。
            if (dock == 0) {
                // 回调里的 x、y 是百分比，只能写入落点存储；运行位置必须是像素，
                // 统一从 getWindowBounds() 取，不得把百分比当作像素使用。
                placement.persist(isLandscapeNow, x, y)
                access.rememberPosition(bubble)
            }
            if (windows.bubble === bubble &&
                BubblePreviewPolicy.shouldReplayWhenDocked(
                    edgeOnly = settings.previewEdgeOnly,
                    docked = dock != 0,
                    previewVisible = windows.preview != null,
                    previewEligible = queue.head?.previewEligible == true,
                )
            ) {
                // 「贴边浮层」只在气泡进入贴边时补弹内容卡；离开贴边不收回正在展示的内容卡。
                access.showPreview()
            }
        }
        bubble.setOnDragStartedAction {
            access.dismissStack()
            bubble.setStackExpanded(false)
            bubble.visibility = View.VISIBLE
            access.dismissPreview(animated = true)
        }
        bubble.setOnBottomDismissAction { access.dismissForBottomDrop() }
        bubble.setOnConfigurationChangedAction {
            // 旧方向的运行位置作废：新方向读取落点存储里的默认位置。
            access.forgetRuntimePosition()
            val current = queue.head
            access.dismissPreview(animated = false)
            if (current != null && windows.bubble === bubble && !access.isScreenSuspended &&
                !access.isTransitioning
            ) {
                handler.postDelayed({
                    if (windows.bubble === bubble && queue.head?.identity == current.identity &&
                        windows.preview == null
                    ) {
                        access.showPreview()
                    }
                }, ROTATE_PREVIEW_DELAY_MS)
            }
        }
        bubble.setOnLayoutChangedAction {
            windows.preview?.let { preview ->
                if (windows.bubble === bubble) {
                    runCatching { preview.updateAnchor(bubble.previewAnchorBounds()) }
                }
            }
        }
    }

    private companion object {
        /** 屏幕方向切换后到重新尝试展示内容卡的延迟。 */
        const val ROTATE_PREVIEW_DELAY_MS = 110L
    }
}

/**
 * 气泡落点：新气泡出现位置的判定与运行位置的记录。
 *
 * 上一条气泡的浮动位置作为下一条气泡的落点，同一屏幕方向下直接复用；贴边状态不参与，
 * 没有可用的运行位置时读取落点存储里的默认位置。判定规则见 [BubbleLandingRules]。
 *
 * @param access 协调器提供的共享状态与动作入口。
 */
internal class BubbleCoordinatorLanding(
    private val context: Context,
    private val access: BubbleCoordinatorAccess,
) {
    private var runtimeX = 0
    private var runtimeY = 0
    private var runtimeDock = 0
    private var runtimeLandscape = false
    private var hasRuntimePosition = false

    private val placement: BubblePlacementStore get() = access.placement

    /**
     * 摆放新气泡。
     *
     * 「只通知」模式下强制浮动、不吸附边缘：贴边气泡在 show() 里不计时，
     * 而该气泡既不能点击也不能拖动，贴边后会成为无法收回的残留。
     */
    fun placeBubble(bubble: BubbleSurfaceView, item: BubbleItem) {
        val noticeOnly = access.noticeOnlyFor(item)
        val landscape = isLandscape()
        val landing =
            BubbleLandingRules.landing(
                hasRuntimePosition = hasRuntimePosition,
                sameOrientation = runtimeLandscape == landscape,
                freePositionRequired = item.suggestionId != null,
                noticeOnly = noticeOnly,
                runtimeX = runtimeX,
                runtimeY = runtimeY,
                runtimeDock = runtimeDock,
                persistedX = { placement.positionX(landscape) },
                persistedY = { placement.positionY(landscape) },
                persistedDock = { placement.dockEdge(landscape) },
            )
        if (landing.fromRuntime) {
            bubble.applyRuntimePosition(landing.x, landing.y, landing.dock)
        } else {
            bubble.applyPersistedPosition(landing.x, landing.y, landing.dock)
        }
    }

    /** 记录气泡当前的浮动位置，作为下一条气泡的落点。 */
    fun rememberPosition(bubble: BubbleSurfaceView) {
        // 贴边状态不参与「下一条气泡出现在哪里」，保留上一次的浮动坐标。
        if (bubble.isDocked()) return
        val bounds = runCatching { bubble.getWindowBounds() }.getOrNull() ?: return
        runtimeX = bounds.left
        runtimeY = bounds.top
        runtimeDock = bubble.getDockEdge()
        runtimeLandscape = isLandscape()
        hasRuntimePosition = true
    }

    /** 屏幕方向切换后旧方向的运行位置作废。 */
    fun forgetRuntimePosition() {
        hasRuntimePosition = false
    }

    private fun isLandscape(): Boolean =
        context.resources.configuration.orientation ==
            android.content.res.Configuration.ORIENTATION_LANDSCAPE
}
