package io.github.hoerire.free.bubble

/** 绑定实际内容卡实例，避免旧卡片的延迟关闭解除新卡片的屏蔽。 */
internal class PreviewTickerGate {
    private var owner: Any? = null
    private var identity: BubbleIdentity? = null

    fun begin(owner: Any, identity: BubbleIdentity) {
        this.owner = owner
        this.identity = identity
    }

    fun end(owner: Any) {
        if (this.owner !== owner) return
        this.owner = null
        identity = null
    }

    fun blocks(candidate: BubbleIdentity): Boolean = identity?.let {
        it.packageName == candidate.packageName && it.userId == candidate.userId
    } == true
}
