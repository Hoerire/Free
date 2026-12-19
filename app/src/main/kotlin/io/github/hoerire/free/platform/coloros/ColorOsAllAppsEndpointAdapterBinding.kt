package io.github.hoerire.free.platform.coloros

import android.os.Handler
import android.os.Looper
import android.util.Log
import io.github.hoerire.free.logic.AllAppsEndpointAdapterSchedule
import io.github.hoerire.free.logic.AllAppsMutationGate

/**
 * 更多面板适配器的定位与绑定：把会话的内容页接到宿主面板 RecyclerView 实际挂载的适配器上。
 *
 * 宿主 getAllAppAdapter 是每次新建适配器的工厂，只有面板视图树里实际挂载的那一个值得绑定。
 * 会话的内容页创建、宿主创建适配器、面板窗口首帧三个时机先后不定，因此每个时机都重新核对实际挂载的适配器；
 * 适配器的创建晚于内容页就绪而错过创建通知时，按 logic/AllAppsEndpointAdapterSchedule 的间隔轮询补绑。
 *
 * 只在主线程执行；数据变化通知来自其它线程时投递到主线程。
 *
 * @param main 侧边栏进程的主线程 Handler。
 * @param session 读取当前会话；每次调用都取最新值。
 * @param disposed 端点是否已释放。
 * @param log 输出日志码。
 * @param safely 执行一个动作，抛出异常时记录日志并清理当前会话。
 * @param onEntryChosen 面板条目被点中后的处理；第一个实参为 true 表示执行第二个实参给出的动作之前必须先让面板不可见。
 */
internal class ColorOsAllAppsEndpointAdapterBinding(
    private val main: Handler,
    private val session: () -> ColorOsAllAppsEndpointSession?,
    private val disposed: () -> Boolean,
    private val log: (Int, String, Throwable?) -> Unit,
    private val safely: (() -> Unit) -> Unit,
    private val onEntryChosen: (ColorOsAllAppsEndpointSession, Boolean, () -> Unit) -> Unit,
) {
    /** 适配器通知方法的挂钩转发入口（观察者类是抽象类时用）。 */
    fun onAdapterDataChanged(adapter: Any?) {
        if (disposed() || adapter == null) return
        val current = session()
        val content = current?.content
        if (current == null || content == null) return
        val action = {
            safely {
                if (session() === current) content.onAdapterMutated(adapter, AllAppsMutationGate.DEFAULT_SOURCE)
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) action() else main.post(action)
    }

    /** 宿主创建适配器之后调用：确认它是面板视图树里挂载的适配器后再绑定。 */
    fun onAdapterCreated(view: Any?, adapter: Any?) {
        val current = session() ?: return
        if (adapter == null || current.content?.view !== view) return
        val content = current.content ?: return
        // 宿主 getAllAppAdapter 是每次新建适配器的工厂：等调用方同步 setAdapter 后，
        // 再确认它确实是面板 RecyclerView 上挂载的适配器，避免绑定到未显示的临时实例。
        main.post {
            if (session() !== current) return@post
            if (current.boundAdapter === adapter) return@post
            if (!content.isAdapterAttached(adapter)) return@post
            bindAdapter(current, adapter)
        }
    }

    /** 把适配器绑定到会话的内容页，条目点击经 [onEntryChosen] 转交会话。 */
    fun bindAdapter(current: ColorOsAllAppsEndpointSession, adapter: Any) {
        if (session() !== current || current.boundAdapter === adapter) return
        val content = current.content ?: return
        current.boundAdapter = adapter
        main.removeCallbacks(current.bindRetry)
        content.bindAdapter(adapter) { tool, execute ->
            safely { onEntryChosen(current, tool, execute) }
        }
    }

    /** 面板窗口真正显示后调用：以面板视图树里实际挂载的 RecyclerView 适配器为准再核对、绑定一次，
     * 确保 :ui 冷启动、重启或宿主重建适配器后的会话都绑定到可见适配器。 */
    fun bindOnWindowShown(current: ColorOsAllAppsEndpointSession) {
        val content = current.content
        val attached = runCatching { content?.existingAdapter() }.getOrNull()
        if (attached != null && attached !== current.boundAdapter) {
            bindAdapter(current, attached)
        }
        if (current.boundAdapter == null) {
            bindExistingAdapter(current)
            if (current.boundAdapter == null) {
                current.bindAttempt = 0
                main.postDelayed(current.bindRetry, SHOWN_BIND_RETRY_DELAY_MS)
            }
        } else {
            content?.onPanelShown()
        }
    }

    /** 主动通过 AllAppPanelView 的 adapter getter 取已存在的 adapter（含 :ui 进程重启后的会话）。 */
    private fun bindExistingAdapter(current: ColorOsAllAppsEndpointSession) {
        if (session() !== current || current.boundAdapter != null) return
        val content = current.content ?: return
        val adapter = runCatching { content.existingAdapter() }.getOrNull()
        if (adapter != null) bindAdapter(current, adapter)
    }

    /** 适配器创建可能晚于 prepare 且错过 hook：按递增间隔轮询 existingAdapter，直到绑定成功或次数用尽。 */
    fun bindFallback(current: ColorOsAllAppsEndpointSession) {
        if (session() !== current) return
        bindExistingAdapter(current)
        if (current.boundAdapter != null) return
        val attempt = current.bindAttempt
        val delayMs = AllAppsEndpointAdapterSchedule.fallbackDelayMs(attempt)
        if (delayMs == null) {
            log(
                Log.WARN,
                "ALL_APPS_BIND_FALLBACK_EXHAUSTED_PHASE_" + current.phase.name,
                null,
            )
            return
        }
        current.bindAttempt = attempt + 1
        main.postDelayed(current.bindRetry, delayMs)
    }

    private companion object {
        /** 窗口显示后仍未绑定适配器时，第一次补绑轮询的等待间隔。 */
        const val SHOWN_BIND_RETRY_DELAY_MS = 150L
    }
}
