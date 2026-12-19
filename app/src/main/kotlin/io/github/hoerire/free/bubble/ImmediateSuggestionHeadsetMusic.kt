package io.github.hoerire.free.bubble

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import io.github.hoerire.free.logic.ImmediateSuggestionTriggerRules
import io.github.hoerire.free.logic.ImmediateSuggestionTypes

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
