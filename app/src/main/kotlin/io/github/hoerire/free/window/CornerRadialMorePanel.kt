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
import io.github.hoerire.free.ui.component.AppEntryIconShape
import io.github.hoerire.free.ui.component.FreeText
import io.github.hoerire.free.ui.theme.LocalMorePanelColors
import kotlin.math.roundToInt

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
