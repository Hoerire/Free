package io.github.hoerire.free.window

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.hoerire.free.config.PinnedTarget
import io.github.hoerire.free.config.PinnedTargetCodec
import io.github.hoerire.free.platform.coloros.RadialEntry
import io.github.hoerire.free.theme.AppEntryIconShape
import io.github.hoerire.free.theme.FreeText
import io.github.hoerire.free.theme.LocalMorePanelColors
import kotlin.math.roundToInt
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import io.github.hoerire.free.logic.RadialMeteorTail
import io.github.hoerire.free.logic.RadialShimmerFrame
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager

/**
 * 内建「更多」面板：从触发角长开的圆角面板，内容是可滚动的应用与工具列表。
 *
 * 面板自身的触摸只用于重新计时面板超时；面板之外的触摸由浮层的另一层处理。
 *
 * @param inputEnabled 内容动画结束后才接受滚动与点击。
 * @param onTouch 面板收到按下时执行。
 */
@Composable
internal fun CornerRadialMorePanel(
    metrics: PanelVisualMetrics,
    panelProgress: Animatable<Float, *>,
    contentProgress: Animatable<Float, *>,
    inputEnabled: Boolean,
    animationsEnabled: Boolean,
    anchorOnLeft: Boolean,
    entries: List<RadialEntry>,
    images: Map<PinnedTarget, ImageBitmap>,
    onEntryCommitted: (RadialEntry) -> Unit,
    onTouch: () -> Unit,
) {
    val density = LocalDensity.current
    val panelColors = LocalMorePanelColors.current
    val panelColor = panelColors.surface.copy(alpha = PANEL_SURFACE_ALPHA)
    val labelColor = panelColors.onSurface
    val bounds = metrics.bounds
    val width = with(density) { bounds.width.toDp() }
    val height = with(density) { bounds.height.toDp() }
    val cornerRadius = with(density) { metrics.cornerRadius.toDp() }
    val horizontalPadding = with(density) { metrics.contentHorizontalPadding.toDp() }
    val verticalPadding = with(density) { metrics.topPadding.toDp() }
    val cellHeight = with(density) { metrics.cellHeight.toDp() }
    val iconSize = with(density) { metrics.iconDiameter.toDp() }
    val labelGap = with(density) { (metrics.labelTopOffset - metrics.iconDiameter / 2f).toDp() }
    val labelSize = with(density) { metrics.labelTextSize.toSp() }

    Box(
        modifier =
            Modifier
                .absoluteOffset { IntOffset(bounds.left.roundToInt(), bounds.top.roundToInt()) }
                .requiredSize(width = width, height = height)
                .panelReveal(
                    progress = {
                        if (animationsEnabled) panelProgress.value else 1f
                    },
                    seedSize = metrics.iconDiameter,
                    cornerRadius = metrics.cornerRadius,
                    anchorOnLeft = anchorOnLeft,
                )
                .squircleSurface(color = panelColor, cornerRadius = cornerRadius)
                .pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        onTouch()
                        waitForUpOrCancellation()
                    }
                },
    ) {
        LazyVerticalGrid(
            columns = GridCells.Fixed(metrics.columns),
            modifier =
                Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val progress =
                            if (animationsEnabled) {
                                contentProgress.value.coerceIn(0f, 1f)
                            } else {
                                1f
                            }
                        alpha = progress
                        translationY =
                            (1f - progress) *
                                metrics.iconDiameter *
                                PANEL_CONTENT_TRANSLATION_FRACTION
                        compositingStrategy = CompositingStrategy.ModulateAlpha
                    },
            contentPadding =
                PaddingValues(
                    horizontal = horizontalPadding,
                    vertical = verticalPadding,
                ),
            verticalArrangement = Arrangement.Top,
            userScrollEnabled = inputEnabled,
        ) {
            items(
                items = entries,
                key = { entry -> PinnedTargetCodec.encode(entry.target) },
            ) { entry ->
                CornerRadialPanelCell(
                    entry = entry,
                    images = images,
                    cellHeight = cellHeight,
                    iconSize = iconSize,
                    labelGap = labelGap,
                    labelColor = labelColor,
                    labelSize = labelSize,
                    inputEnabled = inputEnabled,
                    onEntryCommitted = onEntryCommitted,
                )
            }
        }
    }
}

/** 更多面板里的一格：图标与单行标签，点击即提交该条目。 */
@Composable
private fun CornerRadialPanelCell(
    entry: RadialEntry,
    images: Map<PinnedTarget, ImageBitmap>,
    cellHeight: Dp,
    iconSize: Dp,
    labelGap: Dp,
    labelColor: Color,
    labelSize: TextUnit,
    inputEnabled: Boolean,
    onEntryCommitted: (RadialEntry) -> Unit,
) {
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .height(cellHeight)
                .clickable(enabled = inputEnabled) {
                    onEntryCommitted(entry)
                },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        images[entry.target]?.let { image ->
            Image(
                bitmap = image,
                contentDescription = null,
                // 「更多」面板里的工具图标同样是满幅正方形，统一按列表圆角裁切。
                modifier = Modifier.size(iconSize).clip(AppEntryIconShape),
                filterQuality = FilterQuality.High,
            )
        }
        Spacer(modifier = Modifier.height(labelGap))
        FreeText(
            text = entry.label,
            modifier = Modifier.fillMaxWidth(),
            color = labelColor,
            fontSize = labelSize,
            letterSpacing = 0.sp,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 面板内容淡入时自下而上的位移，相对图标直径的比例。 */
private const val PANEL_CONTENT_TRANSLATION_FRACTION = 0.12f

private const val PANEL_SURFACE_ALPHA = 253f / 255f

/**
 * 面板入场：可见范围从触发角的图标大小长到整个面板，内容本身不缩放。
 * 形状按连续圆角裁剪，轮廓由 [addSquircleRect] 生成。
 */
private fun Modifier.panelReveal(
    progress: () -> Float,
    seedSize: Float,
    cornerRadius: Float,
    anchorOnLeft: Boolean,
): Modifier =
    drawWithCache {
        val revealPath = Path()
        onDrawWithContent {
            val revealProgress = progress()
            val revealWidth = PanelRevealMotion.extent(size.width, seedSize, revealProgress)
            val revealHeight = PanelRevealMotion.extent(size.height, seedSize, revealProgress)
            val revealLeft =
                PanelRevealMotion.horizontalOffset(size.width, revealWidth, anchorOnLeft)
            val revealTop = PanelRevealMotion.verticalOffset(size.height, revealHeight)
            revealPath.rewind()
            revealPath.addSquircleRect(
                width = revealWidth,
                height = revealHeight,
                cornerRadius = cornerRadius,
            )
            translate(left = revealLeft, top = revealTop) {
                clipPath(revealPath) {
                    translate(left = -revealLeft, top = -revealTop) {
                        this@onDrawWithContent.drawContent()
                    }
                }
            }
        }
    }

/**
 * 系统进程内不引入 UI 库的本地实现：把连续圆角矩形写入路径。
 *
 * 半径先按 [SQUIRCLE_RADIUS_EXTENSION] 放大，再用短边一半截断；四角各用一段三次贝塞尔过渡，
 * 控制点沿相邻两边各偏移半径的 [SQUIRCLE_CORNER_CONTROL]，直线段与曲线段在衔接处保持切向连续。
 */
private fun Path.addSquircleRect(
    width: Float,
    height: Float,
    cornerRadius: Float,
) {
    if (width <= 0f || height <= 0f) return
    val radius = (cornerRadius * SQUIRCLE_RADIUS_EXTENSION).coerceIn(0f, minOf(width, height) * 0.5f)
    if (radius <= 0f) {
        addRect(Rect(0f, 0f, width, height))
        return
    }
    val control = radius * SQUIRCLE_CORNER_CONTROL
    moveTo(radius, 0f)
    lineTo(width - radius, 0f)
    cubicTo(width - control, 0f, width, control, width, radius)
    lineTo(width, height - radius)
    cubicTo(width, height - control, width - control, height, width - radius, height)
    lineTo(radius, height)
    cubicTo(control, height, 0f, height - control, 0f, height - radius)
    lineTo(0f, radius)
    cubicTo(0f, control, control, 0f, radius, 0f)
    close()
}

/** 连续圆角半径相对普通圆角的放大比例。 */
private const val SQUIRCLE_RADIUS_EXTENSION = 1.1f

/** 圆角控制点沿相邻两边相对半径的偏移比例。 */
private const val SQUIRCLE_CORNER_CONTROL = 0.357f

/**
 * 「更多」面板底色：在内容背后填充与 [panelReveal] 一致的连续圆角轮廓。
 *
 * 系统进程内不引入 UI 库，轮廓由 [addSquircleRect] 生成，路径按尺寸缓存后直接绘制。
 */
private fun Modifier.squircleSurface(
    color: Color,
    cornerRadius: Dp,
): Modifier =
    drawWithCache {
        val background = Path()
        background.addSquircleRect(size.width, size.height, cornerRadius.toPx())
        onDrawBehind { drawPath(background, color) }
    }

/**
 * 选中流光的外发光：以图标为圆心的径向渐变，亮度随选中进度淡入。
 *
 * @param ringProgress 这一格的选中进度（0..1）。
 * @param contentAlpha 整格内容的不透明度。
 */
internal fun DrawScope.drawShimmerGlow(
    frame: RadialShimmerFrame,
    centerX: Float,
    centerY: Float,
    ringProgress: Float,
    contentAlpha: Float,
) {
    drawCircle(
        brush =
            Brush.radialGradient(
                colors = listOf(Color.White.copy(alpha = frame.glowAlpha), Color.Transparent),
                center = Offset(centerX, centerY),
                radius = frame.glowRadius,
            ),
        radius = frame.glowRadius,
        center = Offset(centerX, centerY),
        alpha = ringProgress * contentAlpha,
    )
}

/**
 * 选中流光的常亮光圈、流星尾迹与星头。
 *
 * 尾迹从星头身后铺开，越靠尾部越粗、越淡；星头是一颗柔和亮点加小五角星，绕着光圈运行。
 */
internal fun DrawScope.drawShimmerTrail(frame: RadialShimmerFrame, centerX: Float, centerY: Float) {
    val arcTopLeft = Offset(centerX - frame.arcRadius, centerY - frame.arcRadius)
    val arcSize = Size(frame.arcRadius * 2f, frame.arcRadius * 2f)
    drawArc(
        color = Color.White,
        startAngle = 0f,
        sweepAngle = FULL_TURN_DEGREES,
        useCenter = false,
        topLeft = arcTopLeft,
        size = arcSize,
        alpha = frame.ringAlpha,
        style = Stroke(width = frame.ringStrokeWidth),
    )
    for (step in 0 until RadialMeteorTail.SEGMENTS) {
        val alpha = RadialMeteorTail.alpha(frame.arcAlpha, step)
        if (RadialMeteorTail.isHidden(alpha)) continue
        drawArc(
            color = Color.White,
            startAngle = RadialMeteorTail.startAngle(frame.headAngleDegrees, step),
            sweepAngle = RadialMeteorTail.sweepAngle(step),
            useCenter = false,
            topLeft = arcTopLeft,
            size = arcSize,
            alpha = alpha,
            style = Stroke(width = RadialMeteorTail.width(frame.arcWidth, step)),
        )
    }
    val head = Offset(frame.headX, frame.headY)
    drawCircle(
        brush =
            Brush.radialGradient(
                colors = listOf(Color.White.copy(alpha = frame.starGlowAlpha), Color.Transparent),
                center = head,
                radius = frame.starGlowRadius,
            ),
        radius = frame.starGlowRadius,
        center = head,
    )
    drawStar(head, frame.starRadius, frame.arcAlpha)
}

/** 五角星：外接半径为 [radius]，内接半径是它的 0.45，尖端朝上。 */
private fun DrawScope.drawStar(center: Offset, radius: Float, alpha: Float) {
    val path = Path()
    val points = 5
    for (index in 0 until points * 2) {
        val r = if (index % 2 == 0) radius else radius * 0.45f
        val angle = Math.toRadians(-90.0 + index * 180.0 / points)
        val x = center.x + r * Math.cos(angle).toFloat()
        val y = center.y + r * Math.sin(angle).toFloat()
        if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
    }
    path.close()
    drawPath(path = path, color = Color.White, alpha = alpha)
}

private const val FULL_TURN_DEGREES = 360f

/**
 * 更多面板的一次握手会话。
 *
 * 只有拿到原生侧的清理确认才允许退回自绘面板；提交确认与取消交错时，
 * 必须保证不会出现第二个面板（[phase] 一旦 Finished 就拒绝一切消息）。
 */
internal class MorePanelSession(
    val id: String,
    var deadline: Long,
) {
    enum class Phase {
        Preparing,
        Opening,
        Confirming,
        Cancelling,
        Finished,
    }

    enum class Effect {
        None,
        Open,
        Confirm,
        Cancel,
        Fallback,
        Shown,
        Abandon,
    }

    var phase: Phase = Phase.Preparing
        private set

    private var fallbackPossible = true

    /** 原生侧已就绪：换成打开态，并把预算换成打开预算。 */
    fun ready(requestId: String, now: Long, openingDeadline: Long): Effect =
        when {
            !atPhase(requestId, Phase.Preparing) -> Effect.None
            now >= deadline -> seal(Effect.Fallback)
            else -> beginOpening(openingDeadline)
        }

    /** 原生面板已经可见：进入待提交态；迟迟不出现就按取消处理。 */
    fun shown(requestId: String, now: Long): Effect =
        when {
            !atPhase(requestId, Phase.Opening) -> Effect.None
            now >= deadline -> cancel(allowFallback = true)
            else -> {
                phase = Phase.Confirming
                Effect.Confirm
            }
        }

    /** 原生侧确认交接：面板归原生进程，本端不再持有。 */
    fun committed(requestId: String): Effect =
        when {
            !mine(requestId) -> Effect.None
            phase != Phase.Confirming && phase != Phase.Cancelling -> Effect.None
            else -> seal(Effect.Shown)
        }

    /** 原生侧已清理：按清理前是否仍允许回退决定结局。 */
    fun cleaned(requestId: String): Effect =
        if (liveOwner(requestId)) seal(fallbackOutcome()) else Effect.None

    /** 环境变化直接放弃，不回退自绘面板。 */
    fun abort(requestId: String): Effect =
        if (liveOwner(requestId)) seal(Effect.Abandon) else Effect.None

    fun cancel(allowFallback: Boolean): Effect {
        if (phase == Phase.Finished) return Effect.None
        // 清理途中收到的新请求只改回退资格，不重复发 Cancel。
        fallbackPossible = fallbackPossible && allowFallback
        return when (phase) {
            // 面板还没真正打开，清理确认等价于取消完成。
            Phase.Preparing -> cleaned(id)
            Phase.Cancelling -> Effect.None
            else -> {
                phase = Phase.Cancelling
                Effect.Cancel
            }
        }
    }

    fun timeout(): Effect {
        if (phase != Phase.Cancelling) return cancel(allowFallback = true)
        return abort(id)
    }

    private fun mine(requestId: String): Boolean = requestId == id

    private fun atPhase(requestId: String, expected: Phase): Boolean =
        mine(requestId) && phase == expected

    private fun liveOwner(requestId: String): Boolean =
        mine(requestId) && phase != Phase.Finished

    private fun fallbackOutcome(): Effect =
        if (fallbackPossible) Effect.Fallback else Effect.Abandon

    private fun beginOpening(nextDeadline: Long): Effect {
        deadline = nextDeadline
        phase = Phase.Opening
        return Effect.Open
    }

    private fun seal(outcome: Effect): Effect {
        phase = Phase.Finished
        return outcome
    }
}

/**
 * 全部面板里的一次选择只允许执行一次。
 *
 * 取屏类工具必须等面板彻底不可见后才能动手；用户中途取消的，迟到的动作一律不执行。
 * 用一个显式状态机表达，避免「已选中 / 已取消 / 等隐藏」三个布尔互相打架。
 */
internal class AllAppsActionHandoff {
    enum class Action { Ignore, ExecuteNow, ExecuteWhenHidden }

    private enum class State { Idle, WaitingToHide, Done, Cancelled }

    private var state = State.Idle

    fun select(tool: Boolean): Action {
        // 只有 Idle 能发起选择：等待隐藏、已执行、已取消都视为重复消息。
        if (state != State.Idle) return Action.Ignore
        state = if (tool) State.WaitingToHide else State.Done
        return if (tool) Action.ExecuteWhenHidden else Action.ExecuteNow
    }

    fun hidden(): Boolean {
        if (state != State.WaitingToHide) return false
        state = State.Done
        return true
    }

    fun cancel() {
        state = State.Cancelled
    }
}

/** 全部应用面板的摆放：横向贴着触发侧，纵向按机型姿态（竖屏/大竖屏/横屏/半折叠）给不同锚点。 */
internal object AllAppsPanelGeometry {
    enum class Mode { Portrait, LargePortrait, Landscape, Tabletop }
    data class Bounds(val left: Int, val top: Int, val width: Int, val height: Int)

    data class Dimensions(
        val maxWidth: Int,
        val maxHeight: Int,
        val portraitHeight: Int,
        val minMargin: Int,
        val maxMargin: Int,
        val gap: Int,
        /**
         * 宿主没有 all_app_panel_height_small_portrait（ColorOS 15）时，竖屏高度按
         * min(maxHeight, 屏幕高度 * ratio) 计算；宿主直接给出 portraitHeight 时为 null。
         */
        val portraitHeightRatio: Float? = null,
    )

    /**
     * 宿主「全部」视图自身就是一个全屏覆盖容器时（ColorOS 15 的 AllAppPanelView），
     * 它会在内部按全屏坐标摆放真正的卡片子视图。这里记录测量得到的内层卡片矩形，
     * 用来让模块卡片与内层卡片逐像素对齐，而不是把全屏容器直接塞进卡片。
     */
    data class HostPanel(
        val hostWidth: Int,
        val hostHeight: Int,
        val offsetLeft: Int,
        val offsetTop: Int,
        val panelWidth: Int,
        val panelHeight: Int,
        val panelTop: Int,
    )

    fun calculate(
        width: Int,
        height: Int,
        dimensions: Dimensions,
        mode: Mode,
        leftSide: Boolean,
        insetLeft: Int = 0,
        insetTop: Int = 0,
        insetRight: Int = 0,
        insetBottom: Int = 0,
    ): Bounds {
        val usableWidth = atLeastOne(width - insetLeft - insetRight)
        val usableHeight = atLeastOne(height - insetTop - insetBottom)
        val panelWidth = atLeastOne(minOf(usableWidth, dimensions.maxWidth, width - 2 * dimensions.minMargin))
        val anchorTop = anchorTop(dimensions, mode, height)
        val anchoredHeight = anchoredHeight(dimensions, mode, height)
        val top = anchorTop.coerceIn(insetTop, maxOf(insetTop, height - insetBottom - 1))
        // 先用「屏幕剩余高度」和「安全区可用高度」双重收口，再兜底到 1，避免负值传到窗口层。
        val panelHeight = atLeastOne(
            minOf(anchoredHeight, usableHeight, height - insetBottom - top),
        )
        val desiredLeft = if (leftSide) dimensions.gap else width - dimensions.gap - panelWidth
        val left = desiredLeft.coerceIn(insetLeft, maxOf(insetLeft, width - insetRight - panelWidth))
        return Bounds(left, top, panelWidth, panelHeight)
    }

    /**
     * 全屏覆盖容器（ColorOS 15）的卡片摆放：尺寸必须与宿主内层卡片完全一致，
     * 否则嵌套的全屏容器会按自己的全屏坐标绘制，造成偏移/裁切；位置沿用模块的
     * 触发侧与安全区约束，纵向用宿主算出的 panelTop（已在屏幕内垂直居中）。
     */
    fun placeHostPanel(
        host: HostPanel,
        screenWidth: Int,
        screenHeight: Int,
        gap: Int,
        leftSide: Boolean,
        insetLeft: Int = 0,
        insetTop: Int = 0,
        insetRight: Int = 0,
        insetBottom: Int = 0,
    ): Bounds {
        val width = atLeastOne(host.panelWidth)
        val height = atLeastOne(host.panelHeight)
        val maxLeft = maxOf(0, screenWidth - width)
        val minLeft = minOf(maxOf(0, insetLeft), maxLeft)
        val safeMaxLeft = maxOf(0, screenWidth - maxOf(0, insetRight) - width)
        val upperLeft = if (safeMaxLeft >= minLeft) safeMaxLeft else maxLeft
        val desiredLeft = if (leftSide) gap else screenWidth - gap - width
        val left = desiredLeft.coerceIn(minLeft, maxOf(minLeft, minOf(maxLeft, upperLeft)))
        val maxTop = maxOf(0, screenHeight - maxOf(0, insetBottom) - height)
        val minTop = minOf(maxOf(0, insetTop), maxTop)
        val desiredTop = if (host.panelTop < 0) 0 else host.panelTop
        val top = desiredTop.coerceIn(minTop, maxTop)
        return Bounds(left, top, width, height)
    }

    private fun anchorTop(dimensions: Dimensions, mode: Mode, height: Int): Int {
        val raw = when (mode) {
            Mode.Portrait -> (height - portraitHeight(dimensions, height)) / 2
            Mode.LargePortrait -> dimensions.maxMargin
            Mode.Landscape -> dimensions.minMargin
            Mode.Tabletop -> height / 2 + dimensions.minMargin
        }
        return if (raw < 0) 0 else raw
    }

    private fun anchoredHeight(dimensions: Dimensions, mode: Mode, height: Int): Int =
        when (mode) {
            Mode.Portrait -> portraitHeight(dimensions, height)
            Mode.LargePortrait -> minOf(dimensions.maxHeight, height - 2 * dimensions.maxMargin)
            else -> height - anchorTop(dimensions, mode, height) - dimensions.minMargin
        }

    private fun portraitHeight(dimensions: Dimensions, height: Int): Int {
        val ratio = dimensions.portraitHeightRatio
        val desired = if (ratio != null && ratio.isFinite() && ratio > 0f) {
            minOf(dimensions.maxHeight, (height * ratio).toInt())
        } else {
            minOf(dimensions.maxHeight, dimensions.portraitHeight)
        }
        return atLeastOne(desired)
    }

    private fun atLeastOne(value: Int): Int = if (value > 0) value else 1
}

/**
 * 只用来"接住"触摸的透明窗口。
 *
 * 主窗口 [CornerRadialOverlayView] 现在是 FLAG_NOT_TOUCHABLE，只负责画；点选必须有人接，
 * 于是单独开这一个窗口：**覆盖整屏，只让出底部手势条**。菜单激活后整屏都属于模块——
 * 落在菜单上选格，落在菜单之外关闭菜单，都不会再穿透到下层应用。
 *
 * 不用 touchableRegion 裁主窗口的原因：两个成员都是 @hide，反射赋值不生效
 * （final 字段 + 系统侧不重算），所以直接用窗口尺寸来表达可触摸范围。
 *
 * 这个 View 不绘制任何东西，只把触摸坐标转成屏幕坐标回调出去。
 */
@SuppressLint("ViewConstructor")
internal class CornerTouchRegionView(
    context: Context,
    private val onTouch: (event: MotionEvent, screenOffsetY: Int) -> Unit,
    /** 收到返回键：返回 true 表示已经处理（宿主收起菜单）。 */
    private val onBackPressed: () -> Boolean = { false },
) : View(context) {
    var screenOffsetY: Int = 0

    override fun onTouchEvent(event: MotionEvent): Boolean {
        onTouch(event, screenOffsetY)
        return true
    }

    /**
     * 返回键：只有「保持挂起」时这个窗口才是可聚焦的，键盘事件也只在这种状态下才会送到这里。
     *
     * ACTION_DOWN 先吞掉，抬手时再真正处理一次，避免一次按键触发两次收起；
     * 与「更多」面板（[io.github.hoerire.free.platform.coloros.ColorOsAllAppsWindow]）同一套写法。
     */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode != KeyEvent.KEYCODE_BACK) return super.dispatchKeyEvent(event)
        if (event.action == KeyEvent.ACTION_UP) return onBackPressed()
        return true
    }

    companion object {
        /** 菜单整体落在屏幕下方这一块之内；只用于几何计算，与触摸窗口大小无关。 */
        const val HEIGHT_FRACTION = 0.5f

        /**
         * 创建这个触摸窗口的布局参数：从屏幕顶部一直到手势条上沿。
         *
         * 菜单一旦激活就等于进入模态：屏幕上的触摸先由模块接住，
         *   - 落在菜单上 → 选格；
         *   - 落在菜单之外 → 关闭菜单（见 [ColorOsFreeformGestureSession.handleTouchRegionEvent]），
         *     **不再落到下层应用**（只盖下半屏时，点上半屏会把点击/tap 送给应用）。
         * 底部手势条仍然让给系统，从底部上滑回桌面/进多任务照常可用。
         */
        fun layoutParams(
            context: Context,
            type: Int,
            gestureInsetPx: Int,
            focusable: Boolean = false,
        ): WindowManager.LayoutParams {
            val metrics = context.resources.displayMetrics
            val height = (metrics.heightPixels - gestureInsetPx).coerceAtLeast(1)
            // 可聚焦的窗口才收得到按键：保持挂起时返回键必须能把菜单收起，
            // 手势进行中则保持不可聚焦——那时手指还按着，抢焦点会打断正在用的输入法。
            val focusFlags =
                if (focusable) 0 else WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            return WindowManager.LayoutParams(
                metrics.widthPixels,
                height,
                type,
                focusFlags or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSPARENT,
            ).apply {
                gravity = Gravity.TOP
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                setFitInsetsTypes(0)
                title = "FreeCornerTouch"
            }
        }
    }
}
