package io.github.hoerire.free.bubble

import android.content.Context
import android.os.Handler
import io.github.hoerire.free.logic.BubbleInstallRetryRules
import io.github.libxposed.api.XposedModule

/**
 * 气泡通知挂钩的安装：通知管线与「接管横幅」。
 *
 * 两项按同一口径重试：插件类加载器可能晚于 Application.onCreate 就绪，类加载的瞬时失败若不重试，
 * 通知管线或通知横幅接管会静默缺失到进程重启。安装成功的项不重复安装；重试决策见
 * [BubbleInstallRetryRules]。
 *
 * @param module libxposed 模块实例，挂钩经它安装。
 * @param context 被注入进程（SystemUI）的上下文。
 * @param handler 主线程 Handler；重试经它投递。
 * @param sink 通知事件的接收方；通知管线把宿主回调投递到主线程后转交给它。
 * @param settings 协调器的设置快照；每次读取都取最新值。
 * @param log 日志出口。
 */
internal class BubbleCoordinatorInstaller(
    private val module: XposedModule,
    private val context: Context,
    private val handler: Handler,
    private val sink: BubblePipeline.Sink,
    private val settings: () -> BubbleSettings,
    private val log: (code: String, throwable: Throwable?) -> Unit,
) {
    private var pipelineInstalled = false
    private var pipelineAttempts = 0
    private var headsUpGate: BubbleHeadsUpGate? = null
    private var headsUpAttempts = 0

    /** 安装通知管线；一个挂钩都没有装上时重试，超过 [BubbleInstallRetryRules.MAX_RETRIES] 次后放弃。 */
    fun installPipeline(classLoader: ClassLoader) {
        if (pipelineInstalled) return
        val count = runCatching {
            BubblePipeline(module, handler, log).install(classLoader, sink)
        }.getOrDefault(0)
        val step = BubbleInstallRetryRules.next(count, pipelineAttempts)
        when (step.action) {
            BubbleInstallRetryRules.Action.INSTALLED -> pipelineInstalled = true
            BubbleInstallRetryRules.Action.GIVE_UP -> log("BUBBLE_PIPELINE_UNAVAILABLE", null)
            BubbleInstallRetryRules.Action.RETRY -> {
                pipelineAttempts = step.retries
                handler.postDelayed({ installPipeline(classLoader) }, step.delayMs)
            }
        }
    }

    /** 安装「接管横幅」；一个挂钩都没有装上时按 [installPipeline] 的口径重试。 */
    fun installHeadsUp(classLoader: ClassLoader) {
        if (headsUpGate != null) return
        val gate = BubbleHeadsUpGate(module, context, settings, log)
        val count = gate.install(classLoader)
        val step = BubbleInstallRetryRules.next(count, headsUpAttempts)
        when (step.action) {
            BubbleInstallRetryRules.Action.INSTALLED -> headsUpGate = gate
            BubbleInstallRetryRules.Action.GIVE_UP -> log("BUBBLE_HEADSUP_UNAVAILABLE", null)
            BubbleInstallRetryRules.Action.RETRY -> {
                headsUpAttempts = step.retries
                handler.postDelayed({ installHeadsUp(classLoader) }, step.delayMs)
            }
        }
    }
}
