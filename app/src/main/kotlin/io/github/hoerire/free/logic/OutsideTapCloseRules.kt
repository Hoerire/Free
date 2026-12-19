package io.github.hoerire.free.logic

import io.github.hoerire.free.gesture.ScreenRect
import io.github.hoerire.free.config.OutsideTapCloseMode
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor

/** 底部横条命中区：高 32dp，两侧各让出 15% 再放宽 6dp。 */
private const val STRIP_HEIGHT_DP = 32f
private const val STRIP_SIDE_SLACK_DP = 6f
private const val STRIP_SIDE_MARGIN_PERCENT = 15

/** 点击判定：按住超过 400ms 算长按，位移超过 8dp 算滑动。 */
private const val TAP_HOLD_LIMIT_MS = 400L
private const val TAP_DRIFT_LIMIT_DP = 8f

/** 向上位移超过 4dp 即判为上滑（变迷你窗），不当作点击处理。 */
private const val TAP_UPWARD_GUARD_DP = 4f

/**
 * 「关闭小窗」底部横条档的点击判定：一次触摸是否算「点中小窗底部的横条」。
 *
 * 横条区域对齐宿主底部条，两侧留边避免窗口下沿的左右角被误判成横条。
 * 只把「按在横条上、无明显位移、时长较短」的那一次判为点击；长按与上滑（变迷你窗）
 * 一律判否，否则会拦截宿主自身的横条手势。
 */
internal object OutsideTapCloseBottomStrip {

    /** 点是否落在小窗底部横条的命中带内。 */
    fun contains(x: Float, y: Float, window: ScreenRect, density: Float): Boolean {
        if (window.isEmpty) return false
        val stripTop = window.bottom - (STRIP_HEIGHT_DP * density).toInt()
        val slack = (STRIP_SIDE_SLACK_DP * density).toInt()
        val margin = (window.right - window.left) * STRIP_SIDE_MARGIN_PERCENT / 100
        val insideX = x >= window.left + margin - slack && x <= window.right - margin + slack
        val insideY = y >= stripTop && y <= window.bottom + slack
        return insideX && insideY
    }

    /**
     * 按下到抬手是否构成一次横条点击。
     *
     * 上滑必须按方向单独判定：底部手柄上滑（变迷你窗）速度触发、位移极小，
     * 只靠位移容差拦不住，会被当成点击把窗口关掉。
     * [window] 与 [density] 只在轮到对应判定时读取，读取顺序即判定顺序。
     */
    fun isTap(
        sameWindow: Boolean,
        heldMs: Long,
        downX: Float,
        downY: Float,
        upX: Float,
        upY: Float,
        window: () -> ScreenRect?,
        density: () -> Float,
    ): Boolean {
        if (!sameWindow) return false
        if (heldMs > TAP_HOLD_LIMIT_MS) return false
        val bounds = window() ?: return false
        if (bounds.isEmpty) return false
        if (!contains(downX, downY, bounds, density())) return false
        if (!contains(upX, upY, bounds, density())) return false
        val metrics = density()
        if (downY - upY > TAP_UPWARD_GUARD_DP * metrics) return false
        val driftX = upX - downX
        val driftY = upY - downY
        val slop = TAP_DRIFT_LIMIT_DP * metrics
        return driftX * driftX + driftY * driftY <= slop * slop
    }
}

/**
 * 小窗数量超限时的驱逐顺序：把宿主排好的待驱逐列表重排成「最旧在尾部」。
 *
 * 宿主的超限判定把浮动窗口排成一个列表（头部是最新创建的），再从尾部往前踢，
 * 于是最新的窗口反而最先被收掉。重排只改列表顺序；踢谁、怎么踢、动画怎么播
 * 全部交回宿主，关闭与创建仍落在同一次超限处理里。
 */
internal object OutsideTapCloseEvictionOrder {

    /** 排序键不可用（缺失、未读到或仍为 0）时使用的值：与「最新」等价，不会被排到尾部。 */
    const val NEWEST = Long.MAX_VALUE

    /**
     * 最近活跃时间的排序键。
     *
     * 任务号只是创建顺序，而宿主会复用同应用已有的 task：被复用的窗口编号很旧但刚刚才被激活，
     * 按编号排会认错，因此以最近活跃时间为准。取不到或仍为 0 的按「最新」处理，
     * 刚打开的窗口自然排在最前，不会被当成最旧。
     */
    fun activeKey(lastActiveTime: Long?): Long =
        if (lastActiveTime != null && lastActiveTime > 0L) lastActiveTime else NEWEST

    /**
     * 就地重排：迷你窗永远靠前，然后按最近活跃时间降序，最后用任务号降序兜底。
     * 返回顺序是否发生变化。
     *
     * 不能用「上一次 addFlexibleTask 的记录」来保护新窗口：驱逐发生在 addFlexibleTask 之前，
     * 那时记录里还是上一个窗口，反而会把新窗口推到尾部被判驱逐。
     */
    fun <T> reorderOldestLast(
        tasks: MutableList<T>,
        isMiniWindow: (T) -> Boolean,
        activeKey: (T) -> Long,
        taskId: (T) -> Int,
    ): Boolean {
        if (tasks.size <= 1) return false
        val ordered =
            tasks.sortedWith(
                compareByDescending<T> { if (isMiniWindow(it)) 1 else 0 }
                    .thenByDescending(activeKey)
                    .thenByDescending(taskId)
            )
        val untouched = ordered.indices.all { ordered[it] === tasks[it] }
        if (untouched) return false
        ordered.forEachIndexed { index, task -> tasks[index] = task }
        return true
    }
}

/** 宿主「该谁退出」裁决入口的方法名前缀：超限路径与统一裁决路径各一组。 */
private val VERDICT_ENTRIES = arrayOf(
    "updateTaskMaxNum",
    "handleFlexibleExChange",
    "determineFlexibleTaskToExit",
    "setLastFlexibleTaskToExit",
)

/**
 * 退场请求是否来自宿主的「该谁退出」裁决。
 *
 * 判据是调用栈：宿主的超限裁决与统一裁决固定经过 [VERDICT_ENTRIES] 中的入口；
 * 用户手动把窗口拖到边缘走的是拖拽入口，不经过这些方法。
 * 只认裁决入口，「自动收窗」才不会把用户的手动拖动改成关闭。
 */
internal object OutsideTapCloseExitVerdict {

    fun fromSystem(stackTrace: Array<StackTraceElement>): Boolean =
        stackTrace.any { frame -> VERDICT_ENTRIES.any { marker -> frame.methodName.contains(marker) } }
}

/**
 * 「关闭小窗」的档位闸门：当前生效的档位、环境闸门与触摸区保护标记的去留。
 *
 * 档位只在两道闸门都放行时生效：小窗交互总闸（模块总开关 ×「启用交互」）与环境闸门。
 * 总闸关闭时整组小窗能力都不介入宿主；锁屏、息屏或前台应用在排除列表内时没有需要
 * 关闭的小窗，触摸还可能穿透到下层界面，因此同样按「关闭小窗」未启用处理。
 * 横屏与游戏模式不属于环境闸门：「关闭小窗」只处理已打开的小窗，不涉及呼出手势。
 */
internal object OutsideTapCloseModePolicy {

    /** 环境闸门：宿主侧模块状态允许响应，且前台应用不在排除列表内。 */
    fun environmentAllowed(moduleActive: Boolean, foregroundExcluded: Boolean): Boolean =
        moduleActive && !foregroundExcluded

    /**
     * 当前生效的档位；任一闸门关闭时为 [OutsideTapCloseMode.Disabled]。
     *
     * [environmentActive] 取惰性求值：环境闸门要读取模块状态、前台应用与锁屏状态，而本判定
     * 位于指针事件与触摸区刷新的调用热路径；小窗交互总闸关闭时不读取。
     */
    fun activeMode(
        zoomInteractionActive: Boolean,
        environmentActive: () -> Boolean,
        configured: OutsideTapCloseMode,
    ): OutsideTapCloseMode =
        if (zoomInteractionActive && environmentActive()) {
            configured
        } else {
            OutsideTapCloseMode.Disabled
        }

    /**
     * 配置变化后是否保留触摸区保护标记。
     *
     * 保护标记表示「该任务的触摸区已并入窗外区域」，刷新触摸区时会跳过带标记的任务。
     * 档位不再生效时触摸区不再并入窗外区域，标记随之清除；保留会让刷新补算误以为
     * 该任务仍受保护而跳过。
     */
    fun protectionWanted(
        environmentActive: Boolean,
        zoomInteractionActive: Boolean,
        configured: OutsideTapCloseMode,
    ): Boolean =
        environmentActive &&
            zoomInteractionActive &&
            configured != OutsideTapCloseMode.Disabled
}

/** caption 与窗口可见边界之间的缩放比容许误差。 */
private const val CAPTION_SCALE_TOLERANCE = 0.02f

/**
 * 触摸区改写的放行闸门与坐标几何。
 *
 * 改写触摸区是为了把「窗口之外、显示区之内」并进标题输入层，使窗外点击先送到模块判定。
 * 改写只在窗口是普通小窗、菜单未展开、宿主未声明忽略扩展区，且 caption 尺寸与窗口
 * 可见边界的比例可用于坐标换算时进行；底部横条档不改写，该档只认「点小窗底部横条」。
 * 每道闸门对应一个诊断原因码，排障时可以从诊断模式直接看出是哪道闸门挡下的。
 */
internal object OutsideTapCloseRegionPolicy {

    /** 放弃改写的原因码；名称即诊断日志 REGION_FAIL_ 的后缀，不得改动。 */
    enum class Reason {
        NO_TASK,
        NO_CONTROLLER,
        MODE_OFF,
        BOTTOM_TAP_NO_GUARD,
        NOT_ZOOM,
        MENU_SHOWING,
        NO_DISPLAY,
        IGNORE_REGION,
        NOT_VIEW,
        NO_BOUNDS,
        NO_DISPLAY_BOUNDS,
        CAPTION_ZERO,
        BOUNDS_EMPTY,
        SCALE_INVALID,
        SCALE_MISMATCH,
        OUTSIDE_EMPTY,
        LOCAL_OUTSIDE_EMPTY,
    }

    /** caption 的布局尺寸。 */
    data class CaptionSize(val width: Int, val height: Int)

    /**
     * 宿主状态的读取口。每个函数只在轮到对应闸门时调用一次，调用顺序即闸门顺序；
     * 未轮到的读取不会发生，宿主方法可能抛异常，多读一次就多一个失败点。
     * 读取所依赖的宿主对象由前序读取给出并作为参数传入，读取口不必自行保存状态。
     */
    class Reads(
        val task: () -> Any?,
        val controller: () -> Any?,
        val isOrdinaryZoom: (task: Any, controller: Any) -> Boolean,
        val menuShowing: (controller: Any) -> Boolean,
        val displayContent: (task: Any) -> Any?,
        val ignoreExpandRegion: (controller: Any, displayContent: Any) -> Boolean,
        val captionSize: () -> CaptionSize?,
        val visibleBounds: (controller: Any, task: Any) -> ScreenRect?,
        val displayBounds: (displayContent: Any) -> ScreenRect?,
    )

    /** 放行后计算窗外区域所需的宿主对象与缩放比。 */
    data class Window(
        val task: Any,
        val controller: Any,
        val displayContent: Any,
        val visible: ScreenRect,
        val display: ScreenRect,
        val scaleX: Float,
        val scaleY: Float,
    )

    sealed interface Verdict {
        /** 可以改写触摸区。 */
        data class Expand(val window: Window) : Verdict

        /** 不改写触摸区；[detail] 是随原因码输出的附加信息。 */
        data class Skip(val reason: Reason, val detail: String = "") : Verdict
    }

    /**
     * 逐道闸门判定是否改写本次触摸区，依据如下：
     * - 档位：底部横条档不做防穿透，不改写触摸区。
     * - 窗口形态：只有普通小窗参与「关闭小窗」，其余形态由宿主管理。
     * - 菜单与扩展区：宿主报告菜单正在显示，或声明忽略触摸区扩展时，不改写。
     * - 缩放比：caption 尺寸与窗口可见边界的比例是坐标换算的依据，两轴比例不一致时换算结果
     *   不可信，放弃改写；这项校验不能放宽，输入法高度变化时同样适用。
     */
    fun evaluate(mode: OutsideTapCloseMode, reads: Reads): Verdict {
        val task = reads.task() ?: return Verdict.Skip(Reason.NO_TASK)
        val controller = reads.controller() ?: return Verdict.Skip(Reason.NO_CONTROLLER)
        if (mode == OutsideTapCloseMode.Disabled) return Verdict.Skip(Reason.MODE_OFF)
        // 底部横条档不做防穿透：触摸区保持窗口原样，窗外点击照常落到下层应用。
        if (mode == OutsideTapCloseMode.BottomTap) return Verdict.Skip(Reason.BOTTOM_TAP_NO_GUARD)
        if (!reads.isOrdinaryZoom(task, controller)) return Verdict.Skip(Reason.NOT_ZOOM)
        if (reads.menuShowing(controller)) return Verdict.Skip(Reason.MENU_SHOWING)
        val displayContent = reads.displayContent(task) ?: return Verdict.Skip(Reason.NO_DISPLAY)
        if (reads.ignoreExpandRegion(controller, displayContent)) return Verdict.Skip(Reason.IGNORE_REGION)
        val caption = reads.captionSize() ?: return Verdict.Skip(Reason.NOT_VIEW)
        val visible = reads.visibleBounds(controller, task) ?: return Verdict.Skip(Reason.NO_BOUNDS)
        val display = reads.displayBounds(displayContent) ?: return Verdict.Skip(Reason.NO_DISPLAY_BOUNDS)
        if (caption.width <= 0 || caption.height <= 0) return Verdict.Skip(Reason.CAPTION_ZERO)
        if (visible.isEmpty || display.isEmpty) return Verdict.Skip(Reason.BOUNDS_EMPTY)
        val scaleX = (visible.right - visible.left).toFloat() / caption.width
        val scaleY = (visible.bottom - visible.top).toFloat() / caption.height
        if (!scaleUsable(scaleX, scaleY)) return Verdict.Skip(Reason.SCALE_INVALID)
        if (abs(scaleX - scaleY) > CAPTION_SCALE_TOLERANCE) {
            return Verdict.Skip(Reason.SCALE_MISMATCH, detail = scaleX.toString() + "_" + scaleY)
        }
        return Verdict.Expand(Window(task, controller, displayContent, visible, display, scaleX, scaleY))
    }

    /**
     * 窗口的可见边界：输入法避让后的边界非空时优先采用，否则取普通可见边界。
     *
     * 输入法避让会平移、裁短小窗，普通可见边界不能代表避让状态；
     * 避让边界为空说明输入法未介入该窗口，[ordinary] 只在这种情况下读取。
     */
    fun visibleBounds(imeAdjusted: ScreenRect?, ordinary: () -> ScreenRect?): ScreenRect? =
        if (imeAdjusted != null && !imeAdjusted.isEmpty) imeAdjusted else ordinary()

    /** 状态栏排除区：显示区顶部起 [barHeight] 高的一条；高度不大于 0 时无需排除，返回 null。 */
    fun statusBarExclusion(display: ScreenRect, barHeight: Int): ScreenRect? =
        if (barHeight <= 0) {
            null
        } else {
            ScreenRect(display.left, display.top, display.right, display.top + barHeight)
        }

    /**
     * 输入法排除区：当前输入法区域与过渡闸门记住的最近区域取并集，两者都没有时返回 null。
     * 输入法短暂不可见时触摸区可能为空或仍是旧尺寸，只减当前区域会把键盘位置留给窗外点击。
     */
    fun imeExclusion(current: ScreenRect?, remembered: ScreenRect?): ScreenRect? {
        val merged =
            when {
                remembered == null -> current
                current == null -> remembered
                else -> current.union(remembered)
            }
        return merged?.takeUnless { it.isEmpty }
    }

    /**
     * 把屏幕坐标下的一个矩形单元映射回 caption 坐标系。
     *
     * 左上角向下取整、右下角向上取整：宁可多覆盖一点也不能漏掉像素。
     * 映射结果为空时返回 null。
     */
    fun toCaptionSpace(
        cell: ScreenRect,
        visible: ScreenRect,
        scaleX: Float,
        scaleY: Float,
    ): ScreenRect? {
        val left = floor((cell.left - visible.left) / scaleX).toInt()
        val top = floor((cell.top - visible.top) / scaleY).toInt()
        val right = ceil((cell.right - visible.left) / scaleX).toInt()
        val bottom = ceil((cell.bottom - visible.top) / scaleY).toInt()
        val local = ScreenRect(left, top, right, bottom)
        return local.takeUnless { it.isEmpty }
    }

    private fun scaleUsable(scaleX: Float, scaleY: Float): Boolean =
        scaleX.isFinite() && scaleY.isFinite() && scaleX > 0f && scaleY > 0f
}

/**
 * 窗外点击的放行条件：按下能否开始跟踪，以及落点是否属于「窗外」。
 *
 * 落点属于「窗外」须同时成立：在状态栏以下的显示区内；宿主未声明忽略扩展区、菜单未展开；
 * 不被输入法覆盖或处于输入法过渡期；不在宿主排除区与其它小窗的可点区域内；
 * 不在本窗口的可见边界内。任一条件不成立即判否，按下与抬手各核对一次。
 */
internal object OutsideTapCloseReleasePolicy {

    /**
     * 按下能否开始跟踪：档位生效、宿主可响应事件、单指、触摸屏手指。
     * 多指与其它输入源的事件不属于点击窗外，不跟踪。
     */
    fun pressTrackable(
        mode: OutsideTapCloseMode,
        canRespondEvent: () -> Boolean,
        singleFinger: () -> Boolean,
        fromTouchscreen: () -> Boolean,
    ): Boolean =
        mode != OutsideTapCloseMode.Disabled &&
            canRespondEvent() &&
            singleFinger() &&
            fromTouchscreen()

    /**
     * 宿主状态的读取口。每个函数只在轮到对应条件时调用，调用顺序即条件顺序；
     * 输入法读取会更新过渡闸门，条件未轮到时不得读取。
     * 显示内容对象由 [displayContent] 读出后原样回传给后续依赖它的读取，读取口不必自行保存。
     */
    interface Reads {
        /** 状态栏高度；宿主上下文不可用时为 null。 */
        fun statusBarHeight(): Int?

        fun displayContent(): Any?

        fun ignoreExpandRegion(displayContent: Any): Boolean

        fun menuShowing(): Boolean

        fun imeBlocks(displayContent: Any): Boolean

        fun insideTapExcluded(displayContent: Any): Boolean

        fun insideOtherTouchableRegion(): Boolean

        fun visibleBounds(): ScreenRect?
    }

    /** 落点 ([x], [y]) 是否属于「窗外」。 */
    fun pointOutside(x: Int, y: Int, reads: Reads): Boolean {
        val barHeight = reads.statusBarHeight() ?: return false
        if (y < barHeight) return false
        val displayContent = reads.displayContent() ?: return false
        if (reads.ignoreExpandRegion(displayContent)) return false
        if (reads.menuShowing()) return false
        if (reads.imeBlocks(displayContent)) return false
        if (reads.insideTapExcluded(displayContent)) return false
        if (reads.insideOtherTouchableRegion()) return false
        val visible = reads.visibleBounds() ?: return false
        return !visible.isEmpty && !visible.contains(x, y)
    }
}
