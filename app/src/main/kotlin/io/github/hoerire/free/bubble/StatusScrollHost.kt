package io.github.hoerire.free.bubble

import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Handler
import android.os.SystemClock
import android.text.TextPaint
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.logic.StatusScrollGeometry
import io.github.hoerire.free.logic.StatusScrollTextLayout
import io.github.hoerire.free.runtime.ShadePanelState
import kotlin.math.ceil

/** 旋转/宿主尺寸变化后，等布局动画落定再重开滚动通知（毫秒）。 */
private const val HOST_RELAYOUT_RESTART_MS = 320L

/** 保活间隔（毫秒）。 */
private const val KEEP_ALIVE_INTERVAL_MS = 180L

/** 每隔这么多拍保活做一次完整核对：重新定位时钟与通知图标组，覆盖被 SystemUI 换掉的实例。 */
private const val KEEP_ALIVE_FULL_VERIFY_TICKS = 4

/** 挂载后补布局的延时（毫秒）：SystemUI 可能晚一帧才量完状态栏宿主，届时用真实宿主边界再布局一次。 */
private val RELAYOUT_SETTLE_DELAYS_MS = longArrayOf(90L, 260L)

/** 一条滚动通知的显示参数；宿主尺寸变化后重启滚动通知时原样再交给显示会话。 */
internal data class StatusScrollContent(
    val text: String,
    val icon: StatusScrollIconSlot.Source,
    val rounds: Int,
    val speedPxPerSecond: Int,
)

/**
 * 滚动通知的显示会话：宿主挂载器经此接口读写「当前显示的是什么」。
 *
 * 挂载、重排与保活由 [StatusScrollHostAnchor] 负责，它不持有通知内容；
 * 通知内容、面板暂停与收场都在实现这一接口的滚动通知容器里。
 */
internal interface StatusScrollSession {
    /** 当前是否有一条通知在显示。 */
    val hasText: Boolean

    /** 面板（通知中心/控制中心）展开或滚动被暂停期间为 true。 */
    val panelBlocked: Boolean

    /** 滚动是否正在进行：进行中不做周期性重排。 */
    val scrollActive: Boolean

    /** 正在显示这一条所用的停留时长（秒）。 */
    val dwellSeconds: Int

    /** 正在显示这一条的显示参数；只在 [hasText] 为 true 时读取。 */
    fun currentContent(): StatusScrollContent

    /** 挂载完成后显示宿主未定位时排队的那一条；没有排队项时不做任何事。 */
    fun showPendingIfAny()

    /** 宿主尺寸变化后按原显示参数重新显示这一条。 */
    fun show(content: StatusScrollContent, dwellSeconds: Int)

    /** 面板开始展开：立刻结束本轮滚动，被隐藏的邻居留到收起时恢复。 */
    fun suspendForPanel()

    /** 收起当前显示；[restorePeerViews] 为 true 时同时恢复被隐藏的邻居。 */
    fun clearDisplay(restorePeerViews: Boolean)

    /** 取出结束回调：重启期间不触发，重启后经 [restoreFinishedAction] 交回。 */
    fun takeFinishedAction(): (() -> Unit)?

    /** 把取出的结束回调交回；宿主尺寸变化后重启之前调用。 */
    fun restoreFinishedAction(action: (() -> Unit)?)

    /** 换到新的宿主之前撤下旧的挂载关系。 */
    fun detachForReattach()

    /** 可视宽度变化后：按新边界重算文本宽度并在原进度上继续滚动。 */
    fun onViewportChanged()

    /** 挂载完成后注册「时钟可见 ⇔ 滚动通知不可见」的逐帧复核。 */
    fun registerExclusivityListener()
}

/**
 * 把滚动通知挂到状态栏宿主上并维持它的位置：挂载、按时钟几何重排、周期保活、宿主尺寸变化后重启。
 *
 * 滚动通知不建独立窗口，而是加入宿主的 ViewGroupOverlay，画在时钟与图标子视图之上。
 * 宿主与时钟实例都可能被 SystemUI 重建：保活循环只在滚动通知真的掉出宿主时补挂，
 * 其余时间只核对邻居与时钟，不做周期性重排。位置与尺寸由 [StatusScrollHostGeometry] 换算。
 *
 * 时钟、邻居与行几何这三样都依附在宿主上，由本类创建并持有。
 *
 * @param overlay 滚动通知容器本身。
 * @param session 当前显示会话；挂载器只经它读写通知内容与显示状态。
 * @param isStyleSyncNeeded 每帧绘制前是否需要同步时钟样式，见 [StatusScrollClockTracker]。
 * @param onIconRefresh 单色图标可能需要按当前前景色重新上色时回调。
 * @param onStyleApplied 时钟样式变化并已写入画笔后回调。
 */
internal class StatusScrollHostAnchor(
    private val handler: Handler,
    private val overlay: ViewGroup,
    private val ticker: StatusScrollTickerView,
    private val session: StatusScrollSession,
    isStyleSyncNeeded: () -> Boolean,
    onIconRefresh: () -> Unit,
    onStyleApplied: () -> Unit,
) {
    /** 滚动通知这一行的几何换算。 */
    val geometry: StatusScrollHostGeometry =
        StatusScrollHostGeometry(
            resources = overlay.resources,
            host = { host },
            clock = { clock.current },
        )

    /** 状态栏时钟的定位与样式跟随。 */
    val clock: StatusScrollClockTracker =
        StatusScrollClockTracker(
            resources = overlay.resources,
            paint = ticker.paint,
            isStyleSyncNeeded = isStyleSyncNeeded,
            onIconRefresh = onIconRefresh,
            onStyleApplied = onStyleApplied,
        )

    /** 状态栏邻居的隐藏与恢复。 */
    val peers: StatusScrollPeerHider = StatusScrollPeerHider(overlay = overlay, clock = clock)

    /** 滚动通知所在的宿主容器。 */
    var host: ViewGroup? = null
        private set

    /** 滚动通知是否已加入宿主的 overlay。 */
    var isAttached = false
        private set

    /** 文字的可视宽度。 */
    var contentWidth = 0
        private set

    /** 滚动通知的视口尺寸（像素），即滚动通知容器自身的尺寸。 */
    var viewportWidth = 1
        private set
    var viewportHeight = 1
        private set

    /** 保活计数：每隔几拍完整重找一次时钟/图标，以覆盖被 SystemUI 换掉的实例。 */
    private var keepAliveTicks = 0

    /** 宿主尺寸监听：旋转/分辨率变化时重排（滚动中旋转会沿用旧宽度，右半截被裁）。 */
    private var hostLayoutOwner: View? = null
    private var hostLayoutListener: View.OnLayoutChangeListener? = null
    private var lastHostWidth = 0
    private var lastHostHeight = 0

    /** 宿主几何变化后的延迟重启；面板展开与收起时必须能取消。 */
    private var hostRestart: Runnable? = null

    /** attach 后的补布局；面板期间跳过，避免和面板动画抢帧。 */
    private val relayoutAction = Runnable {
        if (!isAttached || session.panelBlocked) return@Runnable
        relayout()
    }

    private val overlayKeepAliveAction = Runnable { keepOverlayAlive() }

    /**
     * 把滚动通知插入状态栏容器，定位到状态栏时钟所在位置。
     *
     * 面板展开期间不挂载：此时状态栏本身在动画，挂载与隐藏邻居只会和它抢帧；
     * 收起后不会凭旧状态重现，新通知会经显示会话重新挂载。
     */
    fun attach(parent: ViewGroup) {
        if (ShadePanelState.isExpanded) {
            if (session.hasText) session.suspendForPanel()
            return
        }
        var discoveredClock: View? = clock.find(parent)
        if (discoveredClock !is TextView) {
            // 被测量的 status_bar_contents / start-side 宿主可能是时钟的兄弟节点，
            // 需要遍历整个 SystemUI 装饰树才能拿到时钟真实的纵向位置。
            val root = parent.rootView
            if (root is ViewGroup && root !== parent) {
                discoveredClock = clock.find(root)
            }
        }
        val clockView = discoveredClock as? TextView
        if (clockView != null) {
            clock.adopt(clockView)
        }
        if (host === parent && isAttached) return
        session.detachForReattach()
        host = parent
        geometry.captureClockGeometry()
        installHostLayoutListener(parent)
        // 时钟可能在宿主之外（status_bar_contents 的兄弟节点）：用刚找到的实例绑定，
        // 不在 parent 子树里再找一次。
        if (clockView != null) clock.bind(clockView) else clock.bindWithin(parent)
        // 画在时钟与图标子视图之上，但不参与 ColorOS 容器的测量与子视图顺序规则。
        parent.overlay.add(overlay)
        isAttached = true
        val bounds = geometry.rowBounds(parent)
        ModuleLog.debug("BubbleNotify") {
            "STATUS_TICKER_ATTACH host=" + parent.javaClass.simpleName +
                " h=" + parent.height + " mh=" + parent.measuredHeight +
                " sbh=" + geometry.statusBarHeight() +
                " clockH=" + (clockView?.height ?: -1) +
                " clockTop=" + geometry.clockOffsetInHost(true) +
                " tickerH=" + bounds.height + " top=" + bounds.top +
                " l=" + bounds.left + " r=" + bounds.right
        }
        // 短消息阈值以「文字起点到屏幕正中」为准：尾部右侧留白不算可视宽度，
        // 否则刚好半屏的消息会被误判成超长而滚动。
        contentWidth = bounds.contentWidth(ticker.paddingLeft, ticker.iconSlot())
        ticker.visibility = View.VISIBLE
        applyLayout(bounds)
        overlay.visibility = View.VISIBLE
        if (!session.hasText) overlay.alpha = 0f
        session.showPendingIfAny()
        session.registerExclusivityListener()
        overlay.post(relayoutAction)
        for (delayMs in RELAYOUT_SETTLE_DELAYS_MS) {
            overlay.postDelayed(relayoutAction, delayMs)
        }
        if (session.hasText) {
            // 淡入动画可能在撤下时被取消，alpha 停在 0：重挂后先补满，
            // 否则邻居被藏了起来、滚动通知却画不出来，状态栏就是一片空白。
            ticker.animate().cancel()
            ticker.alpha = 1f
            // 重新挂到新的状态栏宿主后，旧时钟引用可能已经失效：立刻按新树
            // 重新隐藏邻居，不等下一次保活核对；那段时间正是
            // 「时钟和滚动通知叠在一起」的可见窗口。
            peers.hide(parent, verify = true)
            clock.copyClockStyle()
            scheduleKeepAlive()
        }
    }

    /** 安排下一次保活；只在已挂载且有通知显示时进行。 */
    fun scheduleKeepAlive() {
        handler.removeCallbacks(overlayKeepAliveAction)
        if (isAttached && session.hasText) {
            handler.postDelayed(overlayKeepAliveAction, KEEP_ALIVE_INTERVAL_MS)
        }
    }

    /** 新的一条开始显示时把保活计数归零。 */
    fun resetKeepAlive() {
        keepAliveTicks = 0
    }

    private fun keepOverlayAlive() {
        val currentHost = host
        if (!isAttached || !session.hasText || currentHost == null) return
        if (ShadePanelState.isExpanded) {
            // 面板动画期间不碰宿主视图树：结束本轮，收起后也不会复活。
            session.suspendForPanel()
            return
        }
        try {
            // 只在真的掉出宿主 overlay 时补挂：周期性 remove+add 会让整条状态栏
            // 反复重绘，是滚动掉帧的主要来源。
            if (overlay.parent == null) currentHost.overlay.add(overlay)
            if (overlay.parent == null) {
                // 挂不回宿主就画不出来：先把时钟/图标还回去，不能留一条空白状态栏。
                session.clearDisplay(restorePeerViews = true)
                return
            }
            // 滚动中可能有新的通知图标插入、时钟也可能被 SystemUI 换实例。
            // 缓存失效会自动重找；每 4 拍（约 720ms）再做一次完整核对，
            // 既不漏掉换实例，也避免每拍扫树带来的周期性卡顿。
            keepAliveTicks++
            val fullVerify = keepAliveTicks % KEEP_ALIVE_FULL_VERIFY_TICKS == 0
            peers.hide(currentHost, verify = fullVerify)
            // 滚动进行中不做周期性重排；静态显示也只在几何真的变化时重排，
            // 避免每 180ms 一次 measure/layout。
            if (!session.scrollActive) relayoutIfGeometryChanged()
        } catch (ignored: Throwable) {
        }
        scheduleKeepAlive()
    }

    /** 按当前时钟与宿主几何重排滚动通知；返回 false 表示宿主还没量好。 */
    fun applyTickerBounds(): Boolean {
        if (!isAttached) return false
        val currentHost = host ?: return false
        val current = clock.current
        if (current == null || current.parent == null) {
            val found = clock.find(currentHost)
            if (found is TextView) clock.bindWithin(currentHost)
        }
        if (currentHost.measuredWidth <= 0) return false
        geometry.captureClockGeometry()
        val bounds = geometry.rowBounds(currentHost)
        contentWidth = bounds.contentWidth(ticker.paddingLeft, ticker.iconSlot())
        // 几何没变就不 measure/layout：滚动期间只走路位移，
        // 面板动画期间也不会因为无关的保活调用触发重排。
        if (bounds.matches(overlay.left, overlay.top, viewportWidth, viewportHeight)) {
            return true
        }
        ModuleLog.debug("BubbleNotify") {
            "STATUS_TICKER_BOUNDS l=" + bounds.left + " r=" + bounds.right + " w=" + bounds.width +
                " t=" + bounds.top + " h=" + bounds.height + " cw=" + contentWidth +
                " clockTop=" + geometry.clockTop + " clockH=" + geometry.clockHeight +
                " hostW=" + currentHost.width
        }
        applyLayout(bounds)
        return true
    }

    private fun relayout() {
        if (!isAttached) return
        val currentHost = host ?: return
        // 折叠状态下的状态栏层级可能先暴露宿主、后挂上它的时钟子视图：
        // 一旦出现就重新绑定，不必等手动刷新状态栏。
        val current = clock.current
        if (current == null || current.parent == null) {
            val found = clock.find(currentHost)
            if (found is TextView) clock.bindWithin(currentHost)
        }
        if (!applyTickerBounds()) return
        if (session.hasText) {
            peers.hide(currentHost)
            clock.copyClockStyle()
            session.onViewportChanged()
        }
    }

    /**
     * 只在几何真的变化时重排。
     *
     * 保活循环若每 180ms 无条件重排，滚动通知静止不动也会触发一次 measure/layout 与邻居遍历，
     * 和面板、滚动动画争用主线程。
     */
    private fun relayoutIfGeometryChanged() {
        if (!isAttached) return
        val currentHost = host ?: return
        if (currentHost.measuredWidth <= 0) return
        geometry.captureClockGeometry()
        val bounds = geometry.rowBounds(currentHost)
        if (bounds.matches(overlay.left, overlay.top, viewportWidth, viewportHeight)) return
        relayout()
    }

    /**
     * 滚动通知被宿主重新摆放后同步可视宽度；返回 true 表示可视宽度变了。
     *
     * 宿主 ViewGroupOverlay 的布局坐标可能不同于按时钟计算的位置：这里只同步可视宽度，
     * 位置由 [applyLayout] 负责。不在布局回调里再调用 layout() 或修改 LayoutParams，
     * 以免触发宿主重排到 (0,0)。
     */
    fun syncContentWidth(laidOutWidth: Int): Boolean {
        val newContentWidth =
            StatusScrollTextLayout.contentWidth(laidOutWidth, ticker.paddingLeft, ticker.iconSlot())
        if (newContentWidth == contentWidth) return false
        contentWidth = newContentWidth
        return true
    }

    /** 统一测量与布局：记录视口尺寸，再按精确尺寸摆放。 */
    private fun applyLayout(bounds: StatusScrollRowBounds) {
        viewportWidth = Math.max(1, bounds.width)
        viewportHeight = Math.max(1, bounds.height)
        overlay.measure(
            View.MeasureSpec.makeMeasureSpec(viewportWidth, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(viewportHeight, View.MeasureSpec.EXACTLY),
        )
        overlay.layout(
            bounds.left,
            bounds.top,
            bounds.left + viewportWidth,
            bounds.top + viewportHeight,
        )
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
                val minWidthChange =
                    overlay.resources.statusScrollDp(StatusScrollGeometry.HOST_WIDTH_CHANGE_DP)
                val minHeightChange =
                    overlay.resources.statusScrollDp(StatusScrollGeometry.HOST_HEIGHT_CHANGE_DP)
                val changed =
                    StatusScrollGeometry.hostGeometryChanged(
                        width = w,
                        height = h,
                        lastWidth = lastHostWidth,
                        lastHeight = lastHostHeight,
                        minWidthChange = minWidthChange,
                        minHeightChange = minHeightChange,
                    )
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
     * 宿主宽高变了（旋转/分辨率）：滚动通知还按旧方向的宽度画，右侧会被屏幕边缘裁掉。
     * 时钟此刻处于隐藏状态、量不到新位置，所以先收起、等宿主完成布局，再按新几何重开这一条。
     */
    private fun onHostGeometryChanged() {
        if (!session.hasText) return
        if (ShadePanelState.isExpanded) {
            // 面板展开时宿主经常跟着重建：这时重启滚动只会和面板动画抢帧，
            // 而且收起后会出现「按旧方向绘制的滚动通知压在时钟上」。
            session.suspendForPanel()
            return
        }
        val content = session.currentContent()
        val callback = session.takeFinishedAction()
        cancelPendingRestart()
        session.clearDisplay(restorePeerViews = true)
        session.restoreFinishedAction(callback)
        val restart = Runnable {
            hostRestart = null
            if (!session.hasText && !ShadePanelState.isExpanded) {
                runCatching { session.show(content, session.dwellSeconds) }
            }
        }
        hostRestart = restart
        handler.postDelayed(restart, HOST_RELAYOUT_RESTART_MS)
    }

    /** 取消宿主几何变化后的延迟重启。 */
    fun cancelPendingRestart() {
        val restart = hostRestart ?: return
        hostRestart = null
        handler.removeCallbacks(restart)
    }

    /** 停止保活：收起当前显示时调用。 */
    fun releaseKeepAlive() {
        handler.removeCallbacks(overlayKeepAliveAction)
    }

    /** 停止保活并撤下宿主尺寸监听与延迟重启；滚动通知仍留在宿主上。 */
    fun releaseHostListeners() {
        handler.removeCallbacks(overlayKeepAliveAction)
        cancelPendingRestart()
        removeHostLayoutListener()
    }

    /** 把滚动通知从宿主的 overlay 中移除。 */
    fun removeFromHost() {
        val currentHost = host
        if (currentHost != null && isAttached) {
            try {
                currentHost.overlay.remove(overlay)
            } catch (ignored: Throwable) {
            }
        }
        isAttached = false
    }
}

/** dp 换算为像素；滚动通知的各协作类共用同一套密度换算。 */
internal fun Resources.statusScrollDp(value: Float): Int =
    Math.round(value * displayMetrics.density)

/** 滚动通知在宿主内的位置与尺寸（宿主坐标）。 */
internal data class StatusScrollRowBounds(
    val left: Int,
    val top: Int,
    val right: Int,
    val width: Int,
    val height: Int,
) {
    /** 与滚动通知当前摆放的位置和尺寸完全一致。 */
    fun matches(currentLeft: Int, currentTop: Int, currentWidth: Int, currentHeight: Int): Boolean =
        left == currentLeft && top == currentTop && width == currentWidth &&
            height == currentHeight

    /** 文字的可视宽度：扣掉滚动通知视图的左内边距与图标槽。 */
    fun contentWidth(paddingLeft: Int, iconSlot: Int): Int =
        StatusScrollTextLayout.contentWidth(width, paddingLeft, iconSlot)
}

/** 滚动通知文字段在屏幕上的位置。 */
internal data class StatusScrollTextRect(
    val screenLeft: Int,
    val screenTop: Int,
    val height: Int,
    /** 文字起点相对滚动通知左沿的偏移（含滚动通知视图的左内边距与图标槽）。 */
    val textStartOffset: Int,
)

/**
 * 滚动通知这一行的几何：按时钟在宿主内的位置换算滚动通知的高度、纵向落点与右界。
 *
 * 滚动通知要和时钟同高同中心，而不是和宿主容器中心对齐。显示滚动通知时时钟会被藏起来，
 * 因此时钟的纵向几何必须在隐藏邻居之前采样并记住。
 *
 * @param host 滚动通知所在的宿主容器。
 * @param clock 当前采信的状态栏时钟。
 */
internal class StatusScrollHostGeometry(
    private val resources: Resources,
    private val host: () -> ViewGroup?,
    private val clock: () -> TextView?,
) {
    /** 时钟最后一次可见时的纵向位置（宿主坐标）；尚未采到时为 -1。 */
    private var clockTopPx = -1
    private var clockHeightPx = 0

    /** 已采到的时钟纵向位置（宿主坐标）；尚未采到时为 -1。 */
    val clockTop: Int get() = clockTopPx

    /** 已采到的时钟高度；尚未采到时为 0。 */
    val clockHeight: Int get() = clockHeightPx

    /**
     * 记住时钟的纵向位置与高度；必须在隐藏邻居之前调用。
     *
     * 只采信完全可见的时钟：隐藏期间的位移与透明度不代表静止位置，按它们算出的落点会偏。
     */
    fun captureClockGeometry() {
        val clockView = clock() ?: return
        val capturable =
            StatusScrollGeometry.isClockCapturable(
                visible = clockView.visibility == View.VISIBLE,
                translationY = clockView.translationY,
                alpha = clockView.alpha,
                height = clockView.height,
            )
        if (!capturable) return
        clockTopPx = clockOffsetInHost(vertical = true)
        clockHeightPx = clockView.height
    }

    /** 时钟相对宿主的偏移（最小为 0）；[vertical] 为 true 时取纵向。 */
    fun clockOffsetInHost(vertical: Boolean): Int {
        val clockView = clock() ?: return 0
        val currentHost = host() ?: return 0
        try {
            val clockLocation = IntArray(2)
            val parentLocation = IntArray(2)
            clockView.getLocationInWindow(clockLocation)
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
            return if (vertical) clockView.top else clockView.left
        }
    }

    /** 滚动通知这一行的高度。 */
    fun rowHeight(): Int {
        val minRow = resources.statusScrollDp(StatusScrollGeometry.MIN_ROW_HEIGHT_DP)
        // 优先用时钟高度：滚动通知要和时钟同高同中心，而不是和宿主容器中心对齐。
        if (clockHeightPx > 0) {
            return StatusScrollGeometry.rowHeightForClock(
                clockHeight = clockHeightPx,
                statusBarHeight = statusBarHeight(),
                minRow = minRow,
            )
        }
        val currentHost = host()
        var hostHeight = currentHost?.height ?: 0
        if (hostHeight <= 0 && currentHost != null) hostHeight = currentHost.measuredHeight
        val clockViewHeight = clock()?.height ?: 0
        return StatusScrollGeometry.rowHeightForHost(
            hostHeight = hostHeight,
            clockViewHeight = clockViewHeight,
            statusBarHeight = statusBarHeight(),
            minRow = minRow,
        )
    }

    /** 滚动通知这一行的纵向落点。 */
    fun centeredTop(height: Int): Int {
        // 与时钟中心对齐：top + height/2 == clockTop + clockHeight/2。
        if (clockTopPx >= 0 && clockHeightPx > 0) {
            val aligned = clockTopPx + (clockHeightPx - height) / 2
            if (aligned >= 0) return aligned
        }
        val currentHost = host()
        var hostHeight = currentHost?.height ?: 0
        if (hostHeight <= 0 && currentHost != null) hostHeight = currentHost.measuredHeight
        return StatusScrollGeometry.centeredTop(
            height = height,
            clockTop = clockTopPx,
            clockHeight = clockHeightPx,
            hostHeight = hostHeight,
            centerBias = resources.statusScrollDp(HOST_CENTER_BIAS_DP),
        )
    }

    /** 右界固定为屏幕顶部中点，再换算到完整状态栏宿主坐标。 */
    fun rightBoundary(parent: ViewGroup): Int {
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

    /** 按当前时钟与宿主几何算出滚动通知的位置与尺寸。 */
    fun rowBounds(parent: ViewGroup): StatusScrollRowBounds {
        val left = clockOffsetInHost(vertical = false)
        val height = rowHeight()
        val top = centeredTop(height)
        val right = rightBoundary(parent)
        return StatusScrollRowBounds(left, top, right, Math.max(1, right - left), height)
    }

    /** 状态栏高度（像素）；系统没有给出该尺寸资源时按 24dp 计。 */
    fun statusBarHeight(): Int {
        val id = resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id == 0) {
            resources.statusScrollDp(FALLBACK_STATUS_BAR_HEIGHT_DP)
        } else {
            resources.getDimensionPixelSize(id)
        }
    }

    /**
     * 流体云（胶囊/实时活动）当前是否真的盖住短消息文字区域。
     *
     * 只看同一条状态栏窗口里的真实可见胶囊，并且只和短消息静态文字实际绘制区域
     * （左对齐的图标/文字段）比较：滚动通知视口右半延伸到屏幕中点的空白区不算，
     * 所以胶囊在视口右侧但没碰到文字时，短消息仍保持按长度自适应、不滚动。
     *
     * @param attached 滚动通知是否已挂到宿主上。
     * @param exclude 流体云检测要跳过的视图（滚动通知自身）。
     * @param textWidth 短消息文字的绘制宽度；只在确实存在流体云时读取。
     * @param textRect 文字段的屏幕位置；只在确实存在流体云且文字有宽度时读取。
     */
    fun fluidCloudCoversShortText(
        parent: ViewGroup,
        attached: Boolean,
        exclude: View,
        textWidth: () -> Float,
        textRect: () -> StatusScrollTextRect,
    ): Boolean {
        if (!attached) return false
        val cloud =
            runCatching {
                FluidCloudDetector.find(
                    resources,
                    exclude = exclude,
                    windowRoot = parent.rootView,
                )
            }.getOrNull() ?: return false
        val width = textWidth()
        if (width <= 0f) return false
        val rect = textRect()
        val covered =
            StatusTickerBounds.coversShortText(
                tickerScreenLeft = rect.screenLeft,
                tickerScreenTop = rect.screenTop,
                tickerScreenHeight = rect.height,
                textStartOffset = rect.textStartOffset,
                textWidth = width,
                cloudLeft = cloud.left,
                cloudTop = cloud.top,
                cloudRight = cloud.right,
                cloudBottom = cloud.bottom,
            )
        if (covered) {
            val textLeft = rect.screenLeft + rect.textStartOffset
            ModuleLog.debug("BubbleNotify") {
                "STATUS_TICKER_FLUID_CLOUD_OVERLAP textL=" + textLeft +
                    " textR=" + (textLeft + ceil(width.toDouble()).toInt()) +
                    " top=" + rect.screenTop +
                    " bottom=" + (rect.screenTop + rect.height) +
                    " cloud=" + cloud.left + "," + cloud.top + "," +
                    cloud.right + "," + cloud.bottom
            }
        }
        return covered
    }

    private companion object {
        /** 在宿主内居中时相对正中的下移量（dp），也是宿主完成布局前的落点。 */
        const val HOST_CENTER_BIAS_DP = 4f

        const val FALLBACK_STATUS_BAR_HEIGHT_DP = 24f
    }
}

/**
 * 滚动通知静态显示时文字的位图切片缓存。
 *
 * 不滚动的短通知每帧只对可见的一两片做 drawBitmap，不逐帧走字形排版。
 * 位图用到才生成：整条文本一次铺满二十多张位图会在主线程上造成一次可见停顿。
 * 文本、字号、颜色、高度、字体任一变化都会使缓存失效，旧位图随之回收。
 */
internal class StatusScrollTextTiles {
    private var tiles: Array<Bitmap?> = emptyArray()
    private var rasterSource: String = ""
    private var rasterTextSize = -1f
    private var rasterColor = 0
    private var rasterHeight = -1
    private var rasterTypeface: Typeface? = null

    /** 切片槽位的数量。 */
    val count: Int get() = tiles.size

    /** 第 [index] 片已经生成的位图；尚未生成或下标越界时为 null。 */
    fun tileAt(index: Int): Bitmap? = tiles.getOrNull(index)

    /**
     * 准备切片槽位（不分配位图）；返回 false 表示这一帧不走切片。
     *
     * 懒测量的长通知只画可视段，不走切片：整条预渲染要在首帧一次铺二十多张位图，
     * 正是起滚瞬间卡顿的来源。
     */
    fun prepare(
        lazyWidths: Boolean,
        text: String,
        paint: TextPaint,
        height: Int,
        textWidth: Float,
    ): Boolean {
        if (lazyWidths) {
            if (tiles.isNotEmpty()) recycle()
            return false
        }
        val valid =
            tiles.isNotEmpty() && rasterSource == text &&
                rasterTextSize == paint.textSize && rasterColor == paint.color &&
                rasterHeight == height && rasterTypeface === paint.typeface
        if (valid) return true
        recycle()
        if (text.isEmpty() || height <= 0 || textWidth <= 0f) return false
        val count = TextRasterTiles.tileCount(textWidth)
        if (count <= 0) return false
        tiles = arrayOfNulls(count)
        rasterSource = text
        rasterTextSize = paint.textSize
        rasterColor = paint.color
        rasterHeight = height
        rasterTypeface = paint.typeface
        return true
    }

    /**
     * 取第 [index] 片：用到才生成，之后复用。
     *
     * 位图分配失败时返回 null，滚动通知据此退回逐帧绘制文字，保证文字不消失。
     */
    fun obtain(index: Int, text: String, textWidth: Float, height: Int, paint: TextPaint): Bitmap? {
        tiles.getOrNull(index)?.let { return it }
        if (index < 0 || index >= tiles.size) return null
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
            StatusScrollTextLayout.baselineY(height, metrics.ascent, metrics.descent),
            rasterPaint,
        )
        tiles[index] = bmp
        ModuleLog.debug("BubbleNotify") {
            "STATUS_TICKER_RASTER_TILE_" + index +
                "_" + (SystemClock.uptimeMillis() - started) + "ms"
        }
        return bmp
    }

    private fun recycle() {
        for (tile in tiles) tile?.let { runCatching { it.recycle() } }
        tiles = emptyArray()
    }
}
