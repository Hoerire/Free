package io.github.hoerire.free.platform.coloros

import android.content.ComponentName
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.config.KnownPackages

/** 这里只校验系统包身份与组件权限；能不能用还要看宿主接口与 DexKit 查询结果。 */
internal object ColorOsSidebarTarget {
    const val PACKAGE_NAME = KnownPackages.SIDEBAR
    const val PROCESS_NAME = ColorOsSidebarTargetPolicy.PROCESS_NAME
    const val SERVICE_CLASS = "com.oplus.smartsidebar.panelview.edgepanel.UIService"
    const val BIND_ACTION = "io.github.hoerire.free.action.BIND_ALL_APPS_V1"
    const val REQUIRED_PERMISSION = ColorOsSidebarTargetPolicy.REQUIRED_PERMISSION
    const val PROVIDER_AUTHORITY = "com.coloros.sidebar"
    const val PREPARE_METHOD = "bindServiceForTransferDock"

    /**
     * 侧边栏应用的 uid；不可用时返回 null。
     *
     * 这里只校验"是不是那个应用、有没有那套权限"，**不再要求
     * 判据 provider.applicationInfo.uid == service.applicationInfo.uid**。
     * 原因：ColorOS 侧边栏可能同时存在系统预装版（/product/app/SmartSideBar）与
     * 更新版（/data/app/...）两条 Package 记录，getServiceInfo 与 resolveContentProvider
     * 会各自命中不同实例，uid 必然对不上，于是整条链路被判成"不可用"，
     * 表现为重启后侧边栏目录失效。
     *
     * 同包名的 Provider 只能由该包声明，去掉 uid 比较不会放宽到"别的应用能冒充"。
     *
     * 组件准入交给 [ColorOsSidebarTargetPolicy]：ColorOS 15 侧边栏 UIService 是
     * exported=false（17 才是 true），但它是系统包、受 OPPO_COMPONENT_SAFE 权限保护且
     * 固定在 :ui 进程；system_server（uid 1000）显式绑定非导出组件会被框架直接放行，
     * 因此不因 exported=false 拒绝。真正绑定失败仍由 [ColorOsSidebarClient] 重试并回退。
     */
    fun supportedUid(context: Context): Int? {
        val manager = context.packageManager
        return try {
            // 新系统上这个重载对已存在的组件也会抛 NameNotFound，而绑定本身是成功的；
            // 取不到组件信息时按包级信息继续校验，否则 uid 为空会让整条请求被跳过。
            val service = runCatching {
                manager.getServiceInfo(
                    ComponentName(PACKAGE_NAME, SERVICE_CLASS),
                    PackageManager.ComponentInfoFlags.of(0),
                )
            }.getOrNull()
            val app = service?.applicationInfo
                ?: manager.getApplicationInfo(PACKAGE_NAME, PackageManager.ApplicationInfoFlags.of(0))
            val provider =
                manager.resolveContentProvider(
                    PROVIDER_AUTHORITY,
                    PackageManager.ComponentInfoFlags.of(0),
                )
            if (provider != null &&
                (
                    provider.packageName != PACKAGE_NAME ||
                        provider.name != "com.coloros.edgepanel.api.SideBarProvider" ||
                        !provider.enabled ||
                        !provider.exported ||
                        provider.readPermission != "com.coloros.sidebar.permission.data" ||
                        provider.writePermission != "com.coloros.sidebar.permission.data"
                )
            ) {
                ModuleLog.warn("SIDEBAR_PROVIDER_REJECT_" + provider.packageName + "_" + provider.name)
                return null
            }
            val systemFlags = ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP
            val decision =
                ColorOsSidebarTargetPolicy.evaluate(
                    app =
                        ColorOsSidebarTargetPolicy.AppFacts(
                            enabled = app.enabled,
                            systemApp = app.flags and systemFlags != 0,
                            suspended = app.flags and ApplicationInfo.FLAG_SUSPENDED != 0,
                            flags = app.flags,
                        ),
                    service =
                        service?.let {
                            ColorOsSidebarTargetPolicy.ServiceFacts(
                                enabled = it.enabled,
                                exported = it.exported,
                                permission = it.permission,
                                processName = it.processName,
                            )
                        },
                )
            if (!decision.allowed) {
                ModuleLog.warn(decision.warnCode ?: "SIDEBAR_TARGET_REJECTED")
                return null
            }
            decision.infoCode?.let { ModuleLog.info(it) }
            app.uid
        } catch (caught: PackageManager.NameNotFoundException) {
            ModuleLog.warn("SIDEBAR_PACKAGE_MISSING", caught)
            null
        } catch (caught: RuntimeException) {
            ModuleLog.warn("SIDEBAR_TARGET_FAILED", caught)
            null
        }
    }
}
