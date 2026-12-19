package io.github.hoerire.free.logic

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * 菜单遮罩的浓度曲线：三次平滑，两端平缓。
 *
 * 遮罩与展开、收回共用同一条进度，淡入铺满展开、淡出铺满收回（时长取设置里的「展开时长」与「收回时长」），
 * 不引入第三套时间轴。遮罩不能乘图标那条淡入曲线：那条曲线在进度的前 1/6 就拉满（图标飞行途中必须实心，
 * 否则叠出残影），乘上去遮罩会在几十毫秒内全暗，观感是瞬间闪屏。
 */
internal object RadialBackdropCurve {
    /**
     * 遮罩浓度的默认值：只留极淡一层。
     *
     * 压暗主要由窗口的背景模糊负责，这一层只用于把菜单和模糊后的背景拉开层次。
     */
    const val BACKDROP_ALPHA = 0.06f

    /** 三次平滑：输入钳在 0..1，输出在两端的变化率为 0。 */
    fun smoothStep(value: Float): Float {
        val t = value.coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    /** 某个展开进度下的遮罩浓度：设置注入的浓度乘以淡入曲线。 */
    fun concentration(setting: Float, entryProgress: Float): Float = setting * smoothStep(entryProgress)
}

/** 一次入场的起播参数：从哪个进度起播、还剩多长、何时放行提交。 */
internal data class RadialEntryPlan(
    /** 首帧延迟中被扣除的部分（毫秒）。 */
    val compensatedMs: Int,
    /** 起播进度（0..1）。 */
    val startProgress: Float,
    /** 起播之后剩余的时长（毫秒），至少 1。 */
    val remainingMs: Int,
    /** 从起播到放行提交的等待时长（毫秒）。 */
    val settleDelayMs: Long,
)

/**
 * 入场动画的时间预算：首帧晚到时决定扣除延迟还是整段重播，并给出误触判定的放行时刻与收起的起播点。
 *
 * 展开的结束时刻对齐「呼出时刻 + 展开时长」，前提是首帧及时画出。浮层窗口被转场挂住时首帧会晚到，
 * 此时若按「已经过去多久」截短动画，展开会在窗口可见之前跑完，浮层出现时已经全展开。
 */
internal object RadialEntryTiming {
    /**
     * 误触判定的放行点：展开进度走到这里就允许提交。
     *
     * 入场曲线为软回弹在末段放慢，等整段播完才放行会把快速轻扫判成误触；0.6 与可提交时刻大致对齐。
     */
    const val SETTLE_FRACTION = 0.6f

    /**
     * 首帧补偿的上限（毫秒）。
     *
     * 首帧在这个时间内画出说明没有转场阻挡，这段延迟从预算里扣除后，展开结束时刻仍对齐呼出时刻；
     * 超过这个时间说明浮层被转场挂住，整段重播。
     */
    const val COMPENSATION_LIMIT_MS = 120

    /**
     * 收起起始进度：跳过入场曲线末段的平尾。
     *
     * 入场曲线在末段回弹收敛，进度线性回放到此处之前图标几乎不动，松手后会先停顿再收回；
     * 从 0.88 起收只少回缩约 3% 的半径，收起从第一帧就有位移。
     */
    const val RETRACT_START_PROGRESS = 0.88f

    /**
     * 按首帧的迟到量安排入场。
     *
     * @param lateByMs 自呼出到首帧提交经过的毫秒数，不小于 0。
     * @param totalMs 展开总时长（毫秒），不小于 1。
     */
    fun plan(lateByMs: Int, totalMs: Int): RadialEntryPlan {
        val compensated = if (lateByMs <= COMPENSATION_LIMIT_MS) lateByMs.coerceAtMost(totalMs) else 0
        val remaining = (totalMs - compensated).coerceAtLeast(1)
        return RadialEntryPlan(
            compensatedMs = compensated,
            startProgress = compensated.toFloat() / totalMs,
            remainingMs = remaining,
            settleDelayMs = (remaining * SETTLE_FRACTION).toLong(),
        )
    }

    /** 收起动画的起播进度；入场尚未走到平尾时不需要跳过，返回 null。 */
    fun retractStartProgress(entryProgress: Float): Float? =
        if (entryProgress > RETRACT_START_PROGRESS) RETRACT_START_PROGRESS else null
}

/**
 * 一帧内整圈共用的形变参数：只取决于手指位置与展开进度，与具体是哪一格无关。
 */
internal class RadialRingDeformation(
    /** 入场过冲在水平方向上的位移（像素），可以为负。 */
    val horizontalOvershootPx: Float,
    /** 手指相对菜单原点的角度（弧度）。 */
    val fingerAngleRadians: Float,
    /** 手指贴近圆弧的程度（0..1）：落在弧线上为 1，走向圆心或滑出圆环时收敛到 0。 */
    val proximity: Float,
    /** 整圈共用的外扩比例。 */
    val globalStretch: Float,
    /** Dock 隆起的影响半径（像素）：指针正下方最高，隔一两格基本不再抬。 */
    val dockInfluencePx: Float,
    /** Dock 隆起的闸门（0..1）：展开进度不足 [RadialItemPlacement.DOCK_GATE_START_PROGRESS] 时为 0。 */
    val dockGate: Float,
    val pixelsPerBaseDp: Float,
    /** 单格外扩量的硬上限（像素）。 */
    val maxStretchPx: Float,
)

/** 一格的落位结果：圆心、画布矩阵缩放比例与缩放后的直径。 */
internal data class RadialItemPose(
    val centerX: Float,
    val centerY: Float,
    /** 画布矩阵缩放的比例。 */
    val scale: Float,
    /** 缩放后的图标直径（像素）。 */
    val diameter: Float,
)

/**
 * 菜单图标的落位：按展开进度把每一格从底角铺到扇形终态，并叠加手指带来的拉伸、Dock 隆起与选中外顶。
 *
 * 所有格共用同一条展开进度，不做错峰：错峰会拉开图标间距，视觉上连成一串残影。
 * 缩放不并入绘制尺寸而交给画布矩阵：drawImage 的目标尺寸是整数像素，尺寸逐帧变化会让图标在整数之间跳动。
 */
internal object RadialItemPlacement {
    /** Dock 隆起的影响半径（以图标直径为单位）。 */
    const val DOCK_REACH = 2.2f

    /** Dock 隆起的最大外移量（dp）：只抬指针附近，弧的两端保持不动。 */
    const val DOCK_LIFT_DP = 8f

    /** Dock 隆起开始的展开进度；展开到这里之后指针靠近才会抬起图标。 */
    const val DOCK_GATE_START_PROGRESS = 0.85f

    private const val DOCK_GATE_PROGRESS_SPAN = 0.15f

    /** 拉伸：手指贴近弧线时，整圈最多外扩的比例。 */
    const val STRETCH_GLOBAL = 0.04f

    /** 拉伸：正对手指的那一格再额外外推的比例，形成被拉起的斜向拖拽感。 */
    const val STRETCH_DIRECTIONAL = 0.06f

    /** 拉伸的生效窗口：手指到原点的距离偏离半径超过这个比例后完全不拉伸。 */
    const val STRETCH_FALLOFF = 0.75f

    /**
     * 外扩量的硬上限（dp）。
     *
     * 外扩会把图标推离手指，手指就得追着往外伸，幅度大了难以操作；单格外扩不超过这个值，
     * 保留呼吸与被拉起的观感，同时不改变手指真正要伸多远才够得着。
     */
    const val STRETCH_MAX_DP = 6f

    /**
     * 计算一帧内整圈共用的形变参数。
     *
     * @param interactive 菜单是否参与手指形变；更多面板模式与命中范围预览不参与，形变归零。
     */
    fun deform(
        anchorOnLeft: Boolean,
        originX: Float,
        originY: Float,
        radius: Float,
        iconDiameter: Float,
        pixelsPerBaseDp: Float,
        radialProgress: Float,
        horizontalOvershoot: Float,
        horizontalOvershootDp: Float,
        fingerX: Float,
        fingerY: Float,
        interactive: Boolean,
    ): RadialRingDeformation {
        val direction = if (anchorOnLeft) 1f else -1f
        val overshoot = direction * horizontalOvershootDp * pixelsPerBaseDp * horizontalOvershoot
        // 拉伸强度只看手指离圆弧有多近：手指正好落在弧线上时最大，走向圆心或滑出圆环都会平滑收敛。
        val ring = radius.coerceAtLeast(1f)
        val fingerDx = fingerX - originX
        val fingerDy = fingerY - originY
        val fingerDistance = hypot(fingerDx, fingerDy)
        val fingerAngle = atan2(fingerDy, fingerDx)
        val proximity =
            if (!interactive) {
                0f
            } else {
                (1f - abs(fingerDistance / ring - 1f) / STRETCH_FALLOFF).coerceIn(0f, 1f)
            }
        val globalStretch = 1f + STRETCH_GLOBAL * proximity
        // Dock 隆起：以手指（弹簧平滑后的位置）为圆心，越近的图标抬得越高。
        val dockInfluence = iconDiameter * DOCK_REACH
        val dockGate =
            if (!interactive) {
                0f
            } else {
                ((radialProgress - DOCK_GATE_START_PROGRESS) / DOCK_GATE_PROGRESS_SPAN).coerceIn(0f, 1f)
            }
        return RadialRingDeformation(
            horizontalOvershootPx = overshoot,
            fingerAngleRadians = fingerAngle,
            proximity = proximity,
            globalStretch = globalStretch,
            dockInfluencePx = dockInfluence,
            dockGate = dockGate,
            pixelsPerBaseDp = pixelsPerBaseDp,
            maxStretchPx = STRETCH_MAX_DP * pixelsPerBaseDp,
        )
    }

    /**
     * 计算一格的落位。
     *
     * @param ringProgress 这一格的选中进度（0..1）。
     * @param dockX Dock 圆心的横坐标（弹簧平滑后的手指位置）。
     * @param dockY Dock 圆心的纵坐标。
     */
    fun place(
        deformation: RadialRingDeformation,
        originX: Float,
        originY: Float,
        itemX: Float,
        itemY: Float,
        iconDiameter: Float,
        radialProgress: Float,
        iconScale: Float,
        contentScale: Float,
        ringProgress: Float,
        dockX: Float,
        dockY: Float,
        selectedPushPercent: Int,
        selectionScalePercent: Int,
    ): RadialItemPose {
        val localProgress = radialProgress.coerceIn(0f, 1f)
        // 拉伸：整圈按贴近程度外扩，正对手指的那一格再额外外推，
        // 观感上是手指拉起一角，而不是整块等比放大。
        val itemVectorX = itemX - originX
        val itemVectorY = itemY - originY
        val itemAngle = atan2(itemVectorY, itemVectorX)
        val facing = cos(itemAngle - deformation.fingerAngleRadians).coerceAtLeast(0f)
        val rawStretch =
            deformation.globalStretch * (1f + STRETCH_DIRECTIONAL * facing * facing * deformation.proximity)
        // 按硬上限收敛：外扩量为（外扩比例 - 1）乘以该格半径，不得超过上限。
        val itemRadius = hypot(itemVectorX, itemVectorY).coerceAtLeast(1f)
        val extra = (rawStretch - 1f) * itemRadius
        val stretch =
            if (extra > deformation.maxStretchPx) {
                1f + deformation.maxStretchPx / itemRadius
            } else {
                rawStretch
            }
        val unitX = itemVectorX / itemRadius
        val unitY = itemVectorY / itemRadius
        // Dock 隆起：只按指针距离做衰减，弧的两端保持不动。
        val dockDistance = hypot(itemX - dockX, itemY - dockY)
        val dockFalloff = (1f - dockDistance / deformation.dockInfluencePx).coerceIn(0f, 1f)
        val emphasis = maxOf(ringProgress, dockFalloff * dockFalloff)
        val dockLift = DOCK_LIFT_DP * deformation.pixelsPerBaseDp * emphasis * deformation.dockGate
        // 选中项沿半径向外顶：比例由「选中外顶」设置控制，只有选中的那一格。
        val selectedPush = ringProgress * iconDiameter * selectedPushPercent / 100f
        val radialOffset = selectedPush + dockLift
        val centerX =
            originX + itemVectorX * localProgress * stretch +
                unitX * radialOffset * localProgress + deformation.horizontalOvershootPx * localProgress
        val centerY =
            originY + itemVectorY * localProgress * stretch +
                unitY * radialOffset * localProgress
        // 选中放大：只作用于被选中的那一格，邻格不放大。
        val emphasisScale = 1f + selectionScalePercent / 100f * ringProgress
        val scale = iconScale * contentScale * emphasisScale
        return RadialItemPose(
            centerX = centerX,
            centerY = centerY,
            scale = scale,
            diameter = iconDiameter * scale,
        )
    }
}

/**
 * 「更多」圆盘的绘制比例：取同一圈应用图标可见内容占比的中位数。
 *
 * 系统图标基本满幅（占比 1），第三方主题图标常带透明内边距（占比 0.7 上下）。圆盘没有自己的图标可量，
 * 只能跟随同圈的应用图标：圆盘按外框满径画时，会比带内边距的相邻图标大一圈。中位数比平均值稳，
 * 混进个别特殊图标也不会把圆盘带偏。圆盘直径本身仍随「图标大小」缩放，与两侧图标一起变大变小。
 */
internal object RadialMorePlateScale {
    /** 圆盘缩到的下限：再小三点会挤成一团，圆盘略大于图标也比三点挤在一起好。 */
    const val MIN_SCALE = 0.55f

    /** [contentRatios] 为每一格图形占外框的比例；不大于 0 的值不参与计算。 */
    fun of(contentRatios: List<Float>): Float {
        val ratios = contentRatios.filter { it > 0f }.sorted()
        if (ratios.isEmpty()) return 1f
        return ratios[ratios.size / 2].coerceIn(MIN_SCALE, 1f)
    }
}

/** 选中流光在一格上的几何：外发光、常亮光圈、星头的位置与粗细。 */
internal data class RadialShimmerFrame(
    /** 外发光的半径与不透明度（未乘选中进度）。 */
    val glowRadius: Float,
    val glowAlpha: Float,
    /** 常亮光圈与流星尾迹所在圆的半径（像素）。 */
    val arcRadius: Float,
    /** 光带宽度（像素）；星头与尾迹的粗细都由它换算。 */
    val arcWidth: Float,
    /** 常亮光圈的不透明度：已含呼吸起伏。 */
    val ringAlpha: Float,
    /** 常亮光圈的线宽（像素）。 */
    val ringStrokeWidth: Float,
    /** 尾迹与星头的不透明度（未按尾迹位置衰减）。 */
    val arcAlpha: Float,
    /** 星头的角度（度）。 */
    val headAngleDegrees: Float,
    val headX: Float,
    val headY: Float,
    /** 五角星的外接半径（像素）。 */
    val starRadius: Float,
    /** 星头外晕的半径与不透明度。 */
    val starGlowRadius: Float,
    val starGlowAlpha: Float,
)

/**
 * 选中流光的几何：由图标尺寸、流光参数与旋转相位算出光圈、尾迹与星头的位置和粗细。
 *
 * 光圈整圈常亮并随旋转做一次呼吸（角度连续，不会跳变）：只在头尾之间画一段时，光带转过去之后这一格就空了；
 * 常亮光圈让选中态表现为持续发光，尾迹是其中跑得最快的一段。
 */
internal object RadialShimmerGeometry {
    /** 呼吸的下限与幅度：光圈亮度随旋转相位在 0.78 到 1 之间起伏。 */
    private const val BREATH_FLOOR = 0.78f
    private const val BREATH_AMPLITUDE = 0.22f

    /** 常亮光圈的亮度与粗细（相对设置里的光带宽度）。 */
    const val METEOR_RING_ALPHA = 0.32f
    const val METEOR_RING_WIDTH_SCALE = 0.62f

    /** 光带与尾迹的最小线宽（像素）。 */
    const val METEOR_MIN_WIDTH_PX = 1.2f

    /** 星头：外接半径相对光带宽度的比例，以及外晕的倍数、亮度与最小半径。 */
    const val METEOR_STAR_RADIUS_SCALE = 0.40f
    const val METEOR_MIN_STAR_RADIUS_PX = 1.4f
    const val METEOR_STAR_GLOW_SCALE = 1.5f
    const val METEOR_STAR_GLOW_ALPHA = 0.55f

    /**
     * 算出一格在这一帧的流光几何。
     *
     * @param diameter 缩放后的图标直径（像素）。
     * @param scale 画布矩阵缩放比例；光带按它同比缩放。
     * @param ringProgress 这一格的选中进度（0..1）。
     * @param shimmerAngleDegrees 选中流光的旋转相位（度）。
     */
    fun frame(
        centerX: Float,
        centerY: Float,
        diameter: Float,
        scale: Float,
        itemPadding: Float,
        ringProgress: Float,
        contentAlpha: Float,
        shimmerAngleDegrees: Float,
        glowAlphaPercent: Int,
        glowRadiusPercent: Int,
        arcAlphaPercent: Int,
        arcWidthPercent: Int,
        arcGapPercent: Int,
    ): RadialShimmerFrame {
        val glowRadius = diameter * glowRadiusPercent / 100f
        val arcRadius = diameter / 2f + itemPadding * scale * arcGapPercent / 100f
        val arcWidth = itemPadding * scale * arcWidthPercent / 100f
        val ringAlpha = ringProgress * contentAlpha
        val arcAlpha = ringAlpha * arcAlphaPercent / 100f
        val breath =
            BREATH_FLOOR + BREATH_AMPLITUDE * sin(Math.toRadians(shimmerAngleDegrees.toDouble()).toFloat())
        val headAngle = shimmerAngleDegrees + RadialMeteorTail.SWEEP_DEGREES
        val radians = Math.toRadians(headAngle.toDouble())
        val headX = centerX + arcRadius * Math.cos(radians).toFloat()
        val headY = centerY + arcRadius * Math.sin(radians).toFloat()
        val starRadius =
            (arcWidth * METEOR_STAR_RADIUS_SCALE).coerceAtLeast(METEOR_MIN_STAR_RADIUS_PX)
        return RadialShimmerFrame(
            glowRadius = glowRadius,
            glowAlpha = glowAlphaPercent / 100f,
            arcRadius = arcRadius,
            arcWidth = arcWidth,
            ringAlpha = arcAlpha * METEOR_RING_ALPHA * breath,
            ringStrokeWidth = (arcWidth * METEOR_RING_WIDTH_SCALE).coerceAtLeast(METEOR_MIN_WIDTH_PX),
            arcAlpha = arcAlpha,
            headAngleDegrees = headAngle,
            headX = headX,
            headY = headY,
            starRadius = starRadius,
            starGlowRadius = starRadius * METEOR_STAR_GLOW_SCALE,
            starGlowAlpha = arcAlpha * METEOR_STAR_GLOW_ALPHA,
        )
    }
}

/**
 * 流星尾迹：从星头身后铺开的一段圆弧，越靠尾部越粗、越淡（亮度按二次衰减）。
 *
 * 尾迹按固定分段近似宽度与亮度的渐变。各段的位置与跨度是常量，线宽与不透明度随光带宽度和不透明度换算。
 */
internal object RadialMeteorTail {
    /** 尾迹扫过的角度与分段数。 */
    const val SWEEP_DEGREES = 220f
    const val SEGMENTS = 20

    private const val TAIL_MIN_WIDTH = 0.15f
    private const val SEGMENT_OVERLAP_DEGREES = 0.6f
    private const val HIDDEN_ALPHA = 0.01f

    /** 一段在整条尾迹上的位置：[far] 为远端比例，[tail] 为亮度衰减因子。 */
    private class Span(val far: Float, val tail: Float, val widthLoad: Float, val sweepAngle: Float)

    private val spans: List<Span> =
        (0 until SEGMENTS).map { step ->
            val near = step / SEGMENTS.toFloat()
            val far = (step + 1) / SEGMENTS.toFloat()
            Span(
                far = far,
                tail = 1f - near,
                widthLoad = TAIL_MIN_WIDTH + far,
                sweepAngle = SWEEP_DEGREES * (far - near) + SEGMENT_OVERLAP_DEGREES,
            )
        }

    /** 第 [step] 段的起始角度（度），自星头身后铺开。 */
    fun startAngle(headAngleDegrees: Float, step: Int): Float =
        headAngleDegrees - SWEEP_DEGREES * spans[step].far

    fun sweepAngle(step: Int): Float = spans[step].sweepAngle

    fun width(arcWidth: Float, step: Int): Float =
        (arcWidth * spans[step].widthLoad * 0.5f).coerceAtLeast(RadialShimmerGeometry.METEOR_MIN_WIDTH_PX)

    /** 第 [step] 段的不透明度。 */
    fun alpha(arcAlpha: Float, step: Int): Float {
        val tail = spans[step].tail
        return arcAlpha * tail * tail
    }

    /** 不透明度低到不可见时不画这一段。 */
    fun isHidden(alpha: Float): Boolean = alpha <= HIDDEN_ALPHA
}

/**
 * 菜单的格数与可用区域：格数决定扇形布局，可用区域决定圆心落点。
 *
 * 「更多」入口固定占最后一格，不参与应用列表索引；隐藏「更多」入口后只剩应用格。
 */
internal object RadialSlots {
    /** 几何最多支持的格数：应用格加上「更多」入口。 */
    const val MAX_RADIAL_SLOTS = 8

    /** 含「更多」入口的格数；隐藏「更多」入口时不计入。 */
    fun count(appCount: Int, hideMore: Boolean): Int = appCount + if (hideMore) 0 else 1

    /** 是否没有任何可画的格子；只作背景层的浮层不需要格子。 */
    fun isEmpty(slotCount: Int, backdropOnly: Boolean): Boolean = slotCount <= 0 && !backdropOnly

    /**
     * 菜单浮层是否有可画的格子：没有时不得创建菜单窗口与全屏触摸层。
     *
     * 应用格为 0 且隐藏「更多」入口时为 0 格；此时若建窗，Compose 不组合内容、收场回调不会到来，
     * 透明触摸层会拦住整机输入。0 格的背景层由 [isEmpty] 单独放行。
     */
    fun hasMenuSlot(appCount: Int, hideMore: Boolean): Boolean = count(appCount, hideMore) > 0

    /**
     * 交给几何计算的格数：至少 1 格、至多 [MAX_RADIAL_SLOTS]。
     *
     * 空目录的 0 格会让 RadialIconGeometry.fit 的参数校验失败，超过上限则超出几何的支持范围。
     */
    fun fitted(slotCount: Int): Int = slotCount.coerceIn(1, MAX_RADIAL_SLOTS)

    /** 扣掉两侧让位之后的可用长度（像素）；不足 1 像素时按 1 像素计，避免后续预算除出 0。 */
    fun usableExtent(totalPx: Int, leading: Float, trailing: Float): Float =
        (totalPx - leading - trailing).coerceAtLeast(1f)
}
