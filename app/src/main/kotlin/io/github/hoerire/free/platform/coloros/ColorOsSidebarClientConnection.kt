package io.github.hoerire.free.platform.coloros

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Message
import android.os.Messenger
import android.os.RemoteException
import android.os.UserHandle
import android.os.UserManager
import android.provider.Settings
import android.util.Log
import io.github.hoerire.free.config.ColorOsSystemSettings
import io.github.hoerire.free.logic.MorePanelNativeAvailability
import io.github.hoerire.free.logic.SidebarClientBindGate
import io.github.hoerire.free.logic.SidebarClientNativeStamp
import java.lang.reflect.InvocationTargetException
import java.util.UUID
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicBoolean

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

/**
 * 侧边栏 UI 服务的常驻绑定：让侧边栏的 :ui 进程一直存活。
 *
 * 冷启动一次更多面板要 2.2–2.4s（进程启动 + 模块安装 + dex 解析），热进程只要 0.85s；
 * 系统会在面板关闭后很快结束 :ui 进程，不做常驻绑定时每次打开都要重新冷启动。
 * 本实现用一条 BIND_AUTO_CREATE 连接保持进程存活，连接断开后自动重绑。
 * 常驻绑定只绑定服务、不发送任何面板消息，也不占用进行中的会话；
 * 模块停用、用户不在前台或侧边栏总开关关闭时解绑。
 */
@SuppressLint("PrivateApi")
internal class ColorOsSidebarClientKeepAlive(
    private val context: Context,
    private val handler: Handler,
    private val log: (Int, String, Throwable?) -> Unit,
    private val worker: ColorOsSidebarClientWorker,
) {
    /** 当前的一次常驻绑定；为 null 表示未绑定。 */
    @Volatile
    private var keepAlive: KeepAlive? = null
    private var keepAlivePending = false
    @Volatile
    private var keepAliveEnabled = false

    /** 按模块开关同步常驻绑定：关闭时立即解绑，开启时在工作线程上发起绑定。 */
    fun syncKeepAlive(enabled: Boolean) {
        keepAliveEnabled = enabled
        if (!enabled) {
            releaseKeepAlive()
            return
        }
        if (keepAlive != null || keepAlivePending) return
        keepAlivePending = true
        try {
            worker.execute { armKeepAlive() }
        } catch (caught: RejectedExecutionException) {
            keepAlivePending = false
        }
    }

    /** 工作线程上执行：环境满足才绑定；环境不满足时安排重试。 */
    private fun armKeepAlive() {
        keepAlivePending = false
        if (keepAlive != null) return
        val scoped =
            try {
                ColorOsSidebarClientUserScope.current(context)
            } catch (caught: RuntimeException) {
                scheduleKeepAliveRetry()
                return
            }
        val uid =
            SidebarClientBindGate.keepAlive(
                userForeground = scoped.getSystemService(UserManager::class.java)?.isUserForeground == true,
                uid = { ColorOsSidebarTarget.supportedUid(scoped) },
                toggle = {
                    runCatching {
                        Settings.Secure.getInt(scoped.contentResolver, EDGE_PANEL_TOGGLE, -1)
                    }.getOrDefault(-1)
                },
            )
        if (uid == null) {
            scheduleKeepAliveRetry()
            return
        }
        val binding = KeepAlive(scoped)
        keepAlive = binding
        log(Log.DEBUG, "SIDEBAR_KEEPALIVE_START_UID" + uid, null)
        val intent =
            Intent(ColorOsSidebarTarget.BIND_ACTION)
                .setComponent(ColorOsSidebarClientHandshake.SERVICE_COMPONENT)
                .setIdentifier(KEEPALIVE_ID_PREFIX + UUID.randomUUID())
        val accepted =
            try {
                scoped.bindService(
                    intent,
                    // BIND_IMPORTANT 把 :ui 的进程优先级抬到「可感知」一档，
                    // 否则面板一关系统就把它当后台进程结束，常驻绑定不起作用。
                    Context.BIND_AUTO_CREATE or Context.BIND_IMPORTANT,
                    { task -> handler.post(task) },
                    binding.connection,
                )
            } catch (caught: RuntimeException) {
                false
            }
        binding.bound.set(accepted)
        if (!accepted) {
            log(Log.DEBUG, "SIDEBAR_KEEPALIVE_BIND_REJECTED", null)
            releaseKeepAlive(binding)
        }
    }

    /** 常驻绑定起不来（用户不在前台、总开关关闭、身份未解析出来）时延后重试，不连续重试。 */
    private fun scheduleKeepAliveRetry() {
        if (!keepAliveEnabled || keepAlive != null) return
        handler.removeCallbacks(keepAliveRetry)
        handler.postDelayed(keepAliveRetry, KEEPALIVE_RETRY_MS)
    }

    private val keepAliveRetry =
        Runnable {
            if (!keepAliveEnabled || keepAlive != null || keepAlivePending) return@Runnable
            keepAlivePending = true
            runCatching { worker.execute { armKeepAlive() } }
        }

    /** :ui 进程被系统结束后自动重绑，下一次打开仍然是热进程。 */
    private fun scheduleKeepAliveRebind(binding: KeepAlive) {
        if (keepAlive !== binding) return
        keepAlive = null
        if (!binding.bound.compareAndSet(true, false)) return
        handler.postDelayed(
            {
                if (keepAlive != null || keepAlivePending) return@postDelayed
                keepAlivePending = true
                runCatching { worker.execute { armKeepAlive() } }
            },
            KEEPALIVE_REBIND_MS,
        )
    }

    private fun releaseKeepAlive(binding: KeepAlive? = keepAlive) {
        if (binding == null || keepAlive !== binding) return
        keepAlive = null
        if (!binding.bound.compareAndSet(true, false)) return
        val scoped = binding.scopedContext
        try {
            worker.execute { runCatching { scoped.unbindService(binding.connection) } }
        } catch (caught: RejectedExecutionException) {
            runCatching { scoped.unbindService(binding.connection) }
        }
        log(Log.DEBUG, "SIDEBAR_KEEPALIVE_RELEASED", null)
    }

    /** 一次常驻绑定：只把 :ui 进程保持存活，不做任何面板交易。 */
    private inner class KeepAlive(val scopedContext: Context) {
        val bound = AtomicBoolean(false)
        val connection =
            object : ServiceConnection {
                override fun onServiceConnected(name: ComponentName, service: IBinder) {
                    log(Log.DEBUG, "SIDEBAR_KEEPALIVE_BOUND", null)
                }

                override fun onServiceDisconnected(name: ComponentName) {
                    scheduleKeepAliveRebind(this@KeepAlive)
                }

                override fun onBindingDied(name: ComponentName) {
                    scheduleKeepAliveRebind(this@KeepAlive)
                }

                override fun onNullBinding(name: ComponentName) = Unit
            }
    }

    private companion object {
        const val EDGE_PANEL_TOGGLE = ColorOsSystemSettings.EDGE_PANEL_TOGGLE
        /** :ui 进程被系统结束后多久重绑常驻连接（越短，用户遇到冷启动的概率越低）。 */
        const val KEEPALIVE_REBIND_MS = 300L
        /** 常驻绑定起不来时的重试间隔（用户不在前台、总开关关闭等）。 */
        const val KEEPALIVE_RETRY_MS = 30_000L
        const val KEEPALIVE_ID_PREFIX = "keepalive-"
    }
}

/**
 * 原生更多面板「已确认可用」的持久记录。
 *
 * 当前指纹下原生更多面板成功显示过一次即视为可用，之后的触发只走原生通道，不回退内建自绘面板。
 * 确认值写在 Settings.Secure，system_server 重启后仍然有效；读写失败按未确认处理，不影响本次显示。
 * 判定规则在 [MorePanelNativeAvailability]，指纹的组成在 [SidebarClientNativeStamp]，
 * 这里只读取宿主信息与读写设置项。
 */
internal class ColorOsSidebarClientNativeConfirmation(private val context: Context) {
    private val availability =
        MorePanelNativeAvailability(
            load = { readNativeStamp() },
            save = { writeNativeStamp(it) },
        )

    /**
     * 当前指纹下原生更多面板是否成功显示过。
     *
     * 侧边栏应用更新或系统 OTA 改变指纹后，旧确认自动作废并返回 false，重新进入探测阶段。
     */
    fun isConfirmed(): Boolean = availability.isConfirmed(sidebarStamp())

    /** 原生更多面板确认显示：记录当前指纹。 */
    fun confirm() {
        availability.confirm(sidebarStamp())
    }

    /** 当前设备/系统与侧边栏应用的指纹：侧边栏应用更新或系统 OTA 后旧的原生确认自动作废。 */
    private fun sidebarStamp(): String {
        val info =
            runCatching {
                context.packageManager.getPackageInfo(ColorOsSidebarTarget.PACKAGE_NAME, 0)
            }.getOrNull()
        return SidebarClientNativeStamp.compose(
            sdkInt = Build.VERSION.SDK_INT,
            display = Build.DISPLAY,
            versionCode = info?.longVersionCode,
            lastUpdateTime = info?.lastUpdateTime,
        )
    }

    private fun readNativeStamp(): String? =
        runCatching {
            Settings.Secure.getString(context.contentResolver, NATIVE_CONFIRMED_KEY)
        }.getOrNull()

    private fun writeNativeStamp(stamp: String) {
        runCatching {
            Settings.Secure.putString(context.contentResolver, NATIVE_CONFIRMED_KEY, stamp)
        }
    }

    private companion object {
        const val NATIVE_CONFIRMED_KEY = "free_more_panel_native_confirmed_v1"
    }
}

/**
 * 更多面板会话的跨进程通道：向侧边栏进程发送会话消息，并接收侧边栏的回复。
 *
 * 发送一律经 [dispatchOnWorker] 排到串行工作队列，执行前确认尝试仍然存活：
 * 尝试收尾后，队列里残留的任务不再发出。
 * 任务提交失败与任务内异常折算成同一种传输故障交给 [onFault]，调用方无需区分排队失败与远端失败。
 */
internal class ColorOsSidebarClientTransport(
    handler: Handler,
    private val worker: ColorOsSidebarClientWorker,
    private val failures: ColorOsSidebarClientFailureLog,
    private val onReply: (Message) -> Boolean,
    private val onFault: (ColorOsSidebarClientAttempt, Exception) -> Unit,
) {
    /** 回复的接收端；回复在 Handler 线程上处理，与会话状态机的其余部分同线程。 */
    private val responder = Messenger(Handler(handler.looper) { message -> onReply(message) })

    /**
     * 向侧边栏发送一条会话消息。
     *
     * 消息的截止时刻取提交时的值：任务排队期间会话阶段可能变化，消息必须对应发起发送时的会话状态。
     */
    fun transmit(attempt: ColorOsSidebarClientAttempt, what: Int) {
        val endpoint = attempt.endpoint ?: return
        val deadline = attempt.handshake.deadline
        dispatchOnWorker(attempt) {
            if (attempt.alive.get()) {
                endpoint.send(
                    SidebarProtocol.message(what, attempt.handshake.id, deadline, attempt.targetUid, responder),
                )
            }
        }
    }

    /**
     * 工作队列的统一入口：任务提交失败和任务内异常折算成同一种传输故障，
     * 调用方无需区分排队失败与远端失败。
     */
    fun dispatchOnWorker(attempt: ColorOsSidebarClientAttempt, block: () -> Unit) {
        try {
            worker.execute {
                if (!attempt.alive.get()) return@execute
                guardTransport(attempt, block)
            }
        } catch (caught: RejectedExecutionException) {
            onFault(attempt, caught)
        }
    }

    private fun guardTransport(attempt: ColorOsSidebarClientAttempt, block: () -> Unit) {
        try {
            block()
        } catch (caught: ReflectiveOperationException) {
            // 反射目标抛出 Error 说明 system_server 自身异常，必须原样上抛，不得捕获后丢弃。
            val cause = (caught as? InvocationTargetException)?.cause
            if (cause is Error) throw cause
            onFault(attempt, caught)
        } catch (caught: RemoteException) {
            onFault(attempt, caught)
        } catch (caught: RuntimeException) {
            onFault(attempt, caught)
        }
    }
}

/**
 * 取当前前台用户的 Context。
 *
 * 反射链顺序是固定的：先 getCurrentUser，再 UserHandle.of，最后 createContextAsUser；
 * 换成别的入口在部分 ColorOS 版本上会拿到 system 用户而不是前台用户。
 *
 * 这里不使用 OemReflection.contextAsUser：它在取不到值时返回 null，而调用方以异常作为失败信号
 * （会话握手把异常折算成传输故障，常驻绑定捕获 RuntimeException 后安排重试），
 * 并且当前用户编号要由本实现自己取得。
 */
internal object ColorOsSidebarClientUserScope {
    /** 取不到时抛出反射异常或 RuntimeException，由调用方按各自的场景处理。 */
    @SuppressLint("PrivateApi")
    fun current(base: Context): Context {
        val currentUserId =
            ActivityManager::class.java.getMethod("getCurrentUser").invoke(null) as Int
        val handle =
            UserHandle::class.java
                .getMethod("of", Int::class.javaPrimitiveType)
                .invoke(null, currentUserId) as UserHandle
        return Context::class.java
            .getMethod("createContextAsUser", UserHandle::class.java, Int::class.javaPrimitiveType)
            .invoke(base, handle, 0) as Context
    }
}
