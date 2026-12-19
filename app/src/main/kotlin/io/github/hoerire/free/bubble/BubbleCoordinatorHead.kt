package io.github.hoerire.free.bubble

import android.content.Context
import android.graphics.drawable.Drawable
import android.os.Handler
import io.github.hoerire.free.logic.BubbleTimeoutPlan
import android.view.View

/**
 * 队首气泡的状态机：决定何时显示气泡、何时换成下一条、何时收起。
 *
 * 只负责「何时应有什么」：队列中谁是队首、当前显示气泡还是内容卡、点开之后轮到哪个条目。
 * 阶段只有 [Phase] 一个字段位；窗口转移期间统一进入 [Phase.Dismissing]，此时任何异步回调都拿不到
 * 处于半开状态的窗口。
 *
 * 窗口装卸由 [BubbleWindowHost] 负责，落点、内容卡、堆叠与视图事件接线分别由 [BubbleCoordinatorLanding]、
 * [BubbleCoordinatorPreview]、[BubbleCoordinatorStack]、[BubbleCoordinatorViewCallbacks] 负责；
 * 本实现不操作 WindowManager，也不拼 Intent。队列、窗口引用、设置等共享状态与其它协作类的动作
 * 一律经 [access] 读写。
 *
 * @param access 协调器提供的共享状态与动作入口。
 * @param callbacks 气泡视图的事件接线。
 * @param landing 气泡落点的判定与运行位置的记录。
 */
internal class BubbleCoordinatorHead(
    private val context: Context,
    private val access: BubbleCoordinatorAccess,
    private val callbacks: BubbleCoordinatorViewCallbacks,
    private val landing: BubbleCoordinatorLanding,
) {
    private enum class Phase {
        Idle,
        Shown,
        Dismissing,
    }

    private var phase = Phase.Idle
    private var shownItem: BubbleItem? = null
    /** 正在退场的气泡窗口；非空期间不新建气泡，也不更新气泡内容。 */
    private var transitioning: BubbleSurfaceView? = null

    /**
     * 视图自发收起（到点收起、下甩到底）开始时记录的身份与当时的队列。
     *
     * 退场动画期间新条目只入队；收起完成时按身份移除被收起的条目，不能直接移除队首：
     * 新条目入队即成为队首，移除队首会连同新通知一起丢掉，而新通知的通知横幅已被接管抑制，
     * 气泡与通知横幅都不会出现。收起开始时已在队列的旧条目按顶替规则关闭首次内容卡，
     * 动画期间新到达的条目不受影响。
     */
    private var selfDismissKey: String? = null
    private var selfDismissQueueKeys: Set<String> = emptySet()

    /** 是否处于退场阶段：退场期间不展示内容卡，也不更新气泡内容。 */
    val isDismissing: Boolean get() = phase == Phase.Dismissing

    /** 是否有气泡窗口正在退场。 */
    val isTransitioning: Boolean get() = transitioning != null

    private val queue: BubbleQueue get() = access.queue
    private val windows: BubbleWindowHost get() = access.windows
    private val handler: Handler get() = access.handler
    private val settings: BubbleSettings get() = access.currentSettings
    private val statusTicker: StatusTickerController? get() = access.statusTicker

    private fun log(code: String, throwable: Throwable?) = access.log(code, throwable)
    private fun noticeOnlyFor(item: BubbleItem?): Boolean = access.noticeOnlyFor(item)
    private fun timeoutFor(item: BubbleItem?): BubbleTimeoutPlan = access.timeoutFor(item)
    private fun payloadBadge(item: BubbleItem): Drawable? = access.payloadBadge(item)
    private fun runItemAction(item: BubbleItem) = access.runItemAction(item)
    private fun rememberPosition(bubble: BubbleSurfaceView) = landing.rememberPosition(bubble)
    private fun updateChildren() = access.updateChildren()
    private fun dismissStack() = access.dismissStack()
    private fun showPreview() = access.showPreview()
    private fun dismissPreview(animated: Boolean) = access.dismissPreview(animated)
    private fun syncForegroundPolling() = access.syncForegroundPolling()

    /** 条目入队后的展示：没有气泡窗口时新建，已有气泡窗口时原地更新内容。 */
    fun showOrUpdate(item: BubbleItem) {
        if (windows.bubble == null && transitioning == null) {
            showHead()
        } else {
            updateShownItem(item)
        }
    }

    /** 展示队首：新建气泡窗口，挂载成功后进入 Shown。 */
    fun showHead() {
        if (phase == Phase.Dismissing) return
        if (windows.bubble != null || transitioning != null) return
        val item = queue.head ?: return
        val bubble = BubbleSurfaceView(context, BubbleAppearance(settings, access.placement))
        landing.placeBubble(bubble, item)
        bubble.setIcon(item.payload.icon)
        bubble.setAppBadge(payloadBadge(item))
        // 即时建议与「只通知」的气泡不参与吸附：拖到边缘也保持自由位置。
        applyItemPolicy(bubble, item)
        callbacks.wire(bubble)
        if (!revealBubble(bubble, item)) return
        phase = Phase.Shown
        shownItem = item
        updateChildren()
        // 是否展示交给内容卡的统一门禁判断：新到达的条目可以展示，
        // 已交互或被顶替的旧条目由 CONSUMED 拦下。
        handler.postDelayed({
            if (windows.bubble === bubble && queue.head?.identity == item.identity) {
                showPreview()
            }
        }, INITIAL_PREVIEW_DELAY_MS)
        log("BUBBLE_SHOWN_" + item.packageName + "_q" + queue.size, null)
    }

    /**
     * 挂载气泡窗口。
     *
     * @return 是否挂载成功。被拒绝时移除该条目并尝试下一条；屏幕暂停或未点亮时不继续尝试。
     */
    private fun revealBubble(bubble: BubbleSurfaceView, item: BubbleItem): Boolean {
        val timeout = timeoutFor(item)
        if (!windows.showBubble(
                bubble,
                timeout.seconds,
                timeout.dim,
                timeout.dismiss,
                timeout.notice,
            )
        ) {
            log("BUBBLE_SHOW_REJECTED_" + item.packageName, bubble.getShowError())
            if (access.isScreenSuspended || !access.environment.isScreenInteractive()) return false
            if (item.notificationKey != null) {
                queue.remove(item.notificationKey)
                syncForegroundPolling()
            } else {
                queue.removeHead()
                syncForegroundPolling()
            }
            handler.post { showHead() }
            return false
        }
        return true
    }

    /** 已有气泡窗口时，用新入队的条目更新窗口内容。 */
    private fun updateShownItem(item: BubbleItem) {
        // Dismissing 期间窗口正在退场：新条目已经入队，更新正在退场的窗口只会把旧的内容卡
        // 改锚到新内容上再随动画一起消失；收起完成后由 showHead 统一展示新队首。
        if (phase == Phase.Dismissing) return
        val bubble = windows.bubble ?: return
        // 新消息到达时，上一条气泡如果正处于贴边收起状态，先弹回浮动位置再更换内容。
        bubble.popOut()
        shownItem = item
        // 通知与即时建议复用同一个气泡窗口：吸附能力必须按新条目重算，不能沿用上一条。
        applyItemPolicy(bubble, item)
        val timeout = timeoutFor(item)
        bubble.updateTimeout(timeout.seconds, timeout.dim, timeout.dismiss, timeout.notice)
        bubble.setIconAnimated(item.payload.icon)
        bubble.setAppBadge(payloadBadge(item))
        updateChildren()
        dismissPreview(animated = false)
        showPreview()
    }

    /** 队首离开后由下一条顶替：不新建窗口，在当前气泡上原地更换内容。 */
    fun promoteInPlace(bubble: BubbleSurfaceView, next: BubbleItem) {
        // 退场中的窗口不能再顶替内容：收起完成回调会按身份移除，并由 showHead 展示新队首。
        if (phase == Phase.Dismissing) return
        bubble.popOut()
        shownItem = next
        applyItemPolicy(bubble, next)
        bubble.setIconAnimated(next.payload.icon)
        bubble.setAppBadge(payloadBadge(next))
        val timeout = timeoutFor(next)
        bubble.updateTimeout(timeout.seconds, timeout.dim, timeout.dismiss, timeout.notice)
        updateChildren()
        showPreview()
    }

    /**
     * 点开队首。
     *
     * @param burst 为真时先执行打开动作并播放爆开动画；为假时先收起气泡，退场延迟后执行打开动作。
     */
    fun activateHead(burst: Boolean) {
        val item = queue.head ?: return
        val bubble = windows.bubble ?: return
        if (phase == Phase.Dismissing) return
        // 点开气泡等于「已读」：先停止这条通知的滚动通知，再播放打开动画。
        // 用户已经交互：当前队列里的气泡（包括其它排队通知）都不再自动弹出内容卡。
        BubblePreviewPolicy.consumeAfterInteraction(queue.snapshot())
        statusTicker?.stopFor(item.notificationKey)
        phase = Phase.Dismissing
        transitioning = bubble
        rememberPosition(bubble)
        queue.removeHead()
        syncForegroundPolling()
        dismissPreview(animated = true)
        val completion = {
            if (transitioning === bubble) transitioning = null
            windows.forgetBubble(bubble)
            phase = Phase.Idle
            showHead()
        }
        if (burst) {
            runItemAction(item)
            bubble.playBurst(completion)
        } else {
            bubble.dismiss()
            handler.postDelayed({
                runItemAction(item)
                completion()
            }, TRANSITION_DELAY_MS)
        }
    }

    /** 用户下甩划掉队首。 */
    fun dismissHeadBySwipe() {
        val item = queue.head ?: return
        val bubble = windows.bubble ?: return
        if (phase == Phase.Dismissing) return
        BubblePreviewPolicy.consumeAfterInteraction(queue.snapshot())
        statusTicker?.stopFor(item.notificationKey)
        phase = Phase.Dismissing
        transitioning = bubble
        rememberPosition(bubble)
        queue.removeHead()
        // 用户亲手划掉即时建议：常亮建议据此在下一轮变暗时解除冷却。
        // 模块侧主动收起（dismissSuggestionKey、到点、免打扰）不经过这里，不会误触发。
        item.suggestionId?.let { access.suggestionController?.onSuggestionDismissedByUser(it) }
        syncForegroundPolling()
        dismissPreview(animated = true)
        dismissStack()
        bubble.dismiss()
        handler.postDelayed({
            if (transitioning === bubble) transitioning = null
            windows.forgetBubble(bubble)
            phase = Phase.Idle
            showHead()
        }, TRANSITION_DELAY_MS)
        log("BUBBLE_SWIPED_AWAY_" + item.packageName, null)
    }

    /**
     * 视图开始自发收起（到点收起、下甩到底）：进入 Dismissing 并记录被收起条目的身份。
     *
     * 模块侧自身发起的收起（点开、划掉、更换队首）已经设置 transitioning，队列语义由发起方负责，
     * 这里不介入。退场动画期间 onPosted 与 enqueueSuggestion 只入队（见 [updateShownItem] 的守卫）。
     */
    fun onBubbleDismissing(bubble: BubbleSurfaceView) {
        if (transitioning === bubble || windows.bubble !== bubble) return
        if (phase == Phase.Dismissing) return
        phase = Phase.Dismissing
        selfDismissKey = shownItem?.notificationKey
        selfDismissQueueKeys = queue.snapshot().mapNotNullTo(HashSet()) { it.notificationKey }
    }

    /** 视图收起完成：模块侧发起的收起只卸下窗口，视图自发收起按身份移除条目后展示新队首。 */
    fun onBubbleDismissed(bubble: BubbleSurfaceView) {
        val dismissedKey = selfDismissKey
        val queuedAtDismiss = selfDismissQueueKeys
        selfDismissKey = null
        selfDismissQueueKeys = emptySet()
        if (shownItem == null && queue.head == null) {
            windows.forgetBubble(bubble)
            phase = Phase.Idle
            return
        }
        // 模块侧自身发起的收起（点开、更换队首）由 transitioning 拦下，不能再移除一次队首。
        if (transitioning === bubble || windows.bubble !== bubble) {
            windows.forgetBubble(bubble)
            return
        }
        // 到点或下甩收起：按被收起条目的身份移除。动画期间入队的新条目已经成为队首，
        // 直接移除队首会连同新通知一起丢掉，而新通知的通知横幅已被接管抑制，气泡与通知横幅都不会出现。
        // 到点或用户点空白收回时同样记住当前落点，下一条气泡直接出现在此处。
        rememberPosition(bubble)
        windows.forgetBubble(bubble)
        shownItem = null
        if (dismissedKey != null) queue.remove(dismissedKey)
        syncForegroundPolling()
        dismissPreview(animated = false)
        // 只有收起开始时已在队列的旧条目按顶替规则关闭首次内容卡；
        // 动画期间新到达的条目仍照常获得首次内容卡。
        val head = queue.head
        val headKey = head?.notificationKey
        if (headKey != null && headKey in queuedAtDismiss) {
            BubblePreviewPolicy.suppressOnPromotion(head)
        }
        phase = Phase.Idle
        showHead()
    }

    /** 下甩到底：用户亲手清空队列，队列里的即时建议（常亮）一并解除冷却。 */
    fun dismissForBottomDrop() {
        queue.snapshot().mapNotNull { it.suggestionId }.distinct().forEach {
            access.suggestionController?.onSuggestionDismissedByUser(it)
        }
        queue.clear()
        syncForegroundPolling()
        shownItem = null
        dismissPreview(animated = false)
        dismissStack()
        log("BUBBLE_ALL_DISMISSED_BOTTOM_DROP", null)
    }

    /**
     * 收回全部气泡。
     *
     * [keepCalls] 为真时保留通话气泡：免打扰（息屏锁定、进入游戏）只应清除通知与建议，
     * 通话是持续状态，一并清除会让响铃中的来电直接消失且不再回来。
     */
    fun dismissAll(keepCalls: Boolean = false) {
        if (keepCalls) {
            queue.prune { it.isCall }
            val head = queue.head
            if (head != null) {
                if (windows.bubble == null) showHead() else updateShownItem(head)
                syncForegroundPolling()
                return
            }
        }
        queue.clear()
        syncForegroundPolling()
        shownItem = null
        dismissPreview(animated = false)
        dismissStack()
        val bubble = windows.bubble
        phase = Phase.Idle
        transitioning = null
        if (bubble != null) {
            runCatching { bubble.removeImmediately() }
            windows.forgetBubble(bubble)
        }
    }

    /** 即时建议被控制器收回：按 key 移除条目，队首变化时同步气泡窗口。 */
    fun dismissSuggestionKey(key: String) {
        val headBefore = queue.head
        if (queue.remove(key) == null) return
        if (headBefore?.notificationKey != key) {
            updateChildren()
            return
        }
        dismissPreview(animated = false)
        val next = queue.head
        BubblePreviewPolicy.suppressOnPromotion(next)
        val bubble = windows.bubble
        if (bubble != null && transitioning == null) {
            phase = Phase.Dismissing
            retireAndShowHead(bubble)
        } else if (bubble == null) {
            showHead()
        }
    }

    /**
     * 收起气泡，退场结束后展示队首。
     *
     * 视图自发收起可能已经把阶段置为 Dismissing：接管收起后必须在退场结束时复位，[showHead] 才会放行。
     */
    private fun retireAndShowHead(bubble: BubbleSurfaceView) {
        transitioning = bubble
        rememberPosition(bubble)
        bubble.dismiss()
        handler.postDelayed({
            if (transitioning === bubble) transitioning = null
            windows.forgetBubble(bubble)
            phase = Phase.Idle
            showHead()
        }, TRANSITION_DELAY_MS)
    }

    /**
     * 队首已经被移除：按新队首同步气泡窗口。
     *
     * 下一条顶替时不自动弹出内容卡；没有下一条时收起当前气泡，退场结束后由 [showHead] 收尾。
     * 当前气泡没有挂到窗口或正在退场时保持现状。
     */
    fun showNextHead() {
        dismissPreview(animated = false)
        val next = queue.head
        BubblePreviewPolicy.suppressOnPromotion(next)
        val current = windows.bubble
        when {
            current != null && current.isAttached() && transitioning == null && next != null ->
                promoteInPlace(current, next)
            current != null && transitioning == null -> retireAndShowHead(current)
            current == null -> showHead()
        }
    }

    /** 挂断：移除队列里的全部通话条目，并按队首变化同步气泡窗口。 */
    fun endCallBubbles(reason: String) {
        val headBefore = queue.head
        val callItems = queue.snapshot().filter { it.isCall }
        if (callItems.isEmpty()) return
        callItems.forEach { queue.remove(it.notificationKey) }
        if (headBefore?.isCall != true) {
            updateChildren()
            return
        }
        dismissPreview(animated = false)
        val next = queue.head
        BubblePreviewPolicy.suppressOnPromotion(next)
        val current = windows.bubble
        when {
            current != null && next != null -> promoteInPlace(current, next)
            current != null -> retireAndShowHead(current)
            else -> showHead()
        }
        log("BUBBLE_CALL_ENDED_" + reason, null)
    }

    /** 队列已经为空：清掉正在展示的条目，其后的收起回调只卸下窗口，不再顶替下一条。 */
    fun clearShownItem() {
        shownItem = null
    }

    /** 屏幕点亮后的窗口同步：有气泡窗口时恢复计时并重展内容卡，否则展示队列里的队首。 */
    fun onScreenOn() {
        val bubble = windows.bubble
        if (bubble != null && bubble.isAttached()) {
            val timeout = timeoutFor(queue.head)
            bubble.updateTimeout(timeout.seconds, timeout.dim, timeout.dismiss, timeout.notice)
            updateChildren()
            // 屏幕点亮后按正常逻辑重展内容卡，不因「贴边浮层」或气泡是否贴边而跳过。
            handler.postDelayed({ showPreview() }, SCREEN_ON_PREVIEW_DELAY_MS)
            return
        }
        if (queue.head != null && transitioning == null) {
            BubblePreviewPolicy.suppressOnPromotion(queue.head)
            showHead()
        }
    }

    /**
     * 设置变更后队首已经不是正在展示的条目：收起当前气泡，退场结束后展示新队首。
     *
     * @return 是否进入退场；为真时当前气泡不再按新设置刷新。
     */
    fun retireShownHeadIfReplaced(): Boolean {
        val head = queue.head
        val bubble = windows.bubble ?: return false
        if (!(head == null || head.identity != shownItem?.identity)) return false
        BubblePreviewPolicy.suppressOnPromotion(head)
        phase = Phase.Dismissing
        transitioning = bubble
        rememberPosition(bubble)
        dismissPreview(animated = false)
        bubble.dismiss()
        handler.postDelayed({
            if (transitioning === bubble) transitioning = null
            windows.forgetBubble(bubble)
            phase = Phase.Idle
            showHead()
        }, TRANSITION_DELAY_MS)
        return true
    }

    /** 设置变更后队首没有变化：外观、吸附能力、堆叠计数、内容卡与停留参数按新设置刷新。 */
    fun refreshShownHeadForSettings(previous: BubbleSettings, updated: BubbleSettings) {
        val head = queue.head ?: return
        val bubble = windows.bubble ?: return
        // 「大小 / 图标大小 / 装饰动效」滑条实时生效：不必等下一气泡。
        bubble.applyAppearance(
            bubblePercent = updated.sizePercent,
            iconPercent = updated.iconPercent,
            continuousMotion = updated.continuousMotion,
        )
        // 「角标大小」滑条实时生效：未读数量徽标与应用角标一起等比缩放。
        bubble.applyBadgeSizePercent(updated.badgePercent)
        // 「只通知」等开关实时变化时，吸附能力也要跟着当前条目重算。
        applyItemPolicy(bubble, head)
        // 剪枝可能移除了队列中的非队首条目，堆叠计数需要同步刷新。
        updateChildren()
        // 「内容浮层」关闭或「通知模式」开启后，已经展示的内容卡不再满足门禁，立即收回。
        if (windows.preview != null && !previewAllowedBySettings(head)) {
            dismissPreview(animated = false)
        }
        val timeout = timeoutFor(queue.head)
        bubble.updateTimeout(timeout.seconds, timeout.dim, timeout.dismiss, timeout.notice)
        if (BubblePreviewPolicy.shouldReplayOnSettingsChange(
                previewActiveBefore = previous.previewActive,
                previewActiveAfter = updated.previewActive,
                edgeOnlyBefore = previous.previewEdgeOnly,
                edgeOnlyAfter = updated.previewEdgeOnly,
                bubbleVisible = bubble.isAttached() &&
                    transitioning == null &&
                    phase != Phase.Dismissing &&
                    shownItem?.identity == head.identity,
                docked = bubble.isDocked(),
                previewVisible = windows.preview != null,
                previewEligible = head.previewEligible,
            )
        ) {
            handler.post { showPreview() }
        }
    }

    /**
     * 当前设置下该条目是否允许展示内容卡。
     *
     * 只看设置决定的闸门（「内容浮层」/「通知模式」），忽略「已有内容卡」等运行期状态，
     * 供设置变更时收回已经展示的内容卡。
     */
    private fun previewAllowedBySettings(item: BubbleItem): Boolean =
        BubblePreviewPolicy.skipReason(
            previewActive = settings.previewActiveFor(item.suggestionId != null),
            isCall = item.isCall,
            noticeOnly = noticeOnlyFor(item),
            previewExists = false,
            stackOpen = false,
            deviceLocked = false,
            hasContent = true,
            previewConsumed = false,
        ) == null

    /** 新建气泡窗口或切换通知内容时同步能否贴边的能力：普通通知可以贴边，即时建议与「只通知」不可以。 */
    private fun applyItemPolicy(bubble: BubbleSurfaceView, item: BubbleItem) {
        bubble.setDockingEnabled(
            BubbleDockPolicy.dockingAllowed(
                noticeOnly = noticeOnlyFor(item),
                isSuggestion = item.suggestionId != null,
            ),
        )
    }

    private companion object {
        /** 气泡退场后到展示下一条之间的间隔。 */
        const val TRANSITION_DELAY_MS = 240L
        /** 气泡出现后到首次尝试展示内容卡的延迟。 */
        const val INITIAL_PREVIEW_DELAY_MS = 40L
        /** 屏幕点亮后到重新尝试展示内容卡的延迟。 */
        const val SCREEN_ON_PREVIEW_DELAY_MS = 180L
    }
}

/**
 * 堆叠：队列里有多条气泡时，展开成一排供用户选择。
 *
 * 堆叠的次序就是队列的次序（最新到达的在前），最多展示 [MAX_STACK_ITEMS] 条，条目、图标与角标一一对应。
 * 模块侧主动收起的堆叠视图会被记录，其迟到的收起回调只恢复气泡可见性。
 *
 * @param access 协调器提供的共享状态与动作入口。
 */
internal class BubbleCoordinatorStack(
    private val context: Context,
    private val access: BubbleCoordinatorAccess,
) {
    /**
     * 模块侧主动收起的堆叠视图。
     *
     * 收起后队列可能已经入队新条目，迟到的收起回调若再执行 consumeAfterInteraction 与 promoteInPlace，
     * 会消费掉新条目的首次内容卡资格，因此这类回调只恢复气泡可见性。
     * 有界保留：回调丢失时不会泄漏视图引用。
     */
    private val moduleDismissedStacks = ArrayDeque<BubbleStackOverlay>()

    private val queue: BubbleQueue get() = access.queue
    private val windows: BubbleWindowHost get() = access.windows
    private val settings: BubbleSettings get() = access.currentSettings
    private val payloads: BubblePayloadFactory get() = access.payloads

    /** 把队列前部的条目展开成一排；只有一条时不展开。 */
    fun expandStack() {
        val bubble = windows.bubble ?: return
        val source = queue.snapshot().take(MAX_STACK_ITEMS)
        if (source.size <= 1) return
        // 点按气泡、长按、上滑展开堆叠都算用户已经交互：当前队列不再自动弹出内容卡。
        BubblePreviewPolicy.consumeAfterInteraction(queue.snapshot())
        access.dismissPreview(animated = true)
        // 条目、图标、角标必须一一对应：取不到图标的条目整条跳过，
        // 不能只过滤图标列表（下标会错位，点击会命中其它条目）。
        val items = ArrayList<BubbleItem>(source.size)
        val icons = ArrayList<Drawable>(source.size)
        val badges = ArrayList<Drawable?>(source.size)
        for (item in source) {
            val icon = payloads.clone(item.payload.icon) ?: continue
            items.add(item)
            icons.add(icon)
            // 展开后每个条目都带上应用角标：一排相同的应用图标（几条链接全是同一个图标）
            // 没有角标就分不出是哪个应用。
            badges.add(payloads.clone(access.payloadBadge(item)))
        }
        if (items.isEmpty()) return
        val overlay =
            BubbleStackOverlay(
                context,
                icons,
                badges,
                BubbleStackAppearance(
                    bubbleScale = settings.sizePercent / 100f,
                    iconScale = settings.iconPercent / 100f,
                    badgeScale = BubbleBadgeGeometry.scaleForPercent(settings.badgePercent),
                    animate = settings.continuousMotion,
                ),
                bubble.getCoreBounds(),
                bubble.alpha,
                { index -> openStackItem(items, index) },
                { collapsed -> onStackCollapsed(collapsed) },
            )
        if (windows.showStack(overlay)) {
            bubble.setStackExpanded(true)
            bubble.visibility = View.INVISIBLE
        }
    }

    /**
     * 点开堆叠里的一个条目：只移除并打开该条目，其它气泡保留，但整队都不再自动弹出内容卡。
     */
    private fun openStackItem(items: MutableList<BubbleItem>, index: Int) {
        val item = items.getOrNull(index) ?: return
        val bubble = windows.bubble
        BubblePreviewPolicy.consumeAfterInteraction(queue.snapshot())
        queue.remove(item.notificationKey)
        access.syncForegroundPolling()
        access.runItemAction(item)
        updateChildren()
        // 被打开的条目不应继续留在这一排上：列表与队列各删一条，其余重新排位。
        items.removeAt(index)
        if (queue.head == null) {
            // 全部选择完毕：这一排没有剩余内容，收回堆叠并一并收掉气泡。
            dismissStack()
            access.clearShownItem()
            bubble?.let {
                it.setStackExpanded(false)
                it.visibility = View.VISIBLE
                it.dismiss()
            }
            return
        }
        // 只选中了一个条目：这一排保持展开，用户可以继续点击下一条目。
        // 收起动画本身会掉帧，也会中断展开中的特效，因此选中单个条目不触发收起。
        windows.removeStackItem(index)
    }

    /** 堆叠自行收起（点空白、空闲）或被模块侧收起后的回调。 */
    private fun onStackCollapsed(overlay: BubbleStackOverlay) {
        // 堆叠不是由模块侧收起时，必须在这里按身份清掉引用；
        // 否则 windows.stack 一直非空，之后所有内容卡都会以 SKIP_STACK 被跳过。
        // 已经被新堆叠替换时旧回调会迟到：不能改动新引用，也不能误弹内容卡。
        if (!windows.acceptsStackCollapse(overlay)) return
        windows.forgetStack(overlay)
        val moduleDismissed = moduleDismissedStacks.remove(overlay)
        val bubble = windows.bubble ?: return
        bubble.setStackExpanded(false)
        bubble.visibility = View.VISIBLE
        // 模块侧主动收起后的迟到回调只恢复可见性：队列可能已经入队新条目，
        // 此时消费或顶替会消费掉新条目的首次内容卡资格（槽空即接受的回调无法区分新旧队列）。
        if (moduleDismissed) return
        val head = queue.head
        if (head == null) {
            access.clearShownItem()
            bubble.dismiss()
            return
        }
        // 堆叠收起是用户交互的结果：收起后顶上的气泡不能再自动展开内容卡。
        BubblePreviewPolicy.consumeAfterInteraction(queue.snapshot())
        access.promoteInPlace(bubble, head)
    }

    /** 模块侧主动收起堆叠；被收起的视图记入 [moduleDismissedStacks]。 */
    fun dismissStack() {
        windows.stack?.let { overlay ->
            moduleDismissedStacks.addLast(overlay)
            while (moduleDismissedStacks.size > MAX_MODULE_DISMISSED_STACKS) {
                moduleDismissedStacks.removeFirst()
            }
        }
        windows.dismissStack()
    }

    /** 队列里不止一条时在气泡上显示堆叠计数，否则不显示。 */
    fun updateChildren() {
        val bubble = windows.bubble ?: return
        val items = queue.snapshot()
        bubble.setStackCount(if (items.size > 1) items.size else 0)
    }

    private companion object {
        /** 堆叠最多展示的条目数。 */
        const val MAX_STACK_ITEMS = 6
        /** 模块侧收起堆叠后等待迟到回调的视图上限：回调丢失时按先进先出丢弃，防止泄漏。 */
        const val MAX_MODULE_DISMISSED_STACKS = 4
    }
}

/**
 * 内容卡：在气泡旁挂载通知内容浮层，并让锚点跟随气泡。
 *
 * 是否展示由 [BubblePreviewPolicy] 的门禁决定，这里只读取运行期状态、构造视图并处理点击与收回。
 *
 * @param access 协调器提供的共享状态与动作入口。
 */
internal class BubbleCoordinatorPreview(
    private val context: Context,
    private val access: BubbleCoordinatorAccess,
) {
    private val handler: Handler get() = access.handler
    private val queue: BubbleQueue get() = access.queue
    private val windows: BubbleWindowHost get() = access.windows
    private val settings: BubbleSettings get() = access.currentSettings
    private val statusTicker: StatusTickerController? get() = access.statusTicker

    /** 内容卡展示期间反复执行：把内容卡的锚点同步到气泡的当前位置。 */
    private val anchorTick =
        object : Runnable {
            override fun run() {
                val preview = windows.preview ?: return
                val bubble = windows.bubble ?: return
                if (!bubble.isAttached()) return
                runCatching { preview.updateAnchor(bubble.previewAnchorBounds()) }
                handler.postDelayed(this, ANCHOR_TICK_MS)
            }
        }

    /** 按内容卡门禁展示队首的内容卡；被门禁跳过时记录门禁对应的日志码。 */
    fun showPreview() {
        // 退场中的窗口不挂内容卡：内容卡会锚在即将消失的气泡上，随动画一起被收掉。
        if (access.isDismissing) return
        val item = queue.head ?: return
        val bubble = windows.bubble ?: return
        // 「贴边浮层」不参与门禁：气泡从浮动位置出现时内容卡也要直接展示。
        val skip =
            BubblePreviewPolicy.skipReason(
                previewActive = settings.previewActiveFor(item.suggestionId != null),
                isCall = item.isCall,
                noticeOnly = access.noticeOnlyFor(item),
                previewExists = windows.preview != null,
                stackOpen = windows.stack != null,
                deviceLocked = access.deviceLocked(),
                hasContent = item.payload.hasContent,
                previewConsumed = !item.previewEligible,
            )
        if (skip != null) {
            access.log(skip.logCode, null)
            return
        }
        val preview =
            NotificationPreviewView(
                context,
                item.payload.appName,
                item.payload.title,
                item.payload.body,
                settings.previewAlpha,
                settings.previewAutoWidth,
                settings.previewWidthDp,
                settings.previewOverlayAlpha,
                settings.statusScrollSpeed,
            )
        preview.setOnPreviewClickListener {
            preview.dismiss()
            // 点内容卡也是点开通知：整队都视为已交互，滚动通知到此为止。
            BubblePreviewPolicy.consumeAfterInteraction(queue.snapshot())
            statusTicker?.stopFor(item.notificationKey)
            if (queue.head?.identity == item.identity) {
                access.activateHead(burst = false)
            } else {
                queue.remove(item.notificationKey)
                access.syncForegroundPolling()
                access.updateChildren()
                access.runItemAction(item)
            }
        }
        preview.setOnDismissedListener {
            // 提前收回（点按、更换队首、气泡被收回）也要恢复气泡计时；已经恢复过则不会重排。
            bubble.resumeTimeout()
            statusTicker?.endPreview(preview)
            windows.forgetPreview(preview)
            val current = windows.bubble
            if (current === bubble) {
                bubble.playPreviewAbsorb()
                bubble.setLandingAnimationSuppressed(false)
                val head = queue.head
                if (head != null && head.identity != item.identity) {
                    bubble.setIconAnimated(head.payload.icon)
                    bubble.setAppBadge(access.payloadBadge(head))
                }
            }
        }
        // 内容卡展开期间气泡不计时；短正文确认后或长正文滚动完毕后由 settled 回调恢复。
        bubble.suspendTimeout()
        preview.setOnContentSettledListener { bubble.resumeTimeout() }
        preview.setKeepAlive(item.isCall)
        bubble.setLandingAnimationSuppressed(true)
        if (!windows.showPreview(preview, bubble.previewAnchorBounds(), settings.previewPosition)) {
            windows.forgetPreview(preview)
            bubble.resumeTimeout()
            bubble.setLandingAnimationSuppressed(false)
            access.log("BUBBLE_PREVIEW_REJECTED", preview.getShowError())
            return
        }
        statusTicker?.beginPreview(preview, item.identity)
        handler.removeCallbacks(anchorTick)
        handler.post(anchorTick)
        access.log(
            "BUBBLE_PREVIEW_SHOWN_" + item.packageName + (if (item.isCall) "_call" else "_dwell3s"),
            null,
        )
    }

    /** 收回内容卡并恢复气泡的落地动画；没有内容卡时不做处理。 */
    fun dismissPreview(animated: Boolean) {
        handler.removeCallbacks(anchorTick)
        windows.dismissPreview(animated)
        windows.bubble?.setLandingAnimationSuppressed(false)
    }

    private companion object {
        /** 内容卡展示期间同步锚点的间隔。 */
        const val ANCHOR_TICK_MS = 150L
    }
}
