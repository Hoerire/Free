package io.github.hoerire.free.bubble

import org.junit.Assert.*
import org.junit.Test
import io.github.hoerire.free.bubble.coordinator.BubbleIdentity
import io.github.hoerire.free.bubble.preview.PreviewTickerGate

class PreviewTickerGateTest {
    @Test fun previewBlocksEveryNotificationFromSameAppAndUser() {
        val gate = PreviewTickerGate()
        gate.begin(Any(), BubbleIdentity("app", 0, "first"))
        assertTrue(gate.blocks(BubbleIdentity("app", 0, "second")))
        assertFalse(gate.blocks(BubbleIdentity("other", 0, "first")))
        assertFalse(gate.blocks(BubbleIdentity("app", 999, "first")))
    }

    @Test fun dismissalAllowsFutureNotificationsAgain() {
        val gate = PreviewTickerGate()
        val owner = Any()
        val identity = BubbleIdentity("app", 0)
        gate.begin(owner, identity)
        gate.end(owner)
        assertFalse(gate.blocks(identity))
    }

    @Test fun delayedDismissalOfOldCardCannotUnblockNewCard() {
        val gate = PreviewTickerGate()
        val old = Any()
        val current = Any()
        gate.begin(old, BubbleIdentity("old", 0))
        gate.begin(current, BubbleIdentity("new", 0))
        gate.end(old)
        assertTrue(gate.blocks(BubbleIdentity("new", 0)))
        assertFalse(gate.blocks(BubbleIdentity("old", 0)))
    }
}
