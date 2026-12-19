package io.github.hoerire.free.logic

/**
 * 通知图标各表面的超采样参数与预乘下采样（纯逻辑，不依赖 android.*，可在 JVM 单测验证）。
 *
 * 状态栏通知图标、滚动通知、息屏显示（AOD）都先在放大 [SUPERSAMPLE] 倍的画布上出图，再用
 * [downsamplePremultiplied] 缩回目标尺寸；各表面的渲染参数由 [planMonoIconSurface] 换算。
 * 位图的绘制由 hook 层完成，本对象只做数值换算与像素数组运算。
 */
internal object MonoIconSupersampling {
    /**
     * 统一图标渲染的超采样倍数：状态栏通知图标、滚动通知、AOD 等所有表面都先在
     * canvas × SUPERSAMPLE 的画布上出图，再做预乘 alpha 方框下采样回目标尺寸。
     */
    const val SUPERSAMPLE = 3

    /**
     * 按表面尺寸换算渲染参数：画布至少 1 像素，给出目标高度时限制在画布尺寸以内。
     * 返回类型沿用入口的嵌套类 [MonoIconLogic.MonoIconSurface]。
     */
    fun planMonoIconSurface(
        canvasPx: Int,
        targetHeightPx: Int = 0,
        supersample: Int = SUPERSAMPLE,
    ): MonoIconLogic.MonoIconSurface {
        val safeFactor = supersample.coerceAtLeast(1)
        val safeCanvas = canvasPx.coerceAtLeast(1)
        val safeTarget =
            if (targetHeightPx > 0) targetHeightPx.coerceAtMost(safeCanvas) else 0
        return MonoIconLogic.MonoIconSurface(safeCanvas, safeTarget, safeFactor)
    }

    /**
     * 按整数倍做 3×3（或 factor×factor）区域平均下采样，保留 alpha 抗锯齿。
     *
     * 使用预乘 alpha 求平均：否则半透明像素的 RGB 会混入透明像素的黑色，边缘出现暗边/
     * 毛边。返回新数组，宽高必须能被 [factor] 整除；不满足时原样返回。
     */
    fun downsamplePremultiplied(
        pixels: IntArray,
        width: Int,
        height: Int,
        factor: Int,
    ): IntArray {
        if (factor <= 1 || width <= 0 || height <= 0) return pixels
        if (pixels.size < width * height) return pixels
        if (width % factor != 0 || height % factor != 0) return pixels
        val outW = width / factor
        val outH = height / factor
        val out = IntArray(outW * outH)
        val count = factor * factor
        for (oy in 0 until outH) {
            for (ox in 0 until outW) {
                var sumA = 0L
                var sumR = 0L
                var sumG = 0L
                var sumB = 0L
                for (dy in 0 until factor) {
                    val row = (oy * factor + dy) * width + ox * factor
                    for (dx in 0 until factor) {
                        val pixel = pixels[row + dx]
                        val alpha = (pixel ushr 24) and 0xFF
                        if (alpha == 0) continue
                        sumA += alpha
                        sumR += ((pixel shr 16) and 0xFF).toLong() * alpha
                        sumG += ((pixel shr 8) and 0xFF).toLong() * alpha
                        sumB += (pixel and 0xFF).toLong() * alpha
                    }
                }
                if (sumA == 0L) continue
                val outA = (sumA / count).toInt().coerceIn(0, 255)
                if (outA == 0) continue
                val outR = (sumR / sumA).toInt().coerceIn(0, 255)
                val outG = (sumG / sumA).toInt().coerceIn(0, 255)
                val outB = (sumB / sumA).toInt().coerceIn(0, 255)
                out[oy * outW + ox] = (outA shl 24) or (outR shl 16) or (outG shl 8) or outB
            }
        }
        return out
    }
}
