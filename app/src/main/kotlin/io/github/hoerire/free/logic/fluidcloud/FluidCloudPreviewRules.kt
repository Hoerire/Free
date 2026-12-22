package io.github.hoerire.free.logic.fluidcloud

// 灵动通知：给气泡内容卡让位的纯规则——哪些通知算「同一身份」，以及通知到达时是否因为内容卡而不显示胶囊。

/**
 * 灵动通知给气泡内容卡让位的规则（纯规则，不依赖 Android）。
 *
 * 口径与滚动通知给内容卡让位完全相同：
 * - 内容卡正在展示时，同一应用、同一用户的通知不显示；别的应用不受影响，
 *   同一应用的另一个用户（分身）也不受影响；
 * - 通知到达时，如果气泡内容卡会为这条通知展示，就不显示胶囊：免得胶囊先出现、
 *   随即又被内容卡顶掉。
 */
internal object FluidCloudPreviewRules {
    /**
     * 两个身份是否属于同一应用、同一用户。
     *
     * 主应用与分身是同包名的两个用户，只比包名会把分身的内容卡当成主应用的。
     *
     * @param packageName 正在展示的内容卡所属的应用包名。
     * @param userId 它所属的用户。
     * @param candidatePackageName 待判定的通知所属的应用包名。
     * @param candidateUserId 它所属的用户。
     */
    fun sameApp(
        packageName: String,
        userId: Int,
        candidatePackageName: String,
        candidateUserId: Int,
    ): Boolean = packageName == candidatePackageName && userId == candidateUserId

    /**
     * 通知到达时，是否因为「它自己的内容卡会展示」而不显示胶囊。
     *
     * 内容卡只来自气泡通知：气泡通知不接管这条通知，或者气泡协调器根本没有在运行时，
     * 不会出现内容卡，胶囊照常显示，也不去读取内容卡的状态。
     *
     * @param bubbleHandles 气泡通知是否会接管这条通知（以气泡呈现）。
     * @param coordinatorRunning 气泡协调器是否已经在运行；没有运行时不会出现内容卡。
     * @param cardWillShow 内容卡是否会为这条通知展示；只在前两项都成立时才读取。
     */
    fun skipForOwnCard(
        bubbleHandles: Boolean,
        coordinatorRunning: Boolean,
        cardWillShow: () -> Boolean,
    ): Boolean {
        if (!bubbleHandles || !coordinatorRunning) return false
        return cardWillShow()
    }
}
