package io.github.hoerire.free.logic.fluidcloud

/**
 * 灵动通知顶替期间，插件报给宿主的状态栏避让宽度（占位宽度）的上限规则。
 *
 * 宿主按占位宽度在屏幕水平居中处划一条全状态栏高的避让区，落在区内的状态栏图标整体隐藏，时钟消失即是如此。
 * 顶替期间屏幕上只有本模块的胶囊，其宽度已由尺寸钩子限在碰不到时钟的范围内，避让区不应比胶囊容器实际量出的宽度更宽：
 * 插件值超过容器宽度时收到容器宽度，不超过的值（含 0，即撤销）原样生效；顶替结束后一律回到插件的原值。
 *
 * 纯规则，不依赖 android.*，可在 JVM 单测中直接验证。
 */
internal object FluidCloudCapsulePlaceholder {
    /** 一次刷新的决定。 */
    sealed interface Plan {
        /** 宿主当前的避让区已经正确，什么都不做。 */
        data object Keep : Plan

        /** 按收窄后的宽度重算避让区。 */
        data class Apply(val width: Int) : Plan

        /** 此前收窄过、现在不再需要：按插件的原值重算。 */
        data object Restore : Plan
    }

    /**
     * @param reported 插件报给宿主的占位宽度；宿主没有记录时为 null
     * @param occupied 顶替中的胶囊容器量出的宽度；不在顶替时为 null
     * @param applied 此前由本模块收窄并生效的宽度；没有则为 null
     */
    fun plan(reported: Int?, occupied: Int?, applied: Int?): Plan = when {
        occupied == null -> if (applied == null) Plan.Keep else Plan.Restore
        occupied <= 0 -> Plan.Keep
        reported == null || reported <= occupied -> if (applied == null) Plan.Keep else Plan.Restore
        applied == occupied -> Plan.Keep
        else -> Plan.Apply(occupied)
    }
}
