package io.github.hoerire.free.platform.coloros

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.IBinder
import android.os.Messenger
import android.os.UserManager
import android.provider.Settings
import android.util.Log
import io.github.hoerire.free.config.ColorOsSystemSettings
import io.github.hoerire.free.logic.SidebarClientBindGate
import java.util.concurrent.RejectedExecutionException

/**
 * 更多面板会话的服务连接与握手。
 *
 * 握手在工作线程上按固定顺序进行：取当前用户的 Context → 环境判定 → 经 Provider 让侧边栏常驻端准备
 * → 绑定侧边栏 UIService。连接建立后先核对组件名，再核对 Binder 描述符；两项都通过才发布通信端点
 * 并发送 PREPARE。描述符不符说明对端不是模块侧的 Messenger（旧版侧边栏或未安装桥接），
 * 按会话状态机清理并回退内建自绘面板，不触发系统侧边栏的功能视图。
 */
@SuppressLint("PrivateApi")
internal class ColorOsSidebarClientHandshake(
    private val context: Context,
    private val handler: Handler,
    private val log: (Int, String, Throwable?) -> Unit,
    private val worker: ColorOsSidebarClientWorker,
    private val failures: ColorOsSidebarClientFailureLog,
    private val transport: ColorOsSidebarClientTransport,
    private val sessions: ColorOsSidebarClientSessions,
) {
    /**
     * 工作线程上执行：先取当前用户的 Context，再校验侧边栏应用身份与总开关，最后才发起绑定。
     *
     * 环境不满足时把结果投递到 Handler 线程，由会话状态机结束本次尝试。
     */
    fun armHandshake(attempt: ColorOsSidebarClientAttempt) {
        val scoped = ColorOsSidebarClientUserScope.current(context)
        attempt.userScopedContext = scoped
        val uid = ColorOsSidebarTarget.supportedUid(scoped)
        val gate =
            SidebarClientBindGate.handshake(
                uid = uid,
                userForeground = scoped.getSystemService(UserManager::class.java)?.isUserForeground == true,
                toggle = { Settings.Secure.getInt(scoped.contentResolver, EDGE_PANEL_TOGGLE, -1) },
            )
        when (gate) {
            is SidebarClientBindGate.Handshake.Ready -> attempt.targetUid = gate.uid
            SidebarClientBindGate.Handshake.UserNotForeground ->
                handler.post { sessions.advance(attempt, attempt.handshake.abort(attempt.handshake.id)) }
            is SidebarClientBindGate.Handshake.Unavailable -> {
                // 这条日志必须同时带上总开关取值与 uid：回退内建自绘面板是静默的，
                // 否则无法区分侧边栏应用不可用与侧边栏被关闭。
                log(Log.WARN, SidebarClientBindGate.unavailableCode(gate.toggle, gate.uid), null)
                handler.post { sessions.advance(attempt, attempt.handshake.cleaned(attempt.handshake.id)) }
            }
        }
        if (gate !is SidebarClientBindGate.Handshake.Ready) return
        if (attempt.expired()) return
        // 让常驻端按 NONE 任务绑定 UI 并注册数据回调；单独创建 UIService 不会完成这次握手。
        val provider =
            scoped.contentResolver.acquireUnstableContentProviderClient(ColorOsSidebarTarget.PROVIDER_AUTHORITY)
                ?: throw IllegalStateException("SIDEBAR_PREPARE_PROVIDER_UNAVAILABLE")
        provider.use { it.call(ColorOsSidebarTarget.PREPARE_METHOD, null, null) }
        if (attempt.expired()) return
        val intent =
            Intent(ColorOsSidebarTarget.BIND_ACTION)
                .setComponent(SERVICE_COMPONENT)
                .setIdentifier(attempt.handshake.id)
        val accepted =
            scoped.bindService(
                intent,
                Context.BIND_AUTO_CREATE,
                { task -> handler.post(task) },
                attempt.serviceConnection,
            )
        attempt.serviceBound.set(accepted)
        handler.post {
            if (!attempt.alive.get()) {
                releaseService(attempt)
            } else if (!accepted) {
                // bindService 立刻返回 false：组件不可见、权限不足或已被占用，都归入这一分支。
                log(Log.WARN, "SIDEBAR_BIND_REJECTED", null)
                sessions.advance(attempt, attempt.handshake.cleaned(attempt.handshake.id))
            }
        }
    }

    /** Handler 线程上执行：核对组件名，通过后把 Binder 交给工作线程核对描述符。 */
    fun onServiceConnected(attempt: ColorOsSidebarClientAttempt, name: ComponentName, service: IBinder) {
        if (!sessions.isLive(attempt)) return
        if (name != SERVICE_COMPONENT) {
            log(Log.WARN, "SIDEBAR_COMPONENT_MISMATCH_" + name.flattenToShortString(), null)
            sessions.advance(attempt, attempt.handshake.cleaned(attempt.handshake.id))
            return
        }
        transport.dispatchOnWorker(attempt) { attachService(attempt, service) }
    }

    /** 工作线程上执行：核对 Binder 描述符并登记死亡回调，通过后回 Handler 线程发布通信端点。 */
    private fun attachService(attempt: ColorOsSidebarClientAttempt, service: IBinder) {
        if (service.interfaceDescriptor != SidebarProtocol.DESCRIPTOR) {
            log(
                Log.WARN,
                "SIDEBAR_DESCRIPTOR_MISMATCH_" + service.interfaceDescriptor +
                    "_WANT_" + SidebarProtocol.DESCRIPTOR,
                null,
            )
            handler.post {
                // 服务返回的不是模块侧的 Messenger（旧版/未装桥）：直接走会话状态机
                // 清理并回退内建面板，不触发系统功能视图。
                sessions.advance(attempt, attempt.handshake.cancel(allowFallback = true))
            }
            return
        }
        service.linkToDeath(attempt.binderDeath, 0)
        handler.post { publishEndpoint(attempt, service) }
    }

    private fun publishEndpoint(attempt: ColorOsSidebarClientAttempt, service: IBinder) {
        if (!sessions.isLive(attempt)) {
            service.unlinkToDeath(attempt.binderDeath, 0)
            return
        }
        attempt.endpoint = Messenger(service)
        transport.transmit(attempt, SidebarProtocol.PREPARE)
    }

    /** 解绑本次尝试的服务连接；没有建立过绑定时不做任何事。 */
    fun releaseService(attempt: ColorOsSidebarClientAttempt) {
        val scoped = attempt.userScopedContext ?: return
        if (!attempt.serviceBound.compareAndSet(true, false)) return
        try {
            worker.execute {
                try {
                    scoped.unbindService(attempt.serviceConnection)
                } catch (caught: RuntimeException) {
                    handler.post { failures.warnThrottled("SIDEBAR_UNBIND_FAILED", caught) }
                }
            }
        } catch (caught: RejectedExecutionException) {
            // 队列满时仍需释放已建立的连接；unbind 不等待远端返回，可以直接在当前线程做。
            failures.quietly("SIDEBAR_UNBIND_FAILED") { scoped.unbindService(attempt.serviceConnection) }
            failures.warnThrottled("SIDEBAR_UNBIND_QUEUE_FULL", caught)
        }
    }

    companion object {
        /** 会话握手与常驻绑定连接的是同一个侧边栏 UIService。 */
        val SERVICE_COMPONENT = ComponentName(ColorOsSidebarTarget.PACKAGE_NAME, ColorOsSidebarTarget.SERVICE_CLASS)

        private const val EDGE_PANEL_TOGGLE = ColorOsSystemSettings.EDGE_PANEL_TOGGLE
    }
}
