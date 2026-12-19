package io.github.hoerire.free.logic

import io.github.hoerire.free.config.KnownPackages

/**
 * 设置快照推送目标的选取：静态兜底 + 框架回报的完整作用域 + 当前已加载模块的运行进程。
 *
 * 用户后加的作用域、自由浮窗设置宿主与旧版 MediaProvider 都要覆盖，
 * 否则这些进程改完设置需重启才生效。
 */
internal object FrameworkConnectionPushTargets {
    /** 静态兜底目标；拿不到框架作用域信息时仍覆盖全部已知作用域包。 */
    private val FALLBACK_TARGETS = listOf(
        KnownPackages.ANDROID,
        KnownPackages.LAUNCHER,
        KnownPackages.LAUNCHER3,
        KnownPackages.OPLUS_LAUNCHER,
        KnownPackages.OPLUS_OHOME,
        KnownPackages.SYSTEM_UI,
        KnownPackages.SIDEBAR,
        KnownPackages.ZOOM_SETTINGS,
        KnownPackages.MEDIA_PROVIDER,
        KnownPackages.MEDIA_PROVIDER_LEGACY,
    )

    /** 框架作用域里的伪条目（不是真实包名），不能作为广播目标。 */
    private val PSEUDO_SCOPE_TARGETS = setOf(
        KnownPackages.SYSTEM,
        KnownPackages.SYSTEM_SERVER,
    )

    /**
     * 本次推送要覆盖的包名集合。
     *
     * 静态兜底排在最前，其后依次是模块作用域与运行中的作用域包；重复的包只保留首次出现的位置。
     * 空白条目与伪条目跳过。
     */
    fun select(
        moduleScopes: Set<String>,
        runningScopePackages: Set<String>,
    ): Set<String> =
        linkedSetOf<String>().apply {
            addAll(FALLBACK_TARGETS)
            moduleScopes.forEach { pkg ->
                if (isBroadcastable(pkg)) add(pkg)
            }
            runningScopePackages.forEach { pkg ->
                if (isBroadcastable(pkg)) add(pkg)
            }
        }

    private fun isBroadcastable(packageName: String): Boolean =
        packageName.isNotBlank() && packageName !in PSEUDO_SCOPE_TARGETS
}
