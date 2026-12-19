package io.github.hoerire.free.ui.screen.zoom

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import io.github.hoerire.free.R
import io.github.hoerire.free.framework.FrameworkConnectionState
import io.github.hoerire.free.ui.component.ArrowPreference
import io.github.hoerire.free.ui.component.SectionTitle
import io.github.hoerire.free.ui.component.SettingsGroup
import io.github.hoerire.free.ui.component.SwitchPreference
import io.github.hoerire.free.ui.component.PreferenceIcon
import io.github.hoerire.free.ui.component.FreeIcons
import io.github.hoerire.free.ui.component.PreferenceVectorIcon
import io.github.hoerire.free.config.LandscapeZoomSide
import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.ui.component.ListChoicePreference
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import io.github.hoerire.free.apps.repository.SelectableEntry
import io.github.hoerire.free.config.PinnedTarget
import io.github.hoerire.free.config.ZoomScenario
import io.github.hoerire.free.ui.component.AppEntryRow
import io.github.hoerire.free.ui.component.BasicComponent
import io.github.hoerire.free.ui.component.FreeTextField
import io.github.hoerire.free.ui.screen.notification.BubbleSettingsTransform
import io.github.hoerire.free.ui.screen.system.RemoteDpSliderPreference
import io.github.hoerire.free.ui.navigation.SettingsPage

/**
 * 轻量打开 · 场景。
 *
 * 总闸与所有启动场景集中在这一页，主页面只留一个入口：
 * 每个场景的开关独立生效，总闸关闭时整页置灰（`sub` 为假）。
 */
@Composable
internal fun ZoomLaunchScenesScreen(
    state: FrameworkConnectionState,
    onBack: () -> Unit,
    onZoomLaunchNoticeChange: (Boolean) -> Unit,
    onZoomLaunchHeadsUpChange: (Boolean) -> Unit,
    onZoomLaunchControlCenterChange: (Boolean) -> Unit,
    onZoomLaunchInterAppChange: (Boolean) -> Unit,
    onZoomLaunchClipboardChange: (Boolean) -> Unit,
    onNavigateToZoomSceneExcluded: () -> Unit,
) {
    val enabled = state.settingsEditable && state.settings.enabled &&
        state.settings.zoomInteractionEnabled
    val sub = enabled
    val headsUpIcon = R.drawable.ic_heads_up_banner
    val excludedCount = state.settings.zoomSceneExcluded.values.sumOf { it.size }
    SettingsPage(
        title = stringResource(R.string.zoom_interaction_title),
        onBack = onBack,
    ) {
        item(key = "hint") {
            SectionTitle(text = stringResource(R.string.zoom_launch_scenes_hint))
        }
        item(key = "launch") {
            SettingsGroup(modifier = Modifier.fillMaxWidth()) {
                SwitchPreference(
                    checked = state.settings.zoomLaunchNotice,
                    onCheckedChange = onZoomLaunchNoticeChange,
                    title = stringResource(R.string.zoom_launch_notice_title),
                    enabled = sub,
                    startAction = { PreferenceIcon(FreeIcons.Notifications, sub) },
                )
                SwitchPreference(
                    checked = state.settings.zoomLaunchHeadsUp,
                    onCheckedChange = onZoomLaunchHeadsUpChange,
                    title = stringResource(R.string.zoom_launch_heads_up_title),
                    enabled = sub,
                    startAction = { PreferenceVectorIcon(headsUpIcon, sub) },
                )
                SwitchPreference(
                    checked = state.settings.zoomLaunchControlCenter,
                    onCheckedChange = onZoomLaunchControlCenterChange,
                    title = stringResource(R.string.zoom_launch_control_center_title),
                    enabled = sub,
                    startAction = { PreferenceIcon(FreeIcons.Tune, sub) },
                )
                SwitchPreference(
                    checked = state.settings.zoomLaunchInterApp,
                    onCheckedChange = onZoomLaunchInterAppChange,
                    title = stringResource(R.string.zoom_launch_inter_app_title),
                    enabled = sub,
                    startAction = { PreferenceIcon(FreeIcons.OpenInNew, sub) },
                )
                SwitchPreference(
                    checked = state.settings.zoomLaunchClipboard,
                    onCheckedChange = onZoomLaunchClipboardChange,
                    title = stringResource(R.string.zoom_launch_clipboard_title),
                    enabled = sub,
                    startAction = { PreferenceIcon(FreeIcons.ContentPaste, sub) },
                )
            }
        }
        // 按场景排除：只影响被选中的应用，其余应用与场景开关照旧。
        item(key = "scene_excluded") {
            SettingsGroup(modifier = Modifier.fillMaxWidth()) {
                ArrowPreference(
                    title = stringResource(R.string.zoom_scene_excluded_title),
                    summary =
                        if (excludedCount == 0) {
                            stringResource(R.string.entry_off)
                        } else {
                            stringResource(R.string.zoom_scene_excluded_summary_on, excludedCount)
                        },
                    onClick = onNavigateToZoomSceneExcluded,
                    enabled = sub,
                    startAction = { PreferenceIcon(FreeIcons.Block, sub) },
                )
            }
        }
    }
}

/**
 * 灵动小窗。
 *
 * 排版遵循系统设置页的既有节奏：**分组标题在卡片外侧**，卡片内部只放原生偏好项。
 *
 * **本页所有功能都受「启用交互」总闸控制**（总闸那一行本身除外）：置灰与生效判定一致，
 * 开关类对应的 effective 布尔判定在快照中与 zoomInteractionActive 相与；小窗数量为数值型
 * 配置值（zoomMaxWindowCountEffective），使用处一律再与总闸相与，总闸关闭时不生效。
 *
 * 贴边浮标整组（贴边挂机 / 贴边白条 / 自动贴边 / 贴边数量）位于「系统相关」页，
 * 而且**不受本页「启用交互」总闸管理**（只跟模块总开关走）——它管理收起为贴边浮标后的生命周期，
 * 与「改写小窗行为」是两件事；不要将总闸再套用到这一组。
 */

/** 已开启的启动场景数量，用于二级入口的 summary。 */
private fun enabledSceneCount(state: FrameworkConnectionState): Int {
    val settings = state.settings
    return listOf(
        settings.zoomLaunchNotice,
        settings.zoomLaunchHeadsUp,
        settings.zoomLaunchControlCenter,
        settings.zoomLaunchInterApp,
        settings.zoomLaunchClipboard,
    ).count { it }
}

@Composable
internal fun ZoomOptionsScreen(
    state: FrameworkConnectionState,
    onBack: () -> Unit,
    onZoomInteractionEnabledChange: (Boolean) -> Unit,
    onZoomAllowAnyAppChange: (Boolean) -> Unit,
    onAutoCloseWindowChange: (Boolean) -> Unit,
    onZoomMaxWindowCountChange: (Int) -> Unit,
    onZoomLandscapeSideChange: (LandscapeZoomSide) -> Unit,
    onHideZoomInRecentsChange: (Boolean) -> Unit,
    onEdgeDragFullScreenChange: (Boolean) -> Unit,
    onNavigateToZoomExcluded: () -> Unit,
    onNavigateToZoomLaunchScenes: () -> Unit,
    onNavigateToGesture: () -> Unit,
) {
    val enabled = state.settingsEditable && state.settings.enabled
    // 关闭「启用交互」时整页其余项一并置灰：参数保留，重新开启后继续可用。
    val sub = enabled && state.settings.zoomInteractionEnabled
    SettingsPage(
        title = stringResource(R.string.zoom_limit_removed_title),
        onBack = onBack,
        showBack = false,
    ) {
        item(key = "window_title") {
            SectionTitle(text = stringResource(R.string.zoom_group_window_title))
        }
        item(key = "window") {
            SettingsGroup(modifier = Modifier.fillMaxWidth()) {
                // 总闸置于最上方：与其它同类模块冲突时，关闭该项即可整体让出小窗链路。
                SwitchPreference(
                    checked = state.settings.zoomInteractionEnabled,
                    onCheckedChange = onZoomInteractionEnabledChange,
                    title = stringResource(R.string.zoom_interaction_master_title),
                    summary = stringResource(R.string.zoom_interaction_master_summary),
                    enabled = enabled,
                    startAction = { PreferenceIcon(FreeIcons.LockOpen, enabled) },
                )
                ArrowPreference(
                    title = stringResource(R.string.zoom_interaction_title),
                    summary =
                        stringResource(
                            if (enabledSceneCount(state) > 0) {
                                R.string.zoom_launch_entry_on
                            } else {
                                R.string.zoom_launch_entry_off
                            },
                            enabledSceneCount(state),
                        ),
                    onClick = onNavigateToZoomLaunchScenes,
                    enabled = sub,
                    startAction = { PreferenceIcon(FreeIcons.OpenInNew, sub) },
                )
                ArrowPreference(
                    title = stringResource(R.string.zoom_excluded_title),
                    summary = stringResource(R.string.zoom_excluded_summary),
                    onClick = onNavigateToZoomExcluded,
                    enabled = sub,
                    startAction = { PreferenceIcon(FreeIcons.Block, sub) },
                )
                SwitchPreference(
                    checked = state.settings.zoomAllowAnyApp,
                    onCheckedChange = onZoomAllowAnyAppChange,
                    title = stringResource(R.string.zoom_allow_any_app_title),
                    summary = stringResource(R.string.zoom_allow_any_app_summary),
                    enabled = sub,
                    startAction = { PreferenceIcon(FreeIcons.LockOpen, sub) },
                )
                SwitchPreference(
                    checked = state.settings.autoCloseWindow,
                    onCheckedChange = onAutoCloseWindowChange,
                    title = stringResource(R.string.auto_close_window_title),
                    summary = stringResource(R.string.auto_close_window_summary),
                    enabled = sub,
                    startAction = { PreferenceIcon(FreeIcons.DeleteSweep, sub) },
                )
                // 隐藏卡片：紧跟「自动收窗」，两者都管窗口去留。
                SwitchPreference(
                    checked = state.settings.hideZoomInRecents,
                    onCheckedChange = onHideZoomInRecentsChange,
                    title = stringResource(R.string.hide_zoom_in_recents_title),
                    summary = stringResource(R.string.hide_zoom_in_recents_summary),
                    enabled = sub,
                    startAction = { PreferenceIcon(FreeIcons.VisibilityOff, sub) },
                )
                // 左右拖动：把窗口左右边向外拉一点、松手变全屏；属于小窗的形态操作。
                SwitchPreference(
                    checked = state.settings.edgeDragFullScreen,
                    onCheckedChange = onEdgeDragFullScreenChange,
                    title = stringResource(R.string.edge_drag_title),
                    summary = stringResource(R.string.edge_drag_summary),
                    enabled = sub,
                    startAction = { PreferenceIcon(FreeIcons.SwipeRight, sub) },
                )
                // 小窗数量随总闸置灰；使用处同样与总闸相与，配置值保留但总闸关闭时不生效。
                RemoteDpSliderPreference(
                    icon = FreeIcons.Layers,
                    confirmedValue = state.settings.zoomMaxWindowCount,
                    isUpdating = state.isUpdating,
                    enabled = sub,
                    title = stringResource(R.string.zoom_max_windows_title),
                    summary = stringResource(R.string.zoom_max_windows_summary),
                    minDp = ModulePreferences.MIN_ZOOM_MAX_WINDOW_COUNT,
                    maxDp = ModulePreferences.MAX_ZOOM_MAX_WINDOW_COUNT,
                    coerceDp = ModulePreferences::coerceZoomMaxWindowCount,
                    onPreviewChange = {},
                    onCommit = onZoomMaxWindowCountChange,
                    showDpUnit = false,
                )
                ListChoicePreference(
                    title = stringResource(R.string.zoom_landscape_side_title),
                    icon = { PreferenceIcon(FreeIcons.SwapVert, sub) },
                    selected = state.settings.zoomLandscapeSide,
                    values = LandscapeZoomSide.entries,
                    valueText = { side ->
                        when (side) {
                            LandscapeZoomSide.FollowSystem ->
                                stringResource(R.string.zoom_landscape_side_follow)
                            LandscapeZoomSide.Left ->
                                stringResource(R.string.zoom_landscape_side_left)
                            LandscapeZoomSide.Right ->
                                stringResource(R.string.zoom_landscape_side_right)
                        }
                    },
                    onSelected = onZoomLandscapeSideChange,
                    enabled = sub,
                    description = stringResource(R.string.zoom_landscape_side_summary),
                )

                // 手势交互收为一行入口，具体开关在二级页；summary 只列条目名。
                ArrowPreference(
                    title = stringResource(R.string.zoom_group_gesture_title),
                    summary = stringResource(R.string.zoom_gesture_entry_summary),
                    onClick = onNavigateToGesture,
                    enabled = sub,
                    startAction = { PreferenceIcon(FreeIcons.SwipeUp, sub) },
                )
            }
        }
    }
}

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
