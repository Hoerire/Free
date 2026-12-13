package io.github.hoerire.free.ui

import androidx.compose.foundation.Image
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.hoerire.free.R
import io.github.hoerire.free.apps.SelectableEntry
import io.github.hoerire.free.config.PinnedTarget
import io.github.hoerire.free.framework.FrameworkConnectionState
import io.github.hoerire.free.ui.component.BasicComponent
import io.github.hoerire.free.ui.component.FreeTextField
import io.github.hoerire.free.ui.component.SettingsGroup
import io.github.hoerire.free.ui.theme.FreeUI
import io.github.hoerire.free.ui.component.FreeIcon
import io.github.hoerire.free.ui.component.FreeIcons
import io.github.hoerire.free.ui.component.FreeText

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
    onChange: (List<String>) -> Unit,
    title: String,
    addAction: String,
    addSummary: String,
    emptyTitle: String,
    emptySummary: String,
    subtitle: String? = null,
) {
    val blacklist = packages
    val enabled = state.settingsEditable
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
                        BasicComponent(
                            title = entry?.title ?: pkg,
                            summary = pkg,
                            startAction = { EntryIcon(entry) },
                            endActions = {
                                Box(
                                    modifier =
                                        Modifier
                                            .size(32.dp)
                                            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, enabled = enabled) {
                                                onChange(blacklist - pkg)
                                            },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    FreeIcon(
                                        spec = FreeIcons.Remove,
                                        contentDescription =
                                            stringResource(R.string.blacklist_remove_action),
                                        modifier = Modifier.size(20.dp),
                                        tint = FreeUI.colors.labelSecondary,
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

/** 排除列表：这些应用在前台时，角落手势不会呼出菜单。 */
@Composable
internal fun BlacklistScreen(
    state: FrameworkConnectionState,
    apps: List<SelectableEntry>,
    onBack: () -> Unit,
    onAddApps: () -> Unit,
    onBlacklistChange: (List<String>) -> Unit,
) {
    PackageListScreen(
        state = state,
        apps = apps,
        onBack = onBack,
        onAddApps = onAddApps,
        packages = state.settings.blacklistPackages,
        onChange = onBlacklistChange,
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
 * 与黑名单共用列表骨架，但数据独立——黑名单暂停的是模块增强，这份只关启动改写。
 */
@Composable
internal fun ZoomExcludedScreen(
    state: FrameworkConnectionState,
    apps: List<SelectableEntry>,
    onBack: () -> Unit,
    onAddApps: () -> Unit,
    onZoomExcludedChange: (List<String>) -> Unit,
) {
    PackageListScreen(
        state = state,
        apps = apps,
        onBack = onBack,
        onAddApps = onAddApps,
        packages = state.settings.zoomExcludedPackages,
        onChange = onZoomExcludedChange,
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
    onChange: (List<String>) -> Unit,
    title: String,
    addedLabel: String,
) {
    val blacklist = packages
    val enabled = state.settingsEditable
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
                    // 首次扫描要给数百个应用重建图标，先给出正在加载的行，避免列表看起来没反应。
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
                        BasicComponent(
                            title = entry.title,
                            summary = entry.pkg,
                            startAction = { EntryIcon(entry) },
                            endActions = {
                                if (added) {
                                    FreeText(
                                        text = addedLabel,
                                        style = FreeUI.textStyles.bodyS,
                                        color = FreeUI.colors.primary,
                                    )
                                }
                            },
                            onClick = {
                                if (!enabled) return@BasicComponent
                                onChange(
                                    if (added) {
                                        blacklist - entry.pkg
                                    } else {
                                        blacklist + entry.pkg
                                    },
                                )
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
    onBlacklistChange: (List<String>) -> Unit,
) {
    PackagePickerScreen(
        state = state,
        apps = apps,
        appsLoading = appsLoading,
        onBack = onBack,
        packages = state.settings.blacklistPackages,
        onChange = onBlacklistChange,
        title = stringResource(R.string.blacklist_add_action),
        addedLabel = stringResource(R.string.blacklist_added),
    )
}

/** 「禁用浮窗」的应用选择页。 */
@Composable
internal fun ZoomExcludedPickerScreen(
    state: FrameworkConnectionState,
    apps: List<SelectableEntry>,
    appsLoading: Boolean,
    onBack: () -> Unit,
    onZoomExcludedChange: (List<String>) -> Unit,
) {
    PackagePickerScreen(
        state = state,
        apps = apps,
        appsLoading = appsLoading,
        onBack = onBack,
        packages = state.settings.zoomExcludedPackages,
        onChange = onZoomExcludedChange,
        title = stringResource(R.string.zoom_excluded_add_action),
        addedLabel = stringResource(R.string.blacklist_added),
    )
}

@Composable
private fun EntryIcon(entry: SelectableEntry?) {
    if (entry == null) return
    Image(
        bitmap = entry.glyph.asImageBitmap(),
        contentDescription = null,
        modifier = Modifier.padding(end = 6.dp).size(32.dp),
    )
}

/** 面板过滤：不出现在「更多」面板里。 */
@Composable
internal fun PanelHiddenScreen(
    state: FrameworkConnectionState,
    apps: List<SelectableEntry>,
    onBack: () -> Unit,
    onAddApps: () -> Unit,
    onPanelHiddenChange: (List<String>) -> Unit,
) {
    PackageListScreen(
        state = state,
        apps = apps,
        onBack = onBack,
        onAddApps = onAddApps,
        packages = state.settings.panelHiddenPackages,
        onChange = onPanelHiddenChange,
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
    onPanelHiddenChange: (List<String>) -> Unit,
) {
    PackagePickerScreen(
        state = state,
        apps = apps,
        appsLoading = appsLoading,
        onBack = onBack,
        packages = state.settings.panelHiddenPackages,
        onChange = onPanelHiddenChange,
        title = stringResource(R.string.panel_hidden_add_action),
        addedLabel = stringResource(R.string.blacklist_added),
    )
}

