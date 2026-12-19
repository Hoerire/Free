package io.github.hoerire.free.bubble

import android.app.Notification
import android.content.Context
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.service.notification.StatusBarNotification
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import io.github.hoerire.free.config.StatusTickerIconMode
import io.github.hoerire.free.runtime.ShadePanelState
import io.github.hoerire.free.platform.coloros.ColorOsPlatform
import io.github.hoerire.free.platform.coloros.ColorOsSupportPolicy
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.hoerire.free.config.KnownPackages

/**
 * 滚动通知：在状态栏时钟位置滚动显示最新通知的「应用·标题 正文」。
 *
 * 与气泡共用同一条通知管线，但**不共用白名单**：滚动通知默认对全部应用生效，
 * 这样即使某个应用没开气泡，也能只看状态栏摘要。不显示图标：文字本身以应用名开头。
 *
 * 显示由 [StatusScrollOverlay] 及其协作类完成，这里只负责：
 * 找到状态栏容器、装钩子、把通知内容整理成一行、结束后轮下一条。
 */
internal class StatusTickerController(
    private val context: Context,
    private val module: XposedModule,
    private val settings: () -> BubbleSettings,
    private val logger: (code: String, throwable: Throwable?) -> Unit,
) {
    private val handler = Handler(Looper.getMainLooper())
    private var overlay: StatusScrollOverlay? = null
    private var root: ViewGroup? = null
    private var tickingIdentity: BubbleIdentity? = null
    private val tickingKey: String? get() = tickingIdentity?.notificationKey
    private val roundGuard = TickerRoundGuard()
    private val previewGate = PreviewTickerGate()
    private var pending: PendingTicker? = null

    /** 上一次生效的图标样式：设置变更时据此判断是否需要即时刷新滚动通知图标。 */
    private var lastIconMode: StatusTickerIconMode? = null

    /** 面板展开期间新通知一律不滚；同一轮只记一行日志，避免逐条输出。 */
    private var panelSkipLogged = false

    /** 旧配置为单色图标但系统不满足 ColorOS 17 时，只记一次跳过诊断码。 */
    private val monoIconSkipLogged = java.util.concurrent.atomic.AtomicBoolean(false)

    private val panelListener: (Boolean) -> Unit = { expanded -> onPanelExpansion(expanded) }

    /**
     * 常驻/音乐通知的重复控制：常驻非音乐同 key 只滚一次；音乐通知按曲目
     * 内容指纹允许切歌时再滚一次，同曲进度刷新不重复滚动。
     */
    private val repeatGate = StatusTickerRepeatGate()

    /**
     * 常驻通知：ONGOING、NO_CLEAR（ColorOS 的"不可清除"）、前台服务三种都算。
     * 只识别 FLAG_ONGOING 会遗漏大量前台服务通知——它们同样每秒刷新。
     */
    private fun isPersistent(sbn: StatusBarNotification): Boolean {
        if (sbn.isOngoing) return true
        val flags = sbn.notification?.flags ?: 0
        return (flags and (FLAG_NO_CLEAR or FLAG_FOREGROUND_SERVICE)) != 0
    }

    /**
     * 音乐播放器通知识别（系统语义优先，包名兜底）。
     *
     * SystemUI 里能拿到的 Notification 字段：category=transport、extras 的
     * MediaStyle 模板与 mediaSession token。识别不出时返回 false，不影响普通通知。
     */
    private fun isMusic(sbn: StatusBarNotification): Boolean {
        val notification = sbn.notification ?: return false
        val extras = runCatching { notification.extras }.getOrNull()
        val template = runCatching { extras?.getString("android.template") }.getOrNull()
        val hasMediaSession =
            runCatching { extras?.containsKey("android.mediaSession") == true }.getOrDefault(false)
        val category = runCatching { notification.category }.getOrNull()
        return MusicNotificationPolicy.isMusic(
            packageName = sbn.packageName,
            category = category,
            template = template,
            hasMediaSession = hasMediaSession,
        )
    }

    /** 音乐切歌指纹：标题 + 正文（不含进度/播放状态，避免同曲刷新触发滚动）。 */
    private fun musicContentKey(payload: BubblePayload): String =
        payload.title.trim() + "\u0000" + payload.body.trim()
    private var scannerAttempts = 0
    private val scanAction = Runnable { scanRoots() }

    fun install(classLoader: ClassLoader) {
        // 面板一展开即停止：既避免与面板动画争用帧，也避免收起后先前的滚动通知覆盖时钟。
        ShadePanelState.addListener(panelListener)
        runCatching { installFragmentHooks(classLoader) }
            .onFailure { logger("STATUS_TICKER_FRAGMENT_HOOK_FAILED", it) }
        runCatching { installViewHooks(classLoader) }
            .onFailure { logger("STATUS_TICKER_VIEW_HOOK_FAILED", it) }
        runCatching { installWindowHooks(classLoader) }
            .onFailure { logger("STATUS_TICKER_WINDOW_HOOK_FAILED", it) }
        runCatching { installClickHook(classLoader) }
            .onFailure { logger("STATUS_TICKER_CLICK_HOOK_FAILED", it) }
        if (settings().statusScrollActive) ensureScanner()
    }

    private fun ensureScanner() {
        if (root != null) return
        scannerAttempts = 0
        handler.removeCallbacks(scanAction)
        handler.post(scanAction)
    }

    fun onPosted(sbn: StatusBarNotification, payload: BubblePayload) {
        val config = settings()
        if (!config.statusScrollActive) return
        // 面板展开时不滚：通知就在用户眼前，收起后也不应依据旧状态再发起滚动。
        if (ShadePanelState.isExpanded) {
            if (!panelSkipLogged) {
                panelSkipLogged = true
                logger("STATUS_TICKER_SKIP_PANEL", null)
            }
            return
        }
        val packageName = sbn.packageName ?: return
        // 过滤列表：表内应用的通知不进入滚动。判定置于拼装文案之前，被过滤的通知无需拼装文字。
        val identity = BubbleIdentity(packageName, sbn.userId, sbn.key)
        if (!config.statusScrollAccepts(identity)) {
            logger("STATUS_TICKER_SKIP_EXCLUDED_" + identity.whitelistKey, null)
            return
        }
        if (previewGate.blocks(identity)) return
        val text = buildText(payload)
        if (text.isBlank()) return
        val music = isMusic(sbn)
        val persistent = isPersistent(sbn)
        // 常驻/不可清除的通知（加速器、下载等）会每秒刷新进度，滚完一轮又一轮；
        // 同一条常驻通知只滚一次。音乐播放器例外：切歌时同一条通知 key 更新标题/
        // 正文，按曲目内容指纹允许再滚一次，同曲的进度/状态刷新仍跳过。
        if (persistent || music) {
            val mark = sbn.key ?: (packageName + "#" + sbn.id)
            val contentKey = if (music) musicContentKey(payload) else ""
            if (!repeatGate.allow(mark, persistent, music, contentKey)) {
                logger("STATUS_TICKER_SKIP_PERSISTENT_REPEAT", null)
                return
            }
        }
        // 与状态栏通知图标同源：优先用 SBN 自带的 smallIcon，取不到才退回 payload.icon。
        val icon = notificationSmallIcon(sbn) ?: payload.icon
        val iconMode = effectiveIconMode(config)
        // 同一条通知的更新不打断；正在滚另一条时排队，让当前这一轮先走完。
        // 音乐切歌是同一 key 的新曲目，也需要排队替换当前一轮。
        if (overlay?.isShowing() == true) {
            val sameKey = sbn.key != null && sbn.key == tickingKey
            if (sameKey && !music) return
            pending =
                PendingTicker(
                    identity,
                    text,
                    icon,
                    config.statusScrollRounds,
                    config.statusScrollSpeed,
                    iconMode,
                    config.statusTickerDwellSeconds,
                    sbn,
                )
            runCatching { overlay?.finishCurrentRoundSoon() }
            return
        }
        val target = root
        if (target == null) {
            pending =
                PendingTicker(
                    identity,
                    text,
                    icon,
                    config.statusScrollRounds,
                    config.statusScrollSpeed,
                    iconMode,
                    config.statusTickerDwellSeconds,
                    sbn,
                )
            ensureScanner()
            return
        }
        show(
            target,
            identity,
            text,
            icon,
            config.statusScrollRounds,
            config.statusScrollSpeed,
            iconMode,
            config.statusTickerDwellSeconds,
            sbn,
        )
    }

    /**
     * 滚动通知的图标样式：单色图标只在 ColorOS 17+ 生效，15/16 即使旧配置为单色也按
     * 「跟随系统」绘制原始通知图标，不触碰单色取图/手绘/游戏资源查找。
     */
    private fun effectiveIconMode(config: BubbleSettings): StatusTickerIconMode {
        val effective =
            ColorOsSupportPolicy.effectiveTickerIconMode(
                config.notificationIconStyle,
                ColorOsPlatform.support,
            )
        if (effective != config.notificationIconStyle &&
            monoIconSkipLogged.compareAndSet(false, true)
        ) {
            logger("STATUS_TICKER_ICON_MONO_SKIPPED_UNSUPPORTED_ROM", null)
        }
        return effective
    }

    /** 设置关闭/模块关闭时立刻收回，正显示的那条也一起停。 */
    fun applySettings(config: BubbleSettings) {
        val iconMode = effectiveIconMode(config)
        val iconModeChanged = lastIconMode != iconMode
        lastIconMode = iconMode
        if (!config.statusScrollActive) {
            handler.removeCallbacks(scanAction)
            removeAll()
            return
        }
        if (iconModeChanged) {
            // 图标样式切换要实时生效：排队项换模式，当前滚动通知立即按新样式重出图标。
            pending = pending?.copy(iconMode = iconMode)
            runCatching { overlay?.updateIconMode(iconMode) }
        }
        if (root == null) {
            ensureScanner()
        }
    }

    fun removeAll() {
        tickingIdentity = null
        pending = null
        dismissNow()
    }

    /**
     * 用户已经看过/打开了这条通知：立刻停掉对应的滚动通知。
     *
     * 只匹配同一个 key；如果当前滚的是别的通知，则不受影响。key 为 null 时不做任何清理
     *（调用方取不到 key 时允许其自然结束，避免误停其它通知的滚动）。
     * 排队项同样只清同 key：异 key 的排队通知在当前轮停止后接续滚动，不被一并丢弃。
     */
    fun stopFor(key: String?) {
        if (key == null) return
        if (key == tickingKey) {
            tickingIdentity = null
            val next = pending?.takeIf { it.key != key }
            pending = null
            dismissNow()
            if (next != null) {
                val host = root
                if (host != null) {
                    show(
                        host,
                        next.identity,
                        next.text,
                        next.icon,
                        next.rounds,
                        next.speed,
                        next.iconMode,
                        next.dwellSeconds,
                        next.notification,
                    )
                } else {
                    // 根容器尚未定位：保留排队并继续扫描，定位后由 attach 接续。
                    pending = next
                    // 作废本轮迟到回调：否则它会先消费 pending 再因 root 为空返回，丢掉 next。
                    roundGuard.invalidate()
                    ensureScanner()
                }
                return
            }
            handler.removeCallbacks(scanAction)
            return
        }
        if (pending?.key == key) pending = null
    }

    /** 内容卡展示期间，同应用/同用户的滚动与排队项都让位给内容卡。 */
    fun beginPreview(owner: Any, identity: BubbleIdentity) {
        previewGate.begin(owner, identity)
        if (pending?.identity?.let(previewGate::blocks) == true) pending = null
        if (tickingIdentity?.let(previewGate::blocks) == true) {
            tickingIdentity = null
            dismissNow()
        }
    }

    /**
     * 面板（通知中心 / 控制中心）开始展开或已经收起。
     *
     * 展开时必须让本轮滚动彻底结束：排队项、身份和滚动通知一起清掉；
     * 收起后不做任何恢复——旧文案不重新出现，新通知等下一次 onPosted。
     */
    private fun onPanelExpansion(expanded: Boolean) {
        if (expanded) {
            val active = overlay?.isShowing() == true || pending != null
            // 第一帧同步置位：清理消息还没跑到时也不画。
            runCatching { overlay?.setPanelSuspended(true) }
            handler.post {
                if (!ShadePanelState.isExpanded) return@post
                pending = null
                tickingIdentity = null
                runCatching { overlay?.suspendForPanel() }
            }
            if (active) logger("STATUS_TICKER_PANEL_SUSPENDED", null)
        } else {
            panelSkipLogged = false
            handler.post {
                if (ShadePanelState.isExpanded) return@post
                runCatching { overlay?.resumeAfterPanel() }
            }
        }
    }

    /** 面板展开期间用 suspend（收起时统一还邻居），平时立即移除。 */
    private fun dismissNow() {
        if (ShadePanelState.isExpanded) {
            runCatching { overlay?.suspendForPanel() }
        } else {
            runCatching { overlay?.removeImmediately(force = true) }
        }
    }

    fun endPreview(owner: Any) {
        previewGate.end(owner)
    }

    private fun show(
        host: ViewGroup,
        identity: BubbleIdentity,
        text: String,
        icon: Drawable?,
        rounds: Int,
        speed: Int,
        iconMode: StatusTickerIconMode,
        dwellSeconds: Int,
        notification: StatusBarNotification?,
    ) {
        if (ShadePanelState.isExpanded) return
        if (previewGate.blocks(identity)) return
        val view = overlay ?: StatusScrollOverlay(context).also { created ->
            overlay = created
        }
        // 轮次令牌按轮重绑：浮层 removeImmediately 异步 post 结束回调，闭包在 post 时捕获。
        // stopFor 停旧轮并接续新轮后，旧轮迟到回调不得抹掉新轮身份/消费排队，
        // 否则 stopFor 停不下来、同 key 去重失效、内容卡互斥失效。
        val generation = roundGuard.newRound()
        view.setFinishedAction { onFinished(generation) }
        runCatching { view.attachTo(host) }
            .onFailure { logger("STATUS_TICKER_ATTACH_FAILED", it) }
        // 应用身份用左侧固定的图标表示；文字只滚标题和正文（见 buildText）。
        // 图标风格由「通知图标」选项决定：单色复用「通知图标」的取图，即使该开关关闭也照此取图。
        runCatching {
            view.show(
                text = text,
                icon = icon,
                rounds = rounds,
                speedPxPerSecond = speed,
                iconMode = iconMode,
                pkg = identity.packageName,
                dwellSeconds = dwellSeconds,
                notification = notification,
            )
        }
            .onFailure { logger("STATUS_TICKER_SHOW_FAILED", it) }
        tickingIdentity = identity
    }

    private fun onFinished(generation: Int) {
        // 旧轮的迟到回调（该轮已被 stopFor/内容卡收起且新轮已接续）：不抹身份、不消费排队。
        if (!roundGuard.isCurrent(generation)) return
        tickingIdentity = null
        if (ShadePanelState.isExpanded) {
            pending = null
            return
        }
        val next = pending ?: return
        pending = null
        val host = root ?: return
        show(
            host,
            next.identity,
            next.text,
            next.icon,
            next.rounds,
            next.speed,
            next.iconMode,
            next.dwellSeconds,
            next.notification,
        )
    }

    /** 滚动的文字部分：标题 + 正文；重复的会话名由 [StatusTickerText] 去掉。 */
    private fun buildText(payload: BubblePayload): String =
        StatusTickerText.compose(payload.title, payload.body)

    /**
     * 从 SBN 解析通知自带的 smallIcon（与状态栏 NotificationIconMonoHook 的同名逻辑一致）：
     * 优先在通知所属包的上下文里加载资源图标，避免宿主主题错配；取不到返回 null。
     */
    private fun notificationSmallIcon(sbn: StatusBarNotification): Drawable? =
        runCatching {
            val notification = sbn.notification ?: return@runCatching null
            val icon = notification.smallIcon ?: return@runCatching null
            val packageName = sbn.packageName?.takeIf { it.isNotEmpty() }
            val packageContext =
                packageName?.let { pkg ->
                    runCatching { context.createPackageContext(pkg, 0) }.getOrNull()
                } ?: context
            icon.loadDrawable(packageContext)
        }.getOrNull()

    // ---- 状态栏容器定位 -------------------------------------------------------

    private fun attach(view: View?) {
        if (view == null) return
        val host = runCatching { resolveHost(view) }.getOrNull() ?: return
        root = host
        if (ShadePanelState.isExpanded) {
            // 面板展开期间不挂载；收起后新通知会重新走 show()。
            pending = null
            return
        }
        val pendingNow = pending
        if (pendingNow != null) {
            pending = null
            show(
                host,
                pendingNow.identity,
                pendingNow.text,
                pendingNow.icon,
                pendingNow.rounds,
                pendingNow.speed,
                pendingNow.iconMode,
                pendingNow.dwellSeconds,
                pendingNow.notification,
            )
        } else {
            runCatching { overlay?.attachTo(host) }
        }
    }

    private fun resolveHost(view: View): ViewGroup? {
        val candidate = (view as? ViewGroup) ?: return null
        val startId = systemUiResourceId("status_bar_start_side_content", "id")
        val contentId = systemUiResourceId("status_bar_contents", "id")
        val start = startId.takeIf { it != 0 }?.let { candidate.findViewById<View>(it) }
        val content = contentId.takeIf { it != 0 }?.let { candidate.findViewById<View>(it) }
        // 左侧 start-side 会随时钟/通知图标显隐改变宽度，不能因为某一帧
        // 超过 120dp 就把滚动通知长期挂在它上面。Overlay 同样受宿主边界裁剪。
        // 优先用完整状态栏内容区；右界固定为屏幕顶部正中间，不避让胶囊/挖孔/图标。
        // 首次 inflate 尚未测量时也保留这一选择，后续布局会补齐尺寸。
        val contentGroup = content as? ViewGroup
            ?: contentId.takeIf { it != 0 }
                ?.let { candidate.rootView.findViewById<View>(it) as? ViewGroup }
        if (contentGroup != null) return contentGroup
        if (start is ViewGroup) return start
        // ROM 改名时按时钟视图反查父容器，与参考实现一致。
        val clock = findClockView(candidate)
        return clock?.parent as? ViewGroup ?: candidate
    }

    private fun findClockView(view: View): View? {
        runCatching {
            if (view.javaClass.simpleName == "ClockView") return view
        }
        if (view is TextView) {
            if (view.tag == "clock") return view
            val id = view.id
            if (id != View.NO_ID) {
                runCatching {
                    if (context.resources.getResourceEntryName(id) == "clock") return view
                }
            }
        }
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) {
                findClockView(view.getChildAt(index))?.let { return it }
            }
        }
        return null
    }

    private fun scanRoots() {
        if (root != null) return
        runCatching {
            val global = Class.forName("android.view.WindowManagerGlobal")
            val instance = global.getMethod("getInstance").invoke(null) ?: return
            val views = global.getMethod("getWindowViews").invoke(instance)
            val list = views as? List<*> ?: return
            for (item in list) {
                val windowRoot = item as? View ?: continue
                attach(findStatusBarContents(windowRoot) ?: windowRoot)
            }
        }.onFailure { logger("STATUS_TICKER_SCAN_FAILED", it) }
        if (root == null && scannerAttempts < MAX_SCAN_ATTEMPTS) {
            scannerAttempts++
            handler.postDelayed(scanAction, SCAN_INTERVAL_MS)
        }
    }

    private fun findStatusBarContents(view: View): View? {
        val id = systemUiResourceId("status_bar_contents", "id")
        if (id != 0) {
            runCatching { view.findViewById<View>(id) }.getOrNull()?.let { return it }
        }
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) {
                findStatusBarContents(view.getChildAt(index))?.let { return it }
            }
        }
        return null
    }

    private fun systemUiResourceId(name: String, type: String): Int =
        runCatching {
            context.resources.getIdentifier(name, type, KnownPackages.SYSTEM_UI)
        }.getOrDefault(0)

    // ---- 钩子 -----------------------------------------------------------------

    private fun installFragmentHooks(classLoader: ClassLoader) {
        var hooked = false
        for (name in FRAGMENT_CLASSES) {
            val cls = runCatching { Class.forName(name, false, classLoader) }.getOrNull()
                ?: continue
            for (method in cls.declaredMethods) {
                val types = method.parameterTypes
                if (method.name != "onViewCreated" || types.isEmpty() ||
                    !View::class.java.isAssignableFrom(types[0])
                ) {
                    continue
                }
                method.apply { isAccessible = true }
                module
                    .hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .setId("free.bubble.statusbar.fragment." + name)
                    .intercept { hookCall ->
                        val proceeded = hookCall.proceed()
                        (hookCall.args?.firstOrNull() as? View)?.let { view ->
                            handler.post { attach(view) }
                        }
                        proceeded
                    }
                hooked = true
                break
            }
            if (hooked) break
        }
        // ColorOS 有些版本只走 onCreateView，没有 onViewCreated 回调。
        for (name in FRAGMENT_CLASSES) {
            val cls = runCatching { Class.forName(name, false, classLoader) }.getOrNull()
                ?: continue
            val method =
                cls.declaredMethods.firstOrNull {
                    it.name == "onCreateView" && View::class.java.isAssignableFrom(it.returnType)
                } ?: continue
            method.apply { isAccessible = true }
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.bubble.statusbar.createview." + name)
                .intercept { hookCall ->
                    val proceeded = hookCall.proceed()
                    (proceeded as? View)?.let { view -> handler.post { attach(view) } }
                    proceeded
                }
            break
        }
    }

    private fun installViewHooks(classLoader: ClassLoader) {
        for (name in STATUS_BAR_VIEW_CLASSES) {
            val cls = runCatching { Class.forName(name, false, classLoader) }.getOrNull()
                ?: continue
            val method = runCatching { cls.getDeclaredMethod("onFinishInflate") }.getOrNull()
                ?: continue
            method.apply { isAccessible = true }
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.bubble.statusbar.inflate." + name)
                .intercept { hookCall ->
                    val proceeded = hookCall.proceed()
                    (hookCall.thisObject as? View)?.let { view -> handler.post { attach(view) } }
                    proceeded
                }
        }
    }

    private fun installWindowHooks(classLoader: ClassLoader) {
        for (name in WINDOW_CLASSES) {
            val cls = runCatching { Class.forName(name, false, classLoader) }.getOrNull()
                ?: continue
            val method =
                cls.declaredMethods.firstOrNull {
                    it.name == "onAttachedToWindow" && it.parameterCount == 0
                } ?: continue
            method.apply { isAccessible = true }
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.bubble.statusbar.window." + name)
                .intercept { hookCall ->
                    val proceeded = hookCall.proceed()
                    (hookCall.thisObject as? View)?.let { view -> handler.post { attach(view) } }
                    proceeded
                }
        }
    }

    private data class PendingTicker(
        val identity: BubbleIdentity,
        val text: String,
        val icon: Drawable?,
        val rounds: Int,
        val speed: Int,
        val iconMode: StatusTickerIconMode,
        val dwellSeconds: Int,
        val notification: StatusBarNotification?,
    ) {
        val key: String? get() = identity.notificationKey
    }

    /**
     * 点开通知时立刻停掉这条的滚动。
     *
     * 气泡关闭、只开滚动时，点抬头横幅走的是 SystemUI 的 NotificationClicker；
     * 通知若 autoCancel=false 根本不会被移除，只靠 onRemoved 停不下来。
     */
    private fun installClickHook(classLoader: ClassLoader) {
        // 原厂和厂商各有一个点击器，命中哪个取决于 ROM；两个都挂，重复点击也无副作用。
        val classes =
            listOf(
                "com.android.systemui.statusbar.notification.NotificationClicker",
                "com.oplus.systemui.statusbar.notification.OplusNotificationClicker",
            )
        var installed = 0
        for (name in classes) {
            val type = runCatching { classLoader.loadClass(name) }.getOrNull() ?: continue
            val method =
                runCatching {
                    type.getDeclaredMethod("onClick", View::class.java).apply { isAccessible = true }
                }.getOrNull() ?: continue
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.status_ticker.click." + installed)
                .intercept { hookCall ->
                    runCatching {
                        val key = notificationKeyOf(hookCall.getArg(0))
                        if (key != null) stopFor(key)
                    }
                    hookCall.proceed()
                }
            installed++
        }
        if (installed == 0) logger("STATUS_TICKER_CLICK_HOOK_MISSING", null)
    }

    private fun notificationKeyOf(row: Any?): String? {
        val entry = io.github.hoerire.free.runtime.OemReflection.readField(row, "mEntry") ?: return null
        val direct = io.github.hoerire.free.runtime.OemReflection.callNoArg(entry, "getKey") as? String
        if (direct != null) return direct
        val sbn = io.github.hoerire.free.runtime.OemReflection.readField(entry, "mSbn") ?: return null
        return io.github.hoerire.free.runtime.OemReflection.readField(sbn, "key") as? String
    }

    private companion object {
        const val SCAN_INTERVAL_MS = 500L
        const val MAX_SCAN_ATTEMPTS = 60

        /** 常驻通知判定用的两个标志位（ONGOING 之外 ColorOS 还用这两个）。 */
        const val FLAG_NO_CLEAR = Notification.FLAG_NO_CLEAR
        const val FLAG_FOREGROUND_SERVICE = Notification.FLAG_FOREGROUND_SERVICE
        val FRAGMENT_CLASSES =
            listOf(
                "com.android.systemui.statusbar.phone.fragment.CollapsedStatusBarFragment",
                "com.oplus.systemui.statusbar.phone.fragment.CollapsedStatusBarFragment",
                "com.oplus.systemui.statusbar.phone.fragment.CollapsedStatusBarFragmentEx",
                "com.oplus.systemui.statusbar.phone.fragment.CollapsedStatusBarFragmentExImpl",
            )

        val STATUS_BAR_VIEW_CLASSES =
            listOf(
                "com.android.systemui.statusbar.phone.PhoneStatusBarView",
                "com.oplus.systemui.statusbar.phone.PhoneStatusBarView",
                "com.oplus.systemui.statusbar.phone.OplusPhoneStatusBarView",
                "com.oplus.systemui.statusbar.phone.OplusPhoneStatusBarViewExImpl",
            )

        val WINDOW_CLASSES =
            listOf(
                "com.android.systemui.statusbar.window.StatusBarWindowView",
                "com.oplus.systemui.statusbar.window.StatusBarWindowView",
                "com.oplus.systemui.statusbar.phone.OplusStatusBarWindowView",
            )
    }
}

/**
 * 滚动轮次令牌（纯逻辑，可在 JVM 单测里直接验证）。
 *
 * 浮层的结束回调是异步 post 的：stopFor 停掉旧轮并接续新轮后，旧轮的迟到回调
 * 不能抹掉新轮身份、也不能消费排队。每轮领取新令牌，回调只在本轮令牌仍有效时生效。
 */
internal class TickerRoundGuard {
    private var current = 0

    /** 开始新一轮，返回该轮令牌。 */
    fun newRound(): Int = ++current

    /** 作废当前轮次的回调但不开始新轮（保留排队等待接续的场景）。 */
    fun invalidate() {
        current++
    }

    fun isCurrent(token: Int): Boolean = token == current
}