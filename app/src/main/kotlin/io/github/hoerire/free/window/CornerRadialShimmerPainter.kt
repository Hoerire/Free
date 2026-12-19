package io.github.hoerire.free.window

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import io.github.hoerire.free.logic.RadialMeteorTail
import io.github.hoerire.free.logic.RadialShimmerFrame

/**
 * 选中流光的外发光：以图标为圆心的径向渐变，亮度随选中进度淡入。
 *
 * @param ringProgress 这一格的选中进度（0..1）。
 * @param contentAlpha 整格内容的不透明度。
 */
internal fun DrawScope.drawShimmerGlow(
    frame: RadialShimmerFrame,
    centerX: Float,
    centerY: Float,
    ringProgress: Float,
    contentAlpha: Float,
) {
    drawCircle(
        brush =
            Brush.radialGradient(
                colors = listOf(Color.White.copy(alpha = frame.glowAlpha), Color.Transparent),
                center = Offset(centerX, centerY),
                radius = frame.glowRadius,
            ),
        radius = frame.glowRadius,
        center = Offset(centerX, centerY),
        alpha = ringProgress * contentAlpha,
    )
}

/**
 * 选中流光的常亮光圈、流星尾迹与星头。
 *
 * 尾迹从星头身后铺开，越靠尾部越粗、越淡；星头是一颗柔和亮点加小五角星，绕着光圈运行。
 */
internal fun DrawScope.drawShimmerTrail(frame: RadialShimmerFrame, centerX: Float, centerY: Float) {
    val arcTopLeft = Offset(centerX - frame.arcRadius, centerY - frame.arcRadius)
    val arcSize = Size(frame.arcRadius * 2f, frame.arcRadius * 2f)
    drawArc(
        color = Color.White,
        startAngle = 0f,
        sweepAngle = FULL_TURN_DEGREES,
        useCenter = false,
        topLeft = arcTopLeft,
        size = arcSize,
        alpha = frame.ringAlpha,
        style = Stroke(width = frame.ringStrokeWidth),
    )
    for (step in 0 until RadialMeteorTail.SEGMENTS) {
        val alpha = RadialMeteorTail.alpha(frame.arcAlpha, step)
        if (RadialMeteorTail.isHidden(alpha)) continue
        drawArc(
            color = Color.White,
            startAngle = RadialMeteorTail.startAngle(frame.headAngleDegrees, step),
            sweepAngle = RadialMeteorTail.sweepAngle(step),
            useCenter = false,
            topLeft = arcTopLeft,
            size = arcSize,
            alpha = alpha,
            style = Stroke(width = RadialMeteorTail.width(frame.arcWidth, step)),
        )
    }
    val head = Offset(frame.headX, frame.headY)
    drawCircle(
        brush =
            Brush.radialGradient(
                colors = listOf(Color.White.copy(alpha = frame.starGlowAlpha), Color.Transparent),
                center = head,
                radius = frame.starGlowRadius,
            ),
        radius = frame.starGlowRadius,
        center = head,
    )
    drawStar(head, frame.starRadius, frame.arcAlpha)
}

/** 五角星：外接半径为 [radius]，内接半径是它的 0.45，尖端朝上。 */
private fun DrawScope.drawStar(center: Offset, radius: Float, alpha: Float) {
    val path = Path()
    val points = 5
    for (index in 0 until points * 2) {
        val r = if (index % 2 == 0) radius else radius * 0.45f
        val angle = Math.toRadians(-90.0 + index * 180.0 / points)
        val x = center.x + r * Math.cos(angle).toFloat()
        val y = center.y + r * Math.sin(angle).toFloat()
        if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
    }
    path.close()
    drawPath(path = path, color = Color.White, alpha = alpha)
}

private const val FULL_TURN_DEGREES = 360f
