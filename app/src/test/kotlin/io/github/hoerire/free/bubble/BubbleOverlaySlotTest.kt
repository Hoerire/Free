package io.github.hoerire.free.bubble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.bubble.coordinator.BubbleOverlaySlot
import io.github.hoerire.free.bubble.coordinator.BubblePreviewPolicy

class BubbleOverlaySlotTest {
    private fun previewSkip(stackOpen: Boolean): BubblePreviewPolicy.SkipReason? =
        BubblePreviewPolicy.skipReason(
            previewActive = true,
            isCall = false,
            noticeOnly = false,
            previewExists = false,
            stackOpen = stackOpen,
            deviceLocked = false,
            hasContent = true,
        )

    @Test
    fun selfCollapsedStackIsForgottenAndPreviewCanShowAgain() {
        val slot = BubbleOverlaySlot<Any>()
        val stack = Any()
        slot.install(stack)
        // 堆叠展开期间内容卡按既有规则跳过。
        assertEquals(BubblePreviewPolicy.SkipReason.STACK, previewSkip(slot.current != null))
        // 堆叠行自行收起（点空白/空闲超时）回调时按身份清掉引用。
        assertTrue(slot.acceptsCollapse(stack))
        slot.forget(stack)
        assertNull(slot.current)
        // 之后的新通知/贴边补弹不再被陈旧引用拦住。
        assertNull(previewSkip(slot.current != null))
    }

    @Test
    fun staleCollapseFromReplacedStackDoesNotDropNewStack() {
        val slot = BubbleOverlaySlot<Any>()
        val oldStack = Any()
        val newStack = Any()
        slot.install(oldStack)
        val dismissed = slot.remove()
        assertSame(oldStack, dismissed)
        assertNull(slot.current)
        // 旧堆叠退场动画期间新堆叠已经挂出。
        slot.install(newStack)
        assertFalse(slot.acceptsCollapse(oldStack))
        slot.forget(oldStack)
        assertSame(newStack, slot.current)
        // 宿主主动 dismissStack 后回调仍可继续处理（此时槽位已清空）。
        slot.remove()
        assertTrue(slot.acceptsCollapse(newStack))
    }
}
