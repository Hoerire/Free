package io.github.hoerire.free.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.isSystemInDarkTheme
import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.ReadOnlyComposable
import io.github.hoerire.free.logic.theme.IconTone
import io.github.hoerire.free.logic.theme.SystemStyleRules

/**
 * 应用/工具图标统一圆角：按边长 22% 取圆角，与系统图标观感一致。
 *
 * 侧栏工具（小布识屏、截屏、屏幕录制等）的原始位图是满幅正方形，
 * 列表与菜单都用这套圆角裁切，避免出现直角方块。
 */
internal val AppEntryIconShape = RoundedCornerShape(percent = 22)

/** 菜单条目配色：圆盘「更多」按钮使用扁平单色中性 surface 与极细扁平边界线。 */
@Immutable
internal data class RadialItemColors(
    val moreDot: Color,
    val moreSurface: Color,
    val moreBorder: Color,
)

private val LightRadialItemColors =
    RadialItemColors(
        moreDot = Color(SystemStyleRules.Light.LABEL_PRIMARY),
        moreSurface = Color(SystemStyleRules.Light.SURFACE),
        moreBorder = Color(SystemStyleRules.Light.STROKE),
    )

private val DarkRadialItemColors =
    RadialItemColors(
        moreDot = Color(SystemStyleRules.Dark.LABEL_PRIMARY),
        moreSurface = Color(SystemStyleRules.Dark.SURFACE_INSET),
        moreBorder = Color(SystemStyleRules.Dark.STROKE),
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
internal class FreeIconSpec(
    val draw: IconCanvas.() -> Unit,
)

/** 24 网格路径构建器：坐标自动换算为像素，支持三次贝塞尔，用于绘制平滑清晰的扁平轮廓。 */
internal class IconPath(private val path: Path, private val scale: Float) {
    fun moveTo(x: Float, y: Float) {
        path.moveTo(x * scale, y * scale)
    }

    fun lineTo(x: Float, y: Float) {
        path.lineTo(x * scale, y * scale)
    }

    fun cubicTo(x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float) {
        path.cubicTo(x1 * scale, y1 * scale, x2 * scale, y2 * scale, x3 * scale, y3 * scale)
    }

    fun close() {
        path.close()
    }
}

/** 图标绘制上下文：把 24 网格坐标换算成像素的高层画笔。 */
internal class IconCanvas(
    private val scope: DrawScope,
    private val tintColor: Color,
    private val scale: Float,
    private val forceColor: Color? = null,
) {
    private fun px(v: Float): Float = v * scale

    /** 本次绘制颜色：禁用强制单色优先，其次图标显式颜色，最后取主题传入 tint。 */
    private fun paintColor(color: Color?): Color = forceColor ?: color ?: tintColor

    /** 直线。 */
    fun line(x1: Float, y1: Float, x2: Float, y2: Float, width: Float = 2f, color: Color? = null) {
        scope.drawLine(
            color = paintColor(color),
            start = Offset(px(x1), px(y1)),
            end = Offset(px(x2), px(y2)),
            strokeWidth = px(width),
            cap = StrokeCap.Round,
        )
    }

    /** 圆：默认描边，[filled] 为实心。 */
    fun circle(cx: Float, cy: Float, r: Float, filled: Boolean = false, width: Float = 2f, color: Color? = null) {
        scope.drawCircle(
            color = paintColor(color),
            radius = px(r),
            center = Offset(px(cx), px(cy)),
            style = if (filled) Fill else Stroke(width = px(width)),
        )
    }

    /** 椭圆：默认描边，[filled] 为实心（多色图标的眼睛/嘴/脚等）。 */
    fun ellipse(
        cx: Float,
        cy: Float,
        rx: Float,
        ry: Float,
        filled: Boolean = false,
        width: Float = 2f,
        color: Color? = null,
    ) {
        val paint = paintColor(color)
        scope.drawOval(
            color = paint,
            topLeft = Offset(px(cx - rx), px(cy - ry)),
            size = Size(px(rx * 2), px(ry * 2)),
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
        color: Color? = null,
    ) {
        scope.drawRoundRect(
            color = paintColor(color),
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
        color: Color? = null,
    ) {
        if (points.isEmpty()) return
        val p = Path()
        points.forEachIndexed { index, (x, y) ->
            if (index == 0) p.moveTo(px(x), px(y)) else p.lineTo(px(x), px(y))
        }
        if (closed) p.close()
        scope.drawPath(
            path = p,
            color = paintColor(color),
            style = if (filled) Fill else Stroke(width = px(width), cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }

    /**
     * 平滑路径：坐标在 24 网格上，可直接写三次贝塞尔曲线。
     * [filled] 为 true 时实心填充；[width] > 0 时再叠加同色圆头描边包边，
     * 用于圆润折角或直接绘制线形图标，单路径绘制可避免碎片拼接产生接缝与毛刺。
     */
    fun shape(filled: Boolean = true, width: Float = 0f, color: Color? = null, build: IconPath.() -> Unit) {
        val paint = paintColor(color)
        val path = Path()
        val builder = IconPath(path, scale)
        build.invoke(builder)
        if (filled) {
            scope.drawPath(path = path, color = paint, style = Fill)
        }
        val strokeWidth = if (width > 0f) width else if (!filled) 2f else 0f
        if (strokeWidth > 0f) {
            scope.drawPath(
                path = path,
                color = paint,
                style = Stroke(
                    width = px(strokeWidth),
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round,
                ),
            )
        }
    }

    /** 圆弧：角度单位是度，0 度指向右侧，顺时针。 */
    fun arc(
        cx: Float,
        cy: Float,
        r: Float,
        startAngle: Float,
        sweepAngle: Float,
        width: Float = 2f,
        color: Color? = null,
    ) {
        scope.drawArc(
            color = paintColor(color),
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
 * 位图/矢量资源图标：给少数随包分发的 drawable（诊断日志图标等）用。
 *
 * 随包资源从 painterResource 加载，统一按 tint 着色。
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
 * [SystemStyleRules]，与后台管理（ColorOsFloatPanel/FloatPanelRules）已验证的系统色保持一致。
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
    /** 三级文字：占位、极弱的提示。 */
    val labelTertiary: Color,
    /** 列表行右侧 chevron 中性灰（不跟随主色）。 */
    val chevron: Color,
    /** 禁用态的灰。 */
    val disabledNeutral: Color,
    /** 错误色。 */
    val error: Color,
    /** 行首功能图标语义色板（扁平彩色，浅/深两套均满足对比度门槛）。 */
    val iconBlue: Color,
    val iconGreen: Color,
    val iconOrange: Color,
    val iconRed: Color,
    val iconPurple: Color,
    val iconTeal: Color,
    val iconIndigo: Color,
    val iconPink: Color,
    /** 版本信息行专属的原图线稿墨色（浅色炭黑 / 深色提亮，非语义色相）。 */
    val iconInk: Color,
    /** 开关关闭态的轨道色。 */
    val switchOff: Color,
    /** 输入框、占位底等内嵌区域的填充色。 */
    val surfaceInset: Color,
    /** 系统弹层/菜单表面（接近不透明的浅/深表面）。 */
    val menuSurface: Color,
    /** 轻描边颜色：卡片/弹窗/底部面板边缘。 */
    val stroke: Color,
    /** 列表行、按钮、图标按钮的按压反馈叠加色。 */
    val pressed: Color,
    /** 预览/图标占位的中性次级填充色。 */
    val placeholder: Color,
    /** 搜索框放大镜、占位文字与清除按钮的中性灰：系统设置 #8A000000 / #8AFFFFFF。 */
    val fieldHint: Color,
    /** 搜索胶囊的主体与下缘填充色。 */
    val searchField: Color,
    val searchFieldBottom: Color,
    /** 搜索框输入文字色：系统设置 #E6000000 浅 / #FFFFFFFF 深。 */
    val searchFieldText: Color,
    /** 搜索胶囊沿内缘的渐变高光峰值。 */
    val searchFieldStroke: Color,
) {
    /** 按语义色相取当前主题的图标色。 */
    fun icon(tone: IconTone): Color =
        when (tone) {
            IconTone.BLUE -> iconBlue
            IconTone.GREEN -> iconGreen
            IconTone.ORANGE -> iconOrange
            IconTone.RED -> iconRed
            IconTone.PURPLE -> iconPurple
            IconTone.TEAL -> iconTeal
            IconTone.INDIGO -> iconIndigo
            IconTone.PINK -> iconPink
        }
}

/**
 * 文字样式令牌。
 *
 * 这里只描述字号、字重与行高，颜色一律由调用方传入：同一套样式既能用于正文也能用于浅色按钮上的文字。
 * 字号与行高取自 [SystemStyleRules.Type]，首页应用标题使用 pageTitle，二级页单独调整标题字号。
 */
@Immutable
internal data class FreeTextStyles(
    /** 正文（小号）：辅助说明、列表副标题。 */
    val bodyS: TextStyle,
    /** 正文（标准）：普通段落、表单值与弹窗正文。 */
    val bodyM: TextStyle,
    /** 设置行标题。 */
    val rowTitle: TextStyle,
    /** 首页应用标题。 */
    val pageTitle: TextStyle,
    /** 小标题栏标题。 */
    val barTitle: TextStyle,
    /** 弹窗标题。 */
    val dialogTitle: TextStyle,
    /** 底部面板标题。 */
    val sheetTitle: TextStyle,
    /** 底部标签栏文字。 */
    val tabLabel: TextStyle,
    /** 元信息、包名等次级文字。 */
    val secondary: TextStyle,
    /** 分组小标题。 */
    val sectionTitle: TextStyle,
    /** 菜单/底部面板选项行文字。 */
    val menuItem: TextStyle,
    /** 应用列表行名称。 */
    val appName: TextStyle,
    /** 角标数字。 */
    val badge: TextStyle,
    /** 搜索框占位与输入文字。 */
    val fieldText: TextStyle,
)

/** 浅色配色：中性浅灰页面底色，首页、分组卡片与弹层共用不透明白色表面。 */
internal val LightFreeColors =
    FreeColors(
        primary = Color(SystemStyleRules.Light.PRIMARY),
        onPrimary = Color(SystemStyleRules.Light.ON_PRIMARY),
        background = Color(SystemStyleRules.Light.BACKGROUND),
        backgroundElevated = Color(SystemStyleRules.Light.SURFACE),
        labelPrimary = Color(SystemStyleRules.Light.LABEL_PRIMARY),
        labelSecondary = Color(SystemStyleRules.Light.LABEL_SECONDARY),
        labelTertiary = Color(SystemStyleRules.Light.LABEL_TERTIARY),
        chevron = Color(SystemStyleRules.Light.CHEVRON),
        disabledNeutral = Color(SystemStyleRules.Light.DISABLED),
        error = Color(SystemStyleRules.Light.ERROR),
        iconBlue = Color(SystemStyleRules.Light.ICON_BLUE),
        iconGreen = Color(SystemStyleRules.Light.ICON_GREEN),
        iconOrange = Color(SystemStyleRules.Light.ICON_ORANGE),
        iconRed = Color(SystemStyleRules.Light.ICON_RED),
        iconPurple = Color(SystemStyleRules.Light.ICON_PURPLE),
        iconTeal = Color(SystemStyleRules.Light.ICON_TEAL),
        iconIndigo = Color(SystemStyleRules.Light.ICON_INDIGO),
        iconPink = Color(SystemStyleRules.Light.ICON_PINK),
        iconInk = Color(SystemStyleRules.Light.ICON_INK),
        switchOff = Color(SystemStyleRules.Light.SWITCH_OFF),
        surfaceInset = Color(SystemStyleRules.Light.SURFACE_INSET),
        menuSurface = Color(SystemStyleRules.Light.MENU_SURFACE),
        stroke = Color(SystemStyleRules.Light.STROKE),
        pressed = Color(SystemStyleRules.Light.PRESSED),
        placeholder = Color(SystemStyleRules.Light.PLACEHOLDER),
        fieldHint = Color(SystemStyleRules.Light.FIELD_HINT),
        searchField = Color(SystemStyleRules.Light.SEARCH_FIELD),
        searchFieldBottom = Color(SystemStyleRules.Light.SEARCH_FIELD_BOTTOM),
        searchFieldText = Color(SystemStyleRules.Light.SEARCH_FIELD_TEXT),
        searchFieldStroke = Color(SystemStyleRules.Light.SEARCH_FIELD_STROKE),
    )

/** 深色配色：纯黑页面底色，首页、分组卡片与弹层共用不透明深灰表面。 */
internal val DarkFreeColors =
    FreeColors(
        primary = Color(SystemStyleRules.Dark.PRIMARY),
        onPrimary = Color(SystemStyleRules.Dark.ON_PRIMARY),
        background = Color(SystemStyleRules.Dark.BACKGROUND),
        backgroundElevated = Color(SystemStyleRules.Dark.SURFACE),
        labelPrimary = Color(SystemStyleRules.Dark.LABEL_PRIMARY),
        labelSecondary = Color(SystemStyleRules.Dark.LABEL_SECONDARY),
        labelTertiary = Color(SystemStyleRules.Dark.LABEL_TERTIARY),
        chevron = Color(SystemStyleRules.Dark.CHEVRON),
        disabledNeutral = Color(SystemStyleRules.Dark.DISABLED),
        error = Color(SystemStyleRules.Dark.ERROR),
        iconBlue = Color(SystemStyleRules.Dark.ICON_BLUE),
        iconGreen = Color(SystemStyleRules.Dark.ICON_GREEN),
        iconOrange = Color(SystemStyleRules.Dark.ICON_ORANGE),
        iconRed = Color(SystemStyleRules.Dark.ICON_RED),
        iconPurple = Color(SystemStyleRules.Dark.ICON_PURPLE),
        iconTeal = Color(SystemStyleRules.Dark.ICON_TEAL),
        iconIndigo = Color(SystemStyleRules.Dark.ICON_INDIGO),
        iconPink = Color(SystemStyleRules.Dark.ICON_PINK),
        iconInk = Color(SystemStyleRules.Dark.ICON_INK),
        switchOff = Color(SystemStyleRules.Dark.SWITCH_OFF),
        surfaceInset = Color(SystemStyleRules.Dark.SURFACE_INSET),
        menuSurface = Color(SystemStyleRules.Dark.MENU_SURFACE),
        stroke = Color(SystemStyleRules.Dark.STROKE),
        pressed = Color(SystemStyleRules.Dark.PRESSED),
        placeholder = Color(SystemStyleRules.Dark.PLACEHOLDER),
        fieldHint = Color(SystemStyleRules.Dark.FIELD_HINT),
        searchField = Color(SystemStyleRules.Dark.SEARCH_FIELD),
        searchFieldBottom = Color(SystemStyleRules.Dark.SEARCH_FIELD_BOTTOM),
        searchFieldText = Color(SystemStyleRules.Dark.SEARCH_FIELD_TEXT),
        searchFieldStroke = Color(SystemStyleRules.Dark.SEARCH_FIELD_STROKE),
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
        fieldText = TextStyle(
            fontSize = SystemStyleRules.Type.FIELD_TEXT_SP.sp,
            lineHeight = SystemStyleRules.Type.FIELD_TEXT_LINE_SP.sp,
            fontWeight = FontWeight.Normal,
        ),
    )

/** 当前配色，默认浅色，供未包在 [FreeTheme] 内的预览使用。 */
internal val LocalFreeColors = staticCompositionLocalOf { LightFreeColors }

/** 当前文字样式。 */
internal val LocalFreeTextStyles = staticCompositionLocalOf { DefaultFreeTextStyles }

/** 当前是否为深色模式。 */
internal val LocalFreeIsDark = staticCompositionLocalOf { false }

/** 分组卡片、悬浮底栏与共用卡片的当前圆角（默认回退 ColorOS 小窗圆角参考值）。 */
internal val LocalCardCornerRadius = staticCompositionLocalOf { FreeShapes.card }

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
/**
 * 系统大圆角资源：framework 的 `config_shapeCornerRadiusXlarge`（ColorOS 17 / 本机实测为 28dp，
 * 与截图实测小窗圆角（约 90px@3.5x≈26dp，ColorOS 大圆角令牌 28dp）一致）。
 * 读取失败（资源缺失/非法）时返回 null，由规则回退到 28dp 参考常量。
 */
private const val SYSTEM_LARGE_CORNER_DIMEN = "config_shapeCornerRadiusXlarge"

private fun readSystemLargeCornerPx(context: Context): Pair<Float, Float>? =
    runCatching {
        val resources = context.resources
        val id = resources.getIdentifier(SYSTEM_LARGE_CORNER_DIMEN, "dimen", "android")
        if (id == 0) return@runCatching null
        val px = resources.getDimension(id)
        val density = resources.displayMetrics.density
        if (px.isFinite() && px > 0f && density.isFinite() && density > 0f) px to density else null
    }.getOrNull()

@Composable
private fun rememberSystemCardCornerRadius(): Dp {
    val context = LocalContext.current
    val density = LocalDensity.current.density
    return remember(context, density) {
        val measured = readSystemLargeCornerPx(context)
        val radiusDp =
            if (measured != null) {
                SystemStyleRules.adaptiveCardCornerRadiusDp(measured.first, measured.second)
            } else {
                SystemStyleRules.adaptiveCardCornerRadiusDp(SystemStyleRules.Shape.FREEFORM_CARD_DP)
            }
        radiusDp.dp
    }
}

/**
 * 应用主题：跟随系统深浅色，向下提供配色、文字样式、深色标记与卡片圆角。
 *
 * @param content 主题作用域内的界面内容。
 */
@Composable
internal fun FreeTheme(content: @Composable () -> Unit) {
    val isDark = isSystemInDarkTheme()
    val colors = if (isDark) DarkFreeColors else LightFreeColors
    val cardCornerRadius = rememberSystemCardCornerRadius()
    CompositionLocalProvider(
        LocalFreeColors provides colors,
        LocalFreeTextStyles provides DefaultFreeTextStyles,
        LocalFreeIsDark provides isDark,
        LocalCardCornerRadius provides cardCornerRadius,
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

    /** 列表底部留白：避免最后一行贴住手势条。 */
    val bottomPadding = SystemStyleRules.Metric.BOTTOM_PADDING_DP.dp

    /** 底栏高度（含导航栏 inset 由调用方处理）。 */
    val tabBarHeight = SystemStyleRules.Metric.TAB_BAR_HEIGHT_DP.dp

    /** 二级页圆形返回按钮的触控区边长。 */
    val topBarBack = SystemStyleRules.Metric.TOP_BAR_BACK_DP.dp

    /** 返回按钮的视觉磨砂圆形直径（40dp，触控区仍为 48dp）与内部系统箭头尺寸。 */
    val topBarBackVisual = SystemStyleRules.Metric.TOP_BAR_BACK_VISUAL_DP.dp
    val topBarBackArrow = SystemStyleRules.Metric.TOP_BAR_BACK_ARROW_DP.dp

    /** 首页以外的一级根页不组合顶栏，只保留状态栏安全区和顶部渐变。 */
    val topBarRoot = SystemStyleRules.Metric.TOP_BAR_ROOT_DP.dp

    /** 首页居中大标题顶栏高度（首页专用，其它根页无顶栏）。 */
    val topBarLarge = SystemStyleRules.Metric.TOP_BAR_LARGE_DP.dp

    /** 二级页渐变上方的圆形返回按钮与标题：行高、距状态栏下沿的间距、左右边距。 */
    val topBarFloatingHeight = SystemStyleRules.Metric.TOP_BAR_FLOATING_HEIGHT_DP.dp
    val topBarFloatingTop = SystemStyleRules.Metric.TOP_BAR_FLOATING_TOP_DP.dp
    val topBarFloatingHorizontal = SystemStyleRules.Metric.TOP_BAR_FLOATING_HORIZONTAL_DP.dp

    /** 设置行左右内边距。 */
    val rowHorizontal = SystemStyleRules.Metric.ROW_HORIZONTAL_DP.dp

    /** 设置行上下内边距。 */
    val rowVertical = SystemStyleRules.Metric.ROW_VERTICAL_DP.dp

    /** 应用选择行上下内边距：配合 32dp 图标把行高收在 48–56dp。 */
    val appRowVertical = SystemStyleRules.Metric.APP_ROW_VERTICAL_DP.dp

    /** 设置行最小高度（系统菜单行高 44–48dp 的上限）。 */
    val rowMinHeight = SystemStyleRules.Metric.ROW_MIN_HEIGHT_DP.dp

    /** 卡片/弹窗轻描边宽度。 */
    val cardStroke = SystemStyleRules.Metric.CARD_STROKE_DP.dp

    /** 页面内容列表内无标题分组之间的留白。 */
    val groupGap = SystemStyleRules.Metric.GROUP_GAP_DP.dp

    /** 页面卡片距顶栏/状态栏的起始留白。 */
    val pageTopGap = SystemStyleRules.Metric.PAGE_TOP_GAP_DP.dp

    /** 多卡片布局中相邻分组卡片之间的垂直间距。 */
    val cardGroupGap = SystemStyleRules.Metric.CARD_GROUP_GAP_DP.dp

    /** 首页专属紧凑间距（仅首页使用）。 */
    val homePageTopGap = SystemStyleRules.Metric.HOME_PAGE_TOP_GAP_DP.dp
    val homeRowVertical = SystemStyleRules.Metric.HOME_ROW_VERTICAL_DP.dp

    /** 分组标题左侧起点：与页面内容左边界对齐。 */
    val sectionTitleStart = SystemStyleRules.Metric.SECTION_TITLE_START_DP.dp

    /** 文档/说明型标题左侧起点：与页面正文左边界对齐。 */
    val pageHeadingStart = SystemStyleRules.Metric.PAGE_HEADING_START_DP.dp

    /** 分组小标题上边距（与下边距对称，叠加行 padding 后视觉上下留白一致）。 */
    val sectionTitleTop = SystemStyleRules.Metric.SECTION_TITLE_TOP_DP.dp

    /** 分组小标题下边距。 */
    val sectionTitleBottom = SystemStyleRules.Metric.SECTION_TITLE_BOTTOM_DP.dp

    /** 卡片首条目分组标题上边距（补一份行 padding，保持卡片内首组上下留白一致）。 */
    val sectionTitleFirstTop = SystemStyleRules.Metric.SECTION_TITLE_FIRST_TOP_DP.dp

    /** 文档正文段落上下留白。 */
    val paragraphVertical = SystemStyleRules.Metric.PARAGRAPH_VERTICAL_DP.dp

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

    /** 搜索/输入框外层触控容器高度（52dp），内部视觉胶囊高 40dp。 */
    val fieldHeight = SystemStyleRules.Metric.FIELD_HEIGHT_DP.dp

    /** 搜索框视觉胶囊高度（系统 coui_search_bar_normal_background_height = 40dp）。 */
    val fieldCapsuleHeight = SystemStyleRules.Metric.FIELD_CAPSULE_HEIGHT_DP.dp

    /** 搜索框胶囊起始内边距（官方截图校准：12dp 到 20dp 放大镜左缘，文字起点 40dp）。 */
    val fieldPadding = SystemStyleRules.Metric.FIELD_PADDING_DP.dp

    /** 搜索框胶囊尾部内边距（官方截图校准：12dp，与左侧对称）。 */
    val fieldEndPadding = SystemStyleRules.Metric.FIELD_END_PADDING_DP.dp

    /** 清除按钮与输入区之间的间距（系统 coui_search_bar_non_instant_search_inner_gap = 4dp）。 */
    val fieldClearGap = SystemStyleRules.Metric.FIELD_CLEAR_GAP_DP.dp

    /** 搜索框胶囊的内高光宽度。 */
    val fieldStroke = SystemStyleRules.Metric.FIELD_STROKE_DP.dp

    /** 搜索框在页面中的上/下留白。 */
    val fieldTopGap = SystemStyleRules.Metric.FIELD_TOP_GAP_DP.dp
    val fieldBottomGap = SystemStyleRules.Metric.FIELD_BOTTOM_GAP_DP.dp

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
 * 组件直接使用卡片、弹窗、弹层、输入框、按钮与底栏圆角；面板/预览/菜单项等基础圆角
 * 仍由 [SystemStyleRules.Shape] 与后台管理保持同一组数值。
 */
internal object FreeShapes {
    /** 卡片/底栏默认圆角：ColorOS 小窗圆角参考值 28dp（运行时由 [LocalCardCornerRadius] 覆盖）。 */
    val card = SystemStyleRules.Shape.FREEFORM_CARD_DP.dp
    val dialog = SystemStyleRules.Shape.DIALOG_DP.dp
    val sheet = SystemStyleRules.Shape.SHEET_DP.dp
    val field = SystemStyleRules.Shape.FIELD_DP.dp

    /** 搜索框胶囊：全圆角（圆角=高度的一半）。 */
    val fieldCapsule = RoundedCornerShape(percent = 50)
    val button = SystemStyleRules.Shape.BUTTON_DP.dp
    val tabBar = SystemStyleRules.Shape.TAB_BAR_DP.dp
    val tabItem = SystemStyleRules.Shape.TAB_ITEM_DP.dp
}

/** 交互动画令牌：按压反馈等轻快过渡时长（毫秒）。 */
internal object FreeMotion {
    const val pressMs = SystemStyleRules.Motion.PRESS_FEEDBACK_MS
}

/** 调和层覆盖在真实模糊上；底板兜底，描边最后画，圆和胶囊不再各配一套颜色。 */
@Immutable
internal data class FreeFloatingGlassColors(
    val base: Color,
    val tintTop: Color,
    val tint: Color,
    val tintBottom: Color,
    val edgeTop: Color,
    val edgeMid: Color,
    val edgeBottom: Color,
)

internal fun freeFloatingGlassColorsFor(dark: Boolean): FreeFloatingGlassColors {
    val glass = SystemStyleRules.Glass
    val colors = if (dark) DarkFreeColors else LightFreeColors
    val alpha = if (dark) glass.FLOATING_TINT_ALPHA_DARK else glass.FLOATING_TINT_ALPHA_LIGHT
    return FreeFloatingGlassColors(
        base = colors.searchField,
        tintTop = Color(if (dark) glass.FLOATING_TINT_TOP_DARK else glass.FLOATING_TINT_TOP_LIGHT).copy(alpha = alpha),
        tint = colors.searchField.copy(alpha = alpha),
        tintBottom = colors.searchFieldBottom.copy(alpha = alpha),
        edgeTop = colors.searchFieldStroke,
        edgeMid = Color(if (dark) glass.FLOATING_EDGE_MID_DARK else glass.FLOATING_EDGE_MID_LIGHT),
        edgeBottom = Color(if (dark) glass.FLOATING_EDGE_BOTTOM_DARK else glass.FLOATING_EDGE_BOTTOM_LIGHT),
    )
}

internal val LightFreeFloatingGlassColors = freeFloatingGlassColorsFor(false)
internal val DarkFreeFloatingGlassColors = freeFloatingGlassColorsFor(true)

/** 圆形返回按钮与搜索框共用的悬浮玻璃令牌。 */
internal object FreeGlass {
    /** 悬浮玻璃（返回按钮 + 搜索框）配色。 */
    val floating: FreeFloatingGlassColors
        @Composable @ReadOnlyComposable
        get() = if (LocalFreeIsDark.current) DarkFreeFloatingGlassColors else LightFreeFloatingGlassColors

    /** 圆和胶囊共用同一个采样半径；实际模糊只发生在局部缩小图层。 */
    val floatingBlurRadius = SystemStyleRules.Glass.FLOATING_BLUR_RADIUS_DP.dp
}
