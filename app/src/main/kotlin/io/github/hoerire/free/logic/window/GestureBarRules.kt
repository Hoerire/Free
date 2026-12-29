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

    /** 自由浮窗四态循环连点排队冷却（毫秒）：保持快速三连点推进全屏→小窗→迷你→贴边。 */
    const val FREEFORM_TRIGGER_COOLDOWN_MS = 120L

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

    /** 自由浮窗循环单次转换等待上限（毫秒）。 */
    const val FREEFORM_CYCLE_TIMEOUT_MS = 2_500L

    /**
     * 形态到达目标后需要连续确认的巡检次数（间隔 [FREEFORM_CYCLE_POLL_INTERVAL_MS]）。
     *
     * 先等系统转场/切换动画标志全部结束，再连续确认形态稳定，避免前一个动画/转场
     * 尚未收尾就推进下一步或触发下一次 switchState 造成动画重启、闪屏。
     */
    const val FREEFORM_CYCLE_STABLE_CONFIRMATIONS = 2

    /**
     * 全屏→自由浮窗最短稳定等待（毫秒）：从发起切换起至少等这么久才确认完成。
     *
     * 全屏→小窗的 zoomState/bounds 约 60–100ms 就变为小窗，但系统转场/缩放动画仍在播放；
     * 不能只靠形态/宿主转场标志（标志可能缺失）立刻推进下一步，必须留足过渡。
     */
    const val FREEFORM_CYCLE_FULL_SETTLE_MS = 450L

    /**
     * 自由浮窗→迷你窗最短稳定等待（毫秒）：系统 switchState 动画实测约 540ms，
     * 从请求发起起至少等满 650ms 才允许确认 mini 完成（不只依赖形态/动画标志）。
     */
    const val FREEFORM_CYCLE_MINI_SETTLE_MS = 650L

    /**
     * 迷你窗→贴边浮标最短稳定等待（毫秒）：系统贴边最小化动画实测约 610–690ms，
     * 从请求发起起至少等满 700ms 才允许确认贴边完成。
     */
    const val FREEFORM_CYCLE_DOCK_SETTLE_MS = 700L

    /**
     * 上一步完成到下一步发起的节奏间隔（毫秒）：快速连点合并排队后按自然节奏逐个推进，
     * 避免 FULL_OK 后立刻发下一次 switchState/MINI_DOCK 造成连续转场/动画抽搐。
     */
    const val FREEFORM_CYCLE_STEP_GAP_MS = 220L

    /**
     * 动画/转场标志最长保护窗口（毫秒）：超过后改用形态稳定+时间兜底，
     * 避免宿主字段差异导致标志误报一直为 true 而卡死四态循环。
     */
    const val FREEFORM_CYCLE_TRANSITION_GUARD_MS = 1_200L

    /** 循环转换进行中最多排队的手势轻击次数（首步执行中最多再排两步）。 */
    const val FREEFORM_CYCLE_MAX_QUEUED_TAPS = 2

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
