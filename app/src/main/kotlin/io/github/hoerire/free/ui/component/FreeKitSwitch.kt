package io.github.hoerire.free.ui.component

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import io.github.hoerire.free.theme.FreeUI

/**
 * 自研界面组件集中的开关：放在设置行右侧的胶囊开关。
 *
 * 轨道与圆钮由 [FreeSwitch] 直接绘制，触感反馈在开关内部触发，调用方只接收开关回调。
 */

/** 开关：52dp 胶囊 + 白色圆钮。 */
@Composable
internal fun FreeSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean = true,
) {
    val colors = FreeUI.colors
    val haptics = LocalHapticFeedback.current
    // 禁用但处于开启态时保留少量主色，以标识「原本处于开启态」。
    val trackColor =
        when {
            checked && enabled -> colors.primary
            checked -> colors.primary.copy(alpha = 0.35f)
            else -> colors.switchOff
        }
    val knobOffset by animateDpAsState(targetValue = if (checked) 20.dp else 0.dp, label = "free-switch")
    Box(
        modifier =
            Modifier
                .size(width = 52.dp, height = 32.dp)
                .clip(CircleShape)
                .background(trackColor)
                .then(
                    if (enabled) {
                        Modifier.clickable {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            onCheckedChange(!checked)
                        }
                    } else {
                        Modifier
                    },
                )
                .padding(2.dp),
    ) {
        Box(
            modifier =
                Modifier
                    .offset(x = knobOffset)
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(Color.White),
        )
    }
}
