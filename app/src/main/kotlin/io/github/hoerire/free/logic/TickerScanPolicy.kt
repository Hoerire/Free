package io.github.hoerire.free.logic

/**
 * 状态栏容器尚未定位时的重试规则。
 *
 * 挂钩报来的候选视图是容器的主要来源；定时扫描窗口根视图是挂钩尚未命中时的补充。
 * 扫描次数用完后不再重试：持续扫描会在系统界面进程内长期占用主线程。
 */
internal object TickerScanPolicy {

    /** 两次扫描的间隔（毫秒）。 */
    const val SCAN_INTERVAL_MS = 500L

    /** 最多重试的扫描次数。 */
    const val MAX_SCAN_ATTEMPTS = 60

    /**
     * 一次扫描结束后是否再排一次扫描：仍未定位，并且重试次数没有用完。
     *
     * @param attempts 已经完成的重试次数。
     */
    fun shouldRetry(hostLocated: Boolean, attempts: Int): Boolean =
        !hostLocated && attempts < MAX_SCAN_ATTEMPTS
}
