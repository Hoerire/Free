package io.github.hoerire.free.bubble

/**
 * 单槽浮层引用（纯逻辑，可在 JVM 单测里直接验证）。
 *
 * 协调器只通过窗口宿主持有「当前这一张」浮层。浮层自己收起（堆叠行点空白 / 空闲超时）
 * 时会异步回调协调器，所以宿主必须能在回调里按身份清掉引用；否则引用会永久指向已经
 * 离开 WindowManager 的旧视图，后续内容卡会一直按「堆叠仍展开」被跳过。
 *
 * 回调只应处理仍属于本槽的视图：被宿主主动收掉（[remove] 已清空）或仍是当前视图时
 * 接受；若槽位已经换成了更新的视图，旧视图迟到的回调不能再清掉新引用。
 */
internal class BubbleOverlaySlot<T : Any> {
    var current: T? = null
        private set

    fun install(view: T) {
        current = view
    }

    fun forget(view: T) {
        if (current === view) current = null
    }

    fun remove(): T? {
        val view = current
        current = null
        return view
    }

    fun acceptsCollapse(view: T): Boolean = current == null || current === view
}
