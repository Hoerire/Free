package io.github.hoerire.free.bubble

import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient

/**
 * 玻璃气泡的壳体绘制。
 *
 * 主气泡（[BubbleSurfaceView]）与展开后的那一排（[BubbleStackOverlay]）共用这一份实现，
 * 展开列表里的每一颗才会跟着「气泡大小 / 深色模式」走，而不是另一种扁平圆形。
 *
 * 所有几何都以 [BubbleGeometry.CORE_RADIUS_DP] 的设计半径为单位、画在以 (0,0) 为中心的
 * 坐标系里；调用方给出实际半径，内部整体等比缩放，因此任何尺寸下比例都与主气泡一致。
 */
internal class BubbleGlass(context: Context) {
    private val density = context.resources.displayMetrics.density
    private val darkMode = (context.resources.configuration.uiMode and
        Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    private val coreRadius = dp(BubbleGeometry.CORE_RADIUS_DP)

    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val corePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val highlightPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val refractionPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    // 静态色散描边用来近似玻璃色散：既不采样浮层背后的画面，也不跑实时模糊效果。
    private val dispersionPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val clip = Path()
    private val highlightArc = RectF()

    private val shadowGradient = RadialGradient(
        0f,
        dp(3f).toFloat(),
        (coreRadius + dp(7f)).toFloat(),
        if (darkMode) Color.argb(105, 0, 0, 0) else Color.argb(76, 0, 0, 0),
        Color.TRANSPARENT,
        Shader.TileMode.CLAMP,
    )

    private val coreGradient = RadialGradient(
        -dp(7f).toFloat(),
        -dp(8f).toFloat(),
        coreRadius * 1.35f,
        if (darkMode) Color.argb(125, 133, 171, 194) else Color.argb(122, 255, 255, 255),
        if (darkMode) Color.argb(90, 45, 65, 79) else Color.argb(68, 226, 234, 242),
        Shader.TileMode.CLAMP,
    )

    private val refractionGradient = RadialGradient(
        -dp(9f).toFloat(),
        -dp(11f).toFloat(),
        coreRadius * 1.28f,
        Color.argb(66, 255, 255, 255),
        Color.argb(18, 176, 216, 238),
        Shader.TileMode.CLAMP,
    )

    private val glassEdgeGradient = SweepGradient(
        0f,
        0f,
        intArrayOf(
            Color.argb(if (darkMode) 110 else 135, 255, 255, 255),
            Color.argb(if (darkMode) 72 else 92, 170, 220, 242),
            Color.argb(if (darkMode) 58 else 78, 225, 192, 220),
            Color.argb(if (darkMode) 110 else 135, 255, 255, 255),
        ),
        null,
    )

    init {
        ringPaint.style = Paint.Style.STROKE
        ringPaint.strokeWidth = dp(1.5f).toFloat()
        ringPaint.color = if (darkMode) {
            Color.argb(190, 154, 193, 214)
        } else {
            Color.argb(185, 224, 244, 255)
        }
        highlightPaint.style = Paint.Style.STROKE
        highlightPaint.strokeWidth = dp(1.2f).toFloat()
        highlightPaint.strokeCap = Paint.Cap.ROUND
        highlightArc.set(
            (-coreRadius + dp(4f)).toFloat(),
            (-coreRadius + dp(4f)).toFloat(),
            (coreRadius - dp(4f)).toFloat(),
            (coreRadius - dp(4f)).toFloat(),
        )
    }

    /**
     * 壳体：阴影、半透明玻璃核心、描边与磨砂折射。
     *
     * 图标画在 [drawShell] 与 [drawHighlight] 之间，让边缘高光压在图标之上。
     */
    fun drawShell(canvas: Canvas, cx: Float, cy: Float, radius: Float) {
        if (radius <= 0f) return
        val checkpoint = canvas.save()
        canvas.translate(cx, cy)
        val scale = radius / coreRadius
        canvas.scale(scale, scale)

        shadowPaint.shader = shadowGradient
        canvas.drawCircle(0f, dp(3f).toFloat(), (coreRadius + dp(7f)).toFloat(), shadowPaint)

        // 半透明玻璃核心：径向渐变让气泡保持通透。
        corePaint.shader = coreGradient
        canvas.drawCircle(0f, 0f, coreRadius.toFloat(), corePaint)
        canvas.drawCircle(0f, 0f, (coreRadius - dp(1f)).toFloat(), ringPaint)

        drawRefraction(canvas)
        canvas.restoreToCount(checkpoint)
    }

    /** 左上边缘的高光弧；画在图标之后，气泡才读起来像玻璃。 */
    fun drawHighlight(canvas: Canvas, cx: Float, cy: Float, radius: Float) {
        if (radius <= 0f) return
        val checkpoint = canvas.save()
        canvas.translate(cx, cy)
        val scale = radius / coreRadius
        canvas.scale(scale, scale)
        highlightPaint.color = Color.argb(145, 255, 255, 255)
        canvas.drawArc(highlightArc, 205f, 74f, false, highlightPaint)
        canvas.restoreToCount(checkpoint)
    }

    /** 画在半透明核心之上的磨砂折射与边缘色散。 */
    private fun drawRefraction(canvas: Canvas) {
        val radius = coreRadius.toFloat()
        val checkpoint = canvas.save()
        clip.reset()
        clip.addCircle(0f, 0f, radius - dp(2f), Path.Direction.CW)
        canvas.clipPath(clip)
        val bulge = 1.13f
        canvas.translate(-dp(3.2f).toFloat(), -dp(2.4f).toFloat())
        canvas.scale(bulge, 0.91f, 0f, 0f)
        refractionPaint.shader = refractionGradient
        canvas.drawCircle(0f, 0f, radius, refractionPaint)
        refractionPaint.style = Paint.Style.STROKE
        refractionPaint.strokeWidth = dp(3.2f).toFloat()
        refractionPaint.shader = null
        refractionPaint.color = Color.argb(34, 255, 255, 255)
        canvas.drawOval(
            -radius * 0.78f, -radius * 0.68f,
            radius * 0.82f, radius * 0.72f, refractionPaint,
        )
        refractionPaint.style = Paint.Style.FILL
        dispersionPaint.style = Paint.Style.STROKE
        dispersionPaint.strokeCap = Paint.Cap.ROUND
        dispersionPaint.isAntiAlias = true
        dispersionPaint.shader = glassEdgeGradient
        dispersionPaint.color = Color.WHITE
        dispersionPaint.strokeWidth = dp(1.15f).toFloat()
        canvas.drawCircle(0f, 0f, radius - dp(0.7f), dispersionPaint)
        dispersionPaint.shader = null
        canvas.restoreToCount(checkpoint)
    }

    private fun dp(value: Float): Int = Math.round(value * density)
}
