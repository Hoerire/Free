package io.github.hoerire.free.platform.coloros

import io.github.hoerire.free.config.KnownPackages

/**
 * ColorOS 侧边栏目标组件的准入策略（纯逻辑，便于 JVM 单测）。
 *
 * [ColorOsSidebarTarget] 负责读取包/组件信息与 Provider 校验，这里只判断系统包身份、
 * 启用状态、组件权限与进程是否满足绑定前提。
 *
 * ColorOS 15（侧边栏 15.5.x）的 UIService 是 exported=false，ColorOS 17 才是
 * exported=true。模块从 system_server（uid 1000）显式绑定组件，Android 的
 * ActivityManager.checkComponentPermission 对 system/root uid 直接放行非导出组件
 * （canAccessUnexportedComponents），所以不要求 UIService 导出。非导出分支仍必须同时
 * 满足系统应用、OPPO_COMPONENT_SAFE 权限和固定的 :ui 进程，不向任意应用放宽。
 */
internal object ColorOsSidebarTargetPolicy {
    const val PROCESS_NAME = KnownPackages.SIDEBAR + ":ui"
    const val REQUIRED_PERMISSION = "oppo.permission.OPPO_COMPONENT_SAFE"

    data class AppFacts(
        val enabled: Boolean,
        val systemApp: Boolean,
        val suspended: Boolean,
        val flags: Int,
    )

    data class ServiceFacts(
        val enabled: Boolean,
        val exported: Boolean,
        val permission: String?,
        val processName: String?,
    )

    data class Decision(
        val allowed: Boolean,
        val warnCode: String? = null,
        val infoCode: String? = null,
    )

    fun evaluate(app: AppFacts, service: ServiceFacts?): Decision {
        if (!app.systemApp) return Decision(false, "SIDEBAR_NOT_SYSTEM_APP_" + app.flags)
        if (!app.enabled) return Decision(false, "SIDEBAR_APP_DISABLED")
        if (service != null && !service.enabled) return Decision(false, "SIDEBAR_SERVICE_DISABLED")
        if (app.suspended) return Decision(false, "SIDEBAR_SUSPENDED")
        if (service != null && (
                service.permission != REQUIRED_PERMISSION ||
                    service.processName != PROCESS_NAME
            )
        ) {
            return Decision(
                false,
                "SIDEBAR_SERVICE_MISMATCH_" + service.permission + "_" + service.processName,
            )
        }
        if (service != null && !service.exported) {
            // 真实组件：系统应用 + 权限受保护 + 固定进程；记录一次放行，避免把
            // exported=false 误读成侧边栏被禁用。
            return Decision(true, infoCode = "SIDEBAR_SERVICE_UNEXPORTED_ALLOWED")
        }
        return Decision(true)
    }
}
