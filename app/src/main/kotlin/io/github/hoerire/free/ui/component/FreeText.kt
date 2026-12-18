package io.github.hoerire.free.ui.component

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.hoerire.free.ui.theme.FreeUI

/**
 * 自研文字：直接落在 [BasicText] 上，不经过任何 Material 组件。
 *
 * 默认样式取 [FreeUI.textStyles.bodyM]；颜色与排版参数由调用方传。
 */
@Composable
internal fun FreeText(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = FreeUI.textStyles.bodyM,
    color: Color = Color.Unspecified,
    fontSize: TextUnit = TextUnit.Unspecified,
    fontWeight: FontWeight? = null,
    fontStyle: FontStyle? = null,
    letterSpacing: TextUnit = TextUnit.Unspecified,
    textAlign: TextAlign? = null,
    lineHeight: TextUnit = TextUnit.Unspecified,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
) {
    // 逐项 merge：调用方传入的项覆盖默认样式，未传入的保持默认，语义与原先的 Text 一致。
    val merged =
        style.merge(
            TextStyle(
                color = color,
                fontSize = fontSize,
                fontWeight = fontWeight,
                fontStyle = fontStyle,
                letterSpacing = letterSpacing,
                lineHeight = lineHeight,
            ),
        )
    val aligned = if (textAlign != null) merged.copy(textAlign = textAlign) else merged
    BasicText(
        text = text,
        modifier = modifier,
        style = aligned,
        maxLines = maxLines,
        overflow = overflow,
    )
}

/**
 * 自研图标规范：一个在 24x24 网格里作图的 lambda。
 *
 * 坐标系固定 24x24，实际绘制时按控件尺寸等比缩放；线条默认 2 单位宽、圆头圆角。
 */
@Immutable
internal class FreeIconSpec(val draw: IconCanvas.() -> Unit)

/** 图标绘制上下文：把 24 网格坐标换算成像素的高层画笔。 */
internal class IconCanvas(
    private val scope: DrawScope,
    private val color: Color,
    private val scale: Float,
) {
    private fun px(v: Float): Float = v * scale

    /** 直线。 */
    fun line(x1: Float, y1: Float, x2: Float, y2: Float, width: Float = 2f) {
        scope.drawLine(
            color = color,
            start = Offset(px(x1), px(y1)),
            end = Offset(px(x2), px(y2)),
            strokeWidth = px(width),
            cap = StrokeCap.Round,
        )
    }

    /** 圆：默认描边，[filled] 为实心。 */
    fun circle(cx: Float, cy: Float, r: Float, filled: Boolean = false, width: Float = 2f) {
        scope.drawCircle(
            color = color,
            radius = px(r),
            center = Offset(px(cx), px(cy)),
            style = if (filled) Fill else Stroke(width = px(width)),
        )
    }

    /** 圆角矩形：默认描边，[filled] 为实心。 */
    fun roundRect(
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        radius: Float = 2f,
        filled: Boolean = false,
        width: Float = 2f,
    ) {
        scope.drawRoundRect(
            color = color,
            topLeft = Offset(px(left), px(top)),
            size = Size(px(right - left), px(bottom - top)),
            cornerRadius = CornerRadius(px(radius)),
            style = if (filled) Fill else Stroke(width = px(width), cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }

    /** 折线/多边形：[closed] 闭合，[filled] 实心。 */
    fun path(
        points: List<Pair<Float, Float>>,
        closed: Boolean = false,
        filled: Boolean = false,
        width: Float = 2f,
    ) {
        if (points.isEmpty()) return
        val p = Path()
        points.forEachIndexed { index, (x, y) ->
            if (index == 0) p.moveTo(px(x), px(y)) else p.lineTo(px(x), px(y))
        }
        if (closed) p.close()
        scope.drawPath(
            path = p,
            color = color,
            style = if (filled) Fill else Stroke(width = px(width), cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }

    /** 圆弧：角度单位是度，0 度指向右侧，顺时针。 */
    fun arc(cx: Float, cy: Float, r: Float, startAngle: Float, sweepAngle: Float, width: Float = 2f) {
        scope.drawArc(
            color = color,
            startAngle = startAngle,
            sweepAngle = sweepAngle,
            useCenter = false,
            topLeft = Offset(px(cx - r), px(cy - r)),
            size = Size(px(r * 2), px(r * 2)),
            style = Stroke(width = px(width), cap = StrokeCap.Round),
        )
    }
}

/**
 * 自研图标：按 [FreeIconSpec] 在 Canvas 上作画，尺寸由调用方 modifier 决定（默认 24dp）。
 */
@Composable
internal fun FreeIcon(
    spec: FreeIconSpec,
    contentDescription: String? = null,
    modifier: Modifier = Modifier,
    tint: Color = FreeUI.colors.labelPrimary,
) {
    Canvas(modifier = if (modifier == Modifier) Modifier.size(24.dp) else modifier) {
        val scale = size.minDimension / 24f
        val paint: IconCanvas.() -> Unit = spec.draw
        with(IconCanvas(this, tint, scale)) { paint() }
    }
}

/** 图标尺寸的公共入口，避免各处散写 dp。 */
internal val FreeIconDefaultSize: Dp = 24.dp

/**
 * 位图/矢量资源图标：给少数随包分发的 drawable（GitHub 标、诊断日志图标等）用。
 *
 * 与 [FreeIcon] 的区别只在于图像来源，着色同样走 tint。
 */
@Composable
internal fun FreeVectorIcon(
    @DrawableRes resId: Int,
    contentDescription: String? = null,
    modifier: Modifier = Modifier,
    tint: Color = FreeUI.colors.labelPrimary,
) {
    Image(
        painter = painterResource(id = resId),
        contentDescription = contentDescription,
        modifier = modifier,
        colorFilter = ColorFilter.tint(tint),
    )
}
