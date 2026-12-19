package io.github.hoerire.free.hook

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import io.github.hoerire.free.logic.MonoIconLogic

/**
 * 通知图标字形的位图化：把 24 网格的 Path 按图形自身包围盒缩放、居中画到正方形位图，
 * 暗色页面下把 EVEN_ODD 挖出的内部孔填实。
 */
internal object NotificationIconOverrideRenderer {
    /** 高度兜底比例：正常由调用方按状态栏时钟数字的高度传入。 */
    private const val HEIGHT_FILL = 0.78f

    /**
     * 把字形画进画布：按**图形自身包围盒**高度对齐（高度由调用方传入，与状态栏时钟
     * 数字对齐，缺省时按 [HEIGHT_FILL] 兜底），宽度最多占满画布。
     * [opticalScale] 为光学标定因子：默认 1 保持满盒；Nano 传 NotificationIconOverrides.NANO_OPTICAL_SCALE
     * 把墨迹缩到约 85%，与带内边距的邻图标光学齐平（A 方案，仅 Nano）。
     */
    fun render(
        path: Path,
        color: Int,
        canvas: Int,
        targetHeight: Int = 0,
        fillEnclosedHoles: Boolean = false,
        opticalScale: Float = 1f,
    ): Bitmap {
        val bitmap = Bitmap.createBitmap(canvas, canvas, Bitmap.Config.ARGB_8888)
        val bounds = RectF()
        path.computeBounds(bounds, true)
        if (bounds.width() <= 0f || bounds.height() <= 0f) return bitmap
        val target = Canvas(bitmap)
        // 光学标定（A 方案）：高度对齐目标乘 opticalScale；默认 1 不变，仅 Nano 传 0.85。
        val heightPx = (if (targetHeight > 0) targetHeight.toFloat() else canvas * HEIGHT_FILL) * opticalScale
        // 手绘图形与自动链路同一规则：高度对齐，宽度最多占满画布。
        val scale =
            minOf(
                heightPx / bounds.height(),
                canvas.toFloat() / bounds.width(),
            )
        target.scale(scale, scale)
        target.translate(
            (canvas / scale - bounds.width()) / 2f - bounds.left,
            (canvas / scale - bounds.height()) / 2f - bounds.top,
        )
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = color
        target.drawPath(path, paint)
        if (!fillEnclosedHoles) return bitmap
        // 暗色页面：EVEN_ODD 挖空产生的内部孔填实，外部透明背景保持透明。
        val pixels = IntArray(canvas * canvas)
        bitmap.getPixels(pixels, 0, canvas, 0, 0, canvas, canvas)
        val mask = IntArray(canvas * canvas) { pixels[it] ushr 24 }
        MonoIconLogic.fillEnclosedTransparent(mask, canvas, canvas)
        val colorAlpha = (color ushr 24) and 0xFF
        val rgb = color and 0x00FFFFFF
        val out = IntArray(canvas * canvas)
        for (index in mask.indices) {
            val alpha = mask[index]
            if (alpha <= MonoIconLogic.TRANSPARENT_ALPHA) continue
            out[index] = ((alpha * colorAlpha / 255) shl 24) or rgb
        }
        val filled = Bitmap.createBitmap(canvas, canvas, Bitmap.Config.ARGB_8888)
        filled.setPixels(out, 0, canvas, 0, 0, canvas, canvas)
        bitmap.recycle()
        return filled
    }
}
