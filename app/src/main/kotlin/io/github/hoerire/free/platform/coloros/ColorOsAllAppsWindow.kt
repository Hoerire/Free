package io.github.hoerire.free.platform.coloros

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ComponentCallbacks
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.Insets
import android.graphics.PixelFormat
import android.os.Handler
import android.os.SystemClock
import android.os.UserManager
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewTreeObserver
import android.view.WindowInsets
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import androidx.core.view.isNotEmpty
import io.github.hoerire.free.config.ColorOsSystemSettings
import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.logic.AllAppsEndpointGate
import io.github.hoerire.free.runtime.ModuleEnvironmentState
import io.github.hoerire.free.runtime.ProcessConfiguration
import io.github.hoerire.free.window.AllAppsPanelGeometry
import io.github.hoerire.free.window.AllAppsPanelMotion

/**
 * 「全部应用」面板的独立窗口：只承载本次新建的内容，不挂接侧栏父视图，也不碰它的状态机。
 *
 * 生命周期收在 [Stage] 一个变量里：拆成 attached/closed/exiting/entering 四个布尔的话，
 * 组合出来的一半是非法状态（例如「已经销毁但仍在场」），只能靠调用顺序保证不自相矛盾；
 * 单一变量下每一步只允许一条转移边，动画期间也只有一个读者。
 */
internal class ColorOsAllAppsWindow(
    private val context: Context,
    val content: ColorOsAllAppsContent,
    private val onShown: () -> Unit,
    private val onClosed: () -> Unit,
    private val onExitStarted: () -> Unit,
    private val beforeTool: (() -> Unit) -> Unit,
    private val onFailure: (Exception) -> Unit,
) {
    /** Pending=已创建、首帧未提交；Entering/Open=入场中/已就位；Leaving=退场中；Disposed=已销毁。 */
    private enum class Stage { Pending, Entering, Open, Leaving, Disposed }

    private val windowManager = context.getSystemService(WindowManager::class.java)
    private val reservedInsets = WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
    private val initialMetrics = windowManager.currentWindowMetrics
    private val initialSafe = initialMetrics.windowInsets.getInsets(reservedInsets)
    private val panel = content.createCard(initialMetrics.bounds.width(), initialMetrics.bounds.height())
    private val panelSize = content.dimensions()
    private val layoutMode = content.mode()
    private val startsOnLeft = content.leftSide()

    private var stage = Stage.Pending
    private var added = false
    private var announced = false
    private var queuedAction: (() -> Unit)? = null
    private var animationClock = 0L
    private var durationScale = 1f
    private var hostInsets: WindowInsets? = null
    private var backDispatcher: OnBackInvokedDispatcher? = null

    private val backCallback = OnBackInvokedCallback { navigateBack() }
    private val frameJob = Runnable { renderFrame() }
    private val idleJob = Runnable { dismiss() }
    private val firstFrameProbe = ViewTreeObserver.OnPreDrawListener { settleFirstFrame() }

    private val root = object : FrameLayout(context) {
        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            // 入场/退场期间一律丢弃触摸：此时面板的可见位置与命中区不一致。
            if (stage != Stage.Open) return true
            resetTimeout()
            return super.dispatchTouchEvent(event)
        }

        override fun dispatchKeyEvent(event: KeyEvent): Boolean {
            if (event.keyCode != KeyEvent.KEYCODE_BACK) return super.dispatchKeyEvent(event)
            if (event.action == KeyEvent.ACTION_UP) navigateBack()
            return true
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            // 优先走 Android 13 的返回回调；拿不到的分发器说明该系统版本只能靠按键事件。
            findOnBackInvokedDispatcher()?.let { dispatcher ->
                dispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, backCallback)
                backDispatcher = dispatcher
            }
        }

        override fun onDetachedFromWindow() {
            backDispatcher?.unregisterOnBackInvokedCallback(backCallback)
            backDispatcher = null
            super.onDetachedFromWindow()
            // 被系统以外的路径摘掉（例如窗口管理器回收）时也要把内容与回调收干净。
            if (stage != Stage.Disposed) dispose()
        }

        override fun onSizeChanged(width: Int, height: Int, previousWidth: Int, previousHeight: Int) {
            super.onSizeChanged(width, height, previousWidth, previousHeight)
            placePanel()
        }
    }

    init {
        root.setBackgroundColor(0)
        root.isFocusableInTouchMode = true
        root.clipChildren = false
        // 首帧提交前内容整体不可见：等布局稳定、模糊层就位后再由 settleFirstFrame 决定何时上屏。
        panel.alpha = 0f
        panel.visibility = View.INVISIBLE
        panel.isClickable = true
        content.view.alpha = 0f
        attachPanel(initialMetrics.bounds.width(), initialMetrics.bounds.height(), initialSafe)
        root.setOnClickListener { dismiss() }
        root.setOnApplyWindowInsetsListener { _, current ->
            hostInsets = current
            placePanel()
            current
        }
        content.bindClose { dismiss() }
    }

    @SuppressLint("RtlHardcoded")
    private fun attachPanel(screenWidth: Int, screenHeight: Int, safe: Insets) {
        val bounds = panelBounds(screenWidth, screenHeight, safe.left, safe.top, safe.right, safe.bottom)
        // 几何结果以显示左上角为原点；RTL 只影响文本方向，不镜像窗口的物理位置。
        val layout = FrameLayout.LayoutParams(bounds.width, bounds.height).apply {
            leftMargin = bounds.left
            topMargin = bounds.top
            gravity = Gravity.TOP or Gravity.LEFT
        }
        root.addView(panel, layout)
    }

    private fun overlayParams(): WindowManager.LayoutParams = WindowManager.LayoutParams(
        -1, -1, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
        setFitInsetsTypes(0)
        title = WINDOW_TITLE
    }

    fun show() {
        check(!added && stage != Stage.Disposed)
        windowManager.addView(root, overlayParams())
        added = true
        root.viewTreeObserver.addOnPreDrawListener(firstFrameProbe)
        root.requestApplyInsets()
        root.requestFocus()
    }

    private fun settleFirstFrame(): Boolean {
        // 首帧只提交一次；已提交（或已销毁）的重复回调直接放行，不再干涉绘制。
        if (stage != Stage.Pending) return true
        return try {
            if (!layoutSettled()) return false
            centerPivot()
            val start = AllAppsPanelMotion.enter(0f)
            panel.scaleX = start.scale
            panel.scaleY = start.scale
            // 底板和内容共用同一条 alpha：底板若恒为 1f，30% 宽的卡片会先露出一条白。
            panel.alpha = start.alpha
            content.view.alpha = start.alpha
            panel.visibility = View.VISIBLE
            stage = Stage.Entering
            root.viewTreeObserver.removeOnPreDrawListener(firstFrameProbe)
            startAnimation()
            resetTimeout()
            true
        } catch (caught: Exception) {
            onFailure(caught)
            dispose()
            true
        }
    }

    /** 首帧前置条件，按“代价从低到高”排序；[ColorOsAllAppsContent.attachBlur] 有副作用，必须最后调。 */
    private fun layoutSettled(): Boolean {
        if (root.width <= 0 || root.height <= 0) return false
        if (hostInsets == null) return false
        val layout = panel.layoutParams as FrameLayout.LayoutParams
        if (panel.isLayoutRequested) return false
        if (panel.width != layout.width || panel.height != layout.height) return false
        if (panel.left != layout.leftMargin || panel.top != layout.topMargin) return false
        return content.attachBlur()
    }

    fun isShown(): Boolean {
        if (!added || stage != Stage.Open || !root.isShown) return false
        return panel.width > 0 && content.view.isNotEmpty()
    }

    fun beginItemClick(afterHidden: (() -> Unit)? = null): Boolean {
        if (!isShown()) return false
        queuedAction = afterHidden
        // 有后续动作（取屏类工具、快捷方式）就不播退场动画：直接提交不可见帧，
        // 否则 0.3–0.4 秒的弹簧淡出会先被执行的动作拍进画面。
        if (afterHidden == null) dismiss() else hideNow()
        return true
    }

    private fun hideNow() {
        if (stage == Stage.Disposed || stage == Stage.Leaving) return
        val beforeFirstFrame = stage == Stage.Pending
        stage = Stage.Leaving
        onExitStarted()
        root.removeCallbacks(frameJob)
        root.removeCallbacks(idleJob)
        panel.alpha = 0f
        content.view.alpha = 0f
        content.updateBlur(0f)
        root.setBackgroundColor(0)
        if (beforeFirstFrame) {
            queuedAction = null
            dispose()
            return
        }
        hideIme()
        finishExit()
    }

    fun dismiss() {
        if (stage == Stage.Disposed || stage == Stage.Leaving) return
        val beforeFirstFrame = stage == Stage.Pending
        stage = Stage.Leaving
        onExitStarted()
        root.removeCallbacks(idleJob)
        if (beforeFirstFrame) {
            dispose()
            return
        }
        hideIme()
        startAnimation()
    }

    fun dispose() {
        if (stage == Stage.Disposed) return
        stage = Stage.Disposed
        if (root.viewTreeObserver.isAlive) root.viewTreeObserver.removeOnPreDrawListener(firstFrameProbe)
        queuedAction = null
        root.removeCallbacks(frameJob)
        root.removeCallbacks(idleJob)
        try {
            content.close()
        } catch (caught: Exception) {
            onFailure(caught)
        } finally {
            detach()
            root.removeAllViews()
            onClosed()
        }
    }

    private fun detach() {
        if (!added) return
        added = false
        try {
            windowManager.removeViewImmediate(root)
        } catch (_: IllegalArgumentException) {
            // 窗口已由系统摘除（进程退出、显示切换），再删一次只会抛同一个异常。
        }
    }

    private fun navigateBack() = safely {
        // 搜索框还开着时，返回键先退出搜索；没开搜索才收起面板。
        if (stage != Stage.Leaving && !content.leaveSearch()) dismiss()
    }

    // leftMargin 是物理坐标，必须与初次放置用同一套坐标系（TOP|LEFT）。
    @SuppressLint("RtlHardcoded")
    private fun placePanel() {
        if (stage == Stage.Disposed || root.width <= 0 || root.height <= 0) return
        val safe = hostInsets?.getInsets(reservedInsets)
        // 键盘弹出时可视高度会缩：可用底边取系统栏与 IME 中更深的一个。
        val imeBottom = hostInsets?.getInsets(WindowInsets.Type.ime())?.bottom ?: 0
        val bounds = panelBounds(
            root.width, root.height,
            safe?.left ?: 0, safe?.top ?: 0, safe?.right ?: 0, maxOf(safe?.bottom ?: 0, imeBottom),
        )
        val layout = panel.layoutParams as FrameLayout.LayoutParams
        val unchanged = layout.width == bounds.width && layout.height == bounds.height &&
            layout.leftMargin == bounds.left && layout.topMargin == bounds.top
        if (unchanged) return
        layout.width = bounds.width
        layout.height = bounds.height
        layout.leftMargin = bounds.left
        layout.topMargin = bounds.top
        layout.gravity = Gravity.TOP or Gravity.LEFT
        panel.layoutParams = layout
    }

    private fun panelBounds(
        screenWidth: Int,
        screenHeight: Int,
        insetLeft: Int,
        insetTop: Int,
        insetRight: Int,
        insetBottom: Int,
    ): AllAppsPanelGeometry.Bounds {
        val host = content.hostPanel
        if (host != null) {
            return AllAppsPanelGeometry.placeHostPanel(
                host, screenWidth, screenHeight, panelSize.gap, startsOnLeft,
                insetLeft, insetTop, insetRight, insetBottom,
            )
        }
        return AllAppsPanelGeometry.calculate(
            screenWidth, screenHeight, panelSize, layoutMode, startsOnLeft,
            insetLeft, insetTop, insetRight, insetBottom,
        )
    }

    private fun startAnimation() {
        root.removeCallbacks(frameJob)
        durationScale = ValueAnimator.getDurationScale()
        animationClock = SystemClock.uptimeMillis()
        if (!ValueAnimator.areAnimatorsEnabled() || durationScale <= 0f) {
            // 系统关掉了动画：直接落到终态，别留一个永远不推进的重绘回调。
            if (stage == Stage.Leaving) finishExit() else finishEnter()
            return
        }
        root.postOnAnimation(frameJob)
    }

    private fun renderFrame(): Unit = safely {
        if (stage == Stage.Disposed) return@safely
        val leaving = stage == Stage.Leaving
        val elapsed = (SystemClock.uptimeMillis() - animationClock) / durationScale
        val frame = if (leaving) {
            AllAppsPanelMotion.exit(elapsed / 1_000f)
        } else {
            AllAppsPanelMotion.enter(elapsed / 1_000f)
        }
        // 入场时底板和内容一起淡入；退场只淡底板，内容保持不透明到最后一帧。
        panel.alpha = frame.alpha
        content.view.alpha = if (leaving) 1f else frame.alpha
        centerPivot()
        panel.scaleX = frame.scale
        panel.scaleY = frame.scale
        content.updateBlur(if (leaving) frame.alpha else 1f)
        val settled = if (leaving) {
            frame.alpha <= AllAppsPanelMotion.EXIT_ALPHA_THRESHOLD || elapsed >= AllAppsPanelMotion.MAX_DURATION_MS
        } else {
            elapsed >= AllAppsPanelMotion.ENTER_DURATION_MS || elapsed >= AllAppsPanelMotion.MAX_DURATION_MS
        }
        when {
            !settled -> root.postOnAnimation(frameJob)
            leaving -> finishExit()
            else -> finishEnter()
        }
    }

    private fun finishEnter() {
        stage = Stage.Open
        panel.alpha = 1f
        content.view.alpha = 1f
        panel.scaleX = 1f
        panel.scaleY = 1f
        content.updateBlur(1f)
        runCatching { content.onPanelShown() }
        // 一条会话只上报一次「已显示」：重复上报会让端点的阶段校验把后续消息当迟到消息。
        if (announced) return
        announced = true
        onShown()
    }

    private fun finishExit() {
        panel.alpha = 0f
        root.setBackgroundColor(0)
        content.updateBlur(0f)
        val continuation = queuedAction
        queuedAction = null
        if (continuation == null) {
            dispose()
            return
        }
        // 先提交不可见帧，再把控制权交给调用方；窗口所有权短暂保留，好让系统判定
        // 前台发起者仍是本面板（取屏类工具靠这个判据）。
        root.postOnAnimation {
            safely {
                if (stage == Stage.Disposed) return@safely
                beforeTool {
                    safely {
                        if (stage == Stage.Disposed) return@safely
                        continuation()
                        root.postOnAnimation { if (stage != Stage.Disposed) dispose() }
                    }
                }
            }
        }
    }

    private fun resetTimeout() {
        root.removeCallbacks(idleJob)
        // 闲置两分钟自动收起：面板占着顶层窗口却没有交互时，用户多半已经忘了它。
        root.postDelayed(idleJob, IDLE_TIMEOUT_MS)
    }

    private fun centerPivot() {
        // 缩放必须以卡片自身中心为轴；窗口尺寸变化后重新取一次。
        panel.pivotX = panel.width / 2f
        panel.pivotY = panel.height / 2f
    }

    private fun hideIme() {
        context.getSystemService(InputMethodManager::class.java)
            ?.hideSoftInputFromWindow(root.windowToken, 0)
    }

    private inline fun safely(action: () -> Unit) {
        try {
            action()
        } catch (caught: Exception) {
            onFailure(caught)
            dispose()
        }
    }

    private companion object {
        const val WINDOW_TITLE = "FreeAllApps"
        const val IDLE_TIMEOUT_MS = 120_000L
    }
}

/**
 * 更多面板端点的环境许可与生命周期监听。
 *
 * 环境许可由四项宿主读取组成（手势环境、前台用户、锁屏、侧边栏总开关），任一不成立面板即不可用。
 * 监听在环境失效时收回会话：熄屏、切换用户、屏幕配置变化与模块设置变化都会中止当前会话，
 * 应用安装与卸载只安排一次延迟的内容刷新。
 *
 * 只在主线程执行。
 *
 * @param service 被模块绑定的侧边栏 Service，用来取得系统服务与注册监听。
 * @param configuration 本进程的配置快照来源。
 * @param main 侧边栏进程的主线程 Handler。
 * @param session 读取当前会话；每次调用都取最新值。
 * @param cancel 中止当前会话。
 * @param safely 执行一个动作，抛出异常时记录日志并清理当前会话。
 * @param log 输出日志码。
 */
internal class ColorOsAllAppsEndpointEnvironment(
    private val service: Service,
    private val configuration: ProcessConfiguration,
    private val main: Handler,
    private val session: () -> ColorOsAllAppsEndpointSession?,
    private val cancel: () -> Unit,
    private val safely: (() -> Unit) -> Unit,
    log: (Int, String, Throwable?) -> Unit,
) {
    private val environment = ModuleEnvironmentState(configuration) { code, failure ->
        log(Log.WARN, code, failure)
    }

    /** 每次会话注册的监听；会话结束时按注册顺序成对撤销，避免漏掉一半。 */
    private val teardown = mutableListOf<() -> Unit>()

    private val relist = Runnable { safely { session()?.content?.refresh() } }

    private val settingsListener: (ModuleSettingsSnapshot) -> Unit = {
        // 关掉模块或环境不再允许时，已经打开的面板要立刻收：不能等下一次交互才处理。
        main.post { if (!environment.isGestureAllowed()) cancel() }
    }

    private val aliveWatcher = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) = cancel()
    }

    private val catalogWatcher = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            // 应用的安装与卸载会连续带来多条广播，合并成一次延迟刷新，避免列表反复抖动。
            main.removeCallbacks(relist)
            main.postDelayed(relist, RELIST_DELAY_MS)
        }
    }

    private val layoutWatcher = object : ComponentCallbacks {
        override fun onConfigurationChanged(newConfig: Configuration) = cancel()
        @Suppress("OVERRIDE_DEPRECATION") override fun onLowMemory() = Unit
    }

    /** 启动环境监控并订阅设置变化；端点构造时调用一次，先于任何会话。 */
    fun start() {
        environment.start(service)
        environment.observe { if (!environment.isGestureAllowed()) cancel() }
        configuration.observe(settingsListener)
    }

    /** 当前环境是否允许显示面板；四项条件的组成与读取顺序见 logic/AllAppsEndpointGate.environmentAllowed。 */
    fun allowed(): Boolean =
        AllAppsEndpointGate.environmentAllowed(
            gestureAllowed = { environment.isGestureAllowed(refreshKeyguard = true) },
            userForeground = { service.getSystemService(UserManager::class.java)?.isUserForeground == true },
            unlocked = { service.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == false },
            // 系统设置里的侧边栏总开关：关掉后进程还活着，但面板已经不可用。
            sidebarEnabled = { Settings.Secure.getInt(service.contentResolver, EDGE_PANEL_KEY, -1) == 1 },
        )

    /** 为一次新会话注册监听；调用方先挂好调用方的死亡通知，再调用本方法。 */
    fun arm() {
        service.registerReceiver(
            aliveWatcher,
            IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(SidebarProtocol.ACTION_USER_SWITCHED)
            },
            Context.RECEIVER_NOT_EXPORTED,
        )
        teardown.add { service.unregisterReceiver(aliveWatcher) }
        service.registerReceiver(
            catalogWatcher,
            IntentFilter().apply {
                addAction(Intent.ACTION_PACKAGE_ADDED)
                addAction(Intent.ACTION_PACKAGE_REMOVED)
                addAction(Intent.ACTION_PACKAGE_CHANGED)
                addDataScheme("package")
            },
            Context.RECEIVER_NOT_EXPORTED,
        )
        teardown.add { service.unregisterReceiver(catalogWatcher) }
        service.registerComponentCallbacks(layoutWatcher)
        teardown.add { service.unregisterComponentCallbacks(layoutWatcher) }
    }

    /**
     * 按注册顺序撤销 [arm] 登记的全部监听。
     * 每个撤销动作的异常单独交给 [onFailure]，一个动作失败不影响其余动作；返回是否全部成功。
     */
    fun release(onFailure: (Exception) -> Unit): Boolean {
        var clean = true
        while (teardown.isNotEmpty()) {
            try {
                teardown.removeAt(0)()
            } catch (caught: Exception) {
                clean = false
                onFailure(caught)
            }
        }
        return clean
    }

    /** 丢弃尚未执行的内容刷新。 */
    fun discardRelist() {
        main.removeCallbacks(relist)
    }

    /** 端点释放时停止订阅设置变化并关闭环境监控。 */
    fun close() {
        configuration.removeObserver(settingsListener)
        environment.close()
    }

    private companion object {
        const val EDGE_PANEL_KEY = ColorOsSystemSettings.EDGE_PANEL_TOGGLE

        /** 应用安装、卸载广播合并成一次内容刷新的延迟。 */
        const val RELIST_DELAY_MS = 300L
    }
}
