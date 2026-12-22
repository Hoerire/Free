package io.github.hoerire.free.bubble.suggestion

import android.content.BroadcastReceiver
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import io.github.hoerire.free.logic.bubble.FileSaveIconKind
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.hardware.camera2.CameraManager
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaMetadataRetriever
import android.os.Handler
import android.os.Looper
import io.github.hoerire.free.logic.bubble.ImmediateSuggestionTorchState
import io.github.hoerire.free.logic.bubble.ImmediateSuggestionTorchStep
import io.github.hoerire.free.logic.bubble.ImmediateSuggestionTriggerRules
import io.github.hoerire.free.logic.bubble.ImmediateSuggestionTypes
import android.content.ClipData
import android.content.ClipDescription
import android.net.Uri
import android.os.SystemClock
import io.github.hoerire.free.logic.bubble.ClipboardClassifyRules
import io.github.hoerire.free.logic.bubble.ClipboardKinds
import io.github.hoerire.free.logic.bubble.ClipboardLinkRules
import io.github.hoerire.free.logic.bubble.ClipboardPayloadRules
import io.github.hoerire.free.logic.bubble.ImmediateSuggestionClipItem
import io.github.hoerire.free.logic.bubble.ImmediateSuggestionClipboardDedupe
import io.github.hoerire.free.logic.bubble.ImmediateSuggestionClipboardRules
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import android.app.BroadcastOptions
import android.os.Environment
import android.os.FileObserver
import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.logic.bubble.ImmediateSuggestionFileSaveDedupe
import io.github.hoerire.free.logic.bubble.ImmediateSuggestionFileSaveThumbnail
import io.github.hoerire.free.runtime.FileUriLaunch
import java.io.File
import java.util.Locale
import android.app.KeyguardManager
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import io.github.hoerire.free.config.KnownPackages
import io.github.hoerire.free.platform.coloros.sidebar.ToolLaunchPolicy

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
        ImmediateSuggestionFileSave(context, host, packageManager)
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

    /** 「保存文件」建议入口：媒体存储进程经广播送达的文件路径，以及可选的文件缩略图。 */
    fun showSavedFileSuggestion(path: String, thumbnail: Bitmap? = null) {
        fileSave.showSavedFileSuggestion(path, thumbnail)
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

/**
 * 「应用安装」场景：应用新安装完成后，建议打开新装的应用。
 *
 * 触发条件在 logic/ImmediateSuggestionTriggerRules.installedAppSuggestionAllowed；本类只注册安装广播、
 * 延时后解析应用的启动入口并展示建议。
 *
 * @param host 即时建议控制器的宿主接口：读开关与前台应用、展示建议、记录日志。
 * @param handler 主线程 Handler：建议的弹出经它延时投递。
 * @param packageManager 与控制器共用同一个实例。
 * @param apps 新装应用的启动入口。
 */
internal class ImmediateSuggestionAppInstall(
    private val context: Context,
    private val host: ImmediateSuggestionController.Host,
    private val handler: Handler,
    private val packageManager: PackageManager,
    private val apps: ImmediateSuggestionAppLaunch,
) {
    val packageReceiver: BroadcastReceiver = object : BroadcastReceiver() {
        override fun onReceive(receiverContext: Context, intent: Intent) {
            if (Intent.ACTION_PACKAGE_ADDED != intent.action) return
            if (intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)) return
            val data = intent.data ?: return
            val packageName = data.schemeSpecificPart
            if (packageName != null && packageName.isNotEmpty()) {
                val installedPackage: String = packageName
                // 新装应用多在 1.5 秒内被切至前台，延时后再读前台应用会判为「已在前台」而不弹；
                // 因此记下收到广播时刻的前台应用。
                val foregroundAtReceive = host.getForegroundPackage()
                handler.postDelayed(
                    { suggestInstalledApp(installedPackage, foregroundAtReceive) },
                    INSTALLED_APP_SUGGESTION_DELAY_MS,
                )
            }
        }
    }

    /** 注册应用安装广播；注册失败只记录日志，不影响其它场景的注册。 */
    fun register() {
        try {
            val packageFilter = IntentFilter(Intent.ACTION_PACKAGE_ADDED)
            packageFilter.addDataScheme("package")
            context.registerReceiver(packageReceiver, packageFilter, Context.RECEIVER_EXPORTED)
        } catch (error: Throwable) {
            host.logSuggestion("package receiver registration failed", error)
        }
    }

    private fun suggestInstalledApp(packageName: String, foregroundAtReceive: String?) {
        val allowed =
            ImmediateSuggestionTriggerRules.installedAppSuggestionAllowed(
                isEnabled = { host.isSuggestionEnabled(ImmediateSuggestionTypes.APP_INSTALL) },
                packageName = packageName,
                foregroundAtReceive = foregroundAtReceive,
            )
        if (!allowed) return
        val launch = packageManager.getLaunchIntentForPackage(packageName) ?: return
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            val label = packageManager.getApplicationLabel(
                packageManager.getApplicationInfo(packageName, 0),
            )
            val icon = packageManager.getApplicationIcon(packageName)
            host.showSuggestion(
                ImmediateSuggestionController.Suggestion(
                    ImmediateSuggestionTypes.APP_INSTALL, packageName,
                    MaterialSuggestionIcon(MaterialSuggestionIcon.INSTALL), icon,
                    "打开新应用", "“" + label + "”已安装完成",
                    { apps.startActivity(launch) }, ImmediateSuggestionTypes.FIXED_TIMEOUT_SECONDS,
                ),
            )
        } catch (error: Throwable) {
            host.logSuggestion("installed app suggestion failed for " + packageName, error)
        }
    }

    private companion object {
        /** 收到安装广播到弹出建议的延时（毫秒）。 */
        const val INSTALLED_APP_SUGGESTION_DELAY_MS = 1_500L
    }
}

/**
 * 即时建议共用的应用解析与启动：按 Intent 找到目标应用、把 Intent 包装成建议气泡、启动 Activity。
 *
 * 「耳机音乐」「应用安装」「复制内容」「保存文件」四个场景共用。是否弹出由各场景与
 * logic/ImmediateSuggestionTriggerRules 决定；本类只读取宿主的应用信息并执行启动。
 *
 * @param host 即时建议控制器的宿主接口：展示建议、记录日志。
 * @param packageManager 与控制器共用同一个实例。
 */
internal class ImmediateSuggestionAppLaunch(
    private val context: Context,
    private val host: ImmediateSuggestionController.Host,
    private val packageManager: PackageManager,
) {
    /** 启动建议对应的应用；启动失败只记录日志，点击建议气泡不能让宿主进程崩溃。 */
    fun startActivity(intent: Intent) {
        try {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (error: Throwable) {
            host.logSuggestion("suggestion activity launch failed: " + intent, error)
        }
    }

    /**
     * 把一条 Intent 包装成建议气泡。
     * 来源包与图标取自解析出的目标应用；解析不到目标时来源包为 [context] 的包名。
     */
    fun showIntentSuggestion(
        id: String,
        intent: Intent,
        title: String,
        body: String,
        timeoutSeconds: Int,
        iconKind: Int,
    ) {
        val target: ResolveInfo? =
            packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
        val targetInfo = target?.activityInfo
        var appIcon: Drawable? = null
        var sourcePackage = context.packageName
        if (target != null && targetInfo != null) {
            sourcePackage = targetInfo.packageName
            appIcon = target.loadIcon(packageManager)
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        host.showSuggestion(
            ImmediateSuggestionController.Suggestion(
                id, sourcePackage,
                MaterialSuggestionIcon(iconKind), appIcon,
                title, body, { startActivity(intent) }, timeoutSeconds,
            ),
        )
    }

    /** 能处理该 Intent 的第一个应用，排除指定包名；没有则返回 null。 */
    fun firstLaunchTarget(intent: Intent, excludedPackage: String?): ResolveInfo? {
        val targets = packageManager.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
        for (target in targets) {
            val activityInfo = target.activityInfo ?: continue
            if (activityInfo.packageName != excludedPackage) return target
        }
        return null
    }

    /** 名单中第一个装有启动入口的应用，排除指定包名；都没有则返回 null。 */
    fun firstInstalledPackage(packages: Array<String>, excludedPackage: String?): String? {
        for (packageName in packages) {
            if (packageName == excludedPackage) continue
            try {
                if (packageManager.getLaunchIntentForPackage(packageName) != null) {
                    return packageName
                }
            } catch (ignored: Throwable) {
            }
        }
        return null
    }

    /** 应用是否已安装；空包名按未安装处理。 */
    fun isInstalled(packageName: String?): Boolean {
        val name = packageName ?: return false
        if (name.isEmpty()) return false
        return try {
            packageManager.getApplicationInfo(name, 0)
            true
        } catch (ignored: Throwable) {
            false
        }
    }
}

/**
 * 「耳机音乐」场景：耳机接入且没有音乐在播放时，建议打开音乐应用；耳机全部移除时撤回。
 *
 * 触发与撤回条件在 logic/ImmediateSuggestionTriggerRules；本类只注册音频设备回调、读取音频设备表、
 * 解析音乐应用并展示建议。
 *
 * @param host 即时建议控制器的宿主接口：读开关与前台应用、展示与撤回建议、记录日志。
 * @param handler 主线程 Handler：回调注册与延时投递共用同一个实例。
 * @param audioManager 宿主的音频服务；取不到时不注册回调，建议也不弹出。
 * @param packageManager 与控制器共用同一个实例。
 * @param apps 音乐应用的解析与启动入口。
 */
internal class ImmediateSuggestionHeadsetMusic(
    private val context: Context,
    private val host: ImmediateSuggestionController.Host,
    private val handler: Handler,
    audioManager: AudioManager?,
    private val packageManager: PackageManager,
    private val apps: ImmediateSuggestionAppLaunch,
) {
    private val audio: AudioManager? = audioManager

    val audioDeviceCallback: AudioDeviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<AudioDeviceInfo>) {
            // 一次接入事件只安排一条建议：新接入的设备里有耳机即延时弹出。
            if (ImmediateSuggestionTriggerRules.containsHeadsetType(addedDevices.map { it.type }, HEADSET_TYPES)) {
                handler.postDelayed({ suggestMusicApp() }, HEADSET_SUGGESTION_DELAY_MS)
            }
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<AudioDeviceInfo>) {
            if (ImmediateSuggestionTriggerRules.musicSuggestionRevoked(hasConnectedHeadset())) {
                host.dismissSuggestion(ImmediateSuggestionTypes.MUSIC)
            }
        }
    }

    /** 注册音频设备回调；注册失败只记录日志，不影响其它场景的注册。 */
    fun register() {
        try {
            audio?.registerAudioDeviceCallback(audioDeviceCallback, handler)
        } catch (error: Throwable) {
            host.logSuggestion("audio device callback registration failed", error)
        }
    }

    /** 当前是否有耳机连接；读取音频设备表失败按没有耳机处理。 */
    private fun hasConnectedHeadset(): Boolean {
        val audio = audio ?: return false
        try {
            return ImmediateSuggestionTriggerRules.containsHeadsetType(
                audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).map { it.type },
                HEADSET_TYPES,
            )
        } catch (ignored: Throwable) {
        }
        return false
    }

    /**
     * 解析并弹出音乐应用建议：优先取系统「音乐」分类里除前台应用外的第一个应用，
     * 没有时退回常用音乐应用名单。
     */
    private fun suggestMusicApp() {
        val audioService = audio
        val allowed =
            ImmediateSuggestionTriggerRules.musicSuggestionAllowed(
                isEnabled = { host.isSuggestionEnabled(ImmediateSuggestionTypes.MUSIC) },
                hasAudioService = audioService != null,
                isMusicActive = { audioService?.isMusicActive == true },
                headsetConnected = { hasConnectedHeadset() },
            )
        if (!allowed) return
        val musicIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_MUSIC)
        val target = apps.firstLaunchTarget(musicIntent, host.getForegroundPackage())
        val targetInfo = target?.activityInfo
        val launch: Intent
        val packageName: String
        val label: String
        val icon: Drawable?
        if (target != null && targetInfo != null) {
            packageName = targetInfo.packageName
            launch = Intent(musicIntent)
                .setClassName(packageName, targetInfo.name)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            label = "${target.loadLabel(packageManager)}"
            icon = target.loadIcon(packageManager)
        } else {
            packageName = apps.firstInstalledPackage(MUSIC_PACKAGES, host.getForegroundPackage()) ?: return
            launch = packageManager.getLaunchIntentForPackage(packageName) ?: return
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            var resolvedLabel: String? = null
            var resolvedIcon: Drawable? = null
            try {
                val applicationInfo = packageManager.getApplicationInfo(packageName, 0)
                val applicationLabel = "${packageManager.getApplicationLabel(applicationInfo)}"
                val applicationIcon = packageManager.getApplicationIcon(packageName)
                resolvedLabel = applicationLabel
                resolvedIcon = applicationIcon
            } catch (ignored: Throwable) {
                // 读不到包信息时退回通用文案与系统播放图标。
            }
            label = resolvedLabel ?: "音乐"
            icon = resolvedIcon ?: context.getDrawable(android.R.drawable.ic_media_play)
        }
        host.showSuggestion(
            ImmediateSuggestionController.Suggestion(
                ImmediateSuggestionTypes.MUSIC, packageName,
                MaterialSuggestionIcon(MaterialSuggestionIcon.MUSIC), icon,
                "打开" + label, "已连接耳机，点击开始播放音乐",
                { apps.startActivity(launch) }, ImmediateSuggestionTypes.FIXED_TIMEOUT_SECONDS,
            ),
        )
    }

    private companion object {
        /** 耳机接入后到弹出建议的延时（毫秒）。 */
        const val HEADSET_SUGGESTION_DELAY_MS = 600L

        /** 常用音乐应用，按优先级排列；系统「音乐」分类里没有可选应用时使用。 */
        val MUSIC_PACKAGES = arrayOf(
            "com.heytap.music", "com.oplus.music", "com.netease.cloudmusic",
            "com.tencent.qqmusic", "com.kugou.android",
            "com.google.android.apps.youtube.music", "com.spotify.music",
        )

        /** 计入「耳机」的音频设备类型。 */
        val HEADSET_TYPES: Set<Int> = HashSet(
            listOf(
                AudioDeviceInfo.TYPE_WIRED_HEADSET,
                AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
                AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
                AudioDeviceInfo.TYPE_USB_HEADSET,
                AudioDeviceInfo.TYPE_BLE_HEADSET,
            ),
        )
    }
}

/**
 * 「打开手电」场景：手电筒持续开启时弹出关闭入口，最后一个摄像头关灯时撤回。
 *
 * 触发条件在 logic/ImmediateSuggestionTriggerRules.torchSuggestionAllowed，计时与撤回条件在
 * logic/ImmediateSuggestionTorchState；本类只注册手电筒状态回调、在主线程延时投递并执行关灯。
 *
 * @param host 即时建议控制器的宿主接口：读开关与前台应用、展示与撤回建议、记录日志。
 * @param handler 主线程 Handler：回调注册与延时投递共用同一个实例，撤销延时按回调对象身份进行。
 * @param cameraManager 宿主的手电筒服务；取不到时不注册回调，关灯动作也不执行。
 */
internal class ImmediateSuggestionTorch(
    private val context: Context,
    private val host: ImmediateSuggestionController.Host,
    private val handler: Handler,
    cameraManager: CameraManager?,
) {
    private val cameras: CameraManager? = cameraManager
    private val state = ImmediateSuggestionTorchState()

    /** 稳定对象：手电筒延时回调要按身份 removeCallbacks。 */
    private val suggestionAction = Runnable { showSuggestionIfNeeded() }

    private val torchCallback: CameraManager.TorchCallback = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
            when (state.onTorchModeChanged(cameraId, enabled)) {
                ImmediateSuggestionTorchStep.ScheduleSuggestion -> {
                    handler.removeCallbacks(suggestionAction)
                    handler.postDelayed(suggestionAction, TORCH_DELAY_MS)
                }

                ImmediateSuggestionTorchStep.DismissSuggestion -> {
                    handler.removeCallbacks(suggestionAction)
                    host.dismissSuggestion(ImmediateSuggestionTypes.FLASHLIGHT)
                }

                ImmediateSuggestionTorchStep.Unchanged -> Unit
            }
        }
    }

    /** 注册手电筒状态回调；注册失败只记录日志，不影响其它场景的注册。 */
    fun register() {
        try {
            cameras?.registerTorchCallback(torchCallback, handler)
        } catch (error: Throwable) {
            host.logSuggestion("torch callback registration failed", error)
        }
    }

    private fun showSuggestionIfNeeded() {
        val allowed =
            ImmediateSuggestionTriggerRules.torchSuggestionAllowed(
                isEnabled = { host.isSuggestionEnabled(ImmediateSuggestionTypes.FLASHLIGHT) },
                torchActive = { state.activeCameraIds.isNotEmpty() },
                foregroundPackage = { host.getForegroundPackage() },
            )
        if (!allowed) return
        val icon: Drawable = MaterialSuggestionIcon(MaterialSuggestionIcon.FLASHLIGHT)
        host.showSuggestion(
            ImmediateSuggestionController.Suggestion(
                ImmediateSuggestionTypes.FLASHLIGHT, context.packageName, icon, null,
                "关闭手电筒", "手电筒已持续开启，点击立即关闭",
                // 手电筒持续开启期间气泡常驻：仅在关灯（或用户关闭）时收回。
                { turnOffTorch() }, ImmediateSuggestionTypes.KEEP_UNTIL_DISMISSED,
            ),
        )
    }

    /** 关闭所有仍处于手电筒开启状态的摄像头；单个摄像头失败只记录日志，其余摄像头继续关闭。 */
    private fun turnOffTorch() {
        val cameras = cameras ?: return
        for (cameraId in HashSet(state.activeCameraIds)) {
            try {
                cameras.setTorchMode(cameraId, false)
            } catch (error: Throwable) {
                host.logSuggestion("unable to turn off torch " + cameraId, error)
            }
        }
    }

    private companion object {
        /** 手电筒开启后到弹出建议的延时（毫秒）。 */
        const val TORCH_DELAY_MS = 5_000L
    }
}

/**
 * 即时建议用的 24dp 紧凑 Material 风格字形。
 *
 * 形状坐标固定在 24×24 的坐标系里，绘制时按 bounds 的最小边等比缩放并居中；
 * 颜色、路径、1.9f 描边与原实现逐项一致。
 */
internal class MaterialSuggestionIcon(val kind: Int) : Drawable() {
    companion object {
        const val FLASHLIGHT = 1
        const val MUSIC = 2
        const val INSTALL = 3
        const val LINK = 4
        const val PACKAGE = 5
        const val LOCATION = 6
        const val KEEP_AWAKE = 7
        const val PHONE = 8
        const val SEARCH = 9
        const val FILE = 10
        const val TRANSLATE = 11

        /** 字形设计坐标系的边长。 */
        private const val GLYPH_SIZE = 24f

        /** 淡色圆底半径。 */
        private const val BACKGROUND_RADIUS = 11.25f

        /** 描边宽度。 */
        private const val STROKE_WIDTH = 1.9f

        /** 圆底透明度系数（相对字形颜色）。 */
        private const val BACKGROUND_ALPHA = 0.16f

        /** 无固有尺寸：原实现继承 Drawable 的默认值，尺寸只由 bounds 决定。 */
        private const val NO_INTRINSIC_SIZE = -1

        private fun colorFor(kind: Int): Int = when (kind) {
            FLASHLIGHT -> Color.rgb(245, 166, 35)
            MUSIC -> Color.rgb(0, 150, 136)
            INSTALL -> Color.rgb(30, 136, 229)
            PACKAGE -> Color.rgb(239, 108, 0)
            LOCATION -> Color.rgb(229, 57, 53)
            KEEP_AWAKE -> Color.rgb(255, 179, 0)
            PHONE -> Color.rgb(67, 160, 71)
            SEARCH -> Color.rgb(94, 53, 177)
            LINK -> Color.rgb(25, 118, 210)
            FILE -> Color.rgb(0, 121, 107)
            TRANSLATE -> Color.rgb(0, 172, 193)
            else -> Color.rgb(25, 118, 210)
        }

        private fun withAlpha(color: Int, alpha: Int): Int =
            Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color))
    }

    private val color: Int = colorFor(kind)
    private val backgroundPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()

    /** Java 侧字段名就是 alpha；这里改名，避开与 Drawable 的 setAlpha/getAlpha JVM 签名冲突。 */
    private var glyphAlpha = 255

    init {
        strokePaint.style = Paint.Style.STROKE
        strokePaint.strokeWidth = STROKE_WIDTH
        strokePaint.strokeCap = Paint.Cap.ROUND
        strokePaint.strokeJoin = Paint.Join.ROUND
        fillPaint.style = Paint.Style.FILL
    }

    override fun draw(canvas: Canvas) {
        val bounds = this.bounds
        if (bounds.isEmpty) return
        val scale = minOf(bounds.width(), bounds.height()) / GLYPH_SIZE
        val left = bounds.centerX() - 12f * scale
        val top = bounds.centerY() - 12f * scale
        val checkpoint = canvas.save()
        canvas.translate(left, top)
        canvas.scale(scale, scale)

        backgroundPaint.color = withAlpha(color, Math.round(glyphAlpha * BACKGROUND_ALPHA))
        strokePaint.color = withAlpha(color, glyphAlpha)
        fillPaint.color = withAlpha(color, glyphAlpha)
        canvas.drawCircle(12f, 12f, BACKGROUND_RADIUS, backgroundPaint)

        when (kind) {
            FLASHLIGHT -> drawFlashlight(canvas)
            MUSIC -> drawMusic(canvas)
            INSTALL -> drawInstall(canvas)
            PACKAGE -> drawPackage(canvas)
            LOCATION -> drawLocation(canvas)
            KEEP_AWAKE -> drawKeepAwake(canvas)
            PHONE -> drawPhone(canvas)
            SEARCH -> drawSearch(canvas)
            FILE -> drawFile(canvas)
            TRANSLATE -> drawTranslate(canvas)
            LINK -> drawLink(canvas)
            else -> drawLink(canvas)
        }
        canvas.restoreToCount(checkpoint)
    }

    private fun drawFlashlight(canvas: Canvas) {
        path.reset()
        path.moveTo(8.2f, 5.4f)
        path.lineTo(15.8f, 5.4f)
        path.lineTo(14.6f, 9.1f)
        path.lineTo(14.6f, 18.3f)
        path.quadTo(14.6f, 19.2f, 13.7f, 19.2f)
        path.lineTo(10.3f, 19.2f)
        path.quadTo(9.4f, 19.2f, 9.4f, 18.3f)
        path.lineTo(9.4f, 9.1f)
        path.close()
        canvas.drawPath(path, strokePaint)
        canvas.drawLine(9.4f, 9.1f, 14.6f, 9.1f, strokePaint)
    }

    private fun drawMusic(canvas: Canvas) {
        canvas.drawLine(10f, 7f, 17f, 5.5f, strokePaint)
        canvas.drawLine(10f, 7f, 10f, 16.1f, strokePaint)
        canvas.drawLine(17f, 5.5f, 17f, 14.4f, strokePaint)
        canvas.drawOval(RectF(6.3f, 15f, 10.1f, 18.2f), fillPaint)
        canvas.drawOval(RectF(13.3f, 13.3f, 17.1f, 16.5f), fillPaint)
    }

    private fun drawInstall(canvas: Canvas) {
        canvas.drawRoundRect(RectF(5.3f, 5.3f, 18.7f, 18.7f), 2.2f, 2.2f, strokePaint)
        canvas.drawLine(12f, 7.7f, 12f, 14f, strokePaint)
        canvas.drawLine(9.6f, 11.7f, 12f, 14.1f, strokePaint)
        canvas.drawLine(14.4f, 11.7f, 12f, 14.1f, strokePaint)
        canvas.drawLine(9.1f, 16.3f, 14.9f, 16.3f, strokePaint)
    }

    private fun drawLink(canvas: Canvas) {
        path.reset()
        path.moveTo(10.4f, 14.9f)
        path.lineTo(8.9f, 16.4f)
        path.cubicTo(7.5f, 17.8f, 5.3f, 17.8f, 3.9f, 16.4f)
        path.cubicTo(2.5f, 15f, 2.5f, 12.8f, 3.9f, 11.4f)
        path.lineTo(6.3f, 9f)
        path.cubicTo(7.7f, 7.6f, 9.9f, 7.6f, 11.3f, 9f)
        canvas.drawPath(path, strokePaint)
        path.reset()
        path.moveTo(13.6f, 9.1f)
        path.lineTo(15.1f, 7.6f)
        path.cubicTo(16.5f, 6.2f, 18.7f, 6.2f, 20.1f, 7.6f)
        path.cubicTo(21.5f, 9f, 21.5f, 11.2f, 20.1f, 12.6f)
        path.lineTo(17.7f, 15f)
        path.cubicTo(16.3f, 16.4f, 14.1f, 16.4f, 12.7f, 15f)
        canvas.drawPath(path, strokePaint)
        canvas.drawLine(8.7f, 12f, 15.3f, 12f, strokePaint)
    }

    private fun drawPackage(canvas: Canvas) {
        path.reset()
        path.moveTo(5.2f, 8.1f)
        path.lineTo(12f, 4.6f)
        path.lineTo(18.8f, 8.1f)
        path.lineTo(18.8f, 16f)
        path.lineTo(12f, 19.4f)
        path.lineTo(5.2f, 16f)
        path.close()
        canvas.drawPath(path, strokePaint)
        canvas.drawLine(5.5f, 8.2f, 12f, 11.5f, strokePaint)
        canvas.drawLine(18.5f, 8.2f, 12f, 11.5f, strokePaint)
        canvas.drawLine(12f, 11.5f, 12f, 19f, strokePaint)
        canvas.drawLine(8.5f, 6.4f, 15.3f, 9.9f, strokePaint)
    }

    private fun drawLocation(canvas: Canvas) {
        path.reset()
        path.moveTo(12f, 20f)
        path.cubicTo(10.6f, 18.2f, 6.6f, 14.2f, 6.6f, 10.5f)
        path.cubicTo(6.6f, 7.5f, 9f, 5.2f, 12f, 5.2f)
        path.cubicTo(15f, 5.2f, 17.4f, 7.5f, 17.4f, 10.5f)
        path.cubicTo(17.4f, 14.2f, 13.4f, 18.2f, 12f, 20f)
        path.close()
        canvas.drawPath(path, strokePaint)
        canvas.drawCircle(12f, 10.5f, 2f, strokePaint)
    }

    private fun drawKeepAwake(canvas: Canvas) {
        canvas.drawCircle(12f, 12f, 3.8f, strokePaint)
        for (i in 0 until 8) {
            val angle = Math.toRadians(i * 45.0)
            val x1 = 12f + Math.cos(angle).toFloat() * 6.1f
            val y1 = 12f + Math.sin(angle).toFloat() * 6.1f
            val x2 = 12f + Math.cos(angle).toFloat() * 8.1f
            val y2 = 12f + Math.sin(angle).toFloat() * 8.1f
            canvas.drawLine(x1, y1, x2, y2, strokePaint)
        }
    }

    /** Material「call」听筒，实心。 */
    private fun drawPhone(canvas: Canvas) {
        path.reset()
        path.moveTo(6.62f, 10.79f)
        path.cubicTo(8.06f, 13.62f, 10.38f, 15.93f, 13.21f, 17.38f)
        path.lineTo(15.41f, 15.18f)
        path.cubicTo(15.68f, 14.91f, 16.08f, 14.82f, 16.43f, 14.94f)
        path.cubicTo(17.55f, 15.31f, 18.76f, 15.51f, 20f, 15.51f)
        path.cubicTo(20.55f, 15.51f, 21f, 15.96f, 21f, 16.51f)
        path.lineTo(21f, 20f)
        path.cubicTo(21f, 20.55f, 20.55f, 21f, 20f, 21f)
        path.cubicTo(10.61f, 21f, 3f, 13.39f, 3f, 4f)
        path.cubicTo(3f, 3.45f, 3.45f, 3f, 4f, 3f)
        path.lineTo(7.5f, 3f)
        path.cubicTo(8.05f, 3f, 8.5f, 3.45f, 8.5f, 4f)
        path.cubicTo(8.5f, 5.25f, 8.7f, 6.45f, 9.07f, 7.57f)
        path.cubicTo(9.18f, 7.92f, 9.1f, 8.31f, 8.82f, 8.59f)
        path.close()
        canvas.drawPath(path, fillPaint)
    }

    /** Material「search」放大镜。 */
    private fun drawSearch(canvas: Canvas) {
        canvas.drawCircle(10.5f, 10.5f, 5.2f, strokePaint)
        canvas.drawLine(14.4f, 14.4f, 19.2f, 19.2f, strokePaint)
    }

    /** Material「translate」：拉丁字母 A 与汉字「文」并置。 */
    private fun drawTranslate(canvas: Canvas) {
        path.reset()
        path.moveTo(6.6f, 18.8f)
        path.lineTo(9.5f, 7f)
        path.lineTo(12.4f, 18.8f)
        canvas.drawPath(path, strokePaint)
        canvas.drawLine(7.5f, 15.2f, 11.5f, 15.2f, strokePaint)
        // 「文」：点、横、撇捺各一笔。
        canvas.drawLine(17.4f, 9.6f, 17.4f, 10.8f, strokePaint)
        canvas.drawLine(14.9f, 12.2f, 19.9f, 12.2f, strokePaint)
        canvas.drawLine(15.2f, 18.8f, 19.6f, 13.4f, strokePaint)
        canvas.drawLine(19.6f, 18.8f, 15.2f, 13.4f, strokePaint)
    }

    /** 文档：折角纸张，对应保存文件建议。 */
    private fun drawFile(canvas: Canvas) {
        path.reset()
        path.moveTo(6.6f, 4.8f)
        path.lineTo(13.4f, 4.8f)
        path.lineTo(17.4f, 8.8f)
        path.lineTo(17.4f, 19.2f)
        path.lineTo(6.6f, 19.2f)
        path.close()
        canvas.drawPath(path, strokePaint)
        canvas.drawLine(13.4f, 4.8f, 13.4f, 8.8f, strokePaint)
        canvas.drawLine(13.4f, 8.8f, 17.4f, 8.8f, strokePaint)
        canvas.drawLine(9.1f, 12.6f, 14.9f, 12.6f, strokePaint)
        canvas.drawLine(9.1f, 15.3f, 13.2f, 15.3f, strokePaint)
    }

    override fun setAlpha(alpha: Int) {
        glyphAlpha = alpha.coerceIn(0, 255)
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        strokePaint.colorFilter = colorFilter
        fillPaint.colorFilter = colorFilter
        backgroundPaint.colorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Drawable")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT

    override fun getIntrinsicWidth(): Int = NO_INTRINSIC_SIZE

    override fun getIntrinsicHeight(): Int = NO_INTRINSIC_SIZE
}

/**
 * 文件类型图标：一个与气泡同形的实色圆盘，中间写类型缩写（TXT、PDF、ZIP……）。
 *
 * 圆盘铺满气泡的圆形裁剪区，与气泡的原型契合；缩写与主色来自
 * logic/ImmediateSuggestionFileSaveThumbnail.iconSpecOf 的类型表。
 * 圆盘画在 24×24 的坐标系里，绘制时按 bounds 的最小边等比缩放并居中，与 [MaterialSuggestionIcon] 同一套约定。
 *
 * @param label 类型缩写，已限制在 5 个字符以内。
 * @param argb 圆盘主色（ARGB）。
 */
internal class FileTypeIconDrawable(
    private val label: String,
    argb: Long,
) : Drawable() {
    private val diskColor = argb.toInt()
    private val diskPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.DEFAULT_BOLD
            textAlign = Paint.Align.CENTER
        }

    /** Java 侧字段名就是 alpha；这里改名，避开与 Drawable 的 setAlpha/getAlpha JVM 签名冲突。 */
    private var glyphAlpha = 255

    override fun draw(canvas: Canvas) {
        val bounds = this.bounds
        if (bounds.isEmpty) return
        val scale = minOf(bounds.width(), bounds.height()) / GLYPH_SIZE
        val checkpoint = canvas.save()
        canvas.translate(bounds.centerX() - 12f * scale, bounds.centerY() - 12f * scale)
        canvas.scale(scale, scale)

        diskPaint.color = withAlpha(diskColor, glyphAlpha)
        textPaint.color = withAlpha(Color.WHITE, glyphAlpha)

        // 圆盘半径与气泡的圆形裁剪半径一致，铺满整个气泡。
        canvas.drawCircle(GLYPH_SIZE / 2f, GLYPH_SIZE / 2f, DISK_RADIUS, diskPaint)

        // 缩写居中；过宽时按圆盘内可用宽度缩小字号。
        textPaint.textSize = textSizeFor(label)
        canvas.drawText(label, GLYPH_SIZE / 2f, TEXT_CENTER_Y + textPaint.textSize * 0.36f, textPaint)
        canvas.restoreToCount(checkpoint)
    }

    /** 按字符数取基础字号，再保证宽度不超过 [TEXT_MAX_WIDTH]。 */
    private fun textSizeFor(text: String): Float {
        var size =
            when (text.length) {
                1, 2 -> 9.2f
                3 -> 8.0f
                4 -> 6.6f
                else -> 5.6f
            }
        textPaint.textSize = size
        val width = textPaint.measureText(text)
        if (width > TEXT_MAX_WIDTH) size *= TEXT_MAX_WIDTH / width
        return size
    }

    override fun setAlpha(alpha: Int) {
        glyphAlpha = alpha.coerceIn(0, 255)
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        diskPaint.colorFilter = colorFilter
        textPaint.colorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Drawable")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT

    override fun getIntrinsicWidth(): Int = NO_INTRINSIC_SIZE

    override fun getIntrinsicHeight(): Int = NO_INTRINSIC_SIZE

    private fun withAlpha(color: Int, alpha: Int): Int =
        Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color))

    private companion object {
        /** 字形设计坐标系的边长。 */
        private const val GLYPH_SIZE = 24f

        /** 圆盘半径：与气泡渲染时的圆形裁剪半径一致（24 坐标系的一半）。 */
        private const val DISK_RADIUS = 12f

        /** 缩写的垂直中心：比几何中心略低，视觉上居中。 */
        private const val TEXT_CENTER_Y = 12.4f

        /** 缩写的最大宽度（圆盘直径减去两侧留白）。 */
        private const val TEXT_MAX_WIDTH = 17f

        /** 无固有尺寸：尺寸只由 bounds 决定。 */
        private const val NO_INTRINSIC_SIZE = -1
    }
}

/**
 * 剪贴板建议的入口：类别常量、结果类型，以及对分类规则与剪贴板读取的转发。
 *
 * 注入在 SystemUI 的进程（负责弹出气泡通知）与 system_server 的剪贴板钩子共用这一处入口，
 * 两条来路对同一段剪贴板文本得到相同的分类结果；钩子只转发分类出的可执行条目，不转发整段剪贴板文本。
 *
 * 本对象不含判断：分类规则、正则与阈值在 logic/ 的 Clipboard* 规则文件里，入口是 [ClipboardClassifyRules]；
 * 读取 ClipData 在 [ClipboardClipReader]。类别常量与 [Result] 的名称、数值保持不变，
 * 气泡通知一侧与跨进程广播都按它们工作。
 */
internal object ClipboardClassifier {
    const val KIND_PHONE = ClipboardKinds.PHONE
    const val KIND_EXPRESS = ClipboardKinds.EXPRESS
    const val KIND_LINK = ClipboardKinds.LINK
    const val KIND_SHOPPING = ClipboardKinds.SHOPPING
    const val KIND_APP_LINK = ClipboardKinds.APP_LINK
    const val KIND_ADDRESS = ClipboardKinds.ADDRESS
    const val KIND_COORDINATES = ClipboardKinds.COORDINATES
    const val KIND_SEARCH = ClipboardKinds.SEARCH
    const val KIND_TRANSLATE = ClipboardKinds.TRANSLATE

    /** 一次复制最多给出这么多条建议气泡。 */
    const val MAX_RESULTS = ClipboardKinds.MAX_RESULTS

    /** 建议类型的稳定标签，用于建议 id 与日志（如 `clipboard:phone`）。 */
    fun kindTag(kind: Int): String = ClipboardKinds.tagOf(kind)

    data class Result(
        val kind: Int,
        /** 规整后的载荷：可拨号码、URL、app 深链、快递单号或地址。 */
        val value: String,
        /** 原始剪贴板文本（已截短），用作气泡正文。 */
        val display: String,
        /** 按域名或 scheme 猜出的包名，可能为空。 */
        val appPackage: String?,
    )

    /**
     * 文件 / 图片 / URI 的复制不是可执行文本；判定见 [ClipboardPayloadRules.isFileOrUriPayload]。
     * system_server 钩子与 SystemUI 监听共用这一处判定。
     */
    fun isFileOrUriPayload(text: String?): Boolean =
        ClipboardPayloadRules.isFileOrUriPayload(text)

    /** 剪贴板里参与分类的文本；读取见 [ClipboardClipReader.textOf]。 */
    fun textOf(clip: ClipData?, context: Context): String =
        ClipboardClipReader.textOf(clip, context)

    /** 剪贴板条目本身就是一条 URI（复制文件 / 图片）时为真。 */
    fun isUriClip(clip: ClipData?): Boolean = ClipboardClipReader.isUriClip(clip)

    /** 文本里所有可执行条目，按优先级排序且不重复；判定见 [ClipboardClassifyRules.classifyAll]。 */
    fun classifyAll(text: String?): List<Result> =
        ClipboardClassifyRules.classifyAll(text).map {
            Result(it.kind, it.value, it.display, it.appPackage)
        }

    /** URL 的域名：转小写并去掉 scheme、端口、路径与查询串；为空时返回 null。 */
    internal fun hostOf(url: String?): String? = ClipboardLinkRules.hostOf(url)
}

/**
 * 剪贴板内容的读取：判断条目是否为 URI，并把各条目转成参与分类的文本。
 *
 * 本对象只读取 ClipData，不做分类判断：条目的合并规则在 logic/ClipboardPayloadRules，
 * 分类规则经 [ClipboardClassifier] 调用。system_server 的剪贴板钩子与 SystemUI 的即时建议监听
 * 共用这一处读取。
 */
internal object ClipboardClipReader {
    /** 任一条目本身是 URI（复制文件 / 图片）时返回 true：这类内容不是可执行文本，调用方直接忽略。 */
    fun isUriClip(clip: ClipData?): Boolean {
        if (clip == null || clip.itemCount == 0) return false
        for (index in 0 until clip.itemCount) {
            if (clip.getItemAt(index).uri != null) return true
        }
        return false
    }

    /**
     * 剪贴板里参与分类的文本。
     *
     * 每个条目经 `coerceToText` 转成文本，单个条目读取失败时按空文本处理；
     * 条目的合并规则见 [ClipboardPayloadRules.textOf]。
     */
    fun textOf(clip: ClipData?, context: Context): String {
        if (clip == null || clip.itemCount == 0) return ""
        return ClipboardPayloadRules.textOf(clip.itemCount) { index ->
            runCatching { clip.getItemAt(index).coerceToText(context)?.toString() }
                .getOrNull()
        }
    }
}

/**
 * 「复制内容」场景：读取剪贴板文本、整批去重，并按类目逐条生成建议气泡。
 *
 * 结果有两条来路：system_server 的剪贴板钩子经广播送达一批结果（[showClassifiedSuggestions]），
 * 本进程的剪贴板监听自行分类（[inspectClipboard]）。两条来路共用同一个分类器与同一个去重窗口，
 * 因此同一次复制只弹一批。触发与去重判定在 logic/ImmediateSuggestion*；本类负责读取剪贴板、
 * 解析打开目标并展示。
 *
 * @param host 即时建议控制器的宿主接口：读开关、展示建议、记录日志。
 * @param handler 主线程 Handler：让位给原生剪贴板浮层的建议经它延时投递。
 * @param clipboardManager 宿主的剪贴板服务；取不到时不注册监听，本进程来路不产生建议。
 * @param packageManager 与控制器共用同一个实例。
 * @param apps 建议对应应用的解析与启动入口。
 * @param linkTargets 链接类目打开目标的解析入口。
 */
internal class ImmediateSuggestionClipboard(
    private val context: Context,
    private val host: ImmediateSuggestionController.Host,
    private val handler: Handler,
    clipboardManager: ClipboardManager?,
    private val packageManager: PackageManager,
    private val apps: ImmediateSuggestionAppLaunch,
    private val linkTargets: ImmediateSuggestionLinkTargets,
) {
    private val clipboardService: ClipboardManager? = clipboardManager
    private val dedupe = ImmediateSuggestionClipboardDedupe(SystemClock::elapsedRealtime)
    private var lastClipboardText: String? = null
    private var pendingClipboardFallback: Runnable? = null

    /** 剪贴板主条目变化即检查一次；是否弹出由 [inspectClipboard] 按设置与内容判定。 */
    val clipboardListener: ClipboardManager.OnPrimaryClipChangedListener =
        ClipboardManager.OnPrimaryClipChangedListener { inspectClipboard() }

    /** 注册剪贴板监听；注册失败只记录日志，不影响其它场景的注册。 */
    fun register() {
        try {
            clipboardService?.addPrimaryClipChangedListener(clipboardListener)
        } catch (error: Throwable) {
            host.logSuggestion("clipboard listener registration failed", error)
        }
    }

    /** 一批剪贴板结果的去重签名；协调器在两条来路上共用。 */
    fun signature(results: List<ClipboardClassifier.Result>): String =
        ImmediateSuggestionClipboardRules.signatureOf(clipItems(results))

    /** 这一批是不是刚刚已经弹过（两条来路共用同一时间窗）。 */
    fun isDuplicate(signature: String): Boolean = dedupe.isDuplicate(signature)

    private fun clipItems(results: List<ClipboardClassifier.Result>): List<ImmediateSuggestionClipItem> =
        results.map { ImmediateSuggestionClipItem(it.kind, it.value) }

    /**
     * 一次复制的全部结果：整批去重后逐条建气泡。
     *
     * 每条结果的建议 id 不同（clipboard:link:1、clipboard:link:2…），
     * 因此它们在气泡队列中并列存在，而非后一条覆盖前一条；
     * 复制三个链接即产生三条建议气泡。
     *
     * @return 是否真的弹了；false 表示这一次复制已经由另一条来路弹过，或没有可展示的结果。
     */
    fun showClassifiedSuggestions(results: List<ClipboardClassifier.Result>): Boolean {
        if (!host.isSuggestionEnabled(ImmediateSuggestionTypes.CLIPBOARD)) return false
        val items = results.filter { it.value.isNotEmpty() }
        if (items.isEmpty()) return false
        val batchSignature = signature(items)
        if (dedupe.isDuplicate(batchSignature)) {
            host.logSuggestion("clipboard: duplicate ignored", null)
            return false
        }
        dedupe.markShown(batchSignature)
        val ids = ImmediateSuggestionClipboardRules.suggestionIds(clipItems(items)) {
            ClipboardClassifier.kindTag(it)
        }
        // 气泡队列是「后进在前」：逆序入队，第一条结果才会留在队首。
        for (index in items.indices.reversed()) {
            showClassifiedSuggestion(ids[index], items[index])
        }
        return true
    }

    /**
     * 构建一条剪贴板建议气泡。
     *
     * 本进程的剪贴板监听与 system_server 侧的剪贴板钩子都经由本方法，保证两条来路行为一致。
     * 去重在上层按整批做（[showClassifiedSuggestions]），本方法只负责展示：同一次复制中的多条结果各自弹出。
     */
    fun showClassifiedSuggestion(suggestionId: String, result: ClipboardClassifier.Result) {
        if (result.value.isEmpty()) return
        if (!host.isSuggestionEnabled(ImmediateSuggestionTypes.CLIPBOARD)) return
        val id = ImmediateSuggestionTriggerRules.suggestionId(suggestionId)
        host.logSuggestion("clipboard suggestion: " + ClipboardClassifier.kindTag(result.kind), null)
        when (result.kind) {
            ClipboardClassifier.KIND_PHONE -> showPhoneSuggestion(id, result.value)

            ClipboardClassifier.KIND_EXPRESS -> showExpressSuggestion(id, result.value)

            ClipboardClassifier.KIND_ADDRESS -> showAddressSuggestion(id, result.value)

            ClipboardClassifier.KIND_COORDINATES -> showCoordinatesSuggestion(id, result.value)

            ClipboardClassifier.KIND_SEARCH -> showSearchSuggestion(id, result.value)

            ClipboardClassifier.KIND_TRANSLATE -> showTranslateSuggestion(id, result.value)

            ClipboardClassifier.KIND_SHOPPING,
            ClipboardClassifier.KIND_LINK -> showLinkSuggestion(id, result)

            ClipboardClassifier.KIND_APP_LINK -> showAppLinkSuggestion(id, result)
        }
    }

    private fun showPhoneSuggestion(id: String, value: String) {
        val dial = Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + value))
        showClipboardIntentSuggestion(
            id, dial, "拨打电话", value, MaterialSuggestionIcon.PHONE,
        )
    }

    private fun showExpressSuggestion(id: String, value: String) {
        val encoded = URLEncoder.encode(value, StandardCharsets.UTF_8)
        apps.showIntentSuggestion(
            id,
            Intent(
                Intent.ACTION_VIEW,
                Uri.parse("https://m.kuaidi100.com/result.jsp?nu=" + encoded),
            ),
            "查询快递", "快递单号 " + value, ImmediateSuggestionTypes.FIXED_TIMEOUT_SECONDS,
            MaterialSuggestionIcon.PACKAGE,
        )
    }

    private fun showAddressSuggestion(id: String, value: String) {
        val geo = Uri.parse("geo:0,0?q=" + Uri.encode(value))
        apps.showIntentSuggestion(
            id, Intent(Intent.ACTION_VIEW, geo),
            "查看地址", value, ImmediateSuggestionTypes.FIXED_TIMEOUT_SECONDS, MaterialSuggestionIcon.LOCATION,
        )
    }

    private fun showCoordinatesSuggestion(id: String, value: String) {
        // "lat,lng" 直接交给地图应用，不需要逆地理编码。
        val geo = Uri.parse("geo:" + value + "?q=" + value)
        apps.showIntentSuggestion(
            id, Intent(Intent.ACTION_VIEW, geo),
            "在地图中查看坐标", value, ImmediateSuggestionTypes.FIXED_TIMEOUT_SECONDS, MaterialSuggestionIcon.LOCATION,
        )
    }

    /**
     * 搜索类目固定使用 Bing 的搜索地址：ACTION_WEB_SEARCH 跟随浏览器的默认搜索引擎，
     * ColorOS 上按用户反馈会落到 Google。
     */
    private fun showSearchSuggestion(id: String, query: String) {
        val encoded = URLEncoder.encode(query, StandardCharsets.UTF_8)
        val uri = Uri.parse("https://www.bing.com/search?q=" + encoded)
        val browser = linkTargets.browserTargetFor(uri)
        val intent =
            if (browser?.activityInfo != null) {
                Intent(Intent.ACTION_VIEW, uri).setClassName(
                    browser.activityInfo.packageName,
                    browser.activityInfo.name,
                )
            } else {
                Intent(Intent.ACTION_VIEW, uri)
            }
        if (packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY) == null) {
            return
        }
        val body = ImmediateSuggestionClipboardRules.searchBody(query)
        showClipboardIntentSuggestion(
            id, intent, "用 Bing 搜索", body, MaterialSuggestionIcon.SEARCH,
        )
    }

    /**
     * 「调用系统翻译」：与系统选中文本菜单的「翻译」同一入口。
     * ColorOS 17 的选中文本菜单即标准 PROCESS_TEXT 机制，「翻译」项为
     * com.coloros.translate 的文字翻译面板（TextTranslationPanelActivity，
     * filter：PROCESS_TEXT text/plain + ACTION_TRANSLATE + GLOBAL_TRANSLATION_PANEL）；
     * 面板在 onCreate/onNewIntent 同时读取 EXTRA_PROCESS_TEXT 与 EXTRA_TEXT（dex 佐证）。
     * 因此按菜单同款契约调用：PROCESS_TEXT + text/plain + 显式指向面板 + EXTRA_PROCESS_TEXT，
     * 显式 component 避免多处理器（本机共 8 个）触发选择器。面板类名从处理器列表按包名解析，
     * 不硬编码；找不到处理器时不弹这一条，「搜索」气泡不受影响。
     */
    private fun showTranslateSuggestion(id: String, value: String) {
        val intent = systemTranslateIntent(value)
        if (intent == null) {
            host.logSuggestion("clipboard translate: no system handler", null)
            return
        }
        apps.showIntentSuggestion(
            id, intent, "调用系统翻译",
            ImmediateSuggestionClipboardRules.translateBody(value),
            ImmediateSuggestionTypes.FIXED_TIMEOUT_SECONDS, MaterialSuggestionIcon.TRANSLATE,
        )
    }

    /** 系统选中文本菜单「翻译」的同类调用：PROCESS_TEXT 显式指向系统文字翻译面板。 */
    private fun systemTranslateIntent(value: String): Intent? {
        val probe = Intent(Intent.ACTION_PROCESS_TEXT).setType("text/plain")
        val panel = packageManager
            .queryIntentActivities(probe, PackageManager.MATCH_DEFAULT_ONLY)
            .firstOrNull { it.activityInfo?.packageName == SYSTEM_TRANSLATE_PACKAGE }
            ?.activityInfo ?: return null
        return Intent(Intent.ACTION_PROCESS_TEXT)
            .setType("text/plain")
            .setClassName(panel.packageName, panel.name)
            .putExtra(Intent.EXTRA_PROCESS_TEXT, value)
    }

    /**
     * 链接与购物链接：认得出归属应用就用该应用打开，认不出时购物链接退回归属应用本身，
     * 再退回浏览器。
     */
    private fun showLinkSuggestion(id: String, result: ClipboardClassifier.Result) {
        val shopping = result.kind == ClipboardClassifier.KIND_SHOPPING
        val uri = Uri.parse(result.value)
        val hostName = ClipboardClassifier.hostOf(result.value)
        // 正文带上路径：一次复制多条同域链接（三个微博分享）时，
        // 只有路径能把它们区分开，仅写域名会生成三条相同建议。
        val body = ImmediateSuggestionClipboardRules.linkBody(result.display, hostName, result.value)
        val target = linkTargets.appTargetFor(uri, result.appPackage)
        val title: String
        val intent: Intent
        if (target != null) {
            title =
                ImmediateSuggestionClipboardRules.openAppTitle(
                    target.info.loadLabel(packageManager),
                )
            intent =
                Intent(Intent.ACTION_VIEW, target.uri).setClassName(
                    target.info.activityInfo.packageName,
                    target.info.activityInfo.name,
                )
        } else {
            // 购物链接的归属应用（闲鱼/淘宝）认不出这条短链时，至少把应用本身打开：
            // 分享文案通常会被应用自身从剪贴板读取，比交给浏览器更贴近用户意图。
            val appPackage = result.appPackage
            val shoppingApp =
                if (shopping && appPackage != null && apps.isInstalled(appPackage)) {
                    packageManager.getLaunchIntentForPackage(appPackage)
                } else {
                    null
                }
            if (shoppingApp != null && appPackage != null) {
                shoppingApp.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                val label =
                    runCatching {
                        packageManager.getApplicationLabel(
                            packageManager.getApplicationInfo(appPackage, 0),
                        )
                    }.getOrNull()
                title = ImmediateSuggestionClipboardRules.openAppTitle(label ?: appPackage)
                intent = shoppingApp
            } else {
                // 认不出具体应用时交给浏览器：优先指名默认浏览器，气泡标题与其它建议一致。
                val browser = linkTargets.browserTargetFor(uri)
                title =
                    ImmediateSuggestionClipboardRules.browserFallbackTitle(shopping) {
                        browser?.loadLabel(packageManager)
                    }
                intent =
                    if (browser != null) {
                        Intent(Intent.ACTION_VIEW, uri).setClassName(
                            browser.activityInfo.packageName,
                            browser.activityInfo.name,
                        )
                    } else {
                        Intent(Intent.ACTION_VIEW, uri)
                    }
            }
        }
        host.logSuggestion(
            "clipboard link " + (hostName ?: "") + " -> " +
                (target?.info?.activityInfo?.packageName ?: "browser"),
            null,
        )
        showClipboardIntentSuggestion(
            id, intent, title, body,
            if (shopping) MaterialSuggestionIcon.PACKAGE else MaterialSuggestionIcon.LINK,
        )
    }

    /** 应用链接：限定在归属应用内打开，归属应用未安装时交给系统选择。 */
    private fun showAppLinkSuggestion(id: String, result: ClipboardClassifier.Result) {
        val uri = Uri.parse(result.value)
        val intent = Intent(Intent.ACTION_VIEW, uri)
        val appPackage = result.appPackage
        if (appPackage != null && apps.isInstalled(appPackage)) intent.setPackage(appPackage)
        val target: ResolveInfo? =
            packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
        val targetInfo = target?.activityInfo
        if (target == null || targetInfo == null) return
        showClipboardIntentSuggestion(
            id, intent,
            ImmediateSuggestionClipboardRules.openAppTitle(target.loadLabel(packageManager)),
            result.value, MaterialSuggestionIcon.LINK,
        )
    }

    /**
     * 需要点击后打开应用的剪贴板建议。
     *
     * 只有「复制内容」的主条目让位给 ColorOS 原生剪贴板浮层，延时 [NATIVE_CLIPBOARD_GRACE_MS] 后仍没有
     * 被替换才展示；同一份内容的其它结果立即出现。新到达的建议会取消尚未执行的延时。
     */
    private fun showClipboardIntentSuggestion(
        suggestionId: String,
        intent: Intent,
        title: String,
        body: String,
        iconKind: Int,
    ) {
        val id = ImmediateSuggestionTriggerRules.suggestionId(suggestionId)
        val fallback =
            Runnable {
                apps.showIntentSuggestion(
                    id, intent, title, body, ImmediateSuggestionTypes.FIXED_TIMEOUT_SECONDS, iconKind,
                )
            }
        pendingClipboardFallback?.let { handler.removeCallbacks(it) }
        pendingClipboardFallback = null
        val yields =
            ImmediateSuggestionTriggerRules.yieldsToNativeClipboard(id) {
                host.isNativeClipboardSuggestionAvailable()
            }
        if (!yields) {
            fallback.run()
            return
        }
        pendingClipboardFallback = fallback
        handler.postDelayed(fallback, NATIVE_CLIPBOARD_GRACE_MS)
    }

    /** 读取剪贴板主条目并分类；文本是否可用由 logic/ImmediateSuggestionTriggerRules.clipboardTextAccepted 判定。 */
    private fun inspectClipboard() {
        if (!host.isSuggestionEnabled(ImmediateSuggestionTypes.CLIPBOARD)) return
        val clipboard = clipboardService ?: return
        try {
            val description: ClipDescription? = clipboard.primaryClipDescription
            val extras = description?.extras
            if (extras != null && extras.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE, false)) {
                return
            }
            val clip: ClipData? = clipboard.primaryClip
            if (clip == null || clip.itemCount == 0) return
            // 复制文件 / 图片时剪贴板里是 URI，不该当成文本建议。
            if (ClipboardClassifier.isUriClip(clip)) return
            val text = ClipboardClassifier.textOf(clip, context)
            val accepted =
                ImmediateSuggestionTriggerRules.clipboardTextAccepted(text, lastClipboardText) {
                    ClipboardClassifier.isFileOrUriPayload(it)
                }
            if (!accepted) return
            lastClipboardText = text
            classifyClipboard(text)
        } catch (error: Throwable) {
            host.logSuggestion("clipboard inspection failed", error)
        }
    }

    private fun classifyClipboard(text: String) {
        val results = ClipboardClassifier.classifyAll(text)
        if (results.isEmpty()) {
            host.logSuggestion("clipboard: nothing actionable", null)
            return
        }
        // 与 system_server 侧广播路径共用同一套整批去重。
        showClassifiedSuggestions(results)
    }

    private companion object {
        /** 系统选中文本菜单「翻译」的处理器：ColorOS 系统翻译应用。 */
        const val SYSTEM_TRANSLATE_PACKAGE = "com.coloros.translate"

        /** 主剪贴板条目让位给原生剪贴板浮层的时长（毫秒）。 */
        const val NATIVE_CLIPBOARD_GRACE_MS = 1_800L
    }
}

/**
 * 「复制内容」链接类目的打开目标解析：决定一条链接用哪个应用、哪个 URI 打开。
 *
 * 三层优先级在 logic/ImmediateSuggestionClipboardRules.linkTarget；本类只查询宿主的应用信息：
 * 在归属应用内解析链接、改写成 applink 域名、查找默认浏览器，并维护浏览器包名缓存。
 *
 * @param packageManager 与控制器共用同一个实例。
 * @param apps 应用是否已安装的查询入口。
 */
internal class ImmediateSuggestionLinkTargets(
    private val packageManager: PackageManager,
    private val apps: ImmediateSuggestionAppLaunch,
) {
    /** 浏览器包名集合：进程内缓存，链接解析时用来区分「应用」与「浏览器」。 */
    private var browsers: Set<String>? = null

    /** 一条链接最终用哪个应用、哪个 URI 打开（URI 可能被改写成该应用声明的域名）。 */
    data class LinkTarget(val info: ResolveInfo, val uri: Uri)

    /**
     * 用哪个应用打开这条链接。
     *
     * 国内分享短链多是网页域名，应用只在自己的 applink 域名上注册了入口，因此归属应用处理不了
     * 原链接时还要试 applink 域名。三层都只命中浏览器时返回 null，由调用方退回浏览器。
     */
    fun appTargetFor(uri: Uri, appPackage: String?): LinkTarget? =
        ImmediateSuggestionClipboardRules.linkTarget(
            appPackage = appPackage,
            isInstalled = { apps.isInstalled(it) },
            resolveInApp = { packageName ->
                resolveInPackage(uri, packageName)?.let { LinkTarget(it, uri) }
            },
            resolveAppLinkInApp = { packageName ->
                appLinkUri(uri)?.let { rewritten ->
                    resolveInPackage(rewritten, packageName)?.let { LinkTarget(it, rewritten) }
                }
            },
            firstNonBrowser = { firstNonBrowserTarget(uri)?.let { LinkTarget(it, uri) } },
        )

    /** 系统列出的第一个非浏览器应用；只有浏览器或查询失败时返回 null。 */
    private fun firstNonBrowserTarget(uri: Uri): ResolveInfo? {
        val targets =
            runCatching {
                packageManager.queryIntentActivities(
                    Intent(Intent.ACTION_VIEW, uri),
                    PackageManager.MATCH_DEFAULT_ONLY,
                )
            }.getOrNull().orEmpty()
        return targets.firstOrNull {
            val info = it.activityInfo ?: return@firstOrNull false
            !isBrowserPackage(info.packageName)
        }
    }

    /** 在指定应用内解析链接；该应用是浏览器或解析不到时返回 null。 */
    private fun resolveInPackage(uri: Uri, packageName: String): ResolveInfo? = runCatching {
        packageManager.resolveActivity(
            Intent(Intent.ACTION_VIEW, uri).setPackage(packageName),
            PackageManager.MATCH_DEFAULT_ONLY,
        )
    }.getOrNull()?.takeIf { !isBrowserPackage(it.activityInfo?.packageName) }

    /** 网页分享域名 → 应用注册的 applink 域名；已经带前缀或没有域名时返回 null。 */
    private fun appLinkUri(uri: Uri): Uri? {
        val host = ImmediateSuggestionClipboardRules.appLinkHost(uri.host) ?: return null
        return runCatching { uri.buildUpon().authority(host).build() }.getOrNull()
    }

    /** 默认浏览器：认不出应用时用它兜底。 */
    fun browserTargetFor(uri: Uri): ResolveInfo? =
        runCatching {
            packageManager.resolveActivity(
                Intent(Intent.ACTION_VIEW, uri),
                PackageManager.MATCH_DEFAULT_ONLY,
            )
        }.getOrNull()?.takeIf { !it.activityInfo?.packageName.isNullOrEmpty() }

    /**
     * 浏览器包名集合：按 Android 的「浏览器」分类查，而不是猜包名。
     * 包名判断只作为补充：国内浏览器（Via、夸克、UC 等）不一定带 browser 字样。
     */
    private fun browserPackages(): Set<String> {
        browsers?.let { return it }
        val found = HashSet<String>()
        runCatching {
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_BROWSER)
            packageManager.queryIntentActivities(intent, 0).forEach { target ->
                target.activityInfo?.packageName?.let(found::add)
            }
        }
        browsers = found
        return found
    }

    /** 包名是否为浏览器：先查浏览器分类，分类里没有再按包名判断。 */
    fun isBrowserPackage(packageName: String?): Boolean {
        val name = packageName ?: return false
        if (name in browserPackages()) return true
        return ImmediateSuggestionClipboardRules.isBrowserPackageName(name)
    }
}

/**
 * 监听用户手动保存/下载可能落盘的位置。
 *
 * 只在媒体存储进程（com.android.providers.media.module）里启动：该进程拥有 Android/data
 * 访问权限，由调用方传入各用户公共保存目录与私有下载目录（Download、Documents、
 * QQ/微信手动保存、QQ 文件接收目录等）；SystemUI 不启动本监听，只接收广播渲染气泡。
 * 不递归整个根目录，也不监听 DCIM、Pictures 下的各类应用缓存目录；过滤隐藏文件、临时文件
 * 后缀和常见缓存子目录，并把短时间内的多次文件写入合并为一条气泡。
 */
internal class FileSaveWatcher(
    private val isEnabled: () -> Boolean,
    private val onFileSaved: (File) -> Unit,
    private val watchRoots: () -> List<Pair<String, Int>>,
) {
    private val handler = Handler(Looper.getMainLooper())
    private val observers = ArrayList<FileObserver>()
    private val watchedPaths = HashSet<String>()
    private var pendingFile: File? = null
    private var pendingLength = -1L
    private var pendingModified = -1L
    private var pendingAttempts = 0
    private var started = false
    private var startRetryAttempts = 0
    private var retryScheduled = false

    private val retryStart: Runnable =
        object : Runnable {
            override fun run() {
                retryScheduled = false
                if (started || !isEnabled()) return
                start()
            }
        }

    /**
     * 写完校验：刚收到 CLOSE_WRITE/MOVED_TO 时文件可能只是占位（随后才真正写内容），
     * 或某些下载器边写边关句柄；连续两次看到大小和修改时间都不变才认为写完。
     */
    private val pendingNotify: Runnable =
        object : Runnable {
            override fun run() {
                val file = pendingFile ?: return
                if (!isEnabled() || !file.isFile) {
                    clearPending()
                    return
                }
                val length = file.length()
                val modified = file.lastModified()
                if (length <= 0L) {
                    if (pendingAttempts < MAX_PENDING_ATTEMPTS) {
                        pendingAttempts++
                        handler.postDelayed(this, STABILITY_INTERVAL_MS)
                    } else {
                        clearPending()
                    }
                    return
                }
                if (length != pendingLength || modified != pendingModified) {
                    pendingLength = length
                    pendingModified = modified
                    pendingAttempts = 0
                    handler.postDelayed(this, STABILITY_INTERVAL_MS)
                    return
                }
                pendingFile = null
                pendingAttempts = 0
                ModuleLog.info("FILE_SAVE_NOTIFY_" + file.name)
                onFileSaved(file)
            }
        }

    private fun clearPending() {
        pendingFile = null
        pendingLength = -1L
        pendingModified = -1L
        pendingAttempts = 0
        handler.removeCallbacks(pendingNotify)
    }

    private fun markPending(file: File) {
        pendingFile = file
        // 事件到达时先记下当前大小/修改时间：写完的文件 700ms 后一次判定就能稳定，
        // 不多等一轮：最短等待为 0.7 秒。
        pendingLength = file.length()
        pendingModified = file.lastModified()
        pendingAttempts = 0
        handler.removeCallbacks(pendingNotify)
        handler.postDelayed(pendingNotify, QUIET_DELAY_MS)
    }

    /** 媒体库（MediaStore）发现的新文件：与 inotify 事件共用同一套静默/稳定校验。 */
    fun report(file: File) {
        if (!isCandidateName(file.name)) return
        if (isIgnoredPath(file.absolutePath)) return
        markPending(file)
    }

    fun start() {
        if (started) return
        val root = runCatching { Environment.getExternalStorageDirectory() }.getOrNull()
        if (root == null || !root.isDirectory) {
            scheduleStartRetry()
            return
        }
        val roots = runCatching { watchRoots() }.getOrNull().orEmpty()
        if (roots.isEmpty()) {
            scheduleStartRetry()
            return
        }
        // 当前监听整个存储根目录：FUSE 刚重启时可能出现「根目录存在、子目录无法列出」，
        // 此时只会挂上根目录一个 observer 并误判 READY，后续目录全部遗漏。按能否列出
        // 子项判定是否真正就绪。
        if (runCatching { root.listFiles() }.getOrNull().isNullOrEmpty()) {
            started = false
            ModuleLog.warn("FILE_SAVE_WATCHER_RETRY_" + (startRetryAttempts + 1), null)
            scheduleStartRetry()
            return
        }
        started = true
        for ((path, depth) in roots) {
            val dir = if (path.startsWith("/")) File(path) else File(root, path)
            if (dir.isDirectory) watchTree(dir, depth)
        }
        if (observers.isEmpty()) {
            // 重启作用域时媒体存储进程同时重启，FUSE 存储短暂不可用会让目录检查全部失败；
            // 不能把这次空启动当成已完成，稍后重试并重新扫描目录。
            started = false
            ModuleLog.warn("FILE_SAVE_WATCHER_RETRY_" + (startRetryAttempts + 1), null)
            scheduleStartRetry()
            return
        }
        startRetryAttempts = 0
        ModuleLog.info("FILE_SAVE_WATCHER_READY_roots" + roots.size + "_obs" + observers.size)
    }

    private fun scheduleStartRetry() {
        if (startRetryAttempts >= MAX_START_RETRIES) return
        startRetryAttempts++
        if (retryScheduled) return
        retryScheduled = true
        handler.postDelayed(retryStart, START_RETRY_MS)
    }

    fun stop() {
        if (!started) return
        started = false
        observers.forEach { observer -> runCatching { observer.stopWatching() } }
        observers.clear()
        watchedPaths.clear()
        retryScheduled = false
        startRetryAttempts = 0
        clearPending()
        handler.removeCallbacksAndMessages(null)
    }

    private fun watchTree(dir: File, depth: Int) {
        if (!dir.isDirectory) return
        if (!isDirectoryNameAllowed(dir.name)) return
        if (observers.size >= MAX_WATCHED_DIRS) return
        val path = dir.absolutePath
        if (!watchedPaths.add(path)) return
        val observer =
            object : FileObserver(path, WATCH_MASK) {
                override fun onEvent(event: Int, relativePath: String?) {
                    if (relativePath.isNullOrEmpty()) return
                    handler.post { handleEvent(dir, relativePath, event, depth) }
                }
            }
        try {
            observer.startWatching()
            observers.add(observer)
        } catch (error: Throwable) {
            watchedPaths.remove(path)
            ModuleLog.warn("FILE_SAVE_WATCH_FAILED_" + dir.name, error)
            return
        }
        if (depth <= 0) return
        val children = runCatching { dir.listFiles() }.getOrNull() ?: return
        for (child in children) {
            if (child.isDirectory) watchTree(child, depth - 1)
        }
    }

    private fun handleEvent(dir: File, relativePath: String, event: Int, depth: Int) {
        val child = File(dir, relativePath)
        if (child.isDirectory) {
            if (event and (FileObserver.CREATE or FileObserver.MOVED_TO) != 0) {
                watchTree(child, (depth - 1).coerceAtLeast(0))
            }
            return
        }
        if (event and (FileObserver.CLOSE_WRITE or FileObserver.MOVED_TO or FileObserver.MODIFY) == 0) {
            return
        }
        if (!isCandidateName(child.name)) return
        if (isIgnoredPath(child.absolutePath)) return
        if (event and (FileObserver.CLOSE_WRITE or FileObserver.MOVED_TO) != 0) {
            ModuleLog.info("FILE_SAVE_EVENT_" + event + "_" + child.name)
            // 一次操作写入多个文件（例如批量导出）时只弹最新一条，避免连续弹出。
            markPending(child)
        } else if (pendingFile?.absolutePath == child.absolutePath) {
            // 文件仍在写入：重置静默计时，待写入完成并稳定后再弹出。
            markPending(child)
        }
    }

    private fun isDirectoryNameAllowed(name: String): Boolean {
        if (name.startsWith(".")) return false
        return name.lowercase(Locale.ROOT) !in IGNORED_DIR_NAMES
    }

    /** 截图、录屏、相机照片、缩略图不属于「保存文件」，不弹出气泡。 */
    private fun isIgnoredPath(path: String): Boolean {
        val lower = path.lowercase(Locale.ROOT)
        return IGNORED_PATHS.any { lower.contains(it) }
    }

    private fun isCandidateName(name: String): Boolean {
        if (name.isEmpty() || name.startsWith(".")) return false
        val lower = name.lowercase(Locale.ROOT)
        // 截图/录屏的系统命名（ColorOS 录屏叫 Record_2026-12-18-13-36-14_<hash>.mp4，
        // 截图叫 Screenshot_...、部分机型直接叫 截图/屏幕录制），这些不是用户保存的文件。
        if (IGNORED_NAME_PREFIXES.any { lower.startsWith(it) }) return false
        return TEMP_SUFFIXES.none { lower.endsWith(it) }
    }

    private companion object {
        const val MAX_WATCHED_DIRS = 512
        const val QUIET_DELAY_MS = 700L
        const val STABILITY_INTERVAL_MS = 700L
        const val MAX_PENDING_ATTEMPTS = 20
        const val START_RETRY_MS = 1500L
        const val MAX_START_RETRIES = 40

        const val WATCH_MASK =
            FileObserver.CREATE or FileObserver.CLOSE_WRITE or FileObserver.MOVED_TO or
                FileObserver.MODIFY

        val IGNORED_DIR_NAMES =
            setOf(
                "cache",
                "caches",
                "temp",
                "tmp",
                "thumbs",
                "thumbnails",
                "logs",
                "log",
                // 截图/录屏/相机：系统自己写出来的产物，不是用户保存的文件。
                "dcim",
                "screenshot",
                "screenshots",
                "screenrecord",
                "screenrecords",
            )

        /** 路径级兜底：目录名规则没覆盖到的情况（例如直接写进 Pictures/ 下的截图）。 */
        val IGNORED_PATHS =
            listOf(
                "/dcim/",
                "/pictures/screenshots/",
                "/pictures/screenrecords/",
                "/movies/screenrecords/",
                "/.thumbnails/",
                "/notifpreview/",
            )

        /** 截图/录屏的系统命名前缀（小写比较）。 */
        val IGNORED_NAME_PREFIXES =
            listOf(
                "screenshot",
                "screenrecord",
                "record_",
                "截图",
                "录屏",
                "屏幕录制",
            )

        val TEMP_SUFFIXES =
            arrayOf(
                ".tmp",
                ".temp",
                ".part",
                ".partial",
                ".crdownload",
                ".download",
                ".aria2",
                ".filepart",
            )
    }
}

/**
 * 「保存文件」建议的缩略图解码：把图片或视频解码成一张小位图，随「保存文件」广播交给 SystemUI
 * 作气泡中心图标。
 *
 * 解码放在媒体存储进程，是因为只有它读得到应用私有目录（Android/data）下的文件，
 * SystemUI 收到的只是路径与这张小图。图片先按采样倍率解到长边不小于目标边长，再等比缩到目标边长；
 * 视频取首个同步帧；安装包取包内应用的图标。结果长边不超过 [targetPx]，广播里只多几十 KB。
 *
 * @param targetPx 缩略图长边的像素上限，取值见 [ImmediateSuggestionFileSaveThumbnail.targetPx]。
 */
internal class FileSaveThumbnailDecoder(private val targetPx: Int) {
    /** 类型不支持、文件为空、损坏或解码失败时返回 null，气泡退回对应类型的字形。 */
    fun decode(context: Context, path: String): Bitmap? {
        if (!ImmediateSuggestionFileSaveThumbnail.isCandidate(path)) return null
        val file = File(path)
        if (!file.isFile || file.length() <= 0L) return null
        val decoded =
            runCatching {
                when (ImmediateSuggestionFileSaveThumbnail.kindOf(path)) {
                    FileSaveIconKind.VIDEO -> decodeVideo(file)
                    FileSaveIconKind.APP -> decodeApkIcon(context, path)
                    else -> decodeImage(path)
                }
            }.getOrNull() ?: return null
        return fit(decoded)
    }

    /** 安装包：取包内应用的图标（与文件管理器的列表一致）；解析失败返回 null。 */
    @Suppress("DEPRECATION")
    private fun decodeApkIcon(context: Context, path: String): Bitmap? {
        val manager = context.packageManager
        val info = manager.getPackageArchiveInfo(path, 0) ?: return null
        val application = info.applicationInfo ?: return null
        // 包存档没有安装目录，图标资源要从这个文件本身加载。
        application.sourceDir = path
        application.publicSourceDir = path
        val icon = application.loadIcon(manager)
        val size = maxOf(1, targetPx)
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        icon.setBounds(0, 0, size, size)
        icon.draw(canvas)
        return bitmap
    }

    private fun decodeImage(path: String): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val options =
            BitmapFactory.Options().apply {
                inSampleSize =
                    ImmediateSuggestionFileSaveThumbnail.sampleSize(
                        bounds.outWidth,
                        bounds.outHeight,
                        targetPx,
                    )
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
        return BitmapFactory.decodeFile(path, options)
    }

    private fun decodeVideo(file: File): Bitmap? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            retriever.getFrameAtTime(-1L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
        } finally {
            runCatching { retriever.release() }
        }
    }

    /** 长边超过目标边长时等比缩小，原图随即回收；视频帧可能是几倍的分辨率，缩完即释放。 */
    private fun fit(bitmap: Bitmap): Bitmap {
        val longest = maxOf(bitmap.width, bitmap.height)
        if (longest <= targetPx) return bitmap
        val ratio = targetPx.toFloat() / longest
        val width = (bitmap.width * ratio).toInt().coerceAtLeast(1)
        val height = (bitmap.height * ratio).toInt().coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(bitmap, width, height, true)
        if (scaled !== bitmap) bitmap.recycle()
        return scaled
    }
}

/**
 * 「保存文件」场景：文件保存后建议用 MT管理器打开。
 *
 * 路径条件在 logic/ImmediateSuggestionTriggerRules.savedFilePathAccepted，重复判定在
 * logic/ImmediateSuggestionFileSaveDedupe；本类只查找 MT管理器、展示建议并执行打开。
 *
 * 弹出建议时不改动剪贴板：文件路径只用于点击气泡后让 MT管理器定位文件。
 *
 * @param host 即时建议控制器的宿主接口：读开关、展示建议、记录日志。
 */
internal class ImmediateSuggestionFileSave(
    private val context: Context,
    private val host: ImmediateSuggestionController.Host,
    private val packageManager: PackageManager,
) {
    private val dedupe = ImmediateSuggestionFileSaveDedupe(SystemClock::elapsedRealtime)

    /**
     * 媒体存储进程（唯一文件保存监听来源）广播过来的「保存文件」建议入口。
     *
     * [thumbnail] 是随广播送达的文件缩略图（只有图片与视频才有）：有它时气泡中心显示缩略图，
     * 右下角仍是 MT管理器 图标；没有时显示文件字形。
     */
    fun showSavedFileSuggestion(path: String, thumbnail: Bitmap? = null) {
        if (!ImmediateSuggestionTriggerRules.savedFilePathAccepted(path)) return
        if (!host.isSuggestionEnabled(ImmediateSuggestionTypes.FILE_SAVE)) return
        // 通过去重的路径先被记录，之后才判断 MT管理器是否安装：没有安装时的到达同样占用去重窗口。
        if (!dedupe.accepts(path)) return
        val packageName = installedMtPackage() ?: return
        val appIcon = runCatching { packageManager.getApplicationIcon(packageName) }.getOrNull()
        val file = File(path)
        host.showSuggestion(
            ImmediateSuggestionController.Suggestion(
                ImmediateSuggestionTypes.FILE_SAVE, packageName,
                thumbnailDrawable(thumbnail) ?: fileGlyph(path),
                appIcon,
                "用 MT管理器打开", path,
                { openWithMtManager(file) }, ImmediateSuggestionTypes.FIXED_TIMEOUT_SECONDS,
            ),
        )
    }

    /**
     * 没有缩略图时按类型表画文件类型图标（带缩写的纸张：TXT、PDF、ZIP……）；
     * 未知类型用通用文件字形。类型、缩写与主色见 [ImmediateSuggestionFileSaveThumbnail.iconSpecOf]。
     */
    private fun fileGlyph(path: String): Drawable {
        val spec = ImmediateSuggestionFileSaveThumbnail.iconSpecOf(path)
            ?: return MaterialSuggestionIcon(MaterialSuggestionIcon.FILE)
        return FileTypeIconDrawable(spec.label, spec.color)
    }

    /**
     * 缩略图位图转成气泡中心图标；位图为空或尺寸不合法（空图、超出上限）时返回 null。
     * 位图密度对齐当前屏幕：气泡按 bounds 整体绘制位图，不再做一次密度换算。
     */
    private fun thumbnailDrawable(thumbnail: Bitmap?): Drawable? {
        val bitmap = thumbnail ?: return null
        if (!ImmediateSuggestionFileSaveThumbnail.isUsable(bitmap.width, bitmap.height)) return null
        bitmap.density = context.resources.displayMetrics.densityDpi
        return BitmapDrawable(context.resources, bitmap)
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

/**
 * 常亮建议：屏幕进入「即将变暗」阶段时弹出一条气泡，点击气泡保持屏幕常亮。
 *
 * 半暗状态由 system_server 侧写入 [ModulePreferences.KEY_PRE_SLEEP_ARMED]（见
 * `hook/PreSleepDetectionHook`），这里按固定间隔轮询该标志：
 *
 * 1. 连续变暗且屏幕仍可交互 → 弹出一条「保持常亮」气泡（只提醒，不替用户点亮屏幕）；
 * 2. 点中 → 拿一把屏幕常亮锁 + 挂一个带 `FLAG_KEEP_SCREEN_ON` 的辅助窗口；
 * 3. 只有锁屏/灭屏才结束：这期间切应用、换界面都继续亮着。
 *
 * 没有变暗信号时不铺任何窗口、也不持锁。
 */
internal class PreSleepKeepAwakeController(
    context: Context,
    private val host: Host,
) {
    interface Host {
        fun isEnabled(): Boolean

        fun foregroundPackage(): String?

        /** 弹出一条建议气泡；用户点击时执行 [engage]。 */
        fun showKeepAwakeSuggestion(engage: () -> Unit)

        fun dismissSuggestion(id: String)

        fun log(code: String, error: Throwable?)
    }

    private val appContext = context.applicationContext ?: context
    private val handler = Handler(Looper.getMainLooper())
    private val windowManager: WindowManager? =
        context.getSystemService(WindowManager::class.java)
    private val powerManager: PowerManager? =
        context.getSystemService(PowerManager::class.java)
    private val keyguardManager: KeyguardManager? =
        context.getSystemService(KeyguardManager::class.java)

    /** 上一次因变暗弹出建议的时刻；同一轮变暗只弹一次。 */
    private var lastSuggestionAt = 0L
    private var keepWindow: View? = null
    private var keepLock: PowerManager.WakeLock? = null
    private var keepAwake = false
    private var engagedAt = 0L
    private var lastAliveLogAt = 0L
    private var polling = false
    /** 用户点过一次之后，这一轮亮屏周期内不再自动弹（灭屏后复位）。 */
    private var consumedThisProcess = false

    /** 用户划掉了建议气泡：冷却在下一轮变暗起点解除（一次性，见 [maybeSuggest]）。 */
    private var resetCooldownOnNextEpisode = false

    /** 本次「变暗」信号是从什么时候开始连续保持的；0 表示当前不在变暗。 */
    private var armedSince = 0L
    private var receiverRegistered = false

    private val pollAction = Runnable { poll() }

    private val screenOffReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(receiverContext: Context?, intent: Intent?) {
                if (intent?.action != Intent.ACTION_SCREEN_OFF) return
                handler.post {
                    clearArmed()
                    release()
                    // 灭屏即本轮使用结束：下次点亮后再次变暗时重新给出建议，
                    // 否则进程长时间运行后该项将不再提醒。
                    consumedThisProcess = false
                    lastSuggestionAt = 0L
                    armedSince = 0L
                    resetCooldownOnNextEpisode = false
                }
            }
        }

    /** 设置变化时调用：总开关或常亮建议关掉就立即停手，不留任何残留。 */
    fun setEnabled(enabled: Boolean) {
        if (enabled == polling) return
        // 开关翻转即新的一轮：「变暗已确认」的起点一并复位到未记录，否则重新打开后会沿用
        // 上一轮的起点，直接跳过 DIM_CONFIRM_MS 的连续确认，视频播放时的瞬时抖动会触发误弹。
        // 与注入侧对齐：注入侧的 lastArmed 镜像在同样的翻转上作废成「未记录」。
        armedSince = 0L
        if (enabled) {
            registerReceiver()
            clearArmed()
            // 关掉再打开视为重新要这个功能：把「已经用过」的标记清掉。
            consumedThisProcess = false
            lastSuggestionAt = 0L
            resetCooldownOnNextEpisode = false
            polling = true
            handler.post(pollAction)
            host.log("PRE_SLEEP_WATCH_STARTED", null)
        } else {
            polling = false
            handler.removeCallbacks(pollAction)
            release()
            clearArmed()
            host.log("PRE_SLEEP_WATCH_STOPPED", null)
        }
    }

    fun stop() = setEnabled(false)

    /**
     * 用户亲手划掉了常亮建议气泡（协调器回调）：下一轮变暗起点解除冷却。
     * 划掉的触摸会点亮屏幕、结束本轮变暗，下次变暗即新一轮——届时建议照常再弹；
     * 同一轮变暗内不立即重弹，未划掉时冷却照旧（视频抖动的防抖不受影响）。
     * 点中（[engage]）后的「本轮已使用」语义不变。
     */
    fun onSuggestionDismissedByUser() {
        resetCooldownOnNextEpisode = true
    }

    private fun poll() {
        if (!polling) return
        runCatching {
            val interactive = powerManager?.isInteractive ?: true
            val armed = interactive && !isLocked() && isArmed()
            if (!armed) armedSince = 0L
            when {
                // 唯一的自然结束点：用户锁屏/息屏。
                !interactive -> release()
                // 常亮期间什么都不做：切应用、换界面都继续亮着，直到锁屏或息屏。
                keepAwake -> logKeepAlive()
                armed -> maybeSuggest()
            }
        }.onFailure { host.log("PRE_SLEEP_POLL_FAILED", it) }
        handler.postDelayed(pollAction, POLL_MS)
    }

    /**
     * 变暗只需连续保持 [DIM_CONFIRM_MS]（一个轮询周期）就弹，不做 1.5 秒级等待。
     *
     * 播放视频时系统会把用户活动汇总瞬时置成 DIMMED 再回到明亮，那种抖动只持续几十毫秒，
     * 等不到下一个轮询周期就会消失；真正开始变暗则会持续下去。这样既不会误判，
     * 又能在屏幕刚开始变暗时即显示气泡。
     */
    private fun maybeSuggest() {
        val now = SystemClock.elapsedRealtime()
        if (armedSince == 0L) {
            armedSince = now
            // 新一轮变暗起点：用户划掉过的，上一轮冷却到此解除（一次性）。
            // 只在轮起点生效——同一轮内不重弹；没有划掉则冷却原样保留，
            // 视频播放的瞬时 DIMMED 抖动不会每轮误弹。
            val reset = resetCooldownOnNextEpisode
            lastSuggestionAt = cooldownAtEpisodeStart(lastSuggestionAt, reset)
            resetCooldownOnNextEpisode = false
            if (reset) {
                io.github.hoerire.free.log.ModuleLog.debug("PRE_SLEEP") {
                    "PRE_SLEEP_COOLDOWN_RESET_AFTER_USER_DISMISS"
                }
            }
        }
        if (now - armedSince < DIM_CONFIRM_MS) return
        onDimDetected()
    }

    /**
     * 进入变暗阶段：弹出一条「保持常亮」气泡等待用户点击。
     *
     * 只提醒，不替用户把屏幕点亮——用户不点就照常熄灭，这是他们自己的选择。
     * 气泡的停留时间跟随「气泡停留」设置（多久消失由用户决定），模块不主动撤回。
     *
     * 用户点击过一次之后，本轮亮屏周期内不再自动弹出：表示本轮已使用，而非每次变暗都提醒。
     * 灭屏（[screenOffReceiver]）即视为本轮结束，下次点亮后再变暗会重新提醒一次。
     * 用户划掉（[onSuggestionDismissedByUser]）则下一轮变暗起点解除冷却，照常再弹。
     */
    private fun onDimDetected() {
        val now = SystemClock.elapsedRealtime()
        if (!suggestionAllowed(consumedThisProcess, lastSuggestionAt, now)) return
        lastSuggestionAt = now
        // 不要清 armed 标志：它由 system_server 侧按真实状态维护。
        // 此处不清信号：清掉后下一次轮询会认为「变暗信号消失」而撤掉刚弹出的气泡，
        // 表现为气泡瞬即消失、用户来不及点击。
        host.log("PRE_SLEEP_DIM_DETECTED", null)
        if (!host.isEnabled()) return
        runCatching { host.showKeepAwakeSuggestion { engage() } }
            .onFailure { host.log("PRE_SLEEP_SUGGESTION_FAILED", it) }
    }

    private fun engage() {
        if (keepAwake) return
        runCatching {
            keepAwake = true
            consumedThisProcess = true
            engagedAt = SystemClock.elapsedRealtime()
            lastAliveLogAt = 0L
            pokeUserActivity()
            acquireKeepLock()
            attachKeepWindow()
            // 气泡职责已完成：常亮由窗口/锁维持，保留气泡只会遮挡视线。
            host.dismissSuggestion(ImmediateSuggestionController.TYPE_KEEP_AWAKE)
            host.log("PRE_SLEEP_KEEP_AWAKE_ENGAGED", null)
        }.onFailure {
            keepAwake = false
            host.log("PRE_SLEEP_KEEP_AWAKE_FAILED", it)
        }
    }

    /**
     * 屏幕常亮最硬的一层：直接拿一把「屏幕常亮」锁。
     *
     * 窗口那条路要靠 WMS 把带 `FLAG_KEEP_SCREEN_ON` 的窗口选成 hold-screen 窗口，
     * 一个 1×1 的辅助窗口并不总被识别（日志显示经常不生效）。锁是 PowerManagerService
     * 自己的语义：亮屏期间屏不会自己变暗/休眠；用户按电源键仍然正常灭屏，
     * 灭屏后由 [screenOffReceiver] 与 [poll] 立刻释放。
     */
    @Suppress("DEPRECATION")
    private fun acquireKeepLock() {
        if (keepLock != null) return
        val power = powerManager ?: return
        runCatching {
            val lock = power.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK, KEEP_LOCK_TAG)
            lock.setReferenceCounted(false)
            lock.acquire()
            keepLock = lock
            host.log("PRE_SLEEP_KEEP_LOCK_ACQUIRED", null)
        }.onFailure { host.log("PRE_SLEEP_KEEP_LOCK_FAILED", it) }
    }

    private fun releaseKeepLock() {
        val lock = keepLock ?: return
        keepLock = null
        runCatching { lock.release() }
    }

    /** 1×1 的不可触摸窗口：`FLAG_KEEP_SCREEN_ON` 靠窗口存在维持。 */
    private fun attachKeepWindow() {
        val manager = windowManager ?: return
        if (keepWindow != null) return
        runCatching {
            val view = View(appContext)
            val params =
                WindowManager.LayoutParams(
                    KEEP_WINDOW_SIZE,
                    KEEP_WINDOW_SIZE,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                        WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                        WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT,
                ).apply {
                    // 必须落在屏幕内：完全在屏外的窗口不会被 WMS 当成 hold-screen 窗口。
                    gravity = Gravity.TOP or Gravity.START
                    x = 0
                    y = 0
                    title = KEEP_WINDOW_TITLE
                }
            manager.addView(view, params)
            keepWindow = view
            host.log("PRE_SLEEP_KEEP_WINDOW_ATTACHED", null)
        }.onFailure { host.log("PRE_SLEEP_KEEP_WINDOW_FAILED", it) }
    }

    /**
     * 常亮期间每 [ALIVE_PROBE_MS] 记一行：屏幕到底有没有被钉住。
     *
     * 走 DEBUG 通道（不去重），连续几行的时间戳就是"钉住了多久"的直接证据；
     * 如果屏幕提前熄灭，这一串会在熄灭那一刻断掉，同时收到 SCREEN_OFF 释放。
     */
    private fun logKeepAlive() {
        val now = SystemClock.elapsedRealtime()
        if (now - lastAliveLogAt < ALIVE_PROBE_MS) return
        lastAliveLogAt = now
        io.github.hoerire.free.log.ModuleLog.debug("PRE_SLEEP") {
            "PRE_SLEEP_ALIVE_+" + (now - engagedAt) +
                "_fg" + host.foregroundPackage() +
                "_interactive" + (powerManager?.isInteractive == true) +
                "_lock" + (keepLock != null) +
                "_win" + (keepWindow != null)
        }
    }

    private fun releaseKeepWindow() {
        val view = keepWindow ?: return
        keepWindow = null
        runCatching { windowManager?.removeView(view) }
    }

    private fun release() {
        val wasAwake = keepAwake
        keepAwake = false
        engagedAt = 0L
        lastAliveLogAt = 0L
        // 锁无条件回收：engage 中途失败时也可能已经拿到。
        releaseKeepLock()
        if (!wasAwake) {
            // 未点在常亮上：灭屏时将可能仍存在的气泡一并收回（未灭屏时由「气泡停留」自行结束）。
            host.dismissSuggestion(ImmediateSuggestionController.TYPE_KEEP_AWAKE)
            return
        }
        releaseKeepWindow()
        host.dismissSuggestion(ImmediateSuggestionController.TYPE_KEEP_AWAKE)
        host.log("PRE_SLEEP_KEEP_AWAKE_RELEASED", null)
    }

    private fun isLocked(): Boolean =
        runCatching { keyguardManager?.isKeyguardLocked == true }.getOrDefault(false)

    /** 用户点了气泡才把屏幕点亮：这是用户的选择，模块不替用户决定。 */
    private fun pokeUserActivity() {
        val power = powerManager ?: return
        runCatching {
            val method =
                PowerManager::class.java.getDeclaredMethod(
                    "userActivity",
                    Long::class.javaPrimitiveType,
                    Int::class.javaPrimitiveType,
                    Int::class.javaPrimitiveType,
                )
            method.apply { isAccessible = true }
            method.invoke(power, SystemClock.uptimeMillis(), USER_ACTIVITY_EVENT_TOUCH, 0)
        }.onFailure { host.log("PRE_SLEEP_POKE_FAILED", it) }
    }

    private fun isArmed(): Boolean =
        runCatching {
            Settings.Global.getInt(
                appContext.contentResolver,
                ModulePreferences.KEY_PRE_SLEEP_ARMED,
                0,
            ) == 1
        }.getOrDefault(false)

    private fun clearArmed() {
        runCatching {
            if (isArmed()) {
                Settings.Global.putInt(
                    appContext.contentResolver,
                    ModulePreferences.KEY_PRE_SLEEP_ARMED,
                    0,
                )
            }
        }
    }

    private fun registerReceiver() {
        if (receiverRegistered) return
        receiverRegistered = true
        runCatching {
            appContext.registerReceiver(
                screenOffReceiver,
                IntentFilter(Intent.ACTION_SCREEN_OFF),
                Context.RECEIVER_NOT_EXPORTED,
            )
        }.onFailure {
            receiverRegistered = false
            host.log("PRE_SLEEP_RECEIVER_FAILED", it)
        }
    }

    internal companion object {
        const val POLL_MS = 250L

        /**
         * 变暗要连续保持这么久才弹建议（毫秒）。
         *
         * 视频播放期间系统会反复短暂进入 DIMMED（日志显示约 0.04 至 0.6 秒一次，数秒内多次），
         * 这是播放器常亮与系统超时相互冲突所致，并非「即将息屏」；真正的变暗会持续到息屏。
         */
        const val DIM_CONFIRM_MS = 250L

        const val KEEP_WINDOW_TITLE = "FreeKeepScreenOn"
        const val KEEP_LOCK_TAG = "Free:KeepScreenOn"

        /** 常亮窗口的边长（px）：小到看不见，但必须真的落在屏幕里。 */
        const val KEEP_WINDOW_SIZE = 8

        /** 常亮诊断日志的间隔。 */
        const val ALIVE_PROBE_MS = 10_000L

        /**
         * 两次自动弹出之间的最小间隔：被忽略（到点自动收起）的一次之后，十分钟内不再提醒；
         * 用户亲手划掉不算忽略——下一轮变暗起点解除冷却（见 [cooldownAtEpisodeStart]）。
         */
        const val SUGGESTION_COOLDOWN_MS = 10 * 60_000L

        /**
         * 纯判定（供 JVM 单测）：新一轮变暗起点的冷却处置。
         * 用户划掉过（resetPending）才把上一轮冷却清零；否则原样保留——
         * 视频播放的瞬时 DIMMED 抖动没有划掉，不能每轮误弹。
         */
        fun cooldownAtEpisodeStart(lastSuggestionAt: Long, resetPending: Boolean): Long =
            if (resetPending) 0L else lastSuggestionAt

        /** 纯判定（供 JVM 单测）：「本轮已使用」与冷却两道闸之后是否允许弹出。 */
        fun suggestionAllowed(consumed: Boolean, lastSuggestionAt: Long, now: Long): Boolean =
            !consumed && now - lastSuggestionAt >= SUGGESTION_COOLDOWN_MS

        /** 触摸事件：PowerManager.USER_ACTIVITY_EVENT_TOUCH */
        const val USER_ACTIVITY_EVENT_TOUCH = 2
    }
}

/**
 * 「保持常亮」建议接入即时建议通路的适配。
 *
 * 半暗检测、保持常亮与建议冷却都在 [PreSleepKeepAwakeController]；本类只把它的结果接到与其它场景相同的
 * 建议通路上，并把开关与用户划掉两件事转告给它。
 *
 * @param host 即时建议控制器的宿主接口：读开关、展示与撤回建议、记录日志。
 */
internal class ImmediateSuggestionKeepAwake(
    context: Context,
    private val host: ImmediateSuggestionController.Host,
) {
    private val controller =
        PreSleepKeepAwakeController(
            context,
            object : PreSleepKeepAwakeController.Host {
                override fun isEnabled(): Boolean =
                    host.isSuggestionEnabled(ImmediateSuggestionTypes.KEEP_AWAKE)

                override fun foregroundPackage(): String? = host.getForegroundPackage()

                override fun showKeepAwakeSuggestion(engage: () -> Unit) {
                    host.showSuggestion(
                        ImmediateSuggestionController.Suggestion(
                            ImmediateSuggestionTypes.KEEP_AWAKE,
                            context.packageName,
                            MaterialSuggestionIcon(MaterialSuggestionIcon.KEEP_AWAKE),
                            null,
                            "保持常亮",
                            "屏幕即将变暗，点击保持常亮",
                            engage,
                            // 0 = 跟随「气泡停留」设置：停留多久由用户定，到时自己消失。
                            ImmediateSuggestionTypes.USE_BUBBLE_TIMEOUT,
                        ),
                    )
                }

                override fun dismissSuggestion(id: String) {
                    host.dismissSuggestion(id)
                }

                override fun log(code: String, error: Throwable?) {
                    host.logSuggestion(code, error)
                }
            },
        )

    /** 「保持常亮」建议跟随自己的开关：总开关或该项关闭时立即停止半暗检测，不留常亮窗口与锁。 */
    fun syncEnabled() {
        controller.setEnabled(host.isSuggestionEnabled(ImmediateSuggestionTypes.KEEP_AWAKE))
    }

    /** 用户亲手划掉建议气泡：冷却在下一轮变暗起点解除，下一轮变暗照常再弹。 */
    fun onSuggestionDismissedByUser() {
        controller.onSuggestionDismissedByUser()
    }
}

/**
 * 屏幕翻译的系统侧代启。
 *
 * `com.coloros.translate` 的 `ScreenTranslationService` 要求调用方持有
 * `com.oplus.permission.safe.AI_APP` 权限——system_server（uid 1000）调用会被拒
 * （`am` 直接报 `Error: Not found`），而 SystemUI / 桌面 / 设置持有该权限。
 *
 * 模块本来就在 SystemUI 里有气泡子系统，所以把"启动翻译"这一件事转给 SystemUI 代发：
 * 两个进程之间只有一条单向广播，不传数据、不需要回执。
 */
internal class TranslationRelay(private val context: Context) {
    private val TAG = "FreeTranslationRelay"

    fun start() {
        runCatching {
            context.registerReceiver(
                receiver,
                IntentFilter(ACTION_REQUEST),
                Context.RECEIVER_EXPORTED,
            )
        }.onSuccess { Log.w(TAG, "TRANSLATION_RELAY_REGISTERED", null) }
            .onFailure { Log.w(TAG, "TRANSLATION_RELAY_REGISTER_FAILED", it) }
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(receiverContext: Context?, intent: Intent?) {
            if (intent?.action != ACTION_REQUEST) return
            // 合法发送方仅 system_server（ToolLaunchDispatcher 翻译代启）；requester 字符串可伪造，
            // 据此校验共享身份 UID，伪造广播丢弃。
            val senderUid = runCatching { sentFromUid }.getOrNull() ?: -1
            if (senderUid != Process.SYSTEM_UID) {
                Log.w(TAG, "TRANSLATION_RELAY_FOREIGN_SENDER_$senderUid", null)
                return
            }
            if (intent.getStringExtra(EXTRA_REQUESTER) != REQUESTER_PACKAGE) return
            launch(receiverContext ?: context)
        }
    }

    private fun launch(context: Context) {
        val service = runCatching {
            context.packageManager
                .queryIntentServices(Intent(ACTION_TRANSLATE), PackageManager.ResolveInfoFlags.of(0))
                .firstOrNull()
                ?.serviceInfo
        }.getOrNull()
        if (service == null) {
            Log.w(TAG, "TRANSLATION_RELAY_NO_SERVICE", null)
            return
        }
        // 服务为 START_STICKY，且进程内持有「已初始化」静态标志：先让其自行退出再启动，
        // 否则第二次点击不会重新显示。
        runCatching {
            context.sendBroadcast(Intent(ACTION_EXIT).setPackage(service.packageName))
        }
        Log.w(TAG, "TRANSLATION_RELAY_LAUNCH_" + service.packageName, null)
        Handler(Looper.getMainLooper()).postDelayed({
            val started = runCatching {
                context.startForegroundService(
                    Intent(ACTION_TRANSLATE).setClassName(service.packageName, service.name),
                )
            }.onFailure { Log.w(TAG, "TRANSLATION_RELAY_START_FAILED", it) }.isSuccess
            Log.w(TAG, "TRANSLATION_RELAY_START_" + started, null)
        }, RESTART_DELAY_MS)
    }

    internal companion object {
        const val ACTION_REQUEST = "io.github.hoerire.free.action.START_SCREEN_TRANSLATION"
        const val EXTRA_REQUESTER = "requester"
        const val REQUESTER_PACKAGE = KnownPackages.MODULE

        private const val ACTION_TRANSLATE = ToolLaunchPolicy.ACTION_GLOBAL_TRANSLATION
        private const val ACTION_EXIT = "oplus.intent.action.GLOBAL_TRANSLATION_EXIT"
        private const val RESTART_DELAY_MS = 350L
    }
}
