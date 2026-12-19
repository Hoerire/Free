package io.github.hoerire.free.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.hoerire.free.R
import io.github.hoerire.free.apps.SelectableEntry
import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.config.PinnedTarget
import io.github.hoerire.free.framework.FrameworkConnectionState
import io.github.hoerire.free.ui.component.AppEntryRemoveButton
import io.github.hoerire.free.ui.component.AppEntryRow
import io.github.hoerire.free.ui.component.BasicComponent
import io.github.hoerire.free.ui.component.FreeTextField
import io.github.hoerire.free.ui.component.SettingsGroup
import io.github.hoerire.free.theme.FreeUI
import io.github.hoerire.free.theme.FreeIcon
import io.github.hoerire.free.ui.component.FreeIcons
import io.github.hoerire.free.platform.coloros.ColorOsPlatform
import io.github.hoerire.free.config.OutsideTapCloseMode
import io.github.hoerire.free.ui.component.ListChoicePreference
import io.github.hoerire.free.ui.component.SwitchPreference
import io.github.hoerire.free.ui.component.PreferenceIcon

/** 名单键归一化：与设置写入口同一套键规（校验、去重、上限），供各名单页的写入 transform 复用。 */
internal fun normalizedPackages(packages: List<String>): List<String> =
    ModulePreferences.decodePackages(ModulePreferences.encodePackages(packages))

/**
 * 包名列表页：排除列表与「禁用浮窗」共用这一套骨架，只有文案与数据源不同。
 *
 * 行样式与「底角应用」页里的列表保持一致；数据由调用方按各自语义取。
 */
@Composable
internal fun PackageListScreen(
    state: FrameworkConnectionState,
    apps: List<SelectableEntry>,
    onBack: () -> Unit,
    onAddApps: () -> Unit,
    packages: List<String>,
    /** 名单编辑：edit 在写入 transform 内按最新名单计算，避免组合期旧名单在快速连续操作时丢更新。 */
    onEdit: (edit: (List<String>) -> List<String>) -> Unit,
    title: String,
    addAction: String,
    addSummary: String,
    emptyTitle: String,
    emptySummary: String,
    subtitle: String? = null,
    /** 额外功能门禁（例如自动贴边在 ColorOS 15 不可用）：与 settingsEditable 及模块总开关取与。 */
    featureEnabled: Boolean = true,
) {
    val blacklist = packages
    val enabled = state.settingsEditable && state.settings.enabled && featureEnabled
    val byPackage = remember(apps) {
        apps.filter { it.pinned is PinnedTarget.App }.associateBy { it.pkg }
    }
    SettingsPage(
        title = title,
        onBack = onBack,
        subtitle = subtitle,
    ) {
        item(key = "add") {
            SettingsGroup(modifier = Modifier.fillMaxWidth()) {
                BasicComponent(
                    title = addAction,
                    summary = addSummary,
                    enabled = enabled,
                    onClick = onAddApps,
                )
            }
        }
        item(key = "list") {
            SettingsGroup(modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
                if (blacklist.isEmpty()) {
                    BasicComponent(
                        title = emptyTitle,
                        summary = emptySummary,
                        enabled = false,
                    )
                } else {
                    blacklist.forEach { pkg ->
                        val entry = byPackage[pkg]
                        AppEntryRow(
                            title = entry?.title ?: pkg,
                            packageName = pkg,
                            entry = entry,
                            enabled = enabled,
                            trailing = {
                                AppEntryRemoveButton(
                                    contentDescription = stringResource(R.string.blacklist_remove_action),
                                    enabled = enabled,
                                    onClick = { onEdit { it - pkg } },
                                )
                            },
                        )
                    }
                }
            }
        }
    }
}

/** 排除列表：这些应用在前台时，底角手势不会呼出菜单。 */
@Composable
internal fun BlacklistScreen(
    state: FrameworkConnectionState,
    apps: List<SelectableEntry>,
    onBack: () -> Unit,
    onAddApps: () -> Unit,
    onBlacklistChange: (BubbleSettingsTransform) -> Unit,
) {
    PackageListScreen(
        state = state,
        apps = apps,
        onBack = onBack,
        onAddApps = onAddApps,
        packages = state.settings.blacklistPackages,
        onEdit = { edit ->
            onBlacklistChange { it.copy(blacklistPackages = normalizedPackages(edit(it.blacklistPackages))) }
        },
        title = stringResource(R.string.blacklist_screen_title),
        addAction = stringResource(R.string.blacklist_add_action),
        addSummary = stringResource(R.string.blacklist_add_summary),
        emptyTitle = stringResource(R.string.blacklist_empty_title),
        emptySummary = stringResource(R.string.blacklist_empty_summary),
    )
}

/**
 * 「禁用浮窗」：这些应用不会被以任何形式的自由浮窗打开。
 *
 * 与排除列表共用列表骨架，但数据独立——排除列表暂停的是模块增强，这份只关启动改写。
 */
@Composable
internal fun ZoomExcludedScreen(
    state: FrameworkConnectionState,
    apps: List<SelectableEntry>,
    onBack: () -> Unit,
    onAddApps: () -> Unit,
    onZoomExcludedChange: (BubbleSettingsTransform) -> Unit,
) {
    PackageListScreen(
        state = state,
        apps = apps,
        onBack = onBack,
        onAddApps = onAddApps,
        packages = state.settings.zoomExcludedPackages,
        onEdit = { edit ->
            onZoomExcludedChange { it.copy(zoomExcludedPackages = normalizedPackages(edit(it.zoomExcludedPackages))) }
        },
        title = stringResource(R.string.zoom_excluded_screen_title),
        addAction = stringResource(R.string.zoom_excluded_add_action),
        addSummary = stringResource(R.string.zoom_excluded_add_summary),
        emptyTitle = stringResource(R.string.zoom_excluded_empty_title),
        emptySummary = stringResource(R.string.zoom_excluded_empty_summary),
    )
}

/** 应用选择页：排除列表与「禁用浮窗」共用。 */
@Composable
internal fun PackagePickerScreen(
    state: FrameworkConnectionState,
    apps: List<SelectableEntry>,
    appsLoading: Boolean,
    onBack: () -> Unit,
    packages: List<String>,
    /** 名单编辑：edit 在写入 transform 内按最新名单计算，避免组合期旧名单在快速连续操作时丢更新。 */
    onEdit: (edit: (List<String>) -> List<String>) -> Unit,
    title: String,
    /** 额外功能门禁（例如自动贴边在 ColorOS 15 不可用）：与 settingsEditable 及模块总开关取与。 */
    featureEnabled: Boolean = true,
) {
    val blacklist = packages
    val enabled = state.settingsEditable && state.settings.enabled && featureEnabled
    var query by remember { mutableStateOf("") }
    val appEntries = remember(apps) { apps.filter { it.pinned is PinnedTarget.App } }
    val candidates =
        remember(appEntries, query) {
            if (query.isBlank()) {
                appEntries
            } else {
                appEntries.filter {
                    it.title.contains(query, ignoreCase = true) ||
                        it.pkg.contains(query, ignoreCase = true)
                }
            }
        }
    SettingsPage(
        title = title,
        onBack = onBack,
    ) {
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
                if (appsLoading) {
                    // 首次扫描需为数百个应用重建图标；先给出正在加载的行，避免列表表现为无响应。
                    BasicComponent(
                        title = stringResource(R.string.available_apps_loading),
                        enabled = false,
                    )
                } else if (candidates.isEmpty()) {
                    BasicComponent(
                        title = stringResource(R.string.no_matching_apps),
                        enabled = false,
                    )
                } else {
                    candidates.forEach { entry ->
                        val added = entry.pkg in blacklist
                        AppEntryRow(
                            title = entry.title,
                            packageName = entry.pkg,
                            entry = entry,
                            added = added,
                            enabled = enabled,
                            onClick = {
                                // 增删按 transform 内的最新名单判定：组合期捕获的旧名单在快速连续勾选时会丢更新。
                                onEdit { list ->
                                    if (entry.pkg in list) list - entry.pkg else list + entry.pkg
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}

/** 排除列表的应用选择页。 */
@Composable
internal fun BlacklistPickerScreen(
    state: FrameworkConnectionState,
    apps: List<SelectableEntry>,
    appsLoading: Boolean,
    onBack: () -> Unit,
    onBlacklistChange: (BubbleSettingsTransform) -> Unit,
) {
    PackagePickerScreen(
        state = state,
        apps = apps,
        appsLoading = appsLoading,
        onBack = onBack,
        packages = state.settings.blacklistPackages,
        onEdit = { edit ->
            onBlacklistChange { it.copy(blacklistPackages = normalizedPackages(edit(it.blacklistPackages))) }
        },
        title = stringResource(R.string.blacklist_add_action),
    )
}

/** 「禁用浮窗」的应用选择页。 */
@Composable
internal fun ZoomExcludedPickerScreen(
    state: FrameworkConnectionState,
    apps: List<SelectableEntry>,
    appsLoading: Boolean,
    onBack: () -> Unit,
    onZoomExcludedChange: (BubbleSettingsTransform) -> Unit,
) {
    PackagePickerScreen(
        state = state,
        apps = apps,
        appsLoading = appsLoading,
        onBack = onBack,
        packages = state.settings.zoomExcludedPackages,
        onEdit = { edit ->
            onZoomExcludedChange { it.copy(zoomExcludedPackages = normalizedPackages(edit(it.zoomExcludedPackages))) }
        },
        title = stringResource(R.string.zoom_excluded_add_action),
    )
}

/** 面板过滤：不出现在「更多」面板里。 */
@Composable
internal fun PanelHiddenScreen(
    state: FrameworkConnectionState,
    apps: List<SelectableEntry>,
    onBack: () -> Unit,
    onAddApps: () -> Unit,
    onPanelHiddenChange: (BubbleSettingsTransform) -> Unit,
) {
    PackageListScreen(
        state = state,
        apps = apps,
        onBack = onBack,
        onAddApps = onAddApps,
        packages = state.settings.panelHiddenPackages,
        onEdit = { edit ->
            onPanelHiddenChange { it.copy(panelHiddenPackages = normalizedPackages(edit(it.panelHiddenPackages))) }
        },
        title = stringResource(R.string.panel_hidden_screen_title),
        addAction = stringResource(R.string.panel_hidden_add_action),
        addSummary = stringResource(R.string.panel_hidden_add_summary),
        emptyTitle = stringResource(R.string.panel_hidden_empty_title),
        emptySummary = stringResource(R.string.panel_hidden_empty_summary),
    )
}

/** 面板过滤的应用选择页。 */
@Composable
internal fun PanelHiddenPickerScreen(
    state: FrameworkConnectionState,
    apps: List<SelectableEntry>,
    appsLoading: Boolean,
    onBack: () -> Unit,
    onPanelHiddenChange: (BubbleSettingsTransform) -> Unit,
) {
    PackagePickerScreen(
        state = state,
        apps = apps,
        appsLoading = appsLoading,
        onBack = onBack,
        packages = state.settings.panelHiddenPackages,
        onEdit = { edit ->
            onPanelHiddenChange { it.copy(panelHiddenPackages = normalizedPackages(edit(it.panelHiddenPackages))) }
        },
        title = stringResource(R.string.panel_hidden_add_action),
    )
}

/**
 * 自动贴边：名单内的应用被「返回桌面」遮挡时，自动收起为贴边浮标。
 *
 * 与「面板过滤」同一套列表骨架，键为普通包名（此处不区分分身：分身回桌面同样收起）。
 * 无独立开关——名单为空即关闭。
 */
@Composable
internal fun AutoDockScreen(
    state: FrameworkConnectionState,
    apps: List<SelectableEntry>,
    onBack: () -> Unit,
    onAddApps: () -> Unit,
    onAutoDockPackagesChange: (BubbleSettingsTransform) -> Unit,
) {
    val dockingSupported = ColorOsPlatform.isDockingSupported
    PackageListScreen(
        state = state,
        apps = apps,
        onBack = onBack,
        onAddApps = onAddApps,
        packages = state.settings.autoDockPackages,
        onEdit = { edit ->
            onAutoDockPackagesChange { it.copy(autoDockPackages = normalizedPackages(edit(it.autoDockPackages))) }
        },
        title = stringResource(R.string.auto_dock_screen_title),
        addAction = stringResource(R.string.auto_dock_add_action),
        addSummary =
            if (dockingSupported) {
                stringResource(R.string.auto_dock_add_summary)
            } else {
                stringResource(R.string.version_unsupported_coloros16_row_summary)
            },
        emptyTitle = stringResource(R.string.auto_dock_empty_title),
        emptySummary =
            if (dockingSupported) {
                stringResource(R.string.auto_dock_empty_summary)
            } else {
                stringResource(R.string.version_unsupported_coloros16_row_summary)
            },
        subtitle =
            if (dockingSupported) {
                null
            } else {
                stringResource(R.string.version_unsupported_coloros16_row_summary)
            },
        featureEnabled = dockingSupported,
    )
}

/** 自动贴边的应用选择页。 */
@Composable
internal fun AutoDockPickerScreen(
    state: FrameworkConnectionState,
    apps: List<SelectableEntry>,
    appsLoading: Boolean,
    onBack: () -> Unit,
    onAutoDockPackagesChange: (BubbleSettingsTransform) -> Unit,
) {
    PackagePickerScreen(
        state = state,
        apps = apps,
        appsLoading = appsLoading,
        onBack = onBack,
        packages = state.settings.autoDockPackages,
        onEdit = { edit ->
            onAutoDockPackagesChange { it.copy(autoDockPackages = normalizedPackages(edit(it.autoDockPackages))) }
        },
        title = stringResource(R.string.auto_dock_add_action),
        featureEnabled = ColorOsPlatform.isDockingSupported,
    )
}

/**
 * 内容拖拽：为名单内应用补充通用拖拽白名单，任意页面均可长按拖起文字/图片。
 *
 * 与「自动贴边」共用列表骨架，键为普通包名，名单为空即关闭。
 * 不对全部应用注入：配置随 ApplicationInfo 经 Binder 传递，部分应用可能在 bind 阶段崩溃。
 */
@Composable
internal fun DragUnlockScreen(
    state: FrameworkConnectionState,
    apps: List<SelectableEntry>,
    onBack: () -> Unit,
    onAddApps: () -> Unit,
    onDragUnlockPackagesChange: (BubbleSettingsTransform) -> Unit,
) {
    PackageListScreen(
        state = state,
        apps = apps,
        onBack = onBack,
        onAddApps = onAddApps,
        packages = state.settings.dragUnlockPackages,
        onEdit = { edit ->
            onDragUnlockPackagesChange { it.copy(dragUnlockPackages = normalizedPackages(edit(it.dragUnlockPackages))) }
        },
        title = stringResource(R.string.drag_unlock_screen_title),
        subtitle = stringResource(R.string.drag_unlock_subtitle),
        addAction = stringResource(R.string.drag_unlock_add_action),
        addSummary = stringResource(R.string.drag_unlock_add_summary) + "；" + stringResource(R.string.drag_unlock_restart_tip),
        emptyTitle = stringResource(R.string.drag_unlock_empty_title),
        emptySummary = stringResource(R.string.drag_unlock_empty_summary),
    )
}

/** 内容拖拽的应用选择页。 */
@Composable
internal fun DragUnlockPickerScreen(
    state: FrameworkConnectionState,
    apps: List<SelectableEntry>,
    appsLoading: Boolean,
    onBack: () -> Unit,
    onDragUnlockPackagesChange: (BubbleSettingsTransform) -> Unit,
) {
    PackagePickerScreen(
        state = state,
        apps = apps,
        appsLoading = appsLoading,
        onBack = onBack,
        packages = state.settings.dragUnlockPackages,
        onEdit = { edit ->
            onDragUnlockPackagesChange { it.copy(dragUnlockPackages = normalizedPackages(edit(it.dragUnlockPackages))) }
        },
        title = stringResource(R.string.drag_unlock_add_action),
    )
}

/**
 * 手势交互二级页：快速上滑、长按静音、关闭方式。
 *
 * 一级页只保留一行入口；入口行的 summary 只列条目名，不复述本页的说明文字，
 * 依据是重复描述会让同一屏出现两份同样的信息。
 */
@Composable
internal fun GestureScreen(
    state: FrameworkConnectionState,
    onBack: () -> Unit,
    onHandleSwipeUpToMiniEnabledChange: (Boolean) -> Unit,
    onLongPressMuteChange: (Boolean) -> Unit,
    onOutsideTapCloseModeChange: (OutsideTapCloseMode) -> Unit,
) {
    // 灵动小窗总开关关闭时整页置灰：这些项只在小窗链路上生效。
    val enabled = state.settingsEditable && state.settings.enabled && state.settings.zoomInteractionEnabled
    val outsideTapModes = OutsideTapCloseMode.entries
    val outsideTapItems =
        listOf(
            stringResource(R.string.outside_tap_mode_disabled),
            stringResource(R.string.outside_tap_mode_single),
            stringResource(R.string.outside_tap_mode_double),
            stringResource(R.string.outside_tap_mode_bottom),
        )
    SettingsPage(
        title = stringResource(R.string.zoom_group_gesture_title),
        onBack = onBack,
    ) {
        item(key = "gestureGroup") {
            SettingsGroup(modifier = Modifier.fillMaxWidth()) {
                SwitchPreference(
                    checked = state.settings.handleSwipeUpToMiniEnabled,
                    onCheckedChange = onHandleSwipeUpToMiniEnabledChange,
                    title = stringResource(R.string.handle_swipe_up_to_mini_title),
                    summary = stringResource(R.string.handle_swipe_up_to_mini_summary),
                    enabled = enabled,
                    startAction = { PreferenceIcon(FreeIcons.SwipeUp, enabled) },
                )
                SwitchPreference(
                    checked = state.settings.longPressMuteEnabled,
                    onCheckedChange = onLongPressMuteChange,
                    title = stringResource(R.string.mini_long_press_title),
                    summary = stringResource(R.string.mini_long_press_summary),
                    enabled = enabled,
                    startAction = { PreferenceIcon(FreeIcons.PictureInPicture, enabled) },
                )
                ListChoicePreference(
                    title = stringResource(R.string.outside_tap_close_title),
                    icon = { PreferenceIcon(FreeIcons.TouchApp, enabled) },
                    selected =
                        outsideTapModes
                            .indexOf(state.settings.outsideTapCloseMode)
                            .coerceIn(0, outsideTapItems.lastIndex),
                    values = outsideTapItems.indices.toList(),
                    valueText = { outsideTapItems[it] },
                    onSelected = { index ->
                        outsideTapModes.getOrNull(index)?.let(onOutsideTapCloseModeChange)
                    },
                    enabled = enabled,
                )
            }
        }
    }
}
