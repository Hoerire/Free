package io.github.hoerire.free.platform.coloros

import android.content.Context
import android.os.Handler
import android.view.MotionEvent
import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.gesture.AdaptiveCornerGestureConfig
import io.github.hoerire.free.gesture.CornerSide
import io.github.hoerire.free.gesture.CornerTriggerRegion
import io.github.hoerire.free.logic.FreeformPilferDecision
import io.github.hoerire.free.logic.FreeformPilferTracker
import io.github.hoerire.free.logic.FreeformPointerSample
import io.github.hoerire.free.runtime.ModuleEnvironmentState

/**
 * 监视线程上的事件分发：system_server 输入监视器收到的每一帧指针事件先到这里。
 *
 * 分发顺序固定，前一环节接手后不再进入后续环节：
 * - 桌面返回手势接手的指针流整条放行给系统：不抢流、不注入取消，SystemUI 的原生侧滑预览继续收到事件；
 * - 桌面「上下滑动」命中时由监视器抢流，桌面收到 CANCEL、不会停在半开抽屉；
 * - 其余事件先喂给原始指针流（浮动窗口手势、菜单外点击、角区归属），再回答「这一帧抢不抢」。
 *
 * 抢流判定的状态机在 logic/FreeformPilferTracker，本实现只读取设置、环境与指针位置。
 *
 * 线程：只在本进程的输入监视器线程上运行。监视器必须建在本进程：抢流抢下的只是这一条监视器通道，
 * 事件继续投递给本进程。这里不执行浮层操作：菜单之外的按下经 Handler 投递到主线程，
 * 角区指针流交给输入通道排队、在主线程消费。
 *
 * @param windowGestures 浮动窗口手势（长按静音、双击放大）；与底角手势互不影响，先看它。
 * @param desktopGestures 桌面返回手势与桌面「上下滑动」的识别。
 * @param pointerChannel 输入通道；底角起手的指针流经它排队。
 * @param gestureSession 底角手势会话；抢流成功时记下待消费的激活，指针流被桌面手势接手时丢弃它。
 * @param handler 主线程的 Handler；菜单之外的按下经它投递。
 * @param currentSettings 协调器的设置快照；每次读取都取最新值。
 * @param touchSlop 系统的 touchSlop（像素），抢流判定的手势参数输入之一。
 */
internal class ColorOsFreeformMonitorDispatch(
    private val context: Context,
    private val environment: ModuleEnvironmentState,
    private val windowGestures: ColorOsWindowGestures,
    private val desktopGestures: ColorOsFreeformDesktopGestures,
    private val pointerChannel: ColorOsFreeformPointerChannel,
    private val gestureSession: ColorOsFreeformGestureSession,
    private val overlayHost: ColorOsFreeformOverlayHost,
    private val handler: Handler,
    private val debug: (String) -> Unit,
    private val currentSettings: () -> ModuleSettingsSnapshot,
    private val touchSlop: Float,
) {
    /** 设置快照与协调器共用：每次读取都取最新值。 */
    private val lastSettings: ModuleSettingsSnapshot get() = currentSettings()

    /** 当前这条指针流是不是从底角起手的；监视线程读写。 */
    @Volatile private var cornerStream = false

    /** 与菜单引擎分开的一份抢流判定实例：只在监视线程同步运行，专门回答「这一帧能不能抢流」。 */
    private val pilferTracker = FreeformPilferTracker()

    /**
     * 输入监视器收到的一帧指针事件；只在监视线程调用，返回这一帧是否抢流。
     *
     * 桌面返回手势优先：桌面没有返回目标，系统不会开始返回手势，需要本进程补认。
     * 桌面路径全程不抢流、不注入取消：SystemUI 的原生侧滑预览继续收到事件，由系统
     * 照常维持与收起。越过阈值的那一帧就做前置校验并立即执行动作（与手势内一致），
     * 之后只清理、不重复触发。从桌面路径接手的整条指针流都归它（[ColorOsFreeformDesktopGestures.desktopBackStream]），
     * 即使中途因前置条件失效退出跟踪，也不再落到底角逻辑或抢流：抢流会立即取消系统原生预览。
     */
    internal fun onMonitorEvent(event: MotionEvent, generation: Long): Boolean {
        val action = event.actionMasked
        if (action == MotionEvent.ACTION_DOWN) {
            desktopGestures.desktopBackStream = false
            // 每次新的按下都从干净状态开始：桌面返回手势接手的流不能残留桌面上下滑状态。
            desktopGestures.desktopSwipeTracker.reset()
        }
        val desktopBackWasActive = desktopGestures.desktopBackTracker.isActive
        desktopGestures.handleDesktopBackSwipe(event)
        val ownsDesktopStream =
            desktopGestures.desktopBackStream || desktopBackWasActive || desktopGestures.desktopBackTracker.isActive
        if (ownsDesktopStream) {
            if (!desktopGestures.desktopBackStream) {
                debug("DESKTOP_BACK_SWIPE_STREAM_OWNED")
                // 丢弃上一次可能残留的角区抢流状态，避免任何后续帧误触发抢流。
                pilferTracker.reset()
                gestureSession.dropPilferState()
            }
            desktopGestures.desktopBackStream =
                action != MotionEvent.ACTION_UP && action != MotionEvent.ACTION_CANCEL
            return false
        }
        if (desktopGestures.handleDesktopVSwipe(event)) {
            // 桌面「上下滑动」命中：由监视器抢流，桌面收到 CANCEL、不会停在半开抽屉。
            return true
        }
        // 先喂原始流（窗口手势 / 菜单外点击 / 角区归属），再回答"这一帧抢不抢"。
        handleRawPointer(event, generation)
        return shouldStartPilfer(event)
    }

    /** 这条指针流归桌面返回手势：放弃它的底角归属，后续事件不再复制进指针队列。 */
    internal fun releaseCornerStream() {
        cornerStream = false
    }

    /**
     * 这次按下是否落在底角手势的热区内。
     *
     * 只用来决定「这条流要不要继续处理」，与菜单引擎判定用同一套参数，两边的判断因此一致。
     * 必须在监视线程调用，避免每帧都跨线程。
     *
     * @param margin 放大半径的倍数：桌面返回手势的禁区比扇形热区再外扩一圈，
     *   斜着起手时手指在边缘抖动也不会落进底角手势的判定。
     */
    internal fun isInCornerZone(event: MotionEvent, margin: Float = 1f): Boolean {
        val settings = lastSettings
        // 底角手势关闭时角区不再属于菜单：输入监视器可能仍在（为桌面返回手势、长按静音保留），
        // 但这批事件不该被当成菜单手势复制进队列。
        if (!settings.cornerInteractionActive) return false
        if (!environment.isGestureAllowed()) return false
        val metrics = context.resources.displayMetrics
        return CornerTriggerRegion.detectSide(
            x = event.x,
            y = event.y,
            displayWidth = metrics.widthPixels.toFloat(),
            displayHeight = metrics.heightPixels.toFloat(),
            radius = CornerTriggerRegion.radiusPx(settings.cornerTriggerRangeDp, metrics.density) * margin,
            leftEnabled = settings.leftCornerEnabled,
            rightEnabled = settings.rightCornerEnabled,
        ) != null
    }

    /** 原始指针流：浮动窗口手势、菜单外点击、角区归属都在这里判一次；只观察，不抢流。 */
    internal fun handleRawPointer(event: MotionEvent, generation: Long): Boolean {
        // 浮动窗口手势（长按静音、双击放大）：与底角手势互不影响，先看它。
        windowGestures.onEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            val overlay = overlayHost.overlay
            if (overlay != null) {
                // 菜单已经显示时，主窗口不可触摸，事件会穿透到下层应用：
                // 这里只是确认有没有点在菜单外面，用来关闭菜单。
                // 只对菜单做点空白关闭。「更多」面板的背景层不算菜单：面板是系统独立窗口，
                // 点空白与返回键由它自己处理；这里再收一次会在面板刚打开时
                // （面板打开后系统重发 DOWN）把背景层直接拆掉。
                if (overlay.isPanelHost() != true) {
                    val y = event.y
                    handler.post { gestureSession.handleOutsideTouch(y) }
                }
                cornerStream = false
            } else {
                // 区域归属只在 DOWN 判定一次，避免手指滑出角区后 MOVE 被放给应用。
                cornerStream = isInCornerZone(event)
            }
        }
        if (cornerStream) pointerChannel.enqueuePointerEvent(event, generation)
        // 旁观者从不抢流；返回 false 让系统继续按系统自身的路由分发。
        return false
    }

    /**
     * 这一帧是否抢流；只在监视线程调用。
     *
     * 抢流不可逆，必须等判定确认这是底角手势的斜向内推才抢，普通点击不能被一并抢走。
     * 判定只跟踪底角热区内的一次按下：底角手势关闭或手势环境不允许时，按下不开始判定，
     * 之后的移动都不会抢流。
     */
    private fun shouldStartPilfer(event: MotionEvent): Boolean =
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                pilferTracker.reset()
                val settings = lastSettings
                // 只有底角手势会抢流。底角手势关闭而输入监视器仍在（为桌面返回手势、长按静音保留）时，
                // 不能因为角落热区仍在就抢占应用的指针流：菜单不会呼出，该指针流随即被丢弃。
                if (!settings.cornerInteractionActive || !environment.isGestureAllowed()) {
                    false
                } else {
                    val metrics = context.resources.displayMetrics
                    val config =
                        AdaptiveCornerGestureConfig.create(
                            displayWidth = metrics.widthPixels.toFloat(),
                            displayHeight = metrics.heightPixels.toFloat(),
                            touchSlop = touchSlop,
                            density = metrics.density,
                            triggerRangeDp = settings.cornerTriggerRangeDp,
                            leftEnabled = settings.leftCornerEnabled,
                            rightEnabled = settings.rightCornerEnabled,
                        )
                    pilferTracker.begin(event.getPointerId(0), event.x, event.y, config)
                    false
                }
            }
            MotionEvent.ACTION_MOVE ->
                when (val decision = pilferTracker.move { primaryPointerOf(event) }) {
                    FreeformPilferDecision.Hold -> false
                    is FreeformPilferDecision.TakeAtFirstMove -> {
                        // 诊断：抢流这一刻手指已经移动了多远。数值大说明应用在抢流前就收到了足够的位移。
                        gestureSession.logFirstPilfer(decision.movedPx)
                        // 抢流即激活：记下角侧与原始落点，系统重发的按下到达时直接呼出菜单，
                        // 不再等后续 MOVE 攒位移；等移动攒够激活阈值对快速轻扫来不及。
                        gestureSession.markPilferTaken(
                            side = if (decision.leftSide) CornerSide.Left else CornerSide.Right,
                            x = decision.originX,
                            y = decision.originY,
                        )
                        true
                    }
                    FreeformPilferDecision.ActivatedByMovement -> true
                }
            else -> {
                pilferTracker.reset()
                false
            }
        }

    /** 首根手指此刻的位置：按下时的那根手指在事件里的索引与坐标。 */
    private fun primaryPointerOf(event: MotionEvent): FreeformPointerSample {
        val index = event.findPointerIndex(event.getPointerId(0)).coerceAtLeast(0)
        return FreeformPointerSample(
            pointerId = event.getPointerId(index),
            pointerCount = event.pointerCount,
            x = event.getX(index),
            y = event.getY(index),
        )
    }
}
