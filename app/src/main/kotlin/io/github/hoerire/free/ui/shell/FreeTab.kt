package io.github.hoerire.free.ui.shell

import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Gesture
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.PictureInPicture
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.ui.graphics.vector.ImageVector
import io.github.hoerire.free.R
import io.github.hoerire.free.ui.AppRoute

/**
 * 底部五个一级标签：首页、手势、小窗、通知、系统。
 *
 * 手势指底角呼出菜单那一条链路：扇形尺寸、微光、效果都在它自己的返回栈里。
 * 「关于」不占标签，它是首页推入的二级页。
 */
internal enum class FreeTab(
    val root: AppRoute,
    @StringRes val labelRes: Int,
    val icon: ImageVector,
) {
    Home(AppRoute.Settings, R.string.tab_home, Icons.Rounded.Home),
    Gesture(AppRoute.RadialSettings, R.string.tab_gesture, Icons.Rounded.Gesture),
    Zoom(AppRoute.ZoomOptions, R.string.tab_zoom, Icons.Rounded.PictureInPicture),
    Notifications(AppRoute.Notifications, R.string.tab_notifications, Icons.Rounded.Notifications),
    Enhance(AppRoute.SystemEnhance, R.string.tab_enhance, Icons.Rounded.Tune),
    ;

    companion object {
        /** 恢复出的序号越界时退回第一个标签，界面不会空掉。 */
        fun of(index: Int): FreeTab = FreeTab.entries.getOrElse(index) { Home }
    }
}
