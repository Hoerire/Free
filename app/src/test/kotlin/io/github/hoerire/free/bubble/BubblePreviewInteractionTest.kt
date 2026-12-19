package io.github.hoerire.free.bubble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.bubble.coordinator.BubblePayload
import io.github.hoerire.free.bubble.coordinator.BubbleItem
import io.github.hoerire.free.bubble.coordinator.BubbleIdentity
import io.github.hoerire.free.bubble.coordinator.BubblePreviewPolicy

class BubblePreviewInteractionTest {
    private fun item(pkg: String, key: String): BubbleItem =
        BubbleItem(
            identity = BubbleIdentity(pkg, 0, key),
            payload = BubblePayload(null, null, "app", "title", "body"),
            contentIntent = null,
        )

    private fun skipFor(item: BubbleItem): BubblePreviewPolicy.SkipReason? =
        BubblePreviewPolicy.skipReason(
            previewActive = true,
            isCall = false,
            noticeOnly = false,
            previewExists = false,
            stackOpen = false,
            deviceLocked = false,
            hasContent = true,
            previewConsumed = !item.previewEligible,
        )

    @Test
    fun newBubbleCanShowItsFirstContentCard() {
        val fresh = item("com.example.a", "k1")
        assertTrue(fresh.previewEligible)
        assertNull(skipFor(fresh))
    }

    @Test
    fun consumingOneInteractionStopsOtherBubblesWithoutRemovingThem() {
        val first = item("com.example.a", "k1")
        val second = item("com.example.b", "k2")
        val queue = listOf(first, second)
        assertNull(skipFor(first))
        assertNull(skipFor(second))

        // 用户点开/展开堆叠/点击其中一个气泡：当前队列都视为已交互。
        BubblePreviewPolicy.consumeAfterInteraction(queue)

        assertFalse(first.previewEligible)
        assertFalse(second.previewEligible)
        // 其它气泡不会因此被删除，仍留在队列里可手动点击。
        assertEquals(2, queue.size)
        assertEquals(BubblePreviewPolicy.SkipReason.CONSUMED, skipFor(first))
        assertEquals(BubblePreviewPolicy.SkipReason.CONSUMED, skipFor(second))

        // 之后新到达的通知是自己的新状态，仍可展示首次内容卡。
        val later = item("com.example.c", "k3")
        assertTrue(later.previewEligible)
        assertNull(skipFor(later))
    }

    @Test
    fun promotedOldBubbleDoesNotReplayPreview() {
        val head = item("com.example.a", "k1")
        val promoted = item("com.example.b", "k2")
        val waiting = item("com.example.c", "k3")
        BubblePreviewPolicy.suppressOnPromotion(promoted)
        assertFalse(promoted.previewEligible)
        assertTrue(head.previewEligible)
        assertTrue(waiting.previewEligible)
        assertEquals(BubblePreviewPolicy.SkipReason.CONSUMED, skipFor(promoted))
        // null 安全（队首被清空时）
        BubblePreviewPolicy.suppressOnPromotion(null)
    }

    @Test
    fun consumedBubbleDoesNotReplayWhenDockedOrSettingsChange() {
        val consumed = item("com.example.a", "k1")
        BubblePreviewPolicy.consumeAfterInteraction(listOf(consumed))
        val eligible = item("com.example.b", "k2")

        assertFalse(
            BubblePreviewPolicy.shouldReplayWhenDocked(
                edgeOnly = true,
                docked = true,
                previewVisible = false,
                previewEligible = consumed.previewEligible,
            ),
        )
        assertTrue(
            BubblePreviewPolicy.shouldReplayWhenDocked(
                edgeOnly = true,
                docked = true,
                previewVisible = false,
                previewEligible = eligible.previewEligible,
            ),
        )
        assertFalse(
            BubblePreviewPolicy.shouldReplayOnSettingsChange(
                previewActiveBefore = false,
                previewActiveAfter = true,
                edgeOnlyBefore = false,
                edgeOnlyAfter = false,
                bubbleVisible = true,
                docked = false,
                previewVisible = false,
                previewEligible = consumed.previewEligible,
            ),
        )
        assertTrue(
            BubblePreviewPolicy.shouldReplayOnSettingsChange(
                previewActiveBefore = false,
                previewActiveAfter = true,
                edgeOnlyBefore = false,
                edgeOnlyAfter = false,
                bubbleVisible = true,
                docked = false,
                previewVisible = false,
                previewEligible = eligible.previewEligible,
            ),
        )
    }
}
