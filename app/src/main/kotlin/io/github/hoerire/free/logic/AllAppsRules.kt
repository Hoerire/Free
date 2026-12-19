package io.github.hoerire.free.logic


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
