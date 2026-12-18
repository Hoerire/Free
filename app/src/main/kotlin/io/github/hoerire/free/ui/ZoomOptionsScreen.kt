package io.github.hoerire.free.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import io.github.hoerire.free.R
import io.github.hoerire.free.config.LandscapeZoomSide
import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.framework.FrameworkConnectionState
import io.github.hoerire.free.ui.component.ArrowPreference
import io.github.hoerire.free.ui.component.ListChoicePreference
import io.github.hoerire.free.ui.component.PreferenceIcon
import io.github.hoerire.free.ui.component.SectionTitle
import io.github.hoerire.free.ui.component.SettingsGroup
import io.github.hoerire.free.ui.component.SwitchPreference
import io.github.hoerire.free.ui.component.FreeIcons

/**
 * 灵动小窗。
 *
 * 排版遵循系统设置页的既有节奏：**分组标题在卡片外侧**，卡片内部只放原生偏好项。
 *
 * **本页所有功能都受「启用交互」总闸控制**（总闸那一行本身除外）：置灰与生效判定一致，
 * 开关类对应的 effective 布尔判定在快照中与 zoomInteractionActive 相与；小窗数量为数值型
 * 配置值（zoomMaxWindowCountEffective），使用处一律再与总闸相与，总闸关闭时不生效。
 *
 * 贴边浮标整组（贴边挂机 / 贴边白条 / 自动贴边 / 贴边数量）已整体迁至「系统相关」，
 * 而且**不受本页「启用交互」总闸管理**（只跟模块总开关走）——它管理收起为浮标后的生命周期，
 * 与「改写小窗行为」是两件事；不要将总闸再套用到这一组。
 */

/** 已开启的启动场景数量，用于二级入口的 summary。 */
private fun enabledSceneCount(state: FrameworkConnectionState): Int {
    val settings = state.settings
    return listOf(
        settings.zoomLaunchNotice,
        settings.zoomLaunchHeadsUp,
        settings.zoomLaunchControlCenter,
        settings.zoomLaunchInterApp,
        settings.zoomLaunchClipboard,
    ).count { it }
}

@Composable
internal fun ZoomOptionsScreen(
    state: FrameworkConnectionState,
    onBack: () -> Unit,
    onZoomInteractionEnabledChange: (Boolean) -> Unit,
    onZoomAllowAnyAppChange: (Boolean) -> Unit,
    onAutoCloseWindowChange: (Boolean) -> Unit,
    onZoomMaxWindowCountChange: (Int) -> Unit,
    onZoomLandscapeSideChange: (LandscapeZoomSide) -> Unit,
    onHideZoomInRecentsChange: (Boolean) -> Unit,
    onEdgeDragFullScreenChange: (Boolean) -> Unit,
    onNavigateToZoomExcluded: () -> Unit,
    onNavigateToZoomLaunchScenes: () -> Unit,
    onNavigateToGesture: () -> Unit,
) {
    val enabled = state.settingsEditable && state.settings.enabled
    // 关闭「启用交互」时整页其余项一并置灰：参数保留，重新开启后继续可用。
    val sub = enabled && state.settings.zoomInteractionEnabled
    SettingsPage(
        title = stringResource(R.string.zoom_limit_removed_title),
        onBack = onBack,
        showBack = false,
    ) {
        item(key = "window_title") {
            SectionTitle(text = stringResource(R.string.zoom_group_window_title))
        }
        item(key = "window") {
            SettingsGroup(modifier = Modifier.fillMaxWidth()) {
                // 总闸置于最上方：与其它同类模块冲突时，关闭该项即可整体让出小窗链路。
                SwitchPreference(
                    checked = state.settings.zoomInteractionEnabled,
                    onCheckedChange = onZoomInteractionEnabledChange,
                    title = stringResource(R.string.zoom_interaction_master_title),
                    summary = stringResource(R.string.zoom_interaction_master_summary),
                    enabled = enabled,
                    startAction = { PreferenceIcon(FreeIcons.LockOpen, enabled) },
                )
                ArrowPreference(
                    title = stringResource(R.string.zoom_interaction_title),
                    summary =
                        stringResource(
                            if (enabledSceneCount(state) > 0) {
                                R.string.zoom_launch_entry_on
                            } else {
                                R.string.zoom_launch_entry_off
                            },
                            enabledSceneCount(state),
                        ),
                    onClick = onNavigateToZoomLaunchScenes,
                    enabled = sub,
                    startAction = { PreferenceIcon(FreeIcons.OpenInNew, sub) },
                )
                ArrowPreference(
                    title = stringResource(R.string.zoom_excluded_title),
                    summary = stringResource(R.string.zoom_excluded_summary),
                    onClick = onNavigateToZoomExcluded,
                    enabled = sub,
                    startAction = { PreferenceIcon(FreeIcons.Block, sub) },
                )
                SwitchPreference(
                    checked = state.settings.zoomAllowAnyApp,
                    onCheckedChange = onZoomAllowAnyAppChange,
                    title = stringResource(R.string.zoom_allow_any_app_title),
                    summary = stringResource(R.string.zoom_allow_any_app_summary),
                    enabled = sub,
                    startAction = { PreferenceIcon(FreeIcons.LockOpen, sub) },
                )
                SwitchPreference(
                    checked = state.settings.autoCloseWindow,
                    onCheckedChange = onAutoCloseWindowChange,
                    title = stringResource(R.string.auto_close_window_title),
                    summary = stringResource(R.string.auto_close_window_summary),
                    enabled = sub,
                    startAction = { PreferenceIcon(FreeIcons.DeleteSweep, sub) },
                )
                // 隐藏卡片：紧跟「自动收窗」，两者都管窗口去留。
                SwitchPreference(
                    checked = state.settings.hideZoomInRecents,
                    onCheckedChange = onHideZoomInRecentsChange,
                    title = stringResource(R.string.hide_zoom_in_recents_title),
                    summary = stringResource(R.string.hide_zoom_in_recents_summary),
                    enabled = sub,
                    startAction = { PreferenceIcon(FreeIcons.VisibilityOff, sub) },
                )
                // 左右拖动：把窗口左右边向外拉一点、松手变全屏；属于小窗的形态操作。
                SwitchPreference(
                    checked = state.settings.edgeDragFullScreen,
                    onCheckedChange = onEdgeDragFullScreenChange,
                    title = stringResource(R.string.edge_drag_title),
                    summary = stringResource(R.string.edge_drag_summary),
                    enabled = sub,
                    startAction = { PreferenceIcon(FreeIcons.SwipeRight, sub) },
                )
                // 小窗数量随总闸置灰；使用处同样与总闸相与，配置值保留但总闸关闭时不生效。
                RemoteDpSliderPreference(
                    icon = FreeIcons.Layers,
                    confirmedValue = state.settings.zoomMaxWindowCount,
                    isUpdating = state.isUpdating,
                    enabled = sub,
                    title = stringResource(R.string.zoom_max_windows_title),
                    summary = stringResource(R.string.zoom_max_windows_summary),
                    minDp = ModulePreferences.MIN_ZOOM_MAX_WINDOW_COUNT,
                    maxDp = ModulePreferences.MAX_ZOOM_MAX_WINDOW_COUNT,
                    coerceDp = ModulePreferences::coerceZoomMaxWindowCount,
                    onPreviewChange = {},
                    onCommit = onZoomMaxWindowCountChange,
                    showDpUnit = false,
                )
                ListChoicePreference(
                    title = stringResource(R.string.zoom_landscape_side_title),
                    icon = { PreferenceIcon(FreeIcons.SwapVert, sub) },
                    selected = state.settings.zoomLandscapeSide,
                    values = LandscapeZoomSide.entries,
                    valueText = { side ->
                        when (side) {
                            LandscapeZoomSide.FollowSystem ->
                                stringResource(R.string.zoom_landscape_side_follow)
                            LandscapeZoomSide.Left ->
                                stringResource(R.string.zoom_landscape_side_left)
                            LandscapeZoomSide.Right ->
                                stringResource(R.string.zoom_landscape_side_right)
                        }
                    },
                    onSelected = onZoomLandscapeSideChange,
                    enabled = sub,
                    description = stringResource(R.string.zoom_landscape_side_summary),
                )

                // 手势交互收为一行入口，具体开关在二级页；summary 只列条目名。
                ArrowPreference(
                    title = stringResource(R.string.zoom_group_gesture_title),
                    summary = stringResource(R.string.zoom_gesture_entry_summary),
                    onClick = onNavigateToGesture,
                    enabled = sub,
                    startAction = { PreferenceIcon(FreeIcons.SwipeUp, sub) },
                )
            }
        }
    }
}

