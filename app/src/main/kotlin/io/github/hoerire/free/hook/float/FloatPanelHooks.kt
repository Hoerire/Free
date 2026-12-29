package io.github.hoerire.free.hook.float

import android.graphics.Rect
import android.view.MotionEvent
import android.view.View
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.logic.window.FloatHandleWhiteBarRules
import io.github.hoerire.free.logic.window.FloatPanelGate
import io.github.hoerire.free.platform.coloros.core.ColorOsPlatform
import io.github.hoerire.free.platform.coloros.floatpanel.FloatPanelRuntime
import io.github.hoerire.free.platform.coloros.freeform.ColorOsFreeformEnvironmentGate
import io.github.hoerire.free.runtime.ModuleEnvironmentState
import io.github.hoerire.free.runtime.OemReflection
import io.github.hoerire.free.runtime.ProcessConfiguration
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule

/**
 * 浮标收纳的 system_server 侧钩子：只做门禁读取与转发，面板窗口/卡片逻辑在
 * `platform/coloros/floatpanel/ColorOsFloatPanel.kt` 的 [FloatPanelRuntime] / FloatPanelCoordinator。
 *
 * 唯一拦截点 `FloatHandleView.onSingleTapUp(MotionEvent)`：仅收起态（单个浮标或未展开的多个浮标）
 * 的本次单击被消费并转为开关模块面板；展开态（mode 2 图标列表）、拖动、编辑、正在打开等原生路径
 * 一律放行，不拦截长按拖动、滑动、双击与 onFling，也不安装 startActivityByFloatInfo 兜底钩子，
 * 避免误伤展开态图标、桌面启动或其它系统打开入口。单浮标与多浮标收起态的首击都经过 onSingleTapUp
 * （多浮标原本在这里走 switchToNewMode(2)），因此不需要另挂 switchToNewMode。
 *
 * 门禁不通过（IME 可见、锁屏、排除列表前台、系统页面/关键系统界面等）时原样交回系统；系统贴边
 * 浮标/白条不再被隐藏或强显，始终保持可见可点。
 *
 * 线程：onSingleTapUp 在 system_server 的 android.ui 线程；钩子里只读字段与浮标列表/锚点，窗口与
 * 视图操作全部由 [FloatPanelRuntime] post 到主线程。钩子内任何异常都由 PROTECTIVE 模式兜住，不向宿主抛出。
 */
internal class FloatPanelHook(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
    private val environment: ModuleEnvironmentState,
) {

    private var serverLoader: ClassLoader? = null

    private val gateLock = Any()
    private var cachedGate: ColorOsFreeformEnvironmentGate? = null
    private var cachedGateController: Any? = null

    fun install(classLoader: ClassLoader) {
        // 灵动窗口仅支持 ColorOS 17+（ColorOS 16 未验证）；不支持的 ROM 不装钩子。
        if (!ColorOsPlatform.isFloatPanelSupported) {
            ModuleLog.info("FLOAT_PANEL_SKIPPED_UNSUPPORTED_ROM")
            return
        }
        serverLoader = classLoader
        val tap =
            runCatching { installTapHook(classLoader) }
                .onFailure { ModuleLog.warn("FLOAT_PANEL_TAP_HOOK_FAILED", it) }
                .getOrDefault(0)
        // 贴边白条/浮标可见性拦截：面板显示或灵动窗口空内容期间压住系统重新显示路径。
        runCatching { FloatPanelBarVisibilityHooks(module).install(classLoader) }
            .onFailure { ModuleLog.warn("FLOAT_PANEL_BAR_HOOK_INSTALL_FAILED", it) }
        // 实时画面系统钩子已停用（只读预览路线，不安装任何改任务/焦点/触摸的钩子），保留日志入口。
        runCatching { FloatPanelLiveHooks(module, configuration).install(classLoader) }
            .onFailure { ModuleLog.warn("FLOAT_PANEL_LIVE_HOOK_INSTALL_FAILED", it) }
        if (tap == 0) {
            ModuleLog.warn("FLOAT_PANEL_NO_HOOK", null)
        } else {
            ModuleLog.install("FLOAT_PANEL_HOOK_INSTALLED_tap" + tap)
        }
    }

    /** 统一门禁：只读配置快照与现有环境状态（锁屏/息屏/模块运行/排除列表/系统页面）。 */
    private fun gateBlockReason(controller: Any? = null): String? {
        val snapshot = configuration.snapshot
        val base =
            FloatPanelGate.tapBlockReason(
                supported = ColorOsPlatform.isFloatPanelSupported,
                panelActive = snapshot.floatPanelActive,
                moduleActive = environment.isModuleActive(refreshKeyguard = true),
                unlocked = environment.isDeviceUnlocked(refreshKeyguard = true),
                foregroundExcluded = environment.isForegroundExcluded(),
                systemPanelForeground = environment.isSystemPanelForeground(),
            )
        if (base != null || controller == null) return base
        // 输入法可见或关键系统界面（权限窗等）在前台时交回系统原生行为，避免吞掉点击却不弹面板。
        val gate = environmentGate(controller) ?: return null
        if (runCatching { gate.isInputMethodVisible() }.getOrDefault(false)) {
            return "IME_VISIBLE"
        }
        if (runCatching { gate.isCriticalSystemUiForeground() }.getOrDefault(false)) {
            return "CRITICAL_FOREGROUND"
        }
        return null
    }

    /**
     * 用 FloatHandleController 作为 WMS/ATMS 读取入口构造环境门禁（它持有 mAtms 字段，
     * ColorOsFreeformEnvironmentGate 的 IME/焦点窗口读取直接复用现有实现）；按控制器实例缓存。
     */
    private fun environmentGate(controller: Any?): ColorOsFreeformEnvironmentGate? {
        if (controller == null) return null
        synchronized(gateLock) {
            if (cachedGateController === controller) return cachedGate
            val loader = serverLoader ?: return null
            val gate =
                runCatching {
                    ColorOsFreeformEnvironmentGate(controller, loader, environment) {
                        configuration.snapshot
                    }
                }.getOrNull()
            cachedGate = gate
            cachedGateController = controller
            return gate
        }
    }

    /**
     * 拦截收起态浮标的单击。
     *
     * 只认 public void/boolean onSingleTapUp(MotionEvent) 这一条单击路径；长按拖动、滑动、
     * onFling 都有各自的方法，不在此处挂钩。返回 true 消费本次单击，避免系统展开图标列表或
     * 直接打开小窗。
     */
    private fun installTapHook(classLoader: ClassLoader): Int {
        val type =
            OemReflection.loadOrNull(classLoader, FLOAT_HANDLE_VIEW_CLASS)
                ?: run {
                    ModuleLog.warn("FLOAT_PANEL_NO_VIEW_CLASS", null)
                    return 0
                }
        val methods =
            FloatKeepAliveReflection.declaredMethodsNamed(type, "onSingleTapUp")
                .filter { method ->
                    method.parameterCount == 1 &&
                        method.returnType == Boolean::class.javaPrimitiveType &&
                        MotionEvent::class.java.isAssignableFrom(method.parameterTypes[0])
                }
        if (methods.isEmpty()) {
            ModuleLog.warn("FLOAT_PANEL_NO_TAP_METHOD", null)
            return 0
        }
        var installed = 0
        methods.forEachIndexed { index, method ->
            runCatching {
                module
                    .hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .setId("free.float_panel.tap_" + index)
                    .intercept { hookCall ->
                        val view = hookCall.thisObject ?: return@intercept hookCall.proceed()
                        val controller = OemReflection.readField(view, "mFloatHandleController")
                        val block = gateBlockReason(controller)
                        if (block != null) {
                            ModuleLog.debug { "FLOAT_PANEL_TAP_GATE_BLOCKED_" + block }
                            return@intercept hookCall.proceed()
                        }
                        if (!FloatPanelRuntime.isReady()) {
                            ModuleLog.debug { "FLOAT_PANEL_TAP_SKIPPED_NOT_READY" }
                            return@intercept hookCall.proceed()
                        }
                        val skip = tapSkipReason(view)
                        if (skip != null) {
                            ModuleLog.debug { "FLOAT_PANEL_TAP_SKIPPED_" + skip }
                            return@intercept hookCall.proceed()
                        }
                        val target = readTapTarget(view)
                        if (target == null) {
                            ModuleLog.debug { "FLOAT_PANEL_TAP_SKIPPED_NO_TARGET" }
                            return@intercept hookCall.proceed()
                        }
                        FloatPanelRuntime.requestToggle(target.first, target.second)
                        ModuleLog.infoRepeatable(
                            "FLOAT_PANEL_TAP_INTERCEPTED_side" + target.first +
                                "_mode" + FloatHandleWhiteBarHost().currentMode(view),
                        )
                        true
                    }
                installed++
            }.onFailure { ModuleLog.warn("FLOAT_PANEL_TAP_HOOK_FAILED_" + index, it) }
        }
        if (installed > 0) {
            ModuleLog.install("FLOAT_PANEL_TAP_HOOKED_" + installed)
        } else {
            ModuleLog.warn("FLOAT_PANEL_TAP_NOT_HOOKED", null)
        }
        return installed
    }

    /**
     * 这次 onSingleTapUp 是否应放回系统原生行为。
     *
     * 对齐原生 onSingleTapUp 的前置条件：拖动中、编辑态、正在从浮标打开（防重入）、
     * 展开图标动画中都不拦截；系统模式为 2（展开的图标列表）时点图标走原生打开，
     * 同样不拦截，避免破坏系统的多图标展开态。
     */
    private fun tapSkipReason(view: Any): String? {
        val host = FloatHandleWhiteBarHost()
        if (host.isDragging(view)) return "DRAGGING"
        if (host.currentMode(view) == FloatHandleWhiteBarRules.MODE_FULL) return "EXPANDED"
        val editing =
            (OemReflection.callNoArg(view, "isEditMode") as? Boolean)
                ?: (OemReflection.readField(view, "mInLongPressEdit") == true)
        if (editing) return "EDIT_MODE"
        if (OemReflection.readField(view, "mIsStartingActivityFromView") == true) return "STARTING_ACTIVITY"
        if (OemReflection.readField(view, "mIsMultiIconIncreaseAnimating") == true) return "MULTI_ICON_ANIMATING"
        return null
    }

    /**
     * 在 android.ui 线程读取这次点击对应的浮标侧与锚点矩形（不碰窗口、不布局）。
     *
     * 侧取视图字段 mCurrentSide（0 左 / 其它右）；锚点优先用浮标控制器的
     * getFloatHandleRegionByInfo(info, 6)，失败退到视图在屏幕上的位置。
     */
    private fun readTapTarget(view: Any): Pair<Int, Rect?>? {
        val host = FloatHandleWhiteBarHost()
        val side = host.sideOf(view)
        val controller = OemReflection.readField(view, "mFloatHandleController")
        val infos =
            (OemReflection.callNoArg(controller, "getFloatHandleInfoList") as? List<*>)
                ?.filterNotNull()
                .orEmpty()
        val info =
            infos.firstOrNull {
                ((OemReflection.readField(it, "side") as? Int)
                    ?: (OemReflection.callNoArg(it, "getSide") as? Int)) == side
            } ?: infos.firstOrNull()
        val region =
            if (controller != null && info != null) {
                OemReflection.call(controller, "getFloatHandleRegionByInfo", info, 6) as? Rect
            } else {
                null
            }
        val anchor = region ?: viewRect(view)
        return side to anchor
    }

    /** 视图在屏幕上的矩形；视图尚未布局时返回 null（由协调器回退到控制器锚点）。 */
    private fun viewRect(view: Any): Rect? {
        val target = view as? View ?: return null
        if (target.width <= 0 || target.height <= 0) return null
        val location = IntArray(2)
        if (!runCatching { target.getLocationOnScreen(location) }.isSuccess) return null
        return Rect(location[0], location[1], location[0] + target.width, location[1] + target.height)
    }

    private companion object {
        const val FLOAT_HANDLE_VIEW_CLASS = "com.android.server.wm.floathandle.FloatHandleView"
    }
}
