package io.github.hoerire.free.logic

import io.github.hoerire.free.gesture.CornerGestureEngine
import kotlin.math.sqrt
import io.github.hoerire.free.gesture.CornerGestureConfig
import io.github.hoerire.free.gesture.GestureAction
import io.github.hoerire.free.gesture.GesturePhase
import io.github.hoerire.free.config.ModuleSettingsSnapshot

/**
 * 一个可见的普通小窗，供挑选退成迷你窗的候选。
 *
 * 三项宿主读取经 lambda 按需求值：没有要排除的实例时不读包名与用户，包名不同的窗口不读用户，
 * 属于被排除实例的窗口不读任务编号；读到的值在同一轮判定内复用。
 *
 * @param readTaskId 任务编号，用来挑出最旧的一个。
 * @param readPackageName 任务所属包。
 * @param readUserId 任务所属用户；主应用与分身共用包名，只能靠它区分。
 */
internal class FreeformOrdinaryWindow(
    private val readTaskId: () -> Int,
    private val readPackageName: () -> String?,
    private val readUserId: () -> Int,
) {
    /** 任务编号。 */
    val taskId: Int by lazy(LazyThreadSafetyMode.NONE) { readTaskId() }

    /** 任务所属包。 */
    val packageName: String? by lazy(LazyThreadSafetyMode.NONE) { readPackageName() }

    /** 任务所属用户。 */
    val userId: Int by lazy(LazyThreadSafetyMode.NONE) { readUserId() }

    /**
     * 是否属于气泡所在的实例：包名与用户都相同。
     *
     * 排除的包名为空时不排除任何窗口，包名与用户都不读取；包名不同时不读取用户。
     */
    fun belongsToInstance(excludedPackage: String?, excludedUserId: Int): Boolean =
        !excludedPackage.isNullOrEmpty() && packageName == excludedPackage && userId == excludedUserId
}

/**
 * 气泡点开新小窗时的退让决策：小窗数量已满时，把最旧的一个普通小窗退成迷你窗。
 *
 * 迷你窗不占「小窗数量」额度，旧窗口因此得以保留，新窗口也能正常开成小窗。
 */
internal object FreeformDemotionPolicy {
    /** 是否需要退让：总闸开启，且可见的普通小窗数量已经达到上限。 */
    fun isQuotaFull(
        zoomInteractionActive: Boolean,
        ordinaryWindowCount: Int,
        maxWindowCount: Int,
    ): Boolean = zoomInteractionActive && ordinaryWindowCount >= maxWindowCount

    /**
     * 要退成迷你窗的窗口在候选中的下标：任务编号最小的一个。
     *
     * 气泡所属的实例自己已经有普通小窗时，这次是前置它而不是新开，不能把它缩小；
     * 主应用与分身共用包名，必须连用户一起比较，否则会缩小另一个实例的窗口。
     *
     * 候选的宿主读取按需求值：先逐个判断是否属于被排除的实例，再对留下的候选读取任务编号。
     *
     * @return 候选为空或全部属于被排除的实例时返回 null，此时不退让。
     */
    fun demotionTargetIndex(
        ordinaryWindows: List<FreeformOrdinaryWindow>,
        excludedPackage: String?,
        excludedUserId: Int,
    ): Int? =
        ordinaryWindows
            .withIndex()
            .filter { (_, window) -> !window.belongsToInstance(excludedPackage, excludedUserId) }
            .minByOrNull { (_, window) -> window.taskId }
            ?.index
}

/**
 * 目标包当前适用的系统入口；两项都在读取时才向宿主取值，读到后复用。
 *
 * 三项系统入口按固定顺序依次尝试，前一项没有执行成功时才轮到后一项：
 * - 前台全屏任务就地切为普通小窗：由调用方最先尝试。入口自身按「小窗服务 → 切换动画 → 全屏任务」
 *   的顺序校验，宿主不具备条件时不遍历任务树，因此不在这里预先读取；
 * - [switchToMini]：可见普通小窗切为迷你窗；
 * - [restoreToDefault]：迷你窗或贴边悬挂恢复为普通小窗。
 *
 * 三项都不适用或执行失败后，由调用方继续查询贴边浮标，再经启动器以小窗启动；
 * 这两步不依赖窗口形态，不属于本决策。
 *
 * @param readForm 目标包的窗口形态，见 [FreeformTaskFormPolicy.windowForm]；就地切换没有执行后才读取。
 * @param readVisibleOrdinaryZoomTask 目标包有可见的普通小窗；窗口形态为「可见窗口」时才读取。
 * @param readRestorableTaskCount 目标包里迷你窗或贴边悬挂的任务数；前两项都没有执行时才读取。
 */
internal class FreeformWindowEntries(
    private val readForm: () -> WindowForm,
    private val readVisibleOrdinaryZoomTask: () -> Boolean,
    private val readRestorableTaskCount: () -> Int,
) {
    /** 目标包的窗口形态。 */
    val form: WindowForm by lazy(LazyThreadSafetyMode.NONE) { readForm() }

    /**
     * 目标包有可见的普通小窗，可以切成迷你窗。
     *
     * 同一包名下另有迷你窗或贴边悬挂任务时形态不是「可见窗口」，此时不切迷你窗，
     * 交给恢复入口统一处理；窗口形态不是「可见窗口」时不查找可见普通小窗。
     */
    val switchToMini: Boolean by lazy(LazyThreadSafetyMode.NONE) {
        form == WindowForm.VisibleWindow && readVisibleOrdinaryZoomTask()
    }

    /** 目标包有迷你窗或贴边悬挂的任务，必须先走恢复入口：每点一次多一个任务，任务栈会持续累积。 */
    val restoreToDefault: Boolean by lazy(LazyThreadSafetyMode.NONE) { readRestorableTaskCount() > 0 }
}

/**
 * 菜单点中应用后的入口决策：按目标包当前的窗口形态，决定哪些系统入口适用。
 *
 * 宿主读取一律经 lambda 传入，在对应入口被读取时才执行，同一轮判定内各读取一次。
 */
internal object FreeformEntryPolicy {
    /**
     * @param form 目标包的窗口形态，见 [FreeformTaskFormPolicy.windowForm]。
     * @param visibleOrdinaryZoomTask 目标包有可见的普通小窗。
     * @param restorableTaskCount 目标包里迷你窗或贴边悬挂的任务数。
     */
    fun decide(
        form: () -> WindowForm,
        visibleOrdinaryZoomTask: () -> Boolean,
        restorableTaskCount: () -> Int,
    ): FreeformWindowEntries =
        FreeformWindowEntries(
            readForm = form,
            readVisibleOrdinaryZoomTask = visibleOrdinaryZoomTask,
            readRestorableTaskCount = restorableTaskCount,
        )
}

/** 返回手势切换形态时不执行的原因，同时给出两种日志用的取值。 */
internal enum class FreeformFormReject(
    /** 前置校验返回的拒绝原因。 */
    val blockReason: String,
    /** 执行入口的调试日志码。 */
    val noopCode: String,
) {
    MODULE_OFF("MODULE_OFF", "SYSTEM_PREDICTIVE_BACK_NOOP_MODULE_OFF"),
    ZOOM_INTERACTION_OFF("ZOOM_INTERACTION_OFF", "SYSTEM_PREDICTIVE_BACK_NOOP_ZOOM_INTERACTION_OFF"),
    NO_TASKS("NO_TASKS", "SYSTEM_PREDICTIVE_BACK_NOOP_NO_TASKS"),
    NO_FOCUSED_TASK("NO_FOCUSED_TASK", "SYSTEM_PREDICTIVE_BACK_NOOP_NO_FOCUSED_TASK"),
    NO_PACKAGE("NO_PACKAGE", "SYSTEM_PREDICTIVE_BACK_NOOP_NO_PACKAGE"),
    LAUNCHER("LAUNCHER_TARGET", "SYSTEM_PREDICTIVE_BACK_NOOP_LAUNCHER"),
}

/** 焦点任务要执行的形态切换。 */
internal sealed interface FreeformFormTarget {
    /** 前台全屏任务就地切为普通小窗。 */
    data class ToZoom(val packageName: String, val userId: Int) : FreeformFormTarget

    /** 浮动任务切回全屏。 */
    data class ToFullscreen(val packageName: String) : FreeformFormTarget

    /** 既不是全屏任务也不属于浮动场景（例如分屏）：不动作。 */
    data class Unsupported(val packageName: String, val zoomState: Int) : FreeformFormTarget

    /** 前置条件不满足，不动作。 */
    data class Rejected(val reason: FreeformFormReject) : FreeformFormTarget
}

/**
 * 返回手势「全屏 ↔ 小窗」切换的决策：焦点任务该走哪个系统入口，以及不能执行的原因。
 *
 * 任务形态的判断只依赖注入侧读出的事实。两个调用方共用同一份决策：命中当帧的前置校验
 * 返回原因并取消跟踪，执行入口按同一原因输出调试日志码，两处的判定不会漂移。
 */
internal object FreeformFormSwitchPolicy {
    /** 读取任务树之前的闸门；返回 null 表示可以继续解析焦点任务。 */
    fun switchGateReason(moduleEnabled: Boolean, zoomInteractionActive: Boolean): FreeformFormReject? =
        when {
            !moduleEnabled -> FreeformFormReject.MODULE_OFF
            // 「启用交互」总闸关闭后不再改写小窗行为，形态切换一并放弃。
            !zoomInteractionActive -> FreeformFormReject.ZOOM_INTERACTION_OFF
            else -> null
        }

    /**
     * 焦点任务的切换目标。
     *
     * 桌面上焦点任务往往就是启动器自身：既不是可切小窗的全屏应用，也不该被当成普通目标
     * 切成小窗，因此启动器一律拒绝。
     *
     * 包名为空或属于桌面时读完包名即拒绝，其后的宿主读取都不会发生。
     *
     * @param focusedPackage 焦点任务所属包；读不到时拒绝执行。
     * @param launcherPackages 被当作桌面的包名。
     * @param focusedUserId 焦点任务所属用户。分身与主应用包名相同，切换时按它定位到同一份实例；
     *   焦点任务满足全屏判据时才读取。
     * @param focusedFullscreenTask 焦点任务满足全屏判据，见 [FreeformTaskForm.focusedFullscreen]；
     *   包名通过校验后才读取，入参是焦点任务所属包。
     * @param focusedFlexibleScenario 宿主判定焦点任务属于浮动窗口场景；焦点任务不满足全屏判据时才读取。
     * @param focusedZoomState 焦点任务的 zoom 状态；仅在两种入口都不适用时读取，用于诊断。
     */
    fun target(
        focusedPackage: String?,
        launcherPackages: Collection<String>,
        focusedUserId: () -> Int,
        focusedFullscreenTask: (packageName: String) -> Boolean,
        focusedFlexibleScenario: () -> Boolean,
        focusedZoomState: () -> Int,
    ): FreeformFormTarget =
        when {
            focusedPackage == null -> FreeformFormTarget.Rejected(FreeformFormReject.NO_PACKAGE)
            focusedPackage in launcherPackages -> FreeformFormTarget.Rejected(FreeformFormReject.LAUNCHER)
            focusedFullscreenTask(focusedPackage) -> FreeformFormTarget.ToZoom(focusedPackage, focusedUserId())
            focusedFlexibleScenario() -> FreeformFormTarget.ToFullscreen(focusedPackage)
            else -> FreeformFormTarget.Unsupported(focusedPackage, focusedZoomState())
        }

    /**
     * 执行前的校验：宿主的小窗服务与对应的入口方法是否可用、是否正在播放切换动画。
     *
     * 四项宿主状态按需读取：只有目标对应的入口才会读取它需要的那几项。
     *
     * @param animatingSwitchToZoom 宿主正在播「切到小窗」的动画。此时插入切换会被宿主
     *   判定为状态冲突而丢弃。
     * @return 不能执行的原因；null 表示可以执行。
     */
    fun blockReason(
        target: FreeformFormTarget,
        servicePresent: () -> Boolean,
        animatingSwitchToZoom: () -> Boolean,
        zoomSwitchMethodPresent: () -> Boolean,
        fullscreenMethodPresent: () -> Boolean,
    ): String? =
        when (target) {
            is FreeformFormTarget.Rejected -> target.reason.blockReason
            is FreeformFormTarget.ToZoom ->
                when {
                    !servicePresent() -> "FLEXIBLE_SERVICE_MISSING"
                    animatingSwitchToZoom() -> "SWITCH_ANIMATING"
                    !zoomSwitchMethodPresent() -> "ZOOM_METHOD_MISSING"
                    else -> null
                }
            is FreeformFormTarget.ToFullscreen ->
                when {
                    !servicePresent() -> "FLEXIBLE_SERVICE_MISSING"
                    !fullscreenMethodPresent() -> "FULLSCREEN_METHOD_MISSING"
                    else -> null
                }
            is FreeformFormTarget.Unsupported -> "UNSUPPORTED_FORM_" + target.zoomState
        }
}

/** 「更多」面板不能打开的原因。 */
internal sealed interface FreeformPanelBlock {
    /** 模块已停用。 */
    data object ModuleOff : FreeformPanelBlock

    /** 屏幕上已有菜单或背景层；只在要求屏幕上没有浮层的路径上判定。 */
    data object OverlayPresent : FreeformPanelBlock

    /** 已有面板会话在走（原生面板还没关干净）。 */
    data object PanelBusy : FreeformPanelBlock

    /** 手势环境不允许；[reason] 是手势环境给出的具体原因。 */
    data class Environment(val reason: String) : FreeformPanelBlock

    /** 触发通道的诊断日志码里使用的原因取值。 */
    val reasonCode: String
        get() =
            when (this) {
                ModuleOff -> "MODULE_OFF"
                OverlayPresent -> "OVERLAY_PRESENT"
                PanelBusy -> "PANEL_BUSY"
                is Environment -> "ENV_" + reason
            }
}

/**
 * 打开「更多」面板的门禁。
 *
 * 已有面板会话在走时不再排队：宿主会直接拒绝打开，刚建的背景层会留成一层收不掉的空窗口。
 * 两个入口的判定内容相同、顺序不同：触发通道在指针流上同步判定，先排除屏幕上已有浮层；
 * 打开入口在动作投递到主线程之后复核，先复核手势环境。原因取值在两个入口中保持一致。
 */
internal object FreeformPanelGate {
    /**
     * 触发通道的前置校验（返回手势下拉、桌面返回手势与桌面手势）。
     *
     * @param requireNoOverlay 桌面路径要求屏幕上没有菜单或背景层：命中当帧先确认，
     *   避免执行到真正开面板时才发现被拦下（桌面手势被拦下时不抢流）。
     */
    fun triggerBlock(
        moduleEnabled: Boolean,
        requireNoOverlay: Boolean,
        overlayPresent: Boolean,
        panelBusy: Boolean,
        environmentBlock: () -> FreeformPanelBlock?,
    ): FreeformPanelBlock? {
        if (!moduleEnabled) return FreeformPanelBlock.ModuleOff
        if (requireNoOverlay && overlayPresent) return FreeformPanelBlock.OverlayPresent
        if (panelBusy) return FreeformPanelBlock.PanelBusy
        return environmentBlock()
    }

    /** 真正打开面板前的复核：先看手势环境，再看屏幕上是否已有浮层。 */
    fun openBlock(
        moduleEnabled: Boolean,
        requireNoOverlay: Boolean,
        overlayPresent: Boolean,
        panelBusy: Boolean,
        environmentBlock: () -> FreeformPanelBlock?,
    ): FreeformPanelBlock? {
        if (!moduleEnabled) return FreeformPanelBlock.ModuleOff
        environmentBlock()?.let { return it }
        if (requireNoOverlay && overlayPresent) return FreeformPanelBlock.OverlayPresent
        if (panelBusy) return FreeformPanelBlock.PanelBusy
        return null
    }
}

/** 抢流判定的结论：这一帧抢不抢指针流。 */
internal sealed interface FreeformPilferVerdict {
    /** 位移小于抖动阈值，这一帧不抢。 */
    data object HoldForMove : FreeformPilferVerdict

    /** 手势偏上（回桌面、迷你窗）：让给系统。 */
    data object YieldVertical : FreeformPilferVerdict

    /** 手势过于水平（进度条、横向列表）：让给应用。 */
    data object YieldHorizontal : FreeformPilferVerdict

    /** 可以抢流；[movedPx] 是抢流这一刻手指的累计位移，仅用于诊断。 */
    data class Take(val movedPx: Float, val leftSide: Boolean) : FreeformPilferVerdict
}

/**
 * 抢流门禁：第一个 MOVE 帧判定这次按下是不是底角手势的斜向内推。
 *
 * 抢流不可逆，只让这一帧通过，不弃权整条手势：任一判据不满足时只回答「这一帧不抢」，
 * 手指后续转成斜向时仍会正常抢流。判据与菜单引擎的激活判据保持同一组比例，
 * 比例不一致会出现「菜单已激活但指针流没有被抢」的穿透。
 */
internal object FreeformPilferGate {
    /**
     * 抢流的最小位移（像素）。
     *
     * 只用来挡手指按住时的轻微抖动；不能按 touchSlop（8dp，约 28px）来算：
     * 页面横向滚动按位移累加，应用多收到一帧 MOVE 就会先滚一段再被抢回来，
     * 那一段就是用户看到的左右横移。
     */
    const val MIN_MOVE_PX = 6f

    /**
     * upward / inward 超过这个比值即按「垂直上滑」处理，这一帧不抢流。
     *
     * 必须与 [CornerGestureEngine.VERTICAL_UPWARD_RATIO] 一致：抢流侧更严时，
     * 会出现在菜单引擎看来仍是底角手势、而抢流已经放弃的区间，
     * 落在区间里的手势全程留给应用。
     */
    const val VERTICAL_ABORT_RATIO = CornerGestureEngine.VERTICAL_UPWARD_RATIO

    /**
     * @param downX 按下位置的 x 坐标，用来判断起手侧。
     * @param displayWidthPx 屏幕宽度（像素）。
     */
    fun evaluate(
        downX: Float,
        downY: Float,
        x: Float,
        y: Float,
        displayWidthPx: Float,
    ): FreeformPilferVerdict {
        val leftSide = downX <= displayWidthPx / 2f
        val inward = if (leftSide) x - downX else downX - x
        val upward = downY - y
        val moved = sqrt(inward * inward + upward * upward)
        if (moved < MIN_MOVE_PX) return FreeformPilferVerdict.HoldForMove
        if (upward > inward * VERTICAL_ABORT_RATIO) return FreeformPilferVerdict.YieldVertical
        if (upward < inward * CornerGestureEngine.MIN_UPWARD_RATIO) {
            return FreeformPilferVerdict.YieldHorizontal
        }
        return FreeformPilferVerdict.Take(moved, leftSide)
    }
}

/** 抢流判定对一帧移动的结论。 */
internal sealed interface FreeformPilferDecision {
    /** 这一帧不抢流：没有进行中的判定，或者判据尚未满足。 */
    data object Hold : FreeformPilferDecision

    /**
     * 第一个满足位移阈值的移动帧按比例判据抢流。
     *
     * @param movedPx 抢流这一刻手指的累计位移，仅用于诊断：数值大说明应用在抢流前已收到足够的位移。
     * @param leftSide 起手侧。
     * @param originX 原始落点的 x 坐标。
     * @param originY 原始落点的 y 坐标。
     */
    data class TakeAtFirstMove(
        val movedPx: Float,
        val leftSide: Boolean,
        val originX: Float,
        val originY: Float,
    ) : FreeformPilferDecision

    /** 判定实例按累计位移确认了角区斜推；这一帧抢流，不产生诊断与待消费的激活。 */
    data object ActivatedByMovement : FreeformPilferDecision
}

/**
 * 抢流判定：回答「这一帧能不能抢流」的状态机，与菜单引擎是两个实例。
 *
 * 抢流不可逆，必须等判定确认这是底角手势的斜向内推才能抢，普通点击不能被一并抢走。
 * 判定只跟踪角区内的一次按下：按下的位置不满足条件时，后续移动不抢流；
 * 抬手、取消或被桌面手势接手后判定作废，直到下一次按下。
 *
 * 位移坐标经 lambda 传入：没有进行中的判定时不读取这一帧的位置。
 */
internal class FreeformPilferTracker {
    private val engine = CornerGestureEngine()

    private var config: CornerGestureConfig? = null

    private var originX = 0f

    private var originY = 0f

    /** 新的按下：从落点开始一次判定。 */
    fun begin(pointerId: Int, x: Float, y: Float, config: CornerGestureConfig) {
        this.config = config
        originX = x
        originY = y
        engine.down(pointerId, x, y, config)
    }

    /** 判定作废：抬手、取消，或这条指针流被其它手势接手。 */
    fun reset() {
        engine.cancel()
        config = null
    }

    /**
     * 这一帧移动的抢流结论。
     *
     * 判定实例仍停在「已按下」时按 [FreeformPilferGate] 的比例判据裁决：抢流时机压到第一个满足
     * 位移阈值的移动帧，应用在抢流前只收到极少的位移。判据尚未满足时只回答这一帧不抢，
     * 不弃权整条手势，手指后续转成斜向内推时仍会抢流。
     *
     * 判定实例已经离开「已按下」时，沿用菜单引擎的同一套位移判定。
     */
    fun move(sample: () -> FreeformPointerSample): FreeformPilferDecision {
        val config = this.config ?: return FreeformPilferDecision.Hold
        if (engine.phase != GesturePhase.Armed) {
            val position = sample()
            val activated =
                engine.move(position.pointerId, position.pointerCount, position.x, position.y, config)
            return if (activated is GestureAction.Activate) FreeformPilferDecision.ActivatedByMovement
            else FreeformPilferDecision.Hold
        }
        val position = sample()
        val verdict =
            FreeformPilferGate.evaluate(
                downX = originX,
                downY = originY,
                x = position.x,
                y = position.y,
                displayWidthPx = config.displayWidth,
            )
        if (verdict !is FreeformPilferVerdict.Take) return FreeformPilferDecision.Hold
        return FreeformPilferDecision.TakeAtFirstMove(verdict.movedPx, verdict.leftSide, originX, originY)
    }
}

/** 目标应用的 uid 尚未解析。 */
internal const val FREEFORM_SENDER_UID_UNRESOLVED = -2

/**
 * 广播发起方校验：system_server 里的入口只接受可信进程发来的动作。
 *
 * 可信发起方为系统进程、模块自身与对应的目标应用（侧边栏进程或 SystemUI）。
 * 目标应用的 uid 首次使用时解析并缓存；缓存可能取到 -1（解析失败），此时一律拒绝。
 */
internal object FreeformSenderGate {
    /**
     * @param cachedTargetUid 目标应用的 uid 缓存；尚未解析时为 [FREEFORM_SENDER_UID_UNRESOLVED]。
     * @return 是否可信；目标应用尚未解析时返回 null，由调用方解析后按解析结果判定。
     *
     * [moduleUid] 取惰性求值：查询模块自身的 uid 要访问 PackageManager，而本判定在每次广播
     * 到达时执行；发起方无效或是系统进程时不查询。
     */
    fun isTrusted(
        uid: Int,
        systemUid: Int,
        moduleUid: () -> Int,
        cachedTargetUid: Int,
    ): Boolean? =
        when {
            uid < 0 -> false
            uid == systemUid -> true
            uid == moduleUid() -> true
            cachedTargetUid != FREEFORM_SENDER_UID_UNRESOLVED -> uid == cachedTargetUid
            else -> null
        }
}

/**
 * 一次设置变更要执行的联动，由 [FreeformSettingsPlanPolicy] 按新旧设置快照算出。
 *
 * 只描述「做不做」，执行顺序与执行方式仍由协调器负责。
 */
internal data class FreeformSettingsPlan(
    /** 清掉「更多」面板的回退冷却。 */
    val resetPanelFallback: Boolean,

    /** 菜单链路按「重新开始」处理：面板触发链从关到开，或输入通道尚未注册。 */
    val resuming: Boolean,

    /** 输入监视器需要保持注册。 */
    val monitorActive: Boolean,

    /** 向侧边栏进程重新解析菜单条目（工具 / 快捷方式 / 分身）。 */
    val refreshSidebarEntries: Boolean,

    /** 重新生成应用目录。 */
    val refreshCatalog: Boolean,

    /** 生成目录时重读应用列表。 */
    val reloadCatalogApps: Boolean,

    /** 收掉菜单浮层：模块停用，或底角手势关闭且浮层没有在承载「更多」面板。 */
    val teardownMenu: Boolean,
)

/**
 * 设置变更联动的决策。
 *
 * 输入监视器不只服务底角手势：桌面手势、返回手势的桌面支持与迷你窗长按静音都挂在同一条
 * 指针流上。任一消费者需要就保持注册；底角手势关闭时不得一并拆除，
 * 否则其余消费者再也收不到事件。这里不看手势环境：环境判定分两层（角区判定与指针处理
 * 都会拒绝），按环境决定是否注销时，一次暂时的环境拒绝就会让监视器被拆掉且无人重建。
 */
internal object FreeformSettingsPlanPolicy {
    /**
     * @param pointerRegistered 输入通道当前是否已注册。
     * @param colorOs17OrNewer 宿主是否为 ColorOS 17 及以上：只有它能够单独支撑输入监视器。
     * @param catalogMatchesSettings 当前目录快照是否与新设置一致。
     * @param catalogEmpty 目录快照里两侧分组都没有应用。
     * @param hasSidebarPins 任一分组里有需要向侧边栏进程解析的条目。
     * @param hostingPanel 浮层正在承载「更多」面板。
     */
    fun decide(
        previous: ModuleSettingsSnapshot,
        settings: ModuleSettingsSnapshot,
        pointerRegistered: Boolean,
        colorOs17OrNewer: Boolean,
        catalogMatchesSettings: Boolean,
        catalogEmpty: Boolean,
        hasSidebarPins: Boolean,
        hostingPanel: Boolean,
    ): FreeformSettingsPlan {
        val selectionChanged =
            settings.pinsSaved != previous.pinsSaved ||
                settings.pinnedTargets != previous.pinnedTargets ||
                settings.alternatePinnedTargets != previous.alternatePinnedTargets
        // 面板触发链从关到开也算「重新开始」：目录可能在这期间过期，按恢复处理刷新一次。
        val panelResumed = settings.morePanelTriggerActive && !previous.morePanelTriggerActive
        val panelSettingsChanged =
            settings.panelDataSource != previous.panelDataSource ||
                settings.panelHiddenPackages != previous.panelHiddenPackages
        val resuming = panelResumed || !pointerRegistered
        val reloadCatalogApps = resuming || selectionChanged || catalogEmpty
        return FreeformSettingsPlan(
            // 数据来源或过滤变化时清掉回退冷却：切到系统原生后应立刻按新来源尝试，不残留旧回退。
            resetPanelFallback = !settings.enabled || panelResumed || panelSettingsChanged,
            resuming = resuming,
            monitorActive =
                settings.systemInputMonitorActive &&
                    (colorOs17OrNewer ||
                        settings.cornerInteractionActive ||
                        settings.desktopSwipePanelEffective ||
                        settings.longPressMuteEffective),
            refreshSidebarEntries =
                settings.morePanelTriggerActive && (resuming || selectionChanged) && hasSidebarPins,
            refreshCatalog =
                settings.morePanelTriggerActive &&
                    (reloadCatalogApps || !catalogMatchesSettings),
            reloadCatalogApps = reloadCatalogApps,
            teardownMenu = !settings.enabled || (!settings.cornerInteractionActive && !hostingPanel),
        )
    }
}

/**
 * 小窗的系统形态取值（宿主的 `getFlexibleZoomState()`）。
 *
 * 取值由宿主定义：0 为全屏任务，1 为普通小窗，2 为迷你窗，8 为贴边悬挂。
 * 判断只在数值上进行比较，注入侧读出宿主状态后以这些常量传入。
 */
internal object FreeformZoomState {
    /** 全屏任务：没有进入任何浮动形态。 */
    const val FULLSCREEN = 0

    /** 普通小窗。 */
    const val ORDINARY = 1

    /** 迷你窗。 */
    const val MINI = 2

    /** 贴边悬挂。 */
    const val READY = 8
}

/**
 * 单个任务此刻的形态判定输入。
 *
 * 三项宿主读取经 lambda 按需求值，读到后复用：判据按「zoom 状态 → 可见性 → 浮动场景」的顺序求值，
 * 排在前面的判据足以定论时，后面的读取不会发生；同一轮判定内已读到的值不再重复读取。
 * 字段全部由注入侧从宿主读出后传入，本层不读反射；形态判断集中在派生属性上，
 * 可以在 JVM 单测中直接验证。
 *
 * @param readZoomState 宿主的 [FreeformZoomState] 取值。
 * @param readVisible 任务此刻在屏幕上可见。
 * @param readFlexibleScenario 宿主判定该任务属于浮动窗口场景（普通小窗、迷你窗、贴边悬挂）。
 * @param focused 任务是焦点任务。
 * @param fillsScreen 任务的 bounds 铺满整屏。
 */
internal class FreeformTaskForm(
    private val readZoomState: () -> Int,
    private val readVisible: () -> Boolean,
    private val readFlexibleScenario: () -> Boolean,
    val focused: Boolean = false,
    val fillsScreen: Boolean = false,
) {
    /** 宿主的 [FreeformZoomState] 取值。 */
    val zoomState: Int by lazy(LazyThreadSafetyMode.NONE) { readZoomState() }

    /** 任务此刻在屏幕上可见。 */
    val visible: Boolean by lazy(LazyThreadSafetyMode.NONE) { readVisible() }

    /** 宿主判定该任务属于浮动窗口场景。 */
    val flexibleScenario: Boolean by lazy(LazyThreadSafetyMode.NONE) { readFlexibleScenario() }

    /** 必须经系统恢复入口处理的任务：迷你窗、贴边悬挂，或不可见的浮动任务。 */
    val needsSystemRestore: Boolean
        get() = FreeformTaskFormPolicy.needsSystemRestore(zoomState, { visible }, { flexibleScenario })

    /** 迷你窗或贴边悬挂：点一下即恢复为普通小窗的任务。 */
    val restorable: Boolean
        get() = FreeformTaskFormPolicy.isRestorable(zoomState)

    /** 屏幕上可见的普通小窗。 */
    val ordinaryZoomWindow: Boolean
        get() = FreeformTaskFormPolicy.isOrdinaryZoomWindow(visible, zoomState)

    /** 焦点、可见且铺满整屏，可以就地切为普通小窗的全屏任务。 */
    val focusedFullscreen: Boolean
        get() = focused && visible &&
            FreeformTaskFormPolicy.isFullscreenForm(zoomState, { flexibleScenario }, { fillsScreen })
}

/**
 * 任务形态判定：目标包的窗口形态、全屏判据与可恢复判据。
 *
 * 判据全部来自宿主自己的状态（可见性、浮动场景、zoom 状态、bounds），模块不自造状态。
 */
internal object FreeformTaskFormPolicy {
    /**
     * 判定任务「铺满整屏」的阈值。
     *
     * 普通小窗的最大尺寸约为屏宽 100%、屏高 80%，与全屏在高度上差别明显，
     * 两侧都达到该比例即足以认定为全屏。
     */
    const val FULLSCREEN_SIZE_RATIO = 0.9f

    /**
     * 该任务是否必须经系统恢复入口处理。
     *
     * 迷你窗与贴边悬挂同样处于可见状态，只按可见性前置不会改变形态，
     * 因此这两种状态优先于可见性判定；不可见的浮动任务（退出中、挂起）也一并计入。
     * 可见性与浮动场景按需求值：zoom 状态已是迷你窗或贴边悬挂时不读取，
     * 任务可见时也不读取浮动场景。
     */
    fun needsSystemRestore(
        zoomState: Int,
        visible: () -> Boolean,
        flexibleScenario: () -> Boolean,
    ): Boolean =
        isRestorable(zoomState) || (!visible() && flexibleScenario())

    /** 迷你窗或贴边悬挂：宿主点一下即恢复为普通小窗的两种状态。 */
    fun isRestorable(zoomState: Int): Boolean =
        zoomState == FreeformZoomState.MINI || zoomState == FreeformZoomState.READY

    /** 屏幕上可见的普通小窗：菜单再点它时切为迷你窗。 */
    fun isOrdinaryZoomWindow(visible: Boolean, zoomState: Int): Boolean =
        visible && zoomState == FreeformZoomState.ORDINARY

    /**
     * 全屏判据，分两种 zoom 状态。
     *
     * - 全屏取值且不属于浮动场景：没有进过小窗的普通全屏任务；
     * - 普通小窗取值但 bounds 铺满整屏：进过小窗、之后最大化或重新以全屏拉起的任务。
     *   宿主不会把该字段清回全屏取值，只按字段判定会让这类应用永远无法切换。
     *
     * 迷你窗、贴边悬挂与其它取值一律不接，交回后续入口。两个判据按需求值：
     * 只在对应的 zoom 状态下才读取宿主状态。
     */
    fun isFullscreenForm(
        zoomState: Int,
        flexibleScenario: () -> Boolean,
        fillsScreen: () -> Boolean,
    ): Boolean =
        when (zoomState) {
            FreeformZoomState.FULLSCREEN -> !flexibleScenario()
            FreeformZoomState.ORDINARY -> fillsScreen()
            else -> false
        }

    /**
     * 任务 bounds 是否铺满整屏，容许状态栏与导航条带来的少量差异。
     */
    fun fillsScreen(
        boundsWidthPx: Int,
        boundsHeightPx: Int,
        screenWidthPx: Int,
        screenHeightPx: Int,
    ): Boolean =
        boundsWidthPx >= screenWidthPx * FULLSCREEN_SIZE_RATIO &&
            boundsHeightPx >= screenHeightPx * FULLSCREEN_SIZE_RATIO

    /**
     * 目标包此刻的窗口形态，供启动判断使用。
     *
     * 判定顺序不能调整：迷你窗与贴边悬挂同样是可见任务，先判可见会把它们当成普通可见窗口，
     * 只前置而不改变形态；可见窗口优先于不可见的浮动任务；三者都不是即为后台任务。
     *
     * 每个任务的三项宿主读取按需求值：前一轮判定已读到的值直接复用，任一轮有任务满足判据即停止，
     * 其后的任务不再读取。
     *
     * @param forms 目标包名下的全部任务；任务树取不到时传 null。
     */
    fun windowForm(forms: List<FreeformTaskForm>?): WindowForm {
        if (forms.isNullOrEmpty()) return WindowForm.None
        if (forms.any { it.needsSystemRestore }) return WindowForm.FlexibleHidden
        if (forms.any { it.visible }) return WindowForm.VisibleWindow
        if (forms.any { it.flexibleScenario }) return WindowForm.FlexibleHidden
        return WindowForm.BackgroundTask
    }
}

/**
 * 目标包在屏幕上的状态，供菜单启动判断用。
 */
enum class WindowForm {
    None,

    /** 屏幕上已有可见窗口：全屏或小窗，都不该再新建。 */
    VisibleWindow,

    /**
     * 任务存在、属于浮动场景，但当前不可见（迷你窗 / 贴边挂起）。
     * 需要让系统把它切回可见的小窗，而不是重新启动一个。
     */
    FlexibleHidden,

    /** 只有后台的普通全屏任务：按正常小窗启动。 */
    BackgroundTask,
}
