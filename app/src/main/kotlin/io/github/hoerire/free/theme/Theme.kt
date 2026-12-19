package io.github.hoerire.free.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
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
import androidx.compose.runtime.ReadOnlyComposable

/**
 * 应用/工具图标统一圆角：按边长 22% 取圆角，与系统图标观感一致。
 *
 * 侧栏工具（小布识屏、截屏、屏幕录制等）的原始位图是满幅正方形，
 * 列表与菜单都用这套圆角裁切，避免出现直角方块。
 */
internal val AppEntryIconShape = RoundedCornerShape(percent = 22)

/** 菜单条目的绘制配色；「更多」数值取自同模式下 ColorOS 17 工具栏溢出按钮的实机测量。 */
@Immutable
internal data class RadialItemColors(
    val iconShadeAlpha: Float,
    val morePlateTop: Color,
    val morePlateBottom: Color,
    val moreRim: Color,
    val moreDot: Color,
    val moreShadow: Color,
    val moreShadowSpreadFraction: Float,
    val moreShadowOffsetFraction: Float,
)

private val LightRadialItemColors =
    RadialItemColors(
        iconShadeAlpha = 0f,
        morePlateTop = Color(0xFFF7F7F8),
        morePlateBottom = Color(0xFFF7F7F8),
        moreRim = Color.White,
        moreDot = Color(0xFF181818),
        moreShadow = Color.Black.copy(alpha = 0.05f),
        moreShadowSpreadFraction = 0.25f,
        moreShadowOffsetFraction = 0.03f,
    )

// 深色主题下按钮外沿为向下的浅色微光而非阴影；图标需压暗，否则叠在黑色遮罩上过于刺眼。
private val DarkRadialItemColors =
    RadialItemColors(
        iconShadeAlpha = 0x1F / 255f,
        morePlateTop = Color(0xFF1F1F1F),
        morePlateBottom = Color(0xFF282828),
        moreRim = Color.White.copy(alpha = 0.12f),
        moreDot = Color(0xFFE9E9E9),
        moreShadow = Color.White.copy(alpha = 0.08f),
        moreShadowSpreadFraction = 0.12f,
        moreShadowOffsetFraction = 0.06f,
    )

/** 内建「更多」面板的底色与标签颜色。 */
@Immutable
internal data class MorePanelColors(
    val surface: Color,
    val onSurface: Color,
)

private val LightMorePanelColors =
    MorePanelColors(
        surface = Color(0xFFF8F8FA),
        onSurface = Color(0xFF232326),
    )

private val DarkMorePanelColors =
    MorePanelColors(
        surface = Color(0xFF242427),
        onSurface = Color(0xFFF2F2F4),
    )

internal val LocalRadialItemColors = staticCompositionLocalOf { LightRadialItemColors }

internal val LocalMorePanelColors = staticCompositionLocalOf { LightMorePanelColors }

@Composable
internal fun CornerOverlayTheme(content: @Composable () -> Unit) {
    // 深浅色只在这里解析一次，菜单条目配色与「更多」面板配色共用同一结果。
    val dark = isSystemInDarkTheme()
    val radialItemColors = if (dark) DarkRadialItemColors else LightRadialItemColors
    val morePanelColors = if (dark) DarkMorePanelColors else LightMorePanelColors
    CompositionLocalProvider(
        LocalRadialItemColors provides radialItemColors,
        LocalMorePanelColors provides morePanelColors,
        content = content,
    )
}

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
    // 逐项 merge：调用方传入的项覆盖默认样式，未传入的保持默认，语义与 `Text` 一致。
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

/**
 * 应用配色令牌。
 *
 * 全站只通过 [FreeUI.colors] 取色，不直接写死 [Color]，改色时只需调整本文件的浅色/深色两组常量。
 * 文本颜色由调用方显式通过参数传入（见 [FreeTextStyles] 的说明），不藏在 TextStyle 里。
 */
@Immutable
internal data class FreeColors(
    /** 主色：按钮、开关打开态、可点击文字。 */
    val primary: Color,
    /** 主色之上的前景色（主色背景上的文字/图标）。 */
    val onPrimary: Color,
    /** 页面底色。 */
    val background: Color,
    /** 抬升层底色：卡片、分组、弹窗等浮在页面之上的表面。 */
    val backgroundElevated: Color,
    /** 一级文字：标题、正文。 */
    val labelPrimary: Color,
    /** 二级文字：说明、副标题。 */
    val labelSecondary: Color,
    /** 三级文字：占位、极弱的提示。 */
    val labelTertiary: Color,
    /** 禁用态的灰。 */
    val disabledNeutral: Color,
    /** 分隔线颜色（带透明度，保证叠在任意底色上都成立）。 */
    val separator: Color,
    /** 错误色。 */
    val error: Color,
    /** 开关关闭态的轨道色。 */
    val switchOff: Color,
)

/**
 * 文字样式令牌。
 *
 * 这里只描述字号与字重，颜色一律由调用方传入：同一套样式既能用于正文也能用于浅色按钮上的文字。
 */
@Immutable
internal data class FreeTextStyles(
    /** 13sp 正文（小号）：辅助说明、列表副标题。 */
    val bodyS: TextStyle,
    /** 15sp 正文（标准）：普通段落与表单值。 */
    val bodyM: TextStyle,
    /** 16sp Medium：设置行标题。 */
    val rowTitle: TextStyle,
    /** 28sp SemiBold：页面大标题。 */
    val pageTitle: TextStyle,
    /** 18sp Medium：小标题栏标题。 */
    val barTitle: TextStyle,
    /** 18sp SemiBold：弹窗标题。 */
    val dialogTitle: TextStyle,
    /** 11sp：底部标签栏文字。 */
    val tabLabel: TextStyle,
)

/** 浅色配色。 */
internal val LightFreeColors =
    FreeColors(
        primary = Color(0xFF0080FF),
        onPrimary = Color.White,
        background = Color.White,
        backgroundElevated = Color.White,
        labelPrimary = Color(0xE6000000),
        labelSecondary = Color(0xFF8A8A8E),
        labelTertiary = Color(0xFFC7C7CC),
        disabledNeutral = Color(0xFFC7C7CC),
        separator = Color(0x14000000),
        error = Color(0xFFFF3B30),
        switchOff = Color(0xFFE5E5EA),
    )

/** 深色配色。 */
internal val DarkFreeColors =
    FreeColors(
        primary = Color(0xFF0A84FF),
        onPrimary = Color.White,
        background = Color.Black,
        backgroundElevated = Color(0xFF1C1C1E),
        labelPrimary = Color.White,
        labelSecondary = Color(0xFF8E8E93),
        labelTertiary = Color(0xFF48484A),
        disabledNeutral = Color(0xFF48484A),
        separator = Color(0x1FFFFFFF),
        error = Color(0xFFFF453A),
        switchOff = Color(0xFF39393D),
    )

/** 默认文字样式（不区分深浅色）。 */
internal val DefaultFreeTextStyles =
    FreeTextStyles(
        bodyS = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Normal),
        bodyM = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Normal),
        rowTitle = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.Medium),
        pageTitle = TextStyle(fontSize = 28.sp, fontWeight = FontWeight.SemiBold),
        barTitle = TextStyle(fontSize = 18.sp, fontWeight = FontWeight.Medium),
        dialogTitle = TextStyle(fontSize = 18.sp, fontWeight = FontWeight.SemiBold),
        tabLabel = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Normal),
    )

/** 当前配色，默认浅色，供未包在 [FreeTheme] 内的预览使用。 */
internal val LocalFreeColors = staticCompositionLocalOf { LightFreeColors }

/** 当前文字样式。 */
internal val LocalFreeTextStyles = staticCompositionLocalOf { DefaultFreeTextStyles }

/** 当前是否为深色模式。 */
internal val LocalFreeIsDark = staticCompositionLocalOf { false }

/** 主题令牌的统一入口。 */
internal object FreeUI {
    /** 当前配色。 */
    val colors: FreeColors
        @Composable @ReadOnlyComposable
        get() = LocalFreeColors.current

    /** 当前文字样式。 */
    val textStyles: FreeTextStyles
        @Composable @ReadOnlyComposable
        get() = LocalFreeTextStyles.current

    /** 当前是否深色模式。 */
    val isDark: Boolean
        @Composable @ReadOnlyComposable
        get() = LocalFreeIsDark.current
}

/**
 * 应用主题：跟随系统深浅色，向下提供配色、文字样式与深色标记。
 *
 * @param content 主题作用域内的界面内容。
 */
@Composable
internal fun FreeTheme(content: @Composable () -> Unit) {
    val isDark = isSystemInDarkTheme()
    val colors = if (isDark) DarkFreeColors else LightFreeColors
    CompositionLocalProvider(
        LocalFreeColors provides colors,
        LocalFreeTextStyles provides DefaultFreeTextStyles,
        LocalFreeIsDark provides isDark,
        content = content,
    )
}

/**
 * 页面级间距令牌。
 *
 * 这一层只定义「页与页之间的一致节奏」，控件内部的留白交给自研组件负责：
 * 各页只引用这里的常量，不各写一套 dp，改版时一处调整、全站生效。
 */
internal object FreeTokens {
    /** 页面左右留白，与卡片外边距保持一致。 */
    val pageHorizontal = 16.dp

    /** 列表里相邻卡片之间的间距：卡片底色浅，靠间距分段，8dp 在浅色主题下几乎不可见。 */
    val itemGap = 12.dp

    /** 两个分组之间的间距：比 itemGap 大一档，形成视觉分段。 */
    val sectionGap = 16.dp

    /** 顶部标题区与第一组内容之间的间距。 */
    val headerGap = 12.dp

    /** 列表底部留白：避免最后一行贴住手势条。 */
    val bottomPadding = 24.dp

    /** 底栏高度（含导航栏 inset 由调用方处理）。 */
    val tabBarHeight = 56.dp
}
