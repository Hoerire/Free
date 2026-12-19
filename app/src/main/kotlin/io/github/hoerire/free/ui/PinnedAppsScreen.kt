package io.github.hoerire.free.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import io.github.hoerire.free.R
import io.github.hoerire.free.apps.SelectableEntry
import io.github.hoerire.free.apps.SidebarCatalogState
import io.github.hoerire.free.apps.SidebarCatalogStatus
import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.config.PinnedTarget
import io.github.hoerire.free.config.PinnedTargetCodec
import io.github.hoerire.free.theme.AppEntryIconShape
import io.github.hoerire.free.theme.FreeText
import io.github.hoerire.free.theme.FreeUI
import io.github.hoerire.free.ui.component.AppEntryRemoveButton
import io.github.hoerire.free.ui.component.BasicComponent
import io.github.hoerire.free.ui.component.SettingsGroup
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap
import io.github.hoerire.free.bubble.CloneApp
import io.github.hoerire.free.config.RadialGroup
import io.github.hoerire.free.config.RadialGroupSide
import io.github.hoerire.free.ui.component.FreeIcons
import io.github.hoerire.free.ui.component.ListChoicePreference
import io.github.hoerire.free.ui.component.PreferenceIcon
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import io.github.hoerire.free.logic.PinnedAppsGroup
import io.github.hoerire.free.theme.FreeIcon
import io.github.hoerire.free.ui.component.AppEntryRow
import io.github.hoerire.free.ui.component.FreeBottomSheet
import io.github.hoerire.free.ui.component.FreeTextField
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.github.hoerire.free.framework.FrameworkConnectionState
import io.github.hoerire.free.logic.PinnedAppsDragOrder
import io.github.hoerire.free.logic.PinnedAppsListRules

/** 「已添加」标题：显示当前分组的条目数与上限，条目数取当前显示的顺序。 */
@Composable
internal fun PinnedAppsAddedHeading(count: Int) {
    FreeText(
        text =
            stringResource(
                R.string.added_apps_title,
                count,
                ModulePreferences.MAX_PINNED_APPS,
            ),
        modifier =
            Modifier
                .padding(start = 16.dp, bottom = 8.dp)
                .semantics { heading() },
        color = FreeUI.colors.labelSecondary,
        style = FreeUI.textStyles.bodyS,
    )
}

/**
 * 「已添加」列表：按顺序逐行显示当前分组的固定项，没有条目时显示空态说明。
 *
 * 换位与移除改写的是页面持有的顺序，本组只把每一行的事件连同该行的条目上报给页面。
 */
@Composable
internal fun PinnedAppsAddedGroup(
    displayed: List<PinnedTarget>,
    appByComponent: Map<PinnedTarget, SelectableEntry>,
    sidebarCatalog: SidebarCatalogState,
    enabled: Boolean,
    draggingComponent: PinnedTarget?,
    dragOffsetY: Float,
    rowHeightPx: Float,
    onRowHeight: (Float) -> Unit,
    onRemove: (PinnedTarget) -> Unit,
    onDragStart: (PinnedTarget) -> Unit,
    onDrag: (PinnedTarget, Float) -> Unit,
    onDragEnd: () -> Unit,
) {
    SettingsGroup(modifier = Modifier.fillMaxWidth()) {
        displayed.forEachIndexed { index, component ->
            key(PinnedTargetCodec.encode(component)) {
                AddedAppRow(
                    component = component,
                    app = appByComponent[component],
                    catalogLoading = sidebarCatalog.status == SidebarCatalogStatus.Loading,
                    index = index,
                    enabled = enabled,
                    draggable = enabled && displayed.size > 1,
                    dragging = draggingComponent == component,
                    dragOffsetY = dragOffsetY,
                    rowHeightPx = rowHeightPx,
                    onRowHeight = onRowHeight,
                    onRemove = { onRemove(component) },
                    onDragStart = { onDragStart(component) },
                    onDrag = { deltaY -> onDrag(component, deltaY) },
                    onDragEnd = onDragEnd,
                )
            }
        }
        if (displayed.isEmpty()) {
            BasicComponent(
                title = stringResource(R.string.added_apps_empty),
                summary = stringResource(R.string.added_apps_empty_summary),
                enabled = false,
            )
        }
    }
}

/** 「已添加」列表中的一行：长按拖动换位，尾部为移除按钮；条目在目录里找不到时以身份代替名称。 */
@Composable
private fun AddedAppRow(
    component: PinnedTarget,
    app: SelectableEntry?,
    catalogLoading: Boolean,
    index: Int,
    enabled: Boolean,
    draggable: Boolean,
    dragging: Boolean,
    dragOffsetY: Float,
    rowHeightPx: Float,
    onRowHeight: (Float) -> Unit,
    onRemove: () -> Unit,
    onDragStart: () -> Unit,
    onDrag: (Float) -> Unit,
    onDragEnd: () -> Unit,
) {
    // 被拖行换位时，其余行先从旧视觉位置吸附再弹簧归位，形成实时让位动画
    val offsetAnim = remember { Animatable(0f) }
    var restIndex by remember { mutableIntStateOf(index) }
    LaunchedEffect(index, dragging) {
        if (dragging || index == restIndex) {
            restIndex = index
        } else {
            offsetAnim.snapTo(offsetAnim.value + (restIndex - index) * rowHeightPx)
            restIndex = index
            offsetAnim.animateTo(0f, spring(stiffness = Spring.StiffnessMedium))
        }
    }
    val currentOnDragStart by rememberUpdatedState(onDragStart)
    val currentOnDrag by rememberUpdatedState(onDrag)
    val currentOnDragEnd by rememberUpdatedState(onDragEnd)
    val dragModifier =
        if (draggable) {
            Modifier.pointerInput(Unit) {
                detectDragGesturesAfterLongPress(
                    onDragStart = { currentOnDragStart() },
                    onDragCancel = { currentOnDragEnd() },
                    onDragEnd = { currentOnDragEnd() },
                    onDrag = { change, amount ->
                        change.consume()
                        currentOnDrag(amount.y)
                    },
                )
            }
        } else {
            Modifier
        }
    Box(
        modifier =
            Modifier
                .fillMaxWidth()
                .onSizeChanged { size -> onRowHeight(size.height.toFloat()) }
                .graphicsLayer { translationY = if (dragging) dragOffsetY else offsetAnim.value }
                .zIndex(if (dragging) 1f else 0f)
                .then(dragModifier),
    ) {
        BasicComponent(
            title = app?.title ?: component.displayIdentity(),
            summary = when {
                app != null -> null
                catalogLoading -> stringResource(R.string.sidebar_catalog_loading)
                else -> stringResource(R.string.pinned_app_missing)
            },
            startAction = {
                if (app != null) {
                    AppIcon(app)
                } else {
                    Box(
                        modifier =
                            Modifier
                                .size(44.dp)
                                .clip(AppEntryIconShape)
                                .background(FreeUI.colors.backgroundElevated),
                        contentAlignment = Alignment.Center,
                    ) {
                        FreeText(
                            text = "?",
                            color = FreeUI.colors.labelSecondary,
                            style = FreeUI.textStyles.bodyM,
                        )
                    }
                }
            },
            endActions = {
                AppEntryRemoveButton(
                    contentDescription =
                        stringResource(
                            R.string.remove_named_app_action,
                            app?.title ?: component.displayIdentity(),
                        ),
                    enabled = enabled,
                    onClick = onRemove,
                )
            },
            enabled = enabled,
        )
    }
}

/** 条目在目录里找不到时用于显示的身份：应用显示包名，侧边栏的工具、快捷入口与分身应用显示别名。 */
private fun PinnedTarget.displayIdentity(): String = when (this) {
    is PinnedTarget.App -> packageName
    is PinnedTarget.Sidebar -> alias
}

/**
 * 「底角应用」页的条目图标：已添加列表的行与「添加应用」弹层共用同一外观。
 *
 * 图标裁成统一轮廓；角标（例如分身应用的标识）画在一层等大的透明叠图上，不随轮廓裁切，
 * 否则位于边缘的角标会被切掉一部分。
 */
@Composable
internal fun AppIcon(app: SelectableEntry) {
    Box(modifier = Modifier.size(44.dp)) {
        Image(
            bitmap = app.glyph.asImageBitmap(),
            contentDescription = null,
            modifier = Modifier.matchParentSize().clip(AppEntryIconShape),
        )
        app.overlay?.let { badge ->
            Image(
                bitmap = badge.asImageBitmap(),
                contentDescription = null,
                modifier = Modifier.matchParentSize(),
            )
        }
    }
}

/**
 * 「添加应用」弹层里的分身应用条目。
 *
 * 模块进程没有 `INTERACT_ACROSS_USERS`，自己枚举不到其他用户，因此直接使用气泡通知已在用的
 * 分身目录（SystemUI 侧扫描后广播过来），不新增任何通道。
 *
 * 别名固定为 `包名#用户id`：应用侧与 system_server 侧必须算出同一个值，否则固定项在菜单里匹配不上。
 * 启动 Activity 由 system_server 侧按目标用户现查，不写进别名：同一个包在不同用户下解析到的入口可能不同。
 */
internal fun cloneEntries(context: android.content.Context, clones: List<CloneApp>): List<SelectableEntry> {
    if (clones.isEmpty()) return emptyList()
    val size = io.github.hoerire.free.platform.coloros.SidebarEntryProtocol.ICON_SIZE
    return clones.map { clone ->
        SelectableEntry(
            pinned = PinnedTarget.Sidebar(
                PinnedTarget.Kind.CloneApp,
                clone.packageName + "#" + clone.userId,
                clone.userId,
            ),
            title = clone.label.take(160),
            pkg = clone.packageName.take(256),
            glyph = clone.icon ?: runCatching {
                context.packageManager.getApplicationIcon(clone.packageName).toBitmap(size, size)
            }.getOrElse { context.packageManager.defaultActivityIcon.toBitmap(size, size) },
            overlay = io.github.hoerire.free.apps.CloneBadges.of(context, clone.userId),
        )
    }
}

/** 页首说明：默认组与第二组各用一段文案，随当前编辑的分组切换。 */
@Composable
internal fun PinnedAppsIntro(group: RadialGroup) {
    FreeText(
        text =
            stringResource(
                if (group == RadialGroup.Alternate) {
                    R.string.radial_apps_alt_subtitle
                } else {
                    R.string.radial_apps_screen_subtitle
                },
            ),
        modifier = Modifier.padding(start = 32.dp, end = 16.dp, top = 2.dp, bottom = 2.dp),
        style = FreeUI.textStyles.bodyS,
        color = FreeUI.colors.labelSecondary,
    )
}

/**
 * 页面顶部的选项组：「编辑分组」、第二组专有的「生效位置」，以及打开「添加应用」弹层的入口。
 *
 * 切换分组时清理本地顺序、打开弹层前清空关键字都涉及页面持有的状态，本组只上报选择与点击。
 */
@Composable
internal fun PinnedAppsOptionsGroup(
    group: RadialGroup,
    enabled: Boolean,
    secondarySide: RadialGroupSide,
    onGroupSelected: (RadialGroup) -> Unit,
    onSideSelected: (RadialGroupSide) -> Unit,
    onAdd: () -> Unit,
) {
    SettingsGroup(modifier = Modifier.fillMaxWidth()) {
        ListChoicePreference(
            title = stringResource(R.string.radial_apps_group_title),
            icon = { PreferenceIcon(FreeIcons.Widgets, enabled) },
            selected = group,
            values = RadialGroup.entries,
            valueText = { radialGroupLabel(it) },
            onSelected = onGroupSelected,
            enabled = enabled,
        )
        if (group == RadialGroup.Alternate) {
            // 只有第二组需要「生效位置」：默认不启用，选了哪一侧就只替换那一侧。
            ListChoicePreference(
                title = stringResource(R.string.radial_secondary_side_title),
                icon = { PreferenceIcon(FreeIcons.SwipeRight, enabled) },
                selected = secondarySide,
                values = RadialGroupSide.entries,
                valueText = { radialGroupSideLabel(it) },
                onSelected = onSideSelected,
                enabled = enabled,
                // 右侧值区已经显示当前状态，标题下不再重复一行。
                showSummary = false,
            )
        }
        BasicComponent(
            title = stringResource(R.string.select_apps_action),
            startAction = { PreferenceIcon(FreeIcons.Add, enabled) },
            onClick = onAdd,
            enabled = enabled,
        )
    }
}

/**
 * 分组名称的唯一文案出口。
 *
 * 「编辑分组」的取值与「添加应用」弹层里提示条目已在另一组的文案共用同一份资源，
 * 分开书写会使两处对同一个分组的称呼不一致。
 */
@Composable
internal fun radialGroupLabel(group: RadialGroup): String =
    stringResource(
        when (group) {
            RadialGroup.Primary -> R.string.radial_group_default
            RadialGroup.Alternate -> R.string.radial_group_second
        },
    )

/** 「生效位置」各取值（禁用、左侧、右侧）在界面上的名称。 */
@Composable
internal fun radialGroupSideLabel(side: RadialGroupSide): String =
    stringResource(
        when (side) {
            RadialGroupSide.Disabled -> R.string.radial_group_side_disabled
            RadialGroupSide.Left -> R.string.radial_side_left
            RadialGroupSide.Right -> R.string.radial_side_right
        },
    )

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

/*
 * 「底角应用」页的页面骨架与状态编排。
 *
 * 本文件包含页首说明、选项组、「已添加」列表与可拖动行、添加应用弹层、条目图标与分身应用条目。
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
