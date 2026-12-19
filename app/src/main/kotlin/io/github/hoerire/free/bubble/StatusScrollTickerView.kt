package io.github.hoerire.free.bubble

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.TextPaint
import android.view.View
import io.github.hoerire.free.logic.StatusScrollEdgeFade
import io.github.hoerire.free.logic.StatusScrollTextLayout
import io.github.hoerire.free.logic.StatusScrollWidthTable
import io.github.hoerire.free.log.ModuleLog

/**
 * 滚动通知的纯文本视图：自己算基线、自己裁可视区，不经过 TextView 的排版。
 *
 * TextView 在宽度被父级反复改动时会把 Layout 建在旧宽度上，出现换行、文字被顶到顶部、
 * 只显示一截；因此直接 drawText：基线固定垂直居中，横向位移由 [offsetX] 控制，几何完全可控。
 *
 * 本类只做测量与绘制。是否正在滚动、面板期间是否禁止绘制都不在这里判断，
 * 分别经 [isScrollActive] 与 [isPanelBlocked] 向容器读取。
 *
 * @param isPanelBlocked 面板（通知中心/控制中心）展开或滚动被暂停时为 true：这一帧不绘制。
 * @param isScrollActive 滚动动画是否正在进行：进行中一律走文字绘制路径。
 */
/** 图标与文字之间的间距（dp）。 */
private const val ICON_TEXT_GAP_DP = 4f

internal class StatusScrollTickerView(
    context: Context,
    private val isPanelBlocked: () -> Boolean,
    private val isScrollActive: () -> Boolean,
) : View(context) {
    val paint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    var text: String = ""
        set(value) {
            field = value
            refreshWidth()
            invalidate()
        }
    var textWidth: Float = 0f
        private set

    /** 左侧固定图标（通知图标），不参与滚动。 */
    var icon: Bitmap? = null
        set(value) {
            field = value
            invalidate()
        }

    private val iconPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)

    // 逐帧 onDraw 里不新建 FontMetrics / RectF：持续产生的临时对象在 165Hz 滚动长文本时
    // 会偶尔触发一次 GC，视觉表现为短暂卡顿。
    private val iconDst = RectF()
    private var baselineY = Float.NaN
    private var baselineHeight = -1
    private var baselineTextSize = -1f

    /** 静态显示时的文字位图切片；滚动中不使用。 */
    private val tiles = StatusScrollTextTiles()

    // 懒测量的宽度表：位图切片放不下的超长文本只画与视口相交的那一段字符，每帧成本与总长无关。
    private var widthTable: StatusScrollWidthTable? = null
    private var widthSource: String = ""
    private var widthTextSize = -1f
    private var widthTypeface: Typeface? = null

    /** 这条文本是否走懒测量：长通知不整条 measureText。 */
    private var lazyWidths = false

    /** 图标占用的横向宽度（图标 + 与文字的间距）；没有图标时为 0。 */
    fun iconSlot(): Int = if (icon == null) 0 else iconSize() + dp(ICON_TEXT_GAP_DP)

    /** 图标与时钟字号同高（paint.textSize 由时钟样式同步过来）。 */
    private fun iconSize(): Int = paint.textSize.toInt().coerceAtLeast(1)
    var offsetX: Float = 0f
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    fun refreshWidth() {
        if (text.isEmpty()) {
            textWidth = 0f
            lazyWidths = false
            resetWidthIndex()
            return
        }
        val lazy = StatusScrollTextLayout.usesLazyWidth(text.length)
        // 宽度只由「文本 + 字号 + 字体」决定：状态栏的着色在换应用/面板动画时每帧都会变，
        // 着色变化不该重建宽度表，每帧重新量 256 字比整条量一次的开销更大。
        val sameShape = lazy == lazyWidths && widthSource == text &&
            widthTextSize == paint.textSize && widthTypeface === paint.typeface
        if (sameShape) return
        // 长通知不整条 measureText：那一趟字形排版在主线程上是几毫秒到十几毫秒，
        // 正好压在挂载滚动通知、隐藏邻居的同一帧上，因此改为按需测量（见 ensureWidthsCovering）。
        lazyWidths = lazy
        resetWidthIndex()
        if (lazyWidths) {
            primeWidths()
        } else {
            textWidth = paint.measureText(text)
        }
        // 这里不主动清缓存：切片与宽度表各自按「文本 + 字号 + 颜色 + 字体」校验，
        // 状态栏每秒十几次的样式回调会把它们清掉再重建一遍（超长文本尤其明显）。
        // 真正变化时下次绘制会命中校验失败并自行回收重建。
    }

    /** 丢掉懒测量的宽度表（文本/字号/字体变化时）。 */
    private fun resetWidthIndex() {
        if (widthTable != null) {
            // 只在「已有缓存却被判失效」时留痕：能直接看出是文本、字号还是字体变了。
            ModuleLog.debug("BubbleNotify") {
                "STATUS_TICKER_WIDE_INVALID_src" + (widthSource == text) +
                    "_sz" + (widthTextSize == paint.textSize) +
                    "_tf" + (widthTypeface === paint.typeface)
            }
        }
        widthTable = null
        widthSource = text
        widthTextSize = paint.textSize
        widthTypeface = paint.typeface
    }

    /** 先量一小块：让 [textWidth] 立刻有个可用的前缀宽度（判断要不要滚就够了）。 */
    private fun primeWidths() {
        val table = ensureWidthsCovering(0f) ?: return
        textWidth = table.coveredWidth
        ModuleLog.debug("BubbleNotify") {
            "STATUS_TICKER_WIDE_TEXT_" + text.length + "chars_indexed_" + table.indexed
        }
    }

    /**
     * 把累计宽度表补齐到能覆盖文本坐标 [x] 为止。
     *
     * 只在主线程绘制或推进时调用；每块最多 [StatusScrollTextLayout.WIDTH_CHUNK] 个字，
     * 单帧成本有上限，与文本总长无关。文本为空时返回 null。
     */
    private fun ensureWidthsCovering(x: Float): StatusScrollWidthTable? {
        if (text.isEmpty()) return null
        val table = currentOrNewWidthTable()
        // 至少量完第一块：判定「要不要滚」和首帧绘制都需要一个前缀宽度。
        while (true) {
            val need = table.pendingCountFor(x)
            if (need <= 0) break
            val chunk = FloatArray(need)
            paint.getTextWidths(text, table.indexed, table.indexed + need, chunk)
            table.appendChunk(chunk)
        }
        return table
    }

    /** 取当前宽度表；文本/字号/字体变了就换一张新的（稍后按需补齐）。 */
    private fun currentOrNewWidthTable(): StatusScrollWidthTable {
        val existing = widthTable
        if (existing != null && widthSource == text && widthTextSize == paint.textSize &&
            widthTypeface === paint.typeface
        ) {
            return existing
        }
        resetWidthIndex()
        val fresh = StatusScrollWidthTable(text.length)
        widthTable = fresh
        return fresh
    }

    /**
     * 整条文本的总宽度；懒测量模式下还没量完时返回 null。
     *
     * 滚动到末尾的判定用得到它：没量完就不能断定「已经滚到底」。
     */
    fun totalWidth(): Float? {
        if (!lazyWidths) return textWidth
        val table = widthTable ?: return null
        if (!table.isComplete) return null
        return table.coveredWidth
    }

    /**
     * 把懒测量的宽度表补齐到文本坐标 [textX]。
     *
     * 滚动推进方也要能补：否则窗口不重绘（息屏、状态栏不刷新）时宽度表不前进，
     * 「滚到底」就永远判不出来。
     */
    fun prepareWidthsUpTo(textX: Float) {
        ensureWidthsCovering(textX)
    }

    /** 渐隐遮罩缓存：只在宽度/两端渐隐宽度/文字颜色变化时重建。 */
    private var fadeShader: Shader? = null
    private var fadeSignature: StatusScrollEdgeFade.Signature? = null

    override fun onDraw(canvas: Canvas) {
        // 面板展开的那一帧起就不再画：清理动作可能排到下一个主线程消息，
        // 这里覆盖「两帧之间滚动通知覆盖在面板/时钟上」的窗口。
        if (isPanelBlocked()) return
        val slot = iconSlot()
        icon?.let { bitmap ->
            val size = iconSize()
            val top = (height - size) / 2f
            iconDst.set(paddingLeft.toFloat(), top, paddingLeft + size.toFloat(), top + size)
            canvas.drawBitmap(bitmap, null, iconDst, iconPaint)
        }
        if (text.isEmpty()) return
        val textLeft = paddingLeft + slot
        // 滚动中一律走文字路径：位图切片的 drawBitmap 不吃 Paint 的 shader，
        // 两端渐隐会变成硬切。文字路径每帧只画可见的十几个字，成本一样可控；
        // 切片留给不滚动的静态显示（那时不需要渐隐）。
        val scrolling = isScrollActive() || offsetX != 0f
        val tiled = !scrolling && tiles.prepare(lazyWidths, text, paint, height, textWidth)
        canvas.save()
        canvas.clipRect(
            textLeft.toFloat(),
            0f,
            width.toFloat(),
            height.toFloat(),
        )
        // 两端渐隐只加在文字本身：文字从右缘淡入、向左缘淡出，
        // 到边界时不再被硬切。
        val shader = edgeFadeShader()
        if (shader != null) paint.shader = shader
        if (tiled) {
            // 只画与可视区相交的那一两片：整条文字再长，每帧的绘制量也不变。
            val baseX = textLeft + offsetX
            val visible =
                TextRasterTiles.visibleTiles(
                    baseX,
                    textLeft.toFloat(),
                    width.toFloat(),
                    tiles.count,
                )
            if (!visible.isEmpty()) {
                var ready = true
                for (index in visible) {
                    if (tiles.obtain(index, text, textWidth, height, paint) == null) {
                        ready = false
                        break
                    }
                }
                if (ready) {
                    for (index in visible) {
                        canvas.drawBitmap(
                            tiles.tileAt(index)!!,
                            baseX + index * TextRasterTiles.TILE_PX,
                            0f,
                            paint,
                        )
                    }
                } else {
                    drawDirectText(canvas, textLeft)
                }
            }
        } else {
            drawWideText(canvas, textLeft)
        }
        if (shader != null) paint.shader = null
        canvas.restore()
    }

    /**
     * 只把与视口相交的字符交给画布，每帧成本与文本总长无关。
     *
     * 整条逐帧 drawText 会执行整段字形排版，33k px 的通知即由此出现「顿一下」。
     * 宽度表由 [ensureWidthsCovering] 按需补齐：起滚那一帧只量可视区需要的部分。
     */
    private fun drawWideText(canvas: Canvas, textLeft: Int) {
        val viewLeft = -offsetX
        val viewRight = viewLeft + (width - textLeft)
        val table = ensureWidthsCovering(viewRight)
        if (table == null || table.indexed <= 0) {
            drawDirectText(canvas, textLeft)
            return
        }
        updateBaseline()
        val range = TickerTextRange.visible(table.widths(), table.indexed, viewLeft, viewRight)
        if (range.isEmpty()) return
        // 不得从 emoji 等代理对中间切分：切开后绘制为半个字形。
        val safe = StatusScrollTextLayout.surrogateSafeRange(text, range.first, range.last + 1)
        canvas.drawText(
            text,
            safe.first,
            safe.last + 1,
            textLeft + offsetX + table.widths()[safe.first],
            baselineY,
            paint,
        )
    }

    private fun updateBaseline() {
        if (baselineHeight != height || baselineTextSize != paint.textSize) {
            val metrics = paint.fontMetrics
            baselineY = StatusScrollTextLayout.baselineY(height, metrics.ascent, metrics.descent)
            baselineHeight = height
            baselineTextSize = paint.textSize
        }
    }

    /** 逐帧绘制整条文字；位图切片取不到时用它兜底，保证文字不消失。 */
    private fun drawDirectText(canvas: Canvas, textLeft: Int) {
        updateBaseline()
        canvas.drawText(text, textLeft + offsetX, baselineY, paint)
    }

    /**
     * 两端渐隐遮罩：只在文字真的比可视区宽（也就是要滚）时才生效，
     * 不滚的短通知保持原样，左对齐地整条显示。
     *
     * 用 paint 的 shader 而不是 saveLayer + DST_IN：省掉每帧一层离屏。
     * 逐帧滚动是状态栏内的常驻动画，额外离屏层的开销不可接受。
     * 渐隐宽度的取值规则见 [StatusScrollEdgeFade]（有 JVM 单测）：
     * 左端随「已经滚出去多少」出现，右端随「还剩多少伸出右界」收回去，
     * 所以进场第一帧左端不淡、滚到最后一段右端也不淡。
     */
    private fun edgeFadeShader(): Shader? {
        val left = (paddingLeft + iconSlot()).toFloat()
        val right = width.toFloat()
        val clipWidth = right - left
        if (clipWidth <= 0f) return null
        // 懒测量的长通知：整条宽度还没量完时按「后面还有字」处理，
        // 否则右端渐隐会在滚到已量前缀之外时突然消失，右缘变成硬切。
        val fullWidth = totalWidth() ?: Float.MAX_VALUE
        val maxFade = resources.statusScrollDp(StatusScrollEdgeFade.EDGE_FADE_DP).toFloat()
        // 渐隐宽度不跟着位移连续变化：只要「已经滚出一段 / 右边还有余量」就取最大值。
        // Shader 因此只会在滚动开始与结束时各重建一次，逐帧不再分配。
        val widths =
            StatusScrollEdgeFade.widths(
                needsScroll = HorizontalTickerMotion.shouldScroll(fullWidth, clipWidth),
                fullWidth = fullWidth,
                offsetX = offsetX,
                clipWidth = clipWidth,
                maxFade = maxFade,
            )
            ?: return null
        val color = paint.color
        val signature = StatusScrollEdgeFade.Signature(width, widths.left, widths.right, color)
        // 按容差复用 Shader：严格相等会因渐隐宽度的微小差异频繁重建。
        // 容差在视觉上不可感知，重建只发生在渐隐状态实际变化时。
        if (StatusScrollEdgeFade.canReuseShader(fadeSignature, signature)) {
            val cached = fadeShader
            if (cached != null) return cached
        }
        // 同色透明：渐隐只改透明度，不改文字颜色（时钟颜色变化时会重建）。
        val clear = color and 0x00FFFFFF
        val colors = intArrayOf(
            if (widths.left > 0f) clear else color,
            color,
            color,
            if (widths.right > 0f) clear else color,
        )
        val shader = LinearGradient(
            left,
            0f,
            right,
            0f,
            colors,
            HorizontalTickerMotion.fadeStopOffsets(clipWidth, widths.left, widths.right),
            Shader.TileMode.CLAMP,
        )
        fadeShader = shader
        fadeSignature = signature
        return shader
    }

    private fun dp(value: Float): Int = resources.statusScrollDp(value)
}
