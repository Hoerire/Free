package io.github.hoerire.free.ui.component

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.hoerire.free.theme.FreeUI
import io.github.hoerire.free.theme.FreeText
import android.view.WindowManager
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.window.DialogWindowProvider
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * 自研界面组件集中的提示对话框：对话框容器与底部按钮条。
 *
 * 对话框容器定义圆角、底色与内边距；压暗与窗口动画沿用平台 Dialog 的默认行为，不做接管。
 */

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

/**
 * 自研界面组件集中的底部选择面板：可下滑收起的面板容器及其窗口设置。
 *
 * 面板自带把手与标题，内容槽由调用方提供；遮罩、压暗与进出场动画的取舍见 [FreeBottomSheet]。
 */

/**
 * 底部选择面板：标题 + 内容，顶部圆角，点击面板外关闭。
 *
 * 支持下滑收起：把手与标题这一条可以直接拖；内容区（可滚动列表）滚到顶后继续向下拖动时，
 * 通过嵌套滚动把面板一起带下去；松手时位移超过阈值或速度超过阈值就关闭，否则弹回原位。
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
    // 面板当前被向下拖动的距离（像素）：0 表示原位。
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
            // 内容区是竖向滚动列表：滚到顶后继续向下拖动时，剩余位移交给面板。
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
                        // 与下方内容里的设置行同一条左边界（设置行的水平内边距是 16dp）。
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
