package io.github.hoerire.free.window

internal data class RadialEntryVisuals(
    val contentAlpha: Float,
    val radialProgress: Float,
    /** 水平向内过冲距离的倍数；可以为负。 */
    val horizontalOvershoot: Float,
    val rotationDegrees: Float,
    val iconScale: Float,
)

/** 菜单进场：半径从角落铺开到满值，图标一路放大并轻微回弹。 */
internal object RadialEntryMotion {
    // 进场时长不在这里：它由设置项「展开时长」决定（ModulePreferences.DEFAULT_RADIAL_EXPAND_DURATION_MS
    // 是默认值），浮层按「抬手时刻 + 该时长」倒推首帧起点，见 CornerRadialOverlayView 的入场补偿。
    const val SELECTION_DURATION_MILLIS = 200L
    const val HORIZONTAL_OVERSHOOT_DP = 6f

    /** 淡入曲线：Material 3 emphasized decelerate。 */
    private val fade =
        CubicMotionCurve(
            SystemMotion.EMPHASIZED_DECELERATE_X1,
            SystemMotion.EMPHASIZED_DECELERATE_Y1,
            SystemMotion.EMPHASIZED_DECELERATE_X2,
            SystemMotion.EMPHASIZED_DECELERATE_Y2,
        )

    /**
     * 缩放回弹曲线：中间控制点 1.32，采样值轻微超过 1 再回落。
     *
     * CubicMotionCurve 只钳制输入，输出允许越界，这才有"冲过头再收回来"的手感。
     */
    private val springEase = CubicMotionCurve(0.25f, 1.32f, 0.5f, 1f)

    /**
     * 展开曲线：像一根被拉开的软带 —— 起步轻、中段加速、越过终点后回弹收敛。
     *
     * 旧曲线（0.2/0/0/1）把大部分半径压在开头 40%：八个图标从底角同一点出发、
     * 在极短时间里散开，观感是"弹射 + 一串虚影"。现在起点更柔和，
     * 末段 y 越过 1（约 7%）再落回 1，展开完成时有一次明显的软回弹。
     */
    private val expandEase = CubicMotionCurve(0.30f, 0.05f, 0.62f, 1.40f)

    /**
     * 选中曲线：两端都缓（0.32, 0 → 0.22, 1）。
     *
     * 依据：起步段过陡（如 0.2/0/0/1）时，图标在头两帧就完成大半放大，
     * 读起来是「突然变大」而不是「放大」。
     */
    private val selection = CubicMotionCurve(0.32f, 0f, 0.22f, 1f)

    fun sample(linearProgress: Float): RadialEntryVisuals {
        val progress = linearProgress.coerceIn(0f, 1f)
        val spring = springEase.sample(progress)
        // 透明度提前到位：飞行途中图标必须是实心的，半透明叠加高速位移将产生残影。
        val alphaRamp = fade.sample((progress * 1.6f).coerceIn(0f, 1f))
        return RadialEntryVisuals(
            contentAlpha = alphaRamp,
            // 半径从 0 长到 100%：图标从角落飞出来，而不是直接出现在终点。
            radialProgress = expandEase.sample(progress),
            horizontalOvershoot = 0f,
            rotationDegrees = 0f,
            // 起步 0.9：图标几乎原大飞行，放大只发生在末端回弹那一小段。
            iconScale = 0.9f + 0.1f * spring,
        )
    }

    /**
     * 选中进度：同时驱动光圈粗细、外发光、图标放大与新增的投影/细边高光，
     * 全部按同一条曲线，避免几种效果各走各的节奏。
     */
    fun selectionProgress(linearProgress: Float): Float = selection.sample(linearProgress)
}

/** 时间三次曲线的求值器：输入钳在 0..1，输出按设计允许越过 1。 */
internal class CubicMotionCurve(
    private val firstControlX: Float,
    private val firstControlY: Float,
    private val secondControlX: Float,
    private val secondControlY: Float,
) {
    fun sample(linearProgress: Float): Float {
        val target = linearProgress.coerceIn(0f, 1f)
        when (target) {
            0f -> return 0f
            1f -> return 1f
        }
        // 二分反解 t：x(t) 单调，20 次后的误差远小于一个像素。
        var lower = 0f
        var upper = 1f
        repeat(20) {
            val middle = (lower + upper) / 2f
            lower = if (xAt(middle) < target) middle else lower
            upper = if (xAt(middle) < target) upper else middle
        }
        val solved = (lower + upper) / 2f
        return yAt(solved)
    }

    private fun xAt(t: Float): Float = cubic(t, firstControlX, secondControlX)

    private fun yAt(t: Float): Float = cubic(t, firstControlY, secondControlY)

    private fun cubic(t: Float, c1: Float, c2: Float): Float {
        val u = 1f - t
        return t * t * t + 3f * u * t * t * c2 + 3f * u * u * t * c1
    }
}
