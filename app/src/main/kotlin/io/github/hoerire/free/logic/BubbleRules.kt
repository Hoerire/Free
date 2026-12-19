// 气泡通知：来电音频、去重窗口、安装重试、落地、接管、屏幕列表、设置与超时规则。

package io.github.hoerire.free.logic

import io.github.hoerire.free.config.KnownPackages

/**
 * 来电音频模式的采样状态：判定通话是否已经挂断。
 *
 * 微信挂断后不撤销 VoIP 通知（日志显示其标志位一直为 ONGOING|INSISTENT、category=call），
 * 只依赖通知移除会让气泡一直留在屏幕上。通话期间 AudioManager.mode 是 IN_COMMUNICATION，
 * 挂断后回到 NORMAL。进入过通话音频模式之后，连续 [IDLE_SAMPLES_TO_END] 次采样都不在通话音频模式
 * 即判定挂断。
 *
 * 没有进入过通话音频模式时不判定挂断：来电在接听之前本来就不在通话音频模式中，否则响铃阶段的
 * 来电气泡会被当作已挂断收回。
 */
internal class BubbleCallAudioTracker {
    private var callAudioActive = false
    private var idleSamples = 0

    /**
     * 记录一次采样。
     *
     * @return 是否判定为挂断；判定挂断后状态复位。
     */
    fun sample(inCallAudio: Boolean): Boolean {
        if (inCallAudio) {
            callAudioActive = true
            idleSamples = 0
            return false
        }
        if (!callAudioActive) return false
        idleSamples++
        if (idleSamples < IDLE_SAMPLES_TO_END) return false
        reset()
        return true
    }

    /** 队列里已经没有通话气泡时清空状态。 */
    fun reset() {
        callAudioActive = false
        idleSamples = 0
    }

    private companion object {
        /** 连续多少次采样不在通话音频模式后判定挂断。 */
        const val IDLE_SAMPLES_TO_END = 2
    }
}

/**
 * 通知 key 的去重窗口：同一条通知在窗口期内重复到达时，窗口期内的后续到达不再处理。
 *
 * 每个 key 的最近到达时刻都记在表里；表超过 [MAX_TRACKED_KEYS] 条时清理 [STALE_AFTER_MS] 之前的记录，
 * 通知密集到达时表不会无限增长。
 *
 * @param now 单调时钟的当前时刻（毫秒）；由调用方注入，判定本身不依赖时钟来源。
 */
internal class BubbleDuplicateWindow(private val now: () -> Long) {
    private val seen = LinkedHashMap<String, Long>()

    /** 这条通知的 key 是否在 [DUPLICATE_WINDOW_MS] 内到达过；无论结论如何，本次到达都会被记录。 */
    fun isDuplicate(key: String?): Boolean {
        if (key == null) return false
        val time = now()
        val last = seen.put(key, time)
        if (seen.size > MAX_TRACKED_KEYS) {
            seen.entries.removeAll { time - it.value > STALE_AFTER_MS }
        }
        return last != null && time - last < DUPLICATE_WINDOW_MS
    }

    private companion object {
        /** 判定重复的时间窗口（毫秒）。 */
        const val DUPLICATE_WINDOW_MS = 1_200L
        /** 超过该条数后清理过期记录。 */
        const val MAX_TRACKED_KEYS = 64
        /** 早于该时长的记录视为过期。 */
        const val STALE_AFTER_MS = 30_000L
    }
}

/**
 * 气泡通知安装（通知管线与「接管横幅」）的瞬时失败重试规则。
 *
 * 插件类加载器可能晚于 Application.onCreate 就绪，类加载的瞬时失败若不重试，通知管线或
 * 通知横幅接管会静默缺失到进程重启。每次失败按固定间隔重试，最多重试 [MAX_RETRIES] 次；
 * 命中数大于 0 即视为安装成功（含部分成功），不再重试，避免对已挂方法重复挂钩。
 */
internal object BubbleInstallRetryRules {
    /** 安装失败后的重试间隔（毫秒）。 */
    const val RETRY_DELAY_MS = 800L

    /** 最大重试次数；初次安装不计。 */
    const val MAX_RETRIES = 5

    enum class Action { INSTALLED, RETRY, GIVE_UP }

    /** 一次安装尝试之后的下一步。 */
    data class Step(
        val action: Action,
        /** 本步之后累计已安排的重试次数。 */
        val retries: Int,
        /** 下一步重试前的等待时长（毫秒）；仅 [Action.RETRY] 非 0。 */
        val delayMs: Long = 0L,
    )

    /**
     * 根据本次安装命中数 [hookCount] 与已经安排的重试次数 [retries] 决定下一步。
     *
     * 命中数大于 0 即安装成功；为 0 且未到重试上限时安排下一次重试并递增计数；
     * 达到 [MAX_RETRIES] 后放弃，由调用方记录不可用日志。
     */
    fun next(hookCount: Int, retries: Int): Step =
        when {
            hookCount > 0 -> Step(Action.INSTALLED, retries)
            retries >= MAX_RETRIES -> Step(Action.GIVE_UP, retries)
            else -> Step(Action.RETRY, retries + 1, RETRY_DELAY_MS)
        }
}

/**
 * 新气泡的出现位置。
 *
 * @property fromRuntime 为真时 [x]、[y] 是上一条气泡的像素坐标，否则是落点存储里 0–100 的百分比。
 * @property dock 贴边方向：0 浮动，-1 左贴边，1 右贴边。
 */
internal data class BubbleLanding(
    val x: Int,
    val y: Int,
    val dock: Int,
    val fromRuntime: Boolean,
)

/**
 * 新气泡落点的判定。
 *
 * 上一条气泡的浮动位置作为下一条气泡的落点；贴边状态不参与，贴边收起或拖到边缘不覆盖它。
 * 即时建议必须出现在自由位置：贴边表示「用户停在此处」，按设计不参与自动收起，继承上一条的贴边落点
 * 会让建议气泡一出现即贴边，长期滞留且不计入「气泡停留」。「只通知」的气泡既不能点击也不能拖动，
 * 贴边后不计时，同样无法收回，因此只通知的气泡始终浮动。
 */
internal object BubbleLandingRules {
    /**
     * @param hasRuntimePosition 已记录上一条气泡的浮动位置。
     * @param sameOrientation 运行位置记录时的屏幕方向与当前一致；方向切换后旧方向的运行位置作废。
     * @param freePositionRequired 条目必须出现在自由位置（即时建议）。
     * @param runtimeDock 上一条气泡记录的贴边方向。
     * @param persistedX 落点存储里的横向位置（百分比）；只在运行位置不可用时读取。
     * @param persistedY 落点存储里的纵向位置（百分比）；只在运行位置不可用时读取。
     * @param persistedDock 落点存储里的贴边方向；只在运行位置不可用且条目允许贴边时读取。
     */
    fun landing(
        hasRuntimePosition: Boolean,
        sameOrientation: Boolean,
        freePositionRequired: Boolean,
        noticeOnly: Boolean,
        runtimeX: Int,
        runtimeY: Int,
        runtimeDock: Int,
        persistedX: () -> Int,
        persistedY: () -> Int,
        persistedDock: () -> Int,
    ): BubbleLanding {
        val useRuntime = hasRuntimePosition && sameOrientation && !(freePositionRequired && runtimeDock != 0)
        if (useRuntime) {
            return BubbleLanding(
                x = runtimeX,
                y = runtimeY,
                dock = if (noticeOnly) 0 else runtimeDock,
                fromRuntime = true,
            )
        }
        return BubbleLanding(
            x = persistedX(),
            y = persistedY(),
            dock = if (noticeOnly || freePositionRequired) 0 else persistedDock(),
            fromRuntime = false,
        )
    }
}

/** 气泡通知对一条新到通知的接管结论。 */
internal sealed class BubblePostVerdict {
    /**
     * 不接管。
     *
     * 气泡通知、滚动通知与「来电通知」接管都没有开启，通知形态不允许生成气泡，
     * 或者气泡通知与滚动通知都不接纳这条通知时得出该结论。
     */
    object Drop : BubblePostVerdict()

    /** 免打扰拦截；[reason] 为原因码，与 BUBBLE_SKIP_ 及包名拼成日志码。 */
    data class Suppressed(val reason: String) : BubblePostVerdict()

    /**
     * 接管这条通知。
     *
     * @property wantsBubble 以气泡呈现。
     * @property wantsTicker 以滚动通知呈现；滚动通知与气泡通知各自独立，可以只开启其一。
     */
    data class Handle(val wantsBubble: Boolean, val wantsTicker: Boolean) : BubblePostVerdict()
}

/**
 * 气泡通知的弹出条件：一条新到的通知是否接管，以及接管哪些通道。
 *
 * 判定只使用调用方传入的事实。需要读取宿主的判断（来电接管是否适用、免打扰）以 lambda 传入，
 * 轮到该判断时才执行：
 * - 来电接管是否适用，只在「来电通知」接管且本条是通话通知时读取；
 * - 免打扰，只在不是来电接管时读取；来电接管是独立选项，前台应用、游戏与免打扰都不能拦截它，
 *   否则全屏通知已被拦下，屏幕上只剩响铃。
 */
internal object BubblePostRules {
    /** ColorOS 上 SystemUI 的包名变体。 */
    private const val OPLUS_SYSTEM_UI = "com.oplus.systemui"

    /**
     * 来源包是否一律不接管。
     *
     * android 包、SystemUI（含 ColorOS 变体）与模块自身进程产生的通知不属于第三方应用的通知，
     * 气泡通知与滚动通知都不接管。
     *
     * @param hostPackage 被注入进程自己的包名。
     */
    fun isIgnoredSource(packageName: String, hostPackage: String): Boolean =
        packageName == KnownPackages.ANDROID ||
            packageName == KnownPackages.SYSTEM_UI ||
            packageName == OPLUS_SYSTEM_UI ||
            packageName == hostPackage

    /**
     * 通知形态是否允许生成气泡。
     *
     * - 通话通知只在「来电通知」开启时放行。关闭时通话通知保持系统默认外观（系统自己的接听界面），
     *   不生成气泡也不参与滚动通知。开启后全屏通知权限已被 system_server 侧置为忽略，不再弹出
     *   全屏通话页，气泡是唯一入口，点气泡走通知自己的 contentIntent 进入通话界面。
     * - 分组汇总通知不生成气泡。
     * - 常驻（ONGOING）通知不生成气泡。通话通知通常也是 ONGOING，来电放行时不按这一条排除。
     */
    fun isBubbleEligible(
        isCall: Boolean,
        takeoverFullscreen: Boolean,
        isGroupSummary: Boolean,
        isOngoing: Boolean,
    ): Boolean {
        if (isCall && !takeoverFullscreen) return false
        if (isGroupSummary) return false
        if (!isCall && isOngoing) return false
        return true
    }

    /**
     * 一条通知到达后的接管结论。
     *
     * 气泡通知关闭、只剩滚动通知或只接管来电时同样接收通知。「接管全屏」不受「应用范围」名单约束：
     * 被拦下的全屏通知（来电、邀请等）一律以气泡呈现，否则未进入名单的应用只剩响铃，屏幕上没有任何提示。
     *
     * @param bubbleActive 气泡通知是否开启。
     * @param tickerActive 滚动通知是否开启。
     * @param callTakeover 「来电通知」接管开启，且本条是通话通知。
     * @param eligible 通知形态允许生成气泡，见 [isBubbleEligible]。
     * @param takeoverApplies 模块是否接管该来源应用的来电（只接管第三方应用）；只在 [callTakeover] 为真时读取。
     * @param acceptsBubble 该来源应用在「应用范围」名单内；只在 [bubbleActive] 为真时读取。
     * @param suppressionReason 免打扰的原因码，未拦截时为 null；只在 [callTakeover] 为假时读取。
     */
    fun decide(
        bubbleActive: Boolean,
        tickerActive: Boolean,
        callTakeover: Boolean,
        eligible: Boolean,
        takeoverApplies: () -> Boolean,
        acceptsBubble: () -> Boolean,
        suppressionReason: () -> String?,
    ): BubblePostVerdict {
        if (!bubbleActive && !tickerActive && !callTakeover) return BubblePostVerdict.Drop
        if (!eligible) return BubblePostVerdict.Drop
        val fullscreenTakeover = callTakeover && takeoverApplies()
        val wantsBubble = (bubbleActive && acceptsBubble()) || fullscreenTakeover
        if (!wantsBubble && !tickerActive) return BubblePostVerdict.Drop
        if (!callTakeover) {
            suppressionReason()?.let { return BubblePostVerdict.Suppressed(it) }
        }
        return BubblePostVerdict.Handle(wantsBubble = wantsBubble, wantsTicker = tickerActive)
    }
}

/**
 * 气泡通知名单的列表规则：「添加应用」弹层的候选过滤与排序、分身序号。
 *
 * 规则只接收字段取值函数，不接收应用条目类型：条目类型带有图标位图，属于功能实现层，
 * logic/ 引用它会使依赖方向反转。
 */
internal object BubbleScreenListRules {
    /**
     * 主应用候选：剔除模块自身；关键字为空时全部保留，否则按名称或包名忽略大小写匹配；结果按名称排序。
     */
    fun <T> mainCandidates(
        apps: List<T>,
        query: String,
        pkg: (T) -> String,
        title: (T) -> String,
    ): List<T> =
        apps
            .filter { pkg(it) != KnownPackages.MODULE }
            .filter {
                query.isBlank() ||
                    title(it).contains(query, ignoreCase = true) ||
                    pkg(it).contains(query, ignoreCase = true)
            }
            .sortedBy(title)

    /** 分身候选：关键字为空时全部保留，否则按标签或包名忽略大小写匹配；结果先按标签、再按用户排序。 */
    fun <T> cloneCandidates(
        clones: List<T>,
        query: String,
        packageName: (T) -> String,
        label: (T) -> String,
        userId: (T) -> Int,
    ): List<T> =
        clones
            .filter {
                query.isBlank() ||
                    label(it).contains(query, ignoreCase = true) ||
                    packageName(it).contains(query, ignoreCase = true)
            }
            .sortedWith(compareBy(label, userId))

    /**
     * 分身序号：同一包名内按用户排序后从 1 编号，键为分身标识。
     *
     * 应用名单的分身角标与「添加应用」弹层的分身角标、分身名称都取这一序号，两处的编号因此一致。
     */
    fun <T> cloneIndexByKey(
        clones: List<T>,
        packageName: (T) -> String,
        userId: (T) -> Int,
        key: (T) -> String,
    ): Map<String, Int> =
        clones
            .groupBy(packageName)
            .flatMap { (_, group) ->
                group.sortedBy(userId).mapIndexed { index, clone ->
                    key(clone) to (index + 1)
                }
            }
            .toMap()
}

/**
 * 设置变更后气泡通知队列的保留判定。
 */
internal object BubbleSettingsRules {
    /**
     * 设置变更后队列中的条目是否仍然保留，按条目类型分流。
     *
     * 气泡通知失效（模块总开关关闭）时，「来电通知」接管的通话气泡与即时建议仍然保留：前者按设计不受
     * 「应用范围」名单约束，后者是与气泡通知并列的独立功能，只是复用了气泡窗口。
     *
     * @param suggestionType 即时建议的类型（建议 id 冒号之前的部分）；普通通知与通话为 null。
     * @param takeoverApplies 「来电通知」接管是否开启。
     * @param suggestionsActive 即时建议总开关。
     * @param suggestionEnabled 某一类即时建议的开关；只为即时建议读取。
     * @param bubbleAccepts 条目在当前设置下仍被气泡通知接纳（含气泡通知总闸）；只为普通通知读取。
     */
    fun keepsAfterSettingsChange(
        isCall: Boolean,
        suggestionType: String?,
        takeoverApplies: Boolean,
        suggestionsActive: Boolean,
        suggestionEnabled: (String) -> Boolean,
        bubbleAccepts: () -> Boolean,
    ): Boolean =
        when {
            isCall -> takeoverApplies
            suggestionType != null -> suggestionsActive && suggestionEnabled(suggestionType)
            else -> bubbleAccepts()
        }
}

/**
 * 气泡窗口的停留参数。
 *
 * @property seconds 停留秒数；[BubbleTimeoutRules.NO_TIMEOUT_SECONDS] 表示不计时。
 * @property dim 到点后是否变暗留置。
 * @property dismiss 到点后是否直接收起（否则贴边收起）。
 * @property notice 只通知：窗口不接收触摸，到点直接消失。
 */
internal data class BubbleTimeoutPlan(
    val seconds: Int,
    val dim: Boolean,
    val dismiss: Boolean = false,
    val notice: Boolean = false,
)

/**
 * 气泡的停留与到点收起判定。
 *
 * 气泡通知与即时建议使用「气泡停留」里的设置；通话类通知与常驻建议的生命周期由自身决定，不参与停留计时。
 */
internal object BubbleTimeoutRules {
    /** 不计时：气泡不会到点。 */
    const val NO_TIMEOUT_SECONDS = 0

    /**
     * 「只通知」是否作用于该条目。
     *
     * 「只通知」只作用于真正的气泡通知。即时建议的作用在于点击即执行（常亮、复制、打开手电筒），
     * 窗口设为不接收触摸等于使其失效；通话气泡必须可点、可接。两者都不受「只通知」影响。
     */
    fun noticeOnly(noticeOnlySetting: Boolean, isSuggestion: Boolean, isCall: Boolean): Boolean =
        noticeOnlySetting && !isSuggestion && !isCall

    /**
     * 条目的停留参数。
     *
     * - 通话类通知与常驻建议（-1，仅手电筒）不计时：通话在接听、挂断或移除时收走；常驻建议只在关灯
     *   （torchCallback 触发 dismissSuggestion）或用户划掉时收回，到点收起会让关灯入口在手电仍亮时消失。
     * - 锁屏或息屏时不计时：气泡留在原位，屏幕点亮后重新按设置计时。
     * - 「只通知」下即使「到点自动收起」关闭也照常计时并到点消失：该气泡既不接收触摸也无法拖动，
     *   没有到点处理将永久残留。
     * - 其余情况按「气泡停留」的设置计时，到点后贴边收起或变暗留置。
     *
     * @param deviceLocked 设备是否锁屏；来电与常驻建议提前返回，轮到锁屏判定时才读取。
     */
    fun timeoutFor(
        isCall: Boolean,
        keepsUntilDismissed: Boolean,
        noticeOnly: Boolean,
        deviceLocked: () -> Boolean,
        screenInteractive: Boolean,
        autoDismiss: Boolean,
        timeoutSeconds: Int,
        dimOnTimeout: Boolean,
        dismissOnTimeout: Boolean,
    ): BubbleTimeoutPlan {
        if (isCall) return BubbleTimeoutPlan(NO_TIMEOUT_SECONDS, false)
        if (keepsUntilDismissed) return BubbleTimeoutPlan(NO_TIMEOUT_SECONDS, false)
        if (deviceLocked() || !screenInteractive) {
            return BubbleTimeoutPlan(NO_TIMEOUT_SECONDS, false, notice = noticeOnly)
        }
        if (!autoDismiss && !noticeOnly) return BubbleTimeoutPlan(NO_TIMEOUT_SECONDS, false)
        return BubbleTimeoutPlan(
            timeoutSeconds,
            dimOnTimeout && !noticeOnly,
            dismissOnTimeout || noticeOnly,
            noticeOnly,
        )
    }

    /**
     * 视图到点时是否允许自发收起。
     *
     * 屏幕暂停时不允许收起。「只通知」的气泡既不接收触摸也无法拖动，一旦错过到点就再也无法收回，
     * 因此即使「到点自动收起」关闭，只通知的队首到点也照常收起；[headNoticeOnly] 按队首实时求值，
     * 设置中途切换也能跟上。
     */
    fun autoDismissAllowed(autoDismiss: Boolean, headNoticeOnly: Boolean, screenSuspended: Boolean): Boolean =
        (autoDismiss || headNoticeOnly) && !screenSuspended
}
