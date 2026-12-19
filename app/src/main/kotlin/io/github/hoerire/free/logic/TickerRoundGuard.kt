package io.github.hoerire.free.logic

/**
 * 滚动轮次令牌：只认最新一轮的结束回调。
 *
 * 浮层的结束回调是异步投递的。stopFor 停掉旧一轮并接续新一轮之后，旧一轮迟到的回调如果照常生效，
 * 会抹掉新一轮的身份并消费排队项，表现为 stopFor 停不下来、同一条通知的去重与内容卡的互斥失效。
 * 每一轮领取新令牌，回调只在令牌仍是当前一轮时生效。
 */
internal class TickerRoundGuard {
    private var current = 0

    /** 开始新一轮，返回该轮的令牌。 */
    fun newRound(): Int = ++current

    /** 作废当前一轮的回调，但不开始新一轮：用于排队项需要保留到状态栏容器定位之后的场景。 */
    fun invalidate() {
        current++
    }

    /** [token] 是否属于当前一轮。 */
    fun isCurrent(token: Int): Boolean = token == current
}
