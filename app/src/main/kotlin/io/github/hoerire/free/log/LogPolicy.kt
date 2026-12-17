package io.github.hoerire.free.log

/**
 * 本地日志采集的纯逻辑闸门（不依赖 Android，便于单测）。
 *
 * 只有诊断模式开启时才采集、镜像并落盘日志；关闭时任何级别（包括 WARN/ERROR）
 * 都不进本地日志，因为关闭状态下应用内也看不到日志。
 */
internal object LogPolicy {
    /** 当前诊断模式是否应把日志写入本地诊断日志。 */
    fun shouldStore(verboseEnabled: Boolean): Boolean = verboseEnabled

    /**
     * 是否应在设置变更时清空历史日志：只在诊断模式从开启切到关闭这一刻清空。
     * 关闭状态下再次保存/启动不清空（此时本就不会产生本地日志）。
     */
    fun shouldClearHistory(verboseBefore: Boolean, verboseAfter: Boolean): Boolean =
        verboseBefore && !verboseAfter
}
