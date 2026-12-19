package io.github.hoerire.free.platform.coloros

import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * 侧边栏客户端共用的串行工作队列。
 *
 * 会话的绑定、解绑、Binder 发送与常驻绑定排在同一条队列上：system_server 主线程不执行远端调用，
 * 同一时刻只有一次跨进程操作在进行，两类绑定不会互相插队。
 *
 * 队列有界，排满时 [execute] 抛出 RejectedExecutionException：并发提交直接判失败，不做无界堆积。
 * 各调用方按场景决定降级方式：会话按传输故障收尾，常驻绑定等待下一次重试。
 */
internal class ColorOsSidebarClientWorker {
    private val executor =
        ThreadPoolExecutor(
            1, 1, 10L, TimeUnit.SECONDS, ArrayBlockingQueue(4),
            { task -> Thread(task, "Free-Sidebar") },
            ThreadPoolExecutor.AbortPolicy(),
        ).apply { allowCoreThreadTimeOut(true) }

    /** 排入一条任务；队列已满时抛出 RejectedExecutionException。 */
    fun execute(task: () -> Unit) {
        executor.execute(task)
    }
}
