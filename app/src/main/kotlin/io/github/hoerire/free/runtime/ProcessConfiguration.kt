package io.github.hoerire.free.runtime

import android.content.SharedPreferences
import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.log.VerboseLog
import java.util.concurrent.CopyOnWriteArrayList
import io.github.hoerire.free.runtime.ProcessConfiguration

/**
 * Hook 进程内持有的只读配置快照。
 *
 * 读取时任何类型损坏均视为致命：该进程整体失败关闭；宁可不生效，也不按不完整的配置改变行为。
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

    /** reload 与 override 共用的状态锁：过期判定与快照写入必须原子，防止读盘期间推送抬版后旧读数仍被采纳。 */
    private val stateLock = Any()

    /**
     * 记住配置来源并读一次快照。
     *
     * 此处不注册跨进程 OnSharedPreferenceChangeListener：其在 hook 进程中不可靠；
     * 设置变更的实时同步改由模块应用广播 → 接收方 forceReload + override 完成。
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
     * 两个调用点：设置广播接收方（实时同步），以及拦截路径上「开关仍为旧值」时的兜底。
     */
    fun forceReload() {
        val current = source ?: return
        // reload 是远程偏好的隐藏方法，拿不到就当没有缓存；下面的读取仍会走一遍。
        runCatching { current.javaClass.getMethod("reload").invoke(current) }
        reload(current, initial = false)
    }

    /** 接收设置广播里推下来的快照（调用方已校验 UID），省得等目标进程自己重读。 */
    fun override(next: ModuleSettingsSnapshot) {
        synchronized(stateLock) {
            isAvailable = true
            // 广播按设计只推最新快照，但多进程并发写入时旧广播可能后到；与 reload 共用同一过期判定，
            // 保护窗口外接受版本号回退（模块数据被清空/重装后 revision 归零视为重置）。
            if (isStaleRevision(next.revision, snapshot.revision)) {
                ModuleLog.debug(ModuleLog.TAG) {
                    "MODULE_STATE_STALE_PUSH_IGNORED_in" + next.revision +
                        "_mem" + snapshot.revision
                }
                return
            }
            if (next == snapshot) return
            VerboseLog.update(next.verboseLogEnabled)
            snapshot = next
            lastPushAt = android.os.SystemClock.uptimeMillis()
            notifyWatchers(next)
        }
    }

    private fun reload(preferences: SharedPreferences, initial: Boolean) {
        // 读盘不持锁：期间 override 可能抬版；采纳前在锁内对当前快照复检过期，
        // 避免按读盘前的旧 previous 误判不过期、把推送提升过的新值覆盖回旧读数。
        val next = read(preferences)
        synchronized(stateLock) {
            val previous = snapshot
            // 过期读数直接丢弃：兜底重读所用的远程偏好句柄在 hook 进程中可能读不到刚写入的新值，
            // 此时读回的 revision 小于内存中已被广播提升的值。全部采纳会将新快照覆盖回旧值，
            // 表现为「开关关闭数秒后自行打开」。进程启动那次（initial）不设限：磁盘即权威。
            if (!initial && isStaleRevision(next.revision, previous.revision)) {
                ModuleLog.debug(ModuleLog.TAG) {
                    "MODULE_STATE_STALE_IGNORED_disk" + next.revision + "_mem" + previous.revision
                }
                return
            }
            VerboseLog.update(next.verboseLogEnabled)
            snapshot = next
            val changed = next != previous
            // 仅启动那次留痕：此后每次变更都会进入本方法，以 INFO 记录会刷屏。
            // 启动时仅在「未启用」等需要人看的情况下留一行；正常启用由安装汇总那行体现。
            if (initial) {
                if (!next.enabled || !isAvailable) ModuleLog.warn("MODULE_STATE_DISABLED")
            } else if (changed) {
                ModuleLog.debug(ModuleLog.TAG) { "MODULE_STATE_CHANGED_" + (if (next.enabled && isAvailable) "ON" else "OFF") }
            }
            // 启动时无条件回灌一次，让订阅方拿到初始快照。
            if (initial || changed) notifyWatchers(next)
        }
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

    /**
     * 低版本是否按过期读数丢弃：仅在最近一次采纳推送后的保护窗口内拒绝回退；
     * 窗口过期后接受回退，避免模块数据被清空/重装（revision 归零）后进程永久锁在旧值。
     */
    private fun isStaleRevision(nextRevision: Int, currentRevision: Int): Boolean =
        nextRevision < currentRevision &&
            lastPushAt > 0L &&
            android.os.SystemClock.uptimeMillis() - lastPushAt < STALE_READ_GUARD_MS

    private companion object {
        /**
         * 过期读数保护窗口：兜底重读周期最长 15 秒，两分钟窗口足以覆盖；
         * 同时避免在极端情况（如模块数据被清空、版本号从 0 重新开始）下永久锁死进程。
         */
        const val STALE_READ_GUARD_MS = 120_000L

        val CLOSED_DEFAULT = ModuleSettingsSnapshot(
            enabled = false,
            leftCornerEnabled = false,
            rightCornerEnabled = false,
        )
    }
}
