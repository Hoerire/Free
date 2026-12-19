package io.github.hoerire.free.platform.coloros

import io.github.hoerire.free.logic.FreeformSettingsPlanPolicy
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.ViewConfiguration
import android.view.WindowManager
import io.github.hoerire.free.apps.SelectableEntry
import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.config.PinnedTarget
import io.github.hoerire.free.runtime.ModuleEnvironmentState
import io.github.hoerire.free.runtime.ProcessConfiguration
import io.github.hoerire.free.window.CornerRadialOverlayView
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import io.github.hoerire.free.runtime.OemReflection
/**
 * system_server 侧的底角手势协调器，本进程内唯一长期所有者：负责各协作类的接线与设置联动。
 *
 * 链路：[SystemServerGestureMonitor] 把整条指针流交给 [monitorDispatch]，在监视线程上分发；
 * 底角起手的指针流经 [pointerChannel] 排队，由 [gestureSession] 在主线程驱动菜单引擎，
 * 引擎判定激活后 [overlayHost] 创建浮层窗口。监视器必须建在本进程：抢流抢下的只是
 * 「这一个监视器通道」，事件继续投递给本进程；监视器若建在 SystemUI，抢完的 MOVE
 * 全落到另一个进程，这里的引擎只收到 DOWN，菜单永远不激活。
 *
 * 松手时按选中目标分两条启动路径：
 * - 普通应用：本进程持 ActivityOptions 直接 startActivity（见 [ColorOsFreeformEntryLauncher]）；
 * - 侧边栏条目（工具 / 快捷方式 / 侧边栏应用）：转交侧边栏进程执行原生路由
 *   （见 [ColorOsEntryCatalog]）。
 *
 * 环境门禁：横屏、游戏模式暂停、关键系统界面在前台、目标在排除列表内时一律不接管手势。
 * 浮层窗口类型见 [ColorOsFreeformOverlayWindow.createOverlayParams]，需压在输入法之上，
 * 否则键盘弹出会遮挡菜单。
 */
internal class ColorOsFreeformCoordinator(
    private val windowController: Any,
    private val loader: ClassLoader,
    private val configuration: ProcessConfiguration,
    private val environment: ModuleEnvironmentState,
    private val logger: (priority: Int, code: String, throwable: Throwable?) -> Unit,
) : CornerRadialOverlayView.Listener {
    private val handler: Handler = Handler(Looper.getMainLooper())

    private val context: Context = OemReflection.readField(windowController, "mContext") as Context

    private val catalogExecutor =
        ThreadPoolExecutor(
            1,
            1,
            0L,
            TimeUnit.MILLISECONDS,
            ArrayBlockingQueue<Runnable>(1),
            java.util.concurrent.ThreadFactory { task -> Thread(task, CATALOG_THREAD_NAME) },
            ThreadPoolExecutor.DiscardOldestPolicy(),
        )

    private val windowManager = context.getSystemService(WindowManager::class.java)

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()

    // 菜单启动绕开 ActivityStarter，这里把「禁用浮窗」的判定直接传给启动器。
    private val launcher = ColorOsFreeformLauncher(
        context,
        isZoomBlocked = { packageName ->
            lastSettings.isZoomLaunchExcluded(packageName) || lastSettings.isBlacklisted(packageName)
        },

        // 判断在 FanLaunchPolicy：有可见窗口就前置，否则正常启动。
        existingForm = { packageName -> taskReader.windowFormOf(packageName) },
        frontExisting = { packageName -> windowActions.bringWindowToFront(packageName) },
        toggleFlexible = { packageName -> windowActions.toggleFlexibleWindow(packageName) },

        // 总闸关掉时保持系统原判：不接管居中摆放，也不参与数量裁决。
        centerPlacement = {
            lastSettings.zoomInteractionActive && lastSettings.zoomMaxWindowCountEffective == 1
        },
    )

    private val windowGestures =
        ColorOsWindowGestures(context, windowController, configuration, handler)

    private val sidebar = ColorOsSidebarClient(context, handler, logger)

    /** 读任务状态：任务树、包名、用户、可见性与小窗形态。 */
    private val taskReader: ColorOsFreeformTaskReader = ColorOsFreeformTaskReader(context, windowController)

    /** 手势环境门禁与输入法可见性。 */
    private val gate: ColorOsFreeformEnvironmentGate =
        ColorOsFreeformEnvironmentGate(windowController, loader, environment) { lastSettings }

    /** 小窗系统入口的执行。 */
    private val windowActions: ColorOsFreeformWindowActions =
        ColorOsFreeformWindowActions(windowController, taskReader, logger, ::debug) { lastSettings }

    /** 贴边浮标的查询与展开。 */
    private val floatBalls: ColorOsFreeformFloatBalls = ColorOsFreeformFloatBalls(loader, taskReader)

    /** 广播发起方的 uid 校验。 */
    private val senders: ColorOsFreeformSenderCheck = ColorOsFreeformSenderCheck(context)

    /** 菜单浮层的窗口参数。 */
    private val overlayWindow: ColorOsFreeformOverlayWindow =
        ColorOsFreeformOverlayWindow(context, logger, { lastSettings }) { gate.isInputMethodVisible() }

    /** 接住菜单期间触摸的窗口；触摸交给底角手势会话做命中判定。 */
    private val touchRegion: ColorOsFreeformTouchRegion =
        ColorOsFreeformTouchRegion(
            context,
            windowManager,
            logger,
            ::trace,
            { overlay },
            { event, offsetY -> gestureSession.handleTouchRegionEvent(event, offsetY) },
            { gestureSession.onTouchRegionBackPressed() },
        )

    /** 菜单浮层的生命周期。 */
    private val overlayHost: ColorOsFreeformOverlayHost =
        ColorOsFreeformOverlayHost(
            context = context,
            windowManager = windowManager,
            handler = handler,
            logger = logger,
            debug = ::debug,
            trace = ::trace,
            listener = this,
            sidebar = sidebar,
            overlayWindow = overlayWindow,
            touchRegion = touchRegion,
            currentSettings = { lastSettings },
            hasSidebarPins = { hasSidebarPins(lastSettings) },
            refreshSidebarEntries = { sidebarEntries.refresh() },
            refreshCatalog = { appCatalog.refresh(lastSettings, reloadApps = true) },
            onMenuSessionStarted = { entryLaunchGeneration++ },
            cancelGesture = { gestureSession.cancelGesture() },
        )

    private val appCatalog: ColorOsAppCatalog =
        ColorOsAppCatalog(context, catalogExecutor, logger) { snapshot ->
            handler.post {
                // 后台任务结束时配置可能已变化，旧结果不得覆盖新外观。
                if (!snapshot.matches(lastSettings)) return@post
                overlayHost.applyCatalogSnapshot(snapshot)
            }
        }

    private val sidebarEntries = ColorOsEntryCatalog(
        context = context,
        handler = handler,
        log = logger,
        onCatalog = ::onSidebarEntries,
    )

    private fun onSidebarEntries(entries: List<SelectableEntry>) {
        appCatalog.updateSidebarEntries(entries, lastSettings)
    }

    private var entryLaunchGeneration = 0L

    /** 主线程写、手势线程（Free-corner-system）读，必须 volatile，否则改完开关读到的还是旧快照。 */
    @Volatile
    private var lastSettings = ModuleSettingsSnapshot(enabled = false)

    /** 「更多」面板的打开、回退与前置校验。 */
    private val morePanel: ColorOsFreeformMorePanel =
        ColorOsFreeformMorePanel(
            context = context,
            handler = handler,
            logger = logger,
            debug = ::debug,
            sidebar = sidebar,
            appCatalog = appCatalog,
            taskReader = taskReader,
            gate = gate,
            overlayHost = overlayHost,
            overlayWindow = overlayWindow,
            touchRegion = touchRegion,
            currentSettings = { lastSettings },
            endMenuGesture = { gestureSession.endMenuGesture() },
        )

    /** 返回手势触发的「全屏 ↔ 小窗」切换。 */
    private val formSwitcher: ColorOsFreeformFormSwitcher =
        ColorOsFreeformFormSwitcher(handler, logger, ::debug, taskReader, windowActions) { lastSettings }

    /** 菜单提交后的启动路径。 */
    private val entryLauncher: ColorOsFreeformEntryLauncher =
        ColorOsFreeformEntryLauncher(
            context = context,
            logger = logger,
            debug = ::debug,
            taskReader = taskReader,
            actions = windowActions,
            balls = floatBalls,
            gate = gate,
            sidebarEntries = sidebarEntries,
            launcher = launcher,
            overlayHost = overlayHost,
            currentSettings = { lastSettings },
            launchGeneration = { entryLaunchGeneration },
            nextLaunchGeneration = { ++entryLaunchGeneration },
        )

    /** 广播接收器与注册。 */
    private val receivers: ColorOsFreeformReceivers =
        ColorOsFreeformReceivers(
            context = context,
            handler = handler,
            logger = logger,
            debug = ::debug,
            configuration = configuration,
            sidebar = sidebar,
            senders = senders,
            currentSettings = { lastSettings },
            onPackageChanged = ::onPackageChanged,
            onPredictiveBackAction = ::performPredictiveBackAction,
            // 这三个回调由接收器投递到主线程后调用，这里直接执行，不重复投递。
            onPanelSwitchZoom = { packageName, userId ->
                entryLauncher.switchPanelTargetToZoom(packageName, userId)
            },
            onRadialPreview = { hitRangeDp -> overlayHost.showRadialPreview(hitRangeDp) },
            onRadialPreviewEnd = { overlayHost.endRadialPreview() },
        )

    /** 输入通道：监视器与 WMS 监听的注册、指针队列。 */
    private val pointerChannel: ColorOsFreeformPointerChannel =
        ColorOsFreeformPointerChannel(
            context = context,
            loader = loader,
            handler = handler,
            logger = logger,
            debug = ::debug,
            windowManagerService = { gate.readWindowManagerService() },
            onMonitorEvent = { event, generation -> monitorDispatch.onMonitorEvent(event, generation) },
            onWindowPointerEvent = { event, generation -> monitorDispatch.handleRawPointer(event, generation) },
            onQueuedEvent = { event -> gestureSession.processPointerEvent(event) },
        )

    /**
     * 底角手势会话：指针队列的消费与底角手势的状态机。
     *
     * 它的构造没有副作用，可以晚于引用它的协作类（触摸窗口、浮层宿主、「更多」面板、输入通道）初始化：
     * 这些协作类只在回调里引用它，回调都在构造完成之后才会执行。
     */
    private val gestureSession: ColorOsFreeformGestureSession =
        ColorOsFreeformGestureSession(
            context = context,
            handler = handler,
            environment = environment,
            gate = gate,
            pointerChannel = pointerChannel,
            overlayHost = overlayHost,
            touchRegion = touchRegion,
            logger = logger,
            debug = ::debug,
            trace = ::trace,
            currentSettings = { lastSettings },
            touchSlop = touchSlop,
            onGestureStarted = { entryLaunchGeneration++ },
            onEnvironmentUnavailable = ::retryEnvironmentStart,
            onProcessingFailed = ::unregisterPointerListener,
        )

    /** 桌面前的返回手势与「上下滑动」识别；只在输入监视器线程上运行。 */
    private val desktopGestures: ColorOsFreeformDesktopGestures =
        ColorOsFreeformDesktopGestures(
            context = context,
            handler = handler,
            environment = environment,
            gate = gate,
            logger = logger,
            debug = ::debug,
            morePanel = morePanel,
            formSwitcher = formSwitcher,
            currentSettings = { lastSettings },
            overlayPresent = { overlay != null },
            inCornerZone = { event, margin -> monitorDispatch.isInCornerZone(event, margin) },
            releaseCornerStream = { monitorDispatch.releaseCornerStream() },
            performAction = ::performPredictiveBackAction,
        )

    /** 监视线程上的事件分发：桌面手势优先，其次是原始指针流与抢流判定。 */
    private val monitorDispatch: ColorOsFreeformMonitorDispatch =
        ColorOsFreeformMonitorDispatch(
            context = context,
            environment = environment,
            windowGestures = windowGestures,
            desktopGestures = desktopGestures,
            pointerChannel = pointerChannel,
            gestureSession = gestureSession,
            overlayHost = overlayHost,
            handler = handler,
            debug = ::debug,
            currentSettings = { lastSettings },
            touchSlop = touchSlop,
        )

    fun start() {
        ColorOsFreeformRuntime.coordinator = this
        // 统一工具启动器必须先就绪：后续面板/菜单里的工具启动都汇到它。
        ToolLaunchDispatcher.start(context)
        // 识屏宿主被限制后台运行会让入口失效；开机纠正一次，之后省电策略再改也不会失效。
        ScreenIdentifyAppOps.ensure(context)
        handler.post {
            sidebarEntries.start()
            environment.start(context)
            environment.observe { applySettings(configuration.snapshot) }
            receivers.registerPackageObserver()
            receivers.registerPinnedTargetsObserver()
            receivers.registerToolLaunchObserver()
            receivers.registerPredictiveBackObserver()
            receivers.registerRadialPreviewObserver()
            configuration.observe {
                handler.post { applySettings(configuration.snapshot) }
            }
            overlayHost.prewarmOverlay()
        }
        logger(Log.INFO, "SYSTEM_GESTURE_COORDINATOR_READY", null)
    }

    /** 环境监视器上次重试时刻（主线程读写）。 */
    private var lastEnvRetryAt = 0L

    /**
     * 环境监视器瞬时失败重试：start 失败时内部已回滚 running（可重入），
     * 不重试则一次失败后永久 ENV_UNAVAILABLE。随 DOWN 触发并按间隔限频；
     * start 要求主线程，统一投递到 handler 执行。
     */
    private fun retryEnvironmentStart() {
        val now = android.os.SystemClock.uptimeMillis()
        if (now - lastEnvRetryAt < ENV_RETRY_INTERVAL_MS) return
        lastEnvRetryAt = now
        handler.post { runCatching { environment.start(context) } }
    }

    private fun applySettings(settings: ModuleSettingsSnapshot) {
        // 做哪些联动由 FreeformSettingsPlanPolicy 按新旧设置快照算出；这里只按原顺序执行。
        val plan =
            FreeformSettingsPlanPolicy.decide(
                previous = lastSettings,
                settings = settings,
                pointerRegistered = pointerChannel.pointerRegistered,
                colorOs17OrNewer = ColorOsPlatform.isColorOs17OrNewer,
                catalogMatchesSettings = overlayHost.catalogSnapshot.matches(settings),
                catalogEmpty =
                    overlayHost.catalogSnapshot.radialApps.isEmpty() && overlayHost.catalogSnapshot.alternateRadialApps.isEmpty(),
                hasSidebarPins = hasSidebarPins(settings),
                hostingPanel = overlay?.isPanelHost() == true,
            )
        if (plan.resetPanelFallback) morePanel.resetFallback()
        lastSettings = settings
        // 「更多」面板冷启动要 2.2–2.4s：模块开着就用一条常驻绑定把侧边栏 :ui 进程按住，
        // 让每次打开都走热进程（约 0.85s）。
        sidebar.syncKeepAlive(settings.enabled)
        // 「屏蔽键盘」是否真的到了本进程：设置推送/落地的诊断（诊断模式）。
        trace("SYSTEM_SETTINGS_APPLIED_pkb" + settings.pauseInKeyboard)
        // 长按静音被关掉（或模块整体停用）时把还静着的应用恢复回去，否则会永久没声音。
        if (!settings.longPressMuteEffective) windowGestures.releaseAll()
        // 命中范围预览刻意不压暗设置页：设置推送不能在拖动期间把遮罩加回来。
        if (overlay?.isPreviewMode() != true) {
            overlay?.setBackdropAlpha(ModulePreferences.backdropShadeAlpha(settings.backdropLevel))
        }
        overlay?.setHideMore(settings.radialHideMore)
        // monitor 的消费者不止底角菜单：桌面手势、桌面返回手势（都在 system_server 输入通道里判定）
        // 与迷你窗长按静音也挂在同一条流上。任一需要就保持注册；底角关掉时
         // **不得**一并拆除，否则桌面手势/桌面返回手势永远收不到事件（它们只在这条回调里）。
        //
        // 这里不看环境：环境判定本来就分两层（监视线程上的角区归属判定与底角手势会话的指针处理都会拒绝），
        // 若按环境决定是否注销，改设置时一旦环境判定暂时为 false，
        // monitor 就被拆掉且再也没人重建，表现是"改完触发范围后菜单完全拉不出来"。
        if (plan.monitorActive) {
            pointerChannel.registerPointerListener()
        } else {
            unregisterPointerListener()
        }
        // 目录同时供菜单与内建「更多」面板使用，跟着「面板是否可能被打开」走，
        // 不只看底角：关掉底角后返回手势下拉仍要有内容可显示。
        if (settings.morePanelTriggerActive) {
            if (plan.refreshSidebarEntries) sidebarEntries.refresh()
            if (plan.refreshCatalog) {
                appCatalog.refresh(settings, reloadApps = plan.reloadCatalogApps)
            }
        }
        // 底角关闭只该收掉「菜单」：正在承载「更多」面板的窗口属于另一条链路
        // （返回手势），面板自己的状态机还没结束，不能连带拆掉。
        if (plan.teardownMenu) {
            sidebar.cancel()
            resetActiveGestureState()
            overlayHost.removeOverlay()
        }
    }

    /** 底角关闭 / 模块停用：把仍在进行的菜单手势就地收场。 */
    private fun resetActiveGestureState() {
        entryLaunchGeneration++
        gestureSession.resetActiveGesture()
    }

    /** 任一组里是否有需要向侧边栏进程解析的条目（工具 / 快捷方式 / 分身）。 */
    private fun hasSidebarPins(settings: ModuleSettingsSnapshot): Boolean =
        settings.pinnedTargets.any { it is PinnedTarget.Sidebar } ||
            settings.alternatePinnedTargets.any { it is PinnedTarget.Sidebar }

    /** 手势生命周期事件：受「诊断模式」控制。 */
    private fun trace(code: String) {
        // 同样受「诊断模式」控制：关掉之后连这些状态点也不输出，
        // 否则一次手势仍会刷出十几行（DOWN/REJECTED/ACTIVATE/SHOWN/COMMIT…）。
        if (io.github.hoerire.free.log.VerboseLog.enabled) {
            logger(Log.DEBUG, code, null)
        }
    }

    /** 高频/细节日志，仍受设置里的诊断模式开关控制（MOVE、启动细节、通知等）。 */
    private fun debug(code: String) {
        if (io.github.hoerire.free.log.VerboseLog.enabled) logger(Log.DEBUG, code, null)
    }

    override fun onEntryCommitted(entry: RadialEntry) {
        // 诊断：菜单里一次提交的最早落点。没有这行说明点击没进模块的浮层（可能是原生面板）。
        debug(
            "FAN_COMMIT_" + entry.target.javaClass.simpleName + "_" +
                ((entry.target as? PinnedTarget.Sidebar)?.alias ?: "") + "_gen" + pointerChannel.pointerGeneration,
        )
        entryLaunchGeneration++
        val generation = pointerChannel.pointerGeneration
        gestureSession.endMenuGesture()
        // 取屏类工具要求浮层彻底消失后再执行；应用/快捷方式让浮层自己播一段
        // "缩回底角"的动画，启动不等它（下面的 handler.post 立即执行），
        // 动画播完由 onDismissRequested 回调移除窗口。
        val requiresHiddenOverlay =
            (entry.target as? PinnedTarget.Sidebar)?.kind == PinnedTarget.Kind.Tool
        if (requiresHiddenOverlay) {
            overlayHost.removeOverlay()
        } else {
            // 选中应用/快捷方式：模糊在 200ms 内淡出，不跟满缩回动画。
            // 启动是并行发起的，小窗一出现就该是清晰的；但也不应瞬间跳变。
            overlayHost.fadeBlurAfterCommit()
            val view = overlay
            if (view != null) {
                view.retractAnimated()
                // 正常退场动画结束由组合层回调移除；动画或回调缺失时由宿主兜底移除窗口与触摸层。
                overlayHost.armExitFallback()
            } else {
                overlayHost.removeOverlay()
            }
        }
        handler.post {
            if (generation == pointerChannel.pointerGeneration) entryLauncher.launchCommittedEntry(entry)
        }
    }

    override fun onDismissRequested() {
        // 浮层关闭即本次手势收场：连同抢流会话与待消费的激活一起清掉；不清空时，下一次按下
        // 会被当作抢流后系统重发的按下而立即呼出浮层（见 [ColorOsFreeformGestureSession.onOverlayDismissed]）。
        gestureSession.onOverlayDismissed()
        // 退场动画结束后立即移除窗口。
        overlayHost.removeOverlay()
    }

    override fun onCleanupFailed(throwable: Throwable) {
        overlayHost.logOverlayFailure("SYSTEM_OVERLAY_DISPOSE_FAILED", throwable)
    }

    /** 执行返回手势动作：应用内（SystemUI 广播）与桌面（system_server 输入监视器）共用。 */
    private fun performPredictiveBackAction(
        action: String,
        sideLeft: Boolean,
        x: Float,
        y: Float,
        requireNoOverlay: Boolean = false,
    ) {
        if (action == ModulePreferences.ACTION_PREDICTIVE_BACK_MORE_PANEL) {
            handler.post { morePanel.openMorePanelFromGesture(sideLeft, x, y, requireNoOverlay) }
        } else if (action == ModulePreferences.ACTION_PREDICTIVE_BACK_ZOOM) {
            handler.post { formSwitcher.toggleFocusedWindowForm() }
        }
    }

    /** 当前菜单浮层；窗口的创建与移除在 [ColorOsFreeformOverlayHost]，这里只读。 */
    private val overlay: CornerRadialOverlayView?
        get() = overlayHost.overlay

    /** 输入通道注销时同步收场桌面手势的跟踪状态，与注销代次的递增保持原有顺序。 */
    private fun unregisterPointerListener() {
        pointerChannel.unregisterPointerListener {
            desktopGestures.desktopBackStream = false
            desktopGestures.desktopSwipeTracker.reset()
        }
    }

    /** 应用增删改：目录与侧边栏条目可能过期，模块启用时刷新。 */
    private fun onPackageChanged() {
        sidebarEntries.invalidate()
        if (!lastSettings.enabled) return
        appCatalog.refresh(lastSettings)
        if (hasSidebarPins(lastSettings)) sidebarEntries.refresh()
    }

    override fun onEntryAnimationStarted(view: CornerRadialOverlayView) =
        overlayHost.onEntryAnimationStarted(view)

    override fun onBackdropExitStarted() = overlayHost.onBackdropExitStarted()

    /** 菜单上的「更多」：交给 [ColorOsFreeformMorePanel]，由它决定原生面板或内建面板。 */
    override fun onMorePanelRequested() = morePanel.openMorePanelRequested()

    /** 气泡点开新小窗但窗口数量已满时：把最旧的普通小窗退成迷你窗。 */
    internal fun demoteOldestOrdinaryToMini(
        excludedPackage: String? = null,
        excludedUserId: Int = -1,
    ): Boolean = windowActions.demoteOldestOrdinaryToMini(excludedPackage, excludedUserId)

    private companion object {
        const val CATALOG_THREAD_NAME = "Free-Catalog"
        /** 环境监视器启动失败后的重试间隔：随 DOWN 触发，限频避免持续失败时每次按下都投递。 */
        const val ENV_RETRY_INTERVAL_MS = 5_000L
    }
}
