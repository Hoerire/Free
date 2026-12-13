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
 * 对齐平台气泡栈的行为：主气泡后面折叠的那一叠会在**它自己的位置**展开成一行
 * （不够时折成两行），动效按 Material 的错峰节奏推进。玻璃壳体、图标、角标
 * 与「跳动」曲线全部取自当前气泡设置，展开后的每一颗和屏幕上的气泡一模一样。
 * 点某一颗打开对应通知/建议，点其它地方收回；一会儿不操作也会自动收回。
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
    private val collapsedListener: () -> Unit,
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
    /** 已经被用户点掉的那几颗：变暗、不再响应点击；这一排不因为点选而收起。 */
    private val taken = HashSet<Int>()

    /** 标记某一颗已被选中（协调器在气泡真正被打开后调用）。 */
    fun markTaken(index: Int) {
        if (index < 0 || index >= icons.size) return
        if (!taken.add(index)) return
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
        // 展开时先摆好位置，站定之后再开始「跳动」。
        if (appearance.animate) handler.postDelayed(bounceRestartAction, ENTER_DURATION_MS)
        return true
    }

    /** 把这一行收回气泡堆（被替换时也走这里）。 */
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
        collapsedListener()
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
        // 已经点开的这一颗留个"已读"的淡影：它不再响应点击，用户还能接着挑下一颗。
        val takenAlpha = if (index in taken) 0.35f else 1f
        val layer = canvas.saveLayerAlpha(
            0f,
            0f,
            width.toFloat(),
            height.toFloat(),
            Math.round(255f * minOf(1f, p * 1.4f) * takenAlpha),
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

    /** 展开的那一颗的半径：跟随「气泡大小」设置。 */
    private fun bubbleRadius(): Float =
        dp(BubbleGeometry.CORE_RADIUS_DP) * appearance.bubbleScale

    /** 图标半径：与主气泡同一比例（20/29），再跟随「图标大小」设置。 */
    private fun iconRadius(radius: Float): Float =
        radius * (BubbleGeometry.ICON_RADIUS_DP / BubbleGeometry.CORE_RADIUS_DP) *
            appearance.iconScale

    /**
     * 这一颗在「跳动」周期里的形变；没有开启常驻动效、或处于两次跳动之间时返回 null。
     *
     * 每颗错开一点相位，一排气泡才会像主气泡那样一颗接一颗地弹，而不是齐刷刷地跳。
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
     * 应用角标：与主气泡（BubbleSurfaceView）同一套几何——
     * 圆心正好落在玻璃圆的边缘上，一半露在外面。
     *
     * 展开的一排里每颗都画角标，用户才认得出哪一颗来自哪个应用。
     */
    private fun drawBadge(canvas: Canvas, badge: Drawable, x: Float, y: Float, radius: Float) {
        val size = dp(BubbleGeometry.BADGE_BASE_DP) * appearance.badgeScale *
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
                    // 与主气泡一致：点中一颗就给系统的点按反馈，强度与开关跟随系统触感设置。
                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    clickListener(hit)
                    // 选中的这一颗不带走整排：用户还能接着点下一颗（收起动画本身会掉帧）。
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
            if (index in taken) continue
            val dx = x - slotX(index)
            val dy = y - slotY(index)
            if (dx * dx + dy * dy <= radius * radius) return index
        }
        return -1
    }

    /** 错峰的条目进度：这一行从源气泡开始，一颗一颗地展开。 */
    private fun itemProgress(index: Int): Float {
        val delay = minOf(0.42f, 0.05f + index * 0.05f)
        val value = maxOf(0f, minOf(1f, (progress - delay) / (1f - delay)))
        return smooth(value)
    }

    /** 相邻两颗的间距：与气泡等比缩放，放大气泡时不会挤在一起。 */
    private fun gap(): Float = dp(GAP_DP) * appearance.bubbleScale

    /** 每一格的步长（气泡直径 + 间距）。 */
    private fun slotStep(): Float = bubbleRadius() * 2f + gap()

    /** 一行能放几颗：与平台气泡行一致最多 5 颗，窄屏按宽度收。 */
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
     * 原地展开的横向位置：整行以源气泡的横坐标居中；
     * 气泡贴着屏幕边时整行平移，保证每一颗都完整留在屏幕内。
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
     * 贴边的气泡才不会把这一排顶出屏幕。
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

        /** 相邻两颗的相位差：一排气泡交替跳动，不是齐刷刷地弹。 */
        private const val BOUNCE_STAGGER = 0.06f

        /** 这么久没有操作就把这一行收回气泡堆。 */
        private const val IDLE_COLLAPSE_MS = 4_200L
        private val MATERIAL_DECELERATE =
            PathInterpolator(0.05f, 0.70f, 0.10f, 1.00f)
        private val MATERIAL_ACCELERATE =
            PathInterpolator(0.30f, 0.00f, 0.80f, 0.15f)
    }
}
