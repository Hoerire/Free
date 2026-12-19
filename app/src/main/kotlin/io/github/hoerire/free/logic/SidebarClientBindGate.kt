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
