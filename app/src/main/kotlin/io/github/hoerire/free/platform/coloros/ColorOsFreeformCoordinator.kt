package io.github.hoerire.free.platform.coloros

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.animation.AccelerateDecelerateInterpolator
import io.github.hoerire.free.apps.SelectableEntry
import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.config.SettingsBridge
import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.config.PinnedTarget
import io.github.hoerire.free.config.PinnedTargetCodec
import io.github.hoerire.free.config.RadialGroup
import io.github.hoerire.free.gesture.AdaptiveCornerGestureConfig
import io.github.hoerire.free.gesture.CornerGestureConfig
import io.github.hoerire.free.gesture.CornerGestureEngine
import io.github.hoerire.free.gesture.CornerSide
import io.github.hoerire.free.gesture.CornerTriggerRegion
import io.github.hoerire.free.gesture.GestureAction
import io.github.hoerire.free.gesture.GesturePhase
import io.github.hoerire.free.gesture.PointerStreamGate
import io.github.hoerire.free.hook.ModuleEnvironmentState
import io.github.hoerire.free.logic.DesktopSwipePanelPolicy
import io.github.hoerire.free.logic.DesktopSwipePanelTracker
import io.github.hoerire.free.logic.MorePanelFallbackPolicy
import io.github.hoerire.free.logic.PredictiveBackDesktopTracker
import io.github.hoerire.free.logic.PredictiveBackDesktopTrigger
import io.github.hoerire.free.logic.WindowForm
import io.github.hoerire.free.hook.ProcessConfiguration
import io.github.hoerire.free.window.CornerRadialOverlayView
import io.github.hoerire.free.window.CornerTouchRegionView
import io.github.hoerire.free.window.SystemMotion
import java.lang.reflect.Proxy
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import io.github.hoerire.free.hook.OemReflection
import io.github.hoerire.free.hook.OemClasses
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.config.KnownPackages

/**
 * system_server 侧的手势与浮层协调器，本进程内唯一长期所有者：
 * gesture monitor、Overlay、目录缓存与启动适配都归它。
 *
 * 链路：[SystemServerGestureMonitor] 把整条指针流喂进 [gestureEngine]；引擎判定激活后
 * 在这里创建 Compose 浮层窗口。为什么 monitor 必须在本进程：pilferPointers() 抢下的
 * 只是「这一个 monitor 通道」，事件继续投递给本进程；monitor 若建在 SystemUI，
 * 抢完的 MOVE 全落到另一个进程，这里的引擎只收到 DOWN，菜单永远不激活。
 *
 * 松手时按选中目标分两条启动路径：
 * - 普通应用：本进程持 ActivityOptions 直接 startActivity（见 [launchCommittedEntry]）；
 * - 侧边栏条目（工具/快捷方式/侧边栏应用）：转交侧边栏进程执行原生路由
 *   （见 [io.github.hoerire.free.platform.coloros.ColorOsEntryCatalog]）。
 *
 * 环境门禁：横屏/游戏模式暂停、关键系统界面在前台、目标在前台黑名单内时一律不接管手势。
 * 浮层窗口类型见 [createOverlayParams]，需压在输入法之上，否则键盘弹出会遮挡菜单。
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
        existingForm = { packageName -> windowFormOf(packageName) },
        frontExisting = { packageName -> bringWindowToFront(packageName) },
        toggleFlexible = { packageName -> toggleFlexibleWindow(packageName) },
        // 总闸关掉时保持系统原判：不接管居中摆放，也不参与数量裁决。
        centerPlacement = {
            lastSettings.zoomInteractionActive && lastSettings.zoomMaxWindowCountEffective == 1
        },
    )
    private val windowGestures =
        ColorOsWindowGestures(context, windowController, configuration, handler)
    private val sidebar = ColorOsSidebarClient(context, handler, logger)
    private val appCatalog =
        ColorOsAppCatalog(context, catalogExecutor, logger) { snapshot ->
            handler.post {
                // 后台任务结束时配置可能已变化，旧结果不得覆盖新外观。
                if (!snapshot.matches(lastSettings)) return@post
                catalogSnapshot = snapshot
                // 浮层只认识「一组」条目：按它当前所在的那一侧取对应分组再刷新图标。
                overlay?.updateRadialAppearance(radialCatalogFor(overlaySide(), snapshot))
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
    private val packageReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                sidebarEntries.invalidate()
                if (!lastSettings.enabled) return
                appCatalog.refresh(lastSettings)
                if (hasSidebarPins(lastSettings)) sidebarEntries.refresh()
            }
        }
    private val pinnedTargetsReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action != ModulePreferences.ACTION_PINNED_TARGETS_CHANGED) return
                if (sentFromUid != moduleUid()) return
                // 载荷里带的就是整份设置快照：直接用它覆盖内存快照，改动即时生效。
                // 只 forceReload 远程偏好不够——那是模块应用刚写进去的值，system_server 的
                // SharedPreferences 句柄 reload() 未必看得到，表现就是「设置改了要重启才生效」
                // （「屏蔽键盘」这类新开关在重启前完全不生效就是这个原因）。
                val pushed =
                    runCatching { SettingsBridge.readMap(intent.extras) }.getOrNull()
                        ?.let { map -> runCatching { SettingsBridge.decode(map) }.getOrNull() }
                if (pushed != null) {
                    configuration.override(pushed)
                    return
                }
                // 旧格式兜底：载荷里没有整份快照时，重读偏好再叠上本次推送的固定项。
                val encoded = intent.getStringExtra(ModulePreferences.EXTRA_PINNED_TARGETS) ?: return
                val targets = PinnedTargetCodec.decodeList(encoded)
                configuration.forceReload()
                val current = configuration.snapshot
                val enabled = intent.getBooleanExtra(ModulePreferences.EXTRA_MODULE_ENABLED, current.enabled)
                val pinsSaved = intent.getBooleanExtra(ModulePreferences.EXTRA_PINS_SAVED, current.pinsSaved)
                configuration.override(
                    current.copy(
                        enabled = enabled,
                        pinsSaved = pinsSaved,
                        pinnedTargets = targets,
                    ),
                )
            }
        }

    /**
     * 返回手势·侧滑：SystemUI 在边缘内滑后按滑动方向触发对应动作。
     *
     * - 上滑 → [ModulePreferences.ACTION_PREDICTIVE_BACK_ZOOM]：焦点应用在「全屏 ↔ 小窗」之间切换；
     * - 下拉 → [ModulePreferences.ACTION_PREDICTIVE_BACK_MORE_PANEL]：打开「更多」面板。
     *
     * 应用内的判定与广播都在 SystemUI 侧；桌面（启动器前台）没有返回目标，改由本进程的
     * 输入监视器识别（见 [handleDesktopBackSwipe]），命中后调用同一个动作入口。
     * 本进程只认可信发起方（SystemUI / 系统 / 模块自身）。
     */
    private val predictiveBackReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(receiverContext: Context?, intent: Intent?) {
                val action = intent?.action ?: return
                if (action != ModulePreferences.ACTION_PREDICTIVE_BACK_ZOOM &&
                    action != ModulePreferences.ACTION_PREDICTIVE_BACK_MORE_PANEL
                ) {
                    return
                }
                if (!isPredictiveBackSender(sentFromUid)) {
                    logger(Log.WARN, "SYSTEM_PREDICTIVE_BACK_FOREIGN_SENDER_" + sentFromUid, null)
                    return
                }
                if (!ColorOsPlatform.isColorOs17OrNewer) return
                if (action == ModulePreferences.ACTION_PREDICTIVE_BACK_MORE_PANEL) {
                    val sideLeft =
                        intent.getBooleanExtra(ModulePreferences.EXTRA_GESTURE_SIDE, true)
                    val x = intent.getFloatExtra(ModulePreferences.EXTRA_GESTURE_X, 0f)
                    val y = intent.getFloatExtra(ModulePreferences.EXTRA_GESTURE_Y, 0f)
                    // 每次触发都要能在详细日志里看到（ModuleLog.info 按 code 去重，只留首次）。
                    debug("SYSTEM_PREDICTIVE_BACK_PANEL_RECV")
                    performPredictiveBackAction(action, sideLeft, x, y)
                } else {
                    debug("SYSTEM_PREDICTIVE_BACK_RECV")
                    performPredictiveBackAction(action, true, 0f, 0f)
                }
            }
        }

    /**
     * 侧边栏进程里工具发来的统一启动请求（原生面板 / 模块自绘内容 / 独立侧边栏）。
     *
     * 载荷是原始 Intent + 启动类型（Activity / 前台服务 / 普通服务）；这里交给
     * [ToolLaunchDispatcher] 统一补丁、盖 token 并从 system_server 代发。
     */
    private val toolLaunchReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(receiverContext: Context?, intent: Intent?) {
                if (intent?.action != ToolLaunchPolicy.COLD_START_ACTION) return
                if (intent.getStringExtra(ToolLaunchPolicy.EXTRA_ROUTE) != ToolLaunchPolicy.ROUTE_SERVER) {
                    return
                }
                if (!isSidebarSender(sentFromUid)) {
                    logger(Log.WARN, "SYSTEM_TOOL_LAUNCH_FOREIGN_SENDER_" + sentFromUid, null)
                    return
                }
                val kind =
                    ToolLaunchPolicy.Kind.parse(
                        intent.getStringExtra(ToolLaunchPolicy.EXTRA_KIND),
                    ) ?: return
                val nested =
                    intent.getParcelableExtra(ToolLaunchPolicy.EXTRA_INTENT, Intent::class.java)
                        ?: return
                handler.post {
                    if (!configuration.snapshot.morePanelBridgeActive) return@post
                    val handled = ToolLaunchDispatcher.dispatch(kind, nested)
                    if (handled) {
                        debug("SYSTEM_TOOL_LAUNCH_OK_" + kind.wire)
                    } else {
                        logger(Log.WARN, "SYSTEM_TOOL_LAUNCH_FAILED_" + kind.wire, null)
                    }
                }
            }
        }

    /** 「更多」面板点中当前前台应用：侧边栏进程拦下原生启动，改由这里原地切小窗。 */
    private val panelSwitchZoomReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(receiverContext: Context?, intent: Intent?) {
                if (intent?.action == ModulePreferences.ACTION_PANEL_OPEN_NATIVE) {
                    if (!isSidebarSender(sentFromUid)) {
                        logger(Log.WARN, "SYSTEM_PANEL_NATIVE_FOREIGN_SENDER_" + sentFromUid, null)
                        return
                    }
                    handler.post {
                        if (!sidebar.openNativePanel()) {
                            debug("SYSTEM_PANEL_OPEN_NATIVE_FAILED")
                        }
                    }
                    return
                }
                if (intent?.action != ModulePreferences.ACTION_PANEL_SWITCH_ZOOM) return
                if (!isSidebarSender(sentFromUid)) {
                    logger(Log.WARN, "SYSTEM_PANEL_ZOOM_FOREIGN_SENDER_" + sentFromUid, null)
                    return
                }
                val packageName =
                    intent.getStringExtra(ModulePreferences.EXTRA_PANEL_SWITCH_ZOOM_PACKAGE)
                        ?: return
                // 分身与主应用包名相同：必须连用户一起校验，不得将另一个实例切成小窗。
                val userId =
                    intent.getIntExtra(ModulePreferences.EXTRA_PANEL_SWITCH_ZOOM_USER, 0)
                handler.post {
                    val tasks = taskSnapshot()
                    if (switchFocusedFullscreenToZoom(tasks, packageName, userId)) {
                        logger(Log.INFO, "SYSTEM_PANEL_SWITCH_TO_ZOOM_" + packageName + "#" + userId, null)
                    } else {
                        // 已经不在全屏（或正在切）时不插队：这一次点击就当无事发生。
                        logger(Log.WARN, "SYSTEM_PANEL_SWITCH_TO_ZOOM_SKIPPED_" + packageName + "#" + userId, null)
                    }
                }
            }
        }

    /**
     * 设置页拖动「命中范围」时的实时预览通道。
     *
     * 预览只做视觉：窗口仍是 [createOverlayParams] 的 FLAG_NOT_TOUCHABLE 绘制窗，
     * 不挂 [CornerTouchRegionView]，所以设置页的滑条拖动照常落在页面上。
     * 每收到一个新值只更新半径；END 或超时才把浮层收起。
     */
    private val radialPreviewReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(receiverContext: Context?, intent: Intent?) {
                val action = intent?.action ?: return
                if (action != ModulePreferences.ACTION_RADIAL_PREVIEW &&
                    action != ModulePreferences.ACTION_RADIAL_PREVIEW_END
                ) {
                    return
                }
                // 与其它 ACTION_* 接收器同一套来源校验：只认模块应用自己发的广播。
                if (sentFromUid != moduleUid()) return
                if (action == ModulePreferences.ACTION_RADIAL_PREVIEW_END) {
                    handler.post { endRadialPreview() }
                    return
                }
                val hitRangeDp =
                    intent.getIntExtra(
                        ModulePreferences.EXTRA_RADIAL_HIT_RANGE_DP,
                        lastSettings.radialHitRangeDp,
                    )
                handler.post { showRadialPreview(hitRangeDp) }
            }
        }

    /** 预览超时：设置页崩溃或被切走时兜底收起，避免浮层长期挂在屏幕上。 */
    private val radialPreviewTimeout = Runnable { endRadialPreview() }

    @Volatile
    private var sidebarUid = -2

    private fun isSidebarSender(uid: Int): Boolean {
        if (uid < 0) return false
        if (uid == android.os.Process.SYSTEM_UID || uid == moduleUid()) return true
        val cached = sidebarUid
        if (cached != -2) return uid == cached
        val resolved =
            try {
                context.packageManager
                    .getApplicationInfo(
                        KnownPackages.SIDEBAR,
                        android.content.pm.PackageManager.ApplicationInfoFlags.of(0),
                    )
                    .uid
            } catch (_: RuntimeException) {
                -1
            }
        sidebarUid = resolved
        return uid == resolved
    }

    @Volatile
    private var systemUiUid = -2


    @Volatile
    private var catalogSnapshot = AppCatalogSnapshot()
    private var pointerListener: Any? = null
    private var gestureMonitor: SystemServerGestureMonitor? = null
    @Volatile
    private var pointerRegistered = false
    @Volatile
    private var pointerGeneration = 0L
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
    /** 只负责接触摸的小窗口；主窗口 FLAG_NOT_TOUCHABLE，点选靠它。 */
    private var touchRegion: CornerTouchRegionView? = null
    private var overlay: CornerRadialOverlayView? = null
    /** 主线程写、手势线程（Free-corner-system）读，必须 volatile，否则改完开关读到的还是旧快照。 */
    @Volatile
    private var lastSettings = ModuleSettingsSnapshot(enabled = false)
    private var activeEnvironmentApproved = false
    private var activeGestureConfig: CornerGestureConfig? = null
    /** 当前这次菜单是从哪个下角拉起的：决定小窗从哪一侧出现。 */
    private var overlayAtLeft = true
    /** 浮层显示时刻与待执行的延迟移除标记：低于最小可见时长时不得拆除。 */



    /** 「更多」面板最近任务重排的节流时间戳。 */
    private var lastRecentsCheckAt = 0L
    /** 主通道失败后的短冷却：避免连续触发时在原生面板与内建自绘面板之间来回切换。 */
    private val morePanelFallback = MorePanelFallbackPolicy()

    /** 本次 overlay 实际用的窗口类型；决定它压不压在输入法上面。 */
    private var overlayWindowType = OVERLAY_WINDOW_TYPE
    private val pointerQueueLock = Any()
    private val pointerStreamGate = PointerStreamGate()
    private var pendingMove: QueuedPointerEvent? = null
    private var movePosted = false
    private var lastOverlayFailureLogAt = -OVERLAY_FAILURE_LOG_INTERVAL_MS
    /** 模糊接口取不到只记一次：每次呼出都记会把日志刷满。 */
    private var blurUnavailableLogged = false
    /** 当前正在生效的模糊半径：淡入淡出都从它接着走，中途反向也不会跳。 */
    private var overlayBlurRadiusPx = 0
    /**
     * 本次呼出要拉到的模糊半径。
     *
     * 不在这里立刻起步：模糊渐变要等浮层窗口真的画出第一帧（[onEntryAnimationStarted]）
     * 才开始，否则转场期间窗口还不可见，模糊先淡完了。
     */
    private var pendingOverlayBlurPx = 0
    /** 模糊渐变：每帧改一次窗口半径。 */
    private var overlayBlurAnimator: ValueAnimator? = null
    /** 浮层窗口当前的 LayoutParams；模糊渐变直接改它再交给 WindowManager。 */
    private var overlayParams: WindowManager.LayoutParams? = null
    /** 输入法服务实例与解析状态：「屏蔽键盘」判定要用它的窗口可见标志。 */
    private var inputMethodServiceCache: Any? = null
    private var imeAccessCache: ColorOsDisplayContentImeAccess? = null
    private var inputMethodResolved = false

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
            registerPackageObserver()
            registerPinnedTargetsObserver()
            registerToolLaunchObserver()
            registerPredictiveBackObserver()
            registerRadialPreviewObserver()
            configuration.observe {
                handler.post { applySettings(configuration.snapshot) }
            }
            prewarmOverlay()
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

    /**
     * 预热浮层：把 Compose 的一次性成本（类加载、Skia、字体、首次组合与布局）挪到开机后的空闲时段。
     *
     * 首次呼出时现场创建，首帧需数百毫秒才出现，表现为一张冻结的画面：无法选择、无法滑动，
     * 只能等抬手后点空白关闭。
     * 这里用一个 1×1、几乎全透明、不可触摸的窗口走完整条链路，400ms 后移除。
     * 仅属优化：任何一步失败均丢弃，不影响真实手势。
     */
    private fun prewarmOverlay() {
        var view: CornerRadialOverlayView? = null
        try {
            view = CornerRadialOverlayView(context, this, ::debug)
            val params = createOverlayParams()
            params.width = 1
            params.height = 1
            params.alpha = 0.01f
            windowManager.addView(view, params)
            view.begin(
                side = io.github.hoerire.free.gesture.CornerSide.Right,
                catalog = catalogSnapshot,
                x = 0f,
                y = 0f,
                hitRangeDp = lastSettings.radialHitRangeDp,
                iconSizeDp = lastSettings.radialIconSizeDp,
                radiusPercent = lastSettings.radialRadiusPercent,
                expandDurationMs = lastSettings.radialExpandDurationMs,
                retractDurationMs = lastSettings.radialRetractDurationMs,
                keepOpen = false,
                hideMore = lastSettings.radialHideMore,
                shimmerEnabled = lastSettings.radialShimmerEnabled,
                shimmer = lastSettings.radialShimmer,
            )
            trace("SYSTEM_OVERLAY_PREWARM_STARTED")
        } catch (_: Throwable) {
            // 预热失败不影响真手势。
        }
        val warm = view ?: return
        handler.postDelayed(
            {
                try {
                    warm.disposeOverlay()
                    windowManager.removeViewImmediate(warm)
                } catch (_: Throwable) {
                }
                trace("SYSTEM_OVERLAY_PREWARM_DONE")
            },
            OVERLAY_PREWARM_LIFETIME_MS,
        )
    }

    private fun registerPackageObserver() {
        try {
            val filter = IntentFilter()
            for (action in PACKAGE_ACTIONS) filter.addAction(action)
            filter.addDataScheme("package")
            // Coordinator 与 system_server 同生共死，热重载会被拒，所以注册只做一遍。
            context.registerReceiver(packageReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } catch (caught: RuntimeException) {
            logger(Log.WARN, "PACKAGE_OBSERVER_UNAVAILABLE", caught)
        }
    }

    private fun registerPinnedTargetsObserver() {
        val filter = IntentFilter(ModulePreferences.ACTION_PINNED_TARGETS_CHANGED)
        try {
            context.registerReceiver(pinnedTargetsReceiver, filter, Context.RECEIVER_EXPORTED)
        } catch (caught: RuntimeException) {
            logger(Log.WARN, "PINNED_TARGETS_OBSERVER_UNAVAILABLE", caught)
        }
    }

    private fun moduleUid(): Int {
        val manager = context.packageManager
        val flags = android.content.pm.PackageManager.ApplicationInfoFlags.of(0)
        return try {
            manager.getApplicationInfo(SidebarEntryProtocol.MODULE_PACKAGE, flags).uid
        } catch (_: RuntimeException) {
            -1
        }
    }

    private fun applySettings(settings: ModuleSettingsSnapshot) {
        val previous = lastSettings
        val selectionChanged =
            settings.pinsSaved != previous.pinsSaved ||
                settings.pinnedTargets != previous.pinnedTargets ||
                settings.alternatePinnedTargets != previous.alternatePinnedTargets
        // 面板触发链从关到开也算「重新开始」：目录可能在这期间过期，按恢复处理刷新一次。
        val panelResumed =
            settings.morePanelTriggerActive && !previous.morePanelTriggerActive
        val panelSettingsChanged =
            settings.panelDataSource != previous.panelDataSource ||
                settings.panelHiddenPackages != previous.panelHiddenPackages
        // 数据来源/过滤变化时清掉回退冷却：切到系统原生后应立刻按新来源尝试，不残留旧回退。
        if (!settings.enabled || panelResumed || panelSettingsChanged) morePanelFallback.reset()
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
        val resuming = panelResumed || !pointerRegistered
        // 桌面返回手势只支持 ColorOS 17+：旧版 / 非 ColorOS 上即使配置里还留着「桌面支持」，
        // 也不能只因为它注册输入监视器。其余消费者（底角、桌面手势、长按静音）照常。
        val monitorActive =
            settings.systemInputMonitorActive &&
                (ColorOsPlatform.isColorOs17OrNewer ||
                    settings.cornerInteractionActive ||
                    settings.desktopSwipePanelEffective ||
                    settings.longPressMuteEffective)
        if (monitorActive) {
            registerPointerListener()
        } else {
            unregisterPointerListener()
        }
        // 目录同时供菜单与内建「更多」面板使用，跟着「面板是否可能被打开」走，
        // 不再只看底角：关掉底角后返回手势下拉仍要有内容可显示。
        if (settings.morePanelTriggerActive) {
            if ((resuming || selectionChanged) && hasSidebarPins(settings)) sidebarEntries.refresh()
            val catalogEmpty =
                catalogSnapshot.radialApps.isEmpty() && catalogSnapshot.alternateRadialApps.isEmpty()
            if (resuming || selectionChanged || !catalogSnapshot.matches(settings) || catalogEmpty) {
                appCatalog.refresh(settings, reloadApps = resuming || selectionChanged || catalogEmpty)
            }
        }
        // 底角关闭只该收掉「菜单」：正在承载「更多」面板的窗口属于另一条链路
        // （返回手势），面板自己的状态机还没结束，不能连带拆掉。
        val hostingPanel = overlay?.isPanelHost() == true
        when {
            !settings.enabled -> {
                sidebar.cancel()
                resetActiveGestureState()
                removeOverlay()
            }
            !settings.cornerInteractionActive && !hostingPanel -> {
                sidebar.cancel()
                resetActiveGestureState()
                removeOverlay()
            }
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

    private fun registerPointerListener() {
        if (pointerRegistered) return
        val generation = pointerGeneration
        // 抢流（system_server InputMonitor）**只在 ColorOS 17+ 启用**：
        // 该路径在 Android 16 / ColorOS 16（API 36）上会导致系统界面崩溃，
        // 而 16 的原厂输入分发不需要这层抢流补偿。旧代一律走 WMS 旁观者，
        // 与已发布版本行为一致（代价是旧代的左滑穿透问题依然存在：
        // 宁可保留该问题也不能让 16 用户的系统界面崩）。
        //
        // ColorOS 17 的 SystemUI 侧 monitor 通道收不到事件（CORNER_TRACK 恒为 0），
        // 抢流环节缺失会让触发范围内的左滑穿透到下层应用。
        // 改用 system_server 内建 monitor（收到全部事件副本、不消费）后，
        // 在首个有效 MOVE（6px 阈值）调 pilferPointers 抢流，穿透消失。
        if (RomFlavor.isColorOs17OrNewer && startSystemGestureMonitor(generation)) return
        // 退路：WMS 指针监听（只观察，不抢流）。菜单能用，但左滑会穿透到下层应用。
        registerWindowPointerListener(generation)
    }

    /** 建 system_server 侧 monitor；失败返回 false，调用方回退到 WMS 旁观者。 */
    private fun startSystemGestureMonitor(generation: Long): Boolean {
        val monitor = SystemServerGestureMonitor(
            context = context,
            onEvent = { event ->
                // 桌面返回手势优先：桌面没有返回目标，系统不会开始返回手势，需要本进程补认。
                // 桌面路径全程不抢流、不注入取消：SystemUI 的原生侧滑预览继续收事件、由系统
                // 照常维持与收起。越过阈值的那一帧就做前置校验并立即执行动作（与手势内一致），
                // 之后只清理、不重复触发。从桌面路径接手的整条指针流都归它（desktopBackStream），
                // 即使中途因前置条件失效退出跟踪，也绝不再落到底角逻辑或抢流——
                // 抢流会立即取消系统原生预览。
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
                    false
                } else if (handleDesktopVSwipe(event)) {
                    // 桌面「上下滑动」命中：由监视器抢流，桌面收到 CANCEL、不会停在半开抽屉。
                    true
                } else {
                    // 先喂原始流（窗口手势 / 菜单外点击 / 角区归属），再回答"这一帧抢不抢"。
                    handleRawPointer(event, generation)
                    shouldStartPilfer(event)
                }
            },
            logger = { priority, code, throwable -> logger(priority, code, throwable) },
        )
        if (!monitor.start(MONITOR_NAME)) return false
        gestureMonitor = monitor
        pointerRegistered = true
        debug("SYSTEM_GESTURE_MONITOR_ACTIVE")
        return true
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
                morePanelBlockReason(requireNoOverlay = true)
            ModulePreferences.ACTION_PREDICTIVE_BACK_ZOOM -> zoomToggleBlockReason()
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
        gestureEnvironmentBlockReason()?.let { return "ENV_" + it }
        if (environment.foregroundPackageName() !in LAUNCHER_PACKAGES) return "NOT_LAUNCHER"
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
                val blocked = morePanelBlockReason(requireNoOverlay = true)
                if (blocked != null) {
                    debug("DESKTOP_SWIPE_PANEL_REJECT_" + blocked)
                    desktopSwipeTracker.cancel()
                    return false
                }
                val width = context.resources.displayMetrics.widthPixels
                val leftSide = event.rawX < width / 2f
                logger(Log.INFO, "DESKTOP_SWIPE_PANEL_TRIGGER", null)
                handler.post {
                    openMorePanelFromGesture(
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
            environmentBlockReason = gestureEnvironmentBlockReason(),
            foregroundInLauncher = environment.foregroundPackageName() in LAUNCHER_PACKAGES,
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
        if (cornerStream) enqueuePointerEvent(event, generation)
        // 旁观者从不抢流；返回 false 让系统继续按原来的路由分发。
        return false
    }

    /** monitor 建不起来时的退路：WMS 指针监听（只观察，不抢流）。 */
    private fun registerWindowPointerListener(generation: Long) {
        try {
            // 系统指针监听仅有隐藏接口；注册失败由本方法回退，不影响系统输入。
            @SuppressLint("PrivateApi")
            val listenerInterface =
                Class.forName(
                    "android.view.WindowManagerPolicyConstants\$PointerEventListener",
                    false,
                    loader,
                )
            val listener =
                Proxy.newProxyInstance(loader, arrayOf(listenerInterface)) { proxy, method, args ->
                    when (method.name) {
                        "onPointerEvent" -> {
                            val event = args?.firstOrNull() as? MotionEvent
                            if (event != null) handleRawPointer(event, generation)
                            null
                        }
                        "hashCode" -> System.identityHashCode(proxy)
                        "equals" -> proxy === args?.firstOrNull()
                        "toString" -> "FreePointerListener"
                        else -> null
                    }
                }
            val windowManagerService = readWindowManagerService()
            val register = OemReflection.requireMethod(windowManagerService.javaClass, "registerPointerEventListener", 2)
            register.invoke(windowManagerService, listener, Display.DEFAULT_DISPLAY)
            pointerListener = listener
            pointerRegistered = true
            // 每次重新注册都会走到这里，事件级信息，交给诊断模式。
            debug("SYSTEM_POINTER_LISTENER_REGISTERED")
        } catch (caught: RuntimeException) {
            logger(Log.WARN, "SYSTEM_POINTER_LISTENER_FAILED", caught)
        } catch (caught: ReflectiveOperationException) {
            logger(Log.WARN, "SYSTEM_POINTER_LISTENER_UNAVAILABLE", caught)
        }
    }

    private fun enqueuePointerEvent(event: MotionEvent, generation: Long) {
        if (!pointerRegistered || generation != pointerGeneration) return
        val stream = if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            pointerStreamGate.begin()
        } else {
            pointerStreamGate.current()
        }
        // DOWN 仍用于取消待执行动作；主线程排除角落手势后才停止复制该流的后续事件。
        if (event.actionMasked != MotionEvent.ACTION_DOWN && !pointerStreamGate.shouldForward(stream)) return
        val copy = QueuedPointerEvent(MotionEvent.obtain(event), generation, stream)
        if (event.actionMasked != MotionEvent.ACTION_MOVE) {
            val precedingMove =
                synchronized(pointerQueueLock) {
                    pendingMove.also { pendingMove = null }
                }
            handler.post {
                precedingMove?.let(::processPointerEvent)
                processPointerEvent(copy)
            }
            return
        }
        var shouldPost = false
        synchronized(pointerQueueLock) {
            pendingMove?.event?.recycle()
            pendingMove = copy
            if (!movePosted) {
                movePosted = true
                shouldPost = true
            }
        }
        if (shouldPost) handler.post(::drainPendingMove)
    }

    private fun drainPendingMove() {
        val event =
            synchronized(pointerQueueLock) {
                movePosted = false
                pendingMove.also { pendingMove = null }
            } ?: return
        processPointerEvent(event)
    }

    private fun processPointerEvent(queued: QueuedPointerEvent) {
        val event = queued.event
        try {
            if (queued.generation != pointerGeneration || !pointerRegistered) return
            if (event.actionMasked != MotionEvent.ACTION_DOWN && !pointerStreamGate.shouldForward(queued.stream)) return
            if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                entryLaunchGeneration++
            }
            handlePointerEvent(event)
            if (!shouldKeepPointerStream()) {
                activeEnvironmentApproved = false
                activeGestureConfig = null
                pointerStreamGate.ignore(queued.stream)
            }
        } catch (caught: RuntimeException) {
            gestureEngine.cancel()
            removeOverlay()
            unregisterPointerListener()
            logger(Log.ERROR, "SYSTEM_POINTER_PROCESSING_FAILED", caught)
        } finally {
            event.recycle()
        }
    }

    private fun unregisterPointerListener() {
        pointerGeneration++
        desktopBackStream = false
        desktopSwipeTracker.reset()
        pointerStreamGate.reset()
        clearPendingMove()
        pointerRegistered = false
        gestureMonitor?.stop()
        gestureMonitor = null
        val listener = pointerListener ?: return
        try {
            val windowManagerService = readWindowManagerService()
            val unregister = OemReflection.requireMethod(windowManagerService.javaClass, "unregisterPointerEventListener", 2)
            unregister.invoke(windowManagerService, listener, Display.DEFAULT_DISPLAY)
        } catch (caught: ReflectiveOperationException) {
            logPointerRemovalFailure(caught)
        } catch (caught: RuntimeException) {
            logPointerRemovalFailure(caught)
        } finally {
            pointerListener = null
        }
    }

    private fun clearPendingMove() {
        synchronized(pointerQueueLock) {
            pendingMove?.event?.recycle()
            pendingMove = null
            movePosted = false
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
                    val downX = pilferDownX
                    val downY = pilferDownY
                    val isLeftSide = downX <= config.displayWidth / 2f
                    val inward = if (isLeftSide) x - downX else downX - x
                    val upward = downY - y
                    val moved = kotlin.math.sqrt(inward * inward + upward * upward)
                    if (moved < PILFER_MIN_MOVE_PX) return false
                    // 只让这一帧，不弃权整条手势。
                    // 从底部角落起手时手指天然先往上走，首帧的 upward 必然偏大；
                    // 此处不得 cancel 并把 pilferConfig 置空：该流一旦不再被抢，
                    // 而 UI 引擎逐帧重判，稍后方向转内时菜单仍然激活，
                    // 结果是菜单弹出但事件留在应用侧，形成穿透。
                    if (upward > inward * VERTICAL_ABORT_RATIO) return false
                    // 另一头：几乎纯水平的内向拖动也不是角区手势。
                    // 视频进度条、横向滑动的列表就在触发范围内，拖动时 upward≈0 而 inward 很大；
                    // 只挡"过于垂直"不足以排除它们，拖进度条的第一帧（6px）就会被抢流，
                    // 表现为进度条无法拖动、视频无法快进或后退。
                    // 同样只让这一帧、不 cancel：手指后续转成斜向时仍会正常抢流。
                    // 比例必须与 CornerGestureEngine.MIN_UPWARD_RATIO 一致，
                    // 否则会出现「菜单激活但流没被抢」的穿透。
                    if (upward < inward * CornerGestureEngine.MIN_UPWARD_RATIO) return false
                    // 诊断：抢流这一刻手指已经移动了多远。数值大说明应用在抢流前就收到了足够的位移。
                    logFirstPilfer(moved)
                    // 抢流即激活：抢流判定已确认这是角区斜推手势（非上滑方向），
                    // 记下方向与原始落点，等重发 DOWN 到达 UI 引擎时直接进入 Revealing，
                    // 不再等后续 MOVE 攒位移。快速轻扫（抢流后数毫秒内抬手）的 MOVE 流
                    // 太短，等 MOVE 判定来不及，表现为菜单划不出来。
                    pilferActivateSide = if (isLeftSide) CornerSide.Left else CornerSide.Right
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
        if (!pointerRegistered || !environment.isGestureAllowed()) {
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
                showOverlay(side = pendingSide, x = pilferActivateX, y = pilferActivateY)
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
                        "_ime" + isInputMethodVisible(),
                )
            }
            activeEnvironmentApproved = isGestureEnvironmentAllowed()
            if (!activeEnvironmentApproved) {
                trace("SYSTEM_GESTURE_REJECTED_" + environmentRejectionReason())
                activeGestureConfig = null
                return
            }
        } else if (!activeEnvironmentApproved) {
            return
        }
        if (overlay != null && !isDynamicEnvironmentAllowed()) {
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
                    showOverlay(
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

    /** 打开「更多」面板前按最新最近任务重排一次；菜单呼出不走这里。 */
    private fun refreshPanelRecents() {
        val now = android.os.SystemClock.uptimeMillis()
        if (now - lastRecentsCheckAt < RECENTS_CHECK_INTERVAL_MS) return
        lastRecentsCheckAt = now
        appCatalog.refresh(lastSettings, reloadApps = false, forceRecentOrder = true)
        syncRecentsToSidebar()
    }

    /**
     * 把最近任务推给侧边栏进程（「更多」面板的「最近」分组在那里拼）。
     *
     * ColorOS 不把游戏写进 UsageStats，侧边栏只能看到「用过但不含游戏」的那一份；
     * system_server 这边 `getRecentTasks` 是完整的，用它补上游戏。
     *
     * 分身（u998 / u999）与主应用**包名相同**，只推包名会在侧边栏合并时并成一条，
     * 分身就永远进不了「最近」。所以这里带上任务的 userId：主用户推 `包名`，
     * 其他用户推 `包名#userId`。
     */
    private fun syncRecentsToSidebar() {
        val manager = runCatching { context.getSystemService(android.app.ActivityManager::class.java) }.getOrNull() ?: return
        val packages =
            runCatching {
                @Suppress("DEPRECATION")
                manager.getRecentTasks(RECENT_TASKS_LIMIT, android.app.ActivityManager.RECENT_WITH_EXCLUDED)
                    .mapNotNull { task ->
                        val pkg = task.baseIntent?.component?.packageName
                            ?: task.origActivity?.packageName
                            ?: return@mapNotNull null
                        if (pkg == ModulePreferences.SIDEBAR_PACKAGE || pkg == context.packageName) {
                            return@mapNotNull null
                        }
                        // userId 是 TaskInfo 的公开字段（API 29+），取不到按主用户处理。
                        val userId = runCatching {
                            task.javaClass.getField("userId").getInt(task)
                        }.getOrDefault(0)
                        if (userId > 0) "$pkg#$userId" else pkg
                    }
                    .distinct()
            }.getOrDefault(emptyList())
        if (packages.isEmpty()) return
        runCatching {
            context.sendBroadcast(
                Intent(ModulePreferences.ACTION_RECENTS_SYNC)
                    .setPackage(ModulePreferences.SIDEBAR_PACKAGE)
                    .putExtra(ModulePreferences.EXTRA_RECENT_PACKAGES, packages.toTypedArray()),
            )
        }
    }

    /** 任一组里是否有需要向侧边栏进程解析的条目（工具 / 快捷方式 / 分身）。 */
    private fun hasSidebarPins(settings: ModuleSettingsSnapshot): Boolean =
        settings.pinnedTargets.any { it is PinnedTarget.Sidebar } ||
            settings.alternatePinnedTargets.any { it is PinnedTarget.Sidebar }

    /** 当前浮层挂在哪个下角；没有浮层时按左侧兜底（只影响取哪一组图标，不影响窗口）。 */
    private fun overlaySide(): CornerSide =
        if (overlayAtLeft) CornerSide.Left else CornerSide.Right

    /**
     * 某一侧实际要显示的菜单条目。
     *
     * 分组选择只在这里解析一次：浮层、命中判定与启动路径拿到的仍然是「一组条目」，
     * 不需要知道分组的存在，打开逻辑与原来完全一致。
     */
    private fun radialCatalogFor(side: CornerSide, snapshot: AppCatalogSnapshot): AppCatalogSnapshot =
        snapshot.forGroup(lastSettings.groupForSide(left = side == CornerSide.Left))

    private fun showOverlay(
        side: io.github.hoerire.free.gesture.CornerSide,
        x: Float,
        y: Float,
    ) {
        entryLaunchGeneration++
        removeOverlay()
        // 菜单呼出时收掉「更多」面板：面板是应用层之上的 overlay，留着会盖住菜单，
        // 也会盖住随后打开的小窗。这里只做这一件事，面板内部状态机不动。
        if (sidebar.isPanelActive()) {
            sidebar.cancel()
            debug("SYSTEM_MORE_PANEL_CLOSED_BY_OVERLAY")
        }
        overlayAtLeft = side == io.github.hoerire.free.gesture.CornerSide.Left

        val hitRangeDp = lastSettings.radialHitRangeDp
        // 先按这一侧选定的分组取条目：左右两侧可以显示互不相同的两组应用。
        val sideCatalog = radialCatalogFor(side, catalogSnapshot)
        val sideGroup = lastSettings.groupForSide(left = side == CornerSide.Left)
        debug(
            "SYSTEM_OVERLAY_HIT_RANGE_" + hitRangeDp + "DP_" +
                (hitRangeDp * context.resources.displayMetrics.density).toInt() + "PX_" +
                "SIDE_" + side.name +
                "_GROUP_" + sideGroup.name +
                "_APPS_" + sideCatalog.radialApps.size +
                "_PANEL_" + catalogSnapshot.panelApps.size +
                "_BLACKLIST_" + lastSettings.blacklistPackages.size,
        )
        if (sideCatalog.radialApps.isEmpty()) {
            // 目录尚未就绪时菜单只有「更多」一格；触发一次刷新，下次呼出恢复。
            debug("SYSTEM_CATALOG_EMPTY_REFRESH")
            appCatalog.refresh(lastSettings, reloadApps = true)
        }
        // 保持挂起只影响「抬手后是否收起」，与窗口是否可触摸无关：
        // 触摸统一由 attachTouchRegion() 那块小窗口接住。
        val keepOpen = lastSettings.radialKeepOpen
        val blurTargetPx = overlayBlurRadiusPx(lastSettings.backdropLevel)
        overlayBlurRadiusPx = 0
        pendingOverlayBlurPx = blurTargetPx
        overlayBlurAnimator?.cancel()
        overlayBlurAnimator = null
        // 模糊从 0 半径起步，随菜单展开逐帧拉开：窗口创建时就把标记挂上（半径 0 不可见），
        // 否则第一帧会是"整屏突然糊掉"。
        val initialBlurPx = if (blurTargetPx > 0) 0 else NO_OVERLAY_BLUR
        // 层级按"此刻输入法是否真的可见"决定。键盘刚收起（或本来没起）时不能用输入法层：
        // 该层会随输入法退场一起被隐藏/动画，浮层已绘制却不可见，
        // 表现就是"从应用返回桌面后立刻呼出，菜单一下子全展开、没有展开动画"。
        overlayWindowType = overlayTypeForCurrentIme()
        trace("SYSTEM_OVERLAY_LAYER_" + overlayWindowType)
        val params = createOverlayParams(blurRadiusPx = initialBlurPx)
        var view: CornerRadialOverlayView? = null
        try {
            view = CornerRadialOverlayView(context, this, ::debug)
            // 每次呼出都按当前设置初始化遮罩浓度：设置变化时浮层通常不存在，
            // 只靠 applySettings 里的注入会漏掉"改完再呼出"这条路径。
            view.setBackdropAlpha(ModulePreferences.backdropShadeAlpha(lastSettings.backdropLevel))
            view.begin(
                side = side,
                catalog = sideCatalog,
                x = x,
                y = y,
                hitRangeDp = hitRangeDp,
                iconSizeDp = lastSettings.radialIconSizeDp,
                radiusPercent = lastSettings.radialRadiusPercent,
                expandDurationMs = lastSettings.radialExpandDurationMs,
                retractDurationMs = lastSettings.radialRetractDurationMs,
                keepOpen = keepOpen,
                hideMore = lastSettings.radialHideMore,
                shimmerEnabled = lastSettings.radialShimmerEnabled,
                shimmer = lastSettings.radialShimmer,
            )
            overlay = view
            // 菜单展开才读侧边栏目录：Provider 按需启动，早读必然失败。
            if (hasSidebarPins(lastSettings)) sidebarEntries.refresh()
            try {
                windowManager.addView(view, params)
                overlayParams = params
                trace("SYSTEM_OVERLAY_SHOWN_" + overlayWindowType)
                trace("SYSTEM_OVERLAY_TYPE_" + overlayWindowType)
            } catch (caught: RuntimeException) {
                // 输入法层的窗口类型被系统拒绝时，退回普通悬浮窗，至少保证菜单可用。
                val fallback =
                    createOverlayParams(type = FALLBACK_OVERLAY_TYPE, blurRadiusPx = initialBlurPx)
                windowManager.addView(view, fallback)
                overlayParams = fallback
                overlayWindowType = FALLBACK_OVERLAY_TYPE
                logger(Log.WARN, "SYSTEM_OVERLAY_TYPE_FALLBACK_" + FALLBACK_OVERLAY_TYPE, caught)
            }
            // 主窗口只是画；点选必须另有人接。
            attachTouchRegion()
            // 模糊由 onEntryAnimationStarted 拉起：和菜单入场动画同一帧起步。
        } catch (error: LinkageError) {
            handleOverlayFailure(view, "SYSTEM_OVERLAY_ADD_FAILED", error)
        } catch (caught: RuntimeException) {
            handleOverlayFailure(view, "SYSTEM_OVERLAY_ADD_FAILED", caught)
        }
    }

    private fun handleOverlayFailure(
        view: CornerRadialOverlayView?,
        diagnosticCode: String,
        throwable: Throwable,
    ) {
        gestureEngine.cancel()
        if (view != null) {
            overlay = view
            // 菜单展开才读侧边栏目录：Provider 按需启动，早读必然失败。
            if (hasSidebarPins(lastSettings)) sidebarEntries.refresh()
            removeOverlay()
        } else {
            overlay = null
        }
        logOverlayFailure(diagnosticCode, throwable)
    }

    /** 预览从哪个下角出现：两侧都开时优先右侧——右侧在设置页里不压住滑条，观感更自然。 */
    private fun previewCornerSide(): CornerSide =
        if (lastSettings.rightCornerEnabled) CornerSide.Right else CornerSide.Left

    /**
     * 命中范围预览：把菜单以「仅展示」的形态拉到当前界面底部角落。
     *
     * 与 [showOverlay] 的差别只在三处：不碰手势引擎、不挂触摸层、窗口背景不压暗；
     * 图标、布局与绘制全部复用同一个 [CornerRadialOverlayView]。
     * 已经存在预览时只更新命中半径，不重建窗口（拖动会以 ~60ms 的间隔连续送达）。
     */
    private fun showRadialPreview(hitRangeDp: Int) {
        if (!lastSettings.enabled) return
        val density = context.resources.displayMetrics.density
        val hitRangePx = ModulePreferences.coerceRadialHitRangeDp(hitRangeDp) * density
        val existing = overlay
        if (existing != null) {
            // 正在展示的是真手势菜单就不打扰它：预览只在没有浮层时接管。
            if (!existing.isPreviewMode()) return
            if (existing.isPreviewDismissing()) {
                // 刚松手又立刻继续拖：改为新建一份，避免淡出中的窗口丢弃这次拖动。
                removeOverlay()
            } else {
                existing.updatePreviewHitRadius(hitRangePx)
                scheduleRadialPreviewTimeout()
                return
            }
        }
        val side = previewCornerSide()
        overlayAtLeft = side == CornerSide.Left
        overlayWindowType = overlayTypeForCurrentIme()
        val params = createOverlayParams()
        val metrics = context.resources.displayMetrics
        val anchorX = if (side == CornerSide.Left) 0f else metrics.widthPixels.toFloat()
        val anchorY = metrics.heightPixels.toFloat()
        var view: CornerRadialOverlayView? = null
        try {
            view = CornerRadialOverlayView(context, this, ::debug)
            // 预览只是视觉参照：不压暗设置页，否则连滑条本身都看不清。
            view.setBackdropAlpha(0f)
            view.begin(
                side = side,
                // 预览固定用默认分组（Primary），不受「第二组生效位置」影响。
                catalog = catalogSnapshot.forGroup(RadialGroup.Primary),
                x = anchorX,
                y = anchorY,
                hitRangeDp = ModulePreferences.coerceRadialHitRangeDp(hitRangeDp),
                iconSizeDp = lastSettings.radialIconSizeDp,
                radiusPercent = lastSettings.radialRadiusPercent,
                expandDurationMs = lastSettings.radialExpandDurationMs,
                retractDurationMs = lastSettings.radialRetractDurationMs,
                hideMore = lastSettings.radialHideMore,
                shimmerEnabled = lastSettings.radialShimmerEnabled,
                shimmer = lastSettings.radialShimmer,
            )
            // 预览模式下菜单直接是展开终态，且不挂手势超时。
            view.showPreview(hitRangePx)
            overlay = view
            windowManager.addView(view, params)
            overlayParams = params
            // 预览期间绝不能有触摸层：它会把设置页的滑条拖动截走。
            detachTouchRegion()
            scheduleRadialPreviewTimeout()
            trace(
                "SYSTEM_RADIAL_PREVIEW_SHOWN_" + side.name + "_" + hitRangeDp + "DP_" +
                    hitRangePx.toInt() + "PX",
            )
        } catch (error: LinkageError) {
            handleOverlayFailure(view, "SYSTEM_RADIAL_PREVIEW_FAILED", error)
        } catch (caught: RuntimeException) {
            handleOverlayFailure(view, "SYSTEM_RADIAL_PREVIEW_FAILED", caught)
        }
    }

    /** 每次更新都续一次超时：预览只在拖动期间存活，停手 5 秒内必然收起。 */
    private fun scheduleRadialPreviewTimeout() {
        handler.removeCallbacks(radialPreviewTimeout)
        handler.postDelayed(radialPreviewTimeout, RADIAL_PREVIEW_TIMEOUT_MS)
    }

    /** 收到 END 或预览超时：走浮层自己的收起动画，动画结束再由 [removeOverlay] 移除窗口。 */
    private fun endRadialPreview() {
        handler.removeCallbacks(radialPreviewTimeout)
        val view = overlay ?: return
        if (!view.isPreviewMode()) return
        debug("SYSTEM_RADIAL_PREVIEW_END")
        view.dismissPreview()
    }

    /** 诊断模式里标注菜单为什么被拦下：暂停规则 / 关键系统界面在前台。 */
    private fun environmentRejectionReason(): String =
        gestureEnvironmentBlockReason() ?: "UNKNOWN"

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

    private fun logOverlayFailure(
        diagnosticCode: String,
        throwable: Throwable,
    ) {
        val timestamp = SystemClock.uptimeMillis()
        if (timestamp - lastOverlayFailureLogAt < OVERLAY_FAILURE_LOG_INTERVAL_MS) return
        lastOverlayFailureLogAt = timestamp
        logger(Log.WARN, diagnosticCode, throwable)
    }

    override fun onEntryCommitted(entry: RadialEntry) {
        // 诊断：菜单里一次提交的最早落点。没有这行说明点击没进模块的浮层（可能是原生面板）。
        debug(
            "FAN_COMMIT_" + entry.target.javaClass.simpleName + "_" +
                ((entry.target as? PinnedTarget.Sidebar)?.alias ?: "") + "_gen" + pointerGeneration,
        )
        entryLaunchGeneration++
        val generation = pointerGeneration
        activeEnvironmentApproved = false
        gestureEngine.cancel()
        // 取屏类工具要求浮层彻底消失后再执行；应用/快捷方式让浮层自己播一段
        // "缩回底角"的动画，启动不等它（下面的 handler.post 立即执行），
        // 动画播完由 onDismissRequested 回调移除窗口。
        val requiresHiddenOverlay =
            (entry.target as? PinnedTarget.Sidebar)?.kind == PinnedTarget.Kind.Tool
        if (requiresHiddenOverlay) {
            removeOverlay()
        } else {
            // 选中应用/快捷方式：模糊在 200ms 内淡出，不跟满缩回动画。
            // 启动是并行发起的，小窗一出现就该是清晰的；但也不要"啪"一下跳过去。
            rampOverlayBlur(0, overlayCommitBlurFadeMillis())
            overlay?.retractAnimated() ?: removeOverlay()
        }
        handler.post {
            if (generation == pointerGeneration) launchCommittedEntry(entry)
        }
    }

    override fun onBackdropExitStarted() {
        // 取消/超时：模糊跟着同一条收起动画（设置里的收回时长）淡出，窗口移除时已归零。
        rampOverlayBlur(0, overlayRetractDurationMillis())
    }

    /**
     * 菜单入场动画刚开始（窗口已画出第一帧）：模糊与它同一条时间线拉开。
     *
     * 不能提前到 addView 之后：从应用返回桌面时窗口要等转场结束才参与合成，
     * 提前跑完的模糊等于没有。
     */
    override fun onEntryAnimationStarted(view: CornerRadialOverlayView) {
        if (overlay !== view) return
        val target = pendingOverlayBlurPx
        pendingOverlayBlurPx = 0
        if (target <= 0) return
        trace("SYSTEM_OVERLAY_BLUR_RAMP_START_" + target)
        rampOverlayBlur(target, overlayEntryDurationMillis())
    }

    private fun launchCommittedEntry(entry: RadialEntry) {
        // 诊断：菜单提交后进入启动流程的落点（受「诊断模式」控制）。
        debug(
            "SYSTEM_LAUNCH_ENTER_" + entry.target.javaClass.simpleName + "_" +
                ((entry.target as? PinnedTarget.Sidebar)?.alias ?: ""),
        )
        if (!isGestureEnvironmentAllowed()) {
            logger(Log.WARN, "SYSTEM_LAUNCH_ENV_BLOCKED", null)
            return
        }
        val target = entry.target
        if (target is PinnedTarget.Sidebar) {
            val focus = focusedWindow()
            if (focus == null) {
                logger(Log.WARN, "SYSTEM_LAUNCH_NO_FOCUS_" + target.alias, null)
                return
            }
            val rotation = context.getSystemService(android.hardware.display.DisplayManager::class.java)
                .getDisplay(Display.DEFAULT_DISPLAY)?.rotation ?: return
            val generation = ++entryLaunchGeneration
            debug("SYSTEM_LAUNCH_SIDEBAR_" + target.kind.name + "_" + target.alias)
            // 只有取屏类工具要求浮层彻底消失；应用/快捷方式在浮层淡出的同时就放行。
            val requiresHiddenOverlay = target.kind == PinnedTarget.Kind.Tool
            // removeViewImmediate 之后要等两个合成帧，才能把执行权交给取屏工具。
            // removeViewImmediate 后等待两次合成帧再执行。这里不再自己判"浮层是否已消失"：
            // 那一判只在调用前做一次，时机稍差就静默不启动（连日志都没有）。
            // 交给目录侧的守卫按 30ms 重试，浮层真正消失后才执行 handle()。
            android.view.Choreographer.getInstance().postFrameCallback {
                android.view.Choreographer.getInstance().postFrameCallback {
                    debug(
                        "SYSTEM_LAUNCH_FRAME_" + target.alias +
                            "_g" + (generation == entryLaunchGeneration) +
                            "_env" + isGestureEnvironmentAllowed() +
                            "_ovl" + (overlay == null),
                    )
                    if (generation == entryLaunchGeneration && isGestureEnvironmentAllowed()) {
                        sidebarEntries.launch(target) {
                            // 逐项打印守卫条件：任何一条不过都会让启动被静默丢弃，
                            // 这里把六项判定各打一位，避免再靠猜。
                            val sameGeneration = generation == entryLaunchGeneration
                            val overlayGone = !requiresHiddenOverlay || overlay == null
                            val envOk = isGestureEnvironmentAllowed()
                            val pinned = lastSettings.isPinned(target)
                            val sameFocus = focusedWindow() === focus
                            val sameRotation =
                                context.getSystemService(android.hardware.display.DisplayManager::class.java)
                                    .getDisplay(Display.DEFAULT_DISPLAY)?.rotation == rotation
                            debug(
                                "SYSTEM_GUARD_" + target.alias +
                                    "_gen" + sameGeneration + "_ovl" + overlayGone +
                                    "_env" + envOk + "_pin" + pinned +
                                    "_focus" + sameFocus + "_rot" + sameRotation,
                            )
                            sameGeneration && overlayGone && envOk && pinned && sameFocus && sameRotation
                        }
                    }
                }
            }
            return
        }
        target as PinnedTarget.App
        // 就地切换、迷你窗/浮标恢复和启动判定共用一次窗口树快照，避免重复遍历。
        val startedAt = SystemClock.uptimeMillis()
        val tasks = taskSnapshot()
        // 「前台全屏 → 小窗」就地切换：走系统的 switchFocusedTaskToZoom，不启动 Activity、
        // 不建新任务、不出起始窗口，只是同一个窗口改形态。重新拉起要走 ActivityStarter
        // 加 OPEN 转场（转场结束前不可交互，约数百毫秒），差别就在这里。
        if (switchFocusedFullscreenToZoom(tasks, target.packageName)) {
            debug("SYSTEM_SWITCH_TO_ZOOM_" + target.packageName + "_" + (SystemClock.uptimeMillis() - startedAt))
            return
        }
        val form = windowFormOf(tasks, target.packageName)
        // 目标已经是一个可见的小窗：菜单再点它 → 切成迷你窗
        // （等于在小窗底部横条上快速上滑）。不处理会让这一下「点了没反应」。
        if (form == WindowForm.VisibleWindow) {
            val zoomTask = visibleOrdinaryZoomTaskOf(tasks, target.packageName)
            if (zoomTask != null && switchTaskToMini(zoomTask)) {
                debug("SYSTEM_ZOOM_TO_MINI_" + target.packageName)
                return
            }
        }
        debug("SYSTEM_LAUNCH_APP_" + target.packageName + "_LEFT_" + overlayAtLeft)
        // 迷你窗和贴边任务优先通过下方的系统恢复入口展开，避免新建任务或沿用错误比例。
        // 诊断（诊断模式）：把这次决策看到的真实状态打出来——每个该包的任务
        // 编号、是否可见、是否浮动场景、系统 zoomState，以及最终判定。
        runCatching {
            val candidates = tasks?.filter { packageOfTask(it) == target.packageName } ?: emptyList()
            val detail = candidates.joinToString(" | ") { task ->
                "id" + taskIdOf(task) +
                    "_vis" + isTaskVisible(task) +
                    "_flex" + isFlexibleScenario(task) +
                    "_zoom" + flexZoomStateOf(task)
            }
            debug("SYSTEM_FORM_" + target.packageName + "_n" + candidates.size + "_" + detail)
        }
        val restorable = restorableWindowsOf(tasks, target.packageName)
        debug(
            "SYSTEM_DECISION_" + target.packageName + "_form" + form +
                "_restorable" + restorable.size,
        )
        // 迷你窗/浮标都不该"新建任务"（每点一次多一个任务，任务栈会持续累积）。
        // 系统自己点迷你窗走的是 FlexibleTaskCaptionView.onSingleTapConfirmed →
        //   原厂调用 windowController.switchState(task, 1, "onSingleTapConfirmed")
        // 这里调同一个方法、同一个目标状态，动画与状态机完全一致。
        if (restorable.isNotEmpty()) {
            var restored = 0
            for (task in restorable) {
                if (switchTaskToDefault(task)) restored++
            }
            if (restored > 0) {
                debug("SYSTEM_RESTORED_TO_DEFAULT_" + target.packageName + "_n" + restored)
                return
            }
        }
        // 贴边浮标里的任务：手指点浮标走的是 FloatHandleView.onSingleTapUp →
        // 原厂入口 FloatHandleController.startActivityByFloatInfo(info, "onSingleTapUp")，
        // 由它把任务从浮标展开成小窗（SurfaceControl 动画 + startActivityFromRecents）。
        // 这里直接调同一个入口：走"提到前台"对浮标无效——保活让这个任务在 AMS 里
        // 仍然是"已恢复/聚焦"状态，系统会判定无需处理，表现就是点了没有任何反应。
        val ballTaskId = ballTaskIdOf(tasks, target.packageName)
        if (ballTaskId != null && openBallTask(ballTaskId)) {
            debug("SYSTEM_LAUNCH_BALL_OPENED_" + target.packageName + "_" + ballTaskId)
            return
        }
        // 后台任务不走 startActivityFromRecents：ColorOS 上它只把任务提到前台，
        // 完全忽略 extra_window_mode 那套小窗参数（结果变成全屏）。
        // 后台任务仍走 launcher.launch → startZoomWindow。
        val launchResult = launcher.launch(
            android.content.ComponentName(target.packageName, target.className),
            atLeft = overlayAtLeft,
            knownForm = form,
        )
        when (val result = launchResult) {
            FreeformLaunchResult.Started -> debug("SYSTEM_LAUNCH_APP_OK_" + target.packageName)
            FreeformLaunchResult.AlreadyOpen ->
                debug("SYSTEM_LAUNCH_APP_ALREADY_OPEN_" + target.packageName)
            is FreeformLaunchResult.Failed -> {
                debug("SYSTEM_LAUNCH_APP_FAILED_" + result.diagnosticCode)
                logger(Log.WARN, result.diagnosticCode, result.cause)
            }
        }
    }

    /**
     * 把「面板打开这一刻的前台应用」广播给侧边栏进程。
     *
     * 侧边栏进程没有 GET_TASKS，自己查不到当前前台是谁；面板点击时用它判断
     * 「点的是不是当前应用」，是就改成原地变小窗。
     */
    private fun announcePanelFocus() {
        val focused =
            runCatching {
                val tasks = tasksOfFocusedDisplay()
                tasks?.firstOrNull { isTaskFocused(it) && isTaskVisible(it) }
            }.getOrNull()
        val packageName = focused?.let { packageOfTask(it) }
        // 分身与主应用包名相同：把用户一起报过去，面板才分得清点的是哪一个。
        val userId = focused?.let { userIdOf(it) } ?: 0
        runCatching {
            // 必须开启 setShareIdentityEnabled：接收侧（侧边栏进程）按 sentFromUid 校验发送方，
            // 不开身份时 sentFromUid=-1，广播会被当成陌生来源丢弃。
            val options =
                android.app.BroadcastOptions.makeBasic()
                    .setShareIdentityEnabled(true)
                    .toBundle()
            context.sendBroadcast(
                Intent(ModulePreferences.ACTION_PANEL_FOCUS)
                    .putExtra(ModulePreferences.EXTRA_PANEL_FOCUS_PACKAGE, packageName ?: "")
                    .putExtra(ModulePreferences.EXTRA_PANEL_FOCUS_USER, userId),
                null,
                options,
            )
        }
        debug("SYSTEM_PANEL_FOCUS_" + (packageName ?: "none") + "#" + userId)
    }

    /**
     * 任务所属用户：分身任务在独立用户下，包名与主应用相同。
     *
     * WM 的 Task 没有公开的 userId 字段（那是 TaskInfo 的），只读 `userId` 会一直拿到 0，
     * 于是分身被当成主用户：主应用全屏时能认出分身（用户来自面板条目 key），
     * 分身全屏时点主应用却会把分身切成小窗。这里按 Task → ActivityRecord 的顺序找。
     */
    /** 主用户之外的每个用户占用一段 uid 区间（UserHandle.PER_USER_RANGE）。 */
    private val perUserOffset = 100_000

    /** 从 Task 上取顶层 ActivityRecord 的入口，按可靠性排序。 */
    private val activityOfTask =
        listOf("getTopActivity", "getRootActivity", "topRunningActivity", "getTopNonFinishingActivity")

    private fun userIdOf(task: Any): Int {
        runCatching { task.javaClass.getField("userId").getInt(task) }
            .getOrNull()
            ?.let { return it }
        (OemReflection.readField(task, "mUserId") as? Int)?.let { return it }
        for (name in activityOfTask) {
            val record =
                runCatching { OemReflection.requireMethod(task.javaClass, name, 0).invoke(task) }
                    .getOrNull()
                    ?: continue
            (OemReflection.readField(record, "mUserId") as? Int)?.let { return it }
            val info =
                OemReflection.readField(record, "info")
                    ?: OemReflection.readField(record, "mActivityInfo")
            val appInfo = info?.let { OemReflection.readField(it, "applicationInfo") }
            val uid = appInfo?.let { OemReflection.readField(it, "uid") as? Int } ?: continue
            // uid → 用户：UserHandle.getUserId 是隐藏 API，直接按每用户区间折算。
            return uid / perUserOffset
        }
        return 0
    }


    override fun onMorePanelRequested() {
        debug("SYSTEM_MORE_PANEL_REQUESTED")
        debug("SYSTEM_MORE_PANEL_DATASOURCE_" + lastSettings.panelDataSource.name)
        announcePanelFocus()
        // 「更多」面板按最新的最近任务重排（菜单本身不使用最近任务）。
        refreshPanelRecents()
        if (!isGestureEnvironmentAllowed()) {
            removeOverlay()
            return
        }
        val view = overlay ?: return
        activeEnvironmentApproved = false
        gestureEngine.cancel()
        // 原生已成功显示过：只走原生通道，不再使用自绘兜底（避免还原生/自绘来回切换）。
        val nativeConfirmed = sidebar.isNativeConfirmed()
        debug("SYSTEM_MORE_PANEL_NATIVE_CONFIRMED_" + nativeConfirmed)
        // 从未成功过原生时才接受冷却期内的自绘兜底；一旦原生确认可用直接忽略旧冷却。
        if (MorePanelFallbackPolicy.canUseStickyBuiltIn(nativeConfirmed, morePanelFallback.preferBuiltIn(SystemClock.uptimeMillis()))) {
            debug("SYSTEM_MORE_PANEL_BUILTIN_STICKY")
            view.retainBackdropForPanel()
            view.visibility = android.view.View.VISIBLE
            showBuiltInMorePanel(view)
            return
        }
        sidebar.open(
                beforeOpen = {
                    val ready =
                        overlay === view && lastSettings.enabled && isGestureEnvironmentAllowed()
                    debug("SYSTEM_MORE_PANEL_BEFORE_OPEN_" + ready)
                    if (ready) {
                        view.retainBackdropForPanel()
                        // 面板是系统独立窗口，必须把屏幕让给它：摘掉模块自己的触摸层，
                        // 否则面板与工具的首次点击会被 [CornerTouchRegionView] 截获。
                        applyBackdropPassThrough(view)
                        true
                    } else {
                        false
                    }
                },
                onResult = { result ->
                    debug("SYSTEM_MORE_PANEL_RESULT_" + result.name)
                    if (result == ColorOsSidebarClient.Outcome.Shown) {
                        morePanelFallback.onNativeShown()
                    } else if (result == ColorOsSidebarClient.Outcome.Fallback) {
                        morePanelFallback.onFallbackToBuiltIn(SystemClock.uptimeMillis())
                    }
                    if (overlay === view) {
                        val canFallBack = if (result != ColorOsSidebarClient.Outcome.Fallback) {
                            false
                        } else {
                            // 原生已确认可用后即使回调异常也不再显示自绘兜底。
                            !sidebar.isNativeConfirmed() &&
                                lastSettings.enabled &&
                                isGestureEnvironmentAllowed() &&
                                context.getSystemService(android.os.UserManager::class.java)?.isUserForeground == true
                        }
                        if (canFallBack) {
                            view.visibility = android.view.View.VISIBLE
                            showBuiltInMorePanel(view)
                        } else if (result != ColorOsSidebarClient.Outcome.Shown) {
                            removeOverlay()
                        }
                    }
                },
                onExitStarted = { if (overlay === view) view.beginBackdropExit() },
                onHideBackdrop = { hidden ->
                    when {
                        overlay === view -> view.hideBackdropAfterFrame(hidden)
                        else -> hidden()
                    }
                },
                onClosed = { if (overlay === view) removeOverlay() },
            )
    }

    private fun showBuiltInMorePanel(view: CornerRadialOverlayView) {
        val params = createPanelParams()
        detachTouchRegion()
        // 面板模式不参与模糊渐变：先停掉，再把当前参数换成面板那一份。
        overlayBlurAnimator?.cancel()
        overlayBlurAnimator = null
        overlayBlurRadiusPx = 0
        try {
            windowManager.updateViewLayout(view, params)
            overlayParams = params
            view.showBuiltInMorePanel()
            view.requestFocus()
            debug("SYSTEM_BUILTIN_PANEL_SHOWN_f" + params.flags)
        } catch (caught: RuntimeException) {
            logger(Log.WARN, "SYSTEM_OVERLAY_FOCUS_FAILED", caught)
            removeOverlay()
        }
    }

    /**
     * 面板打开期间让出屏幕。
     *
     * 「更多」面板是系统的独立窗口，模块这层必须彻底退到它后面：
     * - 主窗口在面板模式下不画遮罩（见 [CornerRadialOverlayView] 的 backdropOnlyState），
     *   否则会把面板整体压暗；
     * - 摘掉 [CornerTouchRegionView]：它覆盖屏幕下半部分且可触摸，保留会丢弃
     *   面板与工具的点击（现象：面板无法点击）。
     */
    private fun applyBackdropPassThrough(view: CornerRadialOverlayView) {
        // 面板接管背景：停掉模糊渐变，参数整体换成不带模糊的那一份。
        overlayBlurAnimator?.cancel()
        overlayBlurAnimator = null
        overlayBlurRadiusPx = 0
        try {
            // 不带模糊重建参数：「更多」面板自己负责背景，这一层退成完全透明。
            val params = createOverlayParams()
            windowManager.updateViewLayout(view, params)
            overlayParams = params
            detachTouchRegion()
            debug("SYSTEM_BACKDROP_PASS_THROUGH_OK")
        } catch (caught: RuntimeException) {
            logger(Log.WARN, "SYSTEM_BACKDROP_PASS_THROUGH_FAILED", caught)
        }
    }

    /** 展开时长：设置值 × 系统「动画时长缩放」，与浮层里的图标动画同一口径。 */
    private fun overlayEntryDurationMillis(): Long =
        SystemMotion.scaledMillis(
            lastSettings.radialExpandDurationMs.toLong(),
            SystemMotion.durationScale(),
        ).toLong()

    /** 收回时长：取消与选中后收起共用设置里的那一个值。 */
    private fun overlayRetractDurationMillis(): Long =
        SystemMotion.scaledMillis(
            lastSettings.radialRetractDurationMs.toLong(),
            SystemMotion.durationScale(),
        ).toLong()

    /**
     * 启动后的模糊淡出时长。
     *
     * 固定 200ms（不跟随完整收回动画：小窗已启动，不应长期保持模糊），但不超过收回时长：
     * 用户把收回调到 100ms 时窗口早已移除，模糊无须拖得更长。
     */
    private fun overlayCommitBlurFadeMillis(): Long =
        minOf(COMMIT_BLUR_FADE_MILLIS, overlayRetractDurationMillis())

    /**
     * 浮层的背景模糊按给定时长淡入/淡出。
     *
     * 模糊是窗口级效果（[FLAG_BLUR_BEHIND] + 半径），Compose 碰不到它，也没有逐帧的原生
     * 通道；这里每帧改一次半径再交给 WindowManager。窗口本身每一帧都在重绘（菜单动画），
     * 这次 relayout 会搭在同一轮 traversal 上，不会额外触发一轮绘制。
     *
     * 时长与菜单一致（取设置里的展开/收回时长，同样跟随系统动画缩放）。
     * 中途反向时从当前半径接着走，不会跳变。
     */
    private fun rampOverlayBlur(toPx: Int, durationMillis: Long) {
        val params = overlayParams ?: return
        overlayBlurAnimator?.cancel()
        overlayBlurAnimator = null
        if (!ValueAnimator.areAnimatorsEnabled() || durationMillis <= 0L) {
            applyOverlayBlurRadius(params, toPx)
            return
        }
        val fromPx = overlayBlurRadiusPx
        if (fromPx == toPx) return
        overlayBlurAnimator =
            ValueAnimator.ofInt(fromPx, toPx).apply {
                duration = durationMillis
                interpolator = AccelerateDecelerateInterpolator()
                addUpdateListener { animation ->
                    applyOverlayBlurRadius(params, animation.animatedValue as Int)
                }
                start()
            }
        trace("SYSTEM_OVERLAY_BLUR_RAMP_" + fromPx + "_" + toPx + "_" + durationMillis)
    }

    /** 把当前半径写进窗口参数并交给 WindowManager；接口取不到时保持原样。 */
    private fun applyOverlayBlurRadius(params: WindowManager.LayoutParams, radiusPx: Int) {
        val view = overlay ?: return
        if (overlayBlurRadiusPx == radiusPx) return
        if (!params.applyBlurRadius(radiusPx)) return
        overlayBlurRadiusPx = radiusPx
        // 半径归零时把标记一起摘掉，不留下一个空的模糊层；再拉开时重新挂上。
        params.flags =
            if (radiusPx > 0) {
                params.flags or FLAG_BLUR_BEHIND
            } else {
                params.flags and FLAG_BLUR_BEHIND.inv()
            }
        try {
            windowManager.updateViewLayout(view, params)
        } catch (caught: RuntimeException) {
            logger(Log.WARN, "SYSTEM_OVERLAY_BLUR_RAMP_FAILED", caught)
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
        removeOverlay()
    }

    override fun onCleanupFailed(throwable: Throwable) {
        logOverlayFailure("SYSTEM_OVERLAY_DISPOSE_FAILED", throwable)
    }

    /**
     * 底部手势区的高度（像素）。
     *
     * 保持挂起的浮层要把这一条让给系统，否则从底部上滑会被窗口拦截。
     * 优先读系统 navigation_bar_height（手势导航下就是那条手势区），读不到才用兜底值；
     * 再补一点余量，盖住系统实际判定的吸附边界。
     */
    private fun bottomGestureInsetPx(metrics: android.util.DisplayMetrics): Int {
        val resources = context.resources
        val identifier = resources.getIdentifier("navigation_bar_height", "dimen", "android")
        val systemHeight =
            if (identifier > 0) {
                runCatching { resources.getDimensionPixelSize(identifier) }.getOrDefault(0)
            } else {
                0
            }
        return if (systemHeight > 0) {
            systemHeight + (4 * metrics.density).toInt()
        } else {
            (BOTTOM_GESTURE_INSET_DP * metrics.density).toInt()
        }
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
        val inset = bottomGestureInsetPx(metrics).toFloat()
        val menuTop = height - inset - height * CornerTouchRegionView.HEIGHT_FRACTION
        // 菜单区域：由触摸窗口处理点选与空白关闭，这里不重复。
        val inMenuRegion = y >= menuTop && y < height - inset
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
     * 挂上"接住触摸"的窗口：覆盖整屏，底部让出手势条。
     *
     * 菜单激活之后屏幕上的触摸一律先由模块接住：落在菜单上选格，落在菜单之外则是
     * 「点空白关闭」。只盖下半屏会让上半屏的触摸直接落到下面的应用（点进按钮、
     * 拖动列表），表现为"划着划着划到下层应用"。
     */
    private fun attachTouchRegion() {
        detachTouchRegion()
        val metrics = context.resources.displayMetrics
        val inset = bottomGestureInsetPx(metrics)
        // 保持挂起时菜单会停在屏幕上，要让返回键能收起它：此时窗口才可聚焦，
        // 否则按键事件根本不会投递到这个窗口，Back 会直接落到下层应用。
        val focusable = overlay?.isKeepOpen() == true
        val params =
            CornerTouchRegionView.layoutParams(
                context = context,
                type = overlayWindowType,
                gestureInsetPx = inset,
                focusable = focusable,
            )
        val view =
            CornerTouchRegionView(
                context = context,
                onTouch = { event, offsetY -> handleTouchRegionEvent(event, offsetY) },
                onBackPressed = {
                    if (overlay == null) {
                        false
                    } else {
                        trace("SYSTEM_OVERLAY_BACK_KEY")
                        // 与点空白关闭走同一条收场路径：取消手势、清抢流会话、移除窗口。
                        cancelActiveGesture()
                        true
                    }
                },
            )
        // 窗口贴顶摆放，屏幕坐标偏移为 0。
        view.screenOffsetY = 0
        try {
            windowManager.addView(view, params)
            touchRegion = view
            trace("SYSTEM_TOUCH_REGION_ATTACHED_H" + params.height)
        } catch (caught: RuntimeException) {
            logger(Log.WARN, "SYSTEM_TOUCH_REGION_FAILED", caught)
        }
    }

    /** 摘掉触摸窗口；与主窗口同生共死。 */
    private fun detachTouchRegion() {
        val view = touchRegion ?: return
        touchRegion = null
        try {
            windowManager.removeViewImmediate(view)
        } catch (_: IllegalArgumentException) {
            // 已被系统移除。
        } catch (caught: RuntimeException) {
            logger(Log.WARN, "SYSTEM_TOUCH_REGION_REMOVE_FAILED", caught)
        }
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
     * 内建「更多」面板的窗口参数。
     *
     * 与菜单主窗口的唯一区别是**可触摸**。回退到内建面板时系统侧边栏未接收输入事件，
     * 如果窗口还带 FLAG_NOT_TOUCHABLE、触摸层又被摘掉，面板就收不到任何点击，
     * 下一次按下会被 monitor 当成"点空白"直接把它关掉
     * 同时去掉 FLAG_NOT_FOCUSABLE，让返回键能关闭面板。
     */
    private fun createPanelParams(
        type: Int = overlayWindowType,
    ): WindowManager.LayoutParams {
        return WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            type,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.FILL
            // 主动申请高刷：菜单展开/收起、选中与流光都是逐帧动画，
            // 不声明时 WMS 会按内容省电策略压低到 120 甚至 60。
            preferredRefreshRate = PREFERRED_REFRESH_RATE
            layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            setFitInsetsTypes(0)
            windowAnimations = 0
            title = "FreeCornerOverlay"
        }
    }

    /**
     * 菜单主窗口的参数：只负责「画」，一律不接收触摸。
     *
     * 触摸由另建的 [CornerTouchRegionView] 接住——它覆盖整屏（底部手势条除外），
     * 所以菜单打开期间点击/滑动不会落到下层应用；菜单之外按下即关闭。
     * 主窗口自身带 FLAG_NOT_TOUCHABLE，因此不消耗系统的窗口内触摸判据。
     */
    private fun createOverlayParams(
        type: Int = overlayWindowType,
        blurRadiusPx: Int = NO_OVERLAY_BLUR,
    ): WindowManager.LayoutParams {
        return WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            type,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.FILL
            layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            setFitInsetsTypes(0)
            windowAnimations = 0
            title = "FreeCornerOverlay"
            // 压暗由 Compose 那一层绘制（遮罩浓度可调），窗口本身不参与调暗。
            // 模糊是另一档开关：只有开启「系统模糊」才把半径交给系统合成，
            // 关闭时窗口表面完全透明，行为与引入该开关之前一致。
            // 允许以 0 半径挂上标记：模糊要随菜单淡入，窗口创建时先不给半径，
            // 由 [rampOverlayBlur] 逐帧拉开。
            if (blurRadiusPx >= 0) applyBlurBehind(blurRadiusPx)
        }
    }

    /**
     * 给浮层窗口挂上系统的背景模糊。
     *
     * 走窗口自带的那一档（[FLAG_BLUR_BEHIND] + LayoutParams#setBlurBehindRadius）：
     * WindowManagerService 把半径写进窗口表面的 SurfaceControl，由 SurfaceFlinger 合成时
     * 模糊窗口下方的内容，和系统面板同一套实现，模块不自己画近似磨砂。
     */
    private fun WindowManager.LayoutParams.applyBlurBehind(radiusPx: Int) {
        if (!applyBlurRadius(radiusPx)) return
        flags = flags or FLAG_BLUR_BEHIND
    }

    /**
     * 反射设置窗口的模糊半径；接口缺失时只提示一次并返回 false。
     *
     * `setBlurBehindRadius` 是隐藏 API，两处调用（创建窗口、逐帧渐变）共用这一份查找，
     * 避免同一接口在两处写法不一致。
     */
    private fun WindowManager.LayoutParams.applyBlurRadius(radiusPx: Int): Boolean {
        val setter = OemReflection.findMethod(javaClass, "setBlurBehindRadius", Integer.TYPE)
        if (setter == null) {
            if (!blurUnavailableLogged) {
                blurUnavailableLogged = true
                logger(Log.WARN, "SYSTEM_OVERLAY_BLUR_UNAVAILABLE", null)
            }
            return false
        }
        return runCatching { setter.invoke(this, radiusPx) }.isSuccess
    }

    /** 模糊半径按 dp 折算：与系统面板的模糊在同一量级，不同密度下观感一致。 */
    private fun overlayBlurRadiusPx(level: Int): Int =
        (ModulePreferences.backdropBlurDp(level) * context.resources.displayMetrics.density).toInt()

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

    private fun removeOverlay() {
        // 预览超时只属于预览窗口：窗口不管以哪条路径收场，都不该再留着这个回调。
        handler.removeCallbacks(radialPreviewTimeout)
        val view = overlay ?: return
        // 不引入"最短可见时长"：把移除推迟到临界点可以规避闪烁，
        // 但会用延迟换取视觉稳定，代价是每次收起都要等待。
        // 这里立即移除；若仍出现闪烁，应在渲染层解决，不以延迟状态变更规避。
        // 触摸窗口必须和主窗口同生共死：主窗口已经不可触摸，留下触摸窗口就等于
        // 一块看不见的板子盖在菜单区域上。
        detachTouchRegion()
        overlay = null
        // 窗口即将移除：模糊渐变与其引用的参数一并回收，避免下一帧仍修改已移除的窗口。
        overlayBlurAnimator?.cancel()
        overlayBlurAnimator = null
        overlayBlurRadiusPx = 0
        pendingOverlayBlurPx = 0
        overlayParams = null
        if (sidebar.isPending) sidebar.cancel()
        trace("SYSTEM_OVERLAY_REMOVE")
        val failure = view.disposeOverlay()
        try {
            windowManager.removeViewImmediate(view)
        } catch (caught: RuntimeException) {
            if (caught is IllegalArgumentException) {
                // 已经被系统移掉了，本地所有权也要一并清空。
            } else {
                logger(Log.WARN, "SYSTEM_OVERLAY_REMOVE_FAILED", caught)
            }
        }
        if (failure != null) logOverlayFailure("SYSTEM_OVERLAY_DISPOSE_FAILED", failure)
    }

    /**
     * 手势环境被拦下的具体原因；返回 null 表示 [isGestureEnvironmentAllowed] 为真。
     *
     * 与 [isGestureEnvironmentAllowed] 共用同一份判定：既用于实际闸门，也用于诊断日志，
     * 避免"日志说被拦但看不出是哪一条规则"或两处判定漂移。不含任何凭据/用户输入。
     */
    private fun gestureEnvironmentBlockReason(): String? {
        // 与 ModuleEnvironmentState.isGestureAllowed 一致：系统面板（最近任务/负一屏）优先拦截。
        if (environment.isSystemPanelForeground()) return "SYSTEM_PANEL_FOREGROUND"
        if (isCriticalSystemUiForeground()) return "CRITICAL_FOREGROUND"
        // 屏蔽键盘：输入法弹出时暂停菜单，否则打字时从底角起手会误触。
        if (lastSettings.pauseInKeyboard && isInputMethodVisible()) return "KEYBOARD_SHOWN"
        // 排除列表命中时不接管手势：不是「呼出后再关闭」，而是保持系统原样。
        val foreground = focusedWindowPackage()
        if (lastSettings.isBlacklisted(foreground)) return "BLACKLISTED_" + (foreground ?: "unknown")
        // 模块开关 / 环境监控 / 横屏 / 游戏模式 / 手势导航 / 锁屏：给出具体原因。
        environment.gestureBlockReason(refreshKeyguard = true)?.let { return it }
        return null
    }

    private fun isGestureEnvironmentAllowed(): Boolean =
        gestureEnvironmentBlockReason() == null

    private fun isDynamicEnvironmentAllowed(): Boolean =
        environment.isGestureAllowed() &&
            !(lastSettings.pauseInKeyboard && isInputMethodVisible())

    /**
     * 浮层该挂哪一层。
     *
     * 输入法真的在屏上时用输入法对话框层（压在键盘之上，否则键盘会盖住菜单）；
     * 其余时候一律用普通悬浮层——输入法层会随键盘退场一起被隐藏/动画，
     * 键盘刚收起的那几百毫秒里浮层即使已经画出来也看不见。
     */
    private fun overlayTypeForCurrentIme(): Int =
        if (runCatching { isInputMethodVisible() }.getOrDefault(false)) {
            OVERLAY_WINDOW_TYPE
        } else {
            FALLBACK_OVERLAY_TYPE
        }

    private fun isInputMethodVisible(): Boolean {
        // 主判据：WMS 里那个 IME 窗口。窗外关闭（OutsideTapClose）用的就是这条链路。
        // 只读 IMMS 的 mImeWindowVis 不够：取到 0 会当作没弹键盘，结果「屏蔽键盘」永远不生效。
        inputMethodWindowState()?.let { window ->
            (OemReflection.callNoArg(window, "isVisible") as? Boolean)?.let { return it }
        }
        // 兜底：IMMS 的窗口可见标志 / 可见高度。
        val service = inputMethodService() ?: return false
        (OemReflection.readField(service, "mImeWindowVis") as? Int)?.let { return (it and IME_VISIBLE_BIT) != 0 }
        val height =
            OemReflection.call(service, "getInputMethodWindowVisibleHeight") as? Int
                // 带 userId 的重载：系统进程按用户 0（主用户）查询；多用户不是本模块的目标场景。
                ?: OemReflection.call(service, "getInputMethodWindowVisibleHeight", 0) as? Int
                ?: return false
        return height > 0
    }

    /** 顶层显示内容里的 IME 窗口（WindowState）；取不到返回 null。 */
    private fun inputMethodWindowState(): Any? =
        try {
            val wms = readWindowManagerService()
            val root = OemReflection.readField(wms, "mRoot") ?: return null
            val display =
                OemReflection.requireMethod(root.javaClass, "getTopFocusedDisplayContent", 0)
                    .invoke(root) ?: return null
            imeAccess().get(display)
        } catch (_: ReflectiveOperationException) {
            null
        } catch (_: RuntimeException) {
            null
        }

    /** DisplayContent → IME WindowState 的访问器（与窗外关闭共用同一份实现）。 */
    private fun imeAccess(): ColorOsDisplayContentImeAccess {
        imeAccessCache?.let { return it }
        val access =
            ColorOsDisplayContentImeAccess(
                loader.loadClass(OemClasses.DISPLAY_CONTENT),
                loader.loadClass(OemClasses.WINDOW_STATE),
            )
        imeAccessCache = access
        return access
    }

    /**
     * 系统进程里的输入法服务实例（不是 Binder 代理）：从 LocalServices 取真实对象，
     * 这样能直接读它的窗口可见状态。
     */
    private fun inputMethodService(): Any? {
        if (inputMethodResolved) return inputMethodServiceCache
        inputMethodResolved = true
        inputMethodServiceCache =
            runCatching {
                val type = loader.loadClass(INPUT_METHOD_SERVICE_CLASS)
                val localServices = loader.loadClass(LOCAL_SERVICES_CLASS)
                localServices.getMethod("getService", Class::class.java).invoke(null, type)
            }.getOrNull()
        return inputMethodServiceCache
    }

    private fun isCriticalSystemUiForeground(): Boolean {
        focusedWindowPackage()?.let { packageName ->
            if (packageName in CRITICAL_PACKAGES) return true
        }
        val packageName = topRunningPackage() ?: return false
        return packageName in CRITICAL_PACKAGES
    }

    /**
     * 顶层（焦点栈）正在运行的 Activity 所属包；取不到返回 null。
     *
     * 走的是 WindowManager 的焦点根任务，不依赖「最后 resumed 的活动」这条缓存：
     * 后者在小窗之间切换时可能滞后一帧，而这里要判的是「此刻屏幕上是谁」。
     */
    private fun topRunningPackage(): String? {
        return try {
            val atms = OemReflection.readField(windowController, "mAtms") ?: return null
            val root = OemReflection.readField(atms, "mRootWindowContainer") ?: return null
            val task = OemReflection.requireMethod(root.javaClass, "getTopDisplayFocusedRootTask", 0).invoke(root) ?: return null
            val activity = OemReflection.requireMethod(task.javaClass, "topRunningActivity", 0).invoke(task) ?: return null
            OemReflection.readField(activity, "packageName") as? String
        } catch (_: ReflectiveOperationException) {
            null
        } catch (_: RuntimeException) {
            null
        }
    }

    private fun focusedWindowPackage(): String? {
        val window = focusedWindow() ?: return null
        return try {
            OemReflection.requireMethod(window.javaClass, "getOwningPackage", 0).invoke(window) as? String
        } catch (_: ReflectiveOperationException) {
            null
        } catch (_: RuntimeException) {
            null
        }
    }

    private fun focusedWindow(): Any? = try {
        val root = OemReflection.readField(readWindowManagerService(), "mRoot") ?: return null
        val display = OemReflection.requireMethod(root.javaClass, "getTopFocusedDisplayContent", 0).invoke(root) ?: return null
        OemReflection.readField(display, "mCurrentFocus")
    } catch (_: ReflectiveOperationException) { null }
      catch (_: RuntimeException) { null }

    /**
     * 该包此刻在屏幕上的状态，供 FanLaunchPolicy 判断。
     *
     * 三种已有窗口都不该再新建小窗：
     *   - 可见（全屏或小窗）   → 前置即可，等同不作处理
     *   - 不可见但属于浮动场景（迷你窗 / 贴边挂起） → 前置即可恢复为正常小窗
     * 只有"后台的普通全屏任务"才走正常的小窗启动。
     */

    /** 窗口树快照：一次手势只取一份，后续所有判定复用，避免每点一次遍历 4 遍。 */
    private fun taskSnapshot(): List<Any>? = tasksOfFocusedDisplay()

    private fun windowFormOf(packageName: String): WindowForm = windowFormOf(taskSnapshot(), packageName)

    private fun windowFormOf(tasks: List<Any>?, packageName: String): WindowForm {
        if (tasks == null) return WindowForm.None
        val mine = tasks.filter { packageOfTask(it) == packageName }
        if (mine.isEmpty()) return WindowForm.None
        // 迷你窗（zoomState 2）和贴边悬挂（8）必须排在可见判定之前：
        // 迷你窗同样处于可见状态；若不先判定，会按普通可见窗口前置，但不产生形态变化。
        // 迷你窗/浮标的识别不再按 ROM 分流：ColorOS 15/16 上即便这些状态不存在，
        // 判定也不会命中（zoomState 取不到 2/8），放开没有任何副作用。
        if (mine.any { needsRebuild(it) }) {
            return WindowForm.FlexibleHidden
        }
        if (mine.any { isTaskVisible(it) }) return WindowForm.VisibleWindow
        if (mine.any { isFlexibleScenario(it) }) return WindowForm.FlexibleHidden
        return WindowForm.BackgroundTask
    }

    /**
     * 识别需要走系统恢复入口的迷你窗、贴边任务或不可见浮动任务。
     *
     * 系统的 zoom 状态（FlexibleCaptionView.isMiniZoomState / isMiniOrReadyState 用的同一个字段）：
     *   2 = 迷你窗（可见的迷你态）
     *   8 = ready 态（贴边悬挂那个位置）
     * 这两种状态不能只按普通可见任务前置，否则不会恢复为普通小窗。
     * 另外不可见的浮动任务（退出中、挂起）也一并在内。
     */
    private fun needsRebuild(task: Any): Boolean {
        val state = flexZoomStateOf(task)
        if (state == MINI_ZOOM_STATE || state == READY_ZOOM_STATE) return true
        return !isTaskVisible(task) && isFlexibleScenario(task)
    }

    /** task.getWrapper().getExtImpl().getFlexibleZoomState()；判据与窗口手势共用一份。 */
    private fun flexZoomStateOf(task: Any): Int = ColorOsFlexibleWindowState.zoomStateOf(task)

    /** 系统的判据：该任务是否属于浮动窗口场景（带标题的小窗、迷你窗、贴边挂起都算）。 */
    private fun isFlexibleScenario(task: Any): Boolean =
        try {
            val method = OemReflection.requireMethod(windowController.javaClass, "isTaskInFlexibleScenario", 1)
            method?.apply { isAccessible = true }
            method?.invoke(windowController, task) as? Boolean ?: false
        } catch (_: ReflectiveOperationException) {
            false
        } catch (_: RuntimeException) {
            false
        }

    /**
     * 让系统把该包处于迷你窗/贴边挂起状态的窗口切回可见小窗。
     *
     * 用系统的 toggleFlexibleWindow(String)：这是侧边栏等外部入口用的那条路径，
     * 内部会把动作投递到小窗动画执行器，自己处理迷你态恢复。
     */
    private fun toggleFlexibleWindow(packageName: String): Boolean =
        try {
            val service = OemReflection.readField(windowController, "mFlexibleWindowManagerService")
                ?: return false
            val method = OemReflection.requireMethod(service.javaClass, "toggleFlexibleWindow", 1)
            method.apply { isAccessible = true }
            val result = method.invoke(service, packageName)
            debug("SYSTEM_LAUNCH_TOGGLE_FLEXIBLE_OK_" + packageName)
            result as? Boolean ?: false
        } catch (_: ReflectiveOperationException) {
            false
        } catch (_: RuntimeException) {
            false
        }

    /** 系统小窗服务实例；模块跑在 system_server 内，直接读控制器的现成字段。 */
    private fun flexibleWindowService(): Any? =
        OemReflection.readField(windowController, "mFlexibleWindowManagerService")

    /** 工具区统一启动转发通道（侧边栏进程 → system_server）。 */
    private fun registerToolLaunchObserver() {
        try {
            context.registerReceiver(
                toolLaunchReceiver,
                android.content.IntentFilter(ToolLaunchPolicy.COLD_START_ACTION),
                Context.RECEIVER_EXPORTED,
            )
            debug("SYSTEM_TOOL_LAUNCH_OBSERVER_READY")
        } catch (caught: RuntimeException) {
            logger(Log.WARN, "SYSTEM_TOOL_LAUNCH_OBSERVER_UNAVAILABLE", caught)
        }
    }

    /** 侧滑手势的触发通道：SystemUI 在边缘内滑触发动作时发来广播。 */
    private fun registerPredictiveBackObserver() {
        try {
            context.registerReceiver(
                predictiveBackReceiver,
                android.content.IntentFilter().apply {
                    addAction(ModulePreferences.ACTION_PREDICTIVE_BACK_ZOOM)
                    addAction(ModulePreferences.ACTION_PREDICTIVE_BACK_MORE_PANEL)
                },
                Context.RECEIVER_EXPORTED,
            )
            debug("SYSTEM_PREDICTIVE_BACK_OBSERVER_READY")
        } catch (caught: RuntimeException) {
            logger(Log.WARN, "SYSTEM_PREDICTIVE_BACK_OBSERVER_UNAVAILABLE", caught)
        }
        try {
            context.registerReceiver(
                panelSwitchZoomReceiver,
                android.content.IntentFilter().apply {
                    addAction(ModulePreferences.ACTION_PANEL_SWITCH_ZOOM)
                    addAction(ModulePreferences.ACTION_PANEL_OPEN_NATIVE)
                },
                Context.RECEIVER_EXPORTED,
            )
            debug("SYSTEM_PANEL_ZOOM_OBSERVER_READY")
        } catch (caught: RuntimeException) {
            logger(Log.WARN, "SYSTEM_PANEL_ZOOM_OBSERVER_UNAVAILABLE", caught)
        }
    }

    /**
     * 命中范围预览的广播通道：设置页拖动滑条时发来，接收侧按 action + 发起方 uid 过滤。
     *
     * 与 [registerPredictiveBackObserver] 相同，Coordinator 与 system_server 同生共死，
     * 注册只做一遍，成功后不注销。
     */
    private fun registerRadialPreviewObserver() {
        try {
            context.registerReceiver(
                radialPreviewReceiver,
                android.content.IntentFilter().apply {
                    addAction(ModulePreferences.ACTION_RADIAL_PREVIEW)
                    addAction(ModulePreferences.ACTION_RADIAL_PREVIEW_END)
                },
                Context.RECEIVER_EXPORTED,
            )
            debug("SYSTEM_RADIAL_PREVIEW_OBSERVER_READY")
        } catch (caught: RuntimeException) {
            logger(Log.WARN, "SYSTEM_RADIAL_PREVIEW_OBSERVER_UNAVAILABLE", caught)
        }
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
            handler.post { openMorePanelFromGesture(sideLeft, x, y, requireNoOverlay) }
        } else if (action == ModulePreferences.ACTION_PREDICTIVE_BACK_ZOOM) {
            handler.post { toggleFocusedWindowForm() }
        }
    }

    /**
     * 「更多」面板动作能否执行的原因；返回 null 表示前置条件全部满足。
     *
     * [requireNoOverlay] 供桌面返回手势与桌面手势使用：桌面路径命中当帧先确认屏幕上没有
     * 菜单/背景层，避免执行到真正开面板时才发现被拦下（桌面手势被拦下时不抢流）。
     */
    private fun morePanelBlockReason(requireNoOverlay: Boolean): String? {
        if (!lastSettings.enabled) return "MODULE_OFF"
        if (requireNoOverlay && overlay != null) return "OVERLAY_PRESENT"
        // 已有面板会话在走（原生面板还没关干净）：这次不再排队。
        if (sidebar.isPending || sidebar.isPanelActive()) return "PANEL_BUSY"
        gestureEnvironmentBlockReason()?.let { return "ENV_" + it }
        return null
    }

    /**
     * 返回手势下拉 / 桌面返回手势下拉：打开「更多」面板。
     *
     * 两个入口（底角菜单、返回手势下拉）走同一条宿主链路
     * （原生面板 + 模块背景层 + 内建面板兜底），但**不再要求底角菜单先存在**：
     * 没有背景层时用 [ensurePanelBackdrop] 建一个只负责背景/让位的空窗口，
     * 不再借 [showOverlay] 去建一份菜单（那会带出目录、入场动画和菜单超时）。
     */
    internal fun openMorePanelFromGesture(
        sideLeft: Boolean,
        x: Float,
        y: Float,
        requireNoOverlay: Boolean = false,
    ) {
        if (!lastSettings.enabled) {
            debug("SYSTEM_PREDICTIVE_BACK_PANEL_BLOCKED_MODULE_OFF")
            return
        }
        val envReason = gestureEnvironmentBlockReason()
        if (envReason != null) {
            debug("SYSTEM_PREDICTIVE_BACK_PANEL_ENV_BLOCKED_" + envReason)
            return
        }
        if (requireNoOverlay && overlay != null) {
            debug("SYSTEM_PREDICTIVE_BACK_PANEL_BLOCKED_OVERLAY_PRESENT")
            return
        }
        // 已有面板会话在走（原生面板还没关干净）：这次不再排队。
        // 否则 sidebar.open 会直接拒绝，刚建的背景层就留成一层收不掉的空窗口。
        if (sidebar.isPending || sidebar.isPanelActive()) {
            debug("SYSTEM_MORE_PANEL_BUSY")
            return
        }
        debug("SYSTEM_PREDICTIVE_BACK_PANEL_OPEN_L" + sideLeft)
        if (overlay == null) {
            ensurePanelBackdrop(if (sideLeft) CornerSide.Left else CornerSide.Right, x, y)
        }
        val view = overlay ?: return
        view.retainBackdropForPanel()
        onMorePanelRequested()
    }

    /**
     * 取一层只给「更多」面板用的背景窗口。
     *
     * 与 [showOverlay] 的区别：没有菜单入场动画，不挂触摸层，不设菜单超时；
     * 窗口本身不可触摸也不可聚焦。内建面板回退时再由 [showBuiltInMorePanel]
     * 换成可触摸参数，所以背景层只需要在面板使用期间存在。
     *
     * 目录照样取当前快照：内建面板直接读它（[CornerRadialOverlayView] 的面板列表）。
     */
    private fun ensurePanelBackdrop(side: CornerSide, x: Float, y: Float) {
        if (overlay != null) return
        entryLaunchGeneration++
        overlayAtLeft = side == CornerSide.Left
        overlayWindowType = overlayTypeForCurrentIme()
        // 面板自己负责背景：这一层保持完全透明、不可触摸，也不挂模糊。
        val params = createOverlayParams()
        var view: CornerRadialOverlayView? = null
        try {
            view = CornerRadialOverlayView(context, this, ::debug)
            view.setBackdropAlpha(ModulePreferences.backdropShadeAlpha(lastSettings.backdropLevel))
            view.setHideMore(lastSettings.radialHideMore)
            val backdropCatalog = radialCatalogFor(side, catalogSnapshot)
            view.begin(
                side = side,
                catalog = backdropCatalog,
                x = x,
                y = y,
                keepOpen = true,
                hideMore = true,
                backdropOnly = true,
            )
            overlay = view
            windowManager.addView(view, params)
            overlayParams = params
            detachTouchRegion()
            trace("SYSTEM_PANEL_BACKDROP_SHOWN")
        } catch (caught: RuntimeException) {
            handleOverlayFailure(view, "SYSTEM_PANEL_BACKDROP_FAILED", caught)
        } catch (error: LinkageError) {
            handleOverlayFailure(view, "SYSTEM_PANEL_BACKDROP_FAILED", error)
        }
    }

    /**
     * 切形态动作此刻是否能真正执行；返回 null 表示可以执行。
     *
     * 桌面返回手势命中当帧用它做前置校验：桌面上焦点任务往往就是启动器自身，
     * 既不是可切小窗的全屏应用，也不该被当成普通目标切成小窗；不具备执行条件时
     * 返回原因让调用方取消跟踪，不执行动作，也不抢流。
     */
    private fun zoomToggleBlockReason(): String? {
        if (!lastSettings.enabled) return "MODULE_OFF"
        // 「启用交互」总闸关闭后不再改写小窗行为，形态切换一并放弃。
        if (!lastSettings.zoomInteractionActive) return "ZOOM_INTERACTION_OFF"
        val tasks = tasksOfFocusedDisplay() ?: return "NO_TASKS"
        val focused =
            tasks.firstOrNull { isTaskFocused(it) && isTaskVisible(it) } ?: return "NO_FOCUSED_TASK"
        val packageName = packageOfTask(focused) ?: return "NO_PACKAGE"
        if (packageName in LAUNCHER_PACKAGES) return "LAUNCHER_TARGET"
        // 分身与主应用包名相同：按焦点任务自己的用户定位，别切到另一份实例。
        val userId = userIdOf(focused)
        if (findFocusedFullscreenTaskOf(tasks, packageName, userId) != null) {
            val service = flexibleWindowService() ?: return "FLEXIBLE_SERVICE_MISSING"
            if (isAnimatingSwitchToZoom(service)) return "SWITCH_ANIMATING"
            if (OemReflection.findMethodByArity(service.javaClass, "switchFocusedTaskToZoom", 1) == null) {
                return "ZOOM_METHOD_MISSING"
            }
            return null
        }
        if (isFlexibleScenario(focused)) {
            val service = flexibleWindowService() ?: return "FLEXIBLE_SERVICE_MISSING"
            if (OemReflection.findMethodByArity(service.javaClass, "moveFocusedTaskToFullscreen", 1) == null) {
                return "FULLSCREEN_METHOD_MISSING"
            }
            return null
        }
        return "UNSUPPORTED_FORM_" + flexZoomStateOf(focused)
    }

    /**
     * 在「全屏」与「小窗」之间切换焦点应用（侧滑手势触发）。
     *
     * 按窗口状态分流，与菜单同一套判断：
     *   - 全屏：`switchFocusedTaskToZoom` 就地变小窗，不重启 Activity；
     *   - 焦点在普通小窗：`moveFocusedTaskToFullscreen` 变回全屏；
     *   - 迷你窗 / 贴边浮标不在焦点上，不走这条（点一下会先变回小窗）；
     *   - 其它（分屏等）：不动作。
     *
     * 触发时系统可能还在收返回手势的转场，这一帧切不动就稍后重试两次。
     */
    private fun toggleFocusedWindowForm(attempt: Int = 0) {
        if (!lastSettings.enabled) {
            debug("SYSTEM_PREDICTIVE_BACK_NOOP_MODULE_OFF")
            return
        }
        // 「启用交互」总闸关闭后不再改写小窗行为，返回手势同样放弃切换。
        if (!lastSettings.zoomInteractionActive) {
            debug("SYSTEM_PREDICTIVE_BACK_NOOP_ZOOM_INTERACTION_OFF")
            return
        }
        val tasks = tasksOfFocusedDisplay()
        if (tasks == null) {
            debug("SYSTEM_PREDICTIVE_BACK_NOOP_NO_TASKS")
            return
        }
        val focused =
            tasks.firstOrNull { isTaskFocused(it) && isTaskVisible(it) }
        if (focused == null) {
            debug("SYSTEM_PREDICTIVE_BACK_NOOP_NO_FOCUSED_TASK")
            return
        }
        val packageName = packageOfTask(focused)
        if (packageName == null) {
            debug("SYSTEM_PREDICTIVE_BACK_NOOP_NO_PACKAGE")
            return
        }
        // 桌面上焦点任务可能就是启动器本身：不能把启动器切成小窗/全屏。
        if (packageName in LAUNCHER_PACKAGES) {
            debug("SYSTEM_PREDICTIVE_BACK_NOOP_LAUNCHER")
            return
        }
        // 分身与主应用包名相同：按焦点任务自己的用户定位，别切到另一份实例。
        val userId = userIdOf(focused)
        if (findFocusedFullscreenTaskOf(tasks, packageName, userId) != null) {
            if (switchFocusedFullscreenToZoom(tasks, packageName, userId)) {
                logger(Log.INFO, "SYSTEM_PREDICTIVE_BACK_ZOOM_" + packageName, null)
                return
            }
            logger(Log.WARN, "SYSTEM_PREDICTIVE_BACK_ZOOM_RETRY_" + attempt, null)
            retryToggle(attempt)
            return
        }
        if (isFlexibleScenario(focused)) {
            if (switchFocusedTaskToFullscreen(focused)) {
                logger(Log.INFO, "SYSTEM_PREDICTIVE_BACK_FULL_" + packageName, null)
            } else {
                logger(Log.WARN, "SYSTEM_PREDICTIVE_BACK_FULL_RETRY_" + attempt, null)
                retryToggle(attempt)
            }
            return
        }
        debug("SYSTEM_PREDICTIVE_BACK_NOOP_" + packageName + "_zoom" + flexZoomStateOf(focused))
    }

    /** 切形态这一帧可能还卡在返回手势的转场里，稍后重试两次。 */
    private fun retryToggle(attempt: Int) {
        if (attempt >= PREDICTIVE_BACK_RETRY_MAX) {
            debug("SYSTEM_PREDICTIVE_BACK_RETRY_GIVEUP_" + attempt)
            return
        }
        handler.postDelayed({ toggleFocusedWindowForm(attempt + 1) }, PREDICTIVE_BACK_RETRY_DELAY_MS)
    }

    /** 浮动窗口 → 全屏：系统自己的入口 `moveFocusedTaskToFullscreen(Task)`。 */
    private fun switchFocusedTaskToFullscreen(task: Any): Boolean =
        try {
            val service = flexibleWindowService() ?: return false
            val method =
                OemReflection.requireMethod(service.javaClass, "moveFocusedTaskToFullscreen", 1)
            method.apply { isAccessible = true }
            method.invoke(service, task)
            true
        } catch (_: NoSuchMethodException) {
            false
        } catch (_: ReflectiveOperationException) {
            false
        } catch (_: RuntimeException) {
            false
        }

    /** 侧滑手势的发起方只认 SystemUI、系统进程与模块自身。 */
    private fun isPredictiveBackSender(uid: Int): Boolean {
        if (uid < 0) return false
        if (uid == android.os.Process.SYSTEM_UID || uid == moduleUid()) return true
        val cached = systemUiUid
        if (cached != -2) return uid == cached
        val resolved =
            try {
                context.packageManager
                    .getApplicationInfo(
                        KnownPackages.SYSTEM_UI,
                        android.content.pm.PackageManager.ApplicationInfoFlags.of(0),
                    )
                    .uid
            } catch (_: RuntimeException) {
                -1
            }
        systemUiUid = resolved
        return uid == resolved
    }

    /**
     * 「前台全屏 → 小窗」就地切换：`FlexibleWindowManagerService#switchFocusedTaskToZoom(Task)`。
     * 与 [ColorOsFreeformLauncher] 走的 `OplusZoomWindowManager.startZoomWindow` 区别在于：
     * 后者是一次**启动**（ActivityStarter、新建任务、起始窗口、OPEN 转场，转场结束前不可
     * 交互，约数百毫秒）；前者只是把已经在前台的全屏任务改成小窗形态，同一个窗口和
     * Surface 直接变形，所以点下去几乎立刻可见。
     *
     * 只在「目标包的全屏任务此刻就是焦点任务」时使用 —— 该方法的语义就是切换*聚焦*任务；
     * 可见小窗、迷你窗、贴边浮标、后台任务一律交回原有分支，保证行为可预期。
     * 方法不存在（ColorOS 15/16）或任一条件不满足时返回 false，调用方照常走原路径。
     */
    private fun switchFocusedFullscreenToZoom(
        tasks: List<Any>?,
        packageName: String,
        userId: Int = 0,
    ): Boolean {
        val service = flexibleWindowService() ?: return false
        // 系统正在播同一次切换动画时不插队：插了会被它自己判成状态冲突而丢弃。
        if (isAnimatingSwitchToZoom(service)) return false
        val task = findFocusedFullscreenTaskOf(tasks, packageName, userId) ?: return false
        return try {
            val method = OemReflection.requireMethod(service.javaClass, "switchFocusedTaskToZoom", 1)
            method.apply { isAccessible = true }
            method.invoke(service, task)
            true
        } catch (_: NoSuchMethodException) {
            false
        } catch (_: ReflectiveOperationException) {
            false
        } catch (_: RuntimeException) {
            false
        }
    }

    /**
     * 该包此刻「焦点 + 可见 + 铺满整屏」的任务；不满足任一条件返回 null。
     *
     * 全屏判据分两种：
     *   - `getFlexibleZoomState() == 0`：从没进过小窗的普通全屏任务；
     *   - `== 1` 但 bounds 铺满屏幕：进过小窗、之后最大化或重新以全屏拉起的任务 ——
     *     ROM 不会把这个字段清回 0，只按字段判会让这类应用永远切不动。
     * 迷你窗(2)、贴边(8) 与其它取值一律不接，交回原有分支。
     */
    private fun findFocusedFullscreenTaskOf(
        tasks: List<Any>?,
        packageName: String,
        userId: Int = 0,
    ): Any? {
        if (tasks == null) return null
        return tasks.firstOrNull { task ->
            if (packageOfTask(task) != packageName) return@firstOrNull false
            // 主应用与分身共用一个包名：用户对不上就不是同一颗应用。
            if (userIdOf(task) != userId) return@firstOrNull false
            if (!isTaskFocused(task) || !isTaskVisible(task)) return@firstOrNull false
            when (flexZoomStateOf(task)) {
                ColorOsFlexibleWindowState.FULLSCREEN -> !isFlexibleScenario(task)
                ColorOsFlexibleWindowState.ORDINARY -> fillsScreen(task)
                else -> false
            }
        }
    }

    /** 该任务的 bounds 是否铺满整屏（容许状态栏/导航条带来的少量差异）。 */
    private fun fillsScreen(task: Any): Boolean {
        val bounds = OemReflection.callNoArg(task, "getBounds") as? android.graphics.Rect ?: return false
        val screen = displaySizePx() ?: return false
        return bounds.width() >= screen.width() * FULLSCREEN_SIZE_RATIO &&
            bounds.height() >= screen.height() * FULLSCREEN_SIZE_RATIO
    }

    /** 默认显示屏的物理尺寸；取不到返回 null。 */
    private fun displaySizePx(): android.graphics.Rect? =
        try {
            val display = context.getSystemService(android.hardware.display.DisplayManager::class.java)
                ?.getDisplay(Display.DEFAULT_DISPLAY) ?: return null
            val mode = display.mode ?: return null
            android.graphics.Rect(0, 0, mode.physicalWidth, mode.physicalHeight)
        } catch (_: RuntimeException) {
            null
        }

    /** 系统正在播「切到小窗」的动画；方法缺失按「没有」处理。 */
    private fun isAnimatingSwitchToZoom(service: Any): Boolean =
        try {
            val method = OemReflection.requireMethod(service.javaClass, "isAnimatingSwitchToZoom", 0)
            method.apply { isAccessible = true }
            method.invoke(service) as? Boolean ?: false
        } catch (_: NoSuchMethodException) {
            false
        } catch (_: ReflectiveOperationException) {
            false
        } catch (_: RuntimeException) {
            false
        }

    /** 该任务此刻是不是焦点任务（Task#isFocused 是包内方法，要放开可访问性）。 */
    private fun isTaskFocused(task: Any): Boolean =
        try {
            val method = OemReflection.requireMethod(task.javaClass, "isFocused", 0)
            method.apply { isAccessible = true }
            method.invoke(task) as? Boolean ?: false
        } catch (_: NoSuchMethodException) {
            false
        } catch (_: ReflectiveOperationException) {
            false
        } catch (_: RuntimeException) {
            false
        }

    /** 系统浮标控制器实例；拿不到就当作没有贴边浮标。 */
    private fun floatHandleController(): Any? =
        try {
            val type = loader.loadClass(FLOAT_HANDLE_CONTROLLER_CLASS)
            type.getDeclaredMethod("getInstance").apply { isAccessible = true }.invoke(null)
        } catch (_: ReflectiveOperationException) {
            null
        } catch (_: RuntimeException) {
            null
        }

    /**
     * 该任务是否已经收成贴边浮标（在浮标列表里）。浮标控制器不可用时返回 null。
     *
     * 浮标态下窗口不可见、也不在浮动窗形态里，但它是同一个窗口，长按静音要继续保持。
     */
    private fun isFloatingTask(taskId: Int): Boolean? {
        val handleController = floatHandleController() ?: return null
        val method = OemReflection.requireMethod(handleController.javaClass, "isInFloatingList", 1)
        return try {
            method.invoke(handleController, taskId) as? Boolean
        } catch (_: ReflectiveOperationException) {
            null
        } catch (_: RuntimeException) {
            null
        }
    }

    /** 该包当前贴在屏幕边缘的浮标任务 id；没有浮标时返回 null。 */
    private fun ballTaskIdOf(tasks: List<Any>?, packageName: String): Int? {
        for (task in tasks.orEmpty()) {
            if (packageOfTask(task) != packageName) continue
            val id = taskIdOf(task)
            if (isFloatingTask(id) == true) return id
        }
        return null
    }

    /**
     * 复刻"手指点浮标"的那一次调用。
     *
     * 系统的调用点是 `FloatHandleController.startActivityByFloatInfo(FloatHandleInfo, String)`，
     * 传的就是浮标自己的 FloatHandleInfo 和原因串 "onSingleTapUp"。用同一个入口，展开动画、
     * 状态机、窗口恢复全部和手动点击一致，不依赖本模块对 AMS 状态的假设。
     */
    private fun openBallTask(taskId: Int): Boolean =
        try {
            val handleController = floatHandleController() ?: return false
            val info =
                OemReflection.requireMethod(handleController.javaClass, "getFloatHandleInfo", 1)
                    .invoke(handleController, taskId) ?: return false
            OemReflection.requireMethod(handleController.javaClass, "startActivityByFloatInfo", 2)
                .invoke(handleController, info, BALL_OPEN_REASON)
            true
        } catch (_: ReflectiveOperationException) {
            false
        } catch (_: RuntimeException) {
            false
        }

    /** 把该包的可见任务提到前台。 */
    private fun bringWindowToFront(packageName: String): Boolean {        val tasks = tasksOfFocusedDisplay() ?: return false
        val task = tasks.firstOrNull { packageOfTask(it) == packageName && isTaskVisible(it) }
            ?: return false
        return try {
            val moveToFront = OemReflection.requireMethod(task.javaClass, "moveToFront", 1)
            val atms = OemReflection.readField(windowController, "mAtms")
            val lock = atms?.javaClass?.getMethod("getGlobalLock")?.invoke(atms)
            val action = Runnable { moveToFront.invoke(task, FRONT_REASON) }
            if (lock != null) synchronized(lock) { action.run() } else action.run()
            debug("SYSTEM_LAUNCH_FRONT_EXISTING_" + packageName + "_n" + tasks.size)
            true
        } catch (_: ReflectiveOperationException) {
            false
        } catch (_: RuntimeException) {
            false
        }
    }

    /**
     * 和"手指点迷你窗/浮标"完全相同的一次调用。
     *
     * FlexibleTaskCaptionView.onSingleTapConfirmed 在全局锁内执行：
     *     原厂调用 mFlexibleTaskController.switchState(mTask, 1, "onSingleTapConfirmed")
     * 这里复刻它：同一个方法、同一个目标状态（1 = 普通浮动窗）。
     */
    private fun switchTaskToDefault(task: Any): Boolean =
        switchTaskState(task, DEFAULT_SWITCH_STATE, RESTORE_REASON)

    /**
     * 把已经在屏幕上的小窗切成迷你窗。
     *
     * 用户看到的那条路径是"在小窗底部的横条上快速上滑"，内部同样是
     * `switchState(task, 状态, 原因)`；这里传 2（小窗的迷你态，与
     * `getFlexibleZoomState()` 的 MINI=2 一致）。
     */
    private fun switchTaskToMini(task: Any): Boolean =
        switchTaskState(task, MINI_SWITCH_STATE, MINI_REASON)

    /**
     * 气泡点开新小窗、但窗口数量已满时调用：把最旧的一个普通小窗退成迷你窗。
     *
     * 迷你窗不占「小窗数量」额度，旧窗口因此得以保留，新窗口也能正常开成小窗；
     * 用户之后点它的通知气泡还是能回到原样。返回是否真的切换成功。
     */
    internal fun demoteOldestOrdinaryToMini(
        excludedPackage: String? = null,
        excludedUserId: Int = -1,
    ): Boolean {
        val tasks = tasksOfFocusedDisplay() ?: return false
        val ordinary = tasks.filter {
            isTaskVisible(it) && flexZoomStateOf(it) == ColorOsFlexibleWindowState.ORDINARY
        }
        // 没到数量上限就不动：新窗口本来就能正常打开。
        if (!lastSettings.zoomInteractionActive) return false
        if (ordinary.size < lastSettings.zoomMaxWindowCountEffective) return false
        // 气泡所属「实例」自己已经有普通小窗：这次是前置它，不是新开，不能把它缩小。
        // 主应用与分身共用包名，必须连用户一起比，否则会把另一个微信实例的窗口留下。
        val target = ordinary
            .filter { task ->
                val sameInstance = !excludedPackage.isNullOrEmpty() &&
                    packageOfTask(task) == excludedPackage &&
                    taskUserIdOf(task) == excludedUserId
                !sameInstance
            }
            .minByOrNull { taskIdOf(it) } ?: return false
        val switched = switchTaskToMini(target)
        if (switched) {
            BubbleDemotionGuard.arm(taskIdOf(target), excludedPackage)
            logger(Log.INFO, "SYSTEM_BUBBLE_DEMOTE_MINI", null)
        }
        return switched
    }

    /**
     * 在系统全局锁内调用 `FlexibleTaskController#switchState(task, state, reason)`。
     *
     * 系统自己是从 `FlexibleTaskCaptionView` 的点击回调里、持锁状态下调这个方法；
     * 不持锁直接调用会与窗口状态机冲突，表现为切换被丢弃或状态错乱。
     */
    private fun switchTaskState(task: Any, state: Int, reason: String): Boolean =
        try {
            val method = OemReflection.requireMethod(windowController.javaClass, "switchState", 3)
            method.apply { isAccessible = true }
            val atms = OemReflection.readField(windowController, "mAtms")
            val lock = runCatching {
                atms?.javaClass?.getMethod("getGlobalLock")?.invoke(atms)
            }.getOrNull()
            val action = Runnable {
                runCatching { method.invoke(windowController, task, state, reason) }
                    .onFailure {
                        logger(Log.WARN, "SYSTEM_SWITCH_STATE_FAILED_" + it.javaClass.simpleName, it)
                    }
            }
            if (lock != null) synchronized(lock) { action.run() } else action.run()
            true
        } catch (_: ReflectiveOperationException) {
            false
        } catch (_: RuntimeException) {
            false
        }

    /** 该包里处于"可见普通小窗"形态的任务；不是小窗时返回 null。 */
    private fun visibleOrdinaryZoomTaskOf(tasks: List<Any>?, packageName: String): Any? {
        if (tasks == null) return null
        return tasks.firstOrNull { task ->
            packageOfTask(task) == packageName &&
                isTaskVisible(task) &&
                flexZoomStateOf(task) == ColorOsFlexibleWindowState.ORDINARY
        }
    }

    /** 该包里处于迷你窗(2)或浮标 ready(8)状态、点一下就恢复为小窗的任务。 */
    private fun restorableWindowsOf(tasks: List<Any>?, packageName: String): List<Any> {
        if (tasks == null) return emptyList()
        return tasks.filter { task ->
            if (packageOfTask(task) != packageName) return@filter false
            val state = flexZoomStateOf(task)
            state == MINI_ZOOM_STATE || state == READY_ZOOM_STATE
        }
    }

    /** 任务所属用户（主用户 0 / 分身 999…）；读不到返回 -1。 */
    private fun taskUserIdOf(task: Any): Int =
        try {
            (OemReflection.call(task, "getUserId") as? Int) ?: -1
        } catch (_: RuntimeException) {
            -1
        }

    /** 任务编号，仅用于诊断与排序兜底。 */
    private fun taskIdOf(task: Any): Int =
        try {
            val field = OemReflection.readField(task, "mTaskId") ?: return -1
            field as? Int ?: -1
        } catch (_: RuntimeException) {
            -1
        }

    /** 焦点显示内容下的全部任务；取不到返回 null。 */
    private fun tasksOfFocusedDisplay(): List<Any>? =
        try {
            val atms = OemReflection.readField(windowController, "mAtms") ?: return null
            val root = OemReflection.readField(atms, "mRootWindowContainer") ?: return null
            val display = OemReflection.requireMethod(root.javaClass, "getTopFocusedDisplayContent", 0).invoke(root)
                ?: return null
            val collected = ArrayList<Any>(8)
            collectTasks(display, collected, 0)
            collected
        } catch (_: ReflectiveOperationException) {
            null
        } catch (_: RuntimeException) {
            null
        }

    /**
     * 容器树里收集 Task。实际层级有 8 层左右（ROOT → Display → 若干 DisplayArea →
     * TaskDisplayArea → Task），按 4 层截断时一个任务都爬不到。这里只沿
     * DisplayArea / DisplayContent 下钻，跳过窗口节点。
     */
    private fun collectTasks(container: Any, out: MutableList<Any>, depth: Int) {
        if (depth > MAX_TASK_WALK_DEPTH) return
        val self = OemReflection.requireMethod(container.javaClass, "asTask", 0).invoke(container)
        if (self != null) {
            out.add(self)
            return
        }
        val typeName = container.javaClass.name
        if (!typeName.contains("DisplayArea") &&
            !typeName.contains("DisplayContent") &&
            !typeName.contains("RootWindowContainer")
        ) {
            return
        }
        val count = OemReflection.requireMethod(container.javaClass, "getChildCount", 0).invoke(container) as? Int ?: 0
        if (count <= 0) return
        val childAt = OemReflection.requireMethod(container.javaClass, "getChildAt", 1)
        for (index in 0 until count) {
            val child = childAt.invoke(container, index) ?: continue
            collectTasks(child, out, depth + 1)
        }
    }

    /** 任务此刻是否在屏幕上可见。 */
    private fun isTaskVisible(task: Any): Boolean =
        try {
            OemReflection.requireMethod(task.javaClass, "isVisible", 0).invoke(task) as? Boolean ?: false
        } catch (_: ReflectiveOperationException) {
            false
        } catch (_: RuntimeException) {
            false
        }

    /**
     * 任务所属包。
     *
     * 依次尝试 baseIntent 的组件、realActivity、顶层/根 Activity 的 packageName：
     * 被收成浮标的任务前两者可能为空，只认 baseIntent 会导致匹配不到、判定整体失效。
     */
    private fun packageOfTask(task: Any): String? {
        runCatching {
            val intent = OemReflection.requireMethod(task.javaClass, "getBaseIntent", 0).invoke(task) as? android.content.Intent
            intent?.component?.packageName
        }.getOrNull()?.let { return it }
        runCatching {
            (OemReflection.requireMethod(task.javaClass, "getRealActivity", 0).invoke(task)
                as? android.content.ComponentName)?.packageName
        }.getOrNull()?.let { return it }
        listOf("topRunningActivity", "getRootActivity", "getTopNonFinishingActivity").forEach { name ->
            runCatching {
                val activity = OemReflection.requireMethod(task.javaClass, name, 0).invoke(task) ?: return@runCatching null
                OemReflection.readField(activity, "packageName") as? String
            }.getOrNull()?.let { return it }
        }
        return null
    }

    private fun readWindowManagerService(): Any {
        val atms = OemReflection.readField(windowController, "mAtms") ?: throw NoSuchFieldException("mAtms")
        return OemReflection.readField(atms, "mWindowManager") ?: throw NoSuchFieldException("mWindowManager")
    }



    private data class QueuedPointerEvent(val event: MotionEvent, val generation: Long, val stream: Long)

    private fun logPointerRemovalFailure(throwable: Throwable) {
        logger(Log.WARN, "SYSTEM_POINTER_LISTENER_REMOVE_FAILED", throwable)
    }

    private companion object {
        val PACKAGE_ACTIONS = arrayOf(
            Intent.ACTION_PACKAGE_ADDED,
            Intent.ACTION_PACKAGE_CHANGED,
            Intent.ACTION_PACKAGE_REMOVED,
            Intent.ACTION_PACKAGE_REPLACED,
        )

        const val CATALOG_THREAD_NAME = "Free-Catalog"

        /** 桌面返回手势 / 桌面手势：起手必须在前台应用为桌面之一。 */
        val LAUNCHER_PACKAGES = setOf(KnownPackages.LAUNCHER, KnownPackages.LAUNCHER3, KnownPackages.OPLUS_LAUNCHER)

        /** 桌面手势 / 桌面返回手势的角区禁区倍数：底角热区半径 × 这个值。 */
        const val CORNER_BLOCK_MARGIN = 1.6f

        /** 恢复原因串：与系统点击用的 "onSingleTapConfirmed" 区分，便于在系统日志里识别。 */
        const val RESTORE_REASON = "freeFanRestore"

        /** switchState 的目标状态：1 = 普通小窗，2 = 迷你窗。 */
        const val DEFAULT_SWITCH_STATE = 1
        const val MINI_SWITCH_STATE = 2

        /** 菜单点已开的小窗 → 切成迷你窗时用的原因串。 */
        const val MINI_REASON = "freeFanMini"

        const val FLOAT_HANDLE_CONTROLLER_CLASS =
            OemClasses.FLOAT_HANDLE_CONTROLLER

        /** 系统输入法服务与 LocalServices：取真实实例读 IME 窗口可见状态。 */
        const val INPUT_METHOD_SERVICE_CLASS =
            "com.android.server.inputmethod.InputMethodManagerService"
        const val LOCAL_SERVICES_CLASS = "com.android.server.LocalServices"

        /** InputMethodManager.IME_VISIBLE：mImeWindowVis 的最低位。 */
        const val IME_VISIBLE_BIT = 1

        /** 与 FloatHandleView.REASON_START_FREEFORM_ONSINGLE_TAPUP 一致。 */
        const val BALL_OPEN_REASON = "onSingleTapUp"

        /** 侧滑手势触发后的形态切换重试：转场未结束时第一次可能切不动。 */
        const val PREDICTIVE_BACK_RETRY_MAX = 2
        const val PREDICTIVE_BACK_RETRY_DELAY_MS = 160L

        /** getFlexibleZoomState()：2 = 迷你窗，8 = ready（贴边悬挂）。 */
        const val MINI_ZOOM_STATE = ColorOsFlexibleWindowState.MINI
        const val READY_ZOOM_STATE = ColorOsFlexibleWindowState.READY

        /**
         * 判定任务「铺满整屏」的阈值。
         *
         * 小窗的最大尺寸约屏宽 100%、屏高 80%，
         * 与真正的全屏（1272×2800）在高度上差得很明显，90% 足够区分两侧。
         */
        const val FULLSCREEN_SIZE_RATIO = 0.9f



        const val MONITOR_NAME = "free-corner"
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

        /**
         * upward / inward 超过这个比值就按「垂直上滑」处理，这一帧不抢流。
         *
         * 必须与 CornerGestureEngine 的 VERTICAL_UPWARD_RATIO（3f）一致：
         * 抢流侧若更严（例如 2.5）会出现「UI 认为仍是角区手势、抢流已经放弃」的窄带，
         * 落在窄带里的手势全程留给应用。
         */
        const val VERTICAL_ABORT_RATIO = 3f


        /**
         * 抢流的最小位移（像素）。
         *
         * 只用来挡手指按住时的轻微抖动；不能按 touchSlop（8dp≈28px）来算——
         * 页面横向滚动按位移累加，多收到一帧 MOVE 就会先滚一段再被抢回来，
         * 那一段就是用户看到的左右横移。
         */
        const val PILFER_MIN_MOVE_PX = 6f
        /** 读不到系统导航栏高度时的兜底值（dp）。 */
        const val BOTTOM_GESTURE_INSET_DP = 40f

        /** 预热浮层的最长存活时间：超时没等到键盘就撤掉，不留空窗口。 */
        const val OVERLAY_PREWARM_LIFETIME_MS = 400L

        /** 命中范围预览的无消息超时：设置页停止拖动后兜底收起浮层。 */
        const val RADIAL_PREVIEW_TIMEOUT_MS = 5_000L
        // 窗口层级取值：APPLICATION_OVERLAY=111000，INPUT_METHOD=131000。
        // 用 APPLICATION_OVERLAY 时键盘一弹出就盖住菜单，故选输入法对话框层（141000），
        // 只压在键盘之上，仍低于状态栏等更高层系统窗口。被系统拒绝时回落到 APPLICATION_OVERLAY。
        /**
         * 输入法对话框层的窗口类型：压在其它窗口与键盘之上。
         *
         * 只在输入法真的可见时使用（见 [overlayTypeForCurrentIme]）：键盘退场期间这一层
         * 会随之隐藏，浮层出现「已绘制但不可见」的空窗期。
         *
         * 呼出时"画面向屏幕内滑一下又滑回去"是窗口自身的进入动画，不是 IME 区域变化，
         * 由 [createOverlayParams] 里的 windowAnimations = 0 关闭，与这个类型无关。
         */
        const val OVERLAY_WINDOW_TYPE = WindowManager.LayoutParams.TYPE_INPUT_METHOD_DIALOG
        const val FALLBACK_OVERLAY_TYPE = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY

        /** `WindowManager.LayoutParams.FLAG_BLUR_BEHIND`；隐藏常量，值为 0x4。 */
        const val FLAG_BLUR_BEHIND = 0x00000004

        /** [createOverlayParams] 的「不挂模糊」取值：>= 0 表示要挂，0 表示先挂标记但不给半径。 */
        const val NO_OVERLAY_BLUR = -1

        /**
         * 选中目标后模糊淡出的时长。
         *
         * 比缩回动画（500ms）短：应用是并行启动的，小窗出现后不该长时间蒙着一层糊。
         * 200ms 既消除了「啪一下」，又不会盖住已经起来的窗口。
         */
        const val COMMIT_BLUR_FADE_MILLIS = 200L
        const val OVERLAY_FAILURE_LOG_INTERVAL_MS = 10_000L

        /** 浮层窗口申请的刷新率：165Hz 屏上直接跑满，其它屏由系统取最接近的一档。 */
        const val PREFERRED_REFRESH_RATE = 165f

        /** 浮层最小可见时长：短于该值的「呼出即收起」会造成一次画面闪烁。 */


        /** 最近任务校验的最小间隔。 */
        const val RECENTS_CHECK_INTERVAL_MS = 2_000L

        /** 推给侧边栏的最近任务条数。 */
        const val RECENT_TASKS_LIMIT = 16


        /** 任务树下钻深度：DisplayContent 下还套着 5 层以上 DisplayArea。 */
        const val MAX_TASK_WALK_DEPTH = 12

        /** 前置已有窗口时写进系统日志的原因串。 */
        const val FRONT_REASON = "FreeFan"

        val CRITICAL_PACKAGES =
            setOf(
                KnownPackages.SYSTEM_UI,
                "com.android.permissionwindowController",
                "com.google.android.permissionwindowController",
                "com.android.packageinstaller",
            )
    }
}