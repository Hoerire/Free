package io.github.hoerire.free.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.hoerire.free.R
import io.github.hoerire.free.apps.SelectableEntry
import io.github.hoerire.free.apps.SidebarCatalogState
import io.github.hoerire.free.apps.SidebarCatalogStatus
import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.config.PinnedTarget
import io.github.hoerire.free.config.PinnedTargetCodec
import io.github.hoerire.free.config.RadialGroup
import io.github.hoerire.free.logic.PinnedAppsGroup
import io.github.hoerire.free.theme.FreeIcon
import io.github.hoerire.free.theme.FreeText
import io.github.hoerire.free.theme.FreeUI
import io.github.hoerire.free.ui.component.AppEntryRow
import io.github.hoerire.free.ui.component.BasicComponent
import io.github.hoerire.free.ui.component.FreeBottomSheet
import io.github.hoerire.free.ui.component.FreeIcons
import io.github.hoerire.free.ui.component.FreeTextField

/** 弹层里各分组标题的文案资源，与 [PinnedAppsGroup] 的顺序一一对应。 */
internal fun pinnedAppsGroupTitle(group: PinnedAppsGroup): Int =
    when (group) {
        PinnedAppsGroup.Tools -> R.string.entry_group_tools
        PinnedAppsGroup.Shortcuts -> R.string.entry_group_shortcuts
        PinnedAppsGroup.ClonedApps -> R.string.entry_group_cloned_apps
        PinnedAppsGroup.Apps -> R.string.entry_group_apps
    }

/**
 * 「添加应用」弹层：按分组列出候选，点按即加入或移出当前分组。
 *
 * 增删改写的是页面持有的顺序，弹层把被点按的条目连同它是否已添加上报给页面；
 * 侧边栏目录未就绪时，列表首行提供重新读取的入口。
 */
@Composable
internal fun PinnedAppsPickerSheet(
    show: Boolean,
    title: String,
    onDismiss: () -> Unit,
    query: String,
    onQueryChange: (String) -> Unit,
    allEntries: List<SelectableEntry>,
    candidates: List<SelectableEntry>,
    groups: List<Pair<Int, List<SelectableEntry>>>,
    addedSet: Set<PinnedTarget>,
    otherSet: Set<PinnedTarget>,
    group: RadialGroup,
    displayed: List<PinnedTarget>,
    enabled: Boolean,
    sidebarCatalog: SidebarCatalogState,
    onRefreshCatalog: () -> Unit,
    onRefreshClones: () -> Unit,
    onToggle: (SelectableEntry, Boolean) -> Unit,
) {
    FreeBottomSheet(
        show = show,
        title = title,
        onDismissRequest = onDismiss,
    ) {
        androidx.compose.foundation.layout.Column(
            modifier = Modifier.fillMaxWidth().fillMaxHeight(0.85f),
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
                    label = stringResource(R.string.search_apps_placeholder),
                    singleLine = true,
                )
            }
            LazyColumn(modifier = Modifier.fillMaxWidth().weight(1f).padding(top = 12.dp)) {
                if (sidebarCatalog.status != SidebarCatalogStatus.Ready) {
                    item(key = "sidebar_status") {
                        BasicComponent(
                            title = stringResource(if (sidebarCatalog.status == SidebarCatalogStatus.Loading) R.string.sidebar_catalog_loading else R.string.sidebar_catalog_unavailable),
                            summary = stringResource(if (sidebarCatalog.status == SidebarCatalogStatus.Loading) R.string.sidebar_catalog_loading_summary else R.string.sidebar_catalog_retry_summary),
                            onClick = {
                                onRefreshCatalog()
                                onRefreshClones()
                            },
                            // 读取中仍可点击：卡住时这是唯一的恢复入口，每次点击重新发起一轮。
                            enabled = enabled,
                        )
                    }
                }
                when {
                    allEntries.isEmpty() ->
                        item(key = "apps_loading") {
                            BasicComponent(
                                title = stringResource(R.string.available_apps_loading),
                                summary = stringResource(R.string.available_apps_loading_summary),
                                enabled = false,
                            )
                        }
                    candidates.isEmpty() ->
                        item(key = "apps_no_match") {
                            BasicComponent(
                                title = stringResource(R.string.no_matching_apps),
                                enabled = false,
                            )
                        }
                    else -> groups.forEach { (groupTitle, entries) ->
                        item(key = "group_$groupTitle") {
                            FreeText(
                                text = stringResource(groupTitle),
                                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp).semantics { heading() },
                                style = FreeUI.textStyles.bodyS,
                                color = FreeUI.colors.labelSecondary,
                            )
                        }
                        items(entries, key = { PinnedTargetCodec.encode(it.pinned) }) { app ->
                            val added = app.pinned in addedSet
                            // 同一个应用/工具只能属于一组：另一组已有的条目在此处直接拦截。
                            val conflict = !added && app.pinned in otherSet
                            AppEntryRow(
                                title = app.title,
                                packageName =
                                    if (conflict) {
                                        stringResource(
                                            R.string.pinned_in_other_group,
                                            radialGroupLabel(group.opposite),
                                        )
                                    } else {
                                        app.pkg
                                    },
                                icon = { AppIcon(app) },
                                added = added,
                                onClick = { onToggle(app, added) },
                                enabled =
                                    enabled &&
                                        !conflict &&
                                        (added || displayed.size < ModulePreferences.MAX_PINNED_APPS) &&
                                        (added || app.pinned is PinnedTarget.App || sidebarCatalog.status == SidebarCatalogStatus.Ready),
                            )
                        }
                    }
                }
            }
        }
    }
}
