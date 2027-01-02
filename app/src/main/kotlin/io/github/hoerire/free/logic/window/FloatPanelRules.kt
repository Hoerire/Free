package io.github.hoerire.free.logic.window

import io.github.hoerire.free.config.KnownPackages
import io.github.hoerire.free.logic.radial.FreeformZoomState
import kotlin.math.roundToInt

/**
 * 浮标收纳的一张候选卡片：注入侧从贴边浮标列表、贴边保活记录与任务表读出的原始信息。
 *
 * 纯数据类，不引用任何宿主类型；图标、快照与帧源等展示资源由面板层另行持有。
 * 字段按来源装配，后续接入新的来源信息时在末尾追加带默认值的字段即可。
 *
 * 主应用与分身靠 [userId] 区分：同一个包在不同用户下是两份独立的应用实例，
 * 实例身份见 [instanceKey]；同一任务的去重身份见 [taskKey]。
 *
 * @property taskId 宿主任务号；不大于 0 视为无效。
 * @property packageName 包名；空白或含空白字符视为无效。
 * @property userId 应用用户号（主用户为 0，分身/多用户为其它非负值）；负值视为无效。
 * @property appName 应用名；读不到时为 null，由面板层回退显示包名。
 * @property zoomState 任务此刻的形态，取值见 [FreeformZoomState]（0 全屏、1 普通小窗、2 迷你窗、8 贴边悬挂）。
 * @property inFloatList 是否在系统贴边浮标列表（FloatHandleController.getFloatHandleInfoList）。
 * @property keptAlive 是否被后台挂机接管（FloatKeepAliveState.floatingKeptRecords）。
 * @property enteredAt 添加到后台管理面板的时间戳（毫秒，由 [FloatPanelAddOrderTracker] 登记）；
 *   面板按它倒序排列（最新添加在最上），只用于排序，未知时为 0。
 * @property order 在来源列表中的序号，越小越靠前；未知时为 [Int.MAX_VALUE]。
 * @property liveAllowed 本卡片是否允许实时画面（由调用方按实时能力、任务状态、安全内容等判定）。
 * @property pinned 是否固定在面板最前；固定只影响显示位置，不改变实时额度归属。
 * @property pinnedAt 固定时刻（毫秒）；固定卡片之间按它升序排列。
 */
internal data class FloatPanelCard(
    val taskId: Int,
    val packageName: String,
    val userId: Int = 0,
    val appName: String? = null,
    val zoomState: Int = FreeformZoomState.READY,
    val inFloatList: Boolean = false,
    val keptAlive: Boolean = false,
    val enteredAt: Long = 0L,
    val order: Int = Int.MAX_VALUE,
    val liveAllowed: Boolean = true,
    val pinned: Boolean = false,
    val pinnedAt: Long = 0L,
) {
    /** 应用实例身份（包名 + 用户号）：主应用与分身不同，用于固定等运行态与稳定的 UI 标识。 */
    val instanceKey: String get() = "$packageName#$userId"

    /** 任务身份（包名 + 用户号 + 任务号）：面板内每张卡片的唯一键，去重后不会重复。 */
    val taskKey: String get() = "$packageName#$userId#$taskId"
}

/**
 * 浮标收纳的卡片规则：筛选、去重、排序、总上限与实时/静态配额。
 *
 * 纯逻辑，不读设置也不读宿主：候选卡片由注入侧从贴边浮标列表、贴边保活记录与任务表读出后传入，
 * 设置侧的生效值（贴边数量 floatHandleMaxCountEffective 与实时能力）由调用方按快照与门禁算好后
 * 传入本层。阈值统一在这里收口，可直接在 JVM 单测中验证。
 *
 * 去重只合并同一任务（taskId + userId）的多条来源记录；同一应用同一用户的不同任务各自保留一张卡片，
 * 卡片点击仍按各自的任务号处理。主应用与分身因 userId 不同不会互相合并。
 */
internal object FloatPanelRules {

    /** 总卡片上限的允许区间与默认值，与贴边数量设置（floatHandleMaxCount，2–12，默认 2）保持一致。 */
    const val MIN_TOTAL_CARDS = 2
    const val MAX_TOTAL_CARDS = 12
    const val DEFAULT_TOTAL_CARDS = 2

    /** 桌面 launcher 包（沿用 [KnownPackages] 的既有口径，不额外硬编码包名）。 */
    val LAUNCHER_PACKAGES: Set<String> =
        KnownPackages.LAUNCHERS_COLOROS3 + KnownPackages.LAUNCHERS_OHOME

    /**
     * 默认排除的系统包：system_server 侧伪包名、android 与 SystemUI。
     *
     * 这些包不会成为面板卡片；模块自身允许作为普通应用卡片显示（用户要求 Free 自身也可收成贴边浮标），
     * 但其关闭/清除仍由 [CLOSE_PROTECTED_PACKAGES] 保护，不会被面板结束任务。
     */
    val SYSTEM_EXCLUDED_PACKAGES: Set<String> =
        setOf(
            KnownPackages.ANDROID,
            KnownPackages.SYSTEM,
            KnownPackages.SYSTEM_SERVER,
            KnownPackages.SYSTEM_UI,
        )

    /** 默认排除集合：桌面 launcher 包 + 系统包。 */
    val DEFAULT_EXCLUDED_PACKAGES: Set<String> =
        LAUNCHER_PACKAGES + SYSTEM_EXCLUDED_PACKAGES

    /** 关闭/清除动作的保护包：系统包与模块自身永不结束任务（模块自身仍可显示与点开恢复）。 */
    val CLOSE_PROTECTED_PACKAGES: Set<String> =
        SYSTEM_EXCLUDED_PACKAGES + KnownPackages.MODULE

    /** 卡片排序策略；两种策略都给出时间戳与来源序号时的先后不同。 */
    enum class SortOrder {
        /**
         * 默认：最近进入贴边/后台运行的在前（enteredAt 降序）；
         * 时间相同或未提供（均为 0）时按来源序号（order 升序）。
         */
        RecentFirst,

        /**
         * 贴边列表顺序：来源序号小的在前（order 升序）；
         * 序号相同或未提供时按进入时间较新在前（enteredAt 降序）。
         */
        ListOrder,
    }

    /**
     * 一次卡片规划的结果。
     *
     * [cards] 是最终显示顺序：固定卡片（pinnedAt 升序）→ 实时卡片 → 静态卡片，组内按 [SortOrder] 排序。
     * [liveCards] 与 [staticCards] 按类型分组，组内顺序与 [cards] 一致；固定卡片同时保留在所属类型列表里。
     * 没有固定卡片时 [cards] 等于 liveCards + staticCards。
     *
     * @property cards 最终显示顺序的全部卡片。
     * @property liveCards 实时卡片（按显示顺序）；实时能力不可用时为空。
     * @property staticCards 静态卡片（按显示顺序）。
     * @property liveSupported 本次规划时实时能力是否可用（供合并会话卡片沿用同一判断）。
     * @property maxTotal 生效的总卡片上限（收口到 2..12 后）。
     * @property truncatedCount 因总上限被截掉的卡片数（去重后仍超出上限的部分，按排序靠后的截掉）。
     */
    data class Plan(
        val cards: List<FloatPanelCard>,
        val liveCards: List<FloatPanelCard>,
        val staticCards: List<FloatPanelCard>,
        val liveSupported: Boolean,
        val maxTotal: Int,
        val truncatedCount: Int,
    ) {
        /** 是否没有任何可显示的卡片。 */
        val isEmpty: Boolean get() = cards.isEmpty()
    }

    /**
     * 规划面板卡片：筛选 → 去重 → 排序截断 → 分配实时/静态。
     *
     * 1. 过滤无效卡片：taskId 不大于 0、包名空白或含空白字符、userId 为负；
     *    桌面 launcher 包与系统包按 [excludedPackages]（默认 [DEFAULT_EXCLUDED_PACKAGES]）排除，
     *    [extraExcludedPackages] 另外叠加（例如模块前台黑名单）；模块自身可正常显示为卡片。
     * 2. 同一任务按 (taskId, userId) 去重，重复记录合并成一张卡（见 [mergeDuplicate]）；
     *    同一包的主应用与分身因 userId 不同各自保留。
     * 3. 按 [sortOrder] 排序并截断到 [maxTotal]（收口到 2..12）；截断在固定分组之前进行，保留排序靠前的卡片。
     * 4. 实时分配不再有张数限制，也不因任务是否屏内可见而排除：实时能力可用（后台管理开启、
     *    后台挂机开启且后端支持镜像/抓帧）时，所有保留且 [FloatPanelCard.liveAllowed] 为 true 的卡片
     *    （含屏内/前台/自由浮窗任务）都进入 [liveCards]（最多到面板总卡片上限），其余进入 [staticCards]；
     *    能力不可用（含未开启后台挂机）时全部静态，仅显示静态快照。固定标记不影响实时分配，只影响最终显示顺序。
     *
     * @param candidates 候选卡片；可来自多个来源，允许重复与无效项。
     * @param maxTotal 总卡片上限（通常传 floatHandleMaxCountEffective），越界收口到 2..12。
     * @param liveSupported 实时画面能力是否可用（后台管理开启、后台挂机开启且后端支持镜像/抓帧）；false 时全部静态。
     * @param excludedPackages 排除集合，默认 [DEFAULT_EXCLUDED_PACKAGES]（桌面与系统包）。
     * @param extraExcludedPackages 额外排除集合，与 [excludedPackages] 一并生效。
     * @param sortOrder 排序策略，默认 [SortOrder.RecentFirst]。
     */
    fun plan(
        candidates: List<FloatPanelCard>,
        maxTotal: Int = DEFAULT_TOTAL_CARDS,
        liveSupported: Boolean = true,
        excludedPackages: Set<String> = DEFAULT_EXCLUDED_PACKAGES,
        extraExcludedPackages: Set<String> = emptySet(),
        sortOrder: SortOrder = SortOrder.RecentFirst,
    ): Plan {
        val effectiveMax = maxTotal.coerceIn(MIN_TOTAL_CARDS, MAX_TOTAL_CARDS)
        val valid = candidates.filter { isValidCard(it, excludedPackages, extraExcludedPackages) }
        val merged = deduplicate(valid)
        val ordered = merged.sortedWith(comparator(sortOrder))
        val kept = ordered.take(effectiveMax)
        val truncated = ordered.size - kept.size
        val liveKeys: Set<TaskIdentity> =
            if (!liveSupported) {
                emptySet()
            } else {
                kept.asSequence().filter { it.liveAllowed }.map { it.identity() }.toSet()
            }
        val pinned = kept.filter { it.pinned }.sortedWith(pinnedComparator(sortOrder))
        val unpinnedLive = kept.filter { !it.pinned && it.identity() in liveKeys }
        val unpinnedStatic = kept.filter { !it.pinned && it.identity() !in liveKeys }
        val display = pinned + unpinnedLive + unpinnedStatic
        val liveCards = display.filter { it.identity() in liveKeys }
        val staticCards = display.filter { it.identity() !in liveKeys }
        return Plan(
            cards = display,
            liveCards = liveCards,
            staticCards = staticCards,
            liveSupported = liveSupported,
            maxTotal = effectiveMax,
            truncatedCount = truncated,
        )
    }

    /** 包名是否属于排除集合（桌面与系统包；模块自身不再无条件排除）。 */
    fun isExcludedPackage(
        packageName: String,
        excludedPackages: Set<String> = DEFAULT_EXCLUDED_PACKAGES,
        extraExcludedPackages: Set<String> = emptySet(),
    ): Boolean =
        packageName in excludedPackages ||
            packageName in extraExcludedPackages

    /** 单张候选卡片是否有效且未被排除。 */
    fun isValidCard(
        card: FloatPanelCard,
        excludedPackages: Set<String> = DEFAULT_EXCLUDED_PACKAGES,
        extraExcludedPackages: Set<String> = emptySet(),
    ): Boolean =
        card.taskId > 0 &&
            card.packageName.isNotBlank() &&
            card.packageName.none { it.isWhitespace() } &&
            card.userId >= 0 &&
            !isExcludedPackage(card.packageName, excludedPackages, extraExcludedPackages)

    /**
     * 按 [sortOrder] 比较两张卡片；并列时依次按 taskId、userId、包名升序，保证排序结果确定。
     */
    fun comparator(sortOrder: SortOrder = SortOrder.RecentFirst): Comparator<FloatPanelCard> =
        Comparator { a, b -> compareBase(a, b, sortOrder) }

    private data class TaskIdentity(val taskId: Int, val userId: Int)

    private fun FloatPanelCard.identity(): TaskIdentity = TaskIdentity(taskId, userId)

    private fun deduplicate(cards: List<FloatPanelCard>): List<FloatPanelCard> {
        val merged = LinkedHashMap<TaskIdentity, FloatPanelCard>()
        for (card in cards) {
            val key = card.identity()
            val existing = merged[key]
            merged[key] = if (existing == null) card else mergeDuplicate(existing, card)
        }
        return merged.values.toList()
    }

    /**
     * 合并同一任务的两条来源记录。
     *
     * 主记录按「在贴边列表优先 → 有应用名优先 → 进入时间较新优先 → 来源序号靠前优先 → 先出现优先」选出；
     * inFloatList、keptAlive、pinned 取任一为 true，appName 取非空者，enteredAt 取较大值，order 取较小值，
     * 其余字段（包名、形态、liveAllowed 等）取主记录。除完全并列外，合并结果与输入顺序无关。
     */
    private fun mergeDuplicate(first: FloatPanelCard, second: FloatPanelCard): FloatPanelCard {
        val primary = if (preferPrimary(second, first)) second else first
        val other = if (primary === second) first else second
        return primary.copy(
            appName = primary.appName ?: other.appName,
            inFloatList = primary.inFloatList || other.inFloatList,
            keptAlive = primary.keptAlive || other.keptAlive,
            enteredAt = maxOf(primary.enteredAt, other.enteredAt),
            order = minOf(primary.order, other.order),
            pinned = primary.pinned || other.pinned,
            pinnedAt =
                when {
                    primary.pinned -> primary.pinnedAt
                    other.pinned -> other.pinnedAt
                    else -> primary.pinnedAt
                },
        )
    }

    /** [candidate] 是否比 [current] 更适合作为同一任务合并后的主记录。 */
    private fun preferPrimary(candidate: FloatPanelCard, current: FloatPanelCard): Boolean {
        if (candidate.inFloatList != current.inFloatList) return candidate.inFloatList
        if (!candidate.appName.isNullOrBlank() != !current.appName.isNullOrBlank()) {
            return !candidate.appName.isNullOrBlank()
        }
        if (candidate.enteredAt != current.enteredAt) return candidate.enteredAt > current.enteredAt
        if (candidate.order != current.order) return candidate.order < current.order
        return false
    }

    private fun compareBase(a: FloatPanelCard, b: FloatPanelCard, sortOrder: SortOrder): Int {
        val primary =
            when (sortOrder) {
                SortOrder.RecentFirst -> b.enteredAt.compareTo(a.enteredAt)
                SortOrder.ListOrder -> a.order.compareTo(b.order)
            }
        if (primary != 0) return primary
        val secondary =
            when (sortOrder) {
                SortOrder.RecentFirst -> a.order.compareTo(b.order)
                SortOrder.ListOrder -> b.enteredAt.compareTo(a.enteredAt)
            }
        if (secondary != 0) return secondary
        if (a.taskId != b.taskId) return a.taskId.compareTo(b.taskId)
        if (a.userId != b.userId) return a.userId.compareTo(b.userId)
        return a.packageName.compareTo(b.packageName)
    }

    /** 固定卡片之间的顺序：pinnedAt 升序，再按 [sortOrder]。 */
    private fun pinnedComparator(sortOrder: SortOrder): Comparator<FloatPanelCard> =
        Comparator { a, b ->
            val byPinnedAt = a.pinnedAt.compareTo(b.pinnedAt)
            if (byPinnedAt != 0) byPinnedAt else compareBase(a, b, sortOrder)
        }
}

/**
 * 后台管理面板卡片的添加顺序登记（纯逻辑，不依赖 Android）。
 *
 * 面板按 [FloatPanelRules.SortOrder.RecentFirst]（`enteredAt` 降序）排列卡片，本类为每个任务记录
 * 「添加到面板」的时间：
 * - 新任务的时间戳严格大于此前所有记录，因此最新添加的卡片排在最上面；
 * - 同一批首次出现的卡片按候选顺序从后往前分配递增时间，保持候选原有先后（靠前的仍在上面）；
 * - 同一毫秒内的多次添加以 +1 递增序号兜底，避免并列，排序结果稳定确定；
 * - 已登记任务保持原时间，刷新/预览/状态变化不会改变既有卡片的相对顺序；
 * - 任务关闭/清除/摘浮标后移除记录，再次添加按新时间排到最上面。
 */
internal class FloatPanelAddOrderTracker(private val clock: () -> Long) {
    private data class Entry(val instanceKey: String, val addedAt: Long)

    private val entries = HashMap<Int, Entry>()
    private var lastAddedAt = Long.MIN_VALUE

    /** 当前已登记的任务数（测试/诊断）。 */
    val trackedCount: Int get() = entries.size

    /**
     * 登记一次明确的新增事件（如贴边浮标新增回调），返回该任务新的添加时间。
     * 已有任务再次添加时覆盖为最新时间，从而排到最上面；时间严格大于此前所有记录。
     */
    fun markAdded(taskId: Int, instanceKey: String, atMs: Long = clock()): Long {
        val addedAt = maxOf(atMs, nextFloor())
        entries[taskId] = Entry(instanceKey, addedAt)
        lastAddedAt = addedAt
        return addedAt
    }

    /**
     * 为本次候选补齐添加时间并返回 taskId → 添加时间。
     * 已登记且应用实例身份一致的任务保持原时间；首次出现（或任务号被其它实例复用）的任务
     * 按候选逆序分配严格递增时间，保持候选顺序不变且都排在旧卡片上面。
     */
    fun resolve(cards: List<FloatPanelCard>): Map<Int, Long> {
        val unique = LinkedHashMap<Int, FloatPanelCard>()
        for (card in cards) {
            if (card.taskId <= 0) continue
            unique.putIfAbsent(card.taskId, card)
        }
        val fresh = unique.values.filter { entries[it.taskId]?.instanceKey != it.instanceKey }
        if (fresh.isNotEmpty()) {
            var cursor = maxOf(clock(), nextFloor())
            for (card in fresh.asReversed()) {
                entries[card.taskId] = Entry(card.instanceKey, cursor)
                lastAddedAt = cursor
                cursor += 1
            }
        }
        val result = HashMap<Int, Long>(unique.size)
        for (taskId in unique.keys) {
            entries[taskId]?.let { result[taskId] = it.addedAt }
        }
        return result
    }

    /** 移除任务记录：关闭/清除/摘浮标后再次添加时按新时间排到最上面。 */
    fun remove(taskId: Int): Boolean = entries.remove(taskId) != null

    private fun nextFloor(): Long =
        if (lastAddedAt == Long.MIN_VALUE) Long.MIN_VALUE else lastAddedAt + 1
}

/**
 * 浮标收纳的生命周期规则：环境变化时是否收起面板。
 *
 * 纯逻辑，现场状态由调用方（system_server 侧协调器）读出后传入。
 * 面板收起时协调器释放该面板会话的镜像/抓帧绑定；实时卡片的逐卡目标判定与重试退避
 * 见 [FloatPanelLiveRules]。
 */
internal object FloatPanelLifecycleRules {

    /** 面板打开期间需要立即收起的原因；[None] 表示环境正常。 */
    enum class DismissReason {
        None,

        /** 熄屏。 */
        ScreenOff,

        /** 锁屏（含锁屏后未解锁）。 */
        Locked,

        /** 输入法可见。 */
        ImeVisible,

        /** 旋转或显示尺寸变化。 */
        Rotating,

        /** 模块总开关关闭或系统不支持。 */
        ModuleInactive,

        /** 面板功能开关关闭。 */
        PanelDisabled,

        /** 排除列表应用在前台。 */
        ForegroundExcluded,
    }

    /**
     * 环境变化后的收起判定；按 熄屏 → 锁屏 → 输入法 → 旋转 → 模块停用 → 面板关闭 → 排除列表前台 顺序判定，
     * 前一项命中即返回，调用方可直接把原因写进日志码。
     */
    fun dismissReason(
        screenOn: Boolean,
        locked: Boolean,
        imeVisible: Boolean,
        rotating: Boolean,
        moduleActive: Boolean,
        panelEnabled: Boolean,
        foregroundExcluded: Boolean,
    ): DismissReason =
        when {
            !screenOn -> DismissReason.ScreenOff
            locked -> DismissReason.Locked
            imeVisible -> DismissReason.ImeVisible
            rotating -> DismissReason.Rotating
            !moduleActive -> DismissReason.ModuleInactive
            !panelEnabled -> DismissReason.PanelDisabled
            foregroundExcluded -> DismissReason.ForegroundExcluded
            else -> DismissReason.None
        }
}

/**
 * 卡片点击后的打开路径选择。
 *
 * 卡片仍在贴边浮标列表里时走系统原来的浮标打开入口（先 markUnfloating 放行可见性，再
 * startActivityByFloatInfo）；不在列表里的（只被保活记录或任务树补进来的后台任务）则走后台任务恢复入口。
 */
internal object FloatPanelOpenPolicy {

    /** 卡片打开动作。 */
    enum class OpenAction {
        /** 任务仍在贴边浮标列表：markUnfloating 后走原浮标打开入口。 */
        FloatHandle,

        /** 任务不在贴边列表：走后台恢复入口（把对应任务恢复到前台）。 */
        BackgroundResume,

        /** 卡片已失效（任务号非法或包名空白）：只移除卡片，不发起打开。 */
        Unavailable,
    }

    /**
     * 选择打开路径：在贴边列表（[FloatPanelCard.inFloatList]）→ [OpenAction.FloatHandle]；
     * 不在贴边列表但卡片有效 → [OpenAction.BackgroundResume]；任务号非法或包名空白 → [OpenAction.Unavailable]。
     * 传 null 视为卡片已失效。
     */
    fun openAction(card: FloatPanelCard?): OpenAction =
        when {
            card == null -> OpenAction.Unavailable
            card.taskId <= 0 || card.packageName.isBlank() -> OpenAction.Unavailable
            card.inFloatList -> OpenAction.FloatHandle
            else -> OpenAction.BackgroundResume
        }

    /**
     * 打开前是否必须先 markUnfloating：原浮标打开与后台恢复都要先打开保活可见性放行窗
     * （FloatKeepAliveVisibilityGuard），避免任务被拦截而无法抬回前台；失效卡片不发起打开。
     */
    fun requiresUnfloatMark(action: OpenAction): Boolean =
        action == OpenAction.FloatHandle || action == OpenAction.BackgroundResume
}

/**
 * 后台管理面板卡片点击的打开路径规则（点击有效卡片后由协调器收起面板）。
 *
 * 有效卡片一律走系统打开/前置入口，不再因「当前激活/已在前台」做 no-op 短路：
 * - 任务号非法/包名空白 → 失效（只刷新卡片，不收起面板）；
 * - 任务在贴边浮标列表，或能取到该任务的 FloatHandleInfo（即使不在列表）→ 强制走
 *   系统浮标打开入口（先 markUnfloating 放行可见性，再 startActivityByFloatInfo）；
 *   即使任务之前由迷你窗收成贴边，也走该入口，打开前按 [FloatHandleOpenRules] 归一化为
 *   普通自由浮窗信息；
 * - 任务不在贴边列表且取不到 FloatHandleInfo → 走后台恢复/前置入口（已在前台也调用前置
 *   入口保证可操作）。
 */
internal object FloatPanelSwitchPolicy {
    enum class SwitchAction(val code: String) {
        /** 任务在贴边浮标列表或能取到 FloatHandleInfo：markUnfloating 后走 startActivityByFloatInfo。 */
        FLOAT_HANDLE("FLOAT_HANDLE"),

        /** 任务不在贴边列表且无 FloatHandleInfo：走后台恢复/前置入口。 */
        BACKGROUND_RESUME("BACKGROUND_RESUME"),

        /** 卡片失效（任务号非法或包名空白）。 */
        UNAVAILABLE("UNAVAILABLE"),
    }

    fun action(
        taskId: Int,
        packageName: String,
        inFloatList: Boolean,
        hasFloatHandleInfo: Boolean = false,
    ): SwitchAction =
        when {
            taskId <= 0 || packageName.isBlank() -> SwitchAction.UNAVAILABLE
            inFloatList || hasFloatHandleInfo -> SwitchAction.FLOAT_HANDLE
            else -> SwitchAction.BACKGROUND_RESUME
        }

    /** 需要打开前先 markUnfloating 放行可见性的动作。 */
    fun requiresUnfloatMark(action: SwitchAction): Boolean =
        action == SwitchAction.FLOAT_HANDLE || action == SwitchAction.BACKGROUND_RESUME

    /** 是否需要调用系统打开/前置入口（非失效）。 */
    fun shouldOpen(action: SwitchAction): Boolean =
        action == SwitchAction.FLOAT_HANDLE || action == SwitchAction.BACKGROUND_RESUME
}

/**
 * 经系统 FloatHandle（startActivityByFloatInfo）入口打开前的信息归一化规则。
 *
 * 经 ExitFlexibleTaskToFloatStrategy 收成贴边的任务，FloatHandleInfo.flexibleTaskInfo 会保留
 * 收窗时的形态：迷你窗收贴边时 flexibleState/zoomState 都是 [FreeformZoomState.MINI]（2），
 * launchBounds 是迷你窗 bounds；普通自由浮窗收贴边（贴边浮标）或全屏直建贴边时为
 * [FreeformZoomState.ORDINARY]（1）。系统的 startActivityByFloatInfo 在
 * launchBounds 非空且屏幕/密度未变时会直接沿用这组 bounds，于是迷你窗收贴边的任务会按
 * 迷你窗恢复。因此打开前统一归一化：
 * - 缺少 flexibleTaskInfo：补一份普通自由浮窗信息（state=1、空 launchBounds）；
 * - zoomState/flexibleState 不是普通自由浮窗（含迷你窗 2、未知值 0/-1 等）：归一化为
 *   state=1 并清空 launchBounds，让系统按 appOrientation 重算普通自由浮窗 bounds；
 * - 两者都是普通自由浮窗：保留现有信息（贴边浮标收贴边保留原普通小窗 bounds；全屏直建
 *   贴边的空 bounds 由系统自行重算），不改写。
 *
 * 纯逻辑不触碰宿主对象，便于 JVM 单测；实际字段读写与系统方法调用由面板协调器完成。
 */
internal object FloatHandleOpenRules {

    /** 普通自由浮窗形态（与宿主 FlexibleTaskInfo.flexibleState / FloatHandleInfo.zoomState 对齐）。 */
    const val STATE_ORDINARY = FreeformZoomState.ORDINARY

    /**
     * 归一化计划。
     *
     * @property fillFlexibleTaskInfo 是否缺少 flexibleTaskInfo、需要补一份空信息。
     * @property normalizeToOrdinary 是否把形态信息归一化为普通自由浮窗（state/zoomState=1）。
     * @property clearLaunchBounds 是否清空现有 launchBounds，交给系统按 appOrientation 重算。
     */
    data class Plan(
        val fillFlexibleTaskInfo: Boolean,
        val normalizeToOrdinary: Boolean,
        val clearLaunchBounds: Boolean,
    )

    /**
     * 按现有 FloatHandleInfo 的形态字段决定是否需要补齐/归一化。
     *
     * @param hasFlexibleTaskInfo 是否存在 flexibleTaskInfo。
     * @param zoomState FloatHandleInfo.zoomState；读不到传 null。
     * @param flexibleState FlexibleTaskInfo.flexibleState；读不到传 null。
     */
    fun plan(
        hasFlexibleTaskInfo: Boolean,
        zoomState: Int?,
        flexibleState: Int?,
    ): Plan {
        val fill = !hasFlexibleTaskInfo
        val ordinary =
            zoomState == STATE_ORDINARY && flexibleState == STATE_ORDINARY
        val normalize = fill || !ordinary
        return Plan(
            fillFlexibleTaskInfo = fill,
            normalizeToOrdinary = normalize,
            clearLaunchBounds = normalize,
        )
    }
}


/**
 * 浮标收纳的触发门禁。
 *
 * 纯逻辑：版本/开关/环境/排除列表由调用方读出后传入，本对象只做判定并给出可搜的拒绝原因码。
 * 仅收起态贴边浮标的单次单击（FloatHandleView.onSingleTapUp）使用本门禁决定是否拦截并开关面板；
 * IME 可见、锁屏、排除列表前台、系统页面/关键系统界面在前台时均不拦截，交回系统原生行为。
 */
internal object FloatPanelGate {

    /**
     * 此刻允许拦截浮标点击的原因；返回 null 表示门禁全部通过。
     *
     * 判定顺序：版本支持 → 面板开关 → 亮屏解锁 → 模块运行 → 排除列表前台 → 系统面板前台。
     */
    fun tapBlockReason(
        supported: Boolean,
        panelActive: Boolean,
        moduleActive: Boolean,
        unlocked: Boolean,
        foregroundExcluded: Boolean,
        systemPanelForeground: Boolean,
    ): String? =
        when {
            !supported -> "UNSUPPORTED_ROM"
            !panelActive -> "PANEL_OFF"
            !unlocked -> "LOCKED"
            !moduleActive -> "MODULE_INACTIVE"
            foregroundExcluded -> "FOREGROUND_EXCLUDED"
            systemPanelForeground -> "SYSTEM_PANEL"
            else -> null
        }

    /** 面板窗口类型策略：默认沿用现有 overlay 的普通悬浮层，可切换为高于浮标的输入法对话框层。 */
    fun windowTypesToTry(preferAboveFloat: Boolean, defaultType: Int, aboveFloatType: Int): List<Int> =
        if (preferAboveFloat) listOf(aboveFloatType, defaultType) else listOf(defaultType, aboveFloatType)
}


/** 靠边悬浮面板的像素边界（相对显示屏左上角）。 */
internal data class FloatPanelEdgeBounds(
    val left: Int,
    val top: Int,
    val width: Int,
    val height: Int,
)

/** 悬浮面板四角圆角（像素）；四边留边距悬浮显示，四角统一圆角。 */
internal data class FloatPanelEdgeRadii(
    val topLeft: Float,
    val topRight: Float,
    val bottomRight: Float,
    val bottomLeft: Float,
) {
    /**
     * 转成 GradientDrawable.setCornerRadii 需要的 8 元数组：
     * 左上 x/y、右上 x/y、右下 x/y、左下 x/y。
     */
    fun toCornerArray(): FloatArray =
        floatArrayOf(
            topLeft,
            topLeft,
            topRight,
            topRight,
            bottomRight,
            bottomRight,
            bottomLeft,
            bottomLeft,
        )
}

/**
 * 浮标收纳悬浮面板的几何规则（纯逻辑，不依赖 Android）。
 *
 * 面板按 ColorOS 智能侧边栏/中转站参考图实测重做：四边都与屏幕边缘/安全区留出自然间距，
 * 左右上下各留 [OUTER_MARGIN_DP] 作为基础外边距；宽度按竖屏 40% 屏宽（参考图 508/1272px≈40%）、
 * 横屏 24% + 10dp 并收口到 132–196dp（本机 1272px 宽 @3.5 下约 508px≈145dp），
 * 且不超过去掉左右边距后的可用宽度。高度按内容自适应：卡片少时随内容变矮，上限为
 * 屏幕高度减状态栏高度再留 [topClearancePx] 间隙（= 同一个量到的状态栏高度，1:1），夹取到
 * 240dp..上限；按整屏高度垂直居中（忽略底部安全区）。四角统一 28dp 圆角（参考图约 95px），
 * 面板内水平留白 10dp、卡片内边距 6dp，两者相加 16dp 对齐官方卡片左右内缩。卡片多时由面板内滚动。
 */
internal object FloatPanelEdgeLayout {
    const val PORTRAIT_WIDTH_FRACTION = 0.40f
    const val LANDSCAPE_WIDTH_FRACTION = 0.24f
    const val LANDSCAPE_EXTRA_DP = 10f
    const val MIN_WIDTH_DP = 132f
    const val MAX_WIDTH_DP = 196f
    const val OUTER_MARGIN_DP = 16f
    /** 高度上限在状态栏下方保留的小边距（dp）：上限 = 屏高 - 状态栏高度 - 本值。 */
    /**
     * **异常兜底**值（dp）：只有 WindowInsets 与 status_bar_height 资源都拿不到状态栏高度时才用。
     * 这不是设计值 —— 正常路径的上下边界完全由量到的状态栏高度决定（1:1，见 [topClearancePx]）。
     */
    const val BOUNDARY_FALLBACK_DP = 12f

    /**
     * 面板上下边界的间隙（像素）：**等于量到的状态栏高度**（1:1，不夹取、不换算 dp）。
     *
     * 面板按整屏高度垂直居中，因此上下各留同样的量，最高时面板顶边正好落在状态栏下沿；
     * 只有状态栏高度测量失败（<=0）时才退回 [BOUNDARY_FALLBACK_DP] 的异常兜底值。
     */
    fun topClearancePx(statusBarPx: Int, density: Float): Int {
        if (statusBarPx > 0) return statusBarPx
        if (density <= 0f) return 0
        return dpToPx(BOUNDARY_FALLBACK_DP, density)
    }
    const val MIN_PANEL_HEIGHT_DP = 240f
    const val CORNER_RADIUS_DP = 28f
    const val HORIZONTAL_PADDING_DP = 10f
    const val CARD_PADDING_DP = 6f
    const val CARD_CORNER_RADIUS_DP = 12f
    const val PREVIEW_CORNER_RADIUS_DP = 10f
    /** 预览 0.5dp 细描边；预览内层（镜像/快照/占位）按描边宽度内缩并保持圆角同心。 */
    const val PREVIEW_STROKE_DP = 0.5f
    /** 卡片之间只留 2dp 净留白（卡片底部内边距，无分隔线、无额外 margin）。 */
    /**
     * 卡片之间的视觉留白：卡片 root 的**底部内边距**（用户要求压到极限）。
     * 改前 4dp → 2dp → 1dp；卡间没有其它 margin/padding/分隔线。
     */
    const val CARD_SPACING_DP = 1f
    /** 预览高宽比下限：横屏任务（如 2800x1272）允许横向宽幅卡片，不再强行方形/竖屏裁切。 */
    const val PREVIEW_MIN_ASPECT = 0.4f
    const val PREVIEW_MAX_ASPECT = 2.2f
    const val DEFAULT_PREVIEW_ASPECT = 16f / 9f

    private fun dpToPx(value: Float, density: Float): Int = (value * density + 0.5f).toInt()

    /** 预览外框 10dp 圆角像素半径（与 View/Canvas 的 dp 取整一致）。 */
    fun previewCornerRadiusPx(density: Float): Float =
        if (!density.isFinite() || density <= 0f) 0f else dpToPx(PREVIEW_CORNER_RADIUS_DP, density).toFloat()

    /** 预览 0.5dp 描边内缩像素（至少 1px，与 roundedDrawable 描边宽度一致）。 */
    fun previewStrokeInsetPx(density: Float): Int =
        if (!density.isFinite() || density <= 0f) 1 else maxOf(1, dpToPx(PREVIEW_STROKE_DP, density))

    /**
     * 预览内层（镜像 SurfaceView/快照/实时抓帧/占位）圆角像素半径：外框圆角内缩描边宽度后同心，
     * 这样外层描边环完整露在内层之外，圆角弧线与外框保持同心（3.5 密度下 35px→33px）。
     */
    fun previewInnerRadiusPx(density: Float): Float =
        (previewCornerRadiusPx(density) - previewStrokeInsetPx(density)).coerceAtLeast(0f)

    /** 面板宽度（像素）：竖屏 40% 屏宽、横屏 24% + 10dp，收口到 132–196dp，且不超过屏宽减去左右边距。 */
    fun widthPx(screenWidthPx: Int, screenHeightPx: Int, density: Float): Int {
        if (screenWidthPx <= 0 || density <= 0f) return 0
        val landscape = screenWidthPx > screenHeightPx
        val ratioWidth =
            if (landscape) {
                screenWidthPx * LANDSCAPE_WIDTH_FRACTION + dpToPx(LANDSCAPE_EXTRA_DP, density)
            } else {
                screenWidthPx * PORTRAIT_WIDTH_FRACTION
            }
        val minPx = dpToPx(MIN_WIDTH_DP, density)
        val maxPx = dpToPx(MAX_WIDTH_DP, density)
        val clamped = ratioWidth.toInt().coerceIn(minPx, maxPx)
        val edgeLimit = maxOf(1, screenWidthPx - dpToPx(OUTER_MARGIN_DP, density) * 2)
        return clamped.coerceAtMost(edgeLimit)
    }

    /**
     * 三点菜单宽度（像素）：与卡片根视图完全等宽 —— 面板宽减去 cardContainer 左右各
     * [HORIZONTAL_PADDING_DP] 的内边距（卡片 root 即占满该宽度）。不再用固定宽度/最小宽度。
     */
    fun menuWidthPx(panelWidthPx: Int, density: Float): Int {
        if (panelWidthPx <= 0 || density <= 0f) return 0
        return (panelWidthPx - dpToPx(HORIZONTAL_PADDING_DP, density) * 2).coerceAtLeast(1)
    }

    /** 三点菜单左缘（像素）：与 cardContainer 左内边距一致，左右边界与卡片完全对齐。 */
    fun menuLeftPx(density: Float): Int =
        if (density <= 0f) 0 else dpToPx(HORIZONTAL_PADDING_DP, density)

    /**
     * 面板最大高度（像素）：屏幕高度 − 量到的状态栏高度 − 上下边界间隙
     * （[topClearancePx] 正常就是同一个状态栏高度，因此等价于 屏高 − 状态栏高度 × 2）。
     *
     * 不再按屏高比例（原 70%）卡住：内容多时面板可以一直长到状态栏下方；
     * 按用户口径忽略底部导航栏安全区（垂直居中同样用整屏高度计算）。
     */
    fun maxHeightPx(
        screenHeightPx: Int,
        safeTopPx: Int,
        density: Float,
    ): Int {
        if (screenHeightPx <= 0 || density <= 0f) return 0
        val top = safeTopPx.coerceAtLeast(0)
        val clearance = topClearancePx(top, density)
        return maxOf(0, screenHeightPx - top - clearance)
    }

    /**
     * 内容自适应高度（像素）：取内容自然高度，下限抬到 [MIN_PANEL_HEIGHT_DP]、上限为 maxHeightPx。
     *
     * 卡片少时面板随内容变矮，卡片多时一直长到 [maxHeightPx]（状态栏下方）后由面板内滚动承接；
     * 内容高度未知（<= 0）时退回最小高度。
     */
    fun adaptiveHeightPx(contentHeightPx: Int, maxHeightPx: Int, density: Float): Int {
        if (maxHeightPx <= 0 || density <= 0f) return 0
        val minPx = minOf(dpToPx(MIN_PANEL_HEIGHT_DP, density), maxHeightPx)
        return contentHeightPx.coerceAtLeast(0).coerceIn(minPx, maxHeightPx)
    }

    /** 把真实任务 bounds / live 帧 / 镜像源的宽高归一成预览高宽比（0.4..2.2，支持横屏宽幅），非法尺寸返回 null。 */
    fun previewAspect(widthPx: Int, heightPx: Int): Float? {
        if (widthPx <= 0 || heightPx <= 0) return null
        return (heightPx.toFloat() / widthPx.toFloat())
            .coerceIn(PREVIEW_MIN_ASPECT, PREVIEW_MAX_ASPECT)
    }

    /**
     * 悬浮面板矩形：四边留 [OUTER_MARGIN_DP] 基础边距，宽度不超过安全区可用宽减左右边距；
     * side=0 停靠左侧（left=safeLeft+margin），其余停靠右侧（right=screenWidth-safeRight-margin）；
     * 高度按内容自适应（[adaptiveHeightPx]，上限为状态栏下方）；
     * 垂直居中按整屏计算：top = (屏高 - 面板高) / 2（忽略底部安全区）。
     */
    fun bounds(
        screenWidthPx: Int,
        screenHeightPx: Int,
        safeLeftPx: Int,
        safeTopPx: Int,
        safeRightPx: Int,
        safeBottomPx: Int,
        side: Int,
        density: Float,
        contentHeightPx: Int,
    ): FloatPanelEdgeBounds {
        val safeLeft = safeLeftPx.coerceAtLeast(0)
        val safeRight = safeRightPx.coerceAtLeast(0)
        val safeTop = safeTopPx.coerceAtLeast(0)
        val safeBottom = safeBottomPx.coerceAtLeast(0)
        val margin = if (density > 0f) dpToPx(OUTER_MARGIN_DP, density) else 0
        val availableWidth = maxOf(0, screenWidthPx - safeLeft - safeRight - margin * 2)
        val baseWidth = widthPx(screenWidthPx, screenHeightPx, density)
        val width = minOf(baseWidth, availableWidth)
        val left =
            if (side == 0) {
                safeLeft + margin
            } else {
                screenWidthPx - safeRight - margin - width
            }
        val maxHeight = maxHeightPx(screenHeightPx, safeTop, density)
        val height = adaptiveHeightPx(contentHeightPx, maxHeight, density)
        val top = ((screenHeightPx - height).coerceAtLeast(0)) / 2
        return FloatPanelEdgeBounds(
            left = left.coerceAtLeast(0),
            top = top.coerceAtMost(maxOf(0, screenHeightPx)),
            width = width,
            height = height,
        )
    }

    /** 面板四周统一圆角（悬浮面板四边留边距，四角一致）。 */
    fun cornerRadii(radiusPx: Float): FloatPanelEdgeRadii =
        FloatPanelEdgeRadii(
            topLeft = radiusPx,
            topRight = radiusPx,
            bottomRight = radiusPx,
            bottomLeft = radiusPx,
        )
}

/**
 * 灵动窗口面板的紧凑排版常量（纯逻辑，供视图层与单测共用）。
 *
 * 按 ColorOS 智能侧边栏/中转站参考图实测校准（1272×2800 @3.5）：
 * - 官方应用标签墨迹高度约 35px（中文）/32px（拉丁），折合 12sp 系统常规字体（不是大号粗体）；
 * - 应用图标为约 44dp 大圆角方形；面板内条目压紧为「26dp 头部 + 16dp 图标 + 12sp 应用名 +
 *   26dp 三点按钮」，预览 10dp 圆角，条目之间只留 4dp 留白（不再画分隔线）；
 * - 底部「清除」14sp medium 系统蓝、40dp 高；底部菜单 14sp、44dp 行高；空态 13sp/11sp。
 */
internal object FloatPanelStyleRules {
    const val CARD_LIST_TOP_PADDING_DP = 8f
    /** 底部至少 8dp：保证滚动到底时预览（16dp 左右内缩）不会进入面板 28dp 圆角缺口区域。 */
    const val CARD_LIST_BOTTOM_PADDING_DP = 8f
    const val CARD_HEADER_HEIGHT_DP = 26f
    const val CARD_ICON_SIZE_DP = 16f
    const val CARD_ICON_CORNER_RADIUS_DP = 6f
    const val CARD_MORE_SIZE_DP = 26f
    const val CARD_NAME_TEXT_SP = 12f
    const val CARD_NAME_MARGIN_START_DP = 6f
    const val CARD_NAME_MARGIN_END_DP = 2f
    /** 卡片头部与预览之间的间距（用户要求最小区间）：4dp → 2dp → 1dp。 */
    const val CARD_PREVIEW_TOP_MARGIN_DP = 1f
    const val CARD_DIVIDER_TOP_MARGIN_DP = 8f
    const val CARD_DIVIDER_HEIGHT_DP = 0.5f
    const val PREVIEW_PLACEHOLDER_ICON_DP = 42f
    const val PREVIEW_PLACEHOLDER_ICON_RADIUS_DP = 10f
    const val EMPTY_ICON_WRAP_DP = 44f
    const val EMPTY_ICON_WRAP_CORNER_RADIUS_DP = 12f
    const val EMPTY_ICON_SIZE_DP = 22f
    const val EMPTY_TITLE_TEXT_SP = 13f
    const val EMPTY_SUMMARY_TEXT_SP = 11f
    const val CLEAR_BUTTON_TEXT_SP = 14f
    /** 清除按钮高度：用户要求极限压缩，按 12sp 文字高度留出最小可点区域（32dp 总占用内）。 */
    const val CLEAR_BUTTON_HEIGHT_DP = 28f
    const val CLEAR_BUTTON_SIDE_MARGIN_DP = 12f
    /** 按钮下方留白：用户要求极限压缩，直接贴到面板底边（0dp）。 */
    const val CLEAR_BUTTON_BOTTOM_MARGIN_DP = 0f
    /**
     * 底部资源状态区（位于卡片滚动区下方、最底部「清除」按钮上方）：三条圆角进度滑条
     * （核心负载 / 物理内存 / 交换分区）+ 左标签右数值小字，10sp、6dp 滑轨、标签行高 14dp、
     * 条目间距 8dp；左右 16dp 安全边距，底部 6dp 间距与下方清除按钮分隔。
     */
    const val STATUS_ROW_TEXT_SP = 10f
    const val STATUS_BAR_HEIGHT_DP = 6f
    const val STATUS_BAR_CORNER_RADIUS_DP = 3f
    const val STATUS_BAR_LABEL_GAP_DP = 4f
    const val STATUS_LABEL_HEIGHT_DP = 14f
    const val STATUS_ITEM_GAP_DP = 8f
    /** 横屏两列资源滑条网格列间距（dp）。 */
    const val STATUS_GRID_GAP_DP = 8f
    /** 三条纵向堆叠时的状态区总高（dp）。 */
    const val STATUS_ROW_HEIGHT_DP =
        STATUS_BAR_HEIGHT_DP * 3f + STATUS_BAR_LABEL_GAP_DP * 3f +
            STATUS_LABEL_HEIGHT_DP * 3f + STATUS_ITEM_GAP_DP * 2f
    const val STATUS_ROW_SIDE_MARGIN_DP = 16f
    /** 资源区与下方清除区之间的留白（压到最小可用值 2dp；按钮自身高度不变）。 */
    const val STATUS_ROW_BOTTOM_MARGIN_DP = 2f
    /**
     * 资源滑条固定配色：进度填充固定为系统智能侧边栏白色（与固定白色字体同款 #D9FFFFFF），
     * 轨道保持原半透明深色不变；不随系统深浅色切换。
     */
    const val STATUS_BAR_FILL_ARGB = FloatPanelMaterialRules.SIDEBAR_TEXT_WHITE_ARGB
    const val STATUS_BAR_TRACK_ARGB = 0x1F000000
    const val MENU_ITEM_HEIGHT_DP = 44f
    const val MENU_TEXT_SP = 14f
    const val MENU_CORNER_RADIUS_DP = 12f
    const val MENU_ITEM_CORNER_RADIUS_DP = 10f
    const val MENU_VERTICAL_PADDING_DP = 4f
    /** 三点菜单上下安全边距（dp）：菜单在面板窗口内垂直夹取用（左右已与卡片对齐）。 */
    const val MENU_MARGIN_DP = 8f
    const val SCROLLBAR_SIZE_DP = 2.5f
    const val SCROLLBAR_RADIUS_DP = 2f
    const val PANEL_STROKE_DP = 0.75f
    const val MORE_DOT_RADIUS_DP = 1.25f
    const val MORE_DOT_GAP_DP = 3.8f
}

/**
 * 面板毛玻璃材质规则（纯逻辑）。
 *
 * 真机支持**局部背景模糊**时（ColorOS 17 / Android 17 的 ViewRootImpl BackgroundBlurDrawable
 * 与 SurfaceControl blurRegions，且系统未关闭窗口模糊）：
 * 只在本窗口的圆角面板矩形内注册系统模糊区域（blurRegions），让面板外桌面/下层应用保持完全清晰；
 * 不使用窗口级 FLAG_BLUR_BEHIND（ColorOS WMS 对无 Task 的 overlay 会取根显示区 Dimmer，
 * 会把整个屏幕背景糊掉）。模糊区域还避开卡片预览矩形（预览必须完全清晰）；面板表面固定为
 * 系统智能侧边栏的浅色磨砂玻璃：约 60% 半透明中性浅灰玻璃透出模糊后的背景（不随系统暗色变黑），
 * 并叠加顶部高光/底部微暗/细噪点模拟官方磨砂质感。
 * 模糊不可用（系统关闭窗口模糊、接口受限、低版本兜底）时：不注册任何模糊区域，表面提升到
 * ≥93% 不透明度并加强细噪点/高光，保证不露出下层重复画面或黑块，也绝不出现全屏背景模糊。
 */
internal object FloatPanelMaterialRules {
    /** 局部背景模糊半径（dp）：约 28dp（本机 3.5 密度约 98px），接近官方强模糊磨砂。 */
    const val BACKDROP_BLUR_RADIUS_DP = 28f

    /** 局部模糊可用时的玻璃表面 alpha（浅色）：更透亮，透出圆角区域内的模糊背景。 */
    const val GLASS_ALPHA_LIGHT = 0.60f

    /** 局部模糊可用时的玻璃表面 alpha（深色）。 */
    const val GLASS_ALPHA_DARK = 0.56f

    /** 无系统模糊兜底时的表面 alpha（浅色，必须足够高以防透出下层重复画面）。 */
    const val FALLBACK_ALPHA_LIGHT = 0.93f

    /** 无系统模糊兜底时的表面 alpha（深色）。 */
    const val FALLBACK_ALPHA_DARK = 0.92f

    private const val LIGHT_SURFACE_RGB = 0xF3F4F6
    private const val DARK_SURFACE_RGB = 0x1C1C1E
    private const val FALLBACK_LIGHT_RGB = 0xF5F6F8
    private const val FALLBACK_DARK_RGB = 0x1E1E20

    /**
     * 面板文字固定为系统智能侧边栏白色（SmartSideBar 的 label_text_color 白字值 #D9FFFFFF），
     * 不随系统浅色/暗色切换；面板背景/磨砂材质同样固定为系统侧边栏浅色玻璃（见 panelSurfaceArgb）。
     */
    const val SIDEBAR_TEXT_WHITE_ARGB = 0xD9FFFFFF.toInt()

    /** 禁用/次要态仍用系统白色，仅降低透明度（系统侧边栏 WhiteOpacity40 #66FFFFFF）。 */
    const val SIDEBAR_TEXT_DISABLED_ARGB = 0x66FFFFFF

    /** 应用名/空态标题/菜单项等主文字色：固定系统侧边栏白色，忽略系统深浅色。 */
    fun primaryTextArgb(dark: Boolean): Int = SIDEBAR_TEXT_WHITE_ARGB

    /** 三点按钮/空态摘要等次级文字色：固定系统侧边栏白色，忽略系统深浅色。 */
    fun secondaryTextArgb(dark: Boolean): Int = SIDEBAR_TEXT_WHITE_ARGB

    /** 强调文字色（清除按钮等）：固定系统侧边栏白色，不再使用蓝色/随深浅色变化。 */
    fun accentArgb(dark: Boolean): Int = SIDEBAR_TEXT_WHITE_ARGB

    /**
     * 后台管理面板表面 ARGB：固定为系统智能侧边栏的浅色磨砂玻璃档，不随系统暗色模式变黑。
     * 系统暗色下 SmartSideBar 仍是浅色磨砂玻璃 + 白字，故面板永远取浅色档（等价 surfaceArgb(false, ...)）。
     */
    fun panelSurfaceArgb(backdropBlurActive: Boolean): Int =
        surfaceArgb(dark = false, backdropBlurActive = backdropBlurActive)

    /** 后台管理面板固定浅色档的细噪点 alpha：模糊可用 80 / 兜底 105（原浅色分支取值，暗色不加深）。 */
    fun panelNoiseAlpha(backdropBlurActive: Boolean): Int = if (backdropBlurActive) 80 else 105

    /** 面板表面 ARGB：有真机模糊用半透明玻璃，无模糊用近不透明磨砂兜底。 */
    fun surfaceArgb(dark: Boolean, backdropBlurActive: Boolean): Int {
        val alpha =
            when {
                backdropBlurActive && dark -> GLASS_ALPHA_DARK
                backdropBlurActive -> GLASS_ALPHA_LIGHT
                dark -> FALLBACK_ALPHA_DARK
                else -> FALLBACK_ALPHA_LIGHT
            }
        val rgb =
            when {
                backdropBlurActive && dark -> DARK_SURFACE_RGB
                backdropBlurActive -> LIGHT_SURFACE_RGB
                dark -> FALLBACK_DARK_RGB
                else -> FALLBACK_LIGHT_RGB
            }
        val alphaByte = (alpha.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
        return (alphaByte shl 24) or rgb
    }

    /** 模糊半径换算为像素；非法密度返回 0。 */
    fun blurRadiusPx(density: Float): Int {
        if (!density.isFinite() || density <= 0f) return 0
        return (density * BACKDROP_BLUR_RADIUS_DP + 0.5f).toInt().coerceAtLeast(1)
    }

    /**
     * 是否启用**局部**圆角背景模糊：必须同时满足系统跨窗口模糊开启、局部模糊 API 可用且半径有效。
     * 任一条件不满足都走不透明磨砂兜底（绝不回退到会全屏模糊的 FLAG_BLUR_BEHIND）。
     */
    fun shouldUseBackdropBlur(
        crossWindowBlurEnabled: Boolean,
        localizedBlurApiAvailable: Boolean,
        blurRadiusPx: Int,
    ): Boolean = crossWindowBlurEnabled && localizedBlurApiAvailable && blurRadiusPx > 0

    /**
     * 面板开合动画进度对应的局部模糊区域 alpha（0..255）：与面板淡入淡出同时间线，
     * 避免面板未显示时圆角矩形模糊区域单独出现/残留。
     */
    fun blurRegionAlpha(panelAlpha: Float): Int {
        if (!panelAlpha.isFinite()) return 0
        return (panelAlpha.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
    }
}

/**
 * 面板局部模糊区域（圆角矩形，坐标为面板本地像素；cornerRadii 顺序 TLx,TLy,TRx,TRy,BLx,BLy,BRx,BRy）。
 * 用于把面板背景拆成避开卡片预览矩形的多个互不覆盖的模糊区域。
 */
internal data class FloatPanelBlurRegion(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val cornerRadii: FloatArray = FloatArray(8),
)

/**
 * 面板背景模糊区域拆分规则（纯逻辑）。
 *
 * 卡片预览区域（portrait VRI 镜像 SurfaceView 位于窗口内容下方，横屏抓帧/快照/占位为窗口内 ImageView）
 * 必须完全清晰：窗口级 blurRegion 只能覆盖**面板圆角矩形减去可见预览矩形**后的背景区域。
 * 按所有被排除矩形的 y 边界切成水平条带，每个条带内求 x 方向补集，生成互不重叠的圆角矩形区域；
 * 仅真正接触面板四角的区域带对应的 28dp 外圆角，其余为直角。没有预览时返回整块面板圆角矩形。
 */
internal object FloatPanelBlurRegionRules {
    private const val EPS = 0.5f

    fun backgroundRegions(
        panelWidth: Float,
        panelHeight: Float,
        cornerRadius: Float,
        excluded: List<FloatPanelBlurRegion>,
    ): List<FloatPanelBlurRegion> {
        if (!panelWidth.isFinite() || !panelHeight.isFinite()) return emptyList()
        if (panelWidth <= EPS || panelHeight <= EPS) return emptyList()
        val radius = if (cornerRadius.isFinite()) cornerRadius.coerceAtLeast(0f) else 0f
        val clipped =
            excluded
                .mapNotNull { rect ->
                    if (!rect.left.isFinite() || !rect.top.isFinite() ||
                        !rect.right.isFinite() || !rect.bottom.isFinite()
                    ) {
                        return@mapNotNull null
                    }
                    val left = rect.left.coerceIn(0f, panelWidth)
                    val top = rect.top.coerceIn(0f, panelHeight)
                    val right = rect.right.coerceIn(0f, panelWidth)
                    val bottom = rect.bottom.coerceIn(0f, panelHeight)
                    if (right - left <= EPS || bottom - top <= EPS) {
                        null
                    } else {
                        FloatPanelBlurRegion(left, top, right, bottom)
                    }
                }
                .sortedWith(compareBy({ it.top }, { it.left }))
        if (clipped.isEmpty()) {
            return listOf(
                FloatPanelBlurRegion(
                    0f,
                    0f,
                    panelWidth,
                    panelHeight,
                    floatArrayOf(radius, radius, radius, radius, radius, radius, radius, radius),
                ),
            )
        }
        val ys = sortedSetOf<Float>()
        ys.add(0f)
        ys.add(panelHeight)
        clipped.forEach {
            ys.add(it.top)
            ys.add(it.bottom)
        }
        val boundaries = ys.toList()
        val out = ArrayList<FloatPanelBlurRegion>()
        for (index in 0 until boundaries.size - 1) {
            val y0 = boundaries[index]
            val y1 = boundaries[index + 1]
            if (y1 - y0 <= EPS) continue
            val intervals = ArrayList<Pair<Float, Float>>()
            clipped.forEach { rect ->
                if (rect.bottom <= y0 + EPS || rect.top >= y1 - EPS) return@forEach
                intervals.add(rect.left to rect.right)
            }
            intervals.sortBy { it.first }
            val merged = ArrayList<Pair<Float, Float>>()
            intervals.forEach { interval ->
                val last = merged.lastOrNull()
                if (last == null || interval.first > last.second + EPS) {
                    merged.add(interval)
                } else {
                    merged[merged.size - 1] = last.first to maxOf(last.second, interval.second)
                }
            }
            var cursor = 0f
            merged.forEach { interval ->
                if (interval.first - cursor > EPS) {
                    addRegion(out, cursor, y0, interval.first, y1, panelWidth, panelHeight, radius)
                }
                if (interval.second > cursor) cursor = interval.second
            }
            if (panelWidth - cursor > EPS) {
                addRegion(out, cursor, y0, panelWidth, y1, panelWidth, panelHeight, radius)
            }
        }
        return out
    }

    /**
     * 单个卡片预览在面板内实际可见的矩形：预览面板本地矩形 ∩ ScrollView 视口矩形 ∩ 面板矩形。
     * 返回 null 表示不可见/面积过小（不参与挖洞与模糊排除）。滚动后视口坐标不随 scrollY 平移，
     * 预览坐标已由 View 父链扣除 ScrollView.scrollY，二者交集才是真正可见区域。
     */
    fun visiblePreviewRect(
        previewLeft: Float,
        previewTop: Float,
        previewRight: Float,
        previewBottom: Float,
        viewportLeft: Float,
        viewportTop: Float,
        viewportRight: Float,
        viewportBottom: Float,
        panelWidth: Float,
        panelHeight: Float,
    ): FloatPanelBlurRegion? {
        if (!previewLeft.isFinite() || !previewTop.isFinite() ||
            !previewRight.isFinite() || !previewBottom.isFinite() ||
            !viewportLeft.isFinite() || !viewportTop.isFinite() ||
            !viewportRight.isFinite() || !viewportBottom.isFinite() ||
            !panelWidth.isFinite() || !panelHeight.isFinite()
        ) {
            return null
        }
        if (panelWidth <= EPS || panelHeight <= EPS) return null
        val left = maxOf(previewLeft, viewportLeft, 0f)
        val top = maxOf(previewTop, viewportTop, 0f)
        val right = minOf(previewRight, viewportRight, panelWidth)
        val bottom = minOf(previewBottom, viewportBottom, panelHeight)
        if (right - left <= 1f || bottom - top <= 1f) return null
        return FloatPanelBlurRegion(left, top, right, bottom)
    }

    /**
     * 把可见预览矩形换算成 SurfaceView 自身局部坐标的裁剪矩形（用于 setClipBounds：
     * SurfaceView 设置圆角后 mDisableAutoClip=true，必须手动按 ScrollView 视口裁剪其独立图层）。
     * 完全不可见返回 null。
     */
    fun localMirrorClipRect(
        previewWidth: Int,
        previewHeight: Int,
        previewLeft: Float,
        previewTop: Float,
        visibleLeft: Float,
        visibleTop: Float,
        visibleRight: Float,
        visibleBottom: Float,
    ): FloatPanelBlurRegion? {
        if (previewWidth <= 0 || previewHeight <= 0) return null
        if (!previewLeft.isFinite() || !previewTop.isFinite() ||
            !visibleLeft.isFinite() || !visibleTop.isFinite() ||
            !visibleRight.isFinite() || !visibleBottom.isFinite()
        ) {
            return null
        }
        val left = (visibleLeft - previewLeft).coerceIn(0f, previewWidth.toFloat())
        val top = (visibleTop - previewTop).coerceIn(0f, previewHeight.toFloat())
        val right = (visibleRight - previewLeft).coerceIn(0f, previewWidth.toFloat())
        val bottom = (visibleBottom - previewTop).coerceIn(0f, previewHeight.toFloat())
        if (right - left <= EPS || bottom - top <= EPS) return null
        return FloatPanelBlurRegion(left, top, right, bottom)
    }

    private fun addRegion(
        out: MutableList<FloatPanelBlurRegion>,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        panelWidth: Float,
        panelHeight: Float,
        radius: Float,
    ) {
        val tl = if (left <= EPS && top <= EPS) radius else 0f
        val tr = if (right >= panelWidth - EPS && top <= EPS) radius else 0f
        val bl = if (left <= EPS && bottom >= panelHeight - EPS) radius else 0f
        val br = if (right >= panelWidth - EPS && bottom >= panelHeight - EPS) radius else 0f
        out.add(
            FloatPanelBlurRegion(
                left = left,
                top = top,
                right = right,
                bottom = bottom,
                cornerRadii = floatArrayOf(tl, tl, tr, tr, bl, bl, br, br),
            ),
        )
    }
}


/**
 * 浮标收纳卡片关闭/清除的纯规则。
 *
 * 卡片三点菜单「关闭」与底部「清除」共用同一套安全门禁，但动作语义不同：
 * - [Mode.CLOSE]（三点菜单「关闭」）：真正结束应用——摘浮标 + removeTask 移除任务并杀进程 +
 *   确认同包同用户无其它任务时 forceStopPackage；移除后短延迟复核，仍在则最多补发一次 removeTask；
 * - [Mode.CLEAR]（底部「清除」）：按系统正常退回后台处理——只解除灵动窗口/贴边浮标收纳关系
 *   （摘浮标/unfloat），保留任务与进程在系统后台/最近任务中正常运行，下次打开为热启动，
 *   不调用 removeTask / forceStopPackage，也不做移除复核。
 *
 * 两者共用门禁与挂机解除：
 * - 只处理有效任务号、非空包名、非负用户号的卡片；任务存在时要求包名/用户一致，
 *   避免误杀其它任务或分身实例；任务不存在（仅剩残留浮标/保活记录）仍允许摘掉浮标；
 * - 模块关闭或锁屏时拒绝执行（面板本应已收起，这里防点击竞态）；
 * - 系统关键包、桌面与模块自身永不处理；
 * - 动作前均按任务号解除该任务的后台挂机/保活关系（挂机记录、pending、放行窗、release 标记；
 *   同包无其它贴边任务时撤销省电与 Hans 豁免），只影响该任务，不影响同包其它任务或其它挂机应用；
 * - forceStopPackage 仅用于关闭语义，且仅当确认同包同用户已无其它任务时才追加，避免误杀其它窗口。
 */
internal object FloatPanelClosePolicy {
    /** 卡片动作语义：关闭=结束任务/停止进程；清除=只摘浮标退回后台、保留任务与进程。 */
    enum class Mode {
        CLOSE,
        CLEAR,
    }

    enum class Reject(val code: String) {
        INVALID_TASK("INVALID_TASK"),
        EMPTY_PACKAGE("EMPTY_PACKAGE"),
        INVALID_USER("INVALID_USER"),
        MODULE_OFF("MODULE_OFF"),
        LOCKED("LOCKED"),
        PROTECTED_PACKAGE("PROTECTED_PACKAGE"),
        PACKAGE_MISMATCH("PACKAGE_MISMATCH"),
        USER_MISMATCH("USER_MISMATCH"),
    }

    /** 移除任务后的复核延迟（毫秒）。 */
    const val REMOVE_RETRY_DELAY_MS = 250L

    /** removeTask 最多发起次数（首次 + 1 次补发）。 */
    const val REMOVE_MAX_ATTEMPTS = 2

    /**
     * 关闭前判定；返回 null 表示允许。
     *
     * taskPackage/taskUserId 为任务此刻的真实值：任务不存在时由调用方传 null/-1。
     * cardUserId 为卡片记录的用户号；任务用户号未知（-1）时按卡片用户号处理。
     */
    fun rejectReason(
        taskId: Int,
        packageName: String,
        cardUserId: Int,
        taskPackage: String?,
        taskUserId: Int,
        moduleActive: Boolean,
        unlocked: Boolean,
        protectedPackages: Set<String>,
    ): Reject? {
        if (taskId <= 0) return Reject.INVALID_TASK
        if (packageName.isBlank()) return Reject.EMPTY_PACKAGE
        if (cardUserId < 0) return Reject.INVALID_USER
        if (!moduleActive) return Reject.MODULE_OFF
        if (!unlocked) return Reject.LOCKED
        if (packageName in protectedPackages) return Reject.PROTECTED_PACKAGE
        if (!taskPackage.isNullOrEmpty() && taskPackage != packageName) {
            return Reject.PACKAGE_MISMATCH
        }
        if (taskUserId >= 0 && taskUserId != cardUserId) return Reject.USER_MISMATCH
        return null
    }

    /** 是否结束任务（removeTask，移除最近任务并杀进程）：仅关闭语义；清除只摘浮标退回后台。 */
    fun shouldRemoveTask(mode: Mode): Boolean = mode == Mode.CLOSE

    /** 是否 forceStopPackage 停止应用进程：仅关闭语义。 */
    fun shouldStopProcess(mode: Mode): Boolean = mode == Mode.CLOSE

    /** 是否在移除任务后复核/补发 removeTask：仅关闭语义。 */
    fun shouldVerifyRemoval(mode: Mode): Boolean = mode == Mode.CLOSE

    /** 动作前是否解除该任务的后台挂机/保活关系（移除挂机记录、pending、放行窗、省电/Hans 豁免）：关闭与清除都需要。 */
    fun shouldReleaseKeepAlive(mode: Mode): Boolean = mode == Mode.CLOSE || mode == Mode.CLEAR

    /** 同包同用户是否已无其它任务：只有明确知道「没有」（false）才追加 forceStopPackage。 */
    fun shouldForceStop(otherTaskExists: Boolean?): Boolean = otherTaskExists == false

    /**
     * 关闭后复核发现任务仍在时是否补发 removeTask。
     *
     * attempt 是已完成的移除发起次数（首次为 1）；最多 [REMOVE_MAX_ATTEMPTS] 次。
     */
    fun shouldRetryRemoval(attempt: Int): Boolean =
        attempt > 0 && attempt < REMOVE_MAX_ATTEMPTS
}


/**
 * 底部「清除」后把任务交还系统正常后台生命周期的纯判定。
 *
 * 清除只摘浮标并解除挂机；但后台挂机期间守卫会拦截 pause/stop（服务端用 fake pause 补完状态，
 * 客户端从未收到 onPause/onStop），因此清除后需要对目标任务的顶层 Activity 补一次系统正常的
 * pause→stop 生命周期交付（让视频/短剧随 onPause/onStop 停止播放，音乐类仍按自身后台策略）。
 * 只作用于目标 taskId，且绝不触碰当前焦点/前台任务、已停止/未附着/正在结束的 Activity。
 */
internal object FloatPanelBackgroundPolicy {
    enum class Action {
        /** 需要向目标任务顶层 Activity 交付系统正常 pause→stop。 */
        DELIVER_PAUSE,

        /** 无需或不应交付（已停止/未附着/正在结束/是当前焦点任务等）。 */
        SKIP,
    }

    /**
     * @param targetTaskId 目标任务号。
     * @param targetFocused 目标任务是否当前焦点任务。
     * @param topResumedTaskId 当前顶层 resumed 任务号；取不到传 -1。
     * @param recordState 目标顶层 ActivityRecord 的状态名（RESUMED/STARTED/PAUSING/PAUSED/…）。
     * @param attachedToProcess ActivityRecord 是否已绑定客户端进程。
     * @param clientStopped 客户端是否已收到 onStop（mAppStopped=true）。
     * @param finishing Activity 是否正在结束。
     */
    fun decide(
        targetTaskId: Int,
        targetFocused: Boolean,
        topResumedTaskId: Int,
        recordState: String?,
        attachedToProcess: Boolean,
        clientStopped: Boolean,
        finishing: Boolean,
    ): Action {
        if (targetTaskId <= 0) return Action.SKIP
        if (targetFocused) return Action.SKIP
        if (topResumedTaskId > 0 && topResumedTaskId == targetTaskId) return Action.SKIP
        if (finishing) return Action.SKIP
        if (!attachedToProcess) return Action.SKIP
        if (clientStopped) return Action.SKIP
        if (recordState in SKIP_STATES) return Action.SKIP
        return Action.DELIVER_PAUSE
    }

    /** 这些状态说明系统已经/正在把 Activity 停止，重复交付会干扰正常收尾。 */
    val SKIP_STATES: Set<String> = setOf("STOPPING", "STOPPED", "DESTROYING", "DESTROYED")

    /** 供日志/诊断说明：目标不该交付时给出原因码，null 表示应交付。 */
    fun skipReason(
        targetTaskId: Int,
        targetFocused: Boolean,
        topResumedTaskId: Int,
        recordState: String?,
        attachedToProcess: Boolean,
        clientStopped: Boolean,
        finishing: Boolean,
    ): String? {
        if (targetTaskId <= 0) return "INVALID_TASK"
        if (targetFocused) return "FOCUSED"
        if (topResumedTaskId > 0 && topResumedTaskId == targetTaskId) return "TOP_RESUMED"
        if (finishing) return "FINISHING"
        if (!attachedToProcess) return "NO_PROCESS"
        if (clientStopped) return "CLIENT_STOPPED"
        if (recordState in SKIP_STATES) return "STATE_" + recordState
        return null
    }
}


/**
 * 灵动窗口「清除」后的卡片排除规则（纯逻辑）。
 *
 * 清除只摘浮标/解除挂机并保留任务与进程，任务仍在最近任务/后台；候选卡片收集必须记住
 * 被清除的任务，避免面板重开/刷新/切前台/转屏时从任务树或保活记录里把它重新当卡片加入。
 * 排除只按任务号 + 包名精确匹配（防止任务号被其它包复用误伤），且只有真实贴边浮标列表
 * 或浮标新增事件（用户重新手动 Dock/再次收成贴边浮标）才能解除排除。
 */
internal object FloatPanelClearedPolicy {
    /** 可以解除「已清除」排除的再次入列事件。 */
    enum class RearmSource {
        /** 任务重新出现在系统贴边浮标列表（真实已 Dock）。 */
        FLOAT_LIST,

        /** 监听器收到浮标新增回调（onFloatHandleViewAdded）。 */
        HANDLE_ADDED,

        /** 仅切前台 / 转屏 / 面板开合刷新：不得解除排除（即使已清除应用被重新打开）。 */
        FOREGROUND,
        ROTATE,
        PANEL_OPEN,
    }

    /** 候选是否命中已清除排除：同 taskId 且同包名才算（taskId 被其它包复用不误伤）。 */
    fun isExcluded(clearedPackage: String?, candidatePackage: String): Boolean =
        clearedPackage != null && clearedPackage == candidatePackage

    /** 只有真实贴边浮标列表或浮标新增事件可以解除排除；切前台/转屏/面板刷新都不解除。 */
    fun shouldRearm(source: RearmSource): Boolean =
        source == RearmSource.FLOAT_LIST || source == RearmSource.HANDLE_ADDED

    /**
     * 任务树补充候选是否纳入：只接纳明确已 Dock（isInFloatingList=true）的任务；
     * 普通不可见/后台/残留 flexible 任务不再作为卡片来源，且已清除任务在未重新入列前不恢复。
     */
    fun shouldIncludeTaskTreeCandidate(inFloatList: Boolean, cleared: Boolean): Boolean =
        inFloatList && !cleared
}


/** 悬浮面板开合动画的单帧状态：translationX 为面板宽度倍数（带方向），alpha 为整体透明度，scale 为整体缩放。 */
internal data class FloatPanelMotionFrame(
    val translationXFraction: Float,
    val alpha: Float,
    val scale: Float = 1f,
)

/**
 * 悬浮面板开合动画规则（纯逻辑，对齐 ColorOS 系统侧边栏的轻快过渡）。
 *
 * - 展开：200ms，cubic-bezier(0.22, 1, 0.36, 1) 轻快减速滑入，从对应侧轻微位移（面板宽度的 14%）+
 *   淡入（0→1）+ 轻微放大（0.97→1），背景模糊半径同步从 0 渐入到目标值；
 * - 收起：200ms，**同一条减速曲线** cubic-bezier(0.22, 1, 0.36, 1)（与展开对称）反向收束：
 *   向浮标所在侧位移 12% + 淡出到 0 + 缩到 0.96，模糊同步渐出到 0，窗口保持不可触摸不吞点击；
 * - 侧别：side=0（左边缘）向 -X 位移，其它（右边缘）向 +X 位移；
 * - 实际时长由调用方乘以系统动画时长缩放；系统关闭动画时直接跳到终态（不调用本帧计算）。
 */
internal object FloatPanelMotionRules {
    /** 展开/收起时长一致（200ms，处于用户要求的 150–200ms 区间），保证开合对称。 */
    const val ENTER_DURATION_MS = 200L
    const val EXIT_DURATION_MS = 200L
    const val ENTER_TRANSLATION_FRACTION = 0.14f
    const val EXIT_TRANSLATION_FRACTION = 0.12f
    const val ENTER_ALPHA_START = 0f
    const val EXIT_ALPHA_END = 0f
    const val ENTER_SCALE_START = 0.97f
    const val EXIT_SCALE_END = 0.96f

    private const val BISECTION_PASSES = 10

    /** 展开进度（0..1）：cubic-bezier(0.22, 1, 0.36, 1) 减速曲线。 */
    fun enterEase(progress: Float): Float =
        cubicBezier(progress.coerceIn(0f, 1f), 0.22f, 1f, 0.36f, 1f)

    /** 收起进度（0..1）：与展开同一条**减速**曲线 cubic-bezier(0.22, 1, 0.36, 1)（开合对称）。 */
    fun exitEase(progress: Float): Float =
        cubicBezier(progress.coerceIn(0f, 1f), 0.22f, 1f, 0.36f, 1f)

    /** 展开帧：progress 0 = 向侧边偏移且透明缩小，1 = 悬浮就位且完全不透明。 */
    fun enterFrame(progress: Float, side: Int): FloatPanelMotionFrame {
        val eased = enterEase(progress)
        val direction = if (side == 0) -1f else 1f
        return FloatPanelMotionFrame(
            translationXFraction = direction * ENTER_TRANSLATION_FRACTION * (1f - eased),
            alpha = ENTER_ALPHA_START + (1f - ENTER_ALPHA_START) * eased,
            scale = ENTER_SCALE_START + (1f - ENTER_SCALE_START) * eased,
        )
    }

    /** 展开时背景模糊半径系数（0..1），与面板滑入/淡入同一条时间线。 */
    fun enterBlurFraction(progress: Float): Float = enterEase(progress)

    /** 收起时背景模糊半径系数（1..0），与面板收束/淡出同一条时间线。 */
    fun exitBlurFraction(progress: Float): Float = 1f - exitEase(progress)

    /** 收起帧：progress 0 = 悬浮就位且不透明，1 = 向同侧收束并淡出。 */
    fun exitFrame(progress: Float, side: Int): FloatPanelMotionFrame {
        val eased = exitEase(progress)
        val direction = if (side == 0) -1f else 1f
        return FloatPanelMotionFrame(
            translationXFraction = direction * EXIT_TRANSLATION_FRACTION * eased,
            alpha = 1f + (EXIT_ALPHA_END - 1f) * eased,
            scale = 1f + (EXIT_SCALE_END - 1f) * eased,
        )
    }

    /** 展开/收起动画总时长（毫秒），受系统动画时长缩放影响，最小 1ms。 */
    fun scaledDurationMs(baseMs: Long, durationScale: Float): Long {
        val scale = if (durationScale.isFinite() && durationScale >= 0f) durationScale else 1f
        return (baseMs * scale).toLong().coerceAtLeast(1L)
    }

    private fun cubicBezier(progress: Float, x1: Float, y1: Float, x2: Float, y2: Float): Float {
        if (progress <= 0f) return 0f
        if (progress >= 1f) return 1f
        var lower = 0f
        var upper = 1f
        var probe = progress
        repeat(BISECTION_PASSES) {
            if (axis(x1, x2, probe) < progress) lower = probe else upper = probe
            probe = (lower + upper) / 2f
        }
        return axis(y1, y2, upper).coerceIn(0f, 1f)
    }

    private fun axis(first: Float, second: Float, at: Float): Float {
        val rest = 1f - at
        return 3f * rest * rest * at * first +
            3f * rest * at * at * second +
            at * at * at
    }
}

/**
 * 面板底部系统资源区（核心负载 / 物理内存 / 交换分区）纯规则：采样解析、百分比计算、逐帧平滑与格式化。
 *
 * CPU：读 /proc/stat 的每个 `cpuN` 核心行，分别按相邻两次采样计算各核
 * busy 增量 / total 增量 × 100%，再对所有实际核心求算术平均（平均负载，不是合计 busy/total）；
 * 无 `cpuN` 核心行时回退聚合 `cpu` 行（单核口径）。首帧无差值、读取失败或时间未推进时返回 null
 * （界面显示 N/A），只显示平均后的一个总百分比，不逐核心展示。界面标签为「核心负载」。
 * 物理内存：解析 /proc/meminfo（MemTotal / MemAvailable，缺失 MemAvailable 时回退 MemFree），
 * 或由 ActivityManager.MemoryInfo 兜底得到已用/总量与占用百分比；显示「物理内存」+「xx% (已用GB)」。
 * 交换分区：解析 /proc/meminfo 的 SwapTotal / SwapFree 计算已用/总量与百分比；总量为 0（无 Swap）
 * 显示 0% (0.0GB) 且不除零；/proc 读取失败回退 ActivityManager.MemoryInfo 时 Swap 不可用显示 N/A。
 * 每帧显示值由 [smoothDisplay] 按实际帧间隔平滑逼近最近采样，供帧回调逐帧刷新。
 */
internal object FloatPanelStatsRules {
    /** 后台采样间隔（毫秒）：状态行数值低延迟更新，同时避免高刷新率下每帧读 proc。 */
    const val SAMPLE_INTERVAL_MS = 200L

    /** 逐帧平滑响应时间（毫秒）：按实际帧间隔收敛，60/120/165Hz 观感一致。 */
    const val SMOOTH_RESPONSE_MS = 140f

    private val WHITESPACE = Regex("\\s+")
    private val GB_BYTES = 1024.0 * 1024.0 * 1024.0

    /** /proc/stat 单核（聚合回退行 id=-1）一次采样的 CPU jiffies 累计。 */
    data class CpuCore(val id: Int, val busy: Long, val total: Long)

    /** 交换分区采样：已用/总字节数（总字节数可为 0，表示设备无 Swap）。 */
    data class SwapInfo(val usedBytes: Long, val totalBytes: Long)

    /** 内存采样：已用/总字节数 + 交换分区采样（null 表示该来源未提供 Swap）。 */
    data class MemInfo(
        val usedBytes: Long,
        val totalBytes: Long,
        val swap: SwapInfo? = null,
    )

    /** 面板状态区使用的不可变快照；null 表示该项不可用（显示 N/A）。 */
    data class Snapshot(
        val cpuPercent: Int? = null,
        val memPercent: Int? = null,
        val memUsedBytes: Long = 0L,
        val memTotalBytes: Long = 0L,
        val swapPercent: Int? = null,
        val swapUsedBytes: Long = 0L,
        val swapTotalBytes: Long = 0L,
    )

    /**
     * 解析 /proc/stat：每个 `cpuN` 核心行各产生一个 [CpuCore]（id=N），不把聚合 `cpu` 行重复叠加；
     * 若没有任何有效核心行则回退聚合 `cpu` 行（id=-1）。guest/guest_nice 已计入 user/nice，不重复累加。
     * 无有效 CPU 行或总 jiffies 非正时返回 null。
     */
    fun parseProcStat(content: String): List<CpuCore>? {
        val cores = ArrayList<CpuCore>()
        var aggregate: CpuCore? = null
        for (raw in content.lineSequence()) {
            val line = raw.trim()
            if (!line.startsWith("cpu")) continue
            val parts = line.split(WHITESPACE)
            if (parts.isEmpty()) continue
            val label = parts[0]
            if (label == "cpu") {
                parseCpuLine(parts)?.let { aggregate = it }
            } else if (label.length > 3 && label.startsWith("cpu")) {
                val id = label.substring(3).toIntOrNull() ?: continue
                val core = parseCpuLine(parts) ?: continue
                cores.add(CpuCore(id = id, busy = core.busy, total = core.total))
            }
        }
        if (cores.isNotEmpty()) return cores
        return aggregate?.let { listOf(it) }
    }

    private fun parseCpuLine(parts: List<String>): CpuCore? {
        // label + user nice system idle 至少 5 项；iowait/irq/softirq/steal 缺省按 0。
        if (parts.size < 5) return null
        fun field(index: Int): Long =
            parts.getOrNull(index)?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
        val user = field(1)
        val nice = field(2)
        val system = field(3)
        val idle = field(4)
        val iowait = field(5)
        val irq = field(6)
        val softirq = field(7)
        val steal = field(8)
        val total = user + nice + system + idle + iowait + irq + softirq + steal
        if (total <= 0L) return null
        val idleAll = idle + iowait
        return CpuCore(id = -1, busy = (total - idleAll).coerceAtLeast(0L), total = total)
    }

    /**
     * 各核平均 CPU 占用百分比（0..100）：对每个核心分别计算相邻两次采样的
     * busy 增量 / total 增量 × 100%，再对所有有效核心求算术平均（核心数以实际 `cpuN` 行为准）。
     * 首帧（previous 为 null）、无有效增量或计数回退返回 null；本时段无增量的离线核心不计入。
     */
    fun cpuPercent(previous: List<CpuCore>?, current: List<CpuCore>?): Int? {
        if (previous.isNullOrEmpty() || current.isNullOrEmpty()) return null
        val previousById = HashMap<Int, CpuCore>(previous.size)
        previous.forEach { previousById[it.id] = it }
        var percentSum = 0.0
        var counted = 0
        for (core in current) {
            val before = previousById[core.id] ?: continue
            val totalDelta = core.total - before.total
            if (totalDelta <= 0L) continue
            val busyDelta = (core.busy - before.busy).coerceIn(0L, totalDelta)
            percentSum += (busyDelta.toDouble() / totalDelta.toDouble()) * 100.0
            counted += 1
        }
        if (counted == 0) return null
        return (percentSum / counted.toDouble()).roundToInt().coerceIn(0, 100)
    }

    /**
     * 解析 /proc/meminfo：MemTotal 与 MemAvailable（kB→字节；缺失 MemAvailable 时回退 MemFree），
     * 同时解析 SwapTotal / SwapFree 计算交换分区已用/总量（两者齐全才产出 [SwapInfo]，可为 0 总量）。
     */
    fun parseMemInfo(content: String): MemInfo? {
        var totalKb = -1L
        var availableKb = -1L
        var freeKb = -1L
        var swapTotalKb = -1L
        var swapFreeKb = -1L
        for (raw in content.lineSequence()) {
            val line = raw.trim()
            val colon = line.indexOf(':')
            if (colon <= 0) continue
            val key = line.substring(0, colon).trim()
            val value =
                line.substring(colon + 1).trim().split(WHITESPACE).firstOrNull()
                    ?.toLongOrNull() ?: continue
            when (key) {
                "MemTotal" -> totalKb = value
                "MemAvailable" -> availableKb = value
                "MemFree" -> freeKb = value
                "SwapTotal" -> swapTotalKb = value
                "SwapFree" -> swapFreeKb = value
            }
        }
        if (totalKb <= 0L) return null
        val available = if (availableKb >= 0L) availableKb else freeKb
        if (available < 0L) return null
        val totalBytes = totalKb * 1024L
        val availableBytes = (available * 1024L).coerceIn(0L, totalBytes)
        val swap =
            if (swapTotalKb >= 0L && swapFreeKb >= 0L) {
                val swapTotalBytes = swapTotalKb * 1024L
                val swapFreeBytes = (swapFreeKb * 1024L).coerceIn(0L, swapTotalBytes)
                SwapInfo(usedBytes = swapTotalBytes - swapFreeBytes, totalBytes = swapTotalBytes)
            } else {
                null
            }
        return MemInfo(
            usedBytes = totalBytes - availableBytes,
            totalBytes = totalBytes,
            swap = swap,
        )
    }

    /** 内存占用百分比（0..100）：已用/总量 × 100；总量非正或已用为负返回 null。 */
    fun memPercent(usedBytes: Long, totalBytes: Long): Int? {
        if (totalBytes <= 0L || usedBytes < 0L) return null
        val used = usedBytes.coerceAtMost(totalBytes)
        return ((used.toDouble() / totalBytes.toDouble()) * 100.0)
            .roundToInt()
            .coerceIn(0, 100)
    }

    /**
     * 交换分区占用百分比（0..100）：总量为 0（设备无 Swap）直接返回 0，绝不除零；
     * 总量/已用非法返回 null；有总量时按已用/总量 × 100 计算并夹取 0..100。
     */
    fun swapPercent(usedBytes: Long, totalBytes: Long): Int? {
        if (totalBytes < 0L || usedBytes < 0L) return null
        if (totalBytes == 0L) return 0
        return memPercent(usedBytes, totalBytes)
    }

    /**
     * 逐帧显示平滑：在 [elapsedMs] 帧间隔内按 [responseMs] 响应时间向目标百分比线性逼近，
     * 结果恒落在 0..100；previous 非法时直接取目标，目标非法时保持 previous。
     */
    fun smoothDisplay(previous: Float, target: Float, elapsedMs: Float, responseMs: Float): Float {
        if (!target.isFinite()) return if (previous.isFinite()) previous.coerceIn(0f, 100f) else 0f
        val goal = target.coerceIn(0f, 100f)
        if (!previous.isFinite()) return goal
        val from = previous.coerceIn(0f, 100f)
        if (responseMs <= 0f || !responseMs.isFinite()) return goal
        val dt = if (elapsedMs.isFinite()) elapsedMs.coerceIn(0f, 1000f) else 0f
        if (dt <= 0f) return from
        val alpha = (dt / responseMs).coerceIn(0f, 1f)
        return (from + (goal - from) * alpha).coerceIn(0f, 100f)
    }

    const val LABEL_CORE = "核心负载"
    const val LABEL_MEMORY = "物理内存"
    const val LABEL_SWAP = "交换分区"

    /** 百分比文本：如「23%」；不可用显示 N/A，数值夹取到 0..100。 */
    fun formatPercent(percent: Int?): String =
        percent?.coerceIn(0, 100)?.let { "$it%" } ?: "N/A"

    /** 物理内存右侧数值：如「68% (10.9GB)」；百分比不可用显示 N/A。 */
    fun formatMemoryValue(memPercent: Int?, usedBytes: Long): String {
        if (memPercent == null) return "N/A"
        return formatPercent(memPercent) + " (" + formatGigabytes(usedBytes) + ")"
    }

    /** 交换分区右侧数值：有 Swap 如「12% (0.8GB)」，无 Swap（总量 0）「0% (0.0GB)」，不可用 N/A。 */
    fun formatSwapValue(swapPercent: Int?, usedBytes: Long, totalBytes: Long): String {
        if (swapPercent == null) return "N/A"
        if (totalBytes <= 0L) return "0% (0.0GB)"
        return formatPercent(swapPercent) + " (" + formatGigabytes(usedBytes) + ")"
    }

    /** 字节数转保留一位小数的 GB（1024^3 进制）：如「10.9GB」「0.0GB」。 */
    fun formatGigabytes(bytes: Long): String {
        if (bytes <= 0L) return "0.0GB"
        return tenthsText(gigabyteTenths(bytes)) + "GB"
    }

    /** 已用字节对应的 0.1GB 刻度，供逐帧刷新门控：仅刻度/百分比变化时才重新格式化并更新文本。 */
    fun gigabyteTenths(bytes: Long): Int {
        if (bytes <= 0L) return 0
        return ((bytes.toDouble() / GB_BYTES) * 10.0).roundToInt().coerceAtLeast(0)
    }

    /**
     * 无障碍合并描述：如「核心负载：23%，物理内存：68% (10.9GB)，交换分区：12% (0.8GB)」。
     */
    fun formatFullStatus(
        corePercent: Int?,
        memPercent: Int?,
        memUsedBytes: Long,
        swapPercent: Int?,
        swapUsedBytes: Long,
        swapTotalBytes: Long,
    ): String {
        return LABEL_CORE + "：" + formatPercent(corePercent) + "，" +
            LABEL_MEMORY + "：" + formatMemoryValue(memPercent, memUsedBytes) + "，" +
            LABEL_SWAP + "：" + formatSwapValue(swapPercent, swapUsedBytes, swapTotalBytes)
    }

    private fun tenthsText(tenths: Int): String = (tenths / 10).toString() + "." + (tenths % 10)
}


