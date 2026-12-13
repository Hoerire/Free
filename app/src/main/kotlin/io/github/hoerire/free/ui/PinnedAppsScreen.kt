package io.github.hoerire.free.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.core.graphics.drawable.toBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.github.hoerire.free.R
import io.github.hoerire.free.apps.SelectableEntry
import io.github.hoerire.free.apps.SidebarCatalogState
import io.github.hoerire.free.apps.SidebarCatalogStatus
import io.github.hoerire.free.bubble.CloneApp
import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.config.PinnedTarget
import io.github.hoerire.free.config.PinnedTargetCodec
import io.github.hoerire.free.config.RadialGroup
import io.github.hoerire.free.config.RadialGroupSide
import io.github.hoerire.free.framework.FrameworkConnectionState
import io.github.hoerire.free.ui.component.BasicComponent
import io.github.hoerire.free.ui.component.FreeBottomSheet
import io.github.hoerire.free.ui.component.FreeTextField
import io.github.hoerire.free.ui.component.ListChoicePreference
import io.github.hoerire.free.ui.component.PreferenceIcon
import io.github.hoerire.free.ui.component.SettingsGroup
import io.github.hoerire.free.ui.theme.FreeUI
import io.github.hoerire.free.ui.component.FreeIcon
import io.github.hoerire.free.ui.component.FreeIcons
import io.github.hoerire.free.ui.component.FreeText

@Composable
internal fun PinnedAppsScreen(
    state: FrameworkConnectionState,
    apps: List<SelectableEntry>,
    sidebarCatalog: SidebarCatalogState,
    clones: List<CloneApp>,
    onRefreshCatalog: () -> Unit,
    onCancelCatalog: () -> Unit,
    onBack: () -> Unit,
    onPinnedTargetsChange: (RadialGroup, List<PinnedTarget>) -> Unit,
    onSecondaryGroupSideChange: (RadialGroupSide) -> Unit,
) {
    val refreshCatalog by rememberUpdatedState(onRefreshCatalog)
    val cancelCatalog by rememberUpdatedState(onCancelCatalog)
    LifecycleResumeEffect(state.canChangeSettings) {
        if (state.canChangeSettings) refreshCatalog()
        onPauseOrDispose { cancelCatalog() }
    }
    // 应用列表现在包含全部已安装应用（排除列表要按包名选到没有图标的组件），
    // 但菜单只能启动有启动入口的应用：这里把没有入口的条目挡在添加列表之外。
    val launchableApps =
        remember(apps) {
            apps.filter { entry ->
                val target = entry.pinned
                target !is PinnedTarget.App || target.className.isNotEmpty()
            }
        }
    val context = LocalContext.current
    val allEntries = remember(launchableApps, sidebarCatalog.entries, clones, context) {
        launchableApps + sidebarCatalog.entries + cloneEntries(context, clones)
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
            item(key = "radial_options") {
                SettingsGroup(modifier = Modifier.fillMaxWidth()) {
                    ListChoicePreference(
                        title = stringResource(R.string.radial_apps_group_title),
                        icon = { PreferenceIcon(FreeIcons.Widgets, state.settingsEditable) },
                        selected = group,
                        values = RadialGroup.entries,
                        valueText = { radialGroupLabel(it) },
                        onSelected = { next ->
                            // 切换分组等于换一份数据：清掉本地拖拽顺序，避免把上一组的顺序套过来。
                            if (next != group) {
                                group = next
                                localOrder = null
                            }
                        },
                        enabled = state.settingsEditable,
                    )
                    if (group == RadialGroup.Alternate) {
                        // 只有第二组需要「生效位置」：默认不启用，选了哪一侧就只替换那一侧。
                        ListChoicePreference(
                            title = stringResource(R.string.radial_secondary_side_title),
                            icon = { PreferenceIcon(FreeIcons.SwipeRight, state.settingsEditable) },
                            selected = state.settings.secondaryGroupSide,
                            values = RadialGroupSide.entries,
                            valueText = { radialGroupSideLabel(it) },
                            onSelected = onSecondaryGroupSideChange,
                            enabled = state.settingsEditable,
                            // 右侧值区已经显示当前状态，标题下不再重复一行。
                            showSummary = false,
                        )
                    }
                    BasicComponent(
                        title = stringResource(R.string.select_apps_action),
                        startAction = { PreferenceIcon(FreeIcons.Add, state.settingsEditable) },
                        onClick = {
                            pickerQuery = ""
                            pickerOpen = true
                        },
                        enabled = state.settingsEditable,
                    )
                }
            }
            item(key = "added_intro") {
                FreeText(
                    text =
                        stringResource(
                            R.string.added_apps_title,
                            displayed.size,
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
            item(key = "added") {
                SettingsGroup(modifier = Modifier.fillMaxWidth()) {
                    displayed.forEachIndexed { index, component ->
                        key(PinnedTargetCodec.encode(component)) {
                            AddedAppRow(
                                component = component,
                                app = appByComponent[component],
                                catalogLoading = sidebarCatalog.status == SidebarCatalogStatus.Loading,
                                index = index,
                                enabled = state.settingsEditable,
                                draggable = state.settingsEditable && displayed.size > 1,
                                dragging = draggingComponent == component,
                                dragOffsetY = dragOffsetY,
                                rowHeightPx = rowHeightPx,
                                onRowHeight = { height ->
                                    if (rowHeightPx != height) rowHeightPx = height
                                },
                                onRemove = {
                                    val updated = displayed.filterNot { it == component }
                                    localOrder = updated
                                    onPinnedTargetsChange(group, updated)
                                },
                                onDragStart = {
                                    localOrder = displayed
                                    draggingComponent = component
                                    dragOffsetY = 0f
                                },
                                onDrag = { deltaY ->
                                    if (rowHeightPx > 0f) {
                                        dragOffsetY += deltaY
                                        val order =
                                            (localOrder ?: displayed).toMutableList()
                                        var current = order.indexOf(component)
                                        while (current >= 0 &&
                                            dragOffsetY > rowHeightPx / 2 &&
                                            current < order.size - 1
                                        ) {
                                            order.add(current + 1, order.removeAt(current))
                                            dragOffsetY -= rowHeightPx
                                            current++
                                        }
                                        while (current >= 0 &&
                                            dragOffsetY < -rowHeightPx / 2 &&
                                            current > 0
                                        ) {
                                            order.add(current - 1, order.removeAt(current))
                                            dragOffsetY += rowHeightPx
                                            current--
                                        }
                                        localOrder = order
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
                    if (displayed.isEmpty()) {
                        BasicComponent(
                            title = stringResource(R.string.added_apps_empty),
                            summary = stringResource(R.string.added_apps_empty_summary),
                            enabled = false,
                        )
                    }
                }
            }
        }
        // 勾选状态跟随 displayed，sheet 内增删即时可见
        val addedSet = remember(displayed) { displayed.toSet() }
        val candidates =
            remember(allEntries, pickerQuery) {
                if (pickerQuery.isBlank()) {
                    allEntries
                } else {
                    allEntries.filter {
                        it.title.contains(pickerQuery, ignoreCase = true) ||
                            it.pkg.contains(pickerQuery, ignoreCase = true)
                    }
                }
            }
        val groups = remember(candidates, addedSet) {
            // 已选中的排在本组最前：弹层一打开就能看到自己选了哪些，不用往下翻。
            fun List<SelectableEntry>.selectedFirst(): List<SelectableEntry> =
                sortedBy { it.pinned !in addedSet }
            listOf(
                R.string.entry_group_tools to
                    candidates
                        .filter { (it.pinned as? PinnedTarget.Sidebar)?.kind == PinnedTarget.Kind.Tool }
                        .selectedFirst(),
                R.string.entry_group_shortcuts to
                    candidates
                        .filter {
                            val kind = (it.pinned as? PinnedTarget.Sidebar)?.kind
                            kind == PinnedTarget.Kind.Shortcut || kind == PinnedTarget.Kind.AppEntry
                        }
                        .selectedFirst(),
                R.string.entry_group_cloned_apps to
                    candidates
                        .filter { (it.pinned as? PinnedTarget.Sidebar)?.kind == PinnedTarget.Kind.CloneApp }
                        .selectedFirst(),
                // 只列可启动的应用：系统服务在豁免/黑名单里可选，但没有启动入口，不能进菜单。
                R.string.entry_group_apps to
                    candidates
                        .filter { (it.pinned as? PinnedTarget.App)?.className?.isNotEmpty() == true }
                        .selectedFirst(),
            ).filter { it.second.isNotEmpty() }
        }
        val sheetTitle = stringResource(R.string.select_apps_action)
        FreeBottomSheet(
            show = pickerOpen,
            title = sheetTitle,
            onDismissRequest = { pickerOpen = false },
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
                    value = pickerQuery,
                    onValueChange = { pickerQuery = it },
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
                            onClick = onRefreshCatalog,
                            // 读取中也允许点：卡住时这是唯一的自救入口，点了就重新发起一轮。
                            enabled = state.settingsEditable,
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
                            // 同一个应用/工具只能属于一组：另一组已有的条目在这里直接拦住。
                            val conflict = !added && app.pinned in otherSet
                            BasicComponent(
                                title = app.title,
                                summary =
                                    if (conflict) {
                                        stringResource(
                                            R.string.pinned_in_other_group,
                                            radialGroupLabel(group.opposite),
                                        )
                                    } else {
                                        app.pkg
                                    },
                                startAction = { AppIcon(app) },
                                endActions =
                                    if (added) {
                                        {
                                            FreeIcon(
                                                spec = FreeIcons.Check,
                                                contentDescription = null,
                                                modifier = Modifier.size(20.dp),
                                                tint = FreeUI.colors.primary,
                                            )
                                        }
                                    } else {
                                        null
                                    },
                                onClick = {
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
                                enabled =
                                    state.settingsEditable &&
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
}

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
                                .clip(RoundedCornerShape(12.dp))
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
                Box(
                    modifier =
                        Modifier
                            .size(26.dp)
                            .clip(RoundedCornerShape(13.dp))
                            .background(FreeUI.colors.error)
                            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, enabled = enabled, onClick = onRemove),
                    contentAlignment = Alignment.Center,
                ) {
                    FreeIcon(
                        spec = FreeIcons.Remove,
                        contentDescription =
                            stringResource(
                                R.string.remove_named_app_action,
                                app?.title ?: component.displayIdentity(),
                            ),
                        modifier = Modifier.size(16.dp),
                        tint = Color.White,
                    )
                }
            },
            enabled = enabled,
        )
    }
}

@Composable
private fun AppIcon(app: SelectableEntry) {
    Box(modifier = Modifier.size(44.dp)) {
        Image(
            bitmap = app.glyph.asImageBitmap(),
            contentDescription = null,
            modifier = Modifier.matchParentSize().clip(RoundedCornerShape(12.dp)),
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

private fun PinnedTarget.displayIdentity(): String = when (this) {
    is PinnedTarget.App -> packageName
    is PinnedTarget.Sidebar -> alias
}

/** 分组在界面上的名字；两处（编辑页与左右侧选择）共用同一套文案。 */
@Composable
internal fun radialGroupLabel(group: RadialGroup): String =
    stringResource(
        when (group) {
            RadialGroup.Primary -> R.string.radial_group_default
            RadialGroup.Alternate -> R.string.radial_group_second
        },
    )

/** 第二组生效位置在界面上的名字。 */
@Composable
internal fun radialGroupSideLabel(side: RadialGroupSide): String =
    stringResource(
        when (side) {
            RadialGroupSide.Disabled -> R.string.radial_group_side_disabled
            RadialGroupSide.Left -> R.string.radial_side_left
            RadialGroupSide.Right -> R.string.radial_side_right
        },
    )

/**
 * 应用分身条目。
 *
 * 模块进程没有 `INTERACT_ACROSS_USERS`，自己枚举不到其他用户；这里直接用气泡通知已在用的
 * 分身目录（SystemUI 侧扫描后广播过来），不新增任何通道。
 *
 * 别名固定为 `包名#用户id`：两侧（App 与 system_server）都必须算出同一个值，
 * 否则固定项在菜单里匹配不上。启动 Activity 由 system_server 侧按目标用户现查，
 * 不写进别名——同一个包在不同用户下解析到的入口可能不同。
 */
private fun cloneEntries(context: android.content.Context, clones: List<CloneApp>): List<SelectableEntry> {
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
