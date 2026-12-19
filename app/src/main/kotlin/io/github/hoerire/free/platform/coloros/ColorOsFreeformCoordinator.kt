package io.github.hoerire.free.platform.coloros

import io.github.hoerire.free.logic.FreeformOverlayGeometry
import io.github.hoerire.free.logic.FreeformPilferGate
import io.github.hoerire.free.logic.FreeformPilferVerdict
import io.github.hoerire.free.logic.FreeformSettingsPlanPolicy
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.WindowManager
import io.github.hoerire.free.apps.SelectableEntry
import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.config.PinnedTarget
import io.github.hoerire.free.gesture.AdaptiveCornerGestureConfig
import io.github.hoerire.free.gesture.CornerGestureConfig
import io.github.hoerire.free.gesture.CornerGestureEngine
import io.github.hoerire.free.gesture.CornerSide
import io.github.hoerire.free.gesture.CornerTriggerRegion
import io.github.hoerire.free.gesture.GestureAction
import io.github.hoerire.free.gesture.GesturePhase
import io.github.hoerire.free.hook.ModuleEnvironmentState
import io.github.hoerire.free.logic.DesktopSwipePanelPolicy
import io.github.hoerire.free.logic.DesktopSwipePanelTracker
import io.github.hoerire.free.logic.PredictiveBackDesktopTracker
import io.github.hoerire.free.logic.PredictiveBackDesktopTrigger
import io.github.hoerire.free.hook.ProcessConfiguration
import io.github.hoerire.free.window.CornerRadialOverlayView
import io.github.hoerire.free.window.CornerTouchRegionView
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import io.github.hoerire.free.hook.OemReflection
import io.github.hoerire.free.platform.coloros.ColorOsFreeformPointerChannel.QueuedPointerEvent
/**
 * system_server 侧的底角手势协调器，本进程内唯一长期所有者：
 * 输入通道、手势引擎与菜单会话状态归它，读状态与执行动作分别交给协作类。
 *
 * 链路：[SystemServerGestureMonitor] 把整条指针流喂进 [gestureEngine]；引擎判定激活后
 * 由 [overlayHost] 创建浮层窗口。监视器必须建在本进程：pilferPointers() 抢下的只是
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

    private val gestureEngine = CornerGestureEngine()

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

    /** 接住菜单期间触摸的窗口。 */
    private val touchRegion: ColorOsFreeformTouchRegion =
        ColorOsFreeformTouchRegion(
            context,
            windowManager,
            logger,
            ::trace,
            { overlay },
            ::handleTouchRegionEvent,
            ::onTouchRegionBackPressed,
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
            cancelGesture = { gestureEngine.cancel() },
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

    // 从 Activate（开始 pilfer）到 UP/CANCEL 之间为 true。
    // 这段时间里的重复 DOWN 不能当新流处理，否则会把引擎打回 Armed。
    private var pilferSessionActive = false

    // 抢流期间收到系统 CANCEL 后的观察窗：只有在没有任何 MOVE 为这条流"续命"时，
    // 才认定为流已断，按取消收场。见 [scheduleCancelWatch]。
    private var cancelWatchToken = 0L

    private var cancelWatchScheduled = false

    /** 当前这条指针流是不是从角落起手的；monitor 线程读写。 */
    @Volatile private var cornerStream = false
    /** 上一次指针事件的时间戳；用来识别"新手势"并复位卡住的抢流会话。 */
    private var lastPointerEventAt = 0L

    /** 主线程写、手势线程（Free-corner-system）读，必须 volatile，否则改完开关读到的还是旧快照。 */
    @Volatile
    private var lastSettings = ModuleSettingsSnapshot(enabled = false)

    private var activeEnvironmentApproved = false

    private var activeGestureConfig: CornerGestureConfig? = null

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
            endMenuGesture = {
                activeEnvironmentApproved = false
                gestureEngine.cancel()
            },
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
            onPanelSwitchZoom = { packageName, userId ->
                handler.post { entryLauncher.switchPanelTargetToZoom(packageName, userId) }
            },
            onRadialPreview = { hitRangeDp -> handler.post { overlayHost.showRadialPreview(hitRangeDp) } },
            onRadialPreviewEnd = { handler.post { overlayHost.endRadialPreview() } },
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
            onMonitorEvent = ::onMonitorEvent,
            onWindowPointerEvent = { event, generation -> handleRawPointer(event, generation) },
            onQueuedEvent = ::processPointerEvent,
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
        // 这里不看环境：环境判定本来就分两层（isInCornerZone 与 handlePointerEvent 都会拒），
        // 若按环境决定是否注销，改设置时一旦环境判定暂时为 false，
        // monitor 就被拆掉且再也没人重建，表现是"改完触发范围后菜单完全拉不出来"。
        if (plan.monitorActive) {
            pointerChannel.registerPointerListener()
        } else {
            unregisterPointerListener()
        }
        // 目录同时供菜单与内建「更多」面板使用，跟着「面板是否可能被打开」走，
        // 不再只看底角：关掉底角后返回手势下拉仍要有内容可显示。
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
        activeEnvironmentApproved = false
        activeGestureConfig = null
        gestureEngine.cancel()
    }

    /**
     * 这次按下是否落在角落热区。
     *
     * 只用来决定"这条流要不要继续处理"，与引擎判定同一套参数，保证两边判断一致。
     * 必须在 monitor 线程调用，避免每帧都跨线程。
     *
     * [margin] 放大半径：桌面返回手势的禁区比扇形热区再外扩一圈，
     * 斜着起手时手指在边缘抖动也不会掉进角落菜单的判定里。
     */
    private fun isInCornerZone(event: MotionEvent, margin: Float = 1f): Boolean {
        val settings = lastSettings
        // 底角关掉时角区不再属于菜单：monitor 可能还在（桌面返回手势/长按静音），
        // 但这批事件不该被当成菜单手势复制进队列。
        if (!settings.cornerInteractionActive) return false
        if (!environment.isGestureAllowed()) return false
        val metrics = context.resources.displayMetrics
        return CornerTriggerRegion.detectSide(
            x = event.x,
            y = event.y,
            displayWidth = metrics.widthPixels.toFloat(),
            displayHeight = metrics.heightPixels.toFloat(),
            radius = CornerTriggerRegion.radiusPx(settings.cornerTriggerRangeDp, metrics.density) * margin,
            leftEnabled = settings.leftCornerEnabled,
            rightEnabled = settings.rightCornerEnabled,
        ) != null
    }

    /** 桌面返回手势：只在「返回手势 → 桌面支持」开启且桌面在前台时介入。 */
    private val desktopBackTracker = PredictiveBackDesktopTracker()

    /** 桌面「上下滑动」打开「更多」面板的识别器（仅 monitor 线程读写）。 */
    private val desktopSwipeTracker = DesktopSwipePanelTracker()

    /**
     * 当前这条指针流已由桌面返回手势接手（仅 monitor 线程读写）。
     *
     * 与 [PredictiveBackDesktopTracker.isActive] 的区别：即使中途命中被拒、多指取消等
     * 让 tracker 回到 Idle，这条流的后续 MOVE/UP 仍按桌面临界处理，不再进入角区逻辑与抢流。
     */
    private var desktopBackStream = false

    /**
     * 桌面返回手势（「返回手势 → 桌面支持」）：桌面/启动器前台没有返回目标，系统不会开始
     * 返回手势，所以这里在 system_server 的输入监视器上补上边缘内滑识别，并复用与应用内
     * 相同的方向判定（[PredictiveBackDesktopTracker] / [PredictiveBackSwipeTracker]）。
     *
     * 桌面路径全程只观察、不抢流、不注入取消：SystemUI 的原生侧滑预览需要继续收到事件，
     * 由系统照常维持与收起。手指越过方向/距离阈值的那一帧就做前置校验并立即执行动作
     * （与手势内越过阈值即触发一致）；同一流的后续 MOVE/UP 只维持归属与清理，不会重复执行。
     * ACTION_CANCEL 与多指按下会结束跟踪：未命中的流不再补触发，已执行的动作不回滚。
     */
    private fun handleDesktopBackSwipe(event: MotionEvent) {
        val settings = lastSettings
        if (!ColorOsPlatform.isColorOs17OrNewer || !settings.predictiveBackDesktopEffective) {
            if (desktopBackTracker.isActive) desktopBackTracker.cancel()
            return
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                desktopBackTracker.cancel()
                if (!canStartDesktopBack(event)) return
                val metrics = context.resources.displayMetrics
                val width = metrics.widthPixels.toFloat()
                val edgeZone = PredictiveBackDesktopTracker.EDGE_ZONE_DP * metrics.density
                val left = event.rawX <= edgeZone
                val right = event.rawX >= width - edgeZone
                if (!left && !right) return
                val leftEdge = if (left && right) event.rawX < width / 2f else left
                // 这条流归桌面返回手势，避免中途被取消后继续按旧角区流复制事件。
                cornerStream = false
                desktopBackTracker.begin(event.rawX, event.rawY, leftEdge)
                debug(
                    "DESKTOP_BACK_SWIPE_PENDING_" + (if (leftEdge) "L" else "R") +
                        "_x" + event.rawX.toInt() + "_y" + event.rawY.toInt(),
                )
            }
            MotionEvent.ACTION_MOVE -> {
                if (!desktopBackTracker.isActive) return
                // 已命中并执行过：继续放行给 SystemUI 驱动原生预览，不再重复判定。
                if (desktopBackTracker.isTriggered) return
                val metrics = context.resources.displayMetrics
                val trigger =
                    desktopBackTracker.move(
                        x = event.rawX,
                        y = event.rawY,
                        now = android.os.SystemClock.uptimeMillis(),
                        snapshot = settings,
                        density = metrics.density,
                    )
                if (trigger == null) return
                val isMorePanel =
                    trigger.action == ModulePreferences.ACTION_PREDICTIVE_BACK_MORE_PANEL
                val label = if (isMorePanel) "MORE_PANEL" else "ZOOM"
                debug("DESKTOP_BACK_SWIPE_" + label)
                // 命中当帧先确认动作确实能执行：被环境/前景/目标形态拦下时取消跟踪，
                // 不执行动作；这条流仍归桌面路径，后续继续放行给系统、不再落到底角或抢流。
                val blocked = desktopBackActionBlockReason(trigger.action)
                if (blocked != null) {
                    debug("DESKTOP_BACK_SWIPE_REJECTED_" + label + "_" + blocked)
                    desktopBackTracker.cancel()
                    cornerStream = false
                    return
                }
                debug("DESKTOP_BACK_SWIPE_ACCEPT_" + label)
                // 与手势内一致：越过阈值就立刻执行，不再等 ACTION_UP（不等松手）。
                // 不抢流、不注入取消，原生预览由系统照常维持到松手；后续 MOVE/UP 不再触发。
                executeDesktopBackTrigger(trigger)
            }
            MotionEvent.ACTION_UP -> {
                debugDesktopBackNoAction(settings)
                val fired = desktopBackTracker.end()
                if (fired) {
                    // 动作已在命中当帧执行；抬手只结束本次流，绝不再执行一遍。
                    debug("DESKTOP_BACK_SWIPE_UP_AFTER_FIRE")
                } else if (desktopBackStream) {
                    debug("DESKTOP_BACK_SWIPE_UP_NO_ACTION")
                }
            }
            MotionEvent.ACTION_CANCEL -> {
                debugDesktopBackNoAction(settings)
                if (desktopBackTracker.isTriggered) {
                    debug("DESKTOP_BACK_SWIPE_CANCEL_AFTER_FIRE")
                } else if (desktopBackTracker.isActive) {
                    debug("DESKTOP_BACK_SWIPE_CANCEL")
                }
                desktopBackTracker.cancel()
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                // 多指按下：尚未命中则放弃跟踪，避免后续松手误触发；
                // 已命中并执行过则保持已触发状态到抬手，不撤回动作也不重复执行。
                if (!desktopBackTracker.isTriggered) {
                    if (desktopBackTracker.isActive) debug("DESKTOP_BACK_SWIPE_POINTER_CANCEL")
                    desktopBackTracker.cancel()
                }
            }
            else -> Unit
        }
    }

    /**
     * 命中当帧立即执行桌面返回动作（与手势内越过阈值即触发一致）。
     * 执行前重新做一遍前置校验，避免命中与执行之间状态变化导致误动作。
     */
    private fun executeDesktopBackTrigger(trigger: PredictiveBackDesktopTrigger) {
        val isMorePanel =
            trigger.action == ModulePreferences.ACTION_PREDICTIVE_BACK_MORE_PANEL
        val label = if (isMorePanel) "MORE_PANEL" else "ZOOM"
        val blocked = desktopBackActionBlockReason(trigger.action)
        if (blocked != null) {
            debug("DESKTOP_BACK_SWIPE_FIRE_REJECTED_" + label + "_" + blocked)
            return
        }
        debug("DESKTOP_BACK_SWIPE_FIRE_" + label)
        performPredictiveBackAction(
            trigger.action,
            trigger.leftEdge,
            trigger.x,
            trigger.y,
            requireNoOverlay = isMorePanel,
        )
    }

    /** 跟踪过但没命中动作：记录方向与当前模式，便于区分原因。 */
    private fun debugDesktopBackNoAction(settings: ModuleSettingsSnapshot) {
        if (!desktopBackTracker.isTracking) return
        // 跟踪过但没命中动作：把方向与当前模式记下来，便于区分"方向未绑定动作"
        // （例如仅下拉方案里的上滑）与"位移不够/角度被拒"。
        val delta = desktopBackTracker.lastDelta
        debug(
            "DESKTOP_BACK_SWIPE_NO_ACTION_" + (if (delta <= 0f) "UP" else "DOWN") +
                "_dy" + delta.toInt() +
                "_mode" + settings.predictiveBackMode.name,
        )
    }

    /** 桌面返回手势命中后，动作真正执行前的前置条件；返回 null 表示可以执行。 */
    private fun desktopBackActionBlockReason(action: String): String? =
        when (action) {
            ModulePreferences.ACTION_PREDICTIVE_BACK_MORE_PANEL ->
                morePanel.morePanelBlockReason(requireNoOverlay = true)
            ModulePreferences.ACTION_PREDICTIVE_BACK_ZOOM -> formSwitcher.zoomToggleBlockReason()
            else -> "UNKNOWN_ACTION"
        }

    /** 桌面返回手势的起手资格：桌面前台 + 手势环境允许 + 单指触屏 + 避开底角热区。 */
    private fun canStartDesktopBack(event: MotionEvent): Boolean {
        val reason = desktopBackStartBlockReason(event)
        if (reason != null) {
            debug("DESKTOP_BACK_SWIPE_START_REJECT_" + reason)
            return false
        }
        return true
    }

    private fun desktopBackStartBlockReason(event: MotionEvent): String? {
        if (overlay != null) return "OVERLAY_PRESENT"
        gate.blockReason()?.let { return "ENV_" + it }
        if (environment.foregroundPackageName() !in ColorOsFreeformFormSwitcher.LAUNCHER_PACKAGES) return "NOT_LAUNCHER"
        if (!event.isFromSource(android.view.InputDevice.SOURCE_TOUCHSCREEN)) return "NOT_TOUCHSCREEN"
        if (event.pointerCount != 1 || event.getToolType(0) != MotionEvent.TOOL_TYPE_FINGER) {
            return "NOT_SINGLE_FINGER"
        }
        // 起手落在底角热区里的流仍归底角手势，不参与桌面返回手势。
        if (isInCornerZone(event, CORNER_BLOCK_MARGIN)) return "CORNER_ZONE"
        return null
    }

    /**
     * 桌面「上下滑动」：快速上滑再折返下滑 → 打开「更多」面板。
     *
     * 在 system_server 的 InputMonitor 上判定（桌面自己的输入入口收不到真实触摸），
     * 只在桌面前台、单指、整段 ≤ [DesktopSwipePanelTracker.FAST_MS] 且两段都够长时接管；
     * 命中后返回 true，由监视器执行 pilferPointers，桌面收到 CANCEL、不会停在半开抽屉。
     * 优先级：桌面返回手势接手的流由调用方提前放行，不会进入这里；起手在底角热区内的流
     * 整条不参与；命中当帧先校验「更多」面板前置条件，被拦下时不抢流，把指针流还给桌面。
     */
    private fun handleDesktopVSwipe(event: MotionEvent): Boolean {
        val settings = lastSettings
        if (!settings.desktopSwipePanelEffective) {
            desktopSwipeTracker.reset()
            return false
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                desktopSwipeTracker.reset()
                val reason = desktopSwipeStartBlockReason(event)
                if (reason != null) {
                    debug("DESKTOP_SWIPE_PANEL_START_REJECT_" + reason)
                    return false
                }
                desktopSwipeTracker.begin(event.rawY, android.os.SystemClock.uptimeMillis())
                return false
            }
            MotionEvent.ACTION_MOVE -> {
                // 已命中：持续返回 true 保持抢流直到抬手/取消，不重复执行动作。
                if (desktopSwipeTracker.isTriggered) return true
                if (!desktopSwipeTracker.isTracking) return false
                val density = context.resources.displayMetrics.density
                val triggered =
                    desktopSwipeTracker.move(
                        event.rawY,
                        android.os.SystemClock.uptimeMillis(),
                        density,
                    )
                if (!triggered) return false
                val blocked = morePanel.morePanelBlockReason(requireNoOverlay = true)
                if (blocked != null) {
                    debug("DESKTOP_SWIPE_PANEL_REJECT_" + blocked)
                    desktopSwipeTracker.cancel()
                    return false
                }
                val width = context.resources.displayMetrics.widthPixels
                val leftSide = event.rawX < width / 2f
                logger(Log.INFO, "DESKTOP_SWIPE_PANEL_TRIGGER", null)
                handler.post {
                    morePanel.openMorePanelFromGesture(
                        leftSide,
                        event.rawX,
                        event.rawY,
                        requireNoOverlay = true,
                    )
                }
                return true
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                // 多指按下：未命中则放弃跟踪，避免后续误触发；已命中则维持抢流到抬手。
                if (desktopSwipeTracker.isTriggered) return true
                desktopSwipeTracker.cancel()
                return false
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> return desktopSwipeTracker.end()
            else -> return desktopSwipeTracker.isTriggered
        }
    }

    /** 桌面手势的起手资格：开关 + 环境门禁 + 桌面前台 + 单指触屏 + 避开底角热区。 */
    private fun desktopSwipeStartBlockReason(event: MotionEvent): String? =
        DesktopSwipePanelPolicy.startBlockReason(
            switchActive = lastSettings.desktopSwipePanelEffective,
            overlayPresent = overlay != null,
            environmentBlockReason = gate.blockReason(),
            foregroundInLauncher = environment.foregroundPackageName() in ColorOsFreeformFormSwitcher.LAUNCHER_PACKAGES,
            fromTouchscreen = event.isFromSource(android.view.InputDevice.SOURCE_TOUCHSCREEN),
            singleFinger =
                event.pointerCount == 1 &&
                    event.getToolType(0) == MotionEvent.TOOL_TYPE_FINGER,
            inCornerZone = isInCornerZone(event, CORNER_BLOCK_MARGIN),
        )

    /** 原始指针流：浮动窗口手势、菜单外点击、角区归属都在这里判一次。 */
    private fun handleRawPointer(event: MotionEvent, generation: Long): Boolean {
        // 浮动窗口手势（长按静音、双击放大）：与角区手势互不影响，先看它。
        windowGestures.onEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            // 菜单已经挂出来时，主窗口不可触摸，事件会穿透到下层应用：
            // 这里只是"看一眼"有没有点在菜单外面，用来关闭菜单。
            if (overlay != null) {
                // 只对「菜单」做点空白关闭。面板背景不算菜单：面板是系统独立窗口，
                // 它自己处理点空白/返回键；这里再收一次会在面板刚打开时
                // （面板打开后系统重发 DOWN）把背景层直接拆掉。
                if (overlay?.isPanelHost() != true) {
                    val y = event.y
                    handler.post { handleOutsideTouch(y) }
                }
                cornerStream = false
            } else {
                // 区域归属只在 DOWN 判定一次，避免手指滑出角区后 MOVE 被放给应用。
                cornerStream = isInCornerZone(event)
            }
        }
        if (cornerStream) pointerChannel.enqueuePointerEvent(event, generation)
        // 旁观者从不抢流；返回 false 让系统继续按原来的路由分发。
        return false
    }

    private fun processPointerEvent(queued: QueuedPointerEvent) {
        val event = queued.event
        try {
            if (!pointerChannel.isCurrent(queued.generation)) return
            if (event.actionMasked != MotionEvent.ACTION_DOWN && !pointerChannel.shouldForward(queued.stream)) return
            if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                entryLaunchGeneration++
            }
            handlePointerEvent(event)
            if (!shouldKeepPointerStream()) {
                activeEnvironmentApproved = false
                activeGestureConfig = null
                pointerChannel.ignore(queued.stream)
            }
        } catch (caught: RuntimeException) {
            gestureEngine.cancel()
            overlayHost.removeOverlay()
            unregisterPointerListener()
            logger(Log.ERROR, "SYSTEM_POINTER_PROCESSING_FAILED", caught)
        } finally {
            event.recycle()
        }
    }

    // 「更多」面板开着时指针流必须继续：否则菜单呼不出来，页就没有机会把面板收掉。
    private fun shouldKeepPointerStream(): Boolean =
        activeEnvironmentApproved && when (gestureEngine.phase) {
            GesturePhase.Armed, GesturePhase.Revealing, GesturePhase.Selecting -> true
            else -> false
        }

    // 与 UI 引擎分开的一份判定实例：只在 monitor 线程同步跑，专门回答"这一帧能不能抢流"。
    // 抢流不可逆，所以必须等引擎确认这是角落斜推（Activate）再抢，不能让普通点击陪葬。
    private val pilferEngine = CornerGestureEngine()

    /** 本条手势是否已经输出过抢流诊断（防止每帧重复打点）。 */
    private var pilferLoggedThisGesture = false

    private var pilferConfig: CornerGestureConfig? = null

    private var pilferDownX = 0f

    private var pilferDownY = 0f

    /** 本次抢流时手指累计位移（像素），仅用于诊断输出。 */

    /** 抢流即激活：抢流成功那刻的手势方向与原始落点，重发 DOWN 时消费。 */
    private var pilferActivateSide: CornerSide? = null

    private var pilferActivateX = 0f

    private var pilferActivateY = 0f

    private fun shouldStartPilfer(event: MotionEvent): Boolean =
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                pilferEngine.cancel()
                pilferConfig = null
                val settings = lastSettings
                // 只有底角菜单会抢流。底角关掉而 monitor 仍在（为桌面返回手势/长按静音保留）时，
                // 绝不能因为角落热区仍在就抢占应用的指针流：菜单不会弹出，该指针流随即丢弃。
                if (!settings.cornerInteractionActive || !environment.isGestureAllowed()) {
                    false
                } else {
                    val metrics = context.resources.displayMetrics
                    val config =
                        AdaptiveCornerGestureConfig.create(
                            displayWidth = metrics.widthPixels.toFloat(),
                            displayHeight = metrics.heightPixels.toFloat(),
                            touchSlop = touchSlop,
                            density = metrics.density,
                            triggerRangeDp = settings.cornerTriggerRangeDp,
                            leftEnabled = settings.leftCornerEnabled,
                            rightEnabled = settings.rightCornerEnabled,
                        )
                    pilferConfig = config
                    pilferDownX = event.x
                    pilferDownY = event.y
                    pilferEngine.down(event.getPointerId(0), event.x, event.y, config)
                    false
                }
            }
            MotionEvent.ACTION_MOVE -> {
                val config = pilferConfig ?: return false
                val index = event.findPointerIndex(event.getPointerId(0)).coerceAtLeast(0)
                val x = event.getX(index)
                val y = event.getY(index)
                // 抢流时机压到"第一个 MOVE"：
                // 页面横向滚动是按手指位移累加的，只要应用多收到一帧 MOVE 就会滚一段，
                // 接管后回弹即用户可见的横移。等 touchSlop（8dp≈28px）才抢，
                // 这 28px 已经足够桌面翻小半页。所以这里只用一个极小的位移阈值抑制手指抖动，
                // 方向判定照旧：偏上（回桌面/迷你窗）让给系统，其余立刻抢。
                if (pilferEngine.phase == GesturePhase.Armed) {
                    // 三道比例判据在 FreeformPilferGate：位移过小、偏上、过于水平都只让这一帧，
                    // 不弃权整条手势。
                    val verdict =
                        FreeformPilferGate.evaluate(
                            downX = pilferDownX,
                            downY = pilferDownY,
                            x = x,
                            y = y,
                            displayWidthPx = config.displayWidth,
                        )
                    if (verdict !is FreeformPilferVerdict.Take) return false
                    // 诊断：抢流这一刻手指已经移动了多远。数值大说明应用在抢流前就收到了足够的位移。
                    logFirstPilfer(verdict.movedPx)
                    // 抢流即激活：抢流判定已确认这是角区斜推手势（非上滑方向），
                    // 记下方向与原始落点，等重发 DOWN 到达 UI 引擎时直接进入 Revealing，
                    // 不再等后续 MOVE 攒位移。快速轻扫（抢流后数毫秒内抬手）的 MOVE 流
                    // 太短，等 MOVE 判定来不及，表现为菜单划不出来。
                    pilferActivateSide = if (verdict.leftSide) CornerSide.Left else CornerSide.Right
                    pilferActivateX = pilferDownX
                    pilferActivateY = pilferDownY
                    return true
                }
                pilferEngine.move(
                    event.getPointerId(index),
                    event.pointerCount,
                    x,
                    y,
                    config,
                ) is GestureAction.Activate
            }
            else -> {
                pilferEngine.cancel()
                pilferConfig = null
                false
            }
        }

    /**
     * 抢流诊断只在本条手势**第一次**抢准时输出一次。
     *
     * 抢流成功后 pilferEngine 仍停在 Armed，该判定每帧都会再次进入；
     * 每次进入都打日志会让单条手势产生数百行输出，并带来每帧的字符串开销，故仅记录首次。
     */
    private fun logFirstPilfer(movedPx: Float) {
        if (pilferLoggedThisGesture) return
        pilferLoggedThisGesture = true
        trace("SYSTEM_PILFER_AT_" + movedPx.toInt() + "PX")
    }

    private fun handlePointerEvent(event: MotionEvent) {
        // 会话间隙保护：抢流后如果流被系统截断（没有 UP/CANCEL），pilferSessionActive 会一直
        // 停在 true，之后每一次新的按下都被当成"重复 DOWN"走 rebase，菜单再也激活不了。
        //
        // 只在**新的按下**时判定：手指按住不动挑选图标时，两次 MOVE 之间超过这个间隔很正常，
        // 若在任意事件上判"间隔过长"，就会把还活着的手势当成死流复位，表现为「挑着挑着菜单失灵」。
        val now = android.os.SystemClock.uptimeMillis()
        if (event.actionMasked == MotionEvent.ACTION_DOWN &&
            pilferSessionActive && now - lastPointerEventAt > SESSION_GAP_MS
        ) {
            trace("SYSTEM_GESTURE_SESSION_RESET_STALE")
            pilferSessionActive = false
            gestureEngine.cancel()
        }
        lastPointerEventAt = now
        val settings = lastSettings
        // 「启用交互」关掉后彻底不响应底角手势：正在进行的这次也立刻收掉。
        if (!settings.radialInteractionEnabled) {
            if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                trace("SYSTEM_GESTURE_SKIPPED_RADIAL_OFF")
            }
            cancelActiveGesture()
            return
        }
        if (!pointerChannel.pointerRegistered || !environment.isGestureAllowed()) {
            if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                // 环境监视器可能启动时瞬时失败（内部已回滚、可重入）：随本次 DOWN 重试，
                // 不得一次失败后永久 ENV_UNAVAILABLE。
                if (environment.gestureBlockReason() == "ENV_UNAVAILABLE") retryEnvironmentStart()
                trace("SYSTEM_GESTURE_SKIPPED_ENV_" + environmentRejectionReason())
            }
            cancelActiveGesture()
            return
        }
        if (event.actionMasked == MotionEvent.ACTION_DOWN && pilferSessionActive) {
            // 抢流后系统重发的那次 DOWN：坐标是手指当前位置，不是原始落点。
            // 不能 rebase（把 origin 挪到当前位置）：抢流发生在 6~9px 时，引擎已积累的
            // 位移会被清零，激活阈值实际变成「从重发点起算 14dp」，短滑就划不出菜单。
            // 直接忽略这次重发 DOWN，保留原 origin——MOVE 是屏幕绝对坐标，
            // 相对原落点的位移才是手势的真实位移。也不 reset：会把引擎打回 Armed，
            // 接着 CANCEL 一来整条流就断了，菜单定格。
            // 抢流即激活：抢流判定已经确认这是角区斜推（方向闸门在抢流时已过），
            // 快速轻扫的 MOVE 流在抢流后数毫秒就被 UP/CANCEL 掐断，等 MOVE 攒到
            // 14dp 激活阈值来不及。这里直接消费抢流时
            // 记下的方向与原始落点，立即弹出菜单——激活与抢流合并成同一事件。
            val pendingSide = pilferActivateSide
            if (pendingSide != null && overlay == null) {
                pilferActivateSide = null
                pilferSessionActive = true
                trace(
                    "SYSTEM_GESTURE_ACTIVATE_INSTANT_" + pendingSide.name + "_" +
                        pilferActivateX.toInt() + "_" + pilferActivateY.toInt(),
                )
                overlayHost.showOverlay(side = pendingSide, x = pilferActivateX, y = pilferActivateY)
            } else {
                pilferActivateSide = null
            }
            return
        }
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            // 手势生命周期的第一行，无条件记；每根手指只有一行，热路径负担可以忽略。
            pilferLoggedThisGesture = false
            // 把「屏蔽键盘」的两个输入也打出来：设置值 + 当前 IME 可见性，
            // 排查「开关开了但菜单照出」时一眼能看出是哪一环没到。
            // isInputMethodVisible 走 WMS 反射链，先确认诊断模式开着再求值，
            // 否则每个 DOWN 都在为一条不会输出的日志付整条反射。
            if (io.github.hoerire.free.log.VerboseLog.enabled) {
                trace(
                    "SYSTEM_GESTURE_DOWN_" + event.x.toInt() + "_" + event.y.toInt() +
                        "_kb" + lastSettings.pauseInKeyboard +
                        "_ime" + gate.isInputMethodVisible(),
                )
            }
            activeEnvironmentApproved = gate.isGestureEnvironmentAllowed()
            if (!activeEnvironmentApproved) {
                trace("SYSTEM_GESTURE_REJECTED_" + environmentRejectionReason())
                activeGestureConfig = null
                return
            }
        } else if (!activeEnvironmentApproved) {
            return
        }
        if (overlay != null && !gate.isDynamicEnvironmentAllowed()) {
            activeEnvironmentApproved = false
            cancelActiveGesture()
            return
        }
        val metrics = context.resources.displayMetrics
        val config =
            if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                AdaptiveCornerGestureConfig.create(
                    displayWidth = metrics.widthPixels.toFloat(),
                    displayHeight = metrics.heightPixels.toFloat(),
                    touchSlop = touchSlop,
                    density = metrics.density,
                    triggerRangeDp = settings.cornerTriggerRangeDp,
                    leftEnabled = settings.leftCornerEnabled,
                    rightEnabled = settings.rightCornerEnabled,
                ).also { activeGestureConfig = it }
            } else {
                activeGestureConfig ?: return
            }
        val action =
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN ->
                    gestureEngine.down(event.getPointerId(0), event.x, event.y, config)
                MotionEvent.ACTION_MOVE -> {
                    val index = event.findPointerIndex(event.getPointerId(0)).coerceAtLeast(0)
                    gestureEngine.move(
                        event.getPointerId(index),
                        event.pointerCount,
                        event.getX(index),
                        event.getY(index),
                        config,
                    )
                }
                MotionEvent.ACTION_UP -> gestureEngine.up(event.getPointerId(event.actionIndex))
                // 抢流之后系统可能给旧流发一次 CANCEL。直接当成取消会立刻复位引擎，
                // 所以先挂一个观察窗：观察窗内没有任何 MOVE 才认定为流已断、按取消收场；
                // 有 MOVE 说明流还活着，观察窗随即作废（见 cancelWatchOnActivity）。
                MotionEvent.ACTION_CANCEL ->
                    if (pilferSessionActive) {
                        scheduleCancelWatch()
                        GestureAction.Ignore
                    } else {
                        gestureEngine.cancel()
                    }
                // 多指按下不再取消主手势，只忽略新增的那根手指。
                MotionEvent.ACTION_POINTER_DOWN -> GestureAction.Ignore
                // 抬起的那根如果是主手指就正常提交；是误触的另一根则完全忽略，
                // 不能落到下面的 else 分支去 cancel——那会让菜单在挑选时失去跟踪。
                MotionEvent.ACTION_POINTER_UP -> {
                    val lifted = event.getPointerId(event.actionIndex)
                    if (gestureEngine.isTracking(lifted)) gestureEngine.up(lifted)
                    else GestureAction.Ignore
                }
                else -> if (gestureEngine.isClaimed) gestureEngine.cancel() else GestureAction.Ignore
            }
        if (event.actionMasked == MotionEvent.ACTION_MOVE ||
            event.actionMasked == MotionEvent.ACTION_UP ||
            event.actionMasked == MotionEvent.ACTION_POINTER_UP
        ) {
            cancelWatchOnActivity()
        }
        if (action is GestureAction.Ignore) {
            debug("SYSTEM_GESTURE_IGNORE")
        }
        when (action) {
            is GestureAction.Activate -> {
                pilferSessionActive = true
                trace(
                    "SYSTEM_GESTURE_ACTIVATE_" + action.side.name + "_" +
                        action.x.toInt() + "_" + action.y.toInt(),
                )
                // 保持挂起时屏幕上已经有一份菜单：此时从角区起手的上滑（返回桌面、
                // 进多任务）也会被判成 Activate，若照常重建，就会看到"菜单收起来又冒出来"。
                // 已有浮层时不再重建，把这个手势交回系统。
                if (overlay != null && lastSettings.radialKeepOpen) {
                    trace("SYSTEM_GESTURE_ACTIVATE_IGNORED_PINNED")
                    gestureEngine.cancel()
                } else {
                    overlayHost.showOverlay(
                        side = action.side,
                        x = action.x,
                        y = action.y,
                    )
                }
            }
            is GestureAction.Update -> {
                val selected = overlay?.updateGesture(action.x, action.y)
                gestureEngine.setSelection(selected)
            }
            is GestureAction.Commit -> {
                val view = overlay
                // 开了「保持挂起」时不判误触：该模式下用户期望滑动后菜单保持显示，
                // 再按「展开动画是否跑完」去拦，会变成"要等一会儿才挂得住"。
                if (view != null && !view.isSettled() && !lastSettings.radialKeepOpen) {
                    // 菜单还在展开中就抬手：快速上滑容易命中第一格而"秒启动"，判为误触。
                    debug("SYSTEM_GESTURE_COMMIT_TOO_EARLY")
                    view.cancelGesture()
                } else {
                    trace("SYSTEM_GESTURE_COMMIT")
                    view?.finishGesture()
                }

            }
            // 手势被判取消时不要立刻收起：交给抬手（Commit）或系统 ACTION_CANCEL 决定，
            // 否则滑动过程中一旦被判取消，菜单就会自己消失。
            GestureAction.Cancel -> Unit
            GestureAction.Ignore, GestureAction.PassThrough -> Unit
        }
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
            activeEnvironmentApproved = false
            activeGestureConfig = null
            pilferSessionActive = false
        }
    }

    /** 任一组里是否有需要向侧边栏进程解析的条目（工具 / 快捷方式 / 分身）。 */
    private fun hasSidebarPins(settings: ModuleSettingsSnapshot): Boolean =
        settings.pinnedTargets.any { it is PinnedTarget.Sidebar } ||
            settings.alternatePinnedTargets.any { it is PinnedTarget.Sidebar }

    /** 诊断模式里标注菜单为什么被拦下：暂停规则 / 关键系统界面在前台。 */
    private fun environmentRejectionReason(): String =
        gate.blockReason() ?: "UNKNOWN"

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
        activeEnvironmentApproved = false
        gestureEngine.cancel()
        // 取屏类工具要求浮层彻底消失后再执行；应用/快捷方式让浮层自己播一段
        // "缩回底角"的动画，启动不等它（下面的 handler.post 立即执行），
        // 动画播完由 onDismissRequested 回调移除窗口。
        val requiresHiddenOverlay =
            (entry.target as? PinnedTarget.Sidebar)?.kind == PinnedTarget.Kind.Tool
        if (requiresHiddenOverlay) {
            overlayHost.removeOverlay()
        } else {
            // 选中应用/快捷方式：模糊在 200ms 内淡出，不跟满缩回动画。
            // 启动是并行发起的，小窗一出现就该是清晰的；但也不要"啪"一下跳过去。
            overlayHost.fadeBlurAfterCommit()
            overlay?.retractAnimated() ?: overlayHost.removeOverlay()
        }
        handler.post {
            if (generation == pointerChannel.pointerGeneration) entryLauncher.launchCommittedEntry(entry)
        }
    }

    override fun onDismissRequested() {
        activeEnvironmentApproved = false
        gestureEngine.cancel()
        // 浮层关闭即本次手势收场：把抢流会话一起清掉。
        // 不清空时，下一次按下会被当作「抢流后系统重发的 DOWN」，用上一次手势残留的
        // 抢流信息立即激活一份浮层；而新流可能同样没有 UP（在底角被系统截断），
        // 该浮层只能等 5 秒超时，表现为「呼出后卡住 5 秒」。
        pilferSessionActive = false
        pilferActivateSide = null
        lastPointerEventAt = 0
        // 退场动画结束后立即移除窗口。
        overlayHost.removeOverlay()
    }

    override fun onCleanupFailed(throwable: Throwable) {
        overlayHost.logOverlayFailure("SYSTEM_OVERLAY_DISPOSE_FAILED", throwable)
    }

    /**
     * 菜单之外的一次按下：关闭菜单。
     *
     * 现在整屏都由 [CornerTouchRegionView] 接住（底部手势条除外），这条路径只兜底
     * 手势条那一条边：monitor 看到按下就先把挂起的菜单收起来。
     * 从底部上滑是"离开当前界面"，挂起的菜单必须一起收起，否则它会留在窗口栈里、
     * 回到桌面后重新显示出来。
     */
    private fun handleOutsideTouch(y: Float) {
        if (overlay == null) return
        val metrics = context.resources.displayMetrics
        val height = metrics.heightPixels.toFloat()
        val inset = touchRegion.gestureInsetPx().toFloat()
        // 菜单区域：由触摸窗口处理点选与空白关闭，这里不重复。
        val inMenuRegion =
            FreeformOverlayGeometry.inMenuRegion(y, height, inset, CornerTouchRegionView.HEIGHT_FRACTION)
        if (inMenuRegion) return
        // 其余一律关闭，**包括底部手势区**：
        // 从底部上滑是"离开当前界面"（回桌面 / 进多任务），菜单必须一起收起来。
        // 手势区不设例外：一旦保留挂起的菜单，它会留在窗口栈中，
        // 回到桌面后重新显示，表现为菜单自行弹出。
        trace("SYSTEM_OVERLAY_OUTSIDE_CLOSE")
        // 只启动缩回动画：cancelActiveGesture 内部会调 overlay.cancelGesture()，
        // 动画播完由 completeRadialExit → onDismissRequested 收场。
        // 紧跟着 removeOverlay 会把窗口立刻拆掉，动画一帧都看不到。
        cancelActiveGesture()
    }

    /**
     * 触摸窗口收到的事件转成屏幕坐标，喂给菜单做命中判定。
     *
     * 这条路径只在「菜单已经挂出来」时使用：手势进行中的选格走 gesture monitor，
     * 这里是窗口点选（含保持挂起后的单击）。
     */
    private fun handleTouchRegionEvent(event: MotionEvent, offsetY: Int) {
        val view = overlay ?: return
        // 内建面板本身即为可触摸窗口，触摸层这时候不该再判空白/选格。
        if (view.isPanelMode()) return
        val x = event.x
        val y = event.y + offsetY
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                val selected = view.updateGesture(x, y)
                gestureEngine.setSelection(selected)
            }
            MotionEvent.ACTION_UP -> {
                val selected = view.updateGesture(x, y)
                if (selected == null) {
                    // 点在菜单之外：即点空白关闭。缺少这一分支时，
                    // 主窗口又不可触摸，菜单会一直挂在屏幕上无法关闭。
                    trace("SYSTEM_OVERLAY_TOUCH_BLANK_CLOSE")
                    cancelActiveGesture()
                } else {
                    trace("SYSTEM_HIT_RELEASE_TOUCH_REGION")
                    view.finishGesture()
                }
            }
            MotionEvent.ACTION_CANCEL -> view.cancelGesture()
        }
    }

    /**
     * 抢流后流被系统 CANCEL 时启动观察窗。
     *
     * 背景：pilfer 是在 MOVE 帧调用，此时 pointer 已分发，系统夺流时会重发 DOWN 并
     * CANCEL 旧流；重启后的通道**可能不再投递任何事件**（CANCEL 之后连续 3.2 秒零 MOVE、
     * 菜单定格）。这时没有任何"是否还在交互"的外部依据，
     * 唯一可靠的判据是「观察窗内有没有 MOVE 给这条流续命」。
     */
    private fun scheduleCancelWatch() {
        if (cancelWatchScheduled) return
        cancelWatchScheduled = true
        val token = ++cancelWatchToken
        handler.postDelayed(
            {
                cancelWatchScheduled = false
                if (token != cancelWatchToken) return@postDelayed
                if (!pilferSessionActive) return@postDelayed
                trace("SYSTEM_GESTURE_CANCELLED_CLOSE")
                pilferSessionActive = false
                cancelActiveGesture()
            },
            CANCEL_WATCH_MS,
        )
    }

    /** 有 MOVE/UP 到来说明这条流还活着，观察窗作废（重复 DOWN 不算，重启后它可能照样是死流）。 */
    private fun cancelWatchOnActivity() {
        cancelWatchToken++
        cancelWatchScheduled = false
    }

    private fun cancelActiveGesture() {
        activeGestureConfig = null
        gestureEngine.cancel()
        overlay?.cancelGesture()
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
            desktopBackStream = false
            desktopSwipeTracker.reset()
        }
    }

    /** 触摸窗口上的返回键：有菜单时按点空白关闭收场，没有菜单时交还给系统。 */
    private fun onTouchRegionBackPressed(): Boolean {
        if (overlay == null) return false
        trace("SYSTEM_OVERLAY_BACK_KEY")
        // 与点空白关闭走同一条收场路径：取消手势、清抢流会话、移除窗口。
        cancelActiveGesture()
        return true
    }

    /** 应用增删改：目录与侧边栏条目可能过期，模块启用时刷新。 */
    private fun onPackageChanged() {
        sidebarEntries.invalidate()
        if (!lastSettings.enabled) return
        appCatalog.refresh(lastSettings)
        if (hasSidebarPins(lastSettings)) sidebarEntries.refresh()
    }

    /**
     * 输入监视器收到的一帧指针事件；只在监视器线程调用，返回这一帧是否抢流。
     *
     * 桌面返回手势优先：桌面没有返回目标，系统不会开始返回手势，需要本进程补认。
     * 桌面路径全程不抢流、不注入取消：SystemUI 的原生侧滑预览继续收事件、由系统
     * 照常维持与收起。越过阈值的那一帧就做前置校验并立即执行动作（与手势内一致），
     * 之后只清理、不重复触发。从桌面路径接手的整条指针流都归它（[desktopBackStream]），
     * 即使中途因前置条件失效退出跟踪，也绝不再落到底角逻辑或抢流——
     * 抢流会立即取消系统原生预览。
     */
    private fun onMonitorEvent(event: MotionEvent, generation: Long): Boolean {
        val action = event.actionMasked
        if (action == MotionEvent.ACTION_DOWN) {
            desktopBackStream = false
            // 每次新的按下都从干净状态开始：桌面返回手势接手的流不能残留桌面上下滑状态。
            desktopSwipeTracker.reset()
        }
        val desktopBackWasActive = desktopBackTracker.isActive
        handleDesktopBackSwipe(event)
        val ownsDesktopStream =
            desktopBackStream || desktopBackWasActive || desktopBackTracker.isActive
        if (ownsDesktopStream) {
            if (!desktopBackStream) {
                debug("DESKTOP_BACK_SWIPE_STREAM_OWNED")
                // 丢弃上一次可能残留的角区抢流状态，避免任何后续帧误触发抢流。
                pilferEngine.cancel()
                pilferConfig = null
                pilferLoggedThisGesture = false
                pilferActivateSide = null
            }
            desktopBackStream =
                action != MotionEvent.ACTION_UP && action != MotionEvent.ACTION_CANCEL
            return false
        }
        if (handleDesktopVSwipe(event)) {
            // 桌面「上下滑动」命中：由监视器抢流，桌面收到 CANCEL、不会停在半开抽屉。
            return true
        }
        // 先喂原始流（窗口手势 / 菜单外点击 / 角区归属），再回答"这一帧抢不抢"。
        handleRawPointer(event, generation)
        return shouldStartPilfer(event)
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
        /** 桌面手势 / 桌面返回手势的角区禁区倍数：底角热区半径 × 这个值。 */
        const val CORNER_BLOCK_MARGIN = 1.6f
        /**
         * 抢流被 CANCEL 后，等这么久没有 MOVE 就按取消收场。
         *
         * 观察窗必须覆盖「按住不动挑图标」的停顿：取 150ms 时，手指停顿半秒就会被判成
         * 死流，菜单在挑选过程中自己收起。400ms 仍能及时回收真正断掉的流。
         */
        const val CANCEL_WATCH_MS = 400L
        /**
         * 两次按下之间超过该间隔，即认为上一轮会话已经结束。
         *
         * 只在 ACTION_DOWN 时判定：手指按住期间不产生新 DOWN，停顿不代表流已断。
         */
        const val SESSION_GAP_MS = 800L
        /** 环境监视器启动失败后的重试间隔：随 DOWN 触发，限频避免持续失败时每次按下都投递。 */
        const val ENV_RETRY_INTERVAL_MS = 5_000L
    }
}
