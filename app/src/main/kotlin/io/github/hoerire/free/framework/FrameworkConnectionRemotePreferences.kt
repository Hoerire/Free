package io.github.hoerire.free.framework

import android.annotation.SuppressLint
import android.content.SharedPreferences
import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.libxposed.service.XposedService

/**
 * 框架远程偏好的读写。
 *
 * 远端提交失败必须返回给调用方：只吞掉异常会让没写进去的设置在界面上显示为已保存。
 * 框架服务调用抛出的异常一律折成失败结果，由调用方决定降级（读取失败算探测失败，写入失败断开连接）。
 */
internal object FrameworkConnectionRemotePreferences {
    /**
     * 读取整份设置；存量值的类型与设置协议不符时按默认值重写一次。
     *
     * @return 重写也失败时为 null。
     */
    fun readOrRepair(prefs: SharedPreferences): ModuleSettingsSnapshot? =
        try {
            ModuleSettingsSnapshot.readFrom(prefs)
        } catch (_: ClassCastException) {
            val defaults = ModuleSettingsSnapshot()
            if (write(prefs, defaults)) defaults else null
        }

    // KTX 的 edit 只返回 Unit；这里必须把远端 commit 的失败结果传回 UI。
    @SuppressLint("UseKtx")
    fun write(prefs: SharedPreferences, settings: ModuleSettingsSnapshot): Boolean =
        try {
            val editor = prefs.edit()
            settings.writeTo(editor).commit()
        } catch (_: XposedService.ServiceException) {
            false
        } catch (_: UnsupportedOperationException) {
            false
        } catch (_: SecurityException) {
            false
        } catch (_: RuntimeException) {
            false
        }
}
