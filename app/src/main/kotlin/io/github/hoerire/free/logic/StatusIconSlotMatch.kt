package io.github.hoerire.free.logic

import io.github.hoerire.free.config.StatusIconOption

/**
 * 状态图标视图归属哪个「隐藏图标」选项：只依赖 slot 与类名的字符串判定，可在 JVM 单测核对。
 *
 * ColorOS 的 slot 名与包装类名因机型与系统版本而异，一律按关键字包含匹配；精确相等会漏配。
 * 归属分两步：
 * 1. [captureBranch] 按类名选出归属分支，分支顺序即优先级；
 * 2. 取 slot（自身取不到时回退子树内 dot 的 slot），由 [matchKey] 换算成选项 key。
 */
internal object StatusIconSlotMatch {
    /** WiFi 不单独占一个选项：始终随「信号」一起隐藏，此处只保留 slot 归属用的 key。 */
    const val WIFI_KEY = "wifi"

    /** 窗口扫描时视图归属到选项的分支；[captureBranch] 按声明顺序判定，靠前的优先。 */
    enum class CaptureBranch {
        /** 时钟独立视图。 */
        CLOCK,

        /** 实时网速独立视图。 */
        NETWORK_SPEED,

        /** 非 Compose 的绑定图标包装（WiFi 等单图标）：自身 slot 取不到时回退子树内 dot 的 slot。 */
        BINDABLE_WRAPPER,

        /** 自带 slot 的状态图标视图（StatusBarIconView 及其子类）。 */
        SLOT_VIEW,

        /** Compose 图标包装：自身无 slot，取子树内 dot 的 slot。 */
        COMPOSE_WRAPPER,

        /** 图标外层包装（StatIconView 等）：自身 slot 取不到时回退子树内 dot 的 slot。 */
        STAT_ICON_WRAPPER,

        /** 不属于任何选项。 */
        NONE,
    }

    /**
     * 窗口扫描时按类名选择归属分支，分支顺序即优先级。
     *
     * 非 Compose 的绑定包装必须排在通用 slot 分支之前：这类视图继承 ModernStatusBarView，
     * 自身不是 StatusBarIconView，但类名含「StatusBarIconView」子串；排在之后会被通用分支抢先命中，
     * 而真正带 slot 的是其内部 dotView，结果是 WiFi 登记不上，勾「信号」只隐藏蜂窝。
     * 蜂窝的 Compose 包装类名不含「StatusBarIconView」（中间隔着 Compose），不受该顺序影响。
     */
    fun captureBranch(className: String): CaptureBranch =
        when {
            className.contains("StatClock") -> CaptureBranch.CLOCK
            className.contains("NetworkSpeedView") -> CaptureBranch.NETWORK_SPEED
            isBindableStatusIconWrapper(className) -> CaptureBranch.BINDABLE_WRAPPER
            className.contains("StatusBarIconView") -> CaptureBranch.SLOT_VIEW
            className.contains("ComposeIconView") -> CaptureBranch.COMPOSE_WRAPPER
            className.contains("StatIconView") -> CaptureBranch.STAT_ICON_WRAPPER
            else -> CaptureBranch.NONE
        }

    /**
     * 非 Compose 的绑定图标包装（WiFi 等单图标）的类名判定。
     *
     * 命中的是绑定基类 BindableStatusBarIconView 与独立的 ModernStatusBarWifiView（含厂商子类）。
     * Compose 变体的类名以「StatusBarComposeIconView」结尾，不含「BindableStatusBarIconView」子串，
     * 因此不会被命中，仍走 Compose 分支；老 StatusBarIconView / StatIconView 自身 getSlot 可用，
     * 同样不被命中。
     */
    fun isBindableStatusIconWrapper(className: String): Boolean =
        className.contains("BindableStatusBarIconView") ||
            className.contains("ModernStatusBarWifiView")

    /** slot → 选项 key。 */
    fun matchKey(slot: String): String? {
        // 通知小图标的 slot 形如「包名/0x…」，归「通知图标」功能管理。包名可能含 mobile
        // （app.dsh.mobile、com.tencent.mobileqq），不排除会把通知图标误判为「信号」而隐藏，
        // 表现为 DSH / QQ 的通知图标消失。
        if (slot.contains("/0x")) return null
        val name = slot.lowercase()
        fun any(vararg parts: String) = parts.any { name.contains(it) }
        return when {
            // mobile / stacked_mobile 都是蜂窝图标（信号格；大号制式时同一视图内绘制）。
            any("mobile") -> StatusIconOption.Signal.key
            // vowifi 是 Wi-Fi 通话，不应被 WiFi 匹配误伤。
            (name == "wifi" || (name.contains("wifi") && !name.contains("vowifi"))) ->
                WIFI_KEY
            any("blue", "bt_") -> StatusIconOption.Bluetooth.key
            any("hd", "volte", "ims") -> StatusIconOption.Hd.key
            any("nfc") -> StatusIconOption.Nfc.key
            any("headset", "headphone") -> StatusIconOption.Headset.key
            any("alarm") -> StatusIconOption.Alarm.key
            name == "clock" -> StatusIconOption.Clock.key
            any("battery") -> StatusIconOption.Battery.key
            any("saver", "powersave") -> StatusIconOption.Saver.key
            any("performance", "high_perf") -> StatusIconOption.Performance.key
            any("zen", "dnd") -> StatusIconOption.Zen.key
            any("vpn") -> StatusIconOption.Vpn.key
            any("location", "gps") -> StatusIconOption.Location.key
            any("volume", "mute", "speakerphone") -> StatusIconOption.Volume.key
            else -> null
        }
    }
}
