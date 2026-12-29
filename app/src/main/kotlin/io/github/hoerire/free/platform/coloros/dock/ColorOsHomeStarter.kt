package io.github.hoerire.free.platform.coloros.dock

import android.app.ActivityManager
import android.app.KeyguardManager
import android.os.PowerManager
import android.content.Intent
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.runtime.OemReflection

/**
 * 回到桌面（Home）的系统入口：轻击横条选「贴边浮标」时先走这里，
 * 让当前应用以系统回桌面动画退场，转场结束后再由贴边收窗执行器收成贴边浮标。
 *
 * 优先走系统自身按键 Home 使用的 `ActivityTaskManagerInternal.startHomeActivity(userId, reason)`
 * （经 LocalServices 取 system_server 内的实现），保持与用户按 Home/上滑回桌面相同的动画与状态；
 * 该入口不可用时退回系统上下文启动 HOME Intent（同样带 NEW_TASK）。
 *
 * 只做宿主调用，不做业务判断；结果由调用方记录日志并决定是否继续等待/放弃。
 */
internal object ColorOsHomeStarter {
    /** 发起回桌面；返回是否已被系统接受。 */
    fun startHome(reason: String): Boolean {
        homeBlockReason()?.let { block ->
            ModuleLog.infoRepeatable("GESTURE_BAR_TAP_HOME_SKIP_" + block)
            return false
        }
        val userId = currentUserId()
        if (startViaTaskManagerInternal(userId, reason)) {
            ModuleLog.infoRepeatable("GESTURE_BAR_TAP_HOME_OK_ATMS")
            return true
        }
        if (startViaHomeIntent()) {
            ModuleLog.infoRepeatable("GESTURE_BAR_TAP_HOME_OK_INTENT")
            return true
        }
        ModuleLog.warn("GESTURE_BAR_TAP_HOME_FAILED", null)
        return false
    }

    /**
     * 延迟回桌面真正执行前的二次门禁：锁屏/息屏或输入法可见/激活时不再回桌面，
     * 避免轻击 120ms 延迟期间用户开始打字仍被拉回桌面。
     */
    private fun homeBlockReason(): String? {
        val context = OemReflection.systemContext() ?: return null
        val locked =
            runCatching {
                val keyguard = context.getSystemService(KeyguardManager::class.java)
                val power = context.getSystemService(PowerManager::class.java)
                keyguard?.isKeyguardLocked == true || power?.isInteractive == false
            }.getOrDefault(false)
        if (locked) return "LOCKED"
        if (DockInputPolicy.isImeBlocking()) return "IME"
        return null
    }

    /** 当前用户：ActivityManager.getCurrentUser() 取不到时按主用户 0。 */
    private fun currentUserId(): Int =
        runCatching {
            ActivityManager::class.java.getMethod("getCurrentUser").invoke(null) as? Int
        }.getOrNull() ?: 0

    /** 系统按键 Home 同一条路径：ActivityTaskManagerInternal.startHomeActivity(int, String)。 */
    private fun startViaTaskManagerInternal(userId: Int, reason: String): Boolean =
        runCatching {
            val internalClass =
                Class.forName("com.android.server.wm.ActivityTaskManagerInternal")
            val localServices = Class.forName("com.android.server.LocalServices")
            val service =
                localServices.getMethod("getService", Class::class.java)
                    .invoke(null, internalClass) ?: return@runCatching false
            val method =
                OemReflection.findMethod(
                    service.javaClass,
                    "startHomeActivity",
                    Int::class.javaPrimitiveType!!,
                    String::class.java,
                ) ?: return@runCatching false
            val result = method.invoke(service, userId, reason)
            // 当前 ColorOS 的 startHomeActivity(int, String) 返回 boolean；兼容 void 实现：无异常即成功。
            if (method.returnType == Void.TYPE) true else result as? Boolean ?: false
        }.getOrDefault(false)

    /** 兜底：系统上下文启动 HOME Intent；启动失败返回 false。 */
    private fun startViaHomeIntent(): Boolean =
        runCatching {
            val context = OemReflection.systemContext() ?: return@runCatching false
            val intent =
                Intent(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_HOME)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            true
        }.getOrDefault(false)
}
