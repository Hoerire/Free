package io.github.hoerire.free.hook.float

import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.platform.coloros.core.ColorOsPlatform
import io.github.hoerire.free.runtime.ProcessConfiguration
import io.github.libxposed.api.XposedModule

/**
 * 灵动窗口实时画面的 system_server 钩子（已停用）。
 *
 * 旧实现为了保证后台任务出帧，安装了 exitFlexibleTask 屏幕外 KEEP/REVIVE、
 * setFlexibleTaskOptions 注入 LaunchInsensible、FloatHandle/Task 前置恢复、
 * relayout 跳过与 WindowState 触摸区域清空等钩子，并直接改写 WMS 焦点与恢复任务栈；
 * 这些长期改写系统任务/窗口状态的行为会干扰焦点、输入法、桌面启动与前台窗口。
 *
 * 现在实时画面改为**面板可见期的只读预览**（Task Surface 镜像/抓帧，见
 * `platform/coloros/floatpanel/FloatPanelLiveTasks.kt`）：不安装任何会改写系统任务、
 * 焦点、触摸区域或转场的钩子；屏内可见任务不重复镜像；面板隐藏立即释放实时资源。
 */
internal class FloatPanelLiveHooks(
    @Suppress("unused") private val module: XposedModule,
    @Suppress("unused") private val configuration: ProcessConfiguration,
) {

    fun install(loader: ClassLoader) {
        if (!ColorOsPlatform.isColorOs17OrNewer) {
            ModuleLog.info("FLOAT_PANEL_LIVE_HOOKS_SKIPPED_ROM")
            return
        }
        ModuleLog.info("FLOAT_PANEL_LIVE_HOOKS_DISABLED_SAFE_READONLY")
    }
}
