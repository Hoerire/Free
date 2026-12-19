package io.github.hoerire.free.bubble

import android.content.Context
import android.graphics.drawable.Drawable
import android.hardware.camera2.CameraManager
import android.os.Handler
import io.github.hoerire.free.logic.ImmediateSuggestionTorchState
import io.github.hoerire.free.logic.ImmediateSuggestionTorchStep
import io.github.hoerire.free.logic.ImmediateSuggestionTriggerRules
import io.github.hoerire.free.logic.ImmediateSuggestionTypes

/**
 * 「打开手电」场景：手电筒持续开启时弹出关闭入口，最后一个摄像头关灯时撤回。
 *
 * 触发条件在 logic/ImmediateSuggestionTriggerRules.torchSuggestionAllowed，计时与撤回条件在
 * logic/ImmediateSuggestionTorchState；本类只注册手电筒状态回调、在主线程延时投递并执行关灯。
 *
 * @param host 即时建议控制器的宿主接口：读开关与前台应用、展示与撤回建议、记录日志。
 * @param handler 主线程 Handler：回调注册与延时投递共用同一个实例，撤销延时按回调对象身份进行。
 * @param cameraManager 宿主的手电筒服务；取不到时不注册回调，关灯动作也不执行。
 */
internal class ImmediateSuggestionTorch(
    private val context: Context,
    private val host: ImmediateSuggestionController.Host,
    private val handler: Handler,
    cameraManager: CameraManager?,
) {
    private val cameras: CameraManager? = cameraManager
    private val state = ImmediateSuggestionTorchState()

    /** 稳定对象：手电筒延时回调要按身份 removeCallbacks。 */
    private val suggestionAction = Runnable { showSuggestionIfNeeded() }

    private val torchCallback: CameraManager.TorchCallback = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
            when (state.onTorchModeChanged(cameraId, enabled)) {
                ImmediateSuggestionTorchStep.ScheduleSuggestion -> {
                    handler.removeCallbacks(suggestionAction)
                    handler.postDelayed(suggestionAction, TORCH_DELAY_MS)
                }

                ImmediateSuggestionTorchStep.DismissSuggestion -> {
                    handler.removeCallbacks(suggestionAction)
                    host.dismissSuggestion(ImmediateSuggestionTypes.FLASHLIGHT)
                }

                ImmediateSuggestionTorchStep.Unchanged -> Unit
            }
        }
    }

    /** 注册手电筒状态回调；注册失败只记录日志，不影响其它场景的注册。 */
    fun register() {
        try {
            cameras?.registerTorchCallback(torchCallback, handler)
        } catch (error: Throwable) {
            host.logSuggestion("torch callback registration failed", error)
        }
    }

    private fun showSuggestionIfNeeded() {
        val allowed =
            ImmediateSuggestionTriggerRules.torchSuggestionAllowed(
                isEnabled = { host.isSuggestionEnabled(ImmediateSuggestionTypes.FLASHLIGHT) },
                torchActive = { state.activeCameraIds.isNotEmpty() },
                foregroundPackage = { host.getForegroundPackage() },
            )
        if (!allowed) return
        val icon: Drawable = MaterialSuggestionIcon(MaterialSuggestionIcon.FLASHLIGHT)
        host.showSuggestion(
            ImmediateSuggestionController.Suggestion(
                ImmediateSuggestionTypes.FLASHLIGHT, context.packageName, icon, null,
                "关闭手电筒", "手电筒已持续开启，点击立即关闭",
                // 手电筒持续开启期间气泡常驻：仅在关灯（或用户关闭）时收回。
                { turnOffTorch() }, ImmediateSuggestionTypes.KEEP_UNTIL_DISMISSED,
            ),
        )
    }

    /** 关闭所有仍处于手电筒开启状态的摄像头；单个摄像头失败只记录日志，其余摄像头继续关闭。 */
    private fun turnOffTorch() {
        val cameras = cameras ?: return
        for (cameraId in HashSet(state.activeCameraIds)) {
            try {
                cameras.setTorchMode(cameraId, false)
            } catch (error: Throwable) {
                host.logSuggestion("unable to turn off torch " + cameraId, error)
            }
        }
    }

    private companion object {
        /** 手电筒开启后到弹出建议的延时（毫秒）。 */
        const val TORCH_DELAY_MS = 5_000L
    }
}
