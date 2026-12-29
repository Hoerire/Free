package io.github.hoerire.free.hook.float

import android.view.View
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.platform.coloros.floatpanel.FloatPanelBarSuppression
import io.github.hoerire.free.runtime.OemReflection
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule

/**
 * 灵动窗口对系统贴边白条/浮标（FloatHandleView，TYPE_SYSTEM_EDGE_PANEL）的可见性拦截：
 * 面板显示期间（或灵动窗口无内容期间）[FloatPanelBarSuppression] 为 true，宿主任何把浮标
 * 重新设为可见的入口都要被压回 INVISIBLE，否则关闭卡片刷新、转屏刷新、前台切换等会重新露出白条。
 *
 * 覆盖宿主所有写可见性的路径（反编译 FloatHandleView 中仅这些位置调用 setVisibility）：
 * - checkAndUpdateVisibility(int, boolean)：模式/展开收起动画的统一可见性落点；
 * - exeRefreshOption()：刷新时直接 setVisibility(0)；
 * - resetToFullMode(boolean)：直接 setVisibility(0)；
 * - onAttachedToWindow()：面板/空内容期间新建的浮标视图默认可见；
 * - FloatHandleViewManager.showFloatHandleView()：系统要求重新显示时跳过，等控制器恢复。
 * 全部 PROTECTIVE + runCatching，异常不向宿主抛出；只在 system_server 安装。
 */
internal class FloatPanelBarVisibilityHooks(private val module: XposedModule) {

    fun install(classLoader: ClassLoader): Int {
        val type =
            OemReflection.loadOrNull(classLoader, FLOAT_HANDLE_VIEW_CLASS)
                ?: run {
                    ModuleLog.warn("FLOAT_PANEL_BAR_HOOK_NO_VIEW_CLASS", null)
                    return 0
                }
        val installed =
            hookVisibility(type) +
                hookRefreshOption(type) +
                hookResetToFullMode(type) +
                hookAttached(type) +
                hookManagerShow(classLoader)
        if (installed > 0) {
            ModuleLog.install("FLOAT_PANEL_BAR_HOOKS_INSTALLED_" + installed)
        } else {
            ModuleLog.warn("FLOAT_PANEL_BAR_HOOKS_NOT_INSTALLED", null)
        }
        return installed
    }

    private fun hookVisibility(type: Class<*>): Int {
        val method =
            OemReflection.findMethodByArity(type, "checkAndUpdateVisibility", 2)
                ?: run {
                    ModuleLog.warn("FLOAT_PANEL_BAR_NO_VISIBILITY_METHOD", null)
                    return 0
                }
        return hookAfter(method, "free.float_panel.bar.visibility", "FLOAT_PANEL_BAR_VISIBILITY_HOOK_FAILED")
    }

    private fun hookRefreshOption(type: Class<*>): Int {
        val method =
            OemReflection.findMethodByArity(type, "exeRefreshOption", 0)
                ?: run {
                    ModuleLog.warn("FLOAT_PANEL_BAR_NO_REFRESH_METHOD", null)
                    return 0
                }
        return hookAfter(method, "free.float_panel.bar.refresh", "FLOAT_PANEL_BAR_REFRESH_HOOK_FAILED")
    }

    private fun hookResetToFullMode(type: Class<*>): Int {
        val method =
            OemReflection.findMethodByArity(type, "resetToFullMode", 1)
                ?: run {
                    ModuleLog.warn("FLOAT_PANEL_BAR_NO_RESET_METHOD", null)
                    return 0
                }
        return hookAfter(method, "free.float_panel.bar.reset", "FLOAT_PANEL_BAR_RESET_HOOK_FAILED")
    }

    private fun hookAttached(type: Class<*>): Int {
        val method =
            OemReflection.findMethod(type, "onAttachedToWindow")
                ?: run {
                    ModuleLog.warn("FLOAT_PANEL_BAR_NO_ATTACH_METHOD", null)
                    return 0
                }
        return hookAfter(method, "free.float_panel.bar.attach", "FLOAT_PANEL_BAR_ATTACH_HOOK_FAILED")
    }

    /** 宿主入口执行完之后若处于压制态，把浮标视图压回不可见。 */
    private fun hookAfter(
        method: java.lang.reflect.Method,
        id: String,
        failedCode: String,
    ): Int =
        runCatching {
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId(id)
                .intercept { hookCall ->
                    val proceeded = hookCall.proceed()
                    if (FloatPanelBarSuppression.isHidden()) {
                        hideView(hookCall.thisObject)
                    }
                    proceeded
                }
            1
        }.getOrElse {
            ModuleLog.warn(failedCode, it)
            0
        }

    private fun hookManagerShow(classLoader: ClassLoader): Int {
        val managerType =
            OemReflection.loadOrNull(classLoader, FLOAT_HANDLE_MANAGER_CLASS)
                ?: run {
                    ModuleLog.warn("FLOAT_PANEL_BAR_NO_MANAGER_CLASS", null)
                    return 0
                }
        val method =
            OemReflection.findMethodByArity(managerType, "showFloatHandleView", 0)
                ?: run {
                    ModuleLog.warn("FLOAT_PANEL_BAR_NO_SHOW_METHOD", null)
                    return 0
                }
        return runCatching {
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.float_panel.bar.show")
                .intercept { hookCall ->
                    if (!FloatPanelBarSuppression.isHidden()) {
                        return@intercept hookCall.proceed()
                    }
                    runCatching {
                        val view = OemReflection.callNoArg(hookCall.thisObject, "getView") as? View
                        if (view != null) hideView(view)
                    }
                    null
                }
            1
        }.getOrElse {
            ModuleLog.warn("FLOAT_PANEL_BAR_SHOW_HOOK_FAILED", it)
            0
        }
    }

    private fun hideView(target: Any?) {
        val view = target as? View ?: return
        runCatching {
            if (view.visibility != View.INVISIBLE) view.visibility = View.INVISIBLE
        }
    }

    private companion object {
        const val FLOAT_HANDLE_VIEW_CLASS = "com.android.server.wm.floathandle.FloatHandleView"
        const val FLOAT_HANDLE_MANAGER_CLASS =
            "com.android.server.wm.floathandle.FloatHandleViewManager"
    }
}
