package io.github.hoerire.free.hook

import android.content.Context
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import io.github.hoerire.free.logic.MonoIconGeometry
import io.github.hoerire.free.logic.MonoIconGlyphMask
import io.github.hoerire.free.logic.MonoIconLogic

/**
 * 通知图标单色化的位图与 drawable 处理：drawable → 像素、alpha 掩码 → 单色位图、
 * 超采样位图 → 目标画布。
 *
 * 只做图形变换，不选择候选：候选顺序在 [NotificationIconMonoExtractor] 与
 * [NotificationIconMonoAppIconRenderer]，像素级判定在 logic/ 的 MonoIcon* 对象里。
 */
internal class NotificationIconMonoBitmaps {

    /**
     * 把一张 Drawable（完整应用图标 / 自适应前景层）渲染成 canvas×canvas 像素。
     *
     * 先用克隆件清掉 tint / colorFilter 绘制，保证拿到的是原始图案；克隆件画不出可见像素时
     * 改为直接绘制原图（绘制期间临时改 bounds）。
     */
    fun renderAppIconDrawablePixels(
        context: Context,
        drawable: Drawable,
        canvas: Int,
    ): IntArray? {
        val cloned =
            runCatching { renderDrawable(drawable, context.resources, canvas, canvas) }.getOrNull()
        if (cloned != null && MonoIconGeometry.hasAnyVisiblePixel(cloned)) return cloned
        return runCatching { renderLayer(drawable, canvas) }.getOrNull()
    }

    /** 把给定的 drawable 克隆后画到 width×height 像素数组（清掉 tint/colorFilter）。 */
    private fun renderDrawable(
        source: Drawable,
        resources: Resources,
        width: Int,
        height: Int,
    ): IntArray? {
        val probe =
            runCatching { source.constantState?.newDrawable(resources)?.mutate() }.getOrNull()
                ?: return null
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val targetCanvas = Canvas(bitmap)
        val oldBounds = probe.copyBounds()
        try {
            probe.setTintList(null)
            probe.setTintMode(null)
            probe.setColorFilter(null)
            probe.setBounds(0, 0, width, height)
            probe.draw(targetCanvas)
        } finally {
            probe.bounds = oldBounds
        }
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        bitmap.recycle()
        return pixels
    }

    /** 直接画一个 drawable（不改它的 tint，只在绘制期间临时设 bounds）。 */
    private fun renderLayer(drawable: Drawable, size: Int): IntArray? {
        if (size <= 0) return null
        return runCatching {
            val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val oldBounds = drawable.copyBounds()
            try {
                drawable.setBounds(0, 0, size, size)
                drawable.draw(canvas)
            } finally {
                drawable.bounds = oldBounds
            }
            val pixels = IntArray(size * size)
            bitmap.getPixels(pixels, 0, size, 0, 0, size, size)
            bitmap.recycle()
            pixels
        }.getOrNull()
    }

    /**
     * 多色不透明底板前景 → 线稿位图。
     *
     * 只认 [MonoIconLogic.extractPlateInkMask] 判定命中的前景（浅色 / 有彩度的不透明底板 +
     * 深色线稿）；不命中返回 null，QQ / 豆包 / 番茄这类常规 alpha 剪影图标继续走后续候选。
     */
    fun plateInkBitmap(
        pixels: IntArray,
        width: Int,
        height: Int,
        color: Int,
        canvas: Int,
        targetHeight: Int = 0,
    ): Bitmap? {
        val mask = MonoIconLogic.extractPlateInkMask(pixels, width, height) ?: return null
        if (MonoIconLogic.isBackdropPlateMask(mask, width, height)) return null
        val painted = paint(mask, width, height, color, canvas, targetHeight) ?: return null
        return painted.takeIf { hasVisiblePixels(it) }
    }

    /** 区域生长去底后上色；掩码是整块底板或没有墨迹时返回 null。 */
    fun glyph(
        pixels: IntArray,
        width: Int,
        height: Int,
        color: Int,
        canvas: Int,
        fillHoles: Boolean = false,
        targetHeight: Int = 0,
    ): Bitmap? {
        val mask = MonoIconGlyphMask.glyphMask(pixels, width, height, fillHoles) ?: return null
        if (MonoIconLogic.isBackdropPlateMask(mask, width, height)) return null
        return paint(mask, width, height, color, canvas, targetHeight)
    }

    /**
     * 照片式：去掉近白底板后按亮度映射 alpha，人像 / 照片类图标靠它保住长相。
     *
     * 近白底板的判定在 [MonoIconLogic.extractStencilMask]；这里只负责填孔、
     * 整块底板校验、上色和缩放。
     */
    fun stencil(
        pixels: IntArray,
        width: Int,
        height: Int,
        color: Int,
        canvas: Int,
        fillHoles: Boolean = false,
        targetHeight: Int = 0,
    ): Bitmap? {
        // 近白底板的判定（只把三个通道都接近纯白的像素当底板，饱和亮色保留）在
        // MonoIconLogic；这里只负责填孔校验、上色和缩放。
        val inkMask = MonoIconLogic.extractStencilMask(pixels, width, height) ?: return null
        if (fillHoles) {
            // 需要实心剪影时：被线条包住的白色细节填实，外部白底（与边缘连通）保持透明。
            MonoIconLogic.fillEnclosedTransparent(inkMask, width, height)
        }
        // 整块底板（圆角方形 / 圆形、横纵铺满画布）转 alpha 后仍是整块图形，必须拦掉；
        // 普通实心图案（盾牌 / 圆徽标）在画布内留有边距，不应被误判为底板。
        if (MonoIconLogic.isBackdropPlateMask(inkMask, width, height)) return null
        val out = IntArray(inkMask.size)
        val colorAlpha = Color.alpha(color)
        val rgb = color and 0x00FFFFFF
        for (index in inkMask.indices) {
            val alpha = inkMask[index]
            if (alpha <= MonoIconLogic.TRANSPARENT_ALPHA) continue
            out[index] = ((alpha * colorAlpha / 255) shl 24) or rgb
        }
        val source = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        source.setPixels(out, 0, width, 0, 0, width, height)
        return fit(source, canvas, targetHeight)
    }

    /** 把 alpha 掩码按目标色上色，并把图形包围盒等比铺进固定画布；掩码没有墨迹时返回 null。 */
    fun paint(
        mask: IntArray,
        width: Int,
        height: Int,
        color: Int,
        canvas: Int,
        targetHeight: Int = 0,
    ): Bitmap? {
        // 没有墨迹的掩码不出图。
        if (MonoIconGeometry.maskBounds(mask, width, height) == null) return null
        // 统一上色：可见像素 RGB 恒为目标 tint（绝不出灰色 RGB），alpha 保留掩码细节。
        val out = MonoIconLogic.tintMask(mask, color)
        val source = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        source.setPixels(out, 0, width, 0, 0, width, height)
        return fit(source, canvas, targetHeight)
    }

    /**
     * 等比铺满固定画布：所有图标落屏大小一致。
     *
     * 图形整体没有可见像素时回收 [source] 并返回 null；缩放与居中的计算见
     * [MonoIconGeometry.planFit]。
     */
    fun fit(source: Bitmap, canvas: Int, targetHeight: Int = 0): Bitmap? {
        val width = source.width
        val height = source.height
        val pixels = IntArray(width * height)
        source.getPixels(pixels, 0, width, 0, 0, width, height)
        val bounds = MonoIconGeometry.argbBounds(pixels, width, height, alpha = 0)
        if (bounds == null) {
            source.recycle()
            return null
        }
        val plan = MonoIconGeometry.planFit(bounds.width, bounds.height, canvas, targetHeight)
        val out = Bitmap.createBitmap(canvas, canvas, Bitmap.Config.ARGB_8888)
        Canvas(out).drawBitmap(
            source,
            Rect(bounds.left, bounds.top, bounds.right + 1, bounds.bottom + 1),
            android.graphics.RectF(
                plan.offsetX,
                plan.offsetY,
                plan.offsetX + plan.drawWidth,
                plan.offsetY + plan.drawHeight,
            ),
            Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG),
        )
        source.recycle()
        return out
    }

    /**
     * 把原图标转成单色剪影（亮度映射成 alpha，统一用当前目标 tint 上色），
     * 保留原图长相且不输出灰阶外观：状态栏里所有通知图标都是同一种纯色风格。
     *
     * 抠不到主体的图标（照片式 launcher 图）不逐个适配，直接以中灰为轴拉高对比（1.55）
     * 后按亮度生成掩码：暗色页面（亮 tint）以亮度作 alpha，亮色页面（深 tint）取反作 alpha，
     * 与灰度相对背景的可见度一致；掩码映射见 [MonoIconLogic.grayscaleAlphaMask]。
     */
    fun grayscale(
        pixels: IntArray,
        width: Int,
        height: Int,
        canvas: Int,
        color: Int,
        pkg: String? = null,
        targetHeight: Int = 0,
    ): Bitmap? {
        if (width <= 0 || height <= 0) return null
        val mask = MonoIconLogic.grayscaleAlphaMask(pixels, color, pkg) ?: return null
        return paint(mask, width, height, color, canvas, targetHeight)
    }

    /** 统一占位图形：一个气泡（圆形 + 左下小尾巴）。 */
    fun bubble(color: Int, canvas: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(canvas, canvas, Bitmap.Config.ARGB_8888)
        val path = Path()
        val centerX = canvas * 0.53f
        val centerY = canvas * 0.44f
        val radius = canvas * 0.40f
        path.addCircle(centerX, centerY, radius, Path.Direction.CW)
        val tail = Path()
        tail.moveTo(centerX - radius * 0.62f, centerY + radius * 0.62f)
        tail.lineTo(centerX - radius * 1.05f, centerY + radius * 1.22f)
        tail.lineTo(centerX - radius * 0.10f, centerY + radius * 0.92f)
        tail.close()
        path.op(tail, Path.Op.UNION)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = color
        Canvas(bitmap).drawPath(path, paint)
        return bitmap
    }

    /**
     * 把超采样结果按整数倍做预乘 alpha 方框下采样，并把密度对齐到当前屏幕，避免
     * BitmapDrawable 再做一次密度 / 双线性缩放造成锯齿或发虚。状态栏、滚动通知、息屏显示共用。
     */
    fun downsampleToCanvas(
        source: Bitmap,
        targetCanvas: Int,
        factor: Int,
        resources: Resources,
    ): Bitmap? {
        val width = source.width
        val height = source.height
        if (width <= 0 || height <= 0) {
            source.recycle()
            return null
        }
        val pixels = IntArray(width * height)
        source.getPixels(pixels, 0, width, 0, 0, width, height)
        source.recycle()
        val plan = MonoIconGeometry.planDownsample(width, height, targetCanvas, factor)
        // 尺寸不匹配时 plan 不做方框下采样：renderMonoIcon 总是按 plan 输出 targetCanvas*factor，
        // 不匹配属于异常输入，保持原尺寸比缩放出错更安全。
        val outPixels: IntArray =
            if (plan.boxFilter) {
                MonoIconLogic.downsamplePremultiplied(pixels, width, height, factor)
            } else {
                pixels
            }
        val out = Bitmap.createBitmap(plan.width, plan.height, Bitmap.Config.ARGB_8888)
        out.setPixels(outPixels, 0, plan.width, 0, 0, plan.width, plan.height)
        out.density = resources.displayMetrics.densityDpi
        return out
    }

    /** 读取整张位图的 ARGB 像素。 */
    fun pixels(bitmap: Bitmap): IntArray {
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        return pixels
    }

    /** 位图上是否有得见图形：可见像素占比达到 [MonoIconGeometry.MIN_VISIBLE_PERCENT]。 */
    fun hasVisiblePixels(bitmap: Bitmap): Boolean = MonoIconGeometry.hasVisiblePixels(pixels(bitmap))

    /** 墨迹包围盒的长边占位图宽度的百分比（诊断日志用）。 */
    fun inkPercent(bitmap: Bitmap): Int =
        MonoIconGeometry.inkPercent(
            MonoIconGeometry.inkMaxDimension(pixels(bitmap), bitmap.width, bitmap.height),
            bitmap.width,
        )

    /**
     * 固有尺寸固定为位图尺寸的 BitmapDrawable。
     *
     * 显式开启滤波 / 抖动，并让 Bitmap 密度与目标屏幕一致，避免系统再按密度做一次
     * 额外缩放导致边缘发虚或锯齿。
     */
    class SizedBitmapDrawable(
        res: Resources,
        bitmap: Bitmap,
        private val fixedWidth: Int,
        private val fixedHeight: Int,
    ) : BitmapDrawable(res, bitmap) {
        init {
            isFilterBitmap = true
            bitmap.density = res.displayMetrics.densityDpi
            setTargetDensity(res.displayMetrics)
        }

        override fun getIntrinsicWidth(): Int = fixedWidth

        override fun getIntrinsicHeight(): Int = fixedHeight
    }
}
