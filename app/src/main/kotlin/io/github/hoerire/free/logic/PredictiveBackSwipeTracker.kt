package io.github.hoerire.free.logic

import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.config.PredictiveBackMode
import kotlin.math.abs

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
