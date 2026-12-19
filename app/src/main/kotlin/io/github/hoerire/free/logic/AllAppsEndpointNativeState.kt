package io.github.hoerire.free.logic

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
