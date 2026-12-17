package io.github.hoerire.free.logic
import io.github.hoerire.free.config.KnownPackages

/** 重启所有作用域被拦截的原因；null 表示可以执行。 */
internal enum class ScopeRestartBlock {
    /** 框架服务不可用：未安装/未启用 LSPosed，或模块未在 LSPosed 中启用。 */
    FrameworkUnavailable,
    /** 模块总开关已关闭。 */
    ModuleDisabled,
    /** 模块作用域里没有任何可重启的包。 */
    NoScopes,
    /** 已有重启请求在处理中。 */
    RequestInFlight,
}

internal data class ScopeRestartReadiness(
    val canRestart: Boolean,
    val block: ScopeRestartBlock?,
)

/**
 * 重启所有作用域的纯逻辑：作用域过滤、门禁、确认校验、发送者校验与 PID 判定。
 *
 * 关键点：
 * - 门禁**不要求 system_server 已加载当前版本**（模块更新后它通常还是旧版，
 *   此时正是需要重启各作用域的场景）；只要求 LSPosed 服务可用、模块未停用且作用域列表非空。
 * - 系统框架（system_server）硬排除。
 * - 系统桌面（HOME/Launcher）也是重启目标（日志实测重启 SystemUI 不会自动重启桌面）；
 *   旧版桌面没有新 hook 时需要辅助进程强制重启并重新拉起，所以单独提供桌面识别供兜底流程使用。
 */
internal object ScopeRestartPolicy {
    /** 硬限制：系统框架（system_server）与模块应用自身不参与重启。 */
    private val EXCLUDED_SCOPES =
        setOf(
            KnownPackages.SYSTEM,
            KnownPackages.ANDROID,
            KnownPackages.SYSTEM_SERVER,
            KnownPackages.MODULE,
        )

    /** 过滤出可重启的作用域（包名）：只排除系统框架、模块自身、空项与重复项；桌面照常纳入。 */
    fun restartableScopes(scopes: Collection<String>): List<String> =
        scopes
            .asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && it !in EXCLUDED_SCOPES }
            .distinct()
            .sorted()
            .toList()

    /**
     * 是否系统桌面（HOME/Launcher）：
     * - 由 PackageManager 解析出的 HOME 包（homePackages，兼容任意厂商/第三方桌面包名）；
     * - 以及包名里带 launcher 语义段的常见桌面（com.android.launcher / launcher3 / 厂商 launcher）。
     */
    fun isHomeOrLauncher(
        packageName: String,
        homePackages: Set<String> = emptySet(),
    ): Boolean {
        val normalized = packageName.trim()
        if (normalized.isEmpty()) return false
        if (normalized in homePackages) return true
        val segments = normalized.lowercase().split('.')
        return segments.any { segment ->
            segment == "launcher" ||
                segment == "launcher2" ||
                segment == "launcher3" ||
                segment.startsWith("launcher")
        }
    }

    /** 本次重启目标里的桌面包（用于旧版无 hook 时走辅助重启，以及新版自重启后重新拉起进程）。 */
    fun launcherScopes(scopes: Collection<String>, homePackages: Set<String>): Set<String> =
        scopes.filterTo(linkedSetOf()) { isHomeOrLauncher(it, homePackages) }

    /**
     * 计算本次真正要重启的作用域包：
     * - 已知在运行的作用域（runningScopes 非空时只取运行中的）；
     * - 系统桌面（HOME/Launcher）无论是否出现在 LSPosed 的运行目标快照里都必须纳入：
     *   旧版桌面进程可能早于模块/框架服务启动，runningTargets 里没有它（实测日志中桌面
     *   没有收到任何请求、也没走辅助重启），而桌面正是更新后最需要重启的目标；它的
     *   辅助重启路径自带结束旧进程与拉起新进程能力，不依赖运行快照。
     * 运行列表拿不到（为空）时退回全部可重启作用域。
     */
    fun restartTargets(
        scopes: Collection<String>,
        runningScopes: Collection<String>,
        homePackages: Set<String> = emptySet(),
    ): List<String> {
        val all = restartableScopes(scopes)
        val running = runningScopes.toSet()
        val filtered = if (running.isEmpty()) all else all.filter { it in running }
        val active = filtered.ifEmpty { all }
        val launchers = launcherScopes(all, homePackages)
        return (active + launchers).distinct().sorted()
    }

    fun evaluate(
        serviceAvailable: Boolean,
        moduleEnabled: Boolean,
        scopes: Collection<String>,
        requestInFlight: Boolean,
    ): ScopeRestartReadiness {
        val block =
            when {
                !serviceAvailable -> ScopeRestartBlock.FrameworkUnavailable
                !moduleEnabled -> ScopeRestartBlock.ModuleDisabled
                restartableScopes(scopes).isEmpty() -> ScopeRestartBlock.NoScopes
                requestInFlight -> ScopeRestartBlock.RequestInFlight
                else -> null
            }
        return ScopeRestartReadiness(canRestart = block == null, block = block)
    }

    /** 所有目标都拿到新 PID 确认才算「所有作用域已重启」；目标为空不算成功。 */
    fun isAllRestarted(completed: Int, total: Int): Boolean = total > 0 && completed >= total

    /** 真正执行前必须同时满足：用户在确认弹窗里确认过，且当下仍满足全部门禁。 */
    fun acceptsRestart(confirmed: Boolean, readiness: ScopeRestartReadiness): Boolean =
        confirmed && readiness.canRestart

    /**
     * 发送者校验：只接受指定包名对应 UID 的请求/回执；
     * 未知 UID、UID 查询失败或包名不匹配一律拒绝。
     */
    fun isTrustedSender(
        senderUid: Int,
        packagesForUid: Collection<String>?,
        expectedPackage: String,
    ): Boolean {
        if (senderUid <= 0) return false
        val packages = packagesForUid ?: return false
        return packages.any { it == expectedPackage }
    }

    /** 系统自动拉起新进程后 PID 必然变化；旧 PID 的任何回执都不算重启完成。 */
    fun isRestartCompleted(pidBefore: Int, pidAfter: Int): Boolean =
        pidBefore > 0 && pidAfter > 0 && pidAfter != pidBefore

    /** 多进程作用域：新 PID 不在旧 PID 集合里才算该包已有新进程。 */
    fun isNewProcess(oldPids: Set<Int>, newPid: Int): Boolean =
        newPid > 0 && oldPids.isNotEmpty() && newPid !in oldPids
}
