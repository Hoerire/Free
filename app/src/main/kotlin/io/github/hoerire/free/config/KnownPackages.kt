package io.github.hoerire.free.config

/**
 * 模块跨进程识别用到的固定包名（单一来源）。
 *
 * 这些包名同时用于广播协议、Hook 作用域判定、日志镜像白名单、框架快照推送与厂商接口调用；
 * 集中登记后，适配新机型或核对作用域时只需要看这一处。
 */
internal object KnownPackages {
    /** 模块自身。 */
    const val MODULE = "io.github.hoerire.free"

    /** 系统框架、SystemUI 与系统伪作用域。 */
    const val ANDROID = "android"
    const val SYSTEM = "system"
    const val SYSTEM_SERVER = "system_server"
    const val SYSTEM_UI = "com.android.systemui"

    /** ColorOS 侧边栏与自由浮窗设置宿主。 */
    const val SIDEBAR = "com.coloros.smartsidebar"
    const val ZOOM_SETTINGS = "com.oplus.pscanvas"

    /** 媒体存储（FUSE 守护进程所在进程，拥有 Android/data 私有目录访问权限）。 */
    const val MEDIA_PROVIDER = "com.android.providers.media.module"
    const val MEDIA_PROVIDER_LEGACY = "com.android.providers.media"

    /** 桌面（ColorOS / AOSP / 一加等常见包名）。 */
    const val LAUNCHER = "com.android.launcher"
    const val LAUNCHER3 = "com.android.launcher3"
    const val OPLUS_LAUNCHER = "com.oplus.launcher"
    const val OPLUS_OHOME = "com.oplus.ohome"

    /** 各调用点既有口径的桌面包集合（不合并，避免改变各流程的识别范围）。 */
    val LAUNCHERS_COLOROS: Set<String> = setOf(LAUNCHER, OPLUS_LAUNCHER)
    val LAUNCHERS_COLOROS3: Set<String> = setOf(LAUNCHER, LAUNCHER3, OPLUS_LAUNCHER)
    val LAUNCHERS_OHOME: Set<String> = setOf(LAUNCHER, OPLUS_OHOME)
}
