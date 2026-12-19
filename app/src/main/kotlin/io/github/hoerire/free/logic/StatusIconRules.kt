// 状态图标：面板策略、选择、槽位匹配、补位几何/基准与隐藏图标联动。

package io.github.hoerire.free.logic

import io.github.hoerire.free.config.StatusIconOption

/**
 * 面板展开判定与状态图标显现目标（纯逻辑）。
 *
 * 安全方向固定为「宁可显示，不可永久隐藏」：读不到面板状态时按已展开处理。
 */
internal object StatusIconPanelPolicy {
    /** 下拉比例超过该值即视为已下拉。 */
    const val SHADE_THRESHOLD = 0.01f

    /** 显现程度的最小变化量：小于它的变化不触发动画与重绘。 */
    const val REVEAL_EPSILON = 0.001f

    /**
     * 合并面板交互对象与 Oplus 下拉比例对「已展开」的判定。
     *
     * 分离式面板下交互对象（PanelExpansionInteractor）可能只反映通知中心，
     * 控制中心展开时 isFullyCollapsed 仍返回 true；此时只要 Oplus 比例大于阈值，
     * 也应视为已展开。返回 null 表示交互对象未给出有效结论，调用方继续按比例兜底。
     */
    fun panelExpandedByInteractor(
        tracking: Boolean?,
        fullyCollapsed: Boolean?,
        hasFraction: Boolean,
        fraction: Float,
        threshold: Float,
    ): Boolean? =
        when {
            tracking == true -> true
            fullyCollapsed != null ->
                !fullyCollapsed || (hasFraction && fraction > threshold)
            else -> null
        }

    /**
     * 面板交互对象没有给出结论时的判定。
     *
     * 收到过 Oplus 比例时以比例为准。未收到时比例只来自 AOSP 的面板回调，
     * 手势下拉不一定更新它，因此还要参考触摸 / 手势得到的展开标记 [shadeOpen]。
     */
    fun expandedWithoutInteractor(
        hasFraction: Boolean,
        fraction: Float,
        shadeOpen: Boolean,
        threshold: Float,
    ): Boolean {
        if (hasFraction) return fraction > threshold
        return fraction > threshold || shadeOpen
    }

    /**
     * 显现目标：0 为完全隐藏（收起），1 为完全显示。
     *
     * 锁屏与已下拉直接完全显示；其余情况跟随下拉比例连续变化，未收到过比例则保持隐藏。
     */
    fun revealTarget(
        keyguardLocked: Boolean,
        shadeOpen: Boolean,
        hasFraction: Boolean,
        fraction: Float,
    ): Float =
        when {
            keyguardLocked -> 1f
            shadeOpen -> 1f
            hasFraction -> fraction
            else -> 0f
        }

    /**
     * 把显现目标限定到 0..1，并判断相对当前值 [current] 是否构成变化。
     *
     * 非有限值或变化不足 [REVEAL_EPSILON] 时返回 null，调用方不更新显现程度：
     * 逐帧回调里重复的目标值是常态，每次都更新会无谓地标脏重绘。
     */
    fun revealChange(target: Float, current: Float): Float? {
        if (!target.isFinite()) return null
        val bounded = target.coerceIn(0f, 1f)
        return if (kotlin.math.abs(bounded - current) < REVEAL_EPSILON) null else bounded
    }
}

/**
 * 「隐藏图标」的选中判定：生效名单里的哪些选项作用到某个图标。
 *
 * 有两个选项不只管一项：
 * - 「状态栏」等于把其余所有项全选；
 * - 「信号」覆盖整套网络图标：数据网络（mobile / stacked_mobile）、WiFi、网络制式、上下行指示。
 *   WiFi 不单独成项；「网络制式」「网络指示」仍可单独勾选。
 */
internal object StatusIconSelection {
    /** 「信号」一次覆盖的整套网络图标。 */
    val SIGNAL_GROUP_KEYS: Set<String> =
        setOf(
            StatusIconOption.Signal.key,
            StatusIconSlotMatch.WIFI_KEY,
            StatusIconOption.NetworkType.key,
            StatusIconOption.NetworkActivity.key,
        )

    /** [key] 是否被 [hidden] 名单选中，含被「状态栏」或「信号」整组带上的情况。 */
    fun isSelected(hidden: Set<String>, key: String): Boolean {
        if (hidden.contains(key) || hidden.contains(StatusIconOption.StatusBar.key)) return true
        return hidden.contains(StatusIconOption.Signal.key) && key in SIGNAL_GROUP_KEYS
    }
}

/**
 * 状态图标补位的几何计算（纯数值）。
 *
 * 容器采用固定槽位，图标隐藏后其槽位仍然占宽。补位把位于格子右侧的空档宽度累加到该格子的
 * 位移上，叠加在宿主给出的基准 translationX 之上；被隐藏的格子自身不补位。
 */
internal object StatusIconShiftGeometry {
    /** 一个空档：被隐藏格子的基准 translationX 与宽度。 */
    class Hole(val base: Float, val width: Float)

    /**
     * [base] 这一格应补的位移：基准位置在 [base] 右侧的空档宽度之和。
     * [isSelected] 为 true（该格自身被隐藏）时为 0。
     */
    fun shiftFor(base: Float, isSelected: Boolean, holes: List<Hole>): Float {
        if (isSelected) return 0f
        var shift = 0f
        for (hole in holes) {
            if (hole.base > base) shift += hole.width
        }
        return shift
    }
}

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

/**
 * 状态栏图标补位的基准换算（纯数值，可单测）。
 *
 * 补位是把「被隐藏图标占的宽度」加到邻居的 translationX 上。宿主自己的 onLayout
 * 不会重置 translationX，所以下一次 onLayout 读到的值里已经含了本实现上一轮写入的
 * 位移；直接拿它当基准会一轮一轮翻倍（表现为图标越补越靠右、压到电池）。
 *
 * 这里记住「上一轮本实现写入的值」：
 * - current 与它一致 → 宿主没动过，继续用存下来的基准；
 * - 不一致 → 宿主自己写了 translationX（动画/重置），采用当前值当新基准。
 */
internal object IconShiftBase {
    private const val EPSILON = 0.5f

    fun resolve(current: Float, lastWritten: Float?, storedBase: Float?): Float {
        if (lastWritten == null || storedBase == null) return current
        return if (kotlin.math.abs(current - lastWritten) <= EPSILON) storedBase else current
    }
}

/**
 * 「隐藏图标」二级页的联动与名单写回规则（纯逻辑）。
 *
 * 页内各行只反映自己保存的勾选，「信号」已隐藏时再把同组的网络图标显示为已隐藏。
 * 这里不沿用 [StatusIconSelection.isSelected]：那边「状态栏」等于全选，
 * 带入本页会让只勾选「状态栏」时其余各行一并显示为已隐藏，与页内保存的逐项勾选不一致。
 */
internal object SystemEnhanceHiddenIcons {

    /** [option] 是否因「信号」已隐藏而显示为已隐藏：「信号」自身与同组之外的图标不受连带。 */
    fun impliedBySignal(signalHidden: Boolean, option: StatusIconOption): Boolean =
        signalHidden && option != StatusIconOption.Signal && option in StatusIconOption.SIGNAL_GROUP

    /**
     * 拨动 [key] 之后的隐藏名单。
     *
     * 隐藏时名单里已有同名项则不重复追加；返回值去掉每项的首尾空白并按首次出现的顺序去重，
     * 入口摘要显示的个数即这份名单的项数。
     */
    fun toggled(hidden: List<String>, key: String, hide: Boolean): List<String> {
        val next = hidden.toMutableList()
        if (hide) {
            if (!next.contains(key)) next.add(key)
        } else {
            next.remove(key)
        }
        return next.map { it.trim() }.distinct()
    }
}
