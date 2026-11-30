package io.github.hoerire.free.framework

/** 已注入进程的快照；与 libxposed 类型解耦，便于单测。 */
internal data class RunningTarget(
    val uid: Int,
    val upToDate: Boolean,
)

/**
 * 「已连接」的判定。
 *
 * 只绑定 LSPosed Service 不算连接：首次启用模块、尚未重启时服务已经可用，
 * 但没有任何进程加载模块代码。只有 system_server（uid 1000）加载了当前版本
 * 模块，核心功能才算真正生效；仅桌面或 SystemUI 更新同样不算。
 */
internal object FrameworkConnectionPolicy {
    fun isModuleActive(targets: List<RunningTarget>): Boolean =
        targets.any { it.upToDate && it.uid == android.os.Process.SYSTEM_UID }
}
