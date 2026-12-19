package io.github.hoerire.free.ui.component

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import io.github.hoerire.free.theme.FreeUI
import io.github.hoerire.free.theme.FreeText
import io.github.hoerire.free.theme.FreeIcon

/**
 * 自研界面组件集中的选项行：在设置行右侧显示当前值，点击后弹出底部单选面板。
 *
 * 选项与选中回调由调用方提供，面板的开合状态由选项行自己持有。
 */

/**
 * 选项行：右侧显示当前值，点击弹出底部单选面板。
 */
@Composable
internal fun FreeListChoiceRow(
    title: String,
    summary: String?,
    labels: List<String>,
    selectedIndex: Int,
    startAction: (@Composable () -> Unit)? = null,
    onSelected: (Int) -> Unit,
    enabled: Boolean = true,
) {
    var sheetOpen by remember { mutableStateOf(false) }
    val colors = FreeUI.colors
    val haptics = LocalHapticFeedback.current
    FreeRow(
        title = title,
        summary = summary,
        startAction = startAction,
        onClick = if (enabled) {
            {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                sheetOpen = true
            }
        } else {
            null
        },
        enabled = enabled,
        showChevron = true,
        endActions = {
            FreeText(
                text = labels.getOrNull(selectedIndex).orEmpty(),
                style = FreeUI.textStyles.bodyS,
                color = if (enabled) colors.labelSecondary else colors.disabledNeutral,
                maxLines = 1,
            )
        },
    )
    FreeBottomSheet(
        show = sheetOpen,
        title = title,
        onDismissRequest = { sheetOpen = false },
    ) {
        Column(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
            labels.forEachIndexed { index, label ->
                val selected = index == selectedIndex
                FreeRow(
                    title = label,
                    onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        sheetOpen = false
                        onSelected(index)
                    },
                    // 勾选放右侧：选项文字左对齐，选中项也不会把标题挤到一边。
                    endActions = {
                        if (selected) {
                            FreeIcon(
                                spec = FreeIcons.Check,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp),
                                tint = colors.primary,
                            )
                        }
                    },
                )
            }
        }
    }
}
