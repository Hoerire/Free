package io.github.hoerire.free.logic

/** 返回手势切换形态时不执行的原因，同时给出两种日志用的取值。 */
internal enum class FreeformFormReject(
    /** 前置校验返回的拒绝原因。 */
    val blockReason: String,
    /** 执行入口的调试日志码。 */
    val noopCode: String,
) {
    MODULE_OFF("MODULE_OFF", "SYSTEM_PREDICTIVE_BACK_NOOP_MODULE_OFF"),
    ZOOM_INTERACTION_OFF("ZOOM_INTERACTION_OFF", "SYSTEM_PREDICTIVE_BACK_NOOP_ZOOM_INTERACTION_OFF"),
    NO_TASKS("NO_TASKS", "SYSTEM_PREDICTIVE_BACK_NOOP_NO_TASKS"),
    NO_FOCUSED_TASK("NO_FOCUSED_TASK", "SYSTEM_PREDICTIVE_BACK_NOOP_NO_FOCUSED_TASK"),
    NO_PACKAGE("NO_PACKAGE", "SYSTEM_PREDICTIVE_BACK_NOOP_NO_PACKAGE"),
    LAUNCHER("LAUNCHER_TARGET", "SYSTEM_PREDICTIVE_BACK_NOOP_LAUNCHER"),
}

/** 焦点任务要执行的形态切换。 */
internal sealed interface FreeformFormTarget {
    /** 前台全屏任务就地切为普通小窗。 */
    data class ToZoom(val packageName: String, val userId: Int) : FreeformFormTarget

    /** 浮动任务切回全屏。 */
    data class ToFullscreen(val packageName: String) : FreeformFormTarget

    /** 既不是全屏任务也不属于浮动场景（例如分屏）：不动作。 */
    data class Unsupported(val packageName: String, val zoomState: Int) : FreeformFormTarget

    /** 前置条件不满足，不动作。 */
    data class Rejected(val reason: FreeformFormReject) : FreeformFormTarget
}

/**
 * 返回手势「全屏 ↔ 小窗」切换的决策：焦点任务该走哪个系统入口，以及不能执行的原因。
 *
 * 任务形态的判断只依赖注入侧读出的事实。两个调用方共用同一份决策：命中当帧的前置校验
 * 返回原因并取消跟踪，执行入口按同一原因输出调试日志码，两处的判定不会漂移。
 */
internal object FreeformFormSwitchPolicy {
    /** 读取任务树之前的闸门；返回 null 表示可以继续解析焦点任务。 */
    fun switchGateReason(moduleEnabled: Boolean, zoomInteractionActive: Boolean): FreeformFormReject? =
        when {
            !moduleEnabled -> FreeformFormReject.MODULE_OFF
            // 「启用交互」总闸关闭后不再改写小窗行为，形态切换一并放弃。
            !zoomInteractionActive -> FreeformFormReject.ZOOM_INTERACTION_OFF
            else -> null
        }

    /**
     * 焦点任务的切换目标。
     *
     * 桌面上焦点任务往往就是启动器自身：既不是可切小窗的全屏应用，也不该被当成普通目标
     * 切成小窗，因此启动器一律拒绝。
     *
     * 包名为空或属于桌面时读完包名即拒绝，其后的宿主读取都不会发生。
     *
     * @param focusedPackage 焦点任务所属包；读不到时拒绝执行。
     * @param launcherPackages 被当作桌面的包名。
     * @param focusedUserId 焦点任务所属用户。分身与主应用包名相同，切换时按它定位到同一份实例；
     *   焦点任务满足全屏判据时才读取。
     * @param focusedFullscreenTask 焦点任务满足全屏判据，见 [FreeformTaskForm.focusedFullscreen]；
     *   包名通过校验后才读取，入参是焦点任务所属包。
     * @param focusedFlexibleScenario 宿主判定焦点任务属于浮动窗口场景；焦点任务不满足全屏判据时才读取。
     * @param focusedZoomState 焦点任务的 zoom 状态；仅在两种入口都不适用时读取，用于诊断。
     */
    fun target(
        focusedPackage: String?,
        launcherPackages: Collection<String>,
        focusedUserId: () -> Int,
        focusedFullscreenTask: (packageName: String) -> Boolean,
        focusedFlexibleScenario: () -> Boolean,
        focusedZoomState: () -> Int,
    ): FreeformFormTarget =
        when {
            focusedPackage == null -> FreeformFormTarget.Rejected(FreeformFormReject.NO_PACKAGE)
            focusedPackage in launcherPackages -> FreeformFormTarget.Rejected(FreeformFormReject.LAUNCHER)
            focusedFullscreenTask(focusedPackage) -> FreeformFormTarget.ToZoom(focusedPackage, focusedUserId())
            focusedFlexibleScenario() -> FreeformFormTarget.ToFullscreen(focusedPackage)
            else -> FreeformFormTarget.Unsupported(focusedPackage, focusedZoomState())
        }

    /**
     * 执行前的校验：宿主的小窗服务与对应的入口方法是否可用、是否正在播放切换动画。
     *
     * 四项宿主状态按需读取：只有目标对应的入口才会读取它需要的那几项。
     *
     * @param animatingSwitchToZoom 宿主正在播「切到小窗」的动画。此时插入切换会被宿主
     *   判定为状态冲突而丢弃。
     * @return 不能执行的原因；null 表示可以执行。
     */
    fun blockReason(
        target: FreeformFormTarget,
        servicePresent: () -> Boolean,
        animatingSwitchToZoom: () -> Boolean,
        zoomSwitchMethodPresent: () -> Boolean,
        fullscreenMethodPresent: () -> Boolean,
    ): String? =
        when (target) {
            is FreeformFormTarget.Rejected -> target.reason.blockReason
            is FreeformFormTarget.ToZoom ->
                when {
                    !servicePresent() -> "FLEXIBLE_SERVICE_MISSING"
                    animatingSwitchToZoom() -> "SWITCH_ANIMATING"
                    !zoomSwitchMethodPresent() -> "ZOOM_METHOD_MISSING"
                    else -> null
                }
            is FreeformFormTarget.ToFullscreen ->
                when {
                    !servicePresent() -> "FLEXIBLE_SERVICE_MISSING"
                    !fullscreenMethodPresent() -> "FULLSCREEN_METHOD_MISSING"
                    else -> null
                }
            is FreeformFormTarget.Unsupported -> "UNSUPPORTED_FORM_" + target.zoomState
        }
}
