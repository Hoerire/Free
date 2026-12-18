package io.github.hoerire.free.hook

import android.content.SharedPreferences
import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.log.VerboseLog
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Hook 进程内持有的只读配置快照。
 *
 * 读取时任何类型损坏都算致命：该进程整体失败关闭，宁可不生效也不要按半份配置乱改行为。
 */
internal class ProcessConfiguration {
    @Volatile
    var snapshot: ModuleSettingsSnapshot = CLOSED_DEFAULT
        private set

    @Volatile
    var isAvailable: Boolean = false
        private set

    private val watchers = CopyOnWriteArrayList<(ModuleSettingsSnapshot) -> Unit>()
    private var source: SharedPreferences? = null

    /** 最近一次收到推送的时刻：过期读数保护只在推过之后的一小段时间内生效。 */
    @Volatile
    private var lastPushAt = 0L

    /**
     * 记住配置来源并读一次快照。
     *
     * 这里不注册跨进程的 OnSharedPreferenceChangeListener：它在 hook 进程里并不可靠，
     * 设置变化的实时同步改由模块应用广播 → 接收方 forceReload + override 完成。
     */
    fun start(remotePreferences: SharedPreferences) {
        source = remotePreferences
        reload(remotePreferences, initial = true)
    }

    fun observe(listener: (ModuleSettingsSnapshot) -> Unit) {
        watchers += listener
        listener(snapshot)
    }

    fun removeObserver(listener: (ModuleSettingsSnapshot) -> Unit) {
        watchers -= listener
    }

    /**
     * 强制重读一次磁盘配置。
     *
     * 两个调用点：设置广播的接收方（实时同步），以及拦截路径上"开关看起来还是旧值"时的兜底。
     */
    fun forceReload() {
        val current = source ?: return
        // reload 是远程偏好的隐藏方法，拿不到就当没有缓存；下面的读取仍会走一遍。
        runCatching { current.javaClass.getMethod("reload").invoke(current) }
        reload(current, initial = false)
    }

    /** 接收设置广播里推下来的快照（调用方已校验 UID），省得等目标进程自己重读。 */
    fun override(next: ModuleSettingsSnapshot) {
        isAvailable = true
        VerboseLog.update(next.verboseLogEnabled)
        // 广播按理只会推最新快照，但多进程并发写入时旧广播可能后到；先按版本号挡一道。
        if (next.revision < snapshot.revision) {
            ModuleLog.debug(ModuleLog.TAG) {
                "MODULE_STATE_STALE_PUSH_IGNORED_in" + next.revision +
                    "_mem" + snapshot.revision
            }
            return
        }
        if (next == snapshot) return
        snapshot = next
        lastPushAt = android.os.SystemClock.uptimeMillis()
        notifyWatchers(next)
    }

    private fun reload(preferences: SharedPreferences, initial: Boolean) {
        val previous = snapshot
        val next = read(preferences)
        // 过期读数直接丢弃：兜底重读用的远程偏好句柄在 hook 进程里可能读不到刚写入的新值，
        // 这时读回来的 revision 比内存里已被广播推高的更小。照单全收会把新快照覆盖回旧值，
        // 表现为「开关关掉几秒后自己又打开」。进程启动那次（initial）不设限：磁盘即权威。
        if (!initial && next.revision < previous.revision &&
            android.os.SystemClock.uptimeMillis() - lastPushAt < STALE_READ_GUARD_MS
        ) {
            ModuleLog.debug(ModuleLog.TAG) {
                "MODULE_STATE_STALE_IGNORED_disk" + next.revision + "_mem" + previous.revision
            }
            return
        }
        VerboseLog.update(next.verboseLogEnabled)
        snapshot = next
        val changed = next != previous
        // 只有启动那次留痕：之后每次变更都会进本方法，用 INFO 打会把日志刷屏。
        // 启动时仅在「没启用」这种需要人看的情况下留一行；正常启用由安装汇总那行证明。
        if (initial) {
            if (!next.enabled || !isAvailable) ModuleLog.warn("MODULE_STATE_DISABLED")
        } else if (changed) {
            ModuleLog.debug(ModuleLog.TAG) { "MODULE_STATE_CHANGED_" + (if (next.enabled && isAvailable) "ON" else "OFF") }
        }
        // 启动时无条件回灌一次，让订阅方拿到初始快照。
        if (initial || changed) notifyWatchers(next)
    }

    private fun read(preferences: SharedPreferences): ModuleSettingsSnapshot =
        try {
            ModuleSettingsSnapshot.readFrom(preferences).also { isAvailable = true }
        } catch (failure: ClassCastException) {
            isAvailable = false
            ModuleLog.warn("MODULE_CONFIG_TYPE_MISMATCH", failure)
            CLOSED_DEFAULT
        } catch (failure: RuntimeException) {
            isAvailable = false
            ModuleLog.warn("MODULE_CONFIG_READ_FAILED", failure)
            CLOSED_DEFAULT
        }

    private fun notifyWatchers(next: ModuleSettingsSnapshot) {
        watchers.forEach { watcher -> watcher(next) }
    }

    private companion object {
        /**
         * 过期读数保护窗口：兜底重读的周期最长 15 秒，窗口取两分钟足够覆盖，
         * 又不会在极端情况（例如模块数据被清空、版本号从 0 重来）下把进程永久锁死。
         */
        const val STALE_READ_GUARD_MS = 120_000L

        val CLOSED_DEFAULT = ModuleSettingsSnapshot(
            enabled = false,
            leftCornerEnabled = false,
            rightCornerEnabled = false,
        )
    }
}
