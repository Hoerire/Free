package io.github.hoerire.free.ui.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshots.SnapshotStateList
import io.github.hoerire.free.ui.AppRoute
import androidx.annotation.StringRes
import io.github.hoerire.free.R
import io.github.hoerire.free.theme.FreeIconSpec
import io.github.hoerire.free.ui.component.FreeIcons
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.key
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.ui.Modifier

/**
 * 一条标签的返回栈：栈底固定是 [root]，永不弹出。
 *
 * 保存形式是路由 key 列表（listSaver）——不用类名：R8 会合并结构相同的
 * 路由类，`javaClass` 不再唯一。恢复时补回根页，异常数据也不会让标签栈空掉。
 *
 * 保存键由根路由 key 拼成显式键，不随调用点的源码位置变化：界面文件拆分或宿主改写后，
 * 返回栈不再因为位置键改变而重置。键带下划线前缀，不与自动生成的位置键（三十六进制）重名；
 * 各标签根页 key 互不相同，因此在同一个保存域内也不会互相冲突。显式键只对之后保存的状态生效，
 * 更早版本按位置键保存的栈无法恢复。
 */
@Composable
internal fun rememberFreeRouteStack(root: AppRoute): SnapshotStateList<AppRoute> =
    rememberSaveable(key = "route_stack_" + root.key, saver = freeRouteStackSaver(root)) {
        mutableStateListOf(root)
    }

private fun freeRouteStackSaver(root: AppRoute) =
    listSaver<SnapshotStateList<AppRoute>, String>(
        save = { stack -> stack.map { route -> route.key } },
        restore = { names ->
            val saved = names.mapNotNull(::routeOfKey)
            // 根页必须在栈底：缺失时补回，重复的只保留第一项。
            val normalized =
                (if (saved.firstOrNull() == root) saved else listOf(root) + saved)
                    .filterIndexed { index, route -> index == 0 || route != root }
            mutableStateListOf(*normalized.toTypedArray())
        },
    )

/** key 映射回路由对象；新增路由必须在这里登记，否则该路由恢复后会被丢掉。 */
private fun routeOfKey(key: String): AppRoute? =
    when (key) {
        AppRoute.Settings.key -> AppRoute.Settings
        AppRoute.PinnedApps.key -> AppRoute.PinnedApps
        AppRoute.Blacklist.key -> AppRoute.Blacklist
        AppRoute.BlacklistPicker.key -> AppRoute.BlacklistPicker
        AppRoute.ZoomOptions.key -> AppRoute.ZoomOptions
        AppRoute.ZoomLaunchScenes.key -> AppRoute.ZoomLaunchScenes
        AppRoute.ZoomSceneExcluded.key -> AppRoute.ZoomSceneExcluded
        AppRoute.PanelHidden.key -> AppRoute.PanelHidden
        AppRoute.PanelHiddenPicker.key -> AppRoute.PanelHiddenPicker
        AppRoute.StatusScrollFilter.key -> AppRoute.StatusScrollFilter
        AppRoute.StatusScrollFilterPicker.key -> AppRoute.StatusScrollFilterPicker
        AppRoute.AutoDock.key -> AppRoute.AutoDock
        AppRoute.AutoDockPicker.key -> AppRoute.AutoDockPicker
        AppRoute.DragUnlock.key -> AppRoute.DragUnlock
        AppRoute.DragUnlockPicker.key -> AppRoute.DragUnlockPicker
        AppRoute.ZoomExcluded.key -> AppRoute.ZoomExcluded
        AppRoute.ZoomExcludedPicker.key -> AppRoute.ZoomExcludedPicker
        AppRoute.RadialSettings.key -> AppRoute.RadialSettings
        AppRoute.RadialShimmer.key -> AppRoute.RadialShimmer
        AppRoute.RadialSize.key -> AppRoute.RadialSize
        AppRoute.RadialEffect.key -> AppRoute.RadialEffect
        AppRoute.ZoomGesture.key -> AppRoute.ZoomGesture
        AppRoute.SystemEnhance.key -> AppRoute.SystemEnhance
        AppRoute.Notifications.key -> AppRoute.Notifications
        AppRoute.About.key -> AppRoute.About
        AppRoute.Licenses.key -> AppRoute.Licenses
        AppRoute.Changelog.key -> AppRoute.Changelog
        else -> null
    }

/**
 * 底部五个一级标签：首页、手势、小窗、通知、系统。
 *
 * 手势指底角呼出菜单那一条链路：扇形尺寸、微光、效果都在它自己的返回栈里。
 * 「关于」不占标签，它是首页推入的二级页。
 */
internal enum class FreeTab(
    val root: AppRoute,
    @StringRes val labelRes: Int,
    val icon: FreeIconSpec,
) {
    Home(AppRoute.Settings, R.string.tab_home, FreeIcons.Home),
    Gesture(AppRoute.RadialSettings, R.string.tab_gesture, FreeIcons.Gesture),
    Zoom(AppRoute.ZoomOptions, R.string.tab_zoom, FreeIcons.PictureInPicture),
    Notifications(AppRoute.Notifications, R.string.tab_notifications, FreeIcons.Notifications),
    Enhance(AppRoute.SystemEnhance, R.string.tab_enhance, FreeIcons.Tune),
    ;

    companion object {
        /** 恢复出的序号越界时退回第一个标签，界面不会空掉。 */
        fun of(index: Int): FreeTab = FreeTab.entries.getOrElse(index) { Home }
    }
}

/**
 * 标签页内容容器：只负责按标签保存/恢复可保存状态（滚动位置等）并承载页面内容。
 *
 * 切换标签的视觉过渡**不在这里做**：
 * 每次进入组合都把整页 alpha 从 0 淡入到 1 并叠在 pager 的横向滑动上，
 * 会表现为「整页替换后再淡入」；跟手拖动时新页也先是透明的，衔接不连续。
 * 所以只由外层 pager 做纯横向滑动（见 FreeNavHost），不叠加缩放/透明度，
 * 相邻页边缘始终贴合，不会露出页间竖缝；页面一进入视口就是完整内容并随手势实时位移。
 *
 * [states] 由外壳（FreeNavHost）持有并传入：pager 把远处页面移出组合后，
 * 页面里 rememberSaveable 的滚动位置仍保存在这个 holder 里，切回来能原样恢复。
 */
@Composable
internal fun FreeTabContent(
    tab: FreeTab,
    states: SaveableStateHolder,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Box(modifier = modifier) {
        key(tab) {
            states.SaveableStateProvider(tab.name) {
                content()
            }
        }
    }
}
