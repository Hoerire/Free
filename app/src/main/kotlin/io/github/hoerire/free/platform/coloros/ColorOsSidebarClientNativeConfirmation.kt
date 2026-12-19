package io.github.hoerire.free.platform.coloros

import android.content.Context
import android.os.Build
import android.provider.Settings
import io.github.hoerire.free.logic.MorePanelNativeAvailability
import io.github.hoerire.free.logic.SidebarClientNativeStamp

/**
 * 原生更多面板「已确认可用」的持久记录。
 *
 * 当前指纹下原生更多面板成功显示过一次即视为可用，之后的触发只走原生通道，不回退内建自绘面板。
 * 确认值写在 Settings.Secure，system_server 重启后仍然有效；读写失败按未确认处理，不影响本次显示。
 * 判定规则在 [MorePanelNativeAvailability]，指纹的组成在 [SidebarClientNativeStamp]，
 * 这里只读取宿主信息与读写设置项。
 */
internal class ColorOsSidebarClientNativeConfirmation(private val context: Context) {
    private val availability =
        MorePanelNativeAvailability(
            load = { readNativeStamp() },
            save = { writeNativeStamp(it) },
        )

    /**
     * 当前指纹下原生更多面板是否成功显示过。
     *
     * 侧边栏应用更新或系统 OTA 改变指纹后，旧确认自动作废并返回 false，重新进入探测阶段。
     */
    fun isConfirmed(): Boolean = availability.isConfirmed(sidebarStamp())

    /** 原生更多面板确认显示：记录当前指纹。 */
    fun confirm() {
        availability.confirm(sidebarStamp())
    }

    /** 当前设备/系统与侧边栏应用的指纹：侧边栏应用更新或系统 OTA 后旧的原生确认自动作废。 */
    private fun sidebarStamp(): String {
        val info =
            runCatching {
                context.packageManager.getPackageInfo(ColorOsSidebarTarget.PACKAGE_NAME, 0)
            }.getOrNull()
        return SidebarClientNativeStamp.compose(
            sdkInt = Build.VERSION.SDK_INT,
            display = Build.DISPLAY,
            versionCode = info?.longVersionCode,
            lastUpdateTime = info?.lastUpdateTime,
        )
    }

    private fun readNativeStamp(): String? =
        runCatching {
            Settings.Secure.getString(context.contentResolver, NATIVE_CONFIRMED_KEY)
        }.getOrNull()

    private fun writeNativeStamp(stamp: String) {
        runCatching {
            Settings.Secure.putString(context.contentResolver, NATIVE_CONFIRMED_KEY, stamp)
        }
    }

    private companion object {
        const val NATIVE_CONFIRMED_KEY = "free_more_panel_native_confirmed_v1"
    }
}
