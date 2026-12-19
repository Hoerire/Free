package io.github.hoerire.free.bubble

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.service.notification.StatusBarNotification
import android.view.Gravity
import android.view.View
import android.view.ViewTreeObserver
import android.widget.LinearLayout
import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.config.StatusTickerIconMode
import io.github.hoerire.free.logic.StatusScrollDisplay
import io.github.hoerire.free.logic.StatusScrollDwell
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.runtime.ShadePanelState

/** 滚动条的淡入时长（毫秒）；起滚延迟以它为准，淡入结束才起滚。 */
private const val TICKER_FADE_IN_MS = 170L

/** 面板收起回调丢失时的兜底复查间隔（毫秒）。 */
private const val PANEL_RESTORE_CHECK_INTERVAL_MS = 1_000L

/** 容器右端内边距（dp）：超出的文字由它裁剪，不画到摄像头挖孔与系统图标上。 */
private const val CONTAINER_END_PADDING_DP = 5f
private const val TICKER_START_PADDING_DP = 2f
private const val TICKER_END_PADDING_DP = 4f

/**
 * 融入状态栏的滚动通知组件。
 *
 * 不创建独立浮层，而是直接以子视图插入状态栏通知区，并替换时钟位置：
 * 使用状态栏时钟本身的字体与颜色，并随时钟随状态栏着色联动变化。
 *
 * 本类是滚动条的容器与显示会话：接收显示、收起、面板暂停与结束回调，
 * 维护「时钟可见 ⇔ 滚动条不可见」，并把通知内容交给各协作类：
 * - 绘制与文本测量：[StatusScrollTickerView]；
 * - 位移推进、轮数与文本宽度：[StatusScrollDriver]；
 * - 宿主挂载、重排、保活，以及时钟、邻居与行几何：[StatusScrollHostAnchor]；
 * - 图标位图：[StatusScrollIconSlot]。
 *
 * 显示条件、停留时长、几何与前景色的判断在 logic/ 的 StatusScroll* 中；
 * 各协作类经 lambda 按需读取这里的显示状态。
 */
internal class StatusScrollOverlay(context: Context) : LinearLayout(context) {
    private val handler = Handler(Looper.getMainLooper())
    private val ticker: StatusScrollTickerView =
        StatusScrollTickerView(
            context = context,
            isPanelBlocked = { panelBlocked },
            isScrollActive = { driver.isActive },
        )
    private var hasText = false

    /**
     * 面板（通知中心/控制中心）展开期间为 true。
     *
     * 收到比例回调时同步置位：即使清理还没跑到，面板动画的第一帧也不再画滚动条。
     */
    @Volatile
    private var panelSuspended = false

    /** 面板展开或滚动被暂停期间为 true：不绘制、不起帧、不重排。 */
    private val panelBlocked: Boolean
        get() = StatusScrollDisplay.isPanelBlocked(panelSuspended, ShadePanelState.isExpanded)

    private val icons: StatusScrollIconSlot =
        StatusScrollIconSlot(
            context = context,
            foreground = { clock.foreground() },
            clockColor = { clock.current?.currentTextColor ?: 0 },
            nightMode = { clock.isNightMode() },
            onBitmap = { ticker.icon = it },
        )

    private val driver: StatusScrollDriver =
        StatusScrollDriver(
            handler = handler,
            ticker = ticker,
            hasText = { hasText },
            textEmpty = { fullText.isEmpty() },
            panelBlocked = { panelBlocked },
            textNeedsScroll = { shouldTickerScroll() },
            contentWidth = { anchor.contentWidth },
            viewportWidth = { anchor.viewportWidth },
            onShortDwell = { scheduleShortDwell() },
            onAllRoundsFinished = { removeImmediately(force = true) },
        )

    /** 向宿主挂载器提供的显示会话；通知内容与面板暂停状态只由本容器读写。 */
    private val session: StatusScrollSession = object : StatusScrollSession {
        override val hasText: Boolean get() = this@StatusScrollOverlay.hasText

        override val panelBlocked: Boolean get() = this@StatusScrollOverlay.panelBlocked

        override val scrollActive: Boolean get() = driver.isActive

        override val dwellSeconds: Int get() = (dwellMillis / 1000L).toInt()

        override fun currentContent(): StatusScrollContent =
            StatusScrollContent(
                text = fullText,
                icon = icons.source(),
                rounds = driver.rounds,
                speedPxPerSecond = driver.pxPerSecond.toInt(),
            )

        override fun showPendingIfAny() {
            val pending = pendingShow ?: return
            pendingShow = null
            this@StatusScrollOverlay.show(
                pending.text,
                pending.icon.drawable,
                iconMode = pending.icon.mode,
                pkg = pending.icon.pkg,
                dwellSeconds = (dwellMillis / 1000L).toInt(),
                notification = pending.icon.notification,
            )
        }

        override fun show(content: StatusScrollContent, dwellSeconds: Int) {
            this@StatusScrollOverlay.show(
                content.text,
                content.icon.drawable,
                content.rounds,
                content.speedPxPerSecond,
                content.icon.mode,
                content.icon.pkg,
                dwellSeconds,
                content.icon.notification,
            )
        }

        override fun suspendForPanel() = this@StatusScrollOverlay.suspendForPanel()

        override fun clearDisplay(restorePeerViews: Boolean) =
            this@StatusScrollOverlay.clearDisplay(restorePeerViews)

        override fun takeFinishedAction(): (() -> Unit)? {
            val callback = finishedAction
            finishedAction = null
            return callback
        }

        override fun restoreFinishedAction(action: (() -> Unit)?) {
            finishedAction = action
        }

        override fun detachForReattach() = detachOverlay()

        override fun onViewportChanged() {
            driver.remeasure()
            driver.startOrContinueScroll()
        }

        override fun registerExclusivityListener() =
            this@StatusScrollOverlay.registerExclusivityListener()
    }

    private val anchor: StatusScrollHostAnchor =
        StatusScrollHostAnchor(
            handler = handler,
            overlay = this,
            ticker = ticker,
            session = session,
            isStyleSyncNeeded = { hasText && !panelBlocked },
            onIconRefresh = { icons.refreshTinted() },
            onStyleApplied = { onClockStyleApplied() },
        )

    /** 滚动条这一行的几何换算。 */
    private val geometry: StatusScrollHostGeometry get() = anchor.geometry

    /** 状态栏时钟的定位与样式跟随。 */
    private val clock: StatusScrollClockTracker get() = anchor.clock

    /** 状态栏邻居的隐藏与恢复。 */
    private val peers: StatusScrollPeerHider get() = anchor.peers

    /** 宿主还没定位时排队的那一条：只保存文案与图标来源，挂载后以默认轮数与速度显示。 */
    private var pendingShow: PendingShow? = null

    /** 短消息停留时长（毫秒）：长通知滚完即收，不看这个值。 */
    private var dwellMillis = StatusScrollDwell.DEFAULT_MS

    private var fullText = ""
    private var shownAt = 0L
    private var finishedAction: (() -> Unit)? = null
    private var exclusivityRegistered = false

    private val removeAction = Runnable { removeImmediately() }

    /** 淡入结束后再起滚；面板暂停与清理时要能取消（见 [scheduleScrollStart]）。 */
    private val scrollStartAction = Runnable {
        driver.startOrContinueScroll()
        if (StatusScrollDisplay.needsShortDwellAfterStart(driver.isActive, hasText)) {
            // 起滚前判过「要滚」，到这里又滚不了（可视宽度在淡入期间变了）：
            // 补上短通知的停留与移除，否则这一条会一直驻留状态栏。
            handler.removeCallbacks(removeAction)
            handler.postDelayed(removeAction, dwellMillis)
        }
    }

    private val panelCleanupAction = Runnable {
        if (ShadePanelState.isExpanded) suspendForPanel()
    }

    /**
     * 每一帧状态栏绘制前复核一次「时钟可见 ⇔ 滚动条不可见」，规则见
     * [StatusScrollPeerHider.enforceBeforeDraw]。面板一展开，先把滚动条置为不画，
     * 再在主线程空闲时做完整清理。
     */
    private val exclusivityListener = ViewTreeObserver.OnPreDrawListener {
        peers.enforceBeforeDraw(
            showing = hasText,
            panelSuspended = panelSuspended,
            panelExpanded = ShadePanelState.isExpanded,
            host = { anchor.host },
            onPanelExpanding = {
                setPanelSuspended(true)
                handler.removeCallbacks(panelCleanupAction)
                handler.post(panelCleanupAction)
            },
        )
        true
    }

    /** 面板收起回调丢失时的兜底：不能让时钟永远停在被隐藏的状态。 */
    private val panelRestoreCheck: Runnable = Runnable {
        if (!panelSuspended) return@Runnable
        if (ShadePanelState.isExpanded) {
            handler.postDelayed(panelRestoreCheck, PANEL_RESTORE_CHECK_INTERVAL_MS)
        } else {
            resumeAfterPanel()
        }
    }

    private val metricsAction = Runnable {
        if (panelBlocked) return@Runnable
        driver.remeasure()
        driver.startOrContinueScroll()
    }

    init {
        orientation = LinearLayout.HORIZONTAL
        setGravity(Gravity.CENTER_VERTICAL)
        val pad = resources.statusScrollDp(CONTAINER_END_PADDING_DP)
        // 起点对齐时钟左沿：左侧不留内边距，文字只靠 ticker 自己的 2dp 留白。
        setPadding(0, 0, pad, 0)
        setClipToPadding(true)
        // 横向滚动靠位移把整条文字移出容器，超出的部分由本容器的
        // 内边距裁剪挡住，避免画到摄像头挖孔与系统图标上。
        setClipChildren(true)
        setBackgroundColor(Color.TRANSPARENT)
        visibility = View.VISIBLE
        alpha = 0f

        ticker.paint.textSize = clock.defaultTextSize()
        ticker.paint.color = Color.WHITE
        ticker.setPadding(
            resources.statusScrollDp(TICKER_START_PADDING_DP),
            0,
            resources.statusScrollDp(TICKER_END_PADDING_DP),
            0,
        )
        addView(
            ticker,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT,
            ),
        )
    }

    /** 把组件插入状态栏容器，定位到状态栏时钟所在位置。 */
    fun attachTo(parent: android.view.ViewGroup) {
        anchor.attach(parent)
    }

    /**
     * 宿主重排（打字、旋屏、SystemUI 重建、挖孔避让变化）后同步可视宽度。
     *
     * 保活循环在滚动期间不做周期性重排（否则逐帧位移会出现顿挫），
     * 几何变化由此处补算，滚动进度不丢失。
     */
    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        if (!anchor.syncContentWidth(r - l)) return
        if (!hasText) return
        handler.removeCallbacks(metricsAction)
        post(metricsAction)
    }

    /**
     * 图标样式切换（跟随系统 ⇄ 单色）：立刻按新样式重出当前图标，排队项同步换样式。
     * 颜色/字体没变时 preDraw 不会触发重绘，所以这里必须主动重算一次位图。
     */
    fun updateIconMode(mode: StatusTickerIconMode) {
        pendingShow = pendingShow?.let { it.copy(icon = it.icon.copy(mode = mode)) }
        icons.updateMode(mode, hasText)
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
        // 面板展开时绝不启动：通知可能在面板里刚被阅读过，收起后不应依据旧状态重新出现。
        if (ShadePanelState.isExpanded) {
            ModuleLog.debug("BubbleNotify") { "STATUS_TICKER_SUPPRESSED_PANEL" }
            return
        }
        anchor.cancelPendingRestart()
        panelSuspended = false
        anchor.resetKeepAlive()
        val currentHost = anchor.host
        if (currentHost == null) {
            val source = StatusScrollIconSlot.Source(icon, iconMode, pkg, notification)
            pendingShow = PendingShow(text, source)
            return
        }
        if (!anchor.isAttached) anchor.attach(currentHost)
        // 面板恰好在这一帧展开时，挂载会拒绝；此时不继续布置。
        if (!anchor.isAttached) return
        handler.removeCallbacks(panelRestoreCheck)
        // 左侧图标（不滚）先换好，后面的可视宽度计算要把它的槽位扣掉。
        icons.bind(icon, iconMode, pkg, notification)
        dwellMillis = StatusScrollDwell.shortDwellMillis(dwellSeconds)
        // 分辨率/密度/宿主尺寸可能在两条滚动之间变过：每次显示都按当前几何重排一次，
        // 不能沿用上一条留下的位置与高度（改分辨率后时钟位置和状态栏高度都会变）。
        anchor.applyTickerBounds()
        visibility = View.VISIBLE
        animate().cancel()
        alpha = 1f
        shownAt = SystemClock.uptimeMillis()
        driver.begin(rounds, speedPxPerSecond)
        geometry.captureClockGeometry()
        peers.hide(currentHost, verify = true)
        clock.copyClockStyle()
        fullText = text
        driver.stop()
        ticker.text = text
        hasText = true
        driver.remeasure()
        // 一进场就铺满可见：位移从 0 开始，不做「从右缘滑入」，
        // 否则开头那段会留一大片空白。
        ticker.offsetX = 0f
        driver.resetOffset()
        ticker.alpha = 0f
        ticker.animate().alpha(1f).setDuration(TICKER_FADE_IN_MS).start()
        handler.removeCallbacks(removeAction)
        // 起滚等淡入结束：挂载、隐藏邻居、首帧按需测量都落在这 170ms 里。
        val longText = driver.widerThanViewport()
        val fluidCovered = !longText && fluidCoveredByCloud()
        val contentWidth = anchor.contentWidth.toFloat()
        if (HorizontalTickerMotion.shouldScroll(driver.measuredTextWidth, contentWidth, fluidCovered)) {
            if (fluidCovered) {
                ModuleLog.debug("BubbleNotify") {
                    "STATUS_TICKER_FLUID_CLOUD_FORCE_SCROLL textW=" + driver.measuredTextWidth.toInt() +
                        " contentW=" + contentWidth
                }
            }
            scheduleScrollStart()
        } else {
            // 短通知没有滚动结束回调，需要单独安排可见时长和移除。
            scheduleShortDwell()
        }
        anchor.scheduleKeepAlive()
    }

    fun setFinishedAction(action: (() -> Unit)?) {
        finishedAction = action
    }

    fun isShowing(): Boolean {
        return hasText
    }

    /** 排队的下一条已经到达：当前这一轮滚完就收场。 */
    fun finishCurrentRoundSoon() {
        if (!hasText) return
        driver.finishCurrentRoundSoon()
    }

    fun removeImmediately(force: Boolean = false) {
        val elapsed = SystemClock.uptimeMillis() - shownAt
        val defer =
            StatusScrollDwell.shouldDeferRemoval(
                force = force,
                hasText = hasText,
                elapsedMs = elapsed,
                screenInteractive = { isScreenInteractive() },
            )
        if (defer) {
            // 推迟滚动条首帧遇到 SystemUI/状态栏重建而误走的公共清理；
            // 真正息屏时的清理仍会执行，因为那时显示已经不可交互。
            handler.removeCallbacks(removeAction)
            handler.postDelayed(removeAction, StatusScrollDwell.deferredDelayMs(elapsed))
            anchor.scheduleKeepAlive()
            ModuleLog.debug("BubbleNotify") { "状态滚动提前移除已推迟" }
            return
        }
        anchor.cancelPendingRestart()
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
        anchor.cancelPendingRestart()
        clearDisplay(restorePeerViews = false)
        // 收起回调若因为 SystemUI 重建/监听丢失没到，至少不让时钟永远被藏着。
        handler.removeCallbacks(panelRestoreCheck)
        handler.postDelayed(panelRestoreCheck, PANEL_RESTORE_CHECK_INTERVAL_MS)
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
        anchor.cancelPendingRestart()
        clearDisplay(restorePeerViews = true)
    }

    private fun clearDisplay(restorePeerViews: Boolean) {
        handler.removeCallbacks(removeAction)
        handler.removeCallbacks(scrollStartAction)
        anchor.releaseKeepAlive()
        handler.removeCallbacks(panelRestoreCheck)
        hasText = false
        driver.resetCompletedRounds()
        // 先把滚动条藏掉，再恢复时钟：任何一帧都不能出现两者同时可见。
        animate().cancel()
        ticker.animate().cancel()
        alpha = 0f
        ticker.alpha = 0f
        driver.stop()
        ticker.offsetX = 0f
        ticker.text = ""
        ticker.icon = null
        icons.clear()
        fullText = ""
        driver.resetOffset()
        shownAt = 0L
        if (restorePeerViews) peers.restore()
    }

    /** 换到新的宿主之前撤下旧的挂载关系；被隐藏的邻居一并恢复。 */
    private fun detachOverlay() {
        handler.removeCallbacks(panelRestoreCheck)
        anchor.releaseHostListeners()
        unregisterExclusivityListener()
        clock.unregisterStyleListener()
        peers.restore()
        anchor.removeFromHost()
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

    /** 等淡入动画结束再起滚；延迟见 [StatusScrollDwell.SCROLL_START_DELAY_MS]。 */
    private fun scheduleScrollStart() {
        handler.removeCallbacks(scrollStartAction)
        handler.postDelayed(scrollStartAction, StatusScrollDwell.SCROLL_START_DELAY_MS)
    }

    /** 短文本不滚动时只停留 [dwellMillis] 就收起。 */
    private fun scheduleShortDwell() {
        handler.removeCallbacks(removeAction)
        handler.postDelayed(removeAction, dwellMillis)
    }

    /** 文本超出可视宽度，或被流体云胶囊盖住时滚动；否则保持左对齐静态显示。 */
    private fun shouldTickerScroll(): Boolean =
        driver.widerThanViewport() ||
            HorizontalTickerMotion.shouldScroll(
                driver.measuredTextWidth,
                anchor.contentWidth.toFloat(),
                fluidCoveredByCloud(),
            )

    /**
     * 流体云是否盖住短消息文字，判定见 [StatusScrollHostGeometry.fluidCloudCoversShortText]。
     * 只在起滚判定/重排时调用，不在逐帧路径里做 WindowManagerGlobal 扫描。
     */
    private fun fluidCoveredByCloud(): Boolean {
        val currentHost = anchor.host ?: return false
        return geometry.fluidCloudCoversShortText(
            parent = currentHost,
            attached = anchor.isAttached,
            exclude = this,
            textWidth = { ticker.textWidth },
            textRect = {
                val hostLocation = IntArray(2)
                currentHost.getLocationOnScreen(hostLocation)
                StatusScrollTextRect(
                    screenLeft = hostLocation[0] + left,
                    screenTop = hostLocation[1] + top,
                    height = anchor.viewportHeight,
                    textStartOffset = ticker.paddingLeft + ticker.iconSlot(),
                )
            },
        )
    }

    /**
     * 时钟样式变化并已写入画笔之后：字号/字体变了，文本宽度要重新量；
     * 滚动上限也要跟着重算，否则按旧字号量出来的宽度偏小，尾巴会被提前截断。
     */
    private fun onClockStyleApplied() {
        ticker.refreshWidth()
        driver.remeasure()
    }

    /** 宿主还没定位时排队的通知：文案与图标来源。 */
    private data class PendingShow(
        val text: String,
        val icon: StatusScrollIconSlot.Source,
    )
}
