package io.github.hoerire.free.ui.shell

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.github.hoerire.free.theme.FreeUI
import kotlin.math.roundToInt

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
