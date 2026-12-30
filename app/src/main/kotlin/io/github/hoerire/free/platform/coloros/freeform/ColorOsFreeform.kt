package io.github.hoerire.free.platform.coloros.freeform

import io.github.hoerire.free.runtime.OemReflection
import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.runtime.ModuleEnvironmentState
import io.github.hoerire.free.runtime.OemClasses
import io.github.hoerire.free.config.KnownPackages
import io.github.hoerire.free.logic.radial.FreeformSettingsPlanPolicy
import io.github.hoerire.free.logic.window.OutsideTapDockSwipePolicy
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.ViewConfiguration
import android.view.WindowManager
import io.github.hoerire.free.apps.repository.SelectableEntry
import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.config.PinnedTarget
import io.github.hoerire.free.runtime.ProcessConfiguration
import io.github.hoerire.free.window.radial.CornerRadialOverlayView
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import io.github.hoerire.free.platform.coloros.sidebar.RadialEntry
import io.github.hoerire.free.platform.coloros.sidebar.ColorOsAppCatalog
import io.github.hoerire.free.platform.coloros.sidebar.ColorOsEntryCatalog
import io.github.hoerire.free.platform.coloros.core.ColorOsPlatform
import io.github.hoerire.free.platform.coloros.core.ScreenIdentifyAppOps
import io.github.hoerire.free.platform.coloros.core.ColorOsDisplayContentImeAccess
import io.github.hoerire.free.platform.coloros.sidebar.ColorOsFreeformMorePanel
import io.github.hoerire.free.platform.coloros.sidebar.ColorOsSidebarClient
import io.github.hoerire.free.platform.coloros.sidebar.ToolLaunchDispatcher
import android.annotation.SuppressLint
import android.hardware.input.InputManager
import android.os.HandlerThread
import android.os.Process
import android.view.Display
import android.view.InputChannel
import android.view.InputEvent
import android.view.InputEventReceiver
import android.view.MotionEvent
import java.lang.reflect.Method
import io.github.hoerire.free.gesture.PointerStreamGate
import java.lang.reflect.Proxy
import io.github.hoerire.free.gesture.AdaptiveCornerGestureConfig
import io.github.hoerire.free.gesture.CornerSide
import io.github.hoerire.free.gesture.CornerTriggerRegion
import io.github.hoerire.free.logic.radial.FreeformPilferDecision
import io.github.hoerire.free.logic.radial.FreeformPilferTracker
import io.github.hoerire.free.logic.radial.FreeformPointerSample
import io.github.hoerire.free.platform.coloros.core.RomFlavor
import android.app.ActivityOptions
import android.content.ComponentName
import android.content.Intent
import io.github.hoerire.free.logic.radial.FanLaunchAction
import io.github.hoerire.free.logic.radial.FanLaunchPolicy
import io.github.hoerire.free.logic.radial.WindowForm
import android.content.pm.PackageManager
import android.os.Bundle
import io.github.hoerire.free.logic.radial.FreeformEntryPolicy
import android.os.SystemClock
import io.github.hoerire.free.platform.coloros.core.OplusZoomWindow
import android.animation.ValueAnimator
import android.view.animation.AccelerateDecelerateInterpolator
import io.github.hoerire.free.config.RadialGroup
import io.github.hoerire.free.logic.radial.RadialSlots
import io.github.hoerire.free.window.radial.SystemMotion
import android.graphics.PixelFormat
import android.view.Gravity
import io.github.hoerire.free.logic.radial.RadialExitFallbackTracker
import io.github.hoerire.free.logic.radial.RadialExitPolicy
import io.github.hoerire.free.platform.coloros.sidebar.AppCatalogSnapshot
import android.content.BroadcastReceiver
import android.content.IntentFilter
import io.github.hoerire.free.config.SettingsBridge
import io.github.hoerire.free.config.PinnedTargetCodec
import io.github.hoerire.free.logic.radial.FreeformSenderGate
import io.github.hoerire.free.logic.radial.FreeformTaskForm
import io.github.hoerire.free.logic.radial.FreeformTaskFormPolicy
import io.github.hoerire.free.platform.coloros.sidebar.SidebarEntryProtocol
import io.github.hoerire.free.platform.coloros.sidebar.ToolLaunchPolicy
import io.github.hoerire.free.gesture.CornerGestureConfig
import io.github.hoerire.free.gesture.CornerGestureEngine
import io.github.hoerire.free.gesture.GestureAction
import io.github.hoerire.free.logic.radial.FreeformCancelWatch
import io.github.hoerire.free.logic.radial.FreeformEngineFeed
import io.github.hoerire.free.logic.radial.FreeformGestureEnginePolicy
import io.github.hoerire.free.logic.radial.FreeformGestureEventPolicy
import io.github.hoerire.free.logic.radial.FreeformGestureSessionState
import io.github.hoerire.free.logic.radial.FreeformOverlayGeometry
import io.github.hoerire.free.logic.radial.FreeformPointerAction
import io.github.hoerire.free.logic.radial.RadialHitRules
import io.github.hoerire.free.logic.radial.RadialReleaseTarget
import io.github.hoerire.free.logic.radial.RadialTouchRegionAction
import io.github.hoerire.free.platform.coloros.freeform.ColorOsFreeformPointerChannel.QueuedPointerEvent
import io.github.hoerire.free.window.radial.CornerTouchRegionView
import io.github.hoerire.free.logic.radial.DesktopSwipePanelPolicy
import io.github.hoerire.free.logic.radial.DesktopSwipePanelTracker
import io.github.hoerire.free.logic.radial.PredictiveBackDesktopTracker
import io.github.hoerire.free.logic.radial.PredictiveBackDesktopTrigger
import io.github.hoerire.free.logic.radial.FreeformDemotionPolicy
import io.github.hoerire.free.logic.radial.FreeformOrdinaryWindow
import io.github.hoerire.free.logic.radial.FreeformFormReject
import io.github.hoerire.free.logic.radial.FreeformFormSwitchPolicy
import io.github.hoerire.free.logic.radial.FreeformFormTarget
import android.content.pm.ApplicationInfo
import android.graphics.Rect
import android.os.UserHandle
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.platform.coloros.floatpanel.FloatPanelRuntime
import io.github.hoerire.free.hook.system.ImeWindowVisibility
import java.util.concurrent.ConcurrentHashMap

// ColorOS 自由窗核心：运行时实例、形态状态、环境门禁与 system_server 协调器。


/**
 * system_server 里当前生效的浮动窗口协调器。
 *
 * 协调器在 FlexibleTaskController 就绪后创建；启动链路上的一些判定（例如气泡点开新小窗
 * 前先把旧窗口退成迷你窗）发生在更早的 ActivityStarter 钩子里，需要通过这里取到实例。
 */
internal object ColorOsFreeformRuntime {
    @Volatile
    var coordinator: ColorOsFreeformCoordinator? = null
}

/**
 * 浮动窗口的系统形态状态（普通小窗 / 迷你窗 / 贴边悬挂）。
 *
 * 两条判据都来自系统自己，模块不自己造状态：
 *
 * 1. `FlexibleTaskController.isTaskInFlexibleState(task, state)`：系统查询任务当前形态的
 *    官方入口，`OutsideTapCloseHostAccess.isOrdinaryZoom` 判「普通小窗」用的就是它；
 * 2. 路径二 `Task.getWrapper().getExtImpl().getFlexibleZoomState()`：`FlexibleCaptionView`
 *    的 `isMiniZoomState` / `isMiniOrReadyState` 读的同一个字段。
 *
 * 两个都拿不到时才退回尺寸判定——「迷你窗就是最小的可见窗口」。
 *
 * 状态取值：`1` = 普通小窗，`2` = 迷你窗，`4` = 退出到贴边浮标态，`8` = ready 态（贴边悬挂）。
 */
internal object ColorOsFlexibleWindowState {

    /** 全屏任务：没有进入任何浮动形态。 */
    const val FULLSCREEN = 0

    /** 普通小窗（带标题的标准浮动窗）。 */
    const val ORDINARY = 1

    /** 迷你窗：最小的可见窗口形态。 */
    const val MINI = 2

    /** 退出到贴边浮标态（系统 exitFlexibleTask(..., 16, ...) 内 setTaskState(4)）。 */
    const val EXIT_TO_FLOAT = 4

    /** ready 态：贴边悬挂。 */
    const val READY = 8

    /** 取不到状态（厂商成员缺失、反射被拦）时的返回值。 */
    const val UNREADABLE = -1

    /** `Task.getWrapper().getExtImpl().getFlexibleZoomState()`；读不到返回 [UNREADABLE]。 */
    fun zoomStateOf(task: Any?): Int {
        if (task == null) return UNREADABLE
        return runCatching {
            val wrapper =
                OemReflection.requireMethod(task.javaClass, "getWrapper", 0).invoke(task)
                    ?: return@runCatching UNREADABLE
            val ext =
                OemReflection.requireMethod(wrapper.javaClass, "getExtImpl", 0).invoke(wrapper)
                    ?: return@runCatching UNREADABLE
            val method = OemReflection.requireMethod(ext.javaClass, "getFlexibleZoomState", 0)
            method.invoke(ext) as? Int ?: UNREADABLE
        }.getOrDefault(UNREADABLE)
    }

}

/**
 * 手势环境门禁：判断此刻是否允许呼出菜单与打开「更多」面板，并给出被拦下的具体原因。
 *
 * 只读状态：系统面板与关键系统界面是否在前台、输入法是否可见、前台应用是否在排除列表内，
 * 以及环境监视器给出的原因。实际闸门与诊断日志共用 [blockReason] 一份判定，两处不会漂移。
 *
 * @param environment 环境监视器：模块开关、横屏、游戏模式、手势导航、锁屏等状态。
 * @param currentSettings 协调器的设置快照；每次读取都取最新值。
 */
internal class ColorOsFreeformEnvironmentGate(
    private val windowController: Any,
    private val loader: ClassLoader,
    private val environment: ModuleEnvironmentState,
    private val currentSettings: () -> ModuleSettingsSnapshot,
) {
    /** 设置快照与协调器共用：每次读取都取最新值。 */
    private val lastSettings: ModuleSettingsSnapshot get() = currentSettings()
    /** 环境拒绝原因的对外入口；诊断日志直接使用同一份判定。 */
    internal fun blockReason(): String? = gestureEnvironmentBlockReason()
    /** 输入法服务实例与解析状态：「拉起键盘」判定要用它的窗口可见标志。 */
    internal var inputMethodServiceCache: Any? = null

    internal var imeAccessCache: ColorOsDisplayContentImeAccess? = null

    internal var inputMethodResolved = false

    /**
     * 手势环境被拦下的具体原因；返回 null 表示 [isGestureEnvironmentAllowed] 为真。
     *
     * 与 [isGestureEnvironmentAllowed] 共用同一份判定：既用于实际闸门，也用于诊断日志，
     * 避免"日志说被拦但看不出是哪一条规则"或两处判定漂移。不含任何凭据/用户输入。
     */
    internal fun gestureEnvironmentBlockReason(): String? {
        // 与 ModuleEnvironmentState.isGestureAllowed 一致：系统面板（最近任务/负一屏）优先拦截。
        if (environment.isSystemPanelForeground()) return "SYSTEM_PANEL_FOREGROUND"
        if (isCriticalSystemUiForeground()) return "CRITICAL_FOREGROUND"
        // 拉起键盘：输入法弹出时暂停菜单，否则打字时从底角起手会误触。
        if (lastSettings.pauseInKeyboard && isInputMethodVisible()) return "KEYBOARD_SHOWN"
        // 排除列表命中时不接管手势：不是「呼出后再关闭」，而是保持系统原样。
        val foreground = focusedWindowPackage()
        if (lastSettings.isBlacklisted(foreground)) return "BLACKLISTED_" + (foreground ?: "unknown")
        // 模块开关 / 环境监控 / 横屏 / 游戏模式 / 手势导航 / 锁屏：给出具体原因。
        environment.gestureBlockReason(refreshKeyguard = true)?.let { return it }
        return null
    }

    internal fun isGestureEnvironmentAllowed(): Boolean =
        gestureEnvironmentBlockReason() == null

    internal fun isDynamicEnvironmentAllowed(): Boolean =
        environment.isGestureAllowed() &&
            !(lastSettings.pauseInKeyboard && isInputMethodVisible())

    internal fun isInputMethodVisible(): Boolean {
        // 主判据：WMS 里那个 IME 窗口。窗外关闭（OutsideTapClose）用的就是这条链路。
        // isVisible() 返回 false 时不能直接早退：动画/过渡中 WindowState 可能暂时报不可见，
        // 仍要继续查 IMMS 的 mImeWindowVis / mInputShown / 可见高度，否则输入法门禁会漏放。
        inputMethodWindowState()?.let { window ->
            if ((OemReflection.callNoArg(window, "isVisible") as? Boolean) == true) return true
        }
        val service = inputMethodService()
        if (service != null) {
            (OemReflection.readField(service, "mImeWindowVis") as? Int)?.let {
                if ((it and IME_VISIBLE_BIT) != 0) return true
            }
            (OemReflection.readField(service, "mInputShown") as? Boolean)?.let {
                if (it) return true
            }
            val height =
                OemReflection.call(service, "getInputMethodWindowVisibleHeight") as? Int
                    // 带 userId 的重载：系统进程按用户 0（主用户）查询；多用户不属于模块侧的目标场景。
                    ?: OemReflection.call(service, "getInputMethodWindowVisibleHeight", 0) as? Int
            if (height != null && height > 0) return true
        }
        return runCatching { ImeWindowVisibility.isVisible() }.getOrDefault(false)
    }

    /**
     * 输入法可见或输入法处于激活/编辑状态；手势横条轻击、底角手势与贴边收窗一律回避。
     *
     * 输入法激活（IME_ACTIVE / mInputShown / isInputMethodShown / isAcceptingText）覆盖
     * 键盘动画、收起瞬间与实体键盘等「窗口未可见但仍在输入」的场景。
     */
    internal fun isInputMethodActive(): Boolean {
        if (isInputMethodVisible()) return true
        val service = inputMethodService()
        if (service != null) {
            (OemReflection.readField(service, "mImeWindowVis") as? Int)?.let {
                if ((it and IME_ACTIVE_BIT) != 0) return true
            }
            (OemReflection.readField(service, "mInputShown") as? Boolean)?.let {
                if (it) return true
            }
            val internal =
                runCatching {
                    val type = loader.loadClass(INPUT_METHOD_INTERNAL_CLASS)
                    val localServices = loader.loadClass(LOCAL_SERVICES_CLASS)
                    localServices.getMethod("getService", Class::class.java).invoke(null, type)
                }.getOrNull()
            if ((OemReflection.callNoArg(internal, "isInputMethodShown") as? Boolean) == true) return true
        }
        return runCatching { ImeWindowVisibility.isActive() }.getOrDefault(false)
    }

    /** 系统转场是否正在进行（WMS TransitionController 任一活动/收集/播放/排队/收尾转场）。 */
    internal fun isSystemTransitioning(): Boolean = systemTransitionBusyReason().isNotEmpty()

    /**
     * 系统转场忙的原因；空串表示 TransitionController 当前没有活动/收集/播放/等待/排队/
     * 收尾中的转场（mFinishingTransition 覆盖 finishTransition 应用收尾事务的窗口）。
     *
     * 只读 WMS 字段，不持锁；反射缺失按「空闲」降级，避免宿主字段差异卡死手势。
     */
    internal fun systemTransitionBusyReason(): String {
        val wms =
            try {
                readWindowManagerService()
            } catch (_: ReflectiveOperationException) {
                return ""
            } catch (_: RuntimeException) {
                return ""
            }
        val controller =
            OemReflection.readField(wms, "mTransitionController")
                ?: OemReflection.readField(wms, "mWindowOrganizerController")?.let {
                    OemReflection.readField(it, "mTransitionController")
                }
                ?: return ""
        if (OemReflection.readField(controller, "mCollectingTransition") != null) return "collecting"
        if (OemReflection.readField(controller, "mActiveTransition") != null) return "active"
        if (OemReflection.readField(controller, "mFinishingTransition") != null) return "finishing"
        if ((OemReflection.readField(controller, "mPlayingTransitions") as? Collection<*>)?.isNotEmpty() == true) {
            return "playing"
        }
        if ((OemReflection.readField(controller, "mWaitingTransitions") as? Collection<*>)?.isNotEmpty() == true) {
            return "waiting"
        }
        if ((OemReflection.readField(controller, "mQueuedTransitions") as? Collection<*>)?.isNotEmpty() == true) {
            return "queued"
        }
        if ((OemReflection.callNoArg(controller, "isPlaying") as? Boolean) == true) return "isPlaying"
        if ((OemReflection.callNoArg(controller, "isCollecting") as? Boolean) == true) return "isCollecting"
        return ""
    }

    /** 焦点窗口是否全屏（windowingMode 为 1/0）；取不到时保守返回 false。 */
    internal fun isFocusedWindowFullscreen(): Boolean {
        val window = focusedWindow() ?: return false
        val mode = OemReflection.callNoArg(window, "getWindowingMode") as? Int ?: return false
        return mode == WINDOWING_MODE_FULLSCREEN || mode == WINDOWING_MODE_UNDEFINED
    }

    /** 顶层显示内容里的 IME 窗口（WindowState）；取不到返回 null。 */
    internal fun inputMethodWindowState(): Any? =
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
    internal fun imeAccess(): ColorOsDisplayContentImeAccess {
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
    internal fun inputMethodService(): Any? {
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

    internal fun isCriticalSystemUiForeground(): Boolean {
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
    internal fun topRunningPackage(): String? {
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

    internal fun focusedWindowPackage(): String? {
        val window = focusedWindow() ?: return null
        return try {
            OemReflection.requireMethod(window.javaClass, "getOwningPackage", 0).invoke(window) as? String
        } catch (_: ReflectiveOperationException) {
            null
        } catch (_: RuntimeException) {
            null
        }
    }

    internal fun focusedWindow(): Any? = try {
        val root = OemReflection.readField(readWindowManagerService(), "mRoot") ?: return null
        val display = OemReflection.requireMethod(root.javaClass, "getTopFocusedDisplayContent", 0).invoke(root) ?: return null
        OemReflection.readField(display, "mCurrentFocus")
    } catch (_: ReflectiveOperationException) { null }
      catch (_: RuntimeException) { null }

    internal fun readWindowManagerService(): Any {
        val atms = OemReflection.readField(windowController, "mAtms") ?: throw NoSuchFieldException("mAtms")
        return OemReflection.readField(atms, "mWindowManager") ?: throw NoSuchFieldException("mWindowManager")
    }

    private companion object {
        /** 系统输入法服务与 LocalServices：取真实实例读 IME 窗口可见状态。 */
        const val INPUT_METHOD_SERVICE_CLASS =
            "com.android.server.inputmethod.InputMethodManagerService"
        const val INPUT_METHOD_INTERNAL_CLASS =
            "com.android.server.inputmethod.InputMethodManagerInternal"
        const val LOCAL_SERVICES_CLASS = "com.android.server.LocalServices"
        /** InputMethodManager.IME_VISIBLE / IME_ACTIVE：mImeWindowVis 的低两位。 */
        const val IME_VISIBLE_BIT = 1
        const val IME_ACTIVE_BIT = 2
        /** WindowManager 全屏/未指定 windowingMode。 */
        const val WINDOWING_MODE_UNDEFINED = 0
        const val WINDOWING_MODE_FULLSCREEN = 1
        val CRITICAL_PACKAGES =
            setOf(
                KnownPackages.SYSTEM_UI,
                "com.android.permissionwindowController",
                "com.google.android.permissionwindowController",
                "com.android.packageinstaller",
            )
    }
}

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
    /** 「手势横条·轻击」选贴边浮标时的执行入口：先回桌面，转场后再收窗；由贴边收窗执行器提供。 */
    private val startHomeThenDock: (packageName: String, taskId: Int, userId: Int?) -> Boolean =
        { _, _, _ -> false },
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

    /** 后台管理卡片菜单的 per-uid 静音台账：不随设置开关重置，任务关闭时自动恢复音量。 */
    private val windowMuteLedger = ColorOsWindowMuteLedger(context, handler)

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

    /** 手势横条·轻击：SystemUI 广播到达后在主线程执行，自己再做一遍完整门禁。 */
    private val gestureBarTapHandler: GestureBarActionHandler =
        GestureBarActionHandler(
            handler = handler,
            logger = logger,
            debug = ::debug,
            taskReader = taskReader,
            windowActions = windowActions,
            gate = gate,
            environment = environment,
            currentSettings = { lastSettings },
            modulePanelOpen = { overlay != null || sidebar.isPanelActive() || sidebar.isPending },
            startHomeThenDock = startHomeThenDock,
        )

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
            onGestureBarTapAction = { gestureBarTapHandler.onGestureBarTap() },
            // 这两个回调由接收器投递到主线程后调用，这里直接执行，不重复投递。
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
            onWindowPointerEvent = { event, generation -> monitorDispatch.onWindowPointerEvent(event, generation) },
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
            gestureAllowed = { gate.isGestureEnvironmentAllowed() },
            desktopGestures = desktopGestures,
            pointerChannel = pointerChannel,
            gestureSession = gestureSession,
            overlayHost = overlayHost,
            handler = handler,
            debug = ::debug,
            currentSettings = { lastSettings },
            touchSlop = touchSlop,
            imeActive = { gate.isInputMethodActive() },
            systemTransitioning = { gate.isSystemTransitioning() || windowActions.isSwitchToZoomAnimating() },
            focusedFullscreen = { gate.isFocusedWindowFullscreen() },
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
            receivers.registerGestureBarTapObserver()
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
        // 「拉起键盘」是否真的到了本进程：设置推送/落地的诊断（诊断模式）。
        trace("SYSTEM_SETTINGS_APPLIED_pkb" + settings.pauseInKeyboard)
        // 模块停用或后台管理关闭时把还静着的应用恢复回去，否则会永久没声音。
        if (!settings.enabled || !settings.floatPanelActive) windowMuteLedger.releaseAll()
        // 命中范围预览刻意不压暗设置页：设置推送不能在拖动期间把遮罩加回来。
        if (overlay?.isPreviewMode() != true) {
            overlay?.setBackdropAlpha(ModulePreferences.backdropShadeAlpha(settings.backdropLevel))
        }
        overlay?.setHideMore(settings.radialHideMore)
        // monitor 的消费者不止底角菜单：桌面手势、桌面返回手势（都在 system_server 输入通道里判定）
        // 也挂在同一条流上。任一需要就保持注册；底角关掉时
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

    /** 浮标收纳菜单：查询该任务所属应用当前是否处于本模块的 per-uid 静音态。 */
    internal fun isWindowMuted(task: Any?): Boolean = windowMuteLedger.isMuted(task)

    /**
     * 浮标收纳菜单：切换该任务所属应用的 per-uid 静音（per-uid 音量台账 + WindowMuteEvents
     * 自动恢复）。返回切换后的静音状态；无法解析任务/uid 或音频接口失败返回 null。
     */
    internal fun toggleWindowMute(task: Any?): Boolean? = windowMuteLedger.toggleMute(task)

    /**
     * 浮标收纳显示前收起底角菜单与「更多」面板：两块模块浮层互斥，后触发的面板优先。
     * 只在主线程调用；返回是否确实收起了正在显示/准备中的浮层。
     */
    internal fun dismissForFloatPanel(): Boolean {
        val showing = overlay != null || sidebar.isPanelActive() || sidebar.isPending
        sidebar.cancel()
        resetActiveGestureState()
        overlayHost.removeOverlay()
        return showing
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

// ColorOS 自由窗输入链路：输入监视器、输入通道与监视线程事件分发。


/**
 * system_server 全量 InputMonitor（free-corner）的启用策略与抢流门禁（纯逻辑）。
 *
 * 产品定位以贴边后台挂机为主，悬浮 UI 只是收纳管理：不为附加的底角手势让一条全量
 * InputMonitor 长期挂在 system_server 上抢流。默认关闭该路径，改用 WMS 旁观者指针监听
 * （菜单/桌面手势仍工作，但不再 pilferPointers 抢走前台应用或输入法的触摸）；
 * 即便将来重新启用，也必须满足「底角起手 + 手势门禁 + 非输入法/输入激活 + 非转场 +
 * 前台全屏」才允许抢流。
 */
internal object FreeformSystemInputMonitorPolicy {
    /** 默认禁用全量 InputMonitor 抢流路径；仅显式启用时才在 ColorOS 17+ 使用。 */
    const val SYSTEM_INPUT_MONITOR_DEFAULT_ENABLED = false

    fun useSystemMonitor(
        colorOs17OrNewer: Boolean,
        enabled: Boolean = SYSTEM_INPUT_MONITOR_DEFAULT_ENABLED,
    ): Boolean = enabled && colorOs17OrNewer

    fun canPilfer(
        cornerStream: Boolean,
        cornerInteractionActive: Boolean,
        gestureAllowed: Boolean,
        imeActive: Boolean,
        systemTransitioning: Boolean,
        focusedFullscreen: Boolean,
    ): Boolean =
        cornerStream &&
            cornerInteractionActive &&
            gestureAllowed &&
            !imeActive &&
            !systemTransitioning &&
            focusedFullscreen
}

/**
 * system_server 进程内的 gesture monitor。
 *
 * 为什么必须在本进程：`pilferPointers()` 抢下的只是"这一个 monitor 通道"，事件继续投递给
 * 本进程。monitor 如果建在 SystemUI，抢完之后 MOVE 全落在另一个进程，system_server 里的
 * 底角手势会话（`ColorOsFreeformGestureSession`）只收到 DOWN，手势引擎停在待命阶段，菜单不激活
 * （表现为角区手势间歇性无法激活）。
 *
 * 硬性约束：
 * 1. 每个事件分支都必须 finishInputEvent，否则这条通道会被判 not responsive；
 * 2. 建立失败必须把系统侧通道 dispose 掉，绝不留一条没人读的活通道；
 * 3. 任何异常都不得向外抛出：system_server 内一次崩溃的影响范围过大；
 * 4. 通道建立与销毁必须成对，否则残留的活通道会继续消耗输入事件。
 */
@SuppressLint("PrivateApi", "DiscouragedPrivateApi")
internal class SystemServerGestureMonitor(
    private val context: Context,
    private val onEvent: (MotionEvent) -> Boolean,
    private val logger: (priority: Int, code: String, throwable: Throwable?) -> Unit,
) {
    private val inputManager: InputManager? =
        runCatching { context.getSystemService(InputManager::class.java) }.getOrNull()

    private val monitorGestureInput: Method? =
        runCatching {
            InputManager::class.java
                .getMethod("monitorGestureInput", String::class.java, Integer.TYPE)
                .apply { isAccessible = true }
        }.getOrNull()

    private val getInputChannel: Method? =
        runCatching {
            INPUT_MONITOR_CLASS.getMethod("getInputChannel").apply { isAccessible = true }
        }.getOrNull()

    private val pilferPointers: Method? =
        runCatching {
            INPUT_MONITOR_CLASS.getMethod("pilferPointers").apply { isAccessible = true }
        }.getOrNull()

    private val lock = Any()
    private var thread: HandlerThread? = null
    private var monitor: Any? = null
    private var receiver: InputEventReceiver? = null
    private var inputChannel: InputChannel? = null
    private var monitorHandler: Handler? = null
    @Volatile private var active = false
    @Volatile private var stopping = false
    private var pilferCount = 0L
    @Volatile private var pilferActive = false
    private var downCount = 0L
    private var moveCount = 0L

    /** 高频触摸诊断节流：同窗口内只放行一次（慢处理事件强制放行），放行时带被合并次数。 */
    private val touchLogThrottle = io.github.hoerire.free.log.LogThrottle()
    private val sessionLogThrottle = io.github.hoerire.free.log.LogThrottle()

    /** 建 monitor；返回 false 表示没建起来，调用方自行回退。 */
    fun start(name: String): Boolean {
        synchronized(lock) {
            if (active && receiver != null) return true
            if (stopping) return false
        }
        val manager = inputManager ?: return fail("MONITOR_INPUT_MANAGER_MISSING")
        val monitorMethod = monitorGestureInput ?: return fail("MONITOR_API_MISSING")
        val channelMethod = getInputChannel ?: return fail("MONITOR_CHANNEL_API_MISSING")
        val pilferMethod = pilferPointers ?: return fail("MONITOR_PILFER_API_MISSING")

        var worker: HandlerThread? = null
        var created: Any? = null
        var createdChannel: InputChannel? = null
        var createdReceiver: InputEventReceiver? = null
        var createdHandler: Handler? = null
        return try {
            val started = HandlerThread(THREAD_NAME, Process.THREAD_PRIORITY_DISPLAY).apply { start() }
            worker = started
            val workerHandler = Handler(started.looper)
            createdHandler = workerHandler
            created = monitorMethod.invoke(manager, name, Display.DEFAULT_DISPLAY)
            val rawChannel = channelMethod.invoke(created)
            val channel = rawChannel as? InputChannel
            if (channel == null) {
                // 通道对象不是 InputChannel 或为空：同时释放原始对象与 monitor 可能持有的通道。
                releaseQuietly(rawChannel)
                releaseChannelOf(created, channelMethod)
                runCatching { workerHandler.looper.quitSafely() }
                runCatching { started.quitSafely() }
                fail("MONITOR_CHANNEL_MISSING")
            } else {
                createdChannel = channel
                val newReceiver =
                    object : InputEventReceiver(channel, started.looper) {
                        override fun onInputEvent(event: InputEvent) {
                            var handled = false
                            try {
                                // stop() 已经发起时不再分发，但仍走 finally 结算这条事件。
                                if (active && !stopping) {
                                    val motion = event as? MotionEvent
                                    if (motion != null) handled = dispatch(motion, pilferMethod)
                                }
                            } catch (error: RuntimeException) {
                                logger(Log.WARN, MONITOR_TAG, error)
                            } catch (error: LinkageError) {
                                logger(Log.WARN, MONITOR_TAG, error)
                            } finally {
                                try {
                                    finishInputEvent(event, handled)
                                } catch (_: IllegalArgumentException) {
                                    // 通道已释放。
                                }
                            }
                        }
                    }
                createdReceiver = newReceiver
                synchronized(lock) {
                    if (stopping) {
                        // stop() 与 start() 竞态：同样在监视线程上 dispose，再退出线程。
                        scheduleTeardown(workerHandler, started, newReceiver, channel)
                        thread = null
                        monitor = null
                        receiver = null
                        inputChannel = null
                        monitorHandler = null
                        active = false
                        worker = null
                        created = null
                        createdChannel = null
                        createdReceiver = null
                        return false
                    }
                    thread = started
                    monitor = created
                    receiver = newReceiver
                    inputChannel = channel
                    monitorHandler = workerHandler
                    active = true
                }
                logger(Log.INFO, "MONITOR_READY_" + name, null)
                true
            }
        } catch (error: Throwable) {
            // monitor/接收器可能已在系统侧建成：只退线程会残留一条没人读的活通道。
            if (createdChannel == null && created != null) {
                createdChannel = runCatching { channelMethod.invoke(created) as? InputChannel }.getOrNull()
            }
            if (worker != null && createdHandler != null) {
                scheduleTeardown(createdHandler, worker, createdReceiver, createdChannel)
            } else {
                runCatching { createdReceiver?.dispose() }
                runCatching { createdChannel?.dispose() }
                runCatching { worker?.quitSafely() }
            }
            synchronized(lock) {
                thread = null
                monitor = null
                receiver = null
                inputChannel = null
                monitorHandler = null
                active = false
            }
            logger(Log.WARN, MONITOR_TAG, error)
            false
        }
    }

    /**
     * 停止监视器：状态先同步摘除，再在监视线程 dispose InputEventReceiver 并退出。
     *
     * InputEventReceiver 必须在创建它的 looper 线程 dispose；投递到该 looper 的收尾 Runnable
     * 会排在正在处理的事件之后，因此 onInputEvent 已经执行完 finally 的 finishInputEvent，
     * 不会出现 InputDispatcher 永远等不到结算而触发 "free-corner is not responding" 的 ANR。
     * 线程已退出或投递失败时才退化为当前线程直接释放。
     */
    fun stop() {
        val currentWorker: HandlerThread?
        val currentHandler: Handler?
        val currentReceiver: InputEventReceiver?
        val currentChannel: InputChannel?
        synchronized(lock) {
            if (!active && receiver == null && thread == null && inputChannel == null) return
            active = false
            stopping = true
            currentWorker = thread
            currentHandler = monitorHandler
            currentReceiver = receiver
            currentChannel = inputChannel
            thread = null
            monitor = null
            receiver = null
            inputChannel = null
            monitorHandler = null
        }
        pilferActive = false
        if (currentWorker != null && currentHandler != null) {
            scheduleTeardown(currentHandler, currentWorker, currentReceiver, currentChannel)
        } else {
            runCatching { currentReceiver?.dispose() }
            runCatching { currentChannel?.dispose() }
            runCatching { currentWorker?.quitSafely() }
        }
    }

    /** 在监视线程上释放接收器与通道，再让该 looper 退出；保证没有 in-flight 事件。 */
    private fun scheduleTeardown(
        handler: Handler,
        worker: HandlerThread,
        receiver: InputEventReceiver?,
        channel: InputChannel?,
    ) {
        val teardown =
            Runnable {
                // 同一 looper 上：前一条 onInputEvent 的 finally 已调用 finishInputEvent。
                runCatching { receiver?.dispose() }
                runCatching { channel?.dispose() }
                runCatching { worker.quit() }
            }
        val posted =
            runCatching { worker.isAlive && handler.post(teardown) }.getOrDefault(false)
        if (!posted) {
            runCatching { receiver?.dispose() }
            runCatching { channel?.dispose() }
            runCatching { worker.quitSafely() }
        }
    }

    private fun releaseChannelOf(monitor: Any?, channelMethod: Method) {
        if (monitor == null) return
        runCatching { channelMethod.invoke(monitor) }.getOrNull()?.let(::releaseQuietly)
    }

    /**
     * 交给协调器处理，并在"确认是角落斜推"的那一帧把流抢过来。
     *
     * 抢流不可逆：DOWN 即抢会连带丢弃普通点击（1081 的问题）。因此仅当协调器判定
     * 引擎已 Activate 的那一帧才抢；抬手/取消时复位。
     */
    private fun dispatch(event: MotionEvent, pilferMethod: Method): Boolean {
        val startedAt = android.os.SystemClock.uptimeMillis()
        // 诊断计数器：只累加，不输出。真正要看时再开「诊断模式」。
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> downCount++
            MotionEvent.ACTION_MOVE -> moveCount++
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (io.github.hoerire.free.log.VerboseLog.enabled) {
                    val suffix =
                        sessionLogThrottle.take(
                            "MONITOR_SESSION_END",
                            android.os.SystemClock.uptimeMillis(),
                            TOUCH_LOG_INTERVAL_MS,
                        )
                    if (suffix != null) {
                        logger(
                            Log.DEBUG,
                            "MONITOR_SESSION_END_" + (if (pilferActive) "PILFERED" else "PASSIVE") +
                                "_down=" + downCount + "_move=" + moveCount + suffix,
                            null,
                        )
                    }
                }
            }
        }
        val wantsPilfer = onEvent(event)
        // 触摸诊断：抬手/按下各一行，慢处理（>=8ms）也记一行。
        // 用于判断「首次点按是否到达该通道、是否在此处被拖慢」。
        if (io.github.hoerire.free.log.VerboseLog.enabled) {
            val cost = android.os.SystemClock.uptimeMillis() - startedAt
            if (event.actionMasked == MotionEvent.ACTION_DOWN ||
                event.actionMasked == MotionEvent.ACTION_UP ||
                event.actionMasked == MotionEvent.ACTION_CANCEL ||
                cost >= SLOW_DISPATCH_MS
            ) {
                // 慢处理强制放行（保留逐次记录），普通触摸按窗口聚合，放行行带 _x<次数>。
                val suffix =
                    touchLogThrottle.take(
                        "SYSTEM_TOUCH",
                        android.os.SystemClock.uptimeMillis(),
                        TOUCH_LOG_INTERVAL_MS,
                        force = cost >= SLOW_DISPATCH_MS,
                    )
                if (suffix != null) {
                    logger(
                        Log.DEBUG,
                        "SYSTEM_TOUCH_a" + event.actionMasked +
                            "_x" + event.rawX.toInt() + "_y" + event.rawY.toInt() +
                            "_cost" + cost + "_pc" + event.pointerCount +
                            "_p" + (if (wantsPilfer) 1 else 0) + suffix,
                        null,
                    )
                }
            }
        }
        if (wantsPilfer && !pilferActive && !stopping) {
            val instance = monitor ?: return false
            try {
                pilferMethod.invoke(instance)
                pilferActive = true
                pilferCount++
                if (io.github.hoerire.free.log.VerboseLog.enabled) {
                    logger(Log.DEBUG, "MONITOR_PILFER_OK_count=" + pilferCount, null)
                }
            } catch (error: ReflectiveOperationException) {
                logger(Log.WARN, MONITOR_TAG, error)
                return false
            } catch (error: RuntimeException) {
                logger(Log.WARN, MONITOR_TAG, error)
                return false
            }
        }
        if (event.actionMasked == MotionEvent.ACTION_UP ||
            event.actionMasked == MotionEvent.ACTION_CANCEL
        ) {
            pilferActive = false
        }
        return pilferActive
    }

    private fun releaseQuietly(channel: Any?) {
        if (channel == null) return
        runCatching { channel.javaClass.getMethod("dispose").invoke(channel) }
    }

    private fun fail(code: String): Boolean {
        logger(Log.WARN, code, null)
        return false
    }

    private companion object {
        const val MONITOR_TAG = io.github.hoerire.free.log.ModuleLog.TAG

        /** 单帧处理超过这个毫秒数就打一行诊断（触摸卡顿定位）。 */
        const val SLOW_DISPATCH_MS = 8L
        const val TOUCH_LOG_INTERVAL_MS = 5_000L
        const val THREAD_NAME = "Free-corner-system"
        val INPUT_MONITOR_CLASS: Class<*> = Class.forName("android.view.InputMonitor")
    }
}

/**
 * 输入通道：system_server 输入监视器与 WMS 指针监听的注册、注销，以及角区指针流的排队。
 *
 * 监视器线程只做入队，事件在主线程逐个处理；MOVE 事件只保留最新的一帧。
 * 输入通道重新注册后代次递增，旧代次的排队事件一律丢弃。
 *
 * @param windowManagerService 宿主的 WindowManagerService；WMS 监听的注册与注销需要它。
 * @param onMonitorEvent 输入监视器收到的一帧指针事件；返回这一帧是否抢流。
 * @param onWindowPointerEvent WMS 指针监听收到的一帧事件；监听只观察，不抢流。
 * @param onQueuedEvent 主线程处理一条排队事件。
 */
internal class ColorOsFreeformPointerChannel(
    private val context: Context,
    private val loader: ClassLoader,
    private val handler: Handler,
    private val logger: (priority: Int, code: String, throwable: Throwable?) -> Unit,
    private val debug: (String) -> Unit,
    private val windowManagerService: () -> Any,
    private val onMonitorEvent: (event: MotionEvent, generation: Long) -> Boolean,
    private val onWindowPointerEvent: (event: MotionEvent, generation: Long) -> Unit,
    private val onQueuedEvent: (event: QueuedPointerEvent) -> Unit,
) {
    private var pointerListener: Any? = null

    private var gestureMonitor: SystemServerGestureMonitor? = null

    @Volatile
    internal var pointerRegistered = false

    @Volatile
    internal var pointerGeneration = 0L

    private val pointerQueueLock = Any()

    private val pointerStreamGate = PointerStreamGate()

    private var pendingMove: QueuedPointerEvent? = null

    private var movePosted = false

    internal fun registerPointerListener() {
        if (pointerRegistered) return
        val generation = pointerGeneration
        // system_server 全量 InputMonitor（free-corner）默认禁用：它只为底角手势/附加手势
        // 挂在输入分发上，既是 pilferPointers 抢流源，也是输入通道不释放时卡死所有触摸的 ANR 源。
        // 产品定位以贴边后台挂机为主，不为附加功能干扰桌面/输入法/前台应用。
        // 默认走 WMS 旁观者指针监听（只观察、不抢流、不持有自建 InputEventReceiver）：
        // 菜单与桌面手势仍可识别，但不再抢走应用/输入法的触摸。
        if (FreeformSystemInputMonitorPolicy.useSystemMonitor(RomFlavor.isColorOs17OrNewer) &&
            startSystemGestureMonitor(generation)
        ) {
            return
        }
        if (RomFlavor.isColorOs17OrNewer) {
            logger(Log.INFO, "SYSTEM_GESTURE_MONITOR_DISABLED_WMS_FALLBACK", null)
        }
        registerWindowPointerListener(generation)
    }

    /** 建 system_server 侧 monitor；失败返回 false，调用方回退到 WMS 旁观者。 */
    internal fun startSystemGestureMonitor(generation: Long): Boolean {
        val monitor = SystemServerGestureMonitor(
            context = context,
            onEvent = { event -> onMonitorEvent(event, generation) },
            logger = { priority, code, throwable -> logger(priority, code, throwable) },
        )
        if (!monitor.start(MONITOR_NAME)) return false
        gestureMonitor = monitor
        pointerRegistered = true
        debug("SYSTEM_GESTURE_MONITOR_ACTIVE")
        return true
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
                            if (event != null) onWindowPointerEvent(event, generation)
                            null
                        }
                        "hashCode" -> System.identityHashCode(proxy)
                        "equals" -> proxy === args?.firstOrNull()
                        "toString" -> "FreePointerListener"
                        else -> null
                    }
                }
            val windowManagerService = windowManagerService()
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

    internal fun enqueuePointerEvent(event: MotionEvent, generation: Long) {
        if (!pointerRegistered || generation != pointerGeneration) return
        val stream = if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            pointerStreamGate.begin()
        } else {
            pointerStreamGate.current()
        }
        // DOWN 仍用于取消待执行动作；主线程排除底角手势后才停止复制该流的后续事件。
        if (event.actionMasked != MotionEvent.ACTION_DOWN && !pointerStreamGate.shouldForward(stream)) return
        val copy = QueuedPointerEvent(MotionEvent.obtain(event), generation, stream)
        if (event.actionMasked != MotionEvent.ACTION_MOVE) {
            val precedingMove =
                synchronized(pointerQueueLock) {
                    pendingMove.also { pendingMove = null }
                }
            handler.post {
                precedingMove?.let { onQueuedEvent(it) }
                onQueuedEvent(copy)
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
        onQueuedEvent(event)
    }

    internal fun unregisterPointerListener(onUnregisterStarted: () -> Unit) {
        // 顺序：先递增代次并摘掉 registered，令监视线程/旁观者回调立刻丢弃旧代事件；
        // 再在主线程清队列并请求停止 monitor（实际 dispose 投递到监视线程，等待 in-flight
        // finishInputEvent 完成后退出）；最后注销 WMS 指针监听。
        pointerGeneration++
        pointerRegistered = false
        onUnregisterStarted()
        pointerStreamGate.reset()
        clearPendingMove()
        val monitor = gestureMonitor
        gestureMonitor = null
        monitor?.stop()
        val listener = pointerListener ?: return
        try {
            val windowManagerService = windowManagerService()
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

    internal data class QueuedPointerEvent(val event: MotionEvent, val generation: Long, val stream: Long)

    private fun logPointerRemovalFailure(throwable: Throwable) {
        logger(Log.WARN, "SYSTEM_POINTER_LISTENER_REMOVE_FAILED", throwable)
    }


    /** 这条排队事件是否仍属于当前注册代次。 */
    internal fun isCurrent(generation: Long): Boolean = generation == pointerGeneration && pointerRegistered

    /** 回调是否仍属于当前注册代次（注销后旧代事件一律丢弃，不再触发任何手势）。 */
    internal fun isCurrentGeneration(generation: Long): Boolean = generation == pointerGeneration

    /** 主线程排除底角手势后，后续事件是否还要继续复制给引擎。 */
    internal fun shouldForward(stream: Long): Boolean = pointerStreamGate.shouldForward(stream)

    /** 这条指针流不再转发。 */
    internal fun ignore(stream: Long) {
        pointerStreamGate.ignore(stream)
    }

    private companion object {
        const val MONITOR_NAME = "free-corner"
    }
}

/**
 * 监视线程上的事件分发：system_server 输入监视器收到的每一帧指针事件先到这里。
 *
 * 分发顺序固定，前一环节接手后不再进入后续环节：
 * - 桌面返回手势接手的指针流整条放行给系统：不抢流、不注入取消，SystemUI 的原生侧滑预览继续收到事件；
 * - 桌面「上下滑动」命中时由监视器抢流，桌面收到 CANCEL、不会停在半开抽屉；
 * - 其余事件先喂给原始指针流（菜单外点击、角区归属），再回答「这一帧抢不抢」。
 *
 * 抢流判定的状态机在 logic/FreeformPilferTracker，本实现只读取设置、环境与指针位置。
 *
 * 线程：只在本进程的输入监视器线程上运行。监视器必须建在本进程：抢流抢下的只是这一条监视器通道，
 * 事件继续投递给本进程。这里不执行浮层操作：菜单之外的按下经 Handler 投递到主线程，
 * 角区指针流交给输入通道排队、在主线程消费。
 *
 * @param gestureAllowed 手势环境门禁（与菜单会话同一口径）：抢流判定只在门禁放行时开始。
 * @param desktopGestures 桌面返回手势与桌面「上下滑动」的识别。
 * @param pointerChannel 输入通道；底角起手的指针流经它排队。
 * @param gestureSession 底角手势会话；抢流成功时记下待消费的激活，指针流被桌面手势接手时丢弃它。
 * @param handler 主线程的 Handler；菜单之外的按下经它投递。
 * @param currentSettings 协调器的设置快照；每次读取都取最新值。
 * @param touchSlop 系统的 touchSlop（像素），抢流判定的手势参数输入之一。
 * @param imeActive 输入法可见或激活：为真时不识别底角菜单、不抢流，避免键盘底部角落被抢。
 * @param systemTransitioning 系统转场进行中：为真时不识别底角菜单、不抢流。
 * @param focusedFullscreen 焦点窗口是否全屏：非全屏时不抢流。
 */
internal class ColorOsFreeformMonitorDispatch(
    private val context: Context,
    private val environment: ModuleEnvironmentState,
    private val gestureAllowed: () -> Boolean,
    private val desktopGestures: ColorOsFreeformDesktopGestures,
    private val pointerChannel: ColorOsFreeformPointerChannel,
    private val gestureSession: ColorOsFreeformGestureSession,
    private val overlayHost: ColorOsFreeformOverlayHost,
    private val handler: Handler,
    private val debug: (String) -> Unit,
    private val currentSettings: () -> ModuleSettingsSnapshot,
    private val touchSlop: Float,
    private val imeActive: () -> Boolean = { false },
    private val systemTransitioning: () -> Boolean = { false },
    private val focusedFullscreen: () -> Boolean = { false },
) {
    /** 设置快照与协调器共用：每次读取都取最新值。 */
    private val lastSettings: ModuleSettingsSnapshot get() = currentSettings()

    /** 当前这条指针流是不是从底角起手的；监视线程读写。 */
    @Volatile private var cornerStream = false

    /** 本流按下时输入法/转场门禁是否命中；命中时整条流只结算、不识别、不抢流。 */
    @Volatile private var streamInputBlocked = false

    /** 输入法可见/激活或系统转场中：不识别角区菜单、不观察原始指针、不抢流。 */
    private fun inputBlocked(): Boolean =
        runCatching { imeActive() || systemTransitioning() }.getOrDefault(false)

    /** 与菜单引擎分开的一份抢流判定实例：只在监视线程同步运行，专门回答「这一帧能不能抢流」。 */
    private val pilferTracker = FreeformPilferTracker()

    /**
     * 输入监视器收到的一帧指针事件；只在监视线程调用，返回这一帧是否抢流。
     *
     * 桌面返回手势优先：桌面没有返回目标，系统不会开始返回手势，需要本进程补认。
     * 桌面路径全程不抢流、不注入取消：SystemUI 的原生侧滑预览继续收到事件，由系统
     * 照常维持与收起。越过阈值的那一帧就做前置校验并立即执行动作（与手势内一致），
     * 之后只清理、不重复触发。从桌面路径接手的整条指针流都归它（[ColorOsFreeformDesktopGestures.desktopBackStream]），
     * 即使中途因前置条件失效退出跟踪，也不再落到底角逻辑或抢流：抢流会立即取消系统原生预览。
     */
    internal fun onMonitorEvent(event: MotionEvent, generation: Long): Boolean {
        if (!pointerChannel.isCurrentGeneration(generation)) return false
        val action = event.actionMasked
        if (action == MotionEvent.ACTION_DOWN) {
            desktopGestures.desktopBackStream = false
            // 每次新的按下都从干净状态开始：桌面返回手势接手的流不能残留桌面上下滑状态。
            desktopGestures.desktopSwipeTracker.reset()
            pilferTracker.reset()
            streamInputBlocked = inputBlocked()
        }
        if (streamInputBlocked) {
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                streamInputBlocked = false
                pilferTracker.reset()
            }
            return false
        }
        val desktopBackWasActive = desktopGestures.desktopBackTracker.isActive
        desktopGestures.handleDesktopBackSwipe(event)
        val ownsDesktopStream =
            desktopGestures.desktopBackStream || desktopBackWasActive || desktopGestures.desktopBackTracker.isActive
        if (ownsDesktopStream) {
            if (!desktopGestures.desktopBackStream) {
                debug("DESKTOP_BACK_SWIPE_STREAM_OWNED")
                // 丢弃上一次可能残留的角区抢流状态，避免任何后续帧误触发抢流。
                pilferTracker.reset()
                gestureSession.dropPilferState()
            }
            desktopGestures.desktopBackStream =
                action != MotionEvent.ACTION_UP && action != MotionEvent.ACTION_CANCEL
            return false
        }
        if (desktopGestures.handleDesktopVSwipe(event)) {
            // 桌面「上下滑动」命中：由监视器抢流，桌面收到 CANCEL、不会停在半开抽屉。
            return true
        }
        // 先喂原始流（窗口手势 / 菜单外点击 / 角区归属），再回答"这一帧抢不抢"。
        handleRawPointer(event, generation)
        return shouldStartPilfer(event)
    }

    /**
     * WMS 旁观者指针监听入口：只观察、绝不抢流。
     *
     * 默认关闭全量 InputMonitor 后由它继续喂桌面返回手势、桌面「上下滑动」
     * 与底角菜单；与 [onMonitorEvent] 的区别是不调用 pilferTracker / pilferPointers。
     */
    internal fun onWindowPointerEvent(event: MotionEvent, generation: Long) {
        if (!pointerChannel.isCurrentGeneration(generation)) return
        val action = event.actionMasked
        if (action == MotionEvent.ACTION_DOWN) {
            desktopGestures.desktopBackStream = false
            desktopGestures.desktopSwipeTracker.reset()
            pilferTracker.reset()
            streamInputBlocked = inputBlocked()
        }
        if (streamInputBlocked) {
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                streamInputBlocked = false
            }
            return
        }
        val desktopBackWasActive = desktopGestures.desktopBackTracker.isActive
        desktopGestures.handleDesktopBackSwipe(event)
        val ownsDesktopStream =
            desktopGestures.desktopBackStream || desktopBackWasActive || desktopGestures.desktopBackTracker.isActive
        if (ownsDesktopStream) {
            if (!desktopGestures.desktopBackStream) {
                debug("DESKTOP_BACK_SWIPE_STREAM_OWNED")
                pilferTracker.reset()
                gestureSession.dropPilferState()
            }
            desktopGestures.desktopBackStream =
                action != MotionEvent.ACTION_UP && action != MotionEvent.ACTION_CANCEL
            return
        }
        // 桌面「上下滑动」：旁观者没有抢流能力，只执行面板动作；返回值忽略。
        desktopGestures.handleDesktopVSwipe(event)
        handleRawPointer(event, generation)
    }

    /** 这条指针流归桌面返回手势：放弃它的底角归属，后续事件不再复制进指针队列。 */
    internal fun releaseCornerStream() {
        cornerStream = false
    }

    /**
     * 这次按下是否落在底角手势的热区内。
     *
     * 只用来决定「这条流要不要继续处理」，与菜单引擎判定用同一套参数，两边的判断因此一致。
     * 必须在监视线程调用，避免每帧都跨线程。
     *
     * @param margin 放大半径的倍数：桌面返回手势的禁区比扇形热区再外扩一圈，
     *   斜着起手时手指在边缘抖动也不会落进底角手势的判定。
     */
    internal fun isInCornerZone(event: MotionEvent, margin: Float = 1f): Boolean {
        val settings = lastSettings
        // 底角手势关闭时角区不再属于菜单：输入监视器可能仍在（为桌面返回手势保留），
        // 但这批事件不该被当成菜单手势复制进队列。
        if (!settings.cornerInteractionActive) return false
        // 输入法可见/激活或系统转场中：底角菜单不接管、不复制指针流，避免键盘角落与转场被打断。
        if (inputBlocked()) return false
        if (!gestureAllowed()) return false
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

    /** 原始指针流：菜单外点击、角区归属都在这里判一次；只观察，不抢流。 */
    internal fun handleRawPointer(event: MotionEvent, generation: Long): Boolean {
        if (!pointerChannel.isCurrentGeneration(generation)) return false
        // 输入法可见/激活或系统转场中不做任何指针观察，避免菜单外点击在键盘上误触发。
        // 只在 DOWN 采样一次门禁，MOVE 用流内缓存，避免每个触摸帧做 WMS/IME 反射。
        val action = event.actionMasked
        if (action == MotionEvent.ACTION_DOWN) {
            streamInputBlocked = inputBlocked()
        }
        if (streamInputBlocked) {
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                streamInputBlocked = false
            }
            return false
        }
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            val overlay = overlayHost.overlay
            if (overlay != null) {
                // 菜单已经显示时，主窗口不可触摸，事件会穿透到下层应用：
                // 这里只是确认有没有点在菜单外面，用来关闭菜单。
                // 只对菜单做点空白关闭。「更多」面板的背景层不算菜单：面板是系统独立窗口，
                // 点空白与返回键由它自己处理；这里再收一次会在面板刚打开时
                // （面板打开后系统重发 DOWN）把背景层直接拆掉。
                if (overlay.isPanelHost() != true) {
                    val y = event.y
                    handler.post { gestureSession.handleOutsideTouch(y) }
                }
                cornerStream = false
            } else {
                // 区域归属只在 DOWN 判定一次，避免手指滑出角区后 MOVE 被放给应用。
                cornerStream = isInCornerZone(event)
            }
        }
        if (cornerStream) pointerChannel.enqueuePointerEvent(event, generation)
        // 旁观者从不抢流；返回 false 让系统继续按系统自身的路由分发。
        return false
    }

    /**
     * 这一帧是否抢流；只在监视线程调用。
     *
     * 抢流不可逆，必须等判定确认这是底角手势的斜向内推才抢，普通点击不能被一并抢走。
     * 判定只跟踪底角热区内的一次按下：底角手势关闭或手势环境不允许时，按下不开始判定，
     * 之后的移动都不会抢流。
     */
    private fun shouldStartPilfer(event: MotionEvent): Boolean =
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                pilferTracker.reset()
                val settings = lastSettings
                val imeBlocked = runCatching { imeActive() }.getOrDefault(true)
                val transitionBlocked = runCatching { systemTransitioning() }.getOrDefault(true)
                val fullscreen = runCatching { focusedFullscreen() }.getOrDefault(false)
                // 只对路由到角区会话、且全部门禁通过的按下开始抢流判定：输入法可见/激活、
                // 系统转场中、焦点非全屏（小窗/分屏/画中画）时一律不抢流，避免夺走应用或键盘触摸。
                if (!FreeformSystemInputMonitorPolicy.canPilfer(
                        cornerStream = cornerStream,
                        cornerInteractionActive = settings.cornerInteractionActive,
                        gestureAllowed = gestureAllowed(),
                        imeActive = imeBlocked,
                        systemTransitioning = transitionBlocked,
                        focusedFullscreen = fullscreen,
                    )
                ) {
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
                    pilferTracker.begin(event.getPointerId(0), event.x, event.y, config)
                    false
                }
            }
            MotionEvent.ACTION_MOVE ->
                when (val decision = pilferTracker.move { primaryPointerOf(event) }) {
                    FreeformPilferDecision.Hold -> false
                    is FreeformPilferDecision.TakeAtFirstMove -> {
                        // 诊断：抢流这一刻手指已经移动了多远。数值大说明应用在抢流前就收到了足够的位移。
                        gestureSession.logFirstPilfer(decision.movedPx)
                        // 抢流即激活：记下角侧与原始落点，系统重发的按下到达时直接呼出菜单，
                        // 不等后续 MOVE 攒位移；等移动攒够激活阈值对快速轻扫来不及。
                        gestureSession.markPilferTaken(
                            side = if (decision.leftSide) CornerSide.Left else CornerSide.Right,
                            x = decision.originX,
                            y = decision.originY,
                        )
                        true
                    }
                    FreeformPilferDecision.ActivatedByMovement -> true
                }
            else -> {
                pilferTracker.reset()
                false
            }
        }

    /** 首根手指此刻的位置：按下时的那根手指在事件里的索引与坐标。 */
    private fun primaryPointerOf(event: MotionEvent): FreeformPointerSample {
        val index = event.findPointerIndex(event.getPointerId(0)).coerceAtLeast(0)
        return FreeformPointerSample(
            pointerId = event.getPointerId(index),
            pointerCount = event.pointerCount,
            x = event.getX(index),
            y = event.getY(index),
        )
    }
}

// ColorOS 自由窗启动路径、条目转交与气泡退场守卫。


/**
 * 以 ColorOS 自由窗（zoom window）方式启动应用。
 *
 * 参数逐项对照系统智能侧边栏的 `PageRoutUtils.startActivityAsZoomWindow`：
 * - `extra_window_mode = 100`：小窗/自由窗窗口模式；
 * - `android.activity.splashScreenStyle = 1`：允许应用自己的起始窗口立即上屏，
 *   否则要等应用画出首帧才出现（两者相差约 1 秒）；
 * - `start_zoom_at_other_side`：13/14 指定窗口从左侧/右侧出现，避免系统再算一次落点。
 *
 * 启动顺序：先尝试厂商 `OplusZoomWindowManager.startZoomWindow`（与侧边栏同一条路径，
 * 由侧边栏 uid 发起），失败则退化为携带同一 Bundle 的 `startActivity`。
 * 每次启动前重新校验组件可用性，避免清单变化后启动到不存在的 Activity。
 */
internal class ColorOsFreeformLauncher(
    private val context: Context,
    /**
     * 该包是否命中「禁用浮窗」（不以任何形式的小窗打开）。
     *
     * 菜单走厂商 zoom 入口，不经过 ActivityStarter，那边的三道闸门管不到这里，
     * 所以启动源头必须自己判一次；命中就退化成普通全屏启动。
     */
    private val isZoomBlocked: (String) -> Boolean = { false },
    /** 该包此刻在屏幕上的状态；决定是前置还是启动，判断在 FanLaunchPolicy 里。 */
    private val existingForm: (String) -> WindowForm = { WindowForm.None },

    /** 把该包的可见任务提到前台。 */
    private val frontExisting: (String) -> Boolean = { false },

    /** 让系统把该包处于迷你/贴边状态的窗口切回可见小窗。 */
    private val toggleFlexible: (String) -> Boolean = { false },

    /** 只保留一个小窗时不要指定出现方向，交给系统自己决定落点。 */
    private val centerPlacement: () -> Boolean = { false },
) {
    /** 诊断模式：仅在「诊断模式」开启时输出，与其他模块日志同一出口。 */
    private fun debug(code: String) {
        io.github.hoerire.free.log.ModuleLog.debug(io.github.hoerire.free.log.ModuleLog.TAG) { code }
    }

    fun launch(
        requested: ComponentName,
        atLeft: Boolean = true,
        /** 协调器已经算过的窗口状态：传入就不再自己扫一遍窗口树。 */
        knownForm: WindowForm? = null,
    ): FreeformLaunchResult {
        val form = knownForm ?: existingForm(requested.packageName)
        when (FanLaunchPolicy.decide(form, RomFlavor.isColorOs17OrNewer)) {
            FanLaunchAction.FrontExisting -> {
                debug("SYSTEM_LAUNCH_FRONT_EXISTING_" + requested.packageName)
                frontExisting(requested.packageName)
                return FreeformLaunchResult.AlreadyOpen
            }
            FanLaunchAction.ToggleFlexible -> {
                debug("SYSTEM_LAUNCH_TOGGLE_FLEXIBLE_" + requested.packageName)
                toggleFlexible(requested.packageName)
                return FreeformLaunchResult.AlreadyOpen
            }
            FanLaunchAction.LaunchAsZoom -> Unit
        }
        var component = requested
        var reason = unavailableReason(component)
        if (reason != null) {
            // 图标包类应用（Telegram 系常见）把启动 Activity 做成多个 activity-alias，
            // 未启用的别名会在清单里 disabled；此时改用它当前的启动入口。
            val fallback = enabledLauncherComponent(requested.packageName, requested)
            if (fallback != null) {
                component = fallback
                reason = null
                debug("SYSTEM_LAUNCH_ALIAS_SWITCHED_" + requested.className + "_TO_" + fallback.className)
            }
        }
        // 最后一级兜底：别名/组件都对不上时，交给系统按包名解析当前入口。
        // 系统会自行挑选启用中的 activity-alias，避免按过期的类名硬启动。
        // APP_DISABLED（被系统/速冻停用的应用）只能按显式组件启动：
        // 隐式 MAIN/LAUNCHER 查询会把这类应用过滤掉，setPackage 会直接 "unable to resolve"。
        val byPackage = reason != null && reason != "APP_DISABLED"
        if (reason != null) {
            debug("SYSTEM_LAUNCH_RESOLVE_BY_PACKAGE_" + requested.packageName + "_" + reason)
        }
        val intent =
            Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
                .apply {
                    if (byPackage) {
                        setPackage(requested.packageName)
                    } else {
                        setComponent(component)
                    }
                }
        // 命中「禁用浮窗」的目标不改写：不带任何 window mode 参数启动。
        if (isZoomBlocked(intent.component?.packageName ?: requested.packageName)) {
            val target = intent.component?.packageName ?: requested.packageName
            debug("SYSTEM_LAUNCH_FULLSCREEN_EXCLUDED_" + target)
            return try {
                context.startActivity(intent)
                FreeformLaunchResult.Started
            } catch (caught: SecurityException) {
                FreeformLaunchResult.Failed("FREEFORM_LAUNCH_SECURITY_REJECTED", caught)
            } catch (caught: RuntimeException) {
                FreeformLaunchResult.Failed("FREEFORM_LAUNCH_START_FAILED", caught)
            }
        }
        val options = createLaunchOptions(atLeft)

        if (startAsZoomWindow(intent, options)) {
            debug("SYSTEM_LAUNCH_ZOOM_OK_" + requested.packageName)
            return FreeformLaunchResult.Started
        }
        debug("SYSTEM_LAUNCH_ZOOM_FALLBACK_" + requested.packageName)
        val started = runCatching { context.startActivity(intent, options) }
        return when (val failure = started.exceptionOrNull()) {
            null -> FreeformLaunchResult.Started
            is SecurityException -> FreeformLaunchResult.Failed("FREEFORM_LAUNCH_SECURITY_REJECTED", failure)
            is RuntimeException -> FreeformLaunchResult.Failed("FREEFORM_LAUNCH_START_FAILED", failure)
            else -> throw failure
        }
    }

    /**
     * 解析该包当前真正可用的启动入口。
     *
     * 「改图标/改名字」类功能（图标包、应用内改名，如 Salt Player）的实现是把启动入口
     * 做成多个 activity-alias，切换时把旧别名 `setComponentEnabledSetting(DISABLED)`、
     * 启用新别名。菜单里记录的是当时的入口，改名后就变成 disabled，直接按记录启动会失败。
     * 顺序：
     *   1. 系统解析的启动入口（getLaunchIntentForPackage）；
     *   2. PMS 按 MAIN/LAUNCHER 枚举——AMS.startActivity 内部走的就是这条解析引擎，
     *      与实际启动行为最一致；system_server 有完整包可见性，不依赖桌面角色；
     *   3. LauncherApps 里该包当前可启动的入口。
     */
    private fun enabledLauncherComponent(packageName: String, requested: ComponentName): ComponentName? {
        try {
            val launchIntent = context.packageManager.getLaunchIntentForPackage(packageName)
            launchIntent?.component?.let { resolved ->
                if (resolved != requested && unavailableReason(resolved) == null) return resolved
            }
        } catch (_: RuntimeException) {
            // 继续走枚举兜底。
        }
        val probe = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(packageName)
        // flags 必须是 0，不能用 MATCH_DEFAULT_ONLY：
        // 改名/图标包类应用的启动入口是 activity-alias，filter 只有 MAIN+LAUNCHER、
        // 不带 CATEGORY_DEFAULT，而 DEFAULT 匹配语义会把它整个过滤掉——隐式按包名
        // startActivity 对这类入口解析不到。
        // 桌面点得开是因为桌面拿显式组件启动，从不走隐式解析；这里 flags=0 枚举出
        // 启用中的入口再显式启动，与桌面对齐。
        runCatching {
            context.packageManager.queryIntentActivities(probe, PackageManager.ResolveInfoFlags.of(0))
        }.onSuccess { results ->
            // 信任枚举结果：getLaunchIntentForPackage / queryIntentActivities / LauncherApps
            // 三个同源枚举认可的入口，就是桌面会启动的那个。不要再用 unavailableReason
            // （getActivityInfo.enabled）否决它——改名类应用的枚举唯一入口恰好就是
            // 菜单记录的组件，getActivityInfo 却可能误报 ACTIVITY_DISABLED，
            // 「候选必须 != requested」的过滤会把唯一可用入口排除掉，启动必然失败。
            // 就算组件真不可用，startActivity 的失败与不过滤时相同，不会更糟。
            val first = results?.firstOrNull()?.activityInfo ?: return null
            return ComponentName(first.packageName, first.name)
        }.onFailure { _ -> }
        // LauncherApps 只返回当前启用、可被桌面启动的入口；部分系统环境下这条路
        // 对改名类应用返回空，只作最后一级。
        val launcherApps = context.getSystemService(android.content.pm.LauncherApps::class.java) ?: return null
        return try {
            val activities = launcherApps
                .getActivityList(packageName, android.os.Process.myUserHandle())
            // 与 query 同口径：枚举认可的第一条直接用，不做 enabled 单点否决。
            activities.firstOrNull()?.componentName
        } catch (_: RuntimeException) {
            null
        }
    }

    /** 目标不可用的具体原因；null 表示可用。 */
    private fun unavailableReason(component: ComponentName): String? =
        try {
            val info = context.packageManager
                .getActivityInfo(component, PackageManager.ComponentInfoFlags.of(0))
            // 不要求 exported：模块侧在 system_server（uid 1000）内启动，
            // 具备 START_ANY_ACTIVITY，系统应用把启动 Activity 标成 exported=false 也能拉起；
            // 按 exported 拦截会把这类应用一律判成"目标不可用"而根本不去启动。
            when {
                !info.applicationInfo.enabled -> "APP_DISABLED"
                !info.enabled -> "ACTIVITY_DISABLED"
                else -> null
            }
        } catch (_: PackageManager.NameNotFoundException) {
            "NOT_FOUND"
        } catch (_: RuntimeException) {
            "QUERY_FAILED"
        }

    /**
     * 启动参数，逐项对齐原生侧边栏（按抓包结果）：
     * 参数 `launchDisplayId=0`、`splashScreenStyle=1`、`mZoomLaunchFlags=0`、
     * `extra_window_mode=100`、`start_zoom_at_other_side`（13 左 / 14 右）。
     *
     * 关键：原生**不传** `android.activity.windowingMode`。多传这一项时，
     * 系统不走"替换已有窗口"的分支，会多出一个窗口并被收成贴边浮标。
     * 另外 splashScreenStyle 必须放在平台 options 之后写，否则会被覆盖成 -1。
     */
    private fun createLaunchOptions(atLeft: Boolean): Bundle =
        Bundle().apply {
            createPlatformOptions()?.let(::putAll)
            putInt(OplusZoomWindow.EXTRA_ZOOM_LAUNCH_FLAGS, 0)
            putInt(OplusZoomWindow.EXTRA_LAUNCH_DISPLAY_ID, 0)
            putInt(OplusZoomWindow.EXTRA_SPLASH_SCREEN_STYLE, 1)
            putInt(OplusZoomWindow.EXTRA_WINDOW_MODE, OplusZoomWindow.WINDOW_MODE_ZOOM)
            // start_zoom_at_other_side 会让系统按指定方向摆放；
            // 只保留一个小窗时不指定，交给系统的默认落点。
            if (!centerPlacement()) {
                putInt(
                    OplusZoomWindow.EXTRA_LAUNCH_SIDE,
                    if (atLeft) OplusZoomWindow.LAUNCH_SIDE_LEFT else OplusZoomWindow.LAUNCH_SIDE_RIGHT,
                )
            }
        }

    /** 走厂商 zoom 入口；不可用或返回失败码时回落到普通启动。 */
    @SuppressLint("PrivateApi", "DiscouragedPrivateApi")
    private fun startAsZoomWindow(intent: Intent, options: Bundle): Boolean =
        try {
            OplusZoomWindow.start(intent, options, currentUserId(), context.packageName)
        } catch (_: ReflectiveOperationException) {
            false
        } catch (_: RuntimeException) {
            false
        } catch (_: LinkageError) {
            false
        }

    /** `UserHandle.myUserId` 不在公开 SDK，交给反射取；取不到就按 0 号用户。 */
    private fun currentUserId(): Int =
        try {
            (Class.forName(USER_HANDLE_CLASS).getMethod("myUserId").invoke(null) as? Int) ?: 0
        } catch (_: ReflectiveOperationException) {
            0
        } catch (_: RuntimeException) {
            0
        }

    /** 仅构造基础 options；小窗模式由厂商入口的 `extra_window_mode` 指定。 */
    @SuppressLint("BlockedPrivateApi")
    private fun createPlatformOptions(): Bundle? =
        try {
            ActivityOptions.makeBasic().toBundle()
        } catch (_: RuntimeException) {
            null
        }
    private companion object {
        const val USER_HANDLE_CLASS = "android.os.UserHandle"
    }
}

internal sealed interface FreeformLaunchResult {
    data object Started : FreeformLaunchResult

    /** 目标已经有一个窗口（全屏任务或小窗），不再重新启动。 */
    data object AlreadyOpen : FreeformLaunchResult

    data class Failed(
        val diagnosticCode: String,
        val cause: Throwable,
    ) : FreeformLaunchResult
}

/**
 * 菜单提交后的启动路径：侧边栏条目转交侧边栏进程，应用恢复迷你/贴边任务后经启动器以小窗启动。
 *
 * 恢复入口的选择由 logic/FreeformEntryPolicy 决定；本类读取任务快照、依次执行入口并输出日志码。
 *
 * @param launchGeneration 当前菜单会话的代次。
 * @param nextLaunchGeneration 开始新的会话代次并返回它；之前的会话里排队中的启动随之失效。
 * @param currentSettings 协调器的设置快照；每次读取都取最新值。
 */
internal class ColorOsFreeformEntryLauncher(
    private val context: Context,
    private val logger: (priority: Int, code: String, throwable: Throwable?) -> Unit,
    private val debug: (String) -> Unit,
    private val taskReader: ColorOsFreeformTaskReader,
    private val actions: ColorOsFreeformWindowActions,
    private val balls: ColorOsFreeformFloatBalls,
    private val gate: ColorOsFreeformEnvironmentGate,
    private val sidebarEntries: ColorOsEntryCatalog,
    private val launcher: ColorOsFreeformLauncher,
    private val overlayHost: ColorOsFreeformOverlayHost,
    private val currentSettings: () -> ModuleSettingsSnapshot,
    private val launchGeneration: () -> Long,
    private val nextLaunchGeneration: () -> Long,
) {
    /** 设置快照与协调器共用：每次读取都取最新值。 */
    private val lastSettings: ModuleSettingsSnapshot get() = currentSettings()

    /** 当前菜单浮层；取屏类工具要求浮层彻底消失后才执行。 */
    private val overlay: CornerRadialOverlayView? get() = overlayHost.overlay
    internal fun launchCommittedEntry(entry: RadialEntry) {
        // 诊断：菜单提交后进入启动流程的落点（受「诊断模式」控制）。
        debug(
            "SYSTEM_LAUNCH_ENTER_" + entry.target.javaClass.simpleName + "_" +
                ((entry.target as? PinnedTarget.Sidebar)?.alias ?: ""),
        )
        if (!gate.isGestureEnvironmentAllowed()) {
            logger(Log.WARN, "SYSTEM_LAUNCH_ENV_BLOCKED", null)
            return
        }
        val target = entry.target
        if (target is PinnedTarget.Sidebar) {
            launchSidebarEntry(target)
            return
        }
        launchAppEntry(target as PinnedTarget.App)
    }

    /** 侧边栏条目（工具 / 快捷方式 / 侧边栏应用）：转交侧边栏进程执行原生路由。 */
    private fun launchSidebarEntry(target: PinnedTarget.Sidebar) {
            val focus = gate.focusedWindow()
            if (focus == null) {
                logger(Log.WARN, "SYSTEM_LAUNCH_NO_FOCUS_" + target.alias, null)
                return
            }
            val rotation = context.getSystemService(android.hardware.display.DisplayManager::class.java)
                .getDisplay(Display.DEFAULT_DISPLAY)?.rotation ?: return
            val generation = nextLaunchGeneration()
            debug("SYSTEM_LAUNCH_SIDEBAR_" + target.kind.name + "_" + target.alias)
            // 只有取屏类工具要求浮层彻底消失；应用/快捷方式在浮层淡出的同时就放行。
            val requiresHiddenOverlay = target.kind == PinnedTarget.Kind.Tool
            // removeViewImmediate 之后要等两个合成帧，才能把执行权交给取屏工具。
            // removeViewImmediate 后等待两次合成帧再执行。这里不自行判断「浮层是否已消失」：
            // 自行判断只在调用前做一次，时机稍差就静默不启动（连日志都没有）。
            // 交给目录侧的守卫按 30ms 重试，浮层真正消失后才执行 handle()。
            android.view.Choreographer.getInstance().postFrameCallback {
                android.view.Choreographer.getInstance().postFrameCallback {
                    debug(
                        "SYSTEM_LAUNCH_FRAME_" + target.alias +
                            "_g" + (generation == launchGeneration()) +
                            "_env" + gate.isGestureEnvironmentAllowed() +
                            "_ovl" + (overlay == null),
                    )
                    if (generation == launchGeneration() && gate.isGestureEnvironmentAllowed()) {
                        sidebarEntries.launch(target) {
                            // 逐项打印守卫条件：任何一条不过都会让启动被静默丢弃，
                            // 这里把六项判定各打一位，避免再靠猜。
                            val sameGeneration = generation == launchGeneration()
                            val overlayGone = !requiresHiddenOverlay || overlay == null
                            val envOk = gate.isGestureEnvironmentAllowed()
                            val pinned = lastSettings.isPinned(target)
                            val sameFocus = gate.focusedWindow() === focus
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
    }

    /**
     * 普通应用：迷你/贴边任务先走系统恢复入口，其余经启动器以小窗启动。
     */
    private fun launchAppEntry(target: PinnedTarget.App) {
        // 迷你窗/贴边浮标恢复和启动判定共用一次窗口树快照，避免重复遍历。
        val tasks = taskReader.taskSnapshot()
        // 宿主读取按需求值、同一轮判定内各读取一次：窗口形态用于诊断和启动判定，可恢复任务用于恢复入口。
        val restorableWindows =
            lazy(LazyThreadSafetyMode.NONE) { taskReader.restorableWindowsOf(tasks, target.packageName) }
        val entries =
            FreeformEntryPolicy.decide(
                form = { taskReader.windowFormOf(tasks, target.packageName) },
                restorableTaskCount = { restorableWindows.value.size },
            )
        debug("SYSTEM_LAUNCH_APP_" + target.packageName + "_LEFT_" + overlayHost.overlayAtLeft)
        // 迷你窗和贴边任务优先通过下方的系统恢复入口展开，避免新建任务或沿用错误比例。
        // 诊断（诊断模式）：把这次决策看到的真实状态打出来——每个该包的任务
        // 编号、是否可见、是否浮动场景、系统 zoomState，以及最终判定。
        runCatching {
            val candidates = tasks?.filter { taskReader.packageOfTask(it) == target.packageName } ?: emptyList()
            val detail = candidates.joinToString(" | ") { task ->
                "id" + taskReader.taskIdOf(task) +
                    "_vis" + taskReader.isTaskVisible(task) +
                    "_flex" + taskReader.isFlexibleScenario(task) +
                    "_zoom" + taskReader.flexZoomStateOf(task)
            }
            debug("SYSTEM_FORM_" + target.packageName + "_n" + candidates.size + "_" + detail)
        }
        val restorable = restorableWindows.value
        debug(
            "SYSTEM_DECISION_" + target.packageName + "_form" + entries.form +
                "_restorable" + restorable.size,
        )
        // 迷你窗/贴边浮标都不该"新建任务"（每点一次多一个任务，任务栈会持续累积）。
        // 系统自己点迷你窗走的是 FlexibleTaskCaptionView.onSingleTapConfirmed →
        //   原厂调用 windowController.switchState(task, 1, "onSingleTapConfirmed")
        // 这里调同一个方法、同一个目标状态，动画与状态机完全一致。
        if (entries.restoreToDefault) {
            var restored = 0
            for (task in restorable) {
                if (actions.switchTaskToDefault(task)) restored++
            }
            if (restored > 0) {
                debug("SYSTEM_RESTORED_TO_DEFAULT_" + target.packageName + "_n" + restored)
                return
            }
        }
        // 贴边浮标里的任务：手指点贴边浮标走的是 FloatHandleView.onSingleTapUp →
        // 原厂入口 FloatHandleController.startActivityByFloatInfo(info, "onSingleTapUp")，
        // 由它把任务从贴边浮标展开成小窗（SurfaceControl 动画 + startActivityFromRecents）。
        // 这里直接调同一个入口：走"提到前台"对贴边浮标无效——保活让这个任务在 AMS 里
        // 仍然是"已恢复/聚焦"状态，系统会判定无需处理，表现就是点了没有任何反应。
        val ballTaskId = balls.ballTaskIdOf(tasks, target.packageName)
        if (ballTaskId != null && balls.openBallTask(ballTaskId)) {
            debug("SYSTEM_LAUNCH_BALL_OPENED_" + target.packageName + "_" + ballTaskId)
            return
        }
        // 后台任务不走 startActivityFromRecents：ColorOS 上它只把任务提到前台，
        // 完全忽略 extra_window_mode 那套小窗参数（结果变成全屏）。
        // 后台任务仍走 launcher.launch → startZoomWindow。
        val launchResult = launcher.launch(
            android.content.ComponentName(target.packageName, target.className),
            atLeft = overlayHost.overlayAtLeft,
            knownForm = entries.form,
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


}

/**
 * 气泡启动刚刚把旧窗口退成迷你窗的那一小段时间。
 *
 * 退成迷你窗要先播一段动画，系统的数量裁决可能仍按「旧窗口还是普通小窗」算一次，
 * 于是把刚出现的新窗口当成超限对象踢掉。这里留一个短时间标记：
 * 标记有效期内，只放行系统裁决针对这次启动相关窗口发起的浮动退场。
 */
internal object BubbleDemotionGuard {
    /** 只覆盖「退迷你 → 新窗口创建 → 超限裁决」这一小段。 */
    private const val WINDOW_MS = 2_000L

    /** 数量上限的宽限窗口：覆盖从 cut 成迷你到新窗口创建完成这一段。 */
    private const val GRACE_MS = 1_200L

    @Volatile
    private var armedAt = 0L

    /** 刚被退成迷你窗的旧任务号；退场目标是它时也算本次气泡启动引发的裁决。 */
    @Volatile
    private var demotedTaskId = -1

    /** 气泡目标应用包名；新开的窗口与它同包，超限裁决误踢新窗时据此识别。 */
    @Volatile
    private var bubblePackage: String? = null

    @Synchronized
    fun arm(demotedTaskId: Int, bubblePackage: String?) {
        this.demotedTaskId = demotedTaskId
        this.bubblePackage = bubblePackage
        armedAt = SystemClock.elapsedRealtime()
    }

    /** 窗口切换还没结算完：一小段时间内数量上限临时多放一个，等迷你窗状态生效。 */
    fun recent(): Boolean {
        val at = armedAt
        if (at <= 0L) return false
        return SystemClock.elapsedRealtime() - at in 0L..GRACE_MS
    }

    /** 退场宽限是否仍然有效（尚未消费且未超时）。 */
    fun windowActive(): Boolean {
        val at = armedAt
        if (at <= 0L) return false
        return SystemClock.elapsedRealtime() - at in 0L..WINDOW_MS
    }

    /**
     * 仅消费与本次气泡启动相关的那一次退场。
     *
     * 退场目标须是刚降级的旧任务，或气泡目标应用的新窗口（同包名）；
     * 其它任务（用户关窗、其它超限裁决）不匹配时保留标记，不提前消耗。
     */
    @Synchronized
    fun consumeFor(taskId: Int, packageName: String?): Boolean {
        val at = armedAt
        if (at <= 0L) return false
        val elapsed = SystemClock.elapsedRealtime() - at
        if (elapsed !in 0L..WINDOW_MS) {
            armedAt = 0L
            return false
        }
        val related =
            (demotedTaskId > 0 && taskId == demotedTaskId) ||
                (!bubblePackage.isNullOrEmpty() && packageName == bubblePackage)
        if (!related) return false
        armedAt = 0L
        return true
    }
}

// ColorOS 自由窗菜单浮层：生命周期、窗口参数与退场兜底。


/**
 * 菜单浮层的生命周期：创建、更新、移除主窗口与命中范围预览，并维护模糊渐变。
 *
 * 浮层、模糊状态与预览超时归本类；协调器只通过 [showOverlay]、[removeOverlay] 与预览入口驱动它。
 * 窗口参数由 [ColorOsFreeformOverlayWindow] 生成，触摸窗口由 [ColorOsFreeformTouchRegion] 管理。
 *
 * @param listener 浮层的事件回调（提交、收起、面板请求），由协调器实现。
 * @param currentSettings 协调器的设置快照；每次读取都取最新值。
 * @param hasSidebarPins 任一分组里有需要向侧边栏进程解析的条目。
 * @param refreshSidebarEntries 向侧边栏进程重新解析菜单条目。
 * @param refreshCatalog 目录为空时触发一次应用目录刷新。
 * @param onMenuSessionStarted 新的一次菜单会话开始：使上一次会话里排队中的启动失效。
 * @param cancelGesture 浮层创建失败时取消当前的菜单手势。
 */
internal class ColorOsFreeformOverlayHost(
    private val context: Context,
    private val windowManager: WindowManager,
    private val handler: Handler,
    private val logger: (priority: Int, code: String, throwable: Throwable?) -> Unit,
    private val debug: (String) -> Unit,
    private val trace: (String) -> Unit,
    private val listener: CornerRadialOverlayView.Listener,
    private val sidebar: ColorOsSidebarClient,
    private val overlayWindow: ColorOsFreeformOverlayWindow,
    private val touchRegion: ColorOsFreeformTouchRegion,
    private val currentSettings: () -> ModuleSettingsSnapshot,
    private val hasSidebarPins: () -> Boolean,
    private val refreshSidebarEntries: () -> Unit,
    private val refreshCatalog: () -> Unit,
    private val onMenuSessionStarted: () -> Unit,
    private val cancelGesture: () -> Unit,
) {
    /** 设置快照与协调器共用：每次读取都取最新值。 */
    private val lastSettings: ModuleSettingsSnapshot get() = currentSettings()
    @Volatile
    internal var catalogSnapshot = AppCatalogSnapshot()

    internal var overlay: CornerRadialOverlayView? = null

    /** 当前这次菜单是从哪个下角拉起的：决定小窗从哪一侧出现。 */
    internal var overlayAtLeft = true

    private var lastOverlayFailureLogAt = -OVERLAY_FAILURE_LOG_INTERVAL_MS

    /** 预览超时：设置页崩溃或被切走时兜底收起，避免浮层长期挂在屏幕上。 */
    private val radialPreviewTimeout = Runnable { endRadialPreview() }

    /** 本次 overlay 实际用的窗口类型；决定它压不压在输入法上面。 */
    internal var overlayWindowType = ColorOsFreeformOverlayWindow.OVERLAY_WINDOW_TYPE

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
    /** 退场兜底：正常退场动画或完成回调未在期限内结束时，强制收场并移除窗口与触摸层。 */
    private val exitFallback = ColorOsFreeformOverlayExitFallback(
        handler = handler,
        currentOverlay = { overlay },
        listener = listener,
        trace = trace,
        logFailure = ::logOverlayFailure,
        retractDurationMs = { lastSettings.radialRetractDurationMs },
        durationScale = { SystemMotion.durationScale() },
        removeOverlay = ::removeOverlay,
    )

    /**
     * 预热浮层：把 Compose 的一次性成本（类加载、Skia、字体、首次组合与布局）挪到开机后的空闲时段。
     *
     * 首次呼出时现场创建，首帧需数百毫秒才出现，表现为一张冻结的画面：无法选择、无法滑动，
     * 只能等抬手后点空白关闭。
     * 这里用一个 1×1、几乎全透明、不可触摸的窗口走完整条链路，400ms 后移除。
     * 仅属优化：任何一步失败均丢弃，不影响真实手势。
     */
    internal fun prewarmOverlay() {
        var view: CornerRadialOverlayView? = null
        try {
            view = CornerRadialOverlayView(context, listener, debug)
            val params = overlayWindow.createOverlayParams(overlayWindowType)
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

    /** 创建并显示菜单浮层；没有任何可画格子时直接跳过并返回 false，不创建窗口与触摸层。 */
    internal fun showOverlay(
        side: io.github.hoerire.free.gesture.CornerSide,
        x: Float,
        y: Float,
    ): Boolean {
        onMenuSessionStarted()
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
            refreshCatalog()
        }
        if (!RadialSlots.hasMenuSlot(sideCatalog.radialApps.size, lastSettings.radialHideMore)) {
            // 没有可画的格子（应用格为 0 且隐藏「更多」入口）：不创建菜单窗口与触摸层。
            // 空浮层没有 Compose 内容，收场回调不会到来，透明触摸层会永久拦住整机输入。
            debug("SYSTEM_OVERLAY_SKIP_EMPTY_MENU")
            cancelGesture()
            return false
        }
        // 保持挂起只影响「抬手后是否收起」，与窗口是否可触摸无关：
        // 触摸统一由 attachTouchRegion() 那块小窗口接住。
        val keepOpen = lastSettings.radialKeepOpen
        val blurTargetPx = overlayWindow.overlayBlurRadiusPx(lastSettings.backdropLevel)
        stopBlur()
        pendingOverlayBlurPx = blurTargetPx
        // 模糊从 0 半径起步，随菜单展开逐帧拉开：窗口创建时就把标记挂上（半径 0 不可见），
        // 否则第一帧会是"整屏突然糊掉"。
        val initialBlurPx = if (blurTargetPx > 0) 0 else ColorOsFreeformOverlayWindow.NO_OVERLAY_BLUR
        // 层级按"此刻输入法是否真的可见"决定。键盘刚收起（或本来没起）时不能用输入法层：
        // 该层会随输入法退场一起被隐藏/动画，浮层已绘制却不可见，
        // 表现就是"从应用返回桌面后立刻呼出，菜单一下子全展开、没有展开动画"。
        overlayWindowType = overlayWindow.overlayTypeForCurrentIme()
        trace("SYSTEM_OVERLAY_LAYER_" + overlayWindowType)
        val params = overlayWindow.createOverlayParams(overlayWindowType, initialBlurPx)
        var view: CornerRadialOverlayView? = null
        return try {
            view = CornerRadialOverlayView(context, listener, debug)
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
            if (hasSidebarPins()) refreshSidebarEntries()
            try {
                windowManager.addView(view, params)
                overlayParams = params
                trace("SYSTEM_OVERLAY_SHOWN_" + overlayWindowType)
                trace("SYSTEM_OVERLAY_TYPE_" + overlayWindowType)
            } catch (caught: RuntimeException) {
                // 输入法层的窗口类型被系统拒绝时，退回普通悬浮窗，至少保证菜单可用。
                val fallback =
                    overlayWindow.createOverlayParams(ColorOsFreeformOverlayWindow.FALLBACK_OVERLAY_TYPE, initialBlurPx)
                windowManager.addView(view, fallback)
                overlayParams = fallback
                overlayWindowType = ColorOsFreeformOverlayWindow.FALLBACK_OVERLAY_TYPE
                logger(Log.WARN, "SYSTEM_OVERLAY_TYPE_FALLBACK_" + ColorOsFreeformOverlayWindow.FALLBACK_OVERLAY_TYPE, caught)
            }
            // 主窗口只是画；点选必须另有人接。
            touchRegion.attach(overlayWindowType, overlay?.isKeepOpen() == true)
            // 模糊由 onEntryAnimationStarted 拉起：和菜单入场动画同一帧起步。
            true
        } catch (error: LinkageError) {
            handleOverlayFailure(view, "SYSTEM_OVERLAY_ADD_FAILED", error)
            false
        } catch (caught: RuntimeException) {
            handleOverlayFailure(view, "SYSTEM_OVERLAY_ADD_FAILED", caught)
            false
        }
    }

    private fun handleOverlayFailure(
        view: CornerRadialOverlayView?,
        diagnosticCode: String,
        throwable: Throwable,
    ) {
        cancelGesture()
        if (view != null) {
            overlay = view
            // 菜单展开才读侧边栏目录：Provider 按需启动，早读必然失败。
            if (hasSidebarPins()) refreshSidebarEntries()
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
    internal fun showRadialPreview(hitRangeDp: Int) {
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
        overlayWindowType = overlayWindow.overlayTypeForCurrentIme()
        val params = overlayWindow.createOverlayParams(overlayWindowType)
        val metrics = context.resources.displayMetrics
        val anchorX = if (side == CornerSide.Left) 0f else metrics.widthPixels.toFloat()
        val anchorY = metrics.heightPixels.toFloat()
        var view: CornerRadialOverlayView? = null
        try {
            view = CornerRadialOverlayView(context, listener, debug)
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
            touchRegion.detach()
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
    internal fun endRadialPreview() {
        handler.removeCallbacks(radialPreviewTimeout)
        val view = overlay ?: return
        if (!view.isPreviewMode()) return
        debug("SYSTEM_RADIAL_PREVIEW_END")
        view.dismissPreview()
    }

    internal fun logOverlayFailure(
        diagnosticCode: String,
        throwable: Throwable,
    ) {
        val timestamp = SystemClock.uptimeMillis()
        if (timestamp - lastOverlayFailureLogAt < OVERLAY_FAILURE_LOG_INTERVAL_MS) return
        lastOverlayFailureLogAt = timestamp
        logger(Log.WARN, diagnosticCode, throwable)
    }

    /** 当前浮层挂在哪个下角；没有浮层时按左侧兜底（只影响取哪一组图标，不影响窗口）。 */
    private fun overlaySide(): CornerSide =
        if (overlayAtLeft) CornerSide.Left else CornerSide.Right

    /**
     * 某一侧实际要显示的菜单条目。
     *
     * 分组选择只在这里解析一次：浮层、命中判定与启动路径拿到的仍然是「一组条目」，
     * 不需要知道分组的存在，打开逻辑与不分组的条目集完全一致。
     */
    private fun radialCatalogFor(side: CornerSide, snapshot: AppCatalogSnapshot): AppCatalogSnapshot =
        snapshot.forGroup(lastSettings.groupForSide(left = side == CornerSide.Left))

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
     * 模糊是窗口级效果（[ColorOsFreeformOverlayWindow.FLAG_BLUR_BEHIND] + 半径），Compose 碰不到它，也没有逐帧的原生
     * 通道；这里每帧改一次半径再交给 WindowManager。窗口本身每一帧都在重绘（菜单动画），
     * 这次 relayout 会搭在同一轮 traversal 上，不会额外触发一轮绘制。
     *
     * 时长与菜单一致（取设置里的展开/收回时长，同样跟随系统动画缩放）。
     * 中途反向时从当前半径接着走，不会跳变。
     */
    internal fun rampOverlayBlur(toPx: Int, durationMillis: Long) {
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
        if (!overlayWindow.setBlurRadius(params, radiusPx)) return
        overlayBlurRadiusPx = radiusPx
        // 半径归零时把标记一起摘掉，不留下一个空的模糊层；再拉开时重新挂上。
        params.flags =
            if (radiusPx > 0) {
                params.flags or ColorOsFreeformOverlayWindow.FLAG_BLUR_BEHIND
            } else {
                params.flags and ColorOsFreeformOverlayWindow.FLAG_BLUR_BEHIND.inv()
            }
        try {
            windowManager.updateViewLayout(view, params)
        } catch (caught: RuntimeException) {
            logger(Log.WARN, "SYSTEM_OVERLAY_BLUR_RAMP_FAILED", caught)
        }
    }

    /**
     * 取一层只给「更多」面板用的背景窗口。
     *
     * 与 [showOverlay] 的区别：没有菜单入场动画，不挂触摸层，不设菜单超时；
     * 窗口本身不可触摸也不可聚焦。回退到内建面板时由
     * [ColorOsFreeformMorePanel.showBuiltInMorePanel] 换成可触摸参数，
     * 因此背景层只需要在面板使用期间存在。
     *
     * 目录照样取当前快照：内建面板直接读它（[CornerRadialOverlayView] 的面板列表）。
     */
    internal fun ensurePanelBackdrop(side: CornerSide, x: Float, y: Float) {
        if (overlay != null) return
        onMenuSessionStarted()
        overlayAtLeft = side == CornerSide.Left
        overlayWindowType = overlayWindow.overlayTypeForCurrentIme()
        // 面板自己负责背景：这一层保持完全透明、不可触摸，也不挂模糊。
        val params = overlayWindow.createOverlayParams(overlayWindowType)
        var view: CornerRadialOverlayView? = null
        try {
            view = CornerRadialOverlayView(context, listener, debug)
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
            touchRegion.detach()
            trace("SYSTEM_PANEL_BACKDROP_SHOWN")
        } catch (caught: RuntimeException) {
            handleOverlayFailure(view, "SYSTEM_PANEL_BACKDROP_FAILED", caught)
        } catch (error: LinkageError) {
            handleOverlayFailure(view, "SYSTEM_PANEL_BACKDROP_FAILED", error)
        }
    }

    internal fun removeOverlay() {
        // 预览超时只属于预览窗口：窗口不管以哪条路径收场，都不该再留着这个回调。
        handler.removeCallbacks(radialPreviewTimeout)
        exitFallback.cancel()
        val view = overlay ?: return
        // 不引入"最短可见时长"：把移除推迟到临界点可以规避闪烁，
        // 但会用延迟换取视觉稳定，代价是每次收起都要等待。
        // 这里立即移除；若仍出现闪烁，应在渲染层解决，不以延迟状态变更规避。
        // 触摸窗口必须和主窗口同生共死：主窗口已经不可触摸，留下触摸窗口就等于
        // 一块看不见的板子盖在菜单区域上。
        touchRegion.detach()
        overlay = null
        // 窗口即将移除：模糊渐变与其引用的参数一并回收，避免下一帧仍修改已移除的窗口。
        stopBlur()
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
     * 菜单入场动画刚开始（窗口已画出第一帧）：模糊与它同一条时间线拉开。
     *
     * 不能提前到 addView 之后：从应用返回桌面时窗口要等转场结束才参与合成，
     * 提前跑完的模糊等于没有。
     */
    internal fun onEntryAnimationStarted(view: CornerRadialOverlayView) {
        if (overlay !== view) return
        val target = pendingOverlayBlurPx
        pendingOverlayBlurPx = 0
        if (target <= 0) return
        trace("SYSTEM_OVERLAY_BLUR_RAMP_START_" + target)
        rampOverlayBlur(target, overlayEntryDurationMillis())
    }

    internal fun onBackdropExitStarted() {
        armExitFallback()
        // 取消/超时：模糊跟着同一条收起动画（设置里的收回时长）淡出，窗口移除时已归零。
        rampOverlayBlur(0, overlayRetractDurationMillis())
    }

    /** 布置退场兜底：正常动画结束会走 [removeOverlay] 取消它；到期仍未收场时强制完成收场并移除窗口与触摸层。 */
    internal fun armExitFallback() = exitFallback.arm()

    /** 停掉模糊渐变并把半径归零；面板接管背景或窗口移除前调用。 */
    internal fun stopBlur() {
        overlayBlurAnimator?.cancel()
        overlayBlurAnimator = null
        overlayBlurRadiusPx = 0
    }

    /**
     * 换用新的窗口参数；内建「更多」面板与背景让位时整份替换。
     *
     * 抛出的异常由调用方处理；参数只在更新成功后记为当前值。
     */
    internal fun useWindowParams(view: CornerRadialOverlayView, params: WindowManager.LayoutParams) {
        windowManager.updateViewLayout(view, params)
        overlayParams = params
    }

    /** 菜单选中应用或快捷方式后：模糊在收回时长内淡出，不跟随完整的缩回动画。 */
    internal fun fadeBlurAfterCommit() {
        rampOverlayBlur(0, overlayCommitBlurFadeMillis())
    }

    /**
     * 应用目录的新快照；调用方在主线程调用，并已确认它与当前设置一致。
     */
    internal fun applyCatalogSnapshot(snapshot: AppCatalogSnapshot) {
            catalogSnapshot = snapshot
            // 浮层只认识「一组」条目：按它当前所在的那一侧取对应分组再刷新图标。
        overlay?.updateRadialAppearance(radialCatalogFor(overlaySide(), snapshot))
    }

    private companion object {
        /**
         * 选中目标后模糊淡出的时长。
         *
         * 比缩回动画（500ms）短：应用是并行启动的，小窗出现后不该长时间蒙着一层糊。
         * 200ms 既消除了「啪一下」，又不会盖住已经起来的窗口。
         */
        const val COMMIT_BLUR_FADE_MILLIS = 200L
        const val OVERLAY_FAILURE_LOG_INTERVAL_MS = 10_000L
        /** 预热浮层的最长存活时间：超时没等到键盘就撤掉，不留空窗口。 */
        const val OVERLAY_PREWARM_LIFETIME_MS = 400L
        /** 命中范围预览的无消息超时：设置页停止拖动后兜底收起浮层。 */
        const val RADIAL_PREVIEW_TIMEOUT_MS = 5_000L
    }
}

/**
 * 菜单浮层的窗口参数：主窗口与内建「更多」面板窗口的 LayoutParams，以及背景模糊的反射入口。
 *
 * 只生成参数并调用 LayoutParams 的隐藏接口，不持有窗口；
 * 窗口的创建、更新与移除在 [ColorOsFreeformOverlayHost]。
 *
 * @param isInputMethodVisible 输入法此刻是否可见；决定浮层挂在哪一层。
 */
internal class ColorOsFreeformOverlayWindow(
    private val context: Context,
    private val logger: (priority: Int, code: String, throwable: Throwable?) -> Unit,
    private val currentSettings: () -> ModuleSettingsSnapshot,
    private val isInputMethodVisible: () -> Boolean,
) {
    /** 设置快照与协调器共用：每次读取都取最新值。 */
    private val lastSettings: ModuleSettingsSnapshot get() = currentSettings()
    /** 模糊接口取不到只记一次：每次呼出都记会把日志刷满。 */
    private var blurUnavailableLogged = false

    /**
     * 内建「更多」面板的窗口参数。
     *
     * 与菜单主窗口的唯一区别是**可触摸**。回退到内建面板时系统侧边栏未接收输入事件，
     * 如果窗口还带 FLAG_NOT_TOUCHABLE、触摸层又被摘掉，面板就收不到任何点击，
     * 下一次按下会被 monitor 当成"点空白"直接把它关掉
     * 同时去掉 FLAG_NOT_FOCUSABLE，让返回键能关闭面板。
     */
    internal fun createPanelParams(type: Int): WindowManager.LayoutParams {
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
    internal fun createOverlayParams(
        type: Int,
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
            // 模糊是另一档开关：只有开启「系统模糊」才把半径交给系统合成；关闭时窗口表面完全透明。
            // 允许以 0 半径挂上标记：模糊随菜单淡入，窗口创建时先不给半径，
            // 由 [ColorOsFreeformOverlayHost.rampOverlayBlur] 逐帧拉开。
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
    internal fun WindowManager.LayoutParams.applyBlurBehind(radiusPx: Int) {
        if (!applyBlurRadius(radiusPx)) return
        flags = flags or FLAG_BLUR_BEHIND
    }

    /**
     * 反射设置窗口的模糊半径；接口缺失时只提示一次并返回 false。
     *
     * `setBlurBehindRadius` 是隐藏 API，两处调用（创建窗口、逐帧渐变）共用这一份查找，
     * 避免同一接口在两处写法不一致。
     */
    internal fun WindowManager.LayoutParams.applyBlurRadius(radiusPx: Int): Boolean {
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
    internal fun overlayBlurRadiusPx(level: Int): Int =
        (ModulePreferences.backdropBlurDp(level) * context.resources.displayMetrics.density).toInt()

    /**
     * 浮层该挂哪一层。
     *
     * 输入法真的在屏上时用输入法对话框层（压在键盘之上，否则键盘会盖住菜单）；
     * 其余时候一律用普通悬浮层——输入法层会随键盘退场一起被隐藏/动画，
     * 键盘刚收起的那几百毫秒里浮层即使已经画出来也看不见。
     */
    internal fun overlayTypeForCurrentIme(): Int =
        if (runCatching { isInputMethodVisible() }.getOrDefault(false)) {
            OVERLAY_WINDOW_TYPE
        } else {
            FALLBACK_OVERLAY_TYPE
        }


    /** 给窗口参数设置模糊半径；接口缺失时只提示一次并返回 false。 */
    internal fun setBlurRadius(params: WindowManager.LayoutParams, radiusPx: Int): Boolean =
        params.applyBlurRadius(radiusPx)
    

    companion object {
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
        /** 浮层窗口申请的刷新率：165Hz 屏上直接跑满，其它屏由系统取最接近的一档。 */
        const val PREFERRED_REFRESH_RATE = 165f
    }
}

/**
 * 菜单浮层的退场兜底：正常退场动画结束会取消它；到期仍未收场时强制完成收场并移除窗口与触摸层。
 *
 * 收场方式与等待时长由 [RadialExitPolicy] 判定；本类只负责投递、令牌校验与调用宿主收场回调。
 *
 * @param handler 主线程 Handler；兜底回调经它投递。
 * @param currentOverlay 当前浮层；迟到的兜底不得操作已被替换的新窗口。
 * @param listener 浮层回调；组合层完成回调缺席时经它请求协调器收场。
 * @param trace 诊断日志出口。
 * @param logFailure 失败日志出口。
 * @param retractDurationMs 设置里的收回时长（毫秒）。
 * @param durationScale 系统动画时长缩放。
 * @param removeOverlay 宿主移除窗口与触摸层的入口。
 */
internal class ColorOsFreeformOverlayExitFallback(
    private val handler: Handler,
    private val currentOverlay: () -> CornerRadialOverlayView?,
    private val listener: CornerRadialOverlayView.Listener,
    private val trace: (String) -> Unit,
    private val logFailure: (String, Throwable) -> Unit,
    private val retractDurationMs: () -> Int,
    private val durationScale: () -> Float,
    private val removeOverlay: () -> Unit,
) {
    private val tracker = RadialExitFallbackTracker()

    private var target: CornerRadialOverlayView? = null

    private var token = 0L

    private val runnable = Runnable(::run)

    /** 布置兜底；已有兜底会被新的替换，时长判断见 [RadialExitPolicy.fallbackDelayMs]。 */
    fun arm() {
        val view = currentOverlay() ?: return
        target = view
        token = tracker.arm()
        handler.removeCallbacks(runnable)
        val delayMs =
            RadialExitPolicy.fallbackDelayMs(
                retractDurationMs = retractDurationMs(),
                durationScale = durationScale(),
            )
        handler.postDelayed(runnable, delayMs)
    }

    /** 浮层已正常移除或重新呼出：作废未触发的兜底。 */
    fun cancel() {
        handler.removeCallbacks(runnable)
        tracker.cancel()
        target = null
    }

    /** 兜底到点：先走组合层完成回调；缺席或失败时强制请求收场，仍残留则移除窗口与触摸层。 */
    private fun run() {
        val view = target ?: return
        target = null
        if (!tracker.isCurrent(token, currentOverlay() === view)) return
        trace("SYSTEM_OVERLAY_EXIT_FALLBACK")
        runCatching { view.completeRadialExit() }
            .onFailure { logFailure("SYSTEM_OVERLAY_EXIT_FALLBACK_FAILED", it) }
        if (currentOverlay() === view) {
            trace("SYSTEM_OVERLAY_EXIT_FALLBACK_FORCE")
            runCatching { listener.onDismissRequested() }
                .onFailure { logFailure("SYSTEM_OVERLAY_EXIT_FALLBACK_FAILED", it) }
        }
        if (currentOverlay() === view) removeOverlay()
    }
}

// ColorOS 自由窗 system_server 广播接收、发起方校验与任务读取。


/**
 * system_server 侧的广播接收器：校验发起方、解析载荷，再把动作转交协调器。
 *
 * 接收器只做来源校验与参数转发，不写业务判断；协调器与 system_server 同生共死，注册只做一遍。
 *
 * @param senders 发起方 uid 校验。
 * @param currentSettings 协调器的设置快照；每次读取都取最新值。
 * @param onPackageChanged 应用增删改：目录与侧边栏条目需要刷新。
 * @param onPredictiveBackAction 返回手势动作：打开「更多」面板或切换焦点应用形态。
 * @param onGestureBarTapAction 手势横条轻击：执行自由浮窗四态循环或「先回桌面再收贴边浮标」。
 * @param onRadialPreview 设置页拖动「命中范围」时的实时预览；在主线程调用。
 * @param onRadialPreviewEnd 命中范围预览结束；在主线程调用。
 *
 * 其中 onGestureBarTapAction、onRadialPreview、onRadialPreviewEnd 由接收器经
 * 主线程 Handler 投递后调用，调用方不再重复投递：窗口与任务操作都要求在主线程执行。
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
    private val onGestureBarTapAction: () -> Unit,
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
                // （「拉起键盘」这类新开关在重启前完全不生效就是这个原因）。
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
     * 手势横条·轻击：SystemUI 识别到横条轻击且预门禁通过后广播过来的动作。
     *
     * 只认 SystemUI / 系统进程 / 模块自身发出的广播；最终门禁与动作执行在主线程完成
     * （[GestureBarActionHandler]），这里只做来源校验与投递。
     */
    private val gestureBarTapReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(receiverContext: Context?, intent: Intent?) {
                if (intent?.action != ModulePreferences.ACTION_GESTURE_BAR_TAP) return
                if (!senders.isPredictiveBackSender(sentFromUid)) {
                    logger(Log.WARN, "GESTURE_BAR_TAP_FOREIGN_SENDER_" + sentFromUid, null)
                    return
                }
                if (!ColorOsPlatform.isColorOs17OrNewer) return
                debug("GESTURE_BAR_TAP_RECV")
                handler.post {
                    runCatching { onGestureBarTapAction() }
                        .onFailure {
                            logger(Log.WARN, "GESTURE_BAR_TAP_ACTION_EXCEPTION", it)
                        }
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

    /** 「更多」面板的「最近文件」：侧边栏进程请求让原生侧边栏自己弹出文件袋。 */
    private val panelNativeReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(receiverContext: Context?, intent: Intent?) {
                if (intent?.action != ModulePreferences.ACTION_PANEL_OPEN_NATIVE) return
                if (!senders.isSidebarSender(sentFromUid)) {
                    logger(Log.WARN, "SYSTEM_PANEL_NATIVE_FOREIGN_SENDER_" + sentFromUid, null)
                    return
                }
                handler.post {
                    if (!sidebar.openNativePanel()) {
                        debug("SYSTEM_PANEL_OPEN_NATIVE_FAILED")
                    }
                }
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
                panelNativeReceiver,
                android.content.IntentFilter(ModulePreferences.ACTION_PANEL_OPEN_NATIVE),
                Context.RECEIVER_EXPORTED,
            )
            debug("SYSTEM_PANEL_NATIVE_OBSERVER_READY")
        } catch (caught: RuntimeException) {
            logger(Log.WARN, "SYSTEM_PANEL_NATIVE_OBSERVER_UNAVAILABLE", caught)
        }
    }

    /** 手势横条·轻击：SystemUI 在轻击预门禁通过后广播过来，接收侧按发起方 UID 过滤。 */
    internal fun registerGestureBarTapObserver() {
        try {
            context.registerReceiver(
                gestureBarTapReceiver,
                android.content.IntentFilter(ModulePreferences.ACTION_GESTURE_BAR_TAP),
                Context.RECEIVER_EXPORTED,
            )
            debug("GESTURE_BAR_TAP_OBSERVER_READY")
        } catch (caught: RuntimeException) {
            logger(Log.WARN, "GESTURE_BAR_TAP_OBSERVER_UNAVAILABLE", caught)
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
 * 判定在 logic/radial/RadialRules.kt，这里负责解析并缓存目标应用的 uid。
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
 * 只读宿主状态，不做判断；形态判断在 logic/radial/RadialRules.kt。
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
     * 于是分身与主应用会被混成同一个实例：切换形态或核对同包其它任务时会算错目标。
     * 这里按 Task → ActivityRecord 的顺序找。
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

    /** 任务当前的窗口 bounds（读不到返回 null）；供手势横条循环判断窗口连续稳定。 */
    internal fun boundsOf(task: Any): android.graphics.Rect? =
        try {
            OemReflection.callNoArg(task, "getBounds") as? android.graphics.Rect
        } catch (_: RuntimeException) {
            null
        }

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

    /** 根容器下所有显示内容的全部任务；取不到返回 null。用于关闭卡片前核对同包同用户是否还有其它任务。 */
    internal fun tasksOfAllDisplays(): List<Any>? =
        try {
            val atms = OemReflection.readField(windowController, "mAtms") ?: return null
            val root = OemReflection.readField(atms, "mRootWindowContainer") ?: return null
            val collected = ArrayList<Any>(8)
            collectTasks(root, collected, 0)
            collected
        } catch (_: ReflectiveOperationException) {
            null
        } catch (_: RuntimeException) {
            null
        }

    /**
     * 同包同用户是否还有其它任务（排除 excludeTaskId）。
     *
     * 返回 null 表示任务树读取失败（未知）：调用方保守处理，不据此追加 forceStop。
     * 其它任务的用户号读不到（-1）时按「可能存在」处理，避免误杀。
     */
    internal fun hasOtherTaskOfPackage(
        packageName: String,
        userId: Int,
        excludeTaskId: Int,
    ): Boolean? {
        val tasks = tasksOfAllDisplays() ?: return null
        return tasks.any { task ->
            if (taskIdOf(task) == excludeTaskId) return@any false
            if (packageOfTask(task) != packageName) return@any false
            val taskUser = userIdOf(task)
            taskUser < 0 || taskUser == userId
        }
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

    /** 任务当前 windowingMode（1 全屏、2 画中画、3/4 分屏、5/6 多窗口）；取不到返回 null。 */
    internal fun windowingModeOf(task: Any): Int? =
        try {
            OemReflection.requireMethod(task.javaClass, "getWindowingMode", 0)
                .invoke(task) as? Int
        } catch (_: ReflectiveOperationException) {
            null
        } catch (_: RuntimeException) {
            null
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

// ColorOS 自由窗手势会话与桌面手势识别。


/**
 * 底角手势会话：从底角按下到抬手之间的状态机，以及指针队列的消费。
 *
 * 会话状态的迁移规则、取消观察窗与交给菜单引擎的规则在 logic/FreeformGestureSession；
 * 本实现读取设置、手势环境与浮层状态，驱动菜单引擎，并按引擎给出的动作操作菜单浮层。
 *
 * 线程：指针队列在主线程逐条处理，[processPointerEvent]、[handlePointerEvent] 与各条收场路径
 * 都只在主线程运行，浮层操作因此直接执行，不再投递。监视器线程只经 [markPilferTaken]、
 * [logFirstPilfer] 与 [dropPilferState] 触碰「抢流即激活」的落点与抢流诊断标记：
 * 这两项由主线程与监视线程共同读写且不加锁，主线程在会话推进与收场时复位，
 * 监视线程上的抢流判定（ColorOsFreeformMonitorDispatch）在命中时写入。
 *
 * @param handler 主线程的 Handler；取消观察窗的到期通知经它延迟投递。
 * @param environment 环境监视器；用来判断手势环境是否允许。
 * @param gate 手势环境门禁；按下时的环境校验与手势进行中的动态复查。
 * @param pointerChannel 输入通道；判断排队事件是否仍然有效，并在放弃一条流之后停止复制它。
 * @param overlayHost 菜单浮层的宿主；激活时创建浮层，收场时移除。
 * @param touchRegion 触摸窗口；菜单之外的按下是否关闭菜单由它的手势区高度划界。
 * @param currentSettings 协调器的设置快照；每次读取都取最新值。
 * @param touchSlop 系统的 touchSlop（像素），手势参数的输入之一。
 * @param onGestureStarted 新的按下开始了一轮手势，菜单会话的代次随之递增。
 * @param onEnvironmentUnavailable 环境监视器不可用时的重试，由调用方限频并投递到主线程。
 * @param onProcessingFailed 指针事件处理抛出异常后的收场，输入通道随之注销。
 */
internal class ColorOsFreeformGestureSession(
    private val context: Context,
    private val handler: Handler,
    private val environment: ModuleEnvironmentState,
    private val gate: ColorOsFreeformEnvironmentGate,
    private val pointerChannel: ColorOsFreeformPointerChannel,
    private val overlayHost: ColorOsFreeformOverlayHost,
    private val touchRegion: ColorOsFreeformTouchRegion,
    private val logger: (priority: Int, code: String, throwable: Throwable?) -> Unit,
    private val debug: (String) -> Unit,
    private val trace: (String) -> Unit,
    private val currentSettings: () -> ModuleSettingsSnapshot,
    private val touchSlop: Float,
    private val onGestureStarted: () -> Unit,
    private val onEnvironmentUnavailable: () -> Unit,
    private val onProcessingFailed: () -> Unit,
) {
    /** 设置快照与协调器共用：每次读取都取最新值。 */
    private val lastSettings: ModuleSettingsSnapshot get() = currentSettings()

    /** 当前菜单浮层；窗口的创建与移除在 [ColorOsFreeformOverlayHost]，这里只读。 */
    private val overlay: CornerRadialOverlayView?
        get() = overlayHost.overlay

    /** 菜单引擎：判定底角斜推是否激活、更新选中项、提交或取消。 */
    private val gestureEngine = CornerGestureEngine()

    /** 会话状态；迁移规则在 [FreeformGestureSessionState]。 */
    private val state = FreeformGestureSessionState()

    /** 抢流后的取消观察窗。 */
    private val cancelWatch = FreeformCancelWatch()

    /** 抢流即激活：抢流成功那刻的角侧与原始落点，系统重发的按下到达时消费。监视器线程写，主线程读。 */
    private var pilferActivateSide: CornerSide? = null

    private var pilferActivateX = 0f

    private var pilferActivateY = 0f

    /** 本条手势是否已经输出过抢流诊断，防止每帧重复打点；监视器线程与主线程读写。 */
    private var pilferLoggedThisGesture = false

    /** 主线程处理一条排队的指针事件。 */
    internal fun processPointerEvent(queued: QueuedPointerEvent) {
        val event = queued.event
        try {
            if (!pointerChannel.isCurrent(queued.generation)) return
            if (event.actionMasked != MotionEvent.ACTION_DOWN && !pointerChannel.shouldForward(queued.stream)) return
            if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                onGestureStarted()
            }
            handlePointerEvent(event)
            if (!shouldKeepPointerStream()) {
                state.revokeEnvironmentApproval()
                state.releaseGestureConfig()
                pointerChannel.ignore(queued.stream)
            }
        } catch (caught: RuntimeException) {
            gestureEngine.cancel()
            overlayHost.removeOverlay()
            onProcessingFailed()
            logger(Log.ERROR, "SYSTEM_POINTER_PROCESSING_FAILED", caught)
        } finally {
            event.recycle()
        }
    }

    /** 这条指针流的后续事件是否还要继续复制给菜单引擎。 */
    private fun shouldKeepPointerStream(): Boolean =
        FreeformGestureEventPolicy.keepsPointerStream(state.environmentApproved, gestureEngine.phase)

    /** 监视线程：抢流成功，记下角侧与原始落点，系统重发的按下到达时直接呼出菜单。 */
    internal fun markPilferTaken(side: CornerSide, x: Float, y: Float) {
        pilferActivateSide = side
        pilferActivateX = x
        pilferActivateY = y
    }

    /**
     * 监视线程：抢流诊断只在本条手势第一次抢准时输出一次。
     *
     * 抢流成功后判定实例仍停在「已按下」，每一帧移动都会再次进入抢流判定；
     * 每次进入都输出会让单条手势产生数百行日志，并带来每帧的字符串开销。
     */
    internal fun logFirstPilfer(movedPx: Float) {
        if (pilferLoggedThisGesture) return
        pilferLoggedThisGesture = true
        trace("SYSTEM_PILFER_AT_" + movedPx.toInt() + "PX")
    }

    /** 监视线程：这条指针流已由桌面返回手势接手，丢弃残留的抢流激活与诊断标记，后续帧不再误触发抢流。 */
    internal fun dropPilferState() {
        pilferLoggedThisGesture = false
        pilferActivateSide = null
    }

    private fun handlePointerEvent(event: MotionEvent) {
        val action = pointerActionOf(event.actionMasked)
        val isDown = action == FreeformPointerAction.Down
        val now = SystemClock.uptimeMillis()
        // 会话间隙保护：抢流后指针流被系统截断（没有抬手或取消）时，抢流会话会一直停在进行中，
        // 之后每一次新的按下都会被当成「抢流后系统重发的按下」，菜单无法再激活。
        // 只在新的按下时判定：手指按住不动挑选图标时，两次移动之间的间隔可以很长，
        // 在任意事件上按间隔复位会把仍在进行的手势当成已断开的流，表现为挑选过程中菜单失灵。
        if (isDown && state.isStaleSession(now)) {
            trace("SYSTEM_GESTURE_SESSION_RESET_STALE")
            state.endStaleSession()
            gestureEngine.cancel()
        }
        state.lastEventAt = now
        val settings = lastSettings
        // 「启用交互」关掉后彻底不响应底角手势：正在进行的这次也立刻收掉。
        if (!settings.radialInteractionEnabled) {
            if (isDown) {
                trace("SYSTEM_GESTURE_SKIPPED_RADIAL_OFF")
            }
            cancelActiveGesture()
            return
        }
        if (!pointerChannel.pointerRegistered || !environment.isGestureAllowed()) {
            if (isDown) {
                // 环境监视器可能启动时瞬时失败（内部已回滚、可重入）：随本次 DOWN 重试，
                // 不得一次失败后永久 ENV_UNAVAILABLE。
                if (environment.gestureBlockReason() == "ENV_UNAVAILABLE") onEnvironmentUnavailable()
                trace("SYSTEM_GESTURE_SKIPPED_ENV_" + environmentRejectionReason())
            }
            cancelActiveGesture()
            return
        }
        if (isDown && state.pilferSessionActive) {
            activateOnResentDown()
            return
        }
        if (isDown) {
            // 每次按下重置抢流诊断标记：本条手势的抢流诊断只输出第一次。
            pilferLoggedThisGesture = false
            // 按下这一行在诊断模式下无条件记录，每根手指只有一行，热路径负担可以忽略。
            // 把「拉起键盘」的两个输入一并输出：设置值与当前输入法可见性，
            // 用来定位「开关已打开但菜单仍呼出」时是哪一环没有生效。
            // 输入法可见性要走 WMS 反射链，先确认诊断模式开启再求值，
            // 否则每次按下都要为一条不会输出的日志执行整条反射。
            if (io.github.hoerire.free.log.VerboseLog.enabled) {
                trace(
                    "SYSTEM_GESTURE_DOWN_" + event.x.toInt() + "_" + event.y.toInt() +
                        "_kb" + lastSettings.pauseInKeyboard +
                        "_ime" + gate.isInputMethodVisible(),
                )
            }
            state.setEnvironmentApproved(gate.isGestureEnvironmentAllowed())
            if (!state.environmentApproved) {
                trace("SYSTEM_GESTURE_REJECTED_" + environmentRejectionReason())
                state.releaseGestureConfig()
                return
            }
        } else if (!state.environmentApproved) {
            return
        }
        if (overlay != null && !gate.isDynamicEnvironmentAllowed()) {
            state.revokeEnvironmentApproval()
            cancelActiveGesture()
            return
        }
        val metrics = context.resources.displayMetrics
        val config =
            if (isDown) {
                AdaptiveCornerGestureConfig.create(
                    displayWidth = metrics.widthPixels.toFloat(),
                    displayHeight = metrics.heightPixels.toFloat(),
                    touchSlop = touchSlop,
                    density = metrics.density,
                    triggerRangeDp = settings.cornerTriggerRangeDp,
                    leftEnabled = settings.leftCornerEnabled,
                    rightEnabled = settings.rightCornerEnabled,
                ).also { state.adoptGestureConfig(it) }
            } else {
                state.gestureConfig ?: return
            }
        val gestureAction = feedEngine(event, action, config)
        if (FreeformGestureEventPolicy.wakesCancelWatch(action)) cancelWatch.onActivity()
        if (gestureAction is GestureAction.Ignore) {
            debug("SYSTEM_GESTURE_IGNORE")
        }
        applyEngineAction(gestureAction)
        if (FreeformGestureEventPolicy.endsGesture(action)) state.endGesture()
    }

    /**
     * 抢流后系统重发的那次按下。
     *
     * 这次按下的坐标是手指当前位置，不是原始落点，因此不交给菜单引擎：引擎一旦重新按下，
     * 已积累的位移会被清零，激活阈值实际变成「从重发点起算」，短滑无法呼出菜单；
     * 引擎也不能复位：随后的取消会让整条流断开，菜单定格。
     *
     * 抢流即激活：抢流判定已经确认这是底角手势的斜向内推（方向判据在抢流时已经通过）。
     * 快速轻扫的移动流在抢流后数毫秒就被抬手或取消截断，等移动攒够激活阈值来不及；
     * 这里直接消费抢流时记下的角侧与原始落点，立即呼出菜单，激活与抢流合并为同一事件。
     */
    private fun activateOnResentDown() {
        val pendingSide = pilferActivateSide
        if (pendingSide != null && overlay == null) {
            pilferActivateSide = null
            state.activate()
            trace(
                "SYSTEM_GESTURE_ACTIVATE_INSTANT_" + pendingSide.name + "_" +
                    pilferActivateX.toInt() + "_" + pilferActivateY.toInt(),
            )
            val shown = overlayHost.showOverlay(side = pendingSide, x = pilferActivateX, y = pilferActivateY)
            if (!shown) {
                state.endPilferSession()
                gestureEngine.cancel()
            }
        } else {
            pilferActivateSide = null
        }
    }

    /** 把这一帧交给菜单引擎；规则在 [FreeformGestureEnginePolicy]，宿主事件按动作的需要读取。 */
    private fun feedEngine(event: MotionEvent, action: FreeformPointerAction, config: CornerGestureConfig): GestureAction {
        val feed =
            FreeformGestureEnginePolicy.feed(
                engine = gestureEngine,
                action = action,
                config = config,
                pilferSessionActive = state.pilferSessionActive,
                pressed = {
                    FreeformPointerSample(event.getPointerId(0), event.pointerCount, event.x, event.y)
                },
                moved = {
                    val index = event.findPointerIndex(event.getPointerId(0)).coerceAtLeast(0)
                    FreeformPointerSample(
                        event.getPointerId(index),
                        event.pointerCount,
                        event.getX(index),
                        event.getY(index),
                    )
                },
                liftedPointerId = { event.getPointerId(event.actionIndex) },
            )
        return when (feed) {
            is FreeformEngineFeed.Handled -> feed.action
            FreeformEngineFeed.HoldForCancelWatch -> {
                // 抢流之后系统可能给旧流发一次 CANCEL。直接当成取消会立刻复位引擎，
                // 所以先挂一个观察窗：观察窗内没有任何 MOVE 才认定为流已断、按取消收场；
                // 有 MOVE 说明流还活着，观察窗随即作废（见 [cancelWatch]）。
                scheduleCancelWatch()
                GestureAction.Ignore
            }
        }
    }

    /** 按菜单引擎给出的动作更新菜单浮层与选中项。 */
    private fun applyEngineAction(action: GestureAction) {
        when (action) {
            is GestureAction.Activate -> {
                state.activate()
                trace(
                    "SYSTEM_GESTURE_ACTIVATE_" + action.side.name + "_" +
                        action.x.toInt() + "_" + action.y.toInt(),
                )
                // 「保持挂起」时屏幕上已经有一份菜单：此时从底角起手的上滑（回桌面、进入最近任务）
                // 也会被判定为激活，照常重建会出现菜单收起后又弹出的现象；
                // 已有浮层时不再重建，这次手势交回系统。
                if (overlay != null && lastSettings.radialKeepOpen) {
                    trace("SYSTEM_GESTURE_ACTIVATE_IGNORED_PINNED")
                    gestureEngine.cancel()
                } else {
                    val shown =
                        overlayHost.showOverlay(
                            side = action.side,
                            x = action.x,
                            y = action.y,
                        )
                    if (!shown) {
                        // 空菜单跳过或浮层创建失败：结束本轮抢流会话，不留下等待浮层收场的状态。
                        state.endPilferSession()
                        gestureEngine.cancel()
                    }
                }
            }
            is GestureAction.Update -> {
                val selected = overlay?.updateGesture(action.x, action.y)
                gestureEngine.setSelection(selected)
            }
            is GestureAction.Commit -> {
                val view = overlay
                // 「保持挂起」开启时不判误触；未开启时，入场放行前只有落在选中格终态命中范围内的松手才提交，
                // 展开途中扫过的格子仍按误触取消。
                if (view != null && !view.isSettled() && !lastSettings.radialKeepOpen && !view.isSelectionFinal()) {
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
    }

    /** 宿主 MotionEvent 的动作到底角手势动作类别的映射。 */
    private fun pointerActionOf(actionMasked: Int): FreeformPointerAction =
        when (actionMasked) {
            MotionEvent.ACTION_DOWN -> FreeformPointerAction.Down
            MotionEvent.ACTION_MOVE -> FreeformPointerAction.Move
            MotionEvent.ACTION_UP -> FreeformPointerAction.Up
            MotionEvent.ACTION_CANCEL -> FreeformPointerAction.Cancel
            MotionEvent.ACTION_POINTER_DOWN -> FreeformPointerAction.PointerDown
            MotionEvent.ACTION_POINTER_UP -> FreeformPointerAction.PointerUp
            else -> FreeformPointerAction.Other
        }

    /**
     * 抢流后收到系统 CANCEL 时启动观察窗；观察窗的规则在 [FreeformCancelWatch]。
     *
     * 抢流在移动帧调用，此时这一帧指针已经分发；系统夺流时会重发按下并取消旧流，
     * 重启后的通道可能不再投递任何事件（日志显示取消之后连续 3.2 秒没有移动、菜单定格）。
     * 这时没有「是否仍在交互」的外部依据，唯一可靠的判据是「观察窗内有没有 MOVE 给这条流续命」。
     */
    private fun scheduleCancelWatch() {
        val token = cancelWatch.request() ?: return
        handler.postDelayed(
            {
                if (!cancelWatch.isElapsed(token)) return@postDelayed
                if (!state.pilferSessionActive) return@postDelayed
                trace("SYSTEM_GESTURE_CANCELLED_CLOSE")
                state.endPilferSession()
                cancelActiveGesture()
            },
            CANCEL_WATCH_MS,
        )
    }

    /** 取消当前手势：释放手势参数、复位菜单引擎，浮层只启动收场动画，窗口由退场结束后的回调移除。 */
    internal fun cancelActiveGesture() {
        state.releaseGestureConfig()
        gestureEngine.cancel()
        overlay?.cancelGesture()
    }

    /** 浮层创建失败时取消当前的菜单手势。 */
    internal fun cancelGesture() {
        gestureEngine.cancel()
    }

    /** 菜单提交或「更多」面板接管屏幕：结束当前的菜单手势，之后的指针事件不再进入菜单引擎。 */
    internal fun endMenuGesture() {
        state.revokeEnvironmentApproval()
        gestureEngine.cancel()
    }

    /**
     * 浮层关闭即本次手势收场：结束抢流会话并清空待消费的激活。
     *
     * 不清空时，下一次按下会被当作「抢流后系统重发的按下」，用上一轮手势残留的抢流信息
     * 立即呼出一份浮层；而新的流可能同样没有抬手（在底角被系统截断），该浮层只能等待超时，
     * 表现为呼出后卡住数秒。
     */
    internal fun onOverlayDismissed() {
        state.revokeEnvironmentApproval()
        gestureEngine.cancel()
        state.endPilferSession()
        pilferActivateSide = null
        state.lastEventAt = 0
    }

    /** 底角手势关闭或模块停用：仍在进行的菜单手势就地收场。 */
    internal fun resetActiveGesture() {
        state.revokeEnvironmentApproval()
        state.releaseGestureConfig()
        gestureEngine.cancel()
    }

    /**
     * 菜单之外的一次按下：关闭菜单。
     *
     * 整屏的触摸由 [CornerTouchRegionView] 接住（底部手势条除外），这条路径只兜底手势条那一条边：
     * 输入监视器看到按下就先收起挂起的菜单。从底部上滑是离开当前界面，挂起的菜单必须一起收起，
     * 否则它会留在窗口栈里，回到桌面后重新显示。
     */
    internal fun handleOutsideTouch(y: Float) {
        if (overlay == null) return
        val metrics = context.resources.displayMetrics
        val height = metrics.heightPixels.toFloat()
        val inset = touchRegion.gestureInsetPx().toFloat()
        // 菜单区域：由触摸窗口处理点选与点空白关闭，这里不重复。
        val inMenuRegion =
            FreeformOverlayGeometry.inMenuRegion(y, height, inset, CornerTouchRegionView.HEIGHT_FRACTION)
        if (inMenuRegion) return
        // 其余位置一律关闭，包括底部手势区：从底部上滑是离开当前界面（回桌面、进入最近任务），
        // 菜单必须一起收起。手势区不设例外：保留挂起的菜单会让它留在窗口栈中，
        // 回到桌面后重新显示，表现为菜单自行呼出。
        trace("SYSTEM_OVERLAY_OUTSIDE_CLOSE")
        // 只启动缩回动画：[cancelActiveGesture] 会调用浮层的 cancelGesture()，
        // 动画结束后由退场完成回调 onDismissRequested 收场。
        // 紧跟着移除浮层会立刻拆掉窗口，动画一帧都看不到。
        cancelActiveGesture()
    }

    /**
     * 触摸窗口收到的事件转成屏幕坐标，交给菜单做命中判定。
     *
     * 事件来自 [CornerTouchRegionView]：窗口贴屏幕顶部（offsetY 恒为 0），eventY 已经是屏幕坐标。
     * 这条路径只在菜单已经显示时使用：手势进行中的选格走输入监视器，这里是触摸窗口上的点选
     * （含「保持挂起」后的单击），也可能是系统把呼出手势抬手补成的一次 tap。
     * 静默窗口按事件自身的时间戳相对菜单显示时刻判定（[RadialHitRules.isTapInGraceAt]）：
     * 窗口内的 DOWN/MOVE 不更新选中，UP 不提交也不关闭、CANCEL 不收起；
     * 入场放行前的点选交给 [RadialHitRules.touchRegionReleaseAction] 决定保持还是按误触取消。
     */
    internal fun handleTouchRegionEvent(event: MotionEvent, offsetY: Int) {
        val view = overlay ?: return
        // 内建「更多」面板本身即为可触摸窗口，触摸层这时候不该再判空白与选格。
        if (view.isPanelMode()) return
        val x = event.x
        val y = event.y + offsetY
        val inGrace = RadialHitRules.isTapInGraceAt(event.eventTime, view.shownAtUptime())
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                if (inGrace) {
                    trace(
                        "SYSTEM_TOUCH_REGION_GRACE_" +
                            if (event.actionMasked == MotionEvent.ACTION_DOWN) "DOWN" else "MOVE",
                    )
                    return
                }
                val selected = view.updateGesture(x, y)
                gestureEngine.setSelection(selected)
            }
            MotionEvent.ACTION_UP -> {
                val action =
                    RadialHitRules.touchRegionReleaseAction(
                        keepOpen = view.isKeepOpen(),
                        entrySettled = view.isSettled(),
                        inGrace = inGrace,
                        selection = { view.updateGesture(x, y) },
                    )
                when (action) {
                    RadialTouchRegionAction.IgnoreGrace -> {
                        debug("SYSTEM_HIT_RELEASE_TOUCH_REGION_GRACE")
                    }
                    RadialTouchRegionAction.KeepOpenEarly -> {
                        debug("SYSTEM_HIT_RELEASE_TOUCH_REGION_EARLY_KEEP_OPEN")
                        view.commit(RadialReleaseTarget.KeepOpen)
                    }
                    RadialTouchRegionAction.CancelEarly -> {
                        debug("SYSTEM_HIT_RELEASE_TOUCH_REGION_TOO_EARLY")
                        cancelActiveGesture()
                    }
                    RadialTouchRegionAction.CloseBlank -> {
                        // 点在菜单之外：即点空白关闭。缺少这一分支时，
                        // 主窗口又不可触摸，菜单会一直挂在屏幕上无法关闭。
                        trace("SYSTEM_OVERLAY_TOUCH_BLANK_CLOSE")
                        cancelActiveGesture()
                    }
                    RadialTouchRegionAction.Release -> {
                        trace("SYSTEM_HIT_RELEASE_TOUCH_REGION")
                        view.finishGesture()
                    }
                }
            }
            MotionEvent.ACTION_CANCEL -> {
                if (inGrace) {
                    trace("SYSTEM_TOUCH_REGION_GRACE_CANCEL")
                    return
                }
                view.cancelGesture()
            }
        }
    }

    /** 触摸窗口上的返回键：有菜单时按点空白关闭收场，没有菜单时交还给系统。 */
    internal fun onTouchRegionBackPressed(): Boolean {
        if (overlay == null) return false
        trace("SYSTEM_OVERLAY_BACK_KEY")
        // 与点空白关闭走同一条收场路径：取消手势、清抢流会话、移除窗口。
        cancelActiveGesture()
        return true
    }

    /** 诊断模式里标注菜单为什么被拦下：暂停规则或关键系统界面在前台。 */
    private fun environmentRejectionReason(): String =
        gate.blockReason() ?: "UNKNOWN"

    private companion object {
        /**
         * 抢流被 CANCEL 后，等这么久没有 MOVE 就按取消收场。
         *
         * 观察窗必须覆盖「按住不动挑选图标」的停顿：取 150ms 时，手指停顿半秒就会被判成
         * 流已断，菜单在挑选过程中自行收起。400ms 仍能及时回收真正断开的流。
         */
        const val CANCEL_WATCH_MS = 400L
    }
}

/**
 * 桌面手势识别：桌面前台时的返回手势（「返回手势 → 桌面返回」）与「上下滑动」打开「更多」面板。
 *
 * 两条识别都只在 system_server 的输入监视器线程上运行，全程只观察、不抢流；
 * 是否抢流由监视线程上的事件分发（ColorOsFreeformMonitorDispatch）按返回值决定。
 * 起手门禁在 logic/（DesktopSwipePanelPolicy），动作执行前的校验与执行交给「更多」面板、
 * 形态切换与协调器。
 *
 * @param environment 环境监视器；用来读取前台应用是否为桌面。
 * @param overlayPresent 屏幕上是否已有菜单浮层；已有浮层时不开始跟踪。
 * @param inCornerZone 按下是否落在底角手势的热区内（可外扩 margin 倍）；热区内的流归底角手势。
 * @param releaseCornerStream 这条流归桌面返回手势：通知监视线程上的事件分发放弃它的角区归属。
 * @param performAction 执行返回手势动作：打开「更多」面板或切换焦点应用的形态。
 * @param currentSettings 协调器的设置快照；每次读取都取最新值。
 */
/** 桌面手势起手被拒诊断的同因最小输出间隔（毫秒）：起手被拒每次滑动都触发，按原因聚合。 */
private const val SWIPE_REJECT_LOG_INTERVAL_MS = 5_000L

internal class ColorOsFreeformDesktopGestures(
    private val context: Context,
    private val handler: Handler,
    private val environment: ModuleEnvironmentState,
    private val gate: ColorOsFreeformEnvironmentGate,
    private val logger: (priority: Int, code: String, throwable: Throwable?) -> Unit,
    private val debug: (String) -> Unit,
    private val morePanel: ColorOsFreeformMorePanel,
    private val formSwitcher: ColorOsFreeformFormSwitcher,
    private val currentSettings: () -> ModuleSettingsSnapshot,
    private val overlayPresent: () -> Boolean,
    private val inCornerZone: (event: MotionEvent, margin: Float) -> Boolean,
    private val releaseCornerStream: () -> Unit,
    private val performAction: (action: String, sideLeft: Boolean, x: Float, y: Float, requireNoOverlay: Boolean) -> Unit,
) {
    /** 设置快照与协调器共用：每次读取都取最新值。 */
    private val lastSettings: ModuleSettingsSnapshot get() = currentSettings()

    /** 起手被拒诊断节流：按原因每 5 秒最多一行，放行时带 _x<次数>。 */
    private val rejectLogThrottle = io.github.hoerire.free.log.LogThrottle()
    /** 桌面返回手势：只在「返回手势 → 桌面返回」开启且桌面在前台时介入。 */
    internal val desktopBackTracker = PredictiveBackDesktopTracker()

    /** 桌面「上下滑动」打开「更多」面板的识别器（仅 monitor 线程读写）。 */
    internal val desktopSwipeTracker = DesktopSwipePanelTracker()

    /**
     * 当前这条指针流已由桌面返回手势接手（仅 monitor 线程读写）。
     *
     * 与 [PredictiveBackDesktopTracker.isActive] 的区别：即使中途命中被拒、多指取消等
     * 让 tracker 回到 Idle，这条流的后续 MOVE/UP 仍按桌面临界处理，不再进入角区逻辑与抢流。
     */
    internal var desktopBackStream = false

    /**
     * 桌面返回手势（「返回手势 → 桌面返回」）：桌面/启动器前台没有返回目标，系统不会开始
     * 返回手势，所以这里在 system_server 的输入监视器上补上边缘内滑识别，并复用与应用内
     * 相同的方向判定（[PredictiveBackDesktopTracker] / [PredictiveBackSwipeTracker]）。
     *
     * 桌面路径全程只观察、不抢流、不注入取消：SystemUI 的原生侧滑预览需要继续收到事件，
     * 由系统照常维持与收起。手指越过方向/距离阈值的那一帧就做前置校验并立即执行动作
     * （与手势内越过阈值即触发一致）；同一流的后续 MOVE/UP 只维持归属与清理，不会重复执行。
     * ACTION_CANCEL 与多指按下会结束跟踪：未命中的流不再补触发，已执行的动作不回滚。
     */
    internal fun handleDesktopBackSwipe(event: MotionEvent) {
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
                releaseCornerStream()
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
                    releaseCornerStream()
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
        performAction(
            trigger.action,
            trigger.leftEdge,
            trigger.x,
            trigger.y,
            isMorePanel,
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
            val suffix =
                rejectLogThrottle.take(
                    "DESKTOP_BACK_SWIPE_REJECT_" + reason,
                    android.os.SystemClock.uptimeMillis(),
                    SWIPE_REJECT_LOG_INTERVAL_MS,
                )
            if (suffix != null) debug("DESKTOP_BACK_SWIPE_START_REJECT_" + reason + suffix)
            return false
        }
        return true
    }

    private fun desktopBackStartBlockReason(event: MotionEvent): String? {
        if (overlayPresent()) return "OVERLAY_PRESENT"
        gate.blockReason()?.let { return "ENV_" + it }
        if (environment.foregroundPackageName() !in ColorOsFreeformFormSwitcher.LAUNCHER_PACKAGES) return "NOT_LAUNCHER"
        if (!event.isFromSource(android.view.InputDevice.SOURCE_TOUCHSCREEN)) return "NOT_TOUCHSCREEN"
        if (event.pointerCount != 1 || event.getToolType(0) != MotionEvent.TOOL_TYPE_FINGER) {
            return "NOT_SINGLE_FINGER"
        }
        // 起手落在底角热区里的流仍归底角手势，不参与桌面返回手势。
        if (inCornerZone(event, CORNER_BLOCK_MARGIN)) return "CORNER_ZONE"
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
    internal fun handleDesktopVSwipe(event: MotionEvent): Boolean {
        val settings = lastSettings
        // 桌面手势属于系统手势功能，仅支持 ColorOS 17+。
        if (!ColorOsPlatform.isColorOs17OrNewer || !settings.desktopSwipePanelEffective) {
            desktopSwipeTracker.reset()
            return false
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                desktopSwipeTracker.reset()
                val reason = desktopSwipeStartBlockReason(event)
                if (reason != null) {
                    val suffix =
                        rejectLogThrottle.take(
                            "DESKTOP_SWIPE_PANEL_REJECT_" + reason,
                            android.os.SystemClock.uptimeMillis(),
                            SWIPE_REJECT_LOG_INTERVAL_MS,
                        )
                    if (suffix != null) {
                        debug("DESKTOP_SWIPE_PANEL_START_REJECT_" + reason + suffix)
                    }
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
            overlayPresent = overlayPresent(),
            environmentBlockReason = gate.blockReason(),
            foregroundInLauncher = environment.foregroundPackageName() in ColorOsFreeformFormSwitcher.LAUNCHER_PACKAGES,
            fromTouchscreen = event.isFromSource(android.view.InputDevice.SOURCE_TOUCHSCREEN),
            singleFinger =
                event.pointerCount == 1 &&
                    event.getToolType(0) == MotionEvent.TOOL_TYPE_FINGER,
            inCornerZone = inCornerZone(event, CORNER_BLOCK_MARGIN),
        )

    private companion object {
        /** 桌面手势 / 桌面返回手势的角区禁区倍数：底角热区半径 × 这个值。 */
        const val CORNER_BLOCK_MARGIN = 1.6f
    }
}

// ColorOS 自由窗窗口动作：系统入口、形态切换、贴边浮标与触摸窗口。


/**
 * 小窗系统入口的执行：就地切普通小窗、切回全屏、切迷你窗、前置已有窗口。
 *
 * 只调用宿主已有的入口，模块不创建、不移动、不缩放窗口；每个入口与手动点击走宿主的同一个方法，
 * 动画与状态机因此一致。是否调用由调用方按 logic/ 的决策决定。
 *
 * @param windowController 宿主的小窗控制器；switchState 等入口在系统全局锁内调用。
 * @param debug 诊断模式下的调试日志出口。
 * @param currentSettings 协调器的设置快照；每次读取都取最新值。
 */
internal class ColorOsFreeformWindowActions(
    private val windowController: Any,
    private val taskReader: ColorOsFreeformTaskReader,
    private val logger: (priority: Int, code: String, throwable: Throwable?) -> Unit,
    private val debug: (String) -> Unit,
    private val currentSettings: () -> ModuleSettingsSnapshot,
) {
    /** 设置快照与协调器共用：每次读取都取最新值。 */
    private val lastSettings: ModuleSettingsSnapshot get() = currentSettings()

    /** FlexibleTaskAnimationMonitor 单例缓存：动画场景注册表是 switchState/贴边动画的可靠完成信号。 */
    private var animationMonitorCache: Any? = null
    private var animationMonitorResolved = false

    /** 系统小窗服务实例；模块跑在 system_server 内，直接读控制器的现成字段。 */
    internal fun flexibleWindowService(): Any? =
        OemReflection.readField(windowController, "mFlexibleWindowManagerService")

    /**
     * 让系统把该包处于迷你窗/贴边挂起状态的窗口切回可见小窗。
     *
     * 用系统的 toggleFlexibleWindow(String)：这是侧边栏等外部入口用的那条路径，
     * 内部会把动作投递到小窗动画执行器，自己处理迷你态恢复。
     */
    internal fun toggleFlexibleWindow(packageName: String): Boolean =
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

    /** 浮动窗口 → 全屏：系统自己的入口 `moveFocusedTaskToFullscreen(Task)`。 */
    internal fun switchFocusedTaskToFullscreen(task: Any): Boolean =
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
    internal fun switchFocusedFullscreenToZoom(
        tasks: List<Any>?,
        packageName: String,
        userId: Int = 0,
    ): Boolean {
        val service = flexibleWindowService() ?: return false
        // 系统正在播同一次切换动画时不插队：插了会被它自己判成状态冲突而丢弃。
        if (isAnimatingSwitchToZoom(service)) return false
        val task = taskReader.findFocusedFullscreenTaskOf(tasks, packageName, userId) ?: return false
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

    /** 系统此刻是否正在播「全屏→小窗」转场；供手势横条迷你窗两步转换等待第一步完成。 */
    internal fun isSwitchToZoomAnimating(): Boolean {
        val service = flexibleWindowService() ?: return false
        return isAnimatingSwitchToZoom(service)
    }

    /**
     * 系统是否正在播小窗↔迷你窗形态切换动画（FlexibleTaskController.isFlexibleSwitchStateAnimating
     * 或 isFlexibleToMiniAnimating）。方法缺失按「没有」处理。
     */
    internal fun isFlexibleSwitchAnimating(): Boolean {
        if ((OemReflection.call(windowController, "isFlexibleSwitchStateAnimating") as? Boolean) == true) {
            return true
        }
        return (OemReflection.call(windowController, "isFlexibleToMiniAnimating") as? Boolean) == true
    }

    /**
     * 系统是否正在播全屏↔浮窗切换动画（FlexibleTaskController.isFullToFlexibleAnimating）。
     * 与 isFlexibleSwitchAnimating 互补，供四态循环等待上一步动画彻底结束。
     */
    internal fun isFullToFlexibleAnimating(): Boolean =
        (OemReflection.call(windowController, "isFullToFlexibleAnimating") as? Boolean) == true

    /** 任务级 setIsSwitchStating 状态（FlexibleInfoManager.isSwitchStating）；读不到按 false。 */
    internal fun isFlexibleSwitchStating(task: Any): Boolean =
        try {
            val method =
                OemReflection.findMethod(windowController.javaClass, "getFlexibleInfoManager", task.javaClass)
                    ?: OemReflection.findMethodByArity(windowController.javaClass, "getFlexibleInfoManager", 1)
                    ?: return false
            val manager = method.invoke(windowController, task)
            (OemReflection.callNoArg(manager, "isSwitchStating") as? Boolean) == true
        } catch (_: ReflectiveOperationException) {
            false
        } catch (_: RuntimeException) {
            false
        }

    /**
     * 任务是否仍带有指定自定义转场标记（TaskExtImpl.hasFlexibleCustomTransitionType）。
     *
     * 例如 1024 在 switchState(2) 发起时置位、onAnimationEnd/Cancel 清除；16 在贴边最小化
     * 开始置位、退场收尾清除。读取失败按 false，由其它信号与超时兜底。
     */
    internal fun hasFlexibleTransitionFlag(task: Any, flag: Int): Boolean =
        try {
            val wrapper = OemReflection.callNoArg(task, "getWrapper") ?: return false
            val ext = OemReflection.callNoArg(wrapper, "getExtImpl") ?: return false
            (OemReflection.call(ext, "hasFlexibleCustomTransitionType", flag) as? Boolean) == true
        } catch (_: RuntimeException) {
            false
        }

    /** FlexibleTaskAnimationMonitor 单例（reflect，类未加载时每次重试，不永久缓存失败）。 */
    private fun flexibleAnimationMonitor(): Any? {
        if (animationMonitorResolved) return animationMonitorCache
        val monitor =
            runCatching {
                val type =
                    Class.forName(
                        "com.android.server.wm.FlexibleTaskAnimationMonitor",
                        false,
                        windowController.javaClass.classLoader,
                    )
                OemReflection.findMethod(type, "getInstance")?.invoke(null)
            }.getOrNull()
        if (monitor != null) {
            animationMonitorCache = monitor
            animationMonitorResolved = true
        }
        return monitor
    }

    /** FlexibleTaskAnimationMonitor 当前是否注册了任意浮窗动画场景（待播/播放中）。 */
    internal fun hasRegisteredFlexibleAnimationScenes(): Boolean {
        val monitor = flexibleAnimationMonitor() ?: return false
        return (OemReflection.callNoArg(monitor, "hasRegisteredScenes") as? Boolean) == true
    }

    /**
     * 指定任务当前注册中的浮窗动画场景；无则返回 null。
     *
     * switchState(2) 在 FlexibleTaskAnimationMonitor 登记
     * flexible_task_mini_switch_state#<taskId>，动画 onAnimationEnd/Cancel 回调里移除；
     * 贴边最小化动画登记 flexible_task_start_click_toggle_handle_info_anim_inner#<taskId>。
     * 场景是「动画真正结束」的可靠信号（覆盖 PENDING 待播阶段）。
     */
    internal fun activeFlexibleAnimationScene(task: Any): String? {
        val monitor = flexibleAnimationMonitor() ?: return null
        val taskId = taskReader.taskIdOf(task)
        if (taskId <= 0) {
            return if (hasRegisteredFlexibleAnimationScenes()) "any" else null
        }
        for (scene in FLEXIBLE_ANIMATION_SCENES) {
            val sceneId = scene + "#" + taskId
            val registered =
                OemReflection.call(monitor, "isSceneRegistered", sceneId) as? Boolean
            if (registered == true) return scene
        }
        return null
    }

    /**
     * 当前最上层的可见自由浮窗/迷你窗任务（系统 getTopMiniOrDefaultZoomTask）。
     *
     * 手势横条轻击落在自由浮窗/迷你窗上时，系统 transient recents 会把桌面短暂前置且
     * 不会把焦点还原到浮动窗；用这个入口找到屏幕上的浮动窗任务作为当前应用。
     * 取不到或方法缺失返回 null。
     */
    internal fun topFlexibleTask(): Any? =
        try {
            OemReflection.requireMethod(windowController.javaClass, "getTopMiniOrDefaultZoomTask", 0)
                .invoke(windowController)
        } catch (_: ReflectiveOperationException) {
            null
        } catch (_: RuntimeException) {
            null
        }

    /** 系统正在播「切到小窗」的动画；方法缺失按「没有」处理。 */
    internal fun isAnimatingSwitchToZoom(service: Any): Boolean =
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

    /** 该任务是否已在贴边浮标列表里；贴边浮标控制器不可用时返回 null。 */
    internal fun isTaskInFloatHandleList(taskId: Int): Boolean? {
        if (taskId <= 0) return false
        return try {
            val type =
                Class.forName(
                    OemClasses.FLOAT_HANDLE_CONTROLLER,
                    false,
                    windowController.javaClass.classLoader,
                )
            val handle =
                type.getDeclaredMethod("getInstance").apply { isAccessible = true }.invoke(null)
                    ?: return null
            OemReflection.requireMethod(handle.javaClass, "isInFloatingList", 1)
                .invoke(handle, taskId) as? Boolean
        } catch (_: ReflectiveOperationException) {
            null
        } catch (_: RuntimeException) {
            null
        }
    }

    /**
     * 迷你窗 → 贴边浮标：复用系统自己的最小化到贴边策略
     * `ExitFlexibleTaskToFloatStrategy`（系统把浮动窗收成贴边浮标的同一入口）。
     *
     * 由它按当前迷你窗 bounds/scale 建立 FloatHandleInfo、addFloatHandle，并在动画结束调用
     * exitFlexibleTask(..., 16, ...) 把任务迁进贴边浮标态并隐藏；不结束应用进程。
     * 这里只发起系统入口，是否真的进入贴边浮标由调用方轮询 isTaskInFloatHandleList
     * 与任务可见性确认；宿主缺少入口或任务不是带标题栏的浮动任务时返回 false。
     */
    internal fun dockFocusedMiniTask(task: Any): Boolean {
        val loader = windowController.javaClass.classLoader
        val packageName = taskReader.packageOfTask(task)
        val taskId = taskReader.taskIdOf(task)
        debug("SYSTEM_MINI_DOCK_REQUEST_" + packageName + "_task" + taskId)
        return try {
            if (OemReflection.call(windowController, "isFlexibleTaskAndHasCaption", task) as? Boolean == false) {
                debug("SYSTEM_MINI_DOCK_NO_CAPTION_" + packageName + "_task" + taskId)
                return false
            }
            val strategyClass =
                Class.forName(OemClasses.EXIT_FLEXIBLE_TASK_TO_FLOAT_STRATEGY, false, loader)
            val taskClass = Class.forName(OemClasses.TASK, false, loader)
            val constructor =
                strategyClass.declaredConstructors.firstOrNull { candidate ->
                    candidate.parameterTypes.size == 3 &&
                        candidate.parameterTypes[0] == taskClass &&
                        candidate.parameterTypes[1] == Boolean::class.javaPrimitiveType &&
                        candidate.parameterTypes[2] == Rect::class.java
                } ?: return false
            constructor.apply { isAccessible = true }
            val bounds =
                OemReflection.requireMethod(task.javaClass, "getBounds", 0).invoke(task) as? Rect
                    ?: Rect()
            val strategy = constructor.newInstance(task, true, bounds)
            // sourceFrom = 1：与手势横条底部触发同一来源口径。
            strategyClass.methods
                .firstOrNull { it.name == "setSourceFrom" && it.parameterTypes.size == 1 }
                ?.let { setter ->
                    setter.apply { isAccessible = true }
                    runCatching { setter.invoke(strategy, MINI_DOCK_SOURCE_FROM) }
                }
            val baseClass = Class.forName(OemClasses.ABS_FLEXIBLE_TASK_EXIT_STRATEGY, false, loader)
            val inner = windowController.javaClass.getMethod("exitFlexibleTaskWindowInnerLocked", baseClass)
            inner.apply { isAccessible = true }
            inner.invoke(windowController, strategy)
            debug("SYSTEM_MINI_DOCK_STRATEGY_OK_" + packageName + "_task" + taskId)
            true
        } catch (caught: ReflectiveOperationException) {
            debug("SYSTEM_MINI_DOCK_FAILED_" + caught.javaClass.simpleName + "_" + packageName + "_task" + taskId)
            false
        } catch (caught: RuntimeException) {
            debug("SYSTEM_MINI_DOCK_FAILED_" + caught.javaClass.simpleName + "_" + packageName + "_task" + taskId)
            false
        }
    }

    /**
     * 自由浮窗 → 贴边浮标：对齐系统原生「小窗底部横条左右快速滑动变贴边浮标」路径。
     *
     * 反编译 ColorOS 17 `FlexibleTaskScaleManager.startGestureLeftOrRight` 确认原生参数与顺序：
     * 触感反馈 → DCS `startMinimize(..., "3")` / `exitFloatWindow(..., "7")` →
     * `ExitFlexibleTaskToFloatStrategy(task, false, task.getBounds())` +
     * `setStartBounds(当前可见边界)` + `setSide(side)`（0 左 / 1 右）+ `setSourceFrom(1)` →
     * `exitFlexibleTaskWindowInnerLocked(strategy)` → `notifySystemEvent(task, 1004)`。
     *
     * 与 [dockFocusedMiniTask] 的差异：原生横条左右滑动使用 needExitTask=false（不 unLinkAllTasks）、
     * 明确 startBounds 与 side；手势横条迷你→贴边仍走 [dockFocusedMiniTask]。
     *
     * 窗外点击是离散确认后的即时动作，不套用原生触摸滑动路径的 isInTransition / 多窗分屏切换
     * 门禁：点击后立即构造并提交策略，不等全屏→自由浮窗等过场动画结束；只保留显示/桌面扩展屏
     * 保护（[OutsideTapDockSwipePolicy.canStartDock]）。
     */
    internal fun dockFlexibleTaskByBottomSwipe(task: Any, side: Int): Boolean {
        val loader = windowController.javaClass.classLoader
        val packageName = taskReader.packageOfTask(task)
        val taskId = taskReader.taskIdOf(task)
        debug("SYSTEM_BOTTOM_SWIPE_DOCK_REQUEST_" + packageName + "_task" + taskId + "_side" + side)
        return try {
            if (OemReflection.call(windowController, "isFlexibleTaskAndHasCaption", task) as? Boolean == false) {
                debug("SYSTEM_BOTTOM_SWIPE_DOCK_NO_CAPTION_" + packageName + "_task" + taskId)
                return false
            }
            // 只保留显示/桌面扩展屏保护；不等待转场或分屏切换动画，点击确认后立即收贴边。
            val hasDisplay = OemReflection.call(task, "getDisplayContent") != null
            val desktopConnected = desktopDisplayConnectedForTask(task)
            if (!OutsideTapDockSwipePolicy.canStartDock(hasDisplay, desktopConnected)) {
                if (!hasDisplay) {
                    debug("SYSTEM_BOTTOM_SWIPE_DOCK_SKIP_NO_DISPLAY_" + packageName + "_task" + taskId)
                } else {
                    debug("SYSTEM_BOTTOM_SWIPE_DOCK_SKIP_DESKTOP_" + packageName + "_task" + taskId)
                }
                return false
            }
            // 原生顺序：触感反馈 → DCS 遥测（startMinimize "3" / exitFloatWindow "7"）。
            performHapticFeedback()
            notifyDockTelemetry(task)
            val bounds =
                OemReflection.requireMethod(task.javaClass, "getBounds", 0).invoke(task) as? Rect
                    ?: Rect()
            val visible =
                (OemReflection.call(windowController, "getFlexibleTaskVisibleBounds", task) as? Rect)
                    ?.takeUnless { it.isEmpty }
                    ?: bounds
            val strategyClass =
                Class.forName(OemClasses.EXIT_FLEXIBLE_TASK_TO_FLOAT_STRATEGY, false, loader)
            val taskClass = Class.forName(OemClasses.TASK, false, loader)
            val constructor =
                strategyClass.declaredConstructors.firstOrNull { candidate ->
                    candidate.parameterTypes.size == 3 &&
                        candidate.parameterTypes[0] == taskClass &&
                        candidate.parameterTypes[1] == Boolean::class.javaPrimitiveType &&
                        candidate.parameterTypes[2] == Rect::class.java
                } ?: return false
            constructor.apply { isAccessible = true }
            // needExitTask=false：与原生横条左右快速滑动一致（不 unLinkAllTasks）。
            val strategy = constructor.newInstance(task, false, Rect(bounds))
            invokeStrategySetter(strategyClass, strategy, "setStartBounds", Rect(visible))
            invokeStrategySetter(strategyClass, strategy, "setSide", side)
            invokeStrategySetter(strategyClass, strategy, "setSourceFrom", MINI_DOCK_SOURCE_FROM)
            val baseClass = Class.forName(OemClasses.ABS_FLEXIBLE_TASK_EXIT_STRATEGY, false, loader)
            val inner = windowController.javaClass.getMethod("exitFlexibleTaskWindowInnerLocked", baseClass)
            inner.apply { isAccessible = true }
            inner.invoke(windowController, strategy)
            OemReflection.callBoolean(
                windowController,
                "notifySystemEvent",
                task,
                BOTTOM_SWIPE_DOCK_SYSTEM_EVENT,
            )
            debug("SYSTEM_BOTTOM_SWIPE_DOCK_STRATEGY_OK_" + packageName + "_task" + taskId + "_side" + side)
            true
        } catch (caught: ReflectiveOperationException) {
            debug("SYSTEM_BOTTOM_SWIPE_DOCK_FAILED_" + caught.javaClass.simpleName + "_" + packageName + "_task" + taskId)
            false
        } catch (caught: RuntimeException) {
            debug("SYSTEM_BOTTOM_SWIPE_DOCK_FAILED_" + caught.javaClass.simpleName + "_" + packageName + "_task" + taskId)
            false
        }
    }

    private fun invokeStrategySetter(strategyClass: Class<*>, strategy: Any, name: String, value: Any) {
        strategyClass.methods
            .firstOrNull { it.name == name && it.parameterTypes.size == 1 }
            ?.let { setter ->
                setter.apply { isAccessible = true }
                runCatching { setter.invoke(strategy, value) }
            }
    }

    private fun desktopDisplayConnectedForTask(task: Any): Boolean {
        val type =
            runCatching {
                Class.forName(
                    "com.android.server.wm.OplusConnectedDisplayManager",
                    false,
                    task.javaClass.classLoader,
                )
            }.getOrNull() ?: return false
        val method =
            OemReflection.findMethod(type, "isDesktopDisplayConnectedForTask", task.javaClass)
                ?: return false
        return runCatching { method.invoke(null, task) as? Boolean == true }.getOrDefault(false)
    }

    private fun performHapticFeedback() {
        val context = OemReflection.readField(windowController, "mContext") as? Context ?: return
        val utils =
            runCatching {
                Class.forName(
                    "com.android.server.wm.FlexibleWindowUtils",
                    false,
                    windowController.javaClass.classLoader,
                )
            }.getOrNull() ?: return
        val method =
            OemReflection.findMethod(
                utils,
                "performHapticFeedback",
                Context::class.java,
                Int::class.javaPrimitiveType!!,
                Boolean::class.javaPrimitiveType!!,
            ) ?: return
        runCatching { method.invoke(null, context, 0, true) }
    }

    private fun notifyDockTelemetry(task: Any) {
        val infoManager =
            OemReflection.call(windowController, "getOplusFlexibleInfoManager", task)
                ?: OemReflection.call(windowController, "getFlexibleInfoManager", task)
                ?: return
        val taskInfo = OemReflection.callNoArg(infoManager, "getTaskInfo") ?: return
        val dcs = OemReflection.callNoArg(windowController, "getmOplusFlexibleDCSManager") ?: return
        OemReflection.callBoolean(dcs, "startMinimize", taskInfo, task, "3")
        OemReflection.callBoolean(dcs, "exitFloatWindow", taskInfo, task, "7")
    }

    /** 把该包的可见任务提到前台。 */
    internal fun bringWindowToFront(packageName: String): Boolean {        val tasks = taskReader.tasksOfFocusedDisplay() ?: return false
        val task = tasks.firstOrNull { taskReader.packageOfTask(it) == packageName && taskReader.isTaskVisible(it) }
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
     * 和"手指点迷你窗/贴边浮标"完全相同的一次调用。
     *
     * FlexibleTaskCaptionView.onSingleTapConfirmed 在全局锁内执行：
     *     原厂调用 mFlexibleTaskController.switchState(mTask, 1, "onSingleTapConfirmed")
     * 这里复刻它：同一个方法、同一个目标状态（1 = 普通浮动窗）。
     */
    internal fun switchTaskToDefault(task: Any): Boolean =
        switchTaskState(task, DEFAULT_SWITCH_STATE, RESTORE_REASON)

    /**
     * 把已经在屏幕上的小窗切成迷你窗。
     *
     * 用户看到的那条路径是"在小窗底部的横条上快速上滑"，内部同样是
     * `switchState(task, 状态, 原因)`；这里传 2（小窗的迷你态，与
     * `getFlexibleZoomState()` 的 MINI=2 一致）。
     */
    internal fun switchTaskToMini(task: Any): Boolean =
        switchTaskState(task, MINI_SWITCH_STATE, MINI_REASON)

    /**
     * 结束一个任务：调用系统 `ActivityTaskManagerService.removeTask(Task, reason)`，
     * 底层走 `TaskSupervisor.removeTask(task, killProcess=true, removeFromRecents=true, reason)`，
     * 与最近任务划掉任务同一条链路（移除任务、移出最近任务并结束进程）。
     *
     * 必须在主线程且不持 WMS 锁时调用；内部按宿主习惯在 WindowManagerGlobalLock 内执行。
     * 调用方先挂 `TaskCloseGuard` 并摘掉贴边浮标，避免贴边保活拦截本次退出。
     */
    internal fun removeTask(task: Any, reason: String): Boolean {
        val atms = OemReflection.readField(windowController, "mAtms") ?: return false
        val lock = runCatching { atms.javaClass.getMethod("getGlobalLock")?.invoke(atms) }.getOrNull()
        return try {
            val exact =
                OemReflection.findMethod(
                    atms.javaClass,
                    "removeTask",
                    task.javaClass,
                    String::class.java,
                )
            val action =
                Runnable {
                    runCatching {
                        if (exact != null) {
                            exact.invoke(atms, task, reason)
                        } else {
                            val byId =
                                OemReflection.findMethod(
                                    atms.javaClass,
                                    "removeTask",
                                    Int::class.javaPrimitiveType!!,
                                ) ?: throw NoSuchMethodException("removeTask")
                            byId.invoke(atms, taskReader.taskIdOf(task))
                        }
                    }.onFailure {
                        logger(Log.WARN, "SYSTEM_REMOVE_TASK_FAILED_" + it.javaClass.simpleName, it)
                    }
                }
            if (lock != null) synchronized(lock) { action.run() } else action.run()
            true
        } catch (_: ReflectiveOperationException) {
            false
        } catch (_: RuntimeException) {
            false
        }
    }

    /**
     * 强制停止指定用户下的应用进程（`ActivityManager.getService().forceStopPackage`）。
     *
     * 由 ActivityTaskManagerService.removeTask 移除目标任务后，若确认同包同用户已无其它任务，
     * 再停止包进程/服务，确保应用真正停止、不再在后台运行；同包还有其它任务时调用方跳过本步，
     * 避免误杀其它窗口。必须在主线程、不持 WMS 锁时调用。
     */
    internal fun stopPackageProcess(packageName: String, userId: Int): Boolean {
        if (packageName.isEmpty() || userId < 0) return false
        return try {
            val service =
                Class.forName("android.app.ActivityManager")
                    .getMethod("getService")
                    .invoke(null) ?: return false
            val forceStop =
                OemReflection.findMethod(
                    service.javaClass,
                    "forceStopPackage",
                    String::class.java,
                    Int::class.javaPrimitiveType!!,
                ) ?: return false
            forceStop.invoke(service, packageName, userId)
            true
        } catch (_: ReflectiveOperationException) {
            false
        } catch (_: RuntimeException) {
            false
        }
    }

    /**
     * 在系统全局锁内调用 `FlexibleTaskController#switchState(task, state, reason)`。
     *
     * 系统自己是从 `FlexibleTaskCaptionView` 的点击回调里、持锁状态下调这个方法；
     * 不持锁直接调用会与窗口状态机冲突，表现为切换被丢弃或状态错乱。
     */
    internal fun switchTaskState(task: Any, state: Int, reason: String): Boolean =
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
        val tasks = taskReader.tasksOfFocusedDisplay() ?: return false
        val ordinary =
            tasks.filter {
                taskReader.isTaskVisible(it) && taskReader.flexZoomStateOf(it) == ColorOsFlexibleWindowState.ORDINARY
            }
        // 没到数量上限就不动：新窗口本来就能正常打开。
        if (!FreeformDemotionPolicy.isQuotaFull(
                zoomInteractionActive = lastSettings.zoomInteractionActive,
                ordinaryWindowCount = ordinary.size,
                maxWindowCount = lastSettings.zoomMaxWindowCountEffective,
            )
        ) {
            return false
        }
        // 气泡所属「实例」自己已经有普通小窗：这次是前置它，不是新开，不能把它缩小。
        // 主应用与分身共用包名，必须连用户一起比，否则会把另一个微信实例的窗口留下。
        // 任务号、包名与用户经 lambda 传入：名额已满才走到这里，读取时再按判定的需要逐项取值。
        val candidates =
            ordinary.map { task ->
                FreeformOrdinaryWindow(
                    readTaskId = { taskReader.taskIdOf(task) },
                    readPackageName = { taskReader.packageOfTask(task) },
                    readUserId = { taskReader.taskUserIdOf(task) },
                )
            }
        val targetIndex =
            FreeformDemotionPolicy.demotionTargetIndex(candidates, excludedPackage, excludedUserId)
                ?: return false
        val target = ordinary[targetIndex]
        val switched = switchTaskToMini(target)
        if (switched) {
            BubbleDemotionGuard.arm(taskReader.taskIdOf(target), excludedPackage)
            logger(Log.INFO, "SYSTEM_BUBBLE_DEMOTE_MINI", null)
        }
        return switched
    }

    private companion object {
        /** 恢复原因串：与系统点击用的 "onSingleTapConfirmed" 区分，便于在系统日志里识别。 */
        const val RESTORE_REASON = "freeFanRestore"
        /** switchState 的目标状态：1 = 普通小窗，2 = 迷你窗。 */
        const val DEFAULT_SWITCH_STATE = 1
        const val MINI_SWITCH_STATE = 2
        /** 菜单点已开的小窗 → 切成迷你窗时用的原因串。 */
        const val MINI_REASON = "freeFanMini"
        /** 前置已有窗口时写进系统日志的原因串。 */
        const val FRONT_REASON = "FreeFan"
        /** 迷你窗收成贴边浮标时传给系统策略的 sourceFrom（底部手势来源）。 */
        const val MINI_DOCK_SOURCE_FROM = 1
        /** 原生底部横条左右快速滑动收贴边后投递的系统事件号（FlexibleTaskScaleManager:1004）。 */
        const val BOTTOM_SWIPE_DOCK_SYSTEM_EVENT = 1004

        /**
         * FlexibleTaskAnimationMonitor 场景 id 前缀（真实场景 id 为 前缀 + "#" + taskId）。
         * 覆盖四态循环涉及的 switchState 迷你切换、贴边最小化退场及常见浮窗动画。
         */
        val FLEXIBLE_ANIMATION_SCENES =
            arrayOf(
                "flexible_task_mini_switch_state",
                "flexible_task_mini_switch_state_all",
                "flexible_task_swipe_up_exit",
                "flexible_task_start_click_toggle_handle_info_anim_inner",
                "flexible_task_press_handler_animation",
                "flexible_task_physic_engine_animation",
                "flexible_task_scale_animation",
                "flexible_task_start_rebounds_animation",
                "flexible_task_start_bottom_handle_rebound_animation",
                "flexible_task_swipe_down_fullscreen",
                "flexible_task_dodge_animation",
                "flexible_task_all_to_mini_anim",
                "flexible_task_all_to_tiling_anim",
                "flexible_task_pin_gesture_animation",
                "flexible_task_same_ratio_animation",
                "flexible_task_gauss_blur_animation_alpha_timeout",
                "flexible_task_gauss_blur_animation_alpha",
            )
    }
}

/**
 * 返回手势触发的形态切换：在「全屏」与「小窗」之间切换焦点应用。
 *
 * 切换目标与不能执行的原因由 logic/FreeformFormSwitchPolicy 决定，这里只读取焦点任务、
 * 校验宿主入口并执行。
 *
 * @param currentSettings 协调器的设置快照；每次读取都取最新值。
 */
internal class ColorOsFreeformFormSwitcher(
    private val handler: Handler,
    private val logger: (priority: Int, code: String, throwable: Throwable?) -> Unit,
    private val debug: (String) -> Unit,
    private val taskReader: ColorOsFreeformTaskReader,
    private val actions: ColorOsFreeformWindowActions,
    private val currentSettings: () -> ModuleSettingsSnapshot,
) {
    /** 设置快照与协调器共用：每次读取都取最新值。 */
    private val lastSettings: ModuleSettingsSnapshot get() = currentSettings()
    /**
     * 切形态动作此刻是否能真正执行；返回 null 表示可以执行。
     *
     * 桌面返回手势命中当帧用它做前置校验：桌面上焦点任务往往就是启动器自身，
     * 既不是可切小窗的全屏应用，也不该被当成普通目标切成小窗；不具备执行条件时
     * 返回原因让调用方取消跟踪，不执行动作，也不抢流。
     */
    internal fun zoomToggleBlockReason(): String? {
        FreeformFormSwitchPolicy.switchGateReason(lastSettings.enabled, lastSettings.zoomInteractionActive)
            ?.let { return it.blockReason }
        val tasks = taskReader.tasksOfFocusedDisplay() ?: return FreeformFormReject.NO_TASKS.blockReason
        val focused =
            tasks.firstOrNull { taskReader.isTaskFocused(it) && taskReader.isTaskVisible(it) }
                ?: return FreeformFormReject.NO_FOCUSED_TASK.blockReason
        // 小窗服务经 lambda 传入：只有切换目标需要校验宿主入口时才读取，同一轮判定内读取一次。
        val service = lazy(LazyThreadSafetyMode.NONE) { actions.flexibleWindowService() }
        return FreeformFormSwitchPolicy.blockReason(
            target = focusedFormTarget(tasks, focused),
            servicePresent = { service.value != null },
            animatingSwitchToZoom = {
                service.value?.let { actions.isAnimatingSwitchToZoom(it) } == true
            },
            zoomSwitchMethodPresent = {
                service.value?.let {
                    OemReflection.findMethodByArity(it.javaClass, "switchFocusedTaskToZoom", 1) != null
                } == true
            },
            fullscreenMethodPresent = {
                service.value?.let {
                    OemReflection.findMethodByArity(it.javaClass, "moveFocusedTaskToFullscreen", 1) != null
                } == true
            },
        )
    }

    /**
     * 焦点任务的形态切换目标；任务树与焦点任务的读取在这里，判断在 FreeformFormSwitchPolicy。
     *
     * 分身与主应用包名相同：按焦点任务自己的用户定位，不切换到另一份实例。
     * 用户、全屏任务、浮动场景与 zoom 状态都经 lambda 传入：包名为空或属于桌面时读完包名即被拒绝，
     * 这些读取都不会发生；其余读取按判定的先后顺序执行，用户在同一轮判定内只读取一次。
     */
    private fun focusedFormTarget(tasks: List<Any>, focused: Any): FreeformFormTarget {
        val userId = lazy(LazyThreadSafetyMode.NONE) { taskReader.userIdOf(focused) }
        return FreeformFormSwitchPolicy.target(
            focusedPackage = taskReader.packageOfTask(focused),
            launcherPackages = LAUNCHER_PACKAGES,
            focusedUserId = { userId.value },
            focusedFullscreenTask = { packageName ->
                taskReader.findFocusedFullscreenTaskOf(tasks, packageName, userId.value) != null
            },
            focusedFlexibleScenario = { taskReader.isFlexibleScenario(focused) },
            focusedZoomState = { taskReader.flexZoomStateOf(focused) },
        )
    }

    /**
     * 在「全屏」与「小窗」之间切换焦点应用（侧滑手势触发）。
     *
     * 按窗口状态分流：
     *   - 全屏：switchFocusedTaskToZoom 就地变小窗，不重启 Activity；
     *   - 焦点在普通小窗：moveFocusedTaskToFullscreen 变回全屏；
     *   - 迷你窗 / 贴边浮标不在焦点上，不走这条（点一下会先变回小窗）；
     *   - 其它（分屏等）：不动作。
     *
     * 触发时系统可能还在收返回手势的转场，这一帧切不动就稍后重试两次。
     */
    internal fun toggleFocusedWindowForm(attempt: Int = 0) {
        FreeformFormSwitchPolicy.switchGateReason(lastSettings.enabled, lastSettings.zoomInteractionActive)
            ?.let {
                debug(it.noopCode)
                return
            }
        val tasks = taskReader.tasksOfFocusedDisplay()
        if (tasks == null) {
            debug(FreeformFormReject.NO_TASKS.noopCode)
            return
        }
        val focused = tasks.firstOrNull { taskReader.isTaskFocused(it) && taskReader.isTaskVisible(it) }
        if (focused == null) {
            debug(FreeformFormReject.NO_FOCUSED_TASK.noopCode)
            return
        }
        when (val target = focusedFormTarget(tasks, focused)) {
            is FreeformFormTarget.Rejected -> debug(target.reason.noopCode)
            is FreeformFormTarget.ToZoom -> {
                if (actions.switchFocusedFullscreenToZoom(tasks, target.packageName, target.userId)) {
                    logger(Log.INFO, "SYSTEM_PREDICTIVE_BACK_ZOOM_" + target.packageName, null)
                } else {
                    logger(Log.WARN, "SYSTEM_PREDICTIVE_BACK_ZOOM_RETRY_" + attempt, null)
                    retryToggle(attempt)
                }
            }
            is FreeformFormTarget.ToFullscreen -> {
                if (actions.switchFocusedTaskToFullscreen(focused)) {
                    logger(Log.INFO, "SYSTEM_PREDICTIVE_BACK_FULL_" + target.packageName, null)
                } else {
                    logger(Log.WARN, "SYSTEM_PREDICTIVE_BACK_FULL_RETRY_" + attempt, null)
                    retryToggle(attempt)
                }
            }
            is FreeformFormTarget.Unsupported ->
                debug("SYSTEM_PREDICTIVE_BACK_NOOP_" + target.packageName + "_zoom" + target.zoomState)
        }
    }

    /** 切形态这一帧可能还卡在返回手势的转场里，稍后重试两次。 */
    private fun retryToggle(attempt: Int) {
        if (attempt >= PREDICTIVE_BACK_RETRY_MAX) {
            debug("SYSTEM_PREDICTIVE_BACK_RETRY_GIVEUP_" + attempt)
            return
        }
        handler.postDelayed({ toggleFocusedWindowForm(attempt + 1) }, PREDICTIVE_BACK_RETRY_DELAY_MS)
    }

    companion object {
        /** 桌面返回手势 / 桌面手势：起手必须在前台应用为桌面之一。 */
        val LAUNCHER_PACKAGES = setOf(KnownPackages.LAUNCHER, KnownPackages.LAUNCHER3, KnownPackages.OPLUS_LAUNCHER)
        /** 侧滑手势触发后的形态切换重试：转场未结束时第一次可能切不动。 */
        const val PREDICTIVE_BACK_RETRY_MAX = 2
        const val PREDICTIVE_BACK_RETRY_DELAY_MS = 160L
    }
}

/**
 * 贴边浮标访问：查询某包是否已收成贴边浮标，并经宿主入口把贴边浮标展开成小窗。
 *
 * 展开走系统的 startActivityByFloatInfo：与手指点贴边浮标是同一个入口，
 * 展开动画、状态机与窗口恢复都和手动点击一致。
 *
 * @param loader 宿主的类加载器，用来取贴边浮标控制器。
 */
internal class ColorOsFreeformFloatBalls(
    private val loader: ClassLoader,
    private val taskReader: ColorOsFreeformTaskReader,
) {
    /** 系统贴边浮标控制器实例；拿不到就当作没有贴边浮标。 */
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
     * 该任务是否已经收成贴边浮标（在贴边浮标列表里）。贴边浮标控制器不可用时返回 null。
     *
     * 贴边浮标态下窗口不可见、也不在浮动窗形态里，但它是同一个窗口。
     */
    internal fun isFloatingTask(taskId: Int): Boolean? {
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

    /** 该包当前贴在屏幕边缘的贴边浮标任务 id；没有贴边浮标时返回 null。 */
    internal fun ballTaskIdOf(tasks: List<Any>?, packageName: String): Int? {
        for (task in tasks.orEmpty()) {
            if (taskReader.packageOfTask(task) != packageName) continue
            val id = taskReader.taskIdOf(task)
            if (isFloatingTask(id) == true) return id
        }
        return null
    }

    /**
     * 复刻"手指点贴边浮标"的那一次调用。
     *
     * 系统的调用点是 `FloatHandleController.startActivityByFloatInfo(FloatHandleInfo, String)`，
     * 传的就是贴边浮标自己的 FloatHandleInfo 和原因串 "onSingleTapUp"。用同一个入口，展开动画、
     * 状态机、窗口恢复全部和手动点击一致，不依赖模块侧对 AMS 状态的假设。
     */
    internal fun openBallTask(taskId: Int): Boolean =
        try {
            val handleController = floatHandleController() ?: return false
            val info =
                OemReflection.requireMethod(handleController.javaClass, "getFloatHandleInfo", 1)
                    .invoke(handleController, taskId) ?: return false
            // 菜单点已贴边应用保持直接打开：标成面板主动打开，绕过浮标收纳的兜底拦截。
            FloatPanelRuntime.withPanelOpenMark {
                OemReflection.requireMethod(handleController.javaClass, "startActivityByFloatInfo", 2)
                    .invoke(handleController, info, BALL_OPEN_REASON)
            }
            true
        } catch (_: ReflectiveOperationException) {
            false
        } catch (_: RuntimeException) {
            false
        }

    private companion object {
        const val FLOAT_HANDLE_CONTROLLER_CLASS =
            OemClasses.FLOAT_HANDLE_CONTROLLER
        /** 与 FloatHandleView.REASON_START_FREEFORM_ONSINGLE_TAPUP 一致。 */
        const val BALL_OPEN_REASON = "onSingleTapUp"
    }
}

/**
 * 触摸窗口：菜单激活后覆盖整屏（底部手势条除外）接住触摸。
 *
 * 主窗口只负责绘制且不可触摸，点选与点空白关闭都由这一层转交；
 * 「更多」面板打开期间必须摘掉它，否则面板与工具的点击会被截获。
 *
 * @param currentOverlay 当前菜单浮层；由浮层宿主持有，这里只读。
 * @param onTouch 触摸事件与窗口的屏幕坐标偏移，交给菜单做命中判定。
 * @param onBackPressed 返回键是否已由菜单处理；菜单不存在时返回 false。
 */
internal class ColorOsFreeformTouchRegion(
    private val context: Context,
    private val windowManager: WindowManager,
    private val logger: (priority: Int, code: String, throwable: Throwable?) -> Unit,
    private val trace: (String) -> Unit,
    private val currentOverlay: () -> CornerRadialOverlayView?,
    private val onTouch: (event: MotionEvent, offsetY: Int) -> Unit,
    private val onBackPressed: () -> Boolean,
) {
    /** 当前菜单浮层：与浮层宿主是同一个实例。 */
    private val overlay: CornerRadialOverlayView? get() = currentOverlay()
    /** 只负责接触摸的小窗口；主窗口 FLAG_NOT_TOUCHABLE，点选靠它。 */
    private var touchRegion: CornerTouchRegionView? = null

    /**
     * 底部手势区的高度（像素）。
     *
     * 保持挂起的浮层要把这一条让给系统，否则从底部上滑会被窗口拦截。
     * 优先读系统 navigation_bar_height（手势导航下就是那条手势区），读不到才用兜底值；
     * 再补一点余量，盖住系统实际判定的吸附边界。
     */
    internal fun bottomGestureInsetPx(metrics: android.util.DisplayMetrics): Int {
        val resources = context.resources
        val identifier = resources.getIdentifier("navigation_bar_height", "dimen", "android")
        val systemHeight =
            if (identifier > 0) {
                runCatching { resources.getDimensionPixelSize(identifier) }.getOrDefault(0)
            } else {
                0
            }
        return FreeformOverlayGeometry.bottomGestureInsetPx(systemHeight, metrics.density)
    }

    /**
     * 挂上"接住触摸"的窗口：覆盖整屏，底部让出手势条。
     *
     * 菜单激活之后屏幕上的触摸一律先由模块接住：落在菜单上选格，落在菜单之外则是
     * 「点空白关闭」。只盖下半屏会让上半屏的触摸直接落到下面的应用（点进按钮、
     * 拖动列表），表现为"划着划着划到下层应用"。
     */
    internal fun attach(type: Int, focusable: Boolean) {
        detach()
        val metrics = context.resources.displayMetrics
        val inset = bottomGestureInsetPx(metrics)
        val params =
            CornerTouchRegionView.layoutParams(
                context = context,
                type = type,
                gestureInsetPx = inset,
                focusable = focusable,
            )
        val view =
            CornerTouchRegionView(
                context = context,
                onTouch = onTouch,
                onBackPressed = onBackPressed,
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
    internal fun detach() {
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


    /** 底部手势区的高度（像素）；菜单之外的按下是否关闭菜单由它划界。 */
    internal fun gestureInsetPx(): Int = bottomGestureInsetPx(context.resources.displayMetrics)
}

// ColorOS 自由窗窗口静音：后台管理卡片菜单共用的 per-uid 静音台账与窗口关闭事件出口。

/**
 * 后台管理卡片三点菜单「静音/取消静音」的 per-uid 音量台账。
 *
 * 静音是写进 AudioService 的 per-uid 音量（`PlaybackActivityMonitor.mPamExt.setVolumeForUid`），
 * 不会整体静音、不影响别的应用；但它会一直留在 AudioService 里，模块不主动回收就是
 * 「这个应用被永久静音」。所以静音只跟着**这个窗口**走：点开/收成贴边浮标都继续静音，
 * 窗口真的关掉之后由 [WindowMuteEvents] 的事件恢复音量（退场到后台 / 任务被移除），不轮询。
 */
@SuppressLint("PrivateApi")
internal class ColorOsWindowMuteLedger(
    private val context: Context,
    private val handler: Handler,
) {
    /** 静音时对应的窗口：任务号用于匹配「窗口已关闭」事件。 */
    private class MutedWindow(val pkg: String, val taskId: Int)

    /** 被静音的 uid → 静音时对应的窗口。 */
    private val muted = ConcurrentHashMap<Int, MutedWindow>()

    init {
        WindowMuteEvents.observe(::onWindowClosed)
    }

    /**
     * 窗口关闭：退场到后台（`exitFlexibleTaskWindowInnerLocked` 非浮动策略）或任务被移除。
     *
     * 收成贴边浮标不算「已关闭」：该路径不发事件，静音保持。
     * 事件来自系统的退场/移除路径（可能正持着窗口锁），恢复动作交由主线程执行。
     */
    private fun onWindowClosed(taskId: Int) {
        if (muted.isEmpty()) return
        handler.post { restoreForClosedTask(taskId) }
    }

    private fun restoreForClosedTask(taskId: Int) {
        val target = muted.entries.firstOrNull { it.value.taskId == taskId } ?: return
        if (setVolumeForUid(RESTORE_VOLUME, target.key, target.value.pkg)) {
            muted.remove(target.key)
            ModuleLog.info("WINDOW_MUTE_AUTO_UNMUTE_" + target.value.pkg)
        } else {
            // 恢复失败就把台账留着：模块停用/后台管理关闭时的 releaseAll 还会再试一次。
            ModuleLog.warn("WINDOW_MUTE_UNAVAILABLE_" + target.value.pkg)
        }
    }

    private fun taskIdOf(task: Any): Int {
        var type: Class<*>? = task.javaClass
        while (type != null) {
            val field = runCatching { type!!.getDeclaredField("mTaskId") }.getOrNull()
            if (field != null) {
                field.apply { isAccessible = true }
                return (runCatching { field.get(task) }.getOrNull() as? Int) ?: -1
            }
            type = type.superclass
        }
        return -1
    }

    /** 任务所属用户；取不到返回 -1，调用方退回旧的主用户解析。 */
    private fun userIdOf(task: Any): Int {
        runCatching { task.javaClass.getField("userId").getInt(task) }
            .getOrNull()
            ?.let { return it }
        (OemReflection.readField(task, "mUserId") as? Int)?.let { return it }
        for (name in ACTIVITY_ACCESSORS) {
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
            return uid / PER_USER_RANGE
        }
        return -1
    }

    /**
     * 解析任务所属用户的 uid。
     *
     * system_server 的 Context 默认落在用户 0，分身任务必须按任务 userId 查询；
     * 取不到 userId 时退回旧的主用户查询。
     */
    private fun uidOf(task: Any, pkg: String): Int? {
        val userId = userIdOf(task)
        if (userId <= 0) {
            return runCatching { context.packageManager.getApplicationInfo(pkg, 0).uid }.getOrNull()
        }
        val pm = context.packageManager
        OemReflection.findMethod(
            pm.javaClass,
            "getApplicationInfoAsUser",
            String::class.java,
            Int::class.javaPrimitiveType!!,
            Int::class.javaPrimitiveType!!,
        )?.let { method ->
            val info =
                runCatching { method.invoke(pm, pkg, 0, userId) as? ApplicationInfo }.getOrNull()
            if (info != null) return info.uid
        }
        OemReflection.findMethod(
            pm.javaClass,
            "getApplicationInfoAsUser",
            String::class.java,
            Int::class.javaPrimitiveType!!,
            UserHandle::class.java,
        )?.let { method ->
            val user = UserHandle.getUserHandleForUid(userId * PER_USER_RANGE)
            val info =
                runCatching { method.invoke(pm, pkg, 0, user) as? ApplicationInfo }.getOrNull()
            if (info != null) return info.uid
        }
        return runCatching {
            val user = UserHandle.getUserHandleForUid(userId * PER_USER_RANGE)
            OemReflection.contextAsUser(context, user)
                ?.packageManager
                ?.getApplicationInfo(pkg, 0)
                ?.uid
        }.getOrNull()
    }

    /** 该任务所属应用当前是否处于本模块的 per-uid 静音态（面板菜单查询文案用）。 */
    fun isMuted(task: Any?): Boolean {
        val target = task ?: return false
        val pkg = OemReflection.call(target, "getBasePackageName") as? String ?: return false
        val uid = uidOf(target, pkg) ?: return false
        return muted.containsKey(uid)
    }

    /**
     * 切换该任务所属应用的 per-uid 静音：返回切换后的静音状态（true=已静音/false=已恢复），
     * 无法解析任务/包名/uid、取不到任务号或音频接口失败时返回 null（调用方记失败日志）。
     */
    fun toggleMute(task: Any?): Boolean? {
        val target = task ?: return null
        val pkg = OemReflection.call(target, "getBasePackageName") as? String ?: return null
        val uid = uidOf(target, pkg) ?: return null
        val previous = muted.remove(uid)
        if (previous != null) {
            if (setVolumeForUid(RESTORE_VOLUME, uid, pkg)) {
                ModuleLog.info("WINDOW_MUTE_unmute_" + pkg)
                return false
            }
            // 恢复失败就记回台账：窗口关掉时还会再试一次，不能让应用留在静音里。
            muted[uid] = previous
            ModuleLog.warn("WINDOW_MUTE_UNAVAILABLE_" + pkg)
            return null
        }
        val taskId = taskIdOf(target)
        if (taskId <= 0) {
            // 取不到任务号即无法跟踪「窗口已关闭」事件：宁可不静音，也不将应用永久静音。
            ModuleLog.warn("WINDOW_MUTE_NO_TASK_ID_" + pkg)
            return null
        }
        if (!setVolumeForUid(MUTED_VOLUME, uid, pkg)) {
            ModuleLog.warn("WINDOW_MUTE_UNAVAILABLE_" + pkg)
            return null
        }
        muted[uid] = MutedWindow(pkg, taskId)
        ModuleLog.info("WINDOW_MUTE_mute_" + pkg)
        return true
    }

    /** 把已经静音的应用全部恢复回去：模块停用或后台管理关闭时调用。 */
    fun releaseAll() {
        if (muted.isEmpty()) return
        for ((uid, entry) in muted) {
            if (setVolumeForUid(RESTORE_VOLUME, uid, entry.pkg)) muted.remove(uid)
        }
        if (muted.isEmpty()) ModuleLog.info("WINDOW_MUTE_RELEASED_ALL")
    }

    /**
     * 只改这一个 uid 的播放音量：AudioService.mPlaybackMonitor.mPamExt.setVolumeForUid(...)。
     * 依次尝试 ext 与 monitor 本身，接口不存在就返回 false（由调用方记 WARN）。
     */
    private fun setVolumeForUid(volume: Float, uid: Int, pkg: String): Boolean {
        val audioService = audioService() ?: return false
        val monitor = OemReflection.readField(audioService, "mPlaybackMonitor") ?: return false
        val ext = OemReflection.readField(monitor, "mPamExt")
        for (target in listOfNotNull(ext, monitor)) {
            var type: Class<*>? = target.javaClass
            while (type != null) {
                val method =
                    runCatching {
                        type!!.declaredMethods.firstOrNull {
                            it.name == "setVolumeForUid" && it.parameterCount == 4
                        }
                    }.getOrNull()
                if (method != null) {
                    method.apply { isAccessible = true }
                    return runCatching { method.invoke(target, volume, uid, pkg, true) }.isSuccess
                }
                type = type.superclass
            }
        }
        return false
    }

    private fun audioService(): Any? {
        audioServiceCache?.let { return it }
        val binder =
            runCatching {
                Class.forName("android.os.ServiceManager")
                    .getMethod("getService", String::class.java)
                    .invoke(null, "audio") as? android.os.IBinder
            }.getOrNull() ?: return null
        audioServiceCache = binder
        return binder
    }

    private var audioServiceCache: Any? = null

    private companion object {
        /** 静音态与恢复态的音量（per-uid 增益，1f = 正常）。 */
        const val MUTED_VOLUME = 0f
        const val RESTORE_VOLUME = 1f

        /** 每个用户占用的 uid 区间（UserHandle.PER_USER_RANGE）。 */
        const val PER_USER_RANGE = 100_000

        /** 从 Task 上取顶层 ActivityRecord 的入口，按可靠性排序。 */
        val ACTIVITY_ACCESSORS =
            listOf("getTopActivity", "getRootActivity", "topRunningActivity", "getTopNonFinishingActivity")
    }
}

/**
 * 窗口生命周期的极简事件出口：只关心「窗口已关闭」。
 *
 * 后台管理卡片菜单静音是写进 AudioService 的 per-uid 音量，必须由事件回收（轮询既慢又浪费）。
 * 两个事件源都往这里投：
 *
 * 1. `FlexibleTaskController.exitFlexibleTaskWindowInnerLocked(strategy)`：窗口退场。
 *    退到后台（含被「自动收窗」替换成关闭）才算窗口关闭；退成贴边浮标保持静音；
 * 2. `Task.removeImmediately()` / `removeIfPossible()`：任务被移除（划掉、被杀、被系统清理）。
 *
 * 由 `ColorOsWindowMuteLedger` 在构造时订阅。
 */
internal object WindowMuteEvents {

    @Volatile
    private var listener: ((taskId: Int) -> Unit)? = null

    fun observe(next: ((taskId: Int) -> Unit)?) {
        listener = next
    }

    /** 窗口关闭：任务号无效时直接忽略。 */
    fun windowClosed(taskId: Int) {
        if (taskId <= 0) return
        listener?.invoke(taskId)
    }
}
