package io.github.hoerire.free.logic

import io.github.hoerire.free.gesture.CornerGestureConfig
import io.github.hoerire.free.gesture.CornerGestureEngine
import io.github.hoerire.free.gesture.GestureAction
import io.github.hoerire.free.gesture.GesturePhase

/** 指针事件在底角手势里的动作类别；注入侧按宿主 MotionEvent 的动作映射，本层不接触宿主事件。 */
internal enum class FreeformPointerAction {
    /** 按下。 */
    Down,

    /** 移动。 */
    Move,

    /** 最后一根手指抬起。 */
    Up,

    /** 系统取消这条指针流。 */
    Cancel,

    /** 又一根手指按下。 */
    PointerDown,

    /** 其中一根手指抬起。 */
    PointerUp,

    /** 其它动作。 */
    Other,
}

/**
 * 一帧指针事件里主手指的位置与指针号。
 *
 * 由注入侧从宿主事件读出后传入；以 lambda 传入判定时，只在判定需要这一帧的位置时才读取。
 *
 * @param pointerId 手指的指针号；菜单引擎只跟随发起手势的那一根。
 * @param pointerCount 事件里的手指数。
 * @param x 屏幕坐标 x。
 * @param y 屏幕坐标 y。
 */
internal data class FreeformPointerSample(
    val pointerId: Int,
    val pointerCount: Int,
    val x: Float,
    val y: Float,
)

/**
 * 一次底角手势会话：从按下到抬手之间由注入侧维护的状态，迁移规则集中在这里。
 *
 * 三条状态互相独立：抢流会话是否进行、本次按下是否通过手势环境校验、是否持有本次按下的手势参数。
 * 注入侧按事件依次调用这里的迁移，本层不读宿主状态，可以在 JVM 单测中直接验证。
 */
internal class FreeformGestureSessionState {
    /** 从激活（开始抢流）到抬手或取消之间为真。 */
    var pilferSessionActive: Boolean = false
        private set

    /** 本次按下已通过手势环境校验；抬手、取消或被拒绝后失效。 */
    var environmentApproved: Boolean = false
        private set

    /** 本次按下的手势参数；没有参数时后续事件不进入菜单引擎。 */
    var gestureConfig: CornerGestureConfig? = null
        private set

    /** 上一次指针事件的时刻，用来识别新的按下并复位卡住的抢流会话。 */
    var lastEventAt: Long = 0L

    /**
     * 新的按下是否属于上一轮已经结束的会话：抢流会话仍在进行，且距上一个指针事件超过 [STALE_SESSION_GAP_MS]。
     *
     * 抢流后指针流被系统截断（没有抬手或取消）时，抢流会话会一直停在进行中，
     * 之后的每一次按下都会被当成「抢流后系统重发的按下」而不激活菜单。
     * 只在新的按下时判定：手指按住不动挑选图标时，两次移动之间的间隔可以很长，
     * 按住期间不产生新的按下，停顿不代表流已断；在任意事件上判定会把仍在进行的手势复位。
     */
    fun isStaleSession(now: Long): Boolean =
        pilferSessionActive && now - lastEventAt > STALE_SESSION_GAP_MS

    /** 上一轮会话已经结束：结束它的抢流会话，新的按下按新一轮处理。 */
    fun endStaleSession() {
        pilferSessionActive = false
    }

    /** 菜单已激活：抢流会话从这一刻持续到抬手或取消。 */
    fun activate() {
        pilferSessionActive = true
    }

    /** 结束抢流会话；浮层关闭时调用，下一次按下不再被当作抢流后系统重发的按下。 */
    fun endPilferSession() {
        pilferSessionActive = false
    }

    /** 记录新的按下是否通过手势环境校验。 */
    fun setEnvironmentApproved(approved: Boolean) {
        environmentApproved = approved
    }

    /** 撤回手势环境校验的结果：之后的指针事件不再进入菜单引擎。 */
    fun revokeEnvironmentApproval() {
        environmentApproved = false
    }

    /** 本次按下使用这组手势参数。 */
    fun adoptGestureConfig(config: CornerGestureConfig) {
        gestureConfig = config
    }

    /** 释放手势参数：后续事件不再进入菜单引擎，直到新的按下重新生成。 */
    fun releaseGestureConfig() {
        gestureConfig = null
    }

    /** 抬手或取消：本次手势收场，三条状态全部复位。 */
    fun endGesture() {
        environmentApproved = false
        gestureConfig = null
        pilferSessionActive = false
    }

    /** 两次按下之间超过该间隔，即认为上一轮会话已经结束。 */
    internal companion object {
        const val STALE_SESSION_GAP_MS = 800L
    }
}

/**
 * 指针动作对底角手势会话的影响；只由动作类别决定，与宿主状态无关。
 */
internal object FreeformGestureEventPolicy {
    /** 抬手与取消结束本次手势。 */
    fun endsGesture(action: FreeformPointerAction): Boolean =
        action == FreeformPointerAction.Up || action == FreeformPointerAction.Cancel

    /**
     * 有移动、抬手或多指抬起，说明这条指针流仍在投递事件，取消观察窗随之作废。
     *
     * 重复的按下不算：抢流后系统重发的按下到达时，这条流可能已经断开。
     */
    fun wakesCancelWatch(action: FreeformPointerAction): Boolean =
        action == FreeformPointerAction.Move ||
            action == FreeformPointerAction.Up ||
            action == FreeformPointerAction.PointerUp

    /**
     * 这条指针流的后续事件是否还要继续复制给菜单引擎。
     *
     * 只在本次按下通过手势环境校验、且引擎仍处于手势之中（已按下、正在展开或正在挑选）时继续；
     * 其余情况说明主线程已经排除了底角手势，继续复制只会占用事件队列。
     * 菜单已经展开或进入挑选时必须继续：「更多」面板打开期间菜单要能被再次呼出，
     * 面板才有机会被收掉。
     */
    fun keepsPointerStream(environmentApproved: Boolean, enginePhase: GesturePhase): Boolean =
        environmentApproved &&
            when (enginePhase) {
                GesturePhase.Armed, GesturePhase.Revealing, GesturePhase.Selecting -> true
                else -> false
            }
}

/** 菜单引擎对一帧指针事件的处理结果。 */
internal sealed interface FreeformEngineFeed {
    /** 引擎已经处理这一帧并给出动作。 */
    data class Handled(val action: GestureAction) : FreeformEngineFeed

    /**
     * 抢流后系统发来的取消：引擎保持原状。
     *
     * 系统夺流时先取消旧流再重发按下，把这次取消直接交给引擎会让菜单在重发的按下到达前复位；
     * 调用方改为启动取消观察窗，观察窗内没有移动才按取消收场。
     */
    data object HoldForCancelWatch : FreeformEngineFeed
}

/**
 * 把一帧指针事件交给菜单引擎：每种动作对应一次迁移，多指与取消的处理规则也在这里。
 *
 * 宿主事件的读取经 lambda 传入，只在该动作需要时才执行：按下读取落点，移动读取主手指的位置，
 * 抬手与多指抬起读取抬起的手指。
 *
 * @param engine 菜单引擎。
 * @param config 本次按下的手势参数。
 * @param pilferSessionActive 抢流会话是否进行中；进行中收到取消时不复位引擎。
 * @param pressed 按下的落点与指针号。
 * @param moved 主手指此刻的位置与指针号。
 * @param liftedPointerId 抬起的手指的指针号。
 */
internal object FreeformGestureEnginePolicy {
    fun feed(
        engine: CornerGestureEngine,
        action: FreeformPointerAction,
        config: CornerGestureConfig,
        pilferSessionActive: Boolean,
        pressed: () -> FreeformPointerSample,
        moved: () -> FreeformPointerSample,
        liftedPointerId: () -> Int,
    ): FreeformEngineFeed =
        when (action) {
            FreeformPointerAction.Down ->
                pressed().let { FreeformEngineFeed.Handled(engine.down(it.pointerId, it.x, it.y, config)) }
            FreeformPointerAction.Move ->
                moved().let {
                    FreeformEngineFeed.Handled(engine.move(it.pointerId, it.pointerCount, it.x, it.y, config))
                }
            FreeformPointerAction.Up -> FreeformEngineFeed.Handled(engine.up(liftedPointerId()))
            FreeformPointerAction.Cancel ->
                if (pilferSessionActive) FreeformEngineFeed.HoldForCancelWatch
                else FreeformEngineFeed.Handled(engine.cancel())
            // 多指按下不取消主手势，只忽略新增的那根手指。
            FreeformPointerAction.PointerDown -> FreeformEngineFeed.Handled(GestureAction.Ignore)
            FreeformPointerAction.PointerUp ->
                liftedPointerId().let { lifted ->
                    // 抬起的是误触的另一根手指时完全忽略：交回取消会让菜单在挑选时失去跟踪。
                    if (engine.isTracking(lifted)) FreeformEngineFeed.Handled(engine.up(lifted))
                    else FreeformEngineFeed.Handled(GestureAction.Ignore)
                }
            FreeformPointerAction.Other ->
                FreeformEngineFeed.Handled(if (engine.isClaimed) engine.cancel() else GestureAction.Ignore)
        }
}

/**
 * 抢流后收到系统取消时的观察窗。
 *
 * 抢流在移动帧调用，此时这一帧指针已经分发；系统夺流时会重发按下并取消旧流，
 * 重启后的通道可能不再投递任何事件（日志显示取消之后连续 3.2 秒没有移动、菜单定格）。
 * 这时没有「是否仍在交互」的外部依据，唯一可靠的判据是「观察窗内有没有移动给这条流续命」。
 * 因此取消不立即收场：观察窗到期且期间没有任何移动或抬手时，才按取消收场。
 *
 * 令牌用来作废过期的观察窗：每次启动都换一个令牌，到期通知只在自己的令牌仍是当前令牌时有效。
 */
internal class FreeformCancelWatch {
    private var token = 0L

    private var scheduled = false

    /**
     * 请求启动观察窗。
     *
     * @return 新观察窗的令牌，调用方在窗口到期时交给 [isElapsed]；已有观察窗在等待时返回 null，
     *   不重复投递。
     */
    fun request(): Long? {
        if (scheduled) return null
        scheduled = true
        token++
        return token
    }

    /**
     * 观察窗到期时调用；该观察窗不再占用等待位。
     *
     * @return 到期的是否仍是当前观察窗：期间没有移动或抬手，也没有更晚启动的观察窗。
     */
    fun isElapsed(elapsedToken: Long): Boolean {
        scheduled = false
        return elapsedToken == token
    }

    /** 有移动或抬手到达：这条流仍在投递事件，等待中的观察窗作废。 */
    fun onActivity() {
        token++
        scheduled = false
    }
}

/**
 * 菜单浮层的几何判定：底部手势区的高度，以及按下位置是否落在菜单区域内。
 */
internal object FreeformOverlayGeometry {
    /** 在系统导航栏高度之上再留的余量（dp），用来盖住系统实际判定的吸附边界。 */
    const val GESTURE_INSET_MARGIN_DP = 4

    /** 读不到系统导航栏高度时的兜底值（dp）。 */
    const val BOTTOM_GESTURE_INSET_DP = 40f

    /**
     * 底部手势区的高度（像素）。
     *
     * 保持挂起的浮层要把这一条让给系统，否则从底部上滑会被窗口拦截。
     * 优先采用系统导航栏高度（手势导航下就是那条手势区），取不到时使用兜底值。
     *
     * @param systemNavigationBarHeightPx 系统的 navigation_bar_height；读不到时传 0。
     */
    fun bottomGestureInsetPx(systemNavigationBarHeightPx: Int, density: Float): Int =
        if (systemNavigationBarHeightPx > 0) {
            systemNavigationBarHeightPx + (GESTURE_INSET_MARGIN_DP * density).toInt()
        } else {
            (BOTTOM_GESTURE_INSET_DP * density).toInt()
        }

    /**
     * 按下位置是否落在菜单区域内。
     *
     * 菜单区域由触摸窗口处理点选与点空白关闭，监视器看到这一区域内的按下时不重复处理。
     * 底部手势区不属于菜单区域：从底部上滑是离开当前界面，挂起的菜单必须随之收起。
     *
     * @param y 按下位置的屏幕 y 坐标。
     * @param gestureInsetPx 底部手势区高度，见 [bottomGestureInsetPx]。
     * @param menuHeightFraction 菜单区域占屏幕高度的比例。
     */
    fun inMenuRegion(
        y: Float,
        displayHeightPx: Float,
        gestureInsetPx: Float,
        menuHeightFraction: Float,
    ): Boolean {
        val menuTop = displayHeightPx - gestureInsetPx - displayHeightPx * menuHeightFraction
        return y >= menuTop && y < displayHeightPx - gestureInsetPx
    }
}
