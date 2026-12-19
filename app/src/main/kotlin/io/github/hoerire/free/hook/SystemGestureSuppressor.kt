package io.github.hoerire.free.hook

import android.content.Context
import android.content.res.Resources
import android.hardware.display.DisplayManager
import android.util.DisplayMetrics
import android.view.Display
import android.view.InputDevice
import android.view.MotionEvent
import android.view.ViewConfiguration
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.gesture.AdaptiveCornerGestureConfig
import io.github.hoerire.free.gesture.CornerGestureConfig
import io.github.hoerire.free.gesture.CornerGestureEngine
import io.github.hoerire.free.gesture.CornerSide
import io.github.hoerire.free.gesture.CornerTriggerRegion
import io.github.hoerire.free.gesture.GestureAction
import io.github.hoerire.free.gesture.GesturePhase
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.runtime.ProcessConfiguration
import io.github.hoerire.free.runtime.ModuleEnvironmentState
import io.github.hoerire.free.runtime.OemReflection

/**
 * 阻止「从角落斜滑」被系统 Home/最近任务手势接管。
 *
 * 系统手势的入口是 com.android.server.wm.SystemGesturesPointerEventListener：
 * 它是 WMS 的指针监听器，既不受 pilferPointers 影响，也不受 updateInvalidRegion
 * 挖出的区域影响；因此角落斜滑时它仍会将整屏缩放为最近任务。
 *
 * 与协调器共用 [CornerGestureGate] 环境闸门，并按 [CornerGestureEngine] 的同款方向
 * 判定延迟抑制：DOWN 先放行，确认是角区斜推后才丢弃后续事件；纯垂直上滑（系统手势）
 * 与多指触摸不受影响。菜单自身走模块的 gesture monitor，不经过此处。
 */
internal class SystemGestureSuppressor(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
    private val environment: ModuleEnvironmentState? = null,
) {
    private val gestureEngine = CornerGestureEngine()
    @Volatile private var suppressing = false
    private var tracking = false
    private var trackedPointerId = MotionEvent.INVALID_POINTER_ID
    private var gestureConfig: CornerGestureConfig? = null
    private var touchSlopPx = -1f

    fun install(loader: ClassLoader) {
        // 与 UahInputSuppressor 共用 system_server 内的同一份环境状态（含前台包名观察）。
        val resolvedEnvironment = environment ?: CornerGestureGate.sharedEnvironment()
        if (resolvedEnvironment == null) {
            ModuleLog.warn("SYSTEM_GESTURE_SUPPRESS_ENV_UNAVAILABLE")
            return
        }
        val cornerGate = CornerGestureGate(configuration, resolvedEnvironment)
        val target =
            runCatching { loader.loadClass(CLASS_NAME) }.getOrNull()
                ?: run {
                    ModuleLog.warn("SYSTEM_GESTURE_SUPPRESS_TARGET_MISSING")
                    return
                }
        val method =
            target.declaredMethods.firstOrNull { it.name == "onPointerEvent" && it.parameterCount == 1 }
                ?: run {
                    ModuleLog.warn("SYSTEM_GESTURE_SUPPRESS_METHOD_MISSING")
                    return
                }
        method.apply { isAccessible = true }
        module
            .hook(method)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId("free.system.gesture_suppress")
            .intercept { hookCall ->
                val event = hookCall.getArg(0) as? MotionEvent
                if (event == null) return@intercept hookCall.proceed()
                val settings = configuration.snapshot
                // 开关关闭（含底角全关）时立即复位，不得继续吞掉后续事件。
                if (!settings.cornerInteractionActive) {
                    resetGesture()
                    return@intercept hookCall.proceed()
                }
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        resetGesture()
                        if (!event.isFromSource(InputDevice.SOURCE_TOUCHSCREEN) ||
                            event.pointerCount != 1 ||
                            event.getToolType(0) != MotionEvent.TOOL_TYPE_FINGER ||
                            !cornerGate.isAllowed(settings)
                        ) {
                            return@intercept hookCall.proceed()
                        }
                        val metrics = CornerDisplayMetrics.resolve()
                        val config =
                            AdaptiveCornerGestureConfig.create(
                                displayWidth = metrics.widthPixels.toFloat(),
                                displayHeight = metrics.heightPixels.toFloat(),
                                touchSlop = touchSlop(),
                                density = metrics.density,
                                triggerRangeDp = settings.cornerTriggerRangeDp,
                                leftEnabled = settings.leftCornerEnabled,
                                rightEnabled = settings.rightCornerEnabled,
                            )
                        gestureConfig = config
                        trackedPointerId = event.getPointerId(0)
                        gestureEngine.down(trackedPointerId, event.x, event.y, config)
                        tracking = gestureEngine.phase == GesturePhase.Armed
                        hookCall.proceed()
                    }
                    MotionEvent.ACTION_MOVE -> {
                        if (!tracking) {
                            if (suppressing) resetGesture()
                            return@intercept hookCall.proceed()
                        }
                        // 手势进行中环境失效（锁屏/横屏/游戏模式等）时放行并复位。
                        if (!resolvedEnvironment.isGestureAllowed()) {
                            resetGesture()
                            return@intercept hookCall.proceed()
                        }
                        if (suppressing) return@intercept null
                        val config = gestureConfig
                        val index = event.findPointerIndex(trackedPointerId)
                        if (config == null || index < 0) {
                            resetGesture()
                            return@intercept hookCall.proceed()
                        }
                        val action =
                            gestureEngine.move(
                                pointerId = trackedPointerId,
                                pointerCount = event.pointerCount,
                                x = event.getX(index),
                                y = event.getY(index),
                                config = config,
                            )
                        if (action is GestureAction.Activate) {
                            suppressing = true
                            return@intercept null
                        }
                        hookCall.proceed()
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        val wasSuppressing = suppressing
                        resetGesture()
                        if (wasSuppressing) return@intercept null
                        hookCall.proceed()
                    }
                    MotionEvent.ACTION_POINTER_DOWN -> {
                        // 未开始抑制前多指介入即放弃跟踪；已抑制的流继续吞到抬手。
                        if (!suppressing) resetGesture()
                        if (suppressing) return@intercept null
                        hookCall.proceed()
                    }
                    MotionEvent.ACTION_POINTER_UP -> {
                        if (suppressing) return@intercept null
                        hookCall.proceed()
                    }
                    else -> {
                        if (suppressing) return@intercept null
                        hookCall.proceed()
                    }
                }
            }
        ModuleLog.info("SYSTEM_GESTURE_SUPPRESS_INSTALLED")
    }

    private fun resetGesture() {
        suppressing = false
        tracking = false
        trackedPointerId = MotionEvent.INVALID_POINTER_ID
        gestureConfig = null
        gestureEngine.cancel()
    }

    private fun touchSlop(): Float {
        val cached = touchSlopPx
        if (cached >= 0f) return cached
        val context = OemReflection.systemContext() ?: return 0f
        val slop =
            runCatching { ViewConfiguration.get(context).scaledTouchSlop.toFloat() }
                .getOrDefault(0f)
        touchSlopPx = slop
        return slop
    }

    private companion object {
        const val CLASS_NAME = "com.android.server.wm.SystemGesturesPointerEventListener"
    }
}

/**
 * 角区手势的统一环境闸门（抑制类 hook 与协调器激活阶段共用同一口径）。
 *
 * 判定与 ColorOsFreeformEnvironmentGate.gestureEnvironmentBlockReason 一致：
 * 系统面板 → 额外拦截 → 键盘暂停 → 前台排除列表 → 模块/环境状态（锁屏、横屏、
 * 游戏模式、手势导航等）。前台包名与输入法可见性由各进程注入，避免重复实现。
 */
internal class CornerGestureGate(
    private val configuration: ProcessConfiguration,
    private val environment: ModuleEnvironmentState,
    private val foregroundPackage: () -> String? = { environment.foregroundPackageName() },
    private val keyboardVisible: () -> Boolean = { ImeWindowVisibility.isVisible() },
    private val extraBlockReason: (ModuleSettingsSnapshot) -> String? = { null },
) {
    /** 返回拦截原因；null 表示环境允许（不含底角开关本身）。 */
    fun blockReason(settings: ModuleSettingsSnapshot = configuration.snapshot): String? {
        if (environment.isSystemPanelForeground()) return "SYSTEM_PANEL_FOREGROUND"
        extraBlockReason(settings)?.let { return it }
        if (settings.pauseInKeyboard && keyboardVisible()) return "KEYBOARD_SHOWN"
        if (settings.blacklistPackages.isNotEmpty()) {
            val foreground = foregroundPackage()
            if (settings.isBlacklisted(foreground)) return "BLACKLISTED_" + (foreground ?: "unknown")
        }
        environment.gestureBlockReason(refreshKeyguard = true)?.let { return it }
        return null
    }

    /** 角区手势闸门：在 [blockReason] 基础上再要求底角交互开关有效。 */
    fun cornerBlockReason(settings: ModuleSettingsSnapshot = configuration.snapshot): String? {
        if (!settings.cornerInteractionActive) return "CORNER_OFF"
        return blockReason(settings)
    }

    fun isAllowed(settings: ModuleSettingsSnapshot = configuration.snapshot): Boolean =
        cornerBlockReason(settings) == null

    companion object {
        @Volatile private var sharedEnvironment: ModuleEnvironmentState? = null

        /** 登记本进程共享的环境状态，供未显式注入 environment 的入口复用。 */
        fun registerSharedEnvironment(environment: ModuleEnvironmentState) {
            sharedEnvironment = environment
        }

        fun sharedEnvironment(): ModuleEnvironmentState? = sharedEnvironment
    }
}

/**
 * 输入法窗口可见性判定。
 *
 * 走系统隐藏接口 InputMethodManager#getInputMethodWindowVisibleHeight()：
 * system_server 与 SystemUI 都能取到 WMS 侧的真实输入法窗口高度，口径与协调器的
 * 「屏蔽键盘」一致；取不到时按不可见处理，不抛异常到输入热路径。
 */
internal object ImeWindowVisibility {
    @Volatile private var cachedHost: Context? = null
    @Volatile private var cachedManager: android.view.inputmethod.InputMethodManager? = null

    fun isVisible(context: Context? = null): Boolean {
        val host = context ?: OemReflection.systemContext() ?: return false
        val manager = managerFor(host) ?: return false
        val method = OemReflection.findMethod(manager.javaClass, METHOD_NAME) ?: return false
        val height =
            runCatching { method.invoke(manager) as? Int }.getOrNull() ?: return false
        return height > 0
    }

    private fun managerFor(host: Context): android.view.inputmethod.InputMethodManager? {
        cachedManager?.let { if (cachedHost === host) return it }
        val created =
            runCatching {
                host.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
            }.getOrNull() ?: return null
        cachedHost = host
        cachedManager = created
        return created
    }

    private const val METHOD_NAME = "getInputMethodWindowVisibleHeight"
}

/**
 * 角区判定共用的显示参数与命中测试。
 *
 * 优先取默认显示屏的 real metrics（含状态栏/导航条，与实际显示一致），取不到时按
 * 「调用方资源 → 系统资源」回退。UAH 抑制、系统手势抑制与抢流监视器共用同一口径，
 * 避免修改显示大小/分辨率或特殊屏幕上三处角区范围错位。
 */
internal object CornerDisplayMetrics {
    /**
     * 当前显示参数。优先默认显示屏 real metrics；无 Context 时通过系统 Context 取
     * DisplayManager，取不到再回退 [Resources.getSystem]。
     */
    fun resolve(context: Context? = null): DisplayMetrics {
        val fallback =
            context?.resources?.displayMetrics ?: Resources.getSystem().displayMetrics
        val host = context ?: OemReflection.systemContext() ?: return fallback
        val manager =
            runCatching { host.getSystemService(DisplayManager::class.java) }.getOrNull()
                ?: return fallback
        val display =
            runCatching { manager.getDisplay(Display.DEFAULT_DISPLAY) }.getOrNull()
                ?: return fallback
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        return runCatching { display.getRealMetrics(metrics); metrics }.getOrDefault(fallback)
    }

    /** 按统一显示参数判定 (x, y) 是否落在启用的底角触发区内。 */
    fun detectSide(
        x: Float,
        y: Float,
        metrics: DisplayMetrics,
        triggerRangeDp: Int,
        leftEnabled: Boolean,
        rightEnabled: Boolean,
    ): CornerSide? {
        val width = metrics.widthPixels.toFloat()
        val height = metrics.heightPixels.toFloat()
        if (width <= 0f || height <= 0f) return null
        return CornerTriggerRegion.detectSide(
            x = x,
            y = y,
            displayWidth = width,
            displayHeight = height,
            radius = CornerTriggerRegion.radiusPx(triggerRangeDp, metrics.density),
            leftEnabled = leftEnabled,
            rightEnabled = rightEnabled,
        )
    }
}
