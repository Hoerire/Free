package io.github.hoerire.free.hook.launch

import android.content.Context
import android.os.Handler
import io.github.hoerire.free.runtime.OemReflection
import io.github.hoerire.free.log.ModuleLog

/**
 * 收起通知中心与通知横幅的动作入口，只调用宿主自己的收起接口。
 *
 * 两种时机都经主线程 Handler 执行，不在 ActivityStarter 的调用栈内直接收起：
 * - 代发成功后立即收起：此时仍持有 WindowManagerGlobalLock（ActivityStarter.execute 的入参上下文），
 *   而收起请求要取 ActivityManagerService 锁，AMS 侧 attachApplicationLocked 又会反过来取 WM 锁。
 *   日志显示同一次点击中两侧互等 15 秒，宿主被看门狗重启，因此只向主线程投递，
 *   真正的收起在锁全部释放后的下一轮执行；
 * - 补参数注入后延迟收起：面板需等新窗口提交后再收，过早会被启动流程重新展开。
 */
internal class ZoomLaunchShadeCollapse(private val handler: Handler) {
    /** 代发成功后使用：不排延迟，调用即向主线程投递收起请求。 */
    fun collapseImmediately() {
        handler.post {
            collapsePanels(
                collapsedLog = "ZOOM_SHADE_IMMEDIATE",
                unavailableLog = null,
                failedLog = "ZOOM_SHADE_IMMEDIATE_FAILED",
            )
        }
    }

    /** 补参数注入后使用：延迟 [SHADE_COLLAPSE_DELAY_MS] 再收起。 */
    fun collapseAfterInjection() {
        handler.postDelayed(
            {
                collapsePanels(
                    collapsedLog = "ZOOM_SHADE_COLLAPSED",
                    unavailableLog = "ZOOM_SHADE_UNAVAILABLE",
                    failedLog = "ZOOM_SHADE_COLLAPSE_FAILED",
                )
            },
            SHADE_COLLAPSE_DELAY_MS,
        )
    }

    /**
     * 调用宿主的 collapsePanels。
     *
     * [unavailableLog] 为宿主没有状态栏服务时输出的日志码；为 null 表示该时机不输出。
     */
    private fun collapsePanels(collapsedLog: String, unavailableLog: String?, failedLog: String) {
        runCatching {
            val statusBar = systemContext()?.getSystemService("statusbar")
            if (statusBar != null) {
                statusBar.javaClass.getMethod("collapsePanels").invoke(statusBar)
                ModuleLog.debug(TAG) { collapsedLog }
            } else if (unavailableLog != null) {
                ModuleLog.debug(TAG) { unavailableLog }
            }
        }.onFailure { ModuleLog.warn(failedLog, it) }
    }

    private fun systemContext(): Context? = OemReflection.systemContext()

    private companion object {
        const val TAG = ModuleLog.TAG

        /** 收起面板的延迟（毫秒）：过早执行会被启动流程重新展开。 */
        const val SHADE_COLLAPSE_DELAY_MS = 60L
    }
}
