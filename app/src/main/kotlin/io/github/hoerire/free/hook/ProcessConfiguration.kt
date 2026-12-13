package io.github.hoerire.free.hook

import android.content.SharedPreferences
import android.util.Log
import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.log.VerboseLog
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Hook 进程内持有的只读配置快照。
 *
 * 读取时任何类型损坏都算致命：该进程整体失败关闭，宁可不生效也不要按半份配置乱改行为。
 */
internal class ProcessConfiguration(
    private val log: (priority: Int, code: String, throwable: Throwable?) -> Unit,
) {
    @Volatile
    var snapshot: ModuleSettingsSnapshot = CLOSED_DEFAULT
        private set

    @Volatile
    var isAvailable: Boolean = false
        private set

    private val watchers = CopyOnWriteArrayList<(ModuleSettingsSnapshot) -> Unit>()
    private var source: SharedPreferences? = null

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
        if (next == snapshot) return
        snapshot = next
        notifyWatchers(next)
    }

    private fun reload(preferences: SharedPreferences, initial: Boolean) {
        val previous = snapshot
        val next = read(preferences)
        VerboseLog.update(next.verboseLogEnabled)
        snapshot = next
        val changed = next != previous
        // 只有启动那次留痕：之后每次变更都会进本方法，用 INFO 打会把日志刷屏。
        // 启动时仅在「没启用」这种需要人看的情况下留一行；正常启用由安装汇总那行证明。
        if (initial) {
            if (!next.enabled || !isAvailable) log(Log.WARN, "MODULE_STATE_DISABLED", null)
        } else if (changed) {
            ModuleLog.debug("Free") { "MODULE_STATE_CHANGED_" + (if (next.enabled && isAvailable) "ON" else "OFF") }
        }
        // 启动时无条件回灌一次，让订阅方拿到初始快照。
        if (initial || changed) notifyWatchers(next)
    }

    private fun read(preferences: SharedPreferences): ModuleSettingsSnapshot =
        try {
            ModuleSettingsSnapshot.readFrom(preferences).also { isAvailable = true }
        } catch (failure: ClassCastException) {
            isAvailable = false
            log(Log.ERROR, "MODULE_CONFIG_TYPE_MISMATCH", failure)
            CLOSED_DEFAULT
        } catch (failure: RuntimeException) {
            isAvailable = false
            log(Log.ERROR, "MODULE_CONFIG_READ_FAILED", failure)
            CLOSED_DEFAULT
        }

    private fun notifyWatchers(next: ModuleSettingsSnapshot) {
        watchers.forEach { watcher -> watcher(next) }
    }

    private companion object {
        val CLOSED_DEFAULT = ModuleSettingsSnapshot(
            enabled = false,
            leftCornerEnabled = false,
            rightCornerEnabled = false,
        )
    }
}
