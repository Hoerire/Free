package io.github.hoerire.free.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import io.github.hoerire.free.R
import io.github.hoerire.free.config.PanelDataSource
import io.github.hoerire.free.config.PredictiveBackMode
import io.github.hoerire.free.config.StatusIconOption
import io.github.hoerire.free.framework.FrameworkConnectionState

/** 返回手势动作的文案资源：按 [PredictiveBackMode] 取设置界面文案。 */
internal fun predictiveBackModeLabelRes(mode: PredictiveBackMode): Int =
    when (mode) {
        PredictiveBackMode.ZoomUpMoreDown -> R.string.predictive_back_mode_both
        PredictiveBackMode.ZoomDownMoreUp -> R.string.predictive_back_mode_more_up
        PredictiveBackMode.OnlyUpZoom -> R.string.predictive_back_mode_up_zoom
        PredictiveBackMode.OnlyUpMore -> R.string.predictive_back_mode_up_more
        PredictiveBackMode.OnlyDownZoom -> R.string.predictive_back_mode_down_zoom
        PredictiveBackMode.OnlyDownMore -> R.string.predictive_back_mode_down_more
        PredictiveBackMode.Disabled -> R.string.predictive_back_mode_off
    }

/** 内容拖拽入口摘要：已配置时显示生效的应用数，未配置时显示功能说明。 */
@Composable
internal fun dragUnlockSummary(state: FrameworkConnectionState): String {
    val count = state.settings.dragUnlockPackages.size
    return if (count == 0) {
        stringResource(R.string.drag_unlock_summary)
    } else {
        stringResource(R.string.drag_unlock_summary_active, count)
    }
}

/** 自动贴边入口：显示条数；未配置时为「关」。 */
@Composable
internal fun autoDockSummary(state: FrameworkConnectionState): String {
    val count = state.settings.autoDockPackages.size
    return if (count == 0) stringResource(R.string.entry_off) else "$count 个应用"
}

/** 面板过滤入口摘要：显示已过滤的应用数，未过滤应用时显示未过滤文案。 */
@Composable
internal fun panelFilterSummary(state: FrameworkConnectionState): String {
    val count = state.settings.panelHiddenPackages.size
    return if (count == 0) {
        stringResource(R.string.panel_filter_summary_none)
    } else {
        stringResource(R.string.panel_filter_summary_count, count)
    }
}

/** 更多面板入口：摘要直接显示当前数据来源。 */
@Composable
internal fun morePanelSummary(state: FrameworkConnectionState): String =
    stringResource(
        R.string.more_panel_entry_summary,
        stringResource(panelDataSourceLabelRes(state.settings.panelDataSource)),
    )

/** 数据来源选项文案：入口摘要与二级页共用一份映射。 */
internal fun panelDataSourceLabelRes(source: PanelDataSource): Int =
    when (source) {
        PanelDataSource.SystemNative -> R.string.panel_data_source_system
        PanelDataSource.ModuleData -> R.string.panel_data_source_module
    }

/** 隐藏图标入口摘要：显示已隐藏的图标个数，一个图标都未隐藏时显示说明文案。 */
@Composable
internal fun hiddenIconsSummary(state: FrameworkConnectionState): String {
    val count = state.settings.hiddenStatusIcons.size
    return if (count == 0) {
        stringResource(R.string.hidden_icons_summary_off)
    } else {
        stringResource(R.string.hidden_icons_summary_on, count)
    }
}

/** 图标项 → 文案。枚举顺序与 ColorOS 自带「状态栏图标」页一致。 */
internal fun StatusIconOption.titleRes(): Int =
    when (this) {
        StatusIconOption.StatusBar -> R.string.hidden_icon_statusbar
        StatusIconOption.Signal -> R.string.hidden_icon_signal
        StatusIconOption.NetworkActivity -> R.string.hidden_icon_activity
        StatusIconOption.NetworkType -> R.string.hidden_icon_type
        StatusIconOption.NetSpeed -> R.string.hidden_icon_netspeed
        StatusIconOption.Battery -> R.string.hidden_icon_battery
        StatusIconOption.Clock -> R.string.hidden_icon_clock
        StatusIconOption.Bluetooth -> R.string.hidden_icon_bluetooth
        StatusIconOption.Hd -> R.string.hidden_icon_hd
        StatusIconOption.Volume -> R.string.hidden_icon_volume
        StatusIconOption.Nfc -> R.string.hidden_icon_nfc
        StatusIconOption.Headset -> R.string.hidden_icon_headset
        StatusIconOption.Alarm -> R.string.hidden_icon_alarm
        StatusIconOption.Saver -> R.string.hidden_icon_saver
        StatusIconOption.Performance -> R.string.hidden_icon_performance
        StatusIconOption.Zen -> R.string.hidden_icon_zen
        StatusIconOption.Vpn -> R.string.hidden_icon_vpn
        StatusIconOption.Location -> R.string.hidden_icon_location
    }

/**
 * 手势相关入口摘要：返回手势与桌面手势的开、关状态依次列出，桌面支持生效时在返回手势后标出；
 * 二级页的说明不在此重复。
 *
 * 桌面手势只跟模块总开关走，不受返回手势的版本门禁约束，所以返回手势「版本不支持」时
 * 仍报出它的状态；此时只显示「版本不支持」会让入口显得整页不可用。
 *
 * @param predictiveBackUnsupported 返回手势在当前系统版本上不可用。
 */
@Composable
internal fun gestureEnhanceSummary(
    state: FrameworkConnectionState,
    predictiveBackUnsupported: Boolean,
): String {
    val backState = entryState(state.settings.predictiveBackSwipeActive)
    val back =
        when {
            predictiveBackUnsupported -> stringResource(R.string.version_unsupported_title)
            state.settings.predictiveBackDesktopEffective ->
                stringResource(R.string.gesture_enhance_summary_desktop_back, backState)
            else -> stringResource(R.string.gesture_enhance_summary, backState)
        }
    return stringResource(
        R.string.gesture_enhance_entry_summary,
        back,
        entryState(state.settings.desktopSwipePanelEffective),
    )
}

/** 入口摘要里的开关状态文案：「开」或「关」。 */
@Composable
private fun entryState(active: Boolean): String =
    stringResource(if (active) R.string.entry_on else R.string.entry_off)

