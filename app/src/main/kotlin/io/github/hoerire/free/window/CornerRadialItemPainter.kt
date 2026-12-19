package io.github.hoerire.free.window

import androidx.compose.animation.core.Animatable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import io.github.hoerire.free.gesture.CornerSide
import io.github.hoerire.free.gesture.RadialLayout
import io.github.hoerire.free.logic.RadialItemPlacement
import io.github.hoerire.free.logic.RadialItemPose
import io.github.hoerire.free.logic.RadialMorePlateScale
import io.github.hoerire.free.logic.RadialShimmerFrame
import io.github.hoerire.free.logic.RadialShimmerGeometry
import io.github.hoerire.free.ui.theme.RadialItemColors
import kotlin.math.roundToInt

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
