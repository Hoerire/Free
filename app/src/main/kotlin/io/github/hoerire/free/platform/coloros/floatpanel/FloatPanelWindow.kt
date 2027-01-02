package io.github.hoerire.free.platform.coloros.floatpanel

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.graphics.Rect
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.SurfaceView
import android.view.WindowManager
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.logic.radial.DesktopSwipePanelPolicy
import io.github.hoerire.free.logic.radial.FreeformOverlayGeometry
import io.github.hoerire.free.logic.window.FloatPanelCard
import io.github.hoerire.free.logic.window.FloatPanelEdgeBounds
import io.github.hoerire.free.logic.window.FloatPanelEdgeLayout
import io.github.hoerire.free.logic.window.FloatPanelGate
import io.github.hoerire.free.logic.window.FloatPanelMaterialRules
import io.github.hoerire.free.window.radial.CornerTouchRegionView
import kotlin.math.roundToInt

/**
 * 面板 overlay 窗口宿主：创建/移除窗口、标题 `FreeFloatPanel`、窗口类型回退。
 *
 * 面板窗口仅覆盖自适应高度的面板矩形，不可聚焦且非模态。先添加的透明拦截层若挂载成功，
 * 在覆盖范围内消费面板外触摸，直到退场收尾才移除；底部手势区或挂载失败时不保证拦截。
 * ACTION_OUTSIDE 也可通知面板收起，但不表示下层应用一定收到了触摸。
 * 窗口类型默认沿用 overlay 的无 IME 普通悬浮层 2038；[PREFER_ABOVE_FLOAT] 置 true 时优先尝试
 * TYPE_INPUT_METHOD_DIALOG(2012)（高于 2314 浮标，但无 IME 时该层可能被系统隐藏，需真机确认）。
 *
 * 背景模糊：**仅在面板自身圆角矩形内注册局部模糊区域**（Android 17 / ColorOS 17 的
 * ViewRootImpl.createBackgroundBlurDrawable() → SurfaceControl.setBlurRegions，半径约 28dp、
 * 圆角 28dp、alpha 跟随面板开合动画 0↔255），面板外桌面/下层应用保持清晰。
 * 不使用窗口级 FLAG_BLUR_BEHIND：ColorOS WMS 对无 Task 的 overlay 会取根显示区 Dimmer，
 * 导致整个屏幕背景被模糊。系统关闭窗口模糊/局部 API 缺失/创建失败时自动回退到近不透明磨砂玻璃表面
 * （不注册任何模糊区域，不透出重复画面也绝不出现全屏模糊）。
 */
internal class FloatPanelWindow(
    private val context: Context,
    private val logger: (priority: Int, code: String, throwable: Throwable?) -> Unit,
    private val callbacks: Callbacks,
) {
    interface Callbacks {
        fun onCardClick(taskKey: String)
        fun onCardClose(taskKey: String)

        /** 菜单「静音/取消静音」：切换该卡任务所属应用的 per-uid 静音。 */
        fun onCardMute(taskKey: String)

        /** 查询卡片当前是否静音：null 表示任务/接口不可用（菜单项置灰禁用）。 */
        fun cardMuteState(taskKey: String): Boolean?

        fun onClearAll()
        fun onDismissRequested()

        /** 实时镜像卡片 SurfaceView 就绪/尺寸变化（主线程）：绑定 mirrorSurface 到该 SurfaceView。 */
        fun onMirrorSurface(
            taskKey: String,
            taskId: Int,
            surfaceView: SurfaceView,
            width: Int,
            height: Int,
        ) {}

        /** 实时镜像卡片 SurfaceView 销毁（主线程）：释放镜像层。 */
        fun onMirrorSurfaceDestroyed(taskKey: String, surfaceView: SurfaceView) {}

        /** 真实任务 bounds 的预览宽高比（高/宽，已归一 1.0..2.2）；不可用时返回 null。 */
        fun previewAspectForTask(taskId: Int): Float? = null
    }

    private val windowManager: WindowManager? = context.getSystemService(WindowManager::class.java)
    private var view: FloatPanelView? = null
    private var windowParams: WindowManager.LayoutParams? = null
    private var added = false
    private var closing = false
    /** 拖动/回弹时窗口相对停靠 bounds 的临时平移（松手回弹归零，不改变停靠位置规则）。 */
    private var dragOffsetX = 0f
    private var dragOffsetY = 0f

    /**
     * 防穿透触摸拦截层：直接复用底角扇形菜单同款 [CornerTouchRegionView] 全屏透明触摸窗口，
     * 也就是「点面板外收起」用的同一套机制（面板外触摸只消费、只收起面板，不再穿透到底层桌面/应用）。
     * 与面板同窗口类型、先于面板添加位于其下、覆盖整屏只让出底部手势条。
     */
    private var touchGuard: CornerTouchRegionView? = null
    private var touchGuardAdded = false

    /** 窗口视图是否仍附着（用于协调器判断收起动画是否仍在进行）。 */
    fun isAlive(): Boolean = view != null

    fun show(
        side: Int,
        anchor: Rect?,
        cards: List<FloatPanelCard>,
        visuals: Map<String, FloatPanelVisual>,
        snapshots: Map<String, Bitmap>,
    ): Boolean {
        val manager = windowManager ?: run {
            logger(Log.WARN, "FLOAT_PANEL_NO_WINDOW_MANAGER", null)
            return false
        }
        removeImmediately()
        dragOffsetX = 0f
        dragOffsetY = 0f
        val types = FloatPanelGate.windowTypesToTry(
            preferAboveFloat = PREFER_ABOVE_FLOAT,
            defaultType = WINDOW_TYPE_DEFAULT,
            aboveFloatType = WINDOW_TYPE_ABOVE_FLOAT,
        )
        // 局部背景模糊检测：绝不再使用窗口级 FLAG_BLUR_BEHIND（ColorOS WMS 对无 Task 的
        // overlay 会把模糊画在根显示区 Dimmer 上，导致整屏背景被糊掉）。仅在系统跨窗口模糊开启且
        // Android 17 的 VRI BackgroundBlurDrawable / SurfaceControl blurRegions 可用时，
        // 在面板自身圆角矩形内注册局部模糊；否则走不透明磨砂兜底。
        val blurRadiusPx = FloatPanelMaterialRules.blurRadiusPx(context.resources.displayMetrics.density)
        val crossWindowBlurEnabled =
            runCatching { manager.isCrossWindowBlurEnabled }.getOrDefault(false)
        val localizedBlurApiAvailable = localizedBlurApiAvailable()
        val useLocalizedBlur =
            FloatPanelMaterialRules.shouldUseBackdropBlur(
                crossWindowBlurEnabled = crossWindowBlurEnabled,
                localizedBlurApiAvailable = localizedBlurApiAvailable,
                blurRadiusPx = blurRadiusPx,
            )
        val panelView = FloatPanelView(context, callbacks, logger, useLocalizedBlur)
        panelView.bind(side, anchor, cards, visuals, snapshots)
        val bounds = panelView.currentBounds ?: run {
            logger(Log.WARN, "FLOAT_PANEL_SHOW_GEOMETRY_FAILED", null)
            runCatching { panelView.dispose() }
            return false
        }
        panelView.prepareEnterAnimation()
        var lastError: Throwable? = null
        for (type in types) {
            var guard: CornerTouchRegionView? = null
            var guardAdded = false
            try {
                // 防穿透：先加全屏透明触摸层（与「点面板外收起」同一套 CornerTouchRegionView），
                // 再加面板窗口（同类型后添加在上层），面板内触摸照常落在面板上。
                val guardParams =
                    CornerTouchRegionView.layoutParams(
                        context = context,
                        type = type,
                        gestureInsetPx = touchGuardGestureInsetPx(),
                        focusable = false,
                    )
                val candidateGuard =
                    CornerTouchRegionView(
                        context = context,
                        onTouch = { event, _ -> onTouchGuardEvent(event) },
                    ).apply { screenOffsetY = 0 }
                runCatching {
                    manager.addView(candidateGuard, guardParams)
                    guard = candidateGuard
                    guardAdded = true
                }.onFailure {
                    logger(Log.WARN, "FLOAT_PANEL_TOUCH_GUARD_FAILED_type" + type, it)
                }
                val params = createLayoutParams(type, bounds)
                manager.addView(panelView, params)
                view = panelView
                windowParams = params
                added = true
                closing = false
                touchGuard = guard
                touchGuardAdded = guardAdded
                // 面板显示期间短路模块自己的桌面上下滑动（打开「更多」面板）手势：
                // 大部分触摸由拦截层吃掉，这一层兜住「拦截层未装上/手势先起手」的情况。
                DesktopSwipePanelPolicy.setFloatPanelShown(true)
                if (guardAdded) {
                    logger(
                        Log.INFO,
                        "FLOAT_PANEL_TOUCH_GUARD_ATTACHED_type" + type + "_h" + guardParams.height,
                        null,
                    )
                }
                panelView.onWindowBoundsChanged = { updated -> updateWindowLayout(updated) }
                panelView.onDragOffsetChanged = { dx, dy -> applyDragOffset(dx, dy) }
                panelView.onExitStarted = { updateWindowTouchable(false) }
                panelView.currentBounds?.let { current -> updateWindowLayout(current) }
                panelView.requestApplyInsets()
                logger(
                    Log.INFO,
                    if (useLocalizedBlur) {
                        "FLOAT_PANEL_BLUR_LOCAL_INIT_radius" + blurRadiusPx
                    } else {
                        "FLOAT_PANEL_BLUR_FALLBACK_" +
                            when {
                                blurRadiusPx <= 0 -> "no_radius"
                                !crossWindowBlurEnabled -> "system_disabled"
                                !localizedBlurApiAvailable -> "api_unavailable"
                                else -> "disabled"
                            }
                    },
                    null,
                )
                panelView.startEnterAnimation()
                logger(Log.INFO, "FLOAT_PANEL_LAYER_" + type, null)
                logger(
                    Log.INFO,
                    "FLOAT_PANEL_WINDOW_BOUNDS_side" + side +
                        "_l" + bounds.left + "_t" + bounds.top +
                        "_w" + bounds.width + "_h" + bounds.height,
                    null,
                )
                if (type != types.first()) {
                    logger(Log.INFO, "FLOAT_PANEL_LAYER_FALLBACK_" + type, null)
                }
                return true
            } catch (caught: RuntimeException) {
                lastError = caught
                view = null
                windowParams = null
                added = false
                closing = false
                panelView.onWindowBoundsChanged = null
                panelView.onDragOffsetChanged = null
                runCatching { manager.removeViewImmediate(panelView) }
                guard?.let { runCatching { manager.removeViewImmediate(it) } }
                guard = null
                guardAdded = false
                DesktopSwipePanelPolicy.setFloatPanelShown(false)
                logger(Log.WARN, "FLOAT_PANEL_ADD_FAILED_type" + type, caught)
            } catch (error: LinkageError) {
                lastError = error
                guard?.let { runCatching { manager.removeViewImmediate(it) } }
                guard = null
                guardAdded = false
                logger(Log.WARN, "FLOAT_PANEL_ADD_LINKAGE_FAILED_type" + type, error)
            }
        }
        logger(Log.WARN, "FLOAT_PANEL_SHOW_WINDOW_FAILED", lastError)
        removeTouchGuard()
        DesktopSwipePanelPolicy.setFloatPanelShown(false)
        runCatching { panelView.dispose() }
        return false
    }

    /** 立即移除窗口（不播收起动画）：取消动画、摘除防穿透拦截层、dispose 视图并从 WindowManager 摘除。 */
    fun removeImmediately() {
        removeTouchGuard()
        DesktopSwipePanelPolicy.setFloatPanelShown(false)
        val current = view ?: return
        view = null
        windowParams = null
        closing = false
        dragOffsetX = 0f
        dragOffsetY = 0f
        val wasAdded = added
        added = false
        runCatching { current.dispose() }
        if (wasAdded) {
            try {
                windowManager?.removeViewImmediate(current)
            } catch (_: IllegalArgumentException) {
                // 已被系统移除。
            } catch (caught: RuntimeException) {
                logger(Log.WARN, "FLOAT_PANEL_REMOVE_FAILED", caught)
            }
            logger(Log.INFO, "FLOAT_PANEL_WINDOW_REMOVED", null)
        }
    }

    /**
     * 播放收起动画（反向滑出 + 淡出），动画结束后再移除窗口并调用 [onRemoved]。
     * 若系统关闭动画/视图未附着则同步移除并回调；重复调用会被忽略。
     */
    fun dismissAnimated(onRemoved: () -> Unit) {
        val current = view
        if (current == null) {
            removeTouchGuard()
            DesktopSwipePanelPolicy.setFloatPanelShown(false)
            onRemoved()
            return
        }
        if (closing) return
        closing = true
        // 收起时解除模块桌面手势短路，并只将面板窗口置为不可触摸。
        // 已挂载的拦截层在覆盖范围内仍消费第一击及后续触摸，直到 finish 摘除。
        DesktopSwipePanelPolicy.setFloatPanelShown(false)
        updateWindowTouchable(false)
        var finished = false
        val finish = {
            if (!finished) {
                finished = true
                if (view === current) {
                    view = null
                    windowParams = null
                    dragOffsetX = 0f
                    dragOffsetY = 0f
                    val wasAdded = added
                    added = false
                    closing = false
                    runCatching { current.dispose() }
                    if (wasAdded) {
                        try {
                            windowManager?.removeViewImmediate(current)
                        } catch (_: IllegalArgumentException) {
                            // 已被系统移除。
                        } catch (caught: RuntimeException) {
                            logger(Log.WARN, "FLOAT_PANEL_REMOVE_FAILED", caught)
                        }
                        logger(Log.INFO, "FLOAT_PANEL_WINDOW_REMOVED", null)
                    }
                    removeTouchGuard()
                } else {
                    closing = false
                    removeTouchGuard()
                }
                DesktopSwipePanelPolicy.setFloatPanelShown(false)
                onRemoved()
            }
        }
        // 兜底：动画回调万一没回来（窗口被系统摘除/动画器被取消），也在时长之后收尾，绝不卡住。
        val safety = Runnable { finish() }
        current.postDelayed(safety, EXIT_ANIMATION_SAFETY_MS)
        current.startExitAnimation {
            current.removeCallbacks(safety)
            finish()
        }
    }

    /** 收起动画期间再次请求收起：立即跳到收尾（取消动画并执行移除）。 */
    fun finishExitNow() {
        view?.finishExitNow()
    }

    fun update(
        cards: List<FloatPanelCard>,
        visuals: Map<String, FloatPanelVisual>,
        snapshots: Map<String, Bitmap>,
    ) {
        val current = view ?: return
        current.bind(
            current.currentSide,
            current.currentAnchor,
            cards,
            visuals,
            snapshots,
        )
    }

    /** 设置需要显示实时镜像的卡片（taskKey 集合）；其余卡片隐藏镜像 SurfaceView。 */
    fun setMirrorTargets(taskKeys: Set<String>) {
        view?.setMirrorTargets(taskKeys)
    }

    /**
     * 配置/安全区变化后面板最终矩形改变：同步更新窗口 bounds。
     * 窗口触摸区域始终等于最终面板矩形，不会因动画或面板外区域扩大。
     */
    private fun updateWindowLayout(bounds: FloatPanelEdgeBounds) {
        val current = view ?: return
        val params = windowParams ?: return
        val targetX = bounds.left + dragOffsetX.roundToInt()
        val targetY = bounds.top + dragOffsetY.roundToInt()
        if (params.width == bounds.width &&
            params.height == bounds.height &&
            params.x == targetX &&
            params.y == targetY
        ) {
            return
        }
        params.width = bounds.width
        params.height = bounds.height
        params.x = targetX
        params.y = targetY
        runCatching { windowManager?.updateViewLayout(current, params) }
            .onFailure { logger(Log.WARN, "FLOAT_PANEL_UPDATE_LAYOUT_FAILED", it) }
        val marginPx =
            (FloatPanelEdgeLayout.OUTER_MARGIN_DP * context.resources.displayMetrics.density + 0.5f).toInt()
        logger(
            Log.INFO,
            "FLOAT_PANEL_WINDOW_BOUNDS_l" + bounds.left + "_t" + bounds.top +
                "_w" + bounds.width + "_h" + bounds.height + "_m" + marginPx,
            null,
        )
    }

    /**
     * 拖动/回弹帧回调：把窗口整体平移 (dx, dy) 像素（相对停靠 bounds），窗口内视图几何、
     * 镜像卡视口裁切、局部模糊区域与防穿透拦截层都不变；只更新 LayoutParams x/y。
     */
    private fun applyDragOffset(dx: Float, dy: Float) {
        if (!dx.isFinite() || !dy.isFinite()) return
        if (dx == dragOffsetX && dy == dragOffsetY) return
        dragOffsetX = dx
        dragOffsetY = dy
        val current = view ?: return
        val params = windowParams ?: return
        val bounds = current.currentBounds ?: return
        val targetX = bounds.left + dx.roundToInt()
        val targetY = bounds.top + dy.roundToInt()
        if (params.x == targetX && params.y == targetY) return
        params.x = targetX
        params.y = targetY
        runCatching { windowManager?.updateViewLayout(current, params) }
            .onFailure { logger(Log.WARN, "FLOAT_PANEL_DRAG_LAYOUT_FAILED", it) }
    }

    /** 只切换面板窗口的 FLAG_NOT_TOUCHABLE，不改变独立拦截层。 */
    private fun updateWindowTouchable(touchable: Boolean) {
        val current = view ?: return
        val params = windowParams ?: return
        val updatedFlags =
            if (touchable) {
                params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            } else {
                params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            }
        if (params.flags == updatedFlags) return
        params.flags = updatedFlags
        runCatching { windowManager?.updateViewLayout(current, params) }
            .onFailure { logger(Log.WARN, "FLOAT_PANEL_UPDATE_TOUCHABLE_FAILED", it) }
        logger(Log.INFO, "FLOAT_PANEL_WINDOW_TOUCHABLE_" + if (touchable) 1 else 0, null)
    }

    fun updateVisual(taskKey: String, label: String?, icon: Bitmap?) {
        view?.updateVisual(taskKey, label, icon)
    }

    fun updateSnapshot(taskKey: String, bitmap: Bitmap?) {
        view?.updateSnapshot(taskKey, bitmap)
    }

    /** 实时抓帧成功（或 null 回退静态）时更新卡片上层 ImageView。 */
    fun setLiveFrame(taskKey: String, bitmap: Bitmap?) {
        view?.setLiveFrame(taskKey, bitmap)
    }

    /** 实时预览活动状态记录（不改动静态快照/占位显示）。 */
    fun setLiveActive(taskKey: String, active: Boolean) {
        view?.markLiveActive(taskKey, active)
    }

    /** 复用底角扇形菜单的底部手势区高度：触摸拦截层只让出系统导航/手势条，其余整屏覆盖。 */
    private fun touchGuardGestureInsetPx(): Int {
        val resources = context.resources
        val metrics = resources.displayMetrics
        val identifier = resources.getIdentifier("navigation_bar_height", "dimen", "android")
        val systemHeight =
            if (identifier > 0) {
                runCatching { resources.getDimensionPixelSize(identifier) }.getOrDefault(0)
            } else {
                0
            }
        return FreeformOverlayGeometry.bottomGestureInsetPx(systemHeight, metrics.density)
    }

    /**
     * 面板外触摸（来自全屏防穿透触摸层）：与「点面板外收起」同一套处理 ——
     * 只消费并收起面板，不穿透到底层桌面/应用，因此展开期间屏幕上下滑动不会触发桌面手势/「更多」面板。
     */
    private fun onTouchGuardEvent(event: MotionEvent) {
        if (event.actionMasked != MotionEvent.ACTION_DOWN) return
        if (closing) return
        ModuleLog.infoRepeatable("FLOAT_PANEL_OUTSIDE_TOUCH_GUARD_DISMISS")
        logger(Log.INFO, "FLOAT_PANEL_OUTSIDE_DISMISS", null)
        runCatching { callbacks.onDismissRequested() }
            .onFailure { ModuleLog.raw(Log.WARN, "FLOAT_PANEL_DISMISS_CALLBACK_ERR", it) }
    }

    /** 移除全屏防穿透触摸拦截层（面板移除/立即移除/收起结束时成对释放，避免窗口泄漏）。 */
    private fun removeTouchGuard() {
        val guard = touchGuard ?: return
        touchGuard = null
        val wasAdded = touchGuardAdded
        touchGuardAdded = false
        if (!wasAdded) return
        try {
            windowManager?.removeViewImmediate(guard)
        } catch (_: IllegalArgumentException) {
            // 已被系统移除。
        } catch (caught: RuntimeException) {
            logger(Log.WARN, "FLOAT_PANEL_TOUCH_GUARD_REMOVE_FAILED", caught)
        }
        logger(Log.INFO, "FLOAT_PANEL_TOUCH_GUARD_REMOVED", null)
    }

    private fun createLayoutParams(type: Int, bounds: FloatPanelEdgeBounds): WindowManager.LayoutParams =
        WindowManager.LayoutParams(
            // 窗口 bounds 只覆盖最终面板矩形；不使用全屏 MATCH_PARENT 透明根。
            bounds.width,
            bounds.height,
            type,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or
                // 不可聚焦：不抢桌面/下层应用焦点与输入，也不依赖焦点接收返回键。
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                // 非模态：面板外由下层窗口接收，通常为已挂载的透明拦截层。
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                // 面板窗口外触摸会收到 ACTION_OUTSIDE，用于自动收起面板（若菜单打开一并关闭）。
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.LEFT
            // 绝对屏幕坐标：靠屏幕左/右侧，按内容高度垂直居中。
            x = bounds.left
            y = bounds.top
            layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
            setFitInsetsTypes(0)
            windowAnimations = 0
            title = WINDOW_TITLE
        }

    /**
     * 是否具备局部圆角背景模糊 API（Android 17）：ViewRootImpl.createBackgroundBlurDrawable()
     * 生成 BackgroundBlurDrawable，经 SurfaceControl.setBlurRegions 仅在本窗口的圆角矩形内模糊；
     * 要求支持 8 参数 setCornerRadius（默认整块面板圆角；菜单期按背景条带设置圆角并避开可见镜像矩形）。
     */
    @SuppressLint("BlockedPrivateApi")
    private fun localizedBlurApiAvailable(): Boolean =
        runCatching {
            val intType = Int::class.javaPrimitiveType ?: Int::class.java
            val floatType = Float::class.javaPrimitiveType ?: Float::class.java
            Class.forName("android.view.ViewRootImpl")
                .getDeclaredMethod("createBackgroundBlurDrawable")
            val blurClass =
                Class.forName("com.android.internal.graphics.drawable.BackgroundBlurDrawable")
            blurClass.getDeclaredMethod("setBlurRadius", intType)
            blurClass.getDeclaredMethod(
                "setCornerRadius",
                floatType,
                floatType,
                floatType,
                floatType,
                floatType,
                floatType,
                floatType,
                floatType,
            )
            true
        }.getOrDefault(false)

    companion object {
        /**
         * 默认窗口类型：普通悬浮层 2038（与现有 overlay 无 IME 时同层）。
         * 贴边浮标是 TYPE_SYSTEM_EDGE_PANEL(2314)，层级略高；面板按浮标间隙避让，浮标保持可见可点。
         */
        const val WINDOW_TYPE_DEFAULT = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY

        /**
         * 高于贴边浮标的输入法对话框层 2012。
         * 注意：无 IME 时该层在一些系统上可能被隐藏；窗口 bounds 仍只覆盖面板矩形，
         * 外点处理仍依赖独立拦截层和 ACTION_OUTSIDE。切换前需真机确认可见性。
         */
        const val WINDOW_TYPE_ABOVE_FLOAT = WindowManager.LayoutParams.TYPE_INPUT_METHOD_DIALOG

        /** 置 true 时优先尝试 2012（失败再回退 2038）；默认 false 走 2038。 */
        const val PREFER_ABOVE_FLOAT = false

        /** 收起动画兜底超时（毫秒）：动画回调没回来时也强制收尾，避免窗口/拦截层残留。 */
        const val EXIT_ANIMATION_SAFETY_MS = 600L

        const val WINDOW_TITLE = "FreeFloatPanel"
    }
}
