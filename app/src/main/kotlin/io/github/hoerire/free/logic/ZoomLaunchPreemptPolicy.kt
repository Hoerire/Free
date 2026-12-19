package io.github.hoerire.free.logic

import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.config.ZoomScenario

/** 抢占判定的结论：是否改走系统 zoom 入口代发，以及代发时使用的目标包名。 */
internal class ZoomLaunchPreempt(val eligible: Boolean, val target: String?) {
    companion object {
        /** 被门禁拦下：不改写，原启动照常执行，此时没有可用的目标包名。 */
        internal val BLOCKED = ZoomLaunchPreempt(eligible = false, target = null)
    }
}

/**
 * 「轻量打开」的抢占路径判定：是否改走系统 zoom 入口代发这次启动。
 *
 * 下列情形无法在原启动上补参数，只能由系统 zoom 入口重新发起：后台代发的启动（复制链接）、
 * 目标应用经中转页的二次启动（应用跳转）、需要系统过渡动画的通知点击与控制中心入口、
 * 分身应用的通知点击（补参数路径对分身一律不改写）。
 *
 * 判定只读 [ZoomLaunchRequest] 与配置快照，宿主状态经 [ZoomLaunchHost] 按需查询。
 * 日志不在这里输出，而是以 [ZoomLaunchLog] 交给注入侧：每个分支都有一条可检索的日志码。
 */
internal object ZoomLaunchPreemptPolicy {
    /**
     * 是否改走系统 zoom 入口代发这次启动。
     *
     * 返回 [ZoomLaunchPreempt.BLOCKED] 或 [ZoomLaunchPreempt.eligible] 为 false 时，
     * 原启动照常执行。
     *
     * [request] 在前置门禁通过后才读取：开关关闭或前台应用命中名单时不读取启动事实，
     * 与「关闭后该分支不做任何改动」的口径一致。
     * [settings] 为进入本次判定时的配置快照，整条路径沿用同一份，保证同一次启动内开关取值一致。
     * [stage] 为挂钩点名称（execute / executeRequest），只用于在日志码中区分两次回调。
     */
    fun eligible(
        stage: String,
        settings: ModuleSettingsSnapshot,
        request: () -> ZoomLaunchRequest,
        host: ZoomLaunchHost,
        memory: ZoomLaunchInjectMemory,
        log: (ZoomLaunchLog) -> Unit,
    ): ZoomLaunchPreempt {
        if (entryClosed(stage, settings, request, host, log)) return ZoomLaunchPreempt.BLOCKED
        val facts = request()
        val fromSystemUi = ZoomLaunchRules.isFromSystemUi(facts, host.systemUiUid())
        val target =
            ZoomLaunchRules.preemptTarget(facts)
                ?: run {
                    log(ZoomLaunchLog.debug { "ZOOM_SKIP_PREEMPT_NO_TARGET_$stage" })
                    return ZoomLaunchPreempt.BLOCKED
                }
        if (targetClosed(stage, facts, host, target, log)) return ZoomLaunchPreempt.BLOCKED
        // 带 resultTo 的跨应用启动（登录、授权、选图、分享回传）一律不做改写：
        // 官方自己就会把这类流程放进小窗，模块另起一次启动反而会打断回传链路，
        // 表现为授权窗不关闭、登录页白屏。
        //
        // 例外只有一个：目标应用自己的「中转页」二次发起同一目标（Via 用
        // mark.via/.Trampoline 接链接）。它的结果只给自己用，放行就等于必然退化成
        // 全屏；判据限定得很窄：Activity 名含 Trampoline、由目标自己发起、action 为
        // VIEW、距上次注入 3 秒内。
        val trampolineRelay =
            facts.hasResultTo && memory.isTrampolineRelay(facts.callingPackage, facts.action, target)
        if (facts.hasResultTo && !trampolineRelay) {
            // 桌面图标点击不记录跳过原因，避免掩盖真正的异常。
            if (ZoomLaunchRules.isLauncherIconLaunch(facts, host.launcherUids())) {
                return ZoomLaunchPreempt.BLOCKED
            }
            log(
                ZoomLaunchLog.debug {
                    "ZOOM_SKIP_RESULT_TO_cp" + facts.callingPackage +
                        "_tg" + target +
                        "_ac" + facts.action.orEmpty() +
                        "_li" + (memory.lastInjectTarget ?: "-") +
                        "_tp" + (if (memory.lastInjectTrampoline) 1 else 0) +
                        "_ag" + memory.millisSinceLastInject()
                },
            )
            return ZoomLaunchPreempt.BLOCKED
        }
        val sceneEligible = sceneEligible(facts, settings, host, fromSystemUi, target, trampolineRelay)
        log(
            ZoomLaunchLog.debug {
                "ZOOM_DECISION_" + stage +
                    "_ok" + sceneEligible +
                    "_pi" + (if (facts.hasPendingIntent) 1 else 0) +
                    "_su" + (if (fromSystemUi) 1 else 0) +
                    "_cp" + facts.callingPackage +
                    "_tg" + target
            },
        )
        return ZoomLaunchPreempt(eligible = sceneEligible, target = target)
    }

    /**
     * 与目标无关的前置门禁，命中即拦下。
     *
     * 返回 true 表示不改写，原启动照常执行。
     */
    private fun entryClosed(
        stage: String,
        settings: ModuleSettingsSnapshot,
        request: () -> ZoomLaunchRequest,
        host: ZoomLaunchHost,
        log: (ZoomLaunchLog) -> Unit,
    ): Boolean {
        // 抢占开小窗属于小窗链路：「启用交互」关闭后不再改写任何启动。
        if (!settings.zoomInteractionActive) {
            log(ZoomLaunchLog.debug { "ZOOM_SKIP_DISABLED_$stage" })
            return true
        }
        // 排除列表内的应用在前台时停用模块全部功能，抢占这条快捷通道一并失效。
        if (host.isForegroundExcluded()) {
            log(ZoomLaunchLog.debug { "ZOOM_SKIP_BLACKLIST_PREEMPT_$stage" })
            return true
        }
        // 禁用浮窗内的应用在前台时，抢占同样不做。
        if (host.isForegroundZoomExcluded() && settings.zoomInteractionActive) {
            log(ZoomLaunchLog.debug { "ZOOM_SKIP_ZOOM_EXCLUDED_PREEMPT_$stage" })
            return true
        }
        val facts = request()
        if (!facts.hasIntent) {
            log(ZoomLaunchLog.debug { "ZOOM_SKIP_PREEMPT_NO_INTENT_$stage" })
            return true
        }
        // 通话界面保持全屏：来电接听不能落进小窗。
        if (facts.callActivity) {
            log(ZoomLaunchLog.debug { "ZOOM_SKIP_CALL_ACTIVITY_$stage" })
            return true
        }
        // 模块侧代发的启动（更多面板里的快捷方式）显式要求保持全屏：按组件推测会误伤
        // 真正该开小窗的应用启动，只有发起方自己知道这次是不是快捷方式。
        if (facts.markedFullscreen) {
            log(ZoomLaunchLog.debug { "ZOOM_SKIP_MARKED_FULLSCREEN_$stage" })
            return true
        }
        // 发往分身用户的启动不改写：按当前用户代发会让通知落到主应用上。
        // 例外是分身应用的通知点击（通知中心、通知横幅、气泡通知）：补参数路径对分身一律不改写
        // （小窗参数在分身里建不出窗口），小窗只能由系统 zoom 入口按分身用户代发，
        // 代发用的用户见 [ZoomLaunchRules.zoomLaunchUser]。
        if (ZoomLaunchRules.isForOtherUser(facts.launchUser, host.currentUserId())) {
            if (!ZoomLaunchRules.isCloneNoticeClick(facts, host)) {
                log(ZoomLaunchLog.debug { "ZOOM_SKIP_OTHER_USER_" + stage + "_u" + facts.launchUser })
                return true
            }
            // 通过的启动带 PendingIntent 且不属于控制中心入口，场景判定落在通知中心与通知横幅分支。
            log(ZoomLaunchLog.debug { "ZOOM_CLONE_NOTIFICATION_" + stage + "_u" + facts.launchUser })
        }
        return false
    }

    /**
     * 与目标相关的门禁：分享流程、目标与发起方的禁用浮窗名单。
     *
     * 返回 true 表示不改写，原启动照常执行。
     */
    private fun targetClosed(
        stage: String,
        facts: ZoomLaunchRequest,
        host: ZoomLaunchHost,
        target: String,
        log: (ZoomLaunchLog) -> Unit,
    ): Boolean {
        // 分享流程（SEND / SEND_MULTIPLE / SENDTO / CHOOSER）一律不抢占：官方会把
        // 分享页放进小窗，模块另起一次系统级启动会丢掉 content:// 的读授权，
        // 目标应用读不到文件，分享直接失败。
        if (facts.action in ZoomLaunchRules.SHARE_FLOW_ACTIONS) {
            log(ZoomLaunchLog.debug { "ZOOM_SKIP_SHARE_FLOW_PREEMPT_$stage" })
            return true
        }
        // 目标在禁用浮窗内，抢占不做。
        if (host.isZoomExcluded(target)) {
            log(ZoomLaunchLog.debug { "ZOOM_SKIP_EXCLUDED_TARGET_PREEMPT_$target" })
            return true
        }
        // 发起方在禁用浮窗内，其代发的启动同样不抢占。
        if (host.isZoomExcluded(facts.callingPackage)) {
            log(ZoomLaunchLog.debug { "ZOOM_SKIP_EXCLUDED_CALLER_PREEMPT_" + facts.callingPackage })
            return true
        }
        return false
    }

    /**
     * 场景判定，先命中先返回：
     * 1. 锁屏与息屏状态下不接管任何启动；
     * 2. 复制链接：系统分发服务代发的第三方启动；
     * 3. 应用跳转：目标应用的中转页二次发起同一目标；
     * 4. 控制中心的磁贴与快捷入口；
     * 5. 通知中心与通知横幅点击（含分身应用的通知点击）；
     * 6. 系统界面发起的其余启动，归入控制中心。
     *
     * 控制中心必须先于通知点击判定：磁贴长按等入口同样携带 PendingIntent，
     * 先按 PendingIntent 归类会把这次启动算到通知中心开关下，两个开关互相串。
     */
    private fun sceneEligible(
        facts: ZoomLaunchRequest,
        settings: ModuleSettingsSnapshot,
        host: ZoomLaunchHost,
        fromSystemUi: Boolean,
        target: String,
        trampolineRelay: Boolean,
    ): Boolean =
        when {
            // 锁屏与息屏状态下不接管任何启动：此时系统正在显示锁屏界面或恢复桌面，
            // 抢占会使窗口创建在锁屏之下，解锁前不可见，表现为点击无响应。
            !host.isDeviceUnlocked() -> false

            // 第三方应用把 Intent 交给系统分发服务代发（酷安点链接 → 浏览器就属这类）：
            // 该启动由后台发起，往 options 里注入小窗参数会被柔性任务控制器拒绝
            // （adjustOptionsForFlexibleTask reason:9），窗口创建不出来，表现为点击无反应。
            // 只能改走系统 zoom 入口重发；重发失败时原启动照常进行，退化为全屏。
            host.pendingDispatchOwner() != null &&
                settings.zoomLaunchClipboardEffective &&
                !settings.isZoomSceneExcluded(ZoomScenario.Clipboard, target) &&
                target !in ZoomLaunchRules.SKIP_TARGETS -> true

            // 目标应用自己用中转页（Via 的 .Trampoline 就属这类）二次发起同一目标的 VIEW：
            // 第一次注入的 options 会在第二次启动时被 adjustOptionsForFlexibleTask 以 reason:9 拒绝，
            // 结果退化成全屏。判据是「目标自己发起 + 目标与前一次注入相同 + 3 秒内」。
            settings.zoomLaunchInterAppEffective &&
                !settings.isZoomSceneExcluded(ZoomScenario.InterApp, target) &&
                target !in ZoomLaunchRules.SKIP_TARGETS &&
                trampolineRelay -> true

            // 控制中心必须先于「通知」判定：磁贴长按等入口同样携带 PendingIntent，
            // 若先按 PendingIntent 判，这次启动就会落到「通知中心」开关下，两个开关互相串。
            ZoomLaunchRules.isControlCenterLaunch(facts) ->
                settings.zoomLaunchControlCenterEffective &&
                    !settings.isZoomSceneExcluded(ZoomScenario.ControlCenter, target) &&
                    target !in ZoomLaunchRules.SKIP_TARGETS_FOR_TILES

            // 通知中心与通知横幅：系统界面正常注入时，通知入队那一刻就把小窗参数写进
            // PendingIntent。但 execute 阶段还读不到那份 options（az 恒为假），
            // 这里先按系统 zoom 入口代发；代发失败再走补参数路径兜底。
            facts.hasPendingIntent ->
                fromSystemUi &&
                    ZoomLaunchRules.notificationAllowed(settings, target, host) &&
                    target !in ZoomLaunchRules.SKIP_TARGETS &&
                    !host.launchOptionsAlreadyZoom()

            // 控制中心磁贴的长按入口与通知点击一样，需要系统 zoom 启动才带过渡动画；
            // 该路径允许打开系统设置页，仅排除系统界面自身。
            fromSystemUi ->
                settings.zoomLaunchControlCenterEffective &&
                    !settings.isZoomSceneExcluded(ZoomScenario.ControlCenter, target) &&
                    target !in ZoomLaunchRules.SKIP_TARGETS_FOR_TILES

            else -> false
        }
}
