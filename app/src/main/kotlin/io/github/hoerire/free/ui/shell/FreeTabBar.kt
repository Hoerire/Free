package io.github.hoerire.free.ui.shell

import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import io.github.hoerire.free.theme.FreeTokens
import io.github.hoerire.free.theme.FreeUI
import kotlin.math.abs

/** 悬浮底栏：圆角、离屏幕边缘的留白、以及抬起的高度。 */
private val TabBarCorner = 28.dp
private val TabBarFloatMargin = 8.dp
private val TabBarElevation = 8.dp

/**
 * 把指针在底栏内容坐标里的 x 映射到标签序号。
 *
 * 优先用测得的标签项边界（[bounds] 为相对底栏内容区域的矩形）：落在哪个区间就是哪个标签，
 * 越界时夹到第一个/最后一个；区间之间理论无空隙，万一有就取最近的标签。
 * 还没测量到（首帧）时退回按等宽标签计算。
 */
private fun tabIndexAtX(x: Float, bounds: Array<Rect>, contentWidth: Float): Int {
    val count = FreeTab.entries.size
    if (count <= 1) return 0
    val lastIndex = count - 1
    var hasMeasured = false
    var firstLeft = 0f
    var lastRight = 0f
    for (index in 0 until count) {
        val rect = bounds.getOrNull(index) ?: continue
        if (rect.width <= 0f) continue
        if (!hasMeasured) {
            hasMeasured = true
            firstLeft = rect.left
        }
        lastRight = rect.right
        if (x >= rect.left && x < rect.right) return index
    }
    if (hasMeasured) {
        if (x <= firstLeft) return 0
        if (x >= lastRight) return lastIndex
        var nearest = 0
        var bestDistance = Float.MAX_VALUE
        for (index in 0 until count) {
            val rect = bounds.getOrNull(index) ?: continue
            if (rect.width <= 0f) continue
            val distance =
                when {
                    x < rect.left -> rect.left - x
                    x > rect.right -> x - rect.right
                    else -> 0f
                }
            if (distance < bestDistance) {
                bestDistance = distance
                nearest = index
            }
        }
        return nearest
    }
    if (contentWidth <= 0f) return 0
    val slotWidth = contentWidth / count.toFloat()
    return (x / slotWidth).toInt().coerceIn(0, lastIndex)
}

/**
 * 把指针 x 映射成连续的标签进度（0f..last）：手指在某个标签中心时正好是该标签序号，
 * 在两个标签中心之间按距离线性插值。两个区域的边界恰好对应相邻两页的中点（x.5），
 * 所以选中区域与 pager 当前页自然对齐，同时页面位移完全连续、没有整页翻动。
 */
private fun tabProgressAtX(x: Float, bounds: Array<Rect>, contentWidth: Float): Float {
    val count = FreeTab.entries.size
    if (count <= 1) return 0f
    val last = count - 1
    val centers = FloatArray(count)
    var measuredCount = 0
    for (index in 0 until count) {
        val rect = bounds.getOrNull(index)
        if (rect != null && rect.width > 0f) {
            centers[index] = rect.center.x
            measuredCount += 1
        } else {
            centers[index] = Float.NaN
        }
    }
    if (measuredCount == count) {
        if (x <= centers[0]) return 0f
        if (x >= centers[last]) return last.toFloat()
        for (index in 0 until last) {
            val left = centers[index]
            val right = centers[index + 1]
            if (x >= left && x <= right) {
                val span = right - left
                if (span <= 0f) return index.toFloat()
                return (index + (x - left) / span).coerceIn(0f, last.toFloat())
            }
        }
    }
    // 还没测量到标签边界（首帧）时按等宽标签估算。
    if (contentWidth <= 0f) return 0f
    val slotWidth = contentWidth / count.toFloat()
    return (x / slotWidth - 0.5f).coerceIn(0f, last.toFloat())
}

/**
 * 底部标签栏：五项，图标 + 文字。
 *
 * 选中态由选中标签的主色（图标 + 文字变蓝）表示；未选中为次级色。
 *
 * 在底栏上横向拖动时采用「绝对区域映射」：手指落在哪个标签的区域就立刻切到哪个标签，
 * 往回滑到前一个区域会立刻切回去；松手后停在手指最后的区域。拖动过程中高亮块连续跟随
 * 手指 x，并通过 [onScrubProgress] 上报连续的页面进度（0..last 的小数），外层据此连续
 * 驱动翻页器。单击子项的 [onSelect] 不受影响。
 *
 * 高亮块是绘制出来的全圆角蓝色胶囊（渐变填充 + 顶部高光 + 细描边），**只在底栏拖动期间
 * 出现**：拖动时按手指离当前标签中心的距离横向拉伸、轻微压扁并泛出柔和外发光；松手或
 * 取消后淡出并缩小消失，静止、点击、返回以及内容区滑页时都不绘制，界面只靠选中标签的
 * 蓝色图标/文字表达选中态。
 *
 * 高亮块的摆放与绘制见 [FreeTabBarIndicator]；单个标签项的绘制与点击见 [FreeTabBarItem]；
 * 拖动手势、动画状态及三段动画的启动键留在本函数。
 */
@Composable
internal fun FreeTabBar(
    selected: FreeTab,
    onSelect: (FreeTab) -> Unit,
    onScrubStart: () -> Unit,
    onScrubTarget: (Int) -> Unit,
    onScrubProgress: (Float) -> Unit,
    onScrubEnd: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val currentOnScrubStart by rememberUpdatedState(onScrubStart)
    val currentOnScrubTarget by rememberUpdatedState(onScrubTarget)
    val currentOnScrubProgress by rememberUpdatedState(onScrubProgress)
    val currentOnScrubEnd by rememberUpdatedState(onScrubEnd)
    // 指针手势闭包会长期存活，读取最新的选中标签，避免用首次组合时的旧值判断是否真的换了标签。
    val currentSelected by rememberUpdatedState(selected)
    // 系统触感：CLOCK_TICK 经 View.performHapticFeedback 触发，与项目其它悬浮控件保持一致，
    // 遵循系统「触感反馈」开关，不需要额外权限。只在选中标签真正变化时触发一次。
    val view = LocalView.current
    val hapticTick: () -> Unit = { view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) }

    val tabCount = FreeTab.entries.size
    val density = LocalDensity.current
    // 测得每个标签项的边界（父坐标系 = 底栏可见内容区域），用于把指针 x 映射到标签区域。
    val tabBounds = remember { Array(tabCount) { Rect.Zero } }
    var measuredTabBounds by remember { mutableStateOf(Array(tabCount) { Rect.Zero }) }
    var barWidthPx by remember { mutableFloatStateOf(0f) }
    // 拖动中手指的 x（底栏内容坐标）；null 表示未拖动，此时胶囊隐藏不绘制。
    var dragPointerX by remember { mutableStateOf<Float?>(null) }
    val dragging = dragPointerX != null
    // 拖动拉伸能量（0..1）：手指离当前标签中心越远越大，驱动胶囊拉伸、压扁与外发光。
    var dragEnergy by remember { mutableFloatStateOf(0f) }

    val measured = measuredTabBounds
    val selectedRect = measured.getOrNull(selected.ordinal)?.takeIf { it.width > 0f }
    val firstMeasuredRect = measured.firstOrNull { it.width > 0f }
    val fallbackSlotWidth = if (barWidthPx > 0f) barWidthPx / tabCount.toFloat() else 0f
    val slotWidthPx = selectedRect?.width ?: firstMeasuredRect?.width ?: fallbackSlotWidth
    val selectedCenterX =
        selectedRect?.center?.x
            ?: if (fallbackSlotWidth > 0f) {
                fallbackSlotWidth * (selected.ordinal + 0.5f)
            } else {
                0f
            }
    val indicatorHorizontalInsetPx = with(density) { TabIndicatorHorizontalInset.toPx() }
    val indicatorWidthPx = (slotWidthPx - indicatorHorizontalInsetPx * 2f).coerceAtLeast(0f)

    val indicatorX = remember { Animatable(0f) }
    var indicatorPlaced by remember { mutableStateOf(false) }
    // 胶囊只在底栏拖动时出现：dragPointerX 非 null 即拖动中。
    // 拉伸量（0 静止、1 最大）与可见度（0 隐藏、1 完全显示）都由动画平滑过渡。
    val indicatorStretch = remember { Animatable(0f) }
    val indicatorVisibility = remember { Animatable(0f) }

    // 拖动中：高亮块直接贴住手指 x（只夹在底栏可见区域内），保证连续跟手不滞后。
    LaunchedEffect(dragPointerX, indicatorWidthPx, barWidthPx) {
        val pointerX = dragPointerX ?: return@LaunchedEffect
        if (indicatorWidthPx <= 0f || barWidthPx <= 0f) return@LaunchedEffect
        val target = clampIndicatorCenter(pointerX, indicatorWidthPx / 2f, barWidthPx)
        indicatorPlaced = true
        indicatorX.snapTo(target)
    }

    // 拖动中拉伸量平滑追手指；松手后用略带回弹的弹簧收拢回 0。
    LaunchedEffect(dragging, dragEnergy, indicatorWidthPx) {
        if (indicatorWidthPx <= 0f) return@LaunchedEffect
        indicatorStretch.animateTo(
            targetValue = if (dragging) dragEnergy else 0f,
            animationSpec = if (dragging) TabIndicatorStretchSpring else TabIndicatorReturnSpring,
        )
    }

    // 胶囊只在拖动期间可见：进入横向拖动后快速淡入，松手/取消后淡出（绘制层同时缩小消失）。
    LaunchedEffect(dragging) {
        if (dragging) {
            indicatorVisibility.animateTo(
                targetValue = 1f,
                animationSpec = tween(
                    durationMillis = TabIndicatorAppearMs,
                    easing = FastOutSlowInEasing,
                ),
            )
        } else {
            indicatorVisibility.animateTo(
                targetValue = 0f,
                animationSpec = tween(
                    durationMillis = TabIndicatorDisappearMs,
                    easing = FastOutSlowInEasing,
                ),
            )
        }
    }

    Box(
        modifier =
            modifier
                .navigationBarsPadding()
                .padding(horizontal = FreeTokens.pageHorizontal, vertical = TabBarFloatMargin)
                .fillMaxWidth()
                .shadow(
                    elevation = TabBarElevation,
                    shape = RoundedCornerShape(TabBarCorner),
                    clip = false,
                )
                .clip(RoundedCornerShape(TabBarCorner))
                .background(FreeUI.colors.backgroundElevated)
                .height(FreeTokens.tabBarHeight)
                .onGloballyPositioned { coordinates ->
                    val width = coordinates.size.width.toFloat()
                    if (barWidthPx != width) barWidthPx = width
                }
                // 手势挂在底栏自身可见区域上：不拦截底栏外的区域，也不影响子项单击。
                // detectHorizontalDragGestures 先过横向 touch slop，纵向抖动/轻点不会进入拖动。
                .pointerInput(Unit) {
                    var activeIndex = -1
                    val count = FreeTab.entries.size
                    // 手指离所在标签中心越远，胶囊拉伸越明显；离中心为 0，到区域边界达到 1。
                    fun energyAt(pointerX: Float, index: Int): Float {
                        val rect = tabBounds.getOrNull(index)?.takeIf { it.width > 0f }
                        val slotWidth = (rect?.width ?: (size.width / count.toFloat())).coerceAtLeast(1f)
                        val center = rect?.center?.x ?: pointerX
                        return (abs(pointerX - center) / (slotWidth * 0.5f)).coerceIn(0f, 1f)
                    }
                    fun progressAt(pointerX: Float): Float =
                        tabProgressAtX(pointerX, tabBounds, size.width.toFloat())
                    detectHorizontalDragGestures(
                        onDragStart = { startOffset ->
                            // 拖动开始就按当前指针位置所在区域定位，不依赖累积位移。
                            dragPointerX = startOffset.x
                            activeIndex = tabIndexAtX(startOffset.x, tabBounds, size.width.toFloat())
                            dragEnergy = energyAt(startOffset.x, activeIndex)
                            currentOnScrubStart()
                            currentOnScrubTarget(activeIndex)
                            // 起手落在其它标签区域时同样计为一次真实切标签；落在当前标签上不触发触感。
                            if (activeIndex != currentSelected.ordinal) hapticTick()
                            // 连续页面进度每帧上报，手指移动多少页面就走多少，不按区域整页跳。
                            currentOnScrubProgress(progressAt(startOffset.x))
                        },
                        onDragEnd = {
                            val finalIndex = activeIndex.coerceAtLeast(0)
                            dragPointerX = null
                            dragEnergy = 0f
                            currentOnScrubEnd(finalIndex)
                        },
                        onDragCancel = {
                            val finalIndex = activeIndex.coerceAtLeast(0)
                            dragPointerX = null
                            dragEnergy = 0f
                            currentOnScrubEnd(finalIndex)
                        },
                    ) { change, _ ->
                        change.consume()
                        val pointerX = change.position.x
                        dragPointerX = pointerX
                        val index = tabIndexAtX(pointerX, tabBounds, size.width.toFloat())
                        // 只有进入不同标签区域才上报选中区域变化；页面进度则每帧连续上报。
                        if (index != activeIndex) {
                            activeIndex = index
                            currentOnScrubTarget(index)
                            // 拖过区域边界才触发一次，区域内每帧移动不重复震动。
                            hapticTick()
                        }
                        dragEnergy = energyAt(pointerX, activeIndex)
                        currentOnScrubProgress(progressAt(pointerX))
                    }
                },
    ) {
        if (indicatorWidthPx > 0f) {
            FreeTabBarIndicator(
                indicatorX = indicatorX,
                indicatorStretch = indicatorStretch,
                indicatorVisibility = indicatorVisibility,
                // 以函数而不是取值传入：该状态只在布局阶段读取，变化时只触发重新布局，不触发重组。
                isPlaced = { indicatorPlaced },
                indicatorWidthPx = indicatorWidthPx,
                barWidthPx = barWidthPx,
                selectedCenterX = selectedCenterX,
            )
        }
        Row(modifier = Modifier.fillMaxSize()) {
            FreeTab.entries.forEach { tab ->
                FreeTabBarItem(
                    tab = tab,
                    selected = selected,
                    tabBounds = tabBounds,
                    onTabBoundsChanged = { measuredTabBounds = it },
                    hapticTick = hapticTick,
                    onSelect = onSelect,
                )
            }
        }
    }
}
