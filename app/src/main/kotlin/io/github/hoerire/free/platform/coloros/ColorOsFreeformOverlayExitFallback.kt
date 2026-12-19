package io.github.hoerire.free.platform.coloros

import android.os.Handler
import io.github.hoerire.free.logic.RadialExitFallbackTracker
import io.github.hoerire.free.logic.RadialExitPolicy
import io.github.hoerire.free.window.CornerRadialOverlayView
import io.github.hoerire.free.window.SystemMotion

/**
 * 菜单浮层的退场兜底：正常退场动画结束会取消它；到期仍未收场时强制完成收场并移除窗口与触摸层。
 *
 * 收场方式与等待时长由 [RadialExitPolicy] 判定；本类只负责投递、令牌校验与调用宿主收场回调。
 *
 * @param handler 主线程 Handler；兜底回调经它投递。
 * @param currentOverlay 当前浮层；迟到的兜底不得操作已被替换的新窗口。
 * @param listener 浮层回调；组合层完成回调缺席时经它请求协调器收场。
 * @param trace 诊断日志出口。
 * @param logFailure 失败日志出口。
 * @param retractDurationMs 设置里的收回时长（毫秒）。
 * @param durationScale 系统动画时长缩放。
 * @param removeOverlay 宿主移除窗口与触摸层的入口。
 */
internal class ColorOsFreeformOverlayExitFallback(
    private val handler: Handler,
    private val currentOverlay: () -> CornerRadialOverlayView?,
    private val listener: CornerRadialOverlayView.Listener,
    private val trace: (String) -> Unit,
    private val logFailure: (String, Throwable) -> Unit,
    private val retractDurationMs: () -> Int,
    private val durationScale: () -> Float,
    private val removeOverlay: () -> Unit,
) {
    private val tracker = RadialExitFallbackTracker()

    private var target: CornerRadialOverlayView? = null

    private var token = 0L

    private val runnable = Runnable(::run)

    /** 布置兜底；已有兜底会被新的替换，时长判断见 [RadialExitPolicy.fallbackDelayMs]。 */
    fun arm() {
        val view = currentOverlay() ?: return
        target = view
        token = tracker.arm()
        handler.removeCallbacks(runnable)
        val delayMs =
            RadialExitPolicy.fallbackDelayMs(
                retractDurationMs = retractDurationMs(),
                durationScale = durationScale(),
            )
        handler.postDelayed(runnable, delayMs)
    }

    /** 浮层已正常移除或重新呼出：作废未触发的兜底。 */
    fun cancel() {
        handler.removeCallbacks(runnable)
        tracker.cancel()
        target = null
    }

    /** 兜底到点：先走组合层完成回调；缺席或失败时强制请求收场，仍残留则移除窗口与触摸层。 */
    private fun run() {
        val view = target ?: return
        target = null
        if (!tracker.isCurrent(token, currentOverlay() === view)) return
        trace("SYSTEM_OVERLAY_EXIT_FALLBACK")
        runCatching { view.completeRadialExit() }
            .onFailure { logFailure("SYSTEM_OVERLAY_EXIT_FALLBACK_FAILED", it) }
        if (currentOverlay() === view) {
            trace("SYSTEM_OVERLAY_EXIT_FALLBACK_FORCE")
            runCatching { listener.onDismissRequested() }
                .onFailure { logFailure("SYSTEM_OVERLAY_EXIT_FALLBACK_FAILED", it) }
        }
        if (currentOverlay() === view) removeOverlay()
    }
}
