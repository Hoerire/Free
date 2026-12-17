package io.github.hoerire.free.logic

/**
 * 「更多」面板原生通道已确认可用的持久状态。
 *
 * 一旦原生面板在用户设备上成功显示过一次，后续触发就只走原生通道；冷启动/进程重建
 * 造成的瞬时失败通过有限重试吸收，重试耗尽也不再回退内建自绘面板，避免原生与自绘
 * 来回切换。状态带「设备/系统 + 侧栏应用版本与更新时间」指纹：
 * - 侧栏应用更新或系统 OTA（指纹变化）后旧确认自动作废，重新探测一次；
 * - 从未成功过时仍允许首次兜底自绘面板作为旧版/不可用环境的兼容保障。
 *
 * 持久化读写由调用方注入，方便在 JVM 单测里验证跨实例（近似跨进程/重启）行为。
 */
internal class MorePanelNativeAvailability(
    private val load: () -> String?,
    private val save: (String) -> Unit,
) {
    /** 当前指纹是否已确认原生可用；指纹变化会清掉旧确认并返回 false 以便重新探测。 */
    fun isConfirmed(stamp: String): Boolean {
        val stored = runCatching { load() }.getOrNull().orEmpty()
        if (stored.isEmpty()) return false
        if (stored == stamp) return true
        runCatching { save("") }
        return false
    }

    /** 原生面板成功显示：记录当前指纹。 */
    fun confirm(stamp: String) {
        if (stamp.isEmpty()) return
        runCatching { save(stamp) }
    }

    fun reset() {
        runCatching { save("") }
    }
}
