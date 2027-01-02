package io.github.hoerire.free.logic.theme

/**
 * 行首彩色图标的语义色相： PreferenceIcon / PreferenceVectorIcon 按图标语义映射到同一色相，
 * 具体色值取 [SystemStyleRules.Light]/[SystemStyleRules.Dark] 的 ICON_* 色板，禁用态统一灰化。
 */
internal enum class IconTone {
    BLUE,
    GREEN,
    ORANGE,
    RED,
    PURPLE,
    TEAL,
    INDIGO,
    PINK,
}

/**
 * 模块界面统一的系统风格设计令牌（纯逻辑，不依赖 Compose 与 Android 资源）。
 *
 * 色值、字号、圆角与尺寸以后台管理（`ColorOsFloatPanel.kt` / `FloatPanelRules.kt`）已验证的
 * ColorOS 官方侧边栏/系统设置观感为基准抽取，供 `theme/Theme.kt` 映射为 Compose 令牌，
 * 再由 `ui/component/FreeKit.kt` 与各页面共用；改版时只调整本文件与 Theme.kt 的映射。
 *
 * 约定：
 * - 页面底色为浅灰（#F3F4F6）或纯黑；首页、分组卡片、对话框与底部弹层使用不透明的
 *   纯白或深灰（#1C1C1E）表面，不跟随壁纸取色。
 * - 强调色统一为系统蓝（浅 #0080FF / 深 #0A84FF），错误色为系统红；不再使用装饰性分隔线。
 * - 行首功能图标统一为清新鲜艳色板（8 个语义色相：天蓝/薄荷绿/青绿/靛蓝为主，薰衣草紫/玫瑰粉/
 *   珊瑚红/杏橙少量点缀，不再使用显旧的黄/棕色）：浅色以系统蓝 #0080FF 为基准、饱和度 86%~100%，
 *   对比度 ≥3.0（对白色卡片与浅灰页面底均达标）；深色同色相提亮增艳、对比度 ≥4.0；禁用态统一灰化。
 *   系统资源图标：官方自带固定语义色/透明度的（如 ColorOS 通知铃铛 #0080FF + 40% 浅蓝圆点、
 *   锁、亮度、应用管理、手势、壁纸、文档、信号等）直接保留官方原色，不再 tint；单色系统矢量按语义
 *   色板着色；自绘图标同色。官方应用/系统图标资源（QQ 应用图标、「关于本机」图标）保持官方原色。
 * - 字号与行高见 [Type]，首页应用标题使用 26sp，二级页标题在顶栏内单独调整。
 * - 圆角沿用后台管理的 28dp 面板 / 12dp 卡片与菜单 / 10dp 预览与菜单项，弹层与输入框各自收口。
 */
internal object SystemStyleRules {

    /** 按深浅色与语义色相取图标色值。 */
    fun icon(tone: IconTone, dark: Boolean): Int = if (dark) Dark.icon(tone) else Light.icon(tone)

    /** 浅色主题令牌（ARGB）。 */
    object Light {
        const val PRIMARY = 0xFF0080FF.toInt()
        const val ON_PRIMARY = 0xFFFFFFFF.toInt()
        const val BACKGROUND = 0xFFF3F4F6.toInt()
        const val SURFACE = 0xFFFFFFFF.toInt()
        const val SURFACE_INSET = 0xFFEEEFF2.toInt()
        const val LABEL_PRIMARY = 0xFF111113.toInt()
        const val LABEL_SECONDARY = 0xFF5F5F65.toInt()
        const val LABEL_TERTIARY = 0xFFB6B6BB.toInt()

        /** 列表行右侧 chevron 中性灰（约 54% 灰，不跟随主色）。 */
        const val CHEVRON = 0xFF8A8A8F.toInt()

        const val DISABLED = 0xFFB6B6BB.toInt()
        const val ERROR = 0xFFFF3B30.toInt()
        const val SWITCH_OFF = 0xFFE5E5EA.toInt()
        const val PRESSED = 0x0F000000
        const val STROKE = 0x14000000
        const val MENU_SURFACE = 0xFAFFFFFF.toInt()
        const val PLACEHOLDER = 0xFFEEEFF2.toInt()

        /**
         * 搜索框放大镜、占位文字与清除按钮的中性灰：系统设置
         * couiColorLabelSecondary / couiColorSecondNeutral = #8A000000。
         */
        const val FIELD_HINT = 0x8A000000.toInt()

        /** 搜索胶囊和返回圆共用的中性底板、下缘柔光（06:38 实拍）。 */
        const val SEARCH_FIELD = 0xFFF5F7F6.toInt()
        const val SEARCH_FIELD_BOTTOM = 0xFFF9FBFA.toInt()

        /** 搜索框输入文字：系统设置 couiColorPrimaryNeutral = #E6000000。 */
        const val SEARCH_FIELD_TEXT = 0xE6000000.toInt()

        /** 搜索框顶部亮白细边峰值色（1dp 高光在最上层）。 */
        const val SEARCH_FIELD_STROKE = 0xF2FFFFFF.toInt()

        /** 返回箭头：系统设置 couiColorPrimaryNeutral（浅色 #E6000000，90% 黑）。 */
        const val BACK_ARROW = 0xE6000000.toInt()

        /**
         * 浅色鲜艳图标色板（以系统蓝 #0080FF 为基准，统一 86%~100% 高饱和、按色相微调明度，
         * 白底对比度约 3.0~4.3、浅灰页面底约 2.8~3.9）：
         * 天蓝/翡翠薄荷绿/青绿/靛蓝为主色，薰衣草紫/玫瑰粉/珊瑚红/杏橙作少量点缀。
         * 绿色取明亮清爽的翡翠薄荷绿 #00A878（白底对比约 3.05），不再用偏沉的 #009E63、
         * 也不再用 #67C292 浅绿；整体保持统一清新且不再发灰发闷。
         */
        const val ICON_BLUE = 0xFF0080FF.toInt()
        const val ICON_GREEN = 0xFF00A878.toInt()
        const val ICON_ORANGE = 0xFFEA580C.toInt()
        const val ICON_RED = 0xFFF04438.toInt()
        const val ICON_PURPLE = 0xFF8B5CF6.toInt()
        const val ICON_TEAL = 0xFF009BA8.toInt()
        const val ICON_INDIGO = 0xFF3F6FFF.toInt()
        const val ICON_PINK = 0xFFF43F7E.toInt()

        /** 版本信息行专属：按参考图线稿采样得到的炭黑（#282C35，对浅色卡片对比约 14:1）。 */
        const val ICON_INK = 0xFF282C35.toInt()

        /** 按语义色相取浅色图标色值。 */
        fun icon(tone: IconTone): Int =
            when (tone) {
                IconTone.BLUE -> ICON_BLUE
                IconTone.GREEN -> ICON_GREEN
                IconTone.ORANGE -> ICON_ORANGE
                IconTone.RED -> ICON_RED
                IconTone.PURPLE -> ICON_PURPLE
                IconTone.TEAL -> ICON_TEAL
                IconTone.INDIGO -> ICON_INDIGO
                IconTone.PINK -> ICON_PINK
            }
    }

    /** 深色主题令牌（ARGB）。 */
    object Dark {
        const val PRIMARY = 0xFF0A84FF.toInt()
        const val ON_PRIMARY = 0xFFFFFFFF.toInt()
        const val BACKGROUND = 0xFF000000.toInt()
        const val SURFACE = 0xFF1C1C1E.toInt()
        const val SURFACE_INSET = 0xFF2B2B2E.toInt()
        const val LABEL_PRIMARY = 0xFFF7F7FA.toInt()
        const val LABEL_SECONDARY = 0xFFB4B4BA.toInt()
        const val LABEL_TERTIARY = 0xFF5C5C61.toInt()

        /** 深色主题列表行右侧 chevron 中性灰白（对应灰白，不跟随主色）。 */
        const val CHEVRON = 0xFFA6A6AB.toInt()

        const val DISABLED = 0xFF5C5C61.toInt()
        const val ERROR = 0xFFFF453A.toInt()
        const val SWITCH_OFF = 0xFF39393D.toInt()
        const val PRESSED = 0x1FFFFFFF
        const val STROKE = 0x26FFFFFF
        const val MENU_SURFACE = 0xFA2B2B2E.toInt()
        const val PLACEHOLDER = 0xFF2B2B2E.toInt()

        /**
         * 搜索框放大镜、占位文字与清除按钮的中性灰：系统设置
         * couiColorLabelSecondary / couiColorSecondNeutral 深色 = #8AFFFFFF。
         */
        const val FIELD_HINT = 0x8AFFFFFF.toInt()

        /** 深色胶囊与返回圆的中性底板、下缘柔光。 */
        const val SEARCH_FIELD = 0xFF262628.toInt()
        const val SEARCH_FIELD_BOTTOM = 0xFF29292C.toInt()

        /** 搜索框输入文字：系统设置深色 coui_search_view_input_text_color_dark = #FFFFFFFF。 */
        const val SEARCH_FIELD_TEXT = 0xFFFFFFFF.toInt()

        /** 深色仅保留低亮度内高光，避免整圈发白。 */
        const val SEARCH_FIELD_STROKE = 0x20FFFFFF

        /** 返回箭头：系统设置 couiColorPrimaryNeutral（深色 #E6FFFFFF，90% 白）。 */
        const val BACK_ARROW = 0xE6FFFFFF.toInt()

        /**
         * 深色鲜艳图标色板（#1C1C1E 卡片表面与纯黑底对比均 ≥4.0，实测约 6.2~11.6）：
         * 与浅色同色相、统一提高明度与饱和度，深底上明亮鲜艳、不发灰发脏；
         * 绿色改为柔和清爽的薄荷绿 #3FD9A0（对比约 9.4），避免 #2EE6A0 的荧光感。
         */
        const val ICON_BLUE = 0xFF4DA3FF.toInt()
        const val ICON_GREEN = 0xFF3FD9A0.toInt()
        const val ICON_ORANGE = 0xFFFB923C.toInt()
        const val ICON_RED = 0xFFF87171.toInt()
        const val ICON_PURPLE = 0xFFA78BFA.toInt()
        const val ICON_TEAL = 0xFF22D3EE.toInt()
        const val ICON_INDIGO = 0xFF7A9BFF.toInt()
        const val ICON_PINK = 0xFFF472B6.toInt()

        /** 版本信息行专属：深色主题下同一中性墨色提亮为 #E6E9EF，保证深底清晰。 */
        const val ICON_INK = 0xFFE6E9EF.toInt()

        /** 按语义色相取深色图标色值。 */
        fun icon(tone: IconTone): Int =
            when (tone) {
                IconTone.BLUE -> ICON_BLUE
                IconTone.GREEN -> ICON_GREEN
                IconTone.ORANGE -> ICON_ORANGE
                IconTone.RED -> ICON_RED
                IconTone.PURPLE -> ICON_PURPLE
                IconTone.TEAL -> ICON_TEAL
                IconTone.INDIGO -> ICON_INDIGO
                IconTone.PINK -> ICON_PINK
            }
    }

    /**
     * 字号（sp）与行高（sp）：在舒适系统尺度上整体缩减 1–2sp（约 7–11%），保持层级比例与行高协调，
     * 最小字号不低于 11sp，点击区与行高匹配。
     */
    object Type {
        const val PAGE_TITLE_SP = 26f
        const val PAGE_TITLE_LINE_SP = 32f
        const val BAR_TITLE_SP = 16f
        const val BAR_TITLE_LINE_SP = 22f
        const val DIALOG_TITLE_SP = 16f
        const val DIALOG_TITLE_LINE_SP = 22f
        const val SHEET_TITLE_SP = 15f
        const val SHEET_TITLE_LINE_SP = 20f
        const val ROW_TITLE_SP = 15f
        const val ROW_TITLE_LINE_SP = 20f
        const val BODY_M_SP = 14f
        const val BODY_M_LINE_SP = 19f
        const val BODY_S_SP = 12f
        const val BODY_S_LINE_SP = 17f
        const val SECONDARY_SP = 11f
        const val SECONDARY_LINE_SP = 15f
        const val SECTION_TITLE_SP = 12f
        const val SECTION_TITLE_LINE_SP = 17f
        const val MENU_ITEM_SP = 14f
        const val MENU_ITEM_LINE_SP = 19f
        const val APP_NAME_SP = 13f
        const val APP_NAME_LINE_SP = 18f
        const val TAB_LABEL_SP = 11f
        const val TAB_LABEL_LINE_SP = 13f
        const val BADGE_SP = 11f
        const val BADGE_LINE_SP = 13f

        /** 搜索框占位与输入文字：按 06:38 官方设置主页截图校准为 15sp（不是 search_bar.xml 的 20sp）。 */
        const val FIELD_TEXT_SP = 15f
        const val FIELD_TEXT_LINE_SP = 20f
    }

    /** 圆角（dp）。 */
    object Shape {
        const val PANEL_DP = 28f
        const val CARD_DP = 12f
        const val PREVIEW_DP = 10f
        const val MENU_DP = 12f
        const val MENU_ITEM_DP = 10f
        const val DIALOG_DP = 20f
        const val SHEET_DP = 24f
        const val FIELD_DP = 12f
        const val BUTTON_DP = 12f

        /**
         * ColorOS 自由浮窗/小窗圆角参考值：本机实测截图约 90px（560dpi≈3.5x）≈26dp，
         * ColorOS/Android 大圆角令牌（config_shapeCornerRadiusXlarge / config_dialogCornerRadius /
         * coui_round_corner_xxxl / coui_panel_os_16_1_radius_28_dp）均为 28dp；运行时读取失败时作为回退。
         */
        const val FREEFORM_CARD_DP = 28f

        /** 卡片/底栏自适应小窗圆角的上下限（放宽到 12–36dp，避免截断真实小窗圆角）。 */
        const val ADAPTIVE_CARD_MIN_DP = 12f
        const val ADAPTIVE_CARD_MAX_DP = 36f

        /** 底栏与分组卡片共用小窗圆角参考值。 */
        const val TAB_BAR_DP = FREEFORM_CARD_DP
        const val TAB_ITEM_DP = 14f
    }

    /** 间距、尺寸与组件度量（dp）。 */
    object Metric {
        const val PAGE_HORIZONTAL_DP = 16f
        const val ITEM_GAP_DP = 12f
        const val BOTTOM_PADDING_DP = 24f
        const val TAB_BAR_HEIGHT_DP = 56f

        /**
         * 二级页圆形返回按钮：触控热区 48dp（系统 coui_toolbar_back_view_tiny_width），
         * 视觉磨砂圆形 40dp（与 40dp 搜索胶囊同径、同材质，圆心保持在 48dp 热区中心）；
         * 箭头 24dp、线宽 1.4（coui_back_arrow_normal，24 格向量）。
         */
        const val TOP_BAR_BACK_DP = 48f
        const val TOP_BAR_BACK_VISUAL_DP = 40f
        const val TOP_BAR_BACK_ARROW_DP = 24f
        const val TOP_BAR_BACK_ARROW_STROKE = 1.4f
        /** 除首页外，其它一级根页不组合顶栏。 */
        const val TOP_BAR_ROOT_DP = 0f

        /** 首页在顶部渐变上居中显示应用标题（26sp），下方条目直接铺在页面底色上。 */
        const val TOP_BAR_LARGE_DP = 50f

        /** 二级页在全宽渐变上显示圆形磨砂返回按钮和标题：行高 56dp，距状态栏下沿 8dp，左右各 16dp。 */
        const val TOP_BAR_FLOATING_HEIGHT_DP = 56f
        const val TOP_BAR_FLOATING_TOP_DP = 8f
        const val TOP_BAR_FLOATING_HORIZONTAL_DP = 16f
        const val ROW_HORIZONTAL_DP = 16f
        const val ROW_VERTICAL_DP = 16f
        const val APP_ROW_VERTICAL_DP = 12f
        const val ROW_MIN_HEIGHT_DP = 56f
        const val CARD_STROKE_DP = 0.5f
        const val ICON_SIZE_DP = 24f
        const val ROW_ICON_BOX_HEIGHT_DP = 32f
        const val ROW_ICON_GAP_DP = 12f
        const val APP_ICON_SIZE_DP = 32f
        const val APP_ICON_BADGE_DP = 14f

        /** 页面内容列表内无标题分组之间的留白：无分隔线，只用间距区分分组。 */
        const val GROUP_GAP_DP = 6f

        /** 非首页列表与状态栏或顶栏之间的留白。 */
        const val PAGE_TOP_GAP_DP = 20f

        /** 多卡片布局中相邻分组卡片之间的垂直间距。 */
        const val CARD_GROUP_GAP_DP = 12f

        /** 首页直铺列表的顶部留白与行内垂直间距。 */
        const val HOME_PAGE_TOP_GAP_DP = 12f
        const val HOME_ROW_VERTICAL_DP = 12f

        /** 卡片内分组标题起点：与卡片内容左边界（行首图标/正文起点）对齐。 */
        const val SECTION_TITLE_START_DP = ROW_HORIZONTAL_DP

        /** 文档/说明型标题起点：与卡片内正文左边界对齐。 */
        const val PAGE_HEADING_START_DP = ROW_HORIZONTAL_DP

        /**
         * 分组标题上下留白对称；卡片首条目补一份标准行垂直间距，使首组标题上下留白一致。
         */
        const val SECTION_TITLE_TOP_DP = 8f
        const val SECTION_TITLE_BOTTOM_DP = 8f
        const val SECTION_TITLE_FIRST_TOP_DP = SECTION_TITLE_TOP_DP + ROW_VERTICAL_DP

        /** 文档正文段落上下留白（许可页等）。 */
        const val PARAGRAPH_VERTICAL_DP = 5f
        const val SWITCH_WIDTH_DP = 44f
        const val SWITCH_HEIGHT_DP = 24f
        const val SWITCH_KNOB_DP = 20f
        const val SWITCH_TOUCH_DP = 44f
        const val SWITCH_TOUCH_HEIGHT_DP = 36f
        const val MENU_ITEM_HEIGHT_DP = 44f
        const val DIALOG_BUTTON_HEIGHT_DP = 44f
        const val DIALOG_VERTICAL_PADDING_DP = 18f
        const val DIALOG_BUTTON_BAR_TOP_DP = 12f
        const val SLIDER_TRACK_DP = 8f
        const val SLIDER_THUMB_DP = 16f
        const val SLIDER_TOUCH_DP = 36f
        const val SLIDER_VALUE_WIDTH_DP = 56f
        const val SLIDER_VERTICAL_DP = 14f
        const val SHEET_HANDLE_TOP_DP = 6f
        const val SHEET_HANDLE_WIDTH_DP = 32f
        const val SHEET_HANDLE_HEIGHT_DP = 4f
        const val SHEET_TITLE_TOP_DP = 6f
        const val SHEET_TITLE_BOTTOM_DP = 8f
        const val SHEET_BOTTOM_SPACING_DP = 16f
        const val SHEET_ELEVATION_DP = 4f
        const val TAB_BAR_ELEVATION_DP = 0f
        const val TAB_ICON_SIZE_DP = 22f
        const val TAB_ICON_GAP_DP = 2f
        const val TAB_INDICATOR_VERTICAL_INSET_DP = 4f
        const val TAB_INDICATOR_HORIZONTAL_INSET_DP = 4f
        /**
         * 搜索框胶囊：按 06:38 官方设置主页截图校准（以截图为验收标准，不再照 search_bar.xml 的 72dp）：
         * 外层触控容器 52dp、内部视觉胶囊高 40dp、全圆角；左右各留 16dp 与下方卡片对齐。
         */
        const val FIELD_HEIGHT_DP = 52f
        const val FIELD_CAPSULE_HEIGHT_DP = 40f

        /** 胶囊视觉内边距：12dp 到 20dp 放大镜左缘（官方截图约 12~16dp，取 12dp 保持文字起点 40dp）。 */
        const val FIELD_PADDING_DP = 12f

        /** 胶囊尾部内边距：12dp，与左侧视觉内边距对称（官方截图清爽、不顶边）。 */
        const val FIELD_END_PADDING_DP = 12f

        /** 清除按钮与输入区之间的间距：系统 coui_search_bar_non_instant_search_inner_gap = 4dp。 */
        const val FIELD_CLEAR_GAP_DP = 4f

        /** 胶囊渐变内高光宽度，不在外部绘制阴影。 */
        const val FIELD_STROKE_DP = 1f

        /** 搜索框在页面中的上/下留白。 */
        const val FIELD_TOP_GAP_DP = 8f
        const val FIELD_BOTTOM_GAP_DP = 4f

        /**
         * 搜索框放大镜：按官方截图校准为 20dp（24 格矢量按 20dp 缩放后可见约 17.2dp）；
         * 图标与文字间距 8dp，文字起点 = 12dp + 20dp + 8dp = 40dp。
         */
        const val SEARCH_ICON_SIZE_DP = 20f
        const val SEARCH_ICON_GAP_DP = 8f
        const val SEARCH_CLEAR_TOUCH_DP = 36f
        const val SEARCH_CLEAR_ICON_DP = 16f
        const val CHECK_ICON_SIZE_DP = 18f
        const val BUTTON_HEIGHT_DP = 48f
    }

    /** 顶部全宽渐变只叠加细噪点；圆形返回按钮和搜索框共用局部模糊与不透明兜底。 */
    object Glass {
        const val NOISE_TILE_PX = 96
        const val NOISE_MAX_ALPHA = 40
        const val NOISE_SEED = 0x46C0FFEE

        /**
         * 06:38 设置实拍中心 #F5F7F6、上下沿近白。底板始终不透明；调和层只与模糊采样混合，
         * 不与屏幕上的原始行混合。白底弹层也保留少量亮度差，轮廓外不画黑影。
         */
        const val FLOATING_BLUR_RADIUS_DP = 20f
        const val FLOATING_TINT_ALPHA_LIGHT = 0xDF / 255f
        const val FLOATING_TINT_ALPHA_DARK = 0xE6 / 255f
        const val FLOATING_TINT_TOP_LIGHT = 0xFFF7F9F8.toInt()
        const val FLOATING_TINT_TOP_DARK = 0xFF2D2D30.toInt()
        const val FLOATING_EDGE_MID_LIGHT = 0x33FFFFFF
        const val FLOATING_EDGE_BOTTOM_LIGHT = 0xFFFFFFFF.toInt()
        const val FLOATING_EDGE_MID_DARK = 0x0AFFFFFF
        const val FLOATING_EDGE_BOTTOM_DARK = 0x30FFFFFF
    }

    /** 底部弹层遮罩的最大不透明度，拖动关闭时逐步减弱。 */
    object Scrim {
        const val SHEET_SCRIM_ALPHA = 0.45f
    }

    /** 动画时长（毫秒）。 */
    object Motion {
        const val PRESS_FEEDBACK_MS = 120

        /**
         * 纵向越界回弹参数：最大位移 56dp、跟手阻尼系数 0.5、松手弹簧 dampingRatio 0.8 / stiffness 400。
         * 与横向分页（HorizontalPager 平台拉伸回弹）的阻尼跟手、弹簧回位手感保持一致。
         */
        const val OVERSCROLL_MAX_DP = 56f
        const val OVERSCROLL_PULL_FACTOR = 0.5f
        /**
         * 纵向回弹 spring 默认参数：对齐 ColorOS 设置列表 SpringOverScroller.springBack
         * （origami friction=12.19 → 37.57，origami tension=16.0×0.82=13.12 → 132.8944，
         * 等效 dampingRatio=37.57/(2√132.8944)≈1.6295，过阻尼平滑回弹不抖动）；
         * 运行时优先读取系统/设置资源覆盖，读不到时使用该平台等效默认值。
         */
        const val OVERSCROLL_SPRING_DAMPING_RATIO = 1.6295f
        const val OVERSCROLL_SPRING_STIFFNESS = 132.8944f
    }

    /**
     * 把 ColorOS 小窗圆角 px 换算为分组卡片和悬浮底栏的圆角 dp。
     *
     * 非法输入（非有限值、<=0、密度非法）回退到 [Shape.FREEFORM_CARD_DP]；
     * 合法值按 [Shape.ADAPTIVE_CARD_MIN_DP]..[Shape.ADAPTIVE_CARD_MAX_DP] 收敛，避免过小或过大。
     */
    fun adaptiveCardCornerRadiusDp(freeformCornerPx: Float, density: Float): Float {
        if (!density.isFinite() || density <= 0f) return Shape.FREEFORM_CARD_DP
        if (!freeformCornerPx.isFinite() || freeformCornerPx <= 0f) return Shape.FREEFORM_CARD_DP
        return adaptiveCardCornerRadiusDp(freeformCornerPx / density)
    }

    /** 已换算为 dp 的小窗圆角收敛到页面卡片/底栏圆角范围；非法输入回退参考值。 */
    fun adaptiveCardCornerRadiusDp(freeformCornerDp: Float): Float {
        if (!freeformCornerDp.isFinite() || freeformCornerDp <= 0f) return Shape.FREEFORM_CARD_DP
        return freeformCornerDp.coerceIn(Shape.ADAPTIVE_CARD_MIN_DP, Shape.ADAPTIVE_CARD_MAX_DP)
    }
}
