package io.github.hoerire.free.logic

/**
 * 调用宿主成员时按参数描述符选取的占位实参。
 *
 * 宿主成员的参数位置由结构解析给出，模块侧只要求实参类型合法、不关心大多数参数的取值，
 * 因此基本类型按 JVM 描述符给零值；对象、数组与 Void 没有零值时传 null，取不到值的后果由调用方按返回值判断。
 */
internal object AllAppsCallArguments {
    /** 基本类型描述符对应的零值；对象、数组与 Void 的描述符返回 null。 */
    fun zeroValue(descriptor: String): Any? =
        when (descriptor) {
            "Z" -> false
            "B" -> 0.toByte()
            "C" -> '\u0000'
            "S" -> 0.toShort()
            "I" -> 0
            "J" -> 0L
            "F" -> 0f
            "D" -> 0.0
            else -> null
        }

    /**
     * 宿主内联工厂方法的占位实参。
     *
     * boolean 位沿用宿主调用点的实参（第一个为 false、第二个为 true），其余类型取零值；
     * 接口类型的实参由调用方提供，本实现不假设接口的具体内容。
     *
     * @param descriptor 参数的 JVM 描述符。
     * @param booleanIndex 该参数是第几个 boolean 参数，从 0 起计。
     * @param interfaceArgument 接口类型参数的实参；只对以 L 开头的描述符调用。
     */
    fun hostFactory(
        descriptor: String,
        booleanIndex: Int,
        interfaceArgument: (String) -> Any?,
    ): Any? =
        when {
            descriptor == "Z" -> booleanIndex == HOST_FACTORY_TRUE_BOOLEAN_INDEX
            descriptor == "I" -> 0
            descriptor == "J" -> 0L
            descriptor == "F" -> 0f
            descriptor == "D" -> 0.0
            descriptor.startsWith("L") -> interfaceArgument(descriptor)
            else -> zeroValue(descriptor)
        }

    /** 宿主内联工厂的 boolean 参数里取 true 的那一个的序号。 */
    private const val HOST_FACTORY_TRUE_BOOLEAN_INDEX = 1
}
