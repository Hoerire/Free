package io.github.hoerire.free.ui

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.TileService
import io.github.hoerire.free.MainActivity

/**
 * 二级设置页的统一骨架。
 *
 * 顶栏、安全区与列表间距由自研页面骨架统一定义，各页面只提供标题与条目内容，
 * 避免每个页面各自复写一遍内边距计算，改动时只需改这一处。
 */
@Composable
internal fun SettingsPage(
    title: String,
    onBack: () -> Unit,
    showBack: Boolean = true,
    subtitle: String? = null,
    content: LazyListScope.() -> Unit,
) {
    io.github.hoerire.free.ui.component.SettingsPage(
        title = title,
        onBack = onBack,
        showBack = showBack,
        subtitle = subtitle,
        content = content,
    )
}

/**
 * 控制中心里的「Free 设置」磁贴。
 *
 * 隐藏桌面图标时禁用的是唯一带 LAUNCHER 的组件，LSPosed 管理器按桌面入口解析模块设置，
 * 因此会一起消失；这个磁贴不依赖桌面组件，是隐藏状态下稳定的设置入口（用户需自己添加一次）。
 */
class SettingsTileService : TileService() {
    override fun onClick() {
        val intent =
            Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pending =
                PendingIntent.getActivity(
                    this,
                    0,
                    intent,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
            startActivityAndCollapse(pending)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }
}
