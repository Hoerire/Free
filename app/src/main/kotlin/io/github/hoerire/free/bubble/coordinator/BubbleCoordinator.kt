package io.github.hoerire.free.bubble.coordinator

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
import io.github.hoerire.free.config.FluidCloudSettingsRules
import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.runtime.ProcessConfiguration
import io.github.hoerire.free.logic.bubble.BubbleDuplicateWindow
import io.github.hoerire.free.logic.bubble.BubblePostRules
import io.github.hoerire.free.logic.bubble.BubblePostVerdict
import io.github.hoerire.free.logic.bubble.BubbleTimeoutPlan
import io.github.hoerire.free.logic.bubble.BubbleTimeoutRules
import io.github.hoerire.free.logic.bubble.BubbleOpenRules
import io.github.hoerire.free.logic.bubble.BubbleOpenStep
import io.github.hoerire.free.logic.fluidcloud.FluidCloudPreviewRules
import io.github.hoerire.free.platform.coloros.core.ColorOsPlatform
import io.github.libxposed.api.XposedModule
import java.util.concurrent.atomic.AtomicBoolean
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.logic.bubble.BubbleInstallRetryRules
import io.github.hoerire.free.logic.bubble.BubbleLandingRules
import io.github.hoerire.free.bubble.surface.BubbleSurfaceView
import io.github.hoerire.free.bubble.clone.CloneCatalogPublisher
import io.github.hoerire.free.bubble.suggestion.ImmediateSuggestionController
import io.github.hoerire.free.bubble.suggestion.TranslationRelay
import io.github.hoerire.free.bubble.ticker.StatusTickerController
import io.github.hoerire.free.bubble.surface.BubbleStackOverlay
import io.github.hoerire.free.bubble.surface.BubbleBadgeGeometry
import io.github.hoerire.free.bubble.preview.NotificationPreviewView
import android.os.Process
import io.github.hoerire.free.config.KnownPackages
import io.github.hoerire.free.config.ModulePreferences
import android.media.AudioManager
import io.github.hoerire.free.logic.bubble.BubbleCallAudioTracker
import android.database.ContentObserver
import io.github.hoerire.free.logic.bubble.BubbleSettingsRules
import io.github.hoerire.free.logic.bubble.SuggestionLockParking
import io.github.hoerire.free.logic.bubble.SuggestionLockRules
import io.github.hoerire.free.bubble.suggestion.ClipboardClassifier
import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Method
import android.app.Notification
import android.content.pm.LauncherApps
import android.app.Person
import android.content.pm.ShortcutInfo
import android.os.UserHandle
import android.text.TextUtils
import io.github.hoerire.free.runtime.OemReflection
import android.app.PendingIntent
import android.graphics.Bitmap
import android.graphics.Rect
import android.app.ActivityOptions
import android.os.Bundle
import android.provider.Settings
import io.github.hoerire.free.platform.coloros.core.OplusZoomWindow
import android.app.ActivityManager
import android.app.KeyguardManager
import android.os.PowerManager
import io.github.hoerire.free.config.ColorOsSystemSettings
import java.lang.reflect.Field
import io.github.hoerire.free.bubble.clone.CloneDeepLinkStore
import io.github.hoerire.free.config.StatusTickerIconMode
import io.github.hoerire.free.logic.ticker.StatusScrollFilter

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
    override val lockParking = SuggestionLockParking<BubbleItem> { it.notificationKey }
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
                    Intent.ACTION_SCREEN_OFF -> {
                        logScreenEvent("SCREEN_OFF")
                        handler.post { onScreenOff() }
                    }
                    Intent.ACTION_SCREEN_ON -> {
                        logScreenEvent("SCREEN_ON")
                        handler.post { onScreenOn(keyguardGone = false) }
                    }
                    // 解锁广播到达时锁屏已经消失：这一次放回暂存的常驻建议，不再看可能滞后的锁屏读数。
                    Intent.ACTION_USER_PRESENT -> {
                        logScreenEvent("USER_PRESENT")
                        handler.post { onScreenOn(keyguardGone = true) }
                    }
                    Intent.ACTION_USER_UNLOCKED -> {
                        logScreenEvent("USER_UNLOCKED")
                        handler.post { onScreenOn(keyguardGone = false) }
                    }
                    Intent.ACTION_CLOSE_SYSTEM_DIALOGS ->
                        handler.post { preview.dismissPreview(animated = true) }
                }
            }
        }

    /**
     * 诊断：记下协调器实际收到过哪些屏幕事件（只影响诊断日志，不参与任何判定）。
     *
     * 暂存的常驻建议能否恢复取决于这些事件是否到达、先后如何；同一个事件在进程内只记一次。
     */
    private fun logScreenEvent(event: String) {
        log("BUBBLE_SCREEN_EVENT_" + event, null)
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
        // 灵动通知（流体云胶囊）据此得知协调器已在运行：只是登记，不参与这里的任何判定。
        BubblePreviewAccess.attach(this)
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
            val isCall = CallNotificationGuard.isCallNotification(notification)
            val summary = (notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0
            // 在名单和同 key 去重之前决定；放行的更新既不占用去重窗口，也不清除已响铃条目。
            val callTakeover = isCall &&
                BubblePostRules.shouldTakeOverCall(
                    enabled = settings.takeoverFullscreen,
                    packageName = packageName,
                    hostPackage = context.packageName,
                    isGroupSummary = summary,
                    isLocked = { context.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked },
                    isThirdParty = { CallNotificationGuard.shouldTakeOver(context, packageName) },
                )
            if (isCall && !callTakeover) return
            val identity =
                lazy(LazyThreadSafetyMode.NONE) { BubbleIdentity(packageName, sbn.userId, sbn.key) }
            val verdict =
                BubblePostRules.decide(
                    bubbleActive = !isCall && settings.active,
                    tickerActive = settings.statusScrollActive,
                    callTakeover = callTakeover,
                    eligible =
                        BubblePostRules.isBubbleEligible(
                            isCall = isCall,
                            takeoverFullscreen = settings.takeoverFullscreen,
                            isGroupSummary = summary,
                            isOngoing = (notification.flags and Notification.FLAG_ONGOING_EVENT) != 0,
                        ),
                    takeoverApplies = { callTakeover },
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

    /**
     * 息屏：收回内容卡与堆叠；开启「锁屏或息屏」免打扰时一并收回气泡。
     *
     * 通话气泡留在原位。常驻即时建议（手电筒）表示的状态还在，只隐藏不清除：先移出队列暂存，
     * 锁屏上不出现它的窗口，亮屏并解锁后由 [onScreenOn] 放回（规则见 [SuggestionLockRules]）。
     */
    private fun onScreenOff() {
        screenSuspended = true
        screenInteractive = false
        // 暂存的常驻建议在息屏期间不复查，下一次亮屏时重新安排。
        head.cancelParkedRestoreRetry()
        preview.dismissPreview(animated = true)
        stack.dismissStack()
        if (settings.skipLocked) {
            // 开启免打扰时息屏即收回：锁屏上不应保留浮层，新消息也已在 onPosted 中跳过。
            // 通话例外：响铃中的来电不能被清除。
            // 常驻建议例外：手电还亮着时把它清掉，关灯入口此后不会再出现。
            head.parkResidentSuggestions()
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

    /**
     * 亮屏、解锁或用户出现：恢复屏幕状态并重新读取设置，再由队首状态机同步窗口。
     * 已经解锁（或没有锁屏）且没有命中其它免打扰时，把息屏期间隐藏的常驻建议放回队列。
     *
     * 这次还没放回时（仍在锁屏，或者亮屏与解锁两个事件先后错位），屏幕亮着期间定时复查：
     * 息屏 → 亮屏 → 解锁之后，常驻建议必须回来，不能因为某一次事件的锁屏读数滞后就一直藏着。
     *
     * @param keyguardGone 这次事件是否为系统的解锁广播：是时放回暂存的建议不再看锁屏读数。
     */
    private fun onScreenOn(keyguardGone: Boolean) {
        screenInteractive = environment.isScreenInteractive()
        screenSuspended = false
        settings = BubbleSettings.from(configuration.snapshot)
        head.onScreenOn()
        head.restoreParkedSuggestions(keyguardGone = keyguardGone)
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
            isSuggestion = item?.suggestionId != null,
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
    override fun parkSuggestion(item: BubbleItem) = head.parkSuggestion(item)
    override fun restoreParkedSuggestions() = head.restoreParkedSuggestions()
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
 * 气泡内容卡对外的只读状态：灵动通知（流体云胶囊）据此给内容卡让位。
 *
 * 灵动通知是与协调器并列的另一个通知消费者，协调器的任何判定都不经过这里；这里只登记与查询，
 * 不改变内容卡、气泡与滚动通知的任何行为：
 * - [begin] / [end] 紧跟滚动通知自己的让位调用（`statusTicker.beginPreview / endPreview`），
 *   用的是同一个内容卡视图、同一份通知身份，所以灵动通知看到的内容卡状态与滚动通知一致；
 * - [attach] 记下已经启动的协调器，只用来读取「展开的堆叠是否打开」。
 *
 * 全部在主线程读写；任何入口都不向调用方抛异常。
 */
internal object BubblePreviewAccess {
    /** 内容卡开始展示的监听；在主线程回调。 */
    fun interface Listener {
        fun onPreviewBegan(identity: BubbleIdentity)
    }

    /** 已经启动的气泡协调器；尚未启动或启动失败时为 null，此时不会出现内容卡。 */
    @Volatile
    private var coordinator: BubbleCoordinator? = null

    /** 正在展示的内容卡：它的视图与所属通知的身份；没有内容卡时为 null。 */
    @Volatile
    private var shown: Shown? = null

    private class Shown(val owner: Any, val identity: BubbleIdentity)

    private val listeners = ArrayList<Listener>()

    /** 记下已经启动的协调器。 */
    fun attach(value: BubbleCoordinator) {
        coordinator = value
    }

    /** 气泡协调器是否已经启动；没有启动时不会出现内容卡。 */
    val isRunning: Boolean
        get() = coordinator != null

    /** 展开的气泡堆叠是否打开；协调器没有启动时为 false。 */
    fun isStackOpen(): Boolean = coordinator?.windows?.stack != null

    /** 内容卡开始展示：记下它的视图与通知身份，并通知监听方。 */
    fun begin(owner: Any, identity: BubbleIdentity) {
        shown = Shown(owner, identity)
        for (listener in listeners.toList()) {
            runCatching { listener.onPreviewBegan(identity) }
        }
    }

    /** 内容卡结束：只有结束的正是记下的这一张时才清掉。 */
    fun end(owner: Any) {
        if (shown?.owner === owner) shown = null
    }

    /** 正在展示的内容卡是否属于 [candidate] 的应用与用户；口径与滚动通知的让位相同。 */
    fun blocks(candidate: BubbleIdentity): Boolean {
        val present = current() ?: return false
        return FluidCloudPreviewRules.sameApp(
            packageName = present.identity.packageName,
            userId = present.identity.userId,
            candidatePackageName = candidate.packageName,
            candidateUserId = candidate.userId,
        )
    }

    fun addListener(listener: Listener) {
        if (!listeners.contains(listener)) listeners += listener
    }

    fun removeListener(listener: Listener) {
        listeners -= listener
    }

    /**
     * 仍在展示的内容卡。它的视图已经脱离窗口时按已经结束处理：
     * 收回完成的回调万一没有送达，不会一直占着让位。
     */
    private fun current(): Shown? {
        val value = shown ?: return null
        val view = value.owner as? View
        if (view != null && !view.isAttachedToWindow) {
            shown = null
            return null
        }
        return value
    }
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

    /**
     * 被「锁屏息屏」免打扰隐藏的常驻即时建议。
     *
     * 暂存中的建议不在队列里：锁屏上没有它们的窗口，堆叠与内容卡也看不到它们；
     * 亮屏并解锁后放回队尾。
     */
    val lockParking: SuggestionLockParking<BubbleItem>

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

    /** 即时建议被控制器收回：按 key 移除条目；暂存中的建议同样撤回。 */
    fun dismissSuggestionKey(key: String)

    /** 锁屏或息屏期间到达的常驻即时建议：只暂存，不进队列，也不挂窗口。 */
    fun parkSuggestion(item: BubbleItem)

    /** 亮屏并解锁后：把暂存的常驻即时建议放回队列；仍在免打扰之中时继续暂存。 */
    fun restoreParkedSuggestions()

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

/**
 * 队首气泡的状态机：决定何时显示气泡、何时换成下一条、何时收起。
 *
 * 只负责「何时应有什么」：队列中谁是队首、当前显示气泡还是内容卡、点开之后轮到哪个条目。
 * 阶段只有 [Phase] 一个字段位；窗口转移期间统一进入 [Phase.Dismissing]，此时任何异步回调都拿不到
 * 处于半开状态的窗口。
 *
 * 窗口装卸由 [BubbleWindowHost] 负责，落点、内容卡、堆叠与视图事件接线分别由 [BubbleCoordinatorLanding]、
 * [BubbleCoordinatorPreview]、[BubbleCoordinatorStack]、[BubbleCoordinatorViewCallbacks] 负责；
 * 本实现不操作 WindowManager，也不拼 Intent。队列、窗口引用、设置等共享状态与其它协作类的动作
 * 一律经 [access] 读写。
 *
 * @param access 协调器提供的共享状态与动作入口。
 * @param callbacks 气泡视图的事件接线。
 * @param landing 气泡落点的判定与运行位置的记录。
 */
internal class BubbleCoordinatorHead(
    private val context: Context,
    private val access: BubbleCoordinatorAccess,
    private val callbacks: BubbleCoordinatorViewCallbacks,
    private val landing: BubbleCoordinatorLanding,
) {
    private enum class Phase {
        Idle,
        Shown,
        Dismissing,
    }

    private var phase = Phase.Idle
    private var shownItem: BubbleItem? = null
    /** 正在退场的气泡窗口；非空期间不新建气泡，也不更新气泡内容。 */
    private var transitioning: BubbleSurfaceView? = null

    /**
     * 视图自发收起（到点收起、下甩到底）开始时记录的身份与当时的队列。
     *
     * 退场动画期间新条目只入队；收起完成时按身份移除被收起的条目，不能直接移除队首：
     * 新条目入队即成为队首，移除队首会连同新通知一起丢掉，而新通知的通知横幅已被接管抑制，
     * 气泡与通知横幅都不会出现。收起开始时已在队列的旧条目按顶替规则关闭首次内容卡，
     * 动画期间新到达的条目不受影响。
     */
    private var selfDismissKey: String? = null
    private var selfDismissQueueKeys: Set<String> = emptySet()

    /** 是否处于退场阶段：退场期间不展示内容卡，也不更新气泡内容。 */
    val isDismissing: Boolean get() = phase == Phase.Dismissing

    /** 是否有气泡窗口正在退场。 */
    val isTransitioning: Boolean get() = transitioning != null

    private val queue: BubbleQueue get() = access.queue
    private val windows: BubbleWindowHost get() = access.windows
    private val handler: Handler get() = access.handler
    private val settings: BubbleSettings get() = access.currentSettings
    private val statusTicker: StatusTickerController? get() = access.statusTicker

    private fun log(code: String, throwable: Throwable?) = access.log(code, throwable)
    private fun noticeOnlyFor(item: BubbleItem?): Boolean = access.noticeOnlyFor(item)
    private fun timeoutFor(item: BubbleItem?): BubbleTimeoutPlan = access.timeoutFor(item)
    private fun payloadBadge(item: BubbleItem): Drawable? = access.payloadBadge(item)
    private fun runItemAction(item: BubbleItem) = access.runItemAction(item)
    private fun rememberPosition(bubble: BubbleSurfaceView) = landing.rememberPosition(bubble)
    private fun updateChildren() = access.updateChildren()
    private fun dismissStack() = access.dismissStack()
    private fun showPreview() = access.showPreview()
    private fun dismissPreview(animated: Boolean) = access.dismissPreview(animated)
    private fun syncForegroundPolling() = access.syncForegroundPolling()

    /** 条目入队后的展示：没有气泡窗口时新建，已有气泡窗口时原地更新内容。 */
    fun showOrUpdate(item: BubbleItem) {
        if (windows.bubble == null && transitioning == null) {
            showHead()
        } else {
            updateShownItem(item)
        }
    }

    /** 展示队首：新建气泡窗口，挂载成功后进入 Shown。 */
    fun showHead() {
        if (phase == Phase.Dismissing) return
        if (windows.bubble != null || transitioning != null) return
        val item = queue.head ?: return
        val bubble = BubbleSurfaceView(context, BubbleAppearance(settings, access.placement))
        landing.placeBubble(bubble, item)
        bubble.setIcon(item.payload.icon)
        bubble.setAppBadge(payloadBadge(item))
        // 即时建议与「只通知」的气泡不参与吸附：拖到边缘也保持自由位置。
        applyItemPolicy(bubble, item)
        callbacks.wire(bubble)
        if (!revealBubble(bubble, item)) return
        phase = Phase.Shown
        shownItem = item
        updateChildren()
        // 是否展示交给内容卡的统一门禁判断：新到达的条目可以展示，
        // 已交互或被顶替的旧条目由 CONSUMED 拦下。
        handler.postDelayed({
            if (windows.bubble === bubble && queue.head?.identity == item.identity) {
                showPreview()
            }
        }, INITIAL_PREVIEW_DELAY_MS)
        log("BUBBLE_SHOWN_" + item.packageName + "_q" + queue.size, null)
    }

    /**
     * 挂载气泡窗口。
     *
     * @return 是否挂载成功。被拒绝时移除该条目并尝试下一条；屏幕暂停或未点亮时不继续尝试。
     */
    private fun revealBubble(bubble: BubbleSurfaceView, item: BubbleItem): Boolean {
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
            if (access.isScreenSuspended || !access.environment.isScreenInteractive()) return false
            if (item.notificationKey != null) {
                queue.remove(item.notificationKey)
                syncForegroundPolling()
            } else {
                queue.removeHead()
                syncForegroundPolling()
            }
            handler.post { showHead() }
            return false
        }
        return true
    }

    /** 已有气泡窗口时，用新入队的条目更新窗口内容。 */
    private fun updateShownItem(item: BubbleItem) {
        // Dismissing 期间窗口正在退场：新条目已经入队，更新正在退场的窗口只会把旧的内容卡
        // 改锚到新内容上再随动画一起消失；收起完成后由 showHead 统一展示新队首。
        if (phase == Phase.Dismissing) return
        val bubble = windows.bubble ?: return
        // 新消息到达时，上一条气泡如果正处于贴边收起状态，先弹回浮动位置再更换内容。
        bubble.popOut()
        shownItem = item
        // 通知与即时建议复用同一个气泡窗口：吸附能力必须按新条目重算，不能沿用上一条。
        applyItemPolicy(bubble, item)
        val timeout = timeoutFor(item)
        bubble.updateTimeout(timeout.seconds, timeout.dim, timeout.dismiss, timeout.notice)
        bubble.setIconAnimated(item.payload.icon)
        bubble.setAppBadge(payloadBadge(item))
        updateChildren()
        dismissPreview(animated = false)
        showPreview()
    }

    /** 队首离开后由下一条顶替：不新建窗口，在当前气泡上原地更换内容。 */
    fun promoteInPlace(bubble: BubbleSurfaceView, next: BubbleItem) {
        // 退场中的窗口不能再顶替内容：收起完成回调会按身份移除，并由 showHead 展示新队首。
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

    /**
     * 点开队首。
     *
     * @param burst 为真时先执行打开动作并播放爆开动画；为假时先收起气泡，退场延迟后执行打开动作。
     */
    fun activateHead(burst: Boolean) {
        val item = queue.head ?: return
        val bubble = windows.bubble ?: return
        if (phase == Phase.Dismissing) return
        // 点开气泡等于「已读」：先停止这条通知的滚动通知，再播放打开动画。
        // 用户已经交互：当前队列里的气泡（包括其它排队通知）都不再自动弹出内容卡。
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

    /** 用户下甩划掉队首。 */
    fun dismissHeadBySwipe() {
        val item = queue.head ?: return
        val bubble = windows.bubble ?: return
        if (phase == Phase.Dismissing) return
        BubblePreviewPolicy.consumeAfterInteraction(queue.snapshot())
        statusTicker?.stopFor(item.notificationKey)
        phase = Phase.Dismissing
        transitioning = bubble
        rememberPosition(bubble)
        queue.removeHead()
        // 用户亲手划掉即时建议：常亮建议据此在下一轮变暗时解除冷却。
        // 模块侧主动收起（dismissSuggestionKey、到点、免打扰）不经过这里，不会误触发。
        item.suggestionId?.let { access.suggestionController?.onSuggestionDismissedByUser(it) }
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
     * 视图开始自发收起（到点收起、下甩到底）：进入 Dismissing 并记录被收起条目的身份。
     *
     * 模块侧自身发起的收起（点开、划掉、更换队首）已经设置 transitioning，队列语义由发起方负责，
     * 这里不介入。退场动画期间 onPosted 与 enqueueSuggestion 只入队（见 [updateShownItem] 的守卫）。
     */
    fun onBubbleDismissing(bubble: BubbleSurfaceView) {
        if (transitioning === bubble || windows.bubble !== bubble) return
        if (phase == Phase.Dismissing) return
        phase = Phase.Dismissing
        selfDismissKey = shownItem?.notificationKey
        selfDismissQueueKeys = queue.snapshot().mapNotNullTo(HashSet()) { it.notificationKey }
    }

    /** 视图收起完成：模块侧发起的收起只卸下窗口，视图自发收起按身份移除条目后展示新队首。 */
    fun onBubbleDismissed(bubble: BubbleSurfaceView) {
        val dismissedKey = selfDismissKey
        val queuedAtDismiss = selfDismissQueueKeys
        selfDismissKey = null
        selfDismissQueueKeys = emptySet()
        if (shownItem == null && queue.head == null) {
            windows.forgetBubble(bubble)
            phase = Phase.Idle
            return
        }
        // 模块侧自身发起的收起（点开、更换队首）由 transitioning 拦下，不能再移除一次队首。
        if (transitioning === bubble || windows.bubble !== bubble) {
            windows.forgetBubble(bubble)
            return
        }
        // 到点或下甩收起：按被收起条目的身份移除。动画期间入队的新条目已经成为队首，
        // 直接移除队首会连同新通知一起丢掉，而新通知的通知横幅已被接管抑制，气泡与通知横幅都不会出现。
        // 到点或用户点空白收回时同样记住当前落点，下一条气泡直接出现在此处。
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

    /** 下甩到底：用户亲手清空队列，队列里的即时建议（常亮）一并解除冷却。 */
    fun dismissForBottomDrop() {
        queue.snapshot().mapNotNull { it.suggestionId }.distinct().forEach {
            access.suggestionController?.onSuggestionDismissedByUser(it)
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
     * [keepCalls] 为真时保留通话气泡：免打扰（息屏锁定、进入游戏）只应清除通知与建议，
     * 通话是持续状态，一并清除会让响铃中的来电直接消失且不再回来。
     *
     * 只收回队列里的气泡。息屏时隐藏的常驻即时建议不在队列中（见 [parkResidentSuggestions]），
     * 这里不涉及它们：是否继续保留由设置变更与场景撤回决定。
     */
    fun dismissAll(keepCalls: Boolean = false) {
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

    /**
     * 即时建议被控制器收回：按 key 移除条目，队首变化时同步气泡窗口。
     *
     * 这条建议也可能正因锁屏而暂存、不在队列里：场景结束时同样撤回，解锁后不再恢复。
     */
    fun dismissSuggestionKey(key: String) {
        access.lockParking.retract(key)?.let { hidden ->
            // 场景在锁屏期间结束：这条建议不再恢复。
            log("BUBBLE_SUGGESTION_RETRACTED_PARKED_" + hidden.suggestionId, null)
            return
        }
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
            retireAndShowHead(bubble)
        } else if (bubble == null) {
            showHead()
        }
    }

    /**
     * 收起气泡，退场结束后展示队首。
     *
     * 视图自发收起可能已经把阶段置为 Dismissing：接管收起后必须在退场结束时复位，[showHead] 才会放行。
     */
    private fun retireAndShowHead(bubble: BubbleSurfaceView) {
        transitioning = bubble
        rememberPosition(bubble)
        bubble.dismiss()
        handler.postDelayed({
            if (transitioning === bubble) transitioning = null
            windows.forgetBubble(bubble)
            phase = Phase.Idle
            showHead()
        }, TRANSITION_DELAY_MS)
    }

    /**
     * 队首已经被移除：按新队首同步气泡窗口。
     *
     * 下一条顶替时不自动弹出内容卡；没有下一条时收起当前气泡，退场结束后由 [showHead] 收尾。
     * 当前气泡没有挂到窗口或正在退场时保持现状。
     */
    fun showNextHead() {
        dismissPreview(animated = false)
        val next = queue.head
        BubblePreviewPolicy.suppressOnPromotion(next)
        val current = windows.bubble
        when {
            current != null && current.isAttached() && transitioning == null && next != null ->
                promoteInPlace(current, next)
            current != null && transitioning == null -> retireAndShowHead(current)
            current == null -> showHead()
        }
    }

    /** 挂断：移除队列里的全部通话条目，并按队首变化同步气泡窗口。 */
    fun endCallBubbles(reason: String) {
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
            current != null -> retireAndShowHead(current)
            else -> showHead()
        }
        log("BUBBLE_CALL_ENDED_" + reason, null)
    }

    /** 队列已经为空：清掉正在展示的条目，其后的收起回调只卸下窗口，不再顶替下一条。 */
    fun clearShownItem() {
        shownItem = null
    }

    /** 屏幕点亮后的窗口同步：有气泡窗口时恢复计时并重展内容卡，否则展示队列里的队首。 */
    fun onScreenOn() {
        val bubble = windows.bubble
        if (bubble != null && bubble.isAttached()) {
            val timeout = timeoutFor(queue.head)
            bubble.updateTimeout(timeout.seconds, timeout.dim, timeout.dismiss, timeout.notice)
            updateChildren()
            // 屏幕点亮后按正常逻辑重展内容卡，不因「贴边浮层」或气泡是否贴边而跳过。
            handler.postDelayed({ showPreview() }, SCREEN_ON_PREVIEW_DELAY_MS)
            return
        }
        if (queue.head != null && transitioning == null) {
            BubblePreviewPolicy.suppressOnPromotion(queue.head)
            showHead()
        }
    }

    /**
     * 息屏时把队列里的常驻即时建议移入暂存区。
     *
     * 只在开启「锁屏息屏」免打扰时有条目需要暂存（判定见 [SuggestionLockRules.onScreenOff]）。
     * 先移出队列，随后同一轮息屏处理里的 [dismissAll] 才不会把它们清除；
     * 它们不在队列里，迟到的退场回调也不会把气泡重新挂到锁屏上。
     */
    fun parkResidentSuggestions() {
        val parked = queue.snapshot().filter { isHiddenWhileLocked(it) }
        if (parked.isEmpty()) return
        val parking = access.lockParking
        parked.forEach { parking.park(it) }
        queue.prune { item ->
            parked.none { hidden -> hidden.notificationKey == item.notificationKey }
        }
        parked.forEach { log("BUBBLE_SUGGESTION_PARKED_SCREEN_OFF_" + it.suggestionId, null) }
    }

    /** 锁屏或息屏期间到达的常驻即时建议：只暂存，不进队列，也不挂窗口。 */
    fun parkSuggestion(item: BubbleItem) {
        access.lockParking.park(item)
        log("BUBBLE_SUGGESTION_PARKED_LOCKED_" + item.suggestionId, null)
        // 屏幕亮着时到达的（例如在锁屏上打开手电）：除了解锁广播，亮屏期间还有定时复查。
        scheduleParkedRestoreRetry()
    }

    /** 暂存的常驻建议还没放回时的定时复查；息屏时取消。 */
    private val parkedRestoreRetry: Runnable = Runnable { restoreParkedSuggestions(retry = true) }

    /** 息屏：暂存的建议在息屏期间不复查，下一次亮屏仍没放回时会重新安排。 */
    fun cancelParkedRestoreRetry() {
        handler.removeCallbacks(parkedRestoreRetry)
    }

    /**
     * 屏幕亮着却还有暂存的建议：隔 [PARKED_RESTORE_RETRY_MS] 再查一次（已在等待时重新计时）。
     *
     * 解锁广播之外的兜底：亮屏与解锁两个事件先后错位、锁屏读数滞后或某个广播迟到时，
     * 只要屏幕亮着，解锁后的下一次复查就会放回。暂存区已空或屏幕已息时不再安排。
     */
    private fun scheduleParkedRestoreRetry() {
        handler.removeCallbacks(parkedRestoreRetry)
        val again =
            SuggestionLockRules.recheckWhileParked(
                parked = !access.lockParking.isEmpty,
                // 现问一次屏幕状态：亮屏事件万一迟到，协调器记下的旧值不能让复查一直不启动。
                screenInteractive = access.environment.isScreenInteractive(),
                screenSuspended = access.isScreenSuspended,
            )
        if (!again) return
        handler.postDelayed(parkedRestoreRetry, PARKED_RESTORE_RETRY_MS)
    }

    /**
     * 亮屏、解锁或免打扰解除之后，把暂存的常驻即时建议放回队列。
     *
     * 仍在锁屏、息屏或其它免打扰之中时继续暂存（见 [SuggestionLockRules.onScreenOn]），并在屏幕亮着
     * 期间定时复查：解锁之后不会再有亮屏事件，不能只凭某一次事件到来时的锁屏读数决定去留。
     * 放回前按当前设置复核：建议总开关或对应类型已经关掉的不再恢复。
     * 放回队尾：队列里若还有通话气泡，它继续留在队首与气泡窗口里，暂存的建议等它结束后顶上；
     * 队列原本为空时立即展示，与一条刚到达的建议相同。
     *
     * @param keyguardGone 这次是系统的解锁广播：锁屏已经消失，读数仍说锁屏时也照常放回。
     * @param retry 这次是定时复查；只用来区分诊断日志里恢复的来路。
     */
    fun restoreParkedSuggestions(keyguardGone: Boolean = false, retry: Boolean = false) {
        val parking = access.lockParking
        if (parking.isEmpty) return
        val reason = access.environment.suggestionSuppressionReason(settings)
        val verdict =
            SuggestionLockRules.onScreenOn(
                suppressionReason = reason,
                keyguardGone = keyguardGone,
                screenInteractive = access.isScreenInteractive,
            )
        if (verdict != SuggestionLockRules.ScreenOn.RESTORE) {
            // 诊断：这次为什么还在暂存（同一原因在进程内只记一次）。
            log("BUBBLE_SUGGESTION_RESTORE_WAIT_" + reason, null)
            scheduleParkedRestoreRetry()
            return
        }
        // 诊断：按来路区分——解锁广播、定时复查，其余是普通的亮屏或免打扰解除。
        val restoredCode =
            when {
                keyguardGone -> "BUBBLE_SUGGESTION_RESTORED_UNLOCK_"
                retry -> "BUBBLE_SUGGESTION_RESTORED_RETRY_"
                else -> "BUBBLE_SUGGESTION_RESTORED_"
            }
        val headBefore = queue.head
        var restored = 0
        parking.drain().forEach { item ->
            if (keepsSuggestionUnderSettings(item)) {
                queue.addLast(item)
                restored++
                log(restoredCode + item.suggestionId, null)
            }
        }
        if (restored == 0) return
        if (headBefore == null) {
            queue.head?.let { showOrUpdate(it) }
        } else {
            // 队首与气泡窗口不变（例如仍在响铃的来电）；堆叠计数按新的队列刷新。
            updateChildren()
        }
    }

    /** 息屏时该条目是否只隐藏不清除：开启「锁屏息屏」免打扰时的常驻即时建议。 */
    private fun isHiddenWhileLocked(item: BubbleItem): Boolean =
        SuggestionLockRules.onScreenOff(
            skipLocked = settings.skipLocked,
            isCall = item.isCall,
            keepsUntilDismissed = item.keepsUntilDismissed,
        ) == SuggestionLockRules.ScreenOff.PARK

    /** 按当前设置这条即时建议是否仍然保留，与设置变更时队列里的建议同一口径（[BubbleSettingsRules]）。 */
    private fun keepsSuggestionUnderSettings(item: BubbleItem): Boolean =
        BubbleSettingsRules.keepsAfterSettingsChange(
            isCall = item.isCall,
            suggestionType = item.suggestionId?.substringBefore(":"),
            takeoverApplies = settings.takeoverFullscreen,
            suggestionsActive = settings.suggestionsActive,
            suggestionEnabled = { type -> settings.isSuggestionEnabled(type) },
            bubbleAccepts = { settings.accepts(item.identity) },
        )

    /**
     * 设置变更后队首已经不是正在展示的条目：收起当前气泡，退场结束后展示新队首。
     *
     * @return 是否进入退场；为真时当前气泡不再按新设置刷新。
     */
    fun retireShownHeadIfReplaced(): Boolean {
        val head = queue.head
        val bubble = windows.bubble ?: return false
        if (!(head == null || head.identity != shownItem?.identity)) return false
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
        return true
    }

    /** 设置变更后队首没有变化：外观、吸附能力、堆叠计数、内容卡与停留参数按新设置刷新。 */
    fun refreshShownHeadForSettings(previous: BubbleSettings, updated: BubbleSettings) {
        val head = queue.head ?: return
        val bubble = windows.bubble ?: return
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
        // 「内容浮层」关闭或「通知模式」开启后，已经展示的内容卡不再满足门禁，立即收回。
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

    /**
     * 当前设置下该条目是否允许展示内容卡。
     *
     * 只看设置决定的闸门（「内容浮层」/「通知模式」），忽略「已有内容卡」等运行期状态，
     * 供设置变更时收回已经展示的内容卡。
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

    /** 新建气泡窗口或切换通知内容时同步能否贴边的能力：普通通知可以贴边，即时建议与「只通知」不可以。 */
    private fun applyItemPolicy(bubble: BubbleSurfaceView, item: BubbleItem) {
        bubble.setDockingEnabled(
            BubbleDockPolicy.dockingAllowed(
                noticeOnly = noticeOnlyFor(item),
                isSuggestion = item.suggestionId != null,
            ),
        )
    }

    private companion object {
        /** 气泡退场后到展示下一条之间的间隔。 */
        const val TRANSITION_DELAY_MS = 240L
        /** 气泡出现后到首次尝试展示内容卡的延迟。 */
        const val INITIAL_PREVIEW_DELAY_MS = 40L
        /** 屏幕点亮后到重新尝试展示内容卡的延迟。 */
        const val SCREEN_ON_PREVIEW_DELAY_MS = 180L
        /** 屏幕亮着而暂存的常驻建议还没放回时，两次复查之间的间隔。 */
        const val PARKED_RESTORE_RETRY_MS = 1_000L
    }
}

/**
 * 堆叠：队列里有多条气泡时，展开成一排供用户选择。
 *
 * 堆叠的次序就是队列的次序（最新到达的在前），最多展示 [MAX_STACK_ITEMS] 条，条目、图标与角标一一对应。
 * 模块侧主动收起的堆叠视图会被记录，其迟到的收起回调只恢复气泡可见性。
 *
 * @param access 协调器提供的共享状态与动作入口。
 */
internal class BubbleCoordinatorStack(
    private val context: Context,
    private val access: BubbleCoordinatorAccess,
) {
    /**
     * 模块侧主动收起的堆叠视图。
     *
     * 收起后队列可能已经入队新条目，迟到的收起回调若再执行 consumeAfterInteraction 与 promoteInPlace，
     * 会消费掉新条目的首次内容卡资格，因此这类回调只恢复气泡可见性。
     * 有界保留：回调丢失时不会泄漏视图引用。
     */
    private val moduleDismissedStacks = ArrayDeque<BubbleStackOverlay>()

    private val queue: BubbleQueue get() = access.queue
    private val windows: BubbleWindowHost get() = access.windows
    private val settings: BubbleSettings get() = access.currentSettings
    private val payloads: BubblePayloadFactory get() = access.payloads

    /** 把队列前部的条目展开成一排；只有一条时不展开。 */
    fun expandStack() {
        val bubble = windows.bubble ?: return
        val source = queue.snapshot().take(MAX_STACK_ITEMS)
        if (source.size <= 1) return
        // 点按气泡、长按、上滑展开堆叠都算用户已经交互：当前队列不再自动弹出内容卡。
        BubblePreviewPolicy.consumeAfterInteraction(queue.snapshot())
        access.dismissPreview(animated = true)
        // 条目、图标、角标必须一一对应：取不到图标的条目整条跳过，
        // 不能只过滤图标列表（下标会错位，点击会命中其它条目）。
        val items = ArrayList<BubbleItem>(source.size)
        val icons = ArrayList<Drawable>(source.size)
        val badges = ArrayList<Drawable?>(source.size)
        for (item in source) {
            val icon = payloads.clone(item.payload.icon) ?: continue
            items.add(item)
            icons.add(icon)
            // 展开后每个条目都带上应用角标：一排相同的应用图标（几条链接全是同一个图标）
            // 没有角标就分不出是哪个应用。
            badges.add(payloads.clone(access.payloadBadge(item)))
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

    /**
     * 点开堆叠里的一个条目：只移除并打开该条目，其它气泡保留，但整队都不再自动弹出内容卡。
     */
    private fun openStackItem(items: MutableList<BubbleItem>, index: Int) {
        val item = items.getOrNull(index) ?: return
        val bubble = windows.bubble
        BubblePreviewPolicy.consumeAfterInteraction(queue.snapshot())
        queue.remove(item.notificationKey)
        access.syncForegroundPolling()
        access.runItemAction(item)
        updateChildren()
        // 被打开的条目不应继续留在这一排上：列表与队列各删一条，其余重新排位。
        items.removeAt(index)
        if (queue.head == null) {
            // 全部选择完毕：这一排没有剩余内容，收回堆叠并一并收掉气泡。
            dismissStack()
            access.clearShownItem()
            bubble?.let {
                it.setStackExpanded(false)
                it.visibility = View.VISIBLE
                it.dismiss()
            }
            return
        }
        // 只选中了一个条目：这一排保持展开，用户可以继续点击下一条目。
        // 收起动画本身会掉帧，也会中断展开中的特效，因此选中单个条目不触发收起。
        windows.removeStackItem(index)
    }

    /** 堆叠自行收起（点空白、空闲）或被模块侧收起后的回调。 */
    private fun onStackCollapsed(overlay: BubbleStackOverlay) {
        // 堆叠不是由模块侧收起时，必须在这里按身份清掉引用；
        // 否则 windows.stack 一直非空，之后所有内容卡都会以 SKIP_STACK 被跳过。
        // 已经被新堆叠替换时旧回调会迟到：不能改动新引用，也不能误弹内容卡。
        if (!windows.acceptsStackCollapse(overlay)) return
        windows.forgetStack(overlay)
        val moduleDismissed = moduleDismissedStacks.remove(overlay)
        val bubble = windows.bubble ?: return
        bubble.setStackExpanded(false)
        bubble.visibility = View.VISIBLE
        // 模块侧主动收起后的迟到回调只恢复可见性：队列可能已经入队新条目，
        // 此时消费或顶替会消费掉新条目的首次内容卡资格（槽空即接受的回调无法区分新旧队列）。
        if (moduleDismissed) return
        val head = queue.head
        if (head == null) {
            access.clearShownItem()
            bubble.dismiss()
            return
        }
        // 堆叠收起是用户交互的结果：收起后顶上的气泡不能再自动展开内容卡。
        BubblePreviewPolicy.consumeAfterInteraction(queue.snapshot())
        access.promoteInPlace(bubble, head)
    }

    /** 模块侧主动收起堆叠；被收起的视图记入 [moduleDismissedStacks]。 */
    fun dismissStack() {
        windows.stack?.let { overlay ->
            moduleDismissedStacks.addLast(overlay)
            while (moduleDismissedStacks.size > MAX_MODULE_DISMISSED_STACKS) {
                moduleDismissedStacks.removeFirst()
            }
        }
        windows.dismissStack()
    }

    /** 队列里不止一条时在气泡上显示堆叠计数，否则不显示。 */
    fun updateChildren() {
        val bubble = windows.bubble ?: return
        val items = queue.snapshot()
        bubble.setStackCount(if (items.size > 1) items.size else 0)
    }

    private companion object {
        /** 堆叠最多展示的条目数。 */
        const val MAX_STACK_ITEMS = 6
        /** 模块侧收起堆叠后等待迟到回调的视图上限：回调丢失时按先进先出丢弃，防止泄漏。 */
        const val MAX_MODULE_DISMISSED_STACKS = 4
    }
}

/**
 * 内容卡：在气泡旁挂载通知内容浮层，并让锚点跟随气泡。
 *
 * 是否展示由 [BubblePreviewPolicy] 的门禁决定，这里只读取运行期状态、构造视图并处理点击与收回。
 *
 * @param access 协调器提供的共享状态与动作入口。
 */
internal class BubbleCoordinatorPreview(
    private val context: Context,
    private val access: BubbleCoordinatorAccess,
) {
    private val handler: Handler get() = access.handler
    private val queue: BubbleQueue get() = access.queue
    private val windows: BubbleWindowHost get() = access.windows
    private val settings: BubbleSettings get() = access.currentSettings
    private val statusTicker: StatusTickerController? get() = access.statusTicker

    /** 内容卡展示期间反复执行：把内容卡的锚点同步到气泡的当前位置。 */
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

    /** 按内容卡门禁展示队首的内容卡；被门禁跳过时记录门禁对应的日志码。 */
    fun showPreview() {
        // 退场中的窗口不挂内容卡：内容卡会锚在即将消失的气泡上，随动画一起被收掉。
        if (access.isDismissing) return
        val item = queue.head ?: return
        val bubble = windows.bubble ?: return
        // 「贴边浮层」不参与门禁：气泡从浮动位置出现时内容卡也要直接展示。
        val skip =
            BubblePreviewPolicy.skipReason(
                previewActive = settings.previewActiveFor(item.suggestionId != null),
                isCall = item.isCall,
                noticeOnly = access.noticeOnlyFor(item),
                previewExists = windows.preview != null,
                stackOpen = windows.stack != null,
                deviceLocked = access.deviceLocked(),
                hasContent = item.payload.hasContent,
                previewConsumed = !item.previewEligible,
            )
        if (skip != null) {
            access.log(skip.logCode, null)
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
            // 点内容卡也是点开通知：整队都视为已交互，滚动通知到此为止。
            BubblePreviewPolicy.consumeAfterInteraction(queue.snapshot())
            statusTicker?.stopFor(item.notificationKey)
            if (queue.head?.identity == item.identity) {
                access.activateHead(burst = false)
            } else {
                queue.remove(item.notificationKey)
                access.syncForegroundPolling()
                access.updateChildren()
                access.runItemAction(item)
            }
        }
        preview.setOnDismissedListener {
            // 提前收回（点按、更换队首、气泡被收回）也要恢复气泡计时；已经恢复过则不会重排。
            bubble.resumeTimeout()
            statusTicker?.endPreview(preview)
            BubblePreviewAccess.end(preview)
            windows.forgetPreview(preview)
            val current = windows.bubble
            if (current === bubble) {
                bubble.playPreviewAbsorb()
                bubble.setLandingAnimationSuppressed(false)
                val head = queue.head
                if (head != null && head.identity != item.identity) {
                    bubble.setIconAnimated(head.payload.icon)
                    bubble.setAppBadge(access.payloadBadge(head))
                }
            }
        }
        // 内容卡展开期间气泡不计时；短正文确认后或长正文滚动完毕后由 settled 回调恢复。
        bubble.suspendTimeout()
        preview.setOnContentSettledListener { bubble.resumeTimeout() }
        preview.setKeepAlive(item.isCall)
        bubble.setLandingAnimationSuppressed(true)
        if (!windows.showPreview(preview, bubble.previewAnchorBounds(), settings.previewPosition)) {
            windows.forgetPreview(preview)
            bubble.resumeTimeout()
            bubble.setLandingAnimationSuppressed(false)
            access.log("BUBBLE_PREVIEW_REJECTED", preview.getShowError())
            return
        }
        statusTicker?.beginPreview(preview, item.identity)
        BubblePreviewAccess.begin(preview, item.identity)
        handler.removeCallbacks(anchorTick)
        handler.post(anchorTick)
        access.log(
            "BUBBLE_PREVIEW_SHOWN_" + item.packageName + (if (item.isCall) "_call" else "_dwell3s"),
            null,
        )
    }

    /** 收回内容卡并恢复气泡的落地动画；没有内容卡时不做处理。 */
    fun dismissPreview(animated: Boolean) {
        handler.removeCallbacks(anchorTick)
        windows.dismissPreview(animated)
        windows.bubble?.setLandingAnimationSuppressed(false)
    }

    private companion object {
        /** 内容卡展示期间同步锚点的间隔。 */
        const val ANCHOR_TICK_MS = 150L
    }
}

/**
 * 即时建议的接收与入队。
 *
 * 即时建议是与气泡通知并列的独立功能，只复用气泡窗口：不受「应用范围」名单约束，
 * 免打扰的三项里只有「游戏」与「锁屏或息屏」对它生效。剪贴板与保存文件建议由系统进程经广播送达，
 * 两个接收器必须导出（发送方在 system_server 与媒体存储进程），安全边界是 onReceive 里对发送方 UID 的校验，
 * 不是注册标志。
 *
 * @param access 协调器提供的共享状态与动作入口。
 */
internal class BubbleCoordinatorSuggestions(
    private val context: Context,
    private val access: BubbleCoordinatorAccess,
) {
    private val handler: Handler get() = access.handler
    private val settings: BubbleSettings get() = access.currentSettings

    /** 即时建议控制器回调的宿主接口。 */
    val host =
        object : ImmediateSuggestionController.Host {
            override fun isSuggestionEnabled(type: String): Boolean =
                settings.isSuggestionEnabled(type)

            override fun isNativeClipboardSuggestionAvailable(): Boolean = false

            override fun getForegroundPackage(): String? = access.environment.foregroundPackage()

            override fun showSuggestion(suggestion: ImmediateSuggestionController.Suggestion) {
                enqueueSuggestion(suggestion)
            }

            override fun dismissSuggestion(id: String) {
                access.dismissSuggestionKey("suggestion:" + id)
            }

            override fun logSuggestion(message: String, error: Throwable?) {
                log(message, error)
            }
        }

    private val clipboardReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(receiverContext: Context?, intent: Intent?) {
                if (intent?.action != ModulePreferences.ACTION_CLIPBOARD_SUGGESTION) return
                // 剪贴板建议只认 system_server（SYSTEM_UID）：合法发送方经 setShareIdentityEnabled(true)
                // 由系统背书 sentFromUid；其余来源一律丢弃，否则任意应用都可以伪造建议气泡诱导拨号或
                // 打开链接（接收器为 EXPORTED）。
                val senderUid = runCatching { sentFromUid }.getOrNull() ?: UNKNOWN_SENDER_UID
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
                // 保存文件建议只认媒体存储或系统进程。伪造来源可以让气泡弹出并拉起 MT管理器
                // 打开任意路径，而接收器是导出的，所以必须校验发送方 UID。
                val senderUid = runCatching { sentFromUid }.getOrNull() ?: UNKNOWN_SENDER_UID
                if (senderUid != Process.SYSTEM_UID && !isMediaProviderUid(senderUid)) {
                    log("BUBBLE_FILE_SAVE_SENDER_REJECTED_" + senderUid, null)
                    return
                }
                val path = intent.getStringExtra(ModulePreferences.EXTRA_FILE_SAVE_PATH) ?: return
                if (path.isEmpty()) return
                // 图片或视频文件随路径附带一张小缩略图（媒体存储进程解码）；缺失时气泡退回文件字形。
                val thumbnail =
                    runCatching {
                        intent.getParcelableExtra(
                            ModulePreferences.EXTRA_FILE_SAVE_THUMBNAIL,
                            Bitmap::class.java,
                        )
                    }.getOrNull()
                handler.post {
                    access.suggestionController?.showSavedFileSuggestion(path, thumbnail)
                }
            }
        }

    private fun log(code: String, throwable: Throwable?) = access.log(code, throwable)

    /** 注册剪贴板建议的接收器。 */
    fun registerClipboardReceiver() {
        runCatching {
            context.registerReceiver(
                clipboardReceiver,
                IntentFilter(ModulePreferences.ACTION_CLIPBOARD_SUGGESTION),
                Context.RECEIVER_EXPORTED,
            )
        }.onFailure { log("BUBBLE_CLIPBOARD_RECEIVER_FAILED", it) }
    }

    /** 注册保存文件建议的接收器。 */
    fun registerFileSaveReceiver() {
        runCatching {
            context.registerReceiver(
                fileSaveReceiver,
                IntentFilter(ModulePreferences.ACTION_FILE_SAVE_SUGGESTION),
                Context.RECEIVER_EXPORTED,
            )
        }.onFailure { log("BUBBLE_FILE_SAVE_RECEIVER_FAILED", it) }
    }

    /**
     * 该 UID 是否属于媒体存储进程。
     *
     * 媒体存储包名随版本不同（主包与 legacy 包），按 PackageManager 现解析出的 UID 比对，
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

    /** 处理 system_server 转来的一批剪贴板建议。 */
    private fun onClipboardSuggestions(
        kinds: IntArray,
        values: Array<String>,
        displays: Array<String>?,
        apps: Array<String>?,
    ) {
        if (!settings.suggestionsActive || !settings.suggestionClipboard) return
        val controller = access.suggestionController ?: return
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
        // 同一次复制可能已经由 SystemUI 自己的监听弹出过一遍：这时不能再清除它，
        // 否则「先弹出一条 → 广播再到达一批被判重复」会使气泡直接消失。
        // 去重按整批进行：一次复制可能带着多条链接，只看第一条会判错。
        if (controller.isDuplicateClipboard(controller.clipboardSignature(results))) {
            log("BUBBLE_CLIPBOARD_SUGGESTION_DUPLICATE", null)
            return
        }
        // 新的一次复制替换上一次的剪贴板建议。
        access.queue.prune { !(it.suggestionId?.startsWith("clipboard:") == true) }
        runCatching {
            controller.showClassifiedSuggestions(results)
        }.onFailure { log("BUBBLE_CLIPBOARD_SUGGESTION_FAILED", it) }
    }

    /**
     * 把一条即时建议作为临时气泡入队并展示；锁屏或息屏期间到达的常驻建议改为暂存。
     *
     * 免打扰命中时如何处置见 [SuggestionLockRules.onArrival]：一次性建议照旧丢弃；
     * 常驻建议（手电筒）在「锁屏息屏」期间只隐藏，亮屏并解锁后由队首状态机放回队列。
     */
    private fun enqueueSuggestion(suggestion: ImmediateSuggestionController.Suggestion) {
        if (!settings.suggestionsActive) return
        // 即时建议不看「应用范围」名单：名单决定的是「哪些应用的通知以气泡呈现」，
        // 而建议的来源是系统本身（常亮、文件保存的来源包是 SystemUI 或媒体存储），
        // 按来源包过滤会把这类系统级建议整条拦下。
        // 免打扰的三项里只有「游戏」与「锁屏或息屏」对建议生效：前台应用免打扰对建议没有意义
        // （建议不是某个应用的通知，来源常是系统本身），按包名比对前台只会误拦。
        val item = suggestionItem(suggestion)
        val reason = access.environment.suggestionSuppressionReason(settings)
        when (SuggestionLockRules.onArrival(suppressionReason = reason, keepsUntilDismissed = item.keepsUntilDismissed)) {
            SuggestionLockRules.Arrival.DROP -> {
                log("BUBBLE_SUGGESTION_SKIP_" + reason + "_" + suggestion.id, null)
                return
            }

            // 手电还亮着时到达的建议不丢弃：暂存到亮屏并解锁之后。
            SuggestionLockRules.Arrival.PARK -> {
                access.parkSuggestion(item)
                return
            }

            SuggestionLockRules.Arrival.SHOW -> Unit
        }
        // 建议到达时收起已经展开的堆叠，下一次展开的才是新队列。
        access.dismissStack()
        access.queue.add(item)
        access.syncForegroundPolling()
        access.showOrUpdate(item)
        log("BUBBLE_SUGGESTION_" + suggestion.id, null)
    }

    /** 把一条即时建议包装成气泡队列里的条目。 */
    private fun suggestionItem(suggestion: ImmediateSuggestionController.Suggestion): BubbleItem {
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
        return BubbleItem(
            identity = identity,
            payload = payload,
            contentIntent = null,
            directAction = suggestion.action,
            // 0 = 跟随「气泡停留」；-1 = 常驻不计时（仅手电筒建议）。
            timeoutOverride = suggestion.timeoutSeconds.takeIf { it != 0 },
            suggestionId = suggestion.id,
        )
    }

    private companion object {
        /** 取不到发送方 UID 时的取值；任何来源校验都不会放行该值。 */
        const val UNKNOWN_SENDER_UID = -1
        /** 保存文件建议的合法来源包：媒体存储主包与 legacy 包。 */
        val MEDIA_PROVIDER_PACKAGES =
            listOf(KnownPackages.MEDIA_PROVIDER, KnownPackages.MEDIA_PROVIDER_LEGACY)
    }
}

/**
 * 前台应用轮询：应用一到前台就收回它的通知气泡。
 *
 * 只在队列里存在通知气泡时运行。即时建议与前台无关，不触发轮询。
 *
 * @param access 协调器提供的共享状态与动作入口。
 */
internal class BubbleCoordinatorForegroundWatch(private val access: BubbleCoordinatorAccess) {
    private var polling = false
    private var lastForeground: BubbleEnvironmentGate.ForegroundApp? = null

    private val handler: Handler get() = access.handler

    private val pollAction: Runnable =
        Runnable {
            runCatching {
                val current = access.environment.foreground()
                if (current.packageName != null && current != lastForeground) {
                    lastForeground = current
                    dropBubblesFor(current)
                }
            }
            if (polling) handler.postDelayed(pollAction, FOREGROUND_POLL_MS)
        }

    /** 按队列里是否有通知气泡启动或停止轮询。 */
    fun syncForegroundPolling(): Unit {
        val needed = access.queue.snapshot().any { item -> item.suggestionId == null }
        if (needed && !polling) {
            polling = true
            // 先记下当前前台：开始轮询这一刻不应该把它当成「刚打开」。
            lastForeground = access.environment.foreground()
            handler.post(pollAction)
        } else if (!needed && polling) {
            polling = false
            handler.removeCallbacks(pollAction)
            lastForeground = null
        }
    }

    /** 该条目是否是 [foreground] 的普通通知气泡：排除即时建议与来电，按包名与用户精确匹配。 */
    private fun isForegroundTarget(
        item: BubbleItem,
        foreground: BubbleEnvironmentGate.ForegroundApp,
    ): Boolean =
        item.suggestionId == null &&
            !item.isCall &&
            BubbleEnvironmentGate.matchesForeground(foreground, item.packageName, item.userId)

    /**
     * 收回某个前台应用（包名与用户）的通知气泡。
     *
     * 应用已经到前台，气泡没有继续占位的意义；同一用户的同应用多条一起收。
     * 只收通知气泡：即时建议（手电筒、保持常亮等）与前台无关，响铃中的来电通知气泡
     * 不能被一并清除，主应用与分身同包名不同用户也互不误伤。
     */
    private fun dropBubblesFor(foreground: BubbleEnvironmentGate.ForegroundApp): Unit {
        val packageName = foreground.packageName ?: return
        val queue = access.queue
        val targets = queue.snapshot().filter { isForegroundTarget(it, foreground) }
        if (targets.isEmpty()) return
        val headBefore = queue.head
        targets.forEach { item ->
            access.statusTicker?.stopFor(item.notificationKey)
            queue.remove(item.notificationKey)
            syncForegroundPolling()
        }
        access.log("BUBBLE_APP_OPENED_" + packageName, null)
        if (headBefore?.let { isForegroundTarget(it, foreground) } != true) {
            access.updateChildren()
            syncForegroundPolling()
            return
        }
        access.showNextHead()
        syncForegroundPolling()
    }

    private companion object {
        /** 前台轮询间隔：只在有通知气泡时运行。 */
        const val FOREGROUND_POLL_MS = 700L
    }
}

/**
 * 来电挂断检测：队列里有通话气泡时，每 [POLL_INTERVAL_MS] 毫秒采样一次音频模式。
 *
 * 微信挂断后不撤销 VoIP 通知（日志显示其标志位一直为 ONGOING|INSISTENT、category=call），
 * 只依赖通知移除会让气泡一直留在屏幕上。是否判定挂断由 [BubbleCallAudioTracker] 决定。
 *
 * @param access 协调器提供的共享状态与动作入口。
 */
internal class BubbleCoordinatorCallWatch(
    private val context: Context,
    private val access: BubbleCoordinatorAccess,
) {
    private val audioManager by lazy {
        context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    }
    private var pollScheduled = false
    private val callAudio = BubbleCallAudioTracker()
    private val pollAction = Runnable { pollCallAudio() }

    /** 有通话气泡时开始采样；已经在采样时不重复安排。 */
    fun scheduleCallPoll() {
        if (pollScheduled) return
        pollScheduled = true
        access.handler.postDelayed(pollAction, POLL_INTERVAL_MS)
    }

    private fun pollCallAudio() {
        pollScheduled = false
        if (access.queue.snapshot().none { it.isCall }) {
            callAudio.reset()
            return
        }
        val mode = runCatching { audioManager?.mode }.getOrNull()
        val inCallAudio =
            mode == AudioManager.MODE_IN_COMMUNICATION ||
                mode == AudioManager.MODE_IN_CALL
        if (callAudio.sample(inCallAudio)) {
            access.endCallBubbles("audio_idle")
            return
        }
        pollScheduled = true
        access.handler.postDelayed(pollAction, POLL_INTERVAL_MS)
    }

    private companion object {
        /** 音频模式的采样间隔。 */
        const val POLL_INTERVAL_MS = 1_000L
    }
}

/**
 * 设置与免打扰变化后的同步：设置快照变更、游戏模式开关变更。
 *
 * 设置实时生效：快照一变就重新计算哪些条目应保留，并把不再符合设置的气泡与内容卡收回；
 * 进入游戏模式时收回屏幕上已有的气泡，退出游戏后新通知照常出气泡。
 *
 * @param context 被注入进程（SystemUI）的上下文，用于注册游戏模式观察者。
 * @param handler 主线程 Handler；游戏模式观察者与延迟任务都经它投递。
 * @param access 协调器提供的共享状态与动作入口。
 */
internal class BubbleCoordinatorSettingsSync(
    private val context: Context,
    private val handler: Handler,
    private val access: BubbleCoordinatorAccess,
) {
    /** 游戏模式开关变化时清掉环境缓存的判定，并在开启「游戏」免打扰时收回气泡。 */
    private val gameModeObserver =
        object : ContentObserver(handler) {
            override fun onChange(selfChange: Boolean) {
                handler.post {
                    access.environment.invalidateGameCache()
                    // 游戏免打扰解除后，息屏期间暂存的常驻建议可以恢复；仍在锁屏或仍处于游戏免打扰时继续暂存。
                    access.restoreParkedSuggestions()
                    if (!access.currentSettings.skipGame) return@post
                    if (access.environment.isGameMode()) {
                        access.dismissAll(keepCalls = true)
                        access.statusTicker?.removeAll()
                        access.log("BUBBLE_DISMISSED_GAME_MODE", null)
                    }
                }
            }
        }

    /** 注册游戏模式开关的观察者。 */
    fun registerGameModeObserver() {
        runCatching {
            context.contentResolver.registerContentObserver(
                BubbleEnvironmentGate.gameModeUri(context),
                false,
                gameModeObserver,
            )
        }.onFailure { access.log("BUBBLE_GAME_OBSERVER_FAILED", it) }
    }

    /**
     * 设置快照变更后的同步。
     *
     * 队列按条目类型剪枝：通话只认「来电通知」接管，即时建议只认建议总开关与对应类型开关，
     * 普通通知才受「应用范围」名单约束（[BubbleSettings.accepts] 已含气泡通知总闸）。
     */
    fun applySettings(next: ModuleSettingsSnapshot) {
        val updated = BubbleSettings.from(next)
        val previous = access.replaceSettings(updated)
        if (updated.active != previous.active) {
            access.log(if (updated.active) "BUBBLE_FEATURE_ON" else "BUBBLE_FEATURE_OFF", null)
        }
        access.statusTicker?.applySettings(updated)
        access.windows.preview?.setScrollSpeed(updated.statusScrollSpeed)
        // 保持常亮建议的轮询跟随开关：关闭后立即停止，并释放已经取得的常亮。
        access.suggestionController?.onSettingsChanged()
        val queue = access.queue
        // 队列里的条目与息屏时暂存的常驻建议按同一口径保留：建议总开关或对应类型关掉后，暂存的建议不再恢复。
        val keeps: (BubbleItem) -> Boolean = { item ->
            BubbleSettingsRules.keepsAfterSettingsChange(
                isCall = item.isCall,
                suggestionType = item.suggestionId?.substringBefore(":"),
                takeoverApplies = updated.takeoverFullscreen,
                suggestionsActive = updated.suggestionsActive,
                suggestionEnabled = { type -> updated.isSuggestionEnabled(type) },
                bubbleAccepts = { updated.accepts(item.identity) },
            )
        }
        queue.prune(keeps)
        access.lockParking.retain(keeps)
        // 设置变化后免打扰可能已不再生效（例如关掉了「游戏」或「锁屏息屏」）：此时把暂存的建议恢复显示。
        access.restoreParkedSuggestions()
        if (!updated.active && queue.head == null) {
            // 队列已空但窗口可能仍在（例如刚切换开关时），一并收回，避免留下孤儿气泡。
            if (previous.active || access.windows.bubble != null) access.dismissAll(keepCalls = false)
            return
        }
        if (access.retireShownHeadIfReplaced()) return
        access.refreshShownHeadForSettings(previous, updated)
    }
}

/**
 * 通知管线的安装器：只负责挂监听、把事件投到主线程。
 *
 * 与队列/窗口分开后，这里可以整段跳过（例如白名单为空时）而不影响其它部分；
 * 出现问题也能在一屏内读完。
 *
 * 同一条管线可以服务多个消费者：气泡通知与滚动通知共用一个 sink，流体云通知另建一个实例接在同样的方法上。
 * 每个消费者必须经 [install] 的 `idPrefix` 参数使用自己的钩子 id 前缀。libxposed 的钩子 id
 * 以「同一方法 + 同一模块」为作用域，id 相同的再次挂钩是**替换**先前的钩子而不是叠加
 * （LSPosed 的 HookBuilder 实现命中同 id 的旧钩子时直接覆盖）。后装的消费者若沿用 `free.bubble.*`，
 * 会把气泡通知的 posted / removed / connected 三个钩子全部顶掉：气泡通知与滚动通知从此收不到任何通知事件。
 */
internal class BubblePipeline(
    private val module: XposedModule,
    private val handler: Handler,
    private val logger: (code: String, throwable: Throwable?) -> Unit,
) {
    interface Sink {
        fun onPosted(sbn: StatusBarNotification)

        fun onRemoved(sbn: StatusBarNotification, reason: Int)

        /**
         * 监听连接后的补扫：通知早已到达，只是本进程启动晚了，不是一次新的到达。
         *
         * 默认与 [onPosted] 同样处理（气泡通知据此补上开机后已存在的通知）；只响应「刚到达」的消费者
         * 可以覆盖它，把补扫排除在外。
         */
        fun onRescanned(sbn: StatusBarNotification) {
            onPosted(sbn)
        }
    }

    /**
     * 挂上通知监听，返回装上的钩子数。
     *
     * @param idPrefix 钩子 id 前缀，见类说明。气泡通知保持默认值 [ID_PREFIX]，其余消费者必须传入自己的前缀。
     * @param logPrefix 本实例日志码的前缀，与 [idPrefix] 配套：日志里能分辨每个消费者各装了几个钩子。
     */
    fun install(
        classLoader: ClassLoader,
        sink: Sink,
        idPrefix: String = ID_PREFIX,
        logPrefix: String = LOG_PREFIX,
    ): Int {
        var count = 0
        for (className in LISTENER_CLASSES) {
            val listenerClass =
                runCatching { Class.forName(className, false, classLoader) }.getOrNull() ?: continue
            count +=
                installPosted(listenerClass, sink, idPrefix) +
                    installConnected(listenerClass, sink, idPrefix, logPrefix) +
                    installRemoved(listenerClass, sink, idPrefix)
            if (count > 0) break
        }
        logger(logPrefix + "_PIPELINE_HOOKS_" + count, null)
        return count
    }

    private fun installPosted(listenerClass: Class<*>, sink: Sink, idPrefix: String): Int {
        var count = 0
        for (method in listenerClass.declaredMethods) {
            if (method.name != "onNotificationPosted") continue
            val parameters = method.parameterTypes
            if (parameters.isEmpty()) continue
            if (!StatusBarNotification::class.java.isAssignableFrom(parameters[0])) continue
            method.apply { isAccessible = true }
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId(idPrefix + ".posted." + method.parameterCount)
                .intercept { hookCall ->
                    val proceeded = hookCall.proceed()
                    (hookCall.args?.firstOrNull() as? StatusBarNotification)?.let { sbn ->
                        handler.post { sink.onPosted(sbn) }
                    }
                    proceeded
                }
            count++
        }
        return count
    }

    private fun installRemoved(listenerClass: Class<*>, sink: Sink, idPrefix: String): Int {
        // ColorOS 会同时声明多个 onNotificationRemoved 重载；取参数最多的重载（reason 在最后）。
        val method =
            listenerClass.declaredMethods
                .filter {
                    it.name == "onNotificationRemoved" &&
                        it.parameterTypes.isNotEmpty() &&
                        StatusBarNotification::class.java.isAssignableFrom(it.parameterTypes[0])
                }
                .maxByOrNull { it.parameterCount }
                ?: return 0
        method.apply { isAccessible = true }
        module
            .hook(method)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId(idPrefix + ".removed")
            .intercept { hookCall ->
                val proceeded = hookCall.proceed()
                (hookCall.args.firstOrNull() as? StatusBarNotification)?.let { sbn ->
                    val reason = hookCall.args?.filterIsInstance<Int>()?.lastOrNull() ?: -1
                    handler.post { sink.onRemoved(sbn, reason) }
                }
                proceeded
            }
        return 1
    }

    private fun installConnected(
        listenerClass: Class<*>,
        sink: Sink,
        idPrefix: String,
        logPrefix: String,
    ): Int {
        val method = findMethod(listenerClass, "onListenerConnected", 0) ?: return 0
        method.apply { isAccessible = true }
        module
            .hook(method)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId(idPrefix + ".connected")
            .intercept { hookCall ->
                val proceeded = hookCall.proceed()
                val listener = hookCall.thisObject
                handler.post { rescan(listener, sink, logPrefix) }
                proceeded
            }
        return 1
    }

    /** 进程启动晚于通知到达时补扫一次，避免漏掉开机后已存在的通知。 */
    private fun rescan(listener: Any?, sink: Sink, logPrefix: String) {
        if (listener == null) return
        runCatching {
            val method = findMethod(listener.javaClass, "getActiveNotifications", 0) ?: return
            method.apply { isAccessible = true }
            val active = method.invoke(listener) as? Array<*> ?: return
            active.forEach { item ->
                (item as? StatusBarNotification)?.let(sink::onRescanned)
            }
            logger(logPrefix + "_RESCAN_" + active.size, null)
        }.onFailure { logger(logPrefix + "_RESCAN_FAILED", it) }
    }

    private fun findMethod(type: Class<*>, name: String, parameterCount: Int): Method? {
        var current: Class<*>? = type
        while (current != null && current != Any::class.java) {
            current.declaredMethods.firstOrNull {
                it.name == name && it.parameterCount == parameterCount
            }?.let { return it }
            current = current.superclass
        }
        return null
    }

    private companion object {
        /** 气泡通知的钩子 id 前缀；滚动通知与它共用同一个 sink，不单独挂钩。 */
        const val ID_PREFIX = "free.bubble"

        /** 气泡通知这条管线的日志码前缀。 */
        const val LOG_PREFIX = "BUBBLE"

        val LISTENER_CLASSES =
            listOf(
                "com.android.systemui.statusbar.NotificationListener",
                "com.android.systemui.statusbar.phone.NotificationListenerWithPlugins",
                "com.oplus.systemui.statusbar.NotificationListener",
                "com.oplus.systemui.statusbar.phone.NotificationListenerWithPlugins",
                "com.oplus.systemui.statusbar.notification.NotificationListener",
            )
    }
}

/**
 * 通知 → 气泡内容的唯一转换点。
 *
 * 图标优先级与系统通知一致：大图标 > 会话头像 > 快捷方式图标 > 应用图标 > 小图标。
 * 分身通知用该用户的 LauncherApps 取 badged icon，主应用与分身因此看起来是同一个
 * 应用、不同实例。任何一步失败都退回下一级，绝不抛异常给通知监听线程。
 */
internal class BubblePayloadFactory(private val context: Context) {
    private val density: Int
        get() = context.resources.displayMetrics.densityDpi

    private val launcherApps: LauncherApps?
        get() = context.getSystemService(LauncherApps::class.java)

    fun build(sbn: StatusBarNotification): BubblePayload {
        val packageName = sbn.packageName
        val notification = sbn.notification
        val user = sbn.user
        val userContext = userContext(user)
        val packageContext =
            runCatching { userContext.createPackageContext(packageName, 0) }.getOrNull()
                ?: userContext
        val appActivity = activityOf(packageName, user)
        val label =
            runCatching { appActivity?.label?.toString()?.trim() }.getOrNull()
                ?.takeIf { it.isNotEmpty() }
                ?: runCatching {
                    launcherApps?.getApplicationInfo(packageName, 0, user)
                        ?.loadLabel(context.packageManager)
                        ?.toString()
                        ?.trim()
                }.getOrNull()?.takeIf { it.isNotEmpty() }
                ?: packageName
        val appIcon =
            runCatching { appActivity?.getBadgedIcon(density) }.getOrNull()
                ?: runCatching {
                    context.packageManager.getApplicationInfo(packageName, 0)
                        .loadIcon(context.packageManager)
                }.getOrNull()
        // 气泡中心图标优先使用无角标的应用图标：
        // 带角标的那张是「图标 + 小角标」合成的位图，图标本体在画布内有缩进，
        // 直接画进圆形气泡时圆形裁剪覆盖不到它，结果呈方形。角标由 appBadge 单独绘制。
        val plainAppIcon =
            runCatching {
                userContext.packageManager.getApplicationInfo(packageName, 0)
                    .loadIcon(userContext.packageManager)
            }.getOrNull()
        // 头像（大图）优先：取到时中心显示头像，右下角显示应用角标。
        val avatarIcon =
            runCatching { notification.getLargeIcon()?.loadDrawable(packageContext) }.getOrNull()
                ?: personIcon(notification, packageContext)
                ?: shortcutIcon(sbn)
        // 无头像时使用通知内的图标（通知中心展示的那张），不取桌面启动器的合成图标：
        // 后者为容纳角标整体缩小过，画进气泡会偏小且呈方形。
        val notificationIcon =
            runCatching { notification.getSmallIcon()?.loadDrawable(packageContext) }.getOrNull()
        val icon =
            avatarIcon
                ?: notificationIcon
                ?: plainAppIcon
                ?: appIcon
                ?: runCatching { context.getDrawable(android.R.drawable.sym_def_app_icon) }.getOrNull()
        val extras = notification.extras
        val title: String
        val body: String
        if (extras == null) {
            title = ""
            body = ""
        } else {
            val messages =
                runCatching {
                    extras.getParcelableArray(EXTRA_MESSAGES)
                        ?.let { Notification.MessagingStyle.Message.getMessagesFromBundleArray(it) }
                }.getOrNull().orEmpty()
            var resolvedTitle =
                extras.getCharSequence(EXTRA_CONVERSATION_TITLE)
                    ?: extras.getCharSequence(EXTRA_TITLE)
            var resolvedBody: CharSequence? = null
            val last = messages.lastOrNull()
            if (last != null) {
                resolvedBody = last.text
                if (TextUtils.isEmpty(resolvedTitle)) {
                    resolvedTitle = last.senderPerson?.name
                }
            }
            if (TextUtils.isEmpty(resolvedBody)) {
                resolvedBody = extras.getCharSequence(EXTRA_BIG_TEXT)
            }
            if (TextUtils.isEmpty(resolvedBody)) {
                resolvedBody = extras.getCharSequence(EXTRA_TEXT)
            }
            if (TextUtils.isEmpty(resolvedBody)) {
                resolvedBody = extras.getCharSequence(EXTRA_SUB_TEXT)
            }
            title = resolvedTitle?.toString().orEmpty()
            body = resolvedBody?.toString().orEmpty()
        }
        // 取不到头像时中心图标就是应用图标，不再叠加右下角角标。
        return BubblePayload(
            icon,
            appIcon,
            label,
            title,
            body,
            showAppBadge = avatarIcon != null,
            iconIsApp = avatarIcon == null,
        )
    }

    /** 同一张 Drawable 被多个气泡共享时，动画会互相改 bounds；取一份可变的副本。 */
    fun clone(drawable: Drawable?): Drawable? {
        if (drawable == null) return null
        val state = drawable.constantState ?: return drawable
        return runCatching {
            state.newDrawable(context.resources).mutate()
        }.getOrElse { drawable }
    }

    private fun activityOf(packageName: String, user: UserHandle) =
        runCatching {
            launcherApps?.getActivityList(packageName, user)?.firstOrNull()
        }.getOrNull()

    /**
     * 分身上下文：`createContextAsUser` 是隐藏 API，但 SystemUI（uid 1000）属于平台调用方，
     * 反射可用；失败就退回 SystemUI 自己的上下文——图标可能落回主应用，但不影响通知本身。
     */
    private fun userContext(user: UserHandle): Context {
        if (user == Process.myUserHandle()) return context
        return OemReflection.contextAsUser(context, user) ?: context
    }

    private fun personIcon(notification: Notification, packageContext: Context): Drawable? {
        val extras = notification.extras ?: return null
        val messages =
            runCatching {
                extras.getParcelableArray(EXTRA_MESSAGES)
                    ?.let { Notification.MessagingStyle.Message.getMessagesFromBundleArray(it) }
            }.getOrNull().orEmpty()
        for (index in messages.indices.reversed()) {
            val icon = messages[index].senderPerson?.icon ?: continue
            val drawable = runCatching { icon.loadDrawable(packageContext) }.getOrNull()
            if (drawable != null) return drawable
        }
        val people =
            runCatching {
                extras.getParcelableArrayList(EXTRA_PEOPLE_LIST, Person::class.java)
            }.getOrNull().orEmpty()
        for (person in people) {
            val icon = person?.icon ?: continue
            val drawable = runCatching { icon.loadDrawable(packageContext) }.getOrNull()
            if (drawable != null) return drawable
        }
        return null
    }

    private fun shortcutIcon(sbn: StatusBarNotification): Drawable? {
        val shortcutId = sbn.notification.shortcutId
        if (TextUtils.isEmpty(shortcutId)) return null
        return runCatching {
            val apps = launcherApps ?: return null
            val query =
                LauncherApps.ShortcutQuery()
                    .setPackage(sbn.packageName)
                    .setShortcutIds(listOf(shortcutId))
                    .setQueryFlags(SHORTCUT_QUERY_FLAGS)
            val shortcuts: List<ShortcutInfo>? = apps.getShortcuts(query, sbn.user)
            val shortcut = shortcuts?.firstOrNull() ?: return null
            apps.getShortcutIconDrawable(shortcut, density)
        }.getOrNull()
    }

    private companion object {
        const val SHORTCUT_QUERY_FLAGS = 19
        const val EXTRA_MESSAGES = "android.messages"
        const val EXTRA_CONVERSATION_TITLE = "android.conversationTitle"
        const val EXTRA_TITLE = "android.title"
        const val EXTRA_BIG_TEXT = "android.bigText"
        const val EXTRA_TEXT = "android.text"
        const val EXTRA_SUB_TEXT = "android.subText"
        const val EXTRA_PEOPLE_LIST = "android.people.list"
    }
}

/** 一条通知在气泡里需要的全部内容；由 [BubblePayloadFactory] 一次算好。 */
internal data class BubblePayload(
    val icon: Drawable?,
    val appIcon: Drawable?,
    val appName: String,
    val title: String,
    val body: String,
    /**
     * 是否显示右下角的应用角标。
     *
     * 仅取到大图头像时显示（头像 + 应用角标是消息类气泡的常规形态）；
     * 取不到头像时中心图标本身就是应用图标，再叠加同样角标属于重复且视觉杂乱。
     */
    val showAppBadge: Boolean = true,
    /**
     * 中心图标是否就是「应用图标」（没取到头像）。
     *
     * 应用图标位图通常自带留白/白底，直接绘制会偏小且呈方形；
     * 这类图标绘制时需放大铺满圆形，边角由圆形裁剪去除。
     */
    val iconIsApp: Boolean = false,
) {
    val hasContent: Boolean get() = title.isNotEmpty() || body.isNotEmpty()
}

/** 队列条目：身份 + 内容 + 打开入口。 */
internal data class BubbleItem(
    val identity: BubbleIdentity,
    val payload: BubblePayload,
    val contentIntent: PendingIntent?,
    /** 即时建议：点气泡时直接执行，不走通知/启动。 */
    val directAction: (() -> Unit)? = null,
    /**
     * 建议停留覆盖：null/0 跟随「气泡停留」设置；-1 常驻不计时。
     *
     * -1 仅手电筒建议使用：手电亮着期间「关闭手电筒」入口必须一直在，
     * 到点收起会让用户找不到关灯入口；只在关灯或用户划掉时收回。
     */
    val timeoutOverride: Int? = null,
    /** 建议 id（如 flashlight / clipboard:phone）；普通通知为 null。 */
    val suggestionId: String? = null,
    /**
     * 通话类通知（category=call / voip 通道）。
     *
     * 通话是特殊状态：用户没接听、或对方没挂断时，气泡与内容卡都不能自动收起/变暗，
     * 否则来电提示会在响铃中途消失。等通知被移除（接听/挂断/用户划掉）再收。
     */
    val isCall: Boolean = false,
) {
    /**
     * 是否仍允许自动展示内容卡。
     *
     * 新到达的通知为 true；一旦用户点开/展开堆叠/点击堆叠条目/打开内容卡/滑走，或该气泡
     * 只是队首离开后顶上来的旧条目，就置为 false。被消费后的气泡仍可点击、仍留在队列/堆叠里，
     * 但后续 promotion、堆叠收起、贴边补弹、设置同步都不得再自动弹出内容卡。
     */
    var previewEligible: Boolean = true

    val notificationKey: String? get() = identity.notificationKey
    val packageName: String get() = identity.packageName
    val userId: Int get() = identity.userId

    /** 常驻建议（-1，仅手电筒）：不参与「气泡停留」计时，见 [timeoutOverride]。 */
    val keepsUntilDismissed: Boolean
        get() = timeoutOverride == ImmediateSuggestionController.KEEP_UNTIL_DISMISSED
}

/**
 * 通知被系统移除时，气泡是否一并收回。
 *
 * 仅按「用户主动清除」一类原因判定；应用自行 cancel 刚发出的通知（进度、临时提示）
 * 不代表用户已查看，气泡保留。该策略为纯函数，可单测。
 */
internal object BubbleRemovalPolicy {
    fun shouldDrop(reason: Int): Boolean =
        when (reason) {
            // 用户主动清除类原因码：REASON_CLICK / CANCEL / CANCEL_ALL / USER_STOPPED / PACKAGE_BANNED /
            // 其余清除类原因码：LISTENER_CANCEL(_ALL) / GROUP_SUMMARY_CANCELED / CLEAR_DATA / CHANNEL_BANNED /
            // SNOOZED / TIMEOUT / OEM 变体
            1, 2, 3, 6, 7, 10, 11, 12, 15, 16, 17, 18, 19, 20, 21 -> true
            // 13(GROUP_OPTIMIZATION)/14(PACKAGE_SUSPENDED) 是系统整理/挂起，8/9 是应用自行 cancel，
            // 都不是用户主动清除，气泡保留。
            // 负数来自没有 reason 的回调（原生流体云那条），按用户清除处理。
            else -> reason < 0
        }
}

/**
 * 气泡队列：纯数据结构，不碰 View、不碰窗口。
 *
 * 队首为当前显示的气泡；其余在后排队。[add] 先移除同 key 的旧条目，
 * 因此同一条通知更新不会产生第二颗气泡。上限 64 条。
 *
 * 同 key 判定只用 `notificationKey`：同一条通知的更新与移除都靠它定位，
 * 白名单/分身判定则在 [BubbleSettings.accepts] 里按身份做，两件事不混在队列里。
 */
internal class BubbleQueue(private val capacity: Int = 64) {
    private val entries = ArrayDeque<BubbleItem>()

    val size: Int get() = entries.size
    val head: BubbleItem? get() = entries.firstOrNull()

    fun snapshot(): List<BubbleItem> = entries.toList()

    /** 同 key 去重后放到队首。 */
    fun add(item: BubbleItem) {
        item.notificationKey?.let { key -> entries.removeAll { it.notificationKey == key } }
        entries.addFirst(item)
        while (entries.size > capacity) entries.removeLast()
    }

    /**
     * 同 key 去重后放到队尾：用于放回息屏期间暂存的条目。
     *
     * 暂存的条目早于队列里现有的条目到达。排在队尾，响铃中的通话气泡继续留在队首与气泡窗口里，
     * 放回的建议等它结束后再顶上。
     */
    fun addLast(item: BubbleItem) {
        item.notificationKey?.let { key -> entries.removeAll { it.notificationKey == key } }
        entries.addLast(item)
        while (entries.size > capacity) entries.removeLast()
    }

    fun removeHead(): BubbleItem? = entries.removeFirstOrNull()

    fun remove(key: String?): BubbleItem? {
        if (key == null) return null
        val removed = entries.firstOrNull { it.notificationKey == key } ?: return null
        entries.remove(removed)
        return removed
    }

    fun clear() = entries.clear()

    fun prune(keep: (BubbleItem) -> Boolean) {
        entries.removeAll { !keep(it) }
    }
}

/**
 * 单槽浮层引用（纯逻辑，可在 JVM 单测里直接验证）。
 *
 * 协调器只通过窗口宿主持有「当前这一张」浮层。浮层自己收起（堆叠行点空白 / 空闲超时）
 * 时会异步回调协调器，所以宿主必须能在回调里按身份清掉引用；否则引用会永久指向已经
 * 离开 WindowManager 的旧视图，后续内容卡会一直按「堆叠仍展开」被跳过。
 *
 * 回调只应处理仍属于本槽的视图：被宿主主动收回（[remove] 已清空）或仍是当前视图时
 * 接受；若槽位已经换成了更新的视图，旧视图迟到的回调不能再清掉新引用。
 */
internal class BubbleOverlaySlot<T : Any> {
    var current: T? = null
        private set

    fun install(view: T) {
        current = view
    }

    fun forget(view: T) {
        if (current === view) current = null
    }

    fun remove(): T? {
        val view = current
        current = null
        return view
    }

    fun acceptsCollapse(view: T): Boolean = current == null || current === view
}

/**
 * 窗口宿主：**唯一**持有三类浮层引用的地方。
 *
 * 职责只有“同一时刻每类窗口最多一个”和“任何 WMS 异常不外抛”。气泡的显示时机、
 * 队列语义、点击行为都在 Coordinator 里——这里不判断业务，只保证装/卸幂等。
 */
internal class BubbleWindowHost(private val logger: (code: String, throwable: Throwable?) -> Unit) {
    private var bubbleView: BubbleSurfaceView? = null
    private val stackSlot = BubbleOverlaySlot<BubbleStackOverlay>()
    private var previewView: NotificationPreviewView? = null

    val bubble: BubbleSurfaceView? get() = bubbleView
    val stack: BubbleStackOverlay? get() = stackSlot.current
    val preview: NotificationPreviewView? get() = previewView

    fun showBubble(
        view: BubbleSurfaceView,
        timeoutSeconds: Int,
        dimOnTimeout: Boolean,
        dismissOnTimeout: Boolean,
        noticeOnly: Boolean,
    ): Boolean {
        if (bubbleView != null && bubbleView !== view) {
            runCatching { bubbleView?.dismiss() }
        }
        val shown =
            runCatching {
                view.show(timeoutSeconds, dimOnTimeout, dismissOnTimeout, noticeOnly)
            }.getOrElse {
                logger("BUBBLE_WINDOW_ADD_FAILED", it)
                false
            }
        bubbleView = if (shown) view else null
        return shown
    }

    fun forgetBubble(view: BubbleSurfaceView) {
        if (bubbleView === view) bubbleView = null
    }

    fun showStack(overlay: BubbleStackOverlay): Boolean {
        val existing = stackSlot.remove()
        if (existing != null && existing !== overlay) {
            runCatching { existing.dismiss() }
        }
        val shown =
            runCatching { overlay.show() }.getOrElse {
                logger("BUBBLE_STACK_SHOW_FAILED", it)
                false
            }
        if (shown) stackSlot.install(overlay)
        return shown
    }

    /** 展开列表中被打开的条目：从该排移除，其余重新排位。 */
    fun removeStackItem(index: Int) {
        stackSlot.current?.removeItem(index)
    }

    /** 堆叠行自行收起后清掉宿主引用；只有仍是当前视图（或已由 dismissStack 清空）才处理。 */
    fun acceptsStackCollapse(overlay: BubbleStackOverlay): Boolean =
        stackSlot.acceptsCollapse(overlay)

    fun forgetStack(overlay: BubbleStackOverlay) {
        stackSlot.forget(overlay)
    }

    fun dismissStack() {
        val overlay = stackSlot.remove() ?: return
        runCatching { overlay.dismiss() }
    }

    fun showPreview(overlay: NotificationPreviewView, anchor: Rect, position: Int): Boolean {
        val shown =
            runCatching { overlay.show(anchor, position) }.getOrElse {
                logger("BUBBLE_PREVIEW_SHOW_FAILED", it)
                false
            }
        previewView = if (shown) overlay else null
        return shown
    }

    fun forgetPreview(overlay: NotificationPreviewView) {
        if (previewView === overlay) previewView = null
    }

    fun dismissPreview(animated: Boolean) {
        val overlay = previewView ?: return
        previewView = null
        runCatching {
            if (animated) overlay.dismiss() else overlay.removeImmediately()
        }
    }
}

/**
 * 按身份打开通知对应的实例。
 *
 * 分身的关键不是「用包名启动」，而是让这次启动带上 ColorOS 多应用的两个内部标记：
 * `oplus.intent.extra.cached_userId`（钉住实例）和 `OPLUS_FLAG_MULTI_APP_SKIP_CHOOSER`
 *（不要弹「选择打开的应用」）。只调 `LauncherApps.startMainActivity` 会正常打开，
 * 但系统仍会先弹出分身选择器——用户点击气泡时出现三个微信即由此产生。
 *
 * 打开顺序由 `logic/bubble/BubbleRules.kt` 的 `BubbleOpenRules` 给出，[open] 按入口表逐项执行：
 * 分身先走通知自己的深链；取不到时依次退回厂商小窗入口、目标用户的 PendingIntent、
 * 目标用户上下文、LauncherApps，最后才用 contentIntent 兜底；主应用先走 contentIntent，
 * 取不到时依次退到目标用户上下文与 LauncherApps。
 */
internal class BubbleLauncher(
    private val context: Context,
    private val logger: (code: String, throwable: Throwable?) -> Unit,
) {
    private val launcherApps: LauncherApps?
        get() = context.getSystemService(LauncherApps::class.java)

    fun open(item: BubbleItem): Boolean {
        val identity = item.identity
        // 先留一个时间戳：气泡点开小窗时，数量满了要让旧窗口退成迷你窗，而不是被关掉。
        markBubbleOpen()
        val opened =
            BubbleOpenRules.open(identity.isClone) { step ->
                when (step) {
                    BubbleOpenStep.CLONE_DEEP_LINK -> openCloneDeepLink(item)
                    BubbleOpenStep.ZOOM_WINDOW -> startZoomWindow(identity)
                    BubbleOpenStep.PENDING_INTENT_AS_USER -> startAsUserViaPendingIntent(identity)
                    BubbleOpenStep.USER_CONTEXT -> openInUserContext(identity)
                    BubbleOpenStep.MAIN_ACTIVITY -> startMainActivity(identity)
                    BubbleOpenStep.CONTENT_INTENT -> sendContentIntent(item.contentIntent, identity)
                }
            }
        if (!opened) logger("BUBBLE_OPEN_FAILED_" + identity.whitelistKey, null)
        return opened
    }

    private fun markBubbleOpen() {
        runCatching {
            android.provider.Settings.Global.putLong(
                context.contentResolver,
                ModulePreferences.KEY_BUBBLE_OPEN_AT,
                SystemClock.elapsedRealtime(),
            )
        }
    }

    /**
     * 分身深链：用通知里那个原始 Intent，在分身用户上下文里重建 PendingIntent 再发送。
     *
     * 分身通知的 `contentIntent` 由分身实例签发，但 SystemUI 手里只有不透明的 PendingIntent，
     * 直接 `send()` 会按它的签发用户落到主应用，会话参数也拿不到。原始 Intent 由 system_server
     * 在通知入库时捕获（见 `hook/notification/NotifBundleHook.kt`），这里只做「取回 + 以目标用户
     * 重建 + 发送」，与通知中心点击那条已经跑通的系统路径同构。
     *
     * 取不到就返回 false，由调用方退回原有启动方式：这是纯增益分支，失败不改变现状。
     */
    private fun openCloneDeepLink(item: BubbleItem): Boolean {
        val identity = item.identity
        val notificationKey = item.notificationKey
        if (notificationKey.isNullOrEmpty()) return false
        val raw =
            runCatching {
                Settings.Global.getString(
                    context.contentResolver,
                    ModulePreferences.KEY_CLONE_DEEP_LINK,
                )
            }.getOrNull()
        val link =
            CloneDeepLinkStore.lookup(
                raw,
                notificationKey,
                identity.userId,
                System.currentTimeMillis(),
            )
        val entry = link.entry
        if (entry == null) {
            logger("BUBBLE_DEEPLINK_MISS_" + link.reason + "_" + identity.whitelistKey, null)
            return false
        }
        return runCatching {
            val intent = entry.intent
            // 与分身的其他启动入口用同一套多应用标记：钉住实例、跳过「选择打开的应用」。
            applyMultiAppHint(intent, entry.userId)
            val pending = activityPendingAsUser(intent, entry.userId) ?: return false
            pending.send()
            logger("BUBBLE_OPEN_CLONE_DEEPLINK_" + identity.whitelistKey, null)
            true
        }.getOrElse {
            val cause = it.cause ?: it
            logger(
                "BUBBLE_OPEN_CLONE_DEEPLINK_FAILED_" + identity.whitelistKey + "_" +
                    cause.javaClass.simpleName + "_" + cause.message,
                cause,
            )
            false
        }
    }

    /**
     * 以目标用户身份发送一个 PendingIntent。
     *
     * `PendingIntent.getActivityAsUser` 是隐藏 API，但 SystemUI 属于系统应用、又持有
     * INTERACT_ACROSS_USERS_FULL，反射可用。Intent 里的 `cached_userId` 与
     * `OPLUS_FLAG_MULTI_APP_SKIP_CHOOSER` 让 ColorOS 把这次启动钉在分身上。
     */
    private fun startAsUserViaPendingIntent(identity: BubbleIdentity): Boolean {
        val apps = launcherApps ?: return false
        val user = userOf(identity.userId)
        return runCatching {
            val component =
                apps.getActivityList(identity.packageName, user)
                    .firstOrNull()
                    ?.componentName
                    ?: return false
            val intent =
                Intent(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_LAUNCHER)
                    .setComponent(component)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            // 模块侧自己的 ActivityStarterZoomInjector 会把 SystemUI 发起的启动改写成
            // 主用户小窗（日志 ZOOM_DECISION_execute...tgcom.tencent.mm），分身身份因此丢失。
            // 打上「模块代发、保持原样」标记，让注入器放行这条启动。
            intent.putExtra(ModulePreferences.EXTRA_SKIP_ZOOM, true)
            applyMultiAppHint(intent, identity.userId)
            // 创建 PendingIntent 时不能再带 pendingIntentBackgroundActivityStartMode
            // （系统会抛 IllegalArgumentException）；SystemUI 本身有
            // START_ACTIVITIES_FROM_BACKGROUND，发送时不需要这个 mode。
            val pending = activityPendingAsUser(intent, identity.userId) ?: return false
            pending.send()
            logger("BUBBLE_OPEN_PENDING_USER_" + identity.whitelistKey, null)
            true
        }.getOrElse {
            val cause = it.cause ?: it
            logger(
                "BUBBLE_OPEN_PENDING_USER_FAILED_" + identity.whitelistKey + "_" +
                    cause.javaClass.simpleName + "_" + cause.message,
                cause,
            )
            false
        }
    }

    /** 以目标用户身份构造一个 activity PendingIntent；反射不可用时返回 null。 */
    private fun activityPendingAsUser(intent: Intent, userId: Int): PendingIntent? =
        runCatching {
            val method =
                PendingIntent::class.java.getMethod(
                    "getActivityAsUser",
                    Context::class.java,
                    Int::class.javaPrimitiveType,
                    Intent::class.java,
                    Int::class.javaPrimitiveType,
                    Bundle::class.java,
                    UserHandle::class.java,
                )
            method.invoke(
                null,
                context,
                0,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                null,
                userOf(userId),
            ) as? PendingIntent
        }.getOrNull()

    /**
     * 厂商小窗入口：与侧边栏/自由窗同一条路径，第三参数就是目标 userId。
     *
     * ROM 把 userId 直接交给 ActivityStarter，不经过多应用解析，因此不会弹
     * 「选择打开的应用」。
     */
    private fun startZoomWindow(identity: BubbleIdentity): Boolean {
        val apps = launcherApps ?: return false
        val user = userOf(identity.userId)
        return runCatching {
            val component =
                apps.getActivityList(identity.packageName, user)
                    .firstOrNull()
                    ?.componentName
                    ?: return false
            val intent =
                Intent(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_LAUNCHER)
                    .setComponent(component)
                    .setPackage(identity.packageName)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            intent.putExtra(ModulePreferences.EXTRA_SKIP_ZOOM, true)
            // 这里**不加** cached_userId / SKIP_CHOOSER。
            // 这两个标记会让 ROM 跳过解析器并选「默认实例」（= 主应用）；
            // 分身身份只靠 startZoomWindow 的第三个参数 userId 传下去。
            val options =
                Bundle().apply {
                    putInt(OplusZoomWindow.EXTRA_LAUNCH_DISPLAY_ID, 0)
                    putInt(OplusZoomWindow.EXTRA_WINDOW_MODE, OplusZoomWindow.WINDOW_MODE_ZOOM)
                }
            if (OplusZoomWindow.start(intent, options, identity.userId, ZOOM_CALLER)) {
                logger("BUBBLE_OPEN_ZOOM_WINDOW_" + identity.whitelistKey, null)
                true
            } else {
                false
            }
        }.getOrElse {
            logger("BUBBLE_OPEN_ZOOM_WINDOW_FAILED_" + identity.whitelistKey, it)
            false
        }
    }

    /** 在目标用户上下文里显式启动；带 OPPO 多应用标记，避免弹出分身选择器。 */
    private fun openInUserContext(identity: BubbleIdentity): Boolean {
        val userContext = contextForUser(identity.userId)
        return runCatching {
            val intent =
                userContext.packageManager.getLaunchIntentForPackage(identity.packageName)
                    ?: return false
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            intent.putExtra(ModulePreferences.EXTRA_SKIP_ZOOM, true)
            applyMultiAppHint(intent, identity.userId)
            userContext.startActivity(intent, backgroundStartOptions())
            logger("BUBBLE_OPEN_USER_CONTEXT_" + identity.whitelistKey, null)
            true
        }.getOrElse {
            logger("BUBBLE_OPEN_USER_CONTEXT_FAILED_" + identity.whitelistKey, it)
            false
        }
    }

    private fun sendContentIntent(intent: PendingIntent?, identity: BubbleIdentity): Boolean {
        if (intent == null) return false
        return runCatching {
            val fillIn =
                Intent().apply {
                    putExtra(MULTI_APP_CACHED_USER_ID_EXTRA, identity.userId)
                    addSkipChooserFlag(this)
                }
            intent.send(context, 0, fillIn, null, null, null, backgroundStartOptions())
            logger("BUBBLE_OPEN_CONTENT_INTENT_" + identity.whitelistKey, null)
            true
        }.getOrElse {
            logger("BUBBLE_CONTENT_INTENT_FAILED_" + identity.whitelistKey, it)
            false
        }
    }

    private fun startMainActivity(identity: BubbleIdentity): Boolean {
        val apps = launcherApps ?: return false
        val user = userOf(identity.userId)
        return runCatching {
            val component =
                apps.getActivityList(identity.packageName, user)
                    .firstOrNull()
                    ?.componentName
                    ?: return false
            apps.startMainActivity(component, user, null, backgroundStartOptions())
            logger("BUBBLE_OPEN_LAUNCHER_APPS_" + identity.whitelistKey, null)
            true
        }.getOrElse {
            logger("BUBBLE_LAUNCHER_ACTIVITY_FAILED_" + identity.whitelistKey, it)
            false
        }
    }

    private fun backgroundStartOptions(): Bundle? =
        runCatching {
            val options = ActivityOptions.makeBasic()
            options.setPendingIntentBackgroundActivityLaunchAllowed(true)
            options.setLaunchDisplayId(0)
            options.toBundle()
        }.getOrNull()

    private fun userOf(userId: Int): UserHandle =
        runCatching { UserHandle.getUserHandleForUid(userId * PER_USER_RANGE) }
            .getOrElse { Process.myUserHandle() }

    private fun contextForUser(userId: Int): Context {
        if (userId <= 0) return context
        return OemReflection.contextAsUser(context, userOf(userId)).also {
            logger("BUBBLE_CONTEXT_U" + userId + "_" + (it != null), null)
        } ?: context
    }

    /**
     * ColorOS 多应用提示：把这次启动钉在通知所属实例上，并跳过「选择打开的应用」。
     * 两个标识都是 OPPO 内部字段，失败即忽略。
     */
    private fun applyMultiAppHint(intent: Intent, userId: Int) {
        runCatching { intent.putExtra(MULTI_APP_CACHED_USER_ID_EXTRA, userId) }
        addSkipChooserFlag(intent)
    }

    private fun addSkipChooserFlag(intent: Intent) {
        runCatching {
            val extClass = Class.forName("android.content.IIntentExt")
            val skipChooser = extClass.getField("OPLUS_FLAG_MULTI_APP_SKIP_CHOOSER").getInt(null)
            val ext = Intent::class.java.getMethod("getIntentExt").invoke(intent) ?: return
            ext.javaClass.getMethod("addOplusFlags", Int::class.javaPrimitiveType)
                .invoke(ext, skipChooser)
        }
    }

    private companion object {
        const val MULTI_APP_CACHED_USER_ID_EXTRA = OplusZoomWindow.EXTRA_CACHED_USER_ID
        const val PER_USER_RANGE = 100000
        /** 系统侧边栏：ROM 的 zoom 入口只认这个调用方。 */
        const val ZOOM_CALLER = KnownPackages.SIDEBAR
    }
}

/**
 * 显示环境的统一判定：前台应用、锁屏、息屏、游戏模式。
 *
 * 气泡、滚动通知与即时建议共用同一份结论，避免各写一套。
 * 结论做短缓存：通知密集到达时不必每条都过一次 binder。建议路径的锁屏判定例外，
 * 必须实时（见 [isLockedNow]）：200ms 的缓存会丢弃刚解锁那一刻到达的建议。
 *
 * 「前台应用」是**包名 + 用户**：分身应用跑在另一个 Android 用户下，包名与主应用相同，
 * 只比包名会把「主应用在前台」误当成「分身也在前台」，于是分身通知被错误豁免。
 *
 * 缓存字段统一在 [cacheLock] 下读写：横幅裁决在通知线程调用，协调器在主线程调用，
 * 无同步的「时刻 + 值」两字段会出现撕裂读（旧时刻配新值或反之）。
 */
internal class BubbleEnvironmentGate(context: Context) {
    private val appContext = context.applicationContext ?: context

    /** 前台应用：包名可能取不到，userId 取不到时按主用户（0）处理。 */
    data class ForegroundApp(val packageName: String?, val userId: Int)

    private val cacheLock = Any()
    private var foregroundAt = 0L
    private var foreground = ForegroundApp(null, 0)

    private var gameAt = 0L
    private var game: Boolean = false

    private var lockedAt = 0L
    private var locked: Boolean = false

    /**
     * 即时建议的抑制判定：仅「锁屏与息屏」「游戏」两项生效。
     *
     * 建议不是某个应用的通知（来源常为系统自身，如常亮、文件保存），
     * 按包名比对前台会误拦，故不参与「当前应用」免打扰。
     */
    fun suggestionSuppressionReason(settings: BubbleSettings): String? {
        // 锁屏取实时值：200ms 缓存会将刚解锁时到达的建议误判为锁屏状态并整条丢弃。
        if (settings.skipLocked && (isLockedNow() || !isScreenInteractive())) return "LOCKED"
        if (settings.skipGame && isGameMode()) return "GAME"
        return null
    }

    /** 该包此刻是否应当被抑制；返回原因码，null 表示可以显示。 */
    fun suppressionReason(packageName: String, userId: Int, settings: BubbleSettings): String? {
        if (settings.skipLocked && (isLocked() || !isScreenInteractive())) return "LOCKED"
        if (settings.skipGame && isGameMode()) return "GAME"
        if (settings.skipForeground && matchesForeground(foreground(), packageName, userId)) {
            return "FOREGROUND"
        }
        return null
    }

    fun foreground(): ForegroundApp = synchronized(cacheLock) {
        val now = SystemClock.elapsedRealtime()
        if (now - foregroundAt < FOREGROUND_TTL_MS) return foreground
        foregroundAt = now
        foreground = readForeground()
        foreground
    }

    fun foregroundPackage(): String? = foreground().packageName

    private fun readForeground(): ForegroundApp =
        runCatching {
            val manager = appContext.getSystemService(ActivityManager::class.java)
                ?: return ForegroundApp(null, 0)
            val task = manager.getRunningTasks(1).firstOrNull()
                ?: return ForegroundApp(null, 0)
            val packageName = task.topActivity?.packageName
            // TaskInfo.userId 在 SDK 里是隐藏字段，运行时存在；取不到按主用户处理。
            val userId =
                runCatching {
                    task.javaClass.getField("userId").getInt(task)
                }.getOrDefault(0)
            ForegroundApp(packageName, userId)
        }.getOrDefault(ForegroundApp(null, 0))

    /**
     * 游戏模式：只认系统开关——ColorOS 在游戏空间/游戏模式下把 `debug_gamemode_value` 置 1。
     *
     * 不按「前台应用的 appCategory 是 game」兜底：用户要的「游戏免打扰」指的是系统
     * 游戏模式开关，前台恰好是个游戏应用并不代表开了游戏模式，按分类兜底会把这类
     * 前台下的建议整批拦掉。
     */
    fun isGameMode(): Boolean = synchronized(cacheLock) {
        val now = SystemClock.elapsedRealtime()
        if (now - gameAt < GAME_TTL_MS) return game
        gameAt = now
        game = readGameMode()
        game
    }

    /** 游戏模式开关变化时清掉缓存，下一次判定立刻读到新值。 */
    fun invalidateGameCache() {
        synchronized(cacheLock) { gameAt = 0L }
    }

    private fun readGameMode(): Boolean =
        runCatching {
            Settings.Global.getInt(appContext.contentResolver, GAME_MODE_KEY, 0) == 1
        }.getOrDefault(false)

    fun isLocked(): Boolean = synchronized(cacheLock) {
        val now = SystemClock.elapsedRealtime()
        if (now - lockedAt < LOCKED_TTL_MS) return locked
        lockedAt = now
        locked = readLocked()
        locked
    }

    /**
     * 实时锁屏状态：跳过 [LOCKED_TTL_MS] 缓存，每次询问 KeyguardManager。
     *
     * 供建议路径使用：建议可能恰好落在解锁那一刻，缓存会把屏幕仍算作锁定，整条建议被
     * 静默丢弃。读到的新值同时回写缓存，随后的 [isLocked] 不会读到旧值。
     */
    fun isLockedNow(): Boolean = synchronized(cacheLock) {
        lockedAt = SystemClock.elapsedRealtime()
        locked = readLocked()
        locked
    }

    private fun readLocked(): Boolean =
        runCatching {
            appContext.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true
        }.getOrDefault(false)

    fun isScreenInteractive(): Boolean =
        runCatching {
            appContext.getSystemService(PowerManager::class.java)?.isInteractive ?: true
        }.getOrDefault(true)

    companion object {
        /**
         * 前台应用是否就是这条通知的来源。
         *
         * 包名相同还不够：主应用与分身包名一致、用户不同，只看包名会把分身的通知
         * 在主应用前台时错误豁免，反之亦然。
         */
        fun matchesForeground(fg: ForegroundApp, packageName: String, userId: Int): Boolean =
            fg.packageName == packageName && fg.userId == userId

        /** 供监听方使用：游戏模式开关的 `Settings.Global` URI。 */
        fun gameModeUri(context: Context): android.net.Uri =
            Settings.Global.getUriFor(GAME_MODE_KEY)

        private const val FOREGROUND_TTL_MS = 500L
        private const val GAME_TTL_MS = 1_000L
        private const val LOCKED_TTL_MS = 200L

        /** ColorOS 游戏模式开关；游戏空间内为 1。 */
        private const val GAME_MODE_KEY = ColorOsSystemSettings.GAME_MODE
    }
}

/**
 * 横幅裁决：命中气泡白名单时，重建一个 `shouldInterrupt=false` 的决策对象。
 *
 * 仅承担这一职责，不涉及气泡与窗口。判定顺序与原实现一致：
 * 屏幕/锁屏 → 前台应用 → 白名单 → 有内容 → 非分组摘要/常驻。
 */
internal class BubbleHeadsUpGate(
    private val module: XposedModule,
    private val context: android.content.Context,
    private val settings: () -> BubbleSettings,
    private val logger: (code: String, throwable: Throwable?) -> Unit,
) {
    private val installed = AtomicBoolean(false)
    // shouldSuppress 在通知线程被调用：环境缓存的线程安全由 BubbleEnvironmentGate 内部同步保证。
    private val environment = BubbleEnvironmentGate(context)

    /**
     * 安装钩子并返回命中数；0 表示类加载失败等瞬时原因，调用方按同一口径重试。
     *
     * 部分成功（命中数 > 0）原样返回、不触发重试：重试会以新实例再挂同一 setId，
     * 已挂方法会被重复钩住。
     */
    fun install(classLoader: ClassLoader): Int {
        if (!installed.compareAndSet(false, true)) return 0
        val modern = installModern(classLoader)
        val legacy =
            if (modern == 0) {
                runCatching { installLegacy(classLoader) }.getOrElse {
                    logger("BUBBLE_HEADSUP_LEGACY_FAILED", it)
                    0
                }
            } else {
                0
            }
        logger(
            if (modern + legacy > 0) "BUBBLE_HEADSUP_HOOKS_" + (modern + legacy)
            else "BUBBLE_HEADSUP_HOOKS_NONE",
            null,
        )
        return modern + legacy
    }

    private fun installModern(classLoader: ClassLoader): Int =
        runCatching {
            val provider =
                Class.forName(PROVIDER_CLASS, false, classLoader)
            var count = 0
            for (method in provider.declaredMethods) {
                if (method.name != "makeAndLogHeadsUpDecision" &&
                    method.name != "makeUnloggedHeadsUpDecision"
                ) {
                    continue
                }
                // 按方法隔离：单个方法失败不把已挂方法的命中数归零，
                // 否则调用方按 0 重试会再挂同一 setId（重复 hook）。
                runCatching {
                    method.apply { isAccessible = true }
                    module
                        .hook(method)
                        .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                        .setId("free.bubble.headsup." + method.name)
                        .intercept { hookCall ->
                            var result = hookCall.proceed()
                            val entry = findEntry(hookCall.args)
                            if (entry != null && shouldSuppress(entry)) {
                                logger("BUBBLE_HEADSUP_SUPPRESSED", null)
                                result = suppress(hookCall.thisObject, result)
                            }
                            result
                        }
                }.onSuccess { count++ }
                    .onFailure { logger("BUBBLE_HEADSUP_MODERN_METHOD_FAILED", it) }
            }
            count
        }.getOrElse {
            logger("BUBBLE_HEADSUP_MODERN_FAILED", it)
            0
        }

    /** 旧版 SystemUI 只有 boolean 返回值的 interrupt provider。 */
    private fun installLegacy(classLoader: ClassLoader): Int {
        var count = 0
        for (name in LEGACY_PROVIDERS) {
            val provider =
                runCatching { Class.forName(name, false, classLoader) }.getOrNull() ?: continue
            for (method in provider.declaredMethods) {
                val lower = method.name.lowercase()
                if (method.returnType != Boolean::class.javaPrimitiveType) continue
                if (!lower.contains("headsup") && !lower.contains("interrupt")) continue
                val acceptsEntry =
                    method.parameterTypes.any { type ->
                        !type.isPrimitive && type != String::class.java && type != Bundle::class.java
                    }
                if (!acceptsEntry) continue
                val isHeadsUp = lower.contains("headsup")
                // 与 modern 同口径按方法隔离：部分成功返回命中数，不触发重复挂载重试。
                runCatching {
                    method.apply { isAccessible = true }
                    module
                        .hook(method)
                        .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                        .setId("free.bubble.headsup.legacy." + name + "." + method.name)
                        .intercept { hookCall ->
                            val proceeded = hookCall.proceed()
                            val entry = findEntry(hookCall.args)
                            if (isHeadsUp && entry != null && shouldSuppress(entry)) {
                                false
                            } else {
                                proceeded
                            }
                        }
                }.onSuccess { count++ }
                    .onFailure { logger("BUBBLE_HEADSUP_LEGACY_METHOD_FAILED", it) }
            }
            if (count > 0) break
        }
        return count
    }

    fun shouldSuppress(entry: Any?): Boolean {
        return runCatching {
            val config = settings()
            val sbn = sbnOf(entry) ?: return false
            val notification = sbn.notification ?: return false
            // 与全屏和来电气泡共用准入；不接管时不能再按普通名单压掉系统横幅。
            if (CallNotificationGuard.isCallNotification(notification)) {
                val pkg = sbn.packageName
                return BubblePostRules.shouldTakeOverCall(
                    enabled = config.takeoverFullscreen,
                    packageName = pkg,
                    hostPackage = context.packageName,
                    isGroupSummary = (notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0,
                    isLocked = { context.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked },
                    isThirdParty = { CallNotificationGuard.shouldTakeOver(context, pkg) },
                )
            }
            // 非通话通知：气泡总闸与「接管横幅」开关都要打开。
            if (!config.active) return false
            if (!config.previewSuppressBanner) return false
            if (isGroupSummaryOrOngoing(notification)) return false
            val identity = BubbleIdentity(sbn.packageName, sbn.userId, sbn.key)
            if (!config.accepts(identity)) return false
            // 锁屏时气泡在锁屏后面，保留系统横幅作为唯一可见入口。
            if (isDeviceLocked()) return false
            // 免打扰场景下不显示气泡，横幅仍由系统发出；否则该通知没有任何提示。
            environment.suppressionReason(sbn.packageName, sbn.userId, config)?.let { return false }
            true
        }.getOrElse {
            logger("BUBBLE_HEADSUP_DECISION_FAILED", it)
            false
        }
    }

    private fun isDeviceLocked(): Boolean =
        runCatching {
            context.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true
        }.getOrElse { false }

    private fun isGroupSummaryOrOngoing(notification: Notification): Boolean =
        (notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0 ||
            (notification.flags and Notification.FLAG_ONGOING_EVENT) != 0

    /** 重建一个不打断的决策对象；构造器签名随 SystemUI 版本变化，依次尝试。 */
    private fun suppress(provider: Any?, decision: Any?): Any? {
        if (decision == null) return null
        runCatching {
            for (constructor in decision.javaClass.declaredConstructors) {
                constructor.apply { isAccessible = true }
                val types = constructor.parameterTypes
                when {
                    types.size == 3 &&
                        types[0].isInstance(provider) &&
                        types[1] == Boolean::class.javaPrimitiveType &&
                        types[2] == String::class.java ->
                        return constructor.newInstance(provider, false, SUPPRESS_REASON)
                    types.size == 2 &&
                        types[0] == Boolean::class.javaPrimitiveType &&
                        types[1] == String::class.java ->
                        return constructor.newInstance(false, SUPPRESS_REASON)
                }
            }
        }.onFailure { logger("BUBBLE_HEADSUP_REBUILD_FAILED", it) }
        // 有些版本把标志放在基类：直接改字段，返回同一个决策对象。
        if (setBooleanField(decision, "shouldInterrupt", false)) return decision
        logger("BUBBLE_HEADSUP_UNSUPPORTED_DECISION", null)
        return decision
    }

    private fun setBooleanField(target: Any, name: String, value: Boolean): Boolean {
        var type: Class<*>? = target.javaClass
        while (type != null && type != Any::class.java) {
            runCatching {
                val field: Field = type.getDeclaredField(name)
                field.apply { isAccessible = true }
                field.setBoolean(target, value)
                return true
            }
            type = type.superclass
        }
        return false
    }

    private fun findEntry(args: List<Any?>?): Any? {
        if (args == null) return null
        for (arg in args) {
            if (arg == null) continue
            if (sbnOf(arg) != null) return arg
        }
        return null
    }

    /** NotificationEntry 的 getSbn 是包内可见方法，只能沿声明层级反射。 */
    private fun sbnOf(entry: Any?): StatusBarNotification? {
        if (entry == null) return null
        (entry as? StatusBarNotification)?.let { return it }
        var type: Class<*>? = entry.javaClass
        while (type != null && type != Any::class.java) {
            for (method in type.declaredMethods) {
                if (method.parameterCount != 0) continue
                if (method.name != "getSbn" && method.name != "getStatusBarNotification") continue
                if (!StatusBarNotification::class.java.isAssignableFrom(method.returnType)) continue
                runCatching {
                    method.apply { isAccessible = true }
                    (method.invoke(entry) as? StatusBarNotification)?.let { return it }
                }
            }
            type = type.superclass
        }
        type = entry.javaClass
        while (type != null && type != Any::class.java) {
            for (field in type.declaredFields) {
                if (!StatusBarNotification::class.java.isAssignableFrom(field.type)) continue
                runCatching {
                    field.apply { isAccessible = true }
                    (field.get(entry) as? StatusBarNotification)?.let { return it }
                }
            }
            type = type.superclass
        }
        return null
    }

    private companion object {
        const val PROVIDER_CLASS =
            "com.android.systemui.statusbar.notification.interruption.VisualInterruptionDecisionProviderImpl"
        const val SUPPRESS_REASON = "suppressed by Free bubble notification"
        val LEGACY_PROVIDERS =
            listOf(
                "com.android.systemui.statusbar.notification.interruption.NotificationInterruptStateProviderImpl",
                "com.android.systemui.statusbar.notification.interruption.VisualInterruptionDecisionProvider",
                "com.android.systemui.statusbar.notification.interruption.VisualInterruptionDecisionProviderImpl",
                "com.oplus.systemui.statusbar.notification.interruption.NotificationInterruptStateProviderImpl",
                "com.oplus.systemui.statusbar.notification.interruption.VisualInterruptionDecisionProviderImpl",
            )
    }
}

/**
 * 气泡的只读配置：从整份设置快照切出来。
 *
 * 视觉层不直接接触偏好键与快照；协调器只读这里的派生值。
 * 更换设置通道时，唯一需要修改之处是 [from]。
 */
internal data class BubbleSettings(
    val active: Boolean,
    val whitelist: Set<String>,
    val cloneWhitelist: Set<String>,
    val sizePercent: Int,
    val iconPercent: Int,
    val badgePercent: Int,
    val timeoutSeconds: Int,
    val dimOnTimeout: Boolean,
    val previewEnabled: Boolean,
    val previewSuppressBanner: Boolean,
    val previewEdgeOnly: Boolean,
    val previewAlpha: Int,
    val autoDismiss: Boolean,
    /** 到点直接消失（既不贴边收起也不原地变暗）。 */
    val dismissOnTimeout: Boolean = ModulePreferences.DEFAULT_BUBBLE_DISMISS_ON_TIMEOUT,
    /**
     * 只通知：气泡从出现起就不接收触摸。
     *
     * 生效时到点一律按 [dismissOnTimeout] 处理（见 BubbleCoordinator.timeoutFor）——
     * 无法关闭、无法拖动的贴边气泡会永久残留。
     */
    val noticeOnly: Boolean = ModulePreferences.DEFAULT_BUBBLE_NOTICE_ONLY,
    val continuousMotion: Boolean,
    /** 内容卡宽度：auto 时按内容自适应。 */
    val previewAutoWidth: Boolean = true,
    val previewWidthDp: Int = 280,
    val previewOverlayAlpha: Int = 18,
    val previewPosition: Int = BubbleMetrics.CONTENT_AUTO,
    /** 原始开关；是否生效看 [statusScrollActive]（模块总开关）。 */
    val statusScrollEnabled: Boolean = ModulePreferences.DEFAULT_STATUS_SCROLL_ENABLED,
    val statusScrollActive: Boolean = false,
    val statusScrollRounds: Int = ModulePreferences.DEFAULT_STATUS_SCROLL_ROUNDS,
    /** 滚动速度（像素/秒），恒定，不随文本长度变化。 */
    val statusScrollSpeed: Int = ModulePreferences.DEFAULT_STATUS_SCROLL_SPEED,
    /** 滚动通知的过滤列表：键与气泡白名单同一套（主应用 `包名`、分身 `包名#userId`）。 */
    val statusScrollExcluded: Set<String> = emptySet(),
    /**
     * 滚动通知左侧图标：直接跟随「系统相关 → 通知图标 → 图标样式」。
     *
     * 滚动通知没有独立的图标样式开关。
     */
    val notificationIconStyle: StatusTickerIconMode =
        ModulePreferences.DEFAULT_NOTIFICATION_ICON_STYLE,
    /** 状态栏短消息停留时长（秒）：只对不滚动的短通知生效。 */
    val statusTickerDwellSeconds: Int = ModulePreferences.DEFAULT_STATUS_TICKER_DWELL_SECONDS,
    /** 免打扰：三种场景各自独立，见 [BubbleEnvironmentGate]。 */
    val skipForeground: Boolean = ModulePreferences.DEFAULT_BUBBLE_SKIP_FOREGROUND,
    val skipGame: Boolean = ModulePreferences.DEFAULT_BUBBLE_SKIP_GAME,
    val skipLocked: Boolean = ModulePreferences.DEFAULT_BUBBLE_SKIP_LOCKED,
    /** 接管全屏：解锁时全屏通知改用气泡呈现，**不受 [whitelist] 约束**。 */
    val takeoverFullscreen: Boolean = ModulePreferences.DEFAULT_TAKEOVER_FULLSCREEN,
    val suggestionsActive: Boolean = false,
    val suggestionFlashlight: Boolean = true,
    val suggestionMusic: Boolean = true,
    val suggestionAppInstall: Boolean = true,
    val suggestionClipboard: Boolean = false,
    val suggestionKeepAwake: Boolean = false,
    val suggestionFileSave: Boolean = false,

) {
    val previewActive: Boolean get() = active && previewEnabled

    /**
     * 某一类气泡的内容卡闸门。
     *
     * 即时建议属独立功能，不受气泡通知状态约束；但其内容卡仍受「内容浮层」开关控制。
     */
    fun previewActiveFor(isSuggestion: Boolean): Boolean =
        if (isSuggestion) previewEnabled else previewActive

    /** 某类即时建议是否开启；type 取自 [ImmediateSuggestionController.TYPE_FLASHLIGHT] 等常量。 */
    fun isSuggestionEnabled(type: String): Boolean {
        if (!suggestionsActive) return false
        return when (type) {
            ImmediateSuggestionController.TYPE_FLASHLIGHT -> suggestionFlashlight
            ImmediateSuggestionController.TYPE_MUSIC -> suggestionMusic
            ImmediateSuggestionController.TYPE_APP_INSTALL -> suggestionAppInstall
            ImmediateSuggestionController.TYPE_CLIPBOARD -> suggestionClipboard
            ImmediateSuggestionController.TYPE_KEEP_AWAKE -> suggestionKeepAwake
            ImmediateSuggestionController.TYPE_FILE_SAVE -> suggestionFileSave
            else -> false
        }
    }

    fun accepts(identity: BubbleIdentity): Boolean =
        accepts(identity.packageName, identity.userId)

    fun accepts(packageName: String, userId: Int): Boolean =
        active && inScope(packageName, userId)

    /**
     * 「应用范围」判定：只看名单，不看气泡总闸。
     *
     * 这份名单只决定「哪些应用的通知以气泡呈现」，即时建议不受它约束——
     * 建议不是某个应用的通知，来源常是系统本身，按名单过滤会误伤。
     * 因此 [inScope] 只被 [accepts] 使用。
     */
    fun inScope(packageName: String, userId: Int): Boolean {
        val key = BubbleKey.key(packageName, userId)
        return if (userId > 0) cloneWhitelist.contains(key) else whitelist.contains(packageName)
    }

    /** 滚动通知是否接管这个身份：过滤列表里的键不进滚动通知。 */
    fun statusScrollAccepts(identity: BubbleIdentity): Boolean =
        StatusScrollFilter.accepts(statusScrollExcluded, identity.whitelistKey)

    companion object {
        val INACTIVE =
            BubbleSettings(
                active = false,
                whitelist = emptySet(),
                cloneWhitelist = emptySet(),
                sizePercent = ModulePreferences.DEFAULT_BUBBLE_SIZE_PERCENT,
                iconPercent = ModulePreferences.DEFAULT_BUBBLE_ICON_PERCENT,
                badgePercent = ModulePreferences.DEFAULT_BUBBLE_BADGE_PERCENT,
                timeoutSeconds = ModulePreferences.DEFAULT_BUBBLE_TIMEOUT_SECONDS,
                dimOnTimeout = ModulePreferences.DEFAULT_BUBBLE_DIM_ON_TIMEOUT,
                previewEnabled = ModulePreferences.DEFAULT_BUBBLE_PREVIEW_ENABLED,
                previewSuppressBanner = ModulePreferences.DEFAULT_BUBBLE_PREVIEW_SUPPRESS_BANNER,
                previewEdgeOnly = ModulePreferences.DEFAULT_BUBBLE_PREVIEW_EDGE_ONLY,
                previewAlpha = ModulePreferences.DEFAULT_BUBBLE_PREVIEW_ALPHA,
                autoDismiss = ModulePreferences.DEFAULT_BUBBLE_AUTO_DISMISS,
                dismissOnTimeout = ModulePreferences.DEFAULT_BUBBLE_DISMISS_ON_TIMEOUT,
                noticeOnly = ModulePreferences.DEFAULT_BUBBLE_NOTICE_ONLY,
                continuousMotion = ModulePreferences.DEFAULT_BUBBLE_MOTION_CONTINUOUS,
                statusScrollEnabled = ModulePreferences.DEFAULT_STATUS_SCROLL_ENABLED,
                statusScrollActive = false,
                statusScrollRounds = ModulePreferences.DEFAULT_STATUS_SCROLL_ROUNDS,
                statusScrollSpeed = ModulePreferences.DEFAULT_STATUS_SCROLL_SPEED,
                statusScrollExcluded = emptySet(),
                notificationIconStyle = ModulePreferences.DEFAULT_NOTIFICATION_ICON_STYLE,
                statusTickerDwellSeconds = ModulePreferences.DEFAULT_STATUS_TICKER_DWELL_SECONDS,
                suggestionsActive = false,
            )

        fun from(snapshot: ModuleSettingsSnapshot): BubbleSettings {
            val displayOwner =
                FluidCloudSettingsRules.displayOwner(
                    snapshot,
                    ColorOsPlatform.isFluidCloudSupported,
                )
            return BubbleSettings(
                active = snapshot.bubbleActive,
                whitelist = snapshot.bubbleWhitelist.toSet(),
                cloneWhitelist = snapshot.bubbleCloneWhitelist.toSet(),
                sizePercent = ModulePreferences.coerceBubbleSizePercent(snapshot.bubbleSizePercent),
                iconPercent = ModulePreferences.coerceBubbleIconPercent(snapshot.bubbleIconPercent),
                badgePercent = ModulePreferences.coerceBubbleBadgePercent(snapshot.bubbleBadgePercent),
                timeoutSeconds =
                    ModulePreferences.coerceBubbleTimeoutSeconds(snapshot.bubbleTimeoutSeconds),
                dimOnTimeout = snapshot.bubbleDimOnTimeout,
                // 内容浮层在滚动通知或灵动通知接管状态栏时不可生效；设置层已同步置为关闭，这里再按规则兜底。
                previewEnabled =
                    snapshot.bubblePreviewEnabled &&
                        displayOwner == FluidCloudSettingsRules.DisplayOwner.None,
                previewSuppressBanner = snapshot.bubblePreviewSuppressBanner,
                previewEdgeOnly = snapshot.bubblePreviewEdgeOnly,
                previewAlpha = ModulePreferences.coerceBubblePreviewAlpha(snapshot.bubblePreviewAlpha),
                autoDismiss = snapshot.bubbleAutoDismiss,
                dismissOnTimeout = snapshot.bubbleDismissOnTimeout,
                noticeOnly = snapshot.bubbleNoticeOnly,
                continuousMotion = snapshot.bubbleMotionContinuous,
                statusScrollEnabled = snapshot.statusScrollEnabled,
                // 灵动通知仅 ColorOS 17+ 生效：不支持的 ROM 上不得顶掉滚动通知。
                statusScrollActive =
                    displayOwner == FluidCloudSettingsRules.DisplayOwner.Scroll,
                statusScrollRounds =
                    ModulePreferences.coerceStatusScrollRounds(snapshot.statusScrollRounds),
                statusScrollSpeed =
                    ModulePreferences.coerceStatusScrollSpeed(snapshot.statusScrollSpeed),
                statusScrollExcluded = snapshot.statusScrollExcluded.toSet(),
                notificationIconStyle = snapshot.notificationIconStyleEffective,
                statusTickerDwellSeconds =
                    ModulePreferences.coerceStatusTickerDwellSeconds(snapshot.statusTickerDwellSeconds),
                skipForeground = snapshot.bubbleSkipForeground,
                skipGame = snapshot.bubbleSkipGame,
                skipLocked = snapshot.bubbleSkipLocked,
                // 取有效值：模块总开关关闭时应与 FullScreenNotificationHook 的判断一致，
                // 否则会出现「全屏页不再拦截、气泡却仍在」的不一致。
                takeoverFullscreen = snapshot.takeoverFullscreenActive,
                suggestionsActive = snapshot.suggestionsActive,
                suggestionFlashlight = snapshot.suggestionFlashlight,
                suggestionMusic = snapshot.suggestionMusic,
                suggestionAppInstall = snapshot.suggestionAppInstall,
                suggestionClipboard = snapshot.suggestionClipboard,
                suggestionKeepAwake = snapshot.suggestionKeepAwake,
                suggestionFileSave = snapshot.suggestionFileSave,
            )
        }
    }
}

/**
 * 视觉层的外观读取口：把「配置」和「运行时位置」拼成 [BubbleVisualConfig]。
 *
 * 位置不属于用户设置（拖动只改变这一次的落点），因此由 [BubblePlacementStore] 提供；
 * 其余参数来自 [BubbleSettings]。
 */
internal class BubbleAppearance(
    private val settings: BubbleSettings,
    private val placement: BubblePlacementStore,
) : BubbleVisualConfig {
    override fun positionX(landscape: Boolean): Int = placement.positionX(landscape)

    override fun positionY(landscape: Boolean): Int = placement.positionY(landscape)

    override fun dockEdge(landscape: Boolean): Int = placement.dockEdge(landscape)

    override fun bubbleSizePercent(): Int = settings.sizePercent

    override fun iconSizePercent(): Int = settings.iconPercent

    override fun badgeSizePercent(): Int = settings.badgePercent

    override fun continuousMotion(): Boolean = settings.continuousMotion
}

/**
 * 气泡的几何基准与外观读取口。
 *
 * 视觉层（气泡、展开层、内容卡）只依赖该接口，不直接读取 Settings 快照与偏好键。
 * 外观参数因此只有单一来源；hook 更换配置通道时，视觉层无需改动。
 */
internal interface BubbleVisualConfig {
    /** 横向位置（屏幕宽度百分比，0–100）。 */
    fun positionX(landscape: Boolean): Int

    /** 纵向位置（屏幕高度百分比，0–100）。 */
    fun positionY(landscape: Boolean): Int

    /** -1 左贴边，0 不贴边，1 右贴边。 */
    fun dockEdge(landscape: Boolean): Int

    /** 气泡整体缩放（60–140，100 为 92dp 原尺寸）。 */
    fun bubbleSizePercent(): Int

    /** 通知图标半径（60–150，100 为 20dp）。 */
    fun iconSizePercent(): Int

    /** 应用角标尺寸（50–180，100 为 16dp）。 */
    fun badgeSizePercent(): Int

    /** 装饰动效是否常驻（呼吸环、色散边）。关闭后只在交互时重绘。 */
    fun continuousMotion(): Boolean
}

/**
 * 展开列表的外观：直接取自当前气泡设置。
 *
 * 展开后的每个气泡与屏幕上的气泡使用同一套比例绘制：用户修改气泡大小 / 图标大小 /
 * 角标大小或动效常驻时，展开列表随之变化。
 */
internal data class BubbleStackAppearance(
    /** 气泡整体缩放（0.6–1.4）。 */
    val bubbleScale: Float,
    /** 通知图标缩放（0.6–1.5）。 */
    val iconScale: Float,
    /** 应用角标缩放（0.5–1.8）。 */
    val badgeScale: Float,
    /** 是否播放「跳动」动效（跟随「动效常驻」开关）。 */
    val animate: Boolean,
)

/** 视觉层共用的数值基准；单位一律 dp，绘制时再乘密度。 */
internal object BubbleMetrics {
    const val DEFAULT_PORTRAIT_X = 88
    const val DEFAULT_PORTRAIT_Y = 88
    const val DEFAULT_LANDSCAPE_X = 92
    const val DEFAULT_LANDSCAPE_Y = 82

    /** 尺寸比例的上下限直接取自设置定义，避免视觉层与设置页各写一套区间。 */
    const val MIN_BUBBLE_SIZE_PERCENT = ModulePreferences.MIN_BUBBLE_SIZE_PERCENT
    const val MAX_BUBBLE_SIZE_PERCENT = ModulePreferences.MAX_BUBBLE_SIZE_PERCENT

    const val MIN_ICON_SIZE_PERCENT = ModulePreferences.MIN_BUBBLE_ICON_PERCENT
    const val MAX_ICON_SIZE_PERCENT = ModulePreferences.MAX_BUBBLE_ICON_PERCENT

    const val MIN_BADGE_SIZE_PERCENT = ModulePreferences.MIN_BUBBLE_BADGE_PERCENT
    const val MAX_BADGE_SIZE_PERCENT = ModulePreferences.MAX_BUBBLE_BADGE_PERCENT

    /** 内容卡的偏好位置；实际取值仍由设置快照统一收口（见 `ModulePreferences`）。 */
    const val CONTENT_AUTO = 0
    const val CONTENT_ABOVE = 1
    const val CONTENT_BELOW = 2
}

/**
 * 气泡位置/停留状态机（纯逻辑）。
 *
 * 状态由三个正交事实组成：
 * - [edge]：0 浮动；-1 左贴边；1 右贴边。贴边时窗口左上角由
 *   [BubbleGeometry.dockWindowX] 唯一决定，窗口中心正好落在屏幕边缘，气泡露出一半。
 * - [dimmed]：是否已进入变暗留置（贴边后变暗或不可贴边时原地变暗）。
 * - [dragging]：是否正在被用户拖动。拖动期间视为浮动，不保留贴边与变暗。
 *
 * 状态转换：
 * - 展示：由持久化/运行时落点决定 Floating 或 Docked（不变量：Docked 必定 edge != 0，
 *   Dimmed 只能在没有拖动时出现）。
 * - 拖动开始：任意状态 -> Dragging（清掉贴边与变暗，拖动过程按浮动位置处理）。
 * - 拖动结束：靠近边缘且允许贴边 -> 贴边动画 -> Docked；否则 -> Floating。
 * - 到点：由 [BubbleTimeoutPolicy.steps] 决定 Dismiss / Dock / Dim：
 *   Dock 先进入 Docked，若下一步是 Dim 则在动画结束后进入 Docked+Dimmed；
 *   不可贴边且需要 Dim 时进入 Floating+Dimmed（原地变暗兜底）。
 * - 新消息/弹出：[float] 回到 Floating 并清掉变暗。
 */
internal data class BubbleDockState(
    val edge: Int = 0,
    val dimmed: Boolean = false,
    val dragging: Boolean = false,
) {
    val isDocked: Boolean get() = edge != 0

    /** 展示时按配置落点初始化：贴边优先于变暗标志。 */
    fun shown(edge: Int): BubbleDockState =
        BubbleDockState(edge = Integer.compare(edge, 0), dimmed = false, dragging = false)

    /** 方向切换等场景只改贴边方向，保留当前变暗状态。 */
    fun withEdge(edge: Int): BubbleDockState =
        copy(edge = Integer.compare(edge, 0), dragging = false)

    fun startDrag(): BubbleDockState =
        BubbleDockState(edge = 0, dimmed = false, dragging = true)

    fun stopDrag(): BubbleDockState = copy(dragging = false)

    fun float(): BubbleDockState =
        BubbleDockState(edge = 0, dimmed = false, dragging = false)

    fun dock(edge: Int): BubbleDockState =
        BubbleDockState(edge = Integer.compare(edge, 0), dimmed = false, dragging = false)

    fun dimAfterDock(edge: Int): BubbleDockState =
        BubbleDockState(edge = Integer.compare(edge, 0), dimmed = true, dragging = false)

    fun dimInPlace(): BubbleDockState =
        BubbleDockState(edge = 0, dimmed = true, dragging = false)

    fun undim(): BubbleDockState = copy(dimmed = false)
}

/**
 * 气泡是否允许吸附屏幕边缘。
 *
 * 只通知模式（窗口不接收触摸）与即时建议（临时气泡，到点按自己的时间消失）不参与贴边；
 * 普通通知允许贴边。必须在每次气泡切换通知内容时重新应用，不得沿用上一条通知的取值。
 */
internal object BubbleDockPolicy {
    fun dockingAllowed(noticeOnly: Boolean, isSuggestion: Boolean): Boolean =
        !noticeOnly && !isSuggestion
}

/**
 * 气泡落点的运行时存储。
 *
 * 拖动后的位置是**运行时状态**，不属于用户设置：写进 SystemUI 自己的偏好文件，
 * 不碰模块应用的 shared_prefs（root 往应用目录写 shared_prefs 会撞 SELinux，
 * 表现为设置不保存）。只存浮动坐标，贴边不入库，见 [dockEdge]。
 */
internal class BubblePlacementStore(context: Context) {
    private val preferences =
        context.getSharedPreferences(STORE_NAME, Context.MODE_PRIVATE)

    fun positionX(landscape: Boolean): Int =
        preferences.getInt(
            if (landscape) KEY_LANDSCAPE_X else KEY_PORTRAIT_X,
            if (landscape) BubbleMetrics.DEFAULT_LANDSCAPE_X else BubbleMetrics.DEFAULT_PORTRAIT_X,
        ).coerceIn(0, 100)

    fun positionY(landscape: Boolean): Int =
        preferences.getInt(
            if (landscape) KEY_LANDSCAPE_Y else KEY_PORTRAIT_Y,
            if (landscape) BubbleMetrics.DEFAULT_LANDSCAPE_Y else BubbleMetrics.DEFAULT_PORTRAIT_Y,
        ).coerceIn(0, 100)

    /**
     * 新气泡一律从浮动位置出现：贴边是**当前气泡**的临时状态（超时收起 / 拖到边缘），
     * 不写入偏好，也不影响下一条消息。历史存有 dock=1 的设备此处同样返回 0。
     */
    fun dockEdge(landscape: Boolean): Int = 0

    /** 只写浮动坐标；贴边状态由视图自己持有，不落盘。 */
    fun persist(landscape: Boolean, xPercent: Int, yPercent: Int) {
        runCatching {
            preferences
                .edit()
                .putInt(
                    if (landscape) KEY_LANDSCAPE_X else KEY_PORTRAIT_X,
                    xPercent.coerceIn(0, 100),
                )
                .putInt(
                    if (landscape) KEY_LANDSCAPE_Y else KEY_PORTRAIT_Y,
                    yPercent.coerceIn(0, 100),
                )
                .apply()
        }
    }

    private companion object {
        const val STORE_NAME = "free_bubble_placement"
        const val KEY_PORTRAIT_X = "portrait_x"
        const val KEY_PORTRAIT_Y = "portrait_y"
        const val KEY_LANDSCAPE_X = "landscape_x"
        const val KEY_LANDSCAPE_Y = "landscape_y"
    }
}

/**
 * 气泡通知的身份。
 *
 * 主应用与分身是**两个不同的 Android 用户**，同包名。任何「这是谁的消息」的判断都必须带
 * userId，否则点开分身会落回主应用。分身序号由调用方从 userId 派生
 *（设置页用 `cloneIndexByKey`），不放在身份里。
 *
 * 白名单键的拼装与拆解由 [BubbleKey] 负责：主应用 `pkg`，分身 `pkg#uid`。
 * 设置侧的 `ModulePreferences.decodeBubbleKeys` 只做格式校验与去重，不负责拼装规则。
 */
internal data class BubbleIdentity(
    val packageName: String,
    val userId: Int,
    /** 通知 key；只用于同一条通知的更新/移除，不参与身份比较。 */
    val notificationKey: String? = null,
) {
    val isClone: Boolean get() = userId > 0

    val whitelistKey: String
        get() = BubbleKey.key(packageName, userId)
}

/** 白名单键的唯一实现：`pkg` / `pkg#uid`。 */
internal object BubbleKey {
    fun key(packageName: String, userId: Int): String =
        if (userId > 0) "$packageName#$userId" else packageName

    fun parse(key: String): BubbleIdentity? {
        val hash = key.indexOf('#')
        if (hash < 0) {
            return key.takeIf { it.isNotEmpty() }?.let { BubbleIdentity(it, 0) }
        }
        val packageName = key.substring(0, hash)
        val userId = key.substring(hash + 1).toIntOrNull() ?: return null
        if (packageName.isEmpty() || userId <= 0) return null
        return BubbleIdentity(packageName, userId)
    }
}

/**
 * 气泡内容卡展示条件的纯逻辑。
 *
 * 「贴边浮层」（[BubbleSettings.previewEdgeOnly]）只负责气泡贴边时补弹内容卡，
 * 不能在气泡离开贴边时把内容卡收起：
 * 新气泡一律从浮动位置出现，若要求已贴边，内容卡就永远不会直接展示。
 */
internal object BubblePreviewPolicy {
    enum class SkipReason(val logCode: String) {
        OFF("BUBBLE_PREVIEW_SKIP_OFF"),
        CONSUMED("BUBBLE_PREVIEW_SKIP_CONSUMED"),
        NOTICE_ONLY("BUBBLE_PREVIEW_SKIP_NOTICE_ONLY"),
        EXISTING("BUBBLE_PREVIEW_SKIP_EXISTING"),
        STACK("BUBBLE_PREVIEW_SKIP_STACK"),
        LOCKED("BUBBLE_PREVIEW_SKIP_LOCKED"),
        EMPTY("BUBBLE_PREVIEW_SKIP_EMPTY"),
    }

    /**
     * 内容卡是否不能展示；返回 null 表示可以展示。
     *
     * 这里不接收「贴边浮层」和气泡位置参数：两者都不参与门禁。
     */
    fun skipReason(
        previewActive: Boolean,
        isCall: Boolean,
        noticeOnly: Boolean,
        previewExists: Boolean,
        stackOpen: Boolean,
        deviceLocked: Boolean,
        hasContent: Boolean,
        previewConsumed: Boolean = false,
    ): SkipReason? = when {
        // 呼叫类内容卡不受「内容卡」开关约束：来电必须留下可见入口。
        // 即时建议的闸门由调用方经 previewActiveFor() 传入：受「内容浮层」开关约束，不受气泡通知状态影响。
        !previewActive && !isCall -> SkipReason.OFF
        // 用户已经点开/交互过的气泡不再自动展示内容卡（包括被点开的气泡与队列里的其它气泡）。
        previewConsumed -> SkipReason.CONSUMED
        // 只通知：气泡本身已经不接收触摸，再挂一张可点的内容卡自相矛盾。
        // 即时建议不走这一条（见 BubbleCoordinator.noticeOnlyFor），它的内容卡仍可点。
        noticeOnly -> SkipReason.NOTICE_ONLY
        previewExists -> SkipReason.EXISTING
        stackOpen -> SkipReason.STACK
        deviceLocked -> SkipReason.LOCKED
        !hasContent -> SkipReason.EMPTY
        else -> null
    }

    /**
     * 气泡位置变化时是否需要补弹内容卡：
     * 仅当开启贴边浮层、气泡进入贴边且当前没有内容卡。
     * 离开贴边（docked=false）不返回任何动作——正在展示的内容卡继续保留。
     */
    fun shouldReplayWhenDocked(
        edgeOnly: Boolean,
        docked: Boolean,
        previewVisible: Boolean,
        previewEligible: Boolean = true,
    ): Boolean = edgeOnly && docked && !previewVisible && previewEligible

    /**
     * 用户切换设置后，已经挂在屏幕上的气泡是否应该立刻补弹内容卡。
     *
     * - 内容卡总开关由关变开：当前气泡直接补一张，不用等新通知或重新贴边。
     * - 贴边浮层由关变开且气泡已经贴边：立刻补弹；气泡仍浮动时不弹，
     *   等它之后贴边或新通知出现时按正常逻辑展示。
     * 已有内容卡时不重复弹；气泡窗口本身不存在或正在收起时不弹。
     */
    fun shouldReplayOnSettingsChange(
        previewActiveBefore: Boolean,
        previewActiveAfter: Boolean,
        edgeOnlyBefore: Boolean,
        edgeOnlyAfter: Boolean,
        bubbleVisible: Boolean,
        docked: Boolean,
        previewVisible: Boolean,
        previewEligible: Boolean = true,
    ): Boolean {
        if (!bubbleVisible || previewVisible || !previewEligible) return false
        if (previewActiveAfter && !previewActiveBefore) return true
        return edgeOnlyAfter && !edgeOnlyBefore && docked
    }

    /**
     * 用户点开/展开堆叠/点击其中一个气泡/点内容卡后：当前队列里的所有气泡都视为已交互。
     *
     * 其它气泡不会被删除，仍留在队列/堆叠里可继续手动点击；只是不再自动弹出内容卡。
     * 之后新到达的通知是新的 BubbleItem，previewEligible 仍为 true，照常获得首次内容卡。
     */
    fun consumeAfterInteraction(items: Iterable<BubbleItem>) {
        items.forEach { it.previewEligible = false }
    }

    /**
     * 队首离开后由下一条旧气泡顶替时，仅关闭该气泡的自动预览：
     * 队列中的旧通知都已获得过到达时的展示机会，不能因前一条被移除就自动展开内容卡。
     */
    fun suppressOnPromotion(item: BubbleItem?) {
        item?.previewEligible = false
    }

    /**
     * 这条通知是否由气泡内容卡承接、因而不该再触发滚动通知。
     *
     * 直接复用 [skipReason] 的运行期门禁：只有气泡通知命中（白名单 / 全屏接管）且内容卡
     * 在当前状态下确实会展示（开关开启/通话必显、未消费、非只通知、无已有卡、未展开堆叠、
     * 未锁屏、标题/正文非空）时才跳过滚动；任一条件不满足时内容卡不会出现，滚动照常进行，
     * 避免滚动和内容卡都不出现。音乐/流体云的既有滚动逻辑不受影响。
     */
    fun shouldSkipStatusScroll(
        bubbleEligible: Boolean,
        previewActive: Boolean,
        isCall: Boolean,
        noticeOnly: Boolean,
        hasContent: Boolean,
        previewExists: Boolean = false,
        stackOpen: Boolean = false,
        deviceLocked: Boolean = false,
        previewConsumed: Boolean = false,
    ): Boolean {
        if (!bubbleEligible || !hasContent) return false
        // 通话内容卡不受内容卡开关与只通知模式约束（与 skipReason 的 isCall 豁免同口径）。
        if (isCall) return true
        return skipReason(
            previewActive = previewActive,
            isCall = isCall,
            noticeOnly = noticeOnly,
            previewExists = previewExists,
            stackOpen = stackOpen,
            deviceLocked = deviceLocked,
            hasContent = hasContent,
            previewConsumed = previewConsumed,
        ) == null
    }
}

/**
 * 气泡到点后的处理步骤（纯逻辑，可在 JVM 单测里直接验证顺序）。
 *
 * - 自动消失 / 只通知模式：直接收起，不贴边、不变暗。
 * - 变暗留置：先贴边到最近边缘，再进入变暗留置（不可贴边时退回原地变暗）。
 * - 关闭变暗留置：按原规则贴边收起；不可贴边时直接收起。
 */
internal enum class BubbleTimeoutStep {
    Dismiss,
    Dock,
    Dim,
}

internal object BubbleTimeoutPolicy {
    fun steps(
        dismissOnTimeout: Boolean,
        noticeOnly: Boolean,
        dimOnTimeout: Boolean,
        dockingAllowed: Boolean,
    ): List<BubbleTimeoutStep> = when {
        dismissOnTimeout || noticeOnly -> listOf(BubbleTimeoutStep.Dismiss)
        dimOnTimeout && dockingAllowed ->
            listOf(BubbleTimeoutStep.Dock, BubbleTimeoutStep.Dim)
        dimOnTimeout -> listOf(BubbleTimeoutStep.Dim)
        dockingAllowed -> listOf(BubbleTimeoutStep.Dock)
        else -> listOf(BubbleTimeoutStep.Dismiss)
    }
}
