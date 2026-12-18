package io.github.hoerire.free.hook

import io.github.hoerire.free.log.VerboseLog
import android.view.InputDevice
import android.view.MotionEvent
import io.github.hoerire.free.gesture.CornerTriggerRegion
import io.github.hoerire.free.log.ModuleLog
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule

/**
 * 在 system_server 的 UAH 输入通道上拦截底角触摸。
 *
 * ColorOS 17.5.4 起，桌面侧的 OplusBaseTouchInteractionService 被移除，手势判定搬到：
 * 目标类：com.android.server.oplus.uah.util.OplusUAwareInputHelper$UahExInputEventReceiver
 * 此处仅拦截接收器的 onInputEvent(InputEvent)，不跳过内部业务方法。
 * 落点在触发区内时跳过原方法，UAH 收不到这次触摸，系统的上滑/返回就不会启动。
 */
internal class UahInputSuppressor(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
    private val environment: ModuleEnvironmentState,
) {
    // 与协调器、SystemUI 抢流监视器共用同一套角区手势闸门（环境 + 黑名单 + 键盘暂停）。
    private val gate = CornerGestureGate(configuration, environment)
    @Volatile private var suppressing = false
    private val completion = InputEventCompletionGuard { error ->
        ModuleLog.warn("UAH_INPUT_COMPLETION_FAILED_DISABLED", error)
    }

    init {
        // 登记 system_server 内共享的环境实例（含前台包名观察），供其它抑制入口复用。
        CornerGestureGate.registerSharedEnvironment(environment)
    }

    fun install(loader: ClassLoader) {
        val type = runCatching { loader.loadClass(RECEIVER_CLASS) }.getOrNull()
        if (type == null) {
            ModuleLog.warn("UAH_RECEIVER_UNAVAILABLE")
            return
        }
        // 只接管 InputEventReceiver 的外层回调，避免跳过内部方法中的结算或异步转发。
        if (!android.view.InputEventReceiver::class.java.isAssignableFrom(type)) {
            ModuleLog.warn("UAH_RECEIVER_TYPE_UNSUPPORTED")
            return
        }
        val method = runCatching {
            type.getDeclaredMethod("onInputEvent", android.view.InputEvent::class.java)
                .apply { isAccessible = true }
        }.getOrNull()
        if (method == null || method.returnType != Void.TYPE) {
            ModuleLog.warn("UAH_CALLBACK_UNAVAILABLE")
            return
        }
        module
            .hook(method)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId("free.system.uah_input")
            .intercept { hookCall ->
                val event = hookCall.args.firstNotNullOfOrNull { it as? MotionEvent }
                    ?: return@intercept hookCall.proceed()
                val receiver = hookCall.thisObject as? android.view.InputEventReceiver
                    ?: return@intercept hookCall.proceed()
                val settings = configuration.snapshot
                if (completion.disabled || !settings.cornerInteractionActive) {
                    suppressing = false
                    return@intercept hookCall.proceed()
                }
                if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                    if (!gate.isAllowed(settings)) {
                        suppressing = false
                        return@intercept hookCall.proceed()
                    }
                } else if (!environment.isGestureAllowed()) {
                    suppressing = false
                    return@intercept hookCall.proceed()
                }
                if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                    suppressing = insideTrigger(event)
                    if (suppressing && VerboseLog.enabled) ModuleLog.info("UAH_SUPPRESS_DOWN")
                }
                val holding = suppressing
                if (event.actionMasked == MotionEvent.ACTION_UP ||
                    event.actionMasked == MotionEvent.ACTION_CANCEL
                ) {
                    suppressing = false
                }
                if (!holding) return@intercept hookCall.proceed()
                // 只有成功结算才能跳过系统回调；失败时禁用本接管路径并交还原始事件。
                if (completion.tryFinish { receiver.finishInputEvent(event, true) }) {
                    null
                } else {
                    suppressing = false
                    hookCall.proceed()
                }
            }
        ModuleLog.info("UAH_INPUT_HOOK_INSTALLED_onInputEvent")
    }

    private fun insideTrigger(event: MotionEvent): Boolean {
        if (!event.isFromSource(InputDevice.SOURCE_TOUCHSCREEN)) return false
        if (event.pointerCount != 1) return false
        if (event.getToolType(0) != MotionEvent.TOOL_TYPE_FINGER) return false
        val settings = configuration.snapshot
        // 「启用交互」关闭时不再拦截角区触摸，直接放行至下层。
        if (!settings.cornerInteractionActive) return false
        val metrics = android.content.res.Resources.getSystem().displayMetrics
        val width = metrics.widthPixels.toFloat()
        val height = metrics.heightPixels.toFloat()
        if (width <= 0f || height <= 0f) return false
        return CornerTriggerRegion.detectSide(
            x = event.rawX,
            y = event.rawY,
            displayWidth = width,
            displayHeight = height,
            radius = settings.cornerTriggerRangeDp * metrics.density,
            leftEnabled = settings.leftCornerEnabled,
            rightEnabled = settings.rightCornerEnabled,
        ) != null
    }

    private companion object {
        const val RECEIVER_CLASS =
            "com.android.server.oplus.uah.util.OplusUAwareInputHelper\$UahExInputEventReceiver"
    }
}