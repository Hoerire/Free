package io.github.hoerire.free.ui.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshots.SnapshotStateList
import io.github.hoerire.free.ui.navigation.AppRoute
import androidx.annotation.StringRes
import io.github.hoerire.free.R
import io.github.hoerire.free.theme.FreeIconSpec
import io.github.hoerire.free.ui.component.FreeIcons
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.key
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.ui.Modifier
import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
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
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInParent
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import io.github.hoerire.free.theme.FreeIcon
import io.github.hoerire.free.theme.FreeText
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.IntOffset
import kotlin.math.roundToInt

/**
 * 一条标签的返回栈：栈底固定是 [root]，永不弹出。
 *
 * 保存形式是路由 key 列表（listSaver）——不用类名：R8 会合并结构相同的
 * 路由类，`javaClass` 不再唯一。恢复时补回根页，异常数据也不会让标签栈空掉。
 *
 * 保存键由根路由 key 拼成显式键，不随调用点的源码位置变化：界面文件拆分或宿主改写后，
 * 返回栈不再因为位置键改变而重置。键带下划线前缀，不与自动生成的位置键（三十六进制）重名；
 * 各标签根页 key 互不相同，因此在同一个保存域内也不会互相冲突。显式键只对之后保存的状态生效，
 * 更早版本按位置键保存的栈无法恢复。
 */
@Composable
internal fun rememberFreeRouteStack(root: AppRoute): SnapshotStateList<AppRoute> =
    rememberSaveable(key = "route_stack_" + root.key, saver = freeRouteStackSaver(root)) {
        mutableStateListOf(root)
    }

private fun freeRouteStackSaver(root: AppRoute) =
    listSaver<SnapshotStateList<AppRoute>, String>(
        save = { stack -> stack.map { route -> route.key } },
        restore = { names ->
            val saved = names.mapNotNull(::routeOfKey)
            // 根页必须在栈底：缺失时补回，重复的只保留第一项。
            val normalized =
                (if (saved.firstOrNull() == root) saved else listOf(root) + saved)
                    .filterIndexed { index, route -> index == 0 || route != root }
            mutableStateListOf(*normalized.toTypedArray())
        },
    )

/** key 映射回路由对象；新增路由必须在这里登记，否则该路由恢复后会被丢掉。 */
private fun routeOfKey(key: String): AppRoute? =
    when (key) {
        AppRoute.Settings.key -> AppRoute.Settings
        AppRoute.PinnedApps.key -> AppRoute.PinnedApps
        AppRoute.Blacklist.key -> AppRoute.Blacklist
        AppRoute.BlacklistPicker.key -> AppRoute.BlacklistPicker
        AppRoute.ZoomOptions.key -> AppRoute.ZoomOptions
        AppRoute.ZoomLaunchScenes.key -> AppRoute.ZoomLaunchScenes
        AppRoute.ZoomSceneExcluded.key -> AppRoute.ZoomSceneExcluded
        AppRoute.PanelHidden.key -> AppRoute.PanelHidden
        AppRoute.PanelHiddenPicker.key -> AppRoute.PanelHiddenPicker
        AppRoute.StatusScrollFilter.key -> AppRoute.StatusScrollFilter
        AppRoute.StatusScrollFilterPicker.key -> AppRoute.StatusScrollFilterPicker
        AppRoute.StatusIcons.key -> AppRoute.StatusIcons
        AppRoute.HiddenIcons.key -> AppRoute.HiddenIcons
        AppRoute.LockScreen.key -> AppRoute.LockScreen
        AppRoute.AutoDock.key -> AppRoute.AutoDock
        AppRoute.AutoDockPicker.key -> AppRoute.AutoDockPicker
        AppRoute.DragUnlock.key -> AppRoute.DragUnlock
        AppRoute.DragUnlockPicker.key -> AppRoute.DragUnlockPicker
        AppRoute.ZoomExcluded.key -> AppRoute.ZoomExcluded
        AppRoute.ZoomExcludedPicker.key -> AppRoute.ZoomExcludedPicker
        AppRoute.RadialSettings.key -> AppRoute.RadialSettings
        AppRoute.RadialShimmer.key -> AppRoute.RadialShimmer
        AppRoute.RadialRange.key -> AppRoute.RadialRange
        AppRoute.RadialSceneBlock.key -> AppRoute.RadialSceneBlock
        AppRoute.RadialSize.key -> AppRoute.RadialSize
        AppRoute.RadialEffect.key -> AppRoute.RadialEffect
        AppRoute.ZoomGesture.key -> AppRoute.ZoomGesture
        AppRoute.SystemEnhance.key -> AppRoute.SystemEnhance
        AppRoute.StatusScrollNotification.key -> AppRoute.StatusScrollNotification
        AppRoute.BubbleNotification.key -> AppRoute.BubbleNotification
        AppRoute.About.key -> AppRoute.About
        AppRoute.Licenses.key -> AppRoute.Licenses
        AppRoute.Changelog.key -> AppRoute.Changelog
        else -> null
    }

/**
 * 底部四个一级标签：首页、底角、小窗、系统。
 *
 * 手势指底角呼出菜单那一条链路：扇形尺寸、微光、效果都在它自己的返回栈里。
 * 「关于」不占标签，它是首页推入的二级页。
 */
internal enum class FreeTab(
    val root: AppRoute,
    @StringRes val labelRes: Int,
    val icon: FreeIconSpec,
) {
    Home(AppRoute.Settings, R.string.tab_home, FreeIcons.Home),
    Gesture(AppRoute.RadialSettings, R.string.tab_gesture, FreeIcons.Gesture),
    Zoom(AppRoute.ZoomOptions, R.string.tab_zoom, FreeIcons.PictureInPicture),
    Enhance(AppRoute.SystemEnhance, R.string.tab_enhance, FreeIcons.Tune),
    ;

    companion object {
        /** 恢复出的序号越界时退回第一个标签，界面不会空掉。 */
        fun of(index: Int): FreeTab = FreeTab.entries.getOrElse(index) { Home }
    }
}

/**
 * 标签页内容容器：只负责按标签保存/恢复可保存状态（滚动位置等）并承载页面内容。
 *
 * 切换标签的视觉过渡**不在这里做**：
 * 每次进入组合都把整页 alpha 从 0 淡入到 1 并叠在 pager 的横向滑动上，
 * 会表现为「整页替换后再淡入」；跟手拖动时新页也先是透明的，衔接不连续。
 * 所以只由外层 pager 做纯横向滑动（见 FreeNavHost），不叠加缩放/透明度，
 * 相邻页边缘始终贴合，不会露出页间竖缝；页面一进入视口就是完整内容并随手势实时位移。
 *
 * [states] 由外壳（FreeNavHost）持有并传入：pager 把远处页面移出组合后，
 * 页面里 rememberSaveable 的滚动位置仍保存在这个 holder 里，切回来能原样恢复。
 */
@Composable
internal fun FreeTabContent(
    tab: FreeTab,
    states: SaveableStateHolder,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Box(modifier = modifier) {
        key(tab) {
            states.SaveableStateProvider(tab.name) {
                content()
            }
        }
    }
}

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
 * 底部标签栏：四项，图标 + 文字。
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

/** 底栏图标边长：图形尺寸，不是页面间距，所以不进 FreeTokens。 */
private val TabIconSize = 22.dp

/** 图标与文字之间的间距。 */
private val TabIconTextGap = 2.dp

/**
 * 底部标签栏的单个标签项：图标在上、文字在下，整项按「标签」角色响应点击。
 *
 * 点击只在切到别的标签时触发系统触感，点击已选中的标签不震动。按压反馈由按压状态驱动的背景色实现，
 * indication 传 null，不绘制系统水波纹。
 *
 * @param tabBounds 底栏全部标签项的边界（父坐标系 = 底栏可见内容区域）；本项测得的边界原地写入其中，
 *   拖动手势据此把指针 x 映射到标签区域。
 * @param onTabBoundsChanged 本项边界变化后的回调，参数为写入后的边界数组副本。界面状态按数组引用判断
 *   是否变化，原地改写不会触发重组，所以回传副本而不回传共享数组。
 * @param hapticTick 系统触感回调，与拖动切标签共用同一个实例。
 * @param onSelect 点击标签后的回调。
 */
@Composable
internal fun RowScope.FreeTabBarItem(
    tab: FreeTab,
    selected: FreeTab,
    tabBounds: Array<Rect>,
    onTabBoundsChanged: (Array<Rect>) -> Unit,
    hapticTick: () -> Unit,
    onSelect: (FreeTab) -> Unit,
) {
    val active = tab == selected
    // 未选中使用黑色而非灰色：灰色在悬浮底栏上显得浑浊；选中时变为蓝色。
    val tint =
        if (active) {
            FreeUI.colors.primary
        } else {
            FreeUI.colors.labelPrimary
        }
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val pressColor by animateColorAsState(
        targetValue =
            if (pressed) {
                FreeUI.colors.primary.copy(alpha = 0.08f)
            } else {
                Color.Transparent
            },
        label = "tab-press",
    )
    Column(
        modifier =
            Modifier
                .weight(1f)
                .fillMaxHeight()
                .onGloballyPositioned { coordinates ->
                    val rect = coordinates.boundsInParent()
                    val index = tab.ordinal
                    if (tabBounds[index] != rect) {
                        tabBounds[index] = rect
                        onTabBoundsChanged(tabBounds.copyOf())
                    }
                }
                .clip(RoundedCornerShape(14.dp))
                .background(pressColor)
                .selectable(
                    selected = active,
                    interactionSource = interaction,
                    indication = null,
                    role = Role.Tab,
                    onClick = {
                        // 点已选中的标签不震动；只有真正切到别的标签才触发系统触感。
                        if (tab != selected) hapticTick()
                        onSelect(tab)
                    },
                ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        FreeIcon(
            spec = tab.icon,
            contentDescription = null,
            modifier = Modifier.size(TabIconSize),
            tint = tint,
        )
        Spacer(Modifier.height(TabIconTextGap))
        FreeText(
            text = stringResource(tab.labelRes),
            style = FreeUI.textStyles.bodyS,
            color = tint,
        )
    }
}

/**
 * 底栏的两类收起状态。
 *
 * 1. **滚动收起**：页面列表向上滚动（查看后面的内容）时，悬浮底栏会遮挡列表靠近底部的一段；
 *    此时将其收起；往回滚动（查看前面的内容）或回到列表顶部时再放出。
 * 2. **页面声明收起**：标签页内部还有自己的 pageStack（例如系统页内部的手势相关/贴边浮标/更多面板二级页、
 *    气泡通知页的子页）。这些页面不经 [io.github.hoerire.free.ui.navigation.FreeNavHost] 的顶层栈，
 *    由对应标签页在离开根页时调用 [pushImmersive]、回到根页时调用 [popImmersive] 登记；
 *    栈里只要还有一层二级页，底栏就不出现。
 *
 * 状态由 [io.github.hoerire.free.ui.navigation.FreeNavHost] 持有、经 CompositionLocal 往下发：
 * 页面骨架只负责报告自身是否为二级页，显示时机由外壳统一决定。
 */
internal class FreeTabBarVisibility {
    /** 滚动收起。 */
    var hidden by mutableStateOf(false)
        private set

    /** 当前组合里声明了「二级页」的层数（弹栈时逐层减）。 */
    var immersivePages by mutableIntStateOf(0)
        private set

    /** 是否有页面把自己的二级页压在了标签根页之上。 */
    val immersive: Boolean
        get() = immersivePages > 0

    fun hide() {
        hidden = true
    }

    fun show() {
        hidden = false
    }

    /** 压入一层内部二级页：底栏让位。 */
    fun pushImmersive() {
        immersivePages += 1
    }

    /** 弹出内部二级页；回到标签根页时把滚动收起也一起复位。 */
    fun popImmersive() {
        immersivePages = (immersivePages - 1).coerceAtLeast(0)
        if (immersivePages == 0) show()
    }
}

/** 页面骨架从这里拿底栏状态；没有外壳（预览、弹窗）时为 null，保持不动。 */
internal val LocalFreeTabBarVisibility =
    staticCompositionLocalOf<FreeTabBarVisibility?> { null }

/** 跟手高亮块的上/下留白；外形在绘制阶段按高度取全圆角胶囊。 */
private val TabIndicatorVerticalInset = 4.dp

/** 跟手高亮块的左/右留白：底栏用「标签槽宽减去左右留白」得到高亮块的静止宽度。 */
internal val TabIndicatorHorizontalInset = 4.dp

/** 拖动时胶囊最大横向拉伸量；超过后不再变长，避免遮住相邻标签。 */
private val TabIndicatorMaxStretch = 12.dp

/** 拖动拉伸时胶囊最多压扁的高度比例（0.06 = 6%）。 */
private const val TabIndicatorDragSquash = 0.06f

/** 拖动中胶囊拉伸量跟随手指的弹簧：阻尼较高，跟手但不抖。 */
internal val TabIndicatorStretchSpring =
    spring<Float>(
        dampingRatio = 0.85f,
        stiffness = Spring.StiffnessMedium,
    )

/** 松手后胶囊回弹到基础尺寸的弹簧：略带回弹，形成收拢的动态。 */
internal val TabIndicatorReturnSpring =
    spring<Float>(
        dampingRatio = 0.55f,
        stiffness = Spring.StiffnessMediumLow,
    )

/** 拖动开始时胶囊的淡入时长（毫秒）：很快出现，不影响跟手。 */
internal const val TabIndicatorAppearMs = 90

/** 松手/取消后胶囊淡出并缩小消失的时长（毫秒）。 */
internal const val TabIndicatorDisappearMs = 180

/** 高亮块中心夹在底栏可见区域内，手指滑出底栏时高亮不越界。 */
internal fun clampIndicatorCenter(x: Float, halfWidth: Float, contentWidth: Float): Float {
    if (contentWidth <= 0f || halfWidth <= 0f) return x
    val maxCenter = (contentWidth - halfWidth).coerceAtLeast(halfWidth)
    return x.coerceIn(halfWidth, maxCenter)
}

/**
 * 绘制选中胶囊。
 *
 * 视觉由四层组成：拖动时才出现的柔和外发光、上亮下柔的主色竖向渐变填充、顶部玻璃高光、
 * 一圈随高度渐隐的细描边。胶囊外形始终是全圆角（半径 = 高度的一半），与悬浮底栏的圆角呼应。
 *
 * @param baseWidth 胶囊静止宽度（标签槽宽减去左右留白）。
 * @param stretch 拖动拉伸量，0 为静止、1 为最大拉伸；回弹时允许轻微负值以产生收拢。
 * @param pop 切换/松手时的弹性缩放系数，静止为 1。
 * @param maxStretch [stretch] 为 1 时增加的宽度（px）。
 */
private fun DrawScope.drawTabIndicator(
    primary: Color,
    isDark: Boolean,
    baseWidth: Float,
    stretch: Float,
    pop: Float,
    maxStretch: Float,
) {
    val clampedStretch = stretch.coerceIn(-0.25f, 1.2f)
    // 外发光、压扁和提亮只看正向拉伸；负值只用于回弹收拢。
    val energy = clampedStretch.coerceIn(0f, 1f)
    val width = ((baseWidth + maxStretch * clampedStretch) * pop).coerceIn(0f, size.width)
    val height = (size.height * (1f - TabIndicatorDragSquash * energy) * pop).coerceIn(0f, size.height)
    if (width <= 0f || height <= 0f) return
    val left = (size.width - width) / 2f
    val top = (size.height - height) / 2f
    val corner = height / 2f

    // 1. 拖动能量越高，外发光越明显；双层叠加模拟柔和的羽化边缘。
    if (energy > 0.01f) {
        val glowSpread = (2.5.dp.toPx() + maxStretch * 0.18f) * energy
        val glowAlpha = (if (isDark) 0.22f else 0.14f) * energy
        drawRoundRect(
            color = primary.copy(alpha = glowAlpha * 0.55f),
            topLeft = Offset(left - glowSpread, top - glowSpread),
            size = Size(width + glowSpread * 2f, height + glowSpread * 2f),
            cornerRadius = CornerRadius(corner + glowSpread),
        )
        val innerSpread = glowSpread * 0.5f
        drawRoundRect(
            color = primary.copy(alpha = glowAlpha),
            topLeft = Offset(left - innerSpread, top - innerSpread),
            size = Size(width + innerSpread * 2f, height + innerSpread * 2f),
            cornerRadius = CornerRadius(corner + innerSpread),
        )
    }

    // 2. 主体：上亮下柔的主色渐变，拖动时随能量略微加深。
    val fillTopAlpha =
        (if (isDark) 0.30f else 0.20f) + 0.05f * energy
    val fillBottomAlpha =
        (if (isDark) 0.14f else 0.09f) + 0.03f * energy
    drawRoundRect(
        brush =
            Brush.verticalGradient(
                colors =
                    listOf(
                        primary.copy(alpha = fillTopAlpha.coerceAtMost(0.70f)),
                        primary.copy(alpha = fillBottomAlpha.coerceAtMost(0.70f)),
                    ),
                startY = top,
                endY = top + height,
            ),
        topLeft = Offset(left, top),
        size = Size(width, height),
        cornerRadius = CornerRadius(corner),
    )

    // 3. 顶部玻璃高光：只覆盖上半部分并渐隐到全透明，浅色下略强、深色下减弱。
    val sheenInset = 1.dp.toPx()
    val innerWidth = width - sheenInset * 2f
    val innerHeight = height - sheenInset * 2f
    if (innerWidth > 0f && innerHeight > 0f) {
        val sheenHeight = innerHeight * 0.48f
        val sheenCorner = minOf(corner - sheenInset, sheenHeight / 2f).coerceAtLeast(0f)
        val sheenAlpha = if (isDark) 0.16f else 0.40f
        drawRoundRect(
            brush =
                Brush.verticalGradient(
                    colors =
                        listOf(
                            Color.White.copy(alpha = sheenAlpha),
                            Color.White.copy(alpha = 0f),
                        ),
                    startY = top + sheenInset,
                    endY = top + sheenInset + sheenHeight,
                ),
            topLeft = Offset(left + sheenInset, top + sheenInset),
            size = Size(innerWidth, sheenHeight),
            cornerRadius = CornerRadius(sheenCorner),
        )
    }

    // 4. 细描边：顶部偏亮、底部几乎隐没，让胶囊边缘在浅色底栏上也清晰。
    val strokeInset = 0.5.dp.toPx()
    val strokeWidth = 1.dp.toPx()
    val borderWidth = width - strokeInset * 2f
    val borderHeight = height - strokeInset * 2f
    if (borderWidth > 0f && borderHeight > 0f) {
        drawRoundRect(
            brush =
                Brush.verticalGradient(
                    colors =
                        listOf(
                            primary.copy(alpha = if (isDark) 0.55f else 0.42f),
                            primary.copy(alpha = 0.08f),
                        ),
                    startY = top,
                    endY = top + height,
                ),
            topLeft = Offset(left + strokeInset, top + strokeInset),
            size = Size(borderWidth, borderHeight),
            cornerRadius = CornerRadius((corner - strokeInset).coerceAtLeast(0f)),
            style = Stroke(width = strokeWidth),
        )
    }
}

/**
 * 底部标签栏的跟手高亮块：全圆角主色胶囊，只在底栏上横向拖动期间出现。
 *
 * 位置、拉伸量与可见度三段动画的状态由 [FreeTabBar] 持有并经参数传入，本函数只负责摆放与绘制；
 * 状态与拖动手势留在同一层，三段动画才能直接以拖动状态作为启动键。
 *
 * @param indicatorX 高亮块中心 x（底栏内容坐标），拖动中吸附到手指位置。
 * @param indicatorStretch 拉伸量：0 为静止，1 为最大拉伸。
 * @param indicatorVisibility 可见度：0 为完全隐藏，1 为完全显示。
 * @param isPlaced 是否已按手指位置摆放过。以函数传入而不取值传入：该状态只在布局阶段读取，
 *   变化时只触发重新布局，不触发重组。
 * @param indicatorWidthPx 高亮块静止宽度（px）。
 * @param barWidthPx 底栏内容宽度（px），高亮块中心夹在此范围内。
 * @param selectedCenterX 选中标签中心的 x；按手指摆放之前，高亮块画在这里。
 */
@Composable
internal fun FreeTabBarIndicator(
    indicatorX: Animatable<Float, AnimationVector1D>,
    indicatorStretch: Animatable<Float, AnimationVector1D>,
    indicatorVisibility: Animatable<Float, AnimationVector1D>,
    isPlaced: () -> Boolean,
    indicatorWidthPx: Float,
    barWidthPx: Float,
    selectedCenterX: Float,
) {
    val density = LocalDensity.current
    val primary = FreeUI.colors.primary
    val isDark = FreeUI.isDark
    val maxStretchPx = with(density) { TabIndicatorMaxStretch.toPx() }
    // 容器宽度预留最大拉伸量，胶囊始终在容器内居中绘制，拉伸只需重绘不必重新布局。
    val holderWidthPx = indicatorWidthPx + maxStretchPx
    Box(
        modifier =
            Modifier
                .offset {
                    // 首次测量完成前先画在选中标签中心，避免第一帧闪到最左边。
                    val stretch = indicatorStretch.value.coerceIn(-0.25f, 1.2f)
                    // 拉伸后的胶囊更宽，夹取中心时按拉伸后的半宽算，避免贴边时被裁掉。
                    val halfWidth = (indicatorWidthPx + maxStretchPx * stretch.coerceAtLeast(0f)) / 2f
                    val centerX =
                        if (isPlaced()) {
                            clampIndicatorCenter(indicatorX.value, halfWidth, barWidthPx)
                        } else {
                            selectedCenterX
                        }
                    IntOffset(
                        (centerX - holderWidthPx / 2f).roundToInt(),
                        0,
                    )
                }
                .width(with(density) { holderWidthPx.toDp() })
                .fillMaxHeight()
                .padding(vertical = TabIndicatorVerticalInset)
                // 静止时可见度为 0（完全不绘制）；拖动时淡入，松手后边淡出边缩到 0.84。
                .graphicsLayer {
                    val visibility = indicatorVisibility.value.coerceIn(0f, 1f)
                    alpha = visibility
                    val shrink = 0.84f + 0.16f * visibility
                    scaleX = shrink
                    scaleY = shrink
                }
                .drawBehind {
                    if (indicatorVisibility.value > 0.001f) {
                        drawTabIndicator(
                            primary = primary,
                            isDark = isDark,
                            baseWidth = indicatorWidthPx,
                            stretch = indicatorStretch.value,
                            pop = 1f,
                            maxStretch = maxStretchPx,
                        )
                    }
                },
    )
}
