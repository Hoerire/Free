package io.github.hoerire.free.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.hoerire.free.R
import io.github.hoerire.free.apps.SelectableEntry
import io.github.hoerire.free.bubble.CloneApp
import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.framework.FrameworkConnectionState
import io.github.hoerire.free.logic.BubbleScreenListRules
import io.github.hoerire.free.theme.FreeText
import io.github.hoerire.free.theme.FreeUI
import androidx.compose.foundation.layout.fillMaxWidth
import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.ui.component.FreeIcons
import io.github.hoerire.free.ui.component.PreferenceIcon
import io.github.hoerire.free.ui.component.SettingsGroup
import io.github.hoerire.free.ui.component.SwitchPreference
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import io.github.hoerire.free.theme.AppEntryIconShape
import io.github.hoerire.free.ui.component.AppEntryRemoveButton
import io.github.hoerire.free.ui.component.BasicComponent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import io.github.hoerire.free.theme.FreeIcon
import io.github.hoerire.free.ui.component.AppEntryRow
import io.github.hoerire.free.ui.component.FreeBottomSheet
import io.github.hoerire.free.ui.component.FreeTextField

/*
 * 「灵动通知」页下五个二级页的页面骨架：应用范围、气泡外观、气泡停留、内容浮层、即时建议。
 *
 * 本文件包含各分组骨架、分组内容与「添加应用」弹层。
 *
 * 列表条目的键与顺序留在骨架里，分组内部增删设置行时不触及页面状态。
 */

/** 气泡设置的写入口：页面只描述下一份快照。 */
internal typealias BubbleSettingsTransform = (ModuleSettingsSnapshot) -> ModuleSettingsSnapshot

@Composable
internal fun BubbleAppsPage(
    state: FrameworkConnectionState,
    apps: List<SelectableEntry>,
    clones: List<CloneApp>,
    onBack: () -> Unit,
    onAdd: () -> Unit,
    onRefreshClones: () -> Unit,
    onSettingsChange: (transform: BubbleSettingsTransform) -> Unit,
) {
    val settings = state.settings
    // 「应用范围」不受「接管横幅」总闸约束：关掉接管横幅时仍可维护名单（名单只决定哪些应用的通知以气泡呈现，来电通知与即时建议独立）。
    val bubbleEditable = state.settingsEditable && settings.enabled
    val appByPackage = remember(apps) { apps.associateBy(SelectableEntry::pkg) }
    val cloneByKey = remember(clones) { clones.associateBy(CloneApp::key) }
    val cloneIndexByKey =
        remember(clones) {
            BubbleScreenListRules.cloneIndexByKey(
                clones,
                CloneApp::packageName,
                CloneApp::userId,
                CloneApp::key,
            )
        }
    LaunchedEffect(Unit) { onRefreshClones() }
    // 主应用与分身合成一组：数据仍分两个键，界面上按「主应用在前、分身在后」排列，
    // 分身行带角标区分。新增应用只在页尾增长，不会挤走上方开关。
    val total = settings.bubbleWhitelist.size + settings.bubbleCloneWhitelist.size
    SettingsPage(title = stringResource(R.string.bubble_group_apps), onBack = onBack) {
        item(key = "skip_intro") {
            FreeText(
                text = stringResource(R.string.bubble_skip_title),
                modifier =
                    Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp)
                        .semantics { heading() },
                color = FreeUI.colors.labelSecondary,
                style = FreeUI.textStyles.bodyS,
            )
        }
        item(key = "skip") {
            BubbleScreenSkipGroup(
                state = state,
                bubbleEditable = bubbleEditable,
                onSettingsChange = onSettingsChange,
            )
        }
        item(key = "apps_intro") {
            FreeText(
                text =
                    if (settings.bubbleCloneWhitelist.isEmpty()) {
                        stringResource(R.string.bubble_apps_title, total)
                    } else {
                        stringResource(
                            R.string.bubble_apps_count_with_clones,
                            total,
                            settings.bubbleCloneWhitelist.size,
                        )
                    },
                modifier =
                    Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp)
                        .semantics { heading() },
                color = FreeUI.colors.labelSecondary,
                style = FreeUI.textStyles.bodyS,
            )
        }
        item(key = "apps") {
            BubbleScreenAppsGroup(
                state = state,
                appByPackage = appByPackage,
                cloneByKey = cloneByKey,
                cloneIndexByKey = cloneIndexByKey,
                clones = clones,
                total = total,
                bubbleEditable = bubbleEditable,
                onAdd = onAdd,
                onSettingsChange = onSettingsChange,
            )
        }
    }
}

@Composable
internal fun BubbleAppearancePage(
    state: FrameworkConnectionState,
    onBack: () -> Unit,
    onSettingsChange: (transform: BubbleSettingsTransform) -> Unit,
) {
    val settings = state.settings
    // 可编辑性只跟模块总开关：「接管横幅」只是气泡通知的总闸（只约束白名单通知，来电通知与即时建议独立），关掉不是让这些设置失效。
    val bubbleEditable = state.settingsEditable && settings.enabled
    SettingsPage(title = stringResource(R.string.bubble_group_appearance), onBack = onBack) {
        item(key = "appearance") {
            BubbleScreenAppearanceGroup(
                state = state,
                bubbleEditable = bubbleEditable,
                onSettingsChange = onSettingsChange,
            )
        }
    }
}

@Composable
internal fun BubbleTimingPage(
    state: FrameworkConnectionState,
    onBack: () -> Unit,
    onSettingsChange: (transform: BubbleSettingsTransform) -> Unit,
) {
    val settings = state.settings
    // 可编辑性只跟模块总开关：「接管横幅」只是气泡通知的总闸（只约束白名单通知，来电通知与即时建议独立），关掉不是让这些设置失效。
    val bubbleEditable = state.settingsEditable && settings.enabled
    // 停留时长在「只通知」模式下同样生效：该模式到点必定消失，时长是唯一的消失时机控制项。
    val timeoutEditable =
        bubbleEditable && (settings.bubbleAutoDismiss || settings.bubbleNoticeOnly)
    // 变暗留置与贴边收起只在「到点自动收起」且未开启只通知时可配。
    val endOfStayEditable =
        bubbleEditable && settings.bubbleAutoDismiss && !settings.bubbleNoticeOnly
    SettingsPage(title = stringResource(R.string.bubble_group_timing), onBack = onBack) {
        item(key = "timing") {
            BubbleScreenTimingGroup(
                state = state,
                bubbleEditable = bubbleEditable,
                timeoutEditable = timeoutEditable,
                endOfStayEditable = endOfStayEditable,
                onSettingsChange = onSettingsChange,
            )
        }
    }
}

@Composable
internal fun BubblePreviewPage(
    state: FrameworkConnectionState,
    onBack: () -> Unit,
    onSettingsChange: (transform: BubbleSettingsTransform) -> Unit,
) {
    val settings = state.settings
    // 可编辑性只跟模块总开关：「接管横幅」只是气泡通知的总闸（只约束白名单通知，来电通知与即时建议独立），关掉不是让这些设置失效。
    val bubbleEditable = state.settingsEditable && settings.enabled
    SettingsPage(title = stringResource(R.string.bubble_group_preview), onBack = onBack) {
        item(key = "preview") {
            BubbleScreenPreviewGroup(
                state = state,
                bubbleEditable = bubbleEditable,
                onSettingsChange = onSettingsChange,
            )
        }
    }
}

@Composable
internal fun BubbleSuggestionsPage(
    state: FrameworkConnectionState,
    onBack: () -> Unit,
    onSettingsChange: (transform: BubbleSettingsTransform) -> Unit,
) {
    val settings = state.settings
    // 即时建议与气泡通知独立：关掉「接管横幅」（气泡通知总闸）后仍可在此处修改建议配置。
    val suggestionEditable = state.settingsEditable && settings.enabled
    SettingsPage(title = stringResource(R.string.bubble_group_suggestions), onBack = onBack) {
        item(key = "suggestions") {
            BubbleScreenSuggestionsGroup(
                state = state,
                suggestionEditable = suggestionEditable,
                onSettingsChange = onSettingsChange,
            )
        }
    }
}

/** 「气泡外观」分组：气泡大小、图标大小、角标大小与循环动效。 */
@Composable
internal fun BubbleScreenAppearanceGroup(
    state: FrameworkConnectionState,
    bubbleEditable: Boolean,
    onSettingsChange: (transform: BubbleSettingsTransform) -> Unit,
) {
    val settings = state.settings
    SettingsGroup(modifier = Modifier.fillMaxWidth()) {
        RemoteDpSliderPreference(
            icon = FreeIcons.Layers,
            confirmedValue = settings.bubbleSizePercent,
            isUpdating = state.isUpdating,
            enabled = bubbleEditable,
            title = stringResource(R.string.bubble_size_title),
            summary = stringResource(R.string.bubble_size_summary),
            minDp = ModulePreferences.MIN_BUBBLE_SIZE_PERCENT,
            maxDp = ModulePreferences.MAX_BUBBLE_SIZE_PERCENT,
            coerceDp = ModulePreferences::coerceBubbleSizePercent,
            onPreviewChange = {},
            onCommit = { value ->
                onSettingsChange {
                    it.copy(
                        bubbleSizePercent =
                            ModulePreferences.coerceBubbleSizePercent(value),
                    )
                }
            },
            showDpUnit = false,
        )
        RemoteDpSliderPreference(
            icon = FreeIcons.Notifications,
            confirmedValue = settings.bubbleIconPercent,
            isUpdating = state.isUpdating,
            enabled = bubbleEditable,
            title = stringResource(R.string.bubble_icon_title),
            summary = stringResource(R.string.bubble_icon_summary),
            minDp = ModulePreferences.MIN_BUBBLE_ICON_PERCENT,
            maxDp = ModulePreferences.MAX_BUBBLE_ICON_PERCENT,
            coerceDp = ModulePreferences::coerceBubbleIconPercent,
            onPreviewChange = {},
            onCommit = { value ->
                onSettingsChange {
                    it.copy(
                        bubbleIconPercent =
                            ModulePreferences.coerceBubbleIconPercent(value),
                    )
                }
            },
            showDpUnit = false,
        )
        RemoteDpSliderPreference(
            icon = FreeIcons.ContentCopy,
            confirmedValue = settings.bubbleBadgePercent,
            isUpdating = state.isUpdating,
            enabled = bubbleEditable,
            title = stringResource(R.string.bubble_badge_title),
            summary = stringResource(R.string.bubble_badge_summary),
            minDp = ModulePreferences.MIN_BUBBLE_BADGE_PERCENT,
            maxDp = ModulePreferences.MAX_BUBBLE_BADGE_PERCENT,
            coerceDp = ModulePreferences::coerceBubbleBadgePercent,
            onPreviewChange = {},
            onCommit = { value ->
                onSettingsChange {
                    it.copy(
                        bubbleBadgePercent =
                            ModulePreferences.coerceBubbleBadgePercent(value),
                    )
                }
            },
            showDpUnit = false,
        )
        SwitchPreference(
            checked = settings.bubbleMotionContinuous,
            onCheckedChange = { value ->
                onSettingsChange { it.copy(bubbleMotionContinuous = value) }
            },
            title = stringResource(R.string.bubble_motion_title),
            summary = stringResource(R.string.bubble_motion_summary),
            enabled = bubbleEditable,
            startAction = { PreferenceIcon(FreeIcons.Tune, bubbleEditable) },
        )
    }
}

/** 「应用范围」页的「免打扰」分组：当前应用、游戏免扰、锁屏息屏三项开关。 */
@Composable
internal fun BubbleScreenSkipGroup(
    state: FrameworkConnectionState,
    bubbleEditable: Boolean,
    onSettingsChange: (transform: BubbleSettingsTransform) -> Unit,
) {
    val settings = state.settings
    SettingsGroup(modifier = Modifier.fillMaxWidth()) {
        SwitchPreference(
            checked = settings.bubbleSkipForeground,
            onCheckedChange = { value ->
                onSettingsChange { it.copy(bubbleSkipForeground = value) }
            },
            title = stringResource(R.string.bubble_skip_foreground_title),
            summary = stringResource(R.string.bubble_skip_foreground_summary),
            enabled = bubbleEditable,
            startAction = { PreferenceIcon(FreeIcons.DoNotDisturbOn, bubbleEditable) },
        )
        SwitchPreference(
            checked = settings.bubbleSkipGame,
            onCheckedChange = { value ->
                onSettingsChange { it.copy(bubbleSkipGame = value) }
            },
            title = stringResource(R.string.bubble_skip_game_title),
            summary = stringResource(R.string.bubble_skip_game_summary),
            enabled = bubbleEditable,
            startAction = { PreferenceIcon(FreeIcons.SportsEsports, bubbleEditable) },
        )
        SwitchPreference(
            checked = settings.bubbleSkipLocked,
            onCheckedChange = { value ->
                onSettingsChange { it.copy(bubbleSkipLocked = value) }
            },
            title = stringResource(R.string.bubble_skip_locked_title),
            summary = stringResource(R.string.bubble_skip_locked_summary),
            enabled = bubbleEditable,
            startAction = { PreferenceIcon(FreeIcons.Lock, bubbleEditable) },
        )
    }
}

/** 「应用范围」页的应用名单分组：「添加应用」、主应用名单、分身名单与空态。 */
@Composable
internal fun BubbleScreenAppsGroup(
    state: FrameworkConnectionState,
    appByPackage: Map<String, SelectableEntry>,
    cloneByKey: Map<String, CloneApp>,
    cloneIndexByKey: Map<String, Int>,
    clones: List<CloneApp>,
    total: Int,
    bubbleEditable: Boolean,
    onAdd: () -> Unit,
    onSettingsChange: (transform: BubbleSettingsTransform) -> Unit,
) {
    val settings = state.settings
    SettingsGroup(modifier = Modifier.fillMaxWidth()) {
        // 「添加应用」固定排在最上面：名单再长也不必滚到底部查找。
        BasicComponent(
            title = stringResource(R.string.bubble_add_app),
            summary =
                if (clones.isEmpty()) {
                    null
                } else {
                    stringResource(R.string.bubble_clones_available, clones.size)
                },
            startAction = { PreferenceIcon(FreeIcons.Add, bubbleEditable) },
            onClick = onAdd,
            enabled = bubbleEditable,
        )
        settings.bubbleWhitelist.forEach { packageName ->
            val app = appByPackage[packageName]
            BubbleAddedRow(
                title = app?.title ?: packageName,
                summary = packageName,
                icon = app?.glyph,
                cloneNumber = 0,
                enabled = bubbleEditable,
                onRemove = {
                    // 名单按 transform 内的最新快照计算：组合期捕获的旧名单在快速连续移除时会丢更新。
                    onSettingsChange {
                        it.copy(bubbleWhitelist = it.bubbleWhitelist - packageName)
                    }
                },
            )
        }
        settings.bubbleCloneWhitelist.forEach { key ->
            val clone = cloneByKey[key]
            BubbleAddedRow(
                title =
                    clone?.label?.let { label ->
                        stringResource(
                            R.string.bubble_clone_label,
                            label,
                            cloneIndexByKey[key] ?: 1,
                        )
                    } ?: key,
                summary = key,
                icon = clone?.icon,
                cloneNumber = cloneIndexByKey[key] ?: 0,
                enabled = bubbleEditable,
                onRemove = {
                    onSettingsChange {
                        it.copy(
                            bubbleCloneWhitelist = it.bubbleCloneWhitelist - key,
                        )
                    }
                },
            )
        }
        if (total == 0) {
            BasicComponent(
                title = stringResource(R.string.bubble_apps_empty),
                summary = stringResource(R.string.bubble_apps_empty_summary),
                enabled = false,
            )
        }
    }
}

/** 应用名单中的一行：图标、名称与包名，行尾是移除按钮；主应用与分身共用。 */
@Composable
internal fun BubbleAddedRow(
    title: String,
    summary: String,
    icon: android.graphics.Bitmap?,
    cloneNumber: Int,
    enabled: Boolean,
    onRemove: () -> Unit,
) {
    BasicComponent(
        title = title,
        summary = summary,
        startAction = { BubbleAppIcon(icon = icon, cloneNumber = cloneNumber) },
        endActions = {
            AppEntryRemoveButton(
                contentDescription = stringResource(R.string.bubble_remove_named, title),
                enabled = enabled,
                onClick = onRemove,
            )
        },
        enabled = enabled,
    )
}

/** 应用图标：取不到图标时显示占位符；序号大于 0 时在右下角叠加分身序号角标。 */
@Composable
internal fun BubbleAppIcon(icon: android.graphics.Bitmap?, cloneNumber: Int) {
    Box(modifier = Modifier.size(44.dp)) {
        if (icon != null) {
            Image(
                bitmap = icon.asImageBitmap(),
                contentDescription = null,
                modifier = Modifier.matchParentSize().clip(AppEntryIconShape),
            )
        } else {
            Box(
                modifier =
                    Modifier
                        .matchParentSize()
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
        if (cloneNumber > 0) {
            Box(
                modifier =
                    Modifier
                        .align(Alignment.BottomEnd)
                        .size(18.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(FreeUI.colors.primary),
                contentAlignment = Alignment.Center,
            ) {
                FreeText(
                    text = cloneNumber.toString(),
                    color = FreeUI.colors.onPrimary,
                    style = FreeUI.textStyles.bodyS,
                )
            }
        }
    }
}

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

/**
 * 「内容浮层」入口的说明文字：报「贴边时是否弹出内容卡」与「停留方式」。
 * 入口排在「灵动通知」页而不在「内容浮层」页内，因此对本包可见。
 */
@Composable
internal fun previewSummary(settings: ModuleSettingsSnapshot): String {
    if (!settings.bubblePreviewEnabled) return stringResource(R.string.bubble_preview_summary_off)
    val edge =
        stringResource(
            if (settings.bubblePreviewEdgeOnly) {
                R.string.bubble_preview_edge_on
            } else {
                R.string.bubble_preview_edge_off
            },
        )
    return stringResource(
        R.string.bubble_preview_summary_on,
        edge,
        stringResource(R.string.bubble_preview_fixed_dwell),
    )
}

/** 「内容浮层」分组：自动展开、贴边浮层与不透明度。 */
@Composable
internal fun BubbleScreenPreviewGroup(
    state: FrameworkConnectionState,
    bubbleEditable: Boolean,
    onSettingsChange: (transform: BubbleSettingsTransform) -> Unit,
) {
    val settings = state.settings
    SettingsGroup(modifier = Modifier.fillMaxWidth()) {
        SwitchPreference(
            checked = settings.bubblePreviewEnabled,
            onCheckedChange = { value ->
                onSettingsChange { it.copy(bubblePreviewEnabled = value) }
            },
            title = stringResource(R.string.bubble_preview_enabled_title),
            summary = stringResource(R.string.bubble_preview_enabled_summary),
            enabled = bubbleEditable,
            startAction = { PreferenceIcon(FreeIcons.Layers, bubbleEditable) },
        )
        SwitchPreference(
            checked = settings.bubblePreviewEdgeOnly,
            onCheckedChange = { value ->
                onSettingsChange { it.copy(bubblePreviewEdgeOnly = value) }
            },
            title = stringResource(R.string.bubble_edge_only_title),
            summary = stringResource(R.string.bubble_edge_only_summary),
            enabled = bubbleEditable && settings.bubblePreviewEnabled,
            startAction = { PreferenceIcon(FreeIcons.Notifications, bubbleEditable) },
        )
        RemoteDpSliderPreference(
            icon = FreeIcons.Layers,
            confirmedValue = settings.bubblePreviewAlpha,
            isUpdating = state.isUpdating,
            enabled = bubbleEditable && settings.bubblePreviewEnabled,
            title = stringResource(R.string.bubble_preview_alpha_title),
            summary = stringResource(R.string.bubble_preview_alpha_summary),
            minDp = ModulePreferences.MIN_BUBBLE_PREVIEW_ALPHA,
            maxDp = ModulePreferences.MAX_BUBBLE_PREVIEW_ALPHA,
            coerceDp = ModulePreferences::coerceBubblePreviewAlpha,
            onPreviewChange = {},
            onCommit = { value ->
                onSettingsChange {
                    it.copy(
                        bubblePreviewAlpha =
                            ModulePreferences.coerceBubblePreviewAlpha(value),
                    )
                }
            },
            showDpUnit = false,
        )
    }
}

/** 「即时建议」分组：场景提示总开关与其下的场景开关。 */
@Composable
internal fun BubbleScreenSuggestionsGroup(
    state: FrameworkConnectionState,
    suggestionEditable: Boolean,
    onSettingsChange: (transform: BubbleSettingsTransform) -> Unit,
) {
    val settings = state.settings
    SettingsGroup(modifier = Modifier.fillMaxWidth()) {
        SwitchPreference(
            checked = settings.suggestionsEnabled,
            onCheckedChange = { value ->
                onSettingsChange { it.copy(suggestionsEnabled = value) }
            },
            title = stringResource(R.string.bubble_suggestion_master_title),
            summary = stringResource(R.string.bubble_suggestion_master_summary),
            enabled = suggestionEditable,
            startAction = { PreferenceIcon(FreeIcons.Lightbulb, suggestionEditable) },
        )
        SwitchPreference(
            checked = settings.suggestionFlashlight,
            onCheckedChange = { value ->
                onSettingsChange { it.copy(suggestionFlashlight = value) }
            },
            title = stringResource(R.string.bubble_suggestion_flashlight_title),
            summary = stringResource(R.string.bubble_suggestion_flashlight_summary),
            enabled = suggestionEditable && settings.suggestionsEnabled,
            startAction = { PreferenceIcon(FreeIcons.Flashlight, suggestionEditable) },
        )
        SwitchPreference(
            checked = settings.suggestionMusic,
            onCheckedChange = { value ->
                onSettingsChange { it.copy(suggestionMusic = value) }
            },
            title = stringResource(R.string.bubble_suggestion_music_title),
            summary = stringResource(R.string.bubble_suggestion_music_summary),
            enabled = suggestionEditable && settings.suggestionsEnabled,
            startAction = { PreferenceIcon(FreeIcons.Notifications, suggestionEditable) },
        )
        SwitchPreference(
            checked = settings.suggestionAppInstall,
            onCheckedChange = { value ->
                onSettingsChange { it.copy(suggestionAppInstall = value) }
            },
            title = stringResource(R.string.bubble_suggestion_app_install_title),
            summary = stringResource(R.string.bubble_suggestion_app_install_summary),
            enabled = suggestionEditable && settings.suggestionsEnabled,
            startAction = { PreferenceIcon(FreeIcons.Widgets, suggestionEditable) },
        )
        SwitchPreference(
            checked = settings.suggestionClipboard,
            onCheckedChange = { value ->
                onSettingsChange { it.copy(suggestionClipboard = value) }
            },
            title = stringResource(R.string.bubble_suggestion_clipboard_title),
            summary = stringResource(R.string.bubble_suggestion_clipboard_summary),
            enabled = suggestionEditable && settings.suggestionsEnabled,
            startAction = { PreferenceIcon(FreeIcons.ContentCopy, suggestionEditable) },
        )
        SwitchPreference(
            checked = settings.suggestionKeepAwake,
            onCheckedChange = { value ->
                onSettingsChange { it.copy(suggestionKeepAwake = value) }
            },
            title = stringResource(R.string.bubble_suggestion_keep_awake_title),
            summary = stringResource(R.string.bubble_suggestion_keep_awake_summary),
            enabled = suggestionEditable && settings.suggestionsEnabled,
            startAction = { PreferenceIcon(FreeIcons.LightMode, suggestionEditable) },
        )
        SwitchPreference(
            checked = settings.suggestionFileSave,
            onCheckedChange = { value ->
                onSettingsChange { it.copy(suggestionFileSave = value) }
            },
            title = stringResource(R.string.bubble_suggestion_file_save_title),
            summary = stringResource(R.string.bubble_suggestion_file_save_summary),
            enabled = suggestionEditable && settings.suggestionsEnabled,
            startAction = { PreferenceIcon(FreeIcons.Description, suggestionEditable) },
        )

    }
}

/** 「气泡停留」分组：自动收起、停留时长、变暗留置与自动消失。 */
@Composable
internal fun BubbleScreenTimingGroup(
    state: FrameworkConnectionState,
    bubbleEditable: Boolean,
    timeoutEditable: Boolean,
    endOfStayEditable: Boolean,
    onSettingsChange: (transform: BubbleSettingsTransform) -> Unit,
) {
    val settings = state.settings
    SettingsGroup(modifier = Modifier.fillMaxWidth()) {
        SwitchPreference(
            checked = settings.bubbleAutoDismiss,
            onCheckedChange = { value ->
                onSettingsChange { it.copy(bubbleAutoDismiss = value) }
            },
            title = stringResource(R.string.bubble_auto_dismiss_title),
            summary = stringResource(R.string.bubble_auto_dismiss_summary),
            enabled = bubbleEditable,
            startAction = { PreferenceIcon(FreeIcons.Block, bubbleEditable) },
        )
        RemoteDpSliderPreference(
            icon = FreeIcons.Timer,
            confirmedValue = settings.bubbleTimeoutSeconds,
            isUpdating = state.isUpdating,
            enabled = timeoutEditable,
            title = stringResource(R.string.bubble_timeout_title),
            summary = stringResource(R.string.bubble_timeout_summary),
            minDp = ModulePreferences.MIN_BUBBLE_TIMEOUT_SECONDS,
            maxDp = ModulePreferences.MAX_BUBBLE_TIMEOUT_SECONDS,
            coerceDp = ModulePreferences::coerceBubbleTimeoutSeconds,
            onPreviewChange = {},
            onCommit = { value ->
                onSettingsChange {
                    it.copy(
                        bubbleTimeoutSeconds =
                            ModulePreferences.coerceBubbleTimeoutSeconds(value),
                    )
                }
            },
            showDpUnit = false,
        )
        SwitchPreference(
            checked = settings.bubbleDimOnTimeout,
            onCheckedChange = { value ->
                onSettingsChange {
                    it.copy(
                        bubbleDimOnTimeout = value,
                        // 两种到点行为互斥：启用变暗后不再直接消失。
                        bubbleDismissOnTimeout =
                            if (value) false else it.bubbleDismissOnTimeout,
                    )
                }
            },
            title = stringResource(R.string.bubble_dim_title),
            summary = stringResource(R.string.bubble_dim_summary),
            enabled = endOfStayEditable,
            startAction = { PreferenceIcon(FreeIcons.Layers, bubbleEditable) },
        )
        SwitchPreference(
            checked = settings.bubbleDismissOnTimeout,
            onCheckedChange = { value ->
                onSettingsChange {
                    it.copy(
                        bubbleDismissOnTimeout = value,
                        bubbleDimOnTimeout =
                            if (value) false else it.bubbleDimOnTimeout,
                    )
                }
            },
            title = stringResource(R.string.bubble_dismiss_on_timeout_title),
            summary = stringResource(R.string.bubble_dismiss_on_timeout_summary),
            enabled = endOfStayEditable,
            startAction = { PreferenceIcon(FreeIcons.Block, bubbleEditable) },
        )
    }
}
