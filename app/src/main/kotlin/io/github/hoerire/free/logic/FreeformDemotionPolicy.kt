package io.github.hoerire.free.logic

/**
 * 一个可见的普通小窗，供挑选退成迷你窗的候选。
 *
 * 三项宿主读取经 lambda 按需求值：没有要排除的实例时不读包名与用户，包名不同的窗口不读用户，
 * 属于被排除实例的窗口不读任务编号；读到的值在同一轮判定内复用。
 *
 * @param readTaskId 任务编号，用来挑出最旧的一个。
 * @param readPackageName 任务所属包。
 * @param readUserId 任务所属用户；主应用与分身共用包名，只能靠它区分。
 */
internal class FreeformOrdinaryWindow(
    private val readTaskId: () -> Int,
    private val readPackageName: () -> String?,
    private val readUserId: () -> Int,
) {
    /** 任务编号。 */
    val taskId: Int by lazy(LazyThreadSafetyMode.NONE) { readTaskId() }

    /** 任务所属包。 */
    val packageName: String? by lazy(LazyThreadSafetyMode.NONE) { readPackageName() }

    /** 任务所属用户。 */
    val userId: Int by lazy(LazyThreadSafetyMode.NONE) { readUserId() }

    /**
     * 是否属于气泡所在的实例：包名与用户都相同。
     *
     * 排除的包名为空时不排除任何窗口，包名与用户都不读取；包名不同时不读取用户。
     */
    fun belongsToInstance(excludedPackage: String?, excludedUserId: Int): Boolean =
        !excludedPackage.isNullOrEmpty() && packageName == excludedPackage && userId == excludedUserId
}

/**
 * 气泡点开新小窗时的退让决策：小窗数量已满时，把最旧的一个普通小窗退成迷你窗。
 *
 * 迷你窗不占「小窗数量」额度，旧窗口因此得以保留，新窗口也能正常开成小窗。
 */
internal object FreeformDemotionPolicy {
    /** 是否需要退让：总闸开启，且可见的普通小窗数量已经达到上限。 */
    fun isQuotaFull(
        zoomInteractionActive: Boolean,
        ordinaryWindowCount: Int,
        maxWindowCount: Int,
    ): Boolean = zoomInteractionActive && ordinaryWindowCount >= maxWindowCount

    /**
     * 要退成迷你窗的窗口在候选中的下标：任务编号最小的一个。
     *
     * 气泡所属的实例自己已经有普通小窗时，这次是前置它而不是新开，不能把它缩小；
     * 主应用与分身共用包名，必须连用户一起比较，否则会缩小另一个实例的窗口。
     *
     * 候选的宿主读取按需求值：先逐个判断是否属于被排除的实例，再对留下的候选读取任务编号。
     *
     * @return 候选为空或全部属于被排除的实例时返回 null，此时不退让。
     */
    fun demotionTargetIndex(
        ordinaryWindows: List<FreeformOrdinaryWindow>,
        excludedPackage: String?,
        excludedUserId: Int,
    ): Int? =
        ordinaryWindows
            .withIndex()
            .filter { (_, window) -> !window.belongsToInstance(excludedPackage, excludedUserId) }
            .minByOrNull { (_, window) -> window.taskId }
            ?.index
}
