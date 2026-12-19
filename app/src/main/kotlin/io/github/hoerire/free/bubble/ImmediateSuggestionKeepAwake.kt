package io.github.hoerire.free.bubble

import android.content.Context
import io.github.hoerire.free.logic.ImmediateSuggestionTypes

/**
 * 「保持常亮」建议接入即时建议通路的适配。
 *
 * 半暗检测、保持常亮与建议冷却都在 [PreSleepKeepAwakeController]；本类只把它的结果接到与其它场景相同的
 * 建议通路上，并把开关与用户划掉两件事转告给它。
 *
 * @param host 即时建议控制器的宿主接口：读开关、展示与撤回建议、记录日志。
 */
internal class ImmediateSuggestionKeepAwake(
    context: Context,
    private val host: ImmediateSuggestionController.Host,
) {
    private val controller =
        PreSleepKeepAwakeController(
            context,
            object : PreSleepKeepAwakeController.Host {
                override fun isEnabled(): Boolean =
                    host.isSuggestionEnabled(ImmediateSuggestionTypes.KEEP_AWAKE)

                override fun foregroundPackage(): String? = host.getForegroundPackage()

                override fun showKeepAwakeSuggestion(engage: () -> Unit) {
                    host.showSuggestion(
                        ImmediateSuggestionController.Suggestion(
                            ImmediateSuggestionTypes.KEEP_AWAKE,
                            context.packageName,
                            MaterialSuggestionIcon(MaterialSuggestionIcon.KEEP_AWAKE),
                            null,
                            "保持常亮",
                            "屏幕即将变暗，点击保持常亮",
                            engage,
                            // 0 = 跟随「气泡停留」设置：停留多久由用户定，到时自己消失。
                            ImmediateSuggestionTypes.USE_BUBBLE_TIMEOUT,
                        ),
                    )
                }

                override fun dismissSuggestion(id: String) {
                    host.dismissSuggestion(id)
                }

                override fun log(code: String, error: Throwable?) {
                    host.logSuggestion(code, error)
                }
            },
        )

    /** 「保持常亮」建议跟随自己的开关：总开关或该项关闭时立即停止半暗检测，不留常亮窗口与锁。 */
    fun syncEnabled() {
        controller.setEnabled(host.isSuggestionEnabled(ImmediateSuggestionTypes.KEEP_AWAKE))
    }

    /** 用户亲手划掉建议气泡：冷却在下一轮变暗起点解除，下一轮变暗照常再弹。 */
    fun onSuggestionDismissedByUser() {
        controller.onSuggestionDismissedByUser()
    }
}
