package io.github.hoerire.free.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.github.hoerire.free.R
import io.github.hoerire.free.apps.SelectableEntry
import io.github.hoerire.free.bubble.CloneApp
import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.framework.FrameworkConnectionState
import io.github.hoerire.free.ui.component.ArrowPreference
import io.github.hoerire.free.ui.component.PreferenceIcon
import io.github.hoerire.free.ui.component.SectionTitle
import io.github.hoerire.free.ui.component.SettingsGroup
import io.github.hoerire.free.ui.component.SwitchPreference
import io.github.hoerire.free.ui.shell.LocalFreeTabBarVisibility
import io.github.hoerire.free.theme.FreeTokens
import io.github.hoerire.free.ui.component.FreeIcons
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.hoerire.free.config.PinnedTarget
import io.github.hoerire.free.ui.component.AppEntryBitmapIcon
import io.github.hoerire.free.ui.component.AppEntryRemoveButton
import io.github.hoerire.free.ui.component.AppEntryRow
import io.github.hoerire.free.ui.component.BasicComponent
import io.github.hoerire.free.ui.component.FreeTextField
import io.github.hoerire.free.theme.FreeUI
import io.github.hoerire.free.theme.FreeIcon
import io.github.hoerire.free.theme.FreeText

/**
 * 灵动通知：按域分为「滚动通知」与「气泡通知」两组，直接在本页展开，不经过中间入口。
 *
 * 气泡的细分设置（应用范围 / 外观 / 停留 / 通知模式 / 内容浮层 / 即时建议）为本页二级页；
 * 本页常驻组合，故 BackHandler 必须同时判 [active]（本路由是顶层）。
 */
private enum class NotificationsPage {
    Overview,
    BubbleApps,
    BubbleAppearance,
    BubbleTiming,
    BubblePreview,
    BubbleSuggestions,
}

@Composable
internal fun NotificationsScreen(
    state: FrameworkConnectionState,
    /** 本页是否为当前顶层路由：只有为 true 时才接管返回键。 */
    active: Boolean,
    onBack: () -> Unit,
    apps: List<SelectableEntry>,
    clones: List<CloneApp>,
    onRefreshClones: () -> Unit,
    onBubbleSettingsChange: (BubbleSettingsTransform) -> Unit,
    onStatusScrollEnabledChange: (Boolean) -> Unit,
    onStatusScrollRoundsChange: (Int) -> Unit,
    onStatusScrollSpeedChange: (Int) -> Unit,
    onNavigateToStatusScrollFilter: () -> Unit,
) {
    val pageStack = remember { mutableStateListOf(NotificationsPage.Overview) }
    val transition = remember { RouteTransitionState(NotificationsPage.Overview) }
    val page = pageStack.last()
    // 标签页内部的二级页（气泡子页等）：栈里不再是根页时，悬浮底栏让位。
    val tabBar = LocalFreeTabBarVisibility.current
    DisposableEffect(active, page, tabBar) {
        val immersive = active && page != NotificationsPage.Overview
        if (immersive && tabBar != null) {
            tabBar.pushImmersive()
            onDispose { tabBar.popImmersive() }
        } else {
            onDispose {}
        }
    }
    val navigateTo: (NotificationsPage) -> Unit = { target ->
        if (pageStack.last() != target) {
            pageStack.add(target)
            transition.switchTo(target, forward = true)
        }
    }
    val popOne: () -> Unit = {
        if (pageStack.size > 1) {
            pageStack.removeAt(pageStack.lastIndex)
            transition.switchTo(
                pageStack.lastOrNull() ?: NotificationsPage.Overview,
                forward = false,
            )
        }
    }
    val goBack: () -> Unit = { if (page == NotificationsPage.Overview) onBack() else popOne() }
    val masterEditable = state.settingsEditable && state.settings.enabled
    // 外观、停留时长、内容卡由气泡通知与即时建议共用；模块开启即可能被使用，
    // 因此在模块总开关之外没有附加条件。
    val sharedEditable = masterEditable


    var pickerOpen by remember { mutableStateOf(false) }
    var pickerQuery by remember { mutableStateOf("") }
    LifecycleResumeEffect(Unit) {
        onRefreshClones()
        onPauseOrDispose {}
    }

    BackHandler(enabled = active && page != NotificationsPage.Overview) { popOne() }

    PageStackHost(
        stack = pageStack,
        state = transition,
        stateKey = { it.name },
    ) { current ->
        when (current) {
            NotificationsPage.Overview ->
                SettingsPage(
                    title = stringResource(R.string.notifications_title),
                    onBack = goBack,
                    showBack = false,
                ) {
                    // 滚动通知：开关决定后面三个数值行能否调；过滤名单要维护，单开二级页。
                    item(key = "status_scroll") {
                        SettingsSection(
                            title = stringResource(R.string.status_scroll_title),
                        ) {
                            SwitchPreference(
                                checked = state.settings.statusScrollEnabled,
                                onCheckedChange = onStatusScrollEnabledChange,
                                title = stringResource(R.string.bubble_status_scroll_enabled_title),
                                summary = stringResource(R.string.bubble_status_scroll_enabled_summary),
                                enabled = masterEditable,
                                startAction = {
                                    PreferenceIcon(FreeIcons.Notifications, masterEditable)
                                },
                            )
                            // 停留时长：只对不滚动的短通知生效；长通知滚动结束后即消失。
                            RemoteDpSliderPreference(
                                icon = FreeIcons.Timer,
                                confirmedValue = state.settings.statusTickerDwellSeconds,
                                isUpdating = state.isUpdating,
                                enabled = masterEditable && state.settings.statusScrollEnabled,
                                title = stringResource(R.string.bubble_status_scroll_dwell_title),
                                summary = stringResource(R.string.bubble_status_scroll_dwell_summary),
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
                            RemoteDpSliderPreference(
                                icon = FreeIcons.Layers,
                                confirmedValue = state.settings.statusScrollRounds,
                                isUpdating = state.isUpdating,
                                enabled = masterEditable && state.settings.statusScrollEnabled,
                                title = stringResource(R.string.bubble_status_scroll_rounds_title),
                                summary = stringResource(R.string.bubble_status_scroll_rounds_summary),
                                minDp = ModulePreferences.MIN_STATUS_SCROLL_ROUNDS,
                                maxDp = ModulePreferences.MAX_STATUS_SCROLL_ROUNDS,
                                coerceDp = ModulePreferences::coerceStatusScrollRounds,
                                onPreviewChange = {},
                                onCommit = onStatusScrollRoundsChange,
                                showDpUnit = false,
                            )
                            RemoteDpSliderPreference(
                                icon = FreeIcons.Speed,
                                confirmedValue = state.settings.statusScrollSpeed,
                                isUpdating = state.isUpdating,
                                enabled = masterEditable && state.settings.statusScrollEnabled,
                                title = stringResource(R.string.bubble_status_scroll_speed_title),
                                summary = stringResource(
                                    R.string.bubble_status_scroll_speed_summary,
                                    state.settings.statusScrollSpeed,
                                ),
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
                    // 气泡通知：整组只跟模块总开关走。
                    // 「接管横幅」是气泡通知的总闸：只约束应用范围白名单内的通知，
                    // 与来电通知、即时建议独立，互不连带。
                    item(key = "bubble") {
                        SettingsSection(title = stringResource(R.string.bubble_feature_title)) {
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
                                onClick = { navigateTo(NotificationsPage.BubbleSuggestions) },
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
                                onClick = { navigateTo(NotificationsPage.BubbleApps) },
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
                                onClick = { navigateTo(NotificationsPage.BubbleAppearance) },
                                enabled = sharedEditable,
                                startAction = { PreferenceIcon(FreeIcons.Layers, sharedEditable) },
                            )
                            ArrowPreference(
                                title = stringResource(R.string.bubble_group_timing),
                                summary = timingSummary(state.settings),
                                onClick = { navigateTo(NotificationsPage.BubbleTiming) },
                                enabled = sharedEditable,
                                startAction = {
                                    PreferenceIcon(FreeIcons.Timer, sharedEditable)
                                },
                            )
                            ArrowPreference(
                                title = stringResource(R.string.bubble_group_preview),
                                summary = previewSummary(state.settings),
                                onClick = { navigateTo(NotificationsPage.BubblePreview) },
                                enabled = sharedEditable,
                                startAction = {
                                    PreferenceIcon(FreeIcons.ContentCopy, sharedEditable)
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
            NotificationsPage.BubbleApps ->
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
            NotificationsPage.BubbleAppearance ->
                BubbleAppearancePage(state, goBack, onBubbleSettingsChange)
            NotificationsPage.BubbleTiming ->
                BubbleTimingPage(
                    state = state,
                    onBack = goBack,
                    onSettingsChange = onBubbleSettingsChange,
                )
            NotificationsPage.BubblePreview ->
                BubblePreviewPage(state, goBack, onBubbleSettingsChange)
            NotificationsPage.BubbleSuggestions ->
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
 * 一片分组 = 小标题 + 一张卡片，整体作为列表的一条。
 *
 * 标题与卡片绑定在同一条目内，滚动时不会出现标题留在上一屏、卡片已滑到下一屏的错位；
 * 片内的行距交给自研卡片，片与片之间与普通卡片一样由列表骨架的 itemGap 拉开。
 */
@Composable
private fun SettingsSection(
    title: String,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        SectionTitle(text = title)
        Spacer(Modifier.height(FreeTokens.itemGap))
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
 * 滚动通知的过滤列表：表内应用的通知不在滚动通知。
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
