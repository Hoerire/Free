package io.github.hoerire.free.bubble

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.service.notification.StatusBarNotification
import android.util.Log
import android.view.View
import io.github.hoerire.free.config.CallNotificationGuard
import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.runtime.ProcessConfiguration
import io.github.libxposed.api.XposedModule
import java.util.concurrent.atomic.AtomicBoolean
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.config.KnownPackages

/**
 * 气泡通知的状态机。
 *
 * 仅负责「何时应有什么」：队列中谁是队首、当前应显示气泡还是内容卡、点开之后轮到哪个条目。
 * 通知监听、窗口装卸、启动应用分别由 [BubblePipeline]、[BubbleWindowHost]、[BubbleLauncher]
 * 负责；这里不碰 WindowManager，也不拼 Intent。
 *
 * 状态只有一个 [Phase] 字段位，而不是原实现的三个可空引用互相判断；窗口转移期间统一进
 * [Phase.Dismissing]，此时任何异步回调都拿不到“半开”的窗口。
 */
internal class BubbleCoordinator(
    private val module: XposedModule,
    private val context: Context,
    private val configuration: ProcessConfiguration,
) : BubblePipeline.Sink {
    private enum class Phase {
        Idle,
        Shown,
        Dismissing,
    }

    private val handler = Handler(Looper.getMainLooper())
    private val started = AtomicBoolean(false)
    private val queue = BubbleQueue()
    private val placement = BubblePlacementStore(context)
    private val windows = BubbleWindowHost(::log)
    private val environment = BubbleEnvironmentGate(context)
    private val payloads = BubblePayloadFactory(context)
    private val launcher = BubbleLauncher(context) { code, throwable -> log(code, throwable) }

    @Volatile
    private var settings: BubbleSettings = BubbleSettings.INACTIVE
    private var headsUpGate: BubbleHeadsUpGate? = null
    private var cloneCatalog: CloneCatalogPublisher? = null
    private var statusTicker: StatusTickerController? = null
    private var suggestions: ImmediateSuggestionController? = null
    private var phase = Phase.Idle
    private var shownItem: BubbleItem? = null
    private var transitioning: BubbleSurfaceView? = null
    /**
     * 视图自发收起（到点/下甩到底）开始时记录的身份与当时队列。
     *
     * 退场动画期间新条目只入队；收起完成按身份移除被收起条目，不能盲目扣队首——
     * 新条目入队即队首，扣队首会吃掉新通知（其横幅已被接管抑制，造成双丢）。
     * 当时已在队列的旧条目按顶替规则关闭首次内容卡，动画期间新到达的条目不受影响。
     */
    private var selfDismissKey: String? = null
    private var selfDismissQueueKeys: Set<String> = emptySet()
    /**
     * 宿主主动收起的堆叠视图：其迟到收起回调只恢复气泡可见性。
     * 收起后队列可能已入队新条目，再走 consumeAfterInteraction/promoteInPlace
     * 会消费新条目的首次内容卡资格。有界保留，防止回调丢失时泄漏视图引用。
     */
    private val hostDismissedStacks = ArrayDeque<BubbleStackOverlay>()
    private var screenSuspended = false
    private var screenInteractive = true
    private var pipelineInstalled = false
    private var pipelineAttempts = 0
    private var headsUpAttempts = 0

    // ---- 通话结束检测 ---------------------------------------------------------
    // 微信挂断后不会撤销 voip 通知（实测 id 一直 ONGOING|INSISTENT、category=call），
    // 只靠通知移除会让气泡永远留着。通话期间 AudioManager.mode 是 IN_COMMUNICATION，
    // 挂断回到 NORMAL；连续两次采样都是 NORMAL 即收回来电通知气泡。
    private val audioManager by lazy {
        context.getSystemService(Context.AUDIO_SERVICE) as? android.media.AudioManager
    }
    private var callPollScheduled = false
    private var callAudioActive = false
    private var callAudioIdleTicks = 0
    private val callPollAction = Runnable { pollCallAudio() }

    /** 最近一次气泡落点：方向切换时复用同方向的运行位置。 */
    private var runtimeX = 0
    private var runtimeY = 0
    private var runtimeDock = 0
    private var runtimeLandscape = false
    private var hasRuntimePosition = false

    private val recentKeys = LinkedHashMap<String, Long>()
    private val anchorTick =
        object : Runnable {
            override fun run() {
                val preview = windows.preview ?: return
                val bubble = windows.bubble ?: return
                if (!bubble.isAttached()) return
                runCatching { preview.updateAnchor(bubble.previewAnchorBounds()) }
                handler.postDelayed(this, ANCHOR_TICK_MS)
            }
        }

    private val displayReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(receiverContext: Context?, intent: Intent?) {
                when (intent?.action) {
                    Intent.ACTION_SCREEN_OFF -> handler.post { onScreenOff() }
                    Intent.ACTION_SCREEN_ON -> handler.post { onScreenOn() }
                    Intent.ACTION_USER_PRESENT -> handler.post { onScreenOn() }
                    Intent.ACTION_USER_UNLOCKED -> handler.post { onScreenOn() }
                    Intent.ACTION_CLOSE_SYSTEM_DIALOGS ->
                        handler.post { dismissPreview(animated = true) }
                }
            }
        }

    fun start(classLoader: ClassLoader) {
        if (!started.compareAndSet(false, true)) return
        settings = BubbleSettings.from(configuration.snapshot)
        screenInteractive = isScreenInteractive()
        registerDisplayReceiver()
                // 设置实时生效：快照一变就重算允许集合，并把已不合法的气泡收回。
        configuration.observe { next -> handler.post { applySettings(next) } }
        installPipeline(classLoader)
        installHeadsUp(classLoader)
        // 状态栏滚动：与气泡共用通知管线，但不看气泡白名单，所有应用都滚。
        StatusTickerController(context, module, { settings }, ::log).also { ticker ->
            statusTicker = ticker
            ticker.install(classLoader)
        }
        // 分身目录由 SystemUI 进程自己发布（本进程持有 MANAGE_USERS），不依赖 system_server。
        cloneCatalog = CloneCatalogPublisher(context, ::log).also { it.start() }
        // 屏幕翻译：翻译服务要求调用方持有 AI_APP，只有 SystemUI 这类系统应用能代启。
        TranslationRelay(context).start()
        // 即时建议：手电筒/耳机/应用安装由控制器自己监听；剪贴板由 system_server 广播。
        suggestions = ImmediateSuggestionController(context, suggestionHost).also { it.start() }
        registerClipboardReceiver()
        registerFileSaveReceiver()
        registerGameModeObserver()
        log(
            if (settings.active) "BUBBLE_COORDINATOR_READY" else "BUBBLE_COORDINATOR_IDLE",
            null,
        )
    }

    // ---- 管线 / 横幅 ---------------------------------------------------------

    private fun installPipeline(classLoader: ClassLoader) {
        if (pipelineInstalled) return
        val count = runCatching {
            BubblePipeline(module, handler, ::log).install(classLoader, this)
        }.getOrDefault(0)
        if (count > 0) {
            pipelineInstalled = true
            return
        }
        if (pipelineAttempts >= MAX_INSTALL_ATTEMPTS) {
            log("BUBBLE_PIPELINE_UNAVAILABLE", null)
            return
        }
        pipelineAttempts++
        handler.postDelayed({ installPipeline(classLoader) }, INSTALL_RETRY_MS)
    }

    private fun installHeadsUp(classLoader: ClassLoader) {
        if (headsUpGate != null) return
        val gate = BubbleHeadsUpGate(module, context, { settings }, ::log)
        val count = gate.install(classLoader)
        if (count > 0) {
            headsUpGate = gate
            return
        }
        // 与 installPipeline 同口径重试：插件类加载器可能晚于 Application.onCreate，
        // 类加载瞬时失败若不重试，横幅抑制会静默缺失到进程重启。
        if (headsUpAttempts >= MAX_INSTALL_ATTEMPTS) {
            log("BUBBLE_HEADSUP_UNAVAILABLE", null)
            return
        }
        headsUpAttempts++
        handler.postDelayed({ installHeadsUp(classLoader) }, INSTALL_RETRY_MS)
    }

    // ---- 通知事件 -----------------------------------------------------------

    override fun onPosted(sbn: StatusBarNotification) {
        runCatching {
            val packageName = sbn.packageName ?: return
            if (isIgnoredPackage(packageName)) return
            val notification = sbn.notification ?: return
            // 「来电通知」是独立选项：气泡/滚动都关掉时仍然要接管来电。
            val isCall = CallNotificationGuard.isCallNotification(notification)
            val callTakeover = settings.takeoverFullscreen && isCall
            // 气泡关掉、只剩状态栏滚动（或只接管来电）时也要继续收通知。
            if (!settings.active && !settings.statusScrollActive && !callTakeover) return
            if (!isBubbleEligible(notification)) return
            val identity = BubbleIdentity(packageName, sbn.userId, sbn.key)
            // 「接管全屏」不受应用范围约束：被拦下的全屏通知（来电/邀请等）一律用气泡呈现，
            // 否则没进白名单的应用会只剩响铃、屏幕上没有任何提示。
            val fullscreenTakeover =
                callTakeover && CallNotificationGuard.shouldTakeOver(context, packageName)
            val wantsBubble =
                (settings.active && settings.accepts(identity)) || fullscreenTakeover
            // 状态栏滚动是独立开关：所有应用都滚，不再受「应用范围」名单限制。
            val wantsTicker = settings.statusScrollActive
            if (!wantsBubble && !wantsTicker) return
            // 来电接管是独立选项：前台风控/游戏/免打扰都不能把它压掉，否则拦了全屏只剩响铃。
            if (!callTakeover) {
                environment.suppressionReason(packageName, sbn.userId, settings)?.let { reason ->
                    log("BUBBLE_SKIP_" + reason + "_" + packageName, null)
                    return
                }
            }
            if (wantsBubble && isDuplicate(sbn.key)) return
            val payload = payloads.build(sbn)
            // 先建条目再决定滚动：跳过滚动必须复用 showPreview 的同一套运行期门禁。
            val item =
                if (wantsBubble) {
                    BubbleItem(
                        identity = identity,
                        payload = payload,
                        contentIntent = notification.contentIntent,
                        isCall = isCall,
                    )
                } else {
                    null
                }
            // 仅当内容卡确实会展示时才抑制状态栏滚动，避免滚动和内容卡都不出现；
            // 新通知到达会先收掉旧内容卡再评估新卡（updateShownItem），旧卡不构成 EXISTING。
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
                statusTicker?.onPosted(sbn, payload)
            } else if (wantsTicker) {
                log("STATUS_TICKER_SKIP_PREVIEW_CARD", null)
            }
            if (item == null) return
            queue.add(item)
            if (item.isCall) {
                // 诊断：来电通知气泡用的是头像还是应用图标（决定图标怎么画）。
                log(
                    "BUBBLE_CALL_ICON_" + (if (item.payload.iconIsApp) "app" else "avatar") +
                        "_" + packageName,
                    null,
                )
                scheduleCallPoll()
            }
            syncForegroundPolling()
            if (windows.bubble == null && transitioning == null) {
                showHead()
            } else {
                updateShownItem(item)
            }
        }.onFailure { log("BUBBLE_POSTED_FAILED", it) }
    }

    override fun onRemoved(sbn: StatusBarNotification, reason: Int) {
        runCatching {
            val key = sbn.key ?: return
            // 用户点掉/划掉/打开这条通知后，状态栏不应该继续滚它的内容。
            // 停止必须发生在队列判断之前：气泡关闭、只开滚动时这条通知从没进过气泡队列，
            // 若按「queue.remove 命中才停止」处理，这类通知的滚动会一直转下去。
            statusTicker?.stopFor(key)
            // 通话气泡：任何移除原因都收（微信的通话通知生命周期不按常规走）。
            val existing = queue.snapshot().firstOrNull { it.notificationKey == key }
            if (existing?.isCall != true && !BubbleRemovalPolicy.shouldDrop(reason)) return
            val headBefore = queue.head
            val removed = queue.remove(key) ?: return
            if (headBefore?.notificationKey != key) {
                updateChildren()
                return
            }
            dismissPreview(animated = false)
            val next = queue.head
            BubblePreviewPolicy.suppressOnPromotion(next)
            val current = windows.bubble
            when {
                current != null && current.isAttached() && transitioning == null && next != null ->
                    promoteInPlace(current, next)
                current != null && transitioning == null -> {
                    transitioning = current
                    rememberPosition(current)
                    current.dismiss()
                    handler.postDelayed({
                        if (transitioning === current) transitioning = null
                        windows.forgetBubble(current)
                        // 视图自发收起可能已置 Dismissing：接管收起后必须复位，showHead 才放行。
                        phase = Phase.Idle
                        showHead()
                    }, TRANSITION_DELAY_MS)
                }
                current == null -> showHead()
            }
            log("BUBBLE_REMOVED_" + removed.packageName, null)
        }.onFailure { log("BUBBLE_REMOVED_FAILED", it) }
    }

    // ---- 气泡 -----------------------------------------------------------------

    private fun showHead() {
        if (phase == Phase.Dismissing) return
        if (windows.bubble != null || transitioning != null) return
        val item = queue.head ?: return
        val bubble = BubbleSurfaceView(context, BubbleAppearance(settings, placement))
        val landscape = isLandscape()
        // 只通知模式下强制浮动、且不吸附边缘：贴边气泡在 show() 里不计时，
        // 而用户既无法点击也无法拖动，会成为无法收回的残留。
        val noticeOnly = noticeOnlyFor(item)
        // 即时建议是临时气泡：永远按自由位置出现、不吸附边缘。
        // 否则会继承上一条气泡记录的贴边落点，一出现即贴边；贴边表示「用户停在此处」，
        // 按设计不参与自动收起，最终建议气泡长期滞留且不计入「气泡停留」。
        val suggestionFree = item.suggestionId != null
        val useRuntime = hasRuntimePosition && runtimeLandscape == landscape &&
            !(suggestionFree && runtimeDock != 0)
        if (useRuntime) {
            bubble.applyRuntimePosition(runtimeX, runtimeY, if (noticeOnly) 0 else runtimeDock)
        } else {
            bubble.applyPersistedPosition(
                placement.positionX(landscape),
                placement.positionY(landscape),
                if (noticeOnly || suggestionFree) 0 else placement.dockEdge(landscape),
            )
        }
        bubble.setIcon(item.payload.icon)
        bubble.setAppBadge(payloadBadge(item))
        // 建议/只通知气泡不参与吸附：拖到边缘也保持自由位置。
        applyItemPolicy(bubble, item)
                // 只通知模式下到点必须照常生效：该气泡既不接收触摸也无法拖动，
        // 一旦错过到点就再也无法收回，因此校验只看「屏幕是否可用」。
        // 这里按队首实时求值，设置中途切换也能跟上。
        bubble.setAutoDismissValidator {
            (settings.autoDismiss || noticeOnlyFor(queue.head)) && !screenSuspended
        }
        bubble.setOnClickAction {
            if (windows.bubble !== bubble) return@setOnClickAction
            // 存在多个气泡时，点按先原地展开列表供用户选择；仅有一个时直接打开。
            if (queue.size > 1) expandStack() else activateHead(burst = true)
        }
        bubble.setOnSwipeListener { up ->
            if (windows.bubble !== bubble) return@setOnSwipeListener
            if (up) {
                expandStack()
            } else {
                dismissHeadBySwipe()
            }
        }
        bubble.setOnLongPressAction {
            if (windows.bubble === bubble) expandStack()
        }
        bubble.setOnExpandGestureAction {
            if (windows.bubble === bubble) expandStack()
        }
        bubble.setOnDismissingAction { onBubbleDismissing(bubble) }
        bubble.setOnDismissedAction { onBubbleDismissed(bubble) }
        bubble.setOnPositionChangedListener { isLandscapeNow, x, y, dock ->
            // 只有浮动位置才作为下一条气泡的落点；贴边收起/拖到边缘不覆盖它。
            if (dock == 0) {
                // 注意：回调里的 x/y 是**百分比**，只能给 placement；运行时落点
                // 必须为像素，统一从 getWindowBounds() 取，不得把百分比当像素使用。
                placement.persist(isLandscapeNow, x, y)
                rememberPosition(bubble)
            }
            if (windows.bubble === bubble &&
                BubblePreviewPolicy.shouldReplayWhenDocked(
                    edgeOnly = settings.previewEdgeOnly,
                    docked = dock != 0,
                    previewVisible = windows.preview != null,
                    previewEligible = queue.head?.previewEligible == true,
                )
            ) {
                // 贴边浮层只在气泡进入贴边时补弹内容卡；离开贴边不收回正在展示的内容卡。
                showPreview()
            }
        }
        bubble.setOnDragStartedAction {
            dismissStack()
            bubble.setStackExpanded(false)
            bubble.visibility = View.VISIBLE
            dismissPreview(animated = true)
        }
        bubble.setOnBottomDismissAction { dismissForBottomDrop() }
        bubble.setOnConfigurationChangedAction {
            // 旧方向的运行位置作废：新方向应该读编辑器里的默认落点。
            hasRuntimePosition = false
            val current = queue.head
            dismissPreview(animated = false)
            if (current != null && windows.bubble === bubble && !screenSuspended &&
                transitioning == null
            ) {
                handler.postDelayed({
                    if (windows.bubble === bubble && queue.head?.identity == current.identity &&
                        windows.preview == null
                    ) {
                        showPreview()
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
        val timeout = timeoutFor(item)
        if (!windows.showBubble(
                bubble,
                timeout.seconds,
                timeout.dim,
                timeout.dismiss,
                timeout.notice,
            )
        ) {
            log("BUBBLE_SHOW_REJECTED_" + item.packageName, bubble.getShowError())
            if (screenSuspended || !isScreenInteractive()) return
            if (item.notificationKey != null) {
                queue.remove(item.notificationKey)
                syncForegroundPolling()
            } else {
                queue.removeHead()
                syncForegroundPolling()
            }
            handler.post { showHead() }
            return
        }
        phase = Phase.Shown
        shownItem = item
        updateChildren()
        // 是否展示交给统一的预览门禁判断（新到达可展示，已交互/被顶上的旧条目会被 CONSUMED 拦下）。
        handler.postDelayed({
            if (windows.bubble === bubble && queue.head?.identity == item.identity) {
                showPreview()
            }
        }, INITIAL_PREVIEW_DELAY_MS)
        log("BUBBLE_SHOWN_" + item.packageName + "_q" + queue.size, null)
    }

    private fun updateShownItem(item: BubbleItem) {
        // Dismissing 期间窗口正在退场：新条目已入队，更新将死窗口只会把旧卡改锚成
        // 新内容再随动画消失（外观异常），收起完成后由 showHead 统一展示新队首。
        if (phase == Phase.Dismissing) return
        val bubble = windows.bubble ?: return
        // 新消息到达时，上一条气泡如果正处于贴边收起状态，先弹回浮动位置再换内容。
        bubble.popOut()
        shownItem = item
        // 通知与即时建议会复用同一个气泡窗口：吸附能力必须按新条目重算，不能沿用上一条。
        applyItemPolicy(bubble, item)
        val timeout = timeoutFor(item)
        bubble.updateTimeout(timeout.seconds, timeout.dim, timeout.dismiss, timeout.notice)
        bubble.setIconAnimated(item.payload.icon)
        bubble.setAppBadge(payloadBadge(item))
        updateChildren()
        dismissPreview(animated = false)
        showPreview()
    }

    private fun promoteInPlace(bubble: BubbleSurfaceView, next: BubbleItem) {
        // 退场中的窗口不能再顶替内容：收起完成回调会按身份移除并 showHead 新队首。
        if (phase == Phase.Dismissing) return
        bubble.popOut()
        shownItem = next
        applyItemPolicy(bubble, next)
        bubble.setIconAnimated(next.payload.icon)
        bubble.setAppBadge(payloadBadge(next))
        val timeout = timeoutFor(next)
        bubble.updateTimeout(timeout.seconds, timeout.dim, timeout.dismiss, timeout.notice)
        updateChildren()
        showPreview()
    }

    private fun activateHead(burst: Boolean) {
        val item = queue.head ?: return
        val bubble = windows.bubble ?: return
        if (phase == Phase.Dismissing) return
        // 点开气泡等于「已读」：先停掉这条通知的状态栏滚动，再走开启动画。
        // 用户已交互：当前队列里的气泡（包括其它排队通知）都不再自动弹内容卡。
        BubblePreviewPolicy.consumeAfterInteraction(queue.snapshot())
        statusTicker?.stopFor(item.notificationKey)
        phase = Phase.Dismissing
        transitioning = bubble
        rememberPosition(bubble)
        queue.removeHead()
        syncForegroundPolling()
        dismissPreview(animated = true)
        val completion = {
            if (transitioning === bubble) transitioning = null
            windows.forgetBubble(bubble)
            phase = Phase.Idle
            showHead()
        }
        if (burst) {
            runItemAction(item)
            bubble.playBurst(completion)
        } else {
            bubble.dismiss()
            handler.postDelayed({
                runItemAction(item)
                completion()
            }, TRANSITION_DELAY_MS)
        }
    }

    private fun dismissHeadBySwipe() {
        val item = queue.head ?: return
        val bubble = windows.bubble ?: return
        if (phase == Phase.Dismissing) return
        BubblePreviewPolicy.consumeAfterInteraction(queue.snapshot())
        statusTicker?.stopFor(item.notificationKey)
        phase = Phase.Dismissing
        transitioning = bubble
        rememberPosition(bubble)
        queue.removeHead()
        // 用户亲手划掉即时建议：常亮建议据此在下一轮变暗解除冷却。
        // 模块主动收起（dismissSuggestionKey/到点/免打扰）不走这里，不会误触发。
        item.suggestionId?.let { suggestions?.onSuggestionDismissedByUser(it) }
        syncForegroundPolling()
        dismissPreview(animated = true)
        dismissStack()
        bubble.dismiss()
        handler.postDelayed({
            if (transitioning === bubble) transitioning = null
            windows.forgetBubble(bubble)
            phase = Phase.Idle
            showHead()
        }, TRANSITION_DELAY_MS)
        log("BUBBLE_SWIPED_AWAY_" + item.packageName, null)
    }

    /**
     * 视图开始自发收起（到点收起/下甩到底）：进入 Dismissing 并记录被收起条目身份。
     *
     * 模块自身发起的收起（点开/划掉/换队首）已置 transitioning，队列语义由发起方负责，
     * 这里不介入。退场动画期间 onPosted/enqueueSuggestion 只入队（见 updateShownItem 守卫）。
     */
    private fun onBubbleDismissing(bubble: BubbleSurfaceView) {
        if (transitioning === bubble || windows.bubble !== bubble) return
        if (phase == Phase.Dismissing) return
        phase = Phase.Dismissing
        selfDismissKey = shownItem?.notificationKey
        selfDismissQueueKeys = queue.snapshot().mapNotNullTo(HashSet()) { it.notificationKey }
    }

    private fun onBubbleDismissed(bubble: BubbleSurfaceView) {
        val dismissedKey = selfDismissKey
        val queuedAtDismiss = selfDismissQueueKeys
        selfDismissKey = null
        selfDismissQueueKeys = emptySet()
        if (shownItem == null && queue.head == null) {
            windows.forgetBubble(bubble)
            phase = Phase.Idle
            return
        }
        // 模块自身发起的 dismiss（点开/换队首）由 transitioning 拦住，不能再扣一次队首。
        if (transitioning === bubble || windows.bubble !== bubble) {
            windows.forgetBubble(bubble)
            return
        }
        // 超时/下甩收起：按被收起条目的身份移除。动画期间入队的新条目已是队首，
        // 盲目 removeHead 会吃掉新通知（其横幅已被接管抑制，造成气泡+横幅双丢）。
        // 超时/用户点空白收回时也要记住当前落点，下一条气泡直接出现在此处。
        rememberPosition(bubble)
        windows.forgetBubble(bubble)
        shownItem = null
        if (dismissedKey != null) queue.remove(dismissedKey)
        syncForegroundPolling()
        dismissPreview(animated = false)
        // 只有收起开始时已在队列的旧条目按顶替规则关闭首次内容卡；
        // 动画期间新到达的条目仍照常获得首次内容卡。
        val head = queue.head
        val headKey = head?.notificationKey
        if (headKey != null && headKey in queuedAtDismiss) {
            BubblePreviewPolicy.suppressOnPromotion(head)
        }
        phase = Phase.Idle
        showHead()
    }

    private fun dismissForBottomDrop() {
        // 下甩到底同样是用户亲手收起：队里的即时建议（常亮）一并解除冷却。
        queue.snapshot().mapNotNull { it.suggestionId }.distinct().forEach {
            suggestions?.onSuggestionDismissedByUser(it)
        }
        queue.clear()
        syncForegroundPolling()
        shownItem = null
        dismissPreview(animated = false)
        dismissStack()
        log("BUBBLE_ALL_DISMISSED_BOTTOM_DROP", null)
    }

    /**
     * 收回全部气泡。
     *
     * [keepCalls] 为真时保留通话气泡：免打扰（息屏锁定、进入游戏）只应清通知与建议，
     * 通话是持续状态，被一并清掉会让响铃中的来电凭空消失且不再回来。
     */
    private fun dismissAll(keepCalls: Boolean = false) {
        if (keepCalls) {
            queue.prune { it.isCall }
            val head = queue.head
            if (head != null) {
                if (windows.bubble == null) showHead() else updateShownItem(head)
                syncForegroundPolling()
                return
            }
        }
        queue.clear()
        syncForegroundPolling()
        shownItem = null
        dismissPreview(animated = false)
        dismissStack()
        val bubble = windows.bubble
        phase = Phase.Idle
        transitioning = null
        if (bubble != null) {
            runCatching { bubble.removeImmediately() }
            windows.forgetBubble(bubble)
        }
    }

    private fun expandStack() {
        val bubble = windows.bubble ?: return
        val source = queue.snapshot().take(MAX_STACK_ITEMS)
        if (source.size <= 1) return
        // 点按气泡/长按/上滑展开堆叠都算用户已交互：当前队列不再自动弹内容卡。
        BubblePreviewPolicy.consumeAfterInteraction(queue.snapshot())
        dismissPreview(animated = true)
        // 条目、图标、角标必须一一对应：取不到图标的条目整条跳过，
        // 不能只过滤图标列表（下标会错位，点击命中其它条目）。
        val items = ArrayList<BubbleItem>(source.size)
        val icons = ArrayList<Drawable>(source.size)
        val badges = ArrayList<Drawable?>(source.size)
        for (item in source) {
            val icon = payloads.clone(item.payload.icon) ?: continue
            items.add(item)
            icons.add(icon)
            // 展开后每个条目都带上应用角标：一排同样的类型字形（几条链接全是同一个图标）
            // 没有角标就分不出是哪个应用。
            badges.add(payloads.clone(payloadBadge(item)))
        }
        if (items.isEmpty()) return
        val overlay =
            BubbleStackOverlay(
                context,
                icons,
                badges,
                BubbleStackAppearance(
                    bubbleScale = settings.sizePercent / 100f,
                    iconScale = settings.iconPercent / 100f,
                    badgeScale = BubbleBadgeGeometry.scaleForPercent(settings.badgePercent),
                    animate = settings.continuousMotion,
                ),
                bubble.getCoreBounds(),
                bubble.alpha,
                { index -> openStackItem(items, index) },
                { collapsed -> onStackCollapsed(collapsed) },
            )
        if (windows.showStack(overlay)) {
            bubble.setStackExpanded(true)
            bubble.visibility = View.INVISIBLE
        }
    }

    private fun openStackItem(items: MutableList<BubbleItem>, index: Int) {
        val item = items.getOrNull(index) ?: return
        val bubble = windows.bubble
        // 点开堆叠里的其中一个条目：只移除并打开该条目，其它气泡保留；但整队都不再自动弹内容卡。
        BubblePreviewPolicy.consumeAfterInteraction(queue.snapshot())
        queue.remove(item.notificationKey)
        syncForegroundPolling()
        runItemAction(item)
        updateChildren()
        // 被打开的条目本就不应继续留在该排上：列表与队列各删一条，其余重新排位。
        items.removeAt(index)
        if (queue.head == null) {
            // 全部选中完毕：该排无剩余内容，收回并同时收掉气泡。
            dismissStack()
            shownItem = null
            bubble?.let {
                it.setStackExpanded(false)
                it.visibility = View.VISIBLE
                it.dismiss()
            }
            return
        }
        // 仅选中一个条目：该排保持展开，用户可继续点击下一条目。
        // 收起动画本身会掉帧、也会中断展开中的特效，因此选中单个条目不触发收起。
        windows.removeStackItem(index)
    }

    private fun onStackCollapsed(overlay: BubbleStackOverlay) {
        // 堆叠行自己收起（点空白 / 空闲）时宿主没有参与，必须在这里按身份清掉引用；
        // 否则 windows.stack 永久非空，之后所有内容卡都会以 SKIP_STACK 被跳过。
        // 已被新堆叠替换时旧回调迟到，不能动新引用，也不能误弹内容卡。
        if (!windows.acceptsStackCollapse(overlay)) return
        windows.forgetStack(overlay)
        val hostDismissed = hostDismissedStacks.remove(overlay)
        val bubble = windows.bubble ?: return
        bubble.setStackExpanded(false)
        bubble.visibility = View.VISIBLE
        // 宿主主动收起后的迟到回调只恢复可见性：队列可能已入队新条目，
        // 此时消费/顶替会吃掉新条目的首次内容卡资格（槽空即接受的回调无法区分新旧队列）。
        if (hostDismissed) return
        val head = queue.head
        if (head == null) {
            shownItem = null
            bubble.dismiss()
            return
        }
        // 堆叠收起是用户交互的结果：收起后顶上的气泡不能再自动展开内容卡。
        BubblePreviewPolicy.consumeAfterInteraction(queue.snapshot())
        promoteInPlace(bubble, head)
    }

    /**
     * 宿主主动收起堆叠：记录被收起的视图，其迟到收起回调只做可见性恢复。
     *
     * 不记录的话，dismissStack 后 260ms 的迟到回调仍会 consumeAfterInteraction +
     * promoteInPlace，把收起后新入队条目的首次内容卡资格消费掉。
     */
    private fun dismissStack() {
        windows.stack?.let { overlay ->
            hostDismissedStacks.addLast(overlay)
            while (hostDismissedStacks.size > MAX_HOST_DISMISSED_STACKS) {
                hostDismissedStacks.removeFirst()
            }
        }
        windows.dismissStack()
    }

    private fun updateChildren() {
        val bubble = windows.bubble ?: return
        val items = queue.snapshot()
        bubble.setStackCount(if (items.size > 1) items.size else 0)
    }

    // ---- 内容卡 ---------------------------------------------------------------

    /** 有通话气泡时每秒采样一次音频模式，挂断后收回。 */
    private fun scheduleCallPoll() {
        if (callPollScheduled) return
        callPollScheduled = true
        handler.postDelayed(callPollAction, 1_000L)
    }

    private fun pollCallAudio() {
        callPollScheduled = false
        if (queue.snapshot().none { it.isCall }) {
            callAudioActive = false
            callAudioIdleTicks = 0
            return
        }
        val mode = runCatching { audioManager?.mode }.getOrNull()
        val inCall =
            mode == android.media.AudioManager.MODE_IN_COMMUNICATION ||
                mode == android.media.AudioManager.MODE_IN_CALL
        if (inCall) {
            callAudioActive = true
            callAudioIdleTicks = 0
        } else if (callAudioActive) {
            callAudioIdleTicks++
            if (callAudioIdleTicks >= 2) {
                callAudioActive = false
                callAudioIdleTicks = 0
                endCallBubbles("audio_idle")
                return
            }
        }
        callPollScheduled = true
        handler.postDelayed(callPollAction, 1_000L)
    }

    /** 挂断：把队列里的通话条目全部移除，并按队首变化同步窗口。 */
    private fun endCallBubbles(reason: String) {
        val headBefore = queue.head
        val callItems = queue.snapshot().filter { it.isCall }
        if (callItems.isEmpty()) return
        callItems.forEach { queue.remove(it.notificationKey) }
        if (headBefore?.isCall != true) {
            updateChildren()
            return
        }
        dismissPreview(animated = false)
        val next = queue.head
        BubblePreviewPolicy.suppressOnPromotion(next)
        val current = windows.bubble
        when {
            current != null && next != null -> promoteInPlace(current, next)
            current != null -> {
                transitioning = current
                rememberPosition(current)
                current.dismiss()
                handler.postDelayed({
                    if (transitioning === current) transitioning = null
                    windows.forgetBubble(current)
                    // 视图自发收起可能已置 Dismissing：接管收起后必须复位，showHead 才放行。
                    phase = Phase.Idle
                    showHead()
                }, TRANSITION_DELAY_MS)
            }
            else -> showHead()
        }
        log("BUBBLE_CALL_ENDED_" + reason, null)
    }

    /** 角标只在中心显示头像时出现；中心已是应用图标就不再重复。 */
    private fun payloadBadge(item: BubbleItem): android.graphics.drawable.Drawable? =
        if (item.payload.showAppBadge) item.payload.appIcon else null

    private fun showPreview() {
        // 退场中的窗口不挂内容卡：卡片会锚在即将消失的气泡上，随动画一起被收掉。
        if (phase == Phase.Dismissing) return
        val item = queue.head ?: return
        val bubble = windows.bubble ?: return
        // 贴边浮层不参与门禁：气泡从浮动位置出现时内容卡也要直接展示。
        val skip =
            BubblePreviewPolicy.skipReason(
                previewActive = settings.previewActiveFor(item.suggestionId != null),
                isCall = item.isCall,
                noticeOnly = noticeOnlyFor(item),
                previewExists = windows.preview != null,
                stackOpen = windows.stack != null,
                deviceLocked = deviceLocked(),
                hasContent = item.payload.hasContent,
                previewConsumed = !item.previewEligible,
            )
        if (skip != null) {
            log(skip.logCode, null)
            return
        }
        val preview =
            NotificationPreviewView(
                context,
                item.payload.appName,
                item.payload.title,
                item.payload.body,
                settings.previewAlpha,
                settings.previewAutoWidth,
                settings.previewWidthDp,
                settings.previewOverlayAlpha,
                settings.statusScrollSpeed,
            )
        preview.setOnPreviewClickListener {
            preview.dismiss()
            // 点内容卡也是点开通知：整队都视为已交互，状态栏滚动到此为止。
            BubblePreviewPolicy.consumeAfterInteraction(queue.snapshot())
            statusTicker?.stopFor(item.notificationKey)
            if (queue.head?.identity == item.identity) {
                activateHead(burst = false)
            } else {
                queue.remove(item.notificationKey)
                syncForegroundPolling()
                updateChildren()
                runItemAction(item)
            }
        }
        preview.setOnDismissedListener {
            // 提前收回（点按/换队首/气泡被收回）也要恢复气泡计时；已恢复过则不会重排。
            bubble.resumeTimeout()
            statusTicker?.endPreview(preview)
            windows.forgetPreview(preview)
            val current = windows.bubble
            if (current === bubble) {
                bubble.playPreviewAbsorb()
                bubble.setLandingAnimationSuppressed(false)
                val head = queue.head
                if (head != null && head.identity != item.identity) {
                    bubble.setIconAnimated(head.payload.icon)
                    bubble.setAppBadge(payloadBadge(head))
                }
            }
        }
        // 内容卡展开期间气泡不计时；短正文确认后或长正文滚完后由 settled 回调恢复。
        bubble.suspendTimeout()
        preview.setOnContentSettledListener { bubble.resumeTimeout() }
        preview.setKeepAlive(item.isCall)
        bubble.setLandingAnimationSuppressed(true)
        if (!windows.showPreview(preview, bubble.previewAnchorBounds(), settings.previewPosition)) {
            windows.forgetPreview(preview)
            bubble.resumeTimeout()
            bubble.setLandingAnimationSuppressed(false)
            log("BUBBLE_PREVIEW_REJECTED", preview.getShowError())
            return
        }
        statusTicker?.beginPreview(preview, item.identity)
        handler.removeCallbacks(anchorTick)
        handler.post(anchorTick)
        log(
            "BUBBLE_PREVIEW_SHOWN_" + item.packageName + (if (item.isCall) "_call" else "_dwell3s"),
            null,
        )
    }

    private fun dismissPreview(animated: Boolean) {
        handler.removeCallbacks(anchorTick)
        windows.dismissPreview(animated)
        windows.bubble?.setLandingAnimationSuppressed(false)
    }


    // ---- 即时建议 -------------------------------------------------------------

    private val suggestionHost =
        object : ImmediateSuggestionController.Host {
            override fun isSuggestionEnabled(type: String): Boolean =
                settings.isSuggestionEnabled(type)

            override fun isNativeClipboardSuggestionAvailable(): Boolean = false

            override fun getForegroundPackage(): String? = foregroundPackage()

            override fun showSuggestion(suggestion: ImmediateSuggestionController.Suggestion) {
                enqueueSuggestion(suggestion)
            }

            override fun dismissSuggestion(id: String) {
                dismissSuggestionKey("suggestion:" + id)
            }

            override fun logSuggestion(message: String, error: Throwable?) {
                log(message, error)
            }
        }

    private val clipboardReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(receiverContext: Context?, intent: Intent?) {
                if (intent?.action != ModulePreferences.ACTION_CLIPBOARD_SUGGESTION) return
                // 剪贴板建议只认 system_server（SYSTEM_UID）：合法发送方经
                // setShareIdentityEnabled(true) 由系统背书 sentFromUid；其余来源一律丢弃，
                // 否则任意应用可伪造建议气泡诱导拨号/打开链接（接收器为 EXPORTED）。
                val senderUid = runCatching { sentFromUid }.getOrNull() ?: -1
                if (senderUid != Process.SYSTEM_UID) {
                    log("BUBBLE_CLIPBOARD_SENDER_REJECTED_" + senderUid, null)
                    return
                }
                val kinds = intent.getIntArrayExtra(ModulePreferences.EXTRA_CLIP_KINDS)
                    ?: return
                val values = intent.getStringArrayExtra(ModulePreferences.EXTRA_CLIP_VALUES)
                    ?: return
                val displays = intent.getStringArrayExtra(ModulePreferences.EXTRA_CLIP_DISPLAYS)
                val apps = intent.getStringArrayExtra(ModulePreferences.EXTRA_CLIP_APPS)
                handler.post { onClipboardSuggestions(kinds, values, displays, apps) }
            }
        }

    /** 媒体存储进程（拥有 Android/data 权限）转来的私有目录文件保存事件。 */
    private val fileSaveReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(receiverContext: Context?, intent: Intent?) {
                if (intent?.action != ModulePreferences.ACTION_FILE_SAVE_SUGGESTION) return
                // 文件保存建议只认媒体存储或系统进程：路径会被写进用户剪贴板，
                // 伪造来源可把攻击者路径塞给用户（接收器为 EXPORTED，必须按 UID 校验）。
                val senderUid = runCatching { sentFromUid }.getOrNull() ?: -1
                if (senderUid != Process.SYSTEM_UID && !isMediaProviderUid(senderUid)) {
                    log("BUBBLE_FILE_SAVE_SENDER_REJECTED_" + senderUid, null)
                    return
                }
                val path = intent.getStringExtra(ModulePreferences.EXTRA_FILE_SAVE_PATH) ?: return
                if (path.isEmpty()) return
                handler.post { suggestions?.showSavedFileSuggestion(path) }
            }
        }

    /**
     * 该 UID 是否属于媒体存储进程。
     *
     * 媒体存储包名随版本不同（主包/legacy），按 PackageManager 现解析 UID 比对，
     * 不信任 extra 里的任何包名字段；解析失败按不可信处理。
     */
    private fun isMediaProviderUid(uid: Int): Boolean {
        if (uid < 0) return false
        val manager = context.packageManager
        for (packageName in MEDIA_PROVIDER_PACKAGES) {
            val resolved = runCatching { manager.getPackageUid(packageName, 0) }.getOrNull()
                ?: continue
            if (resolved == uid) return true
        }
        return false
    }

    /** 前台轮询：应用一到前台即收回其气泡；只在队列中存在气泡通知时运行。 */
    private var foregroundPolling = false
    private var lastForeground: BubbleEnvironmentGate.ForegroundApp? = null

    private val foregroundPollAction: Runnable =
        Runnable {
            runCatching {
                val current = environment.foreground()
                if (current.packageName != null && current != lastForeground) {
                    lastForeground = current
                    dropBubblesFor(current)
                }
            }
            if (foregroundPolling) handler.postDelayed(foregroundPollAction, FOREGROUND_POLL_MS)
        }

    private fun syncForegroundPolling(): Unit {
        val needed = queue.snapshot().any { item -> item.suggestionId == null }
        if (needed && !foregroundPolling) {
            foregroundPolling = true
            // 先记下当前前台：开始轮询这一刻不应该把它当成「刚打开」。
            lastForeground = environment.foreground()
            handler.post(foregroundPollAction)
        } else if (!needed && foregroundPolling) {
            foregroundPolling = false
            handler.removeCallbacks(foregroundPollAction)
            lastForeground = null
        }
    }

    /** 该条目是否是 [foreground] 的普通通知气泡：排除建议与来电，按包名 + 用户精确匹配。 */
    private fun isForegroundTarget(
        item: BubbleItem,
        foreground: BubbleEnvironmentGate.ForegroundApp,
    ): Boolean =
        item.suggestionId == null &&
            !item.isCall &&
            BubbleEnvironmentGate.matchesForeground(foreground, item.packageName, item.userId)

    /**
     * 收回某个前台应用（包名 + 用户）的通知气泡。
     *
     * 应用已经到前台，气泡没有继续占位的意义；同一用户的同应用多条一起收。
     * 只收通知气泡：即时建议（手电筒、保持常亮等）与前台无关，响铃中的来电通知气泡
     * 不能被一并清掉，主应用与分身同包名不同用户也互不误伤。
     */
    private fun dropBubblesFor(foreground: BubbleEnvironmentGate.ForegroundApp): Unit {
        val packageName = foreground.packageName ?: return
        val targets = queue.snapshot().filter { isForegroundTarget(it, foreground) }
        if (targets.isEmpty()) return
        val headBefore = queue.head
        targets.forEach { item ->
            statusTicker?.stopFor(item.notificationKey)
            queue.remove(item.notificationKey)
            syncForegroundPolling()
        }
        log("BUBBLE_APP_OPENED_" + packageName, null)
        if (headBefore?.let { isForegroundTarget(it, foreground) } != true) {
            updateChildren()
            syncForegroundPolling()
            return
        }
        dismissPreview(animated = false)
        val next = queue.head
        BubblePreviewPolicy.suppressOnPromotion(next)
        val current = windows.bubble
        when {
            current != null && current.isAttached() && transitioning == null && next != null ->
                promoteInPlace(current, next)
            current != null && transitioning == null -> {
                transitioning = current
                rememberPosition(current)
                current.dismiss()
                handler.postDelayed({
                    if (transitioning === current) transitioning = null
                    windows.forgetBubble(current)
                    // 视图自发收起可能已置 Dismissing：接管收起后必须复位，showHead 才放行。
                    phase = Phase.Idle
                    showHead()
                }, TRANSITION_DELAY_MS)
            }
            current == null -> showHead()
        }
        syncForegroundPolling()
    }

    // 两个建议接收器必须 EXPORTED（发送方在 system_server/媒体存储进程），
    // 安全边界是 onReceive 里的 sentFromUid 白名单，不是注册标志。
    private fun registerClipboardReceiver() {
        runCatching {
            context.registerReceiver(
                clipboardReceiver,
                IntentFilter(ModulePreferences.ACTION_CLIPBOARD_SUGGESTION),
                Context.RECEIVER_EXPORTED,
            )
        }.onFailure { log("BUBBLE_CLIPBOARD_RECEIVER_FAILED", it) }
    }

    private fun registerFileSaveReceiver() {
        runCatching {
            context.registerReceiver(
                fileSaveReceiver,
                IntentFilter(ModulePreferences.ACTION_FILE_SAVE_SUGGESTION),
                Context.RECEIVER_EXPORTED,
            )
        }.onFailure { log("BUBBLE_FILE_SAVE_RECEIVER_FAILED", it) }
    }

    /**
     * 游戏模式开关一变就重算：进入游戏时收回屏上已有气泡，
     * 退出游戏后新通知照常出气泡，不需要用户手动处理。
     */
    private fun registerGameModeObserver() {
        runCatching {
            context.contentResolver.registerContentObserver(
                BubbleEnvironmentGate.gameModeUri(context),
                false,
                gameModeObserver,
            )
        }.onFailure { log("BUBBLE_GAME_OBSERVER_FAILED", it) }
    }

    private val gameModeObserver =
        object : android.database.ContentObserver(handler) {
            override fun onChange(selfChange: Boolean) {
                handler.post {
                    environment.invalidateGameCache()
                    if (!settings.skipGame) return@post
                    if (environment.isGameMode()) {
                        dismissAll(keepCalls = true)
                        statusTicker?.removeAll()
                        log("BUBBLE_DISMISSED_GAME_MODE", null)
                    }
                }
            }
        }

    private fun onClipboardSuggestions(
        kinds: IntArray,
        values: Array<String>,
        displays: Array<String>?,
        apps: Array<String>?,
    ) {
        if (!settings.suggestionsActive || !settings.suggestionClipboard) return
        val controller = suggestions ?: return
        val results = ArrayList<ClipboardClassifier.Result>(kinds.size)
        kinds.forEachIndexed { index, kind ->
            if (kind <= 0 || index >= values.size) return@forEachIndexed
            val value = values[index]
            if (value.isEmpty()) return@forEachIndexed
            val display = displays?.getOrNull(index).orEmpty()
            val appPackage = apps?.getOrNull(index)?.takeIf { it.isNotEmpty() }
            results.add(ClipboardClassifier.Result(kind, value, display, appPackage))
        }
        if (results.isEmpty()) return
        // 同一次复制可能先由 SystemUI 自己的监听弹过一遍：这时不能再清掉它，
        // 否则「先弹出一条 → 广播再到达一批被判重复」会使气泡直接消失。
        // 去重按整批做：一次复制可能带着多条链接，只看第一条会判错。
        if (controller.isDuplicateClipboard(controller.clipboardSignature(results))) {
            log("BUBBLE_CLIPBOARD_SUGGESTION_DUPLICATE", null)
            return
        }
        // 新的一次复制替换上一次的剪贴板建议。
        queue.prune { !(it.suggestionId?.startsWith("clipboard:") == true) }
        runCatching {
            controller.showClassifiedSuggestions(results)
        }.onFailure { log("BUBBLE_CLIPBOARD_SUGGESTION_FAILED", it) }
    }

    private fun enqueueSuggestion(suggestion: ImmediateSuggestionController.Suggestion) {
        if (!settings.suggestionsActive) return
        // 建议不看「应用范围」白名单：那份名单管的是「哪些应用的通知要以气泡呈现」，
        // 而建议的来源是系统本身（常亮、文件保存的来源包是 SystemUI/媒体存储），
        // 按来源包过滤会把这类系统级建议整条拦掉。
        //
        // 免打扰里只有「游戏」和「锁屏与息屏」管建议：「当前应用」对建议没有意义
        // （它不是某个应用的通知，来源常是系统本身），拿包名比前台只会误拦。
        environment.suggestionSuppressionReason(settings)?.let { reason ->
            log("BUBBLE_SUGGESTION_SKIP_" + reason + "_" + suggestion.id, null)
            return
        }
        val key = "suggestion:" + suggestion.id
        val identity =
            BubbleIdentity(suggestion.sourcePackage.ifBlank { "android" }, 0, key)
        val payload =
            BubblePayload(
                suggestion.icon,
                suggestion.appIcon,
                "即时建议",
                suggestion.title,
                suggestion.body,
            )
        val item =
            BubbleItem(
                identity = identity,
                payload = payload,
                contentIntent = null,
                directAction = suggestion.action,
                // 0 = 跟随「气泡停留」；-1 = 常驻不计时（仅手电筒建议）。
                timeoutOverride = suggestion.timeoutSeconds.takeIf { it != 0 },
                suggestionId = suggestion.id,
            )
        // 建议到达时收起已展开的扇环，下一次展开才是新队列。
        dismissStack()
        queue.add(item)
        syncForegroundPolling()
        if (windows.bubble == null && transitioning == null) {
            showHead()
        } else {
            updateShownItem(item)
        }
        log("BUBBLE_SUGGESTION_" + suggestion.id, null)
    }

    private fun dismissSuggestionKey(key: String) {
        val headBefore = queue.head
        if (queue.remove(key) == null) return
        if (headBefore?.notificationKey != key) {
            updateChildren()
            return
        }
        dismissPreview(animated = false)
        val next = queue.head
        BubblePreviewPolicy.suppressOnPromotion(next)
        val bubble = windows.bubble
        if (bubble != null && transitioning == null) {
            phase = Phase.Dismissing
            transitioning = bubble
            rememberPosition(bubble)
            bubble.dismiss()
            handler.postDelayed({
                if (transitioning === bubble) transitioning = null
                windows.forgetBubble(bubble)
                phase = Phase.Idle
                showHead()
            }, TRANSITION_DELAY_MS)
        } else if (bubble == null) {
            showHead()
        }
    }

    private fun runItemAction(item: BubbleItem) {
        val direct = item.directAction
        if (direct != null) {
            runCatching { direct.invoke() }
                .onFailure { log("BUBBLE_SUGGESTION_ACTION_FAILED", it) }
            return
        }
        // 建议项没有 contentIntent，动作缺失时不要拿伪包名去启动系统。
        if (item.suggestionId != null) return
        // 只负责拉起应用；通知栏里的通知保持原厂行为（不在这里清）。
        launcher.open(item)
    }

    private fun foregroundPackage(): String? = environment.foregroundPackage()

    // ---- 环境 -----------------------------------------------------------------

    private fun onScreenOff() {
        screenSuspended = true
        screenInteractive = false
        dismissPreview(animated = true)
        dismissStack()
        if (settings.skipLocked) {
            // 免打扰打开时息屏即收回：锁屏上不该留着浮层，新消息也已在 onPosted 里跳过。
            // 通话例外：响铃中的来电不能被清掉。
            dismissAll(keepCalls = true)
            return
        }
        windows.bubble?.let { bubble ->
            // 免打扰关闭时保持旧行为：气泡留在原位，点亮即可看到。
            bubble.setStackExpanded(false)
            bubble.visibility = View.VISIBLE
            bubble.updateTimeout(0, false, noticeOnly = noticeOnlyFor(queue.head))
        }
    }

    private fun onScreenOn() {
        screenInteractive = isScreenInteractive()
        screenSuspended = false
        settings = BubbleSettings.from(configuration.snapshot)
        val bubble = windows.bubble
        if (bubble != null && bubble.isAttached()) {
            val timeout = timeoutFor(queue.head)
            bubble.updateTimeout(timeout.seconds, timeout.dim, timeout.dismiss, timeout.notice)
            updateChildren()
            // 屏幕点亮后按正常逻辑重展内容卡，不因贴边浮层或气泡是否贴边跳过。
            handler.postDelayed({ showPreview() }, SCREEN_ON_PREVIEW_DELAY_MS)
            return
        }
        if (queue.head != null && transitioning == null) {
            BubblePreviewPolicy.suppressOnPromotion(queue.head)
            showHead()
        }
    }

    private fun applySettings(next: ModuleSettingsSnapshot) {
        val previous = settings
        val updated = BubbleSettings.from(next)
        settings = updated
        if (updated.active != previous.active) {
            log(if (updated.active) "BUBBLE_FEATURE_ON" else "BUBBLE_FEATURE_OFF", null)
        }
        statusTicker?.applySettings(updated)
        windows.preview?.setScrollSpeed(updated.statusScrollSpeed)
        // 常亮建议的轮询跟随开关，关掉就立刻停手并释放已经拿到的常亮。
        suggestions?.onSettingsChanged()
        // 剪枝按条目类型分流：来电只认来电接管，即时建议只认建议总开关与对应类型开关，
        // 普通通知才受「应用范围」约束；总闸关闭时 accepts 恒为假，两分支共用同一判定。
        // 气泡失效（模块总开关关闭）时、「来电通知」接管的通话气泡与即时建议仍然保留——
        // 前者按设计不受应用范围约束，后者是与气泡通知并列的独立功能，只是复用了气泡窗口。
        queue.prune { item -> keepsOnSettingsChange(item, updated) }
        if (!updated.active) {
            if (queue.head == null) {
                // 队列已空但窗口可能仍在（例如刚切换开关时），一并收回，避免留下孤儿气泡。
                if (previous.active || windows.bubble != null) dismissAll()
                return
            }
        }
        val head = queue.head
        val bubble = windows.bubble
        if (bubble != null && (head == null || head.identity != shownItem?.identity)) {
            BubblePreviewPolicy.suppressOnPromotion(head)
            phase = Phase.Dismissing
            transitioning = bubble
            rememberPosition(bubble)
            dismissPreview(animated = false)
            bubble.dismiss()
            handler.postDelayed({
                if (transitioning === bubble) transitioning = null
                windows.forgetBubble(bubble)
                phase = Phase.Idle
                showHead()
            }, TRANSITION_DELAY_MS)
            return
        }
        if (bubble != null && head != null) {
            // 「大小 / 图标大小 / 装饰动效」滑条实时生效：不必等下一气泡。
            bubble.applyAppearance(
                bubblePercent = updated.sizePercent,
                iconPercent = updated.iconPercent,
                continuousMotion = updated.continuousMotion,
            )
            // 「角标大小」滑条实时生效：未读数量徽标与应用角标一起等比缩放。
            bubble.applyBadgeSizePercent(updated.badgePercent)
            // 「只通知」等开关实时变化时，吸附能力也要跟着当前条目重算。
            applyItemPolicy(bubble, head)
            // 剪枝可能移除了队列中的非队首条目，堆叠计数需要同步刷新。
            updateChildren()
            // 「内容浮层」关闭或「通知模式」开启后，已展示的内容卡不再满足门禁，立即收回。
            if (windows.preview != null && !previewAllowedBySettings(head)) {
                dismissPreview(animated = false)
            }
            val timeout = timeoutFor(queue.head)
            bubble.updateTimeout(timeout.seconds, timeout.dim, timeout.dismiss, timeout.notice)
            if (BubblePreviewPolicy.shouldReplayOnSettingsChange(
                    previewActiveBefore = previous.previewActive,
                    previewActiveAfter = updated.previewActive,
                    edgeOnlyBefore = previous.previewEdgeOnly,
                    edgeOnlyAfter = updated.previewEdgeOnly,
                    bubbleVisible = bubble.isAttached() &&
                        transitioning == null &&
                        phase != Phase.Dismissing &&
                        shownItem?.identity == head.identity,
                    docked = bubble.isDocked(),
                    previewVisible = windows.preview != null,
                    previewEligible = head.previewEligible,
                )
            ) {
                handler.post { showPreview() }
            }
        }
    }

    /**
     * 设置变更后条目是否仍应保留：按条目类型分流。
     *
     * 来电只认来电接管开关，即时建议只认建议总开关与对应类型开关，
     * 普通通知才受「应用范围」约束（[BubbleSettings.accepts] 已含总闸）。
     */
    private fun keepsOnSettingsChange(item: BubbleItem, updated: BubbleSettings): Boolean =
        when {
            item.isCall -> updated.takeoverFullscreen
            item.suggestionId != null ->
                updated.suggestionsActive &&
                    updated.isSuggestionEnabled(item.suggestionId.substringBefore(":"))
            else -> updated.accepts(item.identity)
        }

    /**
     * 当前设置下该条目是否允许展示内容卡。
     *
     * 只看设置决定的闸门（「内容浮层」/「通知模式」），忽略「已有内容卡」等运行期状态，
     * 供设置变更时收回已展示的内容卡。
     */
    private fun previewAllowedBySettings(item: BubbleItem): Boolean =
        BubblePreviewPolicy.skipReason(
            previewActive = settings.previewActiveFor(item.suggestionId != null),
            isCall = item.isCall,
            noticeOnly = noticeOnlyFor(item),
            previewExists = false,
            stackOpen = false,
            deviceLocked = false,
            hasContent = true,
            previewConsumed = false,
        ) == null

    /**
     * 停留策略：气泡通知与即时建议使用「气泡停留」里的设置。
     *
     * 通话类通知例外：其生命周期由通知本身决定（接听、挂断或移除时收走），不参与停留计时。
     */
    private fun timeoutFor(item: BubbleItem?): BubbleTimeout {
        if (item?.isCall == true) return BubbleTimeout(0, false)
        // 常驻建议（-1，仅手电筒）：不参与「气泡停留」计时，只在关灯（torchCallback
        // 触发 dismissSuggestion）或用户划掉时收回；到点收起会让关灯入口在手电仍亮时消失。
        if (item?.keepsUntilDismissed == true) return BubbleTimeout(0, false)
        val noticeOnly = noticeOnlyFor(item)
        if (deviceLocked() || !screenInteractive) {
            return BubbleTimeout(0, false, notice = noticeOnly)
        }
        // 只通知模式下即使「到点自动收起」是关的也照常计时：
        // 该气泡既不接收触摸也无法拖动，若无到点处理将永久残留。
        if (!settings.autoDismiss && !noticeOnly) return BubbleTimeout(0, false)
        return BubbleTimeout(
            settings.timeoutSeconds,
            settings.dimOnTimeout && !noticeOnly,
            settings.dismissOnTimeout || noticeOnly,
            noticeOnly,
        )
    }

    /**
     * 「只通知」只作用于真正的气泡通知，[BubbleItem.suggestionId] 非空即即时建议。
     *
          * 即时建议的作用在于点击即执行（常亮、复制、开手电筒），将窗口设为不接收触摸
          * 等于使其失效。
     */
    private fun noticeOnlyFor(item: BubbleItem?): Boolean =
        // 通话气泡不参与「只通知」：来电必须可点、可接。
        settings.noticeOnly && item?.suggestionId == null && item?.isCall != true

    /** 每次气泡窗口创建或切换通知内容时同步能否贴边的能力（普通通知可贴边，建议/只通知不可）。 */
    private fun applyItemPolicy(bubble: BubbleSurfaceView, item: BubbleItem) {
        bubble.setDockingEnabled(
            BubbleDockPolicy.dockingAllowed(
                noticeOnly = noticeOnlyFor(item),
                isSuggestion = item.suggestionId != null,
            ),
        )
    }

    private fun rememberPosition(bubble: BubbleSurfaceView) {
        // 贴边状态不参与“下一条气泡出现在哪”，保留上一次的浮动坐标。
        if (bubble.isDocked()) return
        val bounds = runCatching { bubble.getWindowBounds() }.getOrNull() ?: return
        runtimeX = bounds.left
        runtimeY = bounds.top
        runtimeDock = bubble.getDockEdge()
        runtimeLandscape = isLandscape()
        hasRuntimePosition = true
    }

    private fun isBubbleEligible(notification: android.app.Notification): Boolean {
        val call = CallNotificationGuard.isCallNotification(notification)
        // 默认：通话通知保持系统默认外观（系统自己的接听界面），不生成气泡、也不参与状态栏滚动。
        // 打开「来电」后放行：全屏通知权限已被 system_server 侧置为忽略，不再弹全屏通话页，
        // 气泡作为唯一入口；点气泡走通知自己的 contentIntent 进入通话界面。
        if (call && !settings.takeoverFullscreen) return false
        if ((notification.flags and android.app.Notification.FLAG_GROUP_SUMMARY) != 0) return false
        // 通话通知通常是 ONGOING，来电放行时不按这条排除。
        if (!call &&
            (notification.flags and android.app.Notification.FLAG_ONGOING_EVENT) != 0
        ) {
            return false
        }
        return true
    }

    private fun isIgnoredPackage(packageName: String): Boolean =
        packageName == "android" ||
            packageName == KnownPackages.SYSTEM_UI ||
            packageName == "com.oplus.systemui" ||
            packageName == context.packageName

    private fun isDuplicate(key: String?): Boolean {
        if (key == null) return false
        val now = SystemClock.elapsedRealtime()
        val last = recentKeys.put(key, now)
        if (recentKeys.size > 64) {
            recentKeys.entries.removeAll { now - it.value > 30_000L }
        }
        return last != null && now - last < DUPLICATE_WINDOW_MS
    }

    private fun isScreenInteractive(): Boolean = environment.isScreenInteractive()

    private fun deviceLocked(): Boolean = environment.isLocked()

    private fun isLandscape(): Boolean =
        context.resources.configuration.orientation ==
            android.content.res.Configuration.ORIENTATION_LANDSCAPE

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

    private fun log(code: String, throwable: Throwable?) {
        // 走 ModuleLog：关闭诊断模式时不再逐条输出；安装阶段的成功项并入汇总，
        // 失败项照常带项目名与异常输出。运行期的事件日志只在诊断模式打开时出现。
        io.github.hoerire.free.log.ModuleLog.forward(
            if (throwable == null) Log.INFO else Log.WARN,
            code,
            throwable,
        )
    }

    private data class BubbleTimeout(
        val seconds: Int,
        val dim: Boolean,
        val dismiss: Boolean = false,
        /** 只通知：窗口不接收触摸，到点直接消失。 */
        val notice: Boolean = false,
    )

    private companion object {
        const val MAX_STACK_ITEMS = 6
        const val DUPLICATE_WINDOW_MS = 1_200L
        /** 前台轮询间隔：只在有气泡通知时运行。 */
        const val FOREGROUND_POLL_MS = 700L
        const val TRANSITION_DELAY_MS = 240L
        const val INITIAL_PREVIEW_DELAY_MS = 40L
        const val ROTATE_PREVIEW_DELAY_MS = 110L
        const val SCREEN_ON_PREVIEW_DELAY_MS = 180L
        const val ANCHOR_TICK_MS = 150L
        const val INSTALL_RETRY_MS = 800L
        const val MAX_INSTALL_ATTEMPTS = 5
        /** 宿主收起堆叠后等待迟到回调的视图上限：回调丢失时按先进先出丢弃，防止泄漏。 */
        const val MAX_HOST_DISMISSED_STACKS = 4
        /** 文件保存建议的合法来源包：媒体存储主包与 legacy 包。 */
        val MEDIA_PROVIDER_PACKAGES =
            listOf(KnownPackages.MEDIA_PROVIDER, KnownPackages.MEDIA_PROVIDER_LEGACY)
    }
}

