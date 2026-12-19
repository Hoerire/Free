package io.github.hoerire.free.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.hoerire.free.R
import io.github.hoerire.free.apps.SelectableEntry
import io.github.hoerire.free.bubble.CloneApp
import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.framework.FrameworkConnectionState
import io.github.hoerire.free.logic.BubbleScreenListRules
import io.github.hoerire.free.theme.FreeText
import io.github.hoerire.free.theme.FreeUI

/*
 * 「灵动通知」页下二级页的页面骨架：应用范围、气泡外观、气泡停留、内容浮层、即时建议；
 * 「应用范围」经「接管横幅」页（BubbleScreenTakeover.kt）进入。
 *
 * 本文件只保留页面骨架与状态编排，各分组的位置如下：
 * - 「应用范围」页的「免打扰」分组与应用名单分组、名单行、应用图标：BubbleScreenApps.kt；
 * - 「气泡外观」分组：BubbleScreenAppearance.kt；
 * - 「气泡停留」分组：BubbleScreenTiming.kt；
 * - 「内容浮层」分组与入口说明文字：BubbleScreenPreview.kt；
 * - 「即时建议」分组：BubbleScreenSuggestions.kt；
 * - 「添加应用」弹层：BubbleScreenPicker.kt。
 *
 * 列表条目的键与顺序留在骨架里，分组内部增删设置行时不触及页面状态。
 */

/** 气泡设置的写入口：页面只描述下一份快照。 */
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
    // 「免打扰」分组只跟模块总开关：它关系到来电通知、即时建议等功能的避让，不随「启用接管」关闭而失效。
    val bubbleEditable = state.settingsEditable && settings.enabled
    // 应用名单分组另看「启用接管」：关闭时名单不参与任何判断，分组置灰但不清除名单。
    val appListEditable =
        BubbleScreenListRules.appListGroupEditable(
            editable = bubbleEditable,
            takeoverEnabled = settings.bubblePreviewSuppressBanner,
        )
    val appByPackage = remember(apps) { apps.associateBy(SelectableEntry::pkg) }
    val cloneByKey = remember(clones) { clones.associateBy(CloneApp::key) }
    val cloneIndexByKey =
        remember(clones) {
            BubbleScreenListRules.cloneIndexByKey(
                clones,
                CloneApp::packageName,
                CloneApp::userId,
                CloneApp::key,
            )
        }
    LaunchedEffect(Unit) { onRefreshClones() }
    // 主应用与分身合成一组：数据仍分两个键，界面上按「主应用在前、分身在后」排列，
    // 分身行带角标区分。新增应用只在页尾增长，不会挤走上方开关。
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
            BubbleScreenSkipGroup(
                state = state,
                bubbleEditable = bubbleEditable,
                onSettingsChange = onSettingsChange,
            )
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
                color =
                    if (appListEditable) {
                        FreeUI.colors.labelSecondary
                    } else {
                        FreeUI.colors.disabledNeutral
                    },
                style = FreeUI.textStyles.bodyS,
            )
        }
        item(key = "apps") {
            BubbleScreenAppsGroup(
                state = state,
                appByPackage = appByPackage,
                cloneByKey = cloneByKey,
                cloneIndexByKey = cloneIndexByKey,
                clones = clones,
                total = total,
                appListEditable = appListEditable,
                onAdd = onAdd,
                onSettingsChange = onSettingsChange,
            )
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
    // 可编辑性只跟模块总开关：「接管横幅」只是气泡通知的总闸（只约束白名单通知，来电通知与即时建议独立），关掉不是让这些设置失效。
    val bubbleEditable = state.settingsEditable && settings.enabled
    SettingsPage(title = stringResource(R.string.bubble_group_appearance), onBack = onBack) {
        item(key = "appearance") {
            BubbleScreenAppearanceGroup(
                state = state,
                bubbleEditable = bubbleEditable,
                onSettingsChange = onSettingsChange,
            )
        }
    }
}

@Composable
internal fun BubbleTimingPage(
    state: FrameworkConnectionState,
    onBack: () -> Unit,
    onSettingsChange: (transform: BubbleSettingsTransform) -> Unit,
) {
    val settings = state.settings
    // 可编辑性只跟模块总开关：「接管横幅」只是气泡通知的总闸（只约束白名单通知，来电通知与即时建议独立），关掉不是让这些设置失效。
    val bubbleEditable = state.settingsEditable && settings.enabled
    // 停留时长在「只通知」模式下同样生效：该模式到点必定消失，时长是唯一的消失时机控制项。
    val timeoutEditable =
        bubbleEditable && (settings.bubbleAutoDismiss || settings.bubbleNoticeOnly)
    // 变暗留置与贴边收起只在「到点自动收起」且未开启只通知时可配。
    val endOfStayEditable =
        bubbleEditable && settings.bubbleAutoDismiss && !settings.bubbleNoticeOnly
    SettingsPage(title = stringResource(R.string.bubble_group_timing), onBack = onBack) {
        item(key = "timing") {
            BubbleScreenTimingGroup(
                state = state,
                bubbleEditable = bubbleEditable,
                timeoutEditable = timeoutEditable,
                endOfStayEditable = endOfStayEditable,
                onSettingsChange = onSettingsChange,
            )
        }
    }
}

@Composable
internal fun BubblePreviewPage(
    state: FrameworkConnectionState,
    onBack: () -> Unit,
    onSettingsChange: (transform: BubbleSettingsTransform) -> Unit,
) {
    val settings = state.settings
    // 可编辑性只跟模块总开关：「接管横幅」只是气泡通知的总闸（只约束白名单通知，来电通知与即时建议独立），关掉不是让这些设置失效。
    val bubbleEditable = state.settingsEditable && settings.enabled
    SettingsPage(title = stringResource(R.string.bubble_group_preview), onBack = onBack) {
        item(key = "preview") {
            BubbleScreenPreviewGroup(
                state = state,
                bubbleEditable = bubbleEditable,
                onSettingsChange = onSettingsChange,
            )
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
    // 即时建议与气泡通知独立：关掉「接管横幅」（气泡通知总闸）后仍可在此处修改建议配置。
    val suggestionEditable = state.settingsEditable && settings.enabled
    SettingsPage(title = stringResource(R.string.bubble_group_suggestions), onBack = onBack) {
        item(key = "suggestions") {
            BubbleScreenSuggestionsGroup(
                state = state,
                suggestionEditable = suggestionEditable,
                onSettingsChange = onSettingsChange,
            )
        }
    }
}
