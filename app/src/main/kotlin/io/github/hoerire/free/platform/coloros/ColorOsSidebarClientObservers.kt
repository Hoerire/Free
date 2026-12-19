package io.github.hoerire.free.platform.coloros

import android.content.BroadcastReceiver
import android.content.ComponentCallbacks
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.hardware.display.DisplayManager
import android.os.Handler
import android.view.Display

/**
 * 更多面板会话期间的环境监听及其注销。
 *
 * 会话从准备到面板关闭期间，息屏、切换用户、配置变化、默认显示屏被移除或旋转都会让面板
 * 落在不再适用的显示环境里，因此这些事件一律使当前尝试失效（由调用方取消会话）。
 * 三项监听按广播、组件回调、显示监听的顺序注册，并逐项记录注册结果：
 * 注册中途抛出异常时，收尾只注销已经注册成功的项。
 */
internal class ColorOsSidebarClientObservers(
    private val context: Context,
    private val displayManager: DisplayManager,
    private val handler: Handler,
    private val failures: ColorOsSidebarClientFailureLog,
    private val onInvalidate: () -> Unit,
) : ComponentCallbacks, DisplayManager.DisplayListener {
    private var watchingBroadcasts = false
    private var watchingComponents = false
    private var watchingDisplay = false

    /** 开始监听时默认显示屏的旋转方向；之后的方向与之不同即视为环境变化。 */
    private val rotationAtWatch = displayManager.getDisplay(Display.DEFAULT_DISPLAY)?.rotation

    private val broadcastReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) = invalidate()
    }

    /** 注册广播（息屏、切换用户）、组件回调与显示监听；显示监听的回调经 Handler 执行。 */
    fun start() {
        context.registerReceiver(
            broadcastReceiver,
            IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(SidebarProtocol.ACTION_USER_SWITCHED)
            },
            Context.RECEIVER_NOT_EXPORTED,
        )
        watchingBroadcasts = true
        context.registerComponentCallbacks(this)
        watchingComponents = true
        displayManager.registerDisplayListener(this, handler)
        watchingDisplay = true
    }

    /** 注销已注册成功的监听；注销失败只记日志，不中断收尾。 */
    fun stop() {
        if (watchingBroadcasts) {
            watchingBroadcasts = false
            failures.quietly("SIDEBAR_RECEIVER_REMOVE_FAILED") { context.unregisterReceiver(broadcastReceiver) }
        }
        if (watchingComponents) {
            watchingComponents = false
            failures.quietly("SIDEBAR_CONFIGURATION_LISTENER_REMOVE_FAILED") { context.unregisterComponentCallbacks(this) }
        }
        if (watchingDisplay) {
            watchingDisplay = false
            failures.quietly("SIDEBAR_DISPLAY_LISTENER_REMOVE_FAILED") { displayManager.unregisterDisplayListener(this) }
        }
    }

    private fun invalidate() {
        onInvalidate()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        invalidate()
    }

    @Suppress("OVERRIDE_DEPRECATION")
    override fun onLowMemory() {
        Unit
    }

    override fun onDisplayAdded(displayId: Int) {
        // 新增显示不影响本次会话。
    }

    override fun onDisplayRemoved(displayId: Int) {
        if (displayId == Display.DEFAULT_DISPLAY) invalidate()
    }

    override fun onDisplayChanged(displayId: Int) {
        if (displayId != Display.DEFAULT_DISPLAY) return
        val currentRotation = displayManager.getDisplay(displayId)?.rotation
        if (currentRotation != rotationAtWatch) invalidate()
    }
}
