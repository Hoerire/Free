package io.github.hoerire.free.ui

import android.app.BroadcastOptions
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import io.github.hoerire.free.R
import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.framework.FrameworkConnectionState
import io.github.hoerire.free.ui.component.ArrowPreference
import io.github.hoerire.free.ui.component.ListChoicePreference
import io.github.hoerire.free.ui.component.SettingsGroup
import io.github.hoerire.free.ui.component.SwitchPreference
import io.github.hoerire.free.ui.component.PreferenceIcon
import io.github.hoerire.free.ui.component.FreeIcons

/**
 * 底角手势的二级页面。
 *
 * 只放「怎么呼出、呼出后怎么用」：触发位置、保持挂起、应用入口、触发范围与各页入口。
 * 尺寸、时长和背景参数集中于「外观细节」页，「选中特效」也由该页进入，避免入口重复。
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
    // 「启用交互」关掉时整页其余项一起灰掉：参数都还在，重新打开就能继续调。
    val rowEnabled = enabled && state.settings.radialInteractionEnabled
    var cornerRangePreviewDp by remember { mutableStateOf<Int?>(null) }
    // 命中范围的预览不走页面内叠图，而是让 system_server 把真实菜单浮层拉出来。
    val context = LocalContext.current
    val previewBroadcaster = remember(context) { RadialPreviewBroadcaster(context) }
    // 拖动中离开页面/返回时补一条 END：否则浮层要等 5 秒超时才收起。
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

    // 预览层必须叠在页面之上：作为同级的普通子项参与布局时，
    // 拖动滑条让预览出现/消失会把整页顶一下，表现为「突然往下跑」。
    Box(modifier = Modifier.fillMaxSize()) {
    SettingsPage(
        title = stringResource(R.string.radial_settings_title),
        onBack = onBack,
        showBack = false,
    ) {
        // 整页只有一个卡片：九项都是同一层级的开关或入口，再分四段会让页面被标题切成碎片。
        item(key = "radialSettings") {
            SettingsGroup(modifier = Modifier.fillMaxWidth()) {
                // 总开关放在最上面：不想要菜单的直接关掉即可，下面的配置全部保留。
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
                // 命中范围是判定参数，与触发范围是同一类：两者一起决定"能不能碰到、碰到了算不算"。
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
                SwitchPreference(
                    checked = state.settings.pauseInLandscape,
                    onCheckedChange = onPauseInLandscapeChange,
                    title = stringResource(R.string.pause_in_landscape_title),
                    summary = stringResource(R.string.pause_in_landscape_summary),
                    enabled = rowEnabled,
                    startAction = { PreferenceIcon(FreeIcons.ScreenRotation, rowEnabled) },
                )
                SwitchPreference(
                    checked = state.settings.pauseInGameMode,
                    onCheckedChange = onPauseInGameModeChange,
                    title = stringResource(R.string.pause_in_game_mode_title),
                    summary = stringResource(R.string.pause_in_game_mode_summary),
                    enabled = rowEnabled,
                    startAction = { PreferenceIcon(FreeIcons.SportsEsports, rowEnabled) },
                )
                SwitchPreference(
                    checked = state.settings.pauseInKeyboard,
                    onCheckedChange = onPauseInKeyboardChange,
                    title = stringResource(R.string.pause_in_keyboard_title),
                    summary = stringResource(R.string.pause_in_keyboard_summary),
                    enabled = rowEnabled,
                    startAction = { PreferenceIcon(FreeIcons.Keyboard, rowEnabled) },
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
 * 接收方是 system_server 里的浮层协调器（见 ColorOsFreeformCoordinator 的预览接收器），
 * 它按 action 过滤并按发起方 uid 校验。定向包名不能写模块自己的包名：系统进程注册的
 * 动态接收器属于 "android" 包，定向到 io.github.hoerire.free 的广播会被包过滤丢掉。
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

/** 拖动预览广播的最小间隔：约 60ms，肉眼连续、又不至于每帧一条广播。 */
private const val RADIAL_PREVIEW_BROADCAST_INTERVAL_MS = 60L
