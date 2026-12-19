package io.github.hoerire.free.ui

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.github.hoerire.free.R
import io.github.hoerire.free.apps.SelectableEntry
import io.github.hoerire.free.apps.SidebarCatalogState
import io.github.hoerire.free.bubble.CloneApp
import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.config.PinnedTarget
import io.github.hoerire.free.config.RadialGroup
import io.github.hoerire.free.config.RadialGroupSide
import io.github.hoerire.free.framework.FrameworkConnectionState
import io.github.hoerire.free.logic.PinnedAppsDragOrder
import io.github.hoerire.free.logic.PinnedAppsListRules

/*
 * 「底角应用」页的页面骨架与状态编排。
 *
 * 本文件只保留页面骨架与状态编排，各区块的位置如下：
 * - 页首说明与「编辑分组」「生效位置」「添加应用」选项组：PinnedAppsOptions.kt；
 * - 「已添加」标题、已添加列表与可拖动的行：PinnedAppsAddedList.kt；
 * - 「添加应用」弹层：PinnedAppsPickerSheet.kt；
 * - 条目图标：PinnedAppsAppIcon.kt；
 * - 分身应用条目：PinnedAppsCloneEntries.kt。
 *
 * 列表条目的键与顺序、各事件的回调都留在骨架里：区块内部的行数与外观变化不触及页面状态，
 * 回调因此直接读写页面持有的状态，拖动过程中取到的是最新值。
 * 候选的筛选、分组排序与拖动换位规则见 PinnedAppsListRules 与 PinnedAppsDragOrder。
 */

@Composable
internal fun PinnedAppsScreen(
    state: FrameworkConnectionState,
    apps: List<SelectableEntry>,
    sidebarCatalog: SidebarCatalogState,
    clones: List<CloneApp>,
    onRefreshCatalog: () -> Unit,
    onRefreshClones: () -> Unit,
    onCancelCatalog: () -> Unit,
    onBack: () -> Unit,
    onPinnedTargetsChange: (RadialGroup, List<PinnedTarget>) -> Unit,
    onSecondaryGroupSideChange: (RadialGroupSide) -> Unit,
) {
    val refreshCatalog by rememberUpdatedState(onRefreshCatalog)
    val refreshClones by rememberUpdatedState(onRefreshClones)
    val cancelCatalog by rememberUpdatedState(onCancelCatalog)
    LifecycleResumeEffect(state.canChangeSettings) {
        if (state.canChangeSettings) {
            refreshCatalog()
            refreshClones()
        }
        onPauseOrDispose { cancelCatalog() }
    }
    // 应用列表包含全部已安装应用（「排除列表」要按包名选到没有图标的组件），
    // 而菜单只能启动有启动入口的应用：没有启动入口的条目不进入「添加应用」的候选。
    val launchableApps =
        remember(apps) {
            apps.filter { PinnedAppsListRules.hasLaunchEntry(it.pinned) }
        }
    val context = LocalContext.current
    val allEntries = remember(launchableApps, sidebarCatalog.entries, clones, context) {
        (launchableApps + sidebarCatalog.entries + cloneEntries(context, clones))
            .distinctBy { it.pinned }
    }
    var pickerOpen by remember { mutableStateOf(false) }
    var pickerQuery by remember { mutableStateOf("") }
    // 当前编辑哪一组：默认组始终参与，第二组只在下面的「生效位置」所选那一侧出现。
    var group by remember { mutableStateOf(RadialGroup.Primary) }
    // 拖动或增删后的本地顺序；远端配置回读同步前以它为准，避免列表闪回旧顺序
    var localOrder by remember { mutableStateOf<List<PinnedTarget>?>(null) }
    LaunchedEffect(state.canChangeSettings, state.issue) {
        if (!state.canChangeSettings || state.issue != null) localOrder = null
    }
    var draggingComponent by remember { mutableStateOf<PinnedTarget?>(null) }
    var dragOffsetY by remember { mutableFloatStateOf(0f) }
    var rowHeightPx by remember { mutableFloatStateOf(0f) }
    val title = stringResource(R.string.radial_apps_screen_title)
    // 二级页门禁跟随父页「底角手势」：模块总闸或「启用交互」关闭时整页置灰。
    val enabled =
        state.settingsEditable && state.settings.enabled && state.settings.radialInteractionEnabled
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val side = maxOf(ScreenHorizontalMargin, (maxWidth - ScreenContentMaxWidth) / 2)
        val pinned = state.settings.pinsFor(group)
        LaunchedEffect(pinned) {
            if (localOrder != null && pinned == localOrder) localOrder = null
        }
        val displayed = localOrder ?: pinned
        // 另一组已有的条目：不允许再加进这一组（同一个应用/工具只能出现在一组里）。
        val otherPinned = state.settings.pinsFor(group.opposite)
        val otherSet = remember(otherPinned) { otherPinned.toSet() }
        val appByComponent = remember(allEntries) { allEntries.associateBy(SelectableEntry::pinned) }
        SettingsPage(
            title = title,
            onBack = onBack,
        ) {
            // 说明放在页面顶部而不是顶栏副标题：顶栏副标题只有单行，长文案会被截断。
            item(key = "intro") {
                PinnedAppsIntro(group = group)
            }
            item(key = "radial_options") {
                PinnedAppsOptionsGroup(
                    group = group,
                    enabled = enabled,
                    secondarySide = state.settings.secondaryGroupSide,
                    onGroupSelected = { next ->
                        // 切换分组等于换一份数据：清掉本地拖拽顺序，避免把上一组的顺序套过来。
                        if (next != group) {
                            group = next
                            localOrder = null
                        }
                    },
                    onSideSelected = onSecondaryGroupSideChange,
                    onAdd = {
                        pickerQuery = ""
                        pickerOpen = true
                    },
                )
            }
            item(key = "added_intro") {
                PinnedAppsAddedHeading(count = displayed.size)
            }
            item(key = "added") {
                PinnedAppsAddedGroup(
                    displayed = displayed,
                    appByComponent = appByComponent,
                    sidebarCatalog = sidebarCatalog,
                    enabled = enabled,
                    draggingComponent = draggingComponent,
                    dragOffsetY = dragOffsetY,
                    rowHeightPx = rowHeightPx,
                    onRowHeight = { height ->
                        if (rowHeightPx != height) rowHeightPx = height
                    },
                    onRemove = { component ->
                        val updated = displayed.filterNot { it == component }
                        localOrder = updated
                        onPinnedTargetsChange(group, updated)
                    },
                    onDragStart = { component ->
                        localOrder = displayed
                        draggingComponent = component
                        dragOffsetY = 0f
                    },
                    onDrag = { component, deltaY ->
                        if (rowHeightPx > 0f) {
                            dragOffsetY += deltaY
                            val move =
                                PinnedAppsDragOrder.move(
                                    localOrder ?: displayed,
                                    component,
                                    dragOffsetY,
                                    rowHeightPx,
                                )
                            dragOffsetY = move.offset
                            localOrder = move.order
                        }
                    },
                    onDragEnd = {
                        val order = localOrder
                        draggingComponent = null
                        dragOffsetY = 0f
                        if (order != null) {
                            if (order == pinned) {
                                localOrder = null
                            } else {
                                onPinnedTargetsChange(group, order)
                            }
                        }
                    },
                )
            }
        }
        // 勾选状态跟随 displayed，sheet 内增删即时可见
        val addedSet = remember(displayed) { displayed.toSet() }
        val candidates =
            remember(allEntries, pickerQuery) {
                PinnedAppsListRules.candidates(allEntries, pickerQuery, SelectableEntry::pkg, SelectableEntry::title)
            }
        val groups =
            remember(candidates, addedSet) {
                PinnedAppsListRules.groups(candidates, addedSet) { it.pinned }
                    .map { (group, entries) -> pinnedAppsGroupTitle(group) to entries }
            }
        val sheetTitle = stringResource(R.string.select_apps_action)
        PinnedAppsPickerSheet(
            show = pickerOpen,
            title = sheetTitle,
            onDismiss = { pickerOpen = false },
            query = pickerQuery,
            onQueryChange = { pickerQuery = it },
            allEntries = allEntries,
            candidates = candidates,
            groups = groups,
            addedSet = addedSet,
            otherSet = otherSet,
            group = group,
            displayed = displayed,
            enabled = enabled,
            sidebarCatalog = sidebarCatalog,
            onRefreshCatalog = onRefreshCatalog,
            onRefreshClones = onRefreshClones,
            onToggle = { app, added ->
                val updated =
                    if (added) {
                        displayed.filterNot { it == app.pinned }
                    } else {
                        (displayed + app.pinned)
                            .take(ModulePreferences.MAX_PINNED_APPS)
                    }
                localOrder = updated
                onPinnedTargetsChange(group, updated)
            },
        )
    }
}
