package io.github.hoerire.free.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import io.github.hoerire.free.R
import io.github.hoerire.free.framework.FrameworkConnectionState
import io.github.hoerire.free.ui.component.FreeIcons
import io.github.hoerire.free.ui.component.PreferenceIcon
import io.github.hoerire.free.ui.component.SettingsGroup
import io.github.hoerire.free.ui.component.SwitchPreference

/** 「即时建议」分组：场景提示总开关与其下的场景开关。 */
@Composable
internal fun BubbleScreenSuggestionsGroup(
    state: FrameworkConnectionState,
    suggestionEditable: Boolean,
    onSettingsChange: (transform: BubbleSettingsTransform) -> Unit,
) {
    val settings = state.settings
    SettingsGroup(modifier = Modifier.fillMaxWidth()) {
        SwitchPreference(
            checked = settings.suggestionsEnabled,
            onCheckedChange = { value ->
                onSettingsChange { it.copy(suggestionsEnabled = value) }
            },
            title = stringResource(R.string.bubble_suggestion_master_title),
            summary = stringResource(R.string.bubble_suggestion_master_summary),
            enabled = suggestionEditable,
            startAction = { PreferenceIcon(FreeIcons.Lightbulb, suggestionEditable) },
        )
        SwitchPreference(
            checked = settings.suggestionFlashlight,
            onCheckedChange = { value ->
                onSettingsChange { it.copy(suggestionFlashlight = value) }
            },
            title = stringResource(R.string.bubble_suggestion_flashlight_title),
            summary = stringResource(R.string.bubble_suggestion_flashlight_summary),
            enabled = suggestionEditable && settings.suggestionsEnabled,
            startAction = { PreferenceIcon(FreeIcons.Flashlight, suggestionEditable) },
        )
        SwitchPreference(
            checked = settings.suggestionMusic,
            onCheckedChange = { value ->
                onSettingsChange { it.copy(suggestionMusic = value) }
            },
            title = stringResource(R.string.bubble_suggestion_music_title),
            summary = stringResource(R.string.bubble_suggestion_music_summary),
            enabled = suggestionEditable && settings.suggestionsEnabled,
            startAction = { PreferenceIcon(FreeIcons.Notifications, suggestionEditable) },
        )
        SwitchPreference(
            checked = settings.suggestionAppInstall,
            onCheckedChange = { value ->
                onSettingsChange { it.copy(suggestionAppInstall = value) }
            },
            title = stringResource(R.string.bubble_suggestion_app_install_title),
            summary = stringResource(R.string.bubble_suggestion_app_install_summary),
            enabled = suggestionEditable && settings.suggestionsEnabled,
            startAction = { PreferenceIcon(FreeIcons.Widgets, suggestionEditable) },
        )
        SwitchPreference(
            checked = settings.suggestionClipboard,
            onCheckedChange = { value ->
                onSettingsChange { it.copy(suggestionClipboard = value) }
            },
            title = stringResource(R.string.bubble_suggestion_clipboard_title),
            summary = stringResource(R.string.bubble_suggestion_clipboard_summary),
            enabled = suggestionEditable && settings.suggestionsEnabled,
            startAction = { PreferenceIcon(FreeIcons.ContentCopy, suggestionEditable) },
        )
        SwitchPreference(
            checked = settings.suggestionKeepAwake,
            onCheckedChange = { value ->
                onSettingsChange { it.copy(suggestionKeepAwake = value) }
            },
            title = stringResource(R.string.bubble_suggestion_keep_awake_title),
            summary = stringResource(R.string.bubble_suggestion_keep_awake_summary),
            enabled = suggestionEditable && settings.suggestionsEnabled,
            startAction = { PreferenceIcon(FreeIcons.LightMode, suggestionEditable) },
        )
        SwitchPreference(
            checked = settings.suggestionFileSave,
            onCheckedChange = { value ->
                onSettingsChange { it.copy(suggestionFileSave = value) }
            },
            title = stringResource(R.string.bubble_suggestion_file_save_title),
            summary = stringResource(R.string.bubble_suggestion_file_save_summary),
            enabled = suggestionEditable && settings.suggestionsEnabled,
            startAction = { PreferenceIcon(FreeIcons.Description, suggestionEditable) },
        )

    }
}
