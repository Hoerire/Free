package io.github.hoerire.free.ui.component

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.hoerire.free.ui.theme.FreeUI
import kotlin.math.roundToInt

/**
 * 自研界面组件集。
 *
 * 设置页、弹层与输入框都在这里实现，不依赖任何第三方 UI 库：
 * 颜色与字号全部取自 [FreeUI]，组件自身只负责布局与交互。
 * 行与行之间不画分隔线——分组靠卡片底色表达（产品约定）。
 */

/** 圆角卡片：分组容器。 */
@Composable
internal fun FreeCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(FreeUI.colors.backgroundElevated),
        content = content,
    )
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
                .padding(start = 28.dp, top = 16.dp, bottom = 8.dp),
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
            Box(
                modifier = Modifier.size(width = 32.dp, height = 38.dp),
                contentAlignment = Alignment.Center,
            ) {
                startAction()
            }
            Spacer(Modifier.width(12.dp))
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

/** 开关：52dp 胶囊 + 白色圆钮。 */
@Composable
internal fun FreeSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean = true,
) {
    val colors = FreeUI.colors
    val haptics = LocalHapticFeedback.current
    // 禁用但处于打开态时保留一点主色，让人看得出「本来是开着的」。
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

/**
 * 数值滑条行：标题与说明在上，滑条在下，右侧固定宽度显示当前值。
 *
 * 数值区固定 72dp：值的字符串长度会变（「9 dp」与「200 dp」），交给标题列自适应会让
 * 说明文字来回折行、整页高度跳动。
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
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (startAction != null) {
                Box(
                    modifier = Modifier.size(width = 32.dp, height = 38.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    startAction()
                }
                Spacer(Modifier.width(12.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                FreeText(text = title, style = FreeUI.textStyles.rowTitle, color = titleColor)
                if (!summary.isNullOrEmpty()) {
                    Spacer(Modifier.height(2.dp))
                    FreeText(text = summary, style = FreeUI.textStyles.bodyS, color = summaryColor)
                }
            }
            Box(modifier = Modifier.width(72.dp), contentAlignment = Alignment.CenterEnd) {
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
 * 自绘滑条：细轨道 + 圆形把手。
 *
 * 不直接用 Material3 的 Slider：新版把把手画成竖条、轨道中间留缝，和设置页的观感对不上。
 * 这里轨道 4dp、把手 18dp，点按与拖动都能改值，禁用态整条转灰。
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
    var lastTick by remember { mutableIntStateOf(Int.MIN_VALUE) }
    // 按「第几档 / 总档数」算比例：最小值也占一格，最大值正好铺满，不会出现空白尾巴。
    val fraction = if (max > min) ((value - min + 1f) / (max - min + 1f)).coerceIn(0f, 1f) else 0f

    fun valueAt(x: Float): Float =
        if (max > min) (min + (max - min) * (x / widthPx).coerceIn(0f, 1f)) else min

    // 每跨过一个整数刻度给一次轻触感：连续拖动时手上有「一格一格」的反馈。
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
                // 左端与行首图标的图形边缘对齐：图标盒 32dp 里图形居中，视觉上内缩约 6dp。
                .padding(start = 6.dp)
                .height(40.dp)
                .onSizeChanged { widthPx = it.width.toFloat().coerceAtLeast(1f) }
                .pointerInput(enabled, min, max) {
                    if (!enabled) return@pointerInput
                    detectTapGestures { offset -> emit(valueAt(offset.x)) }
                }
                .pointerInput(enabled, min, max) {
                    if (!enabled) return@pointerInput
                    detectDragGestures(
                        onDragStart = { offset -> emit(valueAt(offset.x)) },
                        onDrag = { change, _ ->
                            change.consume()
                            emit(valueAt(change.position.x))
                        },
                        onDragEnd = { onValueChangeFinished() },
                        onDragCancel = { onValueChangeFinished() },
                    )
                },
    ) {
        val centerY = size.height / 2f
        // 纯轨道进度条：没有浮钮，填充就代表当前值，手指可以直接拖整条。
        val trackHeight = 18.dp.toPx()
        val trackRadius = trackHeight / 2f
        // 整数区间且段数不多时画成等宽分段：1 就是第 1 段，不会是空条。
        val span = max - min
        val segmentCount = if (span >= 1f && span <= 19f) span.roundToInt() + 1 else 0
        if (segmentCount > 1) {
            val gap = 3.dp.toPx()
            val segWidth = ((size.width - gap * (segmentCount - 1)) / segmentCount).coerceAtLeast(1f)
            val filledCount = ((value - min).roundToInt() + 1).coerceIn(1, segmentCount)
            for (index in 0 until segmentCount) {
                drawRoundRect(
                    color = if (index < filledCount) activeColor else inactiveColor,
                    topLeft = Offset(index * (segWidth + gap), centerY - trackHeight / 2f),
                    size = Size(segWidth, trackHeight),
                    cornerRadius = CornerRadius(trackRadius),
                )
            }
        } else {
            drawRoundRect(
                color = inactiveColor,
                topLeft = Offset(0f, centerY - trackHeight / 2f),
                size = Size(size.width, trackHeight),
                cornerRadius = CornerRadius(trackRadius),
            )
            // 连续区间：填充比例就是数值比例，拉满时铺满整条。
            if (fraction > 0f) {
                drawRoundRect(
                    color = activeColor,
                    topLeft = Offset(0f, centerY - trackHeight / 2f),
                    size = Size(size.width * fraction, trackHeight),
                    cornerRadius = CornerRadius(trackRadius),
                )
            }
        }
    }
}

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
                    startAction = if (selected) {
                        {
                            FreeIcon(
                                spec = FreeIcons.Check,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp),
                                tint = colors.primary,
                            )
                        }
                    } else {
                        null
                    },
                )
            }
        }
    }
}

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

/** 底部选择面板：标题 + 内容，顶部圆角，点击面板外关闭。 */
@Composable
internal fun FreeBottomSheet(
    show: Boolean,
    title: String,
    onDismissRequest: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (!show) return
    val colors = FreeUI.colors
    Dialog(
        onDismissRequest = onDismissRequest,
        properties =
            DialogProperties(
                usePlatformDefaultWidth = false,
                // 窗口铺到导航栏下面：否则面板底部会露出一条 Dialog 窗口的黑边。
                decorFitsSystemWindows = false,
            ),
    ) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
                        .background(colors.backgroundElevated)
                        .navigationBarsPadding(),
            ) {
                Box(
                    modifier =
                        Modifier
                            .padding(top = 8.dp)
                            .align(Alignment.CenterHorizontally)
                            .size(width = 40.dp, height = 4.dp)
                            .clip(CircleShape)
                            .background(colors.labelTertiary.copy(alpha = 0.4f)),
                )
                FreeText(
                    text = title,
                    style = FreeUI.textStyles.dialogTitle,
                    color = colors.labelPrimary,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp),
                )
                content()
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

/**
 * 提示对话框：标题 + 内容 + 按钮条。
 *
 * 内容槽不带水平内边距（与调用方约定一致），标题自带左右 24dp。
 */
@Composable
internal fun FreeAlertDialog(
    show: Boolean,
    title: String?,
    onDismissRequest: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (!show) return
    val colors = FreeUI.colors
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth(0.9f)
                    .clip(RoundedCornerShape(24.dp))
                    .background(colors.backgroundElevated)
                    .padding(vertical = 24.dp),
        ) {
            if (!title.isNullOrEmpty()) {
                FreeText(
                    text = title,
                    style = FreeUI.textStyles.dialogTitle,
                    color = colors.labelPrimary,
                    modifier = Modifier.padding(horizontal = 24.dp),
                )
                Spacer(Modifier.height(16.dp))
            }
            content()
        }
    }
}

/** 对话框底部按钮条：左负右正，等宽。 */
@Composable
internal fun FreeDialogButtonBar(
    negativeText: String,
    onNegative: () -> Unit,
    positiveText: String,
    onPositive: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        DialogButton(
            text = negativeText,
            color = FreeUI.colors.labelSecondary,
            onClick = onNegative,
            modifier = Modifier.weight(1f),
        )
        DialogButton(
            text = positiveText,
            color = FreeUI.colors.primary,
            onClick = onPositive,
            modifier = Modifier.weight(1f),
        )
    }
}

/** 单个对话框按钮。 */
@Composable
private fun DialogButton(
    text: String,
    color: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val pressedColor by animateColorAsState(
        targetValue = if (pressed) color.copy(alpha = 0.08f) else Color.Transparent,
        label = "free-dialog-btn-press",
    )
    Box(
        modifier =
            modifier
                .height(44.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(pressedColor)
                .clickable(interactionSource = interaction, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        FreeText(text = text, style = FreeUI.textStyles.bodyM, color = color)
    }
}
