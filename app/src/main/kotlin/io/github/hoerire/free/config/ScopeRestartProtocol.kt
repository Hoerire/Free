package io.github.hoerire.free.config

/**
 * 「重启所有作用域」的无 root 通信协议。
 *
 * 模块应用 → 各作用域进程（模块当前被 LSPosed 注入的包）：显式广播请求，
 * 进程内由 [io.github.hoerire.free.hook.ScopeRestartHook] 校验发送者 UID 后回执并结束自身进程，
 * 由系统/宿主按原生命周期重新拉起，LSPosed 注入当前安装的新版模块。
 *
 * 系统框架（system_server，作用域条目 system/android）是硬限制：
 * 不安装自重启接收器、不在作用域列表中、不发送任何请求。
 *
 * 系统界面（SystemUI）在模块更新后可能还在运行旧版模块（没有新的 ScopeRestartHook）。
 * 兜底路径：模块应用启动 SystemUI 导出的辅助 Activity（运行在 SystemUI 独立子进程，
 * LSPosed 会在新进程加载当前安装的新版模块）；该进程与 SystemUI 主进程同 UID，
 * 向 SystemUI 自带的 SysuiRestartReceiver 发同 UID 广播，由它结束 SystemUI 主进程；
 * 桌面目标则由辅助进程直接停止桌面包进程（ActivityManager.stopPackageForUser），
 * 由系统自动重新拉起新进程并加载新版模块。全程不碰 system_server。
 */
internal object ScopeRestartProtocol {
    const val MODULE_PACKAGE = KnownPackages.MODULE
    const val SYSTEM_SCOPE = KnownPackages.SYSTEM
    const val ANDROID_PACKAGE = KnownPackages.ANDROID
    const val SYSTEM_UI_PACKAGE = KnownPackages.SYSTEM_UI

    /** 模块应用 → 作用域进程：探测进程内模块是否在线。 */
    const val ACTION_PROBE = "io.github.hoerire.free.action.PROBE_SCOPE"

    /** 模块应用 → 作用域进程：请求结束当前进程。 */
    const val ACTION_RESTART = "io.github.hoerire.free.action.RESTART_SCOPE"

    /** 作用域进程 → 模块应用：探测 / 重启请求的回执。 */
    const val ACTION_ACK = "io.github.hoerire.free.action.SCOPE_ACK"

    const val EXTRA_REQUEST_ID = "scope_request_id"
    const val EXTRA_KIND = "scope_request_kind"
    const val EXTRA_TARGET_PID = "scope_target_pid"
    const val EXTRA_ACCEPTED = "scope_accepted"

    const val KIND_PROBE = "probe"
    const val KIND_RESTART = "restart"

    /** 模块应用 → SystemUI 辅助进程：启动导出的辅助 Activity 并带此标记。 */
    const val ACTION_SYSTEM_UI_HELPER = "io.github.hoerire.free.action.SYSTEM_UI_HELPER"
    const val EXTRA_SYSTEM_UI_HELPER = "io.github.hoerire.free.extra.SYSTEM_UI_HELPER"
    /** 模块应用 → 辅助进程：目标桌面包；存在时走桌面强制重启兜底，而不是重启 SystemUI。 */
    const val EXTRA_HELPER_TARGET_PACKAGE = "io.github.hoerire.free.extra.HELPER_TARGET_PACKAGE"
    /**
     * SystemUI 辅助 Activity 候选（均为 SystemUI 导出、无权限、且在独立子进程中运行）：
     * LSPosed 会在新拉起的子进程里加载当前安装的新版模块，由 SystemUiAuxProcessHook 处理辅助 Intent。
     *
     * 注意：ColorOS 17 的 SystemUI 清单把 com.android.systemui.tuner.TunerActivity 标为
     * android:enabled="false"，运行时又列在 disabledComponents 里，显式启动会直接失败
     * （日志只有启动调用、没有任何辅助进程日志）。因此优先使用系统默认启用且可解析的组件，
     * `:tuner` 的旧入口仅作为最后的兼容候选。
     */
    val SYSTEM_UI_HELPER_ACTIVITIES: List<String> =
        listOf(
            // 普通 Activity（只 setContentView，不会像 DialogActivity 那样在 onCreate 里
            // 单独 addView 一个弹窗窗口），且运行在独立的 :sweetsweetdesserts 子进程。
            "com.android.systemui.DessertCase",
            "com.android.systemui.ForegroundServicesDialog",
            "com.android.systemui.DemoMode",
            "com.android.systemui.tuner.TunerActivity",
        )

    /** SystemUI 自带的同 UID 重启入口（exported=false，仅同 UID 可送达）。 */
    const val ACTION_SYSTEM_UI_RESTART = "com.android.systemui.action.RESTART"
    const val SYSTEM_UI_RESTART_RECEIVER = "com.android.systemui.SysuiRestartReceiver"

    /**
     * SysuiRestartReceiver 会取 data.toString().substring(10) 作为 tag，
     * 取消 SystemUI 自身 id=6 的通知后结束自身进程；这里取一个不会撞到系统通知的 tag。
     */
    const val SYSTEM_UI_RESTART_DATA = "restartui://io.github.hoerire.free"
}
