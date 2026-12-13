package io.github.hoerire.free.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BlurCircular
import androidx.compose.material.icons.rounded.UnfoldLess
import androidx.compose.material.icons.rounded.UnfoldMore
import androidx.compose.material.icons.rounded.Waves
import androidx.compose.material.icons.rounded.ZoomOutMap
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import io.github.hoerire.free.R
import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.framework.FrameworkConnectionState
import io.github.hoerire.free.ui.component.ArrowPreference
import io.github.hoerire.free.ui.component.PreferenceIcon
import io.github.hoerire.free.ui.component.SettingsGroup
import io.github.hoerire.free.ui.component.SwitchPreference

/**
 * 外观参数页：图标大小、菜单大小、背景遮罩、展开/收回时长、呼吸特效，以及「选中特效」入口。
 *
 * 命中范围属于判定参数，放在一级页与「触发范围」相邻，不在这里。
 * 本页只有滑条与开关，没有叠加预览：数值直接提交，行内说明写清单位即可。
 */
@Composable
internal fun RadialSizeScreen(
    state: FrameworkConnectionState,
    onBack: () -> Unit,
    onRadialIconSizeChange: (Int) -> Unit,
    onRadialRadiusPercentChange: (Int) -> Unit,
    onBackdropLevelChange: (Int) -> Unit,
    onRadialExpandDurationChange: (Int) -> Unit,
    onRadialRetractDurationChange: (Int) -> Unit,
    onRadialBreathingChange: (Boolean) -> Unit,
    onNavigateToRadialEffect: () -> Unit,
) {
    val enabled = state.settingsEditable && state.settings.enabled

    SettingsPage(
        title = stringResource(R.string.radial_size_page_title),
        onBack = onBack,
    ) {
        item(key = "sizeGroup") {
            SettingsGroup(modifier = Modifier.fillMaxWidth()) {
                RemoteDpSliderPreference(
                    icon = Icons.Rounded.Apps,
                    confirmedValue = state.settings.radialIconSizeDp,
                    isUpdating = state.isUpdating,
                    enabled = enabled,
                    title = stringResource(R.string.radial_icon_size_title),
                    summary = stringResource(R.string.radial_icon_size_summary),
                    minDp = ModulePreferences.MIN_RADIAL_ICON_SIZE_DP,
                    maxDp = ModulePreferences.MAX_RADIAL_ICON_SIZE_DP,
                    coerceDp = ModulePreferences::coerceRadialIconSizeDp,
                    onPreviewChange = {},
                    onCommit = onRadialIconSizeChange,
                )
                RemoteDpSliderPreference(
                    icon = Icons.Rounded.ZoomOutMap,
                    confirmedValue = state.settings.radialRadiusPercent,
                    isUpdating = state.isUpdating,
                    enabled = enabled,
                    title = stringResource(R.string.radial_radius_title),
                    summary = stringResource(R.string.radial_radius_summary),
                    minDp = ModulePreferences.MIN_RADIAL_RADIUS_PERCENT,
                    maxDp = ModulePreferences.MAX_RADIAL_RADIUS_PERCENT,
                    coerceDp = ModulePreferences::coerceRadialRadiusPercent,
                    onPreviewChange = {},
                    onCommit = onRadialRadiusPercentChange,
                    showDpUnit = false,
                )
                RemoteDpSliderPreference(
                    icon = Icons.Rounded.BlurCircular,
                    confirmedValue = state.settings.backdropLevel,
                    isUpdating = state.isUpdating,
                    enabled = enabled,
                    title = stringResource(R.string.radial_backdrop_title),
                    summary = stringResource(R.string.radial_backdrop_summary),
                    minDp = ModulePreferences.MIN_BACKDROP_LEVEL,
                    maxDp = ModulePreferences.MAX_BACKDROP_LEVEL,
                    coerceDp = ModulePreferences::coerceBackdropLevel,
                    onPreviewChange = {},
                    onCommit = onBackdropLevelChange,
                    showDpUnit = false,
                )
                RemoteDpSliderPreference(
                    icon = Icons.Rounded.UnfoldMore,
                    confirmedValue = state.settings.radialExpandDurationMs,
                    isUpdating = state.isUpdating,
                    enabled = enabled,
                    title = stringResource(R.string.radial_expand_duration_title),
                    summary = stringResource(R.string.radial_expand_duration_summary),
                    minDp = ModulePreferences.MIN_RADIAL_DURATION_MS,
                    maxDp = ModulePreferences.MAX_RADIAL_DURATION_MS,
                    coerceDp = ModulePreferences::coerceRadialExpandDurationMs,
                    valueUnitRes = R.string.ms_value,
                    onPreviewChange = {},
                    onCommit = onRadialExpandDurationChange,
                )
                RemoteDpSliderPreference(
                    icon = Icons.Rounded.UnfoldLess,
                    confirmedValue = state.settings.radialRetractDurationMs,
                    isUpdating = state.isUpdating,
                    enabled = enabled,
                    title = stringResource(R.string.radial_retract_duration_title),
                    summary = stringResource(R.string.radial_retract_duration_summary),
                    minDp = ModulePreferences.MIN_RADIAL_DURATION_MS,
                    maxDp = ModulePreferences.MAX_RADIAL_DURATION_MS,
                    coerceDp = ModulePreferences::coerceRadialRetractDurationMs,
                    valueUnitRes = R.string.ms_value,
                    onPreviewChange = {},
                    onCommit = onRadialRetractDurationChange,
                )
                SwitchPreference(
                    checked = state.settings.radialBreathingEnabled,
                    onCheckedChange = onRadialBreathingChange,
                    title = stringResource(R.string.radial_breathing_title),
                    summary = stringResource(R.string.radial_breathing_summary),
                    enabled = enabled,
                    startAction = { PreferenceIcon(Icons.Rounded.Waves, enabled) },
                )
                ArrowPreference(
                    title = stringResource(R.string.radial_effect_group_title),
                    summary = stringResource(R.string.radial_effect_entry_summary),
                    onClick = onNavigateToRadialEffect,
                    enabled = enabled,
                    startAction = { PreferenceIcon(Icons.Rounded.AutoAwesome, enabled) },
                )
            }
        }
    }
}
