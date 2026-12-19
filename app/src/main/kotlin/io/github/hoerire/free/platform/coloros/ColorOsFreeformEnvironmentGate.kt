package io.github.hoerire.free.platform.coloros

import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.runtime.ModuleEnvironmentState
import io.github.hoerire.free.runtime.OemReflection
import io.github.hoerire.free.runtime.OemClasses
import io.github.hoerire.free.config.KnownPackages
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
    /** 输入法服务实例与解析状态：「屏蔽键盘」判定要用它的窗口可见标志。 */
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
        // 屏蔽键盘：输入法弹出时暂停菜单，否则打字时从底角起手会误触。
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
        // 只读 IMMS 的 mImeWindowVis 不够：取到 0 会当作没弹键盘，结果「屏蔽键盘」永远不生效。
        inputMethodWindowState()?.let { window ->
            (OemReflection.callNoArg(window, "isVisible") as? Boolean)?.let { return it }
        }
        // 兜底：IMMS 的窗口可见标志 / 可见高度。
        val service = inputMethodService() ?: return false
        (OemReflection.readField(service, "mImeWindowVis") as? Int)?.let { return (it and IME_VISIBLE_BIT) != 0 }
        val height =
            OemReflection.call(service, "getInputMethodWindowVisibleHeight") as? Int
                // 带 userId 的重载：系统进程按用户 0（主用户）查询；多用户不属于模块侧的目标场景。
                ?: OemReflection.call(service, "getInputMethodWindowVisibleHeight", 0) as? Int
                ?: return false
        return height > 0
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
        const val LOCAL_SERVICES_CLASS = "com.android.server.LocalServices"
        /** InputMethodManager.IME_VISIBLE：mImeWindowVis 的最低位。 */
        const val IME_VISIBLE_BIT = 1
        val CRITICAL_PACKAGES =
            setOf(
                KnownPackages.SYSTEM_UI,
                "com.android.permissionwindowController",
                "com.google.android.permissionwindowController",
                "com.android.packageinstaller",
            )
    }
}
