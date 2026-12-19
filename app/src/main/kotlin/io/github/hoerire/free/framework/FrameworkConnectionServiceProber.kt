package io.github.hoerire.free.framework

import android.util.Log
import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.platform.coloros.ColorOsPlatform
import io.github.libxposed.service.HookedTarget
import io.github.libxposed.service.XposedService

private const val TAG = ModuleLog.TAG
private const val METADATA_LIMIT = 80

/**
 * 框架服务调用：探测一个已绑定的服务，并把结果组装成要发布的快照。
 *
 * 探测不保存状态；服务的登记与状态迁移由 FrameworkConnectionServiceRegistry 负责。
 */
internal object FrameworkConnectionServiceProber {
    /**
     * 探测一个已绑定的服务：API 版本与能力位、远程偏好里的设置、模块作用域、已注入进程。
     *
     * 框架服务调用抛出的异常一律折成带原因的快照，不向上传递。
     */
    fun probe(service: XposedService): FrameworkConnectionProbeOutcome<XposedService> {
        val meta = FrameworkConnectionProbeMeta()
        return try {
            val api = service.apiVersion
            meta.api = api
            meta.name = service.frameworkName.normalizedMetadata()
            meta.version = service.frameworkVersion.normalizedMetadata()
            val caps = service.frameworkProperties
            val unsupported =
                when {
                    api < XposedService.API_102 -> FrameworkConnectionIssue.ServiceApiTooOld
                    caps and XposedService.PROP_CAP_REMOTE == 0L ->
                        FrameworkConnectionIssue.RemoteCapabilityMissing
                    caps and XposedService.PROP_CAP_SYSTEM == 0L ->
                        FrameworkConnectionIssue.SystemCapabilityMissing
                    else -> null
                }
            if (unsupported != null) return incompatible(meta, unsupported)
            val prefs = service.getRemotePreferences(ModulePreferences.GROUP)
            val settings =
                FrameworkConnectionRemotePreferences.readOrRepair(prefs)
                    ?: return failed(meta, FrameworkConnectionIssue.WriteFailed)
            val moduleScope = service.scope
            val granted =
                moduleScope.filterTo(linkedSetOf()) { id ->
                    id in FrameworkConnectionState.REQUIRED_SCOPES
                }
            // 以 system_server 为准：只有它加载了本版本模块，核心功能才算生效。
            // 仅绑定 Service、或只更新了桌面 / SystemUI 都不算已连接。
            val injected = service.runningTargets
            val marks = injected.map { target ->
                RunningTarget(
                    uid = target.uid,
                    upToDate = target.state == HookedTarget.State.UP_TO_DATE,
                )
            }
            val systemActive = FrameworkConnectionPolicy.isModuleActive(marks)
            val runningScopePackages =
                injected
                    .map { target -> target.processName.substringBefore(':') }
                    .filter { it.isNotBlank() }
                    .toSet()
            val detail = injected.joinToString(",") { target ->
                target.processName + "#" + target.uid + ":" + target.state.name
            }
            val counts = "FRAMEWORK_TARGETS_n" + injected.size + "_up" + marks.count { it.upToDate }
            Log.i(TAG, counts + "_sys" + (if (systemActive) 1 else 0) + "_targets" + detail)
            val status =
                if (systemActive) {
                    FrameworkConnectionStatus.Connected
                } else {
                    FrameworkConnectionStatus.Waiting
                }
            val ready =
                stateFrom(
                    meta = meta,
                    status = status,
                    settings = settings,
                    scopes = granted,
                    moduleScopes = moduleScope.filterTo(linkedSetOf()) { it.isNotBlank() },
                    runningScopePackages = runningScopePackages,
                    bound = true,
                    systemSupported = ColorOsPlatform.isColorOs,
                )
            FrameworkConnectionProbeOutcome(FrameworkConnectionServiceLink(service, prefs, ready), ready)
        } catch (_: XposedService.ServiceException) {
            failed(meta)
        } catch (_: UnsupportedOperationException) {
            incompatible(meta, FrameworkConnectionIssue.RemoteCapabilityMissing)
        } catch (_: SecurityException) {
            failed(meta)
        } catch (_: RuntimeException) {
            failed(meta)
        }
    }

    /**
     * 组装一份快照；探测失败时用同一个入口，保证「已读到的元信息」不丢。
     *
     * @param systemSupported 当前系统是否受支持；由调用方读取，登记表因此可以在 JVM 单测中替换它。
     */
    fun stateFrom(
        meta: FrameworkConnectionProbeMeta,
        status: FrameworkConnectionStatus,
        issue: FrameworkConnectionIssue? = null,
        settings: ModuleSettingsSnapshot = ModuleSettingsSnapshot(),
        scopes: Set<String> = emptySet(),
        moduleScopes: Set<String> = emptySet(),
        runningScopePackages: Set<String> = emptySet(),
        bound: Boolean = false,
        systemSupported: Boolean,
    ): FrameworkConnectionState =
        FrameworkConnectionState(
            status = status,
            serviceAvailable = bound,
            frameworkName = meta.name,
            frameworkVersion = meta.version,
            apiVersion = meta.api,
            settings = settings,
            grantedScopes = scopes,
            moduleScopes = moduleScopes,
            runningScopePackages = runningScopePackages,
            systemSupported = systemSupported,
            issue = issue,
        )

    private fun incompatible(
        meta: FrameworkConnectionProbeMeta,
        issue: FrameworkConnectionIssue,
    ): FrameworkConnectionProbeOutcome<XposedService> =
        FrameworkConnectionProbeOutcome(
            null,
            stateFrom(meta, FrameworkConnectionStatus.Incompatible, issue, systemSupported = ColorOsPlatform.isColorOs),
        )

    private fun failed(
        meta: FrameworkConnectionProbeMeta,
        issue: FrameworkConnectionIssue = FrameworkConnectionIssue.ConnectionFailed,
    ): FrameworkConnectionProbeOutcome<XposedService> =
        FrameworkConnectionProbeOutcome(
            null,
            stateFrom(meta, FrameworkConnectionStatus.Error, issue, systemSupported = ColorOsPlatform.isColorOs),
        )

    /** 框架名称与版本只用于展示；超长或空白的内容不进入快照。 */
    private fun String.normalizedMetadata(): String? =
        trim().take(METADATA_LIMIT).ifEmpty { null }
}

/** 探测途中逐步填入的框架元信息；中途抛异常时已填的部分仍要上报。 */
internal class FrameworkConnectionProbeMeta {
    var name: String? = null
    var version: String? = null
    var api: Int? = null
}
