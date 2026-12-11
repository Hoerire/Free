package io.github.hoerire.free.hook

import io.github.hoerire.free.log.VerboseLog
import android.view.InputDevice
import android.view.MotionEvent
import io.github.hoerire.free.gesture.CornerGestureEngine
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
    /** 已经接管这条流（后续 MOVE/UP 不再交给 UAH）。 */
    @Volatile private var suppressing = false

    /** 这一次按下的落点在触发区内；还没确认是手势前不吞任何事件。 */
    private var armedInTrigger = false
    private var downX = 0f
    private var downY = 0f
    private val completion = InputEventCompletionGuard { error ->
        ModuleLog.warn("UAH_INPUT_COMPLETION_FAILED_DISABLED", error)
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
            .intercept { chain ->
                val event = chain.args.firstNotNullOfOrNull { it as? MotionEvent }
                    ?: return@intercept chain.proceed()
                val receiver = chain.thisObject as? android.view.InputEventReceiver
                    ?: return@intercept chain.proceed()
                if (completion.disabled || !configuration.snapshot.cornerInteractionActive ||
                    !environment.isGestureAllowed()
                ) {
                    reset()
                    return@intercept chain.proceed()
                }
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        // 按下**不吞**：先让 UAH 正常收到，点按才不会被这一层吞掉。
                        // 只有随后确认是角区手势（有位移）才接管剩下的流。
                        reset()
                        armedInTrigger = insideTrigger(event)
                        downX = event.rawX
                        downY = event.rawY
                        if (VerboseLog.enabled) {
                            ModuleLog.debug("Free") {
                                "UAH_TOUCH_DOWN_" + (if (armedInTrigger) "IN" else "OUT") +
                                    "_x" + event.rawX.toInt() + "_y" + event.rawY.toInt() +
                                    "_pc" + event.pointerCount
                            }
                        }
                        return@intercept chain.proceed()
                    }
                    MotionEvent.ACTION_MOVE -> {
                        if (!suppressing) {
                            if (!armedInTrigger) return@intercept chain.proceed()
                            // 确认是角区手势才接管：位移够大、而且要「往里斜着」推。
                            // 只看总位移是不够的：实测用户的点按抖动到过 13～22px
                            //（3dp 在 4.3 密度上就是 13px），按下就被接管，
                            // UAH 这条链后面的抬手/重投递全断，表现就是「要点好几次」。
                            val density =
                                android.content.res.Resources.getSystem().displayMetrics.density
                            val moved = kotlin.math.hypot(event.rawX - downX, event.rawY - downY)
                            if (moved < density * CLAIM_MOVE_DP) {
                                return@intercept chain.proceed()
                            }
                            val width =
                                android.content.res.Resources.getSystem().displayMetrics.widthPixels
                            val isLeftSide = downX <= width / 2f
                            val inward =
                                if (isLeftSide) event.rawX - downX else downX - event.rawX
                            val upward = downY - event.rawY
                            if (inward < density * CLAIM_INWARD_DP) {
                                return@intercept chain.proceed()
                            }
                            // 纯上滑是系统的回桌面/最近任务；纯横拖是列表、进度条。
                            if (upward > inward * VERTICAL_UPWARD_RATIO) {
                                return@intercept chain.proceed()
                            }
                            if (upward < inward * CornerGestureEngine.MIN_UPWARD_RATIO) {
                                return@intercept chain.proceed()
                            }
                            suppressing = true
                            if (VerboseLog.enabled) {
                                ModuleLog.debug("Free") {
                                    "UAH_CLAIM_AT_" + moved.toInt() + "PX" +
                                        "_in" + inward.toInt() + "_up" + upward.toInt() +
                                        "_x" + event.rawX.toInt() + "_y" + event.rawY.toInt()
                                }
                            }
                        }
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        val wasSuppressing = suppressing
                        reset()
                        if (!wasSuppressing) return@intercept chain.proceed()
                        // 已经接管过这条流：抬手同样不再交给 UAH。
                        if (completion.tryFinish { receiver.finishInputEvent(event, true) }) {
                            return@intercept null
                        }
                        return@intercept chain.proceed()
                    }
                }
                if (!suppressing) return@intercept chain.proceed()
                // 只有成功结算才能跳过系统回调；失败时禁用本接管路径并交还原始事件。
                if (completion.tryFinish { receiver.finishInputEvent(event, true) }) {
                    null
                } else {
                    reset()
                    chain.proceed()
                }
            }
        ModuleLog.info("UAH_INPUT_HOOK_INSTALLED_onInputEvent")
    }

    private fun reset() {
        suppressing = false
        armedInTrigger = false
        downX = 0f
        downY = 0f
    }

    private fun insideTrigger(event: MotionEvent): Boolean {
        if (!event.isFromSource(InputDevice.SOURCE_TOUCHSCREEN)) return false
        if (event.pointerCount != 1) return false
        if (event.getToolType(0) != MotionEvent.TOOL_TYPE_FINGER) return false
        val settings = configuration.snapshot
        // 「启用交互」关掉时不再吞角区触摸，直接放行给下层。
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
        /**
         * 接管 UAH 流的最小总位移（dp）。
         *
         * 3dp 太小：高密度机型上只有十几个像素，用户点按时的手抖就会被当成手势接管，
         * UAH 后面的抬手/重投递全断，表现为「要点好几次」。6dp 在 4.3 密度上约 26px，
         * 仍小于系统手势自己的 touchSlop（8dp≈35px），不会让系统先抢走。
         */
        const val CLAIM_MOVE_DP = 6f

        /** 接管要求的最小「内向」位移（dp）：角区手势是往里斜推，横向蹭、竖向划都不接管。 */
        const val CLAIM_INWARD_DP = 5f

        /** 与 CornerGestureEngine 一致：向上位移超过向内位移这个倍数就当系统上滑。 */
        const val VERTICAL_UPWARD_RATIO = 3f

        const val RECEIVER_CLASS =
            "com.android.server.oplus.uah.util.OplusUAwareInputHelper\$UahExInputEventReceiver"
    }
}