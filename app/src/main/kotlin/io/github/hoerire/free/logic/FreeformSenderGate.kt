package io.github.hoerire.free.logic

/** 目标应用的 uid 尚未解析。 */
internal const val FREEFORM_SENDER_UID_UNRESOLVED = -2

/**
 * 广播发起方校验：system_server 里的入口只接受可信进程发来的动作。
 *
 * 可信发起方为系统进程、模块自身与对应的目标应用（侧边栏进程或 SystemUI）。
 * 目标应用的 uid 首次使用时解析并缓存；缓存可能取到 -1（解析失败），此时一律拒绝。
 */
internal object FreeformSenderGate {
    /**
     * @param cachedTargetUid 目标应用的 uid 缓存；尚未解析时为 [FREEFORM_SENDER_UID_UNRESOLVED]。
     * @return 是否可信；目标应用尚未解析时返回 null，由调用方解析后按解析结果判定。
     *
     * [moduleUid] 取惰性求值：查询模块自身的 uid 要访问 PackageManager，而本判定在每次广播
     * 到达时执行；发起方无效或是系统进程时不查询。
     */
    fun isTrusted(
        uid: Int,
        systemUid: Int,
        moduleUid: () -> Int,
        cachedTargetUid: Int,
    ): Boolean? =
        when {
            uid < 0 -> false
            uid == systemUid -> true
            uid == moduleUid() -> true
            cachedTargetUid != FREEFORM_SENDER_UID_UNRESOLVED -> uid == cachedTargetUid
            else -> null
        }
}
