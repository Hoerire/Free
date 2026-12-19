package io.github.hoerire.free.logic

/**
 * 更多面板会话的准入判定：开窗、提交与脉冲推进的前置条件，以及环境许可的组成。
 *
 * 前置条件里既有数值比较，也有宿主读取（环境状态、系统服务、原生侧栏状态）。宿主读取一律经 lambda 传入并保持短路：
 * 前一项不成立时不读取后一项，注定被拒绝的请求因此不会再去查询系统服务。
 */
internal object AllAppsEndpointGate {
    /** 一次脉冲对当前会话的处置。 */
    enum class Pulse {
        /** 环境不再允许：按中止结束会话。 */
        Abort,

        /** 会话已提交：不再推进。 */
        Hold,

        /** 会话超过期限：按已清理结束会话。 */
        Clean,

        /** 继续推进会话，并等待下一次脉冲。 */
        Promote,
    }

    /**
     * OPEN 请求能否开窗。
     *
     * 四项都是前置条件：会话自己的期限、调用方给的期限、环境许可、原生侧栏确实已收起。
     *
     * @param sessionDeadline 会话的期限（uptime 毫秒）；[now] 不小于它即拒绝。
     * @param now 当前时刻（uptime 毫秒）。
     * @param requestDeadlineValid OPEN 请求自带的期限是否有效；会话期限未过时才计算。
     * @param environmentAllowed 当前环境是否允许显示面板；两项期限都有效时才读取。
     * @param sidebarHidden 原生侧栏是否已收起；环境允许时才读取。
     */
    fun canOpen(
        sessionDeadline: Long,
        now: Long,
        requestDeadlineValid: () -> Boolean,
        environmentAllowed: () -> Boolean,
        sidebarHidden: () -> Boolean,
    ): Boolean =
        now < sessionDeadline &&
            requestDeadlineValid() &&
            environmentAllowed() &&
            sidebarHidden()

    /**
     * CONFIRM 请求能否提交。
     *
     * @param sessionDeadline 会话的期限（uptime 毫秒）；[now] 不小于它即拒绝。
     * @param now 当前时刻（uptime 毫秒）。
     * @param environmentAllowed 当前环境是否允许显示面板；会话期限未过时才读取。
     * @param windowShown 面板窗口当前是否在显示；环境允许时才读取。
     */
    fun canCommit(
        sessionDeadline: Long,
        now: Long,
        environmentAllowed: () -> Boolean,
        windowShown: () -> Boolean,
    ): Boolean =
        now < sessionDeadline &&
            environmentAllowed() &&
            windowShown()

    /**
     * 一次脉冲如何处置当前会话。
     *
     * 判定顺序就是读取顺序：环境不允许时不读取会话阶段与时钟，会话已提交时不读取时钟。
     *
     * @param environmentAllowed 当前环境是否允许显示面板。
     * @param live 会话是否已提交；环境允许时才读取。
     * @param expired 会话是否已超过期限；会话未提交时才读取。
     */
    fun pulse(
        environmentAllowed: () -> Boolean,
        live: () -> Boolean,
        expired: () -> Boolean,
    ): Pulse =
        when {
            !environmentAllowed() -> Pulse.Abort
            live() -> Pulse.Hold
            expired() -> Pulse.Clean
            else -> Pulse.Promote
        }

    /**
     * 当前环境是否允许显示面板：手势环境允许、当前用户在前台、屏幕未锁定、系统设置里的侧边栏总开关已打开。
     *
     * 侧边栏总开关关闭后侧边栏进程仍然存活，面板却已不可用，因此不能只看模块自身的环境状态。
     *
     * @param gestureAllowed 模块的手势环境是否允许；每次判定都刷新锁屏状态。
     * @param userForeground 当前用户是否在前台；手势环境允许时才读取。
     * @param unlocked 屏幕是否未锁定；当前用户在前台时才读取。
     * @param sidebarEnabled 系统设置里的侧边栏总开关是否打开；前三项都成立时才读取。
     */
    fun environmentAllowed(
        gestureAllowed: () -> Boolean,
        userForeground: () -> Boolean,
        unlocked: () -> Boolean,
        sidebarEnabled: () -> Boolean,
    ): Boolean {
        if (!gestureAllowed()) return false
        if (!userForeground()) return false
        if (!unlocked()) return false
        return sidebarEnabled()
    }
}
