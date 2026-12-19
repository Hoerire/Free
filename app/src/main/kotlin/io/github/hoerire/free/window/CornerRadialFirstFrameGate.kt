package io.github.hoerire.free.window

import android.os.SystemClock
import io.github.hoerire.free.log.ModuleLog
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * 等浮层的第一帧真正提交：入场动画以它为起点。
 *
 * 从应用返回桌面、收起键盘这类转场里，新加入的浮层窗口要等转场结束才参与合成。入场动画若从组合完成
 * 就开始计时，这段时间会被计入，浮层出现时已经展开完。窗口在转场里被挂着时 ViewRootImpl 不会绘制
 * （表面还没有效），所以帧提交回调恰好落在浮层真正出现在屏幕上的那一帧。
 *
 * @param shownAtUptime 浮层显示的时刻，只用于诊断日志。
 * @param windowState 窗口可见状态的描述，只用于诊断日志。
 */
internal class CornerRadialFirstFrameGate(
    private val registerFrameCommit: (Runnable) -> Unit,
    private val postDelayed: (Runnable, Long) -> Unit,
    private val removeCallbacks: (Runnable) -> Unit,
    private val shownAtUptime: () -> Long,
    private val windowState: () -> String,
) {
    /** 窗口真正把第一帧画进表面（并交给合成）的时刻；0 表示还没画出来。 */
    private var firstFrameCommittedAt = 0L

    /** 等第一帧画出来的协程；窗口还没参与合成时入场动画先挂在这里。 */
    private var waiter: CancellableContinuation<Unit>? = null

    /** 盯住第一帧提交；取不到回调（旧系统或非常规窗口）时，等待方由上限超时放行。 */
    fun watch() {
        try {
            registerFrameCommit(Runnable { onFirstFrameCommitted() })
        } catch (_: Throwable) {
            // 取不到帧提交回调时不做处理：等待方由 awaitFirstCommittedFrame 的上限超时放行。
        }
    }

    private fun onFirstFrameCommitted() {
        val timestamp = SystemClock.uptimeMillis()
        if (firstFrameCommittedAt == 0L) {
            firstFrameCommittedAt = timestamp
            ModuleLog.debug("ANIM") {
                "ANIM_FIRST_FRAME_COMMIT_+" + (timestamp - shownAtUptime()) + windowState()
            }
        }
        val pending = waiter
        waiter = null
        if (pending != null && pending.isActive) pending.resume(Unit)
    }

    /**
     * 挂到第一帧提交为止（最多等 [ENTRY_VISIBILITY_WAIT_CAP_MS]）。
     *
     * 用挂起而不是轮询：帧时钟在窗口不可见时可能被暂停，轮询会跟着停摆。
     */
    suspend fun awaitFirstCommittedFrame() {
        if (firstFrameCommittedAt != 0L) return
        suspendCancellableCoroutine<Unit> { continuation ->
            waiter = continuation
            val cap = Runnable {
                if (waiter === continuation) waiter = null
                ModuleLog.debug("ANIM") {
                    "ANIM_ENTRY_WAIT_TIMEOUT_+" + (SystemClock.uptimeMillis() - shownAtUptime())
                }
                if (continuation.isActive) continuation.resume(Unit)
            }
            postDelayed(cap, ENTRY_VISIBILITY_WAIT_CAP_MS)
            continuation.invokeOnCancellation {
                removeCallbacks(cap)
                if (waiter === continuation) waiter = null
            }
        }
    }

    /** 组合销毁时放掉挂起中的等待，不留一个不会再到来的挂起点。 */
    fun releaseWaiter() {
        waiter = null
    }

    private companion object {
        /** 等第一帧的上限（毫秒）：再久也不等，让动画起步也比把浮层冻在零进度好。 */
        const val ENTRY_VISIBILITY_WAIT_CAP_MS = 1200L
    }
}
