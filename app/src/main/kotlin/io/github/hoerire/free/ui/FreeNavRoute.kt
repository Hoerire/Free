package io.github.hoerire.free.ui

/**
 * 应用内的页面路由标识。
 *
 * 每个路由带一个稳定的 [key]：返回栈保存和页面状态都用它，不依赖类名——
 * R8 会把结构相同的路由类合并成同一个类，`javaClass` 不再唯一。
 */
internal sealed interface AppRoute {
    /** 稳定标识：新增路由时必须唯一；改动会导致进程重建时旧的返回栈失效。 */
    val key: String

    object Settings : AppRoute { override val key = "settings" }

    object PinnedApps : AppRoute { override val key = "pinned_apps" }

    object Blacklist : AppRoute { override val key = "blacklist" }

    object BlacklistPicker : AppRoute { override val key = "blacklist_picker" }

    object ZoomOptions : AppRoute { override val key = "zoom_options" }

    object ZoomLaunchScenes : AppRoute { override val key = "zoom_launch_scenes" }

    /** 「灵动小窗」的排除列表：指定场景下这些应用保持系统原有打开方式，不被改写。 */
    object ZoomSceneExcluded : AppRoute { override val key = "zoom_scene_excluded" }

    object PanelHidden : AppRoute { override val key = "panel_hidden" }
    object PanelHiddenPicker : AppRoute { override val key = "panel_hidden_picker" }

    /** 滚动通知的「过滤列表」：名单内应用的通知不进滚动通知。 */
    object StatusScrollFilter : AppRoute { override val key = "status_scroll_filter" }
    object StatusScrollFilterPicker : AppRoute { override val key = "status_scroll_filter_picker" }

    /** 「自动贴边」名单：名单内的应用回到后台时自动收成贴边浮标。 */
    object AutoDock : AppRoute { override val key = "auto_dock" }
    object AutoDockPicker : AppRoute { override val key = "auto_dock_picker" }

    /** 「内容拖拽」名单：名单里的应用补通用拖拽白名单。 */
    object DragUnlock : AppRoute { override val key = "drag_unlock" }
    object DragUnlockPicker : AppRoute { override val key = "drag_unlock_picker" }

    object ZoomExcluded : AppRoute { override val key = "zoom_excluded" }

    object ZoomExcludedPicker : AppRoute { override val key = "zoom_excluded_picker" }

    object RadialSettings : AppRoute { override val key = "radial_settings" }

    /** 「流光特效」参数页：由「选中特效」页进入。 */
    object RadialShimmer : AppRoute { override val key = "radial_shimmer" }

    /** 「外观细节」页：命中范围 / 图标大小 / 菜单大小 / 背景遮罩。 */
    object RadialSize : AppRoute { override val key = "radial_size" }

    /** 「选中特效」二级页：光圈 / 流光特效 / 选中放大，流光特效的参数页再往里一层。 */
    object RadialEffect : AppRoute { override val key = "radial_effect" }

    /** 「手势交互」二级页：快速上滑 / 长按静音 / 关闭方式。 */
    object ZoomGesture : AppRoute { override val key = "zoom_gesture" }

    /** 「系统相关」标签根页：横条沉浸 / 内容拖拽 / 手势相关 / 更多面板 / 贴边浮标。 */
    object SystemEnhance : AppRoute { override val key = "system_enhance" }

    /** 「灵动通知」标签根页：气泡通知与滚动通知两个入口（滚动通知还带一层二级页）。 */
    object Notifications : AppRoute { override val key = "notifications" }

    object About : AppRoute { override val key = "about" }

    /** 关于页里的「开源许可」：展示随 APK 分发的许可文本。 */
    object Licenses : AppRoute { override val key = "licenses" }

    /** 关于页里的「更新记录」：已发布版本的变更。 */
    object Changelog : AppRoute { override val key = "changelog" }

}
