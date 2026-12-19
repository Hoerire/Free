package io.github.hoerire.free.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.unit.dp
import io.github.hoerire.free.theme.FreeUI
import io.github.hoerire.free.theme.FreeText

/**
 * 自研界面组件集中的文本输入框。
 *
 * 基于 BasicTextField 绘制圆角浅底与占位文字，颜色与字号取自 [FreeUI]。
 */

/** 搜索 / 文本输入框：圆角浅底，空值时显示占位文字。 */
@Composable
internal fun FreeTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    singleLine: Boolean = true,
) {
    val colors = FreeUI.colors
    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .height(44.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(colors.separator),
        contentAlignment = Alignment.CenterStart,
    ) {
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = singleLine,
            textStyle = FreeUI.textStyles.bodyM.copy(color = colors.labelPrimary),
            cursorBrush = SolidColor(colors.primary),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            decorationBox = { innerTextField ->
                Box(modifier = Modifier.fillMaxWidth()) {
                    innerTextField()
                    if (value.isEmpty()) {
                        FreeText(
                            text = label,
                            style = FreeUI.textStyles.bodyM,
                            color = colors.labelSecondary,
                            maxLines = 1,
                        )
                    }
                }
            },
        )
    }
}
