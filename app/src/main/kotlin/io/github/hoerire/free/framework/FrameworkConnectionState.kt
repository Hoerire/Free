package io.github.hoerire.free.framework

import androidx.compose.runtime.Immutable
import io.github.hoerire.free.config.ModuleSettingsSnapshot

@Immutable
internal data class FrameworkConnectionState(
    val status: FrameworkConnectionStatus = FrameworkConnectionStatus.Waiting,
    /**
     * 框架服务已绑定且能力检查通过。
     *
     * 它只表示能读写远程偏好、申请作用域，不表示任何进程已加载模块；
     * 「已连接」还要看 [status]（由正在运行的已注入进程决定）。
     */
    val serviceAvailable: Boolean = false,
    val frameworkName: String? = null,
    val frameworkVersion: String? = null,
    val apiVersion: Int? = null,
    val settings: ModuleSettingsSnapshot = ModuleSettingsSnapshot(),
    val grantedScopes: Set<String> = emptySet(),
    val isUpdating: Boolean = false,
    val isRequestingScope: Boolean = false,
    val issue: FrameworkConnectionIssue? = null,
) {
    val missingScopes: Set<String>
        get() = REQUIRED_SCOPES - grantedScopes

    val canChangeSettings: Boolean
        get() =
            writeGateOpen &&
                !isUpdating &&
                !isRequestingScope &&
                missingScopes.isEmpty()

    /**
     * 与 [canChangeSettings] 的区别是忽略 [isUpdating]。
     *
     * 每次写入配置都会短暂置起 isUpdating，若控件可用性随之翻转，
     * 整页开关会在同一帧内集体变灰再恢复，观感就是页面抖一下。
     * 写入本身在单线程队列里串行执行，不依赖禁用交互来防重。
     */
    val settingsEditable: Boolean
        get() =
            writeGateOpen &&
                !isRequestingScope &&
                missingScopes.isEmpty()

    /**
     * 写入门禁：已连接，或诊断模式打开且框架服务可用。
     *
     * 诊断模式放宽的只有「必须有已注入进程」这一条：模块更新后进程还跑着旧代码，
     * 状态会停在 Waiting；此时仍允许把配置写进框架远程偏好，重启后全部生效。
     * 作用域仍要求完整——缺作用域时写入根本到不了目标进程，放宽也没有意义。
     *
     * 注意这里只管「能不能写」。代码本身不能热更新，没重启的进程仍是旧实现，
     * 因此文案只能说「更新后可直接改配置，重启后全部生效」。
     */
    private val writeGateOpen: Boolean
        get() =
            status == FrameworkConnectionStatus.Connected ||
                (settings.verboseLogEnabled && serviceAvailable)

    /** 申请作用域只需要框架服务，不要求模块已经在某个进程里跑起来。 */
    val canRequestScope: Boolean
        get() =
            serviceAvailable &&
                !isUpdating &&
                !isRequestingScope &&
                missingScopes.isNotEmpty()

    companion object {
        val REQUIRED_SCOPES: Set<String> =
            linkedSetOf(
                "system",
                "com.android.launcher",
                "com.coloros.smartsidebar",
            )
    }
}

internal enum class FrameworkConnectionStatus {
    Waiting,
    Connected,
    Incompatible,
    Error,
}

internal enum class FrameworkConnectionIssue {
    ServiceApiTooOld,
    RemoteCapabilityMissing,
    SystemCapabilityMissing,
    MultipleServices,
    ConnectionFailed,
    WriteFailed,
    ScopeRequestFailed,
}
