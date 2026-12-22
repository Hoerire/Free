package io.github.hoerire.free.platform.coloros.sidebar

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
import io.github.hoerire.free.logic.radial.FreeformPanelBlock
import io.github.hoerire.free.logic.radial.FreeformPanelGate
import io.github.hoerire.free.logic.sidebar.MorePanelFallbackPolicy
import io.github.hoerire.free.window.radial.AllAppsPanelGeometry
import io.github.hoerire.free.window.radial.CornerRadialOverlayView
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import kotlin.math.roundToInt
import io.github.hoerire.free.platform.coloros.freeform.ColorOsFreeformEnvironmentGate
import io.github.hoerire.free.platform.coloros.freeform.ColorOsFreeformOverlayHost
import io.github.hoerire.free.platform.coloros.freeform.ColorOsFreeformOverlayWindow
import io.github.hoerire.free.platform.coloros.freeform.ColorOsFreeformTaskReader
import io.github.hoerire.free.platform.coloros.freeform.ColorOsFreeformTouchRegion
import android.content.BroadcastReceiver
import android.content.ComponentCallbacks
import android.content.IntentFilter
import android.content.res.Configuration
import android.hardware.display.DisplayManager
import android.os.Message
import android.os.Messenger
import android.view.Display
import io.github.hoerire.free.logic.sidebar.MorePanelRetryPolicy
import io.github.hoerire.free.logic.sidebar.SidebarClientReplyRules
import io.github.hoerire.free.logic.sidebar.SidebarClientRetryRules
import io.github.hoerire.free.window.radial.MorePanelSession
import java.util.UUID
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import android.annotation.SuppressLint
import android.app.ActivityManager
import android.os.Build
import android.os.RemoteException
import android.os.UserHandle
import android.os.UserManager
import android.provider.Settings
import io.github.hoerire.free.config.ColorOsSystemSettings
import io.github.hoerire.free.logic.sidebar.MorePanelNativeAvailability
import io.github.hoerire.free.logic.sidebar.SidebarClientBindGate
import io.github.hoerire.free.logic.sidebar.SidebarClientNativeStamp
import java.util.concurrent.RejectedExecutionException
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import io.github.hoerire.free.log.ModuleLog
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.lang.reflect.Field
import java.lang.reflect.Modifier
import java.util.Properties
import org.luckypray.dexkit.DexKitBridge
import org.luckypray.dexkit.result.FieldUsingType
import org.luckypray.dexkit.result.MethodData
import org.luckypray.dexkit.wrap.DexField
import org.luckypray.dexkit.wrap.DexMethod
import io.github.hoerire.free.platform.coloros.launcher.DexApkIdentity
import io.github.hoerire.free.platform.coloros.launcher.DexKitNative
import android.app.ActivityOptions
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.os.Process
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.toBitmap
import androidx.core.graphics.drawable.toDrawable
import io.github.hoerire.free.apps.repository.AppSelectionPolicy
import io.github.hoerire.free.apps.repository.SelectableEntry
import io.github.hoerire.free.apps.sidebar.SidebarLocalTools
import io.github.hoerire.free.bubble.clone.CloneCatalogScanner
import io.github.hoerire.free.config.PinnedTarget
import io.github.hoerire.free.config.RadialGroup
import io.github.hoerire.free.logic.sidebar.PanelListPolicy
import io.github.hoerire.free.window.radial.IconContentMetrics
import java.text.Collator
import java.util.Locale
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicLong
import io.github.hoerire.free.platform.coloros.launcher.ColorOsRadialIconRenderer
import io.github.hoerire.free.platform.coloros.core.OplusZoomWindow
import android.app.BroadcastOptions
import android.os.Looper
import io.github.hoerire.free.bubble.suggestion.TranslationRelay
import io.github.hoerire.free.platform.coloros.core.ScreenIdentifyAppOps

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
 * 门禁的判定在 logic/radial/RadialRules.kt，这里只读取状态并执行。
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
        // 上一个「更多」会话还在进行（未完成或尚未关闭）时不能再开会话：
        // 不处理会让菜单停在没有超时的交接态，直接收掉菜单并留下阻塞原因。
        if (sidebar.isPending || sidebar.isPanelActive()) {
            debug("SYSTEM_MORE_PANEL_BUSY")
            endMenuGesture()
            if (overlay?.isPanelHost() != true) overlayHost.removeOverlay()
            return
        }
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
        val started =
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
        if (!started) {
            debug("SYSTEM_MORE_PANEL_BUSY")
            endMenuGesture()
            if (overlay?.isPanelHost() != true) overlayHost.removeOverlay()
        }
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

/**
 * system_server 侧的侧边栏客户端：模块与侧边栏应用之间的跨进程通道入口。
 *
 * 本类只保留入口与编排，同一时刻只允许一个进行中的更多面板会话。各部分由协作类承担：
 * - [ColorOsSidebarClientSessions]：会话状态机（回复处理、超时、重试与收尾）；
 * - [ColorOsSidebarClientAttempt]：一次尝试的会话内状态；
 * - [ColorOsSidebarClientHandshake]：会话的服务连接与握手；
 * - [ColorOsSidebarClientTransport]：会话消息的收发；
 * - [ColorOsSidebarClientObservers]：会话期间的环境监听；
 * - [ColorOsSidebarClientKeepAlive]：侧边栏 UI 服务的常驻绑定；
 * - [ColorOsSidebarClientWorker]：绑定、包查询和 Binder 发送共用的有界工作队列，
 *   system_server 主线程不执行远端调用。
 *
 * 原生侧确认失败时稳定退回模块内建自绘面板，不发送系统侧边栏的功能视图事务，避免两套面板交替显示。
 */
internal class ColorOsSidebarClient(
    private val context: Context,
    private val handler: Handler,
    private val log: (Int, String, Throwable?) -> Unit,
) {
    private val nativePanel = NativeSidebarPanel(context, handler, log)
    private val worker = ColorOsSidebarClientWorker()
    private val sessions = ColorOsSidebarClientSessions(context, handler, log, worker)
    private val keepAlive = ColorOsSidebarClientKeepAlive(context, handler, log, worker)

    enum class Outcome { Shown, Fallback, Abandoned }

    /** 还在准备/握手阶段、尚未交给系统窗口的会话。 */
    val isPending: Boolean get() = sessions.isPending

    /**
     * 让系统弹出原生侧边栏主面板（「最近文件/文件袋」位于其中）。
     *
     * 由 [NativeSidebarPanel] 绑定 `EDGE_PANEL_UI_SERVICE` 后按交易码弹出。侧边栏进程自己绑定同一个服务
     * 做同样的操作会失败（日志显示 transact 抛异常），因此这条路径只能从 system_server 发起。
     */
    fun openNativePanel(): Boolean =
        nativePanel.open { opened ->
            log(Log.INFO, "PANEL_NATIVE_SIDEBAR_OPEN_$opened", null)
        }

    fun open(
        onClosed: () -> Unit,
        beforeOpen: () -> Boolean,
        onResult: (Outcome) -> Unit,
        onExitStarted: () -> Unit,
        onHideBackdrop: (() -> Unit) -> Unit,
    ): Boolean =
        sessions.open(
            onClosed = onClosed,
            beforeOpen = beforeOpen,
            onResult = onResult,
            onExitStarted = onExitStarted,
            onHideBackdrop = onHideBackdrop,
        )

    /** 面板会话是否还活着（已提交且未结束）。 */
    fun isPanelActive(): Boolean = sessions.isPanelActive()

    /**
     * 当前指纹下，原生更多面板是否成功显示过。
     *
     * 为 true 时后续触发不回退内建自绘面板；侧边栏应用更新或系统 OTA 改变指纹后，
     * 旧确认自动作废，重新进入探测阶段。
     */
    fun isNativeConfirmed(): Boolean = sessions.isNativeConfirmed()

    /** 按模块开关同步侧边栏 UI 服务的常驻绑定；规则见 [ColorOsSidebarClientKeepAlive]。 */
    fun syncKeepAlive(enabled: Boolean) {
        keepAlive.syncKeepAlive(enabled)
    }

    fun cancel() {
        sessions.cancel()
    }
}

private typealias OpenGate = () -> Boolean
private typealias ResultSink = (ColorOsSidebarClient.Outcome) -> Unit
private typealias ExitEvent = () -> Unit
private typealias BackdropSink = (() -> Unit) -> Unit
private typealias CloseEvent = () -> Unit

/**
 * 更多面板的一次尝试：从握手到收尾期间的会话内状态。
 *
 * 一次触发在主通道瞬时失败时会重试，每次尝试各有一个请求 id、一条服务连接和一组环境监听；
 * 用户回调在尝试之间转交。本类只保存状态并上报事件，
 * 会话的推进与收尾由 [ColorOsSidebarClientSessions] 执行。
 */
internal class ColorOsSidebarClientAttempt(
    private val sessions: ColorOsSidebarClientSessions,
    val handshake: MorePanelSession,
    var beforeOpen: OpenGate?,
    var result: ResultSink?,
    var exitStarted: ExitEvent?,
    var hideBackdrop: BackdropSink?,
    var closed: CloseEvent?,
    val retries: Int = 0,
    val overallDeadline: Long = handshake.deadline,
) {
    val alive = AtomicBoolean(true)
    val serviceBound = AtomicBoolean(false)
    @Volatile
    var userScopedContext: Context? = null
    @Volatile
    var targetUid = -1
    var endpoint: Messenger? = null
    var committed = false
    var finishing = false

    /** 本次尝试期间的环境监听；息屏、切换用户、配置变化或默认显示屏被移除、旋转都会使本次尝试失效。 */
    val observers =
        ColorOsSidebarClientObservers(
            context = sessions.context,
            displayManager = sessions.displayManager,
            handler = sessions.handler,
            failures = sessions.failures,
            onInvalidate = { invalidate() },
        )

    val deadlineTask = Runnable { onDeadline() }
    val binderDeath = IBinder.DeathRecipient { onBinderDeath() }

    val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            sessions.handshake.onServiceConnected(this@ColorOsSidebarClientAttempt, name, service)
        }

        override fun onServiceDisconnected(name: ComponentName) = serviceLost()

        override fun onBindingDied(name: ComponentName) = serviceLost()

        override fun onNullBinding(name: ComponentName) {
            if (sessions.isLive(this@ColorOsSidebarClientAttempt)) {
                sessions.advance(this@ColorOsSidebarClientAttempt, handshake.cleaned(handshake.id))
            }
        }
    }

    /** 服务连接断开：已提交的面板无法继续显示，按放弃收尾；未提交时取消并允许回退。 */
    private fun serviceLost() {
        if (!sessions.isLive(this)) return
        if (committed) {
            sessions.closeAttempt(this, ColorOsSidebarClient.Outcome.Abandoned)
        } else {
            sessions.advance(this, handshake.cancel(allowFallback = true))
        }
    }

    private fun onDeadline() {
        if (!sessions.isLive(this)) return
        if (committed) {
            sessions.failures.warnThrottled("SIDEBAR_CLEANUP_TIMEOUT")
            sessions.closeAttempt(this, ColorOsSidebarClient.Outcome.Abandoned)
            return
        }
        sessions.failures.warnThrottled(deadlineCode())
        sessions.advance(this, handshake.timeout())
    }

    /** 截止时刻到达时的日志码，按会话所在阶段区分准备、清理与打开超时。 */
    private fun deadlineCode(): String = when (handshake.phase) {
        MorePanelSession.Phase.Preparing -> "SIDEBAR_PREPARE_TIMEOUT"
        MorePanelSession.Phase.Cancelling -> "SIDEBAR_CLEANUP_TIMEOUT"
        else -> "SIDEBAR_OPEN_TIMEOUT"
    }

    private fun onBinderDeath() {
        sessions.handler.post {
            // 侧边栏进程一结束，Messenger 的 Binder 就断开；窗口由系统负责回收。
            if (!sessions.isLive(this)) return@post
            if (committed) sessions.closeAttempt(this, ColorOsSidebarClient.Outcome.Abandoned)
            else sessions.advance(this, handshake.cleaned(handshake.id))
        }
    }

    /** 本次尝试是否已经结束或超过准备截止时刻。 */
    fun expired(): Boolean = !alive.get() || SystemClock.uptimeMillis() >= handshake.deadline

    fun clearCallbacks() {
        beforeOpen = null
        result = null
        exitStarted = null
        hideBackdrop = null
        closed = null
    }

    /** 环境变化：本次尝试仍在进行中时取消会话。 */
    private fun invalidate() {
        if (sessions.isLive(this)) sessions.cancel()
    }
}

/**
 * 侧边栏客户端的失败日志出口。
 *
 * 同一次故障会在握手、传输、解绑等多处各产生一条失败日志，高频触发时会淹没其它日志码，
 * 因此告警在 [FAILURE_LOG_INTERVAL_MS] 内只保留第一条。
 * 告警与收尾动作都在会话的 Handler 线程上执行，节流时刻不加同步。
 */
internal class ColorOsSidebarClientFailureLog(
    private val log: (Int, String, Throwable?) -> Unit,
) {
    private var lastLoggedFailureAt = -FAILURE_LOG_INTERVAL_MS

    /** 输出一条告警；与上一条告警的间隔不足 [FAILURE_LOG_INTERVAL_MS] 时丢弃。 */
    fun warnThrottled(code: String, exception: Exception? = null) {
        val timestamp = SystemClock.uptimeMillis()
        if (timestamp - lastLoggedFailureAt < FAILURE_LOG_INTERVAL_MS) return
        lastLoggedFailureAt = timestamp
        log(Log.WARN, code, exception)
    }

    /** 执行收尾动作；动作抛出 RuntimeException 时只记录日志码，收尾流程不中断。 */
    fun quietly(code: String, action: () -> Unit) {
        try {
            action()
        } catch (caught: RuntimeException) {
            warnThrottled(code, caught)
        }
    }

    private companion object {
        /** 两条失败告警之间的最小间隔。 */
        const val FAILURE_LOG_INTERVAL_MS = 5_000L
    }
}

/**
 * 更多面板会话期间的环境监听及其注销。
 *
 * 会话从准备到面板关闭期间，息屏、切换用户、配置变化、默认显示屏被移除或旋转都会让面板
 * 落在不再适用的显示环境里，因此这些事件一律使当前尝试失效（由调用方取消会话）。
 * 三项监听按广播、组件回调、显示监听的顺序注册，并逐项记录注册结果：
 * 注册中途抛出异常时，收尾只注销已经注册成功的项。
 */
internal class ColorOsSidebarClientObservers(
    private val context: Context,
    private val displayManager: DisplayManager,
    private val handler: Handler,
    private val failures: ColorOsSidebarClientFailureLog,
    private val onInvalidate: () -> Unit,
) : ComponentCallbacks, DisplayManager.DisplayListener {
    private var watchingBroadcasts = false
    private var watchingComponents = false
    private var watchingDisplay = false

    /** 开始监听时默认显示屏的旋转方向；之后的方向与之不同即视为环境变化。 */
    private val rotationAtWatch = displayManager.getDisplay(Display.DEFAULT_DISPLAY)?.rotation

    private val broadcastReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) = invalidate()
    }

    /** 注册广播（息屏、切换用户）、组件回调与显示监听；显示监听的回调经 Handler 执行。 */
    fun start() {
        context.registerReceiver(
            broadcastReceiver,
            IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(SidebarProtocol.ACTION_USER_SWITCHED)
            },
            Context.RECEIVER_NOT_EXPORTED,
        )
        watchingBroadcasts = true
        context.registerComponentCallbacks(this)
        watchingComponents = true
        displayManager.registerDisplayListener(this, handler)
        watchingDisplay = true
    }

    /** 注销已注册成功的监听；注销失败只记日志，不中断收尾。 */
    fun stop() {
        if (watchingBroadcasts) {
            watchingBroadcasts = false
            failures.quietly("SIDEBAR_RECEIVER_REMOVE_FAILED") { context.unregisterReceiver(broadcastReceiver) }
        }
        if (watchingComponents) {
            watchingComponents = false
            failures.quietly("SIDEBAR_CONFIGURATION_LISTENER_REMOVE_FAILED") { context.unregisterComponentCallbacks(this) }
        }
        if (watchingDisplay) {
            watchingDisplay = false
            failures.quietly("SIDEBAR_DISPLAY_LISTENER_REMOVE_FAILED") { displayManager.unregisterDisplayListener(this) }
        }
    }

    private fun invalidate() {
        onInvalidate()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        invalidate()
    }

    @Suppress("OVERRIDE_DEPRECATION")
    override fun onLowMemory() {
        Unit
    }

    override fun onDisplayAdded(displayId: Int) {
        // 新增显示不影响本次会话。
    }

    override fun onDisplayRemoved(displayId: Int) {
        if (displayId == Display.DEFAULT_DISPLAY) invalidate()
    }

    override fun onDisplayChanged(displayId: Int) {
        if (displayId != Display.DEFAULT_DISPLAY) return
        val currentRotation = displayManager.getDisplay(displayId)?.rotation
        if (currentRotation != rotationAtWatch) invalidate()
    }
}

/**
 * 更多面板会话的状态机：同一时刻只保留一个进行中的会话。
 *
 * 会话只经 [advance] 推进：回复、超时、传输故障和环境变化先折算成 Effect，再由这里分流到发送、
 * 重试、交接或收尾。主通道失败时先在同一次触发内重试瞬时失败，重试耗尽后才按
 * 「原生更多面板是否成功显示过」决定回退内建自绘面板还是放弃本次显示。
 */
internal class ColorOsSidebarClientSessions(
    val context: Context,
    val handler: Handler,
    private val log: (Int, String, Throwable?) -> Unit,
    worker: ColorOsSidebarClientWorker,
) {
    val displayManager = context.getSystemService(DisplayManager::class.java)
    private val retryPolicy = MorePanelRetryPolicy()
    // 已经成功显示过原生更多面板后放宽重试次数与退避，吸收 :ui 进程重建期间的瞬时失败。
    private val confirmedRetryPolicy = MorePanelRetryPolicy(maxAttempts = CONFIRMED_MAX_ATTEMPTS)
    private val nativeConfirmation = ColorOsSidebarClientNativeConfirmation(context)
    val failures = ColorOsSidebarClientFailureLog(log)

    /** 进行中的尝试；同一时刻最多一个。 */
    private var live: ColorOsSidebarClientAttempt? = null
    private val transport =
        ColorOsSidebarClientTransport(handler, worker, failures, ::onReply, ::onTransportFault)
    val handshake =
        ColorOsSidebarClientHandshake(context, handler, log, worker, failures, transport, this)

    /** 还在准备/握手阶段、尚未交给系统窗口的会话是否存在。 */
    val isPending: Boolean get() = live?.committed == false

    fun open(
        onClosed: () -> Unit,
        beforeOpen: () -> Boolean,
        onResult: (ColorOsSidebarClient.Outcome) -> Unit,
        onExitStarted: () -> Unit,
        onHideBackdrop: (() -> Unit) -> Unit,
    ): Boolean {
        if (live != null) return false
        val deadline = SystemClock.uptimeMillis() + SidebarProtocol.PREPARE_TIMEOUT_MS
        val attempt =
            ColorOsSidebarClientAttempt(
                this,
                MorePanelSession(UUID.randomUUID().toString(), deadline),
                beforeOpen, onResult, onExitStarted, onHideBackdrop, onClosed,
                retries = 0,
                overallDeadline = deadline,
            )
        live = attempt
        return try {
            attempt.observers.start()
            armDeadline(attempt)
            transport.dispatchOnWorker(attempt) { handshake.armHandshake(attempt) }
            true
        } catch (caught: RuntimeException) {
            failures.warnThrottled("SIDEBAR_BIND_FAILED", caught)
            advance(attempt, attempt.handshake.cleaned(attempt.handshake.id))
            true
        }
    }

    /** 面板会话是否还活着（已提交且未结束）。 */
    fun isPanelActive(): Boolean = live?.committed == true

    /** 当前指纹下原生更多面板是否成功显示过。 */
    fun isNativeConfirmed(): Boolean = nativeConfirmation.isConfirmed()

    fun cancel() {
        val attempt = live ?: return
        if (!attempt.committed) {
            advance(attempt, attempt.handshake.cancel(allowFallback = false))
            return
        }
        if (attempt.finishing) return
        attempt.finishing = true
        attempt.handshake.deadline = SystemClock.uptimeMillis() + SidebarProtocol.CLEANUP_TIMEOUT_MS
        transport.transmit(attempt, SidebarProtocol.CANCEL)
        armDeadline(attempt)
    }

    /** [attempt] 是否就是进行中的尝试。 */
    fun isLive(attempt: ColorOsSidebarClientAttempt): Boolean = live === attempt

    /** 侧边栏的回复入口：只接受目标 uid 发来的、版本匹配的消息。 */
    private fun onReply(message: Message): Boolean {
        val attempt = live ?: return true
        if (!SidebarProtocol.isTrustedPeer(message.sendingUid, attempt.targetUid, message.arg1)) return true
        return try {
            handleReply(attempt, message)
            true
        } catch (caught: RuntimeException) {
            failures.warnThrottled("SIDEBAR_REPLY_INVALID", caught)
            advance(attempt, attempt.handshake.cancel(allowFallback = true))
            true
        }
    }

    /**
     * 先处理需要直接触发回调/收尾的消息，其余交给 [MorePanelSession] 折算成 Effect。
     *
     * 分流规则在 [SidebarClientReplyRules]：请求 id 与当前尝试不一致的消息既不触发回调也不改变状态。
     */
    private fun handleReply(attempt: ColorOsSidebarClientAttempt, message: Message) {
        val id = message.peekData()?.getString(SidebarProtocol.REQUEST_ID) ?: return
        val kind = replyKind(message.what)
        val ownsRequest = id == attempt.handshake.id
        when (SidebarClientReplyRules.route(kind, ownsRequest, attempt.committed)) {
            SidebarClientReplyRules.Route.Fold -> Unit
            SidebarClientReplyRules.Route.ExitStarted -> {
                attempt.exitStarted?.invoke()
                return
            }
            SidebarClientReplyRules.Route.HideBackdrop -> {
                attempt.hideBackdrop?.invoke {
                    if (live === attempt && !attempt.finishing) {
                        transport.transmit(attempt, SidebarProtocol.BACKDROP_HIDDEN)
                    }
                }
                return
            }
            SidebarClientReplyRules.Route.CloseAbandoned -> {
                closeAttempt(attempt, ColorOsSidebarClient.Outcome.Abandoned)
                return
            }
        }
        val timestamp = SystemClock.uptimeMillis()
        val effect =
            when (kind) {
                SidebarClientReplyRules.Kind.Ready ->
                    attempt.handshake.ready(id, timestamp, timestamp + SidebarProtocol.OPEN_TIMEOUT_MS)
                SidebarClientReplyRules.Kind.Shown -> attempt.handshake.shown(id, timestamp)
                SidebarClientReplyRules.Kind.Committed -> attempt.handshake.committed(id)
                SidebarClientReplyRules.Kind.Cleaned -> attempt.handshake.cleaned(id)
                SidebarClientReplyRules.Kind.Aborted -> attempt.handshake.abort(id)
                else -> MorePanelSession.Effect.None
            }
        advance(attempt, effect)
    }

    /** 交易码到回复种类的对应；交易码是跨进程契约，数值只在 [SidebarProtocol] 定义。 */
    private fun replyKind(what: Int): SidebarClientReplyRules.Kind =
        when (what) {
            SidebarProtocol.READY -> SidebarClientReplyRules.Kind.Ready
            SidebarProtocol.SHOWN -> SidebarClientReplyRules.Kind.Shown
            SidebarProtocol.COMMITTED -> SidebarClientReplyRules.Kind.Committed
            SidebarProtocol.CLEANED -> SidebarClientReplyRules.Kind.Cleaned
            SidebarProtocol.ABORTED -> SidebarClientReplyRules.Kind.Aborted
            SidebarProtocol.EXIT_STARTED -> SidebarClientReplyRules.Kind.ExitStarted
            SidebarProtocol.HIDE_BACKDROP -> SidebarClientReplyRules.Kind.HideBackdrop
            else -> SidebarClientReplyRules.Kind.Other
        }

    /** Effect 是会话唯一的推进入口；所有收尾动作都从这里分流。 */
    fun advance(attempt: ColorOsSidebarClientAttempt, effect: MorePanelSession.Effect) {
        if (live !== attempt) return
        when (effect) {
            MorePanelSession.Effect.None -> Unit
            MorePanelSession.Effect.Open -> {
                if (attempt.beforeOpen?.invoke() == true) {
                    transport.transmit(attempt, SidebarProtocol.OPEN)
                    armDeadline(attempt)
                } else {
                    // beforeOpen 拒绝时不允许再回退原生面板：调用方已经在拆自己的过渡层。
                    advance(attempt, attempt.handshake.cancel(allowFallback = false))
                }
            }
            MorePanelSession.Effect.Confirm -> transport.transmit(attempt, SidebarProtocol.CONFIRM)
            MorePanelSession.Effect.Cancel -> requestCleanup(attempt)
            // 主通道失败：先在同一次触发内重试瞬时失败（侧边栏 UI 进程冷启动/重启时常见），
            // 只有确实不可用才稳定交给模块内建自绘面板。这里不触发 NativeSidebarPanel 的
            // 功能视图事务（0x0c/0x0b/0x0d）：那不是「全部应用」面板，会与自绘面板叠加或交替显示；
            // 系统侧边栏事务只用于 openNativePanel()（最近文件）。
            MorePanelSession.Effect.Fallback -> onFallback(attempt)
            MorePanelSession.Effect.Shown -> handOff(attempt)
            MorePanelSession.Effect.Abandon -> closeAttempt(attempt, ColorOsSidebarClient.Outcome.Abandoned)
        }
    }

    /**
     * 主通道 Fallback 的统一出口：先把冷启动/进程重启造成的瞬时失败在同一次触发内重试，
     * 重试次数或总时限耗尽后才真正回退内建自绘面板。
     *
     * 重试沿用同一次触发的用户回调，且在旧会话彻底收尾（解绑旧连接、清回调）后立刻接管 live，
     * 中间不留可被新触发插入的空档。
     */
    private fun onFallback(attempt: ColorOsSidebarClientAttempt) {
        if (live !== attempt) return
        val now = SystemClock.uptimeMillis()
        val confirmed = isNativeConfirmed()
        val policy = if (confirmed) confirmedRetryPolicy else retryPolicy
        val retry =
            SidebarClientRetryRules.next(
                retries = attempt.retries,
                now = now,
                overallDeadline = attempt.overallDeadline,
                prepareTimeoutMs = SidebarProtocol.PREPARE_TIMEOUT_MS,
                policy = policy,
            )
        if (retry != null) {
            retryInstead(attempt, retry)
            return
        }
        when (MorePanelFallbackPolicy.onRetriesExhausted(confirmed)) {
            MorePanelFallbackPolicy.ExhaustedAction.Abandon -> {
                // 原生已确认可用：重试耗尽也只放弃本次显示，不回退自绘面板，避免来回切换。
                log(Log.WARN, "SIDEBAR_NATIVE_CONFIRMED_NO_FALLBACK", null)
                closeAttempt(attempt, ColorOsSidebarClient.Outcome.Abandoned)
            }
            MorePanelFallbackPolicy.ExhaustedAction.BuiltInFallback ->
                closeAttempt(attempt, ColorOsSidebarClient.Outcome.Fallback)
        }
    }

    /** 结束当前尝试并以新的尝试接管：用户回调原样转交，新的尝试按 [retry] 的等待时长发起握手。 */
    private fun retryInstead(attempt: ColorOsSidebarClientAttempt, retry: SidebarClientRetryRules.Retry) {
        val beforeOpen = attempt.beforeOpen
        val result = attempt.result
        val exitStarted = attempt.exitStarted
        val hideBackdrop = attempt.hideBackdrop
        val closed = attempt.closed
        // 旧 attempt 收尾时不得再触发用户回调；回调转交给下一次尝试。
        attempt.beforeOpen = null
        attempt.result = null
        attempt.exitStarted = null
        attempt.hideBackdrop = null
        attempt.closed = null
        closeAttempt(attempt, ColorOsSidebarClient.Outcome.Fallback)
        val next =
            ColorOsSidebarClientAttempt(
                this,
                MorePanelSession(UUID.randomUUID().toString(), retry.deadline),
                beforeOpen, result, exitStarted, hideBackdrop, closed,
                retries = retry.attempt,
                overallDeadline = attempt.overallDeadline,
            )
        live = next
        log(Log.DEBUG, SidebarClientRetryRules.retryCode(retry), null)
        try {
            next.observers.start()
            armDeadline(next)
            if (retry.delayMs <= 0L) {
                transport.dispatchOnWorker(next) { handshake.armHandshake(next) }
            } else {
                handler.postDelayed(
                    { if (live === next) transport.dispatchOnWorker(next) { handshake.armHandshake(next) } },
                    retry.delayMs,
                )
            }
        } catch (caught: RuntimeException) {
            failures.warnThrottled("SIDEBAR_BIND_FAILED", caught)
            advance(next, next.handshake.cleaned(next.handshake.id))
        }
    }

    /** 已确认显示：保留绑定与监听，等面板关闭再统一收尾。 */
    private fun handOff(attempt: ColorOsSidebarClientAttempt) {
        // 窗口存活即保持服务绑定，否则原生常驻端执行 stopService 后 UIService 会停止。
        attempt.committed = true
        // 原生更多面板确认显示：持久记录当前指纹，之后的触发不回退内建自绘面板。
        nativeConfirmation.confirm()
        log(Log.INFO, "SIDEBAR_NATIVE_CONFIRMED", null)
        handler.removeCallbacks(attempt.deadlineTask)
        val result = attempt.result
        attempt.beforeOpen = null
        attempt.result = null
        failures.quietly("SIDEBAR_RESULT_HANDLING_FAILED") { result?.invoke(ColorOsSidebarClient.Outcome.Shown) }
    }

    private fun requestCleanup(attempt: ColorOsSidebarClientAttempt) {
        transport.transmit(attempt, SidebarProtocol.CANCEL)
        attempt.handshake.deadline = SystemClock.uptimeMillis() + SidebarProtocol.CLEANUP_TIMEOUT_MS
        armDeadline(attempt)
    }

    private fun armDeadline(attempt: ColorOsSidebarClientAttempt) {
        handler.removeCallbacks(attempt.deadlineTask)
        handler.postAtTime(attempt.deadlineTask, attempt.handshake.deadline)
    }

    /** 传输故障：已提交的面板按放弃收尾；未提交时取消，仍允许回退内建自绘面板。 */
    private fun onTransportFault(attempt: ColorOsSidebarClientAttempt, exception: Exception) {
        handler.post {
            if (live !== attempt) return@post
            failures.warnThrottled("SIDEBAR_TRANSPORT_FAILED", exception)
            if (attempt.committed) {
                closeAttempt(attempt, ColorOsSidebarClient.Outcome.Abandoned)
            } else {
                advance(attempt, attempt.handshake.cancel(allowFallback = true))
            }
        }
    }

    /** 结束一次尝试：注销监听与死亡回调、解绑服务，最后通知调用方结果。 */
    fun closeAttempt(attempt: ColorOsSidebarClientAttempt, outcome: ColorOsSidebarClient.Outcome) {
        if (live !== attempt) return
        live = null
        attempt.alive.set(false)
        val result = attempt.result
        val closed = if (attempt.committed) attempt.closed else null
        attempt.clearCallbacks()
        handler.removeCallbacks(attempt.deadlineTask)
        attempt.observers.stop()
        failures.quietly("SIDEBAR_DEATH_LISTENER_REMOVE_FAILED") {
            attempt.endpoint?.binder?.unlinkToDeath(attempt.binderDeath, 0)
        }
        attempt.endpoint = null
        handshake.releaseService(attempt)
        failures.quietly("SIDEBAR_RESULT_HANDLING_FAILED") { result?.invoke(outcome) }
        failures.quietly("SIDEBAR_CLOSE_HANDLING_FAILED") { closed?.invoke() }
    }

    private companion object {
        /** 原生更多面板已确认可用时的最大尝试次数。 */
        const val CONFIRMED_MAX_ATTEMPTS = 5
    }
}

/**
 * 侧边栏客户端共用的串行工作队列。
 *
 * 会话的绑定、解绑、Binder 发送与常驻绑定排在同一条队列上：system_server 主线程不执行远端调用，
 * 同一时刻只有一次跨进程操作在进行，两类绑定不会互相插队。
 *
 * 队列有界，排满时 [execute] 抛出 RejectedExecutionException：并发提交直接判失败，不做无界堆积。
 * 各调用方按场景决定降级方式：会话按传输故障收尾，常驻绑定等待下一次重试。
 */
internal class ColorOsSidebarClientWorker {
    private val executor =
        ThreadPoolExecutor(
            1, 1, 10L, TimeUnit.SECONDS, ArrayBlockingQueue(4),
            { task -> Thread(task, "Free-Sidebar") },
            ThreadPoolExecutor.AbortPolicy(),
        ).apply { allowCoreThreadTimeOut(true) }

    /** 排入一条任务；队列已满时抛出 RejectedExecutionException。 */
    fun execute(task: () -> Unit) {
        executor.execute(task)
    }
}

/**
 * 更多面板会话的服务连接与握手。
 *
 * 握手在工作线程上按固定顺序进行：取当前用户的 Context → 环境判定 → 经 Provider 让侧边栏常驻端准备
 * → 绑定侧边栏 UIService。连接建立后先核对组件名，再核对 Binder 描述符；两项都通过才发布通信端点
 * 并发送 PREPARE。描述符不符说明对端不是模块侧的 Messenger（旧版侧边栏或未安装桥接），
 * 按会话状态机清理并回退内建自绘面板，不触发系统侧边栏的功能视图。
 */
@SuppressLint("PrivateApi")
internal class ColorOsSidebarClientHandshake(
    private val context: Context,
    private val handler: Handler,
    private val log: (Int, String, Throwable?) -> Unit,
    private val worker: ColorOsSidebarClientWorker,
    private val failures: ColorOsSidebarClientFailureLog,
    private val transport: ColorOsSidebarClientTransport,
    private val sessions: ColorOsSidebarClientSessions,
) {
    /**
     * 工作线程上执行：先取当前用户的 Context，再校验侧边栏应用身份与总开关，最后才发起绑定。
     *
     * 环境不满足时把结果投递到 Handler 线程，由会话状态机结束本次尝试。
     */
    fun armHandshake(attempt: ColorOsSidebarClientAttempt) {
        val scoped = ColorOsSidebarClientUserScope.current(context)
        attempt.userScopedContext = scoped
        val uid = ColorOsSidebarTarget.supportedUid(scoped)
        val gate =
            SidebarClientBindGate.handshake(
                uid = uid,
                userForeground = scoped.getSystemService(UserManager::class.java)?.isUserForeground == true,
                toggle = { Settings.Secure.getInt(scoped.contentResolver, EDGE_PANEL_TOGGLE, -1) },
            )
        when (gate) {
            is SidebarClientBindGate.Handshake.Ready -> attempt.targetUid = gate.uid
            SidebarClientBindGate.Handshake.UserNotForeground ->
                handler.post { sessions.advance(attempt, attempt.handshake.abort(attempt.handshake.id)) }
            is SidebarClientBindGate.Handshake.Unavailable -> {
                // 这条日志必须同时带上总开关取值与 uid：回退内建自绘面板是静默的，
                // 否则无法区分侧边栏应用不可用与侧边栏被关闭。
                log(Log.WARN, SidebarClientBindGate.unavailableCode(gate.toggle, gate.uid), null)
                handler.post { sessions.advance(attempt, attempt.handshake.cleaned(attempt.handshake.id)) }
            }
        }
        if (gate !is SidebarClientBindGate.Handshake.Ready) return
        if (attempt.expired()) return
        // 让常驻端按 NONE 任务绑定 UI 并注册数据回调；单独创建 UIService 不会完成这次握手。
        val provider =
            scoped.contentResolver.acquireUnstableContentProviderClient(ColorOsSidebarTarget.PROVIDER_AUTHORITY)
                ?: throw IllegalStateException("SIDEBAR_PREPARE_PROVIDER_UNAVAILABLE")
        provider.use { it.call(ColorOsSidebarTarget.PREPARE_METHOD, null, null) }
        if (attempt.expired()) return
        val intent =
            Intent(ColorOsSidebarTarget.BIND_ACTION)
                .setComponent(SERVICE_COMPONENT)
                .setIdentifier(attempt.handshake.id)
        val accepted =
            scoped.bindService(
                intent,
                Context.BIND_AUTO_CREATE,
                { task -> handler.post(task) },
                attempt.serviceConnection,
            )
        attempt.serviceBound.set(accepted)
        handler.post {
            if (!attempt.alive.get()) {
                releaseService(attempt)
            } else if (!accepted) {
                // bindService 立刻返回 false：组件不可见、权限不足或已被占用，都归入这一分支。
                log(Log.WARN, "SIDEBAR_BIND_REJECTED", null)
                sessions.advance(attempt, attempt.handshake.cleaned(attempt.handshake.id))
            }
        }
    }

    /** Handler 线程上执行：核对组件名，通过后把 Binder 交给工作线程核对描述符。 */
    fun onServiceConnected(attempt: ColorOsSidebarClientAttempt, name: ComponentName, service: IBinder) {
        if (!sessions.isLive(attempt)) return
        if (name != SERVICE_COMPONENT) {
            log(Log.WARN, "SIDEBAR_COMPONENT_MISMATCH_" + name.flattenToShortString(), null)
            sessions.advance(attempt, attempt.handshake.cleaned(attempt.handshake.id))
            return
        }
        transport.dispatchOnWorker(attempt) { attachService(attempt, service) }
    }

    /** 工作线程上执行：核对 Binder 描述符并登记死亡回调，通过后回 Handler 线程发布通信端点。 */
    private fun attachService(attempt: ColorOsSidebarClientAttempt, service: IBinder) {
        if (service.interfaceDescriptor != SidebarProtocol.DESCRIPTOR) {
            log(
                Log.WARN,
                "SIDEBAR_DESCRIPTOR_MISMATCH_" + service.interfaceDescriptor +
                    "_WANT_" + SidebarProtocol.DESCRIPTOR,
                null,
            )
            handler.post {
                // 服务返回的不是模块侧的 Messenger（旧版/未装桥）：直接走会话状态机
                // 清理并回退内建面板，不触发系统功能视图。
                sessions.advance(attempt, attempt.handshake.cancel(allowFallback = true))
            }
            return
        }
        service.linkToDeath(attempt.binderDeath, 0)
        handler.post { publishEndpoint(attempt, service) }
    }

    private fun publishEndpoint(attempt: ColorOsSidebarClientAttempt, service: IBinder) {
        if (!sessions.isLive(attempt)) {
            service.unlinkToDeath(attempt.binderDeath, 0)
            return
        }
        attempt.endpoint = Messenger(service)
        transport.transmit(attempt, SidebarProtocol.PREPARE)
    }

    /** 解绑本次尝试的服务连接；没有建立过绑定时不做任何事。 */
    fun releaseService(attempt: ColorOsSidebarClientAttempt) {
        val scoped = attempt.userScopedContext ?: return
        if (!attempt.serviceBound.compareAndSet(true, false)) return
        try {
            worker.execute {
                try {
                    scoped.unbindService(attempt.serviceConnection)
                } catch (caught: RuntimeException) {
                    handler.post { failures.warnThrottled("SIDEBAR_UNBIND_FAILED", caught) }
                }
            }
        } catch (caught: RejectedExecutionException) {
            // 队列满时仍需释放已建立的连接；unbind 不等待远端返回，可以直接在当前线程做。
            failures.quietly("SIDEBAR_UNBIND_FAILED") { scoped.unbindService(attempt.serviceConnection) }
            failures.warnThrottled("SIDEBAR_UNBIND_QUEUE_FULL", caught)
        }
    }

    companion object {
        /** 会话握手与常驻绑定连接的是同一个侧边栏 UIService。 */
        val SERVICE_COMPONENT = ComponentName(ColorOsSidebarTarget.PACKAGE_NAME, ColorOsSidebarTarget.SERVICE_CLASS)

        private const val EDGE_PANEL_TOGGLE = ColorOsSystemSettings.EDGE_PANEL_TOGGLE
    }
}

/**
 * 侧边栏 UI 服务的常驻绑定：让侧边栏的 :ui 进程一直存活。
 *
 * 冷启动一次更多面板要 2.2–2.4s（进程启动 + 模块安装 + dex 解析），热进程只要 0.85s；
 * 系统会在面板关闭后很快结束 :ui 进程，不做常驻绑定时每次打开都要重新冷启动。
 * 本实现用一条 BIND_AUTO_CREATE 连接保持进程存活，连接断开后自动重绑。
 * 常驻绑定只绑定服务、不发送任何面板消息，也不占用进行中的会话；
 * 模块停用、用户不在前台或侧边栏总开关关闭时解绑。
 */
@SuppressLint("PrivateApi")
internal class ColorOsSidebarClientKeepAlive(
    private val context: Context,
    private val handler: Handler,
    private val log: (Int, String, Throwable?) -> Unit,
    private val worker: ColorOsSidebarClientWorker,
) {
    /** 当前的一次常驻绑定；为 null 表示未绑定。 */
    @Volatile
    private var keepAlive: KeepAlive? = null
    private var keepAlivePending = false
    @Volatile
    private var keepAliveEnabled = false

    /** 按模块开关同步常驻绑定：关闭时立即解绑，开启时在工作线程上发起绑定。 */
    fun syncKeepAlive(enabled: Boolean) {
        keepAliveEnabled = enabled
        if (!enabled) {
            releaseKeepAlive()
            return
        }
        if (keepAlive != null || keepAlivePending) return
        keepAlivePending = true
        try {
            worker.execute { armKeepAlive() }
        } catch (caught: RejectedExecutionException) {
            keepAlivePending = false
        }
    }

    /** 工作线程上执行：环境满足才绑定；环境不满足时安排重试。 */
    private fun armKeepAlive() {
        keepAlivePending = false
        if (keepAlive != null) return
        val scoped =
            try {
                ColorOsSidebarClientUserScope.current(context)
            } catch (caught: RuntimeException) {
                scheduleKeepAliveRetry()
                return
            }
        val uid =
            SidebarClientBindGate.keepAlive(
                userForeground = scoped.getSystemService(UserManager::class.java)?.isUserForeground == true,
                uid = { ColorOsSidebarTarget.supportedUid(scoped) },
                toggle = {
                    runCatching {
                        Settings.Secure.getInt(scoped.contentResolver, EDGE_PANEL_TOGGLE, -1)
                    }.getOrDefault(-1)
                },
            )
        if (uid == null) {
            scheduleKeepAliveRetry()
            return
        }
        val binding = KeepAlive(scoped)
        keepAlive = binding
        log(Log.DEBUG, "SIDEBAR_KEEPALIVE_START_UID" + uid, null)
        val intent =
            Intent(ColorOsSidebarTarget.BIND_ACTION)
                .setComponent(ColorOsSidebarClientHandshake.SERVICE_COMPONENT)
                .setIdentifier(KEEPALIVE_ID_PREFIX + UUID.randomUUID())
        val accepted =
            try {
                scoped.bindService(
                    intent,
                    // BIND_IMPORTANT 把 :ui 的进程优先级抬到「可感知」一档，
                    // 否则面板一关系统就把它当后台进程结束，常驻绑定不起作用。
                    Context.BIND_AUTO_CREATE or Context.BIND_IMPORTANT,
                    { task -> handler.post(task) },
                    binding.connection,
                )
            } catch (caught: RuntimeException) {
                false
            }
        binding.bound.set(accepted)
        if (!accepted) {
            log(Log.DEBUG, "SIDEBAR_KEEPALIVE_BIND_REJECTED", null)
            releaseKeepAlive(binding)
        }
    }

    /** 常驻绑定起不来（用户不在前台、总开关关闭、身份未解析出来）时延后重试，不连续重试。 */
    private fun scheduleKeepAliveRetry() {
        if (!keepAliveEnabled || keepAlive != null) return
        handler.removeCallbacks(keepAliveRetry)
        handler.postDelayed(keepAliveRetry, KEEPALIVE_RETRY_MS)
    }

    private val keepAliveRetry =
        Runnable {
            if (!keepAliveEnabled || keepAlive != null || keepAlivePending) return@Runnable
            keepAlivePending = true
            runCatching { worker.execute { armKeepAlive() } }
        }

    /** :ui 进程被系统结束后自动重绑，下一次打开仍然是热进程。 */
    private fun scheduleKeepAliveRebind(binding: KeepAlive) {
        if (keepAlive !== binding) return
        keepAlive = null
        if (!binding.bound.compareAndSet(true, false)) return
        handler.postDelayed(
            {
                if (keepAlive != null || keepAlivePending) return@postDelayed
                keepAlivePending = true
                runCatching { worker.execute { armKeepAlive() } }
            },
            KEEPALIVE_REBIND_MS,
        )
    }

    private fun releaseKeepAlive(binding: KeepAlive? = keepAlive) {
        if (binding == null || keepAlive !== binding) return
        keepAlive = null
        if (!binding.bound.compareAndSet(true, false)) return
        val scoped = binding.scopedContext
        try {
            worker.execute { runCatching { scoped.unbindService(binding.connection) } }
        } catch (caught: RejectedExecutionException) {
            runCatching { scoped.unbindService(binding.connection) }
        }
        log(Log.DEBUG, "SIDEBAR_KEEPALIVE_RELEASED", null)
    }

    /** 一次常驻绑定：只把 :ui 进程保持存活，不做任何面板交易。 */
    private inner class KeepAlive(val scopedContext: Context) {
        val bound = AtomicBoolean(false)
        val connection =
            object : ServiceConnection {
                override fun onServiceConnected(name: ComponentName, service: IBinder) {
                    log(Log.DEBUG, "SIDEBAR_KEEPALIVE_BOUND", null)
                }

                override fun onServiceDisconnected(name: ComponentName) {
                    scheduleKeepAliveRebind(this@KeepAlive)
                }

                override fun onBindingDied(name: ComponentName) {
                    scheduleKeepAliveRebind(this@KeepAlive)
                }

                override fun onNullBinding(name: ComponentName) = Unit
            }
    }

    private companion object {
        const val EDGE_PANEL_TOGGLE = ColorOsSystemSettings.EDGE_PANEL_TOGGLE
        /** :ui 进程被系统结束后多久重绑常驻连接（越短，用户遇到冷启动的概率越低）。 */
        const val KEEPALIVE_REBIND_MS = 300L
        /** 常驻绑定起不来时的重试间隔（用户不在前台、总开关关闭等）。 */
        const val KEEPALIVE_RETRY_MS = 30_000L
        const val KEEPALIVE_ID_PREFIX = "keepalive-"
    }
}

/**
 * 原生更多面板「已确认可用」的持久记录。
 *
 * 当前指纹下原生更多面板成功显示过一次即视为可用，之后的触发只走原生通道，不回退内建自绘面板。
 * 确认值写在 Settings.Secure，system_server 重启后仍然有效；读写失败按未确认处理，不影响本次显示。
 * 判定规则在 [MorePanelNativeAvailability]，指纹的组成在 [SidebarClientNativeStamp]，
 * 这里只读取宿主信息与读写设置项。
 */
internal class ColorOsSidebarClientNativeConfirmation(private val context: Context) {
    private val availability =
        MorePanelNativeAvailability(
            load = { readNativeStamp() },
            save = { writeNativeStamp(it) },
        )

    /**
     * 当前指纹下原生更多面板是否成功显示过。
     *
     * 侧边栏应用更新或系统 OTA 改变指纹后，旧确认自动作废并返回 false，重新进入探测阶段。
     */
    fun isConfirmed(): Boolean = availability.isConfirmed(sidebarStamp())

    /** 原生更多面板确认显示：记录当前指纹。 */
    fun confirm() {
        availability.confirm(sidebarStamp())
    }

    /** 当前设备/系统与侧边栏应用的指纹：侧边栏应用更新或系统 OTA 后旧的原生确认自动作废。 */
    private fun sidebarStamp(): String {
        val info =
            runCatching {
                context.packageManager.getPackageInfo(ColorOsSidebarTarget.PACKAGE_NAME, 0)
            }.getOrNull()
        return SidebarClientNativeStamp.compose(
            sdkInt = Build.VERSION.SDK_INT,
            display = Build.DISPLAY,
            versionCode = info?.longVersionCode,
            lastUpdateTime = info?.lastUpdateTime,
        )
    }

    private fun readNativeStamp(): String? =
        runCatching {
            Settings.Secure.getString(context.contentResolver, NATIVE_CONFIRMED_KEY)
        }.getOrNull()

    private fun writeNativeStamp(stamp: String) {
        runCatching {
            Settings.Secure.putString(context.contentResolver, NATIVE_CONFIRMED_KEY, stamp)
        }
    }

    private companion object {
        const val NATIVE_CONFIRMED_KEY = "free_more_panel_native_confirmed_v1"
    }
}

/**
 * 更多面板会话的跨进程通道：向侧边栏进程发送会话消息，并接收侧边栏的回复。
 *
 * 发送一律经 [dispatchOnWorker] 排到串行工作队列，执行前确认尝试仍然存活：
 * 尝试收尾后，队列里残留的任务不再发出。
 * 任务提交失败与任务内异常折算成同一种传输故障交给 [onFault]，调用方无需区分排队失败与远端失败。
 */
internal class ColorOsSidebarClientTransport(
    handler: Handler,
    private val worker: ColorOsSidebarClientWorker,
    private val failures: ColorOsSidebarClientFailureLog,
    private val onReply: (Message) -> Boolean,
    private val onFault: (ColorOsSidebarClientAttempt, Exception) -> Unit,
) {
    /** 回复的接收端；回复在 Handler 线程上处理，与会话状态机的其余部分同线程。 */
    private val responder = Messenger(Handler(handler.looper) { message -> onReply(message) })

    /**
     * 向侧边栏发送一条会话消息。
     *
     * 消息的截止时刻取提交时的值：任务排队期间会话阶段可能变化，消息必须对应发起发送时的会话状态。
     */
    fun transmit(attempt: ColorOsSidebarClientAttempt, what: Int) {
        val endpoint = attempt.endpoint ?: return
        val deadline = attempt.handshake.deadline
        dispatchOnWorker(attempt) {
            if (attempt.alive.get()) {
                endpoint.send(
                    SidebarProtocol.message(what, attempt.handshake.id, deadline, attempt.targetUid, responder),
                )
            }
        }
    }

    /**
     * 工作队列的统一入口：任务提交失败和任务内异常折算成同一种传输故障，
     * 调用方无需区分排队失败与远端失败。
     */
    fun dispatchOnWorker(attempt: ColorOsSidebarClientAttempt, block: () -> Unit) {
        try {
            worker.execute {
                if (!attempt.alive.get()) return@execute
                guardTransport(attempt, block)
            }
        } catch (caught: RejectedExecutionException) {
            onFault(attempt, caught)
        }
    }

    private fun guardTransport(attempt: ColorOsSidebarClientAttempt, block: () -> Unit) {
        try {
            block()
        } catch (caught: ReflectiveOperationException) {
            // 反射目标抛出 Error 说明 system_server 自身异常，必须原样上抛，不得捕获后丢弃。
            val cause = (caught as? InvocationTargetException)?.cause
            if (cause is Error) throw cause
            onFault(attempt, caught)
        } catch (caught: RemoteException) {
            onFault(attempt, caught)
        } catch (caught: RuntimeException) {
            onFault(attempt, caught)
        }
    }
}

/**
 * 取当前前台用户的 Context。
 *
 * 反射链顺序是固定的：先 getCurrentUser，再 UserHandle.of，最后 createContextAsUser；
 * 换成别的入口在部分 ColorOS 版本上会拿到 system 用户而不是前台用户。
 *
 * 这里不使用 OemReflection.contextAsUser：它在取不到值时返回 null，而调用方以异常作为失败信号
 * （会话握手把异常折算成传输故障，常驻绑定捕获 RuntimeException 后安排重试），
 * 并且当前用户编号要由本实现自己取得。
 */
internal object ColorOsSidebarClientUserScope {
    /** 取不到时抛出反射异常或 RuntimeException，由调用方按各自的场景处理。 */
    @SuppressLint("PrivateApi")
    fun current(base: Context): Context {
        val currentUserId =
            ActivityManager::class.java.getMethod("getCurrentUser").invoke(null) as Int
        val handle =
            UserHandle::class.java
                .getMethod("of", Int::class.javaPrimitiveType)
                .invoke(null, currentUserId) as UserHandle
        return Context::class.java
            .getMethod("createContextAsUser", UserHandle::class.java, Int::class.javaPrimitiveType)
            .invoke(base, handle, 0) as Context
    }
}

/** 这里只校验系统包身份与组件权限；能不能用还要看宿主接口与 DexKit 查询结果。 */
internal object ColorOsSidebarTarget {
    const val PACKAGE_NAME = KnownPackages.SIDEBAR
    const val PROCESS_NAME = ColorOsSidebarTargetPolicy.PROCESS_NAME
    const val SERVICE_CLASS = "com.oplus.smartsidebar.panelview.edgepanel.UIService"
    const val BIND_ACTION = "io.github.hoerire.free.action.BIND_ALL_APPS_V1"
    const val REQUIRED_PERMISSION = ColorOsSidebarTargetPolicy.REQUIRED_PERMISSION
    const val PROVIDER_AUTHORITY = "com.coloros.sidebar"
    const val PREPARE_METHOD = "bindServiceForTransferDock"

    /**
     * 侧边栏应用的 uid；不可用时返回 null。
     *
     * 这里只校验"是不是那个应用、有没有那套权限"，**不要求
     * 判据 provider.applicationInfo.uid == service.applicationInfo.uid**。
     * 原因：ColorOS 侧边栏可能同时存在系统预装版（/product/app/SmartSideBar）与
     * 更新版（/data/app/...）两条 Package 记录，getServiceInfo 与 resolveContentProvider
     * 会各自命中不同实例，uid 必然对不上，于是整条链路被判成"不可用"，
     * 表现为重启后侧边栏目录失效。
     *
     * 同包名的 Provider 只能由该包声明，去掉 uid 比较不会放宽到"别的应用能冒充"。
     *
     * 组件准入交给 [ColorOsSidebarTargetPolicy]：ColorOS 15 侧边栏 UIService 是
     * exported=false（17 才是 true），但它是系统包、受 OPPO_COMPONENT_SAFE 权限保护且
     * 固定在 :ui 进程；system_server（uid 1000）显式绑定非导出组件会被框架直接放行，
     * 因此不因 exported=false 拒绝。真正绑定失败仍由 [ColorOsSidebarClient] 重试并回退。
     */
    fun supportedUid(context: Context): Int? {
        val manager = context.packageManager
        return try {
            // 新系统上这个重载对已存在的组件也会抛 NameNotFound，而绑定本身是成功的；
            // 取不到组件信息时按包级信息继续校验，否则 uid 为空会让整条请求被跳过。
            val service = runCatching {
                manager.getServiceInfo(
                    ComponentName(PACKAGE_NAME, SERVICE_CLASS),
                    PackageManager.ComponentInfoFlags.of(0),
                )
            }.getOrNull()
            val app = service?.applicationInfo
                ?: manager.getApplicationInfo(PACKAGE_NAME, PackageManager.ApplicationInfoFlags.of(0))
            val provider =
                manager.resolveContentProvider(
                    PROVIDER_AUTHORITY,
                    PackageManager.ComponentInfoFlags.of(0),
                )
            if (provider != null &&
                (
                    provider.packageName != PACKAGE_NAME ||
                        provider.name != "com.coloros.edgepanel.api.SideBarProvider" ||
                        !provider.enabled ||
                        !provider.exported ||
                        provider.readPermission != "com.coloros.sidebar.permission.data" ||
                        provider.writePermission != "com.coloros.sidebar.permission.data"
                )
            ) {
                ModuleLog.warn("SIDEBAR_PROVIDER_REJECT_" + provider.packageName + "_" + provider.name)
                return null
            }
            val systemFlags = ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP
            val decision =
                ColorOsSidebarTargetPolicy.evaluate(
                    app =
                        ColorOsSidebarTargetPolicy.AppFacts(
                            enabled = app.enabled,
                            systemApp = app.flags and systemFlags != 0,
                            suspended = app.flags and ApplicationInfo.FLAG_SUSPENDED != 0,
                            flags = app.flags,
                        ),
                    service =
                        service?.let {
                            ColorOsSidebarTargetPolicy.ServiceFacts(
                                enabled = it.enabled,
                                exported = it.exported,
                                permission = it.permission,
                                processName = it.processName,
                            )
                        },
                )
            if (!decision.allowed) {
                ModuleLog.warn(decision.warnCode ?: "SIDEBAR_TARGET_REJECTED")
                return null
            }
            decision.infoCode?.let { ModuleLog.info(it) }
            app.uid
        } catch (caught: PackageManager.NameNotFoundException) {
            ModuleLog.warn("SIDEBAR_PACKAGE_MISSING", caught)
            null
        } catch (caught: RuntimeException) {
            ModuleLog.warn("SIDEBAR_TARGET_FAILED", caught)
            null
        }
    }
}

/**
 * ColorOS 侧边栏目标组件的准入策略（纯逻辑，便于 JVM 单测）。
 *
 * [ColorOsSidebarTarget] 负责读取包/组件信息与 Provider 校验，这里只判断系统包身份、
 * 启用状态、组件权限与进程是否满足绑定前提。
 *
 * ColorOS 15（侧边栏 15.5.x）的 UIService 是 exported=false，ColorOS 17 才是
 * exported=true。模块从 system_server（uid 1000）显式绑定组件，Android 的
 * ActivityManager.checkComponentPermission 对 system/root uid 直接放行非导出组件
 * （canAccessUnexportedComponents），所以不要求 UIService 导出。非导出分支仍必须同时
 * 满足系统应用、OPPO_COMPONENT_SAFE 权限和固定的 :ui 进程，不向任意应用放宽。
 */
internal object ColorOsSidebarTargetPolicy {
    const val PROCESS_NAME = KnownPackages.SIDEBAR + ":ui"
    const val REQUIRED_PERMISSION = "oppo.permission.OPPO_COMPONENT_SAFE"

    data class AppFacts(
        val enabled: Boolean,
        val systemApp: Boolean,
        val suspended: Boolean,
        val flags: Int,
    )

    data class ServiceFacts(
        val enabled: Boolean,
        val exported: Boolean,
        val permission: String?,
        val processName: String?,
    )

    data class Decision(
        val allowed: Boolean,
        val warnCode: String? = null,
        val infoCode: String? = null,
    )

    fun evaluate(app: AppFacts, service: ServiceFacts?): Decision {
        if (!app.systemApp) return Decision(false, "SIDEBAR_NOT_SYSTEM_APP_" + app.flags)
        if (!app.enabled) return Decision(false, "SIDEBAR_APP_DISABLED")
        if (service != null && !service.enabled) return Decision(false, "SIDEBAR_SERVICE_DISABLED")
        if (app.suspended) return Decision(false, "SIDEBAR_SUSPENDED")
        if (service != null && (
                service.permission != REQUIRED_PERMISSION ||
                    service.processName != PROCESS_NAME
            )
        ) {
            return Decision(
                false,
                "SIDEBAR_SERVICE_MISMATCH_" + service.permission + "_" + service.processName,
            )
        }
        if (service != null && !service.exported) {
            // 真实组件：系统应用 + 权限受保护 + 固定进程；记录一次放行，避免把
            // exported=false 误读成侧边栏被禁用。
            return Decision(true, infoCode = "SIDEBAR_SERVICE_UNEXPORTED_ALLOWED")
        }
        return Decision(true)
    }
}

/**
 * 侧边栏视觉链路的成员绑定结果。
 *
 * 只保留**已校验过签名**的成员；宿主单例与模糊实例等到真正创建内容时再在主线程取，
 * 避免把任何系统实例长期挂在模块侧。
 */
internal data class ColorOsSidebarVisualTarget(
    val resource: Field,
    val landscape: Method,
    val portrait: Method,
    val hover: Method,
    val panelGap: Method,
    val shadow: Shadow?,
    val unit: Field,
    val blur: Blur?,
) {
    data class Shadow(val setup: Method, val update: Method)
    data class Blur(
        val attach: Attach,
        val update: Method,
        val close: Method,
    ) {
        /** attach 的调用描述：静态桥把管理器实例当首参传，实例方法则作为 receiver。 */
        data class Attach(
            val method: Method,
            val static: Boolean,
            val arguments: List<Argument>,
        )
        sealed class Argument {
            object Manager : Argument()
            object View : Argument()
            data class Constant(val value: Any?) : Argument()
        }
    }

    companion object {
        private const val CANCELLED = "SIDEBAR_DEX_CANCELLED"

        fun resolve(
            loader: ClassLoader,
            apk: File,
            cache: File,
            report: (String, Throwable?) -> Unit,
        ): ColorOsSidebarVisualTarget {
            val identity = DexApkIdentity.compute(apk, SidebarDexQuery.RULE_VERSION)
            ensureActive()
            // Java 反射失败时描述符仍可能落到 DexKit 的 native 回退上，顺序不能反。
            DexKitNative.ensureLoaded()
            val cacheHit = readCache(cache, identity, report)
            if (cacheHit != null) {
                val bound = bindQuietly(loader, cacheHit, report)
                if (bound != null) {
                    report("SIDEBAR_DEX_CACHE_HIT", null)
                    return bound
                }
            }
            // 只有缓存不可用时才打开 bridge；use 负责释放，桌面进程的同名 apk.path 不是同一实例。
            @SuppressLint("DuplicateCreateDexKit")
            val symbols = DexKitBridge.create(apk.path).use { bridge ->
                bridge.setThreadNum(1)
                SidebarDexQuery.find(bridge, report)
            }
            ensureActive()
            val target = bind(loader, symbols)
            ensureActive()
            writeCache(cache, identity, symbols, report)
            report("SIDEBAR_DEX_RESOLVED", null)
            return target
        }

        private fun readCache(cache: File, identity: String, report: (String, Throwable?) -> Unit): Map<String, String>? =
            try {
                SidebarSymbolCache.read(cache, identity)
            } catch (failure: IOException) {
                report("SIDEBAR_DEX_CACHE_READ_FAILED", failure)
                null
            }

        private fun writeCache(
            cache: File,
            identity: String,
            symbols: Map<String, String>,
            report: (String, Throwable?) -> Unit,
        ) {
            try {
                SidebarSymbolCache.write(cache, identity, symbols)
            } catch (failure: IOException) {
                report("SIDEBAR_DEX_CACHE_WRITE_FAILED", failure)
            }
        }

        /** 缓存命中的绑定失败只记一笔，随后照常走一次完整解析。 */
        private fun bindQuietly(loader: ClassLoader, symbols: Map<String, String>, report: (String, Throwable?) -> Unit): ColorOsSidebarVisualTarget? =
            try {
                bind(loader, symbols)
            } catch (failure: ReflectiveOperationException) {
                report("SIDEBAR_DEX_CACHE_REJECTED", failure)
                null
            } catch (failure: IllegalArgumentException) {
                report("SIDEBAR_DEX_CACHE_REJECTED", failure)
                null
            }

        private fun bind(loader: ClassLoader, symbols: Map<String, String>): ColorOsSidebarVisualTarget {
            val resource = staticField(loader, symbols.getValue("resource"))
            // 方向/悬停谓词可能是实例方法或静态方法；反射调用时静态方法会忽略 receiver。
            val landscape = member(loader, symbols.getValue("landscape"), static = null, java.lang.Boolean.TYPE)
            val portrait = member(loader, symbols.getValue("portrait"), static = null, java.lang.Boolean.TYPE)
            val hover = member(loader, symbols.getValue("hover"), static = null, java.lang.Boolean.TYPE, java.lang.Boolean.TYPE)
            require(landscape.declaringClass == resource.type && portrait.declaringClass == resource.type && hover.declaringClass == resource.type) {
                "SIDEBAR_DEX_VISUAL_CLASS_MISMATCH"
            }
            val panelGap = member(loader, symbols.getValue("panelGap"), static = true, java.lang.Integer.TYPE)

            val shadow = shadowOf(loader, symbols)
            val unit = staticField(loader, symbols.getValue("unit"))
            require(unit.type == unit.declaringClass) { "SIDEBAR_DEX_UNIT_CLASS_MISMATCH" }

            val blurKind = symbols.getValue("blurKind")
            if (blurKind == "unavailable") {
                return ColorOsSidebarVisualTarget(resource, landscape, portrait, hover, panelGap, shadow, unit, null)
            }
            return ColorOsSidebarVisualTarget(
                resource,
                landscape,
                portrait,
                hover,
                panelGap,
                shadow,
                unit,
                blurOf(loader, symbols, blurKind),
            )
        }

        private fun shadowOf(loader: ClassLoader, symbols: Map<String, String>): Shadow? =
            when (symbols.getValue("shadowKind")) {
                "available" -> {
                    val setup = member(loader, symbols.getValue("shadowSetup"), static = true, Void.TYPE, View::class.java)
                    val update = member(
                        loader, symbols.getValue("shadowUpdate"), static = true, Void.TYPE, View::class.java, java.lang.Float.TYPE,
                    )
                    require(setup.declaringClass == update.declaringClass) { "SIDEBAR_DEX_SHADOW_CLASS_MISMATCH" }
                    Shadow(setup, update)
                }
                "unavailable" -> null
                else -> throw IllegalArgumentException("SIDEBAR_DEX_SHADOW_KIND_INVALID")
            }

        private fun blurOf(loader: ClassLoader, symbols: Map<String, String>, kind: String): Blur {
            if (kind != "platform" && kind != "platform-default") {
                throw IllegalArgumentException("SIDEBAR_DEX_BLUR_KIND_INVALID")
            }
            val attach = attachOf(loader, symbols.getValue("blurAttach"), kind)
            val owner = attach.method.declaringClass
            val update = member(loader, symbols.getValue("blurUpdate"), static = false, Void.TYPE, java.lang.Float.TYPE)
            val close = member(loader, symbols.getValue("blurClose"), static = false, Void.TYPE)
            require(update.declaringClass == owner && close.declaringClass == owner) {
                "SIDEBAR_DEX_BLUR_CLASS_MISMATCH"
            }
            owner.getDeclaredConstructor()
            return Blur(attach, update, close)
        }

        private fun attachOf(loader: ClassLoader, descriptor: String, kind: String): Blur.Attach {
            val method = DexMethod(descriptor).getMethodInstance(loader).apply { isAccessible = true }
            require(method.returnType == java.lang.Boolean.TYPE) { "SIDEBAR_DEX_BLUR_ATTACH_RETURN_MISMATCH" }
            val owner = method.declaringClass
            val parameters = method.parameterTypes
            val isStatic = Modifier.isStatic(method.modifiers)
            if (kind == "platform") {
                require(!isStatic) { "SIDEBAR_DEX_BLUR_ATTACH_STATIC_MISMATCH" }
                val shape3 =
                    parameters.contentEquals(
                        arrayOf<Class<*>>(View::class.java, java.lang.Boolean.TYPE, java.lang.Boolean.TYPE),
                    )
                val shape4 =
                    parameters.contentEquals(
                        arrayOf<Class<*>>(View::class.java, java.lang.Boolean.TYPE, java.lang.Boolean.TYPE, java.lang.Integer.TYPE),
                    )
                require(shape3 || shape4) { "SIDEBAR_DEX_BLUR_ATTACH_SHAPE_MISMATCH" }
                val arguments =
                    if (shape4) {
                        listOf(Blur.Argument.View, Blur.Argument.Constant(true), Blur.Argument.Constant(true), Blur.Argument.Constant(0))
                    } else {
                        listOf(Blur.Argument.View, Blur.Argument.Constant(true), Blur.Argument.Constant(true))
                    }
                return Blur.Attach(method, static = false, arguments = arguments)
            }
            require(kind == "platform-default" && isStatic) { "SIDEBAR_DEX_BLUR_BRIDGE_MISMATCH" }
            val oldDefaultsBridge =
                parameters.contentEquals(
                    arrayOf<Class<*>>(
                        owner, View::class.java, java.lang.Boolean.TYPE, java.lang.Boolean.TYPE,
                        java.lang.Integer.TYPE, java.lang.Integer.TYPE, Any::class.java,
                    ),
                )
            val staticBridge =
                parameters.contentEquals(
                    arrayOf<Class<*>>(
                        owner, View::class.java, java.lang.Boolean.TYPE, java.lang.Integer.TYPE, java.lang.Integer.TYPE,
                    ),
                )
            return when {
                oldDefaultsBridge -> {
                    require(method.isSynthetic) { "SIDEBAR_DEX_BLUR_BRIDGE_MISSING" }
                    // Kotlin 默认参数桥（mask 保留默认背景色）：mask 8，其余布尔显式传 true。
                    Blur.Attach(
                        method,
                        static = true,
                        arguments = listOf(
                            Blur.Argument.Manager, Blur.Argument.View,
                            Blur.Argument.Constant(true), Blur.Argument.Constant(true),
                            Blur.Argument.Constant(0), Blur.Argument.Constant(8), Blur.Argument.Constant(null),
                        ),
                    )
                }
                staticBridge -> {
                    // 新版静态桥 (owner,View,Z,color,mask)：mask 4 让第二布尔默认 true，color=0。
                    Blur.Attach(
                        method,
                        static = true,
                        arguments = listOf(
                            Blur.Argument.Manager, Blur.Argument.View,
                            Blur.Argument.Constant(true), Blur.Argument.Constant(0), Blur.Argument.Constant(4),
                        ),
                    )
                }
                else -> throw IllegalArgumentException("SIDEBAR_DEX_BLUR_BRIDGE_MISMATCH")
            }
        }

        private fun staticField(loader: ClassLoader, descriptor: String): Field =
            DexField(descriptor).getFieldInstance(loader).apply {
                require(Modifier.isStatic(modifiers)) { "SIDEBAR_DEX_FIELD_NOT_STATIC" }
                isAccessible = true
            }

        private fun member(
            loader: ClassLoader,
            descriptor: String,
            static: Boolean?,
            result: Class<*>,
            vararg parameters: Class<*>,
        ): Method =
            DexMethod(descriptor).getMethodInstance(loader).apply {
                if (static != null) require(Modifier.isStatic(modifiers) == static) { "SIDEBAR_DEX_METHOD_STATIC_MISMATCH" }
                require(returnType == result) { "SIDEBAR_DEX_METHOD_RETURN_MISMATCH" }
                require(parameterTypes.contentEquals(parameters)) { "SIDEBAR_DEX_METHOD_PARAMETER_MISMATCH" }
                isAccessible = true
            }

        private fun ensureActive() {
            if (Thread.currentThread().isInterrupted) throw InterruptedIOException(CANCELLED)
        }
    }
}

/**
 * 侧边栏符号定位。
 *
 * 宿主类名随版本漂移，唯一可靠的锚点是结构：面板间距读取方法读三个 panel_gap_* 资源字段，
 * 它调用的两个方向谓词共享同一组无参布尔子调用且首分支极性相反，谓词所属类又读着一个
 * 静态资源字段；阴影按 (View,float) 静态更新方法 + 同类 setup 配对定位；模糊按
 * "applyTo: blur not supported" 标记定位类，再按行为找 update/close。这里只按结构判定，
 * 不按 SDK 版本或混淆名挑类。任何一步不唯一就抛出带错误码的异常，由上层决定是否
 * 退回缓存或降级为「无阴影 / 无模糊」。
 *
 * 产出的键与描述符格式是持久化契约，见 [SidebarSymbolCache]。
 */
internal object SidebarDexQuery {
    const val RULE_VERSION = "sidebar-v3-dexkit-2.3.0"

    /** 类路径在 4 个目标 APK 保留；方法本身按三个资源字段读取的结构形状定位。 */
    private const val SIZE_HELPER = "com.oplus.smartsidebar.panelview.edgepanel.utils.MainPanelSizeHelper"

    private const val VIEW = "android.view.View"
    private const val BOOLEAN = "boolean"
    private const val FLOAT = "float"
    private const val INT = "int"
    private const val VOID = "void"
    private const val JAVA_STRING = "java.lang.String"
    private const val SET_ELEVATION = "Landroid/view/View;->setElevation(F)V"
    private const val HOVER_MARK = "isHoverMode : is fold state,not the hover move"
    private const val BLUR_APPLY_MARK = "applyTo: blur not supported"
    private const val CANCELLED = "SIDEBAR_DEX_CANCELLED"

    private const val KIND_KEY_SHADOW = "shadowKind"
    private const val KIND_KEY_BLUR = "blurKind"
    private const val KIND_AVAILABLE = "available"
    private const val KIND_UNAVAILABLE = "unavailable"
    private const val KIND_PLATFORM = "platform"
    private const val KIND_PLATFORM_DEFAULTS = "platform-default"
    private const val SYNTHETIC_FLAG = 0x1000

    /** 面板间距方法直接读取的三个资源字段。 */
    private val GAP_RESOURCE_FIELDS =
        setOf("panel_gap_horizontal", "panel_gap_small_screen", "panel_gap_middle_screen")

    /** 旧式平台模糊实例 attach 的两种形态：是否带 int（默认背景色）。 */
    private val PLATFORM_ATTACH_SIGNATURES =
        listOf(
            listOf(VIEW, BOOLEAN, BOOLEAN),
            listOf(VIEW, BOOLEAN, BOOLEAN, INT),
        )

    @JvmOverloads
    fun find(bridge: DexKitBridge, report: (String, Throwable?) -> Unit = { _, _ -> }): Map<String, String> {
        val symbols = LinkedHashMap<String, String>()
        val orientation = resolveOrientation(bridge)
        symbols["resource"] = orientation.resource
        symbols["landscape"] = orientation.landscape
        symbols["portrait"] = orientation.portrait
        symbols["hover"] = orientation.hover
        symbols["panelGap"] = orientation.panelGap
        ensureActive()
        symbols.putAll(
            collectOrDegrade(
                reportCode = "SIDEBAR_DEX_SHADOW_UNAVAILABLE",
                kindKey = KIND_KEY_SHADOW,
                report = report,
                resolve = { findShadow(bridge) },
            ),
        )
        symbols.putAll(findUnitInstance(bridge))
        ensureActive()
        symbols.putAll(
            collectOrDegrade(
                reportCode = "SIDEBAR_DEX_BLUR_UNAVAILABLE",
                kindKey = KIND_KEY_BLUR,
                report = report,
                resolve = { findBlur(bridge) },
            ),
        )
        ensureActive()
        return symbols
    }

    /** 方向谓词与资源字段同源：三者必须确认来自同一个类，否则跨类组合出的描述符不可用。 */
    private fun resolveOrientation(bridge: DexKitBridge): Orientation {
        val gap = panelGapReader(bridge)
        val predicates = gap.invokes
            .filter { invoked -> invoked.paramCount == 0 && invoked.returnTypeName == BOOLEAN }
            .distinctBy { invoked -> invoked.descriptor }
        require(predicates.size == 2) { "SIDEBAR_DEX_ORIENTATION_NOT_UNIQUE" }
        val landscape = orientationPredicate(predicates, "if-nez", "SIDEBAR_DEX_LANDSCAPE_NOT_UNIQUE")
        val portrait = orientationPredicate(predicates, "if-eqz", "SIDEBAR_DEX_PORTRAIT_NOT_UNIQUE")
        require(landscape.className == portrait.className) { "SIDEBAR_DEX_ORIENTATION_OWNER_MISMATCH" }
        requireTwinCallees(landscape, portrait)
        val owner = checkNotNull(landscape.declaredClass)
        val hover = owner.methods.findMethod {
            matcher {
                paramTypes(BOOLEAN)
                returnType = BOOLEAN
                usingEqStrings(HOVER_MARK, "ResourceUtil")
            }
        }.singleOrNull() ?: throw NoSuchMethodException("SIDEBAR_DEX_HOVER_NOT_UNIQUE")
        val resource = gap.usingFields
            .filter { reading -> reading.usingType == FieldUsingType.Read }
            .map { reading -> reading.field }
            .distinctBy { reading -> reading.descriptor }
            .singleOrNull { field -> field.typeName == owner.name && Modifier.isStatic(field.modifiers) }
            ?: throw NoSuchFieldException("SIDEBAR_DEX_RESOURCE_OWNER_NOT_UNIQUE")
        return Orientation(
            resource = resource.descriptor,
            landscape = landscape.descriptor,
            portrait = portrait.descriptor,
            hover = hover.descriptor,
            panelGap = gap.descriptor,
        )
    }

    /** 面板间距读取：静态无参返回 int，且方法体读取三个 panel_gap_* 资源字段；不按方法名挑。 */
    private fun panelGapReader(bridge: DexKitBridge): MethodData {
        val helper = bridge.getClassData(SIZE_HELPER)
            ?: throw NoSuchMethodException("SIDEBAR_DEX_GAP_CLASS_MISSING")
        val candidates = helper.methods.filter { method ->
            Modifier.isStatic(method.modifiers) &&
                method.paramCount == 0 &&
                method.returnTypeName == INT &&
                GAP_RESOURCE_FIELDS.all { name ->
                    method.usingFields.any { reading ->
                        reading.usingType == FieldUsingType.Read && fieldName(reading.field.descriptor) == name
                    }
                }
        }
        return candidates.singleOrNull()
            ?: throw NoSuchMethodException("SIDEBAR_DEX_GAP_NOT_UNIQUE: candidates=" + candidates.size)
    }

    private fun fieldName(descriptor: String): String =
        descriptor.substringAfter("->").substringBefore(":")

    /**
     * 方向谓词：全部子调用都是无参布尔方法，条件分支只出现 if-nez/if-nez；
     * 仅首个条件分支区分横竖屏（横屏 if-nez 继续，竖屏首个 if-eqz 跳转）。
     * 不依赖 invoke-virtual/invoke-static 或中间的字段读取指令。
     */
    private fun orientationPredicate(predicates: List<MethodData>, branch: String, errorCode: String): MethodData =
        predicates.singleOrNull { predicate ->
            val branches = predicate.opNames.filter { opcode -> opcode.startsWith("if-") }
            val calls = predicate.invokes
            calls.isNotEmpty() &&
                calls.size >= 2 &&
                calls.all { invoked -> invoked.paramCount == 0 && invoked.returnTypeName == BOOLEAN } &&
                branches.isNotEmpty() &&
                branches.first() == branch &&
                branches.all { opcode -> opcode == "if-nez" || opcode == "if-eqz" } &&
                branches.drop(1).all { opcode -> opcode == "if-nez" }
        } ?: throw NoSuchMethodException(errorCode)

    /** 两个方向谓词必须调用同一组无参布尔依赖。 */
    private fun requireTwinCallees(landscape: MethodData, portrait: MethodData) {
        val callees = landscape.invokes.map { invoked -> invoked.descriptor }.toSet()
        require(callees.size >= 2 && callees == portrait.invokes.map { invoked -> invoked.descriptor }.toSet()) {
            "SIDEBAR_DEX_ORIENTATION_DEPENDENCIES_MISMATCH"
        }
    }

    /**
     * Unit 单例：不假设类在 kotlin 包（部分宿主把 Unit 随 R8/OEM 一起搬到别的包），
     * 只按结构定位——无参实例 toString():String 引用固定串 "kotlin.Unit"，
     * 且所属类恰有一个同类型的静态字段。字段与类名都不写死。
     */
    private fun findUnitInstance(bridge: DexKitBridge): Map<String, String> {
        ensureActive()
        val methods = bridge.findMethod {
            matcher {
                name = "toString"
                paramTypes()
                returnType = JAVA_STRING
                usingEqStrings("kotlin.Unit")
            }
        }.filter { method ->
            !Modifier.isStatic(method.modifiers) &&
                method.paramCount == 0 &&
                method.returnTypeName == JAVA_STRING
        }
        ensureActive()
        val classes = methods.mapNotNull { method -> method.declaredClass }.distinctBy { holder -> holder.name }
        if (classes.isEmpty()) throw NoSuchMethodException("SIDEBAR_DEX_UNIT_MISSING")
        val instances = classes.mapNotNull { holder ->
            val instance = holder.fields
                .filter { field -> Modifier.isStatic(field.modifiers) && field.typeName == holder.name }
                .singleOrNull() ?: return@mapNotNull null
            instance.descriptor
        }
        if (instances.isEmpty()) throw NoSuchFieldException("SIDEBAR_DEX_UNIT_INSTANCE_MISSING")
        val instance = instances.singleOrNull()
            ?: throw NoSuchMethodException("SIDEBAR_DEX_UNIT_NOT_UNIQUE: candidates=" + instances.size)
        return mapOf("unit" to instance)
    }

    private fun collectOrDegrade(
        reportCode: String,
        kindKey: String,
        report: (String, Throwable?) -> Unit,
        resolve: () -> Map<String, String>,
    ): Map<String, String> =
        try {
            resolve()
        } catch (failure: ReflectiveOperationException) {
            report(reportCode, failure)
            mapOf(kindKey to KIND_UNAVAILABLE)
        } catch (failure: IllegalArgumentException) {
            report(reportCode, failure)
            mapOf(kindKey to KIND_UNAVAILABLE)
        }

    /**
     * 阴影：全局找静态 (View,float) 且触碰 elevation（直接或同类一层委托）的更新方法；
     * 它所在类还必须有一个静态 (View) 的 setup，setup 体内调用同类静态方法；
     * 唯一配对才接受。
     */
    private fun findShadow(bridge: DexKitBridge): Map<String, String> {
        val updates = bridge.findMethod {
            matcher {
                paramTypes(VIEW, FLOAT)
                returnType = VOID
            }
        }.filter { call ->
            Modifier.isStatic(call.modifiers) &&
                call.returnTypeName == VOID &&
                call.paramTypeNames == listOf(VIEW, FLOAT) &&
                call.touchesElevation()
        }
        val pairs = ArrayList<Pair<MethodData, MethodData>>()
        for (update in updates) {
            val holder = update.declaredClass ?: continue
            for (candidate in holder.methods) {
                if (!Modifier.isStatic(candidate.modifiers)) continue
                if (candidate.paramTypeNames != listOf(VIEW) || candidate.returnTypeName != VOID) continue
                if (candidate.invokes.none { invoked -> invoked.className == update.className }) continue
                pairs.add(update to candidate)
            }
        }
        val pair = pairs.singleOrNull()
            ?: throw NoSuchMethodException("SIDEBAR_DEX_SHADOW_NOT_UNIQUE: candidates=" + pairs.size)
        return mapOf(
            "shadowKind" to KIND_AVAILABLE,
            "shadowSetup" to pair.second.descriptor,
            "shadowUpdate" to pair.first.descriptor,
        )
    }

    /**
     * 阴影更新有两条路径：自己调 setElevation，或把参数打包成同类里的三参方法再转发。
     * 只沿这一层实际调用检查，避免把无关的 View 工具方法吸进来。
     */
    private fun MethodData.touchesElevation(): Boolean =
        invokes.any { invoked -> invoked.descriptor == SET_ELEVATION } ||
            invokes.any { delegate -> delegate.isElevationRelayOf(this) }

    private fun MethodData.isElevationRelayOf(owner: MethodData): Boolean =
        className == owner.className &&
            Modifier.isStatic(modifiers) &&
            returnTypeName == VOID &&
            paramCount == 3 &&
            paramTypeNames[0] == VIEW &&
            paramTypeNames[1].startsWith(owner.className + "$") &&
            paramTypeNames.last() == FLOAT &&
            invokes.any { relayed -> relayed.descriptor == SET_ELEVATION }

    /**
     * 模糊：含 "applyTo: blur not supported" 日志标记的类即平台模糊助手；
     * attach 支持旧实例 r(View,Z,Z[,I])（有 Kotlin synthetic 默认桥时优先用桥）
     * 和新版静态 e(owner,View,Z,I,I)，update/close 按行为（invalidate / release 串）定位。
     */
    private fun findBlur(bridge: DexKitBridge): Map<String, String> {
        val attach = bridge.findMethod {
            matcher {
                returnType = BOOLEAN
                usingEqStrings(BLUR_APPLY_MARK)
            }
        }.filter { candidate -> isPlatformAttach(candidate) }.unique("BLUR_ATTACH")
        val owner = attach.declaredClass
            ?: throw NoSuchMethodException("SIDEBAR_DEX_BLUR_OWNER_MISSING")
        val update = owner.methods.findMethod {
            matcher {
                paramTypes(FLOAT)
                returnType = VOID
                addInvoke("Landroid/view/View;->invalidate()V")
            }
        }.unique("BLUR_UPDATE")
        val close = owner.methods.findMethod {
            matcher {
                paramTypes()
                returnType = VOID
                usingEqStrings("SidebarPlatformBlur", "release")
            }
        }.unique("BLUR_CLOSE")
        require(!Modifier.isStatic(update.modifiers) && !Modifier.isStatic(close.modifiers)) {
            "SIDEBAR_DEX_BLUR_UPDATE_INSTANCE_MISMATCH"
        }
        val staticAttach = Modifier.isStatic(attach.modifiers)
        val withDefaults =
            if (!staticAttach && attach.paramCount == 4) {
                owner.methods
                    .filter { candidate -> isDefaultsBridge(candidate, owner.name, attach) }
                    .unique("BLUR_ATTACH_DEFAULTS")
            } else {
                null
            }
        val bridgeAttach = staticAttach || withDefaults != null
        val attachDescriptor =
            when {
                staticAttach -> attach.descriptor
                withDefaults != null -> withDefaults.descriptor
                else -> attach.descriptor
            }
        return mapOf(
            "blurKind" to if (bridgeAttach) KIND_PLATFORM_DEFAULTS else KIND_PLATFORM,
            "blurAttach" to attachDescriptor,
            "blurUpdate" to update.descriptor,
            "blurClose" to close.descriptor,
        )
    }

    /** Kotlin 默认参数桥：静态、synthetic、最后一项 Any?（mask 保留默认背景色）。 */
    private fun isDefaultsBridge(candidate: MethodData, ownerName: String, attach: MethodData): Boolean =
        Modifier.isStatic(candidate.modifiers) &&
            (candidate.modifiers and SYNTHETIC_FLAG) != 0 &&
            candidate.returnTypeName == BOOLEAN &&
            candidate.paramTypeNames == listOf(ownerName, VIEW, BOOLEAN, BOOLEAN, INT, INT, "java.lang.Object") &&
            candidate.invokes.any { invoked -> invoked.descriptor == attach.descriptor }

    /** 实例 attach 只接受已核对的 View+布尔(+背景色) 形态；新版静态桥接受 owner+View+Z+I+I。 */
    private fun isPlatformAttach(method: MethodData): Boolean {
        if (method.returnTypeName != BOOLEAN || BLUR_APPLY_MARK !in method.usingStrings) return false
        val ownerName = method.className
        return if (Modifier.isStatic(method.modifiers)) {
            method.paramTypeNames == listOf(ownerName, VIEW, BOOLEAN, INT, INT) ||
                method.paramTypeNames == listOf(ownerName, VIEW, BOOLEAN, BOOLEAN, INT, INT, "java.lang.Object")
        } else {
            method.paramTypeNames in PLATFORM_ATTACH_SIGNATURES
        }
    }

    private fun ensureActive() {
        if (Thread.currentThread().isInterrupted) throw InterruptedIOException(CANCELLED)
    }

    /** 已校准过的四个描述符；顺序与写入缓存的顺序一致。 */
    private class Orientation(
        val resource: String,
        val landscape: String,
        val portrait: String,
        val hover: String,
        val panelGap: String,
    )

    private fun List<MethodData>.unique(code: String): MethodData =
        singleOrNull() ?: throw NoSuchMethodException("SIDEBAR_DEX_${code}_NOT_UNIQUE: candidates=$size")
}

/**
 * 侧边栏符号表缓存。
 *
 * 缓存里存的是 DexKit 成员描述符；读回来之前必须逐项校验，否则格式错误会在
 * DexKit 解析阶段变成 Error。键集合也按 kind 精确匹配：多一个少一个都当损坏。
 */
internal object SidebarSymbolCache {
    private const val MAX_BYTES = 16_384L
    private const val IDENTITY_KEY = "identity"
    private const val SHADOW_KIND = "shadowKind"
    private const val BLUR_KIND = "blurKind"

    private val alwaysKeys =
        setOf("resource", "landscape", "portrait", "hover", "panelGap", "unit", SHADOW_KIND, BLUR_KIND)

    /** kind → 该 kind 额外要求的键；表里没有的 kind 一律视为损坏。 */
    private val shadowVariants =
        mapOf(
            "available" to setOf("shadowSetup", "shadowUpdate"),
            "unavailable" to emptySet(),
        )
    private val blurVariants =
        mapOf(
            "platform" to setOf("blurAttach", "blurUpdate", "blurClose"),
            "platform-default" to setOf("blurAttach", "blurUpdate", "blurClose"),
            "unavailable" to emptySet(),
        )

    /** 只有这两个键指向字段，其余都是方法。 */
    private val fieldKeys = setOf("resource", "unit")

    private const val OBJECT_TYPE = "L[A-Za-z0-9_/$]+;"
    private const val TYPE = "\\[*(?:[ZBCSIJFD]|$OBJECT_TYPE)"
    private val fieldFormat = Regex("$OBJECT_TYPE->[A-Za-z0-9_$]+:$TYPE")
    private val methodFormat = Regex("$OBJECT_TYPE->[A-Za-z0-9_$]+\\((?:$TYPE)*\\)(?:V|$TYPE)")

    fun read(file: File, identity: String): Map<String, String>? {
        if (!file.isFile || file.length() > MAX_BYTES) return null
        val properties = Properties()
        try {
            file.inputStream().use(properties::load)
        } catch (_: IllegalArgumentException) {
            return null
        }
        if (properties.remove(IDENTITY_KEY) != identity) return null
        val symbols = properties.stringPropertyNames().associateWith(properties::getProperty)
        val expected = requiredKeys(symbols) ?: return null
        if (symbols.keys != expected) return null
        val valid = symbols.all { (key, value) -> isKindKey(key) || matchesFormat(key, value) }
        return if (valid) symbols else null
    }

    fun write(file: File, identity: String, symbols: Map<String, String>) {
        val directory = checkNotNull(file.parentFile)
        if (!directory.isDirectory && !directory.mkdirs()) {
            throw IOException("SIDEBAR_CACHE_DIRECTORY_FAILED")
        }
        val temporary = File.createTempFile("sidebar-", ".tmp", directory)
        try {
            val properties = Properties()
            properties.putAll(symbols)
            properties.setProperty(IDENTITY_KEY, identity)
            temporary.outputStream().use { properties.store(it, null) }
            if (!temporary.renameTo(file)) throw IOException("SIDEBAR_CACHE_RENAME_FAILED")
        } finally {
            if (temporary.exists() && !temporary.delete()) {
                throw IOException("SIDEBAR_CACHE_CLEANUP_FAILED")
            }
        }
    }

    private fun requiredKeys(symbols: Map<String, String>): Set<String>? {
        val shadow = shadowVariants[symbols[SHADOW_KIND]] ?: return null
        val blur = blurVariants[symbols[BLUR_KIND]] ?: return null
        return alwaysKeys + shadow + blur
    }

    private fun isKindKey(key: String): Boolean = key == SHADOW_KIND || key == BLUR_KIND

    private fun matchesFormat(key: String, value: String): Boolean =
        (if (key in fieldKeys) fieldFormat else methodFormat).matches(value)
}

/**
 * 菜单里的固定项顺序 = 用户在设置页拖出来的顺序，不做任何重排。
 *
 * 工具与快捷方式不占用应用名额，因此这里做过一次「工具垫底」的稳定排序；
 * 代价是工具的顺序被永久钉死——设置页能拖，菜单不跟随（表现：小布识屏、截屏
 * 一直压在最后）。顺序应当只有一处来源，就是 pinnedTargets 本身。
 */
private fun radialPinOrder(targets: List<PinnedTarget>): List<PinnedTarget> = targets

internal data class RadialEntry(
    val target: PinnedTarget,
    val label: String,
    val icon: Bitmap,
    val badge: Bitmap? = null,
    val badgeLeftOffsetFraction: Float = 0f,
    /**
     * 可见内容直径占外框的比例（1 = 满幅）。
     *
     * 第三方主题图标常带透明内边距，同一个外框直径画出来会比系统图标小一圈；
     * 菜单里没有对应图标的「更多」圆盘要靠这个值缩到同样的视觉直径。
     */
    val iconContentRatio: Float = 1f,
)

internal data class AppCatalogSnapshot(
    val radialApps: List<RadialEntry> = emptyList(),
    /** 第二组固定项解析出的条目；与 [radialApps] 独立，左右两侧各取一组。 */
    val alternateRadialApps: List<RadialEntry> = emptyList(),
    val panelApps: List<RadialEntry> = emptyList(),
    val settings: ModuleSettingsSnapshot = ModuleSettingsSnapshot(),
) {
    /**
     * 目录是否需要重算。
     *
     * 菜单条目数由固定项决定（没有上限设置），因此只需比对固定项本身。
     */
    fun matches(settings: ModuleSettingsSnapshot): Boolean =
        this.settings.pinsSaved == settings.pinsSaved &&
            this.settings.pinnedTargets == settings.pinnedTargets &&
            this.settings.alternatePinnedTargets == settings.alternatePinnedTargets &&
            this.settings.panelHiddenPackages == settings.panelHiddenPackages

    /** 换成「某一侧实际要画的那一组」：菜单视图只认 [radialApps]，不需要知道分组。 */
    fun forGroup(group: RadialGroup): AppCatalogSnapshot = when (group) {
        RadialGroup.Alternate -> copy(radialApps = alternateRadialApps)
        else -> this
    }
}

/** 目录查询只在后台线程跑；产出的 Bitmap 与列表发布后仅由手势热路径只读访问。 */
internal class ColorOsAppCatalog(
    private val context: Context,
    private val workExecutor: Executor,
    logSink: (Int, String, Throwable?) -> Unit,
    private val onSnapshot: (AppCatalogSnapshot) -> Unit,
) {
    private val iconPainter = ColorOsRadialIconRenderer(context.resources, logSink)

    private val snapshotVersion = AtomicLong()

    /**
     * 最终图标（塑形 + 裁圆后的位图）按目标缓存。
     *
     * 最近任务变化会触发目录重建，而图标本身不受影响；不缓存时每次重建都要
     * 重新 getIcon/toBitmap/塑形/裁圆，正是呼出菜单时卡顿的来源。
     */
    private var contentSnapshot: CatalogContent? = null // 目录线程独占。

    private val shapedIcons = java.util.WeakHashMap<PinnedTarget, Bitmap>()

    @Volatile private var sidebarEntries: List<SelectableEntry> = emptyList()

    /** 侧边栏目录版本：内容一变就 +1，用来让目录缓存失效。 */
    @Volatile private var sidebarRevision = 0L


    fun updateSidebarEntries(entries: List<SelectableEntry>, settings: ModuleSettingsSnapshot) {
        // 侧边栏目录暂时不可用时不要用空表覆盖：固定位的工具/快捷项解析不到就会被最近应用顶替，
        // 用户会看到「快捷项变成空格」。保留上一次成功的目录，等恢复后自然替换。
        if (entries.isEmpty()) {
            io.github.hoerire.free.log.ModuleLog.debug(io.github.hoerire.free.log.ModuleLog.TAG) {
                "SIDEBAR_ENTRIES_EMPTY_KEPT_CACHED_" + sidebarEntries.size
            }
            return
        }
        val next = entries.toList()
        // 侧边栏会频繁推送同一份目录，内容没变就不重建。
        if (next == sidebarEntries) return
        sidebarEntries = next
        // 目录变了必须让缓存失效，否则复用旧快照，菜单里的快捷项会「消失」。
        sidebarRevision++
        refresh(settings)
    }

    fun refresh(
        settings: ModuleSettingsSnapshot,
        reloadApps: Boolean = true,
        /** 按最新「最近任务」重排：只在打开「更多」面板时用，呼出菜单不付这个代价。 */
        forceRecentOrder: Boolean = false,
    ) {
        if (reloadApps) snapshotVersion.incrementAndGet()
        workExecutor.execute {
            val revision = snapshotVersion.get()
            val cached = contentSnapshot
            // 最近任务会随时变化；「更多」面板每次打开都要反映最新结果，所以它必须参与缓存判定。
            val recentComponents = recentComponents()
            val recentKey = recentComponents.map { it.flattenToString() }
            val content =
                if (cached != null && cached.revision == revision &&
                    cached.sidebarRevision == sidebarRevision &&
                    cached.settings.pinsSaved == settings.pinsSaved &&
                    cached.settings.pinnedTargets == settings.pinnedTargets &&
                    cached.settings.alternatePinnedTargets == settings.alternatePinnedTargets &&
                    cached.settings.panelHiddenPackages == settings.panelHiddenPackages &&
                    // 只有显式要求（打开「更多」面板）时才按最近任务重建。
                    (!forceRecentOrder || cached.recentKey == recentKey)
                ) {
                    cached
                } else {
                    loadContent(settings, revision, recentKey, recentComponents) ?: return@execute
                }
            contentSnapshot = content
            val shape: (List<RadialEntry>) -> List<RadialEntry> = { entries ->
                entries.map { entry ->
                    val cachedIcon = shapedIcons[entry.target]
                    if (cachedIcon != null) {
                        entry.copy(
                            icon = cachedIcon,
                            iconContentRatio = IconContentMetrics.contentDiameterRatio(cachedIcon),
                        )
                    } else {
                        val drawable = content.radialSources[entry.target]
                        val base = if (drawable == null) {
                            entry.icon
                        } else {
                            try {
                                iconPainter.shapedIcon(drawable).toBitmap()
                            } catch (_: RuntimeException) {
                                entry.icon
                            }
                        }
                        // 菜单里的图标统一裁成圆：绘制期裁切对满底位图不生效，因此在生成阶段一次成圆。
                        val icon = IconContentMetrics.circular(base)
                        shapedIcons[entry.target] = icon
                        entry.copy(
                            icon = icon,
                            // 量一次「图形占外框多大」，绘制侧据此把「更多」圆盘缩到同一视觉直径。
                            iconContentRatio = IconContentMetrics.contentDiameterRatio(icon),
                        )
                    }
                }
            }
            val shapedRadial = shape(content.radialApps)
            val shapedAlternate = shape(content.alternateRadialApps)
            (shapedRadial + shapedAlternate).forEach { entry ->
                entry.icon.prepareToDraw()
                entry.badge?.prepareToDraw()
            }
            if (revision == snapshotVersion.get()) {
                onSnapshot(
                    AppCatalogSnapshot(
                        radialApps = shapedRadial,
                        alternateRadialApps = shapedAlternate,
                        panelApps = content.panelApps,
                        settings = settings,
                    ),
                )
            }
        }
    }

    private fun loadContent(
        settings: ModuleSettingsSnapshot,
        revision: Long,
        recentKey: List<String>,
        recentComponents: List<ComponentName>,
    ): CatalogContent? {
        val manager = context.getSystemService(LauncherApps::class.java) ?: return null
        val activities = manager.getActivityList(null, Process.myUserHandle())
        val entries =
            activities
                .asSequence()
                .filterNot { info -> info.componentName.packageName == MODULE_PACKAGE }
                .mapNotNull(::toEntry)
                .distinctBy(RadialEntry::target)
                .toList()
        val sidebar = sidebarEntries
        val nativeEntries = sidebar.map {
            RadialEntry(it.pinned, it.title, it.glyph, it.overlay, it.overlay?.leftOffsetFraction() ?: 0f)
        }
        val byComponent = (entries + nativeEntries).associateBy(RadialEntry::target)
        val recents =
            recentComponents
                .map { it.toTarget() }
                .mapNotNull(byComponent::get)
                .distinctBy(RadialEntry::target)
        val collator = Collator.getInstance(Locale.getDefault())
        val alphabetical =
            entries.sortedWith { first, second ->
                collator.compare(first.label, second.label)
            }
        val radial =
            AppSelectionPolicy.radialItems(
                availablePins = radialPinOrder(settings.pinnedTargets).mapNotNull(byComponent::get),
                identity = RadialEntry::target,
                limit = ModulePreferences.MAX_PINNED_APPS,
            )
        // 第二组与第一组各自独立解析，顺序同样只取用户在设置页拖出来的顺序。
        val alternate =
            AppSelectionPolicy.radialItems(
                availablePins =
                    radialPinOrder(settings.alternatePinnedTargets).mapNotNull(byComponent::get),
                identity = RadialEntry::target,
                limit = ModulePreferences.MAX_PINNED_APPS,
            )
        // 「更多」面板不重复出现已经在任一组菜单里的条目。
        val excluded = (radial + alternate).mapTo(HashSet(), RadialEntry::target)
        val panel =
            AppSelectionPolicy.panelItems(
                recent = recents,
                all = alphabetical,
                excluded = excluded,
                identity = RadialEntry::target,
            ).filterNot { entry ->
                // 面板过滤对自绘兜底面板同样生效；系统原生数据源在侧边栏进程里按同一名单过滤。
                PanelListPolicy.isHidden(panelPackageName(entry.target), settings.panelHiddenPackages)
            }
        val activityByComponent = activities.associateBy { it.componentName.toTarget() }
        // 分身和主应用共用一个图标资源；包里只有单个入口时直接复用主用户的自适应图标，塑形方式与普通应用一致。
        val clones = sidebar
            .asSequence()
            .filter { (it.pinned as? PinnedTarget.Sidebar)?.kind == PinnedTarget.Kind.CloneApp }
            .mapNotNull { entry -> cloneSource(entry, activities) }
            .toMap()
        val sources = (radial + alternate).mapNotNull { entry ->
            val info = activityByComponent[entry.target] ?: clones[entry.target]
            if (info == null) return@mapNotNull entry.target to entry.icon.toDrawable(context.resources)
            try {
                entry.target to info.getIcon(context.resources.displayMetrics.densityDpi)
            } catch (_: RuntimeException) {
                null
            }
        }.toMap()
        panel.forEach { it.icon.prepareToDraw() }
        return CatalogContent(
            revision = revision,
            settings = settings,
            radialApps = radial,
            alternateRadialApps = alternate,
            panelApps = panel,
            radialSources = sources,
            recentKey = recentKey,
            sidebarRevision = sidebarRevision,
        )
    }

    private data class CatalogContent(
        val revision: Long,
        val settings: ModuleSettingsSnapshot,
        val radialApps: List<RadialEntry>,
        val alternateRadialApps: List<RadialEntry>,
        val panelApps: List<RadialEntry>,
        val radialSources: Map<PinnedTarget, Drawable>,
        /** 生成这份目录时用到的最近任务序列；不一致就说明「最近应用」需要重排。 */
        val recentKey: List<String> = emptyList(),
        /** 生成这份目录时的侧边栏目录版本；不一致必须重建，否则快捷项会丢。 */
        val sidebarRevision: Long = 0L,
    )

    /** 在目录工作线程量可见范围；左侧只做角标平移，数字本身不能被镜像翻转。 */
    private fun Bitmap.leftOffsetFraction(): Float {
        val pixels = IntArray(width * height)
        getPixels(pixels, 0, width, 0, 0, width, height)
        var minX = width
        var maxX = -1
        for ((index, pixel) in pixels.withIndex()) {
            if (pixel ushr 24 == 0) continue
            val x = index % width
            if (x < minX) minX = x
            if (x > maxX) maxX = x
        }
        if (maxX < minX) return 0f
        val right = maxX + 1
        return (width - (minX + right)).toFloat() / width
    }

    /** 分身包在列表里只有单个入口时，给出该入口的图标来源。 */
    private fun cloneSource(
        entry: SelectableEntry,
        activities: List<LauncherActivityInfo>,
    ): Pair<PinnedTarget, LauncherActivityInfo>? =
        activities.singleOrNull { it.componentName.packageName == entry.pkg }
            ?.let { entry.pinned to it }

    private fun ComponentName.toTarget() = PinnedTarget.App(packageName, className)

    /** 面板条目用于「面板过滤」匹配的包名；工具 alias 不是包名，不参与过滤。 */
    private fun panelPackageName(target: PinnedTarget): String? =
        when (target) {
            is PinnedTarget.App -> target.packageName
            is PinnedTarget.Sidebar ->
                target.alias.substringBefore('#').takeIf { it.contains('.') }
        }

    private fun recentComponents(): List<ComponentName> {
        val activityManager = context.getSystemService(ActivityManager::class.java) ?: return emptyList()
        return try {
            @Suppress("DEPRECATION")
            activityManager.getRecentTasks(RECENT_LIMIT, ActivityManager.RECENT_WITH_EXCLUDED)
                .mapNotNull { task -> task.origActivity ?: task.baseIntent.component }
                .filterNot { component -> component.packageName == context.packageName }
        } catch (_: SecurityException) {
            emptyList()
        } catch (_: RuntimeException) {
            emptyList()
        }
    }

    private fun toEntry(info: LauncherActivityInfo): RadialEntry? = runCatching {
        val component = info.componentName
        RadialEntry(
            label = info.label?.toString()?.trim().orEmpty().ifEmpty { component.packageName },
            icon = info.getIcon(context.resources.displayMetrics.densityDpi).toBitmap(),
            target = component.toTarget(),
        )
    }.getOrNull()

    private fun Drawable.toBitmap(): Bitmap {
        val largeIconSize = context.getSystemService(ActivityManager::class.java)?.launcherLargeIconSize ?: 0
        val edge = when {
            largeIconSize > 0 -> largeIconSize
            else -> maxOf(intrinsicWidth, intrinsicHeight, 1)
        }.coerceAtLeast(1)
        if (this is BitmapDrawable && bitmap != null) {
            val source = bitmap
            if (source.width == edge && source.height == edge) return source
            return Bitmap.createScaledBitmap(source, edge, edge, true)
        }
        val result = createBitmap(edge, edge, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(result)
        setBounds(0, 0, canvas.width, canvas.height)
        draw(canvas)
        return result
    }

    private companion object {
        const val RECENT_LIMIT = 48
        const val MODULE_PACKAGE = KnownPackages.MODULE
    }
}

/**
 * 菜单用的侧边栏目录：**本进程直读**，没有广播、没有 system_server 转发、没有 bindService。
 *
 * 不走跨进程代理（广播 → system_server → 绑侧边栏 :ui → 回调）：部分机型上这条路的绑定
 * 必失败且不可自愈。system_server 自己打开侧边栏 APK 读同一份工具表（见 [SidebarLocalTools]），
 * 执行也在本进程完成——各进程各读各的，不存在跨进程通道。
 */
internal class ColorOsEntryCatalog(
    private val context: Context,
    private val handler: Handler,
    private val log: (Int, String, Throwable?) -> Unit,
    private val onCatalog: (List<SelectableEntry>) -> Unit,
) {
    private val local = SidebarLocalTools(context)
    private val worker = ThreadPoolExecutor(1, 1, 10, TimeUnit.SECONDS, ArrayBlockingQueue(4),
        { task -> Thread(task, "Free-LocalCatalog") }, ThreadPoolExecutor.AbortPolicy()).apply { allowCoreThreadTimeOut(true) }
    private val callbacks = mutableListOf<(List<SelectableEntry>?) -> Unit>()
    private var refreshing = false
    private var lastRequestAt = -1_000L

    fun start() = refresh()

    fun refresh(onComplete: ((List<SelectableEntry>?) -> Unit)? = null) {
        if (onComplete != null) callbacks += onComplete
        if (refreshing) return
        val timestamp = SystemClock.uptimeMillis()
        if (timestamp - lastRequestAt < 500L) return
        lastRequestAt = timestamp
        refreshing = true
        worker.execute {
            val entries = try {
                (local.load() + cloneEntries())
                    .map { entry -> entry.copy(pinned = canonicalTarget(entry.pinned)) }
                    .distinctBy { it.pinned }
            } catch (caught: Throwable) {
                log(Log.WARN, "ENTRY_CATALOG_LOCAL_FAILED", caught)
                emptyList()
            }
            handler.post {
                refreshing = false
                when {
                    entries.isEmpty() -> log(
                        Log.WARN,
                        "ENTRY_CATALOG_LOCAL_EMPTY_" + (local.lastError ?: "UNKNOWN"),
                        null,
                    )

                    else -> onCatalog(entries)
                }
                val done = callbacks.toList()
                callbacks.clear()
                done.forEach { it(entries.ifEmpty { null }) }
            }
        }
    }

    /**
     * 在本进程执行工具。`beforeLaunch` 是调用方要求的时机校验（浮层已消失、手势环境允许等），
     * 校验通过后才真正调用原生 `handle()`。
     */
    fun launch(target: PinnedTarget.Sidebar, beforeLaunch: () -> Boolean) {
        debug("ENTRY_CATALOG_LAUNCH_" + target.kind.name + "_" + target.alias)
        if (target.kind == PinnedTarget.Kind.CloneApp) {
            launchClone(target, beforeLaunch)
            return
        }
        // 所有工具（Activity / 前台服务 / 普通服务）都走原厂 handle()：
        // 其中的启动调用由 ToolLaunchSystemServerHook / SidebarAppPlatformHook 统一截获，
        // 补全冷启动契约后从 system_server 代发，不按 alias 维护特例。
        awaitGuard(target, beforeLaunch, GUARD_ATTEMPTS)
    }

    /**
     * 等时机：浮层要等 `removeViewImmediate` 之后才会真正消失，立刻判定必然失败。
     *
     * 这里显式重试；窗口内一直不满足才放弃。
     */
    private fun awaitGuard(target: PinnedTarget.Sidebar, beforeLaunch: () -> Boolean, remaining: Int) {
        val first = remaining == GUARD_ATTEMPTS
        handler.postDelayed({
            val allowed = try {
                beforeLaunch()
            } catch (caught: RuntimeException) {
                log(Log.WARN, "ENTRY_LAUNCH_GUARD_FAILED_" + target.alias, caught)
                false
            }
            if (allowed) {
                debug("ENTRY_GUARD_PASS_" + target.alias + "_try" + (GUARD_ATTEMPTS - remaining + 1))
                worker.execute {
                    debug("ENTRY_HANDLE_BEGIN_" + target.alias)
                    val launched = local.launch(target.alias) { true }
                    if (launched) {
                        debug("ENTRY_HANDLE_OK_" + target.alias)
                    } else {
                        log(
                            Log.WARN,
                            "ENTRY_HANDLE_FAILED_" + target.alias +
                                "_localErr" + (local.lastError ?: "none"),
                            null,
                        )
                    }
                }
            } else if (remaining > 1) {
                awaitGuard(target, beforeLaunch, remaining - 1)
            } else {
                log(Log.WARN, "ENTRY_LAUNCH_GUARD_BLOCKED_" + target.alias, null)
            }
        }, if (first) 0L else GUARD_RETRY_MS)
    }

    fun invalidate() {
        local.invalidate()
    }

    /**
     * 分身条目：system_server 自己持有 `INTERACT_ACROSS_USERS`，可以直接扫其他用户，
     * 不经过侧边栏、也不经过模块应用。
     *
     * 别名与 App 侧保持一致（`包名#用户id`），否则固定项在这里匹配不上。
     */
    private fun cloneEntries(): List<SelectableEntry> {
        val scanned = runCatching {
            CloneCatalogScanner(context) { code, throwable -> log(Log.WARN, code, throwable) }.scan()
        }.getOrElse {
            log(Log.WARN, "ENTRY_CATALOG_CLONE_FAILED", it)
            emptyList()
        }
        if (scanned.isEmpty()) return emptyList()
        val size = SidebarEntryProtocol.ICON_SIZE
        return scanned.mapNotNull { clone ->
            val icon = clone.icon ?: runCatching {
                context.packageManager.getApplicationIcon(clone.packageName).toBitmap(size, size)
            }.getOrElse { context.packageManager.defaultActivityIcon.toBitmap(size, size) }
            SelectableEntry(
                pinned = PinnedTarget.Sidebar(
                    PinnedTarget.Kind.CloneApp,
                    clone.packageName + "#" + clone.userId,
                    clone.userId,
                ),
                title = clone.label.take(160),
                pkg = clone.packageName.take(256),
                glyph = icon,
                overlay = io.github.hoerire.free.apps.repository.CloneBadges.of(context, clone.userId),
            )
        }
    }

    /**
     * 分身：按包名在指定用户里拉起启动入口。
     *
     * 不在别名里写死 Activity：同一个包在不同用户下解析到的入口可能不同，
     * 这里让 `startActivityAsUser` 在目标用户里解析（ACTION_MAIN + LAUNCHER + 包名）。
     *
     * 分身用户的存储没挂载时，框架会抛 `SecurityException: MultiApp external storage is
     * not ready`。这时先用 `startUserInBackground` 把用户拉起来再重试一次。
     */
    private fun launchClone(target: PinnedTarget.Sidebar, beforeLaunch: () -> Boolean) {
        handler.post {
            if (!beforeLaunch()) return@post
            val alias = target.alias
            val separator = alias.indexOf('#')
            if (separator <= 0) {
                log(Log.WARN, "ENTRY_LAUNCH_CLONE_BAD_ALIAS", null)
                return@post
            }
            val packageName = alias.substring(0, separator)
            // 旧固定项可能只有别名里的 userId：解析不到目标用户时放弃，绝不回退主用户启动。
            val userId = cloneUserId(target)
            if (userId == 0) {
                log(Log.WARN, "ENTRY_LAUNCH_CLONE_BAD_USER_" + alias, null)
                return@post
            }
            debug("ENTRY_CLONE_BEGIN_" + alias + "_u" + userId)
            val user = UserHandle.getUserHandleForUid(userId * USER_OFFSET)
            startClone(userId, packageName, user, 0)
        }
    }

    /** 分身 target 统一为 `pkg#userId` + userId；其他类别原样返回。 */
    private fun canonicalTarget(target: PinnedTarget): PinnedTarget {
        if (target !is PinnedTarget.Sidebar || target.kind != PinnedTarget.Kind.CloneApp) return target
        val pkg = target.alias.substringBefore('#')
        val userId = cloneUserId(target)
        return if (pkg.isEmpty() || userId == 0) {
            target
        } else {
            target.copy(alias = pkg + "#" + userId, userId = userId)
        }
    }

    /** 分身用户 id：优先 target.userId，旧数据从 alias 末段（`pkg#userId` / `pkg#activity#userId`）解析。 */
    private fun cloneUserId(target: PinnedTarget.Sidebar): Int =
        target.userId.takeIf { it in 1..MAX_USER_ID }
            ?: target.alias.substringAfterLast('#').toIntOrNull()?.takeIf { it in 1..MAX_USER_ID }
            ?: 0

    private fun startClone(userId: Int, packageName: String, user: UserHandle, attempt: Int) {
        // 只给包名时，ColorOS 的 MultiApp 服务会把意图改写回 u0（日志里 START ... u=0），
        // 结果就是"点了没反应"。这里先按目标用户解析出明确组件，让它没有改写余地。
        val component = resolveCloneComponent(packageName, user)
        val intent = Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER)
            .setPackage(packageName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        if (component != null) intent.component = component
        debug(
            "ENTRY_CLONE_INTENT_u" + userId + "_" + (component?.flattenToShortString() ?: "no_component")
        )
        try {
            // 小窗优先走厂商 zoom 入口（它的第四个参数就是目标用户，正好给分身用）；
            // 不可用时再退回带 zoom extras 的普通启动。
            if (startZoomWindow(intent, userId)) {
                debug("ENTRY_LAUNCH_CLONE_ZOOM_" + packageName + "_u" + userId)
                return
            }
            val userStart = Context::class.java.getMethod(
                "startActivityAsUser",
                Intent::class.java,
                Bundle::class.java,
                UserHandle::class.java,
            )
            userStart.invoke(context, intent, zoomOptions(), user)
            debug("ENTRY_LAUNCH_CLONE_" + packageName + "_u" + userId)
        } catch (caught: Throwable) {
            val cause = causeOf(caught)
            if (attempt == 0) {
                log(Log.WARN, "ENTRY_CLONE_RETRY_START_USER_u" + userId + "_" + cause, null)
                ensureUserStarted(user)
                handler.postDelayed({ startClone(userId, packageName, user, attempt + 1) }, CLONE_USER_RETRY_MS)
            } else {
                log(Log.WARN, "ENTRY_LAUNCH_CLONE_FAILED_" + cause, null)
            }
        }
    }

    /** 小窗启动参数，逐项对齐原生侧边栏（不传 windowingMode，见 ColorOsFreeformLauncher）。 */
    private fun zoomOptions(): Bundle = Bundle().apply {
        runCatching { ActivityOptions.makeBasic().toBundle() }.getOrNull()?.let(::putAll)
        putInt(OplusZoomWindow.EXTRA_ZOOM_LAUNCH_FLAGS, 0)
        putInt(OplusZoomWindow.EXTRA_LAUNCH_DISPLAY_ID, 0)
        putInt(OplusZoomWindow.EXTRA_SPLASH_SCREEN_STYLE, 1)
        putInt(OplusZoomWindow.EXTRA_WINDOW_MODE, OplusZoomWindow.WINDOW_MODE_ZOOM)
    }

    /**
     * 厂商平台服务入口：`startZoomWindow(Intent, Bundle, userId, callingPackage)`，返回码 <0 即失败。
     * 这是 ColorOS 框架服务 API（不在 SmartSideBar APK dex 内），作为平台契约保留。
     */
    private fun startZoomWindow(intent: Intent, userId: Int): Boolean =
        runCatching {
            OplusZoomWindow.start(intent, zoomOptions(), userId, context.packageName)
        }.getOrDefault(false)

    /** 按目标用户解析启动组件；取不到时退回「只给包名」。 */
    private fun resolveCloneComponent(packageName: String, user: UserHandle): ComponentName? =
        runCatching {
            context.getSystemService(LauncherApps::class.java)
                ?.getActivityList(packageName, user)
                ?.firstOrNull()?.componentName
        }.getOrNull()

    private fun ensureUserStarted(user: UserHandle) {
        runCatching {
            val service = Class.forName("android.app.ActivityManager").getMethod("getService").invoke(null)
                ?: return@runCatching
            service.javaClass
                .getMethod("startUserInBackground", UserHandle::class.java)
                .invoke(service, user)
            debug("ENTRY_CLONE_USER_STARTED")
        }.onFailure { log(Log.WARN, "ENTRY_CLONE_USER_START_FAILED", it) }
    }

    /** 成功路径/细节诊断：只在「诊断模式」打开时输出，避免每次点击刷 WARN。 */
    private fun debug(code: String) {
        if (io.github.hoerire.free.log.VerboseLog.enabled) log(Log.DEBUG, code, null)
    }

    private fun causeOf(throwable: Throwable): Throwable =
        if (throwable is java.lang.reflect.InvocationTargetException) {
            throwable.targetException ?: throwable
        } else throwable

    private companion object {
        const val USER_OFFSET = 100_000
        const val MAX_USER_ID = 21_474

        /** 时机重试：约 400ms 窗口，足够浮层消失。 */
        const val GUARD_ATTEMPTS = 14
        const val GUARD_RETRY_MS = 30L

        /** 拉起分身用户后等存储就绪再重试。 */
        const val CLONE_USER_RETRY_MS = 1_200L
    }
}

/**
 * 目录共享常量。
 *
 * 这里原本是「广播 + Messenger + 绑定」那套跨进程协议的常量表；目录读取改成
 * 各进程自己直读侧边栏 APK 之后，只留下跨包引用得到的那几个值。
 */
internal object SidebarEntryProtocol {
    const val MODULE_PACKAGE = KnownPackages.MODULE
    const val ICON_SIZE = 96
}

/**
 * 模块与侧边栏进程之间的消息协议。
 *
 * 只允许出现框架类型（字符串/数字/Bundle）：系统视图、配置快照、应用列表一律不进协议。
 * 交易码与 Bundle 键是跨进程契约，数值写死，改动等于不兼容。
 */
internal object SidebarProtocol {
    const val VERSION: Int = 1
    const val DESCRIPTOR: String = "android.os.IMessenger"

    /** 模块 → 侧边栏：准备、打开、确认、取消。 */
    const val PREPARE: Int = 1
    const val OPEN: Int = 2
    const val CONFIRM: Int = 3
    const val CANCEL: Int = 4

    /** 侧边栏 → 模块：就绪、已显示、已提交、已清理、已中止、退场开始、隐藏背景、背景已隐藏。 */
    const val READY: Int = 10
    const val SHOWN: Int = 11
    const val COMMITTED: Int = 12
    const val CLEANED: Int = 13
    const val ABORTED: Int = 14
    const val EXIT_STARTED: Int = 15
    const val HIDE_BACKDROP: Int = 16
    const val BACKDROP_HIDDEN: Int = 17

    /** Bundle 键：请求 id、截止时刻（uptime 毫秒）、目标进程 uid。 */
    const val REQUEST_ID: String = "request_id"
    const val DEADLINE: String = "deadline_uptime"
    const val TARGET_UID: String = "target_uid"

    // 原生常驻端自己允许绑定等待 5 秒，这里再加框架加载与桥接握手的余量。
    const val PREPARE_TIMEOUT_MS: Long = 7_000L
    const val OPEN_TIMEOUT_MS: Long = 3_000L
    const val CLEANUP_TIMEOUT_MS: Long = 1_500L

    const val ACTION_USER_SWITCHED: String = "android.intent.action.USER_SWITCHED"

    /** UUID 的规范写法固定 36 位。 */
    private const val REQUEST_ID_LENGTH = 36

    /** 只认目标 uid 发来的、版本匹配的消息；负的期望 uid 表示还没拿到目标进程。 */
    fun isTrustedPeer(sendingUid: Int, expectedUid: Int, version: Int): Boolean {
        if (expectedUid < 0) return false
        if (sendingUid != expectedUid) return false
        return version == VERSION
    }

    /** UUID 必须是规范写法；非规范拼接、大小写变体、长度不对的一律拒绝。 */
    fun isValidRequestId(id: String): Boolean {
        if (id.length != REQUEST_ID_LENGTH) return false
        val parsed =
            try {
                UUID.fromString(id)
            } catch (malformed: IllegalArgumentException) {
                return false
            }
        return parsed.toString() == id
    }

    /** 截止时刻必须是未来、且离当前不超过 [maximumLifetime]；clock 无效时一律不认。 */
    fun isValidDeadline(deadline: Long, now: Long, maximumLifetime: Long): Boolean {
        if (now < 0) return false
        if (deadline <= now) return false
        return deadline - now <= maximumLifetime
    }

    fun message(
        what: Int,
        id: String,
        deadline: Long,
        targetUid: Int,
        replyTo: Messenger? = null,
    ): Message {
        val envelope = Bundle(3)
        envelope.putString(REQUEST_ID, id)
        envelope.putLong(DEADLINE, deadline)
        envelope.putInt(TARGET_UID, targetUid)
        val outbound = Message.obtain()
        outbound.what = what
        outbound.arg1 = VERSION
        outbound.replyTo = replyTo
        outbound.data = envelope
        return outbound
    }
}

/**
 * 工具区统一启动器（system_server 进程）。
 *
 * 所有入口（原生更多面板、模块面板、自绘兜底、底角菜单，以及侧边栏进程转发来的请求）
 * 最终都汇到这里：先按 [ToolLaunchPolicy] 补丁、盖启动 token，再从 system_server 发起；
 * 失败时依次尝试纠正目标应用的 RUN_ANY_IN_BACKGROUND 与交给 SystemUI 代发。
 *
 * 调用方在收到 false 时继续走原厂逻辑（安全回退）。
 */
internal object ToolLaunchDispatcher {
    private const val TAG = ModuleLog.TAG
    private const val SYSTEM_UI_PACKAGE = KnownPackages.SYSTEM_UI

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var sidebarPackageContext: Context? = null

    @Volatile
    private var launchToken: String = ""

    private val dispatching = ThreadLocal.withInitial { false }

    fun start(context: Context) {
        appContext = context
        // 只借包名/归属启动 Activity，不加载侧边栏代码（避免二次类加载器复制静态单例）。
        sidebarPackageContext = runCatching {
            context.createPackageContext(ToolLaunchPolicy.SIDEBAR_PACKAGE, 0)
        }.getOrNull()
        launchToken = UUID.randomUUID().toString()
        ModuleLog.debug(TAG) {
            "TOOL_LAUNCH_DISPATCHER_READY_pkgCtx=" + (sidebarPackageContext != null)
        }
    }

    fun isReady(): Boolean = appContext != null

    fun currentToken(): String = launchToken

    fun isDispatching(): Boolean = dispatching.get() == true

    /** 供 system_server 里的平台小窗入口给 Intent 盖 token / 补来源用。 */
    fun stampIntent(kind: ToolLaunchPolicy.Kind, intent: Intent): Boolean {
        if (!isReady()) return false
        val facts = ToolLaunchRelay.facts(intent, kind)
        if (!ToolLaunchPolicy.shouldCapture(facts)) return false
        val patch = ToolLaunchPolicy.coldPatch(facts).toMutableMap()
        if (launchToken.isNotEmpty()) patch[ToolLaunchPolicy.EXTRA_TOKEN] = launchToken
        ToolLaunchRelay.applyPatch(intent, patch)
        return true
    }

    fun dispatch(kind: ToolLaunchPolicy.Kind, source: Intent): Boolean {
        val context = appContext ?: return false
        val facts = ToolLaunchRelay.facts(source, kind)
        if (!ToolLaunchPolicy.shouldCapture(facts)) {
            ModuleLog.debug(TAG) {
                "TOOL_LAUNCH_SKIP_" + kind.wire + "_" + label(facts)
            }
            return false
        }
        val code = label(facts)
        val patched = Intent(source)
        val patch = ToolLaunchPolicy.coldPatch(facts).toMutableMap()
        if (launchToken.isNotEmpty()) patch[ToolLaunchPolicy.EXTRA_TOKEN] = launchToken
        ToolLaunchRelay.applyPatch(patched, patch)
        if (ToolLaunchPolicy.requiresNewTask(kind)) {
            patched.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return when (ToolLaunchPolicy.route(facts)) {
            ToolLaunchPolicy.Route.SYSTEM_UI_TRANSLATION -> launchTranslation(context, code)
            ToolLaunchPolicy.Route.SYSTEM_SERVER ->
                launchSystemServer(context, kind, patched, facts, code)
        }
    }

    private fun launchSystemServer(
        context: Context,
        kind: ToolLaunchPolicy.Kind,
        intent: Intent,
        facts: ToolLaunchPolicy.Facts,
        code: String,
    ): Boolean =
        guarded {
            when (kind) {
                ToolLaunchPolicy.Kind.ACTIVITY -> launchActivity(context, intent, facts, code)
                ToolLaunchPolicy.Kind.FOREGROUND_SERVICE,
                ToolLaunchPolicy.Kind.SERVICE -> launchServiceWithFallback(context, kind, intent, facts, code)
            }
        }

    private fun launchTranslation(context: Context, code: String): Boolean =
        try {
            val intent =
                Intent(TranslationRelay.ACTION_REQUEST)
                    .setPackage(SYSTEM_UI_PACKAGE)
                    .putExtra(TranslationRelay.EXTRA_REQUESTER, TranslationRelay.REQUESTER_PACKAGE)
            // 公开发送方 UID：SystemUI 的 TranslationRelay 据此只接受 system_server 的翻译代启。
            val options = BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle()
            context.sendBroadcast(intent, null, options)
            ModuleLog.debug(TAG) { "TOOL_LAUNCH_TRANSLATION_RELAY_" + code }
            true
        } catch (t: Throwable) {
            ModuleLog.warn("TOOL_LAUNCH_TRANSLATION_RELAY_FAILED_" + t.javaClass.simpleName, t)
            false
        }

    private fun launchActivity(
        context: Context,
        intent: Intent,
        facts: ToolLaunchPolicy.Facts,
        code: String,
    ): Boolean {
        val primary = sidebarPackageContext ?: context
        if (tryStartActivity(primary, intent, code)) return true
        if (primary !== context && tryStartActivity(context, intent, code)) return true
        val plan = ToolLaunchPolicy.coldStartPlan(false, facts.effectiveTarget)
        if (plan != null &&
            ToolLaunchRelay.fallbackToSystemUi(
                context,
                ToolLaunchPolicy.Kind.ACTIVITY,
                intent,
                code,
                plan.launchAppIfIntentFails,
            )
        ) {
            ModuleLog.debug(TAG) { "TOOL_LAUNCH_COLD_START_" + plan.action + "_" + plan.route + "_" + code }
            return true
        }
        ModuleLog.warn("TOOL_LAUNCH_ACTIVITY_FAILED_" + code, null)
        return false
    }

    private fun tryStartActivity(context: Context, intent: Intent, code: String): Boolean =
        try {
            context.startActivity(intent)
            ModuleLog.debug(TAG) { "TOOL_LAUNCH_ACTIVITY_OK_" + code }
            true
        } catch (t: Throwable) {
            ModuleLog.debug(TAG) {
                "TOOL_LAUNCH_ACTIVITY_ERR_" + code + "_" + t.javaClass.simpleName + "_" + (t.message ?: "-")
            }
            false
        }

    private fun launchServiceWithFallback(
        context: Context,
        kind: ToolLaunchPolicy.Kind,
        intent: Intent,
        facts: ToolLaunchPolicy.Facts,
        code: String,
    ): Boolean {
        if (tryStartService(context, intent, kind, code)) return true
        val target = resolveTargetPackage(context, intent, facts, kind)
        if (target != null && ScreenIdentifyAppOps.ensureAllowed(context, target, "TOOL_LAUNCH")) {
            ModuleLog.debug(TAG) { "TOOL_LAUNCH_APPOPS_RETRY_" + code + "_" + target }
            if (tryStartService(context, intent, kind, code)) return true
        }
        val plan = ToolLaunchPolicy.coldStartPlan(false, facts.effectiveTarget ?: target)
        if (plan != null &&
            ToolLaunchRelay.fallbackToSystemUi(
                context,
                kind,
                intent,
                code,
                plan.launchAppIfIntentFails,
            )
        ) {
            ModuleLog.debug(TAG) { "TOOL_LAUNCH_COLD_START_" + plan.action + "_" + plan.route + "_" + code }
            return true
        }
        ModuleLog.warn("TOOL_LAUNCH_SERVICE_FAILED_" + code, null)
        return false
    }

    /**
     * 工具 handle() 本身异常/未产出 Intent 时的最终兜底：按目标应用启动入口走统一冷启动。
     * 仍复用同一个 [ToolLaunchPolicy.COLD_START_ACTION] 流程（含 token 与 SystemUI 回退）。
     */
    fun coldStartApp(packageName: String?, reason: String): Boolean {
        val context = appContext ?: return false
        val pkg = packageName?.takeIf { it.isNotBlank() } ?: return false
        if (pkg == ToolLaunchPolicy.SIDEBAR_PACKAGE || pkg == ToolLaunchPolicy.MODULE_PACKAGE) return false
        val launch =
            runCatching { context.packageManager.getLaunchIntentForPackage(pkg) }.getOrNull()
                ?: run {
                    ModuleLog.debug(TAG) { "TOOL_LAUNCH_COLD_START_APP_NONE_" + pkg + "_" + reason }
                    return false
                }
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ModuleLog.debug(TAG) {
            "TOOL_LAUNCH_COLD_START_APP_" + pkg + "_" + reason + "_" + ToolLaunchPolicy.COLD_START_ACTION
        }
        return dispatch(ToolLaunchPolicy.Kind.ACTIVITY, launch)
    }

    private fun tryStartService(
        context: Context,
        intent: Intent,
        kind: ToolLaunchPolicy.Kind,
        code: String,
    ): Boolean {
        return try {
            val started: ComponentName? =
                if (kind == ToolLaunchPolicy.Kind.FOREGROUND_SERVICE) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            if (started != null) {
                ModuleLog.debug(TAG) { "TOOL_LAUNCH_SERVICE_OK_" + kind.wire + "_" + code }
                true
            } else {
                ModuleLog.debug(TAG) { "TOOL_LAUNCH_SERVICE_NULL_" + kind.wire + "_" + code }
                false
            }
        } catch (t: Throwable) {
            ModuleLog.debug(TAG) {
                "TOOL_LAUNCH_SERVICE_ERR_" + kind.wire + "_" + code + "_" +
                    t.javaClass.simpleName + "_" + (t.message ?: "-")
            }
            false
        }
    }

    private fun resolveTargetPackage(
        context: Context,
        intent: Intent,
        facts: ToolLaunchPolicy.Facts,
        kind: ToolLaunchPolicy.Kind,
    ): String? {
        facts.effectiveTarget?.let { return it }
        return runCatching {
            val flags = PackageManager.ResolveInfoFlags.of(0)
            if (kind == ToolLaunchPolicy.Kind.ACTIVITY) {
                context.packageManager.resolveActivity(intent, flags)?.activityInfo?.packageName
            } else {
                context.packageManager.resolveService(intent, flags)?.serviceInfo?.packageName
            }
        }.getOrNull()
    }

    private fun label(facts: ToolLaunchPolicy.Facts): String {
        val target = facts.effectiveTarget ?: "implicit"
        val action = facts.action?.substringAfterLast('.') ?: "-"
        return target + "_" + action
    }

    private inline fun <T> guarded(block: () -> T): T {
        val previous = dispatching.get()
        dispatching.set(true)
        try {
            return block()
        } finally {
            dispatching.set(previous)
        }
    }
}

/**
 * 侧边栏「工具区」所有启动请求的统一策略（纯逻辑，方便 JVM 单测）。
 *
 * 背景（ColorOS 17 / 侧边栏 17.11.2 / 系统 APK 反编译）：
 * - 工具 handle() 只有三类出口：`Context.startForegroundService/startService`、
 *   `AppPlatformUtils.m(Intent)`（Activity）以及直接调系统服务的截图/小窗入口；
 * - 侧边栏进程处于后台时，任何工具直接 startForegroundService 都会被 AOSP 后台启动限制拒绝；
 * - 模块面板/底角菜单在 system_server 里执行工具时，调用方变成 system_server/包上下文，
 *   还会被 ColorOS 的 `OplusAppStartupManager` 当成自启动拦截（自启白名单只认原生侧边栏）；
 * - 不同 OEM 服务还有各自的冷启动契约：`colordirectservice` 要求
 *   `skip_gesture_check=true` / `StartUpType` / 来源字段；屏幕翻译要求 AI_APP 权限且需先退出旧实例。
 *
 * 因此抓取层不按工具 alias 白名单维护，而是在统一的启动出口截下原始 Intent：
 * 1. 所有工具 Intent 统一由 [ToolLaunchDispatcher] 从 system_server 代发（翻译走 SystemUI 专用中继），
 *    发送前盖上随机的工具启动 token，并给 OEM 自启动管理放行（见 ToolStartupGateHook）；
 * 2. 已知目标契约按 action/package 补全，未知工具原样转发并仅补来源字段与 token；
 * 3. 目标缺失/自引用/中继自身等无法安全处理的 Intent 返回 false，调用方回退原厂路径；
 * 4. 启动失败时可先纠正目标应用的 RUN_ANY_IN_BACKGROUND，再回退到 SystemUI 进程代发。
 */
internal object ToolLaunchPolicy {
    const val SIDEBAR_PACKAGE = KnownPackages.SIDEBAR
    const val MODULE_PACKAGE = KnownPackages.MODULE
    const val SYSTEM_UID = 1000

    const val DIRECT_SERVICE_PACKAGE = "com.coloros.colordirectservice"
    const val DIRECT_SERVICE_CLASS = "com.coloros.colordirectservice.InvokeEntranceService"
    const val ACTION_SIDEBAR_SERVICE = "oplus.intent.action.DIRECT_SIDEBAR_SERVICE"
    const val ACTION_INVOKE_ENTRANCE = "com.coloros.directui.InvokeEntranceService"
    const val ACTION_GLOBAL_TRANSLATION = "oplus.intent.action.GLOBAL_TRANSLATION"

    /**
     * 工具区统一冷启动入口（唯一共享常量）。
     *
     * 侧边栏转发、正常启动失败后的兜底、以及 SystemUI 代发都使用同一个 action；
     * 通过 [EXTRA_ROUTE] 区分落到哪个接收端：
     * - [ROUTE_SERVER]：只由 system_server 的协调器接收；
     * - [ROUTE_SYSTEM_UI]：显式发给 SystemUI 进程（权限/包上下文受限时的统一冷启动兜底）。
     */
    const val COLD_START_ACTION = "io.github.hoerire.free.action.TOOL_COLD_START"

    const val EXTRA_ROUTE = "io.github.hoerire.free.extra.TOOL_LAUNCH_ROUTE"
    const val ROUTE_SERVER = "server"
    const val ROUTE_SYSTEM_UI = "systemui"
    const val EXTRA_KIND = "io.github.hoerire.free.extra.TOOL_LAUNCH_KIND"
    const val EXTRA_INTENT = "io.github.hoerire.free.extra.TOOL_LAUNCH_INTENT"
    const val EXTRA_TOKEN = "io.github.hoerire.free.extra.TOOL_LAUNCH_TOKEN"
    const val EXTRA_LAUNCH_APP_FALLBACK = "io.github.hoerire.free.extra.TOOL_LAUNCH_APP_FALLBACK"

    const val EXTRA_ENTRANCE_FUNCTION = "extra_entrance_function"
    const val EXTRA_TRIGGERED_APP = "triggered_app"
    const val EXTRA_PACKAGE_NAME = "package_name"
    const val EXTRA_FROM_PACKAGE = "from_package"
    const val EXTRA_EXTRA_FROM_PACKAGE = "extra_from_package"
    const val EXTRA_SKIP_GESTURE_CHECK = "skip_gesture_check"
    const val EXTRA_START_UP_TYPE = "StartUpType"

    const val TRIGGERED_APP = SIDEBAR_PACKAGE
    const val START_UP_TYPE_DIRECT = 0

    enum class Kind(val wire: String) {
        ACTIVITY("activity"),
        FOREGROUND_SERVICE("fg_service"),
        SERVICE("service"),
        ;

        companion object {
            fun parse(wire: String?): Kind? = entries.firstOrNull { it.wire == wire }
        }
    }

    enum class Route {
        SYSTEM_SERVER,
        SYSTEM_UI_TRANSLATION,
    }

    /** 从 Android Intent 提取出的纯数据，供策略判断与单测使用。 */
    data class Facts(
        val kind: Kind,
        val action: String? = null,
        val targetPackage: String? = null,
        val componentPackage: String? = null,
        val componentClass: String? = null,
        val hasTriggeredApp: Boolean = false,
        val hasPackageName: Boolean = false,
        val hasFromPackage: Boolean = false,
        val hasExtraFromPackage: Boolean = false,
    ) {
        val effectiveTarget: String?
            get() = targetPackage?.takeIf { it.isNotBlank() } ?: componentPackage?.takeIf { it.isNotBlank() }
    }

    fun isToolContextPackage(packageName: String?): Boolean = packageName == SIDEBAR_PACKAGE

    /** 判断一个 Intent 是否值得交给统一启动层；无法确认的结构返回 false，走原厂回退。 */
    fun shouldCapture(facts: Facts): Boolean {
        val target = facts.effectiveTarget
        if (target == SIDEBAR_PACKAGE || target == MODULE_PACKAGE) return false
        if (facts.action == COLD_START_ACTION) return false
        return target != null || !facts.action.isNullOrBlank()
    }

    fun route(facts: Facts): Route =
        if (facts.kind != Kind.ACTIVITY && facts.action == ACTION_GLOBAL_TRANSLATION) {
            Route.SYSTEM_UI_TRANSLATION
        } else {
            Route.SYSTEM_SERVER
        }

    fun isDirectServiceAction(action: String?): Boolean =
        action == ACTION_SIDEBAR_SERVICE || action == ACTION_INVOKE_ENTRANCE

    fun isDirectServiceTarget(facts: Facts): Boolean {
        if (facts.kind == Kind.ACTIVITY) return false
        if (!isDirectServiceAction(facts.action)) return false
        if (facts.componentClass != null && facts.componentClass != DIRECT_SERVICE_CLASS) return false
        return facts.effectiveTarget == DIRECT_SERVICE_PACKAGE
    }

    private fun hasDirectServiceSource(facts: Facts): Boolean =
        facts.hasTriggeredApp || facts.hasPackageName || facts.hasFromPackage

    private fun hasAnySource(facts: Facts): Boolean =
        hasDirectServiceSource(facts) || facts.hasExtraFromPackage

    /**
     * 统一补丁：所有工具 Intent 都补齐来源字段；已知服务契约再补各自的冷启动参数。
     *
     * 只返回需要写入的键值，不覆盖工具自身已经带上的来源/参数。
     */
    fun coldPatch(facts: Facts): Map<String, Any> {
        val patch = LinkedHashMap<String, Any>()
        if (isDirectServiceTarget(facts)) {
            patch[EXTRA_SKIP_GESTURE_CHECK] = true
            patch[EXTRA_START_UP_TYPE] = START_UP_TYPE_DIRECT
            if (!hasDirectServiceSource(facts)) {
                patch[EXTRA_TRIGGERED_APP] = TRIGGERED_APP
            }
        }
        if (!hasAnySource(facts)) {
            patch[EXTRA_FROM_PACKAGE] = SIDEBAR_PACKAGE
            patch[EXTRA_EXTRA_FROM_PACKAGE] = SIDEBAR_PACKAGE
        }
        return patch
    }

    fun requiresNewTask(kind: Kind): Boolean = kind == Kind.ACTIVITY

    /** 正常启动失败后生成的统一冷启动计划；正常启动成功返回 null，不额外干扰。 */
    data class ColdStartPlan(
        val action: String,
        val route: String,
        val launchAppIfIntentFails: Boolean,
    )

    fun coldStartPlan(normalStarted: Boolean, targetPackage: String?): ColdStartPlan? {
        if (normalStarted) return null
        val target = targetPackage?.takeIf { it.isNotBlank() }
        val safeTarget = target != null && target != SIDEBAR_PACKAGE && target != MODULE_PACKAGE
        return ColdStartPlan(
            action = COLD_START_ACTION,
            route = ROUTE_SYSTEM_UI,
            launchAppIfIntentFails = safeTarget,
        )
    }

    fun isTrustedToken(token: String?, current: String?): Boolean =
        !current.isNullOrBlank() && token == current

    /** 侧边栏 → system_server 中继的发送方校验（与既有 isSidebarSender 同口径）。 */
    fun isTrustedSidebarRelaySender(sendingUid: Int, sidebarUid: Int?, moduleUid: Int?): Boolean =
        sendingUid >= 0 &&
            (sendingUid == SYSTEM_UID || sendingUid == sidebarUid || sendingUid == moduleUid)

    /** system_server → SystemUI 回退中继的发送方校验：只接受系统进程或模块自身。 */
    fun isTrustedSystemUiRelaySender(sendingUid: Int, moduleUid: Int?): Boolean =
        sendingUid == SYSTEM_UID || (moduleUid != null && sendingUid == moduleUid)
}

/** Android Intent 与 [ToolLaunchPolicy] 之间的适配层，以及两条广播中继的发送端。 */
internal object ToolLaunchRelay {
    private const val TAG = ModuleLog.TAG

    fun facts(intent: Intent, kind: ToolLaunchPolicy.Kind): ToolLaunchPolicy.Facts {
        val component = intent.component
        return ToolLaunchPolicy.Facts(
            kind = kind,
            action = intent.action,
            targetPackage = intent.`package`,
            componentPackage = component?.packageName,
            componentClass = component?.className,
            hasTriggeredApp = !intent.getStringExtra(ToolLaunchPolicy.EXTRA_TRIGGERED_APP).isNullOrBlank(),
            hasPackageName = !intent.getStringExtra(ToolLaunchPolicy.EXTRA_PACKAGE_NAME).isNullOrBlank(),
            hasFromPackage = !intent.getStringExtra(ToolLaunchPolicy.EXTRA_FROM_PACKAGE).isNullOrBlank(),
            hasExtraFromPackage =
                !intent.getStringExtra(ToolLaunchPolicy.EXTRA_EXTRA_FROM_PACKAGE).isNullOrBlank(),
        )
    }

    fun applyPatch(intent: Intent, patch: Map<String, Any>) {
        patch.forEach { (key, value) ->
            when (value) {
                is Boolean -> intent.putExtra(key, value)
                is Int -> intent.putExtra(key, value)
                is String -> intent.putExtra(key, value)
            }
        }
    }

    /**
     * 侧边栏进程把工具原始 Intent 交给 system_server。
     *
     * 不指定包名：这是只给 system_server 里动态注册接收器收的自定义 action；
     * 写死 package="android" 在部分版本会被包过滤丢掉（与返回手势广播同一经验）。
     * setShareIdentityEnabled 让接收端校验发起方 UID。
     */
    fun relayFromSidebar(
        context: Context,
        kind: ToolLaunchPolicy.Kind,
        source: Intent,
        code: String,
    ): Boolean =
        try {
            val message =
                Intent(ToolLaunchPolicy.COLD_START_ACTION)
                    .putExtra(ToolLaunchPolicy.EXTRA_ROUTE, ToolLaunchPolicy.ROUTE_SERVER)
                    .putExtra(ToolLaunchPolicy.EXTRA_KIND, kind.wire)
                    .putExtra(ToolLaunchPolicy.EXTRA_INTENT, Intent(source))
            context.sendBroadcast(message, null, shareIdentityOptions())
            ModuleLog.debug(TAG) { "SIDEBAR_TOOL_LAUNCH_RELAYED_" + code }
            true
        } catch (t: Throwable) {
            ModuleLog.debug(TAG) {
                "SIDEBAR_TOOL_LAUNCH_RELAY_FAILED_" + code + "_" +
                    t.javaClass.simpleName + "_" + (t.message ?: "-")
            }
            false
        }

    /** system_server 主路径失败后，把同一个（已打补丁/带 token 的）Intent 交给 SystemUI 代发。 */
    fun fallbackToSystemUi(
        context: Context,
        kind: ToolLaunchPolicy.Kind,
        source: Intent,
        code: String,
        launchAppIfIntentFails: Boolean,
    ): Boolean =
        try {
            val message =
                Intent(ToolLaunchPolicy.COLD_START_ACTION)
                    .setPackage(KnownPackages.SYSTEM_UI)
                    .putExtra(ToolLaunchPolicy.EXTRA_ROUTE, ToolLaunchPolicy.ROUTE_SYSTEM_UI)
                    .putExtra(ToolLaunchPolicy.EXTRA_KIND, kind.wire)
                    .putExtra(ToolLaunchPolicy.EXTRA_LAUNCH_APP_FALLBACK, launchAppIfIntentFails)
                    .putExtra(ToolLaunchPolicy.EXTRA_INTENT, Intent(source))
            context.sendBroadcast(message, null, shareIdentityOptions())
            ModuleLog.debug(TAG) { "TOOL_LAUNCH_FALLBACK_SENT_" + code }
            true
        } catch (t: Throwable) {
            ModuleLog.debug(TAG) {
                "TOOL_LAUNCH_FALLBACK_FAILED_" + code + "_" +
                    t.javaClass.simpleName + "_" + (t.message ?: "-")
            }
            false
        }

    private fun shareIdentityOptions(): android.os.Bundle =
        BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle()
}

/**
 * SystemUI 进程里的工具启动兜底中继（只在 system_server 主路径失败时被调用）。
 *
 * SystemUI 持有全部 OEM safe 权限（AI_APP / PROTECT / ASSISTANT 等），权限不足的目标服务
 * 由它代发；Intent 里保留 system_server 盖的工具启动 token，OplusAppStartupManager 放行。
 */
internal class ToolLaunchSystemUiRelay(private val context: Context) {
    private val appContext: Context = context.applicationContext ?: context
    private val mainHandler = Handler(Looper.getMainLooper())
    private val moduleUid: Int? =
        runCatching {
            appContext.packageManager
                .getApplicationInfo(
                    ToolLaunchPolicy.MODULE_PACKAGE,
                    PackageManager.ApplicationInfoFlags.of(0),
                )
                .uid
        }.getOrNull()

    fun start() {
        runCatching {
            appContext.registerReceiver(
                receiver,
                IntentFilter(ToolLaunchPolicy.COLD_START_ACTION),
                Context.RECEIVER_EXPORTED,
            )
        }.onSuccess {
            ModuleLog.debug(ModuleLog.TAG) { "SYSTEMUI_TOOL_LAUNCH_RELAY_REGISTERED" }
        }.onFailure {
            ModuleLog.warn("SYSTEMUI_TOOL_LAUNCH_RELAY_REGISTER_FAILED", it)
        }
    }

    private val receiver =
        object : BroadcastReceiver() {
            override fun onReceive(receiverContext: Context?, intent: Intent?) {
                if (intent?.action != ToolLaunchPolicy.COLD_START_ACTION) return
                if (intent.getStringExtra(ToolLaunchPolicy.EXTRA_ROUTE) !=
                    ToolLaunchPolicy.ROUTE_SYSTEM_UI
                ) {
                    return
                }
                if (!ToolLaunchPolicy.isTrustedSystemUiRelaySender(sentFromUid, moduleUid)) {
                    ModuleLog.warn("SYSTEMUI_TOOL_LAUNCH_FOREIGN_SENDER_" + sentFromUid, null)
                    return
                }
                val kind =
                    ToolLaunchPolicy.Kind.parse(
                        intent.getStringExtra(ToolLaunchPolicy.EXTRA_KIND),
                    ) ?: return
                val nested =
                    intent.getParcelableExtra(
                        ToolLaunchPolicy.EXTRA_INTENT,
                        Intent::class.java,
                    ) ?: return
                val facts = ToolLaunchRelay.facts(nested, kind)
                if (!ToolLaunchPolicy.shouldCapture(facts)) return
                val launchAppFallback =
                    intent.getBooleanExtra(ToolLaunchPolicy.EXTRA_LAUNCH_APP_FALLBACK, false)
                val target = (receiverContext ?: appContext).applicationContext ?: appContext
                mainHandler.post {
                    val started = execute(target, kind, nested, facts)
                    if (!started && launchAppFallback) {
                        launchAppFallback(target, nested, facts)
                    }
                }
            }
        }

    private fun execute(
        context: Context,
        kind: ToolLaunchPolicy.Kind,
        intent: Intent,
        facts: ToolLaunchPolicy.Facts,
    ): Boolean {
        val code =
            (facts.effectiveTarget ?: "implicit") + "_" + (facts.action?.substringAfterLast('.') ?: "-")
        return runCatching {
            when (kind) {
                ToolLaunchPolicy.Kind.ACTIVITY -> {
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(intent)
                }
                ToolLaunchPolicy.Kind.FOREGROUND_SERVICE -> context.startForegroundService(intent)
                ToolLaunchPolicy.Kind.SERVICE -> context.startService(intent)
            }
            ModuleLog.debug(ModuleLog.TAG) { "SYSTEMUI_TOOL_LAUNCH_OK_" + code }
            true
        }.getOrElse {
            ModuleLog.warn("SYSTEMUI_TOOL_LAUNCH_FAILED_" + code, it)
            false
        }
    }

    /**
     * 统一冷启动常量的最后一层兜底：工具功能 Intent 起不来时，按目标应用的主入口启动。
     * 复用原 Intent 里的随机工具 token，保证厂商自启动管理同样放行。
     */
    private fun launchAppFallback(
        context: Context,
        source: Intent,
        facts: ToolLaunchPolicy.Facts,
    ) {
        val pkg =
            facts.effectiveTarget?.takeIf {
                it != ToolLaunchPolicy.SIDEBAR_PACKAGE &&
                    it != ToolLaunchPolicy.MODULE_PACKAGE &&
                    it != context.packageName
            } ?: return
        val launch =
            runCatching { context.packageManager.getLaunchIntentForPackage(pkg) }.getOrNull() ?: run {
                ModuleLog.warn("SYSTEMUI_TOOL_LAUNCH_APP_FALLBACK_NONE_" + pkg, null)
                return
            }
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        source.getStringExtra(ToolLaunchPolicy.EXTRA_TOKEN)?.let {
            launch.putExtra(ToolLaunchPolicy.EXTRA_TOKEN, it)
        }
        val started =
            runCatching { context.startActivity(launch) }
                .onSuccess {
                    ModuleLog.debug(ModuleLog.TAG) {
                        "SYSTEMUI_TOOL_LAUNCH_APP_FALLBACK_OK_" + pkg + "_" +
                            ToolLaunchPolicy.COLD_START_ACTION
                    }
                }
                .onFailure {
                    ModuleLog.warn("SYSTEMUI_TOOL_LAUNCH_APP_FALLBACK_FAILED_" + pkg, it)
                }
                .isSuccess
        if (!started) {
            ModuleLog.warn("SYSTEMUI_TOOL_LAUNCH_FAILED_FINAL_" + pkg, null)
        }
    }
}
