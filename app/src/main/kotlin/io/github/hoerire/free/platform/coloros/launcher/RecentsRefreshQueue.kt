package io.github.hoerire.free.platform.coloros.launcher

import java.lang.ref.WeakReference

/** 仅桌面主线程。合并的是“需要再绑定”而非名单；真正绑定时再取当前代的有效快照。 */
internal class RecentsRefreshQueue<V : Any>(
    private val post: (Runnable) -> Boolean,
    private val attached: (V) -> Boolean,
    private val listen: (V, Boolean) -> Unit,
    private val reload: (V) -> Boolean,
    private val report: (String) -> Unit,
) : Runnable {
    private var current: WeakReference<V>? = null
    private var waiting = false
    private var posted = false
    private var pending = false
    private var failed = false

    fun changed() {
        if (failed) return
        pending = true
        enqueue()
    }

    /** 自然绑定已用最新名单（或已恢复不过滤）时，不必再请求同一次加载。 */
    fun bound(view: V, applied: Boolean) {
        if (failed) return
        if (current?.get() !== view) {
            unlisten()
            current = WeakReference(view)
        }
        if (!pending) return
        if (applied) {
            pending = false
            unlisten()
            report("BOUND")
        } else {
            enqueue()
        }
    }

    fun onAttach(view: V) {
        if (!waiting || current?.get() !== view) return
        unlisten()
        // 不在 attach 或绑定栈里重入 reloadIfNeeded；下一轮重新核对当前对象。
        enqueue()
    }

    private fun enqueue() {
        if (!posted) posted = post(this)
    }

    private fun unlisten() {
        if (!waiting) return
        waiting = false
        current?.get()?.let { listen(it, false) }
    }

    override fun run() {
        posted = false
        if (!pending) return
        val view = current?.get() ?: return report("WAIT_VIEW")
        if (!attached(view)) {
            if (!waiting) {
                listen(view, true)
                waiting = true
            }
            return report("WAIT_ATTACH")
        }
        unlisten()
        // 先消费，避免同步回绑再次触发加载；核验不通过不强刷，异常后仅保留自然绑定。
        pending = false
        val requested = runCatching { reload(view) }.getOrElse {
            failed = true
            pending = false
            return report("FAILED")
        }
        report(if (requested) "REQUESTED" else "SKIP_GUARD")
    }
}
