package io.github.hoerire.free.bubble

import android.app.ActivityManager
import android.app.KeyguardManager
import android.content.Context
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import io.github.hoerire.free.config.ColorOsSystemSettings

/**
 * 显示环境的统一判定：前台应用、锁屏、息屏、游戏模式。
 *
 * 气泡、状态栏滚动与即时建议共用同一份结论，避免各写一套。
 * 结论做短缓存：通知密集到达时不必每条都过一次 binder。建议路径的锁屏判定例外，
 * 必须实时（见 [isLockedNow]）：200ms 的缓存会丢弃刚解锁那一刻到达的建议。
 *
 * 「前台应用」是**包名 + 用户**：分身应用跑在另一个 Android 用户下，包名与主应用相同，
 * 只比包名会把「主应用在前台」误当成「分身也在前台」，于是分身通知被错误豁免。
 *
 * 缓存字段统一在 [cacheLock] 下读写：横幅裁决在通知线程调用，协调器在主线程调用，
 * 无同步的「时刻 + 值」两字段会出现撕裂读（旧时刻配新值或反之）。
 */
internal class BubbleEnvironmentGate(context: Context) {
    private val appContext = context.applicationContext ?: context

    /** 前台应用：包名可能取不到，userId 取不到时按主用户（0）处理。 */
    data class ForegroundApp(val packageName: String?, val userId: Int)

    private val cacheLock = Any()
    private var foregroundAt = 0L
    private var foreground = ForegroundApp(null, 0)

    private var gameAt = 0L
    private var game: Boolean = false

    private var lockedAt = 0L
    private var locked: Boolean = false

    /**
     * 即时建议的抑制判定：仅「锁屏与息屏」「游戏」两项生效。
     *
     * 建议不是某个应用的通知（来源常为系统自身，如常亮、文件保存），
     * 按包名比对前台会误拦，故不参与「当前应用」免打扰。
     */
    fun suggestionSuppressionReason(settings: BubbleSettings): String? {
        // 锁屏取实时值：200ms 缓存会将刚解锁时到达的建议误判为锁屏状态并整条丢弃。
        if (settings.skipLocked && (isLockedNow() || !isScreenInteractive())) return "LOCKED"
        if (settings.skipGame && isGameMode()) return "GAME"
        return null
    }

    /** 该包此刻是否应当被抑制；返回原因码，null 表示可以显示。 */
    fun suppressionReason(packageName: String, userId: Int, settings: BubbleSettings): String? {
        if (settings.skipLocked && (isLocked() || !isScreenInteractive())) return "LOCKED"
        if (settings.skipGame && isGameMode()) return "GAME"
        if (settings.skipForeground && matchesForeground(foreground(), packageName, userId)) {
            return "FOREGROUND"
        }
        return null
    }

    fun foreground(): ForegroundApp = synchronized(cacheLock) {
        val now = SystemClock.elapsedRealtime()
        if (now - foregroundAt < FOREGROUND_TTL_MS) return foreground
        foregroundAt = now
        foreground = readForeground()
        foreground
    }

    fun foregroundPackage(): String? = foreground().packageName

    private fun readForeground(): ForegroundApp =
        runCatching {
            val manager = appContext.getSystemService(ActivityManager::class.java)
                ?: return ForegroundApp(null, 0)
            val task = manager.getRunningTasks(1).firstOrNull()
                ?: return ForegroundApp(null, 0)
            val packageName = task.topActivity?.packageName
            // TaskInfo.userId 在 SDK 里是隐藏字段，运行时存在；取不到按主用户处理。
            val userId =
                runCatching {
                    task.javaClass.getField("userId").getInt(task)
                }.getOrDefault(0)
            ForegroundApp(packageName, userId)
        }.getOrDefault(ForegroundApp(null, 0))

    /**
     * 游戏模式：只认系统开关——ColorOS 在游戏空间/游戏模式下把 `debug_gamemode_value` 置 1。
     *
     * 不按「前台应用的 appCategory 是 game」兜底：用户要的「游戏免打扰」指的是系统
     * 游戏模式开关，前台恰好是个游戏应用并不代表开了游戏模式，按分类兜底会把这类
     * 前台下的建议整批拦掉。
     */
    fun isGameMode(): Boolean = synchronized(cacheLock) {
        val now = SystemClock.elapsedRealtime()
        if (now - gameAt < GAME_TTL_MS) return game
        gameAt = now
        game = readGameMode()
        game
    }

    /** 游戏模式开关变化时清掉缓存，下一次判定立刻读到新值。 */
    fun invalidateGameCache() {
        synchronized(cacheLock) { gameAt = 0L }
    }

    private fun readGameMode(): Boolean =
        runCatching {
            Settings.Global.getInt(appContext.contentResolver, GAME_MODE_KEY, 0) == 1
        }.getOrDefault(false)

    fun isLocked(): Boolean = synchronized(cacheLock) {
        val now = SystemClock.elapsedRealtime()
        if (now - lockedAt < LOCKED_TTL_MS) return locked
        lockedAt = now
        locked = readLocked()
        locked
    }

    /**
     * 实时锁屏状态：跳过 [LOCKED_TTL_MS] 缓存，每次询问 KeyguardManager。
     *
     * 供建议路径使用：建议可能恰好落在解锁那一刻，缓存会把屏幕仍算作锁定，整条建议被
     * 静默丢弃。读到的新值同时回写缓存，随后的 [isLocked] 不会读到旧值。
     */
    fun isLockedNow(): Boolean = synchronized(cacheLock) {
        lockedAt = SystemClock.elapsedRealtime()
        locked = readLocked()
        locked
    }

    private fun readLocked(): Boolean =
        runCatching {
            appContext.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true
        }.getOrDefault(false)

    fun isScreenInteractive(): Boolean =
        runCatching {
            appContext.getSystemService(PowerManager::class.java)?.isInteractive ?: true
        }.getOrDefault(true)

    companion object {
        /**
         * 前台应用是否就是这条通知的来源。
         *
         * 包名相同还不够：主应用与分身包名一致、用户不同，只看包名会把分身的通知
         * 在主应用前台时错误豁免，反之亦然。
         */
        fun matchesForeground(fg: ForegroundApp, packageName: String, userId: Int): Boolean =
            fg.packageName == packageName && fg.userId == userId

        /** 供监听方使用：游戏模式开关的 `Settings.Global` URI。 */
        fun gameModeUri(context: Context): android.net.Uri =
            Settings.Global.getUriFor(GAME_MODE_KEY)

        private const val FOREGROUND_TTL_MS = 500L
        private const val GAME_TTL_MS = 1_000L
        private const val LOCKED_TTL_MS = 200L

        /** ColorOS 游戏模式开关；游戏空间内为 1。 */
        private const val GAME_MODE_KEY = ColorOsSystemSettings.GAME_MODE
    }
}
