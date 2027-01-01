package io.github.hoerire.free.logic.window

/**
 * 贴边浮标生成时的初始位置规则（纯逻辑，不读系统状态）。
 *
 * 用户要求（beta52 修正后）：
 * - 有历史位置（用户拖动过 / 上次落点）时，重新收起小窗要回到**原来的位置**，
 *   绝不使用「点击窗外那一点」或「小窗窗口位置」推导出来的纵坐标；
 * - 只有从来没有历史位置（首次生成）时才无条件垂直居中。
 *
 * 实现口径：纵向优先级 = 宿主记忆点（mRememberPoint，拖动/上次落点会更新）> 屏幕垂直中点；
 * 只作用于生成/收起的这一刻，之后拖动改的位置由系统自己更新并沿用。
 *
 * 坐标系与宿主 FloatHandleView / FloatHandleController 一致：
 * - 贴边浮标窗口铺满屏幕，容器位置用 translationX/Y 表示（左上角像素）。
 * - 纵向比例 scaleY 的语义是「容器中心 / 屏高」：系统位置公式为
 *   y = (int)(screenHeight * scaleY) - containerHeight / 2。
 * - 生成时把 scaleY 设为 0.5f（屏幕正中），位置即
 *   top = screenHeight / 2 - containerHeight / 2。
 * - 横向仍按贴边侧：左贴边 left = -screenMargin，右贴边
 *   left = screenWidth + screenMargin - containerWidth（与系统 computeCurrentPosition 一致）。
 */
internal object FloatHandleCenterRules {
    /** 左贴边侧（宿主 FloatHandleInfo.LEFT_SIDE）。 */
    const val LEFT_SIDE = 0

    /** 生成时写入的纵向比例：容器中心落在屏幕垂直中点（系统位置公式下恒为居中）。 */
    const val CENTER_SCALE_Y = 0.5f

    /**
     * 生成时居中的位置。
     *
     * @property left 容器左边缘 translationX。
     * @property top 容器顶边 translationY。
     * @property rememberY 记忆点纵坐标（容器中心 = screenHeight / 2）。
     * @property scaleY 写入浮标信息的纵向比例。
     */
    data class CenterPosition(
        val left: Int,
        val top: Int,
        val rememberY: Int,
        val scaleY: Float,
    )

    /** 位置来源：小窗→浮标收起路径上的待恢复位置。 */
    const val SOURCE_PENDING_RESTORE = "restore"

    /** 位置来源：模块记录的上一次浮标位置（用户拖动过 / 上次落点）。 */
    const val SOURCE_LAST_HANDLE = "last"

    /** 位置来源：首次生成，没有任何历史位置 → 垂直居中。 */
    const val SOURCE_FIRST_GENERATE = "first"

    /**
     * 解析后的浮标纵向位置（容器中心 y，px）。
     *
     * @property y 容器中心纵坐标。
     * @property source 来源，见 [SOURCE_PENDING_RESTORE] / [SOURCE_LAST_HANDLE] /
     *   [SOURCE_FIRST_GENERATE]；只用于日志与诊断。
     */
    data class TargetY(
        val y: Int,
        val source: String,
    )

    /** 该来源是否表示「首次生成」（必须垂直居中）。 */
    fun isFirstGenerate(source: String): Boolean = source == SOURCE_FIRST_GENERATE

    /** 纵坐标是否可用：必须落在屏内且非 0（0 是宿主未初始化值）。 */
    fun isUsableY(y: Int?, screenHeight: Int): Boolean =
        y != null && screenHeight > 0 && y > 0 && y < screenHeight

    /**
     * 决定本次浮标纵向位置（容器中心 y），按场景区分：
     *
     * 1. [pendingRestoreY] 存在（只在小窗→浮标的收起路径上设置，说明这次是点窗外收起小窗）
     *    → 用它，浮标回到收起前的位置；
     * 2. 否则 [lastHandleY]（模块自己记录的上一次浮标位置：用户拖动过、或上次落点）
     *    → 用它；
     * 3. 否则首次生成 → 屏幕垂直中点。
     *
     * 宿主自己的 rememberPoint **不参与判断**：首次收成浮标时宿主可能残留上次小窗的位置，
     * 依赖它就会把首次生成带到底部。
     *
     * @param pendingRestoreY 收起路径待恢复的纵向中心（null 表示这次不是收起路径）。
     * @param lastHandleY 模块记录的上一次浮标纵向中心（null 表示从未有过浮标）。
     * @param screenHeight 当前屏幕高度（px）。
     */
    fun resolveTargetY(
        pendingRestoreY: Int?,
        lastHandleY: Int?,
        screenHeight: Int,
    ): TargetY {
        val center = (screenHeight / 2).coerceAtLeast(0)
        if (isUsableY(pendingRestoreY, screenHeight)) {
            return TargetY(pendingRestoreY as Int, SOURCE_PENDING_RESTORE)
        }
        if (isUsableY(lastHandleY, screenHeight)) {
            return TargetY(lastHandleY as Int, SOURCE_LAST_HANDLE)
        }
        return TargetY(center, SOURCE_FIRST_GENERATE)
    }

    /**
     * 计算生成时的居中位置；屏幕/容器尺寸无效时返回 null（调用方放弃改写）。
     *
     * @param side 贴边侧（0 左 / 其它右）。
     * @param screenWidth 当前屏幕宽度（px）。
     * @param screenHeight 当前屏幕高度（px）。
     * @param screenMargin 贴边时容器伸出屏幕边缘的边距（getHandleViewScreenMargin）。
     * @param containerWidth 浮标容器宽度（px）。
     * @param containerHeight 浮标容器高度（px）。
     * @param rememberY 调用方解析后的纵向中心（[resolveTargetY] 的结果）；null 表示垂直居中。
     */
    fun centerPosition(
        side: Int,
        screenWidth: Int,
        screenHeight: Int,
        screenMargin: Int,
        containerWidth: Int,
        containerHeight: Int,
        rememberY: Int? = null,
    ): CenterPosition? {
        if (screenWidth <= 0 || screenHeight <= 0 || containerWidth <= 0 || containerHeight <= 0) {
            return null
        }
        val targetY =
            if (isUsableY(rememberY, screenHeight)) rememberY as Int else screenHeight / 2
        val left =
            if (side == LEFT_SIDE) -screenMargin else screenWidth + screenMargin - containerWidth
        // 居中时纵向比例恒为 0.5f；有记忆点时比例 = 记忆点 / 屏高（宿主 scaleY 语义）。
        val scaleY =
            if (targetY == screenHeight / 2) CENTER_SCALE_Y else targetY.toFloat() / screenHeight
        return CenterPosition(
            left = left,
            top = (targetY - containerHeight / 2)
                .coerceIn(0, maxOf(0, screenHeight - containerHeight)),
            rememberY = targetY,
            scaleY = scaleY,
        )
    }
}
