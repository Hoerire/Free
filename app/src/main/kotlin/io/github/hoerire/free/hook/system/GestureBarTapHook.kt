package io.github.hoerire.free.hook.system

import android.app.BroadcastOptions
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.logic.window.GestureBarRules
import io.github.hoerire.free.platform.coloros.core.ColorOsPlatform
import io.github.hoerire.free.runtime.OemReflection
import io.github.hoerire.free.runtime.ProcessConfiguration
import kotlin.math.sqrt

/**
 * 「手势横条·轻击」的 SystemUI 侧识别与转发。
 *
 * ## 挂接点（本机 ColorOS 17 反编译确认）
 *
 * 横条由 SystemUI 的 `OplusNavigationHandle` 绘制并接收底部手势区触摸：
 * `SideGestureDetector` → `OplusNavigationHandle.handleValidTouchEvent(MotionEvent)`
 * → `NavigationGestureDetector.onTouchEvent(MotionEvent)`。系统原生长按（800ms，识屏/一键问屏）
 * 在监听器 `OplusNavigationHandle$1/$2.onLongPress`，**轻击没有原生动作**（两个监听器都未实现
 * onSingleTapUp/onSingleTapConfirmed；`handleValidTouchEvent` 在 UP/CANCEL 只取消长按并复位动画）。
 * 因此这里不额外挂方法，而是由 [NavigationHandleImmersiveHook] 已有的 `handleValidTouchEvent`
 * 钩子在原方法执行后转发每条触摸：
 *
 * - 只观察，不改变原触摸链路：上滑回桌面、上滑停顿多任务、左右返回与沉浸显隐全部照旧；
 * - 按下（ACTION_DOWN）后读取系统刚算好的 `inGestureXRange` 并记录按下点/时间；
 * - 抬起（ACTION_UP）按 [GestureBarRules.isTap] 判断轻击（单指、≤300ms、位移≤touchSlop），
 *   再按 [GestureBarRules.systemUiReject] 做 SystemUI 预门禁；
 * - 沉浸开启且横条隐藏时：沉浸钩子照常恢复显示，本次轻击**直接触发**动作（不再要求第二次）；
 * - 门禁通过则发 [ModulePreferences.ACTION_GESTURE_BAR_TAP] 广播给 system_server，并记录日志；
 *   未命中/被门禁拒绝只记调试码，不广播。
 *
 * ## 为什么不在 SystemUI 按前台包名提前拒绝
 *
 * 真机 events 实测：底部横条触摸也落在桌面/最近任务的「上滑」手势输入监视区，ACTION_DOWN 后
 * 数毫秒系统会把桌面/最近任务任务（task 2）短暂前置（`wm_focused_root_task ... startExistingRecents`），
 * 直到 ACTION_UP 判定为轻击后约 12ms 才把当前应用任务重新前置。轻击抬起瞬间读到的前台包名
 * 因此是过渡态的桌面，不是真实前台；SystemUI 预门禁只做模块/选项/沉浸隐藏态首次触摸/横条范围/
 * 熄屏/锁屏这些进程内可靠判断，其余一律放行广播（fail-open），由 system_server 用权威任务树
 * 复核并短延迟等待过渡态结束。
 *
 * 原生长按（≥800ms）超过轻击时长，仍由系统处理，不被本识别拦截；短轻击也不会触发长按。
 */
internal class GestureBarTapHook(private val configuration: ProcessConfiguration) {
    private var tracking = false
    private var downRawX = 0f
    private var downRawY = 0f
    private var downTime = 0L
    private var downInBar = false
    private var touchSlopPx = 0f
    private var lastTriggerAt = 0L

    /** 由 [NavigationHandleImmersiveHook] 的 handleValidTouchEvent 钩子转发（原方法已执行）。 */
    fun onHandleTouch(handle: View, event: MotionEvent) {
        val snapshot = configuration.snapshot
        if (!ColorOsPlatform.isGestureFeaturesSupported || !snapshot.enabled) {
            reset()
            return
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> onDown(handle, event)
            MotionEvent.ACTION_MOVE -> onMove(event)
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_POINTER_UP -> reset()
            MotionEvent.ACTION_UP -> onUp(handle, event, snapshot)
            MotionEvent.ACTION_CANCEL -> reset()
        }
    }

    private fun onDown(handle: View, event: MotionEvent) {
        reset()
        if (event.pointerCount != 1) return
        if (event.getToolType(0) != MotionEvent.TOOL_TYPE_FINGER) return
        if (!event.isFromSource(InputDevice.SOURCE_TOUCHSCREEN)) return
        downRawX = event.rawX
        downRawY = event.rawY
        downTime = event.eventTime
        // 原方法刚在 ACTION_DOWN 上按横条 View 横向范围写好 inGestureXRange，沿用系统口径。
        downInBar = OemReflection.readField(handle, "inGestureXRange") as? Boolean ?: false
        touchSlopPx = ViewConfiguration.get(handle.context).scaledTouchSlop.toFloat()
        tracking = true
    }

    private fun onMove(event: MotionEvent) {
        if (!tracking) return
        if (event.pointerCount != 1) {
            reset()
            return
        }
        val dx = event.rawX - downRawX
        val dy = event.rawY - downRawY
        if (dx * dx + dy * dy > touchSlopPx * touchSlopPx) reset()
    }

    private fun onUp(handle: View, event: MotionEvent, snapshot: io.github.hoerire.free.config.ModuleSettingsSnapshot) {
        if (!tracking) return
        val durationMs = event.eventTime - downTime
        val dx = event.rawX - downRawX
        val dy = event.rawY - downRawY
        val travelPx = sqrt(dx * dx + dy * dy)
        val tap =
            GestureBarRules.isTap(
                durationMs = durationMs,
                travelPx = travelPx,
                touchSlopPx = touchSlopPx,
                pointerCount = event.pointerCount,
                finger = event.getToolType(0) == MotionEvent.TOOL_TYPE_FINGER,
            )
        val inBar = downInBar
        reset()
        if (!tap) {
            ModuleLog.debug(ModuleLog.TAG) { "GESTURE_BAR_TAP_SKIP_NOT_TAP_d" + durationMs }
            return
        }
        val context = handle.context
        val keyguard =
            context.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked ?: return
        val interactive =
            context.getSystemService(PowerManager::class.java)?.isInteractive ?: return
        // 输入法可见/激活时不触发：键盘底部角落的轻触不能变成贴边/收窗/小窗切换。
        val imeVisible = runCatching { ImeWindowVisibility.isVisible(context) }.getOrDefault(false)
        val inputMethodActive =
            runCatching { ImeWindowVisibility.isActive(context) }.getOrDefault(false)
        val reject =
            GestureBarRules.systemUiReject(
                moduleEnabled = snapshot.enabled,
                action = snapshot.gestureBarTapAction,
                freeformSupported = ColorOsPlatform.isGestureFeaturesSupported,
                dockSupported = ColorOsPlatform.isGestureFeaturesSupported,
                screenInteractive = interactive,
                keyguardLocked = keyguard,
                inBarRange = inBar,
                imeVisible = imeVisible,
                inputMethodActive = inputMethodActive,
            )
        if (reject != null) {
            ModuleLog.debug(ModuleLog.TAG) { reject.noopCode }
            return
        }
        val now = SystemClock.uptimeMillis()
        val cooldownMs = GestureBarRules.triggerCooldownMs(snapshot.gestureBarTapAction)
        if (cooldownMs > 0L && now - lastTriggerAt < cooldownMs) {
            ModuleLog.debug(ModuleLog.TAG) { "GESTURE_BAR_TAP_SKIP_COOLDOWN" }
            return
        }
        lastTriggerAt = now
        if (!sendBroadcast(context)) {
            ModuleLog.warn("GESTURE_BAR_TAP_BROADCAST_FAILED", null)
            return
        }
        ModuleLog.info("GESTURE_BAR_TAP_TRIGGERED")
    }

    private fun reset() {
        tracking = false
        downInBar = false
    }

    /** 转发到 system_server 的广播接收器（ColorOsFreeformReceivers 校验发起方 UID 必须为 SystemUI）。 */
    private fun sendBroadcast(context: Context): Boolean =
        try {
            val options =
                BroadcastOptions.makeBasic()
                    .setShareIdentityEnabled(true)
                    .toBundle()
            context.sendBroadcast(
                Intent(ModulePreferences.ACTION_GESTURE_BAR_TAP),
                null,
                options,
            )
            true
        } catch (_: RuntimeException) {
            false
        }

    // 冷却与门禁口径统一在 GestureBarRules.triggerCooldownMs：
    // 贴边浮标 500ms 防连点/误触；自由浮窗 60ms 仅去抖同一次触摸/机械连击，
    // 连续轻击由 system_server 四态循环队列累计推进，不在 SystemUI 侧吞掉广播。
}
