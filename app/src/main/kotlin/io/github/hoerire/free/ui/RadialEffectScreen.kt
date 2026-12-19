package io.github.hoerire.free.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import io.github.hoerire.free.R
import io.github.hoerire.free.config.RadialShimmer
import io.github.hoerire.free.framework.FrameworkConnectionState
import io.github.hoerire.free.ui.component.ArrowPreference
import io.github.hoerire.free.ui.component.SettingsGroup
import io.github.hoerire.free.ui.component.PreferenceIcon
import io.github.hoerire.free.ui.component.FreeIcons

/**
 * 选中特效页：选中放大滑杆、选中外顶滑杆，以及「流光特效」入口。
 *
 * 流光特效的总开关与六条参数滑杆（扫掠速度 / 弧宽 / 弧亮度 / 弧间隙 / 外发光强度 /
 * 外发光半径）在下一级 [RadialShimmerScreen]。
 */
@Composable
internal fun RadialEffectScreen(
    state: FrameworkConnectionState,
    onBack: () -> Unit,
    onRadialShimmerChange: (BubbleSettingsTransform) -> Unit,
    onNavigateToRadialShimmer: () -> Unit,
) {
    val enabled = state.settingsEditable && state.settings.enabled
    SettingsPage(
        title = stringResource(R.string.radial_effect_group_title),
        onBack = onBack,
    ) {
        item(key = "effectGroup") {
            SettingsGroup(modifier = Modifier.fillMaxWidth()) {
                // 选中放大：默认 0（关闭），需要时自行调整；只作用于选中的那一格。
                RemoteDpSliderPreference(
                    icon = FreeIcons.ZoomIn,
                    confirmedValue = state.settings.radialShimmer.selectionScalePercent,
                    isUpdating = state.isUpdating,
                    enabled = enabled,
                    title = stringResource(R.string.radial_shimmer_scale_title),
                    summary = stringResource(R.string.radial_shimmer_scale_summary),
                    minDp = RadialShimmer.SELECTION_SCALE_RANGE.first,
                    maxDp = RadialShimmer.SELECTION_SCALE_RANGE.last,
                    coerceDp = {
                        it.coerceIn(
                            RadialShimmer.SELECTION_SCALE_RANGE.first,
                            RadialShimmer.SELECTION_SCALE_RANGE.last,
                        )
                    },
                    onPreviewChange = {},
                    onCommit = { value ->
                        onRadialShimmerChange { snapshot ->
                            snapshot.copy(
                                radialShimmer = snapshot.radialShimmer.copy(selectionScalePercent = value),
                            )
                        }
                    },
                    showDpUnit = false,
                )
                // 选中外顶：选中格沿半径向外顶出的比例（图标直径的百分比）。
                RemoteDpSliderPreference(
                    icon = FreeIcons.OpenInFull,
                    confirmedValue = state.settings.radialShimmer.selectedPushPercent,
                    isUpdating = state.isUpdating,
                    enabled = enabled,
                    title = stringResource(R.string.radial_selected_push_title),
                    summary = stringResource(R.string.radial_selected_push_summary),
                    minDp = RadialShimmer.SELECTED_PUSH_RANGE.first,
                    maxDp = RadialShimmer.SELECTED_PUSH_RANGE.last,
                    coerceDp = {
                        it.coerceIn(
                            RadialShimmer.SELECTED_PUSH_RANGE.first,
                            RadialShimmer.SELECTED_PUSH_RANGE.last,
                        )
                    },
                    onPreviewChange = {},
                    onCommit = { value ->
                        onRadialShimmerChange { snapshot ->
                            snapshot.copy(
                                radialShimmer = snapshot.radialShimmer.copy(selectedPushPercent = value),
                            )
                        }
                    },
                    showDpUnit = false,
                )
                // 流光特效（总开关 + 参数）收进下一级页：启用前参数置灰，避免「调整后无效果」。
                ArrowPreference(
                    title = stringResource(R.string.radial_shimmer_title),
                    summary = stringResource(R.string.radial_shimmer_summary),
                    onClick = onNavigateToRadialShimmer,
                    enabled = enabled,
                    startAction = { PreferenceIcon(FreeIcons.AutoAwesome, enabled) },
                )
            }
        }
    }
}
