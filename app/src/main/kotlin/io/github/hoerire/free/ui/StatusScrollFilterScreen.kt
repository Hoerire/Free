package io.github.hoerire.free.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.hoerire.free.R
import io.github.hoerire.free.apps.SelectableEntry
import io.github.hoerire.free.bubble.CloneApp
import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.config.PinnedTarget
import io.github.hoerire.free.framework.FrameworkConnectionState
import io.github.hoerire.free.ui.component.AppEntryBitmapIcon
import io.github.hoerire.free.ui.component.AppEntryRemoveButton
import io.github.hoerire.free.ui.component.AppEntryRow
import io.github.hoerire.free.ui.component.BasicComponent
import io.github.hoerire.free.ui.component.FreeTextField
import io.github.hoerire.free.ui.component.SettingsGroup
import io.github.hoerire.free.ui.theme.FreeUI
import io.github.hoerire.free.ui.component.FreeIcon
import io.github.hoerire.free.ui.component.FreeIcons
import io.github.hoerire.free.ui.component.FreeText

/**
 * 滚动通知的过滤列表：表内应用的通知不在状态栏滚动。
 *
 * 与「面板过滤」共用同一套列表节奏（一个入口行 + 一张名单），但键是气泡白名单那一套
 * （主应用 `包名`、分身 `包名#userId`），所以主应用与分身各占一行、各筛各的：
 * 排除主应用不会连带排除同包名的分身。
 *
 * 过滤发生在 [io.github.hoerire.free.bubble.StatusTickerController] 的入队判定里，
 * 这一页只负责维护名单。
 */
@Composable
internal fun StatusScrollFilterScreen(
    state: FrameworkConnectionState,
    apps: List<SelectableEntry>,
    clones: List<CloneApp>,
    onRefreshClones: () -> Unit,
    onBack: () -> Unit,
    onAddApps: () -> Unit,
    onStatusScrollExcludedChange: (BubbleSettingsTransform) -> Unit,
) {
    val excluded = state.settings.statusScrollExcluded
    val enabled = state.settingsEditable && state.settings.enabled
    val appByPackage = remember(apps) { apps.filter { it.pinned is PinnedTarget.App }.associateBy { it.pkg } }
    val cloneByKey = remember(clones) { clones.associateBy(CloneApp::key) }
    val cloneIndexByKey = remember(clones) { cloneIndexes(clones) }
    // 分身条目由异步扫描得到，进入页面时查询一次；否则名单中的分身行无法取得名称与图标。
    LaunchedEffect(Unit) { onRefreshClones() }
    SettingsPage(title = stringResource(R.string.status_scroll_filter_screen_title), onBack = onBack) {
        item(key = "add") {
            SettingsGroup(modifier = Modifier.fillMaxWidth()) {
                BasicComponent(
                    title = stringResource(R.string.status_scroll_filter_add_action),
                    summary = stringResource(R.string.status_scroll_filter_add_summary),
                    enabled = enabled,
                    onClick = onAddApps,
                )
            }
        }
        item(key = "list") {
            SettingsGroup(modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
                if (excluded.isEmpty()) {
                    BasicComponent(
                        title = stringResource(R.string.status_scroll_filter_empty_title),
                        summary = stringResource(R.string.status_scroll_filter_empty_summary),
                        enabled = false,
                    )
                } else {
                    excluded.forEach { key ->
                        val clone = cloneByKey[key]
                        AppEntryRow(
                            title = rowTitle(key, appByPackage, cloneByKey, cloneIndexByKey),
                            packageName = key,
                            entry = if (clone == null) appByPackage[key.substringBefore('#')] else null,
                            icon = clone?.let { { AppEntryBitmapIcon(it.icon) } },
                            enabled = enabled,
                            trailing = {
                                AppEntryRemoveButton(
                                    contentDescription = stringResource(R.string.blacklist_remove_action),
                                    enabled = enabled,
                                    onClick = {
                                        onStatusScrollExcludedChange { snapshot ->
                                            snapshot.copy(
                                                statusScrollExcluded =
                                                    ModulePreferences.decodeBubbleKeys(
                                                        ModulePreferences.encodeBubbleKeys(snapshot.statusScrollExcluded - key),
                                                    ),
                                            )
                                        }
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

/** 过滤列表的选择页：主应用与分身列在同一张表里，分身在后面单独一段。 */
@Composable
internal fun StatusScrollFilterPickerScreen(
    state: FrameworkConnectionState,
    apps: List<SelectableEntry>,
    clones: List<CloneApp>,
    appsLoading: Boolean,
    onRefreshClones: () -> Unit,
    onBack: () -> Unit,
    onStatusScrollExcludedChange: (BubbleSettingsTransform) -> Unit,
) {
    val excluded = state.settings.statusScrollExcluded
    val enabled = state.settingsEditable && state.settings.enabled
    var query by remember { mutableStateOf("") }
    val appEntries = remember(apps) { apps.filter { it.pinned is PinnedTarget.App } }
    val mainCandidates =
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
    val cloneCandidates =
        remember(clones, query) {
            clones
                .filter {
                    query.isBlank() ||
                        it.label.contains(query, ignoreCase = true) ||
                        it.packageName.contains(query, ignoreCase = true)
                }
                .sortedWith(compareBy({ it.label }, { it.userId }))
        }
    val cloneIndexByKey = remember(clones) { cloneIndexes(clones) }
    LaunchedEffect(Unit) { onRefreshClones() }
    val toggle: (String) -> Unit = { key ->
        // 增删按 transform 内的最新名单判定：组合期捕获的旧名单在快速连续勾选时会丢更新。
        onStatusScrollExcludedChange { snapshot ->
            val next =
                if (key in snapshot.statusScrollExcluded) {
                    snapshot.statusScrollExcluded - key
                } else {
                    snapshot.statusScrollExcluded + key
                }
            snapshot.copy(
                statusScrollExcluded =
                    ModulePreferences.decodeBubbleKeys(ModulePreferences.encodeBubbleKeys(next)),
            )
        }
    }
    SettingsPage(
        title = stringResource(R.string.status_scroll_filter_add_action),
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
                when {
                    appsLoading ->
                        // 首次扫描需为数百个应用重建图标；先给出占位行，避免列表表现为无响应。
                        BasicComponent(
                            title = stringResource(R.string.available_apps_loading),
                            enabled = false,
                        )
                    mainCandidates.isEmpty() && cloneCandidates.isEmpty() ->
                        BasicComponent(
                            title = stringResource(R.string.no_matching_apps),
                            enabled = false,
                        )
                    else ->
                        mainCandidates.forEach { entry ->
                            AppEntryRow(
                                title = entry.title,
                                packageName = entry.pkg,
                                entry = entry,
                                added = entry.pkg in excluded,
                                enabled = enabled,
                                onClick = { if (enabled) toggle(entry.pkg) },
                            )
                        }
                }
            }
        }
        if (cloneCandidates.isNotEmpty() && !appsLoading) {
            item(key = "clone_intro") {
                FreeText(
                    text = stringResource(R.string.bubble_clones_section),
                    modifier =
                        Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp)
                            .semantics { heading() },
                    color = FreeUI.colors.labelSecondary,
                    style = FreeUI.textStyles.bodyS,
                )
            }
            item(key = "clones") {
                SettingsGroup(modifier = Modifier.fillMaxWidth()) {
                    cloneCandidates.forEach { clone ->
                        AppEntryRow(
                            title =
                                stringResource(
                                    R.string.bubble_clone_label,
                                    clone.label,
                                    cloneIndexByKey[clone.key] ?: 1,
                                ),
                            packageName = clone.key,
                            icon = { AppEntryBitmapIcon(clone.icon) },
                            added = clone.key in excluded,
                            enabled = enabled,
                            onClick = { if (enabled) toggle(clone.key) },
                        )
                    }
                }
            }
        }
    }
}

/** 名单里一行的标题：分身带序号，主应用用应用名，都对不上就退回键本身。 */
@Composable
private fun rowTitle(
    key: String,
    appByPackage: Map<String, SelectableEntry>,
    cloneByKey: Map<String, CloneApp>,
    cloneIndexByKey: Map<String, Int>,
): String {
    cloneByKey[key]?.let { clone ->
        return stringResource(R.string.bubble_clone_label, clone.label, cloneIndexByKey[key] ?: 1)
    }
    return appByPackage[key.substringBefore('#')]?.title ?: key
}

/** 分身序号按包名分组、按 userId 递增重排，与气泡页的编号保持一致。 */
private fun cloneIndexes(clones: List<CloneApp>): Map<String, Int> =
    clones
        .groupBy(CloneApp::packageName)
        .flatMap { (_, group) ->
            group.sortedBy(CloneApp::userId).mapIndexed { index, clone -> clone.key to (index + 1) }
        }
        .toMap()

