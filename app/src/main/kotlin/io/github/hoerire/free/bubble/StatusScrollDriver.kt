package io.github.hoerire.free.bubble

import android.os.Handler
import android.os.SystemClock
import android.view.Choreographer
import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.logic.StatusScrollDisplay
import io.github.hoerire.free.logic.StatusScrollFrameStats
import io.github.hoerire.free.logic.StatusScrollMotion
import io.github.hoerire.free.log.ModuleLog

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
