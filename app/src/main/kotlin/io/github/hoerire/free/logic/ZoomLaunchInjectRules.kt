package io.github.hoerire.free.logic

import io.github.hoerire.free.config.KnownPackages
import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.config.ZoomScenario

/**
 * 上一次补参数注入的目标、时刻，以及这次注入是否经中转页启动。
 *
 * 目标应用用中转页二次发起同一目标时，Intent 是隐式的（component 为 null），届时取不到类名；
 * 因此「是否经中转页」必须在注入时记录，供其后的抢占判定沿用。
 *
 * [uptimeMillis] 为单调时钟来源，由注入侧提供，判定与单测不依赖系统时钟。
 */
internal class ZoomLaunchInjectMemory(private val uptimeMillis: () -> Long) {
    /** 上一次注入的目标包名。 */
    @Volatile
    var lastInjectTarget: String? = null
        private set

    @Volatile
    var lastInjectAt: Long = 0L
        private set

    /** 上一次注入的目标组件类名含 Trampoline。 */
    @Volatile
    var lastInjectTrampoline: Boolean = false
        private set

    /** 记录一次注入；[trampoline] 表示这次注入的目标组件类名含 Trampoline。 */
    fun record(target: String?, trampoline: Boolean) {
        lastInjectTarget = target
        lastInjectAt = uptimeMillis()
        lastInjectTrampoline = trampoline
    }

    /**
     * 是否为「目标应用自己的中转页二次发起同一目标」。
     *
     * 判据保持最窄，避免误伤授权与回传链路：发起方就是目标、action 为 VIEW、
     * 目标与上一次注入相同、距上一次注入不足 [ZoomLaunchRules.TRAMPOLINE_WINDOW_MS]，
     * 且上一次注入经中转页启动。
     */
    fun isTrampolineRelay(callingPackage: String?, action: String?, target: String): Boolean {
        if (callingPackage != target) return false
        if (action != ZoomLaunchRules.ACTION_VIEW) return false
        if (lastInjectTarget != target) return false
        if (uptimeMillis() - lastInjectAt >= ZoomLaunchRules.TRAMPOLINE_WINDOW_MS) return false
        return lastInjectTrampoline
    }

    /** 距上一次注入的毫秒数；诊断日志用。 */
    fun millisSinceLastInject(): Long = uptimeMillis() - lastInjectAt
}

/**
 * 「轻量打开」的补参数路径判定：在原启动的 ActivityOptions 中补小窗参数时命中的场景。
 *
 * 抢占未命中的启动进入本路径。判定只读 [ZoomLaunchRequest] 与配置快照，宿主状态经
 * [ZoomLaunchHost] 按需查询。日志不在这里输出，而是以 [ZoomLaunchLog] 交给注入侧：
 * 每个分支都有一条可检索的日志码。
 */
internal object ZoomLaunchInjectPolicy {
    /**
     * 补小窗参数时命中的场景；不满足条件时返回 null，启动交由系统处理。
     *
     * 判定按以下顺序进行，先命中先返回：
     * 1. 「启用交互」开关、已注入标记、保持全屏标记、通话界面；分身与主应用走同一套判定，
     *    执行层对分身改走系统 zoom 入口（补参数只对主用户成立）；
     * 2. 全局搜索；
     * 3. 「启用交互」开关（与全局开关并列）、锁屏、前台应用的排除列表与禁用浮窗；
     * 4. 分享流程；
     * 5. 统一目标解析与目标 / 发起方的禁用浮窗名单；
     * 6. 控制中心（磁贴、快捷入口，统一按解析后的目标判场景排除与系统目标）；
     * 7. 应用锁放行、跨应用跳转的原路返回；
     * 8. 通知点击（发起方为系统界面且携带 PendingIntent）；
     * 9. 文件选择与 SDK 回传页，不改写；
     * 10. 应用跳转（双方均为第三方的跨包启动；VIEW 的链接跳转即使携带 resultTo
     *     也由模块接管，其余携带 resultTo 的跨包启动仍让给官方）；
     * 11. 系统界面自身发起的其余启动，按通知中心 / 通知横幅区分；控制中心内点击应用图标。
     *
     * 顺序不可调整：
     * - 通知点击与文件选择都携带 resultTo，排在其后会先被应用跳转分支命中；
     * - 控制中心分支必须先于通知判定（磁贴长按同样携带 PendingIntent），
     *   且晚于目标解析与名单门禁，与抢占路径同口径。
     *
     * system_server 以 MAIN 启动的落点（系统通知、模块管理工具）不单列场景：
     * 由系统按全屏处理，模块不参与改写。
     * 未命中任何分支的来源落到末尾的「无规则」出口，原样放行。
     *
     * [request] 在「启用交互」开关通过后才读取，关闭时原样交给系统。
     */
    fun reason(
        request: () -> ZoomLaunchRequest,
        host: ZoomLaunchHost,
        log: (ZoomLaunchLog) -> Unit,
    ): ZoomLaunchReason? {
        // 注入小窗参数属于小窗链路：「启用交互」关闭后原样交给系统。
        if (!host.settings.zoomInteractionActive) return null
        val facts = request()
        if (entryClosed(facts, host, log)) return null
        // 诊断：记录进入场景判定的发起方与目标，排障时据此核对后续分支的输入。
        log(
            ZoomLaunchLog.debug {
                val label = facts.componentPackage ?: facts.intentPackage
                "ZOOM_ENTRY_c" + facts.callingUid +
                    "_r" + facts.realCallingUid +
                    "_rr" + facts.requestRealUid +
                    "_pi" + (if (facts.hasPendingIntent) 1 else 0) +
                    "_" + label +
                    "_" + facts.action +
                    "_cc" + (if (host.isFromControlCenter(label ?: "")) 1 else 0)
            },
        )
        val reason = sceneReason(facts, host, log)
        if (reason == null) logShadeLeftToNative(facts, host, log)
        return reason
    }

    /**
     * 诊断：通过入口门禁、却没有命中任何场景的通知中心 / 通知横幅启动，记录关键状态，
     * 用于区分「放行后系统原生打开」与「此处已写入参数」。
     *
     * 入口门禁拦下的启动不记录：这类启动在门禁处已有对应的原因码。
     */
    private fun logShadeLeftToNative(
        facts: ZoomLaunchRequest,
        host: ZoomLaunchHost,
        log: (ZoomLaunchLog) -> Unit,
    ) {
        if (!facts.hasPendingIntent && facts.callingPackage != KnownPackages.SYSTEM_UI) return
        log(
            ZoomLaunchLog.debug {
                val alreadyZoom = host.launchOptionsAlreadyZoom()
                "ZOOM_SHADE_DIAG_cp" + facts.callingPackage +
                    "_pi" + (if (facts.hasPendingIntent) 1 else 0) +
                    "_az" + (if (alreadyZoom) 1 else 0) +
                    "_ex" + facts.appliedMark +
                    "_ac" + facts.action.orEmpty() +
                    "_tg" + (facts.componentPackage ?: facts.intentPackage).orEmpty()
            },
        )
    }

    /**
     * 入口门禁，命中即不改写。
     *
     * 分身与主应用使用同一套门禁和场景判定；小窗启动参数只对主用户成立，
     * 分身改走系统 zoom 入口由执行层按目标用户代发（见 `ActivityStarterZoomInjector`）。
     */
    private fun entryClosed(
        facts: ZoomLaunchRequest,
        host: ZoomLaunchHost,
        log: (ZoomLaunchLog) -> Unit,
    ): Boolean {
        if (!facts.hasIntent) {
            log(ZoomLaunchLog.debug { "ZOOM_SKIP_NO_INTENT" })
            return true
        }
        // 模块侧已标记「保持全屏」的启动（分身气泡通知、来电通知）不补小窗参数；
        // 只在抢占路径检查会让通知场景的补参数仍把它改成小窗。
        if (facts.markedFullscreen) {
            log(ZoomLaunchLog.debug { "ZOOM_SKIP_MARKED_FULLSCREEN_INJECT" })
            return true
        }
        // 通话界面不补小窗参数：来电与去电都保持系统默认的全屏通话界面。
        if (facts.callActivity) {
            log(ZoomLaunchLog.debug { "ZOOM_SKIP_CALL_ACTIVITY_INJECT" })
            return true
        }
        if (facts.appliedMark == 1) {
            val label = facts.componentPackage ?: facts.intentPackage
            if (host.launchOptionsAlreadyZoom()) {
                log(ZoomLaunchLog.debug { "ZOOM_SKIP_ALREADY_APPLIED_$label" })
                return true
            }
            // 标记还在、小窗参数却没了：这次启动被其他模块重新派发过（日志显示
            // com.alphi.activitystartmanager 这类「跳转拦截器」会先拦下询问，再拿原始
            // Intent 重发一次，ActivityOptions 在这一步丢失）。按标记跳过等于永远全屏，
            // 必须重新注入。正常的两段回调里参数跟着 starter 走，不会出现参数丢失。
            log(ZoomLaunchLog.debug { "ZOOM_REAPPLY_OPTIONS_LOST_$label" })
        }
        val currentUserId = host.currentUserId()
        val targetUser = ZoomLaunchRules.zoomLaunchUser(facts, currentUserId)
        if (targetUser != currentUserId) {
            log(ZoomLaunchLog.debug { "ZOOM_CLONE_TARGET_INJECT_u$targetUser" })
        }
        return false
    }

    /**
     * 场景判定前半段：全局搜索、前台名单门禁、目标解析与控制中心。
     * 后续分支见 [afterGuardReason]。
     */
    private fun sceneReason(
        facts: ZoomLaunchRequest,
        host: ZoomLaunchHost,
        log: (ZoomLaunchLog) -> Unit,
    ): ZoomLaunchReason? {
        // 全局搜索（桌面下拉）必须最先短路：桌面以 startActivityForResult 拉起搜索页，
        // 携带 resultTo 且 action 不是 MAIN，交给后面的「应用跳转」分支就会被改成小窗。
        if (facts.action == ZoomLaunchRules.ACTION_GLOBAL_SEARCH) {
            log(ZoomLaunchLog.info { "ZOOM_SKIP_GLOBAL_SEARCH" })
            return null
        }
        // 「轻量打开」是启动入口的改写开关：关闭时全部回到系统默认的全屏行为。
        if (!host.settings.zoomInteractionActive) {
            log(ZoomLaunchLog.info { "ZOOM_SCENES_ALL_OFF" })
            return null
        }
        // 锁屏与息屏状态下不改写任何启动：此时系统正在显示锁屏界面或恢复桌面，
        // 注入的参数会让窗口创建在锁屏之下，或表现为「小窗悬浮在全屏之上」。
        // 抢占路径有同一条判定；补参数路径也必须拦截，否则即使系统界面侧拒绝改写，
        // 锁屏下从通知中心点开的通知仍会被补成小窗。
        if (!host.isDeviceUnlocked()) {
            log(ZoomLaunchLog.debug { "ZOOM_SKIP_KEYGUARD" })
            return null
        }
        // 排除列表：该应用在前台时停用模块全部功能，判定点与全局开关并列，
        // 因此通知点击、磁贴、中转页抢占、应用跳转全部一并失效。
        if (host.isForegroundExcluded()) {
            log(ZoomLaunchLog.info { "ZOOM_SKIP_BLACKLIST_FOREGROUND" })
            return null
        }
        // 禁用浮窗：该列表内的应用在前台时，任何启动都不改写。
        // 与排除列表分开判定、分开打日志，排障时能看出是哪一层拦下的。
        if (host.isForegroundZoomExcluded()) {
            log(ZoomLaunchLog.debug { "ZOOM_SKIP_ZOOM_EXCLUDED" })
            return null
        }
        // 分享流程（SEND / SEND_MULTIPLE / SENDTO / CHOOSER）一律不改写，与抢占路径同口径：
        // 目标通常是应用的中转页（如 QQ 的 JumpActivity），分享流程依赖它的生命周期；
        // 开成小窗后，退场时要么被系统收成贴边浮标，要么被收窗关掉，都会导致分享跳转失败。
        // 与文件选择、授权页同一口径，统一在入口处放行。
        if (facts.action in ZoomLaunchRules.SHARE_FLOW_ACTIONS) {
            log(ZoomLaunchLog.debug { "ZOOM_SKIP_SHARE_FLOW_ac" + facts.action })
            return null
        }
        // 通知点击经 PendingIntent 下发，发起方为系统界面。
        //
        // 常规通知由系统界面的通知启动入口改写参数，此处若再次写入会覆盖系统已设定的
        // 值；但系统通知（如电池、下载完成）走的是另一条路径，系统界面并不改写。
        // 因此不在这里放弃，改为交由下方判定处理：已被改写的启动会在 alreadyZoom
        // 处原样放行，未改写的才补写参数。
        val systemUiPending = facts.hasPendingIntent && facts.callingPackage == KnownPackages.SYSTEM_UI

        // 大量跳转以 action 隐式启动，没有显式组件；按目标用户解析出目标包后才能参与判定。
        val target =
            ZoomLaunchRules.launchTarget(facts) {
                host.resolveImplicitTarget(
                    ZoomLaunchRules.zoomLaunchUser(facts, host.currentUserId()),
                )
            } ?: run {
                log(ZoomLaunchLog.debug { "ZOOM_SKIP_NO_TARGET_ac" + facts.action.orEmpty() })
                return null
            }
        if (targetClosed(facts, host, target, log)) return null

        // 控制中心（磁贴、快捷入口）：统一目标解析与名单门禁之后判定，与抢占路径同口径；
        // 必须先于通知分支：磁贴长按等入口同样携带 PendingIntent，
        // 若先按 PendingIntent 判，这次启动就会落到「通知中心」开关下，两个开关互相串。
        if (ZoomLaunchRules.isControlCenterLaunch(facts)) {
            if (!host.settings.zoomLaunchControlCenterEffective) {
                log(ZoomLaunchLog.debug { "ZOOM_SKIP_CC_OFF" })
                return null
            }
            if (target in ZoomLaunchRules.SKIP_TARGETS_FOR_TILES) {
                log(ZoomLaunchLog.debug { "ZOOM_SKIP_CC_TARGET_tg" + target })
                return null
            }
            if (host.settings.isZoomSceneExcluded(ZoomScenario.ControlCenter, target)) {
                log(ZoomLaunchLog.debug { "ZOOM_SKIP_CC_SCENE_tg" + target })
                return null
            }
            return ZoomLaunchReason.ControlCenter
        }
        // 应用锁放行：系统在 ActivityStarter 之前就拦掉了用户那次启动，解锁成功后由安全
        // 中心拿被拦截的原意图（MAIN + resultTo）把目标重新拉起。它不属于应用跳转，而是
        // 「用户点进来的那次启动」被守卫接手后继续执行，形态必须跟原入口一致——密码页本身
        // 不改写，此处再开成小窗会让同一流程前后形态不一致（表现为解锁后直接进了小窗）。
        val callingPackage = facts.callingPackage
        if (callingPackage != null && callingPackage in ZoomLaunchRules.GUARD_CALLERS) {
            log(ZoomLaunchLog.debug { "ZOOM_SKIP_GUARD_LAUNCH_cp" + callingPackage + "_tg" + target })
            return null
        }
        return afterGuardReason(facts, host, systemUiPending, target, log)
    }

    /**
     * 与目标相关的门禁：system_server 代发的启动、目标与发起方的禁用浮窗名单。
     *
     * 返回 true 表示不改写，启动交由系统处理。
     */
    private fun targetClosed(
        facts: ZoomLaunchRequest,
        host: ZoomLaunchHost,
        target: String,
        log: (ZoomLaunchLog) -> Unit,
    ): Boolean {
        // 系统/服务代发启动：没有启动入口的应用（如设备互联 com.oplus.linker）靠服务
        // 在后台代为发起，前台往往还是别的应用，只有「目标包」这一维度能判准。
        // 这里只针对「排除列表 / 禁用浮窗」里的目标包回退成全屏（透明 Activity 在小窗里
        // 会露出一块深色面板），其余系统代发不受影响。
        if (facts.callingPackage == ZoomLaunchRules.SYSTEM_SERVER_PACKAGE &&
            facts.action == ZoomLaunchRules.ACTION_MAIN &&
            (host.isZoomExcluded(target) || host.isExcluded(target))
        ) {
            log(ZoomLaunchLog.info { "ZOOM_SKIP_SYSTEM_LAUNCH_EXCLUDED_tg" + target })
            return true
        }
        // 禁用浮窗（目标维度）：命中「禁用浮窗」的应用，不以任何形式的小窗打开。
        if (host.isZoomExcluded(target)) {
            log(ZoomLaunchLog.debug { "ZOOM_SKIP_EXCLUDED_TARGET_$target" })
            return true
        }
        // 禁用浮窗（发起方维度）：禁用浮窗内的应用代发的启动同样全屏。
        // 设备互联这类应用常在后台代发（前台仍是别的应用），只按目标包名拦不住。
        if (host.isZoomExcluded(facts.callingPackage)) {
            log(ZoomLaunchLog.debug { "ZOOM_SKIP_EXCLUDED_CALLER_" + facts.callingPackage })
            return true
        }
        return false
    }

    /**
     * 场景判定中段：跨应用跳转的原路返回、通知点击、不改写的流程页、应用跳转。
     * 前置分支见 [sceneReason]，后续分支见 [fallbackReason]。
     *
     * [systemUiPending] 表示发起方为系统界面且携带 PendingIntent；[target] 为解析出的目标包名。
     */
    private fun afterGuardReason(
        facts: ZoomLaunchRequest,
        host: ZoomLaunchHost,
        systemUiPending: Boolean,
        target: String,
        log: (ZoomLaunchLog) -> Unit,
    ): ZoomLaunchReason? {
        // 目标应用完成操作后重新唤起发起方，特征与主动跳转相同（跨包、携带 resultTo），
        // 但这次启动用于回到原应用，不参与小窗改写。关闭小窗交由系统的返回入口处理。
        if (host.consumeInterAppReturn(facts.callingPackage, target)) {
            log(ZoomLaunchLog.debug { "ZOOM_INTER_APP_RETURN" })
            return null
        }

        // 通知点击：目标非系统组件时按小窗启动。
        if (systemUiPending) {
            if (target !in ZoomLaunchRules.SKIP_TARGETS) {
                if (!ZoomLaunchRules.notificationAllowed(host.settings, target, host)) {
                    log(ZoomLaunchLog.debug { "ZOOM_SKIP_NOTICE_OFF_tg" + target })
                    return null
                }
                return ZoomLaunchReason.Notification
            }
            log(ZoomLaunchLog.debug { "ZOOM_SKIP_NOTIFICATION_SYSTEM_TARGET_$target" })
            return null
        }

        // 文件选择类界面不改写：这类页面依赖完整的列表与预览布局，
        // 在小窗内可用性差，且调用频繁。该判定先于其余分支，避免被结果回传条件命中。
        if (facts.action in ZoomLaunchRules.PICKER_ACTIONS) {
            log(ZoomLaunchLog.debug { "ZOOM_SKIPPED_PICKER" })
            return null
        }

        // SDK 回传页：应用之间的「结果回传 / 登录回调」拉起的是对方包里的 Entry/Auth
        // Activity，Intent 不带 action（例如 QQ → B站 com.tencent.tauth.AuthActivity、
        // QQ → 微信 com.tencent.mm.plugin.base.stub.WXEntryActivity）。这类页面存活极短，
        // 开成小窗会表现为分享结束后再次弹出小窗，按流程界面与分享面板同一口径处理。
        //
        // 判据只能用 action：注入发生在 execute 阶段，此时 component 还没解析出来
        // （日志里 cn=-，要到 executeRequest 才是 AuthActivity），按组件名排除拿不到依据。
        // 无 action 的跨应用启动必然是「跳到对方某个具体页面」，不是用户主动打开另一个应用。
        //
        // 判据必须同时满足「目标是用户上一个所在的应用」：微信/QQ 的分享入口
        // （WXEntryActivity 等）同样为空 action；仅按 action 判断会将主动分享一并误判。
        val callingPackage = facts.callingPackage
        if (callingPackage != null &&
            facts.action.isNullOrEmpty() &&
            target == host.previousForeground() &&
            host.isThirdPartyApplication(callingPackage) &&
            host.isThirdPartyApplication(target)
        ) {
            log(ZoomLaunchLog.debug { "ZOOM_SKIP_SDK_CALLBACK_cp" + callingPackage + "_tg" + target })
            return null
        }

        // 带 resultTo 的跨应用启动（登录、授权、选图、分享回传）默认交给官方处理：
        // 官方自己就会把这类流程放进小窗，模块再补参数或另起一次启动都会打断回传链路。
        // 桌面同样以 startActivityForResult 启动应用，但这批启动已在前置条件里排除。
        //
        // 例外是链接跳转（见 [ZoomLaunchRules.isLinkJump]）：官方对它的小窗能力依赖
        // 「源任务本身是小窗 + 源包在 acrossTaskJump 白名单」，全屏源与普通应用两条都不满足，
        // 放行即等于必然全屏（日志显示目标新起全屏任务、全程没有 AcrossTaskJump 判定）。
        // 因此链接跳转由模块接管，继续走下方「应用跳转」分支注入小窗参数。
        if (facts.hasResultTo && !ZoomLaunchRules.isLinkJump(facts, host.settings, host, target)) {
            log(ZoomLaunchLog.debug { "ZOOM_SKIP_RESULT_TO_SYSTEM_cp" + facts.callingPackage + "_tg" + target })
            return null
        }

        // 跨应用启动：发起方与目标均为第三方应用且不同包（判据见 [ZoomLaunchRules.isInterAppLaunch]）。
        if (ZoomLaunchRules.isInterAppLaunch(facts, host, target)) {
            if (!host.settings.zoomLaunchInterAppEffective) {
                log(ZoomLaunchLog.debug { "ZOOM_SKIP_INTER_APP_OFF_tg" + target })
                return null
            }
            if (host.settings.isZoomSceneExcluded(ZoomScenario.InterApp, target)) {
                log(ZoomLaunchLog.debug { "ZOOM_SKIP_INTER_APP_SCENE_tg" + target })
                return null
            }
            return ZoomLaunchReason.InterApp
        }
        return fallbackReason(facts, host, target, log)
    }

    /**
     * 场景判定末段：系统目标、系统界面发起的启动、控制中心内点击应用图标、无规则出口。
     * 前置分支见 [afterGuardReason]。
     */
    private fun fallbackReason(
        facts: ZoomLaunchRequest,
        host: ZoomLaunchHost,
        target: String,
        log: (ZoomLaunchLog) -> Unit,
    ): ZoomLaunchReason? {
        if (target in ZoomLaunchRules.SKIP_TARGETS) {
            log(ZoomLaunchLog.debug { "ZOOM_SKIP_SYSTEM_TARGET_$target" })
            return null
        }
        // 来自系统界面的启动：控制中心已按专用标记在前面处理完，
        // 这里剩下的就是通知中心 / 通知横幅点击。
        val fromSystemUi = ZoomLaunchRules.isFromSystemUi(facts, host.systemUiUid())
        if (fromSystemUi) {
            // 通知中心 / 通知横幅点击：系统界面未注入时不会写入小窗参数，此处兜底补注入。
            // 已带小窗参数的那次由调用方按 alreadyZoom 原样放行，不会重复写。
            if (facts.hasPendingIntent &&
                ZoomLaunchRules.notificationAllowed(host.settings, target, host) &&
                target !in ZoomLaunchRules.SKIP_TARGETS
            ) {
                return ZoomLaunchReason.Notification
            }
            log(ZoomLaunchLog.debug { "ZOOM_LEFT_SHADE_TO_NATIVE" })
            return null
        }
        // 控制中心内点击应用图标时，ColorOS 转由桌面代理启动，发起 uid 为桌面。
        // 系统在 OplusListManagerImpl 中记录该包来自控制中心，据此判定。
        //
        // 排除通知点击：记录按包名保留，该应用从控制中心启动过一次后，
        // 点它的通知同样会命中，通知中心点击被算成控制中心启动、跟着另一个开关走。
        if (!facts.hasPendingIntent && host.isFromControlCenter(target)) {
            // 与控制中心磁贴共用同一开关：从用户视角二者均为「在控制中心打开应用」。
            if (!host.settings.zoomLaunchControlCenterEffective) {
                log(ZoomLaunchLog.debug { "ZOOM_SKIP_CC_APP_OFF_tg" + target })
                return null
            }
            if (host.settings.isZoomSceneExcluded(ZoomScenario.ControlCenter, target)) {
                log(ZoomLaunchLog.debug { "ZOOM_SKIP_CC_SCENE_tg" + target })
                return null
            }
            return ZoomLaunchReason.ControlCenterLauncher
        }
        // 桌面图标点击不记录跳过原因，避免掩盖真正的异常。
        if (!ZoomLaunchRules.isLauncherIconLaunch(facts, host.launcherUids())) {
            log(
                ZoomLaunchLog.debug {
                    "ZOOM_SKIP_NO_RULE_cp" + facts.callingPackage +
                        "_tg" + target +
                        "_ac" + facts.action.orEmpty() +
                        "_rt" + (if (facts.hasResultTo) 1 else 0) +
                        "_su" + (if (fromSystemUi) 1 else 0)
                },
            )
        }
        return null
    }
}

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
 * 目标应用经中转页的二次启动（应用跳转）、需要系统过渡动画的通知点击与控制中心入口。
 * 分身与主应用按同一套场景与开关判定；分身启动的目标用户、显式组件解析与代发在注入侧完成。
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
        // 分身与主应用走同一套场景判定；这里只记录实际目标用户，代发时按该用户走系统 zoom 入口。
        val currentUserId = host.currentUserId()
        val targetUser = ZoomLaunchRules.zoomLaunchUser(facts, currentUserId)
        if (targetUser != currentUserId) {
            log(ZoomLaunchLog.debug { "ZOOM_CLONE_TARGET_" + stage + "_u" + targetUser })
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
     * 5. 通知中心与通知横幅点击；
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
