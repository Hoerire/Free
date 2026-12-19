package io.github.hoerire.free.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import io.github.hoerire.free.R
import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.framework.FrameworkConnectionState
import io.github.hoerire.free.ui.component.FreeIcons
import io.github.hoerire.free.ui.component.PreferenceIcon
import io.github.hoerire.free.ui.component.SettingsGroup
import io.github.hoerire.free.ui.component.SwitchPreference

/** 「气泡外观」分组：气泡大小、图标大小、角标大小与循环动效。 */
@Composable
internal fun BubbleScreenAppearanceGroup(
    state: FrameworkConnectionState,
    bubbleEditable: Boolean,
    onSettingsChange: (transform: BubbleSettingsTransform) -> Unit,
) {
    val settings = state.settings
    SettingsGroup(modifier = Modifier.fillMaxWidth()) {
        RemoteDpSliderPreference(
            icon = FreeIcons.Layers,
            confirmedValue = settings.bubbleSizePercent,
            isUpdating = state.isUpdating,
            enabled = bubbleEditable,
            title = stringResource(R.string.bubble_size_title),
            summary = stringResource(R.string.bubble_size_summary),
            minDp = ModulePreferences.MIN_BUBBLE_SIZE_PERCENT,
            maxDp = ModulePreferences.MAX_BUBBLE_SIZE_PERCENT,
            coerceDp = ModulePreferences::coerceBubbleSizePercent,
            onPreviewChange = {},
            onCommit = { value ->
                onSettingsChange {
                    it.copy(
                        bubbleSizePercent =
                            ModulePreferences.coerceBubbleSizePercent(value),
                    )
                }
            },
            showDpUnit = false,
        )
        RemoteDpSliderPreference(
            icon = FreeIcons.Notifications,
            confirmedValue = settings.bubbleIconPercent,
            isUpdating = state.isUpdating,
            enabled = bubbleEditable,
            title = stringResource(R.string.bubble_icon_title),
            summary = stringResource(R.string.bubble_icon_summary),
            minDp = ModulePreferences.MIN_BUBBLE_ICON_PERCENT,
            maxDp = ModulePreferences.MAX_BUBBLE_ICON_PERCENT,
            coerceDp = ModulePreferences::coerceBubbleIconPercent,
            onPreviewChange = {},
            onCommit = { value ->
                onSettingsChange {
                    it.copy(
                        bubbleIconPercent =
                            ModulePreferences.coerceBubbleIconPercent(value),
                    )
                }
            },
            showDpUnit = false,
        )
        RemoteDpSliderPreference(
            icon = FreeIcons.ContentCopy,
            confirmedValue = settings.bubbleBadgePercent,
            isUpdating = state.isUpdating,
            enabled = bubbleEditable,
            title = stringResource(R.string.bubble_badge_title),
            summary = stringResource(R.string.bubble_badge_summary),
            minDp = ModulePreferences.MIN_BUBBLE_BADGE_PERCENT,
            maxDp = ModulePreferences.MAX_BUBBLE_BADGE_PERCENT,
            coerceDp = ModulePreferences::coerceBubbleBadgePercent,
            onPreviewChange = {},
            onCommit = { value ->
                onSettingsChange {
                    it.copy(
                        bubbleBadgePercent =
                            ModulePreferences.coerceBubbleBadgePercent(value),
                    )
                }
            },
            showDpUnit = false,
        )
        SwitchPreference(
            checked = settings.bubbleMotionContinuous,
            onCheckedChange = { value ->
                onSettingsChange { it.copy(bubbleMotionContinuous = value) }
            },
            title = stringResource(R.string.bubble_motion_title),
            summary = stringResource(R.string.bubble_motion_summary),
            enabled = bubbleEditable,
            startAction = { PreferenceIcon(FreeIcons.Tune, bubbleEditable) },
        )
    }
}
