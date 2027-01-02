package io.github.hoerire.free.ui.screen.zoom

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import io.github.hoerire.free.R
import io.github.hoerire.free.framework.FrameworkConnectionState
import io.github.hoerire.free.logic.theme.IconTone
import io.github.hoerire.free.ui.component.ArrowPreference
import androidx.compose.foundation.layout.Column
import io.github.hoerire.free.ui.component.SettingsGroup
import io.github.hoerire.free.ui.component.SettingsSection
import io.github.hoerire.free.ui.component.SwitchPreference
import io.github.hoerire.free.ui.component.PreferenceIcon
import io.github.hoerire.free.ui.component.FreeIcons
import io.github.hoerire.free.ui.component.PreferenceVectorIcon
import io.github.hoerire.free.config.LandscapeZoomSide
import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.ui.component.ListChoicePreference
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import io.github.hoerire.free.apps.repository.SelectableEntry
import io.github.hoerire.free.config.PinnedTarget
import io.github.hoerire.free.config.ZoomScenario
import io.github.hoerire.free.ui.component.AppEntryRow
import io.github.hoerire.free.ui.component.PickerToggle
import io.github.hoerire.free.ui.component.rememberPickerFullNotice
import io.github.hoerire.free.ui.component.showPickerLoading
import io.github.hoerire.free.ui.component.BasicComponent
import io.github.hoerire.free.ui.component.SearchSettingsPage
import io.github.hoerire.free.ui.screen.notification.BubbleSettingsTransform
import io.github.hoerire.free.theme.FreeUI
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
    onZoomAllowAnyAppChange: (Boolean) -> Unit,
    onNavigateToZoomExcluded: () -> Unit,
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
        // 解除限制 + 禁用浮窗 + 排除列表合并为顶部第一张卡片（顺序固定，行样式/状态绑定不变）。
        item(key = "launch_limits") {
            SettingsGroup(modifier = Modifier.fillMaxWidth()) {
                SwitchPreference(
                    checked = state.settings.zoomAllowAnyApp,
                    onCheckedChange = onZoomAllowAnyAppChange,
                    title = stringResource(R.string.zoom_allow_any_app_title),
                    summary = stringResource(R.string.zoom_allow_any_app_summary),
                    enabled = sub,
                    // 解除限制：开口挂锁（解锁）图标，语义与「允许任意应用浮窗」一致。
                    startAction = { PreferenceIcon(FreeIcons.LockOpen, sub) },
                )
                ArrowPreference(
                    title = stringResource(R.string.zoom_excluded_title),
                    summary = stringResource(R.string.zoom_excluded_summary),
                    onClick = onNavigateToZoomExcluded,
                    enabled = sub,
                    startAction = { PreferenceIcon(FreeIcons.Block, sub) },
                )
                // 按场景排除：只影响被选中的应用，其余应用与场景开关照旧。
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
        // 其余所有行（5 个场景开关）合并为第二张卡片。
        item(key = "launch") {
            SettingsSection(title = stringResource(R.string.zoom_launch_scenes_hint)) {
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
                    // 用户指定：「通知横幅」行图标改用主题蓝（原为杏橙）。
                    startAction = { PreferenceVectorIcon(headsUpIcon, sub, tint = FreeUI.colors.iconBlue) },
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
                    // 用户指定：「复制链接」行图标改用主题蓝；只覆盖这一行，
                    // ContentCopy/ContentPaste 的全局配对色相（玫瑰粉）保持不变。
                    startAction = {
                        PreferenceIcon(
                            FreeIcons.ContentPaste,
                            sub,
                            toneOverride = IconTone.BLUE,
                            tintOverride = FreeUI.colors.iconBlue,
                        )
                    },
                )
            }
        }
    }
}

/**
 * 自由浮窗。
 *
 * 本页为底部导航「小窗」根页：顶栏无标题；内容列表顶部用与分组标题同样式的居中线条小标题
 * 显示「自由浮窗」（随列表滚动），其余内容为未分组扁平列表，只放原生偏好项。
 *
 * **本页所有功能都受「启用交互」总闸控制**（总闸那一行本身除外）：置灰与生效判定一致，
 * 开关类对应的 effective 布尔判定在快照中与 zoomInteractionActive 相与；小窗数量为数值型
 * 配置值（zoomMaxWindowCountEffective），使用处一律再与总闸相与，总闸关闭时不生效。
 *
 * 小窗手势（快速上滑 / 左右拖动 / 关闭小窗）已移至「系统相关 → 系统手势」页底部：
 * 快速上滑与关闭小窗不受本页「启用交互」总闸管理（只跟模块总开关走，也没有 ColorOS 17+ 版本门禁）；
 * 左右拖动保持原有「启用交互」语义，仍随本页总闸开关。
 *
 * 贴边浮标整组（后台挂机 / 贴边白条 / 贴边数量）位于「系统相关」页，
 * 而且**不受本页「启用交互」总闸管理**（只跟模块总开关走）——它管理收起为贴边浮标后的生命周期，
 * 与「改写小窗行为」是两件事；不要将总闸再套用到这一组。
 *
 * 「隐藏卡片」开关已移至「系统相关 → 贴边浮标」页的「后台管理」下方，界面与生效判定
 * 都只跟模块总开关走，不再受本页「启用交互」总闸管理。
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
    onAutoCloseWindowChange: (Boolean) -> Unit,
    onZoomMaxWindowCountChange: (Int) -> Unit,
    onZoomLandscapeSideChange: (LandscapeZoomSide) -> Unit,
    onNavigateToZoomLaunchScenes: () -> Unit,
) {
    val enabled = state.settingsEditable && state.settings.enabled
    // 关闭「启用交互」时整页其余项一并置灰：参数保留，重新开启后继续可用。
    val sub = enabled && state.settings.zoomInteractionEnabled
    SettingsPage(
        title = stringResource(R.string.zoom_limit_removed_title),
        onBack = onBack,
        showBack = false,
    ) {
        // 根页无顶栏与卡片内页面标题（仅状态栏安全区），内容直接从卡片顶部行开始。
        item(key = "window") {
            Column(modifier = Modifier.fillMaxWidth()) {
                // 总闸置于最上方：与其它同类模块冲突时，关闭该项即可整体让出小窗链路。
                SwitchPreference(
                    checked = state.settings.zoomInteractionEnabled,
                    onCheckedChange = onZoomInteractionEnabledChange,
                    title = stringResource(R.string.zoom_interaction_master_title),
                    summary = stringResource(R.string.zoom_interaction_master_summary),
                    enabled = enabled,
                    startAction = { PreferenceIcon(FreeIcons.PowerButton, enabled) },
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
                SwitchPreference(
                    checked = state.settings.autoCloseWindow,
                    onCheckedChange = onAutoCloseWindowChange,
                    title = stringResource(R.string.auto_close_window_title),
                    summary = stringResource(R.string.auto_close_window_summary),
                    enabled = sub,
                    startAction = { PreferenceIcon(FreeIcons.DeleteSweep, sub) },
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
    val onFull = rememberPickerFullNotice()
    var scenario by rememberSaveable { mutableStateOf(ZoomScenario.Notice) }
    var query by rememberSaveable(scenario) { mutableStateOf("") }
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
        SearchSettingsPage(
            title = stringResource(R.string.zoom_scene_excluded_screen_title),
            onBack = onBack,
            query = query,
            onQueryChange = { query = it },
            beforeSearch = {
                SettingsSection(title = stringResource(R.string.zoom_scene_excluded_hint)) {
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
            },
        ) {
            // 应用名单直接作为懒加载条目铺在整页卡片内：数百个应用按需组合，不塞进单个非懒加载容器。
            when {
                showPickerLoading(appsLoading, appEntries) ->
                    item(key = "list_status", plain = true) {
                        BasicComponent(
                            title = stringResource(R.string.available_apps_loading),
                            enabled = false,
                        )
                    }
                candidates.isEmpty() ->
                    item(key = "list_status", plain = true) {
                        BasicComponent(
                            title = stringResource(R.string.no_matching_apps),
                            enabled = false,
                        )
                    }
                else ->
                    items(candidates, key = { entry -> "scene_app:" + entry.pkg }, cardGroup = "scene_apps") { entry ->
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
                                    val edit = PickerToggle(entry.pkg, onFull)
                                    onZoomSceneExcludedChange { snapshot ->
                                        val current = snapshot.zoomSceneExcluded[scene].orEmpty()
                                        val next = edit.applyTo(current)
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
