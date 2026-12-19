package io.github.hoerire.free.bubble

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Handler
import android.os.SystemClock
import android.text.TextPaint
import android.util.TypedValue
import android.view.Choreographer
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.TextView
import io.github.hoerire.free.config.KnownPackages
import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.logic.StatusScrollDisplay
import io.github.hoerire.free.logic.StatusScrollEdgeFade
import io.github.hoerire.free.logic.StatusScrollForeground
import io.github.hoerire.free.logic.StatusScrollFrameStats
import io.github.hoerire.free.logic.StatusScrollGeometry
import io.github.hoerire.free.logic.StatusScrollMotion
import io.github.hoerire.free.logic.StatusScrollTextLayout
import io.github.hoerire.free.logic.StatusScrollWidthTable
import io.github.hoerire.free.runtime.NotificationIconMonoBridge
import java.util.Locale

/**
 * 滚动通知的动画驱动：按 vsync 逐帧推进位移、结算轮数，显示轮数全部滚完后通知容器收场。
 *
 * 本类只持有位移、轮数、速度、帧统计与整条文本的测量宽度；测量宽度同时是起滚判定的输入
 * 与诊断日志的字段。是否需要滚动、面板期间是否禁止起帧都由容器判定，经构造参数按需读取；
 * 位移推进与轮数结算的规则分别是 HorizontalTickerMotion 与 logic/ 的 StatusScrollMotion。
 * 帧回调与延时都落在 [handler] 所在的主线程。
 *
 * @param ticker 被驱动的滚动通知视图。
 * @param hasText 容器当前是否有一条通知在显示。
 * @param textEmpty 当前文案是否为空；没有文字在显示时不读取。
 * @param panelBlocked 面板（通知中心/控制中心）展开或滚动被暂停期间为 true；没有文字或文案为空时不读取。
 * @param textNeedsScroll 文本是否超出可视宽度或被流体云胶囊盖住；只在可以起滚时读取。
 * @param contentWidth 文字的可视宽度。
 * @param viewportWidth 滚动通知的视口宽度：决定懒测量的宽度表要补到哪里。
 * @param onShortDwell 短消息不滚动时安排停留与移除。
 * @param onAllRoundsFinished 显示轮数全部滚完：容器立即收回。
 */
internal class StatusScrollDriver(
    private val handler: Handler,
    private val ticker: StatusScrollTickerView,
    private val hasText: () -> Boolean,
    private val textEmpty: () -> Boolean,
    private val panelBlocked: () -> Boolean,
    private val textNeedsScroll: () -> Boolean,
    private val contentWidth: () -> Int,
    private val viewportWidth: () -> Int,
    private val onShortDwell: () -> Unit,
    private val onAllRoundsFinished: () -> Unit,
) {
    /** 滚动位移：0 表示文本左缘贴着可视区左沿，负值是已经向左滚出的距离。 */
    private var scrollOffset = 0f
    private var scrollActive = false
    private var scrollPxPerSecond = ModulePreferences.DEFAULT_STATUS_SCROLL_SPEED.toFloat()
    private var lastScrollStepAt = 0L

    /** 本轮滚动的帧间隔统计：用来确认卡顿是滚动通知自己绘制慢，还是宿主主线程被别处占住。 */
    private val frameStats = StatusScrollFrameStats()

    private var displayRounds = 1
    private var completedRounds = 0

    private var measuredWidth = 0f

    private val scrollFrame = Choreographer.FrameCallback { stepScroll() }

    /** 滚动动画是否正在进行。 */
    val isActive: Boolean get() = scrollActive

    /** 这一条要显示的轮数。 */
    val rounds: Int get() = displayRounds

    /** 滚动速度（像素/秒）。 */
    val pxPerSecond: Float get() = scrollPxPerSecond

    /** 整条文本的测量宽度（含滚动通知视图的左右留白）；没有文字时为 0。 */
    val measuredTextWidth: Float get() = measuredWidth

    /**
     * 按当前可视宽度重算整条文本的测量宽度，并把已有位移夹回合法区间。
     *
     * 可视宽度变了（打字、旋屏、挖孔避让、SystemUI 重建）时都要调用：
     * 滚动要接着走，而不是被打回起点。
     */
    fun remeasure() {
        if (!hasText() || textEmpty()) return
        // 文本宽度以 paint 的测量值为准，并带上滚动通知视图自身的左右留白：
        // 这个值同时是「滚动距离」和「滚动通知视图的布局宽度」，两者必须一致，
        // 否则要么末尾断字，要么滚过头留白。
        // 不经过 TextView 的测量，就不会被上一条通知的宽度带偏。
        measuredWidth = if (contentWidth() <= 0) {
            0f
        } else {
            ticker.textWidth + ticker.paddingLeft + ticker.paddingRight
        }
        clampToLimit()
    }

    /** 文本是否比可视区宽；被流体云胶囊盖住的情况不在这里判断。 */
    fun widerThanViewport(): Boolean =
        HorizontalTickerMotion.shouldScroll(measuredWidth, contentWidth().toFloat())

    /** 新的一条开始显示：轮数与速度按设置定义收口，已完成轮数清零。 */
    fun begin(rounds: Int, speedPxPerSecond: Int) {
        displayRounds = ModulePreferences.coerceStatusScrollRounds(rounds)
        scrollPxPerSecond = ModulePreferences.coerceStatusScrollSpeed(speedPxPerSecond).toFloat()
        completedRounds = 0
    }

    /**
     * 整条文本的测量宽度清零；收起当前显示时调用。
     *
     * 测量宽度描述的是正在显示的那一条通知：收起后没有文字在显示，这个宽度不能继续保留。
     */
    fun resetMeasuredWidth() {
        measuredWidth = 0f
    }

    /** 排队的下一条到达时把显示轮数收到「当前这一轮」：这一轮滚完就收场。 */
    fun finishCurrentRoundSoon() {
        displayRounds = StatusScrollMotion.limitToCurrentRound(displayRounds, completedRounds)
    }

    /** 收起当前显示时清零已完成轮数。 */
    fun resetCompletedRounds() {
        completedRounds = 0
    }

    /** 位移回到起点。 */
    fun resetOffset() {
        scrollOffset = 0f
    }

    /**
     * 把位移夹回合法区间，并同步到滚动通知视图。
     *
     * 懒测量模式下整条宽度还没量完时不能拿「已量的前缀」当终点（会把长通知提前判成滚完），
     * 此时终点按「未知」处理。
     */
    fun clampToLimit() {
        if (!scrollActive) return
        scrollOffset = HorizontalTickerMotion.clampOffset(scrollOffset, scrollLimitWidth())
        ticker.offsetX = scrollOffset
    }

    /** 文本超出可视宽度才滚；短文本保持左对齐静态显示（流体云遮挡时除外）。 */
    fun startOrContinueScroll() {
        val verdict =
            StatusScrollDisplay.startVerdict(
                hasText = hasText(),
                textEmpty = textEmpty(),
                panelBlocked = panelBlocked(),
                textNeedsScroll = textNeedsScroll,
            )
        when (verdict) {
            StatusScrollDisplay.Start.RUN -> beginFrames()
            StatusScrollDisplay.Start.STOP_WITH_DWELL -> {
                stop()
                ticker.offsetX = 0f
                onShortDwell()
            }
            StatusScrollDisplay.Start.STOP -> stop()
        }
    }

    /** 开始或继续逐帧推进：位移从滚动通知视图当前的位置接着走。 */
    private fun beginFrames() {
        if (!scrollActive) {
            scrollActive = true
            ModuleLog.debug("BubbleNotify") {
                "STATUS_TICKER_SCROLL_START textW=" + measuredWidth.toInt() +
                    " contentW=" + contentWidth() + " px/s=" + scrollPxPerSecond +
                    " rounds=" + displayRounds
            }
            // 进场即滚：停留会看起来像掉了一帧。
            scrollOffset = HorizontalTickerMotion.clampOffset(ticker.offsetX, scrollLimitWidth())
            lastScrollStepAt = SystemClock.uptimeMillis()
            frameStats.reset()
        }
        scrollOffset = HorizontalTickerMotion.clampOffset(scrollOffset, scrollLimitWidth())
        ticker.offsetX = scrollOffset
        scheduleScrollStep(0L)
    }

    /** 停止逐帧推进，并输出本轮的帧统计。 */
    fun stop() {
        scrollActive = false
        Choreographer.getInstance().removeFrameCallback(scrollFrame)
        logScrollFrameStats()
    }

    /**
     * 本轮滚动的帧间隔统计（诊断模式开启时输出）。
     *
     * 用来区分「滚动通知自己画得慢」和「宿主主线程被别处占住」：
     * 平均值与最大值都接近 vsync 间隔时，卡顿不在滚动链路里。
     */
    private fun logScrollFrameStats() {
        val count = frameStats.count
        if (count <= 0) return
        ModuleLog.debug("BubbleNotify") {
            "STATUS_TICKER_FRAME_STATS_n" + count + "_avg" + frameStats.averageMs() +
                "_max" + frameStats.maxFrameMs + "_over20_" + frameStats.overBudgetFrames
        }
        frameStats.reset()
    }

    /** 位移能走到多远：整条宽度还没量完时为「未知」。 */
    private fun scrollLimitWidth(): Float = ticker.totalWidth() ?: Float.MAX_VALUE

    /** 逐帧回调对齐 vsync：比 postDelayed(16) 少一次唤醒抖动。 */
    private fun scheduleScrollStep(delayMs: Long) {
        val choreographer = Choreographer.getInstance()
        choreographer.removeFrameCallback(scrollFrame)
        if (!scrollActive) return
        if (panelBlocked()) {
            scrollActive = false
            return
        }
        if (delayMs > 0L) {
            handler.postDelayed(
                { if (scrollActive) choreographer.postFrameCallback(scrollFrame) },
                delayMs,
            )
        } else {
            choreographer.postFrameCallback(scrollFrame)
        }
    }

    private fun stepScroll() {
        if (!hasText() || !scrollActive) return
        if (panelBlocked()) {
            stop()
            return
        }
        val timestamp = SystemClock.uptimeMillis()
        val elapsed = Math.max(1L, timestamp - lastScrollStepAt)
        lastScrollStepAt = timestamp
        frameStats.record(elapsed)
        // 记下每一次明显的停顿：和别的周期任务（例如网速刷新）对时间戳就能定位来源。
        if (StatusScrollMotion.isSlowFrame(elapsed)) {
            ModuleLog.debug("BubbleNotify") { "STATUS_TICKER_SLOW_FRAME_" + elapsed }
        }
        // 卡顿后不追帧：按固定帧预算推进。真实间隔超过预算时宁可整体慢一点，
        // 也不在恢复的第一帧一次性推进积压的位移（跳变比慢一帧更明显）。
        if (StatusScrollMotion.isStall(elapsed)) {
            ModuleLog.debug("BubbleNotify") {
                "STATUS_TICKER_SCROLL_STALL_" + elapsed + "ms_drop" +
                    (elapsed - HorizontalTickerMotion.MAX_STEP_MS)
            }
        }
        // 懒测量模式下整条宽度可能还没量完：此时不能拿前缀宽度当终点（会提前判成「滚完」）。
        // 先把宽度表补到可视区右缘，量完了才拿总宽做终点；还没量完就按「未知」推进，不提前收场。
        // 只有懒测量（还没量完）的长通知才需要补表：短通知已经整条量好。
        if (ticker.totalWidth() == null) {
            ticker.prepareWidthsUpTo(-scrollOffset + viewportWidth().toFloat())
        }
        val totalWidth = ticker.totalWidth()
        val advanced =
            HorizontalTickerMotion.advanceOffset(
                offset = scrollOffset,
                elapsedMs = HorizontalTickerMotion.stepBudgetMs(elapsed),
                pxPerSecond = scrollPxPerSecond,
                textWidth = totalWidth ?: Float.MAX_VALUE,
            )
        val settlement =
            StatusScrollMotion.settle(
                advancedOffset = advanced,
                totalWidth = totalWidth,
                completedRounds = completedRounds,
                displayRounds = displayRounds,
            )
        completedRounds = settlement.completedRounds
        if (settlement.finished) {
            // 文本已经全部滚出可视区，立即收回。
            // 「停留 5 秒」只服务短文本；滚动完再停会让状态栏只剩左边一个孤立图标，文字什么都看不到。
            onAllRoundsFinished()
            return
        }
        scrollOffset = settlement.offset
        ticker.offsetX = scrollOffset
        scheduleScrollStep(0L)
    }
}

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

/**
 * 状态栏时钟的定位与样式跟随：滚动通知使用时钟本身的字体与颜色，并随时钟的着色联动变化。
 *
 * 本类持有当前时钟实例，只在同一个实例上挂一次 preDraw 监听，并把时钟的颜色、字号、字体
 * 同步到滚动通知的画笔；样式值没有变化时不重设画笔，避免逐帧 measureText。
 * 前景色的取色顺序在这里统一给出，文字与单色图标共用。
 *
 * @param paint 滚动通知的文字画笔（与时钟同色、同字体）。
 * @param isStyleSyncNeeded 每帧绘制前是否需要同步样式：只在滚动通知显示且未被面板暂停时为 true。
 * @param onIconRefresh 单色图标可能需要按当前前景色重新上色时回调。
 * @param onStyleApplied 样式确实变化并已写入画笔后回调：文本宽度与滚动上限需要重算。
 */
internal class StatusScrollClockTracker(
    private val resources: Resources,
    private val paint: TextPaint,
    private val isStyleSyncNeeded: () -> Boolean,
    private val onIconRefresh: () -> Unit,
    private val onStyleApplied: () -> Unit,
) {
    /** 当前采信的时钟。 */
    var current: TextView? = null
        private set

    /** 已挂 preDraw 监听的时钟；同一个实例只挂一次。 */
    private var styledClock: TextView? = null

    /** 时钟着色/字号缓存：状态栏每帧 preDraw 都同步样式，值没变时不该重排文字。 */
    private var styleColor = StatusScrollForeground.UNSET
    private var styleSize = -1f
    private var styleTypeface: Typeface? = null

    /** 时钟颜色/字号只在变化时才同步，避免逐帧 measureText。 */
    private val clockPreDrawListener = ViewTreeObserver.OnPreDrawListener {
        if (isStyleSyncNeeded()) copyClockStyle()
        true
    }

    /** 把 [clockView] 记为当前时钟；挂 preDraw 监听由 [bind] 负责。 */
    fun adopt(clockView: TextView) {
        current = clockView
    }

    /**
     * 绑定时钟视图（同一个实例只挂一次 preDraw）。
     *
     * 每次挂载或重排都 addOnPreDrawListener 会在同一个时钟上叠多个监听器
     * （SystemUI 每重建一次多一个），每个都做一次 measureText。
     */
    fun bind(found: TextView) {
        current = found
        if (styledClock === found) return
        unregisterStyleListener()
        styledClock = found
        runCatching { found.viewTreeObserver.addOnPreDrawListener(clockPreDrawListener) }
    }

    /** 在 [root] 里重新查找时钟并绑定。 */
    fun bindWithin(root: ViewGroup) {
        val found = find(root)
        if (found is TextView) bind(found)
    }

    fun unregisterStyleListener() {
        val clockView = styledClock ?: return
        styledClock = null
        runCatching {
            clockView.viewTreeObserver.removeOnPreDrawListener(clockPreDrawListener)
        }
    }

    /**
     * 取当前真正在状态栏里的时钟。
     *
     * 缓存引用可能指向 SystemUI 重建前的旧视图：把旧时钟藏起来而新时钟照常显示，
     * 会出现「时钟和滚动通知叠在一起」。因此缓存的时钟不可见或要求核实时，按当前树重新定位。
     */
    fun refreshBinding(parent: ViewGroup, verify: Boolean = false): TextView? {
        val cached = current
        val needSearch =
            verify || cached == null || cached.parent == null ||
                cached.visibility == View.VISIBLE
        if (!needSearch) return cached
        var found = find(parent)
        if (found !is TextView) {
            val root = parent.rootView
            if (root is ViewGroup && root !== parent) found = find(root)
        }
        if (found is TextView) {
            bind(found)
            return found
        }
        return cached
    }

    /** 从状态栏时钟复制字体与颜色；找不到时钟时退回到状态栏前景色。 */
    fun copyClockStyle() {
        // 每帧都会走这里：先用开销最低的属性比较过滤绝大多数调用，
        // 避免逐帧去解析主题前景色。时钟样式真正变化时再走完整路径。
        val quickClock = current
        if (quickClock != null) {
            val quickColor = quickClock.currentTextColor
            val rawSize = quickClock.textSize
            val quickSize = if (rawSize > 0f) clampTextSize(rawSize) else styleSize
            if (StatusScrollForeground.hasAlpha(quickColor) &&
                quickColor == styleColor &&
                quickSize == styleSize &&
                quickClock.typeface === styleTypeface
            ) {
                onIconRefresh()
                return
            }
        }
        var color = statusForeground()
        var size = defaultTextSize()
        var face = paint.typeface
        val clockView = current
        if (clockView != null) {
            color = clockView.currentTextColor
            val clockSize = clockView.textSize
            if (clockSize > 0f) {
                size = clampTextSize(clockSize)
            }
            face = clockView.typeface
        }
        if (!StatusScrollForeground.hasAlpha(color)) color = statusForeground()
        // 单色图标跟着状态栏文字色走：图标和文字必须同源同色，否则会出现
        // 「文字变白、图标还是黑的」。这一步放在样式早退之前：颜色没变也可能
        // 刚换上一条通知（图标还没按当前颜色出过图）。
        onIconRefresh()
        // 状态栏每帧都会走这个 preDraw；值没变就不重设 paint、也不 measureText。
        if (color == styleColor && size == styleSize && face === styleTypeface) return
        styleColor = color
        styleSize = size
        styleTypeface = face
        paint.color = color
        paint.textSize = size
        paint.typeface = face
        onStyleApplied()
    }

    /**
     * 状态栏此刻真正在用的前景色（文字与单色图标共用这一条来源）。
     *
     * 不能只看夜间模式：状态栏明暗由当前窗口与壁纸决定，与系统夜间模式不一定同步，
     * 只按夜间模式取色会出现「文字为白色、滚动通知图标仍为黑色」。
     */
    fun foreground(): Int =
        StatusScrollForeground.resolve(
            clockColor = { current?.currentTextColor },
            styleColor = styleColor,
            statusBarIconColor = {
                NotificationIconMonoBridge.access?.lastStatusBarColor ?: StatusScrollForeground.UNSET
            },
            nightMode = { isNightMode() },
        )

    fun isNightMode(): Boolean =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    /** 最后的兜底：时钟和状态栏图标色都拿不到时，按系统夜间模式推测。 */
    private fun statusForeground(): Int = StatusScrollForeground.nightGuess(isNightMode())

    private fun clampTextSize(size: Float): Float =
        StatusScrollGeometry.clampTextSize(
            size = size,
            minSize = resources.statusScrollDp(StatusScrollGeometry.MIN_CLOCK_TEXT_SIZE_DP).toFloat(),
            maxSize = resources.statusScrollDp(StatusScrollGeometry.MAX_CLOCK_TEXT_SIZE_DP).toFloat(),
        )

    /** 时钟取不到时滚动通知使用的默认字号（像素）；容器的初始画笔也用它。 */
    fun defaultTextSize(): Float =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_SP,
            DEFAULT_TEXT_SIZE_SP,
            resources.displayMetrics,
        )

    /**
     * 在 [root] 的视图树里查找状态栏时钟。
     *
     * 依次按 id（android 与宿主包名下的 status_bar_clock、clock、status_bar_elapsed_time）、
     * 类名、资源名查找；都找不到时返回 null。
     */
    fun find(root: ViewGroup): View? {
        var clockId = resources.getIdentifier("status_bar_clock", "id", "android")
        if (clockId == 0) {
            clockId = resources.getIdentifier("clock", "id", KnownPackages.SYSTEM_UI)
        }
        if (clockId == 0) {
            clockId = resources.getIdentifier("status_bar_clock", "id", KnownPackages.SYSTEM_UI)
        }
        if (clockId == 0) {
            clockId = resources.getIdentifier("status_bar_elapsed_time", "id", "android")
        }
        if (clockId != 0) {
            val match = root.findViewById<View>(clockId)
            if (match is TextView) return match
        }
        val byClass = findClockByClass(root)
        return byClass ?: findClockByResourceName(root)
    }

    private fun findClockByClass(view: View): View? {
        if (view is TextView) {
            val name = view.javaClass.name
            if (name.endsWith("Clock") || name.contains(".ClockController")) return view
        }
        if (view !is ViewGroup) return null
        for (i in 0 until view.childCount) {
            val found = findClockByClass(view.getChildAt(i))
            if (found != null) return found
        }
        return null
    }

    private fun findClockByResourceName(view: View?): View? {
        if (view == null) return null
        try {
            if (view.id != View.NO_ID) {
                val name = view.resources.getResourceEntryName(view.id)
                if (name != null && name.lowercase(Locale.ROOT).contains("clock") &&
                    view is TextView
                ) {
                    return view
                }
            }
        } catch (ignored: Throwable) {
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                val found = findClockByResourceName(view.getChildAt(i))
                if (found != null) return found
            }
        }
        return null
    }

    private companion object {
        /** 时钟取不到时滚动通知使用的默认字号（sp）。 */
        const val DEFAULT_TEXT_SIZE_SP = 11f
    }
}
