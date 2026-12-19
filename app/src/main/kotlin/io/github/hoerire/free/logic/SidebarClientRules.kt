package io.github.hoerire.free.logic


/**
 * 绑定侧边栏 UI 服务之前的环境判定。
 *
 * 用户不在前台、侧边栏应用身份解析不出来、侧边栏总开关关闭时都不能绑定侧边栏 UI 服务。
 * 宿主读取以 lambda 传入并按需执行：判定在前一项结束时，其后的读取不发生，
 * 读取顺序与读取次数和调用方顺序读取时一致，常驻绑定的反复重试也不会多做包查询。
 */
internal object SidebarClientBindGate {
    /** Settings.Secure 中侧边栏总开关的开启值；其余取值（含读取失败时的 -1）都按关闭处理。 */
    const val TOGGLE_ON: Int = 1

    /** 侧边栏应用身份未解析出来时写入日志码的占位值。 */
    const val UNKNOWN_UID: Int = -1

    /** 更多面板握手的环境判定结果。 */
    sealed interface Handshake {
        /** 用户不在前台：显示环境已经变化，本次显示放弃，不回退内建自绘面板。 */
        object UserNotForeground : Handshake

        /** 侧边栏应用身份未解析出来或总开关关闭：按「已清理」结束本次尝试，允许回退内建自绘面板。 */
        data class Unavailable(val toggle: Int, val uid: Int?) : Handshake

        /** 可以继续绑定；[uid] 是侧边栏应用的 uid，也是可信回复的来源。 */
        data class Ready(val uid: Int) : Handshake
    }

    /**
     * 更多面板握手的环境判定。
     *
     * 侧边栏应用身份由调用方在判定之前读取并传值，不依赖用户是否在前台。
     * 总开关只在用户处于前台时读取：用户不在前台时本次显示直接放弃，读取总开关没有意义。
     */
    fun handshake(uid: Int?, userForeground: Boolean, toggle: () -> Int): Handshake {
        if (!userForeground) return Handshake.UserNotForeground
        val state = toggle()
        if (uid == null || state != TOGGLE_ON) return Handshake.Unavailable(toggle = state, uid = uid)
        return Handshake.Ready(uid)
    }

    /**
     * 常驻绑定的环境判定；不能绑定时返回 null。
     *
     * 读取顺序是用户是否在前台、侧边栏应用身份、总开关，前一项不满足时后一项不读取：
     * 常驻绑定会按间隔反复重试，每次都解析包信息或读取设置会产生无意义的开销。
     */
    fun keepAlive(userForeground: Boolean, uid: () -> Int?, toggle: () -> Int): Int? {
        if (!userForeground) return null
        val resolved = uid() ?: return null
        if (toggle() != TOGGLE_ON) return null
        return resolved
    }

    /**
     * 「总开关关闭或身份未解析出来」的日志码。
     *
     * 回退内建自绘面板是静默发生的，日志码必须同时带上总开关取值与 uid，
     * 否则无法区分侧边栏应用不可用与侧边栏被关闭。
     */
    fun unavailableCode(toggle: Int, uid: Int?): String =
        "SIDEBAR_PREP_SKIP_TOGGLE" + toggle + "_UID" + (uid ?: UNKNOWN_UID)
}

/**
 * 原生更多面板可用性确认所用的指纹。
 *
 * 指纹是持久化确认值的一部分：侧边栏应用更新或系统 OTA 后指纹变化，旧的确认自动作废。
 * 各段的顺序、分隔符与缺省写法因此属于持久化格式，调整后已确认的设备会重新进入探测阶段。
 */
internal object SidebarClientNativeStamp {
    /** 包信息取不到时，版本号的写入值。 */
    const val UNKNOWN_VERSION_CODE: Long = -1L

    /** 包信息取不到时，更新时间的写入值。 */
    const val UNKNOWN_UPDATE_TIME: Long = -1L

    /**
     * 组成指纹：系统 API 版本、系统构建标识、侧边栏应用版本号、侧边栏应用更新时间，以「|」分隔。
     *
     * @param versionCode 侧边栏应用的版本号；包信息取不到时传 null。
     * @param lastUpdateTime 侧边栏应用的更新时间（毫秒）；包信息取不到时传 null。
     */
    fun compose(sdkInt: Int, display: String, versionCode: Long?, lastUpdateTime: Long?): String =
        sdkInt.toString() + "|" + display + "|" + (versionCode ?: UNKNOWN_VERSION_CODE) +
            "|" + (lastUpdateTime ?: UNKNOWN_UPDATE_TIME)
}

/**
 * 侧边栏回复消息的处理规则。
 *
 * 回复分两类：
 * - 退场开始、隐藏背景、已提交面板的清理与中止直接触发回调或收尾，不经过会话；
 * - 就绪、已显示、已提交、清理、中止交给会话折算成 Effect。
 *
 * 两类都只处理请求 id 与当前尝试一致的消息：不一致的消息既不触发回调，也不改变会话。
 */
internal object SidebarClientReplyRules {
    /** 回复的种类；交易码到种类的对应由调用方按消息协议换算。 */
    enum class Kind {
        Ready,
        Shown,
        Committed,
        Cleaned,
        Aborted,
        ExitStarted,
        HideBackdrop,

        /** 其余交易码（含背景已隐藏）：不改变会话，也不触发回调。 */
        Other,
    }

    /** 回复的处理方式。 */
    enum class Route {
        /** 交给会话折算成 Effect。 */
        Fold,

        /** 面板开始退场：通知一次退场开始。 */
        ExitStarted,

        /** 面板要求隐藏背景；只有面板已提交后才会出现，未提交时仍交给会话折算。 */
        HideBackdrop,

        /** 已提交的面板已被清理或中止：直接按放弃收尾。 */
        CloseAbandoned,
    }

    /**
     * 回复的处理方式。
     *
     * @param ownsRequest 回复的请求 id 与当前尝试一致。
     * @param committed 面板已交给侧边栏进程显示。
     */
    fun route(kind: Kind, ownsRequest: Boolean, committed: Boolean): Route =
        when (kind) {
            Kind.ExitStarted -> if (ownsRequest) Route.ExitStarted else Route.Fold
            Kind.HideBackdrop -> if (ownsRequest && committed) Route.HideBackdrop else Route.Fold
            Kind.Cleaned, Kind.Aborted ->
                if (ownsRequest && committed) Route.CloseAbandoned else Route.Fold
            else -> Route.Fold
        }
}

/**
 * 更多面板主通道失败后的重试安排。
 *
 * 重试沿用同一次触发的总时限：截止时刻取「本次准备时限」与「总时限」中较早的一个，
 * 一次触发的总等待因此不超过首次尝试的准备时限。
 */
internal object SidebarClientRetryRules {
    /** 一次重试的参数。 */
    data class Retry(
        /** 重试序号，首次重试为 1。 */
        val attempt: Int,
        /** 本次重试的准备截止时刻（uptime 毫秒）。 */
        val deadline: Long,
        /** 发起本次重试之前的等待时长（毫秒）；为 0 表示立即发起。 */
        val delayMs: Long,
    )

    /**
     * 下一次重试的安排；重试次数或总时限耗尽时返回 null，由调用方决定回退内建自绘面板还是放弃本次显示。
     *
     * @param retries 已经失败的重试次数，首次尝试为 0。
     * @param prepareTimeoutMs 单次尝试的准备时限（毫秒）。
     * @param policy 重试策略；原生更多面板已确认可用与从未成功显示时使用不同的次数上限。
     */
    fun next(
        retries: Int,
        now: Long,
        overallDeadline: Long,
        prepareTimeoutMs: Long,
        policy: MorePanelRetryPolicy,
    ): Retry? {
        if (!policy.canRetry(retries, now, overallDeadline)) return null
        val attempt = retries + 1
        return Retry(
            attempt = attempt,
            deadline = minOf(now + prepareTimeoutMs, overallDeadline),
            delayMs = policy.retryDelayMs(attempt),
        )
    }

    /** 重试的诊断日志码。 */
    fun retryCode(retry: Retry): String =
        "SIDEBAR_FALLBACK_RETRY_" + retry.attempt + "_" + retry.delayMs + "ms"
}
