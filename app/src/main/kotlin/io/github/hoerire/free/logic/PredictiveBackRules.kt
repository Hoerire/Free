package io.github.hoerire.free.logic

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.PI
import io.github.hoerire.free.config.ModuleSettingsSnapshot
import kotlin.math.max
import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.config.PredictiveBackMode

/**
 * 侧滑手势的方向约束：只认「拉出来之后竖直下拉」的那一段位移。
 *
 * 约束只用在**下拉**方向：下拉是顺着手指自然回落，方向一斜就很容易把「更多」面板
 * 误触出来；上滑要先克服手腕内旋、本来就不容易触发，不加限制。这里按「与竖直方向的夹角」判定。
 *
 * 门槛按**跟踪窗口内**的角度定，不是物理手势的角度：返回手势的 DOWN 落在边缘内滑之后，
 * 斜划时横向位移已经走掉大半，剩下的位移看着只有 ~29°（日志显示误触即按此产生）。
 * 所以整段收到 ±20°、最近一段 ±15°；正常「拉出 → 竖直下拉」的窗口角度在 10° 以内，照样触发。
 *
 * - 等价条件：|dx| <= |dy| × tan(20°)，纯数值，放进单测里钉住。
 *
 * [dx]/[dy] 传的是**锚点之后**的位移，不是整段行程：边缘内滑本身是横向的，
 * 把它算进去会让正常竖滑被判成斜滑（见 PredictiveBackSwipeHook 的注释）。
 */
internal object PredictiveBackAngle {

    /**
     * 整段位移允许的最大偏角（相对竖直方向）。
     *
     * 30° 会放过「斜划时顺势向下带」的轨迹（日志显示为 29°），收紧到 20° 才能拦住；
     * 只判整段不足：斜向起手、后段转正会抵消累计角度，因此另设
     * [MAX_RECENT_DEGREES_FROM_VERTICAL] 只看最近走向，比此值更严。
     */
    const val MAX_DEGREES_FROM_VERTICAL = 20f

    /**
     * 最近一小段走向允许的最大偏角。
     *
     * 日志显示误触的轨迹是「整段 29°、最近 17~19°」逐步逼近阈值后再触发；
     * 收紧到 15° 后这类轨迹会被挡下，正常的近竖直下拉（窗口角度 <10°）不受影响。
     */
    const val MAX_RECENT_DEGREES_FROM_VERTICAL = 15f

    private val MAX_RADIANS = MAX_DEGREES_FROM_VERTICAL * (PI.toFloat() / 180f)
    private val MAX_RECENT_RADIANS = MAX_RECENT_DEGREES_FROM_VERTICAL * (PI.toFloat() / 180f)

    /** 整段位移是否仍算「竖直方向」。dy 为 0（纯横滑）一律不算。 */
    fun isVertical(dx: Float, dy: Float): Boolean = within(dx, dy, MAX_RADIANS)

    /** 最近一小段的走向是否仍算「竖直方向」。 */
    fun isRecentVertical(dx: Float, dy: Float): Boolean = within(dx, dy, MAX_RECENT_RADIANS)

    private fun within(dx: Float, dy: Float, limit: Float): Boolean {
        if (abs(dy) <= 0f) return false
        // 取绝对值再算角度：上滑 dy 是负数，直接 atan2(dx, dy) 会落到 180° 那一侧。
        return atan2(abs(dx), abs(dy)) <= limit
    }

    /** 位移与竖直方向的夹角（度），诊断用。 */
    fun degreesFromVertical(dx: Float, dy: Float): Int {
        if (abs(dy) <= 0f && abs(dx) <= 0f) return 0
        return Math.toDegrees(atan2(abs(dx), abs(dy)).toDouble()).toInt()
    }
}

/** 桌面返回手势识别命中后交给协调器执行的动作与位置。 */
internal data class PredictiveBackDesktopTrigger(
    val action: String,
    val leftEdge: Boolean,
    val x: Float,
    val y: Float,
)

/**
 * 系统桌面（启动器前台）上的返回手势识别。
 *
 * 应用内由系统先开始返回手势，[PredictiveBackSwipeTracker] 直接收到「开始」事件；
 * 桌面（home）没有返回目标，系统不会开始返回手势，所以这里补上前半段识别：
 *
 * 1. 起手贴近左右屏幕边缘 → Pending；
 * 2. 向内滑动达到起始距离 → Tracking，把当前位置当作手势起点交给共用 tracker；
 * 3. 后续上滑/下拉超过设定距离 → [move] 当帧直接返回动作，由调用方立即做前置校验并执行，
 *    与手势内「越过阈值即触发」的时机一致（不是等到松手才执行）。
 *
 * 全程不抢流、不注入取消：SystemUI 的原生侧滑预览需要继续收到事件，由系统照常维持与收起。
 * 命中后的后续移动与抬手只清理本次流，不会再次返回动作（不重复触发）。
 */
internal class PredictiveBackDesktopTracker {
    private enum class Phase { Idle, Pending, Tracking, Triggered }

    private var phase = Phase.Idle
    private var pendingLeftEdge = true
    private var pendingDownX = 0f
    private var pendingDownY = 0f
    private var firedTrigger: PredictiveBackDesktopTrigger? = null
    private val swipe = PredictiveBackSwipeTracker()

    /** 本次指针流是否已被桌面返回手势接管（等待内滑、跟踪中或已触发）。 */
    val isActive: Boolean
        get() = phase != Phase.Idle

    /** 内滑已达到起始距离、正在跟踪竖向位移（尚未触发动作）。 */
    val isTracking: Boolean
        get() = phase == Phase.Tracking

    /** 已命中动作：动作在命中当帧由调用方执行，其后不重复触发；抬手只清理。 */
    val isTriggered: Boolean
        get() = phase == Phase.Triggered

    /**
     * 本次流已命中的动作（用于诊断与去重）；未命中、已取消或已结束时为空。
     *
     * 动作已在 [move] 返回它的当帧交给调用方执行，抬手（[end]）时不要再次执行。
     */
    val trigger: PredictiveBackDesktopTrigger?
        get() = if (phase == Phase.Triggered) firedTrigger else null

    /** 当前手势发起的边缘：true 为左边缘。 */
    val leftEdge: Boolean
        get() = pendingLeftEdge

    /** 最近一次跟踪采样的竖向位移（负数=上滑，正数=下拉），供诊断与视觉反馈使用。 */
    var lastDelta: Float = 0f
        private set

    /** 起手落在边缘区：开始等待向内滑动；后续 move 才决定是否真的成为返回手势。 */
    fun begin(x: Float, y: Float, leftEdge: Boolean) {
        reset()
        phase = Phase.Pending
        pendingLeftEdge = leftEdge
        pendingDownX = x
        pendingDownY = y
    }

    /**
     * 处理一次移动：返回非空表示此刻命中动作，调用方应在当帧做前置校验并立即执行，
     * 同时继续放行事件（不抢流、不注入取消）；已触发后的后续移动返回 null，
     * 由 [isTriggered] / [trigger] 判断当前状态，不会重复触发。
     */
    fun move(
        x: Float,
        y: Float,
        now: Long,
        snapshot: ModuleSettingsSnapshot,
        density: Float,
    ): PredictiveBackDesktopTrigger? =
        when (phase) {
            Phase.Idle, Phase.Triggered -> null
            Phase.Pending -> {
                val inward = if (pendingLeftEdge) x - pendingDownX else pendingDownX - x
                if (inward >= activationDistancePx(density)) {
                    phase = Phase.Tracking
                    swipe.start(x, y, now, pendingLeftEdge, arm = true)
                }
                null
            }
            Phase.Tracking -> {
                val threshold =
                    snapshot.predictiveBackSwipeDistanceDpEffective * density
                val step =
                    swipe.move(
                        x = x,
                        y = y,
                        now = now,
                        mode = snapshot.predictiveBackMode,
                        thresholdPx = threshold,
                        density = density,
                    )
                lastDelta = step.delta
                val action = step.action
                if (action == null) {
                    null
                } else {
                    swipe.disarm()
                    phase = Phase.Triggered
                    val trigger = PredictiveBackDesktopTrigger(action, pendingLeftEdge, x, y)
                    firedTrigger = trigger
                    trigger
                }
            }
        }

    /**
     * 抬手/取消：返回 true 表示本次流已命中过动作。
     *
     * 动作已在命中当帧执行，这里只清理状态（不再执行一遍）；调用后 [trigger] 一并清空。
     */
    fun end(): Boolean {
        val consumed = phase == Phase.Triggered
        reset()
        return consumed
    }

    /** 多指按下 / 设置关闭 / 资格失效 / 前置校验拒绝：本次不再继续；已执行的动作不回滚。 */
    fun cancel() {
        reset()
    }

    fun reset() {
        phase = Phase.Idle
        swipe.reset()
        lastDelta = 0f
        pendingDownX = 0f
        pendingDownY = 0f
        firedTrigger = null
    }

    private fun activationDistancePx(density: Float): Float =
        max(MIN_ACTIVATE_DP * density, 1f)

    companion object {
        /** 边缘区宽度（dp）：起手落点在这个范围内才算候选。 */
        const val EDGE_ZONE_DP = 28f

        /** 边缘内滑的最小距离（dp）：达到后视为系统返回手势已经开始。 */
        const val MIN_ACTIVATE_DP = 16f
    }
}

/**
 * 返回手势·侧滑的竖向判定：应用内（SystemUI 钩子）与桌面（system_server 输入监视器）共用同一套
 * 距离、方向与角度规则，避免两处手感或动作映射不一致。
 *
 * 调用方负责在「返回手势已经成立」时调用 [start]（应用内是系统开始返回手势后；桌面是边缘内滑
 * 达到起始距离后），之后每帧把坐标交给 [move]。这里不持有 Android 对象，方便单测。
 */
internal data class PredictiveBackSwipeStep(
    /** 当前采样窗口内相对锚点的竖向位移（负数=上滑，正数=下拉）。 */
    val delta: Float,
    /** 命中动作时返回 ACTION_PREDICTIVE_BACK_ZOOM / ACTION_PREDICTIVE_BACK_MORE_PANEL。 */
    val action: String?,
    /** 本次现场取的触发阈值（像素），用于诊断日志。 */
    val thresholdPx: Float,
    /** 下拉到达阈值但被角度约束拒绝（仅诊断）。 */
    val angleRejected: Boolean = false,
    val totalDegrees: Int = 0,
    val recentDegrees: Int = 0,
)

internal class PredictiveBackSwipeTracker {
    var armed: Boolean = false
        private set

    /** 这次手势发起侧：true 左边缘。 */
    var leftEdge: Boolean = true
        private set

    /** 手势开始位置（应用内=系统开始返回时；桌面=边缘内滑成立时）。 */
    var downX: Float = 0f
        private set
    var downY: Float = 0f
        private set

    /** 最近一次 move 的坐标：触发后注入取消事件时复用。 */
    var lastX: Float = 0f
        private set
    var lastY: Float = 0f
        private set

    /**
     * 竖向行程与角度的量测锚点。
     *
     * 起手前的边缘内滑、以及斜划里横向占优的那几段，都是「横向位移」：它们不该算进
     * 竖向行程，更不该把角度带斜。遇到这样的采样段就把锚点挪到当前位置，只量真正的竖滑。
     */
    private var anchorX = 0f
    private var anchorY = 0f
    private var recentDx = 0f
    private var recentDy = 0f
    private var sampleX = 0f
    private var sampleY = 0f
    private var sampleAt = 0L

    fun start(x: Float, y: Float, now: Long, leftEdge: Boolean, arm: Boolean) {
        armed = arm
        this.leftEdge = leftEdge
        downX = x
        downY = y
        lastX = x
        lastY = y
        anchorX = x
        anchorY = y
        recentDx = 0f
        recentDy = 0f
        sampleX = x
        sampleY = y
        sampleAt = now
    }

    fun disarm() {
        armed = false
    }

    fun reset() {
        armed = false
        recentDx = 0f
        recentDy = 0f
    }

    /**
     * 跟踪手指：上滑或下拉超过阈值时给出动作，其余情况返回空动作。
     *
     * 只认纵向位移 dy；上滑额外乘 [UPWARD_FACTOR]，下拉直接用传入阈值。
     * 不看时间：停住不动不会触发，滑回原位也不会；阈值每次现场取。
     */
    fun move(
        x: Float,
        y: Float,
        now: Long,
        mode: PredictiveBackMode,
        thresholdPx: Float,
        density: Float,
    ): PredictiveBackSwipeStep {
        lastX = x
        lastY = y
        if (!armed) return PredictiveBackSwipeStep(0f, null, thresholdPx)
        // 每 [SAMPLE_MS] 记一段走向，并处理横向占优的段（见锚点注释）。
        if (now - sampleAt >= SAMPLE_MS) {
            val sx = x - sampleX
            val sy = y - sampleY
            if (abs(sx) >= MIN_SAMPLE_DP * density &&
                abs(sx) > HORIZONTAL_LEAD_FACTOR * abs(sy)
            ) {
                anchorX = x
                anchorY = y
            }
            if (abs(sy) >= MIN_SAMPLE_DP * density) {
                recentDx = sx
                recentDy = sy
            }
            sampleX = x
            sampleY = y
            sampleAt = now
        }
        val delta = y - anchorY
        val up = thresholdPx * UPWARD_FACTOR
        // 方向即动作：两个双向方案互换方向，两个单向方案只接一个方向、另一方向不动作。
        val action = resolveAction(mode, delta, thresholdPx, up)
            ?: return PredictiveBackSwipeStep(delta, null, thresholdPx)
        // 角度约束只加在下拉上：两条都要过——整段位移方向与最近一小段走向。
        if (delta >= thresholdPx) {
            val totalDx = x - anchorX
            val totalDy = y - anchorY
            val totalOk = PredictiveBackAngle.isVertical(totalDx, totalDy)
            // 必须有真实走向采样才放行，避免快速斜划在第一个越阈值的 MOVE 上直接过闸。
            val recentOk =
                recentDy != 0f && PredictiveBackAngle.isRecentVertical(recentDx, recentDy)
            if (!totalOk || !recentOk) {
                return PredictiveBackSwipeStep(
                    delta = delta,
                    action = null,
                    thresholdPx = thresholdPx,
                    angleRejected = true,
                    totalDegrees = PredictiveBackAngle.degreesFromVertical(totalDx, totalDy),
                    recentDegrees = PredictiveBackAngle.degreesFromVertical(recentDx, recentDy),
                )
            }
        }
        return PredictiveBackSwipeStep(delta, action, thresholdPx)
    }

    private fun resolveAction(
        mode: PredictiveBackMode,
        delta: Float,
        thresholdPx: Float,
        up: Float,
    ): String? =
        when (mode) {
            // 「跟随系统」不接管；真走到这里也不产生动作。
            PredictiveBackMode.Disabled -> null
            PredictiveBackMode.ZoomUpMoreDown ->
                when {
                    // 上滑（y 变小）：切窗口形态。
                    delta <= -up -> ModulePreferences.ACTION_PREDICTIVE_BACK_ZOOM
                    // 下拉（y 变大）：打开「更多」面板。
                    delta >= thresholdPx -> ModulePreferences.ACTION_PREDICTIVE_BACK_MORE_PANEL
                    else -> null
                }
            PredictiveBackMode.ZoomDownMoreUp ->
                when {
                    // 上滑：打开「更多」面板。
                    delta <= -up -> ModulePreferences.ACTION_PREDICTIVE_BACK_MORE_PANEL
                    // 下拉：切窗口形态。
                    delta >= thresholdPx -> ModulePreferences.ACTION_PREDICTIVE_BACK_ZOOM
                    else -> null
                }
            // 单向方案：另一方向不动作，回到系统原本的返回手势。
            PredictiveBackMode.OnlyUpZoom ->
                if (delta <= -up) ModulePreferences.ACTION_PREDICTIVE_BACK_ZOOM else null
            PredictiveBackMode.OnlyUpMore ->
                if (delta <= -up) ModulePreferences.ACTION_PREDICTIVE_BACK_MORE_PANEL else null
            PredictiveBackMode.OnlyDownZoom ->
                if (delta >= thresholdPx) ModulePreferences.ACTION_PREDICTIVE_BACK_ZOOM else null
            PredictiveBackMode.OnlyDownMore ->
                if (delta >= thresholdPx) ModulePreferences.ACTION_PREDICTIVE_BACK_MORE_PANEL else null
        }

    private companion object {
        /** 上滑方向的阈值系数：100 dp 实际按 40 dp 触发（补偿上滑前段丢失的行程）。 */
        const val UPWARD_FACTOR = 0.4f

        /** 走向采样间隔：只看最近这一小段的方向，避免斜起手、后段转正被「洗白」。 */
        const val SAMPLE_MS = 32L

        /** 采样段的最小纵向位移（dp）：太小的抖动不参与方向判定。 */
        const val MIN_SAMPLE_DP = 6f

        /**
         * 横向占优的判据：最近一段的 |dx| 超过 |dy| 的这个倍数，就认为这一段是横滑，
         * 把量测锚点挪过去、不计入竖向行程。
         */
        const val HORIZONTAL_LEAD_FACTOR = 0.8f
    }
}
