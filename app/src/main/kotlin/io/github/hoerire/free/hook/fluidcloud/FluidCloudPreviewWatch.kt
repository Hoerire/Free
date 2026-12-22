package io.github.hoerire.free.hook.fluidcloud

import io.github.hoerire.free.bubble.coordinator.BubbleIdentity
import io.github.hoerire.free.bubble.coordinator.BubblePreviewAccess
import io.github.hoerire.free.bubble.coordinator.BubblePreviewPolicy
import io.github.hoerire.free.bubble.coordinator.BubbleSettings
import io.github.hoerire.free.logic.bubble.BubbleTimeoutRules

/**
 * 灵动通知对气泡内容卡的观察（只读）。
 *
 * 出现气泡内容卡时灵动通知不显示胶囊，与滚动通知一致。气泡内容卡属于另一个消费者（气泡协调器），
 * 它不会通知灵动通知；这里从 [BubblePreviewAccess] 读取内容卡的状态，不改动内容卡、气泡与滚动通知的任何行为：
 * - [blocks]：同一应用、同一用户的内容卡正在展示时，这一身份的通知不显示胶囊；
 * - [ownCardWillShow]：一条通知到达时，它自己的内容卡是否会展示。会展示就不显示胶囊，
 *   免得胶囊先出现、随即又被内容卡顶掉。判断与滚动通知到达时的那一次是同一个；
 * - 内容卡开始展示时回调 [onBegan]，控制器据此立即收回同一身份的胶囊。
 *
 * 查询都不向调用方抛异常：读不到内容卡状态时按「没有内容卡」处理，胶囊照常显示。
 */
internal class FluidCloudPreviewWatch(private val onBegan: (BubbleIdentity) -> Unit) : BubblePreviewAccess.Listener {

    /** 开始观察：此后内容卡开始展示时会收到回调。只在主线程调用。 */
    fun install() {
        BubblePreviewAccess.addListener(this)
    }

    override fun onPreviewBegan(identity: BubbleIdentity) {
        onBegan(identity)
    }

    /** 气泡协调器是否已经在运行；没有运行时不会出现内容卡。 */
    fun isRunning(): Boolean = runCatching { BubblePreviewAccess.isRunning }.getOrDefault(false)

    /** 同一应用、同一用户的内容卡是否正在展示。 */
    fun blocks(candidate: BubbleIdentity): Boolean =
        runCatching { BubblePreviewAccess.blocks(candidate) }.getOrDefault(false)

    /**
     * 一条通知到达时，气泡内容卡是否会为它展示。
     *
     * 与滚动通知到达时的判断（[BubblePreviewPolicy.shouldSkipStatusScroll]）逐项相同：
     * 气泡通知接管这条通知，并且内容卡在当前状态下确实会弹出——「内容浮层」开着（来电必显）、
     * 不是「只通知」、标题或正文非空、没有展开的堆叠、没有锁屏。
     * 调用方先确认过这次到达不是重复到达（协调器对重复到达整条忽略，不会有内容卡）。
     *
     * @param config 滚动通知与气泡通知共用的那份设置。
     * @param isCall 是否来电类通知。
     * @param hasContent 标题与正文是否至少有一项非空。
     * @param deviceLocked 设备是否锁屏；只在其余条件都满足时才读取。
     */
    fun ownCardWillShow(
        config: BubbleSettings,
        isCall: Boolean,
        hasContent: Boolean,
        deviceLocked: () -> Boolean,
    ): Boolean =
        runCatching {
            BubblePreviewPolicy.shouldSkipStatusScroll(
                bubbleEligible = true,
                previewActive = config.previewActiveFor(isSuggestion = false),
                isCall = isCall,
                noticeOnly =
                    BubbleTimeoutRules.noticeOnly(
                        noticeOnlySetting = config.noticeOnly,
                        isSuggestion = false,
                        isCall = isCall,
                    ),
                hasContent = hasContent,
                previewExists = false,
                stackOpen = BubblePreviewAccess.isStackOpen(),
                deviceLocked = deviceLocked(),
                previewConsumed = false,
            )
        }.getOrDefault(false)
}
