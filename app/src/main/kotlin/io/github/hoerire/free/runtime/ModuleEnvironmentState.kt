package io.github.hoerire.free.runtime

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.graphics.Point
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.Display
import io.github.hoerire.free.log.LogMirror
import java.util.concurrent.CopyOnWriteArraySet
import io.github.hoerire.free.config.KnownPackages
import io.github.hoerire.free.config.ColorOsSystemSettings
import io.github.hoerire.free.runtime.ProcessConfiguration
import io.github.hoerire.free.runtime.ModuleEnvironmentState

/**
 * 进程内共享的运行环境。
 *
 * 系统值仅在启动与收到系统通知时各读取一次，其余时间将变化推送给订阅方；
 * 每次判定均现场获取配置快照，不做二次缓存，保证开关修改后立即生效。
 */
internal class ModuleEnvironmentState(
    private val settings: ProcessConfiguration,
    private val failureSink: (String, RuntimeException) -> Unit,
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArraySet<() -> Unit>()

    private var hostContext: Context? = null
    private var displayService: DisplayManager? = null
    private var keyguardService: KeyguardManager? = null

    /** 已注册成功的系统监听；注销时按登记逐个拆，漏一个就少一次状态同步。 */
    private val registrations = mutableSetOf<Registration>()

    @Volatile private var running = false
    @Volatile private var hasDisplay = false
    @Volatile private var vertical = false
    @Volatile private var gameModeOn = true
    @Volatile private var gestureNavOn = false
    @Volatile private var locked = true

    /** 当前前台包名。 */
    @Volatile private var activePackage: String? = null

    /** 当前前台 Activity 的类名，用来认出负一屏、最近任务这类系统页面。 */
    @Volatile private var activeActivity: String? = null

    /** 上一个前台包名：分享回调的目标通常是它，而不是当前前台。 */
    @Volatile private var lastPackage: String? = null

    @Volatile private var lockStateStale = true
    private var lastPublished: EnvironmentShape? = null
    private var lastFailureUptime = -10_000L

    private val preferenceWatcher = object : ContentObserver(mainHandler) {
        override fun onChange(selfChange: Boolean) {
            readSettings()
            publish()
        }
    }

    private val displayWatcher = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = onDisplayEvent(displayId)
        override fun onDisplayChanged(displayId: Int) = onDisplayEvent(displayId)
        override fun onDisplayRemoved(displayId: Int) = onDisplayEvent(displayId)
    }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(source: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            if (action == Intent.ACTION_SCREEN_OFF) {
                // 熄屏即视为锁定，亮屏后重新查询一次 KeyguardManager。
                locked = true
                lockStateStale = true
            } else if (action in KEYGUARD_ACTIONS) {
                // 广播载荷一概不采信，锁屏状态只认 KeyguardManager。
                readKeyguard()
            } else {
                return
            }
            publish()
        }
    }

    /** 所有者决定生命周期：挂于长期 Hook 的与进程同寿，Service 内的必须在销毁时 close。 */
    fun start(owner: Context) {
        requireMainThread()
        val host = owner.applicationContext ?: owner
        runCatching { LogMirror.attachHostContext(host) }
        if (hostContext != null) return
        hostContext = host
        try {
            attach(host)
            running = true
        } catch (caught: RuntimeException) {
            // 先按已登记项回滚，再清空宿主与运行态；否则 hostContext 残留会让后续 start 直接返回。
            detach()
            hostContext = null
            displayService = null
            keyguardService = null
            running = false
            hasDisplay = false
            vertical = false
            gameModeOn = true
            gestureNavOn = false
            locked = true
            lockStateStale = true
            throttledFailure("MODULE_ENVIRONMENT_MONITOR_FAILED", caught)
        }
        publish()
    }

    fun observe(observer: () -> Unit) {
        listeners += observer
    }

    fun close() {
        requireMainThread()
        running = false
        detach()
        listeners.clear()
        mainHandler.removeCallbacksAndMessages(null)
        hostContext = null
        displayService = null
        keyguardService = null
    }

    /**
     * 模块是否处于可工作状态：模块总开关 × 环境监控就绪 × 显示可用 × 未被横屏/游戏模式暂停。
     *
     * 横屏与游戏模式暂停走共享环境闸门，作用于所有手势入口（底角菜单、桌面手势、
     * 返回手势、桌面「更多」面板），不随「启用交互」关闭而解除。
     */
    fun isModuleAllowed(): Boolean {
        val current = settings.snapshot
        if (!running || !hasDisplay || !settings.isAvailable || !current.enabled) return false
        return !current.isPausedByEnvironment(landscape = !vertical, gameMode = gameModeOn)
    }

    /**
     * 是否处于游戏模式。
     *
     * 与菜单的「游戏模式暂停」开关无关：没有手势入口的能力（如解除拖拽限制）在游戏模式下
     * 不施加，避免抢走游戏内的长按。横屏不计入。
     * 环境监控未就绪时按「非游戏模式」处理，宁可放行也不误伤。
     */
    val inGameMode: Boolean
        get() = running && hasDisplay && gameModeOn

    /**
     * 手势被拦截的具体原因，供诊断模式使用；返回 null 表示允许。
     *
     * 与 [isGestureAllowed] 判定顺序一致，仅将布尔结果拆分为可读原因：
     * 可能取值：MODULE_OFF / ENV_UNAVAILABLE / NO_DISPLAY / PAUSED_LANDSCAPE /
     * PAUSED_GAME_MODE / GESTURE_NAV_OFF / KEYGUARD。
     * 其中横屏/游戏模式暂停与 [isGestureAllowed] 共用同一闸门，作用于所有手势入口，
     * 不随「启用交互」关闭而解除。
     */
    fun gestureBlockReason(refreshKeyguard: Boolean = false): String? {
        ensureKeyguardFresh(refreshKeyguard)
        val current = settings.snapshot
        if (!current.enabled) return "MODULE_OFF"
        if (!running || !settings.isAvailable) return "ENV_UNAVAILABLE"
        if (!hasDisplay) return "NO_DISPLAY"
        if (current.pauseInLandscape && !vertical) return "PAUSED_LANDSCAPE"
        if (current.pauseInGameMode && gameModeOn) return "PAUSED_GAME_MODE"
        if (!gestureNavOn) return "GESTURE_NAV_OFF"
        if (locked) return "KEYGUARD"
        return null
    }

    /**
     * 手势入口的统一环境闸门（底角菜单、桌面手势、返回手势、桌面「更多」面板共用）。
     *
     * 已含横屏/游戏模式暂停项（与 [isModuleAllowed] 同源，不受「启用交互」约束）；
     * 键盘弹出暂停由调用方另行判断。
     */
    fun isGestureAllowed(refreshKeyguard: Boolean = false): Boolean {
        ensureKeyguardFresh(refreshKeyguard)
        // 负一屏、最近任务等系统页面不响应呼出手势。
        if (isSystemPanelForeground()) return false
        return isModuleAllowed() && gestureNavOn && !locked
    }

    /** 记录当前前台应用，供排除列表判定使用。仅在 system_server 内更新。 */
    fun updateForeground(packageName: String?, activityName: String? = null) {
        val leaving = activePackage
        if (leaving != null && packageName != null && leaving != packageName) lastPackage = leaving
        activePackage = packageName
        activeActivity = activityName
    }

    /**
     * 上一个前台应用。
     *
     * 用于区分「应用之间的结果回传」与「用户主动分享/跳转」：回传目标通常是用户
     * 刚离开的应用，主动分享目标则是另一个应用。日志核对确认 QQ 的分享入口
     * （com.tencent.mm WXEntryActivity）与分享回调（B站 AuthActivity）action 均为空，
     * 仅靠 action 无法区分。
     */
    fun previousForeground(): String? = lastPackage

    /** 当前前台包名；系统侧手势判定用。 */
    fun foregroundPackageName(): String? = activePackage

    /**
     * 指定包是否在排除列表内（闸门 2）。
     *
     * 判定口径统一为**前台包名**：该应用在前台时，模块的全部增强都不施加。
     * 「某个应用不以小窗打开」是另一层语义，见 [isZoomExcluded]。
     */
    fun isExcluded(packageName: String?): Boolean =
        settings.snapshot.isBlacklisted(packageName)

    /** 指定包是否在「禁用浮窗」列表内（闸门 3）：命中即不以任何形式的自由浮窗打开。 */
    fun isZoomExcluded(packageName: String?): Boolean =
        settings.snapshot.isZoomLaunchExcluded(packageName)

    /** 当前前台应用是否在排除列表内。 */
    fun isForegroundExcluded(): Boolean = isExcluded(activePackage)

    /**
     * 当前是否处于不该响应菜单手势的系统页面。
     *
     * 多任务（Recents/Overview）与负一屏（智能助理）都是系统页面：
     * 在其中呼出菜单会盖住内容，也没有「打开应用」的语义，因此直接禁止。
     */
    fun isSystemPanelForeground(): Boolean {
        val activity = activeActivity ?: return false
        val pkg = activePackage
        if (pkg == ASSISTANT_SCREEN) return true
        if (PANEL_ACTIVITY_MARKERS.any { activity.contains(it, ignoreCase = true) }) return true
        if (pkg == null || pkg !in LAUNCHER_PACKAGES) return false
        return LAUNCHER_PANEL_MARKERS.any { activity.contains(it, ignoreCase = true) }
    }

    /**
     * 当前前台应用是否在「小窗跳转」的排除列表内。
     *
     * 语义等同把「小窗跳转」开关关掉，只是范围限定为这些应用在前台的时候；
     * 因此判定点与全局开关同一处，通知点击、磁贴、中转页抢占一并失效。
     */
    fun isForegroundZoomExcluded(): Boolean =
        settings.snapshot.isZoomLaunchExcluded(activePackage)

    /**
     * 模块是否处于可工作状态，不受暂停策略影响。
     *
     * 横屏与游戏模式的暂停针对菜单的呼出手势；作用于已打开小窗的能力
     * （窗外关闭、快速上滑转迷你窗）与之无关，使用本判定。
     */
    fun isModuleActive(refreshKeyguard: Boolean = false): Boolean {
        ensureKeyguardFresh(refreshKeyguard)
        val current = settings.snapshot
        return running && hasDisplay && settings.isAvailable && current.enabled && !locked
    }

    /**
     * 设备是否处于「亮屏且已解锁」。
     *
     * 熄屏时直接置位，亮屏后再问一次 KeyguardManager，所以这里同时覆盖锁屏与息屏两种状态。
     * 供不受手势导航开关影响的入口使用：窗外点击关闭、通知点击小窗。
     */
    fun isDeviceUnlocked(refreshKeyguard: Boolean = false): Boolean {
        ensureKeyguardFresh(refreshKeyguard)
        return !locked
    }

    /** 注册系统监听；中途失败时由调用方的 detach 按已登记项回滚。 */
    private fun attach(host: Context) {
        displayService = host.getSystemService(DisplayManager::class.java)
        keyguardService = host.getSystemService(KeyguardManager::class.java)
        val displayManager = displayService ?: throw IllegalStateException("DisplayManager unavailable")
        host.contentResolver.registerContentObserver(
            Settings.Global.getUriFor(GAME_MODE_SETTING), false, preferenceWatcher,
        )
        registrations += Registration.SETTINGS
        host.contentResolver.registerContentObserver(
            Settings.Secure.getUriFor(NAV_MODE_SETTING), false, preferenceWatcher,
        )
        displayManager.registerDisplayListener(displayWatcher, mainHandler)
        registrations += Registration.DISPLAY
        host.registerReceiver(
            screenReceiver,
            IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_USER_PRESENT)
                addAction(Intent.ACTION_USER_UNLOCKED)
            },
            // USER_PRESENT 来自 SystemUI（独立 UID），非导出接收器收不到解锁恢复，故用导出接收器；
            // 但只注册这几个系统受保护的 action，锁屏状态仍由 KeyguardManager 复核。
            Context.RECEIVER_EXPORTED,
        )
        registrations += Registration.SCREEN
        readSettings()
        readDisplay()
        readKeyguard()
    }

    private fun onDisplayEvent(displayId: Int) {
        if (displayId != Display.DEFAULT_DISPLAY) return
        readDisplay()
        publish()
    }

    @Suppress("DEPRECATION")
    private fun readDisplay() {
        val bounds = Point()
        try {
            // 读取默认物理显示的真实尺寸：桌面或小窗自带的固定竖屏 Configuration 会隐藏横屏状态。
            displayService?.getDisplay(Display.DEFAULT_DISPLAY)?.getRealSize(bounds)
            hasDisplay = bounds.x > 0 && bounds.y > 0
            vertical = hasDisplay && bounds.y > bounds.x
        } catch (caught: RuntimeException) {
            hasDisplay = false
            vertical = false
            throttledFailure("MODULE_ENVIRONMENT_DISPLAY_FAILED", caught)
        }
    }

    private fun readSettings() {
        val resolver = hostContext?.contentResolver ?: return
        try {
            gameModeOn = Settings.Global.getInt(resolver, GAME_MODE_SETTING, 0) == 1
            // 手势导航(2)与三键导航(0)均视为可用：三键模式下角区位于导航栏上方，
            // 不会遮挡返回/桌面/多任务键。
            gestureNavOn = Settings.Secure.getInt(resolver, NAV_MODE_SETTING, -1).let { it == 2 || it == 0 }
        } catch (caught: RuntimeException) {
            gameModeOn = true
            gestureNavOn = false
            throttledFailure("MODULE_ENVIRONMENT_SETTINGS_FAILED", caught)
        }
    }

    private fun readKeyguard() {
        locked = try {
            keyguardService?.isKeyguardLocked != false
        } catch (_: RuntimeException) {
            true
        }
        lockStateStale = locked
    }

    private fun ensureKeyguardFresh(requested: Boolean) {
        if (requested && lockStateStale) readKeyguard()
    }

    private fun publish() {
        val shape = EnvironmentShape(running, hasDisplay, vertical, gameModeOn, gestureNavOn, locked)
        if (shape == lastPublished) return
        lastPublished = shape
        listeners.forEach { listener ->
            try {
                listener()
            } catch (caught: RuntimeException) {
                throttledFailure("MODULE_ENVIRONMENT_CALLBACK_FAILED", caught)
            }
        }
    }

    private fun detach() {
        if (registrations.isEmpty()) return
        val pending = registrations.toList()
        registrations.clear()
        pending.forEach { registration ->
            try {
                unregister(registration)
            } catch (caught: RuntimeException) {
                throttledFailure("MODULE_ENVIRONMENT_CLEANUP_FAILED", caught)
            }
        }
    }

    private fun unregister(registration: Registration) {
        when (registration) {
            Registration.SETTINGS -> hostContext?.contentResolver?.unregisterContentObserver(preferenceWatcher)
            Registration.DISPLAY -> displayService?.unregisterDisplayListener(displayWatcher)
            Registration.SCREEN -> hostContext?.unregisterReceiver(screenReceiver)
        }
    }

    private fun requireMainThread() {
        check(Looper.myLooper() == Looper.getMainLooper())
    }

    private fun throttledFailure(code: String, exception: RuntimeException) {
        val timestamp = SystemClock.uptimeMillis()
        if (timestamp - lastFailureUptime < FAILURE_WINDOW_MS) return
        lastFailureUptime = timestamp
        failureSink(code, exception)
    }

    private data class EnvironmentShape(
        val running: Boolean,
        val hasDisplay: Boolean,
        val vertical: Boolean,
        val gameModeOn: Boolean,
        val gestureNavOn: Boolean,
        val locked: Boolean,
    )

    /** 已注册的系统监听种类；注销顺序与登记顺序无关。 */
    private enum class Registration { SETTINGS, DISPLAY, SCREEN }

    private companion object {
        const val FAILURE_WINDOW_MS = 10_000L
        const val GAME_MODE_SETTING = ColorOsSystemSettings.GAME_MODE
        const val NAV_MODE_SETTING = ColorOsSystemSettings.NAVIGATION_MODE
        const val ASSISTANT_SCREEN = "com.coloros.assistantscreen"
        val LAUNCHER_PACKAGES = KnownPackages.LAUNCHERS_COLOROS
        val PANEL_ACTIVITY_MARKERS = arrayOf("Recents", "Overview")
        val LAUNCHER_PANEL_MARKERS = arrayOf("Assistant", "MinusScreen")
        val KEYGUARD_ACTIONS = setOf(
            Intent.ACTION_SCREEN_ON,
            Intent.ACTION_USER_PRESENT,
            Intent.ACTION_USER_UNLOCKED,
        )
    }
}
