package io.github.hoerire.free.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.hoerire.free.R
import io.github.hoerire.free.apps.SelectableEntry
import io.github.hoerire.free.config.PinnedTarget
import io.github.hoerire.free.config.ZoomScenario
import io.github.hoerire.free.framework.FrameworkConnectionState
import io.github.hoerire.free.ui.component.BasicComponent
import io.github.hoerire.free.ui.component.ListChoicePreference
import io.github.hoerire.free.ui.component.PreferenceIcon
import io.github.hoerire.free.ui.component.SectionTitle
import io.github.hoerire.free.ui.component.SettingsGroup
import io.github.suqi8.coui.kmp.basic.TextField
import io.github.suqi8.coui.kmp.theme.COUITheme

/**
 * 轻量打开的场景排除。
 *
 * 先选场景，再勾选该场景下要保持系统原有打开方式的应用；勾选只影响当前场景，
 * 其它场景仍按各自的开关处理。名单默认空。
 */
@Composable
internal fun ZoomSceneExcludedScreen(
    state: FrameworkConnectionState,
    apps: List<SelectableEntry>,
    appsLoading: Boolean,
    onBack: () -> Unit,
    onZoomSceneExcludedChange: (ZoomScenario, List<String>) -> Unit,
) {
    var scenario by remember { mutableStateOf(ZoomScenario.Notice) }
    var query by remember(scenario) { mutableStateOf("") }
    val enabled = state.settingsEditable
    val excluded = state.settings.zoomSceneExcluded[scenario].orEmpty()
    val appEntries = remember(apps) { apps.filter { it.target is PinnedTarget.App } }
    val candidates =
        remember(appEntries, query, excluded) {
            val matchingEntries =
                if (query.isBlank()) {
                    appEntries
                } else {
                    appEntries.filter {
                        it.label.contains(query, ignoreCase = true) ||
                            it.packageName.contains(query, ignoreCase = true)
                    }
                }
            matchingEntries.sortedByDescending { it.packageName in excluded }
        }
    key(scenario) {
        SettingsPage(title = stringResource(R.string.zoom_scene_excluded_screen_title), onBack = onBack) {
        item(key = "hint") {
            SectionTitle(text = stringResource(R.string.zoom_scene_excluded_hint))
        }
        item(key = "scene") {
            SettingsGroup(modifier = Modifier.fillMaxWidth()) {
                ListChoicePreference(
                    title = stringResource(R.string.zoom_scene_title),
                    icon = { PreferenceIcon(Icons.Rounded.Block, enabled) },
                    selected = scenario,
                    values = ZoomScenario.entries,
                    valueText = { sceneName(it) },
                    onSelected = { scenario = it },
                    enabled = enabled,
                    showSummary = false,
                )
            }
        }
        item(key = "search") {
            TextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                label = stringResource(R.string.search_apps_only_placeholder),
                singleLine = true,
            )
        }
            item(key = "list") {
                SettingsGroup(modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
                    when {
                    appsLoading ->
                        BasicComponent(
                            title = stringResource(R.string.available_apps_loading),
                            enabled = false,
                        )
                    candidates.isEmpty() ->
                        BasicComponent(
                            title = stringResource(R.string.no_matching_apps),
                            enabled = false,
                        )
                    else ->
                        candidates.forEach { entry ->
                            val included = entry.packageName in excluded
                            BasicComponent(
                                title = entry.label,
                                summary = entry.packageName,
                                startAction = { SceneRowIcon(entry.icon) },
                                endActions =
                                    if (included) {
                                        {
                                            Text(
                                                text = stringResource(R.string.zoom_scene_excluded_added),
                                                style = COUITheme.textStyles.bodyS,
                                                color = COUITheme.colorScheme.primary,
                                            )
                                        }
                                    } else {
                                        null
                                    },
                                onClick = {
                                    if (enabled) {
                                        onZoomSceneExcludedChange(
                                            scenario,
                                            if (included) {
                                                excluded - entry.packageName
                                            } else {
                                                excluded + entry.packageName
                                            },
                                        )
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun sceneName(scenario: ZoomScenario): String =
    stringResource(
        when (scenario) {
            ZoomScenario.Notice -> R.string.zoom_scene_notice
            ZoomScenario.HeadsUp -> R.string.zoom_scene_heads_up
            ZoomScenario.ControlCenter -> R.string.zoom_scene_control_center
            ZoomScenario.InterApp -> R.string.zoom_scene_inter_app
            ZoomScenario.Clipboard -> R.string.zoom_scene_clipboard
        },
    )

@Composable
private fun SceneRowIcon(icon: Bitmap?) {
    if (icon == null) return
    Image(
        bitmap = icon.asImageBitmap(),
        contentDescription = null,
        modifier = Modifier.padding(end = 6.dp).size(32.dp),
    )
}
