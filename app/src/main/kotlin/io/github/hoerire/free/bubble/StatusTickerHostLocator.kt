package io.github.hoerire.free.bubble

import android.content.Context
import android.os.Handler
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import io.github.hoerire.free.config.KnownPackages
import io.github.hoerire.free.logic.TickerScanPolicy

/**
 * 滚动通知的状态栏容器定位：把挂钩或扫描取得的候选视图解析成状态栏容器。
 *
 * 候选视图有两个来源：[StatusTickerHooks] 报来的是主要来源；[ensureScanner] 发起的定时扫描用于
 * 挂钩尚未报来候选视图的时段，重试次数由 logic/TickerScanPolicy 限定。
 *
 * 窗口根视图经 WindowManagerGlobal 的公开方法取得，该类用 `Class.forName` 加载：
 * 它是框架公开类，不属于厂商私有成员，不走 runtime/OemReflection 的私有成员查找。
 */
internal class StatusTickerHostLocator(
    private val context: Context,
    private val handler: Handler,
    private val logger: (code: String, throwable: Throwable?) -> Unit,
    private val onLocated: (host: ViewGroup) -> Unit,
) {
    /** 已经解析出的状态栏容器；尚未定位时为 null。 */
    var host: ViewGroup? = null
        private set

    private var scannerAttempts = 0
    private val scanAction = Runnable { scanRoots() }

    /** 需要容器而尚未定位时发起扫描；每次发起都从第一次开始计重试次数。 */
    fun ensureScanner() {
        if (host != null) return
        scannerAttempts = 0
        handler.removeCallbacks(scanAction)
        handler.post(scanAction)
    }

    /** 滚动通知关闭时停止扫描。 */
    fun cancelScan() {
        handler.removeCallbacks(scanAction)
    }

    /** 取得一个候选视图：解析出状态栏容器后登记，并交给 [onLocated]。 */
    fun locate(candidate: View) {
        val host = runCatching { resolveHost(candidate) }.getOrNull() ?: return
        this.host = host
        onLocated(host)
    }

    /**
     * 从候选视图解析状态栏容器，依次取第一个可用的：
     * 状态栏内容区 → 左侧分组 → 时钟视图的父容器 → 候选视图自身。
     */
    private fun resolveHost(view: View): ViewGroup? {
        val candidate = (view as? ViewGroup) ?: return null
        val startId = systemUiResourceId("status_bar_start_side_content", "id")
        val contentId = systemUiResourceId("status_bar_contents", "id")
        val start = startId.takeIf { it != 0 }?.let { candidate.findViewById<View>(it) }
        val content = contentId.takeIf { it != 0 }?.let { candidate.findViewById<View>(it) }
        // 左侧分组（start-side）的宽度随时钟与通知图标的显隐而变化，滚动通知挂在它上面会随之伸缩；
        // 浮层同样受宿主边界裁剪。因此优先使用完整的状态栏内容区：右界固定为屏幕顶部正中间，
        // 不避让胶囊、挖孔与图标。首次 inflate 尚未测量时也保留这一选择，尺寸由后续布局补齐。
        val contentGroup =
            content as? ViewGroup
                ?: contentId.takeIf { it != 0 }
                    ?.let { candidate.rootView.findViewById<View>(it) as? ViewGroup }
        if (contentGroup != null) return contentGroup
        if (start is ViewGroup) return start
        // 资源名被系统改掉时，按时钟视图反查它的父容器。
        val clock = findClockView(candidate)
        return clock?.parent as? ViewGroup ?: candidate
    }

    /** 时钟视图：类名为 ClockView 的视图，或 tag、资源名为 clock 的文本视图。 */
    private fun findClockView(view: View): View? {
        runCatching {
            if (view.javaClass.simpleName == "ClockView") return view
        }
        if (view is TextView) {
            if (view.tag == "clock") return view
            val id = view.id
            if (id != View.NO_ID) {
                runCatching {
                    if (context.resources.getResourceEntryName(id) == "clock") return view
                }
            }
        }
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) {
                findClockView(view.getChildAt(index))?.let { return it }
            }
        }
        return null
    }

    /** 扫描全部窗口根视图；仍未定位且重试次数未用完时，按固定间隔再排一次。 */
    private fun scanRoots() {
        if (host != null) return
        runCatching {
            val global = Class.forName("android.view.WindowManagerGlobal")
            val instance = global.getMethod("getInstance").invoke(null) ?: return
            val views = global.getMethod("getWindowViews").invoke(instance)
            val list = views as? List<*> ?: return
            for (item in list) {
                val windowRoot = item as? View ?: continue
                locate(findStatusBarContents(windowRoot) ?: windowRoot)
            }
        }
            .onFailure { logger("STATUS_TICKER_SCAN_FAILED", it) }
        if (TickerScanPolicy.shouldRetry(host != null, scannerAttempts)) {
            scannerAttempts++
            handler.postDelayed(scanAction, TickerScanPolicy.SCAN_INTERVAL_MS)
        }
    }

    /** 视图子树中资源名为 status_bar_contents 的视图。 */
    private fun findStatusBarContents(view: View): View? {
        val id = systemUiResourceId("status_bar_contents", "id")
        if (id != 0) {
            runCatching { view.findViewById<View>(id) }.getOrNull()?.let { return it }
        }
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) {
                findStatusBarContents(view.getChildAt(index))?.let { return it }
            }
        }
        return null
    }

    private fun systemUiResourceId(name: String, type: String): Int =
        runCatching {
            context.resources.getIdentifier(name, type, KnownPackages.SYSTEM_UI)
        }.getOrDefault(0)
}
