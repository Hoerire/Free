// 滚动通知：准入、交接、面板规则、轮次保护、扫描策略与面板展开状态。

package io.github.hoerire.free.logic

/**
 * 滚动通知的准入判定：一条通知到达后是否进入滚动、是否需要去重、正在滚动时是丢弃还是排队。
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

    /** 正在滚动时又有一条通知到达的处置。 */
    enum class WhileShowing {
        /** 同一条通知的更新：不打断当前这一轮。 */
        DROP,

        /** 排队替换：让当前这一轮先走完。 */
        QUEUE,
    }

    /**
     * 正在滚动时到达的通知：同一条通知的更新丢弃，其余排队。
     *
     * 音乐通知按曲目更新：通知 key 不变而曲目已换，属于新内容，需要排队替换当前这一轮。
     * 通知没有 key 时无法确认是同一条通知的更新，一律排队。
     */
    fun whileShowing(notificationKey: String?, tickingKey: String?, music: Boolean): WhileShowing {
        val sameKey = notificationKey != null && notificationKey == tickingKey
        return if (sameKey && !music) WhileShowing.DROP else WhileShowing.QUEUE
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
 * 滚动通知的轮换规则：一轮结束时、某条通知被停止时、状态栏容器刚定位时，排队的那一条如何接续。
 *
 * 只依据通知 key 与几个状态位给出处置，不持有排队项；排队项的取出、清空与显示由 bubble/ 侧按处置执行。
 */
internal object TickerHandoff {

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

    /** 作废当前一轮的回调，但不开始新一轮：用于排队项需要保留到状态栏容器定位之后的场景。 */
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
