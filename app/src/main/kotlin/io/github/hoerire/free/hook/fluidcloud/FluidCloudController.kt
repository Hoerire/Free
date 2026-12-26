package io.github.hoerire.free.hook.fluidcloud

import android.app.Notification
import android.content.Context
import android.graphics.drawable.Icon
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.notification.StatusBarNotification
import io.github.hoerire.free.logic.bubble.BubbleDuplicateWindow
import io.github.hoerire.free.bubble.coordinator.BubbleEnvironmentGate
import io.github.hoerire.free.bubble.coordinator.BubbleIdentity
import io.github.hoerire.free.bubble.coordinator.BubblePayload
import io.github.hoerire.free.bubble.coordinator.BubblePayloadFactory
import io.github.hoerire.free.bubble.coordinator.BubblePipeline
import io.github.hoerire.free.bubble.coordinator.BubbleSettings
import io.github.hoerire.free.bubble.ticker.StatusTickerNotificationReader
import io.github.hoerire.free.bubble.ticker.StatusTickerRepeatGate
import io.github.hoerire.free.bubble.ticker.StatusTickerText
import io.github.hoerire.free.config.CallNotificationGuard
import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.hook.icon.NotificationGlyphRenderer
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.logic.bubble.BubblePostRules
import io.github.hoerire.free.logic.bubble.BubblePostVerdict
import io.github.hoerire.free.logic.fluidcloud.FluidCloudGateRules
import io.github.hoerire.free.logic.fluidcloud.FluidCloudNotificationFacts
import io.github.hoerire.free.logic.fluidcloud.FluidCloudNotificationRules
import io.github.hoerire.free.logic.fluidcloud.FluidCloudPreviewRules
import io.github.hoerire.free.logic.fluidcloud.FluidCloudCapsuleQueueRules
import io.github.hoerire.free.logic.ticker.StatusScrollDwell
import io.github.hoerire.free.logic.ticker.TickerAdmission
import io.github.hoerire.free.logic.ticker.TickerPanelSkipLatch
import io.github.hoerire.free.runtime.ShadePanelState
import io.github.libxposed.api.XposedModule

/**
 * 流体云通知的消费者：滚动通知的另一种显示方式，接在同一条通知管线上。
 *
 * 它把原本在状态栏滚动的那一条通知改用厂商原生胶囊显示，所以**设置与判定全部沿用滚动通知**，
 * 没有任何流体云专属的参数：
 * - 开关：流体云开启时滚动通知停用（归一值见设置层的 `fluidCloudActive` / `statusScrollActive`）；
 * - 准入：与滚动通知同一条路径，逐项相同（[admit]）——[BubblePostRules.decide] 的滚动通道
 *   （来源、通知形态、免打扰）→ [TickerAdmission.screen]（面板展开、滚动通知的过滤名单、与内容卡互斥、空文案）
 *   → 常驻与音乐的重复控制；
 * - 显示：一次只显示 1 条，新消息优先——收到新通知时立即撤下正在显示的那一条并显示新消息，
 *   同一条通知的文字变了立即刷新；通知被打开或移除、面板展开时立即收回；
 * - 时长：**短消息**（文字不超过胶囊的最大宽度）静止显示一个「停留时长」后撤下；
 *   **长消息**（文字超过胶囊的最大宽度）图标固定、文字按「滚动速度」向左滚动一遍，滚完立即撤下，
 *   不在末尾停留、不重复滚动；「滚动轮数」对灵动通知不生效。都不常驻；
 * - 胶囊的最大宽度：原生 capsule_view_max_width，在不超过时钟与电池的前提下可以放宽到居中限幅
 *   （见 FluidCloudCapsuleSizingHook）；文字可用宽度 = 它减去两侧留白、挖孔宽度与图标组；
 * - 排法：本模块的胶囊一律排成居中的连续一行、在摄像头挖孔两侧接着显示。个别页面排不出本模块的排法时
 *   （挖孔位置取不到、分段绘制没有生效等）沿用宿主原生排法继续显示，绝不因此收回或不发布胶囊；
 * - 顶替：灵动通知到达即发布；本模块胶囊激活期间，系统自己的胶囊（音乐、导航、充电等）由
 *   FluidCloudCapsulePreemptHook 在原生胶囊容器里隐藏，本模块胶囊收起后由原生在同一次状态应用里恢复。
 *   出现气泡内容卡时同样让位（与滚动通知一致）：同应用、同用户的内容卡正在展示时不显示胶囊，
 *   一条通知自己的内容卡会展示时也不显示；正在显示的胶囊在内容卡开始展示的那一刻立即撤下，
 *   内容卡结束后不恢复。
 *
 * 通知事件来自 [BubblePipeline]：流体云用独立的实例和自己的钩子 id 前缀接入，
 * 与气泡通知（及与它共用管线的滚动通知）互不相干。全部状态只在主线程读写；
 * 任何异常都回到「发布空列表」，不影响气泡与滚动通知。
 *
 * 任何一条离开（通知移除、停留时间到、文字滚完、面板展开、功能关闭、插件断开、构造失败、被淘汰）都经过 [withdraw]
 * 或 [releaseCapsule]：停止它的文字滚动、把它从布局登记表注销。之后系统若为同一个通知 key 显示自己的胶囊，
 * 不会被当成本模块的。
 *
 * 另外保留流体云自己的安全排除（[FluidCloudNotificationRules]，与设置无关）：ColorOS 原生流体云通道、
 * 来电、媒体、系统来源等通知不由这里的胶囊承接。
 */
internal class FluidCloudController(
    context: Context,
    private val module: XposedModule,
    private val settings: () -> ModuleSettingsSnapshot,
    private val binding: FluidCloudPluginBinding,
    private val previews: FluidCloudPreviewWatch,
) : BubblePipeline.Sink {
    private val handler = Handler(Looper.getMainLooper())
    private val hostContext: Context = context.applicationContext ?: context
    private val payloads = BubblePayloadFactory(context)
    private val reader = StatusTickerNotificationReader(context)
    private val environment = BubbleEnvironmentGate(context)

    /**
     * 一条通过准入的通知：正在展示，或排队等当前这一轮结束。
     *
     * @property key 通知 key，同时是原生模型的键。
     */
    private class Entry(val key: String, var sbn: StatusBarNotification) {
        /** 是否音乐通知：等系统胶囊让位期间，换曲目后的更新排在等待中的那一条后面。 */
        var music: Boolean = false

        /** 开始展示的时刻与每轮时长（elapsedRealtime 毫秒）；排队期间为 0。 */
        var startedAt: Long = 0L
        var roundMillis: Long = 0L

        /** 需要撤下的时刻（elapsedRealtime 毫秒）；排队期间为 0。 */
        var deadline: Long = 0L

        /** 文字是否正在滚动：一旦收到这次请求的 onMeasured(true)，只由同一次请求的 onFinished 收回，任何超时/宽限都不作数。 */
        @Volatile
        var scrolling: Boolean = false

        /** 量宽阶段的截止时刻（elapsedRealtime）：起滚请求已交给跑马灯、还没收到 onMeasured 时有效；滚动开始后为 0。 */
        var measureUntil: Long = 0L

        /** 交给跑马灯的滚动请求代号：每起一次滚动 +1，回调只认当前代号，旧请求的迟到回报不作数。 */
        var scrollRequest: Long = 0L

        /** 当前滚动请求对应的模型：滚动进行中同文案刷新换了模型时，据此决定要不要立即接上滚动。 */
        var scrollModel: Any? = null

        /** 展示期间文字换过（同一条通知的更新带来了新文案）：发布后按新文字重新起滚。 */
        var textChanged: Boolean = false

        @Volatile
        var payload: BubblePayload? = null

        @Volatile
        var icon: Icon? = null

        /** 当前图标是否为模块生成的单色字形（透明底 + 单色字形）；只有它为真时布局钩子才给图标套前景色滤镜。 */
        @Volatile
        var iconMonochromeGlyph: Boolean = false

        /** 图标样式戳：样式变了即使通知没更新也要刷新模型里的图标。 */
        @Volatile
        var iconStamp: String = ""
    }

    /** 已交给原生仓库的模型；同一条通知更新时复用，避免胶囊闪烁。 */
    private class HeldModel(@Volatile var postTime: Long, @Volatile var iconStamp: String, val model: Any)

    /** 一次发布里实际交给原生侧的一条：通知 key 与它的模型。 */
    private class Built(val key: String, val entry: Entry, val model: Any)

    /** 正在展示的那一条：停留时间到、文字滚完、被移除或面板展开时让位。 */
    private var current: Entry? = null

    private val models = HashMap<String, HeldModel>()

    /** 原生监听器里是否还挂着我们的模型：只在挂着时才需要发空列表收回。 */
    private var nativeHoldsModels = false

    /** 原生侧此刻挂着的本模块模型对应的通知 key（最近一次发布成功时的那一份）。 */
    private var heldKeys = HashSet<String>()

    private val refreshRunnable = Runnable { refresh() }

    /** 停留时间到（起滚或撤下都在这里）、量宽等待的周期检查时的回调，见 [onRoundBoundary]；文字滚动开始后不再用它计时。 */
    private val roundRunnable = Runnable { onRoundBoundary() }

    /** 「停留结束后起滚」的待发请求（至多一个）：发布成功后挂起，到「停留时长」结束的那一刻交给跑马灯。 */
    private class PendingScroll(val entry: Entry, val model: Any, val config: BubbleSettings)

    private var pendingScroll: PendingScroll? = null

    /**
     * 等旧胶囊退场后再展示的接续：通知 key [fromKey] 的旧胶囊被收回后，等它的退场动画播完
     * （[onCapsuleGone]）再展示 [entry]。等待有上限（[GONE_WAIT_LIMIT_MS]），回调不来也照常接续。
     * [generation] 与 [pendingGeneration] 对应：等待期间新到达/取消/重新排程后旧接续作废。
     */
    private class PendingShow(
        val entry: Entry,
        val config: BubbleSettings,
        val fromKey: String,
        val generation: Long,
    )

    private var afterGone: PendingShow? = null

    /** 挂起接续的代号：新到达、取消或重新排程都会递增，用来作废已排进消息队列的陈旧接续。 */
    private var pendingGeneration: Long = 0L

    /** 等待退场结束的超时：超过后不再等，执行仍然有效的接续。 */
    private val goneTimeoutRunnable = Runnable {
        val pending = afterGone ?: return@Runnable
        afterGone = null
        executePending(pending, goneKey = null)
    }

    /** 常驻与音乐通知的重复控制，与滚动通知同一规则、同一条路径。 */
    private val repeatGate = StatusTickerRepeatGate()

    /**
     * 重复到达的记录，与气泡协调器的同一个窗口（[BubbleDuplicateWindow]）：
     * 同一个通知 key 在窗口内再次到达时协调器整条忽略，不会出现新的内容卡，灵动通知不必为内容卡让位。
     */
    private val recentKeys = BubbleDuplicateWindow(SystemClock::elapsedRealtime)

    /** 面板展开期间跳过的诊断码记录资格：同一次展开只记一行。 */
    private val panelSkipLatch = TickerPanelSkipLatch()

    /** 面板展开时收回胶囊，与滚动通知一致；回调在主线程同步触发，这里转一拍再处理。 */
    private val panelListener: (Boolean) -> Unit = { expanded ->
        if (expanded) handler.post { if (ShadePanelState.isExpanded) onPanelExpanded() }
    }

    /** 接入与滚动通知同一条通知管线：独立的 [BubblePipeline] 实例，钩子 id 用流体云自己的前缀。 */
    fun install(classLoader: ClassLoader) {
        // 气泡内容卡开始展示时收回同一身份的胶囊；协调器启动在先，这里登记后不会再漏掉之后的内容卡。
        previews.install()
        val count =
            BubblePipeline(module, handler, ::log).install(
                classLoader = classLoader,
                sink = this,
                idPrefix = PIPELINE_ID_PREFIX,
                logPrefix = LOG_PREFIX,
            )
        if (count == 0) ModuleLog.warn("FLUID_CLOUD_PIPELINE_UNAVAILABLE", null)
        // 胶囊退场结束时接续等待中的动作（新消息顶替、内容更新换新文字）。
        FluidCloudCapsuleLayoutHook.onCapsuleGone = ::onCapsuleGone
        ShadePanelState.addListener(panelListener)
    }

    // ---- 通知事件（主线程） ------------------------------------------------------

    override fun onPosted(sbn: StatusBarNotification) {
        val key = sbn.key ?: return
        if (sbn.packageName.isNullOrEmpty()) return
        val snapshot = settings()
        if (!snapshot.fluidCloudActive) return
        val config = BubbleSettings.from(snapshot)
        val entry = admit(sbn, key, snapshot, config)
        if (entry == null) {
            onAdmissionRefused(key, sbn, config, snapshot)
            return
        }
        val showing = current
        if (showing == null) {
            // 没有正在展示的：立即开始展示这一条。
            begin(entry, config)
            requestRefresh()
            return
        }
        when (FluidCloudCapsuleQueueRules.onArrival(showing.key, key, capsuleTextOf(showing) != capsuleTextOf(entry))) {
            FluidCloudCapsuleQueueRules.Action.KEEP -> {
                // 同一条通知的更新，文字没有变：只把内容换成最新的，当前显示不打断。
                showing.sbn = sbn
                showing.payload = entry.payload
                showing.iconStamp = ""
                requestRefresh()
            }
            FluidCloudCapsuleQueueRules.Action.RESTART -> {
                // 同一条通知换了文字：先收回旧胶囊，退场结束后以新文字重新开始一轮。
                log("FLUID_CLOUD_REFRESHED_" + sbn.packageName, null)
                models[showing.key]?.let { FluidCloudCapsuleMarqueeHook.stopScroll(it.model) }
                showing.sbn = sbn
                showing.payload = entry.payload
                showing.iconStamp = ""
                showing.textChanged = true
                endCurrent()
                awaitGone(showing, config, showing.key)
            }
            FluidCloudCapsuleQueueRules.Action.PREEMPT -> {
                // 新消息优先：先收回正在显示的那一条，退场结束后显示这一条。
                log("FLUID_CLOUD_PREEMPTED_" + showing.sbn.packageName, null)
                endCurrent()
                awaitGone(entry, config, showing.key)
            }
            FluidCloudCapsuleQueueRules.Action.SHOW -> Unit
        }
    }

    /** 补扫不是新的到达：胶囊只在通知到达时出现，进程启动后不给通知栏里的旧通知补胶囊。 */
    override fun onRescanned(sbn: StatusBarNotification) = Unit

    override fun onRemoved(sbn: StatusBarNotification, reason: Int) {
        val key = sbn.key ?: return
        // 待显示的条目被移除：作废挂起的退场后接续，旧胶囊退场也不能再把它显示出来。
        if (FluidCloudCapsuleQueueRules.removalCancelsPending(afterGone?.entry?.key, key)) {
            log("FLUID_CLOUD_PENDING_CANCELLED_REMOVED_" + (sbn.packageName ?: "?"), null)
            cancelAwaitGone()
        }
        // 这一条不再由本模块发布：停止文字滚动、注销布局登记表、丢掉模型。
        withdraw(key)
        if (current?.key != key) {
            requestRefresh()
            return
        }
        // 正在展示的就是这一条：立即收回。
        endCurrent()
    }

    // ---- 其它触发 --------------------------------------------------------------

    /** 设置快照变化：灵动通知开关、过滤名单、停留时长与滚动速度从下一次到达起生效。 */
    fun onSettings(next: ModuleSettingsSnapshot) {
        if (!next.fluidCloudActive) {
            // 关闭功能：立刻收回原生侧的胶囊，正在展示的条目一并清空，不等去抖。
            handler.removeCallbacks(refreshRunnable)
            handler.removeCallbacks(roundRunnable)
            leaveAll()
            refresh()
            return
        }
        requestRefresh()
    }

    /**
     * 锁屏状态变化（KeyguardStateControllerImpl.notifyKeyguardState 后置回调）：只触发重算，
     * 是否发空列表由免打扰决定（用户关掉「锁屏或息屏时跳过」则锁屏照常出胶囊）。
     * 解锁时先刷新锁屏缓存再延迟一拍，避免环境闸门 200ms 的缓存把解锁后的第一次重算仍判成锁屏。
     */
    fun onKeyguardChanged(showing: Boolean) {
        if (!showing) environment.isLockedNow()
        requestRefresh(if (showing) 0L else UNLOCK_REFRESH_DELAY_MS)
    }

    /**
     * 息屏、亮屏（ACTION_SCREEN_OFF / ACTION_SCREEN_ON）：立即重算一次。
     *
     * 免打扰的「锁屏或息屏时跳过」把息屏也算进去，但控制器只在通知事件、锁屏回调、设置与插件连接时重算。
     * 没有锁屏密码的机型息屏时可能没有锁屏回调，已经显示的胶囊就撤不下来；这里补上这一次重算：
     * 开启该免打扰时息屏即撤下，亮屏后仍在展示时间内的那一条重新发布。
     */
    fun onScreenChanged() {
        requestRefresh(0L)
    }

    /** 插件已连接：合同就绪，补一次发布（此前通过准入的通知已在展示窗口内）。 */
    fun onPluginConnected() {
        requestRefresh()
    }

    /**
     * 插件断开：原生侧随插件消失，模型与「已发布」记录一并作废。
     *
     * 正在展示的条目的胶囊已不在屏幕上：按「胶囊离开」处理（停止滚动、注销登记表）。
     * 条目本身保留，插件重新连接后由 [onPluginConnected] 补一次发布。
     */
    fun onPluginDisconnected() {
        current?.let { releaseCapsule(it.key) }
        models.clear()
        nativeHoldsModels = false
        heldKeys.clear()
    }

    // ---- 离开：停止滚动、注销登记表 ------------------------------------------------

    /**
     * 胶囊离开屏幕：停止它的文字滚动，并把它从布局登记表注销。
     *
     * 注销立即生效：之后系统若为同一个通知 key 显示自己的胶囊，不会被当成本模块的
     * （只读钩子让它触摸穿透、页面被居中排法接管）。
     */
    private fun releaseCapsule(key: String) {
        models[key]?.let { FluidCloudCapsuleMarqueeHook.stopScroll(it.model) }
        FluidCloudCapsuleLayoutHook.unpublish(key)
    }

    /** 条目离开：胶囊离开屏幕（停止滚动、注销登记表），它的模型也不再保留。 */
    private fun withdraw(key: String) {
        releaseCapsule(key)
        models.remove(key)
    }

    /** 正在展示的条目离开。 */
    private fun leaveAll() {
        pendingScroll = null
        cancelAwaitGone()
        current?.let { withdraw(it.key) }
        current = null
        // 关闭功能时显式停掉全部滚动会话：除了上面这条之外不应再有，这里只是兜底。
        runCatching { FluidCloudCapsuleMarqueeHook.stopAllScrolls() }
            .onFailure { ModuleLog.debug("FLUID_CLOUD_MARQUEE_STOP_FAILED", it) { "stop all" } }
    }

    // ---- 准入：与滚动通知同一条路径 ----------------------------------------------

    /**
     * 一条刚到达（或更新后重新到达）的通知能否进入胶囊，判定顺序与
     * BubbleCoordinator.onPosted → StatusTickerController.onPosted 完全一致。
     *
     * 不接纳时返回 null 并记录原因。
     */
    private fun admit(
        sbn: StatusBarNotification,
        key: String,
        snapshot: ModuleSettingsSnapshot,
        config: BubbleSettings,
    ): Entry? {
        val packageName = sbn.packageName ?: return null
        val notification = sbn.notification ?: return null
        if (BubblePostRules.isIgnoredSource(packageName, hostContext.packageName)) return null
        val entry = Entry(key, sbn)
        // 第一道：与滚动通知同一个接管结论（来源、通知形态、免打扰）。滚动通道按开启计，
        // 问的是「滚动通知如果开着，这条会不会滚动」。
        val isCall = CallNotificationGuard.isCallNotification(notification)
        val verdict =
            BubblePostRules.decide(
                bubbleActive = config.active,
                tickerActive = true,
                callTakeover = config.takeoverFullscreen && isCall,
                eligible =
                    BubblePostRules.isBubbleEligible(
                        isCall = isCall,
                        takeoverFullscreen = config.takeoverFullscreen,
                        isGroupSummary = (notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0,
                        isOngoing = (notification.flags and Notification.FLAG_ONGOING_EVENT) != 0,
                    ),
                takeoverApplies = { CallNotificationGuard.shouldTakeOver(hostContext, packageName) },
                acceptsBubble = { config.accepts(BubbleIdentity(packageName, sbn.userId, sbn.key)) },
                suppressionReason = { environment.suppressionReason(packageName, sbn.userId, config) },
            )
        val handled =
            when (verdict) {
                BubblePostVerdict.Drop -> return null
                is BubblePostVerdict.Suppressed -> {
                    log("FLUID_CLOUD_SKIP_DND_" + verdict.reason + "_" + packageName, null)
                    return null
                }
                is BubblePostVerdict.Handle -> verdict
            }
        // 取不到内容时按「无内容」处理：空胶囊没有意义，也不让一条坏通知中断整次重算。
        val payload = buildPayload(sbn)
        entry.payload = payload
        // 第一道之后：与滚动通知同一判断——这条通知将由气泡内容卡承接时不显示胶囊，
        // 免得胶囊先出现、随即又被内容卡顶掉。
        if (skipForPreviewCard(sbn, config, handled.wantsBubble, isCall, payload)) return null
        // 第二道：滚动通知自己的入场筛查（面板展开、滚动通知的过滤名单、与内容卡互斥、空文案）。
        val accepted =
            TickerAdmission.screen(
                scrollActive = true,
                panelExpanded = { ShadePanelState.isExpanded },
                packageName = { sbn.packageName },
                identity = { BubbleIdentity(it, sbn.userId, sbn.key) },
                excludedKey = { candidate ->
                    candidate.whitelistKey.takeUnless { config.statusScrollAccepts(candidate) }
                },
                previewBlocks = { identity -> previews.blocks(identity) },
                text = { StatusTickerText.compose(payload.title, payload.body) },
            )
        when (accepted) {
            TickerAdmission.Verdict.Inactive -> return null
            TickerAdmission.Verdict.PanelExpanded -> {
                // 面板展开期间到达的通知一律不显示；同一次展开只记录一行诊断码。
                if (panelSkipLatch.claimPanelSkipLog()) log("FLUID_CLOUD_SKIP_PANEL", null)
                return null
            }
            TickerAdmission.Verdict.NoPackage -> return null
            is TickerAdmission.Verdict.Excluded -> {
                log("FLUID_CLOUD_SKIP_EXCLUDED_" + accepted.whitelistKey, null)
                return null
            }
            TickerAdmission.Verdict.PreviewBlocked -> {
                // 同一应用、同一用户的内容卡正在展示：让位给内容卡，与滚动通知一致。
                log("FLUID_CLOUD_SKIP_PREVIEW_CARD_ACTIVE", null)
                return null
            }
            TickerAdmission.Verdict.BlankText -> return null
            is TickerAdmission.Verdict.Accepted -> Unit
        }
        // 第三道：常驻与音乐通知的重复控制。常驻通知同一个 key 只显示一次；音乐通知换曲目后可以再显示一次，
        // 同一曲目的进度刷新不重复显示。
        val music = reader.isMusic(sbn)
        val persistent = reader.isPersistent(sbn)
        if (TickerAdmission.needsRepeatGate(persistent, music)) {
            val mark = TickerAdmission.repeatKey(sbn.key, packageName, sbn.id)
            val contentKey = TickerAdmission.musicContentKey(music, payload.title, payload.body)
            if (!repeatGate.allow(mark, persistent, music, contentKey)) {
                log("FLUID_CLOUD_SKIP_PERSISTENT_REPEAT", null)
                return null
            }
        }
        entry.music = music
        // 第四道：流体云自己的安全排除（原生流体云通道、来电、媒体等）。
        blockedReason(entry, config, snapshot)?.let { code ->
            log("FLUID_CLOUD_" + code + "_" + packageName, null)
            return null
        }
        return entry
    }

    /**
     * 这条通知到达时，气泡内容卡是否会为它展示；会展示时不显示胶囊。
     *
     * 与滚动通知到达时的让位（BubbleCoordinator.onPosted）逐项相同：
     * - 气泡通知会接管这条通知（以气泡呈现），并且气泡协调器已经在运行；
     * - 这次到达不是重复到达：同一个通知 key 在协调器的重复窗口内再次到达时，协调器整条忽略，不会有内容卡；
     * - 内容卡在当前状态下确实会弹出（[FluidCloudPreviewWatch.ownCardWillShow]）。
     *
     * 任一条件不满足时内容卡不会出现，胶囊照常显示，不会出现内容卡与胶囊都不出现的情况。
     */
    private fun skipForPreviewCard(
        sbn: StatusBarNotification,
        config: BubbleSettings,
        bubbleHandles: Boolean,
        isCall: Boolean,
        payload: BubblePayload,
    ): Boolean {
        val skip =
            FluidCloudPreviewRules.skipForOwnCard(
                bubbleHandles = bubbleHandles,
                coordinatorRunning = previews.isRunning(),
            ) {
                !recentKeys.isDuplicate(sbn.key) &&
                    previews.ownCardWillShow(config, isCall, payload.hasContent) { environment.isLocked() }
            }
        if (!skip) return false
        log("FLUID_CLOUD_SKIP_PREVIEW_CARD", null)
        return true
    }

    /**
     * 一条通知没有通过准入时的收尾。
     *
     * 正在展示的就是这一条，而这次更新已经被流体云自己的安全排除拒收
     * （应用把同一条通知更新成了带原生流体云键的通知，或者它变成了来电、媒体、常驻通知，
     * 或者它刚被加入过滤名单）：立即收回，不再拿旧内容继续发布。
     * 变成原生流体云时系统会为同一个 key 准备自己的胶囊，不收回的话原生入口里同一个 key 会有两个模型。
     *
     * 其余的拒绝原因（免打扰、面板展开、重复控制、内容卡等）各有自己的重算时机，不打断当前这一轮。
     */
    private fun onAdmissionRefused(
        key: String,
        sbn: StatusBarNotification,
        config: BubbleSettings,
        snapshot: ModuleSettingsSnapshot,
    ) {
        val packageName = sbn.packageName ?: return
        if (current == null) {
            // 等待旧胶囊退场期间，待显示通知本身被同一条更新改成原生流体云或安全排除：作废挂起接续。
            if (afterGone?.entry?.key == key) {
                val excluded =
                    runCatching { excludedReason(Entry(key, sbn), packageName, config, snapshot) }.getOrNull()
                if (excluded != null) {
                    log("FLUID_CLOUD_PENDING_CANCELLED_EXCLUDED_" + excluded + "_" + packageName, null)
                    cancelAwaitGone()
                }
            }
            return
        }
        if (current?.key != key) return
        val excluded =
            runCatching { excludedReason(Entry(key, sbn), packageName, config, snapshot) }.getOrNull() ?: return
        log("FLUID_CLOUD_ENTRY_WITHDRAWN_" + excluded + "_" + packageName, null)
        endCurrent()
    }

    /**
     * 展示期间的复查：免打扰与流体云的安全排除在每次重算时重新判定
     * （锁屏、进入免打扰场景、改动过滤名单之后，正在显示的胶囊随之撤下）。
     *
     * @return 不该显示时的日志码片段；可以显示时返回 null。
     */
    private fun blockedReason(
        entry: Entry,
        config: BubbleSettings,
        snapshot: ModuleSettingsSnapshot,
    ): String? {
        val sbn = entry.sbn
        val packageName = sbn.packageName ?: return "ENTRY_SKIPPED_NO_PACKAGE"
        val verdict =
            FluidCloudGateRules.decide(fluidCloudActive = true) {
                environment.suppressionReason(packageName, sbn.userId, config)
            }
        if (!FluidCloudGateRules.allows(verdict)) {
            val reason = (verdict as? FluidCloudGateRules.GateVerdict.Suppressed)?.reason ?: "UNKNOWN"
            return "SKIP_DND_" + reason
        }
        if (!payloadOf(entry).hasContent) return "ENTRY_SKIPPED_BLANK"
        val excluded = excludedReason(entry, packageName, config, snapshot) ?: return null
        return if (excluded == FluidCloudNotificationRules.REASON_NATIVE) {
            "ENTRY_NATIVE"
        } else {
            "ENTRY_SKIPPED_" + excluded
        }
    }

    /** 流体云自己的安全排除；过滤名单用的是滚动通知的那一份。可进胶囊时返回 null。 */
    private fun excludedReason(
        entry: Entry,
        packageName: String,
        config: BubbleSettings,
        snapshot: ModuleSettingsSnapshot,
    ): String? {
        val sbn = entry.sbn
        val notification = sbn.notification ?: return "NO_NOTIFICATION"
        val category = notification.category
        val channelId = notification.channelId
        val extras = notification.extras
        val template = runCatching { extras?.getString(EXTRA_TEMPLATE) }.getOrNull()
        val facts =
            FluidCloudNotificationFacts(
                packageName = packageName,
                userId = sbn.userId,
                isOngoing = reader.isPersistent(sbn),
                isGroupSummary = FluidCloudNotificationRules.isGroupSummary(notification.flags),
                isCall =
                    CallNotificationGuard.isCallNotification(notification) ||
                        FluidCloudNotificationRules.isCall(packageName, category, channelId),
                isAlarm = FluidCloudNotificationRules.isAlarm(category),
                isEmergency = FluidCloudNotificationRules.isEmergency(packageName, channelId),
                isFullScreen = notification.fullScreenIntent != null,
                isMedia =
                    reader.isMusic(sbn) || FluidCloudNotificationRules.isMedia(category, template),
                isNativeLiveAlert = FluidCloudNotificationRules.isNativeLiveAlert(extras?.keySet()),
                isFiltered =
                    !config.statusScrollAccepts(BubbleIdentity(packageName, sbn.userId, sbn.key)),
                isSuspended = false,
                hasSmallIcon = notification.smallIcon != null || capsuleIcon(entry, snapshot) != null,
                isSystemSource =
                    FluidCloudNotificationRules.isSystemSource(packageName, category, sbn.userId),
            )
        return FluidCloudNotificationRules.reason(facts)
    }

    // ---- 展示与轮换 ------------------------------------------------------------

    /**
     * 开始展示：先静止显示一个「停留时长」，到点短消息直接撤下、长消息起滚一遍（滚完即收），并请求一次发布。
     *
     * 撤下与起滚共用这个「停留时长」安排：起滚请求在发布成功后挂起，到点才交给跑马灯（见 [startScroll]）；
     * 跑马灯钩子不可用时量宽等不到回报，到量宽截止照常撤下，胶囊不会常驻。长消息起滚后只由
     * [FluidCloudCapsuleMarqueeHook] 这次请求的滚完回调收回，没有任何时长上限。
     *
     * 文字滚动不在这一次发起：胶囊的模型要等去抖后的重算才构造并交给原生侧，模型还不存在。
     */
    private fun begin(entry: Entry, config: BubbleSettings) {
        // 开启新一轮：等待旧胶囊退场的旧接续（如果有）作废，旧回调不能覆盖这一轮。
        cancelAwaitGone()
        val now = SystemClock.elapsedRealtime()
        val dwellMillis = StatusScrollDwell.shortDwellMillis(config.statusTickerDwellSeconds)
        entry.startedAt = now
        entry.roundMillis = dwellMillis
        entry.deadline = now + dwellMillis
        entry.measureUntil = 0L
        entry.scrolling = false
        // 新一轮作废旧滚动请求：上一轮排进消息队列的回调不能再代表这一条。
        entry.scrollRequest += 1L
        entry.scrollModel = null
        entry.textChanged = false
        current = entry
        handler.removeCallbacks(roundRunnable)
        handler.postDelayed(roundRunnable, dwellMillis)
        // 停留定时已安排：记下停留时长，用来核对胶囊显示后定时有没有触发。
        ModuleLog.debug("FLUID_CLOUD_ROUND_ARMED") { "dwell" + dwellMillis }
        // 新一轮展示作废上一轮挂起的起滚请求：它的到点回调不能接管这一条。
        pendingScroll = null
    }

    /**
     * 停留时间到：挂起的起滚请求还在就交给跑马灯（长消息从现在起滚一遍，见 [scrollCallback]），
     * 量宽期间继续等（不在测量途中收掉）；否则撤下（提前排到本轮结束的回调先补排到需要撤下的时刻，见下）。
     *
     * 文字滚动开始后这里不再计时：只等这次请求的 onFinished 收回，量宽截止或任何剩余宽限都不作数。
     */
    private fun onRoundBoundary() {
        // 停留定时触发时记一条：有没有当前条目、是否在滚动、是否在等旧胶囊退场。
        ModuleLog.debug("FLUID_CLOUD_ROUND_FIRED") {
            "current" + (current != null) + " scrolling" + (current?.scrolling ?: false) +
                " pending" + (pendingScroll != null) + " waitGone" + (afterGone != null)
        }
        val showing = current ?: return
        val now = SystemClock.elapsedRealtime()
        // 长消息：停留时长到了才把起滚请求交给跑马灯；量宽回报没回来之前每宽限一拍查一次，
        // 量出要滚就滚完再收（见 [scrollCallback]），量宽到了上限才撤下，胶囊不会常驻。
        pendingScroll?.takeIf { it.entry === showing }?.let { scheduled ->
            pendingScroll = null
            startScrolling(scheduled.entry, scheduled.model, scheduled.config)
            return
        }
        // 已经在滚动：只等这次请求的 onFinished，不再排任何到期撤下的回调。
        if (showing.scrolling) return
        // 起滚请求已交给跑马灯、还没等到量宽回报：继续等，不在测量途中收掉；
        // 一直没回报（文字视图始终没有绑定，跑马灯对这条胶囊等于不可用）就到量宽截止收回。
        val measureUntil = showing.measureUntil
        if (measureUntil > 0L) {
            val remaining = measureUntil - now
            if (remaining <= 0L) {
                endCurrent()
                return
            }
            handler.postDelayed(roundRunnable, minOf(SCROLL_START_GRACE_MS, remaining))
            return
        }
        if (now < showing.deadline) {
            // 提前排到本轮结束的回调：当前这一轮照常显示到需要撤下的时刻。
            handler.postDelayed(roundRunnable, showing.deadline - now)
            return
        }
        endCurrent()
    }

    /**
     * 把一次起滚请求交给跑马灯，并开始量宽等待（量宽截止见 [SCROLL_MEASURE_LIMIT_MS]）。
     *
     * 每次交接递增请求代号：旧请求的迟到回调不再代表这一次。先排量宽检查再调用
     * [FluidCloudCapsuleMarqueeHook.scroll]，跑马灯若同步回报也不会被随后排下的检查覆盖；
     * 滚动开始后（onMeasured(true)）量宽截止与检查都会撤掉。
     */
    private fun startScrolling(entry: Entry, model: Any, config: BubbleSettings) {
        entry.scrolling = false
        entry.measureUntil = SystemClock.elapsedRealtime() + SCROLL_MEASURE_LIMIT_MS
        entry.scrollModel = model
        val request = entry.scrollRequest + 1L
        entry.scrollRequest = request
        handler.removeCallbacks(roundRunnable)
        handler.postDelayed(roundRunnable, SCROLL_START_GRACE_MS)
        FluidCloudCapsuleMarqueeHook.scroll(
            model,
            SCROLL_ROUNDS,
            config.statusScrollSpeed,
            scrollCallback(entry, request),
        )
    }

    /**
     * 胶囊被收回而条目保留（阻断/免打扰等清了原生列表，之后可能重新发布）：停掉模型上可能还在的滚动，
     * 作废在途回调并复位滚动/量宽状态。
     *
     * 不结束当前这一轮：停留还没结束的仍由原停留回调收尾，停留内重新发布会照常等到点起滚；
     * 停留已结束（滚动或量宽中）的，重新发布时 [startScroll] 立即重新起滚，不会再等一个不会来的完成回报。
     */
    private fun resetScrollForHiddenCapsule(entry: Entry) {
        pendingScroll = null
        entry.scrollRequest += 1L
        entry.scrolling = false
        entry.measureUntil = 0L
        entry.scrollModel = null
        models[entry.key]?.let { FluidCloudCapsuleMarqueeHook.stopScroll(it.model) }
        // 滚动/量宽阶段的排程作废；停留还没结束的保留原停留回调，隐藏期间到点照常收尾。
        if (SystemClock.elapsedRealtime() >= entry.deadline) handler.removeCallbacks(roundRunnable)
    }

    /**
     * 开始等旧胶囊退场：收起 [fromKey] 的旧胶囊后，退场结束再展示 [entry]。
     * 胶囊的退场动画由系统播放，正常由 [onCapsuleGone] 在动画播完时结束等待；
     * 页面没有经过布局钩子（例如排布不可用）时不会有回调，到 [GONE_WAIT_LIMIT_MS] 也照常接续。
     */
    private fun awaitGone(entry: Entry, config: BubbleSettings, fromKey: String) {
        cancelAwaitGone()
        val generation = pendingGeneration
        afterGone = PendingShow(entry, config, fromKey, generation)
        handler.postDelayed(goneTimeoutRunnable, GONE_WAIT_LIMIT_MS)
    }

    /** 作废等待中的接续动作：新到达/新展示、功能关闭、面板展开、锁屏门禁等路径上调用。 */
    private fun cancelAwaitGone() {
        afterGone = null
        pendingGeneration += 1L
        handler.removeCallbacks(goneTimeoutRunnable)
    }

    /** 被收回的胶囊退场结束：只接受等待中的旧胶囊 key，执行对应的挂起接续。 */
    private fun onCapsuleGone(key: String) {
        val pending = afterGone ?: return
        if (pending.fromKey != key) {
            // 更早的陈旧页面退场：不接续，保留当前挂起的等待（仍由匹配回调或超时收尾）。
            ModuleLog.debug { "FLUID_CLOUD_GONE_STALE_" + key }
            return
        }
        afterGone = null
        handler.removeCallbacks(goneTimeoutRunnable)
        ModuleLog.debug { "FLUID_CLOUD_GONE_" + key }
        executePending(pending, goneKey = key)
    }

    /**
     * 执行退场后的挂起接续：在下一拍执行（[onCapsuleGone] 可能在绘制过程中触发），
     * 执行前再用纯规则 [FluidCloudCapsuleQueueRules.shouldRunPending] 核对代号、当前展示条目、
     * 旧胶囊 key 与当前门禁，避免覆盖等待期间已经开始展示的新通知或绕过锁屏/面板/内容卡限制。
     */
    private fun executePending(pending: PendingShow, goneKey: String?) {
        handler.removeCallbacks(goneTimeoutRunnable)
        handler.post {
            val snapshot = settings()
            val config = pending.config
            val gateBlocked =
                !snapshot.fluidCloudActive ||
                    ShadePanelState.isExpanded ||
                    blockedByCard(pending.entry) ||
                    blockedReason(pending.entry, config, snapshot) != null
            val run =
                FluidCloudCapsuleQueueRules.shouldRunPending(
                    expectedGeneration = pending.generation,
                    liveGeneration = pendingGeneration,
                    currentKey = current?.key,
                    pendingFromKey = pending.fromKey,
                    goneKey = goneKey,
                    gateBlocked = gateBlocked,
                )
            if (!run) {
                if (pending.generation == pendingGeneration && current == null) {
                    // 这一条待显示通知仍是最新挂起项但被当前门禁拒绝：正式取消，避免旧的超时/回调残留。
                    log("FLUID_CLOUD_PENDING_CANCELLED_GATE", null)
                    cancelAwaitGone()
                }
                return@post
            }
            begin(pending.entry, config)
            requestRefresh(0L)
        }
    }

    /** 当前这一轮到此为止：收回当前胶囊。等待中的接续动作一并作废（顶替的分支会在收回之后重新登记）。 */
    private fun endCurrent() {
        // 收回胶囊时记一条：调用来源由调用处的日志体现，这里记录收回前的状态。
        ModuleLog.debug("FLUID_CLOUD_END_CURRENT") {
            "current" + (current != null) + " waitGone" + (afterGone != null) +
                " stack" + Throwable().stackTrace.drop(1).take(3).joinToString("<") {
                    it.methodName + ":" + it.lineNumber
                }
        }
        pendingScroll = null
        cancelAwaitGone()
        handler.removeCallbacks(roundRunnable)
        current?.let { showing -> withdraw(showing.key) }
        current = null
        requestRefresh(0L)
    }

    /**
     * 正在展示的那一条构造失败（通知副本或模型构造不出来）：结束它。
     *
     * 与 [endCurrent] 相同，只是它已经经过 [withdraw]，这里不重复清理；滚动状态一并复位。
     */
    private fun endCurrentForBuildFailure() {
        val failed = current ?: return
        handler.removeCallbacks(roundRunnable)
        failed.scrolling = false
        current = null
    }

    /** 面板展开：与滚动通知一致，当前这一轮彻底结束，收起后不恢复。 */
    private fun onPanelExpanded() {
        if (current == null) {
            // 等待旧胶囊退场期间面板展开：挂起的接续作废，收起面板后不恢复。
            if (afterGone != null) {
                log("FLUID_CLOUD_PENDING_CANCELLED_PANEL", null)
                cancelAwaitGone()
            }
            return
        }
        endCurrent()
    }

    // ---- 气泡内容卡让位 ----------------------------------------------------------

    /**
     * 气泡内容卡开始展示：正在显示同一身份（同应用、同用户）的胶囊立即撤下，与滚动通知的让位一致。
     * 内容卡结束后不恢复，旧文案不重新出现。
     * 在主线程回调。
     */
    fun onPreviewBegan(identity: BubbleIdentity) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            handler.post { onPreviewBegan(identity) }
            return
        }
        // 判断一律用回调带来的那个身份：转一拍再处理时，内容卡可能已经换成了另一张。
        val sameApp: (Entry) -> Boolean = { entry ->
            val own = identityOf(entry)
            FluidCloudPreviewRules.sameApp(
                packageName = identity.packageName,
                userId = identity.userId,
                candidatePackageName = own.packageName,
                candidateUserId = own.userId,
            )
        }
        val showing = current
        if (showing == null) {
            // 等待旧胶囊退场期间内容卡开始展示：待显示条目属于同一身份时作废挂起接续。
            val pending = afterGone
            if (pending != null && sameApp(pending.entry)) {
                log("FLUID_CLOUD_PENDING_CANCELLED_PREVIEW_CARD", null)
                cancelAwaitGone()
            }
            return
        }
        if (!sameApp(showing)) return
        withdrawForPreviewCard(showing)
    }

    /** 这一条是否与此刻正在展示的内容卡属于同一应用、同一用户（重算时的兜底判断）。 */
    private fun blockedByCard(entry: Entry): Boolean = previews.blocks(identityOf(entry))

    private fun identityOf(entry: Entry): BubbleIdentity =
        BubbleIdentity(entry.sbn.packageName.orEmpty(), entry.sbn.userId, entry.sbn.key)

    /** 同应用、同用户的内容卡正在展示：这一条胶囊立即撤下。 */
    private fun withdrawForPreviewCard(entry: Entry) {
        log("FLUID_CLOUD_WITHDRAW_PREVIEW_CARD_" + entry.sbn.packageName, null)
        endCurrent()
    }

    // ---- 重算与发布 ---------------------------------------------------------------

    private fun requestRefresh(delayMs: Long = REFRESH_DEBOUNCE_MS) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            handler.post { requestRefresh(delayMs) }
            return
        }
        handler.removeCallbacks(refreshRunnable)
        handler.postDelayed(refreshRunnable, delayMs)
    }

    private fun refresh() {
        runCatching { refreshLocked() }.onFailure {
            ModuleLog.warn("FLUID_CLOUD_PUBLISH_FAILED", it)
            publishOrClear(emptyList(), settings())
        }
    }

    /**
     * 诊断状态快照：诊断模式开启时输出一次，列出开关、插件合同状态、已建模型数、
     * 当前是否有展示中的胶囊与面板状态，避免「开启前的 WAIT_PLUGIN 已轮转掉」造成空白。
     */
    internal fun logStateSnapshot() {
        val snapshot = settings()
        runCatching { binding.logReadySummary() }
        ModuleLog.debug {
            "FLUID_CLOUD_STATE_fc" + snapshot.fluidCloudActive +
                "_plugin_" + binding.stateSummary() +
                "_models" + models.size +
                "_current" + (if (current != null) 1 else 0) +
                "_panel" + ShadePanelState.isExpanded
        }
    }

    private fun refreshLocked() {
        val snapshot = settings()
        if (!snapshot.fluidCloudActive) {
            publishOrClear(emptyList(), snapshot)
            ModuleLog.info("FLUID_CLOUD_DISABLED")
            return
        }
        if (!binding.isReady) {
            // 带插件状态摘要：区分「插件没连」「合同不匹配」「连接过又断开」。
            ModuleLog.debug { "FLUID_CLOUD_WAIT_PLUGIN_" + binding.stateSummary() }
            return
        }
        val showing = current
        if (showing == null) {
            // 等待旧胶囊退场期间被锁屏/免打扰/面板/内容卡等门禁拒绝：作废挂起接续，不能等旧胶囊退场后再弹出。
            afterGone?.let { pending ->
                val blocked =
                    when {
                        ShadePanelState.isExpanded -> "PANEL"
                        blockedByCard(pending.entry) -> "PREVIEW_CARD"
                        else -> blockedReason(pending.entry, pending.config, snapshot)
                    }
                if (blocked != null) {
                    log("FLUID_CLOUD_PENDING_CANCELLED_" + blocked, null)
                    cancelAwaitGone()
                }
            }
            publishOrClear(emptyList(), snapshot)
            return
        }
        // 兜底：内容卡开始展示时的通知已经让同一身份的胶囊撤下；万一有遗漏，重算时再撤一次。
        if (blockedByCard(showing)) {
            withdrawForPreviewCard(showing)
            return
        }
        val blocked = blockedReason(showing, BubbleSettings.from(snapshot), snapshot)
        if (blocked != null) {
            log("FLUID_CLOUD_" + blocked + "_" + showing.sbn.packageName, null)
            publishOrClear(emptyList(), snapshot)
            return
        }
        publishOrClear(listOf(showing), snapshot)
    }

    /** 为候选列表构造／更新原生模型；构造失败的条目跳过（按离开处理），不影响其余。 */
    private fun buildModels(entries: List<Entry>, snapshot: ModuleSettingsSnapshot): List<Built> {
        val result = ArrayList<Built>(entries.size)
        val keep = HashSet<String>(entries.size)
        for (entry in entries) {
            val icon = capsuleIcon(entry, snapshot)
            val sbn =
                FluidCloudNotificationClone.withCapsuleIcon(
                    entry.sbn,
                    icon,
                    monochromeIcon = entry.iconMonochromeGlyph,
                )
            if (sbn == null) {
                // 构造不出通知副本：这一条按离开处理（停掉它上一次的滚动、丢掉旧模型）。
                withdraw(entry.key)
                // 离开的正是正在展示的那一条：结束它并接续排队项，否则它会一直占着「正在展示」。
                if (current?.key == entry.key) endCurrentForBuildFailure()
                log("FLUID_CLOUD_ENTRY_SKIPPED_CLONE_" + entry.sbn.packageName, null)
                continue
            }
            val held = models[entry.key]
            val stamp = entry.iconStamp
            val model =
                if (held == null) {
                    createModel(entry.key, entry, stamp, sbn)
                } else if (held.postTime == entry.sbn.postTime && held.iconStamp == stamp) {
                    // 同一条通知没有变化：直接复用，胶囊不闪。
                    held.model
                } else if (binding.updateModel(held.model, sbn)) {
                    held.postTime = entry.sbn.postTime
                    held.iconStamp = stamp
                    held.model
                } else {
                    createModel(entry.key, entry, stamp, sbn)
                }
            if (model == null) {
                withdraw(entry.key)
                if (current?.key == entry.key) endCurrentForBuildFailure()
                log("FLUID_CLOUD_ENTRY_SKIPPED_MODEL_" + entry.sbn.packageName, null)
                continue
            }
            keep += entry.key
            result += Built(entry.key, entry, model)
        }
        // 不再发布的模型（通知已移除或已让位）不再保留：淘汰的条目同样按「胶囊离开」处理。
        val evicted = models.keys.filterNot { it in keep }
        evicted.forEach(::releaseCapsule)
        models.keys.retainAll(keep)
        return result
    }

    /** 构造新模型并登记；失败返回 null 并清掉旧记录。 */
    private fun createModel(key: String, entry: Entry, stamp: String, sbn: StatusBarNotification): Any? =
        binding.createModel(sbn)?.also { created ->
            // 同一条通知换了一个模型对象：旧模型上的滚动请求一并停掉，
            // 它的结束回调不能再代表当前这一条。
            models[key]?.let { FluidCloudCapsuleMarqueeHook.stopScroll(it.model) }
            models[key] = HeldModel(entry.sbn.postTime, stamp, created)
            // 登记为模块自己的胶囊由 FluidCloudPluginBinding.createModel 完成，这里不重复登记。
            log("FLUID_CLOUD_ENTRY_CONVERTED_" + entry.sbn.packageName, null)
        }

    /**
     * 整份发布：先为候选构造／更新模型，再交给原生监听器；发布成功后为正在展示的那一条挂起
     * 「停留后起滚」的滚动请求（[startScroll]）。空列表只在原生侧还挂着模型时发一次；
     * 空列表撤回成功而条目仍保留时，一并停掉滚动并复位滚动/量宽状态（[resetScrollForHiddenCapsule]）。
     *
     * 顶替：本模块的模型交给原生入口后，系统自己的胶囊由 FluidCloudCapsulePreemptHook 隐藏；
     * 本模块的胶囊收起（发出空列表）后由原生在同一次状态应用里恢复系统胶囊。
     */
    private fun publishOrClear(entries: List<Entry>, snapshot: ModuleSettingsSnapshot) {
        if (entries.isEmpty()) {
            if (!nativeHoldsModels) return
            // 收回失败时保持「原生侧还挂着模型」：下一次重算再发一次空列表。
            if (binding.publish(emptyList())) {
                nativeHoldsModels = false
                heldKeys.clear()
                // 阻断/免打扰等分支收回胶囊但保留条目（之后可能重新发布）：停掉滚动并复位滚动/量宽状态，
                // 否则隐藏的胶囊被跑马灯静默中止后，重新发布会因 scrolling 仍为 true 一直等不到完成回报。
                current?.let(::resetScrollForHiddenCapsule)
            }
            return
        }
        val built = buildModels(entries, snapshot)
        if (built.isEmpty()) {
            // 全部构造失败：按空列表处理，收回上一轮的胶囊。
            publishOrClear(emptyList(), snapshot)
            return
        }
        if (binding.publish(built.map { it.model })) {
            nativeHoldsModels = true
            heldKeys = built.map { it.key }.toHashSet()
            log("FLUID_CLOUD_PUBLISH_" + built.size, null)
            // 模型此刻才真正交到原生侧：把「停留后起滚」的请求挂起，到「停留时长」结束交给跑马灯。
            startScroll(built)
        } else {
            // 发布失败：插件合同里在可能改动过原生列表的情况下已经做了补偿移除，
            // 但原生侧是否还留着模型并不确定，按「还留着」处理——之后的空列表照常发出
            // （多撤一次没有副作用），下一次重算照常重新发布。
            nativeHoldsModels = true
        }
    }

    /**
     * 发布成功后，为正在展示的那一条安排文字滚动（[FluidCloudCapsuleMarqueeHook]）。
     *
     * 滚动请求此刻挂起，到「停留时长」结束才交给跑马灯（[onRoundBoundary]）：长消息先静止显示满停留时长，
     * 再从右向左滚一遍，滚完即收；跑马灯实测后决定滚不滚，不滚的照常按「停留时长」撤下。
     *
     * - 文字没有变、并且这个模型已经有进行中的滚动请求：不重复安排。同一条通知的每一次刷新都会重新发布，
     *   重复请求会把正在滚动的文字拨回开头；
     * - 正在滚动时同文案刷新换了模型（旧模型上的滚动已由 createModel 停掉）：立刻在新模型上接上滚动，
     *   不重新计停留，也不留到下一次「停留时长」才处理；
     * - 停留时长已经过去（阻断收回后重新发布、滚动被取消后重发等）：发布成功后立即起滚，不再挂起等待；
     * - 其余情况（第一次发布、上一次请求已经结束，或展示期间文字换了）：（重新）挂起，按新文字起滚。
     */
    private fun startScroll(built: List<Built>) {
        val showing = current ?: return
        val model = built.firstOrNull { it.entry === showing }?.model ?: return
        if (showing.scrolling) {
            // 同一个模型（请求仍在跑，或完成回报已排进消息队列）：不动这次滚动，等 onFinished 收回。
            if (model === showing.scrollModel) return
            showing.textChanged = false
            startScrolling(showing, model, BubbleSettings.from(settings()))
            return
        }
        if (!showing.textChanged && FluidCloudCapsuleMarqueeHook.isScrolling(model)) return
        showing.textChanged = false
        val config = BubbleSettings.from(settings())
        if (SystemClock.elapsedRealtime() >= showing.deadline) {
            // 停留已满（例如胶囊被阻断收回后重新发布）：不必再等停留回调，发布成功后立即起滚。
            startScrolling(showing, model, config)
            return
        }
        // 挂起携带发布那一刻的设置快照：设置变化按约定从下一次到达起生效。
        pendingScroll = PendingScroll(showing, model, config)
    }

    /**
     * 一次起滚请求的回调，绑定请求代号 [request]：只有当前展示条目的当前请求的回报才算数。
     *
     * 量出要滚就只等这次请求的 onFinished，期间不排任何时长上限；量不出就立即收回（短消息停留后收起）。
     * onFinished 只在已经量出要滚之后认，且只认「全部内容滚完」的完成回报，不认旧请求或量宽阶段的回报。
     */
    private fun scrollCallback(entry: Entry, request: Long): FluidCloudCapsuleMarqueeHook.Companion.ScrollCallback =
        object : FluidCloudCapsuleMarqueeHook.Companion.ScrollCallback {
            override fun onMeasured(scrolls: Boolean) {
                if (current !== entry || entry.scrollRequest != request) return
                if (!scrolls) {
                    // 文字不超过可用宽度：不用滚，立即收起（此刻「停留时长」已经到点）。
                    endCurrent()
                    return
                }
                // 长消息起滚：此后只等这次请求的 onFinished，量宽截止与周期检查都撤掉，不按时长撤下。
                entry.scrolling = true
                entry.measureUntil = 0L
                handler.removeCallbacks(roundRunnable)
            }

            override fun onFinished() {
                // 长消息全部内容滚完，收回胶囊；旧请求、未起滚的回报与已不在展示的条目一律不认。
                handler.post {
                    if (current !== entry || entry.scrollRequest != request) return@post
                    if (!entry.scrolling) return@post
                    log("FLUID_CLOUD_SCROLL_FINISHED", null)
                    endCurrent()
                }
            }
        }

    /** 这一条在胶囊里显示的一行文案（与准入时整理的相同），用来判断同一条通知的更新有没有换文案。 */
    private fun capsuleTextOf(entry: Entry): String? =
        entry.payload?.let { StatusTickerText.compose(it.title, it.body) }

    private fun buildPayload(sbn: StatusBarNotification): BubblePayload =
        // 取不到内容时按「无内容」处理：空胶囊没有意义，也不让一条坏通知中断整次重算。
        runCatching { payloads.build(sbn) }.getOrNull() ?: BubblePayload(null, null, "", "", "")

    private fun payloadOf(entry: Entry): BubblePayload {
        entry.payload?.let { return it }
        val built = buildPayload(entry.sbn)
        entry.payload = built
        return built
    }

    /**
     * 胶囊左侧图标：图标样式与滚动通知同一个设置，按样式缓存。
     *
     * 同时记下图标是否是模块生成的单色字形（[Entry.iconMonochromeGlyph]）：只有单色字形才允许布局钩子
     * 套状态栏前景色滤镜；跟随系统的原色图标保留原色，避免被 SRC_IN 压成实心圆点。
     */
    private fun capsuleIcon(entry: Entry, snapshot: ModuleSettingsSnapshot): Icon? {
        val stamp = snapshot.notificationIconStyleEffective.name
        if (entry.iconStamp == stamp) return entry.icon
        val rendered = runCatching {
            NotificationGlyphRenderer.renderForCapsule(hostContext, entry.sbn, snapshot)
        }.getOrNull()
        entry.icon = rendered?.icon
        entry.iconMonochromeGlyph = rendered?.monochromeGlyph == true
        entry.iconStamp = stamp
        return entry.icon
    }

    /** 逐事件诊断码走 DEBUG（诊断模式可见、不去重）；带异常的走 WARN。 */
    private fun log(code: String, throwable: Throwable?) {
        if (throwable != null) {
            ModuleLog.warn(code, throwable)
        } else {
            ModuleLog.debug { code }
        }
    }

    private companion object {
        /** 事件去抖：进度类通知每秒刷新，合并到一拍内整份重算。 */
        const val REFRESH_DEBOUNCE_MS = 60L

        /** 解锁后的重算延迟：越过环境闸门 200ms 的锁屏缓存。 */
        const val UNLOCK_REFRESH_DELAY_MS = 260L

        /** 长消息滚动的轮数：只滚一遍，滚完即收（「滚动轮数」设置对灵动通知不生效）。 */
        const val SCROLL_ROUNDS = 1

        /** 起滚请求交给跑马灯后等待量宽回报的间隔（毫秒）：回报没到就再等一拍，直到量宽截止（见 [SCROLL_MEASURE_LIMIT_MS]）。 */
        const val SCROLL_START_GRACE_MS = 300L

        /** 量宽回报的截止（毫秒，自起滚交给跑马灯起算）：跑马灯量宽每会话最多等 90 帧（60Hz 约 1.5 秒），
         *  加上绑定与重新绑定的余量；过了这个时刻还没有回报，按跑马灯对这条胶囊不可用撤下，胶囊不常驻。
         *  只约束量宽阶段：一旦量出要滚（onMeasured(true)），只由这次请求的滚完回报收回，不再有截止。 */
        const val SCROLL_MEASURE_LIMIT_MS = 3_000L

        /** 等旧胶囊退场的上限（毫秒）：系统退场动画 300ms，留出余量；超过后不再等，直接显示新通知。 */
        const val GONE_WAIT_LIMIT_MS = 500L

        /** 通知模板 extras 键（android.template）。 */
        const val EXTRA_TEMPLATE = "android.template"

        /** 流体云这条管线的钩子 id 前缀：与气泡通知的 `free.bubble.*` 分开，两者互不顶替。 */
        const val PIPELINE_ID_PREFIX = "free.systemui.fluid_cloud.pipeline"

        /** 流体云这条管线的日志码前缀。 */
        const val LOG_PREFIX = "FLUID_CLOUD"
    }
}
