package io.github.hoerire.free.platform.coloros

import android.content.Context
import android.os.Handler
import android.os.SystemClock
import android.util.Log
import android.view.MotionEvent
import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.gesture.AdaptiveCornerGestureConfig
import io.github.hoerire.free.gesture.CornerGestureConfig
import io.github.hoerire.free.gesture.CornerGestureEngine
import io.github.hoerire.free.gesture.CornerSide
import io.github.hoerire.free.gesture.GestureAction
import io.github.hoerire.free.logic.FreeformCancelWatch
import io.github.hoerire.free.logic.FreeformEngineFeed
import io.github.hoerire.free.logic.FreeformGestureEnginePolicy
import io.github.hoerire.free.logic.FreeformGestureEventPolicy
import io.github.hoerire.free.logic.FreeformGestureSessionState
import io.github.hoerire.free.logic.FreeformOverlayGeometry
import io.github.hoerire.free.logic.FreeformPointerAction
import io.github.hoerire.free.logic.FreeformPointerSample
import io.github.hoerire.free.logic.RadialHitRules
import io.github.hoerire.free.logic.RadialReleaseTarget
import io.github.hoerire.free.logic.RadialTouchRegionAction
import io.github.hoerire.free.platform.coloros.ColorOsFreeformPointerChannel.QueuedPointerEvent
import io.github.hoerire.free.runtime.ModuleEnvironmentState
import io.github.hoerire.free.window.CornerRadialOverlayView
import io.github.hoerire.free.window.CornerTouchRegionView

/**
 * 底角手势会话：从底角按下到抬手之间的状态机，以及指针队列的消费。
 *
 * 会话状态的迁移规则、取消观察窗与交给菜单引擎的规则在 logic/FreeformGestureSession；
 * 本实现读取设置、手势环境与浮层状态，驱动菜单引擎，并按引擎给出的动作操作菜单浮层。
 *
 * 线程：指针队列在主线程逐条处理，[processPointerEvent]、[handlePointerEvent] 与各条收场路径
 * 都只在主线程运行，浮层操作因此直接执行，不再投递。监视器线程只经 [markPilferTaken]、
 * [logFirstPilfer] 与 [dropPilferState] 触碰「抢流即激活」的落点与抢流诊断标记：
 * 这两项由主线程与监视线程共同读写且不加锁，主线程在会话推进与收场时复位，
 * 监视线程上的抢流判定（ColorOsFreeformMonitorDispatch）在命中时写入。
 *
 * @param handler 主线程的 Handler；取消观察窗的到期通知经它延迟投递。
 * @param environment 环境监视器；用来判断手势环境是否允许。
 * @param gate 手势环境门禁；按下时的环境校验与手势进行中的动态复查。
 * @param pointerChannel 输入通道；判断排队事件是否仍然有效，并在放弃一条流之后停止复制它。
 * @param overlayHost 菜单浮层的宿主；激活时创建浮层，收场时移除。
 * @param touchRegion 触摸窗口；菜单之外的按下是否关闭菜单由它的手势区高度划界。
 * @param currentSettings 协调器的设置快照；每次读取都取最新值。
 * @param touchSlop 系统的 touchSlop（像素），手势参数的输入之一。
 * @param onGestureStarted 新的按下开始了一轮手势，菜单会话的代次随之递增。
 * @param onEnvironmentUnavailable 环境监视器不可用时的重试，由调用方限频并投递到主线程。
 * @param onProcessingFailed 指针事件处理抛出异常后的收场，输入通道随之注销。
 */
internal class ColorOsFreeformGestureSession(
    private val context: Context,
    private val handler: Handler,
    private val environment: ModuleEnvironmentState,
    private val gate: ColorOsFreeformEnvironmentGate,
    private val pointerChannel: ColorOsFreeformPointerChannel,
    private val overlayHost: ColorOsFreeformOverlayHost,
    private val touchRegion: ColorOsFreeformTouchRegion,
    private val logger: (priority: Int, code: String, throwable: Throwable?) -> Unit,
    private val debug: (String) -> Unit,
    private val trace: (String) -> Unit,
    private val currentSettings: () -> ModuleSettingsSnapshot,
    private val touchSlop: Float,
    private val onGestureStarted: () -> Unit,
    private val onEnvironmentUnavailable: () -> Unit,
    private val onProcessingFailed: () -> Unit,
) {
    /** 设置快照与协调器共用：每次读取都取最新值。 */
    private val lastSettings: ModuleSettingsSnapshot get() = currentSettings()

    /** 当前菜单浮层；窗口的创建与移除在 [ColorOsFreeformOverlayHost]，这里只读。 */
    private val overlay: CornerRadialOverlayView?
        get() = overlayHost.overlay

    /** 菜单引擎：判定底角斜推是否激活、更新选中项、提交或取消。 */
    private val gestureEngine = CornerGestureEngine()

    /** 会话状态；迁移规则在 [FreeformGestureSessionState]。 */
    private val state = FreeformGestureSessionState()

    /** 抢流后的取消观察窗。 */
    private val cancelWatch = FreeformCancelWatch()

    /** 抢流即激活：抢流成功那刻的角侧与原始落点，系统重发的按下到达时消费。监视器线程写，主线程读。 */
    private var pilferActivateSide: CornerSide? = null

    private var pilferActivateX = 0f

    private var pilferActivateY = 0f

    /** 本条手势是否已经输出过抢流诊断，防止每帧重复打点；监视器线程与主线程读写。 */
    private var pilferLoggedThisGesture = false

    /** 主线程处理一条排队的指针事件。 */
    internal fun processPointerEvent(queued: QueuedPointerEvent) {
        val event = queued.event
        try {
            if (!pointerChannel.isCurrent(queued.generation)) return
            if (event.actionMasked != MotionEvent.ACTION_DOWN && !pointerChannel.shouldForward(queued.stream)) return
            if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                onGestureStarted()
            }
            handlePointerEvent(event)
            if (!shouldKeepPointerStream()) {
                state.revokeEnvironmentApproval()
                state.releaseGestureConfig()
                pointerChannel.ignore(queued.stream)
            }
        } catch (caught: RuntimeException) {
            gestureEngine.cancel()
            overlayHost.removeOverlay()
            onProcessingFailed()
            logger(Log.ERROR, "SYSTEM_POINTER_PROCESSING_FAILED", caught)
        } finally {
            event.recycle()
        }
    }

    /** 这条指针流的后续事件是否还要继续复制给菜单引擎。 */
    private fun shouldKeepPointerStream(): Boolean =
        FreeformGestureEventPolicy.keepsPointerStream(state.environmentApproved, gestureEngine.phase)

    /** 监视线程：抢流成功，记下角侧与原始落点，系统重发的按下到达时直接呼出菜单。 */
    internal fun markPilferTaken(side: CornerSide, x: Float, y: Float) {
        pilferActivateSide = side
        pilferActivateX = x
        pilferActivateY = y
    }

    /**
     * 监视线程：抢流诊断只在本条手势第一次抢准时输出一次。
     *
     * 抢流成功后判定实例仍停在「已按下」，每一帧移动都会再次进入抢流判定；
     * 每次进入都输出会让单条手势产生数百行日志，并带来每帧的字符串开销。
     */
    internal fun logFirstPilfer(movedPx: Float) {
        if (pilferLoggedThisGesture) return
        pilferLoggedThisGesture = true
        trace("SYSTEM_PILFER_AT_" + movedPx.toInt() + "PX")
    }

    /** 监视线程：这条指针流已由桌面返回手势接手，丢弃残留的抢流激活与诊断标记，后续帧不再误触发抢流。 */
    internal fun dropPilferState() {
        pilferLoggedThisGesture = false
        pilferActivateSide = null
    }

    private fun handlePointerEvent(event: MotionEvent) {
        val action = pointerActionOf(event.actionMasked)
        val isDown = action == FreeformPointerAction.Down
        val now = SystemClock.uptimeMillis()
        // 会话间隙保护：抢流后指针流被系统截断（没有抬手或取消）时，抢流会话会一直停在进行中，
        // 之后每一次新的按下都会被当成「抢流后系统重发的按下」，菜单无法再激活。
        // 只在新的按下时判定：手指按住不动挑选图标时，两次移动之间的间隔可以很长，
        // 在任意事件上按间隔复位会把仍在进行的手势当成已断开的流，表现为挑选过程中菜单失灵。
        if (isDown && state.isStaleSession(now)) {
            trace("SYSTEM_GESTURE_SESSION_RESET_STALE")
            state.endStaleSession()
            gestureEngine.cancel()
        }
        state.lastEventAt = now
        val settings = lastSettings
        // 「启用交互」关掉后彻底不响应底角手势：正在进行的这次也立刻收掉。
        if (!settings.radialInteractionEnabled) {
            if (isDown) {
                trace("SYSTEM_GESTURE_SKIPPED_RADIAL_OFF")
            }
            cancelActiveGesture()
            return
        }
        if (!pointerChannel.pointerRegistered || !environment.isGestureAllowed()) {
            if (isDown) {
                // 环境监视器可能启动时瞬时失败（内部已回滚、可重入）：随本次 DOWN 重试，
                // 不得一次失败后永久 ENV_UNAVAILABLE。
                if (environment.gestureBlockReason() == "ENV_UNAVAILABLE") onEnvironmentUnavailable()
                trace("SYSTEM_GESTURE_SKIPPED_ENV_" + environmentRejectionReason())
            }
            cancelActiveGesture()
            return
        }
        if (isDown && state.pilferSessionActive) {
            activateOnResentDown()
            return
        }
        if (isDown) {
            // 每次按下重置抢流诊断标记：本条手势的抢流诊断只输出第一次。
            pilferLoggedThisGesture = false
            // 按下这一行在诊断模式下无条件记录，每根手指只有一行，热路径负担可以忽略。
            // 把「屏蔽键盘」的两个输入一并输出：设置值与当前输入法可见性，
            // 用来定位「开关已打开但菜单仍呼出」时是哪一环没有生效。
            // 输入法可见性要走 WMS 反射链，先确认诊断模式开启再求值，
            // 否则每次按下都要为一条不会输出的日志执行整条反射。
            if (io.github.hoerire.free.log.VerboseLog.enabled) {
                trace(
                    "SYSTEM_GESTURE_DOWN_" + event.x.toInt() + "_" + event.y.toInt() +
                        "_kb" + lastSettings.pauseInKeyboard +
                        "_ime" + gate.isInputMethodVisible(),
                )
            }
            state.setEnvironmentApproved(gate.isGestureEnvironmentAllowed())
            if (!state.environmentApproved) {
                trace("SYSTEM_GESTURE_REJECTED_" + environmentRejectionReason())
                state.releaseGestureConfig()
                return
            }
        } else if (!state.environmentApproved) {
            return
        }
        if (overlay != null && !gate.isDynamicEnvironmentAllowed()) {
            state.revokeEnvironmentApproval()
            cancelActiveGesture()
            return
        }
        val metrics = context.resources.displayMetrics
        val config =
            if (isDown) {
                AdaptiveCornerGestureConfig.create(
                    displayWidth = metrics.widthPixels.toFloat(),
                    displayHeight = metrics.heightPixels.toFloat(),
                    touchSlop = touchSlop,
                    density = metrics.density,
                    triggerRangeDp = settings.cornerTriggerRangeDp,
                    leftEnabled = settings.leftCornerEnabled,
                    rightEnabled = settings.rightCornerEnabled,
                ).also { state.adoptGestureConfig(it) }
            } else {
                state.gestureConfig ?: return
            }
        val gestureAction = feedEngine(event, action, config)
        if (FreeformGestureEventPolicy.wakesCancelWatch(action)) cancelWatch.onActivity()
        if (gestureAction is GestureAction.Ignore) {
            debug("SYSTEM_GESTURE_IGNORE")
        }
        applyEngineAction(gestureAction)
        if (FreeformGestureEventPolicy.endsGesture(action)) state.endGesture()
    }

    /**
     * 抢流后系统重发的那次按下。
     *
     * 这次按下的坐标是手指当前位置，不是原始落点，因此不交给菜单引擎：引擎一旦重新按下，
     * 已积累的位移会被清零，激活阈值实际变成「从重发点起算」，短滑无法呼出菜单；
     * 引擎也不能复位：随后的取消会让整条流断开，菜单定格。
     *
     * 抢流即激活：抢流判定已经确认这是底角手势的斜向内推（方向判据在抢流时已经通过）。
     * 快速轻扫的移动流在抢流后数毫秒就被抬手或取消截断，等移动攒够激活阈值来不及；
     * 这里直接消费抢流时记下的角侧与原始落点，立即呼出菜单，激活与抢流合并为同一事件。
     */
    private fun activateOnResentDown() {
        val pendingSide = pilferActivateSide
        if (pendingSide != null && overlay == null) {
            pilferActivateSide = null
            state.activate()
            trace(
                "SYSTEM_GESTURE_ACTIVATE_INSTANT_" + pendingSide.name + "_" +
                    pilferActivateX.toInt() + "_" + pilferActivateY.toInt(),
            )
            val shown = overlayHost.showOverlay(side = pendingSide, x = pilferActivateX, y = pilferActivateY)
            if (!shown) {
                state.endPilferSession()
                gestureEngine.cancel()
            }
        } else {
            pilferActivateSide = null
        }
    }

    /** 把这一帧交给菜单引擎；规则在 [FreeformGestureEnginePolicy]，宿主事件按动作的需要读取。 */
    private fun feedEngine(event: MotionEvent, action: FreeformPointerAction, config: CornerGestureConfig): GestureAction {
        val feed =
            FreeformGestureEnginePolicy.feed(
                engine = gestureEngine,
                action = action,
                config = config,
                pilferSessionActive = state.pilferSessionActive,
                pressed = {
                    FreeformPointerSample(event.getPointerId(0), event.pointerCount, event.x, event.y)
                },
                moved = {
                    val index = event.findPointerIndex(event.getPointerId(0)).coerceAtLeast(0)
                    FreeformPointerSample(
                        event.getPointerId(index),
                        event.pointerCount,
                        event.getX(index),
                        event.getY(index),
                    )
                },
                liftedPointerId = { event.getPointerId(event.actionIndex) },
            )
        return when (feed) {
            is FreeformEngineFeed.Handled -> feed.action
            FreeformEngineFeed.HoldForCancelWatch -> {
                // 抢流之后系统可能给旧流发一次 CANCEL。直接当成取消会立刻复位引擎，
                // 所以先挂一个观察窗：观察窗内没有任何 MOVE 才认定为流已断、按取消收场；
                // 有 MOVE 说明流还活着，观察窗随即作废（见 [cancelWatch]）。
                scheduleCancelWatch()
                GestureAction.Ignore
            }
        }
    }

    /** 按菜单引擎给出的动作更新菜单浮层与选中项。 */
    private fun applyEngineAction(action: GestureAction) {
        when (action) {
            is GestureAction.Activate -> {
                state.activate()
                trace(
                    "SYSTEM_GESTURE_ACTIVATE_" + action.side.name + "_" +
                        action.x.toInt() + "_" + action.y.toInt(),
                )
                // 「保持挂起」时屏幕上已经有一份菜单：此时从底角起手的上滑（回桌面、进入最近任务）
                // 也会被判定为激活，照常重建会出现菜单收起后又弹出的现象；
                // 已有浮层时不再重建，这次手势交回系统。
                if (overlay != null && lastSettings.radialKeepOpen) {
                    trace("SYSTEM_GESTURE_ACTIVATE_IGNORED_PINNED")
                    gestureEngine.cancel()
                } else {
                    val shown =
                        overlayHost.showOverlay(
                            side = action.side,
                            x = action.x,
                            y = action.y,
                        )
                    if (!shown) {
                        // 空菜单跳过或浮层创建失败：结束本轮抢流会话，不留下等待浮层收场的状态。
                        state.endPilferSession()
                        gestureEngine.cancel()
                    }
                }
            }
            is GestureAction.Update -> {
                val selected = overlay?.updateGesture(action.x, action.y)
                gestureEngine.setSelection(selected)
            }
            is GestureAction.Commit -> {
                val view = overlay
                // 「保持挂起」开启时不判误触：该模式下滑动后菜单应保持显示，
                // 再按「展开动画是否结束」拦截，会表现为需要等待片刻才能保持挂起。
                if (view != null && !view.isSettled() && !lastSettings.radialKeepOpen) {
                    // 菜单还在展开中就抬手：快速上滑容易命中第一格而立即启动，按误触处理。
                    debug("SYSTEM_GESTURE_COMMIT_TOO_EARLY")
                    view.cancelGesture()
                } else {
                    trace("SYSTEM_GESTURE_COMMIT")
                    view?.finishGesture()
                }
            }
            // 手势被判取消时不要立刻收起：交给抬手（Commit）或系统 ACTION_CANCEL 决定，
            // 否则滑动过程中一旦被判取消，菜单就会自己消失。
            GestureAction.Cancel -> Unit
            GestureAction.Ignore, GestureAction.PassThrough -> Unit
        }
    }

    /** 宿主 MotionEvent 的动作到底角手势动作类别的映射。 */
    private fun pointerActionOf(actionMasked: Int): FreeformPointerAction =
        when (actionMasked) {
            MotionEvent.ACTION_DOWN -> FreeformPointerAction.Down
            MotionEvent.ACTION_MOVE -> FreeformPointerAction.Move
            MotionEvent.ACTION_UP -> FreeformPointerAction.Up
            MotionEvent.ACTION_CANCEL -> FreeformPointerAction.Cancel
            MotionEvent.ACTION_POINTER_DOWN -> FreeformPointerAction.PointerDown
            MotionEvent.ACTION_POINTER_UP -> FreeformPointerAction.PointerUp
            else -> FreeformPointerAction.Other
        }

    /**
     * 抢流后收到系统 CANCEL 时启动观察窗；观察窗的规则在 [FreeformCancelWatch]。
     *
     * 抢流在移动帧调用，此时这一帧指针已经分发；系统夺流时会重发按下并取消旧流，
     * 重启后的通道可能不再投递任何事件（日志显示取消之后连续 3.2 秒没有移动、菜单定格）。
     * 这时没有「是否仍在交互」的外部依据，唯一可靠的判据是「观察窗内有没有 MOVE 给这条流续命」。
     */
    private fun scheduleCancelWatch() {
        val token = cancelWatch.request() ?: return
        handler.postDelayed(
            {
                if (!cancelWatch.isElapsed(token)) return@postDelayed
                if (!state.pilferSessionActive) return@postDelayed
                trace("SYSTEM_GESTURE_CANCELLED_CLOSE")
                state.endPilferSession()
                cancelActiveGesture()
            },
            CANCEL_WATCH_MS,
        )
    }

    /** 取消当前手势：释放手势参数、复位菜单引擎，浮层只启动收场动画，窗口由退场结束后的回调移除。 */
    internal fun cancelActiveGesture() {
        state.releaseGestureConfig()
        gestureEngine.cancel()
        overlay?.cancelGesture()
    }

    /** 浮层创建失败时取消当前的菜单手势。 */
    internal fun cancelGesture() {
        gestureEngine.cancel()
    }

    /** 菜单提交或「更多」面板接管屏幕：结束当前的菜单手势，之后的指针事件不再进入菜单引擎。 */
    internal fun endMenuGesture() {
        state.revokeEnvironmentApproval()
        gestureEngine.cancel()
    }

    /**
     * 浮层关闭即本次手势收场：结束抢流会话并清空待消费的激活。
     *
     * 不清空时，下一次按下会被当作「抢流后系统重发的按下」，用上一轮手势残留的抢流信息
     * 立即呼出一份浮层；而新的流可能同样没有抬手（在底角被系统截断），该浮层只能等待超时，
     * 表现为呼出后卡住数秒。
     */
    internal fun onOverlayDismissed() {
        state.revokeEnvironmentApproval()
        gestureEngine.cancel()
        state.endPilferSession()
        pilferActivateSide = null
        state.lastEventAt = 0
    }

    /** 底角手势关闭或模块停用：仍在进行的菜单手势就地收场。 */
    internal fun resetActiveGesture() {
        state.revokeEnvironmentApproval()
        state.releaseGestureConfig()
        gestureEngine.cancel()
    }

    /**
     * 菜单之外的一次按下：关闭菜单。
     *
     * 整屏的触摸由 [CornerTouchRegionView] 接住（底部手势条除外），这条路径只兜底手势条那一条边：
     * 输入监视器看到按下就先收起挂起的菜单。从底部上滑是离开当前界面，挂起的菜单必须一起收起，
     * 否则它会留在窗口栈里，回到桌面后重新显示。
     */
    internal fun handleOutsideTouch(y: Float) {
        if (overlay == null) return
        val metrics = context.resources.displayMetrics
        val height = metrics.heightPixels.toFloat()
        val inset = touchRegion.gestureInsetPx().toFloat()
        // 菜单区域：由触摸窗口处理点选与点空白关闭，这里不重复。
        val inMenuRegion =
            FreeformOverlayGeometry.inMenuRegion(y, height, inset, CornerTouchRegionView.HEIGHT_FRACTION)
        if (inMenuRegion) return
        // 其余位置一律关闭，包括底部手势区：从底部上滑是离开当前界面（回桌面、进入最近任务），
        // 菜单必须一起收起。手势区不设例外：保留挂起的菜单会让它留在窗口栈中，
        // 回到桌面后重新显示，表现为菜单自行呼出。
        trace("SYSTEM_OVERLAY_OUTSIDE_CLOSE")
        // 只启动缩回动画：[cancelActiveGesture] 会调用浮层的 cancelGesture()，
        // 动画结束后由退场完成回调 onDismissRequested 收场。
        // 紧跟着移除浮层会立刻拆掉窗口，动画一帧都看不到。
        cancelActiveGesture()
    }

    /**
     * 触摸窗口收到的事件转成屏幕坐标，交给菜单做命中判定。
     *
     * 事件来自 [CornerTouchRegionView]：窗口贴屏幕顶部（offsetY 恒为 0），eventY 已经是屏幕坐标。
     * 这条路径只在菜单已经显示时使用：手势进行中的选格走输入监视器，这里是触摸窗口上的点选
     * （含「保持挂起」后的单击），也可能是系统把呼出手势抬手补成的一次 tap。
     * 静默窗口按事件自身的时间戳相对菜单显示时刻判定（[RadialHitRules.isTapInGraceAt]）：
     * 窗口内的 DOWN/MOVE 不更新选中，UP 不提交也不关闭、CANCEL 不收起；
     * 入场放行前的点选交给 [RadialHitRules.touchRegionReleaseAction] 决定保持还是按误触取消。
     */
    internal fun handleTouchRegionEvent(event: MotionEvent, offsetY: Int) {
        val view = overlay ?: return
        // 内建「更多」面板本身即为可触摸窗口，触摸层这时候不该再判空白与选格。
        if (view.isPanelMode()) return
        val x = event.x
        val y = event.y + offsetY
        val inGrace = RadialHitRules.isTapInGraceAt(event.eventTime, view.shownAtUptime())
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                if (inGrace) {
                    trace(
                        "SYSTEM_TOUCH_REGION_GRACE_" +
                            if (event.actionMasked == MotionEvent.ACTION_DOWN) "DOWN" else "MOVE",
                    )
                    return
                }
                val selected = view.updateGesture(x, y)
                gestureEngine.setSelection(selected)
            }
            MotionEvent.ACTION_UP -> {
                val action =
                    RadialHitRules.touchRegionReleaseAction(
                        keepOpen = view.isKeepOpen(),
                        entrySettled = view.isSettled(),
                        inGrace = inGrace,
                        selection = { view.updateGesture(x, y) },
                    )
                when (action) {
                    RadialTouchRegionAction.IgnoreGrace -> {
                        debug("SYSTEM_HIT_RELEASE_TOUCH_REGION_GRACE")
                    }
                    RadialTouchRegionAction.KeepOpenEarly -> {
                        debug("SYSTEM_HIT_RELEASE_TOUCH_REGION_EARLY_KEEP_OPEN")
                        view.commit(RadialReleaseTarget.KeepOpen)
                    }
                    RadialTouchRegionAction.CancelEarly -> {
                        debug("SYSTEM_HIT_RELEASE_TOUCH_REGION_TOO_EARLY")
                        cancelActiveGesture()
                    }
                    RadialTouchRegionAction.CloseBlank -> {
                        // 点在菜单之外：即点空白关闭。缺少这一分支时，
                        // 主窗口又不可触摸，菜单会一直挂在屏幕上无法关闭。
                        trace("SYSTEM_OVERLAY_TOUCH_BLANK_CLOSE")
                        cancelActiveGesture()
                    }
                    RadialTouchRegionAction.Release -> {
                        trace("SYSTEM_HIT_RELEASE_TOUCH_REGION")
                        view.finishGesture()
                    }
                }
            }
            MotionEvent.ACTION_CANCEL -> {
                if (inGrace) {
                    trace("SYSTEM_TOUCH_REGION_GRACE_CANCEL")
                    return
                }
                view.cancelGesture()
            }
        }
    }

    /** 触摸窗口上的返回键：有菜单时按点空白关闭收场，没有菜单时交还给系统。 */
    internal fun onTouchRegionBackPressed(): Boolean {
        if (overlay == null) return false
        trace("SYSTEM_OVERLAY_BACK_KEY")
        // 与点空白关闭走同一条收场路径：取消手势、清抢流会话、移除窗口。
        cancelActiveGesture()
        return true
    }

    /** 诊断模式里标注菜单为什么被拦下：暂停规则或关键系统界面在前台。 */
    private fun environmentRejectionReason(): String =
        gate.blockReason() ?: "UNKNOWN"

    private companion object {
        /**
         * 抢流被 CANCEL 后，等这么久没有 MOVE 就按取消收场。
         *
         * 观察窗必须覆盖「按住不动挑选图标」的停顿：取 150ms 时，手指停顿半秒就会被判成
         * 流已断，菜单在挑选过程中自行收起。400ms 仍能及时回收真正断开的流。
         */
        const val CANCEL_WATCH_MS = 400L
    }
}
