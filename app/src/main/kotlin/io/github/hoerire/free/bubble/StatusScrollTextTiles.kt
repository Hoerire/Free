package io.github.hoerire.free.bubble

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.os.SystemClock
import android.text.TextPaint
import io.github.hoerire.free.logic.StatusScrollTextLayout
import io.github.hoerire.free.log.ModuleLog

/**
 * 滚动通知静态显示时文字的位图切片缓存。
 *
 * 不滚动的短通知每帧只对可见的一两片做 drawBitmap，不再逐帧走字形排版。
 * 位图用到才生成：整条文本一次铺满二十多张位图会在主线程上造成一次可见停顿。
 * 文本、字号、颜色、高度、字体任一变化都会使缓存失效，旧位图随之回收。
 */
internal class StatusScrollTextTiles {
    private var tiles: Array<Bitmap?> = emptyArray()
    private var rasterSource: String = ""
    private var rasterTextSize = -1f
    private var rasterColor = 0
    private var rasterHeight = -1
    private var rasterTypeface: Typeface? = null

    /** 切片槽位的数量。 */
    val count: Int get() = tiles.size

    /** 第 [index] 片已经生成的位图；尚未生成或下标越界时为 null。 */
    fun tileAt(index: Int): Bitmap? = tiles.getOrNull(index)

    /**
     * 准备切片槽位（不分配位图）；返回 false 表示这一帧不走切片。
     *
     * 懒测量的长通知只画可视段，不走切片：整条预渲染要在首帧一次铺二十多张位图，
     * 正是起滚瞬间卡顿的来源。
     */
    fun prepare(
        lazyWidths: Boolean,
        text: String,
        paint: TextPaint,
        height: Int,
        textWidth: Float,
    ): Boolean {
        if (lazyWidths) {
            if (tiles.isNotEmpty()) recycle()
            return false
        }
        val valid =
            tiles.isNotEmpty() && rasterSource == text &&
                rasterTextSize == paint.textSize && rasterColor == paint.color &&
                rasterHeight == height && rasterTypeface === paint.typeface
        if (valid) return true
        recycle()
        if (text.isEmpty() || height <= 0 || textWidth <= 0f) return false
        val count = TextRasterTiles.tileCount(textWidth)
        if (count <= 0) return false
        tiles = arrayOfNulls(count)
        rasterSource = text
        rasterTextSize = paint.textSize
        rasterColor = paint.color
        rasterHeight = height
        rasterTypeface = paint.typeface
        return true
    }

    /**
     * 取第 [index] 片：用到才生成，之后复用。
     *
     * 位图分配失败时返回 null，滚动条据此退回逐帧绘制文字，保证文字不消失。
     */
    fun obtain(index: Int, text: String, textWidth: Float, height: Int, paint: TextPaint): Bitmap? {
        tiles.getOrNull(index)?.let { return it }
        if (index < 0 || index >= tiles.size) return null
        val width = TextRasterTiles.tileWidth(textWidth, index)
        if (width <= 0) return null
        val started = SystemClock.uptimeMillis()
        val bmp =
            runCatching { Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888) }
                .getOrNull()
                ?: return null
        val rasterPaint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = paint.color
                textSize = paint.textSize
                typeface = paint.typeface
            }
        val metrics = rasterPaint.fontMetrics
        val canvas = Canvas(bmp)
        canvas.translate(-(index * TextRasterTiles.TILE_PX).toFloat(), 0f)
        canvas.drawText(
            text,
            1f,
            StatusScrollTextLayout.baselineY(height, metrics.ascent, metrics.descent),
            rasterPaint,
        )
        tiles[index] = bmp
        ModuleLog.debug("BubbleNotify") {
            "STATUS_TICKER_RASTER_TILE_" + index +
                "_" + (SystemClock.uptimeMillis() - started) + "ms"
        }
        return bmp
    }

    private fun recycle() {
        for (tile in tiles) tile?.let { runCatching { it.recycle() } }
        tiles = emptyArray()
    }
}
