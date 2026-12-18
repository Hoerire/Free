package io.github.hoerire.free.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.hoerire.free.R
import io.github.hoerire.free.apps.SelectableEntry
import io.github.hoerire.free.bubble.CloneApp
import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.framework.FrameworkConnectionState
import io.github.hoerire.free.ui.component.AppEntryIconShape
import io.github.hoerire.free.ui.component.AppEntryRemoveButton
import io.github.hoerire.free.ui.component.AppEntryRow
import io.github.hoerire.free.ui.component.ArrowPreference
import io.github.hoerire.free.ui.component.BasicComponent
import io.github.hoerire.free.ui.component.FreeBottomSheet
import io.github.hoerire.free.ui.component.FreeTextField
import io.github.hoerire.free.ui.component.PreferenceIcon
import io.github.hoerire.free.ui.component.SettingsGroup
import io.github.hoerire.free.ui.component.SwitchPreference
import io.github.hoerire.free.ui.theme.FreeUI
import io.github.hoerire.free.ui.component.FreeIcon
import io.github.hoerire.free.ui.component.FreeIcons
import io.github.hoerire.free.ui.component.FreeText

/** 气泡设置的写入口：页面只描述“下一个快照长什么样”。 */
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
    // 「应用范围」不跟「气泡通知」开关绑定：气泡关掉时仍可维护名单（即时建议等也读这份配置）。
    val bubbleEditable = state.settingsEditable && settings.enabled
    val appByPackage = remember(apps) { apps.associateBy(SelectableEntry::pkg) }
    val cloneByKey = remember(clones) { clones.associateBy(CloneApp::key) }
    val cloneIndexByKey =
        remember(clones) {
            clones
                .groupBy(CloneApp::packageName)
                .flatMap { (_, group) ->
                    group.sortedBy(CloneApp::userId).mapIndexed { index, clone ->
                        clone.key to (index + 1)
                    }
                }
                .toMap()
        }
    LaunchedEffect(Unit) { onRefreshClones() }
    // 主应用与分身合成一组：数据仍分两个键，界面上按「主应用在前、分身在后」排，
    // 分身行带角标区分。这样加应用只在页尾增长，不会把上面的开关顶走。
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
            SettingsGroup(modifier = Modifier.fillMaxWidth()) {
                // 「添加应用」固定排在最上面：名单再长也不用滚到底部去找。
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
                            onSettingsChange {
                                it.copy(bubbleWhitelist = settings.bubbleWhitelist - packageName)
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
                                    bubbleCloneWhitelist = settings.bubbleCloneWhitelist - key,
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
    }
}

@Composable
internal fun BubbleAppearancePage(
    state: FrameworkConnectionState,
    onBack: () -> Unit,
    onSettingsChange: (transform: BubbleSettingsTransform) -> Unit,
) {
    val settings = state.settings
    val bubbleEditable =
        state.settingsEditable && settings.enabled &&
            (settings.bubbleActive || settings.suggestionsEnabled)
    SettingsPage(title = stringResource(R.string.bubble_group_appearance), onBack = onBack) {
        item(key = "appearance") {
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
    }
}

@Composable
internal fun BubbleTimingPage(
    state: FrameworkConnectionState,
    onBack: () -> Unit,
    onNavigateToPreview: () -> Unit,
    onSettingsChange: (transform: BubbleSettingsTransform) -> Unit,
) {
    val settings = state.settings
    val bubbleEditable =
        state.settingsEditable && settings.enabled &&
            (settings.bubbleActive || settings.suggestionsEnabled)
    // 停留时长在「只通知」模式下同样生效：该模式到点必定消失，时长是唯一的收场手段。
    val timeoutEditable =
        bubbleEditable && (settings.bubbleAutoDismiss || settings.bubbleNoticeOnly)
    // 变暗留置与贴边收起只在「到点自动收起」且未开启只通知时可配。
    val endOfStayEditable =
        bubbleEditable && settings.bubbleAutoDismiss && !settings.bubbleNoticeOnly
    SettingsPage(title = stringResource(R.string.bubble_group_timing), onBack = onBack) {
        item(key = "timing") {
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
                                // 两种到点行为互斥：开了变暗就不再直接消失。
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
                // 只通知：气泡不接收触摸，点按与拖动直接穿透到下层应用。
                // 与上面三项各自独立——开启后到点一律直接消失，另两种到点处理不再参与。
                SwitchPreference(
                    checked = settings.bubbleNoticeOnly,
                    onCheckedChange = { value ->
                        onSettingsChange { it.copy(bubbleNoticeOnly = value) }
                    },
                    title = stringResource(R.string.bubble_notice_only_title),
                    summary = stringResource(R.string.bubble_notice_only_summary),
                    enabled = bubbleEditable,
                    startAction = { PreferenceIcon(FreeIcons.Notifications, bubbleEditable) },
                )
                // 内容浮层：从气泡通知总览移入「气泡停留」二级页，保持独立三级页与原有设置键。
                ArrowPreference(
                    title = stringResource(R.string.bubble_group_preview),
                    summary = previewSummary(settings),
                    onClick = onNavigateToPreview,
                    enabled = bubbleEditable,
                    startAction = {
                        PreferenceIcon(FreeIcons.ContentCopy, bubbleEditable)
                    },
                )
            }
        }
    }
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

@Composable
internal fun BubblePreviewPage(
    state: FrameworkConnectionState,
    onBack: () -> Unit,
    onSettingsChange: (transform: BubbleSettingsTransform) -> Unit,
) {
    val settings = state.settings
    val bubbleEditable =
        state.settingsEditable && settings.enabled &&
            (settings.bubbleActive || settings.suggestionsEnabled)
    SettingsPage(title = stringResource(R.string.bubble_group_preview), onBack = onBack) {
        item(key = "preview") {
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
    }
}

@Composable
internal fun BubbleSuggestionsPage(
    state: FrameworkConnectionState,
    onBack: () -> Unit,
    onSettingsChange: (transform: BubbleSettingsTransform) -> Unit,
) {
    val settings = state.settings
    // 即时建议与气泡通知独立：关掉「气泡通知」后仍可在这里改建议的配置。
    val suggestionEditable = state.settingsEditable && settings.enabled
    SettingsPage(title = stringResource(R.string.bubble_group_suggestions), onBack = onBack) {
        item(key = "suggestions") {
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
    }
}

@Composable
private fun BubbleAddedRow(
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

@Composable
private fun BubbleAppIcon(icon: android.graphics.Bitmap?, cloneNumber: Int) {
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
            clones
                .groupBy(CloneApp::packageName)
                .flatMap { (_, group) ->
                    group.sortedBy(CloneApp::userId).mapIndexed { index, clone ->
                        clone.key to (index + 1)
                    }
                }
                .toMap()
        }
    FreeBottomSheet(
        show = true,
        title = stringResource(R.string.bubble_add_app),
        onDismissRequest = onDismiss,
    ) {
        Column(modifier = Modifier.fillMaxWidth().fillMaxHeight(0.85f)) {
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
            // 主应用与分身列在同一张表里：主应用按名称排在前，分身带角标排在后面。
            val mainCandidates =
                remember(apps, query) {
                    apps
                        .filter { it.pkg != "io.github.hoerire.free" }
                        .filter {
                            query.isBlank() ||
                                it.title.contains(query, ignoreCase = true) ||
                                it.pkg.contains(query, ignoreCase = true)
                        }
                        .sortedBy { it.title }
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
                    // 分身是异步扫出来的；没有就直接说明，避免看起来「加了却没出现」。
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
