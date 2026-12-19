package io.github.hoerire.free.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.hoerire.free.R
import io.github.hoerire.free.apps.SelectableEntry
import io.github.hoerire.free.bubble.CloneApp
import io.github.hoerire.free.logic.BubbleScreenListRules
import io.github.hoerire.free.theme.FreeIcon
import io.github.hoerire.free.theme.FreeText
import io.github.hoerire.free.theme.FreeUI
import io.github.hoerire.free.ui.component.AppEntryRow
import io.github.hoerire.free.ui.component.BasicComponent
import io.github.hoerire.free.ui.component.FreeBottomSheet
import io.github.hoerire.free.ui.component.FreeIcons
import io.github.hoerire.free.ui.component.FreeTextField

/** 「添加应用」弹层顶部的搜索行：关键字同时过滤主应用与分身。 */
@Composable
private fun BubblePickerSearchRow(
    query: String,
    onQueryChange: (String) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp, end = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FreeIcon(
            spec = FreeIcons.Search,
            contentDescription = null,
            modifier = Modifier.padding(start = 16.dp, end = 4.dp).size(20.dp),
            tint = FreeUI.colors.labelSecondary,
        )
        FreeTextField(
            value = query,
            onValueChange = onQueryChange,
            modifier = Modifier.weight(1f),
            label = stringResource(R.string.search_apps_only_placeholder),
            singleLine = true,
        )
    }
}

/** 「添加应用」弹层：点按应用或分身即加入或移出应用名单。 */
@Composable
internal fun BubblePickerSheet(
    apps: List<SelectableEntry>,
    clones: List<CloneApp>,
    selectedMain: Set<String>,
    selectedClones: Set<String>,
    query: String,
    onQueryChange: (String) -> Unit,
    onToggleMain: (String) -> Unit,
    onToggleClone: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val cloneIndexByKey =
        remember(clones) {
            BubbleScreenListRules.cloneIndexByKey(
                clones,
                CloneApp::packageName,
                CloneApp::userId,
                CloneApp::key,
            )
        }
    FreeBottomSheet(
        show = true,
        title = stringResource(R.string.bubble_add_app),
        onDismissRequest = onDismiss,
    ) {
        Column(modifier = Modifier.fillMaxWidth().fillMaxHeight(0.85f)) {
            BubblePickerSearchRow(query = query, onQueryChange = onQueryChange)
            // 主应用与分身列在同一张表里：主应用按名称排在前，分身带角标排在后面。
            val mainCandidates =
                remember(apps, query) {
                    BubbleScreenListRules.mainCandidates(
                        apps,
                        query,
                        pkg = SelectableEntry::pkg,
                        title = SelectableEntry::title,
                    )
                }
            val cloneCandidates =
                remember(clones, query) {
                    BubbleScreenListRules.cloneCandidates(
                        clones,
                        query,
                        packageName = CloneApp::packageName,
                        label = CloneApp::label,
                        userId = CloneApp::userId,
                    )
                }
            LazyColumn(modifier = Modifier.fillMaxWidth().weight(1f).padding(top = 12.dp)) {
                items(mainCandidates, key = { "pick:" + it.pkg }) { entry ->
                    AppEntryRow(
                        title = entry.title,
                        packageName = entry.pkg,
                        entry = entry,
                        added = entry.pkg in selectedMain,
                        onClick = { onToggleMain(entry.pkg) },
                    )
                }
                if (cloneCandidates.isNotEmpty()) {
                    item(key = "clone-divider") {
                        FreeText(
                            text = stringResource(R.string.bubble_clones_section),
                            modifier =
                                Modifier.padding(start = 16.dp, top = 12.dp, bottom = 4.dp)
                                    .semantics { heading() },
                            color = FreeUI.colors.labelSecondary,
                            style = FreeUI.textStyles.bodyS,
                        )
                    }
                    items(cloneCandidates, key = { "clone-pick:" + it.key }) { clone ->
                        AppEntryRow(
                            title =
                                stringResource(
                                    R.string.bubble_clone_label,
                                    clone.label,
                                    cloneIndexByKey[clone.key] ?: 1,
                                ),
                            packageName = clone.key,
                            icon = {
                                BubbleAppIcon(
                                    icon = clone.icon,
                                    cloneNumber = cloneIndexByKey[clone.key] ?: 1,
                                )
                            },
                            added = clone.key in selectedClones,
                            onClick = { onToggleClone(clone.key) },
                        )
                    }
                } else if (query.isBlank()) {
                    // 分身条目由异步扫描得到；未扫到时直接说明，避免呈现为「已添加但未出现」。
                    item(key = "clone-empty") {
                        BasicComponent(
                            title = stringResource(R.string.bubble_clones_none_detected),
                            summary = stringResource(R.string.bubble_clones_none_detected_summary),
                            enabled = false,
                        )
                    }
                }
            }
        }
    }
}
