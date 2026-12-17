package io.github.hoerire.free.framework

import androidx.compose.runtime.Immutable
import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.config.KnownPackages

/**
 * 模块侧保存的「与框架的连接」快照。
 *
 * 所有字段都是值语义：每次状态迁移构造一份新的，Compose 侧直接比较即可。
 */
@Immutable
internal data class FrameworkConnectionState(
    val status: FrameworkConnectionStatus = FrameworkConnectionStatus.Waiting,
    /**
     * 框架服务已绑定，且能力探测（远程偏好 + 作用域申请）通过。
     *
     * 它不代表已有进程加载了模块；「是否真的生效」由 [status] 表达。
     */
    val serviceAvailable: Boolean = false,
    val frameworkName: String? = null,
    val frameworkVersion: String? = null,
    val apiVersion: Int? = null,
    val settings: ModuleSettingsSnapshot = ModuleSettingsSnapshot(),
    val grantedScopes: Set<String> = emptySet(),
    /** LSPosed 里本模块的完整作用域包名（用于重启所有作用域，含 system 伪条目）。 */
    val moduleScopes: Set<String> = emptySet(),
    /** 当前正在运行、已加载本模块的作用域包名（不含 system_server，用于确定需要重启的进程）。 */
    val runningScopePackages: Set<String> = emptySet(),
    /**
     * 当前系统是否为受支持系统（ColorOS 15/16/17 为 true；非 ColorOS 为 false）。
     *
     * 由仓库按 ColorOsPlatform 的实际检测结果写入，是界面所有可改选项与写入门禁的统一总闸：
     * 非 ColorOS 时 settingsEditable / canChangeSettings / canRequestScope 全部为 false，
     * 各设置页沿用原有 enabled = state.settingsEditable 链路即可整体置灰，不会漏项；
     * ColorOS 15/16/17 保持 true，版本特定限制仍由 ColorOsSupportPolicy 单独判定。
     */
    val systemSupported: Boolean = true,
    val isUpdating: Boolean = false,
    val isRequestingScope: Boolean = false,
    val issue: FrameworkConnectionIssue? = null,
) {
    /** 还没拿到的必需作用域。 */
    val missingScopes: Set<String>
        get() = REQUIRED_SCOPES.minus(grantedScopes)

    private val scopeReplySettled: Boolean
        get() = !isRequestingScope

    private val scopesAllGranted: Boolean
        get() = missingScopes.isEmpty()

    /**
     * 写入门禁：已连接，或诊断模式打开且框架服务可用。
     *
     * 诊断模式放开的只有「必须有已注入进程」这一条：模块更新后进程还跑着旧代码，
     * 状态会停在 Waiting；此时仍允许把配置写进框架远程偏好，重启后全部生效。
     * 作用域仍要求齐全——缺作用域时写入根本到不了目标进程，放宽没有意义。
     *
     * 这里只管「能不能写」；代码本身不能热更新，所以文案只能说
     * 「更新后可直接改配置，重启后全部生效」。
     */
    private val writeAllowed: Boolean
        get() = systemSupported && (
            status == FrameworkConnectionStatus.Connected ||
                (settings.verboseLogEnabled && serviceAvailable)
        )

    /** 完整门禁：写入进行中会挡住下一次写入。 */
    val canChangeSettings: Boolean
        get() = writeAllowed && !isUpdating && scopeReplySettled && scopesAllGranted

    /**
     * 控件可用性：与 [canChangeSettings] 的差别是忽略 [isUpdating]。
     *
     * 每笔写入都会短暂置起 isUpdating，若控件跟着变灰，整页开关会在同一帧内集体失效再恢复，
     * 观感就是页面抖一下。写入本身在单线程队列里串行，不靠禁用交互来防重。
     */
    val settingsEditable: Boolean
        get() = writeAllowed && scopeReplySettled && scopesAllGranted

    /** 申请作用域只要求服务可用，不要求已有进程注入模块；非 ColorOS 同样禁用。 */
    val canRequestScope: Boolean
        get() = systemSupported &&
            serviceAvailable &&
            !isUpdating &&
            scopeReplySettled &&
            missingScopes.isNotEmpty()

    companion object {
        /** 必须被授权的三个作用域，顺序即申请单与诊断页的展示顺序。 */
        val REQUIRED_SCOPES: Set<String> = linkedSetOf(
            KnownPackages.SYSTEM, KnownPackages.LAUNCHER, KnownPackages.SIDEBAR,
        )
    }
}

internal enum class FrameworkConnectionStatus {
    Waiting, Connected, Incompatible, Error,
}

internal enum class FrameworkConnectionIssue {
    ServiceApiTooOld, RemoteCapabilityMissing, SystemCapabilityMissing,
    MultipleServices, ConnectionFailed, WriteFailed, ScopeRequestFailed,
}
