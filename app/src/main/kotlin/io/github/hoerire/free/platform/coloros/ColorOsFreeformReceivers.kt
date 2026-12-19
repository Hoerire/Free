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
