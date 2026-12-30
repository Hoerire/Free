package io.github.hoerire.free.window.radial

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
import io.github.hoerire.free.platform.coloros.sidebar.RadialEntry
import io.github.hoerire.free.theme.AppEntryIconShape
import io.github.hoerire.free.theme.FreeGlass
import io.github.hoerire.free.theme.FreeText
import io.github.hoerire.free.theme.LocalMorePanelColors
import kotlin.math.roundToInt
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import io.github.hoerire.free.logic.radial.RadialMeteorTail
import io.github.hoerire.free.logic.radial.RadialShimmerFrame
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import kotlin.math.PI
import kotlin.math.exp
import android.animation.ValueAnimator
import android.app.ActivityManager
import android.content.res.Configuration
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.WindowInsets
import androidx.compose.ui.platform.AbstractComposeView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.config.RadialShimmer
import io.github.hoerire.free.gesture.CornerSide
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.logic.radial.RadialExitMode
import io.github.hoerire.free.logic.radial.RadialHitRules
import io.github.hoerire.free.logic.radial.RadialReleaseTarget
import io.github.hoerire.free.platform.coloros.sidebar.AppCatalogSnapshot
import io.github.hoerire.free.theme.CornerOverlayTheme
import androidx.lifecycle.LifecycleRegistry
import androidx.savedstate.SavedStateRegistryController
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.suspendCancellableCoroutine
import android.view.RoundedCorner
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import io.github.hoerire.free.gesture.RadialGeometry
import io.github.hoerire.free.gesture.RadialLayout
import io.github.hoerire.free.log.VerboseLog
import io.github.hoerire.free.logic.radial.RadialEntryTiming
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import io.github.hoerire.free.gesture.GesturePoint
import io.github.hoerire.free.logic.radial.RadialBackdropCurve
import io.github.hoerire.free.logic.radial.RadialExitPolicy
import io.github.hoerire.free.logic.radial.RadialMorePlateScale
import io.github.hoerire.free.logic.radial.RadialSelectionTracker
import android.util.DisplayMetrics
import io.github.hoerire.free.logic.radial.RadialSlots
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.graphics.PathEffect
import io.github.hoerire.free.theme.LocalRadialItemColors
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.unit.IntSize
import io.github.hoerire.free.logic.radial.RadialItemPlacement
import io.github.hoerire.free.logic.radial.RadialItemPose
import io.github.hoerire.free.logic.radial.RadialShimmerGeometry
import io.github.hoerire.free.theme.RadialItemColors
import kotlin.math.sin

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
     * 与「更多」面板（[io.github.hoerire.free.platform.coloros.allapps.ColorOsAllAppsWindow]）同一套写法。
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

internal data class OverlaySafeInsets(
    val left: Float = 0f,
    val top: Float = 0f,
    val right: Float = 0f,
    val bottom: Float = 0f,
)

internal data class OverlayBounds(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    val width: Float
        get() = right - left

    val height: Float
        get() = bottom - top
}

internal data class RadialVisualMetrics(
    val radius: Float,
    val plateDiameter: Float,
    val iconDiameter: Float,
    val selectionEnterRadius: Float,
    val selectionKeepRadius: Float,
    val itemPadding: Float,
    val pixelsPerBaseDp: Float,
)

internal data class PanelVisualMetrics(
    val bounds: OverlayBounds,
    val columns: Int,
    val cellHeight: Float,
    val iconDiameter: Float,
    val labelTextSize: Float,
    val labelTopOffset: Float,
    val contentHorizontalPadding: Float,
    val horizontalTextPadding: Float,
    val topPadding: Float,
    val cornerRadius: Float,
    val maxScroll: Float,
)

internal data class AdaptiveOverlayMetrics(
    val radial: RadialVisualMetrics,
    val panel: PanelVisualMetrics,
)

/**
 * 一次布局要同时喂饱两套完全不同的尺寸规则：
 * 扇形按屏幕比例缩放，面板则跟随系统图标尺度和文字的排版预算。
 * 两者只共享「短边」与底角锚点，所以这里把计算拆成扇、板和公共预算三段。
 */
internal object AdaptiveOverlayGeometry {
    fun calculate(
        width: Float,
        height: Float,
        safeInsets: OverlaySafeInsets,
        systemIconSize: Float,
        density: Float,
        radialItemCount: Int,
        radialHitRangeDp: Float? = null,
        radialIconSizeDp: Float? = null,
        radialRadiusPercent: Int? = null,
        radialInsets: OverlaySafeInsets = safeInsets,
        fontScale: Float,
        panelItemCount: Int,
        anchorOnLeft: Boolean,
    ): AdaptiveOverlayMetrics {
        require(width > 0f && height > 0f)

        val content = contentBox(width, height, safeInsets)
        val shortEdge = min(width, height)
        val plate = plateDiameter(shortEdge, systemIconSize)
        val referenceRadius = panelReferenceRadius(shortEdge, content.height, plate)
        val iconDp = radialIconSizeDp ?: RadialIconGeometry.BASE_ICON_DIAMETER_DP
        val radial =
            RadialIconGeometry.fit(
                width = width,
                height = height,
                density = density,
                safeInsets = radialInsets,
                itemCount = radialItemCount,
                hitRadiusDp = radialHitRangeDp,
                iconSizeDp = iconDp,
                radiusPercent = (radialRadiusPercent ?: 100).toFloat(),
            )
        return AdaptiveOverlayMetrics(
            radial = radial,
            panel =
                panelMetrics(
                    windowWidth = width,
                    windowHeight = height,
                    insets = safeInsets,
                    content = content,
                    plate = plate,
                    referenceRadius = referenceRadius,
                    iconSizeDp = iconDp,
                    fontScale = fontScale,
                    itemCount = panelItemCount,
                    anchorOnLeft = anchorOnLeft,
                ),
        )
    }

    /** 扣掉安全区后的可用区域；窗口比安全区还小时仍留 1px，避免后续预算除出 0。 */
    private data class ContentBox(val width: Float, val height: Float)

    private fun contentBox(width: Float, height: Float, insets: OverlaySafeInsets): ContentBox =
        ContentBox(
            width = max(width - insets.left - insets.right, 1f),
            height = max(height - insets.top - insets.bottom, 1f),
        )

    /** 底角圆的直径：先取系统图标，再夹到短边的一个很窄的区间里，保证大屏上不会夸张。 */
    private fun plateDiameter(shortEdge: Float, systemIconSize: Float): Float {
        val seed = systemIconSize.takeIf { it > 0f } ?: (shortEdge * FALLBACK_ICON_RATIO)
        return (seed * PLATE_TO_ICON_RATIO)
            .coerceIn(shortEdge * PLATE_MIN_SHORT_RATIO, shortEdge * PLATE_MAX_SHORT_RATIO)
    }

    /** 面板宽高的参考半径；至少离底角圆留出「一屏能放下」的距离。 */
    private fun panelReferenceRadius(shortEdge: Float, safeHeight: Float, plate: Float): Float {
        val byWidth = shortEdge * REFERENCE_WIDTH_RATIO
        val byHeight = safeHeight * REFERENCE_HEIGHT_RATIO
        return max(min(byWidth, byHeight), plate * MIN_PLATE_DISTANCE)
    }

    private fun panelMetrics(
        windowWidth: Float,
        windowHeight: Float,
        insets: OverlaySafeInsets,
        content: ContentBox,
        plate: Float,
        referenceRadius: Float,
        iconSizeDp: Float,
        fontScale: Float,
        itemCount: Int,
        anchorOnLeft: Boolean,
    ): PanelVisualMetrics {
        val margin = plate * OUTER_MARGIN_RATIO
        val requestedPadding = plate * CONTENT_PADDING_RATIO
        val labelSize = plate * LABEL_RATIO * fontScale.coerceAtLeast(0.1f)
        val textPadding = labelSize * LABEL_SIDE_PADDING_RATIO
        // 面板图标跟随「图标大小」同比缩放：扇内扇外共用一套尺寸，避免两处图标对不上。
        val iconScale = (iconSizeDp / RadialIconGeometry.BASE_ICON_DIAMETER_DP).coerceIn(0.7f, 1.4f)
        val iconDiameter = plate * PANEL_ICON_RATIO * iconScale
        val cellWidth = max(iconDiameter * ICON_CELL_RATIO, labelSize * LABEL_CELL_RATIO)

        // 宽度预算：屏宽与参考半径谁更紧就用谁，但不能窄到连一格都放不下。
        val availableWidth = max(content.width - margin * 2f, 1f)
        val widthBudget = min(availableWidth, max(cellWidth, referenceRadius * PANEL_WIDTH_RATIO))
        val contentPadding = min(requestedPadding, widthBudget * MAX_CONTENT_PADDING_RATIO)
        val fittingColumns =
            floor((widthBudget - contentPadding * 2f) / cellWidth).toInt().coerceAtLeast(1)
        val columns = min(itemCount.coerceAtLeast(1), fittingColumns)
        // 条目装得下一行时按自然宽度收边，装不下时铺满预算宽度。
        val naturalWidth = cellWidth * columns + contentPadding * 2f
        val panelWidth = if (itemCount > columns) widthBudget else min(widthBudget, naturalWidth)

        val labelGap = labelSize * LABEL_GAP_RATIO
        val labelLine = labelSize * LABEL_LINE_HEIGHT_RATIO
        val rowHeight = max(iconDiameter * ICON_ROW_RATIO, iconDiameter + labelLine + labelGap)
        val verticalPadding = rowHeight * VERTICAL_PADDING_RATIO
        val rows = ceil(itemCount / columns.toFloat()).toInt().coerceAtLeast(1)
        val naturalHeight = rows * rowHeight + verticalPadding * 2f
        val availableHeight = max(content.height - margin * 2f, 1f)
        // 高度预算至少保证一整行可见，剩余部分才交给参考半径。
        val minimumHeight = min(availableHeight, rowHeight + verticalPadding * 2f)
        val heightBudget =
            max(minimumHeight, min(availableHeight, referenceRadius * PANEL_HEIGHT_RATIO))
        val panelHeight = min(naturalHeight, heightBudget)

        val left =
            if (anchorOnLeft) {
                insets.left + margin
            } else {
                windowWidth - insets.right - margin - panelWidth
            }
        val bottom = windowHeight - insets.bottom - margin
        val box = OverlayBounds(left, bottom - panelHeight, left + panelWidth, bottom)
        val corner = min(plate * CORNER_RATIO, min(panelWidth, panelHeight) / 2f)
        return PanelVisualMetrics(
            bounds = box,
            columns = columns,
            cellHeight = rowHeight,
            iconDiameter = iconDiameter,
            labelTextSize = labelSize,
            labelTopOffset = iconDiameter / 2f + labelGap,
            contentHorizontalPadding = contentPadding,
            horizontalTextPadding = textPadding,
            topPadding = verticalPadding,
            cornerRadius = corner,
            maxScroll = (naturalHeight - panelHeight).coerceAtLeast(0f),
        )
    }

    private const val FALLBACK_ICON_RATIO = 0.13f
    private const val PLATE_TO_ICON_RATIO = 0.66f
    private const val PLATE_MIN_SHORT_RATIO = 0.07f
    private const val PLATE_MAX_SHORT_RATIO = 0.10f
    private const val REFERENCE_WIDTH_RATIO = 0.60f
    private const val REFERENCE_HEIGHT_RATIO = 0.34f
    private const val MIN_PLATE_DISTANCE = 4.8f
    private const val OUTER_MARGIN_RATIO = 0.55f
    private const val CONTENT_PADDING_RATIO = 0.40f
    private const val MAX_CONTENT_PADDING_RATIO = 0.16f
    private const val LABEL_RATIO = 0.34f
    private const val PANEL_ICON_RATIO = 1.07f
    private const val ICON_CELL_RATIO = 1.55f
    private const val LABEL_CELL_RATIO = 5.6f
    private const val PANEL_WIDTH_RATIO = 1.75f
    private const val LABEL_SIDE_PADDING_RATIO = 0.20f
    private const val LABEL_GAP_RATIO = 0.42f
    private const val LABEL_LINE_HEIGHT_RATIO = 1.15f
    private const val ICON_ROW_RATIO = 1.78f
    private const val VERTICAL_PADDING_RATIO = 0.18f
    private const val PANEL_HEIGHT_RATIO = 1.82f
    private const val CORNER_RATIO = 0.80f
}

/**
 * 图标位图处理。
 *
 * 只保留两件事：把位图「压成圆」，以及量出**可见内容**占外框多大一块。
 * 绘制期用 clipPath 或 PorterDuff 蒙版都不稳定（满底位图不裁、硬件位图会吞掉
 * Xfermode），因此在生成目录时直接把像素做成圆，绘制层只负责缩放绘制。
 */
internal object IconContentMetrics {
    /**
     * 判定「这里有内容」的 alpha 下限。
     *
     * 压得太低会把图标四周的柔和投影也算成内容，量出来永远是满框；
     * 32/255（约 12%）刚好把投影滤掉、留下真正看得见的图形。
     */
    private const val VISIBLE_ALPHA = 32

    /** 内容占比的下限：再小就不是"图标偏小"而是图本身有问题，别把圆盘缩成一个点。 */
    private const val MIN_RATIO = 0.2f

    /** 裁圆结果缓存：同一位图只裁一次，避免每次呼出菜单都重做合成。 */
    private val circleCache = java.util.WeakHashMap<Bitmap, Bitmap>()

    /** 内容占比缓存：目录重建时会重复问同一批位图。 */
    private val ratioCache = java.util.WeakHashMap<Bitmap, Float>()

    /**
     * 把图标压成圆。
     *
     * 关键是**先取内容再裁圆**，不能只做圆形裁剪：主题图标常常是"带透明内边距的圆角方块"，
     * 图形比裁剪圈小一圈，只裁圆的话图形原样留着，看上去还是方的（第三主题下即如此）。
     * 这里先把有像素的那块裁成正方形、铺满整张，再裁圆——圆角方块的四个角正好被切掉，
     * 得到的是真正的圆形图标；系统那种满幅图标则与原图完全一致（内容本来就占满外框）。
     */
    fun circular(bitmap: Bitmap): Bitmap {
        if (bitmap.width <= 0 || bitmap.height <= 0) return bitmap
        circleCache[bitmap]?.let { return it }
        val size = maxOf(bitmap.width, bitmap.height)
        val output = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val content = contentRectOf(bitmap)
        // 取内容里最大的居中正方形，保住长宽比不被拉变形；正方形铺满整张后多余部分由圆裁掉。
        val side = maxOf(1f, minOf(content.width(), content.height()))
        val source =
            RectF(
                content.centerX() - side / 2f,
                content.centerY() - side / 2f,
                content.centerX() + side / 2f,
                content.centerY() + side / 2f,
            )
        val shader =
            BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                setLocalMatrix(
                    Matrix().apply {
                        setRectToRect(
                            source,
                            RectF(0f, 0f, size.toFloat(), size.toFloat()),
                            Matrix.ScaleToFit.FILL,
                        )
                    },
                )
            }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            this.shader = shader
        }
        Canvas(output).drawCircle(size / 2f, size / 2f, size / 2f, paint)
        circleCache[bitmap] = output
        return output
    }

    /** 可见内容的包围盒（像素坐标）；整张全透明时回落到整张位图。 */
    fun contentRectOf(bitmap: Bitmap): RectF {
        if (bitmap.width <= 0 || bitmap.height <= 0) return RectF()
        val bounds = boundsOf(bitmap.width, bitmap.height, pixelsOf(bitmap))
        return if (bounds == null) {
            RectF(0f, 0f, bitmap.width.toFloat(), bitmap.height.toFloat())
        } else {
            RectF(
                bounds[0].toFloat(),
                bounds[1].toFloat(),
                bounds[2] + 1f,
                bounds[3] + 1f,
            )
        }
    }

    private fun pixelsOf(bitmap: Bitmap): IntArray {
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        return pixels
    }

    /**
     * 可见内容直径占外框的比例（0.2..1）。
     *
     * 「更多」圆盘没有自己的图标可量，只能跟着同圈图标的可见大小走；这里给出量化的依据。
     */
    fun contentDiameterRatio(bitmap: Bitmap): Float {
        if (bitmap.width <= 0 || bitmap.height <= 0) return 1f
        ratioCache[bitmap]?.let { return it }
        val ratio = contentRatioOf(bitmap.width, bitmap.height, pixelsOf(bitmap))
        ratioCache[bitmap] = ratio
        return ratio
    }

    /** [contentDiameterRatio] 的纯计算版本：给一组 ARGB 像素求内容边长占比，便于单测。 */
    fun contentRatioOf(width: Int, height: Int, argb: IntArray): Float {
        require(width > 0 && height > 0) { "bitmap must not be empty" }
        require(argb.size >= width * height) { "pixel buffer is smaller than the bitmap" }
        // 整张全透明：没有内容可量，按满幅处理，别让圆盘凭空缩一圈。
        val bounds = boundsOf(width, height, argb) ?: return 1f
        val content = maxOf(bounds[2] - bounds[0] + 1, bounds[3] - bounds[1] + 1).toFloat()
        return (content / maxOf(width, height)).coerceIn(MIN_RATIO, 1f)
    }

    /** 返回 `[minX, minY, maxX, maxY]`；没有任何可见像素时返回 null。 */
    private fun boundsOf(width: Int, height: Int, argb: IntArray): IntArray? {
        var minX = width
        var maxX = -1
        var minY = height
        var maxY = -1
        for (y in 0 until height) {
            val row = y * width
            for (x in 0 until width) {
                if (argb[row + x] ushr 24 <= VISIBLE_ALPHA) continue
                if (x < minX) minX = x
                if (x > maxX) maxX = x
                if (y < minY) minY = y
                if (y > maxY) maxY = y
            }
        }
        return if (maxX < minX || maxY < minY) null else intArrayOf(minX, minY, maxX, maxY)
    }
}

internal data class RadialEntryVisuals(
    val contentAlpha: Float,
    val radialProgress: Float,
    /** 水平向内过冲距离的倍数；可以为负。 */
    val horizontalOvershoot: Float,
    val rotationDegrees: Float,
    val iconScale: Float,
)

/** 菜单进场：半径从角落铺开到满值，图标一路放大并轻微回弹。 */
internal object RadialEntryMotion {
    // 进场时长不在这里：它由设置项「展开时长」决定（ModulePreferences.DEFAULT_RADIAL_EXPAND_DURATION_MS
    // 是默认值），浮层按「抬手时刻 + 该时长」倒推首帧起点，见 logic/RadialEntryTiming。
    const val SELECTION_DURATION_MILLIS = 200L
    const val HORIZONTAL_OVERSHOOT_DP = 6f

    /** 淡入曲线：Material 3 emphasized decelerate。 */
    private val fade =
        CubicMotionCurve(
            SystemMotion.EMPHASIZED_DECELERATE_X1,
            SystemMotion.EMPHASIZED_DECELERATE_Y1,
            SystemMotion.EMPHASIZED_DECELERATE_X2,
            SystemMotion.EMPHASIZED_DECELERATE_Y2,
        )

    /**
     * 缩放回弹曲线：中间控制点 1.32，采样值轻微超过 1 再回落。
     *
     * CubicMotionCurve 只钳制输入，输出允许越界，这才有"冲过头再收回来"的手感。
     */
    private val springEase = CubicMotionCurve(0.25f, 1.32f, 0.5f, 1f)

    /**
     * 展开曲线：像一根被拉开的软带 —— 起步轻、中段加速、越过终点后回弹收敛。
     *
     * 旧曲线（0.2/0/0/1）把大部分半径压在开头 40%：八个图标从底角同一点出发、
     * 在极短时间里散开，观感是"弹射 + 一串虚影"。现在起点更柔和，
     * 末段 y 越过 1（约 7%）再落回 1，展开完成时有一次明显的软回弹。
     */
    private val expandEase = CubicMotionCurve(0.30f, 0.05f, 0.62f, 1.40f)

    /**
     * 选中曲线：两端都缓（0.32, 0 → 0.22, 1）。
     *
     * 依据：起步段过陡（如 0.2/0/0/1）时，图标在头两帧就完成大半放大，
     * 读起来是「突然变大」而不是「放大」。
     */
    private val selection = CubicMotionCurve(0.32f, 0f, 0.22f, 1f)

    fun sample(linearProgress: Float): RadialEntryVisuals {
        val progress = linearProgress.coerceIn(0f, 1f)
        val spring = springEase.sample(progress)
        // 透明度提前到位：飞行途中图标必须是实心的，半透明叠加高速位移将产生残影。
        val alphaRamp = fade.sample((progress * 1.6f).coerceIn(0f, 1f))
        return RadialEntryVisuals(
            contentAlpha = alphaRamp,
            // 半径从 0 长到 100%：图标从角落飞出来，而不是直接出现在终点。
            radialProgress = expandEase.sample(progress),
            horizontalOvershoot = 0f,
            rotationDegrees = 0f,
            // 起步 0.9：图标几乎原大飞行，放大只发生在末端回弹那一小段。
            iconScale = 0.9f + 0.1f * spring,
        )
    }

    /**
     * 选中进度：同时驱动光圈粗细、外发光、图标放大与新增的投影/细边高光，
     * 全部按同一条曲线，避免几种效果各走各的节奏。
     */
    fun selectionProgress(linearProgress: Float): Float = selection.sample(linearProgress)
}

/** 时间三次曲线的求值器：输入钳在 0..1，输出按设计允许越过 1。 */
internal class CubicMotionCurve(
    private val firstControlX: Float,
    private val firstControlY: Float,
    private val secondControlX: Float,
    private val secondControlY: Float,
) {
    fun sample(linearProgress: Float): Float {
        val target = linearProgress.coerceIn(0f, 1f)
        when (target) {
            0f -> return 0f
            1f -> return 1f
        }
        // 二分反解 t：x(t) 单调，20 次后的误差远小于一个像素。
        var lower = 0f
        var upper = 1f
        repeat(20) {
            val middle = (lower + upper) / 2f
            lower = if (xAt(middle) < target) middle else lower
            upper = if (xAt(middle) < target) upper else middle
        }
        val solved = (lower + upper) / 2f
        return yAt(solved)
    }

    private fun xAt(t: Float): Float = cubic(t, firstControlX, secondControlX)

    private fun yAt(t: Float): Float = cubic(t, firstControlY, secondControlY)

    private fun cubic(t: Float, c1: Float, c2: Float): Float {
        val u = 1f - t
        return t * t * t + 3f * u * t * t * c2 + 3f * u * u * t * c1
    }
}

internal data class RadialExitVisuals(
    val contentAlpha: Float,
    val scrimAlpha: Float,
    val contentScale: Float,
)

/**
 * 菜单退场：条目留在原地不动，内容与遮罩按各自的时间线淡出。
 *
 * 时长不归这里管（取消与选中收起共用「收回时长」设置），本对象只回答
 * 「进度走到某一点时，每一层画成什么样」。
 */
internal object RadialExitMotion {
    private const val CONTENT_WINDOW = 0.72f
    private const val CONTENT_SCALE_FLOOR = 0.94f

    fun sample(linearProgress: Float): RadialExitVisuals {
        val progress = linearProgress.coerceIn(0f, 1f)
        val content = ease(progress / CONTENT_WINDOW)
        return RadialExitVisuals(
            contentAlpha = 1f - content,
            scrimAlpha = 1f - ease(progress),
            contentScale = CONTENT_SCALE_FLOOR + (1f - CONTENT_SCALE_FLOOR) * (1f - content),
        )
    }

    /** 内容比遮罩早收尾，所以缩放的起点只按内容进度算，用 S 曲线避免两端生硬。 */
    private fun ease(value: Float): Float {
        val t = value.coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }
}

internal data class RadialHandoffVisuals(
    val revealProgress: Float,
    val contentAlpha: Float,
    val contentScale: Float,
    val scrimProgress: Float,
)

/**
 * 松手到面板接管之间没有新的几何，只有「冻结」和「交接」两件事：
 * 展开进度停在抬手那一刻，淡出沿用菜单退场曲线；遮罩取冻结展开与面板展开
 * 的较大者，面板已经压暗背景时不能让遮罩退回菜单的旧浓度。
 */
internal object RadialHandoffMotion {
    const val DURATION_MILLIS = 160L

    fun sample(frozenRevealProgress: Float, handoffProgress: Float, panelProgress: Float): RadialHandoffVisuals {
        val fade = RadialExitMotion.sample(handoffProgress)
        val freeze = frozenRevealProgress.coerceIn(0f, 1f)
        val panel = panelProgress.coerceIn(0f, 1f)
        return RadialHandoffVisuals(
            revealProgress = freeze,
            contentAlpha = fade.contentAlpha,
            contentScale = fade.contentScale,
            scrimProgress = maxOf(freeze, panel),
        )
    }
}

/**
 * 面板入场：形状从触发角向外长开，内容本身不缩放。
 *
 * 只在「可见范围」上做插值，所以底部与左右锚点都能用同一套计算，
 * 偏移量由调用方给出容器尺寸后直接取差值即可。
 */
internal object PanelRevealMotion {
    /** 把尺寸从种子值插值到容器的完整值；进度越界时按两端截断。 */
    fun extent(containerExtent: Float, seedExtent: Float, progress: Float): Float {
        val room = containerExtent.coerceAtLeast(0f)
        val start = seedExtent.coerceIn(0f, room)
        return start + (room - start) * clamp(progress)
    }

    /** 左锚点贴左；右锚点则把展开后的宽度顶到容器右侧。 */
    fun horizontalOffset(containerWidth: Float, revealWidth: Float, anchorOnLeft: Boolean): Float =
        if (anchorOnLeft) 0f else gap(containerWidth, revealWidth)

    /** 面板始终贴底，上方空出来的高度就是纵向偏移。 */
    fun verticalOffset(containerHeight: Float, revealHeight: Float): Float =
        gap(containerHeight, revealHeight)

    private fun clamp(progress: Float): Float = progress.coerceIn(0f, 1f)

    private fun gap(total: Float, covered: Float): Float = (total - covered).coerceAtLeast(0f)
}

/**
 * 面板动画参数。
 *
 * 入场跟随系统启动动画：归一化时长 0.7 s（受系统"动画时长缩放"影响，由调用方的
 * elapsed/durationScale 体现），曲线用系统的 fast_out_slow_in（cubic-bezier(0.4, 0, 0.2, 1)）。
 *
 * 入场只有一组数值 a：底板与内容一起淡入（alpha 从 0 跟随 a），同时从 90% 轻微撑开到 100%。
 * 底板和内容共用透明度进度，避免背景先于内容出现；缩放范围限制为 90%–100%，避免窄条形入场。
 * 退场仍保留临界阻尼弹簧（与 ColorOS 原生面板退场一致）。
 */
internal object AllAppsPanelMotion {
    data class Frame(
        val alpha: Float,
        val scale: Float,
    )

    /** 入场归一化时长（秒）：进度 = 已过秒数 / 它。 */
    private const val ENTER_DURATION_SECONDS = 0.7f

    /** 入场结束阈值（毫秒）：必须与上面同口径，否则会在 450ms 处提前判定结束。 */
    const val ENTER_DURATION_MS = 700L

    /** 退场透明度周期（秒）。 */
    private const val EXIT_ALPHA_PERIOD = 0.3f

    /** 退场缩放周期（秒）与终点缩放比。 */
    private const val EXIT_SCALE_PERIOD = 0.4f
    private const val EXIT_SCALE_FLOOR = 0.3f
    private const val EXIT_SCALE_SPAN = 0.7f

    /** 入场缩放的起点与幅度：0.9 → 1.0。 */
    private const val ENTER_SCALE_FLOOR = 0.9f
    private const val ENTER_SCALE_SPAN = 0.1f

    /** 贝塞尔反解的迭代次数；8 次已足够让 1/256 的量化误差落入同一档。 */
    private const val BISECTION_PASSES = 8

    fun exit(seconds: Float): Frame {
        val fade = damped(seconds, EXIT_ALPHA_PERIOD)
        val shrink = EXIT_SCALE_FLOOR + EXIT_SCALE_SPAN * damped(seconds, EXIT_SCALE_PERIOD)
        return Frame(fade, shrink)
    }

    fun enter(seconds: Float): Frame {
        val progress = (seconds / ENTER_DURATION_SECONDS).coerceIn(0f, 1f)
        val weight = enterEase(progress)
        // 小幅缩放与透明度同步，避免背景在内容出现前形成窄条。
        return Frame(weight, ENTER_SCALE_FLOOR + ENTER_SCALE_SPAN * weight)
    }

    // cubic-bezier(0.4, 0, 0.2, 1) 自己算，不引 android.view.animation：
    // 那个类在单测环境里是桩，会直接抛异常，等于把这条曲线挡在测试之外。
    private fun enterEase(progress: Float): Float {
        var lower = 0f
        var upper = 1f
        var probe = progress
        repeat(BISECTION_PASSES) {
            if (axis(0.4f, 0.2f, probe) < progress) lower = probe else upper = probe
            probe = (lower + upper) / 2f
        }
        // 取上界而不是中点：中点会在曲线顶部留下 1/256 的抖动（alpha 会出现 4e-5 的倒退），
        // 上界随 progress 单调不减，完成判定不会再被判成"往回走"。
        return axis(0f, 1f, upper)
    }

    private fun axis(first: Float, second: Float, at: Float): Float {
        val rest = 1f - at
        return 3f * rest * rest * at * first +
            3f * rest * at * at * second +
            at * at * at
    }

    private fun damped(elapsed: Float, period: Float): Float {
        val time = elapsed.coerceAtLeast(0f)
        val wave = 2.0 * PI * time / period
        val envelope = (1.0 + wave) * exp(-wave)
        return envelope.toFloat().coerceIn(0f, 1f)
    }

    // 这里的阈值对齐原生实现里 alpha 的最小可见变化与对应位移。
    const val EXIT_ALPHA_THRESHOLD = 0.00390625f * 0.75f
    const val MAX_DURATION_MS = 1_000L
}

/**
 * 跟随系统动效设置。
 *
 * 系统设置里的「动画时长缩放」对所有系统动画生效，模块的菜单也应该一致：
 * - scale = 0（关闭动画）：直接跳到终态，不做任何过渡；
 * - scale > 1：按同一比例拉长，与系统窗口动画同步，不会出现"模块动画先走完、系统还在动"。
 *
 * 曲线取 Material 3 的 emphasized 系列，这也是 ColorOS 窗口动画的基准：
 * 进场用 decelerate（先快后慢，快速铺开再稳稳停住），退场用 accelerate（先蓄势再快速收回）。
 */
internal object SystemMotion {
    /** Material 3 强调型减速曲线。 */
    const val EMPHASIZED_DECELERATE_X1 = 0.05f
    const val EMPHASIZED_DECELERATE_Y1 = 0.7f
    const val EMPHASIZED_DECELERATE_X2 = 0.1f
    const val EMPHASIZED_DECELERATE_Y2 = 1f

    /** 当前系统动画时长缩放；读不到时按 1 处理。 */
    fun durationScale(): Float =
        try {
            ValueAnimator.getDurationScale()
        } catch (_: Throwable) {
            1f
        }

    /** 按系统缩放换算后的时长（毫秒）；调用方应先用 [animationsRunning] 判断是否该直接跳到终态。 */
    fun scaledMillis(baseMillis: Long, scale: Float): Int =
        (baseMillis * scale).toInt().coerceAtLeast(1)

    /** 系统是否允许播放动画：开关为关、或缩放被设为 0 时都返回 false。 */
    fun animationsRunning(scale: Float): Boolean =
        scale > 0f && runCatching { ValueAnimator.areAnimatorsEnabled() }.getOrDefault(true)
}

@SuppressLint("ViewConstructor")
/**
 * 底角手势菜单浮层的 Compose 容器（运行在 system_server）。
 *
 * 职责：承载 Compose 内容与生命周期，把宿主的调用转成会话状态（[CornerRadialOverlayState]），并协调提交与收起。
 * 组合与动画在 [CornerRadialOverlayContent]，绘制在 [CornerRadialCanvas] 与 [CornerRadialItemPainter]，
 * 更多面板在 [CornerRadialMorePanel]，布局换算在 [CornerRadialLayoutResolver]，
 * 换算结果写入会话状态在 [CornerRadialOverlayLayout]；
 * 判断在 logic/RadialHitRules、logic/RadialSelectionTracker 与 logic/RadialEntryTiming。
 *
 * 提交时机（[dismissAnimated]）：松手当帧即回调 [Listener.onEntryCommitted]，
 * 不等收回动画；浮层随后自行淡出。取屏类工具由宿主
 * [removeOverlay][io.github.hoerire.free.platform.coloros.freeform.ColorOsFreeformOverlayHost]
 * 立即移除并通过两帧等待保证屏幕干净，因此不需要在此区分目标类型。
 *
 * 格数 = 应用数 + 1，最后一格固定是「更多」入口，不参与应用列表索引。
 */
internal class CornerRadialOverlayView(
    context: Context,
    private val listener: Listener,
    private val debug: (String) -> Unit = {},
) : AbstractComposeView(context), LifecycleOwner, SavedStateRegistryOwner, CornerRadialOverlayActions {
    interface Listener {
        fun onEntryCommitted(entry: RadialEntry)

        /**
         * 取消/超时的收起动画开始。
         *
         * 窗口级效果（背景模糊）跟着浮层一起淡出要用它：模糊挂在窗口上，宿主必须在退场
         * 动画的同一段时间里把它收掉，窗口移除时就不会出现"啪"一下的突变。
         */
        fun onBackdropExitStarted()

        /**
         * 入场动画真正开始（窗口已经把第一帧画出来）。
         *
         * 窗口级效果（背景模糊渐变）必须和它同一时刻起步：窗口还没参与合成时先跑动画，
         * 用户看到的就是"浮层一下子全展开、但从头到尾没有过渡"。
         */
        fun onEntryAnimationStarted(view: CornerRadialOverlayView)

        fun onMorePanelRequested()

        fun onDismissRequested()

        fun onCleanupFailed(throwable: Throwable)
    }

    private val lifecycleHost = CornerRadialOverlayLifecycle(this, this)
    private val state = CornerRadialOverlayState(debug)
    private val backdrop = CornerRadialBackdrop()
    private val firstFrame =
        CornerRadialFirstFrameGate(
            registerFrameCommit = { viewTreeObserver.registerFrameCommitCallback(it) },
            postDelayed = { action, delayMs -> postDelayed(action, delayMs) },
            removeCallbacks = { removeCallbacks(it) },
            shownAtUptime = { state.shownAtUptime },
            windowState = { "_shown_" + isShown + "_hw_" + isHardwareAccelerated + "_winvis_" + windowVisibility },
        )
    private val layoutResolver =
        CornerRadialLayoutResolver(
            radialInsets = { CornerRadialInsets.radial(appliedWindowInsets ?: rootWindowInsets) },
            systemIconSize = { cachedSystemIconSize },
            fontScale = { resources.configuration.fontScale },
        )
    private val itemPainter = CornerRadialItemPainter()
    private var appliedWindowInsets: WindowInsets? = null
    private val timeout = Runnable(::requestDismiss)

    override val lifecycle: Lifecycle
        get() = lifecycleHost.lifecycle

    override val savedStateRegistry: SavedStateRegistry
        get() = lifecycleHost.savedStateRegistry

    init {
        lifecycleHost.attachSavedState()
        setViewTreeLifecycleOwner(this)
        setViewTreeSavedStateRegistryOwner(this)
        lifecycleHost.onCreate()
        isFocusableInTouchMode = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    }

    fun setBackdropAlpha(alpha: Float) {
        state.backdropAlphaState.value = alpha.coerceIn(0f, 1f)
    }

    fun setHideMore(value: Boolean) {
        if (state.hideMore == value) return
        state.hideMore = value
        if (isAttachedToWindow) updateLayout()
    }

    fun updateRadialAppearance(next: AppCatalogSnapshot) {
        if (state.disposed || state.dismissing || state.panelModeState.value) return
        // 同批次应用只换图像：滑选途中既不能换目标，也不能重置入场动画。
        if (state.catalog.radialApps.map { it.target } != next.radialApps.map { it.target }) return
        state.radialImages.value = next.radialApps.map(::CornerRadialImage)
    }

    fun begin(
        side: CornerSide,
        catalog: AppCatalogSnapshot,
        x: Float,
        y: Float,
        hitRangeDp: Int = ModulePreferences.DEFAULT_RADIAL_HIT_RANGE_DP,
        iconSizeDp: Int = ModulePreferences.DEFAULT_RADIAL_ICON_SIZE_DP,
        radiusPercent: Int = ModulePreferences.DEFAULT_RADIAL_RADIUS_PERCENT,
        /** 展开/收回的动画时长（毫秒），由设置传入；背景效果的渐变也按它走。 */
        expandDurationMs: Int = ModulePreferences.DEFAULT_RADIAL_EXPAND_DURATION_MS,
        retractDurationMs: Int = ModulePreferences.DEFAULT_RADIAL_RETRACT_DURATION_MS,
        keepOpen: Boolean = false,
        hideMore: Boolean = ModulePreferences.DEFAULT_RADIAL_HIDE_MORE,
        shimmerEnabled: Boolean = ModulePreferences.DEFAULT_RADIAL_SHIMMER_ENABLED,
        shimmer: RadialShimmer = RadialShimmer(),
        /**
         * 只作为「更多」面板的背景层：不画菜单、不播入场动画、不挂菜单超时。
         *
         * 返回手势下拉跟底角菜单没有关系，不能借菜单的浮层来建面板；
         * 但面板仍需要一层窗口来承载退场与遮罩的让位，这一档就是那个空背景。
         */
        backdropOnly: Boolean = false,
    ) {
        check(!isAttachedToWindow) { "Overlay must be initialized before it is attached" }
        state.beginSession(
            side = side,
            catalog = catalog,
            x = x,
            y = y,
            hitRangeDp = hitRangeDp,
            iconSizeDp = iconSizeDp,
            radiusPercent = radiusPercent,
            expandDurationMs = expandDurationMs,
            retractDurationMs = retractDurationMs,
            keepOpen = keepOpen,
            hideMore = hideMore,
            shimmerEnabled = shimmerEnabled,
            shimmer = shimmer,
            backdropOnly = backdropOnly,
        )
        val (layoutWidth, layoutHeight) = resolvedLayoutSize()
        updateLayout(layoutWidth, layoutHeight, OverlaySafeInsets())
        removeCallbacks(timeout)
        // 面板背景由面板自己的状态机收场；菜单超时只属于手还没松开的菜单。
        if (!keepOpen && !backdropOnly) postDelayed(timeout, GESTURE_TIMEOUT_MS)
    }

    /**
     * 选中目标后的收拢动画：应用启动不等它，窗口移除推迟到动画播完。
     *
     * 时长取设置里的「收回时长」，取消路径也一样（两条路径的节奏一致）。
     * 取屏类工具要求屏幕立刻干净，协调器不会调用本方法（仍走立即移除）。
     */
    fun retractAnimated() {
        if (state.disposed || state.retracting.value) return
        when (state.exitMode) {
            RadialExitMode.Animated -> state.retracting.value = true
            RadialExitMode.ImmediateNoContent -> debug("SYSTEM_OVERLAY_RETRACT_IMMEDIATE_NO_CONTENT")
            RadialExitMode.ImmediateNoAnimation -> debug("SYSTEM_OVERLAY_RETRACT_IMMEDIATE_NO_ANIM")
        }
    }

    fun updateGesture(x: Float, y: Float): Int? {
        // 预览只展示：外部送进来的坐标一律不参与选格，避免出现选中光圈。
        if (state.previewModeState.value) return null
        state.latestX = x
        state.latestY = y
        state.fingerX.floatValue = x
        state.fingerY.floatValue = y
        if (state.panelModeState.value || state.dismissing) return state.selection.selectedIndex
        removeCallbacks(timeout)
        if (!state.keepOpen) postDelayed(timeout, GESTURE_TIMEOUT_MS)
        updateGestureFromLatestPoint()
        return state.selection.selectedIndex
    }

    /** 入场动画是否已经播完；没播完就抬手说明是误触，不该启动应用。 */
    fun isSettled(): Boolean = state.entrySettled

    /**
     * 当前选中格是否同时落在终态布局的命中范围内。
     *
     * 入场放行前只有这种选中格允许提交：手指已到目标格的终态位置时快速轻扫不再被当作误触，
     * 展开途中扫过、终态位置不在手指下的格子仍然取消。
     */
    fun isSelectionFinal(): Boolean {
        val selected = state.selection.selectedIndex ?: return false
        val radial = state.metricsState.value?.radial ?: return false
        val layout = state.layoutState.value
        if (layout.radius <= 0f) return false
        val finalHit =
            RadialGeometry.selection(
                layout = layout,
                x = state.latestX,
                y = state.latestY,
                previous = null,
                enterRadius = radial.selectionEnterRadius,
                keepRadius = radial.selectionKeepRadius,
            )
        return finalHit == selected
    }

    /** 菜单显示时刻（uptimeMillis）；触摸窗口的静默窗口从这一刻起算。 */
    fun shownAtUptime(): Long = state.shownAtUptime

    /** 「保持挂起」：菜单停在屏幕上、等用户点选，而不是随抬手收起。 */
    fun isKeepOpen(): Boolean =
        RadialHitRules.isKeepOpen(state.keepOpen, state.panelModeState.value, state.dismissing)

    /**
     * 进入命中范围预览：菜单直接以展开终态常驻，等 [dismissPreview] 收起。
     *
     * 预览的生命周期由宿主掌控（拖动结束广播或预览超时），这里不挂手势超时；
     * 同时清掉任何残留的选中状态，保证拖动期间不会出现选中光圈。
     */
    fun showPreview(hitRadiusPx: Float) {
        if (state.disposed || state.dismissing) return
        state.previewModeState.value = true
        state.previewHitRadiusPxState.floatValue = hitRadiusPx.coerceAtLeast(0f)
        removeCallbacks(timeout)
        state.entrySettled = true
        state.selection.clearSelection()
        state.selectedIndexState.intValue = RadialHitRules.NO_SELECTION
    }

    /** 拖动中只更新命中半径并重绘，窗口与图标一概不重建。 */
    fun updatePreviewHitRadius(hitRadiusPx: Float) {
        if (state.disposed || !state.previewModeState.value || state.dismissing) return
        state.previewHitRadiusPxState.floatValue = hitRadiusPx.coerceAtLeast(0f)
        removeCallbacks(timeout)
    }

    /** 收起预览：与取消手势共用同一条收起动画，动画结束后由宿主移除窗口。 */
    fun dismissPreview() {
        if (state.disposed || !state.previewModeState.value) return
        dismissAnimated()
    }

    /** 当前是否为命中范围预览（含正在收起的预览）。 */
    fun isPreviewMode(): Boolean = state.previewModeState.value

    /** 预览是否已经进入收起动画：宿主据此决定是更新半径还是重建窗口。 */
    fun isPreviewDismissing(): Boolean =
        state.previewModeState.value && (state.dismissing || state.retracting.value)

    fun finishGesture() {
        val selection = state.selection.selectedIndex
        val apps = state.catalog.radialApps
        val selectionLabel = RadialHitRules.releaseLabel(selection, apps.size) { apps.getOrNull(it)?.label }
        debug(
            "SYSTEM_HIT_RELEASE_" + (selection ?: -1) + "_" + selectionLabel + "_HITRADIUS_" +
                RadialHitRules.tapEnterRadius(state.radialHitRangeDp, resources.displayMetrics.density).toInt() +
                "PX",
        )
        // 抬手即结束：保持挂起时入场放行之前的抬手只保留菜单，其余情况未选中时按是否保持挂起决定去留，选中则提交。
        commit(RadialHitRules.gestureReleaseTarget(selection, apps.size, state.keepOpen, state.entrySettled))
    }

    fun cancelGesture() = dismissAnimated()

    fun dismissAnimated() = dismissAnimated(entry = null)

    fun disposeOverlay(): Throwable? {
        if (state.disposed) return null
        state.disposed = true
        backdrop.cancelExit()
        // 入场动画若还挂在「等第一帧」上，随组合销毁一起放掉，不留一个不会再到来的挂起点。
        firstFrame.releaseWaiter()
        removeCallbacks(timeout)
        return lifecycleHost.dispose(releaseComposition = ::disposeComposition)
    }

    @Composable
    override fun Content() {
        CornerOverlayTheme {
            val metrics = state.metricsState.value
            val layout = state.layoutState.value
            if (metrics != null) {
                CornerRadialOverlayContent(
                    metrics = metrics,
                    layout = layout,
                    state = state,
                    listener = listener,
                    actions = this,
                    itemPainter = itemPainter,
                    hitDensity = { resources.displayMetrics.density },
                    windowDetail = { "_shown_" + isShown + "_winvis_" + windowVisibility },
                )
            }
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        // 帧率上限要等视图挂上窗口后才能设（API 35 起 View 自带这个 hint）。
        runCatching { setRequestedFrameRate(OVERLAY_MAX_FRAME_RATE) }
        if (!state.disposed) lifecycleHost.start()
        ModuleLog.debug("ANIM") {
            "ANIM_ATTACH_+" + (SystemClock.uptimeMillis() - state.shownAtUptime)
        }
        firstFrame.watch()
        post {
            if (!state.disposed && isAttachedToWindow) {
                performHapticFeedback(HapticFeedbackConstants.GESTURE_START)
            }
        }
    }

    override suspend fun awaitFirstCommittedFrame() = firstFrame.awaitFirstCommittedFrame()

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        ModuleLog.debug("ANIM") {
            "ANIM_WINDOW_VIS_" + visibility + "_+" + (SystemClock.uptimeMillis() - state.shownAtUptime)
        }
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        ModuleLog.debug("ANIM") {
            "ANIM_AGG_" + isVisible + "_+" + (SystemClock.uptimeMillis() - state.shownAtUptime)
        }
    }

    override fun onDetachedFromWindow() {
        val failure = disposeOverlay()
        super.onDetachedFromWindow()
        if (failure != null) listener.onCleanupFailed(failure)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (oldw == 0 || (oldw == w && oldh == h)) {
            updateLayout()
            return
        }
        requestDismiss()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        updateLayout()
    }

    override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
        appliedWindowInsets = insets
        val result = super.onApplyWindowInsets(insets)
        updateLayout()
        return result
    }

    override fun dispatchKeyEventPreIme(event: KeyEvent): Boolean =
        if (handleBack(event)) true else super.dispatchKeyEventPreIme(event)

    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        if (handleBack(event)) true else super.dispatchKeyEvent(event)

    /** 返回键只在更多面板模式下生效：抬键时请求收起。 */
    private fun handleBack(event: KeyEvent): Boolean {
        if (!state.panelModeState.value || event.keyCode != KeyEvent.KEYCODE_BACK) return false
        if (event.action == KeyEvent.ACTION_UP) requestDismiss()
        return true
    }

    private fun updateLayout() {
        if (width <= 0 || height <= 0 || state.disposed) return
        updateLayout(width, height, CornerRadialInsets.panel(appliedWindowInsets ?: rootWindowInsets))
    }

    /** 布局用的窗口尺寸；取法见 [CornerRadialOverlayLayout.resolveSize]。 */
    private fun resolvedLayoutSize(): Pair<Int, Int> =
        CornerRadialOverlayLayout.resolveSize(state, width, height) { resources.displayMetrics }

    private fun updateLayout(widthPx: Int, heightPx: Int, safeArea: OverlaySafeInsets) {
        CornerRadialOverlayLayout.update(
            state = state,
            layoutResolver = layoutResolver,
            widthPx = widthPx,
            heightPx = heightPx,
            safeArea = safeArea,
            density = { resources.displayMetrics.density },
            onLayoutApplied = {
                if (!state.panelModeState.value && !state.dismissing) updateGestureFromLatestPoint()
            },
        )
    }

    /**
     * 当前可用于命中判定的展开进度（0..1），与绘制共用 RadialEntryMotion 的半径曲线。
     * 何时取满半径、何时取 0 由 logic/RadialHitRules.hitProgress 决定；半径曲线只按需采样。
     */
    private fun currentRadialProgress(): Float =
        RadialHitRules.hitProgress(
            animationsEnabled = state.exitAnimationsEnabled,
            exiting = state.retracting.value || state.dismissing,
            radialProgress = {
                RadialEntryMotion.sample(state.entryProgress.value).radialProgress.coerceIn(0f, 1f)
            },
        )

    private fun updateGestureFromLatestPoint() {
        // 预览只展示，不参与选格，也不产生震动反馈。
        if (state.previewModeState.value) return
        val metrics = state.metricsState.value ?: return
        val selectionBefore = state.selection.selectedIndex
        state.selection.update(
            layout = state.layoutState.value,
            x = state.latestX,
            y = state.latestY,
            enterRadius = metrics.radial.selectionEnterRadius,
            keepRadius = metrics.radial.selectionKeepRadius,
            hitProgress = ::currentRadialProgress,
            entrySettled = state.entrySettled,
            labelOf = { state.catalog.radialApps.getOrNull(it)?.label },
            nowUptimeMs = { SystemClock.uptimeMillis() },
            onInwardCancel = {
                state.selectedIndexState.intValue = RadialHitRules.NO_SELECTION
                dismissAnimated()
            },
            tick = { performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) },
        )
        // 选中光圈的状态只在换格时写入。交给「更多」面板时选中格已清空而光圈状态保留，
        // 此后一次未命中的重判不得把光圈状态清成未选中，否则光圈会在交接淡出之前消退。
        val selectionAfter = state.selection.selectedIndex
        if (selectionAfter != selectionBefore) {
            state.selectedIndexState.intValue = selectionAfter ?: RadialHitRules.NO_SELECTION
        }
    }

    override fun onEntryAnimationStarted() {
        listener.onEntryAnimationStarted(this)
    }

    override fun showMorePanel() {
        if (state.dismissing || state.panelModeState.value) return
        // 光圈保留到交接淡出结束：这里只清空选中格，选中光圈的状态不动。
        state.selection.clearSelection()
        state.handoffEntryProgress.floatValue = state.entryProgress.value
        state.handoffLayoutState.value = state.layoutState.value
        state.handoffMetricsState.value = state.metricsState.value?.radial
        removeCallbacks(timeout)
        listener.onMorePanelRequested()
    }

    /** 当前是否处于内建「更多」面板模式。 */
    fun isPanelMode(): Boolean = state.panelModeState.value

    /**
     * 当前浮层是否在承载「更多」面板（原生面板的背景层或内建面板）。
     *
     * 宿主用它区分「菜单浮层」与「面板背景」：关闭底角手势、修改设置时只能收掉菜单，
     * 面板自己的状态机还没结束就不能把窗口拆掉。
     */
    fun isPanelHost(): Boolean = state.panelModeState.value || state.backdropOnlyState.value

    fun showBuiltInMorePanel() {
        if (state.disposed || !isAttachedToWindow) return
        state.backdropOnlyState.value = false
        state.panelModeState.value = true
        removeCallbacks(timeout)
        postDelayed(timeout, PANEL_TIMEOUT_MS)
        requestFocus()
    }

    fun retainBackdropForPanel() {
        // 面板一旦接管，菜单的自动收起超时就该停：原生面板开着超过这个时长时，
        // 超时会把背景窗口先收掉，面板还在，退场与遮罩让位就断了。
        removeCallbacks(timeout)
        backdrop.retain()
        state.backdropOnlyState.value = true
    }

    fun beginBackdropExit() {
        if (state.disposed || !state.backdropOnlyState.value) return
        backdrop.beginExit()
    }

    fun hideBackdropAfterFrame(onHidden: () -> Unit) {
        backdrop.cancelExit()
        if (state.disposed || !isAttachedToWindow) {
            onHidden()
            return
        }
        // 得等透明的那一帧真正提交，截图类工具才能动；只看状态变量变了不算数。
        when {
            isHardwareAccelerated -> viewTreeObserver.registerFrameCommitCallback { post { onHidden() } }
            else -> postOnAnimation { postOnAnimation { onHidden() } }
        }
        backdrop.hide()
        invalidate()
    }

    /**
     * 收起菜单。
     *
     * @param entry 不为空时先提交该格：协调器据此决定立即移除窗口，或调用 [retractAnimated] 播完缩回再移除。
     */
    override fun dismissAnimated(entry: RadialEntry?) {
        if (state.dismissing || state.disposed) return
        state.dismissing = true
        removeCallbacks(timeout)
        // 松手当帧就把目标交出去，不等收回动画：
        // 应用与快捷方式让浮层自己淡出；取屏类工具由宿主立刻 removeViewImmediate，
        // 再等两帧后屏幕已经是干净的，不必为动画多等一段收回时长。
        if (entry != null) {
            // 协调器在这里决定：取屏工具或动画关闭时立即移除；应用与快捷方式调 retractAnimated()
            // 播完缩回再移除（启动本身已经并行开始）。
            listener.onEntryCommitted(entry)
            if (state.disposed) return
            if (!state.retracting.value) completeRadialExit()
            return
        }
        when (state.exitMode) {
            RadialExitMode.Animated -> {
                // 取消：播原路缩回动画，播完由组合层通知宿主移除；先让宿主挂上模糊淡出。
                listener.onBackdropExitStarted()
                state.retracting.value = true
            }
            RadialExitMode.ImmediateNoContent -> {
                debug("SYSTEM_OVERLAY_DISMISS_IMMEDIATE_NO_CONTENT")
                completeRadialExit()
            }
            RadialExitMode.ImmediateNoAnimation -> {
                debug("SYSTEM_OVERLAY_DISMISS_IMMEDIATE_NO_ANIM")
                completeRadialExit()
            }
        }
    }

    /** 执行抬手或点选得到的动作；保持挂起时停掉手势超时，并清掉入场放行之前扫过的选中格。 */
    override fun commit(target: RadialReleaseTarget) {
        when (target) {
            RadialReleaseTarget.KeepOpen -> {
                // 带着选中格走到这里只会是入场放行之前的抬手（见 logic/RadialHitRules.gestureReleaseTarget）：
                // 那一格不是挑定的，选中格与光圈一并清掉，菜单不带选中地等用户点选；
                // 只停掉超时而留着选中格，光圈会一直亮在这一格上，像是已经替用户选好了。
                if (state.selection.selectedIndex != null) {
                    debug("SYSTEM_HIT_RELEASE_EARLY_KEEP_OPEN")
                    state.selection.clearSelection()
                    state.selectedIndexState.intValue = RadialHitRules.NO_SELECTION
                }
                removeCallbacks(timeout)
            }
            RadialReleaseTarget.Dismiss -> dismissAnimated()
            is RadialReleaseTarget.Commit -> dismissAnimated(state.catalog.radialApps[target.index])
            RadialReleaseTarget.MorePanel -> showMorePanel()
        }
    }

    override fun completeRadialExit() {
        if (state.dismissNotified || state.disposed) return
        // 收起只有一个出口：通知宿主移除窗口。
        // 选中目标的启动已在 dismissAnimated 里交给宿主。
        requestDismiss()
    }

    override fun resetPanelTimeout() {
        if (!state.panelModeState.value || state.disposed) return
        removeCallbacks(timeout)
        postDelayed(timeout, PANEL_TIMEOUT_MS)
    }

    override fun requestDismiss() {
        if (state.dismissNotified || state.disposed) return
        state.dismissNotified = true
        removeCallbacks(timeout)
        listener.onDismissRequested()
    }

    /** 系统大图标尺寸：布局每次都会问一次，取到后缓存，避免反复获取服务。 */
    private val cachedSystemIconSize: Float by lazy {
        try {
            context
                .getSystemService(ActivityManager::class.java)
                ?.launcherLargeIconSize
                ?.toFloat()
                ?: 0f
        } catch (_: RuntimeException) {
            0f
        }
    }

    private companion object {
        /**
         * 浮层请求的刷新率上限：流光每帧都在动，交给系统按内容猜会掉到 120 甚至 60；
         * 显式要 165Hz，165Hz 屏上的旋转轨迹才能跑满。
         */
        const val OVERLAY_MAX_FRAME_RATE = 165f

        const val GESTURE_TIMEOUT_MS = 5_000L
        const val PANEL_TIMEOUT_MS = 15_000L
    }
}

/**
 * 浮层的生命周期与状态保存注册表：Compose 的组合要求视图树里有 LifecycleOwner 与 SavedStateRegistryOwner。
 *
 * 清理按「停止、释放组合、销毁」的顺序执行。某一步抛出异常不中断后续步骤，
 * 全部异常汇总成一个返回给调用方。
 *
 * @param owner 视图；注册表以它作为生命周期与状态保存的持有者。
 */
internal class CornerRadialOverlayLifecycle(
    owner: LifecycleOwner,
    savedStateOwner: SavedStateRegistryOwner,
) {
    private val registry = LifecycleRegistry(owner)
    private val savedStateController = SavedStateRegistryController.create(savedStateOwner)

    val lifecycle: Lifecycle
        get() = registry

    val savedStateRegistry: SavedStateRegistry
        get() = savedStateController.savedStateRegistry

    /** 附上状态保存注册表并恢复空状态；在视图把自己登记为视图树的持有者之前调用。 */
    fun attachSavedState() {
        savedStateController.performAttach()
        savedStateController.performRestore(null)
    }

    /** 进入 CREATED；在视图把自己登记为视图树的持有者之后调用。 */
    fun onCreate() {
        registry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
    }

    /** 进入 STARTED；已经处于 STARTED 或更晚的状态时不重复迁移。 */
    fun start() {
        if (registry.currentState.isAtLeast(Lifecycle.State.STARTED)) return
        registry.handleLifecycleEvent(Lifecycle.Event.ON_START)
    }

    /**
     * 停止、释放组合并销毁。
     *
     * @param releaseComposition 释放 Compose 组合，由视图提供。
     */
    fun dispose(releaseComposition: () -> Unit): Throwable? {
        var failure: Throwable? = null
        fun attempt(step: () -> Unit) {
            try {
                step()
            } catch (caught: RuntimeException) {
                failure = mergeCleanupFailure(failure, caught)
            } catch (error: LinkageError) {
                failure = mergeCleanupFailure(failure, error)
            }
        }
        attempt {
            if (registry.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                registry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
            }
        }
        attempt(releaseComposition)
        attempt {
            if (registry.currentState != Lifecycle.State.DESTROYED) {
                registry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
            }
        }
        return failure
    }

    /** 合并清理过程中的异常：已有异常时把后来的异常挂为 suppressed。 */
    private fun mergeCleanupFailure(
        current: Throwable?,
        next: Throwable,
    ): Throwable =
        current?.also { previous -> previous.addSuppressed(next) } ?: next
}

/**
 * 等浮层的第一帧真正提交：入场动画以它为起点。
 *
 * 从应用返回桌面、收起键盘这类转场里，新加入的浮层窗口要等转场结束才参与合成。入场动画若从组合完成
 * 就开始计时，这段时间会被计入，浮层出现时已经展开完。窗口在转场里被挂着时 ViewRootImpl 不会绘制
 * （表面还没有效），所以帧提交回调恰好落在浮层真正出现在屏幕上的那一帧。
 *
 * @param shownAtUptime 浮层显示的时刻，只用于诊断日志。
 * @param windowState 窗口可见状态的描述，只用于诊断日志。
 */
internal class CornerRadialFirstFrameGate(
    private val registerFrameCommit: (Runnable) -> Unit,
    private val postDelayed: (Runnable, Long) -> Unit,
    private val removeCallbacks: (Runnable) -> Unit,
    private val shownAtUptime: () -> Long,
    private val windowState: () -> String,
) {
    /** 窗口真正把第一帧画进表面（并交给合成）的时刻；0 表示还没画出来。 */
    private var firstFrameCommittedAt = 0L

    /** 等第一帧画出来的协程；窗口还没参与合成时入场动画先挂在这里。 */
    private var waiter: CancellableContinuation<Unit>? = null

    /** 盯住第一帧提交；取不到回调（旧系统或非常规窗口）时，等待方由上限超时放行。 */
    fun watch() {
        try {
            registerFrameCommit(Runnable { onFirstFrameCommitted() })
        } catch (_: Throwable) {
            // 取不到帧提交回调时不做处理：等待方由 awaitFirstCommittedFrame 的上限超时放行。
        }
    }

    private fun onFirstFrameCommitted() {
        val timestamp = SystemClock.uptimeMillis()
        if (firstFrameCommittedAt == 0L) {
            firstFrameCommittedAt = timestamp
            ModuleLog.debug("ANIM") {
                "ANIM_FIRST_FRAME_COMMIT_+" + (timestamp - shownAtUptime()) + windowState()
            }
        }
        val pending = waiter
        waiter = null
        if (pending != null && pending.isActive) pending.resume(Unit)
    }

    /**
     * 挂到第一帧提交为止（最多等 [ENTRY_VISIBILITY_WAIT_CAP_MS]）。
     *
     * 用挂起而不是轮询：帧时钟在窗口不可见时可能被暂停，轮询会跟着停摆。
     */
    suspend fun awaitFirstCommittedFrame() {
        if (firstFrameCommittedAt != 0L) return
        suspendCancellableCoroutine<Unit> { continuation ->
            waiter = continuation
            val cap = Runnable {
                if (waiter === continuation) waiter = null
                ModuleLog.debug("ANIM") {
                    "ANIM_ENTRY_WAIT_TIMEOUT_+" + (SystemClock.uptimeMillis() - shownAtUptime())
                }
                if (continuation.isActive) continuation.resume(Unit)
            }
            postDelayed(cap, ENTRY_VISIBILITY_WAIT_CAP_MS)
            continuation.invokeOnCancellation {
                removeCallbacks(cap)
                if (waiter === continuation) waiter = null
            }
        }
    }

    /** 组合销毁时放掉挂起中的等待，不留一个不会再到来的挂起点。 */
    fun releaseWaiter() {
        waiter = null
    }

    private companion object {
        /** 等第一帧的上限（毫秒）：再久也不等，让动画起步也比把浮层冻在零进度好。 */
        const val ENTRY_VISIBILITY_WAIT_CAP_MS = 1200L
    }
}

/**
 * 浮层对系统让位的换算：菜单与面板各用一套口径。
 *
 * 菜单属于底角手势本身，系统手势保留区与屏幕圆角不是它的绘制边距，只避让实际的系统栏、缺口和键盘，
 * 正常竖屏下圆心落在物理侧边与导航栏顶边。面板是整页内容，还要避开系统手势保留区与屏幕圆角。
 */
internal object CornerRadialInsets {
    /** 菜单的让位；[source] 为空（窗口还没有任何 inset）时不让位。 */
    fun radial(source: WindowInsets?): OverlaySafeInsets {
        val insets =
            source?.getInsets(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime(),
            ) ?: return OverlaySafeInsets()
        return OverlaySafeInsets(
            left = insets.left.toFloat(),
            top = insets.top.toFloat(),
            right = insets.right.toFloat(),
            bottom = insets.bottom.toFloat(),
        )
    }

    /** 面板的让位：在菜单的让位之外加上系统手势保留区与屏幕圆角。 */
    fun panel(source: WindowInsets?): OverlaySafeInsets {
        val drawingInsets =
            source?.getInsets(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime(),
            ) ?: return OverlaySafeInsets()
        val gestureInsets =
            source.getInsets(
                WindowInsets.Type.systemGestures() or WindowInsets.Type.mandatorySystemGestures(),
            )
        fun radiusAt(position: Int): Int = source.getRoundedCorner(position)?.radius ?: 0
        val left = maxOf(drawingInsets.left, gestureInsets.left).toFloat()
        val top =
            maxOf(
                drawingInsets.top,
                gestureInsets.top,
                radiusAt(RoundedCorner.POSITION_TOP_LEFT),
                radiusAt(RoundedCorner.POSITION_TOP_RIGHT),
            ).toFloat()
        val right = maxOf(drawingInsets.right, gestureInsets.right).toFloat()
        val bottom =
            maxOf(
                drawingInsets.bottom,
                gestureInsets.bottom,
                radiusAt(RoundedCorner.POSITION_BOTTOM_LEFT),
                radiusAt(RoundedCorner.POSITION_BOTTOM_RIGHT),
            ).toFloat()
        return OverlaySafeInsets(left = left, top = top, right = right, bottom = bottom)
    }
}

/**
 * 菜单一格的绘制用位图：圆形图标、角标，以及这一格图形占外框的比例。
 *
 * 图标在绘制侧再裁一次圆：目录那份可能来自缓存或旧的塑形结果，这里保证交给 Canvas 的位图一定是圆的。
 */
internal class CornerRadialImage(entry: RadialEntry) {
    /**
     * 图标位图可能为空或全透明：裁圆与量内容占比都可能触发库内的参数校验失败。
     * 目录尚未就绪时不能让整个浮层随之失效，因此失败时回落到原始位图。
     */
    val icon: ImageBitmap =
        (runCatching { IconContentMetrics.circular(entry.icon) }.getOrNull() ?: entry.icon).asImageBitmap()
    val badge: ImageBitmap? = runCatching { entry.badge?.asImageBitmap() }.getOrNull()
    val badgeLeftOffsetFraction: Float = entry.badgeLeftOffsetFraction

    /** 这一格的图形占外框多大：「更多」圆盘据此对齐到同一视觉直径。 */
    val contentRatio: Float =
        if (entry.iconContentRatio > 0f) {
            entry.iconContentRatio
        } else {
            runCatching { IconContentMetrics.contentDiameterRatio(entry.icon) }.getOrDefault(1f)
        }
}

/** 组合层向视图发起的动作：提交与收起、打开更多面板、等待首帧。 */
internal interface CornerRadialOverlayActions {
    /** 挂起到浮层的第一帧提交为止（有等待上限）。 */
    suspend fun awaitFirstCommittedFrame()

    /** 入场动画即将起播；窗口级效果要与它同一时刻起步。 */
    fun onEntryAnimationStarted()

    /** 收起菜单；[entry] 不为空时先提交该格。 */
    fun dismissAnimated(entry: RadialEntry?)

    /** 执行抬手或点选得到的动作。 */
    fun commit(target: RadialReleaseTarget)

    fun showMorePanel()

    /** 收起动画结束或系统关闭动画时收场：通知宿主移除窗口。 */
    fun completeRadialExit()

    fun requestDismiss()

    fun resetPanelTimeout()
}

/**
 * 浮层的组合内容：驱动入场、收起、选中光圈与面板展开四条动画，
 * 并叠放菜单画布、保持挂起的点选层与更多面板。
 *
 * 动画时长跟系统的「动画时长缩放」走：缩放为 0 时直接跳到终态，缩放大于 1 时同比例拉长，
 * 避免模块动画比系统窗口动画先结束。
 */
@Composable
internal fun CornerRadialOverlayContent(
    metrics: AdaptiveOverlayMetrics,
    layout: RadialLayout,
    state: CornerRadialOverlayState,
    listener: CornerRadialOverlayView.Listener,
    actions: CornerRadialOverlayActions,
    itemPainter: CornerRadialItemPainter,
    /** 屏幕密度，只在接受点选时读取。 */
    hitDensity: () -> Float,
    /** 窗口可见状态的描述，只用于诊断日志。 */
    windowDetail: () -> String,
) {
    val panelProgress = remember { Animatable(0f) }
    val panelContentProgress = remember { Animatable(0f) }
    val radialHandoffProgress = remember { Animatable(0f) }

    val panelInputEnabled = remember { mutableStateOf(false) }
    val itemRings =
        remember(layout.itemCenters.size) {
            List(layout.itemCenters.size) { Animatable(0f) }
        }
    val motionScale = remember { SystemMotion.durationScale() }
    val animationsEnabled = remember { SystemMotion.animationsRunning(motionScale) }
    // Dock 隆起的圆心跟随手指：手指给出目标，弹簧追过去。
    // 阻尼比小于 1 会带一点过冲，指针扫过时图标先过冲再回落。
    val dockX by
        animateFloatAsState(
            targetValue = state.fingerX.floatValue,
            animationSpec = spring(dampingRatio = DOCK_DAMPING_RATIO, stiffness = DOCK_STIFFNESS),
            label = "dockX",
        )
    val dockY by
        animateFloatAsState(
            targetValue = state.fingerY.floatValue,
            animationSpec = spring(dampingRatio = DOCK_DAMPING_RATIO, stiffness = DOCK_STIFFNESS),
            label = "dockY",
        )
    DisposableEffect(Unit) {
        state.contentComposed = true
        onDispose { state.contentComposed = false }
    }
    SideEffect { state.exitAnimationsEnabled = animationsEnabled }
    // 诊断（诊断模式）：入场动画是否可用。
    remember(animationsEnabled, motionScale) {
        ModuleLog.debug("ANIM") { "SYSTEM_ANIM_ENTRY_enabled_" + animationsEnabled + "_scale_" + motionScale }
    }

    CornerRadialEntryAnimation(state, animationsEnabled, motionScale, actions, windowDetail)
    CornerRadialRetractAnimation(state, animationsEnabled, motionScale, actions)
    CornerRadialSelectionRings(state.selectedIndexState.intValue, itemRings, animationsEnabled)
    CornerRadialPanelReveal(
        panelMode = state.panelModeState.value,
        panelProgress = panelProgress,
        panelContentProgress = panelContentProgress,
        radialHandoffProgress = radialHandoffProgress,
        panelInputEnabled = panelInputEnabled,
        animationsEnabled = animationsEnabled,
    )

    Box(modifier = Modifier.fillMaxSize()) {
        val panelMode = state.panelModeState.value
        val radialLayout = if (panelMode) state.handoffLayoutState.value else layout
        val radialMetrics =
            if (panelMode) {
                state.handoffMetricsState.value ?: metrics.radial
            } else {
                metrics.radial
            }
        CornerRadialCanvas(
            state = state,
            metrics = radialMetrics,
            layout = radialLayout,
            panelProgress = panelProgress,
            radialHandoffProgress = radialHandoffProgress,
            itemRings = itemRings,
            dockX = dockX,
            dockY = dockY,
            animationsEnabled = animationsEnabled,
            itemPainter = itemPainter,
        )
        if (state.keepOpen && !panelMode) {
            // 保持显示期间窗口可触摸：点中条目直接提交，点空白处收起。
            CornerRadialKeepOpenInput(state = state, layout = radialLayout, hitDensity = hitDensity, actions = actions)
        }
        if (panelMode) {
            CornerRadialPanelInput(onTouch = actions::requestDismiss)
            CornerRadialMorePanel(
                metrics = metrics.panel,
                panelProgress = panelProgress,
                contentProgress = panelContentProgress,
                inputEnabled = panelInputEnabled.value,
                animationsEnabled = animationsEnabled,
                anchorOnLeft = state.side == CornerSide.Left,
                entries = state.catalog.panelApps,
                images = state.panelImages,
                onEntryCommitted = listener::onEntryCommitted,
                onTouch = actions::resetPanelTimeout,
            )
        }
    }
}

/**
 * 入场动画：预览与从更多面板返回时直接给终态；其余情况等首帧提交后，按 logic/RadialEntryTiming
 * 的时间预算从起播进度线性推进到 1。
 *
 * 误触判定在展开进度走过六成时放行，不等整段动画。
 */
@Composable
private fun CornerRadialEntryAnimation(
    state: CornerRadialOverlayState,
    animationsEnabled: Boolean,
    motionScale: Float,
    actions: CornerRadialOverlayActions,
    windowDetail: () -> String,
) {
    LaunchedEffect(state.panelModeState.value, state.backdropOnlyState.value, state.previewModeState.value) {
        // 预览是静态参照，直接给展开终态：拖动时不可能等入场动画。
        if (state.previewModeState.value) {
            state.entryProgress.snapTo(1f)
            state.entrySettled = true
            return@LaunchedEffect
        }
        if (state.panelModeState.value || state.backdropOnlyState.value) return@LaunchedEffect
        // 从更多面板返回菜单：入场已经播过（那时窗口已经可见），直接给终态，否则会多播一次展开。
        if (state.entryAnimationPlayed) {
            state.entryProgress.snapTo(1f)
            state.entrySettled = true
            return@LaunchedEffect
        }
        state.entryAnimationPlayed = true
        if (!animationsEnabled) {
            state.entryProgress.snapTo(1f)
        } else {
            // 先等窗口真的画出第一帧：从应用返回桌面、收起键盘这类转场里，浮层窗口要等转场结束才参与合成，
            // 动画在那之前跑完，浮层出现时已经全展开。
            actions.awaitFirstCommittedFrame()
            val total = SystemMotion.scaledMillis(state.expandDurationMs.toLong(), motionScale)
            val lateBy =
                (SystemClock.uptimeMillis() - state.shownAtUptime)
                    .toInt()
                    .coerceAtLeast(0)
            val plan = RadialEntryTiming.plan(lateByMs = lateBy, totalMs = total)
            ModuleLog.debug("ANIM") {
                "ANIM_ENTRY_START_late_" + lateBy + "_compensated_" + plan.compensatedMs +
                    "_total_" + total
            }
            actions.onEntryAnimationStarted()
            if (state.disposed) return@LaunchedEffect
            state.entryProgress.snapTo(plan.startProgress)
            // 误触判定在展开进度走过六成时放行：入场曲线为了软回弹而放慢，
            // 等整段动画播完（默认 380ms，可在设置里调）会把快速轻扫大面积判成误触。
            coroutineScope {
                launch {
                    delay(plan.settleDelayMs)
                    state.entrySettled = true
                }
                if (VerboseLog.enabled) launch { sampleEntryProgress(state, windowDetail) }
                state.entryProgress.animateTo(
                    targetValue = 1f,
                    animationSpec =
                        tween(
                            durationMillis = plan.remainingMs,
                            easing = LinearEasing,
                        ),
                )
            }
            ModuleLog.debug("ANIM") {
                "ANIM_ENTRY_DONE_+" +
                    (SystemClock.uptimeMillis() - state.shownAtUptime)
            }
        }
        // 入场动画结束事件：抬手判定只读这个标志，不做任何时间计算。
        state.entrySettled = true
    }
}

/** 诊断（诊断模式）：入场动画每帧的进度与实际时刻，用来判断动画是否被转场吃掉。 */
private suspend fun sampleEntryProgress(state: CornerRadialOverlayState, windowDetail: () -> String) {
    var ticks = 0
    while (ticks++ < PROGRESS_PROBE_SAMPLES) {
        delay(PROGRESS_PROBE_INTERVAL_MS)
        val progress = state.entryProgress.value
        ModuleLog.debug("ANIM") {
            "ANIM_ENTRY_PROGRESS_p" + (progress * 100).toInt() +
                "_+" + (SystemClock.uptimeMillis() - state.shownAtUptime) +
                windowDetail() + "_retract_" + state.retracting.value
        }
        if (progress >= 1f || state.retracting.value) return
    }
}

/**
 * 收起：把入场进度线性退回 0，配合 RadialEntryMotion 的曲线即倒放展开，图标沿各自的轨迹缩回底角；
 * 结束后才通知宿主移除窗口。
 */
@Composable
private fun CornerRadialRetractAnimation(
    state: CornerRadialOverlayState,
    animationsEnabled: Boolean,
    motionScale: Float,
    actions: CornerRadialOverlayActions,
) {
    LaunchedEffect(state.retracting.value) {
        if (!state.retracting.value) return@LaunchedEffect
        if (animationsEnabled) {
            // 取消与选中后收起共用设置里那一个「收回时长」：两条路径的节奏一致。
            val durationMillis = state.retractDurationMs.toLong()
            // 入场曲线在进度接近 1 时是平的（末段回弹收敛），进度线性反向播放时头一两百毫秒图标几乎不动；
            // 先把进度让过这段平尾，后面每一帧才有明显位移。
            RadialEntryTiming.retractStartProgress(state.entryProgress.value)?.let { state.entryProgress.snapTo(it) }
            state.entryProgress.animateTo(
                targetValue = 0f,
                animationSpec =
                    tween(
                        durationMillis = SystemMotion.scaledMillis(durationMillis, motionScale).toInt(),
                        easing = LinearEasing,
                    ),
            )
        } else {
            state.entryProgress.snapTo(0f)
        }
        actions.completeRadialExit()
    }
}

/** 选中光圈：每一格的进度向目标值过渡，光圈粗细、外发光与选中放大共用同一条曲线。 */
@Composable
private fun CornerRadialSelectionRings(
    selectedIndex: Int,
    itemRings: List<Animatable<Float, *>>,
    animationsEnabled: Boolean,
) {
    LaunchedEffect(selectedIndex, itemRings) {
        val selected = selectedIndex
        coroutineScope {
            itemRings.forEachIndexed { index, ring ->
                launch {
                    val target = if (index == selected) 1f else 0f
                    if (!animationsEnabled) {
                        ring.snapTo(target)
                    } else {
                        ring.animateTo(
                            targetValue = target,
                            animationSpec =
                                tween(
                                    RadialEntryMotion.SELECTION_DURATION_MILLIS.toInt(),
                                    easing = { RadialEntryMotion.selectionProgress(it) },
                                ),
                        )
                    }
                }
            }
        }
    }
}

/** 更多面板的展开：面板从触发角长开，菜单交接淡出，内容延迟淡入；内容动画结束后才接受输入。 */
@Composable
private fun CornerRadialPanelReveal(
    panelMode: Boolean,
    panelProgress: Animatable<Float, *>,
    panelContentProgress: Animatable<Float, *>,
    radialHandoffProgress: Animatable<Float, *>,
    panelInputEnabled: MutableState<Boolean>,
    animationsEnabled: Boolean,
) {
    LaunchedEffect(panelMode) {
        if (!panelMode) return@LaunchedEffect
        panelInputEnabled.value = false
        if (!animationsEnabled) {
            radialHandoffProgress.snapTo(1f)
            panelProgress.snapTo(1f)
            panelContentProgress.snapTo(1f)
            panelInputEnabled.value = true
        } else {
            coroutineScope {
                launch {
                    radialHandoffProgress.animateTo(
                        targetValue = 1f,
                        animationSpec =
                            tween(
                                durationMillis = RadialHandoffMotion.DURATION_MILLIS.toInt(),
                                easing = LinearEasing,
                            ),
                    )
                }
                launch {
                    panelProgress.animateTo(
                        targetValue = 1f,
                        animationSpec =
                            spring(
                                dampingRatio = PANEL_EXPAND_DAMPING,
                                stiffness = PANEL_EXPAND_STIFFNESS,
                                visibilityThreshold = PANEL_VISIBILITY_THRESHOLD,
                            ),
                    )
                }
                launch {
                    panelContentProgress.animateTo(
                        targetValue = 1f,
                        animationSpec =
                            tween(
                                durationMillis = PANEL_CONTENT_FADE_MILLIS,
                                delayMillis = PANEL_CONTENT_DELAY_MILLIS,
                                easing = LinearOutSlowInEasing,
                            ),
                    )
                    panelInputEnabled.value = true
                }
            }
        }
    }
}

/**
 * 保持挂起期间的点选层：点中条目直接提交，点空白处收起。
 *
 * 呼出后的静默窗口内收到的点击一律忽略：呼出手势松手时系统会把这次抬手补成一个 tap，
 * 落点在底角附近，会命中最近的格子并立刻打开小窗。静默窗口规则与触摸窗口路径共用
 * logic/RadialHitRules；这里没有事件时间戳，按处理时刻相对菜单显示时刻判定。
 */
@Composable
private fun CornerRadialKeepOpenInput(
    state: CornerRadialOverlayState,
    layout: RadialLayout,
    hitDensity: () -> Float,
    actions: CornerRadialOverlayActions,
) {
    Box(
        modifier =
            Modifier
                .fillMaxSize()
                .pointerInput(layout, state.catalog, state.radialHitRangeDp) {
                    detectTapGestures { offset ->
                        if (RadialHitRules.isTapInGraceAt(SystemClock.uptimeMillis(), state.shownAtUptime)) {
                            return@detectTapGestures
                        }
                        val index =
                            RadialGeometry.selection(
                                layout = layout,
                                x = offset.x,
                                y = offset.y,
                                previous = null,
                                enterRadius = RadialHitRules.tapEnterRadius(state.radialHitRangeDp, hitDensity()),
                                keepRadius = 0f,
                            )
                        actions.commit(
                            RadialHitRules.releaseTarget(index, state.catalog.radialApps.size, keepOpen = false),
                        )
                    }
                },
    )
}

/** 更多面板之外区域的触摸层：按下即请求收起。 */
@Composable
private fun CornerRadialPanelInput(onTouch: () -> Unit) {
    Box(
        modifier =
            Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        onTouch()
                    }
                },
    )
}

/** 入场进度诊断采样：间隔与次数上限（约 1.4 秒，够覆盖任何展开时长）。 */
private const val PROGRESS_PROBE_INTERVAL_MS = 48L
private const val PROGRESS_PROBE_SAMPLES = 30

/** Dock 隆起弹簧的阻尼比与刚度。 */
private const val DOCK_DAMPING_RATIO = 0.55f
private const val DOCK_STIFFNESS = 520f

private const val PANEL_EXPAND_DAMPING = 0.9f
private const val PANEL_EXPAND_RESPONSE_SECONDS = 0.3f

/**
 * 面板展开弹簧的刚度：响应时长 response 对应的角频率为 ω = 2π / response，刚度取 ω²。
 * 系统进程内不引入 UI 库，阻尼比与响应时长在此换算为 Compose 原生 spring 的参数。
 */
private val PANEL_EXPAND_STIFFNESS =
    (2.0 * PI / PANEL_EXPAND_RESPONSE_SECONDS).let { omega -> (omega * omega).toFloat() }
private const val PANEL_VISIBILITY_THRESHOLD = 0.0001f
private const val PANEL_CONTENT_DELAY_MILLIS = 45
private const val PANEL_CONTENT_FADE_MILLIS = 180

/**
 * 底角手势菜单浮层的会话状态：视图、动画、绘制与命中判定共用同一份。
 *
 * Compose 状态供组合与绘制阶段读取；普通字段只在主线程读写。字段之间不互相初始化，
 * 每次呼出由 [beginSession] 复位。
 *
 * @param debug 诊断日志出口，只传给选中格跟踪。
 */
internal class CornerRadialOverlayState(debug: (String) -> Unit) {
    /** 最近一次成功布局所用的窗口尺寸（像素）。 */
    var lastLayoutWidthPx = 0
    var lastLayoutHeightPx = 0

    /** 菜单与面板的尺寸参数；null 表示当前没有任何可画的格子。 */
    val metricsState = mutableStateOf<AdaptiveOverlayMetrics?>(null)

    /** 菜单的扇形布局。 */
    val layoutState = mutableStateOf(EMPTY_LAYOUT)

    /** 内建「更多」面板模式：浮层只画面板，菜单按交接淡出。 */
    val panelModeState = mutableStateOf(false)

    /**
     * 只作「更多」面板的背景层：不画菜单、不播入场动画、不挂菜单超时。
     *
     * 返回手势下拉与底角菜单无关，不能借菜单的浮层来建面板；面板仍需要一层窗口来承载退场与遮罩的让位。
     */
    val backdropOnlyState = mutableStateOf(false)

    /**
     * 命中范围预览：拖动设置页滑条时的「仅展示」模式。
     *
     * 不接触摸、不参与选格，只把菜单按展开终态常驻在底部角落，并在每格图标外面画出命中半径；
     * 生命周期由宿主在拖动结束或超时时结束。
     */
    val previewModeState = mutableStateOf(false)
    val previewHitRadiusPxState = mutableFloatStateOf(0f)

    /** 遮罩浓度（0..1），由设置注入；0 表示完全透明。 */
    val backdropAlphaState = mutableStateOf(RadialBackdropCurve.BACKDROP_ALPHA)

    /** 入场进度（0..1）：入场正向推进，收起沿同一条进度退回。 */
    val entryProgress = Animatable(0f)

    /** 本次呼出的入场动画是否已经开始过；从更多面板返回菜单时不重播。 */
    var entryAnimationPlayed = false

    /** 入场动画是否已经放行提交；没播完就抬手属于误触，不启动应用。 */
    @Volatile var entrySettled = false

    /** 面板接管时冻结的展开进度，以及交接期间绘制菜单所用的布局与尺寸。 */
    val handoffEntryProgress = mutableFloatStateOf(0f)
    val handoffLayoutState = mutableStateOf(EMPTY_LAYOUT)
    val handoffMetricsState = mutableStateOf<RadialVisualMetrics?>(null)

    var catalog = AppCatalogSnapshot()

    /** 菜单各格的绘制用位图。 */
    val radialImages = mutableStateOf<List<CornerRadialImage>>(emptyList())

    /** 更多面板各条目的图标，按固定项索引。 */
    var panelImages: Map<PinnedTarget, ImageBitmap> = emptyMap()

    var side = CornerSide.Right
    var radialHitRangeDp = ModulePreferences.DEFAULT_RADIAL_HIT_RANGE_DP
    var radialIconSizeDp = ModulePreferences.DEFAULT_RADIAL_ICON_SIZE_DP

    /** 菜单半径百分比：左右两侧共用，随每次呼出由设置注入。 */
    var radialRadiusPercent = ModulePreferences.DEFAULT_RADIAL_RADIUS_PERCENT

    /** 展开、收回时长（毫秒）：由设置的「展开时长」「收回时长」传入。 */
    var expandDurationMs = ModulePreferences.DEFAULT_RADIAL_EXPAND_DURATION_MS
    var retractDurationMs = ModulePreferences.DEFAULT_RADIAL_RETRACT_DURATION_MS

    /** 流光特效：常亮光圈、星头与运动轨迹（动态），独立于选中光圈。 */
    var shimmerEnabled = ModulePreferences.DEFAULT_RADIAL_SHIMMER_ENABLED

    /** 选中流光的可调参数，随每次呼出由设置注入。 */
    var shimmer = RadialShimmer()

    /** 浮层显示时刻（uptimeMillis）：呼出手势的抬手会作为 tap 落到触摸窗口，静默窗口从这一刻起算。 */
    var shownAtUptime = 0L

    /** 「保持挂起」：松手后保留浮层等用户点选；入场放行之前松手时即使扫过格子也不提交。 */
    var keepOpen = false

    /** 隐藏「更多」入口：圆盘只保留应用格。 */
    var hideMore = false

    /** 手指的最新位置：命中判定读取。 */
    var latestX = 0f
    var latestY = 0f

    /**
     * 手指当前位置（绘制阶段读取）。
     *
     * 用 Compose 状态而不是普通字段：MOVE 每帧都更新，Canvas 直接读它，只在绘制阶段失效重绘，
     * 不触发整棵树重组；菜单的跟随距离拉伸由它驱动。
     */
    val fingerX = mutableFloatStateOf(0f)
    val fingerY = mutableFloatStateOf(0f)

    /** 选中格的跟踪：换格、回拉取消与逐格震动的判定。 */
    val selection = RadialSelectionTracker(debug)

    /** 选中格的 Compose 状态，驱动选中光圈动画；没有选中格时为 [RadialHitRules.NO_SELECTION]。 */
    val selectedIndexState = mutableIntStateOf(RadialHitRules.NO_SELECTION)

    /** 收起请求已发出：此后不再接受选格。 */
    var dismissing = false

    /** 已通知宿主移除窗口；收起只有一个出口，不能重复通知。 */
    var dismissNotified = false

    /**
     * 收起动画进行中。
     *
     * 取消手势时沿入场轨迹缩回底角，动画结束后通知宿主移除窗口。
     * 选中目标时先交付启动请求；普通应用与动画并行的，取屏工具需要先移除浮层。
     */
    val retracting = mutableStateOf(false)

    /** 系统动画开关的缓存（组合里写入），供非组合上下文的收起判定读取。 */
    var exitAnimationsEnabled = true

    /** 组合内容是否已经挂载：未挂载时退场动画与完成回调都不存在。 */
    var contentComposed = false

    var disposed = false

    /** 当前收起按内容与系统动画状态走哪条收场路径；判断见 [RadialExitPolicy]。 */
    val exitMode: RadialExitMode
        get() =
            RadialExitPolicy.exitMode(
                hasDrawableContent = metricsState.value != null,
                contentComposed = contentComposed,
                animationsEnabled = exitAnimationsEnabled,
            )

    /**
     * 开始一次新的呼出：写入本次的设置与目录，并把会话状态逐项复位。
     *
     * 设置值按各自的取值范围夹紧。保持挂起不改变命中判定：滑动选格与点选统一使用「命中范围」的设定值。
     *
     * @param backdropOnly 只作为更多面板的背景层。
     */
    fun beginSession(
        side: CornerSide,
        catalog: AppCatalogSnapshot,
        x: Float,
        y: Float,
        hitRangeDp: Int,
        iconSizeDp: Int,
        radiusPercent: Int,
        expandDurationMs: Int,
        retractDurationMs: Int,
        keepOpen: Boolean,
        hideMore: Boolean,
        shimmerEnabled: Boolean,
        shimmer: RadialShimmer,
        backdropOnly: Boolean,
    ) {
        this.keepOpen = keepOpen
        this.hideMore = hideMore
        this.shimmerEnabled = shimmerEnabled
        this.shimmer = shimmer
        this.side = side
        radialHitRangeDp = ModulePreferences.coerceRadialHitRangeDp(hitRangeDp)
        radialIconSizeDp = ModulePreferences.coerceRadialIconSizeDp(iconSizeDp)
        radialRadiusPercent = ModulePreferences.coerceRadialRadiusPercent(radiusPercent)
        this.expandDurationMs = ModulePreferences.coerceRadialExpandDurationMs(expandDurationMs)
        this.retractDurationMs = ModulePreferences.coerceRadialRetractDurationMs(retractDurationMs)
        shownAtUptime = SystemClock.uptimeMillis()
        entrySettled = false
        entryAnimationPlayed = false
        this.catalog = catalog
        latestX = x
        latestY = y
        fingerX.floatValue = x
        fingerY.floatValue = y
        radialImages.value = catalog.radialApps.map(::CornerRadialImage)
        // 诊断：「更多」圆盘这次按图标内容占比画到多少（主题图标带内边距时会小于 100）。
        ModuleLog.debug(ModuleLog.TAG) {
            "RADIAL_MORE_PLATE_PCT_" +
                (RadialMorePlateScale.of(radialImages.value.map { it.contentRatio }) * 100f).roundToInt()
        }
        panelImages = catalog.panelApps.associate { entry -> entry.target to entry.icon.asImageBitmap() }
        selection.reset()
        selectedIndexState.intValue = RadialHitRules.NO_SELECTION
        handoffEntryProgress.floatValue = 0f
        handoffLayoutState.value = EMPTY_LAYOUT
        handoffMetricsState.value = null
        panelModeState.value = false
        backdropOnlyState.value = backdropOnly
        previewModeState.value = false
        previewHitRadiusPxState.floatValue = 0f
        dismissing = false
        dismissNotified = false
        retracting.value = false
        contentComposed = false
    }

    companion object {
        /** 还没有布局时的占位：没有格子，半径为 0。 */
        val EMPTY_LAYOUT =
            RadialLayout(
                side = CornerSide.Right,
                origin = GesturePoint(0f, 0f),
                radius = 0f,
                itemCenters = emptyList(),
            )
    }
}

/**
 * 底角手势菜单浮层的布局发布：定下布局用的窗口尺寸，并把换算结果写入会话状态。
 *
 * 尺寸换算在 [CornerRadialLayoutResolver]；这里只做它与视图之间的衔接：
 * - [resolveSize] 依次取当前视图尺寸、上次成功布局的尺寸、屏幕尺寸，作为布局用的窗口尺寸；
 * - [update] 先判断有没有可画的格子，再调用换算，把尺寸参数与扇形布局写入 [CornerRadialOverlayState]。
 *
 * 视图侧的数据（屏幕尺寸、显示密度）一律经 lambda 传入，只在确实需要时读取：
 * 没有可画的格子时不取显示密度，前两级尺寸可用时不取屏幕尺寸。
 */
internal object CornerRadialOverlayLayout {

    /**
     * 布局用的窗口尺寸：优先取当前视图尺寸，其次取上次成功布局的尺寸，最后回落到屏幕尺寸。
     *
     * @param width 视图当前的宽度（像素），尚未布局时为 0。
     * @param height 视图当前的高度（像素），尚未布局时为 0。
     * @param metrics 屏幕尺寸的读取；视图尺寸与上次成功布局的尺寸都不可用时才读取。
     */
    fun resolveSize(
        state: CornerRadialOverlayState,
        width: Int,
        height: Int,
        metrics: () -> DisplayMetrics,
    ): Pair<Int, Int> {
        if (width > 0 && height > 0) return width to height
        if (state.lastLayoutWidthPx > 0 && state.lastLayoutHeightPx > 0) {
            return state.lastLayoutWidthPx to state.lastLayoutHeightPx
        }
        val displayMetrics = metrics()
        val fallbackWidth = if (displayMetrics.widthPixels > 0) displayMetrics.widthPixels else 0
        val fallbackHeight = if (displayMetrics.heightPixels > 0) displayMetrics.heightPixels else 0
        return fallbackWidth to fallbackHeight
    }

    /**
     * 按窗口尺寸重算布局，并把尺寸参数与扇形布局写入会话状态。
     *
     * @param density 显示密度的读取；确定有可画的格子之后才读取。
     * @param onLayoutApplied 布局写入会话状态之后调用，更多面板模式与收起途中不调用；
     * 视图在其中按手指的最新位置重判选中格。
     */
    fun update(
        state: CornerRadialOverlayState,
        layoutResolver: CornerRadialLayoutResolver,
        widthPx: Int,
        heightPx: Int,
        safeArea: OverlaySafeInsets,
        density: () -> Float,
        onLayoutApplied: () -> Unit,
    ) {
        if (state.disposed) return
        val rawRadialSlots = RadialSlots.count(state.catalog.radialApps.size, state.hideMore)
        // 目录为空且隐藏了「更多」入口时没有任何可画的格子，不再往下算：
        // RadialIconGeometry.fit 的参数校验只接受 1..8 格。
        if (RadialSlots.isEmpty(rawRadialSlots, state.backdropOnlyState.value)) {
            state.metricsState.value = null
            state.layoutState.value = CornerRadialOverlayState.EMPTY_LAYOUT
            return
        }
        val density = density()
        if (widthPx <= 0 || heightPx <= 0 || !density.isFinite() || density <= 0f) return
        // 背景层只需要一个合法的格数；几何最多支持 8 格，超出时截到 8。
        val placed =
            layoutResolver.resolve(
                widthPx,
                heightPx,
                safeArea,
                density,
                CornerRadialLayoutRequest(
                    side = state.side,
                    radialSlots = RadialSlots.fitted(rawRadialSlots),
                    hitRangeDp = state.radialHitRangeDp,
                    iconSizeDp = state.radialIconSizeDp,
                    radiusPercent = state.radialRadiusPercent,
                    panelItemCount = state.catalog.panelApps.size,
                ),
            )
        state.lastLayoutWidthPx = widthPx
        state.lastLayoutHeightPx = heightPx
        state.metricsState.value = placed.metrics
        state.layoutState.value = placed.layout
        if (!state.panelModeState.value && !state.dismissing) onLayoutApplied()
    }
}

/** 一次布局的输入：呼出时由设置、所在侧与目录决定。 */
internal data class CornerRadialLayoutRequest(
    val side: CornerSide,
    /** 交给几何计算的格数，已夹在 1..[RadialSlots.MAX_RADIAL_SLOTS]。 */
    val radialSlots: Int,
    val hitRangeDp: Int,
    val iconSizeDp: Int,
    val radiusPercent: Int,
    val panelItemCount: Int,
)

/** 一次布局的结果：菜单与面板的尺寸参数，以及菜单的扇形布局。 */
internal data class CornerRadialLayoutResult(
    val metrics: AdaptiveOverlayMetrics,
    val layout: RadialLayout,
)

/**
 * 布局换算：按窗口尺寸、密度与让位算出菜单与面板的尺寸参数，以及菜单的扇形布局。
 *
 * 尺寸计算在 AdaptiveOverlayGeometry 与 gesture/RadialGeometry；这里只按需读取宿主数据并组装结果。
 * 宿主数据一律经 lambda 传入，读到无效的尺寸或密度时不读取。
 */
internal class CornerRadialLayoutResolver(
    private val radialInsets: () -> OverlaySafeInsets,
    private val systemIconSize: () -> Float,
    private val fontScale: () -> Float,
) {
    /**
     * @param safeArea 面板的让位；菜单的让位由 [radialInsets] 另行读取。
     */
    fun resolve(
        widthPx: Int,
        heightPx: Int,
        safeArea: OverlaySafeInsets,
        density: Float,
        request: CornerRadialLayoutRequest,
    ): CornerRadialLayoutResult {
        val radialInsets = radialInsets()
        val safeWidth = RadialSlots.usableExtent(widthPx, radialInsets.left, radialInsets.right)
        val safeHeight = RadialSlots.usableExtent(heightPx, radialInsets.top, radialInsets.bottom)
        val metrics =
            AdaptiveOverlayGeometry.calculate(
                width = widthPx.toFloat(),
                height = heightPx.toFloat(),
                safeInsets = safeArea,
                systemIconSize = systemIconSize(),
                density = density,
                radialItemCount = request.radialSlots,
                radialHitRangeDp = request.hitRangeDp.toFloat(),
                radialIconSizeDp = request.iconSizeDp.toFloat(),
                radialRadiusPercent = request.radiusPercent,
                radialInsets = radialInsets,
                fontScale = fontScale(),
                panelItemCount = request.panelItemCount,
                anchorOnLeft = request.side == CornerSide.Left,
            )
        return CornerRadialLayoutResult(
            metrics = metrics,
            layout =
                RadialGeometry.layout(
                    side = request.side,
                    width = safeWidth,
                    height = safeHeight,
                    offsetX = radialInsets.left,
                    offsetY = radialInsets.top,
                    radius = metrics.radial.radius,
                    itemCount = request.radialSlots,
                ),
        )
    }
}

/**
 * 菜单画布：依次画遮罩、命中范围预览的圆环与菜单图标。
 *
 * 面板模式下菜单按交接曲线淡出：展开进度停在抬手那一刻，由 [CornerRadialOverlayState.handoffEntryProgress] 给出。
 */
@Composable
internal fun CornerRadialCanvas(
    state: CornerRadialOverlayState,
    metrics: RadialVisualMetrics,
    layout: RadialLayout,
    panelProgress: Animatable<Float, *>,
    radialHandoffProgress: Animatable<Float, *>,
    itemRings: List<Animatable<Float, *>>,
    dockX: Float,
    dockY: Float,
    animationsEnabled: Boolean,
    itemPainter: CornerRadialItemPainter,
) {
    val itemColors = LocalRadialItemColors.current
    // 选中流光的旋转相位：只在动画可用时逐帧推进，关闭动画时停在固定角度。
    val shimmerAngle = remember { mutableFloatStateOf(0f) }
    if (animationsEnabled) {
        LaunchedEffect(Unit) {
            var origin = -1L
            while (true) {
                withFrameNanos { now ->
                    if (origin < 0L) origin = now
                    val seconds = (now - origin) / NANOS_PER_SECOND
                    shimmerAngle.floatValue = (seconds * state.shimmer.speedDegPerSecond) % FULL_TURN_DEGREES
                }
            }
        }
    }
    Canvas(modifier = Modifier.fillMaxSize()) {
        // 「更多」面板期间不画遮罩：面板是系统的独立窗口，这一层的暗度会把它压暗，
        // 表现为黑色遮罩覆盖在更多面板之上。
        if (state.backdropOnlyState.value) return@Canvas
        val panelMode = state.panelModeState.value
        val panel =
            if (panelMode && !animationsEnabled) {
                1f
            } else {
                panelProgress.value.coerceIn(0f, 1f)
            }
        val handoff =
            if (panelMode && !animationsEnabled) {
                1f
            } else {
                radialHandoffProgress.value
            }
        val entrySample =
            RadialEntryMotion.sample(
                when {
                    // 预览常驻展开终态；收起动画开始后交回入场进度，照常缩回底角。
                    state.previewModeState.value && !state.retracting.value -> 1f
                    !animationsEnabled -> 1f
                    panelMode -> state.handoffEntryProgress.floatValue
                    else -> state.entryProgress.value
                },
            )
        val handoffVisuals =
            RadialHandoffMotion.sample(
                frozenRevealProgress = entrySample.contentAlpha,
                handoffProgress = handoff,
                panelProgress = panel,
            )
        // 遮罩由这里画（窗口不用 FLAG_DIM_BEHIND），按整段展开、收回时长淡入淡出。
        // 浓度不乘图标的淡入曲线，原因见 RadialBackdropCurve。
        val backdropAlpha =
            RadialBackdropCurve.concentration(state.backdropAlphaState.value, state.entryProgress.value)
        if (backdropAlpha > 0f) {
            drawRect(Color.Black, alpha = backdropAlpha)
        }
        // 进场期间图标恒定不透明：半径展开和位移才是动画主体，跟着淡入走会让前段半透明叠上高速位移，
        // 看起来像残影。淡入只保留给背景遮罩；面板切换时仍按交接曲线淡出。
        val alpha = if (panelMode) entrySample.contentAlpha * handoffVisuals.contentAlpha else 1f
        if (alpha <= 0f) return@Canvas
        // 命中范围预览：虚线圆画在图标之前，随后的图标会盖住圆心，淡填充不压暗图标。
        if (state.previewModeState.value && !state.retracting.value) {
            drawPreviewHitRanges(layout, state.previewHitRadiusPxState.floatValue)
        }
        itemPainter.draw(
            scope = this,
            state = state,
            metrics = metrics,
            layout = layout,
            motion = entrySample,
            contentAlpha = alpha,
            contentScale = if (panelMode) handoffVisuals.contentScale else 1f,
            itemRings = itemRings,
            dockX = dockX,
            dockY = dockY,
            colors = itemColors,
            shimmerAngle = shimmerAngle.floatValue,
        )
    }
}

/**
 * 命中范围预览：每个图标外面一圈淡填充与虚线圆。
 *
 * 半径就是「命中范围」的 dp 值乘以屏幕密度，与手势判定里的进入半径同一口径；
 * 虚线与设置页命中范围预览的虚线一致（7dp 实、5dp 空，线宽 2dp）。
 */
private fun DrawScope.drawPreviewHitRanges(layout: RadialLayout, radius: Float) {
    if (radius <= 0f || layout.itemCenters.isEmpty()) return
    val dash = PathEffect.dashPathEffect(floatArrayOf(7.dp.toPx(), 5.dp.toPx()))
    val stroke = Stroke(width = 2.dp.toPx(), pathEffect = dash)
    layout.itemCenters.forEach { center ->
        val offset = Offset(center.x, center.y)
        drawCircle(color = PREVIEW_HIT_FILL, radius = radius, center = offset)
        drawCircle(color = PREVIEW_HIT_STROKE, radius = radius, center = offset, style = stroke)
    }
}

private const val NANOS_PER_SECOND = 1_000_000_000f

/** 命中范围预览的圆环颜色：主色 #0080FF，虚线 82% 不透明，填充 10%。 */
private val PREVIEW_HIT_STROKE = Color(0xFF0080FF).copy(alpha = 0.82f)
private val PREVIEW_HIT_FILL = Color(0xFF0080FF).copy(alpha = 0.10f)

/**
 * 菜单图标的绘制：按 logic/RadialItemPlacement 的落位画每一格的图标、角标与「更多」圆盘，并叠加选中流光。
 *
 * 缩放通过画布矩阵完成：drawImage 的目标尺寸是整数像素，尺寸逐帧变化会让图标在整数之间来回跳动。
 */
internal class CornerRadialItemPainter {
    /** 图标的圆形裁剪路径；逐格复用，不在每格新建对象。 */
    private val iconClipPath = Path()

    /**
     * 画整圈图标。
     *
     * @param motion 入场曲线在当前进度下的采样。
     * @param contentAlpha 图标与流光效果的不透明度。
     * @param contentScale 面板交接期间的缩放。
     */
    fun draw(
        scope: DrawScope,
        state: CornerRadialOverlayState,
        metrics: RadialVisualMetrics,
        layout: RadialLayout,
        motion: RadialEntryVisuals,
        contentAlpha: Float,
        contentScale: Float,
        itemRings: List<Animatable<Float, *>>,
        dockX: Float,
        dockY: Float,
        colors: RadialItemColors,
        shimmerAngle: Float,
    ) {
        // 拉伸与 Dock 隆起只在菜单响应手指时生效：更多面板模式与命中范围预览不参与。
        val interactive = !state.panelModeState.value && !state.previewModeState.value
        val deformation =
            RadialItemPlacement.deform(
                anchorOnLeft = layout.side == CornerSide.Left,
                originX = layout.origin.x,
                originY = layout.origin.y,
                radius = metrics.radius,
                iconDiameter = metrics.iconDiameter,
                pixelsPerBaseDp = metrics.pixelsPerBaseDp,
                radialProgress = motion.radialProgress,
                horizontalOvershoot = motion.horizontalOvershoot,
                horizontalOvershootDp = RadialEntryMotion.HORIZONTAL_OVERSHOOT_DP,
                fingerX = state.fingerX.floatValue,
                fingerY = state.fingerY.floatValue,
                interactive = interactive,
            )
        // 「更多」圆盘跟随主题图标大小：这一圈图标的可见内容占外框多大，圆盘就按多大画。
        // 主题图标带内边距时，圆盘按外框满径画会比旁边每一格都大一圈。
        val morePlateScale = RadialMorePlateScale.of(state.radialImages.value.map { it.contentRatio })
        val images = state.radialImages.value
        with(scope) {
            layout.itemCenters.forEachIndexed { index, destination ->
                // 所有格共用同一条展开进度（不做错峰：错峰会拉开图标间距，视觉上连成一串残影），
                // 展开与收起都由这条进度驱动。
                val ringProgress = itemRings.getOrNull(index)?.value ?: 0f
                val pose =
                    RadialItemPlacement.place(
                        deformation = deformation,
                        originX = layout.origin.x,
                        originY = layout.origin.y,
                        itemX = destination.x,
                        itemY = destination.y,
                        iconDiameter = metrics.iconDiameter,
                        radialProgress = motion.radialProgress,
                        iconScale = motion.iconScale,
                        contentScale = contentScale,
                        ringProgress = ringProgress,
                        dockX = dockX,
                        dockY = dockY,
                        selectedPushPercent = state.shimmer.selectedPushPercent,
                        selectionScalePercent = state.shimmer.selectionScalePercent,
                    )
                drawItem(
                    state = state,
                    metrics = metrics,
                    layout = layout,
                    motion = motion,
                    images = images,
                    index = index,
                    pose = pose,
                    ringProgress = ringProgress,
                    contentAlpha = contentAlpha,
                    colors = colors,
                    shimmerAngle = shimmerAngle,
                    morePlateScale = morePlateScale,
                )
            }
        }
    }

    /** 画一格：外发光、图标或「更多」圆盘、流光尾迹与星头、角标，按此顺序叠加。 */
    private fun DrawScope.drawItem(
        state: CornerRadialOverlayState,
        metrics: RadialVisualMetrics,
        layout: RadialLayout,
        motion: RadialEntryVisuals,
        images: List<CornerRadialImage>,
        index: Int,
        pose: RadialItemPose,
        ringProgress: Float,
        contentAlpha: Float,
        colors: RadialItemColors,
        shimmerAngle: Float,
        morePlateScale: Float,
    ) {
        withTransform({
            rotate(motion.rotationDegrees, pivot = Offset(pose.centerX, pose.centerY))
        }) {
            // 外发光归「流光特效」：亮度与范围由流光参数决定。
            val shimmer = state.shimmer
            val shimmerFrame =
                if (state.shimmerEnabled && ringProgress > 0f) {
                    RadialShimmerGeometry.frame(
                        centerX = pose.centerX,
                        centerY = pose.centerY,
                        diameter = pose.diameter,
                        scale = pose.scale,
                        itemPadding = metrics.itemPadding,
                        ringProgress = ringProgress,
                        contentAlpha = contentAlpha,
                        shimmerAngleDegrees = shimmerAngle,
                        glowAlphaPercent = shimmer.glowAlphaPercent,
                        glowRadiusPercent = shimmer.glowRadiusPercent,
                        arcAlphaPercent = shimmer.arcAlphaPercent,
                        arcWidthPercent = shimmer.arcWidthPercent,
                        arcGapPercent = shimmer.arcGapPercent,
                    )
                } else {
                    null
                }
            if (shimmerFrame != null) {
                drawShimmerGlow(shimmerFrame, pose.centerX, pose.centerY, ringProgress, contentAlpha)
            }
            if (index < state.catalog.radialApps.size) {
                images.getOrNull(index)?.let { image ->
                    drawSystemImage(image.icon, pose.centerX, pose.centerY, pose.diameter, contentAlpha)
                }
            } else {
                drawMoreItem(pose.centerX, pose.centerY, pose.diameter * morePlateScale, contentAlpha, colors)
            }
            if (shimmerFrame != null) {
                drawShimmerTrail(shimmerFrame, pose.centerX, pose.centerY)
            }
            // 左右菜单的角标分别位于左下角、右下角，避开相邻图标，不参与圆形裁剪。
            images.getOrNull(index)?.let { image ->
                image.badge?.let { badge ->
                    drawBadge(
                        badge,
                        pose.centerX,
                        pose.centerY,
                        pose.diameter,
                        contentAlpha,
                        horizontalOffsetFraction =
                            if (layout.side == CornerSide.Left) image.badgeLeftOffsetFraction else 0f,
                    )
                }
            }
        }
    }

    /** 系统图标：整图满径绘制，并按圆形裁剪。 */
    private fun DrawScope.drawSystemImage(
        image: ImageBitmap,
        centerX: Float,
        centerY: Float,
        size: Float,
        alpha: Float,
    ) {
        if (image.width <= 0 || image.height <= 0 || size <= 0f) return
        // 图标已在目录里裁成圆，这里整图满径绘制，不在每帧量内容包围盒。
        val aspectRatio = image.width.toFloat() / image.height
        val drawWidth = if (aspectRatio >= 1f) size else size * aspectRatio
        val drawHeight = if (aspectRatio >= 1f) size / aspectRatio else size
        val destinationSize =
            IntSize(drawWidth.roundToInt().coerceAtLeast(1), drawHeight.roundToInt().coerceAtLeast(1))
        iconClipPath.rewind()
        iconClipPath.addOval(
            Rect(centerX - size / 2f, centerY - size / 2f, centerX + size / 2f, centerY + size / 2f),
        )
        clipPath(iconClipPath) {
            drawImage(
                image = image,
                srcSize = IntSize(image.width, image.height),
                dstOffset =
                    IntOffset(
                        (centerX - destinationSize.width / 2f).roundToInt(),
                        (centerY - destinationSize.height / 2f).roundToInt(),
                    ),
                dstSize = destinationSize,
                alpha = alpha,
                filterQuality = FilterQuality.High,
            )
        }
    }
}

/** 角标：以图标尺寸绘制，按 [horizontalOffsetFraction] 整体横向平移，不参与圆形裁剪。 */
private fun DrawScope.drawBadge(
    badge: ImageBitmap,
    centerX: Float,
    centerY: Float,
    size: Float,
    alpha: Float,
    horizontalOffsetFraction: Float,
) {
    val pixels = size.roundToInt()
    if (pixels <= 0) return
    drawImage(
        image = badge,
        dstOffset =
            IntOffset(
                (centerX - pixels / 2f + pixels * horizontalOffsetFraction).roundToInt(),
                (centerY - pixels / 2f).roundToInt(),
            ),
        dstSize = IntSize(pixels, pixels),
        alpha = alpha,
        filterQuality = FilterQuality.High,
    )
}

/**
 * 「更多」入口：圆形近不透明磨砂玻璃按钮（与后台管理/底部弹层同源参数）+ 横排三点。
 *
 * 表面浅 93% #F5F6F8 / 深 92% #1E1E20 + 10% 磨砂补偿、顶部柔光/底部微暗、0.75dp 渐变内描边、
 * 柔和阴影；圆盘尺寸/三点大小与间距/位置沿用原测量比例，保持与相邻圆形图标协调。
 */
private fun DrawScope.drawMoreItem(
    centerX: Float,
    centerY: Float,
    diameter: Float,
    alpha: Float,
    colors: RadialItemColors,
) {
    val radius = diameter / 2f
    if (radius <= 0f) return
    val glass = colors.moreGlass
    val strokePx = FreeGlass.strokeWidth.toPx().coerceAtLeast(1f)
    val shadowOffset = 1.dp.toPx()
    // 柔和阴影：向下轻微偏移的柔边圆盘，让玻璃按钮从扇形图标中浮起。
    drawCircle(
        color = colors.moreShadow,
        radius = radius + shadowOffset * 0.5f,
        center = Offset(centerX, centerY + shadowOffset),
        alpha = alpha,
    )
    // 近不透明磨砂玻璃底：玻璃表面 + 10% 同色磨砂补偿。
    drawCircle(
        color = glass.surface,
        radius = radius,
        center = Offset(centerX, centerY),
        alpha = alpha,
    )
    if (glass.frost.alpha > 0f) {
        drawCircle(
            color = glass.frost,
            radius = radius,
            center = Offset(centerX, centerY),
            alpha = alpha,
        )
    }
    // 顶部柔光/底部微暗渐变覆盖在玻璃表面之上，模拟玻璃厚度。
    drawCircle(
        brush =
            Brush.verticalGradient(
                0f to glass.sheenTop,
                0.55f to glass.sheenTop.copy(alpha = 0f),
                0.70f to glass.sheenBottom.copy(alpha = 0f),
                1f to glass.sheenBottom,
                startY = centerY - radius,
                endY = centerY + radius,
            ),
        radius = radius,
        center = Offset(centerX, centerY),
        alpha = alpha,
    )
    // 0.75dp 渐变内描边：顶部亮、底部弱。
    val borderRadius = (radius - strokePx / 2f).coerceAtLeast(0f)
    if (borderRadius > 0f) {
        drawCircle(
            brush =
                Brush.verticalGradient(
                    0f to glass.strokeTop,
                    1f to glass.strokeBottom,
                    startY = centerY - radius,
                    endY = centerY + radius,
                ),
            radius = borderRadius,
            center = Offset(centerX, centerY),
            alpha = alpha,
            style = Stroke(width = strokePx),
        )
    }
    // 横排三点保持原尺寸、间距与位置。
    for (offset in -1..1) {
        drawCircle(
            color = colors.moreDot,
            radius = diameter * MORE_DOT_RADIUS_FRACTION,
            center = Offset(centerX + offset * diameter * MORE_DOT_SPACING_FRACTION, centerY),
            alpha = alpha,
        )
    }
}

/** 三点在图标自身坐标系里的半径与间距（24dp 图标放进 40dp 圆盘时的比例）。 */
private const val MORE_DOT_RADIUS_FRACTION = 1.75f / 24f * 0.6f
private const val MORE_DOT_SPACING_FRACTION = 7.125f / 24f * 0.6f

/**
 * 「更多」面板背景层的浓度时间线：原生面板退场时，背景在同一段时间里淡出。
 *
 * 背景效果挂在窗口上。不在面板退场的同一段时间里收掉，窗口移除时背景会突变。
 */
internal class CornerRadialBackdrop {
    /** 背景浓度（0..1）。 */
    private val alphaState = mutableFloatStateOf(1f)
    private var exitAnimator: ValueAnimator? = null

    /** 面板接管：背景浓度拉满。 */
    fun retain() {
        alphaState.floatValue = 1f
    }

    /** 背景退场：沿更多面板的退场曲线淡出，浓度降到阈值后归零并停止。 */
    fun beginExit() {
        exitAnimator?.cancel()
        if (!ValueAnimator.areAnimatorsEnabled()) {
            alphaState.floatValue = 0f
            return
        }
        exitAnimator =
            ValueAnimator.ofFloat(0f, 1f).apply {
                duration = EXIT_DURATION_MS
                addUpdateListener {
                    val alpha = AllAppsPanelMotion.exit(it.currentPlayTime / 1000f).alpha
                    if (alpha <= AllAppsPanelMotion.EXIT_ALPHA_THRESHOLD) {
                        alphaState.floatValue = 0f
                        cancel()
                    } else {
                        alphaState.floatValue = alpha
                    }
                }
                start()
            }
    }

    /** 停止退场动画并把背景浓度清零。 */
    fun hide() {
        cancelExit()
        alphaState.floatValue = 0f
    }

    /** 停止退场动画；正在淡出途中被重新接管或直接隐藏时调用。 */
    fun cancelExit() {
        exitAnimator?.cancel()
        exitAnimator = null
    }

    private companion object {
        /** 背景淡出的时长（毫秒）。 */
        const val EXIT_DURATION_MS = 500L
    }
}

/**
 * 菜单与图标共享屏幕比例。
 *
 * 条目数量主要改变角度；当槽位多到 84° 弧上排不下时（8 格），半径按弦长自动放大，
 * 保证图标之间始终留有 [ITEM_MIN_GAP_DP] 的缝隙。
 */
internal object RadialIconGeometry {
    private const val BASE_SHORT_EDGE_DP = 400f

    /** 基准半径：菜单布局用。 */
    internal const val BASE_RADIUS_DP = 242f

    /** 44 dp 基准；设置页「图标大小」默认值与面板图标缩放的比例基准。 */
    const val BASE_ICON_DIAMETER_DP = 44f

    private const val BASE_ITEM_PADDING_DP = 3.25f

    /** 相邻两格在圆弧上至少留这么多空隙（dp），用来反推最小半径。 */
    private const val ITEM_MIN_GAP_DP = 5f

    /**
     * 命中半径的兜底倍数（设置页没给值时才用）：2.5 倍图标直径。
     * 不做弧线收边，只要离某个图标最近且在命中半径内就选中，手指偏出弧线也能接着选。
     */
    private const val SELECTION_ENTER_FACTOR = 2.5f

    /**
     * 保持半径。0 = 没有保持圈：只要手指离「当前格圆心」比离别的格更远，立刻换格，
     * 即真正意义上的「离开圆心就换」，不做任何迟滞。
     */
    private const val SELECTION_KEEP_RADIUS_PX = 0f

    private const val ICON_MIN_DP = 24f
    private const val ICON_MAX_DP = 72f
    private const val RADIUS_PERCENT_MIN = 60f
    private const val RADIUS_PERCENT_MAX = 150f

    /**
     * [hitRadiusDp] 是设置页「命中范围」的物理 dp 值（40..220），为空时回落到
     * [SELECTION_ENTER_FACTOR] 倍图标直径的缺省口径。
     *
     * 命中半径换算用 [density] 而不是每 dp 像素数：圆环与图标都按窗口比例排布，
     * 命中圈若跟着 fitScale 缩，大屏或有安全区时会明显小于设置值。
     */
    fun fit(
        width: Float,
        height: Float,
        density: Float,
        safeInsets: OverlaySafeInsets,
        itemCount: Int,
        hitRadiusDp: Float? = null,
        /** 设置页「图标大小」；缺省用 44 dp 基准。 */
        iconSizeDp: Float = BASE_ICON_DIAMETER_DP,
        /** 设置页「菜单大小」（百分比）：左右两侧共用，100 为基准半径。 */
        radiusPercent: Float = 100f,
    ): RadialVisualMetrics {
        requireWindow(width, height)
        require(density.isFinite() && density > 0f)
        require(itemCount in 1..8)

        val usableWidth = (width - safeInsets.left - safeInsets.right).coerceAtLeast(0f)
        val usableHeight = (height - safeInsets.top - safeInsets.bottom).coerceAtLeast(0f)
        val perBaseDp = density * ((minOf(width, height) / density) / BASE_SHORT_EDGE_DP)
        val iconDp = iconSizeDp.coerceIn(ICON_MIN_DP, ICON_MAX_DP)
        // 相邻两格在圆弧上的弦长必须 ≥「图标直径 + 缝隙」，据此反推所需半径：
        // 图标变大时半径同比外推；条目变多（最多 7 个应用 + 「更多」= 8 格）时
        // 半径自动放大，否则 84° 弧上 8 个 44dp 图标会互相贴住。
        val crowdedRadiusDp = crowdingRadiusDp(iconDp, itemCount)
        val grownRadiusDp = BASE_RADIUS_DP + (iconDp - BASE_ICON_DIAMETER_DP) / 2f
        val baseRadiusDp = maxOf(grownRadiusDp, crowdedRadiusDp)
        // 「菜单大小」可以缩小，但不能小到格与格重叠。
        val scaledRadiusDp =
            baseRadiusDp * (radiusPercent.coerceIn(RADIUS_PERCENT_MIN, RADIUS_PERCENT_MAX) / 100f)
        val radiusDp = maxOf(scaledRadiusDp, crowdedRadiusDp)
        // 整段四分之一圆弧共用同一条外缘，增删条目时安全区适配就不会改半径。
        // 这条外缘把入场回摆与选中外圈都算在内；选中本身不缩放图标。
        val outerDp =
            radiusDp + iconDp * 1.05f / 2f + BASE_ITEM_PADDING_DP +
                RadialEntryMotion.HORIZONTAL_OVERSHOOT_DP
        val outerPx = outerDp * perBaseDp
        val shrink = minOf(1f, usableWidth / outerPx, usableHeight / outerPx)
        val px = perBaseDp * shrink
        val iconPx = iconDp * px
        val enterRadius =
            if (hitRadiusDp != null && hitRadiusDp > 0f) {
                hitRadiusDp * density
            } else {
                iconPx * SELECTION_ENTER_FACTOR
            }
        return RadialVisualMetrics(
            radius = radiusDp * px,
            plateDiameter = iconPx,
            iconDiameter = iconPx,
            selectionEnterRadius = enterRadius,
            selectionKeepRadius = SELECTION_KEEP_RADIUS_PX,
            itemPadding = BASE_ITEM_PADDING_DP * px,
            pixelsPerBaseDp = px,
        )
    }

    private fun requireWindow(width: Float, height: Float) {
        require(width.isFinite() && width > 0f)
        require(height.isFinite() && height > 0f)
    }

    private fun crowdingRadiusDp(iconDp: Float, itemCount: Int): Float {
        val stepRadians = RadialGeometry.SPAN_DEGREES / itemCount * PI.toFloat() / 180f
        return (iconDp + ITEM_MIN_GAP_DP) / (2f * sin(stepRadians / 2f))
    }
}
