package io.github.hoerire.free.bubble

import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import io.github.hoerire.free.logic.ImmediateSuggestionTriggerRules
import io.github.hoerire.free.logic.ImmediateSuggestionTypes

/**
 * 即时建议的入口与编排：把「场景提示」的六个场景接到气泡通知的建议通路上。
 *
 * 触发、去重与撤回条件在 logic/ImmediateSuggestion*；监听注册、宿主状态读取与建议展示按场景分在协作类：
 * [ImmediateSuggestionTorch]（打开手电）、[ImmediateSuggestionHeadsetMusic]（耳机音乐）、
 * [ImmediateSuggestionAppInstall]（应用安装）、[ImmediateSuggestionClipboard]（复制内容）、
 * [ImmediateSuggestionFileSave]（文件保存）、[ImmediateSuggestionKeepAwake]（保持常亮）。
 * 本类按固定顺序启动各场景，并向协调器转出各入口。
 *
 * @param context 宿主的 Context：各协作类以它读取系统服务与应用信息。
 * @param host 协调器提供的回调：读设置与前台应用、展示与撤回建议、记录日志。
 */
internal class ImmediateSuggestionController(
    private val context: Context,
    private val host: Host,
) {
    interface Host {
        fun isSuggestionEnabled(type: String): Boolean

        fun isNativeClipboardSuggestionAvailable(): Boolean

        fun getForegroundPackage(): String?

        fun showSuggestion(suggestion: Suggestion)

        fun dismissSuggestion(id: String)

        fun logSuggestion(message: String, error: Throwable?)
    }

    data class Suggestion(
        val id: String,
        val sourcePackage: String,
        val icon: Drawable?,
        val appIcon: Drawable?,
        val title: String,
        val body: String,
        val action: (() -> Unit)?,
        val timeoutSeconds: Int,
    )

    private val handler = Handler(Looper.getMainLooper())
    private val cameraManager: CameraManager? = context.getSystemService(CameraManager::class.java)
    private val audioManager: AudioManager? = context.getSystemService(AudioManager::class.java)
    private val clipboardManager: ClipboardManager? =
        context.getSystemService(ClipboardManager::class.java)
    private val packageManager: PackageManager = context.packageManager

    // 协作类共用同一个 Handler、PackageManager 与系统服务实例：
    // 延时投递的撤销按回调对象身份进行，注册回调与延时投递必须落在同一个 Handler 上。
    private val appLaunch = ImmediateSuggestionAppLaunch(context, host, packageManager)
    private val linkTargets = ImmediateSuggestionLinkTargets(packageManager, appLaunch)
    private val torch = ImmediateSuggestionTorch(context, host, handler, cameraManager)
    private val headsetMusic =
        ImmediateSuggestionHeadsetMusic(
            context, host, handler, audioManager, packageManager, appLaunch,
        )
    private val appInstall =
        ImmediateSuggestionAppInstall(context, host, handler, packageManager, appLaunch)
    private val clipboard =
        ImmediateSuggestionClipboard(
            context, host, handler, clipboardManager, packageManager, appLaunch, linkTargets,
        )
    private val fileSave =
        ImmediateSuggestionFileSave(context, host, packageManager, clipboardManager, clipboard)
    private val keepAwake = ImmediateSuggestionKeepAwake(context, host)
    private var started = false

    /**
     * 启动：各场景的监听按固定顺序注册，单项注册失败只记录该场景的日志，其后的场景照常注册；
     * 只执行一次。
     */
    fun start() {
        if (started) return
        started = true
        torch.register()
        headsetMusic.register()
        appInstall.register()
        clipboard.register()
        keepAwake.syncEnabled()
    }

    /** 设置变动：只让「保持常亮」建议跟随开关，其它场景按需即时读 [Host]，无需重启监听。 */
    fun onSettingsChanged() {
        keepAwake.syncEnabled()
    }

    /**
     * 用户亲手划掉建议气泡（协调器回调）。
     * 哪些场景据此解除冷却由 logic/ImmediateSuggestionTriggerRules.releasesCooldownOnUserDismiss 判定：
     * 只有「保持常亮」有跨轮冷却，其余场景的建议没有跨轮冷却。
     */
    fun onSuggestionDismissedByUser(id: String) {
        if (ImmediateSuggestionTriggerRules.releasesCooldownOnUserDismiss(id)) {
            keepAwake.onSuggestionDismissedByUser()
        }
    }

    /** 「文件保存」建议入口：媒体存储进程经广播送达的文件路径。 */
    fun showSavedFileSuggestion(path: String) {
        fileSave.showSavedFileSuggestion(path)
    }

    /** 一批剪贴板结果的去重签名；协调器在 system_server 广播这条来路上先行判重。 */
    fun clipboardSignature(results: List<ClipboardClassifier.Result>): String =
        clipboard.signature(results)

    /** 这一批剪贴板结果是不是刚刚已经弹过（两条来路共用同一时间窗）。 */
    fun isDuplicateClipboard(signature: String): Boolean = clipboard.isDuplicate(signature)

    /** 一次复制的全部结果：整批去重后逐条建气泡；返回是否真的弹了。 */
    fun showClassifiedSuggestions(results: List<ClipboardClassifier.Result>): Boolean =
        clipboard.showClassifiedSuggestions(results)

    /** 构建一条剪贴板建议气泡；去重由调用方按整批完成。 */
    fun showClassifiedSuggestion(suggestionId: String, result: ClipboardClassifier.Result) {
        clipboard.showClassifiedSuggestion(suggestionId, result)
    }

    companion object {
        /** 类型标识与停留时间取值定义在 logic/ImmediateSuggestionTypes，由本对象以同名常量转出，供协调器与设置读取。 */
        const val TYPE_FLASHLIGHT = ImmediateSuggestionTypes.FLASHLIGHT
        const val TYPE_MUSIC = ImmediateSuggestionTypes.MUSIC
        const val TYPE_APP_INSTALL = ImmediateSuggestionTypes.APP_INSTALL
        const val TYPE_CLIPBOARD = ImmediateSuggestionTypes.CLIPBOARD
        const val TYPE_KEEP_AWAKE = ImmediateSuggestionTypes.KEEP_AWAKE
        const val TYPE_FILE_SAVE = ImmediateSuggestionTypes.FILE_SAVE

        /** 建议停留时间：0 = 跟随「气泡停留」设置；-1 = 常驻不计时（见 [KEEP_UNTIL_DISMISSED]）。 */
        const val USE_BUBBLE_TIMEOUT = ImmediateSuggestionTypes.USE_BUBBLE_TIMEOUT

        /** -1 = 不按「气泡停留」计时，一直挂到场景结束或用户操作（仅手电筒建议）。 */
        const val KEEP_UNTIL_DISMISSED = ImmediateSuggestionTypes.KEEP_UNTIL_DISMISSED
    }
}
