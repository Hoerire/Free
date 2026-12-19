package io.github.hoerire.free.logic

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.bubble.BubbleCallAudioTracker

class BubbleCallAudioRulesTest {
    @Test
    fun ringingNeverEndsTheCall() {
        val tracker = BubbleCallAudioTracker()
        // 接听之前不在通话音频模式：不能据此判定挂断。
        repeat(5) { assertFalse(tracker.sample(inCallAudio = false)) }
    }

    @Test
    fun callEndsAfterTwoIdleSamplesInARow() {
        val tracker = BubbleCallAudioTracker()
        assertFalse(tracker.sample(inCallAudio = true))
        assertFalse(tracker.sample(inCallAudio = false))
        assertTrue(tracker.sample(inCallAudio = false))
    }

    @Test
    fun returningToCallAudioRestartsTheIdleCount() {
        val tracker = BubbleCallAudioTracker()
        tracker.sample(inCallAudio = true)
        tracker.sample(inCallAudio = false)
        tracker.sample(inCallAudio = true)
        assertFalse(tracker.sample(inCallAudio = false))
        assertTrue(tracker.sample(inCallAudio = false))
    }

    @Test
    fun stateResetsAfterTheCallEndsOrWhenNoCallBubbleRemains() {
        val ended = BubbleCallAudioTracker()
        ended.sample(inCallAudio = true)
        assertTrue(ended.sample(inCallAudio = false) || ended.sample(inCallAudio = false))
        // 判定挂断后状态复位：需要重新进入通话音频模式才会再次判定。
        repeat(3) { assertFalse(ended.sample(inCallAudio = false)) }

        val reset = BubbleCallAudioTracker()
        reset.sample(inCallAudio = true)
        reset.reset()
        repeat(3) { assertFalse(reset.sample(inCallAudio = false)) }
    }
}
