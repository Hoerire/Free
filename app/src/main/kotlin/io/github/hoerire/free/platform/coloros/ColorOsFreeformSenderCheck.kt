package io.github.hoerire.free.platform.coloros

import io.github.hoerire.free.logic.FreeformSenderGate
import android.content.Context
import io.github.hoerire.free.config.KnownPackages
/**
 * 广播发起方校验：system_server 里的入口只接受可信进程发来的动作。
 *
 * 可信发起方为系统进程、模块自身与对应的目标应用（侧边栏进程或 SystemUI）。
 * 判定在 logic/FreeformSenderGate.kt，这里负责解析并缓存目标应用的 uid。
 */
internal class ColorOsFreeformSenderCheck(
    private val context: Context,
) {
    @Volatile
    internal var sidebarUid = -2

    @Volatile
    internal var systemUiUid = -2

    internal fun isSidebarSender(uid: Int): Boolean {
        val trusted =
            FreeformSenderGate.isTrusted(
                uid = uid,
                systemUid = android.os.Process.SYSTEM_UID,
                moduleUid = { moduleUid() },
                cachedTargetUid = sidebarUid,
            )
        if (trusted != null) return trusted
        val resolved =
            try {
                context.packageManager
                    .getApplicationInfo(
                        KnownPackages.SIDEBAR,
                        android.content.pm.PackageManager.ApplicationInfoFlags.of(0),
                    )
                    .uid
            } catch (_: RuntimeException) {
                -1
            }
        sidebarUid = resolved
        return uid == resolved
    }

    /** 侧滑手势的发起方只认 SystemUI、系统进程与模块自身。 */
    internal fun isPredictiveBackSender(uid: Int): Boolean {
        val trusted =
            FreeformSenderGate.isTrusted(
                uid = uid,
                systemUid = android.os.Process.SYSTEM_UID,
                moduleUid = { moduleUid() },
                cachedTargetUid = systemUiUid,
            )
        if (trusted != null) return trusted
        val resolved =
            try {
                context.packageManager
                    .getApplicationInfo(
                        KnownPackages.SYSTEM_UI,
                        android.content.pm.PackageManager.ApplicationInfoFlags.of(0),
                    )
                    .uid
            } catch (_: RuntimeException) {
                -1
            }
        systemUiUid = resolved
        return uid == resolved
    }

    internal fun moduleUid(): Int {
        val manager = context.packageManager
        val flags = android.content.pm.PackageManager.ApplicationInfoFlags.of(0)
        return try {
            manager.getApplicationInfo(SidebarEntryProtocol.MODULE_PACKAGE, flags).uid
        } catch (_: RuntimeException) {
            -1
        }
    }
}
