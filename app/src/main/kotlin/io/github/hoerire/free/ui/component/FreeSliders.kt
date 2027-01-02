package io.github.hoerire.free.ui.component

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.hoerire.free.logic.theme.SliderRules
import io.github.hoerire.free.theme.FreeText
import io.github.hoerire.free.theme.FreeTokens
import io.github.hoerire.free.theme.FreeUI
import io.github.hoerire.free.ui.shell.LocalFreeTabBarVisibility
import kotlin.math.roundToInt

/** 数值滑条行：标题、说明、滑条与右侧当前值。 */
@Composable
internal fun SliderRow(
    title: String,
    summary: String? = null,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
    valueText: String,
    icon: (@Composable () -> Unit)? = null,
    enabled: Boolean = true,
) {
    // 数值交给组件的 valueText：自研滑条行按固定宽度排版行尾数值，
    // 拖动时列宽不再随「9 dp」与「200 dp」的宽度差变化，标题列不会重新折行、行高也不会跳。
    FreeSliderRow(
        title = title,
        summary = summary,
        value = value,
        valueRange = valueRange,
        onValueChange = onValueChange,
        onValueChangeFinished = onValueChangeFinished,
        valueText = valueText,
        startAction = icon,
        enabled = enabled,
    )
}

/**
 * 数值滑条行：标题与说明在上，滑条在下，右侧固定宽度显示当前值。
 *
 * 数值区固定宽度（[FreeTokens.sliderValueWidth]）：值的字符串长度会变（「9 dp」与「200 dp」），
 * 交给标题列自适应会让说明文字来回折行、整页高度跳动。
 */
@Composable
internal fun FreeSliderRow(
    title: String,
    summary: String? = null,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
    valueText: String,
    startAction: (@Composable () -> Unit)? = null,
    enabled: Boolean = true,
) {
    val colors = FreeUI.colors
    val titleColor = if (enabled) colors.labelPrimary else colors.disabledNeutral
    val summaryColor = if (enabled) colors.labelSecondary else colors.disabledNeutral
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = FreeTokens.rowHorizontal, vertical = FreeTokens.sliderVertical),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (startAction != null) {
                Box(
                    modifier = Modifier.height(FreeTokens.rowIconBoxHeight),
                    contentAlignment = Alignment.Center,
                ) {
                    startAction()
                }
                Spacer(Modifier.width(FreeTokens.rowIconGap))
            }
            Column(modifier = Modifier.weight(1f)) {
                FreeText(text = title, style = FreeUI.textStyles.rowTitle, color = titleColor)
                if (!summary.isNullOrEmpty()) {
                    Spacer(Modifier.height(2.dp))
                    FreeText(text = summary, style = FreeUI.textStyles.bodyS, color = summaryColor)
                }
            }
            Box(modifier = Modifier.width(FreeTokens.sliderValueWidth), contentAlignment = Alignment.CenterEnd) {
                FreeText(
                    text = valueText,
                    style = FreeUI.textStyles.bodyS,
                    color = if (enabled) colors.labelSecondary else colors.disabledNeutral,
                    maxLines = 1,
                    textAlign = TextAlign.End,
                )
            }
        }
        FreeSliderBar(
            value = value,
            valueRange = valueRange,
            onValueChange = onValueChange,
            onValueChangeFinished = onValueChangeFinished,
            enabled = enabled,
        )
    }
}

/**
 * 自绘滑条：8dp 细轨道 + 已填充进度（无白色圆形滑块），填充长度代表当前值。
 *
 * 不直接用 Material3 的 Slider：自研轨道能严格套用系统蓝/中性色令牌。
 * 触控区高 [FreeTokens.sliderTouch]，点按与拖动都能改值，禁用态整条转灰且不响应触摸；
 * 轨道宽度/高度与左右位置保持原参数不变。
 */
@Composable
private fun FreeSliderBar(
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
    enabled: Boolean,
) {
    val colors = FreeUI.colors
    val activeColor = if (enabled) colors.primary else colors.disabledNeutral
    val inactiveColor = colors.switchOff
    val min = valueRange.start
    val max = valueRange.endInclusive
    var widthPx by remember { mutableFloatStateOf(1f) }
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    val thumbRadiusPx = with(density) { FreeTokens.sliderThumb.toPx() / 2f }
    // 拖动滑条时临时收起悬浮底栏：底部两条滑杆贴着导航栏，不收起会被遮挡。
    val tabBar = LocalFreeTabBarVisibility.current
    var tabBarWasHidden by remember { mutableStateOf(false) }
    var lastTick by remember { mutableIntStateOf(Int.MIN_VALUE) }
    val fraction = SliderRules.fraction(value, min, max)

    fun valueAt(x: Float): Float = SliderRules.valueAt(x, widthPx, thumbRadiusPx, min, max)

    // 每跨过一个整数刻度触发一次轻触反馈：连续拖动时按格给出反馈。
    fun emit(raw: Float) {
        onValueChange(raw)
        val tick = raw.roundToInt()
        if (tick != lastTick) {
            lastTick = tick
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }

    Canvas(
        modifier =
            Modifier
                .fillMaxWidth()
                .height(FreeTokens.sliderTouch)
                .onSizeChanged { widthPx = it.width.toFloat().coerceAtLeast(1f) }
                .pointerInput(enabled, min, max, thumbRadiusPx) {
                    if (!enabled) return@pointerInput
                    detectTapGestures { offset ->
                        emit(valueAt(offset.x))
                        onValueChangeFinished()
                    }
                }
                .pointerInput(enabled, min, max, thumbRadiusPx) {
                    if (!enabled) return@pointerInput
                    detectDragGestures(
                        onDragStart = { offset ->
                            tabBarWasHidden = tabBar?.hidden ?: false
                            tabBar?.hide()
                            emit(valueAt(offset.x))
                        },
                        onDrag = { change, _ ->
                            change.consume()
                            emit(valueAt(change.position.x))
                        },
                        onDragEnd = {
                            if (!tabBarWasHidden) tabBar?.show()
                            onValueChangeFinished()
                        },
                        onDragCancel = {
                            if (!tabBarWasHidden) tabBar?.show()
                            onValueChangeFinished()
                        },
                    )
                },
    ) {
        val centerY = size.height / 2f
        val trackHeight = FreeTokens.sliderTrack.toPx()
        val trackStart = thumbRadiusPx
        val trackWidth = SliderRules.trackWidth(size.width, thumbRadiusPx)
        drawRoundRect(
            color = inactiveColor,
            topLeft = Offset(trackStart, centerY - trackHeight / 2f),
            size = Size(trackWidth, trackHeight),
            cornerRadius = CornerRadius(trackHeight / 2f),
        )
        if (fraction > 0f) {
            drawRoundRect(
                color = activeColor,
                topLeft = Offset(trackStart, centerY - trackHeight / 2f),
                size = Size(trackWidth * fraction, trackHeight),
                cornerRadius = CornerRadius(trackHeight / 2f),
            )
        }
        // 去掉白色圆形滑块：仅保留滑轨与已填充进度；轨道宽度/高度/左右位置与触控映射保持不变。
    }
}
