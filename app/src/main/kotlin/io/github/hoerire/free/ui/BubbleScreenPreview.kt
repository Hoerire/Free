package io.github.hoerire.free.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import io.github.hoerire.free.R
import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.framework.FrameworkConnectionState
import io.github.hoerire.free.ui.component.FreeIcons
import io.github.hoerire.free.ui.component.PreferenceIcon
import io.github.hoerire.free.ui.component.SettingsGroup
import io.github.hoerire.free.ui.component.SwitchPreference

/**
 * 「内容浮层」入口的说明文字：报「贴边时是否弹出内容卡」与「停留方式」。
 * 入口排在「灵动通知」页而不在「内容浮层」页内，因此对本包可见。
 */
@Composable
internal fun previewSummary(settings: ModuleSettingsSnapshot): String {
    if (!settings.bubblePreviewEnabled) return stringResource(R.string.bubble_preview_summary_off)
    val edge =
        stringResource(
            if (settings.bubblePreviewEdgeOnly) {
                R.string.bubble_preview_edge_on
            } else {
                R.string.bubble_preview_edge_off
            },
        )
    return stringResource(
        R.string.bubble_preview_summary_on,
        edge,
        stringResource(R.string.bubble_preview_fixed_dwell),
    )
}

/** 「内容浮层」分组：自动展开、贴边浮层与不透明度。 */
@Composable
internal fun BubbleScreenPreviewGroup(
    state: FrameworkConnectionState,
    bubbleEditable: Boolean,
    onSettingsChange: (transform: BubbleSettingsTransform) -> Unit,
) {
    val settings = state.settings
    SettingsGroup(modifier = Modifier.fillMaxWidth()) {
        SwitchPreference(
            checked = settings.bubblePreviewEnabled,
            onCheckedChange = { value ->
                onSettingsChange { it.copy(bubblePreviewEnabled = value) }
            },
            title = stringResource(R.string.bubble_preview_enabled_title),
            summary = stringResource(R.string.bubble_preview_enabled_summary),
            enabled = bubbleEditable,
            startAction = { PreferenceIcon(FreeIcons.Layers, bubbleEditable) },
        )
        SwitchPreference(
            checked = settings.bubblePreviewEdgeOnly,
            onCheckedChange = { value ->
                onSettingsChange { it.copy(bubblePreviewEdgeOnly = value) }
            },
            title = stringResource(R.string.bubble_edge_only_title),
            summary = stringResource(R.string.bubble_edge_only_summary),
            enabled = bubbleEditable && settings.bubblePreviewEnabled,
            startAction = { PreferenceIcon(FreeIcons.Notifications, bubbleEditable) },
        )
        RemoteDpSliderPreference(
            icon = FreeIcons.Layers,
            confirmedValue = settings.bubblePreviewAlpha,
            isUpdating = state.isUpdating,
            enabled = bubbleEditable && settings.bubblePreviewEnabled,
            title = stringResource(R.string.bubble_preview_alpha_title),
            summary = stringResource(R.string.bubble_preview_alpha_summary),
            minDp = ModulePreferences.MIN_BUBBLE_PREVIEW_ALPHA,
            maxDp = ModulePreferences.MAX_BUBBLE_PREVIEW_ALPHA,
            coerceDp = ModulePreferences::coerceBubblePreviewAlpha,
            onPreviewChange = {},
            onCommit = { value ->
                onSettingsChange {
                    it.copy(
                        bubblePreviewAlpha =
                            ModulePreferences.coerceBubblePreviewAlpha(value),
                    )
                }
            },
            showDpUnit = false,
        )
    }
}
