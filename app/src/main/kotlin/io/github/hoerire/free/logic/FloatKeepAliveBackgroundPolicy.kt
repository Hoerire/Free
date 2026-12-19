package io.github.hoerire.free.logic

/**
 * 贴边挂机期间的后台运行保障判定：让贴边浮标里的应用按「仍在前台工作」运行。
 *
 * 两部分：向保活应用代答电源、锁屏与广播查询的条件；省电白名单与 Hans 白名单的同步条件。
 * 现场状态由调用方读入后传入，本文件不读反射、不读系统状态，可在 JVM 单测中直接验证。
 */
internal object FloatKeepAliveBackgroundPolicy {

    /** 调用方是否属于正在接管的贴边浮标应用：是则由模块侧代答，否则按原样执行。 */
    fun isKeptCaller(keptTaskId: Int): Boolean = keptTaskId > 0

    /**
     * 是否需要把显示状态改报为亮屏：读到了显示信息，且当前状态不是亮屏。
     * 读不到显示信息时不改写，按宿主原结果返回。
     */
    fun needsDisplayStatePatch(hasDisplayInfo: Boolean, state: Int, screenOnState: Int): Boolean =
        hasDisplayInfo && state >= 0 && state != screenOnState

    /**
     * 宿主广播分发方法里 excludedPackages 参数的下标：第三个 String[] 参数。
     * 找不到返回 -1，调用方据此放弃这条守卫。
     */
    fun excludedPackagesIndex(parameterTypes: List<Class<*>>): Int {
        var seen = 0
        parameterTypes.forEachIndexed { index, type ->
            if (type == Array<String>::class.java) {
                seen++
                if (seen == 3) return index
            }
        }
        return -1
    }

    /** 合并宿主原有的排除名单与保活应用，保持原有顺序并去重。 */
    fun mergeExcludedPackages(existing: List<String>, kept: List<String>): Array<String> =
        (existing + kept).distinct().toTypedArray()

    /**
     * 仍然有效的保活应用包名缓存：超过有效时长或尚未建立时返回 null，由调用方重新收集。
     * 窗口可见性回调很频繁，每次都遍历任务会产生大量查询。
     */
    fun usablePackageCache(cached: Set<String>?, ageMs: Long, ttlMs: Long): Set<String>? =
        if (cached != null && ageMs < ttlMs) cached else null

    /** 需要撤销省电豁免的包：已登记豁免，但已经没有任务留在贴边浮标列表里。 */
    fun releasedPackages(exempted: Set<String>, stillFloating: Set<String>): List<String> =
        exempted.filter { it !in stillFloating }

    /** Hans 白名单方法是否接受集合参数。 */
    fun acceptsCollection(parameterType: Class<*>): Boolean =
        parameterType.isAssignableFrom(ArrayList::class.java)

    /** Hans 白名单方法是否接受 String[] 参数。 */
    fun acceptsStringArray(parameterType: Class<*>): Boolean =
        parameterType.isArray && parameterType.componentType == String::class.java
}
