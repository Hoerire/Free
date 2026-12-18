package io.github.hoerire.free.bubble

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.service.notification.StatusBarNotification
import android.graphics.drawable.Drawable
import android.text.TextPaint
import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.config.StatusTickerIconMode
import io.github.hoerire.free.hook.ShadePanelState
import io.github.hoerire.free.log.ModuleLog
import android.util.TypedValue
import android.view.Choreographer
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Locale
import io.github.hoerire.free.config.KnownPackages

/** 滚动条左右两端渐隐的宽度（dp）：窄屏上按可视宽度的 1/2 再收。 */
private const val STATUS_TICKER_EDGE_FADE_DP = 10f

/** 渐隐 Shader 允许的缓存滞后（像素）：过小会每帧重建，过大则边缘跟手变慢可见。 */
private const val FADE_SHADER_TOLERANCE_PX = 6f

/** 旋转/宿主尺寸变化后，等布局动画落定再重开滚动条。 */
private const val HOST_RELAYOUT_RESTART_MS = 320L

/** 滚动通知的默认停留时长：短文本整条显示这么久；长文本滚完后也至少停到这么久。 */
private const val STATUS_TICKER_DWELL_MS = 5_000L

/**
 * 图标位图的最终栅格分辨率（绘制时会缩到行高）。
 *
 * 单色模式由 NotificationIconMonoHook.renderMonoIcon 内部先做 3× 超采样再预乘 alpha
 * 方框下采样到这个尺寸，与状态栏通知图标共用同一条渲染/抗锯齿链路。
 */
private const val ICON_RASTER_PX = 72

/** 应用图标在滚动条里的圆角比例（相对图标边长，接近自适应图标的 22%）。 */
private const val ICON_CORNER_RATIO = 0.22f

/** 帧间隔超过该值才记录一条卡顿诊断：60/120Hz 的正常间隔不会逐条输出。 */
private const val STALL_LOG_MS = 80L

/** 量字符宽度的分块大小：一次交给系统一整块，避免逐字调用。 */
private const val WIDTH_CHUNK = 256

/**
 * 超过这么多字的通知改为懒测量（不整条 measureText，也不整条铺位图切片）。
 *
 * 短通知整条测量只要几十微秒，懒测量反而多一层索引；长通知每多量一次都是
 * 主线程上的字形排版，越大越明显。
 */
private const val LAZY_WIDTH_MIN_CHARS = 256

/** 淡入（170ms）结束后再起滚：挂载、藏邻居、首帧测量都不和逐帧滚动挤在一起。 */
private const val SCROLL_START_DELAY_MS = 170L

/**
 * 融入状态栏的滚动通知组件（类似 lyricon 的状态栏歌词）。
 * 不创建独立浮层，而是直接以子视图插入状态栏通知区，并替换时钟位置：
 * 使用状态栏时钟本身的字体与颜色，并随时钟随状态栏着色联动变化。
 */
internal class StatusScrollOverlay(context: Context) : LinearLayout(context) {
    private val handler = Handler(Looper.getMainLooper())
    private val ticker: TickerView = TickerView(context)
    private var hasText = false
    private var host: ViewGroup? = null

    /** 时钟最后一次可见时的纵向几何（显示滚动条时时钟会被藏起来，必须提前记住）。 */
    private var clockTopPx = -1
    private var clockHeightPx = 0

    /** 宿主尺寸监听：旋转/分辨率变化时重排（滚动中旋转会沿用旧宽度，右半截被裁）。 */
    private var hostLayoutOwner: View? = null
    private var hostLayoutListener: View.OnLayoutChangeListener? = null
    private var lastHostWidth = 0
    private var lastHostHeight = 0
    private var overlayAttached = false
    private var clockView: TextView? = null

    /** 时钟着色/字号缓存：状态栏每帧 preDraw 都同步样式，但值没变时不该重排文字。 */
    private var styledClock: TextView? = null
    private var styleColor = Int.MIN_VALUE
    private var styleSize = -1f
    private var styleTypeface: Typeface? = null

    /** 通知图标组缓存，避免 180ms 保活时反复扫整棵状态栏。 */
    private var notificationIconsView: View? = null

    /**
     * 面板（通知中心/控制中心）展开期间为 true。
     *
     * 收到比例回调时**同步**置位：即使清理还没跑到，面板动画的第一帧也不再画滚动条。
     */
    @Volatile
    private var panelSuspended = false

    /** 宿主几何变化后的延迟重启；面板展开/手动停止时必须能取消。 */
    private var hostRestart: Runnable? = null
    private var exclusivityRegistered = false

    /** 保活计数：每隔几拍完整重找一次时钟/图标，以覆盖被 SystemUI 换掉的实例。 */
    private var keepAliveTicks = 0

    private var pendingText: String? = null
    private var pendingIcon: Drawable? = null
    private var pendingIconMode: StatusTickerIconMode = StatusTickerIconMode.FollowSystem
    private var pendingIconPkg: String? = null
    private var pendingIconNotification: StatusBarNotification? = null

    /** 短消息停留时长（毫秒）：长通知滚完即收，不看这个值。 */
    private var dwellMillis = STATUS_TICKER_DWELL_MS
    private var hasPending = false

    /** 滚动条左侧固定显示的通知图标（不参与滚动）。 */
    private var tickerIconDrawable: Drawable? = null
    /** 这条图标的样式：跟随系统 / 单色 / 跟随主题（后两者都走「单色通知」的取图）。 */
    private var tickerIconMode: StatusTickerIconMode = StatusTickerIconMode.FollowSystem
    private var tickerIconPkg: String? = null
    private var tickerIconNotification: StatusBarNotification? = null
    /** 当前 [TickerView.icon] 位图用的上色；换色后必须重新出图（Int.MIN_VALUE = 未上色）。 */
    private var tickerIconTint = Int.MIN_VALUE
    /** 滚动期间被临时隐藏的邻居（时钟 / 通知图标组）及其原始状态。 */
    private val hiddenPeers = ArrayList<HiddenPeer>()
    private val removeAction = Runnable { removeImmediately() }

    /** 淡入结束后再起滚；面板展开/清理时要能取消（见 [scheduleScrollStart]）。 */
    private val scrollStartAction = Runnable {
        startOrContinueScroll()
        if (!scrollActive && hasText) {
            // 起滚前判过"要滚"，到这里又滚不了（可视宽度在淡入期间变了）：
                        // 补上短通知的停留与移除，否则该条会一直驻留状态栏。
            handler.removeCallbacks(removeAction)
            handler.postDelayed(removeAction, dwellMillis)
        }
    }
    private val scrollFrame = Choreographer.FrameCallback { stepScroll() }
    private val overlayKeepAliveAction = Runnable { keepOverlayAlive() }

    /** attach 后的补布局；面板展开时跳过，避免和面板动画抢帧。 */
    private val relayoutAction = Runnable {
        if (!overlayAttached || panelSuspended || ShadePanelState.isExpanded) return@Runnable
        relayoutOverlay()
    }

    private val panelCleanupAction = Runnable {
        if (ShadePanelState.isExpanded) suspendForPanel()
    }

    /**
     * 每一帧状态栏绘制前复核一次「时钟可见 ⇔ 滚动条不可见」。
     *
     * 时钟被 SystemUI 重新点亮（面板收起、状态栏重建）时，这里立刻再藏回去；
     * 面板一展开，先把滚动条置为不画，再在主线程空闲时做完整清理。
     */
    private val exclusivityListener = ViewTreeObserver.OnPreDrawListener {
        enforceTickerExclusivity()
        true
    }

    /** 时钟颜色/字号只在变化时才同步，避免逐帧 measureText。 */
    private val clockPreDrawListener = ViewTreeObserver.OnPreDrawListener {
        if (hasText && !panelSuspended && !ShadePanelState.isExpanded) copyClockStyle()
        true
    }

    /** 面板收起回调丢失时的兜底：不能让时钟永远停在被隐藏的状态。 */
    private val panelRestoreCheck: Runnable = Runnable {
        if (!panelSuspended) return@Runnable
        if (ShadePanelState.isExpanded) {
            handler.postDelayed(panelRestoreCheck, 1_000L)
        } else {
            resumeAfterPanel()
        }
    }

    private val metricsAction = Runnable {
        if (panelSuspended || ShadePanelState.isExpanded) return@Runnable
        updateScrollMetrics()
        startOrContinueScroll()
    }

    private var contentWidth = 0
    private var viewportWidth = 1
    private var viewportHeight = 1
    private var measuredTextWidth = 0f
    private var scrollOffset = 0f
    private var scrollActive = false
    private var scrollPxPerSecond = ModulePreferences.DEFAULT_STATUS_SCROLL_SPEED.toFloat()
    private var lastScrollStepAt = 0L

    /** 本轮滚动的帧间隔统计：用来确认卡顿是自家绘制还是主线程被别处占住。 */
    private var scrollFrameCount = 0
    private var scrollFrameSumMs = 0L
    private var scrollFrameMaxMs = 0L
    private var scrollFrameSlow = 0
    private var fullText = ""
    private var shownAt = 0L
    private var displayRounds = 1
    private var completedRounds = 0
    private var finishedAction: (() -> Unit)? = null

    init {
        orientation = LinearLayout.HORIZONTAL
        setGravity(Gravity.CENTER_VERTICAL)
        val pad = dp(5f)
        // 起点对齐时钟左沿：左侧不留内边距，文字只靠 ticker 自己的 2dp 留白。
        setPadding(0, 0, pad, 0)
        setClipToPadding(true)
        // 横向滚动靠 translationX 把整条文字移出容器，超出的部分由本容器的
        // 内边距裁剪挡住，避免画到摄像头挖孔与系统图标上。
        setClipChildren(true)
        setBackgroundColor(Color.TRANSPARENT)
        visibility = View.VISIBLE
        alpha = 0f


        ticker.paint.textSize = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_SP,
            11f,
            resources.displayMetrics,
        )
        ticker.paint.color = Color.WHITE
        ticker.setPadding(dp(2f), 0, dp(4f), 0)
        addView(ticker, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.MATCH_PARENT,
        ))
    }

    /**
     * 纯文本滚动条：自己算基线、自己裁可视区，不经过 TextView 的排版。
     *
     * TextView 在宽度被父级反复改动时会把 Layout 建在旧宽度上，于是出现
     * 换行、文字被顶到顶部、只显示一截。这里直接 drawText：基线固定垂直居中、
     * 横向位移由 [offsetX] 控制，几何完全可控。
     */
    private inner class TickerView(context: Context) : View(context) {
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

        // 逐帧 onDraw 里不再新建 FontMetrics / RectF：它们会持续产生临时对象，
        // 在 165Hz 滚动时长文本会偶尔触发一次 GC，视觉表现为短暂卡顿。
        private val iconDst = RectF()
        private var baselineY = Float.NaN
        private var baselineHeight = -1
        private var baselineTextSize = -1f

        // 文字预渲染成位图切片：滚动时每帧只对可见的一两片做 drawBitmap，
        // 不再逐帧走字形排版；超长文本切成多片，不会退回逐帧 drawText。
        private var textTiles: Array<Bitmap?> = emptyArray()
        private var rasterSource: String = ""
        private var rasterTextSize = -1f
        private var rasterColor = 0
        private var rasterHeight = -1
        private var rasterTypeface: Typeface? = null

        // 位图切片放不下的超长文本：只画与视口相交的那一段字符，每帧成本与总长无关。
        //
        // 宽度表按需扩展（懒测量）：起滚那一帧只量可视区需要的头几十个字，剩下的
        // 随滚动逐块补上。旧实现一次把整条量完（1027 字的通知约 33k px），
        // 该宽度表恰与挂载/隐藏邻居处于同一帧，即「刚开始滚时卡一下」的成因。
        private var widthIndex: FloatArray? = null

        /** [widthIndex] 里已经量过的字符数（有效下标是 0..widthIndexed）。 */
        private var widthIndexed = 0
        private var widthSource: String = ""
        private var widthTextSize = -1f
        private var widthTypeface: Typeface? = null

        /** 这条文本是否走懒测量：长通知不整条 measureText。 */
        private var lazyWidths = false

        /** 图标占用的横向宽度（图标 + 与文字的间距）；没有图标时为 0。 */
        fun iconSlot(): Int = if (icon == null) 0 else iconSize() + dp(4f)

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
            val lazy = text.length >= LAZY_WIDTH_MIN_CHARS
            // 宽度只由「文本 + 字号 + 字体」决定：状态栏的着色在换应用/面板动画时每帧都会变，
            // 那不该把宽度表重建一遍（每帧重新量 256 字，比原来整条量一次还糟）。
            val sameShape = lazy == lazyWidths && widthSource == text &&
                widthTextSize == paint.textSize && widthTypeface === paint.typeface
            if (sameShape) return
            // 长通知不再整条 measureText：那一趟字形排版在主线程上是几毫秒到十几毫秒，
            // 正好压在挂载滚动条、隐藏邻居的同一帧上。改为按需测量，见 ensureWidthsCovering。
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

        /** 丢掉懒测量索引（文本/字号/字体变化时）。 */
        private fun resetWidthIndex() {
            if (widthIndex != null) {
                // 只在「已有缓存却被判失效」时留痕：能直接看出是文本、字号还是字体变了。
                ModuleLog.debug("BubbleNotify") {
                    "STATUS_TICKER_WIDE_INVALID_src" + (widthSource == text) +
                        "_sz" + (widthTextSize == paint.textSize) +
                        "_tf" + (widthTypeface === paint.typeface)
                }
            }
            widthIndex = null
            widthIndexed = 0
            widthSource = text
            widthTextSize = paint.textSize
            widthTypeface = paint.typeface
        }

        /** 先量一小块：让 [textWidth] 立刻有个可用的前缀宽度（判断要不要滚就够了）。 */
        private fun primeWidths() {
            val widths = ensureWidthsCovering(0f) ?: return
            textWidth = widths[widthIndexed]
            ModuleLog.debug("BubbleNotify") {
                "STATUS_TICKER_WIDE_TEXT_" + text.length + "chars_indexed_" + widthIndexed
            }
        }

        /**
         * 把累计宽度表补齐到能覆盖文本坐标 [x] 为止，返回可用的前缀。
         *
         * 只在主线程绘制时调用；每块最多 [WIDTH_CHUNK] 个字，单帧成本有上限，
         * 与文本总长无关。返回值里有效的是下标 0..[widthIndexed]。
         */
        private fun ensureWidthsCovering(x: Float): FloatArray? {
            if (text.isEmpty()) return null
            var table = currentOrNewWidthIndex()
            // 至少量完第一块：判定「要不要滚」和首帧绘制都需要一个前缀宽度。
            while (widthIndexed == 0 || (widthIndexed < text.length && table[widthIndexed] < x)) {
                val need = minOf(WIDTH_CHUNK, text.length - widthIndexed)
                if (table.size < widthIndexed + need + 1) {
                    table = table.copyOf(maxOf(table.size * 2, widthIndexed + need + 1))
                    widthIndex = table
                }
                val chunk = FloatArray(need)
                paint.getTextWidths(text, widthIndexed, widthIndexed + need, chunk)
                var total = table[widthIndexed]
                for (offset in 0 until need) {
                    total += chunk[offset]
                    table[widthIndexed + offset + 1] = total
                }
                widthIndexed += need
            }
            return table
        }

        /** 取当前宽度索引；文本/字号/字体变了就换一张新的（稍后按需补齐）。 */
        private fun currentOrNewWidthIndex(): FloatArray {
            val existing = widthIndex
            if (existing != null && widthSource == text && widthTextSize == paint.textSize &&
                widthTypeface === paint.typeface
            ) {
                return existing
            }
            resetWidthIndex()
            val fresh = FloatArray(minOf(text.length + 1, WIDTH_CHUNK + 1))
            widthIndex = fresh
            return fresh
        }

        /**
         * 整条文本的总宽度；懒测量模式下还没量完时返回 null。
         *
         * 滚动到末尾的判定用得到它：没量完就不能断定"已经滚到底"。
         */
        fun totalWidth(): Float? {
            if (!lazyWidths) return textWidth
            val widths = widthIndex ?: return null
            if (widthIndexed < text.length) return null
            return widths[widthIndexed]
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

        /** 丢掉已预渲染的文字切片（文本/字号/颜色/高度/字体变化时调用）。 */
        private fun recycleTiles() {
            for (tile in textTiles) tile?.let { runCatching { it.recycle() } }
            textTiles = emptyArray()
        }

        /**
         * 准备切片槽位（不分配位图）：文本/字号/颜色/高度/字体一变就丢掉旧切片。
         *
                  * 真正的位图在 [tileAt] 里按需生成——整条文本一次铺满二十多张位图，
         * 会在主线程上造成一次可见卡顿（滚动过程中出现停顿）。
         */
        private fun prepareTiles(): Boolean {
            // 长通知走懒测量 + 只画可视段（drawWideText）：整条预渲染成位图
            // 反而要在首帧一次铺二十多张，正是起滚那一下的卡顿来源。
            if (lazyWidths) {
                if (textTiles.isNotEmpty()) recycleTiles()
                return false
            }
            val valid =
                textTiles.isNotEmpty() && rasterSource == text &&
                    rasterTextSize == paint.textSize && rasterColor == paint.color &&
                    rasterHeight == height && rasterTypeface === paint.typeface
            if (valid) return true
            recycleTiles()
            if (text.isEmpty() || height <= 0 || textWidth <= 0f) return false
            val count = TextRasterTiles.tileCount(textWidth)
            if (count <= 0) return false
            textTiles = arrayOfNulls(count)
            rasterSource = text
            rasterTextSize = paint.textSize
            rasterColor = paint.color
            rasterHeight = height
            rasterTypeface = paint.typeface
            return true
        }

        /** 第 [index] 片：用到才生成，之后复用。 */
        private fun tileAt(index: Int): Bitmap? {
            textTiles.getOrNull(index)?.let { return it }
            if (index < 0 || index >= textTiles.size) return null
            val width = TextRasterTiles.tileWidth(textWidth, index)
            if (width <= 0) return null
            val started = SystemClock.uptimeMillis()
            val bmp =
                runCatching { Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888) }
                    .getOrNull()
                    ?: return null
            val rasterPaint =
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = paint.color
                    textSize = paint.textSize
                    typeface = paint.typeface
                }
            val metrics = rasterPaint.fontMetrics
            val canvas = Canvas(bmp)
            canvas.translate(-(index * TextRasterTiles.TILE_PX).toFloat(), 0f)
            canvas.drawText(
                text,
                1f,
                height / 2f - (metrics.ascent + metrics.descent) / 2f,
                rasterPaint,
            )
            textTiles[index] = bmp
            ModuleLog.debug("BubbleNotify") {
                "STATUS_TICKER_RASTER_TILE_" + index +
                    "_" + (SystemClock.uptimeMillis() - started) + "ms"
            }
            return bmp
        }

        /** 渐隐遮罩缓存：只在宽度/两端渐隐宽度/文字颜色变化时重建。 */
        private var fadeShader: Shader? = null
        private var fadeShaderViewWidth = -1
        private var fadeShaderLeft = -1f
        private var fadeShaderRight = -1f
        private var fadeShaderColor = 0

        override fun onDraw(canvas: Canvas) {
            // 面板展开的那一帧起就不再画：清理动作可能排到下一个主线程消息，
            // 这里覆盖「两帧之间滚动条覆盖在面板/时钟上」的窗口。
            if (panelSuspended || ShadePanelState.isExpanded) return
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
            val scrolling = scrollActive || offsetX != 0f
            val tiled = !scrolling && prepareTiles()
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
                        textTiles.size,
                    )
                if (!visible.isEmpty()) {
                    var ready = true
                    for (index in visible) {
                        if (tileAt(index) == null) {
                            ready = false
                            break
                        }
                    }
                    if (ready) {
                        for (index in visible) {
                            canvas.drawBitmap(
                                textTiles[index]!!,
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
         * 位图切片放不下的超长文字（以及懒测量的长通知）：只把与视口相交的
         * 都交给画布，每帧成本与文本总长无关。
         *
         * 整条逐帧 drawText 会执行整段字形排版——33k px 的通知即由此出现「顿一下」。
         * 宽度表由 [ensureWidthsCovering] 按需补齐：起滚那帧只量可视区需要的部分。
         */
        private fun drawWideText(canvas: Canvas, textLeft: Int) {
            val viewLeft = -offsetX
            val viewRight = viewLeft + (width - textLeft)
            val widths = ensureWidthsCovering(viewRight)
            if (widths == null || widthIndexed <= 0) {
                drawDirectText(canvas, textLeft)
                return
            }
            updateBaseline()
            val range = TickerTextRange.visible(widths, widthIndexed, viewLeft, viewRight)
            if (range.isEmpty()) return
            var start = range.first
            var end = range.last + 1
            // 不得从 emoji 等代理对中间切分：切开后绘制为半个字形。
            if (start > 0 && Character.isLowSurrogate(text[start])) start--
            if (end < text.length && Character.isHighSurrogate(text[end - 1])) end++
            canvas.drawText(
                text,
                start,
                end,
                textLeft + offsetX + widths[start],
                baselineY,
                paint,
            )
        }

        private fun updateBaseline() {
            if (baselineHeight != height || baselineTextSize != paint.textSize) {
                val metrics = paint.fontMetrics
                baselineY = height / 2f - (metrics.ascent + metrics.descent) / 2f
                baselineHeight = height
                baselineTextSize = paint.textSize
            }
        }

        /** 兜底：逐帧绘制整条文字（位图分配失败时用，保证文字不消失）。 */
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
         * 渐隐宽度全部来自 [HorizontalTickerMotion] 的纯数值计算（有 JVM 单测）：
         * 左端随「已经滚出去多少」长出来，右端随「还剩多少伸出右界」收回去，
         * 所以进场第一帧左端不淡、滚到最后一段右端也不淡。
         */
        private fun edgeFadeShader(): Shader? {
            val left = (paddingLeft + iconSlot()).toFloat()
            val right = width.toFloat()
            val clipWidth = right - left
            if (clipWidth <= 0f) return null
            // 懒测量的长通知：整条宽度还没量完时按"后面还有字"处理，
            // 否则右端渐隐会在滚到已量前缀之外时突然消失，右缘变成硬切。
            val fullWidth = totalWidth() ?: Float.MAX_VALUE
            if (!HorizontalTickerMotion.shouldScroll(fullWidth, clipWidth)) return null
            val maxFade = dp(STATUS_TICKER_EDGE_FADE_DP).toFloat()
            // 渐隐宽度不再跟着位移连续变化：只要"已经滚出一段 / 右边还有余量"就取最大值。
            // Shader 因此只会在滚动开始与结束时各重建一次，逐帧不再分配。
            val leftFade = if (offsetX < 0f) maxFade else 0f
            val rightFade = if (fullWidth + offsetX > clipWidth) maxFade else 0f
            if (leftFade <= 0f && rightFade <= 0f) return null
            val color = paint.color
                        // 渐隐宽度逐帧连续变化，按像素级相等判断会导致每帧重建 Shader。
            // 视觉上不可见，但能把重建次数降到原来的几分之一。
            if (fadeShader != null && fadeShaderViewWidth == width &&
                kotlin.math.abs(fadeShaderLeft - leftFade) < FADE_SHADER_TOLERANCE_PX &&
                kotlin.math.abs(fadeShaderRight - rightFade) < FADE_SHADER_TOLERANCE_PX &&
                fadeShaderColor == color
            ) {
                return fadeShader
            }
            // 同色透明：渐隐只改透明度，不改文字颜色（时钟颜色变化时会重建）。
            val clear = color and 0x00FFFFFF
            val colors = intArrayOf(
                if (leftFade > 0f) clear else color,
                color,
                color,
                if (rightFade > 0f) clear else color,
            )
            val shader = LinearGradient(
                left,
                0f,
                right,
                0f,
                colors,
                HorizontalTickerMotion.fadeStopOffsets(clipWidth, leftFade, rightFade),
                Shader.TileMode.CLAMP,
            )
            fadeShader = shader
            fadeShaderViewWidth = width
            fadeShaderLeft = leftFade
            fadeShaderRight = rightFade
            fadeShaderColor = color
            return shader
        }
    }

    /** 把组件插入状态栏容器，定位到状态栏时钟所在位置。 */
    fun attachTo(parent: ViewGroup) {
        if (ShadePanelState.isExpanded) {
            // 面板展开期间状态栏本身在动画：此时挂载/藏邻居只会和它抢帧。
            // 收起后不会凭旧状态重现，新通知会走 show() → attachTo 重新挂上。
            if (hasText) suspendForPanel()
            return
        }
        var discoveredClock: View? = findClockView(parent)
        if (discoveredClock !is TextView) {
            // 被测量的 status_bar_contents / start-side 宿主可能是时钟的兄弟节点，
            // 需要遍历整个 SystemUI 装饰树才能拿到时钟真实的纵向位置。
            val root = parent.rootView
            if (root is ViewGroup && root !== parent) {
                discoveredClock = findClockView(root)
            }
        }
        val clock = discoveredClock as? TextView
        if (clock != null) {
            clockView = clock
        }
        if (host === parent && overlayAttached) return
        detachOverlay()
        host = parent
        captureClockGeometry()
        installHostLayoutListener(parent)
        // 时钟可能在宿主之外（status_bar_contents 的兄弟节点）：用刚找到的实例绑定，
        // 不要只在 parent 子树里再找一次。
        if (clock != null) bindClock(clock) else attachClockStyle(parent)
        // 画在时钟与图标子视图之上，但不参与 ColorOS 容器的
        // 测量与子视图顺序规则。
        parent.overlay.add(this)
        overlayAttached = true
        val left = clockOffsetInHost(false)
        val height = tickerRowHeight()
        val top = centeredTopInHost(height)
        val right = tickerRightBoundary(parent)
        val width = Math.max(1, right - left)
        ModuleLog.debug("BubbleNotify") {
            "STATUS_TICKER_ATTACH host=" + parent.javaClass.simpleName +
                " h=" + parent.height + " mh=" + parent.measuredHeight +
                " sbh=" + statusBarHeight() +
                " clockH=" + (clock?.height ?: -1) +
                " clockTop=" + clockOffsetInHost(true) +
                " tickerH=" + height + " top=" + top +
                " l=" + left + " r=" + right
        }
        // 短消息阈值以「文字起点到屏幕正中」为准：尾部右侧留白不算可视宽度，
        // 否则刚好半屏的消息会被误判成超长而滚动。
        contentWidth = Math.max(1, width - ticker.paddingLeft - ticker.iconSlot())
        ticker.visibility = View.VISIBLE
        applyLayout(left, top, width, height)
        visibility = View.VISIBLE
        if (!hasText) alpha = 0f
        if (hasPending) {
            val text = pendingText ?: ""
            val icon = pendingIcon
            val mode = pendingIconMode
            val pkg = pendingIconPkg
            val notification = pendingIconNotification
            hasPending = false
            pendingText = null
            pendingIcon = null
            pendingIconMode = StatusTickerIconMode.FollowSystem
            pendingIconPkg = null
            pendingIconNotification = null
            show(
                text,
                icon,
                iconMode = mode,
                pkg = pkg,
                dwellSeconds = (dwellMillis / 1000L).toInt(),
                notification = notification,
            )
        }
        registerExclusivityListener()
        // SystemUI 可能晚一帧才量完状态栏宿主：那时再布局一次，用上真实宿主边界。
        post(relayoutAction)
        postDelayed(relayoutAction, 90L)
        postDelayed(relayoutAction, 260L)
        if (hasText) {
            // 淡入动画可能在 detach 时被取消，alpha 停在 0：重挂后先补满，
            // 否则邻居被藏了起来、滚动条却画不出来，状态栏就是一片空白。
            ticker.animate().cancel()
            ticker.alpha = 1f
            // 重新挂到新的状态栏宿主后，旧时钟引用可能已经失效。立刻按新树
            // 重新隐藏邻居，而不是等 180ms 保活——那段时间正是
            // 「时钟和滚动条叠在一起」的可见窗口。
            hideStatusBarPeers(parent, verify = true)
            copyClockStyle()
            scheduleOverlayKeepAlive()
        }
    }

    private fun scheduleOverlayKeepAlive() {
        handler.removeCallbacks(overlayKeepAliveAction)
        if (overlayAttached && hasText) {
            handler.postDelayed(overlayKeepAliveAction, 180L)
        }
    }

    private fun keepOverlayAlive() {
        val currentHost = host
        if (!overlayAttached || !hasText || currentHost == null) return
        if (ShadePanelState.isExpanded) {
            // 面板动画期间不要碰宿主视图树：结束本轮，收起后也不会复活。
            suspendForPanel()
            return
        }
        try {
            // 只在真的掉出宿主 overlay 时补挂。旧实现每 180ms remove+add 一次，
            // 会让整条状态栏反复重绘——滚动本身掉帧主要就来自这里。
            if (parent == null) currentHost.overlay.add(this)
            if (parent == null) {
                // 挂不回宿主就画不出来：先把时钟/图标还回去，不能留一条空白状态栏。
                clearDisplay(restorePeerViews = true)
                return
            }
            // 滚动中可能有新的通知图标插入、时钟也可能被 SystemUI 换实例。
            // 缓存失效会自动重找；每 4 拍（约 720ms）再做一次完整核对，
            // 既不漏掉换实例，也不会像原来每 180ms 扫树那样周期性顿一下。
            keepAliveTicks++
            hideStatusBarPeers(currentHost, verify = keepAliveTicks % 4 == 0)
            // 滚动进行中不做周期性重排；静态显示也只在几何真的变化时重排，
            // 避免每 180ms 一次 measure/layout。
            if (!scrollActive) relayoutOverlayIfGeometryChanged()
        } catch (ignored: Throwable) {
        }
        scheduleOverlayKeepAlive()
    }

    /** 按当前时钟与宿主几何重排滚动条；返回 false 表示宿主还没量好。 */
    private fun applyTickerBounds(): Boolean {
        if (!overlayAttached) return false
        val currentHost = host ?: return false
        val clock = clockView
        if (clock == null || clock.parent == null) {
            val found = findClockView(currentHost)
            if (found is TextView) attachClockStyle(currentHost)
        }
        if (currentHost.measuredWidth <= 0) return false
        captureClockGeometry()
        val left = clockOffsetInHost(false)
        val height = tickerRowHeight()
        val top = centeredTopInHost(height)
        val right = tickerRightBoundary(currentHost)
        val width = Math.max(1, right - left)
        contentWidth = Math.max(1, width - ticker.paddingLeft - ticker.iconSlot())
        // 几何没变就不 measure/layout：滚动期间只走路位移，
        // 面板动画期间也不会因为无关的保活调用触发重排。
        if (left == this.left && top == this.top && width == viewportWidth &&
            height == viewportHeight
        ) {
            return true
        }
        ModuleLog.debug("BubbleNotify") {
            "STATUS_TICKER_BOUNDS l=" + left + " r=" + right + " w=" + width +
                " t=" + top + " h=" + height + " cw=" + contentWidth +
                " clockTop=" + clockTopPx + " clockH=" + clockHeightPx +
                " hostW=" + currentHost.width
        }
        applyLayout(left, top, width, height)
        return true
    }

    private fun relayoutOverlay() {
        if (!overlayAttached) return
        val currentHost = host ?: return
        // 折叠状态下的状态栏层级可能先暴露宿主、后挂上它的
        // 时钟子视图：一旦出现就重新绑定，不必等
        // 用户手动刷新状态栏。
        val clock = clockView
        if (clock == null || clock.parent == null) {
            val found = findClockView(currentHost)
            if (found is TextView) attachClockStyle(currentHost)
        }
        if (!applyTickerBounds()) return
        if (hasText) {
            hideStatusBarPeers(currentHost)
            copyClockStyle()
            // 可视宽度可能变了：按新边界重算文本宽度，并在原进度上继续滚，
            // 避免打字、旋屏、SystemUI 重建之后位移越界或被清零。
            updateScrollMetrics()
            startOrContinueScroll()
        }
    }

    /**
     * 只在几何真的变化时重排。
     *
     * 保活循环以前每 180ms 无条件 relayoutOverlay()：即使滚动条一动不动，
     * 也会触发一次 measure/layout + 邻居遍历，和面板/滚动动画抢主线程。
     */
    private fun relayoutOverlayIfGeometryChanged() {
        if (!overlayAttached) return
        val currentHost = host ?: return
        if (currentHost.measuredWidth <= 0) return
        captureClockGeometry()
        val left = clockOffsetInHost(false)
        val height = tickerRowHeight()
        val top = centeredTopInHost(height)
        val right = tickerRightBoundary(currentHost)
        val width = Math.max(1, right - left)
        if (left == this.left && top == this.top && width == viewportWidth &&
            height == viewportHeight
        ) {
            return
        }
        relayoutOverlay()
    }

    /**
     * 宿主重排（打字、旋屏、SystemUI 重建、挖孔避让变化）后同步可视宽度。
     *
     * 保活循环在滚动期间不再周期性 relayout（否则逐帧位移会出现顿挫），
     * 几何变化由此处补算，滚动进度不丢失。
     */
    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        // 宿主 ViewGroupOverlay 的布局坐标可能不同于按时钟计算的位置。
        // 此处只同步可视宽度，位置由 applyLayout 负责。
        // 不在 onLayout 中调用 layout() 或修改 LayoutParams，以免触发宿主重排到 (0,0)。
        val newContentWidth = Math.max(
            1,
            (r - l) - ticker.paddingLeft - ticker.iconSlot(),
        )
        if (newContentWidth == contentWidth) return
        contentWidth = newContentWidth
        if (!hasText) return
        handler.removeCallbacks(metricsAction)
        post(metricsAction)
    }

    /** 统一测量与布局：记录可视区几何，再按精确宽度摆放。 */
    private fun applyLayout(left: Int, top: Int, width: Int, height: Int) {
        viewportWidth = Math.max(1, width)
        viewportHeight = Math.max(1, height)
        measure(
            View.MeasureSpec.makeMeasureSpec(viewportWidth, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(viewportHeight, View.MeasureSpec.EXACTLY),
        )
        layout(left, top, left + viewportWidth, top + viewportHeight)
    }

    /** 查找状态栏时钟，并让本组件实时跟随其着色变化。 */
    private fun attachClockStyle(root: ViewGroup) {
        val found = findClockView(root)
        if (found is TextView) bindClock(found)
    }

    /**
     * 绑定时钟视图（同一个实例只挂一次 preDraw）。
     *
     * 旧实现每次 attach/relayout 都 addOnPreDrawListener：SystemUI 重建几次后，
     * 同一个时钟上会叠好几个监听器，每个都做一次 measureText。
     */
    private fun bindClock(found: TextView) {
        clockView = found
        if (styledClock === found) return
        unregisterClockStyleListener()
        styledClock = found
        runCatching { found.viewTreeObserver.addOnPreDrawListener(clockPreDrawListener) }
    }

    private fun unregisterClockStyleListener() {
        val clock = styledClock ?: return
        styledClock = null
        runCatching { clock.viewTreeObserver.removeOnPreDrawListener(clockPreDrawListener) }
    }

    /**
     * 取当前真正在状态栏里的时钟。
     *
     * 缓存引用可能指向 SystemUI 重建前的旧视图：旧视图已脱离或重新被点亮时，
     * 必须按当前树重新定位，否则会把旧时钟藏起来、新时钟照常显示
     * （截屏中「时钟和滚动条叠在一起」即由此产生）。
     */
    private fun refreshClockBinding(parent: ViewGroup, verify: Boolean = false): TextView? {
        val cached = clockView
        val needSearch = verify || cached == null || cached.parent == null ||
            cached.visibility == View.VISIBLE
        if (!needSearch) return cached
        var found = findClockView(parent)
        if (found !is TextView) {
            val root = parent.rootView
            if (root is ViewGroup && root !== parent) found = findClockView(root)
        }
        if (found is TextView) {
            bindClock(found)
            return found
        }
        return cached
    }

    /**
     * 顶栏邻居（时钟、通知图标组）在滚动期间直接原地隐藏，不做上移/回位动画。
     *
     * 旧实现把时钟 translationY 顶到屏幕外再淡出，回位要靠 160ms 属性动画；
     * 回位动画被 SystemUI 重建、属性动画取消或宿主重排打断时，translationY 会停在负值，
     * 表现为「时间停留在上方，直到下一次滚动才恢复」。这里改为只修改可见性：
     * 布局位置不变、无动画、恢复是同步的，不存在动画中途被打断的中间状态。
     * 用 INVISIBLE 而不是 GONE：保留时钟/通知区占位，避免状态栏重排后滚动条锚点漂移。
     */
    private fun hideStatusBarPeers(parent: ViewGroup, verify: Boolean = false) {
        val clock = refreshClockBinding(parent, verify)
        // 时钟只要又被 SystemUI 点亮，就重新藏回去：这是「时钟可见 ⇔ 滚动条不可见」
        // 的兜底，不依赖隐藏动作只发生在 show() 那一刻。
        if (clock != null && isPeerVisible(clock)) hidePeerInPlace(clock)
        val icons = findNotificationIcons(parent, verify)
        if (icons != null && icons !== this && icons !== clock && isPeerVisible(icons)) {
            hidePeerInPlace(icons)
        }
    }

    private fun isPeerVisible(view: View): Boolean =
        view.visibility == View.VISIBLE && view.alpha > 0.01f

    private fun isPeerHidden(view: View): Boolean = hiddenPeers.any { it.view === view }

    private fun hidePeerInPlace(view: View) {
        // 同一个视图被 SystemUI 重新点亮时，不能重复记录原始状态（会记成隐藏后的值）。
        if (!isPeerHidden(view)) hiddenPeers.add(HiddenPeer(view, view.visibility))
        view.animate().cancel()
        // 清掉历史版本可能残留的上移，避免旧状态继续显示成「卡在上面」。
        view.translationY = 0f
        view.alpha = 0f
        view.visibility = View.INVISIBLE
    }

    private fun restorePeers() {
        if (hiddenPeers.isEmpty()) return
        for (peer in hiddenPeers) {
            val view = peer.view
            view.animate().cancel()
            view.translationY = 0f
            // 隐藏期间可能有 SystemUI 自己的淡入淡出；恢复时直接给满 alpha，
            // 保证时钟/通知区回来就是完整可见，不依赖被打断的动画继续跑。
            view.alpha = 1f
            view.visibility = peer.visibility
        }
        hiddenPeers.clear()
    }

    private class HiddenPeer(val view: View, val visibility: Int)

    private fun findNotificationIcons(view: View?, verify: Boolean = false): View? {
        if (verify) notificationIconsView = null
        val cached = notificationIconsView
        if (cached != null && cached.parent != null) return cached
        notificationIconsView = null
        val found = searchNotificationIcons(view)
        if (found != null) notificationIconsView = found
        return found
    }

    private fun searchNotificationIcons(view: View?): View? {
        if (view == null || view === this || view === clockView) return null
        try {
            if (view.id != View.NO_ID) {
                val idName = view.resources.getResourceEntryName(view.id)
                if (idName == "notificationIcons" ||
                    idName.contains("notification_icon_area")
                ) {
                    return view
                }
            }
        } catch (ignored: Throwable) {
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                val found = searchNotificationIcons(view.getChildAt(i))
                if (found != null) return found
            }
        }
        return null
    }

    private fun clockOffsetInHost(vertical: Boolean): Int {
        val clock = clockView ?: return 0
        val currentHost = host ?: return 0
        try {
            val clockLocation = IntArray(2)
            val parentLocation = IntArray(2)
            clock.getLocationInWindow(clockLocation)
            currentHost.getLocationInWindow(parentLocation)
            return Math.max(
                0,
                if (vertical) {
                    clockLocation[1] - parentLocation[1]
                } else {
                    clockLocation[0] - parentLocation[0]
                },
            )
        } catch (ignored: Throwable) {
            return if (vertical) clock.top else clock.left
        }
    }

    private fun installHostLayoutListener(view: View) {
        if (hostLayoutOwner === view) return
        removeHostLayoutListener()
        lastHostWidth = view.width
        lastHostHeight = view.height
        val listener =
            View.OnLayoutChangeListener { _, l, t, r, b, _, _, _, _ ->
                val w = r - l
                val h = b - t
                val changed =
                    kotlin.math.abs(w - lastHostWidth) >= dp(24f) ||
                        kotlin.math.abs(h - lastHostHeight) >= dp(8f)
                lastHostWidth = w
                lastHostHeight = h
                if (changed) onHostGeometryChanged()
            }
        hostLayoutOwner = view
        hostLayoutListener = listener
        view.addOnLayoutChangeListener(listener)
    }

    private fun removeHostLayoutListener() {
        val owner = hostLayoutOwner
        val listener = hostLayoutListener
        if (owner != null && listener != null) {
            runCatching { owner.removeOnLayoutChangeListener(listener) }
        }
        hostLayoutOwner = null
        hostLayoutListener = null
    }

    /**
     * 宿主宽高变了（旋转/分辨率）：滚动条还按旧方向的宽度画，右侧会被屏幕边缘裁掉。
     * 时钟此刻被我们藏着、量不到新位置，所以先收起、等宿主完成布局，再按新几何重开这一条。
     */
    private fun onHostGeometryChanged() {
        if (!hasText) return
        if (ShadePanelState.isExpanded) {
            // 面板展开时宿主经常跟着重建：这时重启滚动只会和面板动画抢帧，
            // 而且收起后会出现「旧滚动条压在时钟上」。
            suspendForPanel()
            return
        }
        val text = fullText
        val rounds = displayRounds
        val speed = scrollPxPerSecond.toInt()
        val icon = tickerIconDrawable
        val mode = tickerIconMode
        val pkg = tickerIconPkg
        val notification = tickerIconNotification
        val callback = finishedAction
        finishedAction = null
        cancelPendingRestart()
        clearDisplay(restorePeerViews = true)
        finishedAction = callback
        val restart = Runnable {
            hostRestart = null
            if (!hasText && !ShadePanelState.isExpanded) {
                runCatching {
                    show(
                        text,
                        icon,
                        rounds,
                        speed,
                        mode,
                        pkg,
                        (dwellMillis / 1000L).toInt(),
                        notification,
                    )
                }
            }
        }
        hostRestart = restart
        handler.postDelayed(restart, HOST_RELAYOUT_RESTART_MS)
    }

    /** 记住时钟的纵向位置与高度；必须在 hideStatusBarPeers 之前调用。 */
    private fun captureClockGeometry() {
        val clock = clockView ?: return
        // 旧版本用上移+淡出隐藏时钟，回位动画期间 translationY 为负、alpha 未满，
        // 读到的是屏幕外位置。现在恢复是同步的，这里仍保留防护：只采信完全可见的时钟。
        if (clock.visibility != View.VISIBLE) return
        if (clock.translationY != 0f || clock.alpha < 0.99f) return
        val h = clock.height
        if (h <= 0) return
        clockTopPx = clockOffsetInHost(true)
        clockHeightPx = h
    }

    private fun tickerRowHeight(): Int {
        // 优先用时钟高度：滚动条要和时钟同高同中心，而不是和宿主容器中心对齐。
        if (clockHeightPx > 0) {
            return Math.max(dp(18f), Math.min(statusBarHeight(), clockHeightPx))
        }
        val currentHost = host
        var hostHeight = currentHost?.height ?: 0
        if (hostHeight <= 0 && currentHost != null) hostHeight = currentHost.measuredHeight
        val clockHeight = clockView?.height ?: 0
        val base = if (hostHeight > 0) {
            hostHeight
        } else {
            if (clockHeight > 0) clockHeight else statusBarHeight()
        }
        return Math.max(dp(18f), Math.min(statusBarHeight(), base))
    }

    private fun centeredTopInHost(height: Int): Int {
        // 与时钟中心对齐：top + height/2 == clockTop + clockHeight/2。
        if (clockTopPx >= 0 && clockHeightPx > 0) {
            val aligned = clockTopPx + (clockHeightPx - height) / 2
            if (aligned >= 0) return aligned
        }
        val currentHost = host
        var hostHeight = currentHost?.height ?: 0
        if (hostHeight <= 0 && currentHost != null) hostHeight = currentHost.measuredHeight
        if (hostHeight > 0) {
            return Math.max(0, (hostHeight - height) / 2 + dp(4f))
        }
        // 首次布局前先把这一行放在状态栏原点，
        // 等宿主有了高度，再由延后的一次布局把它居中。
        return dp(4f)
    }

    /** 右界固定为屏幕顶部中点，再换算到完整状态栏宿主坐标。 */
    private fun tickerRightBoundary(parent: ViewGroup): Int {
        val root = parent.rootView
        val rootLocation = IntArray(2)
        val hostLocation = IntArray(2)
        root.getLocationOnScreen(rootLocation)
        parent.getLocationOnScreen(hostLocation)
        val screenWidth = root.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
        return StatusTickerBounds.rightBoundary(
            screenLeft = rootLocation[0],
            screenWidth = screenWidth,
            hostLeft = hostLocation[0],
        )
    }

    /** 从状态栏时钟复制字体与颜色；找不到时钟时退回到状态栏前景色。 */
    private fun copyClockStyle() {
        // 每帧都会走这里：先用开销最低的属性比较过滤绝大多数调用，
        // 避免逐帧去解析主题前景色。时钟样式真正变化时再走完整路径。
        val quickClock = clockView
        if (quickClock != null) {
            val quickColor = quickClock.currentTextColor
            val rawSize = quickClock.textSize
            val quickSize =
                if (rawSize > 0f) {
                    Math.max(dp(9f).toFloat(), Math.min(dp(12f).toFloat(), rawSize))
                } else {
                    styleSize
                }
            if (Color.alpha(quickColor) != 0 &&
                quickColor == styleColor && quickSize == styleSize &&
                quickClock.typeface === styleTypeface
            ) {
                refreshTickerIconIfNeeded()
                return
            }
        }
        var color = statusForeground()
        var size = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_SP,
            11f,
            resources.displayMetrics,
        )
        var face = ticker.paint.typeface
        val clock = clockView
        if (clock != null) {
            color = clock.currentTextColor
            val clockSize = clock.textSize
            if (clockSize > 0f) {
                size = Math.max(dp(9f).toFloat(), Math.min(dp(12f).toFloat(), clockSize))
            }
            face = clock.typeface
        }
        if (Color.alpha(color) == 0) color = statusForeground()
        // 单色图标跟着状态栏文字色走：图标和文字必须同源同色，否则会出现
        // 「文字变白、图标还是黑的」。这里放在样式早退之前：颜色没变也可能
        // 刚换上一条通知（图标还没按当前颜色出过图）。
        refreshTickerIconIfNeeded()
        // 状态栏每帧都会走这个 preDraw；值没变就别重设 paint、也别 measureText。
        if (color == styleColor && size == styleSize && face === styleTypeface) return
        styleColor = color
        styleSize = size
        styleTypeface = face
        ticker.paint.color = color
        ticker.paint.textSize = size
        ticker.paint.typeface = face
        // 字号/字体变了，文本宽度要重新量；滚动上限也要跟着重算，
        // 否则按旧字号量出来的宽度偏小，尾巴会被提前截断。
        ticker.refreshWidth()
        updateScrollMetrics()
        if (scrollActive) {
            scrollOffset = HorizontalTickerMotion.clampOffset(scrollOffset, scrollLimitWidth())
            ticker.offsetX = scrollOffset
        }
    }

    /**
     * 单色图标重新上色（只在颜色真的变了才重画）。
     *
     * 状态栏每帧都会走一次 preDraw，每次都重出位图会明显吃掉滚动帧率，
     * 所以用 [tickerIconTint] 记住当前位图用的颜色，相同就直接返回。
     */
    private fun refreshTickerIconIfNeeded() {
        if (tickerIconMode == StatusTickerIconMode.FollowSystem) return
        val drawable = tickerIconDrawable ?: return
        if (tickerForeground() == tickerIconTint) return
        ticker.icon =
            bitmapForIcon(drawable, tickerIconMode, tickerIconPkg, tickerIconNotification)
    }

    /**
     * 通知图标样式切换（跟随系统 ⇄ 单色）：立刻按新样式重出当前图标，排队项同步换模式。
     * 颜色/字体没变时 preDraw 不会触发重绘，所以这里必须主动重算一次位图。
     */
    fun updateIconMode(mode: StatusTickerIconMode) {
        pendingIconMode = mode
        if (tickerIconMode == mode) return
        tickerIconMode = mode
        tickerIconTint = Int.MIN_VALUE
        if (!hasText) return
        val drawable = tickerIconDrawable ?: return
        ticker.icon =
            bitmapForIcon(drawable, mode, tickerIconPkg, tickerIconNotification)
    }

    fun show(
        text: String,
        icon: Drawable? = null,
        rounds: Int = 1,
        speedPxPerSecond: Int = ModulePreferences.DEFAULT_STATUS_SCROLL_SPEED,
        /** 通知图标：跟随系统 / 单色图标。 */
        iconMode: StatusTickerIconMode = StatusTickerIconMode.FollowSystem,
        /** 图标所属包名：单色取图要用它找自适应图标的前景层。 */
        pkg: String? = null,
        /** 短消息停留时长（秒）：只在不滚动时生效。 */
        dwellSeconds: Int = ModulePreferences.DEFAULT_STATUS_TICKER_DWELL_SECONDS,
        /** 图标来源通知（StatusBarNotification）：单色渲染优先从它解析 smallIcon。 */
        notification: StatusBarNotification? = null,
    ) {
        // 面板展开时绝不启动：通知可能在面板里刚被阅读过，收起后更不应依据旧状态重新出现。
        if (ShadePanelState.isExpanded) {
            ModuleLog.debug("BubbleNotify") { "STATUS_TICKER_SUPPRESSED_PANEL" }
            return
        }
        cancelPendingRestart()
        panelSuspended = false
        keepAliveTicks = 0
        val currentHost = host
        if (currentHost == null) {
            pendingText = text
            pendingIcon = icon
            pendingIconMode = iconMode
            pendingIconPkg = pkg
            pendingIconNotification = notification
            hasPending = true
            return
        }
        if (!overlayAttached) attachTo(currentHost)
        // 面板恰好在这一帧展开时，attachTo 会拒绝挂载；此时不要继续布置。
        if (!overlayAttached) return
        handler.removeCallbacks(panelRestoreCheck)
        // 左侧图标（不滚）：先换好，后面的可视宽度计算要把它的槽位扣掉。
        tickerIconDrawable = icon
        tickerIconMode = iconMode
        tickerIconPkg = pkg
        tickerIconNotification = notification
        ticker.icon = icon?.let { bitmapForIcon(it, iconMode, pkg, notification) }
        dwellMillis =
            ModulePreferences.coerceStatusTickerDwellSeconds(dwellSeconds) * 1000L
        // 分辨率/密度/宿主尺寸可能在两条滚动之间变过：每次显示都按当前几何重排一次，
        // 不能沿用上一条留下的 top/height（改分辨率后时钟位置和状态栏高度都会变）。
        applyTickerBounds()
        visibility = View.VISIBLE
        animate().cancel()
        alpha = 1f
        shownAt = SystemClock.uptimeMillis()
        displayRounds = ModulePreferences.coerceStatusScrollRounds(rounds)
        scrollPxPerSecond =
            ModulePreferences.coerceStatusScrollSpeed(speedPxPerSecond).toFloat()
        completedRounds = 0
        captureClockGeometry()
        hideStatusBarPeers(currentHost, verify = true)
        copyClockStyle()
        fullText = text
        stopScroll()
        ticker.text = text
        hasText = true
        updateScrollMetrics()
        // 一进场就铺满可见：位移从 0 开始，不做"从右缘滑入"，
        // 否则开头那段会留一大片空白。
        ticker.offsetX = 0f
        scrollOffset = 0f
        ticker.alpha = 0f
        ticker.animate().alpha(1f).setDuration(170L).start()
        handler.removeCallbacks(removeAction)
        // 起滚等淡入结束：挂载、藏邻居、首帧按需测量都落在这 170ms 里。
        val longText = HorizontalTickerMotion.shouldScroll(measuredTextWidth, contentWidth.toFloat())
        val fluidCovered = !longText && fluidCoveredByCloud()
        if (HorizontalTickerMotion.shouldScroll(measuredTextWidth, contentWidth.toFloat(), fluidCovered)) {
            if (fluidCovered) {
                ModuleLog.debug("BubbleNotify") {
                    "STATUS_TICKER_FLUID_CLOUD_FORCE_SCROLL textW=" + measuredTextWidth.toInt() +
                        " contentW=" + contentWidth
                }
            }
            scheduleScrollStart()
        } else {
            // 短通知没有滚动结束回调，需要单独安排可见时长和移除。
            scheduleShortDwell()
        }
        scheduleOverlayKeepAlive()
    }

    /**
     * 图标 → 位图：单色模式走 [NotificationIconMonoHook.renderMonoIcon]（与状态栏通知图标
     * onView 完全同一入口：应用图标唯一来源、包名适配、方块拦截、3× 超采样 + 预乘下采样），
     * 其余（跟随系统）直接栅格化通知自带图标，保持样式开关语义不变。
     *
     * 单色取图与「单色通知」的开关无关：那边关掉，这里照样出单色；图标槽的栅格尺寸、
     * 前景色（时钟/滚动条前景色）与布局仍由滚动通知自己决定。
     * 取图失败（例如 SystemUI 里没有实例）就退回原图，不让滚动条因为一个图标空掉。
     */
    private fun bitmapForIcon(
        drawable: Drawable,
        mode: StatusTickerIconMode,
        pkg: String?,
        notification: StatusBarNotification? = null,
    ): Bitmap {
        if (mode != StatusTickerIconMode.FollowSystem &&
            io.github.hoerire.free.platform.coloros.ColorOsPlatform.isMonoIconSupported
        ) {
            val tint = tickerForeground()
            val renderer = io.github.hoerire.free.hook.NotificationIconMonoHook.shared
            if (renderer != null) {
                val rendered =
                    runCatching {
                        renderer.renderMonoIcon(
                            context,
                            drawable,
                            pkg,
                            tint,
                            ICON_RASTER_PX,
                            notification = notification,
                        )
                    }.getOrNull()
                if (rendered != null) {
                    tickerIconTint = tint
                    ModuleLog.debug("BubbleNotify") {
                        "STATUS_TICKER_ICON pkg=" + pkg +
                            " tint=#" + Integer.toHexString(tint) +
                            " clock=#" + Integer.toHexString(clockView?.currentTextColor ?: 0) +
                            " bar=#" + Integer.toHexString(
                            io.github.hoerire.free.hook.NotificationIconMonoHook.shared
                                ?.lastStatusBarColor ?: 0,
                        ) +
                            " night=" + nightMode()
                    }
                    return rendered
                }
            }
        }
        // 退回原图（没有单色上色可言）：记成无效色，字幕一换色就再试一次单色取图。
        tickerIconTint = Int.MIN_VALUE
        return rasterizeIcon(drawable)
    }

    /** 通知图标 → 小位图（按最长边等比铺满，绘制时再按行高缩放）。 */
    private fun rasterizeIcon(drawable: Drawable): Bitmap {
        val size = ICON_RASTER_PX
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val oldBounds = drawable.copyBounds()
        val intrinsicWidth = drawable.intrinsicWidth.takeIf { it > 0 } ?: size
        val intrinsicHeight = drawable.intrinsicHeight.takeIf { it > 0 } ?: size
        val scale = size.toFloat() / maxOf(intrinsicWidth, intrinsicHeight)
        val width = (intrinsicWidth * scale).toInt().coerceIn(1, size)
        val height = (intrinsicHeight * scale).toInt().coerceIn(1, size)
        val left = (size - width) / 2
        val top = (size - height) / 2
        // 「跟随系统」得到的是应用自身的方形图标：状态栏中的方角块过于突兀，
        // 按自适应图标的圆角比例（约 22%）裁剪。单色剪影本身透明，裁剪后不变。
        val radius = minOf(width, height) * ICON_CORNER_RATIO
        val clip = Path()
        clip.addRoundRect(
            RectF(left.toFloat(), top.toFloat(), (left + width).toFloat(), (top + height).toFloat()),
            radius,
            radius,
            Path.Direction.CW,
        )
        val checkpoint = canvas.save()
        runCatching {
            canvas.clipPath(clip)
            drawable.setBounds(left, top, left + width, top + height)
            drawable.draw(canvas)
        }
        canvas.restoreToCount(checkpoint)
        drawable.bounds = oldBounds
        return bitmap
    }

    fun setFinishedAction(action: (() -> Unit)?) {
        finishedAction = action
    }

    fun isShowing(): Boolean {
        return hasText
    }

    fun finishCurrentRoundSoon() {
        if (!hasText) return
        displayRounds = Math.min(displayRounds, completedRounds + 1)
    }

    fun removeImmediately(force: Boolean = false) {
        val elapsed = SystemClock.uptimeMillis() - shownAt
        if (!force && hasText && elapsed >= 0L && elapsed < 1_500L && isScreenInteractive()) {
            // 防止滚动条首帧遇到 SystemUI/状态栏重建而误走公共清理路径；
            // 真正息屏时的清理仍会执行，因为那时显示已经不可交互。
            handler.removeCallbacks(removeAction)
            handler.postDelayed(removeAction, 1_500L - elapsed)
            scheduleOverlayKeepAlive()
            ModuleLog.debug("BubbleNotify") { "状态滚动提前移除已推迟" }
            return
        }
        cancelPendingRestart()
        // 保持透明宿主挂载：否则 ColorOS 会重建左侧状态栏分组，
        // 让时钟与图标的显隐和这里抢时序。
        clearDisplay(restorePeerViews = true)
        val callback = finishedAction
        if (callback != null) handler.post { callback() }
    }

    /** 面板展开的第一帧就同步置位：清理消息还没跑到时，onDraw 也不会再画。 */
    fun setPanelSuspended(suspended: Boolean) {
        panelSuspended = suspended
        if (!suspended) return
        // 进场 alpha 动画没跑完时会被属性动画重新拉回 1：先取消再清零。
        ticker.animate().cancel()
        alpha = 0f
        ticker.alpha = 0f
        ticker.invalidate()
    }

    /**
     * 面板（通知中心/控制中心）开始展开：立刻结束本轮滚动。
     *
     * 不恢复时钟/图标：面板展开期间状态栏自行处理它们，立即写回可见性会冲突；
     * 收起时由 [resumeAfterPanel] 统一还给宿主。
     */
    fun suspendForPanel() {
        panelSuspended = true
        handler.removeCallbacks(scrollStartAction)
        cancelPendingRestart()
        clearDisplay(restorePeerViews = false)
        // 收起回调若因为 SystemUI 重建/监听丢失没到，至少别让时钟永远被藏着。
        handler.removeCallbacks(panelRestoreCheck)
        handler.postDelayed(panelRestoreCheck, 1_000L)
    }

    /**
     * 面板收起：只恢复邻居，绝不让旧滚动重新出现。
     *
     * 新通知必须重新走 show()（且要等面板彻底收起），这样才不会出现
     * 「收起后滚动条压在时钟上」。
     */
    fun resumeAfterPanel() {
        // 收起回调可能比新的一条滚动更晚到：此时滚动条已经重新开始，
        // 不能被这条迟到的恢复清掉。
        if (!panelSuspended && hasText) return
        panelSuspended = false
        cancelPendingRestart()
        clearDisplay(restorePeerViews = true)
    }

    private fun clearDisplay(restorePeerViews: Boolean) {
        handler.removeCallbacks(removeAction)
        handler.removeCallbacks(scrollStartAction)
        handler.removeCallbacks(overlayKeepAliveAction)
        handler.removeCallbacks(panelRestoreCheck)
        hasText = false
        completedRounds = 0
        // 先把滚动条藏掉，再恢复时钟：任何一帧都不能出现两者同时可见。
        animate().cancel()
        ticker.animate().cancel()
        alpha = 0f
        ticker.alpha = 0f
        stopScroll()
        ticker.offsetX = 0f
        ticker.text = ""
        ticker.icon = null
        tickerIconDrawable = null
        tickerIconNotification = null
        tickerIconTint = Int.MIN_VALUE
        fullText = ""
        measuredTextWidth = 0f
        scrollOffset = 0f
        shownAt = 0L
        if (restorePeerViews) restorePeers()
    }

    private fun cancelPendingRestart() {
        val restart = hostRestart ?: return
        hostRestart = null
        handler.removeCallbacks(restart)
    }

    /**
     * 状态栏每次绘制前复核「时钟可见 ⇔ 滚动条不可见」。
     *
     * 不依赖隐藏动作只发生在 show() 那一刻：SystemUI 收起面板/重建状态栏时
     * 会把时钟重新点亮，这里当帧就把它藏回去。
     */
    private fun enforceTickerExclusivity() {
        if (!hasText) {
            // 反向约束：滚动条没在显示时，时钟/图标不能被留在隐藏状态，
            // 否则就是「状态栏空白」。面板暂停期间例外（收起时统一恢复）。
            if (!panelSuspended && !ShadePanelState.isExpanded && hiddenPeers.isNotEmpty()) {
                restorePeers()
            }
            return
        }
        val currentHost = host ?: return
        if (ShadePanelState.isExpanded) {
            setPanelSuspended(true)
            handler.removeCallbacks(panelCleanupAction)
            handler.post(panelCleanupAction)
            return
        }
        hideStatusBarPeers(currentHost)
    }

    private fun registerExclusivityListener() {
        if (exclusivityRegistered) return
        runCatching {
            viewTreeObserver.addOnPreDrawListener(exclusivityListener)
            exclusivityRegistered = true
        }
    }

    private fun unregisterExclusivityListener() {
        if (!exclusivityRegistered) return
        exclusivityRegistered = false
        runCatching { viewTreeObserver.removeOnPreDrawListener(exclusivityListener) }
    }

    private fun isScreenInteractive(): Boolean {
        return try {
            val power = context.getSystemService(PowerManager::class.java)
            power == null || power.isInteractive
        } catch (ignored: Throwable) {
            true
        }
    }

    /**
     * 按当前可视宽度重算整条文本的测量宽度，并把已有位移夹回合法区间。
     *
     * 每次重排都调用：可视宽度变了（打字、旋屏、挖孔避让、SystemUI 重建）时，
     * 滚动要接着走而不是被打回起点。
     */
    private fun updateScrollMetrics() {
        if (!hasText || fullText.isEmpty()) return
        // 文本宽度以 paint 的测量值为准，并带上 ticker 自身的左右留白：
        // 这个值同时是"滚动距离"和"ticker 的布局宽度"，两者必须一致，
        // 否则要么末尾断字，要么滚过头留白。
        // 文本宽度直接由 paint 量，带上 ticker 自己的左右留白。
        // 不经过 TextView 的测量，就不会被上一条通知的宽度带偏。
        measuredTextWidth = if (contentWidth <= 0) {
            0f
        } else {
            ticker.textWidth + ticker.paddingLeft + ticker.paddingRight
        }
        if (scrollActive) {
            scrollOffset = HorizontalTickerMotion.clampOffset(scrollOffset, scrollLimitWidth())
            ticker.offsetX = scrollOffset
        }
    }

    /**
     * 位移能走到多远：懒测量模式下整条宽度还没量完，此时不能拿"已量的前缀"
     * 当终点（会把长通知提前判成滚完），只能用"未知"。
     */
    private fun scrollLimitWidth(): Float = ticker.totalWidth() ?: Float.MAX_VALUE

    /**
     * 等淡入动画（170ms）结束再起滚。
     *
     * 旧实现 show() 里直接起滚：第一帧同时要做"把滚动条挂进状态栏、藏掉时钟与
     * 通知图标、按需测量文本、推进位移」四件事，因此刚开始滚动的一两帧会明显掉帧。
     * 淡入期间文字本就在原地渐显，延迟 170ms 起滚不可察觉。
     */
    private fun scheduleScrollStart() {
        handler.removeCallbacks(scrollStartAction)
        handler.postDelayed(scrollStartAction, SCROLL_START_DELAY_MS)
    }

    /** 短文本不滚动时只停留 [dwellMillis] 就收起。 */
    private fun scheduleShortDwell() {
        handler.removeCallbacks(removeAction)
        handler.postDelayed(removeAction, dwellMillis)
    }

    /** 文本超出可视宽度，或被流体云胶囊盖住时滚动；否则保持左对齐静态显示。 */
    private fun shouldTickerScroll(): Boolean {
        if (HorizontalTickerMotion.shouldScroll(measuredTextWidth, contentWidth.toFloat())) {
            return true
        }
        return HorizontalTickerMotion.shouldScroll(
            measuredTextWidth,
            contentWidth.toFloat(),
            fluidCoveredByCloud(),
        )
    }

    /**
     * 流体云（胶囊/实时活动）当前是否真的盖住短消息文字区域。
     *
     * 只看同一条状态栏窗口里的真实可见胶囊，并且只和短消息静态文字实际绘制区域
     * （左对齐的 icon/文字段）比较：滚动条视口右半延伸到屏幕中点的空白区不算，
     * 所以胶囊在视口右侧但没碰到文字时，短消息仍保持按长度自适应不滚动。
     *
     * 只在起滚判定/重排时调用，不在逐帧路径里做 WindowManagerGlobal 扫描。
     */
    private fun fluidCoveredByCloud(): Boolean {
        val currentHost = host ?: return false
        if (!overlayAttached) return false
        val cloud = runCatching {
            FluidCloudDetector.find(
                resources,
                exclude = this,
                windowRoot = currentHost.rootView,
            )
        }.getOrNull() ?: return false
        val textWidth = ticker.textWidth
        if (textWidth <= 0f) return false
        val hostLocation = IntArray(2)
        currentHost.getLocationOnScreen(hostLocation)
        val tickerLeft = hostLocation[0] + left
        val tickerTop = hostLocation[1] + top
        val textStartOffset = ticker.paddingLeft + ticker.iconSlot()
        val covered = StatusTickerBounds.coversShortText(
            tickerScreenLeft = tickerLeft,
            tickerScreenTop = tickerTop,
            tickerScreenHeight = viewportHeight,
            textStartOffset = textStartOffset,
            textWidth = textWidth,
            cloudLeft = cloud.left,
            cloudTop = cloud.top,
            cloudRight = cloud.right,
            cloudBottom = cloud.bottom,
        )
        if (covered) {
            val textLeft = tickerLeft + textStartOffset
            ModuleLog.debug("BubbleNotify") {
                "STATUS_TICKER_FLUID_CLOUD_OVERLAP textL=" + textLeft +
                    " textR=" + (textLeft + kotlin.math.ceil(textWidth.toDouble()).toInt()) +
                    " top=" + tickerTop +
                    " bottom=" + (tickerTop + viewportHeight) +
                    " cloud=" + cloud.left + "," + cloud.top + "," +
                    cloud.right + "," + cloud.bottom
            }
        }
        return covered
    }

    /** 文本超出可视宽度才滚；短文本保持左对齐静态显示（流体云遮挡时除外）。 */
    private fun startOrContinueScroll() {
        if (!hasText || fullText.isEmpty()) {
            stopScroll()
            return
        }
        // 面板展开/暂停期间绝不重新起帧：逐帧 invalidate 正是面板动画掉帧的来源。
        if (panelSuspended || ShadePanelState.isExpanded) {
            stopScroll()
            return
        }
        if (!shouldTickerScroll()) {
            stopScroll()
            ticker.offsetX = 0f
            scheduleShortDwell()
            return
        }
        if (!scrollActive) {
            scrollActive = true
            ModuleLog.debug("BubbleNotify") {
                "STATUS_TICKER_SCROLL_START textW=" + measuredTextWidth.toInt() +
                    " contentW=" + contentWidth + " px/s=" + scrollPxPerSecond +
                    " rounds=" + displayRounds
            }
            // 进场即滚：停留会看起来像掉了一帧。
            scrollOffset = HorizontalTickerMotion.clampOffset(ticker.offsetX, scrollLimitWidth())
            lastScrollStepAt = SystemClock.uptimeMillis()
            scrollFrameCount = 0
            scrollFrameSumMs = 0L
            scrollFrameMaxMs = 0L
            scrollFrameSlow = 0
        }
        scrollOffset = HorizontalTickerMotion.clampOffset(scrollOffset, scrollLimitWidth())
        ticker.offsetX = scrollOffset
        scheduleScrollStep(0L)
    }

    private fun stopScroll() {
        scrollActive = false
        Choreographer.getInstance().removeFrameCallback(scrollFrame)
        logScrollFrameStats()
    }

    /**
     * 本轮滚动的帧间隔统计（诊断模式开启时输出）。
     *
     * 用来区分「我们自己画得慢」和「SystemUI 主线程被别处占住」：
     * 平均/最大值都接近 vsync 间隔 → 卡顿不在这条滚动链路里。
     */
    private fun logScrollFrameStats() {
        val count = scrollFrameCount
        if (count <= 0) return
        val avg = scrollFrameSumMs / count
        ModuleLog.debug("BubbleNotify") {
            "STATUS_TICKER_FRAME_STATS_n" + count + "_avg" + avg +
                "_max" + scrollFrameMaxMs + "_over20_" + scrollFrameSlow
        }
        scrollFrameCount = 0
        scrollFrameSumMs = 0L
        scrollFrameMaxMs = 0L
        scrollFrameSlow = 0
    }

    /** 逐帧回调对齐 vsync：比 postDelayed(16) 少一次唤醒抖动。 */
    private fun scheduleScrollStep(delayMs: Long) {
        val choreographer = Choreographer.getInstance()
        choreographer.removeFrameCallback(scrollFrame)
        if (!scrollActive) return
        if (panelSuspended || ShadePanelState.isExpanded) {
            scrollActive = false
            return
        }
        if (delayMs > 0L) {
            handler.postDelayed({ if (scrollActive) choreographer.postFrameCallback(scrollFrame) }, delayMs)
        } else {
            choreographer.postFrameCallback(scrollFrame)
        }
    }

    private fun stepScroll() {
        if (!hasText || !scrollActive) return
        if (panelSuspended || ShadePanelState.isExpanded) {
            stopScroll()
            return
        }
        val timestamp = SystemClock.uptimeMillis()
        val elapsed = Math.max(1L, timestamp - lastScrollStepAt)
        lastScrollStepAt = timestamp
        scrollFrameCount++
        scrollFrameSumMs += elapsed
        if (elapsed > scrollFrameMaxMs) scrollFrameMaxMs = elapsed
        if (elapsed > 20L) scrollFrameSlow++
        if (elapsed >= 30L) {
            // 记下每一次明显的停顿：和别的周期任务（例如网速刷新）对时间戳就能定位来源。
            ModuleLog.debug("BubbleNotify") { "STATUS_TICKER_SLOW_FRAME_" + elapsed }
        }
        // 卡顿后不追帧：按固定帧预算推进。真实间隔超过预算时宁可整体慢一点，
        // 也不要在恢复的第一帧一次性推进积压的位移（跳变比慢一帧更明显）。
        if (elapsed > STALL_LOG_MS) {
            ModuleLog.debug("BubbleNotify") {
                "STATUS_TICKER_SCROLL_STALL_" + elapsed + "ms_drop" +
                    (elapsed - HorizontalTickerMotion.MAX_STEP_MS)
            }
        }
        // 懒测量模式下整条宽度可能还没量完：此时不能拿前缀宽度当终点
        // （会提前判成"滚完"）。这里先把宽度表补到可视区右缘，量完了才拿总宽做终点；
        // 还没量完就按"未知"推进，绝不提前收场。
        // 只有懒测量（还没量完）的长通知才需要补表：短通知早就整条量好了。
        if (ticker.totalWidth() == null) {
            ticker.prepareWidthsUpTo(-scrollOffset + viewportWidth.toFloat())
        }
        val totalWidth = ticker.totalWidth()
        scrollOffset = HorizontalTickerMotion.advanceOffset(
            offset = scrollOffset,
            elapsedMs = HorizontalTickerMotion.stepBudgetMs(elapsed),
            pxPerSecond = scrollPxPerSecond,
            textWidth = totalWidth ?: Float.MAX_VALUE,
        )
        if (totalWidth != null && scrollOffset <= -totalWidth) {
            // 一整遍滚完：这里才是"完成一轮"。
            completedRounds++
            if (HorizontalTickerMotion.isFinished(completedRounds, displayRounds)) {
                // 文本已经全部滚出可视区，立即收回。
                // 「停留 5 秒」只服务短文本（show 里 !scrollActive 的分支）；
                // 滚动完再停会让状态栏只剩左边一个孤立图标，文字什么都看不到。
                removeImmediately(force = true)
                return
            }
            scrollOffset = 0f
        }
        ticker.offsetX = scrollOffset
        scheduleScrollStep(0L)
    }

    private fun detachOverlay() {
        handler.removeCallbacks(overlayKeepAliveAction)
        handler.removeCallbacks(panelRestoreCheck)
        cancelPendingRestart()
        removeHostLayoutListener()
        unregisterExclusivityListener()
        unregisterClockStyleListener()
        restorePeers()
        val currentHost = host
        if (currentHost != null && overlayAttached) {
            try {
                currentHost.overlay.remove(this)
            } catch (ignored: Throwable) {
            }
        }
        overlayAttached = false
    }

    /**
     * 状态栏此刻真正在用的前景色（文字与单色图标共用这一条来源）。
     *
     * **不能只看 `uiMode`**：状态栏明暗由当前窗口/壁纸决定（深色应用、深色壁纸会把
     * 时钟和图标刷成白色），与系统夜间模式不一定同步。此前按 `uiMode` 取色，
     * 导致「文字为白色、滚动通知图标仍为黑色」。
     * 顺序：时钟当前文字色 → 上次同步的样式色 → 状态栏图标色（SystemUI 下发同源）→ uiMode 推测。
     */
    private fun tickerForeground(): Int {
        val clock = clockView
        if (clock != null) {
            val color = clock.currentTextColor
            if (Color.alpha(color) != 0) return color
        }
        if (styleColor != Int.MIN_VALUE && Color.alpha(styleColor) != 0) return styleColor
        val shared = io.github.hoerire.free.hook.NotificationIconMonoHook.shared
        val bar = shared?.lastStatusBarColor ?: Int.MIN_VALUE
        if (bar != Int.MIN_VALUE && Color.alpha(bar) != 0) return bar
        return statusForeground()
    }

    private fun nightMode(): Boolean =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    /** 最后的兜底：时钟和状态栏图标色都拿不到时，按系统夜间模式猜一个。 */
    private fun statusForeground(): Int = if (nightMode()) Color.WHITE else Color.BLACK

    private fun findClockView(root: ViewGroup): View? {
        // 优先按 id 查找状态栏时钟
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

    private fun dp(value: Float): Int {
        return Math.round(value * resources.displayMetrics.density)
    }

    private fun statusBarHeight(): Int {
        val id = resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id == 0) dp(24f) else resources.getDimensionPixelSize(id)
    }


}
