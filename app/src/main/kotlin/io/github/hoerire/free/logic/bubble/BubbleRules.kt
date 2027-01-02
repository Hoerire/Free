package io.github.hoerire.free.logic.bubble

import io.github.hoerire.free.config.KnownPackages
import java.util.Locale
import kotlin.math.abs

// 气泡通知：来电音频、去重窗口、安装重试、落地、接管、屏幕列表、设置、超时与打开顺序规则。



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
     * 只用于已识别的通话。全屏、横幅和新气泡共用此准入，不走普通名单兜底。
     * 必须明确未锁屏；息屏不是锁屏证据。查询失败时保留系统提示，不影响已有通话气泡。
     */
    fun shouldTakeOverCall(
        enabled: Boolean,
        packageName: String?,
        hostPackage: String?,
        isGroupSummary: Boolean,
        isLocked: () -> Boolean?,
        isThirdParty: () -> Boolean,
    ): Boolean {
        if (!enabled || isGroupSummary || packageName.isNullOrBlank() || hostPackage.isNullOrBlank() ||
            isIgnoredSource(packageName, hostPackage)
        ) return false
        return runCatching { isLocked() == false && isThirdParty() }.getOrDefault(false)
    }

    /**
     * 通知形态是否允许生成气泡。
     *
     * - 通话通知需开启「来电通知」；全屏、横幅与气泡另按 [shouldTakeOverCall] 判断是否接管。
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
     * - 即时建议不贴边：到点直接收起。开启「变暗留置」时也不原地变暗，否则气泡会在原位一直残留。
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
        isSuggestion: Boolean = false,
    ): BubbleTimeoutPlan {
        if (isCall) return BubbleTimeoutPlan(NO_TIMEOUT_SECONDS, false)
        if (keepsUntilDismissed) return BubbleTimeoutPlan(NO_TIMEOUT_SECONDS, false)
        if (deviceLocked() || !screenInteractive) {
            return BubbleTimeoutPlan(NO_TIMEOUT_SECONDS, false, notice = noticeOnly)
        }
        if (!autoDismiss && !noticeOnly) return BubbleTimeoutPlan(NO_TIMEOUT_SECONDS, false)
        // 即时建议不贴边，变暗留置对它没有可停留的位置：到点直接收起，避免原地变暗后一直残留。
        return BubbleTimeoutPlan(
            timeoutSeconds,
            dimOnTimeout && !noticeOnly && !isSuggestion,
            dismissOnTimeout || noticeOnly || isSuggestion,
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

/**
 * 气泡点开后可用的一种打开入口。
 *
 * 入口只作为顺序表里的标识。取值、拼 Intent 与调用宿主依赖 Android 运行时，
 * 由 `bubble/coordinator/BubbleCoordinator.kt` 中的 `BubbleLauncher` 按入口逐项执行。
 */
internal enum class BubbleOpenStep {
    /** 分身深链：取回通知自己的原始 Intent，在分身用户上下文里重建后发送。 */
    CLONE_DEEP_LINK,

    /** 厂商小窗入口：目标用户直接交给宿主，分身气泡以小窗打开。 */
    ZOOM_WINDOW,

    /** 目标用户的 PendingIntent：带多应用标记与「模块代发、保持原样」标记（`EXTRA_SKIP_ZOOM`）。 */
    PENDING_INTENT_AS_USER,

    /** 在目标用户上下文里显式启动。 */
    USER_CONTEXT,

    /** LauncherApps 启动主 Activity。 */
    MAIN_ACTIVITY,

    /** 通知自带的 contentIntent。 */
    CONTENT_INTENT,
}

/**
 * 气泡点开后的打开顺序：分身与主应用各有一张有序的入口表，依次尝试，任一入口成功即结束。
 *
 * 顺序属于判断，写在这里并由单测固定；各入口的执行依赖 Android 运行时，留在 `BubbleLauncher`。
 * 调整顺序只改入口表，入口的实现不动。
 *
 * - 分身先走通知自己的深链：点气泡与在通知中心点同一条通知落到同一个页面。
 * - 深链取不到时先走厂商小窗入口，目标用户直接交给宿主，分身气泡以小窗打开；
 *   目标用户的 PendingIntent 只是小窗入口不可用时的退路，必须排在它之后。
 * - 分身通知的 contentIntent 由主用户实例签发，发送后会落回主应用，因此排最后。
 * - 主应用先走通知自带的 contentIntent，取不到时才依次退到目标用户上下文与 LauncherApps。
 */
internal object BubbleOpenRules {
    /** 分身应用的打开顺序。 */
    val CLONE_STEPS: List<BubbleOpenStep> =
        listOf(
            BubbleOpenStep.CLONE_DEEP_LINK,
            BubbleOpenStep.ZOOM_WINDOW,
            BubbleOpenStep.PENDING_INTENT_AS_USER,
            BubbleOpenStep.USER_CONTEXT,
            BubbleOpenStep.MAIN_ACTIVITY,
            BubbleOpenStep.CONTENT_INTENT,
        )

    /** 主应用（非分身）的打开顺序。 */
    val NON_CLONE_STEPS: List<BubbleOpenStep> =
        listOf(
            BubbleOpenStep.CONTENT_INTENT,
            BubbleOpenStep.USER_CONTEXT,
            BubbleOpenStep.MAIN_ACTIVITY,
        )

    /** 按身份取打开顺序：分身用 [CLONE_STEPS]，否则用 [NON_CLONE_STEPS]。 */
    fun steps(isClone: Boolean): List<BubbleOpenStep> = if (isClone) CLONE_STEPS else NON_CLONE_STEPS

    /**
     * 按身份对应的顺序依次尝试打开，任一入口成功立即返回 true，其后的入口不再尝试。
     *
     * @param attempt 执行一个入口并返回是否已打开；只在轮到该入口时调用，未轮到的入口不产生任何宿主读取。
     *   入口抛出的异常原样向上传递，这里不捕获：各入口的捕获范围只由入口自己决定。
     * @return 是否已打开；全部入口都未打开时为 false，由调用方记录打开失败的日志。
     */
    fun open(isClone: Boolean, attempt: (BubbleOpenStep) -> Boolean): Boolean {
        for (step in steps(isClone)) {
            if (attempt(step)) return true
        }
        return false
    }
}

// 气泡浮层：曲线动效、几何计算、手势判定与权限规则。


/** 落地回弹在某一进度对应的帧：静止，或一段幅度为 [amplitude] 的形变。 */
internal sealed interface BubbleSurfaceLandingFrame {
    data object Rest : BubbleSurfaceLandingFrame

    /** [progress] 为该段形变内的进度（0–1）；[amplitude] 为 1 表示完整幅度，0.68 表示落地后的余震。 */
    data class Bounce(val progress: Float, val amplitude: Float) : BubbleSurfaceLandingFrame
}

/** 图标切换在某一进度下，出场与入场图标各自的不透明度与缩放。 */
internal data class BubbleSurfaceIconCrossfade(
    val outgoingAlpha: Float,
    val outgoingScale: Float,
    val incomingAlpha: Float,
    val incomingScale: Float,
)

/** 贴边呼吸在某一进度下视图的不透明度与缩放。 */
internal data class BubbleSurfaceDockBreathFrame(
    val alpha: Float,
    val scaleX: Float,
    val scaleY: Float,
)

/**
 * 气泡动效的进度换算：缓动曲线，以及色散、呼吸、落地回弹、图标与未读数量徽标过渡在各进度下的取值。
 *
 * 只做数值换算，不接触视图：驱动动效的一方把进度交给这里，再把结果写到视图的不透明度与缩放上。
 */
internal object BubbleSurfaceCurves {
    /** 浮动状态下的不透明度。 */
    const val FLOATING_ALPHA = 1f

    /** 贴边状态下的不透明度。 */
    const val DOCKED_ALPHA = 0.5f

    /** 变暗留置的不透明度。 */
    const val TIMEOUT_DIM_ALPHA = 0.35f

    /** 色散碎片的数量：按 30° 均分一圈。 */
    const val BURST_FRAGMENT_COUNT = 12

    /** 原地呼吸一个周期的时长（毫秒）。 */
    const val BREATHING_PERIOD_MS = 4200L

    /** 色散时气泡主体开始淡出的进度。 */
    private const val BURST_FADE_START = 0.18f

    /** 淡出跨越的进度长度：0.18 起淡出，0.80 淡尽。 */
    private const val BURST_FADE_SPAN = 0.62f

    /** 色散时气泡主体的鼓起幅度。 */
    private const val BURST_SCALE_AMOUNT = 0.18f

    /** 鼓起回落的进度终点。 */
    private const val BURST_SCALE_END = 0.7f

    /** 碎片开始出现的进度。 */
    private const val BURST_FRAGMENT_START = 0.12f

    /** 碎片飞行跨越的进度长度：0.12 出现，1.0 飞尽。 */
    private const val BURST_FRAGMENT_SPAN = 0.88f

    /** 碎片的不透明度上限（0–255）。 */
    private const val BURST_FRAGMENT_ALPHA = 210f

    private const val BURST_FRAGMENT_ANGLE_STEP_DEG = 30f

    /** 序号为奇数的碎片额外偏转的角度。 */
    private const val BURST_FRAGMENT_ANGLE_STAGGER_DEG = 8f

    private const val BURST_FRAGMENT_BASE_DISTANCE_DP = 18f

    private const val BURST_FRAGMENT_TRAVEL_DP = 24f

    private const val BURST_FRAGMENT_DISTANCE_STEP_DP = 2f

    private const val BURST_FRAGMENT_BASE_RADIUS_DP = 1.8f

    /** 原地呼吸的缩放幅度（正负各 2%）。 */
    private const val BREATHING_SCALE_AMOUNT = 0.02f

    private const val DOCK_BREATH_ALPHA_SWING = 0.15f

    private const val DOCK_BREATH_SCALE_AMOUNT = 0.055f

    private const val DOCK_BREATH_STRETCH = 0.018f

    /** 落地回弹的主回弹段终点。 */
    private const val LANDING_MAIN_END = 0.45f

    /** 余震段的起点、跨度与幅度。 */
    private const val LANDING_ECHO_START = 0.52f
    private const val LANDING_ECHO_SPAN = 0.39f
    private const val LANDING_ECHO_END = 0.91f
    private const val LANDING_ECHO_AMPLITUDE = 0.68f

    /** 图标切换过程中两张图标缩放的最小值。 */
    private const val ICON_TRANSITION_MIN_SCALE = 0.78f

    /** 未读数量徽标在展开、收起过渡中允许的最大缩放。 */
    private const val STACK_BADGE_MAX_SCALE = 1.18f

    fun clamp(value: Float, min: Float, max: Float): Float =
        Math.max(min, Math.min(max, value))

    fun lerp(start: Float, end: Float, progress: Float): Float =
        start + (end - start) * progress

    /** 两端速度为零的插值。 */
    fun smooth(progress: Float): Float {
        val value = clamp(progress, 0f, 1f)
        return value * value * (3f - 2f * value)
    }

    /** 先向反方向回拉再到位的缓动：未读数量徽标展开时使用。 */
    fun backIn(value: Float): Float {
        val tension = 1.35f
        return value * value * ((tension + 1f) * value - tension)
    }

    /** 越过终值后回落的缓动：未读数量徽标收起时使用。 */
    fun backOut(value: Float): Float {
        val tension = 1.55f
        val shifted = value - 1f
        return 1f + shifted * shifted * ((tension + 1f) * shifted + tension)
    }

    /** 常态不透明度：浮动为 1，贴边为 0.5。 */
    fun restingAlpha(docked: Boolean): Float =
        if (docked) DOCKED_ALPHA else FLOATING_ALPHA

    /** 色散时气泡主体的不透明度。 */
    fun burstAlpha(progress: Float): Float =
        clamp(1f - Math.max(0f, progress - BURST_FADE_START) / BURST_FADE_SPAN, 0f, 1f)

    /** 色散时气泡主体的缩放：先鼓起，进度到 0.7 时回落。 */
    fun burstScale(progress: Float): Float =
        1f + BURST_SCALE_AMOUNT *
            Math.sin(Math.PI * Math.min(1f, progress / BURST_SCALE_END).toDouble()).toFloat()

    /** 碎片的飞行进度（0–1）。 */
    fun burstFragmentProgress(progress: Float): Float =
        clamp((progress - BURST_FRAGMENT_START) / BURST_FRAGMENT_SPAN, 0f, 1f)

    /** 碎片的不透明度（0–255），随飞行进度线性淡出。 */
    fun burstFragmentAlpha(fragmentProgress: Float): Int =
        Math.round(BURST_FRAGMENT_ALPHA * (1f - fragmentProgress))

    /** 第 [index] 个碎片的方向（弧度）：按 30° 均分一圈，序号为奇数的碎片再偏转 8°。 */
    fun burstFragmentAngleRadians(index: Int): Double =
        Math.toRadians(
            (index * BURST_FRAGMENT_ANGLE_STEP_DEG +
                (index % 2) * BURST_FRAGMENT_ANGLE_STAGGER_DEG).toDouble(),
        )

    /** 第 [index] 个碎片离气泡中心的距离（dp），随飞行进度外扩。 */
    fun burstFragmentDistanceDp(fragmentProgress: Float, index: Int): Float =
        BURST_FRAGMENT_BASE_DISTANCE_DP + BURST_FRAGMENT_TRAVEL_DP * fragmentProgress +
            index % 3 * BURST_FRAGMENT_DISTANCE_STEP_DP

    /** 第 [index] 个碎片的半径（dp）。 */
    fun burstFragmentRadiusDp(index: Int): Float =
        BURST_FRAGMENT_BASE_RADIUS_DP + index % 3

    /** 原地呼吸一个完整周期的相位终点（弧度）。 */
    fun breathingPhaseRange(): Float = (Math.PI * 2.0).toFloat()

    /** 呼吸相位对应的循环进度（0–1）。 */
    fun breathingFrameProgress(phase: Float): Float =
        (phase / breathingPhaseRange()) % 1f

    /** 呼吸相位对应的整体缩放。 */
    fun breathingScale(phase: Float): Float =
        1f + BREATHING_SCALE_AMOUNT * Math.sin(phase.toDouble()).toFloat()

    /** 贴边呼吸在 [progress] 处的一帧；[dimmed] 为 true 时以变暗留置的不透明度为基准。 */
    fun dockBreathFrame(progress: Float, dimmed: Boolean): BubbleSurfaceDockBreathFrame {
        val wave = Math.sin(progress * Math.PI).toFloat()
        val baseAlpha = if (dimmed) TIMEOUT_DIM_ALPHA else DOCKED_ALPHA
        val scale = 1f - wave * DOCK_BREATH_SCALE_AMOUNT
        return BubbleSurfaceDockBreathFrame(
            alpha = baseAlpha - wave * DOCK_BREATH_ALPHA_SWING,
            scaleX = scale,
            scaleY = scale + wave * DOCK_BREATH_STRETCH,
        )
    }

    /**
     * 落地回弹在 [progress] 处的帧。
     *
     * 一个周期依次为：主回弹（0–0.45）、静止、余震（0.52–0.91，幅度 0.68）、静止。
     */
    fun landingFrame(progress: Float): BubbleSurfaceLandingFrame = when {
        progress < LANDING_MAIN_END ->
            BubbleSurfaceLandingFrame.Bounce(progress / LANDING_MAIN_END, 1f)
        progress < LANDING_ECHO_START -> BubbleSurfaceLandingFrame.Rest
        progress < LANDING_ECHO_END ->
            BubbleSurfaceLandingFrame.Bounce(
                (progress - LANDING_ECHO_START) / LANDING_ECHO_SPAN,
                LANDING_ECHO_AMPLITUDE,
            )
        else -> BubbleSurfaceLandingFrame.Rest
    }

    /** 图标切换在 [progress] 处的交叉淡化：出场图标缩小淡出，入场图标放大淡入。 */
    fun iconCrossfade(progress: Float): BubbleSurfaceIconCrossfade {
        val eased = smooth(progress)
        return BubbleSurfaceIconCrossfade(
            outgoingAlpha = 1f - eased,
            outgoingScale = lerp(1f, ICON_TRANSITION_MIN_SCALE, eased),
            incomingAlpha = eased,
            incomingScale = lerp(ICON_TRANSITION_MIN_SCALE, 1f, eased),
        )
    }

    /**
     * 未读数量徽标在展开、收起过渡中某一进度下的缩放。
     *
     * @param start 过渡开始时的缩放。
     * @param expanded 为 true 表示展开（徽标缩到 0），为 false 表示收起（徽标回到 1）。
     */
    fun stackBadgeScale(start: Float, expanded: Boolean, progress: Float): Float {
        val curve = if (expanded) backIn(progress) else backOut(progress)
        return clamp(lerp(start, if (expanded) 0f else 1f, curve), 0f, STACK_BADGE_MAX_SCALE)
    }
}

/** 拖动松手后的去向。 */
internal sealed interface BubbleSurfaceDragLanding {
    /** 窗口已落到屏幕下缘的收起带内：气泡向下收起。 */
    data object DismissToBottom : BubbleSurfaceDragLanding

    /** 吸附到 [edge] 一侧：-1 为左，1 为右。 */
    data class Dock(val edge: Int) : BubbleSurfaceDragLanding

    /** 留在浮动位置。 */
    data object StayFloating : BubbleSurfaceDragLanding
}

/** 图片按原比例放进方框后的像素边界。 */
internal data class BubbleSurfacePixelBounds(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
)

/** 窗口左上角在屏幕上的可取范围（像素，闭区间）。 */
internal data class BubbleSurfaceWindowRange(
    val visibleLeft: Int,
    val visibleRight: Int,
    val safeTop: Int,
    val safeBottom: Int,
)

/** 窗口位置换算出的百分比落点，供持久化。 */
internal data class BubbleSurfacePositionPercent(val x: Int, val y: Int)

/** 应用角标圆心相对气泡中心的单位方向。 */
internal data class BubbleSurfaceBadgeDirection(val x: Float, val y: Float)

/**
 * 气泡的几何换算：窗口落点、可取范围、拖动与输入法避让的位置，以及角标与图片的边界。
 *
 * 输入输出一律为像素；dp 阈值经 [dpToPx] 按密度换算，换算点与调用方一致，结果才与绘制尺寸对齐。
 */
internal object BubbleSurfaceGeometry {
    /** 窗口与屏幕左右、上侧的最小留白（dp）。 */
    const val SCREEN_MARGIN_DP = 8f

    /** 窗口与屏幕下侧的最小留白（dp）。 */
    const val SCREEN_BOTTOM_MARGIN_DP = 12f

    /** 屏幕下缘收起带的高度（dp）：窗口纵坐标进入 safeBottom 以上这一段即收起。 */
    const val BOTTOM_DISMISS_BAND_DP = 52f

    /** 避让输入法时窗口与面板上沿的间距（dp）。 */
    const val IME_GAP_DP = 12f

    /** 输入法面板高度超过该值（dp）才视为已弹出。 */
    const val IME_VISIBLE_MIN_DP = 48f

    private const val PERCENT_MAX = 100f

    /** dp 换算为像素，四舍五入。 */
    fun dpToPx(dp: Float, density: Float): Int = Math.round(dp * density)

    /**
     * 窗口左上角的可取范围：扣除系统栏、刘海与四周留白。
     *
     * 横向两端各留 [SCREEN_MARGIN_DP]，下侧留 [SCREEN_BOTTOM_MARGIN_DP]，气泡整体因此不会被系统栏或屏幕下缘遮住。
     */
    fun windowRange(
        displayWidth: Int,
        displayHeight: Int,
        insetLeft: Int,
        insetRight: Int,
        insetTop: Int,
        insetBottom: Int,
        windowSize: Int,
        density: Float,
    ): BubbleSurfaceWindowRange {
        val margin = dpToPx(SCREEN_MARGIN_DP, density)
        return BubbleSurfaceWindowRange(
            visibleLeft = insetLeft + margin,
            visibleRight = displayWidth - insetRight - windowSize - margin,
            safeTop = insetTop + margin,
            safeBottom = displayHeight - insetBottom - windowSize -
                dpToPx(SCREEN_BOTTOM_MARGIN_DP, density),
        )
    }

    /** 落点范围长度：右端不小于左端时取两端之差，否则为 0。 */
    fun rangeLength(start: Int, end: Int): Int = Math.max(0, end - start)

    /** 按百分比换算窗口原点：范围起点加偏移，百分比不设限。 */
    fun percentOrigin(rangeStart: Int, range: Int, percent: Int): Int =
        rangeStart + Math.round(range * percent / 100f)

    /** 按已保存的百分比换算窗口原点：百分比先收口到 0–100，越界的旧值不会把气泡放到范围之外。 */
    fun clampedPercentOrigin(rangeStart: Int, range: Int, percent: Int): Int =
        rangeStart + Math.round(range * clampPercent(percent) / 100f)

    private fun clampPercent(percent: Int): Float =
        BubbleSurfaceCurves.clamp(percent.toFloat(), 0f, PERCENT_MAX)

    /** 窗口位置对应的百分比落点：横坐标先收口到可取范围，纵坐标按原值换算。 */
    fun positionPercent(windowX: Int, windowY: Int, range: BubbleSurfaceWindowRange): BubbleSurfacePositionPercent {
        val rangeX = Math.max(1f, (range.visibleRight - range.visibleLeft).toFloat())
        val rangeY = Math.max(1f, (range.safeBottom - range.safeTop).toFloat())
        val clampedX = BubbleSurfaceCurves.clamp(
            windowX.toFloat(),
            range.visibleLeft.toFloat(),
            range.visibleRight.toFloat(),
        )
        return BubbleSurfacePositionPercent(
            x = Math.round((clampedX - range.visibleLeft) / rangeX * 100f),
            y = Math.round((windowY - range.safeTop) / rangeY * 100f),
        )
    }

    /** 收口到闭区间后取整：窗口坐标落回可取范围。 */
    fun clampToInt(value: Int, min: Int, max: Int): Int =
        Math.round(BubbleSurfaceCurves.clamp(value.toFloat(), min.toFloat(), max.toFloat()))

    /** 拖动中的窗口横坐标：最多移出屏幕半个窗口，窗口中心不超出屏幕。 */
    fun dragX(downWindowX: Int, distanceX: Float, windowSize: Int, screenWidth: Int): Int =
        Math.round(
            BubbleSurfaceCurves.clamp(
                downWindowX + distanceX,
                -windowSize / 2f,
                screenWidth - windowSize / 2f,
            ),
        )

    /** 拖动中的窗口纵坐标：限制在可取范围内。 */
    fun dragY(downWindowY: Int, distanceY: Float, safeTop: Int, safeBottom: Int): Int =
        Math.round(
            BubbleSurfaceCurves.clamp(downWindowY + distanceY, safeTop.toFloat(), safeBottom.toFloat()),
        )

    /** 以中心为锚缩放时窗口原点的偏移：边长变化量的一半。 */
    fun centeredResizeOffset(previousSize: Int, nextSize: Int): Int = (nextSize - previousSize) / 2

    /** 收起带的上界：窗口纵坐标不小于该值即判定为拖到屏幕下缘。 */
    fun bottomDismissLimit(safeBottom: Int, density: Float): Int =
        safeBottom - dpToPx(BOTTOM_DISMISS_BAND_DP, density)

    /**
     * 拖动松手后的去向。
     *
     * 收起带的判定先于贴边：窗口同时落在收起带与吸附范围内时按向下收起处理。
     * [releaseEdge] 为按吸附距离算出的边缘，为 null 表示离两侧都远；关闭吸附时即使靠边也留在浮动位置。
     */
    fun dragLanding(
        windowY: Int,
        releaseEdge: Int?,
        dockingAllowed: Boolean,
        bottomDismissLimit: Int,
    ): BubbleSurfaceDragLanding = when {
        windowY >= bottomDismissLimit -> BubbleSurfaceDragLanding.DismissToBottom
        releaseEdge != null && dockingAllowed -> BubbleSurfaceDragLanding.Dock(releaseEdge)
        else -> BubbleSurfaceDragLanding.StayFloating
    }

    /** 输入法面板是否算已弹出：系统报告可见，且高度超过 [IME_VISIBLE_MIN_DP]。 */
    fun isImeVisible(reportedVisible: Boolean, imeInsetBottom: Int, density: Float): Boolean =
        reportedVisible && imeInsetBottom > dpToPx(IME_VISIBLE_MIN_DP, density)

    /** 避让输入法时的窗口纵坐标：不低于面板上沿之上留出间距的位置，且不超出可取范围上界。 */
    fun imeAvoidY(restoreY: Int, imeTop: Int, windowSize: Int, safeTop: Int, density: Float): Int =
        Math.max(safeTop, Math.min(restoreY, imeTop - windowSize - dpToPx(IME_GAP_DP, density)))

    /** 应用角标圆心的方向：把偏移量 [offsetXDp]、[offsetYDp] 归一化为单位向量。 */
    fun badgeDirection(offsetXDp: Float, offsetYDp: Float): BubbleSurfaceBadgeDirection {
        val length = Math.hypot(offsetXDp.toDouble(), offsetYDp.toDouble()).toFloat()
        return BubbleSurfaceBadgeDirection(x = offsetXDp / length, y = offsetYDp / length)
    }

    /** 偏移量在贴边到右侧时取反：角标镜像到靠屏幕内侧的一边，不被屏幕边缘裁掉。 */
    fun mirroredOffset(base: Float, offset: Float, dockedRight: Boolean): Float =
        if (dockedRight) base - offset else base + offset

    /**
     * 图片按原比例放进方框后的边界。
     *
     * 取宽、高两个缩放比例中较小的一个，图片才不会被拉伸；没有固有尺寸的图片直接填满方框。
     */
    fun fittedBounds(
        intrinsicWidth: Int,
        intrinsicHeight: Int,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
    ): BubbleSurfacePixelBounds {
        if (intrinsicWidth <= 0 || intrinsicHeight <= 0) {
            return BubbleSurfacePixelBounds(
                left = Math.round(left),
                top = Math.round(top),
                right = Math.round(right),
                bottom = Math.round(bottom),
            )
        }
        val boxWidth = right - left
        val boxHeight = bottom - top
        val scale = Math.min(boxWidth / intrinsicWidth, boxHeight / intrinsicHeight)
        val drawWidth = intrinsicWidth * scale
        val drawHeight = intrinsicHeight * scale
        val centerX = (left + right) / 2f
        val centerY = (top + bottom) / 2f
        return BubbleSurfacePixelBounds(
            left = Math.round(centerX - drawWidth / 2f),
            top = Math.round(centerY - drawHeight / 2f),
            right = Math.round(centerX + drawWidth / 2f),
            bottom = Math.round(centerY + drawHeight / 2f),
        )
    }
}

/** 抬手时按位移识别出的甩动。 */
internal sealed interface BubbleSurfaceSwipe {
    /** 横向甩动：吸附到 [edge] 一侧，-1 为左，1 为右。 */
    data class ToEdge(val edge: Int) : BubbleSurfaceSwipe

    /** 纵向甩动：[up] 为 true 表示上滑。 */
    data class Vertical(val up: Boolean) : BubbleSurfaceSwipe
}

/**
 * 气泡触摸手势的分类：何时开始拖动、长按后的上滑是否展开、抬手属于甩动还是普通拖动。
 *
 * 只做阈值判定，不读取事件与窗口状态；位移以像素传入，dp 阈值按密度换算。
 */
internal object BubbleSurfaceGestureRules {
    /** 长按判定延时（毫秒）。 */
    const val LONG_PRESS_DELAY_MS = 450L

    /** 长按后转为展开排队所需的上滑位移（dp）。 */
    const val EXPAND_SWIPE_DP = 22f

    /** 展开上滑的纵向占比：纵向位移须超过横向位移的该倍数。 */
    private const val EXPAND_VERTICAL_RATIO = 1.15f

    /** 快速甩动判定：从按下到抬手的最大时长（毫秒）。 */
    const val FLICK_MAX_MS = 220L

    /** 快速甩动判定：纵向位移至少这么多 dp 才算甩动，而不是拖动。 */
    const val FLICK_MIN_DP = 80f

    /** 快速甩动的纵向占比：纵向位移须超过横向位移的该倍数。 */
    private const val FLICK_VERTICAL_RATIO = 1.25f

    /** 快速下甩收起：最短下滑行程与最低纵向速度（dp/秒），两者同时满足才收起。 */
    const val QUICK_DISMISS_MIN_DP = 40f
    const val QUICK_DISMISS_MIN_VELOCITY = 450f

    /** 下甩方向的宽容量：相比刻意的上甩与横甩更宽松，斜向甩动同样生效。 */
    const val QUICK_DISMISS_VERTICAL_RATIO = 1.15f

    /** 未拖动时抬手，位移任一方向超过该值（dp）才按甩动处理。 */
    const val SWIPE_THRESHOLD_DP = 38f

    /** 位移是否超过系统触摸阈值：超过即开始拖动。 */
    fun isDragStart(distanceX: Float, distanceY: Float, touchSlopPx: Int): Boolean =
        distanceX * distanceX + distanceY * distanceY > touchSlopPx * touchSlopPx

    /** 按下点是否落在气泡的圆形触摸区内；[touchRadiusPx] 为核心半径加点按余量。 */
    fun isInsideTouchRadius(dx: Float, dy: Float, touchRadiusPx: Float): Boolean =
        dx * dx + dy * dy <= touchRadiusPx * touchRadiusPx

    /** 长按成立后继续上滑：纵向位移超过阈值且明显偏纵向。 */
    fun isExpandSwipe(
        longPressHandled: Boolean,
        dragging: Boolean,
        distanceX: Float,
        distanceY: Float,
        density: Float,
    ): Boolean =
        longPressHandled && !dragging &&
            distanceY < -dpToPx(EXPAND_SWIPE_DP, density) &&
            Math.abs(distanceY) > Math.abs(distanceX) * EXPAND_VERTICAL_RATIO

    /**
     * 拖动抬手是否属于甩动。
     *
     * 属于甩动的有两种：时长、纵向距离与方向都满足阈值的快速纵向甩动；速度快但纵向位移不足
     * 快速甩动阈值的下甩。后者单设速度判据，仍要求明显向下且有一定行程。
     * 只有甩动才恢复拖动前的位置并派发上甩展开或下甩收起；普通拖动（包括慢速下拉）按落点收尾，不会误关气泡。
     */
    fun isReleaseSwipe(
        elapsedMs: Long,
        distanceX: Float,
        distanceY: Float,
        velocityY: Float,
        density: Float,
    ): Boolean =
        isFlick(elapsedMs, distanceX, distanceY, density) ||
            isQuickDown(distanceX, distanceY, velocityY, density)

    private fun isFlick(elapsedMs: Long, distanceX: Float, distanceY: Float, density: Float): Boolean =
        elapsedMs <= FLICK_MAX_MS &&
            Math.abs(distanceY) > dpToPx(FLICK_MIN_DP, density) &&
            Math.abs(distanceY) > Math.abs(distanceX) * FLICK_VERTICAL_RATIO

    private fun isQuickDown(
        distanceX: Float,
        distanceY: Float,
        velocityY: Float,
        density: Float,
    ): Boolean =
        distanceY > dpToPx(QUICK_DISMISS_MIN_DP, density) &&
            Math.abs(distanceY) > Math.abs(distanceX) * QUICK_DISMISS_VERTICAL_RATIO &&
            velocityY >= dpToPx(QUICK_DISMISS_MIN_VELOCITY, density).toFloat()

    /** 未拖动时抬手的甩动方向；两个方向的位移都不足 [SWIPE_THRESHOLD_DP] 时返回 null。 */
    fun swipeOf(distanceX: Float, distanceY: Float, density: Float): BubbleSurfaceSwipe? {
        val threshold = dpToPx(SWIPE_THRESHOLD_DP, density).toFloat()
        if (Math.abs(distanceX) < threshold && Math.abs(distanceY) < threshold) return null
        if (Math.abs(distanceX) > Math.abs(distanceY)) {
            return BubbleSurfaceSwipe.ToEdge(if (distanceX < 0f) -1 else 1)
        }
        return BubbleSurfaceSwipe.Vertical(up = distanceY < 0f)
    }

    private fun dpToPx(dp: Float, density: Float): Int = BubbleSurfaceGeometry.dpToPx(dp, density)
}

/**
 * 气泡在当前状态下允许执行的动作：是否启动停留计时，是否播放常驻动效。
 *
 * 判定只依赖传入的状态事实，不读取视图与窗口；调用方按判定结果启动或停止动效，
 * 收起途中或内容卡展示期间的动效才不会改写视图的透明度与缩放。
 */
internal object BubbleSurfacePermits {
    /** 停留计时是否有效：未被内容卡挂起，且停留时长大于零。 */
    fun hasPendingTimeout(timeoutSuspended: Boolean, timeoutSeconds: Int): Boolean =
        !timeoutSuspended && timeoutSeconds > 0

    /** 气泡是否处于可计时的浮动状态：已挂出、未在收起且未贴边。贴边气泡不计时。 */
    fun isFloatingActive(attached: Boolean, dismissing: Boolean, docked: Boolean): Boolean =
        attached && !dismissing && !docked

    /** 是否启动停留计时：处于可计时的浮动状态，且停留计时有效。 */
    fun mayArmTimeout(
        attached: Boolean,
        dismissing: Boolean,
        docked: Boolean,
        timeoutSuspended: Boolean,
        timeoutSeconds: Int,
    ): Boolean =
        isFloatingActive(attached, dismissing, docked) &&
            hasPendingTimeout(timeoutSuspended, timeoutSeconds)

    /** 视图是否允许播放动效：已挂出、未在收起、未被内容卡要求静止。 */
    fun isMotionAllowed(attached: Boolean, dismissing: Boolean, landingSuppressed: Boolean): Boolean =
        attached && !dismissing && !landingSuppressed

    /** 原地呼吸能否播放：「循环动效」开启，且处于未贴边、未变暗、未拖动、未色散的浮动状态。 */
    fun mayBreathe(
        continuousMotion: Boolean,
        attached: Boolean,
        dismissing: Boolean,
        landingSuppressed: Boolean,
        docked: Boolean,
        dimmed: Boolean,
        dragging: Boolean,
        bursting: Boolean,
    ): Boolean =
        continuousMotion &&
            isMotionAllowed(attached, dismissing, landingSuppressed) &&
            !docked && !dimmed && !dragging && !bursting

    /** 落地回弹结束后是否接着安排下一轮：条件与原地呼吸相同，但不看拖动与色散。 */
    fun mayRepeatLanding(
        continuousMotion: Boolean,
        attached: Boolean,
        dismissing: Boolean,
        landingSuppressed: Boolean,
        docked: Boolean,
        dimmed: Boolean,
    ): Boolean =
        continuousMotion &&
            isMotionAllowed(attached, dismissing, landingSuppressed) &&
            !docked && !dimmed
}

// 通知预览：锚定几何、尺寸度量、动效、定位、文本适配、时序与规则。


/** 展开、收回过程中某一进度对应的窗口位置与大小（像素）。 */
internal data class NotificationPreviewWindowFrame(
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int,
)

/** 楔形裁剪的三角形，三个顶点依次相连（像素）。 */
internal data class NotificationPreviewTriangle(
    val x1: Float,
    val y1: Float,
    val x2: Float,
    val y2: Float,
    val x3: Float,
    val y3: Float,
)

/**
 * 气泡通知内容卡贴着气泡展开、收回时的几何换算：窗口边界随进度在锚点与落点之间变化，
 * 以及靠气泡一侧由尖楔形过渡成完整面板所用的裁剪三角形。
 *
 * 离气泡远的一边、近的一边与其余两边的进度各不相同：远端先动、近端后动，内容卡看起来是从气泡里被拉出来，
 * 而不是整块面板平移。
 */
internal object NotificationPreviewAnchoredGeometry {
    /** 形状进度达到该值即视为完整面板，不再裁剪。 */
    private const val MORPH_DONE = 0.999f

    /**
     * 某一进度下的窗口位置与大小。
     *
     * [releasing] 为 true 表示展开：四条边从锚点（[anchorX]，[anchorY]）伸向 [target]；
     * 为 false 表示收回：四条边从 [target] 收回锚点。离锚点所在一侧最远的边用 [farProgress]，
     * 离它最近的边用 [nearProgress]，其余两边用 [secondaryProgress]；窗口至少保留 1 像素。
     */
    fun windowFrame(
        anchorX: Int,
        anchorY: Int,
        anchorSide: Int,
        target: NotificationPreviewBounds,
        farProgress: Float,
        nearProgress: Float,
        secondaryProgress: Float,
        releasing: Boolean,
    ): NotificationPreviewWindowFrame {
        val from: NotificationPreviewBounds
        val to: NotificationPreviewBounds
        if (releasing) {
            from = NotificationPreviewBounds(anchorX, anchorY, anchorX, anchorY)
            to = target
        } else {
            from = target
            to = NotificationPreviewBounds(anchorX, anchorY, anchorX, anchorY)
        }
        val left = lerp(from.left, to.left, edgeProgress(anchorSide, NotificationPreviewPlacement.SIDE_LEFT, farProgress, nearProgress, secondaryProgress))
        val right = lerp(from.right, to.right, edgeProgress(anchorSide, NotificationPreviewPlacement.SIDE_RIGHT, farProgress, nearProgress, secondaryProgress))
        val top = lerp(from.top, to.top, edgeProgress(anchorSide, NotificationPreviewPlacement.SIDE_ABOVE, farProgress, nearProgress, secondaryProgress))
        val bottom = lerp(from.bottom, to.bottom, edgeProgress(anchorSide, NotificationPreviewPlacement.SIDE_BELOW, farProgress, nearProgress, secondaryProgress))
        return NotificationPreviewWindowFrame(
            x = Math.min(left, right),
            y = Math.min(top, bottom),
            width = Math.max(1, Math.abs(right - left)),
            height = Math.max(1, Math.abs(bottom - top)),
        )
    }

    /**
     * [edgeSide] 这一条边使用的进度：锚点在这一侧时用 [farProgress]，在正对的一侧时用 [nearProgress]，
     * 锚点在上下方向时左右两条边、锚点在左右方向时上下两条边都用 [secondaryProgress]。
     */
    private fun edgeProgress(
        anchorSide: Int,
        edgeSide: Int,
        farProgress: Float,
        nearProgress: Float,
        secondaryProgress: Float,
    ): Float =
        when (anchorSide) {
            edgeSide -> farProgress
            oppositeOf(edgeSide) -> nearProgress
            else -> secondaryProgress
        }

    /** 与 [side] 正对的一侧。 */
    private fun oppositeOf(side: Int): Int =
        when (side) {
            NotificationPreviewPlacement.SIDE_LEFT -> NotificationPreviewPlacement.SIDE_RIGHT
            NotificationPreviewPlacement.SIDE_RIGHT -> NotificationPreviewPlacement.SIDE_LEFT
            NotificationPreviewPlacement.SIDE_ABOVE -> NotificationPreviewPlacement.SIDE_BELOW
            else -> NotificationPreviewPlacement.SIDE_ABOVE
        }

    private fun lerp(start: Int, end: Int, progress: Float): Int =
        Math.round(start + (end - start) * progress)

    /**
     * 楔形裁剪的三角形：以靠气泡一侧的整条边为底，顶点指向内容卡内部，顶点随 [shapeProgress] 向该侧退回。
     * 返回 null 表示不需要裁剪：形状过渡已经完成，或视图尺寸尚不可用。
     */
    fun morphTriangle(
        width: Int,
        height: Int,
        shapeProgress: Float,
        anchorSide: Int,
    ): NotificationPreviewTriangle? {
        if (shapeProgress >= MORPH_DONE || width <= 1 || height <= 1) return null
        val halfW = width * 0.5f * shapeProgress
        val halfH = height * 0.5f * shapeProgress
        val cx = width * 0.5f
        val cy = height * 0.5f
        val w = width.toFloat()
        val h = height.toFloat()
        return when (anchorSide) {
            NotificationPreviewPlacement.SIDE_LEFT ->
                NotificationPreviewTriangle(0f, 0f, 0f, h, w - halfH, cy)
            NotificationPreviewPlacement.SIDE_RIGHT ->
                NotificationPreviewTriangle(w, 0f, w, h, halfH, cy)
            NotificationPreviewPlacement.SIDE_ABOVE ->
                NotificationPreviewTriangle(0f, 0f, w, 0f, cx, h - halfW)
            else ->
                NotificationPreviewTriangle(0f, h, cx, halfW, w, h)
        }
    }
}

/**
 * 气泡通知内容卡的布局与尺寸换算：不透明度收口、文本可用宽度、高度不足时的字号缩放比例、
 * 纵向内边距与按内容自适应的宽度。
 *
 * 只做整数与浮点换算，不接触 TextView 与 android.*：文本的测量由 bubble/NotificationPreviewContent
 * 完成，像素值交给这里得出结论，再由它写回视图。单位为 dp 的基准在这里定义，换算成像素由调用方按屏幕密度完成。
 */
internal object NotificationPreviewMetrics {
    /** 内容卡左右内边距（dp）。 */
    const val HORIZONTAL_PADDING_DP = 10f

    /** 内容卡上下内边距（dp）；面板高度不足时按剩余高度缩小，最小为 0。 */
    const val VERTICAL_PADDING_DP = 7f

    /** 内容卡的阴影高度（dp）。 */
    const val ELEVATION_DP = 8f

    /** 内容卡从气泡展开时的起始边长（dp），也是收回动画结束时的边长。 */
    const val START_SIZE_DP = 6f

    /** 内容卡静止时的圆角半径（dp）；面板更矮时取面板高度的一半。 */
    const val PANEL_RADIUS_DP = 18f

    /** 窗口布局参数的初始边长（dp）；展示时被起始边长覆盖。 */
    const val WINDOW_START_SIZE_DP = 54f

    /** 文本可用宽度在两侧内边距之外再预留的宽度（dp）。 */
    const val TEXT_WIDTH_RESERVE_DP = 2f

    /** 自适应宽度在文本之外追加的宽度（dp）。 */
    const val AUTO_WIDTH_EXTRA_DP = 8f

    /** 自适应宽度的下限（dp）。 */
    const val MIN_AUTO_WIDTH_DP = 180f

    /** 自适应宽度的上限（dp）。 */
    const val MAX_AUTO_WIDTH_DP = 360f

    /** 标题行与正文行之间的间距（dp）。 */
    const val TEXT_GAP_DP = 2f

    /** 内容区的最小高度（dp）：面板比它更矮时按它计算字号缩放比例。 */
    const val MIN_INNER_HEIGHT_DP = 18f

    /** 内容区相对面板高度扣掉的合计留白（dp）。 */
    const val INNER_HEIGHT_INSET_DP = 4f

    /** 高度不足时字号的最小缩放比例；低于它文字不可读，剩余高度不再靠缩小字号腾出。 */
    const val MIN_TEXT_SCALE = 0.78f

    /** 标题行的字号（sp）。 */
    const val APP_TEXT_SP = 10f

    /** 正文行的字号（sp）。 */
    const val BODY_TEXT_SP = 13f

    /** 内容卡不透明度的下限与上限（百分比）。 */
    const val MIN_ALPHA_PERCENT = 35
    const val MAX_ALPHA_PERCENT = 100

    /** 叠加层不透明度的上限（百分比），下限为 0。 */
    const val MAX_OVERLAY_ALPHA_PERCENT = 70

    /** 内容卡的整体不透明度（0–1）：越界的百分比按取值范围收口。 */
    fun panelAlpha(alphaPercent: Int): Float =
        alphaPercent.coerceIn(MIN_ALPHA_PERCENT, MAX_ALPHA_PERCENT) / 100f

    /** 叠加层不透明度（百分比）：越界的值收口到 0–[MAX_OVERLAY_ALPHA_PERCENT]。 */
    fun overlayAlphaPercent(percent: Int): Int =
        percent.coerceIn(0, MAX_OVERLAY_ALPHA_PERCENT)

    /** 叠加层颜色的不透明通道（0–255）：按百分比折算。 */
    fun overlayAlpha(percent: Int): Int =
        Math.round(255f * percent / 100f)

    /** 文本可用宽度（px）：至少为 1，首帧宽度为零时不会把文本压到最小字号。 */
    fun availableTextWidthPx(panelWidthPx: Int, horizontalPaddingPx: Int, reservePx: Int): Int =
        Math.max(1, panelWidthPx - horizontalPaddingPx * 2 - reservePx)

    /**
     * 面板高度放不下两行文本时的字号缩放比例；放得下时返回 null。
     *
     * 比例不低于 [MIN_TEXT_SCALE]：面板高度由落点求解按气泡高度定下，继续缩小字号只会让文字不可读，
     * 因此比例触底后改由裁切承担，面板尺寸与落点保持不变。
     */
    fun textScaleForHeight(
        appHeightPx: Int,
        contentHeightPx: Int,
        panelHeightPx: Int,
        gapPx: Int,
        minInnerHeightPx: Int,
        innerInsetPx: Int,
    ): Float? {
        val innerHeight = Math.max(minInnerHeightPx, panelHeightPx - innerInsetPx)
        val needed = appHeightPx + gapPx + contentHeightPx
        if (needed <= innerHeight) return null
        return Math.max(MIN_TEXT_SCALE, innerHeight.toFloat() / needed)
    }

    /** 上下内边距（px）：剩余高度平分给上下两侧，不超过 [maxPaddingPx]，不为负。 */
    fun verticalPaddingPx(
        panelHeightPx: Int,
        appHeightPx: Int,
        contentHeightPx: Int,
        gapPx: Int,
        maxPaddingPx: Int,
    ): Int =
        Math.max(0, Math.min(maxPaddingPx, (panelHeightPx - appHeightPx - gapPx - contentHeightPx) / 2))

    /** 按内容自适应的宽度（px）：最宽的一行文本、两侧内边距与追加宽度之和，再收口到上下限。 */
    fun autoWidthPx(
        widestTextPx: Int,
        horizontalPaddingPx: Int,
        extraPx: Int,
        minWidthPx: Int,
        maxWidthPx: Int,
    ): Int =
        (widestTextPx + horizontalPaddingPx * 2 + extraPx).coerceIn(minWidthPx, maxWidthPx)
}

/** 气泡通知内容卡展开过程中某一进度的取值，由动效驱动写到视图、背景与窗口上。 */
internal data class NotificationPreviewEntranceFrame(
    /** 离锚点远的一边、近的一边与其余两边各自的位移进度（0–1）。 */
    val farProgress: Float,
    val nearProgress: Float,
    val secondaryProgress: Float,
    /** 当前面板的圆角半径（px）。 */
    val cornerRadiusPx: Float,
    /** 形状进度：0 为尖楔形，1 为完整面板。 */
    val shapeProgress: Float,
    val scaleX: Float,
    val scaleY: Float,
    /** 内容卡整体的不透明度。 */
    val alpha: Float,
    /** 子视图（文本）的不透明度。 */
    val childrenAlpha: Float,
)

/** 气泡通知内容卡收回过程中某一进度的取值。 */
internal data class NotificationPreviewCollapseFrame(
    val nearSuction: Float,
    val farSuction: Float,
    val secondarySuction: Float,
    /** 当前面板的圆角半径（px）。 */
    val cornerRadiusPx: Float,
    /** 形状进度：1 为完整面板，0 为尖楔形。 */
    val shapeProgress: Float,
    val scaleX: Float,
    val scaleY: Float,
    val alpha: Float,
    val childrenAlpha: Float,
)

/**
 * 气泡通知内容卡的进度曲线：展开与收回过程中，窗口各边的位移、圆角、形状、缩放与不透明度随进度的取值。
 *
 * 只做数值换算，不接触视图与 android.*：动效驱动把进度交给这里，再把结果写到视图上。
 * 曲线的分段点与幅度集中写成常量，调整动效时只改这一处。
 */
internal object NotificationPreviewMotion {
    // 展开曲线的分段点：远端、近端、其余两边先后到位，圆角随高度进度长成。
    private const val ENTRANCE_FAR_END = 0.72f
    private const val ENTRANCE_NEAR_START = 0.16f
    private const val ENTRANCE_NEAR_SPAN = 0.84f
    private const val ENTRANCE_SECONDARY_END = 0.86f
    private const val ENTRANCE_HEIGHT_END = 0.82f
    private const val ENTRANCE_SHAPE_END = 0.34f
    private const val ENTRANCE_ALPHA_END = 0.38f
    private const val ENTRANCE_CHILDREN_START = 0.2f
    private const val ENTRANCE_CHILDREN_SPAN = 0.58f

    /** 展开时的拉伸：横向鼓起、纵向收窄，进度走完前完成一个来回。 */
    private const val ENTRANCE_STRETCH_RATE = 1.12f
    private const val ENTRANCE_STRETCH_X = 0.045f
    private const val ENTRANCE_STRETCH_Y = 0.035f

    // 收回曲线的分段点：近端先吸向气泡，远端随后跟上。
    private const val COLLAPSE_NEAR_END = 0.60f
    private const val COLLAPSE_FAR_START = 0.16f
    private const val COLLAPSE_FAR_SPAN = 0.84f

    /** 圆角收回的指数：大于 1 时圆角在前半段保持得较久。 */
    private const val COLLAPSE_SHAPE_POWER = 1.12f
    private const val COLLAPSE_SHAPE_END = 0.32f

    /** 收回时的回弹：横向收窄、纵向拉长，幅度在一个正弦周期内先增后减。 */
    private const val COLLAPSE_RECOIL_RATE = 1.15f
    private const val COLLAPSE_RECOIL_X = 0.04f
    private const val COLLAPSE_RECOIL_Y = 0.05f
    private const val COLLAPSE_CHILDREN_FADE_END = 0.56f
    private const val COLLAPSE_ALPHA_START = 0.18f
    private const val COLLAPSE_ALPHA_SPAN = 0.82f

    /**
     * 展开到进度 [progress]（0–1）时的取值。
     *
     * [panelAlpha] 是内容卡最终的不透明度，[startRadiusPx] 是起始圆点的半径，
     * [panelRadiusPx] 是完整面板的圆角半径（已按屏幕密度换算）。
     */
    fun entranceFrame(
        progress: Float,
        panelAlpha: Float,
        startRadiusPx: Float,
        panelRadiusPx: Float,
    ): NotificationPreviewEntranceFrame {
        val heightProgress = easeOutCubic(unit(progress / ENTRANCE_HEIGHT_END))
        val stretch = Math.sin(Math.PI * Math.min(1f, progress * ENTRANCE_STRETCH_RATE)).toFloat()
        return NotificationPreviewEntranceFrame(
            farProgress = easeOutCubic(unit(progress / ENTRANCE_FAR_END)),
            nearProgress = easeOutCubic(unit((progress - ENTRANCE_NEAR_START) / ENTRANCE_NEAR_SPAN)),
            secondaryProgress = easeOutCubic(unit(progress / ENTRANCE_SECONDARY_END)),
            cornerRadiusPx = BubbleSurfaceCurves.lerp(startRadiusPx, panelRadiusPx, heightProgress),
            shapeProgress = unit(progress / ENTRANCE_SHAPE_END),
            scaleX = 1f + ENTRANCE_STRETCH_X * stretch,
            scaleY = 1f - ENTRANCE_STRETCH_Y * stretch,
            alpha = panelAlpha * unit(progress / ENTRANCE_ALPHA_END),
            childrenAlpha = unit((progress - ENTRANCE_CHILDREN_START) / ENTRANCE_CHILDREN_SPAN),
        )
    }

    /**
     * 收回到进度 [progress]（0–1）时的取值。
     *
     * [startRadiusPx]、[startAlpha] 与 [startChildrenAlpha] 是收回开始时的圆角与不透明度；
     * 收回可以从展开中途开始，因此起点不固定。
     */
    fun collapseFrame(
        progress: Float,
        startRadiusPx: Float,
        endRadiusPx: Float,
        startAlpha: Float,
        startChildrenAlpha: Float,
    ): NotificationPreviewCollapseFrame {
        val shape = Math.pow(progress.toDouble(), COLLAPSE_SHAPE_POWER.toDouble()).toFloat()
        val recoil = Math.sin(Math.PI * Math.min(1f, progress * COLLAPSE_RECOIL_RATE)).toFloat()
        return NotificationPreviewCollapseFrame(
            nearSuction = easeInOut(unit(progress / COLLAPSE_NEAR_END)),
            farSuction = easeInOut(unit((progress - COLLAPSE_FAR_START) / COLLAPSE_FAR_SPAN)),
            secondarySuction = easeInOut(progress),
            cornerRadiusPx = BubbleSurfaceCurves.lerp(startRadiusPx, endRadiusPx, shape),
            shapeProgress = 1f - unit(progress / COLLAPSE_SHAPE_END),
            scaleX = 1f - COLLAPSE_RECOIL_X * recoil,
            scaleY = 1f + COLLAPSE_RECOIL_Y * recoil,
            alpha = startAlpha * (1f - unit((progress - COLLAPSE_ALPHA_START) / COLLAPSE_ALPHA_SPAN)),
            childrenAlpha = startChildrenAlpha * (1f - unit(progress / COLLAPSE_CHILDREN_FADE_END)),
        )
    }

    /** 减速曲线：起步快、到位慢，展开用它，内容卡在接近落点时已经稳定。 */
    fun easeOutCubic(progress: Float): Float {
        val inverse = 1f - progress
        return 1f - inverse * inverse * inverse
    }

    /** 两端慢、中间快的曲线：收回时窗口先缓慢离开面板位置，中段加速，到位前减速。 */
    fun easeInOut(progress: Float): Float =
        if (progress < 0.5f) {
            4f * progress * progress * progress
        } else {
            1f - Math.pow((-2f * progress + 2f).toDouble(), 3.0).toFloat() / 2f
        }

    /** 夹取到 0–1：进度越过分段点后保持在该段的终点。 */
    private fun unit(value: Float): Float = BubbleSurfaceCurves.clamp(value, 0f, 1f)
}

/** 气泡通知内容卡的整数像素边界，与 android.graphics.Rect 的 left / top / right / bottom 同义。 */
internal data class NotificationPreviewBounds(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
) {
    val width: Int get() = right - left

    val height: Int get() = bottom - top

    /** 水平中心；取整方式与 android.graphics.Rect.centerX() 相同，落点才与锚点坐标对齐。 */
    val centerX: Int get() = left + ((right - left) shr 1)

    val isEmpty: Boolean get() = left >= right || top >= bottom

    /** [other] 整体落在本边界之内。 */
    fun contains(other: NotificationPreviewBounds): Boolean =
        left <= other.left && top <= other.top && right >= other.right && bottom >= other.bottom

    /** [other] 与本边界有重叠区域。 */
    fun intersects(other: NotificationPreviewBounds): Boolean =
        left < other.right && other.left < right && top < other.bottom && other.top < bottom
}

/** 气泡通知内容卡的一个落点：窗口边界与靠气泡的一侧。 */
internal data class NotificationPreviewLanding(
    val bounds: NotificationPreviewBounds,
    /** 取值为 NotificationPreviewPlacement 的 SIDE_LEFT / SIDE_RIGHT / SIDE_ABOVE / SIDE_BELOW。 */
    val side: Int,
)

/**
 * 气泡通知内容卡落点的求解：可显示区域、候选一侧的顺序与逐个候选的校验。
 *
 * 只取完整候选，不把内容卡夹进可显示区域：夹取会抹掉内容卡与气泡的对齐关系，也会吃掉内容卡与
 * 屏幕边缘的间隙。一侧放不下就换下一侧，四侧都放不下返回 null。
 *
 * 输入输出一律为像素。窗口度量、流体云边界与文本期望宽度属于宿主读取，经 lambda 传入并按需求值：
 * 气泡边界为空时不读任何宿主状态；可显示区域无效时不查流体云、不量文本。
 */
internal object NotificationPreviewPlacement {
    /** 内容卡落在气泡左侧。 */
    const val SIDE_LEFT = 0

    /** 内容卡落在气泡右侧。 */
    const val SIDE_RIGHT = 1

    /** 内容卡落在气泡上方。 */
    const val SIDE_ABOVE = 2

    /** 内容卡落在气泡下方。 */
    const val SIDE_BELOW = 3

    /** 内容卡与系统栏、刘海、输入法之间的留白（dp）。 */
    const val SCREEN_MARGIN_DP = 10f

    /** 内容卡的最小宽度（dp）：一侧的可用宽度小于它时换下一侧。 */
    const val MIN_WIDTH_DP = 80f

    /** 内容卡与气泡的间距等于气泡高度除以该值。 */
    private const val ANCHOR_GAP_DIVISOR = 4f

    /** 偏好位置：自动时优先落在气泡朝向屏幕内侧的一侧。 */
    enum class Preference { AUTO, ABOVE, BELOW }

    /**
     * 可显示区域：屏幕范围扣除系统栏、刘海、输入法与四周留白。
     * [bottomInsetPx] 取系统栏下沿与输入法高度中较大者，输入法弹出时内容卡跟着上移。
     */
    fun safeArea(
        screen: NotificationPreviewBounds,
        barLeftPx: Int,
        barTopPx: Int,
        barRightPx: Int,
        bottomInsetPx: Int,
        marginPx: Int,
    ): NotificationPreviewBounds =
        NotificationPreviewBounds(
            left = screen.left + barLeftPx + marginPx,
            top = screen.top + barTopPx + marginPx,
            right = screen.right - barRightPx - marginPx,
            bottom = screen.bottom - bottomInsetPx - marginPx,
        )

    /**
     * 求内容卡的落点；四侧都放不下时返回 null。
     *
     * [safeArea]、[fluidCloud] 与 [desiredWidthPx] 是宿主读取，只在需要时求值：气泡边界为空时不求值，
     * 可显示区域无效时只求值 [safeArea]；其余情况下三者各求值一次，四个候选共用同一份结果。
     */
    fun resolve(
        anchor: NotificationPreviewBounds,
        preference: Preference,
        minimumWidthPx: Int,
        safeArea: () -> NotificationPreviewBounds?,
        fluidCloud: () -> NotificationPreviewBounds?,
        desiredWidthPx: () -> Int,
    ): NotificationPreviewLanding? {
        if (anchor.isEmpty) return null
        val safe = safeArea() ?: return null
        if (safe.isEmpty) return null
        val height = anchor.height
        val gap = Math.round(height / ANCHOR_GAP_DIVISOR)
        // 气泡偏左时内容卡向右展开（朝屏幕内侧），偏右时向左展开；另一侧留作后备。
        val inward = if (anchor.centerX < safe.centerX) SIDE_RIGHT else SIDE_LEFT
        val outward = if (inward == SIDE_RIGHT) SIDE_LEFT else SIDE_RIGHT
        val order = when (preference) {
            Preference.ABOVE -> intArrayOf(SIDE_ABOVE, SIDE_BELOW, inward, outward)
            Preference.BELOW -> intArrayOf(SIDE_BELOW, SIDE_ABOVE, inward, outward)
            Preference.AUTO -> intArrayOf(inward, outward, SIDE_ABOVE, SIDE_BELOW)
        }
        val cloud = fluidCloud()
        val desiredWidth = desiredWidthPx()
        for (side in order) {
            val sideBySide = side == SIDE_LEFT || side == SIDE_RIGHT
            val y: Int
            val room: Int
            if (sideBySide) {
                // 并排时内容卡顶边与气泡顶边对齐，可用宽度取气泡到可显示区域边缘的距离。
                y = anchor.top
                room = if (side == SIDE_RIGHT) {
                    safe.right - anchor.right - gap
                } else {
                    anchor.left - gap - safe.left
                }
            } else {
                y = if (side == SIDE_ABOVE) anchor.top - gap - height else anchor.bottom + gap
                room = safe.width
            }
            if (room < minimumWidthPx || y < safe.top || y + height > safe.bottom) continue
            val width = Math.min(desiredWidth, room)
            val x = if (side == SIDE_RIGHT) {
                anchor.right + gap
            } else if (side == SIDE_LEFT) {
                anchor.left - gap - width
            } else {
                // 上下两侧以气泡为中心；宽度超过可显示区域时贴边。
                (anchor.centerX - width / 2).coerceIn(safe.left, safe.right - width)
            }
            val bounds = NotificationPreviewBounds(x, y, x + width, y + height)
            if (!safe.contains(bounds) || (cloud != null && bounds.intersects(cloud))) continue
            return NotificationPreviewLanding(bounds, side)
        }
        return null
    }
}

/**
 * 气泡通知内容卡展开、收回与正文滚动的条件。
 *
 * 只按传入的状态给出结论，不读视图与宿主：状态由视图入口在调用点取好再传入，这里因此可以在 JVM 单测中直接验证。
 * [attached] 指窗口仍挂在窗口管理器上，[dismissing] 指收回已经开始，[dwellScheduled] 指停留计时已经排期。
 */
internal object NotificationPreviewRules {
    /** 可以展开：同一张内容卡只挂载一次，且窗口管理器可用。 */
    fun canShow(attached: Boolean, windowAvailable: Boolean): Boolean =
        !attached && windowAvailable

    /** 可以接收新的气泡边界：未挂载或正在收回的内容卡不再跟随气泡。 */
    fun acceptsAnchor(attached: Boolean, dismissing: Boolean): Boolean =
        attached && !dismissing

    /** 气泡边界变化后要重算落点；展开动画进行中不重算，由动画把窗口送达最终边界。 */
    fun shouldRefreshPlacement(anchorChanged: Boolean, entranceRunning: Boolean): Boolean =
        anchorChanged && !entranceRunning

    /** 锚点轮询继续排期：收回开始后轮询自行结束，不再排期。 */
    fun shouldPollAnchor(attached: Boolean, dismissing: Boolean): Boolean =
        attached && !dismissing

    /** 可以排期停留：每张内容卡只排期一次，未挂载或正在收回时不排期。 */
    fun canScheduleDwell(dwellScheduled: Boolean, attached: Boolean, dismissing: Boolean): Boolean =
        !dwellScheduled && attached && !dismissing

    /** 停留到期是否收回：通话类内容卡常驻，等通知自己消失。 */
    fun dismissesAfterDwell(keepAlive: Boolean): Boolean = !keepAlive

    /** 可以开始收回：未挂载或已在收回中的内容卡不做处理。 */
    fun canDismiss(attached: Boolean, dismissing: Boolean): Boolean =
        attached && !dismissing

    /** 正文可以推进一帧：未在滚动、停留已排期或内容卡不可用时都不推进。 */
    fun canScroll(scrolling: Boolean, attached: Boolean, dismissing: Boolean, dwellScheduled: Boolean): Boolean =
        scrolling && attached && !dismissing && !dwellScheduled

    /** 正文的最大横向滚动量（px）：文本宽度减视口宽度，滚到这里正文尾部正好贴住右沿。 */
    fun scrollRangePx(textWidthPx: Float, viewportPx: Int): Float =
        textWidthPx - viewportPx

    /**
     * 推进一帧后的位移：内容卡可见时才经 [advance] 推进，不可见时位移保持不动。
     * [advance] 只在可见时调用，时间与速度的读取因此不会在不可见时发生。
     */
    fun advanceScroll(offset: Float, visible: Boolean, advance: () -> Float): Float =
        if (visible) advance() else offset

    /** 整条正文已经滚完一遍。 */
    fun isScrollFinished(offset: Float, scrollRangePx: Float): Boolean =
        offset <= -scrollRangePx
}

/**
 * 气泡通知内容卡的文本截断判定：标题行的字号压缩与省略，以及标题行文案的拼接。
 *
 * 标题行放不下时先压缩字号，压缩到最小字号仍放不下才省略；一步到位地省略会让本可完整显示的标题被截断。
 * 正文不在这里处理：正文保持完整单行，溢出部分靠横向滚动显示，不截断。
 */
internal object NotificationPreviewTextFit {
    /** 标题行里发送者与应用名之间的分隔符。 */
    private const val TITLE_SEPARATOR = " \u00b7 "

    /** 按当前字号测得的文本是否放得下可用宽度；测得宽度为 0 视为放得下。 */
    fun fits(measuredWidthPx: Float, availableWidthPx: Int): Boolean =
        measuredWidthPx <= availableWidthPx.toFloat() || measuredWidthPx <= 0f

    /** 放不下时改用的字号（sp）：按可用宽度等比压缩，不低于最小字号 [minimumSp]。 */
    fun fittedSizeSp(preferredSp: Float, minimumSp: Float, availableWidthPx: Int, measuredWidthPx: Float): Float =
        Math.max(minimumSp, preferredSp * availableWidthPx / measuredWidthPx)

    /** 改用压缩字号后重新测得的宽度仍放不下：需要省略。 */
    fun needsEllipsis(measuredWidthPx: Float, availableWidthPx: Int): Boolean =
        measuredWidthPx > availableWidthPx.toFloat()

    /** 标题行文案：发送者与应用名都有时用分隔符连接，缺其一时只显示存在的一方。 */
    fun titleLine(sender: String?, appName: String?): String =
        when {
            sender.isNullOrEmpty() -> appName ?: ""
            appName.isNullOrEmpty() -> sender ?: ""
            else -> sender + TITLE_SEPARATOR + appName
        }
}

/**
 * 气泡通知内容卡的时长基准（毫秒）：展开与收回的动画时长、停留时长、锚点轮询的首次延迟与间隔。
 *
 * 短正文停 [DWELL_MS] 后收回；超宽正文滚完一遍后再停 [DWELL_MS]。停留从内容确定之时开始计时，
 * 展开动画的时长不计入。
 */
internal object NotificationPreviewTiming {
    /** 从气泡展开成完整面板的动画时长。 */
    const val ENTRANCE_DURATION_MS = 330L

    /** 从完整面板收回到气泡的动画时长。 */
    const val COLLAPSE_DURATION_MS = 270L

    /** 内容确定（短正文无需滚动，或超宽正文滚完一遍）之后的停留时长。 */
    const val DWELL_MS = 3_000L

    /** 展开开始后隔多久做第一次锚点轮询；展开动画在此之前结束，轮询接手落点的刷新。 */
    const val ANCHOR_POLL_FIRST_DELAY_MS = 320L

    /** 锚点轮询的间隔。 */
    const val ANCHOR_POLL_INTERVAL_MS = 360L
}

// 剪贴板：内容分类、地址/电话/链接识别、链接应用匹配与文本规则。



/**
 * 地址与坐标判定。
 *
 * 判定依据是地图应用复制到剪贴板的内容：一行完整地址（如「省市区街道门牌」），或分享链接下面的
 * 分行结构（地点名、地址、电话、营业时间）。地址逐行打分并取最像地址的一行，元数据行不计入；
 * 坐标对规整为「纬度,经度」。
 */
internal object ClipboardAddressRules {
    // --- 地址 / 坐标 ---------------------------------------------------------
    private val SENTENCE_END = Regex("[。！？!?；;]")
    private val CITY_WORDS = arrayOf("省", "自治区", "特别行政区", "市", "州")
    private val DISTRICT_WORDS = arrayOf("区", "县", "镇", "街道", "乡", "开发区", "新区")
    private val STREET_WORDS = arrayOf(
        "路", "街", "道", "巷", "号", "小区", "大厦", "广场", "村", "园", "苑", "里", "弄",
        "胡同", "大道", "号楼", "座", "栋", "中心", "商场", "酒店", "公寓", "产业园", "科技园",
    )

    /** 门牌号 / 楼栋号：一行文本成为地址的关键部分。 */
    private val HOUSE_NUMBER = Regex("\\d+\\s*(?:号|栋|座|楼|层|室|弄)")

    /** 地图应用在地址前面加的引导词。 */
    private val ADDRESS_LABEL = Regex(
        "(?i)^(?:详细)?(?:地址|位置|地点|导航到|目的地|收货地址|所在位置)\\s*[:：]\\s*",
    )

    /** 分享地点卡片的元数据行，不属于地址。 */
    private val MAP_METADATA_LINE = Regex(
        "电话|营业时间|人均|评分|点评|距离|距您|公里|千米|导航|路线|公交|驾车|步行|骑行|" +
            "分享|复制|收藏|来源|打开|查看|停车场|停车场入口|出入口|楼层|营业中|休息|" +
            "地图|高德|百度地图|腾讯地图|Google Maps|Apple 地图",
    )

    /** 「116.481028,39.989643」这类坐标对（十进制度）。 */
    private val COORDINATE_PAIR = Regex(
        "(-?\\d{1,3}\\.\\d{3,9})\\s*[,，]\\s*(-?\\d{1,3}\\.\\d{3,9})",
    )

    /** 英文地址样式：「1600 Amphitheatre Pkwy, Mountain View, CA 94043」。 */
    private val ADDRESS_EN = Regex(
        "^\\d{1,6}\\s+[^,]{2,60},\\s*[^,]{2,40}(?:,\\s*[A-Z]{2})?\\s*\\d{5}(?:-\\d{4})?$",
    )
    private val ADDRESS_EN_SUFFIX = Regex(
        "(?i)\\b(?:st|street|ave|avenue|rd|road|blvd|boulevard|dr|drive|ln|lane|way|" +
            "pkwy|parkway|ct|court|pl|place|hwy|highway|sq|square|ter|terrace)\\b",
    )

    /**
     * 保守的中文地址识别：一行文本必须含街道词，并且含门牌号或同时含省与市、区一类的行政区划，
     * 才算地址；只提到「市 / 区」的普通句子不算。
     *
     * 判定依据是地图应用复制到剪贴板的内容：一行完整地址（如「省市区街道门牌」），
     * 或分享链接下面的分行结构（地点名、地址、电话、营业时间）。
     * 因此逐行打分并取最像地址的一行，元数据行直接忽略。
     */
    fun address(text: String?): String? {
        if (text == null) return null
        val value = stripLabels(ClipboardTextRules.javaTrim(text))
        if (value.length < 6) return null

        var best: String? = null
        var bestScore = 0
        for (rawLine in ClipboardTextRules.LINE_BREAK.split(value)) {
            val line = stripLabels(ClipboardTextRules.javaTrim(rawLine))
            if (line.length < 6 || line.length > 120) continue
            val score = addressScore(line)
            if (score > bestScore) {
                bestScore = score
                best = line
            }
        }
        // 单行地址也要过与地点卡片单行相同的判定门槛。
        if (best == null && !value.contains("\n")) {
            if (addressScore(value) > 0) best = value
        }
        return best
    }

    fun addressScore(line: String): Int {
        if (line.length < 6 || line.length > 120) return 0
        if (!ClipboardTextRules.HAS_CJK.containsMatchIn(line) && !ADDRESS_EN.matches(line)) return 0
        if (SENTENCE_END.containsMatchIn(line)) return 0
        if (ClipboardLinkRules.firstUrl(line) != null || ClipboardPhoneRules.phoneNumber(line) != null) return 0

        if (ADDRESS_EN.matches(line) && ADDRESS_EN_SUFFIX.containsMatchIn(line)) {
            return 6
        }
        if (!ClipboardTextRules.HAS_CJK.containsMatchIn(line)) return 0

        val city = ClipboardTextRules.containsAny(line, CITY_WORDS)
        val district = ClipboardTextRules.containsAny(line, DISTRICT_WORDS)
        val street = ClipboardTextRules.containsAny(line, STREET_WORDS)
        val house = HOUSE_NUMBER.containsMatchIn(line) || ClipboardTextRules.HAS_DIGIT.containsMatchIn(line)
        if (MAP_METADATA_LINE.containsMatchIn(line)) return 0
        if (!street) return 0
        // 省市区 + 街道/门牌、市区 + 门牌、街道 + 门牌，都算合理的地址。
        if (city && district) return if (house) 5 else 4
        if (district) return if (house) 4 else 0
        if (city) return if (house) 3 else 0
        return if (house) 2 else 0
    }

    /** 去掉「地址：」这类前置标签与首尾标点。 */
    fun stripLabels(text: String): String {
        var value = text
        for (i in 0 until 3) {
            val next = ADDRESS_LABEL.replaceFirst(value, "")
            if (next == value) break
            value = next
        }
        value = value.replace(Regex("^[\\s:：,，、。.]+"), "")
        value = value.replace(Regex("[\\s,，、;；]+$"), "")
        return ClipboardTextRules.javaTrim(value)
    }

    /**
     * 地图应用复制出来的坐标对，规整为「纬度,经度」。国内地图应用通常
     * 复制「经度,纬度」，Google 复制「纬度,经度」；按数值量级区分这两种。
     */
    fun coordinates(text: String?): String? {
        if (text == null) return null
        val value = ClipboardTextRules.javaTrim(text)
        if (value.isEmpty() || value.length > 200) return null
        if (ClipboardLinkRules.firstUrl(value) != null) return null
        for (match in COORDINATE_PAIR.findAll(value)) {
            val groups = match.groupValues
            var normalized: String? = null
            try {
                val first = groups[1].toDouble()
                val second = groups[2].toDouble()
                var lat: Double
                var lng: Double
                if (abs(first) > 90 && abs(second) <= 90) {
                    lng = first
                    lat = second
                } else if (abs(second) > 90 && abs(first) <= 90) {
                    lat = first
                    lng = second
                } else if (first > 72 && first < 136 && second > 3 && second < 56) {
                    // 中国大陆范围：经度的数值通常更大。
                    lng = first
                    lat = second
                } else {
                    lat = first
                    lng = second
                }
                if (abs(lat) <= 90 && abs(lng) <= 180) {
                    normalized = String.format(Locale.ROOT, "%.6f,%.6f", lat, lng)
                }
            } catch (ignored: Throwable) {
            }
            if (normalized != null) return normalized
        }
        return null
    }
}

/**
 * 剪贴板文本的分类编排：按固定顺序调用各类别规则，再去重并限制条数。
 *
 * 各类别的先后顺序即优先级：电话、坐标、链接、快递单号、地址；前面都没有结果时才轮到普通文字搜索，
 * 外语正文在搜索之外再追加一条「调用系统翻译」。有可执行结果时不追加，避免一次复制弹出过多建议气泡。
 * 存在 http(s) 链接时不再判断 app 深链。
 */
internal object ClipboardClassifyRules {
    /** 「调用系统翻译」携带的文本长度上限；完整正文留在剪贴板里，翻译面板里仍可粘贴全文。 */
    const val TRANSLATE_TEXT_MAX_CHARS = 600

    /**
     * 文本里全部可执行条目，按优先级排序、去重并限制条数。
     *
     * 一张地点卡片会同时含地址、电话与分享链接，每一条各自成为一条建议气泡。
     */
    fun classifyAll(text: String?): List<ClipboardMatch> {
        val results = mutableListOf<ClipboardMatch>()
        if (text == null) return results
        val value = ClipboardTextRules.javaTrim(text)
        if (value.isEmpty() || value.length > 4096) return results
        val display = ClipboardTextRules.shorten(value, 140)

        // 分享卡片把链接与地址 / 电话混在一起：去掉 URL 后再扫描，
        // 链接旁边的条目才不会被漏掉。
        val plain = ClipboardLinkRules.stripUrls(value)
        var phone = ClipboardPhoneRules.phoneNumber(value)
        if (phone == null) phone = ClipboardPhoneRules.phoneInLines(plain)
        if (phone != null) results.add(ClipboardMatch(ClipboardKinds.PHONE, phone, display, null))

        val coords = ClipboardAddressRules.coordinates(plain)
        if (coords != null) {
            results.add(ClipboardMatch(ClipboardKinds.COORDINATES, coords, display, null))
        }

        // 一次复制的文本里可能有多条链接（聊天记录、收藏夹、分享合集）。
        // 每条链接各成一条建议，在气泡队列里并排存在；只取第一条时，
        // 复制三个链接只会出现一条「打开链接」。
        val urls = ClipboardLinkRules.allUrls(value)
        if (urls.isNotEmpty()) {
            // 闲鱼分享用的是 m.tb.cn 短链，与淘宝同域，只能靠分享文案里的闲鱼标记区分归属。
            val xianyuShare = ClipboardLinkApps.isXianyuShare(value)
            for (url in urls) {
                val shopping = ClipboardLinkApps.isShoppingUrl(url)
                val appPackage =
                    if (xianyuShare && ClipboardLinkApps.isTaobaoFamilyHost(url)) {
                        ClipboardLinkApps.IDLEFISH_PACKAGE
                    } else {
                        ClipboardLinkApps.appPackageForUrl(url)
                    }
                results.add(
                    ClipboardMatch(
                        if (shopping) ClipboardKinds.SHOPPING else ClipboardKinds.LINK,
                        url,
                        ClipboardLinkRules.linkDisplay(url),
                        appPackage,
                    ),
                )
            }
        } else {
            val deep = ClipboardLinkRules.deepLink(value)
            if (deep != null) {
                results.add(
                    ClipboardMatch(ClipboardKinds.APP_LINK, deep, display, ClipboardLinkApps.appPackageForScheme(deep)),
                )
            }
        }

        val express = ClipboardExpressRules.expressNumber(plain)
        if (express != null) results.add(ClipboardMatch(ClipboardKinds.EXPRESS, express, display, null))

        val addr = ClipboardAddressRules.address(plain)
        if (addr != null) results.add(ClipboardMatch(ClipboardKinds.ADDRESS, addr, display, null))

        // 普通文字（一个词或一小段话）没有电话 / 链接 / 地址 / 快递单号等可执行内容时，
        // 退化为「用浏览器搜索」；外语正文再追加一条「调用系统翻译」。
        // 有可执行结果时不追加，避免一次复制弹出过多建议气泡。
        if (results.isEmpty()) {
            val query = ClipboardSearchRules.searchQuery(value)
            if (query != null) {
                results.add(ClipboardMatch(ClipboardKinds.SEARCH, query, ClipboardTextRules.shorten(query, 140), null))
                // 简体中文之外的文本（繁体、日文、英文等）按外语处理：搜索之外再补一条系统翻译。
                if (ClipboardLanguageRules.isForeignText(value)) {
                    results.add(
                        ClipboardMatch(
                            ClipboardKinds.TRANSLATE,
                            ClipboardTextRules.shorten(value, TRANSLATE_TEXT_MAX_CHARS),
                            display,
                            null,
                        ),
                    )
                }
            }
        }

        // 只保留优先级最高的若干条，同一个值不重复出现；
        // 搜索与翻译是同一段文本上的两个配套动作（外语正文），同值也并存。
        val unique = mutableListOf<ClipboardMatch>()
        for (candidate in results) {
            var duplicate = false
            for (kept in unique) {
                val translatePair =
                    (kept.kind == ClipboardKinds.SEARCH && candidate.kind == ClipboardKinds.TRANSLATE) ||
                        (kept.kind == ClipboardKinds.TRANSLATE && candidate.kind == ClipboardKinds.SEARCH)
                if (kept.value == candidate.value && !translatePair) {
                    duplicate = true
                    break
                }
            }
            if (!duplicate) unique.add(candidate)
            if (unique.size >= ClipboardKinds.MAX_RESULTS) break
        }
        return unique
    }
}

/**
 * 快递单号判定。
 *
 * 整段文本形似运单号时直接采用；文本含「快递」「顺丰」一类关键词时，再从中取出长度合适的
 * 运单号片段，分享文案里的单号因此同样能被识别。返回的单号已去掉空白与连字符并转为大写。
 */
internal object ClipboardExpressRules {
    // --- 快递 -------------------------------------------------------------------------
    private val UPU_CODE = Regex("^[A-Z]{2}\\d{9}[A-Z]{2}$")
    private val PREFIXED_EXPRESS = Regex(
        "^(?:SF|YT|YD|ZTO|STO|JT|JD|DPK|EMS|CNS|CN|LP|RB|1Z)[A-Z0-9]{6,22}$",
    )
    private val DIGIT_EXPRESS = Regex("^\\d{10,20}$")
    private val TRACKING_TOKEN = Regex("(?i)[A-Z]{0,2}\\d{9,20}[A-Z]{0,2}")
    private val EXPRESS_KEYWORDS = Regex(
        "快递|物流|包裹|运单|揽收|派送|派件|签收|驿站|菜鸟|顺丰|中通|圆通|申通|韵达|极兔|德邦|邮政|京东物流",
    )

    /** 快递单号；没有时返回 null。纯数字且长度足够的文本按运单号接受。 */
    fun expressNumber(text: String?): String? {
        if (text == null) return null
        val value = ClipboardTextRules.javaTrim(text)
        val compact = value.replace(Regex("[\\s\\-]"), "").uppercase(Locale.ROOT)
        if (UPU_CODE.matches(compact) ||
            PREFIXED_EXPRESS.matches(compact) ||
            DIGIT_EXPRESS.matches(compact)
        ) {
            return compact
        }
        if (EXPRESS_KEYWORDS.containsMatchIn(value)) {
            for (match in TRACKING_TOKEN.findAll(compact)) {
                val token = match.value
                if (token.length >= 10 && token.length <= 24) return token
            }
        }
        return null
    }
}

/**
 * 剪贴板文本的一条分类结果。
 *
 * @property kind 类别，取值为 [ClipboardKinds] 的常量。
 * @property value 规整后的载荷：可拨号码、URL、app 深链、快递单号、地址、坐标或搜索词。
 * @property display 气泡正文：链接取去掉 scheme 后的地址，其余取截短后的原始剪贴板文本。
 * @property appPackage 按域名或 scheme 得到的包名，可能为空。
 */
internal data class ClipboardMatch(
    val kind: Int,
    val value: String,
    val display: String,
    val appPackage: String?,
)

/**
 * 剪贴板建议的类别。数值是跨进程的稳定标签，不得改动：system_server 的剪贴板钩子
 * 把类别数值经广播 extra 传给 SystemUI，气泡通知一侧按数值选择动作；数值一旦变化，
 * 两侧对同一条建议的理解就不一致。
 */
internal object ClipboardKinds {
    const val PHONE = 1
    const val EXPRESS = 2
    const val LINK = 3
    const val SHOPPING = 4
    const val APP_LINK = 5
    const val ADDRESS = 6
    const val COORDINATES = 7
    const val SEARCH = 8
    const val TRANSLATE = 9

    /** 一次复制最多给出这么多条建议气泡。 */
    const val MAX_RESULTS = 4

    /** 类别的稳定标签，用于建议 id 与日志（如 `clipboard:phone`）；未登记的类别直接输出数值。 */
    fun tagOf(kind: Int): String =
        when (kind) {
            PHONE -> "phone"
            EXPRESS -> "express"
            SHOPPING -> "shopping"
            LINK -> "link"
            APP_LINK -> "app_link"
            ADDRESS -> "address"
            COORDINATES -> "coordinates"
            SEARCH -> "search"
            TRANSLATE -> "translate"
            else -> kind.toString()
        }
}

/**
 * 链接的归属应用：按域名、深链 scheme 与分享文案判断一条链接该由哪个应用打开，以及它是否属于购物站点。
 *
 * 系统自身的 App Link 只覆盖在 manifest 里声明过域名的应用；大量国内应用把分享短链放在自己的
 * 短域名上，或者声明了域名却没有通过验证，只靠系统解析时链接会落到浏览器。本表补充常见域名，
 * 优先避免链接落到浏览器。命中后仍由气泡通知一侧经 PackageManager 校验该应用能处理这条链接，
 * 应用未安装或解析不到时退回。
 */
internal object ClipboardLinkApps {
    /** 闲鱼（com.taobao.idlefish）：与淘宝共用短链域名，只能靠分享文案区分。 */
    const val IDLEFISH_PACKAGE = "com.taobao.idlefish"

    private val XIANYU_MARKERS = arrayOf("闲鱼", "goofish", "idlefish", "xianyu")

    /** 购物站点：命中后一律按「打开购物应用」处理，类别记为购物而不是普通链接。 */
    private val SHOPPING_HOSTS = arrayOf(
        "taobao.com", "tmall.com", "tb.cn", "tmall.hk", "jd.com", "jd.hk", "3.cn",
        "pinduoduo.com", "yangkeduo.com", "suning.com", "vip.com", "kaola.com",
        "you.163.com", "mogujie.com", "dangdang.com", "smzdm.com",
    )

    /**
     * 分享域名到应用的映射：命中的域名优先用对应应用打开。
     *
     * 域名等于键或以「.键」结尾都算命中，按表的书写顺序取第一个；补充这张表的依据见对象说明。
     */
    private val HOST_APPS: Map<String, String> = linkedMapOf(
        // --- 微信 / 办公 ---
        "mp.weixin.qq.com" to "com.tencent.mm",
        "weixin.qq.com" to "com.tencent.mm",
        "work.weixin.qq.com" to "com.tencent.wework",
        "docs.qq.com" to "com.tencent.mobileqq",

        // --- 短视频 / 社区 ---
        "douyin.com" to "com.ss.android.ugc.aweme",
        "iesdouyin.com" to "com.ss.android.ugc.aweme",
        "kuaishou.com" to "com.smile.gifmaker",
        "gifshow.com" to "com.smile.gifmaker",
        "chenzhongtech.com" to "com.smile.gifmaker",
        "b23.tv" to "tv.danmaku.bili",
        "bilibili.com" to "tv.danmaku.bili",
        "bili2233.cn" to "tv.danmaku.bili",
        "xhslink.com" to "com.xingin.xhs",
        "xiaohongshu.com" to "com.xingin.xhs",
        "zhihu.com" to "com.zhihu.android",
        "weibo.com" to "com.sina.weibo",
        "weibo.cn" to "com.sina.weibo",
        "t.cn" to "com.sina.weibo",
        "tieba.baidu.com" to "com.baidu.tieba",
        "douban.com" to "com.douban.frodo",
        "toutiao.com" to "com.ss.android.article.news",
        "ixigua.com" to "com.ss.android.article.video",
        "coolapk.com" to "com.coolapk.market",
        "jianshu.com" to "com.jianshu.haruki",
        "csdn.net" to "net.csdn.csdnplus",

        // --- 视频 ---
        "v.qq.com" to "com.tencent.qqlive",
        "iqiyi.com" to "com.qiyi.video",
        "qiyi.com" to "com.qiyi.video",
        "youku.com" to "com.youku.phone",
        "mgtv.com" to "com.hunantv.imgo.activity",
        "tv.sohu.com" to "com.sohu.sohuvideo",

        // --- 音乐 / 有声 ---
        "music.163.com" to "com.netease.cloudmusic",
        "163cn.tv" to "com.netease.cloudmusic",
        "y.qq.com" to "com.tencent.qqmusic",
        "c.y.qq.com" to "com.tencent.qqmusic",
        "kugou.com" to "com.kugou.android",
        "kuwo.cn" to "cn.kuwo.player",
        "ximalaya.com" to "com.ximalaya.ting.android",
        "qingting.fm" to "com.qingting.fm",
        "qtfm.cn" to "com.qingting.fm",
        "lizhi.fm" to "com.lizhi.fm",

        // --- 阅读 / 短剧 ---
        "changdunovel.com" to "com.phoenix.read",
        "novelquickapp.com" to "com.phoenix.read",
        "novel8662.ugurl.cn" to "com.phoenix.read",
        "fqnovel.ugurl.cn" to "com.dragon.read",
        "fanqienovel.com" to "com.dragon.read",
        "qidian.com" to "com.qidian.QDReader",
        "weread.qq.com" to "com.tencent.weread",
        "jjwxc.net" to "com.jjwxc.reader",

        // --- 购物 / 生活服务 ---
        "taobao.com" to "com.taobao.taobao",
        "tmall.com" to "com.tmall.wireless",
        "tmall.hk" to "com.tmall.wireless",
        "tb.cn" to "com.taobao.taobao",
        "jd.com" to "com.jingdong.app.mall",
        "jd.hk" to "com.jingdong.app.mall",
        "3.cn" to "com.jingdong.app.mall",
        "pinduoduo.com" to "com.xunmeng.pinduoduo",
        "yangkeduo.com" to "com.xunmeng.pinduoduo",
        "suning.com" to "com.suning.mobile.ebuy",
        "vip.com" to "com.vip.vipapp",
        "kaola.com" to "com.kaola",
        "you.163.com" to "com.netease.yanxuan",
        "mogujie.com" to "com.mogujie",
        "dangdang.com" to "com.dangdang.buy2",
        "smzdm.com" to "com.smzdm.client.android",
        "goofish.com" to "com.taobao.idlefish",
        "2.taobao.com" to "com.taobao.idlefish",
        "dewu.com" to "com.shizhuang.duapp",
        "meituan.com" to "com.sankuai.meituan",
        "dpurl.cn" to "com.sankuai.meituan",
        "dianping.com" to "com.dianping.v1",
        "ele.me" to "me.ele",
        "12306.cn" to "com.MobileTicket",
        "ctrip.com" to "ctrip.android.view",
        "trip.com" to "ctrip.android.view",
        "qunar.com" to "com.Qunar",
        "mafengwo.cn" to "com.mfw.roadbook",
        "alipay.com" to "com.eg.android.AlipayGphone",

        // --- 地图 ---
        "surl.amap.com" to "com.autonavi.minimap",
        "uri.amap.com" to "com.autonavi.minimap",
        "amap.com" to "com.autonavi.minimap",
        "ditu.amap.com" to "com.autonavi.minimap",
        "j.map.baidu.com" to "com.baidu.BaiduMap",
        "map.baidu.com" to "com.baidu.BaiduMap",
        "map.qq.com" to "com.tencent.map",
        "maps.app.goo.gl" to "com.google.android.apps.maps",
        "maps.google.com" to "com.google.android.apps.maps",
        "maps.apple.com" to "com.apple.maps",
        "maps.yandex.com" to "ru.yandex.yandexmaps",

        // --- 海外 ---
        "youtube.com" to "com.google.android.youtube",
        "youtu.be" to "com.google.android.youtube",
        "twitter.com" to "com.twitter.android",
        "x.com" to "com.twitter.android",
        "instagram.com" to "com.instagram.android",
        "tiktok.com" to "com.zhiliaoapp.musically",
        "t.me" to "org.telegram.messenger",
        "facebook.com" to "com.facebook.katana",
        "reddit.com" to "com.reddit.frontpage",
        "spotify.com" to "com.spotify.music",
        "discord.gg" to "com.discord",
        "twitch.tv" to "tv.twitch.android.app",
        "pinterest.com" to "com.pinterest",
        "netflix.com" to "com.netflix.mediaclient",
        "github.com" to "com.github.android",
        "wikipedia.org" to "org.wikipedia",
        "linkedin.com" to "com.linkedin.android",
    )

    /** 深链 scheme 与其对应应用的映射。 */
    private val SCHEME_APPS: Map<String, String?> = linkedMapOf<String, String?>(
        "androidamap" to "com.autonavi.minimap",
        "baidumap" to "com.baidu.BaiduMap",
        "qqmap" to "com.tencent.map",
        "google.navigation" to "com.google.android.apps.maps",
        "geo" to null,
        "taobao" to "com.taobao.taobao",
        "tmall" to "com.tmall.wireless",
        "weixin" to "com.tencent.mm",
        "alipays" to "com.eg.android.AlipayGphone",
        "alipay" to "com.eg.android.AlipayGphone",
        "bilibili" to "tv.danmaku.bili",
        "snssdk1128" to "com.ss.android.ugc.aweme",
        "xhsdiscover" to "com.xingin.xhs",
        "zhihu" to "com.zhihu.android",
        "sinaweibo" to "com.sina.weibo",
        "weibo" to "com.sina.weibo",
        "qqmusic" to "com.tencent.qqmusic",
        "orpheus" to "com.netease.cloudmusic",
        "mqqapi" to "com.tencent.mobileqq",
        "mqq" to "com.tencent.mobileqq",
        "qqlink" to "com.tencent.mobileqq",
        "kwai" to "com.smile.gifmaker",
        "kuaishou" to "com.smile.gifmaker",
        "douyin" to "com.ss.android.ugc.aweme",
        "coolapk" to "com.coolapk.market",
        "tbopen" to "com.taobao.taobao",
        "openapp.jdmobile" to "com.jingdong.app.mall",
        "pinduoduo" to "com.xunmeng.pinduoduo",
        "imeituan" to "com.sankuai.meituan",
        "dianping" to "com.dianping.v1",
        "weread" to "com.tencent.weread",
        "qidian" to "com.qidian.QDReader",
        "youtube" to "com.google.android.youtube",
        "instagram" to "com.instagram.android",
        "snssdk" to "com.ss.android.ugc.aweme",
    )

    /** 取链接 scheme 的正则；scheme 之后的内容不参与判断。 */
    private val SCHEME_ONLY = Regex("^([a-zA-Z][a-zA-Z0-9+.-]*):.*")

    /** 淘宝系域名与短链：闲鱼分享和淘宝分享共用这些域名。 */
    fun isTaobaoFamilyHost(url: String?): Boolean {
        val host = ClipboardLinkRules.hostOf(url) ?: return false
        return host == "tb.cn" ||
            host.endsWith(".tb.cn") ||
            host == "taobao.com" ||
            host.endsWith(".taobao.com") ||
            host == "tmall.com" ||
            host.endsWith(".tmall.com")
    }

    fun isShoppingUrl(url: String?): Boolean {
        val host = ClipboardLinkRules.hostOf(url) ?: return false
        for (shopping in SHOPPING_HOSTS) {
            if (host == shopping || host.endsWith(".$shopping")) return true
        }
        return false
    }

    fun appPackageForUrl(url: String?): String? {
        val host = ClipboardLinkRules.hostOf(url) ?: return null
        for ((key, value) in HOST_APPS) {
            if (host == key || host.endsWith(".$key")) return value
        }
        return null
    }

    /** 深链 scheme 对应的包名；scheme 未登记或登记为空（如 `geo`）时返回 null。 */
    fun appPackageForScheme(uri: String?): String? {
        if (uri == null) return null
        val match = SCHEME_ONLY.matchEntire(ClipboardTextRules.javaTrim(uri)) ?: return null
        return SCHEME_APPS[match.groupValues[1].lowercase(Locale.ROOT)]
    }

    /** 分享文案是否带有闲鱼标记，不区分大小写。 */
    fun isXianyuShare(text: String): Boolean = XIANYU_MARKERS.any { text.contains(it, ignoreCase = true) }
}

/**
 * 链接判定：从剪贴板文本里取出 http(s) 链接或 app 深链，并给出气泡正文与域名。
 *
 * 分享文案会把链接裹在推广语里，因此按子串查找链接而不是要求整行匹配；
 * 整段文本只在没有任何 http(s) 链接时才当作 app 深链，先后顺序见 [ClipboardClassifyRules]。
 */
internal object ClipboardLinkRules {
    /** 链接建议正文（去掉 scheme 后）的最大长度：同域的不同分享链接靠路径区分，正文保留域名与路径，超过这个长度则截断，避免撑破气泡。 */
    private const val LINK_DISPLAY_MAX = 64

    private val HTTP_URL = Regex("(?i)https?://[^\\s<>\"'，。；、）】》〉」』]+")
    private val URL_TRAILING = Regex("[.,;:!?)\\]}>]+$")
    private val BARE_HOST = Regex(
        "(?i)^(?:[a-z0-9-]+\\.)+[a-z]{2,}(?::\\d{1,5})?(?:[/?#]\\S*)?$",
    )
    private val DEEP_LINK = Regex("^([a-zA-Z][a-zA-Z0-9+.-]*)://(\\S{3,})$")

    /** 去掉文本中全部 http(s) 链接后的文本：分享卡片里的地址与电话要在这份文本上扫描。 */
    fun stripUrls(text: String): String = HTTP_URL.replace(text, " ")

    /** 文本里的第一个 http(s) URL；分享文案会把链接裹在推广语里，因此按子串查找。 */
    fun firstUrl(text: String?): String? {
        if (text == null) return null
        val value = ClipboardTextRules.javaTrim(text)
        val found = HTTP_URL.find(value)
        if (found != null) return stripTrailingUrlPunctuation(found.value)
        if (BARE_HOST.matches(value)) {
            return "https://" + stripTrailingUrlPunctuation(value)
        }
        return null
    }

    /**
     * 文本里的每一条 http(s) 链接，按出现顺序、去掉重复。
     *
     * 复制聊天记录、收藏夹或分享合集时一次会有多条链接，每条各自成为一条建议，因此全部返回；
     * 没有链接时返回空列表（再由 [deepLink] 判断是不是 app 深链）。
     */
    fun allUrls(text: String): List<String> {
        val value = ClipboardTextRules.javaTrim(text)
        val found = mutableListOf<String>()
        for (match in HTTP_URL.findAll(value)) {
            val url = stripTrailingUrlPunctuation(match.value)
            if (url.isNotEmpty() && !found.contains(url)) found.add(url)
            if (found.size >= ClipboardKinds.MAX_RESULTS) break
        }
        if (found.isEmpty() && BARE_HOST.matches(value)) {
            found.add("https://" + stripTrailingUrlPunctuation(value))
        }
        return found
    }

    /**
     * 链接建议的气泡正文：去掉 scheme、保留域名与路径，过长截断。
     *
     * 多条链接同域时（三个微博分享链接）只有路径能区分它们，
     * 所以正文不能只写域名。
     */
    fun linkDisplay(url: String): String {
        var value = url
        val scheme = value.indexOf("://")
        if (scheme >= 0) value = value.substring(scheme + 3)
        return if (value.length <= LINK_DISPLAY_MAX) {
            value
        } else {
            value.substring(0, LINK_DISPLAY_MAX - 1) + "…"
        }
    }

    /** app 深链：整段文本是 `scheme://...` 形式且 scheme 不是 http / https，例如 `taobao://item/123`；不是时返回 null。 */
    fun deepLink(text: String?): String? {
        if (text == null) return null
        val value = ClipboardTextRules.javaTrim(text)
        val match = DEEP_LINK.matchEntire(value) ?: return null
        val scheme = match.groupValues[1].lowercase(Locale.ROOT)
        if (scheme == "http" || scheme == "https") return null
        return value
    }

    /** URL 的域名：转小写并去掉 scheme、端口、路径与查询串；为空时返回 null。 */
    fun hostOf(url: String?): String? {
        if (url == null) return null
        var value = ClipboardTextRules.javaTrim(url)
        val scheme = value.indexOf("://")
        if (scheme >= 0) value = value.substring(scheme + 3)
        val slash = value.indexOf('/')
        if (slash >= 0) value = value.substring(0, slash)
        val query = value.indexOf('?')
        if (query >= 0) value = value.substring(0, query)
        val fragment = value.indexOf('#')
        if (fragment >= 0) value = value.substring(0, fragment)
        val at = value.indexOf('@')
        if (at >= 0) value = value.substring(at + 1)
        val port = value.indexOf(':')
        if (port >= 0) value = value.substring(0, port)
        value = value.lowercase(Locale.ROOT)
        return if (value.isEmpty()) null else value
    }

    private fun stripTrailingUrlPunctuation(url: String): String {
        var value = URL_TRAILING.replace(url, "")
        while (value.endsWith(")") && count(value, '(') < count(value, ')')) {
            value = value.substring(0, value.length - 1)
        }
        return value
    }

    private fun count(value: String, target: Char): Int {
        var total = 0
        for (element in value) {
            if (element == target) total++
        }
        return total
    }
}

/**
 * 剪贴板载荷的文本判定：哪些内容不参与分类，多个条目的文本如何合并成一份。
 *
 * system_server 的剪贴板钩子与 SystemUI 的即时建议监听共用这些判定，两条来路的结论一致。
 */
internal object ClipboardPayloadRules {
    /**
     * 文件 / 图片 / URI 的复制不属于可执行文本，不产生建议。
     *
     * 文件管理器、相册、下载管理器复制文件时 ClipData 里是 `content://` 或 `file://`，
     * `coerceToText` 多数情况下退化成 `/storage/emulated/0/...` 形式的路径，按这些前缀判定。
     */
    fun isFileOrUriPayload(text: String?): Boolean {
        val value = text?.trim().orEmpty()
        if (value.isEmpty()) return true
        return value.startsWith("/") ||
            value.startsWith("content://") ||
            value.startsWith("file://") ||
            value.startsWith("media://") ||
            value.startsWith("storage/")
    }

    /**
     * 各条目的文本合并成参与分类的文本。
     *
     * 多数应用把一次复制的内容放入一个条目，多段选中后批量复制的应用会给出多个条目；
     * 全部条目都要参与分类，只取第一个条目会漏掉其后条目里的链接。
     * 条目按原顺序以换行连接，重复的条目只保留第一个。
     *
     * @param itemCount 剪贴板的条目数。
     * @param partAt 读取指定条目的文本；按条目下标逐个调用，读取失败或没有文本时返回 null。
     */
    fun textOf(itemCount: Int, partAt: (Int) -> String?): String {
        if (itemCount == 0) return ""
        if (itemCount == 1) {
            return partAt(0)
                .orEmpty()
                .trim()
        }
        val parts = ArrayList<String>(itemCount)
        for (index in 0 until itemCount) {
            val part =
                partAt(index)
                    .orEmpty()
                    .trim()
            if (part.isNotEmpty() && !parts.contains(part)) parts.add(part)
        }
        return parts.joinToString("\n")
    }
}

/**
 * 电话号码判定。
 *
 * 整段文本是可拨号码时直接采用；否则在去掉链接后的文本里按行查找「电话：」一类的电话行
 * （分享地点卡片会把电话单独写成一行）。返回的号码已去掉空白、括号、连字符一类分隔符。
 */
internal object ClipboardPhoneRules {
    // --- 电话 -------------------------------------------------------------------------
    private val PHONE_TEXT = Regex("(?i)^(?:tel:)?[+]?[\\d\\s()\\-—–]{5,28}$")
    private val PHONE_SEPARATORS = Regex("[\\s()\\-—–]")
    private val CN_MOBILE = Regex("^1[3-9]\\d{9}$")
    private val CN_LANDLINE = Regex("^0\\d{9,11}$")
    private val CN_LOCAL = Regex("^[2-9]\\d{6,7}$")
    private val CN_SERVICE = Regex("^(?:[48]00\\d{3,7}|\\d{5})$")
    private val INTL_PHONE = Regex("^\\+\\d{8,15}$")

    /** 分享地点卡片里电话行的引导词。 */
    private val PHONE_LABEL = Regex(
        "(?i)^(?:联系)?(?:电话|手机|手机号|手机号码|座机|热线|tel|phone)\\s*[:：]?\\s*",
    )

    /** 可拨号码；不是电话号码时返回 null。 */
    fun phoneNumber(text: String?): String? {
        if (text == null) return null
        val value = ClipboardTextRules.javaTrim(text)
        if (value.length < 5 || value.length > 40) return null
        if (!PHONE_TEXT.matches(value)) return null
        var digits = PHONE_SEPARATORS.replace(value, "")
        if (digits.regionMatches(0, "tel:", 0, 4, ignoreCase = true)) digits = digits.substring(4)
        if (digits.startsWith("0086")) digits = "+86" + digits.substring(4)
        if (digits.startsWith("+")) {
            return if (INTL_PHONE.matches(digits)) digits else null
        }
        if (CN_MOBILE.matches(digits) ||
            CN_LANDLINE.matches(digits) ||
            CN_LOCAL.matches(digits) ||
            CN_SERVICE.matches(digits)
        ) {
            return digits
        }
        return null
    }

    /** 独立成行的第一个电话号码（地点卡片会写成「电话：xxx」）。 */
    fun phoneInLines(text: String?): String? {
        if (text == null || !text.contains("\n")) return null
        for (rawLine in ClipboardTextRules.LINE_BREAK.split(text)) {
            val line = ClipboardTextRules.javaTrim(PHONE_LABEL.replaceFirst(ClipboardTextRules.javaTrim(rawLine), ""))
            val number = phoneNumber(line)
            if (number != null) return number
        }
        return null
    }
}

/**
 * 普通文字搜索判定：剪贴板文本是一个词或一小段话时，给出「用浏览器搜索」的建议。
 *
 * 至少含一个字母或汉字才产生建议，纯数字、标点、emoji 不产生建议；
 * 较长、无空格且不含汉字的单个片段更像口令、密钥或哈希，同样不产生建议。
 */
internal object ClipboardSearchRules {
    /** 搜索词的最大长度：超长文本截取开头作为搜索词，不因超长放弃搜索建议。 */
    private const val SEARCH_MAX_CHARS = 120

    /** 至少含一个字母或汉字才作为搜索建议；纯数字、标点、emoji 不产生建议。 */
    private val SEARCHABLE = Regex("[A-Za-z\\u4e00-\\u9fa5]")

    /** 折叠连续空白（含全角空格），多行文本压成一行再搜。 */
    private val SEARCH_WHITESPACE = Regex("[\\s\\u3000]+")

    /**
     * 搜索词，即折叠空白后的文本；不满足搜索条件时返回 null。
     *
     * 长文本不再因超过搜索词上限而放弃：截取开头 [SEARCH_MAX_CHARS] 个字符作为搜索词，
     * 复制整段文章同样弹出「搜索」气泡；口令、密钥、哈希样式的片段仍不产生建议。
     */
    fun searchQuery(text: String?): String? {
        if (text == null) return null
        val normalized = SEARCH_WHITESPACE.replace(text, " ").trim()
        // 单字同样允许搜索：过滤条件只有空串。
        if (normalized.isEmpty()) return null
        if (!SEARCHABLE.containsMatchIn(normalized)) return null
        // 较长、无空格且不含汉字的单个片段更像口令、密钥或哈希，不作为搜索建议。
        if (normalized.length > 40 && !normalized.contains(' ') &&
            !ClipboardTextRules.HAS_CJK.containsMatchIn(normalized)
        ) {
            return null
        }
        return ClipboardTextRules.shorten(normalized, SEARCH_MAX_CHARS)
    }
}

/**
 * 剪贴板文本的语言判定：简体中文之外的文本一律按外语处理。
 *
 * 判定只用 Unicode script 区段与一张繁体专用字表，不依赖第三方库：
 * 含假名即日文；繁体专用字超过汉字总数两成即繁体中文；外文字母超过汉字的 1.5 倍即外语为主；
 * 其余按简体中文处理。「复制内容」建议据此给外语正文追加「调用系统翻译」气泡。
 */
internal object ClipboardLanguageRules {
    /** 繁体专用字：只出现在繁体文本里，简体文本使用的是它们的简化字。 */
    private val TRADITIONAL_ONLY: Set<Char> = "們個這後裡麼於與來對說話語誰謝請讓認識記憶談論證評訪設計訓詞詩誠詳誤讀變訂討講傳偉價僅從眾儀優億負貢傷時間為書長東車馬鳥龍風飛雲電學覺見觀聽經過約關開門問閱閒飯館飲養愛應該當發機樣權歲業樂橋檢標國圖圓園場塊壓極幾廣慶廢動務勝區醫華萬葉藝藥處備復複體貝財買賣資費質賽賬軍輸轉邊運達遠選遞遲適遺郵鄉錄錯鎮鏡陽際難頭顯願類魚鹽麗點黨齊豐號濟灣熱燈獨獲獎貓獻環現親畫療蓋準溝滅滾漢潤澤濃烏無損揮揚攝敵數榮構檔歐殘溫漸驚驗鬥織結絕統繼續紅級線練總銀鐵錢鋼鍵鎖議訴試調諒誼謀諧絲緊維績聯腦臉臨舉艦艱補裝賠贈趕軌較輔輛輪辦辭遷釋賓賴趙軟輕載衝衛廳廚靈條慣楊樹獅豬獸積種穩窮競節雞鴨鵝鹹醜麥齒龜霧頻蘋術婦媽妝實寧寶專導層屬島巖帳幣張強彈徵戲戶拋據擊擔擬敗牽視覽訊課諾諸賀賈購貧貼貨貴譽護譯係麵鬚捨製颱雖隨歡進還連週沒樓氣壞懷態憂藍蝦蠟襪觸謠躍內兒卻廠顧鐘響產臺歷曆韓頂項順須驅鬆鬧鮮償涼減濕牆殺詢跡陰餘".toSet()

    /**
     * 这段文本是否为外语（非简体中文）。
     *
     * 无汉字的文本一律按外语（纯数字与标点不进入分类，不影响结果）；
     * 汉字文本依次按三项判定：含假名即日文；繁体专用字超过汉字总数的两成即繁体中文；
     * 外文字母超过汉字的 1.5 倍（汉字不足字母总数的四成）即外语为主；其余按简体中文。
     */
    fun isForeignText(text: String?): Boolean {
        if (text.isNullOrEmpty()) return false
        var han = 0
        var kana = 0
        var foreignLetters = 0
        var traditional = 0
        for (ch in text) {
            when (ch.code) {
                in 0x2e80..0x2eff, in 0x3400..0x4dbf, in 0x4e00..0x9fff, in 0xf900..0xfaff -> {
                    han++
                    if (ch in TRADITIONAL_ONLY) traditional++
                }
                in 0x3040..0x30ff, in 0x31f0..0x31ff -> kana++
                in 0x41..0x5a, in 0x61..0x7a, in 0xc0..0x24f, in 0x370..0x3ff, in 0x1f00..0x1fff,
                in 0x400..0x4ff, in 0x590..0x5ff, in 0x600..0x6ff, in 0x900..0x97f,
                in 0xe00..0xe7f, in 0x1100..0x11ff, in 0x3130..0x318f, in 0xac00..0xd7a3 -> foreignLetters++
                else -> {}
            }
        }
        if (han == 0) return true
        if (kana > 0) return true
        if (traditional * 5 > han) return true
        return foreignLetters * 2 > han * 3
    }
}

/**
 * 剪贴板文本共用的字符判定与规整：行分隔、汉字 / 数字判定、裁剪与截断。
 *
 * 电话、链接、地址、搜索各条规则引用同一处定义，保证各类别看到的是同一份文本。
 */
internal object ClipboardTextRules {
    /** 含汉字。 */
    val HAS_CJK = Regex("[\\u4e00-\\u9fa5]")

    /** 含数字。 */
    val HAS_DIGIT = Regex("\\d")

    /** 地点卡片扫描用的行分隔符。 */
    val LINE_BREAK = Regex("[\\r\\n]+")

    /** 文本含其中任意一个词时为真。 */
    fun containsAny(value: String, words: Array<String>): Boolean {
        for (word in words) {
            if (value.contains(word)) return true
        }
        return false
    }

    /**
     * 与 Java `String.trim()` 相同的裁剪：只去掉 <= ' ' 的字符。
     *
     * Kotlin 的 trim() 还会去掉中文分享文本里常见的全角空格 U+3000 等 Unicode 空白，
     * 改变电话 / URL / 地址正则看到的内容，因此各类别统一使用这一处裁剪。
     */
    fun javaTrim(value: String): String = value.trim { it <= ' ' }

    /** 超过 [max] 个字符时截取前 [max] 个字符。 */
    fun shorten(value: String, max: Int): String {
        return if (value.length <= max) value else value.substring(0, max)
    }
}

// 即时建议：剪贴板规则、去重窗口、手电筒状态、触发条件与数据类型。



/**
 * 一条剪贴板分类结果里参与判定的部分。
 *
 * @param kind 类目编号，取值与剪贴板分类器的类目常量一致。
 * @param value 规整后的载荷文本。
 */
internal data class ImmediateSuggestionClipItem(val kind: Int, val value: String)

/**
 * 「复制内容」建议的纯判定：整批签名、建议编号、正文与标题的取值、链接打开目标的优先级。
 *
 * 类目的稳定标签由分类器提供，经 [kindTag] 传入；本对象不读取剪贴板，也不查询应用。
 */
internal object ImmediateSuggestionClipboardRules {
    /**
     * 一批剪贴板结果的去重签名：值非空的结果按「类目=文本」以分号连接。
     *
     * system_server 广播与本进程监听拿到的是同一份文本、同一个分类器，整批签名一定一致；
     * 只看第一条会把「一次复制多条链接」判错。
     */
    fun signatureOf(items: List<ImmediateSuggestionClipItem>): String =
        items.asSequence()
            .filter { it.value.isNotEmpty() }
            .joinToString(separator = SIGNATURE_SEPARATOR) { it.kind.toString() + "=" + it.value }

    /**
     * 每条结果的建议 id。
     *
     * 同一个类目在一批里出现多次时（多个链接）按出现顺序编号，各占一个队列位，
     * 不会在气泡队列中相互覆盖；只出现一次的类目不加编号。
     *
     * @param kindTag 类目的稳定标签。
     */
    fun suggestionIds(
        items: List<ImmediateSuggestionClipItem>,
        kindTag: (Int) -> String,
    ): List<String> {
        val totals = HashMap<Int, Int>()
        for (item in items) totals[item.kind] = (totals[item.kind] ?: 0) + 1
        val seen = HashMap<Int, Int>()
        return items.map { item ->
            val number = (seen[item.kind] ?: 0) + 1
            seen[item.kind] = number
            val base = ImmediateSuggestionTypes.CLIPBOARD + ":" + kindTag(item.kind)
            if ((totals[item.kind] ?: 1) > 1) base + ":" + number else base
        }
    }

    /** 搜索类目的气泡正文：超过 [SEARCH_BODY_MAX_CHARS] 个字符时截断并加省略号。 */
    fun searchBody(query: String): String =
        if (query.length <= SEARCH_BODY_MAX_CHARS) {
            query
        } else {
            query.substring(0, SEARCH_BODY_MAX_CHARS) + SEARCH_BODY_ELLIPSIS
        }

    /** 翻译类目的气泡正文：与搜索正文同一套截断，超长文本截断并加省略号。 */
    fun translateBody(text: String): String =
        if (text.length <= SEARCH_BODY_MAX_CHARS) {
            text
        } else {
            text.substring(0, SEARCH_BODY_MAX_CHARS) + SEARCH_BODY_ELLIPSIS
        }

    /**
     * 链接类目的气泡正文：优先用原始复制文本，其次域名，最后用链接本身。
     *
     * 正文要带上路径：一次复制多条同域链接时只有路径能把它们区分开，仅写域名会生成多条相同建议。
     *
     * @param display 原始复制文本（已截短）。
     * @param hostName 链接的域名。
     * @param value 链接本身。
     */
    fun linkBody(display: String, hostName: String?, value: String): String =
        display.takeIf { it.isNotEmpty() }
            ?: hostName?.takeIf { it.isNotEmpty() }
            ?: value

    /** 用指定应用打开的气泡标题。 */
    fun openAppTitle(label: CharSequence): String =
        OPEN_TITLE_PREFIX + label + OPEN_TITLE_SUFFIX

    /**
     * 认不出具体应用时链接的气泡标题：有浏览器就写明用哪个浏览器打开，没有则按类目给出通用标题。
     *
     * @param shopping 是否为购物链接。
     * @param browserLabel 浏览器的应用名；返回 null 表示没有可指名的浏览器。
     */
    fun browserFallbackTitle(shopping: Boolean, browserLabel: () -> CharSequence?): String =
        browserLabel()?.let { openAppTitle(it) }
            ?: if (shopping) SHOPPING_LINK_TITLE else LINK_TITLE

    /**
     * 网页分享域名对应的应用注册域名（`applink.<host>`）。
     * 国内分享短链多是网页域名，应用只在自己的 applink 域名上注册了入口。
     * 没有域名或已经带前缀时返回 null。
     */
    fun appLinkHost(host: String?): String? {
        if (host == null || host.startsWith(APP_LINK_PREFIX)) return null
        return APP_LINK_PREFIX + host
    }

    /**
     * 包名是否为浏览器：按包名判断。
     *
     * 包名判断只是「浏览器」分类查询的补充，不能代替分类查询：国内浏览器（Via、夸克、UC 等）的
     * 包名不一定带 browser 字样，只按包名判断会漏掉它们。
     */
    fun isBrowserPackageName(packageName: String): Boolean {
        val normalized = packageName.lowercase(Locale.ROOT)
        return normalized.contains("browser") || normalized.contains("chrome") ||
            normalized.contains("edge") || normalized.contains("firefox") ||
            normalized.contains("opera") || normalized.contains("quark") ||
            normalized == "mark.via" || normalized.contains("ucmobile") ||
            normalized.contains("sogou") || normalized.contains("baidu.searchbox") ||
            normalized.contains("qihoo") || normalized.contains("vivo.browser") ||
            normalized.contains("mi.globalbrowser") || normalized.contains("miui.browser")
    }

    /**
     * 一条链接优先由哪个目标打开：三层依次判断，前一层没有结果才轮到后一层。
     *
     * 1. 归属应用能处理原链接；
     * 2. 归属应用能处理改写成 applink 域名后的链接；
     * 3. 系统列出的第一个非浏览器应用。
     *
     * 归属应用未安装时跳过前两层。三层都没有结果时返回 null，由调用方退回浏览器。
     *
     * @param appPackage 分类器给出的归属应用包名，可能为空。
     * @param isInstalled 应用是否已安装。
     * @param resolveInApp 在归属应用内解析原链接。
     * @param resolveAppLinkInApp 在归属应用内解析改写成 applink 域名后的链接。
     * @param firstNonBrowser 系统列出的第一个非浏览器应用。
     */
    fun <T> linkTarget(
        appPackage: String?,
        isInstalled: (String) -> Boolean,
        resolveInApp: (String) -> T?,
        resolveAppLinkInApp: (String) -> T?,
        firstNonBrowser: () -> T?,
    ): T? {
        if (appPackage != null && isInstalled(appPackage)) {
            resolveInApp(appPackage)?.let { return it }
            resolveAppLinkInApp(appPackage)?.let { return it }
        }
        return firstNonBrowser()
    }

    private const val SIGNATURE_SEPARATOR = ";"

    /** 搜索类目气泡正文的最大长度（字符数）。 */
    private const val SEARCH_BODY_MAX_CHARS = 40

    /** 搜索类目正文截断后的省略号。 */
    private const val SEARCH_BODY_ELLIPSIS = "…"

    private const val OPEN_TITLE_PREFIX = "用"
    private const val OPEN_TITLE_SUFFIX = "打开"
    private const val SHOPPING_LINK_TITLE = "打开购物链接"
    private const val LINK_TITLE = "打开链接"
    private const val APP_LINK_PREFIX = "applink."
}

/**
 * 「保存文件」建议的去重窗口：同一路径在 [DEDUPE_WINDOW_MS] 内再次到达时不再弹出。
 *
 * 每个通过去重的路径都会被记录，记录先于其后的条件（MT管理器是否安装）判断：
 * 没有安装 MT管理器时的到达同样占用窗口，随后同一路径的到达按重复处理。
 *
 * @param now 单调时钟的当前时刻（毫秒）；由调用方注入，判定本身不依赖时钟来源。
 */
internal class ImmediateSuggestionFileSaveDedupe(private val now: () -> Long) {
    private var lastPath: String? = null
    private var lastAcceptedAt = 0L

    /** 这条路径是否可以弹出；可以弹出时记录路径与时刻，判为重复时不改动记录。 */
    fun accepts(path: String): Boolean {
        val time = now()
        if (path == lastPath && time - lastAcceptedAt < DEDUPE_WINDOW_MS) return false
        lastPath = path
        lastAcceptedAt = time
        return true
    }

    private companion object {
        /** 同一路径重复到达仍判为重复的时间窗（毫秒）。 */
        const val DEDUPE_WINDOW_MS = 2_500L
    }
}

/** 「保存文件」建议的文件类型：决定气泡中心显示缩略图、应用图标还是哪一种字形。 */
internal enum class FileSaveIconKind {
    /** 图片：解码缩略图；解码失败时显示图片类型图标。 */
    IMAGE,

    /** 视频：取首个同步帧作缩略图；失败时显示视频类型图标。 */
    VIDEO,

    /** 安装包（apk）：显示包内应用的图标；解析失败时显示 APK 类型图标。 */
    APP,

    /** 压缩包。 */
    ARCHIVE,

    /** 文档：文本（txt）、Office、PDF、电子书。 */
    DOCUMENT,

    /** 脚本：shell、批处理、PowerShell 与解释执行的脚本语言。 */
    SCRIPT,

    /** 结构化文本与代码：json、xml、html、配置与各语言源码。 */
    CODE,

    /** 音频。 */
    AUDIO,

    /** 其它或未知类型：显示通用文件图标。 */
    GENERIC,
}

/** 文件类型图标的规格：画在图标上的类型缩写与主色（ARGB，纯数值，便于 JVM 单测）。 */
internal data class FileSaveIconSpec(val label: String, val color: Long)

/**
 * 「保存文件」建议的文件类型表与缩略图规则：按扩展名分类，给出类型图标的缩写与主色，以及解码的采样倍率与目标边长。
 *
 * 图片与视频解码成缩略图，安装包取应用图标，三类都由媒体存储进程解码后随广播交给 SystemUI；
 * 其余类型在 SystemUI 按 [iconSpecOf] 的规格画类型图标。这里的尺寸上限同时约束两端：
 * 发送端按 [targetPx] 解码，接收端只接受不超过 [MAX_RECEIVED_PX] 的位图。
 */
internal object ImmediateSuggestionFileSaveThumbnail {
    /** 气泡中心图标的直径（dp），与气泡几何的图标半径 20dp 一致。 */
    const val ICON_DIAMETER_DP = 40

    /** 缩略图边长的下限与上限（像素）。 */
    const val MIN_PX = 96
    const val MAX_PX = 256

    /** 接收端接受的位图长边上限（像素）：再大的位图按异常输入丢弃。 */
    const val MAX_RECEIVED_PX = 512

    /** 类型图标上的缩写最多几个字符：再长的扩展名截断，保证在纸张上放得下。 */
    const val LABEL_MAX_CHARS = 5

    private val IMAGE_EXTENSIONS =
        setOf("jpg", "jpeg", "png", "gif", "webp", "heic", "heif", "bmp")
    private val VIDEO_EXTENSIONS =
        setOf("mp4", "mov", "mkv", "3gp", "webm", "m4v", "avi", "ts", "mts", "wmv", "flv", "mpg", "mpeg", "rmvb", "rm")
    private val APP_EXTENSIONS = setOf("apk")
    private val ARCHIVE_EXTENSIONS =
        setOf("zip", "rar", "7z", "tar", "gz", "tgz", "bz2", "tbz", "xz", "txz", "zst", "lz4", "jar", "war", "iso", "cab")
    private val DOCUMENT_EXTENSIONS =
        setOf(
            "txt", "log", "md", "markdown", "rtf",
            "pdf", "doc", "docx", "docm", "xls", "xlsx", "xlsm", "ppt", "pptx", "pptm",
            "odt", "ods", "odp", "epub", "mobi", "chm", "djvu", "wps", "et", "dps",
        )
    private val SCRIPT_EXTENSIONS =
        setOf(
            "sh", "bash", "zsh", "bat", "cmd", "ps1", "vbs",
            "py", "rb", "php", "lua", "pl", "js", "ts", "r",
        )
    private val CODE_EXTENSIONS =
        setOf(
            "json", "xml", "html", "htm", "csv", "tsv",
            "ini", "cfg", "conf", "yaml", "yml", "toml", "properties", "sql",
            "kt", "kts", "java", "c", "cpp", "h", "cs", "go", "rs", "swift", "m", "mm", "dart", "gradle", "pro", "css",
        )
    private val AUDIO_EXTENSIONS =
        setOf("mp3", "flac", "wav", "ogg", "oga", "m4a", "aac", "wma", "ape", "opus", "mid", "midi", "amr", "aiff", "aif")

    // ---- 类型图标的配色（ARGB）：同一家族同色，缩写写在家族对应的纸张上 ----
    private const val COLOR_APP = 0xFF388E3C
    private const val COLOR_ARCHIVE = 0xFF8D6E00
    private const val COLOR_PDF = 0xFFD32F2F
    private const val COLOR_DOC = 0xFF1976D2
    private const val COLOR_XLS = 0xFF2E7D32
    private const val COLOR_PPT = 0xFFEF6C00
    private const val COLOR_EBOOK = 0xFF00695C
    private const val COLOR_TEXT = 0xFF546E7A
    private const val COLOR_CODE = 0xFF512DA8
    private const val COLOR_SCRIPT = 0xFF5D4037
    private const val COLOR_AUDIO = 0xFFC2185B
    private const val COLOR_VIDEO = 0xFF7B1FA2
    private const val COLOR_IMAGE = 0xFF00838F

    /**
     * 各语言与格式的品牌色（ARGB）：表里有的扩展名用各自的颜色，一种语言一种样式；
     * 没有登记的用所在家族的默认色（脚本的 [COLOR_SCRIPT]、源码与配置的 [COLOR_CODE]）。
     * 黄色等过亮的品牌色改用同色系的深色，保证白色缩写可读。
     */
    private val BRAND_COLORS =
        mapOf(
            // 脚本：shell、批处理、PowerShell 与解释执行的语言
            "sh" to 0xFF4EAA25, "bash" to 0xFF4EAA25, "zsh" to 0xFF4EAA25,
            "bat" to 0xFF4A6FA5, "cmd" to 0xFF4A6FA5, "ps1" to 0xFF012456, "vbs" to 0xFF1F4E9C,
            "py" to 0xFF3776AB, "rb" to 0xFFCC342D, "php" to 0xFF777BB4, "lua" to 0xFF1A4FA0,
            "pl" to 0xFF3973AC, "js" to 0xFFB8860B, "r" to 0xFF276DC3,
            // 源码
            "kt" to 0xFF7F52FF, "kts" to 0xFF7F52FF, "java" to 0xFFE76F00,
            "c" to 0xFF0288D1, "cpp" to 0xFF1565C0, "h" to 0xFF1565C0, "cs" to 0xFF68217A,
            "go" to 0xFF00ADD8, "rs" to 0xFFB7410E, "swift" to 0xFFF05138, "dart" to 0xFF0175C2,
            "m" to 0xFF3B6E8C, "mm" to 0xFF3B6E8C, "gradle" to 0xFF02303A, "pro" to 0xFF546E7A,
            "sql" to 0xFF00758F,
            // 结构化文本与配置
            "json" to 0xFF7CB342, "xml" to 0xFF795548, "html" to 0xFFE44D26, "htm" to 0xFFE44D26,
            "css" to 0xFF1572B6, "csv" to 0xFF2E7D32, "tsv" to 0xFF2E7D32,
            "ini" to 0xFF546E7A, "cfg" to 0xFF546E7A, "conf" to 0xFF546E7A, "yaml" to 0xFF546E7A,
            "yml" to 0xFF546E7A, "toml" to 0xFF546E7A, "properties" to 0xFF546E7A,
        )

    /** 源码与配置里不便直接截断的扩展名：按习惯写缩写。 */
    private val CODE_LABELS =
        mapOf(
            "gradle" to "GRAD",
            "properties" to "PROPS",
        )

    /** 文档家族的缩写：成套格式共用一个名字（doc / docx 都是 DOC）。 */
    private val DOCUMENT_LABELS =
        mapOf(
            "md" to "MD", "markdown" to "MD",
            "doc" to "DOC", "docx" to "DOC", "docm" to "DOC",
            "xls" to "XLS", "xlsx" to "XLS", "xlsm" to "XLS",
            "ppt" to "PPT", "pptx" to "PPT", "pptm" to "PPT",
        )

    private val DOCUMENT_COLORS =
        mapOf(
            "pdf" to COLOR_PDF,
            "doc" to COLOR_DOC, "docx" to COLOR_DOC, "docm" to COLOR_DOC,
            "xls" to COLOR_XLS, "xlsx" to COLOR_XLS, "xlsm" to COLOR_XLS,
            "ppt" to COLOR_PPT, "pptx" to COLOR_PPT, "pptm" to COLOR_PPT,
            "epub" to COLOR_EBOOK, "mobi" to COLOR_EBOOK, "chm" to COLOR_EBOOK, "djvu" to COLOR_EBOOK,
        )

    /** 该路径的文件类型：按文件名扩展名判断，大小写不敏感；未知扩展名归 [FileSaveIconKind.GENERIC]。 */
    fun kindOf(path: String): FileSaveIconKind {
        val extension = extensionOf(path)
        return when {
            extension in IMAGE_EXTENSIONS -> FileSaveIconKind.IMAGE
            extension in VIDEO_EXTENSIONS -> FileSaveIconKind.VIDEO
            extension in APP_EXTENSIONS -> FileSaveIconKind.APP
            extension in ARCHIVE_EXTENSIONS -> FileSaveIconKind.ARCHIVE
            extension in DOCUMENT_EXTENSIONS -> FileSaveIconKind.DOCUMENT
            extension in SCRIPT_EXTENSIONS -> FileSaveIconKind.SCRIPT
            extension in CODE_EXTENSIONS -> FileSaveIconKind.CODE
            extension in AUDIO_EXTENSIONS -> FileSaveIconKind.AUDIO
            else -> FileSaveIconKind.GENERIC
        }
    }

    /** 该路径是否值得在媒体存储进程解码：图片与视频取缩略图，安装包取应用图标。 */
    fun isCandidate(path: String): Boolean =
        when (kindOf(path)) {
            FileSaveIconKind.IMAGE, FileSaveIconKind.VIDEO, FileSaveIconKind.APP -> true
            else -> false
        }

    /** 该路径是否是视频：视频缩略图取首个同步帧，解码开销高于图片。 */
    fun isVideo(path: String): Boolean = kindOf(path) == FileSaveIconKind.VIDEO

    /**
     * 类型图标表：按扩展名给出图标上的缩写与主色；未知类型返回 null，调用方用通用文件图标。
     *
     * 缩写默认取扩展名的大写（最多 [LABEL_MAX_CHARS] 个字符），Office 等成套格式用家族名。
     * 颜色：安装包、压缩包、音频等按家族配色；脚本、源码、配置按语言或格式各自的品牌色（[BRAND_COLORS]），
     * 一种语言一种样式。安装包、图片、视频在正常情况下显示应用图标或缩略图，这里的规格只是解码失败时的退路。
     */
    fun iconSpecOf(path: String): FileSaveIconSpec? {
        val extension = extensionOf(path)
        return when (kindOf(path)) {
            FileSaveIconKind.APP -> FileSaveIconSpec("APK", COLOR_APP)
            FileSaveIconKind.ARCHIVE -> FileSaveIconSpec(abbreviation(extension), COLOR_ARCHIVE)
            FileSaveIconKind.DOCUMENT ->
                FileSaveIconSpec(
                    DOCUMENT_LABELS[extension] ?: abbreviation(extension),
                    DOCUMENT_COLORS[extension] ?: COLOR_TEXT,
                )
            FileSaveIconKind.SCRIPT -> FileSaveIconSpec(abbreviation(extension), BRAND_COLORS[extension] ?: COLOR_SCRIPT)
            FileSaveIconKind.CODE ->
                FileSaveIconSpec(
                    CODE_LABELS[extension] ?: abbreviation(extension),
                    BRAND_COLORS[extension] ?: COLOR_CODE,
                )
            FileSaveIconKind.AUDIO -> FileSaveIconSpec(abbreviation(extension), COLOR_AUDIO)
            FileSaveIconKind.VIDEO -> FileSaveIconSpec(abbreviation(extension), COLOR_VIDEO)
            FileSaveIconKind.IMAGE -> FileSaveIconSpec(abbreviation(extension), COLOR_IMAGE)
            FileSaveIconKind.GENERIC -> null
        }
    }

    /** 扩展名的大写缩写；超过 [LABEL_MAX_CHARS] 时截断。 */
    private fun abbreviation(extension: String): String =
        extension.uppercase(Locale.ROOT).take(LABEL_MAX_CHARS)

    /** 缩略图的目标边长：按气泡图标直径与屏幕密度换算，并限制在 [MIN_PX, MAX_PX]。 */
    fun targetPx(density: Float): Int =
        (ICON_DIAMETER_DP * density).toInt().coerceIn(MIN_PX, MAX_PX)

    /**
     * 图片解码的采样倍率（2 的幂）：保证解码结果的长边不小于 [targetPx]，
     * 之后再精确缩放到目标边长，避免先缩得过小再放大发虚。
     */
    fun sampleSize(width: Int, height: Int, targetPx: Int): Int {
        var sample = 1
        var longest = maxOf(width, height)
        while (longest / 2 >= targetPx) {
            sample *= 2
            longest /= 2
        }
        return sample
    }

    /** 接收端收到的位图是否可用于气泡：边长为正且不超过 [MAX_RECEIVED_PX]。 */
    fun isUsable(width: Int, height: Int): Boolean =
        width > 0 && height > 0 && maxOf(width, height) <= MAX_RECEIVED_PX

    /**
     * 文件名的扩展名（小写）；没有扩展名时为空串。目录名里的点不算。
     *
     * 末尾的纯数字后缀是下载器给重名文件加的序号（QQ 把重复保存的安装包存成 base.apk.1），
     * 去掉序号再看真正的扩展名；去掉后没有扩展名（report.1）仍按无扩展名处理。
     */
    private fun extensionOf(path: String): String {
        var name = path.substringAfterLast('/')
        while (true) {
            val dot = name.lastIndexOf('.')
            if (dot < 0 || dot == name.length - 1) return ""
            val extension = name.substring(dot + 1).lowercase(Locale.ROOT)
            if (extension.all { it.isDigit() }) {
                name = name.substring(0, dot)
                // 序号前面没有文件名（只有 ".1"）就不再剥，按无扩展名处理。
                if (name.isEmpty()) return ""
                continue
            }
            return extension
        }
    }
}

/**
 * 「复制内容」建议的整批去重窗口：system_server 广播与本进程监听两条来路共用。
 *
 * 同一批结果在 [DEDUPE_WINDOW_MS] 内再次到达时判为重复。只有 [markShown] 刷新窗口，
 * 判为重复的到达不延长窗口。
 *
 * @param now 单调时钟的当前时刻（毫秒）；由调用方注入，判定本身不依赖时钟来源。
 */
internal class ImmediateSuggestionClipboardDedupe(private val now: () -> Long) {
    private var lastSignature: String? = null
    private var lastShownAt = 0L

    /**
     * 这一批是不是刚刚已经弹过。
     * 空签名不参与去重；时钟只在签名与上一批相同时读取。
     */
    fun isDuplicate(signature: String): Boolean =
        signature.isNotEmpty() &&
            signature == lastSignature &&
            now() - lastShownAt < DEDUPE_WINDOW_MS

    /** 记录这一批已经弹出，从此刻起计算去重窗口。 */
    fun markShown(signature: String) {
        lastSignature = signature
        lastShownAt = now()
    }

    private companion object {
        /** 同一批结果重复到达仍判为重复的时间窗（毫秒）。 */
        const val DEDUPE_WINDOW_MS = 2_500L
    }
}

/** 手电筒状态变化后，「打开手电」建议要执行的动作。 */
internal enum class ImmediateSuggestionTorchStep {
    /** 仍有其它摄像头开着：既不重新计时也不撤回。 */
    Unchanged,

    /** 重新计时：延时到达后由触发条件决定是否弹出。 */
    ScheduleSuggestion,

    /** 撤回建议，并取消尚未执行的延时。 */
    DismissSuggestion,
}

/**
 * 手电筒开启状态的跟踪，以及「打开手电」建议的计时与撤回条件。
 *
 * 任一摄像头开启手电筒都重新计时；关闭后已没有摄像头处于手电筒开启状态时撤回建议。
 * 关闭后仍有摄像头开着时，既不重新计时也不撤回：常驻的建议继续有效。
 */
internal class ImmediateSuggestionTorchState {
    private val activeIds = HashSet<String>()

    /** 当前处于手电筒开启状态的摄像头。 */
    val activeCameraIds: Set<String> get() = activeIds

    /** 记录一次手电筒状态变化，并给出建议要执行的动作。 */
    fun onTorchModeChanged(cameraId: String, enabled: Boolean): ImmediateSuggestionTorchStep {
        if (enabled) {
            activeIds.add(cameraId)
            return ImmediateSuggestionTorchStep.ScheduleSuggestion
        }
        activeIds.remove(cameraId)
        return if (activeIds.isEmpty()) {
            ImmediateSuggestionTorchStep.DismissSuggestion
        } else {
            ImmediateSuggestionTorchStep.Unchanged
        }
    }
}

/**
 * 即时建议各场景的触发与撤回条件。
 *
 * 每个条件对应场景入口处的一道提前返回。宿主读取（设置开关、前台应用、手电筒与耳机状态）一律经 lambda 传入，
 * 轮到该条件时才读取：开关关闭的场景不读取其余宿主状态，前台应用只在前置条件都满足后读取。
 */
internal object ImmediateSuggestionTriggerRules {
    /**
     * 「打开手电」建议是否弹出：建议开关打开、仍有摄像头处于手电筒开启状态、前台不是相机。
     *
     * @param isEnabled 「打开手电」的建议开关；每次读取都取最新设置。
     * @param torchActive 仍有摄像头处于手电筒开启状态；开关打开后才读取。
     * @param foregroundPackage 前台应用包名；开关打开且手电筒仍开启时才读取。
     */
    fun torchSuggestionAllowed(
        isEnabled: () -> Boolean,
        torchActive: () -> Boolean,
        foregroundPackage: () -> String?,
    ): Boolean {
        if (!isEnabled() || !torchActive()) return false
        return !isCameraForeground(foregroundPackage())
    }

    /** 前台应用的包名含 camera 即视为相机，匹配不区分大小写。 */
    fun isCameraForeground(foregroundPackage: String?): Boolean =
        foregroundPackage != null &&
            foregroundPackage.lowercase(Locale.ROOT).contains(CAMERA_PACKAGE_MARKER)

    /**
     * 「耳机音乐」建议是否继续解析音乐应用：建议开关打开、音频服务可用、当前没有音乐在播放、有耳机连接。
     *
     * @param hasAudioService 宿主是否提供音频服务；没有时后两项都无法读取。
     * @param isMusicActive 当前是否有音乐在播放；开关打开且音频服务可用后才读取。
     * @param headsetConnected 是否有耳机连接；没有音乐在播放时才读取。
     */
    fun musicSuggestionAllowed(
        isEnabled: () -> Boolean,
        hasAudioService: Boolean,
        isMusicActive: () -> Boolean,
        headsetConnected: () -> Boolean,
    ): Boolean {
        if (!isEnabled() || !hasAudioService) return false
        return !isMusicActive() && headsetConnected()
    }

    /** 这批音频设备里是否有耳机：设备类型落在耳机类型集合内即算。 */
    fun containsHeadsetType(deviceTypes: Collection<Int>, headsetTypes: Set<Int>): Boolean =
        deviceTypes.any { headsetTypes.contains(it) }

    /** 音频设备移除后「耳机音乐」建议是否撤回：没有任何耳机保持连接时撤回。 */
    fun musicSuggestionRevoked(headsetConnected: Boolean): Boolean = !headsetConnected

    /**
     * 「应用安装」建议是否弹出：建议开关打开，且新装的应用不是收到安装广播时的前台应用。
     *
     * 新装应用在建议弹出前已被切到前台时不再弹出：用户已经在使用它。
     *
     * @param foregroundAtReceive 收到安装广播时的前台应用包名。
     */
    fun installedAppSuggestionAllowed(
        isEnabled: () -> Boolean,
        packageName: String,
        foregroundAtReceive: String?,
    ): Boolean = isEnabled() && packageName != foregroundAtReceive

    /**
     * 「保存文件」建议的路径是否可用：非空，且位于共享存储或应用私有目录之下。
     * 路径不可用时不读取建议开关。
     */
    fun savedFilePathAccepted(path: String): Boolean {
        if (path.isEmpty()) return false
        return path.startsWith(SAVED_FILE_STORAGE_PREFIX) || path.startsWith(SAVED_FILE_PRIVATE_PREFIX)
    }

    /**
     * 剪贴板文本是否进入分类：非空、不超过 [CLIPBOARD_TEXT_MAX_CHARS]、与上一次记录的文本不同、
     * 不是文件或 URI 载荷。
     *
     * 文件载荷的判定只在前三道闸都通过后执行。
     *
     * @param previousText 上一次进入分类的文本。
     * @param isFileOrUriPayload 文本是否为文件或 URI 载荷；前三道闸都通过后才读取。
     */
    fun clipboardTextAccepted(
        text: String,
        previousText: String?,
        isFileOrUriPayload: (String) -> Boolean,
    ): Boolean {
        if (text.isEmpty() || text.length > CLIPBOARD_TEXT_MAX_CHARS || text == previousText) return false
        return !isFileOrUriPayload(text)
    }

    /** 建议标识为空时按「复制内容」的主条目处理。 */
    fun suggestionId(requestedId: String): String =
        if (requestedId.isEmpty()) ImmediateSuggestionTypes.CLIPBOARD else requestedId

    /**
     * 建议是否让位给 ColorOS 原生剪贴板浮层、延迟展示。
     *
     * 只有「复制内容」的主条目（建议 id 恰为类型标识）让位；同一次复制的其余结果立即出现，
     * 否则一批建议会被逐条拖延。
     *
     * @param nativeClipboardAvailable 原生剪贴板浮层是否可用；只对主条目读取。
     */
    fun yieldsToNativeClipboard(suggestionId: String, nativeClipboardAvailable: () -> Boolean): Boolean =
        suggestionId == ImmediateSuggestionTypes.CLIPBOARD && nativeClipboardAvailable()

    /**
     * 用户亲手划掉建议气泡后，哪些场景需要据此改变后续行为。
     *
     * 只有「保持常亮」需要：它有跨轮冷却，被划掉一次后，下一轮变暗起点即解除冷却；
     * 其余场景的建议没有跨轮冷却，划掉即结束。
     */
    fun releasesCooldownOnUserDismiss(suggestionId: String): Boolean =
        suggestionId == ImmediateSuggestionTypes.KEEP_AWAKE

    /** 相机类应用包名的识别片段。 */
    private const val CAMERA_PACKAGE_MARKER = "camera"

    /** 保存文件建议接受的共享存储路径前缀。 */
    private const val SAVED_FILE_STORAGE_PREFIX = "/storage/"

    /** 保存文件建议接受的应用私有目录路径前缀。 */
    private const val SAVED_FILE_PRIVATE_PREFIX = "/data/user/"

    /** 参与分类的剪贴板文本长度上限（字符数）。 */
    private const val CLIPBOARD_TEXT_MAX_CHARS = 4096
}

/**
 * 即时建议各场景的类型标识与停留时间取值。
 *
 * 类型标识有三处用途，取值必须一致：建议气泡的建议 id、气泡队列键的后缀（`suggestion:<id>`）、
 * 设置界面按类型选择对应的开关。SystemUI 侧的入口类以同名常量转出这些取值，定义只保留在这一处。
 */
internal object ImmediateSuggestionTypes {
    /** 打开手电：手电筒持续开启时建议关闭。 */
    const val FLASHLIGHT = "flashlight"

    /** 耳机音乐：耳机接入且没有音乐在播放时建议打开音乐应用。 */
    const val MUSIC = "music"

    /** 应用安装：新装应用后建议打开。 */
    const val APP_INSTALL = "app_install"

    /** 复制内容：剪贴板文本可执行时按类目给出建议。 */
    const val CLIPBOARD = "clipboard"

    /** 保持常亮：屏幕即将变暗时建议保持常亮。 */
    const val KEEP_AWAKE = "keep_awake"

    /** 文件保存：文件保存后建议用 MT管理器打开。 */
    const val FILE_SAVE = "file_save"

    /** 建议停留时间：0 = 跟随「气泡停留」设置，停留多久由用户决定，到时自行消失。 */
    const val USE_BUBBLE_TIMEOUT = 0

    /** 建议停留时间：-1 = 不按「气泡停留」计时，一直保留到场景结束或用户操作（仅「打开手电」建议）。 */
    const val KEEP_UNTIL_DISMISSED = -1

    /** 建议弹出后的停留秒数；取值非 0，即覆盖「气泡停留」设置。 */
    const val FIXED_TIMEOUT_SECONDS = 10
}
