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
import io.github.hoerire.free.ui.theme.LocalRadialItemColors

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
