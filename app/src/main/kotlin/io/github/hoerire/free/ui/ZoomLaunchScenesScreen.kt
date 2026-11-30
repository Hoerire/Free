package io.github.hoerire.free.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import io.github.hoerire.free.R
import io.github.hoerire.free.framework.FrameworkConnectionState
import io.github.hoerire.free.ui.component.ArrowPreference
import io.github.hoerire.free.ui.component.SectionTitle
import io.github.hoerire.free.ui.component.SettingsGroup
import io.github.hoerire.free.ui.component.SwitchPreference
import io.github.hoerire.free.ui.component.PreferenceIcon

/**
 * 轻量打开 · 场景。
 *
 * 总闸与所有启动场景集中在这一页，主页面只留一个入口：
 * 每个场景的开关独立生效，总闸关闭时整页被挡住（`sub` 为假）。
 */
@Composable
internal fun ZoomLaunchScenesScreen(
    state: FrameworkConnectionState,
    onBack: () -> Unit,
    onZoomLaunchNoticeChange: (Boolean) -> Unit,
    onZoomLaunchHeadsUpChange: (Boolean) -> Unit,
    onZoomLaunchControlCenterChange: (Boolean) -> Unit,
    onZoomLaunchInterAppChange: (Boolean) -> Unit,
    onZoomLaunchClipboardChange: (Boolean) -> Unit,
    onNavigateToZoomSceneExcluded: () -> Unit,
) {
    val enabled = state.settingsEditable && state.settings.enabled &&
        state.settings.zoomInteractionEnabled
    val sub = enabled
    val headsUpIcon = ImageVector.vectorResource(R.drawable.ic_heads_up_banner)
    val excludedCount = state.settings.zoomSceneExcluded.values.sumOf { it.size }
    SettingsPage(
        title = stringResource(R.string.zoom_interaction_title),
        onBack = onBack,
    ) {
        item(key = "hint") {
            SectionTitle(text = stringResource(R.string.zoom_launch_scenes_hint))
        }
        item(key = "launch") {
            SettingsGroup(modifier = Modifier.fillMaxWidth()) {
                SwitchPreference(
                    checked = state.settings.zoomLaunchNotice,
                    onCheckedChange = onZoomLaunchNoticeChange,
                    title = stringResource(R.string.zoom_launch_notice_title),
                    enabled = sub,
                    startAction = { PreferenceIcon(Icons.Rounded.Notifications, sub) },
                )
                SwitchPreference(
                    checked = state.settings.zoomLaunchHeadsUp,
                    onCheckedChange = onZoomLaunchHeadsUpChange,
                    title = stringResource(R.string.zoom_launch_heads_up_title),
                    enabled = sub,
                    startAction = { PreferenceIcon(headsUpIcon, sub) },
                )
                SwitchPreference(
                    checked = state.settings.zoomLaunchControlCenter,
                    onCheckedChange = onZoomLaunchControlCenterChange,
                    title = stringResource(R.string.zoom_launch_control_center_title),
                    enabled = sub,
                    startAction = { PreferenceIcon(Icons.Rounded.Tune, sub) },
                )
                SwitchPreference(
                    checked = state.settings.zoomLaunchInterApp,
                    onCheckedChange = onZoomLaunchInterAppChange,
                    title = stringResource(R.string.zoom_launch_inter_app_title),
                    enabled = sub,
                    startAction = { PreferenceIcon(Icons.Rounded.OpenInNew, sub) },
                )
                SwitchPreference(
                    checked = state.settings.zoomLaunchClipboard,
                    onCheckedChange = onZoomLaunchClipboardChange,
                    title = stringResource(R.string.zoom_launch_clipboard_title),
                    enabled = sub,
                    startAction = { PreferenceIcon(Icons.Rounded.ContentPaste, sub) },
                )
            }
        }
        // 按场景排除：只影响被选中的应用，其余应用与场景开关照旧。
        item(key = "scene_excluded") {
            SettingsGroup(modifier = Modifier.fillMaxWidth()) {
                ArrowPreference(
                    title = stringResource(R.string.zoom_scene_excluded_title),
                    summary =
                        if (excludedCount == 0) {
                            stringResource(R.string.entry_off)
                        } else {
                            stringResource(R.string.zoom_scene_excluded_summary_on, excludedCount)
                        },
                    onClick = onNavigateToZoomSceneExcluded,
                    enabled = sub,
                    startAction = { PreferenceIcon(Icons.Rounded.Block, sub) },
                )
            }
        }
    }
}
