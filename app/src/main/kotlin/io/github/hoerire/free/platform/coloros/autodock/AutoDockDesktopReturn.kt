package io.github.hoerire.free.platform.coloros.autodock

import android.os.SystemClock
import io.github.hoerire.free.logic.window.AutoDockDesktopReturnPermits

/**
 * 桌面图标的明确恢复操作：只向命中的自动贴边任务打开短时放行窗。
 *
 * 放行窗状态与判定在 logic/window/WindowRules.kt，这里只提供基于开机时钟的访问入口；
 * 与应用自行启动 Activity 的保活拦截分开，绝不按包名放行整个进程或其它浮标。
 */
internal object AutoDockDesktopReturn {

    /** 自动贴边任务记录与桌面恢复限定在微信；其它应用不参与桌面恢复。 */
    const val WECHAT = "com.tencent.mm"

    private val permits = AutoDockDesktopReturnPermits()

    fun permit(taskId: Int): Long = permits.permit(taskId, SystemClock.uptimeMillis())

    fun isPermitted(taskId: Int): Boolean = permits.isPermitted(taskId, SystemClock.uptimeMillis())

    fun isCurrent(taskId: Int, permit: Long): Boolean =
        permits.isCurrent(taskId, permit, SystemClock.uptimeMillis())

    fun clear(taskId: Int, permit: Long) = permits.clear(taskId, permit)
}
