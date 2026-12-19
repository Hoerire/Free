// ColorOS 自由窗菜单浮层：生命周期、窗口参数与退场兜底。
package io.github.hoerire.free.platform.coloros

import android.animation.ValueAnimator
import android.content.Context
import android.os.Handler
import android.os.SystemClock
import android.util.Log
import android.view.WindowManager
import android.view.animation.AccelerateDecelerateInterpolator
import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.config.RadialGroup
import io.github.hoerire.free.gesture.CornerSide
import io.github.hoerire.free.logic.RadialSlots
import io.github.hoerire.free.window.CornerRadialOverlayView
import io.github.hoerire.free.window.SystemMotion
import android.graphics.PixelFormat
import android.view.Gravity
import io.github.hoerire.free.runtime.OemReflection
import io.github.hoerire.free.logic.RadialExitFallbackTracker
import io.github.hoerire.free.logic.RadialExitPolicy

/**
 * 菜单浮层的生命周期：创建、更新、移除主窗口与命中范围预览，并维护模糊渐变。
 *
 * 浮层、模糊状态与预览超时归本类；协调器只通过 [showOverlay]、[removeOverlay] 与预览入口驱动它。
 * 窗口参数由 [ColorOsFreeformOverlayWindow] 生成，触摸窗口由 [ColorOsFreeformTouchRegion] 管理。
 *
 * @param listener 浮层的事件回调（提交、收起、面板请求），由协调器实现。
 * @param currentSettings 协调器的设置快照；每次读取都取最新值。
 * @param hasSidebarPins 任一分组里有需要向侧边栏进程解析的条目。
 * @param refreshSidebarEntries 向侧边栏进程重新解析菜单条目。
 * @param refreshCatalog 目录为空时触发一次应用目录刷新。
 * @param onMenuSessionStarted 新的一次菜单会话开始：使上一次会话里排队中的启动失效。
 * @param cancelGesture 浮层创建失败时取消当前的菜单手势。
 */
internal class ColorOsFreeformOverlayHost(
    private val context: Context,
    private val windowManager: WindowManager,
    private val handler: Handler,
    private val logger: (priority: Int, code: String, throwable: Throwable?) -> Unit,
    private val debug: (String) -> Unit,
    private val trace: (String) -> Unit,
    private val listener: CornerRadialOverlayView.Listener,
    private val sidebar: ColorOsSidebarClient,
    private val overlayWindow: ColorOsFreeformOverlayWindow,
    private val touchRegion: ColorOsFreeformTouchRegion,
    private val currentSettings: () -> ModuleSettingsSnapshot,
    private val hasSidebarPins: () -> Boolean,
    private val refreshSidebarEntries: () -> Unit,
    private val refreshCatalog: () -> Unit,
    private val onMenuSessionStarted: () -> Unit,
    private val cancelGesture: () -> Unit,
) {
    /** 设置快照与协调器共用：每次读取都取最新值。 */
    private val lastSettings: ModuleSettingsSnapshot get() = currentSettings()
    @Volatile
    internal var catalogSnapshot = AppCatalogSnapshot()

    internal var overlay: CornerRadialOverlayView? = null

    /** 当前这次菜单是从哪个下角拉起的：决定小窗从哪一侧出现。 */
    internal var overlayAtLeft = true

    private var lastOverlayFailureLogAt = -OVERLAY_FAILURE_LOG_INTERVAL_MS

    /** 预览超时：设置页崩溃或被切走时兜底收起，避免浮层长期挂在屏幕上。 */
    private val radialPreviewTimeout = Runnable { endRadialPreview() }

    /** 本次 overlay 实际用的窗口类型；决定它压不压在输入法上面。 */
    internal var overlayWindowType = ColorOsFreeformOverlayWindow.OVERLAY_WINDOW_TYPE

    /** 当前正在生效的模糊半径：淡入淡出都从它接着走，中途反向也不会跳。 */
    private var overlayBlurRadiusPx = 0

    /**
     * 本次呼出要拉到的模糊半径。
     *
     * 不在这里立刻起步：模糊渐变要等浮层窗口真的画出第一帧（[onEntryAnimationStarted]）
     * 才开始，否则转场期间窗口还不可见，模糊先淡完了。
     */
    private var pendingOverlayBlurPx = 0

    /** 模糊渐变：每帧改一次窗口半径。 */
    private var overlayBlurAnimator: ValueAnimator? = null

    /** 浮层窗口当前的 LayoutParams；模糊渐变直接改它再交给 WindowManager。 */
    private var overlayParams: WindowManager.LayoutParams? = null
    /** 退场兜底：正常退场动画或完成回调未在期限内结束时，强制收场并移除窗口与触摸层。 */
    private val exitFallback = ColorOsFreeformOverlayExitFallback(
        handler = handler,
        currentOverlay = { overlay },
        listener = listener,
        trace = trace,
        logFailure = ::logOverlayFailure,
        retractDurationMs = { lastSettings.radialRetractDurationMs },
        durationScale = { SystemMotion.durationScale() },
        removeOverlay = ::removeOverlay,
    )

    /**
     * 预热浮层：把 Compose 的一次性成本（类加载、Skia、字体、首次组合与布局）挪到开机后的空闲时段。
     *
     * 首次呼出时现场创建，首帧需数百毫秒才出现，表现为一张冻结的画面：无法选择、无法滑动，
     * 只能等抬手后点空白关闭。
     * 这里用一个 1×1、几乎全透明、不可触摸的窗口走完整条链路，400ms 后移除。
     * 仅属优化：任何一步失败均丢弃，不影响真实手势。
     */
    internal fun prewarmOverlay() {
        var view: CornerRadialOverlayView? = null
        try {
            view = CornerRadialOverlayView(context, listener, debug)
            val params = overlayWindow.createOverlayParams(overlayWindowType)
            params.width = 1
            params.height = 1
            params.alpha = 0.01f
            windowManager.addView(view, params)
            view.begin(
                side = io.github.hoerire.free.gesture.CornerSide.Right,
                catalog = catalogSnapshot,
                x = 0f,
                y = 0f,
                hitRangeDp = lastSettings.radialHitRangeDp,
                iconSizeDp = lastSettings.radialIconSizeDp,
                radiusPercent = lastSettings.radialRadiusPercent,
                expandDurationMs = lastSettings.radialExpandDurationMs,
                retractDurationMs = lastSettings.radialRetractDurationMs,
                keepOpen = false,
                hideMore = lastSettings.radialHideMore,
                shimmerEnabled = lastSettings.radialShimmerEnabled,
                shimmer = lastSettings.radialShimmer,
            )
            trace("SYSTEM_OVERLAY_PREWARM_STARTED")
        } catch (_: Throwable) {
            // 预热失败不影响真手势。
        }
        val warm = view ?: return
        handler.postDelayed(
            {
                try {
                    warm.disposeOverlay()
                    windowManager.removeViewImmediate(warm)
                } catch (_: Throwable) {
                }
                trace("SYSTEM_OVERLAY_PREWARM_DONE")
            },
            OVERLAY_PREWARM_LIFETIME_MS,
        )
    }

    /** 创建并显示菜单浮层；没有任何可画格子时直接跳过并返回 false，不创建窗口与触摸层。 */
    internal fun showOverlay(
        side: io.github.hoerire.free.gesture.CornerSide,
        x: Float,
        y: Float,
    ): Boolean {
        onMenuSessionStarted()
        removeOverlay()
        // 菜单呼出时收掉「更多」面板：面板是应用层之上的 overlay，留着会盖住菜单，
        // 也会盖住随后打开的小窗。这里只做这一件事，面板内部状态机不动。
        if (sidebar.isPanelActive()) {
            sidebar.cancel()
            debug("SYSTEM_MORE_PANEL_CLOSED_BY_OVERLAY")
        }
        overlayAtLeft = side == io.github.hoerire.free.gesture.CornerSide.Left

        val hitRangeDp = lastSettings.radialHitRangeDp
        // 先按这一侧选定的分组取条目：左右两侧可以显示互不相同的两组应用。
        val sideCatalog = radialCatalogFor(side, catalogSnapshot)
        val sideGroup = lastSettings.groupForSide(left = side == CornerSide.Left)
        debug(
            "SYSTEM_OVERLAY_HIT_RANGE_" + hitRangeDp + "DP_" +
                (hitRangeDp * context.resources.displayMetrics.density).toInt() + "PX_" +
                "SIDE_" + side.name +
                "_GROUP_" + sideGroup.name +
                "_APPS_" + sideCatalog.radialApps.size +
                "_PANEL_" + catalogSnapshot.panelApps.size +
                "_BLACKLIST_" + lastSettings.blacklistPackages.size,
        )
        if (sideCatalog.radialApps.isEmpty()) {
            // 目录尚未就绪时菜单只有「更多」一格；触发一次刷新，下次呼出恢复。
            debug("SYSTEM_CATALOG_EMPTY_REFRESH")
            refreshCatalog()
        }
        if (!RadialSlots.hasMenuSlot(sideCatalog.radialApps.size, lastSettings.radialHideMore)) {
            // 没有可画的格子（应用格为 0 且隐藏「更多」入口）：不创建菜单窗口与触摸层。
            // 空浮层没有 Compose 内容，收场回调不会到来，透明触摸层会永久拦住整机输入。
            debug("SYSTEM_OVERLAY_SKIP_EMPTY_MENU")
            cancelGesture()
            return false
        }
        // 保持挂起只影响「抬手后是否收起」，与窗口是否可触摸无关：
        // 触摸统一由 attachTouchRegion() 那块小窗口接住。
        val keepOpen = lastSettings.radialKeepOpen
        val blurTargetPx = overlayWindow.overlayBlurRadiusPx(lastSettings.backdropLevel)
        stopBlur()
        pendingOverlayBlurPx = blurTargetPx
        // 模糊从 0 半径起步，随菜单展开逐帧拉开：窗口创建时就把标记挂上（半径 0 不可见），
        // 否则第一帧会是"整屏突然糊掉"。
        val initialBlurPx = if (blurTargetPx > 0) 0 else ColorOsFreeformOverlayWindow.NO_OVERLAY_BLUR
        // 层级按"此刻输入法是否真的可见"决定。键盘刚收起（或本来没起）时不能用输入法层：
        // 该层会随输入法退场一起被隐藏/动画，浮层已绘制却不可见，
        // 表现就是"从应用返回桌面后立刻呼出，菜单一下子全展开、没有展开动画"。
        overlayWindowType = overlayWindow.overlayTypeForCurrentIme()
        trace("SYSTEM_OVERLAY_LAYER_" + overlayWindowType)
        val params = overlayWindow.createOverlayParams(overlayWindowType, initialBlurPx)
        var view: CornerRadialOverlayView? = null
        return try {
            view = CornerRadialOverlayView(context, listener, debug)
            // 每次呼出都按当前设置初始化遮罩浓度：设置变化时浮层通常不存在，
            // 只靠 applySettings 里的注入会漏掉"改完再呼出"这条路径。
            view.setBackdropAlpha(ModulePreferences.backdropShadeAlpha(lastSettings.backdropLevel))
            view.begin(
                side = side,
                catalog = sideCatalog,
                x = x,
                y = y,
                hitRangeDp = hitRangeDp,
                iconSizeDp = lastSettings.radialIconSizeDp,
                radiusPercent = lastSettings.radialRadiusPercent,
                expandDurationMs = lastSettings.radialExpandDurationMs,
                retractDurationMs = lastSettings.radialRetractDurationMs,
                keepOpen = keepOpen,
                hideMore = lastSettings.radialHideMore,
                shimmerEnabled = lastSettings.radialShimmerEnabled,
                shimmer = lastSettings.radialShimmer,
            )
            overlay = view
            // 菜单展开才读侧边栏目录：Provider 按需启动，早读必然失败。
            if (hasSidebarPins()) refreshSidebarEntries()
            try {
                windowManager.addView(view, params)
                overlayParams = params
                trace("SYSTEM_OVERLAY_SHOWN_" + overlayWindowType)
                trace("SYSTEM_OVERLAY_TYPE_" + overlayWindowType)
            } catch (caught: RuntimeException) {
                // 输入法层的窗口类型被系统拒绝时，退回普通悬浮窗，至少保证菜单可用。
                val fallback =
                    overlayWindow.createOverlayParams(ColorOsFreeformOverlayWindow.FALLBACK_OVERLAY_TYPE, initialBlurPx)
                windowManager.addView(view, fallback)
                overlayParams = fallback
                overlayWindowType = ColorOsFreeformOverlayWindow.FALLBACK_OVERLAY_TYPE
                logger(Log.WARN, "SYSTEM_OVERLAY_TYPE_FALLBACK_" + ColorOsFreeformOverlayWindow.FALLBACK_OVERLAY_TYPE, caught)
            }
            // 主窗口只是画；点选必须另有人接。
            touchRegion.attach(overlayWindowType, overlay?.isKeepOpen() == true)
            // 模糊由 onEntryAnimationStarted 拉起：和菜单入场动画同一帧起步。
            true
        } catch (error: LinkageError) {
            handleOverlayFailure(view, "SYSTEM_OVERLAY_ADD_FAILED", error)
            false
        } catch (caught: RuntimeException) {
            handleOverlayFailure(view, "SYSTEM_OVERLAY_ADD_FAILED", caught)
            false
        }
    }

    private fun handleOverlayFailure(
        view: CornerRadialOverlayView?,
        diagnosticCode: String,
        throwable: Throwable,
    ) {
        cancelGesture()
        if (view != null) {
            overlay = view
            // 菜单展开才读侧边栏目录：Provider 按需启动，早读必然失败。
            if (hasSidebarPins()) refreshSidebarEntries()
            removeOverlay()
        } else {
            overlay = null
        }
        logOverlayFailure(diagnosticCode, throwable)
    }

    /** 预览从哪个下角出现：两侧都开时优先右侧——右侧在设置页里不压住滑条，观感更自然。 */
    private fun previewCornerSide(): CornerSide =
        if (lastSettings.rightCornerEnabled) CornerSide.Right else CornerSide.Left

    /**
     * 命中范围预览：把菜单以「仅展示」的形态拉到当前界面底部角落。
     *
     * 与 [showOverlay] 的差别只在三处：不碰手势引擎、不挂触摸层、窗口背景不压暗；
     * 图标、布局与绘制全部复用同一个 [CornerRadialOverlayView]。
     * 已经存在预览时只更新命中半径，不重建窗口（拖动会以 ~60ms 的间隔连续送达）。
     */
    internal fun showRadialPreview(hitRangeDp: Int) {
        if (!lastSettings.enabled) return
        val density = context.resources.displayMetrics.density
        val hitRangePx = ModulePreferences.coerceRadialHitRangeDp(hitRangeDp) * density
        val existing = overlay
        if (existing != null) {
            // 正在展示的是真手势菜单就不打扰它：预览只在没有浮层时接管。
            if (!existing.isPreviewMode()) return
            if (existing.isPreviewDismissing()) {
                // 刚松手又立刻继续拖：改为新建一份，避免淡出中的窗口丢弃这次拖动。
                removeOverlay()
            } else {
                existing.updatePreviewHitRadius(hitRangePx)
                scheduleRadialPreviewTimeout()
                return
            }
        }
        val side = previewCornerSide()
        overlayAtLeft = side == CornerSide.Left
        overlayWindowType = overlayWindow.overlayTypeForCurrentIme()
        val params = overlayWindow.createOverlayParams(overlayWindowType)
        val metrics = context.resources.displayMetrics
        val anchorX = if (side == CornerSide.Left) 0f else metrics.widthPixels.toFloat()
        val anchorY = metrics.heightPixels.toFloat()
        var view: CornerRadialOverlayView? = null
        try {
            view = CornerRadialOverlayView(context, listener, debug)
            // 预览只是视觉参照：不压暗设置页，否则连滑条本身都看不清。
            view.setBackdropAlpha(0f)
            view.begin(
                side = side,
                // 预览固定用默认分组（Primary），不受「第二组生效位置」影响。
                catalog = catalogSnapshot.forGroup(RadialGroup.Primary),
                x = anchorX,
                y = anchorY,
                hitRangeDp = ModulePreferences.coerceRadialHitRangeDp(hitRangeDp),
                iconSizeDp = lastSettings.radialIconSizeDp,
                radiusPercent = lastSettings.radialRadiusPercent,
                expandDurationMs = lastSettings.radialExpandDurationMs,
                retractDurationMs = lastSettings.radialRetractDurationMs,
                hideMore = lastSettings.radialHideMore,
                shimmerEnabled = lastSettings.radialShimmerEnabled,
                shimmer = lastSettings.radialShimmer,
            )
            // 预览模式下菜单直接是展开终态，且不挂手势超时。
            view.showPreview(hitRangePx)
            overlay = view
            windowManager.addView(view, params)
            overlayParams = params
            // 预览期间绝不能有触摸层：它会把设置页的滑条拖动截走。
            touchRegion.detach()
            scheduleRadialPreviewTimeout()
            trace(
                "SYSTEM_RADIAL_PREVIEW_SHOWN_" + side.name + "_" + hitRangeDp + "DP_" +
                    hitRangePx.toInt() + "PX",
            )
        } catch (error: LinkageError) {
            handleOverlayFailure(view, "SYSTEM_RADIAL_PREVIEW_FAILED", error)
        } catch (caught: RuntimeException) {
            handleOverlayFailure(view, "SYSTEM_RADIAL_PREVIEW_FAILED", caught)
        }
    }

    /** 每次更新都续一次超时：预览只在拖动期间存活，停手 5 秒内必然收起。 */
    private fun scheduleRadialPreviewTimeout() {
        handler.removeCallbacks(radialPreviewTimeout)
        handler.postDelayed(radialPreviewTimeout, RADIAL_PREVIEW_TIMEOUT_MS)
    }

    /** 收到 END 或预览超时：走浮层自己的收起动画，动画结束再由 [removeOverlay] 移除窗口。 */
    internal fun endRadialPreview() {
        handler.removeCallbacks(radialPreviewTimeout)
        val view = overlay ?: return
        if (!view.isPreviewMode()) return
        debug("SYSTEM_RADIAL_PREVIEW_END")
        view.dismissPreview()
    }

    internal fun logOverlayFailure(
        diagnosticCode: String,
        throwable: Throwable,
    ) {
        val timestamp = SystemClock.uptimeMillis()
        if (timestamp - lastOverlayFailureLogAt < OVERLAY_FAILURE_LOG_INTERVAL_MS) return
        lastOverlayFailureLogAt = timestamp
        logger(Log.WARN, diagnosticCode, throwable)
    }

    /** 当前浮层挂在哪个下角；没有浮层时按左侧兜底（只影响取哪一组图标，不影响窗口）。 */
    private fun overlaySide(): CornerSide =
        if (overlayAtLeft) CornerSide.Left else CornerSide.Right

    /**
     * 某一侧实际要显示的菜单条目。
     *
     * 分组选择只在这里解析一次：浮层、命中判定与启动路径拿到的仍然是「一组条目」，
     * 不需要知道分组的存在，打开逻辑与不分组的条目集完全一致。
     */
    private fun radialCatalogFor(side: CornerSide, snapshot: AppCatalogSnapshot): AppCatalogSnapshot =
        snapshot.forGroup(lastSettings.groupForSide(left = side == CornerSide.Left))

    /** 展开时长：设置值 × 系统「动画时长缩放」，与浮层里的图标动画同一口径。 */
    private fun overlayEntryDurationMillis(): Long =
        SystemMotion.scaledMillis(
            lastSettings.radialExpandDurationMs.toLong(),
            SystemMotion.durationScale(),
        ).toLong()

    /** 收回时长：取消与选中后收起共用设置里的那一个值。 */
    private fun overlayRetractDurationMillis(): Long =
        SystemMotion.scaledMillis(
            lastSettings.radialRetractDurationMs.toLong(),
            SystemMotion.durationScale(),
        ).toLong()

    /**
     * 启动后的模糊淡出时长。
     *
     * 固定 200ms（不跟随完整收回动画：小窗已启动，不应长期保持模糊），但不超过收回时长：
     * 用户把收回调到 100ms 时窗口早已移除，模糊无须拖得更长。
     */
    private fun overlayCommitBlurFadeMillis(): Long =
        minOf(COMMIT_BLUR_FADE_MILLIS, overlayRetractDurationMillis())

    /**
     * 浮层的背景模糊按给定时长淡入/淡出。
     *
     * 模糊是窗口级效果（[ColorOsFreeformOverlayWindow.FLAG_BLUR_BEHIND] + 半径），Compose 碰不到它，也没有逐帧的原生
     * 通道；这里每帧改一次半径再交给 WindowManager。窗口本身每一帧都在重绘（菜单动画），
     * 这次 relayout 会搭在同一轮 traversal 上，不会额外触发一轮绘制。
     *
     * 时长与菜单一致（取设置里的展开/收回时长，同样跟随系统动画缩放）。
     * 中途反向时从当前半径接着走，不会跳变。
     */
    internal fun rampOverlayBlur(toPx: Int, durationMillis: Long) {
        val params = overlayParams ?: return
        overlayBlurAnimator?.cancel()
        overlayBlurAnimator = null
        if (!ValueAnimator.areAnimatorsEnabled() || durationMillis <= 0L) {
            applyOverlayBlurRadius(params, toPx)
            return
        }
        val fromPx = overlayBlurRadiusPx
        if (fromPx == toPx) return
        overlayBlurAnimator =
            ValueAnimator.ofInt(fromPx, toPx).apply {
                duration = durationMillis
                interpolator = AccelerateDecelerateInterpolator()
                addUpdateListener { animation ->
                    applyOverlayBlurRadius(params, animation.animatedValue as Int)
                }
                start()
            }
        trace("SYSTEM_OVERLAY_BLUR_RAMP_" + fromPx + "_" + toPx + "_" + durationMillis)
    }

    /** 把当前半径写进窗口参数并交给 WindowManager；接口取不到时保持原样。 */
    private fun applyOverlayBlurRadius(params: WindowManager.LayoutParams, radiusPx: Int) {
        val view = overlay ?: return
        if (overlayBlurRadiusPx == radiusPx) return
        if (!overlayWindow.setBlurRadius(params, radiusPx)) return
        overlayBlurRadiusPx = radiusPx
        // 半径归零时把标记一起摘掉，不留下一个空的模糊层；再拉开时重新挂上。
        params.flags =
            if (radiusPx > 0) {
                params.flags or ColorOsFreeformOverlayWindow.FLAG_BLUR_BEHIND
            } else {
                params.flags and ColorOsFreeformOverlayWindow.FLAG_BLUR_BEHIND.inv()
            }
        try {
            windowManager.updateViewLayout(view, params)
        } catch (caught: RuntimeException) {
            logger(Log.WARN, "SYSTEM_OVERLAY_BLUR_RAMP_FAILED", caught)
        }
    }

    /**
     * 取一层只给「更多」面板用的背景窗口。
     *
     * 与 [showOverlay] 的区别：没有菜单入场动画，不挂触摸层，不设菜单超时；
     * 窗口本身不可触摸也不可聚焦。回退到内建面板时由
     * [ColorOsFreeformMorePanel.showBuiltInMorePanel] 换成可触摸参数，
     * 因此背景层只需要在面板使用期间存在。
     *
     * 目录照样取当前快照：内建面板直接读它（[CornerRadialOverlayView] 的面板列表）。
     */
    internal fun ensurePanelBackdrop(side: CornerSide, x: Float, y: Float) {
        if (overlay != null) return
        onMenuSessionStarted()
        overlayAtLeft = side == CornerSide.Left
        overlayWindowType = overlayWindow.overlayTypeForCurrentIme()
        // 面板自己负责背景：这一层保持完全透明、不可触摸，也不挂模糊。
        val params = overlayWindow.createOverlayParams(overlayWindowType)
        var view: CornerRadialOverlayView? = null
        try {
            view = CornerRadialOverlayView(context, listener, debug)
            view.setBackdropAlpha(ModulePreferences.backdropShadeAlpha(lastSettings.backdropLevel))
            view.setHideMore(lastSettings.radialHideMore)
            val backdropCatalog = radialCatalogFor(side, catalogSnapshot)
            view.begin(
                side = side,
                catalog = backdropCatalog,
                x = x,
                y = y,
                keepOpen = true,
                hideMore = true,
                backdropOnly = true,
            )
            overlay = view
            windowManager.addView(view, params)
            overlayParams = params
            touchRegion.detach()
            trace("SYSTEM_PANEL_BACKDROP_SHOWN")
        } catch (caught: RuntimeException) {
            handleOverlayFailure(view, "SYSTEM_PANEL_BACKDROP_FAILED", caught)
        } catch (error: LinkageError) {
            handleOverlayFailure(view, "SYSTEM_PANEL_BACKDROP_FAILED", error)
        }
    }

    internal fun removeOverlay() {
        // 预览超时只属于预览窗口：窗口不管以哪条路径收场，都不该再留着这个回调。
        handler.removeCallbacks(radialPreviewTimeout)
        exitFallback.cancel()
        val view = overlay ?: return
        // 不引入"最短可见时长"：把移除推迟到临界点可以规避闪烁，
        // 但会用延迟换取视觉稳定，代价是每次收起都要等待。
        // 这里立即移除；若仍出现闪烁，应在渲染层解决，不以延迟状态变更规避。
        // 触摸窗口必须和主窗口同生共死：主窗口已经不可触摸，留下触摸窗口就等于
        // 一块看不见的板子盖在菜单区域上。
        touchRegion.detach()
        overlay = null
        // 窗口即将移除：模糊渐变与其引用的参数一并回收，避免下一帧仍修改已移除的窗口。
        stopBlur()
        pendingOverlayBlurPx = 0
        overlayParams = null
        if (sidebar.isPending) sidebar.cancel()
        trace("SYSTEM_OVERLAY_REMOVE")
        val failure = view.disposeOverlay()
        try {
            windowManager.removeViewImmediate(view)
        } catch (caught: RuntimeException) {
            if (caught is IllegalArgumentException) {
                // 已经被系统移掉了，本地所有权也要一并清空。
            } else {
                logger(Log.WARN, "SYSTEM_OVERLAY_REMOVE_FAILED", caught)
            }
        }
        if (failure != null) logOverlayFailure("SYSTEM_OVERLAY_DISPOSE_FAILED", failure)
    }

    /**
     * 菜单入场动画刚开始（窗口已画出第一帧）：模糊与它同一条时间线拉开。
     *
     * 不能提前到 addView 之后：从应用返回桌面时窗口要等转场结束才参与合成，
     * 提前跑完的模糊等于没有。
     */
    internal fun onEntryAnimationStarted(view: CornerRadialOverlayView) {
        if (overlay !== view) return
        val target = pendingOverlayBlurPx
        pendingOverlayBlurPx = 0
        if (target <= 0) return
        trace("SYSTEM_OVERLAY_BLUR_RAMP_START_" + target)
        rampOverlayBlur(target, overlayEntryDurationMillis())
    }

    internal fun onBackdropExitStarted() {
        armExitFallback()
        // 取消/超时：模糊跟着同一条收起动画（设置里的收回时长）淡出，窗口移除时已归零。
        rampOverlayBlur(0, overlayRetractDurationMillis())
    }

    /** 布置退场兜底：正常动画结束会走 [removeOverlay] 取消它；到期仍未收场时强制完成收场并移除窗口与触摸层。 */
    internal fun armExitFallback() = exitFallback.arm()

    /** 停掉模糊渐变并把半径归零；面板接管背景或窗口移除前调用。 */
    internal fun stopBlur() {
        overlayBlurAnimator?.cancel()
        overlayBlurAnimator = null
        overlayBlurRadiusPx = 0
    }

    /**
     * 换用新的窗口参数；内建「更多」面板与背景让位时整份替换。
     *
     * 抛出的异常由调用方处理；参数只在更新成功后记为当前值。
     */
    internal fun useWindowParams(view: CornerRadialOverlayView, params: WindowManager.LayoutParams) {
        windowManager.updateViewLayout(view, params)
        overlayParams = params
    }

    /** 菜单选中应用或快捷方式后：模糊在收回时长内淡出，不跟随完整的缩回动画。 */
    internal fun fadeBlurAfterCommit() {
        rampOverlayBlur(0, overlayCommitBlurFadeMillis())
    }

    /**
     * 应用目录的新快照；调用方在主线程调用，并已确认它与当前设置一致。
     */
    internal fun applyCatalogSnapshot(snapshot: AppCatalogSnapshot) {
            catalogSnapshot = snapshot
            // 浮层只认识「一组」条目：按它当前所在的那一侧取对应分组再刷新图标。
        overlay?.updateRadialAppearance(radialCatalogFor(overlaySide(), snapshot))
    }

    private companion object {
        /**
         * 选中目标后模糊淡出的时长。
         *
         * 比缩回动画（500ms）短：应用是并行启动的，小窗出现后不该长时间蒙着一层糊。
         * 200ms 既消除了「啪一下」，又不会盖住已经起来的窗口。
         */
        const val COMMIT_BLUR_FADE_MILLIS = 200L
        const val OVERLAY_FAILURE_LOG_INTERVAL_MS = 10_000L
        /** 预热浮层的最长存活时间：超时没等到键盘就撤掉，不留空窗口。 */
        const val OVERLAY_PREWARM_LIFETIME_MS = 400L
        /** 命中范围预览的无消息超时：设置页停止拖动后兜底收起浮层。 */
        const val RADIAL_PREVIEW_TIMEOUT_MS = 5_000L
    }
}

/**
 * 菜单浮层的窗口参数：主窗口与内建「更多」面板窗口的 LayoutParams，以及背景模糊的反射入口。
 *
 * 只生成参数并调用 LayoutParams 的隐藏接口，不持有窗口；
 * 窗口的创建、更新与移除在 [ColorOsFreeformOverlayHost]。
 *
 * @param isInputMethodVisible 输入法此刻是否可见；决定浮层挂在哪一层。
 */
internal class ColorOsFreeformOverlayWindow(
    private val context: Context,
    private val logger: (priority: Int, code: String, throwable: Throwable?) -> Unit,
    private val currentSettings: () -> ModuleSettingsSnapshot,
    private val isInputMethodVisible: () -> Boolean,
) {
    /** 设置快照与协调器共用：每次读取都取最新值。 */
    private val lastSettings: ModuleSettingsSnapshot get() = currentSettings()
    /** 模糊接口取不到只记一次：每次呼出都记会把日志刷满。 */
    private var blurUnavailableLogged = false

    /**
     * 内建「更多」面板的窗口参数。
     *
     * 与菜单主窗口的唯一区别是**可触摸**。回退到内建面板时系统侧边栏未接收输入事件，
     * 如果窗口还带 FLAG_NOT_TOUCHABLE、触摸层又被摘掉，面板就收不到任何点击，
     * 下一次按下会被 monitor 当成"点空白"直接把它关掉
     * 同时去掉 FLAG_NOT_FOCUSABLE，让返回键能关闭面板。
     */
    internal fun createPanelParams(type: Int): WindowManager.LayoutParams {
        return WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            type,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.FILL
            // 主动申请高刷：菜单展开/收起、选中与流光都是逐帧动画，
            // 不声明时 WMS 会按内容省电策略压低到 120 甚至 60。
            preferredRefreshRate = PREFERRED_REFRESH_RATE
            layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            setFitInsetsTypes(0)
            windowAnimations = 0
            title = "FreeCornerOverlay"
        }
    }

    /**
     * 菜单主窗口的参数：只负责「画」，一律不接收触摸。
     *
     * 触摸由另建的 [CornerTouchRegionView] 接住——它覆盖整屏（底部手势条除外），
     * 所以菜单打开期间点击/滑动不会落到下层应用；菜单之外按下即关闭。
     * 主窗口自身带 FLAG_NOT_TOUCHABLE，因此不消耗系统的窗口内触摸判据。
     */
    internal fun createOverlayParams(
        type: Int,
        blurRadiusPx: Int = NO_OVERLAY_BLUR,
    ): WindowManager.LayoutParams {
        return WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            type,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.FILL
            layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            setFitInsetsTypes(0)
            windowAnimations = 0
            title = "FreeCornerOverlay"
            // 压暗由 Compose 那一层绘制（遮罩浓度可调），窗口本身不参与调暗。
            // 模糊是另一档开关：只有开启「系统模糊」才把半径交给系统合成；关闭时窗口表面完全透明。
            // 允许以 0 半径挂上标记：模糊随菜单淡入，窗口创建时先不给半径，
            // 由 [ColorOsFreeformOverlayHost.rampOverlayBlur] 逐帧拉开。
            if (blurRadiusPx >= 0) applyBlurBehind(blurRadiusPx)
        }
    }

    /**
     * 给浮层窗口挂上系统的背景模糊。
     *
     * 走窗口自带的那一档（[FLAG_BLUR_BEHIND] + LayoutParams#setBlurBehindRadius）：
     * WindowManagerService 把半径写进窗口表面的 SurfaceControl，由 SurfaceFlinger 合成时
     * 模糊窗口下方的内容，和系统面板同一套实现，模块不自己画近似磨砂。
     */
    internal fun WindowManager.LayoutParams.applyBlurBehind(radiusPx: Int) {
        if (!applyBlurRadius(radiusPx)) return
        flags = flags or FLAG_BLUR_BEHIND
    }

    /**
     * 反射设置窗口的模糊半径；接口缺失时只提示一次并返回 false。
     *
     * `setBlurBehindRadius` 是隐藏 API，两处调用（创建窗口、逐帧渐变）共用这一份查找，
     * 避免同一接口在两处写法不一致。
     */
    internal fun WindowManager.LayoutParams.applyBlurRadius(radiusPx: Int): Boolean {
        val setter = OemReflection.findMethod(javaClass, "setBlurBehindRadius", Integer.TYPE)
        if (setter == null) {
            if (!blurUnavailableLogged) {
                blurUnavailableLogged = true
                logger(Log.WARN, "SYSTEM_OVERLAY_BLUR_UNAVAILABLE", null)
            }
            return false
        }
        return runCatching { setter.invoke(this, radiusPx) }.isSuccess
    }

    /** 模糊半径按 dp 折算：与系统面板的模糊在同一量级，不同密度下观感一致。 */
    internal fun overlayBlurRadiusPx(level: Int): Int =
        (ModulePreferences.backdropBlurDp(level) * context.resources.displayMetrics.density).toInt()

    /**
     * 浮层该挂哪一层。
     *
     * 输入法真的在屏上时用输入法对话框层（压在键盘之上，否则键盘会盖住菜单）；
     * 其余时候一律用普通悬浮层——输入法层会随键盘退场一起被隐藏/动画，
     * 键盘刚收起的那几百毫秒里浮层即使已经画出来也看不见。
     */
    internal fun overlayTypeForCurrentIme(): Int =
        if (runCatching { isInputMethodVisible() }.getOrDefault(false)) {
            OVERLAY_WINDOW_TYPE
        } else {
            FALLBACK_OVERLAY_TYPE
        }


    /** 给窗口参数设置模糊半径；接口缺失时只提示一次并返回 false。 */
    internal fun setBlurRadius(params: WindowManager.LayoutParams, radiusPx: Int): Boolean =
        params.applyBlurRadius(radiusPx)
    

    companion object {
        // 窗口层级取值：APPLICATION_OVERLAY=111000，INPUT_METHOD=131000。
        // 用 APPLICATION_OVERLAY 时键盘一弹出就盖住菜单，故选输入法对话框层（141000），
        // 只压在键盘之上，仍低于状态栏等更高层系统窗口。被系统拒绝时回落到 APPLICATION_OVERLAY。
        /**
         * 输入法对话框层的窗口类型：压在其它窗口与键盘之上。
         *
         * 只在输入法真的可见时使用（见 [overlayTypeForCurrentIme]）：键盘退场期间这一层
         * 会随之隐藏，浮层出现「已绘制但不可见」的空窗期。
         *
         * 呼出时"画面向屏幕内滑一下又滑回去"是窗口自身的进入动画，不是 IME 区域变化，
         * 由 [createOverlayParams] 里的 windowAnimations = 0 关闭，与这个类型无关。
         */
        const val OVERLAY_WINDOW_TYPE = WindowManager.LayoutParams.TYPE_INPUT_METHOD_DIALOG
        const val FALLBACK_OVERLAY_TYPE = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        /** `WindowManager.LayoutParams.FLAG_BLUR_BEHIND`；隐藏常量，值为 0x4。 */
        const val FLAG_BLUR_BEHIND = 0x00000004
        /** [createOverlayParams] 的「不挂模糊」取值：>= 0 表示要挂，0 表示先挂标记但不给半径。 */
        const val NO_OVERLAY_BLUR = -1
        /** 浮层窗口申请的刷新率：165Hz 屏上直接跑满，其它屏由系统取最接近的一档。 */
        const val PREFERRED_REFRESH_RATE = 165f
    }
}

/**
 * 菜单浮层的退场兜底：正常退场动画结束会取消它；到期仍未收场时强制完成收场并移除窗口与触摸层。
 *
 * 收场方式与等待时长由 [RadialExitPolicy] 判定；本类只负责投递、令牌校验与调用宿主收场回调。
 *
 * @param handler 主线程 Handler；兜底回调经它投递。
 * @param currentOverlay 当前浮层；迟到的兜底不得操作已被替换的新窗口。
 * @param listener 浮层回调；组合层完成回调缺席时经它请求协调器收场。
 * @param trace 诊断日志出口。
 * @param logFailure 失败日志出口。
 * @param retractDurationMs 设置里的收回时长（毫秒）。
 * @param durationScale 系统动画时长缩放。
 * @param removeOverlay 宿主移除窗口与触摸层的入口。
 */
internal class ColorOsFreeformOverlayExitFallback(
    private val handler: Handler,
    private val currentOverlay: () -> CornerRadialOverlayView?,
    private val listener: CornerRadialOverlayView.Listener,
    private val trace: (String) -> Unit,
    private val logFailure: (String, Throwable) -> Unit,
    private val retractDurationMs: () -> Int,
    private val durationScale: () -> Float,
    private val removeOverlay: () -> Unit,
) {
    private val tracker = RadialExitFallbackTracker()

    private var target: CornerRadialOverlayView? = null

    private var token = 0L

    private val runnable = Runnable(::run)

    /** 布置兜底；已有兜底会被新的替换，时长判断见 [RadialExitPolicy.fallbackDelayMs]。 */
    fun arm() {
        val view = currentOverlay() ?: return
        target = view
        token = tracker.arm()
        handler.removeCallbacks(runnable)
        val delayMs =
            RadialExitPolicy.fallbackDelayMs(
                retractDurationMs = retractDurationMs(),
                durationScale = durationScale(),
            )
        handler.postDelayed(runnable, delayMs)
    }

    /** 浮层已正常移除或重新呼出：作废未触发的兜底。 */
    fun cancel() {
        handler.removeCallbacks(runnable)
        tracker.cancel()
        target = null
    }

    /** 兜底到点：先走组合层完成回调；缺席或失败时强制请求收场，仍残留则移除窗口与触摸层。 */
    private fun run() {
        val view = target ?: return
        target = null
        if (!tracker.isCurrent(token, currentOverlay() === view)) return
        trace("SYSTEM_OVERLAY_EXIT_FALLBACK")
        runCatching { view.completeRadialExit() }
            .onFailure { logFailure("SYSTEM_OVERLAY_EXIT_FALLBACK_FAILED", it) }
        if (currentOverlay() === view) {
            trace("SYSTEM_OVERLAY_EXIT_FALLBACK_FORCE")
            runCatching { listener.onDismissRequested() }
                .onFailure { logFailure("SYSTEM_OVERLAY_EXIT_FALLBACK_FAILED", it) }
        }
        if (currentOverlay() === view) removeOverlay()
    }
}
