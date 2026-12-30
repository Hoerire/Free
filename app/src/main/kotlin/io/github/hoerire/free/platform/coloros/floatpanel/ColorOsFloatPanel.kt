package io.github.hoerire.free.platform.coloros.floatpanel

import android.annotation.SuppressLint
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.KeyguardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.os.UserHandle
import android.text.TextUtils
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.ViewOutlineProvider
import android.view.ViewTreeObserver
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import io.github.hoerire.free.hook.system.TaskCloseGuard
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.logic.radial.FreeformZoomState
import io.github.hoerire.free.logic.window.FloatPanelBackgroundPolicy
import io.github.hoerire.free.logic.window.FloatPanelBlurRegion
import io.github.hoerire.free.logic.window.FloatPanelBlurRegionRules
import io.github.hoerire.free.logic.window.FloatPanelCard
import io.github.hoerire.free.logic.window.FloatPanelClearedPolicy
import io.github.hoerire.free.logic.window.FloatPanelClosePolicy
import io.github.hoerire.free.logic.window.FloatPanelEdgeBounds
import io.github.hoerire.free.logic.window.FloatPanelEdgeLayout
import io.github.hoerire.free.logic.window.FloatPanelEdgeRadii
import io.github.hoerire.free.logic.window.FloatPanelGate
import io.github.hoerire.free.logic.window.FloatPanelLifecycleRules
import io.github.hoerire.free.logic.window.FloatPanelLiveRules
import io.github.hoerire.free.logic.window.FloatPanelMaterialRules
import io.github.hoerire.free.logic.window.FloatPanelMotionFrame
import io.github.hoerire.free.logic.window.FloatPanelMotionRules
import io.github.hoerire.free.logic.window.FloatPanelRules
import io.github.hoerire.free.logic.window.FloatPanelStyleRules
import io.github.hoerire.free.logic.window.FloatPanelSwitchPolicy
import io.github.hoerire.free.logic.window.FloatHandleOpenRules
import io.github.hoerire.free.logic.window.GestureBarRules
import io.github.hoerire.free.platform.coloros.core.ColorOsPlatform
import io.github.hoerire.free.platform.coloros.freeform.ColorOsFreeformEnvironmentGate
import io.github.hoerire.free.platform.coloros.freeform.ColorOsFreeformRuntime
import io.github.hoerire.free.platform.coloros.freeform.ColorOsFreeformTaskReader
import io.github.hoerire.free.platform.coloros.freeform.ColorOsFreeformWindowActions
import io.github.hoerire.free.runtime.ModuleEnvironmentState
import io.github.hoerire.free.runtime.OemClasses
import io.github.hoerire.free.runtime.OemReflection
import io.github.hoerire.free.runtime.ProcessConfiguration
import io.github.hoerire.free.window.radial.SystemMotion
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import java.util.Random
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.math.roundToInt

/**
 * 浮标收纳（LivelyOS 灵动窗口轻量收纳面板）的 system_server 侧实现。
 *
 * 产品定位：后台挂机时能看见实时画面、随时切换应用回前台；面板只负责收纳管理后台应用，
 * 轻量、不干扰桌面/输入法/前台应用/系统浮标。
 *
 * 组成：
 * - [FloatPanelRuntime]：进程内单例入口；钩子与协调器只经它交互。
 * - [FloatPanelCoordinator]：状态机（主线程 Handler）、浮标/保活/任务数据源、卡片规划、
 *   锁屏息屏/旋转/排除列表收起、与底角菜单/更多面板互斥、打开/关闭/清除动作；
 * - [FloatPanelWindow]：模块自有 overlay 窗口（标题 `FreeFloatPanel`），仅覆盖面板 bounds、
 *   不可聚焦非模态、面板外触摸透传并自动收起；
 * - [FloatPanelView]：系统风格的自绘 Android View（固定高度纵向滚动卡片列表、
 *   三点菜单、清除、空态）；
 * - [FloatPanelVisual] / [FloatPanelText] / [FloatPanelColors]：资源与局部样式常量。
 *
 * 数据与预览：卡片候选来自 FloatHandleController.getFloatHandleInfoList()（主来源）、
 * FloatKeepAliveState.floatingKeptRecords()（保活来源）与焦点显示任务树中不可见的浮动任务；
 * 经 [FloatPanelRules.plan] 筛选/去重/排序/截断。实时能力由 floatPanelLiveActive（需同时开启后台管理与
 * 后台挂机，不再有实时画面用户开关或张数限制）与 [FloatPanelLiveSupport.isLiveSupported]（ColorOS 17+ 且
 * 镜像/抓帧 API 可用）判定：能力可用时每张 liveAllowed 卡片（含屏内/前台/自由浮窗任务与后台/贴边/挂机任务）
 * 都进入 plan.liveCards 并持续实时刷新；后台挂机关闭时全部卡片退回 plan.staticCards，仅显示静态快照
 * 与收纳功能；面板底为接近不透明的毛玻璃表面，屏内任务在卡片里只读镜像/抓帧不会与下层窗口重影。
 *
 * 实时刷新状态机：仅面板可见且实时能力生效时为所有 liveAllowed 卡片建立安全只读的实时预览（见 FloatPanelLiveTasks）：
 * 不做屏幕外 flexible KEEP/REVIVE，不改任务 bounds/可见性，不改焦点/触摸/转场；所有卡片都先尝试
 * 多源只读镜像（Task 容器 / 窗口客户端根 VRI Surface / 窗口容器），直接跟随显示刷新率；镜像全部源
 * 失败才回退 [FloatPanelLivePreviews] 高帧率抓帧（按最大刷新率轮询、丢旧帧、帧指纹去重）→ 动态快照
 * 刷新 + 指数退避重试，恢复后自动回到镜像。面板隐藏立即释放全部
 * 实时记录、镜像层与抓帧定时器，不残留任何屏幕外任务状态。静态快照/图标占位始终保留在底层。
 * 静态缩略图：TaskSnapshotManager.getTaskSnapshot(taskId, RESOLUTION_ANY) 读缓存/磁盘，
 * 无结果再 takeTaskSnapshot(taskId, true)（仅对可见任务有效，隐藏任务返回 null 属预期，不当作异常）；
 * wrapToBitmap 后复制到软件位图（必要时降采样到 [MAX_SNAPSHOT_SIDE_PX]），不手动 closeBuffer
 * （快照由 TaskSnapshotManager 的 tracker/Cleaner 管理）。失败回退应用图标/底色占位。
 *
 * 线程：所有窗口/视图/卡片状态只在主线程读写；与应用信息/快照相关的读取在单线程后台执行，
 * 结果 post 回主线程再写入视图。钩子线程只经 [FloatPanelRuntime] 投递。
 *
 * 约束：不移动/缩放/重 parent 系统任务 surface；面板是模块自有 overlay，不结束媒体存储、
 * 不重启系统进程；不修改既有贴边收窗/通知/灵动通知行为。
 */

/** 浮标收纳的进程内入口：钩子与协调器之间的唯一通道。 */
internal object FloatPanelRuntime {
    @Volatile
    private var coordinator: FloatPanelCoordinator? = null

    /**
     * 面板卡片主动打开贴边浮标的兼容标记（按线程计数）。
     *
     * FloatPanelHook 的 startActivityByFloatInfo 兜底钩子已移除；保留该标记仅供模块内其它
     * 打开入口（如菜单点已贴边应用）兼容调用，当前不参与任何拦截判定。
     */
    private val openDepth = ThreadLocal<Int>()

    fun attach(value: FloatPanelCoordinator) {
        coordinator = value
    }

    fun isReady(): Boolean = coordinator != null

    /** 收起态贴边浮标单击转发：面板关 → 打开，面板开 → 收起。 */
    fun requestToggle(side: Int, anchor: Rect?) {
        coordinator?.onFloatTap(side, anchor)
    }

    /** 前台切换通知：排除列表应用回到前台时收起面板。 */
    fun onForegroundChanged(packageName: String?) {
        coordinator?.onForegroundChanged(packageName)
    }

    /** 在兼容标记内执行 [block]；嵌套调用按计数恢复（当前无拦截钩子读取）。 */
    fun <T> withPanelOpenMark(block: () -> T): T {
        val depth = (openDepth.get() ?: 0) + 1
        openDepth.set(depth)
        try {
            return block()
        } finally {
            openDepth.set(depth - 1)
        }
    }

}

/** 应用图标与名称（后台线程读取后交回主线程；icon 为软件位图）。 */
internal data class FloatPanelVisual(val label: String?, val icon: Bitmap?)

/** 面板内文案常量：与 ui-ux-design.md 一致，不依赖模块资源（system_server 无法稳定加载模块资源）。 */
internal object FloatPanelText {
    const val CLEAR = "清除"
    const val CLEAR_A11Y = "清除全部后台应用"
    const val EMPTY_TITLE = "暂无后台应用"
    const val EMPTY_SUMMARY = "把应用收成贴边浮标后会显示在这里"
    const val MENU_MUTE = "静音"
    const val MENU_UNMUTE = "取消静音"
    const val MENU_CLOSE = "关闭"

    fun moreActions(name: String): String = "更多操作：$name"

    fun cardA11y(name: String): String = "$name，点按切换到该应用"
}

/**
 * 面板局部颜色令牌：对齐 ColorOS 智能侧边栏/中转站参考图与项目主题（Theme.kt 的
 * Light/DarkFreeColors 与 MorePanelColors）；system_server 无法稳定加载模块资源，因此在此镜像同一组系统色值。
 *
 * 材质分两档（[FloatPanelMaterialRules]）：
 * - 真机局部圆角背景模糊可用：表面约 60%/56%（浅/深）半透明中性浅/深灰玻璃，整块面板圆角矩形
 *   透出模糊背景（预览镜像位于窗口内容上层，自身不糊、圆角外直接透出同源模糊玻璃），叠加顶部高光/底部微暗/微噪点；
 * - 模糊不可用兜底：表面 ≥92% 不透明中性浅/深灰并加强细噪点与内高光，避免露出下层重复画面/黑块。
 * 文字/强调色/错误色与设置页一致，标签色取官方侧边栏深色字（#1F1F21/#F2F2F4）。
 */
private class FloatPanelColors(dark: Boolean) {
    // 面板内高光描边（顶部亮、底部弱），模拟官方磨砂玻璃边缘反光。
    val panelStrokeTop: Int = if (dark) 0x66FFFFFF else 0xCCFFFFFF.toInt()
    val panelStrokeBottom: Int = if (dark) 0x1FFFFFFF else 0x40FFFFFF
    // 顶部柔光与底部微暗，给玻璃表面一点厚度但不做花哨渐变。
    val sheenTop: Int = if (dark) 0x14FFFFFF else 0x32FFFFFF
    val sheenBottom: Int = if (dark) 0x33000000 else 0x12000000
    val primary: Int = FloatPanelMaterialRules.accentArgb(dark)
    val onSurface: Int = FloatPanelMaterialRules.primaryTextArgb(dark)
    val labelSecondary: Int = FloatPanelMaterialRules.secondaryTextArgb(dark)
    val labelTertiary: Int = if (dark) 0xFF5C5C61.toInt() else 0xFFB6B6BB.toInt()
    val error: Int = if (dark) 0xFFFF453A.toInt() else 0xFFFF3B30.toInt()
    val separator: Int = if (dark) 0x1FFFFFFF else 0x14000000
    // 卡片之间/列表内的细分隔线。
    val divider: Int = if (dark) 0x1FFFFFFF else 0x14000000
    // 预览占位用系统中性次级填充色，抓帧/快照到达前不出现大块死白。
    val placeholder: Int = if (dark) 0xFF2B2B2E.toInt() else 0xFFEEEFF2.toInt()
    val previewStroke: Int = if (dark) 0x33FFFFFF else 0x1F000000
    val iconPlaceholder: Int = if (dark) 0x26FFFFFF else 0x14000000
    val ripple: Int = if (dark) 0x26FFFFFF else 0x14000000
    val scrollbar: Int = if (dark) 0x4DFFFFFF else 0x33000000
    // 菜单浮层：接近不透明的系统弹层表面（与 MorePanelColors 对齐）。
    val menuSurface: Int = if (dark) 0xFA2B2B2E.toInt() else 0xFAFFFFFF.toInt()
    val menuStroke: Int = if (dark) 0x26FFFFFF else 0x14000000
}

/**
 * 浮标收纳协调器：system_server 内唯一所有者。
 *
 * 生命周期：FlexibleTaskController.systemReady 之后由 SystemServerHookInstaller 创建并
 * [attach][FloatPanelRuntime.attach] 后 [start]；之后与进程同寿。
 * 线程：公开入口可从任意线程调用（内部一律 post 主线程）；[start] 内的订阅与状态都在主线程。
 */
internal class FloatPanelCoordinator(
    private val windowController: Any,
    private val loader: ClassLoader,
    private val configuration: ProcessConfiguration,
    private val environment: ModuleEnvironmentState,
    private val logger: (priority: Int, code: String, throwable: Throwable?) -> Unit,
    private val keptFloatRecords: () -> List<Pair<Int, Any>>,
    private val markUnfloating: (Int) -> Unit,
    /** 关闭/清除卡片时清掉贴边待收标记（按包名 + 任务号）；未接入时为空实现。 */
    private val clearPendingDock: (String, Int) -> Unit = { _, _ -> },
    /**
     * 关闭/清除卡片时按任务号精确解除该任务的后台挂机/保活关系（挂机记录、pending、豁免）；
     * 只清理模块状态，不移动/暂停/结束系统任务，不影响同包其它任务。未接入时返回 false。
     */
    private val releaseKeepAlive: (Int, String) -> Boolean = { _, _ -> false },
) {
    private val handler = Handler(Looper.getMainLooper())
    private val context: Context =
        runCatching { OemReflection.readField(windowController, "mContext") as? Context }.getOrNull()
            ?: OemReflection.systemContext()
            ?: throw IllegalStateException("FloatPanel context unavailable")
    private val taskReader = ColorOsFreeformTaskReader(context, windowController)
    private val gate = ColorOsFreeformEnvironmentGate(windowController, loader, environment) {
        configuration.snapshot
    }
    private val actions = ColorOsFreeformWindowActions(
        windowController = windowController,
        taskReader = taskReader,
        logger = logger,
        debug = { code -> logger(Log.DEBUG, code, null) },
        currentSettings = { configuration.snapshot },
    )
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "Free-FloatPanel").apply { isDaemon = true }
    }
    private val livePreviews = FloatPanelLivePreviews(
        loader = loader,
        context = context,
        windowController = windowController,
        taskReader = taskReader,
        logger = logger,
        onRefreshSnapshot = { taskKey, taskId -> dynamicRefreshSnapshot(taskKey, taskId) },
    ) { taskKey, bitmap, active ->
        window?.let { current ->
            if (bitmap != null) current.setLiveFrame(taskKey, bitmap)
            current.setLiveActive(taskKey, active)
        }
    }
    private val liveTasks = FloatPanelLiveManager(
        context = context,
        windowController = windowController,
        loader = loader,
        configuration = configuration,
        taskReader = taskReader,
        mainHandler = handler,
        onLiveChanged = { scheduleLivePreviewRefresh() },
        onMirrorChanged = { scheduleLivePreviewRefresh() },
    )
    /** 贴边白条显隐控制器：面板显示期间隐藏，收起后恢复；灵动窗口空内容时不展示。 */
    private val barVisibility =
        FloatPanelBarVisibilityController(
            controllerProvider = { floatHandleController() },
            logger = logger,
            handler = handler,
        )
    // ---- 以下状态只在主线程读写 ----
    private var window: FloatPanelWindow? = null
    private var closingWindow: FloatPanelWindow? = null
    private var visible = false
    private var shownOrientation = Configuration.ORIENTATION_UNDEFINED
    private var shownScreenWidthDp = 0
    private var shownScreenHeightDp = 0
    private var currentCards: List<FloatPanelCard> = emptyList()
    private var floatListener: Any? = null
    private var refreshScheduled = false
    private var barContentSyncScheduled = false
    private var liveRefreshScheduled = false
    private var liveTickScheduled = false
    /** 当前面板会话的实时卡集合（规划结果的 liveCards），用于图片镜像/抓帧目标重算。 */
    private var currentLiveCards: List<FloatPanelCard> = emptyList()
    /** 上一次同步后的镜像/抓帧目标集合，仅用于目标变化时输出可诊断日志。 */
    private var currentMirrorKeys: Set<String> = emptySet()
    private var currentCaptureKeys: Set<String> = emptySet()
    /** 清除后台生命周期交付的在途任务号（主线程）：防重入/重复投递，超时或复核结束清理。 */
    private val backgroundDeliveryInFlight = HashSet<Int>()

    /**
     * 已清除（unfloat）任务的排除表：taskId -> (包名, 清除时刻 uptimeMs)。
     * 清除后的卡片必须立即从面板消失且不再因面板重开/刷新/切前台/转屏从贴边列表或任务树
     * 重新出现；只有浮标新增事件（用户重新手动 Dock/再次收成贴边浮标）或清除宽限期后
     * 任务仍真实出现在贴边浮标列表（源1）才解除排除。并发回调与主线程都会访问，使用并发 Map。
     */
    private val clearedTaskIds = ConcurrentHashMap<Int, ClearedCardEntry>()

    private data class ClearedCardEntry(
        val packageName: String,
        val clearedAtMs: Long,
    )

    /** 应用名/图标缓存：按实例键（包名#userId）保存，主线程读写。 */
    private val visualCache = HashMap<String, FloatPanelVisual>()
    private val pendingVisuals = HashSet<String>()

    /** 静态快照缓存：按 taskId 保存，面板收起时清空以释放内存。 */
    private val snapshotCache = HashMap<Int, Bitmap>()
    private val pendingSnapshots = HashSet<Int>()

    fun start() {
        if (!ColorOsPlatform.isFloatPanelSupported) {
            logger(Log.INFO, "FLOAT_PANEL_COORDINATOR_SKIPPED_UNSUPPORTED_ROM", null)
            return
        }
        handler.post {
            registerFloatListener()
            environment.observe { handler.post { onEnvironmentChanged() } }
            configuration.observe { _ -> handler.post { onSettingsChanged() } }
            // 实时画面：挂接只读预览管理器（仅面板可见期维护全部卡片预览，不改系统任务/焦点）。
            runCatching {
                FloatPanelLiveRuntime.attach(liveTasks)
                liveTasks.onSettingsChanged(configuration.snapshot)
            }.onFailure { logger(Log.WARN, "FLOAT_PANEL_LIVE_ATTACH_FAILED", it) }
            logger(Log.INFO, "FLOAT_PANEL_COORDINATOR_READY", null)
        }
    }

    // ---- 入口 ----

    /** 收起态贴边浮标单击投递到主线程。 */
    fun onFloatTap(tapSide: Int, tapAnchor: Rect?) {
        handler.post { handleFloatTap(tapSide, tapAnchor) }
    }

    /** 前台切换：排除列表应用回到前台时收起面板。 */
    fun onForegroundChanged(packageName: String?) {
        handler.post {
            if (!visible) return@post
            if (packageName != null && configuration.snapshot.isBlacklisted(packageName)) {
                dismiss("FLOAT_PANEL_DISMISS_FOREGROUND_EXCLUDED")
            }
        }
    }

    private fun handleFloatTap(tapSide: Int, tapAnchor: Rect?) {
        val block = tapBlockReason()
        if (block != null) {
            logger(Log.INFO, "FLOAT_PANEL_TAP_SKIPPED_GATE_" + block, null)
            return
        }
        if (visible) {
            dismiss("FLOAT_PANEL_HIDDEN_TAP_TOGGLE")
            return
        }
        showPanel(tapSide, tapAnchor)
    }

    private fun tapBlockReason(): String? {
        val snapshot = configuration.snapshot
        return FloatPanelGate.tapBlockReason(
            supported = ColorOsPlatform.isFloatPanelSupported,
            panelActive = snapshot.floatPanelActive,
            moduleActive = environment.isModuleActive(refreshKeyguard = true),
            unlocked = environment.isDeviceUnlocked(refreshKeyguard = true),
            foregroundExcluded = environment.isForegroundExcluded(),
            systemPanelForeground = environment.isSystemPanelForeground(),
        )
    }

    private fun showPanel(tapSide: Int, tapAnchor: Rect?) {
        val block = tapBlockReason()
        if (block != null) {
            logger(Log.INFO, "FLOAT_PANEL_SHOW_SKIPPED_" + block, null)
            return
        }
        if (runCatching { gate.isInputMethodVisible() }.getOrDefault(false)) {
            logger(Log.INFO, "FLOAT_PANEL_SHOW_SKIPPED_IME", null)
            return
        }
        if (runCatching { gate.isCriticalSystemUiForeground() }.getOrDefault(false)) {
            logger(Log.INFO, "FLOAT_PANEL_SHOW_SKIPPED_CRITICAL_FOREGROUND", null)
            return
        }
        // 与底角菜单 / 更多面板互斥：显示前先收起已有模块浮层，由后触发者优先。
        val closedOverlay = runCatching { ColorOsFreeformRuntime.coordinator?.dismissForFloatPanel() == true }
            .getOrDefault(false)
        if (closedOverlay) {
            logger(Log.INFO, "FLOAT_PANEL_MUTEX_CLOSED_OVERLAY", null)
        }
        val controller = floatHandleController()
        val resolvedSide = if (tapSide == 0) 0 else 1
        val resolvedAnchor = tapAnchor ?: resolveAnchor(controller, resolvedSide)
        val plan = buildPlan()
        val visuals = HashMap<String, FloatPanelVisual>()
        val snapshots = HashMap<String, Bitmap>()
        plan.cards.forEach { card ->
            visualCache[card.instanceKey]?.let { visuals[card.taskKey] = it }
            snapshotCache[card.taskId]?.let { snapshots[card.taskKey] = it }
        }
        // 上一次收起的滑出动画还在播：直接取消并立即移除旧窗口，避免两层窗口叠在屏幕上。
        closingWindow?.let { old ->
            if (old.isAlive()) {
                old.removeImmediately()
                logger(Log.INFO, "FLOAT_PANEL_SHOW_CANCEL_CLOSING", null)
                // 取消旧收起动画后旧窗口已直接移除：立即回收上一会话实时资源，避免泄漏/带到新面板。
                releasePanelLiveResources("PANEL_CANCEL_CLOSING")
            }
            closingWindow = null
        }
        val newWindow = FloatPanelWindow(
            context = context,
            logger = logger,
            callbacks = object : FloatPanelWindow.Callbacks {
                override fun onCardClick(taskKey: String) = handleCardClick(taskKey)

                override fun onCardClose(taskKey: String) = handleCardClose(taskKey)

                override fun onCardMute(taskKey: String) = handleCardMute(taskKey)

                override fun cardMuteState(taskKey: String): Boolean? = queryCardMuteState(taskKey)

                override fun onClearAll() = handleClearAll()

                override fun onDismissRequested() = dismiss("FLOAT_PANEL_HIDDEN_OUTSIDE_OR_BACK")

                override fun onMirrorSurface(
                    taskKey: String,
                    taskId: Int,
                    surfaceView: SurfaceView,
                    width: Int,
                    height: Int,
                ) {
                    FloatPanelLiveRuntime.bindMirror(taskKey, taskId, surfaceView, width, height)
                }

                override fun onMirrorSurfaceDestroyed(taskKey: String, surfaceView: SurfaceView) {
                    FloatPanelLiveRuntime.unbindMirror(taskKey, surfaceView)
                }

                override fun previewAspectForTask(taskId: Int): Float? {
                    val task = findTaskById(taskId) ?: return null
                    val bounds =
                        runCatching { OemReflection.callNoArg(task, "getBounds") as? Rect }
                            .getOrNull() ?: return null
                    val landscape =
                        FloatPanelLiveOrientation.isLandscape(task, taskId, windowController)
                    val width: Int
                    val height: Int
                    if (landscape) {
                        width = maxOf(bounds.width(), bounds.height())
                        height = minOf(bounds.width(), bounds.height())
                    } else {
                        width = bounds.width()
                        height = bounds.height()
                    }
                    return FloatPanelEdgeLayout.previewAspect(width, height)
                }
            },
        )
        val shown = newWindow.show(
            side = resolvedSide,
            anchor = resolvedAnchor,
            cards = plan.cards,
            visuals = visuals,
            snapshots = snapshots,
        )
        if (!shown) {
            logger(Log.WARN, "FLOAT_PANEL_SHOW_FAILED", null)
            runCatching {
                val enabled = barVisibilityFeatureEnabled()
                val available = enabled && barVisibilityContentAvailable(plan)
                barVisibility.onPanelClosedIdle(resolvedSide, enabled, available)
            }.onFailure { logger(Log.WARN, "FLOAT_PANEL_BAR_RESTORE_EDGE_FAILED", it) }
            releasePanelLiveResources("SHOW_FAILED")
            return
        }
        window = newWindow
        visible = true
        runCatching {
            val enabled = barVisibilityFeatureEnabled()
            val available = enabled && barVisibilityContentAvailable(plan)
            barVisibility.onPanelShown(resolvedSide, enabled, available)
        }.onFailure { logger(Log.WARN, "FLOAT_PANEL_BAR_HIDE_EDGE_FAILED", it) }
        currentCards = plan.cards
        currentLiveCards = plan.liveCards
        currentMirrorKeys = emptySet()
        currentCaptureKeys = emptySet()
        val config = context.resources.configuration
        shownOrientation = config.orientation
        shownScreenWidthDp = config.screenWidthDp
        shownScreenHeightDp = config.screenHeightDp
        logger(
            Log.INFO,
            "FLOAT_PANEL_SHOWN_side" + resolvedSide +
                "_cards" + plan.cards.size +
                "_live" + plan.liveCards.size +
                "_static" + plan.staticCards.size +
                "_max" + plan.maxTotal +
                "_trunc" + plan.truncatedCount,
            null,
        )
        // 实时画面：仅在实时能力生效（后台管理 + 后台挂机 + 系统支持）时为 liveAllowed 卡片登记
        // 只读 live 记录并重置失败退避；未开启后台挂机时 plan.liveCards 为空，只保留静态快照。
        runCatching { liveTasks.onPanelShown(plan.liveCards) }
            .onFailure { logger(Log.WARN, "FLOAT_PANEL_LIVE_PANEL_SHOW_FAILED", it) }
        reconcileLiveTargets("PANEL_SHOWN")
        if (plan.liveSupported) {
            scheduleLiveTick()
            scheduleLiveRecheck(LIVE_RECHECK_MS, "PANEL_RECHECK")
        }
        if (plan.cards.isEmpty()) {
            logger(Log.INFO, "FLOAT_PANEL_EMPTY", null)
        } else {
            scheduleLoads(plan.cards)
        }
    }

    private fun dismiss(reasonCode: String) {
        val old = window
        if (old == null) {
            if (!visible) {
                val pending = closingWindow
                if (pending != null) {
                    if (pending.isAlive()) {
                        // 收起动画进行中：忽略重复 dismiss，等动画结束回调清掉 closingWindow。
                        logger(Log.INFO, "FLOAT_PANEL_DISMISS_IGNORED_CLOSING", null)
                    } else {
                        closingWindow = null
                    }
                }
                restoreBarVisibilityWhenIdle()
                return
            }
        }
        // 面板不可见：先冻结面板会话状态（window=null / visible=false 让实时回调与巡检不再改动旧视图），
        // 但**不立刻**释放实时镜像/抓帧/镜像目标：退出动画期间继续保留最后一帧与镜像层，避免 SurfaceView
        // 变黑/卡片闪白。实时资源等退出动画结束、窗口移除后再统一释放（不残留任何屏幕外 task/焦点/触摸状态）。
        window = null
        visible = false
        currentCards = emptyList()
        snapshotCache.clear()
        if (old != null) {
            closingWindow = old
            old.dismissAnimated {
                if (closingWindow === old) closingWindow = null
                releasePanelLiveResources("PANEL_HIDDEN")
                restoreBarVisibilityWhenIdle()
            }
        } else {
            releasePanelLiveResources("PANEL_HIDDEN")
            restoreBarVisibilityWhenIdle()
        }
        logger(Log.INFO, reasonCode, null)
    }

    /**
     * 真正释放面板可见期的实时资源（抓帧定时器/镜像层/live 记录）并清空目标集合。
     * 只在面板退出动画结束/窗口移除后、或取消旧收起窗口/新窗口显示失败时调用。
     */
    private fun releasePanelLiveResources(reason: String) {
        livePreviews.releaseAll(reason)
        currentMirrorKeys = emptySet()
        currentCaptureKeys = emptySet()
        currentLiveCards = emptyList()
        runCatching { liveTasks.onPanelHidden() }
            .onFailure { logger(Log.WARN, "FLOAT_PANEL_LIVE_PANEL_HIDE_FAILED", it) }
    }

    /** 面板不可见且没有收起动画/新面板窗口时，按最新内容决定恢复贴边白条或空内容继续隐藏。 */
    private fun restoreBarVisibilityWhenIdle() {
        if (visible || window != null || closingWindow?.isAlive() == true) return
        runCatching {
            val enabled = barVisibilityFeatureEnabled()
            val available = enabled && barVisibilityContentAvailable()
            barVisibility.onPanelClosedIdle(side = null, featureEnabled = enabled, contentAvailable = available)
        }.onFailure { logger(Log.WARN, "FLOAT_PANEL_BAR_RESTORE_EDGE_FAILED", it) }
    }

    /**
     * 按每张实时卡的「镜像优先 + 抓帧兜底」目标做增量同步（主线程）：
     * - 任务已 live 且镜像可用 → 显示该卡镜像 SurfaceView；镜像真正绑定完成前保留抓帧过渡，
     *   绑定成功后停掉该卡抓帧；
     * - 镜像不可用/失败/任务未 live → 隐藏镜像 SurfaceView，由抓帧/动态刷新接管；
     * - 目标集合变化只增删对应卡的绑定，不全局释放或重启其他卡片。
     */
    private fun reconcileLiveTargets(reason: String) {
        if (!visible) return
        val liveSupported = isLiveSupportedNow()
        // 后台挂机关闭/实时能力不可用：立即清空镜像与抓帧目标，卡片退回静态快照。
        val liveCards = if (liveSupported) currentLiveCards else emptyList()
        val mirrorKeys = LinkedHashSet<String>()
        val captureKeys = LinkedHashSet<String>()
        val captureCards = ArrayList<FloatPanelCard>(liveCards.size)
        liveCards.forEach { card ->
            // 所有卡片都走只读实时：屏内/前台任务镜像优先，后台/贴边/挂机任务只走抓帧/动态刷新。
            val taskLive = liveTasks.isLiveTask(card.taskId)
            val mirrorAllowed = taskLive && liveTasks.isMirrorAllowed(card.taskId)
            val mirrorUsable = mirrorAllowed && liveTasks.isMirrorUsable(card.taskId)
            val mirrorBound = mirrorUsable && liveTasks.isMirrorBound(card.taskKey)
            val decision =
                FloatPanelLiveRules.targetDecision(
                    panelVisible = true,
                    liveSupported = liveSupported,
                    liveAllowed = card.liveAllowed,
                    taskLive = taskLive,
                    mirrorUsable = mirrorUsable,
                    mirrorBound = mirrorBound,
                    mirrorAllowed = mirrorAllowed,
                )
            if (decision.mirror) mirrorKeys.add(card.taskKey)
            if (decision.capture) {
                captureKeys.add(card.taskKey)
                captureCards.add(card)
            }
        }
        window?.setMirrorTargets(mirrorKeys)
        livePreviews.reconcileTargets(captureCards)
        if (mirrorKeys != currentMirrorKeys || captureKeys != currentCaptureKeys) {
            currentMirrorKeys = mirrorKeys
            currentCaptureKeys = captureKeys
            ModuleLog.infoRepeatable(
                "FLOAT_PANEL_LIVE_TARGETS_mirror" + mirrorKeys.size +
                    "_capture" + captureKeys.size + "_" + reason,
            )
        }
    }

    /** 实时表/镜像绑定变化后的合并刷新（主线程，短延迟合并多次回调）。 */
    private fun scheduleLivePreviewRefresh() {
        handler.post {
            if (liveRefreshScheduled) return@post
            liveRefreshScheduled = true
            handler.postDelayed(
                {
                    liveRefreshScheduled = false
                    if (visible) reconcileLiveTargets("LIVE_CHANGED")
                },
                LIVE_TARGET_REFRESH_MS,
            )
        }
    }

    /** 面板可见期间周期巡检实时卡（清理失效 live，补齐所有卡片只读 live 并退避重试）。 */
    private fun scheduleLiveTick() {
        if (liveTickScheduled) return
        liveTickScheduled = true
        handler.postDelayed(
            {
                liveTickScheduled = false
                if (!visible || !isLiveSupportedNow()) return@postDelayed
                runCatching { liveTasks.onPanelTick() }
                    .onFailure { logger(Log.WARN, "FLOAT_PANEL_LIVE_TICK_FAILED", it) }
                reconcileLiveTargets("TICK")
                scheduleLiveTick()
            },
            LIVE_TICK_MS,
        )
    }

    /** 面板打开/卡片打开后的短延迟补巡检：加快过渡结束后的首次只读 live/镜像绑定建立。 */
    private fun scheduleLiveRecheck(delayMs: Long, reason: String) {
        handler.postDelayed(
            {
                if (!visible || !isLiveSupportedNow()) return@postDelayed
                runCatching { liveTasks.onPanelTick() }
                    .onFailure { logger(Log.WARN, "FLOAT_PANEL_LIVE_TICK_FAILED", it) }
                reconcileLiveTargets(reason)
            },
            delayMs,
        )
    }

    // ---- 数据源与规划 ----

    /** 实时能力此刻是否生效：后台管理 + 后台挂机（floatPanelLiveActive）且系统支持镜像/抓帧。 */
    private fun isLiveSupportedNow(): Boolean =
        configuration.snapshot.floatPanelLiveActive && FloatPanelLiveSupport.isLiveSupported(loader)

    private fun buildPlan(): FloatPanelRules.Plan {
        val snapshot = configuration.snapshot
        val liveSupported = isLiveSupportedNow()
        return FloatPanelRules.plan(
            candidates = buildCandidates(),
            maxTotal = snapshot.floatHandleMaxCountEffective,
            liveSupported = liveSupported,
            extraExcludedPackages = snapshot.blacklistPackages.toSet(),
            sortOrder = FloatPanelRules.SortOrder.RecentFirst,
        )
    }

    /** 贴边白条显隐的功能门禁：与面板一致（ColorOS 17+ 灵动窗口支持 + 灵动窗口开关）。 */
    private fun barVisibilityFeatureEnabled(): Boolean =
        configuration.snapshot.floatPanelActive && ColorOsPlatform.isFloatPanelSupported

    /**
     * 灵动窗口是否有可展示内容：贴边浮标列表非空且规划后有卡片。
     * 无卡片或贴边浮标列表为空时，贴边白条不应展示。
     */
    private fun barVisibilityContentAvailable(plan: FloatPanelRules.Plan? = null): Boolean {
        val controller = floatHandleController()
        val infos =
            (OemReflection.callNoArg(controller, "getFloatHandleInfoList") as? List<*>)
                ?.filterNotNull()
                .orEmpty()
        if (infos.isEmpty()) return false
        val resolvedPlan = plan ?: buildPlan()
        return resolvedPlan.cards.isNotEmpty()
    }

    /** 把开关与内容状态同步给贴边白条显隐控制器；面板可见或隐藏时都生效。 */
    private fun syncBarVisibility(plan: FloatPanelRules.Plan? = null) {
        runCatching {
            val enabled = barVisibilityFeatureEnabled()
            val available = enabled && barVisibilityContentAvailable(plan)
            barVisibility.updateContent(enabled, available)
        }.onFailure { logger(Log.WARN, "FLOAT_PANEL_BAR_CONTENT_SYNC_FAILED", it) }
    }

    /** 浮标增删监听在面板隐藏时防抖同步“空内容不展示贴边白条”。 */
    private fun scheduleBarContentSync() {
        handler.post {
            if (barContentSyncScheduled) return@post
            barContentSyncScheduled = true
            handler.postDelayed(
                {
                    barContentSyncScheduled = false
                    if (!visible) syncBarVisibility()
                },
                REFRESH_DEBOUNCE_MS,
            )
        }
    }

    /**
     * 候选卡片：贴边浮标列表（主来源）→ 贴边保活记录（补充）→ 焦点显示任务树中不可见的
     * 迷你/贴边/浮动任务（补充）。去重、过滤、排序与上限全部交给 FloatPanelRules.plan。
     */
    private fun buildCandidates(): List<FloatPanelCard> {
        val candidates = ArrayList<FloatPanelCard>()
        val controller = floatHandleController()
        val infos =
            (OemReflection.callNoArg(controller, "getFloatHandleInfoList") as? List<*>)
                ?.toList()
                .orEmpty()
        val seenTaskIds = HashSet<Int>()
        infos.forEachIndexed { index, raw ->
            val info = raw ?: return@forEachIndexed
            val taskId = readInt(info, "taskId", "getTaskId")
            if (taskId <= 0) return@forEachIndexed
            val packageName =
                (OemReflection.readField(info, "packageName") as? String)
                    ?: (OemReflection.callNoArg(info, "getPackageName") as? String)
                    ?: return@forEachIndexed
            val userId = readInt(info, "userId", "getUserId").coerceAtLeast(0)
            seenTaskIds.add(taskId)
            if (isClearedForCandidate(taskId, packageName, allowAgedRearm = true)) {
                return@forEachIndexed
            }
            candidates.add(
                FloatPanelCard(
                    taskId = taskId,
                    packageName = packageName,
                    userId = userId,
                    appName = visualCache["$packageName#$userId"]?.label,
                    zoomState = FreeformZoomState.READY,
                    inFloatList = true,
                    keptAlive = false,
                    enteredAt = 0L,
                    order = index,
                ),
            )
        }
        runCatching { keptFloatRecords() }.getOrNull().orEmpty().forEachIndexed { index, pair ->
            val taskId = pair.first
            val record = pair.second
            if (taskId <= 0) return@forEachIndexed
            val packageName = OemReflection.readField(record, "packageName") as? String
                ?: return@forEachIndexed
            if (isClearedForCandidate(taskId, packageName, allowAgedRearm = false)) {
                return@forEachIndexed
            }
            val task = OemReflection.readField(record, "task")
                ?: OemReflection.readField(record, "mTask")
            val userId = ((OemReflection.readField(record, "mUserId") as? Int)
                ?: task?.let { taskReader.userIdOf(it) } ?: 0).coerceAtLeast(0)
            val zoomState = task?.let { taskReader.flexZoomStateOf(it) }
                ?.takeIf { it == FreeformZoomState.READY || it == FreeformZoomState.MINI }
                ?: FreeformZoomState.READY
            // 与贴边列表重叠的任务同样加入候选，由 FloatPanelRules.plan 按任务身份合并
            // （inFloatList / keptAlive 取或，其余取主记录）。
            seenTaskIds.add(taskId)
            candidates.add(
                FloatPanelCard(
                    taskId = taskId,
                    packageName = packageName,
                    userId = userId,
                    appName = visualCache["$packageName#$userId"]?.label,
                    zoomState = zoomState,
                    inFloatList = false,
                    keptAlive = true,
                    enteredAt = 0L,
                    order = KEPT_ORDER_BASE + index,
                ),
            )
        }
        val tasks = runCatching { taskReader.tasksOfFocusedDisplay() }.getOrNull().orEmpty()
        tasks.forEachIndexed { index, task ->
            val taskId = runCatching { taskReader.taskIdOf(task) }.getOrDefault(-1)
            if (taskId <= 0 || !seenTaskIds.add(taskId)) return@forEachIndexed
            val packageName = runCatching { taskReader.packageOfTask(task) }.getOrNull()
                ?: return@forEachIndexed
            if (runCatching { taskReader.isTaskVisible(task) }.getOrDefault(true)) return@forEachIndexed
            val inFloat =
                (OemReflection.call(controller, "isInFloatingList", taskId) as? Boolean) ?: false
            val cleared = isClearedForCandidate(taskId, packageName, allowAgedRearm = inFloat)
            // 任务树补充来源只接纳真实贴边浮标列表里明确已 Dock 的任务；已清除任务在重新入列前不恢复。
            if (!FloatPanelClearedPolicy.shouldIncludeTaskTreeCandidate(inFloat, cleared)) {
                return@forEachIndexed
            }
            val rawZoomState = runCatching { taskReader.flexZoomStateOf(task) }.getOrDefault(-1)
            val zoomState =
                if (rawZoomState == FreeformZoomState.MINI) {
                    FreeformZoomState.MINI
                } else {
                    FreeformZoomState.READY
                }
            val userId = runCatching { taskReader.userIdOf(task) }.getOrDefault(0).coerceAtLeast(0)
            candidates.add(
                FloatPanelCard(
                    taskId = taskId,
                    packageName = packageName,
                    userId = userId,
                    appName = visualCache["$packageName#$userId"]?.label,
                    zoomState = zoomState,
                    inFloatList = inFloat,
                    keptAlive = false,
                    enteredAt = 0L,
                    order = TASK_ORDER_BASE + index,
                ),
            )
        }
        return candidates
    }

    /**
     * 候选是否因「已清除」被排除。
     *
     * 只按 taskId + 包名精确匹配；[allowAgedRearm] 仅用于真实贴边浮标列表来源：清除宽限期后
     * 任务仍真实在贴边列表里，说明用户已重新 Dock/再次收成贴边浮标，解除排除；短时间内的
     * 残留列表项仍排除，保证清除成功瞬间卡片立即消失、不出现黑卡。
     */
    private fun isClearedForCandidate(
        taskId: Int,
        packageName: String,
        allowAgedRearm: Boolean,
    ): Boolean {
        val entry = clearedTaskIds[taskId] ?: return false
        if (!FloatPanelClearedPolicy.isExcluded(entry.packageName, packageName)) {
            // taskId 被其它包复用：清掉过期排除项，不误伤新任务。
            clearedTaskIds.remove(taskId, entry)
            return false
        }
        if (allowAgedRearm &&
            SystemClock.uptimeMillis() - entry.clearedAtMs >= CLEARED_REARM_GRACE_MS
        ) {
            rearmClearedTask(taskId, FloatPanelClearedPolicy.RearmSource.FLOAT_LIST)
            return false
        }
        return true
    }

    /** 记录清除（unfloat）任务，后续候选收集不再把它加回卡片，直到再次入列。 */
    private fun markCleared(taskId: Int, packageName: String) {
        if (taskId <= 0 || packageName.isBlank()) return
        clearedTaskIds[taskId] = ClearedCardEntry(packageName, SystemClock.uptimeMillis())
        ModuleLog.infoRepeatable("FLOAT_PANEL_CARD_CLEARED_task" + taskId + "_" + packageName)
    }

    /** 收到再次入列事件（浮标新增/真实贴边列表宽限期后仍在）时解除该任务的清除排除。 */
    private fun rearmClearedTask(taskId: Int, source: FloatPanelClearedPolicy.RearmSource) {
        if (taskId <= 0 || !FloatPanelClearedPolicy.shouldRearm(source)) return
        val removed = clearedTaskIds.remove(taskId) ?: return
        ModuleLog.infoRepeatable(
            "FLOAT_PANEL_CARD_CLEAR_REARMED_task" + taskId + "_" + removed.packageName +
                "_" + source.name,
        )
    }

    private fun readInt(instance: Any?, field: String, getter: String): Int =
        (OemReflection.readField(instance, field) as? Int)
            ?: (OemReflection.callNoArg(instance, getter) as? Int)
            ?: 0

    private fun floatHandleController(): Any? =
        runCatching {
            val type = loader.loadClass(OemClasses.FLOAT_HANDLE_CONTROLLER)
            type.getDeclaredMethod("getInstance").apply { isAccessible = true }.invoke(null)
        }.getOrNull()

    private fun resolveAnchor(controller: Any?, tapSide: Int): Rect? {
        val infos =
            (OemReflection.callNoArg(controller, "getFloatHandleInfoList") as? List<*>)
                ?.filterNotNull()
                .orEmpty()
        val info =
            infos.firstOrNull { readInt(it, "side", "getSide") == tapSide } ?: infos.firstOrNull()
        val region = if (info != null) {
            OemReflection.call(controller, "getFloatHandleRegionByInfo", info, 6) as? Rect
        } else {
            null
        }
        return region?.takeIf { it.width() > 0 && it.height() > 0 }
    }

    // ---- 刷新与监听 ----

    private fun registerFloatListener() {
        if (floatListener != null) return
        val controller = floatHandleController() ?: return
        runCatching {
            val listenerClass = loader.loadClass(FLOAT_LISTENER_CLASS)
            val proxy = Proxy.newProxyInstance(loader, arrayOf(listenerClass)) { self, method, args ->
                when (method.name) {
                    "onFloatHandleViewAdded" -> {
                        // 浮标新增回调（任意线程）：用户重新 Dock/再次收成贴边浮标，解除该任务已清除排除。
                        var taskId = 0
                        args?.forEach { arg ->
                            if (taskId <= 0) taskId = readInt(arg, "taskId", "getTaskId")
                        }
                        if (taskId > 0) {
                            rearmClearedTask(taskId, FloatPanelClearedPolicy.RearmSource.HANDLE_ADDED)
                        }
                        scheduleRefresh()
                        scheduleBarContentSync()
                        null
                    }
                    "onFloatHandleViewRemoved" -> {
                        scheduleRefresh()
                        scheduleBarContentSync()
                        null
                    }
                    "equals" -> self === args?.getOrNull(0)
                    "hashCode" -> System.identityHashCode(self)
                    "toString" -> "FloatPanelHandleListener"
                    else -> null
                }
            }
            val register =
                OemReflection.findMethodByArity(controller.javaClass, "registerHandleViewStateChange", 1)
                    ?: throw NoSuchMethodException("registerHandleViewStateChange")
            register.invoke(controller, proxy)
            floatListener = proxy
            logger(Log.INFO, "FLOAT_PANEL_FLOAT_LISTENER_REGISTERED", null)
        }.onFailure { logger(Log.WARN, "FLOAT_PANEL_FLOAT_LISTENER_FAILED", it) }
    }

    /** 浮标增删回调可能在任意线程：防抖后回主线程重建卡片。 */
    private fun scheduleRefresh() {
        handler.post {
            if (!visible || refreshScheduled) return@post
            refreshScheduled = true
            handler.postDelayed(
                {
                    refreshScheduled = false
                    if (visible) refreshCards()
                },
                REFRESH_DEBOUNCE_MS,
            )
        }
    }

    private fun refreshCards() {
        if (!visible) return
        val target = window ?: return
        val plan = buildPlan()
        currentCards = plan.cards
        val visuals = HashMap<String, FloatPanelVisual>()
        val snapshots = HashMap<String, Bitmap>()
        plan.cards.forEach { card ->
            visualCache[card.instanceKey]?.let { visuals[card.taskKey] = it }
            snapshotCache[card.taskId]?.let { snapshots[card.taskKey] = it }
        }
        // 先增量更新视图（保留仍在列表中的卡片视图与镜像 SurfaceView），再让管理器增量维护
        // 卡片集合（不重置未变化卡片的失败退避），最后按最新实时表逐卡同步镜像/抓帧目标。
        currentLiveCards = plan.liveCards
        target.update(plan.cards, visuals, snapshots)
        if (plan.liveSupported) {
            runCatching { liveTasks.onPanelCardsChanged(plan.liveCards) }
                .onFailure { logger(Log.WARN, "FLOAT_PANEL_LIVE_CARDS_CHANGED_FAILED", it) }
            reconcileLiveTargets("CARDS_REFRESH")
            scheduleLiveTick()
        } else {
            // 后台挂机关闭/实时能力不可用：面板打开期间也立即释放 live 记录、镜像与抓帧，仅保留静态。
            runCatching { liveTasks.onPanelCardsChanged(emptyList()) }
                .onFailure { logger(Log.WARN, "FLOAT_PANEL_LIVE_CARDS_CHANGED_FAILED", it) }
            reconcileLiveTargets("CARDS_REFRESH_STATIC")
        }
        syncBarVisibility(plan)
        logger(
            Log.INFO,
            "FLOAT_PANEL_REFRESHED_n" + plan.cards.size + "_trunc" + plan.truncatedCount,
            null,
        )
        if (plan.cards.isEmpty()) {
            logger(Log.INFO, "FLOAT_PANEL_EMPTY", null)
        } else {
            scheduleLoads(plan.cards)
        }
    }

    private fun onEnvironmentChanged() {
        if (!visible) return
        val reason = dismissReason()
        if (reason != FloatPanelLifecycleRules.DismissReason.None) {
            dismiss("FLOAT_PANEL_DISMISS_" + reason.name)
        }
    }

    private fun onSettingsChanged() {
        runCatching { liveTasks.onSettingsChanged(configuration.snapshot) }
        if (!visible) {
            syncBarVisibility()
            return
        }
        val reason = dismissReason()
        if (reason != FloatPanelLifecycleRules.DismissReason.None) {
            dismiss("FLOAT_PANEL_DISMISS_" + reason.name)
            return
        }
        refreshCards()
    }

    /** 面板打开期间的环境收起判定：熄屏/锁屏/IME/旋转或尺寸变化/模块或面板关闭/排除列表前台。 */
    private fun dismissReason(): FloatPanelLifecycleRules.DismissReason {
        val snapshot = configuration.snapshot
        val screenOn = runCatching {
            context.getSystemService(PowerManager::class.java)?.isInteractive ?: true
        }.getOrDefault(true)
        val keyguardLocked = runCatching {
            context.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true
        }.getOrDefault(false)
        val config = context.resources.configuration
        val rotating = config.orientation != shownOrientation ||
            config.screenWidthDp != shownScreenWidthDp ||
            config.screenHeightDp != shownScreenHeightDp
        return FloatPanelLifecycleRules.dismissReason(
            screenOn = screenOn,
            locked = keyguardLocked || !environment.isDeviceUnlocked(),
            imeVisible = runCatching { gate.isInputMethodVisible() }.getOrDefault(false),
            rotating = rotating,
            moduleActive = environment.isModuleActive(),
            panelEnabled = snapshot.floatPanelActive && ColorOsPlatform.isFloatPanelSupported,
            foregroundExcluded = environment.isForegroundExcluded(),
        )
    }

    // ---- 卡片动作 ----

    /**
     * 点击卡片：有效卡片优先走系统 FloatHandle 打开入口，随后自动收起面板（播放收起动画并释放实时画面）。
     *
     * - 有效卡片且任务在贴边浮标列表或能取到 FloatHandleInfo：强制走系统浮标打开入口
     *   startActivityByFloatInfo（先 markUnfloating 放行可见性）；迷你窗收成贴边的任务打开前按
     *   [FloatHandleOpenRules] 归一化为普通自由浮窗（state=1、清空迷你 launchBounds，由系统按
     *   appOrientation 重算普通 bounds），不再按迷你窗/小窗旧形态恢复；打开动作发起后立即 dismiss 收起面板；
     * - 任务不在贴边列表且无 FloatHandleInfo：才回退现有后台恢复/前置入口并记日志；
     * - 无效卡片（卡片缺失/任务已消失/门禁拒绝 UNAVAILABLE）：只刷新卡片，不收起面板；
     * - 菜单/关闭/清除等其它动作不受影响；面板仍可由点外部/返回/再点浮标/锁屏息屏等原有方式收起。
     */
    private fun handleCardClick(taskKey: String) {
        val card = currentCards.firstOrNull { it.taskKey == taskKey }
        if (card == null) {
            logger(Log.INFO, "FLOAT_PANEL_OPEN_MISSING_CARD", null)
            return
        }
        val controller = floatHandleController()
        val freshFloating =
            OemReflection.call(controller, "isInFloatingList", card.taskId) as? Boolean
        val task = findTaskById(card.taskId)
        if (task == null) {
            logger(Log.INFO, "FLOAT_PANEL_SWITCH_TASK_GONE_task" + card.taskId, null)
            refreshCards()
            return
        }
        val floatInfo = resolveFloatHandleInfo(controller, card.taskId)
        val effective = card.copy(inFloatList = freshFloating ?: card.inFloatList)
        val action =
            FloatPanelSwitchPolicy.action(
                taskId = card.taskId,
                packageName = card.packageName,
                inFloatList = effective.inFloatList,
                hasFloatHandleInfo = floatInfo != null,
            )
        if (action == FloatPanelSwitchPolicy.SwitchAction.UNAVAILABLE) {
            logger(Log.INFO, "FLOAT_PANEL_OPEN_UNAVAILABLE_task" + card.taskId, null)
            refreshCards()
            return
        }
        if (FloatPanelSwitchPolicy.requiresUnfloatMark(action)) {
            runCatching { markUnfloating(card.taskId) }
                .onFailure { logger(Log.WARN, "FLOAT_PANEL_UNFLOAT_MARK_FAILED_task" + card.taskId, it) }
        }
        logger(
            Log.INFO,
            "FLOAT_PANEL_SWITCH_" + action.code + "_task" + card.taskId + "_" + card.packageName,
            null,
        )
        // 实时任务被打开前只释放该卡的只读镜像/预览记录（不改动任务本身），不阻塞打开动作。
        runCatching { liveTasks.prepareForOpen(card.taskId) }
            .onFailure { logger(Log.WARN, "FLOAT_PANEL_LIVE_OPEN_PREP_FAILED_task" + card.taskId, it) }
        // 打开动作在主线程发起后立即收起面板：dismiss 播放收起动画、释放实时画面（不阻塞任务启动）。
        val opened =
            when (action) {
                FloatPanelSwitchPolicy.SwitchAction.FLOAT_HANDLE ->
                    openFloatHandleCard(effective, controller, task, floatInfo)
                FloatPanelSwitchPolicy.SwitchAction.BACKGROUND_RESUME -> {
                    logger(Log.INFO, "FLOAT_PANEL_OPEN_FALLBACK_BACKGROUND_task" + card.taskId, null)
                    openBackgroundCard(effective)
                }
                FloatPanelSwitchPolicy.SwitchAction.UNAVAILABLE -> false
            }
        if (opened) {
            logger(Log.INFO, "FLOAT_PANEL_SWITCH_OK_task" + card.taskId, null)
        } else {
            logger(Log.WARN, "FLOAT_PANEL_SWITCH_FAILED_task" + card.taskId, null)
        }
        dismiss("FLOAT_PANEL_DISMISS_CARD_OPEN")
    }

    /** 读取任务的 FloatHandleInfo：优先 getFloatHandleInfo(taskId)，再扫描贴边浮标列表。 */
    private fun resolveFloatHandleInfo(handle: Any?, taskId: Int): Any? {
        val controller = handle ?: return null
        val direct = OemReflection.call(controller, "getFloatHandleInfo", taskId)
        if (direct != null) return direct
        return (OemReflection.callNoArg(controller, "getFloatHandleInfoList") as? List<*>)
            ?.filterNotNull()
            ?.firstOrNull { readInt(it, "taskId", "getTaskId") == taskId }
    }

    /**
     * 贴边列表卡片：与手指点浮标同一个系统入口 startActivityByFloatInfo(info, "onSingleTapUp")，
     * 已提前 markUnfloating 打开可见性放行窗。打开前补齐缺失的 FloatHandleInfo/flexibleTaskInfo，
     * 并把迷你窗收贴边留下的迷你形态与 launchBounds 归一化为普通自由浮窗（state=1、清空 bounds，
     * 由系统按 appOrientation 重算）；信息不可用或系统入口失败时才回退后台恢复路径。
     */
    private fun openFloatHandleCard(
        card: FloatPanelCard,
        controller: Any?,
        task: Any,
        cachedInfo: Any?,
    ): Boolean {
        val handle = controller ?: floatHandleController()
        if (handle == null) {
            logger(Log.WARN, "FLOAT_PANEL_OPEN_FAILED_NO_CONTROLLER", null)
            return fallbackOpenBackgroundCard(card)
        }
        var info = cachedInfo ?: resolveFloatHandleInfo(handle, card.taskId)
        if (info == null) {
            val synthetic =
                runCatching { createSyntheticFloatHandleInfo(handle, card, task) }
                    .onFailure {
                        logger(Log.WARN, "FLOAT_PANEL_OPEN_FLOAT_SYNTHETIC_FAILED_task" + card.taskId, it)
                    }
                    .getOrNull()
            if (synthetic != null) {
                info = synthetic
                logger(Log.INFO, "FLOAT_PANEL_OPEN_FLOAT_SYNTHETIC_task" + card.taskId, null)
            }
        }
        val targetInfo = info
        if (targetInfo == null) {
            logger(Log.WARN, "FLOAT_PANEL_OPEN_FAILED_NO_INFO_task" + card.taskId, null)
            return fallbackOpenBackgroundCard(card)
        }
        val prepared =
            runCatching { prepareFloatHandleInfo(handle, targetInfo, card, task) }
                .onFailure {
                    logger(Log.WARN, "FLOAT_PANEL_OPEN_FLOAT_PREP_FAILED_task" + card.taskId, it)
                }
                .getOrDefault(false)
        if (!prepared) return fallbackOpenBackgroundCard(card)
        val opened = runCatching {
            val method =
                OemReflection.findMethodByArity(handle.javaClass, "startActivityByFloatInfo", 2)
                    ?: throw NoSuchMethodException("startActivityByFloatInfo")
            FloatPanelRuntime.withPanelOpenMark {
                method.invoke(handle, targetInfo, PANEL_OPEN_REASON)
            }
            true
        }.getOrElse {
            logger(Log.WARN, "FLOAT_PANEL_OPEN_FAILED_task" + card.taskId, it)
            false
        }
        if (opened) {
            logger(Log.INFO, "FLOAT_PANEL_OPEN_FLOAT_OK_task" + card.taskId, null)
            return true
        }
        return fallbackOpenBackgroundCard(card)
    }

    /**
     * 打开前补齐/归一化 FloatHandleInfo。
     *
     * 迷你窗收贴边时系统的 ExitFlexibleTaskToFloatStrategy 会把收窗形态写进信息：
     * flexibleTaskInfo.flexibleState 与 info.zoomState 为 MINI(2)，launchBounds 为迷你窗 bounds；
     * startActivityByFloatInfo 在屏幕/密度未变且 launchBounds 非空时会直接沿用该 bounds，于是
     * 恢复成迷你窗。这里按 [FloatHandleOpenRules] 判定后把非普通形态归一化为普通自由浮窗
     * state=1 并清空 launchBounds，让系统自己按 appOrientation 重算普通自由浮窗 bounds；
     * 缺少 flexibleTaskInfo 时补一份普通自由浮窗信息；方向修正仍由 startActivityByFloatInfo
     * 钩子按目标 Activity/任务方向完成。
     *
     * @return 信息可用并已就绪返回 true；无法补齐/归一化返回 false（调用方回退后台恢复）。
     */
    private fun prepareFloatHandleInfo(
        handle: Any,
        info: Any,
        card: FloatPanelCard,
        task: Any,
    ): Boolean {
        val infoFieldsFilled = fillFloatHandleInfoFields(info, card, task)
        val flexibleBefore = readFlexibleTaskInfo(info)
        val oldZoom = readInfoZoomState(info)
        val oldFlexibleState = flexibleBefore?.let(::readFlexibleState)
        val oldScale = flexibleBefore?.let(::readFlexibleScale)
        val oldBounds = flexibleBefore?.let(::readFlexibleLaunchBounds)
        val plan =
            FloatHandleOpenRules.plan(
                hasFlexibleTaskInfo = flexibleBefore != null,
                zoomState = oldZoom,
                flexibleState = oldFlexibleState,
            )
        var filledFlexible = false
        val flexible =
            flexibleBefore ?: run {
                val built = buildBareFlexibleTaskInfo(handle.javaClass.classLoader)
                if (built == null) {
                    logger(
                        Log.WARN,
                        "FLOAT_PANEL_OPEN_FLOAT_BUILD_INFO_FAILED_task" + card.taskId,
                        null,
                    )
                    return false
                }
                if (!writeFlexibleTaskInfo(info, built)) {
                    logger(
                        Log.WARN,
                        "FLOAT_PANEL_OPEN_FLOAT_WRITE_INFO_FAILED_task" + card.taskId,
                        null,
                    )
                    return false
                }
                filledFlexible = true
                built
            }
        if (plan.normalizeToOrdinary) {
            val boundsCleared = setFlexibleLaunchBounds(flexible, Rect())
            val flexibleStateSet = setFlexibleState(flexible, FloatHandleOpenRules.STATE_ORDINARY)
            val zoomStateSet = setInfoZoomState(info, FloatHandleOpenRules.STATE_ORDINARY)
            setFlexibleResizeMode(flexible, 1)
            clearFlexibleSkipFlags(flexible)
            val ok = boundsCleared && flexibleStateSet && zoomStateSet
            logger(
                if (ok) Log.INFO else Log.WARN,
                "FLOAT_PANEL_OPEN_FLOAT_NORMALIZE_task" + card.taskId +
                    "_zoom" + (oldZoom ?: -1) +
                    "_fs" + (oldFlexibleState ?: -1) +
                    "_scale" + (oldScale ?: -1f) +
                    "_b" + (oldBounds?.width() ?: -1) + "x" + (oldBounds?.height() ?: -1) +
                    "_fill" + (if (filledFlexible) 1 else 0) +
                    "_ok" + (if (ok) 1 else 0),
                null,
            )
            if (!ok) return false
        }
        if (infoFieldsFilled || filledFlexible) {
            logger(
                Log.INFO,
                "FLOAT_PANEL_OPEN_FLOAT_FILL_task" + card.taskId +
                    "_info" + (if (infoFieldsFilled) 1 else 0) +
                    "_flex" + (if (filledFlexible) 1 else 0),
                null,
            )
        }
        return true
    }

    /** 补齐 FloatHandleInfo 缺失的任务号/包名/用户/组件/方向字段；有改写返回 true。 */
    private fun fillFloatHandleInfoFields(info: Any, card: FloatPanelCard, task: Any): Boolean {
        var filled = false
        if ((readIntOrNull(info, "taskId", "getTaskId") ?: 0) <= 0 &&
            OemReflection.writeField(info, "taskId", card.taskId)
        ) {
            filled = true
        }
        val packageName =
            (OemReflection.readField(info, "packageName") as? String)
                ?: (OemReflection.callNoArg(info, "getPackageName") as? String)
        if (packageName.isNullOrBlank() &&
            OemReflection.writeField(info, "packageName", card.packageName)
        ) {
            filled = true
        }
        val infoUserId = OemReflection.readField(info, "userId") as? Int
        if (infoUserId == null || (infoUserId == 0 && card.userId > 0)) {
            val userId = taskReader.userIdOf(task).takeIf { it >= 0 } ?: card.userId
            if (OemReflection.writeField(info, "userId", userId)) filled = true
        }
        if (OemReflection.readField(info, "componentName") == null) {
            val component = componentNameForTask(task)
            if (component != null && OemReflection.writeField(info, "componentName", component)) {
                filled = true
            }
        }
        if (OemReflection.readField(info, "appOrientation") == null) {
            val orientation = OemReflection.callNoArg(task, "getOrientation") as? Int
            if (orientation != null &&
                OemReflection.writeField(info, "appOrientation", orientation)
            ) {
                filled = true
            }
        }
        return filled
    }

    /** 任务信息完全缺失时，按系统 createFloatHandleInfo 或最小字段构造一份可用的浮标信息。 */
    private fun createSyntheticFloatHandleInfo(
        handle: Any,
        card: FloatPanelCard,
        task: Any,
    ): Any? {
        val loader = handle.javaClass.classLoader ?: return null
        val flexible = buildBareFlexibleTaskInfo(loader) ?: return null
        val bounds = taskReader.boundsOf(task)
        val create = OemReflection.findMethodByArity(handle.javaClass, "createFloatHandleInfo", 4)
        var info: Any? = null
        if (create != null) {
            info =
                runCatching {
                    create.invoke(handle, flexible, bounds?.centerX() ?: 0, bounds?.top ?: 0, task)
                }.getOrNull()
        }
        if (info == null) {
            val type =
                runCatching { loader.loadClass(FLOAT_HANDLE_INFO_CLASS) }.getOrNull()
                    ?: return null
            info =
                runCatching {
                    type.getDeclaredConstructor().apply { isAccessible = true }.newInstance()
                }.getOrNull() ?: return null
            OemReflection.writeField(info, "taskId", card.taskId)
            OemReflection.writeField(info, "packageName", card.packageName)
            OemReflection.writeField(
                info,
                "userId",
                taskReader.userIdOf(task).takeIf { it >= 0 } ?: card.userId,
            )
            componentNameForTask(task)?.let {
                OemReflection.writeField(info, "componentName", it)
            }
            val orientation = OemReflection.callNoArg(task, "getOrientation") as? Int
            if (orientation != null) {
                OemReflection.writeField(info, "appOrientation", orientation)
            }
            val screenWidth = OemReflection.callNoArg(handle, "getScreenWidth") as? Int ?: 0
            val screenHeight = OemReflection.callNoArg(handle, "getScreenHeight") as? Int ?: 0
            if (bounds != null) {
                OemReflection.writeField(
                    info,
                    "side",
                    if (screenWidth > 0 && bounds.centerX() >= screenWidth / 2) 1 else 0,
                )
                if (screenHeight > 0) {
                    OemReflection.writeField(info, "scaleY", bounds.top.toFloat() / screenHeight)
                }
            }
        }
        val result = info
        writeFlexibleTaskInfo(result, flexible)
        fillFloatHandleInfoFields(result, card, task)
        return result
    }

    /** 构造空的普通自由浮窗 FlexibleTaskInfo（state=1、launchBounds 为空，由系统按方向重算）。 */
    private fun buildBareFlexibleTaskInfo(loader: ClassLoader?): Any? {
        val classLoader = loader ?: return null
        val builderClass =
            runCatching { classLoader.loadClass(FLEXIBLE_TASK_INFO_BUILDER_CLASS) }.getOrNull()
                ?: return null
        val builder =
            runCatching {
                builderClass.declaredConstructors.firstOrNull { it.parameterCount == 1 }
                    ?.apply { isAccessible = true }
                    ?.newInstance(null)
            }.getOrNull() ?: return null
        runCatching {
            builderClass.getMethod("setLaunchBounds", Rect::class.java).invoke(builder, Rect())
        }
        runCatching {
            builderClass.getMethod("setScale", Float::class.javaPrimitiveType)
                .invoke(builder, 1.0f)
        }
        runCatching {
            builderClass.getMethod("setResizeMode", Int::class.javaPrimitiveType).invoke(builder, 1)
        }
        runCatching {
            builderClass.getMethod("setFlexibleState", Int::class.javaPrimitiveType)
                .invoke(builder, FloatHandleOpenRules.STATE_ORDINARY)
        }
        runCatching {
            builderClass.getMethod("setCornerRadius", Int::class.javaPrimitiveType)
                .invoke(builder, -1)
        }
        val built =
            runCatching { builderClass.getMethod("build").invoke(builder) }.getOrNull()
                ?: return null
        setFlexibleLaunchBounds(built, Rect())
        setFlexibleState(built, FloatHandleOpenRules.STATE_ORDINARY)
        setFlexibleResizeMode(built, 1)
        return built
    }

    /** 任务顶层 Activity 的组件名，用于补齐 FloatHandleInfo.componentName。 */
    private fun componentNameForTask(task: Any): ComponentName? {
        runCatching {
            val intent =
                OemReflection.findMethodByArity(task.javaClass, "getBaseIntent", 0)
                    ?.invoke(task) as? Intent
            intent?.component
        }.getOrNull()?.let { return it }
        runCatching {
            OemReflection.findMethodByArity(task.javaClass, "getRealActivity", 0)
                ?.invoke(task) as? ComponentName
        }.getOrNull()?.let { return it }
        for (name in listOf("getTopActivity", "topRunningActivity", "getTopNonFinishingActivity")) {
            val activity =
                runCatching {
                    OemReflection.findMethodByArity(task.javaClass, name, 0)?.invoke(task)
                }.getOrNull() ?: continue
            (OemReflection.readField(activity, "mActivityComponent") as? ComponentName)
                ?.let { return it }
            val intent = OemReflection.readField(activity, "intent") as? Intent
            intent?.component?.let { return it }
        }
        return null
    }

    private fun readIntOrNull(instance: Any?, field: String, getter: String): Int? =
        (OemReflection.readField(instance, field) as? Int)
            ?: (OemReflection.callNoArg(instance, getter) as? Int)

    private fun readFlexibleTaskInfo(info: Any): Any? =
        OemReflection.readField(info, "flexibleTaskInfo")
            ?: OemReflection.readField(info, "mFlexibleTaskInfo")

    private fun writeFlexibleTaskInfo(info: Any, flexible: Any): Boolean =
        OemReflection.writeField(info, "flexibleTaskInfo", flexible) ||
            OemReflection.writeField(info, "mFlexibleTaskInfo", flexible)

    private fun readInfoZoomState(info: Any): Int? =
        readIntOrNull(info, "zoomState", "getFlexibleTaskState")

    private fun readFlexibleState(flexible: Any): Int? =
        (OemReflection.callNoArg(flexible, "getFlexibleState") as? Int)
            ?: (OemReflection.readField(flexible, "mFlexibleState") as? Int)
            ?: (OemReflection.readField(flexible, "flexibleState") as? Int)

    private fun readFlexibleScale(flexible: Any): Float? =
        (OemReflection.readField(flexible, "mScale") as? Float)
            ?: (OemReflection.callNoArg(flexible, "getScale") as? Float)

    private fun readFlexibleLaunchBounds(flexible: Any): Rect? =
        (OemReflection.callNoArg(flexible, "getLaunchBounds") as? Rect)
            ?: (OemReflection.readField(flexible, "mLaunchBounds") as? Rect)
            ?: (OemReflection.readField(flexible, "launchBounds") as? Rect)

    private fun setFlexibleLaunchBounds(flexible: Any, bounds: Rect): Boolean {
        val setter = OemReflection.findMethodByArity(flexible.javaClass, "setLaunchBounds", 1)
        if (setter != null && runCatching { setter.invoke(flexible, bounds) }.isSuccess) return true
        return OemReflection.writeField(flexible, "mLaunchBounds", bounds) ||
            OemReflection.writeField(flexible, "launchBounds", bounds)
    }

    private fun setFlexibleState(flexible: Any, state: Int): Boolean {
        val setter = OemReflection.findMethodByArity(flexible.javaClass, "setFlexibleState", 1)
        if (setter != null && runCatching { setter.invoke(flexible, state) }.isSuccess) return true
        return OemReflection.writeField(flexible, "mFlexibleState", state) ||
            OemReflection.writeField(flexible, "flexibleState", state)
    }

    private fun setFlexibleResizeMode(flexible: Any, mode: Int) {
        val setter = OemReflection.findMethodByArity(flexible.javaClass, "setResizeMode", 1)
        if (setter != null && runCatching { setter.invoke(flexible, mode) }.isSuccess) return
        OemReflection.writeField(flexible, "mResizeMode", mode)
    }

    private fun clearFlexibleSkipFlags(flexible: Any) {
        OemReflection.writeField(flexible, "mSkipPosInMemoryAdjust", false)
        OemReflection.writeField(flexible, "mSkipMemoryRectToDefault", false)
    }

    private fun setInfoZoomState(info: Any, state: Int): Boolean {
        val setter = OemReflection.findMethodByArity(info.javaClass, "setFlexibleTaskState", 1)
        if (setter != null && runCatching { setter.invoke(info, state) }.isSuccess) return true
        return OemReflection.writeField(info, "zoomState", state)
    }

    /** 贴边卡片经系统入口打开失败/缺少浮标信息时回退到后台恢复路径。 */
    private fun fallbackOpenBackgroundCard(card: FloatPanelCard): Boolean {
        logger(Log.INFO, "FLOAT_PANEL_OPEN_FALLBACK_BACKGROUND_task" + card.taskId, null)
        return openBackgroundCard(card)
    }

    /**
     * 不在贴边列表的后台/其它卡片：迷你/贴边悬挂任务走系统 switchState(task, 1) 恢复普通小窗，
     * 不可见的浮动任务同样恢复；可见的普通小窗或全屏任务在全局锁内 moveToFront 前置。
     * 返回是否已调用系统入口（面板由调用方在打开动作发起后收起）。
     */
    private fun openBackgroundCard(card: FloatPanelCard): Boolean {
        val task = findTaskById(card.taskId)
        if (task == null) {
            logger(Log.INFO, "FLOAT_PANEL_OPEN_BACKGROUND_NO_TASK_task" + card.taskId, null)
            return false
        }
        val zoomState = runCatching { taskReader.flexZoomStateOf(task) }.getOrDefault(-1)
        val flexible = runCatching { taskReader.isFlexibleScenario(task) }.getOrDefault(false)
        val visible = runCatching { taskReader.isTaskVisible(task) }.getOrDefault(false)
        val focused =
            runCatching { visible && taskReader.isTaskFocused(task) }.getOrDefault(false)
        if (focused) {
            // 已在前台也照常走前置入口（不再 no-op 短路），保证面板收起后任务处于可操作前台。
            val fronted = moveTaskToFront(task)
            logger(
                Log.INFO,
                "FLOAT_PANEL_OPEN_BACKGROUND_FOCUSED_FRONT_task" + card.taskId +
                    "_" + (if (fronted) "OK" else "FAIL"),
                null,
            )
            return true
        }
        val opened =
            when {
                zoomState == FreeformZoomState.MINI || zoomState == FreeformZoomState.READY ->
                    runCatching { actions.switchTaskToDefault(task) }.getOrDefault(false) ||
                        moveTaskToFront(task)
                flexible && !visible ->
                    runCatching { actions.switchTaskToDefault(task) }.getOrDefault(false) ||
                        moveTaskToFront(task)
                else -> moveTaskToFront(task)
            }
        if (opened) {
            logger(Log.INFO, "FLOAT_PANEL_OPEN_BACKGROUND_OK_task" + card.taskId, null)
        } else {
            logger(Log.WARN, "FLOAT_PANEL_OPEN_BACKGROUND_FAILED_task" + card.taskId, null)
        }
        return opened
    }

    private fun moveTaskToFront(task: Any): Boolean =
        try {
            val moveToFront = OemReflection.findMethodByArity(task.javaClass, "moveToFront", 1)
            if (moveToFront == null) {
                logger(Log.INFO, "FLOAT_PANEL_MOVE_TO_FRONT_NO_METHOD", null)
                false
            } else {
                val atms = OemReflection.readField(windowController, "mAtms")
                val lock = runCatching {
                    atms?.javaClass?.getMethod("getGlobalLock")?.invoke(atms)
                }.getOrNull()
                val action = Runnable {
                    runCatching { moveToFront.invoke(task, PANEL_OPEN_REASON) }
                        .onFailure { logger(Log.WARN, "FLOAT_PANEL_MOVE_TO_FRONT_FAILED", it) }
                }
                if (lock != null) synchronized(lock) { action.run() } else action.run()
                true
            }
        } catch (_: ReflectiveOperationException) {
            false
        } catch (_: RuntimeException) {
            false
        }

    /** 关闭类动作的保护名单：系统关键界面、桌面、系统包与模块自身永不关闭（模块自身可显示/点开）。 */
    private val closeProtectedPackages: Set<String> =
        GestureBarRules.CRITICAL_PACKAGES +
            GestureBarRules.LAUNCHER_PACKAGES +
            FloatPanelRules.CLOSE_PROTECTED_PACKAGES

    /**
     * 三点菜单「关闭」：真正关闭该卡片对应的应用（摘掉贴边浮标 + 系统 removeTask 移除任务并杀进程
     * + 确认同包同用户无其它任务后 forceStopPackage 停止后台运行），随后刷新列表/空态。
     */
    private fun handleCardClose(taskKey: String) {
        val card = currentCards.firstOrNull { it.taskKey == taskKey }
        if (card == null) {
            logger(Log.INFO, "FLOAT_PANEL_CLOSE_MISSING_CARD", null)
            return
        }
        closeCardTask(card, "card")
        refreshCards()
    }

    /** 三点菜单查询静音态：任务或自由窗协调器不可用时返回 null，菜单项置灰禁用。 */
    private fun queryCardMuteState(taskKey: String): Boolean? {
        val card = currentCards.firstOrNull { it.taskKey == taskKey } ?: return null
        val task = findTaskById(card.taskId) ?: return null
        val freeform = ColorOsFreeformRuntime.coordinator ?: return null
        return runCatching { freeform.isWindowMuted(task) }.getOrNull()
    }

    /**
     * 三点菜单「静音/取消静音」：复用 ColorOsWindowMuteLedger 的 per-uid 静音实现
     * （AudioService setVolumeForUid 与 WindowMuteEvents 自动恢复），不另建静音状态。
     */
    private fun handleCardMute(taskKey: String) {
        val card = currentCards.firstOrNull { it.taskKey == taskKey }
        if (card == null) {
            logger(Log.WARN, "FLOAT_PANEL_MUTE_FAILED_NO_CARD", null)
            return
        }
        val task = findTaskById(card.taskId)
        if (task == null) {
            logger(Log.WARN, "FLOAT_PANEL_MUTE_FAILED_task" + card.taskId + "_NO_TASK", null)
            return
        }
        val freeform = ColorOsFreeformRuntime.coordinator
        if (freeform == null) {
            logger(Log.WARN, "FLOAT_PANEL_MUTE_FAILED_task" + card.taskId + "_NO_COORDINATOR", null)
            return
        }
        val muted =
            runCatching { freeform.toggleWindowMute(task) }.getOrElse { caught ->
                logger(
                    Log.WARN,
                    "FLOAT_PANEL_MUTE_FAILED_task" + card.taskId + "_" + caught.javaClass.simpleName,
                    caught,
                )
                return
            }
        if (muted == null) {
            logger(
                Log.WARN,
                "FLOAT_PANEL_MUTE_FAILED_task" + card.taskId + "_" + card.packageName,
                null,
            )
            return
        }
        if (muted) {
            ModuleLog.infoRepeatable("FLOAT_PANEL_MUTE_task" + card.taskId + "_" + card.packageName)
        } else {
            ModuleLog.infoRepeatable("FLOAT_PANEL_UNMUTE_task" + card.taskId + "_" + card.packageName)
        }
    }

    /** 按任务号找 Task：优先焦点显示任务树，回退 RootWindowContainer.anyTaskForId。 */
    private fun findTaskById(taskId: Int): Any? {
        runCatching { taskReader.tasksOfFocusedDisplay() }
            .getOrNull()
            ?.firstOrNull {
                runCatching { taskReader.taskIdOf(it) == taskId }.getOrDefault(false)
            }
            ?.let { return it }
        return runCatching {
            val atms = OemReflection.readField(windowController, "mAtms")
            val root = OemReflection.readField(atms, "mRootWindowContainer")
            OemReflection.call(root, "anyTaskForId", taskId, 0)
        }.getOrNull()
    }

    /**
     * 底部「清除」：按系统正常退回后台的方式处理每张卡片——只解除灵动窗口/贴边浮标收纳关系
     * （摘掉贴边浮标/unfloat、清待收标记、释放只读实时预览），不 removeTask、不 forceStopPackage；
     * 任务与进程保留在系统后台/最近任务中，下次打开为热启动。安全门禁与三点菜单「关闭」共用。
     */
    private fun handleClearAll() {
        if (!visible) return
        val targets = currentCards
        if (targets.isEmpty()) {
            logger(Log.INFO, "FLOAT_PANEL_CLEAR_EMPTY", null)
            return
        }
        ModuleLog.infoRepeatable("FLOAT_PANEL_CLEAR_BEGIN_n" + targets.size)
        var cleared = 0
        targets.forEach { card ->
            if (finishCardTask(card, "clear", FloatPanelClosePolicy.Mode.CLEAR)) cleared++
        }
        ModuleLog.infoRepeatable(
            "FLOAT_PANEL_CLEAR_DONE_cleared" + cleared + "_of" + targets.size,
        )
        if (visible) refreshCards()
    }

    /**
     * 三点菜单「关闭」：真正关闭一张卡片对应的应用（mode=CLOSE）。
     *
     * 1. 按 [FloatPanelClosePolicy] 做安全门禁（有效任务/包名/用户、模块启用且未锁屏、
     *    非系统关键包/桌面、任务包名与用户一致）；
     * 2. 先挂 [TaskCloseGuard]（任务号级）阻止后台挂机拦截这次退出，
     *    清贴边待收标记并通知贴边保活解除浮标态；
     * 3. 摘掉贴边浮标（FloatHandleController.removeFloatHandle(taskId, task, true, 2)）；
     * 4. 调系统 removeTask 结束目标任务（killProcess=true、removeFromRecents=true）；
     * 5. 确认同包同用户已无其它任务时调 forceStopPackage 停止应用进程/服务，
     *    确保不再后台运行；同包还有其它任务（或任务树读取失败）时跳过以免误杀；
     * 6. 短延迟复核任务是否真的消失，仍在则补发一次 removeTask，仍未消失再兜底 forceStop。
     */
    private fun closeCardTask(card: FloatPanelCard, source: String): Boolean =
        finishCardTask(card, source, FloatPanelClosePolicy.Mode.CLOSE)

    /**
     * 卡片动作统一入口：门禁/解除后台挂机保活/摘浮标/释放实时预览对「关闭」与「清除」共用；
     * 只有 mode=CLOSE 才进入 removeTask / forceStopPackage / 移除复核，mode=CLEAR 摘完浮标并按任务号
     * 释放挂机保活（移除挂机记录/pending/放行窗/豁免，守卫不再拦截，交还系统正常后台生命周期）即返回，
     * 任务与进程原样保留在后台/最近任务（下次打开为热启动）。
     */
    private fun finishCardTask(
        card: FloatPanelCard,
        source: String,
        mode: FloatPanelClosePolicy.Mode,
    ): Boolean {
        val tag =
            if (mode == FloatPanelClosePolicy.Mode.CLOSE) "FLOAT_PANEL_CLOSE" else "FLOAT_PANEL_CLEAR"
        val task = findTaskById(card.taskId)
        val taskPackage = task?.let { runCatching { taskReader.packageOfTask(it) }.getOrNull() }
        val taskUserId = task?.let { runCatching { taskReader.userIdOf(it) }.getOrDefault(-1) } ?: -1
        val moduleActive = runCatching { environment.isModuleActive(refreshKeyguard = true) }.getOrDefault(false)
        val unlocked = runCatching { environment.isDeviceUnlocked(refreshKeyguard = true) }.getOrDefault(false)
        val reject =
            FloatPanelClosePolicy.rejectReason(
                taskId = card.taskId,
                packageName = card.packageName,
                cardUserId = card.userId,
                taskPackage = taskPackage,
                taskUserId = taskUserId,
                moduleActive = moduleActive,
                unlocked = unlocked,
                protectedPackages = closeProtectedPackages,
            )
        if (reject != null) {
            ModuleLog.infoRepeatable(
                tag + "_SKIPPED_" + reject.code + "_task" + card.taskId + "_" + source,
            )
            return false
        }
        val userId = if (taskUserId >= 0) taskUserId else card.userId
        ModuleLog.infoRepeatable(
            tag + "_BEGIN_task" + card.taskId + "_" + card.packageName +
                "_from" + source + "_u" + userId,
        )
        if (FloatPanelClosePolicy.shouldRemoveTask(mode)) {
            TaskCloseGuard.begin(card.taskId)
        }
        runCatching { clearPendingDock(card.packageName, card.taskId) }
        // 先按任务号精确解除后台挂机/保活关系：移除挂机记录、标记释放、清 pending/放行窗并在
        // 同包无其它贴边任务时撤销省电与 Hans 豁免；只清理模块状态，不动任务/进程/其它任务。
        val keepAliveReleased =
            if (FloatPanelClosePolicy.shouldReleaseKeepAlive(mode)) {
                runCatching { releaseKeepAlive(card.taskId, card.packageName) }.getOrDefault(false)
            } else {
                false
            }
        ModuleLog.infoRepeatable(
            tag + "_KEEP_ALIVE_" + (if (keepAliveReleased) "RELEASED" else "FAILED") +
                "_task" + card.taskId + "_" + card.packageName,
        )
        runCatching { markUnfloating(card.taskId) }
        // 动作前先释放该任务的只读实时预览/镜像记录（不改动任务本身），再走原有摘浮标/关闭路径。
        val livePrepFailCode =
            if (mode == FloatPanelClosePolicy.Mode.CLOSE) {
                "FLOAT_PANEL_LIVE_CLOSE_PREP_FAILED_task"
            } else {
                "FLOAT_PANEL_CLEAR_LIVE_PREP_FAILED_task"
            }
        runCatching { liveTasks.prepareForClose(card.taskId) }
            .onFailure { logger(Log.WARN, livePrepFailCode + card.taskId, it) }
        val floatRemoved = removeFloatHandleForCard(card)
        ModuleLog.infoRepeatable(
            tag + "_FLOAT_" + (if (floatRemoved) "REMOVED" else "SKIP") +
                "_task" + card.taskId,
        )
        if (!FloatPanelClosePolicy.shouldRemoveTask(mode)) {
            // 清除：只摘浮标/unfloat，保留任务与进程在系统后台/最近任务；不 removeTask、不 forceStop、不复核。
            // 标记 cleared 排除：紧随其后的 refreshCards 及后续面板重开/刷新都不再把该任务当候选卡片加回。
            markCleared(card.taskId, card.packageName)
            ModuleLog.infoRepeatable(
                tag + "_KEEP_TASK_task" + card.taskId + "_" + card.packageName +
                    (if (floatRemoved) "_UNFLOATED" else "_NO_FLOAT_HANDLE"),
            )
            deliverBackgroundLifecycle(card, task)
            return true
        }
        if (task != null) {
            val removeRequested =
                runCatching { actions.removeTask(task, CLOSE_REASON) }.getOrDefault(false)
            if (removeRequested) {
                ModuleLog.infoRepeatable(tag + "_REMOVE_TASK_task" + card.taskId)
            } else {
                ModuleLog.warn(tag + "_REMOVE_TASK_FAILED_task" + card.taskId)
            }
        } else {
            ModuleLog.infoRepeatable(tag + "_TASK_GONE_task" + card.taskId)
        }
        val otherTask =
            runCatching {
                taskReader.hasOtherTaskOfPackage(card.packageName, userId, card.taskId)
            }.getOrNull()
        if (FloatPanelClosePolicy.shouldStopProcess(mode) && FloatPanelClosePolicy.shouldForceStop(otherTask)) {
            val stopped =
                runCatching { actions.stopPackageProcess(card.packageName, userId) }.getOrDefault(false)
            if (stopped) {
                ModuleLog.infoRepeatable(
                    tag + "_FORCE_STOP_task" + card.taskId + "_" +
                        card.packageName + "#u" + userId,
                )
            } else {
                ModuleLog.warn(
                    tag + "_FORCE_STOP_FAILED_task" + card.taskId + "_" + card.packageName,
                )
            }
        } else {
            ModuleLog.infoRepeatable(
                tag + "_SKIP_FORCE_STOP_task" + card.taskId +
                    "_other" + (if (otherTask == true) 1 else if (otherTask == null) "unknown" else 0),
            )
        }
        if (task != null && FloatPanelClosePolicy.shouldVerifyRemoval(mode)) {
            scheduleCloseVerify(card, userId, attempt = 1)
        }
        return true
    }

    /** 关闭后的短延迟复核：任务仍在则补发一次 removeTask，仍未消失再按安全条件兜底 forceStop。 */
    private fun scheduleCloseVerify(card: FloatPanelCard, userId: Int, attempt: Int) {
        handler.postDelayed(
            {
                val task = findTaskById(card.taskId)
                if (task == null) {
                    ModuleLog.infoRepeatable("FLOAT_PANEL_CLOSE_VERIFIED_task" + card.taskId)
                    return@postDelayed
                }
                if (FloatPanelClosePolicy.shouldRetryRemoval(attempt)) {
                    ModuleLog.infoRepeatable(
                        "FLOAT_PANEL_CLOSE_RETRY_task" + card.taskId + "_n" + (attempt + 1),
                    )
                    TaskCloseGuard.begin(card.taskId)
                    runCatching { actions.removeTask(task, CLOSE_REASON) }
                    scheduleCloseVerify(card, userId, attempt + 1)
                    if (visible) refreshCards()
                    return@postDelayed
                }
                ModuleLog.warn(
                    "FLOAT_PANEL_CLOSE_STILL_EXISTS_task" + card.taskId + "_" + card.packageName,
                )
                val otherTask =
                    runCatching {
                        taskReader.hasOtherTaskOfPackage(card.packageName, userId, card.taskId)
                    }.getOrNull()
                if (FloatPanelClosePolicy.shouldForceStop(otherTask)) {
                    val stopped =
                        runCatching { actions.stopPackageProcess(card.packageName, userId) }
                            .getOrDefault(false)
                    ModuleLog.infoRepeatable(
                        "FLOAT_PANEL_CLOSE_FORCE_STOP_FALLBACK_task" + card.taskId +
                            "_" + (if (stopped) "OK" else "FAIL"),
                    )
                }
                if (visible) refreshCards()
            },
            FloatPanelClosePolicy.REMOVE_RETRY_DELAY_MS,
        )
    }

    /**
     * 清除后把目标任务交还系统正常后台生命周期。
     *
     * 后台挂机期间守卫会拦截 pause/stop（服务端用 fake pause 补完状态，客户端从未收到 onPause/onStop），
     * 清除仅解除挂机会让应用保持客户端 RESUMED 继续播放；这里对目标任务的顶层 ActivityRecord：
     * 1. 按 [FloatPanelBackgroundPolicy] 判定（跳过当前焦点/顶层 resumed/已停止/未附着/正在结束的任务）；
     * 2. setVisibleRequested(false) 清掉可能残留的可见请求；
     * 3. 通过主线程 Handler 顺序投递（不持 ATMS 全局锁）调用系统 TaskFragment.startPausing(
     *    userLeaving=false, uiSleeping=false, pausing=record, resuming=null, reason) 发起真实 pause 事务：
     *    客户端收到 onPause → 回 activityPaused → 系统 completePause 在不可见时 addToStopping →
     *    正常 stopIfPossible 下发 onStop；
     * 4. 短延迟复核，客户端仍未停止且任务已 PAUSED 时补一次系统 stopIfPossible 兜底。
     * 全程不 removeTask / forceStopPackage，只作用于目标 taskId；若应用本身是允许后台播放的音乐类，
     * onStop 后仍由其自身/系统策略决定是否继续，不做硬杀。
     *
     * 锁/线程加固：绝不在 ATMS 全局锁内做反射调用（避免 system_server 关键路径长临界区/锁序风险）；
     * 先加入在主任务集合防重入，再 post 到主线程顺序执行，调用均 runCatching 兜底；3s 超时自动清理
     * 在途标记，不阻塞调用方/清除流程。
     */
    private fun deliverBackgroundLifecycle(card: FloatPanelCard, task: Any?) {
        if (!backgroundDeliveryInFlight.add(card.taskId)) {
            ModuleLog.infoRepeatable(
                "FLOAT_PANEL_CLEAR_BACKGROUND_SKIP_task" + card.taskId + "_IN_FLIGHT",
            )
            return
        }
        handler.postDelayed(
            {
                runCatching { deliverBackgroundLifecycleNow(card, task) }
                    .onFailure {
                        backgroundDeliveryInFlight.remove(card.taskId)
                        logger(
                            Log.WARN,
                            "FLOAT_PANEL_CLEAR_BACKGROUND_FAILED_task" + card.taskId + "_EXCEPTION",
                            it,
                        )
                    }
            },
            CLEAR_BACKGROUND_DISPATCH_DELAY_MS,
        )
        handler.postDelayed(
            { backgroundDeliveryInFlight.remove(card.taskId) },
            CLEAR_BACKGROUND_INFLIGHT_TIMEOUT_MS,
        )
    }

    /** 主线程顺序执行的后台生命周期交付主体（不持 ATMS 全局锁、不阻塞）。 */
    private fun deliverBackgroundLifecycleNow(card: FloatPanelCard, task: Any?) {
        val targetTask = task ?: findTaskById(card.taskId)
        if (targetTask == null) {
            ModuleLog.infoRepeatable("FLOAT_PANEL_CLEAR_BACKGROUND_SKIP_task" + card.taskId + "_NO_TASK")
            return
        }
        val record = topActivityRecordOfTask(targetTask)
        if (record == null) {
            ModuleLog.infoRepeatable("FLOAT_PANEL_CLEAR_BACKGROUND_SKIP_task" + card.taskId + "_NO_ACTIVITY")
            return
        }
        val stateName = recordStateName(record)
        val attached =
            runCatching {
                (OemReflection.callNoArg(record, "attachedToProcess") as? Boolean)
                    ?: (OemReflection.readField(record, "app") != null)
            }.getOrDefault(false)
        val clientStopped = OemReflection.readField(record, "mAppStopped") == true
        val finishing = OemReflection.readField(record, "finishing") == true
        val targetFocused =
            runCatching { (OemReflection.callNoArg(targetTask, "isFocused") as? Boolean) ?: false }
                .getOrDefault(false)
        val topResumed = topResumedTaskId()
        val skipReason =
            FloatPanelBackgroundPolicy.skipReason(
                targetTaskId = card.taskId,
                targetFocused = targetFocused,
                topResumedTaskId = topResumed,
                recordState = stateName,
                attachedToProcess = attached,
                clientStopped = clientStopped,
                finishing = finishing,
            )
        val action =
            FloatPanelBackgroundPolicy.decide(
                targetTaskId = card.taskId,
                targetFocused = targetFocused,
                topResumedTaskId = topResumed,
                recordState = stateName,
                attachedToProcess = attached,
                clientStopped = clientStopped,
                finishing = finishing,
            )
        if (action != FloatPanelBackgroundPolicy.Action.DELIVER_PAUSE || skipReason != null) {
            ModuleLog.infoRepeatable(
                "FLOAT_PANEL_CLEAR_BACKGROUND_SKIP_task" + card.taskId + "_" +
                    (skipReason ?: "SKIP"),
            )
            return
        }
        // 游戏保活可能仍保留可见请求：先清掉，保证 completePause 后转入 stopping（主线程顺序调用、不持全局锁）。
        runCatching { OemReflection.callBoolean(record, "setVisibleRequested", false) }
        val taskFragment = OemReflection.callNoArg(record, "getTaskFragment")
        val delivered = invokeStartPausing(record, taskFragment)
        if (delivered) {
            ModuleLog.infoRepeatable(
                "FLOAT_PANEL_CLEAR_BACKGROUND_DELIVER_task" + card.taskId + "_" +
                    card.packageName + "_state" + (stateName ?: "UNKNOWN"),
            )
            scheduleBackgroundVerify(card, record, attempt = 1)
        } else {
            val stopped = invokeStopIfPossible(record)
            ModuleLog.infoRepeatable(
                "FLOAT_PANEL_CLEAR_BACKGROUND_FAILED_task" + card.taskId + "_state" +
                    (stateName ?: "UNKNOWN") + (if (stopped) "_FALLBACK_STOP" else "_NO_FALLBACK"),
            )
            if (stopped) scheduleBackgroundVerify(card, record, attempt = 2)
        }
    }

    /** 目标 Task 的顶层非结束 ActivityRecord（按可靠性依次尝试系统 Task 访问器）。 */
    private fun topActivityRecordOfTask(task: Any): Any? {
        val names =
            listOf(
                "getTopNonFinishingActivity",
                "getTopActivity",
                "topRunningActivity",
                "getRootActivity",
            )
        for (name in names) {
            val record = OemReflection.callNoArg(task, name)
            if (record != null) return record
        }
        return null
    }

    /** ActivityRecord 当前状态名（STATE 枚举名）；取不到返回 null。 */
    private fun recordStateName(record: Any): String? =
        (OemReflection.readField(record, "mState") as? Enum<*>)?.name
            ?: ((OemReflection.callNoArg(record, "getState") as? Enum<*>)?.name)

    /** ActivityRecord 所属任务号。 */
    private fun recordTaskIdOf(record: Any?): Int {
        val task =
            OemReflection.readField(record, "task")
                ?: OemReflection.readField(record, "mTask")
                ?: OemReflection.callNoArg(record, "getTask")
                ?: return -1
        return (OemReflection.readField(task, "mTaskId") as? Int) ?: -1
    }

    /** 当前顶层焦点任务上 resumed/top Activity 的任务号；取不到返回 -1。 */
    private fun topResumedTaskId(): Int =
        runCatching {
            val atms = OemReflection.readField(windowController, "mAtms") ?: return@runCatching -1
            val root = OemReflection.readField(atms, "mRootWindowContainer") ?: return@runCatching -1
            val topRootTask =
                OemReflection.callNoArg(root, "getTopDisplayFocusedRootTask")
                    ?: return@runCatching -1
            val top =
                OemReflection.callNoArg(topRootTask, "getTopResumedActivity")
                    ?: OemReflection.callNoArg(topRootTask, "topRunningActivity")
                    ?: return@runCatching -1
            recordTaskIdOf(top)
        }.getOrDefault(-1)

    /**
     * 主线程顺序调用系统 TaskFragment.startPausing（真实客户端 pause 事务）；不持 ATMS 全局锁。
     * 异常/方法缺失返回 false，由调用方走 stopIfPossible 兜底。
     */
    private fun invokeStartPausing(record: Any, taskFragment: Any?): Boolean {
        val fragment = taskFragment ?: return false
        return runCatching {
            val method =
                OemReflection.findMethod(
                    fragment.javaClass,
                    "startPausing",
                    java.lang.Boolean.TYPE,
                    java.lang.Boolean.TYPE,
                    record.javaClass,
                    record.javaClass,
                    String::class.java,
                ) ?: OemReflection.findMethodByArity(fragment.javaClass, "startPausing", 5)
                    ?: return@runCatching false
            method.invoke(fragment, false, false, record, null, CLEAR_BACKGROUND_REASON)
            true
        }.getOrDefault(false)
    }

    /** 主线程顺序调用系统 ActivityRecord.stopIfPossible（兜底下发 onStop）；不持 ATMS 全局锁。 */
    private fun invokeStopIfPossible(record: Any): Boolean =
        runCatching {
            val method = OemReflection.findMethod(record.javaClass, "stopIfPossible")
                ?: return@runCatching false
            method.invoke(record)
            true
        }.getOrDefault(false)

    /**
     * 清除后台生命周期复核：确认客户端收到 onStop（mAppStopped 或状态 STOPPING/STOPPED）；
     * 若 pause 回调后停在 PAUSED 且客户端仍未停止、任务仍未回前台，补一次系统 stopIfPossible。
     */
    private fun scheduleBackgroundVerify(card: FloatPanelCard, record: Any, attempt: Int) {
        handler.postDelayed(
            {
                val state = recordStateName(record)
                val clientStopped = OemReflection.readField(record, "mAppStopped") == true
                if (clientStopped ||
                    state == "STOPPING" ||
                    state == "STOPPED" ||
                    state == "DESTROYED"
                ) {
                    ModuleLog.infoRepeatable(
                        "FLOAT_PANEL_CLEAR_BACKGROUND_VERIFY_task" + card.taskId +
                            "_state" + (state ?: "UNKNOWN") +
                            "_clientStopped" + (if (clientStopped) 1 else 0),
                    )
                    return@postDelayed
                }
                if (attempt == 1 && state == "PAUSING") {
                    // 客户端 pause 回调还在途中：再等一轮。
                    scheduleBackgroundVerify(card, record, attempt = 2)
                    return@postDelayed
                }
                if (attempt == 1 && state == "PAUSED") {
                    val task = OemReflection.readField(record, "task")
                        ?: OemReflection.readField(record, "mTask")
                    val targetFocused =
                        task != null &&
                            (OemReflection.callNoArg(task, "isFocused") as? Boolean) == true
                    val finishing = OemReflection.readField(record, "finishing") == true
                    if (!targetFocused && !finishing && topResumedTaskId() != card.taskId) {
                        val stopped = invokeStopIfPossible(record)
                        ModuleLog.infoRepeatable(
                            "FLOAT_PANEL_CLEAR_BACKGROUND_FALLBACK_STOP_task" + card.taskId +
                                "_state" + state + (if (stopped) "_OK" else "_FAIL"),
                        )
                        if (stopped) {
                            scheduleBackgroundVerify(card, record, attempt = 2)
                            return@postDelayed
                        }
                    }
                }
                ModuleLog.infoRepeatable(
                    "FLOAT_PANEL_CLEAR_BACKGROUND_VERIFY_task" + card.taskId +
                        "_state" + (state ?: "UNKNOWN") +
                        "_clientStopped" + (if (clientStopped) 1 else 0),
                )
            },
            CLEAR_BACKGROUND_VERIFY_DELAY_MS,
        )
    }

    /** 移除一张卡片对应的贴边浮标：FloatHandleController.removeFloatHandle(taskId, task, true, 2)。 */
    private fun removeFloatHandleForCard(card: FloatPanelCard): Boolean {
        val controller = floatHandleController() ?: return false
        val inFloat =
            OemReflection.call(controller, "isInFloatingList", card.taskId) as? Boolean
        if (inFloat == false) {
            logger(Log.INFO, "FLOAT_PANEL_REMOVE_SKIP_NOT_FLOAT_task" + card.taskId, null)
            return false
        }
        val task = findTaskById(card.taskId)
        return runCatching {
            val method =
                OemReflection.findMethodByArity(controller.javaClass, "removeFloatHandle", 4)
                    ?: throw NoSuchMethodException("removeFloatHandle")
            method.invoke(controller, card.taskId, task, true, REMOVE_FLAG_CLOSE)
            true
        }.getOrElse {
            logger(Log.WARN, "FLOAT_PANEL_REMOVE_FAILED_task" + card.taskId, it)
            false
        }
    }

    // ---- 应用信息与静态快照（后台线程读取，主线程应用） ----

    private fun scheduleLoads(cards: List<FloatPanelCard>) {
        cards.forEach { card ->
            val key = card.instanceKey
            if (!visualCache.containsKey(key) && pendingVisuals.add(key)) {
                val packageName = card.packageName
                val userId = card.userId
                executor.execute {
                    val visual = runCatching { loadVisual(packageName, userId) }.getOrNull()
                    handler.post {
                        pendingVisuals.remove(key)
                        if (visual == null) {
                            logger(Log.INFO, "FLOAT_PANEL_APPINFO_MISS_" + packageName, null)
                            return@post
                        }
                        visualCache[key] = visual
                        if (visible) {
                            window?.updateVisual(card.taskKey, visual.label, visual.icon)
                        }
                    }
                }
            }
            val taskId = card.taskId
            if (!snapshotCache.containsKey(taskId) && pendingSnapshots.add(taskId)) {
                executor.execute {
                    val bitmap = runCatching { loadSnapshot(taskId) }.getOrNull()
                    handler.post {
                        pendingSnapshots.remove(taskId)
                        if (bitmap == null) {
                            // 隐藏/贴边任务 takeTaskSnapshot 返回 null 属预期，不当异常，走占位。
                            logger(Log.INFO, "FLOAT_PANEL_SNAPSHOT_MISS_task" + taskId, null)
                            return@post
                        }
                        snapshotCache[taskId] = bitmap
                        if (visible) {
                            window?.updateSnapshot(card.taskKey, bitmap)
                        }
                    }
                }
            }
        }
    }

    /**
     * 应用名与图标：优先 LauncherApps（按 UserHandle 取分身/主应用），失败退回目标用户/本进程
     * PackageManager，再失败显示包名与系统默认图标。
     */
    private fun loadVisual(packageName: String, userId: Int): FloatPanelVisual {
        val densityDpi = context.resources.displayMetrics.densityDpi
        val launcherApps = runCatching { context.getSystemService(LauncherApps::class.java) }.getOrNull()
        val user = runCatching { UserHandle.getUserHandleForUid(userId * PER_USER_RANGE) }.getOrNull()
        var label: String? = null
        var icon: Drawable? = null
        if (launcherApps != null && user != null) {
            val appInfo = runCatching { launcherApps.getApplicationInfo(packageName, 0, user) }.getOrNull()
            if (appInfo != null) {
                label = runCatching { appInfo.loadLabel(context.packageManager)?.toString() }.getOrNull()
                // 带角标图标来自 LauncherActivityInfo（ApplicationInfo 没有 getBadgedIcon）。
                val launchInfo =
                    runCatching { launcherApps.getActivityList(packageName, user)?.firstOrNull() }.getOrNull()
                icon = launchInfo?.let { runCatching { it.getBadgedIcon(densityDpi) }.getOrNull() }
                    ?: runCatching { appInfo.loadIcon(context.packageManager) }.getOrNull()
            }
        }
        val userContext =
            if (userId > 0 && user != null) OemReflection.contextAsUser(context, user) else null
        val pm = userContext?.packageManager ?: context.packageManager
        if (label.isNullOrBlank() || icon == null) {
            val appInfo = runCatching { pm.getApplicationInfo(packageName, 0) }.getOrNull()
            if (appInfo != null) {
                if (label.isNullOrBlank()) {
                    label = runCatching { pm.getApplicationLabel(appInfo).toString() }.getOrNull()
                }
                if (icon == null) {
                    icon = runCatching { pm.getApplicationIcon(appInfo) }.getOrNull()
                        ?: runCatching { appInfo.loadIcon(pm) }.getOrNull()
                }
            }
        }
        val finalLabel = label?.takeIf { it.isNotBlank() } ?: packageName
        val finalIcon =
            icon ?: runCatching { context.getDrawable(android.R.drawable.sym_def_app_icon) }.getOrNull()
        val bitmap = finalIcon?.let { runCatching { drawableToBitmap(it, ICON_PX) }.getOrNull() }
        if (bitmap == null) {
            logger(Log.INFO, "FLOAT_PANEL_ICON_FALLBACK_" + packageName, null)
        }
        return FloatPanelVisual(finalLabel, bitmap)
    }

    private fun drawableToBitmap(drawable: Drawable, sizePx: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bitmap)
        drawable.setBounds(0, 0, sizePx, sizePx)
        drawable.draw(canvas)
        return bitmap
    }

    /**
     * 动态刷新静态快照（实时抓帧不可用时的降级）：后台优先 takeTaskSnapshot 新抓，
     * 失败回退 TaskSnapshotManager 缓存；主线程仅在内容变化时更新卡片静态 ImageView。
     */
    private fun dynamicRefreshSnapshot(taskKey: String, taskId: Int) {
        if (!visible) return
        executor.execute {
            val bitmap = runCatching { loadSnapshot(taskId, preferFresh = true) }.getOrNull()
            handler.post {
                if (!visible) return@post
                if (bitmap == null) {
                    ModuleLog.infoRepeatable("FLOAT_PANEL_LIVE_DYNAMIC_MISS_task" + taskId)
                    return@post
                }
                val previous = snapshotCache[taskId]
                val same =
                    previous != null &&
                        previous.width == bitmap.width &&
                        previous.height == bitmap.height &&
                        runCatching { previous.sameAs(bitmap) }.getOrDefault(false)
                if (same) {
                    ModuleLog.infoRepeatable(
                        "FLOAT_PANEL_LIVE_DYNAMIC_SAME_task" + taskId +
                            "_w" + bitmap.width + "h" + bitmap.height,
                    )
                    return@post
                }
                snapshotCache[taskId] = bitmap
                window?.updateSnapshot(taskKey, bitmap)
                ModuleLog.infoRepeatable(
                    "FLOAT_PANEL_LIVE_DYNAMIC_CHANGED_task" + taskId +
                        "_w" + bitmap.width + "h" + bitmap.height,
                )
            }
        }
    }

    /**
     * 静态缩略图：默认先读 TaskSnapshotManager 缓存/磁盘，再对可见任务 takeTaskSnapshot 新抓；
     * 动态刷新（preferFresh=true）时相反：先尝试新抓（不可见任务返回 null），失败再读缓存。
     * 任何一步失败或返回 null 都返回 null（调用方显示应用图标占位），不向上抛。
     */
    private fun loadSnapshot(taskId: Int, preferFresh: Boolean = false): Bitmap? {
        val managerClass =
            runCatching { Class.forName(TASK_SNAPSHOT_MANAGER_CLASS, false, loader) }.getOrNull()
                ?: return null
        val manager = runCatching {
            OemReflection.findMethod(managerClass, "getInstance")?.invoke(null)
        }.getOrNull() ?: return null
        val anyResolution = readStaticInt(managerClass, "RESOLUTION_ANY", 3)
        val readCache = {
            runCatching {
                OemReflection.findMethod(
                    managerClass,
                    "getTaskSnapshot",
                    Int::class.javaPrimitiveType!!,
                    Int::class.javaPrimitiveType!!,
                )?.invoke(manager, taskId, anyResolution)
            }.getOrNull()
        }
        val takeFresh = {
            runCatching {
                OemReflection.findMethod(
                    managerClass,
                    "takeTaskSnapshot",
                    Int::class.javaPrimitiveType!!,
                    Boolean::class.javaPrimitiveType!!,
                )?.invoke(manager, taskId, true)
            }.getOrNull()
        }
        var snapshot: Any?
        var source: String
        if (preferFresh) {
            snapshot = takeFresh()
            source = "take"
            if (snapshot == null || !isSnapshotUsable(snapshot)) {
                snapshot = readCache()
                source = "cache"
            }
        } else {
            snapshot = readCache()
            source = "cache"
            if (snapshot == null || !isSnapshotUsable(snapshot)) {
                snapshot = takeFresh()
                source = "take"
            }
        }
        val usable = snapshot?.takeIf { isSnapshotUsable(it) } ?: return null
        val wrapped = runCatching {
            OemReflection.findMethodByArity(usable.javaClass, "wrapToBitmap", 0)
                ?.invoke(usable) as? Bitmap
        }.getOrNull() ?: return null
        val copied =
            runCatching { copySnapshotToSoftwareBitmap(wrapped) }
                .getOrNull()
                ?.takeIf { it.width > 0 && it.height > 0 && !it.isRecycled }
                ?: return null
        logger(
            Log.INFO,
            "FLOAT_PANEL_SNAPSHOT_HIT_" + source + "_task" + taskId +
                "_w" + copied.width + "h" + copied.height,
            null,
        )
        return copied
    }

    private fun isSnapshotUsable(snapshot: Any): Boolean {
        val valid = runCatching {
            OemReflection.findMethodByArity(snapshot.javaClass, "isBufferValid", 0)
                ?.invoke(snapshot) as? Boolean
        }.getOrNull()
        if (valid != null) return valid
        val buffer = runCatching {
            OemReflection.findMethodByArity(snapshot.javaClass, "getHardwareBuffer", 0)
                ?.invoke(snapshot)
        }.getOrNull()
        return buffer != null
    }

    /**
     * 把 wrapToBitmap 的硬件位图复制到软件位图（Canvas 不能把硬件位图画进软件 Canvas），
     * 并按最长边 [MAX_SNAPSHOT_SIDE_PX] 降采样；不调用 TaskSnapshot.closeBuffer（由管理器引用计数管理）。
     */
    private fun copySnapshotToSoftwareBitmap(source: Bitmap): Bitmap {
        val software =
            if (source.config == Bitmap.Config.HARDWARE) {
                source.copy(Bitmap.Config.ARGB_8888, false)
                    ?: throw IllegalStateException("hardware snapshot copy failed")
            } else {
                source
            }
        val width = software.width
        val height = software.height
        if (width <= 0 || height <= 0) throw IllegalStateException("snapshot bitmap empty")
        val scale = minOf(1f, MAX_SNAPSHOT_SIDE_PX.toFloat() / maxOf(width, height))
        if (scale >= 1f) return software
        val targetWidth = maxOf(1, (width * scale).roundToInt())
        val targetHeight = maxOf(1, (height * scale).roundToInt())
        val scaled = Bitmap.createScaledBitmap(software, targetWidth, targetHeight, true)
        if (scaled !== software && software !== source) software.recycle()
        return scaled
    }

    private fun readStaticInt(type: Class<*>, name: String, fallback: Int): Int =
        runCatching { type.getField(name).getInt(null) }.getOrDefault(fallback)

    private companion object {
        const val FLOAT_LISTENER_CLASS =
            "com.android.server.wm.FloatHandleController\$IHandleViewStateChangeListener"
        const val TASK_SNAPSHOT_MANAGER_CLASS = "android.window.TaskSnapshotManager"
        const val FLOAT_HANDLE_INFO_CLASS = "com.android.server.wm.floathandle.FloatHandleInfo"
        const val FLEXIBLE_TASK_INFO_BUILDER_CLASS = "com.android.server.wm.FlexibleTaskInfo\$Builder"
        const val PER_USER_RANGE = 100_000
        const val ICON_PX = 144
        const val MAX_SNAPSHOT_SIDE_PX = 480
        const val KEPT_ORDER_BASE = 10_000
        const val TASK_ORDER_BASE = 20_000
        const val REFRESH_DEBOUNCE_MS = 120L
        const val PANEL_OPEN_REASON = "onSingleTapUp"
        const val REMOVE_FLAG_CLOSE = 2
        /** 关闭卡片时写进系统 removeTask 的原因串，便于在系统日志里区分。 */
        const val CLOSE_REASON = "FreeFloatPanelClose"
        /** 清除后向系统补发正常 pause→stop 生命周期的原因串。 */
        const val CLEAR_BACKGROUND_REASON = "FreeFloatPanelClear"
        /** 清除后台生命周期交付的主线程投递延迟（毫秒）。 */
        const val CLEAR_BACKGROUND_DISPATCH_DELAY_MS = 40L
        /** 清除后台生命周期交付后的复核延迟（毫秒）。 */
        const val CLEAR_BACKGROUND_VERIFY_DELAY_MS = 450L
        /** 清除后台生命周期在途标记的兜底超时（毫秒）。 */
        const val CLEAR_BACKGROUND_INFLIGHT_TIMEOUT_MS = 3_000L
        /** 已清除任务仍出现在真实贴边浮标列表时，超过该宽限期才视为用户重新 Dock 并解除排除（毫秒）。 */
        const val CLEARED_REARM_GRACE_MS = 1_500L
        /** 实时表/镜像绑定变化后合并刷新显示目标的延迟（毫秒）。 */
        const val LIVE_TARGET_REFRESH_MS = 40L
        /** 面板可见期间实时卡巡检间隔（毫秒）。 */
        const val LIVE_TICK_MS = 500L
        /** 面板打开后的短延迟补巡检（毫秒）。 */
        const val LIVE_RECHECK_MS = 180L
    }
}

/** 读取系统 dimen 像素值（用于安全区 insets 为 0 时的状态栏/导航条回退）。 */
private fun floatPanelSystemDimensionPx(context: Context, name: String): Int {
    val id = context.resources.getIdentifier(name, "dimen", "android")
    if (id <= 0) return 0
    return runCatching { context.resources.getDimensionPixelSize(id) }.getOrDefault(0)
}

/**
 * 计算悬浮面板最终屏幕矩形（窗口 bounds 与面板视图布局共用同一份结果）。
 *
 * 屏幕尺寸与安全区一律取自 WindowManager.currentWindowMetrics 的真实显示屏度量
 * （不可用时回退 resources.displayMetrics）；绝不使用面板视图自身宽高当作屏幕尺寸。
 * 安全区 insets 为 0 时纵向回退系统状态栏/导航条高度；四边保留 16dp 基础外边距，
 * 宽度约 40% 屏宽，高度固定为屏高的约 70%（参考 ColorOS 官方侧边栏/中转站）并在安全区内垂直居中。
 */
private fun resolveFloatPanelBounds(
    context: Context,
    side: Int,
): FloatPanelEdgeBounds? {
    val density = context.resources.displayMetrics.density
    if (density <= 0f) return null
    val windowManager = context.getSystemService(WindowManager::class.java)
    val metrics = runCatching { windowManager?.currentWindowMetrics }.getOrNull()
    val screenWidth: Int
    val screenHeight: Int
    var safeLeft = 0
    var safeTop = 0
    var safeRight = 0
    var safeBottom = 0
    if (metrics != null && metrics.bounds.width() > 0 && metrics.bounds.height() > 0) {
        screenWidth = metrics.bounds.width()
        screenHeight = metrics.bounds.height()
        val bars =
            metrics.windowInsets.getInsets(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout(),
            )
        safeLeft = bars.left
        safeTop = bars.top
        safeRight = bars.right
        safeBottom = bars.bottom
    } else {
        val displayMetrics = context.resources.displayMetrics
        screenWidth = displayMetrics.widthPixels
        screenHeight = displayMetrics.heightPixels
    }
    if (screenWidth <= 0 || screenHeight <= 0) return null
    val topInset =
        if (safeTop > 0) safeTop else floatPanelSystemDimensionPx(context, "status_bar_height")
    val bottomInset =
        if (safeBottom > 0) {
            safeBottom
        } else {
            floatPanelSystemDimensionPx(context, "navigation_bar_height")
        }
    val bounds =
        FloatPanelEdgeLayout.bounds(
            screenWidthPx = screenWidth,
            screenHeightPx = screenHeight,
            safeLeftPx = safeLeft,
            safeTopPx = topInset,
            safeRightPx = safeRight,
            safeBottomPx = bottomInset,
            side = side,
            density = density,
        )
    return if (bounds.width > 0 && bounds.height > 0) bounds else null
}

/**
 * 面板 overlay 窗口宿主：创建/移除窗口、标题 `FreeFloatPanel`、窗口类型回退。
 *
 * 窗口 bounds 仅覆盖系统风格悬浮面板矩形（四边留 16dp 基础边距、宽度约 40% 屏宽、固定高度约屏高 70%
 * 并垂直居中，不铺满全屏），不再使用全屏 MATCH_PARENT 透明根。窗口不可聚焦且非模态（FLAG_NOT_FOCUSABLE |
 * FLAG_NOT_TOUCH_MODAL | FLAG_WATCH_OUTSIDE_TOUCH）：不抢桌面焦点/输入，面板外触摸自然透传给
 * 桌面与下层应用，同时通过 ACTION_OUTSIDE 通知面板视图自动收起。收起动画开始即给窗口加
 * FLAG_NOT_TOUCHABLE 并同步 updateViewLayout，避免关闭期间继续吞触摸。窗口类型默认沿用现有
 * overlay 的无 IME 普通悬浮层 2038；[PREFER_ABOVE_FLOAT] 置 true 时优先尝试
 * TYPE_INPUT_METHOD_DIALOG(2012)（高于 2314 浮标，但无 IME 时该层可能被系统隐藏，需真机确认）。
 *
 * 背景模糊：**仅在面板自身圆角矩形内注册局部模糊区域**（Android 17 / ColorOS 17 的
 * ViewRootImpl.createBackgroundBlurDrawable() → SurfaceControl.setBlurRegions，半径约 28dp、
 * 圆角 28dp、alpha 跟随面板开合动画 0↔255），面板外桌面/下层应用保持清晰。
 * 不使用窗口级 FLAG_BLUR_BEHIND：ColorOS WMS 对无 Task 的 overlay 会取根显示区 Dimmer，
 * 导致整个屏幕背景被模糊。系统关闭窗口模糊/局部 API 缺失/创建失败时自动回退到近不透明磨砂玻璃表面
 * （不注册任何模糊区域，不透出重复画面也绝不出现全屏模糊）。
 */
internal class FloatPanelWindow(
    private val context: Context,
    private val logger: (priority: Int, code: String, throwable: Throwable?) -> Unit,
    private val callbacks: Callbacks,
) {
    interface Callbacks {
        fun onCardClick(taskKey: String)
        fun onCardClose(taskKey: String)

        /** 菜单「静音/取消静音」：切换该卡任务所属应用的 per-uid 静音。 */
        fun onCardMute(taskKey: String)

        /** 查询卡片当前是否静音：null 表示任务/接口不可用（菜单项置灰禁用）。 */
        fun cardMuteState(taskKey: String): Boolean?

        fun onClearAll()
        fun onDismissRequested()

        /** 实时镜像卡片 SurfaceView 就绪/尺寸变化（主线程）：绑定 mirrorSurface 到该 SurfaceView。 */
        fun onMirrorSurface(
            taskKey: String,
            taskId: Int,
            surfaceView: SurfaceView,
            width: Int,
            height: Int,
        ) {}

        /** 实时镜像卡片 SurfaceView 销毁（主线程）：释放镜像层。 */
        fun onMirrorSurfaceDestroyed(taskKey: String, surfaceView: SurfaceView) {}

        /** 真实任务 bounds 的预览宽高比（高/宽，已归一 1.0..2.2）；不可用时返回 null。 */
        fun previewAspectForTask(taskId: Int): Float? = null
    }

    private val windowManager: WindowManager? = context.getSystemService(WindowManager::class.java)
    private var view: FloatPanelView? = null
    private var windowParams: WindowManager.LayoutParams? = null
    private var added = false
    private var closing = false

    /** 窗口视图是否仍附着（用于协调器判断收起动画是否仍在进行）。 */
    fun isAlive(): Boolean = view != null

    fun show(
        side: Int,
        anchor: Rect?,
        cards: List<FloatPanelCard>,
        visuals: Map<String, FloatPanelVisual>,
        snapshots: Map<String, Bitmap>,
    ): Boolean {
        val manager = windowManager ?: run {
            logger(Log.WARN, "FLOAT_PANEL_NO_WINDOW_MANAGER", null)
            return false
        }
        removeImmediately()
        val types = FloatPanelGate.windowTypesToTry(
            preferAboveFloat = PREFER_ABOVE_FLOAT,
            defaultType = WINDOW_TYPE_DEFAULT,
            aboveFloatType = WINDOW_TYPE_ABOVE_FLOAT,
        )
        // 局部背景模糊检测：绝不再使用窗口级 FLAG_BLUR_BEHIND（ColorOS WMS 对无 Task 的
        // overlay 会把模糊画在根显示区 Dimmer 上，导致整屏背景被糊掉）。仅在系统跨窗口模糊开启且
        // Android 17 的 VRI BackgroundBlurDrawable / SurfaceControl blurRegions 可用时，
        // 在面板自身圆角矩形内注册局部模糊；否则走不透明磨砂兜底。
        val blurRadiusPx = FloatPanelMaterialRules.blurRadiusPx(context.resources.displayMetrics.density)
        val crossWindowBlurEnabled =
            runCatching { manager.isCrossWindowBlurEnabled }.getOrDefault(false)
        val localizedBlurApiAvailable = localizedBlurApiAvailable()
        val useLocalizedBlur =
            FloatPanelMaterialRules.shouldUseBackdropBlur(
                crossWindowBlurEnabled = crossWindowBlurEnabled,
                localizedBlurApiAvailable = localizedBlurApiAvailable,
                blurRadiusPx = blurRadiusPx,
            )
        val panelView = FloatPanelView(context, callbacks, logger, useLocalizedBlur)
        panelView.bind(side, anchor, cards, visuals, snapshots)
        val bounds = panelView.currentBounds ?: run {
            logger(Log.WARN, "FLOAT_PANEL_SHOW_GEOMETRY_FAILED", null)
            runCatching { panelView.dispose() }
            return false
        }
        panelView.prepareEnterAnimation()
        var lastError: Throwable? = null
        for (type in types) {
            try {
                val params = createLayoutParams(type, bounds)
                manager.addView(panelView, params)
                view = panelView
                windowParams = params
                added = true
                closing = false
                panelView.onWindowBoundsChanged = { updated -> updateWindowLayout(updated) }
                panelView.onExitStarted = { updateWindowTouchable(false) }
                panelView.currentBounds?.let { current -> updateWindowLayout(current) }
                panelView.requestApplyInsets()
                logger(
                    Log.INFO,
                    if (useLocalizedBlur) {
                        "FLOAT_PANEL_BLUR_LOCAL_INIT_radius" + blurRadiusPx
                    } else {
                        "FLOAT_PANEL_BLUR_FALLBACK_" +
                            when {
                                blurRadiusPx <= 0 -> "no_radius"
                                !crossWindowBlurEnabled -> "system_disabled"
                                !localizedBlurApiAvailable -> "api_unavailable"
                                else -> "disabled"
                            }
                    },
                    null,
                )
                panelView.startEnterAnimation()
                logger(Log.INFO, "FLOAT_PANEL_LAYER_" + type, null)
                logger(
                    Log.INFO,
                    "FLOAT_PANEL_WINDOW_BOUNDS_side" + side +
                        "_l" + bounds.left + "_t" + bounds.top +
                        "_w" + bounds.width + "_h" + bounds.height,
                    null,
                )
                if (type != types.first()) {
                    logger(Log.INFO, "FLOAT_PANEL_LAYER_FALLBACK_" + type, null)
                }
                return true
            } catch (caught: RuntimeException) {
                lastError = caught
                view = null
                windowParams = null
                added = false
                closing = false
                panelView.onWindowBoundsChanged = null
                runCatching { manager.removeViewImmediate(panelView) }
                logger(Log.WARN, "FLOAT_PANEL_ADD_FAILED_type" + type, caught)
            } catch (error: LinkageError) {
                lastError = error
                logger(Log.WARN, "FLOAT_PANEL_ADD_LINKAGE_FAILED_type" + type, error)
            }
        }
        logger(Log.WARN, "FLOAT_PANEL_SHOW_WINDOW_FAILED", lastError)
        runCatching { panelView.dispose() }
        return false
    }

    /** 立即移除窗口（不播收起动画）：取消动画、dispose 视图并从 WindowManager 摘除。 */
    fun removeImmediately() {
        val current = view ?: return
        view = null
        windowParams = null
        closing = false
        val wasAdded = added
        added = false
        runCatching { current.dispose() }
        if (wasAdded) {
            try {
                windowManager?.removeViewImmediate(current)
            } catch (_: IllegalArgumentException) {
                // 已被系统移除。
            } catch (caught: RuntimeException) {
                logger(Log.WARN, "FLOAT_PANEL_REMOVE_FAILED", caught)
            }
            logger(Log.INFO, "FLOAT_PANEL_WINDOW_REMOVED", null)
        }
    }

    /**
     * 播放收起动画（反向滑出 + 淡出），动画结束后再移除窗口并调用 [onRemoved]。
     * 若系统关闭动画/视图未附着则同步移除并回调；重复调用会被忽略。
     */
    fun dismissAnimated(onRemoved: () -> Unit) {
        val current = view
        if (current == null) {
            onRemoved()
            return
        }
        if (closing) return
        closing = true
        // 收起开始即置窗口不可触摸并同步给 WMS：动画期间第一下触摸直接落到下层/其它窗口，不被拦截。
        updateWindowTouchable(false)
        var finished = false
        val finish = {
            if (!finished) {
                finished = true
                if (view === current) {
                    view = null
                    windowParams = null
                    val wasAdded = added
                    added = false
                    closing = false
                    runCatching { current.dispose() }
                    if (wasAdded) {
                        try {
                            windowManager?.removeViewImmediate(current)
                        } catch (_: IllegalArgumentException) {
                            // 已被系统移除。
                        } catch (caught: RuntimeException) {
                            logger(Log.WARN, "FLOAT_PANEL_REMOVE_FAILED", caught)
                        }
                        logger(Log.INFO, "FLOAT_PANEL_WINDOW_REMOVED", null)
                    }
                } else {
                    closing = false
                }
                onRemoved()
            }
        }
        current.startExitAnimation(finish)
    }

    fun update(
        cards: List<FloatPanelCard>,
        visuals: Map<String, FloatPanelVisual>,
        snapshots: Map<String, Bitmap>,
    ) {
        val current = view ?: return
        current.bind(
            current.currentSide,
            current.currentAnchor,
            cards,
            visuals,
            snapshots,
        )
    }

    /** 设置需要显示实时镜像的卡片（taskKey 集合）；其余卡片隐藏镜像 SurfaceView。 */
    fun setMirrorTargets(taskKeys: Set<String>) {
        view?.setMirrorTargets(taskKeys)
    }

    /**
     * 配置/安全区变化后面板最终矩形改变：同步更新窗口 bounds。
     * 窗口触摸区域始终等于最终面板矩形，不会因动画或面板外区域扩大。
     */
    private fun updateWindowLayout(bounds: FloatPanelEdgeBounds) {
        val current = view ?: return
        val params = windowParams ?: return
        if (params.width == bounds.width &&
            params.height == bounds.height &&
            params.x == bounds.left &&
            params.y == bounds.top
        ) {
            return
        }
        params.width = bounds.width
        params.height = bounds.height
        params.x = bounds.left
        params.y = bounds.top
        runCatching { windowManager?.updateViewLayout(current, params) }
            .onFailure { logger(Log.WARN, "FLOAT_PANEL_UPDATE_LAYOUT_FAILED", it) }
        val marginPx =
            (FloatPanelEdgeLayout.OUTER_MARGIN_DP * context.resources.displayMetrics.density + 0.5f).toInt()
        logger(
            Log.INFO,
            "FLOAT_PANEL_WINDOW_BOUNDS_l" + bounds.left + "_t" + bounds.top +
                "_w" + bounds.width + "_h" + bounds.height + "_m" + marginPx,
            null,
        )
    }

    /** 切换窗口是否接收触摸（FLAG_NOT_TOUCHABLE）：收起动画一开始即关闭触摸，避免继续吞触摸。 */
    private fun updateWindowTouchable(touchable: Boolean) {
        val current = view ?: return
        val params = windowParams ?: return
        val updatedFlags =
            if (touchable) {
                params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            } else {
                params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            }
        if (params.flags == updatedFlags) return
        params.flags = updatedFlags
        runCatching { windowManager?.updateViewLayout(current, params) }
            .onFailure { logger(Log.WARN, "FLOAT_PANEL_UPDATE_TOUCHABLE_FAILED", it) }
        logger(Log.INFO, "FLOAT_PANEL_WINDOW_TOUCHABLE_" + if (touchable) 1 else 0, null)
    }

    fun updateVisual(taskKey: String, label: String?, icon: Bitmap?) {
        view?.updateVisual(taskKey, label, icon)
    }

    fun updateSnapshot(taskKey: String, bitmap: Bitmap?) {
        view?.updateSnapshot(taskKey, bitmap)
    }

    /** 实时抓帧成功（或 null 回退静态）时更新卡片上层 ImageView。 */
    fun setLiveFrame(taskKey: String, bitmap: Bitmap?) {
        view?.setLiveFrame(taskKey, bitmap)
    }

    /** 实时预览活动状态记录（不改动静态快照/占位显示）。 */
    fun setLiveActive(taskKey: String, active: Boolean) {
        view?.markLiveActive(taskKey, active)
    }

    private fun createLayoutParams(type: Int, bounds: FloatPanelEdgeBounds): WindowManager.LayoutParams =
        WindowManager.LayoutParams(
            // 窗口 bounds 只覆盖最终面板矩形；不使用全屏 MATCH_PARENT 透明根。
            bounds.width,
            bounds.height,
            type,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or
                // 不可聚焦：不抢桌面/下层应用焦点与输入，也不依赖焦点接收返回键。
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                // 非模态：面板外触摸透传给桌面/下层应用，不阻塞桌面操作。
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                // 面板窗口外触摸会收到 ACTION_OUTSIDE，用于自动收起面板（若菜单打开一并关闭）。
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.LEFT
            // 绝对屏幕坐标：靠屏幕左/右侧（四边留 16dp 基础边距）、固定高度垂直居中。
            x = bounds.left
            y = bounds.top
            layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
            setFitInsetsTypes(0)
            windowAnimations = 0
            title = WINDOW_TITLE
        }

    /**
     * 是否具备局部圆角背景模糊 API（Android 17）：ViewRootImpl.createBackgroundBlurDrawable()
     * 生成 BackgroundBlurDrawable，经 SurfaceControl.setBlurRegions 仅在本窗口的圆角矩形内模糊；
     * 要求支持 8 参数 setCornerRadius（默认整块面板圆角；菜单期按背景条带设置圆角并避开可见镜像矩形）。
     */
    @SuppressLint("BlockedPrivateApi")
    private fun localizedBlurApiAvailable(): Boolean =
        runCatching {
            val intType = Int::class.javaPrimitiveType ?: Int::class.java
            val floatType = Float::class.javaPrimitiveType ?: Float::class.java
            Class.forName("android.view.ViewRootImpl")
                .getDeclaredMethod("createBackgroundBlurDrawable")
            val blurClass =
                Class.forName("com.android.internal.graphics.drawable.BackgroundBlurDrawable")
            blurClass.getDeclaredMethod("setBlurRadius", intType)
            blurClass.getDeclaredMethod(
                "setCornerRadius",
                floatType,
                floatType,
                floatType,
                floatType,
                floatType,
                floatType,
                floatType,
                floatType,
            )
            true
        }.getOrDefault(false)

    companion object {
        /**
         * 默认窗口类型：普通悬浮层 2038（与现有 overlay 无 IME 时同层）。
         * 贴边浮标是 TYPE_SYSTEM_EDGE_PANEL(2314)，层级略高；面板按浮标间隙避让，浮标保持可见可点。
         */
        const val WINDOW_TYPE_DEFAULT = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY

        /**
         * 高于贴边浮标的输入法对话框层 2012。
         * 注意：无 IME 时该层在一些系统上可能被隐藏；窗口 bounds 仍只覆盖面板矩形，
         * 面板外触摸透传并触发 ACTION_OUTSIDE 收起。切换前需真机确认可见性。
         */
        const val WINDOW_TYPE_ABOVE_FLOAT = WindowManager.LayoutParams.TYPE_INPUT_METHOD_DIALOG

        /** 置 true 时优先尝试 2012（失败再回退 2038）；默认 false 走 2038。 */
        const val PREFER_ABOVE_FLOAT = false

        const val WINDOW_TITLE = "FreeFloatPanel"
    }
}

/**
 * 面板视图：系统风格悬浮收纳面板（参考 ColorOS 智能侧边栏/中转站观感）+ 卡片三点菜单。
 *
 * 窗口 bounds 仅覆盖悬浮面板矩形；根视图与面板同尺寸就位，动画只通过面板的 translationX/alpha/
 * scaleX/scaleY 在窗口内做 220ms 轻微滑入（14% 面板宽）+ 淡入 + 缩放（0.97→1），局部模糊区域 alpha
 * 同时间线渐入；收起 180ms 反向收束（12% 位移 + 淡出 + 缩到 0.98）并同步模糊渐出，不扩大触摸区域。
 * 窗口不可聚焦且非模态：面板窗口外触摸由系统透传桌面/下层应用，并通过 ACTION_OUTSIDE 通知本视图关闭菜单
 * 并收起面板；面板窗口内点菜单外只关菜单。收起动画开始即由窗口置 FLAG_NOT_TOUCHABLE，本视图收起期间
 * 也不再消费触摸。
 *
 * 布局：按 ColorOS 官方侧边栏/中转站参考图实测重做——四边与屏幕边缘/安全区留 16dp 基础外边距、
 * 安全区内垂直居中；宽度按 [FloatPanelEdgeLayout]（竖屏 40% 屏宽，收口 132–196dp）；高度固定为屏高约 70%
 * （不随卡片数量缩小），四角统一 28dp 圆角；卡片列表从顶部 8dp 内边距开始滚动（2.5dp 细滚动条 + 系统
 * overscroll），底部固定 14sp 系统蓝「清除」按钮。面板底为系统毛玻璃：局部圆角模糊启用时用约 60%/56%
 * （浅/深）半透明玻璃，模糊区域为整块 28dp 圆角面板（只模糊面板后方桌面，面板外保持清晰）+ 顶部高光/
 * 底部微暗/细噪点；局部模糊不可用时 ≥92% 不透明磨砂兜底。每张卡片为极简系统列表项（无厚重白卡片）：
 * 30dp 头部（22dp 圆角图标 + 12sp 常规应用名 + 30dp 三点按钮）+ 4dp 间距 + 10dp 圆角预览（外框 0.5dp
 * 描边、内层内容内缩描边宽并保持圆角同心）+ 0.5dp 细分隔线（末项隐藏）；预览底层静态快照/图标占位，
 * 中层普通 ImageView 实时抓帧层，顶层 SurfaceView 只读镜像层位于窗口内容之上（圆角由 SurfaceControl
 * 裁剪，圆角外透出同源模糊玻璃）；菜单打开时临时压回窗口内容下方并排除模糊区域，不释放镜像。镜像绑定前/
 * 失败时由抓帧与静态层兜底，镜像绑定后显示实时镜像；静态层始终保留。预览高度只由真实任务 bounds/live 帧/
 * 镜像源宽高比统一决定（高宽比 0.4..2.2），快照异步到达不改变卡片高度。
 */
internal class FloatPanelView(
    context: Context,
    private val callbacks: FloatPanelWindow.Callbacks,
    private val logger: (priority: Int, code: String, throwable: Throwable?) -> Unit,
    private val backdropBlurCapable: Boolean = false,
) : FrameLayout(context) {

    private val density = resources.displayMetrics.density
    private val darkTheme =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
    private val colors = FloatPanelColors(darkTheme)
    private val previewStrokeInsetPx = FloatPanelEdgeLayout.previewStrokeInsetPx(density)
    private val previewInnerRadiusPx = FloatPanelEdgeLayout.previewInnerRadiusPx(density)
    private val previewInnerRadiusDp = previewInnerRadiusPx / density

    /** 面板自身 28dp 圆角背景容器：局部模糊区域 + 完整玻璃/磨砂表面（预览镜像在最上层，不再挖洞/蒙版）。 */
    private val panelBackground =
        PanelBackgroundDrawable(
            FloatPanelEdgeLayout.cornerRadii(
                radiusPx = dp(FloatPanelEdgeLayout.CORNER_RADIUS_DP).toFloat(),
            ),
        )

    /**
     * 预览镜像默认位于窗口内容之上（[previewMirrorBehind]=false）：
     * - 窗口局部模糊覆盖整块面板圆角矩形，只模糊其后方桌面，不会糊掉上层实时镜像；
     * - 预览圆角由 SurfaceView 自身 SurfaceControl 圆角裁剪，圆角外直接透出与面板同源的模糊玻璃，
     *   不再需要固定颜色角蒙版（固定色在深浅/不同壁纸下必然与半透明玻璃错色）。
     * 菜单打开时临时压回窗口内容下方（[previewMirrorBehind]=true），让同一窗口的菜单盖在预览之上，
     * 同时窗口内容在圆角镜像处打洞、模糊区域排除可见镜像矩形，保持实时预览清晰。
     */
    private var previewMirrorBehind = false
    private var previewCornerLogged = false
    private var releasing = false

    /** 局部圆角模糊是否已成功建立（仅面板自身圆角矩形内模糊；预览镜像位于上层或菜单期排除）。 */
    private var backdropBlurActive = false
    /**
     * VRI 局部模糊 Drawable 池（API 37）：默认一个整块面板圆角矩形；菜单期镜像临时压回窗口内容下方时，
     * 按「面板圆角矩形减去可见镜像矩形」拆分条带，避免 blurRegion 糊掉下层实时镜像。
     */
    private val blurBackdrops = ArrayList<Drawable>()
    private val activeBlurBackdrops = ArrayList<Drawable>()
    private var blurRootImpl: Any? = null
    private var blurCreateMethod: Method? = null
    private var blurSetRadiusMethod: Method? = null
    private var blurSetCornerRadiiMethod: Method? = null
    private var blurSetColorMethod: Method? = null
    private var currentBlurRegionAlpha = 0
    /** 当前面板开合动画 alpha：同步到独立 SurfaceView 镜像层（默认不继承 View alpha）。 */
    private var currentMotionAlpha = 1f
    /** 预览区域/模糊区域脏标记：布局、滚动、卡片增删、尺寸变化后由 preDraw 重算。 */
    private var previewRegionsDirty = true
    private var preDrawListener: ViewTreeObserver.OnPreDrawListener? = null

    /** 磨砂细噪点 Paint（低 alpha 随机明暗颗粒，平铺在玻璃表面内），懒加载后复用。 */
    private val frostNoisePaint: Paint? by lazy { buildFrostNoisePaint() }

    var currentSide: Int = 1
        private set
    var currentAnchor: Rect? = null
        private set

    /** 当前面板窗口矩形（悬浮面板最终屏幕 bounds）；窗口 bounds 与面板布局共用同一结果。 */
    private var windowBounds: FloatPanelEdgeBounds? = null
    private var panelWidth = 0

    /** 当前窗口矩形（供 FloatPanelWindow 初次 addView 时创建窗口 LayoutParams）。 */
    val currentBounds: FloatPanelEdgeBounds?
        get() = windowBounds

    /** 配置/安全区变化导致面板矩形变化时通知窗口宿主同步 updateViewLayout。 */
    var onWindowBoundsChanged: ((FloatPanelEdgeBounds) -> Unit)? = null

    /** 收起动画开始回调：窗口宿主据此立即置 FLAG_NOT_TOUCHABLE，避免动画期间继续吞触摸。 */
    var onExitStarted: (() -> Unit)? = null

    private var cards: List<FloatPanelCard> = emptyList()
    private val snapshotByTaskKey = HashMap<String, Bitmap>()
    /** 真实任务 bounds 的预览宽高比缓存（优先于 live 帧，按 taskKey）。 */
    private val boundsAspectByTaskKey = HashMap<String, Float>()
    /** live 帧的预览宽高比缓存（任务 bounds 不可用时的兜底，不随快照变化）。 */
    private val liveFrameAspectByTaskKey = HashMap<String, Float>()
    private val cardHolders = HashMap<String, CardHolder>()
    /** 需要显示实时镜像（SurfaceView）的卡片 taskKey 集合；由协调器按实时表设置。 */
    private var mirrorTargets: Set<String> = emptySet()

    private val panel: LinearLayout
    private val scroll: ScrollView
    private val cardContainer: LinearLayout
    private val middleArea: FrameLayout
    private val emptyView: LinearLayout
    private val clearDivider: View
    private val clearButton: TextView

    private enum class Stage { IDLE, OPENING, OPEN, CLOSING }

    private var menuScrim: MenuScrim? = null
    private var menuCard: LinearLayout? = null
    private var menuTaskKey: String? = null
    private var animStage: Stage = Stage.IDLE
    private var panelAnimator: ValueAnimator? = null
    private var pendingExitRemoval: (() -> Unit)? = null

    init {
        setBackgroundColor(Color.TRANSPARENT)
        clipChildren = false

        panel =
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                background = panelBackground
                // 窗口 bounds 紧贴面板矩形，外阴影会被窗口裁剪；改为自绘内高光/微暗/细噪点玻璃质感。
                elevation = 0f
                // 面板内容（卡片/预览/水波纹）严格裁剪在 28dp 圆角面板轮廓内，避免滚动时内容顶穿圆角；
                // 菜单遮罩挂在根视图（root clipChildren=false）上，不受面板裁剪影响。
                clipChildren = true
                outlineProvider = roundedOutlineProvider(FloatPanelEdgeLayout.CORNER_RADIUS_DP)
                clipToOutline = true
            }
        scroll =
            ScrollView(context).apply {
                // 系统风格细滚动条：2.5dp 圆角滑块随滚动淡出，内容可滚动时保留系统 overscroll。
                isVerticalScrollBarEnabled = true
                scrollBarStyle = View.SCROLLBARS_INSIDE_OVERLAY
                scrollBarFadeDuration = 300
                scrollBarDefaultDelayBeforeFade = 700
                overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
                // 顶部 8dp / 底部 2dp 留白通过 ScrollView 自身外边距实现：
                // ScrollView 视口整体内缩在面板圆角内，滚动时卡片/预览/镜像 SurfaceView 都在视口边界被裁剪。
                clipChildren = true
                clipToPadding = true
                setOnScrollChangeListener { _, _, _, _, _ -> markPreviewRegionsDirty() }
                runCatching {
                    scrollBarSize = dp(FloatPanelStyleRules.SCROLLBAR_SIZE_DP)
                    setVerticalScrollbarThumbDrawable(
                        roundedDrawable(colors.scrollbar, FloatPanelStyleRules.SCROLLBAR_RADIUS_DP, null),
                    )
                }
                layoutParams =
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT,
                    ).apply {
                        topMargin = dp(FloatPanelStyleRules.CARD_LIST_TOP_PADDING_DP)
                        bottomMargin = dp(FloatPanelStyleRules.CARD_LIST_BOTTOM_PADDING_DP)
                    }
            }
        cardContainer =
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(
                    dp(FloatPanelEdgeLayout.HORIZONTAL_PADDING_DP),
                    0,
                    dp(FloatPanelEdgeLayout.HORIZONTAL_PADDING_DP),
                    0,
                )
                layoutParams =
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.WRAP_CONTENT,
                    )
            }
        scroll.addView(cardContainer)
        middleArea =
            FrameLayout(context).apply {
                clipChildren = true
                layoutParams =
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        0,
                        1f,
                    )
            }
        emptyView = buildEmptyView()
        middleArea.addView(scroll)
        middleArea.addView(
            emptyView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            ),
        )
        clearDivider =
            View(context).apply {
                setBackgroundColor(colors.divider)
                layoutParams =
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        maxOf(1, dp(FloatPanelStyleRules.CLEAR_DIVIDER_HEIGHT_DP)),
                    ).apply {
                        setMargins(
                            dp(FloatPanelStyleRules.CLEAR_DIVIDER_SIDE_MARGIN_DP),
                            0,
                            dp(FloatPanelStyleRules.CLEAR_DIVIDER_SIDE_MARGIN_DP),
                            0,
                        )
                    }
                visibility = View.INVISIBLE
            }
        clearButton =
            TextView(context).apply {
                gravity = Gravity.CENTER
                text = FloatPanelText.CLEAR
                setTextSize(TypedValue.COMPLEX_UNIT_SP, FloatPanelStyleRules.CLEAR_BUTTON_TEXT_SP)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                includeFontPadding = false
                setTextColor(colors.primary)
                background = rippleDrawable(colors.ripple, 10f)
                isClickable = true
                isFocusable = true
                contentDescription = FloatPanelText.CLEAR_A11Y
                setOnClickListener {
                    if (isEnabled) callbacks.onClearAll()
                }
                layoutParams =
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        dp(FloatPanelStyleRules.CLEAR_BUTTON_HEIGHT_DP),
                    ).apply {
                        setMargins(
                            dp(FloatPanelStyleRules.CLEAR_BUTTON_SIDE_MARGIN_DP),
                            0,
                            dp(FloatPanelStyleRules.CLEAR_BUTTON_SIDE_MARGIN_DP),
                            dp(FloatPanelStyleRules.CLEAR_BUTTON_BOTTOM_MARGIN_DP),
                        )
                    }
            }
        panel.addView(middleArea)
        panel.addView(clearDivider)
        panel.addView(clearButton)
        addView(
            panel,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
                Gravity.TOP or Gravity.START,
            ).apply {
                leftMargin = 0
                topMargin = 0
            },
        )
        setOnApplyWindowInsetsListener { _, insets ->
            // 不再从窗口局部 insets 反推屏幕安全区（面板窗口已缩小到面板 bounds）；
            // 统一重新读取真实显示屏度量并刷新窗口/面板矩形。
            reposition()
            insets
        }
    }

    fun bind(
        side: Int,
        anchor: Rect?,
        cards: List<FloatPanelCard>,
        visuals: Map<String, FloatPanelVisual>,
        snapshots: Map<String, Bitmap>,
    ) {
        currentSide = side
        currentAnchor = anchor
        val sameCards =
            cards.size == this.cards.size &&
                cards.indices.all { index ->
                    val old = this.cards[index]
                    val fresh = cards[index]
                    old.taskKey == fresh.taskKey &&
                        old.taskId == fresh.taskId &&
                        old.packageName == fresh.packageName &&
                        old.userId == fresh.userId
                }
        this.cards = cards
        // 提前按真实显示屏度量取面板宽度供卡片预览高度计算，末尾 reposition 统一应用窗口矩形。
        resolveFloatPanelBounds(context, currentSide)?.let { panelWidth = it.width }
        snapshotByTaskKey.clear()
        snapshots.forEach { (taskKey, bitmap) -> snapshotByTaskKey[taskKey] = bitmap }
        if (sameCards && cardHolders.isNotEmpty()) {
            // 卡片集合未变：原地更新文字/图标/快照，不重建卡片与镜像 SurfaceView。
            cards.forEach { card ->
                val holder = cardHolders[card.taskKey] ?: return@forEach
                updateVisual(card.taskKey, visuals[card.taskKey]?.label, visuals[card.taskKey]?.icon)
                val snapshot = snapshotByTaskKey[card.taskKey]
                if (snapshot != null) {
                    holder.snapshot.setImageBitmap(snapshot)
                    holder.snapshot.visibility = View.VISIBLE
                    holder.placeholder.visibility = View.GONE
                }
                updatePreviewHeight(holder.preview, card.taskKey)
            }
        } else {
            syncCards(cards, visuals)
        }
        updateClearButton(cards.isNotEmpty())
        updateEmptyState(cards.isEmpty())
        reposition()
        applyMirrorVisibility()
    }

    /** 设置需要显示实时镜像的卡片；只切换镜像 SurfaceView 可见性，不重建卡片。 */
    fun setMirrorTargets(taskKeys: Set<String>) {
        if (mirrorTargets == taskKeys) return
        mirrorTargets = taskKeys.toSet()
        applyMirrorVisibility()
    }

    /**
     * 只按实时镜像目标集合切换 SurfaceView 可见性：菜单/滚动/开合动画都不释放镜像，
     * 避免面板使用中实时画面频繁停掉重绑（菜单打开时仅临时把镜像层压回内容下方，绑定保持不变）。
     */
    private fun applyMirrorVisibility() {
        cardHolders.forEach { (taskKey, holder) ->
            val target = if (taskKey in mirrorTargets) View.VISIBLE else View.GONE
            if (holder.mirror.visibility != target) holder.mirror.visibility = target
        }
        // SurfaceView 镜像独立层不继承 panel View 的 alpha；把当前动画 alpha 同步到 View alpha 与
        // SurfaceControl，确保进场淡入、退场淡出与面板完全一致，不留下独立预览残影。
        val visibleMirrors = ArrayList<SurfaceView>()
        cardHolders.values.forEach { holder ->
            if (holder.mirror.visibility == View.VISIBLE) visibleMirrors.add(holder.mirror)
        }
        visibleMirrors.forEach { it.alpha = currentMotionAlpha }
        MirrorSurfaceAlpha.applyAll(visibleMirrors, currentMotionAlpha)
    }

    /** 把面板动画 alpha 同步到所有可见 SurfaceView 镜像层（View alpha + SurfaceControl.setAlpha）。 */
    private fun applyMirrorSurfaceAlpha(alpha: Float) {
        currentMotionAlpha = alpha
        val visibleMirrors = ArrayList<SurfaceView>()
        cardHolders.values.forEach { holder ->
            if (holder.mirror.visibility == View.VISIBLE) visibleMirrors.add(holder.mirror)
        }
        visibleMirrors.forEach { it.alpha = alpha }
        MirrorSurfaceAlpha.applyAll(visibleMirrors, alpha)
    }

    /**
     * 预览镜像层级切换：默认位于窗口内容之上（窗口模糊不糊上层镜像，圆角外透出同源模糊玻璃）；
     * 菜单打开时临时压回窗口内容下方，让同窗口菜单/遮罩可覆盖预览，同时通过圆角打洞 + 模糊排除
     * 保持实时画面清晰。只切 SurfaceView 相对层级，不销毁/重绑镜像。
     */
    private fun setPreviewMirrorBehind(behind: Boolean) {
        if (previewMirrorBehind == behind) return
        previewMirrorBehind = behind
        if (releasing) return
        cardHolders.values.forEach { holder ->
            runCatching { holder.mirror.setZOrderOnTop(!behind) }
        }
        markPreviewRegionsDirty()
        runCatching { panel.invalidate() }
        runCatching { invalidate() }
        ModuleLog.infoRepeatable(
            "FLOAT_PANEL_PREVIEW_LAYER_" + if (behind) "BELOW_FOR_MENU" else "ON_TOP",
        )
    }

    /** 窗口移除前立即把所有镜像 SurfaceView 层 alpha 归零并隐藏，避免独立图层残留预览残影。 */
    private fun silenceMirrorSurfaces() {
        val mirrors = ArrayList<SurfaceView>(cardHolders.size)
        cardHolders.values.forEach { holder -> mirrors.add(holder.mirror) }
        mirrors.forEach { it.alpha = 0f }
        MirrorSurfaceAlpha.applyAll(mirrors, 0f)
        cardHolders.values.forEach { holder -> holder.mirror.visibility = View.GONE }
        currentMotionAlpha = 0f
    }

    fun updateVisual(taskKey: String, label: String?, icon: Bitmap?) {
        val holder = cardHolders[taskKey] ?: return
        val card = cards.firstOrNull { it.taskKey == taskKey }
        val name = label ?: card?.appName ?: card?.packageName
        if (!name.isNullOrEmpty()) {
            if (holder.name.text.toString() != name) {
                holder.name.text = name
            }
            holder.more.contentDescription = FloatPanelText.moreActions(name)
            holder.root.contentDescription = FloatPanelText.cardA11y(name)
        }
        if (icon != null) {
            holder.icon.setImageBitmap(icon)
            holder.icon.background = null
            holder.previewIcon.setImageBitmap(icon)
        }
    }

    /**
     * 静态快照到达/刷新：无论实时抓帧是否已有画面都立即写入预览底层 ImageView 并显式设为可见，
     * 作为首帧、无帧或失败时的回退；上层实时 ImageView 有帧时覆盖，无帧时隐藏并透出静态层。
     * 仅更新画面内容，不改预览高度/窗口 bounds，避免快照异步到达造成卡片跳动。
     */
    fun updateSnapshot(taskKey: String, bitmap: Bitmap?) {
        val holder = cardHolders[taskKey] ?: return
        if (bitmap == null) return
        snapshotByTaskKey[taskKey] = bitmap
        holder.snapshot.setImageBitmap(bitmap)
        holder.snapshot.visibility = View.VISIBLE
        holder.placeholder.visibility = View.GONE
        logger(
            Log.INFO,
            "FLOAT_PANEL_SNAPSHOT_SHOWN_task" + taskKey.substringAfterLast('#') +
                "_w" + bitmap.width + "h" + bitmap.height,
            null,
        )
    }

    /**
     * 实时抓帧到达：把普通 ImageView 覆盖在静态快照之上（不挖洞、不影响同一窗口的其它视图）；
     * bitmap=null 时隐藏实时层，露出底层静态快照或应用图标占位。
     */
    fun setLiveFrame(taskKey: String, bitmap: Bitmap?) {
        val holder = cardHolders[taskKey] ?: return
        if (bitmap != null) {
            val aspect = FloatPanelEdgeLayout.previewAspect(bitmap.width, bitmap.height)
            val previous = liveFrameAspectByTaskKey.put(taskKey, aspect ?: 0f)
            if (aspect != null &&
                previous != aspect &&
                !boundsAspectByTaskKey.containsKey(taskKey)
            ) {
                updatePreviewHeight(holder.preview, taskKey)
                reposition()
            }
            holder.liveView.setImageBitmap(bitmap)
            holder.liveView.visibility = View.VISIBLE
        } else {
            holder.liveView.setImageDrawable(null)
            holder.liveView.visibility = View.GONE
        }
    }

    /**
     * 实时预览活动状态：active=false 时收起实时层并恢复底层静态快照/占位；
     * 静态层始终保留，不因实时状态变化而隐藏。
     */
    fun markLiveActive(taskKey: String, active: Boolean) {
        val holder = cardHolders[taskKey] ?: return
        if (!active) {
            holder.liveView.visibility = View.GONE
            val bitmap = snapshotByTaskKey[taskKey]
            if (bitmap != null) {
                holder.snapshot.setImageBitmap(bitmap)
                holder.snapshot.visibility = View.VISIBLE
                holder.placeholder.visibility = View.GONE
            }
        }
    }

    /**
     * 在本窗口内建立局部圆角背景模糊（Android 17 / ColorOS 17）：
     * - 通过 ViewRootImpl.createBackgroundBlurDrawable() 取得 BackgroundBlurDrawable 池；
     * - 默认注册整块面板 28dp 圆角矩形 blurRegion（预览镜像位于窗口内容上层，不在模糊背景内）；
     *   菜单打开镜像压回内容下方时，updatePreviewRegionsAndBlur 改为按「面板减去可见镜像矩形」拆分条带，
     *   保证实时预览清晰、面板外桌面始终清晰；
     * - 设置模糊半径 28dp、逐区域 8 参数圆角（仅面板外四角 28dp），alpha 随面板开合动画渐入渐出。
     * 任何一步失败都退回不透明磨砂兜底（玻璃 drawable 自动切 fallback 表面色）。
     */
    private fun setupLocalizedBackdropBlur() {
        val radiusPx = FloatPanelMaterialRules.blurRadiusPx(density)
        val rootImpl = resolveViewRootImpl()
        val creator =
            rootImpl?.let { OemReflection.findMethod(it.javaClass, "createBackgroundBlurDrawable") }
        val sample =
            if (rootImpl != null && creator != null) {
                runCatching { creator.invoke(rootImpl) as? Drawable }.getOrNull()
            } else {
                null
            }
        if (rootImpl == null || creator == null || sample == null) {
            failLocalBlur("FLOAT_PANEL_BLUR_LOCAL_FALLBACK_CREATE_FAILED")
            return
        }
        val cls = sample.javaClass
        val intType = Int::class.javaPrimitiveType ?: Int::class.java
        val floatType = Float::class.javaPrimitiveType ?: Float::class.java
        val setRadius = OemReflection.findMethod(cls, "setBlurRadius", intType)
        val setCorners =
            OemReflection.findMethod(
                cls,
                "setCornerRadius",
                floatType,
                floatType,
                floatType,
                floatType,
                floatType,
                floatType,
                floatType,
                floatType,
            )
        if (setRadius == null || setCorners == null) {
            runCatching { sample.setVisible(false, false) }
            failLocalBlur("FLOAT_PANEL_BLUR_LOCAL_FALLBACK_CONFIGURE_FAILED")
            return
        }
        val setColor =
            OemReflection.findMethod(
                cls,
                "setBlurColor",
                floatType,
                floatType,
                floatType,
                floatType,
            )
        val configured =
            runCatching {
                setRadius.invoke(sample, radiusPx)
                setColor?.invoke(sample, 0f, 0f, 0f, 0f)
                sample.alpha = 0
                sample.callback = this
                true
            }.getOrDefault(false)
        if (!configured) {
            runCatching { sample.setVisible(false, false) }
            runCatching { sample.callback = null }
            failLocalBlur("FLOAT_PANEL_BLUR_LOCAL_FALLBACK_CONFIGURE_FAILED")
            return
        }
        blurRootImpl = rootImpl
        blurCreateMethod = creator
        blurSetRadiusMethod = setRadius
        blurSetCornerRadiiMethod = setCorners
        blurSetColorMethod = setColor
        blurBackdrops.clear()
        blurBackdrops.add(sample)
        activeBlurBackdrops.clear()
        currentBlurRegionAlpha = 0
        backdropBlurActive = true
        previewRegionsDirty = true
        logger(Log.INFO, "FLOAT_PANEL_BLUR_LOCAL_ON_radius" + radiusPx, null)
        if (panel.width > 0 && panel.height > 0) {
            updatePreviewRegionsAndBlur()
        }
    }

    private fun resolveViewRootImpl(): Any? =
        runCatching {
            OemReflection.findMethod(View::class.java, "getViewRootImpl")?.invoke(this)
        }.getOrNull()
            ?: runCatching {
                OemReflection.readField(this, "mAttachInfo")?.let { info ->
                    OemReflection.readField(info, "mViewRootImpl")
                }
            }.getOrNull()

    /** 从 VRI 创建一个新的 BackgroundBlurDrawable（半径/透明色/alpha=0/callback 已配置）。 */
    private fun createBlurBackdropDrawable(): Drawable? {
        val rootImpl = blurRootImpl ?: return null
        val creator = blurCreateMethod ?: return null
        val setRadius = blurSetRadiusMethod ?: return null
        val radiusPx = FloatPanelMaterialRules.blurRadiusPx(density)
        val created = runCatching { creator.invoke(rootImpl) as? Drawable }.getOrNull() ?: return null
        val configured =
            runCatching {
                setRadius.invoke(created, radiusPx)
                blurSetColorMethod?.invoke(created, 0f, 0f, 0f, 0f)
                created.alpha = 0
                created.callback = this
                true
            }.getOrDefault(false)
        if (!configured) {
            runCatching { created.setVisible(false, false) }
            runCatching { created.callback = null }
            return null
        }
        return created
    }

    private fun ensureBlurBackdropCount(count: Int): Boolean {
        while (blurBackdrops.size < count) {
            val created = createBlurBackdropDrawable() ?: return false
            blurBackdrops.add(created)
        }
        return true
    }

    /**
     * 按当前布局重算预览裁剪与局部模糊区域：
     * - 预览镜像默认位于窗口内容上方：模糊区域就是整块面板 28dp 圆角矩形（只模糊桌面，不糊上层镜像），
     *   玻璃 drawable 完整铺满面板，预览圆角外直接透出同源模糊玻璃；
     * - 菜单打开时预览镜像临时压回窗口内容下方：模糊区域排除可见镜像矩形，保持实时预览清晰，
     *   窗口内容由 SurfaceView 圆角打洞露出下方镜像；
     * - 同时按可见范围更新镜像 SurfaceView 的 setClipBounds（本地坐标），保证滚动裁剪正确。
     */
    private fun updatePreviewRegionsAndBlur() {
        val panelW = panel.width.takeIf { it > 0 } ?: windowBounds?.width ?: 0
        val panelH = panel.height.takeIf { it > 0 } ?: windowBounds?.height ?: 0
        if (panelW <= 0 || panelH <= 0) {
            previewRegionsDirty = true
            return
        }
        previewRegionsDirty = false
        val geometry = collectPreviewGeometry(panelW, panelH)
        val holes = geometry.holes
        if (!previewCornerLogged && holes.isNotEmpty()) {
            previewCornerLogged = true
            logger(
                Log.INFO,
                "FLOAT_PANEL_CORNER_PREVIEW_TOP_inset" + previewStrokeInsetPx +
                    "_radius" + previewInnerRadiusPx.roundToInt() +
                    "_blur" + (if (backdropBlurActive) 1 else 0),
                null,
            )
        }
        if (!backdropBlurActive) return
        val cornerMethod = blurSetCornerRadiiMethod
        if (cornerMethod == null) {
            fallbackFromLocalBlur("FLOAT_PANEL_BLUR_LOCAL_FALLBACK_REGION_FAILED")
            return
        }
        val excluded =
            if (previewMirrorBehind) {
                holes.map { hole ->
                    FloatPanelBlurRegion(hole.left, hole.top, hole.right, hole.bottom)
                }
            } else {
                emptyList()
            }
        val regions =
            FloatPanelBlurRegionRules.backgroundRegions(
                panelWidth = panelW.toFloat(),
                panelHeight = panelH.toFloat(),
                cornerRadius = dp(FloatPanelEdgeLayout.CORNER_RADIUS_DP).toFloat(),
                excluded = excluded,
            )
        if (!ensureBlurBackdropCount(regions.size)) {
            fallbackFromLocalBlur("FLOAT_PANEL_BLUR_LOCAL_FALLBACK_POOL_FAILED")
            return
        }
        val active = ArrayList<Drawable>(regions.size)
        for (index in blurBackdrops.indices) {
            val drawable = blurBackdrops[index]
            if (index < regions.size) {
                val region = regions[index]
                val radii = region.cornerRadii
                val ok =
                    runCatching {
                        cornerMethod.invoke(
                            drawable,
                            radii[0],
                            radii[1],
                            radii[2],
                            radii[3],
                            radii[4],
                            radii[5],
                            radii[6],
                            radii[7],
                        )
                        drawable.setBounds(
                            region.left.roundToInt(),
                            region.top.roundToInt(),
                            region.right.roundToInt(),
                            region.bottom.roundToInt(),
                        )
                        drawable.setVisible(true, false)
                        drawable.alpha = currentBlurRegionAlpha
                        true
                    }.getOrDefault(false)
                if (!ok) {
                    fallbackFromLocalBlur("FLOAT_PANEL_BLUR_LOCAL_FALLBACK_REGION_FAILED")
                    return
                }
                active.add(drawable)
            } else {
                runCatching {
                    drawable.alpha = 0
                    drawable.setVisible(false, false)
                }
            }
        }
        activeBlurBackdrops.clear()
        activeBlurBackdrops.addAll(active)
        panelBackground.setBlurBackdrops(active)
    }

    /**
     * 把目标 View 的当前可见布局矩形映射到面板本地坐标（考虑各层父容器的滚动偏移）。
     *
     * 注意不能用 View.offsetDescendantRectToMyCoords 映射 ScrollView 自身的视口：该方法会把
     * descendant（ScrollView）自己的 mScrollY 也减掉，导致滚动后视口坐标整体上移 scrollY，
     * 与正确映射的预览矩形求交后只覆盖预览顶部一小条（滚动后预览被模糊的根因）。
     * 这里逐级上溯：子 View 在父容器内的可见位置 = child.left/top - parent.scrollX/Y，
     * 而父容器自身视口不扣自己的 scroll（滚动只影响其子内容）。
     */
    private fun frameInPanel(target: View): Rect? {
        if (target.width <= 0 || target.height <= 0) return null
        val rect = Rect(0, 0, target.width, target.height)
        var current: View = target
        while (current !== panel) {
            val parent = current.parent as? View ?: return null
            rect.offset(current.left - parent.scrollX, current.top - parent.scrollY)
            current = parent
        }
        return rect
    }

    private data class PreviewRegionGeometry(
        val holes: List<RectF>,
        val viewport: RectF?,
    )

    /**
     * 计算当前镜像几何：
     * - holes：每个可见镜像 SurfaceView ∩ ScrollView 视口 ∩ 面板（菜单期压回内容下方时用于模糊排除）；
     * - 同时按可见范围更新镜像 SurfaceView 的 setClipBounds（镜像自身本地坐标），保证滚动裁剪正确；
     *   镜像位于预览描边环以内（内缩 0.5dp），几何以镜像视图自身矩形为准，滚动截断边平直。
     */
    private fun collectPreviewGeometry(panelW: Int, panelH: Int): PreviewRegionGeometry {
        if (cardHolders.isEmpty() || scroll.width <= 0 || scroll.height <= 0) {
            return PreviewRegionGeometry(emptyList(), null)
        }
        val viewport =
            frameInPanel(scroll) ?: return PreviewRegionGeometry(emptyList(), null)
        val viewportRect = RectF(viewport)
        val holes = ArrayList<RectF>()
        cardHolders.values.forEach { holder ->
            val mirror = holder.mirror
            if (mirror.width <= 0 || mirror.height <= 0) return@forEach
            val mirrorRect = frameInPanel(mirror) ?: return@forEach
            val visible =
                FloatPanelBlurRegionRules.visiblePreviewRect(
                    previewLeft = mirrorRect.left.toFloat(),
                    previewTop = mirrorRect.top.toFloat(),
                    previewRight = mirrorRect.right.toFloat(),
                    previewBottom = mirrorRect.bottom.toFloat(),
                    viewportLeft = viewport.left.toFloat(),
                    viewportTop = viewport.top.toFloat(),
                    viewportRight = viewport.right.toFloat(),
                    viewportBottom = viewport.bottom.toFloat(),
                    panelWidth = panelW.toFloat(),
                    panelHeight = panelH.toFloat(),
                )
            if (visible != null) {
                holes.add(RectF(visible.left, visible.top, visible.right, visible.bottom))
            }
            val localClip = Rect()
            if (visible != null) {
                val clip =
                    FloatPanelBlurRegionRules.localMirrorClipRect(
                        previewWidth = mirror.width,
                        previewHeight = mirror.height,
                        previewLeft = mirrorRect.left.toFloat(),
                        previewTop = mirrorRect.top.toFloat(),
                        visibleLeft = visible.left,
                        visibleTop = visible.top,
                        visibleRight = visible.right,
                        visibleBottom = visible.bottom,
                    )
                if (clip != null) {
                    localClip.set(
                        clip.left.roundToInt().coerceIn(0, mirror.width),
                        clip.top.roundToInt().coerceIn(0, mirror.height),
                        clip.right.roundToInt().coerceIn(0, mirror.width),
                        clip.bottom.roundToInt().coerceIn(0, mirror.height),
                    )
                }
            }
            if (localClip.right <= localClip.left || localClip.bottom <= localClip.top) {
                localClip.setEmpty()
            }
            val currentClip = mirror.clipBounds
            if (currentClip == null || currentClip != localClip) {
                mirror.setClipBounds(localClip)
            }
        }
        return PreviewRegionGeometry(holes, viewportRect)
    }

    /** 面板 alpha 动画同步所有局部模糊区域 alpha（0..255），避免面板未显示时模糊区域单独残留。 */
    private fun applyBackdropBlurAlpha(panelAlpha: Float) {
        val alpha = FloatPanelMaterialRules.blurRegionAlpha(panelAlpha)
        if (alpha == currentBlurRegionAlpha) return
        currentBlurRegionAlpha = alpha
        if (!backdropBlurActive) return
        activeBlurBackdrops.forEach { drawable ->
            runCatching { drawable.alpha = alpha }
        }
    }

    /**
     * 清空模糊 Drawable 池并从 VRI blurRegions 聚合器摘除，同时向窗口 SurfaceControl 立即提交
     * 空 blurRegions 事务（窗口移除前就清掉模糊区域，避免移除瞬间/之后残留模糊块或阴影）。
     */
    private fun clearBlurDrawables() {
        clearWindowBlurRegions()
        val pool = blurBackdrops.toList()
        blurBackdrops.clear()
        activeBlurBackdrops.clear()
        blurCreateMethod = null
        blurSetRadiusMethod = null
        blurSetCornerRadiiMethod = null
        blurSetColorMethod = null
        backdropBlurActive = false
        currentBlurRegionAlpha = 0
        panelBackground.setBlurBackdrops(emptyList())
        pool.forEach { drawable ->
            runCatching { drawable.alpha = 0 }
            runCatching { drawable.setVisible(false, false) }
            runCatching { drawable.callback = null }
        }
        // 聚合器/绘制可能仍挂起一帧旧区域：再清一次并释放 VRI 引用。
        clearWindowBlurRegions()
        blurRootImpl = null
    }

    /** 直接向窗口 VRI SurfaceControl 提交空 blurRegions，立即清除面板局部模糊区域。 */
    private fun clearWindowBlurRegions() {
        val rootImpl = blurRootImpl ?: return
        runCatching {
            val surfaceControl = OemReflection.callNoArg(rootImpl, "getSurfaceControl") ?: return
            val scClass = Class.forName("android.view.SurfaceControl")
            val txClass = Class.forName("android.view.SurfaceControl\$Transaction")
            val tx = txClass.getDeclaredConstructor().apply { isAccessible = true }.newInstance()
            val setBlurRegions =
                OemReflection.findMethod(
                    txClass,
                    "setBlurRegions",
                    scClass,
                    Array<FloatArray>::class.java,
                ) ?: return
            val apply = OemReflection.findMethod(txClass, "apply") ?: return
            setBlurRegions.invoke(tx, surfaceControl, emptyArray<FloatArray>())
            apply.invoke(tx)
        }
    }

    private fun failLocalBlur(code: String) {
        logger(Log.WARN, code, null)
        clearBlurDrawables()
        panelBackground.invalidateSelf()
        runCatching { panel.invalidate() }
    }

    private fun fallbackFromLocalBlur(code: String) {
        failLocalBlur(code)
        markPreviewRegionsDirty()
    }

    /** 释放局部模糊 Drawable（dispose/onDetachedFromWindow 调用）。 */
    private fun releaseBackdropBlur() {
        clearBlurDrawables()
        previewRegionsDirty = true
    }

    private fun registerPreviewRegionPreDraw() {
        if (preDrawListener != null) return
        val listener =
            ViewTreeObserver.OnPreDrawListener {
                if (previewRegionsDirty) {
                    updatePreviewRegionsAndBlur()
                }
                true
            }
        preDrawListener = listener
        runCatching { viewTreeObserver.addOnPreDrawListener(listener) }
    }

    private fun unregisterPreviewRegionPreDraw() {
        val listener = preDrawListener ?: return
        preDrawListener = null
        runCatching { viewTreeObserver.removeOnPreDrawListener(listener) }
    }

    private fun markPreviewRegionsDirty() {
        previewRegionsDirty = true
        runCatching { panel.invalidate() }
    }

    fun dispose() {
        releasing = true
        cancelPanelAnimator()
        pendingExitRemoval = null
        animStage = Stage.IDLE
        closeMenu()
        silenceMirrorSurfaces()
        unregisterPreviewRegionPreDraw()
        releaseBackdropBlur()
        onWindowBoundsChanged = null
        onExitStarted = null
        windowBounds = null
        mirrorTargets = emptySet()
        cardHolders.clear()
        snapshotByTaskKey.clear()
        boundsAspectByTaskKey.clear()
        liveFrameAspectByTaskKey.clear()
        cardContainer.removeAllViews()
    }

    /**
     * 展开前初始帧：面板按所在侧轻微偏移、缩小并透明，等 addView 后 [startEnterAnimation] 滑入淡入。
     * 只在窗口首次显示时调用；刷新卡片不会触发，避免列表跳动。
     */
    fun prepareEnterAnimation() {
        cancelPanelAnimator()
        pendingExitRemoval = null
        closeMenu()
        animStage = Stage.OPENING
        currentMotionAlpha = 0f
        applyMirrorVisibility()
        applyMotionFrame(FloatPanelMotionRules.enterFrame(0f, currentSide))
    }

    /** 开始展开动画（220ms 轻快滑入 + 淡入 + 轻微放大，背景模糊同步渐入；系统动画缩放生效；系统关闭动画时直接落到终态）。 */
    fun startEnterAnimation() {
        if (animStage != Stage.OPENING) return
        val scale = SystemMotion.durationScale()
        if (!SystemMotion.animationsRunning(scale)) {
            finishEnterAnimation(animated = false)
            return
        }
        val animDuration =
            FloatPanelMotionRules.scaledDurationMs(FloatPanelMotionRules.ENTER_DURATION_MS, scale)
        val animator =
            ValueAnimator.ofFloat(0f, 1f).apply {
                duration = animDuration
                addUpdateListener { animation ->
                    val progress = animation.animatedValue as? Float ?: 1f
                    applyMotionFrame(FloatPanelMotionRules.enterFrame(progress, currentSide))
                }
                addListener(
                    object : AnimatorListenerAdapter() {
                        override fun onAnimationEnd(animation: Animator) {
                            if (panelAnimator !== animation) return
                            panelAnimator = null
                            if (animStage == Stage.OPENING) {
                                finishEnterAnimation(animated = true)
                            }
                        }
                    },
                )
            }
        panelAnimator = animator
        ModuleLog.infoRepeatable("FLOAT_PANEL_ANIM_ENTER_START_ms" + animDuration + "_side" + currentSide)
        animator.start()
    }

    /**
     * 开始收起动画（180ms 反向收束 + 淡出 + 轻微缩小，背景模糊同步渐出）；动画结束调用 [onRemoved] 由窗口移除视图。
     * 正在展开时调用会取消展开并直接转入收起；已在收起则忽略重复调用。
     * 系统关闭动画或视图未附着时同步调用 [onRemoved]。
     */
    fun startExitAnimation(onRemoved: () -> Unit) {
        if (animStage == Stage.CLOSING) return
        onExitStarted?.invoke()
        cancelPanelAnimator()
        closeMenu()
        val scale = SystemMotion.durationScale()
        if (!SystemMotion.animationsRunning(scale) || !isAttachedToWindow) {
            animStage = Stage.CLOSING
            applyMirrorVisibility()
            applyMotionFrame(FloatPanelMotionRules.exitFrame(1f, currentSide))
            animStage = Stage.IDLE
            ModuleLog.infoRepeatable("FLOAT_PANEL_ANIM_EXIT_SKIPPED")
            onRemoved()
            return
        }
        animStage = Stage.CLOSING
        applyMirrorVisibility()
        pendingExitRemoval = onRemoved
        val animDuration =
            FloatPanelMotionRules.scaledDurationMs(FloatPanelMotionRules.EXIT_DURATION_MS, scale)
        val animator =
            ValueAnimator.ofFloat(0f, 1f).apply {
                duration = animDuration
                addUpdateListener { animation ->
                    val progress = animation.animatedValue as? Float ?: 1f
                    applyMotionFrame(FloatPanelMotionRules.exitFrame(progress, currentSide))
                }
                addListener(
                    object : AnimatorListenerAdapter() {
                        override fun onAnimationEnd(animation: Animator) {
                            if (panelAnimator !== animation) return
                            panelAnimator = null
                            finishExitAnimation()
                        }
                    },
                )
            }
        panelAnimator = animator
        ModuleLog.infoRepeatable("FLOAT_PANEL_ANIM_EXIT_START_ms" + animDuration + "_side" + currentSide)
        animator.start()
    }

    private fun finishEnterAnimation(animated: Boolean) {
        animStage = Stage.OPEN
        panelAnimator = null
        panel.translationX = 0f
        panel.alpha = 1f
        panel.scaleX = 1f
        panel.scaleY = 1f
        currentMotionAlpha = 1f
        applyMirrorVisibility()
        applyMirrorSurfaceAlpha(1f)
        applyBackdropBlurAlpha(1f)
        ModuleLog.infoRepeatable("FLOAT_PANEL_ANIM_ENTER_DONE_animated" + (if (animated) 1 else 0))
    }

    private fun finishExitAnimation() {
        if (animStage != Stage.CLOSING) return
        animStage = Stage.IDLE
        currentMotionAlpha = 0f
        applyMirrorVisibility()
        applyMirrorSurfaceAlpha(0f)
        panelAnimator = null
        applyBackdropBlurAlpha(0f)
        val callback = pendingExitRemoval
        pendingExitRemoval = null
        ModuleLog.infoRepeatable("FLOAT_PANEL_ANIM_EXIT_DONE")
        callback?.invoke()
    }

    private fun applyMotionFrame(frame: FloatPanelMotionFrame) {
        val frameWidth = windowBounds?.width ?: panelWidth
        val frameHeight = windowBounds?.height ?: panel.height
        panel.pivotX = frameWidth / 2f
        panel.pivotY = frameHeight / 2f
        panel.translationX = frame.translationXFraction * panelWidth.toFloat()
        panel.alpha = frame.alpha
        panel.scaleX = frame.scale
        panel.scaleY = frame.scale
        applyMirrorSurfaceAlpha(frame.alpha)
        applyBackdropBlurAlpha(frame.alpha)
    }

    private fun cancelPanelAnimator() {
        val animator = panelAnimator ?: return
        panelAnimator = null
        runCatching { animator.cancel() }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        registerPreviewRegionPreDraw()
        markPreviewRegionsDirty()
        if (backdropBlurCapable && !backdropBlurActive && blurBackdrops.isEmpty()) {
            setupLocalizedBackdropBlur()
        }
    }

    override fun onDetachedFromWindow() {
        cancelPanelAnimator()
        pendingExitRemoval = null
        animStage = Stage.IDLE
        silenceMirrorSurfaces()
        unregisterPreviewRegionPreDraw()
        releaseBackdropBlur()
        super.onDetachedFromWindow()
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        markPreviewRegionsDirty()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // 旋转/尺寸/安全区变化：重新读取真实显示屏度量，必要时同步更新窗口 bounds。
        reposition()
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        // 窗口不可聚焦、非模态且 bounds 等于最终面板矩形：面板窗口外触摸由系统直接透传
        // 桌面/下层应用，同时通过 ACTION_OUTSIDE 通知本视图自动收起（菜单打开时一并关闭）。
        if (event.actionMasked == MotionEvent.ACTION_OUTSIDE) {
            if (animStage != Stage.CLOSING) handleOutsideTouch()
            return false
        }
        // 收起期间窗口已置 FLAG_NOT_TOUCHABLE，这里也不消费事件，避免关闭动画吞掉下一次点击。
        if (animStage == Stage.CLOSING) return false
        // 展开动画期间忽略面板内触摸；动画只移动 panel.translationX，不改变窗口触摸区域。
        if (animStage == Stage.OPENING) return true
        return super.dispatchTouchEvent(event)
    }

    private fun handleOutsideTouch() {
        if (animStage == Stage.CLOSING) return
        val menuOpen = menuScrim != null
        if (menuOpen) closeMenu()
        ModuleLog.infoRepeatable("FLOAT_PANEL_TOUCH_PASS_THROUGH")
        ModuleLog.infoRepeatable("FLOAT_PANEL_OUTSIDE_DISMISS")
        if (menuOpen) ModuleLog.infoRepeatable("FLOAT_PANEL_MENU_CLOSED_OUTSIDE")
        callbacks.onDismissRequested()
    }

    // ---- 构建与更新 ----

    private fun buildEmptyView(): LinearLayout {
        val root =
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(16f), 0, dp(16f), 0)
                visibility = View.GONE
            }
        val iconWrap =
            FrameLayout(context).apply {
                layoutParams =
                    LinearLayout.LayoutParams(
                        dp(FloatPanelStyleRules.EMPTY_ICON_WRAP_DP),
                        dp(FloatPanelStyleRules.EMPTY_ICON_WRAP_DP),
                    ).apply {
                        bottomMargin = dp(10f)
                    }
                background =
                    roundedDrawable(
                        colors.iconPlaceholder,
                        FloatPanelStyleRules.EMPTY_ICON_WRAP_CORNER_RADIUS_DP,
                        null,
                    )
            }
        val icon =
            ImageView(context).apply {
                layoutParams =
                    FrameLayout.LayoutParams(
                        dp(FloatPanelStyleRules.EMPTY_ICON_SIZE_DP),
                        dp(FloatPanelStyleRules.EMPTY_ICON_SIZE_DP),
                        Gravity.CENTER,
                    )
                setImageDrawable(WindowGlyphDrawable(colors.labelSecondary))
                contentDescription = null
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
        iconWrap.addView(icon)
        val title =
            TextView(context).apply {
                text = FloatPanelText.EMPTY_TITLE
                // 紧凑空态：13sp medium 标题 + 11sp 摘要，与卡片 12sp 应用名层级协调。
                setTextSize(TypedValue.COMPLEX_UNIT_SP, FloatPanelStyleRules.EMPTY_TITLE_TEXT_SP)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                includeFontPadding = false
                setTextColor(colors.onSurface)
                gravity = Gravity.CENTER
            }
        val summary =
            TextView(context).apply {
                text = FloatPanelText.EMPTY_SUMMARY
                setTextSize(TypedValue.COMPLEX_UNIT_SP, FloatPanelStyleRules.EMPTY_SUMMARY_TEXT_SP)
                includeFontPadding = false
                setTextColor(colors.labelSecondary)
                gravity = Gravity.CENTER
                maxLines = 2
                layoutParams =
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    ).apply {
                        topMargin = dp(4f)
                    }
            }
        root.addView(iconWrap)
        root.addView(title)
        root.addView(summary)
        return root
    }

    /**
     * 卡片集合变化时的增量同步：保留仍在列表中的卡片视图（尤其镜像 SurfaceView 不重建、不释放），
     * 只移除被删卡片的视图、为新增卡片创建视图；顺序变化用 bringChildToFront 调整，不 detach 已有视图。
     */
    private fun syncCards(
        cards: List<FloatPanelCard>,
        visuals: Map<String, FloatPanelVisual>,
    ) {
        val desiredKeys = cards.mapTo(LinkedHashSet()) { it.taskKey }
        val removedKeys = cardHolders.keys.filter { it !in desiredKeys }
        removedKeys.forEach { key ->
            val holder = cardHolders.remove(key) ?: return@forEach
            boundsAspectByTaskKey.remove(key)
            liveFrameAspectByTaskKey.remove(key)
            cardContainer.removeView(holder.root)
        }
        if (menuTaskKey != null && menuTaskKey !in desiredKeys) closeMenu()
        cards.forEach { card ->
            val existing = cardHolders[card.taskKey]
            if (existing == null) {
                val holder =
                    createCardView(
                        card = card,
                        visual = visuals[card.taskKey],
                        snapshot = snapshotByTaskKey[card.taskKey],
                    )
                cardHolders[card.taskKey] = holder
                cardContainer.addView(holder.root, cardLayoutParams())
            } else {
                // 原地更新文字/图标/快照/预览高度；不重建卡片与镜像 SurfaceView。
                updateVisual(card.taskKey, visuals[card.taskKey]?.label, visuals[card.taskKey]?.icon)
                val snapshot = snapshotByTaskKey[card.taskKey]
                if (snapshot != null) {
                    existing.snapshot.setImageBitmap(snapshot)
                    existing.snapshot.visibility = View.VISIBLE
                    existing.placeholder.visibility = View.GONE
                }
                updatePreviewHeight(existing.preview, card.taskKey)
            }
        }
        val orderMatches =
            cards.size == cardContainer.childCount &&
                cards.indices.all { index ->
                    val holder = cardHolders[cards[index].taskKey] ?: return@all false
                    cardContainer.getChildAt(index) === holder.root
                }
        if (!orderMatches) {
            // bringChildToFront 只调整子视图顺序，不 detach 已有 SurfaceView；按目标顺序依次前置即得目标顺序。
            cards.forEach { card ->
                cardHolders[card.taskKey]?.root?.let { cardContainer.bringChildToFront(it) }
            }
        }
        cards.forEachIndexed { index, card ->
            val holder = cardHolders[card.taskKey] ?: return@forEachIndexed
            val dividerVisibility = if (index == cards.lastIndex) View.GONE else View.VISIBLE
            if (holder.divider.visibility != dividerVisibility) {
                holder.divider.visibility = dividerVisibility
            }
        }
        applyMirrorVisibility()
        markPreviewRegionsDirty()
    }

    private fun cardLayoutParams(): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        )

    private fun createCardView(
        card: FloatPanelCard,
        visual: FloatPanelVisual?,
        snapshot: Bitmap?,
    ): CardHolder {
        val displayName = visual?.label ?: card.appName ?: card.packageName
        val appIcon = visual?.icon
        val cardPadding = dp(FloatPanelEdgeLayout.CARD_PADDING_DP)
        val root =
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                // 极简系统卡片：去掉厚重白底/大圆角块，只保留内容与底部细分隔线。
                foreground = rippleDrawable(colors.ripple, FloatPanelEdgeLayout.CARD_CORNER_RADIUS_DP)
                // 卡片按 12dp 圆角裁剪子内容/按压反馈，避免任何尖角漏出。
                outlineProvider = roundedOutlineProvider(FloatPanelEdgeLayout.CARD_CORNER_RADIUS_DP)
                clipToOutline = true
                setPadding(cardPadding, 0, cardPadding, dp(FloatPanelEdgeLayout.CARD_SPACING_DP))
                isClickable = true
                isFocusable = true
                contentDescription = FloatPanelText.cardA11y(displayName)
                setOnClickListener { callbacks.onCardClick(card.taskKey) }
            }
        val header =
            LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams =
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        dp(FloatPanelStyleRules.CARD_HEADER_HEIGHT_DP),
                    )
            }
        val iconView =
            ImageView(context).apply {
                layoutParams =
                    LinearLayout.LayoutParams(
                        dp(FloatPanelStyleRules.CARD_ICON_SIZE_DP),
                        dp(FloatPanelStyleRules.CARD_ICON_SIZE_DP),
                    )
                scaleType = ImageView.ScaleType.FIT_CENTER
                clipToOutline = true
                outlineProvider = roundedOutlineProvider(FloatPanelStyleRules.CARD_ICON_CORNER_RADIUS_DP)
                if (appIcon != null) {
                    setImageBitmap(appIcon)
                } else {
                    background =
                        roundedDrawable(
                            colors.iconPlaceholder,
                            FloatPanelStyleRules.CARD_ICON_CORNER_RADIUS_DP,
                            null,
                        )
                }
            }
        val nameView =
            TextView(context).apply {
                layoutParams =
                    LinearLayout.LayoutParams(
                        0,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        1f,
                    ).apply {
                        marginStart = dp(FloatPanelStyleRules.CARD_NAME_MARGIN_START_DP)
                        marginEnd = dp(FloatPanelStyleRules.CARD_NAME_MARGIN_END_DP)
                    }
                // 官方系统侧边栏实测标签约 12sp 系统常规字重（墨迹高约 32–35px @3.5）；
                // 单行省略、紧致行高，不再用大号粗体，不挤压 22dp 图标与 30dp 三点按钮。
                setTextSize(TypedValue.COMPLEX_UNIT_SP, FloatPanelStyleRules.CARD_NAME_TEXT_SP)
                typeface = Typeface.create("sans-serif", Typeface.NORMAL)
                includeFontPadding = false
                setLineSpacing(0f, 1f)
                setTextColor(colors.onSurface)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                text = displayName
            }
        val moreView =
            MoreButton(context).apply {
                layoutParams =
                    LinearLayout.LayoutParams(
                        dp(FloatPanelStyleRules.CARD_MORE_SIZE_DP),
                        dp(FloatPanelStyleRules.CARD_MORE_SIZE_DP),
                    )
                contentDescription = FloatPanelText.moreActions(displayName)
                setOnClickListener { openMenu(card.taskKey, this) }
            }
        header.addView(iconView)
        header.addView(nameView)
        header.addView(moreView)

        val preview =
            FrameLayout(context).apply {
                layoutParams =
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        dp(120f),
                    ).apply {
                        topMargin = dp(FloatPanelStyleRules.CARD_PREVIEW_TOP_MARGIN_DP)
                    }
                // 预览外框只负责 10dp 圆角轮廓与 0.5dp 细描边；内层内容按描边宽度内缩，
                // 镜像位于描边环以内且圆角同心（3.5 密度下外 35px、内 33px），描边始终可见。
                outlineProvider = roundedOutlineProvider(FloatPanelEdgeLayout.PREVIEW_CORNER_RADIUS_DP)
                clipToOutline = true
                foreground =
                    roundedDrawable(
                        Color.TRANSPARENT,
                        FloatPanelEdgeLayout.PREVIEW_CORNER_RADIUS_DP,
                        colors.previewStroke,
                    )
            }
        val previewContent =
            FrameLayout(context).apply {
                layoutParams =
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT,
                    ).apply {
                        setMargins(
                            previewStrokeInsetPx,
                            previewStrokeInsetPx,
                            previewStrokeInsetPx,
                            previewStrokeInsetPx,
                        )
                    }
                background =
                    roundedDrawable(
                        colors.placeholder,
                        previewInnerRadiusDp,
                        null,
                    )
                outlineProvider = roundedOutlineProvider(previewInnerRadiusDp)
                clipToOutline = true
                clipChildren = true
            }
        val snapshotView =
            ImageView(context).apply {
                layoutParams =
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT,
                    )
                scaleType = ImageView.ScaleType.CENTER_CROP
                clipToOutline = true
                outlineProvider = roundedOutlineProvider(previewInnerRadiusDp)
                visibility = if (snapshot != null) View.VISIBLE else View.GONE
                if (snapshot != null) setImageBitmap(snapshot)
            }
        // 实时抓帧层：普通 ImageView，由内层圆角容器正常合成/裁剪（无 SurfaceView 独立层问题）。
        val liveView =
            ImageView(context).apply {
                layoutParams =
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT,
                    )
                scaleType = ImageView.ScaleType.CENTER_CROP
                clipToOutline = true
                outlineProvider = roundedOutlineProvider(previewInnerRadiusDp)
                visibility = View.GONE
            }
        val placeholder =
            LinearLayout(context).apply {
                layoutParams =
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT,
                    )
                gravity = Gravity.CENTER
                visibility = if (snapshot != null) View.GONE else View.VISIBLE
            }
        val previewIcon =
            ImageView(context).apply {
                layoutParams =
                    LinearLayout.LayoutParams(
                        dp(FloatPanelStyleRules.PREVIEW_PLACEHOLDER_ICON_DP),
                        dp(FloatPanelStyleRules.PREVIEW_PLACEHOLDER_ICON_DP),
                    )
                scaleType = ImageView.ScaleType.FIT_CENTER
                clipToOutline = true
                outlineProvider =
                    roundedOutlineProvider(FloatPanelStyleRules.PREVIEW_PLACEHOLDER_ICON_RADIUS_DP)
                if (appIcon != null) setImageBitmap(appIcon)
            }
        // 实时镜像层：SurfaceView 由 SurfaceFlinger 直接合成 mirrorSurface(task.getSurfaceControl())。
        // 默认置于窗口内容之上（setZOrderOnTop(true)）：窗口局部模糊与玻璃铺满整块面板（模糊只作用于其
        // 后方桌面，不糊实时镜像），镜像自身圆角外的四角直接透出与面板同源的模糊玻璃，彻底消除固定色
        // 角蒙版错色/未模糊角块；菜单打开时由 setPreviewMirrorBehind 临时压回内容下方，不释放镜像。
        val mirrorView =
            SurfaceView(context).apply {
                layoutParams =
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT,
                    )
                visibility = View.GONE
                setWillNotDraw(true)
                holder.setFormat(PixelFormat.TRANSLUCENT)
                runCatching { setZOrderOnTop(!previewMirrorBehind) }
                outlineProvider = roundedOutlineProvider(previewInnerRadiusDp)
                clipToOutline = true
                // ColorOS SurfaceViewExtImpl.isShowSurfaceCornerRadius() 默认 true：SurfaceView 每次
                // performSurfaceTransaction 会把 mSurfaceControl.cornerRadius 重置为自身 mCornerRadius。
                // 调用 SurfaceView.setCornerRadius(预览内层圆角) 让框架持续维护父层圆角并裁剪镜像子层；
                // 开启 setEnableSurfaceClipping 并配合滚动时 setClipBounds，补偿 mCornerRadius>0 后关闭的
                // 自动视口裁剪（菜单期压回内容下方时，同一 mCornerRadius 也用于窗口内容圆角打洞）。
                val sv = this
                val floatType = Float::class.javaPrimitiveType ?: Float::class.java
                val boolType = Boolean::class.javaPrimitiveType ?: Boolean::class.java
                val setCornerMethod =
                    OemReflection.findMethod(SurfaceView::class.java, "setCornerRadius", floatType)
                val setClippingMethod =
                    OemReflection.findMethod(SurfaceView::class.java, "setEnableSurfaceClipping", boolType)
                val cornerPx = previewInnerRadiusPx
                val svCornerApplied =
                    if (setCornerMethod != null && setClippingMethod != null) {
                        runCatching {
                            setCornerMethod.invoke(sv, cornerPx)
                            setClippingMethod.invoke(sv, true)
                            true
                        }.getOrDefault(false)
                    } else {
                        false
                    }
                logger(
                    Log.INFO,
                    if (svCornerApplied) {
                        "FLOAT_PANEL_CORNER_SV_ON_radius" + cornerPx.roundToInt() +
                            "_inset" + previewStrokeInsetPx
                    } else {
                        "FLOAT_PANEL_CORNER_SV_FALLBACK"
                    },
                    null,
                )
            }
        mirrorView.holder.addCallback(
            object : SurfaceHolder.Callback {
                override fun surfaceCreated(holder: SurfaceHolder) {
                    // 尺寸在 surfaceChanged 里给出，届时再绑定镜像。
                }

                override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                    if (width > 0 && height > 0) {
                        callbacks.onMirrorSurface(card.taskKey, card.taskId, mirrorView, width, height)
                    }
                }

                override fun surfaceDestroyed(holder: SurfaceHolder) {
                    callbacks.onMirrorSurfaceDestroyed(card.taskKey, mirrorView)
                }
            },
        )
        val divider =
            View(context).apply {
                setBackgroundColor(colors.divider)
                layoutParams =
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        maxOf(1, dp(FloatPanelStyleRules.CARD_DIVIDER_HEIGHT_DP)),
                    ).apply {
                        topMargin = dp(FloatPanelStyleRules.CARD_DIVIDER_TOP_MARGIN_DP)
                    }
            }
        placeholder.addView(previewIcon)
        previewContent.addView(snapshotView)
        previewContent.addView(placeholder)
        previewContent.addView(liveView)
        previewContent.addView(mirrorView)
        preview.addView(previewContent)
        root.addView(header)
        root.addView(preview)
        root.addView(divider)
        updatePreviewHeight(preview, card.taskKey)
        return CardHolder(
            root = root,
            icon = iconView,
            name = nameView,
            more = moreView,
            preview = preview,
            snapshot = snapshotView,
            placeholder = placeholder,
            previewIcon = previewIcon,
            liveView = liveView,
            mirror = mirrorView,
            divider = divider,
        )
    }

    /** 12dp 圆角轮廓：给预览 ImageView 自身裁剪，避免依赖父容器 clipToOutline。 */
    private fun roundedOutlineProvider(radiusDp: Float): ViewOutlineProvider =
        object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                if (view.width <= 0 || view.height <= 0) {
                    outline.setEmpty()
                    return
                }
                outline.setRoundRect(
                    0,
                    0,
                    view.width,
                    view.height,
                    dp(radiusDp).toFloat(),
                )
            }
        }

    private fun updateEmptyState(empty: Boolean) {
        emptyView.visibility = if (empty) View.VISIBLE else View.GONE
        scroll.visibility = if (empty) View.GONE else View.VISIBLE
        if (empty) {
            closeMenu()
            cardContainer.removeAllViews()
            cardHolders.clear()
            boundsAspectByTaskKey.clear()
            liveFrameAspectByTaskKey.clear()
            applyMirrorVisibility()
        }
        markPreviewRegionsDirty()
    }

    private fun updateClearButton(enabled: Boolean) {
        clearButton.isEnabled = enabled
        clearButton.isClickable = enabled
        clearButton.setTextColor(if (enabled) colors.primary else colors.labelTertiary)
        clearDivider.visibility = if (enabled) View.VISIBLE else View.INVISIBLE
    }

    /**
     * 预览高度：按统一 aspect（高/宽 1.0..2.2）计算，来源优先级为真实任务 bounds → live 帧宽高 →
     * 默认 16:9；绝不使用缓存快照尺寸决定高度（静态与实时卡比例一致，快照到达不改高度）。
     */
    private fun updatePreviewHeight(preview: FrameLayout, taskKey: String) {
        val cardWidth =
            panelWidth -
                dp(FloatPanelEdgeLayout.HORIZONTAL_PADDING_DP) * 2 -
                dp(FloatPanelEdgeLayout.CARD_PADDING_DP) * 2
        if (cardWidth <= 0) return
        val card = cards.firstOrNull { it.taskKey == taskKey }
        val ratio = previewAspectFor(taskKey, card?.taskId)
        val target = (cardWidth * ratio).roundToInt().coerceAtLeast(1)
        val lp = preview.layoutParams as? LinearLayout.LayoutParams ?: return
        if (lp.height != target) {
            lp.height = target
            preview.layoutParams = lp
            markPreviewRegionsDirty()
        }
    }

    private fun previewAspectFor(taskKey: String, taskId: Int?): Float {
        boundsAspectByTaskKey[taskKey]?.let { return it }
        if (taskId != null && taskId > 0) {
            val fromBounds = callbacks.previewAspectForTask(taskId)
            if (fromBounds != null) {
                boundsAspectByTaskKey[taskKey] = fromBounds
                return fromBounds
            }
        }
        val liveAspect = liveFrameAspectByTaskKey[taskKey]
        if (liveAspect != null && liveAspect > 0f) return liveAspect
        return FloatPanelEdgeLayout.DEFAULT_PREVIEW_ASPECT
    }

    // ---- 几何 ----

    /**
     * 系统风格悬浮面板：四边与屏幕边缘/安全区留 16dp 基础边距；宽度约 40% 屏宽，高度固定为
     * 屏高约 70%（参考 ColorOS 官方侧边栏，不随卡片数量缩小），在安全区内垂直居中；
     * 四角统一 28dp 圆角；窗口 bounds 与面板布局共用同一矩形，尺寸/位置变化同步 updateViewLayout。
     */
    private fun reposition() {
        val bounds = resolveFloatPanelBounds(context, currentSide) ?: return
        panelWidth = bounds.width
        cardHolders.forEach { (taskKey, holder) ->
            updatePreviewHeight(holder.preview, taskKey)
        }
        val boundsChanged = bounds != windowBounds
        windowBounds = bounds
        val lp = panel.layoutParams as? FrameLayout.LayoutParams
        if (lp != null &&
            (lp.width != bounds.width ||
                lp.height != bounds.height ||
                lp.leftMargin != 0 ||
                lp.topMargin != 0)
        ) {
            lp.width = bounds.width
            lp.height = bounds.height
            lp.leftMargin = 0
            lp.topMargin = 0
            lp.gravity = Gravity.TOP or Gravity.START
            panel.layoutParams = lp
        }
        // 背景（局部模糊区域 + 玻璃）bounds 与面板矩形同步，避免首帧模糊区域延迟/错位。
        panelBackground.setBounds(0, 0, bounds.width, bounds.height)
        markPreviewRegionsDirty()
        if (boundsChanged) {
            logger(
                Log.INFO,
                "FLOAT_PANEL_LAYOUT_BOUNDS_l" + bounds.left + "_t" + bounds.top +
                    "_w" + bounds.width + "_h" + bounds.height + "_fixed1",
                null,
            )
            onWindowBoundsChanged?.invoke(bounds)
        }
    }

    // ---- 菜单 ----

    private fun openMenu(taskKey: String, anchorView: View) {
        closeMenu()
        menuTaskKey = taskKey
        val scrim = MenuScrim(context)
        val muteState = callbacks.cardMuteState(taskKey)
        val itemHeight = dp(FloatPanelStyleRules.MENU_ITEM_HEIGHT_DP)
        val verticalPadding = dp(FloatPanelStyleRules.MENU_VERTICAL_PADDING_DP)
        val dividerHeight = maxOf(1, dp(FloatPanelStyleRules.CARD_DIVIDER_HEIGHT_DP))
        val menu =
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                background =
                    roundedDrawable(
                        colors.menuSurface,
                        FloatPanelStyleRules.MENU_CORNER_RADIUS_DP,
                        colors.menuStroke,
                    )
                outlineProvider = roundedOutlineProvider(FloatPanelStyleRules.MENU_CORNER_RADIUS_DP)
                elevation = dp(6f).toFloat()
                isClickable = true
                setPadding(0, verticalPadding, 0, verticalPadding)
            }
        fun createItem(
            label: String,
            labelColor: Int,
            enabled: Boolean,
            onClick: (() -> Unit)?,
        ): TextView =
            TextView(context).apply {
                text = label
                gravity = Gravity.CENTER_VERTICAL
                setTextSize(TypedValue.COMPLEX_UNIT_SP, FloatPanelStyleRules.MENU_TEXT_SP)
                typeface = Typeface.create("sans-serif", Typeface.NORMAL)
                includeFontPadding = false
                setTextColor(labelColor)
                setPadding(dp(14f), 0, dp(14f), 0)
                layoutParams =
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        itemHeight,
                    )
                isFocusable = true
                if (enabled && onClick != null) {
                    isClickable = true
                    background =
                        rippleDrawable(colors.ripple, FloatPanelStyleRules.MENU_ITEM_CORNER_RADIUS_DP)
                    setOnClickListener {
                        closeMenu()
                        onClick()
                    }
                } else {
                    isClickable = false
                    isEnabled = false
                    alpha = 0.45f
                }
            }
        val muteEnabled = muteState != null
        val muteItem =
            createItem(
                label =
                    if (muteState == true) FloatPanelText.MENU_UNMUTE else FloatPanelText.MENU_MUTE,
                labelColor = if (muteEnabled) colors.onSurface else colors.labelTertiary,
                enabled = muteEnabled,
            ) { callbacks.onCardMute(taskKey) }
        menu.addView(muteItem)
        val divider =
            View(context).apply {
                setBackgroundColor(colors.divider)
                layoutParams =
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        dividerHeight,
                    ).apply {
                        setMargins(dp(10f), 0, dp(10f), 0)
                    }
            }
        menu.addView(divider)
        val closeItem =
            createItem(
                label = FloatPanelText.MENU_CLOSE,
                labelColor = colors.error,
                enabled = true,
            ) { callbacks.onCardClose(taskKey) }
        menu.addView(closeItem)
        val menuWidth =
            minOf(
                dp(FloatPanelStyleRules.MENU_WIDTH_DP),
                maxOf(dp(FloatPanelStyleRules.MENU_MIN_WIDTH_DP), panelWidth - dp(16f)),
            )
        val menuHeight = verticalPadding * 2 + itemHeight * 2 + dividerHeight
        val location = IntArray(2)
        anchorView.getLocationInWindow(location)
        val margin = dp(FloatPanelStyleRules.MENU_MARGIN_DP)
        // 菜单与遮罩位于只覆盖面板窗口的根视图内：坐标/clamp 都以窗口局部坐标计算。
        // 面板窗口内点菜单外只关菜单；面板窗口外触摸透传并由 ACTION_OUTSIDE 收起面板。
        val windowWidth = windowBounds?.width ?: width
        val windowHeight = windowBounds?.height ?: height
        val menuLeft =
            (windowWidth - menuWidth - margin)
                .coerceIn(margin, maxOf(margin, windowWidth - menuWidth - margin))
        val belowTop = location[1] + anchorView.height + dp(4f)
        val aboveTop = location[1] - menuHeight - dp(4f)
        val minTop = margin
        val maxTop = maxOf(minTop, windowHeight - menuHeight - margin)
        val preferredTop =
            if (belowTop + menuHeight <= windowHeight - margin) belowTop else aboveTop
        val menuTop = preferredTop.coerceIn(minTop, maxTop)
        scrim.addView(
            menu,
            FrameLayout.LayoutParams(
                menuWidth,
                menuHeight,
                Gravity.TOP or Gravity.START,
            ).apply {
                leftMargin = menuLeft
                topMargin = menuTop
            },
        )
        // 根视图尺寸等于面板窗口 bounds，MATCH_PARENT 遮罩仅覆盖面板窗口范围。
        addView(
            scrim,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            ),
        )
        menuScrim = scrim
        menuCard = menu
        setPreviewMirrorBehind(true)
        applyMirrorVisibility()
        val muteTag =
            when (muteState) {
                true -> "on"
                false -> "off"
                null -> "disabled"
            }
        ModuleLog.infoRepeatable("FLOAT_PANEL_MENU_OPENED_items2_mute" + muteTag)
    }

    private fun closeMenu() {
        menuTaskKey = null
        val scrim = menuScrim ?: return
        menuScrim = null
        menuCard = null
        removeView(scrim)
        setPreviewMirrorBehind(false)
        applyMirrorVisibility()
    }

    // ---- 工具 ----

    private fun dp(value: Float): Int = (value * density + 0.5f).toInt()

    private fun roundedDrawable(color: Int, radiusDp: Float, strokeColor: Int?): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp).toFloat()
            setColor(color)
            if (strokeColor != null) {
                setStroke(maxOf(1, dp(0.5f)), strokeColor)
            }
        }

    /** 生成低 alpha 明暗噪点平铺（96px tile），模拟系统毛玻璃的细微磨砂颗粒。 */
    private fun buildFrostNoisePaint(): Paint? =
        runCatching {
            val size = 96
            val pixels = IntArray(size * size)
            val random = Random(0x46C0FFEE)
            for (i in pixels.indices) {
                val alpha = random.nextInt(40)
                if (alpha == 0) continue
                val tone = if (random.nextBoolean()) 0xFFFFFF else 0x000000
                pixels[i] = (alpha shl 24) or tone
            }
            val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            bitmap.setPixels(pixels, 0, size, 0, 0, size, size)
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = BitmapShader(bitmap, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
            }
        }.getOrNull()

    /**
     * 面板背景容器：先画各局部模糊 Drawable（默认整块面板圆角矩形；菜单期按可见镜像矩形拆分），
     * 再画完整的玻璃/磨砂表面（预览镜像/抓帧/快照自身处理 10dp 圆角，不再挖玻璃洞）。
     * 每个模糊 Drawable 的 bounds 由 updatePreviewRegionsAndBlur 设置。
     */
    private inner class PanelBackgroundDrawable(
        radii: FloatPanelEdgeRadii,
    ) : Drawable() {
        private val glass = GlassPanelDrawable(radii)
        private var blurBackdrops: List<Drawable> = emptyList()
        private var drawableAlpha = 255

        fun setBlurBackdrops(next: List<Drawable>) {
            blurBackdrops = next
            invalidateSelf()
        }

        override fun draw(canvas: Canvas) {
            for (index in blurBackdrops.indices) {
                blurBackdrops[index].draw(canvas)
            }
            glass.draw(canvas)
        }

        override fun setBounds(left: Int, top: Int, right: Int, bottom: Int) {
            super.setBounds(left, top, right, bottom)
            glass.setBounds(left, top, right, bottom)
        }

        override fun setVisible(visible: Boolean, restart: Boolean): Boolean {
            val changed = super.setVisible(visible, restart)
            glass.setVisible(visible, restart)
            return changed
        }

        override fun setAlpha(alpha: Int) {
            val clamped = alpha.coerceIn(0, 255)
            if (drawableAlpha == clamped) return
            drawableAlpha = clamped
            glass.alpha = clamped
            invalidateSelf()
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
            glass.colorFilter = colorFilter
            invalidateSelf()
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    /**
     * 面板毛玻璃表面：
     * - 局部圆角模糊已启用时：半透明玻璃底（[FloatPanelMaterialRules.surfaceArgb]）+ 顶部柔光/底部微暗 +
     *   细噪点 + 顶部亮/底部弱的内高光描边，四角按 28dp 圆角裁剪，让模糊后的背景透出；
     * - 无局部模糊兜底时：底色调成 ≥92% 不透明并略强噪点，确保不露出下层重复画面或黑块；
     * - 不使用花哨渐变与厚重外阴影（窗口 bounds 紧贴面板，外阴影会被窗口裁剪，改用内高光/微暗塑形）。
     */
    private inner class GlassPanelDrawable(
        private val radii: FloatPanelEdgeRadii,
    ) : Drawable() {
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val overlayPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val noisePaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val borderPaint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
            }
        private val path = Path()
        private val borderPath = Path()
        private val rect = RectF()
        private val borderRect = RectF()
        private var drawableAlpha = 255

        override fun draw(canvas: Canvas) {
            val b = bounds
            if (b.isEmpty) return
            val left = b.left.toFloat()
            val top = b.top.toFloat()
            val right = b.right.toFloat()
            val bottom = b.bottom.toFloat()
            val height = b.height().toFloat()
            val radius = radii.topLeft.coerceAtLeast(0f)
            rect.set(left, top, right, bottom)
            path.reset()
            // 玻璃完整铺满 28dp 圆角面板；预览镜像默认在窗口内容上层遮住自身区域，菜单期压回下层时
            // 由 SurfaceView 在窗口内容圆角打洞，圆角外直接透出与四周同源的模糊玻璃。
            path.addRoundRect(rect, radius, radius, Path.Direction.CW)

            val blurActive = backdropBlurActive
            val surface = FloatPanelMaterialRules.surfaceArgb(darkTheme, blurActive)
            fillPaint.color = scaleAlpha(surface, drawableAlpha)
            canvas.drawPath(path, fillPaint)

            val save = canvas.save()
            canvas.clipPath(path)
            // 顶部柔光与底部微暗：低对比，给半透明玻璃一点厚度。
            overlayPaint.shader =
                LinearGradient(
                    0f,
                    top,
                    0f,
                    top + height * 0.55f,
                    scaleAlpha(colors.sheenTop, drawableAlpha),
                    scaleAlpha(colors.sheenTop and 0x00FFFFFF, 0),
                    Shader.TileMode.CLAMP,
                )
            canvas.drawRect(rect, overlayPaint)
            overlayPaint.shader =
                LinearGradient(
                    0f,
                    bottom - height * 0.32f,
                    0f,
                    bottom,
                    scaleAlpha(colors.sheenBottom and 0x00FFFFFF, 0),
                    scaleAlpha(colors.sheenBottom, drawableAlpha),
                    Shader.TileMode.CLAMP,
                )
            canvas.drawRect(rect, overlayPaint)
            val noise = frostNoisePaint
            if (noise != null) {
                noisePaint.shader = noise.shader
                val noiseAlpha =
                    if (blurActive) {
                        if (darkTheme) 90 else 80
                    } else {
                        if (darkTheme) 120 else 105
                    }
                noisePaint.alpha = noiseAlpha * drawableAlpha / 255
                canvas.drawRect(rect, noisePaint)
            }
            canvas.restoreToCount(save)

            // 内高光描边：顶部亮、底部弱，模拟玻璃边缘反光。
            val stroke = dp(FloatPanelStyleRules.PANEL_STROKE_DP).coerceAtLeast(1).toFloat()
            val inset = stroke / 2f
            borderRect.set(left + inset, top + inset, right - inset, bottom - inset)
            val innerRadius = (radius - inset).coerceAtLeast(0f)
            borderPath.reset()
            borderPath.addRoundRect(borderRect, innerRadius, innerRadius, Path.Direction.CW)
            borderPaint.strokeWidth = stroke
            borderPaint.shader =
                LinearGradient(
                    0f,
                    top,
                    0f,
                    bottom,
                    scaleAlpha(colors.panelStrokeTop, drawableAlpha),
                    scaleAlpha(colors.panelStrokeBottom, drawableAlpha),
                    Shader.TileMode.CLAMP,
                )
            canvas.drawPath(borderPath, borderPaint)
        }

        private fun scaleAlpha(color: Int, alpha: Int): Int {
            val baseAlpha = color ushr 24
            val scaled = baseAlpha * alpha.coerceIn(0, 255) / 255
            return (scaled shl 24) or (color and 0x00FFFFFF)
        }

        override fun setAlpha(alpha: Int) {
            val clamped = alpha.coerceIn(0, 255)
            if (drawableAlpha == clamped) return
            drawableAlpha = clamped
            invalidateSelf()
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
            fillPaint.colorFilter = colorFilter
            invalidateSelf()
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    /** 系统风格按压水波纹：圆角遮罩 + 主题涟漪色，用于卡片、三点按钮、菜单项与清除按钮。 */
    private fun rippleDrawable(rippleColor: Int, radiusDp: Float): RippleDrawable {
        val mask =
            GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(radiusDp).toFloat()
                setColor(Color.WHITE)
            }
        return RippleDrawable(ColorStateList.valueOf(rippleColor), null, mask)
    }

    /** 三点更多按钮：系统侧边栏小号纵向三点，30dp 触摸区 + 圆形按压反馈。 */
    private inner class MoreButton(context: Context) : View(context) {
        private val paint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = colors.labelSecondary
            }

        init {
            isClickable = true
            isFocusable = true
            background = rippleDrawable(colors.ripple, FloatPanelStyleRules.CARD_MORE_SIZE_DP / 2f)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val cx = width / 2f
            val cy = height / 2f
            val radius = dp(FloatPanelStyleRules.MORE_DOT_RADIUS_DP).toFloat()
            val gap = dp(FloatPanelStyleRules.MORE_DOT_GAP_DP).toFloat()
            canvas.drawCircle(cx, cy - gap, radius, paint)
            canvas.drawCircle(cx, cy, radius, paint)
            canvas.drawCircle(cx, cy + gap, radius, paint)
        }
    }

    /**
     * 菜单遮罩：只覆盖面板窗口范围（根视图与面板同尺寸，不再是全屏遮罩）。
     * 面板窗口内点菜单外只关菜单；面板窗口外触摸透传下层并由 ACTION_OUTSIDE 收起面板。
     */
    private inner class MenuScrim(context: Context) : FrameLayout(context) {
        init {
            setBackgroundColor(Color.TRANSPARENT)
            isClickable = true
            // 菜单遮罩必须高于面板与菜单弹层，否则会被按 Z 序压住导致点不开/点不到。
            elevation = dp(24f).toFloat()
            // 独立高 Z 层需要硬件层/阴影绘制；保持透明不参与背景绘制。
            clipChildren = false
        }

        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                val menu = menuCard
                val inside =
                    menu != null &&
                        event.x >= menu.left &&
                        event.x < menu.left + menu.width &&
                        event.y >= menu.top &&
                        event.y < menu.top + menu.height
                if (!inside) {
                    closeMenu()
                    ModuleLog.infoRepeatable("FLOAT_PANEL_MENU_CLOSED_OUTSIDE")
                    return true
                }
            }
            return super.dispatchTouchEvent(event)
        }
    }

    private class CardHolder(
        val root: LinearLayout,
        val icon: ImageView,
        val name: TextView,
        val more: View,
        val preview: FrameLayout,
        val snapshot: ImageView,
        val placeholder: LinearLayout,
        val previewIcon: ImageView,
        val liveView: ImageView,
        val mirror: SurfaceView,
        val divider: View,
    )

}

/**
 * 直接通过 SurfaceControl.Transaction 同步 SurfaceView 独立图层的 alpha。
 *
 * SurfaceView 默认位于窗口内容 surface 下方，不会继承 panel View 的 alpha 动画；进场/退场时
 * 必须把镜像层 alpha 与面板 alpha 同步（并可在窗口移除前归零），否则面板淡出后预览镜像层
 * 仍保持不透明，形成残影。失败时静默忽略（不影响窗口移除与正常释放）。
 */
private object MirrorSurfaceAlpha {
    private val transactionClass: Class<*>? =
        runCatching { Class.forName("android.view.SurfaceControl\$Transaction") }.getOrNull()
    private val surfaceControlClass: Class<*>? =
        runCatching { Class.forName("android.view.SurfaceControl") }.getOrNull()
    private val transactionCtor =
        transactionClass?.let {
            runCatching { it.getDeclaredConstructor().apply { isAccessible = true } }.getOrNull()
        }
    private val getSurfaceControlMethod =
        runCatching { OemReflection.findMethod(SurfaceView::class.java, "getSurfaceControl") }.getOrNull()
    private val setAlphaMethod =
        if (transactionClass != null && surfaceControlClass != null) {
            OemReflection.findMethod(
                transactionClass,
                "setAlpha",
                surfaceControlClass,
                Float::class.javaPrimitiveType ?: Float::class.java,
            )
        } else {
            null
        }
    private val applyMethod =
        transactionClass?.let { OemReflection.findMethod(it, "apply") }

    fun applyAll(views: List<SurfaceView>, alpha: Float) {
        if (views.isEmpty()) return
        val ctor = transactionCtor ?: return
        val setAlpha = setAlphaMethod ?: return
        val apply = applyMethod ?: return
        val getSurface = getSurfaceControlMethod ?: return
        runCatching {
            val tx = ctor.newInstance()
            val clamped = alpha.coerceIn(0f, 1f)
            var touched = false
            for (view in views) {
                val sc = runCatching { getSurface.invoke(view) }.getOrNull() ?: continue
                val ok = runCatching { setAlpha.invoke(tx, sc, clamped); true }.getOrDefault(false)
                if (ok) touched = true
            }
            if (touched) apply.invoke(tx)
        }
    }
}

/** 空态使用的系统风格「窗口」线性图标（圆角窗口轮廓 + 标题栏分隔线）。 */
private class WindowGlyphDrawable(private val glyphColor: Int) : Drawable() {
    private val paint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = glyphColor
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

    override fun draw(canvas: Canvas) {
        val b = bounds
        val w = b.width().toFloat()
        val h = b.height().toFloat()
        if (w <= 0f || h <= 0f) return
        val stroke = maxOf(1f, minOf(w, h) * 0.09f)
        paint.strokeWidth = stroke
        val left = b.left + w * 0.14f
        val right = b.right - w * 0.14f
        val top = b.top + h * 0.18f
        val bottom = b.bottom - h * 0.18f
        val radius = minOf(w, h) * 0.14f
        canvas.drawRoundRect(left, top, right, bottom, radius, radius, paint)
        val barY = top + (bottom - top) * 0.34f
        canvas.drawLine(left + stroke / 2f, barY, right - stroke / 2f, barY, paint)
    }

    override fun setAlpha(alpha: Int) {
        paint.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        paint.colorFilter = colorFilter
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
