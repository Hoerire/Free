package io.github.hoerire.free.ui.screen.radial

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import io.github.hoerire.free.R
import io.github.hoerire.free.config.RadialShimmer
import io.github.hoerire.free.framework.FrameworkConnectionState
import io.github.hoerire.free.platform.coloros.core.ColorOsPlatform
import io.github.hoerire.free.ui.component.ArrowPreference
import io.github.hoerire.free.ui.component.SettingsGroup
import io.github.hoerire.free.ui.component.SettingsSection
import io.github.hoerire.free.ui.component.PreferenceIcon
import io.github.hoerire.free.ui.component.FreeIcons
import io.github.hoerire.free.ui.component.SupportNoticeRow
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
import io.github.hoerire.free.theme.FreeIconSpec
import io.github.hoerire.free.ui.screen.notification.BubbleSettingsTransform
import io.github.hoerire.free.ui.screen.system.CornerRangePreview
import io.github.hoerire.free.ui.screen.system.RemoteDpSliderPreference
import io.github.hoerire.free.ui.navigation.SettingsPage
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import io.github.hoerire.free.apps.repository.SelectableEntry
import io.github.hoerire.free.apps.repository.SidebarCatalogState
import io.github.hoerire.free.apps.repository.SidebarCatalogStatus
import io.github.hoerire.free.config.PinnedTarget
import io.github.hoerire.free.config.PinnedTargetCodec
import io.github.hoerire.free.theme.AppEntryIconShape
import io.github.hoerire.free.theme.FreeText
import io.github.hoerire.free.theme.FreeTokens
import io.github.hoerire.free.theme.FreeUI
import io.github.hoerire.free.ui.component.AppEntryRemoveButton
import io.github.hoerire.free.ui.component.BasicComponent
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap
import io.github.hoerire.free.bubble.clone.CloneApp
import io.github.hoerire.free.config.RadialGroup
import io.github.hoerire.free.config.RadialGroupSide
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import io.github.hoerire.free.logic.radial.PinnedAppsGroup
import io.github.hoerire.free.ui.component.AppEntryRow
import io.github.hoerire.free.ui.component.FreeBottomSheet
import io.github.hoerire.free.ui.component.FreeTextField
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.runtime.mutableFloatStateOf
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.github.hoerire.free.logic.radial.PinnedAppsDragOrder
import io.github.hoerire.free.logic.radial.PinnedAppsListRules
import io.github.hoerire.free.ui.screen.system.ScreenHorizontalMargin
import io.github.hoerire.free.ui.screen.system.ScreenContentMaxWidth

/** 底角手势支持 ColorOS 15 及以上；低于 15 或非 ColorOS 不支持。 */
private fun cornerGestureSupported(): Boolean = ColorOsPlatform.isCornerGestureSupported

/**
 * 底角手势各页共用的版本提示：低于 ColorOS 15 / 非 ColorOS 时置顶显示「仅支持 ColorOS 15 及以上系统」。
 */
@Composable
private fun CornerGestureRequiredNotice(supported: Boolean) {
    if (!supported) {
        SupportNoticeRow(
            title = stringResource(R.string.version_unsupported_title),
            summary = stringResource(R.string.version_unsupported_coloros15_summary),
        )
    }
}

/**
 * 选中特效页：选中放大滑杆、选中外顶滑杆，以及「流光特效」入口。
 *
 * 流光特效的总开关与六条参数滑杆（扫掠速度 / 弧宽 / 弧亮度 / 弧间隙 / 外发光强度 /
 * 外发光半径）在下一级 [RadialShimmerScreen]。
 */
@Composable
internal fun RadialEffectScreen(
    state: FrameworkConnectionState,
    /** 本页是否为当前顶层路由：只有为 true 时才接管返回键。 */
    active: Boolean,
    onBack: () -> Unit,
    onRadialShimmerChange: (BubbleSettingsTransform) -> Unit,
    onNavigateToRadialShimmer: () -> Unit,
) {
    BackHandler(enabled = active, onBack = onBack)
    val cornerSupported = cornerGestureSupported()
    val enabled = cornerSupported && state.settingsEditable && state.settings.enabled
    SettingsPage(
        title = stringResource(R.string.radial_effect_group_title),
        onBack = onBack,
    ) {
        item(key = "effectGroup") {
            SettingsGroup(modifier = Modifier.fillMaxWidth()) {
                CornerGestureRequiredNotice(cornerSupported)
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
 * 整页共 8 项，分为扇形菜单与扇形参数两组：启用交互、保持挂起、底角应用、隐藏更多；
 * 触发位置、识别范围入口、场景屏蔽入口、外观细节入口。
 * 触发范围与命中范围归入「识别范围」页；横屏模式/游戏模式/拉起键盘三项暂停开关归入
 * 「场景屏蔽」页；尺寸、时长和背景参数集中于「外观细节」页，「选中特效」也由该页进入，
 * 避免入口重复。
 * 三项暂停开关走共享手势环境闸门，同时对返回手势、桌面手势与桌面「更多」面板生效，
 * 不受「启用交互」约束；「场景屏蔽」入口同样只随模块总开关与可编辑状态置灰。
 */
@Composable
internal fun RadialSettingsScreen(
    state: FrameworkConnectionState,
    onBack: () -> Unit,
    onCornerSidesChange: (Boolean, Boolean) -> Unit,
    onRadialInteractionEnabledChange: (Boolean) -> Unit,
    onRadialKeepOpenChange: (Boolean) -> Unit,
    onRadialHideMoreChange: (Boolean) -> Unit,
    onNavigateToPinnedApps: () -> Unit,
    onNavigateToRadialRange: () -> Unit,
    onNavigateToRadialSceneBlock: () -> Unit,
    onNavigateToRadialSize: () -> Unit,
) {
    val cornerSupported = cornerGestureSupported()
    // 底角手势支持 ColorOS 15+：低于 15 / 非 ColorOS 整页置灰并在页首提示版本不支持。
    val enabled = cornerSupported && state.settingsEditable && state.settings.enabled
    // 「启用交互」关闭时底角菜单相关项置灰（参数保留）；场景屏蔽走共享闸门，只跟 enabled。
    val rowEnabled = enabled && state.settings.radialInteractionEnabled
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

    SettingsPage(
        title = stringResource(R.string.radial_settings_title),
        onBack = onBack,
        showBack = false,
    ) {
        // 版本提示保留在页顶：底角手势仅支持 ColorOS 15+，低于 15 / 非 ColorOS 整页置灰。
        if (!cornerSupported) {
            item(key = "versionNotice") {
                SettingsSection {
                    CornerGestureRequiredNotice(false)
                }
            }
        }
        // 分组一：扇形菜单（启用交互、保持挂起、底角应用、隐藏更多）。
        item(key = "radialMenuSection") {
            SettingsSection(title = stringResource(R.string.radial_section_menu)) {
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
            }
        }
        // 分组二：扇形参数（触发位置、识别范围、场景屏蔽、外观细节）。
        item(key = "radialFanMenuSection") {
            SettingsSection(title = stringResource(R.string.radial_section_trigger)) {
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
                // 触发范围与命中范围归入「识别范围」，入口紧跟「触发位置」。
                ArrowPreference(
                    title = stringResource(R.string.radial_range_title),
                    summary = stringResource(R.string.radial_range_entry_summary),
                    onClick = onNavigateToRadialRange,
                    enabled = rowEnabled,
                    startAction = { PreferenceIcon(FreeIcons.Straighten, rowEnabled) },
                )
                // 三项暂停走共享手势环境闸门（返回手势/桌面手势/「更多」面板同样受控），
                // 不受「启用交互」约束，因此入口与页内开关都只随模块总开关与可编辑状态置灰。
                ArrowPreference(
                    title = stringResource(R.string.radial_scene_block_title),
                    summary = stringResource(R.string.radial_scene_block_entry_summary),
                    onClick = onNavigateToRadialSceneBlock,
                    enabled = enabled,
                    startAction = { PreferenceIcon(FreeIcons.ScreenRotation, enabled) },
                )
                ArrowPreference(
                    title = stringResource(R.string.radial_size_page_title),
                    summary = stringResource(R.string.radial_size_entry_summary),
                    onClick = onNavigateToRadialSize,
                    enabled = rowEnabled,
                    startAction = { PreferenceIcon(FreeIcons.CenterFocusStrong, rowEnabled) },
                )
            }
        }
    }
}

/**
 * 「识别范围」二级页：触发范围与命中范围两条滑杆。
 *
 * 拖动触发范围的滑条时，通过 [CornerRangePreview] 叠加显示当前取值，只在拖动期间存在；
 * 拖动命中范围的滑条时改为发广播，让模块把真实菜单浮层拉出来做预览（见 [RadialPreviewBroadcaster]）。
 */
@Composable
internal fun RadialRangeScreen(
    state: FrameworkConnectionState,
    /** 本页是否为当前顶层路由：只有为 true 时才接管返回键。 */
    active: Boolean,
    onBack: () -> Unit,
    onCornerTriggerRangeChange: (Int) -> Unit,
    onRadialHitRangeChange: (Int) -> Unit,
) {
    val cornerSupported = cornerGestureSupported()
    val enabled = cornerSupported && state.settingsEditable && state.settings.enabled
    // 「启用交互」关闭时底角菜单相关项置灰（参数保留）。
    val rowEnabled = enabled && state.settings.radialInteractionEnabled
    var cornerRangePreviewDp by remember { mutableStateOf<Int?>(null) }
    // 命中范围的预览不经页面内叠图，改由 system_server 拉出真实菜单浮层。
    val context = LocalContext.current
    val previewBroadcaster = remember(context) { RadialPreviewBroadcaster(context) }
    // 拖动中离开页面或返回时补发一条 END：否则浮层需等 5 秒超时才收起。
    DisposableEffect(previewBroadcaster) {
        onDispose { previewBroadcaster.end() }
    }
    BackHandler(enabled = active, onBack = onBack)
    val left = state.settings.leftCornerEnabled
    val right = state.settings.rightCornerEnabled

    // 预览层必须叠在页面之上：作为同级普通子项参与布局时，
    // 拖动滑条使预览出现或消失会推动整页，表现为「整页突然下移」。
    Box(modifier = Modifier.fillMaxSize()) {
        SettingsPage(
            title = stringResource(R.string.radial_range_title),
            onBack = onBack,
        ) {
            item(key = "rangeGroup") {
                SettingsGroup(modifier = Modifier.fillMaxWidth()) {
                    CornerGestureRequiredNotice(cornerSupported)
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
 * 「场景屏蔽」二级页：横屏模式、游戏模式、拉起键盘三项暂停开关。
 *
 * 三项暂停走共享手势环境闸门（返回手势/桌面手势/「更多」面板同样受控），
 * 不受「启用交互」约束，因此只随模块总开关与可编辑状态置灰。
 */
@Composable
internal fun RadialSceneBlockScreen(
    state: FrameworkConnectionState,
    /** 本页是否为当前顶层路由：只有为 true 时才接管返回键。 */
    active: Boolean,
    onBack: () -> Unit,
    onPauseInLandscapeChange: (Boolean) -> Unit,
    onPauseInGameModeChange: (Boolean) -> Unit,
    onPauseInKeyboardChange: (Boolean) -> Unit,
) {
    val cornerSupported = cornerGestureSupported()
    val enabled = cornerSupported && state.settingsEditable && state.settings.enabled
    BackHandler(enabled = active, onBack = onBack)

    SettingsPage(
        title = stringResource(R.string.radial_scene_block_title),
        onBack = onBack,
    ) {
        item(key = "sceneBlockGroup") {
            SettingsGroup(modifier = Modifier.fillMaxWidth()) {
                CornerGestureRequiredNotice(cornerSupported)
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
    /** 本页是否为当前顶层路由：只有为 true 时才接管返回键。 */
    active: Boolean,
    onBack: () -> Unit,
    onRadialShimmerEnabledChange: (Boolean) -> Unit,
    onRadialShimmerChange: (BubbleSettingsTransform) -> Unit,
) {
    BackHandler(enabled = active, onBack = onBack)
    val cornerSupported = cornerGestureSupported()
    val enabled = cornerSupported && state.settingsEditable && state.settings.enabled
    val shimmerEnabled = state.settings.radialShimmerEnabled
    val paramsEnabled = enabled && shimmerEnabled
    SettingsPage(
        title = stringResource(R.string.radial_shimmer_title),
        onBack = onBack,
    ) {
        // 版本提示保留在页顶：底角手势仅支持 ColorOS 15+。
        if (!cornerSupported) {
            item(key = "versionNotice") {
                SettingsSection {
                    CornerGestureRequiredNotice(false)
                }
            }
        }
        // 分组一：特效（启用特效总开关）。
        item(key = "shimmerEffectSection") {
            SettingsSection(title = stringResource(R.string.radial_shimmer_section_effect)) {
                SwitchPreference(
                    checked = shimmerEnabled,
                    onCheckedChange = onRadialShimmerEnabledChange,
                    title = stringResource(R.string.radial_shimmer_enabled_title),
                    summary = stringResource(R.string.radial_shimmer_enabled_summary),
                    // 总开关本身始终可点击：参数可用性由其决定；该项若被禁用，将无法重新开启。
                    enabled = enabled,
                    startAction = { PreferenceIcon(FreeIcons.AutoAwesome, enabled && shimmerEnabled) },
                )
            }
        }
        // 分组二：参数（六条流光参数滑杆，未启用时整组置灰）。
        item(key = "shimmerParamsSection") {
            SettingsSection(title = stringResource(R.string.radial_shimmer_section_params)) {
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
 * 触发范围与命中范围属于判定参数，集中在「识别范围」页，不在这里。
 * 本页只有滑条与下级页入口，没有叠加预览：数值直接提交，行内说明写清单位即可。
 */
@Composable
internal fun RadialSizeScreen(
    state: FrameworkConnectionState,
    /** 本页是否为当前顶层路由：只有为 true 时才接管返回键。 */
    active: Boolean,
    onBack: () -> Unit,
    onRadialIconSizeChange: (Int) -> Unit,
    onRadialRadiusPercentChange: (Int) -> Unit,
    onBackdropLevelChange: (Int) -> Unit,
    onRadialExpandDurationChange: (Int) -> Unit,
    onRadialRetractDurationChange: (Int) -> Unit,
    onNavigateToRadialEffect: () -> Unit,
) {
    BackHandler(enabled = active, onBack = onBack)
    val cornerSupported = cornerGestureSupported()
    val enabled = cornerSupported && state.settingsEditable && state.settings.enabled

    SettingsPage(
        title = stringResource(R.string.radial_size_page_title),
        onBack = onBack,
    ) {
        // 版本提示保留在页顶：底角手势仅支持 ColorOS 15+。
        if (!cornerSupported) {
            item(key = "versionNotice") {
                SettingsSection {
                    CornerGestureRequiredNotice(false)
                }
            }
        }
        // 分组一：尺寸与背景（图标大小、菜单大小、背景遮罩）。
        item(key = "sizeBackdropSection") {
            SettingsSection(title = stringResource(R.string.radial_size_section_size_backdrop)) {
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
            }
        }
        // 分组二：动画与特效（展开时长、收回时长、选中特效入口）。
        item(key = "animationEffectSection") {
            SettingsSection(title = stringResource(R.string.radial_size_section_animation_effect)) {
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
                .padding(start = FreeTokens.sectionTitleStart, top = FreeTokens.sectionTitleTop, bottom = FreeTokens.sectionTitleBottom)
                .semantics { heading() },
        color = FreeUI.colors.labelSecondary,
        style = FreeUI.textStyles.sectionTitle,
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
                                .size(FreeTokens.appIconSize)
                                .clip(AppEntryIconShape)
                                .background(FreeUI.colors.placeholder),
                        contentAlignment = Alignment.Center,
                    ) {
                        FreeText(
                            text = "?",
                            color = FreeUI.colors.labelSecondary,
                            style = FreeUI.textStyles.bodyS,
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
            titleStyle = FreeUI.textStyles.menuItem,
            summaryStyle = FreeUI.textStyles.secondary,
            verticalPadding = FreeTokens.appRowVertical,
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
    Box(modifier = Modifier.size(FreeTokens.appIconSize)) {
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
    val size = io.github.hoerire.free.platform.coloros.sidebar.SidebarEntryProtocol.ICON_SIZE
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
            overlay = io.github.hoerire.free.apps.repository.CloneBadges.of(context, clone.userId),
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
        Column(
            modifier = Modifier.fillMaxWidth().fillMaxHeight(0.85f),
        ) {
            FreeTextField(
                value = query,
                onValueChange = onQueryChange,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, top = 8.dp),
                label = stringResource(R.string.search_apps_placeholder),
                singleLine = true,
                leadingIcon = FreeIcons.Search,
            )
            LazyColumn(modifier = Modifier.fillMaxWidth().weight(1f).padding(top = 6.dp)) {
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
                                modifier =
                                    Modifier
                                        .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 2.dp)
                                        .semantics { heading() },
                                style = FreeUI.textStyles.sectionTitle,
                                color = FreeUI.colors.labelSecondary,
                            )
                        }
                        itemsIndexed(entries, key = { _, app -> PinnedTargetCodec.encode(app.pinned) }) { _, app ->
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
    /** 本页是否为当前顶层路由：只有为 true 时才接管返回键。 */
    active: Boolean,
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
    BackHandler(enabled = active, onBack = onBack)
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
    // 二级页门禁跟随父页「底角手势」：ColorOS 15+；模块总闸或「启用交互」关闭时整页置灰。
    val cornerSupported = cornerGestureSupported()
    val enabled =
        cornerSupported &&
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
            if (!cornerSupported) {
                item(key = "version_notice") {
                    SettingsGroup(modifier = Modifier.fillMaxWidth()) {
                        CornerGestureRequiredNotice(cornerSupported)
                    }
                }
            }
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
