package io.github.hoerire.free.ui.component

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import io.github.hoerire.free.theme.FreeUI
import io.github.hoerire.free.theme.FreeText
import io.github.hoerire.free.theme.FreeIcon

/**
 * 自研界面组件集中的行与分组：分组容器、分组小标题、通用设置行、圆形图标按钮。
 *
 * 组件集不依赖任何第三方 UI 库，按类别分放在同包的 `FreeKit*.kt` 文件中：
 * 开关、滑条、选项行、输入框、底部选择面板、提示对话框各自成文件。
 * 颜色与字号全部取自 [FreeUI]，组件自身只负责布局与交互。
 * 行与行之间不画分隔线（产品约定）；分组容器不画卡片底色，分组只靠间距与行距区分。
 */

/**
 * 分组容器：只负责纵向排列，不画卡片底色。
 *
 * 卡片底色在浅色主题下与页面同色、在深色主题下明显分层，两套主题的观感不一致；
 * 分组只靠间距与行距区分，页面左右留白由调用方提供。
 */
@Composable
internal fun FreeCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier = modifier.fillMaxWidth(), content = content)
}

/** 分组小标题：贴在卡片上方的一行说明。 */
@Composable
internal fun FreeCategoryTitle(text: String) {
    FreeText(
        text = text,
        style = FreeUI.textStyles.bodyS,
        color = FreeUI.colors.labelSecondary,
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(start = 32.dp, top = 16.dp, bottom = 8.dp),
    )
}

/**
 * 通用设置行：左侧图标、标题与说明，右侧自定义内容或箭头。
 *
 * [onClick] 为空时整行不可点（只读信息行）；[showChevron] 只在可点行上画箭头。
 */
@Composable
internal fun FreeRow(
    title: String,
    summary: String? = null,
    startAction: (@Composable () -> Unit)? = null,
    endActions: (@Composable RowScope.() -> Unit)? = null,
    onClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    showChevron: Boolean = false,
) {
    val colors = FreeUI.colors
    val titleColor = if (enabled) colors.labelPrimary else colors.disabledNeutral
    val summaryColor = if (enabled) colors.labelSecondary else colors.disabledNeutral
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    // 自绘按下态：一层很淡的主色，长按时不会整块变暗。
    val pressedColor by animateColorAsState(
        targetValue =
            if (pressed && enabled && onClick != null) {
                colors.primary.copy(alpha = 0.06f)
            } else {
                Color.Transparent
            },
        label = "free-row-press",
    )
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .background(pressedColor)
                .then(
                    if (onClick != null && enabled) {
                        Modifier.clickable(
                            interactionSource = interaction,
                            indication = null,
                        ) { onClick() }
                    } else {
                        Modifier
                    },
                )
                .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (startAction != null) {
            // 图标盒宽度等于图形本身：左侧可见留白才和右侧控件边缘一致。
            Box(
                modifier = Modifier.size(width = 22.dp, height = 38.dp),
                contentAlignment = Alignment.Center,
            ) {
                startAction()
            }
            Spacer(Modifier.width(14.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            FreeText(text = title, style = FreeUI.textStyles.rowTitle, color = titleColor)
            if (!summary.isNullOrEmpty()) {
                Spacer(Modifier.height(2.dp))
                FreeText(text = summary, style = FreeUI.textStyles.bodyS, color = summaryColor)
            }
        }
        if (endActions != null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                endActions()
            }
        }
        if (showChevron) {
            FreeIcon(
                spec = FreeIcons.ChevronRight,
                contentDescription = null,
                modifier = Modifier.padding(start = 4.dp).size(20.dp),
                tint = colors.labelTertiary,
            )
        }
    }
}

/** 圆形图标按钮：返回箭头等。 */
@Composable
internal fun FreeIconButton(onClick: () -> Unit, content: @Composable BoxScope.() -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val pressedColor by animateColorAsState(
        targetValue = if (pressed) FreeUI.colors.labelPrimary.copy(alpha = 0.06f) else Color.Transparent,
        label = "free-icon-press",
    )
    Box(
        modifier =
            Modifier
                .size(48.dp)
                .clip(CircleShape)
                .background(pressedColor)
                .clickable(interactionSource = interaction, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
        content = content,
    )
}
