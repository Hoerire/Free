package io.github.hoerire.free.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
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
import io.github.hoerire.free.config.StatusTickerIconMode
import io.github.hoerire.free.framework.FrameworkConnectionState
import io.github.hoerire.free.platform.coloros.ColorOsPlatform
import io.github.hoerire.free.platform.coloros.ColorOsSupportPolicy
import io.github.hoerire.free.ui.component.ArrowPreference
import io.github.hoerire.free.ui.component.ListChoicePreference
import io.github.hoerire.free.ui.component.PreferenceIcon
import io.github.hoerire.free.ui.component.SectionTitle
import io.github.hoerire.free.ui.component.SettingsGroup
import io.github.hoerire.free.ui.component.SupportNoticeRow
import io.github.hoerire.free.ui.component.SwitchPreference
import io.github.hoerire.free.ui.shell.LocalFreeTabBarVisibility
import io.github.hoerire.free.ui.theme.FreeTokens
import io.github.hoerire.free.ui.component.FreeIcons

/**
 * 灵动通知：按域切成四片卡片——滚动通知 / 气泡通知 / 来电通知 / 状态图标，
 * 每片自带标题，直接在本页展开，不再经过中间入口。
 *
 * 气泡的细分设置（应用 / 外观 / 停留；内容浮层收在「气泡停留」内）仍是本页的二级页；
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
    val bubbleEditable = masterEditable && state.settings.bubbleEnabled
    // 外观、停留时长、内容卡是气泡与即时建议**共用**的设置：
    // 关掉「气泡通知」但还开着即时建议时，这些项必须仍可改，否则建议只能用默认外观。
    val sharedEditable =
        masterEditable && (state.settings.bubbleEnabled || state.settings.suggestionsEnabled)
    // 滚动通知的单色图标样式仅 ColorOS 17+ 可用；通知本身与滚动功能在 15/16/17 均可用。
    val monoIconSupported =
        ColorOsSupportPolicy.monoIconSupported(ColorOsPlatform.support)
    val tickerIconEditable =
        masterEditable && state.settings.statusScrollEnabled && monoIconSupported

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
                            // 停留时长：只对不滚动的短通知生效，长通知滚完就收。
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
                    // 气泡通知：气泡开关与「接管横幅」都只作用于白名单应用，所以排在应用范围之前。
                    item(key = "bubble") {
                        SettingsSection(title = stringResource(R.string.bubble_feature_title)) {
                            SwitchPreference(
                                checked = state.settings.bubbleEnabled,
                                onCheckedChange = { value ->
                                    onBubbleSettingsChange { it.copy(bubbleEnabled = value) }
                                },
                                title = stringResource(R.string.bubble_enabled_title),
                                summary = stringResource(R.string.bubble_enabled_summary),
                                enabled = masterEditable,
                                startAction = {
                                    PreferenceIcon(FreeIcons.Notifications, masterEditable)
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
                                startAction = { PreferenceIcon(FreeIcons.Banner, bubbleEditable) },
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
                                startAction = { PreferenceIcon(FreeIcons.Widgets, bubbleEditable) },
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
                        }
                    }
                    // 来电与即时建议：都靠气泡窗口呈现，所以并成一片。
                    // 两者都不看「气泡通知」开关与白名单，只看模块总开关与自己的开关。
                    item(key = "takeover") {
                        SettingsSection(title = stringResource(R.string.notifications_group_takeover)) {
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
                                // 即时建议是独立功能：气泡通知关掉时仍要能进这个页面改配置。
                                enabled = masterEditable,
                                startAction = {
                                    PreferenceIcon(FreeIcons.Lightbulb, masterEditable)
                                },
                            )
                        }
                    }
                    // 图标样式：只影响滚动通知的取图，跟上面几条滑条不是一类，单独成片。
                    // 单色复用「单色通知」的取图，不看那个开关。
                    item(key = "ticker_icon") {
                        SettingsSection(title = stringResource(R.string.notifications_group_icon_style)) {
                            if (!monoIconSupported) {
                                SupportNoticeRow(
                                    title = stringResource(R.string.version_unsupported_title),
                                    summary = stringResource(R.string.version_unsupported_summary),
                                )
                            }
                            ListChoicePreference(
                                title = stringResource(R.string.bubble_status_scroll_icon_title),
                                icon = {
                                    PreferenceIcon(FreeIcons.Image, tickerIconEditable)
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
                                enabled = tickerIconEditable,
                                description =
                                    if (monoIconSupported) {
                                        stringResource(R.string.bubble_status_scroll_icon_summary)
                                    } else {
                                        stringResource(R.string.version_unsupported_row_summary)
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
                    onNavigateToPreview = { navigateTo(NotificationsPage.BubblePreview) },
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
 * 标题和卡片绑在同一条里，滚动时不会出现标题还在上一屏、卡片已滑到下一屏的错位；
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
