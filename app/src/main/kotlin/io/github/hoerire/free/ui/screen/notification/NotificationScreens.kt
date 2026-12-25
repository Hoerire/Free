package io.github.hoerire.free.ui.screen.notification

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
import io.github.hoerire.free.apps.repository.SelectableEntry
import io.github.hoerire.free.bubble.clone.CloneApp
import io.github.hoerire.free.config.FluidCloudSettingsRules
import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.framework.FrameworkConnectionState
import io.github.hoerire.free.platform.coloros.core.ColorOsPlatform
import io.github.hoerire.free.logic.bubble.BubbleScreenListRules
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
import io.github.hoerire.free.ui.screen.system.RemoteDpSliderPreference
import io.github.hoerire.free.ui.navigation.SettingsPage
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.github.hoerire.free.ui.component.ArrowPreference
import io.github.hoerire.free.ui.component.SectionTitle
import io.github.hoerire.free.ui.shell.LocalFreeTabBarVisibility
import io.github.hoerire.free.theme.FreeTokens
import io.github.hoerire.free.config.PinnedTarget
import io.github.hoerire.free.ui.component.AppEntryBitmapIcon
import io.github.hoerire.free.ui.navigation.PageStackHost
import io.github.hoerire.free.ui.navigation.RouteTransitionState

/*
 * 「气泡通知」与「通知中心」页面的骨架：气泡通知的五个二级页（应用范围、气泡外观、气泡停留、内容浮层、即时建议）
 * 与通知中心根页（通知图标/息屏锁屏入口、滚动通知与流体云通知两种互斥显示方式、气泡通知入口）
 * 共用同一套分组渲染。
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
    // 滚动通知或灵动通知接管状态栏时，内容浮层（内容卡）自动关闭并置灰不可改。
    val bubbleEditable =
        state.settingsEditable &&
            settings.enabled &&
            !FluidCloudSettingsRules.contentOverlayBlocked(
                settings,
                ColorOsPlatform.isFluidCloudSupported,
            )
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

/** 滚动通知或灵动通知接管状态栏显示时内容浮层的置灰提示；未接管返回 null。 */
private fun previewBlockedSummary(settings: ModuleSettingsSnapshot): Int? =
    when (FluidCloudSettingsRules.displayOwner(settings, ColorOsPlatform.isFluidCloudSupported)) {
        FluidCloudSettingsRules.DisplayOwner.Fluid ->
            R.string.bubble_preview_summary_blocked_fluid
        FluidCloudSettingsRules.DisplayOwner.Scroll ->
            R.string.bubble_preview_summary_blocked_scroll
        FluidCloudSettingsRules.DisplayOwner.None -> null
    }

/**
 * 「内容浮层」入口的说明文字：报「贴边时是否弹出内容卡」与「停留方式」。
 * 入口位于「气泡通知」总览页而不在「内容浮层」页内，因此对本包可见。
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
    val blockedSummary = previewBlockedSummary(settings)?.let { stringResource(it) }
    SettingsGroup(modifier = Modifier.fillMaxWidth()) {
        SwitchPreference(
            checked = settings.bubblePreviewEnabled,
            onCheckedChange = { value ->
                onSettingsChange { it.copy(bubblePreviewEnabled = value) }
            },
            title = stringResource(R.string.bubble_preview_enabled_title),
            summary = blockedSummary ?: stringResource(R.string.bubble_preview_enabled_summary),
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

/**
 * 「通知中心」与「气泡通知」共用的根页骨架。
 *
 * 通知中心页（[statusScrollRoot]）把通知相关入口集中在一处：顶部是通知图标与息屏锁屏入口，
 * 随后是滚动通知/灵动通知两个互斥显示方式、气泡通知入口、停留时长、滚动速度与过滤列表；
 * 气泡通知页复用同一骨架，只渲染气泡通知自己的设置分组。
 *
 * 本页常驻组合，故 BackHandler 必须同时判 [active]（本路由是顶层）。
 */
private enum class BubbleNotificationPage {
    Overview,
    BubbleApps,
    BubbleAppearance,
    BubbleTiming,
    BubblePreview,
    BubbleSuggestions,
}

@Composable
internal fun NotificationOverviewScreen(
    state: FrameworkConnectionState,
    /** 本页是否为当前顶层路由：只有为 true 时才接管返回键。 */
    active: Boolean,
    onBack: () -> Unit,
    apps: List<SelectableEntry>,
    clones: List<CloneApp>,
    onRefreshClones: () -> Unit,
    onBubbleSettingsChange: (BubbleSettingsTransform) -> Unit,
    /** 通知中心页内的通知显示设置写入口与入口回调：气泡通知根页不需要，默认空操作。 */
    onStatusScrollEnabledChange: (Boolean) -> Unit = {},
    /**
     * 流体云通知开关的写入口，与滚动通知互斥。
     *
     * 只有「通知中心」根页传入；为 null（默认）时不渲染流体云开关，页面与加入该开关之前一致。
     */
    onFluidCloudEnabledChange: ((Boolean) -> Unit)? = null,
    onStatusScrollRoundsChange: (Int) -> Unit = {},
    onStatusScrollSpeedChange: (Int) -> Unit = {},
    onNavigateToStatusScrollFilter: () -> Unit = {},
    /** 通知中心页内的入口：气泡通知、通知图标、息屏锁屏（返回都回到通知中心）。 */
    onNavigateToBubbleNotification: () -> Unit = {},
    onNavigateToStatusIcons: () -> Unit = {},
    onNavigateToLockScreen: () -> Unit = {},
    /** true 表示「通知中心」根页；false 表示「气泡通知」根页。两条根页共用一份分组骨架。 */
    statusScrollRoot: Boolean,
) {
    val pageStack = remember { mutableStateListOf(BubbleNotificationPage.Overview) }
    val transition = remember { RouteTransitionState(BubbleNotificationPage.Overview) }
    val page = pageStack.last()
    // 标签页内部的二级页（气泡子页等）：栈里不再是根页时，悬浮底栏让位。
    val tabBar = LocalFreeTabBarVisibility.current
    DisposableEffect(active, page, tabBar) {
        val immersive = active && page != BubbleNotificationPage.Overview
        if (immersive && tabBar != null) {
            tabBar.pushImmersive()
            onDispose { tabBar.popImmersive() }
        } else {
            onDispose {}
        }
    }
    val navigateTo: (BubbleNotificationPage) -> Unit = { target ->
        if (pageStack.last() != target) {
            pageStack.add(target)
            transition.switchTo(target, forward = true)
        }
    }
    val popOne: () -> Unit = {
        if (pageStack.size > 1) {
            pageStack.removeAt(pageStack.lastIndex)
            transition.switchTo(
                pageStack.lastOrNull() ?: BubbleNotificationPage.Overview,
                forward = false,
            )
        }
    }
    val goBack: () -> Unit = { if (page == BubbleNotificationPage.Overview) onBack() else popOne() }
    val masterEditable = state.settingsEditable && state.settings.enabled
    // 外观、停留时长、内容卡由气泡通知与即时建议共用；模块开启即可能被使用，
    // 因此在模块总开关之外没有附加条件。
    val sharedEditable = masterEditable
    val fluidCloudSupported = ColorOsPlatform.isFluidCloudSupported
    val displayOwner =
        FluidCloudSettingsRules.displayOwner(state.settings, fluidCloudSupported)
    // 滚动通知或灵动通知接管状态栏时，气泡通知的「内容浮层」入口置灰不可改；气泡通知主开关不受影响。
    val statusDisplayActive = displayOwner != FluidCloudSettingsRules.DisplayOwner.None


    var pickerOpen by remember { mutableStateOf(false) }
    var pickerQuery by remember { mutableStateOf("") }
    LifecycleResumeEffect(Unit) {
        onRefreshClones()
        onPauseOrDispose {}
    }

    BackHandler(enabled = active && page != BubbleNotificationPage.Overview) { popOne() }

    PageStackHost(
        stack = pageStack,
        state = transition,
        stateKey = { it.name },
    ) { current ->
        when (current) {
            BubbleNotificationPage.Overview ->
                SettingsPage(
                    title =
                        if (statusScrollRoot) {
                            stringResource(R.string.status_scroll_title)
                        } else {
                            stringResource(R.string.bubble_feature_title)
                        },
                    onBack = goBack,
                    // 返回箭头保持骨架默认值：本页压在「系统相关」的返回栈上，是二级页，不是标签根页。
                ) {
                    // 通知中心：滚动通知与流体云通知是两个互斥的显示方式，任一开启后停留时长与滚动速度才能调；
                    // 过滤列表为两种显示方式共用，名单要维护，单开二级页。
                    if (statusScrollRoot) {
                        // 流体云通知只读取通知内容并以状态栏胶囊显示，仅 ColorOS 17 可用：
                        // 其它版本开关置灰并提示版本不支持（与网速刷新、单色图标同一口径）。
                        val fluidCloudEditable = masterEditable && fluidCloudSupported
                        // 流体云开关跟随写入口一起出现：传入了写入口（通知中心根页）才渲染这一行。
                        val setFluidCloudEnabled = onFluidCloudEnabledChange
                        // 两个开关互斥：可以都关闭；打开一个后另一个置灰。原始开关保持原样，
                        // 归一值见 ModuleSettingsSnapshot.statusScrollActive。
                        // 系统不支持灵动通知时它不会生效，滚动通知不应被它置灰（例如设置从其它设备恢复过来）。
                        val scrollTakenOver =
                            displayOwner == FluidCloudSettingsRules.DisplayOwner.Fluid
                        // 任一显示方式开启时，停留时长与滚动速度才可调（两种显示方式共用；滚动轮数字段保留但不显示）。
                        // 内容浮层不阻止两种显示方式开启：开启时由 FluidCloudSettingsRules 自动关闭内容浮层。
                        val displayOn = statusDisplayActive
                        // 通知相关外观与锁屏入口：通知图标（网速刷新、图标样式、隐藏图标）与
                        // 息屏锁屏（息屏通知、锁定标识、隐藏状态），位于通知中心页最上方（滚动通知之前），
                        // 不显示分组小标题；两者各有独立路由，返回回到通知中心。
                        item(key = "notification_surfaces") {
                            SettingsSection {
                                ArrowPreference(
                                    title = stringResource(R.string.status_icons_title),
                                    summary = stringResource(R.string.status_icons_entry_summary),
                                    onClick = onNavigateToStatusIcons,
                                    enabled = masterEditable,
                                    startAction = {
                                        PreferenceIcon(FreeIcons.SignalCellularAlt, masterEditable)
                                    },
                                )
                                ArrowPreference(
                                    title = stringResource(R.string.lock_screen_title),
                                    summary = stringResource(R.string.lock_screen_entry_summary),
                                    onClick = onNavigateToLockScreen,
                                    enabled = masterEditable,
                                    startAction = { PreferenceIcon(FreeIcons.Lock, masterEditable) },
                                )
                            }
                        }
                        item(key = "status_scroll") {
                            // 分组不显示小标题：页面顶栏已写「通知中心」。
                            SettingsSection {
                                // 开关本身随时可以关：只有「打开」才要求滚动通知与灵动通知互斥的另一方关闭，
                                // 内容浮层开启时仍可直接打开（写入层会自动关闭内容浮层）。
                                val scrollOn = state.settings.statusScrollEnabled && !scrollTakenOver
                                SwitchPreference(
                                    checked = scrollOn,
                                    onCheckedChange = { value ->
                                        if (!value) {
                                            onStatusScrollEnabledChange(false)
                                        } else if (!scrollTakenOver) {
                                            onStatusScrollEnabledChange(true)
                                        }
                                    },
                                    title = stringResource(R.string.bubble_status_scroll_enabled_title),
                                    summary =
                                        if (scrollTakenOver) {
                                            stringResource(R.string.status_scroll_enabled_summary_taken_over)
                                        } else {
                                            // 摘要后接「开启后内容浮层自动关闭并置灰」：
                                            // 打开滚动通知或灵动通知都会关闭内容浮层，见 FluidCloudSettingsRules。
                                            stringResource(
                                                R.string.status_scroll_display_summary_with_preview_hint,
                                                stringResource(R.string.bubble_status_scroll_enabled_summary),
                                            )
                                        },
                                    // 灵动通知接管时本行置灰，先关闭灵动通知才能打开滚动通知。
                                    enabled = masterEditable && (scrollOn || !scrollTakenOver),
                                    startAction = {
                                        PreferenceIcon(
                                            FreeIcons.Notifications,
                                            masterEditable && (scrollOn || !scrollTakenOver),
                                        )
                                    },
                                )
                                // 灵动通知：与滚动通知互斥，开启后以状态栏胶囊代替滚动显示；
                                // 没有专属设置，停留时长、滚动速度与过滤列表都沿用本页。
                                // 滚动通知开启时本行置灰，先关闭滚动通知才能打开灵动通知；内容浮层不阻止开启。
                                if (setFluidCloudEnabled != null) {
                                    SwitchPreference(
                                        checked = state.settings.fluidCloudEnabled && fluidCloudSupported,
                                        onCheckedChange = setFluidCloudEnabled,
                                        title = stringResource(R.string.fluid_cloud_enabled_title),
                                        summary =
                                            if (!fluidCloudSupported) {
                                                stringResource(R.string.version_unsupported_row_summary)
                                            } else if (displayOwner == FluidCloudSettingsRules.DisplayOwner.Scroll) {
                                                stringResource(R.string.fluid_cloud_enabled_summary_blocked)
                                            } else {
                                                // 同滚动通知：摘要后说明开启后内容浮层自动关闭并置灰。
                                                stringResource(
                                                    R.string.status_scroll_display_summary_with_preview_hint,
                                                    stringResource(R.string.fluid_cloud_enabled_summary),
                                                )
                                            },
                                        // 同上：灵动通知已开启时随时可以关闭；只有打开它才要求滚动通知关闭，
                                        // 内容浮层开启时仍可直接打开（写入层会自动关闭内容浮层）。
                                        enabled =
                                            fluidCloudEditable &&
                                                (state.settings.fluidCloudEnabled ||
                                                    !state.settings.statusScrollEnabled),
                                        startAction = {
                                            PreferenceIcon(
                                                FreeIcons.Forum,
                                                fluidCloudEditable &&
                                                    (state.settings.fluidCloudEnabled ||
                                                        !state.settings.statusScrollEnabled),
                                            )
                                        },
                                    )
                                }
                                // 气泡通知入口排在灵动通知之后（停留时长之前）；
                                // 页面内容与设置保持独立，这里只负责进入气泡通知二级页。
                                ArrowPreference(
                                    title = stringResource(R.string.bubble_feature_title),
                                    summary = bubbleEntrySummary(state),
                                    onClick = onNavigateToBubbleNotification,
                                    enabled = masterEditable,
                                    startAction = {
                                        PreferenceIcon(FreeIcons.Banner, masterEditable)
                                    },
                                )
                                // 停留时长：只对不滚动的短通知生效；长通知滚动结束后即消失。
                                RemoteDpSliderPreference(
                                    icon = FreeIcons.Timer,
                                    confirmedValue = state.settings.statusTickerDwellSeconds,
                                    isUpdating = state.isUpdating,
                                    enabled = masterEditable && displayOn,
                                    title = stringResource(R.string.bubble_status_scroll_dwell_title),
                                    summary =
                                        if (masterEditable && !displayOn) {
                                            stringResource(R.string.status_scroll_option_needs_display)
                                        } else {
                                            stringResource(R.string.bubble_status_scroll_dwell_summary)
                                        },
                                    minDp = ModulePreferences.MIN_STATUS_TICKER_DWELL_SECONDS,
                                    maxDp = ModulePreferences.MAX_STATUS_TICKER_DWELL_SECONDS,
                                    coerceDp = ModulePreferences::coerceStatusTickerDwellSeconds,
                                    onPreviewChange = {},
                                    onCommit = { value ->
                                        onBubbleSettingsChange {
                                            it.copy(statusTickerDwellSeconds = value)
                                        }
                                    },
                                    showDpUnit = false,
                                    valueUnitRes = R.string.bubble_status_scroll_dwell_value,
                                )
                                // 「滚动轮数」不再显示：长消息固定只滚一遍、滚完即收，滚动通知不读取这一项。
                                // 配置键、快照字段与 onStatusScrollRoundsChange 的参数透传保留，这里不渲染这一行。
                                RemoteDpSliderPreference(
                                    icon = FreeIcons.Speed,
                                    confirmedValue = state.settings.statusScrollSpeed,
                                    isUpdating = state.isUpdating,
                                    enabled = masterEditable && displayOn,
                                    title = stringResource(R.string.bubble_status_scroll_speed_title),
                                    summary =
                                        if (masterEditable && !displayOn) {
                                            stringResource(R.string.status_scroll_option_needs_display)
                                        } else {
                                            stringResource(
                                                R.string.bubble_status_scroll_speed_summary,
                                                state.settings.statusScrollSpeed,
                                            )
                                        },
                                    minDp = ModulePreferences.MIN_STATUS_SCROLL_SPEED,
                                    maxDp = ModulePreferences.MAX_STATUS_SCROLL_SPEED,
                                    coerceDp = ModulePreferences::coerceStatusScrollSpeed,
                                    onPreviewChange = {},
                                    onCommit = onStatusScrollSpeedChange,
                                    showDpUnit = false,
                                )
                                // 过滤列表：有名单要维护，单开二级页（与「面板过滤」同一节奏）。
                                ArrowPreference(
                                    title = stringResource(R.string.status_scroll_filter_title),
                                    summary = statusScrollFilterSummary(state),
                                    onClick = onNavigateToStatusScrollFilter,
                                    enabled = masterEditable,
                                    startAction = { PreferenceIcon(FreeIcons.Block, masterEditable) },
                                )
                            }
                        }
                    }
                    // 气泡通知：整组只跟模块总开关走，与滚动通知/灵动通知互不互斥。
                    // 「接管横幅」是气泡通知的总闸：只约束应用范围白名单内的通知，
                    // 与来电通知、即时建议独立，互不连带；内容浮层另由显示方式规则自动关闭。
                    if (!statusScrollRoot) {
                        item(key = "bubble") {
                            // 顶栏已显示「气泡通知」，内容区不再重复同名分组小标题，直接从开关开始。
                            SettingsSection {
                                // 接管横幅：气泡通知总闸；开启时白名单应用不再弹出系统横幅，改用气泡呈现。
                                SwitchPreference(
                                    checked = state.settings.bubblePreviewSuppressBanner,
                                    onCheckedChange = { value ->
                                        onBubbleSettingsChange {
                                            it.copy(bubblePreviewSuppressBanner = value)
                                        }
                                    },
                                    title = stringResource(R.string.bubble_suppress_banner_title),
                                    summary = stringResource(R.string.bubble_suppress_banner_summary),
                                    enabled = masterEditable,
                                    startAction = { PreferenceIcon(FreeIcons.Banner, masterEditable) },
                                )
                                // 来电通知：靠气泡窗口呈现，不看「应用范围」，放在即时建议之前。
                                SwitchPreference(
                                    checked = state.settings.takeoverFullscreen,
                                    onCheckedChange = { value ->
                                        onBubbleSettingsChange {
                                            it.copy(takeoverFullscreen = value)
                                        }
                                    },
                                    title = stringResource(R.string.takeover_fullscreen_title),
                                    summary = stringResource(R.string.takeover_fullscreen_summary),
                                    enabled = masterEditable,
                                    startAction = {
                                        PreferenceIcon(FreeIcons.Phone, masterEditable)
                                    },
                                )
                                ArrowPreference(
                                    title = stringResource(R.string.bubble_group_suggestions),
                                    summary =
                                        stringResource(
                                            if (state.settings.suggestionsActive) {
                                                R.string.bubble_suggestions_summary_on
                                            } else {
                                                R.string.bubble_suggestions_summary_off
                                            },
                                        ),
                                    onClick = { navigateTo(BubbleNotificationPage.BubbleSuggestions) },
                                    // 即时建议是独立功能，不受「接管横幅」这一气泡通知总闸约束。
                                    enabled = masterEditable,
                                    startAction = {
                                        PreferenceIcon(FreeIcons.Lightbulb, masterEditable)
                                    },
                                )
                                ArrowPreference(
                                    title = stringResource(R.string.bubble_group_apps),
                                    summary =
                                        stringResource(
                                            R.string.bubble_apps_summary,
                                            state.settings.bubbleWhitelist.size,
                                            state.settings.bubbleCloneWhitelist.size,
                                        ),
                                    onClick = { navigateTo(BubbleNotificationPage.BubbleApps) },
                                    // 应用范围只决定哪些应用的通知以气泡呈现（受「接管横幅」总闸约束），不约束来电通知与即时建议。
                                    enabled = masterEditable,
                                    startAction = { PreferenceIcon(FreeIcons.Widgets, masterEditable) },
                                )
                                ArrowPreference(
                                    title = stringResource(R.string.bubble_group_appearance),
                                    summary =
                                        stringResource(
                                            R.string.bubble_appearance_summary,
                                            state.settings.bubbleSizePercent,
                                            state.settings.bubbleIconPercent,
                                        ),
                                    onClick = { navigateTo(BubbleNotificationPage.BubbleAppearance) },
                                    enabled = sharedEditable,
                                    startAction = { PreferenceIcon(FreeIcons.Layers, sharedEditable) },
                                )
                                ArrowPreference(
                                    title = stringResource(R.string.bubble_group_timing),
                                    summary = timingSummary(state.settings),
                                    onClick = { navigateTo(BubbleNotificationPage.BubbleTiming) },
                                    enabled = sharedEditable,
                                    startAction = {
                                        PreferenceIcon(FreeIcons.Timer, sharedEditable)
                                    },
                                )
                                ArrowPreference(
                                    title = stringResource(R.string.bubble_group_preview),
                                    summary =
                                        previewBlockedSummary(state.settings)?.let { stringResource(it) }
                                            ?: previewSummary(state.settings),
                                    onClick = { navigateTo(BubbleNotificationPage.BubblePreview) },
                                    enabled = sharedEditable && !statusDisplayActive,
                                    startAction = {
                                        PreferenceIcon(
                                            FreeIcons.ContentCopy,
                                            sharedEditable && !statusDisplayActive,
                                        )
                                    },
                                )
                                // 通知模式：气泡不接收触摸，点按与拖动直接穿透到下层应用。
                                SwitchPreference(
                                    checked = state.settings.bubbleNoticeOnly,
                                    onCheckedChange = { value ->
                                        onBubbleSettingsChange {
                                            it.copy(bubbleNoticeOnly = value)
                                        }
                                    },
                                    title = stringResource(R.string.bubble_notice_only_title),
                                    summary = stringResource(R.string.bubble_notice_only_summary),
                                    enabled = sharedEditable,
                                    startAction = {
                                        PreferenceIcon(FreeIcons.Notifications, sharedEditable)
                                    },
                                )
                            }
                        }
                    }
                }
            BubbleNotificationPage.BubbleApps ->
                BubbleAppsPage(
                    state = state,
                    apps = apps,
                    clones = clones,
                    onBack = goBack,
                    onAdd = {
                        pickerQuery = ""
                        pickerOpen = true
                        onRefreshClones()
                    },
                    onRefreshClones = onRefreshClones,
                    onSettingsChange = onBubbleSettingsChange,
                )
            BubbleNotificationPage.BubbleAppearance ->
                BubbleAppearancePage(state, goBack, onBubbleSettingsChange)
            BubbleNotificationPage.BubbleTiming ->
                BubbleTimingPage(
                    state = state,
                    onBack = goBack,
                    onSettingsChange = onBubbleSettingsChange,
                )
            BubbleNotificationPage.BubblePreview ->
                BubblePreviewPage(state, goBack, onBubbleSettingsChange)
            BubbleNotificationPage.BubbleSuggestions ->
                BubbleSuggestionsPage(state, goBack, onBubbleSettingsChange)
        }
    }

    if (pickerOpen) {
        BubblePickerSheet(
            apps = apps,
            clones = clones,
            selectedMain = state.settings.bubbleWhitelist.toSet(),
            selectedClones = state.settings.bubbleCloneWhitelist.toSet(),
            query = pickerQuery,
            onQueryChange = { pickerQuery = it },
            onToggleMain = { key ->
                onBubbleSettingsChange { snapshot ->
                    val next =
                        if (key in snapshot.bubbleWhitelist) {
                            snapshot.bubbleWhitelist - key
                        } else {
                            snapshot.bubbleWhitelist + key
                        }
                    snapshot.copy(
                        bubbleWhitelist =
                            ModulePreferences.decodeBubbleKeys(
                                ModulePreferences.encodeBubbleKeys(next),
                            ),
                    )
                }
            },
            onToggleClone = { key ->
                onBubbleSettingsChange { snapshot ->
                    val next =
                        if (key in snapshot.bubbleCloneWhitelist) {
                            snapshot.bubbleCloneWhitelist - key
                        } else {
                            snapshot.bubbleCloneWhitelist + key
                        }
                    snapshot.copy(
                        bubbleCloneWhitelist =
                            ModulePreferences.decodeBubbleKeys(
                                ModulePreferences.encodeBubbleKeys(next),
                            ),
                    )
                }
            },
            onDismiss = { pickerOpen = false },
        )
    }
}

/**
 * 「通知中心」二级页：通知图标与息屏锁屏入口、滚动通知与流体云通知两个互斥开关、气泡通知入口、
 * 停留时长、滚动速度与过滤列表。
 */
@Composable
internal fun StatusScrollScreen(
    state: FrameworkConnectionState,
    active: Boolean,
    onBack: () -> Unit,
    onStatusScrollEnabledChange: (Boolean) -> Unit,
    onFluidCloudEnabledChange: (Boolean) -> Unit,
    onStatusScrollRoundsChange: (Int) -> Unit,
    onStatusScrollSpeedChange: (Int) -> Unit,
    /** 停留时长沿用的统一写入口：页面只描述下一份快照，与其它设置页同一个入口。 */
    onBubbleSettingsChange: (BubbleSettingsTransform) -> Unit,
    onNavigateToStatusScrollFilter: () -> Unit,
    onNavigateToBubbleNotification: () -> Unit,
    onNavigateToStatusIcons: () -> Unit,
    onNavigateToLockScreen: () -> Unit,
) {
    NotificationOverviewScreen(
        state = state,
        active = active,
        onBack = onBack,
        apps = emptyList(),
        clones = emptyList(),
        onRefreshClones = {},
        onBubbleSettingsChange = onBubbleSettingsChange,
        onStatusScrollEnabledChange = onStatusScrollEnabledChange,
        onFluidCloudEnabledChange = onFluidCloudEnabledChange,
        onStatusScrollRoundsChange = onStatusScrollRoundsChange,
        onStatusScrollSpeedChange = onStatusScrollSpeedChange,
        onNavigateToStatusScrollFilter = onNavigateToStatusScrollFilter,
        onNavigateToBubbleNotification = onNavigateToBubbleNotification,
        onNavigateToStatusIcons = onNavigateToStatusIcons,
        onNavigateToLockScreen = onNavigateToLockScreen,
        statusScrollRoot = true,
    )
}

/** 「气泡通知」二级页：应用范围、外观、停留、内容浮层与即时建议入口。 */
@Composable
internal fun BubbleNotificationScreen(
    state: FrameworkConnectionState,
    active: Boolean,
    onBack: () -> Unit,
    apps: List<SelectableEntry>,
    clones: List<CloneApp>,
    onRefreshClones: () -> Unit,
    onBubbleSettingsChange: (BubbleSettingsTransform) -> Unit,
) {
    NotificationOverviewScreen(
        state = state,
        active = active,
        onBack = onBack,
        apps = apps,
        clones = clones,
        onRefreshClones = onRefreshClones,
        onBubbleSettingsChange = onBubbleSettingsChange,
        statusScrollRoot = false,
    )
}

/**
 * 一片分组 = 小标题 + 一张卡片，整体作为列表的一条。
 *
 * 标题与卡片绑定在同一条目内，滚动时不会出现标题留在上一屏、卡片已滑到下一屏的错位；
 * 片内的行距交给自研卡片，片与片之间与普通卡片一样由列表骨架的 itemGap 拉开。
 */
@Composable
private fun SettingsSection(
    title: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        if (title != null) {
            SectionTitle(text = title)
            Spacer(Modifier.height(FreeTokens.itemGap))
        }
        SettingsGroup(modifier = Modifier.fillMaxWidth(), content = content)
    }
}

/** 停留时长入口：报「多少秒 + 到点怎么走」。 */
@Composable
private fun timingSummary(settings: ModuleSettingsSnapshot): String =
    if (settings.bubbleAutoDismiss || settings.bubbleNoticeOnly) {
        stringResource(
            R.string.bubble_timing_summary_seconds,
            settings.bubbleTimeoutSeconds,
            stringResource(
                when {
                    settings.bubbleNoticeOnly -> R.string.bubble_timeout_notice_only
                    settings.bubbleDismissOnTimeout -> R.string.bubble_timeout_dismiss
                    settings.bubbleDimOnTimeout -> R.string.bubble_timeout_dim_kept
                    else -> R.string.bubble_timeout_dock
                },
            ),
        )
    } else {
        stringResource(R.string.bubble_timing_summary_off)
    }

/** 气泡通知入口摘要：接管横幅开启时显示白名单数量，关闭时显示未开启。 */
@Composable
private fun bubbleEntrySummary(state: FrameworkConnectionState): String =
    if (state.settings.bubblePreviewSuppressBanner) {
        stringResource(R.string.bubble_entry_summary_on, state.settings.bubbleWhitelist.size)
    } else {
        stringResource(R.string.bubble_entry_summary_off)
    }

/** 过滤列表入口：显示已配置条数；未配置时用一句话说明作用。 */
@Composable
private fun statusScrollFilterSummary(state: FrameworkConnectionState): String {
    val count = state.settings.statusScrollExcluded.size
    return if (count == 0) {
        stringResource(R.string.status_scroll_filter_summary)
    } else {
        stringResource(R.string.status_scroll_filter_entry_on, count)
    }
}

/**
 * 「通知中心」的过滤列表：表内应用的通知不在状态栏显示（滚动通知与流体云通知共用这一份名单）。
 *
 * 与「面板过滤」共用同一套列表节奏（一个入口行 + 一张名单），但键是气泡白名单那一套
 * （主应用 `包名`、分身 `包名#userId`），所以主应用与分身各占一行、各筛各的：
 * 排除主应用不会连带排除同包名的分身。
 *
 * 过滤发生在 [io.github.hoerire.free.bubble.ticker.StatusTickerController] 的入队判定里，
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
