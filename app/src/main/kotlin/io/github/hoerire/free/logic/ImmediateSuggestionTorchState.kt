package io.github.hoerire.free.logic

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
