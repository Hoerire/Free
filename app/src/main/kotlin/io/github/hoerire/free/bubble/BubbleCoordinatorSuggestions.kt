package io.github.hoerire.free.bubble

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Process
import io.github.hoerire.free.config.KnownPackages
import io.github.hoerire.free.config.ModulePreferences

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
