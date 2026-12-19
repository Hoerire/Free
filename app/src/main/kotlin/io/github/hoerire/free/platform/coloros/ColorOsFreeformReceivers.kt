// ColorOS 自由窗 system_server 广播接收、发起方校验与任务读取。
package io.github.hoerire.free.platform.coloros

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.util.Log
import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.config.SettingsBridge
import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.config.PinnedTargetCodec
import io.github.hoerire.free.runtime.ProcessConfiguration
import io.github.hoerire.free.logic.FreeformSenderGate
import io.github.hoerire.free.config.KnownPackages
import io.github.hoerire.free.logic.FreeformTaskForm
import io.github.hoerire.free.logic.FreeformTaskFormPolicy
import android.view.Display
import io.github.hoerire.free.logic.WindowForm
import io.github.hoerire.free.runtime.OemReflection

/**
 * system_server 侧的广播接收器：校验发起方、解析载荷，再把动作转交协调器。
 *
 * 接收器只做来源校验与参数转发，不写业务判断；协调器与 system_server 同生共死，注册只做一遍。
 *
 * @param senders 发起方 uid 校验。
 * @param currentSettings 协调器的设置快照；每次读取都取最新值。
 * @param onPackageChanged 应用增删改：目录与侧边栏条目需要刷新。
 * @param onPredictiveBackAction 返回手势动作：打开「更多」面板或切换焦点应用形态。
 * @param onPanelSwitchZoom 「更多」面板点中当前前台应用，原地切成小窗；在主线程调用。
 * @param onRadialPreview 设置页拖动「命中范围」时的实时预览；在主线程调用。
 * @param onRadialPreviewEnd 命中范围预览结束；在主线程调用。
 *
 * 后三个回调由接收器经主线程 Handler 投递后调用，调用方不再重复投递：窗口与任务操作都要求在主线程执行。
 */
internal class ColorOsFreeformReceivers(
    private val context: Context,
    private val handler: Handler,
    private val logger: (priority: Int, code: String, throwable: Throwable?) -> Unit,
    private val debug: (String) -> Unit,
    private val configuration: ProcessConfiguration,
    private val sidebar: ColorOsSidebarClient,
    private val senders: ColorOsFreeformSenderCheck,
    private val currentSettings: () -> ModuleSettingsSnapshot,
    private val onPackageChanged: () -> Unit,
    private val onPredictiveBackAction: (action: String, sideLeft: Boolean, x: Float, y: Float) -> Unit,
    private val onPanelSwitchZoom: (packageName: String, userId: Int) -> Unit,
    private val onRadialPreview: (hitRangeDp: Int) -> Unit,
    private val onRadialPreviewEnd: () -> Unit,
) {
    private val packageReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                onPackageChanged()
            }
        }

    private val pinnedTargetsReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action != ModulePreferences.ACTION_PINNED_TARGETS_CHANGED) return
                if (sentFromUid != senders.moduleUid()) return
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
     * 输入监视器识别（见 [ColorOsFreeformDesktopGestures.handleDesktopBackSwipe]），命中后调用同一个动作入口。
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
                if (!senders.isPredictiveBackSender(sentFromUid)) {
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
                    onPredictiveBackAction(action, sideLeft, x, y)
                } else {
                    debug("SYSTEM_PREDICTIVE_BACK_RECV")
                    onPredictiveBackAction(action, true, 0f, 0f)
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
                if (!senders.isSidebarSender(sentFromUid)) {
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
                    if (!senders.isSidebarSender(sentFromUid)) {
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
                if (!senders.isSidebarSender(sentFromUid)) {
                    logger(Log.WARN, "SYSTEM_PANEL_ZOOM_FOREIGN_SENDER_" + sentFromUid, null)
                    return
                }
                val packageName =
                    intent.getStringExtra(ModulePreferences.EXTRA_PANEL_SWITCH_ZOOM_PACKAGE)
                        ?: return
                // 分身与主应用包名相同：必须连用户一起校验，不得将另一个实例切成小窗。
                val userId =
                    intent.getIntExtra(ModulePreferences.EXTRA_PANEL_SWITCH_ZOOM_USER, 0)
                handler.post { onPanelSwitchZoom(packageName, userId) }
            }
        }

    /**
     * 设置页拖动「命中范围」时的实时预览通道。
     *
     * 预览只做视觉：窗口仍是 [ColorOsFreeformOverlayWindow.createOverlayParams] 的 FLAG_NOT_TOUCHABLE 绘制窗，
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
                if (sentFromUid != senders.moduleUid()) return
                if (action == ModulePreferences.ACTION_RADIAL_PREVIEW_END) {
                    handler.post { onRadialPreviewEnd() }
                    return
                }
                val hitRangeDp =
                    intent.getIntExtra(
                        ModulePreferences.EXTRA_RADIAL_HIT_RANGE_DP,
                        currentSettings().radialHitRangeDp,
                    )
                handler.post { onRadialPreview(hitRangeDp) }
            }
        }

    internal fun registerPackageObserver() {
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

    internal fun registerPinnedTargetsObserver() {
        val filter = IntentFilter(ModulePreferences.ACTION_PINNED_TARGETS_CHANGED)
        try {
            context.registerReceiver(pinnedTargetsReceiver, filter, Context.RECEIVER_EXPORTED)
        } catch (caught: RuntimeException) {
            logger(Log.WARN, "PINNED_TARGETS_OBSERVER_UNAVAILABLE", caught)
        }
    }

    /** 工具区统一启动转发通道（侧边栏进程 → system_server）。 */
    internal fun registerToolLaunchObserver() {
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
    internal fun registerPredictiveBackObserver() {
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
    internal fun registerRadialPreviewObserver() {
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

    private companion object {
        val PACKAGE_ACTIONS = arrayOf(
            Intent.ACTION_PACKAGE_ADDED,
            Intent.ACTION_PACKAGE_CHANGED,
            Intent.ACTION_PACKAGE_REMOVED,
            Intent.ACTION_PACKAGE_REPLACED,
        )
    }
}

/**
 * 广播发起方校验：system_server 里的入口只接受可信进程发来的动作。
 *
 * 可信发起方为系统进程、模块自身与对应的目标应用（侧边栏进程或 SystemUI）。
 * 判定在 logic/FreeformWindowRules.kt，这里负责解析并缓存目标应用的 uid。
 */
internal class ColorOsFreeformSenderCheck(
    private val context: Context,
) {
    @Volatile
    internal var sidebarUid = -2

    @Volatile
    internal var systemUiUid = -2

    internal fun isSidebarSender(uid: Int): Boolean {
        val trusted =
            FreeformSenderGate.isTrusted(
                uid = uid,
                systemUid = android.os.Process.SYSTEM_UID,
                moduleUid = { moduleUid() },
                cachedTargetUid = sidebarUid,
            )
        if (trusted != null) return trusted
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

    /** 侧滑手势的发起方只认 SystemUI、系统进程与模块自身。 */
    internal fun isPredictiveBackSender(uid: Int): Boolean {
        val trusted =
            FreeformSenderGate.isTrusted(
                uid = uid,
                systemUid = android.os.Process.SYSTEM_UID,
                moduleUid = { moduleUid() },
                cachedTargetUid = systemUiUid,
            )
        if (trusted != null) return trusted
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

    internal fun moduleUid(): Int {
        val manager = context.packageManager
        val flags = android.content.pm.PackageManager.ApplicationInfoFlags.of(0)
        return try {
            manager.getApplicationInfo(SidebarEntryProtocol.MODULE_PACKAGE, flags).uid
        } catch (_: RuntimeException) {
            -1
        }
    }
}

/**
 * 任务状态读取：取宿主任务树里的任务，并读出单个任务的包名、用户、可见性与小窗形态。
 *
 * 只读宿主状态，不做判断；形态判断在 logic/FreeformWindowRules.kt。
 * 反射取不到值时返回 null、false 或 -1，由调用方决定降级方式。
 *
 * @param windowController 宿主的小窗控制器；任务树与浮动场景判据都从它取。
 */
internal class ColorOsFreeformTaskReader(
    private val context: Context,
    private val windowController: Any,
) {
    /** 主用户之外的每个用户占用一段 uid 区间（UserHandle.PER_USER_RANGE）。 */
    private val perUserOffset = 100_000

    /** 从 Task 上取顶层 ActivityRecord 的入口，按可靠性排序。 */
    private val activityOfTask =
        listOf("getTopActivity", "getRootActivity", "topRunningActivity", "getTopNonFinishingActivity")

    /**
     * 任务所属用户：分身任务在独立用户下，包名与主应用相同。
     *
     * WM 的 Task 没有公开的 userId 字段（那是 TaskInfo 的），只读 `userId` 会一直拿到 0，
     * 于是分身被当成主用户：主应用全屏时能认出分身（用户来自面板条目 key），
     * 分身全屏时点主应用却会把分身切成小窗。这里按 Task → ActivityRecord 的顺序找。
     */
    internal fun userIdOf(task: Any): Int {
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

    /**
     * 该包此刻在屏幕上的状态，供 FanLaunchPolicy 判断。
     *
     * 三种已有窗口都不该再新建小窗：
     *   - 可见（全屏或小窗）   → 前置即可，等同不作处理
     *   - 不可见但属于浮动场景（迷你窗 / 贴边挂起） → 前置即可恢复为正常小窗
     * 只有"后台的普通全屏任务"才走正常的小窗启动。
     */

    /** 窗口树快照：一次手势只取一份，后续所有判定复用，避免每点一次遍历 4 遍。 */
    internal fun taskSnapshot(): List<Any>? = tasksOfFocusedDisplay()

    internal fun windowFormOf(packageName: String): WindowForm = windowFormOf(taskSnapshot(), packageName)

    /**
     * 单个任务的形态判定输入；可见性、浮动场景与 zoom 状态都取自宿主。
     *
     * 三项读取经 lambda 传入、按判定顺序求值：窗口形态靠 zoom 状态即可定论时，
     * 可见性与浮动场景不会被读取。
     */
    internal fun formOf(task: Any): FreeformTaskForm =
        FreeformTaskForm(
            readZoomState = { flexZoomStateOf(task) },
            readVisible = { isTaskVisible(task) },
            readFlexibleScenario = { isFlexibleScenario(task) },
        )

    internal fun windowFormOf(tasks: List<Any>?, packageName: String): WindowForm =
        FreeformTaskFormPolicy.windowForm(
            tasks?.filter { packageOfTask(it) == packageName }?.map(::formOf),
        )

    /** task.getWrapper().getExtImpl().getFlexibleZoomState()；判据与窗口手势共用一份。 */
    internal fun flexZoomStateOf(task: Any): Int = ColorOsFlexibleWindowState.zoomStateOf(task)

    /** 系统的判据：该任务是否属于浮动窗口场景（带标题的小窗、迷你窗、贴边挂起都算）。 */
    internal fun isFlexibleScenario(task: Any): Boolean =
        try {
            val method = OemReflection.requireMethod(windowController.javaClass, "isTaskInFlexibleScenario", 1)
            method?.apply { isAccessible = true }
            method?.invoke(windowController, task) as? Boolean ?: false
        } catch (_: ReflectiveOperationException) {
            false
        } catch (_: RuntimeException) {
            false
        }

    /** 该任务此刻是不是焦点任务（Task#isFocused 是包内方法，要放开可访问性）。 */
    internal fun isTaskFocused(task: Any): Boolean =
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

    /** 任务所属用户（主用户 0 / 分身 999…）；读不到返回 -1。 */
    internal fun taskUserIdOf(task: Any): Int =
        try {
            (OemReflection.call(task, "getUserId") as? Int) ?: -1
        } catch (_: RuntimeException) {
            -1
        }

    /** 任务编号，仅用于诊断与排序兜底。 */
    internal fun taskIdOf(task: Any): Int =
        try {
            val field = OemReflection.readField(task, "mTaskId") ?: return -1
            field as? Int ?: -1
        } catch (_: RuntimeException) {
            -1
        }

    /** 焦点显示内容下的全部任务；取不到返回 null。 */
    internal fun tasksOfFocusedDisplay(): List<Any>? =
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
    internal fun collectTasks(container: Any, out: MutableList<Any>, depth: Int) {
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
    internal fun isTaskVisible(task: Any): Boolean =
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
     * 被收成贴边浮标的任务前两者可能为空，只认 baseIntent 会导致匹配不到、判定整体失效。
     */
    internal fun packageOfTask(task: Any): String? {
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

    /**
     * 该包此刻「焦点 + 可见 + 铺满整屏」的任务；不满足任一条件返回 null。
     *
     * 全屏判据分两种：
     *   - `getFlexibleZoomState() == 0`：从没进过小窗的普通全屏任务；
     *   - `== 1` 但 bounds 铺满屏幕：进过小窗、之后最大化或重新以全屏拉起的任务 ——
     *     ROM 不会把这个字段清回 0，只按字段判会让这类应用永远切不动。
     * 迷你窗(2)、贴边(8) 与其它取值一律不接，交回原有分支。
     */
    internal fun findFocusedFullscreenTaskOf(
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
            FreeformTaskFormPolicy.isFullscreenForm(
                zoomState = flexZoomStateOf(task),
                flexibleScenario = { isFlexibleScenario(task) },
                fillsScreen = { fillsScreen(task) },
            )
        }
    }

    /** 该任务的 bounds 是否铺满整屏；阈值见 [FreeformTaskFormPolicy.fillsScreen]。 */
    internal fun fillsScreen(task: Any): Boolean {
        val bounds = OemReflection.callNoArg(task, "getBounds") as? android.graphics.Rect ?: return false
        val screen = displaySizePx() ?: return false
        return FreeformTaskFormPolicy.fillsScreen(
            boundsWidthPx = bounds.width(),
            boundsHeightPx = bounds.height(),
            screenWidthPx = screen.width(),
            screenHeightPx = screen.height(),
        )
    }

    /** 默认显示屏的物理尺寸；取不到返回 null。 */
    internal fun displaySizePx(): android.graphics.Rect? =
        try {
            val display = context.getSystemService(android.hardware.display.DisplayManager::class.java)
                ?.getDisplay(Display.DEFAULT_DISPLAY) ?: return null
            val mode = display.mode ?: return null
            android.graphics.Rect(0, 0, mode.physicalWidth, mode.physicalHeight)
        } catch (_: RuntimeException) {
            null
        }

    /** 该包里处于"可见普通小窗"形态的任务；不是小窗时返回 null。 */
    internal fun visibleOrdinaryZoomTaskOf(tasks: List<Any>?, packageName: String): Any? {
        if (tasks == null) return null
        return tasks.firstOrNull { task ->
            packageOfTask(task) == packageName &&
                FreeformTaskFormPolicy.isOrdinaryZoomWindow(isTaskVisible(task), flexZoomStateOf(task))
        }
    }

    /** 该包里处于迷你窗或贴边悬挂状态、点一下就恢复为小窗的任务。 */
    internal fun restorableWindowsOf(tasks: List<Any>?, packageName: String): List<Any> {
        if (tasks == null) return emptyList()
        return tasks.filter { task ->
            packageOfTask(task) == packageName &&
                FreeformTaskFormPolicy.isRestorable(flexZoomStateOf(task))
        }
    }

    private companion object {
        /** 任务树下钻深度：DisplayContent 下还套着 5 层以上 DisplayArea。 */
        const val MAX_TASK_WALK_DEPTH = 12
    }
}
