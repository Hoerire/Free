package io.github.hoerire.free.hook

import io.github.hoerire.free.log.VerboseLog
import android.view.InputDevice
import android.view.MotionEvent
import io.github.hoerire.free.gesture.CornerGestureEngine
import io.github.hoerire.free.gesture.CornerGestureRuntime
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

    /** 形状判定：连续「内向单调递增」的帧数，以及上一帧的内向位移。 */
    private var monotonic = 0
    private var lastInward = -1f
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
                            // 两种时机接管：
                            // 1. 扇形真的激活了（协调器置位）——兜底，保证菜单必然拿到流；
                            // 2. 形状判定通过（下面）——提前接管，减少下层应用看到的位移（穿透）。
                            if (CornerGestureRuntime.active) {
                                claim(event, 0f, 0f, 0f, "ACTIVE")
                            } else {
                                val metrics =
                                    android.content.res.Resources.getSystem().displayMetrics
                                val density = metrics.density
                                val moved =
                                    kotlin.math.hypot(event.rawX - downX, event.rawY - downY)
                                val isLeftSide = downX <= metrics.widthPixels / 2f
                                val inward =
                                    if (isLeftSide) event.rawX - downX else downX - event.rawX
                                val upward = downY - event.rawY
                                // 方向带：纯上滑（系统回桌面）与近乎水平（列表/进度条）都不算。
                                val inBand =
                                    inward > 0f &&
                                        upward <= inward * VERTICAL_UPWARD_RATIO &&
                                        upward >= inward * CornerGestureEngine.MIN_UPWARD_RATIO
                                if (!inBand) {
                                    monotonic = 0
                                    lastInward = -1f
                                    return@intercept chain.proceed()
                                }
                                // 单调性：点按的抖动是来回震荡的，内向位移不会连续多帧递增。
                                if (inward > lastInward + 0.5f) monotonic++ else monotonic = 0
                                lastInward = inward
                                if (monotonic >= SHAPE_MONOTONIC_SAMPLES &&
                                    inward >= density * SHAPE_INWARD_DP
                                ) {
                                    claim(event, moved, inward, upward, "SHAPE")
                                }
                            }
                        }
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        val wasSuppressing = suppressing
                        reset()
                        // 本流已经结束：把运行时状态一并收掉，避免异常路径下一直停在「手势进行中」。
                        if (wasSuppressing) CornerGestureRuntime.active = false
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
        // 版本指纹：日志里出现这一行，才能确定跑的是「输入统一门禁」这版。
        ModuleLog.info("CORNER_INPUT_GATE_BUILD_2313")
    }

    private fun reset() {
        suppressing = false
        armedInTrigger = false
        downX = 0f
        downY = 0f
        monotonic = 0
        lastInward = -1f
    }

    /** 确认是角区手势，接管剩下的流；形状判定通过时同步置位运行时状态。 */
    private fun claim(event: MotionEvent, moved: Float, inward: Float, upward: Float, why: String) {
        suppressing = true
        if (why == "SHAPE") CornerGestureRuntime.active = true
        if (VerboseLog.enabled) {
            ModuleLog.debug("Free") {
                "UAH_CLAIM_" + why + "_at" + moved.toInt() + "PX" +
                    "_in" + inward.toInt() + "_up" + upward.toInt() +
                    "_x" + event.rawX.toInt() + "_y" + event.rawY.toInt()
            }
        }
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
         * 形状判定的最小内向位移（dp）。
         *
         * 约等于应用的 touchSlop，接管后下层最多收到这么多位移（几乎看不出滑动）。
         */
        const val SHAPE_INWARD_DP = 8f

        /**
         * 形状判定要求连续多少帧「内向单调递增」。
         *
         * 点按的抖动是来回震荡的，内向位移不会连续多帧递增；真手势一定是单调的。
         */
        const val SHAPE_MONOTONIC_SAMPLES = 3

        /** 与 CornerGestureEngine 一致：向上位移超过向内位移这个倍数就当系统上滑。 */
        const val VERTICAL_UPWARD_RATIO = 3f

        const val RECEIVER_CLASS =
            "com.android.server.oplus.uah.util.OplusUAwareInputHelper\$UahExInputEventReceiver"
    }
}