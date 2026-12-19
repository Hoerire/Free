package io.github.hoerire.free.hook

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View
import io.github.hoerire.free.log.ModuleLog
import kotlin.math.min
import io.github.hoerire.free.runtime.OemReflection

/**
 * 返回手势箭头的方向提示：侧滑拉出后手指向上/向下移动，箭头绕自身旋转至 ±45°。
 *
 * 原厂箭头只有「朝左」（或右边缘的右向）一个方向。模块的返回手势本身就用上滑/下拉
 * 作为动作入口，但界面无任何反馈。此处仅修改绘制，不改手势与判定：
 * [PredictiveBackSwipeHook] 在跟踪到足够竖向位移时写入 [set]，SystemUI 的
 * `BackPanel#onDraw` 被拦截时按角度重绘（背景保持不变，仅旋转箭头路径）。
 *
 * 重绘须与原实现逐行对齐：仅复制绘制，不修改动画与状态字段；
 * 任一步取不到字段即整体放弃并退回原绘制，保证最坏情况仅是缺少倾斜。
 */
internal object PredictiveBackArrowTilt {

    private const val BACK_PANEL = "com.android.systemui.navigationbar.gestural.BackPanel"
    private const val VENDOR_VIEW =
        "com.oplus.systemui.navigationbar.gesture.sidegesture.view.SideGestureNavView"

    /** 阴影跟随的剪切强度：1.0 对应 45°，取 0.55 以避免整块形状拉伸过度。 */
    private const val SHEAR_RATIO = 0.55f

    /** 每帧向目标角度靠拢的比例：0.28 约 6–8 帧完成，换向时视觉上连续。 */
    private const val EASE = 0.28f

    /** 目标角度：上滑取正值（箭头尖端向上），下拉取负值（尖端向下）；0 表示不接管。 */
    @Volatile
    private var targetDegrees = 0f

    /** 当前绘制角度：每帧向目标缓动，避免换向时突变。 */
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
        if (loggedFrames.add((tilt / 5f).toInt() * 5f)) {
            ModuleLog.debug(ModuleLog.TAG) { "PREDICTIVE_BACK_TILT_FRAME_" + tilt.toInt() }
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
            val isLeftPanel = OemReflection.readField(view, "isLeftPanel") as? Boolean ?: return false
            if (loggedSides.add("panel" + isLeftPanel)) {
                ModuleLog.debug(ModuleLog.TAG) {
                    "PREDICTIVE_BACK_TILT_PANEL_" + (if (isLeftPanel) "left" else "right")
                }
            }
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
            // 箭头路径本身朝左；两侧都统一镜像一次，保证「左缘朝右、右缘朝左」都指向屏幕内：
            // 左面板只经过内层镜像 -> 朝右；右面板外层已镜像一次，再经内层镜像抵消 -> 朝左。
            canvas.scale(-1.0f, 1.0f, 0.0f, 0.0f)
            canvas.translate(-arrowLength, 0.0f)
            // 旋转作用在镜像前的坐标上，水平镜像不改变纵向，因此 tilt 正负仍对应上/下。
            canvas.rotate(tilt, arrowLength / 2.0f, 0.0f)

            arrowPath.reset()
            arrowPath.moveTo(arrowLength, -arrowHeight)
            arrowPath.lineTo(0.0f, 0.0f)
            arrowPath.lineTo(arrowLength, arrowHeight)
            arrowPath.moveTo(arrowLength, -arrowHeight)
            arrowPaint.alpha = (min(arrowAlpha, backgroundAlpha) * 255.0f).toInt()
            canvas.drawPath(arrowPath, arrowPaint)
            canvas.restore()

            // 宿主原方法在此结束一次延迟统计；省略仅少一条性能数据，不影响画面。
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
                // 原实现绘制完成后清除标志；不清除则倾斜期间每帧重复上报一次。
                OemReflection.writeField(view, "trackingBackArrowLatency", false)
            }
            true
        }.getOrElse {
            ModuleLog.debug(ModuleLog.TAG) { "PREDICTIVE_BACK_TILT_DRAW_FAILED " + it }
            false
        }
    }

    /**
     * ColorOS 侧滑预览的重绘：底色贝塞尔 + 箭头位图，箭头按角度旋转。
     *
     * 原实现的箭头是 Bitmap 经 `getBackIconMatrix()` 落位，所以旋转要绕位图在视图里的中心，
     * 不能直接绕画布原点。左右两侧原厂视图共用同一张朝左的位图，倾斜角两侧统一取同一个
     * 符号；`position`（0=左窗口，1=右窗口）用于把箭头水平镜像到「指向屏幕内」，并且让
     * 剪切以各自屏幕边缘为锚点（左右互为镜像），不参与倾斜角符号判定（按侧取反会让左缘的
     * 上下方向反向）。
     */
    fun drawVendorTilted(view: View, canvas: Canvas): Boolean {
        val tilt = frame()
        return runCatching {
            val bezierPaint = OemReflection.readField(view, "bezierPaint") as? Paint ?: return false
            val borderPaint = OemReflection.readField(view, "borderPaint") as? Paint ?: return false
            val iconPaint = OemReflection.readField(view, "iconPaint") as? Paint ?: return false
            val calculator = OemReflection.callNoArg(view, "getBezierCalculator") ?: return false
            val path = OemReflection.callNoArg(calculator, "getPath") as? Path ?: return false
            val position = OemReflection.readField(view, "position") as? Int ?: return false

            canvas.save()
            // 阴影跟随：按方向对整块预览做纵向剪切（非旋转）；剪切须以各自的
            // 屏幕边缘为锚点，且左右互为镜像：
            //   左缘（position=0，局部 x=0 即屏幕边缘）：y' = y + shear * x
            //   右缘（position=1，局部 x=width 即屏幕边缘）：y' = y + shear * (width - x)
            // 两侧若均使用 y' = y + shear * x：右缘整块会被平移 shear*width，且左右箭头的
            // 斜切方向不互为镜像，倾斜时两侧箭头外观不一致。按边缘锚定后，
            // 左右画布变换关于视图中线互为镜像，箭头仅保留指向屏幕内的水平朝向差异。
            val shear = (tilt / 45f) * SHEAR_RATIO
            if (shear != 0f) {
                val lean = android.graphics.Matrix()
                if (position == 0) {
                    lean.setSkew(0f, shear)
                } else {
                    lean.setSkew(0f, -shear)
                    lean.postTranslate(0f, shear * view.width.toFloat())
                }
                canvas.concat(lean)
            }
            canvas.drawPath(path, bezierPaint)
            canvas.drawPath(path, borderPaint)

            val state = OemReflection.readField(view, "gestureState") as? Int ?: -1
            val icon = OemReflection.readField(view, "backIcon") as? android.graphics.Bitmap
            var mirrored = false
            if ((state == 1 || state == 2) && icon != null && !icon.isRecycled) {
                val matrix = OemReflection.callNoArg(calculator, "getBackIconMatrix")
                    as? android.graphics.Matrix ?: return false
                val bounds = android.graphics.RectF(0f, 0f, icon.width.toFloat(), icon.height.toFloat())
                matrix.mapRect(bounds)
                // 原厂位图（navbar_side_gesture_back，已从 SystemUI.apk 解码核对）本地朝左。
                // SideGestureViewManager 字节码：navLeftView position=0 放在 x=0（左缘），
                // navRightView position=1 放在 x=screenWidth-width（右缘）。原厂 LTR 下矩阵不旋转，
                // 两侧均绘制朝左：右缘朝内（正常），左缘朝外（缺陷）。此处统一强制指向屏幕内：
                // 左缘（0）朝右，右缘（1）朝左。RTL 下矩阵 preRotate(180°) 把本地朝左映射成朝右，
                // 因此通过矩阵映射本地箭头向量 (-1,0) 判断当前屏幕朝向，而非硬编码。
                val baseDirection = floatArrayOf(-1f, 0f)
                matrix.mapVectors(baseDirection)
                val basePointsRight = baseDirection[0] > 0f
                val wantRight = position == 0
                val mirror = basePointsRight != wantRight
                mirrored = mirror
                if (loggedSides.add("vendor" + position)) {
                    ModuleLog.debug(ModuleLog.TAG) {
                        "PREDICTIVE_BACK_TILT_VENDOR_SIDE_p" + position +
                            "_ld" + view.layoutDirection +
                            "_baseRight" + basePointsRight +
                            "_mirror" + mirror
                    }
                }
                // 先调用 scale 再 rotate：Canvas 预连接顺序等价于位图先旋转再水平镜像。
                // 水平镜像仅翻转 x，不改变纵向；纵向倾斜符号取决于旋转前（基准）的朝向：
                // 朝右的箭头须用 -tilt（顺时针会使上滑变为向下），朝左的箭头直接使用 tilt。
                if (mirror) {
                    canvas.scale(-1f, 1f, bounds.centerX(), bounds.centerY())
                }
                val rotation = if (basePointsRight) -tilt else tilt
                canvas.rotate(rotation, bounds.centerX(), bounds.centerY())
                canvas.drawBitmap(icon, matrix, iconPaint)
            }
            canvas.restore()
            if (loggedFrames.add((tilt / 5f).toInt() * 5f + 1000f + position * 100f)) {
                ModuleLog.debug(ModuleLog.TAG) {
                    "PREDICTIVE_BACK_TILT_VENDOR_" + tilt.toInt() + "_p" + position +
                        (if (mirrored) "_m" else "_n")
                }
            }
            true
        }.getOrElse {
            ModuleLog.debug(ModuleLog.TAG) { "PREDICTIVE_BACK_TILT_VENDOR_FAILED " + it }
            false
        }
    }

    /** 每档角度只打一行，避免手势期间刷屏。 */
    private val loggedFrames = java.util.concurrent.ConcurrentHashMap.newKeySet<Float>()

    /** 每个面板/左右窗口只打一行侧别日志，确认 position 与镜像映射。 */
    private val loggedSides = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    private fun pos(view: View, name: String): Float? {
        val animated = OemReflection.readField(view, name) ?: return null
        return OemReflection.callNoArg(animated, "getPos") as? Float
    }
}
