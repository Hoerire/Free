package io.github.hoerire.free.config

/**
 * 流体云通知（灵动通知）的设置规则：与滚动通知的互斥归一、两个开关的写入，
 * 以及滚动通知/灵动通知对气泡通知「内容浮层」的自动关闭。
 *
 * 流体云通知是「通知中心」里与滚动通知并列的一种显示方式，没有专属设置：胶囊固定使用透明无边框外观，
 * 停留时长、滚动轮数、滚动速度与过滤列表全部沿用滚动通知。
 *
 * 只做纯判断，不依赖 Android。快照的派生值（[ModuleSettingsSnapshot.fluidCloudActive] /
 * [ModuleSettingsSnapshot.statusScrollActive]）、设置写入层与界面都经这里，
 * 互斥口径只有这一份：流体云通知接管状态栏时滚动通知停用，两者不会同时生效；
 * 写入层不改对方的开关，互斥不改原始值，关掉一方另一方自动恢复。
 *
 * 气泡通知与滚动通知、灵动通知互不互斥：气泡通知可与任一显示方式同时开启（滚动通知与灵动通知之间仍互斥），
 * 气泡通知的主开关不受显示方式影响。滚动通知或灵动通知任一接管状态栏时，气泡通知的「内容浮层」自动关闭
 * （[normalizeContentOverlay]）；关闭滚动通知与灵动通知后，内容浮层按原规则重新可设置。
 */
internal object FluidCloudSettingsRules {
    /** 互斥归一的结果：两个字段不会同时为 true。 */
    data class Gate(
        /** 流体云通知是否生效：总闸开 且 流体云开关开。 */
        val fluidCloudActive: Boolean,
        /** 滚动通知是否生效：总闸开 且 滚动开关开 且 流体云未接管。 */
        val statusScrollActive: Boolean,
    )

    /** 当前接管状态栏的显示方式：用于内容浮层的自动关闭与设置页的置灰提示。 */
    enum class DisplayOwner {
        /** 滚动通知与灵动通知都未生效。 */
        None,

        /** 滚动通知接管状态栏。 */
        Scroll,

        /** 灵动通知接管状态栏。 */
        Fluid,
    }

    /**
     * 把模块总闸与两个原始开关归一成互斥的生效值。
     *
     * - 总闸关闭：两者皆 false，原始开关原样留在快照里，重新打开总闸即按原值恢复；
     * - 两个原始开关同时为开（写入层允许，关掉一方时另一方因此能自动恢复）：流体云优先，滚动通知停用；
     * - 流体云通知（灵动通知）仅 ColorOS 17+ 生效：不支持时 [Gate.fluidCloudActive] 恒为 false，
     *   滚动通知不因它失效（旧配置恢复过来也走这一条）。
     *
     * 本函数不修改任何原始值：是否生效只看返回的 [Gate]。
     */
    fun normalize(
        masterEnabled: Boolean,
        statusScrollEnabled: Boolean,
        fluidCloudEnabled: Boolean,
        fluidCloudSupported: Boolean = true,
    ): Gate {
        val fluidCloudActive = masterEnabled && fluidCloudEnabled && fluidCloudSupported
        return Gate(
            fluidCloudActive = fluidCloudActive,
            statusScrollActive = masterEnabled && statusScrollEnabled && !fluidCloudActive,
        )
    }

    /** 快照版归一：[fluidCloudSupported] 由调用方按 ColorOS 17+ 判定传入，规则本身不依赖平台。 */
    fun normalize(
        snapshot: ModuleSettingsSnapshot,
        fluidCloudSupported: Boolean,
    ): Gate =
        normalize(
            masterEnabled = snapshot.enabled,
            statusScrollEnabled = snapshot.statusScrollEnabled,
            fluidCloudEnabled = snapshot.fluidCloudEnabled,
            fluidCloudSupported = fluidCloudSupported,
        )

    /**
     * 当前接管状态栏的显示方式（灵动通知按 [fluidCloudSupported] 判定是否生效）。
     *
     * 模块总闸关闭或两者都未生效时为 [DisplayOwner.None]；两者同时为开时按 [normalize] 取灵动通知优先。
     */
    fun displayOwner(
        snapshot: ModuleSettingsSnapshot,
        fluidCloudSupported: Boolean = true,
    ): DisplayOwner {
        val gate = normalize(snapshot, fluidCloudSupported)
        return when {
            gate.fluidCloudActive -> DisplayOwner.Fluid
            gate.statusScrollActive -> DisplayOwner.Scroll
            else -> DisplayOwner.None
        }
    }

    /** 气泡通知的「内容浮层」是否被当前状态栏显示方式关闭（滚动通知或灵动通知任一接管时为 true）。 */
    fun contentOverlayBlocked(
        snapshot: ModuleSettingsSnapshot,
        fluidCloudSupported: Boolean = true,
    ): Boolean = displayOwner(snapshot, fluidCloudSupported) != DisplayOwner.None

    /**
     * 关闭与当前状态栏显示方式冲突的内容浮层。
     *
     * 滚动通知或灵动通知接管状态栏时把 [ModuleSettingsSnapshot.bubblePreviewEnabled] 归为 false；
     * 两者都未生效时保持原值（关闭显示方式后内容浮层可按原规则重新设置）。
     * 只改内容浮层，不改气泡通知主开关（[ModuleSettingsSnapshot.bubblePreviewSuppressBanner]）与其它字段。
     */
    fun normalizeContentOverlay(
        snapshot: ModuleSettingsSnapshot,
        fluidCloudSupported: Boolean = true,
    ): ModuleSettingsSnapshot =
        if (snapshot.bubblePreviewEnabled && contentOverlayBlocked(snapshot, fluidCloudSupported)) {
            snapshot.copy(bubblePreviewEnabled = false)
        } else {
            snapshot
        }

    /**
     * 写入层：设置流体云通知开关，不改动滚动通知与气泡通知主开关的原始值。
     *
     * 互斥完全由 [normalize] 的归一值承担，因此关闭流体云通知后，
     * 原本开着的滚动通知自动恢复生效，不必再手动打开。
     *
     * 开启时（[enabled] 为 true）同时关闭气泡通知的「内容浮层」
     * （[ModuleSettingsSnapshot.bubblePreviewEnabled]）；关闭时按 [normalizeContentOverlay] 保持规则：
     * 没有其它显示方式接管时内容浮层保持原值，可由用户重新开启。
     */
    fun withFluidCloudEnabled(
        current: ModuleSettingsSnapshot,
        enabled: Boolean,
        fluidCloudSupported: Boolean = true,
    ): ModuleSettingsSnapshot =
        when {
            // 灵动通知仅 ColorOS 17+ 可开启：不支持的系统上拒绝写入，原有配置保持不变。
            enabled && !fluidCloudSupported -> current
            else ->
                normalizeContentOverlay(
                    current.copy(
                        fluidCloudEnabled = enabled,
                        bubblePreviewEnabled = if (enabled) false else current.bubblePreviewEnabled,
                    ),
                    fluidCloudSupported,
                )
        }

    /**
     * 写入层：设置滚动通知开关，不改动流体云通知与气泡通知主开关的原始值。
     *
     * 与 [withFluidCloudEnabled] 对称：两个开关可以同时为开，生效与否只看归一值（流体云优先）。
     * 开启时同样关闭气泡通知的「内容浮层」；关闭时若没有其它显示方式接管，内容浮层保持原值。
     */
    fun withStatusScrollEnabled(
        current: ModuleSettingsSnapshot,
        enabled: Boolean,
        fluidCloudSupported: Boolean = true,
    ): ModuleSettingsSnapshot =
        normalizeContentOverlay(
            current.copy(
                statusScrollEnabled = enabled,
                bubblePreviewEnabled = if (enabled) false else current.bubblePreviewEnabled,
            ),
            fluidCloudSupported,
        )
}
