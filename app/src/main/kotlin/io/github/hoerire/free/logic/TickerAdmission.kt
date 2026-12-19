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
