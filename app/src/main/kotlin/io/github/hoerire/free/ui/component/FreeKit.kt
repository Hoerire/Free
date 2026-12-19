package io.github.hoerire.free.ui.component

import android.view.WindowManager
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import io.github.hoerire.free.ui.shell.LocalFreeTabBarVisibility
import io.github.hoerire.free.theme.FreeUI
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import io.github.hoerire.free.theme.FreeText
import io.github.hoerire.free.theme.FreeIcon

/**
 * 自研界面组件集。
 *
 * 设置页、弹层与输入框都在这里实现，不依赖任何第三方 UI 库：
 * 颜色与字号全部取自 [FreeUI]，组件自身只负责布局与交互。
 * 行与行之间不画分隔线——分组靠卡片底色表达（产品约定）。
 */

/**
 * 分组容器：只管纵向排列，不画卡片底色。
 *
 * 卡片底色在浅色主题下与页面同色、在深色主题下又明显分层，两套观感不一致；
 * 因此去掉底色：分组只靠间距与行距区分，页面左右留白仍由调用方提供。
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
    // 拖动滑条时临时收起悬浮底栏：底部两条滑杆贴着导航栏，不收起会被遮挡。
    val tabBar = LocalFreeTabBarVisibility.current
    var tabBarWasHidden by remember { mutableStateOf(false) }
    var lastTick by remember { mutableIntStateOf(Int.MIN_VALUE) }
    // 按「第几档 / 总档数」计算比例：最小值也占一格，最大值正好铺满，不会留下未填充的余量。
    val fraction = if (max > min) ((value - min + 1f) / (max - min + 1f)).coerceIn(0f, 1f) else 0f

    fun valueAt(x: Float): Float =
        if (max > min) (min + (max - min) * (x / widthPx).coerceIn(0f, 1f)) else min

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
                .height(40.dp)
                .onSizeChanged { widthPx = it.width.toFloat().coerceAtLeast(1f) }
                .pointerInput(enabled, min, max) {
                    if (!enabled) return@pointerInput
                    detectTapGestures { offset -> emit(valueAt(offset.x)) }
                }
                .pointerInput(enabled, min, max) {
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
        // 纯轨道进度条：没有浮钮，填充就代表当前值，手指可以直接拖整条。
        val trackHeight = 18.dp.toPx()
        val trackRadius = trackHeight / 2f
        // 整条轨道不拆分；填充长度按「第几档 / 总档数」计算，满量程填满，取最小值时仍占一格。
        drawRoundRect(
            color = inactiveColor,
            topLeft = Offset(0f, centerY - trackHeight / 2f),
            size = Size(size.width, trackHeight),
            cornerRadius = CornerRadius(trackRadius),
        )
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

/**
 * 底部选择面板：标题 + 内容，顶部圆角，点击面板外关闭。
 *
 * 支持下滑收起：把手与标题这一条可以直接拖，内容区（可滚动列表）拖到顶再往下拽
 * 会通过嵌套滚动把面板一起往下带；松手时超过阈值或快速下甩就关闭，否则弹回原位。
 *
 * 遮罩与窗口动画由面板自己接管：[SetupFreeDialogWindow] 关掉平台 Dialog 自带的
 * 压暗层和进出场窗口动画（平台退出动画会让压暗残影多留一小段时间），遮罩改为
 * 绘制在 Compose 里，跟随下滑距离变淡，并在关闭时与面板一起播完退出动画再移除
 * 整个 Dialog 窗口，避免关闭瞬间的压暗残影。
 */
@Composable
internal fun FreeBottomSheet(
    show: Boolean,
    title: String,
    onDismissRequest: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = FreeUI.colors
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    // 当前被拖下去的距离（像素）：0 表示原位。
    val dragOffset = remember { Animatable(0f) }
    // 遮罩总透明度：打开时淡入，关闭时淡出。
    val scrimAlpha = remember { Animatable(0f) }
    // 与平台 Dialog 默认压暗强度一致，关闭平台遮罩后由 Compose 自绘。
    var baseScrimAlpha by remember { mutableFloatStateOf(0.5f) }
    var sheetHeightPx by remember { mutableIntStateOf(0) }
    // show 变 false 后先保留 Dialog 播完退出动画，再移出组合。
    // 初始值跟随 show，首次打开不会晚一帧。
    var composed by remember { mutableStateOf(show) }
    var dismissRequested by remember { mutableStateOf(false) }
    val showState = rememberUpdatedState(show)
    val onDismissState = rememberUpdatedState(onDismissRequest)

    val dismissThreshold = with(density) { 96.dp.toPx() }
    val flingThreshold = with(density) { 900.dp.toPx() }
    val fallbackSlideDistance = with(density) { 600.dp.toPx() }

    LaunchedEffect(show) {
        if (show) {
            composed = true
            dismissRequested = false
            dragOffset.snapTo(0f)
            scrimAlpha.animateTo(1f, tween(durationMillis = 160))
        } else if (composed) {
            try {
                val target = sheetHeightPx.toFloat().takeIf { it > 0f } ?: fallbackSlideDistance
                coroutineScope {
                    launch { dragOffset.animateTo(target, tween(durationMillis = 180)) }
                    launch { scrimAlpha.animateTo(0f, tween(durationMillis = 180)) }
                }
            } finally {
                if (!showState.value) {
                    composed = false
                    dragOffset.snapTo(0f)
                    scrimAlpha.snapTo(0f)
                }
            }
        }
    }

    if (!show && !composed) return

    val requestDismiss: () -> Unit = {
        if (showState.value && !dismissRequested) {
            dismissRequested = true
            onDismissState.value()
        }
    }
    val settleDown: (Float) -> Unit = { velocity ->
        if (showState.value && !dismissRequested) {
            if (dragOffset.value > dismissThreshold || velocity > flingThreshold) {
                requestDismiss()
            } else {
                scope.launch {
                    if (showState.value && !dismissRequested) dragOffset.animateTo(0f)
                }
            }
        }
    }
    val dragBy: (Float) -> Unit = { delta ->
        if (showState.value && !dismissRequested) {
            scope.launch {
                if (showState.value && !dismissRequested) {
                    dragOffset.snapTo((dragOffset.value + delta).coerceAtLeast(0f))
                }
            }
        }
    }

    Dialog(
        onDismissRequest = requestDismiss,
        properties =
            DialogProperties(
                usePlatformDefaultWidth = false,
                // 窗口铺到导航栏下面：否则面板底部会露出一条 Dialog 窗口的黑边。
                decorFitsSystemWindows = false,
                // 点击面板外由自绘遮罩处理，避免平台再按窗口范围重复触发。
                dismissOnClickOutside = false,
            ),
    ) {
        SetupFreeDialogWindow { dim ->
            if (dim > 0f && dim != baseScrimAlpha) baseScrimAlpha = dim
        }
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
            // 自绘遮罩：跟随下滑距离变淡，并随面板一起淡出。
            Box(
                modifier =
                    Modifier
                        .matchParentSize()
                        .graphicsLayer {
                            val dragFraction =
                                if (sheetHeightPx > 0) {
                                    (dragOffset.value / sheetHeightPx).coerceIn(0f, 1f)
                                } else {
                                    0f
                                }
                            alpha =
                                (baseScrimAlpha * scrimAlpha.value * (1f - dragFraction))
                                    .coerceIn(0f, 1f)
                        }
                        .background(Color.Black)
                        .pointerInput(Unit) {
                            detectTapGestures { requestDismiss() }
                        },
            )
            // 内容区是竖向滚动列表：滚到顶还要继续往下拽时，剩下的位移交给面板。
            val nested =
                remember(dragOffset) {
                    object : NestedScrollConnection {
                        override fun onPostScroll(
                            consumed: Offset,
                            available: Offset,
                            source: NestedScrollSource,
                        ): Offset {
                            if (available.y > 0f && showState.value && !dismissRequested) {
                                scope.launch {
                                    if (showState.value && !dismissRequested) {
                                        dragOffset.snapTo(
                                            (dragOffset.value + available.y).coerceAtLeast(0f),
                                        )
                                    }
                                }
                                return Offset(0f, available.y)
                            }
                            return Offset.Zero
                        }

                        override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                            if (showState.value && !dismissRequested) {
                                if (dragOffset.value > dismissThreshold ||
                                    available.y > flingThreshold
                                ) {
                                    requestDismiss()
                                } else {
                                    dragOffset.animateTo(0f)
                                }
                            }
                            return Velocity.Zero
                        }
                    }
                }
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .onSizeChanged { sheetHeightPx = it.height }
                        .offset { IntOffset(0, dragOffset.value.roundToInt()) }
                        .nestedScroll(nested)
                        // 拦截面板空白处的点击，避免穿透到下层遮罩触发关闭。
                        .pointerInput(Unit) { detectTapGestures { } }
                        .clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
                        .background(colors.backgroundElevated)
                        .navigationBarsPadding(),
            ) {
                Column(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .draggable(
                                orientation = Orientation.Vertical,
                                state = rememberDraggableState { delta -> dragBy(delta) },
                                onDragStopped = { velocity -> settleDown(velocity) },
                            ),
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
                        // 与下面选项的文字同一条左边界（选项行的内边距是 16dp）。
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
                    )
                }
                content()
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

/**
 * 接管 Dialog 窗口的压暗与动画：
 * - 关掉平台 FLAG_DIM_BEHIND / dimAmount，压暗改由 Compose 自绘；
 * - 关掉平台窗口进出场动画，避免关闭时窗口淡出把压暗残影拖在屏幕上。
 * 平台原本的 dimAmount 通过回调交回，让自绘遮罩保持原有压暗强度。
 */
@Composable
private fun SetupFreeDialogWindow(onBaseDimAmount: (Float) -> Unit) {
    val view = LocalView.current
    SideEffect {
        val window = (view.parent as? DialogWindowProvider)?.window ?: return@SideEffect
        val baseDim = window.attributes.dimAmount
        if (baseDim > 0f) onBaseDimAmount(baseDim)
        window.setDimAmount(0f)
        window.setWindowAnimations(0)
        window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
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
