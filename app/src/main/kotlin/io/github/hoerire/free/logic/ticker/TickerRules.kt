package io.github.hoerire.free.logic.ticker

import io.github.hoerire.free.config.ModulePreferences
import kotlin.math.abs

// 滚动通知：准入、交接、面板规则、轮次保护、扫描策略与面板展开状态。


/**
 * 滚动通知的准入判定：一条通知到达后是否进入滚动、是否需要去重、正在显示另一条时是丢弃还是挤下当前这一轮。
 *
 * 只接收布尔值、字符串与按需求值的 lambda。通知字段的读取留在 bubble/ 侧并包在 lambda 里，
 * 前面的判定不通过时，后面的读取不会发生。
 */
internal object TickerAdmission {

    /** `Notification.FLAG_NO_CLEAR` 的取值；logic/ 不依赖 android.*，因此按框架常量的值声明。 */
    const val FLAG_NO_CLEAR = 0x00000020

    /** `Notification.FLAG_FOREGROUND_SERVICE` 的取值，来源同 [FLAG_NO_CLEAR]。 */
    const val FLAG_FOREGROUND_SERVICE = 0x00000040

    /**
     * 常驻通知判定：ONGOING、NO_CLEAR（ColorOS 的「不可清除」）、前台服务标志，三者任一成立。
     *
     * 只识别 ONGOING 会漏掉前台服务通知；这类通知同样持续刷新进度，滚动通知会滚完一轮又一轮。
     * [flags] 按需求值：ONGOING 已经成立时不再读取通知对象。
     */
    fun isPersistent(isOngoing: Boolean, flags: () -> Int): Boolean {
        if (isOngoing) return true
        return (flags() and (FLAG_NO_CLEAR or FLAG_FOREGROUND_SERVICE)) != 0
    }

    /** 入场筛查的结论；除 [Accepted] 外，每一项都表示这条通知不滚动。 */
    sealed class Verdict<out I> {
        /** 滚动通知没有开启：不读取其后的任何一项。 */
        object Inactive : Verdict<Nothing>()

        /** 通知中心 / 控制中心正在展开：通知就在用户眼前，收起后也不依据旧状态再发起滚动。 */
        object PanelExpanded : Verdict<Nothing>()

        /** 通知取不到包名，无法确定来源应用。 */
        object NoPackage : Verdict<Nothing>()

        /** 应用在滚动通知的过滤列表里；[whitelistKey] 是诊断码使用的键。 */
        data class Excluded(val whitelistKey: String) : Verdict<Nothing>()

        /** 内容卡正在展示同一应用、同一用户的通知，滚动通知让位。 */
        object PreviewBlocked : Verdict<Nothing>()

        /** 标题与正文整理后为空，没有可滚动的内容。 */
        object BlankText : Verdict<Nothing>()

        /** 可以进入滚动；[identity] 是通知身份，[text] 是整理后的一行文案。 */
        data class Accepted<out I>(val identity: I, val text: String) : Verdict<I>()
    }

    /**
     * 按固定顺序筛查刚到达的通知。
     *
     * 顺序决定哪些读取会发生：过滤列表的判定排在文案整理之前，被过滤的通知不整理文字；
     * 与内容卡互斥的判定排在两者之间。
     *
     * @param scrollActive 滚动通知是否开启；未开启时不读取其后的任何一项。
     * @param panelExpanded 通知中心 / 控制中心是否展开。
     * @param packageName 通知所属包名；取不到时通知不进入滚动。
     * @param identity 由包名构造通知身份。
     * @param excludedKey 通知在滚动通知的过滤列表里时返回它的键，否则返回 null。
     * @param previewBlocks 内容卡展示期间，这条通知是否应当让位。
     * @param text 整理后的一行文案。
     */
    fun <I> screen(
        scrollActive: Boolean,
        panelExpanded: () -> Boolean,
        packageName: () -> String?,
        identity: (packageName: String) -> I,
        excludedKey: (identity: I) -> String?,
        previewBlocks: (identity: I) -> Boolean,
        text: () -> String,
    ): Verdict<I> {
        if (!scrollActive) return Verdict.Inactive
        if (panelExpanded()) return Verdict.PanelExpanded
        val name = packageName() ?: return Verdict.NoPackage
        val target = identity(name)
        excludedKey(target)?.let { return Verdict.Excluded(it) }
        if (previewBlocks(target)) return Verdict.PreviewBlocked
        val composed = text()
        if (composed.isBlank()) return Verdict.BlankText
        return Verdict.Accepted(target, composed)
    }

    /** 正在显示时又有一条通知到达的处置。 */
    enum class WhileShowing {
        /** 同一条通知内容没有变化的更新：不打断当前这一轮。 */
        DROP,

        /** 新消息优先：挤下正在显示的那一条，立即显示新消息。 */
        PREEMPT,
    }

    /**
     * 正在显示时到达的通知：同一条通知内容没有变化的更新丢弃，其余挤下当前这一轮（新消息优先）。
     *
     * 同一条通知的更新以 [textChanged] 判断内容是否变化；音乐通知换曲目与没有 key 的通知都按新消息处理。
     */
    fun whileShowing(
        notificationKey: String?,
        tickingKey: String?,
        music: Boolean,
        textChanged: Boolean,
    ): WhileShowing {
        val sameKey = notificationKey != null && notificationKey == tickingKey
        val unchangedUpdate = sameKey && !music && !textChanged
        return if (unchangedUpdate) WhileShowing.DROP else WhileShowing.PREEMPT
    }

    /** 去重只针对常驻通知与音乐通知；普通通知每次到达都滚动。 */
    fun needsRepeatGate(persistent: Boolean, music: Boolean): Boolean = persistent || music

    /** 去重使用的键：通知 key；取不到 key 时用包名与通知 id。 */
    fun repeatKey(notificationKey: String?, packageName: String, notificationId: Int): String =
        notificationKey ?: (packageName + "#" + notificationId)

    /** 音乐通知的曲目指纹：标题与正文，不含进度与播放状态；非音乐通知不参与内容比较，返回空串。 */
    fun musicContentKey(music: Boolean, title: String, body: String): String =
        if (music) title.trim() + "\u0000" + body.trim() else ""
}

/**
 * 滚动通知的轮换规则：新消息到达时是否挤下当前一轮，以及一轮结束、某条通知被停止、状态栏容器刚定位时的处置。
 *
 * 只依据通知 key 与几个状态位给出处置，不持有排队项；排队项的取出、清空与显示由 bubble/ 侧按处置执行。
 * 排队项只在状态栏容器尚未定位时产生。
 */
internal object TickerHandoff {

    /** 新消息到达、状态栏上正在显示一条滚动通知时的处置。 */
    sealed class Arrival<out P> {
        /** 同一条通知内容没有变化的更新：当前这一轮照常显示，这次更新不显示。 */
        object KeepCurrent : Arrival<Nothing>()

        /** 新消息优先：撤下正在显示的那一条，显示 [item]。 */
        data class Preempt<out P>(val item: P) : Arrival<P>()
    }

    /**
     * 新消息到达时是否挤下当前这一轮：同一条通知内容没有变化的更新不打断，其余立即撤下当前消息并显示新消息。
     *
     * @param notificationKey 新到达通知的 key。
     * @param tickingKey 正在显示那一条的 key。
     * @param music 新到达的是否音乐通知，判定见 [TickerAdmission.whileShowing]。
     * @param textChanged 新到达通知的文字与正在显示那一条的是否不同；只影响同一条通知的非音乐更新。
     * @param item 新到达的通知。
     */
    fun <P> onNewArrivalWhileShowing(
        notificationKey: String?,
        tickingKey: String?,
        music: Boolean,
        textChanged: Boolean,
        item: P,
    ): Arrival<P> =
        when (TickerAdmission.whileShowing(notificationKey, tickingKey, music, textChanged)) {
            TickerAdmission.WhileShowing.DROP -> Arrival.KeepCurrent
            TickerAdmission.WhileShowing.PREEMPT -> Arrival.Preempt(item)
        }

    /** 停止某条通知时的处置。 */
    sealed class Stop<out P> {
        /** 没有通知 key，或者正在滚动与排队的都不是这一条：不做清理。 */
        object None : Stop<Nothing>()

        /**
         * 正在滚动的就是这一条：停止当前一轮。
         * [next] 是排队项里与它不同 key 的那一条，停止后接续滚动；没有则为 null。
         */
        data class StopTicking<out P>(val next: P?) : Stop<P>()

        /** 只有排队项是这一条：清掉排队项，当前一轮照常滚完。 */
        object ClearPending : Stop<Nothing>()
    }

    /**
     * 用户已经查看或打开某条通知时，按通知 key 决定停止哪一处。
     *
     * 没有通知 key 时不做清理：调用方取不到 key 时让滚动通知自然结束，避免误停其它通知。
     * 停止当前一轮时只接续与它不同 key 的排队项：同一条通知的排队更新随当前一轮一起停止。
     *
     * @param pending 读取当前的排队项。
     * @param keyOf 取排队项的通知 key。
     */
    fun <P> onStop(
        key: String?,
        tickingKey: String?,
        pending: () -> P?,
        keyOf: (P) -> String?,
    ): Stop<P> {
        if (key == null) return Stop.None
        if (key == tickingKey) {
            val queued = pending()
            return Stop.StopTicking(next = queued?.takeIf { keyOf(it) != key })
        }
        val queued = pending()
        return if (queued != null && keyOf(queued) == key) Stop.ClearPending else Stop.None
    }

    /** 一轮滚动结束时的处置。 */
    sealed class Finished<out P> {
        /** 结束回调来自已经停止的旧一轮：不改动当前一轮的身份，也不消费排队项。 */
        object Stale : Finished<Nothing>()

        /** 通知中心 / 控制中心正在展开：排队项一并清掉，收起后也不接续。 */
        object DropQueued : Finished<Nothing>()

        /** 没有排队项：本轮结束后没有可接续的内容。 */
        object Idle : Finished<Nothing>()

        /** 接续滚动排队的那一条。 */
        data class ShowQueued<out P>(val item: P) : Finished<P>()
    }

    /**
     * 一轮滚动的结束回调到达时，决定是否接续排队项。
     *
     * 结束回调异步到达：这一轮已经被停止并且新的一轮已经开始时，旧一轮的回调不得再改动状态。
     * 面板展开期间不接续：通知可能刚在面板里被阅读过，收起后不应依据旧状态重新出现。
     *
     * @param roundIsCurrent 结束回调所属的轮次是否仍是当前轮次。
     * @param panelExpanded 通知中心 / 控制中心是否展开。
     * @param pending 读取当前的排队项。
     */
    fun <P> onRoundFinished(
        roundIsCurrent: Boolean,
        panelExpanded: () -> Boolean,
        pending: () -> P?,
    ): Finished<P> {
        if (!roundIsCurrent) return Finished.Stale
        if (panelExpanded()) return Finished.DropQueued
        val queued = pending() ?: return Finished.Idle
        return Finished.ShowQueued(queued)
    }

    /** 状态栏容器定位完成时的处置。 */
    sealed class Located<out P> {
        /** 通知中心 / 控制中心正在展开：排队项不显示。 */
        object DropQueued : Located<Nothing>()

        /** 先显示排队的那一条。 */
        data class ShowQueued<out P>(val item: P) : Located<P>()

        /** 没有排队项：只把滚动通知的浮层挂到容器上。 */
        object AttachOverlay : Located<Nothing>()
    }

    /**
     * 状态栏容器定位完成时，决定排队项是否立即显示。
     *
     * 面板展开期间不挂载也不显示；面板收起后，新到达的通知会重新进入滚动。
     */
    fun <P> onHostLocated(panelExpanded: Boolean, pending: P?): Located<P> = when {
        panelExpanded -> Located.DropQueued
        pending != null -> Located.ShowQueued(pending)
        else -> Located.AttachOverlay
    }
}

/**
 * 面板（通知中心 / 控制中心）展开期间滚动通知的暂停规则。
 *
 * 展开期间到达的通知一律不滚动：通知就在用户眼前，收起后也不应依据旧状态重新出现。
 */
internal object TickerPanelRules {

    /** 收回当前滚动通知的方式。 */
    enum class Dismissal {
        /** 面板展开期间：只结束显示，被隐藏的时钟与图标留到面板收起时统一还给宿主。 */
        SUSPEND_FOR_PANEL,

        /** 平时：立即移除，并恢复被隐藏的时钟与图标。 */
        REMOVE_IMMEDIATELY,
    }

    /**
     * 面板展开期间不能立即移除：立即移除会把时钟与图标的可见性写回状态栏，
     * 而面板动画进行中状态栏自行管理这些可见性，写回会与之冲突。
     */
    fun dismissal(panelExpanded: Boolean): Dismissal =
        if (panelExpanded) Dismissal.SUSPEND_FOR_PANEL else Dismissal.REMOVE_IMMEDIATELY
}

/**
 * 「面板展开期间跳过滚动」诊断码的记录资格：同一次展开只记录一行，面板收起后恢复记录资格。
 *
 * 面板展开期间通知持续到达时逐条记录会淹没诊断日志，因此只有第一条通知产生诊断码。
 */
internal class TickerPanelSkipLatch {
    private var logged = false

    /** 面板展开期间到达一条通知：返回是否需要记录诊断码，并占用本次展开的记录资格。 */
    fun claimPanelSkipLog(): Boolean {
        if (logged) return false
        logged = true
        return true
    }

    /** 面板收起：恢复记录资格。 */
    fun onPanelCollapsed() {
        logged = false
    }
}

/**
 * 滚动轮次令牌：只认最新一轮的结束回调。
 *
 * 浮层的结束回调是异步投递的。stopFor 停掉旧一轮并接续新一轮之后，旧一轮迟到的回调如果照常生效，
 * 会抹掉新一轮的身份并消费排队项，表现为 stopFor 停不下来、同一条通知的去重与内容卡的互斥失效。
 * 每一轮领取新令牌，回调只在令牌仍是当前一轮时生效。
 */
internal class TickerRoundGuard {
    private var current = 0

    /** 开始新一轮，返回该轮的令牌。 */
    fun newRound(): Int = ++current

    /** 作废当前一轮的回调，但不开始新一轮。 */
    fun invalidate() {
        current++
    }

    /** [token] 是否属于当前一轮。 */
    fun isCurrent(token: Int): Boolean = token == current
}

/**
 * 状态栏容器尚未定位时的重试规则。
 *
 * 挂钩报来的候选视图是容器的主要来源；定时扫描窗口根视图是挂钩尚未命中时的补充。
 * 扫描次数用完后不再重试：持续扫描会在系统界面进程内长期占用主线程。
 */
internal object TickerScanPolicy {

    /** 两次扫描的间隔（毫秒）。 */
    const val SCAN_INTERVAL_MS = 500L

    /** 最多重试的扫描次数。 */
    const val MAX_SCAN_ATTEMPTS = 60

    /**
     * 一次扫描结束后是否再排一次扫描：仍未定位，并且重试次数没有用完。
     *
     * @param attempts 已经完成的重试次数。
     */
    fun shouldRetry(hostLocated: Boolean, attempts: Int): Boolean =
        !hostLocated && attempts < MAX_SCAN_ATTEMPTS
}

/**
 * 面板（通知中心 / 控制中心）展开状态的纯逻辑。
 *
 * 两条通道含义不同，不可混用：
 * - fraction 为逐帧连续值，**> 0 即视为展开**（手指开始移动即暂停滚动通知）；
 * - 收起须由更可信的 `isFullyCollapsed` / 触摸抬手后的最终判定确认：
 *   fraction 可能停在非 0（ColorOS 上出现过），也可能在拖动起点短暂为 0。
 *
 * 可单独实例化，便于在 JVM 单测中覆盖状态翻转。
 */
internal class PanelExpansionTracker(
    private val threshold: Float = DEFAULT_THRESHOLD,
) {
    @Volatile
    var expanded: Boolean = false
        private set

    @Volatile
    var fraction: Float = 0f
        private set

    /** 逐帧比例上报；返回展开状态是否翻转。fraction 归 0 不直接判定收起。 */
    fun onFraction(value: Float): Boolean {
        if (!value.isFinite()) return false
        fraction = value.coerceIn(0f, 1f)
        if (fraction <= threshold) return false
        return setExpanded(true)
    }

    /**
     * 最终判定上报。收起时一并清零 fraction：
     * 面板已确认收起，残留的旧比例不得再次翻转状态。
     */
    fun onExpanded(value: Boolean): Boolean {
        if (!value) fraction = 0f
        return setExpanded(value)
    }

    private fun setExpanded(value: Boolean): Boolean {
        if (expanded == value) return false
        expanded = value
        return true
    }

    companion object {
        const val DEFAULT_THRESHOLD = 0.01f
    }
}

// 状态栏滚动：显示、停留、边缘渐隐、筛选、前台、几何、运动与文本布局。



/**
 * 滚动通知的显示条件：面板期间是否禁止显示与起帧、是否起滚、隐藏的邻居何时恢复。
 */
internal object StatusScrollDisplay {
    /** 是否起滚的裁决结果。 */
    enum class Start {
        /** 按当前位移继续逐帧推进。 */
        RUN,

        /** 停止逐帧推进。 */
        STOP,

        /** 停止逐帧推进并回到起点：短消息只停留、不滚动。 */
        STOP_WITH_DWELL,
    }

    /** 面板（通知中心/控制中心）展开或滚动被暂停期间为 true：此时一律不画、不起帧。 */
    fun isPanelBlocked(suspended: Boolean, panelExpanded: Boolean): Boolean =
        suspended || panelExpanded

    /**
     * 是否开始或继续逐帧滚动。
     *
     * 没有文字或面板期间一律停止：逐帧 invalidate 正是面板动画掉帧的来源。
     * [textNeedsScroll] 可能要读取流体云等宿主状态，因此以 lambda 传入：
     * 没有文字或被面板挡住时不调用它。
     */
    fun startVerdict(
        hasText: Boolean,
        textEmpty: Boolean,
        panelBlocked: Boolean,
        textNeedsScroll: () -> Boolean,
    ): Start = when {
        !hasText || textEmpty -> Start.STOP
        panelBlocked -> Start.STOP
        !textNeedsScroll() -> Start.STOP_WITH_DWELL
        else -> Start.RUN
    }

    /**
     * 起滚时刻滚动却没能开始（可视宽度在淡入期间变了）时是否需要补一次短消息停留。
     *
     * 不补时这一条会一直驻留状态栏。
     */
    fun needsShortDwellAfterStart(scrollActive: Boolean, hasText: Boolean): Boolean =
        !scrollActive && hasText

    /**
     * 滚动通知没在显示时，被隐藏的时钟与通知图标组是否应当立即恢复。
     *
     * 不恢复就是「状态栏空白」。面板暂停期间例外：收起时统一恢复。
     */
    fun shouldRestoreHiddenPeers(
        hasText: Boolean,
        panelSuspended: Boolean,
        panelExpanded: Boolean,
        hasHiddenPeers: Boolean,
    ): Boolean = !hasText && !panelSuspended && !panelExpanded && hasHiddenPeers
}

/**
 * 滚动通知的停留与起滚时序：短消息的可见时长、进场后的最短可见时长、淡入时长与起滚延迟。
 *
 * 停留时长对短消息和长消息都生效：短消息静止显示一个停留时长后收起；
 * 长消息先静止显示一个停留时长，再从开头向左滚一遍，滚完立即收起，不在末尾停留。
 */
internal object StatusScrollDwell {
    /** 短消息停留时长的默认值（毫秒）。 */
    const val DEFAULT_MS = 3_000L

    /** 进场后的最短可见时长（毫秒）：这段时间内的移除请求推迟到期满。 */
    const val EARLY_REMOVE_GUARD_MS = 1_500L

    /** 滚动通知的淡入时长（毫秒）。 */
    const val FADE_IN_MS = 170L

    /**
     * 淡入结束后再起滚的延迟（毫秒），与淡入时长 [FADE_IN_MS] 相等。
     *
     * 起滚与挂载落在同一帧时，第一帧要同时完成挂载滚动通知、隐藏邻居、首帧测量与推进位移，
     * 开头一两帧会明显掉帧；淡入期间文字原地渐显，延迟到淡入结束起滚不可察觉。
     * 两个值写成同一个常量：淡入时长单独改动时，起滚会落在淡入中途或留下一段静止。
     */
    const val SCROLL_START_DELAY_MS = FADE_IN_MS

    /** 短消息停留时长（毫秒）：越界的秒数按设置定义收口。 */
    fun shortDwellMillis(dwellSeconds: Int): Long =
        ModulePreferences.coerceStatusTickerDwellSeconds(dwellSeconds) * 1000L

    /**
     * 是否推迟一次提前的移除。
     *
     * 进场不久就收到移除，多半是 SystemUI 或状态栏重建触发的公共清理，而不是这一条真的该收：
     * 立即清理会让滚动通知在首帧被清掉，因此推迟到进场满 [EARLY_REMOVE_GUARD_MS]。
     * 屏幕已不可交互时不推迟，息屏时的清理必须照常执行；时间差为负表示时间基准异常，同样不推迟。
     * [screenInteractive] 是宿主读取，只在其余条件都成立时才调用。
     */
    fun shouldDeferRemoval(
        force: Boolean,
        hasText: Boolean,
        elapsedMs: Long,
        screenInteractive: () -> Boolean,
    ): Boolean =
        !force && hasText && elapsedMs >= 0L && elapsedMs < EARLY_REMOVE_GUARD_MS &&
            screenInteractive()

    /** 推迟的时长：补足到进场满 [EARLY_REMOVE_GUARD_MS]。 */
    fun deferredDelayMs(elapsedMs: Long): Long = EARLY_REMOVE_GUARD_MS - elapsedMs
}

/**
 * 滚动通知两端渐隐的规则：何时需要渐隐、两端各取多宽、渐隐 Shader 能否复用。
 *
 * 左端随「已经滚出去一段」出现，右端随「右边还有余量」出现，因此进场第一帧左端不淡、
 * 滚到最后一段右端也不淡。
 */
internal object StatusScrollEdgeFade {
    /** 滚动通知左右两端渐隐的宽度（dp）。 */
    const val EDGE_FADE_DP = 10f

    /** 渐隐 Shader 允许的缓存滞后（像素）：过小会每帧重建，过大则边缘跟手变慢可见。 */
    const val SHADER_TOLERANCE_PX = 6f

    /** 两端渐隐宽度（像素）。 */
    data class Widths(val left: Float, val right: Float) {
        val isEmpty: Boolean get() = left <= 0f && right <= 0f
    }

    /**
     * 两端渐隐的宽度；不需要渐隐时返回 null，短通知保持原样、左对齐地整条显示。
     *
     * 渐隐只在文字真的比可视区宽（也就是要滚）时生效。宽度不随位移连续变化：
     * 只要「已经滚出一段 / 右边还有余量」就取最大值，Shader 因此只在滚动开始与结束时各重建一次。
     *
     * @param needsScroll 文字是否比可视区宽。
     * @param fullWidth 整条文本宽度；懒测量尚未量完时传 Float.MAX_VALUE，即按「后面还有字」处理，
     * 否则右端渐隐会在滚到已量前缀之外时突然消失，右缘变成硬切。
     * @param maxFade 两端渐隐的最大宽度。
     */
    fun widths(
        needsScroll: Boolean,
        fullWidth: Float,
        offsetX: Float,
        clipWidth: Float,
        maxFade: Float,
    ): Widths? {
        if (!needsScroll) return null
        val left = if (offsetX < 0f) maxFade else 0f
        val right = if (fullWidth + offsetX > clipWidth) maxFade else 0f
        val widths = Widths(left, right)
        return if (widths.isEmpty) null else widths
    }

    /** 渐隐 Shader 的重建依据：视图宽度、两端渐隐宽度与文字颜色。 */
    data class Signature(
        val viewWidth: Int,
        val left: Float,
        val right: Float,
        val color: Int,
    )

    /**
     * 缓存的 Shader 是否可以继续用。
     *
     * 严格相等会因渐隐宽度的微小差异频繁重建；按 [SHADER_TOLERANCE_PX] 比较时容差在视觉上不可感知，
     * 重建只发生在渐隐状态实际变化时。
     */
    fun canReuseShader(cached: Signature?, current: Signature): Boolean =
        cached != null &&
            cached.viewWidth == current.viewWidth &&
            abs(cached.left - current.left) < SHADER_TOLERANCE_PX &&
            abs(cached.right - current.right) < SHADER_TOLERANCE_PX &&
            cached.color == current.color
}

/**
 * 滚动通知的过滤列表判定。
 *
 * 键与气泡白名单同一套：主应用是 `包名`，分身是 `包名#userId`，由调用方用 BubbleKey 拼好。
 * 一条键只排除它自己那一份——排除主应用不会连带排除同包名的分身，反之亦然。
 */
internal object StatusScrollFilter {
    /** [key] 在表内时不接管；表为空时一律放行。 */
    fun accepts(excluded: Collection<String>, key: String): Boolean =
        excluded.isEmpty() || key !in excluded
}

/**
 * 滚动通知前景色（文字与单色图标共用）的取色顺序。
 *
 * 不能只看系统夜间模式：状态栏明暗由当前窗口与壁纸决定（深色应用、深色壁纸会把时钟和图标刷成白色），
 * 与夜间模式不一定同步；只按夜间模式取色会出现「文字为白色、滚动通知图标仍为黑色」。
 */
internal object StatusScrollForeground {
    /** 尚未取到颜色的标记。 */
    const val UNSET = Int.MIN_VALUE

    /** 不透明白（同 Color.WHITE）。 */
    const val WHITE = -1

    /** 不透明黑（同 Color.BLACK）。 */
    const val BLACK = -0x1000000

    /** 颜色是否可用作前景色：alpha 不为 0，完全透明的颜色不可用。 */
    fun hasAlpha(color: Int): Boolean = (color ushr 24) != 0

    /** 时钟与状态栏图标色都拿不到时的兜底：按系统夜间模式推测。 */
    fun nightGuess(nightMode: Boolean): Int = if (nightMode) WHITE else BLACK

    /**
     * 依次取：时钟当前文字色 → 上次同步的样式色 → 状态栏图标色（宿主下发）→ 夜间模式推测。
     *
     * [clockColor] 与 [statusBarIconColor] 是宿主读取，按需调用：前一项命中时不读取后一项。
     */
    fun resolve(
        clockColor: () -> Int?,
        styleColor: Int,
        statusBarIconColor: () -> Int?,
        nightMode: () -> Boolean,
    ): Int {
        val fromClock = clockColor()
        if (fromClock != null && hasAlpha(fromClock)) return fromClock
        if (styleColor != UNSET && hasAlpha(styleColor)) return styleColor
        val bar = statusBarIconColor() ?: UNSET
        if (bar != UNSET && hasAlpha(bar)) return bar
        return nightGuess(nightMode())
    }
}

/**
 * 滚动通知的几何规则：行高与纵向落点、宿主尺寸变化阈值、时钟采样条件、字号夹取与图标位图的等比铺放。
 *
 * 输入一律是已经换算好的像素值（dp 由视图层换算），这里不做单位换算，可在 JVM 单测中直接验证。
 */
internal object StatusScrollGeometry {
    /** 滚动通知的最小行高（dp）。 */
    const val MIN_ROW_HEIGHT_DP = 18f

    /** 宿主宽度变化超过该值（dp）才视为旋转或分辨率变化。 */
    const val HOST_WIDTH_CHANGE_DP = 24f

    /** 宿主高度变化超过该值（dp）才视为旋转或分辨率变化。 */
    const val HOST_HEIGHT_CHANGE_DP = 8f

    /** 时钟字号同步到滚动通知的下限（dp）。 */
    const val MIN_CLOCK_TEXT_SIZE_DP = 9f

    /** 时钟字号同步到滚动通知的上限（dp）。 */
    const val MAX_CLOCK_TEXT_SIZE_DP = 12f

    /** 时钟被采样时的最小透明度：只采信完全可见的时钟。 */
    const val CLOCK_MIN_ALPHA = 0.99f

    /** 邻居被判为可见的最小透明度。 */
    const val PEER_MIN_ALPHA = 0.01f

    /** 应用图标在滚动通知里的圆角比例（相对图标边长，接近自适应图标的 22%）。 */
    const val ICON_CORNER_RATIO = 0.22f

    /** 已采到时钟高度时的行高：与时钟同高，不低于 [minRow]、不超过状态栏高度。 */
    fun rowHeightForClock(clockHeight: Int, statusBarHeight: Int, minRow: Int): Int =
        Math.max(minRow, Math.min(statusBarHeight, clockHeight))

    /** 没有时钟高度时的行高：依次退到宿主高度、时钟视图高度、状态栏高度。 */
    fun rowHeightForHost(
        hostHeight: Int,
        clockViewHeight: Int,
        statusBarHeight: Int,
        minRow: Int,
    ): Int {
        val base =
            if (hostHeight > 0) {
                hostHeight
            } else {
                if (clockViewHeight > 0) clockViewHeight else statusBarHeight
            }
        return Math.max(minRow, Math.min(statusBarHeight, base))
    }

    /**
     * 滚动通知这一行的纵向落点：与时钟中心对齐（top + height/2 == clockTop + clockHeight/2），
     * 而不是和宿主容器中心对齐。
     *
     * 时钟几何不可用或对齐后越出宿主时，在宿主内居中并下移 [centerBias]；
     * 宿主还没有高度时取 [centerBias]，等宿主有了高度再由延后的一次布局居中。
     */
    fun centeredTop(
        height: Int,
        clockTop: Int,
        clockHeight: Int,
        hostHeight: Int,
        centerBias: Int,
    ): Int {
        if (clockTop >= 0 && clockHeight > 0) {
            val aligned = clockTop + (clockHeight - height) / 2
            if (aligned >= 0) return aligned
        }
        if (hostHeight > 0) return Math.max(0, (hostHeight - height) / 2 + centerBias)
        return centerBias
    }

    /**
     * 宿主宽高的变化是否达到重开滚动通知的阈值。
     *
     * 阈值之内的抖动不重开：每次重开都要收起再显示，频繁触发会让滚动通知闪烁。
     */
    fun hostGeometryChanged(
        width: Int,
        height: Int,
        lastWidth: Int,
        lastHeight: Int,
        minWidthChange: Int,
        minHeightChange: Int,
    ): Boolean =
        abs(width - lastWidth) >= minWidthChange || abs(height - lastHeight) >= minHeightChange

    /**
     * 时钟的纵向几何是否可以采样：只采信完全可见的时钟。
     *
     * 隐藏期间的位移与透明度不代表静止位置，按它们算出的落点会偏；高度为 0 表示尚未完成布局。
     */
    fun isClockCapturable(visible: Boolean, translationY: Float, alpha: Float, height: Int): Boolean {
        if (!visible) return false
        if (translationY != 0f || alpha < CLOCK_MIN_ALPHA) return false
        return height > 0
    }

    /** 邻居（时钟、通知图标组）当前是否画得出来：可见且透明度足够。 */
    fun isPeerVisible(visible: Boolean, alpha: Float): Boolean =
        visible && alpha > PEER_MIN_ALPHA

    /** 时钟字号同步到滚动通知时夹在 [minSize] 与 [maxSize] 之间。 */
    fun clampTextSize(size: Float, minSize: Float, maxSize: Float): Float =
        Math.max(minSize, Math.min(maxSize, size))

    /** 图标在位图内的等比铺放结果（相对位图左上角）。 */
    data class IconFit(
        val width: Int,
        val height: Int,
        val left: Int,
        val top: Int,
        val cornerRadius: Float,
    )

    /** 图标按最长边等比铺满 [size] 见方的位图并居中；没有固有尺寸时按整幅计。 */
    fun fitIcon(intrinsicWidth: Int, intrinsicHeight: Int, size: Int): IconFit {
        val sourceWidth = intrinsicWidth.takeIf { it > 0 } ?: size
        val sourceHeight = intrinsicHeight.takeIf { it > 0 } ?: size
        val scale = size.toFloat() / maxOf(sourceWidth, sourceHeight)
        val width = (sourceWidth * scale).toInt().coerceIn(1, size)
        val height = (sourceHeight * scale).toInt().coerceIn(1, size)
        val left = (size - width) / 2
        val top = (size - height) / 2
        return IconFit(width, height, left, top, minOf(width, height) * ICON_CORNER_RATIO)
    }
}

/**
 * 滚动通知的逐帧推进规则：帧间隔的诊断阈值、帧统计与收场结算。
 *
 * 位移的推进与夹取见 bubble/HorizontalTickerMotion；这里只处理「一帧记什么」与
 * 「这一遍滚完没有」，不依赖 android.*，可在 JVM 单测中直接验证。
 *
 * 长消息只向左滚一遍：从开头滚到末尾、文本右缘越过可视区左沿即收场，不回到起点再滚，
 * 也不在末尾停留；「停留时长」只用于不滚动的短消息。
 */
internal object StatusScrollMotion {
    /** 帧间隔超过该值才记录一条卡顿诊断：60/120Hz 的正常间隔不会逐条输出。 */
    const val STALL_LOG_MS = 80L

    /** 帧间隔达到该值记为一次明显的停顿：与别的周期任务对时间戳即可定位来源。 */
    const val SLOW_FRAME_LOG_MS = 30L

    /** 帧间隔超过该值时计入统计里的 over20。 */
    const val OVER_BUDGET_FRAME_MS = 20L

    fun isSlowFrame(elapsedMs: Long): Boolean = elapsedMs >= SLOW_FRAME_LOG_MS

    fun isStall(elapsedMs: Long): Boolean = elapsedMs > STALL_LOG_MS

    /** 一帧推进后的结算。 */
    data class Settlement(
        val offset: Float,
        /** 这一遍已经滚完：文本已经全部滚出可视区，应当收场。 */
        val finished: Boolean,
    )

    /**
     * 按推进后的位移判断这一遍是否滚完。
     *
     * [totalWidth] 为 null 表示懒测量的长通知整条宽度还没量完：已量的前缀不能当终点
     * （会把长通知提前判成滚完），此时不结算。
     * 滚完时位移停在终点，不回到起点：没有下一遍，收场由调用方随即执行。
     */
    fun settle(advancedOffset: Float, totalWidth: Float?): Settlement {
        if (totalWidth == null || advancedOffset > -totalWidth) {
            return Settlement(advancedOffset, finished = false)
        }
        return Settlement(advancedOffset, finished = true)
    }
}

/**
 * 本轮滚动的帧间隔统计：用来区分「滚动通知自己画得慢」和「宿主主线程被别处占住」。
 *
 * 平均值与最大值都接近 vsync 间隔时，卡顿不在滚动链路里。
 */
internal class StatusScrollFrameStats {
    var count = 0
        private set

    private var sumMs = 0L
    private var maxMs = 0L
    private var overBudget = 0

    /** 记入一帧；[elapsedMs] 是本帧与上一帧的时间差。 */
    fun record(elapsedMs: Long) {
        count++
        sumMs += elapsedMs
        if (elapsedMs > maxMs) maxMs = elapsedMs
        if (elapsedMs > StatusScrollMotion.OVER_BUDGET_FRAME_MS) overBudget++
    }

    /** 平均帧间隔（毫秒，整除）。 */
    fun averageMs(): Long = sumMs / count

    /** 本轮最大帧间隔（毫秒）。 */
    val maxFrameMs: Long get() = maxMs

    /** 帧间隔超过 [StatusScrollMotion.OVER_BUDGET_FRAME_MS] 的帧数。 */
    val overBudgetFrames: Int get() = overBudget

    fun reset() {
        count = 0
        sumMs = 0L
        maxMs = 0L
        overBudget = 0
    }
}

/**
 * 滚动通知的文本测量规则：懒测量的启用条件、文字可视宽度、基线位置与代理对边界。
 *
 * 字形宽度只能由视图层的 Paint 测量；这里只接收测量结果并做下标与累加运算，
 * 不依赖 android.*，可在 JVM 单测中直接验证。
 */
internal object StatusScrollTextLayout {
    /** 量字符宽度的分块大小：一次交给系统一整块，避免逐字调用。 */
    const val WIDTH_CHUNK = 256

    /**
     * 超过这么多字的通知改为懒测量：不整条 measureText，也不整条铺位图切片。
     *
     * 短通知整条测量只要几十微秒，懒测量反而多一层索引；长通知每多量一次都是
     * 主线程上的字形排版，越长越明显。
     */
    const val LAZY_WIDTH_MIN_CHARS = 256

    /** 这条文本是否走懒测量。 */
    fun usesLazyWidth(textLength: Int): Boolean = textLength >= LAZY_WIDTH_MIN_CHARS

    /** 文字的可视宽度：滚动通知宽度扣掉滚动通知视图的左内边距与图标槽，最小为 1。 */
    fun contentWidth(viewWidth: Int, paddingLeft: Int, iconSlot: Int): Int =
        Math.max(1, viewWidth - paddingLeft - iconSlot)

    /**
     * 文字基线的纵坐标：字形在行高内垂直居中。
     *
     * 绘制不经过 TextView 的排版，基线只能由行高与字体度量直接算出。
     */
    fun baselineY(heightPx: Int, ascent: Float, descent: Float): Float =
        heightPx / 2f - (ascent + descent) / 2f

    /**
     * 把可见字符范围 [start, end) 扩到代理对边界。
     *
     * 从 emoji 等代理对中间切开会绘制出半个字形：起点落在低代理上时向前并入一个字符，
     * 末字符是高代理时向后并入一个字符。
     */
    fun surrogateSafeRange(text: String, start: Int, end: Int): IntRange {
        var safeStart = start
        var safeEnd = end
        if (safeStart > 0 && Character.isLowSurrogate(text[safeStart])) safeStart--
        if (safeEnd < text.length && Character.isHighSurrogate(text[safeEnd - 1])) safeEnd++
        return safeStart until safeEnd
    }
}

/**
 * 懒测量的累计宽度表：下标 i 处是前 i 个字符的宽度之和，[coveredWidth] 是已量前缀的宽度。
 *
 * 宽度表按需扩展：起滚那一帧只量可视区需要的头一段，其余随滚动逐块补齐，
 * 单帧成本有上限，与文本总长无关。整条量完会让宽度表与挂载滚动通知、隐藏邻居落在同一帧，
 * 是起滚瞬间卡顿的来源（日志显示 1027 字的通知约 33k px）。
 */
internal class StatusScrollWidthTable(private val textLength: Int) {
    private var table = FloatArray(minOf(textLength + 1, StatusScrollTextLayout.WIDTH_CHUNK + 1))

    /** 已经量过的字符数；有效下标是 0..indexed。 */
    var indexed = 0
        private set

    /** 整条文本是否已经量完。 */
    val isComplete: Boolean get() = indexed >= textLength

    /** 已量前缀的宽度。 */
    val coveredWidth: Float get() = table[indexed]

    /** 累计宽度数组；有效下标是 0..indexed。 */
    fun widths(): FloatArray = table

    /**
     * 覆盖到文本坐标 [x] 还需要量的字符数，0 表示已经覆盖。
     *
     * 至少量完第一块：判定「要不要滚」和首帧绘制都需要一个前缀宽度。
     */
    fun pendingCountFor(x: Float): Int {
        val covered = indexed != 0 && (indexed >= textLength || table[indexed] >= x)
        if (covered) return 0
        return minOf(StatusScrollTextLayout.WIDTH_CHUNK, textLength - indexed)
    }

    /** 追加一段量得的逐字宽度，并累加进宽度表。 */
    fun appendChunk(chunk: FloatArray) {
        val count = chunk.size
        if (table.size < indexed + count + 1) {
            table = table.copyOf(maxOf(table.size * 2, indexed + count + 1))
        }
        var total = table[indexed]
        for (offset in 0 until count) {
            total += chunk[offset]
            table[indexed + offset + 1] = total
        }
        indexed += count
    }
}
