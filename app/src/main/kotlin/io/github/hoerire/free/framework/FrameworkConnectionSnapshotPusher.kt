package io.github.hoerire.free.framework

import android.app.BroadcastOptions
import android.content.Context
import android.content.Intent
import android.os.Bundle
import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.config.PinnedTargetCodec
import io.github.hoerire.free.config.SettingsBridge

/**
 * 把整份设置推送给各宿主进程。
 *
 * 远程偏好里的提交才是权威值；广播只是让正在运行的进程立刻换内存配置。
 * 每笔写入都整份推送：宿主进程里跨进程 SharedPreferences 的变更监听不可靠，
 * 只推固定项会让诊断模式这类开关停在旧快照里。
 * 广播带发起者身份，接收方据此校验 UID；缺完整载荷时它们会回来重读远程偏好。
 *
 * @param appContext 发送广播使用的上下文。
 * @param targets 本次推送要覆盖的包名集合；每次推送时读取一次，取最新的作用域。
 */
internal class FrameworkConnectionSnapshotPusher(
    private val appContext: Context,
    private val targets: () -> Set<String>,
) {
    fun push(settings: ModuleSettingsSnapshot) {
        val options = BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle()
        val payload = Bundle()
        SettingsBridge.putMap(payload, SettingsBridge.encode(settings))
        payload.putString(ModulePreferences.EXTRA_PINNED_TARGETS, PinnedTargetCodec.encodeList(settings.pinnedTargets))
        payload.putBoolean(ModulePreferences.EXTRA_PINS_SAVED, settings.pinsSaved)
        payload.putBoolean(ModulePreferences.EXTRA_MODULE_ENABLED, settings.enabled)
        val action = ModulePreferences.ACTION_PINNED_TARGETS_CHANGED
        for (target in targets()) {
            val intent = Intent(action).setPackage(target).putExtras(payload)
            try {
                appContext.sendBroadcast(intent, null, options)
            } catch (ignored: RuntimeException) {
                // 目标进程不在，它下次启动会主动来取整份快照。
            }
        }
    }
}
