package io.github.hoerire.free.platform.coloros

import android.content.Context
import android.os.Handler
import android.util.Log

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
