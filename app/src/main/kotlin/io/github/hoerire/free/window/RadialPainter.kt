package io.github.hoerire.free.window

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import io.github.hoerire.free.gesture.RadialLayout
import io.github.hoerire.free.logic.RadialBackdropCurve
import io.github.hoerire.free.theme.LocalRadialItemColors
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import io.github.hoerire.free.gesture.CornerSide
import io.github.hoerire.free.logic.RadialItemPlacement
import io.github.hoerire.free.logic.RadialItemPose
import io.github.hoerire.free.logic.RadialMorePlateScale
import io.github.hoerire.free.logic.RadialShimmerFrame
import io.github.hoerire.free.logic.RadialShimmerGeometry
import io.github.hoerire.free.theme.RadialItemColors
import kotlin.math.roundToInt
import android.animation.ValueAnimator
import io.github.hoerire.free.gesture.RadialGeometry
import kotlin.math.PI
import kotlin.math.sin

/**
 * 菜单画布：依次画遮罩、命中范围预览的圆环与菜单图标。
 *
 * 面板模式下菜单按交接曲线淡出：展开进度停在抬手那一刻，由 [CornerRadialOverlayState.handoffEntryProgress] 给出。
 */
@Composable
internal fun CornerRadialCanvas(
    state: CornerRadialOverlayState,
    metrics: RadialVisualMetrics,
    layout: RadialLayout,
    panelProgress: Animatable<Float, *>,
    radialHandoffProgress: Animatable<Float, *>,
    itemRings: List<Animatable<Float, *>>,
    dockX: Float,
    dockY: Float,
    animationsEnabled: Boolean,
    itemPainter: CornerRadialItemPainter,
) {
    val itemColors = LocalRadialItemColors.current
    // 选中流光的旋转相位：只在动画可用时逐帧推进，关闭动画时停在固定角度。
    val shimmerAngle = remember { mutableFloatStateOf(0f) }
    if (animationsEnabled) {
        LaunchedEffect(Unit) {
            var origin = -1L
            while (true) {
                withFrameNanos { now ->
                    if (origin < 0L) origin = now
                    val seconds = (now - origin) / NANOS_PER_SECOND
                    shimmerAngle.floatValue = (seconds * state.shimmer.speedDegPerSecond) % FULL_TURN_DEGREES
                }
            }
        }
    }
    Canvas(modifier = Modifier.fillMaxSize()) {
        // 「更多」面板期间不画遮罩：面板是系统的独立窗口，这一层的暗度会把它压暗，
        // 表现为黑色遮罩覆盖在更多面板之上。
        if (state.backdropOnlyState.value) return@Canvas
        val panelMode = state.panelModeState.value
        val panel =
            if (panelMode && !animationsEnabled) {
                1f
            } else {
                panelProgress.value.coerceIn(0f, 1f)
            }
        val handoff =
            if (panelMode && !animationsEnabled) {
                1f
            } else {
                radialHandoffProgress.value
            }
        val entrySample =
            RadialEntryMotion.sample(
                when {
                    // 预览常驻展开终态；收起动画开始后交回入场进度，照常缩回底角。
                    state.previewModeState.value && !state.retracting.value -> 1f
                    !animationsEnabled -> 1f
                    panelMode -> state.handoffEntryProgress.floatValue
                    else -> state.entryProgress.value
                },
            )
        val handoffVisuals =
            RadialHandoffMotion.sample(
                frozenRevealProgress = entrySample.contentAlpha,
                handoffProgress = handoff,
                panelProgress = panel,
            )
        // 遮罩由这里画（窗口不用 FLAG_DIM_BEHIND），按整段展开、收回时长淡入淡出。
        // 浓度不乘图标的淡入曲线，原因见 RadialBackdropCurve。
        val backdropAlpha =
            RadialBackdropCurve.concentration(state.backdropAlphaState.value, state.entryProgress.value)
        if (backdropAlpha > 0f) {
            drawRect(Color.Black, alpha = backdropAlpha)
        }
        // 进场期间图标恒定不透明：半径展开和位移才是动画主体，跟着淡入走会让前段半透明叠上高速位移，
        // 看起来像残影。淡入只保留给背景遮罩；面板切换时仍按交接曲线淡出。
        val alpha = if (panelMode) entrySample.contentAlpha * handoffVisuals.contentAlpha else 1f
        if (alpha <= 0f) return@Canvas
        // 命中范围预览：虚线圆画在图标之前，随后的图标会盖住圆心，淡填充不压暗图标。
        if (state.previewModeState.value && !state.retracting.value) {
            drawPreviewHitRanges(layout, state.previewHitRadiusPxState.floatValue)
        }
        itemPainter.draw(
            scope = this,
            state = state,
            metrics = metrics,
            layout = layout,
            motion = entrySample,
            contentAlpha = alpha,
            contentScale = if (panelMode) handoffVisuals.contentScale else 1f,
            itemRings = itemRings,
            dockX = dockX,
            dockY = dockY,
            colors = itemColors,
            shimmerAngle = shimmerAngle.floatValue,
        )
    }
}

/**
 * 命中范围预览：每个图标外面一圈淡填充与虚线圆。
 *
 * 半径就是「命中范围」的 dp 值乘以屏幕密度，与手势判定里的进入半径同一口径；
 * 虚线与设置页命中范围预览的虚线一致（7dp 实、5dp 空，线宽 2dp）。
 */
private fun DrawScope.drawPreviewHitRanges(layout: RadialLayout, radius: Float) {
    if (radius <= 0f || layout.itemCenters.isEmpty()) return
    val dash = PathEffect.dashPathEffect(floatArrayOf(7.dp.toPx(), 5.dp.toPx()))
    val stroke = Stroke(width = 2.dp.toPx(), pathEffect = dash)
    layout.itemCenters.forEach { center ->
        val offset = Offset(center.x, center.y)
        drawCircle(color = PREVIEW_HIT_FILL, radius = radius, center = offset)
        drawCircle(color = PREVIEW_HIT_STROKE, radius = radius, center = offset, style = stroke)
    }
}

private const val FULL_TURN_DEGREES = 360f
private const val NANOS_PER_SECOND = 1_000_000_000f

/** 命中范围预览的圆环颜色：主色 #0080FF，虚线 82% 不透明，填充 10%。 */
private val PREVIEW_HIT_STROKE = Color(0xFF0080FF).copy(alpha = 0.82f)
private val PREVIEW_HIT_FILL = Color(0xFF0080FF).copy(alpha = 0.10f)

/**
 * 菜单图标的绘制：按 logic/RadialItemPlacement 的落位画每一格的图标、角标与「更多」圆盘，并叠加选中流光。
 *
 * 缩放通过画布矩阵完成：drawImage 的目标尺寸是整数像素，尺寸逐帧变化会让图标在整数之间来回跳动。
 */
internal class CornerRadialItemPainter {
    /** 图标的圆形裁剪路径；逐格复用，不在每格新建对象。 */
    private val iconClipPath = Path()

    /**
     * 画整圈图标。
     *
     * @param motion 入场曲线在当前进度下的采样。
     * @param contentAlpha 图标与流光效果的不透明度。
     * @param contentScale 面板交接期间的缩放。
     */
    fun draw(
        scope: DrawScope,
        state: CornerRadialOverlayState,
        metrics: RadialVisualMetrics,
        layout: RadialLayout,
        motion: RadialEntryVisuals,
        contentAlpha: Float,
        contentScale: Float,
        itemRings: List<Animatable<Float, *>>,
        dockX: Float,
        dockY: Float,
        colors: RadialItemColors,
        shimmerAngle: Float,
    ) {
        // 拉伸与 Dock 隆起只在菜单响应手指时生效：更多面板模式与命中范围预览不参与。
        val interactive = !state.panelModeState.value && !state.previewModeState.value
        val deformation =
            RadialItemPlacement.deform(
                anchorOnLeft = layout.side == CornerSide.Left,
                originX = layout.origin.x,
                originY = layout.origin.y,
                radius = metrics.radius,
                iconDiameter = metrics.iconDiameter,
                pixelsPerBaseDp = metrics.pixelsPerBaseDp,
                radialProgress = motion.radialProgress,
                horizontalOvershoot = motion.horizontalOvershoot,
                horizontalOvershootDp = RadialEntryMotion.HORIZONTAL_OVERSHOOT_DP,
                fingerX = state.fingerX.floatValue,
                fingerY = state.fingerY.floatValue,
                interactive = interactive,
            )
        // 「更多」圆盘跟随主题图标大小：这一圈图标的可见内容占外框多大，圆盘就按多大画。
        // 主题图标带内边距时，圆盘按外框满径画会比旁边每一格都大一圈。
        val morePlateScale = RadialMorePlateScale.of(state.radialImages.value.map { it.contentRatio })
        val images = state.radialImages.value
        with(scope) {
            layout.itemCenters.forEachIndexed { index, destination ->
                // 所有格共用同一条展开进度（不做错峰：错峰会拉开图标间距，视觉上连成一串残影），
                // 展开与收起都由这条进度驱动。
                val ringProgress = itemRings.getOrNull(index)?.value ?: 0f
                val pose =
                    RadialItemPlacement.place(
                        deformation = deformation,
                        originX = layout.origin.x,
                        originY = layout.origin.y,
                        itemX = destination.x,
                        itemY = destination.y,
                        iconDiameter = metrics.iconDiameter,
                        radialProgress = motion.radialProgress,
                        iconScale = motion.iconScale,
                        contentScale = contentScale,
                        ringProgress = ringProgress,
                        dockX = dockX,
                        dockY = dockY,
                        selectedPushPercent = state.shimmer.selectedPushPercent,
                        selectionScalePercent = state.shimmer.selectionScalePercent,
                    )
                drawItem(
                    state = state,
                    metrics = metrics,
                    layout = layout,
                    motion = motion,
                    images = images,
                    index = index,
                    pose = pose,
                    ringProgress = ringProgress,
                    contentAlpha = contentAlpha,
                    colors = colors,
                    shimmerAngle = shimmerAngle,
                    morePlateScale = morePlateScale,
                )
            }
        }
    }

    /** 画一格：外发光、图标或「更多」圆盘、流光尾迹与星头、角标，按此顺序叠加。 */
    private fun DrawScope.drawItem(
        state: CornerRadialOverlayState,
        metrics: RadialVisualMetrics,
        layout: RadialLayout,
        motion: RadialEntryVisuals,
        images: List<CornerRadialImage>,
        index: Int,
        pose: RadialItemPose,
        ringProgress: Float,
        contentAlpha: Float,
        colors: RadialItemColors,
        shimmerAngle: Float,
        morePlateScale: Float,
    ) {
        withTransform({
            rotate(motion.rotationDegrees, pivot = Offset(pose.centerX, pose.centerY))
        }) {
            // 外发光归「流光特效」：亮度与范围由流光参数决定。
            val shimmer = state.shimmer
            val shimmerFrame =
                if (state.shimmerEnabled && ringProgress > 0f) {
                    RadialShimmerGeometry.frame(
                        centerX = pose.centerX,
                        centerY = pose.centerY,
                        diameter = pose.diameter,
                        scale = pose.scale,
                        itemPadding = metrics.itemPadding,
                        ringProgress = ringProgress,
                        contentAlpha = contentAlpha,
                        shimmerAngleDegrees = shimmerAngle,
                        glowAlphaPercent = shimmer.glowAlphaPercent,
                        glowRadiusPercent = shimmer.glowRadiusPercent,
                        arcAlphaPercent = shimmer.arcAlphaPercent,
                        arcWidthPercent = shimmer.arcWidthPercent,
                        arcGapPercent = shimmer.arcGapPercent,
                    )
                } else {
                    null
                }
            if (shimmerFrame != null) {
                drawShimmerGlow(shimmerFrame, pose.centerX, pose.centerY, ringProgress, contentAlpha)
            }
            if (index < state.catalog.radialApps.size) {
                images.getOrNull(index)?.let { image ->
                    drawSystemImage(image.icon, pose.centerX, pose.centerY, pose.diameter, contentAlpha)
                }
            } else {
                drawMoreItem(pose.centerX, pose.centerY, pose.diameter * morePlateScale, contentAlpha, colors)
            }
            if (shimmerFrame != null) {
                drawShimmerTrail(shimmerFrame, pose.centerX, pose.centerY)
            }
            // 左右菜单的角标分别位于左下角、右下角，避开相邻图标，不参与圆形裁剪。
            images.getOrNull(index)?.let { image ->
                image.badge?.let { badge ->
                    drawBadge(
                        badge,
                        pose.centerX,
                        pose.centerY,
                        pose.diameter,
                        contentAlpha,
                        horizontalOffsetFraction =
                            if (layout.side == CornerSide.Left) image.badgeLeftOffsetFraction else 0f,
                    )
                }
            }
        }
    }

    /** 系统图标：整图满径绘制，并按圆形裁剪。 */
    private fun DrawScope.drawSystemImage(
        image: ImageBitmap,
        centerX: Float,
        centerY: Float,
        size: Float,
        alpha: Float,
    ) {
        if (image.width <= 0 || image.height <= 0 || size <= 0f) return
        // 图标已在目录里裁成圆，这里整图满径绘制，不在每帧量内容包围盒。
        val aspectRatio = image.width.toFloat() / image.height
        val drawWidth = if (aspectRatio >= 1f) size else size * aspectRatio
        val drawHeight = if (aspectRatio >= 1f) size / aspectRatio else size
        val destinationSize =
            IntSize(drawWidth.roundToInt().coerceAtLeast(1), drawHeight.roundToInt().coerceAtLeast(1))
        iconClipPath.rewind()
        iconClipPath.addOval(
            Rect(centerX - size / 2f, centerY - size / 2f, centerX + size / 2f, centerY + size / 2f),
        )
        clipPath(iconClipPath) {
            drawImage(
                image = image,
                srcSize = IntSize(image.width, image.height),
                dstOffset =
                    IntOffset(
                        (centerX - destinationSize.width / 2f).roundToInt(),
                        (centerY - destinationSize.height / 2f).roundToInt(),
                    ),
                dstSize = destinationSize,
                alpha = alpha,
                filterQuality = FilterQuality.High,
            )
        }
    }
}

/** 角标：以图标尺寸绘制，按 [horizontalOffsetFraction] 整体横向平移，不参与圆形裁剪。 */
private fun DrawScope.drawBadge(
    badge: ImageBitmap,
    centerX: Float,
    centerY: Float,
    size: Float,
    alpha: Float,
    horizontalOffsetFraction: Float,
) {
    val pixels = size.roundToInt()
    if (pixels <= 0) return
    drawImage(
        image = badge,
        dstOffset =
            IntOffset(
                (centerX - pixels / 2f + pixels * horizontalOffsetFraction).roundToInt(),
                (centerY - pixels / 2f).roundToInt(),
            ),
        dstSize = IntSize(pixels, pixels),
        alpha = alpha,
        filterQuality = FilterQuality.High,
    )
}

/**
 * 「更多」入口：按 ColorOS 17 工具栏溢出按钮的观感画渐变圆盘与横排三点，配色随深浅色切换。
 *
 * 比例的依据是同一按钮的测量值：40dp 圆盘内放 24dp 图标，随图标直径缩放。
 */
private fun DrawScope.drawMoreItem(
    centerX: Float,
    centerY: Float,
    diameter: Float,
    alpha: Float,
    colors: RadialItemColors,
) {
    val radius = diameter / 2f
    if (radius <= 0f) return
    // 底板保持圆盘：扇形里其它图标都是圆的，换成圆角方形会与相邻图标割裂。
    drawCircle(
        brush =
            Brush.verticalGradient(
                0f to colors.morePlateTop,
                1f to colors.morePlateBottom,
                startY = centerY - radius,
                endY = centerY + radius,
            ),
        radius = radius,
        center = Offset(centerX, centerY),
        alpha = alpha,
    )
    for (offset in -1..1) {
        drawCircle(
            color = colors.moreDot,
            radius = diameter * MORE_DOT_RADIUS_FRACTION,
            center = Offset(centerX + offset * diameter * MORE_DOT_SPACING_FRACTION, centerY),
            alpha = alpha,
        )
    }
}

/** 三点在图标自身坐标系里的半径与间距（24dp 图标放进 40dp 圆盘时的比例）。 */
private const val MORE_DOT_RADIUS_FRACTION = 1.75f / 24f * 0.6f
private const val MORE_DOT_SPACING_FRACTION = 7.125f / 24f * 0.6f

/**
 * 「更多」面板背景层的浓度时间线：原生面板退场时，背景在同一段时间里淡出。
 *
 * 背景效果挂在窗口上。不在面板退场的同一段时间里收掉，窗口移除时背景会突变。
 */
internal class CornerRadialBackdrop {
    /** 背景浓度（0..1）。 */
    private val alphaState = mutableFloatStateOf(1f)
    private var exitAnimator: ValueAnimator? = null

    /** 面板接管：背景浓度拉满。 */
    fun retain() {
        alphaState.floatValue = 1f
    }

    /** 背景退场：沿更多面板的退场曲线淡出，浓度降到阈值后归零并停止。 */
    fun beginExit() {
        exitAnimator?.cancel()
        if (!ValueAnimator.areAnimatorsEnabled()) {
            alphaState.floatValue = 0f
            return
        }
        exitAnimator =
            ValueAnimator.ofFloat(0f, 1f).apply {
                duration = EXIT_DURATION_MS
                addUpdateListener {
                    val alpha = AllAppsPanelMotion.exit(it.currentPlayTime / 1000f).alpha
                    if (alpha <= AllAppsPanelMotion.EXIT_ALPHA_THRESHOLD) {
                        alphaState.floatValue = 0f
                        cancel()
                    } else {
                        alphaState.floatValue = alpha
                    }
                }
                start()
            }
    }

    /** 停止退场动画并把背景浓度清零。 */
    fun hide() {
        cancelExit()
        alphaState.floatValue = 0f
    }

    /** 停止退场动画；正在淡出途中被重新接管或直接隐藏时调用。 */
    fun cancelExit() {
        exitAnimator?.cancel()
        exitAnimator = null
    }

    private companion object {
        /** 背景淡出的时长（毫秒）。 */
        const val EXIT_DURATION_MS = 500L
    }
}

/**
 * 菜单与图标共享屏幕比例。
 *
 * 条目数量主要改变角度；当槽位多到 84° 弧上排不下时（8 格），半径按弦长自动放大，
 * 保证图标之间始终留有 [ITEM_MIN_GAP_DP] 的缝隙。
 */
internal object RadialIconGeometry {
    private const val BASE_SHORT_EDGE_DP = 400f

    /** 基准半径：菜单布局用。 */
    internal const val BASE_RADIUS_DP = 242f

    /** 44 dp 基准；设置页「图标大小」默认值与面板图标缩放的比例基准。 */
    const val BASE_ICON_DIAMETER_DP = 44f

    private const val BASE_ITEM_PADDING_DP = 3.25f

    /** 相邻两格在圆弧上至少留这么多空隙（dp），用来反推最小半径。 */
    private const val ITEM_MIN_GAP_DP = 5f

    /**
     * 命中半径的兜底倍数（设置页没给值时才用）：2.5 倍图标直径。
     * 不做弧线收边，只要离某个图标最近且在命中半径内就选中，手指偏出弧线也能接着选。
     */
    private const val SELECTION_ENTER_FACTOR = 2.5f

    /**
     * 保持半径。0 = 没有保持圈：只要手指离「当前格圆心」比离别的格更远，立刻换格，
     * 即真正意义上的「离开圆心就换」，不做任何迟滞。
     */
    private const val SELECTION_KEEP_RADIUS_PX = 0f

    private const val ICON_MIN_DP = 24f
    private const val ICON_MAX_DP = 72f
    private const val RADIUS_PERCENT_MIN = 60f
    private const val RADIUS_PERCENT_MAX = 150f

    /**
     * [hitRadiusDp] 是设置页「命中范围」的物理 dp 值（40..220），为空时回落到
     * [SELECTION_ENTER_FACTOR] 倍图标直径的缺省口径。
     *
     * 命中半径换算用 [density] 而不是每 dp 像素数：圆环与图标都按窗口比例排布，
     * 命中圈若跟着 fitScale 缩，大屏或有安全区时会明显小于设置值。
     */
    fun fit(
        width: Float,
        height: Float,
        density: Float,
        safeInsets: OverlaySafeInsets,
        itemCount: Int,
        hitRadiusDp: Float? = null,
        /** 设置页「图标大小」；缺省用 44 dp 基准。 */
        iconSizeDp: Float = BASE_ICON_DIAMETER_DP,
        /** 设置页「菜单大小」（百分比）：左右两侧共用，100 为基准半径。 */
        radiusPercent: Float = 100f,
    ): RadialVisualMetrics {
        requireWindow(width, height)
        require(density.isFinite() && density > 0f)
        require(itemCount in 1..8)

        val usableWidth = (width - safeInsets.left - safeInsets.right).coerceAtLeast(0f)
        val usableHeight = (height - safeInsets.top - safeInsets.bottom).coerceAtLeast(0f)
        val perBaseDp = density * ((minOf(width, height) / density) / BASE_SHORT_EDGE_DP)
        val iconDp = iconSizeDp.coerceIn(ICON_MIN_DP, ICON_MAX_DP)
        // 相邻两格在圆弧上的弦长必须 ≥「图标直径 + 缝隙」，据此反推所需半径：
        // 图标变大时半径同比外推；条目变多（最多 7 个应用 + 「更多」= 8 格）时
        // 半径自动放大，否则 84° 弧上 8 个 44dp 图标会互相贴住。
        val crowdedRadiusDp = crowdingRadiusDp(iconDp, itemCount)
        val grownRadiusDp = BASE_RADIUS_DP + (iconDp - BASE_ICON_DIAMETER_DP) / 2f
        val baseRadiusDp = maxOf(grownRadiusDp, crowdedRadiusDp)
        // 「菜单大小」可以缩小，但不能小到格与格重叠。
        val scaledRadiusDp =
            baseRadiusDp * (radiusPercent.coerceIn(RADIUS_PERCENT_MIN, RADIUS_PERCENT_MAX) / 100f)
        val radiusDp = maxOf(scaledRadiusDp, crowdedRadiusDp)
        // 整段四分之一圆弧共用同一条外缘，增删条目时安全区适配就不会改半径。
        // 这条外缘把入场回摆与选中外圈都算在内；选中本身不缩放图标。
        val outerDp =
            radiusDp + iconDp * 1.05f / 2f + BASE_ITEM_PADDING_DP +
                RadialEntryMotion.HORIZONTAL_OVERSHOOT_DP
        val outerPx = outerDp * perBaseDp
        val shrink = minOf(1f, usableWidth / outerPx, usableHeight / outerPx)
        val px = perBaseDp * shrink
        val iconPx = iconDp * px
        val enterRadius =
            if (hitRadiusDp != null && hitRadiusDp > 0f) {
                hitRadiusDp * density
            } else {
                iconPx * SELECTION_ENTER_FACTOR
            }
        return RadialVisualMetrics(
            radius = radiusDp * px,
            plateDiameter = iconPx,
            iconDiameter = iconPx,
            selectionEnterRadius = enterRadius,
            selectionKeepRadius = SELECTION_KEEP_RADIUS_PX,
            itemPadding = BASE_ITEM_PADDING_DP * px,
            pixelsPerBaseDp = px,
        )
    }

    private fun requireWindow(width: Float, height: Float) {
        require(width.isFinite() && width > 0f)
        require(height.isFinite() && height > 0f)
    }

    private fun crowdingRadiusDp(iconDp: Float, itemCount: Int): Float {
        val stepRadians = RadialGeometry.SPAN_DEGREES / itemCount * PI.toFloat() / 180f
        return (iconDp + ITEM_MIN_GAP_DP) / (2f * sin(stepRadians / 2f))
    }
}
