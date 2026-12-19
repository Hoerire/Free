package io.github.hoerire.free.logic

/**
 * 来电音频模式的采样状态：判定通话是否已经挂断。
 *
 * 微信挂断后不撤销 VoIP 通知（日志显示其标志位一直为 ONGOING|INSISTENT、category=call），
 * 只依赖通知移除会让气泡一直留在屏幕上。通话期间 AudioManager.mode 是 IN_COMMUNICATION，
 * 挂断后回到 NORMAL。进入过通话音频模式之后，连续 [IDLE_SAMPLES_TO_END] 次采样都不在通话音频模式
 * 即判定挂断。
 *
 * 没有进入过通话音频模式时不判定挂断：来电在接听之前本来就不在通话音频模式中，否则响铃阶段的
 * 来电气泡会被当作已挂断收回。
 */
internal class BubbleCallAudioTracker {
    private var callAudioActive = false
    private var idleSamples = 0

    /**
     * 记录一次采样。
     *
     * @return 是否判定为挂断；判定挂断后状态复位。
     */
    fun sample(inCallAudio: Boolean): Boolean {
        if (inCallAudio) {
            callAudioActive = true
            idleSamples = 0
            return false
        }
        if (!callAudioActive) return false
        idleSamples++
        if (idleSamples < IDLE_SAMPLES_TO_END) return false
        reset()
        return true
    }

    /** 队列里已经没有通话气泡时清空状态。 */
    fun reset() {
        callAudioActive = false
        idleSamples = 0
    }

    private companion object {
        /** 连续多少次采样不在通话音频模式后判定挂断。 */
        const val IDLE_SAMPLES_TO_END = 2
    }
}
