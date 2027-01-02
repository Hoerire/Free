package io.github.hoerire.free.logic.settings

import io.github.hoerire.free.config.FluidCloudSettingsRules
import io.github.hoerire.free.config.KnownPackages
import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.config.PinnedTarget
import io.github.hoerire.free.config.PinnedTargetCodec
import io.github.hoerire.free.config.RadialGroup
import io.github.hoerire.free.config.ZoomScenario

/**
 * 设置快照推送目标的选取：静态兜底 + 框架回报的完整作用域 + 当前已加载模块的运行进程。
 *
 * 用户后加的作用域、自由浮窗设置宿主与旧版 MediaProvider 都要覆盖，
 * 否则这些进程改完设置需重启才生效。
 */
internal object FrameworkConnectionPushTargets {
    /** 静态兜底目标；拿不到框架作用域信息时仍覆盖全部已知作用域包。 */
    private val FALLBACK_TARGETS = listOf(
        KnownPackages.ANDROID,
        KnownPackages.LAUNCHER,
        KnownPackages.LAUNCHER3,
        KnownPackages.OPLUS_LAUNCHER,
        KnownPackages.OPLUS_OHOME,
        KnownPackages.SYSTEM_UI,
        KnownPackages.SIDEBAR,
        KnownPackages.ZOOM_SETTINGS,
        KnownPackages.MEDIA_PROVIDER,
        KnownPackages.MEDIA_PROVIDER_LEGACY,
    )

    /** 框架作用域里的伪条目（不是真实包名），不能作为广播目标。 */
    private val PSEUDO_SCOPE_TARGETS = setOf(
        KnownPackages.SYSTEM,
        KnownPackages.SYSTEM_SERVER,
    )

    /**
     * 本次推送要覆盖的包名集合。
     *
     * 静态兜底排在最前，其后依次是模块作用域与运行中的作用域包；重复的包只保留首次出现的位置。
     * 空白条目与伪条目跳过。
     */
    fun select(
        moduleScopes: Set<String>,
        runningScopePackages: Set<String>,
    ): Set<String> =
        linkedSetOf<String>().apply {
            addAll(FALLBACK_TARGETS)
            moduleScopes.forEach { pkg ->
                if (isBroadcastable(pkg)) add(pkg)
            }
            runningScopePackages.forEach { pkg ->
                if (isBroadcastable(pkg)) add(pkg)
            }
        }

    private fun isBroadcastable(packageName: String): Boolean =
        packageName.isNotBlank() && packageName !in PSEUDO_SCOPE_TARGETS
}

/**
 * 一次手势只修改一项。实例同时是排队凭据，不能按内容相等出队（加、删、再加）。
 * 预览和写入共用同一算法；写入时的分组成员与顺序以串行队列最新快照为准。
 */
internal sealed class PinnedEdit(val group: RadialGroup, val target: PinnedTarget) {
    class Add(group: RadialGroup, target: PinnedTarget) : PinnedEdit(group, target)
    class Remove(group: RadialGroup, target: PinnedTarget) : PinnedEdit(group, target)

    /** 只移动被拖动项，以最后跨过的条目定位；任一项已移除时不复活它。 */
    class Move(
        group: RadialGroup,
        target: PinnedTarget,
        val anchor: PinnedTarget,
        val after: Boolean,
    ) : PinnedEdit(group, target)

    companion object {
        fun fromDrag(
            group: RadialGroup,
            target: PinnedTarget,
            before: List<PinnedTarget>,
            order: List<PinnedTarget>,
        ): Move? {
            val from = before.indexOf(target)
            val to = order.indexOf(target)
            if (from < 0 || to < 0 || from == to) return null
            val after = to > from
            val anchor = order.getOrNull(if (after) to - 1 else to + 1) ?: return null
            return Move(group, target, anchor, after)
        }
    }

    fun applyTo(current: ModuleSettingsSnapshot): ModuleSettingsSnapshot {
        val pins = current.pinsFor(group)
        val next = when (this) {
            // 相对类名与完整类名可能指向同一入口，先规范化再判跨组冲突。
            is Add -> pins + (PinnedTargetCodec.decode(PinnedTargetCodec.encode(target)) ?: return current)
            is Remove -> pins - target
            is Move -> {
                if (target !in pins || anchor !in pins || target == anchor) return current
                val moved = (pins - target).toMutableList()
                moved.add(moved.indexOf(anchor) + (if (after) 1 else 0), target)
                moved
            }
        }
        val merged = FrameworkConnectionSettingsMerge.pinnedTargets(current, group, next)
        // 重复操作、跨组冲突、超容量都不应单独置起 pinsSaved。
        return if (merged.pinsFor(group) == pins) current else merged
    }
}

/**
 * 设置写入前的内容合并：把界面提交的修改折进当前快照，并维护设置版本号。
 *
 * 合并与版本号在同一步完成：
 * - 先把与状态栏显示方式冲突的内容浮层归为关闭（[FluidCloudSettingsRules.normalizeContentOverlay]），
 *   再比较内容，避免把界面误提交的内容浮层重新落盘；
 * - 只比内容，不比版本号，否则每一笔提交都会被当成有变化而落盘；
 * - 每落一笔设置就抬一版，接收方据此丢弃自己的过期读数（见 ProcessConfiguration）。
 */
internal object FrameworkConnectionSettingsMerge {
    /**
     * 把 [change] 应用到 [current]，按 [FluidCloudSettingsRules] 规整内容浮层后得到待写入的快照。
     *
     * @param fluidCloudSupported 灵动通知在当前系统是否生效，由调用方按 ColorOS 17+ 判定传入。
     * @return 内容没有变化时为 null，调用方据此整笔放弃：不抬版本号，也不进入写入流程。
     */
    fun merge(
        current: ModuleSettingsSnapshot,
        fluidCloudSupported: Boolean = true,
        change: (ModuleSettingsSnapshot) -> ModuleSettingsSnapshot,
    ): ModuleSettingsSnapshot? {
        val requested = change(current)
        val changed =
            FluidCloudSettingsRules.normalizeContentOverlay(requested, fluidCloudSupported)
        if (changed.copy(revision = current.revision) == current) return null
        return changed.copy(revision = current.revision + 1)
    }

    /**
     * 左右两侧的底角开关。
     *
     * 两侧同时提交关闭时按两侧开启保存：底角手势总开关另有一个字段，
     * 这样总开关打开时始终至少有一侧底角可以呼出菜单。
     */
    fun cornerSides(
        current: ModuleSettingsSnapshot,
        leftEnabled: Boolean,
        rightEnabled: Boolean,
    ): ModuleSettingsSnapshot {
        val bothOff = !leftEnabled && !rightEnabled
        return current.copy(
            leftCornerEnabled = leftEnabled || bothOff,
            rightCornerEnabled = rightEnabled || bothOff,
        )
    }

    /** 隐藏图标的键：去掉首尾空白并去重，顺序按提交的保留。 */
    fun hiddenStatusIcons(
        current: ModuleSettingsSnapshot,
        keys: List<String>,
    ): ModuleSettingsSnapshot =
        current.copy(hiddenStatusIcons = keys.map { it.trim() }.distinct())

    /** 包名列表的规整：换行拼接后逐条校验，非法条目丢弃、重复条目去重。 */
    fun decodePackageList(raw: List<String>): List<String> =
        ModulePreferences.decodePackages(raw.joinToString("\n"))

    /** 滚动通知过滤列表的规整：按气泡键的格式（包名，或 `包名#userId`）过滤后回写。 */
    fun statusScrollExcluded(keys: List<String>): List<String> =
        ModulePreferences.decodeBubbleKeys(ModulePreferences.encodeBubbleKeys(keys))

    /**
     * 按场景排除：只改 [scenario] 的名单，其余场景不动。
     *
     * 名单清空后移除该场景的条目，不保留空列表。
     */
    fun zoomSceneExcluded(
        current: ModuleSettingsSnapshot,
        scenario: ZoomScenario,
        packages: List<String>,
    ): ModuleSettingsSnapshot {
        val table = current.zoomSceneExcluded.toMutableMap()
        val cleaned = decodePackageList(packages)
        if (cleaned.isEmpty()) {
            table.remove(scenario)
        } else {
            table[scenario] = cleaned
        }
        return current.copy(zoomSceneExcluded = table)
    }

    /**
     * 某一组菜单的固定项。
     *
     * 同一项不允许同时出现在两组：写入前按另一组过滤一遍，界面拦截之外再兜一层。
     * 写入默认组时同时标记固定项已保存；第二组不参与该标记。
     */
    fun pinnedTargets(
        current: ModuleSettingsSnapshot,
        group: RadialGroup,
        components: List<PinnedTarget>,
    ): ModuleSettingsSnapshot {
        val takenElsewhere = current.pinsFor(group.opposite).toSet()
        val kept = PinnedTargetCodec.normalize(components.filterNot { pin -> pin in takenElsewhere })
        return when (group) {
            RadialGroup.Primary -> current.copy(pinsSaved = true, pinnedTargets = kept)
            RadialGroup.Alternate -> current.copy(alternatePinnedTargets = kept)
        }
    }
}

/**
 * 设置写入的门禁判定：一笔写入是走普通门禁，还是靠「打开诊断模式」这一次放行。
 *
 * 诊断模式是唯一不依赖「已连接」的写入。模块更新后进程还没重启时状态停在 Waiting，
 * 这个开关若也要等到「已连接」才能写，「更新后可直接改配置」就永远打不开。
 * 因此只放行「关 → 开」那一次：打开之后其余设置走普通门禁的放宽规则；
 * 关闭时诊断模式处于已开启状态，普通门禁本身就放行。
 */
internal object FrameworkConnectionWriteGate {
    /**
     * 这笔写入是否放行。
     *
     * @param ordinaryGate 普通门禁当前是否放行，即已连接，或诊断模式打开且框架服务可用。
     * @param diagnosticUnlock 这笔写入是否恰好是打开诊断模式的那一次；普通门禁已经放行时不再求值。
     */
    fun permits(ordinaryGate: Boolean, diagnosticUnlock: () -> Boolean): Boolean =
        ordinaryGate || diagnosticUnlock()

    /**
     * 打开诊断模式这一次是否放行。
     *
     * 作用域仍要求齐全，写入进行中与作用域申请回复未到时都不放行：
     * 缺作用域时写入根本到不了目标进程，放宽没有意义。
     *
     * @param nextVerboseLogEnabled 这笔写入之后的诊断模式开关。
     * @param verboseLogEnabled 当前的诊断模式开关。
     * @param serviceAvailable 框架服务是否已绑定且能力探测通过。
     * @param scopesAllGranted 必需作用域是否已全部授权。
     */
    fun diagnosticUnlock(
        nextVerboseLogEnabled: Boolean,
        verboseLogEnabled: Boolean,
        serviceAvailable: Boolean,
        scopesAllGranted: Boolean,
        isUpdating: Boolean,
        isRequestingScope: Boolean,
        systemSupported: Boolean,
    ): Boolean =
        nextVerboseLogEnabled &&
            !verboseLogEnabled &&
            serviceAvailable &&
            scopesAllGranted &&
            !isUpdating &&
            !isRequestingScope &&
            systemSupported
}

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
 * - 系统桌面（HOME/Launcher）也是重启目标（日志显示重启 SystemUI 不会自动重启桌面）；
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
     *   旧版桌面进程可能早于模块/框架服务启动，runningTargets 里没有它（日志显示桌面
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
