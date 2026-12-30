package io.github.hoerire.free.dex

import java.lang.reflect.Array as ReflectArray
import java.lang.reflect.Constructor
import java.lang.reflect.Field
import java.lang.reflect.Method

/** 成员描述符包装：与既有 DexMethod 调用点兼容的重载与反射解析。 */
class DexMethod(val descriptor: String) {
    val className: String
    val name: String
    val paramTypeNames: List<String>
    val returnTypeName: String
    val methodSign: String

    init {
        val parsed =
            DexDescriptors.parseMethodDescriptor(descriptor)
                ?: throw IllegalArgumentException("bad method descriptor: " + descriptor)
        className = parsed.className
        name = parsed.name
        paramTypeNames = parsed.paramTypeNames
        returnTypeName = parsed.returnTypeName
        methodSign =
            buildString(32) {
                append('(')
                for (parameter in parsed.paramDescriptors) append(parameter)
                append(')')
                append(parsed.returnDescriptor)
            }
    }

    fun getMethodInstance(classLoader: ClassLoader): Method {
        if (name == "<init>" || name == "<clinit>") throw IllegalArgumentException("not a method: " + descriptor)
        return DexReflection.resolveMethod(
            classLoader,
            className,
            name,
            paramTypeNames,
            returnTypeName,
            methodSign,
            descriptor,
        )
    }

    fun getConstructorInstance(classLoader: ClassLoader): Constructor<*> {
        if (name != "<init>") throw IllegalArgumentException("not a constructor: " + descriptor)
        return DexReflection.resolveConstructor(classLoader, className, paramTypeNames, descriptor)
    }

    override fun toString(): String = descriptor
}

class DexField(val descriptor: String) {
    val className: String
    val name: String
    val typeName: String
    val typeSign: String

    init {
        val parsed =
            DexDescriptors.parseFieldDescriptor(descriptor)
                ?: throw IllegalArgumentException("bad field descriptor: " + descriptor)
        className = parsed.className
        name = parsed.name
        typeName = parsed.typeName
        typeSign = parsed.typeDescriptor
    }

    fun getFieldInstance(classLoader: ClassLoader): Field =
        DexReflection.resolveField(classLoader, className, name, typeName, typeSign, descriptor)

    override fun toString(): String = descriptor
}

/** 反射解析：沿父类查找并按签名核对；纯 JVM 实现，不依赖任何 native 回退。 */
internal object DexReflection {
    private val PRIMITIVE_BY_NAME =
        mapOf(
            "void" to Void.TYPE,
            "boolean" to Boolean::class.javaPrimitiveType!!,
            "byte" to Byte::class.javaPrimitiveType!!,
            "short" to Short::class.javaPrimitiveType!!,
            "char" to Char::class.javaPrimitiveType!!,
            "int" to Int::class.javaPrimitiveType!!,
            "long" to Long::class.javaPrimitiveType!!,
            "float" to Float::class.javaPrimitiveType!!,
            "double" to Double::class.javaPrimitiveType!!,
        )

    private val SIGN_BY_PRIMITIVE =
        mapOf(
            Void.TYPE to "V",
            Boolean::class.javaPrimitiveType!! to "Z",
            Byte::class.javaPrimitiveType!! to "B",
            Short::class.javaPrimitiveType!! to "S",
            Char::class.javaPrimitiveType!! to "C",
            Int::class.javaPrimitiveType!! to "I",
            Long::class.javaPrimitiveType!! to "J",
            Float::class.javaPrimitiveType!! to "F",
            Double::class.javaPrimitiveType!! to "D",
        )

    fun resolveClass(classLoader: ClassLoader, typeName: String): Class<*> {
        PRIMITIVE_BY_NAME[typeName]?.let { return it }
        if (typeName.endsWith("[]")) {
            val component = resolveClass(classLoader, typeName.substring(0, typeName.length - 2))
            return ReflectArray.newInstance(component, 0).javaClass
        }
        try {
            return classLoader.loadClass(typeName)
        } catch (first: ClassNotFoundException) {
            try {
                return Class.forName(typeName, false, classLoader)
            } catch (_: ClassNotFoundException) {
                try {
                    // 兜底走 bootstrap 加载器；不触发静态初始化，避免反射查询产生宿主副作用。
                    return Class.forName(typeName, false, null)
                } catch (_: ClassNotFoundException) {
                    throw first
                }
            }
        }
    }

    fun resolveMethod(
        classLoader: ClassLoader,
        className: String,
        name: String,
        paramTypeNames: List<String>,
        returnTypeName: String,
        methodSign: String,
        descriptor: String,
    ): Method {
        val owner = resolveClass(classLoader, className)
        val parameterTypes = arrayOfNulls<Class<*>>(paramTypeNames.size)
        try {
            for (index in paramTypeNames.indices) {
                parameterTypes[index] = resolveClass(classLoader, paramTypeNames[index])
            }
        } catch (failure: Throwable) {
            throw NoSuchMethodException(descriptor + " param type").apply { initCause(failure) }
        }
        val typedParameters = Array(paramTypeNames.size) { index -> parameterTypes[index]!! }
        val returnType =
            try {
                resolveClass(classLoader, returnTypeName)
            } catch (failure: Throwable) {
                throw NoSuchMethodException(descriptor + " return type").apply { initCause(failure) }
            }
        var current: Class<*>? = owner
        while (current != null) {
            try {
                val candidate = current.getDeclaredMethod(name, *typedParameters)
                if (candidate.returnType == returnType) {
                    makeAccessible(candidate)
                    return candidate
                }
            } catch (_: Throwable) {
                // 继续沿父类查找，与既有反射兜底顺序一致。
            }
            current = current.superclass
        }
        current = owner
        while (current != null) {
            try {
                for (candidate in current.declaredMethods) {
                    if (candidate.name == name && methodSign(candidate) == methodSign) {
                        makeAccessible(candidate)
                        return candidate
                    }
                }
            } catch (_: Throwable) {
                // 忽略不可枚举的类，继续父类。
            }
            current = current.superclass
        }
        throw NoSuchMethodException(descriptor)
    }

    fun resolveConstructor(
        classLoader: ClassLoader,
        className: String,
        paramTypeNames: List<String>,
        descriptor: String,
    ): Constructor<*> {
        val owner = resolveClass(classLoader, className)
        val parameterTypes =
            try {
                Array(paramTypeNames.size) { index -> resolveClass(classLoader, paramTypeNames[index]) }
            } catch (failure: Throwable) {
                throw NoSuchMethodException(descriptor).apply { initCause(failure) }
            }
        return try {
            owner.getDeclaredConstructor(*parameterTypes).also { makeAccessible(it) }
        } catch (failure: Throwable) {
            throw NoSuchMethodException(descriptor).apply { initCause(failure) }
        }
    }

    fun resolveField(
        classLoader: ClassLoader,
        className: String,
        name: String,
        typeName: String,
        typeSign: String,
        descriptor: String,
    ): Field {
        val owner = resolveClass(classLoader, className)
        val expectedType =
            try {
                resolveClass(classLoader, typeName)
            } catch (failure: Throwable) {
                throw NoSuchFieldException(descriptor + " type").apply { initCause(failure) }
            }
        var current: Class<*>? = owner
        while (current != null) {
            try {
                val candidate = current.getDeclaredField(name)
                if (candidate.type == expectedType) {
                    makeAccessible(candidate)
                    return candidate
                }
            } catch (_: Throwable) {
                // 继续沿父类查找。
            }
            current = current.superclass
        }
        current = owner
        while (current != null) {
            try {
                for (candidate in current.declaredFields) {
                    if (candidate.name == name && typeSign(candidate.type) == typeSign) {
                        makeAccessible(candidate)
                        return candidate
                    }
                }
            } catch (_: Throwable) {
                // 忽略不可枚举的类，继续父类。
            }
            current = current.superclass
        }
        throw NoSuchFieldException(descriptor)
    }

    private fun makeAccessible(member: java.lang.reflect.AccessibleObject) {
        runCatching { member.isAccessible = true }
    }

    private fun methodSign(method: Method): String =
        buildString(32) {
            append('(')
            for (parameter in method.parameterTypes) append(typeSign(parameter))
            append(')')
            append(typeSign(method.returnType))
        }

    private fun typeSign(type: Class<*>): String {
        SIGN_BY_PRIMITIVE[type]?.let { return it }
        if (type.isArray) return "[" + typeSign(type.componentType!!)
        return "L" + type.name.replace('.', '/') + ";"
    }
}
