package io.github.hoerire.free.bubble

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.view.animation.LinearInterpolator
import android.view.animation.PathInterpolator

/**
 * 系统原生气泡展开样式。
 *
 * 对齐平台气泡栈的行为：主气泡后折叠的那一叠在**其自身位置**展开成一行
 * （不足时折成两行），动效按 Material 错峰节奏推进。玻璃壳体、图标、角标
 * 与「跳动」曲线全部取自当前气泡设置，展开后的每个气泡与屏幕上的气泡一致。
 * 点击某个条目打开对应通知/建议，点击其它位置收回；一段时间无操作也会自动收回。
 */
@SuppressLint("ViewConstructor")
internal class BubbleStackOverlay(
    context: Context,
    icons: List<Drawable>,
    badges: List<Drawable?>,
    private val appearance: BubbleStackAppearance,
    anchor: Rect,
    opacity: Float,
    private val clickListener: (Int) -> Unit,
    private val collapsedListener: (BubbleStackOverlay) -> Unit,
) : View(context) {
    private val handler = Handler(Looper.getMainLooper())
    private val icons: ArrayList<Drawable> = ArrayList(icons)

    /** 应用角标，与 [icons] 一一对应；没有角标的条目放 null。 */
    private val badges: ArrayList<Drawable?> = ArrayList(badges)

    /** 玻璃壳体：与主气泡共用同一份绘制。 */
    private val glass = BubbleGlass(context)

    private val pressPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val clip = Path()

    private val anchorX: Float
    private val anchorY: Float
    private val mainRadius: Float
    private val mainOpacity: Float

    private val windowManager: WindowManager? =
        context.getSystemService(WindowManager::class.java)
    private val params = WindowManager.LayoutParams(
        WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        setTitle("Bubble notification row")
    }

    private val idleCollapseAction = Runnable { dismiss() }
    private val insetPollAction = Runnable { updateInsetAvoidance() }
    private val bounceRestartAction = Runnable { startBounce() }

    private val bounceAnimator: ValueAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = BOUNCE_DURATION_MS
        interpolator = LinearInterpolator()
        addUpdateListener { value ->
            bounceProgress = value.animatedValue as Float
            if (attached) invalidate()
        }
        addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                bounceProgress = -1f
                if (attached && !collapsing) {
                    handler.postDelayed(bounceRestartAction, BOUNCE_PAUSE_MS)
                }
            }
        })
    }

    private var animator: ValueAnimator? = null
    private var progress = 0f

    /** 当前「跳动」进度（0–1）；-1 表示静止（未开启动效，或两次跳动之间）。 */
    private var bounceProgress = -1f
    private var imeBottomInset = 0
    private var navigationBottomInset = 0
    private var statusTopInset = 0
    private var attached = false
    private var collapsing = false
    /**
     * 某个条目已被打开：直接从该排移除。
     *
     * 被打开的条目理应消失；保留并变暗会被误认为未处理。其余条目重新排位，
     * 该排继续保留，用户仍可继续点击下一个条目。
     */
    fun removeItem(index: Int) {
        if (index < 0 || index >= icons.size) return
        icons.removeAt(index)
        if (index < badges.size) badges.removeAt(index)
        pressedIndex = -1
        invalidate()
    }

    private var pressedIndex = -1
    private var downX = 0f
    private var downY = 0f

    init {
        anchorX = anchor.centerX().toFloat()
        anchorY = anchor.centerY().toFloat()
        mainRadius = maxOf(dp(18f).toFloat(), minOf(anchor.width(), anchor.height()) / 2f)
        mainOpacity = maxOf(0.35f, minOf(1f, opacity))
        pressPaint.setStyle(Paint.Style.FILL)
        pressPaint.setColor(Color.argb(40, 255, 255, 255))
    }

    fun show(): Boolean {
        val manager = windowManager
        if (icons.isEmpty() || manager == null) return false
        try {
            manager.addView(this, params)
            attached = true
        } catch (ignored: Throwable) {
            return false
        }
        animateTo(1f, ENTER_DURATION_MS)
        armIdleCollapse()
        updateInsetAvoidance()
        // 展开时先固定位置，就位后再开始「跳动」。
        if (appearance.animate) handler.postDelayed(bounceRestartAction, ENTER_DURATION_MS)
        return true
    }

    /** 将该行收回气泡堆（被替换时同样走此路径）。 */
    fun dismiss() {
        handler.removeCallbacks(idleCollapseAction)
        if (!attached || collapsing) return
        collapsing = true
        pressedIndex = -1
        stopBounce()
        animator?.cancel()
        val anim = ValueAnimator.ofFloat(progress, 0f)
        animator = anim
        anim.duration = EXIT_DURATION_MS
        anim.interpolator = MATERIAL_ACCELERATE
        anim.addUpdateListener { value ->
            progress = value.animatedValue as Float
            invalidate()
        }
        anim.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                removeImmediately()
            }
        })
        anim.start()
    }

    private fun animateTo(target: Float, duration: Long) {
        animator?.cancel()
        val anim = ValueAnimator.ofFloat(progress, target)
        animator = anim
        anim.duration = duration
        anim.interpolator = if (target > progress) MATERIAL_DECELERATE else MATERIAL_ACCELERATE
        anim.addUpdateListener { value ->
            progress = value.animatedValue as Float
            invalidate()
        }
        anim.start()
    }

    private fun removeImmediately() {
        handler.removeCallbacksAndMessages(null)
        if (!attached) return
        // 先落下 attached 再停动画：cancel 会回调 onAnimationEnd，那里靠它判断不再重排。
        attached = false
        stopBounce()
        try {
            windowManager!!.removeViewImmediate(this)
        } catch (ignored: Throwable) {
        }
        collapsedListener(this)
    }

    /**
     * 键盘（输入法）和导航条所占的高度：展开的一排会被夹在状态栏与它们之间，
     * 键盘弹出时必须整体上移，否则会被输入法挡住。
     */
    private fun updateInsetAvoidance() {
        if (!attached) return
        try {
            val metrics = windowManager!!.currentWindowMetrics
            val insets = metrics.windowInsets
            val ime = insets.getInsets(WindowInsets.Type.ime()).bottom
            val imeVisible = insets.isVisible(WindowInsets.Type.ime()) && ime > dp(48f)
            val navigation = insets.getInsets(WindowInsets.Type.navigationBars()).bottom
            val status = insets.getInsets(WindowInsets.Type.statusBars()).top
            val changed = (if (imeVisible) ime else 0) != imeBottomInset ||
                navigation != navigationBottomInset ||
                status != statusTopInset
            imeBottomInset = if (imeVisible) ime else 0
            navigationBottomInset = navigation
            statusTopInset = status
            if (changed) invalidate()
        } catch (ignored: Throwable) {
        }
        handler.postDelayed(insetPollAction, 120L)
    }

    private fun armIdleCollapse() {
        handler.removeCallbacks(idleCollapseAction)
        handler.postDelayed(idleCollapseAction, IDLE_COLLAPSE_MS)
    }

    protected override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val p = smooth(progress)
        // 这一行接手时，源气泡淡出。
        drawSource(canvas, p)
        for (index in icons.size - 1 downTo 0) {
            drawItem(canvas, index)
        }
    }

    private fun drawSource(canvas: Canvas, p: Float) {
        val alpha = Math.round(255f * mainOpacity * (1f - p))
        if (alpha <= 4) return
        val radius = mainRadius * (1f - 0.16f * p)
        val span = radius + dp(10f)
        val layer = canvas.saveLayerAlpha(
            anchorX - span, anchorY - span, anchorX + span, anchorY + span, alpha,
        )
        glass.drawShell(canvas, anchorX, anchorY, radius)
        glass.drawHighlight(canvas, anchorX, anchorY, radius)
        canvas.restoreToCount(layer)
    }

    private fun drawItem(canvas: Canvas, index: Int) {
        val p = itemProgress(index)
        if (p <= 0.001f) return
        val radius = lerp(mainRadius, bubbleRadius(), p)
        val x = lerp(anchorX, slotX(index), elastic(p))
        val bounce = bounceFrame(index)
        val y = lerp(anchorY, slotY(index), elastic(p)) + (bounce?.translationY ?: 0f)
        val pressed = index == pressedIndex
        val layer = canvas.saveLayerAlpha(
            0f,
            0f,
            width.toFloat(),
            height.toFloat(),
            Math.round(255f * minOf(1f, p * 1.4f)),
        )
        val checkpoint = canvas.save()
        val pressScale = if (pressed) 0.94f else 1f
        canvas.scale(
            pressScale * (bounce?.scaleX ?: 1f),
            pressScale * (bounce?.scaleY ?: 1f),
            x,
            y,
        )

        glass.drawShell(canvas, x, y, radius)
        if (pressed) canvas.drawCircle(x, y, radius, pressPaint)
        val icon: Drawable? = icons[index]
        if (icon != null) {
            BubbleIconRenderer.draw(canvas, icon, x, y, iconRadius(radius), clip)
        }
        glass.drawHighlight(canvas, x, y, radius)
        badges.getOrNull(index)?.let { badge -> drawBadge(canvas, badge, x, y, radius) }
        canvas.restoreToCount(checkpoint)
        canvas.restoreToCount(layer)
    }

    /** 展开条目的半径：跟随「气泡大小」设置。 */
    private fun bubbleRadius(): Float =
        dp(BubbleGeometry.CORE_RADIUS_DP) * appearance.bubbleScale

    /** 图标半径：与主气泡同一比例（20/29），再跟随「图标大小」设置。 */
    private fun iconRadius(radius: Float): Float =
        radius * (BubbleGeometry.ICON_RADIUS_DP / BubbleGeometry.CORE_RADIUS_DP) *
            appearance.iconScale

    /**
     * 该条目在「跳动」周期内的形变；未开启常驻动效或处于两次跳动之间时返回 null。
     *
     * 各条目错开相位，一排气泡才像主气泡那样依次弹动，而非同时跳动。
     */
    private fun bounceFrame(index: Int): BubbleBounce.Frame? {
        if (!appearance.animate || bounceProgress < 0f) return null
        val phase = (bounceProgress + index * BOUNCE_STAGGER) % 1f
        return BubbleBounce.frame(phase, 1f, dp(1f) * appearance.bubbleScale)
    }

    private fun startBounce() {
        if (!appearance.animate || !attached || collapsing) return
        handler.removeCallbacks(bounceRestartAction)
        bounceAnimator.start()
    }

    private fun stopBounce() {
        handler.removeCallbacks(bounceRestartAction)
        bounceAnimator.cancel()
        bounceProgress = -1f
    }

    /**
     * 应用角标：与主气泡（BubbleSurfaceView）使用同一套几何，
     * 圆心落在玻璃圆边缘上，一半露在外面。
     *
     * 展开条目的每个气泡都绘制角标，用户才能辨认条目来源应用。
     */
    private fun drawBadge(canvas: Canvas, badge: Drawable, x: Float, y: Float, radius: Float) {
        val size = dp(BubbleBadgeGeometry.appBadgeSizeDp(appearance.badgeScale)) *
            (radius / dp(BubbleGeometry.CORE_RADIUS_DP))
        if (size <= 0.5f) return
        val length = Math.hypot(
            BubbleGeometry.BADGE_CENTER_X_DP.toDouble(),
            BubbleGeometry.BADGE_CENTER_Y_DP.toDouble(),
        ).toFloat()
        val centerX = x + radius * (BubbleGeometry.BADGE_CENTER_X_DP / length)
        val centerY = y + radius * (BubbleGeometry.BADGE_CENTER_Y_DP / length)
        // 与主气泡一样按原比例放进方块：角标图可能是「应用图标 + 分身角标」的合成图，
        // 直接拉成正方形会把它压变形。
        val intrinsicWidth = badge.intrinsicWidth
        val intrinsicHeight = badge.intrinsicHeight
        if (intrinsicWidth <= 0 || intrinsicHeight <= 0) {
            badge.setBounds(
                Math.round(centerX - size / 2f),
                Math.round(centerY - size / 2f),
                Math.round(centerX + size / 2f),
                Math.round(centerY + size / 2f),
            )
        } else {
            val fit = Math.min(size / intrinsicWidth, size / intrinsicHeight)
            val width = intrinsicWidth * fit
            val height = intrinsicHeight * fit
            badge.setBounds(
                Math.round(centerX - width / 2f),
                Math.round(centerY - height / 2f),
                Math.round(centerX + width / 2f),
                Math.round(centerY + height / 2f),
            )
        }
        badge.alpha = 255
        badge.draw(canvas)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!attached || collapsing) return true
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                pressedIndex = hitIndex(event.x, event.y)
                armIdleCollapse()
                invalidate()
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (Math.abs(event.x - downX) > dp(12f) ||
                    Math.abs(event.y - downY) > dp(12f)
                ) {
                    if (pressedIndex >= 0) {
                        pressedIndex = -1
                        invalidate()
                    }
                }
                armIdleCollapse()
                return true
            }

            MotionEvent.ACTION_UP -> {
                val hit = hitIndex(event.x, event.y)
                val sameTarget = hit >= 0 && hit == pressedIndex
                pressedIndex = -1
                invalidate()
                if (sameTarget) {
                    // 与主气泡一致：点中条目时触发系统点按反馈，强度与开关跟随系统触感设置。
                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    clickListener(hit)
                    // 选中条目不会收起整排：用户仍可继续点击下一条目（收起动画本身会掉帧）。
                    armIdleCollapse()
                    return true
                }
                dismiss()
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                pressedIndex = -1
                invalidate()
                return true
            }

            else -> return true
        }
    }

    private fun hitIndex(x: Float, y: Float): Int {
        if (progress < 0.85f) return -1
        val radius = bubbleRadius() + dp(4f)
        for (index in 0 until icons.size) {
            val dx = x - slotX(index)
            val dy = y - slotY(index)
            if (dx * dx + dy * dy <= radius * radius) return index
        }
        return -1
    }

    /** 错峰的条目进度：该行从源气泡开始逐个展开。 */
    private fun itemProgress(index: Int): Float {
        val delay = minOf(0.42f, 0.05f + index * 0.05f)
        val value = maxOf(0f, minOf(1f, (progress - delay) / (1f - delay)))
        return smooth(value)
    }

    /** 相邻条目的间距：随气泡等比缩放，放大气泡时不会重叠。 */
    private fun gap(): Float = dp(GAP_DP) * appearance.bubbleScale

    /** 每一格的步长（气泡直径 + 间距）。 */
    private fun slotStep(): Float = bubbleRadius() * 2f + gap()

    /** 每行条目数：与平台气泡行一致最多 5 个，窄屏按宽度减少。 */
    private fun perRow(): Int {
        val fit = ((width - dp(20f)) / slotStep()).toInt()
        return maxOf(1, minOf(MAX_PER_ROW, fit))
    }

    /** 一共几行（条目多于一行容量时才换行）。 */
    private fun rowCount(): Int {
        val per = perRow()
        return maxOf(1, (icons.size + per - 1) / per)
    }

    /**
     * 原地展开的横向位置：整行以源气泡横坐标居中；
     * 气泡贴近屏幕边缘时整行平移，保证每个条目完整留在屏幕内。
     */
    private fun slotX(index: Int): Float {
        val per = perRow()
        val row = index / per
        val column = index % per
        val inRow = minOf(per, icons.size - row * per)
        val size = bubbleRadius() * 2f
        val rowWidth = inRow * size + (inRow - 1) * gap()
        var left = anchorX - rowWidth / 2f
        if (width > 0) {
            val margin = dp(10f).toFloat()
            if (left < margin) left = margin
            val maxLeft = width - margin - rowWidth
            if (left > maxLeft) left = maxLeft
        }
        return left + size / 2f + column * slotStep()
    }

    /**
     * 原地展开的纵向位置：整块以源气泡的纵坐标为中心上下居中，
     * 再整体夹进状态栏与导航栏（键盘弹起时是键盘）之间，
     * 贴边气泡才不会把该排挤出屏幕。
     */
    private fun slotY(index: Int): Float {
        val per = perRow()
        val rows = rowCount()
        val row = index / per
        val size = bubbleRadius() * 2f
        val rowGap = dp(ROW_GAP_DP) * appearance.bubbleScale
        val blockHeight = rows * size + (rows - 1) * rowGap
        val screenHeight = if (height > 0) height.toFloat() else fallbackHeight()
        val minTop = statusTopInset.toFloat() + dp(8f)
        val maxBottom =
            screenHeight - maxOf(navigationBottomInset, imeBottomInset) - dp(8f)
        var top = anchorY - blockHeight / 2f
        if (top < minTop) top = minTop
        if (top + blockHeight > maxBottom) top = maxBottom - blockHeight
        return top + size / 2f + row * (size + rowGap)
    }

    private fun fallbackHeight(): Float {
        return try {
            windowManager!!.currentWindowMetrics.bounds.height().toFloat()
        } catch (ignored: Throwable) {
            dp(800f).toFloat()
        }
    }

    private fun elastic(value: Float): Float {
        if (value <= 0f || value >= 1f) return value
        val recoil = 0.07f * Math.sin(Math.PI * value).toFloat() *
            Math.sin(Math.PI * 2.2f * value).toFloat()
        return maxOf(0f, minOf(1f, value + recoil))
    }

    private fun smooth(value: Float): Float {
        val t = maxOf(0f, minOf(1f, value))
        return t * t * (3f - 2f * t)
    }

    private fun lerp(start: Float, end: Float, fraction: Float): Float {
        return start + (end - start) * fraction
    }

    private fun dp(value: Float): Int {
        return Math.round(value * resources.displayMetrics.density)
    }

    companion object {
        /** 同一行相邻两颗的间距。 */
        private const val GAP_DP = 10f

        /** 折行时上下两行的间距。 */
        private const val ROW_GAP_DP = 12f

        private const val MAX_PER_ROW = 5
        private const val ENTER_DURATION_MS = 400L
        private const val EXIT_DURATION_MS = 260L

        /** 一跳的时长与两跳之间的停顿：与主气泡的落地回弹节奏一致。 */
        private const val BOUNCE_DURATION_MS = 1_480L
        private const val BOUNCE_PAUSE_MS = 2_600L

        /** 相邻条目的相位差：一排气泡交替跳动，而非同时弹动。 */
        private const val BOUNCE_STAGGER = 0.06f

        /** 这么久没有操作就把这一行收回气泡堆。 */
        private const val IDLE_COLLAPSE_MS = 4_200L
        private val MATERIAL_DECELERATE =
            PathInterpolator(0.05f, 0.70f, 0.10f, 1.00f)
        private val MATERIAL_ACCELERATE =
            PathInterpolator(0.30f, 0.00f, 0.80f, 0.15f)
    }
}

/**
 * 「落地回弹」的形变曲线。
 *
 * 主气泡与展开后的堆叠行共用同一条曲线：同一进度下的位移、横向/纵向形变完全一致，
 * 展开列表中的每个气泡跳动时才与屏幕上的气泡同步。
 */
internal object BubbleBounce {
    /** 一帧的形变：[translationY] 为像素位移，[scaleX]/[scaleY] 为整体缩放。 */
    data class Frame(val translationY: Float, val scaleX: Float, val scaleY: Float)

    /**
     * @param progress 0–1 的一个回弹周期
     * @param amplitude 1 = 完整幅度，0.68 = 落地后的余震
     * @param pxPerDp 1dp 对应多少像素（已含气泡缩放），位移按它换算
     */
    fun frame(progress: Float, amplitude: Float, pxPerDp: Float): Frame {
        if (progress < RISE_END) {
            val local = smooth(progress / RISE_END)
            return Frame(
                lerp(0f, 0.8f * pxPerDp * amplitude, local),
                lerp(1f, deform(1.035f, amplitude), local),
                lerp(1f, deform(0.965f, amplitude), local),
            )
        }
        if (progress < LIFT_END) {
            val local = smooth((progress - RISE_END) / (LIFT_END - RISE_END))
            return Frame(
                lerp(0.8f * pxPerDp * amplitude, -4f * pxPerDp * amplitude, local),
                lerp(deform(1.035f, amplitude), deform(0.975f, amplitude), local),
                lerp(deform(0.965f, amplitude), deform(1.04f, amplitude), local),
            )
        }
        if (progress < FALL_END) {
            val local = smooth((progress - LIFT_END) / (FALL_END - LIFT_END))
            return Frame(
                lerp(-4f * pxPerDp * amplitude, 2f * pxPerDp * amplitude, local),
                lerp(deform(0.975f, amplitude), deform(1.075f, amplitude), local),
                lerp(deform(1.04f, amplitude), deform(0.92f, amplitude), local),
            )
        }
        if (progress < SETTLE_END) {
            val local = smooth((progress - FALL_END) / (SETTLE_END - FALL_END))
            return Frame(
                lerp(2f * pxPerDp * amplitude, -0.8f * pxPerDp * amplitude, local),
                lerp(deform(1.075f, amplitude), deform(0.99f, amplitude), local),
                lerp(deform(0.92f, amplitude), deform(1.015f, amplitude), local),
            )
        }
        val local = smooth((progress - SETTLE_END) / (1f - SETTLE_END))
        return Frame(
            lerp(-0.8f * pxPerDp * amplitude, 0f, local),
            lerp(deform(0.99f, amplitude), 1f, local),
            lerp(deform(1.015f, amplitude), 1f, local),
        )
    }

    /** 一个回弹周期的五个相位分界：起身、抬起、落下、回弹、静止。 */
    private const val RISE_END = 0.16f
    private const val LIFT_END = 0.46f
    private const val FALL_END = 0.72f
    private const val SETTLE_END = 0.88f

    private fun deform(target: Float, amplitude: Float): Float =
        1f + (target - 1f) * amplitude

    private fun lerp(start: Float, end: Float, progress: Float): Float =
        start + (end - start) * progress

    private fun smooth(progress: Float): Float {
        val value = if (progress < 0f) 0f else if (progress > 1f) 1f else progress
        return value * value * (3f - 2f * value)
    }
}

/**
 * 气泡未读数量徽标（右上角数字圆标）的配色与统一入口。
 *
 * 徽标圆面固定是浅色高光渐变（白 → 浅蓝），所以数字必须始终保持深色。
 * 数字颜色不随系统深色模式切换：切换后深色模式下会成为白字白底，
 * 部分机型上整枚徽标近似透明，数字不可见。
 * 徽标压在气泡边缘、背后可能是任意壁纸，底色不随深色模式变暗；
 * 亮/暗主题统一用浅底深字，既保留当前亮色机型的正常效果，也保证跨主题清晰。
 */
internal object BubbleStackBadgePalette {
    data class Colors(
        val shadow: Int,
        val coreInner: Int,
        val coreOuter: Int,
        val ring: Int,
        val text: Int,
        val textOutline: Int,
    )

    // ARGB 常量直接写出，便于在纯 JVM 单测里校验对比度与不透明度。
    private val STANDARD = Colors(
        shadow = 0x46000000,
        coreInner = 0xF5FFFFFF.toInt(),
        coreOuter = 0xDCD4EBF7.toInt(),
        ring = 0xD7FFFFFF.toInt(),
        text = 0xFF25303A.toInt(),
        textOutline = 0xE1FFFFFF.toInt(),
    )

    /** 亮/暗主题共用同一组配色：浅底深字在任何主题下都清晰。 */
    @Suppress("UNUSED_PARAMETER")
    fun colors(nightMode: Boolean): Colors = STANDARD
}

/**
 * 气泡各类角标的统一几何缩放。
 *
 * 「角标大小」滑条（50–180，100 为原始尺寸）同时驱动：
 * - 未读数量徽标（气泡右上角数字圆标）：半径、阴影、高光、描边、字号与文字描边全部等比缩放；
 * - 应用角标（气泡边缘的应用/分身角标、展开列表里的角标）：边长等比缩放。
 *
 * 两种角标以**同一个基准尺寸**对齐：未读数量徽标圆面的外径 = 应用角标边长 = 16dp × 缩放
 * （半径 8dp × 缩放）。历史版本里未读徽标半径是 12dp（外径 24dp），比 16dp 的应用角标
 * 大一半，用户反馈「两个角标为什么要不一样大小」。现在 50–180% 全程两者同径。
 *
 * 只统一大小，不移动位置：应用角标仍在玻璃圆边缘（[BubbleGeometry.BADGE_CENTER_X_DP] /
 * [BubbleGeometry.BADGE_CENTER_Y_DP]），未读数量徽标仍在右上角（[STACK_CENTER_OFFSET_DP] /
 * [STACK_CENTER_OFFSET_Y_DP]，贴边时水平镜像），两者分开显示、互不重叠；
 * 阴影/高光/描边/字号等装饰仍按原比例随滑条缩放。
 */
internal object BubbleBadgeGeometry {
    const val MIN_PERCENT = BubbleMetrics.MIN_BADGE_SIZE_PERCENT
    const val MAX_PERCENT = BubbleMetrics.MAX_BADGE_SIZE_PERCENT

    /** 两种角标共用的基准外径（dp）：应用角标边长 = 未读徽标圆面直径。 */
    const val BADGE_DIAMETER_DP = BubbleGeometry.BADGE_BASE_DP

    /** 未读数量徽标的原始半径（dp）：外径与 [BADGE_DIAMETER_DP] 对齐，即 16dp / 2。 */
    const val STACK_RADIUS_DP = BADGE_DIAMETER_DP / 2f

    /**
     * 未读数量徽标圆心相对气泡中心的水平/垂直锚点偏移（dp），不随大小缩放。
     *
     * 保持历史位置：右上角（右偏 +22dp、上偏 -22dp，贴边到屏幕左侧时水平镜像），
     * 与玻璃圆边缘 (13.5, 14.5)dp 上的应用角标分开，两者不重叠、也不混为一体。
     * 统一的是「大小」（外径 = 应用角标边长），不是位置。
     */
    const val STACK_CENTER_OFFSET_DP = 22f
    const val STACK_CENTER_OFFSET_Y_DP = -22f

    const val STACK_SHADOW_OFFSET_Y_DP = 1.5f
    const val STACK_SHADOW_EXTRA_RADIUS_DP = 4f
    const val STACK_HIGHLIGHT_OFFSET_X_DP = 3f
    const val STACK_HIGHLIGHT_OFFSET_Y_DP = 4f
    const val STACK_HIGHLIGHT_RADIUS_FACTOR = 1.45f
    const val STACK_RING_INSET_DP = 0.8f
    const val STACK_RING_STROKE_DP = 1f
    const val STACK_TEXT_OUTLINE_STROKE_DP = 1.4f
    const val STACK_TEXT_SINGLE_DIGIT_DP = 10f
    const val STACK_TEXT_DOUBLE_DIGIT_DP = 9f
    const val STACK_TEXT_LONG_DP = 8f

    /**
     * 截断到 3 位小数的「每 1dp 半径」装饰长度：1.5/12 = 0.125、4/12 = 0.333、3/12 = 0.25。
     * 圆面缩到统一半径后，阴影/高光仍按历史比例跟随半径（× 当前半径 × 滑条缩放）。
     */
    private const val STACK_SHADOW_OFFSET_PER_RADIUS = 0.125f
    private const val STACK_SHADOW_EXTRA_PER_RADIUS = 0.333f
    private const val STACK_HIGHLIGHT_OFFSET_PER_RADIUS = 0.25f

    /**
     * 未读数量徽标缩放后的各绘制尺寸（dp）。
     *
     * 除 [highlightRadiusFactor] 外全部随滑条等比缩放；描边/内边距等小尺寸也一起缩放，
     * 避免大角标配细描边或小角标配粗描边。
     */
    data class StackBadgeGeometry(
        val radiusDp: Float,
        val shadowOffsetYDp: Float,
        val shadowExtraRadiusDp: Float,
        val highlightOffsetXDp: Float,
        val highlightOffsetYDp: Float,
        val highlightRadiusFactor: Float,
        val ringInsetDp: Float,
        val ringStrokeDp: Float,
        val textOutlineStrokeDp: Float,
        val textSizeDp: Float,
    )

    fun clampPercent(percent: Int): Int = percent.coerceIn(MIN_PERCENT, MAX_PERCENT)

    /** 滑条百分比 → 缩放系数（0.5–1.8），同时完成范围 clamp。 */
    fun scaleForPercent(percent: Int): Float = clampPercent(percent) / 100f

    /** 已有缩放系数（可能来自旧配置）也被收口到同一范围；NaN 退回原始尺寸。 */
    fun clampScale(scale: Float): Float {
        if (scale.isNaN()) return 1f
        return scale.coerceIn(MIN_PERCENT / 100f, MAX_PERCENT / 100f)
    }

    /** 应用角标边长（dp）：原始 16dp × 缩放。 */
    fun appBadgeSizeDp(scale: Float): Float =
        BADGE_DIAMETER_DP * clampScale(scale)

    /** 未读数量徽标圆面外径（dp）：与 [appBadgeSizeDp] 完全相同口径 —— 两角标同径。 */
    fun stackBadgeDiameterDp(scale: Float): Float = appBadgeSizeDp(scale)

    /** 未读数量徽标字号（dp）：按位数取原始字号后再等比缩放。 */
    fun stackTextSizeDp(labelLength: Int, scale: Float): Float {
        val base = when {
            labelLength >= 3 -> STACK_TEXT_LONG_DP
            labelLength == 2 -> STACK_TEXT_DOUBLE_DIGIT_DP
            else -> STACK_TEXT_SINGLE_DIGIT_DP
        }
        return base * clampScale(scale)
    }

    fun stackBadge(labelLength: Int, scale: Float): StackBadgeGeometry {
        val safeScale = clampScale(scale)
        return StackBadgeGeometry(
            // 圆面半径与应用角标边长同口径：外径 = appBadgeSizeDp(scale)。
            radiusDp = STACK_RADIUS_DP * safeScale,
            shadowOffsetYDp = STACK_RADIUS_DP * STACK_SHADOW_OFFSET_PER_RADIUS * safeScale,
            shadowExtraRadiusDp = STACK_RADIUS_DP * STACK_SHADOW_EXTRA_PER_RADIUS * safeScale,
            highlightOffsetXDp = STACK_RADIUS_DP * STACK_HIGHLIGHT_OFFSET_PER_RADIUS * safeScale,
            highlightOffsetYDp = STACK_RADIUS_DP * STACK_HIGHLIGHT_OFFSET_PER_RADIUS * safeScale,
            highlightRadiusFactor = STACK_HIGHLIGHT_RADIUS_FACTOR,
            ringInsetDp = STACK_RING_INSET_DP * safeScale,
            ringStrokeDp = STACK_RING_STROKE_DP * safeScale,
            textOutlineStrokeDp = STACK_TEXT_OUTLINE_STROKE_DP * safeScale,
            textSizeDp = stackTextSizeDp(labelLength, safeScale),
        )
    }
}

/**
 * 气泡的静态几何基准（dp）。
 *
 * 主气泡、展开列表与角标都按这一套比例绘制：任意尺寸下只按同一半径比例缩放，
 * 展开后的每个气泡才与屏幕上的气泡完全一致。
 */
internal object BubbleGeometry {
    /** 未缩放的设计窗口边长。 */
    const val VIEW_DP = 92f

    /** 玻璃核心半径。 */
    const val CORE_RADIUS_DP = 29f

    /** 通知图标半径（再乘「图标大小」设置）。 */
    const val ICON_RADIUS_DP = 20f

    /** 应用角标边长（再乘「角标大小」设置）。 */
    const val BADGE_BASE_DP = 16f

    /** 角标圆心相对气泡中心的偏移：落在玻璃圆边缘上，一半露在外面。 */
    const val BADGE_CENTER_X_DP = 13.5f
    const val BADGE_CENTER_Y_DP = 14.5f

    /** 气泡窗口圆形触摸区的点按余量。 */
    const val TOUCH_SLOP_DP = 8f

    /** 拖动松手时距离边缘多少 dp 以内自动吸附贴边。 */
    const val DOCK_SNAP_DP = 52f

    /**
     * 气泡窗口边长（像素）。
     *
     * 绘制在 92dp 设计空间里完成，再按气泡缩放统一缩放；窗口必须同步缩放，
     * 气泡圆心才会落在窗口中心。若窗口固定 92dp，缩放小于 100% 时圆心会偏向
     * 左上角，贴边到「窗口一半」就会把气泡藏掉 2/3 而不是一半。
     */
    fun windowSizePx(designSizePx: Int, scale: Float): Int {
        val safeScale = if (scale > 0f) scale else 1f
        return Math.round(designSizePx * safeScale)
    }

    /**
     * 贴边时窗口左上角的 x 坐标：窗口中心正好落在屏幕物理边缘，
     * 因此气泡恰好只露出靠屏幕内侧的一半。
     */
    fun dockWindowX(edge: Int, windowSizePx: Int, screenWidthPx: Int): Int =
        when {
            edge < 0 -> -windowSizePx / 2
            edge > 0 -> screenWidthPx - windowSizePx / 2
            else -> 0
        }

    /**
     * 按气泡中心横坐标选择最近的物理边缘：-1 左，1 右。
     *
     * 自动贴边（到点收起/变暗留置）与手动拖动松手吸附都走这一个方向判定。
     */
    fun nearestDockEdge(centerX: Float, screenWidthPx: Int): Int =
        if (centerX < screenWidthPx / 2f) -1 else 1

    /** 拖动松手时若在边缘吸附范围内则返回对应方向，否则返回 null（保持浮动）。 */
    fun releaseDockEdge(
        centerX: Float,
        screenWidthPx: Int,
        snapDistancePx: Float,
    ): Int? =
        when {
            centerX <= snapDistancePx -> -1
            centerX >= screenWidthPx - snapDistancePx -> 1
            else -> null
        }

    /**
     * 贴边后气泡核心露在屏幕内的宽度占整个核心直径的比例。
     *
     * 窗口中心落在屏幕边缘时该值恒为 0.5（与气泡缩放无关）；用于单测校验
     * 自动贴边与手动贴边最终都只隐藏一半。
     */
    fun dockVisibleFraction(
        edge: Int,
        windowSizePx: Int,
        screenWidthPx: Int,
        coreRadiusPx: Float,
    ): Float {
        if (edge == 0 || coreRadiusPx <= 0f) return 1f
        val windowLeft = dockWindowX(edge, windowSizePx, screenWidthPx).toFloat()
        val centerX = windowLeft + windowSizePx / 2f
        val left = Math.max(0f, centerX - coreRadiusPx)
        val right = Math.min(screenWidthPx.toFloat(), centerX + coreRadiusPx)
        return Math.max(0f, right - left) / (coreRadiusPx * 2f)
    }

    /** 气泡圆形触摸区半径（像素）：可见核心半径加固定 8dp 点按余量。 */
    fun touchRadiusPx(windowSizePx: Float, scale: Float): Float {
        if (windowSizePx <= 0f) return 0f
        val safeScale = scale.coerceIn(0.5f, 1.5f)
        val density = windowSizePx / (VIEW_DP * safeScale)
        return density * (CORE_RADIUS_DP * safeScale + TOUCH_SLOP_DP)
    }
}
