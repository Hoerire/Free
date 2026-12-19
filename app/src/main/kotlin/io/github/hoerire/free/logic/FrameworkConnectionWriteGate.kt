package io.github.hoerire.free.logic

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
