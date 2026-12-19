package io.github.hoerire.free.bubble

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.view.View
import android.view.animation.DecelerateInterpolator
import io.github.hoerire.free.logic.BubbleSurfaceCurves
import io.github.hoerire.free.logic.BubbleSurfaceGeometry

/**
 * 气泡的绘制，以及通知图标与角标的过渡：玻璃壳体、通知图标、未读数量徽标、应用角标与色散碎片。
 *
 * 全部在未缩放的 92dp 设计空间里布局，入口处按气泡缩放统一缩放一次，玻璃核心、通知图标、
 * 应用角标与装饰在任何气泡尺寸下才保持等比。图标与角标的过渡由本类自己的 ValueAnimator 驱动，
 * 每推进一帧只触发重绘，不改写视图的透明度与缩放。
 *
 * @param view 被绘制的宿主视图；过渡动画通过它触发重绘。
 * @param density 像素密度读取口；换算 dp 尺寸时按需读取。
 * @param iconScale 通知图标的半径缩放（1.0 对应 20dp）。
 * @param badgeSizeScale 角标缩放（1.0 对应 16dp；应用角标边长与未读数量徽标外径共用这一缩放）。
 */
internal class BubbleSurfacePainter(
    private val view: View,
    private val state: BubbleSurfaceState,
    private val density: () -> Float,
    private var iconScale: Float,
    private var badgeSizeScale: Float,
) {
    /** 玻璃壳体：与展开列表共用同一份绘制实现。 */
    private val glass = BubbleGlass(view.context)
    private val burstPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val badgeShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val badgeCorePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val badgeRingPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val badgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val badgeTextOutlinePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val appBadgePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val appBadgeRingPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val iconBounds = Rect()
    private val iconClip = Path()
    private val coreClip = Path()

    private var notificationIcon: Drawable? = null

    /** 图标切换的出场与入场图标；两者都非空时处于切换过渡中。 */
    private var outgoingIcon: Drawable? = null
    private var incomingIcon: Drawable? = null

    /** 图标切换进度：0 为只有旧图标，1 为切换完成。 */
    private var iconTransition = 1f
    private var iconAnimator: ValueAnimator? = null

    /** 未读数量徽标在展开列表期间的缩放：展开时缩到 0，收起时回到 1。 */
    private var badgeScale = 1f
    private var badgeAnimator: ValueAnimator? = null
    private var stackedCount = 0

    private var appBadgeIcon: Drawable? = null

    /** 应用角标的出现进度：0 为不显示，1 为满尺寸。 */
    private var appBadgeScale = 0f
    private var appBadgeAnimator: ValueAnimator? = null

    private val bursting: Boolean get() = state.bursting
    private val dockedEdge: Int get() = state.dockedEdge

    init {
        val badgeColors = BubbleStackBadgePalette.colors(state.darkMode)
        badgeRingPaint.style = Paint.Style.STROKE
        badgeRingPaint.strokeWidth = dp(1f).toFloat()
        badgeRingPaint.color = badgeColors.ring
        badgeTextPaint.textAlign = Paint.Align.CENTER
        badgeTextPaint.typeface = Typeface.create("sans-serif", Typeface.BOLD)
        // 圆面始终是浅色渐变，文字必须保持深色；跟随深色模式切浅色会变成白字白底。
        badgeTextPaint.color = badgeColors.text
        badgeTextOutlinePaint.textAlign = Paint.Align.CENTER
        badgeTextOutlinePaint.typeface = Typeface.create("sans-serif", Typeface.BOLD)
        badgeTextOutlinePaint.style = Paint.Style.STROKE
        badgeTextOutlinePaint.strokeWidth = dp(1.4f).toFloat()
        badgeTextOutlinePaint.color = badgeColors.textOutline
        appBadgePaint.color = if (state.darkMode) {
            Color.argb(235, 12, 20, 27)
        } else {
            Color.argb(220, 34, 48, 60)
        }
        appBadgeRingPaint.style = Paint.Style.STROKE
        appBadgeRingPaint.strokeWidth = dp(0.85f).toFloat()
        appBadgeRingPaint.color = if (state.darkMode) {
            Color.argb(230, 18, 24, 30)
        } else {
            Color.argb(235, 255, 255, 255)
        }
    }

    /** 直接替换通知图标，取消进行中的切换过渡。 */
    fun setIcon(icon: Drawable?) {
        iconAnimator?.cancel()
        outgoingIcon = null
        incomingIcon = null
        iconTransition = 1f
        notificationIcon = icon
        view.invalidate()
    }

    /** 换成新的通知图标并播放交叉过渡；还没有图标或尚未挂出时直接替换。 */
    fun setIconAnimated(nextIcon: Drawable?) {
        if (nextIcon == null) return
        if (notificationIcon == null || !state.attached) {
            setIcon(nextIcon)
            return
        }
        iconAnimator?.cancel()
        outgoingIcon = notificationIcon
        incomingIcon = nextIcon
        iconTransition = 0f
        val animator = ValueAnimator.ofFloat(0f, 1f)
        animator.duration = 320L
        animator.interpolator = DecelerateInterpolator(1.35f)
        animator.addUpdateListener { a ->
            iconTransition = a.animatedValue as Float
            view.invalidate()
        }
        animator.addListener(object : AnimatorListenerAdapter() {
            private var canceled = false

            override fun onAnimationCancel(animation: Animator) {
                canceled = true
            }

            override fun onAnimationEnd(animation: Animator) {
                if (!canceled) notificationIcon = nextIcon
                outgoingIcon = null
                incomingIcon = null
                iconTransition = 1f
                iconAnimator = null
                view.invalidate()
            }
        })
        iconAnimator = animator
        animator.start()
    }

    /** 设置实时变化时同步通知图标的大小。 */
    fun applyIconScale(nextIcon: Float) {
        if (nextIcon != iconScale) {
            iconScale = nextIcon
            view.invalidate()
        }
    }

    /** 更换应用角标；已有角标时直接满尺寸显示（不重播缩放动画），首次出现或移除才做过渡。 */
    fun setAppBadge(nextIcon: Drawable?) {
        appBadgeAnimator?.cancel()
        appBadgeIcon = nextIcon
        if (nextIcon != null && appBadgeScale > 0.999f) {
            appBadgeScale = 1f
            view.invalidate()
            return
        }
        val start = appBadgeScale
        val animator = ValueAnimator.ofFloat(start, if (nextIcon == null) 0f else 1f)
        animator.duration = 220L
        animator.interpolator = DecelerateInterpolator(1.5f)
        animator.addUpdateListener { a ->
            appBadgeScale = a.animatedValue as Float
            view.invalidate()
        }
        appBadgeAnimator = animator
        animator.start()
    }

    /** 设置实时变化时同步「角标大小」，未读数量徽标与应用角标立即重绘。 */
    fun applyBadgeSizeScale(next: Float) {
        if (next == badgeSizeScale) return
        badgeSizeScale = next
        view.invalidate()
    }

    /** 未读数量徽标显示的条目数；不大于零时不绘制徽标。 */
    fun setStackCount(count: Int) {
        stackedCount = Math.max(0, count)
        view.invalidate()
    }

    /** 未读数量徽标的展开与收起过渡：展开时缩到 0，收起时回到 1。 */
    fun animateStackBadge(expanded: Boolean) {
        badgeAnimator?.cancel()
        val start = badgeScale
        val animator = ValueAnimator.ofFloat(0f, 1f)
        animator.duration = if (expanded) 190L else 240L
        animator.addUpdateListener { a ->
            badgeScale = BubbleSurfaceCurves.stackBadgeScale(start, expanded, a.animatedValue as Float)
            view.invalidate()
        }
        badgeAnimator = animator
        animator.start()
    }

    /** 在设计空间里画出整个气泡；调用方已完成视图自身的绘制。 */
    fun draw(canvas: Canvas) {
        // 全部在未缩放的 92dp 设计空间里布局，最后按气泡缩放统一缩放一次，
        // 玻璃核心、通知图标、应用角标与装饰在任何气泡尺寸下才保持等比。
        // 窗口边长为 designSize × bubbleScale。
        val cx = state.designSize / 2f
        val cy = state.designSize / 2f
        val mainAlpha = if (bursting) BubbleSurfaceCurves.burstAlpha(state.burstProgress) else 1f
        val mainScale = if (bursting) BubbleSurfaceCurves.burstScale(state.burstProgress) else 1f
        val outer = canvas.save()
        canvas.scale(state.bubbleScale, state.bubbleScale)
        val layer = canvas.saveLayerAlpha(
            0f, 0f, state.designSize.toFloat(), state.designSize.toFloat(),
            Math.round(mainAlpha * 255f),
        )
        canvas.scale(mainScale, mainScale, cx, cy)
        drawMainBubble(canvas, cx, cy)
        canvas.restoreToCount(layer)
        drawStackBadge(canvas, cx, cy)
        drawAppBadge(canvas, cx, cy)
        if (bursting) drawBurstFragments(canvas, cx, cy)
        canvas.restoreToCount(outer)
    }

    private fun drawStackBadge(canvas: Canvas, cx: Float, cy: Float) {
        if (stackedCount <= 0 || badgeScale <= 0.001f) return
        // 未读数量徽标固定在右上角，与应用角标分开、互不重叠；圆面外径与应用角标边长
        // 同为 16dp × 缩放。贴边到右侧时水平镜像，徽标留在屏幕内侧。
        val x = stackBadgeCenterX()
        val y = cy + dp(BubbleBadgeGeometry.STACK_CENTER_OFFSET_Y_DP)
        val label = if (stackedCount > 99) "99+" else stackedCount.toString()
        val metrics = BubbleBadgeGeometry.stackBadge(label.length, badgeSizeScale)
        val radius = dp(metrics.radiusDp).toFloat()
        val shadowOffsetY = dp(metrics.shadowOffsetYDp)
        val shadowRadius = radius + dp(metrics.shadowExtraRadiusDp)
        val checkpoint = canvas.save()
        canvas.scale(badgeScale, badgeScale, x, y)
        val badgeColors = BubbleStackBadgePalette.colors(state.darkMode)
        badgeShadowPaint.shader = RadialGradient(
            x, y + shadowOffsetY, shadowRadius,
            badgeColors.shadow, Color.TRANSPARENT, Shader.TileMode.CLAMP,
        )
        badgeCorePaint.shader = RadialGradient(
            x - dp(metrics.highlightOffsetXDp), y - dp(metrics.highlightOffsetYDp),
            radius * metrics.highlightRadiusFactor,
            badgeColors.coreInner, badgeColors.coreOuter,
            Shader.TileMode.CLAMP,
        )
        badgeRingPaint.strokeWidth = dp(metrics.ringStrokeDp).toFloat()
        canvas.drawCircle(x, y + shadowOffsetY, shadowRadius, badgeShadowPaint)
        canvas.drawCircle(x, y, radius, badgeCorePaint)
        canvas.drawCircle(x, y, radius - dp(metrics.ringInsetDp), badgeRingPaint)
        val textSize = dp(metrics.textSizeDp).toFloat()
        badgeTextPaint.textSize = textSize
        badgeTextOutlinePaint.textSize = textSize
        badgeTextOutlinePaint.strokeWidth = dp(metrics.textOutlineStrokeDp).toFloat()
        val baseline = y - (badgeTextPaint.ascent() + badgeTextPaint.descent()) / 2f
        canvas.drawText(label, x, baseline, badgeTextOutlinePaint)
        canvas.drawText(label, x, baseline, badgeTextPaint)
        canvas.restoreToCount(checkpoint)
    }

    private fun drawAppBadge(canvas: Canvas, cx: Float, cy: Float) {
        val badge = appBadgeIcon
        if (badge == null || appBadgeScale <= 0.001f) return
        val size = dp(BubbleBadgeGeometry.appBadgeSizeDp(badgeSizeScale))
        val half = size / 2f
        // 角标的圆心落在玻璃圆的边缘上，而不是浮在玻璃里：沿固定偏移的方向归一化后
        // 按核心半径取点，任何角标尺寸下角标都有一半露在圆外。
        val rim = dp(BubbleGeometry.CORE_RADIUS_DP).toFloat()
        val direction = BubbleSurfaceGeometry.badgeDirection(
            BubbleGeometry.BADGE_CENTER_X_DP,
            BubbleGeometry.BADGE_CENTER_Y_DP,
        )
        val x = BubbleSurfaceGeometry.mirroredOffset(cx, rim * direction.x, dockedEdge > 0)
        val y = cy + rim * direction.y
        canvas.save()
        canvas.scale(appBadgeScale, appBadgeScale, x, y)
        // 角标原样绘制：这张图是「应用图标 + 分身/主应用角标」的合成位图，
        // 裁圆会把分身角标切掉，也会影响主应用/分身的区分。
        setBadgeBounds(badge, x - half, y - half, x + half, y + half)
        badge.alpha = 255
        badge.draw(canvas)
        canvas.restore()
    }

    /** 把图片按原比例放进角标方块。 */
    private fun setBadgeBounds(
        drawable: Drawable,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
    ) {
        val bounds = BubbleSurfaceGeometry.fittedBounds(
            drawable.intrinsicWidth, drawable.intrinsicHeight, left, top, right, bottom,
        )
        iconBounds.set(bounds.left, bounds.top, bounds.right, bounds.bottom)
        drawable.bounds = iconBounds
    }

    /** 未读数量徽标的圆心横坐标。 */
    private fun stackBadgeCenterX(): Float =
        // 设计空间坐标；整个画布在 onDraw 里按 bubbleScale 缩放。
        BubbleSurfaceGeometry.mirroredOffset(
            state.designSize / 2f,
            dp(BubbleBadgeGeometry.STACK_CENTER_OFFSET_DP).toFloat(),
            dockedEdge > 0,
        )

    private fun drawMainBubble(canvas: Canvas, cx: Float, cy: Float) {
        val coreRadius = dp(BubbleGeometry.CORE_RADIUS_DP).toFloat()
        // 壳体与展开列表共用同一份绘制：玻璃核心、描边、磨砂折射、边缘色散。
        glass.drawShell(canvas, cx, cy, coreRadius)

        // 图标可能被配置得比玻璃核心更大（最高 150%）；裁剪到核心范围，
        // 满幅图标就不会画到边缘之外。
        val iconSave = canvas.save()
        coreClip.reset()
        coreClip.addCircle(cx, cy, coreRadius - dp(0.6f), Path.Direction.CW)
        canvas.clipPath(coreClip)
        drawIcon(canvas, cx, cy)
        canvas.restoreToCount(iconSave)

        glass.drawHighlight(canvas, cx, cy, coreRadius)
    }

    private fun drawBurstFragments(canvas: Canvas, cx: Float, cy: Float) {
        val fragmentProgress = BubbleSurfaceCurves.burstFragmentProgress(state.burstProgress)
        val alpha = BubbleSurfaceCurves.burstFragmentAlpha(fragmentProgress)
        for (index in 0 until BubbleSurfaceCurves.BURST_FRAGMENT_COUNT) {
            val angle = BubbleSurfaceCurves.burstFragmentAngleRadians(index)
            val distance = dp(BubbleSurfaceCurves.burstFragmentDistanceDp(fragmentProgress, index))
                .toFloat()
            val x = cx + distance * Math.cos(angle).toFloat()
            val y = cy + distance * Math.sin(angle).toFloat()
            burstPaint.color = Color.argb(alpha, 236, 248, 255)
            canvas.drawCircle(
                x, y, dp(BubbleSurfaceCurves.burstFragmentRadiusDp(index)).toFloat(), burstPaint,
            )
        }
    }

    private fun drawIcon(canvas: Canvas, cx: Float, cy: Float) {
        val radius = dp(BubbleGeometry.ICON_RADIUS_DP) * iconScale
        if (incomingIcon == null || outgoingIcon == null) {
            val icon = notificationIcon
            if (icon != null) {
                BubbleIconRenderer.draw(canvas, icon, cx, cy, radius, iconClip)
            }
            return
        }
        val crossfade = BubbleSurfaceCurves.iconCrossfade(iconTransition)
        drawTransitionIcon(
            canvas, outgoingIcon, cx, cy, radius,
            crossfade.outgoingAlpha, crossfade.outgoingScale,
        )
        drawTransitionIcon(
            canvas, incomingIcon, cx, cy, radius,
            crossfade.incomingAlpha, crossfade.incomingScale,
        )
    }

    private fun drawTransitionIcon(
        canvas: Canvas,
        drawable: Drawable?,
        cx: Float,
        cy: Float,
        radius: Float,
        alpha: Float,
        scale: Float,
    ) {
        if (drawable == null || alpha <= 0.001f) return
        val layer = canvas.saveLayerAlpha(
            cx - radius, cy - radius,
            cx + radius, cy + radius, Math.round(alpha * 255f),
        )
        canvas.scale(scale, scale, cx, cy)
        BubbleIconRenderer.draw(canvas, drawable, cx, cy, radius, iconClip)
        canvas.restoreToCount(layer)
    }

    private fun dp(value: Float): Int = BubbleSurfaceGeometry.dpToPx(value, density())
}
