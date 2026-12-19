package io.github.hoerire.free.bubble

import android.content.Context
import android.view.ViewGroup
import io.github.hoerire.free.config.StatusTickerIconMode
import io.github.hoerire.free.logic.TickerPanelRules
import io.github.hoerire.free.logic.TickerRoundGuard
import io.github.hoerire.free.runtime.ShadePanelState

/**
 * 滚动通知的显示会话：持有 [StatusScrollOverlay] 与轮次令牌，把展示、收回与面板暂停转交给浮层。
 *
 * 轮次令牌只在本类发放与校验。浮层的结束回调异步到达，回调只带着所属轮次的令牌交回编排方，
 * 编排方用 [isCurrentRound] 对照后决定是否采纳。
 *
 * 浮层的调用一律用 runCatching 包住：滚动通知与气泡通知共用同一条通知管线，
 * 浮层调用抛出的异常如果上抛，同一条通知的气泡处理会随之中断。
 */
internal class StatusTickerOverlaySession(
    private val context: Context,
    private val logger: (code: String, throwable: Throwable?) -> Unit,
) {
    private var overlay: StatusScrollOverlay? = null
    private val roundGuard = TickerRoundGuard()

    /** 当前是否有滚动通知在显示。 */
    val isShowing: Boolean get() = overlay?.isShowing() == true

    /**
     * 开始一轮滚动：登记结束回调，再挂到容器上并显示。
     *
     * 结束回调按轮次令牌绑定：浮层在收场时才异步投递结束回调，投递的是登记时的那一个。
     * 停掉旧一轮并接续新一轮之后，旧一轮迟到的回调不得改动新一轮的身份，也不得消费排队项；
     * 否则停止操作不生效，同一条通知的去重与内容卡的互斥都会失效。
     *
     * @param onFinished 收到结束回调所属的轮次令牌。
     */
    fun startRound(host: ViewGroup, item: StatusTickerItem, onFinished: (round: Int) -> Unit) {
        val view = overlay ?: StatusScrollOverlay(context).also { created -> overlay = created }
        val round = roundGuard.newRound()
        view.setFinishedAction { onFinished(round) }
        runCatching { view.attachTo(host) }
            .onFailure { logger("STATUS_TICKER_ATTACH_FAILED", it) }
        // 应用身份由左侧固定的图标表示，文字只含标题与正文。图标样式跟随「通知图标」的设置：
        // 单色样式沿用通知图标的取图方式，即使该开关处于关闭状态也照此取图。
        runCatching {
            view.show(
                text = item.text,
                icon = item.icon,
                rounds = item.rounds,
                speedPxPerSecond = item.speed,
                iconMode = item.iconMode,
                pkg = item.identity.packageName,
                dwellSeconds = item.dwellSeconds,
                notification = item.notification,
            )
        }
            .onFailure { logger("STATUS_TICKER_SHOW_FAILED", it) }
    }

    /** [round] 是否仍是当前一轮；已经停止的旧一轮迟到的结束回调据此被拒绝。 */
    fun isCurrentRound(round: Int): Boolean = roundGuard.isCurrent(round)

    /** 作废当前一轮的结束回调，但不开始新一轮：排队项要保留到状态栏容器定位之后。 */
    fun invalidateRound() {
        roundGuard.invalidate()
    }

    /** 状态栏容器已定位而当前没有排队项：先把浮层挂到容器上。 */
    fun attachTo(host: ViewGroup) {
        runCatching { overlay?.attachTo(host) }
    }

    /** 排队的下一条已经到达：当前这一轮滚完后立即收场。 */
    fun finishCurrentRoundSoon() {
        runCatching { overlay?.finishCurrentRoundSoon() }
    }

    /** 图标样式变更：当前滚动通知按新样式重新取图标。 */
    fun updateIconMode(mode: StatusTickerIconMode) {
        runCatching { overlay?.updateIconMode(mode) }
    }

    /** 面板展开的第一帧就同步停止绘制：清理消息还没执行时也不画。 */
    fun suspendDrawing() {
        runCatching { overlay?.setPanelSuspended(true) }
    }

    /** 面板开始展开：立刻结束当前一轮，被隐藏的时钟与图标留到面板收起时恢复。 */
    fun suspendForPanel() {
        runCatching { overlay?.suspendForPanel() }
    }

    /** 面板收起：把被隐藏的时钟与图标还给宿主；已经停止的滚动通知不重新出现。 */
    fun resumeAfterPanel() {
        runCatching { overlay?.resumeAfterPanel() }
    }

    /** 收回当前的滚动通知：面板展开期间只挂起，平时立即移除。方式由 logic/TickerPanelRules 决定。 */
    fun dismissNow() {
        when (TickerPanelRules.dismissal(ShadePanelState.isExpanded)) {
            TickerPanelRules.Dismissal.SUSPEND_FOR_PANEL -> suspendForPanel()
            TickerPanelRules.Dismissal.REMOVE_IMMEDIATELY ->
                runCatching { overlay?.removeImmediately(force = true) }
        }
    }
}
