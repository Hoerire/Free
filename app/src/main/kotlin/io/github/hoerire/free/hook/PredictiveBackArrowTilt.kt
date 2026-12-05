package io.github.hoerire.free.hook

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View
import io.github.hoerire.free.log.ModuleLog
import kotlin.math.min

/**
 * 返回手势箭头的方向提示：侧滑拉出后，手指往上/往下走，箭头绕自身旋转到 ±45°。
 *
 * 原厂箭头只有「朝左」（或右边缘的右向）一个方向。模块的侧滑扩展本身就用上滑/下拉
 * 作为动作入口，但画面上没有任何反馈。这里只改绘制，不改手势与判定：
 * [PredictiveBackSwipeHook] 在跟踪到足够的竖向位移时写入 [set]，SystemUI 的
 * `BackPanel#onDraw` 被拦下时按角度重绘（背景仍按原样，只旋转箭头路径）。
 *
 * 重绘必须和原实现逐行对齐：只复制绘制，不碰动画与状态字段；
 * 任一步取不到字段就整体放弃、退回原绘制，保证最坏情况只是没有倾斜。
 */
internal object PredictiveBackArrowTilt {

    private const val BACK_PANEL = "com.android.systemui.navigationbar.gestural.BackPanel"
    private const val VENDOR_VIEW =
        "com.oplus.systemui.navigationbar.gesture.sidegesture.view.SideGestureNavView"

    /** 阴影跟随的剪切强度：1.0 表示 45°，取 0.55 免得整块形状被拉得太夸张。 */
    private const val SHEAR_RATIO = 0.55f

    /** 每帧向目标角度靠拢的比例：0.28 大约 6–8 帧走完，换向时看起来是连续的。 */
    private const val EASE = 0.28f

    /** 目标角度：+45 = 朝左上，-45 = 朝左下；0 表示不接管。 */
    @Volatile
    private var targetDegrees = 0f

    /** 当前绘制角度：每帧向目标缓动，避免换方向时突然跳过去。 */
    private var easedDegrees = 0f
    private val lock = Any()

    fun set(value: Float) {
        targetDegrees = value
    }

    /** 手势结束时直接归零：预览已经收起，不需要再做缓动。 */
    fun reset() {
        targetDegrees = 0f
        easedDegrees = 0f
    }

    /** 当前目标角度（写入侧用于避免重复赋值）。 */
    fun target(): Float = targetDegrees

    /** 是否还需要接管绘制（目标非零，或缓动还没走完）。 */
    fun isActive(): Boolean =
        targetDegrees != 0f || kotlin.math.abs(easedDegrees) > 0.5f

    /** 每帧推进一步缓动，返回本帧使用的角度。 */
    fun frame(): Float =
        synchronized(lock) {
            val diff = targetDegrees - easedDegrees
            easedDegrees += diff * EASE
            if (kotlin.math.abs(targetDegrees - easedDegrees) < 0.3f) easedDegrees = targetDegrees
            easedDegrees
        }

    fun panelClass(loader: ClassLoader): Class<*>? =
        runCatching { loader.loadClass(BACK_PANEL) }.getOrNull()

    /** ColorOS 自带的侧滑预览视图（窗口名 ColorSideGestureLeft/Right）。 */
    fun vendorClass(loader: ClassLoader): Class<*>? =
        runCatching { loader.loadClass(VENDOR_VIEW) }.getOrNull()

    /**
     * 按倾斜角度重绘一帧。返回 false 表示字段不全，调用方应退回原绘制。
     */
    fun drawTilted(view: View, canvas: Canvas): Boolean {
        val tilt = frame()
        if (kotlin.math.abs(tilt) < 0.75f) return false
        if (loggedFrames.add((tilt / 5f).toInt() * 5f)) {
            ModuleLog.debug("Free") { "PREDICTIVE_BACK_TILT_FRAME_" + tilt.toInt() }
        }
        return runCatching {
            val edge = pos(view, "backgroundEdgeCornerRadius") ?: return false
            val far = pos(view, "backgroundFarCornerRadius") ?: return false
            val halfHeight = (pos(view, "backgroundHeight") ?: return false) / 2f
            val backgroundWidth = pos(view, "backgroundWidth") ?: return false
            val pivotX = pos(view, "scalePivotX") ?: return false
            val horizontal = pos(view, "horizontalTranslation") ?: return false
            val vertical = pos(view, "verticalTranslation") ?: return false
            val scale = pos(view, "scale") ?: return false
            val backgroundAlpha = pos(view, "backgroundAlpha") ?: return false
            val arrowAlpha = pos(view, "arrowAlpha") ?: return false
            val arrowLength = pos(view, "arrowLength") ?: return false
            val arrowHeight = pos(view, "arrowHeight") ?: return false
            val arrowsPointLeft = OemReflection.readField(view, "arrowsPointLeft") as? Boolean ?: return false
            val isLeftPanel = OemReflection.readField(view, "isLeftPanel") as? Boolean ?: return false
            val backgroundPaint = OemReflection.readField(view, "arrowBackgroundPaint") as? Paint ?: return false
            val arrowPaint = OemReflection.readField(view, "arrowPaint") as? Paint ?: return false
            val arrowPath = OemReflection.readField(view, "arrowPath") as? Path ?: return false

            val width = view.width
            canvas.save()
            if (!isLeftPanel) {
                canvas.scale(-1.0f, 1.0f, width / 2.0f, 0.0f)
            }
            canvas.translate(horizontal, vertical + (view.height * 0.5f))
            canvas.scale(scale, scale, pivotX, 0.0f)

            val rect = RectF(0.0f, -halfHeight, backgroundWidth, halfHeight)
            val background = Path()
            background.addRoundRect(
                rect,
                floatArrayOf(edge, edge, far, far, far, far, edge, edge),
                Path.Direction.CW,
            )
            backgroundPaint.alpha = (backgroundAlpha * 255.0f).toInt()
            canvas.drawPath(background, backgroundPaint)

            canvas.translate((backgroundWidth - arrowLength) / 2.0f, 0.0f)
            // 与原实现一致：需要朝左时镜像画布；镜像空间里的旋转方向在屏幕上是反的。
            val mirrored = !(arrowsPointLeft xor isLeftPanel)
            if (mirrored) {
                canvas.scale(-1.0f, 1.0f, 0.0f, 0.0f)
                canvas.translate(-arrowLength, 0.0f)
            }
            // 外层（右面板）与内层（arrow 朝向）各可能镜像一次，两次抵消：
            // 不论左右面板，局部空间里的旋转量都等于屏幕上的期望角度。
            canvas.rotate(tilt, arrowLength / 2.0f, 0.0f)

            arrowPath.reset()
            arrowPath.moveTo(arrowLength, -arrowHeight)
            arrowPath.lineTo(0.0f, 0.0f)
            arrowPath.lineTo(arrowLength, arrowHeight)
            arrowPath.moveTo(arrowLength, -arrowHeight)
            arrowPaint.alpha = (min(arrowAlpha, backgroundAlpha) * 255.0f).toInt()
            canvas.drawPath(arrowPath, arrowPaint)
            canvas.restore()

            // 原实现在这里结一次延迟统计；漏掉只是少一条性能数据，不影响画面。
            if (OemReflection.readField(view, "trackingBackArrowLatency") == true) {
                val tracker = OemReflection.readField(view, "latencyTracker")
                if (tracker != null) {
                    runCatching {
                        tracker.javaClass
                            .getMethod("onActionEnd", Int::class.javaPrimitiveType)
                            .apply { isAccessible = true }
                            .invoke(tracker, 15)
                    }
                }
                // 原实现画完就清标志；不清的话倾斜期间每帧都会重复上报一次。
                OemReflection.writeField(view, "trackingBackArrowLatency", false)
            }
            true
        }.getOrElse {
            ModuleLog.debug("Free") { "PREDICTIVE_BACK_TILT_DRAW_FAILED " + it }
            false
        }
    }

    /**
     * ColorOS 侧滑预览的重绘：底色贝塞尔 + 箭头位图，箭头按角度旋转。
     *
     * 原实现的箭头是 Bitmap 经 `getBackIconMatrix()` 落位，所以旋转要绕位图在视图里的中心，
     * 不能直接绕画布原点。左右两侧的箭头朝向相反，按 `position` 取反号（实测校准）。
     */
    fun drawVendorTilted(view: View, canvas: Canvas): Boolean {
        val tilt = frame()
        if (kotlin.math.abs(tilt) < 0.75f) return false
        return runCatching {
            val bezierPaint = OemReflection.readField(view, "bezierPaint") as? Paint ?: return false
            val borderPaint = OemReflection.readField(view, "borderPaint") as? Paint ?: return false
            val iconPaint = OemReflection.readField(view, "iconPaint") as? Paint ?: return false
            val calculator = OemReflection.callNoArg(view, "getBezierCalculator") ?: return false
            val path = OemReflection.callNoArg(calculator, "getPath") as? Path ?: return false
            val position = OemReflection.readField(view, "position") as? Int ?: 0

            canvas.save()
            // 阴影跟随：按方向对整块预览做纵向剪切（不是旋转）。
            // 边缘 x=0 不动，越靠里的部分按方向抬/压，形状仍然贴着屏幕边缘。
            val strength = (tilt / 45f) * SHEAR_RATIO
            val shear = if (position == 0) -strength else strength
            if (shear != 0f) {
                val lean = android.graphics.Matrix()
                lean.setSkew(0f, shear)
                canvas.concat(lean)
            }
            canvas.drawPath(path, bezierPaint)
            canvas.drawPath(path, borderPaint)

            val state = OemReflection.readField(view, "gestureState") as? Int ?: -1
            val icon = OemReflection.readField(view, "backIcon") as? android.graphics.Bitmap
            if ((state == 1 || state == 2) && icon != null && !icon.isRecycled) {
                val matrix = OemReflection.callNoArg(calculator, "getBackIconMatrix")
                    as? android.graphics.Matrix ?: return false
                val bounds = android.graphics.RectF(0f, 0f, icon.width.toFloat(), icon.height.toFloat())
                matrix.mapRect(bounds)
                // 左缘（position=0）箭头朝右，上抬要逆时针；右缘反之。
                canvas.rotate(if (position == 0) -tilt else tilt, bounds.centerX(), bounds.centerY())
                canvas.drawBitmap(icon, matrix, iconPaint)
            }
            canvas.restore()
            if (loggedFrames.add((tilt / 5f).toInt() * 5f + 1000f)) {
                ModuleLog.debug("Free") { "PREDICTIVE_BACK_TILT_VENDOR_" + tilt.toInt() + "_p" + position }
            }
            true
        }.getOrElse {
            ModuleLog.debug("Free") { "PREDICTIVE_BACK_TILT_VENDOR_FAILED " + it }
            false
        }
    }

    /** 每档角度只打一行，避免手势期间刷屏。 */
    private val loggedFrames = java.util.concurrent.ConcurrentHashMap.newKeySet<Float>()

    private fun pos(view: View, name: String): Float? {
        val animated = OemReflection.readField(view, name) ?: return null
        return OemReflection.callNoArg(animated, "getPos") as? Float
    }
}
