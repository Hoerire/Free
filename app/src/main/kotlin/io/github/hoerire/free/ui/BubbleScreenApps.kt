package io.github.hoerire.free.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.hoerire.free.R
import io.github.hoerire.free.apps.SelectableEntry
import io.github.hoerire.free.bubble.CloneApp
import io.github.hoerire.free.framework.FrameworkConnectionState
import io.github.hoerire.free.theme.AppEntryIconShape
import io.github.hoerire.free.theme.FreeText
import io.github.hoerire.free.theme.FreeUI
import io.github.hoerire.free.ui.component.AppEntryRemoveButton
import io.github.hoerire.free.ui.component.BasicComponent
import io.github.hoerire.free.ui.component.FreeIcons
import io.github.hoerire.free.ui.component.PreferenceIcon
import io.github.hoerire.free.ui.component.SettingsGroup
import io.github.hoerire.free.ui.component.SwitchPreference

/** 「应用范围」页的「免打扰」分组：当前应用、游戏免扰、锁屏息屏三项开关。 */
@Composable
internal fun BubbleScreenSkipGroup(
    state: FrameworkConnectionState,
    bubbleEditable: Boolean,
    onSettingsChange: (transform: BubbleSettingsTransform) -> Unit,
) {
    val settings = state.settings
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

/**
 * 「应用范围」页的应用名单分组：「添加应用」、主应用名单、分身名单与空态。
 * [appListEditable] 为 false 时整组置灰：「添加应用」不可点，行尾的移除按钮不可点；已保存的名单原样显示。
 */
@Composable
internal fun BubbleScreenAppsGroup(
    state: FrameworkConnectionState,
    appByPackage: Map<String, SelectableEntry>,
    cloneByKey: Map<String, CloneApp>,
    cloneIndexByKey: Map<String, Int>,
    clones: List<CloneApp>,
    total: Int,
    appListEditable: Boolean,
    onAdd: () -> Unit,
    onSettingsChange: (transform: BubbleSettingsTransform) -> Unit,
) {
    val settings = state.settings
    SettingsGroup(modifier = Modifier.fillMaxWidth()) {
        // 「添加应用」固定排在最上面：名单再长也不必滚到底部查找。
        BasicComponent(
            title = stringResource(R.string.bubble_add_app),
            summary =
                if (clones.isEmpty()) {
                    null
                } else {
                    stringResource(R.string.bubble_clones_available, clones.size)
                },
            startAction = { PreferenceIcon(FreeIcons.Add, appListEditable) },
            onClick = onAdd,
            enabled = appListEditable,
        )
        settings.bubbleWhitelist.forEach { packageName ->
            val app = appByPackage[packageName]
            BubbleAddedRow(
                title = app?.title ?: packageName,
                summary = packageName,
                icon = app?.glyph,
                cloneNumber = 0,
                enabled = appListEditable,
                onRemove = {
                    // 名单按 transform 内的最新快照计算：组合期捕获的旧名单在快速连续移除时会丢更新。
                    onSettingsChange {
                        it.copy(bubbleWhitelist = it.bubbleWhitelist - packageName)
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
                enabled = appListEditable,
                onRemove = {
                    onSettingsChange {
                        it.copy(
                            bubbleCloneWhitelist = it.bubbleCloneWhitelist - key,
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

/** 应用名单中的一行：图标、名称与包名，行尾是移除按钮；主应用与分身共用。 */
@Composable
internal fun BubbleAddedRow(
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

/** 应用图标：取不到图标时显示占位符；序号大于 0 时在右下角叠加分身序号角标。 */
@Composable
internal fun BubbleAppIcon(icon: android.graphics.Bitmap?, cloneNumber: Int) {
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
