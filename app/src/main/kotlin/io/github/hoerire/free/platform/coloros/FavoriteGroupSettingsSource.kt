package io.github.hoerire.free.platform.coloros

import io.github.hoerire.free.config.ModuleSettingsSnapshot

/**
 * 模块设置的读取入口：侧边栏进程安装钩子时由 SidebarHookInstaller 注入快照提供者。
 *
 * 读的是同一个 ProcessConfiguration 快照：修改设置后广播会让快照重读，因此不需要重开面板。
 * 未绑定提供者时（应用进程）各项读取返回空。
 */
internal class FavoriteGroupSettingsSource {
    @Volatile
    private var settings: (() -> ModuleSettingsSnapshot)? = null

    /** 绑定设置来源。 */
    fun bind(provider: () -> ModuleSettingsSnapshot) {
        settings = provider
    }

    /** 当前生效的「面板过滤」名单（来自模块设置）。 */
    fun hiddenPackages(): List<String> =
        settings?.invoke()?.panelHiddenPackages ?: emptyList()

    /** 当前设置快照；尚未绑定时为 null。 */
    fun snapshot(): ModuleSettingsSnapshot? = settings?.invoke()
}
