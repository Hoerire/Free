package io.github.hoerire.free.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import io.github.hoerire.free.R
import io.github.hoerire.free.config.RadialShimmer
import io.github.hoerire.free.framework.FrameworkConnectionState
import io.github.hoerire.free.ui.component.ArrowPreference
import io.github.hoerire.free.ui.component.SettingsGroup
import io.github.hoerire.free.ui.component.PreferenceIcon
import io.github.hoerire.free.ui.component.FreeIcons
import android.app.BroadcastOptions
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.ui.component.ListChoicePreference
import io.github.hoerire.free.ui.component.SwitchPreference
import androidx.compose.ui.graphics.vector.ImageVector
import io.github.hoerire.free.theme.FreeIconSpec

/**
 * 选中特效页：选中放大滑杆、选中外顶滑杆，以及「流光特效」入口。
 *
 * 流光特效的总开关与六条参数滑杆（扫掠速度 / 弧宽 / 弧亮度 / 弧间隙 / 外发光强度 /
 * 外发光半径）在下一级 [RadialShimmerScreen]。
 */
@Composable
internal fun RadialEffectScreen(
    state: FrameworkConnectionState,
    onBack: () -> Unit,
    onRadialShimmerChange: (BubbleSettingsTransform) -> Unit,
    onNavigateToRadialShimmer: () -> Unit,
) {
    val enabled = state.settingsEditable && state.settings.enabled
    SettingsPage(
        title = stringResource(R.string.radial_effect_group_title),
        onBack = onBack,
    ) {
        item(key = "effectGroup") {
            SettingsGroup(modifier = Modifier.fillMaxWidth()) {
                // 选中放大：默认 0（关闭），需要时自行调整；只作用于选中的那一格。
                RemoteDpSliderPreference(
                    icon = FreeIcons.ZoomIn,
                    confirmedValue = state.settings.radialShimmer.selectionScalePercent,
                    isUpdating = state.isUpdating,
                    enabled = enabled,
                    title = stringResource(R.string.radial_shimmer_scale_title),
                    summary = stringResource(R.string.radial_shimmer_scale_summary),
                    minDp = RadialShimmer.SELECTION_SCALE_RANGE.first,
                    maxDp = RadialShimmer.SELECTION_SCALE_RANGE.last,
                    coerceDp = {
                        it.coerceIn(
                            RadialShimmer.SELECTION_SCALE_RANGE.first,
                            RadialShimmer.SELECTION_SCALE_RANGE.last,
                        )
                    },
                    onPreviewChange = {},
                    onCommit = { value ->
                        onRadialShimmerChange { snapshot ->
                            snapshot.copy(
                                radialShimmer = snapshot.radialShimmer.copy(selectionScalePercent = value),
                            )
                        }
                    },
                    showDpUnit = false,
                )
                // 选中外顶：选中格沿半径向外顶出的比例（图标直径的百分比）。
                RemoteDpSliderPreference(
                    icon = FreeIcons.OpenInFull,
                    confirmedValue = state.settings.radialShimmer.selectedPushPercent,
                    isUpdating = state.isUpdating,
                    enabled = enabled,
                    title = stringResource(R.string.radial_selected_push_title),
                    summary = stringResource(R.string.radial_selected_push_summary),
                    minDp = RadialShimmer.SELECTED_PUSH_RANGE.first,
                    maxDp = RadialShimmer.SELECTED_PUSH_RANGE.last,
                    coerceDp = {
                        it.coerceIn(
                            RadialShimmer.SELECTED_PUSH_RANGE.first,
                            RadialShimmer.SELECTED_PUSH_RANGE.last,
                        )
                    },
                    onPreviewChange = {},
                    onCommit = { value ->
                        onRadialShimmerChange { snapshot ->
                            snapshot.copy(
                                radialShimmer = snapshot.radialShimmer.copy(selectedPushPercent = value),
                            )
                        }
                    },
                    showDpUnit = false,
                )
                // 流光特效（总开关 + 参数）收进下一级页：启用前参数置灰，避免「调整后无效果」。
                ArrowPreference(
                    title = stringResource(R.string.radial_shimmer_title),
                    summary = stringResource(R.string.radial_shimmer_summary),
                    onClick = onNavigateToRadialShimmer,
                    enabled = enabled,
                    startAction = { PreferenceIcon(FreeIcons.AutoAwesome, enabled) },
                )
            }
        }
    }
}

/**
 * 底角手势的二级页面。
 *
 * 整页共 11 项：启用交互、保持挂起、底角应用、隐藏更多、触发位置、触发范围、命中范围、
 * 外观细节入口，以及横屏模式/游戏模式/屏蔽键盘三项暂停开关。
 * 尺寸、时长和背景参数集中于「外观细节」页，「选中特效」也由该页进入，避免入口重复。
 * 三项暂停开关走共享手势环境闸门，同时对返回手势、桌面手势与桌面「更多」面板生效，
 * 不受「启用交互」约束。
 *
 * 拖动触发范围的滑条时，通过 [CornerRangePreview] 叠加显示当前取值，只在拖动期间存在；
 * 拖动命中范围的滑条时改为发广播，让模块把真实菜单浮层拉出来做预览（见 [RadialPreviewBroadcaster]）。
 */
@Composable
internal fun RadialSettingsScreen(
    state: FrameworkConnectionState,
    onBack: () -> Unit,
    onCornerSidesChange: (Boolean, Boolean) -> Unit,
    onCornerTriggerRangeChange: (Int) -> Unit,
    onRadialHitRangeChange: (Int) -> Unit,

    onRadialInteractionEnabledChange: (Boolean) -> Unit,
    onRadialKeepOpenChange: (Boolean) -> Unit,
    onRadialHideMoreChange: (Boolean) -> Unit,
    onPauseInLandscapeChange: (Boolean) -> Unit,
    onPauseInGameModeChange: (Boolean) -> Unit,
    onPauseInKeyboardChange: (Boolean) -> Unit,
    onNavigateToPinnedApps: () -> Unit,
    onNavigateToRadialSize: () -> Unit,
) {
    val enabled = state.settingsEditable && state.settings.enabled
    // 「启用交互」关闭时底角菜单相关项置灰（参数保留）；暂停开关走共享闸门，只跟 enabled。
    val rowEnabled = enabled && state.settings.radialInteractionEnabled
    var cornerRangePreviewDp by remember { mutableStateOf<Int?>(null) }
    // 命中范围的预览不经页面内叠图，改由 system_server 拉出真实菜单浮层。
    val context = LocalContext.current
    val previewBroadcaster = remember(context) { RadialPreviewBroadcaster(context) }
    // 拖动中离开页面或返回时补发一条 END：否则浮层需等 5 秒超时才收起。
    DisposableEffect(previewBroadcaster) {
        onDispose { previewBroadcaster.end() }
    }
    val left = state.settings.leftCornerEnabled
    val right = state.settings.rightCornerEnabled
    val sideIndex =
        when {
            left && !right -> 1
            !left && right -> 2
            else -> 0
        }
    val appsSummary =
        when {
            // 没有固定项时菜单里只有「更多」入口。
            state.settings.pinnedTargets.isEmpty() -> stringResource(R.string.radial_apps_empty_summary)
            else -> stringResource(R.string.radial_apps_count_summary, state.settings.pinnedTargets.size)
        }
    val sideItems =
        listOf(
            stringResource(R.string.corner_trigger_side_both),
            stringResource(R.string.corner_trigger_side_left),
            stringResource(R.string.corner_trigger_side_right),
        )

    // 预览层必须叠在页面之上：作为同级普通子项参与布局时，
    // 拖动滑条使预览出现或消失会推动整页，表现为「整页突然下移」。
    Box(modifier = Modifier.fillMaxSize()) {
    SettingsPage(
        title = stringResource(R.string.radial_settings_title),
        onBack = onBack,
        showBack = false,
    ) {
        // 整页只有一个卡片：十一项都是同一层级的开关或入口，再分四段会让页面被标题切成碎片。
        item(key = "radialSettings") {
            SettingsGroup(modifier = Modifier.fillMaxWidth()) {
                // 总开关置于最上方：不需要菜单时直接关闭，下方配置全部保留。
                SwitchPreference(
                    checked = state.settings.radialInteractionEnabled,
                    onCheckedChange = onRadialInteractionEnabledChange,
                    title = stringResource(R.string.radial_interaction_title),
                    summary = stringResource(R.string.radial_interaction_summary),
                    enabled = enabled,
                    startAction = { PreferenceIcon(FreeIcons.TouchApp, enabled) },
                )
                SwitchPreference(
                    checked = state.settings.radialKeepOpen,
                    onCheckedChange = onRadialKeepOpenChange,
                    title = stringResource(R.string.radial_keep_open_title),
                    summary = stringResource(R.string.radial_keep_open_summary),
                    enabled = rowEnabled,
                    startAction = { PreferenceIcon(FreeIcons.PushPin, rowEnabled) },
                )
                ArrowPreference(
                    title = stringResource(R.string.radial_apps_title),
                    summary = appsSummary,
                    onClick = onNavigateToPinnedApps,
                    enabled = rowEnabled,
                    startAction = { PreferenceIcon(FreeIcons.Apps, rowEnabled) },
                )
                SwitchPreference(
                    checked = state.settings.radialHideMore,
                    onCheckedChange = onRadialHideMoreChange,
                    title = stringResource(R.string.radial_hide_more_title),
                    summary = stringResource(R.string.radial_hide_more_summary),
                    enabled = rowEnabled,
                    startAction = { PreferenceIcon(FreeIcons.VisibilityOff, rowEnabled) },
                )
                ListChoicePreference(
                    title = stringResource(R.string.corner_trigger_side_title),
                    icon = { PreferenceIcon(FreeIcons.SwipeRight, rowEnabled) },
                    selected = sideIndex,
                    values = sideItems.indices.toList(),
                    valueText = { sideItems[it] },
                    onSelected = { index ->
                        when (index) {
                            0 -> onCornerSidesChange(true, true)
                            1 -> onCornerSidesChange(true, false)
                            2 -> onCornerSidesChange(false, true)
                        }
                    },
                    enabled = rowEnabled,
                )
                RemoteDpSliderPreference(
                    icon = FreeIcons.Straighten,
                    confirmedValue = state.settings.cornerTriggerRangeDp,
                    isUpdating = state.isUpdating,
                    enabled = rowEnabled,
                    title = stringResource(R.string.corner_trigger_range_title),
                    summary = stringResource(R.string.corner_trigger_range_summary),
                    minDp = ModulePreferences.MIN_CORNER_TRIGGER_RANGE_DP,
                    maxDp = ModulePreferences.MAX_CORNER_TRIGGER_RANGE_DP,
                    coerceDp = ModulePreferences::coerceCornerTriggerRangeDp,
                    onPreviewChange = { cornerRangePreviewDp = it },
                    onCommit = onCornerTriggerRangeChange,
                )
                // 命中范围是判定参数，与触发范围同类：两者共同决定「能否命中、命中是否生效」。
                RemoteDpSliderPreference(
                    icon = FreeIcons.Adjust,
                    confirmedValue = state.settings.radialHitRangeDp,
                    isUpdating = state.isUpdating,
                    enabled = rowEnabled,
                    title = stringResource(R.string.radial_hit_range_title),
                    summary = stringResource(R.string.radial_hit_range_summary),
                    minDp = ModulePreferences.MIN_RADIAL_HIT_RANGE_DP,
                    maxDp = ModulePreferences.MAX_RADIAL_HIT_RANGE_DP,
                    coerceDp = ModulePreferences::coerceRadialHitRangeDp,
                    // 拖动时让模块把真实菜单浮层拉出来，并在每格图标外画命中半径。
                    onPreviewChange = { previewDp ->
                        if (previewDp == null) {
                            previewBroadcaster.end()
                        } else {
                            previewBroadcaster.preview(previewDp)
                        }
                    },
                    onCommit = {
                        previewBroadcaster.end()
                        onRadialHitRangeChange(it)
                    },
                )
                ArrowPreference(
                    title = stringResource(R.string.radial_size_page_title),
                    summary = stringResource(R.string.radial_size_entry_summary),
                    onClick = onNavigateToRadialSize,
                    enabled = rowEnabled,
                    startAction = { PreferenceIcon(FreeIcons.CenterFocusStrong, rowEnabled) },
                )
                // 三项暂停走共享手势环境闸门（返回手势/桌面手势/「更多」面板同样受控），
                // 不受「启用交互」约束，因此只随模块总开关与可编辑状态置灰。
                SwitchPreference(
                    checked = state.settings.pauseInLandscape,
                    onCheckedChange = onPauseInLandscapeChange,
                    title = stringResource(R.string.pause_in_landscape_title),
                    summary = stringResource(R.string.pause_in_landscape_summary),
                    enabled = enabled,
                    startAction = { PreferenceIcon(FreeIcons.ScreenRotation, enabled) },
                )
                SwitchPreference(
                    checked = state.settings.pauseInGameMode,
                    onCheckedChange = onPauseInGameModeChange,
                    title = stringResource(R.string.pause_in_game_mode_title),
                    summary = stringResource(R.string.pause_in_game_mode_summary),
                    enabled = enabled,
                    startAction = { PreferenceIcon(FreeIcons.SportsEsports, enabled) },
                )
                SwitchPreference(
                    checked = state.settings.pauseInKeyboard,
                    onCheckedChange = onPauseInKeyboardChange,
                    title = stringResource(R.string.pause_in_keyboard_title),
                    summary = stringResource(R.string.pause_in_keyboard_summary),
                    enabled = enabled,
                    startAction = { PreferenceIcon(FreeIcons.Keyboard, enabled) },
                )
            }
        }
    }
    cornerRangePreviewDp?.let { rangeDp ->
        CornerRangePreview(
            rangeDp = rangeDp,
            leftEnabled = left,
            rightEnabled = right,
        )
    }
    }
}

/**
 * 「命中范围」拖动预览的广播发送器。
 *
 * 接收方是 system_server 里的预览接收器（见 ColorOsFreeformReceivers），
 * 它按 action 过滤并按发起方 uid 校验。定向包名不能写模块自己的包名：系统进程注册的
 * 定向到 io.github.hoerire.free 的广播会被包过滤丢弃。
 * 因此这里发不带包名的广播，并开启身份共享让接收侧能拿到 uid。
 */
private class RadialPreviewBroadcaster(
    private val context: Context,
) {
    private val options =
        BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle()

    /** 上一帧预览广播的时间：滑动回调远密于 60ms，节流后避免刷屏。 */
    private var lastPreviewAt = 0L

    fun preview(hitRangeDp: Int) {
        val now = SystemClock.uptimeMillis()
        if (now - lastPreviewAt < RADIAL_PREVIEW_BROADCAST_INTERVAL_MS) return
        lastPreviewAt = now
        runCatching {
            context.sendBroadcast(
                Intent(ModulePreferences.ACTION_RADIAL_PREVIEW)
                    .putExtra(ModulePreferences.EXTRA_RADIAL_HIT_RANGE_DP, hitRangeDp)
                    // 拖动期间要求立刻送达：走前台广播队列，不等后台调度。
                    .addFlags(Intent.FLAG_RECEIVER_FOREGROUND),
                null,
                options,
            )
        }
    }

    fun end() {
        lastPreviewAt = 0L
        runCatching {
            context.sendBroadcast(
                Intent(ModulePreferences.ACTION_RADIAL_PREVIEW_END)
                    .addFlags(Intent.FLAG_RECEIVER_FOREGROUND),
                null,
                options,
            )
        }
    }
}

/** 拖动预览广播的最小间隔：约 60ms，视觉上连续，又不至于每帧一条广播。 */
private const val RADIAL_PREVIEW_BROADCAST_INTERVAL_MS = 60L

/**
 * 流光特效页：「启用特效」开关 + 六条参数滑杆。
 *
 * 上方「启用特效」开关控制整组参数是否生效，开关本身始终可点击；未启用时下方六条
 * 参数滑杆（扫掠速度、弧宽、弧亮度、弧间隙、外发光强度、外发光半径）整组置灰，
 * 避免「调整后无效果」。默认关闭（见 ModulePreferences.DEFAULT_RADIAL_SHIMMER_ENABLED）。
 */
@Composable
internal fun RadialShimmerScreen(
    state: FrameworkConnectionState,
    onBack: () -> Unit,
    onRadialShimmerEnabledChange: (Boolean) -> Unit,
    onRadialShimmerChange: (BubbleSettingsTransform) -> Unit,
) {
    val enabled = state.settingsEditable && state.settings.enabled
    val shimmerEnabled = state.settings.radialShimmerEnabled
    val paramsEnabled = enabled && shimmerEnabled
    SettingsPage(
        title = stringResource(R.string.radial_shimmer_title),
        onBack = onBack,
    ) {
        item(key = "shimmerParams") {
            SettingsGroup(modifier = Modifier.fillMaxWidth()) {
                SwitchPreference(
                    checked = shimmerEnabled,
                    onCheckedChange = onRadialShimmerEnabledChange,
                    title = stringResource(R.string.radial_shimmer_enabled_title),
                    summary = stringResource(R.string.radial_shimmer_enabled_summary),
                    // 总开关本身始终可点击：参数可用性由其决定；该项若被禁用，将无法重新开启。
                    enabled = enabled,
                    startAction = { PreferenceIcon(FreeIcons.AutoAwesome, enabled && shimmerEnabled) },
                )
                val shimmer = state.settings.radialShimmer
                ShimmerSlider(
                    title = stringResource(R.string.radial_shimmer_speed_title),
                    summary = stringResource(R.string.radial_shimmer_speed_summary),
                    icon = FreeIcons.Speed,
                    value = shimmer.speedDegPerSecond,
                    range = RadialShimmer.SPEED_RANGE,
                    enabled = paramsEnabled,
                    isUpdating = state.isUpdating,
                    onCommit = { value ->
                        onRadialShimmerChange { snapshot ->
                            snapshot.copy(radialShimmer = snapshot.radialShimmer.copy(speedDegPerSecond = value))
                        }
                    },
                )
                ShimmerSlider(
                    title = stringResource(R.string.radial_shimmer_arc_width_title),
                    summary = stringResource(R.string.radial_shimmer_arc_width_summary),
                    icon = FreeIcons.Straighten,
                    value = shimmer.arcWidthPercent,
                    range = RadialShimmer.ARC_WIDTH_RANGE,
                    enabled = paramsEnabled,
                    isUpdating = state.isUpdating,
                    onCommit = { value ->
                        onRadialShimmerChange { snapshot ->
                            snapshot.copy(radialShimmer = snapshot.radialShimmer.copy(arcWidthPercent = value))
                        }
                    },
                )
                ShimmerSlider(
                    title = stringResource(R.string.radial_shimmer_arc_alpha_title),
                    summary = stringResource(R.string.radial_shimmer_arc_alpha_summary),
                    icon = FreeIcons.Opacity,
                    value = shimmer.arcAlphaPercent,
                    range = RadialShimmer.PERCENT_RANGE,
                    enabled = paramsEnabled,
                    isUpdating = state.isUpdating,
                    onCommit = { value ->
                        onRadialShimmerChange { snapshot ->
                            snapshot.copy(radialShimmer = snapshot.radialShimmer.copy(arcAlphaPercent = value))
                        }
                    },
                )
                ShimmerSlider(
                    title = stringResource(R.string.radial_shimmer_arc_gap_title),
                    summary = stringResource(R.string.radial_shimmer_arc_gap_summary),
                    icon = FreeIcons.SpaceBar,
                    value = shimmer.arcGapPercent,
                    range = RadialShimmer.ARC_GAP_RANGE,
                    enabled = paramsEnabled,
                    isUpdating = state.isUpdating,
                    onCommit = { value ->
                        onRadialShimmerChange { snapshot ->
                            snapshot.copy(radialShimmer = snapshot.radialShimmer.copy(arcGapPercent = value))
                        }
                    },
                )
                ShimmerSlider(
                    title = stringResource(R.string.radial_shimmer_glow_alpha_title),
                    summary = stringResource(R.string.radial_shimmer_glow_alpha_summary),
                    icon = FreeIcons.Flare,
                    value = shimmer.glowAlphaPercent,
                    range = RadialShimmer.PERCENT_RANGE,
                    enabled = paramsEnabled,
                    isUpdating = state.isUpdating,
                    onCommit = { value ->
                        onRadialShimmerChange { snapshot ->
                            snapshot.copy(radialShimmer = snapshot.radialShimmer.copy(glowAlphaPercent = value))
                        }
                    },
                )
                ShimmerSlider(
                    title = stringResource(R.string.radial_shimmer_glow_radius_title),
                    summary = stringResource(R.string.radial_shimmer_glow_radius_summary),
                    icon = FreeIcons.BlurCircular,
                    value = shimmer.glowRadiusPercent,
                    range = RadialShimmer.GLOW_RADIUS_RANGE,
                    enabled = paramsEnabled,
                    isUpdating = state.isUpdating,
                    onCommit = { value ->
                        onRadialShimmerChange { snapshot ->
                            snapshot.copy(radialShimmer = snapshot.radialShimmer.copy(glowRadiusPercent = value))
                        }
                    },
                )
            }
        }
    }
}

/** 流光参数滑杆：区间与提交都交给上层，读值即参数本身。 */
@Composable
private fun ShimmerSlider(
    title: String,
    summary: String,
    icon: FreeIconSpec,
    value: Int,
    range: IntRange,
    enabled: Boolean,
    isUpdating: Boolean,
    onCommit: (Int) -> Unit,
) {
    RemoteDpSliderPreference(
        icon = icon,
        confirmedValue = value,
        isUpdating = isUpdating,
        enabled = enabled,
        title = title,
        summary = summary,
        minDp = range.first,
        maxDp = range.last,
        coerceDp = { it.coerceIn(range.first, range.last) },
        onPreviewChange = {},
        onCommit = onCommit,
        showDpUnit = false,
    )
}

/**
 * 外观细节页：图标大小、菜单大小、背景遮罩、展开/收回时长五条滑杆，以及「选中特效」入口。
 *
 * 命中范围属于判定参数，放在上一级「底角手势」页与「触发范围」相邻，不在这里。
 * 本页只有滑条与下级页入口，没有叠加预览：数值直接提交，行内说明写清单位即可。
 */
@Composable
internal fun RadialSizeScreen(
    state: FrameworkConnectionState,
    onBack: () -> Unit,
    onRadialIconSizeChange: (Int) -> Unit,
    onRadialRadiusPercentChange: (Int) -> Unit,
    onBackdropLevelChange: (Int) -> Unit,
    onRadialExpandDurationChange: (Int) -> Unit,
    onRadialRetractDurationChange: (Int) -> Unit,
    onNavigateToRadialEffect: () -> Unit,
) {
    val enabled = state.settingsEditable && state.settings.enabled

    SettingsPage(
        title = stringResource(R.string.radial_size_page_title),
        onBack = onBack,
    ) {
        item(key = "sizeGroup") {
            SettingsGroup(modifier = Modifier.fillMaxWidth()) {
                RemoteDpSliderPreference(
                    icon = FreeIcons.Apps,
                    confirmedValue = state.settings.radialIconSizeDp,
                    isUpdating = state.isUpdating,
                    enabled = enabled,
                    title = stringResource(R.string.radial_icon_size_title),
                    summary = stringResource(R.string.radial_icon_size_summary),
                    minDp = ModulePreferences.MIN_RADIAL_ICON_SIZE_DP,
                    maxDp = ModulePreferences.MAX_RADIAL_ICON_SIZE_DP,
                    coerceDp = ModulePreferences::coerceRadialIconSizeDp,
                    onPreviewChange = {},
                    onCommit = onRadialIconSizeChange,
                )
                RemoteDpSliderPreference(
                    icon = FreeIcons.ZoomOutMap,
                    confirmedValue = state.settings.radialRadiusPercent,
                    isUpdating = state.isUpdating,
                    enabled = enabled,
                    title = stringResource(R.string.radial_radius_title),
                    summary = stringResource(R.string.radial_radius_summary),
                    minDp = ModulePreferences.MIN_RADIAL_RADIUS_PERCENT,
                    maxDp = ModulePreferences.MAX_RADIAL_RADIUS_PERCENT,
                    coerceDp = ModulePreferences::coerceRadialRadiusPercent,
                    onPreviewChange = {},
                    onCommit = onRadialRadiusPercentChange,
                    showDpUnit = false,
                )
                RemoteDpSliderPreference(
                    icon = FreeIcons.BlurCircular,
                    confirmedValue = state.settings.backdropLevel,
                    isUpdating = state.isUpdating,
                    enabled = enabled,
                    title = stringResource(R.string.radial_backdrop_title),
                    summary = stringResource(R.string.radial_backdrop_summary),
                    minDp = ModulePreferences.MIN_BACKDROP_LEVEL,
                    maxDp = ModulePreferences.MAX_BACKDROP_LEVEL,
                    coerceDp = ModulePreferences::coerceBackdropLevel,
                    onPreviewChange = {},
                    onCommit = onBackdropLevelChange,
                    showDpUnit = false,
                )
                RemoteDpSliderPreference(
                    icon = FreeIcons.UnfoldMore,
                    confirmedValue = state.settings.radialExpandDurationMs,
                    isUpdating = state.isUpdating,
                    enabled = enabled,
                    title = stringResource(R.string.radial_expand_duration_title),
                    summary = stringResource(R.string.radial_expand_duration_summary),
                    minDp = ModulePreferences.MIN_RADIAL_DURATION_MS,
                    maxDp = ModulePreferences.MAX_RADIAL_DURATION_MS,
                    coerceDp = ModulePreferences::coerceRadialExpandDurationMs,
                    valueUnitRes = R.string.ms_value,
                    onPreviewChange = {},
                    onCommit = onRadialExpandDurationChange,
                )
                RemoteDpSliderPreference(
                    icon = FreeIcons.UnfoldLess,
                    confirmedValue = state.settings.radialRetractDurationMs,
                    isUpdating = state.isUpdating,
                    enabled = enabled,
                    title = stringResource(R.string.radial_retract_duration_title),
                    summary = stringResource(R.string.radial_retract_duration_summary),
                    minDp = ModulePreferences.MIN_RADIAL_DURATION_MS,
                    maxDp = ModulePreferences.MAX_RADIAL_DURATION_MS,
                    coerceDp = ModulePreferences::coerceRadialRetractDurationMs,
                    valueUnitRes = R.string.ms_value,
                    onPreviewChange = {},
                    onCommit = onRadialRetractDurationChange,
                )
                ArrowPreference(
                    title = stringResource(R.string.radial_effect_group_title),
                    summary = stringResource(R.string.radial_effect_entry_summary),
                    onClick = onNavigateToRadialEffect,
                    enabled = enabled,
                    startAction = { PreferenceIcon(FreeIcons.AutoAwesome, enabled) },
                )
            }
        }
    }
}
