package io.github.hoerire.free.bubble

import android.content.Context
import android.media.AudioManager
import io.github.hoerire.free.logic.BubbleCallAudioTracker

/**
 * 来电挂断检测：队列里有通话气泡时，每 [POLL_INTERVAL_MS] 毫秒采样一次音频模式。
 *
 * 微信挂断后不撤销 VoIP 通知（日志显示其标志位一直为 ONGOING|INSISTENT、category=call），
 * 只依赖通知移除会让气泡一直留在屏幕上。是否判定挂断由 [BubbleCallAudioTracker] 决定。
 *
 * @param access 协调器提供的共享状态与动作入口。
 */
internal class BubbleCoordinatorCallWatch(
    private val context: Context,
    private val access: BubbleCoordinatorAccess,
) {
    private val audioManager by lazy {
        context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    }
    private var pollScheduled = false
    private val callAudio = BubbleCallAudioTracker()
    private val pollAction = Runnable { pollCallAudio() }

    /** 有通话气泡时开始采样；已经在采样时不重复安排。 */
    fun scheduleCallPoll() {
        if (pollScheduled) return
        pollScheduled = true
        access.handler.postDelayed(pollAction, POLL_INTERVAL_MS)
    }

    private fun pollCallAudio() {
        pollScheduled = false
        if (access.queue.snapshot().none { it.isCall }) {
            callAudio.reset()
            return
        }
        val mode = runCatching { audioManager?.mode }.getOrNull()
        val inCallAudio =
            mode == AudioManager.MODE_IN_COMMUNICATION ||
                mode == AudioManager.MODE_IN_CALL
        if (callAudio.sample(inCallAudio)) {
            access.endCallBubbles("audio_idle")
            return
        }
        pollScheduled = true
        access.handler.postDelayed(pollAction, POLL_INTERVAL_MS)
    }

    private companion object {
        /** 音频模式的采样间隔。 */
        const val POLL_INTERVAL_MS = 1_000L
    }
}
