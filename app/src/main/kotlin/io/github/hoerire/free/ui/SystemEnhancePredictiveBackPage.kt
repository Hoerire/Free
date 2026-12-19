package io.github.hoerire.free.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import io.github.hoerire.free.R
import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.config.PredictiveBackMode
import io.github.hoerire.free.framework.FrameworkConnectionState
import io.github.hoerire.free.ui.component.FreeIcons
import io.github.hoerire.free.ui.component.ListChoicePreference
import io.github.hoerire.free.ui.component.PreferenceIcon
import io.github.hoerire.free.ui.component.SettingsGroup
import io.github.hoerire.free.ui.component.SupportNoticeRow
import io.github.hoerire.free.ui.component.SwitchPreference

/**
 * 手势相关二级页：返回手势、方向提示、滑动距离、桌面支持、桌面手势直接放在本页，不单开二级页。
 *
 * 可用性门禁取自扩展接收者 [SystemEnhanceGates]。
 */
@Composable
internal fun SystemEnhanceGates.SystemEnhancePredictiveBackPage(
    state: FrameworkConnectionState,
    goBack: () -> Unit,
    onPredictiveBackModeChange: (PredictiveBackMode) -> Unit,
    onPredictiveBackSwipeDistanceDpChange: (Int) -> Unit,
    onPredictiveBackTiltChange: (Boolean) -> Unit,
    onPredictiveBackDesktopChange: (Boolean) -> Unit,
    onDesktopSwipePanelChange: (Boolean) -> Unit,
) {
    SettingsPage(
        title = stringResource(R.string.predictive_back_title),
        onBack = goBack,
    ) {
        item(key = "predictiveBack") {
            SettingsGroup(modifier = Modifier.fillMaxWidth()) {
                // 返回手势只支持 ColorOS 17+：页内顶部明确提示，下面所有选项置灰不可操作。
                if (predictiveBackUnsupported) {
                    SupportNoticeRow(
                        title = stringResource(R.string.version_unsupported_title),
                        summary = stringResource(R.string.version_unsupported_summary),
                    )
                }
                // 返回手势：模式 / 方向提示 / 滑动距离直接放在本页，不单开二级页。
                ListChoicePreference(
                    title = stringResource(R.string.predictive_back_mode_title),
                    icon = {
                        PreferenceIcon(FreeIcons.PredictiveBack, predictiveBackEnabled)
                    },
                    selected = state.settings.predictiveBackMode,
                    values = PredictiveBackMode.entries,
                    valueText = { stringResource(predictiveBackModeLabelRes(it)) },
                    onSelected = onPredictiveBackModeChange,
                    enabled = predictiveBackEnabled,
                    description = stringResource(R.string.predictive_back_mode_summary),
                )
                // 方向提示：返回手势的可选绘制；「返回手势」选「跟随系统」时一并置灰。
                SwitchPreference(
                    checked = state.settings.predictiveBackTilt,
                    onCheckedChange = onPredictiveBackTiltChange,
                    title = stringResource(R.string.predictive_back_tilt_title),
                    summary = stringResource(R.string.predictive_back_tilt_summary),
                    enabled = swipeSub,
                    startAction = {
                        PreferenceIcon(FreeIcons.SwapVert, swipeSub)
                    },
                )
                // 滑动距离只在返回手势接管时才有意义，「跟随系统」时置灰。
                RemoteDpSliderPreference(
                    icon = FreeIcons.SwipeDown,
                    confirmedValue = state.settings.predictiveBackSwipeDistanceDp,
                    isUpdating = state.isUpdating,
                    enabled = swipeSub,
                    title = stringResource(R.string.predictive_back_swipe_distance_title),
                    summary = stringResource(R.string.predictive_back_swipe_distance_summary),
                    minDp = ModulePreferences.MIN_PREDICTIVE_BACK_SWIPE_DISTANCE_DP,
                    maxDp = ModulePreferences.MAX_PREDICTIVE_BACK_SWIPE_DISTANCE_DP,
                    coerceDp = ModulePreferences::coercePredictiveBackSwipeDistanceDp,
                    // 距离没有屏幕叠加预览，回调只为满足滑条接口。
                    onPreviewChange = {},
                    onCommit = onPredictiveBackSwipeDistanceDpChange,
                )
                // 桌面支持：桌面没有返回目标，系统不会开始返回手势；开启后由模块补上识别。
                // 「返回手势」跟随系统时同样置灰。
                SwitchPreference(
                    checked = state.settings.predictiveBackDesktop,
                    onCheckedChange = onPredictiveBackDesktopChange,
                    title = stringResource(R.string.predictive_back_desktop_title),
                    summary = stringResource(R.string.predictive_back_desktop_summary),
                    enabled = swipeSub,
                    startAction = {
                        PreferenceIcon(FreeIcons.Gesture, swipeSub)
                    },
                )
                // 桌面手势：桌面下快速上滑再折返下滑打开更多面板。
                // 只跟模块总开关走，不受底角手势、返回手势开关影响：虽排在「桌面支持」下方，
                // 但不用 swipeSub，返回手势选「跟随系统」或版本不支持时仍可开启。
                SwitchPreference(
                    checked = state.settings.desktopSwipePanel,
                    onCheckedChange = onDesktopSwipePanelChange,
                    title = stringResource(R.string.desktop_swipe_title),
                    summary = stringResource(R.string.desktop_swipe_summary),
                    enabled = enabled,
                    startAction = { PreferenceIcon(FreeIcons.SwipeDown, enabled) },
                )
            }
        }
    }
}

