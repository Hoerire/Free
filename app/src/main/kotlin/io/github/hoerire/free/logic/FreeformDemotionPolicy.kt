package io.github.hoerire.free.logic

/** 一个可见的普通小窗，供挑选退成迷你窗的候选。 */
internal data class FreeformOrdinaryWindow(
    val taskId: Int,
    val packageName: String?,
    /** 任务所属用户；主应用与分身共用包名，只能靠它区分。 */
    val userId: Int,
)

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
     * @return 候选为空或全部属于被排除的实例时返回 null，此时不退让。
     */
    fun demotionTargetIndex(
        ordinaryWindows: List<FreeformOrdinaryWindow>,
        excludedPackage: String?,
        excludedUserId: Int,
    ): Int? =
        ordinaryWindows
            .withIndex()
            .filter { (_, window) ->
                val sameInstance =
                    !excludedPackage.isNullOrEmpty() &&
                        window.packageName == excludedPackage &&
                        window.userId == excludedUserId
                !sameInstance
            }
            .minByOrNull { (_, window) -> window.taskId }
            ?.index
}
