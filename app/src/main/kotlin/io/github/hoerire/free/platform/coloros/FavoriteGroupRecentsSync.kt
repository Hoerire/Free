package io.github.hoerire.free.platform.coloros

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import io.github.hoerire.free.config.ModulePreferences

/**
 * system_server 推送的最近任务包名的接收与保存。
 *
 * 侧边栏进程拿不到 getRecentTasks，由 system_server 经广播推送；每收到一次就请求一次强制重算。
 *
 * @param requestPrepare 请求一次强制重算。
 * @param log 排障日志；受「诊断模式」控制。
 */
internal class FavoriteGroupRecentsSync(
    private val requestPrepare: (Context) -> Unit,
    private val log: (Throwable?, () -> String) -> Unit,
) {
    private fun d(throwable: Throwable? = null, message: () -> String) = log(throwable, message)

    private val reflect = FavoriteGroupPanelReflection

    /** system_server 推来的最近任务包名（含被 UsageStats 漏掉的游戏）。 */
    @Volatile
    private var sidebarRecents: List<String> = emptyList()
    private var recentsReceiverRegistered = false

    /** 最近一次收到的包名；形如 包名 或 包名#userId#activity。 */
    fun recentPackages(): List<String> = sidebarRecents

    /** 侧边栏进程拿不到 getRecentTasks，由 system_server 推送补上。 */
    fun ensureRecentsReceiver(context: Context?) {
        if (recentsReceiverRegistered) return
        val ctx = context ?: reflect.appContext() ?: return
        recentsReceiverRegistered = true
        runCatching {
            ctx.registerReceiver(
                object : BroadcastReceiver() {
                    override fun onReceive(receiverContext: Context?, intent: Intent?) {
                        val packages = intent?.getStringArrayExtra(ModulePreferences.EXTRA_RECENT_PACKAGES) ?: return
                        sidebarRecents = packages.toList()
                        d { "recents sync size=" + packages.size + " " + packages.take(5) }
                        requestPrepare(receiverContext ?: ctx)
                    }
                },
                IntentFilter(ModulePreferences.ACTION_RECENTS_SYNC),
                Context.RECEIVER_EXPORTED,
            )
        }
    }
}
