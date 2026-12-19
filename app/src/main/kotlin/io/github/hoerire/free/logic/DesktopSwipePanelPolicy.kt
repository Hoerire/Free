package io.github.hoerire.free.logic

/**
 * 桌面手势起手门禁：返回 null 表示可以开始跟踪，否则返回可读的拒绝原因。
 *
 * 纯逻辑：环境原因（锁屏/横屏/游戏模式/输入法/排除列表/系统面板等）由调用方先算好再传入，
 * 方便单测覆盖优先级。顺序为：总开关 → 浮层/面板 → 环境门禁 → 桌面在前台 →
 * 触摸屏单指 → 底角热区（整条流让给底角手势）。
 */
internal object DesktopSwipePanelPolicy {
    fun startBlockReason(
        switchActive: Boolean,
        overlayPresent: Boolean,
        environmentBlockReason: String?,
        foregroundInLauncher: Boolean,
        fromTouchscreen: Boolean,
        singleFinger: Boolean,
        inCornerZone: Boolean,
    ): String? =
        when {
            !switchActive -> "SWITCH_OFF"
            overlayPresent -> "OVERLAY_PRESENT"
            environmentBlockReason != null -> "ENV_" + environmentBlockReason
            !foregroundInLauncher -> "NOT_LAUNCHER"
            !fromTouchscreen -> "NOT_TOUCHSCREEN"
            !singleFinger -> "NOT_SINGLE_FINGER"
            inCornerZone -> "CORNER_ZONE"
            else -> null
        }
}
