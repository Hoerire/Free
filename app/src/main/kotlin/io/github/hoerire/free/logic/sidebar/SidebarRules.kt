package io.github.hoerire.free.logic.sidebar

import java.nio.charset.StandardCharsets
import io.github.hoerire.free.config.PinnedTarget
import io.github.hoerire.free.config.KnownPackages

/**
 * 调用宿主成员时按参数描述符选取的占位实参。
 *
 * 宿主成员的参数位置由结构解析给出，模块侧只要求实参类型合法、不关心大多数参数的取值，
 * 因此基本类型按 JVM 描述符给零值；对象、数组与 Void 没有零值时传 null，取不到值的后果由调用方按返回值判断。
 */
internal object AllAppsCallArguments {
    /** 基本类型描述符对应的零值；对象、数组与 Void 的描述符返回 null。 */
    fun zeroValue(descriptor: String): Any? =
        when (descriptor) {
            "Z" -> false
            "B" -> 0.toByte()
            "C" -> '\u0000'
            "S" -> 0.toShort()
            "I" -> 0
            "J" -> 0L
            "F" -> 0f
            "D" -> 0.0
            else -> null
        }

    /**
     * 宿主内联工厂方法的占位实参。
     *
     * boolean 位沿用宿主调用点的实参（第一个为 false、第二个为 true），其余类型取零值；
     * 接口类型的实参由调用方提供，本实现不假设接口的具体内容。
     *
     * @param descriptor 参数的 JVM 描述符。
     * @param booleanIndex 该参数是第几个 boolean 参数，从 0 起计。
     * @param interfaceArgument 接口类型参数的实参；只对以 L 开头的描述符调用。
     */
    fun hostFactory(
        descriptor: String,
        booleanIndex: Int,
        interfaceArgument: (String) -> Any?,
    ): Any? =
        when {
            descriptor == "Z" -> booleanIndex == HOST_FACTORY_TRUE_BOOLEAN_INDEX
            descriptor == "I" -> 0
            descriptor == "J" -> 0L
            descriptor == "F" -> 0f
            descriptor == "D" -> 0.0
            descriptor.startsWith("L") -> interfaceArgument(descriptor)
            else -> zeroValue(descriptor)
        }

    /** 宿主内联工厂的 boolean 参数里取 true 的那一个的序号。 */
    private const val HOST_FACTORY_TRUE_BOOLEAN_INDEX = 1
}

/**
 * 「更多」面板条目点击的纯逻辑：判断被点的一行是否与宿主列表对齐，以及点中当前前台应用时是否改为切换为普通小窗。
 *
 * 宿主的点击实现按索引读取 currentDataList。收藏与最近由模块侧重排后，适配器里的一行与宿主列表
 * 同一索引的条目未必是同一个对象，按索引分发会打开错误的条目，因此先判断是否对齐，不对齐时按 alias 回查。
 */
internal object AllAppsClickPolicy {
    /** EntryBean 的 type 为此值的条目是工具（例如扫一扫、付款码），不在系统的应用表里。 */
    const val TOOL_TYPE = 0

    /**
     * 适配器第 [index] 行是否就是宿主列表第 [index] 个条目（同一个对象）。
     * 索引、条目或列表任一缺失，或索引超出列表范围，都不算对齐。
     */
    fun isRowAligned(index: Int?, item: Any?, list: List<*>?): Boolean =
        index != null && item != null && list != null && index in list.indices && list[index] === item

    /**
     * 点击最终要处理的条目：对齐时就是被点的那一行，不对齐时按 alias 在宿主列表里回查，查不到为 null。
     *
     * @param sameAlias 判断宿主列表里的条目是否带有该 alias；只在不对齐且被点的行有 alias 时逐条调用。
     */
    fun clickedRow(
        aligned: Boolean,
        item: Any?,
        alias: String?,
        list: List<*>?,
        sameAlias: (Any?, String) -> Boolean,
    ): Any? =
        when {
            aligned -> item
            alias != null -> list?.firstOrNull { sameAlias(it, alias) }
            else -> null
        }

    /**
     * 被点的条目是否就是当前前台应用（包名与用户都相同）。
     * 同包名的分身与主应用只差用户，不比较用户会把点分身当成点当前应用。
     *
     * @param focusedPackage 前台应用的包名；只在条目不是工具且有包名时读取。
     * @param focusedUserId 前台应用所在的用户；只在包名相同之后读取。
     */
    fun isFocusedApp(
        isTool: Boolean,
        entry: AllAppsLabelKey,
        focusedPackage: () -> String?,
        focusedUserId: () -> Int,
    ): Boolean =
        !isTool && entry.packageName != null && entry.packageName == focusedPackage() && entry.userId == focusedUserId()
}

/**
 * 条目标签键（宿主 labels 的 key 字段）解析出的包名与用户。
 *
 * 分身与系统原生条目的键形如 `包名#activity#userId`，末段是用户编号；
 * 键不足三段或末段不是数字时按主用户处理。
 *
 * @param packageName 键的首段；首段为空或键没有内容时为 null。
 * @param userId 用户编号，主用户为 0。
 */
internal data class AllAppsLabelKey(val packageName: String?, val userId: Int) {
    companion object {
        private const val SEGMENT_SEPARATOR = '#'
        private const val MAIN_USER_ID = 0

        /** 含用户编号的键的段数：不足三段的键没有用户段。 */
        private const val SEGMENTS_WITH_USER = 3

        /** 解析标签键；键为 null 时包名为 null、用户为主用户。 */
        fun parse(key: Any?): AllAppsLabelKey {
            val segments = key?.toString()?.split(SEGMENT_SEPARATOR).orEmpty()
            return AllAppsLabelKey(
                packageName = segments.firstOrNull()?.takeIf { it.isNotEmpty() },
                userId = if (segments.size >= SEGMENTS_WITH_USER) segments.last().toIntOrNull() ?: MAIN_USER_ID else MAIN_USER_ID,
            )
        }
    }
}

/**
 * 更多面板适配器补绑的轮询间隔。
 *
 * 适配器的创建可能晚于会话准备完成，因而错过创建通知；本实现改为按递增间隔轮询面板视图树里已挂载的适配器，
 * 直到绑定成功或间隔用尽。
 */
internal object AllAppsEndpointAdapterSchedule {
    private val FALLBACK_DELAYS_MS = longArrayOf(60L, 150L, 350L, 700L, 1300L, 2200L)

    /**
     * 第 [attempt] 次轮询之前的等待间隔（毫秒），从 0 起计。
     * 次数用尽时为 null，调用方不再安排轮询。
     */
    fun fallbackDelayMs(attempt: Int): Long? = FALLBACK_DELAYS_MS.getOrNull(attempt)
}

/**
 * 更多面板会话的准入判定：开窗、提交与脉冲推进的前置条件，以及环境许可的组成。
 *
 * 前置条件里既有数值比较，也有宿主读取（环境状态、系统服务、原生侧栏状态）。宿主读取一律经 lambda 传入并保持短路：
 * 前一项不成立时不读取后一项，注定被拒绝的请求因此不会再去查询系统服务。
 */
internal object AllAppsEndpointGate {
    /** 一次脉冲对当前会话的处置。 */
    enum class Pulse {
        /** 环境不再允许：按中止结束会话。 */
        Abort,

        /** 会话已提交：不再推进。 */
        Hold,

        /** 会话超过期限：按已清理结束会话。 */
        Clean,

        /** 继续推进会话，并等待下一次脉冲。 */
        Promote,
    }

    /**
     * OPEN 请求能否开窗。
     *
     * 四项都是前置条件：会话自己的期限、调用方给的期限、环境许可、原生侧栏确实已收起。
     *
     * @param sessionDeadline 会话的期限（uptime 毫秒）；[now] 不小于它即拒绝。
     * @param now 当前时刻（uptime 毫秒）。
     * @param requestDeadlineValid OPEN 请求自带的期限是否有效；会话期限未过时才计算。
     * @param environmentAllowed 当前环境是否允许显示面板；两项期限都有效时才读取。
     * @param sidebarHidden 原生侧栏是否已收起；环境允许时才读取。
     */
    fun canOpen(
        sessionDeadline: Long,
        now: Long,
        requestDeadlineValid: () -> Boolean,
        environmentAllowed: () -> Boolean,
        sidebarHidden: () -> Boolean,
    ): Boolean =
        now < sessionDeadline &&
            requestDeadlineValid() &&
            environmentAllowed() &&
            sidebarHidden()

    /**
     * CONFIRM 请求能否提交。
     *
     * @param sessionDeadline 会话的期限（uptime 毫秒）；[now] 不小于它即拒绝。
     * @param now 当前时刻（uptime 毫秒）。
     * @param environmentAllowed 当前环境是否允许显示面板；会话期限未过时才读取。
     * @param windowShown 面板窗口当前是否在显示；环境允许时才读取。
     */
    fun canCommit(
        sessionDeadline: Long,
        now: Long,
        environmentAllowed: () -> Boolean,
        windowShown: () -> Boolean,
    ): Boolean =
        now < sessionDeadline &&
            environmentAllowed() &&
            windowShown()

    /**
     * 一次脉冲如何处置当前会话。
     *
     * 判定顺序就是读取顺序：环境不允许时不读取会话阶段与时钟，会话已提交时不读取时钟。
     *
     * @param environmentAllowed 当前环境是否允许显示面板。
     * @param live 会话是否已提交；环境允许时才读取。
     * @param expired 会话是否已超过期限；会话未提交时才读取。
     */
    fun pulse(
        environmentAllowed: () -> Boolean,
        live: () -> Boolean,
        expired: () -> Boolean,
    ): Pulse =
        when {
            !environmentAllowed() -> Pulse.Abort
            live() -> Pulse.Hold
            expired() -> Pulse.Clean
            else -> Pulse.Promote
        }

    /**
     * 当前环境是否允许显示面板：手势环境允许、当前用户在前台、屏幕未锁定、系统设置里的侧边栏总开关已打开。
     *
     * 侧边栏总开关关闭后侧边栏进程仍然存活，面板却已不可用，因此不能只看模块自身的环境状态。
     *
     * @param gestureAllowed 模块的手势环境是否允许；每次判定都刷新锁屏状态。
     * @param userForeground 当前用户是否在前台；手势环境允许时才读取。
     * @param unlocked 屏幕是否未锁定；当前用户在前台时才读取。
     * @param sidebarEnabled 系统设置里的侧边栏总开关是否打开；前三项都成立时才读取。
     */
    fun environmentAllowed(
        gestureAllowed: () -> Boolean,
        userForeground: () -> Boolean,
        unlocked: () -> Boolean,
        sidebarEnabled: () -> Boolean,
    ): Boolean {
        if (!gestureAllowed()) return false
        if (!userForeground()) return false
        if (!unlocked()) return false
        return sidebarEnabled()
    }
}

/**
 * 宿主原生侧栏状态变化的判定：是否拦截宿主对主面板状态的写入，以及状态变化是否中止模块会话。
 *
 * 模块面板显示期间，原生侧栏不能进入全部应用面板状态：宿主会把原生侧栏窗口盖在模块面板窗口上，
 * 暴露未经模块过滤的原厂列表。其余状态属于侧栏收起、转场的正常切换，不得拦截。
 *
 * 本对象同时给出相关日志码：阶段、主面板状态、期望状态与主面板视图挂载情况按固定顺序拼在状态名之后。
 */
internal object AllAppsEndpointNativeState {
    /** 日志里表示状态名缺失的占位。 */
    private const val NULL_STATE = "NULL"

    /** 日志里表示主面板状态取不到的占位。 */
    private const val UNSET_STATE = "UNSET"

    /** 日志里表示没有进行中会话的阶段占位。 */
    private const val NO_PHASE = "NONE"

    /** 日志里表示结构解析没有给出期望状态的占位。 */
    private const val NO_EXPECTATION = "-"

    /**
     * 是否拦截宿主对主面板状态的写入。
     *
     * 只有会话进行中、且写入的状态名正是结构解析给出的全部应用面板状态时才拦截；
     * 拦截其它状态会让宿主的侧栏收起与转场失效。
     *
     * @param sessionActive 端点未释放且有进行中的会话。
     * @param expected 结构解析给出的全部应用面板状态名；状态名存在且有会话时才读取。
     */
    fun shouldSuppress(state: String?, sessionActive: Boolean, expected: () -> String?): Boolean {
        if (state == null) return false
        if (!sessionActive) return false
        return state == expected()
    }

    /**
     * 原生侧栏的状态变化是否中止当前会话。
     *
     * 贴边浮标显示表示原生侧栏已收起，无需处理。仍在 Loading 的会话把状态变化当作侧栏收起或转场的中间态：
     * 只记录，由会话推进在期限内等待侧栏收起，不在此处中止。
     */
    fun cancelsSession(state: String, phase: AllAppsEndpointPhase): Boolean {
        if (AllAppsSidebarState.isHidden(state)) return false
        return phase != AllAppsEndpointPhase.Loading
    }

    /** 主面板状态的写入被拦截时的日志码。 */
    fun suppressedCode(state: String?, phase: AllAppsEndpointPhase, mainState: String?): String =
        "ALL_APPS_NATIVE_STATE_SUPPRESSED_" + (state ?: NULL_STATE) +
            "_PHASE_" + phase.name +
            "_MAIN_" + (mainState ?: UNSET_STATE)

    /** 原生侧栏状态第一次出现某个取值时的日志码。 */
    fun observedCode(
        state: String?,
        phase: AllAppsEndpointPhase?,
        mainState: String?,
        expected: String?,
        hostAttached: Boolean,
    ): String =
        "ALL_APPS_NATIVE_STATE_" + (state ?: NULL_STATE) +
            context(phase, mainState, expected, hostAttached)

    /** 原生侧栏进入全部应用面板状态而中止会话的日志码；状态名之后的上下文与 [observedCode] 相同。 */
    fun cancelCode(
        state: String,
        phase: AllAppsEndpointPhase?,
        mainState: String?,
        expected: String?,
        hostAttached: Boolean,
    ): String =
        "ALL_APPS_NATIVE_STATE_CANCEL_" + state +
            context(phase, mainState, expected, hostAttached)

    private fun context(
        phase: AllAppsEndpointPhase?,
        mainState: String?,
        expected: String?,
        hostAttached: Boolean,
    ): String =
        "_PHASE_" + (phase?.name ?: NO_PHASE) +
            "_MAIN_" + (mainState ?: UNSET_STATE) +
            "_EXPECT_" + (expected ?: NO_EXPECTATION) +
            "_ATTACHED_" + hostAttached
}

/**
 * 更多面板一次会话的推进阶段，声明顺序即推进顺序。
 *
 * 只有 Loaded 能开窗，只有 OnScreen 能提交，其余阶段收到对应的交易码一律忽略：
 * binder 重试会让同一条消息重复到达，不按阶段过滤就会重复开窗或重复回复。
 *
 * 阶段名会写进日志码（`_PHASE_` 之后），取值不得改动。
 */
internal enum class AllAppsEndpointPhase {
    /** 等待视觉目标与内容页就绪，尚未回复 READY。 */
    Loading,

    /** 内容页已就绪并已回复 READY，可以开窗。 */
    Loaded,

    /** 窗口正在入场，尚未回复 SHOWN。 */
    Revealing,

    /** 入场动画已结束并已回复 SHOWN，可以提交。 */
    OnScreen,

    /** 已回复 COMMITTED，之后的关闭与清理由面板自己完成。 */
    Live,
}

/**
 * 更多面板会话的接纳与终结规则：新请求何时取代现有会话，会话结束时回复哪一种终结结果。
 */
internal object AllAppsEndpointSessionRules {
    /** 日志里表示主面板状态取不到的占位。 */
    private const val UNSET_STATE = "UNSET"

    /** 日志里表示结构解析没有给出期望状态的占位。 */
    private const val NO_EXPECTATION = "-"

    /**
     * 现有会话是否已被新的 PREPARE 取代：仍在 Loading，或已超过自己的期限。
     *
     * 同一时间只允许一个会话。被取代的会话先回复「已清理」，新请求才被接受；
     * 否则上一轮没有等到内容就绪的会话会把下一次触发直接拒成「已中止」。
     */
    fun isStale(existingPhase: AllAppsEndpointPhase, now: Long, existingDeadline: Long): Boolean =
        existingPhase == AllAppsEndpointPhase.Loading || now >= existingDeadline

    /**
     * 面板窗口关闭后是否按「已中止」回复：会话已提交，或已向调用方回复过「退场开始」。
     *
     * 已回复「退场开始」的会话不能再回复「已清理」，否则调用方会以为面板从未显示。
     */
    fun closesAsAborted(live: Boolean, exitStarted: Boolean): Boolean = live || exitStarted

    /**
     * 清理结束后是否沿用请求的终结结果。
     *
     * 清理过程中出现异常时结果不可信，改为「已中止」；已回复「退场开始」之后不能再回复「已清理」，
     * 否则调用方会以为面板从未显示。
     *
     * @param requestedCleaned 请求的终结结果是否为「已清理」。
     */
    fun keepsResult(clean: Boolean, exitStarted: Boolean, requestedCleaned: Boolean): Boolean =
        clean && !(exitStarted && requestedCleaned)

    /**
     * 会话推进时原生侧栏尚未收起的日志码；主面板状态每变化一次输出一条。
     *
     * @param mainState 宿主主面板当前的状态名；取不到时记为 UNSET。
     * @param expected 结构解析给出的全部应用面板状态名；没有时记为 -。
     */
    fun sidebarPendingCode(mainState: String?, expected: String?): String =
        "ALL_APPS_PROMOTE_STATE_" + (mainState ?: UNSET_STATE) +
            "_EXPECT_" + (expected ?: NO_EXPECTATION)
}

/**
 * 「更多」面板条目启动顺序的纯逻辑：工具通道与按 EntryBean 启动谁先，以及旧 EntryBean 布局下分身的识别。
 *
 * 每个入口是否执行成功只有执行后才知道，因此这里只决定调用次序：宿主读取与启动动作由调用方以 lambda 提供，
 * 前一个入口执行成功时，后面的入口不再执行。
 */
internal object AllAppsEntryLaunchPolicy {
    /**
     * 显示行分发的兜底顺序：工具先走工具通道，其余条目先按 EntryBean 启动。
     * 工具不在系统的应用表里，按 EntryBean 启动找不到入口；其余条目按 EntryBean 才能落到用户点的那一项。
     *
     * @param alias 条目的工具别名；为 null 或为空时不走工具通道。
     * @return 是否有入口执行成功。
     */
    fun dispatchFallback(
        alias: String?,
        isTool: Boolean,
        launchTool: (String) -> Boolean,
        launchBean: () -> Boolean,
    ): Boolean {
        val tryTool = { alias != null && alias.isNotEmpty() && launchTool(alias) }
        return if (isTool) tryTool() || launchBean() else launchBean() || tryTool()
    }

    /**
     * 直接拉起一个条目：有别名时先走工具通道，工具通道没有执行成功时输出一次诊断，再按 EntryBean 启动。
     *
     * @param onToolMissed 工具通道没有承接这次点击时的诊断；只在按 EntryBean 启动之前调用，至多一次。
     * @return 是否有入口执行成功。
     */
    fun launchEntry(
        alias: String?,
        onToolMissed: () -> Unit,
        launchTool: (String) -> Boolean,
        launchBean: () -> Boolean,
    ): Boolean {
        if (alias != null && alias.isNotEmpty() && launchTool(alias)) return true
        onToolMissed()
        return launchBean()
    }

    /** 旧 EntryBean 布局下的启动判定结果。 */
    data class LegacyDecision(
        /** 是否为分身；旧布局用布尔 isCloned 表示分身。 */
        val clone: Boolean,
        /** 是否由模块侧按 EntryBean 显式拉起；判断见 [PanelEntryLaunchPolicy.shouldLaunchSelf]。 */
        val launchSelf: Boolean,
        /** 分身保留宿主点击时是否需要输出诊断；只在旧布局且为分身时为 true。 */
        val cloneUsesHostClick: Boolean,
    )

    /**
     * 旧 EntryBean 布局下的启动判定：先识别分身，再决定是否由模块侧显式拉起。
     *
     * @param isCloned 读取 EntryBean 的 isCloned 字段；只在旧布局下调用，现代布局不读取该字段。
     * @param hasEntry 是否取到 EntryBean。
     */
    fun legacyDecision(
        legacyLayout: Boolean,
        isTool: Boolean,
        isCloned: () -> Boolean?,
        hasEntry: Boolean,
    ): LegacyDecision {
        val clone = legacyLayout && isCloned() == true
        return LegacyDecision(
            clone = clone,
            launchSelf = PanelEntryLaunchPolicy.shouldLaunchSelf(legacyLayout, isTool, clone, hasEntry),
            cloneUsesHostClick = legacyLayout && clone,
        )
    }
}

/**
 * 「更多」面板分组标题改写的纯逻辑：决定按屏幕纵坐标排序后的标题各段是否改写、是否停止重试。
 *
 * 数据层的标题在某些布局里不直接渲染（横屏尤其明显），宿主原生的两段标题文本都是「工具」；
 * 使用模块数据源时前两段分别是固定条目与最近条目，因此第一段改写为「收藏」、第二段改写为「最近」，
 * 第三段是宿主原生工具组，保持「工具」。
 */
internal object AllAppsGroupTitles {
    /** 会被识别为分组标题的原生文案；文本命中这些值的标题 View 才参与改写。 */
    val HOST_TITLE_LABELS: Set<String> = hashSetOf("工具", "应用", "收藏", "最近")

    /** 第一段标题改写后的文案。 */
    const val PINNED_TITLE = "收藏"

    /** 第二段标题改写后的文案。 */
    const val RECENT_TITLE = "最近"

    /** 一次改写的结论。 */
    data class Plan(
        /** 第一段标题是否需要改写为「收藏」。 */
        val renameFirstToPinned: Boolean,
        /** 第二段标题是否需要改写为「最近」。 */
        val renameSecondToRecent: Boolean,
        /** 两段标题是否都已到位；为 true 后调用方停止重试。 */
        val done: Boolean,
    )

    /**
     * 按屏幕纵坐标排好序的标题文案决定本次改写；没有标题时不改写，返回 null。
     *
     * - 只找到「最近」一段（没有固定条目）时保持原样并停止重试：把唯一的标题改成「收藏」会让最近分组顶着错误的标题。
     * - 找到第二段后停止重试：滚动会回收标题行，继续按新的纵坐标改写会改到其它分组。
     *
     * @param texts 各段标题的当前文案，按屏幕纵坐标升序；除单段「最近」的识别外，比较时不去除首尾空白。
     */
    fun plan(texts: List<String?>): Plan? {
        if (texts.isEmpty()) return null
        if (texts.size == SINGLE_TITLE_COUNT && texts[0]?.trim() == RECENT_TITLE) {
            return Plan(renameFirstToPinned = false, renameSecondToRecent = false, done = true)
        }
        return Plan(
            renameFirstToPinned = texts[0] != PINNED_TITLE,
            renameSecondToRecent = texts.size > SINGLE_TITLE_COUNT && texts[1] != RECENT_TITLE,
            done = texts.size > SINGLE_TITLE_COUNT,
        )
    }

    /** 只有一段标题时的段数。 */
    private const val SINGLE_TITLE_COUNT = 1
}

/**
 * 宿主「全部」视图按全屏规格测量一次后，内层卡片矩形的纯逻辑判定。
 *
 * ColorOS 15 的 AllAppPanelView 是一层全屏覆盖容器：onMeasure 忽略父约束、按全屏尺寸测量自己，
 * onLayout 再把内层 COUICardView 摆到按全屏算出的 (marginStart, marginTop)。
 * 内层卡片不铺满容器（有偏移或尺寸更小）时必须把它的矩形交给窗口对齐，直接放进模块卡片会按全屏坐标偏移或裁切；
 * 内容视图直接铺满容器（ColorOS 17）时不需要对齐，保持原路径。
 */
internal object AllAppsHostPanelProbe {
    /** 全屏容器的测量尺寸与内层卡片在容器内的矩形。 */
    data class InnerCard(
        val hostWidth: Int,
        val hostHeight: Int,
        val left: Int,
        val top: Int,
        val width: Int,
        val height: Int,
    )

    /** 宽高都大于 0 才是可用的尺寸。 */
    fun hasSize(width: Int, height: Int): Boolean = width > 0 && height > 0

    /**
     * 内层卡片不铺满全屏容器时返回它的矩形；铺满容器或尺寸无效时返回 null。
     * 尺寸不合法说明这次测量没有产出可用布局，不能交给窗口对齐。
     */
    fun innerCard(
        hostWidth: Int,
        hostHeight: Int,
        left: Int,
        top: Int,
        width: Int,
        height: Int,
    ): InnerCard? {
        if (!hasSize(hostWidth, hostHeight)) return null
        if (!hasSize(width, height)) return null
        if (left == 0 && top == 0 && width == hostWidth && height == hostHeight) return null
        return InnerCard(hostWidth, hostHeight, left, top, width, height)
    }

    /**
     * 全屏容器的直接子视图里代表内层卡片的那一个的索引。
     *
     * 优先取卡片类型的子视图；没有卡片类型的子视图时，只有恰好一个子视图才取它，
     * 子视图不唯一时无法确定该取哪一个，返回 null。
     *
     * @param isCard 按索引判断直接子视图是否为卡片类型；找到第一个命中后不再调用。
     */
    fun directChildIndex(childCount: Int, isCard: (Int) -> Boolean): Int? {
        for (index in 0 until childCount) {
            if (isCard(index)) return index
        }
        return if (childCount == ONLY_CHILD_COUNT) FIRST_CHILD_INDEX else null
    }

    private const val ONLY_CHILD_COUNT = 1
    private const val FIRST_CHILD_INDEX = 0
}

/**
 * 适配器数据变化通知的合并状态：等待处理的通知只安排一次处理，处理时取最近一次通知的来源。
 *
 * 宿主重灌数据时通知成批到达（onChanged、ItemRangeChanged 等），逐个处理会重复改写列表；
 * 已有处理在等待时只更新来源，不重复投递。
 *
 * 只在主线程读写，不做线程同步。
 */
internal class AllAppsMutationGate {
    /** 是否已有等待处理的数据变化。 */
    var pending: Boolean = false
        private set

    /** 最近一次数据变化的来源，只用于诊断。 */
    var source: String = DEFAULT_SOURCE
        private set

    /** 记录一次数据变化；需要投递处理时返回 true，已有处理在等待时返回 false。 */
    fun offer(source: String): Boolean {
        this.source = source
        if (pending) return false
        pending = true
        return true
    }

    /** 处理开始执行：清除等待标志并返回最近一次数据变化的来源。 */
    fun take(): String {
        pending = false
        return source
    }

    /** 面板关闭：丢弃尚未处理的数据变化。 */
    fun reset() {
        pending = false
    }

    companion object {
        /** 还没有任何通知时的来源。 */
        const val DEFAULT_SOURCE = "NOTIFY"
    }
}

/**
 * 适配器刷新请求的合并状态：同一时刻最多投递一次刷新，一次刷新消费积压的全部请求。
 *
 * 恢复模块顺序会在短时间内多次请求刷新，逐次 notify 会让列表在可见期间反复重建；
 * 因此已有刷新在队列中时只记录请求，不再重复投递。
 *
 * 只在主线程读写，不做线程同步。
 */
internal class AllAppsNotifyGate {
    /** 是否有尚未执行的刷新请求。 */
    var pending: Boolean = false
        private set

    /** 刷新是否已投递到主线程队列且尚未开始执行。 */
    var posting: Boolean = false
        private set

    /** 记录一次刷新请求；需要投递刷新时返回 true，已有刷新在队列中时返回 false。 */
    fun request(): Boolean {
        pending = true
        if (posting) return false
        posting = true
        return true
    }

    /** 刷新开始执行：此后的请求可以再次投递。 */
    fun beginFlush() {
        posting = false
    }

    /** 刷新确实执行时清除待处理标志。 */
    fun consume() {
        pending = false
    }

    /** 面板关闭：丢弃尚未执行的刷新请求。 */
    fun reset() {
        pending = false
        posting = false
    }
}

/**
 * 「更多」面板摆放姿态的纯逻辑：按优先级取第一个能判定的姿态来源。
 *
 * 优先级：桌平姿态，其次是本进程 Configuration 的横竖屏，最后才是宿主的横竖屏判定方法。
 * 宿主的 isLandscape / isPortrait 反射调用在横屏下会给出竖屏结果，面板按竖屏高度展开后底部会被屏幕截断，
 * 因此 Configuration 已经给出横竖屏时不再调用宿主判定。
 */
internal object AllAppsPanelPosture {
    /** 面板的摆放姿态，与窗口层的摆放模式一一对应。 */
    enum class Posture { TABLETOP, LANDSCAPE, PORTRAIT, LARGE_PORTRAIT }

    /**
     * @param tabletop 宿主的桌平判定；调用失败或取不到值时为 null。
     * @param configurationLandscape 本进程 Configuration 是否为横屏；桌平判定成立时不读取。
     * @param configurationPortrait 本进程 Configuration 是否为竖屏；Configuration 已判定为横屏时不读取。
     * @param landscape 宿主的横屏判定；只在 Configuration 没有给出横竖屏时调用。
     * @param portrait 宿主的竖屏判定；只在横屏判定没有成立时调用。
     */
    fun decide(
        tabletop: () -> Boolean?,
        configurationLandscape: () -> Boolean,
        configurationPortrait: () -> Boolean,
        landscape: () -> Boolean?,
        portrait: () -> Boolean?,
    ): Posture {
        if (tabletop() == true) return Posture.TABLETOP
        if (configurationLandscape()) return Posture.LANDSCAPE
        if (configurationPortrait()) return Posture.PORTRAIT
        if (landscape() == true) return Posture.LANDSCAPE
        if (portrait() == true) return Posture.PORTRAIT
        return Posture.LARGE_PORTRAIT
    }
}

/**
 * 面板搜索框当前查询词的纯逻辑：取视图树里第一个非空输入，空格记为下划线。
 *
 * 搜索本身由宿主完成；模块侧读取查询词只为判断是否正在搜索。查询词非空期间不恢复模块顺序，
 * 否则把收藏与最近灌回数据会覆盖搜索结果：界面不刷新但数据已被替换，点击第一行会落到收藏组。
 */
internal object AllAppsSearchQuery {
    /** 查询词里的空格替换后的字符。 */
    private const val SPACE_REPLACEMENT = '_'

    /**
     * @param inputCount 搜索框输入框的数量。
     * @param textAt 按顺序读取输入框的文本；找到第一个非空文本后不再读取。
     * @return 第一个非空输入，空格替换为下划线；全部为空时为空串。
     */
    fun current(inputCount: Int, textAt: (Int) -> String?): String {
        for (index in 0 until inputCount) {
            val text = textAt(index)
            if (text != null && text.isNotBlank()) return text.replace(' ', SPACE_REPLACEMENT)
        }
        return ""
    }
}

/**
 * 宿主主面板状态名的纯逻辑判定：只有贴边浮标显示态算作原生侧栏已收起。
 *
 * ALL_APP_DIALOG_SHOWING 是宿主原生全部应用面板正在显示的状态，不能当成收起态放行，
 * 否则模块面板与宿主原生面板会并存。
 */
internal object AllAppsSidebarState {
    /** 贴边浮标显示时宿主主面板的状态名。 */
    const val FLOAT_BAR_SHOWING = "FLOAT_BAR_SHOWING"

    /** 宿主主面板状态名是否表示原生侧栏已收起；取不到状态名时为 false。 */
    fun isHidden(stateName: String?): Boolean = stateName == FLOAT_BAR_SHOWING
}

/**
 * 侧边栏 APK 默认收藏资源 coloros_ep_entry_user 的列表收集器。
 *
 * 资源由若干 list 组成，每个 list 含若干带 type 属性与文本的 item。本类只接收解析器事件并归一成条目规格，
 * 不依赖 Android；采用哪一份 list 由 [PanelFavoriteEntryPolicy.selectDefaultList] 决定。
 */
internal class FavoriteGroupDefaultListCollector {
    private val lists = LinkedHashMap<String, ArrayList<FavoriteItemSpec>>()
    private var listType: String? = null
    private var attrs: HashMap<String, String>? = null
    private var body = StringBuilder()

    /** 进入一个 list：其内条目归入该类型；未写 type 时归入空串键。 */
    fun onListStart(type: String) {
        listType = type
    }

    /** 进入一个 item：属性名统一转小写，与条目规格的属性取值方式一致。 */
    fun onItemStart(attributes: HashMap<String, String>) {
        attrs = attributes
        body = StringBuilder()
    }

    /** 只有位于 item 内的文本才作为条目正文。 */
    fun onText(text: String) {
        if (attrs != null) body.append(text)
    }

    /** 结束一个 item：属性与正文归一成条目规格，归入当前的 list。 */
    fun onItemEnd() {
        val map = attrs
        if (map != null) {
            val spec = PanelFavoriteEntryPolicy.specFromAttributes(map, body.toString())
            if (spec != null) {
                lists.getOrPut(listType ?: "") { ArrayList() }.add(spec)
            }
        }
        attrs = null
        body = StringBuilder()
    }

    fun onListEnd() {
        listType = null
    }

    /** 各 list 的类型键，按出现顺序。 */
    fun keys(): Set<String> = lists.keys

    /** 各 list 的类型键与条目数，用于日志。 */
    fun sizes(): Map<String, Int> = lists.mapValues { it.value.size }

    /** 采用的默认列表；所有 list 都为空时为 null。 */
    fun result(): List<FavoriteItemSpec>? = PanelFavoriteEntryPolicy.selectDefaultList(lists)
}

/**
 * 一个收藏顺序来源：条目规格、写入日志的来源名、是否要求工具条目完整。
 *
 * [strictToolCheck] 为 true 表示该来源是权威顺序：工具代理尚未初始化时造不出工具条目，
 * 不完整的结果不采用，否则收藏条目缺失且无标签；兜底来源按可用条目降级。
 */
internal data class FavoriteOrder(
    val specs: List<FavoriteItemSpec>,
    val source: String,
    val strictToolCheck: Boolean,
)

/** 一个收藏顺序来源构造条目后的结论。 */
internal enum class FavoriteBuildVerdict {
    /** 缺少工具条目且该来源要求完整：整次构造作废，不换下一个来源。 */
    REJECT,

    /** 一条都没有构造出来：换下一个来源。 */
    EMPTY,

    /** 有可用条目：采用该来源。 */
    ACCEPT,
}

internal object FavoriteGroupFavoriteOrder {

    /**
     * 按优先级排列的收藏顺序来源，三个来源各读取一次、顺序固定：
     * 1. 用户 XML（系统侧边栏编辑过收藏后写出的权威顺序）；
     * 2. 系统资源里的默认用户列表（ColorOS 15 未写过 XML 时，系统自身也回退到这份列表）；
     * 3. 模块自己的置顶项（系统资源也拿不到时的兜底）。
     */
    fun candidates(
        userXml: () -> List<FavoriteItemSpec>?,
        defaultResource: () -> List<FavoriteItemSpec>?,
        modulePinned: () -> List<FavoriteItemSpec>?,
    ): List<FavoriteOrder> {
        val out = ArrayList<FavoriteOrder>(3)
        userXml()?.let { out.add(FavoriteOrder(it, "userXml", strictToolCheck = true)) }
        defaultResource()?.let { out.add(FavoriteOrder(it, "defaultResource", strictToolCheck = false)) }
        modulePinned()?.let { out.add(FavoriteOrder(it, "modulePinned", strictToolCheck = false)) }
        return out
    }

    /**
     * 一个来源构造条目后的结论。
     *
     * 结论为 [FavoriteBuildVerdict.REJECT] 时整次构造作废，不换下一个来源：
     * 进程刚起时工具代理与工具助手尚未初始化，造不出工具类条目（只剩应用类），
     * 权威来源的结果不完整时不采用，否则收藏条目缺失且无标签。
     */
    fun verdict(missingTools: Int, builtCount: Int, strictToolCheck: Boolean): FavoriteBuildVerdict = when {
        missingTools > 0 && strictToolCheck -> FavoriteBuildVerdict.REJECT
        builtCount > 0 -> FavoriteBuildVerdict.ACCEPT
        else -> FavoriteBuildVerdict.EMPTY
    }
}

/**
 * 「更多」面板「最近」分组的一条引用：主用户或分身里的一个应用。
 *
 * 键必须是 包名#userId：分身与主应用包名相同，只按包名合并会让分身被主应用吞掉。
 */
internal data class RecentRef(
    val packageName: String,
    val userId: Int,
    val activity: String?,
) {
    val key: String get() = "$packageName#$userId"
}

/**
 * 「最近」引用的解析与合并。
 *
 * 引用有两路来源：system_server 推送的最近任务与 UsageStats 统计。ColorOS 不把游戏写进 UsageStats，
 * 分身也只有推送带得上 userId，所以推送排在前面，统计只补充推送里没有的键。
 */
internal object FavoriteGroupRecentRefs {

    /** 侧边栏宿主与系统框架自身的引用：不是可打开的应用，不进入「最近」。 */
    private const val SIDEBAR_HOST_KEY = "com.coloros.smartsidebar#0"
    private const val FRAMEWORK_KEY = "android#0"

    /**
     * 解析 system_server 推来的条目，三种形态：
     * 包名（主用户）、包名#userId（分身，activity 在构造条目时解析）、包名#userId#activity（分身，activity 由推送方给出）。
     * userId 不是正整数时按主用户处理。
     */
    fun parse(raw: String): RecentRef? {
        val parts = raw.split('#')
        val pkg = parts.firstOrNull()?.takeIf { it.isNotEmpty() } ?: return null
        if (parts.size >= 2) {
            val userId = parts[1].toIntOrNull()
            if (userId != null && userId > 0) {
                return RecentRef(pkg, userId, parts.getOrNull(2)?.takeIf { it.isNotEmpty() })
            }
        }
        return RecentRef(pkg, 0, null)
    }

    /**
     * 合并两路来源并按键去重，先出现的优先；随后剔除宿主自身与系统框架的引用。
     */
    fun merge(pushed: List<String>, usage: List<RecentRef>): List<RecentRef> {
        val ordered = LinkedHashMap<String, RecentRef>()
        pushed.forEach { raw ->
            parse(raw)?.let { ordered.putIfAbsent(it.key, it) }
        }
        usage.forEach { ref ->
            ordered.putIfAbsent(ref.key, ref)
        }
        ordered.remove(SIDEBAR_HOST_KEY)
        ordered.remove(FRAMEWORK_KEY)
        return ordered.values.toList()
    }
}

/** 落盘的一行描述：分组标题，或带所属分组的条目别名。 */
internal sealed class FavoriteRowLine {
    /** 分组标题：显示文本，以及落盘时条目的 viewType 枚举名（未记录为空串）。 */
    data class Title(val text: String, val viewType: String) : FavoriteRowLine()

    /**
     * 条目别名。[favorite] 为 true 表示属于收藏段：收藏段缺任何一条都会让面板缺图标，
     * 因此还原时构造失败即整份作废；最近段对应的应用可能已卸载，允许个别缺失。
     */
    data class Entry(val alias: String, val favorite: Boolean) : FavoriteRowLine()
}

/** 落盘行结果的解码结论：已过期（带过期时长）或有效（带逐行描述）。 */
internal sealed class FavoriteRowsDecode {
    data class Expired(val ageMs: Long) : FavoriteRowsDecode()
    data class Valid(val lines: List<FavoriteRowLine>) : FavoriteRowsDecode()
}

/**
 * 行结果的落盘格式：首行文件头，次行保存时间（毫秒），其余每行一条描述。
 *
 * 标题行记为 T、文本、viewType 枚举名三段；条目行记为 F 或 R 与 alias 两段，各段以制表符分隔。
 * 收藏段与最近段按标题文本切段：只有文本含「最近」的标题之后才是最近段，收藏段缺失时也不会记错分段。
 */
internal object FavoriteGroupRowCache {
    const val HEADER = "free-panel-rows-v1"

    /** 落盘结果的最长可用期（毫秒）：超过后不再拿它上屏，由后台重算覆盖。 */
    const val TTL_MS = 7L * 24 * 60 * 60 * 1000

    /** 还原结果的最少行数：少于该值说明缓存不完整，不采用。 */
    const val MIN_ROWS = 3

    /** 完整的落盘内容。 */
    fun fileContent(savedAt: Long, body: String): String = HEADER + "\n" + savedAt + "\n" + body

    /**
     * 解码落盘内容。文件头不符、行数不足或保存时间无法解析时返回 null；
     * 保存时间超出 [TTL_MS] 返回 [FavoriteRowsDecode.Expired]；无法识别的行跳过。
     */
    fun decode(lines: List<String>, now: Long): FavoriteRowsDecode? {
        if (lines.size < 3 || lines[0] != HEADER) return null
        val savedAt = lines[1].toLongOrNull() ?: return null
        val ageMs = now - savedAt
        if (ageMs > TTL_MS) return FavoriteRowsDecode.Expired(ageMs)
        val out = ArrayList<FavoriteRowLine>(lines.size - 2)
        for (index in 2 until lines.size) {
            val line = lines[index]
            val separator = line.indexOf('\t')
            if (separator <= 0) continue
            val value = line.substring(separator + 1)
            when (line.substring(0, separator)) {
                "T" -> {
                    val parts = value.split('\t')
                    val viewType = if (parts.size > 1) parts[1] else ""
                    out.add(FavoriteRowLine.Title(parts[0], viewType))
                }
                "F" -> out.add(FavoriteRowLine.Entry(value, favorite = true))
                "R" -> out.add(FavoriteRowLine.Entry(value, favorite = false))
            }
        }
        return FavoriteRowsDecode.Valid(out)
    }
}

/** 按行顺序生成落盘描述；条目所属的分段由它前面最近一次出现的标题决定。 */
internal class FavoriteRowsEncoder {
    private val lines = ArrayList<FavoriteRowLine>()
    private var favorite = true

    fun addTitle(text: String, viewType: String) {
        lines.add(FavoriteRowLine.Title(text, viewType))
        favorite = !FavoriteGroupTitles.startsRecent(text)
    }

    fun addEntry(alias: String) {
        lines.add(FavoriteRowLine.Entry(alias, favorite))
    }

    /** 除文件头与保存时间之外的正文。 */
    fun encode(): String =
        lines.joinToString("\n") { line ->
            when (line) {
                is FavoriteRowLine.Title -> "T\t" + line.text + "\t" + line.viewType
                is FavoriteRowLine.Entry -> (if (line.favorite) "F" else "R") + "\t" + line.alias
            }
        }
}

/**
 * 分组标题的显示文本。系统按标题文本划分分组，落盘与还原都以文本含「最近」识别最近段的起点。
 */
internal object FavoriteGroupTitles {
    const val FAVORITE = "收藏"
    const val RECENT = "最近"

    fun startsRecent(text: String): Boolean = text.contains(RECENT)
}

/** 按「面板过滤」名单剔除的结果：保留的条目与被剔除的条数。 */
internal class FavoriteRowsKept(
    val rows: List<Any?>,
    val dropped: Int,
)

/**
 * 面板行列表的纯判断：名单剔除、别名白名单、空分组清理、内容比对与分组标题改名。
 *
 * 行元素是宿主的对象，本对象不读取它：包名、别名、行类型都由调用方以函数传入，
 * 并且只在判断需要时才求值，宿主读取次数与调用方直接判断时一致。
 */
internal object FavoriteGroupRowRules {

    /**
     * 按「面板过滤」名单剔除应用条目。名单为空时原列表原样返回，并且不读取任何条目的包名。
     */
    fun dropHidden(
        items: List<Any?>,
        hidden: List<String>,
        packageName: (Any?) -> String?,
    ): FavoriteRowsKept {
        if (hidden.isEmpty()) return FavoriteRowsKept(items, 0)
        val out = ArrayList<Any?>(items.size)
        var dropped = 0
        for (item in items) {
            // 只有应用条目带包名；标题与工具取不到包名，一律保留。
            if (PanelListPolicy.isHidden(packageName(item), hidden)) {
                dropped++
                continue
            }
            out.add(item)
        }
        return FavoriteRowsKept(out, dropped)
    }

    /**
     * 按别名白名单保留条目，顺序跟随原列表；取不到别名的条目（分组标题、工具）一律保留。
     * 白名单为空时结果为空，并且不读取任何条目的别名。
     */
    fun keepByAlias(
        items: List<Any?>,
        allowed: List<String>,
        alias: (Any?) -> String?,
    ): List<Any?> {
        if (allowed.isEmpty()) return emptyList()
        val keep = allowed.toHashSet()
        return items.filter { item ->
            val name = alias(item) ?: return@filter true
            keep.contains(name)
        }
    }

    /** 去掉后面没有应用条目的分组标题：标题后面没有条目会多出一个可展开箭头。 */
    fun <T> dropEmptyTitles(
        rows: List<T>,
        isTitle: (T) -> Boolean,
        isApp: (T?) -> Boolean,
    ): List<T> {
        val cleaned = ArrayList<T>(rows.size)
        for (i in rows.indices) {
            val item = rows[i]
            if (isTitle(item)) {
                val next = rows.getOrNull(i + 1)
                if (next == null || !isApp(next)) continue
            }
            cleaned.add(item)
        }
        return cleaned
    }

    /** 两份列表逐项签名一致才算内容一致；遇到第一处不一致即停止比对。 */
    fun contentMatches(
        a: List<*>,
        b: List<*>,
        signature: (Any?) -> String,
    ): Boolean {
        if (a.size != b.size) return false
        for (i in a.indices) {
            if (signature(a[i]) != signature(b[i])) return false
        }
        return true
    }

    /**
     * 系统主面板的行数据是否可以整份采用：行数多于一行且带至少两个分组标题。
     * ColorOS 15 的全部应用列表没有分组标题行，采用它会让最近标题被当成收藏标题。
     */
    fun adoptsSystemRows(rowCount: Int, titleCount: Int): Boolean = rowCount > 1 && titleCount >= 2

    /**
     * 分组标题的改名计划（标题序号到文本）。有收藏段时前两个标题依次为「收藏」「最近」；
     * 没有收藏段时第一个标题就是「最近」。
     */
    fun titleRenames(hasFavoriteSection: Boolean): List<Pair<Int, String>> =
        if (hasFavoriteSection) {
            listOf(0 to FavoriteGroupTitles.FAVORITE, 1 to FavoriteGroupTitles.RECENT)
        } else {
            listOf(0 to FavoriteGroupTitles.RECENT)
        }
}

/**
 * 面板列表是否需要重排、重排后是否需要通知刷新的纯判断。
 *
 * 结论只取决于四项事实：当前内容是否与上次结果一致、条目计数是否与上次结果一致、
 * 这次是否改写了列表、改写后的内容是否与上次结果一致。
 */
internal object FavoriteGroupStaleCheck {

    /**
     * 条目计数是否与上次结果一致。没有上次结果或读不到计数时视为一致：
     * 读不到计数不能说明数据发生了变化。
     */
    fun countMatches(expected: Int?, actual: Int?): Boolean =
        expected == null || actual == null || actual == expected

    /** 数据已经是上次结果：内容一致且条目计数一致。 */
    fun isSettled(contentSame: Boolean, countOk: Boolean): Boolean = contentSame && countOk

    /**
     * 是否需要广播一次数据变更：本次改写了列表，或任一项不一致（含改写后仍与上次结果不一致）。
     */
    fun needsNotify(
        applied: Boolean,
        contentSame: Boolean,
        countOk: Boolean,
        afterSame: Boolean,
    ): Boolean = applied || !contentSame || !countOk || !afterSame
}

/** 这次重算从哪里取「最近」的用量统计：命中缓存、沿用过期缓存、现场查询。 */
internal enum class UsageCacheChoice { HIT, STALE, QUERY }

/** 聚合统计里的一条：包名、最后使用时间（毫秒）、前台总时长（毫秒）。 */
internal data class UsageStatRow(
    val packageName: String,
    val lastTimeUsed: Long,
    val totalTimeInForeground: Long,
)

/** 一份用量统计缓存：保存时间（毫秒）与有序引用。 */
internal data class UsageSnapshot(
    val savedAt: Long,
    val refs: List<RecentRef>,
)

/**
 * 「最近」用量统计的纯判断与缓存格式。
 *
 * 7 天窗口的单次查询是冷启动预计算的主要开销，结果分进程内与落盘两份缓存：
 * 有效期内直接复用，过期后先用旧结果上屏、重查交由后台执行，面板打开路径不等重查。
 */
internal object FavoriteGroupUsagePolicy {

    /** 落盘缓存的文件头：文件头不符即整份作废。 */
    const val CACHE_HEADER = "free-panel-usage-v1"

    /** 缓存有效期（毫秒）：期内直接复用，期外沿用旧结果并安排后台重查。 */
    const val CACHE_TTL_MS = 60_000L

    /** 前台事件合并出的应用数不足该值时，才补查聚合统计。 */
    private const val MIN_EVENT_APPS = 3

    /**
     * 已有缓存时这次重算的取值方式。
     *
     * 强制重查一律现场查询；缓存在有效期内直接命中；缓存已过期时沿用旧结果并把重查放到后台，
     * 因为面板打开路径不能等待一次完整查询。没有缓存时不适用本函数，由调用方现场查询。
     *
     * @param force 忽略缓存、强制重查。
     * @param cacheFresh 缓存的保存时间距本次重算是否在 [CACHE_TTL_MS] 之内。
     */
    fun choose(force: Boolean, cacheFresh: Boolean): UsageCacheChoice = when {
        force -> UsageCacheChoice.QUERY
        cacheFresh -> UsageCacheChoice.HIT
        else -> UsageCacheChoice.STALE
    }

    /**
     * 合并前台事件与聚合统计并按键去重，先出现的优先。
     *
     * 前台事件按发生时间倒序，得到真实的使用先后；聚合统计的最后使用时间按天聚合，
     * 排序会退化成近似字母序，所以只在前台事件合并结果不足 [MIN_EVENT_APPS] 项时才求值 [aggregated]。
     */
    fun order(
        eventHits: List<Pair<Long, RecentRef>>,
        aggregated: () -> List<UsageStatRow>,
    ): List<RecentRef> {
        val ordered = LinkedHashMap<String, RecentRef>()
        eventHits.sortedByDescending { it.first }.forEach { (_, ref) ->
            ordered.putIfAbsent(ref.key, ref)
        }
        if (ordered.size < MIN_EVENT_APPS) {
            aggregatedCandidates(aggregated()).forEach { ref ->
                ordered.putIfAbsent(ref.key, ref)
            }
        }
        return ordered.values.toList()
    }

    /** 聚合统计只保留近期确有前台使用记录的应用，按最后使用时间倒序。 */
    private fun aggregatedCandidates(stats: List<UsageStatRow>): List<RecentRef> =
        stats.asSequence()
            .filter { it.lastTimeUsed > 0 && it.totalTimeInForeground > 0 }
            .sortedByDescending { it.lastTimeUsed }
            .map { RecentRef(it.packageName, 0, null) }
            .toList()

    /** 落盘内容：文件头、保存时间、逐条 包名#userId#activity。 */
    fun encode(snapshot: UsageSnapshot): String {
        val lines = ArrayList<String>(snapshot.refs.size + 2)
        lines.add(CACHE_HEADER)
        lines.add(snapshot.savedAt.toString())
        for (ref in snapshot.refs) {
            lines.add(ref.packageName + "#" + ref.userId + "#" + (ref.activity ?: ""))
        }
        return lines.joinToString("\n")
    }

    /** 解析落盘内容；文件头不符、行数不足、保存时间无法解析或没有有效引用时返回 null。 */
    fun decode(lines: List<String>): UsageSnapshot? {
        if (lines.size < 3 || lines[0] != CACHE_HEADER) return null
        val savedAt = lines[1].toLongOrNull() ?: return null
        val refs = ArrayList<RecentRef>(lines.size - 2)
        for (index in 2 until lines.size) {
            FavoriteGroupRecentRefs.parse(lines[index])?.let { refs.add(it) }
        }
        if (refs.isEmpty()) return null
        return UsageSnapshot(savedAt, refs)
    }
}

/**
 * 更多面板的侧边栏 dex 解析：code item 解码。
 *
 * 从方法体里解出规则需要的四类证据：字段访问、方法调用、new-instance 的类型与字符串常量；
 * 另提供逐条指令的寄存器视图与「参数寄存器 → 参数下标」的来源表，供参数语义推断使用。
 *
 * 解码在操作码宽度非正或 payload 越界处停止，返回已解出的部分。
 * 指令宽度表经 [PanelAutoMapDexFormat] 传入，与侧边栏入口解析共用同一张表。
 */
internal class PanelDexFieldAccess(
    val read: Boolean,
    val isStatic: Boolean,
    val owner: String,
    val name: String,
    val type: String,
)

internal class PanelDexBody(
    val fields: List<PanelDexFieldAccess> = emptyList(),
    val calls: List<PanelDexMethodRef> = emptyList(),
    val news: List<String> = emptyList(),
    val constStrings: List<String> = emptyList(),
)

internal class PanelDexInsn(
    val op: Int,
    val dst: Int? = null,
    val srcReg: Int? = null,
    val field: PanelDexFieldRef? = null,
    val ref: PanelDexMethodRef? = null,
    val argRegs: List<Int>? = null,
)

internal object PanelAutoMapCode {
    /** 参数寄存器 → 参数下标（this 记为 -1）；寄存器宽度按 J/D 占 2 个处理。 */
    fun paramOrigins(cls: PanelDexClass, m: PanelDexMethodInfo): Map<Int, Int> {
        if (m.codeOff <= 0 || m.codeOff > Int.MAX_VALUE.toLong()) return emptyMap()
        val off = m.codeOff.toInt()
        val regs = try {
            cls.dex.u16(off)
        } catch (_: Throwable) {
            return emptyMap()
        }
        val ins = try {
            cls.dex.u16(off + 2)
        } catch (_: Throwable) {
            return emptyMap()
        }
        if (regs <= 0 || ins < 0 || regs < ins) return emptyMap()
        val out = LinkedHashMap<Int, Int>()
        var r = regs - ins
        if (!m.isStatic) {
            if (r >= regs) return emptyMap()
            out[r] = -1
            r += 1
        }
        for (index in m.params.indices) {
            if (r >= regs) return emptyMap()
            out[r] = index
            val param = m.params[index]
            r += if (param == "J" || param == "D") 2 else 1
        }
        return out
    }

    fun decodeBody(cls: PanelDexClass, method: PanelDexMethodInfo, format: PanelAutoMapDexFormat): PanelDexBody {
        val codeOff = method.codeOff
        if (codeOff <= 0 || codeOff > 0x7fffffffL) return PanelDexBody()
        val off = codeOff.toInt()
        val dex = cls.dex
        val dataSize = dex.data.size
        if (off + 16 > dataSize) return PanelDexBody()
        val insnsSize = dex.u32(off + 12)
        if (insnsSize <= 0) return PanelDexBody()
        val insnsOff = off + 16
        if (insnsSize > (dataSize - insnsOff).toLong() / 2L) return PanelDexBody()
        val size = insnsSize.toInt()
        val fields = ArrayList<PanelDexFieldAccess>()
        val calls = ArrayList<PanelDexMethodRef>()
        val news = ArrayList<String>()
        val constStrings = ArrayList<String>()
        var u = 0
        while (u < size) {
            val unit = dex.u16(insnsOff + u * 2)
            if (unit == 0x0100 || unit == 0x0200 || unit == 0x0300) {
                if (unit == 0x0100) {
                    if (u + 1 >= size) break
                    val count = dex.u16(insnsOff + (u + 1) * 2)
                    u += 4 + count * 2
                } else if (unit == 0x0200) {
                    if (u + 1 >= size) break
                    val count = dex.u16(insnsOff + (u + 1) * 2)
                    u += 2 + count * 4
                } else {
                    if (u + 3 >= size) break
                    val width = dex.u16(insnsOff + (u + 1) * 2)
                    val count = dex.u32(insnsOff + (u + 2) * 2) and 0xffffffffL
                    val units = (width.toLong() * count + 1L) / 2L
                    if (units < 0 || units > Int.MAX_VALUE) break
                    u += 4 + units.toInt()
                }
                continue
            }
            val op = unit and 0xff
            when {
                op in 0x52..0x5f -> {
                    if (u + 1 >= size) break
                    val field = dex.field(dex.u16(insnsOff + (u + 1) * 2))
                    if (field != null) {
                        fields.add(PanelDexFieldAccess(op <= 0x58, false, field.owner, field.name, field.type))
                    }
                }
                op in 0x60..0x6d -> {
                    if (u + 1 >= size) break
                    val field = dex.field(dex.u16(insnsOff + (u + 1) * 2))
                    if (field != null) {
                        fields.add(PanelDexFieldAccess(op <= 0x66, true, field.owner, field.name, field.type))
                    }
                }
                op in 0x6e..0x72 || op in 0x74..0x78 -> {
                    if (u + 1 >= size) break
                    val methodRef = dex.method(dex.u16(insnsOff + (u + 1) * 2))
                    if (methodRef != null) calls.add(methodRef)
                }
                op == 0x22 || op == 0x23 -> {
                    if (u + 1 >= size) break
                    val type = dex.type(dex.u16(insnsOff + (u + 1) * 2))
                    if (type != null) news.add(type)
                }
                op == 0x1a -> {
                    if (u + 1 >= size) break
                    dex.string(dex.u16(insnsOff + (u + 1) * 2))?.let(constStrings::add)
                }
                op == 0x1b -> {
                    if (u + 2 >= size) break
                    val index = dex.u32(insnsOff + (u + 1) * 2)
                    if (index in 0..Int.MAX_VALUE.toLong()) {
                        dex.string(index.toInt())?.let(constStrings::add)
                    }
                }
            }
            val width = format.insnWidth[op]
            if (width <= 0) break
            u += width
        }
        return PanelDexBody(fields, calls, news, constStrings)
    }

    fun decodeInsns(
        cls: PanelDexClass,
        method: PanelDexMethodInfo,
        format: PanelAutoMapDexFormat,
    ): List<PanelDexInsn> {
        val codeOff = method.codeOff
        if (codeOff <= 0 || codeOff > 0x7fffffffL) return emptyList()
        val off = codeOff.toInt()
        val dex = cls.dex
        val dataSize = dex.data.size
        if (off + 16 > dataSize) return emptyList()
        val insnsSize = dex.u32(off + 12)
        if (insnsSize <= 0) return emptyList()
        val insnsOff = off + 16
        if (insnsSize > (dataSize - insnsOff).toLong() / 2L) return emptyList()
        val size = insnsSize.toInt()
        val out = ArrayList<PanelDexInsn>()
        var u = 0
        while (u < size) {
            val unit = dex.u16(insnsOff + u * 2)
            if (unit == 0x0100 || unit == 0x0200 || unit == 0x0300) {
                if (unit == 0x0100) {
                    if (u + 1 >= size) break
                    val count = dex.u16(insnsOff + (u + 1) * 2)
                    u += 4 + count * 2
                } else if (unit == 0x0200) {
                    if (u + 1 >= size) break
                    val count = dex.u16(insnsOff + (u + 1) * 2)
                    u += 2 + count * 4
                } else {
                    if (u + 3 >= size) break
                    val width = dex.u16(insnsOff + (u + 1) * 2)
                    val count = dex.u32(insnsOff + (u + 2) * 2) and 0xffffffffL
                    val units = (width.toLong() * count + 1L) / 2L
                    if (units < 0 || units > Int.MAX_VALUE) break
                    u += 4 + units.toInt()
                }
                continue
            }
            val op = unit and 0xff
            val a8 = (unit ushr 8) and 0xff
            val a4 = (unit ushr 8) and 0xf
            val b4 = (unit ushr 12) and 0xf
            var dst: Int? = null
            var srcReg: Int? = null
            var field: PanelDexFieldRef? = null
            var ref: PanelDexMethodRef? = null
            var args: List<Int>? = null
            when {
                op == 0x1a -> if (u + 1 < size) dst = a8
                op == 0x1b -> if (u + 2 < size) dst = a8
                op == 0x1c -> if (u + 1 < size) dst = a8
                op == 0x20 || op == 0x23 -> if (u + 1 < size) dst = a4
                op == 0x22 -> if (u + 1 < size) dst = a8
                op in 0x52..0x6d -> if (u + 1 < size) {
                    field = dex.field(dex.u16(insnsOff + (u + 1) * 2))
                    dst = a4
                    srcReg = b4
                }
                op in 0x6e..0x72 -> if (u + 2 < size) {
                    ref = dex.method(dex.u16(insnsOff + (u + 1) * 2))
                    val count = b4
                    val u2 = dex.u16(insnsOff + (u + 2) * 2)
                    val all = listOf(u2 and 0xf, (u2 ushr 4) and 0xf, (u2 ushr 8) and 0xf, (u2 ushr 12) and 0xf, a4)
                    args = all.take(count.coerceIn(0, 5))
                }
                op in 0x74..0x78 -> if (u + 2 < size) {
                    ref = dex.method(dex.u16(insnsOff + (u + 1) * 2))
                    val count = a8
                    val start = dex.u16(insnsOff + (u + 2) * 2)
                    args = (0 until count).map { start + it }
                }
                op == 0x12 -> dst = a4
                op == 0x13 -> if (u + 1 < size) dst = a8
                op == 0x14 -> if (u + 1 < size) dst = a8
                op == 0x0a || op == 0x0b || op == 0x0c || op == 0x0d -> dst = a8
                op == 0x01 || op == 0x04 || op == 0x07 -> {
                    dst = a4
                    srcReg = b4
                }
                op == 0x02 || op == 0x05 || op == 0x08 -> if (u + 1 < size) {
                    dst = a8
                    srcReg = dex.u16(insnsOff + (u + 1) * 2) and 0xff
                }
            }
            out.add(PanelDexInsn(op, dst, srcReg, field, ref, args))
            val width = format.insnWidth[op]
            if (width <= 0) break
            u += width
        }
        return out
    }
}

/**
 * 更多面板的侧边栏 dex 解析：dex 模型与表解码。
 *
 * 只按 dex 格式读出字符串、类型、原型、字段、方法与类定义；偏移或数量越界一律以
 * [AutoMapException] 的原因码结束，由调用方决定降级与日志。类数据（字段与方法表）
 * 延迟到首次访问时解码，规则未触及的类不产生解码开销。
 */

/** 解析失败的原因码；调用方据此拼出 PANEL_AUTOMAP_PARSE_FAILED_ 日志。 */
/**
 * dex 解析失败时携带原因码的异常。
 *
 * 类名会进入失败原因码：调用方以 simpleName 作为日志后缀（形如 PANEL_AUTOMAP_PARSE_FAILED_AutoMapException），
 * 因此类名保持为 AutoMapException，不随所在文件命名。
 */
internal class AutoMapException(val reason: String) : Exception(reason)

/**
 * dex 格式常量由调用方提供。
 *
 * 指令宽度表与描述符常量和侧边栏入口解析共用一份，存放在 apps/ 一侧；下层不依赖上层，
 * 因此经构造参数传入，不复制常量。
 */
internal class PanelAutoMapDexFormat(
    /** 每条 Dalvik 指令占用的 16-bit code unit 数，下标为操作码；只读。 */
    val insnWidth: IntArray,
    /** java.lang.String 的描述符。 */
    val stringDescriptor: String,
    /** java.lang.Object 的描述符。 */
    val objectDescriptor: String,
    /** 已知集合类型的描述符。 */
    val collectionTypes: Set<String>,
)

/** dex 类数据段的游标：按 LEB128 读取无符号整数，越界以 BAD_DEX / BAD_ULEB 结束。 */
internal class PanelDexCursor(val data: ByteArray, var pos: Int, val limit: Int) {
    fun u8(): Int {
        if (pos < 0 || pos >= limit) throw AutoMapException("BAD_DEX")
        return data[pos++].toInt() and 0xff
    }

    fun uleb(): Int {
        var result = 0
        var shift = 0
        while (true) {
            val b = u8()
            result = result or ((b and 0x7f) shl shift)
            if (b and 0x80 == 0) return result
            shift += 7
            if (shift > 28) throw AutoMapException("BAD_ULEB")
        }
    }
}

/** 一个 dex 文件的字符串、类型、原型、字段与方法表；按下标解析出字段与方法引用。 */
internal class PanelDex(
    val data: ByteArray,
    val strings: Array<String>,
    val types: Array<String>,
    val fieldClassIdx: IntArray,
    val fieldTypeIdx: IntArray,
    val fieldNameIdx: IntArray,
    val protoRetTypeIdx: IntArray,
    val protoParams: Array<IntArray>,
    val methodClassIdx: IntArray,
    val methodProtoIdx: IntArray,
    val methodNameIdx: IntArray,
) {
    fun u16(offset: Int): Int {
        if (offset < 0 || offset + 2 > data.size) throw AutoMapException("BAD_BOUNDS")
        val d = data
        return (d[offset].toInt() and 0xff) or ((d[offset + 1].toInt() and 0xff) shl 8)
    }

    fun u32(offset: Int): Long {
        if (offset < 0 || offset + 4 > data.size) throw AutoMapException("BAD_BOUNDS")
        val d = data
        return (d[offset].toLong() and 0xffL) or
            ((d[offset + 1].toLong() and 0xffL) shl 8) or
            ((d[offset + 2].toLong() and 0xffL) shl 16) or
            ((d[offset + 3].toLong() and 0xffL) shl 24)
    }

    fun string(index: Int): String? = strings.getOrNull(index)

    fun type(index: Int): String? = types.getOrNull(index)

    fun field(index: Int): PanelDexFieldRef? {
        if (index < 0 || index >= fieldClassIdx.size) return null
        val owner = type(fieldClassIdx[index]) ?: return null
        val fieldType = type(fieldTypeIdx[index]) ?: return null
        val name = string(fieldNameIdx[index]) ?: return null
        return PanelDexFieldRef(owner, fieldType, name)
    }

    fun method(index: Int): PanelDexMethodRef? {
        if (index < 0 || index >= methodClassIdx.size) return null
        val owner = type(methodClassIdx[index]) ?: return null
        val protoIndex = methodProtoIdx[index]
        if (protoIndex < 0 || protoIndex >= protoRetTypeIdx.size) return null
        val ret = type(protoRetTypeIdx[protoIndex]) ?: return null
        val paramIndexes = protoParams.getOrNull(protoIndex) ?: return null
        val params = ArrayList<String>(paramIndexes.size)
        for (typeIndex in paramIndexes) {
            params.add(type(typeIndex) ?: return null)
        }
        val name = string(methodNameIdx[index]) ?: return null
        return PanelDexMethodRef(owner, name, params, ret)
    }
}

internal class PanelDexFieldRef(val owner: String, val type: String, val name: String)

internal class PanelDexMethodRef(
    val owner: String,
    val name: String,
    val params: List<String>,
    val ret: String,
)

internal class PanelDexFieldInfo(val name: String, val type: String, val isStatic: Boolean)

internal class PanelDexMethodInfo(
    val name: String,
    val params: List<String>,
    val ret: String,
    val isStatic: Boolean,
    val flags: Int,
    val codeOff: Long,
) {
    val isAbstract: Boolean get() = (flags and 0x400) != 0
}

internal class PanelDexClassData(val fields: List<PanelDexFieldInfo>, val methods: List<PanelDexMethodInfo>)

/** 类定义；字段与方法表在首次访问 [data] 时解码。 */
internal class PanelDexClass(
    val name: String,
    val superName: String?,
    val dex: PanelDex,
    private val classDataOff: Long,
) {
    private var loaded = false
    private var classData: PanelDexClassData? = null

    fun data(): PanelDexClassData? {
        if (!loaded) {
            loaded = true
            classData =
                if (classDataOff > 0 && classDataOff <= Int.MAX_VALUE.toLong()) {
                    PanelAutoMapDex.parseClassData(dex, classDataOff.toInt())
                } else {
                    PanelDexClassData(emptyList(), emptyList())
                }
        }
        return classData
    }
}

internal object PanelAutoMapDex {
    fun parse(data: ByteArray): List<PanelDexClass> {
        if (data.size < 112) throw AutoMapException("BAD_DEX")
        if (data[0] != 'd'.code.toByte() || data[1] != 'e'.code.toByte() ||
            data[2] != 'x'.code.toByte() || data[3] != '\n'.code.toByte()
        ) throw AutoMapException("BAD_MAGIC")
        return Bytes(data).readTables()
    }

    /** dex 头与各表的只读访问；偏移与长度越界一律以 BAD_BOUNDS 或 BAD_<表名> 结束。 */
    private class Bytes(val data: ByteArray) {
        fun u32(offset: Int): Long {
            if (offset < 0 || offset + 4 > data.size) throw AutoMapException("BAD_BOUNDS")
            return (data[offset].toLong() and 0xffL) or
                ((data[offset + 1].toLong() and 0xffL) shl 8) or
                ((data[offset + 2].toLong() and 0xffL) shl 16) or
                ((data[offset + 3].toLong() and 0xffL) shl 24)
        }
        fun u16(offset: Int): Int {
            if (offset < 0 || offset + 2 > data.size) throw AutoMapException("BAD_BOUNDS")
            return (data[offset].toInt() and 0xff) or ((data[offset + 1].toInt() and 0xff) shl 8)
        }
        fun checkRange(offset: Long, count: Long, unit: Long, label: String) {
            if (offset < 0 || count < 0 || unit <= 0) throw AutoMapException("BAD_" + label)
            val size = count.toLong() * unit
            if (size < 0 || offset > data.size.toLong() || size > data.size.toLong() - offset) {
                throw AutoMapException("BAD_" + label)
            }
        }
    }

    /** 读出各表并建立类定义列表；任一表越界即结束整个 dex 的解析。 */
    private fun Bytes.readTables(): List<PanelDexClass> {
        val stringsSize = u32(56)
        val stringsOff = u32(60)
        checkRange(stringsOff, stringsSize, 4, "STRINGS")
        if (stringsSize > 2_000_000L) throw AutoMapException("TOO_MANY_STRINGS")
        val strings = Array(stringsSize.toInt()) { index ->
            val itemOff = u32(stringsOff.toInt() + index * 4).toInt()
            if (itemOff < 0 || itemOff >= data.size) throw AutoMapException("BAD_STRING_OFF")
            var p = itemOff
            while (p < data.size && (data[p].toInt() and 0x80) != 0) p++
            if (p >= data.size) throw AutoMapException("BAD_STRING_ULEB")
            p++
            val start = p
            while (p < data.size && data[p].toInt() != 0) p++
            if (p >= data.size) throw AutoMapException("BAD_STRING_END")
            String(data, start, p - start, StandardCharsets.UTF_8)
        }

        val typesSize = u32(64)
        val typesOff = u32(68)
        checkRange(typesOff, typesSize, 4, "TYPES")
        val types = Array(typesSize.toInt()) { index ->
            val stringIndex = u32(typesOff.toInt() + index * 4).toInt()
            strings.getOrNull(stringIndex) ?: throw AutoMapException("BAD_TYPE")
        }

        val protosSize = u32(72)
        val protosOff = u32(76)
        checkRange(protosOff, protosSize, 12, "PROTOS")
        val protoRet = IntArray(protosSize.toInt())
        val protoParams = Array(protosSize.toInt()) { IntArray(0) }
        for (index in 0 until protosSize.toInt()) {
            val itemOff = protosOff.toInt() + index * 12
            val retType = u32(itemOff + 4).toInt()
            if (retType < 0 || retType >= types.size) throw AutoMapException("BAD_PROTO_RET")
            protoRet[index] = retType
            val parametersOff = u32(itemOff + 8)
            if (parametersOff != 0L) {
                if (parametersOff > Int.MAX_VALUE) throw AutoMapException("BAD_PROTO_PARAM")
                val p = parametersOff.toInt()
                val count = u32(p)
                if (count > 65535L) throw AutoMapException("BAD_PROTO_PARAM")
                checkRange(p + 4L, count, 2, "PROTO_PARAM")
                val params = IntArray(count.toInt()) { k ->
                    val typeIndex = u16(p + 4 + k * 2)
                    if (typeIndex < 0 || typeIndex >= types.size) throw AutoMapException("BAD_PROTO_PARAM")
                    typeIndex
                }
                protoParams[index] = params
            }
        }

        val fieldsSize = u32(80)
        val fieldsOff = u32(84)
        checkRange(fieldsOff, fieldsSize, 8, "FIELDS")
        val fieldClassIdx = IntArray(fieldsSize.toInt())
        val fieldTypeIdx = IntArray(fieldsSize.toInt())
        val fieldNameIdx = IntArray(fieldsSize.toInt())
        for (index in 0 until fieldsSize.toInt()) {
            val itemOff = fieldsOff.toInt() + index * 8
            fieldClassIdx[index] = u16(itemOff)
            fieldTypeIdx[index] = u16(itemOff + 2)
            fieldNameIdx[index] = u32(itemOff + 4).toInt()
            if (fieldClassIdx[index] >= types.size || fieldTypeIdx[index] >= types.size ||
                fieldNameIdx[index] >= strings.size
            ) throw AutoMapException("BAD_FIELD")
        }

        val methodsSize = u32(88)
        val methodsOff = u32(92)
        checkRange(methodsOff, methodsSize, 8, "METHODS")
        val methodClassIdx = IntArray(methodsSize.toInt())
        val methodProtoIdx = IntArray(methodsSize.toInt())
        val methodNameIdx = IntArray(methodsSize.toInt())
        for (index in 0 until methodsSize.toInt()) {
            val itemOff = methodsOff.toInt() + index * 8
            methodClassIdx[index] = u16(itemOff)
            methodProtoIdx[index] = u16(itemOff + 2)
            methodNameIdx[index] = u32(itemOff + 4).toInt()
            if (methodClassIdx[index] >= types.size || methodProtoIdx[index] >= protosSize ||
                methodNameIdx[index] >= strings.size
            ) throw AutoMapException("BAD_METHOD")
        }

        val classDefsSize = u32(96)
        val classDefsOff = u32(100)
        checkRange(classDefsOff, classDefsSize, 32, "CLASS_DEFS")
        val dex = PanelDex(
            data = data,
            strings = strings,
            types = types,
            fieldClassIdx = fieldClassIdx,
            fieldTypeIdx = fieldTypeIdx,
            fieldNameIdx = fieldNameIdx,
            protoRetTypeIdx = protoRet,
            protoParams = protoParams,
            methodClassIdx = methodClassIdx,
            methodProtoIdx = methodProtoIdx,
            methodNameIdx = methodNameIdx,
        )
        val out = ArrayList<PanelDexClass>(classDefsSize.toInt())
        for (index in 0 until classDefsSize.toInt()) {
            val itemOff = classDefsOff.toInt() + index * 32
            val classIndex = u32(itemOff).toInt()
            if (classIndex < 0 || classIndex >= types.size) throw AutoMapException("BAD_CLASS_DEF")
            val superIndex = u32(itemOff + 8)
            val superName =
                if (superIndex == 0xffffffffL) null
                else types.getOrNull(superIndex.toInt()) ?: throw AutoMapException("BAD_SUPER")
            val classDataOff = u32(itemOff + 24)
            out.add(PanelDexClass(types[classIndex], superName, dex, classDataOff))
        }
        return out
    }

    fun parseClassData(dex: PanelDex, classDataOff: Int): PanelDexClassData {
        if (classDataOff < 0 || classDataOff >= dex.data.size) throw AutoMapException("BAD_CLASS_DATA")
        val cursor = PanelDexCursor(dex.data, classDataOff, dex.data.size)
        val staticFields = cursor.uleb()
        val instanceFields = cursor.uleb()
        val directMethods = cursor.uleb()
        val virtualMethods = cursor.uleb()
        if (staticFields > 1_000_000 || instanceFields > 1_000_000 ||
            directMethods > 1_000_000 || virtualMethods > 1_000_000
        ) throw AutoMapException("BAD_CLASS_DATA_COUNTS")
        val fields = ArrayList<PanelDexFieldInfo>(staticFields + instanceFields)
        fun readFields(count: Int, isStatic: Boolean) {
            var index = 0
            repeat(count) {
                index += cursor.uleb()
                cursor.uleb() // 访问标志：当前不使用，但必须消费以推进游标。
                val ref = dex.field(index) ?: throw AutoMapException("BAD_FIELD_REF")
                fields.add(PanelDexFieldInfo(ref.name, ref.type, isStatic))
            }
        }
        readFields(staticFields, true)
        readFields(instanceFields, false)
        val methods = ArrayList<PanelDexMethodInfo>(directMethods + virtualMethods)
        fun readMethods(count: Int) {
            var index = 0
            repeat(count) {
                index += cursor.uleb()
                val flags = cursor.uleb()
                val codeOff = cursor.uleb().toLong() and 0xffffffffL
                val ref = dex.method(index) ?: throw AutoMapException("BAD_METHOD_REF")
                methods.add(
                    PanelDexMethodInfo(
                        name = ref.name,
                        params = ref.params,
                        ret = ref.ret,
                        isStatic = (flags and 0x8) != 0,
                        flags = flags,
                        codeOff = codeOff,
                    ),
                )
            }
        }
        readMethods(directMethods)
        readMethods(virtualMethods)
        return PanelDexClassData(fields, methods)
    }
}

/**
 * 更多面板的侧边栏 dex 解析：不依赖类图的纯判断。
 *
 * 描述符换算、集合类型识别与构造方法识别直接按输入判断；EntryBean 构造与 LauncherAppProxy
 * 查找/创建方法的参数语义沿方法体的寄存器流转追踪每个参数的来源，不按参数顺序假设。
 * 方法体与指令流经 lambda 按需读取：未走到对应分支时不触发解码。
 */
internal object PanelAutoMapRules {
    /** 反射用的描述符 → 类名（Lfoo/bar; → foo.bar）。非对象描述符原样返回斜杠替换结果。 */
    fun classNameOf(descriptor: String?): String? {
if (descriptor == null) return null
if (descriptor.length >= 3 && descriptor.startsWith("L") && descriptor.endsWith(";")) {
    return descriptor.substring(1, descriptor.length - 1).replace('/', '.')
}
return descriptor.replace('/', '.')
    }

    /** 集合类型：已知集合描述符，或 java.util / java.util.concurrent / android.util 下按后缀识别的集合。 */
    fun isCollectionType(type: String, format: PanelAutoMapDexFormat): Boolean {
        if (type in format.collectionTypes) return true
        if (type.startsWith("Ljava/util/") &&
            (type.endsWith("List;") || type.endsWith("Collection;") || type.endsWith("Set;") ||
                type.endsWith("Queue;") || type.endsWith("Deque;"))
        ) return true
        if (type.startsWith("Ljava/util/concurrent/") &&
            (type.endsWith("List;") || type.endsWith("Set;") || type.endsWith("Queue;") ||
                type.contains("CopyOnWrite"))
        ) return true
        if (type.startsWith("Landroid/util/") &&
            (type.endsWith("ArrayList;") || type.endsWith("ArraySet;") || type.endsWith("SparseArray;"))
        ) return true
        return false
    }

    fun isCtor(name: String): Boolean = name == "<init>" || name == "<clinit>"

    /** EntryBean 5 参构造的参数形态：3 String + 2 int，或 ColorOS 15 的 3 String + int + boolean；不要求参数顺序。 */
    fun hasEntryBeanCtorShape(m: PanelDexMethodInfo, format: PanelAutoMapDexFormat): Boolean {
        if (m.name != "<init>" || m.params.size != 5) return false
        val sorted = m.params.sorted().joinToString(",")
        val modern =
            listOf("I", "I", format.stringDescriptor, format.stringDescriptor, format.stringDescriptor)
                .sorted().joinToString(",")
        val legacy =
            listOf("I", "Z", format.stringDescriptor, format.stringDescriptor, format.stringDescriptor)
                .sorted().joinToString(",")
        return sorted == modern || sorted == legacy
    }

    /**
     * EntryBean 5 参构造的参数语义顺序（alias/pkg/activity/type/mutiUserId）。
     * 通过 ctor 体内 iput 的参数来源 + 剩余 String 参数推出，不依赖参数顺序假设。
     */
    fun entryCtorParams(
        entryMethods: List<PanelDexMethodInfo>,
        entryFields: Map<String, String>,
        format: PanelAutoMapDexFormat,
        readParamOrigins: (PanelDexMethodInfo) -> Map<Int, Int>,
        readHierarchyNames: () -> Set<String>,
        readInsns: (PanelDexMethodInfo) -> List<PanelDexInsn>,
    ): List<String> {
        if (entryFields.isEmpty()) return emptyList()
        val cands = entryMethods.filter { m ->
            if (m.name != "<init>" || m.params.size != 5) return@filter false
            if (m.params.count { it == format.stringDescriptor } != 3) return@filter false
            // 依据：现代布局（17）为 3 String + 2 int（alias/pkg/activity/type/mutiUserId）；
            // ColorOS 15 为 3 String + int + boolean（最后一个参数写 mIsCloned）。
            (m.params.count { it == "I" } == 2) ||
                (m.params.count { it == "I" } == 1 && m.params.count { it == "Z" } == 1)
        }
        if (cands.size != 1) return emptyList()
        val m = cands[0]
        if (m.codeOff <= 0) return emptyList()
        val legacyCloneCtor = m.params.count { it == "Z" } == 1
        val reverse = HashMap<String, String>(entryFields.size)
        // ColorOS 15 的 Parcel 里同一个 mIsCloned 同时出现在 isCloned / isZoomCloneEnable 两个语义位；
        // 反向映射保留先出现的主语义，同一字段才不会被记成后出现的语义。
        for ((semantic, fieldName) in entryFields) {
            if (fieldName !in reverse) reverse[fieldName] = semantic
        }
        val origins = readParamOrigins(m).toMutableMap()
        if (origins.isEmpty()) return emptyList()
        val assigned = arrayOfNulls<String>(m.params.size)
        val hierarchyNames = readHierarchyNames()
        for (ins in readInsns(m)) {
            val op = ins.op
            when {
                op == 0x01 || op == 0x04 || op == 0x07 || op == 0x02 || op == 0x05 || op == 0x08 -> {
                    val dst = ins.dst
                    val src = ins.srcReg
                    if (dst != null) {
                        val origin = if (src != null) origins[src] else null
                        if (origin != null) origins[dst] = origin else origins.remove(dst)
                    }
                }
                op in 0x0a..0x0d || op in 0x12..0x15 || op == 0x1a || op == 0x1b ||
                    op == 0x1c || op == 0x1f || op == 0x20 || op == 0x22 || op == 0x23 -> {
                    ins.dst?.let { origins.remove(it) }
                }
                op in 0x59..0x5f || op in 0x67..0x6d -> {
                    val f = ins.field
                    val valueReg = ins.dst
                    if (f != null && valueReg != null && f.owner in hierarchyNames) {
                        val origin = origins[valueReg]
                        val semantic = reverse[f.name]
                        if (origin != null && origin in assigned.indices &&
                            semantic != null && semantic != "alias" && semantic != "label"
                        ) {
                            assigned[origin] = semantic
                        }
                    }
                }
                op in 0x52..0x58 || op in 0x60..0x66 -> {
                    ins.dst?.let { origins.remove(it) }
                }
            }
        }
        val remainingStrings =
            m.params.indices.filter { assigned[it] == null && m.params[it] == format.stringDescriptor }
        if (remainingStrings.size == 1) assigned[remainingStrings[0]] = "alias"
        val list = ArrayList<String>(assigned.size)
        for (item in assigned) list.add(item ?: return emptyList())
        val required =
            if (legacyCloneCtor) {
                setOf("alias", "pkg", "activity", "type", "isCloned")
            } else {
                setOf("alias", "pkg", "activity", "type", "mutiUserId")
            }
        if (list.toSet().size != 5 || !list.containsAll(required)) return emptyList()
        return list
    }

    /**
     * LauncherAppProxy 的 find/create 三参方法（2 String + 1 int）的参数语义：
     * 唯一的 int 是 userId；通过 find 字节码里 EntryBean 的 pkg/activity 字段（或读取单字段的
     * 访问方法）与参数寄存器的比较推导两个 String 参数的顺序。
     * 调用方保证 EntryBean 类存在。
     */
    fun launcherParams(
        m: PanelDexMethodInfo?,
        entryFields: Map<String, String>,
        format: PanelAutoMapDexFormat,
        entryHierarchy: () -> List<PanelDexClass>,
        methods: (PanelDexClass) -> List<PanelDexMethodInfo>,
        body: (PanelDexClass, PanelDexMethodInfo) -> PanelDexBody,
        readParamOrigins: () -> Map<Int, Int>,
        readInsns: () -> List<PanelDexInsn>,
    ): List<String> {
        if (m == null || entryFields.isEmpty()) return emptyList()
        val params = m.params
        if (params.size != 3 || params.count { it == format.stringDescriptor } != 2 || m.codeOff <= 0) {
            return emptyList()
        }
        val discriminatorIndex =
            when {
                params.count { it == "I" } == 1 && params.count { it == "Z" } == 0 -> params.indexOf("I")
                params.count { it == "Z" } == 1 && params.count { it == "I" } == 0 -> params.indexOf("Z")
                else -> return emptyList()
            }
        val discriminatorRole = if (params[discriminatorIndex] == "I") "userId" else "isCloned"
        val roles = arrayOfNulls<String>(params.size)
        roles[discriminatorIndex] = discriminatorRole
        val pkgField = entryFields["pkg"] ?: return emptyList()
        val activityField = entryFields["activity"] ?: return emptyList()
        val hierarchy = entryHierarchy()
        val entryNames = hierarchy.map { it.name }.toSet()
        val accessorSemantic =
            accessorSemantics(hierarchy, entryNames, methods, body, format, pkgField, activityField)
        return launcherRoles(
            params,
            roles,
            discriminatorRole,
            pkgField,
            activityField,
            entryNames,
            accessorSemantic,
            readParamOrigins,
            readInsns,
            format,
        )
    }

    /** EntryBean 的访问方法语义：无参、返回 String 且方法体只读一个自身字段的方法，按所读字段记为 pkg / activity。 */
    private fun accessorSemantics(
        entryHierarchy: List<PanelDexClass>,
        entryNames: Set<String>,
        methods: (PanelDexClass) -> List<PanelDexMethodInfo>,
        body: (PanelDexClass, PanelDexMethodInfo) -> PanelDexBody,
        format: PanelAutoMapDexFormat,
        pkgField: String,
        activityField: String,
    ): Map<String, String> {
        val accessorSemantic = HashMap<String, String>()
        for (ec in entryHierarchy) {
            for (gm in methods(ec)) {
                if (gm.isStatic || gm.params.isNotEmpty() || gm.ret != format.stringDescriptor || gm.codeOff <= 0) continue
                val reads = body(ec, gm).fields.filter { f ->
                    f.read && !f.isStatic && f.owner in entryNames
                }
                if (reads.size == 1) {
                    val fieldName = reads[0].name
                    if (fieldName == pkgField) {
                        accessorSemantic[ec.name + "#" + gm.name] = "pkg"
                    } else if (fieldName == activityField) {
                        accessorSemantic[ec.name + "#" + gm.name] = "activity"
                    }
                }
            }
        }
        return accessorSemantic
    }

    /** 沿指令流维护「寄存器 → 参数下标 / 语义」，把 pkg / activity 语义落到尚未定角色的 String 参数上。 */
    private fun launcherRoles(
        params: List<String>,
        roles: Array<String?>,
        discriminatorRole: String,
        pkgField: String,
        activityField: String,
        entryNames: Set<String>,
        accessorSemantic: Map<String, String>,
        readParamOrigins: () -> Map<Int, Int>,
        readInsns: () -> List<PanelDexInsn>,
        format: PanelAutoMapDexFormat,
    ): List<String> {
        val origins = readParamOrigins().toMutableMap()
        if (origins.isEmpty()) return emptyList()
        val paramRegs = origins.keys.toSet()
        fun clearOrigin(dst: Int?) {
            if (dst != null && dst !in paramRegs) origins.remove(dst)
        }
        val regSem = HashMap<Int, String>()
        var pendingResult: String? = null
        for (ins in readInsns()) {
            val op = ins.op
            when {
                op == 0x01 || op == 0x04 || op == 0x07 || op == 0x02 || op == 0x05 || op == 0x08 -> {
                    val dst = ins.dst
                    val src = ins.srcReg
                    if (dst != null) {
                        val origin = if (src != null) origins[src] else null
                        if (origin != null) origins[dst] = origin else clearOrigin(dst)
                        val sem = if (src != null) regSem[src] else null
                        if (sem != null) regSem[dst] = sem else regSem.remove(dst)
                    }
                    pendingResult = null
                }
                op in 0x0a..0x0d -> {
                    val dst = ins.dst
                    if (dst != null) {
                        clearOrigin(dst)
                        val pending = pendingResult
                        if (pending != null) regSem[dst] = pending else regSem.remove(dst)
                    }
                    pendingResult = null
                }
                op in 0x12..0x15 || op == 0x1a || op == 0x1b || op == 0x1c || op == 0x1f ||
                    op == 0x20 || op == 0x22 || op == 0x23 -> {
                    ins.dst?.let {
                        clearOrigin(it)
                        regSem.remove(it)
                    }
                    pendingResult = null
                }
                ins.field != null -> {
                    val f = ins.field
                    val dst = ins.dst
                    if (f != null && dst != null) {
                        clearOrigin(dst)
                        val isRead = op in 0x52..0x58 || op in 0x60..0x66
                        val instanceRead = op in 0x52..0x58
                        var sem: String? = null
                        if (isRead && instanceRead && f.owner in entryNames) {
                            if (f.name == pkgField) sem = "pkg"
                            else if (f.name == activityField) sem = "activity"
                        }
                        if (sem != null) regSem[dst] = sem else regSem.remove(dst)
                    }
                    pendingResult = null
                }
                ins.ref != null -> {
                    val ref = ins.ref
                    val args = ins.argRegs
                    if (ref != null && args != null) {
                        for (i in args.indices) {
                            val sem = regSem[args[i]] ?: continue
                            if (sem != "pkg" && sem != "activity") continue
                            for (j in args.indices) {
                                if (i == j) continue
                                val origin = origins[args[j]] ?: continue
                                if (origin < 0 || origin >= params.size) continue
                                if (params[origin] != format.stringDescriptor) continue
                                if (roles[origin] != null) continue
                                if (sem == "pkg" && roles.contains("pkg")) continue
                                if (sem == "activity" && roles.contains("activity")) continue
                                roles[origin] = sem
                            }
                        }
                        val key = ref.owner + "#" + ref.name
                        pendingResult =
                            if (ref.params.isEmpty() && ref.ret == format.stringDescriptor &&
                                accessorSemantic.containsKey(key)
                            ) {
                                accessorSemantic[key]
                            } else {
                                null
                            }
                    } else {
                        pendingResult = null
                    }
                }
                else -> pendingResult = null
            }
        }
        if (roles.any { it == null }) return emptyList()
        if (!roles.contains("pkg") || !roles.contains("activity") || !roles.contains(discriminatorRole)) {
            return emptyList()
        }
        val out = ArrayList<String>(roles.size)
        for (role in roles) out.add(role ?: return emptyList())
        return out
    }
}

/**
 * 「更多」面板的兜底选择策略。
 *
 * 主通道（侧边栏 UI 进程内由模块接管内容窗口）失败时，只稳定落到模块内建的自绘面板：
 * - 不调用系统侧边栏的「功能视图」事务（0x0c/0x0b/0x0d）；它们不是「全部应用」面板，
 *   会和内建自绘面板交替/叠加显示，表现为来回切换；
 * - 一次失败后在短冷却期内继续使用内建面板，避免瞬时失败导致连续触发在原生/自绘间抖动；
 * - 原生面板再次成功显示时立即解除冷却。
 *
 * 只包含纯逻辑，方便在 JVM 单测里覆盖。
 */
internal class MorePanelFallbackPolicy(
    private val cooldownMs: Long = DEFAULT_COOLDOWN_MS,
) {
    private var builtInUntil = 0L

    /** 当前是否应跳过原生通道、直接显示内建自绘面板。 */
    fun preferBuiltIn(now: Long): Boolean = now < builtInUntil

    /** 本次会话最终落到内建自绘面板：开始/续期冷却。 */
    fun onFallbackToBuiltIn(now: Long) {
        if (cooldownMs > 0L) builtInUntil = now + cooldownMs
    }

    /** 原生内容窗口成功显示：立即解除冷却，下一次正常尝试原生。 */
    fun onNativeShown() {
        builtInUntil = 0L
    }

    fun reset() {
        builtInUntil = 0L
    }

    /** 原生能力判定结果：已就绪 / 仍异步解析（等待）/ 已确定不可用（回退）。 */
    enum class TargetState { Ready, Pending, Unavailable }

    /** 同一轮重试耗尽后的去向：从未成功过原生可回退自绘；原生已确认可用则放弃本次显示。 */
    enum class ExhaustedAction { BuiltInFallback, Abandon }

    companion object {
        const val DEFAULT_COOLDOWN_MS: Long = 20_000L

        fun targetState(targetAvailable: Boolean, resolutionPending: Boolean): TargetState =
            when {
                targetAvailable -> TargetState.Ready
                resolutionPending -> TargetState.Pending
                else -> TargetState.Unavailable
            }

        /**
         * 重试耗尽后的选择。
         *
         * 原生成功显示过一次就永久视为可用（直到侧栏/系统指纹变化）：后续即使瞬时失败
         * 也只放弃本次显示，绝不回退自绘面板；从未成功过才允许自绘兜底。
         */
        fun onRetriesExhausted(nativeConfirmed: Boolean): ExhaustedAction =
            if (nativeConfirmed) ExhaustedAction.Abandon else ExhaustedAction.BuiltInFallback

        /** 冷却期内的自绘粘滞只对“从未确认原生可用”的设备生效。 */
        fun canUseStickyBuiltIn(nativeConfirmed: Boolean, cooldownActive: Boolean): Boolean =
            !nativeConfirmed && cooldownActive
    }
}

/**
 * 「更多」面板原生通道已确认可用的持久状态。
 *
 * 一旦原生面板在用户设备上成功显示过一次，后续触发就只走原生通道；冷启动/进程重建
 * 造成的瞬时失败通过有限重试吸收，重试耗尽也不再回退内建自绘面板，避免原生与自绘
 * 来回切换。状态带「设备/系统 + 侧栏应用版本与更新时间」指纹：
 * - 侧栏应用更新或系统 OTA（指纹变化）后旧确认自动作废，重新探测一次；
 * - 从未成功过时仍允许首次兜底自绘面板作为旧版/不可用环境的兼容保障。
 *
 * 持久化读写由调用方注入，方便在 JVM 单测里验证跨实例（近似跨进程/重启）行为。
 */
internal class MorePanelNativeAvailability(
    private val load: () -> String?,
    private val save: (String) -> Unit,
) {
    /** 当前指纹是否已确认原生可用；指纹变化会清掉旧确认并返回 false 以便重新探测。 */
    fun isConfirmed(stamp: String): Boolean {
        val stored = runCatching { load() }.getOrNull().orEmpty()
        if (stored.isEmpty()) return false
        if (stored == stamp) return true
        runCatching { save("") }
        return false
    }

    /** 原生面板成功显示：记录当前指纹。 */
    fun confirm(stamp: String) {
        if (stamp.isEmpty()) return
        runCatching { save(stamp) }
    }

    fun reset() {
        runCatching { save("") }
    }
}

/**
 * 「更多」面板主通道的瞬时失败重试策略。
 *
 * 侧栏 UI 进程冷启动/重启时，第一次握手可能因为连接尚未就绪、进程正在重启或
 * 服务描述符暂不可用而很快失败；此时若立即落回内建自绘面板，下一次触发进程已热、
 * 又会成功，用户就会看到原生面板与自绘面板来回切换。这里在同一次触发内允许
 * 有限次数、带退避与总时限的重试，把这类瞬时失败吸收掉，只有确实不可用才回退
 * （从未成功过原生时）或放弃本次显示（原生已确认可用时不再回退自绘）。
 */
internal class MorePanelRetryPolicy(
    private val maxAttempts: Int = DEFAULT_MAX_ATTEMPTS,
    private val minRemainingMs: Long = DEFAULT_MIN_REMAINING_MS,
) {
    /** [attempt] 从 0 开始计数；返回是否还允许再发起下一次尝试。 */
    fun canRetry(attempt: Int, now: Long, overallDeadline: Long): Boolean {
        if (attempt + 1 >= maxAttempts) return false
        return overallDeadline - now >= minRemainingMs
    }

    /** 第 [attempt] 次失败后的退避时长，给侧栏冷启动留出启动/绑定时间。 */
    fun retryDelayMs(attempt: Int): Long {
        if (attempt <= 0) return 0L
        return RETRY_DELAYS_MS.getOrElse(attempt - 1) { RETRY_DELAYS_MS.last() }
    }

    companion object {
        const val DEFAULT_MAX_ATTEMPTS: Int = 3
        const val DEFAULT_MIN_REMAINING_MS: Long = 400L

        /** 第 1、2、3、4 次重试前的等待，累计不超过准备预算。 */
        val RETRY_DELAYS_MS: LongArray = longArrayOf(120L, 300L, 700L, 1200L)
    }
}

/**
 * 「更多」面板应用条目点击的纯逻辑分流。
 *
 * ColorOS 15（侧边栏 15.5.7）的 EntryBean 用布尔 isCloned 表示分身、没有 mutiUserId；
 * 该版本的宿主点击回调进入 PageRoutUtils.startNormalApp 后会尝试厂商 zoom 入口，失败时
 * 默认回调是空实现，不会退回普通 startActivity，普通应用点了只会收起面板。
 * 因此旧布局下普通应用/快捷方式由模块按 EntryBean 字段显式拉起，工具仍走工具通道，
 * 分身保留宿主点击；现代布局（17）全部保留宿主原生点击。
 */
internal object PanelEntryLaunchPolicy {
    /** 结构判定：旧 EntryBean 有 isCloned、没有 mutiUserId（不按版本号/SDK 判断）。 */
    fun usesLegacyEntryLayout(entryFields: Map<String, String>): Boolean =
        "isCloned" in entryFields && "mutiUserId" !in entryFields

    /** 是否由模块自己显式拉起（不走宿主点击回调）。 */
    fun shouldLaunchSelf(
        legacyLayout: Boolean,
        isTool: Boolean,
        isClone: Boolean,
        hasEntry: Boolean,
    ): Boolean = legacyLayout && !isTool && !isClone && hasEntry
}

/**
 * 「更多」面板收藏区条目的纯逻辑：解析系统 `coloros_ep_entry_user.xml` 里的收藏条目属性，
 * 并把 alias / clone / muti_user_id 归一成可构造面板条目的目标。
 *
 * 系统原生分身条目的 alias 是 `包名#Activity#userId`（三段），而侧边栏设置里可能存在
 * `包名#userId` 这样的旧别名；收藏副本的 XML 条目还额外带 clone / muti_user_id / pkg / act。
 * 这里只做字符串与属性判定，不依赖 Android，方便在 JVM 单测里覆盖。
 */
internal data class FavoriteItemSpec(
    val alias: String,
    val type: Int?,
    val clone: Boolean,
    val mutiUserId: Int,
    val pkg: String?,
    val activity: String?,
)

internal data class ParsedAlias(
    val pkg: String,
    val activity: String?,
    val userId: Int,
    val hasSeparator: Boolean,
)

internal data class FavoriteTarget(
    val alias: String,
    val isTool: Boolean,
    val pkg: String?,
    val activity: String?,
    val userId: Int,
    val requestedClone: Boolean,
)

internal object PanelFavoriteEntryPolicy {

    private val ITEM_TAG = Regex("<item\\b([^>]*)>", RegexOption.IGNORE_CASE)
    private val ATTR = Regex("([A-Za-z_][A-Za-z0-9_.:-]*)\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)')")

    /**
     * 解析收藏条目 XML，只保留 type 为 null / 0 / 2 且 alias 有效的条目。
     * 支持属性乱序、单双引号、属性等号两侧空白、自闭合标签；alias 缺失或为空时
     * 用 <item> 文本 trim 兜底（仅当文本看起来像 alias）。
     */
    fun parseUserXml(text: String): List<FavoriteItemSpec> {
        val out = ArrayList<FavoriteItemSpec>()
        for (match in ITEM_TAG.findAll(text)) {
            val rawAttrs = match.groupValues[1]
            val selfClosing = rawAttrs.trimEnd().endsWith("/")
            val attrsText = if (selfClosing) rawAttrs.trimEnd().dropLast(1) else rawAttrs
            val body =
                if (selfClosing) {
                    ""
                } else {
                    val start = match.range.last + 1
                    val close = text.indexOf("</item>", start)
                    if (close >= 0) decodeXml(text.substring(start, close)) else ""
                }
            val attrs = HashMap<String, String>()
            for (m in ATTR.findAll(attrsText)) {
                val name = m.groupValues[1].lowercase()
                val value = decodeXml(m.groupValues[2].ifEmpty { m.groupValues[3] })
                attrs.putIfAbsent(name, value)
            }
            specFromAttributes(attrs, body)?.let { out.add(it) }
        }
        return out
    }

    /**
     * 把单个 `<item>` 的属性与文本归一成 [FavoriteItemSpec]。
     *
     * 系统资源里的默认列表（ColorOS 15 的 `coloros_ep_entry_user`）是
     * `<item type="0">screen_shot</item>` / `<item type="2">pkg</item>` 这种
     * 只有 type + 文本的形态；用户 XML 则带 alias/pkg/act/clone 等属性。两种都走这里。
     */
    fun specFromAttributes(attributes: Map<String, String>, rawBody: String): FavoriteItemSpec? {
        val attrs = HashMap<String, String>(attributes.size)
        for ((key, value) in attributes) attrs.putIfAbsent(key.lowercase(), value)
        val rawType = attrs["type"]?.trim()
        val type: Int? =
            when (rawType) {
                null -> null
                "0" -> 0
                "2" -> 2
                else -> return null
            }
        val aliasAttr = attrs["alias"]?.trim().orEmpty()
        val bodyAlias = rawBody.trim()
        val alias =
            when {
                aliasAttr.isNotEmpty() -> aliasAttr
                looksLikeAlias(bodyAlias) -> bodyAlias
                else -> ""
            }
        if (!looksLikeAlias(alias)) return null
        val cloneRaw = firstAttr(attrs, "clone", "isclone")
        val clone =
            cloneRaw != null &&
                (cloneRaw.trim().equals("true", ignoreCase = true) || cloneRaw.trim() == "1")
        val mutiUserId =
            parsePositiveInt(firstAttr(attrs, "muti_user_id", "mutiuserid", "user_id", "userid"))
        return FavoriteItemSpec(
            alias = alias,
            type = type,
            clone = clone,
            mutiUserId = mutiUserId,
            pkg = firstAttr(attrs, "pkg", "package"),
            activity = firstAttr(attrs, "act", "activity"),
        )
    }

    /**
     * 从系统资源 XML 的多个 `<list type="normal|exp|light">` 里选一份默认列表。
     *
     * 优先 normal（标准版主题）；缺失时退回第一个非空列表，避免按版本号判断。
     */
    fun selectDefaultList(lists: Map<String, List<FavoriteItemSpec>>): List<FavoriteItemSpec>? {
        lists["normal"]?.takeIf { it.isNotEmpty() }?.let { return it }
        return lists.values.firstOrNull { it.isNotEmpty() }
    }

    /**
     * 模块自己的固定项（底角手势菜单的置顶列表）映射成收藏条目。
     *
     * 只在系统用户 XML 与默认资源都拿不到收藏时才作为兜底；快捷方式条目不在收藏区支持范围。
     */
    fun fromPinnedTargets(targets: List<PinnedTarget>): List<FavoriteItemSpec> {
        val out = ArrayList<FavoriteItemSpec>(targets.size)
        for (target in targets) {
            when (target) {
                is PinnedTarget.App -> out.add(
                    FavoriteItemSpec(
                        alias = target.packageName + "#" + target.className,
                        type = 2,
                        clone = false,
                        mutiUserId = 0,
                        pkg = target.packageName,
                        activity = target.className,
                    ),
                )
                is PinnedTarget.Sidebar -> {
                    val parsed = parseAlias(target.alias)
                    val pkg = validPart(parsed.pkg)
                    val userId = if (target.userId > 0) target.userId else parsed.userId
                    when (target.kind) {
                        PinnedTarget.Kind.Tool -> out.add(
                            FavoriteItemSpec(
                                alias = target.alias,
                                type = 0,
                                clone = false,
                                mutiUserId = 0,
                                pkg = null,
                                activity = null,
                            ),
                        )
                        PinnedTarget.Kind.AppEntry -> out.add(
                            FavoriteItemSpec(
                                alias = target.alias,
                                type = 2,
                                clone = userId > 0,
                                mutiUserId = userId,
                                pkg = pkg,
                                activity = parsed.activity,
                            ),
                        )
                        PinnedTarget.Kind.CloneApp -> out.add(
                            FavoriteItemSpec(
                                alias = target.alias,
                                type = 2,
                                clone = true,
                                mutiUserId = userId,
                                pkg = pkg,
                                activity = parsed.activity,
                            ),
                        )
                        PinnedTarget.Kind.Shortcut -> Unit
                    }
                }
            }
        }
        return out
    }

    /**
     * 解析面板 alias：
     * - 无 `#`：工具，pkg 即 alias；
     * - `pkg#x`：x 为纯数字 > 0 时是 userId，否则是 activity；
     * - `pkg#a#b`：a 是 userId 时语义为 `pkg#userId#activity`；
     *   b 是 userId 时是原生的 `pkg#activity#userId`；否则 activity=a；
     * - 超过三段时尽量按前两段 / 末段的数字安全解析，不抛异常。
     */
    fun parseAlias(alias: String): ParsedAlias {
        if (!alias.contains('#')) return ParsedAlias(alias, null, 0, false)
        val parts = alias.split('#')
        val pkg = parts.firstOrNull().orEmpty()
        if (parts.size == 2) {
            val x = parts[1]
            val uid = positiveUserId(x)
            return if (uid > 0) {
                ParsedAlias(pkg, null, uid, true)
            } else {
                ParsedAlias(pkg, x.takeIf { it.isNotEmpty() }, 0, true)
            }
        }
        if (parts.size == 3) {
            val a = parts[1]
            val b = parts[2]
            val aUid = positiveUserId(a)
            if (aUid > 0) {
                return ParsedAlias(pkg, b.takeIf { it.isNotEmpty() }, aUid, true)
            }
            val bUid = positiveUserId(b)
            if (bUid > 0) {
                return ParsedAlias(pkg, a.takeIf { it.isNotEmpty() }, bUid, true)
            }
            return ParsedAlias(pkg, a.takeIf { it.isNotEmpty() }, 0, true)
        }
        val a = parts[1]
        val aUid = positiveUserId(a)
        if (aUid > 0) {
            val activity = parts.subList(2, parts.size).joinToString("#").takeIf { it.isNotEmpty() }
            return ParsedAlias(pkg, activity, aUid, true)
        }
        val last = parts.last()
        val lastUid = positiveUserId(last)
        if (lastUid > 0) {
            val activity = parts.subList(1, parts.size - 1).joinToString("#").takeIf { it.isNotEmpty() }
            return ParsedAlias(pkg, activity, lastUid, true)
        }
        return ParsedAlias(pkg, a.takeIf { it.isNotEmpty() }, 0, true)
    }

    /**
     * 把 XML 条目解析成可直接构造的目标。
     * 属性优先于 alias 推断，但 userId 取 spec.mutiUserId（>0）或 alias 解析值。
     */
    fun resolve(spec: FavoriteItemSpec): FavoriteTarget? {
        val parsed = parseAlias(spec.alias)
        val specPkg = validPart(spec.pkg)
        val parsedPkg = validPart(parsed.pkg)
        if (spec.type == 0 || (spec.type == null && !parsed.hasSeparator)) {
            return FavoriteTarget(
                alias = spec.alias,
                isTool = true,
                pkg = specPkg ?: parsedPkg,
                activity = parsed.activity,
                userId = 0,
                requestedClone = false,
            )
        }
        val pkg = specPkg ?: parsedPkg ?: return null
        val userId = if (spec.mutiUserId > 0) spec.mutiUserId else parsed.userId
        var activity = validPart(spec.activity) ?: parsed.activity
        // 防御：纯数字的 userId 绝不能被当成 activity。
        if (activity != null && userId > 0 && activity == userId.toString() && activity.all { it.isDigit() }) {
            activity = null
        }
        val requestedClone = spec.clone || userId > 0
        return FavoriteTarget(
            alias = spec.alias,
            isTool = false,
            pkg = pkg,
            activity = activity,
            userId = userId,
            requestedClone = requestedClone,
        )
    }

    /** 系统原生分身 alias 是 `pkg#activity#userId`；缺 activity 时退回占位 `pkg#userId`。 */
    fun canonicalAlias(pkg: String, activity: String?, userId: Int): String {
        if (userId > 0) {
            return if (!activity.isNullOrEmpty()) "$pkg#$activity#$userId" else "$pkg#$userId"
        }
        return if (activity.isNullOrEmpty()) pkg else "$pkg#$activity"
    }

    private fun firstAttr(attrs: Map<String, String>, vararg names: String): String? {
        for (name in names) {
            attrs[name]?.let { return it }
        }
        return null
    }

    private fun validPart(value: String?): String? {
        if (value == null) return null
        val trimmed = value.trim()
        return trimmed.takeIf { it.isNotEmpty() && it != "null" }
    }

    private fun parsePositiveInt(raw: String?): Int {
        if (raw == null) return 0
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || !trimmed.all { it.isDigit() }) return 0
        val value = trimmed.toIntOrNull() ?: return 0
        return if (value > 0) value else 0
    }

    private fun positiveUserId(part: String): Int {
        if (part.isEmpty() || !part.all { it.isDigit() }) return 0
        val value = part.toIntOrNull() ?: return 0
        return if (value > 0) value else 0
    }

    private fun looksLikeAlias(value: String): Boolean {
        if (value.isEmpty() || value.length > 512) return false
        if (value.startsWith("#")) return false
        return value.none { it.isWhitespace() || it == '<' || it == '>' || it == '"' || it == '\'' }
    }

    private fun decodeXml(value: String): String {
        if (!value.contains('&')) return value
        var out = value
        val numeric = Regex("&#([xX]?[0-9A-Fa-f]+);")
        out = numeric.replace(out) { m ->
            val raw = m.groupValues[1]
            val code =
                if (raw.startsWith("x") || raw.startsWith("X")) {
                    raw.substring(1).toIntOrNull(16)
                } else {
                    raw.toIntOrNull()
                }
            if (code != null && code > 0) String(Character.toChars(code)) else m.value
        }
        return out
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&amp;", "&")
    }
}

/**
 * 「更多」面板列表的两件纯逻辑：按「面板过滤」名单剔除应用、给「最近」去掉收藏区已有的条目。
 *
 * 这里写成纯函数而不散在 platform/coloros 的分组注入器里，
 * 是因为这里的判定只吃 alias / 包名这类字符串，可以在 JVM 单测里直接验证——
 * 面板本身的反射路径无法单测，可搬出的判定均搬出。
 *
 * **别名（alias）是主键**：面板里同一条目在两个分组里的别名一致，
 * 分身是 `包名#userId`，主应用是 `包名/Activity`，两者天然不同、不会互相误删。
 */
internal object PanelListPolicy {

    /**
     * 该条目是否要隐藏。
     *
     * @param packageName 条目所属包名（不能从 alias 推：主应用的 alias 是组件名）
     * @param hidden 隐藏名单（包名）
     */
    fun isHidden(packageName: String?, hidden: Collection<String>): Boolean =
        packageName != null && hidden.any { it == packageName }

    /**
     * 给「最近」去掉已在收藏区出现的条目。
     *
     * 只按别名比对：收藏区放的是用户自己挑的那几个条目，最近里同一个条目再出现一次
     * 就是重复。**菜单固定项不参与**——那是另一份配置，不该影响面板的「最近」。
     *
     * @param recent 最近分组的条目别名，保持原顺序
     * @param favorite 收藏分组的条目别名
     */
    fun dedupeRecent(recent: List<String>, favorite: Collection<String>): List<String> {
        if (favorite.isEmpty()) return recent
        val taken = favorite.toHashSet()
        return recent.filterNot { alias -> alias.isEmpty() || taken.contains(alias) }
    }
}

/** 一次字段访问：读或写、是否静态，以及字段的所属类、名称与类型。 */
internal class SidebarDexFieldAccess(
    val read: Boolean,
    val isStatic: Boolean,
    val owner: String,
    val name: String,
    val type: String,
)

/** 方法体证据；四类证据都为空时 [isEmpty] 为 true。 */
internal class SidebarDexBody(
    val fields: List<SidebarDexFieldAccess> = emptyList(),
    val calls: List<SidebarDexMethodRef> = emptyList(),
    val news: List<String> = emptyList(),
    val constStrings: List<String> = emptyList(),
) {
    val isEmpty: Boolean
        get() = fields.isEmpty() && calls.isEmpty() && news.isEmpty() && constStrings.isEmpty()
}

/**
 * 侧边栏 APK 的 dex 解码：code item 解码。
 *
 * 从方法体里解出规则需要的四类证据：字段访问、方法调用、new-instance 的类型与字符串常量。
 * 解码在操作码宽度非正或 payload 越界处停止，返回已解出的部分，单个畸形方法体不结束整个解析。
 * 指令宽度表经 [SidebarAutoMapDexFormat] 传入；本实现与「更多」面板的指令解码相互独立，
 * 只把 new-instance（0x22）记作实例化证据，共用解码会让两处提取到的证据不一致。
 */
internal object SidebarAutoMapCode {
    /** 解码一个方法的 code item；没有 code item 或偏移越界时返回空证据。 */
    fun decodeBody(cls: SidebarDexClass, method: SidebarDexMethodInfo, format: SidebarAutoMapDexFormat): SidebarDexBody {
        val codeOff = method.codeOff
        if (codeOff <= 0 || codeOff > 0x7fffffffL) return SidebarDexBody()
        val off = codeOff.toInt()
        val dex = cls.dex
        val dataSize = dex.data.size
        if (off + 16 > dataSize) return SidebarDexBody()
        val insnsSize = dex.u32(off + 12)
        if (insnsSize <= 0) return SidebarDexBody()
        val insnsOff = off + 16
        if (insnsSize > (dataSize - insnsOff).toLong() / 2L) return SidebarDexBody()
        val size = insnsSize.toInt()
        val fields = ArrayList<SidebarDexFieldAccess>()
        val calls = ArrayList<SidebarDexMethodRef>()
        val news = ArrayList<String>()
        val constStrings = ArrayList<String>()
        var u = 0
        while (u < size) {
            val unit = dex.u16(insnsOff + u * 2)
            // switch / fill-array-data 的 payload 不是可执行指令，按 payload 结构跳过；
            // 当作操作码读取会把 payload 里的数据误解成字段访问或方法调用。
            if (unit == 0x0100 || unit == 0x0200 || unit == 0x0300) {
                if (unit == 0x0100) {
                    if (u + 1 >= size) break
                    val count = dex.u16(insnsOff + (u + 1) * 2)
                    u += 4 + count * 2
                } else if (unit == 0x0200) {
                    if (u + 1 >= size) break
                    val count = dex.u16(insnsOff + (u + 1) * 2)
                    u += 2 + count * 4
                } else {
                    if (u + 3 >= size) break
                    val width = dex.u16(insnsOff + (u + 1) * 2)
                    val count =
                        (dex.u32(insnsOff + (u + 2) * 2) and 0xffffffffL)
                    val units = ((width.toLong() * count + 1L) / 2L)
                    if (units < 0 || units > Int.MAX_VALUE) break
                    u += 4 + units.toInt()
                }
                continue
            }
            val op = unit and 0xff
            when {
                op in 0x52..0x58 || op in 0x59..0x5f -> {
                    if (u + 1 >= size) break
                    val field = dex.field(dex.u16(insnsOff + (u + 1) * 2))
                    if (field != null) {
                        fields.add(
                            SidebarDexFieldAccess(
                                read = op <= 0x58,
                                isStatic = false,
                                owner = field.owner,
                                name = field.name,
                                type = field.type,
                            ),
                        )
                    }
                }

                op in 0x60..0x66 || op in 0x67..0x6d -> {
                    if (u + 1 >= size) break
                    val field = dex.field(dex.u16(insnsOff + (u + 1) * 2))
                    if (field != null) {
                        fields.add(
                            SidebarDexFieldAccess(
                                read = op <= 0x66,
                                isStatic = true,
                                owner = field.owner,
                                name = field.name,
                                type = field.type,
                            ),
                        )
                    }
                }

                op in 0x6e..0x72 || op in 0x74..0x78 -> {
                    if (u + 1 >= size) break
                    val methodRef = dex.method(dex.u16(insnsOff + (u + 1) * 2))
                    if (methodRef != null) calls.add(methodRef)
                }

                op == 0x22 -> {
                    if (u + 1 >= size) break
                    val type = dex.type(dex.u16(insnsOff + (u + 1) * 2))
                    if (type != null) news.add(type)
                }

                op == 0x1a -> {
                    if (u + 1 >= size) break
                    dex.string(dex.u16(insnsOff + (u + 1) * 2))?.let(constStrings::add)
                }

                op == 0x1b -> {
                    if (u + 2 >= size) break
                    val index = dex.u32(insnsOff + (u + 1) * 2)
                    if (index in 0..Int.MAX_VALUE.toLong()) {
                        dex.string(index.toInt())?.let(constStrings::add)
                    }
                }
            }
            val width = format.insnWidth[op]
            if (width <= 0) break
            u += width
        }
        return SidebarDexBody(fields, calls, news, constStrings)
    }
}

/**
 * dex 格式常量与查表函数，由调用方提供。
 *
 * 指令宽度表、描述符与集合类型表和「更多」面板的解析共用一份，存放在 apps/ 一侧；下层不依赖上层，
 * 因此经构造参数传入，不复制常量。EntryBean 的 Parcel 字段语义表同样存放在 apps/ 一侧，以查表函数传入。
 */
internal class SidebarAutoMapDexFormat(
    /** 每条 Dalvik 指令占用的 16-bit code unit 数，下标为操作码；只读。 */
    val insnWidth: IntArray,
    /** java.lang.String 的描述符。 */
    val stringDescriptor: String,
    /** java.lang.Object 的描述符。 */
    val objectDescriptor: String,
    /** android.content.Context 的描述符。 */
    val contextDescriptor: String,
    /** 已知集合类型的描述符。 */
    val collectionTypes: Set<String>,
    /** 按 writeToParcel 读取到的字段类型序列查出 EntryBean 的语义名序列；没有已知形态时返回 null。 */
    val parcelSemanticsFor: (List<String>) -> List<String>?,
)

/**
 * 侧边栏 APK 的 dex 解码：dex 模型与表解码。
 *
 * 只按 dex 格式读出字符串、类型、原型、字段、方法与类定义；偏移或数量越界一律以
 * [AutoMapException] 的原因码结束，由调用方决定降级与日志。
 * 类数据（字段与方法表）延迟到首次访问时解码，规则未触及的类不产生解码开销。
 *
 * 本实现与「更多」面板的解码器（[PanelAutoMapDex]）是两份独立的实现，不合并、不互相复用：
 * 共用一份时，一侧调整越界判定或表读取会同时改变两处定位到的宿主成员，挂钩随之指向错误的成员。
 */
internal object SidebarAutoMapDex {
    /**
     * dex 解析失败时携带原因码的异常。
     *
     * 类名会进入失败原因码：类表为空时调用方以 simpleName 作为原因码
     * （形如 SIDEBAR_AUTOMAP_PARSE_FAILED_AutoMapException），因此类名保持为 AutoMapException，不随所在文件命名。
     * 本包内已有「更多」面板解码器的同名顶层类，两个解码器不共用异常类型，
     * 否则一侧的越界判定会经同一条 catch 分支改变另一侧的失败原因码；
     * 所以本实现的异常嵌套在解码器内；嵌套类的 simpleName 与顶层类相同，原因码不变。
     */
    class AutoMapException(val reason: String) : Exception(reason)

    /** 解析 dex 头与各表并建立类定义；任一表越界即以原因码结束整个 dex 的解析。 */
    fun parse(data: ByteArray): SidebarDex {
        if (data.size < 112) throw SidebarAutoMapDex.AutoMapException("BAD_DEX")
        if (data[0] != 'd'.code.toByte() || data[1] != 'e'.code.toByte() ||
            data[2] != 'x'.code.toByte() || data[3] != '\n'.code.toByte()
        ) throw SidebarAutoMapDex.AutoMapException("BAD_MAGIC")
        return Bytes(data).readTables()
    }

    /** dex 头与各表的只读访问：偏移与长度越界一律以 BAD_BOUNDS 或 BAD_<表名> 结束。 */
    private class Bytes(val data: ByteArray) {
        fun u32(offset: Int): Long {
            if (offset < 0 || offset + 4 > data.size) throw SidebarAutoMapDex.AutoMapException("BAD_BOUNDS")
            return (data[offset].toLong() and 0xffL) or
                ((data[offset + 1].toLong() and 0xffL) shl 8) or
                ((data[offset + 2].toLong() and 0xffL) shl 16) or
                ((data[offset + 3].toLong() and 0xffL) shl 24)
        }
        fun u16(offset: Int): Int {
            if (offset < 0 || offset + 2 > data.size) throw SidebarAutoMapDex.AutoMapException("BAD_BOUNDS")
            return (data[offset].toInt() and 0xff) or ((data[offset + 1].toInt() and 0xff) shl 8)
        }
        fun checkRange(offset: Long, count: Long, unit: Long, label: String) {
            if (offset < 0 || count < 0 || unit <= 0) throw SidebarAutoMapDex.AutoMapException("BAD_" + label)
            val size = count.toLong() * unit
            if (size < 0 || offset > data.size.toLong() || size > data.size.toLong() - offset) {
                throw SidebarAutoMapDex.AutoMapException("BAD_" + label)
            }
        }

        /** 读出各表并建立类定义；任一表越界即以原因码结束整个 dex 的解析。 */
        fun readTables(): SidebarDex {
            val stringsSize = u32(56)
            val stringsOff = u32(60)
            checkRange(stringsOff, stringsSize, 4, "STRINGS")
            if (stringsSize > 2_000_000L) throw SidebarAutoMapDex.AutoMapException("TOO_MANY_STRINGS")
            val strings = Array(stringsSize.toInt()) { index ->
                val itemOff = u32(stringsOff.toInt() + index * 4).toInt()
                if (itemOff < 0 || itemOff >= data.size) throw SidebarAutoMapDex.AutoMapException("BAD_STRING_OFF")
                var p = itemOff
                while (p < data.size && (data[p].toInt() and 0x80) != 0) p++
                if (p >= data.size) throw SidebarAutoMapDex.AutoMapException("BAD_STRING_ULEB")
                p++
                val start = p
                while (p < data.size && data[p].toInt() != 0) p++
                if (p >= data.size) throw SidebarAutoMapDex.AutoMapException("BAD_STRING_END")
                String(data, start, p - start, StandardCharsets.UTF_8)
            }

            val typesSize = u32(64)
            val typesOff = u32(68)
            checkRange(typesOff, typesSize, 4, "TYPES")
            val types = Array(typesSize.toInt()) { index ->
                val stringIndex = u32(typesOff.toInt() + index * 4).toInt()
                strings.getOrNull(stringIndex) ?: throw SidebarAutoMapDex.AutoMapException("BAD_TYPE")
            }

            val protosSize = u32(72)
            val protosOff = u32(76)
            checkRange(protosOff, protosSize, 12, "PROTOS")
            val protoRet = IntArray(protosSize.toInt())
            val protoParams = Array(protosSize.toInt()) { IntArray(0) }
            for (index in 0 until protosSize.toInt()) {
                val itemOff = protosOff.toInt() + index * 12
                val retType = u32(itemOff + 4).toInt()
                if (retType < 0 || retType >= types.size) throw SidebarAutoMapDex.AutoMapException("BAD_PROTO_RET")
                protoRet[index] = retType
                val parametersOff = u32(itemOff + 8)
                if (parametersOff != 0L) {
                    if (parametersOff > Int.MAX_VALUE) throw SidebarAutoMapDex.AutoMapException("BAD_PROTO_PARAM")
                    val p = parametersOff.toInt()
                    val count = u32(p)
                    if (count > 65535L) throw SidebarAutoMapDex.AutoMapException("BAD_PROTO_PARAM")
                    checkRange(p + 4L, count, 2, "PROTO_PARAM")
                    val params = IntArray(count.toInt()) { k ->
                        val typeIndex = u16(p + 4 + k * 2)
                        if (typeIndex < 0 || typeIndex >= types.size) throw SidebarAutoMapDex.AutoMapException("BAD_PROTO_PARAM")
                        typeIndex
                    }
                    protoParams[index] = params
                }
            }

            val fieldsSize = u32(80)
            val fieldsOff = u32(84)
            checkRange(fieldsOff, fieldsSize, 8, "FIELDS")
            val fieldClassIdx = IntArray(fieldsSize.toInt())
            val fieldTypeIdx = IntArray(fieldsSize.toInt())
            val fieldNameIdx = IntArray(fieldsSize.toInt())
            for (index in 0 until fieldsSize.toInt()) {
                val itemOff = fieldsOff.toInt() + index * 8
                fieldClassIdx[index] = u16(itemOff)
                fieldTypeIdx[index] = u16(itemOff + 2)
                fieldNameIdx[index] = u32(itemOff + 4).toInt()
                if (fieldClassIdx[index] >= types.size || fieldTypeIdx[index] >= types.size ||
                    fieldNameIdx[index] >= strings.size
                ) throw SidebarAutoMapDex.AutoMapException("BAD_FIELD")
            }

            val methodsSize = u32(88)
            val methodsOff = u32(92)
            checkRange(methodsOff, methodsSize, 8, "METHODS")
            val methodClassIdx = IntArray(methodsSize.toInt())
            val methodProtoIdx = IntArray(methodsSize.toInt())
            val methodNameIdx = IntArray(methodsSize.toInt())
            for (index in 0 until methodsSize.toInt()) {
                val itemOff = methodsOff.toInt() + index * 8
                methodClassIdx[index] = u16(itemOff)
                methodProtoIdx[index] = u16(itemOff + 2)
                methodNameIdx[index] = u32(itemOff + 4).toInt()
                if (methodClassIdx[index] >= types.size || methodProtoIdx[index] >= protosSize ||
                    methodNameIdx[index] >= strings.size
                ) throw SidebarAutoMapDex.AutoMapException("BAD_METHOD")
            }

            val classDefsSize = u32(96)
            val classDefsOff = u32(100)
            checkRange(classDefsOff, classDefsSize, 32, "CLASS_DEFS")
            val classDefs = ArrayList<SidebarDexClass>(classDefsSize.toInt())
            // classDefs 反向引用 SidebarDex，因此先建 SidebarDex，再逐项填充类定义列表。
            val dex = SidebarDex(
                data = data,
                strings = strings,
                types = types,
                fieldClassIdx = fieldClassIdx,
                fieldTypeIdx = fieldTypeIdx,
                fieldNameIdx = fieldNameIdx,
                protoRetTypeIdx = protoRet,
                protoParams = protoParams,
                methodClassIdx = methodClassIdx,
                methodProtoIdx = methodProtoIdx,
                methodNameIdx = methodNameIdx,
                classDefs = classDefs,
            )
            for (index in 0 until classDefsSize.toInt()) {
                val itemOff = classDefsOff.toInt() + index * 32
                val classIndex = u32(itemOff).toInt()
                if (classIndex < 0 || classIndex >= types.size) throw SidebarAutoMapDex.AutoMapException("BAD_CLASS_DEF")
                val superIndex = u32(itemOff + 8)
                val superName =
                    if (superIndex == 0xffffffffL) null
                    else types.getOrNull(superIndex.toInt()) ?: throw SidebarAutoMapDex.AutoMapException("BAD_SUPER")
                val classDataOff = u32(itemOff + 24)
                classDefs.add(SidebarDexClass(types[classIndex], superName, dex, classDataOff))
            }
            return dex
        }
    }

    /** 解码类的字段与方法表；下标差值、访问标志与 code 偏移按 LEB128 读取，越界即以原因码结束。 */
    fun parseClassData(dex: SidebarDex, classDataOff: Int): SidebarDexClassData {
        if (classDataOff < 0 || classDataOff >= dex.data.size) throw SidebarAutoMapDex.AutoMapException("BAD_CLASS_DATA")
        val cursor = SidebarDexCursor(dex.data, classDataOff, dex.data.size)
        val staticFields = cursor.uleb()
        val instanceFields = cursor.uleb()
        val directMethods = cursor.uleb()
        val virtualMethods = cursor.uleb()
        if (staticFields > 1_000_000 || instanceFields > 1_000_000 ||
            directMethods > 1_000_000 || virtualMethods > 1_000_000
        ) throw SidebarAutoMapDex.AutoMapException("BAD_CLASS_DATA_COUNTS")
        val fields = ArrayList<SidebarDexFieldInfo>(staticFields + instanceFields)
        fun readFields(count: Int, isStatic: Boolean) {
            var index = 0
            repeat(count) {
                index += cursor.uleb()
                cursor.uleb() // 访问标志：规则不读取，但必须消费以推进游标。
                val ref = dex.field(index) ?: throw SidebarAutoMapDex.AutoMapException("BAD_FIELD_REF")
                fields.add(SidebarDexFieldInfo(ref.name, ref.type, isStatic))
            }
        }
        readFields(staticFields, true)
        readFields(instanceFields, false)
        val methods = ArrayList<SidebarDexMethodInfo>(directMethods + virtualMethods)
        fun readMethods(count: Int) {
            var index = 0
            repeat(count) {
                index += cursor.uleb()
                val flags = cursor.uleb()
                val codeOff = cursor.uleb().toLong() and 0xffffffffL
                val ref = dex.method(index) ?: throw SidebarAutoMapDex.AutoMapException("BAD_METHOD_REF")
                methods.add(
                    SidebarDexMethodInfo(
                        name = ref.name,
                        params = ref.params,
                        ret = ref.ret,
                        isStatic = (flags and 0x8) != 0,
                        flags = flags,
                        codeOff = codeOff,
                    ),
                )
            }
        }
        readMethods(directMethods)
        readMethods(virtualMethods)
        return SidebarDexClassData(fields, methods)
    }
}

/** dex 类数据段的游标：按 LEB128 读取无符号整数，越界以 BAD_DEX / BAD_ULEB 结束。 */
internal class SidebarDexCursor(val data: ByteArray, var pos: Int, val limit: Int) {
    fun u8(): Int {
        if (pos < 0 || pos >= limit) throw SidebarAutoMapDex.AutoMapException("BAD_DEX")
        return data[pos++].toInt() and 0xff
    }

    fun uleb(): Int {
        var result = 0
        var shift = 0
        while (true) {
            val b = u8()
            result = result or ((b and 0x7f) shl shift)
            if (b and 0x80 == 0) return result
            shift += 7
            if (shift > 28) throw SidebarAutoMapDex.AutoMapException("BAD_ULEB")
        }
    }
}

/** 一个 dex 文件的字符串、类型、原型、字段与方法表；按下标解析出字段与方法引用。 */
internal class SidebarDex(
    val data: ByteArray,
    val strings: Array<String>,
    val types: Array<String>,
    val fieldClassIdx: IntArray,
    val fieldTypeIdx: IntArray,
    val fieldNameIdx: IntArray,
    val protoRetTypeIdx: IntArray,
    val protoParams: Array<IntArray>,
    val methodClassIdx: IntArray,
    val methodProtoIdx: IntArray,
    val methodNameIdx: IntArray,
    val classDefs: List<SidebarDexClass>,
) {
    fun u16(offset: Int): Int {
        if (offset < 0 || offset + 2 > data.size) throw SidebarAutoMapDex.AutoMapException("BAD_BOUNDS")
        val d = data
        return (d[offset].toInt() and 0xff) or ((d[offset + 1].toInt() and 0xff) shl 8)
    }

    fun u32(offset: Int): Long {
        if (offset < 0 || offset + 4 > data.size) throw SidebarAutoMapDex.AutoMapException("BAD_BOUNDS")
        val d = data
        return (d[offset].toLong() and 0xffL) or
            ((d[offset + 1].toLong() and 0xffL) shl 8) or
            ((d[offset + 2].toLong() and 0xffL) shl 16) or
            ((d[offset + 3].toLong() and 0xffL) shl 24)
    }

    fun string(index: Int): String? = strings.getOrNull(index)

    fun type(index: Int): String? = types.getOrNull(index)

    fun field(index: Int): SidebarDexFieldRef? {
        if (index < 0 || index >= fieldClassIdx.size) return null
        val owner = type(fieldClassIdx[index]) ?: return null
        val fieldType = type(fieldTypeIdx[index]) ?: return null
        val name = string(fieldNameIdx[index]) ?: return null
        return SidebarDexFieldRef(owner, fieldType, name)
    }

    fun method(index: Int): SidebarDexMethodRef? {
        if (index < 0 || index >= methodClassIdx.size) return null
        val owner = type(methodClassIdx[index]) ?: return null
        val protoIndex = methodProtoIdx[index]
        if (protoIndex < 0 || protoIndex >= protoRetTypeIdx.size) return null
        val ret = type(protoRetTypeIdx[protoIndex]) ?: return null
        val paramIndexes = protoParams.getOrNull(protoIndex) ?: return null
        val params = ArrayList<String>(paramIndexes.size)
        for (typeIndex in paramIndexes) {
            params.add(type(typeIndex) ?: return null)
        }
        val name = string(methodNameIdx[index]) ?: return null
        return SidebarDexMethodRef(owner, name, params, ret)
    }
}

/** 字段引用的所属类、类型与名称。 */
internal class SidebarDexFieldRef(val owner: String, val type: String, val name: String)

internal class SidebarDexMethodRef(
    val owner: String,
    val name: String,
    val params: List<String>,
    val ret: String,
)

internal class SidebarDexFieldInfo(
    val name: String,
    val type: String,
    val isStatic: Boolean,
)

internal class SidebarDexMethodInfo(
    val name: String,
    val params: List<String>,
    val ret: String,
    val isStatic: Boolean,
    val flags: Int,
    val codeOff: Long,
) {
    val isAbstract: Boolean get() = (flags and 0x400) != 0
}

internal class SidebarDexClassData(val fields: List<SidebarDexFieldInfo>, val methods: List<SidebarDexMethodInfo>)

/** 类定义；字段与方法表在首次访问 [data] 时解码，之后复用同一份结果。 */
internal class SidebarDexClass(
    val name: String,
    val superName: String?,
    val dex: SidebarDex,
    private val classDataOff: Long,
) {
    private var loaded = false
    private var classData: SidebarDexClassData? = null

    fun data(): SidebarDexClassData? {
        if (!loaded) {
            loaded = true
            classData =
                if (classDataOff > 0 && classDataOff <= Int.MAX_VALUE.toLong()) {
                    SidebarAutoMapDex.parseClassData(dex, classDataOff.toInt())
                } else {
                    SidebarDexClassData(emptyList(), emptyList())
                }
        }
        return classData
    }
}

/**
 * 侧边栏 APK 的结构推断：按结构证据从类图里定位侧边栏宿主的类与成员，不依赖混淆后的类名。
 *
 * 每组定位都要求命中唯一，命中多个或零个时返回 null，由调用方按能力缺失降级：
 * 取第一个命中会把反射调用指向错误的宿主成员。
 * 方法体只在需要字节码证据的定位里解码，解码失败按该候选不匹配处理，不结束整个解析。
 */
internal object SidebarAutoMapStructure {
    /** 只在侧边栏入口解析里使用的描述符。 */
    private const val DESC_PARCEL = "Landroid/os/Parcel;"
    private const val DESC_INTENT = "Landroid/content/Intent;"

    /** 集合类型：已知集合描述符，或 java.util / java.util.concurrent / android.util 下按后缀识别的集合。 */
    fun isCollectionType(type: String, format: SidebarAutoMapDexFormat): Boolean {
        if (type in format.collectionTypes) return true
        if (type.startsWith("Ljava/util/") &&
            (type.endsWith("List;") || type.endsWith("Collection;") || type.endsWith("Set;") ||
                type.endsWith("Queue;") || type.endsWith("Deque;"))
        ) return true
        if (type.startsWith("Ljava/util/concurrent/") &&
            (type.endsWith("List;") || type.endsWith("Set;") || type.endsWith("Queue;") ||
                type.contains("CopyOnWrite"))
        ) return true
        if (type.startsWith("Landroid/util/") &&
            (type.endsWith("ArrayList;") || type.endsWith("ArraySet;") || type.endsWith("SparseArray;"))
        ) return true
        return false
    }

    /** 按类名后缀取类图里的第一个类；没有时返回 null。 */
    fun findSuffix(classes: Map<String, SidebarDexClass>, suffix: String): SidebarDexClass? =
        classes.values.firstOrNull { it.name.endsWith(suffix) }

    /** 构造方法与类初始化方法的名字；按行为定位成员时一律排除这两类方法。 */
    fun isCtor(name: String): Boolean = name == "<init>" || name == "<clinit>"

    /** 沿父类链判断候选类是否继承自指定祖先；继承链最多向上走 64 层，环状类定义不会导致死循环。 */
    fun isSubclass(candidate: SidebarDexClass, ancestor: String, classes: Map<String, SidebarDexClass>): Boolean {
        var current = candidate.superName
        var guard = 0
        while (current != null && guard++ < 64) {
            if (current == ancestor) return true
            current = classes[current]?.superName
        }
        return false
    }

    fun resolve(classes: LinkedHashMap<String, SidebarDexClass>, format: SidebarAutoMapDexFormat): SidebarStructure? {
        val helperPair = findHelperAndDataProxy(classes, format) ?: return null
        val helper = helperPair.first
        val dataProxy = helperPair.second
        val entry = findEntryStructure(classes, format)
        val toolPair = findToolHelperAndAbsTool(classes, format)
        val shortcutPair = findShortcutHelperAndShortcut(classes, format)
        val appPlatform = findAppPlatform(classes, format)
        val appContext = findAppContextField(classes, helper, format)
        val proxySubs =
            classes.values.filter { c -> c.name != dataProxy.name && isSubclass(c, dataProxy.name, classes) }
        val entryName = entry?.bean?.name
        val toolProxy =
            entryName?.let { name ->
                proxyMatching(proxySubs) { m ->
                    m.params == listOf(format.stringDescriptor) && m.ret == name
                }
            }
        val launcherProxy =
            entryName?.let { name ->
                proxyMatching(proxySubs) { m ->
                    // 17：查询/创建带 (String, String, int userId)；ColorOS 15：第三参为 boolean isCloned。
                    m.params.size == 3 &&
                        m.params.count { it == format.stringDescriptor } == 2 &&
                        (m.params.count { it == "I" } == 1 || m.params.count { it == "Z" } == 1) &&
                        m.ret == name
                }
            }
        val shortcutProxy =
            entryName?.let { name ->
                proxyMatching(proxySubs) { m ->
                    m.params == listOf(format.stringDescriptor, "Z") && m.ret == name
                }
            }
        return SidebarStructure(
            helper = helper,
            dataProxy = dataProxy,
            entry = entry,
            launcherProxy = launcherProxy,
            toolProxy = toolProxy,
            shortcutProxy = shortcutProxy,
            toolHelper = toolPair?.first,
            absTool = toolPair?.second,
            shortcutHelper = shortcutPair?.first,
            shortcut = shortcutPair?.second,
            appPlatformClass = appPlatform?.first,
            appPlatformLaunch = appPlatform?.second,
            appContextClass = appContext?.first,
            appContextField = appContext?.second,
        )
    }

    private fun proxyMatching(subclasses: List<SidebarDexClass>, predicate: (SidebarDexMethodInfo) -> Boolean): SidebarDexClass? =
        subclasses.filter { c ->
            val data = runCatching { c.data() }.getOrNull() ?: return@filter false
            data.methods.any { m ->
                !m.isStatic && !m.isAbstract && !isCtor(m.name) && m.codeOff > 0 && predicate(m)
            }
        }.singleOrNull()

    /** 助手类根：静态自身单例 + 实例集合字段 + init(Context)，且引用多个共享同一集合型父类的 Proxy 子类。 */
    fun findHelperAndDataProxy(classes: LinkedHashMap<String, SidebarDexClass>, format: SidebarAutoMapDexFormat): Pair<SidebarDexClass, SidebarDexClass>? {
        val resolved = ArrayList<Pair<SidebarDexClass, SidebarDexClass>>()
        for (candidate in classes.values) {
            val data = runCatching { candidate.data() }.getOrNull() ?: continue
            if (data.fields.none { it.isStatic && it.type == candidate.name }) continue
            if (data.fields.none { !it.isStatic && isCollectionType(it.type, format) }) continue
            if (data.methods.none { m ->
                    !m.isStatic && !m.isAbstract && !isCtor(m.name) && m.params.size == 1 &&
                        m.params[0] == format.contextDescriptor && m.ret == "V"
                }
            ) continue
            val refs = HashSet<String>()
            for (m in data.methods) {
                if (m.codeOff <= 0 || m.isAbstract) continue
                val body = runCatching { SidebarAutoMapCode.decodeBody(candidate, m, format) }.getOrNull() ?: continue
                body.fields.forEach { f -> refs.add(f.owner) }
                body.calls.forEach { call -> refs.add(call.owner) }
                body.news.forEach { type -> refs.add(type) }
            }
            val groups = HashMap<String, LinkedHashSet<String>>()
            for (ref in refs) {
                val rc = classes[ref] ?: continue
                val superName = rc.superName ?: continue
                if (superName == format.objectDescriptor || !classes.containsKey(superName)) continue
                groups.getOrPut(superName) { LinkedHashSet() }.add(ref)
            }
            val proxySupers =
                groups.filter { (superName, members) ->
                    members.size >= 2 &&
                        runCatching {
                            classes[superName]?.data()?.fields?.any { !it.isStatic && isCollectionType(it.type, format) } == true
                        }.getOrDefault(false)
                }
            if (proxySupers.size != 1) continue
            val superName = proxySupers.keys.first()
            val proxy = classes[superName] ?: continue
            resolved.add(candidate to proxy)
        }
        return resolved.distinctBy { it.first.name + "->" + it.second.name }.singleOrNull()
    }

    /** EntryBean：Parcelable 写方法 (Parcel,I)V 按固定字段类型序列读取 17 个实例字段的唯一类。 */
    fun findEntryStructure(classes: LinkedHashMap<String, SidebarDexClass>, format: SidebarAutoMapDexFormat): SidebarEntryStructure? {
        val found = ArrayList<SidebarEntryStructure>()
        for (candidate in classes.values) {
            val data = runCatching { candidate.data() }.getOrNull() ?: continue
            val hierarchy = HashSet<String>()
            var cur: SidebarDexClass? = candidate
            var guard = 0
            while (cur != null && guard++ < 64) {
                hierarchy.add(cur.name)
                cur = cur.superName?.let { classes[it] }
            }
            for (m in data.methods) {
                if (m.isStatic || m.isAbstract || isCtor(m.name)) continue
                if (m.params != listOf(DESC_PARCEL, "I") || m.ret != "V" || m.codeOff <= 0) continue
                val reads =
                    runCatching { SidebarAutoMapCode.decodeBody(candidate, m, format) }.getOrNull()?.fields?.filter { access ->
                        access.read && !access.isStatic && access.owner in hierarchy
                    } ?: continue
                val semantics = format.parcelSemanticsFor(reads.map { access -> access.type })
                if (semantics != null) {
                    val item = candidate.superName?.let { classes[it] }
                    found.add(SidebarEntryStructure(candidate, item, reads, semantics))
                }
            }
        }
        return found.distinctBy { it.bean.name }.singleOrNull()
    }

    /** 工具助手 + 工具基类：静态单例助手返回的 (String)→X，X 是多个工具类的公共父类且存在高频被覆盖的无参 void 方法。 */
    fun findToolHelperAndAbsTool(classes: LinkedHashMap<String, SidebarDexClass>, format: SidebarAutoMapDexFormat): Pair<SidebarDexClass, SidebarDexClass>? {
        val children = HashMap<String, MutableList<SidebarDexClass>>()
        for (c in classes.values) {
            val superName = c.superName ?: continue
            children.getOrPut(superName) { ArrayList() }.add(c)
        }
        val descendantCache = HashMap<String, List<SidebarDexClass>>()
        fun descendants(name: String): List<SidebarDexClass> =
            descendantCache.getOrPut(name) {
                val out = ArrayList<SidebarDexClass>()
                val seen = HashSet<String>()
                val queue = java.util.ArrayDeque<SidebarDexClass>()
                children[name]?.let { queue.addAll(it) }
                while (queue.isNotEmpty()) {
                    val next = queue.removeFirst()
                    if (seen.add(next.name)) {
                        out.add(next)
                        children[next.name]?.let { queue.addAll(it) }
                    }
                }
                out
            }
        val found = ArrayList<Pair<SidebarDexClass, SidebarDexClass>>()
        for (candidate in classes.values) {
            val data = runCatching { candidate.data() }.getOrNull() ?: continue
            if (data.fields.none { it.isStatic && it.type == candidate.name }) continue
            for (m in data.methods) {
                if (m.isStatic || m.isAbstract || isCtor(m.name)) continue
                if (m.params != listOf(format.stringDescriptor) || !m.ret.startsWith("L") || !m.ret.endsWith(";")) continue
                val abs = classes[m.ret] ?: continue
                val absData = runCatching { abs.data() }.getOrNull() ?: continue
                if (absData.fields.none { !it.isStatic && it.type == format.contextDescriptor }) continue
                val subs = descendants(abs.name)
                if (subs.size < 8) continue
                var best = 0
                for (declared in absData.methods) {
                    if (declared.isStatic || isCtor(declared.name) || declared.params.isNotEmpty() || declared.ret != "V") continue
                    var count = 0
                    for (sub in subs) {
                        val subData = runCatching { sub.data() }.getOrNull() ?: continue
                        if (subData.methods.any { over ->
                                !over.isStatic && !over.isAbstract && !isCtor(over.name) &&
                                    over.name == declared.name && over.params.isEmpty() && over.ret == "V" && over.codeOff > 0
                            }
                        ) count++
                    }
                    if (count > best) best = count
                }
                if (best >= 8) found.add(candidate to abs)
            }
        }
        return found.distinctBy { it.first.name + "->" + it.second.name }.singleOrNull()
    }

    /** 快捷方式助手 + 快捷方式模型：静态单例助手的 (String)→X，X 只有唯一的 byte[] 实例字段和 Intent 字段。 */
    fun findShortcutHelperAndShortcut(classes: LinkedHashMap<String, SidebarDexClass>, format: SidebarAutoMapDexFormat): Pair<SidebarDexClass, SidebarDexClass>? {
        val found = ArrayList<Pair<SidebarDexClass, SidebarDexClass>>()
        for (candidate in classes.values) {
            val data = runCatching { candidate.data() }.getOrNull() ?: continue
            if (data.fields.none { it.isStatic && it.type == candidate.name }) continue
            for (m in data.methods) {
                if (m.isStatic || m.isAbstract || isCtor(m.name)) continue
                if (m.params != listOf(format.stringDescriptor) || !m.ret.startsWith("L")) continue
                val shortcut = classes[m.ret] ?: continue
                val shortcutData = runCatching { shortcut.data() }.getOrNull() ?: continue
                val byteFields = shortcutData.fields.filter { !it.isStatic && it.type == "[B" }
                val intentFields = shortcutData.fields.filter { !it.isStatic && it.type == DESC_INTENT }
                if (byteFields.size == 1 && intentFields.isNotEmpty()) found.add(candidate to shortcut)
            }
        }
        return found.distinctBy { it.first.name + "->" + it.second.name }.singleOrNull()
    }

    /** 平台启动入口：静态 (Intent)V 且体内调用其它类的 Intent 参数方法（startActivity 等）。 */
    fun findAppPlatform(classes: LinkedHashMap<String, SidebarDexClass>, format: SidebarAutoMapDexFormat): Pair<String, String>? {
        val found = ArrayList<Pair<String, String>>()
        for (candidate in classes.values) {
            val data = runCatching { candidate.data() }.getOrNull() ?: continue
            for (m in data.methods) {
                if (!m.isStatic || m.isAbstract || isCtor(m.name) || m.codeOff <= 0) continue
                if (m.params != listOf(DESC_INTENT) || m.ret != "V") continue
                val body = runCatching { SidebarAutoMapCode.decodeBody(candidate, m, format) }.getOrNull() ?: continue
                if (body.calls.any { call -> call.owner != candidate.name && call.params.contains(DESC_INTENT) }) {
                    found.add(candidate.name to m.name)
                }
            }
        }
        return found.distinct().singleOrNull()
    }

    /** 助手类方法体引用的静态 Context 字段（唯一 owner+field）。 */
    private fun findAppContextField(
        classes: LinkedHashMap<String, SidebarDexClass>,
        helper: SidebarDexClass,
        format: SidebarAutoMapDexFormat,
    ): Pair<String, String>? {
        val data = runCatching { helper.data() }.getOrNull() ?: return null
        val refs = LinkedHashSet<String>()
        for (m in data.methods) {
            if (m.codeOff <= 0 || m.isAbstract) continue
            val body = runCatching { SidebarAutoMapCode.decodeBody(helper, m, format) }.getOrNull() ?: continue
            for (f in body.fields) {
                if (f.isStatic && f.type == format.contextDescriptor) refs.add(f.owner + "\u0000" + f.name)
            }
        }
        if (refs.size != 1) return null
        val parts = refs.first().split("\u0000", limit = 2)
        if (parts.size != 2) return null
        if (!classes.containsKey(parts[0])) return null
        return parts[0] to parts[1]
    }
}

internal class SidebarEntryStructure(
    val bean: SidebarDexClass,
    val item: SidebarDexClass?,
    val reads: List<SidebarDexFieldAccess>,
    val semantics: List<String>,
)

internal class SidebarStructure(
    val helper: SidebarDexClass,
    val dataProxy: SidebarDexClass,
    val entry: SidebarEntryStructure?,
    val launcherProxy: SidebarDexClass?,
    val toolProxy: SidebarDexClass?,
    val shortcutProxy: SidebarDexClass?,
    val toolHelper: SidebarDexClass?,
    val absTool: SidebarDexClass?,
    val shortcutHelper: SidebarDexClass?,
    val shortcut: SidebarDexClass?,
    val appPlatformClass: String?,
    val appPlatformLaunch: String?,
    val appContextClass: String?,
    val appContextField: String?,
)

/**
 * 绑定侧边栏 UI 服务之前的环境判定。
 *
 * 用户不在前台、侧边栏应用身份解析不出来、侧边栏总开关关闭时都不能绑定侧边栏 UI 服务。
 * 宿主读取以 lambda 传入并按需执行：判定在前一项结束时，其后的读取不发生，
 * 读取顺序与读取次数和调用方顺序读取时一致，常驻绑定的反复重试也不会多做包查询。
 */
internal object SidebarClientBindGate {
    /** Settings.Secure 中侧边栏总开关的开启值；其余取值（含读取失败时的 -1）都按关闭处理。 */
    const val TOGGLE_ON: Int = 1

    /** 侧边栏应用身份未解析出来时写入日志码的占位值。 */
    const val UNKNOWN_UID: Int = -1

    /** 更多面板握手的环境判定结果。 */
    sealed interface Handshake {
        /** 用户不在前台：显示环境已经变化，本次显示放弃，不回退内建自绘面板。 */
        object UserNotForeground : Handshake

        /** 侧边栏应用身份未解析出来或总开关关闭：按「已清理」结束本次尝试，允许回退内建自绘面板。 */
        data class Unavailable(val toggle: Int, val uid: Int?) : Handshake

        /** 可以继续绑定；[uid] 是侧边栏应用的 uid，也是可信回复的来源。 */
        data class Ready(val uid: Int) : Handshake
    }

    /**
     * 更多面板握手的环境判定。
     *
     * 侧边栏应用身份由调用方在判定之前读取并传值，不依赖用户是否在前台。
     * 总开关只在用户处于前台时读取：用户不在前台时本次显示直接放弃，读取总开关没有意义。
     */
    fun handshake(uid: Int?, userForeground: Boolean, toggle: () -> Int): Handshake {
        if (!userForeground) return Handshake.UserNotForeground
        val state = toggle()
        if (uid == null || state != TOGGLE_ON) return Handshake.Unavailable(toggle = state, uid = uid)
        return Handshake.Ready(uid)
    }

    /**
     * 常驻绑定的环境判定；不能绑定时返回 null。
     *
     * 读取顺序是用户是否在前台、侧边栏应用身份、总开关，前一项不满足时后一项不读取：
     * 常驻绑定会按间隔反复重试，每次都解析包信息或读取设置会产生无意义的开销。
     */
    fun keepAlive(userForeground: Boolean, uid: () -> Int?, toggle: () -> Int): Int? {
        if (!userForeground) return null
        val resolved = uid() ?: return null
        if (toggle() != TOGGLE_ON) return null
        return resolved
    }

    /**
     * 「总开关关闭或身份未解析出来」的日志码。
     *
     * 回退内建自绘面板是静默发生的，日志码必须同时带上总开关取值与 uid，
     * 否则无法区分侧边栏应用不可用与侧边栏被关闭。
     */
    fun unavailableCode(toggle: Int, uid: Int?): String =
        "SIDEBAR_PREP_SKIP_TOGGLE" + toggle + "_UID" + (uid ?: UNKNOWN_UID)
}

/**
 * 原生更多面板可用性确认所用的指纹。
 *
 * 指纹是持久化确认值的一部分：侧边栏应用更新或系统 OTA 后指纹变化，旧的确认自动作废。
 * 各段的顺序、分隔符与缺省写法因此属于持久化格式，调整后已确认的设备会重新进入探测阶段。
 */
internal object SidebarClientNativeStamp {
    /** 包信息取不到时，版本号的写入值。 */
    const val UNKNOWN_VERSION_CODE: Long = -1L

    /** 包信息取不到时，更新时间的写入值。 */
    const val UNKNOWN_UPDATE_TIME: Long = -1L

    /**
     * 组成指纹：系统 API 版本、系统构建标识、侧边栏应用版本号、侧边栏应用更新时间，以「|」分隔。
     *
     * @param versionCode 侧边栏应用的版本号；包信息取不到时传 null。
     * @param lastUpdateTime 侧边栏应用的更新时间（毫秒）；包信息取不到时传 null。
     */
    fun compose(sdkInt: Int, display: String, versionCode: Long?, lastUpdateTime: Long?): String =
        sdkInt.toString() + "|" + display + "|" + (versionCode ?: UNKNOWN_VERSION_CODE) +
            "|" + (lastUpdateTime ?: UNKNOWN_UPDATE_TIME)
}

/**
 * 侧边栏回复消息的处理规则。
 *
 * 回复分两类：
 * - 退场开始、隐藏背景、已提交面板的清理与中止直接触发回调或收尾，不经过会话；
 * - 就绪、已显示、已提交、清理、中止交给会话折算成 Effect。
 *
 * 两类都只处理请求 id 与当前尝试一致的消息：不一致的消息既不触发回调，也不改变会话。
 */
internal object SidebarClientReplyRules {
    /** 回复的种类；交易码到种类的对应由调用方按消息协议换算。 */
    enum class Kind {
        Ready,
        Shown,
        Committed,
        Cleaned,
        Aborted,
        ExitStarted,
        HideBackdrop,

        /** 其余交易码（含背景已隐藏）：不改变会话，也不触发回调。 */
        Other,
    }

    /** 回复的处理方式。 */
    enum class Route {
        /** 交给会话折算成 Effect。 */
        Fold,

        /** 面板开始退场：通知一次退场开始。 */
        ExitStarted,

        /** 面板要求隐藏背景；只有面板已提交后才会出现，未提交时仍交给会话折算。 */
        HideBackdrop,

        /** 已提交的面板已被清理或中止：直接按放弃收尾。 */
        CloseAbandoned,
    }

    /**
     * 回复的处理方式。
     *
     * @param ownsRequest 回复的请求 id 与当前尝试一致。
     * @param committed 面板已交给侧边栏进程显示。
     */
    fun route(kind: Kind, ownsRequest: Boolean, committed: Boolean): Route =
        when (kind) {
            Kind.ExitStarted -> if (ownsRequest) Route.ExitStarted else Route.Fold
            Kind.HideBackdrop -> if (ownsRequest && committed) Route.HideBackdrop else Route.Fold
            Kind.Cleaned, Kind.Aborted ->
                if (ownsRequest && committed) Route.CloseAbandoned else Route.Fold
            else -> Route.Fold
        }
}

/**
 * 更多面板主通道失败后的重试安排。
 *
 * 重试沿用同一次触发的总时限：截止时刻取「本次准备时限」与「总时限」中较早的一个，
 * 一次触发的总等待因此不超过首次尝试的准备时限。
 */
internal object SidebarClientRetryRules {
    /** 一次重试的参数。 */
    data class Retry(
        /** 重试序号，首次重试为 1。 */
        val attempt: Int,
        /** 本次重试的准备截止时刻（uptime 毫秒）。 */
        val deadline: Long,
        /** 发起本次重试之前的等待时长（毫秒）；为 0 表示立即发起。 */
        val delayMs: Long,
    )

    /**
     * 下一次重试的安排；重试次数或总时限耗尽时返回 null，由调用方决定回退内建自绘面板还是放弃本次显示。
     *
     * @param retries 已经失败的重试次数，首次尝试为 0。
     * @param prepareTimeoutMs 单次尝试的准备时限（毫秒）。
     * @param policy 重试策略；原生更多面板已确认可用与从未成功显示时使用不同的次数上限。
     */
    fun next(
        retries: Int,
        now: Long,
        overallDeadline: Long,
        prepareTimeoutMs: Long,
        policy: MorePanelRetryPolicy,
    ): Retry? {
        if (!policy.canRetry(retries, now, overallDeadline)) return null
        val attempt = retries + 1
        return Retry(
            attempt = attempt,
            deadline = minOf(now + prepareTimeoutMs, overallDeadline),
            delayMs = policy.retryDelayMs(attempt),
        )
    }

    /** 重试的诊断日志码。 */
    fun retryCode(retry: Retry): String =
        "SIDEBAR_FALLBACK_RETRY_" + retry.attempt + "_" + retry.delayMs + "ms"
}

/** 目录代理的类别，对应结构解析出的三个代理类描述符。 */
internal enum class SidebarToolProxyKind { LAUNCHER, TOOL, SHORTCUT }

/**
 * 侧边栏目录读取中的纯判断：目录代理的归类、非启动器代理预加载方法名的取舍、目录条目对象的识别。
 *
 * 输入都是 SidebarAutoMap 结构解析给出的类描述符与方法名；这里只做比对，不做反射。
 */
internal object SidebarToolCatalogRules {
    /** 类名换成 JVM 描述符（foo.Bar → Lfoo/Bar;），与结构解析给出的代理类描述符同一写法。 */
    fun descriptorOf(className: String): String = "L" + className.replace('.', '/') + ";"

    /**
     * 代理是否属于目录的三类代理（启动器、工具、快捷方式）。
     *
     * 其余代理（如用户布局代理）会重复携带工具 / 应用条目，混入后目录出现同别名的重复项，因此不读取。
     */
    fun isCatalogProxy(
        className: String,
        launcherDescriptor: String?,
        toolDescriptor: String?,
        shortcutDescriptor: String?,
    ): Boolean {
        val descriptor = descriptorOf(className)
        return descriptor == launcherDescriptor || descriptor == toolDescriptor ||
            descriptor == shortcutDescriptor
    }

    /**
     * 代理的类别；不属于三类目录代理时返回 null。
     * 多个描述符相同时按启动器、工具、快捷方式的顺序取先命中者，与按类别分支处理的顺序一致。
     */
    fun proxyKindOf(
        className: String,
        launcherDescriptor: String?,
        toolDescriptor: String?,
        shortcutDescriptor: String?,
    ): SidebarToolProxyKind? {
        val descriptor = descriptorOf(className)
        return when {
            descriptor == launcherDescriptor -> SidebarToolProxyKind.LAUNCHER
            descriptor == toolDescriptor -> SidebarToolProxyKind.TOOL
            descriptor == shortcutDescriptor -> SidebarToolProxyKind.SHORTCUT
            else -> null
        }
    }

    /**
     * 非启动器代理的预加载方法名。
     *
     * preload 与 clearLike（名称为清空、销毁一类的破坏性方法）重名时返回 null：调用这类方法会清掉代理里的数据。
     * preload 本身为空时同样返回 null，不按名字猜测。
     */
    fun preloadNameOf(preload: String?, clearLike: Collection<String>): String? =
        preload?.takeIf { it !in clearLike }

    /**
     * 对象是否为目录条目：对象所在类与结构解析出的 EntryBean 类同名。
     * 没有解析出 EntryBean 类时一律不是，不按字段或继承关系猜测。
     */
    fun isEntryBean(className: String, entryBeanDescriptor: String?): Boolean =
        PanelAutoMapRules.classNameOf(entryBeanDescriptor) == className
}

/** 目录条目的整理结果：类别、固定项与展示字段；取图标所需的别名、包名、用户 id 与资源 id 一并给出。 */
internal data class SidebarToolEntry(
    val pinned: PinnedTarget.Sidebar,
    val kind: PinnedTarget.Kind,
    val alias: String,
    val packageName: String,
    val entryUserId: Int,
    val iconRes: Int,
    val title: String,
    val pkg: String,
)

/**
 * 侧边栏目录条目（EntryBean）的识别规则与数据整理。
 *
 * 字段名来自 SidebarAutoMap 的结构解析结果；字段值经 lambda 按需读取，前一项缺失或条目被排除时其后的字段不再读取。
 */
internal object SidebarToolEntryRules {
    /** type 为 2 的条目里，category 等于此值的归为应用入口；分身的判定不使用这个值。 */
    const val LAUNCHER_SHORTCUT_CATEGORY = 11

    /** 标题的长度上限，超出部分截断。 */
    const val MAX_TITLE_CHARS = 160

    /** 包名的长度上限，超出部分截断。 */
    const val MAX_PACKAGE_CHARS = 256

    /**
     * 条目类别判定，与原生侧边栏一致。
     *
     * - type 为 0 且不是分身：工具。
     * - type 为 1 且不是分身：快捷方式。
     * - type 为 2 且不是分身，category 为应用入口类别：应用入口。
     * - type 为 2 的分身，category 不是应用入口类别，用户 id 有效且不等于目录所属用户：分身应用。
     *
     * 其余组合返回 null，条目不进目录。
     */
    fun kindOf(
        type: Int,
        category: Int,
        cloned: Boolean,
        entryUserId: Int,
        ownerUserId: Int,
    ): PinnedTarget.Kind? =
        when {
            type == 0 && !cloned -> PinnedTarget.Kind.Tool
            type == 1 && !cloned -> PinnedTarget.Kind.Shortcut
            type == 2 && !cloned && category == LAUNCHER_SHORTCUT_CATEGORY -> PinnedTarget.Kind.AppEntry
            type == 2 && cloned && category != LAUNCHER_SHORTCUT_CATEGORY &&
                SidebarToolUserIds.isCloneUserId(entryUserId) && entryUserId != ownerUserId ->
                PinnedTarget.Kind.CloneApp

            else -> null
        }

    /**
     * 按固定顺序读取一条 EntryBean 并整理为目录条目；返回 null 表示该条不进目录。
     *
     * 必填字段（type / category / isHidden / alias / pkg / label / iconRes）缺任一项即放弃该条。
     * 字段名全部来自结构解析，不按写死的字段名或 getter 分支补读：宿主升级后写死的名字会读到别的成员。
     * mutiUserId 与 isCloned 至少要有其一：17 的 EntryBean 以 mutiUserId != 0 表示分身；ColorOS 15 没有
     * mutiUserId 字段，退回读取 isCloned 布尔。
     *
     * 分身条目的固定项按应用侧约定生成：别名 = 包名#用户id，userId = 条目自己的用户 id。这样与气泡通知的
     * 分身目录产出同一个固定项，不会重复；按目录所属用户生成则会在所属用户为 0 时误启动主用户。
     *
     * @param entryFields 语义名 → 实际字段名。
     * @param ownerUserId 读取目录的进程所属用户；非分身条目的固定项使用它。
     * @param read 按实际字段名读值，只在轮到该字段时调用。
     */
    fun decode(
        entryFields: Map<String, String>,
        ownerUserId: Int,
        read: (field: String) -> Any?,
    ): SidebarToolEntry? {
        val typeField = entryFields["type"] ?: return null
        val categoryField = entryFields["category"] ?: return null
        // 17 的 EntryBean 记录分身用户 id；ColorOS 15（15.5.7）只有一个 isCloned 布尔。
        val userIdField = entryFields["mutiUserId"]
        val clonedField = entryFields["isCloned"]
        if (userIdField == null && clonedField == null) return null
        val hiddenField = entryFields["isHidden"] ?: return null
        val aliasField = entryFields["alias"] ?: return null
        val pkgField = entryFields["pkg"] ?: return null
        val labelField = entryFields["label"] ?: return null
        val iconField = entryFields["iconRes"] ?: return null
        val nativeType = read(typeField) as? Int ?: return null
        val category = read(categoryField) as? Int ?: return null
        val entryUserId = (userIdField?.let { read(it) } as? Int) ?: 0
        val cloned =
            if (userIdField != null) {
                entryUserId != 0
            } else {
                (clonedField?.let { read(it) } as? Boolean) == true
            }
        val hidden = (read(hiddenField) as? Boolean) == true
        if (hidden) return null
        val kind = kindOf(nativeType, category, cloned, entryUserId, ownerUserId) ?: return null
        val aliasRaw = read(aliasField) as? String
        val alias = aliasRaw?.takeIf { it.isNotBlank() } ?: return null
        val packageName = (read(pkgField) as? String).orEmpty()
        val label = (read(labelField) as? String)?.takeIf { it.isNotBlank() } ?: alias
        val pinned =
            if (kind == PinnedTarget.Kind.CloneApp) {
                PinnedTarget.Sidebar(kind, packageName + "#" + entryUserId, entryUserId)
            } else {
                PinnedTarget.Sidebar(kind, alias, ownerUserId)
            }
        val iconRes = (read(iconField) as? Int) ?: 0
        return SidebarToolEntry(
            pinned = pinned,
            kind = kind,
            alias = alias,
            packageName = packageName,
            entryUserId = entryUserId,
            iconRes = iconRes,
            title = label.take(MAX_TITLE_CHARS),
            pkg = packageName.take(MAX_PACKAGE_CHARS),
        )
    }
}

/**
 * 快捷方式图标解码前的纯判断：图标字节是否可解码、解码的采样比例。
 */
internal object SidebarToolIconRules {
    /** 图标字节数的上限；为空或超过上限的字节不解码。 */
    const val MAX_ICON_BYTES = 1_048_576

    /** 字节数在 1 到 [MAX_ICON_BYTES] 之间（含两端）才解码。 */
    fun isDecodableSize(byteCount: Int): Boolean = byteCount in 1..MAX_ICON_BYTES

    /**
     * 解码采样比例：长边超过 [maxEdge] 时按 2 的幂逐级缩小，直到缩小后的长边不超过 [maxEdge]。
     * 取 2 的幂与 BitmapFactory.inSampleSize 的语义一致。
     */
    fun sampleSize(width: Int, height: Int, maxEdge: Int): Int {
        var inSampleSize = 1
        while (maxOf(width, height) / inSampleSize > maxEdge) inSampleSize *= 2
        return inSampleSize
    }
}

/**
 * 工具处理失败后冷启动兜底的纯判断：把工具声明的目标包整理成候选，并按顺序决定尝试哪一个。
 *
 * 安装查询与启动调用经 lambda 传入，只在轮到该候选包时才执行。
 */
internal object SidebarToolLaunchRules {
    /** 工具实例上声明目标包的候选方法名；不同 ROM 可能混淆，按名字逐个尝试。 */
    val PACKAGE_GETTER_NAMES: List<String> = listOf("getValidPkg", "getPkgs")

    /**
     * 把工具方法的返回值并入候选集：只认非空白的字符串，以及字符串数组里的非空白字符串元素，其余类型忽略。
     * 候选集保持首次出现的顺序，冷启动按这个顺序尝试。
     */
    fun addDeclaredPackages(candidates: MutableSet<String>, value: Any?) {
        when (value) {
            is String -> if (value.isNotBlank()) candidates.add(value)
            is Array<*> -> value.filterIsInstance<String>().forEach {
                if (it.isNotBlank()) candidates.add(it)
            }
        }
    }

    /**
     * 依次尝试候选包，返回第一个冷启动成功的包；没有成功的包时返回 null。
     *
     * 侧边栏自身与模块自身不作为冷启动目标，与 ToolLaunchPolicy 对启动目标的排除一致。
     * 未安装的包不发起启动；[isInstalled] 与 [launch] 只在轮到该包且未被排除时调用。
     */
    fun coldStart(
        candidates: Collection<String>,
        isInstalled: (String) -> Boolean,
        launch: (String) -> Boolean,
    ): String? {
        for (pkg in candidates) {
            if (pkg == KnownPackages.SIDEBAR || pkg == KnownPackages.MODULE) continue
            if (!isInstalled(pkg)) continue
            if (launch(pkg)) return pkg
        }
        return null
    }
}

/**
 * 侧边栏目录涉及的用户编号换算：进程 uid 与用户 id 互转、分身用户 id 的有效范围。
 *
 * 换算只做整数运算，不依赖 android.*；UserHandle 一类的系统类由调用方按换算结果使用。
 */
internal object SidebarToolUserIds {
    /** 每个用户占用的 uid 段长度，uid 除以它得到用户 id。 */
    const val USER_OFFSET = 100_000

    /** 分身用户 id 的上限（含）；0 是主用户，不在分身范围内。 */
    const val MAX_USER_ID = 21_474

    /** 读取目录的进程所属用户：进程 uid 除以每个用户的 uid 段长度。 */
    fun userIdOfUid(uid: Int): Int = uid / USER_OFFSET

    /** 用户 id 所在 uid 段的起点；UserHandle.getUserHandleForUid 以它定位用户。 */
    fun uidOfUserId(userId: Int): Int = userId * USER_OFFSET

    /** 用户 id 能否作为分身目标：落在 1 到 [MAX_USER_ID] 之间（含两端）。 */
    fun isCloneUserId(userId: Int): Boolean = userId in 1..MAX_USER_ID
}
