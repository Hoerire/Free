package io.github.hoerire.free.ui.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshots.SnapshotStateList
import io.github.hoerire.free.ui.AppRoute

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
