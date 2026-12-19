package io.github.hoerire.free.platform.coloros

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Handler
import android.os.IBinder
import android.os.Parcel
import android.os.SystemClock
import android.util.Log
import android.view.View
import io.github.hoerire.free.config.KnownPackages
import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.gesture.CornerSide
import io.github.hoerire.free.logic.FreeformPanelBlock
import io.github.hoerire.free.logic.FreeformPanelGate
import io.github.hoerire.free.logic.MorePanelFallbackPolicy
import io.github.hoerire.free.window.AllAppsPanelGeometry
import io.github.hoerire.free.window.CornerRadialOverlayView
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import kotlin.math.roundToInt

/**
 * 让系统自己弹出原生「全部」面板。
 *
 * ColorOS 17.5.4 起侧边栏 UI 服务换成了 AIDL（`IUiProcessHandler`），Messenger 握手在
 * 那之后不再可靠；这条兜底直接绑 `EDGE_PANEL_UI_SERVICE`，按交易码让侧边栏弹出原生面板。
 * 它只能「弹出」，无法取得内容句柄；需要接管列表仍走 [ColorOsSidebarClient] 主通道。
 */
internal class NativeSidebarPanel(
    private val context: Context,
    private val handler: Handler,
    private val log: (Int, String, Throwable?) -> Unit,
) {
    private val connection =
        object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                val done = pending
                pending = null
                if (binder == null) {
                    handler.post { done?.invoke(false) }
                    return
                }
                val opened =
                    runCatching {
                        TRANSACT_CODES.forEach { code ->
                            val data = Parcel.obtain()
                            val reply = Parcel.obtain()
                            try {
                                data.writeInterfaceToken(DESCRIPTOR)
                                binder.transact(code, data, reply, 0)
                            } finally {
                                reply.recycle()
                                data.recycle()
                            }
                        }
                        true
                    }.onFailure { log(Log.WARN, "NATIVE_PANEL_TRANSACT_FAILED", it) }
                        .getOrDefault(false)
                handler.post { done?.invoke(opened) }
                runCatching { context.unbindService(this) }
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                pending?.let { val cb = it; pending = null; handler.post { cb(false) } }
            }
        }

    private var pending: ((Boolean) -> Unit)? = null

    /** 绑定并让系统弹面板；回调是否成功，超时按失败处理。 */
    fun open(onResult: (Boolean) -> Unit): Boolean {
        if (pending != null) {
            onResult(false)
            return false
        }
        pending = onResult
        val intent = Intent(ACTION).setPackage(SIDEBAR_PACKAGE)
        val bound =
            runCatching { context.bindService(intent, connection, Context.BIND_AUTO_CREATE) }
                .onFailure { log(Log.WARN, "NATIVE_PANEL_BIND_FAILED", it) }
                .getOrDefault(false)
        if (!bound) {
            pending = null
            onResult(false)
            return false
        }
        handler.postDelayed({
            pending?.let {
                val cb = it
                pending = null
                log(Log.WARN, "NATIVE_PANEL_TIMEOUT", null)
                runCatching { context.unbindService(connection) }
                cb(false)
            }
        }, TIMEOUT_MS)
        return true
    }

    private companion object {
        const val SIDEBAR_PACKAGE = KnownPackages.SIDEBAR
        const val ACTION = "oplus.intent.action.EDGE_PANEL_UI_SERVICE"
        const val DESCRIPTOR = "com.oplus.smartsidebar.aidl.IUiProcessHandler"
        val TRANSACT_CODES = intArrayOf(0x0c, 0x0b, 0x0d)
        const val TIMEOUT_MS = 1200L
    }
}

/**
 * 「更多」面板打开那一刻的前台应用包名。
 *
 * 侧边栏进程没有 GET_TASKS，查不到当前前台应用；由 system_server 在面板打开时
 * 判定一次并广播过来，面板点击时直接比对——点当前应用才改走「原地变小窗」。
 */
internal object PanelFocusState {
    @Volatile
    var focusedPackage: String? = null

    /**
     * 焦点任务所在用户。
     *
     * 分身与主应用共用包名，只比包名会把「点分身」当成「点当前应用」——
     * 「更多」面板因此会把主应用原地切成小窗，而不是打开分身。0 表示主用户。
     */
    @Volatile
    var focusedUserId: Int = 0

    fun update(packageName: String?, userId: Int = 0) {
        focusedPackage = packageName?.takeIf { it.isNotBlank() }
        focusedUserId = userId.coerceAtLeast(0)
    }
}

/**
 * 侧边栏「全部」面板尺寸的宿主资源解析与低版本回退（纯逻辑，可单测）。
 *
 * ColorOS 17 侧边栏同时提供 all_app_panel_height_small_portrait（578dp）等 5 个 dimen；
 * ColorOS 15（已核对 15.5.7 侧边栏 APK 的 resources.arsc 与 classes.dex 的
 * AllAppPanelView.initPanelSize）只有 all_app_panel_max_width / max_height /
 * margin_min / margin_max 四个，没有 height_small_portrait：15 在普通竖屏下用的是
 * min(max_height, 屏幕高度 * 0.6)，并相对屏幕垂直居中，而不是直接铺满 max_height。
 * 把 15 的竖屏高度简单等同于 max_height 会让独立窗口卡片比原厂内容高出一截，
 * 嵌套在里面的原厂全屏容器按自己的全屏坐标摆放内容后，就会出现顶部大片空白、
 * 底部列表被裁断。任何单个 dimen 缺失都不应让整个原生会话抛
 * SIDEBAR_RESOURCE_MISSING 而回退兜底面板：先读主资源，缺失时按版本特征回退，
 * 最后用按 density 换算的合理默认值。
 */
internal object ColorOsPanelDimensions {
    const val MAX_WIDTH = "all_app_panel_max_width"
    const val MAX_HEIGHT = "all_app_panel_max_height"
    const val PORTRAIT_HEIGHT = "all_app_panel_height_small_portrait"
    const val MARGIN_MIN = "all_app_panel_margin_min"
    const val MARGIN_MAX = "all_app_panel_margin_max"

    /**
     * ColorOS 15 AllAppPanelView 普通竖屏分支的固定系数：
     * panelHeight = min(all_app_panel_max_height, displayHeight * 0.6)，panelTop = (displayHeight - panelHeight) / 2。
     */
    const val LEGACY_PORTRAIT_HEIGHT_RATIO = 0.6f
    const val PORTRAIT_RATIO_FALLBACK = "PANEL_DIMEN_FALLBACK_" + PORTRAIT_HEIGHT + "_RATIO_60"

    private const val GAP_FALLBACK_ALIAS = "panel_gap_small_screen"
    private const val GAP_FALLBACK_SECONDARY = "panel_gap_horizontal"

    /** 每个逻辑尺寸的候选资源名（按优先级）。 */
    private val CANDIDATES: Map<String, List<String>> = linkedMapOf(
        MAX_WIDTH to listOf(MAX_WIDTH),
        MAX_HEIGHT to listOf(MAX_HEIGHT),
        PORTRAIT_HEIGHT to listOf(PORTRAIT_HEIGHT),
        MARGIN_MIN to listOf(MARGIN_MIN),
        MARGIN_MAX to listOf(MARGIN_MAX),
    )

    private const val DEFAULT_MAX_WIDTH_DP = 360
    private const val DEFAULT_MAX_HEIGHT_DP = 640
    private const val DEFAULT_PORTRAIT_HEIGHT_DP = 578
    private const val DEFAULT_MIN_MARGIN_DP = 16
    private const val DEFAULT_MAX_MARGIN_DP = 40
    private const val DEFAULT_GAP_DP = 12

    /** 主资源缺失时的默认尺寸（dp，对齐 ColorOS 17 参考值）。 */
    private val DEFAULTS_DP: Map<String, Int> = mapOf(
        MAX_WIDTH to DEFAULT_MAX_WIDTH_DP,
        MAX_HEIGHT to DEFAULT_MAX_HEIGHT_DP,
        PORTRAIT_HEIGHT to DEFAULT_PORTRAIT_HEIGHT_DP,
        MARGIN_MIN to DEFAULT_MIN_MARGIN_DP,
        MARGIN_MAX to DEFAULT_MAX_MARGIN_DP,
    )

    data class Resolution(
        val maxWidth: Int,
        val maxHeight: Int,
        val portraitHeight: Int,
        val minMargin: Int,
        val maxMargin: Int,
        /** 每个发生回退的尺寸对应一条可写入日志的诊断码；正常读到宿主值时不产生。 */
        val fallbacks: List<String>,
        /**
         * 宿主没有提供 small_portrait dimen（ColorOS 15）时非空：
         * 竖屏高度按屏幕高度 * 该系数 计算，并以 maxHeight 封顶；ColorOS 17 为 null，直接用 portraitHeight。
         */
        val portraitHeightRatio: Float? = null,
    ) {
        fun toGeometry(gap: Int): AllAppsPanelGeometry.Dimensions =
            AllAppsPanelGeometry.Dimensions(
                maxWidth,
                maxHeight,
                portraitHeight,
                minMargin,
                maxMargin,
                gap,
                portraitHeightRatio,
            )
    }

    data class GapResolution(val pixels: Int, val fallback: String?)

    /**
     * @param readPixels 按资源名读取宿主 dimen 像素值；找不到或不可用时返回 null。
     * @param density 宿主 displayMetrics.density，仅用于最终默认值换算。
     */
    fun resolve(readPixels: (String) -> Int?, density: Float): Resolution {
        val scale = usableDensity(density)
        val values = LinkedHashMap<String, Int>()
        val hostRead = HashSet<String>()
        val fallbacks = ArrayList<String>()
        var portraitRatio: Float? = null
        for ((logical, candidates) in CANDIDATES) {
            val primary = candidates.first()
            var foundName: String? = null
            var foundPx: Int? = null
            for (candidate in candidates) {
                val px = readPixels(candidate)
                if (px != null && px > 0) {
                    foundName = candidate
                    foundPx = px
                    break
                }
            }
            val px = foundPx
            if (px != null) {
                values[logical] = px
                hostRead.add(logical)
                if (foundName != primary) {
                    fallbacks.add("PANEL_DIMEN_FALLBACK_" + logical + "_ALIAS_" + foundName + "_" + px)
                }
            } else if (logical == PORTRAIT_HEIGHT && MAX_HEIGHT in hostRead) {
                // ColorOS 15 资源集：没有 small_portrait，但宿主提供了 max_height。
                // 竖屏高度不是 max_height，而是 min(max_height, 屏幕高度 * 0.6)。
                values[logical] = values.getValue(MAX_HEIGHT)
                portraitRatio = LEGACY_PORTRAIT_HEIGHT_RATIO
                fallbacks.add(PORTRAIT_RATIO_FALLBACK)
            } else {
                val fallbackPx = (DEFAULTS_DP.getValue(logical) * scale).roundToInt().coerceAtLeast(1)
                values[logical] = fallbackPx
                fallbacks.add("PANEL_DIMEN_FALLBACK_" + logical + "_DEFAULT_" + fallbackPx)
            }
        }
        return Resolution(
            maxWidth = values.getValue(MAX_WIDTH),
            maxHeight = values.getValue(MAX_HEIGHT),
            portraitHeight = values.getValue(PORTRAIT_HEIGHT),
            minMargin = values.getValue(MARGIN_MIN),
            maxMargin = values.getValue(MARGIN_MAX),
            fallbacks = fallbacks,
            portraitHeightRatio = portraitRatio,
        )
    }

    /**
     * 面板间距仍优先使用宿主 getPanelGap() 的返回值；只有方法调用失败（传入 null/负值）时，
     * 才依次读宿主 panel_gap_* 资源，最后落到 12dp 默认值。
     */
    fun resolveGap(hostPixels: Int?, readPixels: (String) -> Int?, density: Float): GapResolution {
        if (hostPixels != null && hostPixels >= 0) return GapResolution(hostPixels, null)
        for (name in listOf(GAP_FALLBACK_ALIAS, GAP_FALLBACK_SECONDARY)) {
            val px = readPixels(name)
            if (px != null && px > 0) {
                return GapResolution(px, "PANEL_DIMEN_FALLBACK_panel_gap_ALIAS_" + name + "_" + px)
            }
        }
        val fallbackPx = (DEFAULT_GAP_DP * usableDensity(density)).roundToInt().coerceAtLeast(1)
        return GapResolution(fallbackPx, "PANEL_DIMEN_FALLBACK_panel_gap_DEFAULT_" + fallbackPx)
    }

    private fun usableDensity(density: Float): Float =
        if (density.isFinite() && density > 0f) density else 1f
}

/**
 * 侧边栏模糊：执行 VisualTarget 解析出的平台模糊调用描述。
 *
 * 反射进来的方法只在 attach/update/close 三个动作里用，静态桥与实例方法的调用差异
 * 完全由 [ColorOsSidebarVisualTarget.Blur.Attach] 描述；这里不写死厂商签名或类名，
 * 缺特性时整条链路自然降级为「没有模糊」。
 */
internal class ColorOsSidebarBlur(
    target: ColorOsSidebarVisualTarget.Blur?,
) {
    private val backend: Backend? = target?.let { blur ->
        PlatformBackend(
            manager = blur.attach.method.declaringClass.getDeclaredConstructor().apply { isAccessible = true }
                .newInstance(),
            attach = blur.attach,
            update = blur.update,
            release = blur.close,
        )
    }

    val available: Boolean
        get() = backend != null

    fun attach(view: View): Session? = backend?.attach(view)

    fun close() {
        backend?.release()
    }

    internal interface Session {
        fun update(alpha: Float)

        fun close()
    }

    private interface Backend {
        fun attach(view: View): Session?

        fun release() = Unit
    }

    /** ColorOS 17：一个管理器实例对应一次挂载。 */
    private class PlatformBackend(
        private val manager: Any,
        private val attach: ColorOsSidebarVisualTarget.Blur.Attach,
        private val update: Method,
        private val release: Method,
    ) : Backend {
        private var attached = false

        override fun attach(view: View): Session? {
            attached = true
            val arguments =
                attach.arguments.map { argument ->
                    when (argument) {
                        ColorOsSidebarVisualTarget.Blur.Argument.Manager -> manager
                        ColorOsSidebarVisualTarget.Blur.Argument.View -> view
                        is ColorOsSidebarVisualTarget.Blur.Argument.Constant -> argument.value
                    }
                }.toTypedArray()
            val success = attach.method.call(if (attach.static) null else manager, *arguments) == true
            if (!success) {
                releaseImpl()
                return null
            }
            return object : Session {
                override fun update(alpha: Float) {
                    update.call(manager, alpha)
                }

                override fun close() = releaseImpl()
            }
        }

        override fun release() = releaseImpl()

        private fun releaseImpl() {
            if (!attached) return
            attached = false
            release.call(manager)
        }
    }
}

private fun Method.call(receiver: Any?, vararg arguments: Any?): Any? =
    try {
        invoke(receiver, *arguments)
    } catch (caught: InvocationTargetException) {
        throw caught.targetException
    }

/**
 * 「更多」面板：打开前的门禁、原生面板与内建面板的回退，以及面板所需的最近任务同步。
 *
 * 面板窗口属于宿主的独立窗口，本类只负责让出屏幕（摘掉触摸层、背景透明）与收回背景层；
 * 门禁的判定在 logic/FreeformWindowRules.kt，这里只读取状态并执行。
 *
 * @param endMenuGesture 面板接管屏幕时结束当前的菜单手势。
 * @param currentSettings 协调器的设置快照；每次读取都取最新值。
 */
internal class ColorOsFreeformMorePanel(
    private val context: Context,
    private val handler: Handler,
    private val logger: (priority: Int, code: String, throwable: Throwable?) -> Unit,
    private val debug: (String) -> Unit,
    private val sidebar: ColorOsSidebarClient,
    private val appCatalog: ColorOsAppCatalog,
    private val taskReader: ColorOsFreeformTaskReader,
    private val gate: ColorOsFreeformEnvironmentGate,
    private val overlayHost: ColorOsFreeformOverlayHost,
    private val overlayWindow: ColorOsFreeformOverlayWindow,
    private val touchRegion: ColorOsFreeformTouchRegion,
    private val currentSettings: () -> ModuleSettingsSnapshot,
    private val endMenuGesture: () -> Unit,
) {
    /** 设置快照与协调器共用：每次读取都取最新值。 */
    private val lastSettings: ModuleSettingsSnapshot get() = currentSettings()

    /** 当前菜单浮层或面板背景层；窗口归 [ColorOsFreeformOverlayHost]，这里只读。 */
    private val overlay: CornerRadialOverlayView? get() = overlayHost.overlay

    /** 「更多」面板最近任务重排的节流时间戳。 */
    private var lastRecentsCheckAt = 0L

    /** 主通道失败后的短冷却：避免连续触发时在原生面板与内建自绘面板之间来回切换。 */
    private val morePanelFallback = MorePanelFallbackPolicy()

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

    /**
     * 把「面板打开这一刻的前台应用」广播给侧边栏进程。
     *
     * 侧边栏进程没有 GET_TASKS，自己查不到当前前台是谁；面板点击时用它判断
     * 「点的是不是当前应用」，是就改成原地变小窗。
     */
    internal fun announcePanelFocus() {
        val focused =
            runCatching {
                val tasks = taskReader.tasksOfFocusedDisplay()
                tasks?.firstOrNull { taskReader.isTaskFocused(it) && taskReader.isTaskVisible(it) }
            }.getOrNull()
        val packageName = focused?.let { taskReader.packageOfTask(it) }
        // 分身与主应用包名相同：把用户一起报过去，面板才分得清点的是哪一个。
        val userId = focused?.let { taskReader.userIdOf(it) } ?: 0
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

    internal fun openMorePanelRequested() {
        debug("SYSTEM_MORE_PANEL_REQUESTED")
        debug("SYSTEM_MORE_PANEL_DATASOURCE_" + lastSettings.panelDataSource.name)
        announcePanelFocus()
        // 「更多」面板按最新的最近任务重排（菜单本身不使用最近任务）。
        refreshPanelRecents()
        if (!gate.isGestureEnvironmentAllowed()) {
            overlayHost.removeOverlay()
            return
        }
        val view = overlay ?: return
        endMenuGesture()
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
                        overlay === view && lastSettings.enabled && gate.isGestureEnvironmentAllowed()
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
                                gate.isGestureEnvironmentAllowed() &&
                                context.getSystemService(android.os.UserManager::class.java)?.isUserForeground == true
                        }
                        if (canFallBack) {
                            view.visibility = android.view.View.VISIBLE
                            showBuiltInMorePanel(view)
                        } else if (result != ColorOsSidebarClient.Outcome.Shown) {
                            overlayHost.removeOverlay()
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
                onClosed = { if (overlay === view) overlayHost.removeOverlay() },
            )
    }

    private fun showBuiltInMorePanel(view: CornerRadialOverlayView) {
        val params = overlayWindow.createPanelParams(overlayHost.overlayWindowType)
        touchRegion.detach()
        // 面板模式不参与模糊渐变：先停掉，再把当前参数换成面板那一份。
        overlayHost.stopBlur()
        try {
            overlayHost.useWindowParams(view, params)
            view.showBuiltInMorePanel()
            view.requestFocus()
            debug("SYSTEM_BUILTIN_PANEL_SHOWN_f" + params.flags)
        } catch (caught: RuntimeException) {
            logger(Log.WARN, "SYSTEM_OVERLAY_FOCUS_FAILED", caught)
            overlayHost.removeOverlay()
        }
    }

    /**
     * 面板打开期间让出屏幕。
     *
     * 「更多」面板是系统的独立窗口，模块这层必须彻底退到它后面：
     * - 主窗口在面板模式下不画遮罩（见 CornerRadialOverlayState 的 backdropOnlyState），
     *   否则会把面板整体压暗；
     * - 摘掉 [CornerTouchRegionView]：它覆盖屏幕下半部分且可触摸，保留会丢弃
     *   面板与工具的点击（现象：面板无法点击）。
     */
    private fun applyBackdropPassThrough(view: CornerRadialOverlayView) {
        // 面板接管背景：停掉模糊渐变，参数整体换成不带模糊的那一份。
        overlayHost.stopBlur()
        try {
            // 不带模糊重建参数：「更多」面板自己负责背景，这一层退成完全透明。
            val params = overlayWindow.createOverlayParams(overlayHost.overlayWindowType)
            overlayHost.useWindowParams(view, params)
            touchRegion.detach()
            debug("SYSTEM_BACKDROP_PASS_THROUGH_OK")
        } catch (caught: RuntimeException) {
            logger(Log.WARN, "SYSTEM_BACKDROP_PASS_THROUGH_FAILED", caught)
        }
    }

    /**
     * 「更多」面板动作能否执行的原因；返回 null 表示前置条件全部满足。
     *
     * [requireNoOverlay] 供桌面返回手势与桌面手势使用：桌面路径命中当帧先确认屏幕上没有
     * 菜单/背景层，避免执行到真正开面板时才发现被拦下（桌面手势被拦下时不抢流）。
     */
    internal fun morePanelBlockReason(requireNoOverlay: Boolean): String? =
        FreeformPanelGate.triggerBlock(
            moduleEnabled = lastSettings.enabled,
            requireNoOverlay = requireNoOverlay,
            overlayPresent = overlay != null,
            panelBusy = sidebar.isPending || sidebar.isPanelActive(),
            environmentBlock = {
                gate.gestureEnvironmentBlockReason()?.let { FreeformPanelBlock.Environment(it) }
            },
        )?.reasonCode

    /**
     * 返回手势下拉（应用内与桌面）打开「更多」面板。
     *
     * 与菜单上的「更多」走同一条宿主链路（原生面板、模块背景层、内建面板兜底），
     * 但不要求底角手势的菜单先存在：屏幕上没有背景层时，由
     * [ColorOsFreeformOverlayHost.ensurePanelBackdrop] 建一个只负责背景与让位的空窗口。
     * 不借用 [ColorOsFreeformOverlayHost.showOverlay]：它面向菜单呼出，会带出目录、
     * 入场动画与菜单超时。
     */
    internal fun openMorePanelFromGesture(
        sideLeft: Boolean,
        x: Float,
        y: Float,
        requireNoOverlay: Boolean = false,
    ) {
        val block =
            FreeformPanelGate.openBlock(
                moduleEnabled = lastSettings.enabled,
                requireNoOverlay = requireNoOverlay,
                overlayPresent = overlay != null,
                panelBusy = sidebar.isPending || sidebar.isPanelActive(),
                environmentBlock = {
                    gate.gestureEnvironmentBlockReason()?.let { FreeformPanelBlock.Environment(it) }
                },
            )
        when (block) {
            FreeformPanelBlock.ModuleOff -> debug("SYSTEM_PREDICTIVE_BACK_PANEL_BLOCKED_MODULE_OFF")
            FreeformPanelBlock.OverlayPresent ->
                debug("SYSTEM_PREDICTIVE_BACK_PANEL_BLOCKED_OVERLAY_PRESENT")
            FreeformPanelBlock.PanelBusy -> debug("SYSTEM_MORE_PANEL_BUSY")
            is FreeformPanelBlock.Environment ->
                debug("SYSTEM_PREDICTIVE_BACK_PANEL_ENV_BLOCKED_" + block.reason)
            null -> Unit
        }
        if (block != null) return
        debug("SYSTEM_PREDICTIVE_BACK_PANEL_OPEN_L" + sideLeft)
        if (overlay == null) {
            overlayHost.ensurePanelBackdrop(if (sideLeft) CornerSide.Left else CornerSide.Right, x, y)
        }
        val view = overlay ?: return
        view.retainBackdropForPanel()
        openMorePanelRequested()
    }

    /** 设置变更时清掉回退冷却：切到系统原生后应立刻按新来源尝试，不残留旧回退。 */
    internal fun resetFallback() {
        morePanelFallback.reset()
    }

    private companion object {
        /** 最近任务校验的最小间隔。 */
        const val RECENTS_CHECK_INTERVAL_MS = 2_000L
        /** 推给侧边栏的最近任务条数。 */
        const val RECENT_TASKS_LIMIT = 16
    }
}

/**
 * SystemUI 的 Application 类定位。
 *
 * 不同系统版本用的实现类不同，这里按代际顺序逐个试，命中第一个可用的即返回。
 * 类加载器由调用方从目标进程取：候选类不存在只说明这一代没有，其余链接错误照旧抛出去，
 * 免得把真正的注入问题伪装成「没找到」。
 */
internal object ColorOsSystemUiApplicationTarget {
    internal data class Resolved(
        val className: String,
        val onCreate: Method,
    )

    /** 顺序即优先级：新框架在前，旧框架兜底。 */
    private val generations =
        arrayOf(
            "com.android.systemui.application.impl.SystemUIApplicationImpl",
            "com.android.systemui.SystemUIApplication",
        )

    fun resolve(loadClass: (String) -> Class<*>): Resolved? {
        for (name in generations) {
            probe(loadClass, name)?.let { return it }
        }
        return null
    }

    /** 单个候选：类或 onCreate 任一缺失都算这一代不可用，交给下一个候选。 */
    private fun probe(loadClass: (String) -> Class<*>, name: String): Resolved? {
        val type = loadClassOrNull(loadClass, name) ?: return null
        val onCreate = onCreateOrNull(type) ?: return null
        onCreate.apply { isAccessible = true }
        return Resolved(name, onCreate)
    }

    private fun loadClassOrNull(loadClass: (String) -> Class<*>, name: String): Class<*>? =
        try { loadClass(name) } catch (_: ClassNotFoundException) { null }

    private fun onCreateOrNull(type: Class<*>): Method? =
        try { type.getDeclaredMethod("onCreate") } catch (_: NoSuchMethodException) { null }
}
