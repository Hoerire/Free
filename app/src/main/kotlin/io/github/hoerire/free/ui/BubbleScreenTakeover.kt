package io.github.hoerire.free.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import io.github.hoerire.free.R
import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.framework.FrameworkConnectionState
import io.github.hoerire.free.ui.component.ArrowPreference
import io.github.hoerire.free.ui.component.FreeIcons
import io.github.hoerire.free.ui.component.PreferenceIcon
import io.github.hoerire.free.ui.component.SettingsGroup
import io.github.hoerire.free.ui.component.SwitchPreference

/*
 * 「接管横幅」二级页：页内依次是「启用接管」开关与「应用范围」入口；另提供「灵动通知」页上入口的摘要。
 *
 * 两个选项共用同一份设置快照，写入口只有 onSettingsChange 一条：
 * - 「启用接管」绑定 `bubblePreviewSuppressBanner`。与接管横幅共用同一个偏好键，已保存的开关状态
 *   直接沿用，升级后不需要迁移：开启过的是打开，未开启过的是关闭。
 * - 「应用范围」始终可点：「应用范围」页里的「免打扰」关系到来电通知、即时建议等功能的避让，
 *   不随「启用接管」关闭而失效。该页内随「启用接管」置灰的只有应用名单分组，
 *   条件见 BubbleScreenListRules.appListGroupEditable。
 */

/** 「接管横幅」二级页；[onOpenApps] 由页面栈压入「应用范围」页。 */
@Composable
internal fun BubbleTakeoverPage(
    state: FrameworkConnectionState,
    onBack: () -> Unit,
    onOpenApps: () -> Unit,
    onSettingsChange: (transform: BubbleSettingsTransform) -> Unit,
) {
    val settings = state.settings
    // 可编辑性只跟模块总开关与框架连接状态，与「灵动通知」页的其它气泡设置项同一规则。
    val editable = state.settingsEditable && settings.enabled
    SettingsPage(title = stringResource(R.string.bubble_suppress_banner_title), onBack = onBack) {
        item(key = "takeover") {
            SettingsGroup(modifier = Modifier.fillMaxWidth()) {
                SwitchPreference(
                    checked = settings.bubblePreviewSuppressBanner,
                    onCheckedChange = { value ->
                        onSettingsChange {
                            it.copy(bubblePreviewSuppressBanner = value)
                        }
                    },
                    title = stringResource(R.string.bubble_takeover_enabled_title),
                    summary = stringResource(R.string.bubble_suppress_banner_summary),
                    enabled = editable,
                    startAction = { PreferenceIcon(FreeIcons.Banner, editable) },
                )
                // 「应用范围」入口不看「启用接管」：关闭时只是「应用范围」页内的应用名单分组置灰。
                ArrowPreference(
                    title = stringResource(R.string.bubble_group_apps),
                    summary =
                        stringResource(
                            R.string.bubble_apps_summary,
                            settings.bubbleWhitelist.size,
                            settings.bubbleCloneWhitelist.size,
                        ),
                    onClick = onOpenApps,
                    enabled = editable,
                    startAction = { PreferenceIcon(FreeIcons.Widgets, editable) },
                )
            }
        }
    }
}

/** 「接管横幅」入口的摘要：报「启用接管」的开关状态，开启时附带应用与分身的数量。 */
@Composable
internal fun bubbleTakeoverEntrySummary(settings: ModuleSettingsSnapshot): String =
    if (settings.bubblePreviewSuppressBanner) {
        stringResource(
            R.string.bubble_takeover_summary_on,
            settings.bubbleWhitelist.size,
            settings.bubbleCloneWhitelist.size,
        )
    } else {
        stringResource(R.string.bubble_takeover_summary_off)
    }
