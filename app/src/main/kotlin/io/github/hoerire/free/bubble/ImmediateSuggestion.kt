package io.github.hoerire.free.bubble

import android.content.BroadcastReceiver
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.hardware.camera2.CameraManager
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import io.github.hoerire.free.logic.ImmediateSuggestionTorchState
import io.github.hoerire.free.logic.ImmediateSuggestionTorchStep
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
 * 「耳机音乐」「应用安装」「复制内容」「文件保存」四个场景共用。是否弹出由各场景与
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

    /** 文档：折角纸张，对应文件保存建议。 */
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
