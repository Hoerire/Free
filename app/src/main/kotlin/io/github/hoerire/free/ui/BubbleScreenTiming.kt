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

/** 「气泡停留」分组：自动收起、停留时长、变暗留置与自动消失。 */
@Composable
internal fun BubbleScreenTimingGroup(
    state: FrameworkConnectionState,
    bubbleEditable: Boolean,
    timeoutEditable: Boolean,
    endOfStayEditable: Boolean,
    onSettingsChange: (transform: BubbleSettingsTransform) -> Unit,
) {
    val settings = state.settings
    SettingsGroup(modifier = Modifier.fillMaxWidth()) {
        SwitchPreference(
            checked = settings.bubbleAutoDismiss,
            onCheckedChange = { value ->
                onSettingsChange { it.copy(bubbleAutoDismiss = value) }
            },
            title = stringResource(R.string.bubble_auto_dismiss_title),
            summary = stringResource(R.string.bubble_auto_dismiss_summary),
            enabled = bubbleEditable,
            startAction = { PreferenceIcon(FreeIcons.Block, bubbleEditable) },
        )
        RemoteDpSliderPreference(
            icon = FreeIcons.Timer,
            confirmedValue = settings.bubbleTimeoutSeconds,
            isUpdating = state.isUpdating,
            enabled = timeoutEditable,
            title = stringResource(R.string.bubble_timeout_title),
            summary = stringResource(R.string.bubble_timeout_summary),
            minDp = ModulePreferences.MIN_BUBBLE_TIMEOUT_SECONDS,
            maxDp = ModulePreferences.MAX_BUBBLE_TIMEOUT_SECONDS,
            coerceDp = ModulePreferences::coerceBubbleTimeoutSeconds,
            onPreviewChange = {},
            onCommit = { value ->
                onSettingsChange {
                    it.copy(
                        bubbleTimeoutSeconds =
                            ModulePreferences.coerceBubbleTimeoutSeconds(value),
                    )
                }
            },
            showDpUnit = false,
        )
        SwitchPreference(
            checked = settings.bubbleDimOnTimeout,
            onCheckedChange = { value ->
                onSettingsChange {
                    it.copy(
                        bubbleDimOnTimeout = value,
                        // 两种到点行为互斥：启用变暗后不再直接消失。
                        bubbleDismissOnTimeout =
                            if (value) false else it.bubbleDismissOnTimeout,
                    )
                }
            },
            title = stringResource(R.string.bubble_dim_title),
            summary = stringResource(R.string.bubble_dim_summary),
            enabled = endOfStayEditable,
            startAction = { PreferenceIcon(FreeIcons.Layers, bubbleEditable) },
        )
        SwitchPreference(
            checked = settings.bubbleDismissOnTimeout,
            onCheckedChange = { value ->
                onSettingsChange {
                    it.copy(
                        bubbleDismissOnTimeout = value,
                        bubbleDimOnTimeout =
                            if (value) false else it.bubbleDimOnTimeout,
                    )
                }
            },
            title = stringResource(R.string.bubble_dismiss_on_timeout_title),
            summary = stringResource(R.string.bubble_dismiss_on_timeout_summary),
            enabled = endOfStayEditable,
            startAction = { PreferenceIcon(FreeIcons.Block, bubbleEditable) },
        )
    }
}
