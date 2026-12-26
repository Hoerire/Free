package io.github.hoerire.free.logic.settings

/**
 * 设置快照版本号的取舍规则：把「磁盘兜底重读」与「模块 App 的广播推送」分开判断。
 *
 * - 磁盘兜底重读所用的远程偏好句柄在 hook 进程中可能长期停留在旧值，
 *   任何时间窗都覆盖不了；只要读到的 revision 低于内存快照就一律丢弃，与距上次推送多久无关。
 * - 广播推送来自经 UID 校验的模块 App，是权威整份快照：只过滤保护窗口内迟到的旧广播；
 *   窗口外允许 revision 回退，以兼容模块数据被清空/重装后版本号从 0 重新开始。
 */
internal object SettingsRevisionGuard {

    /** 迟到旧推送的保护窗口：仅用于广播推送的版本回退判断，磁盘兜底重读不看它。 */
    const val STALE_PUSH_GUARD_MS = 120_000L

    /**
     * 磁盘兜底重读是否应丢弃：读到的 revision 低于当前快照就拒绝。
     *
     * 不接收时间参数：即使距上次推送已超过 [STALE_PUSH_GUARD_MS]（例如两分钟、十分钟后），
     * 陈旧偏好句柄读回的旧快照也不能覆盖内存中已推送的新快照。
     */
    fun rejectsDiskRead(nextRevision: Int, currentRevision: Int): Boolean =
        nextRevision < currentRevision

    /**
     * 广播推送是否按迟到旧快照丢弃：仅在最近一次采纳推送后的 [STALE_PUSH_GUARD_MS] 内
     * 拒绝 revision 回退（防止迟到的旧广播把新快照改回去）；
     * 窗口外或尚无推送记录时接受回退（清数据/重装导致 revision 归零重置）。
     */
    fun rejectsPush(
        nextRevision: Int,
        currentRevision: Int,
        lastPushAt: Long,
        now: Long,
    ): Boolean =
        nextRevision < currentRevision &&
            lastPushAt > 0L &&
            now - lastPushAt < STALE_PUSH_GUARD_MS
}
