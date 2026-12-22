package io.github.hoerire.free.logic.fluidcloud

// 流体云通知：发布前的门控适配。
//
// 免打扰不在这里另写一套：滚动通知与气泡通知已经共用 BubbleEnvironmentGate.suppressionReason
// （锁屏或息屏 / 游戏 / 前台应用命中三项，各自由「气泡通知 › 免打扰」里的开关控制），
// 流体云从同一个入口取原因码，这里只把「总开关」与「原因码」适配成结论。

/**
 * 流体云通知发布前的门控：复用滚动通知的免打扰判定，自身只做薄适配。
 *
 * 顺序与滚动通知的 BubblePostRules.decide 一致：功能未生效时不读宿主状态、直接抑制；
 * 生效时才调用滚动通知的免打扰入口，拿到原因码即抑制。口径因此只有一份：用户在
 * 「气泡通知 › 免打扰」里关掉某一项后，流体云与滚动通知在同一场景下一起放行。
 */
internal object FluidCloudGateRules {
    /** 总开关关闭时的原因码：传入的生效值为假，即模块总闸或流体云开关未开，或已被滚动通知接管。 */
    const val REASON_INACTIVE = "INACTIVE"

    /** 门控结论。 */
    sealed class GateVerdict {
        /** 可以发布胶囊。 */
        object Allowed : GateVerdict()

        /**
         * 不发布。
         *
         * @property reason 原因码：总开关关闭为 [REASON_INACTIVE]；其余是滚动通知免打扰的原因码
         * （LOCKED / GAME / FOREGROUND），可直接拼进 FLUID_CLOUD_SKIP_ 日志码。
         */
        data class Suppressed(val reason: String) : GateVerdict()
    }

    /**
     * 发布前的门控。
     *
     * @param fluidCloudActive 流体云通知是否生效：总闸 × 流体云开关，且已与滚动通知互斥归一
     * （`ModuleSettingsSnapshot.fluidCloudActive`）。
     * @param suppressionReason 滚动通知的免打扰入口，即 `environment.suppressionReason(包名, userId, settings)`；
     * 未拦截时返回 null。只在 [fluidCloudActive] 为真时调用。
     */
    fun decide(fluidCloudActive: Boolean, suppressionReason: () -> String?): GateVerdict {
        if (!fluidCloudActive) return GateVerdict.Suppressed(REASON_INACTIVE)
        val reason = suppressionReason()
        return if (reason == null) GateVerdict.Allowed else GateVerdict.Suppressed(reason)
    }

    /** 结论是否允许发布。 */
    fun allows(verdict: GateVerdict): Boolean = verdict is GateVerdict.Allowed
}
