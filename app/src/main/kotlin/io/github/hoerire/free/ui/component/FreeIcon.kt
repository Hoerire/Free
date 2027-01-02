package io.github.hoerire.free.ui.component

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.hoerire.free.theme.FreeIconSpec
import io.github.hoerire.free.theme.FreeUI
import io.github.hoerire.free.theme.IconCanvas

/**
 * 自研图标：按 [FreeIconSpec] 在 Canvas 上作画，尺寸由调用方 modifier 决定（默认 24dp）。
 */
@Composable
internal fun FreeIcon(
    spec: FreeIconSpec,
    contentDescription: String? = null,
    modifier: Modifier = Modifier,
    tint: Color = FreeUI.colors.labelPrimary,
    /** 非空时强制所有图形使用同一颜色（禁用态灰化图标），优先于图标显式颜色。 */
    forceColor: Color? = null,
    /** false 时强制使用 FreeIcons 自绘矢量，不加载官方系统图标（底栏等需要统一描边风格/纯主题着色的场景）。 */
    useSystemIcon: Boolean = true,
) {
    val context = LocalContext.current
    val systemIcon =
        remember(spec, useSystemIcon) {
            // 有系统同款矢量时优先复用；官方原色图标保留原色，单色矢量按主题语义色 tint；
            // 找不到可用系统资源时回退 FreeIcons 自绘矢量。useSystemIcon=false 时始终走自绘。
            if (useSystemIcon) SystemIconLoader.load(context, spec) else null
        }
    Canvas(modifier = if (modifier == Modifier) Modifier.size(24.dp) else modifier) {
        var systemDrawn = false
        if (systemIcon != null) {
            val drawable = systemIcon.drawable
            // 直接绘制系统矢量 Drawable 到目标像素尺寸，保持矢量清晰不预栅格化。
            systemDrawn =
                try {
                    val forcedTint =
                        forceColor ?: if (systemIcon.keepOfficialColors) null else tint
                    if (forcedTint != null) {
                        drawable.setTint(forcedTint.toArgb())
                    } else {
                        // 官方原色图标（如 ColorOS 通知铃铛 #0080FF + 40% 浅蓝圆点）：清除 tint，
                        // 保留官方配色与 fillAlpha，不再被语义色板统一压灰。
                        drawable.setTintList(null)
                    }
                    val width = size.width
                    val height = size.height
                    val intrinsicWidth = drawable.intrinsicWidth
                    val intrinsicHeight = drawable.intrinsicHeight
                    if (intrinsicWidth > 0 && intrinsicHeight > 0 && intrinsicWidth != intrinsicHeight) {
                        // 非正方形系统矢量按固有比例居中绘制，避免被强行拉成正方形导致变形发糊。
                        val fitScale = minOf(width / intrinsicWidth, height / intrinsicHeight)
                        val drawnWidth = intrinsicWidth * fitScale
                        val drawnHeight = intrinsicHeight * fitScale
                        val left = ((width - drawnWidth) / 2f).toInt()
                        val top = ((height - drawnHeight) / 2f).toInt()
                        drawable.setBounds(
                            left,
                            top,
                            (left + drawnWidth + 0.5f).toInt().coerceAtLeast(left + 1),
                            (top + drawnHeight + 0.5f).toInt().coerceAtLeast(top + 1),
                        )
                    } else {
                        drawable.setBounds(
                            0,
                            0,
                            (width + 0.5f).toInt().coerceAtLeast(1),
                            (height + 0.5f).toInt().coerceAtLeast(1),
                        )
                    }
                    drawable.draw(drawContext.canvas.nativeCanvas)
                    true
                } catch (_: Throwable) {
                    false
                }
        }
        if (!systemDrawn) {
            val scale = size.minDimension / 24f
            val paint: IconCanvas.() -> Unit = spec.draw
            with(IconCanvas(this, tint, scale, forceColor)) { paint() }
        }
    }
}
