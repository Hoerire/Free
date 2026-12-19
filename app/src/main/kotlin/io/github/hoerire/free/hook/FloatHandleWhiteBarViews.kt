package io.github.hoerire.free.hook

import android.os.Handler
import android.view.View
import java.lang.ref.WeakReference
import java.util.WeakHashMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 贴边浮标视图的登记表：记下见过的视图与各自所在线程的 Handler，设置变更时据此把处理逐个投递回视图。
 *
 * 设置从关到开时，已经收起的贴边浮标要立刻换成白条，不能等到下一次交互，因此见过的视图都要留有 Handler。
 * 贴边浮标视图位于 system_server 的 android.ui 线程，而设置变更的回调来自广播线程；
 * 日志显示线程错误会直接以 CalledFromWrongThreadException 终止 system_server。
 * 本实现因此不直接触碰视图，只把处理投递到视图自身的 Handler。
 */
internal class FloatHandleWhiteBarViews {

    /** 已登记过的贴边浮标视图：每个视图只登记一次。 */
    private val seen = WeakHashMap<Any, Boolean>()

    /** 已登记的贴边浮标视图及其 Handler；设置变更的回调在广播线程上遍历，因此使用写时复制列表。 */
    private val tracked = CopyOnWriteArrayList<TrackedView>()

    /**
     * 登记视图及其所在线程的 Handler；只在视图自身的 UI 线程（钩子回调）里调用。
     *
     * 登记新视图时一并移除已回收的视图：列表只增不减会随窗口重建累积条目。
     */
    fun remember(view: Any) {
        if (seen[view] == true) return
        val uiHandler = (view as? View)?.handler ?: return
        seen[view] = true
        tracked.removeIf { it.ref.get() == null }
        tracked += TrackedView(WeakReference(view), uiHandler)
    }

    /**
     * 把 [action] 投递到每个已登记视图自身的线程，每个视图投递一次。
     * 视图已回收时移除它的登记，不再投递。
     */
    fun postToEach(action: (view: Any) -> Unit) {
        for (entry in tracked) {
            val view = entry.ref.get()
            if (view == null) {
                tracked.remove(entry)
                continue
            }
            entry.handler.post { action(view) }
        }
    }

    /** 一个贴边浮标视图与它所在线程的 Handler；跨线程回调只经这个 Handler 投递。 */
    private class TrackedView(val ref: WeakReference<Any>, val handler: Handler)
}
