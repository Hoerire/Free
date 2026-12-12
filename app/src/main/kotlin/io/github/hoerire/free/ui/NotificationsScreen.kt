package io.github.hoerire.free.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Widgets
import androidx.compose.runtime.Composable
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
import io.github.hoerire.free.config.StatusTickerIconMode
import io.github.hoerire.free.framework.FrameworkConnectionState
import io.github.hoerire.free.ui.component.ArrowPreference
import io.github.hoerire.free.ui.component.ListChoicePreference
import io.github.hoerire.free.ui.component.PreferenceIcon
import io.github.hoerire.free.ui.component.SectionTitle
import io.github.hoerire.free.ui.component.SettingsGroup
import io.github.hoerire.free.ui.component.SwitchPreference

/**
 * 灵动通知：气泡通知与滚动通知各一张卡片，直接在本页展开，不再经过中间入口。
 *
 * 气泡通知的细分设置（应用 / 外观 / 停留 / 内容浮层 / 即时建议）仍是本页的二级页；
 * 本页常驻组合，所以 BackHandler 必须同时判 [active]（本路由是顶层）。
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
    val bubbleEditable = masterEditable && state.settings.bubbleEnabled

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
                ) {
                    item(key = "bubble_title") {
                        SectionTitle(text = stringResource(R.string.bubble_feature_title))
                    }
                    item(key = "bubble") {
                        SettingsGroup(modifier = Modifier.fillMaxWidth()) {
                            SwitchPreference(
                                checked = state.settings.bubbleEnabled,
                                onCheckedChange = { value ->
                                    onBubbleSettingsChange { it.copy(bubbleEnabled = value) }
                                },
                                title = stringResource(R.string.bubble_enabled_title),
                                summary = stringResource(R.string.bubble_enabled_summary),
                                enabled = masterEditable,
                                startAction = {
                                    PreferenceIcon(Icons.Rounded.Notifications, masterEditable)
                                },
                            )
                            SwitchPreference(
                                checked = state.settings.bubblePreviewSuppressBanner,
                                onCheckedChange = { value ->
                                    onBubbleSettingsChange {
                                        it.copy(bubblePreviewSuppressBanner = value)
                                    }
                                },
                                title = stringResource(R.string.bubble_suppress_banner_title),
                                summary = stringResource(R.string.bubble_suppress_banner_summary),
                                enabled = bubbleEditable,
                                startAction = { PreferenceIcon(Icons.Rounded.Block, bubbleEditable) },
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
                                enabled = bubbleEditable,
                                startAction = { PreferenceIcon(Icons.Rounded.Widgets, bubbleEditable) },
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
                                enabled = bubbleEditable,
                                startAction = { PreferenceIcon(Icons.Rounded.Layers, bubbleEditable) },
                            )
                            ArrowPreference(
                                title = stringResource(R.string.bubble_group_timing),
                                summary = timingSummary(state.settings),
                                onClick = { navigateTo(NotificationsPage.BubbleTiming) },
                                enabled = bubbleEditable,
                                startAction = {
                                    PreferenceIcon(Icons.Rounded.Notifications, bubbleEditable)
                                },
                            )
                            ArrowPreference(
                                title = stringResource(R.string.bubble_group_preview),
                                summary = previewSummary(state.settings),
                                onClick = { navigateTo(NotificationsPage.BubblePreview) },
                                enabled = bubbleEditable,
                                startAction = {
                                    PreferenceIcon(Icons.Rounded.ContentCopy, bubbleEditable)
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
                                enabled = bubbleEditable,
                                startAction = {
                                    PreferenceIcon(Icons.Rounded.Lightbulb, bubbleEditable)
                                },
                            )
                        }
                    }
                    item(key = "scroll_title") {
                        SectionTitle(text = stringResource(R.string.status_scroll_title))
                    }
                    item(key = "scroll") {
                        SettingsGroup(modifier = Modifier.fillMaxWidth()) {
                            SwitchPreference(
                                checked = state.settings.statusScrollEnabled,
                                onCheckedChange = onStatusScrollEnabledChange,
                                title = stringResource(R.string.bubble_status_scroll_enabled_title),
                                summary = stringResource(R.string.bubble_status_scroll_enabled_summary),
                                enabled = masterEditable,
                                startAction = {
                                    PreferenceIcon(Icons.Rounded.Notifications, masterEditable)
                                },
                            )
                            // 停留时长：只对不滚动的短通知生效，长通知滚完就收。
                            RemoteDpSliderPreference(
                                icon = Icons.Rounded.Timer,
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
                                icon = Icons.Rounded.Layers,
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
                                icon = Icons.Rounded.Speed,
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
                            // 通知图标：跟随系统 / 单色图标（单色复用「单色通知」的取图，不看它的开关）。
                            ListChoicePreference(
                                title = stringResource(R.string.bubble_status_scroll_icon_title),
                                icon = {
                                    PreferenceIcon(
                                        Icons.Rounded.Image,
                                        masterEditable && state.settings.statusScrollEnabled,
                                    )
                                },
                                selected = state.settings.statusTickerIconMode,
                                values = StatusTickerIconMode.entries,
                                valueText = {
                                    stringResource(
                                        when (it) {
                                            StatusTickerIconMode.FollowSystem ->
                                                R.string.bubble_status_scroll_icon_system
                                            StatusTickerIconMode.Monochrome ->
                                                R.string.bubble_status_scroll_icon_mono
                                        },
                                    )
                                },
                                onSelected = { value ->
                                    onBubbleSettingsChange {
                                        it.copy(statusTickerIconMode = value)
                                    }
                                },
                                enabled = masterEditable && state.settings.statusScrollEnabled,
                                description =
                                    stringResource(R.string.bubble_status_scroll_icon_summary),
                            )
                            // 过滤列表：有名单要维护，单开二级页（与「面板过滤」同一节奏）。
                            ArrowPreference(
                                title = stringResource(R.string.status_scroll_filter_title),
                                summary = statusScrollFilterSummary(state),
                                onClick = onNavigateToStatusScrollFilter,
                                enabled = masterEditable,
                                startAction = { PreferenceIcon(Icons.Rounded.Block, masterEditable) },
                            )
                        }
                    }
                    // 来电通知：独立卡片，放在「滚动通知」下面（用户定稿）。
                    // 独立选项：不受「气泡通知 / 滚动通知 / 应用范围」影响，只看模块总开关。
                    item(key = "fullscreen_title") {
                        SectionTitle(text = stringResource(R.string.takeover_fullscreen_title))
                    }
                    item(key = "fullscreen") {
                        SettingsGroup(modifier = Modifier.fillMaxWidth()) {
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
                                    PreferenceIcon(Icons.Rounded.Block, masterEditable)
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
                BubbleTimingPage(state, goBack, onBubbleSettingsChange)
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

/** 内容浮层入口：报「贴边与否 + 停留方式」。 */
@Composable
private fun previewSummary(settings: ModuleSettingsSnapshot): String {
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

/** 过滤列表入口：报条数，没配就把作用一句话说清。 */
@Composable
private fun statusScrollFilterSummary(state: FrameworkConnectionState): String {
    val count = state.settings.statusScrollExcluded.size
    return if (count == 0) {
        stringResource(R.string.status_scroll_filter_summary)
    } else {
        stringResource(R.string.status_scroll_filter_entry_on, count)
    }
}
