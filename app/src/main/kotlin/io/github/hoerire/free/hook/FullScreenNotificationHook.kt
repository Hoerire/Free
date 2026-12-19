package io.github.hoerire.free.hook

import android.app.KeyguardManager
import android.app.Notification
import android.content.Context
import io.github.hoerire.free.config.CallNotificationGuard
import io.github.hoerire.free.log.ModuleLog
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import java.util.concurrent.ConcurrentHashMap
import io.github.hoerire.free.runtime.ProcessConfiguration

/**
 * 「全屏通知」拦截（灵动通知 → 全屏通知）。
 *
 * 在 SystemUI 里拦住**全屏来电通知**的拉起，通知本身不动：
 * - 解锁时：所有应用的全屏来电通知都不再弹出全屏界面，一律改用气泡呈现；
 *   点气泡走通知自己的 contentIntent 进入应用。**不受「应用范围」约束**。
 * - 只处理通话类通知（category=call 或 voip 通道），其它全屏通知不碰；
 *   **只接管第三方应用**：系统来电（telecom/dialer/incallui）与系统应用一律放行，
 *   保持系统原样的全屏来电界面。
 * - 锁屏时：**一律放行**，保持系统原样（用户要能直接在锁屏上处理来电）。
 *
 * 不改 AppOp 的原因：`USE_FULL_SCREEN_INTENT` 为常驻状态，无法做到「仅在解锁时限制」；
 * 且应用发现权限被关闭后会自行拉起系统权限页（日志显示微信每次来电均跳转该页面）。
 *
 * 两个入口都挂：
 * 1. AOSP 管线 `LaunchFullScreenIntentProvider#launchFullScreenIntent(NotificationEntry)`；
 * 2. ColorOS 自己的全屏横幅 `FullScreenBannerHelper#showBanner(NotificationEntry)`。
 * 哪个先命中由日志 `FULLSCREEN_BLOCKED_<来源>_<包>` 给出，便于换版本时确认。
 *
 * 只读配置与锁屏状态，不做跨进程调用；任何异常都 PROTECTIVE 兜底，不影响通知本身。
 */
internal class FullScreenNotificationHook(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
    private val context: Context,
) {
    private val logged = ConcurrentHashMap.newKeySet<String>()

    private val keyguard: KeyguardManager? =
        runCatching {
            context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        }.getOrNull()

    fun install(classLoader: ClassLoader) {
        var hooked = 0
        hooked += hookLaunchProvider(classLoader)
        hooked += hookColorOsBanner(classLoader)
        if (hooked > 0) {
            ModuleLog.install("FULLSCREEN_HOOK_INSTALLED_" + hooked)
        } else {
            ModuleLog.warn("FULLSCREEN_HOOK_NO_TARGET")
        }
    }

    private fun hookLaunchProvider(classLoader: ClassLoader): Int {
        val type =
            runCatching {
                classLoader.loadClass("com.android.systemui.statusbar.notification.collection.provider.LaunchFullScreenIntentProvider")
            }.getOrNull() ?: return 0
        val entryClass =
            runCatching {
                classLoader.loadClass("com.android.systemui.statusbar.notification.collection.NotificationEntry")
            }.getOrNull() ?: return 0
        val method =
            runCatching { type.getDeclaredMethod("launchFullScreenIntent", entryClass) }
                .getOrNull() ?: return 0
        method.apply { isAccessible = true }
        return runCatching {
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.fullscreen.launch_provider")
                .intercept { hookCall ->
                    val entry = hookCall.args?.firstOrNull()
                    if (shouldBlock(entry)) {
                        note("launch", entry)
                        null
                    } else {
                        hookCall.proceed()
                    }
                }
            1
        }.getOrElse {
            ModuleLog.warn("FULLSCREEN_HOOK_LAUNCH_FAILED", it)
            0
        }
    }

    private fun hookColorOsBanner(classLoader: ClassLoader): Int {
        val type =
            runCatching {
                classLoader.loadClass("com.oplus.systemui.notification.interruption.fullscreenbanner.FullScreenBannerHelper")
            }.getOrNull() ?: return 0
        val entryClass =
            runCatching {
                classLoader.loadClass("com.android.systemui.statusbar.notification.collection.NotificationEntry")
            }.getOrNull() ?: return 0
        val method =
            runCatching { type.getDeclaredMethod("showBanner", entryClass) }.getOrNull()
                ?: return 0
        method.apply { isAccessible = true }
        return runCatching {
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.fullscreen.oplus_banner")
                .intercept { hookCall ->
                    val entry = hookCall.args?.firstOrNull()
                    if (shouldBlock(entry)) {
                        note("banner", entry)
                        null
                    } else {
                        hookCall.proceed()
                    }
                }
            1
        }.getOrElse {
            ModuleLog.warn("FULLSCREEN_HOOK_BANNER_FAILED", it)
            0
        }
    }

    /**
     * 是否拦截本次全屏拉起。
     *
     * 锁屏 → 放行；系统通话/闹钟/设置 → 放行；其余第三方应用 → 拦。
     */
    private fun shouldBlock(entry: Any?): Boolean {
        if (entry == null) return false
        val snapshot = configuration.snapshot
        // 独立选项：只看模块总开关与「来电通知」，气泡/滚动开关都不影响。
        if (!snapshot.takeoverFullscreenActive) return false
        // 锁屏时保持系统原样：来电须能直接在全屏界面接听。
        if (runCatching { keyguard?.isKeyguardLocked == true }.getOrDefault(false)) return false
        // 只接管第三方应用：系统来电与系统应用保持原样。
        val pkg = packageOf(entry) ?: return false
        if (!CallNotificationGuard.shouldTakeOver(context, pkg)) return false
        // 只拦通话类通知：其它全屏通知（提醒、验证等）保持系统原样。
        val notification = notificationOf(entry) ?: return false
        if (!CallNotificationGuard.isCallNotification(notification)) return false
        return true
    }

    private fun notificationOf(entry: Any?): Notification? {
        val target = entry ?: return null
        val sbn =
            runCatching { target.javaClass.getMethod("getSbn").invoke(target) }.getOrNull()
                ?: runCatching { target.javaClass.getMethod("getSBN").invoke(target) }.getOrNull()
                ?: return null
        return runCatching {
            sbn.javaClass.getMethod("getNotification").invoke(sbn) as? Notification
        }.getOrNull()
    }

    private fun packageOf(entry: Any?): String? {
        val target = entry ?: return null
        val sbn =
            runCatching { target.javaClass.getMethod("getSbn").invoke(target) }.getOrNull()
                ?: runCatching { target.javaClass.getMethod("getSBN").invoke(target) }.getOrNull()
                ?: return null
        return runCatching {
            sbn.javaClass.getMethod("getPackageName").invoke(sbn) as? String
        }.getOrNull()
    }

    private fun note(source: String, entry: Any?) {
        val pkg = packageOf(entry) ?: "?"
        if (logged.add(source + "/" + pkg)) {
            ModuleLog.info("FULLSCREEN_BLOCKED_" + source + "_" + pkg)
        }
    }

}
