package io.github.hoerire.free.logic.fluidcloud

// 流体云通知与系统胶囊的先后顺序：灵动通知到达即顶替，不给系统胶囊让位。

/**
 * 流体云通知的发布排队规则（纯规则）。
 *
 * 旧版是「给原生胶囊让位」：系统自己的胶囊正在显示或在排队时等它让出，等满放弃。
 * 现在改为顶替：灵动通知到达即发布，本模块胶囊激活期间系统胶囊由 FluidCloudCapsulePreemptHook
 * 在原生胶囊容器里隐藏，本模块胶囊收起后由原生在同一次状态应用里恢复。
 * 旧版的重试与放弃规则（RETRY_INTERVAL_MS、MAX_WAIT_MS、nextRetryDelayMs、shouldGiveUp）
 * 已随 FluidCloudController 的等待机器（deferCurrent／onDeferredRetry／giveUpWaiting／waiting）一并删除。
 * 不依赖 android.*，可在 JVM 单测中直接验证。
 */
internal object FluidCloudPublishQueueRules {
    /**
     * 是否需要让位：不让。原生入口里有没有别的来源的模型都不等待，立即发布；
     * 系统胶囊的隐藏与恢复由 FluidCloudCapsulePreemptHook 控制。
     *
     * @param foreignModels 原生入口当前列表里来自别的来源的模型数量（不再参与判定，保留参数以稳定调用点）。
     */
    fun shouldDefer(foreignModels: Int): Boolean = false

    /**
     * 原生入口里的一项是否来自别的来源（系统自己的胶囊）。
     *
     * 原生入口的列表里放的通常不是模型本身，而是原生对模型的包装：包装类同样实现了插件的模型接口，
     * 真正的模型在它的字段里。只看「是不是模型接口的实例」会把本模块模型的包装也算成别的来源，
     * 所以先解包再判断：
     * - 条目就是本模块构造的模型，或者是包着本模块模型的包装：不是外来模型；
     * - 条目是别的来源的模型，或者是包着别的来源模型的包装：外来模型；
     * - 条目的结构认不出（既不是模型，也找不到它包着的模型）：按「不是外来模型」处理。
     *   认不出就不让位，不能因为插件结构与证据不同而一直等着。
     *
     * @param item 原生入口列表里的一项。
     * @param isOwned 一个对象是否是本模块构造的模型（按实例比较）。
     * @param wrappedModelOf 从条目里取出它包着的模型；取不到时为 null。
     * @param isModel 一个对象是否是模型（实现了插件的模型接口）。
     */
    fun isForeignModel(
        item: Any?,
        isOwned: (Any) -> Boolean,
        wrappedModelOf: (Any) -> Any?,
        isModel: (Any) -> Boolean,
    ): Boolean {
        if (item == null || isOwned(item)) return false
        val wrapped = wrappedModelOf(item) ?: return isModel(item)
        return !isOwned(wrapped)
    }
}
