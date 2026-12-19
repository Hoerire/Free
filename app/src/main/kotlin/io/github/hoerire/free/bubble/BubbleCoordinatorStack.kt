package io.github.hoerire.free.bubble

import android.content.Context
import android.graphics.drawable.Drawable
import android.view.View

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
