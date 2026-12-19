package io.github.hoerire.free.hook.launch

import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.runtime.OemReflection
import io.github.hoerire.free.runtime.ProcessConfiguration
import io.github.hoerire.free.logic.ZoomLaunchRules
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.platform.coloros.ColorOsFreeformRuntime

/**
 * 气泡通知点开小窗前的数量让位。
 *
 * 小窗数量已满时，先把最旧的普通小窗退成迷你窗再放行这次启动：迷你窗不占小窗数量额度，
 * 旧窗口得以保留，新窗口也能正常开成小窗。
 *
 * 气泡通知的点击与本判定之间隔一次跨进程调用：系统界面在点开前写一个时间戳，
 * 这里消费它，只在时间窗内生效一次，之后立即清零，不影响其它启动。
 */
internal class ZoomLaunchBubbleDemote(private val configuration: ProcessConfiguration) {
    /** 在系统做小窗数量裁决之前调用，[starter] 为本次启动的 ActivityStarter。 */
    fun demote(starter: Any?) {
        val settings = configuration.snapshot
        if (!settings.enabled || !settings.zoomInteractionActive) return
        val context = systemContext() ?: return
        val openAt = runCatching {
            Settings.Global.getLong(context.contentResolver, ModulePreferences.KEY_BUBBLE_OPEN_AT)
        }.getOrDefault(0L)
        if (!ZoomLaunchRules.isBubbleOpenPending(openAt, SystemClock.elapsedRealtime())) return
        runCatching {
            Settings.Global.putLong(context.contentResolver, ModulePreferences.KEY_BUBBLE_OPEN_AT, 0L)
        }
        val (targetPackage, targetUser) = ZoomLaunchStarterAccess.bubbleTargetIdentity(starter)
        val demoted = ColorOsFreeformRuntime.coordinator
            ?.demoteOldestOrdinaryToMini(targetPackage, targetUser) == true
        ModuleLog.debug(TAG) {
            "BUBBLE_DEMOTE_" + (if (demoted) "OK" else "SKIP") + "_" + targetPackage + "_u" + targetUser
        }
    }

    private fun systemContext(): Context? = OemReflection.systemContext()

    private companion object {
        const val TAG = ModuleLog.TAG
    }
}
