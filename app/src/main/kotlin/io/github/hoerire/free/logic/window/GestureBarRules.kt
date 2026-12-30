package io.github.hoerire.free.logic.window

import io.github.hoerire.free.config.GestureBarTapAction
import io.github.hoerire.free.config.KnownPackages
import io.github.hoerire.free.logic.radial.FreeformZoomState

/**
 * 焦点任务此刻的窗口形态；由调用方从权威任务树读出后传入，规则层不读反射。
 */
internal enum class GestureBarForm {
    /** 全屏任务（含进过小窗但已铺满整屏的最大化任务）。 */
    FULLSCREEN,

    /** 可见的普通自由浮窗（带标题栏的小窗）。 */
    FREEFORM,

    /** 迷你窗。 */
    MINI,

    /** 已收成贴边浮标/贴边悬挂。 */
    DOCKED,

    /** 形态过渡中（浮动场景已建立但 zoomState 尚未落到 1/2）：按过渡态复判。 */
    TRANSITIONING,

    /** 分屏、画中画或无法识别的形态：安全忽略。 */
    UNSUPPORTED,
}

/** 「轻击 → 自由浮窗」按应用当前形态推进的下一步。 */
internal enum class FreeformCycleStep(val logName: String) {
    FULL_TO_FREEFORM("FULL_TO_FREEFORM"),
    FREEFORM_TO_MINI("FREEFORM_TO_MINI"),
    MINI_TO_DOCK("MINI_TO_DOCK"),
    SKIP_ALREADY_DOCKED("SKIP_ALREADY_DOCKED"),
    SKIP_UNSUPPORTED_FORM("SKIP_UNSUPPORTED_FORM"),
    SKIP_TRANSITIONING("SKIP_TRANSITIONING"),
}

/**
 * 「手势横条」的纯规则：轻击识别、SystemUI 预门禁、system_server 最终门禁与动作选择。
 *
 * 只做判断，不读系统状态；输入由钩子/协调器按需读取后传入，可在 JVM 单测中直接验证。
 *
 * 语义：
 * - 「沉浸」仍由既有 externalHandleEnabled 统管手势横条与小窗横条，不在本规则内；
 * - 「手势横条」整体仅支持 ColorOS 17+；「轻击」是单选项：跟随系统（默认，不做动作）/
 *   自由浮窗 / 贴边浮标（贴边浮标动作也属于手势横条功能，同样要求 ColorOS 17+）；
 * - 轻击必须落在横条横向范围内、时长不超过 [MAX_TAP_DURATION_MS] 且位移不超过 touchSlop；
 * - 沉浸开启时横条默认隐藏，触摸/轻击会立即恢复显示，且该次轻击直接触发所选动作（不再要求点第二次）；
 * - 桌面/锁屏/息屏/分屏/画中画/关键系统界面/输入法/模块浮层一律不触发；
 *   自由浮窗动作按当前焦点应用形态推进：全屏 → 自由浮窗 → 迷你窗 → 贴边浮标，
 *   贴边浮标动作仍只接管全屏应用。
 *
 * 前台判定分工（ColorOS 17 真机实测）：
 * - 底部横条触摸落在桌面/最近任务的「上滑」手势输入监视区：按下瞬间系统会把桌面/最近任务
 *   任务短暂前置（`startExistingRecents`），抬手时若只是轻击则还原当前应用。因此 SystemUI
 *   在 ACTION_UP 时读到的前台包名是过渡态的桌面，不能用来提前拒绝；
 * - SystemUI 预门禁只做模块/选项/熄屏/锁屏/横条范围这些进程内可靠判断，
 *   其余一律放行广播；system_server 用权威任务树做最终门禁，并对短暂过渡态在
 *   [SERVER_SETTLE_TIMEOUT_MS] 内短延迟复判（[serverRetryDelay]），等待焦点还原到应用。
 */
internal object GestureBarRules {
    /**
     * 轻击最长按压时长（毫秒）：远小于系统长按阈值（800ms），
     * 短按不会触发原生长按/识屏，避免两种动作冲突。
     */
    const val MAX_TAP_DURATION_MS = 300L

    /**
     * 触发后的全局冷却（毫秒）：轻击设「贴边浮标」时防连点/误触重复回桌面收窗。
     * 自由浮窗四态循环保留快速连点排队，使用 [FREEFORM_TRIGGER_COOLDOWN_MS]。
     */
    const val TRIGGER_COOLDOWN_MS = 500L

    /**
     * 自由浮窗四态循环广播去抖（毫秒）：仅拦同一次触摸抖动/机械连击；从 120ms 降到 60ms，
     * 避免快速连续轻击在 SystemUI 侧被吞掉广播而「点很多次才动」，连续点击由队列合并推进。
     */
    const val FREEFORM_TRIGGER_COOLDOWN_MS = 60L

    /** 轻击动作对应的触发冷却（毫秒）；跟随系统不动作，返回 0。 */
    fun triggerCooldownMs(action: GestureBarTapAction): Long =
        when (action) {
            GestureBarTapAction.FollowSystem -> 0L
            GestureBarTapAction.Freeform -> FREEFORM_TRIGGER_COOLDOWN_MS
            GestureBarTapAction.Dock -> TRIGGER_COOLDOWN_MS
        }

    /** 桌面包名集合：手势横条轻击与「先回桌面再收窗」共用，与 FloatPanelRules 同口径。 */
    val LAUNCHER_PACKAGES: Set<String> =
        KnownPackages.LAUNCHERS_COLOROS3 + KnownPackages.LAUNCHERS_OHOME

    /**
     * 系统关键界面包名：SystemUI、权限窗、安装器、系统对话框与负一屏。
     *
     * system_server 最终门禁与其它调用点共用这一份，避免名单漂移。
     */
    val CRITICAL_PACKAGES: Set<String> =
        setOf(
            KnownPackages.ANDROID,
            KnownPackages.SYSTEM_UI,
            "com.android.permissionwindowController",
            "com.google.android.permissionwindowController",
            "com.android.permissioncontroller",
            "com.google.android.permissioncontroller",
            "com.android.packageinstaller",
            "com.google.android.packageinstaller",
            "com.coloros.assistantscreen",
        )

    /** 不能触发的原因；noopCode 是统一前缀的跳过诊断码。 */
    enum class Reject(val noopCode: String) {
        MODULE_OFF("GESTURE_BAR_TAP_SKIP_MODULE_OFF"),
        FOLLOW_SYSTEM("GESTURE_BAR_TAP_SKIP_FOLLOW_SYSTEM"),
        OPTION_UNSUPPORTED("GESTURE_BAR_TAP_SKIP_UNSUPPORTED"),
        SCREEN_OFF("GESTURE_BAR_TAP_SKIP_SCREEN_OFF"),
        KEYGUARD("GESTURE_BAR_TAP_SKIP_KEYGUARD"),
        OUT_OF_BAR("GESTURE_BAR_TAP_SKIP_OUT_OF_BAR"),
        LAUNCHER("GESTURE_BAR_TAP_SKIP_LAUNCHER"),
        CRITICAL_FOREGROUND("GESTURE_BAR_TAP_SKIP_CRITICAL_FOREGROUND"),
        BLACKLISTED("GESTURE_BAR_TAP_SKIP_BLACKLISTED"),
        NOT_FULLSCREEN("GESTURE_BAR_TAP_SKIP_NOT_FULLSCREEN"),
        ENV_UNAVAILABLE("GESTURE_BAR_TAP_SKIP_ENV_UNAVAILABLE"),
        SYSTEM_PANEL("GESTURE_BAR_TAP_SKIP_SYSTEM_PANEL"),
        IME_VISIBLE("GESTURE_BAR_TAP_SKIP_IME"),
        MODULE_PANEL("GESTURE_BAR_TAP_SKIP_MODULE_PANEL"),
        NO_FOCUSED_TASK("GESTURE_BAR_TAP_SKIP_NO_FOCUSED_TASK"),
        TRANSITIONING("GESTURE_BAR_TAP_SKIP_TRANSITIONING"),
        SYSTEM_TRANSITION("GESTURE_BAR_TAP_SKIP_SYSTEM_TRANSITION"),
    }

    /**
     * 单次轻击判定：单指触摸、时长在 [0, MAX_TAP_DURATION_MS] 且位移不超过 touchSlop。
     *
     * @param travelPx 按下到抬起（或移动中最大）位移，像素；由调用方按横条按下点计算。
     * @param touchSlopPx 系统 scaledTouchSlop（像素）。
     */
    fun isTap(
        durationMs: Long,
        travelPx: Float,
        touchSlopPx: Float,
        pointerCount: Int,
        finger: Boolean,
    ): Boolean =
        finger &&
            pointerCount == 1 &&
            durationMs >= 0L &&
            durationMs <= MAX_TAP_DURATION_MS &&
            touchSlopPx >= 0f &&
            travelPx >= 0f &&
            travelPx <= touchSlopPx

    /**
     * 选项/版本门禁：返回 null 表示可执行；否则为对应拒绝原因。
     *
     * 跟随系统是默认项，不做任何动作；手势横条仅支持 ColorOS 17+：
     * 自由浮窗依赖就地切小窗入口，贴边浮标动作虽然复用贴边能力，也属于手势横条功能，
     * 两者都要求 ColorOS 17+。
     */
    fun optionReject(
        moduleEnabled: Boolean,
        action: GestureBarTapAction,
        freeformSupported: Boolean,
        dockSupported: Boolean,
    ): Reject? {
        if (!moduleEnabled) return Reject.MODULE_OFF
        return when (action) {
            GestureBarTapAction.FollowSystem -> Reject.FOLLOW_SYSTEM
            GestureBarTapAction.Freeform ->
                if (freeformSupported) null else Reject.OPTION_UNSUPPORTED
            GestureBarTapAction.Dock ->
                if (dockSupported) null else Reject.OPTION_UNSUPPORTED
        }
    }

    /** 归一后的生效动作：模块关闭、跟随系统或当前版本不支持时回落为跟随系统。 */
    fun effectiveAction(
        moduleEnabled: Boolean,
        action: GestureBarTapAction,
        freeformSupported: Boolean,
        dockSupported: Boolean,
    ): GestureBarTapAction =
        if (optionReject(moduleEnabled, action, freeformSupported, dockSupported) != null) {
            GestureBarTapAction.FollowSystem
        } else {
            action
        }

    /**
     * SystemUI 侧轻击预门禁；返回 null 表示接管并通知 system_server，非 null 表示忽略本次轻击。
     *
     * 只做 SystemUI 进程内可靠的早退；**不读前台包名/任务形态**（轻击抬起瞬间系统可能正把
     * 桌面/最近任务任务短暂前置，前台包名不可靠），也不再拒绝桌面/关键界面/排除列表/局部窗，
     * 这些全部交给 system_server 按权威任务树复核。轻击没有原生消费方，fail-open 安全。
     * 沉浸隐藏态下的轻击也直接放行（横条由沉浸钩子恢复显示，本次轻击立即触发动作）。
     *
     * @param inBarRange 按下点位于待机横条 View 的横向范围内（系统字段 inGestureXRange）。
     */
    fun systemUiReject(
        moduleEnabled: Boolean,
        action: GestureBarTapAction,
        freeformSupported: Boolean,
        dockSupported: Boolean,
        screenInteractive: Boolean,
        keyguardLocked: Boolean,
        inBarRange: Boolean,
        imeVisible: Boolean = false,
        inputMethodActive: Boolean = false,
        systemTransitioning: Boolean = false,
    ): Reject? {
        optionReject(moduleEnabled, action, freeformSupported, dockSupported)?.let {
            return it
        }
        if (!screenInteractive) return Reject.SCREEN_OFF
        if (keyguardLocked) return Reject.KEYGUARD
        if (!inBarRange) return Reject.OUT_OF_BAR
        if (imeVisible || inputMethodActive) return Reject.IME_VISIBLE
        if (systemTransitioning) return Reject.SYSTEM_TRANSITION
        return null
    }

    /**
     * 焦点任务形态判定（纯规则）。
     *
     * 判据顺序：贴边浮标列表（明确已贴边）→ 焦点/可见性 → 分屏/画中画等局部窗口 →
     * zoomState 与浮动场景/bounds。zoomState 为普通小窗但 bounds 铺满整屏时沿用现有
     * 全屏判据（最大化/重新全屏拉起的任务）；zoomState=0 但宿主已判定属于浮动场景说明
     * 正在进入浮动窗，归为 [GestureBarForm.TRANSITIONING] 交给门禁短延迟复判。
     *
     * @param inFloatHandleList 任务在贴边浮标列表里；读不到传 null。
     * @param windowingMode 任务 windowingMode；读不到传 null。2=画中画、3/4=分屏。
     */
    fun focusedForm(
        zoomState: Int,
        flexibleScenario: Boolean,
        fillsScreen: Boolean,
        windowingMode: Int?,
        inFloatHandleList: Boolean?,
        focused: Boolean = true,
        visible: Boolean = true,
    ): GestureBarForm {
        if (inFloatHandleList == true) return GestureBarForm.DOCKED
        if (!focused || !visible) return GestureBarForm.UNSUPPORTED
        if (windowingMode == 2 || windowingMode == 3 || windowingMode == 4) {
            return GestureBarForm.UNSUPPORTED
        }
        return when (zoomState) {
            FreeformZoomState.READY -> GestureBarForm.DOCKED
            FreeformZoomState.MINI -> GestureBarForm.MINI
            FreeformZoomState.ORDINARY ->
                if (fillsScreen) GestureBarForm.FULLSCREEN else GestureBarForm.FREEFORM
            FreeformZoomState.FULLSCREEN ->
                when {
                    flexibleScenario -> GestureBarForm.TRANSITIONING
                    windowingMode == 5 || windowingMode == 6 -> GestureBarForm.UNSUPPORTED
                    else -> GestureBarForm.FULLSCREEN
                }
            else -> GestureBarForm.UNSUPPORTED
        }
    }

    /** 自由浮窗动作按当前形态推进的下一步；已贴边/不支持/过渡态给出对应跳过分支。 */
    fun freeformCycleStep(form: GestureBarForm): FreeformCycleStep =
        when (form) {
            GestureBarForm.FULLSCREEN -> FreeformCycleStep.FULL_TO_FREEFORM
            GestureBarForm.FREEFORM -> FreeformCycleStep.FREEFORM_TO_MINI
            GestureBarForm.MINI -> FreeformCycleStep.MINI_TO_DOCK
            GestureBarForm.DOCKED -> FreeformCycleStep.SKIP_ALREADY_DOCKED
            GestureBarForm.TRANSITIONING -> FreeformCycleStep.SKIP_TRANSITIONING
            GestureBarForm.UNSUPPORTED -> FreeformCycleStep.SKIP_UNSUPPORTED_FORM
        }

    /** 自由浮窗循环每次形态转换的巡检间隔（毫秒）。 */
    const val FREEFORM_CYCLE_POLL_INTERVAL_MS = 60L

    /**
     * 自由浮窗循环单阶段等待上限（毫秒）：请求发出前从步骤开始计时；请求发出后从请求
     * 时刻重新计时（[freeformCycleTimeoutBase]），避免动画进行中因前期等待耗尽预算无谓 abort。
     */
    const val FREEFORM_CYCLE_TIMEOUT_MS = 2_500L

    /**
     * 形态到达目标、系统转场/动画信号全部空闲后，仍需连续确认的巡检次数
     * （间隔 [FREEFORM_CYCLE_POLL_INTERVAL_MS]）。
     *
     * 组合 WMS TransitionController（收集/播放/等待/排队/收尾）、FlexibleTaskController
     * switch/全屏切换动画标志、FlexibleTaskAnimationMonitor 动画场景、任务转场标记与
     * zoomState/bounds/可见性签名，连续多帧稳定才确认完成，避免单次采样落在两次转场间隙。
     */
    const val FREEFORM_CYCLE_STABLE_CONFIRMATIONS = 3

    /**
     * 发起下一步系统切换前，需要连续保持「无转场/无本任务浮窗动画场景/无切换标记/任务签名不变」
     * 的巡检次数；避免用户快速连点触发的瞬态转场尚未收尾就叠加下一次 switchState。
     * 只按系统状态判定，不要求用户停手等待静默：新轻击只计入队列，不重置该连续计数，
     * 也不会推迟完成或发起下一步。
     */
    const val FREEFORM_CYCLE_REQUEST_QUIET_CONFIRMATIONS = 3

    /**
     * 全屏→自由浮窗最短稳定等待（毫秒）：从发起切换起至少等这么久才确认完成；
     * 仍须同时满足系统转场完全结束 + 连续稳定确认，毫秒数只是下限。
     *
     * 全屏→小窗的 zoomState/bounds 约 60–100ms 就变为小窗，但系统 1106 转场/缩放动画仍在播放。
     */
    const val FREEFORM_CYCLE_FULL_SETTLE_MS = 450L

    /**
     * 自由浮窗→迷你窗最短稳定等待（毫秒）：系统 switchState 动画实测约 540ms，
     * 从请求发起起至少等满 650ms 才允许确认 mini 完成；同时必须等动画场景移除、
     * switch 动画标志清零、zoomState/bounds 连续稳定。
     */
    const val FREEFORM_CYCLE_MINI_SETTLE_MS = 650L

    /**
     * 迷你窗→贴边浮标最短稳定等待（毫秒）：系统贴边最小化动画实测约 610–690ms，
     * 从请求发起起至少等满 700ms 才允许确认贴边完成；同时等动画场景移除与转场空闲。
     */
    const val FREEFORM_CYCLE_DOCK_SETTLE_MS = 700L

    /**
     * 上一步完成到下一步发起的节奏间隔（毫秒）：快速连点合并排队后按自然节奏逐个推进，
     * 避免 FULL_OK 后立刻发下一次 switchState/MINI_DOCK 造成连续转场/动画抽搐。
     */
    const val FREEFORM_CYCLE_STEP_GAP_MS = 220L

    /**
     * 循环转换进行中最多排队的手势轻击次数（首步执行中最多再累计 3 次轻击）。
     *
     * 四步循环最多还需 3 次点击（全屏→小窗→迷你→贴边），队列取 3 可覆盖全部剩余步骤
     * 且容纳快速连点；动画期间只排队不重复请求，贴边完成后剩余队列安全丢弃（BUSY_DROP）。
     */
    const val FREEFORM_CYCLE_MAX_QUEUED_TAPS = 3

    /**
     * 下一步系统切换是否已越过节奏间隔并通过连续无转场/无动画稳定确认。
     * 只看系统空闲确认次数与节奏间隔，不读取/等待「最后一次轻击」的时间。
     */
    fun freeformCycleRequestReady(
        nowMs: Long,
        notBeforeMs: Long,
        quietConfirmations: Int,
    ): Boolean =
        nowMs >= notBeforeMs &&
            quietConfirmations >= FREEFORM_CYCLE_REQUEST_QUIET_CONFIRMATIONS

    /** 当前步骤是否已越过最短稳定窗口并通过连续稳定确认。 */
    fun freeformCycleCompleteReady(
        nowMs: Long,
        minCompleteAtMs: Long,
        stableConfirmations: Int,
    ): Boolean =
        nowMs >= minCompleteAtMs &&
            stableConfirmations >= FREEFORM_CYCLE_STABLE_CONFIRMATIONS

    /**
     * 当前步骤超时计时起点：步骤尚未发出系统请求（attempts=0）时从步骤开始计时；
     * 已发出请求（attempts>0 且 lastInvokeAt>0）时从请求时刻重新计时。
     *
     * 快速连点/系统等待期间步骤开始可能早于真正请求数百毫秒甚至数秒；若仍从步骤开始算
     * 超时，动画刚启动就会被判 TIMEOUT（真机 08:46 日志 MINI_TO_DOCK_FAILED_TIMEOUT_docked）。
     */
    fun freeformCycleTimeoutBase(startedAtMs: Long, attempts: Int, lastInvokeAtMs: Long): Long =
        if (attempts > 0 && lastInvokeAtMs > 0L) lastInvokeAtMs else startedAtMs

    /** 当前步骤是否已超过单阶段等待上限（见 [freeformCycleTimeoutBase]）。 */
    fun freeformCycleTimedOut(
        nowMs: Long,
        startedAtMs: Long,
        attempts: Int,
        lastInvokeAtMs: Long,
    ): Boolean =
        nowMs - freeformCycleTimeoutBase(startedAtMs, attempts, lastInvokeAtMs) >=
            FREEFORM_CYCLE_TIMEOUT_MS

    /**
     * 超时兜底：目标形态/贴边态与任务签名已连续保持稳定的最短时间（毫秒）。
     *
     * 用户连续轻击会让每次按下/抬起产生短暂的桌面焦点转场（WMS 忙信号）；若在
     * 2500ms 超时时目标形态与任务签名其实早已稳定，且没有本任务动画场景/切换标记，
     * 仍可确认本次转换完成（或发出唯一一次下一步请求），不把已完成的切换误判超时
     * 并丢弃排队轻击。正常路径仍以等待系统动画/转场真正结束为准。
     */
    const val FREEFORM_CYCLE_TIMEOUT_STABLE_MS = 300L

    /** 超时兜底条件：任务签名连续稳定至少 [FREEFORM_CYCLE_TIMEOUT_STABLE_MS]。 */
    fun freeformCycleTimeoutFallbackReady(nowMs: Long, targetStableSinceMs: Long): Boolean =
        targetStableSinceMs > 0L && nowMs - targetStableSinceMs >= FREEFORM_CYCLE_TIMEOUT_STABLE_MS

    /**
     * system_server 最终门禁；返回 null 表示可继续取焦点任务并执行动作。
     *
     * 读取宿主状态的回调按判定顺序求值：前面的条件已拒绝时，后面的 WMS/任务树读取不会发生。
     * 自由浮窗动作允许全屏/普通小窗/迷你窗，贴边浮标动作仍只允许全屏；
     * 过渡态交给 [serverRetryDelay] 复判，已贴边/不支持的形态由执行器记 SKIP 日志后安全忽略。
     */
    fun serverReject(
        moduleEnabled: Boolean,
        action: GestureBarTapAction,
        freeformSupported: Boolean,
        dockSupported: Boolean,
        environmentActive: () -> Boolean,
        systemPanelForeground: () -> Boolean,
        criticalForeground: () -> Boolean,
        imeVisible: () -> Boolean,
        modulePanelOpen: () -> Boolean,
        foregroundPackage: () -> String?,
        launcherPackages: Set<String>,
        blacklisted: (String) -> Boolean,
        focusedForm: (String) -> GestureBarForm,
        inputMethodActive: () -> Boolean = { false },
        systemTransition: () -> Boolean = { false },
    ): Reject? {
        optionReject(moduleEnabled, action, freeformSupported, dockSupported)?.let {
            return it
        }
        if (!environmentActive()) return Reject.ENV_UNAVAILABLE
        if (systemPanelForeground()) return Reject.SYSTEM_PANEL
        if (criticalForeground()) return Reject.CRITICAL_FOREGROUND
        if (imeVisible() || inputMethodActive()) return Reject.IME_VISIBLE
        if (systemTransition()) return Reject.SYSTEM_TRANSITION
        if (modulePanelOpen()) return Reject.MODULE_PANEL
        val packageName = foregroundPackage() ?: return Reject.NO_FOCUSED_TASK
        if (packageName in launcherPackages) return Reject.LAUNCHER
        if (blacklisted(packageName)) return Reject.BLACKLISTED
        when (action) {
            GestureBarTapAction.Freeform ->
                if (focusedForm(packageName) == GestureBarForm.TRANSITIONING) {
                    return Reject.TRANSITIONING
                }
            GestureBarTapAction.Dock ->
                if (focusedForm(packageName) != GestureBarForm.FULLSCREEN) {
                    return Reject.NOT_FULLSCREEN
                }
            GestureBarTapAction.FollowSystem -> Unit
        }
        return null
    }

    /** system_server 最终门禁等待过渡态结束的最长时间（毫秒）。 */
    const val SERVER_SETTLE_TIMEOUT_MS = 300L

    /** 过渡态复判间隔（毫秒）；总窗口内按此间隔重试。 */
    const val SERVER_SETTLE_RETRY_MS = 60L

    /**
     * 可能由「轻击按下→抬起」期间桌面/最近任务短暂前置造成的最终门禁拒绝。
     *
     * 只对这些原因在 [SERVER_SETTLE_TIMEOUT_MS] 内复判；模块/选项/环境/关键界面/IME/浮层/
     * 排除列表等稳定拒绝立即生效，不拖延日志。
     */
    private val TRANSIENT_SERVER_REJECTS =
        setOf(
            Reject.LAUNCHER,
            Reject.NO_FOCUSED_TASK,
            Reject.NOT_FULLSCREEN,
            Reject.SYSTEM_PANEL,
            Reject.TRANSITIONING,
        )

    /**
     * system_server 最终门禁遇到过渡态拒绝时的复判延迟；返回 null 表示直接按拒绝处理。
     *
     * @param reject [serverReject] 的结果；null 表示已通过，无需复判。
     * @param elapsedMs 本次轻击广播到达后已经过的时长（毫秒）。
     */
    fun serverRetryDelay(reject: Reject?, elapsedMs: Long): Long? {
        if (reject == null) return null
        if (reject !in TRANSIENT_SERVER_REJECTS) return null
        if (elapsedMs < 0L || elapsedMs >= SERVER_SETTLE_TIMEOUT_MS) return null
        return minOf(SERVER_SETTLE_RETRY_MS, SERVER_SETTLE_TIMEOUT_MS - elapsedMs)
    }

    /**
     * 自由浮窗循环遇到系统转场/形态过渡拒绝时的复判延迟（毫秒）；返回 null 表示不再等待。
     *
     * [Reject.SYSTEM_TRANSITION] 不在常规 300ms 过渡复判集合里，自由浮窗循环需要更长的转场窗口；
     * [Reject.TRANSITIONING] 在常规 300ms 用完后也可继续复判到 [FREEFORM_CYCLE_TIMEOUT_MS]。
     * 其它拒绝与其它轻击动作不延长等待。
     */
    fun freeformCycleWaitDelay(reject: Reject?, elapsedMs: Long): Long? {
        if (reject == null) return null
        if (reject != Reject.SYSTEM_TRANSITION && reject != Reject.TRANSITIONING) return null
        if (elapsedMs < 0L || elapsedMs >= FREEFORM_CYCLE_TIMEOUT_MS) return null
        return minOf(FREEFORM_CYCLE_POLL_INTERVAL_MS, FREEFORM_CYCLE_TIMEOUT_MS - elapsedMs)
    }


}
