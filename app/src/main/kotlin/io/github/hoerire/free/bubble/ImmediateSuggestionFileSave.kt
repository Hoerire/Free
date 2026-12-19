package io.github.hoerire.free.bubble

import android.app.BroadcastOptions
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.SystemClock
import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.logic.ImmediateSuggestionFileSaveDedupe
import io.github.hoerire.free.logic.ImmediateSuggestionTriggerRules
import io.github.hoerire.free.logic.ImmediateSuggestionTypes
import io.github.hoerire.free.runtime.FileUriLaunch
import java.io.File

/**
 * 「文件保存」场景：文件保存后建议用 MT管理器打开。
 *
 * 路径条件在 logic/ImmediateSuggestionTriggerRules.savedFilePathAccepted，重复判定在
 * logic/ImmediateSuggestionFileSaveDedupe；本类只查找 MT管理器、把路径写入剪贴板、展示建议并执行打开。
 *
 * @param host 即时建议控制器的宿主接口：读开关、展示建议、记录日志。
 * @param clipboardManager 宿主的剪贴板服务；取不到时路径不写入剪贴板。
 * @param clipboardMonitor 「复制内容」场景：路径写入剪贴板后由它记下同一文本，本进程的监听不再分类该文本。
 */
internal class ImmediateSuggestionFileSave(
    private val context: Context,
    private val host: ImmediateSuggestionController.Host,
    private val packageManager: PackageManager,
    clipboardManager: ClipboardManager?,
    private val clipboardMonitor: ImmediateSuggestionClipboard,
) {
    private val clipboardService: ClipboardManager? = clipboardManager
    private val dedupe = ImmediateSuggestionFileSaveDedupe(SystemClock::elapsedRealtime)

    /** 媒体存储进程（唯一文件保存监听来源）广播过来的「文件保存」建议入口。 */
    fun showSavedFileSuggestion(path: String) {
        if (!ImmediateSuggestionTriggerRules.savedFilePathAccepted(path)) return
        if (!host.isSuggestionEnabled(ImmediateSuggestionTypes.FILE_SAVE)) return
        // 通过去重的路径先被记录，之后才判断 MT管理器是否安装：没有安装时的到达同样占用去重窗口。
        if (!dedupe.accepts(path)) return
        val packageName = installedMtPackage() ?: return
        copyFilePath(path)
        val appIcon = runCatching { packageManager.getApplicationIcon(packageName) }.getOrNull()
        val file = File(path)
        host.showSuggestion(
            ImmediateSuggestionController.Suggestion(
                ImmediateSuggestionTypes.FILE_SAVE, packageName,
                MaterialSuggestionIcon(MaterialSuggestionIcon.FILE), appIcon,
                "用 MT管理器打开", path,
                { openWithMtManager(file) }, ImmediateSuggestionTypes.FIXED_TIMEOUT_SECONDS,
            ),
        )
    }

    /**
     * 气泡弹出时把文件路径写进剪贴板，方便用户直接粘贴。
     *
     * 纯路径文本会被 [ClipboardClassifier.isFileOrUriPayload] 判成文件载荷，system_server
     * 钩子和本进程监听两条来路都会直接跳过，因此不会与「复制内容」建议竞争气泡；
     * 路径同时被记为上一次的剪贴板文本，本进程的监听不会进入分类流程。
     */
    private fun copyFilePath(path: String) {
        val clipboard = clipboardService ?: return
        clipboardMonitor.rememberClipboardText(path)
        runCatching {
            clipboard.setPrimaryClip(ClipData.newPlainText("文件路径", path))
        }.onFailure { host.logSuggestion("file save path copy failed: " + path, it) }
    }

    /** 已安装的 MT管理器：正式版优先，其次共存版（bin.mt.plus.canary）。 */
    private fun installedMtPackage(): String? {
        for (packageName in MT_PACKAGES) {
            val info =
                runCatching { packageManager.getApplicationInfo(packageName, 0) }.getOrNull()
                    ?: continue
            if (!info.enabled) continue
            return packageName
        }
        return null
    }

    private fun openWithMtManager(file: File) {
        val packageName = installedMtPackage() ?: return
        // 首选 SystemUI 自己发 file://（绕开 StrictMode 后即可），MT 会定位并高亮选中文件。
        if (launchFileDirectly(packageName, file)) return
        // 直接发送被拦下时，交给 system_server 的 MtPathLaunchRelay 代发。
        try {
            val relay =
                Intent(ModulePreferences.ACTION_MT_OPEN_PATH)
                    .putExtra(ModulePreferences.EXTRA_MT_PACKAGE, packageName)
                    .putExtra(ModulePreferences.EXTRA_MT_FILE_PATH, file.absolutePath)
            val options = BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle()
            context.sendBroadcast(relay, null, options)
        } catch (error: Throwable) {
            host.logSuggestion("MT path relay failed: " + file.absolutePath, error)
        }
    }

    /** SystemUI 持有 START_ACTIVITIES_FROM_BACKGROUND，可以直接拉起 MT；失败返回 false。 */
    private fun launchFileDirectly(packageName: String, file: File): Boolean {
        val intent =
            Intent(Intent.ACTION_VIEW).apply {
                setClassName(packageName, MT_MAIN_ACTIVITY)
                setData(Uri.fromFile(file))
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        return try {
            FileUriLaunch.start(context, intent)
            true
        } catch (error: Throwable) {
            host.logSuggestion("MT direct file launch failed: " + file.absolutePath, error)
            false
        }
    }

    private companion object {
        /** MT管理器的包名，按优先级排列。 */
        val MT_PACKAGES = arrayOf("bin.mt.plus", "bin.mt.plus.canary")

        /** MT 正式版与共存版的类名一致，只有包名不同。 */
        const val MT_MAIN_ACTIVITY = "bin.mt.plus.Main"
    }
}
