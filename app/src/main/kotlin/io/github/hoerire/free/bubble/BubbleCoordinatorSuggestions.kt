package io.github.hoerire.free.bubble

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Process
import io.github.hoerire.free.config.KnownPackages
import io.github.hoerire.free.config.ModulePreferences
import android.media.AudioManager
import io.github.hoerire.free.logic.BubbleCallAudioTracker
import android.database.ContentObserver
import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.logic.BubbleSettingsRules

/**
 * 即时建议的接收与入队。
 *
 * 即时建议是与气泡通知并列的独立功能，只复用气泡窗口：不受「应用范围」名单约束，
 * 免打扰的三项里只有「游戏」与「锁屏或息屏」对它生效。剪贴板与文件保存建议由系统进程经广播送达，
 * 两个接收器必须导出（发送方在 system_server 与媒体存储进程），安全边界是 onReceive 里对发送方 UID 的校验，
 * 不是注册标志。
 *
 * @param access 协调器提供的共享状态与动作入口。
 */
internal class BubbleCoordinatorSuggestions(
    private val context: Context,
    private val access: BubbleCoordinatorAccess,
) {
    private val handler: Handler get() = access.handler
    private val settings: BubbleSettings get() = access.currentSettings

    /** 即时建议控制器回调的宿主接口。 */
    val host =
        object : ImmediateSuggestionController.Host {
            override fun isSuggestionEnabled(type: String): Boolean =
                settings.isSuggestionEnabled(type)

            override fun isNativeClipboardSuggestionAvailable(): Boolean = false

            override fun getForegroundPackage(): String? = access.environment.foregroundPackage()

            override fun showSuggestion(suggestion: ImmediateSuggestionController.Suggestion) {
                enqueueSuggestion(suggestion)
            }

            override fun dismissSuggestion(id: String) {
                access.dismissSuggestionKey("suggestion:" + id)
            }

            override fun logSuggestion(message: String, error: Throwable?) {
                log(message, error)
            }
        }

    private val clipboardReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(receiverContext: Context?, intent: Intent?) {
                if (intent?.action != ModulePreferences.ACTION_CLIPBOARD_SUGGESTION) return
                // 剪贴板建议只认 system_server（SYSTEM_UID）：合法发送方经 setShareIdentityEnabled(true)
                // 由系统背书 sentFromUid；其余来源一律丢弃，否则任意应用都可以伪造建议气泡诱导拨号或
                // 打开链接（接收器为 EXPORTED）。
                val senderUid = runCatching { sentFromUid }.getOrNull() ?: UNKNOWN_SENDER_UID
                if (senderUid != Process.SYSTEM_UID) {
                    log("BUBBLE_CLIPBOARD_SENDER_REJECTED_" + senderUid, null)
                    return
                }
                val kinds = intent.getIntArrayExtra(ModulePreferences.EXTRA_CLIP_KINDS)
                    ?: return
                val values = intent.getStringArrayExtra(ModulePreferences.EXTRA_CLIP_VALUES)
                    ?: return
                val displays = intent.getStringArrayExtra(ModulePreferences.EXTRA_CLIP_DISPLAYS)
                val apps = intent.getStringArrayExtra(ModulePreferences.EXTRA_CLIP_APPS)
                handler.post { onClipboardSuggestions(kinds, values, displays, apps) }
            }
        }

    /** 媒体存储进程（拥有 Android/data 权限）转来的私有目录文件保存事件。 */
    private val fileSaveReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(receiverContext: Context?, intent: Intent?) {
                if (intent?.action != ModulePreferences.ACTION_FILE_SAVE_SUGGESTION) return
                // 文件保存建议只认媒体存储或系统进程：路径会被写进用户剪贴板，
                // 伪造来源可以把攻击者的路径写入用户剪贴板（接收器为 EXPORTED，必须按 UID 校验）。
                val senderUid = runCatching { sentFromUid }.getOrNull() ?: UNKNOWN_SENDER_UID
                if (senderUid != Process.SYSTEM_UID && !isMediaProviderUid(senderUid)) {
                    log("BUBBLE_FILE_SAVE_SENDER_REJECTED_" + senderUid, null)
                    return
                }
                val path = intent.getStringExtra(ModulePreferences.EXTRA_FILE_SAVE_PATH) ?: return
                if (path.isEmpty()) return
                handler.post { access.suggestionController?.showSavedFileSuggestion(path) }
            }
        }

    private fun log(code: String, throwable: Throwable?) = access.log(code, throwable)

    /** 注册剪贴板建议的接收器。 */
    fun registerClipboardReceiver() {
        runCatching {
            context.registerReceiver(
                clipboardReceiver,
                IntentFilter(ModulePreferences.ACTION_CLIPBOARD_SUGGESTION),
                Context.RECEIVER_EXPORTED,
            )
        }.onFailure { log("BUBBLE_CLIPBOARD_RECEIVER_FAILED", it) }
    }

    /** 注册文件保存建议的接收器。 */
    fun registerFileSaveReceiver() {
        runCatching {
            context.registerReceiver(
                fileSaveReceiver,
                IntentFilter(ModulePreferences.ACTION_FILE_SAVE_SUGGESTION),
                Context.RECEIVER_EXPORTED,
            )
        }.onFailure { log("BUBBLE_FILE_SAVE_RECEIVER_FAILED", it) }
    }

    /**
     * 该 UID 是否属于媒体存储进程。
     *
     * 媒体存储包名随版本不同（主包与 legacy 包），按 PackageManager 现解析出的 UID 比对，
     * 不信任 extra 里的任何包名字段；解析失败按不可信处理。
     */
    private fun isMediaProviderUid(uid: Int): Boolean {
        if (uid < 0) return false
        val manager = context.packageManager
        for (packageName in MEDIA_PROVIDER_PACKAGES) {
            val resolved = runCatching { manager.getPackageUid(packageName, 0) }.getOrNull()
                ?: continue
            if (resolved == uid) return true
        }
        return false
    }

    /** 处理 system_server 转来的一批剪贴板建议。 */
    private fun onClipboardSuggestions(
        kinds: IntArray,
        values: Array<String>,
        displays: Array<String>?,
        apps: Array<String>?,
    ) {
        if (!settings.suggestionsActive || !settings.suggestionClipboard) return
        val controller = access.suggestionController ?: return
        val results = ArrayList<ClipboardClassifier.Result>(kinds.size)
        kinds.forEachIndexed { index, kind ->
            if (kind <= 0 || index >= values.size) return@forEachIndexed
            val value = values[index]
            if (value.isEmpty()) return@forEachIndexed
            val display = displays?.getOrNull(index).orEmpty()
            val appPackage = apps?.getOrNull(index)?.takeIf { it.isNotEmpty() }
            results.add(ClipboardClassifier.Result(kind, value, display, appPackage))
        }
        if (results.isEmpty()) return
        // 同一次复制可能已经由 SystemUI 自己的监听弹出过一遍：这时不能再清除它，
        // 否则「先弹出一条 → 广播再到达一批被判重复」会使气泡直接消失。
        // 去重按整批进行：一次复制可能带着多条链接，只看第一条会判错。
        if (controller.isDuplicateClipboard(controller.clipboardSignature(results))) {
            log("BUBBLE_CLIPBOARD_SUGGESTION_DUPLICATE", null)
            return
        }
        // 新的一次复制替换上一次的剪贴板建议。
        access.queue.prune { !(it.suggestionId?.startsWith("clipboard:") == true) }
        runCatching {
            controller.showClassifiedSuggestions(results)
        }.onFailure { log("BUBBLE_CLIPBOARD_SUGGESTION_FAILED", it) }
    }

    /** 把一条即时建议作为临时气泡入队并展示。 */
    private fun enqueueSuggestion(suggestion: ImmediateSuggestionController.Suggestion) {
        if (!settings.suggestionsActive) return
        // 即时建议不看「应用范围」名单：名单决定的是「哪些应用的通知以气泡呈现」，
        // 而建议的来源是系统本身（常亮、文件保存的来源包是 SystemUI 或媒体存储），
        // 按来源包过滤会把这类系统级建议整条拦下。
        // 免打扰的三项里只有「游戏」与「锁屏或息屏」对建议生效：前台应用免打扰对建议没有意义
        // （建议不是某个应用的通知，来源常是系统本身），按包名比对前台只会误拦。
        access.environment.suggestionSuppressionReason(settings)?.let { reason ->
            log("BUBBLE_SUGGESTION_SKIP_" + reason + "_" + suggestion.id, null)
            return
        }
        val key = "suggestion:" + suggestion.id
        val identity =
            BubbleIdentity(suggestion.sourcePackage.ifBlank { "android" }, 0, key)
        val payload =
            BubblePayload(
                suggestion.icon,
                suggestion.appIcon,
                "即时建议",
                suggestion.title,
                suggestion.body,
            )
        val item =
            BubbleItem(
                identity = identity,
                payload = payload,
                contentIntent = null,
                directAction = suggestion.action,
                // 0 = 跟随「气泡停留」；-1 = 常驻不计时（仅手电筒建议）。
                timeoutOverride = suggestion.timeoutSeconds.takeIf { it != 0 },
                suggestionId = suggestion.id,
            )
        // 建议到达时收起已经展开的堆叠，下一次展开的才是新队列。
        access.dismissStack()
        access.queue.add(item)
        access.syncForegroundPolling()
        access.showOrUpdate(item)
        log("BUBBLE_SUGGESTION_" + suggestion.id, null)
    }

    private companion object {
        /** 取不到发送方 UID 时的取值；任何来源校验都不会放行该值。 */
        const val UNKNOWN_SENDER_UID = -1
        /** 文件保存建议的合法来源包：媒体存储主包与 legacy 包。 */
        val MEDIA_PROVIDER_PACKAGES =
            listOf(KnownPackages.MEDIA_PROVIDER, KnownPackages.MEDIA_PROVIDER_LEGACY)
    }
}

/**
 * 前台应用轮询：应用一到前台就收回它的通知气泡。
 *
 * 只在队列里存在通知气泡时运行。即时建议与前台无关，不触发轮询。
 *
 * @param access 协调器提供的共享状态与动作入口。
 */
internal class BubbleCoordinatorForegroundWatch(private val access: BubbleCoordinatorAccess) {
    private var polling = false
    private var lastForeground: BubbleEnvironmentGate.ForegroundApp? = null

    private val handler: Handler get() = access.handler

    private val pollAction: Runnable =
        Runnable {
            runCatching {
                val current = access.environment.foreground()
                if (current.packageName != null && current != lastForeground) {
                    lastForeground = current
                    dropBubblesFor(current)
                }
            }
            if (polling) handler.postDelayed(pollAction, FOREGROUND_POLL_MS)
        }

    /** 按队列里是否有通知气泡启动或停止轮询。 */
    fun syncForegroundPolling(): Unit {
        val needed = access.queue.snapshot().any { item -> item.suggestionId == null }
        if (needed && !polling) {
            polling = true
            // 先记下当前前台：开始轮询这一刻不应该把它当成「刚打开」。
            lastForeground = access.environment.foreground()
            handler.post(pollAction)
        } else if (!needed && polling) {
            polling = false
            handler.removeCallbacks(pollAction)
            lastForeground = null
        }
    }

    /** 该条目是否是 [foreground] 的普通通知气泡：排除即时建议与来电，按包名与用户精确匹配。 */
    private fun isForegroundTarget(
        item: BubbleItem,
        foreground: BubbleEnvironmentGate.ForegroundApp,
    ): Boolean =
        item.suggestionId == null &&
            !item.isCall &&
            BubbleEnvironmentGate.matchesForeground(foreground, item.packageName, item.userId)

    /**
     * 收回某个前台应用（包名与用户）的通知气泡。
     *
     * 应用已经到前台，气泡没有继续占位的意义；同一用户的同应用多条一起收。
     * 只收通知气泡：即时建议（手电筒、保持常亮等）与前台无关，响铃中的来电通知气泡
     * 不能被一并清除，主应用与分身同包名不同用户也互不误伤。
     */
    private fun dropBubblesFor(foreground: BubbleEnvironmentGate.ForegroundApp): Unit {
        val packageName = foreground.packageName ?: return
        val queue = access.queue
        val targets = queue.snapshot().filter { isForegroundTarget(it, foreground) }
        if (targets.isEmpty()) return
        val headBefore = queue.head
        targets.forEach { item ->
            access.statusTicker?.stopFor(item.notificationKey)
            queue.remove(item.notificationKey)
            syncForegroundPolling()
        }
        access.log("BUBBLE_APP_OPENED_" + packageName, null)
        if (headBefore?.let { isForegroundTarget(it, foreground) } != true) {
            access.updateChildren()
            syncForegroundPolling()
            return
        }
        access.showNextHead()
        syncForegroundPolling()
    }

    private companion object {
        /** 前台轮询间隔：只在有通知气泡时运行。 */
        const val FOREGROUND_POLL_MS = 700L
    }
}

/**
 * 来电挂断检测：队列里有通话气泡时，每 [POLL_INTERVAL_MS] 毫秒采样一次音频模式。
 *
 * 微信挂断后不撤销 VoIP 通知（日志显示其标志位一直为 ONGOING|INSISTENT、category=call），
 * 只依赖通知移除会让气泡一直留在屏幕上。是否判定挂断由 [BubbleCallAudioTracker] 决定。
 *
 * @param access 协调器提供的共享状态与动作入口。
 */
internal class BubbleCoordinatorCallWatch(
    private val context: Context,
    private val access: BubbleCoordinatorAccess,
) {
    private val audioManager by lazy {
        context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    }
    private var pollScheduled = false
    private val callAudio = BubbleCallAudioTracker()
    private val pollAction = Runnable { pollCallAudio() }

    /** 有通话气泡时开始采样；已经在采样时不重复安排。 */
    fun scheduleCallPoll() {
        if (pollScheduled) return
        pollScheduled = true
        access.handler.postDelayed(pollAction, POLL_INTERVAL_MS)
    }

    private fun pollCallAudio() {
        pollScheduled = false
        if (access.queue.snapshot().none { it.isCall }) {
            callAudio.reset()
            return
        }
        val mode = runCatching { audioManager?.mode }.getOrNull()
        val inCallAudio =
            mode == AudioManager.MODE_IN_COMMUNICATION ||
                mode == AudioManager.MODE_IN_CALL
        if (callAudio.sample(inCallAudio)) {
            access.endCallBubbles("audio_idle")
            return
        }
        pollScheduled = true
        access.handler.postDelayed(pollAction, POLL_INTERVAL_MS)
    }

    private companion object {
        /** 音频模式的采样间隔。 */
        const val POLL_INTERVAL_MS = 1_000L
    }
}

/**
 * 设置与免打扰变化后的同步：设置快照变更、游戏模式开关变更。
 *
 * 设置实时生效：快照一变就重新计算哪些条目应保留，并把不再符合设置的气泡与内容卡收回；
 * 进入游戏模式时收回屏幕上已有的气泡，退出游戏后新通知照常出气泡。
 *
 * @param context 被注入进程（SystemUI）的上下文，用于注册游戏模式观察者。
 * @param handler 主线程 Handler；游戏模式观察者与延迟任务都经它投递。
 * @param access 协调器提供的共享状态与动作入口。
 */
internal class BubbleCoordinatorSettingsSync(
    private val context: Context,
    private val handler: Handler,
    private val access: BubbleCoordinatorAccess,
) {
    /** 游戏模式开关变化时清掉环境缓存的判定，并在开启「游戏」免打扰时收回气泡。 */
    private val gameModeObserver =
        object : ContentObserver(handler) {
            override fun onChange(selfChange: Boolean) {
                handler.post {
                    access.environment.invalidateGameCache()
                    if (!access.currentSettings.skipGame) return@post
                    if (access.environment.isGameMode()) {
                        access.dismissAll(keepCalls = true)
                        access.statusTicker?.removeAll()
                        access.log("BUBBLE_DISMISSED_GAME_MODE", null)
                    }
                }
            }
        }

    /** 注册游戏模式开关的观察者。 */
    fun registerGameModeObserver() {
        runCatching {
            context.contentResolver.registerContentObserver(
                BubbleEnvironmentGate.gameModeUri(context),
                false,
                gameModeObserver,
            )
        }.onFailure { access.log("BUBBLE_GAME_OBSERVER_FAILED", it) }
    }

    /**
     * 设置快照变更后的同步。
     *
     * 队列按条目类型剪枝：通话只认「来电通知」接管，即时建议只认建议总开关与对应类型开关，
     * 普通通知才受「应用范围」名单约束（[BubbleSettings.accepts] 已含气泡通知总闸）。
     */
    fun applySettings(next: ModuleSettingsSnapshot) {
        val updated = BubbleSettings.from(next)
        val previous = access.replaceSettings(updated)
        if (updated.active != previous.active) {
            access.log(if (updated.active) "BUBBLE_FEATURE_ON" else "BUBBLE_FEATURE_OFF", null)
        }
        access.statusTicker?.applySettings(updated)
        access.windows.preview?.setScrollSpeed(updated.statusScrollSpeed)
        // 保持常亮建议的轮询跟随开关：关闭后立即停止，并释放已经取得的常亮。
        access.suggestionController?.onSettingsChanged()
        val queue = access.queue
        queue.prune { item ->
            BubbleSettingsRules.keepsAfterSettingsChange(
                isCall = item.isCall,
                suggestionType = item.suggestionId?.substringBefore(":"),
                takeoverApplies = updated.takeoverFullscreen,
                suggestionsActive = updated.suggestionsActive,
                suggestionEnabled = { type -> updated.isSuggestionEnabled(type) },
                bubbleAccepts = { updated.accepts(item.identity) },
            )
        }
        if (!updated.active && queue.head == null) {
            // 队列已空但窗口可能仍在（例如刚切换开关时），一并收回，避免留下孤儿气泡。
            if (previous.active || access.windows.bubble != null) access.dismissAll(keepCalls = false)
            return
        }
        if (access.retireShownHeadIfReplaced()) return
        access.refreshShownHeadForSettings(previous, updated)
    }
}
