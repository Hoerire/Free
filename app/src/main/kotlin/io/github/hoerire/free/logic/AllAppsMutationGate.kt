package io.github.hoerire.free.logic

/**
 * 适配器数据变化通知的合并状态：等待处理的通知只安排一次处理，处理时取最近一次通知的来源。
 *
 * 宿主重灌数据时通知成批到达（onChanged、ItemRangeChanged 等），逐个处理会重复改写列表；
 * 已有处理在等待时只更新来源，不重复投递。
 *
 * 只在主线程读写，不做线程同步。
 */
internal class AllAppsMutationGate {
    /** 是否已有等待处理的数据变化。 */
    var pending: Boolean = false
        private set

    /** 最近一次数据变化的来源，只用于诊断。 */
    var source: String = DEFAULT_SOURCE
        private set

    /** 记录一次数据变化；需要投递处理时返回 true，已有处理在等待时返回 false。 */
    fun offer(source: String): Boolean {
        this.source = source
        if (pending) return false
        pending = true
        return true
    }

    /** 处理开始执行：清除等待标志并返回最近一次数据变化的来源。 */
    fun take(): String {
        pending = false
        return source
    }

    /** 面板关闭：丢弃尚未处理的数据变化。 */
    fun reset() {
        pending = false
    }

    companion object {
        /** 还没有任何通知时的来源。 */
        const val DEFAULT_SOURCE = "NOTIFY"
    }
}
