/** 底角手势一组的读写：模块总开关与底角开关、底角手势菜单、固定项与「更多」面板、返回手势与桌面手势。 */
package io.github.hoerire.free.config

import android.content.SharedPreferences

/** 写入模块总开关、两侧底角开关、暂停开关、诊断模式与底角手势的数值项；数值项先钳位再写入。 */
internal fun ModuleSettingsSnapshot.writeModuleAndCornerSwitches(
    editor: SharedPreferences.Editor,
) {
    editor
        .writeBool(ModulePreferences.KEY_MODULE_ENABLED, enabled)
        .writeBool(ModulePreferences.KEY_LEFT_CORNER_ENABLED, leftCornerEnabled)
        .writeBool(ModulePreferences.KEY_RIGHT_CORNER_ENABLED, rightCornerEnabled)
        .writeBool(ModulePreferences.KEY_PAUSE_IN_LANDSCAPE, pauseInLandscape)
        .writeBool(ModulePreferences.KEY_PAUSE_IN_GAME_MODE, pauseInGameMode)
        .writeBool(ModulePreferences.KEY_PAUSE_IN_KEYBOARD, pauseInKeyboard)
        .putBoolean(ModulePreferences.KEY_VERBOSE_LOG, verboseLogEnabled)
        .putInt(
            ModulePreferences.KEY_CORNER_TRIGGER_RANGE_DP,
            ModulePreferences.coerceCornerTriggerRangeDp(cornerTriggerRangeDp),
        )
        .putInt(
            ModulePreferences.KEY_RADIAL_HIT_RANGE_DP,
            ModulePreferences.coerceRadialHitRangeDp(radialHitRangeDp),
        )
        .putInt(
            ModulePreferences.KEY_BACKDROP_LEVEL,
            ModulePreferences.coerceBackdropLevel(backdropLevel),
        )
        // 「背景遮罩」合并为单键之前的两个分项键不再写入，写入时清除。
        .remove(ModulePreferences.LEGACY_KEY_SHADE_PERCENT)
        .remove(ModulePreferences.LEGACY_KEY_RADIAL_BLUR_ENABLED)
        .putInt(
            ModulePreferences.KEY_RADIAL_ICON_SIZE_DP,
            ModulePreferences.coerceRadialIconSizeDp(radialIconSizeDp),
        )
        .putInt(
            ModulePreferences.KEY_RADIAL_EXPAND_DURATION_MS,
            ModulePreferences.coerceRadialExpandDurationMs(radialExpandDurationMs),
        )
        .putInt(
            ModulePreferences.KEY_RADIAL_RETRACT_DURATION_MS,
            ModulePreferences.coerceRadialRetractDurationMs(radialRetractDurationMs),
        )
}

/** 写入底角手势菜单的交互开关与外观参数，以及排除列表。 */
internal fun ModuleSettingsSnapshot.writeRadialMenu(
    editor: SharedPreferences.Editor,
) {
    editor
        .putBoolean(ModulePreferences.KEY_RADIAL_INTERACTION_ENABLED, radialInteractionEnabled)
        .putBoolean(ModulePreferences.KEY_RADIAL_KEEP_OPEN, radialKeepOpen)
        .putBoolean(ModulePreferences.KEY_RADIAL_HIDE_MORE, radialHideMore)
        .putBoolean(ModulePreferences.KEY_RADIAL_SHIMMER_ENABLED, radialShimmerEnabled)
        .putString(ModulePreferences.KEY_RADIAL_SHIMMER, radialShimmer.encode())
        .putInt(
            ModulePreferences.KEY_RADIAL_RADIUS_PERCENT,
            ModulePreferences.coerceRadialRadiusPercent(radialRadiusPercent),
        )
        .putString(
            ModulePreferences.KEY_BLACKLIST_PACKAGES,
            blacklistPackages.joinToString("\n"),
        )
}

/**
 * 写入两组固定项、「更多」面板的过滤与数据来源，以及桌面手势。
 *
 * 固定项未保存过时不落固定项键，读回后仍按未保存处理。第二组没有需要迁移的旧数据，因此始终写入，
 * 空列表写空串，读回仍是空列表。
 */
internal fun ModuleSettingsSnapshot.writePinsAndMorePanel(
    editor: SharedPreferences.Editor,
) {
    editor
        .putBoolean(ModulePreferences.KEY_DESKTOP_SWIPE_PANEL, desktopSwipePanel)
        .putString(
            ModulePreferences.KEY_PANEL_HIDDEN_PACKAGES,
            ModulePreferences.encodePackages(panelHiddenPackages),
        )
        .putInt(
            ModulePreferences.KEY_PANEL_DATA_SOURCE,
            panelDataSource.storedValue,
        )
    if (pinsSaved) {
        editor.putString(
            ModulePreferences.KEY_PINNED_TARGETS,
            PinnedTargetCodec.encodeList(pinnedTargets),
        )
    } else {
        editor.remove(ModulePreferences.KEY_PINNED_TARGETS)
    }
    editor.putString(
        ModulePreferences.KEY_PINNED_TARGETS_ALTERNATE,
        PinnedTargetCodec.encodeList(alternatePinnedTargets),
    )
    editor.putInt(ModulePreferences.KEY_SECONDARY_GROUP_SIDE, secondaryGroupSide.storedValue)
    editor.remove(ModulePreferences.KEY_CORNER_PINS)
}

/** 写入返回手势的触发距离、模式、方向提示与桌面支持；返回手势的旧键随写入清除。 */
internal fun ModuleSettingsSnapshot.writeBackGesture(
    editor: SharedPreferences.Editor,
) {
    editor
        .putInt(
            ModulePreferences.KEY_PREDICTIVE_BACK_SWIPE_DISTANCE_DP,
            ModulePreferences.coercePredictiveBackSwipeDistanceDp(predictiveBackSwipeDistanceDp),
        )
        .putInt(ModulePreferences.KEY_PREDICTIVE_BACK_MODE, predictiveBackMode.storedValue)
        .putBoolean(ModulePreferences.KEY_PREDICTIVE_BACK_TILT, predictiveBackTilt)
        .putBoolean(ModulePreferences.KEY_PREDICTIVE_BACK_DESKTOP, predictiveBackDesktop)
        // 按时长触发、三选一动作与旧页面总闸「启用扩展」对应的键不再读取，写入时清除：残留值会干扰排查。
        .remove(ModulePreferences.LEGACY_KEY_PREDICTIVE_BACK_HOLD_MS)
        .remove(ModulePreferences.LEGACY_KEY_PREDICTIVE_BACK_ACTION)
        .remove(ModulePreferences.LEGACY_KEY_PREDICTIVE_BACK_ENABLED)
}
