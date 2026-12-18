package io.github.hoerire.free.bubble

/**
 * 气泡内容卡展示条件的纯逻辑。
 *
 * 「贴边浮层」（[BubbleSettings.previewEdgeOnly]）只负责气泡贴边时补弹内容卡，
 * 不能在气泡离开贴边时把内容卡收起：
 * 新气泡一律从浮动位置出现，若要求已贴边，内容卡就永远不会直接展示。
 */
internal object BubblePreviewPolicy {
    enum class SkipReason(val logCode: String) {
        OFF("BUBBLE_PREVIEW_SKIP_OFF"),
        CONSUMED("BUBBLE_PREVIEW_SKIP_CONSUMED"),
        NOTICE_ONLY("BUBBLE_PREVIEW_SKIP_NOTICE_ONLY"),
        EXISTING("BUBBLE_PREVIEW_SKIP_EXISTING"),
        STACK("BUBBLE_PREVIEW_SKIP_STACK"),
        LOCKED("BUBBLE_PREVIEW_SKIP_LOCKED"),
        EMPTY("BUBBLE_PREVIEW_SKIP_EMPTY"),
    }

    /**
     * 内容卡是否不能展示；返回 null 表示可以展示。
     *
     * 这里不接收「贴边浮层」和气泡位置参数：两者都不参与门禁。
     */
    fun skipReason(
        previewActive: Boolean,
        isCall: Boolean,
        noticeOnly: Boolean,
        previewExists: Boolean,
        stackOpen: Boolean,
        deviceLocked: Boolean,
        hasContent: Boolean,
        previewConsumed: Boolean = false,
    ): SkipReason? = when {
        // 呼叫类内容卡不受「内容卡」开关约束：来电必须留下可见入口。
        // 即时建议的闸门由调用方经 previewActiveFor() 传入：受「内容浮层」开关约束，不受气泡通知状态影响。
        !previewActive && !isCall -> SkipReason.OFF
        // 用户已经点开/交互过的气泡不再自动展示内容卡（包括被点开的气泡与队列里的其它气泡）。
        previewConsumed -> SkipReason.CONSUMED
        // 只通知：气泡本身已经不接收触摸，再挂一张可点的内容卡自相矛盾。
        // 即时建议不走这一条（见 BubbleCoordinator.noticeOnlyFor），它的内容卡仍可点。
        noticeOnly -> SkipReason.NOTICE_ONLY
        previewExists -> SkipReason.EXISTING
        stackOpen -> SkipReason.STACK
        deviceLocked -> SkipReason.LOCKED
        !hasContent -> SkipReason.EMPTY
        else -> null
    }

    /**
     * 气泡位置变化时是否需要补弹内容卡：
     * 仅当开启贴边浮层、气泡进入贴边且当前没有内容卡。
     * 离开贴边（docked=false）不返回任何动作——正在展示的内容卡继续保留。
     */
    fun shouldReplayWhenDocked(
        edgeOnly: Boolean,
        docked: Boolean,
        previewVisible: Boolean,
        previewEligible: Boolean = true,
    ): Boolean = edgeOnly && docked && !previewVisible && previewEligible

    /**
     * 用户切换设置后，已经挂在屏幕上的气泡是否应该立刻补弹内容卡。
     *
     * - 内容卡总开关由关变开：当前气泡直接补一张，不用等新通知或重新贴边。
     * - 贴边浮层由关变开且气泡已经贴边：立刻补弹；气泡仍浮动时不弹，
     *   等它之后贴边或新通知出现时按正常逻辑展示。
     * 已有内容卡时不重复弹；气泡窗口本身不存在或正在收起时不弹。
     */
    fun shouldReplayOnSettingsChange(
        previewActiveBefore: Boolean,
        previewActiveAfter: Boolean,
        edgeOnlyBefore: Boolean,
        edgeOnlyAfter: Boolean,
        bubbleVisible: Boolean,
        docked: Boolean,
        previewVisible: Boolean,
        previewEligible: Boolean = true,
    ): Boolean {
        if (!bubbleVisible || previewVisible || !previewEligible) return false
        if (previewActiveAfter && !previewActiveBefore) return true
        return edgeOnlyAfter && !edgeOnlyBefore && docked
    }

    /**
     * 用户点开/展开堆叠/点击其中一个气泡/点内容卡后：当前队列里的所有气泡都视为已交互。
     *
     * 其它气泡不会被删除，仍留在队列/堆叠里可继续手动点击；只是不再自动弹出内容卡。
     * 之后新到达的通知是新的 BubbleItem，previewEligible 仍为 true，照常获得首次内容卡。
     */
    fun consumeAfterInteraction(items: Iterable<BubbleItem>) {
        items.forEach { it.previewEligible = false }
    }

    /**
     * 队首离开后由下一条旧气泡顶替时，仅关闭该气泡的自动预览：
     * 队列中的旧通知都已获得过到达时的展示机会，不能因前一条被移除就自动展开内容卡。
     */
    fun suppressOnPromotion(item: BubbleItem?) {
        item?.previewEligible = false
    }

    /**
     * 这条通知是否由气泡内容卡承接、因而不该再触发状态栏滚动。
     *
     * 直接复用 [skipReason] 的运行期门禁：只有气泡通知命中（白名单 / 全屏接管）且内容卡
     * 在当前状态下确实会展示（开关开启/通话必显、未消费、非只通知、无已有卡、未展开堆叠、
     * 未锁屏、标题/正文非空）时才跳过滚动；任一条件不满足时内容卡不会出现，滚动照常进行，
     * 避免滚动和内容卡都不出现。音乐/流体云的既有滚动逻辑不受影响。
     */
    fun shouldSkipStatusScroll(
        bubbleEligible: Boolean,
        previewActive: Boolean,
        isCall: Boolean,
        noticeOnly: Boolean,
        hasContent: Boolean,
        previewExists: Boolean = false,
        stackOpen: Boolean = false,
        deviceLocked: Boolean = false,
        previewConsumed: Boolean = false,
    ): Boolean {
        if (!bubbleEligible || !hasContent) return false
        // 通话内容卡不受内容卡开关与只通知模式约束（与 skipReason 的 isCall 豁免同口径）。
        if (isCall) return true
        return skipReason(
            previewActive = previewActive,
            isCall = isCall,
            noticeOnly = noticeOnly,
            previewExists = previewExists,
            stackOpen = stackOpen,
            deviceLocked = deviceLocked,
            hasContent = hasContent,
            previewConsumed = previewConsumed,
        ) == null
    }
}
