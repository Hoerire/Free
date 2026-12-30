package io.github.hoerire.free.runtime

import android.content.Context
import android.content.Intent
import android.os.StrictMode
import android.app.KeyguardManager
import android.content.BroadcastReceiver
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
import io.github.hoerire.free.config.ColorOs17FeatureGate
import io.github.hoerire.free.config.FluidCloudSettingsRules
import io.github.hoerire.free.config.KnownPackages
import io.github.hoerire.free.config.ColorOsSystemSettings
import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.annotation.SuppressLint
import android.os.UserHandle
import java.lang.reflect.Field
import java.lang.reflect.Method
import android.content.SharedPreferences
import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.log.VerboseLog
import java.util.concurrent.CopyOnWriteArrayList
import io.github.hoerire.free.logic.settings.SettingsRevisionGuard
import io.github.hoerire.free.logic.ticker.PanelExpansionTracker

/**
 * 以 file:// 方式拉起外部 App 时绕开 StrictMode 的 FileUriExposedException。
 *
 * 框架对所有 targetSdk >= N 的进程调用 StrictMode.enableDeathOnFileUriExposure()；
 * 因此 startActivity(file://) 会在调用方进程直接抛 FileUriExposedException，
 * SystemUI 与 system_server 相同。该检查只认进程内 VmPolicy（PENALTY_DEATH_ON_FILE_URI_EXPOSURE
 * 位）；故临时以隐藏方法 disableDeathOnFileUriExposure() 清除「检测 + 死刑」两位，
 * 发出 Intent 后立即恢复原策略对象；隐藏 API 不可用时退回公开的 setVmPolicy(空策略)。
 */
internal object FileUriLaunch {
    /** 发送 file:// Intent；被拦截时照常抛出，由调用方决定回退方案。 */
    fun start(context: Context, intent: Intent) = withFileUriAllowed { context.startActivity(intent) }

    /**
     * 在「file:// 不致死」的进程状态内执行 [block]，结束后恢复原策略。
     *
     * 供不走 [start] 的启动入口复用（例如经厂商小窗服务启动）：Intent 必须在 [block] 内
     * 同步经 Binder 离开本进程，放行窗口才覆盖得到这次调用；调用一经返回，策略即恢复。
     */
    fun <T> withFileUriAllowed(block: () -> T): T {
        val field = policyField()
        val saved = field?.let { runCatching { it.get(null) }.getOrNull() }
        if (!disableDeathOnFileUriExposure()) {
            runCatching { StrictMode.setVmPolicy(StrictMode.VmPolicy.Builder().build()) }
        }
        try {
            return block()
        } finally {
            if (field != null && saved != null) {
                runCatching { field.set(null, saved) }
            }
        }
    }

    private fun disableDeathOnFileUriExposure(): Boolean =
        runCatching {
            Class.forName("android.os.StrictMode")
                .getDeclaredMethod("disableDeathOnFileUriExposure")
                .apply { isAccessible = true }
                .invoke(null)
        }.isSuccess

    private fun policyField(): java.lang.reflect.Field? =
        runCatching {
            Class.forName("android.os.StrictMode")
                .getDeclaredField("sVmPolicy")
                .apply { isAccessible = true }
        }.getOrNull()
}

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

/**
 * 通知图标单色渲染在 SystemUI 进程内的桥接点。
 *
 * 单色渲染由 hook/NotificationIconMonoHook 安装后在这里登记；滚动通知（bubble/）与状态栏
 * 通知图标同处 SystemUI 进程，经本对象取用同一条渲染链路与状态栏图标色，不反向引用 hook/。
 * 未登记（未安装或 ROM 不支持）时调用方取到 null，保持原有回退。
 */
internal interface NotificationIconMonoAccess {
    /** 状态栏最近一次下发的通知图标色；尚未下发时为 MonoIconViewRules.COLOR_UNSET。 */
    val lastStatusBarColor: Int

    /** 单色图标的唯一渲染入口，参数与委托说明见 NotificationIconMonoRenderer.renderMonoIcon。 */
    fun renderMonoIcon(
        context: Context,
        source: Drawable?,
        pkg: String?,
        color: Int,
        canvas: Int,
        targetHeight: Int = 0,
        notification: Any? = null,
    ): Bitmap?
}

internal object NotificationIconMonoBridge {
    /** 已安装的单色图标入口；未安装或安装跳过时为 null。 */
    @Volatile
    var access: NotificationIconMonoAccess? = null
        private set

    fun register(access: NotificationIconMonoAccess) {
        this.access = access
    }
}

/**
 * 厂商（ColorOS/OPlus）系统类的全限定名。
 *
 * 厂商类名分散在多个 Hook 中时，改名或换机型容易漏改；
 * 集中到此常量后，所有引用点只依赖一处。
 */
internal object OemClasses {
    /** 偏好树基类：`onCreatePreferences` 在 super 调用中构建整棵树。 */
    const val PREFERENCE_FRAGMENT_COMPAT = "androidx.preference.PreferenceFragmentCompat"

    /** 设置首页的 Fragment：覆盖了基类生命周期，插入点必须挂在这个类上。 */
    const val SETTINGS_HOME_FRAGMENT = "com.oplus.settings.feature.homepage.OplusTopLevelSettings"

    const val ACTIVITY_RECORD = "com.android.server.wm.ActivityRecord"
    const val DISPLAY_CONTENT = "com.android.server.wm.DisplayContent"
    const val FLEXIBLE_TASK_CONTROLLER = "com.android.server.wm.FlexibleTaskController"
    const val FLEXIBLE_TASK_SCALE_MANAGER = "com.android.server.wm.FlexibleTaskScaleManager"
    const val FLEXIBLE_WINDOW_SERVICE = "com.android.server.wm.FlexibleWindowManagerService"
    const val FLEXIBLE_CAPTION_VIEW = "com.android.server.wm.FlexibleCaptionView"
    const val FLOAT_HANDLE_CONTROLLER = "com.android.server.wm.FloatHandleController"
    const val TASK = "com.android.server.wm.Task"
    const val TASK_EXT_IMPL = "com.android.server.wm.TaskExtImpl"
    const val TASK_FRAGMENT = "com.android.server.wm.TaskFragment"
    const val WINDOW_STATE = "com.android.server.wm.WindowState"
    const val WINDOW_TOKEN = "com.android.server.wm.WindowToken"
    const val WINDOW_MANAGER_SERVICE = "com.android.server.wm.WindowManagerService"
    const val ABS_FLEXIBLE_TASK_EXIT_STRATEGY = "com.android.server.wm.AbsFlexibleTaskExitStrategy"
    const val EXIT_FLEXIBLE_TASK_TO_BACK_STRATEGY =
        "com.android.server.wm.ExitFlexibleTaskToBackStrategy"
    const val EXIT_FLEXIBLE_TASK_TO_FLOAT_STRATEGY =
        "com.android.server.wm.ExitFlexibleTaskToFloatStrategy"
}

/**
 * 系统进程内访问厂商私有成员的统一入口。
 *
 * 各 Hook 分别实现字段/方法查找会导致行为差异（有的沿继承链查找、有的只找本类；
 * 有的按参数个数匹配、有的按参数类型匹配），排查问题时难以判断某处的实际取值方式。
 * 此处统一语义：
 *
 * - 查找一律沿继承链向上，命中即返回；厂商常把访问器放在父类。
 * - [readField] / [findMethod] 找不到时返回 null，由调用方决定是否降级；
 *   [requireMethod] 找不到时抛 [NoSuchMethodException]，用于「缺失即无法继续」的场景。
 * - [call] 按参数个数定位方法，[findMethod] 按精确参数类型定位，二者不可互换：
 *   同名重载较多时（例如 `Task.resize`）必须用后者。
 */
internal object OemReflection {

    fun loadOrNull(loader: ClassLoader, name: String): Class<*>? =
        runCatching { loader.loadClass(name) }.getOrNull()

    /**
     * 当前进程的 Application 上下文（`ActivityThread.currentApplication()`）。
     * 应用尚未创建时为 null，调用方自行决定是否回退到 [systemContext]。
     */
    @SuppressLint("PrivateApi")
    fun currentApplicationContext(): Context? =
        runCatching {
            Class.forName("android.app.ActivityThread")
                .getMethod("currentApplication")
                .invoke(null) as? Context
        }.getOrNull()

    /**
     * system_server 等无现成 Context 的进程里，`ActivityThread.getSystemContext()` 是唯一稳定来源。
     * 任何反射失败都返回 null，不向调用方抛异常。
     */
    @SuppressLint("PrivateApi")
    fun systemContext(): Context? =
        runCatching {
            val threadClass = Class.forName("android.app.ActivityThread")
            val thread =
                threadClass.getDeclaredMethod("currentActivityThread").invoke(null)
                    ?: return@runCatching null
            threadClass.getDeclaredMethod("getSystemContext").invoke(thread) as? Context
        }.getOrNull()

    /** 以指定用户身份获取 Context；隐藏 API `Context.createContextAsUser` 失败时返回 null。 */
    @SuppressLint("PrivateApi")
    fun contextAsUser(context: Context, user: UserHandle): Context? =
        runCatching {
            val method =
                Context::class.java.getMethod(
                    "createContextAsUser",
                    UserHandle::class.java,
                    Int::class.javaPrimitiveType,
                )
            method.apply { isAccessible = true }
            method.invoke(context, user, 0) as? Context
        }.getOrNull()

    fun readField(instance: Any?, name: String): Any? {
        if (instance == null) return null
        val field = findField(instance.javaClass, name) ?: return null
        return runCatching { field.get(instance) }.getOrNull()
    }

    /**
     * 写私有字段，返回是否成功。
     *
     * 仅用于「厂商未提供 public setter、又必须临时修改某个状态位」的场景（例如贴边浮标滑动时的
     * mScrollState）；业务状态仍应优先调用厂商自身方法。
     */
    fun writeField(instance: Any?, name: String, value: Any?): Boolean {
        val target = instance ?: return false
        val field = findField(target.javaClass, name) ?: return false
        return runCatching { field.set(target, value) }.isSuccess
    }

    fun findField(type: Class<*>, name: String): Field? {
        val key = type.name + "#" + name
        fieldCache[key]?.let { return it }
        var current: Class<*>? = type
        while (current != null) {
            runCatching { current!!.getDeclaredField(name) }
                .getOrNull()
                ?.let {
                    val found = it.apply { isAccessible = true }
                    fieldCache[key] = found
                    return found
                }
            current = current.superclass
        }
        return null
    }

    /**
     * 方法查找缓存：键是「类名#方法名/参数」。
     *
     * 菜单每次松手需执行多次反射（isFocused、getBounds、可见性、包名……），每次均需
     * 扫描声明方法并沿父类链查找。仅缓存**命中**结果：找不到时仍每次重查，避免将"类尚未
     * 加载"的瞬时失败永久固定。
     */
    private val methodCache = java.util.concurrent.ConcurrentHashMap<String, Method>()

    /**
     * 字段查找缓存：键是「类名#字段名」，语义与 [methodCache] 相同，仅缓存命中结果。
     *
     * 输入热路径上每个 DOWN 均需读取 WMS（mAtms/mWindowManager/mRoot）与 IME 窗口状态；
     * 字段不走缓存时每次均沿父类链 getDeclaredField，monitor 接管全屏事件后该成本
     * 将放大到全部触摸。找不到仍每次重查，不固定类未加载的瞬时失败。
     */
    private val fieldCache = java.util.concurrent.ConcurrentHashMap<String, Field>()

    fun findMethod(type: Class<*>, name: String, vararg parameterTypes: Class<*>): Method? {
        val key = type.name + "#" + name + "/" + parameterTypes.joinToString(",") { it.name }
        methodCache[key]?.let { return it }
        var current: Class<*>? = type
        while (current != null) {
            runCatching { current!!.getDeclaredMethod(name, *parameterTypes) }
                .getOrNull()
                ?.let {
                    val found = it.apply { isAccessible = true }
                    methodCache[key] = found
                    return found
                }
            current = current.superclass
        }
        // 部分厂商类把访问器声明在接口上，只查 declared 方法会漏掉。
        val fromInterface = runCatching { type.getMethod(name, *parameterTypes) }
            .getOrNull()
            ?.apply { isAccessible = true }
            ?: return null
        methodCache[key] = fromInterface
        return fromInterface
    }

    fun findMethodByArity(type: Class<*>, name: String, parameterCount: Int): Method? {
        val key = type.name + "#" + name + "/" + parameterCount + "params"
        methodCache[key]?.let { return it }
        var current: Class<*>? = type
        while (current != null) {
            runCatching {
                current!!.declaredMethods.firstOrNull {
                    it.name == name && it.parameterCount == parameterCount
                }
            }.getOrNull()?.let {
                val found = it.apply { isAccessible = true }
                methodCache[key] = found
                return found
            }
            current = current.superclass
        }
        return null
    }

    fun requireMethod(type: Class<*>, name: String, parameterCount: Int): Method =
        findMethodByArity(type, name, parameterCount) ?: throw NoSuchMethodException(name)

    /** 按参数个数调用；返回值取不到（方法缺失或抛异常）时为 null。 */
    fun call(instance: Any?, name: String, vararg args: Any?): Any? {
        if (instance == null) return null
        val method = findMethodByArity(instance.javaClass, name, args.size) ?: return null
        return runCatching { method.invoke(instance, *args) }.getOrNull()
    }

    fun callNoArg(instance: Any?, name: String): Any? {
        if (instance == null) return null
        val method = findMethod(instance.javaClass, name) ?: return null
        return runCatching { method.invoke(instance) }.getOrNull()
    }

    /** 只关心调用是否成功，例如无返回值的状态更新函数。 */
    fun callBoolean(instance: Any?, name: String, vararg args: Any?): Boolean {
        if (instance == null) return false
        val method = findMethodByArity(instance.javaClass, name, args.size) ?: return false
        return runCatching { method.invoke(instance, *args) }.isSuccess
    }
}

/**
 * Hook 进程内持有的只读配置快照。
 *
 * 读取时任何类型损坏均视为致命：该进程整体失败关闭；宁可不生效，也不按不完整的配置改变行为。
 */
internal class ProcessConfiguration {
    @Volatile
    var snapshot: ModuleSettingsSnapshot = CLOSED_DEFAULT
        private set

    @Volatile
    var isAvailable: Boolean = false
        private set

    private val watchers = CopyOnWriteArrayList<(ModuleSettingsSnapshot) -> Unit>()
    private var source: SharedPreferences? = null

    /** 灵动通知在当前系统是否生效：由进程入口按 ColorOS 17+ 传入，用于规整内容浮层。 */
    private var fluidCloudSupported: Boolean = true

    /**
     * 当前系统是否为 ColorOS 17+：由进程入口传入，用于把后台管理与其它系统手势功能的
     * 运行期快照派生值统一归零（ColorOS 16 未验证，不允许生效）。
     */
    private var colorOs17FeaturesSupported: Boolean = true

    /**
     * 当前系统是否支持底角手势（ColorOS 15+）：由进程入口传入。
     * 与 17+ 门禁分开，ColorOS 15/16 上底角手势照常生效，其余手势功能仍归零。
     */
    private var cornerGestureSupported: Boolean = true

    /** 最近一次收到推送的时刻：只用于广播推送的迟到旧快照保护（见 [SettingsRevisionGuard.rejectsPush]）。 */
    @Volatile
    private var lastPushAt = 0L

    /** reload 与 override 共用的状态锁：版本判定与快照写入必须原子，防止读盘期间推送抬版后旧读数仍被采纳。 */
    private val stateLock = Any()

    /**
     * 记住配置来源并读一次快照。
     *
     * 此处不注册跨进程 OnSharedPreferenceChangeListener：其在 hook 进程中不可靠；
     * 设置变更的实时同步改由模块应用广播 → 接收方 forceReload + override 完成。
     */
    fun start(
        remotePreferences: SharedPreferences,
        fluidCloudSupported: Boolean = true,
        colorOs17FeaturesSupported: Boolean = true,
        cornerGestureSupported: Boolean = true,
    ) {
        source = remotePreferences
        this.fluidCloudSupported = fluidCloudSupported
        this.colorOs17FeaturesSupported = colorOs17FeaturesSupported
        this.cornerGestureSupported = cornerGestureSupported
        reload(remotePreferences, initial = true)
    }

    fun observe(listener: (ModuleSettingsSnapshot) -> Unit) {
        watchers += listener
        listener(snapshot)
    }

    fun removeObserver(listener: (ModuleSettingsSnapshot) -> Unit) {
        watchers -= listener
    }

    /**
     * 强制重读一次磁盘配置。
     *
     * 两个调用点：设置广播接收方（实时同步），以及拦截路径上「开关仍为旧值」时的兜底。
     */
    fun forceReload() {
        val current = source ?: return
        // reload 是远程偏好的隐藏方法，拿不到就当没有缓存；下面的读取仍会走一遍。
        runCatching { current.javaClass.getMethod("reload").invoke(current) }
        reload(current, initial = false)
    }

    /** 接收设置广播里推下来的快照（调用方已校验 UID），省得等目标进程自己重读。 */
    fun override(next: ModuleSettingsSnapshot) {
        val normalized =
            ColorOs17FeatureGate.apply(
                FluidCloudSettingsRules.normalizeContentOverlay(next, fluidCloudSupported),
                colorOs17FeaturesSupported,
                cornerGestureSupported,
            )
        synchronized(stateLock) {
            isAvailable = true
            // 广播按设计只推最新快照，但多进程并发写入时旧广播可能后到；只过滤保护窗口内的迟到旧推送，
            // 窗口外仍接受版本号回退（模块数据被清空/重装后 revision 归零视为重置）。
            if (
                SettingsRevisionGuard.rejectsPush(
                    nextRevision = normalized.revision,
                    currentRevision = snapshot.revision,
                    lastPushAt = lastPushAt,
                    now = android.os.SystemClock.uptimeMillis(),
                )
            ) {
                ModuleLog.debug(ModuleLog.TAG) {
                    "MODULE_STATE_STALE_PUSH_IGNORED_in" + normalized.revision +
                        "_mem" + snapshot.revision
                }
                return
            }
            if (normalized == snapshot) return
            VerboseLog.update(normalized.verboseLogEnabled)
            snapshot = normalized
            lastPushAt = android.os.SystemClock.uptimeMillis()
            notifyWatchers(normalized)
        }
    }

    private fun reload(preferences: SharedPreferences, initial: Boolean) {
        // 读盘不持锁：期间 override 可能抬版；采纳前在锁内对当前快照复检过期，
        // 避免按读盘前的旧 previous 误判不过期、把推送提升过的新值覆盖回旧读数。
        val next = read(preferences)
        synchronized(stateLock) {
            val previous = snapshot
            // 过期读数直接丢弃：兜底重读所用的远程偏好句柄在 hook 进程中可能读不到刚写入的新值，
            // 甚至长期停留在旧值；读回 revision 小于内存中已被广播提升的值时一律拒绝，
            // 不受距上次推送时间影响（否则两分钟后下一次兜底重读会把新快照覆盖回旧值，
            // 表现为「开关关闭数秒/几分钟后自行变回去」）。进程启动那次（initial）不设限：磁盘即权威。
            if (
                !initial &&
                SettingsRevisionGuard.rejectsDiskRead(next.revision, previous.revision)
            ) {
                ModuleLog.debug(ModuleLog.TAG) {
                    "MODULE_STATE_STALE_IGNORED_disk" + next.revision + "_mem" + previous.revision
                }
                return
            }
            VerboseLog.update(next.verboseLogEnabled)
            snapshot = next
            val changed = next != previous
            // 仅启动那次留痕：此后每次变更都会进入本方法，以 INFO 记录会刷屏。
            // 启动时仅在「未启用」等需要人看的情况下留一行；正常启用由安装汇总那行体现。
            if (initial) {
                if (!next.enabled || !isAvailable) ModuleLog.warn("MODULE_STATE_DISABLED")
            } else if (changed) {
                ModuleLog.debug(ModuleLog.TAG) { "MODULE_STATE_CHANGED_" + (if (next.enabled && isAvailable) "ON" else "OFF") }
            }
            // 启动时无条件回灌一次，让订阅方拿到初始快照。
            if (initial || changed) notifyWatchers(next)
        }
    }

    private fun read(preferences: SharedPreferences): ModuleSettingsSnapshot =
        try {
            ColorOs17FeatureGate.apply(
                FluidCloudSettingsRules.normalizeContentOverlay(
                    ModuleSettingsSnapshot.readFrom(preferences),
                    fluidCloudSupported,
                ),
                colorOs17FeaturesSupported,
                cornerGestureSupported,
            ).also { isAvailable = true }
        } catch (failure: ClassCastException) {
            isAvailable = false
            ModuleLog.warn("MODULE_CONFIG_TYPE_MISMATCH", failure)
            CLOSED_DEFAULT
        } catch (failure: RuntimeException) {
            isAvailable = false
            ModuleLog.warn("MODULE_CONFIG_READ_FAILED", failure)
            CLOSED_DEFAULT
        }

    private fun notifyWatchers(next: ModuleSettingsSnapshot) {
        watchers.forEach { watcher -> watcher(next) }
    }

    private companion object {
        val CLOSED_DEFAULT = ModuleSettingsSnapshot(
            enabled = false,
            leftCornerEnabled = false,
            rightCornerEnabled = false,
        )
    }
}

/**
 * 通知中心 / 控制中心展开状态的进程内发布点。
 *
 * 隐藏图标与滚动通知分属不同包，两者都运行在系统界面进程内，经本对象传递面板是否展开：
 * 隐藏图标侧的面板比例钩子写入，滚动通知据此决定暂停或恢复滚动。写入来源有三条通道：
 * 1. ColorOS 的下拉比例回调：逐帧上报，手指开始下拉即通知暂停；
 * 2. 面板触摸兜底：手指越过位移阈值即通知暂停；
 * 3. 面板交互对象的周期采样：确认彻底收起后才允许恢复。
 *
 * 回调在主线程同步触发；订阅方只记录状态，不在此修改视图树，
 * 面板动画可能正处于 layout / draw 过程中。
 */
internal object ShadePanelState {
    private val tracker = PanelExpansionTracker()
    private val listeners = CopyOnWriteArrayList<(Boolean) -> Unit>()

    val isExpanded: Boolean
        get() = tracker.expanded

    val fraction: Float
        get() = tracker.fraction

    fun addListener(listener: (Boolean) -> Unit) {
        listeners.add(listener)
        // 订阅时补报一次当前状态，避免安装时面板恰好处于展开状态。
        runCatching { listener(tracker.expanded) }
    }

    fun removeListener(listener: (Boolean) -> Unit) {
        listeners.remove(listener)
    }

    fun onFraction(value: Float) {
        if (tracker.onFraction(value)) notifyListeners()
    }

    fun onExpanded(value: Boolean) {
        if (tracker.onExpanded(value)) notifyListeners()
    }

    private fun notifyListeners() {
        val expanded = tracker.expanded
        for (listener in listeners) {
            runCatching { listener(expanded) }
        }
    }
}
