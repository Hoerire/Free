package io.github.hoerire.free.ui.component

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.CacheDrawScope
import androidx.compose.ui.draw.DrawResult
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.IntSize
import io.github.hoerire.free.theme.FreeFloatingGlassColors
import io.github.hoerire.free.theme.FreeGlass
import io.github.hoerire.free.theme.FreeTokens
import kotlin.math.ceil
import kotlin.math.roundToInt

/** 一个视口一份显示列表。Dialog 有自己的根坐标系，不能借用页面的源。 */
internal class FreeBackdropBlurState(
    val layer: GraphicsLayer,
    val observeScroll: () -> Unit,
) {
    var sourceInRoot by mutableStateOf(Offset.Unspecified)
    var recordedSize by mutableStateOf(IntSize.Zero)
}

internal val LocalFreeBackdropBlur = compositionLocalOf<FreeBackdropBlurState?> { null }

@Composable
internal fun rememberFreeBackdropBlurState(observeScroll: () -> Unit): FreeBackdropBlurState {
    val layer = rememberGraphicsLayer()
    return remember(layer, observeScroll) { FreeBackdropBlurState(layer, observeScroll) }
}

/**
 * 这是实际列表的唯一绘制路径，不是额外截一张顶部小图。记录完整视口而非固定高度，
 * 否则场景卡/回弹下面的搜索框会取不到源，列表下半段也可能被裁掉。这里不加任何滤镜。
 */
internal fun Modifier.freeBackdropBlurSource(state: FreeBackdropBlurState, background: Color): Modifier =
    onGloballyPositioned { state.sourceInRoot = it.positionInRoot() }
        .drawWithContent {
            val viewport = IntSize(size.width.roundToInt(), size.height.roundToInt())
            if (viewport.width <= 0 || viewport.height <= 0 || state.layer.isReleased ||
                !drawContext.canvas.nativeCanvas.isHardwareAccelerated
            ) {
                state.recordedSize = IntSize.Zero
                drawContent()
                return@drawWithContent
            }
            // 消费者在自己的图层里重放，不能依赖源父级的 clipToBounds（尤其是回弹和 IME）。
            state.layer.clip = true
            state.layer.record(viewport) {
                drawRect(background.copy(alpha = 1f))
                this@drawWithContent.drawContent()
            }
            // 仅首帧/改尺寸/硬件状态变化通知消费者；滚动不回写逐帧计数器。
            state.recordedSize = viewport
            drawLayer(state.layer)
        }

/** 一次缓存一份。纹理使用缩小坐标，平移和 padding 则始终使用原始显示像素。 */
internal class GlassSample(size: Size, radiusPx: Float) {
    val scale = 4f
    val radius = radiusPx / scale
    private val margin = ceil(radius * 2f).toInt()
    val padding = margin * scale
    val textureSize = IntSize(
        ceil(size.width / scale).toInt() + 2 * margin,
        ceil(size.height / scale).toInt() + 2 * margin,
    )

    fun translationFor(offset: Offset) = Offset(padding - offset.x, padding - offset.y)
}

/** 胶囊和返回圆共用。外层轮廓只裁最终结果；滤镜永远只挂在背景小图层上。 */
@Composable
internal fun Modifier.floatingGlassSurface(shape: Shape): Modifier {
    val glass = FreeGlass.floating
    val state = LocalFreeBackdropBlur.current
    val origin = remember { mutableStateOf(Offset.Unspecified) }
    val patch = rememberGraphicsLayer()
    return clip(shape)
        .onGloballyPositioned { origin.value = it.positionInRoot() }
        .drawWithCache {
            val sample = GlassSample(size, FreeGlass.floatingBlurRadius.toPx())
            val effect = BlurEffect(sample.radius, sample.radius, TileMode.Clamp)
            floatingGlassDrawResult(glass) {
                if (state == null || state.layer.isReleased || patch.isReleased ||
                    !effect.isSupported() || !drawContext.canvas.nativeCanvas.isHardwareAccelerated
                ) return@floatingGlassDrawResult
                // 在 draw 而非 composition 观察。吸顶后坐标不变，列表/回弹仍可能只更新子 RenderNode。
                state.observeScroll()
                val source = state.sourceInRoot
                val target = origin.value
                if (!source.isSpecified || !target.isSpecified) return@floatingGlassDrawResult
                val offset = target - source
                val viewport = state.recordedSize
                if (viewport != state.layer.size || !containsGlass(viewport, offset, size)) return@floatingGlassDrawResult
                val translation = sample.translationFor(offset)
                patch.renderEffect = effect
                patch.clip = true
                patch.record(sample.textureSize) {
                    // 取样邻域跨出视口的部分也必须不透明，不能从圆角漏出清晰的列表。
                    drawRect(glass.base)
                    scale(1f / sample.scale, pivot = Offset.Zero) {
                        translate(translation.x, translation.y) { drawLayer(state.layer) }
                    }
                }
                translate(-sample.padding, -sample.padding) {
                    scale(sample.scale, pivot = Offset.Zero) { drawLayer(patch) }
                }
            }
        }
}

internal fun containsGlass(viewport: IntSize, offset: Offset, size: Size): Boolean =
    size.width > 0 && size.height > 0 && offset.x >= 0 && offset.y >= 0 &&
        offset.x + size.width <= viewport.width && offset.y + size.height <= viewport.height

/**
 * CacheDrawScope 只保存最后一个 DrawResult。底板、模糊、调和、内容、内边必须共用同一回调。
 * 背景回调仅能访问 DrawScope，不能把搜索字/放大镜/返回箭头录入模糊层。
 */
internal fun CacheDrawScope.floatingGlassDrawResult(
    glass: FreeFloatingGlassColors,
    drawBackdrop: DrawScope.() -> Unit,
): DrawResult {
    val tint = Brush.verticalGradient(
        0f to glass.tintTop, 0.22f to glass.tint, 0.64f to glass.tint, 1f to glass.tintBottom,
        endY = size.height,
    )
    val edge = Brush.verticalGradient(
        0f to glass.edgeTop, 0.5f to glass.edgeMid, 1f to glass.edgeBottom,
        endY = size.height,
    )
    val width = FreeTokens.fieldStroke.toPx().coerceAtLeast(1f)
    val inset = Offset(width / 2f, width / 2f)
    val inner = Size((size.width - width).coerceAtLeast(0f), (size.height - width).coerceAtLeast(0f))
    val corner = CornerRadius(inner.minDimension / 2f)
    val stroke = Stroke(width)
    return onDrawWithContent {
        drawRect(glass.base)
        drawBackdrop()
        drawRect(tint)
        drawContent()
        drawRoundRect(edge, topLeft = inset, size = inner, cornerRadius = corner, style = stroke)
    }
}
