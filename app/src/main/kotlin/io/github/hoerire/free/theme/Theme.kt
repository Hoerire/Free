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
import io.github.hoerire.free.logic.theme.SystemStyleRules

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
        moreDot = Color(SystemStyleRules.Light.LABEL_PRIMARY),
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
        moreDot = Color(SystemStyleRules.Dark.LABEL_PRIMARY),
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
        surface = Color(SystemStyleRules.Light.SURFACE),
        onSurface = Color(SystemStyleRules.Light.LABEL_PRIMARY),
    )

private val DarkMorePanelColors =
    MorePanelColors(
        surface = Color(SystemStyleRules.Dark.SURFACE_INSET),
        onSurface = Color(SystemStyleRules.Dark.LABEL_PRIMARY),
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
 * 全站只通过 [FreeUI.colors] 取色，不直接写死 [Color]；浅/深两组色值来自
 * [SystemStyleRules]，与挂机管理（ColorOsFloatPanel/FloatPanelRules）已验证的系统色保持一致。
 * 文本颜色由调用方显式通过参数传入（见 [FreeTextStyles] 的说明），不藏在 TextStyle 里。
 */
@Immutable
internal data class FreeColors(
    /** 主色：按钮、开关打开态、可点击文字、选中态。 */
    val primary: Color,
    /** 主色之上的前景色（主色背景上的文字/图标）。 */
    val onPrimary: Color,
    /** 页面底色：浅色中性浅灰、深色纯黑。 */
    val background: Color,
    /** 抬升层底色：卡片、分组、弹窗、底部面板等浮在页面之上的表面。 */
    val backgroundElevated: Color,
    /** 一级文字：标题、正文。 */
    val labelPrimary: Color,
    /** 二级文字：说明、副标题、未选中图标。 */
    val labelSecondary: Color,
    /** 三级文字：占位、箭头、极弱的提示。 */
    val labelTertiary: Color,
    /** 禁用态的灰。 */
    val disabledNeutral: Color,
    /** 分隔线颜色（低透明度细线，叠在任意底色上都成立）。 */
    val separator: Color,
    /** 错误色。 */
    val error: Color,
    /** 开关关闭态的轨道色。 */
    val switchOff: Color,
    /** 输入框、搜索框、占位底等内嵌区域的填充色。 */
    val surfaceInset: Color,
    /** 系统弹层/菜单表面（接近不透明的浅/深表面）。 */
    val menuSurface: Color,
    /** 轻描边颜色：卡片/弹窗/底部面板边缘。 */
    val stroke: Color,
    /** 列表行、按钮、图标按钮的按压反馈叠加色。 */
    val pressed: Color,
    /** 预览/图标占位的中性次级填充色。 */
    val placeholder: Color,
)

/**
 * 文字样式令牌。
 *
 * 这里只描述字号、字重与行高，颜色一律由调用方传入：同一套样式既能用于正文也能用于浅色按钮上的文字。
 * 字号按 ColorOS 系统设置与挂机管理的紧凑尺度收敛：页面大标题 22sp、栏标题/弹窗标题 16sp、
 * 设置行标题 14sp Medium、正文 14sp、次级说明 12sp、元信息/标签 11sp，不使用大号粗体。
 */
@Immutable
internal data class FreeTextStyles(
    /** 12sp 正文（小号）：辅助说明、列表副标题。 */
    val bodyS: TextStyle,
    /** 14sp 正文（标准）：普通段落、表单值与弹窗正文。 */
    val bodyM: TextStyle,
    /** 14sp Medium：设置行标题。 */
    val rowTitle: TextStyle,
    /** 22sp Medium：页面大标题。 */
    val pageTitle: TextStyle,
    /** 16sp Medium：小标题栏标题。 */
    val barTitle: TextStyle,
    /** 16sp Medium：弹窗标题。 */
    val dialogTitle: TextStyle,
    /** 15sp Medium：底部面板标题。 */
    val sheetTitle: TextStyle,
    /** 11sp：底部标签栏文字。 */
    val tabLabel: TextStyle,
    /** 11sp：元信息、应用名、包名等次级文字。 */
    val secondary: TextStyle,
    /** 12sp Medium：分组小标题。 */
    val sectionTitle: TextStyle,
    /** 14sp：菜单/底部面板选项行文字。 */
    val menuItem: TextStyle,
    /** 12sp：应用列表行名称（与挂机管理卡片应用名同尺度）。 */
    val appName: TextStyle,
    /** 10sp Medium：角标数字。 */
    val badge: TextStyle,
)

/** 浅色配色：中性浅灰页面 + 纯白卡片表面。 */
internal val LightFreeColors =
    FreeColors(
        primary = Color(SystemStyleRules.Light.PRIMARY),
        onPrimary = Color(SystemStyleRules.Light.ON_PRIMARY),
        background = Color(SystemStyleRules.Light.BACKGROUND),
        backgroundElevated = Color(SystemStyleRules.Light.SURFACE),
        labelPrimary = Color(SystemStyleRules.Light.LABEL_PRIMARY),
        labelSecondary = Color(SystemStyleRules.Light.LABEL_SECONDARY),
        labelTertiary = Color(SystemStyleRules.Light.LABEL_TERTIARY),
        disabledNeutral = Color(SystemStyleRules.Light.DISABLED),
        separator = Color(SystemStyleRules.Light.SEPARATOR),
        error = Color(SystemStyleRules.Light.ERROR),
        switchOff = Color(SystemStyleRules.Light.SWITCH_OFF),
        surfaceInset = Color(SystemStyleRules.Light.SURFACE_INSET),
        menuSurface = Color(SystemStyleRules.Light.MENU_SURFACE),
        stroke = Color(SystemStyleRules.Light.STROKE),
        pressed = Color(SystemStyleRules.Light.PRESSED),
        placeholder = Color(SystemStyleRules.Light.PLACEHOLDER),
    )

/** 深色配色：纯黑页面 + 深灰卡片表面（与挂机管理兜底表面同色）。 */
internal val DarkFreeColors =
    FreeColors(
        primary = Color(SystemStyleRules.Dark.PRIMARY),
        onPrimary = Color(SystemStyleRules.Dark.ON_PRIMARY),
        background = Color(SystemStyleRules.Dark.BACKGROUND),
        backgroundElevated = Color(SystemStyleRules.Dark.SURFACE),
        labelPrimary = Color(SystemStyleRules.Dark.LABEL_PRIMARY),
        labelSecondary = Color(SystemStyleRules.Dark.LABEL_SECONDARY),
        labelTertiary = Color(SystemStyleRules.Dark.LABEL_TERTIARY),
        disabledNeutral = Color(SystemStyleRules.Dark.DISABLED),
        separator = Color(SystemStyleRules.Dark.SEPARATOR),
        error = Color(SystemStyleRules.Dark.ERROR),
        switchOff = Color(SystemStyleRules.Dark.SWITCH_OFF),
        surfaceInset = Color(SystemStyleRules.Dark.SURFACE_INSET),
        menuSurface = Color(SystemStyleRules.Dark.MENU_SURFACE),
        stroke = Color(SystemStyleRules.Dark.STROKE),
        pressed = Color(SystemStyleRules.Dark.PRESSED),
        placeholder = Color(SystemStyleRules.Dark.PLACEHOLDER),
    )

/** 默认文字样式（不区分深浅色）。 */
internal val DefaultFreeTextStyles =
    FreeTextStyles(
        bodyS = TextStyle(
            fontSize = SystemStyleRules.Type.BODY_S_SP.sp,
            lineHeight = SystemStyleRules.Type.BODY_S_LINE_SP.sp,
            fontWeight = FontWeight.Normal,
        ),
        bodyM = TextStyle(
            fontSize = SystemStyleRules.Type.BODY_M_SP.sp,
            lineHeight = SystemStyleRules.Type.BODY_M_LINE_SP.sp,
            fontWeight = FontWeight.Normal,
        ),
        rowTitle = TextStyle(
            fontSize = SystemStyleRules.Type.ROW_TITLE_SP.sp,
            lineHeight = SystemStyleRules.Type.ROW_TITLE_LINE_SP.sp,
            fontWeight = FontWeight.Medium,
        ),
        pageTitle = TextStyle(
            fontSize = SystemStyleRules.Type.PAGE_TITLE_SP.sp,
            lineHeight = SystemStyleRules.Type.PAGE_TITLE_LINE_SP.sp,
            fontWeight = FontWeight.Medium,
        ),
        barTitle = TextStyle(
            fontSize = SystemStyleRules.Type.BAR_TITLE_SP.sp,
            lineHeight = SystemStyleRules.Type.BAR_TITLE_LINE_SP.sp,
            fontWeight = FontWeight.Medium,
        ),
        dialogTitle = TextStyle(
            fontSize = SystemStyleRules.Type.DIALOG_TITLE_SP.sp,
            lineHeight = SystemStyleRules.Type.DIALOG_TITLE_LINE_SP.sp,
            fontWeight = FontWeight.Medium,
        ),
        sheetTitle = TextStyle(
            fontSize = SystemStyleRules.Type.SHEET_TITLE_SP.sp,
            lineHeight = SystemStyleRules.Type.SHEET_TITLE_LINE_SP.sp,
            fontWeight = FontWeight.Medium,
        ),
        tabLabel = TextStyle(
            fontSize = SystemStyleRules.Type.TAB_LABEL_SP.sp,
            lineHeight = SystemStyleRules.Type.TAB_LABEL_LINE_SP.sp,
            fontWeight = FontWeight.Normal,
        ),
        secondary = TextStyle(
            fontSize = SystemStyleRules.Type.SECONDARY_SP.sp,
            lineHeight = SystemStyleRules.Type.SECONDARY_LINE_SP.sp,
            fontWeight = FontWeight.Normal,
        ),
        sectionTitle = TextStyle(
            fontSize = SystemStyleRules.Type.SECTION_TITLE_SP.sp,
            lineHeight = SystemStyleRules.Type.SECTION_TITLE_LINE_SP.sp,
            fontWeight = FontWeight.Medium,
        ),
        menuItem = TextStyle(
            fontSize = SystemStyleRules.Type.MENU_ITEM_SP.sp,
            lineHeight = SystemStyleRules.Type.MENU_ITEM_LINE_SP.sp,
            fontWeight = FontWeight.Normal,
        ),
        appName = TextStyle(
            fontSize = SystemStyleRules.Type.APP_NAME_SP.sp,
            lineHeight = SystemStyleRules.Type.APP_NAME_LINE_SP.sp,
            fontWeight = FontWeight.Normal,
        ),
        badge = TextStyle(
            fontSize = SystemStyleRules.Type.BADGE_SP.sp,
            lineHeight = SystemStyleRules.Type.BADGE_LINE_SP.sp,
            fontWeight = FontWeight.Medium,
        ),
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
    val pageHorizontal = SystemStyleRules.Metric.PAGE_HORIZONTAL_DP.dp

    /** 列表里相邻卡片之间的间距。 */
    val itemGap = SystemStyleRules.Metric.ITEM_GAP_DP.dp

    /** 两个分组之间的间距：比 itemGap 大一档，形成视觉分段。 */
    val sectionGap = SystemStyleRules.Metric.SECTION_GAP_DP.dp

    /** 顶部标题区与第一组内容之间的间距。 */
    val headerGap = SystemStyleRules.Metric.HEADER_GAP_DP.dp

    /** 列表底部留白：避免最后一行贴住手势条。 */
    val bottomPadding = SystemStyleRules.Metric.BOTTOM_PADDING_DP.dp

    /** 底栏高度（含导航栏 inset 由调用方处理）。 */
    val tabBarHeight = SystemStyleRules.Metric.TAB_BAR_HEIGHT_DP.dp

    /** 小标题栏高度。 */
    val topBarSmall = SystemStyleRules.Metric.TOP_BAR_SMALL_DP.dp

    /** 首页大标题栏高度。 */
    val topBarLarge = SystemStyleRules.Metric.TOP_BAR_LARGE_DP.dp

    /** 设置行左右内边距。 */
    val rowHorizontal = SystemStyleRules.Metric.ROW_HORIZONTAL_DP.dp

    /** 设置行上下内边距。 */
    val rowVertical = SystemStyleRules.Metric.ROW_VERTICAL_DP.dp

    /** 应用选择行上下内边距：配合 32dp 图标把行高收在 48–56dp。 */
    val appRowVertical = SystemStyleRules.Metric.APP_ROW_VERTICAL_DP.dp

    /** 设置行最小高度（系统菜单行高 44–48dp 的上限）。 */
    val rowMinHeight = SystemStyleRules.Metric.ROW_MIN_HEIGHT_DP.dp

    /** 行间细分隔线左右内缩。 */
    val dividerInset = SystemStyleRules.Metric.DIVIDER_INSET_DP.dp

    /** 行间细分隔线高度。 */
    val dividerHeight = SystemStyleRules.Metric.DIVIDER_HEIGHT_DP.dp

    /** 卡片/弹窗轻描边宽度。 */
    val cardStroke = SystemStyleRules.Metric.CARD_STROKE_DP.dp

    /** 分组小标题左侧起点：与卡片内行文字左边界对齐。 */
    val sectionTitleStart = SystemStyleRules.Metric.SECTION_TITLE_START_DP.dp

    /** 分组小标题上边距。 */
    val sectionTitleTop = SystemStyleRules.Metric.SECTION_TITLE_TOP_DP.dp

    /** 分组小标题下边距。 */
    val sectionTitleBottom = SystemStyleRules.Metric.SECTION_TITLE_BOTTOM_DP.dp

    /** 设置行首图标尺寸。 */
    val iconSize = SystemStyleRules.Metric.ICON_SIZE_DP.dp

    /** 设置行首图标占位高度。 */
    val rowIconBoxHeight = SystemStyleRules.Metric.ROW_ICON_BOX_HEIGHT_DP.dp

    /** 图标与标题之间的间距。 */
    val rowIconGap = SystemStyleRules.Metric.ROW_ICON_GAP_DP.dp

    /** 应用列表图标尺寸。 */
    val appIconSize = SystemStyleRules.Metric.APP_ICON_SIZE_DP.dp

    /** 应用图标右下角分身角标尺寸。 */
    val appIconBadge = SystemStyleRules.Metric.APP_ICON_BADGE_DP.dp

    /** 开关轨道宽。 */
    val switchWidth = SystemStyleRules.Metric.SWITCH_WIDTH_DP.dp

    /** 开关轨道高。 */
    val switchHeight = SystemStyleRules.Metric.SWITCH_HEIGHT_DP.dp

    /** 开关圆钮直径。 */
    val switchKnob = SystemStyleRules.Metric.SWITCH_KNOB_DP.dp

    /** 开关触控区宽。 */
    val switchTouch = SystemStyleRules.Metric.SWITCH_TOUCH_DP.dp

    /** 开关触控区高：不把设置行撑高到系统紧凑行距之外。 */
    val switchTouchHeight = SystemStyleRules.Metric.SWITCH_TOUCH_HEIGHT_DP.dp

    /** 菜单/底部面板选项行高。 */
    val menuItemHeight = SystemStyleRules.Metric.MENU_ITEM_HEIGHT_DP.dp

    /** 对话框按钮高度。 */
    val dialogButtonHeight = SystemStyleRules.Metric.DIALOG_BUTTON_HEIGHT_DP.dp

    /** 对话框上下内边距。 */
    val dialogVerticalPadding = SystemStyleRules.Metric.DIALOG_VERTICAL_PADDING_DP.dp

    /** 对话框按钮条顶部留白。 */
    val dialogButtonBarTop = SystemStyleRules.Metric.DIALOG_BUTTON_BAR_TOP_DP.dp

    /** 底部弹层把手顶部留白。 */
    val sheetHandleTop = SystemStyleRules.Metric.SHEET_HANDLE_TOP_DP.dp

    /** 底部弹层把手尺寸。 */
    val sheetHandleWidth = SystemStyleRules.Metric.SHEET_HANDLE_WIDTH_DP.dp
    val sheetHandleHeight = SystemStyleRules.Metric.SHEET_HANDLE_HEIGHT_DP.dp

    /** 底部弹层标题上下留白。 */
    val sheetTitleTop = SystemStyleRules.Metric.SHEET_TITLE_TOP_DP.dp
    val sheetTitleBottom = SystemStyleRules.Metric.SHEET_TITLE_BOTTOM_DP.dp

    /** 底部弹层内容底部留白（导航栏安全区由组件另行处理）。 */
    val sheetBottomSpacing = SystemStyleRules.Metric.SHEET_BOTTOM_SPACING_DP.dp

    /** 底部弹层玻璃的柔和阴影。 */
    val sheetElevation = SystemStyleRules.Metric.SHEET_ELEVATION_DP.dp

    /** 滑条轨道高度。 */
    val sliderTrack = SystemStyleRules.Metric.SLIDER_TRACK_DP.dp

    /** 滑条圆钮直径。 */
    val sliderThumb = SystemStyleRules.Metric.SLIDER_THUMB_DP.dp

    /** 滑条触控区高度。 */
    val sliderTouch = SystemStyleRules.Metric.SLIDER_TOUCH_DP.dp

    /** 滑条行右侧数值列固定宽度。 */
    val sliderValueWidth = SystemStyleRules.Metric.SLIDER_VALUE_WIDTH_DP.dp

    /** 滑条行上下留白。 */
    val sliderVertical = SystemStyleRules.Metric.SLIDER_VERTICAL_DP.dp

    /** 悬浮底栏阴影。 */
    val tabBarElevation = SystemStyleRules.Metric.TAB_BAR_ELEVATION_DP.dp

    /** 底栏图标尺寸。 */
    val tabIconSize = SystemStyleRules.Metric.TAB_ICON_SIZE_DP.dp

    /** 底栏图标与文字间距。 */
    val tabIconGap = SystemStyleRules.Metric.TAB_ICON_GAP_DP.dp

    /** 底栏拖动高亮块的上下留白。 */
    val tabIndicatorVerticalInset = SystemStyleRules.Metric.TAB_INDICATOR_VERTICAL_INSET_DP.dp

    /** 底栏拖动高亮块的左右留白。 */
    val tabIndicatorHorizontalInset = SystemStyleRules.Metric.TAB_INDICATOR_HORIZONTAL_INSET_DP.dp

    /** 搜索/输入框高度。 */
    val fieldHeight = SystemStyleRules.Metric.FIELD_HEIGHT_DP.dp

    /** 搜索框内放大镜图标尺寸与间距。 */
    val searchIconSize = SystemStyleRules.Metric.SEARCH_ICON_SIZE_DP.dp
    val searchIconGap = SystemStyleRules.Metric.SEARCH_ICON_GAP_DP.dp

    /** 搜索框清除按钮触控区与图标尺寸。 */
    val searchClearTouch = SystemStyleRules.Metric.SEARCH_CLEAR_TOUCH_DP.dp
    val searchClearIcon = SystemStyleRules.Metric.SEARCH_CLEAR_ICON_DP.dp

    /** 列表选中/已添加对勾尺寸。 */
    val checkIconSize = SystemStyleRules.Metric.CHECK_ICON_SIZE_DP.dp

    /** 协议页等主操作按钮高度。 */
    val buttonHeight = SystemStyleRules.Metric.BUTTON_HEIGHT_DP.dp
}

/**
 * 形状令牌：统一圆角尺寸（dp），取值来自 [SystemStyleRules.Shape]。
 *
 * 面板 28dp、卡片/菜单 12dp、预览/菜单项 10dp 与挂机管理一致；其余按系统弹层与表单收口。
 */
internal object FreeShapes {
    val panel = SystemStyleRules.Shape.PANEL_DP.dp
    val card = SystemStyleRules.Shape.CARD_DP.dp
    val preview = SystemStyleRules.Shape.PREVIEW_DP.dp
    val menu = SystemStyleRules.Shape.MENU_DP.dp
    val menuItem = SystemStyleRules.Shape.MENU_ITEM_DP.dp
    val dialog = SystemStyleRules.Shape.DIALOG_DP.dp
    val sheet = SystemStyleRules.Shape.SHEET_DP.dp
    val field = SystemStyleRules.Shape.FIELD_DP.dp
    val button = SystemStyleRules.Shape.BUTTON_DP.dp
    val tabBar = SystemStyleRules.Shape.TAB_BAR_DP.dp
    val tabItem = SystemStyleRules.Shape.TAB_ITEM_DP.dp
}

/** 交互动画令牌：按压反馈等轻快过渡时长（毫秒）。 */
internal object FreeMotion {
    const val pressMs = SystemStyleRules.Motion.PRESS_FEEDBACK_MS
}

/**
 * 毛玻璃材质配色：玻璃表面、磨砂补偿、内描边渐变与顶部/底部柔光。
 *
 * 数值来自 [SystemStyleRules.Glass] 的底部弹层近不透明磨砂参数，与挂机管理无模糊兜底表面
 * 同源（浅 0.93/#F5F6F8、深 0.92/#1E1E20 + 10% 磨砂补偿，等效约 0.94/0.93）；
 * 浅/深色各自成组，由 [FreeGlass.colors] 按系统深浅色提供。
 */
@Immutable
internal data class FreeGlassColors(
    /** 近不透明磨砂表面（含 93%/92% alpha）。 */
    val surface: Color,
    /** 无真实背景模糊时的低透明度磨砂补偿叠加（10%）。 */
    val frost: Color,
    /** 内描边顶部高光。 */
    val strokeTop: Color,
    /** 内描边底部弱光。 */
    val strokeBottom: Color,
    /** 顶部柔光（向下渐隐）。 */
    val sheenTop: Color,
    /** 底部微暗（向上渐隐）。 */
    val sheenBottom: Color,
    /** 细噪点绘制 alpha（0..255）。 */
    val noiseAlpha: Int,
)

/** 浅色毛玻璃配色。 */
internal val LightFreeGlassColors =
    FreeGlassColors(
        surface = Color(SystemStyleRules.Glass.sheetSurfaceArgb(false)),
        frost = Color(SystemStyleRules.Glass.sheetFrostArgb(false)),
        strokeTop = Color(SystemStyleRules.Glass.STROKE_TOP_LIGHT),
        strokeBottom = Color(SystemStyleRules.Glass.STROKE_BOTTOM_LIGHT),
        sheenTop = Color(SystemStyleRules.Glass.SHEEN_TOP_LIGHT),
        sheenBottom = Color(SystemStyleRules.Glass.SHEEN_BOTTOM_LIGHT),
        noiseAlpha = SystemStyleRules.Glass.NOISE_ALPHA_LIGHT,
    )

/** 深色毛玻璃配色。 */
internal val DarkFreeGlassColors =
    FreeGlassColors(
        surface = Color(SystemStyleRules.Glass.sheetSurfaceArgb(true)),
        frost = Color(SystemStyleRules.Glass.sheetFrostArgb(true)),
        strokeTop = Color(SystemStyleRules.Glass.STROKE_TOP_DARK),
        strokeBottom = Color(SystemStyleRules.Glass.STROKE_BOTTOM_DARK),
        sheenTop = Color(SystemStyleRules.Glass.SHEEN_TOP_DARK),
        sheenBottom = Color(SystemStyleRules.Glass.SHEEN_BOTTOM_DARK),
        noiseAlpha = SystemStyleRules.Glass.NOISE_ALPHA_DARK,
    )

/** 毛玻璃令牌入口：0.75dp 内描边与浅/深色玻璃配色（供底部弹层复用）。 */
internal object FreeGlass {
    /** 内描边宽度（0.75dp，与挂机管理 PANEL_STROKE_DP 一致）。 */
    val strokeWidth = SystemStyleRules.Glass.STROKE_DP.dp

    /** 当前深浅色对应的玻璃配色。 */
    val colors: FreeGlassColors
        @Composable @ReadOnlyComposable
        get() = if (LocalFreeIsDark.current) DarkFreeGlassColors else LightFreeGlassColors
}
