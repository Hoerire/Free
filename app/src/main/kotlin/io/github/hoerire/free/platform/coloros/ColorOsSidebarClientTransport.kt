package io.github.hoerire.free.platform.coloros

import android.os.Handler
import android.os.Message
import android.os.Messenger
import android.os.RemoteException
import java.lang.reflect.InvocationTargetException
import java.util.concurrent.RejectedExecutionException

/**
 * 更多面板会话的跨进程通道：向侧边栏进程发送会话消息，并接收侧边栏的回复。
 *
 * 发送一律经 [dispatchOnWorker] 排到串行工作队列，执行前确认尝试仍然存活：
 * 尝试收尾后，队列里残留的任务不再发出。
 * 任务提交失败与任务内异常折算成同一种传输故障交给 [onFault]，调用方无需区分排队失败与远端失败。
 */
internal class ColorOsSidebarClientTransport(
    handler: Handler,
    private val worker: ColorOsSidebarClientWorker,
    private val failures: ColorOsSidebarClientFailureLog,
    private val onReply: (Message) -> Boolean,
    private val onFault: (ColorOsSidebarClientAttempt, Exception) -> Unit,
) {
    /** 回复的接收端；回复在 Handler 线程上处理，与会话状态机的其余部分同线程。 */
    private val responder = Messenger(Handler(handler.looper) { message -> onReply(message) })

    /**
     * 向侧边栏发送一条会话消息。
     *
     * 消息的截止时刻取提交时的值：任务排队期间会话阶段可能变化，消息必须对应发起发送时的会话状态。
     */
    fun transmit(attempt: ColorOsSidebarClientAttempt, what: Int) {
        val endpoint = attempt.endpoint ?: return
        val deadline = attempt.handshake.deadline
        dispatchOnWorker(attempt) {
            if (attempt.alive.get()) {
                endpoint.send(
                    SidebarProtocol.message(what, attempt.handshake.id, deadline, attempt.targetUid, responder),
                )
            }
        }
    }

    /**
     * 工作队列的统一入口：任务提交失败和任务内异常折算成同一种传输故障，
     * 调用方无需区分排队失败与远端失败。
     */
    fun dispatchOnWorker(attempt: ColorOsSidebarClientAttempt, block: () -> Unit) {
        try {
            worker.execute {
                if (!attempt.alive.get()) return@execute
                guardTransport(attempt, block)
            }
        } catch (caught: RejectedExecutionException) {
            onFault(attempt, caught)
        }
    }

    private fun guardTransport(attempt: ColorOsSidebarClientAttempt, block: () -> Unit) {
        try {
            block()
        } catch (caught: ReflectiveOperationException) {
            // 反射目标抛出 Error 说明 system_server 自身异常，必须原样上抛，不得捕获后丢弃。
            val cause = (caught as? InvocationTargetException)?.cause
            if (cause is Error) throw cause
            onFault(attempt, caught)
        } catch (caught: RemoteException) {
            onFault(attempt, caught)
        } catch (caught: RuntimeException) {
            onFault(attempt, caught)
        }
    }
}
