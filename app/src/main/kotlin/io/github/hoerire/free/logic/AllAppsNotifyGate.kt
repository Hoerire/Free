package io.github.hoerire.free.logic

/**
 * 适配器刷新请求的合并状态：同一时刻最多投递一次刷新，一次刷新消费此前积累的全部请求。
 *
 * 恢复模块顺序会在短时间内多次请求刷新，逐次 notify 会让列表在可见期间反复重建；
 * 因此已有刷新在队列中时只记录请求，不再重复投递。
 *
 * 只在主线程读写，不做线程同步。
 */
internal class AllAppsNotifyGate {
    /** 是否有尚未执行的刷新请求。 */
    var pending: Boolean = false
        private set

    /** 刷新是否已投递到主线程队列且尚未开始执行。 */
    var posting: Boolean = false
        private set

    /** 记录一次刷新请求；需要投递刷新时返回 true，已有刷新在队列中时返回 false。 */
    fun request(): Boolean {
        pending = true
        if (posting) return false
        posting = true
        return true
    }

    /** 刷新开始执行：此后的请求可以再次投递。 */
    fun beginFlush() {
        posting = false
    }

    /** 刷新确实执行时清除待处理标志。 */
    fun consume() {
        pending = false
    }

    /** 面板关闭：丢弃尚未执行的刷新请求。 */
    fun reset() {
        pending = false
        posting = false
    }
}
