package io.github.hoerire.free.hook

import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.Rect
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.view.ViewParent
import android.widget.ImageView
import io.github.hoerire.free.log.ModuleLog
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import java.lang.reflect.Field
import java.util.Collections
import java.util.WeakHashMap

/**
 * 状态栏通知图标单色化（「系统增强 → 状态图标 → 单色图标」）。
 *
 * 目标：收起态主状态栏左侧的通知小图标统一成系统当前的通知图标颜色——亮色页面系统
 * 已经是黑色、暗色页面已经是亮色——不自己判壁纸。
 *
 * 颜色来源（ColorOS 17 / SystemUI 17.99 反编译确认）：
 * - 通知图标由 StatusBarIconViewBinder.bindIconColors / bindColor 驱动；
 * - 每条图标先 setStaticDrawableColor(...)，只有 pre-L 灰度图标会拿到颜色矩阵；
 * - 紧接着 setDecorColor(notificationIconColors.getTint())，参数就是系统算好的当前 tint，
 *   并且在亮/暗变化时重新 emit。
 *
 * 为什么不能直接对整张图 SRC_IN：很多应用（包括 DSH 自己）的通知小图标就是**不透明的
 * 启动器图标**（白底 + 彩色图案），alpha 是满的；单色滤镜只会得到一块实心方块，图案全丢。
 *
 * 因此这里分两步：
 * 1. 把 drawable 渲染成位图，取最外圈主色当背景色；若图标是透明底线稿或背景不统一，
 *    退回普通 imageTintList（原来的 SRC_IN 方案）；
 * 2. 背景统一且不透明时，按「与背景色的距离」生成 alpha 遮罩（背景透明、图案保留），
 *    用白色位图 + 系统 tint 上色。这样白底蓝鲸会得到鲸鱼轮廓，微信绿底白气泡会得到气泡，
 *    照片/复杂底色（Skip）保持原样，不强行压成色块。
 *
 * 只处理主 StatusBarWindowView 的通知图标区；系统图标不经过 StatusBarIconView，
 * 天然不会命中。会话头像（mShowsConversation）保持原样。
 */
internal class NotificationIconMonoHook(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val mainLooper = Looper.getMainLooper()

    /** 开关（含模块总开关）。只在主线程读写；关闭时不产生任何绘制/反射开销。 */
    @Volatile
    private var enabled = false

    /** 原厂 tint：关闭开关时按原值恢复，不一律设 null。 */
    private class OriginalTint(val tint: ColorStateList?, val mode: PorterDuff.Mode?)

    /** 已经替换成遮罩的图标：源 drawable → 遮罩 drawable。 */
    private class MaskState(val source: Drawable, val mask: BitmapDrawable)

    private sealed class Outcome {
        class Masked(val drawable: BitmapDrawable) : Outcome()
        object Plain : Outcome()
        object Skip : Outcome()
    }

    private val originals = WeakHashMap<ImageView, OriginalTint>()

    /** 最近一次从系统拿到的通知图标颜色；开关关闭期间也记，重新打开时立刻补染。 */
    private val lastColors = WeakHashMap<ImageView, Int>()

    /** 已确认属于主状态栏通知图标区的视图；只缓存肯定的结果。 */
    private val notificationIcons = WeakHashMap<ImageView, Boolean>()

    private val masks = WeakHashMap<ImageView, MaskState>()

    /** 我们生成的遮罩 drawable；setImageDrawable 拦截里据此避免递归。 */
    private val maskDrawables: MutableSet<Drawable> =
        Collections.newSetFromMap(WeakHashMap<Drawable, Boolean>())

    /** 背景不统一/像照片的图标：保持原样，不再反复尝试抠图。 */
    private val skipped = WeakHashMap<ImageView, Boolean>()

    private var showsConversationField: Field? = null
    private var showsConversationResolved = false
    private var applyCount = 0
    private val reported = Collections.synchronizedSet(HashSet<String>())

    fun install(classLoader: ClassLoader) {
        val viewClass =
            runCatching {
                Class.forName(VIEW_CLASS, false, classLoader)
            }.getOrNull()
        if (viewClass == null) {
            ModuleLog.warn("MONO_ICON_NO_VIEW_CLASS")
            return
        }
        val setDecorColor =
            runCatching {
                viewClass.getDeclaredMethod("setDecorColor", Int::class.javaPrimitiveType)
            }.getOrNull()
        if (setDecorColor == null) {
            ModuleLog.warn("MONO_ICON_NO_SET_DECOR")
            return
        }
        setDecorColor.isAccessible = true
        runCatching {
            module
                .hook(setDecorColor)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.systemui.mono_notification_icons")
                .intercept { chain ->
                    val result = chain.proceed()
                    val view = chain.thisObject as? ImageView
                    val color = chain.args.getOrNull(0) as? Int
                    if (view != null && color != null) {
                        if (Looper.myLooper() === mainLooper) {
                            onDecorColor(view, color)
                        } else {
                            mainHandler.post { onDecorColor(view, color) }
                        }
                    }
                    result
                }
        }.onSuccess {
            ModuleLog.info("MONO_ICON_INSTALLED_1")
        }.onFailure {
            ModuleLog.warn("MONO_ICON_HOOK_FAILED", it)
            return
        }
        runCatching { hookImageDrawable(classLoader) }.onFailure {
            ModuleLog.warn("MONO_ICON_DRAWABLE_HOOK_FAILED", it)
        }
        // 初始快照与后续变更都走同一个入口：effective 已经包含模块总开关。
        configuration.observe { snapshot -> setEnabled(snapshot.monoNotificationIconsEffective) }
    }

    /**
     * 宿主每更新一次通知都会 updateDrawable → ImageView.setImageDrawable，
     * 把我们的遮罩换回原图；这里在换完后再套一次。
     */
    private fun hookImageDrawable(classLoader: ClassLoader) {
        val imageViewClass = runCatching {
            Class.forName("android.widget.ImageView", false, classLoader)
        }.getOrNull() ?: return
        val method =
            runCatching {
                imageViewClass.getDeclaredMethod("setImageDrawable", Drawable::class.java)
            }.getOrNull() ?: return
        method.isAccessible = true
        module
            .hook(method)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId("free.systemui.mono_notification_drawable")
            .intercept { chain ->
                val result = chain.proceed()
                val view = chain.thisObject as? ImageView
                val drawable = chain.args.getOrNull(0) as? Drawable
                if (enabled && view != null && drawable != null &&
                    view.javaClass.name == VIEW_CLASS &&
                    !maskDrawables.contains(drawable)
                ) {
                    if (Looper.myLooper() === mainLooper) {
                        onDrawableChanged(view)
                    } else {
                        mainHandler.post { onDrawableChanged(view) }
                    }
                }
                result
            }
    }

    private fun setEnabled(next: Boolean) {
        if (next == enabled) return
        enabled = next
        val action =
            Runnable {
                if (enabled) {
                    reapplyAll()
                } else {
                    restoreAll()
                }
            }
        if (Looper.myLooper() === mainLooper) action.run() else mainHandler.post(action)
    }

    /**
     * setDecorColor 的拦截点：参数就是系统当前的通知图标 tint。
     * 关闭时也记颜色，重新打开时已存在的图标不必等下一次亮/暗切换。
     */
    private fun onDecorColor(view: ImageView, color: Int) {
        if (color == 0 || Color.alpha(color) == 0) return
        if (!isMainBarNotificationIcon(view)) return
        lastColors[view] = color
        if (!enabled) return
        if (showsConversation(view)) return
        ensureGlyph(view, color)
    }

    private fun onDrawableChanged(view: ImageView) {
        if (!enabled) return
        val color = lastColors[view] ?: return
        if (!isMainBarNotificationIcon(view)) return
        if (showsConversation(view)) return
        ensureGlyph(view, color)
    }

    /** 确保当前 drawable 已经按目标颜色处理：线稿直接 tint，整块彩图先抠底。 */
    private fun ensureGlyph(view: ImageView, color: Int) {
        val current = view.drawable ?: return
        val existing = masks[view]
        if (existing != null && existing.mask === current) {
            applyTint(view, color)
            return
        }
        if (maskDrawables.contains(current)) {
            applyTint(view, color)
            return
        }
        if (skipped[view] == true) return
        val outcome = runCatching { buildMask(view, current) }.getOrNull() ?: return
        when (outcome) {
            is Outcome.Masked -> {
                skipped.remove(view)
                masks[view] = MaskState(current, outcome.drawable)
                maskDrawables.add(outcome.drawable)
                // 会再次进入 setImageDrawable 拦截；maskDrawables 命中后直接放行。
                view.setImageDrawable(outcome.drawable)
                applyTint(view, color)
                report("MONO_ICON_GLYPH_OK")
            }
            Outcome.Plain -> {
                skipped.remove(view)
                applyTint(view, color)
                report("MONO_ICON_PLAIN")
            }
            Outcome.Skip -> {
                skipped[view] = true
                clearTint(view)
                report("MONO_ICON_SKIP_COMPLEX")
            }
        }
    }

    /**
     * 把源 drawable 渲染成小位图，识别「整块底色」并抠成 alpha 遮罩。
     *
     * 判定：不透明覆盖率高、最外圈颜色统一 → 抠底；覆盖率低（本来就是透明底线稿）→ Plain；
     * 边缘颜色杂乱（照片/复杂插画）→ Skip，保持原样。
     */
    private fun buildMask(view: ImageView, source: Drawable): Outcome {
        val intrinsicW = source.intrinsicWidth
        val intrinsicH = source.intrinsicHeight
        val width =
            intrinsicW.takeIf { it in 1..384 }
                ?: view.width.takeIf { it in 1..384 }
                ?: 96
        val height =
            intrinsicH.takeIf { it in 1..384 }
                ?: view.height.takeIf { it in 1..384 }
                ?: 96
        // 宿主可能已经给 drawable 套了颜色/矩阵；在副本上抠图，必须看原始像素。
        // 不用 getTintList()/getTintMode()：这两个 getter 在编译用的 android.jar 里不可见。
        val probe =
            runCatching { source.constantState?.newDrawable(view.resources)?.mutate() }
                .getOrNull() ?: return Outcome.Plain
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val oldBounds = probe.copyBounds()
        try {
            probe.setTintList(null)
            probe.setTintMode(null)
            probe.setColorFilter(null)
            probe.setBounds(0, 0, width, height)
            probe.draw(canvas)
        } finally {
            probe.bounds = oldBounds
        }
        val total = width * height
        val pixels = IntArray(total)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        bitmap.recycle()

        var opaque = 0
        for (pixel in pixels) {
            if ((pixel ushr 24) >= 250) opaque++
        }
        val coverage = opaque.toFloat() / total

        val masked = IntArray(total)
        var kept = 0
        if (coverage < 0.35f) {
            // 透明底线稿：alpha 本身就是图案，直接拿来归一化。
            for (index in 0 until total) {
                val alpha = pixels[index] ushr 24
                masked[index] = (alpha shl 24) or 0x00FFFFFF
                if (alpha > 8) kept++
            }
            report("MONO_ICON_STATS_c${(coverage * 100).toInt()}_line")
        } else {
            // 背景色取最外圈不透明像素的平均值，容差按外圈自身的离散程度（90 分位）定。
            // 只数直方图会漏掉带渐变的底色：短信图标绿色分成多个色阶，最大色阶只有 23%，
            // 被当成「没有主色」直接跳过，于是保留成彩色方块。
            val ring = (minOf(width, height) / 24).coerceAtLeast(1)
            var ringTotal = 0
            var ringOpaque = 0
            var sumR = 0L
            var sumG = 0L
            var sumB = 0L
            val ringPixels = ArrayList<Int>()
            for (y in 0 until height) {
                val edgeY = y < ring || y >= height - ring
                for (x in 0 until width) {
                    if (!edgeY && x >= ring && x < width - ring) continue
                    ringTotal++
                    val pixel = pixels[y * width + x]
                    if ((pixel ushr 24) < 250) continue
                    ringOpaque++
                    ringPixels.add(pixel)
                    sumR += (pixel shr 16) and 0xFF
                    sumG += (pixel shr 8) and 0xFF
                    sumB += pixel and 0xFF
                }
            }
            if (ringOpaque == 0 || ringOpaque * 100 / ringTotal.coerceAtLeast(1) < 45) {
                // 外圈大半透明（圆角很大/线稿）：按 alpha 当图案。
                for (index in 0 until total) {
                    val alpha = pixels[index] ushr 24
                    masked[index] = (alpha shl 24) or 0x00FFFFFF
                    if (alpha > 8) kept++
                }
                report("MONO_ICON_STATS_ringline")
            } else {
                val bgR = (sumR / ringOpaque).toInt()
                val bgG = (sumG / ringOpaque).toInt()
                val bgB = (sumB / ringOpaque).toInt()
                val ringDistances = IntArray(ringPixels.size)
                for (i in ringPixels.indices) {
                    val pixel = ringPixels[i]
                    ringDistances[i] =
                        maxOf(
                            kotlin.math.abs(((pixel shr 16) and 0xFF) - bgR),
                            kotlin.math.abs(((pixel shr 8) and 0xFF) - bgG),
                            kotlin.math.abs((pixel and 0xFF) - bgB),
                        )
                }
                ringDistances.sort()
                val p90 = ringDistances[(ringDistances.size * 9 / 10).coerceAtMost(ringDistances.size - 1)]
                if (p90 > 80) {
                    report("MONO_ICON_SKIP_COMPLEX_EDGE_${p90}")
                    return Outcome.Skip
                }
                // 渐变底色（短信的绿色）外圈很均匀，但越往中间色阶差越大；
                // 只用外圈分位数会把中间残留成半透明噪声，这里给一个下限。
                val tolerance = p90.coerceAtLeast(28)
                report(
                    "MONO_ICON_BG_${source.javaClass.simpleName}_${width}x${height}" +
                        "_c${(coverage * 100).toInt()}_t${tolerance}" +
                        "_${Integer.toHexString((0xFF shl 24) or (bgR shl 16) or (bgG shl 8) or bgB)}",
                )
                for (index in 0 until total) {
                    val pixel = pixels[index]
                    val alpha = pixel ushr 24
                    if (alpha == 0) continue
                    val distance =
                        maxOf(
                            kotlin.math.abs(((pixel shr 16) and 0xFF) - bgR),
                            kotlin.math.abs(((pixel shr 8) and 0xFF) - bgG),
                            kotlin.math.abs((pixel and 0xFF) - bgB),
                        )
                    val ratio = ((distance - tolerance) / 55.0).coerceIn(0.0, 1.0)
                    val outAlpha = (ratio * alpha).toInt()
                    if (outAlpha > 8) kept++
                    masked[index] = (outAlpha shl 24) or 0x00FFFFFF
                }
            }
            // 整块纯色、没有可辨认图案：保持原样比留一个色块好。
            if (kept * 100 / total < 2) {
                report("MONO_ICON_SKIP_FLAT_k${kept * 100 / total}")
                return Outcome.Skip
            }
        }
        if (kept == 0) return Outcome.Skip

        // 关键：按图案实际包围盒裁切，再统一缩放到同一个方框。
        // 不同应用的图标留白差很多（自适应图标的前景只占中间一小块），
        // 只换透明度不裁切的话，状态栏里就会一大一小。
        var left = width
        var top = height
        var right = -1
        var bottom = -1
        for (y in 0 until height) {
            for (x in 0 until width) {
                // 只按“实心图案”取包围盒；<96 的半透明像素多是图标自带的投影/阴影，
                // 把它们算进去会把真正图案（短信的气泡）压得很小。
                if ((masked[y * width + x] ushr 24) > 200) {
                    if (x < left) left = x
                    if (x > right) right = x
                    if (y < top) top = y
                    if (y > bottom) bottom = y
                }
            }
        }
        if (right < left || bottom < top) return Outcome.Skip
        val boxW = right - left + 1
        val boxH = bottom - top + 1
        // 统一「视觉高度」：目标高度 = 状态栏槽位高度的 0.9（实测与右侧闹钟一致，约 38px）。
        // 宽度最多占满方框；宽扁图案在宽度受限时最多纵向拉伸 18%，避免鲸鱼/微信这类
        // 图标看起来比方形图标小一截。targetPx 按 dp 推导，2K/不同密度下比例不变。
        val density = view.resources.displayMetrics.density
        val targetPx = maxOf(80, (30f * density).toInt())
        val targetH = targetPx * 0.9f
        val scale = minOf(targetPx.toFloat() / boxW, targetH / boxH)
        val drawW = (boxW * scale).toInt().coerceIn(1, targetPx)
        var drawH = (boxH * scale).toInt().coerceIn(1, targetPx)
        val stretch = (targetH / drawH).coerceIn(1f, 1.18f)
        drawH = (drawH * stretch).toInt().coerceIn(1, targetPx)
        val offsetX = (targetPx - drawW) / 2
        val offsetY = (targetPx - drawH) / 2

        val sourceBitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        sourceBitmap.setPixels(masked, 0, width, 0, 0, width, height)
        val maskBitmap = Bitmap.createBitmap(targetPx, targetPx, Bitmap.Config.ARGB_8888)
        val maskCanvas = Canvas(maskBitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        maskCanvas.drawBitmap(
            sourceBitmap,
            Rect(left, top, right + 1, bottom + 1),
            Rect(offsetX, offsetY, offsetX + drawW, offsetY + drawH),
            paint,
        )
        sourceBitmap.recycle()
        runCatching {
            maskBitmap.density = view.resources.displayMetrics.densityDpi
        }
        val iconScale =
            runCatching {
                (view.javaClass.getMethod("getIconScale").invoke(view) as? Float)
            }.getOrNull() ?: 1f
        report(
            "MONO_ICON_MASK_src${width}x${height}_box${boxW}x${boxH}" +
                "_draw${drawW}x${drawH}_t${targetPx}_k${kept * 100 / total}" +
                "_v${view.width}x${view.height}_s$iconScale",
        )
        return Outcome.Masked(
            SizedBitmapDrawable(view.resources, maskBitmap, targetPx, targetPx),
        )
    }

    private fun applyTint(view: ImageView, color: Int) {
        val current = view.imageTintList
        if (current != null &&
            current.defaultColor == color &&
            view.imageTintMode == PorterDuff.Mode.SRC_IN
        ) {
            return
        }
        if (!originals.containsKey(view)) {
            originals[view] = OriginalTint(view.imageTintList, view.imageTintMode)
        }
        view.imageTintMode = PorterDuff.Mode.SRC_IN
        view.imageTintList = ColorStateList.valueOf(color)
        applyCount++
        report("MONO_ICON_APPLY_" + Integer.toHexString(color))
        if (applyCount == 1) report("MONO_ICON_FIRST_APPLY")
    }

    private fun clearTint(view: ImageView) {
        val original = originals.remove(view) ?: return
        runCatching {
            view.imageTintMode = original.mode
            view.imageTintList = original.tint
            view.invalidate()
        }
    }

    /** 设置从关到开：已存在的图标立刻补处理。 */
    private fun reapplyAll() {
        if (lastColors.isEmpty()) return
        var count = 0
        for ((view, color) in ArrayList(lastColors.entries)) {
            if (!isMainBarNotificationIcon(view)) continue
            if (showsConversation(view)) continue
            ensureGlyph(view, color)
            count++
        }
        if (count > 0) report("MONO_ICON_REAPPLY_$count")
    }

    /** 设置从开到关：换回原 drawable，并恢复每个图标记录的原始 tint。 */
    private fun restoreAll() {
        for ((view, state) in ArrayList(masks.entries)) {
            runCatching {
                if (view.drawable === state.mask) view.setImageDrawable(state.source)
            }
        }
        masks.clear()
        maskDrawables.clear()
        skipped.clear()
        var count = 0
        for ((view, original) in ArrayList(originals.entries)) {
            runCatching {
                view.imageTintMode = original.mode
                view.imageTintList = original.tint
                view.invalidate()
                count++
            }
        }
        originals.clear()
        report("MONO_ICON_RESTORE_$count")
    }

    /**
     * 是否属于主状态栏的通知图标区。
     *
     * 向上找 notificationIcons / notification_icon_area，并要求根视图是
     * StatusBarWindowView：下拉面板、AOD、锁屏通知列表即使复用了 StatusBarIconView
     * 也不会命中。视图在构造阶段还没有父级，此时返回 false（不缓存）。
     */
    private fun isMainBarNotificationIcon(view: ImageView): Boolean {
        if (notificationIcons[view] == true) return true
        var parent: ViewParent? = view.parent
        var inArea = false
        var depth = 0
        while (parent is View && depth < 16) {
            val candidate = parent
            if (candidate is ViewGroup &&
                candidate.javaClass.name.contains("NotificationIconContainer")
            ) {
                inArea = true
            }
            if (candidate.id != View.NO_ID) {
                val name =
                    runCatching { candidate.resources.getResourceEntryName(candidate.id) }
                        .getOrNull()
                if (name == "notificationIcons" || name == "notification_icon_area") {
                    inArea = true
                }
            }
            parent = candidate.parent
            depth++
        }
        if (!inArea) return false
        val root = view.rootView
        if (!root.javaClass.name.contains("StatusBarWindowView")) return false
        notificationIcons[view] = true
        report("MONO_ICON_AREA_FOUND_" + root.javaClass.simpleName)
        return true
    }

    private fun showsConversation(view: ImageView): Boolean {
        if (!showsConversationResolved) {
            showsConversationResolved = true
            showsConversationField =
                runCatching { view.javaClass.getDeclaredField("mShowsConversation") }
                    .onSuccess { it.isAccessible = true }
                    .getOrNull()
            if (showsConversationField == null) report("MONO_ICON_NO_CONVERSATION_FIELD")
        }
        val field = showsConversationField ?: return false
        return runCatching { field.getBoolean(view) }.getOrDefault(false)
    }

    private fun report(code: String) {
        if (reported.add(code)) ModuleLog.debug("Free") { code }
    }

    /** 保持与源图标相同的固有尺寸，避免抠图后大小跳变。 */
    private class SizedBitmapDrawable(
        res: android.content.res.Resources,
        bitmap: Bitmap,
        private val fixedWidth: Int,
        private val fixedHeight: Int,
    ) : BitmapDrawable(res, bitmap) {
        override fun getIntrinsicWidth(): Int = fixedWidth

        override fun getIntrinsicHeight(): Int = fixedHeight
    }

    private companion object {
        const val VIEW_CLASS = "com.android.systemui.statusbar.StatusBarIconView"
    }
}
