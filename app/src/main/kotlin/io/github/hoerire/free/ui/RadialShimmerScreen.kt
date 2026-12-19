package io.github.hoerire.free.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import io.github.hoerire.free.R
import io.github.hoerire.free.config.RadialShimmer
import io.github.hoerire.free.framework.FrameworkConnectionState
import io.github.hoerire.free.ui.component.SettingsGroup
import io.github.hoerire.free.ui.component.SwitchPreference
import io.github.hoerire.free.ui.component.PreferenceIcon
import io.github.hoerire.free.ui.component.FreeIcons
import io.github.hoerire.free.ui.component.FreeIconSpec

/**
 * 流光特效页：「启用特效」开关 + 六条参数滑杆。
 *
 * 上方「启用特效」开关控制整组参数是否生效，开关本身始终可点击；未启用时下方六条
 * 参数滑杆（扫掠速度、弧宽、弧亮度、弧间隙、外发光强度、外发光半径）整组置灰，
 * 避免「调整后无效果」。默认关闭（见 ModulePreferences.DEFAULT_RADIAL_SHIMMER_ENABLED）。
 */
@Composable
internal fun RadialShimmerScreen(
    state: FrameworkConnectionState,
    onBack: () -> Unit,
    onRadialShimmerEnabledChange: (Boolean) -> Unit,
    onRadialShimmerChange: (BubbleSettingsTransform) -> Unit,
) {
    val enabled = state.settingsEditable && state.settings.enabled
    val shimmerEnabled = state.settings.radialShimmerEnabled
    val paramsEnabled = enabled && shimmerEnabled
    SettingsPage(
        title = stringResource(R.string.radial_shimmer_title),
        onBack = onBack,
    ) {
        item(key = "shimmerParams") {
            SettingsGroup(modifier = Modifier.fillMaxWidth()) {
                SwitchPreference(
                    checked = shimmerEnabled,
                    onCheckedChange = onRadialShimmerEnabledChange,
                    title = stringResource(R.string.radial_shimmer_enabled_title),
                    summary = stringResource(R.string.radial_shimmer_enabled_summary),
                    // 总开关本身始终可点击：参数可用性由其决定；该项若被禁用，将无法重新开启。
                    enabled = enabled,
                    startAction = { PreferenceIcon(FreeIcons.AutoAwesome, enabled && shimmerEnabled) },
                )
                val shimmer = state.settings.radialShimmer
                ShimmerSlider(
                    title = stringResource(R.string.radial_shimmer_speed_title),
                    summary = stringResource(R.string.radial_shimmer_speed_summary),
                    icon = FreeIcons.Speed,
                    value = shimmer.speedDegPerSecond,
                    range = RadialShimmer.SPEED_RANGE,
                    enabled = paramsEnabled,
                    isUpdating = state.isUpdating,
                    onCommit = { value ->
                        onRadialShimmerChange { snapshot ->
                            snapshot.copy(radialShimmer = snapshot.radialShimmer.copy(speedDegPerSecond = value))
                        }
                    },
                )
                ShimmerSlider(
                    title = stringResource(R.string.radial_shimmer_arc_width_title),
                    summary = stringResource(R.string.radial_shimmer_arc_width_summary),
                    icon = FreeIcons.Straighten,
                    value = shimmer.arcWidthPercent,
                    range = RadialShimmer.ARC_WIDTH_RANGE,
                    enabled = paramsEnabled,
                    isUpdating = state.isUpdating,
                    onCommit = { value ->
                        onRadialShimmerChange { snapshot ->
                            snapshot.copy(radialShimmer = snapshot.radialShimmer.copy(arcWidthPercent = value))
                        }
                    },
                )
                ShimmerSlider(
                    title = stringResource(R.string.radial_shimmer_arc_alpha_title),
                    summary = stringResource(R.string.radial_shimmer_arc_alpha_summary),
                    icon = FreeIcons.Opacity,
                    value = shimmer.arcAlphaPercent,
                    range = RadialShimmer.PERCENT_RANGE,
                    enabled = paramsEnabled,
                    isUpdating = state.isUpdating,
                    onCommit = { value ->
                        onRadialShimmerChange { snapshot ->
                            snapshot.copy(radialShimmer = snapshot.radialShimmer.copy(arcAlphaPercent = value))
                        }
                    },
                )
                ShimmerSlider(
                    title = stringResource(R.string.radial_shimmer_arc_gap_title),
                    summary = stringResource(R.string.radial_shimmer_arc_gap_summary),
                    icon = FreeIcons.SpaceBar,
                    value = shimmer.arcGapPercent,
                    range = RadialShimmer.ARC_GAP_RANGE,
                    enabled = paramsEnabled,
                    isUpdating = state.isUpdating,
                    onCommit = { value ->
                        onRadialShimmerChange { snapshot ->
                            snapshot.copy(radialShimmer = snapshot.radialShimmer.copy(arcGapPercent = value))
                        }
                    },
                )
                ShimmerSlider(
                    title = stringResource(R.string.radial_shimmer_glow_alpha_title),
                    summary = stringResource(R.string.radial_shimmer_glow_alpha_summary),
                    icon = FreeIcons.Flare,
                    value = shimmer.glowAlphaPercent,
                    range = RadialShimmer.PERCENT_RANGE,
                    enabled = paramsEnabled,
                    isUpdating = state.isUpdating,
                    onCommit = { value ->
                        onRadialShimmerChange { snapshot ->
                            snapshot.copy(radialShimmer = snapshot.radialShimmer.copy(glowAlphaPercent = value))
                        }
                    },
                )
                ShimmerSlider(
                    title = stringResource(R.string.radial_shimmer_glow_radius_title),
                    summary = stringResource(R.string.radial_shimmer_glow_radius_summary),
                    icon = FreeIcons.BlurCircular,
                    value = shimmer.glowRadiusPercent,
                    range = RadialShimmer.GLOW_RADIUS_RANGE,
                    enabled = paramsEnabled,
                    isUpdating = state.isUpdating,
                    onCommit = { value ->
                        onRadialShimmerChange { snapshot ->
                            snapshot.copy(radialShimmer = snapshot.radialShimmer.copy(glowRadiusPercent = value))
                        }
                    },
                )
            }
        }
    }
}

/** 流光参数滑杆：区间与提交都交给上层，读值即参数本身。 */
@Composable
private fun ShimmerSlider(
    title: String,
    summary: String,
    icon: FreeIconSpec,
    value: Int,
    range: IntRange,
    enabled: Boolean,
    isUpdating: Boolean,
    onCommit: (Int) -> Unit,
) {
    RemoteDpSliderPreference(
        icon = icon,
        confirmedValue = value,
        isUpdating = isUpdating,
        enabled = enabled,
        title = title,
        summary = summary,
        minDp = range.first,
        maxDp = range.last,
        coerceDp = { it.coerceIn(range.first, range.last) },
        onPreviewChange = {},
        onCommit = onCommit,
        showDpUnit = false,
    )
}
