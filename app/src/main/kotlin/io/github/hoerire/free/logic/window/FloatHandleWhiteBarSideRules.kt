package io.github.hoerire.free.logic.window

import kotlin.math.abs

/**
 * 贴边白条「左右拖动换边」的纯规则（不读 Android 状态，JVM 单测可直接验证）。
 *
 * 贴边白条只在贴边浮标的半隐藏态（模式 4）生效：此时容器宽 4dp、贴在屏幕左/右边缘。
 * 本规则只负责三件事：
 * 1. 判定一次位移是不是「横向拖动」：横向位移明显大于纵向、且超过起步阈值（防轻点/微小抖动误触）；
 * 2. 按手指的累计横向位移给出容器的新 translationX（跟手，并夹在 [0, 屏宽 - 白条宽]）；
 * 3. 松手后该吸附到哪一侧：与宿主 FloatHandleView.updateFloatHandlePosition 的判定保持一致
 *    （translationX < screenWidth / 2 → 左，否则右）。
 */
internal object FloatHandleWhiteBarSideRules {

    /** 左贴边（宿主 FloatHandleInfo.LEFT_SIDE）。 */
    const val LEFT_SIDE = 0

    /** 右贴边（宿主 FloatHandleInfo.RIGHT_SIDE）。 */
    const val RIGHT_SIDE = 1

    /**
     * 横向拖动起步的最小位移（dp）。
     *
     * 明显大于系统 touchSlop（约 8dp），也大于贴边白条 4dp 的宽度：
     * 轻点、点击时的轻微抖动都不会进入换边拖动。
     */
    const val START_DISTANCE_DP = 24f

    /** 横向位移至少是纵向的多少倍才算横向拖动；否则仍交给系统原有的竖向滚动。 */
    const val HORIZONTAL_RATIO = 1.3f

    /**
     * 解析 Settings.Global 里记住的贴边侧：只有 0/1 是有效侧别，其余（含 -1 未设置）一律 null。
     *
     * null 表示「不干预」：新浮标仍按系统自己的落点决定贴哪一侧。
     */
    fun parseStoredSide(value: Int?): Int? =
        value?.takeIf { it == LEFT_SIDE || it == RIGHT_SIDE }

    /**
     * 是否是一次有效的横向拖动。
     *
     * @param dx 从按下起算的横向累计位移（px）。
     * @param dy 从按下起算的纵向累计位移（px）。
     * @param density 当前显示密度（dp→px）；非正数等非法输入直接判否。
     */
    fun isHorizontalDrag(dx: Float, dy: Float, density: Float): Boolean {
        if (!dx.isFinite() || !dy.isFinite() || density <= 0f) return false
        val ax = abs(dx)
        return ax >= START_DISTANCE_DP * density && ax > abs(dy) * HORIZONTAL_RATIO
    }

    /**
     * 拖动跟手时的容器 translationX：按下时的位置加上累计横向位移，夹在白条可活动范围内。
     *
     * @param startX 按下时容器的 translationX（px）。
     * @param dx 从按下起算的横向累计位移（px）。
     * @param screenWidth 当前屏幕宽度（px，运行期实测）。
     * @param barWidth 白条容器宽度（px）。
     */
    fun dragTranslationX(startX: Float, dx: Float, screenWidth: Int, barWidth: Int): Float {
        if (screenWidth <= 0) return startX
        val max = (screenWidth - barWidth).coerceAtLeast(0).toFloat()
        val raw = startX + dx
        if (!raw.isFinite()) return startX.coerceIn(0f, max)
        return raw.coerceIn(0f, max)
    }

    /** 容器 translationX 对应的侧别：与宿主 updateFloatHandlePosition 同款判定（左边缘过中线即右）。 */
    fun sideForTranslationX(x: Float, screenWidth: Int): Int =
        if (x < screenWidth / 2f) LEFT_SIDE else RIGHT_SIDE

    /** 另一侧：0 ↔ 1（其它值一律按右侧处理）。 */
    fun otherSide(side: Int): Int = if (side == LEFT_SIDE) RIGHT_SIDE else LEFT_SIDE
}
