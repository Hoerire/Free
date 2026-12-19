package io.github.hoerire.free.runtime

import android.content.Context
import android.content.Intent
import android.os.StrictMode

/**
 * 以 file:// 方式拉起外部 App 时绕开 StrictMode 的 FileUriExposedException。
 *
 * 框架对所有 targetSdk >= N 的进程调用 StrictMode.enableDeathOnFileUriExposure()；
 * 因此 startActivity(file://) 会在调用方进程直接抛 FileUriExposedException，
 * SystemUI 与 system_server 相同。该检查只认进程内 VmPolicy（PENALTY_DEATH_ON_FILE_URI_EXPOSURE
 * 位）；故临时以隐藏方法 disableDeathOnFileUriExposure() 清除「检测 + 死刑」两位，
 * 发出 Intent 后立即恢复原策略对象；隐藏 API 不可用时退回公开的 setVmPolicy(空策略)。
 */
internal object FileUriLaunch {
    /** 发送 file:// Intent；被拦截时照常抛出，由调用方决定回退方案。 */
    fun start(context: Context, intent: Intent) {
        val field = policyField()
        val saved = field?.let { runCatching { it.get(null) }.getOrNull() }
        if (!disableDeathOnFileUriExposure()) {
            runCatching { StrictMode.setVmPolicy(StrictMode.VmPolicy.Builder().build()) }
        }
        try {
            context.startActivity(intent)
        } finally {
            if (field != null && saved != null) {
                runCatching { field.set(null, saved) }
            }
        }
    }

    private fun disableDeathOnFileUriExposure(): Boolean =
        runCatching {
            Class.forName("android.os.StrictMode")
                .getDeclaredMethod("disableDeathOnFileUriExposure")
                .apply { isAccessible = true }
                .invoke(null)
        }.isSuccess

    private fun policyField(): java.lang.reflect.Field? =
        runCatching {
            Class.forName("android.os.StrictMode")
                .getDeclaredField("sVmPolicy")
                .apply { isAccessible = true }
        }.getOrNull()
}
