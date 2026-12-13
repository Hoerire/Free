package io.github.hoerire.free.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * 应用配色令牌。
 *
 * 全站只通过 [FreeUI.colors] 取色，不直接写死 [Color]，改色时只需调整本文件的浅色/深色两组常量。
 * 注意：文本颜色由调用方显式通过参数传入（见 [FreeTextStyles] 的说明），不藏在 TextStyle 里。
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
