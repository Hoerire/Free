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
import android.os.Handler
import android.view.animation.LinearInterpolator
import io.github.hoerire.free.logic.BubbleSurfaceLandingFrame
import io.github.hoerire.free.logic.BubbleSurfacePermits
import android.content.Context
import android.content.res.Configuration
import android.graphics.RectF
import android.graphics.SweepGradient
import android.graphics.Bitmap
import java.util.WeakHashMap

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

/**
 * 气泡装饰动效的驱动：落地回弹循环、原地呼吸、贴边呼吸与色散退场。
 *
 * 每种动效能否启动由 logic/BubbleSurfacePermits 按共享状态判定，本类只负责启动与停止，
 * 并把进度换算（logic/BubbleSurfaceCurves）的结果写到视图的不透明度与缩放上。
 * 落地回弹开启时，原地呼吸让位给回弹循环，两者共用 [repeatLandingAction] 的调度。
 *
 * @param density 像素密度读取口；回弹位移按 dp 换算时按需读取。
 */
internal class BubbleSurfaceMotion(
    private val view: View,
    private val state: BubbleSurfaceState,
    private val mainHandler: Handler,
    private val density: () -> Float,
) {
    private var landingAnimator: ValueAnimator? = null
    private var breathingAnimator: ValueAnimator? = null
    private var burstAnimator: ValueAnimator? = null
    private var dockBreathAnimator: ValueAnimator? = null

    /** 落地回弹的循环进度（0–1）；未播放时为 -1。 */
    private var landingFrameProgress = -1f

    private val repeatLandingAction = Runnable { startLandingAnimation() }

    private val attached: Boolean get() = state.attached
    private val dismissing: Boolean get() = state.dismissing
    private val bursting: Boolean get() = state.bursting
    private val dockedEdge: Int get() = state.dockedEdge
    private val timeoutDimmed: Boolean get() = state.timeoutDimmed
    private val dragging: Boolean get() = state.dragging
    private val landingSuppressed: Boolean get() = state.landingSuppressed

    /**
     * 原地呼吸：「循环动效」开启且气泡处于浮动、未变暗的状态时持续播放。
     *
     * 只做 ±2% 的整体缩放，不改窗口位置或 translationY，因此不会出现自上方掉落或上下位移的观感。
     * 落地回弹开启时改由回弹循环提供动效：停掉呼吸并把回弹的下一轮排进队列。
     */
    fun startBreathingAnimation() {
        if (!BubbleSurfacePermits.mayBreathe(
                state.mainAnimationContinuous, attached, dismissing, landingSuppressed,
                dockedEdge != 0, timeoutDimmed, dragging, bursting,
            )
        ) {
            return
        }
        // 上下位移形变由落地回弹循环驱动；呼吸环在循环期间让位。
        if (LANDING_BOUNCE_ENABLED) {
            stopBreathingAnimation()
            mainHandler.removeCallbacks(repeatLandingAction)
            mainHandler.postDelayed(repeatLandingAction, 700L)
            return
        }
        if (breathingAnimator != null) return
        val animator = ValueAnimator.ofFloat(0f, BubbleSurfaceCurves.breathingPhaseRange())
        animator.duration = BubbleSurfaceCurves.BREATHING_PERIOD_MS
        animator.repeatCount = ValueAnimator.INFINITE
        animator.interpolator = LinearInterpolator()
        animator.addUpdateListener { a ->
            val phase = a.animatedValue as Float
            landingFrameProgress = BubbleSurfaceCurves.breathingFrameProgress(phase)
            val scale = BubbleSurfaceCurves.breathingScale(phase)
            view.scaleX = scale
            view.scaleY = scale
            view.invalidate()
        }
        breathingAnimator = animator
        animator.start()
    }

    fun stopBreathingAnimation() {
        breathingAnimator?.cancel()
        breathingAnimator = null
        landingFrameProgress = -1f
        if (!dismissing && !bursting) {
            view.scaleX = 1f
            view.scaleY = 1f
        }
    }

    /**
     * 落地回弹开关关闭时不播放：布局刷新仍可能调度到这里，直接返回。
     * 开启时按「主回弹、静止、余震、静止」的顺序把每一帧写到视图上。
     */
    private fun startLandingAnimation() {
        if (!LANDING_BOUNCE_ENABLED) return
        stopLandingAnimation()
        if (!BubbleSurfacePermits.isMotionAllowed(attached, dismissing, landingSuppressed) ||
            dockedEdge != 0
        ) {
            return
        }
        val animator = ValueAnimator.ofFloat(0f, 1f)
        animator.duration = 1480L
        animator.addUpdateListener { a ->
            val progress = a.animatedValue as Float
            landingFrameProgress = progress
            view.invalidate()
            when (val frame = BubbleSurfaceCurves.landingFrame(progress)) {
                is BubbleSurfaceLandingFrame.Bounce -> applyBounceFrame(frame.progress, frame.amplitude)
                else -> applyRestFrame()
            }
        }
        animator.addListener(object : AnimatorListenerAdapter() {
            private var canceled = false

            override fun onAnimationCancel(animation: Animator) {
                canceled = true
            }

            override fun onAnimationEnd(animation: Animator) {
                landingAnimator = null
                landingFrameProgress = -1f
                view.scaleX = 1f
                view.scaleY = 1f
                view.translationY = 0f
                if (!canceled && BubbleSurfacePermits.mayRepeatLanding(
                        state.mainAnimationContinuous, attached, dismissing, landingSuppressed,
                        dockedEdge != 0, timeoutDimmed,
                    )
                ) {
                    mainHandler.postDelayed(repeatLandingAction, 2600L)
                }
            }
        })
        landingAnimator = animator
        animator.start()
    }

    /** 回弹的一帧：位移按像素换算（已含气泡缩放），形变幅度随 [amplitude] 衰减。 */
    private fun applyBounceFrame(progress: Float, amplitude: Float) {
        val frame = BubbleBounce.frame(progress, amplitude, dp(1f) * state.bubbleScale)
        view.translationY = frame.translationY
        view.scaleX = frame.scaleX
        view.scaleY = frame.scaleY
    }

    private fun applyRestFrame() {
        view.translationY = 0f
        view.scaleX = 1f
        view.scaleY = 1f
    }

    /** 停止回弹循环与原地呼吸，并把视图复位；收起、拖动与内容卡展示前调用。 */
    fun stopLandingAnimation() {
        breathingAnimator?.cancel()
        breathingAnimator = null
        mainHandler.removeCallbacks(repeatLandingAction)
        landingAnimator?.cancel()
        landingAnimator = null
        landingFrameProgress = -1f
        view.scaleX = 1f
        view.scaleY = 1f
        view.translationY = 0f
    }

    /** 延迟 [delayMs] 后播放下一轮落地回弹；展开列表收起后调用。 */
    fun repeatLandingAfter(delayMs: Long) {
        mainHandler.postDelayed(repeatLandingAction, delayMs)
    }

    /** 恢复常态透明度（浮动与贴边各自的取值）；变暗留置期间保持变暗。 */
    fun restoreVisibleAlpha() {
        if (!timeoutDimmed) {
            view.alpha = BubbleSurfaceCurves.restingAlpha(dockedEdge != 0)
        }
    }

    /**
     * 色散退场：进度写入共享状态供绘制读取。
     *
     * @param onFinished 正常播完（未被取消）时执行；被取消时不执行。
     */
    fun startBurst(onFinished: () -> Unit) {
        state.burstProgress = 0f
        val animator = ValueAnimator.ofFloat(0f, 1f)
        animator.duration = 430L
        animator.addUpdateListener { a ->
            state.burstProgress = a.animatedValue as Float
            view.invalidate()
        }
        animator.addListener(object : AnimatorListenerAdapter() {
            private var canceled = false

            override fun onAnimationCancel(animation: Animator) {
                canceled = true
            }

            override fun onAnimationEnd(animation: Animator) {
                burstAnimator = null
                if (canceled) return
                onFinished()
            }
        })
        burstAnimator = animator
        animator.start()
    }

    /** 取消色散；取消后不会再触发完成动作。 */
    fun stopBurst() {
        burstAnimator?.cancel()
        burstAnimator = null
    }

    /** 贴边呼吸：贴边期间透明度与缩放缓慢起伏；变暗留置时以变暗后的透明度为基准。 */
    fun startDockBreathing() {
        stopBreathingAnimation()
        if (!BubbleSurfacePermits.isMotionAllowed(attached, dismissing, landingSuppressed) ||
            dockedEdge == 0
        ) {
            return
        }
        if (dockBreathAnimator != null) return
        val animator = ValueAnimator.ofFloat(0f, 1f)
        animator.duration = 2600L
        animator.repeatCount = ValueAnimator.INFINITE
        animator.repeatMode = ValueAnimator.REVERSE
        animator.interpolator = LinearInterpolator()
        animator.addUpdateListener { animation ->
            if (!attached || dockedEdge == 0 || dismissing) return@addUpdateListener
            val frame = BubbleSurfaceCurves.dockBreathFrame(
                animation.animatedValue as Float,
                timeoutDimmed,
            )
            view.alpha = frame.alpha
            view.scaleX = frame.scaleX
            view.scaleY = frame.scaleY
        }
        dockBreathAnimator = animator
        animator.start()
    }

    fun stopDockBreathing() {
        dockBreathAnimator?.cancel()
        dockBreathAnimator = null
        if (!dismissing) {
            view.scaleX = 1f
            view.scaleY = 1f
            if (dockedEdge == 0) {
                view.alpha = if (timeoutDimmed) {
                    BubbleSurfaceCurves.TIMEOUT_DIM_ALPHA
                } else {
                    BubbleSurfaceCurves.FLOATING_ALPHA
                }
            }
        }
    }

    private fun dp(value: Float): Int = BubbleSurfaceGeometry.dpToPx(value, density())

    private companion object {
        /** 落地回弹/循环呼吸位移开关；关闭后气泡只在原地淡入。 */
        const val LANDING_BOUNCE_ENABLED = true
    }
}

/**
 * 玻璃气泡的壳体绘制。
 *
 * 主气泡（[BubbleSurfaceView]）与展开后的堆叠行（[BubbleStackOverlay]）共用该实现，
 * 展开列表中的每个气泡随「气泡大小 / 深色模式」变化，而非另一种扁平圆形。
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

    /** 左上边缘的高光弧；画在图标之后，使气泡呈现玻璃质感。 */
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

/** 通过玻璃透镜（轻微凸起）绘制通知图标。 */
internal object BubbleIconRenderer {
    private const val MESH = 8
    private val PAINT = Paint(
        Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG,
    )
    private val CACHE = WeakHashMap<Drawable, MutableMap<Int, Bitmap>>()

    fun draw(
        canvas: Canvas,
        drawable: Drawable?,
        centerX: Float,
        centerY: Float,
        radius: Float,
        clip: Path,
    ) {
        if (drawable == null || radius <= 0f) return
        val size = maxOf(2, Math.round(radius * 2f))
        val bitmap = bitmapFor(drawable, size)
        val vertices = FloatArray((MESH + 1) * (MESH + 1) * 2)
        var offset = 0
        for (row in 0..MESH) {
            val ny = row * 2f / MESH - 1f
            for (column in 0..MESH) {
                val nx = column * 2f / MESH - 1f
                val distanceSquared = minOf(1f, nx * nx + ny * ny)
                val horizontalLens = 1f + 0.22f * (1f - distanceSquared)
                val verticalLens = 1f + 0.16f * (1f - distanceSquared)
                val centerBias = 1f - distanceSquared
                vertices[offset] = centerX + radius * nx * horizontalLens -
                    radius * 0.055f * centerBias
                offset += 1
                vertices[offset] = centerY + radius * ny * verticalLens -
                    radius * 0.035f * centerBias
                offset += 1
            }
        }

        clip.reset()
        clip.addCircle(centerX, centerY, radius, Path.Direction.CW)
        val checkpoint = canvas.save()
        canvas.clipPath(clip)
        canvas.drawBitmapMesh(bitmap, MESH, MESH, vertices, 0, null, 0, PAINT)
        canvas.restoreToCount(checkpoint)
    }

    @Synchronized
    private fun bitmapFor(drawable: Drawable, size: Int): Bitmap {
        val sizes = CACHE.getOrPut(drawable) { HashMap() }
        val cached = sizes[size]
        if (cached != null && !cached.isRecycled) return cached
        // 原样绘制通知中的图标：形状与通知中心显示一致。
        // 无头像时所用应用图标本身为圆角方形；不额外放大，也不改形。
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawable.setBounds(0, 0, size, size)
        drawable.draw(canvas)
        sizes[size] = bitmap
        return bitmap
    }

}
