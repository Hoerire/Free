package io.github.hoerire.free.logic

/**
 * 冻结调用的识别与匹配：宿主要冻结进程时，判断这是不是冻结入口、参数里有没有保活应用。
 *
 * 贴边加息屏后宿主仍可能带着应用走 `LcdOff` 场景冻结。本文件只做匹配，
 * 保活应用的 uid、pid 与包名由调用方读入后传入，可在 JVM 单测中直接验证。
 */
internal object FloatKeepAliveFreezeMatch {

    /**
     * 是否为最终执行冻结的底层入口：方法名（小写）含以下任一片段。
     * 方法名分布在 `android.os.Process` 与 `CachedAppOptimizer` 两个类里，按名字片段匹配以覆盖不同 ROM 版本。
     */
    fun isLowLevelFreezeMethod(lowerName: String): Boolean =
        lowerName.contains("freezeprocess") ||
            lowerName.contains("setprocessfrozen") ||
            lowerName.contains("freezeapp")

    /**
     * 底层入口的返回类型是否可接管：只有 void 与 boolean。
     * 返回其它类型的方法无法用「跳过」表达结果，不挂钩。
     */
    fun isGuardableReturnType(returnType: Class<*>): Boolean =
        returnType == Void.TYPE || returnType == Boolean::class.javaPrimitiveType

    /** 是否为宿主 Hans 管理器里的冻结入口：方法名（小写）含 freeze，且不是解冻。 */
    fun isHansFreezeMethod(lowerName: String): Boolean =
        lowerName.contains("freeze") && !lowerName.contains("unfreeze")

    /**
     * 是否为 Hans 的「持有 wakelock 即免冻」判定入口。
     * 返回 boolean 且至少带一个参数（第一个是 uid）的方法才可以代答。
     */
    fun isHansWakelockExemptMethod(name: String, returnsBoolean: Boolean, parameterCount: Int): Boolean =
        name.contains("isExemptFreezeImAppByWakelock") && returnsBoolean && parameterCount >= 1

    /** 底层冻结调用的参数是否命中保活应用：参数里只可能出现单个 Int 或 IntArray 的 uid、pid。 */
    fun hitsLowLevelArgument(argument: Any?, kept: Set<Int>): Boolean =
        when (argument) {
            is Int -> argument in kept
            is IntArray -> argument.any { it in kept }
            else -> false
        }

    /**
     * Hans 冻结调用的参数是否命中保活应用。
     * 参数可能是 uid、pid、它们的数组或集合，也可能是包名；数组与集合逐层展开查找。
     */
    fun hitsHansArgument(argument: Any?, kept: Set<Int>, packages: Set<String>): Boolean =
        when (argument) {
            null -> false
            is Int -> argument in kept
            is IntArray -> argument.any { it in kept }
            is Array<*> -> argument.any { hitsHansArgument(it, kept, packages) }
            is Iterable<*> -> argument.any { hitsHansArgument(it, kept, packages) }
            is String -> argument in packages
            else -> false
        }

    /** 冻结调用的参数摘要（日志用）：数组与集合只记规模或前几项，避免整表输出。 */
    fun summarize(arguments: List<Any?>): String =
        arguments.joinToString(",") { argument ->
            when (argument) {
                is Int -> argument.toString()
                is IntArray -> argument.take(6).joinToString(";")
                is Array<*> -> "array" + argument.size
                is Iterable<*> -> "list" + argument.count()
                is String -> argument
                null -> "null"
                else -> argument.javaClass.simpleName
            }
        }
}
