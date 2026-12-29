package io.github.hoerire.free.logic.theme

/**
 * 模块界面统一的系统风格设计令牌（纯逻辑，不依赖 Compose 与 Android 资源）。
 *
 * 色值、字号、圆角与尺寸以挂机管理（`ColorOsFloatPanel.kt` / `FloatPanelRules.kt`）已验证的
 * ColorOS 官方侧边栏/系统设置观感为基准抽取，供 `theme/Theme.kt` 映射为 Compose 令牌，
 * 再由 `ui/component/FreeKit.kt` 与各页面共用；改版时只调整本文件与 Theme.kt 的映射。
 *
 * 约定：
 * - 浅色：中性浅灰页面底（#F3F4F6）+ 纯白卡片/弹层表面；深色：纯黑页面底 + #1C1C1E 卡片表面，
 *   与挂机管理毛玻璃兜底表面保持同一组中性色，不跟随壁纸取色。
 * - 强调色统一为系统蓝（浅 #0080FF / 深 #0A84FF），错误色为系统红；分隔线为低透明度细线。
 * - 字体紧凑：页面大标题 22sp、栏标题/弹窗标题 16sp、设置行标题 14sp medium、正文 14sp、
 *   次级说明 12sp、应用名/元信息 11sp；不使用大号粗体。
 * - 圆角沿用挂机管理的 28dp 面板 / 12dp 卡片与菜单 / 10dp 预览与菜单项，弹层与输入框各自收口。
 */
internal object SystemStyleRules {

    /** 浅色主题令牌（ARGB）。 */
    object Light {
        const val PRIMARY = 0xFF0080FF.toInt()
        const val ON_PRIMARY = 0xFFFFFFFF.toInt()
        const val BACKGROUND = 0xFFF3F4F6.toInt()
        const val SURFACE = 0xFFFFFFFF.toInt()
        const val SURFACE_INSET = 0xFFEEEFF2.toInt()
        const val LABEL_PRIMARY = 0xFF1F1F21.toInt()
        const val LABEL_SECONDARY = 0xFF78787D.toInt()
        const val LABEL_TERTIARY = 0xFFB6B6BB.toInt()
        const val DISABLED = 0xFFB6B6BB.toInt()
        const val SEPARATOR = 0x14000000
        const val ERROR = 0xFFFF3B30.toInt()
        const val SWITCH_OFF = 0xFFE5E5EA.toInt()
        const val PRESSED = 0x0F000000
        const val STROKE = 0x14000000
        const val MENU_SURFACE = 0xFAFFFFFF.toInt()
        const val PLACEHOLDER = 0xFFEEEFF2.toInt()
    }

    /** 深色主题令牌（ARGB）。 */
    object Dark {
        const val PRIMARY = 0xFF0A84FF.toInt()
        const val ON_PRIMARY = 0xFFFFFFFF.toInt()
        const val BACKGROUND = 0xFF000000.toInt()
        const val SURFACE = 0xFF1C1C1E.toInt()
        const val SURFACE_INSET = 0xFF2B2B2E.toInt()
        const val LABEL_PRIMARY = 0xFFF2F2F4.toInt()
        const val LABEL_SECONDARY = 0xFF9A9AA0.toInt()
        const val LABEL_TERTIARY = 0xFF5C5C61.toInt()
        const val DISABLED = 0xFF5C5C61.toInt()
        const val SEPARATOR = 0x1FFFFFFF
        const val ERROR = 0xFFFF453A.toInt()
        const val SWITCH_OFF = 0xFF39393D.toInt()
        const val PRESSED = 0x1FFFFFFF
        const val STROKE = 0x26FFFFFF
        const val MENU_SURFACE = 0xFA2B2B2E.toInt()
        const val PLACEHOLDER = 0xFF2B2B2E.toInt()
    }

    /** 字号（sp）与行高（sp）。 */
    object Type {
        const val PAGE_TITLE_SP = 22f
        const val PAGE_TITLE_LINE_SP = 28f
        const val BAR_TITLE_SP = 16f
        const val BAR_TITLE_LINE_SP = 22f
        const val DIALOG_TITLE_SP = 16f
        const val DIALOG_TITLE_LINE_SP = 22f
        const val SHEET_TITLE_SP = 15f
        const val SHEET_TITLE_LINE_SP = 20f
        const val ROW_TITLE_SP = 14f
        const val ROW_TITLE_LINE_SP = 20f
        const val BODY_M_SP = 14f
        const val BODY_M_LINE_SP = 20f
        const val BODY_S_SP = 12f
        const val BODY_S_LINE_SP = 17f
        const val SECONDARY_SP = 11f
        const val SECONDARY_LINE_SP = 15f
        const val SECTION_TITLE_SP = 12f
        const val SECTION_TITLE_LINE_SP = 16f
        const val MENU_ITEM_SP = 14f
        const val MENU_ITEM_LINE_SP = 20f
        const val APP_NAME_SP = 12f
        const val APP_NAME_LINE_SP = 16f
        const val TAB_LABEL_SP = 11f
        const val TAB_LABEL_LINE_SP = 14f
        const val BADGE_SP = 10f
        const val BADGE_LINE_SP = 12f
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
        const val TAB_BAR_DP = 28f
        const val TAB_ITEM_DP = 14f
    }

    /** 间距、尺寸与组件度量（dp）。 */
    object Metric {
        const val PAGE_HORIZONTAL_DP = 16f
        const val ITEM_GAP_DP = 12f
        const val SECTION_GAP_DP = 16f
        const val HEADER_GAP_DP = 12f
        const val BOTTOM_PADDING_DP = 24f
        const val TAB_BAR_HEIGHT_DP = 56f
        const val TOP_BAR_SMALL_DP = 52f
        const val TOP_BAR_LARGE_DP = 60f
        const val ROW_HORIZONTAL_DP = 16f
        const val ROW_VERTICAL_DP = 10f
        const val APP_ROW_VERTICAL_DP = 8f
        const val ROW_MIN_HEIGHT_DP = 48f
        const val DIVIDER_INSET_DP = 16f
        const val DIVIDER_HEIGHT_DP = 0.5f
        const val CARD_STROKE_DP = 0.5f
        const val SECTION_TITLE_START_DP = 32f
        const val SECTION_TITLE_TOP_DP = 8f
        const val SECTION_TITLE_BOTTOM_DP = 4f
        const val ICON_SIZE_DP = 22f
        const val ROW_ICON_BOX_HEIGHT_DP = 32f
        const val ROW_ICON_GAP_DP = 12f
        const val APP_ICON_SIZE_DP = 32f
        const val APP_ICON_BADGE_DP = 14f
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
        const val SLIDER_VERTICAL_DP = 8f
        const val SHEET_HANDLE_TOP_DP = 6f
        const val SHEET_HANDLE_WIDTH_DP = 32f
        const val SHEET_HANDLE_HEIGHT_DP = 4f
        const val SHEET_TITLE_TOP_DP = 6f
        const val SHEET_TITLE_BOTTOM_DP = 8f
        const val SHEET_BOTTOM_SPACING_DP = 16f
        const val SHEET_ELEVATION_DP = 4f
        const val TAB_BAR_ELEVATION_DP = 4f
        const val TAB_ICON_SIZE_DP = 22f
        const val TAB_ICON_GAP_DP = 2f
        const val TAB_INDICATOR_VERTICAL_INSET_DP = 4f
        const val TAB_INDICATOR_HORIZONTAL_INSET_DP = 4f
        const val FIELD_HEIGHT_DP = 44f
        const val SEARCH_ICON_SIZE_DP = 18f
        const val SEARCH_ICON_GAP_DP = 8f
        const val SEARCH_CLEAR_TOUCH_DP = 36f
        const val SEARCH_CLEAR_ICON_DP = 14f
        const val CHECK_ICON_SIZE_DP = 18f
        const val BUTTON_HEIGHT_DP = 48f
    }

    /**
     * 毛玻璃材质令牌：与挂机管理（FloatPanelMaterialRules / FloatPanelColors）同源。
     *
     * 浅/深玻璃底色与透明度（60% / 56%）、顶部高光/底部微暗、0.75dp 渐变内描边、细噪点
     * 均取自挂机管理已验证的系统毛玻璃参数；模块内同窗口无法安全做真实背景模糊，因此另加
     * 一层低透明度磨砂补偿（frost），在不掩盖下层内容的前提下保证玻璃上的标签可读。
     */
    object Glass {
        const val ALPHA_LIGHT = 0.60f
        const val ALPHA_DARK = 0.56f
        const val FROST_OVERLAY_ALPHA = 0.16f
        private const val SURFACE_RGB_LIGHT = 0xF3F4F6
        private const val SURFACE_RGB_DARK = 0x1C1C1E
        const val STROKE_DP = 0.75f
        const val STROKE_TOP_LIGHT = 0xCCFFFFFF.toInt()
        const val STROKE_BOTTOM_LIGHT = 0x40FFFFFF
        const val STROKE_TOP_DARK = 0x66FFFFFF
        const val STROKE_BOTTOM_DARK = 0x1FFFFFFF
        const val SHEEN_TOP_LIGHT = 0x32FFFFFF
        const val SHEEN_BOTTOM_LIGHT = 0x12000000
        const val SHEEN_TOP_DARK = 0x14FFFFFF
        const val SHEEN_BOTTOM_DARK = 0x33000000
        const val NOISE_ALPHA_LIGHT = 80
        const val NOISE_ALPHA_DARK = 90
        const val NOISE_TILE_PX = 96
        const val NOISE_MAX_ALPHA = 40
        const val NOISE_SEED = 0x46C0FFEE
        /** 底部弹层玻璃的噪点强度系数：只保留极轻颗粒，不盖过内容。 */
        const val SHEET_NOISE_SCALE = 0.35f
        /**
         * 底部弹层近不透明磨砂玻璃参数：对齐挂机管理无模糊兜底表面
         * （浅 0.93/#F5F6F8、深 0.92/#1E1E20），再叠加一层 10% 磨砂补偿，
         * 等效不透明度约 0.938 / 0.928，避免透出下层页面文字/导航栏造成重影。
         */
        const val SHEET_ALPHA_LIGHT = 0.93f
        const val SHEET_ALPHA_DARK = 0.92f
        const val SHEET_FROST_ALPHA = 0.10f
        private const val SHEET_SURFACE_RGB_LIGHT = 0xF5F6F8
        private const val SHEET_SURFACE_RGB_DARK = 0x1E1E20

        /** 玻璃底色 RGB（不含 alpha）：浅 #F3F4F6 / 深 #1C1C1E。 */
        fun surfaceRgb(dark: Boolean): Int = if (dark) SURFACE_RGB_DARK else SURFACE_RGB_LIGHT

        /** 玻璃表面 ARGB：与 FloatPanelMaterialRules.surfaceArgb(dark, true) 完全一致。 */
        fun surfaceArgb(dark: Boolean): Int {
            val alpha = if (dark) ALPHA_DARK else ALPHA_LIGHT
            return (alphaByte(alpha) shl 24) or surfaceRgb(dark)
        }

        /** 无真实背景模糊时的额外磨砂叠加 ARGB（同底色、低透明度）。 */
        fun frostArgb(dark: Boolean): Int = (alphaByte(FROST_OVERLAY_ALPHA) shl 24) or surfaceRgb(dark)

        /** 玻璃 + 磨砂叠加后的等效不透明度，用于评估下层内容干扰与标签可读性。 */
        fun effectiveAlpha(dark: Boolean): Float {
            val base = if (dark) ALPHA_DARK else ALPHA_LIGHT
            return 1f - (1f - base) * (1f - FROST_OVERLAY_ALPHA)
        }

        /** 底部弹层近不透明磨砂底色 RGB：浅 #F5F6F8 / 深 #1E1E20。 */
        fun sheetSurfaceRgb(dark: Boolean): Int =
            if (dark) SHEET_SURFACE_RGB_DARK else SHEET_SURFACE_RGB_LIGHT

        /** 底部弹层磨砂表面 ARGB：与挂机管理无模糊兜底 surfaceArgb(dark, false) 一致。 */
        fun sheetSurfaceArgb(dark: Boolean): Int {
            val alpha = if (dark) SHEET_ALPHA_DARK else SHEET_ALPHA_LIGHT
            return (alphaByte(alpha) shl 24) or sheetSurfaceRgb(dark)
        }

        /** 底部弹层磨砂补偿叠加 ARGB（同底色、10% 透明度）。 */
        fun sheetFrostArgb(dark: Boolean): Int =
            (alphaByte(SHEET_FROST_ALPHA) shl 24) or sheetSurfaceRgb(dark)

        /** 底部弹层磨砂玻璃 + 补偿叠加后的等效不透明度（约 0.938 / 0.928）。 */
        fun sheetEffectiveAlpha(dark: Boolean): Float {
            val base = if (dark) SHEET_ALPHA_DARK else SHEET_ALPHA_LIGHT
            return 1f - (1f - base) * (1f - SHEET_FROST_ALPHA)
        }

        private fun alphaByte(alpha: Float): Int =
            (alpha.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
    }

    /** 弹层遮罩透明度：提高至 0.45，背景明显压暗，同时突出近不透明磨砂弹层层次。 */
    object Scrim {
        const val SHEET_SCRIM_ALPHA = 0.45f
    }

    /** 动画时长（毫秒）。 */
    object Motion {
        const val PRESS_FEEDBACK_MS = 120
    }
}
