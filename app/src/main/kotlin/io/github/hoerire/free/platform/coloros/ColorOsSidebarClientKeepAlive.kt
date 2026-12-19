package io.github.hoerire.free.platform.coloros

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Handler
import android.os.IBinder
import android.os.UserManager
import android.provider.Settings
import android.util.Log
import io.github.hoerire.free.config.ColorOsSystemSettings
import io.github.hoerire.free.logic.SidebarClientBindGate
import java.util.UUID
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicBoolean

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
