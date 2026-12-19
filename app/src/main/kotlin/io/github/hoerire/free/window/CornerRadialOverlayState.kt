package io.github.hoerire.free.window

import android.os.SystemClock
import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.config.PinnedTarget
import io.github.hoerire.free.config.RadialShimmer
import io.github.hoerire.free.gesture.CornerSide
import io.github.hoerire.free.gesture.GesturePoint
import io.github.hoerire.free.gesture.RadialLayout
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.logic.RadialBackdropCurve
import io.github.hoerire.free.logic.RadialExitMode
import io.github.hoerire.free.logic.RadialExitPolicy
import io.github.hoerire.free.logic.RadialHitRules
import io.github.hoerire.free.logic.RadialMorePlateScale
import io.github.hoerire.free.logic.RadialSelectionTracker
import io.github.hoerire.free.platform.coloros.AppCatalogSnapshot
import kotlin.math.roundToInt

/**
 * 底角手势菜单浮层的会话状态：视图、动画、绘制与命中判定共用同一份。
 *
 * Compose 状态供组合与绘制阶段读取；普通字段只在主线程读写。字段之间不互相初始化，
 * 每次呼出由 [beginSession] 复位。
 *
 * @param debug 诊断日志出口，只传给选中格跟踪。
 */
internal class CornerRadialOverlayState(debug: (String) -> Unit) {
    /** 最近一次成功布局所用的窗口尺寸（像素）。 */
    var lastLayoutWidthPx = 0
    var lastLayoutHeightPx = 0

    /** 菜单与面板的尺寸参数；null 表示当前没有任何可画的格子。 */
    val metricsState = mutableStateOf<AdaptiveOverlayMetrics?>(null)

    /** 菜单的扇形布局。 */
    val layoutState = mutableStateOf(EMPTY_LAYOUT)

    /** 内建「更多」面板模式：浮层只画面板，菜单按交接淡出。 */
    val panelModeState = mutableStateOf(false)

    /**
     * 只作「更多」面板的背景层：不画菜单、不播入场动画、不挂菜单超时。
     *
     * 返回手势下拉与底角菜单无关，不能借菜单的浮层来建面板；面板仍需要一层窗口来承载退场与遮罩的让位。
     */
    val backdropOnlyState = mutableStateOf(false)

    /**
     * 命中范围预览：拖动设置页滑条时的「仅展示」模式。
     *
     * 不接触摸、不参与选格，只把菜单按展开终态常驻在底部角落，并在每格图标外面画出命中半径；
     * 生命周期由宿主在拖动结束或超时时结束。
     */
    val previewModeState = mutableStateOf(false)
    val previewHitRadiusPxState = mutableFloatStateOf(0f)

    /** 遮罩浓度（0..1），由设置注入；0 表示完全透明。 */
    val backdropAlphaState = mutableStateOf(RadialBackdropCurve.BACKDROP_ALPHA)

    /** 入场进度（0..1）：入场正向推进，收起沿同一条进度退回。 */
    val entryProgress = Animatable(0f)

    /** 本次呼出的入场动画是否已经开始过；从更多面板返回菜单时不重播。 */
    var entryAnimationPlayed = false

    /** 入场动画是否已经放行提交；没播完就抬手属于误触，不启动应用。 */
    @Volatile var entrySettled = false

    /** 面板接管时冻结的展开进度，以及交接期间绘制菜单所用的布局与尺寸。 */
    val handoffEntryProgress = mutableFloatStateOf(0f)
    val handoffLayoutState = mutableStateOf(EMPTY_LAYOUT)
    val handoffMetricsState = mutableStateOf<RadialVisualMetrics?>(null)

    var catalog = AppCatalogSnapshot()

    /** 菜单各格的绘制用位图。 */
    val radialImages = mutableStateOf<List<CornerRadialImage>>(emptyList())

    /** 更多面板各条目的图标，按固定项索引。 */
    var panelImages: Map<PinnedTarget, ImageBitmap> = emptyMap()

    var side = CornerSide.Right
    var radialHitRangeDp = ModulePreferences.DEFAULT_RADIAL_HIT_RANGE_DP
    var radialIconSizeDp = ModulePreferences.DEFAULT_RADIAL_ICON_SIZE_DP

    /** 菜单半径百分比：左右两侧共用，随每次呼出由设置注入。 */
    var radialRadiusPercent = ModulePreferences.DEFAULT_RADIAL_RADIUS_PERCENT

    /** 展开、收回时长（毫秒）：由设置的「展开时长」「收回时长」传入。 */
    var expandDurationMs = ModulePreferences.DEFAULT_RADIAL_EXPAND_DURATION_MS
    var retractDurationMs = ModulePreferences.DEFAULT_RADIAL_RETRACT_DURATION_MS

    /** 流光特效：常亮光圈、星头与运动轨迹（动态），独立于选中光圈。 */
    var shimmerEnabled = ModulePreferences.DEFAULT_RADIAL_SHIMMER_ENABLED

    /** 选中流光的可调参数，随每次呼出由设置注入。 */
    var shimmer = RadialShimmer()

    /** 浮层显示时刻（uptimeMillis）：呼出手势的抬手会作为 tap 落到触摸窗口，静默窗口从这一刻起算。 */
    var shownAtUptime = 0L

    /** 「保持挂起」：松手后保留浮层等用户点选；入场放行之前松手时即使扫过格子也不提交。 */
    var keepOpen = false

    /** 隐藏「更多」入口：圆盘只保留应用格。 */
    var hideMore = false

    /** 手指的最新位置：命中判定读取。 */
    var latestX = 0f
    var latestY = 0f

    /**
     * 手指当前位置（绘制阶段读取）。
     *
     * 用 Compose 状态而不是普通字段：MOVE 每帧都更新，Canvas 直接读它，只在绘制阶段失效重绘，
     * 不触发整棵树重组；菜单的跟随距离拉伸由它驱动。
     */
    val fingerX = mutableFloatStateOf(0f)
    val fingerY = mutableFloatStateOf(0f)

    /** 选中格的跟踪：换格、回拉取消与逐格震动的判定。 */
    val selection = RadialSelectionTracker(debug)

    /** 选中格的 Compose 状态，驱动选中光圈动画；没有选中格时为 [RadialHitRules.NO_SELECTION]。 */
    val selectedIndexState = mutableIntStateOf(RadialHitRules.NO_SELECTION)

    /** 收起请求已发出：此后不再接受选格。 */
    var dismissing = false

    /** 已通知宿主移除窗口；收起只有一个出口，不能重复通知。 */
    var dismissNotified = false

    /**
     * 收起动画进行中。
     *
     * 取消手势时沿入场轨迹缩回底角，动画结束后通知宿主移除窗口。
     * 选中目标时先交付启动请求；普通应用与动画并行的，取屏工具需要先移除浮层。
     */
    val retracting = mutableStateOf(false)

    /** 系统动画开关的缓存（组合里写入），供非组合上下文的收起判定读取。 */
    var exitAnimationsEnabled = true

    /** 组合内容是否已经挂载：未挂载时退场动画与完成回调都不存在。 */
    var contentComposed = false

    var disposed = false

    /** 当前收起按内容与系统动画状态走哪条收场路径；判断见 [RadialExitPolicy]。 */
    val exitMode: RadialExitMode
        get() =
            RadialExitPolicy.exitMode(
                hasDrawableContent = metricsState.value != null,
                contentComposed = contentComposed,
                animationsEnabled = exitAnimationsEnabled,
            )

    /**
     * 开始一次新的呼出：写入本次的设置与目录，并把会话状态逐项复位。
     *
     * 设置值按各自的取值范围夹紧。保持挂起不改变命中判定：滑动选格与点选统一使用「命中范围」的设定值。
     *
     * @param backdropOnly 只作为更多面板的背景层。
     */
    fun beginSession(
        side: CornerSide,
        catalog: AppCatalogSnapshot,
        x: Float,
        y: Float,
        hitRangeDp: Int,
        iconSizeDp: Int,
        radiusPercent: Int,
        expandDurationMs: Int,
        retractDurationMs: Int,
        keepOpen: Boolean,
        hideMore: Boolean,
        shimmerEnabled: Boolean,
        shimmer: RadialShimmer,
        backdropOnly: Boolean,
    ) {
        this.keepOpen = keepOpen
        this.hideMore = hideMore
        this.shimmerEnabled = shimmerEnabled
        this.shimmer = shimmer
        this.side = side
        radialHitRangeDp = ModulePreferences.coerceRadialHitRangeDp(hitRangeDp)
        radialIconSizeDp = ModulePreferences.coerceRadialIconSizeDp(iconSizeDp)
        radialRadiusPercent = ModulePreferences.coerceRadialRadiusPercent(radiusPercent)
        this.expandDurationMs = ModulePreferences.coerceRadialExpandDurationMs(expandDurationMs)
        this.retractDurationMs = ModulePreferences.coerceRadialRetractDurationMs(retractDurationMs)
        shownAtUptime = SystemClock.uptimeMillis()
        entrySettled = false
        entryAnimationPlayed = false
        this.catalog = catalog
        latestX = x
        latestY = y
        fingerX.floatValue = x
        fingerY.floatValue = y
        radialImages.value = catalog.radialApps.map(::CornerRadialImage)
        // 诊断：「更多」圆盘这次按图标内容占比画到多少（主题图标带内边距时会小于 100）。
        ModuleLog.debug(ModuleLog.TAG) {
            "RADIAL_MORE_PLATE_PCT_" +
                (RadialMorePlateScale.of(radialImages.value.map { it.contentRatio }) * 100f).roundToInt()
        }
        panelImages = catalog.panelApps.associate { entry -> entry.target to entry.icon.asImageBitmap() }
        selection.reset()
        selectedIndexState.intValue = RadialHitRules.NO_SELECTION
        handoffEntryProgress.floatValue = 0f
        handoffLayoutState.value = EMPTY_LAYOUT
        handoffMetricsState.value = null
        panelModeState.value = false
        backdropOnlyState.value = backdropOnly
        previewModeState.value = false
        previewHitRadiusPxState.floatValue = 0f
        dismissing = false
        dismissNotified = false
        retracting.value = false
        contentComposed = false
    }

    companion object {
        /** 还没有布局时的占位：没有格子，半径为 0。 */
        val EMPTY_LAYOUT =
            RadialLayout(
                side = CornerSide.Right,
                origin = GesturePoint(0f, 0f),
                radius = 0f,
                itemCenters = emptyList(),
            )
    }
}
