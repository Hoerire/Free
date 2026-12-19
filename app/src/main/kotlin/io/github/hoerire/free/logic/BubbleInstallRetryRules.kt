package io.github.hoerire.free.logic

/**
 * 气泡通知安装（通知管线与「接管横幅」）的瞬时失败重试规则。
 *
 * 插件类加载器可能晚于 Application.onCreate 就绪，类加载的瞬时失败若不重试，通知管线或
 * 通知横幅接管会静默缺失到进程重启。每次失败按固定间隔重试，最多重试 [MAX_RETRIES] 次；
 * 命中数大于 0 即视为安装成功（含部分成功），不再重试，避免对已挂方法重复挂钩。
 */
internal object BubbleInstallRetryRules {
    /** 安装失败后的重试间隔（毫秒）。 */
    const val RETRY_DELAY_MS = 800L

    /** 最大重试次数；初次安装不计。 */
    const val MAX_RETRIES = 5

    enum class Action { INSTALLED, RETRY, GIVE_UP }

    /** 一次安装尝试之后的下一步。 */
    data class Step(
        val action: Action,
        /** 本步之后累计已安排的重试次数。 */
        val retries: Int,
        /** 下一步重试前的等待时长（毫秒）；仅 [Action.RETRY] 非 0。 */
        val delayMs: Long = 0L,
    )

    /**
     * 根据本次安装命中数 [hookCount] 与已经安排的重试次数 [retries] 决定下一步。
     *
     * 命中数大于 0 即安装成功；为 0 且未到重试上限时安排下一次重试并递增计数；
     * 达到 [MAX_RETRIES] 后放弃，由调用方记录不可用日志。
     */
    fun next(hookCount: Int, retries: Int): Step =
        when {
            hookCount > 0 -> Step(Action.INSTALLED, retries)
            retries >= MAX_RETRIES -> Step(Action.GIVE_UP, retries)
            else -> Step(Action.RETRY, retries + 1, RETRY_DELAY_MS)
        }
}
