package io.github.hoerire.free.logic

/**
 * 面板（通知中心 / 控制中心）展开期间滚动通知的暂停规则。
 *
 * 展开期间到达的通知一律不滚动：通知就在用户眼前，收起后也不应依据旧状态重新出现。
 */
internal object TickerPanelRules {

    /** 收回当前滚动通知的方式。 */
    enum class Dismissal {
        /** 面板展开期间：只结束显示，被隐藏的时钟与图标留到面板收起时统一还给宿主。 */
        SUSPEND_FOR_PANEL,

        /** 平时：立即移除，并恢复被隐藏的时钟与图标。 */
        REMOVE_IMMEDIATELY,
    }

    /**
     * 面板展开期间不能立即移除：立即移除会把时钟与图标的可见性写回状态栏，
     * 而面板动画进行中状态栏自行管理这些可见性，写回会与之冲突。
     */
    fun dismissal(panelExpanded: Boolean): Dismissal =
        if (panelExpanded) Dismissal.SUSPEND_FOR_PANEL else Dismissal.REMOVE_IMMEDIATELY
}

/**
 * 「面板展开期间跳过滚动」诊断码的记录资格：同一次展开只记录一行，面板收起后恢复记录资格。
 *
 * 面板展开期间通知持续到达时逐条记录会淹没诊断日志，因此只有第一条通知产生诊断码。
 */
internal class TickerPanelSkipLatch {
    private var logged = false

    /** 面板展开期间到达一条通知：返回是否需要记录诊断码，并占用本次展开的记录资格。 */
    fun claimPanelSkipLog(): Boolean {
        if (logged) return false
        logged = true
        return true
    }

    /** 面板收起：恢复记录资格。 */
    fun onPanelCollapsed() {
        logged = false
    }
}
