package io.github.hoerire.free.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.hoerire.free.R
import io.github.hoerire.free.apps.SelectableEntry
import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.config.PinnedTarget
import io.github.hoerire.free.config.ZoomScenario
import io.github.hoerire.free.framework.FrameworkConnectionState
import io.github.hoerire.free.ui.component.AppEntryRow
import io.github.hoerire.free.ui.component.BasicComponent
import io.github.hoerire.free.ui.component.FreeTextField
import io.github.hoerire.free.ui.component.ListChoicePreference
import io.github.hoerire.free.ui.component.PreferenceIcon
import io.github.hoerire.free.ui.component.SectionTitle
import io.github.hoerire.free.ui.component.SettingsGroup
import io.github.hoerire.free.ui.component.FreeIcons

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
    onZoomSceneExcludedChange: (BubbleSettingsTransform) -> Unit,
) {
    var scenario by remember { mutableStateOf(ZoomScenario.Notice) }
    var query by remember(scenario) { mutableStateOf("") }
    // 二级页门禁跟随父页「轻量打开 · 场景」：模块总闸或小窗「启用交互」关闭时整页置灰。
    val enabled = state.settingsEditable && state.settings.enabled && state.settings.zoomInteractionEnabled
    val excluded = state.settings.zoomSceneExcluded[scenario].orEmpty()
    val appEntries = remember(apps) { apps.filter { it.pinned is PinnedTarget.App } }
    val candidates =
        remember(appEntries, query, excluded) {
            val matchingEntries =
                if (query.isBlank()) {
                    appEntries
                } else {
                    appEntries.filter {
                        it.title.contains(query, ignoreCase = true) ||
                            it.pkg.contains(query, ignoreCase = true)
                    }
                }
            matchingEntries.sortedByDescending { it.pkg in excluded }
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
                    icon = { PreferenceIcon(FreeIcons.Block, enabled) },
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
            FreeTextField(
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
                            val included = entry.pkg in excluded
                            AppEntryRow(
                                title = entry.title,
                                packageName = entry.pkg,
                                entry = entry,
                                added = included,
                                enabled = enabled,
                                onClick = {
                                    if (enabled) {
                                        // 场景在点击时捕获；增删按 transform 内的最新名单判定，
                                        // 避免组合期捕获的旧名单在快速连续勾选时丢更新。
                                        val scene = scenario
                                        onZoomSceneExcludedChange { snapshot ->
                                            val current = snapshot.zoomSceneExcluded[scene].orEmpty()
                                            val next =
                                                if (entry.pkg in current) {
                                                    current - entry.pkg
                                                } else {
                                                    current + entry.pkg
                                                }
                                            val cleaned =
                                                ModulePreferences.decodePackages(
                                                    ModulePreferences.encodePackages(next),
                                                )
                                            // 名单清空即移除该场景键，不在场景表里留空表。
                                            val table = snapshot.zoomSceneExcluded.toMutableMap()
                                            if (cleaned.isEmpty()) table.remove(scene) else table[scene] = cleaned
                                            snapshot.copy(zoomSceneExcluded = table)
                                        }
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

