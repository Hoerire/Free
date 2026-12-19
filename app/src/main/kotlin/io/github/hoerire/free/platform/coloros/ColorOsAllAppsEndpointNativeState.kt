package io.github.hoerire.free.platform.coloros

import android.util.Log
import io.github.hoerire.free.logic.AllAppsEndpointNativeState

/**
 * 宿主原生侧栏状态变化的接入：判定是否拦截宿主对主面板状态的写入，并在原生面板确实显示时中止模块会话。
 *
 * 拦截与中止的条件、日志码的组成见 logic/AllAppsEndpointNativeState；本类只读取当前会话与主面板状态并输出日志。
 * 同一个状态名连续到达时只输出一次日志。
 *
 * @param session 读取当前会话；每次调用都取最新值。
 * @param disposed 端点是否已释放。
 * @param expectedState 读取结构解析给出的全部应用面板状态名。
 * @param log 输出日志码。
 * @param cancel 中止当前会话。
 */
internal class ColorOsAllAppsEndpointNativeState(
    private val session: () -> ColorOsAllAppsEndpointSession?,
    private val disposed: () -> Boolean,
    private val expectedState: () -> String?,
    private val log: (Int, String, Throwable?) -> Unit,
    private val cancel: () -> Unit,
) {
    private var lastNativeState: String? = null

    /** 是否拦截宿主对主面板状态的写入。 */
    fun shouldSuppress(state: String?): Boolean =
        AllAppsEndpointNativeState.shouldSuppress(
            state = state,
            sessionActive = !disposed() && session() != null,
            expected = expectedState,
        )

    /** 主面板状态的写入被拦截之后调用。 */
    fun onSuppressed(state: String?) {
        val current = session() ?: return
        log(
            Log.INFO,
            AllAppsEndpointNativeState.suppressedCode(state, current.phase, current.content?.nativeStateName()),
            null,
        )
    }

    /** 宿主主面板状态写入完成之后调用。 */
    fun onNativeState(state: String?) {
        val current = session()
        val expected = expectedState()
        val mainState = current?.content?.nativeStateName()
        val hostAttached = current?.content?.hostAttached() == true
        if (state != lastNativeState) {
            lastNativeState = state
            log(
                Log.INFO,
                AllAppsEndpointNativeState.observedCode(state, current?.phase, mainState, expected, hostAttached),
                null,
            )
        }
        if (current == null || state == null) return
        // 浮标显示：原生侧栏处于收起态。
        // 仍在等待能力/视图就绪（Loading）时，状态变化可能只是侧栏收起/转场的中间态：
        // 只记录，交给会话推进在期限内等待回到 FLOAT_BAR_SHOWING，不立刻中止会话。
        if (!AllAppsEndpointNativeState.cancelsSession(state, current.phase)) return
        // allAppsState 已在 hook 层被拦截（shouldSuppressNativeState）；仍到这里说明原生窗口真的
        // 显示了全部应用面板，不能当成隐藏态放行，也不让两套面板并存。
        log(
            Log.WARN,
            AllAppsEndpointNativeState.cancelCode(state, current.phase, mainState, expected, hostAttached),
            null,
        )
        cancel()
    }
}
