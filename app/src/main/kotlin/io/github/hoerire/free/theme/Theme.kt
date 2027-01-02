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
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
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
import io.github.hoerire.free.ui.component.SystemIconLoader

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

/** 按深浅色构造近不透明磨砂玻璃配色（底部弹层/对话框/底角手势「更多」按钮共用）。 */
internal fun freeGlassColorsFor(dark: Boolean): FreeGlassColors =
    FreeGlassColors(
        surface = Color(SystemStyleRules.Glass.sheetSurfaceArgb(dark)),
        frost = Color(SystemStyleRules.Glass.sheetFrostArgb(dark)),
        strokeTop =
            Color(
                if (dark) {
                    SystemStyleRules.Glass.STROKE_TOP_DARK
                } else {
                    SystemStyleRules.Glass.STROKE_TOP_LIGHT
                },
            ),
        strokeBottom =
            Color(
                if (dark) {
                    SystemStyleRules.Glass.STROKE_BOTTOM_DARK
                } else {
                    SystemStyleRules.Glass.STROKE_BOTTOM_LIGHT
                },
            ),
        sheenTop =
            Color(
                if (dark) {
                    SystemStyleRules.Glass.SHEEN_TOP_DARK
                } else {
                    SystemStyleRules.Glass.SHEEN_TOP_LIGHT
                },
            ),
        sheenBottom =
            Color(
                if (dark) {
                    SystemStyleRules.Glass.SHEEN_BOTTOM_DARK
                } else {
                    SystemStyleRules.Glass.SHEEN_BOTTOM_LIGHT
                },
            ),
        noiseAlpha =
            if (dark) {
                SystemStyleRules.Glass.NOISE_ALPHA_DARK
            } else {
                SystemStyleRules.Glass.NOISE_ALPHA_LIGHT
            },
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
 * 自研图标：按 [FreeIconSpec] 在 Canvas 上作画，尺寸由调用方 modifier 决定（默认 24dp）。
 */
@Composable
internal fun FreeIcon(
    spec: FreeIconSpec,
    contentDescription: String? = null,
    modifier: Modifier = Modifier,
    tint: Color = FreeUI.colors.labelPrimary,
    /** 非空时强制所有图形使用同一颜色（禁用态灰化图标），优先于图标显式颜色。 */
    forceColor: Color? = null,
    /** false 时强制使用 FreeIcons 自绘矢量，不加载官方系统图标（底栏等需要统一描边风格/纯主题着色的场景）。 */
    useSystemIcon: Boolean = true,
) {
    val context = LocalContext.current
    val systemIcon =
        remember(spec, useSystemIcon) {
            // 有系统同款矢量时优先复用；官方原色图标保留原色，单色矢量按主题语义色 tint；
            // 找不到可用系统资源时回退 FreeIcons 自绘矢量。useSystemIcon=false 时始终走自绘。
            if (useSystemIcon) SystemIconLoader.load(context, spec) else null
        }
    Canvas(modifier = if (modifier == Modifier) Modifier.size(24.dp) else modifier) {
        var systemDrawn = false
        if (systemIcon != null) {
            val drawable = systemIcon.drawable
            // 直接绘制系统矢量 Drawable 到目标像素尺寸，保持矢量清晰不预栅格化。
            systemDrawn =
                try {
                    val forcedTint =
                        forceColor ?: if (systemIcon.keepOfficialColors) null else tint
                    if (forcedTint != null) {
                        drawable.setTint(forcedTint.toArgb())
                    } else {
                        // 官方原色图标（如 ColorOS 通知铃铛 #0080FF + 40% 浅蓝圆点）：清除 tint，
                        // 保留官方配色与 fillAlpha，不再被语义色板统一压灰。
                        drawable.setTintList(null)
                    }
                    val width = size.width
                    val height = size.height
                    val intrinsicWidth = drawable.intrinsicWidth
                    val intrinsicHeight = drawable.intrinsicHeight
                    if (intrinsicWidth > 0 && intrinsicHeight > 0 && intrinsicWidth != intrinsicHeight) {
                        // 非正方形系统矢量按固有比例居中绘制，避免被强行拉成正方形导致变形发糊。
                        val fitScale = minOf(width / intrinsicWidth, height / intrinsicHeight)
                        val drawnWidth = intrinsicWidth * fitScale
                        val drawnHeight = intrinsicHeight * fitScale
                        val left = ((width - drawnWidth) / 2f).toInt()
                        val top = ((height - drawnHeight) / 2f).toInt()
                        drawable.setBounds(
                            left,
                            top,
                            (left + drawnWidth + 0.5f).toInt().coerceAtLeast(left + 1),
                            (top + drawnHeight + 0.5f).toInt().coerceAtLeast(top + 1),
                        )
                    } else {
                        drawable.setBounds(
                            0,
                            0,
                            (width + 0.5f).toInt().coerceAtLeast(1),
                            (height + 0.5f).toInt().coerceAtLeast(1),
                        )
                    }
                    drawable.draw(drawContext.canvas.nativeCanvas)
                    true
                } catch (_: Throwable) {
                    false
                }
        }
        if (!systemDrawn) {
            val scale = size.minDimension / 24f
            val paint: IconCanvas.() -> Unit = spec.draw
            with(IconCanvas(this, tint, scale, forceColor)) { paint() }
        }
    }
}

/**
 * 位图/矢量资源图标：给少数随包分发的 drawable（诊断日志图标等）用。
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
 * 字号恢复舒适系统尺度：页面大标题 28sp Medium、栏/弹窗标题 18sp Medium、底部弹层标题 16sp Medium、
 * 设置行标题 16sp Medium、正文 15sp、摘要 13sp、次级说明 12sp、弹层选项 15sp，使用 Medium 而非大号粗体。
 */
@Immutable
internal data class FreeTextStyles(
    /** 13sp 正文（小号）：辅助说明、列表副标题。 */
    val bodyS: TextStyle,
    /** 15sp 正文（标准）：普通段落、表单值与弹窗正文。 */
    val bodyM: TextStyle,
    /** 16sp Medium：设置行标题。 */
    val rowTitle: TextStyle,
    /** 28sp Medium：页面大标题。 */
    val pageTitle: TextStyle,
    /** 18sp Medium：小标题栏标题。 */
    val barTitle: TextStyle,
    /** 18sp Medium：弹窗标题。 */
    val dialogTitle: TextStyle,
    /** 16sp Medium：底部面板标题。 */
    val sheetTitle: TextStyle,
    /** 11sp：底部标签栏文字。 */
    val tabLabel: TextStyle,
    /** 12sp：元信息、包名等次级文字。 */
    val secondary: TextStyle,
    /** 13sp Medium：分组小标题。 */
    val sectionTitle: TextStyle,
    /** 15sp：菜单/底部面板选项行文字。 */
    val menuItem: TextStyle,
    /** 14sp：应用列表行名称。 */
    val appName: TextStyle,
    /** 10sp Medium：角标数字。 */
    val badge: TextStyle,
    /** 16sp：搜索框占位与输入文字。 */
    val fieldText: TextStyle,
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

/** 深色配色：纯黑页面 + 深灰卡片表面（与后台管理兜底表面同色）。 */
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

/** 页面单卡/悬浮底栏/共用卡片当前圆角（默认回退 ColorOS 小窗圆角参考值）。 */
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

    /** 子页面顶栏高度（仅返回按钮，顶栏不再显示标题）。 */
    val topBarBack = SystemStyleRules.Metric.TOP_BAR_BACK_DP.dp

    /** 返回按钮的视觉磨砂圆形直径（40dp，触控区仍为 48dp）与内部系统箭头尺寸。 */
    val topBarBackVisual = SystemStyleRules.Metric.TOP_BAR_BACK_VISUAL_DP.dp
    val topBarBackArrow = SystemStyleRules.Metric.TOP_BAR_BACK_ARROW_DP.dp

    /** 一级根页顶栏高度（无返回按钮、无标题，不组合顶栏，仅状态栏安全区）。 */
    val topBarRoot = SystemStyleRules.Metric.TOP_BAR_ROOT_DP.dp

    /** 首页居中大标题顶栏高度（首页专用，其它根页无顶栏）。 */
    val topBarLarge = SystemStyleRules.Metric.TOP_BAR_LARGE_DP.dp

    /** 二级页悬浮磨砂胶囊顶栏高度/距状态栏顶部/左右边距。 */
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

/**
 * 毛玻璃材质配色：玻璃表面、磨砂补偿、内描边渐变与顶部/底部柔光。
 *
 * 数值来自 [SystemStyleRules.Glass] 的底部弹层近不透明磨砂参数，与后台管理无模糊兜底表面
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
internal val LightFreeGlassColors = freeGlassColorsFor(false)

/** 深色毛玻璃配色。 */
internal val DarkFreeGlassColors = freeGlassColorsFor(true)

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

/** 毛玻璃令牌入口：0.75dp 内描边与浅/深色玻璃配色（供底部弹层/对话框/「更多」按钮复用）。 */
internal object FreeGlass {
    /** 内描边宽度（0.75dp，与后台管理 PANEL_STROKE_DP 一致）。 */
    val strokeWidth = SystemStyleRules.Glass.STROKE_DP.dp

    /** 当前深浅色对应的玻璃配色。 */
    val colors: FreeGlassColors
        @Composable @ReadOnlyComposable
        get() = if (LocalFreeIsDark.current) DarkFreeGlassColors else LightFreeGlassColors

    /** 悬浮玻璃（返回按钮 + 搜索框）配色。 */
    val floating: FreeFloatingGlassColors
        @Composable @ReadOnlyComposable
        get() = if (LocalFreeIsDark.current) DarkFreeFloatingGlassColors else LightFreeFloatingGlassColors

    /** 圆和胶囊共用同一个采样半径；实际模糊只发生在局部缩小图层。 */
    val floatingBlurRadius = SystemStyleRules.Glass.FLOATING_BLUR_RADIUS_DP.dp
}
